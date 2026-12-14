package com.alex.impresoravirtual.core

/** Lo que dice `version.json` de la Release «ultima» de GitHub (lo crea el flujo de compilación en cada subida). */
data class UpdateInfo(val versionCode: Long, val versionName: String, val apkUrl: String) {
    companion object {
        const val REPO = "alextx960621-lab/Impresora-Virtual"
        const val VERSION_URL = "https://github.com/$REPO/releases/download/ultima/version.json"

        /** Lee el JSON plano de version.json. null si falta algo o el enlace no es de este repositorio. */
        fun parse(json: String): UpdateInfo? {
            val code = Regex("\"versionCode\"\\s*:\\s*(\\d+)").find(json)?.groupValues?.get(1)?.toLongOrNull() ?: return null
            val name = Regex("\"versionName\"\\s*:\\s*\"([^\"]*)\"").find(json)?.groupValues?.get(1) ?: return null
            val url = Regex("\"url\"\\s*:\\s*\"([^\"]+)\"").find(json)?.groupValues?.get(1) ?: return null
            // Solo se descarga de la Release de este mismo repositorio (nunca de un enlace cualquiera).
            if (!url.startsWith("https://github.com/$REPO/releases/download/")) return null
            return UpdateInfo(code, name, url)
        }
    }

    fun isNewerThan(installedCode: Long) = versionCode > installedCode
}
