package com.alex.impresoravirtual.core

import java.nio.charset.Charset

/** Elementos que produce el intérprete. Independiente de Android para poder probarlo en JVM. */
sealed class TicketItem {
    data class Line(val text: String, val bold: Boolean, val underline: Boolean,
                    val dw: Boolean, val dh: Boolean, val align: Int) : TicketItem()
    data class Cut(val partial: Boolean) : TicketItem()
    object Drawer : TicketItem()
    data class Barcode(val type: Int, val data: String, val align: Int) : TicketItem()
    data class Qr(val data: String, val align: Int) : TicketItem()
    data class Raster(val widthPx: Int, val heightPx: Int, val bits: BooleanArray, val align: Int) : TicketItem()
}

class EscPosInterpreter(private var codePage: String = "CP858") {
    val items = mutableListOf<TicketItem>()
    val unknown = mutableListOf<String>()
    private val buf = java.io.ByteArrayOutputStream()
    private var bold = false; private var underline = false
    private var dw = false; private var dh = false; private var align = 0
    private var qrData = ""
    /** Bytes de un comando que llegó incompleto; se completan con la siguiente lectura. */
    private var pending = ByteArray(0)
    private var fed = 0L
    /** Tras una banda ESC * el avance de línea que la acompaña no debe dejar un hueco entre bandas. */
    private var skipLf = false
    /** Posición absoluta (exclusiva) en el flujo donde termina cada corte de papel, en orden. */
    val cutEnds = ArrayDeque<Long>()
    /** Fallos simulados vigentes; se consulta en cada respuesta de estado. */
    var faults: () -> Faults = { Faults() }

    private fun cs(): Charset = try { Charset.forName(codePage) } catch (e: Exception) { Charsets.ISO_8859_1 }

    fun setCodePage(name: String) { codePage = name }

    private fun flush(force: Boolean = false) {
        if (buf.size() == 0 && !force) return
        items.add(TicketItem.Line(String(buf.toByteArray(), cs()), bold, underline, dw, dh, align))
        buf.reset()
    }

    /** Respuesta a DLE EOT n según los fallos simulados (bits según la especificación ESC/POS). */
    private fun statusFor(n: Int): Byte {
        val f = faults()
        var v = 0x12
        when (n) {
            1 -> if (f.offline || f.coverOpen || f.paperOut) v = v or 0x08      // fuera de línea
            2 -> { if (f.coverOpen) v = v or 0x04; if (f.paperOut) v = v or 0x20 } // causa: tapa / fin de papel
            4 -> if (f.paperOut) v = v or 0x0C or 0x60                          // sensores de papel
        }
        return v.toByte()
    }
    /** Respuesta a GS r 1: sensores de papel (0x0F = sin papel). */
    private fun paperFor(): Byte = if (faults().paperOut) 0x0F else 0

