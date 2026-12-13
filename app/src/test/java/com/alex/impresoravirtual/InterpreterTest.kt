package com.alex.impresoravirtual

import com.alex.impresoravirtual.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class InterpreterTest {
    private class Rec : TicketSink {
        val tickets = mutableListOf<NewTicket>(); val events = mutableListOf<String>()
        override fun add(t: NewTicket) { tickets.add(t) }
        override fun log(channel: Channel, origin: String, event: String, bytes: Int) { events.add(event) }
    }

    private fun comanda(): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(byteArrayOf(0x1B, 0x40, 0x1B, 0x45, 1)); o.write("Ca\u00f1a\n".toByteArray(charset("CP858")))
        o.write(byteArrayOf(0x1D, 0x28, 0x6B, 6, 0, 49, 80, 48, 'h'.code.toByte(), 'i'.code.toByte(), '!'.code.toByte(), 0x1D, 0x28, 0x6B, 3, 0, 49, 81, 48))
        o.write(byteArrayOf(0x10, 0x04, 1, 0x1D, 0x56, 66, 0))
        return o.toByteArray()
    }

    private fun serve(data: ByteArray, f: Faults = Faults()): Pair<Rec, ByteArray> {
        val rec = Rec(); val out = ByteArrayOutputStream()
        ConnectionHandler.serve(Channel.BLUETOOTH, "t", data.inputStream(), out, "CP858", rec, { f })
        return rec to out.toByteArray()
    }

    @Test fun comandaConEnieQrYCorte() {
        val ip = EscPosInterpreter("CP858"); val r = ip.feed(comanda())
        assertTrue(ip.items.any { it is TicketItem.Line && it.text == "Ca\u00f1a" && it.bold })
        assertTrue(ip.items.any { it is TicketItem.Qr && it.data == "hi!" })
        assertTrue(ip.items.any { it is TicketItem.Cut })
        assertEquals(1, r.size)
    }

    @Test fun mismoResultadoSinImportarComoLleganLosBytes() {
        val whole = EscPosInterpreter("CP858").also { it.feed(comanda()) }.items.toString()
        val byByte = EscPosInterpreter("CP858").also { ip -> comanda().forEach { ip.feed(byteArrayOf(it)) } }.items.toString()
        assertEquals(whole, byByte)
    }

    @Test fun lineaPartidaEntreLecturasSigueSiendoUnaLinea() {
        val ip = EscPosInterpreter("CP858")
        ip.feed("Hola ".toByteArray()); ip.feed("mundo\n".toByteArray())
        assertEquals(listOf("Hola mundo"), ip.items.filterIsInstance<TicketItem.Line>().map { it.text })
    }

    @Test fun separaTicketsPorCorteYGuardaBytesCrudos() {
        val (rec, _) = serve(comanda() + comanda())
        assertEquals(2, rec.tickets.size)
        assertTrue(rec.tickets.all { it.raw.contentEquals(comanda()) })
        assertEquals(listOf("conectó", "cerró"), rec.events)
    }

    @Test fun papelAgotadoResponde0x1AYMarcaElTicket() {
        val (rec, out) = serve(byteArrayOf(0x10, 4, 1) + "x\n".toByteArray() + byteArrayOf(0x1D, 0x56, 0), Faults(paperOut = true))
        assertEquals(0x1A, out[0].toInt())
        assertEquals("NO IMPRESO: papel agotado", rec.tickets[0].note)
    }

    @Test fun rechazoNoEntregaNada() {
        val (rec, _) = serve(comanda(), Faults(rejectConnections = true))
        assertTrue(rec.tickets.isEmpty())
        assertEquals(listOf("rechazada (simulada)"), rec.events)
    }

    @Test fun hexDumpYDescripcion() {
        assertTrue(TicketText.hexDump(byteArrayOf(0x1B, 0x40)).startsWith("0000  1B 40 "))
        val ip = EscPosInterpreter("CP858"); ip.feed(comanda())
        assertTrue(TicketText.describe(ip.items).any { it.startsWith("QR") })
    }
}
