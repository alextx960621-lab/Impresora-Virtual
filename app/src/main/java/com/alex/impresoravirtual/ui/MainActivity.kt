package com.alex.impresoravirtual.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alex.impresoravirtual.core.*
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PrinterState.load(this)
        PrinterState.init(applicationContext)
        setContent { MaterialTheme { Screen() } }
    }
}

@Composable
fun Screen() {
    val ctx = LocalContext.current
    val running by PrinterState.running.collectAsStateWithLifecycle()
    val error by PrinterState.error.collectAsStateWithLifecycle()
    val settings by PrinterState.settings.collectAsStateWithLifecycle()
    val tickets by PrinterState.tickets.collectAsStateWithLifecycle()
    val bt by PrinterState.bt.collectAsStateWithLifecycle()
    val btClients by PrinterState.btClients.collectAsStateWithLifecycle()
    val ipp by PrinterState.ipp.collectAsStateWithLifecycle()
    val faults by PrinterState.faults.collectAsStateWithLifecycle()
    val conns by PrinterState.conns.collectAsStateWithLifecycle()
    var showCfg by remember { mutableStateOf(false) }
    var showFaults by remember { mutableStateOf(false) }
    var showConns by remember { mutableStateOf(false) }
    var hexOf by remember { mutableStateOf<Ticket?>(null) }
    val openBin = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) Thread {
            try {
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null && bytes.size <= 4_000_000) PrinterState.replay(bytes, "archivo .bin")
            } catch (_: Exception) { }
        }.start()
    }
    var btOpen by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }

    // Permisos: notificaciones (Android 13+) y Bluetooth (Android 12+). Al terminar se (re)inicia el servicio.
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        PrinterService.start(ctx); refresh++
    }
    fun missingPerms(includeNotif: Boolean): Array<String> {
        val l = Bt.missingPermissions(ctx).toMutableList()
        if (includeNotif && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            l.add(Manifest.permission.POST_NOTIFICATIONS)
        return l.toTypedArray()
    }
    fun startWithPermissions() {
        val m = missingPerms(true)
        if (m.isEmpty()) PrinterService.start(ctx) else perms.launch(m)
    }

    val enableBt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }
    val discoverable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode != android.app.Activity.RESULT_CANCELED) {
            // el resultado es la duración en segundos; algunos equipos devuelven RESULT_OK (-1): usar los 300 s pedidos
            val secs = if (r.resultCode > 0) r.resultCode else 300
            PrinterState.btUpdate { it.copy(discoverableUntil = System.currentTimeMillis() + secs * 1000L) }
        }
        refresh++
    }
    fun makeVisible() {
        val m = Bt.missingPermissions(ctx)
        if (m.isNotEmpty()) perms.launch(m.toTypedArray()) else discoverable.launch(Bt.discoverableIntent(300))
    }

    LaunchedEffect(settings.keepScreenOn) {
        val w = (ctx as ComponentActivity).window
        if (settings.keepScreenOn) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    // reloj para la cuenta atrás de visibilidad
    LaunchedEffect(bt.discoverableUntil) {
        while (bt.discoverableUntil > System.currentTimeMillis()) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) }
        now = System.currentTimeMillis()
    }

    val adapterOn = remember(refresh, bt) { try { Bt.adapter(ctx)?.isEnabled == true } catch (_: SecurityException) { false } }
    val paired = remember(refresh, bt, btClients) { Bt.paired(ctx) }
    val addresses = remember(refresh, running, ipp) { PrinterState.localAddresses() }
    val secsLeft = ((bt.discoverableUntil - now) / 1000).coerceAtLeast(0)

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding().padding(12.dp)) {
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(if (running) "● WiFi escuchando" else "○ WiFi detenido", fontWeight = FontWeight.Bold,
                        color = if (running) Color(0xFF1F8236) else Color(0xFF9CA3AF))
                    if (addresses.isEmpty()) Text("Sin red: conecta el WiFi, el cable USB (compartir internet) o activa el punto de acceso")
                    addresses.forEach { (via, ip) -> Text("$via: $ip   Puerto: ${settings.port}", fontFamily = FontFamily.Monospace, fontSize = 13.sp) }
                    Text("Papel: ${if (settings.cols == 32) "58 mm" else "80 mm"}", fontSize = 12.sp, color = Color.Gray)
                    error?.let { Text(it, color = Color(0xFFE4002B)) }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { if (running || bt.listening || bt.bleListening || ipp.listening) PrinterService.stop(ctx) else startWithPermissions() }) {
                            Text(if (running || bt.listening || bt.bleListening || ipp.listening) "Detener" else "Iniciar") }
                        OutlinedButton(onClick = { showCfg = true }) { Text("Ajustes") }
                        OutlinedButton(onClick = { PrinterState.clear() }) { Text("Borrar todo") }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val simulating = faults.notPrinting || faults.slowMs > 0 || faults.dropAfterBytes > 0 || faults.rejectConnections
                        OutlinedButton(onClick = { showFaults = true }) { Text(if (simulating) "Simulador ⚠" else "Simulador") }
                        OutlinedButton(onClick = { showConns = true }) { Text("Conexiones") }
                        OutlinedButton(onClick = { openBin.launch(arrayOf("*/*")) }) { Text("Abrir .bin") }
                    }
                    if (faults.notPrinting || faults.slowMs > 0 || faults.dropAfterBytes > 0 || faults.rejectConnections) {
                        val l = buildList {
                            faults.reason()?.let { add(it) }
                            if (faults.slowMs > 0) add("respuesta lenta ${faults.slowMs} ms")
                            if (faults.dropAfterBytes > 0) add("corte tras ${faults.dropAfterBytes} bytes")
                            if (faults.rejectConnections) add("rechaza conexiones")
                        }
                        Text("⚠ Simulando: " + l.joinToString(", "), fontSize = 12.sp, color = Color(0xFFB45309))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    val title = when {
                        !settings.btEnabled -> "○ Bluetooth desactivado en Ajustes"
                        !bt.supported -> "○ Este equipo no tiene Bluetooth"
                        bt.listening -> "● Bluetooth escuchando"
                        else -> "○ Bluetooth detenido"
                    }
                    Text(title, fontWeight = FontWeight.Bold,
                        color = if (bt.listening) Color(0xFF1F8236) else Color(0xFF9CA3AF))
                    if (bt.listening) {
                        Text("Busca en el otro teléfono: ${bt.deviceName ?: settings.btName}")
                        Text(if (secsLeft > 0) "Visible para emparejar: %d:%02d".format(secsLeft / 60, secsLeft % 60)
                             else "No visible (solo se conectan los ya emparejados)", fontSize = 12.sp, color = Color.Gray)
                    }
                    bt.error?.let { Text(it, color = Color(0xFFE4002B), fontSize = 13.sp) }
                    if (settings.bleEnabled) {
                        if (bt.bleListening) Text("● BLE anunciándose (${bt.bleProfile})", fontSize = 13.sp, color = Color(0xFF1F8236))
                        else Text("○ BLE detenido", fontSize = 13.sp, color = Color.Gray)
                        bt.bleError?.let { Text(it, color = Color(0xFFE4002B), fontSize = 13.sp) }
                    }
                    if (btClients.isNotEmpty()) Text("Conectados ahora: " + btClients.joinToString { it.name }, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (settings.btEnabled && bt.supported) {
                            if (!bt.hasPermission) {
                                Button(onClick = { perms.launch(Bt.runtimePermissions()) }) { Text("Dar permiso") }
                            } else if (!adapterOn) {
                                Button(onClick = { enableBt.launch(android.content.Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }) { Text("Encender Bluetooth") }
                            } else {
                                Button(onClick = { makeVisible() }) { Text(if (secsLeft > 0) "Renovar visibilidad" else "Hacerme visible") }
                            }
                        }
                        OutlinedButton(onClick = { btOpen = !btOpen; refresh++ }) { Text(if (btOpen) "Ocultar" else "Emparejados") }
                    }
                    if (btOpen) {
                        Spacer(Modifier.height(8.dp))
                        if (paired.isEmpty()) Text("Sin dispositivos emparejados (o falta el permiso).", fontSize = 13.sp, color = Color.Gray)
                        paired.forEach { (n, a) ->
                            val on = btClients.any { it.address == a }
                            Text("${if (on) "●" else "○"} $n  ($a)", fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                                color = if (on) Color(0xFF1F8236) else Color.Unspecified)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("Otras entradas", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    // IPP: impresión de red estándar (Windows, Linux, Android)
                    if (!settings.ippEnabled) Text("○ IPP desactivado en Ajustes", fontSize = 13.sp, color = Color.Gray)
                    else if (ipp.listening) {
                        Text("● IPP escuchando" + if (ipp.advertised) " (visible en la red)" else "", fontSize = 13.sp, color = Color(0xFF1F8236))
                        addresses.take(2).forEach { (_, ip) -> Text("ipp://$ip:${ipp.port}/ipp/print", fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                    } else Text("○ IPP detenido", fontSize = 13.sp, color = Color.Gray)
                    ipp.error?.let { Text(it, color = Color(0xFFE4002B), fontSize = 13.sp) }
                    Spacer(Modifier.height(8.dp))
                    Text("Impresión de Android: actívala una vez en Ajustes › Impresión para que «Impresora Virtual» salga en el menú de imprimir de Chrome y otras apps.", fontSize = 12.sp, color = Color.Gray)
                    OutlinedButton(onClick = {
                        try { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_PRINT_SETTINGS)) } catch (_: Exception) { }
                    }) { Text("Abrir ajustes de impresión") }
                    Spacer(Modifier.height(8.dp))
                    Text("Cable USB: conecta el teléfono a la PC y activa «Compartir internet por USB» (Ajustes › Conexiones › Punto de acceso). La PC imprime a la dirección «USB» de arriba, puerto ${settings.port}.", fontSize = 12.sp, color = Color.Gray)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        item {
            UpdateCard()
            Spacer(Modifier.height(8.dp))
        }
        items(tickets, key = { it.id }) { t ->
            Column(Modifier.fillMaxWidth().background(Color(0xFFE5E7EB))) {
                Paper(t, settings.cols)
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                    val pad = PaddingValues(horizontal = 8.dp)
                    TextButton(onClick = { hexOf = t }, contentPadding = pad) { Text("Bytes", fontSize = 12.sp) }
                    TextButton(onClick = { PrinterState.replay(t.raw, "repetición #${t.id}") }, contentPadding = pad) { Text("Repetir", fontSize = 12.sp) }
                    TextButton(onClick = { Thread { runCatching { Exporter.share(ctx, Exporter.png(ctx, t, settings.cols), "image/png") } }.start() }, contentPadding = pad) { Text("PNG", fontSize = 12.sp) }
                    TextButton(onClick = { Thread { runCatching { Exporter.share(ctx, Exporter.pdf(ctx, t, settings.cols), "application/pdf") } }.start() }, contentPadding = pad) { Text("PDF", fontSize = 12.sp) }
                    TextButton(onClick = { Thread { runCatching { Exporter.share(ctx, Exporter.bin(ctx, t), "application/octet-stream") } }.start() }, contentPadding = pad) { Text(".bin", fontSize = 12.sp) }
                    TextButton(onClick = { PrinterState.delete(t.id) }, contentPadding = pad) { Text("Borrar", fontSize = 12.sp, color = Color(0xFFE4002B)) }
                }
            }
        }
    }
    if (showCfg) Cfg(settings) { showCfg = false }
    if (showFaults) FaultsDialog(faults) { showFaults = false }
    if (showConns) ConnDialog(conns) { showConns = false }
    hexOf?.let { HexDialog(it) { hexOf = null } }
}

/** Busca la versión nueva en GitHub al abrir la app (y con el botón) y la instala encima de la actual. */
@Composable
fun UpdateCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val installedCode = remember { UpdateInstaller.currentCode(ctx) }
    val installedName = remember { UpdateInstaller.currentName(ctx) }
    var info by remember { mutableStateOf<UpdateInfo?>(null) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun check() {
        scope.launch {
            busy = true; message = "Buscando versión nueva…"
            val r = withContext(Dispatchers.IO) { UpdateInstaller.fetch() }
            busy = false
            if (r == null) { info = null; message = "No se pudo consultar (¿hay internet?)" }
            else if (r.isNewerThan(installedCode)) { info = r; message = "Hay una versión nueva: ${r.versionName}" }
            else { info = null; message = "Ya tienes la última versión" }
        }
    }
    fun install(i: UpdateInfo) {
        scope.launch {
            if (!UpdateInstaller.canInstall(ctx)) {
                message = "Activa «Permitir desde esta fuente» y vuelve a pulsar «Descargar e instalar»."
                try { ctx.startActivity(UpdateInstaller.permissionIntent(ctx)) } catch (_: Exception) { }
                return@launch
            }
            busy = true; message = "Descargando…"
            val f = withContext(Dispatchers.IO) { UpdateInstaller.download(ctx, i) }
            busy = false
            if (f == null) message = "La descarga falló. Prueba otra vez."
            else {
                message = "Abriendo el instalador de Android…"
                try { ctx.startActivity(UpdateInstaller.installIntent(ctx, f)) } catch (e: Exception) { message = "No se pudo abrir el instalador: ${e.message}" }
            }
        }
    }
    LaunchedEffect(Unit) { check() }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text("Actualización", fontWeight = FontWeight.Bold)
            Text("Versión instalada: $installedName", fontSize = 12.sp, color = Color.Gray)
            if (message.isNotEmpty()) Text(message, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            Row {
                OutlinedButton(onClick = { check() }, enabled = !busy) { Text("Buscar actualización") }
                info?.let { i ->
                    Button(onClick = { install(i) }, enabled = !busy, modifier = Modifier.padding(start = 8.dp)) { Text("Descargar e instalar") }
                }
            }
        }
    }
}

@Composable
fun Paper(t: Ticket, cols: Int) {
    val fmt = remember { SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault()) }
    Column(Modifier.padding(8.dp).fillMaxWidth().background(Color.White).padding(10.dp)) {
        Text("${fmt.format(Date(t.time))} · ${t.channel.label} · ${t.origin} · ${t.bytes} bytes", fontSize = 10.sp, color = Color.Gray)
        t.note?.let { Text(it, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFE4002B)) }
        t.items.forEach { it ->
            when (it) {
                is TicketItem.Line -> Text(
                    it.text.ifEmpty { " " }, Modifier.fillMaxWidth(), fontFamily = FontFamily.Monospace,
                    fontSize = (if (cols == 32) 13 else 11).sp * (if (it.dw || it.dh) 1.6f else 1f),
                    fontWeight = if (it.bold) FontWeight.Bold else FontWeight.Normal,
                    textDecoration = if (it.underline) TextDecoration.Underline else null,
                    textAlign = when (it.align) { 1 -> TextAlign.Center; 2 -> TextAlign.End; else -> TextAlign.Start })
                is TicketItem.Cut -> Text("✂ - - - - - corte - - - - -", Modifier.fillMaxWidth(), color = Color.Gray, textAlign = TextAlign.Center, fontSize = 11.sp)
                is TicketItem.Drawer -> Text("[ cajón abierto ]", color = Color.Gray, fontSize = 11.sp)
                is TicketItem.Barcode -> {
                    val g = remember(it.type, it.data) { CodeImages.barcode(it.type, it.data) }
                    if (g != null) {
                        // una sola fila de puntos: se estira a 64 dp de alto y cada punto mide ~1,3 dp de ancho
                        BitsImage(g.bits, g.width, g.height, dotW = 1.3.dp, dotH = (64f / g.height).dp, align = it.align)
                    }
                    Text(it.data, Modifier.fillMaxWidth(), fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                        textAlign = when (it.align) { 1 -> TextAlign.Center; 2 -> TextAlign.End; else -> TextAlign.Start })
                }
                is TicketItem.Qr -> {
                    val g = remember(it.data) { CodeImages.qr(it.data) }
                    if (g != null) BitsImage(g.bits, g.width, g.height, dotW = 4.dp, dotH = 4.dp, align = it.align)
                    else Text("[QR: ${it.data}]", Modifier.fillMaxWidth(), fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center)
                }
                is TicketItem.Raster -> {
                    // 1 punto de la impresora = fontSp * 0.05 dp, para que la imagen mida lo mismo que el texto del papel
                    val dot = ((if (cols == 32) 13f else 11f) * 0.05f).dp
                    BitsImage(it.bits, it.widthPx, it.heightPx, dotW = dot, dotH = dot, align = it.align)
                }
            }
        }
    }
}

