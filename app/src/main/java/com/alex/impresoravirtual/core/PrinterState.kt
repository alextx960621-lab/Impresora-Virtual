package com.alex.impresoravirtual.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.ByteArrayInputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface

data class Settings(
    val port: Int = 9100, val cols: Int = 32, val keepScreenOn: Boolean = true, val codePage: String = "CP858",
    val btEnabled: Boolean = true,            // recibir también por Bluetooth
    val btName: String = "Impresora-Virtual", // nombre del servicio SPP y, si btRename, del teléfono
    val btRename: Boolean = true,             // renombrar el Bluetooth del teléfono mientras escucha
    val alertSound: Boolean = false,          // pitido al recibir un ticket
    val alertVibrate: Boolean = false,        // vibración al recibir un ticket
    val bleEnabled: Boolean = true,           // anunciarse también como impresora BLE
    val bleProfile: String = BleProfile.ALL[0].name, // servicio BLE que se publica
    val ippEnabled: Boolean = true,           // servidor IPP (impresión de red estándar)
    val ippPort: Int = 6310                   // 631 está reservado en Android: se usa otro y se anuncia por mDNS
)

/** Estado del canal Bluetooth para la pantalla. */
data class BtStatus(
    val supported: Boolean = true,
    val adapterOn: Boolean = false,
    val hasPermission: Boolean = true,
    val listening: Boolean = false,
    val deviceName: String? = null,      // nombre con el que otros teléfonos ven este equipo
    val discoverableUntil: Long = 0L,    // 0 = no visible
    val error: String? = null,
    val bleListening: Boolean = false,   // anunciándose como impresora BLE
    val bleError: String? = null,
    val bleProfile: String = ""
)

/** Servidor IPP (impresión de red estándar). */
data class IppStatus(val listening: Boolean = false, val port: Int = 0, val advertised: Boolean = false, val error: String? = null)

data class BtClient(val name: String, val address: String, val since: Long)

object PrinterState : TicketSink {
    private val _tickets = MutableStateFlow<List<Ticket>>(emptyList())
    val tickets: StateFlow<List<Ticket>> = _tickets
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error
    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings
    private val _faults = MutableStateFlow(Faults())
    val faults: StateFlow<Faults> = _faults
    private val _bt = MutableStateFlow(BtStatus())
    val bt: StateFlow<BtStatus> = _bt
    private val _ipp = MutableStateFlow(IppStatus())
    val ipp: StateFlow<IppStatus> = _ipp
    private val _btClients = MutableStateFlow<List<BtClient>>(emptyList())
    val btClients: StateFlow<List<BtClient>> = _btClients
    private val _conns = MutableStateFlow<List<ConnEvent>>(emptyList())
    val conns: StateFlow<List<ConnEvent>> = _conns

    @Volatile private var store: HistoryStore? = null
    private var nextId = 1L
    /** Lo pone el servicio: aviso sonoro/vibración al llegar un ticket. */
    @Volatile var onTicket: ((Ticket) -> Unit)? = null

    fun setRunning(v: Boolean) { _running.value = v }
    fun setError(e: String?) { _error.value = e }

    /** Abre el historial (una sola vez) y carga lo guardado. Llamar desde la actividad y el servicio. */
    @Synchronized fun init(ctx: Context) {
        if (store != null) return
        val db = HistoryDb(ctx); store = db
        Thread({
            try {
                val old = db.loadTickets(200); val oldConns = db.loadConns(200)
                synchronized(this) {
                    _tickets.value = (_tickets.value + old).distinctBy { it.id }.sortedByDescending { it.id }
                    _conns.value = (_conns.value + oldConns).sortedByDescending { it.time }.take(200)
                }
            } catch (_: Exception) { }
        }, "history-load").start()
    }

    @Synchronized override fun add(t: NewTicket) {
        if (t.items.isEmpty()) return
        val now = System.currentTimeMillis()
        val id = try { store?.saveTicket(t, now) } catch (_: Exception) { null } ?: nextId++
        val ticket = Ticket(id, now, t.channel, t.origin, t.items, t.raw, t.codePage, t.note)
        _tickets.value = (listOf(ticket) + _tickets.value).take(200)
        onTicket?.invoke(ticket)
    }

    @Synchronized override fun log(channel: Channel, origin: String, event: String, bytes: Int) {
        val e = ConnEvent(System.currentTimeMillis(), channel, origin, event, bytes)
        try { store?.saveConn(e) } catch (_: Exception) { }
        _conns.value = (listOf(e) + _conns.value).take(200)
    }

