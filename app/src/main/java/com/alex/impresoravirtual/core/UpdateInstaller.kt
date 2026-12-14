package com.alex.impresoravirtual.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Busca, descarga e instala la versión nueva publicada en GitHub. Todo lo de red va fuera del hilo principal. */
object UpdateInstaller {
    fun currentCode(ctx: Context): Long = try {
        PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(ctx.packageName, 0))
    } catch (_: Exception) { 0L }

    fun currentName(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    } catch (_: Exception) { "?" }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 20_000; instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ImpresoraVirtual")
        }

    /** Lee version.json de GitHub. null si no hay internet o la respuesta no es válida. */
    fun fetch(): UpdateInfo? = try {
        val c = open(UpdateInfo.VERSION_URL)
        try { if (c.responseCode == 200) UpdateInfo.parse(c.inputStream.bufferedReader().use { it.readText() }) else null }
        finally { c.disconnect() }
    } catch (_: Exception) { null }

    /** Baja el APK a la carpeta de caché de la app. null si falla o el archivo no parece un APK (zip). */
    fun download(ctx: Context, info: UpdateInfo): File? = try {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "ImpresoraVirtual.apk")
        val c = open(info.apkUrl)
        try {
            if (c.responseCode != 200) null
            else {
                c.inputStream.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
                val head = out.inputStream().use { s -> ByteArray(2).also { s.read(it) } }
                if (out.length() > 100_000 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) out else null
            }
        } finally { c.disconnect() }
    } catch (_: Exception) { null }

    /** Desde Android 8 hay que permitir a la app «instalar apps desconocidas» una vez. */
    fun canInstall(ctx: Context): Boolean = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun permissionIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun installIntent(ctx: Context, apk: File): Intent {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
