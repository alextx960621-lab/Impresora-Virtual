package com.alex.impresoravirtual.core

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Puntos negros (true) de una imagen de [width] x [height]. */
class BitGrid(val width: Int, val height: Int, val bits: BooleanArray)

/** Convierte los datos de un QR o de un código de barras ESC/POS en puntos que se pueden dibujar. */
object CodeImages {
    private fun grid(m: BitMatrix): BitGrid {
        val w = m.width; val h = m.height
        val bits = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) bits[y * w + x] = m.get(x, y)
        return BitGrid(w, h, bits)
    }

    private val hints = mapOf<EncodeHintType, Any>(
        EncodeHintType.MARGIN to 0,
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        EncodeHintType.CHARACTER_SET to "UTF-8"
    )

    /** QR sin margen; null si el texto no cabe en un QR. */
    fun qr(data: String): BitGrid? = try {
        if (data.isEmpty()) null else grid(MultiFormatWriter().encode(data, BarcodeFormat.QR_CODE, 0, 0, hints))
    } catch (_: Exception) { null }

    /** Formato ZXing según el tipo de GS k (funciones A: 0–6, funciones B: 65–73). */
    fun formatOf(type: Int): BarcodeFormat? = when (type) {
        0, 65 -> BarcodeFormat.UPC_A
        1, 66 -> BarcodeFormat.UPC_E
        2, 67 -> BarcodeFormat.EAN_13
        3, 68 -> BarcodeFormat.EAN_8
        4, 69 -> BarcodeFormat.CODE_39
        5, 70 -> BarcodeFormat.ITF
        6, 71 -> BarcodeFormat.CODABAR
        72 -> BarcodeFormat.CODE_93
        73 -> BarcodeFormat.CODE_128
        else -> null
    }

    /**
     * En CODE128 ESC/POS los datos empiezan con «{A», «{B» o «{C» (juego de caracteres).
     * En «{C» cada byte es un par de dígitos (0–99), no un carácter.
     */
    fun code128Text(data: String): String {
        if (data.length >= 2 && data[0] == '{' && data[1] in "ABC") {
            val rest = data.substring(2)
            return if (data[1] == 'C') rest.map { "%02d".format(it.code % 100) }.joinToString("") else rest
        }
        return data
    }

    /** Código de barras de una sola fila de puntos; null si el valor no es válido para ese tipo (se mostrará como texto). */
    fun barcode(type: Int, data: String): BitGrid? = try {
        val format = formatOf(type)
        val text = if (type == 73) code128Text(data) else data
        if (format == null || text.isEmpty()) null else grid(MultiFormatWriter().encode(text, format, 0, 0, hints))
    } catch (_: Exception) { null }
}
