package com.alex.impresoravirtual.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Lógica común de WiFi, Bluetooth y archivos: lee bytes de una conexión, los pasa por el intérprete ESC/POS,
 * contesta las consultas de estado y entrega cada ticket (un corte de papel lo cierra) con sus bytes crudos.
 * Aplica los fallos simulados. Kotlin puro: se prueba en la JVM sin Android.
 */
object ConnectionHandler {
    fun serve(channel: Channel, origin: String, input: InputStream, output: OutputStream,
              codePage: String, sink: TicketSink, faults: () -> Faults = { Faults() }, bufferSize: Int = 4096) {
        if (faults().rejectConnections) { sink.log(channel, origin, "rechazada (simulada)", 0); return }
        sink.log(channel, origin, "conectó", 0)

        val interp = EscPosInterpreter(codePage).also { it.faults = faults }
        val raw = ByteArrayOutputStream()   // bytes que aún no pertenecen a un ticket entregado
        var rawBase = 0L                     // posición absoluta del primer byte de raw
        var total = 0
        var dropped = false

        fun note(): String? = faults().reason()?.let { "NO IMPRESO: $it" }

        try {
            val buf = ByteArray(bufferSize)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                val chunk = buf.copyOf(n)
                total += n
                val slow = faults().slowMs
                if (slow > 0) try { Thread.sleep(slow.toLong()) } catch (_: InterruptedException) { }
                raw.write(chunk)
                for (r in interp.feed(chunk)) { output.write(r); output.flush() }
                // cada corte de papel cierra un ticket; lo que viene después empieza otro
                while (true) {
                    val k = interp.items.indexOfFirst { it is TicketItem.Cut }
                    if (k < 0) break
                    val part = interp.items.subList(0, k + 1).toList()
                    repeat(k + 1) { interp.items.removeAt(0) }
                    val end = interp.cutEnds.removeFirst()
                    val all = raw.toByteArray()
                    val len = (end - rawBase).toInt().coerceIn(0, all.size)
                    sink.add(NewTicket(channel, origin, part, all.copyOfRange(0, len), codePage, note()))
                    raw.reset(); raw.write(all, len, all.size - len); rawBase = end
                }
                val limit = faults().dropAfterBytes
                if (limit > 0 && total >= limit) { dropped = true; break }
            }
        } catch (_: IOException) { /* conexión cortada: se entrega lo recibido */ }
        interp.finish()
        if (interp.items.isNotEmpty()) {
            val why = if (dropped) "DESCONEXIÓN SIMULADA a mitad de ticket" else note()
            sink.add(NewTicket(channel, origin, interp.items.toList(), raw.toByteArray(), codePage, why))
        }
        sink.log(channel, origin, if (dropped) "cortada (simulada)" else "cerró", total)
    }
}
