package com.alex.impresoravirtual.core

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Exporta un ticket como PNG, PDF o .bin crudo y lo comparte con el menú de Android. */
object Exporter {
    private fun dir(ctx: Context) = File(ctx.cacheDir, "exports").also { it.mkdirs() }
    private fun name(t: Ticket, ext: String) =
        "ticket-${t.id}-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(t.time))}.$ext"

    fun png(ctx: Context, t: Ticket, cols: Int): File {
        val f = File(dir(ctx), name(t, "png"))
        val bmp = TicketRenderer.render(t, cols)
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f
    }

    fun pdf(ctx: Context, t: Ticket, cols: Int): File {
        val f = File(dir(ctx), name(t, "pdf"))
        val bmp = TicketRenderer.render(t, cols)
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(bmp.width, bmp.height, 1).create())
        page.canvas.drawBitmap(bmp, 0f, 0f, null)
        doc.finishPage(page)
        FileOutputStream(f).use { doc.writeTo(it) }
        doc.close()
        return f
    }

    fun bin(ctx: Context, t: Ticket): File {
        val f = File(dir(ctx), name(t, "bin"))
        f.writeBytes(t.raw)
        return f
    }

    fun share(ctx: Context, f: File, mime: String) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, "Compartir ticket").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
