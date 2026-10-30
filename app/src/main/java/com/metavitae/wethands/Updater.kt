package com.metavitae.wethands

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * UPDATE on NEW VERSION (tester build only, founder Oct 29: "update the testers' phones without making them reinstall"):
 * downloads the newest Handloft Test from the install page's public GitHub release (same name every version) and opens
 * Android's own installer over this one, so the code, the signs and the settings stay. Android asks once to let Handloft
 * Test install apps; after that it is one tap on Android's "Update".
 */
object Updater {
    private const val URL_APK = "https://github.com/Metavitae/handloft-test/releases/latest/download/Handloft-Test.apk"
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var busy = false

    fun start(a: Activity, say: (String) -> Unit) {
        if (busy) return
        // the first time: Android's "Install unknown apps" switch for Handloft Test; UPDATE again after turning it on
        if (!a.packageManager.canRequestPackageInstalls()) {
            say(Lang.t("Turn on \"Allow from this source\", come back, and tap UPDATE again.", "Activa \"Permitir de esta fuente\", regresa y toca ACTUALIZAR otra vez."))
            runCatching { a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}"))) }
            return
        }
        busy = true
        val app = a.applicationContext
        val file = File(File(app.cacheDir, "updates").apply { mkdirs() }, "Handloft-Test.apk")
        Thread {
            val result = runCatching {
                val conn = URL(URL_APK).openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = 15000; conn.readTimeout = 30000; conn.instanceFollowRedirects = true
                    if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
                    val total = conn.contentLengthLong
                    var got = 0L; var shown = -1
                    conn.inputStream.use { inp -> file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = inp.read(buf); if (n < 0) break
                            out.write(buf, 0, n); got += n
                            val pct = if (total > 0) (got * 100 / total).toInt() else -1
                            if (pct >= 0 && pct / 10 != shown) { shown = pct / 10; main.post { say(Lang.t("Downloading… $pct%", "Descargando… $pct%")) } }
                        }
                    } }
                } finally { conn.disconnect() }
                // only a real, newer Handloft Test goes to the installer
                val info = app.packageManager.getPackageArchiveInfo(file.path, 0) ?: throw IllegalStateException("not an app")
                if (info.packageName != app.packageName) throw IllegalStateException("another app")
                if (!Tester.newer(info.versionName ?: "", BuildConfig.VERSION_NAME)) "same"
                else "ok"
            }
            main.post {
                busy = false
                when (result.getOrNull()) {
                    "ok" -> {
                        say(Lang.t("Tap Update on Android's screen.", "Toca Actualizar en la pantalla de Android."))
                        val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", file)
                        runCatching { a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                            .onFailure { say(Lang.t("The installer didn't open. Use the Drive folder this time.", "El instalador no abrió. Esta vez usa la carpeta de Drive.")) }
                    }
                    "same" -> say(Lang.t("The newest version isn't ready yet. Try again in a few minutes.", "La versión nueva aún no está lista. Intenta en unos minutos."))
                    else -> say(Lang.t("Not downloaded: no internet? Try again later.", "No se descargó: ¿sin internet? Intenta más tarde."))
                }
            }
        }.start()
    }
}
