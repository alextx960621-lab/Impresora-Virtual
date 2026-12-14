import com.alex.impresoravirtual.core.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Socket
import java.util.concurrent.Executors

/** Entrega los bytes de a [n] por lectura, como hace un socket real (WiFi o Bluetooth). */
class Chunked(private val data: ByteArray, private val n: Int) : InputStream() {
    private var pos = 0
    override fun read(): Int = if (pos < data.size) data[pos++].toInt() and 0xFF else -1
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (pos >= data.size) return -1
        val k = minOf(n, len, data.size - pos); System.arraycopy(data, pos, b, off, k); pos += k; return k
    }
}

var fails = 0
fun check(name: String, ok: Boolean) { println((if (ok) "OK   " else "FALLA ") + name); if (!ok) fails++ }

fun comanda(): ByteArray {
    val o = ByteArrayOutputStream()
    o.write(byteArrayOf(0x1B, 0x40, 0x1B, 0x61, 1, 0x1B, 0x45, 1)); o.write("COMANDA Ca\u00f1a\n".toByteArray(charset("CP858")))
    o.write(byteArrayOf(0x1B, 0x45, 0)); o.write("2 x Pique\n1 x Sopa de man\u00ed\n".toByteArray(charset("CP858")))
    o.write(byteArrayOf(0x1D, 0x28, 0x6B, 6, 0, 49, 80, 48, 'h'.code.toByte(), 'i'.code.toByte(), '!'.code.toByte(),
        0x1D, 0x28, 0x6B, 3, 0, 49, 81, 48))
    o.write(byteArrayOf(0x1D, 0x6B, 4)); o.write("12345".toByteArray()); o.write(0)
    o.write(byteArrayOf(0x1D, 0x56, 66, 0))
    return o.toByteArray()
}

class Rec : TicketSink {
    val all = mutableListOf<NewTicket>(); val events = mutableListOf<String>()
    override fun add(t: NewTicket) { all.add(t) }
    override fun log(channel: Channel, origin: String, event: String, bytes: Int) { events.add(event) }
}

fun runRec(data: ByteArray, chunk: Int, f: Faults = Faults()): Triple<Rec, ByteArray, Unit> {
    val rec = Rec(); val out = ByteArrayOutputStream()
    ConnectionHandler.serve(Channel.BLUETOOTH, "test", Chunked(data, chunk), out, "CP858", rec, { f })
    return Triple(rec, out.toByteArray(), Unit)
}

fun run(data: ByteArray, chunk: Int): Pair<List<List<TicketItem>>, ByteArray> {
    val (rec, out, _) = runRec(data, chunk)
    return rec.all.map { it.items } to out
}

fun textOf(t: List<TicketItem>) = t.filterIsInstance<TicketItem.Line>().map { it.text }

