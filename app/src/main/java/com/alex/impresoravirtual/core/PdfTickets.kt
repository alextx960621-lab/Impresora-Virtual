package com.alex.impresoravirtual.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * Convierte un PDF (de la impresión de Android o de IPP) en tickets: cada página se pasa a blanco y negro al ancho del papel
 * y se guarda como ESC/POS raster, así se ve en pantalla y se puede exportar o repetir como cualquier otro ticket.
 */
object PdfTickets {
    private const val MAX_PAGES = 8
    private const val MAX_HEIGHT = 6000

    /** Entrega las páginas del PDF al historial. Devuelve null si salió bien, o el motivo (también por el simulador de fallos). */
    fun deliver(ctx: Context, pdf: File, channel: Channel, origin: String): String? {
        val f = PrinterState.faults.value
        if (f.rejectConnections) { PrinterState.log(channel, origin, "rechazada (simulada)", 0); return "La impresora rechaza trabajos (simulador)" }
        f.reason()?.let { return it.replaceFirstChar { c -> c.uppercase() } + " (simulador)" }
        if (f.slowMs > 0) try { Thread.sleep(f.slowMs.toLong()) } catch (_: InterruptedException) { }
        val s = PrinterState.settings.value
        val width = s.cols * 12
        return try {
            PrinterState.log(channel, origin, "conectó", 0)
            val pfd = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(pfd)
            try {
                val pages = minOf(renderer.pageCount, MAX_PAGES)
                var total = 0
                for (i in 0 until pages) {
                    val page = renderer.openPage(i)
                    val raw = try {
                        val scale = width.toFloat() / page.width
                        val h = (page.height * scale).toInt().coerceIn(1, MAX_HEIGHT)
                        val bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        val px = IntArray(width * h)
                        bmp.getPixels(px, 0, width, 0, 0, width, h)
                        bmp.recycle()
                        EscPosRaster.encode(EscPosRaster.threshold(px), width, h)
                    } finally { page.close() }
                    total += raw.size
                    val ip = EscPosInterpreter(s.codePage); ip.feed(raw); ip.finish()
                    PrinterState.add(NewTicket(channel, origin, ip.items.toList(), raw, s.codePage, null))
                }
                PrinterState.log(channel, origin, "cerró", total)
            } finally { renderer.close(); pfd.close() }
            null
        } catch (e: Exception) { "No se pudo leer el PDF: ${e.message ?: "error"}" }
    }
}
