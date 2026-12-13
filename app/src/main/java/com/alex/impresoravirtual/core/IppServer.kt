package com.alex.impresoravirtual.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService

/** Documento recibido por IPP. */
class IppDocument(val format: String, val jobName: String, val user: String, val data: ByteArray, val origin: String)

/** Quien recibe los documentos. Devuelve null si todo salió bien, o el motivo del fallo. */
fun interface IppSink { fun onDocument(doc: IppDocument): String? }

/** Lo que la impresora dice de sí misma (se actualiza según el simulador de fallos). */
data class IppInfo(val name: String = "Impresora Virtual", val acceptingJobs: Boolean = true, val stateReason: String = "none") {
    companion object {
        fun from(f: Faults, name: String = "Impresora Virtual") = IppInfo(
            name, acceptingJobs = !f.rejectConnections,
            stateReason = when { f.paperOut -> "media-empty-error"; f.coverOpen -> "cover-open"; f.offline -> "offline-report"; else -> "none" })
    }
}

class IppAttr(val group: Int, val tag: Int, val name: String, val value: ByteArray) {
    fun text() = String(value, Charsets.UTF_8)
}

class IppRequest(val major: Int, val minor: Int, val op: Int, val requestId: Int, val attrs: List<IppAttr>, val dataOffset: Int) {
    fun attr(name: String) = attrs.firstOrNull { it.name == name }?.text()
}

object Ipp {
    const val OP_PRINT_JOB = 0x0002
    const val OP_VALIDATE_JOB = 0x0004
    const val OP_CANCEL_JOB = 0x0008
    const val OP_GET_JOB_ATTRIBUTES = 0x0009
    const val OP_GET_JOBS = 0x000A
    const val OP_GET_PRINTER_ATTRIBUTES = 0x000B

    const val OK = 0x0000
    const val CLIENT_DOCUMENT_FORMAT_NOT_SUPPORTED = 0x040A
    const val SERVER_OPERATION_NOT_SUPPORTED = 0x0501
    const val SERVER_VERSION_NOT_SUPPORTED = 0x0503
    const val SERVER_NOT_ACCEPTING_JOBS = 0x0507

    val FORMATS = listOf("application/pdf", "application/octet-stream", "text/plain")

    /** Lee una petición IPP. null si está mal formada. Las colecciones y valores adicionales se toleran sin interpretarlas. */
    fun parse(b: ByteArray): IppRequest? {
        if (b.size < 9) return null
        fun u8(i: Int) = b[i].toInt() and 0xFF
        fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
        val op = u16(2)
        val rid = (u8(4) shl 24) or (u8(5) shl 16) or (u8(6) shl 8) or u8(7)
        var i = 8; var group = 0; var last = ""
        val attrs = ArrayList<IppAttr>()
        while (true) {
            if (i >= b.size) return null
            val tag = u8(i); i++
            if (tag == 0x03) break
            if (tag < 0x10) { group = tag; continue }
            if (i + 2 > b.size) return null
            val nl = u16(i); i += 2
            if (i + nl + 2 > b.size) return null
            val name = if (nl == 0) last else String(b, i, nl, Charsets.UTF_8)
            i += nl
            val vl = u16(i); i += 2
            if (i + vl > b.size) return null
            attrs.add(IppAttr(group, tag, name, b.copyOfRange(i, i + vl))); i += vl
            if (nl > 0) last = name
        }
        return IppRequest(u8(0), u8(1), op, rid, attrs, i)
    }
}

