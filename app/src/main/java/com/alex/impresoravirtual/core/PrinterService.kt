package com.alex.impresoravirtual.core

import android.app.*
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Servicio en primer plano que escucha por WiFi/cable USB/punto de acceso (TCP 9100), Bluetooth clásico (SPP),
 * BLE y IPP (impresión de red estándar). Llamar de nuevo a [start] con el servicio activo lo reinicia con los ajustes actuales.
 * El servicio de impresión de Android ([VirtualPrintService]) lo gestiona el sistema.
 */
class PrinterService : Service() {
    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    private var bt: BluetoothSppServer? = null
    private var ble: BleGattServer? = null
    private var ipp: IppServer? = null
    private var nsd: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == BluetoothAdapter.ACTION_SCAN_MODE_CHANGED) {
                val mode = i.getIntExtra(BluetoothAdapter.EXTRA_SCAN_MODE, BluetoothAdapter.SCAN_MODE_NONE)
                PrinterState.btUpdate {
                    if (mode == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE) {
                        if (it.discoverableUntil > System.currentTimeMillis()) it
                        else it.copy(discoverableUntil = System.currentTimeMillis() + 120_000L) // visible por el sistema, tiempo desconocido
                    } else it.copy(discoverableUntil = 0L)
                }
            } else if (i.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                val s = PrinterState.settings.value
                when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                    BluetoothAdapter.STATE_ON -> { BtName.apply(applicationContext, s); if (s.bleEnabled) ble?.start(s) }
                    BluetoothAdapter.STATE_OFF -> { ble?.stop(); PrinterState.btUpdate { it.copy(bleError = "Bluetooth apagado. Enciéndelo para anunciarte como impresora BLE.") } }
                }
            }
        }
    }
    private var receiverOn = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopAll()
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY
        }
        PrinterState.load(this)
        PrinterState.init(applicationContext)
        PrinterState.onTicket = { Alerts.fire(applicationContext, PrinterState.settings.value) }
        val s = PrinterState.settings.value
        startForeground(1, notification(s))
        startServer(s)
        if (!receiverOn) {
            val f = IntentFilter(BluetoothAdapter.ACTION_SCAN_MODE_CHANGED).apply { addAction(BluetoothAdapter.ACTION_STATE_CHANGED) }
            ContextCompat.registerReceiver(this, btReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverOn = true
        }
        BtName.apply(applicationContext, s)
        val b = bt ?: BluetoothSppServer(applicationContext, pool).also { bt = it }
        if (s.btEnabled) b.start(s) else { b.stop(); PrinterState.btUpdate { it.copy(error = null) } }
        val g = ble ?: BleGattServer(applicationContext, pool).also { ble = it }
        if (s.bleEnabled) g.start(s) else { g.stop(); PrinterState.btUpdate { it.copy(bleError = null, bleProfile = "") } }
        startIpp(s)
        return START_STICKY
    }

    private fun notification(s: Settings): Notification {
        val ch = "impresora"
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(ch, "Impresora Virtual", NotificationManager.IMPORTANCE_LOW))
        val text = buildString {
            append("WiFi/USB puerto ${s.port}")
            if (s.btEnabled) append(" · Bluetooth")
            if (s.bleEnabled) append(" · BLE")
            if (s.ippEnabled) append(" · IPP ${s.ippPort}")
        }
        return Notification.Builder(this, ch).setContentTitle("Impresora Virtual escuchando")
            .setContentText(text).setSmallIcon(android.R.drawable.stat_sys_upload).setOngoing(true).build()
    }

    // ---- TCP 9100 (WiFi, cable USB con «compartir internet», punto de acceso, cable de red) ----
    private fun startServer(s: Settings) {
        stopServer()
        pool.execute {
            var ss: ServerSocket? = null
            try {
                ss = ServerSocket(s.port); server = ss
                PrinterState.setError(null); PrinterState.setRunning(true)
                while (!ss.isClosed) { val c = ss.accept(); pool.execute { handle(c, s) } }
            } catch (e: Exception) {
                // si el socket lo cerramos nosotros (reinicio o parada) no es un error
                if (ss?.isClosed != true) PrinterState.setError("No se pudo abrir el puerto ${s.port}: ${e.message}")
            } finally {
                // un reinicio ya puso un servidor nuevo: no pisar su estado
                if (server === ss || server == null && ss == null) { server = null; PrinterState.setRunning(false) }
            }
        }
    }

    private fun handle(c: Socket, s: Settings) {
        c.use {
            ConnectionHandler.serve(Channel.WIFI, c.inetAddress.hostAddress ?: "?", c.getInputStream(), c.getOutputStream(),
                s.codePage, PrinterState, { PrinterState.faults.value })
        }
    }

    private fun stopServer() { runCatching { server?.close() }; server = null; PrinterState.setRunning(false) }

    // ---- IPP ----
    private val ippSink = IppSink { doc ->
        val f = PrinterState.faults.value
        if (doc.format == "application/pdf") {
            val tmp = File(cacheDir, "ipp-${System.nanoTime()}.pdf")
            try { tmp.writeBytes(doc.data); PdfTickets.deliver(applicationContext, tmp, Channel.IPP, doc.origin) } finally { tmp.delete() }
        } else {
            // datos crudos (ESC/POS), por ejemplo desde una cola «raw» de CUPS o de Windows
            ConnectionHandler.serve(Channel.IPP, doc.origin, ByteArrayInputStream(doc.data), object : OutputStream() { override fun write(b: Int) {} },
                PrinterState.settings.value.codePage, PrinterState, { PrinterState.faults.value })
            f.reason()?.let { it.replaceFirstChar { c -> c.uppercase() } + " (simulador)" }
        }
    }

    private fun startIpp(s: Settings) {
        stopIpp()
        if (!s.ippEnabled) { PrinterState.ippUpdate { IppStatus() }; return }
        pool.execute {
            val srv = IppServer(pool, ippSink, { IppInfo.from(PrinterState.faults.value) },
                { origin, event, bytes -> PrinterState.log(Channel.IPP, origin, event, bytes) })
            try {
                val p = srv.start(s.ippPort)
                ipp = srv
                PrinterState.ippUpdate { IppStatus(listening = true, port = p) }
                advertiseIpp(p)
            } catch (e: IOException) {
                PrinterState.ippUpdate { IppStatus(error = "No se pudo abrir el puerto ${s.ippPort}: ${e.message}") }
            }
        }
    }

    /** Anuncia la impresora en la red (mDNS «_ipp._tcp») para que Android, Windows y Linux la encuentren solos. */
    private fun advertiseIpp(port: Int) {
        try {
            val info = NsdServiceInfo().apply {
                serviceName = "Impresora Virtual"; serviceType = "_ipp._tcp"; this.port = port
                setAttribute("txtvers", "1"); setAttribute("qtotal", "1"); setAttribute("rp", "ipp/print")
                setAttribute("ty", "Impresora Virtual"); setAttribute("product", "(Impresora Virtual)")
                setAttribute("pdl", "application/pdf,application/octet-stream,text/plain")
                setAttribute("Color", "F"); setAttribute("Duplex", "F"); setAttribute("note", "Pruebas de punto de venta")
            }
            val l = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(i: NsdServiceInfo) { PrinterState.ippUpdate { it.copy(advertised = true) } }
                override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) { PrinterState.ippUpdate { it.copy(advertised = false) } }
                override fun onServiceUnregistered(i: NsdServiceInfo) { PrinterState.ippUpdate { it.copy(advertised = false) } }
                override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
            }
            val m = getSystemService(NsdManager::class.java)
            nsd = m; nsdListener = l
            m.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (_: Exception) { /* sin mDNS se puede imprimir igual escribiendo la dirección a mano */ }
    }

    private fun stopIpp() {
        runCatching { nsdListener?.let { nsd?.unregisterService(it) } }
        nsdListener = null
        runCatching { ipp?.stop() }; ipp = null
        PrinterState.ippUpdate { IppStatus() }
    }

    private fun stopAll() {
        stopServer(); stopIpp(); bt?.stop(); ble?.stop()
        BtName.restore(applicationContext)
        unregister()
        PrinterState.btUpdate { it.copy(discoverableUntil = 0L) }
    }

    private fun unregister() { if (receiverOn) { runCatching { unregisterReceiver(btReceiver) }; receiverOn = false } }

    override fun onDestroy() { stopAll(); PrinterState.onTicket = null; pool.shutdownNow(); super.onDestroy() }

    companion object {
        const val ACTION_STOP = "stop"
        /** Inicia el servicio, o lo reinicia con los ajustes nuevos si ya estaba activo. */
        fun start(c: Context) { val i = Intent(c, PrinterService::class.java); if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i) }
        fun stop(c: Context) { c.startService(Intent(c, PrinterService::class.java).setAction(ACTION_STOP)) }
    }
}