    fun feed(input: ByteArray): List<ByteArray> {
        val dataStart = fed - pending.size
        fed += input.size
        val data = if (pending.isEmpty()) input else pending + input
        pending = ByteArray(0)
        val replies = mutableListOf<ByteArray>()
        var i = 0
        fun u(k: Int) = if (k < data.size) data[k].toInt() and 0xFF else -1
        while (i < data.size) {
            val b = u(i)
            if (b == 0x1B || b == 0x1D || b == 0x10) {
                val n = needed(data, i)
                if (n < 0 || i + n > data.size) { // comando incompleto: esperar más bytes
                    if (data.size - i <= MAX_PENDING) pending = data.copyOfRange(i, data.size)
                    else unknown.add("comando descartado (demasiado grande)")
                    break
                }
            }
            if (b != 0x0A && b != 0x0D) { /* cualquier otra cosa corta la racha de bandas */ if (!(b == 0x1B && u(i + 1) == 0x2A)) skipLf = false }
            when (b) {
                0x0A -> { if (skipLf) skipLf = false else flush(true); i++ }
                0x0D -> i++
                0x1B -> { // ESC
                    val c = u(i + 1)
                    when (c) {
                        0x40 -> { flush(); bold = false; underline = false; dw = false; dh = false; align = 0; i += 2 }
                        0x45 -> { flush(); bold = u(i + 2) and 1 == 1; i += 3 }
                        0x2D -> { flush(); underline = (u(i + 2) and 3) != 0; i += 3 }
                        0x61 -> { flush(); align = (u(i + 2) and 3).coerceAtMost(2); i += 3 }
                        0x74 -> { codePage = codePageFor(u(i + 2)); i += 3 }
                        0x70 -> { flush(); items.add(TicketItem.Drawer); i += 5 }
                        0x64 -> { flush(); repeat(u(i + 2).coerceAtLeast(0)) { items.add(TicketItem.Line("", bold, underline, dw, dh, align)) }; i += 3 }
                        0x4A -> { i += 3 }
                        0x32 -> { i += 2 }
                        0x33 -> { i += 3 }
                        0x21 -> { flush(); val m = u(i + 2); bold = m and 8 != 0; dh = m and 16 != 0; dw = m and 32 != 0; underline = m and 128 != 0; i += 3 }
                        0x2A -> { // ESC * m nL nH d...
                            val m = u(i + 2); val n = u(i + 3) + 256 * u(i + 4)
                            val alto = if (m >= 32) 24 else 8
                            val bytesPerCol = alto / 8
                            val total = n * bytesPerCol
                            // Cada columna son 8 o 24 puntos en vertical (el bit más alto es el de arriba).
                            if (n > 0 && (m == 0 || m == 1 || m == 32 || m == 33)) {
                                val bits = BooleanArray(n * alto)
                                for (x in 0 until n) for (y in 0 until alto) {
                                    val byte = u(i + 5 + x * bytesPerCol + y / 8)
                                    if (byte >= 0) bits[y * n + x] = (byte shr (7 - y % 8)) and 1 == 1
                                }
                                flush(); items.add(TicketItem.Raster(n, alto, bits, align))
                                skipLf = true
                            } else unknown.add("ESC * modo %d".format(m))
                            i += 5 + total
                        }
                        else -> { unknown.add("ESC %02X".format(c)); i += 2 }
                    }
                }
                0x1D -> { // GS
                    val c = u(i + 1)
                    when (c) {
                        0x21 -> { flush(); val m = u(i + 2); dw = (m shr 4) > 0; dh = (m and 15) > 0; i += 3 }
                        0x56 -> { // corte
                            flush(); val m = u(i + 2)
                            items.add(TicketItem.Cut(m == 1 || m == 49 || m == 66 || m == 65))
                            i += if (m == 65 || m == 66) 4 else 3
                            cutEnds.addLast(dataStart + i)
                        }
                        0x6B -> { // código de barras
                            val m = u(i + 2)
                            if (m <= 6) { // formato A, termina en NUL
                                var j = i + 3; val sb = StringBuilder()
                                while (j < data.size && u(j) != 0) { sb.append(u(j).toChar()); j++ }
                                flush(); items.add(TicketItem.Barcode(m, sb.toString(), align)); i = j + 1
                            } else { // formato B, longitud
                                val n = u(i + 3); val sb = StringBuilder()
                                for (k in 0 until n) sb.append(u(i + 4 + k).toChar())
                                flush(); items.add(TicketItem.Barcode(m, sb.toString(), align)); i += 4 + n
                            }
                        }
                        0x28 -> { // GS ( k  (QR) 
                            val f = u(i + 2)
                            if (f == 0x6B) {
                                val len = u(i + 3) + 256 * u(i + 4)
                                val cn = u(i + 5); val fn = u(i + 6)
                                if (cn == 49 && fn == 80) qrData = String(data, i + 8, (len - 3).coerceAtLeast(0), Charsets.UTF_8)
                                if (cn == 49 && fn == 81) { flush(); items.add(TicketItem.Qr(qrData, align)) }
                                i += 5 + len
                            } else { unknown.add("GS ( %02X".format(f)); i += 5 + u(i + 3) + 256 * u(i + 4) }
                        }
                        0x76 -> { // GS v 0 raster
                            val xL = u(i + 4); val xH = u(i + 5); val yL = u(i + 6); val yH = u(i + 7)
                            val wb = xL + 256 * xH; val h = yL + 256 * yH
                            val bits = BooleanArray(wb * 8 * h)
                            for (y in 0 until h) for (x in 0 until wb * 8) {
                                val byte = u(i + 8 + y * wb + x / 8)
                                if (byte >= 0) bits[y * wb * 8 + x] = (byte shr (7 - x % 8)) and 1 == 1
                            }
                            flush(); items.add(TicketItem.Raster(wb * 8, h, bits, align))
                            i += 8 + wb * h
                        }
                        0x72 -> { val n = u(i + 2); if (n == 1 || n == 49) replies.add(byteArrayOf(paperFor())) else replies.add(byteArrayOf(0)); i += 3 }
                        0x68, 0x77, 0x48, 0x66 -> i += 3
                        else -> { unknown.add("GS %02X".format(c)); i += 2 }
                    }
                }
                0x10 -> { // DLE EOT n
                    if (u(i + 1) == 0x04) { replies.add(byteArrayOf(statusFor(u(i + 2)))); i += 3 } else i += 2
                }
                else -> { if (b >= 0x20 || b == 0x09) buf.write(b); i++ }
            }
        }
        return replies
    }

