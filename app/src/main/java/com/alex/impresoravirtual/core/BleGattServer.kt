package com.alex.impresoravirtual.core

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService

/**
 * Impresora BLE: la app se anuncia con el servicio de [BleProfile] y recibe los bytes por su característica de escritura
 * (en trozos según el MTU). Pasan por el mismo intérprete que WiFi y Bluetooth clásico. Las respuestas de estado salen por notificación.
 */
@SuppressLint("MissingPermission") // los permisos se comprueban en start(); los callbacks atrapan SecurityException
class BleGattServer(private val ctx: Context, private val pool: ExecutorService) {
    private class Link(val device: BluetoothDevice) {
        val input = QueueInputStream()
        @Volatile var mtu = 23
        @Volatile var notifyOn = false
    }

    private val links = ConcurrentHashMap<String, Link>()
    @Volatile private var server: BluetoothGattServer? = null
    @Volatile private var advertiser: BluetoothLeAdvertiser? = null
    @Volatile private var profile: BleProfile = BleProfile.ALL[0]
    @Volatile private var settings: Settings = Settings()
    @Volatile private var notifyChar: BluetoothGattCharacteristic? = null
    private val cccd: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    private fun status(f: (BtStatus) -> BtStatus) = PrinterState.btUpdate(f)

    private fun hasPermissions(): Boolean =
        Bt.hasConnectPermission(ctx) && (Build.VERSION.SDK_INT < 31 ||
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED)

    /** Abre el servidor GATT y empieza a anunciarse (o reinicia si ya estaba activo). Los errores se ven en PrinterState.bt. */
    fun start(s: Settings) {
        stop()
        settings = s
        profile = BleProfile.byName(s.bleProfile)
        val mgr = ctx.getSystemService(BluetoothManager::class.java)
        val ad = mgr?.adapter
        when {
            ad == null -> { status { it.copy(bleError = "Este equipo no tiene Bluetooth.") }; return }
            !hasPermissions() -> { status { it.copy(bleError = "Falta el permiso de Bluetooth (Dispositivos cercanos).") }; return }
            !ad.isEnabled -> { status { it.copy(bleError = "Bluetooth apagado. Enciéndelo para anunciarte como impresora BLE.") }; return }
        }
        val adv = ad!!.bluetoothLeAdvertiser
        if (adv == null) { status { it.copy(bleError = "Este equipo no puede anunciarse por BLE.") }; return }
        advertiser = adv
        try {
            val srv = mgr.openGattServer(ctx, callback)
            if (srv == null) { status { it.copy(bleError = "No se pudo abrir el servidor BLE.") }; return }
            server = srv
            srv.addService(buildService()) // al terminar, onServiceAdded empieza a anunciar
            status { it.copy(bleError = null, bleProfile = profile.name) }
        } catch (e: SecurityException) {
            status { it.copy(bleError = "Permiso de Bluetooth denegado.") }
        } catch (e: Exception) {
            status { it.copy(bleError = "BLE: ${e.message ?: "error"}") }
        }
    }

    fun stop() {
        stopAdvertising()
        links.values.forEach { it.input.finish(); PrinterState.btClientDisconnected(it.device.address) }
        links.clear()
        try { server?.close() } catch (_: Exception) { }
        server = null; advertiser = null; notifyChar = null
        status { it.copy(bleListening = false) }
    }

