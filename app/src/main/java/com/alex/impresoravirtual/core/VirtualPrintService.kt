package com.alex.impresoravirtual.core

import android.print.PrintAttributes
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import android.print.PrinterInfo
import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import java.io.File
import java.io.FileInputStream

/**
 * La Impresora Virtual aparece como una impresora más en el menú de imprimir de Android (Chrome, galería, PDF…).
 * Hay que activarla una vez en Ajustes › Dispositivos conectados › Impresión › Impresora Virtual.
 */
class VirtualPrintService : PrintService() {
    private fun info(): PrinterInfo {
        val id: PrinterId = generatePrinterId("impresora-virtual")
        val offline = PrinterState.faults.value.offline
        val caps = PrinterCapabilitiesInfo.Builder(id)
            .addMediaSize(PrintAttributes.MediaSize.ISO_A4, true)
            .addMediaSize(PrintAttributes.MediaSize("rollo58", "Rollo 58 mm", 2283, 11811), false)
            .addMediaSize(PrintAttributes.MediaSize("rollo80", "Rollo 80 mm", 3150, 11811), false)
            .addResolution(PrintAttributes.Resolution("r203", "203 dpi", 203, 203), true)
            .setColorModes(PrintAttributes.COLOR_MODE_MONOCHROME, PrintAttributes.COLOR_MODE_MONOCHROME)
            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
            .build()
        return PrinterInfo.Builder(id, "Impresora Virtual", if (offline) PrinterInfo.STATUS_UNAVAILABLE else PrinterInfo.STATUS_IDLE)
            .setCapabilities(caps).build()
    }

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession = object : PrinterDiscoverySession() {
        override fun onStartPrinterDiscovery(priorityList: MutableList<PrinterId>) { addPrinters(listOf(info())) }
        override fun onStopPrinterDiscovery() {}
        override fun onValidatePrinters(printerIds: MutableList<PrinterId>) {}
        override fun onStartPrinterStateTracking(printerId: PrinterId) { addPrinters(listOf(info())) }
        override fun onStopPrinterStateTracking(printerId: PrinterId) {}
        override fun onDestroy() {}
    }

    override fun onRequestCancelPrintJob(printJob: PrintJob) { printJob.cancel() }

    override fun onPrintJobQueued(printJob: PrintJob) {
        printJob.start()
        Thread({
            val tmp = File(cacheDir, "trabajo-${System.nanoTime()}.pdf")
            try {
                val pfd = printJob.document.data
                if (pfd == null) { printJob.fail("El documento está vacío"); return@Thread }
                FileInputStream(pfd.fileDescriptor).use { ins -> tmp.outputStream().use { ins.copyTo(it) } }
                pfd.close()
                val err = PdfTickets.deliver(applicationContext, tmp, Channel.SYSTEM, "Impresión de Android")
                if (err == null) printJob.complete() else printJob.fail(err)
            } catch (e: Exception) {
                try { printJob.fail("No se pudo leer el documento") } catch (_: Exception) { }
            } finally { tmp.delete() }
        }, "print-job").start()
    }
}
