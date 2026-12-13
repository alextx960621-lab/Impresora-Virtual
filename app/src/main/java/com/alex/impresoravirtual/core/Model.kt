package com.alex.impresoravirtual.core

/** Canal por el que llegan los bytes. */
enum class Channel(val label: String) {
    WIFI("WiFi"), BLUETOOTH("Bluetooth"), BLE("BLE"), FILE("Archivo"),
    SYSTEM("Impresión de Android"), IPP("IPP")
}

/** Fallos que la impresora simula para probar cómo reacciona el punto de venta. */
data class Faults(
    val paperOut: Boolean = false,          // papel agotado
    val coverOpen: Boolean = false,         // tapa abierta
    val offline: Boolean = false,           // impresora sin conexión
    val slowMs: Int = 0,                    // retraso antes de procesar/responder cada trozo
    val dropAfterBytes: Int = 0,            // corta la conexión tras N bytes (0 = nunca)
    val rejectConnections: Boolean = false  // rechaza toda conexión nueva
) {
    /** Con alguno de estos fallos una impresora real no imprime. */
    val notPrinting get() = paperOut || coverOpen || offline
    fun reason(): String? = when {
        paperOut -> "papel agotado"; coverOpen -> "tapa abierta"; offline -> "impresora sin conexión"; else -> null
    }
}

/** Perfil de impresora: cambia ancho, codificación y nombre Bluetooth de una vez. */
data class Profile(val name: String, val cols: Int, val codePage: String, val btName: String) {
    companion object {
        val ALL = listOf(
            Profile("Térmica 58 mm", 32, "CP858", "Impresora-58"),
            Profile("Térmica 80 mm", 48, "CP858", "Impresora-80"),
            Profile("Barata 80 mm (CP437)", 48, "CP437", "BT-Printer"),
        )
    }
}

/**
 * Servicio BLE que la Impresora Virtual publica. Son los mismos que reconoce POS Control (BleSerialPlugin) y las marcas
 * más comunes de impresoras portátiles. [write] es la característica donde llegan los bytes y [notify] la de respuestas
 * (en algunas marcas es la misma).
 */
data class BleProfile(val name: String, val service: java.util.UUID, val write: java.util.UUID, val notify: java.util.UUID) {
    companion object {
        private fun u(s: String) = java.util.UUID.fromString(s)
        private fun short(v: String) = u("0000$v-0000-1000-8000-00805f9b34fb")
        val ALL = listOf(
            BleProfile("ISSC (el más común)", u("49535343-fe7d-4ae5-8fa9-9fafd205e455"), u("49535343-8841-43f4-a8d4-ecbe34729bb3"), u("49535343-1e4d-4bd9-ba61-23c647249616")),
            BleProfile("18F0 (portátiles baratas)", short("18f0"), short("2af1"), short("2af0")),
            BleProfile("FFE0 (módulos serie)", short("ffe0"), short("ffe1"), short("ffe1")),
            BleProfile("FF00", short("ff00"), short("ff02"), short("ff01")),
            BleProfile("E781 (Phomemo y similares)", u("e7810a71-73ae-499d-8c15-faa9aef0c3f2"), u("bef8d6c9-9c21-4c9e-b632-bd58c1009f9f"), u("bef8d6c9-9c21-4c9e-b632-bd58c1009f9f")),
        )
        fun byName(n: String) = ALL.firstOrNull { it.name == n } ?: ALL[0]
    }
}

/** Ticket recién terminado, antes de tener id. */
class NewTicket(val channel: Channel, val origin: String, val items: List<TicketItem>,
                val raw: ByteArray, val codePage: String, val note: String?)

class Ticket(val id: Long, val time: Long, val channel: Channel, val origin: String,
             val items: List<TicketItem>, val raw: ByteArray, val codePage: String, val note: String?) {
    val bytes get() = raw.size
}

data class ConnEvent(val time: Long, val channel: Channel, val origin: String, val event: String, val bytes: Int)

/** Destino de lo que llega por un canal: tickets terminados y registro de conexiones. */
interface TicketSink {
    fun add(t: NewTicket)
    fun log(channel: Channel, origin: String, event: String, bytes: Int)
}

/** Persistencia del historial (la implementa HistoryDb en Android). */
interface HistoryStore {
    fun saveTicket(t: NewTicket, time: Long): Long
    fun saveConn(e: ConnEvent)
    fun loadTickets(limit: Int): List<Ticket>
    fun loadConns(limit: Int): List<ConnEvent>
    fun deleteTicket(id: Long)
    fun deleteAllTickets()
}
