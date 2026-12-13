package com.alex.impresoravirtual.core

/** Texto para el visor de bytes: volcado hexadecimal e interpretación legible. Kotlin puro. */
object TicketText {
    /** Volcado estilo "0000  1B 40 ...  |.@..|", 16 bytes por línea. Corta en [maxBytes]. */
    fun hexDump(raw: ByteArray, maxBytes: Int = 8192): String {
        val n = minOf(raw.size, maxBytes)
        val sb = StringBuilder()
        var off = 0
        while (off < n) {
            val end = minOf(off + 16, n)
            sb.append("%04X  ".format(off))
            for (k in off until off + 16) { if (k < end) sb.append("%02X ".format(raw[k].toInt() and 0xFF)) else sb.append("   ") }
            sb.append(" |")
            for (k in off until end) { val c = raw[k].toInt() and 0xFF; sb.append(if (c in 0x20..0x7E) c.toChar() else '.') }
            sb.append("|\n")
            off = end
        }
        if (raw.size > n) sb.append("… ${raw.size - n} bytes más\n")
        return sb.toString()
    }

    /** Qué entendió el intérprete, un elemento por línea. */
    fun describe(items: List<TicketItem>): List<String> = items.map { it ->
        when (it) {
            is TicketItem.Line -> {
                val st = buildList { if (it.bold) add("negrita"); if (it.underline) add("subrayado"); if (it.dw) add("doble ancho")
                    if (it.dh) add("doble alto"); add(when (it.align) { 1 -> "centro"; 2 -> "derecha"; else -> "izquierda" }) }
                "Texto «${it.text}»  [${st.joinToString(", ")}]"
            }
            is TicketItem.Cut -> if (it.partial) "Corte parcial" else "Corte total"
            is TicketItem.Drawer -> "Apertura de cajón"
            is TicketItem.Barcode -> "Código de barras tipo ${it.type}: ${it.data}"
            is TicketItem.Qr -> "QR: ${it.data}"
            is TicketItem.Raster -> "Imagen ${it.widthPx}x${it.heightPx} px"
        }
    }
}
