package com.alex.impresoravirtual.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface

/** Dibuja un ticket como papel continuo (1 carácter = 12 px, como una térmica de 203 dpi). */
object TicketRenderer {
    private const val CHAR_W = 12f

    private class Op(val h: Float, val draw: (Canvas, Float) -> Unit)

    fun render(t: Ticket, cols: Int): Bitmap = render(t.items, cols, t.note)

    fun render(items: List<TicketItem>, cols: Int, note: String?): Bitmap {
        val width = (cols * CHAR_W).toInt()
        val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE; textSize = 20f; color = Color.BLACK }
        base.textSize = 20f * CHAR_W / base.measureText("0")
        val fm = base.fontMetrics
        val lineH = (fm.descent - fm.ascent) * 1.08f
        val ops = ArrayList<Op>()
        ops.add(Op(8f) { _, _ -> })

        fun textOp(text: String, bold: Boolean, underline: Boolean, dw: Boolean, dh: Boolean, align: Int, color: Int = Color.BLACK) {
            val h = lineH * (if (dh) 2 else 1)
            ops.add(Op(h) { c, y ->
                val p = Paint(base).apply {
                    this.color = color; isFakeBoldText = bold; isUnderlineText = underline
                    textSize = base.textSize * (if (dh) 2f else 1f)
                    textScaleX = (if (dw) 2f else 1f) / (if (dh) 2f else 1f)
                }
                val w = p.measureText(text)
                val x = when (align) { 1 -> (width - w) / 2f; 2 -> width - w; else -> 0f }
                c.drawText(text, x, y + h - (fm.descent * (if (dh) 2f else 1f)) - 1f, p)
            })
        }

        // Imagen de puntos con cada punto de sx x sy píxeles, alineada como indicó la impresora.
        fun imageOp(bits: BooleanArray, rw: Int, rh: Int, sx: Float, sy: Float, align: Int) {
            if (rw <= 0 || rh <= 0 || bits.size < rw * rh) return
            val px = IntArray(rw * rh) { k -> if (bits[k]) Color.BLACK else Color.WHITE }
            val bmp = Bitmap.createBitmap(px, rw, rh, Bitmap.Config.ARGB_8888)
            val w = rw * sx; val h = rh * sy
            ops.add(Op(h) { c, y ->
                val x = when (align) { 1 -> (width - w) / 2f; 2 -> width - w; else -> 0f }
                val p = Paint().apply { isFilterBitmap = false } // sin suavizado: los puntos se ven nítidos
                c.drawBitmap(bmp, null, android.graphics.RectF(x, y, x + w, y + h), p)
            })
        }

        if (note != null) textOp(note, true, false, false, false, 1, Color.rgb(200, 0, 40))
        for (it in items) when (it) {
            is TicketItem.Line -> textOp(it.text.ifEmpty { " " }, it.bold, it.underline, it.dw, it.dh, it.align)
            is TicketItem.Cut -> textOp("- - - - - corte - - - - -", false, false, false, false, 1, Color.GRAY)
            is TicketItem.Drawer -> textOp("[ cajón abierto ]", false, false, false, false, 1, Color.GRAY)
            is TicketItem.Barcode -> {
                val g = CodeImages.barcode(it.type, it.data)
                if (g != null) {
                    // una sola fila de puntos: cada punto mide 2 px de ancho y todo el código 80 px de alto
                    val maxW = width.toFloat() / g.width
                    imageOp(g.bits, g.width, g.height, minOf(2f, maxW), 80f / g.height, it.align)
                }
                textOp(it.data, false, false, false, false, it.align)
            }
            is TicketItem.Qr -> {
                val g = CodeImages.qr(it.data)
                if (g != null) {
                    val m = minOf(6f, width.toFloat() / g.width)
                    imageOp(g.bits, g.width, g.height, m, m, it.align)
                } else textOp("[QR: ${it.data}]", false, false, false, false, 1)
            }
            is TicketItem.Raster -> {
                val scale = if (it.widthPx > width) width.toFloat() / it.widthPx else 1f
                imageOp(it.bits, it.widthPx, it.heightPx, scale, scale, it.align)
            }
        }
        ops.add(Op(24f) { _, _ -> })

        val total = ops.sumOf { it.h.toDouble() }.toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(width, total, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out); canvas.drawColor(Color.WHITE)
        var y = 0f
        for (op in ops) { op.draw(canvas, y); y += op.h }
        return out
    }
}