/** Arma respuestas IPP. */
class IppWriter(major: Int, minor: Int, status: Int, requestId: Int) {
    private val o = ByteArrayOutputStream()
    private var lastName: String? = null
    init {
        o.write(major); o.write(minor); o.write(status shr 8); o.write(status and 0xFF)
        o.write(requestId ushr 24); o.write(requestId shr 16 and 0xFF); o.write(requestId shr 8 and 0xFF); o.write(requestId and 0xFF)
    }
    fun group(tag: Int): IppWriter { o.write(tag); lastName = null; return this }
    /** Un valor; varios valores seguidos con el mismo nombre se escriben como valores adicionales. */
    fun raw(tag: Int, name: String, value: ByteArray): IppWriter {
        o.write(tag)
        val n = if (name == lastName) ByteArray(0) else name.toByteArray(Charsets.UTF_8)
        o.write(n.size shr 8); o.write(n.size and 0xFF); o.write(n)
        o.write(value.size shr 8); o.write(value.size and 0xFF); o.write(value)
        lastName = name
        return this
    }
    private fun s(tag: Int, name: String, vararg v: String): IppWriter { v.forEach { raw(tag, name, it.toByteArray(Charsets.UTF_8)) }; return this }
    fun text(name: String, vararg v: String) = s(0x41, name, *v)
    fun name(name: String, vararg v: String) = s(0x42, name, *v)
    fun keyword(name: String, vararg v: String) = s(0x44, name, *v)
    fun uri(name: String, vararg v: String) = s(0x45, name, *v)
    fun charset(name: String, v: String) = s(0x47, name, v)
    fun language(name: String, v: String) = s(0x48, name, v)
    fun mime(name: String, vararg v: String) = s(0x49, name, *v)
    private fun i32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
    fun int(name: String, vararg v: Int): IppWriter { v.forEach { raw(0x21, name, i32(it)) }; return this }
    fun enum(name: String, vararg v: Int): IppWriter { v.forEach { raw(0x23, name, i32(it)) }; return this }
    fun bool(name: String, v: Boolean) = raw(0x22, name, byteArrayOf(if (v) 1 else 0))
    fun range(name: String, lo: Int, hi: Int) = raw(0x33, name, i32(lo) + i32(hi))
    fun resolution(name: String, dpi: Int) = raw(0x32, name, i32(dpi) + i32(dpi) + byteArrayOf(3))
    fun end(): ByteArray { o.write(0x03); return o.toByteArray() }
}

/**
 * Servidor IPP mínimo (HTTP + IPP) para que otros equipos «impriman» hacia la Impresora Virtual:
 * Windows, Linux/CUPS, Android (servicio de impresión predeterminado) y navegadores. Kotlin puro.
 * Recibe PDF y datos crudos (ESC/POS); los entrega a [sink].
 */
