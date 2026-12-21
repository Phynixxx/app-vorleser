package de.yorrick.appvorleser

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Diagnose für Abstürze und Prozessenden: schreibt sie in den Verlauf. */
object Absturz {
    private const val KEY_LETZTES_ENDE = "letztesEnde"
    private var installiert = false

    /** Installiert den Handler für ungefangene Ausnahmen genau einmal pro Prozess. */
    @Synchronized
    fun installieren(context: Context) {
        if (installiert) return
        installiert = true
        val app = context.applicationContext
        val vorher = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                val frames = e.stackTrace
                val eigene = frames.filter { it.className.startsWith("de.yorrick.appvorleser") }
                val stack = (if (eigene.isNotEmpty()) eigene else frames.toList()).take(4)
                    .joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
                val nachricht = e.message.orEmpty().take(150)
                Verlauf.hinzufuegenSofort(
                    app,
                    Verlauf.Eintrag(
                        System.currentTimeMillis(), "Vorleser", "Absturz",
                        "${e.javaClass.name} · „$nachricht“ · Thread ${thread.name} · $stack",
                    ),
                )
            } catch (t: Throwable) {
                // Der Handler darf selbst nie werfen
            }
            vorher?.uncaughtException(thread, e)
        }
    }

    /** Protokolliert Prozessenden, die neuer sind als das zuletzt protokollierte (ab API 30). Beim ersten Mal nur das jüngste. */
    fun beendigungenProtokollieren(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val prefs = context.applicationContext.getSharedPreferences(Verlauf.DATEI, Context.MODE_PRIVATE)
            val letztes = prefs.getLong(KEY_LETZTES_ENDE, 0L)
            val alle = context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(context.packageName, 0, 5)
                .sortedByDescending { it.timestamp }
            val neu = if (letztes == 0L) alle.take(1) else alle.filter { it.timestamp > letztes }
            if (neu.isEmpty()) return
            // Älteste zuerst, damit das jüngste Ende oben im Verlauf steht
            neu.reversed().forEach {
                val zeit = SimpleDateFormat("dd.MM. HH:mm:ss", Locale.GERMANY).format(Date(it.timestamp))
                Verlauf.hinzufuegen(
                    context,
                    Verlauf.Eintrag(
                        System.currentTimeMillis(), "Vorleser", "Vorheriges Ende: ${grund(it.reason)}",
                        "${it.description.orEmpty()} · Wichtigkeit ${it.importance} · Zeitpunkt $zeit",
                    ),
                )
            }
            prefs.edit().putLong(KEY_LETZTES_ENDE, neu.maxOf { it.timestamp }).apply()
        } catch (e: Exception) {
            // Diagnose darf nie stören
        }
    }

    private fun grund(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "Absturz"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "Absturz (nativ)"
        ApplicationExitInfo.REASON_ANR -> "Hängt (ANR)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "Wenig Speicher"
        ApplicationExitInfo.REASON_EXIT_SELF -> "Selbst beendet"
        ApplicationExitInfo.REASON_SIGNALED -> "Vom System beendet (Signal)"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "Vom Nutzer beendet"
        ApplicationExitInfo.REASON_USER_STOPPED -> "Vom Nutzer gestoppt"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "Abhängigkeit beendet"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Zu viel Ressourcenverbrauch"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "Berechtigung geändert"
        ApplicationExitInfo.REASON_OTHER -> "Sonstiges"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Start fehlgeschlagen"
        // Konstanten erst ab API 34, daher als Zahl (REASON_PACKAGE_UPDATED = 16, REASON_FREEZER = 14)
        16 -> if (Build.VERSION.SDK_INT >= 34) "App aktualisiert" else "Grund 16"
        14 -> if (Build.VERSION.SDK_INT >= 34) "Eingefroren" else "Grund 14"
        else -> "Grund $reason"
    }
}