fun main() {
    // 1) El resultado debe ser idéntico sin importar cómo llegan los bytes
    val base = run(comanda(), 4096).first
    check("1 ticket con corte (lectura completa)", base.size == 1)
    check("texto con ñ", textOf(base[0]).contains("COMANDA Ca\u00f1a"))
    check("tilde en 'maní'", textOf(base[0]).contains("1 x Sopa de man\u00ed"))
    check("QR", base[0].any { it is TicketItem.Qr && it.data == "hi!" })
    check("código de barras", base[0].any { it is TicketItem.Barcode && it.data == "12345" })
    for (n in listOf(1, 2, 3, 5, 7, 13)) {
        val r = run(comanda(), n).first
        check("lecturas de $n byte(s): mismo ticket", r.size == 1 && r[0].toString() == base[0].toString())
    }
    // 2) Dos tickets seguidos en la misma conexión (Bluetooth: un solo canal abierto)
    val dos = comanda() + comanda()
    for (n in listOf(1, 6, 4096)) check("dos tickets seguidos con lecturas de $n", run(dos, n).first.size == 2)
    // 3) Texto sin salto de línea ni corte: se entrega al cerrar
    val sin = run("Hola mundo".toByteArray(), 3).first
    check("sin salto ni corte: 1 ticket 'Hola mundo'", sin.size == 1 && textOf(sin[0]) == listOf("Hola mundo"))
    // 4) Consulta de estado DLE EOT recibe respuesta, también partida en bytes
    val q = byteArrayOf(0x10, 0x04, 1)
    val (_, reply) = run(q, 1)
    check("DLE EOT contesta 1 byte", reply.size == 1)
    // 5) Conexión que se corta a mitad de un comando: no rompe y entrega lo anterior
    val cortado = "Linea\n".toByteArray() + byteArrayOf(0x1D, 0x28, 0x6B, 6, 0, 49)
    val c = run(cortado, 2).first
    check("corte a mitad de comando: entrega 'Linea'", c.size == 1 && textOf(c[0]) == listOf("Linea"))
    // 6) Basura: bytes desconocidos no tumban nada
    val basura = byteArrayOf(0x1B, 0x7F, 0x1D, 0x7E, 0x10, 0x09) + "ok\n".toByteArray()
    val b = run(basura, 1).first
    check("comandos desconocidos se ignoran", b.size == 1 && textOf(b[0]).contains("ok"))
    // 7) Bytes crudos exactos por ticket (dos tickets, lecturas partidas)
    for (n in listOf(1, 5, 4096)) {
        val (rec, _, _) = runRec(comanda() + comanda(), n)
        val ok = rec.all.size == 2 && rec.all.all { it.raw.contentEquals(comanda()) }
        check("raw por ticket idéntico a la comanda (lecturas de $n)", ok)
    }
    // 8) Estado según fallos: DLE EOT 1/2/4 y GS r 1
    fun reply(q: ByteArray, f: Faults) = runRec(q, 1, f).second
    check("sin fallos: DLE EOT 1 = 0x12", reply(byteArrayOf(0x10, 4, 1), Faults())[0].toInt() == 0x12)
    check("papel agotado: DLE EOT 1 offline (0x1A)", reply(byteArrayOf(0x10, 4, 1), Faults(paperOut = true))[0].toInt() == 0x1A)
    check("papel agotado: DLE EOT 4 = 0x7E", reply(byteArrayOf(0x10, 4, 4), Faults(paperOut = true))[0].toInt() == 0x7E)
    check("tapa abierta: DLE EOT 2 bit tapa", (reply(byteArrayOf(0x10, 4, 2), Faults(coverOpen = true))[0].toInt() and 0x04) != 0)
    check("sin conexión: DLE EOT 1 offline", (reply(byteArrayOf(0x10, 4, 1), Faults(offline = true))[0].toInt() and 0x08) != 0)
    check("papel agotado: GS r 1 = 0x0F", reply(byteArrayOf(0x1D, 0x72, 1), Faults(paperOut = true))[0].toInt() == 0x0F)
    check("sin fallos: GS r 1 = 0", reply(byteArrayOf(0x1D, 0x72, 1), Faults())[0].toInt() == 0)
    // 9) Fallos que afectan al ticket y a la conexión
    val pa = runRec(comanda(), 4096, Faults(paperOut = true)).first.all
    check("papel agotado: ticket marcado NO IMPRESO", pa.size == 1 && pa[0].note == "NO IMPRESO: papel agotado")
    val rj = runRec(comanda(), 4096, Faults(rejectConnections = true)).first
    check("rechazo: no entrega tickets y registra rechazo", rj.all.isEmpty() && rj.events == listOf("rechazada (simulada)"))
    val dr = runRec(comanda(), 10, Faults(dropAfterBytes = 20)).first
    check("desconexión simulada: ticket parcial marcado y evento", dr.all.size == 1 && dr.all[0].note!!.startsWith("DESCONEXI") && dr.events.last() == "cortada (simulada)")
    val t0 = System.currentTimeMillis(); runRec("a\n".toByteArray(), 4096, Faults(slowMs = 200))
    check("respuesta lenta: tarda >= 200 ms", System.currentTimeMillis() - t0 >= 200)
    val ev = runRec(comanda(), 4096).first.events
    check("registro: conectó y cerró", ev == listOf("conectó", "cerró"))
    // 10) Volcado hex y descripción
    val hx = TicketText.hexDump(byteArrayOf(0x1B, 0x40, 'A'.code.toByte()))
    check("hexDump formato", hx.startsWith("0000  1B 40 41 ") && hx.contains("|.@A|"))
    check("describe incluye corte", TicketText.describe(base[0]).any { it.startsWith("Corte") })
    // 11) ESC * : bandas de 8 y de 24 puntos, y el avance de línea que las acompaña no deja huecos
    run {
        val ip = EscPosInterpreter("CP858")
        // banda de 8 puntos, 3 columnas: columna0 = 0x80 (solo el punto de arriba), columna1 = 0xFF, columna2 = 0x01 (solo el de abajo)
        ip.feed(byteArrayOf(0x1B, 0x2A, 0, 3, 0, 0x80.toByte(), 0xFF.toByte(), 0x01, 0x0A))
        val r = ip.items.filterIsInstance<TicketItem.Raster>()
        check("ESC * 8 puntos: una imagen 3x8", r.size == 1 && r[0].widthPx == 3 && r[0].heightPx == 8)
        check("ESC * punto de arriba de la columna 0", r[0].bits[0 * 3 + 0] && !r[0].bits[1 * 3 + 0])
        check("ESC * columna 1 toda negra", (0 until 8).all { r[0].bits[it * 3 + 1] })
        check("ESC * punto de abajo de la columna 2", r[0].bits[7 * 3 + 2] && !r[0].bits[0 * 3 + 2])
        check("ESC * el avance de línea no deja una línea vacía", ip.items.none { it is TicketItem.Line })
        val ip2 = EscPosInterpreter("CP858")
        ip2.feed(byteArrayOf(0x1B, 0x2A, 33, 1, 0, 0x80.toByte(), 0, 0x01, 0x0A, 0x1B, 0x2A, 33, 1, 0, 0, 0, 0, 0x0A))
        val r2 = ip2.items.filterIsInstance<TicketItem.Raster>()
        check("ESC * 24 puntos: dos bandas de 1x24 seguidas", r2.size == 2 && r2[0].heightPx == 24 && r2[0].bits[0] && r2[0].bits[23])
        check("ESC * 24 puntos sin líneas vacías entre bandas", ip2.items.none { it is TicketItem.Line })
        val ip3 = EscPosInterpreter("CP858")
        ip3.feed(byteArrayOf(0x1B, 0x2A, 0, 1, 0, 0xFF.toByte(), 0x0A, 'A'.code.toByte(), 0x0A))
        check("tras la imagen, el texto siguiente sí sale", ip3.items.filterIsInstance<TicketItem.Line>().map { it.text } == listOf("A"))
        // partido en dos lecturas
        val ip4 = EscPosInterpreter("CP858")
        val cmd = byteArrayOf(0x1B, 0x2A, 0, 2, 0, 0xFF.toByte(), 0xFF.toByte())
        ip4.feed(cmd.copyOfRange(0, 4)); ip4.feed(cmd.copyOfRange(4, cmd.size))
        check("ESC * partido entre lecturas", ip4.items.filterIsInstance<TicketItem.Raster>().size == 1)
    }
    // 12) QR y códigos de barras reales (ZXing)
    run {
        val qr = CodeImages.qr("https://poscontrol.example/pago/123")
        check("QR se genera, es cuadrado y tiene puntos", qr != null && qr.width == qr.height && qr.width >= 21 && qr.bits.any { it } && qr.bits.any { !it })
        check("QR: esquina superior izquierda es el buscador (negro)", qr!!.bits[0])
        check("QR vacío no dibuja", CodeImages.qr("") == null)
        val e13 = CodeImages.barcode(67, "7501031311309")
        check("EAN13 válido se dibuja (95 módulos, 1 fila)", e13 != null && e13.width == 95 && e13.height == 1)
        check("EAN13 con dígito de control malo no rompe (null → se muestra texto)", CodeImages.barcode(67, "7501031311300") == null)
        check("EAN13 de 12 dígitos completa el control", CodeImages.barcode(2, "750103131130")?.width == 95)
        val c128 = CodeImages.barcode(73, "{BABC-123")
        check("CODE128 con prefijo {B se dibuja", c128 != null && c128.height == 1 && c128.width > 50)
        check("CODE128 sin prefijo es igual al de con prefijo", CodeImages.barcode(73, "ABC-123")!!.bits.contentEquals(c128!!.bits))
        check("CODE128 {C usa pares de dígitos (bytes 12,34 = '1234')", CodeImages.barcode(73, "{C" + 12.toChar() + 34.toChar())!!.bits.contentEquals(CodeImages.barcode(73, "1234")!!.bits))
        check("CODE39 se dibuja", CodeImages.barcode(69, "ABC-123") != null)
        check("tipo desconocido no rompe", CodeImages.barcode(99, "123") == null)
    }
    // 13) BLE: perfiles, entrada alimentada desde otro hilo y trozos según el MTU
    run {
        check("5 perfiles BLE con nombres únicos", BleProfile.ALL.size == 5 && BleProfile.ALL.map { it.name }.toSet().size == 5)
        check("perfil ISSC: característica de escritura que POS Control reconoce", BleProfile.ALL[0].write.toString() == "49535343-8841-43f4-a8d4-ecbe34729bb3")
        check("todas las características de escritura están en la lista de POS Control", BleProfile.ALL.all { it.write.toString() in setOf(
            "bef8d6c9-9c21-4c9e-b632-bd58c1009f9f", "49535343-8841-43f4-a8d4-ecbe34729bb3", "0000ffe1-0000-1000-8000-00805f9b34fb",
            "0000ff02-0000-1000-8000-00805f9b34fb", "00002af1-0000-1000-8000-00805f9b34fb") })
        check("perfil desconocido cae en el primero", BleProfile.byName("nada") === BleProfile.ALL[0])
        // escrituras BLE llegando por trozos de 20 bytes desde otro hilo, con un DLE EOT dentro
        val q = QueueInputStream(); val out = ByteArrayOutputStream(); val rec = Rec()
        val th = Thread { ConnectionHandler.serve(Channel.BLE, "ble", q, out, "CP858", rec, { Faults() }) }
        th.start()
        val consulta = byteArrayOf(0x10, 4, 1)
        val data = consulta + comanda()
        var i = 0
        while (i < data.size) { q.push(data.copyOfRange(i, minOf(i + 20, data.size))); i += 20; Thread.sleep(2) }
        q.finish(); th.join(3000)
        check("BLE: un ticket con todos los bytes enviados", rec.all.size == 1 && rec.all[0].raw.contentEquals(data) && rec.all[0].channel == Channel.BLE)
        check("BLE: DLE EOT contestó", out.toByteArray().size == 1)
        val pieces = mutableListOf<Int>()
        ChunkedOutputStream({ 20 }) { pieces.add(it.size) }.write(ByteArray(45))
        check("notificaciones en trozos de 20: 20+20+5", pieces == listOf(20, 20, 5))
        val q2 = QueueInputStream(); q2.finish()
        check("entrada terminada devuelve -1", q2.read() == -1 && q2.read(ByteArray(4), 0, 4) == -1)
    }
    // 14) Imagen a ESC/POS y de vuelta (lo que usan la impresión de Android e IPP con PDF)
    run {
        val w = 20; val h = 5
        val bits = BooleanArray(w * h) { (it % w + it / w) % 3 == 0 }
        val raw = EscPosRaster.encode(bits, w, h)
        val ip = EscPosInterpreter("CP858"); ip.feed(raw); ip.finish()
        val r = ip.items.filterIsInstance<TicketItem.Raster>()
        check("EscPosRaster: el intérprete recupera la misma imagen", r.size == 1 && r[0].widthPx == 24 /* 3 bytes por fila */ && r[0].heightPx == h)
        check("EscPosRaster: los puntos coinciden", (0 until h).all { y -> (0 until w).all { x -> r[0].bits[y * r[0].widthPx + x] == bits[y * w + x] } })
        check("EscPosRaster: termina con corte", ip.items.last() is TicketItem.Cut)
        val alta = EscPosRaster.encode(BooleanArray(8 * 300), 8, 300)
        val ip2 = EscPosInterpreter("CP858"); ip2.feed(alta); ip2.finish()
        check("EscPosRaster: 300 filas en 3 bloques", ip2.items.filterIsInstance<TicketItem.Raster>().sumOf { it.heightPx } == 300)
        val px = intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0x00000000, 0xFF808080.toInt())
        check("threshold: negro sí, blanco no, transparente no, gris medio sí", EscPosRaster.threshold(px).toList() == listOf(true, false, false, true))
    }
    // 15) IPP
    run {
        val pool = Executors.newCachedThreadPool()
        val got = mutableListOf<IppDocument>()
        var info = IppInfo()
        val srv = IppServer(pool, IppSink { d -> got.add(d); if (d.jobName == "falla") "papel agotado" else null }, { info })
        val port = srv.start(0)
        fun attr(tag: Int, name: String, v: String): ByteArray { val n = name.toByteArray(); val b = v.toByteArray()
            return byteArrayOf(tag.toByte(), (n.size shr 8).toByte(), n.size.toByte()) + n + byteArrayOf((b.size shr 8).toByte(), b.size.toByte()) + b }
        fun req(op: Int, attrs: List<ByteArray>, data: ByteArray = ByteArray(0)): ByteArray =
            byteArrayOf(2, 0, (op shr 8).toByte(), op.toByte(), 0, 0, 0, 7, 1) + attr(0x47, "attributes-charset", "utf-8") +
                attr(0x48, "attributes-natural-language", "es") + attrs.fold(ByteArray(0)) { a, b -> a + b } + byteArrayOf(3) + data
        fun http(body: ByteArray, chunked: Boolean = false, expect: Boolean = false): ByteArray {
            Socket("127.0.0.1", port).use { s ->
                val o = s.getOutputStream()
                val head = "POST /ipp/print HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nContent-Type: application/ipp\r\n" +
                    (if (expect) "Expect: 100-continue\r\n" else "") +
                    (if (chunked) "Transfer-Encoding: chunked\r\n\r\n" else "Content-Length: ${body.size}\r\n\r\n")
                o.write(head.toByteArray())
                if (chunked) { var k = 0; while (k < body.size) { val n = minOf(37, body.size - k); o.write("%x\r\n".format(n).toByteArray()); o.write(body, k, n); o.write("\r\n".toByteArray()); k += n }
                    o.write("0\r\n\r\n".toByteArray()) } else o.write(body)
                o.flush()
                val all = s.getInputStream().readBytes()
                val sep = String(all, Charsets.ISO_8859_1).indexOf("\r\n\r\n")
                // con Expect puede venir antes un «100 Continue»
                var start = sep + 4
                if (String(all, 0, 12, Charsets.ISO_8859_1).contains("100")) { val sep2 = String(all, Charsets.ISO_8859_1).indexOf("\r\n\r\n", start); start = sep2 + 4 }
                return all.copyOfRange(start, all.size)
            }
        }
        fun status(r: ByteArray) = ((r[2].toInt() and 0xFF) shl 8) or (r[3].toInt() and 0xFF)
        val pr = http(req(0x000B, listOf(attr(0x45, "printer-uri", "ipp://x/ipp/print"))))
        val pa = Ipp.parse(pr)!!
        check("IPP Get-Printer-Attributes: ok y repite el id de petición", status(pr) == 0 && pa.requestId == 7)
        check("IPP anuncia que acepta trabajos y los formatos", pa.attrs.any { it.name == "printer-is-accepting-jobs" && it.value[0].toInt() == 1 } &&
            pa.attrs.filter { it.name == "document-format-supported" }.map { it.text() }.containsAll(listOf("application/pdf", "application/octet-stream")))
        check("IPP anuncia su dirección con el host de la petición", pa.attrs.any { it.name == "printer-uri-supported" && it.text() == "ipp://127.0.0.1:$port/ipp/print" })
        val pj = http(req(0x0002, listOf(attr(0x49, "document-format", "application/octet-stream"), attr(0x42, "job-name", "recibo"), attr(0x42, "requesting-user-name", "ana")), comanda()))
        check("IPP Print-Job crudo: ok y entrega los bytes", status(pj) == 0 && got.size == 1 && got[0].data.contentEquals(comanda()) && got[0].jobName == "recibo" && got[0].user == "ana")
        check("IPP Print-Job devuelve job-id y estado completado", Ipp.parse(pj)!!.attrs.any { it.name == "job-state" && it.value[3].toInt() == 9 } && Ipp.parse(pj)!!.attrs.any { it.name == "job-id" })
        val pc = http(req(0x0002, listOf(attr(0x49, "document-format", "application/pdf")), ByteArray(3000) { (it % 251).toByte() }), chunked = true)
        check("IPP con HTTP en trozos (chunked): ok y 3000 bytes", status(pc) == 0 && got.size == 2 && got[1].data.size == 3000 && got[1].format == "application/pdf")
        val pe = http(req(0x0002, listOf(attr(0x49, "document-format", "application/octet-stream")), comanda()), expect = true)
        check("IPP con Expect: 100-continue", status(pe) == 0 && got.size == 3)
        check("IPP formato no soportado", status(http(req(0x0002, listOf(attr(0x49, "document-format", "image/jpeg")), ByteArray(10)))) == Ipp.CLIENT_DOCUMENT_FORMAT_NOT_SUPPORTED && got.size == 3)
        val fa = http(req(0x0002, listOf(attr(0x42, "job-name", "falla"), attr(0x49, "document-format", "application/octet-stream")), ByteArray(4)))
        check("IPP: si el destino falla, responde que no acepta trabajos con el motivo", status(fa) == Ipp.SERVER_NOT_ACCEPTING_JOBS &&
            Ipp.parse(fa)!!.attrs.any { it.name == "status-message" && it.text().contains("papel") })
        info = IppInfo.from(Faults(paperOut = true))
        check("IPP: papel agotado se publica en printer-state-reasons", Ipp.parse(http(req(0x000B, emptyList())))!!.attrs.any { it.name == "printer-state-reasons" && it.text() == "media-empty-error" })
        info = IppInfo.from(Faults(rejectConnections = true))
        check("IPP: rechazo simulado → Print-Job no aceptado", status(http(req(0x0002, listOf(attr(0x49, "document-format", "application/octet-stream")), ByteArray(4)))) == Ipp.SERVER_NOT_ACCEPTING_JOBS)
        info = IppInfo()
        check("IPP: operación desconocida", status(http(req(0x7F00, emptyList()))) == Ipp.SERVER_OPERATION_NOT_SUPPORTED)
        check("IPP: basura no rompe el servidor", status(http(byteArrayOf(1, 2, 3))) == 0x0400 && status(http(req(0x000B, emptyList()))) == 0)
        val get = Socket("127.0.0.1", port).use { s -> s.getOutputStream().write("GET / HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray()); String(s.getInputStream().readBytes()) }
        check("IPP: GET / muestra una página", get.startsWith("HTTP/1.1 200") && get.contains("ipp://"))
        srv.stop(); pool.shutdownNow()
    }
    // Actualización desde GitHub: lectura de version.json
    val good = """{"versionCode":1007,"versionName":"1.1.7","url":"https://github.com/alextx960621-lab/Impresora-Virtual/releases/download/ultima/ImpresoraVirtual.apk"}"""
    val ui = UpdateInfo.parse(good)
    check("version.json válido se lee", ui != null && ui.versionCode == 1007L && ui.versionName == "1.1.7" && ui.apkUrl.endsWith("ImpresoraVirtual.apk"))
    check("versión más nueva que la instalada", ui!!.isNewerThan(1006L) && !ui.isNewerThan(1007L) && !ui.isNewerThan(2000L))
    check("version.json con espacios y saltos de línea", UpdateInfo.parse("{\n  \"versionCode\" : 5,\n  \"versionName\": \"1.1.5\",\n  \"url\": \"https://github.com/alextx960621-lab/Impresora-Virtual/releases/download/ultima/x.apk\"\n}") != null)
    check("enlace de otro sitio: se rechaza", UpdateInfo.parse(good.replace("github.com/alextx960621-lab", "evil.example.com/x")) == null)
    check("enlace de otro repositorio: se rechaza", UpdateInfo.parse(good.replace("Impresora-Virtual/releases", "Otro/releases")) == null)
    check("json incompleto o basura: null", UpdateInfo.parse("{}") == null && UpdateInfo.parse("<html>404</html>") == null && UpdateInfo.parse("") == null)
    println(if (fails == 0) "\nTODO OK" else "\n$fails FALLAS")
    if (fails > 0) System.exit(1)
}