/** Dibuja puntos blanco/negro (logo, QR, código de barras) con cada punto de [dotW] x [dotH], alineada como indicó la impresora. */
@Composable
fun BitsImage(bits: BooleanArray, w: Int, h: Int, dotW: Dp, dotH: Dp, align: Int) {
    if (w <= 0 || h <= 0 || bits.size < w * h) return
    val img = remember(bits, w, h) {
        val px = IntArray(w * h) { if (bits[it]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = when (align) { 1 -> Alignment.Center; 2 -> Alignment.CenterEnd; else -> Alignment.CenterStart }) {
        Image(bitmap = img, contentDescription = null, modifier = Modifier.size(dotW * w, dotH * h),
            contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.None)
    }
}

@Composable
fun Cfg(s: Settings, close: () -> Unit) {
    val ctx = LocalContext.current
    var port by remember { mutableStateOf(s.port.toString()) }
    var cols by remember { mutableStateOf(s.cols) }
    var keep by remember { mutableStateOf(s.keepScreenOn) }
    var cp by remember { mutableStateOf(s.codePage) }
    var btOn by remember { mutableStateOf(s.btEnabled) }
    var btName by remember { mutableStateOf(s.btName) }
    var btRename by remember { mutableStateOf(s.btRename) }
    var aSound by remember { mutableStateOf(s.alertSound) }
    var aVib by remember { mutableStateOf(s.alertVibrate) }
    var bleOn by remember { mutableStateOf(s.bleEnabled) }
    var bleProfile by remember { mutableStateOf(s.bleProfile) }
    var ippOn by remember { mutableStateOf(s.ippEnabled) }
    var ippPort by remember { mutableStateOf(s.ippPort.toString()) }
    AlertDialog(onDismissRequest = close,
        confirmButton = { TextButton(onClick = {
            PrinterState.save(ctx, Settings(port.toIntOrNull()?.coerceIn(1024, 65535) ?: 9100, cols, keep, cp,
                btOn, btName.trim().ifEmpty { "Impresora-Virtual" }, btRename, aSound, aVib,
                bleOn, bleProfile, ippOn, ippPort.toIntOrNull()?.coerceIn(1024, 65535) ?: 6310))
            // si la escucha está activa, se reinicia sola con los ajustes nuevos
            if (PrinterState.running.value || PrinterState.bt.value.listening) PrinterService.start(ctx)
            close()
        }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancelar") } },
        title = { Text("Ajustes") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Perfil de impresora")
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Profile.ALL.forEach { pf ->
                    OutlinedButton(onClick = { cols = pf.cols; cp = pf.codePage; btName = pf.btName }, Modifier.padding(end = 4.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp)) { Text(pf.name, fontSize = 11.sp) }
                }
            }
            OutlinedTextField(port, { port = it.filter(Char::isDigit) }, label = { Text("Puerto WiFi") }, singleLine = true)
            Text("Ancho de papel")
            Row { listOf(32 to "58 mm", 48 to "80 mm").forEach { (c, l) ->
                RadioButton(cols == c, { cols = c }); Text(l, Modifier.padding(top = 12.dp, end = 12.dp)) } }
            Text("Codificación")
            Row { listOf("CP437", "CP850", "CP858", "windows-1252").forEach { n ->
                FilterChip(cp == n, { cp = n }, { Text(n, fontSize = 10.sp) }, Modifier.padding(end = 4.dp)) } }
            Row { Switch(keep, { keep = it }); Text("  Mantener pantalla encendida", Modifier.padding(top = 12.dp)) }
            Spacer(Modifier.height(8.dp))
            Row { Switch(btOn, { btOn = it }); Text("  Recibir por Bluetooth", Modifier.padding(top = 12.dp)) }
            OutlinedTextField(btName, { btName = it.take(40) }, label = { Text("Nombre Bluetooth") }, singleLine = true, enabled = btOn)
            Row { Switch(btRename, { btRename = it }, enabled = btOn)
                Text("  Usar ese nombre como nombre del teléfono mientras escucha (se restaura al detener)", Modifier.padding(top = 4.dp), fontSize = 12.sp) }
            Spacer(Modifier.height(8.dp))
            Row { Switch(bleOn, { bleOn = it }); Text("  Anunciarse como impresora BLE", Modifier.padding(top = 12.dp)) }
            if (bleOn) {
                Text("Servicio BLE", fontSize = 12.sp, color = Color.Gray)
                BleProfile.ALL.forEach { pf ->
                    Row { RadioButton(bleProfile == pf.name, { bleProfile = pf.name }); Text(pf.name, Modifier.padding(top = 12.dp), fontSize = 13.sp) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row { Switch(ippOn, { ippOn = it }); Text("  Servidor IPP (impresión de red)", Modifier.padding(top = 12.dp)) }
            OutlinedTextField(ippPort, { ippPort = it.filter(Char::isDigit).take(5) }, label = { Text("Puerto IPP") }, singleLine = true, enabled = ippOn)
            Spacer(Modifier.height(8.dp))
            Row { Switch(aSound, { aSound = it }); Text("  Pitido al recibir un ticket", Modifier.padding(top = 12.dp)) }
            Row { Switch(aVib, { aVib = it }); Text("  Vibrar al recibir un ticket", Modifier.padding(top = 12.dp)) }
            Text("Los cambios se aplican al guardar.", fontSize = 11.sp, color = Color.Gray)
        } })
}


@Composable
fun FaultsDialog(f: Faults, close: () -> Unit) {
    val ctx = LocalContext.current
    var paper by remember { mutableStateOf(f.paperOut) }
    var cover by remember { mutableStateOf(f.coverOpen) }
    var off by remember { mutableStateOf(f.offline) }
    var reject by remember { mutableStateOf(f.rejectConnections) }
    var slow by remember { mutableStateOf(f.slowMs.toString()) }
    var drop by remember { mutableStateOf(f.dropAfterBytes.toString()) }
    AlertDialog(onDismissRequest = close,
        confirmButton = { TextButton(onClick = {
            PrinterState.saveFaults(ctx, Faults(paper, cover, off, slow.toIntOrNull()?.coerceIn(0, 60000) ?: 0,
                drop.toIntOrNull()?.coerceIn(0, 1_000_000) ?: 0, reject))
            close()
        }) { Text("Aplicar") } },
        dismissButton = { TextButton(onClick = {
            PrinterState.saveFaults(ctx, Faults()); close()
        }) { Text("Quitar todos") } },
        title = { Text("Simulador de fallos") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("El estado se devuelve a las consultas del punto de venta (DLE EOT y GS r). Con papel, tapa o sin conexión el ticket queda marcado como NO IMPRESO.", fontSize = 12.sp, color = Color.Gray)
            Spacer(Modifier.height(8.dp))
            Row { Switch(paper, { paper = it }); Text("  Papel agotado", Modifier.padding(top = 12.dp)) }
            Row { Switch(cover, { cover = it }); Text("  Tapa abierta", Modifier.padding(top = 12.dp)) }
            Row { Switch(off, { off = it }); Text("  Impresora sin conexión", Modifier.padding(top = 12.dp)) }
            Row { Switch(reject, { reject = it }); Text("  Rechazar conexiones nuevas", Modifier.padding(top = 12.dp)) }
            OutlinedTextField(slow, { slow = it.filter(Char::isDigit).take(5) }, label = { Text("Respuesta lenta (ms de retraso, 0 = no)") }, singleLine = true)
            OutlinedTextField(drop, { drop = it.filter(Char::isDigit).take(7) }, label = { Text("Cortar la conexión tras N bytes (0 = no)") }, singleLine = true)
        } })
}

@Composable
fun ConnDialog(list: List<ConnEvent>, close: () -> Unit) {
    val fmt = remember { SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault()) }
    AlertDialog(onDismissRequest = close,
        confirmButton = { TextButton(onClick = close) { Text("Cerrar") } },
        title = { Text("Registro de conexiones") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            if (list.isEmpty()) Text("Todavía no se ha conectado nadie.", color = Color.Gray)
            list.forEach { e ->
                Text("${fmt.format(Date(e.time))}  ${e.channel.label}  ${e.origin}\n   ${e.event}" + if (e.bytes > 0) " · ${e.bytes} bytes" else "",
                    fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(4.dp))
            }
        } })
}

@Composable
fun HexDialog(t: Ticket, close: () -> Unit) {
    AlertDialog(onDismissRequest = close,
        confirmButton = { TextButton(onClick = close) { Text("Cerrar") } },
        title = { Text("Ticket #${t.id} · ${t.bytes} bytes") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            t.note?.let { Text(it, color = Color(0xFFE4002B), fontWeight = FontWeight.Bold) }
            Text("Interpretación (${t.codePage})", fontWeight = FontWeight.Bold)
            TicketText.describe(t.items).forEach { Text(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
            Spacer(Modifier.height(8.dp))
            Text("Bytes en hexadecimal", fontWeight = FontWeight.Bold)
            Text(TicketText.hexDump(t.raw), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        } })
}