    private fun buildService(): BluetoothGattService {
        val svc = BluetoothGattService(profile.service, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val same = profile.write == profile.notify
        val writeProps = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
            (if (same) BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_READ else 0)
        val writePerms = BluetoothGattCharacteristic.PERMISSION_WRITE or (if (same) BluetoothGattCharacteristic.PERMISSION_READ else 0)
        val wc = BluetoothGattCharacteristic(profile.write, writeProps, writePerms)
        val nc = if (same) wc else BluetoothGattCharacteristic(profile.notify,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ)
        nc.addDescriptor(BluetoothGattDescriptor(cccd, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
        svc.addCharacteristic(wc)
        if (!same) svc.addCharacteristic(nc)
        notifyChar = nc
        return svc
    }

    // ---- anuncio ----
    private val advCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            status { it.copy(bleListening = true, bleError = null, bleProfile = profile.name, deviceName = Bt.currentName(ctx) ?: it.deviceName) }
        }
        override fun onStartFailure(errorCode: Int) {
            val why = when (errorCode) {
                ADVERTISE_FAILED_DATA_TOO_LARGE -> "el nombre Bluetooth es demasiado largo (acórtalo)"
                ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> "hay demasiados anuncios BLE activos en el teléfono"
                ADVERTISE_FAILED_ALREADY_STARTED -> null
                ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "este teléfono no admite anunciarse por BLE"
                else -> "error interno ($errorCode)"
            }
            if (why != null) status { it.copy(bleListening = false, bleError = "BLE: $why") }
        }
    }

    private fun startAdvertising() {
        val adv = advertiser ?: return
        try {
            adv.stopAdvertising(advCallback)
            val st = AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH).setConnectable(true).setTimeout(0).build()
            val data = AdvertiseData.Builder().setIncludeDeviceName(false).addServiceUuid(ParcelUuid(profile.service)).build()
            val scan = AdvertiseData.Builder().setIncludeDeviceName(true).build()
            adv.startAdvertising(st, data, scan, advCallback)
        } catch (e: SecurityException) {
            status { it.copy(bleError = "Permiso de Bluetooth denegado.") }
        } catch (e: Exception) {
            status { it.copy(bleError = "BLE: ${e.message ?: "error"}") }
        }
    }

    private fun stopAdvertising() { try { advertiser?.stopAdvertising(advCallback) } catch (_: Exception) { } }

    // ---- conexiones ----
    private fun connected(device: BluetoothDevice) {
        val link = Link(device)
        links.put(device.address, link)?.input?.finish()
        val name = try { device.name } catch (_: SecurityException) { null } ?: "Dispositivo BLE"
        PrinterState.btClientConnected(BtClient("$name (BLE)", device.address, System.currentTimeMillis()))
        pool.execute {
            val out = ChunkedOutputStream({ maxOf(20, link.mtu - 3) }) { chunk -> notify(link, chunk) }
            ConnectionHandler.serve(Channel.BLE, "$name (${device.address})", link.input, out, settings.codePage,
                PrinterState, { PrinterState.faults.value })
            // el simulador cortó o rechazó: se cuelga el enlace para que el otro equipo lo note
            if (links[device.address] === link) try { server?.cancelConnection(device) } catch (_: Exception) { }
        }
        startAdvertising() // muchos teléfonos dejan de anunciar al conectarse: así se pueden conectar varios equipos
    }

    private fun disconnected(device: BluetoothDevice) {
        links.remove(device.address)?.input?.finish()
        PrinterState.btClientDisconnected(device.address)
        startAdvertising()
    }

    @Synchronized private fun notify(link: Link, chunk: ByteArray) {
        if (!link.notifyOn) return
        val nc = notifyChar ?: return
        try {
            @Suppress("DEPRECATION")
            nc.value = chunk
            @Suppress("DEPRECATION")
            server?.notifyCharacteristicChanged(link.device, nc, false)
        } catch (_: Exception) { }
    }

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService?) {
            if (status == BluetoothGatt.GATT_SUCCESS) startAdvertising()
            else status { it.copy(bleError = "No se pudo publicar el servicio BLE (código $status).") }
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            try {
                if (newState == BluetoothProfile.STATE_CONNECTED) connected(device)
                else if (newState == BluetoothProfile.STATE_DISCONNECTED) disconnected(device)
            } catch (_: SecurityException) { }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) { links[device.address]?.mtu = mtu }

        override fun onCharacteristicWriteRequest(device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
                                                  preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?) {
            val link = links[device.address]
            var result = BluetoothGatt.GATT_SUCCESS
            if (characteristic.uuid == profile.write && link != null && value != null) link.input.push(value)
            else result = BluetoothGatt.GATT_FAILURE
            if (responseNeeded) try { server?.sendResponse(device, requestId, result, offset, value) } catch (_: Exception) { }
        }

        override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic) {
            try { server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, ByteArray(0)) } catch (_: Exception) { }
        }

        override fun onDescriptorWriteRequest(device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
                                              preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?) {
            if (descriptor.uuid == cccd) links[device.address]?.notifyOn = value != null && value.isNotEmpty() && (value[0].toInt() and 0x03) != 0
            if (responseNeeded) try { server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value) } catch (_: Exception) { }
        }

        override fun onDescriptorReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor) {
            val on = links[device.address]?.notifyOn == true
            try { server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, byteArrayOf(if (on) 1 else 0, 0)) } catch (_: Exception) { }
        }
    }
}