    fun delete(id: Long) {
        _tickets.update { l -> l.filter { it.id != id } }
        Thread { try { store?.deleteTicket(id) } catch (_: Exception) { } }.start()
    }
    fun clear() {
        _tickets.value = emptyList()
        Thread { try { store?.deleteAllTickets() } catch (_: Exception) { } }.start()
    }

    /** Vuelve a "recibir" unos bytes (.bin guardado o un ticket del historial) como si llegaran por archivo. */
    fun replay(raw: ByteArray, label: String) {
        val cp = _settings.value.codePage
        Thread({
            ConnectionHandler.serve(Channel.FILE, label, ByteArrayInputStream(raw), object : OutputStream() { override fun write(b: Int) {} },
                cp, this, { Faults() })
        }, "replay").start()
    }

    // ---- Bluetooth ----
    fun btUpdate(f: (BtStatus) -> BtStatus) { _bt.update(f) }
    fun ippUpdate(f: (IppStatus) -> IppStatus) { _ipp.update(f) }
    fun btClientConnected(c: BtClient) { _btClients.update { l -> l.filter { it.address != c.address } + c } }
    fun btClientDisconnected(address: String) { _btClients.update { l -> l.filter { it.address != address } } }
    fun btClientsClear() { _btClients.value = emptyList() }

    fun load(ctx: Context) {
        val p = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val d = Settings()
        _settings.value = Settings(
            p.getInt("port", d.port), p.getInt("cols", d.cols), p.getBoolean("keep", d.keepScreenOn),
            p.getString("cp", d.codePage) ?: d.codePage,
            p.getBoolean("btOn", d.btEnabled), p.getString("btName", d.btName) ?: d.btName,
            p.getBoolean("btRename", d.btRename), p.getBoolean("aSound", d.alertSound), p.getBoolean("aVib", d.alertVibrate),
            p.getBoolean("bleOn", d.bleEnabled), p.getString("bleProfile", d.bleProfile) ?: d.bleProfile,
            p.getBoolean("ippOn", d.ippEnabled), p.getInt("ippPort", d.ippPort))
        _faults.value = Faults(p.getBoolean("fPaper", false), p.getBoolean("fCover", false), p.getBoolean("fOff", false),
            p.getInt("fSlow", 0), p.getInt("fDrop", 0), p.getBoolean("fReject", false))
    }
    fun save(ctx: Context, s: Settings) {
        _settings.value = s
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit()
            .putInt("port", s.port).putInt("cols", s.cols).putBoolean("keep", s.keepScreenOn)
            .putString("cp", s.codePage).putBoolean("btOn", s.btEnabled)
            .putString("btName", s.btName).putBoolean("btRename", s.btRename)
            .putBoolean("aSound", s.alertSound).putBoolean("aVib", s.alertVibrate)
            .putBoolean("bleOn", s.bleEnabled).putString("bleProfile", s.bleProfile)
            .putBoolean("ippOn", s.ippEnabled).putInt("ippPort", s.ippPort).apply()
    }
    /** Los fallos simulados se aplican de inmediato, también a conexiones ya abiertas. */
    fun saveFaults(ctx: Context, f: Faults) {
        _faults.value = f
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit()
            .putBoolean("fPaper", f.paperOut).putBoolean("fCover", f.coverOpen).putBoolean("fOff", f.offline)
            .putInt("fSlow", f.slowMs).putInt("fDrop", f.dropAfterBytes).putBoolean("fReject", f.rejectConnections).apply()
    }

    /** Direcciones IPv4 del teléfono con su origen: WiFi, cable USB (compartir internet), punto de acceso o cable de red. */
    fun localAddresses(): List<Pair<String, String>> = try {
        NetworkInterface.getNetworkInterfaces().toList().flatMap { ni ->
            val n = ni.name.lowercase()
            val via = when {
                n.startsWith("rndis") || n.startsWith("usb") || n.startsWith("ncm") -> "USB"
                n.startsWith("wlan") -> "WiFi"
                n.startsWith("ap") || n.startsWith("swlan") -> "punto de acceso"
                n.startsWith("eth") -> "cable de red"
                else -> n
            }
            ni.inetAddresses.toList().filter { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }
                .mapNotNull { it.hostAddress }.map { via to it }
        }
    } catch (e: Exception) { emptyList() }

    /** Primera dirección (para mostrar en el estado y en los ajustes). */
    fun localIp(): String = localAddresses().firstOrNull()?.second ?: "sin red"
}