    /** Cierra la línea que quedó sin salto de línea (fin de conexión). */
    fun finish() { pending = ByteArray(0); flush() }

    /**
     * Bytes que necesita el comando que empieza en [i] para estar completo,
     * o -1 si todavía no hay bytes suficientes para saberlo.
     */
    private fun needed(d: ByteArray, i: Int): Int {
        fun u(k: Int) = if (k < d.size) d[k].toInt() and 0xFF else -1
        val c = u(i + 1)
        if (c < 0) return -1
        return when (u(i)) {
            0x1B -> when (c) {
                0x40, 0x32 -> 2
                0x45, 0x2D, 0x61, 0x74, 0x64, 0x4A, 0x33, 0x21 -> 3
                0x70 -> 5
                0x2A -> if (u(i + 4) < 0) -1 else 5 + (u(i + 3) + 256 * u(i + 4)) * (if (u(i + 2) >= 32) 3 else 1)
                else -> 2
            }
            0x1D -> when (c) {
                0x21, 0x72, 0x68, 0x77, 0x48, 0x66 -> 3
                0x56 -> { val m = u(i + 2); if (m < 0) -1 else if (m == 65 || m == 66) 4 else 3 }
                0x6B -> {
                    val m = u(i + 2)
                    if (m < 0) -1
                    else if (m <= 6) { var j = i + 3; while (j < d.size && u(j) != 0) j++; if (j >= d.size) -1 else j + 1 - i }
                    else { val n = u(i + 3); if (n < 0) -1 else 4 + n }
                }
                0x28 -> if (u(i + 4) < 0) -1 else 5 + u(i + 3) + 256 * u(i + 4)
                0x76 -> if (u(i + 7) < 0) -1 else 8 + (u(i + 4) + 256 * u(i + 5)) * (u(i + 6) + 256 * u(i + 7))
                else -> 2
            }
            else -> if (c == 0x04) 3 else 2 // DLE
        }
    }

    companion object {
        private const val MAX_PENDING = 4_000_000
        fun codePageFor(n: Int) = when (n) {
            0 -> "CP437"; 2 -> "CP850"; 19 -> "CP858"; 16 -> "windows-1252"; 6 -> "CP860"; else -> "CP858"
        }
    }
}
