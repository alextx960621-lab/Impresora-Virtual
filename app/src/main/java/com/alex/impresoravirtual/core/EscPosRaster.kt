package com.alex.impresoravirtual.core

import java.io.ByteArrayOutputStream

/** Convierte una imagen en blanco y negro en comandos ESC/POS (GS v 0 en bloques de 128 filas) con corte al final. Kotlin puro. */
object EscPosRaster {
    private const val BAND = 128

    /** [bits]: true = punto negro, [w] x [h]. Devuelve los bytes de un ticket: imagen alineada a la izquierda y corte. */
    fun encode(bits: BooleanArray, w: Int, h: Int, cut: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x1B, 0x40))
        val wb = (w + 7) / 8
        var y0 = 0
        while (y0 < h) {
            val rows = minOf(BAND, h - y0)
            out.write(byteArrayOf(0x1D, 0x76, 0x30, 0, (wb and 0xFF).toByte(), (wb shr 8).toByte(), (rows and 0xFF).toByte(), (rows shr 8).toByte()))
            for (y in y0 until y0 + rows) for (bx in 0 until wb) {
                var v = 0
                for (k in 0 until 8) { val x = bx * 8 + k; if (x < w && bits[y * w + x]) v = v or (0x80 shr k) }
                out.write(v)
            }
            y0 += rows
        }
        if (cut) out.write(byteArrayOf(0x1B, 0x64, 3, 0x1D, 0x56, 0x42, 0))
        return out.toByteArray()
    }

    /** Pasa píxeles ARGB a blanco/negro: un punto es negro si su luminosidad (con fondo blanco) es menor que [corte]. */
    fun threshold(argb: IntArray, corte: Int = 190): BooleanArray = BooleanArray(argb.size) { i ->
        val c = argb[i]
        val a = (c ushr 24) / 255.0
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        (0.299 * r + 0.587 * g + 0.114 * b) * a + 255 * (1 - a) < corte
    }
}
