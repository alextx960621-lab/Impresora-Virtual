#!/bin/sh
# Prueba el intérprete y el manejo de conexiones SIN Android (solo JVM + kotlinc).
# kotlinc: https://github.com/JetBrains/kotlin/releases (v2.0.21) -> ponerlo en el PATH.
set -e
cd "$(dirname "$0")/../.."
C=app/src/main/java/com/alex/impresoravirtual/core
ZX=${ZXING_JAR:-/home/claude/tools/zxing-core.jar}   # zxing-core 3.5.3 (compilado desde github.com/zxing/zxing)
kotlinc -classpath "$ZX" $C/EscPosInterpreter.kt $C/ConnectionHandler.kt $C/Model.kt $C/TicketText.kt $C/CodeImages.kt $C/StreamUtil.kt $C/EscPosRaster.kt $C/IppServer.kt $C/UpdateInfo.kt tools/jvm-test/TestMain.kt -include-runtime -d /tmp/ivtest.jar 2>&1 | grep -v '^warning' || true
java -cp "/tmp/ivtest.jar:$ZX" TestMainKt