class IppServer(private val pool: ExecutorService, private val sink: IppSink, private val info: () -> IppInfo,
                private val onEvent: (origin: String, event: String, bytes: Int) -> Unit = { _, _, _ -> }) {
    @Volatile private var server: ServerSocket? = null
    @Volatile var port = 0; private set
    private var nextJob = 1

    /** Abre el puerto (0 = uno libre) y devuelve el puerto real. */
    fun start(wanted: Int): Int {
        stop()
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(wanted))
        server = ss; port = ss.localPort
        pool.execute {
            try { while (!ss.isClosed) { val c = ss.accept(); pool.execute { handle(c) } } } catch (_: IOException) { }
        }
        return port
    }

    fun stop() { runCatching { server?.close() }; server = null }

    private fun handle(c: Socket) {
        val origin = c.inetAddress?.hostAddress ?: "?"
        try {
            c.use {
                c.soTimeout = 20_000
                val ins = c.getInputStream().buffered(); val out = c.getOutputStream()
                val line = readLine(ins) ?: return
                val parts = line.split(' ')
                val method = parts.getOrNull(0) ?: ""
                val headers = HashMap<String, String>()
                while (true) { val h = readLine(ins) ?: return; if (h.isEmpty()) break
                    val k = h.indexOf(':'); if (k > 0) headers[h.substring(0, k).trim().lowercase()] = h.substring(k + 1).trim() }
                val host = headers["host"] ?: "localhost:$port"
                if (method == "GET") {
                    http(out, 200, "text/html; charset=utf-8", "<html><body><h3>Impresora Virtual (IPP)</h3><p>Imprime hacia ipp://$host/ipp/print</p></body></html>".toByteArray())
                    return
                }
                if (method != "POST") { http(out, 405, "text/plain", "Método no permitido".toByteArray()); return }
                if (headers["expect"]?.lowercase()?.contains("100-continue") == true) { out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray()); out.flush() }
                val body = readBody(ins, headers)
                if (body == null) { http(out, 413, "text/plain", "Demasiado grande o incompleto".toByteArray()); return }
                val resp = process(body, host, origin)
                http(out, 200, "application/ipp", resp)
            }
        } catch (_: IOException) { }
    }

    private fun readLine(ins: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val ch = ins.read()
            if (ch < 0) return if (sb.isEmpty()) null else sb.toString()
            if (ch == '\n'.code) return sb.toString()
            if (ch != '\r'.code) sb.append(ch.toChar())
            if (sb.length > 16_384) return null
        }
    }

    private fun readBody(ins: InputStream, h: Map<String, String>): ByteArray? {
        val max = 32 * 1024 * 1024
        if (h["transfer-encoding"]?.lowercase()?.contains("chunked") == true) {
            val out = ByteArrayOutputStream()
            while (true) {
                val size = (readLine(ins) ?: return null).substringBefore(';').trim().toIntOrNull(16) ?: return null
                if (size == 0) { while (true) { val t = readLine(ins) ?: break; if (t.isEmpty()) break }; return out.toByteArray() }
                if (out.size() + size > max) return null
                val buf = ByteArray(size); var got = 0
                while (got < size) { val n = ins.read(buf, got, size - got); if (n < 0) return null; got += n }
                out.write(buf); readLine(ins) // CRLF del final del trozo
            }
        }
        val len = h["content-length"]?.toIntOrNull() ?: return null
        if (len < 0 || len > max) return null
        val buf = ByteArray(len); var got = 0
        while (got < len) { val n = ins.read(buf, got, len - got); if (n < 0) return null; got += n }
        return buf
    }

    private fun http(out: OutputStream, code: Int, type: String, body: ByteArray) {
        val reason = when (code) { 200 -> "OK"; 405 -> "Method Not Allowed"; 413 -> "Payload Too Large"; else -> "Error" }
        out.write("HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(body); out.flush()
    }

    private fun base(req: IppRequest?, status: Int, message: String? = null): IppWriter {
        val major = req?.major?.takeIf { it in 1..2 } ?: 2
        val w = IppWriter(major, if (req == null) 0 else req.minor, status, req?.requestId ?: 0)
        w.group(0x01).charset("attributes-charset", "utf-8").language("attributes-natural-language", "es")
        if (message != null) w.text("status-message", message)
        return w
    }

    fun process(body: ByteArray, host: String, origin: String): ByteArray {
        val req = Ipp.parse(body) ?: return base(null, 0x0400, "Petición IPP mal formada").end()
        if (req.major !in 1..2) return base(null, Ipp.SERVER_VERSION_NOT_SUPPORTED, "Versión IPP no soportada").end()
        val i = info()
        return when (req.op) {
            Ipp.OP_GET_PRINTER_ATTRIBUTES -> printerAttributes(req, host, i)
            Ipp.OP_VALIDATE_JOB ->
                if (i.acceptingJobs) base(req, Ipp.OK).end() else base(req, Ipp.SERVER_NOT_ACCEPTING_JOBS, "La impresora rechaza trabajos (simulador)").end()
            Ipp.OP_PRINT_JOB -> printJob(req, body, host, origin, i)
            Ipp.OP_GET_JOBS -> base(req, Ipp.OK).end()
            Ipp.OP_GET_JOB_ATTRIBUTES -> base(req, Ipp.OK).also {
                it.group(0x02).int("job-id", req.attr("job-id")?.toIntOrNull() ?: 1).enum("job-state", 9).keyword("job-state-reasons", "job-completed-successfully") }.end()
            Ipp.OP_CANCEL_JOB -> base(req, Ipp.OK).end()
            else -> base(req, Ipp.SERVER_OPERATION_NOT_SUPPORTED, "Operación no soportada").end()
        }
    }

    private fun printJob(req: IppRequest, body: ByteArray, host: String, origin: String, i: IppInfo): ByteArray {
        if (!i.acceptingJobs) { onEvent(origin, "rechazado (simulado)", 0); return base(req, Ipp.SERVER_NOT_ACCEPTING_JOBS, "La impresora rechaza trabajos (simulador)").end() }
        val format = (req.attr("document-format") ?: "application/octet-stream").lowercase()
        if (format !in Ipp.FORMATS) return base(req, Ipp.CLIENT_DOCUMENT_FORMAT_NOT_SUPPORTED, "Formato no soportado: $format").end()
        val data = body.copyOfRange(req.dataOffset, body.size)
        val doc = IppDocument(format, req.attr("job-name") ?: "", req.attr("requesting-user-name") ?: "", data, origin)
        val err = try { sink.onDocument(doc) } catch (e: Exception) { e.message ?: "error" }
        if (err != null) return base(req, Ipp.SERVER_NOT_ACCEPTING_JOBS, err).end()
        val id = synchronized(this) { nextJob++ }
        return base(req, Ipp.OK).also {
            it.group(0x02).int("job-id", id).uri("job-uri", "ipp://$host/ipp/job/$id")
                .enum("job-state", 9).keyword("job-state-reasons", "job-completed-successfully")
        }.end()
    }

    private fun printerAttributes(req: IppRequest, host: String, i: IppInfo): ByteArray {
        val w = base(req, Ipp.OK)
        w.group(0x04)
            .uri("printer-uri-supported", "ipp://$host/ipp/print")
            .keyword("uri-security-supported", "none").keyword("uri-authentication-supported", "none")
            .name("printer-name", i.name).text("printer-info", "Impresora térmica de pruebas").text("printer-make-and-model", "Impresora Virtual")
            .enum("printer-state", 3).keyword("printer-state-reasons", i.stateReason)
            .bool("printer-is-accepting-jobs", i.acceptingJobs)
            .keyword("ipp-versions-supported", "1.1", "2.0")
            .enum("operations-supported", Ipp.OP_PRINT_JOB, Ipp.OP_VALIDATE_JOB, Ipp.OP_CANCEL_JOB, Ipp.OP_GET_JOB_ATTRIBUTES, Ipp.OP_GET_JOBS, Ipp.OP_GET_PRINTER_ATTRIBUTES)
            .charset("charset-configured", "utf-8").charset("charset-supported", "utf-8")
            .language("natural-language-configured", "es").language("generated-natural-language-supported", "es")
            .mime("document-format-default", "application/octet-stream").mime("document-format-supported", *Ipp.FORMATS.toTypedArray())
            .keyword("pdl-override-supported", "not-attempted").keyword("compression-supported", "none")
            .int("queued-job-count", 0).int("printer-up-time", (System.currentTimeMillis() / 1000).toInt())
            .keyword("media-supported", "iso_a4_210x297mm", "na_letter_8.5x11in", "om_58x200mm_58x200mm", "om_80x200mm_80x200mm")
            .keyword("media-default", "iso_a4_210x297mm")
            .keyword("sides-supported", "one-sided").keyword("sides-default", "one-sided")
            .range("copies-supported", 1, 1).int("copies-default", 1)
            .enum("orientation-requested-supported", 3).enum("orientation-requested-default", 3)
            .bool("color-supported", false)
            .keyword("print-color-mode-supported", "monochrome").keyword("print-color-mode-default", "monochrome")
            .resolution("printer-resolution-default", 203).resolution("printer-resolution-supported", 203)
            .enum("print-quality-supported", 4).enum("print-quality-default", 4)
        return w.end()
    }
}
