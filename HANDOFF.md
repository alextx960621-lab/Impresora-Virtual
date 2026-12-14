# HANDOFF – Impresora Virtual 1.1.0 (las 6 vías de entrada)

App Android (Kotlin + Compose, paquete com.alex.impresoravirtual, minSdk 26, targetSdk 34). Compila sola en GitHub Actions (`.github/workflows`, APK de depuración en *Artifacts*).
Reglas de Alex: pasos técnicos los hace quien trabaje; zip completo en la misma respuesta; responder en español; que Alex haga los mínimos pasos y pruebas.

## Estado: las 4 etapas hechas
| Etapa | Contenido |
|---|---|
| 1 | Servidor TCP 9100 en servicio en primer plano, ticket en pantalla |
| 2 | Intérprete ESC/POS (texto, estilos, alineación, corte, cajón, páginas de código, GS k, GS ( k QR, GS v 0 y ESC * imágenes, DLE EOT, GS r). Ya se DIBUJAN QR, códigos de barras (ZXing core 3.5.3) e imágenes |
| 3 | Bluetooth clásico SPP como servidor (`BluetoothSppServer`), visibilidad con cuenta atrás, emparejados y conectados |
| 4 | Historial SQLite (no Room, a propósito), visor hex, exportar PNG/PDF/.bin, repetir y abrir .bin, simulador de fallos, perfiles, registro de conexiones, pitido/vibración |

## Las 6 vías (v1.1.0)
WiFi/USB-tethering/hotspot (TCP 9100, `PrinterService`), Bluetooth SPP (`BluetoothSppServer`), BLE GATT (`BleGattServer`, perfiles en `Model.kt`: los mismos que reconoce `BleSerialPlugin` de POS Control),
servicio de impresión de Android (`VirtualPrintService` + `PdfTickets`: PDF → imagen del ancho del papel → ESC/POS raster), IPP (`IppServer` en Kotlin puro + anuncio mDNS con NsdManager, puerto 6310).
`BtName` (en `BluetoothSppServer.kt`) cambia/restaura el nombre del teléfono para SPP y BLE. `QueueInputStream`/`ChunkedOutputStream` (`StreamUtil.kt`) adaptan BLE a `ConnectionHandler`.
**Sin probar en equipos reales:** BLE (anuncio y MTU varían por marca), mDNS/IPP con clientes reales (Windows, CUPS, Android), el menú de imprimir de Android. IPP no soporta AirPrint de iPhone (haría falta image/urf).

## Mapa del código (`app/src/main/java/com/alex/impresoravirtual`)
- `core/EscPosInterpreter.kt` – bytes → `TicketItem`. Guarda comandos incompletos entre lecturas (`pending`), anota dónde acaba cada corte (`cutEnds`) y contesta estados según `Faults`.
- `core/ConnectionHandler.kt` – lógica común WiFi/Bluetooth/archivo (tickets por corte, bytes crudos por ticket, fallos, registro). Kotlin puro.
- `core/Model.kt` (Channel, Faults, Profile, Ticket…), `core/TicketText.kt` (hex y descripción), `core/CodeImages.kt` (QR y barras con ZXing).
- `core/PrinterService.kt`, `core/BluetoothSppServer.kt`, `core/PrinterState.kt`, `core/HistoryDb.kt`, `core/TicketRenderer.kt` + `core/Exporter.kt`, `core/Alerts.kt`.
- `ui/MainActivity.kt` – toda la pantalla (Compose).

## Cómo se comprobó (sin Android SDK en el entorno de desarrollo)
- `tools/jvm-test/run.sh`: 82 comprobaciones del intérprete, conexiones, fallos, ESC *, QR y barras con ZXing real. Todas OK. Necesita kotlinc 2.0.21 y zxing-core (se compila de https://github.com/zxing/zxing con `javac`; ver cabecera del script).
- Todo `core/*.kt` y `InterpreterTest.kt` se comprobaron de tipos contra el `android.jar` de API 33 (stubs de coroutines y ContextCompat/FileProvider).
- Revisión final (turno 5): `core/*.kt` completo vuelve a pasar la comprobación de tipos contra `android.jar` API 33 y las 82 pruebas JVM siguen en OK; `AndroidManifest.xml`, `printservice.xml` y los 3 `.yml` de CI son XML/YAML válidos; AGP 8.5.2 + Gradle 8.9 + Kotlin 2.0.21 + JDK 17 son una combinación compatible.
- **`ui/MainActivity.kt` (Compose) NO se ha podido compilar fuera de GitHub Actions** (no hay forma de bajar las librerías de Compose en el entorno de desarrollo): se revisó línea a línea tres veces, incluyendo que cada propiedad y función de `PrinterState`, `Bt`, `Settings`, `BtStatus`, `IppStatus`, `Faults`, `BleProfile` que usa la pantalla existe con ese nombre y tipo. Si el primer «Compilar APK» falla, el error exacto sale en el log de Actions y casi seguro es un import o una firma de Compose; corregirlo y volver a subir.

## Notas de diseño
- Al cambiar ajustes con la escucha activa, `PrinterService.start()` reinicia con la configuración nueva.
- El nombre del Bluetooth del teléfono se cambia al configurado y se restaura al detener (se guarda el original en SharedPreferences por si la app muere).
- `Faults` se leen en cada trozo recibido: cambiar el simulador afecta a conexiones ya abiertas.
- No se hicieron los lenguajes de etiquetas (CPCL/TSPL/STAR) del plan original: POS Control no los usa.

## Turno 6: actualización desde GitHub y firma fija
- `app/debug.keystore` (clave de depuración, contraseña `android`, alias `androiddebugkey`) firma SIEMPRE el APK; sin ella cada runner de GitHub firmaba distinto y no se podía actualizar encima.
- `versionCode = 1000 + GITHUB_RUN_NUMBER`, `versionName = 1.1.<run>` cuando compila GitHub; fuera de GitHub quedan 4 y 1.1.0.
- El flujo publica la Release `ultima` (se borra y se crea en cada subida a `main`) con `ImpresoraVirtual.apk` y `version.json`. La app lee `UpdateInfo.VERSION_URL` (core/UpdateInfo.kt, probado en JVM) y descarga/instala con `UpdateInstaller` (core/UpdateInstaller.kt) + `UpdateCard()` en MainActivity (Compose, sin compilar localmente).
- Permiso nuevo `REQUEST_INSTALL_PACKAGES`; `file_paths.xml` con `cache-path updates/`.
- Flujo con reintentos si falla la descarga de dependencias y espejo de Maven Central en `settings.gradle.kts`.
- Pendiente: confirmar con Alex que la prueba WiFi (PowerShell) y Bluetooth (Hacerme visible) funcionan; ver LEEME-PRIMERO §5.
