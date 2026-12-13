package com.alex.impresoravirtual.core

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService

/** Utilidades de Bluetooth que no dependen del servidor. */
object Bt {
    /** UUID estándar del perfil de puerto serie (SPP). */
    val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    /** Permisos que hay que pedir en tiempo de ejecución (solo Android 12 o superior). */
    fun runtimePermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE)
        else emptyArray()

    fun missingPermissions(ctx: Context): List<String> =
        runtimePermissions().filter { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }

    /** En Android 12+ hace falta BLUETOOTH_CONNECT para casi todo; antes bastan los permisos de manifiesto. */
    fun hasConnectPermission(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun adapter(ctx: Context): BluetoothAdapter? =
        ctx.getSystemService(BluetoothManager::class.java)?.adapter

    fun discoverableIntent(seconds: Int): Intent =
        Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, seconds)

    /** Dispositivos ya emparejados con este teléfono: (nombre, MAC). */
    fun paired(ctx: Context): List<Pair<String, String>> {
        if (!hasConnectPermission(ctx)) return emptyList()
        return try {
            adapter(ctx)?.bondedDevices.orEmpty().map { (it.name ?: "Sin nombre") to it.address }.sortedBy { it.first.lowercase() }
        } catch (_: SecurityException) { emptyList() }
    }

    fun currentName(ctx: Context): String? =
        try { if (hasConnectPermission(ctx)) adapter(ctx)?.name else null } catch (_: SecurityException) { null }
}

/**
 * Servidor Bluetooth clásico (SPP / RFCOMM). Otro teléfono se empareja con este y le envía los bytes
 * como a una impresora térmica con Bluetooth. Los bytes pasan por el mismo intérprete que WiFi.
 */
class BluetoothSppServer(private val ctx: Context, private val pool: ExecutorService) {
    @Volatile private var generation = 0
    @Volatile private var serverSocket: BluetoothServerSocket? = null
    private val clients = ConcurrentHashMap<String, BluetoothSocket>()

    /** Empieza a escuchar (o reinicia si ya escuchaba). Los errores se muestran en PrinterState.bt. */
    fun start(s: Settings) {
        stop()
        val ad = Bt.adapter(ctx)
        if (ad == null) {
            PrinterState.btUpdate { it.copy(supported = false, listening = false, error = "Este equipo no tiene Bluetooth.") }
            return
        }
        if (!Bt.hasConnectPermission(ctx)) {
            PrinterState.btUpdate { it.copy(supported = true, hasPermission = false, listening = false,
                error = "Falta el permiso de Bluetooth (Dispositivos cercanos). Pulsa «Dar permiso».") }
            return
        }
        val gen = ++generation
        PrinterState.btUpdate { it.copy(supported = true, hasPermission = true, error = null) }
        Thread({ loop(ad, s, gen) }, "bt-spp-server").also { it.isDaemon = true }.start()
    }

    fun stop() {
        generation++ // invalida el hilo anterior
        runCatching { serverSocket?.close() }; serverSocket = null
        clients.values.forEach { runCatching { it.close() } }; clients.clear()
        PrinterState.btClientsClear()
        PrinterState.btUpdate { it.copy(listening = false) }
    }

    private fun alive(gen: Int) = gen == generation

    private fun loop(ad: BluetoothAdapter, s: Settings, gen: Int) {
        var failures = 0
        while (alive(gen)) {
            // Bluetooth apagado: esperar a que lo enciendan en vez de rendirse
            if (!ad.isEnabled) {
                PrinterState.btUpdate { it.copy(adapterOn = false, listening = false,
                    error = "Bluetooth apagado. Enciéndelo para recibir por Bluetooth.") }
                sleep(1000); continue
            }
            var ss: BluetoothServerSocket? = null
            try {
                if (!alive(gen)) break
                ss = ad.listenUsingRfcommWithServiceRecord(s.btName, Bt.SPP_UUID)
                if (!alive(gen)) { ss.close(); break }
                serverSocket = ss
                failures = 0
                PrinterState.btUpdate { it.copy(adapterOn = true, listening = true, error = null,
                    deviceName = Bt.currentName(ctx)) }
                while (alive(gen)) {
                    val sock = ss.accept() // bloquea hasta que alguien se conecta
                    pool.execute { handle(sock, s, gen) }
                }
            } catch (e: SecurityException) {
                PrinterState.btUpdate { it.copy(hasPermission = false, listening = false, error = "Permiso de Bluetooth denegado.") }
                break
            } catch (e: IOException) {
                if (!alive(gen)) break
                failures++
                PrinterState.btUpdate { it.copy(listening = false, error = "Bluetooth: ${e.message ?: "error"}. Reintentando…") }
                sleep(minOf(1000L * failures, 5000L))
            } finally {
                runCatching { ss?.close() }
                if (serverSocket === ss) serverSocket = null
            }
        }
        if (alive(gen)) PrinterState.btUpdate { it.copy(listening = false) }
    }

    private fun handle(sock: BluetoothSocket, s: Settings, gen: Int) {
        var address = "?"
        try {
            val dev = sock.remoteDevice
            address = dev.address
            val name = try { dev.name } catch (_: SecurityException) { null } ?: "Dispositivo"
            clients.put(address, sock)?.let { old -> runCatching { old.close() } } // reconexión del mismo equipo
            PrinterState.btClientConnected(BtClient(name, address, System.currentTimeMillis()))
            sock.use { ConnectionHandler.serve(Channel.BLUETOOTH, "$name ($address)", it.inputStream, it.outputStream,
                s.codePage, PrinterState, { PrinterState.faults.value }) }
        } catch (_: IOException) {
            // rechazo o corte: el cliente puede volver a conectar, el servidor sigue abierto
        } catch (_: SecurityException) {
            PrinterState.btUpdate { it.copy(hasPermission = false, error = "Permiso de Bluetooth denegado.") }
        } finally {
            if (alive(gen)) { clients.remove(address, sock); PrinterState.btClientDisconnected(address) }
        }
    }

    private fun sleep(ms: Long) { try { Thread.sleep(ms) } catch (_: InterruptedException) { } }
}

/**
 * Nombre Bluetooth del teléfono: se cambia al configurado mientras se escucha (para que otros equipos lo encuentren)
 * y se restaura al detener. El nombre original se guarda por si la app muere antes de restaurarlo.
 */
object BtName {
    fun apply(ctx: Context, s: Settings) {
        if (!(s.btEnabled || s.bleEnabled) || !s.btRename || s.btName.isBlank()) { restore(ctx); return }
        try {
            val ad = Bt.adapter(ctx) ?: return
            if (!Bt.hasConnectPermission(ctx) || !ad.isEnabled) return
            val prefs = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
            val cur = ad.name
            if (cur != s.btName) {
                if (!prefs.contains("btOrigName") && cur != null) prefs.edit().putString("btOrigName", cur).apply()
                ad.setName(s.btName)
            }
        } catch (_: SecurityException) { }
    }

    fun restore(ctx: Context) {
        val prefs = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val orig = prefs.getString("btOrigName", null) ?: return
        try {
            val ad = Bt.adapter(ctx)
            if (ad != null && Bt.hasConnectPermission(ctx) && ad.isEnabled) {
                ad.setName(orig)
                prefs.edit().remove("btOrigName").apply()
            }
        } catch (_: SecurityException) { }
    }
}
