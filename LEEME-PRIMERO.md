# Impresora Virtual — qué hacer (3 pasos)

App Android que hace de **impresora térmica falsa** para probar POS Control sin papel ni impresora real.
Recibe tickets por **6 vías**: WiFi (puerto 9100), **cable USB** (compartir internet), **Bluetooth clásico**, **BLE**, **impresión de Android** (menú de imprimir) e **IPP** (impresión de red estándar). Los muestra en pantalla y los guarda.

## 1. Subir a GitHub
Tu repositorio es **https://github.com/alextx960621-lab/Impresora-Virtual**.
- **Con el archivo `subir-a-github.bat`** (el más fácil, en Windows): descomprime el zip en una carpeta, haz doble clic en `subir-a-github.bat` y sigue lo que pide. La primera vez te pide tu nombre y tu correo y abre el navegador para iniciar sesión en GitHub. Las siguientes veces solo te pregunta qué cambió. Necesita [Git para Windows](https://git-scm.com/download/win) instalado.
- **Sin el .bat:** en la página del repositorio, *Add file › Upload files*, arrastra todo el contenido (incluida la carpeta oculta `.github`) y pulsa *Commit changes*.

GitHub compila solo: no tienes que instalar nada más en tu PC.

## 2. Descargar el APK
En GitHub: pestaña **Actions** › el último «Compilar APK» (círculo verde ✔) › abajo, **Artifacts** › **ImpresoraVirtual-APK**.
Descomprime el .zip y pasa el `.apk` al teléfono. Instálalo (permite «instalar de fuentes desconocidas» si te lo pide).
Si el círculo sale rojo ✘, entra al «Compilar APK», copia el mensaje de error en rojo y pásamelo: se corrige.

## 3. Usarla
1. Abre **Impresora Virtual** y pulsa **Iniciar** (acepta los permisos).
2. **WiFi:** en POS Control, Configuración › Impresoras, elige *Impresora de red* y escribe la **IP y el puerto** que muestra la tarjeta de arriba. Pulsa **Imprimir prueba**.
3. **Bluetooth:** en la tarjeta Bluetooth pulsa **Hacerme visible**. En el otro teléfono busca **«Impresora-Virtual»**, empareja y en POS Control elige *Bluetooth* › Buscar impresoras.
4. Verás el ticket en pantalla, con negrita, tamaños, **QR, códigos de barras e imágenes** dibujados.

## Las 6 vías de entrada
| Vía | Cómo se usa |
|---|---|
| **WiFi** | POS Control › impresora de red › IP y puerto 9100 de la tarjeta de arriba. También sirve el **punto de acceso** del teléfono. |
| **Cable USB** | Conecta el teléfono a la PC, activa «Compartir internet por USB». La PC imprime a la dirección «USB» que muestra la app (puerto 9100). |
| **Bluetooth** | «Hacerme visible», empareja «Impresora-Virtual» y en POS Control elige Bluetooth. |
| **BLE** | La app se anuncia sola. En POS Control elige BLE › Buscar impresoras. En Ajustes se cambia el servicio BLE (5 perfiles). |
| **Impresión de Android** | Actívala una vez: botón «Abrir ajustes de impresión» › Impresora Virtual. Luego sale en el menú de imprimir de Chrome (PWA) y otras apps. |
| **IPP** | `ipp://IP:6310/ipp/print` (la app lo muestra). En Windows: Agregar impresora › por dirección. Los PDF se convierten a imagen del ancho del papel; los datos crudos se interpretan como ESC/POS. |

## Herramientas de prueba
- **Simulador**: papel agotado, tapa abierta, sin conexión, lenta, cortar a mitad, rechazar. La venta en POS Control nunca debe bloquearse.
- **Bytes**: ver lo que mandó POS Control en hexadecimal. **PNG / PDF / .bin**: exportar y compartir. **Repetir** y **Abrir .bin**: repetir un ticket guardado.
- **Conexiones**: quién se conectó y cuándo. **Ajustes**: perfiles 58 mm / 80 mm, codificación, pitido y vibración.

Más detalle técnico para quien siga el proyecto: `HANDOFF.md`.

## 4. Actualizarse sola (desde la versión 1.1.x de GitHub)
Cada vez que subes cambios con `subir-a-github.bat`, GitHub compila y publica el APK en la Release fija **ultima**.
- La app, al abrirse, consulta esa Release. Si hay una versión más nueva muestra la tarjeta **Actualización › Descargar e instalar**.
- La primera vez Android pide «Permitir desde esta fuente» (instalar apps desconocidas) para Impresora Virtual; se activa una sola vez.
- Enlace directo al último APK (sin entrar a Actions): `https://github.com/alextx960621-lab/Impresora-Virtual/releases/download/ultima/ImpresoraVirtual.apk`
- **Importante:** la primera versión con firma fija no se puede instalar encima de la que se instaló antes (otra firma). Una sola vez hay que **desinstalar** la app vieja e instalar esta. Desde entonces las actualizaciones se instalan encima y conservan los ajustes y el historial.

## 5. Cómo probar cada canal
**WiFi desde la PC (Windows).** La PC no descubre la impresora sola; se prueba con la IP que muestra la app (ejemplo `192.168.1.5`, puerto 9100). La PC y el teléfono tienen que estar en la **misma red WiFi** (no «red de invitados»). En PowerShell:
```
$c = New-Object Net.Sockets.TcpClient("192.168.1.5",9100); $b=[Text.Encoding]::UTF8.GetBytes("Hola desde la PC`n`n`n"); $c.GetStream().Write($b,0,$b.Length); $c.Close()
```
Si aparece el ticket en la app, el canal funciona. Para agregarla como impresora de Windows: *Configuración › Impresoras › Agregar › «La impresora que quiero no aparece» › Agregar con dirección IP*, tipo TCP/IP, la IP del teléfono, puerto 9100 y controlador «Generic / Text Only». También se puede agregar por IPP con la dirección `http://192.168.1.5:6310/ipp/print`.

**Bluetooth desde otro teléfono.** En la impresora pulsa **Hacerme visible** y acepta el aviso de Android (dura 5 minutos). En el otro teléfono abre Ajustes › Bluetooth y busca **Impresora-Virtual**; empareja. Después envía desde una app de terminal Bluetooth o, en POS Control, elige esa impresora entre las emparejadas. Si no aparece: Bluetooth y Ubicación encendidos en el otro teléfono, y acerca los equipos.
