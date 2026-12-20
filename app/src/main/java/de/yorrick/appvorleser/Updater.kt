package de.yorrick.appvorleser

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Holt neue Versionen aus den GitHub-Releases des öffentlichen Repos und übergibt sie an den Android-Installer.
 * Netzwerkfunktionen blockieren, also nie auf dem Haupt-Thread aufrufen.
 */
object Updater {

    const val REPO = "Phynixxx/app-vorleser"

    data class Release(val versionCode: Int, val name: String, val notes: String, val apkUrl: String, val size: Long = 0L)

    /** Neueste Version auf GitHub, oder null, wenn es noch keine gibt. */
    fun latest(): Release? {
        val conn = (URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "App-Vorleser")
        }
        try {
            val code = conn.responseCode
            if (code == 404) return null
            if (code !in 200..299) throw IOException("GitHub antwortet mit HTTP $code")
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.optString("tag_name")
            val versionCode = tag.filter { it.isDigit() }.toIntOrNull()
                ?: throw IOException("Unbekanntes Versionsformat: $tag")
            val assets = json.optJSONArray("assets")
            var apkUrl: String? = null
            var apkSize = 0L
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    if (asset.optString("name").endsWith(".apk")) {
                        apkUrl = asset.optString("browser_download_url")
                        apkSize = asset.optLong("size", 0L)
                    }
                }
            }
            if (apkUrl.isNullOrBlank()) throw IOException("Im Release $tag fehlt die APK")
            val name = json.optString("name").removePrefix("App-Vorleser ").ifBlank { tag }
            return Release(versionCode, name, json.optString("body").trim(), apkUrl, apkSize)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Lädt die APK in den Cache der App und gibt die Datei zurück. Liegt sie für diese Version schon
     * vollständig dort (Größe stimmt mit GitHub überein), wird nichts geladen.
     * [onProgress] bekommt geladene Bytes und Gesamtgröße (-1, wenn unbekannt).
     */
    fun download(context: Context, release: Release, onProgress: (done: Long, total: Long) -> Unit): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "app-vorleser-${release.versionCode}.apk")
        val part = File(dir, "app-vorleser-${release.versionCode}.apk.part")
        dir.listFiles()?.forEach { if (it != target) it.delete() }
        if (release.size > 0 && target.length() == release.size) return target
        target.delete()
        val conn = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "App-Vorleser")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("Download fehlgeschlagen, HTTP $code")
            val total = if (release.size > 0) release.size else conn.contentLengthLong
            conn.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
            }
            if (part.length() == 0L) throw IOException("Die heruntergeladene Datei ist leer")
            if (total > 0 && part.length() != total) throw IOException("Der Download ist unvollständig")
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            conn.disconnect()
        }
        if (!part.renameTo(target)) throw IOException("Die Datei konnte nicht abgelegt werden")
        return target
    }

    /** Öffnet den Android-Installer für die heruntergeladene APK. */
    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
