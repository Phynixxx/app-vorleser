package de.yorrick.appvorleser

import android.app.Notification
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.time.LocalTime
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Bekommt jede neue Benachrichtigung vom System und liest die ausgewählten Apps vor. */
class VorleserService : NotificationListenerService() {

    private lateinit var prefs: Prefs
    private var speaker: Speaker? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Ein einzelner Hintergrund-Thread für Deutung und Sammelansage.
     * Weil er die Aufträge der Reihe nach abarbeitet, läuft die Sammelansage immer erst,
     * wenn alle vorher eingegangenen Benachrichtigungen gedeutet sind.
     */
    private var worker: ExecutorService? = null

    /** Schon vorgelesene Inhalte (gegen doppelte Ansagen bei Updates derselben Nachricht). Nur Haupt-Thread. */
    private val recentContent = LinkedHashMap<String, Long>()
    /** Zuletzt vorgelesene Benachrichtigungs-Keys. Nur Haupt-Thread. */
    private val recentKeys = LinkedHashMap<String, Long>()
    /** Ob für die laufende Sammelphase schon eine Ansage geplant ist. Nur Haupt-Thread. */
    private var batchScheduled = false
    /** Ob der Dienst gerade mit dem System verbunden ist. Nur Haupt-Thread. */
    private var connected = false

    /** Gesammelte Ansagen der laufenden Sammelphase. Nur Worker-Thread. */
    private val batch = mutableListOf<Sammelansage.Eintrag>()

    /**
     * KI-Ergebnisse für gleiche Benachrichtigungen, damit wiederkehrende Meldungen kein Kontingent kosten.
     * Nur Worker-Thread.
     */
    private val kiCache = object : LinkedHashMap<String, Pair<Long, KiDeutung.Ergebnis>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, KiDeutung.Ergebnis>>?) =
            size > KI_CACHE_SIZE
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        worker = Executors.newSingleThreadExecutor()
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
        speaker()
    }

    override fun onListenerDisconnected() {
        connected = false
        speaker?.shutdown()
        speaker = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        connected = false
        mainHandler.removeCallbacksAndMessages(null)
        worker?.shutdownNow()
        worker = null
        speaker?.shutdown()
        speaker = null
        super.onDestroy()
    }

    /** Liefert den Speaker und erzeugt ihn neu, wenn in der App eine andere Sprach-Engine gewählt wurde. */
    private fun speaker(): Speaker {
        val current = speaker
        if (current != null && current.enginePackage == prefs.engine) return current
        current?.shutdown()
        return Speaker(this).also { speaker = it }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!prefs.enabled) return
        if (sbn.packageName == packageName) return
        if (sbn.packageName !in prefs.packages) return

        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (sbn.isOngoing) return
        val category = n.category
        if (category != null && category in SKIPPED_CATEGORIES) return

        if (!mayTalkNow()) return

        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        if (title.isNullOrBlank() && text.isNullOrBlank()) return

        val now = System.currentTimeMillis()
        prune(recentContent, now, CONTENT_WINDOW_MS)
        prune(recentKeys, now, KEY_WINDOW_MS)

        // Stilles Update einer Nachricht, die schon angesagt wurde
        val alertOnce = n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0
        if (alertOnce && recentKeys.containsKey(sbn.key)) return

        val signature = "${sbn.packageName}|$title|$text"
        if (recentContent.containsKey(signature)) return

        recentContent[signature] = now
        recentKeys[sbn.key] = now

        val executor = worker ?: return
        val auftrag = Auftrag(
            appName = appLabel(sbn.packageName),
            packageName = sbn.packageName,
            title = title,
            text = text,
            isMessage = category == Notification.CATEGORY_MESSAGE || extras.containsKey(Notification.EXTRA_MESSAGES),
            isReminder = category == Notification.CATEGORY_REMINDER,
            readContent = prefs.readContent,
            aiKey = prefs.geminiKey.takeIf { prefs.aiEnabled && it.isNotBlank() && sbn.packageName in prefs.aiPackages },
        )
        val batchEnabled = prefs.batchEnabled

        executor.execute {
            // Eine ungefangene Exception würde hier den ganzen Prozess beenden, daher immer mit Ersatzansage
            val eintrag = try {
                deute(auftrag)
            } catch (e: Exception) {
                einfacheAnsage(auftrag)
            }
            if (batchEnabled) batch.add(eintrag) else speakOnMain(eintrag.ansage)
        }
        if (batchEnabled && !batchScheduled) {
            batchScheduled = true
            mainHandler.postDelayed({
                batchScheduled = false
                worker?.execute { flushBatch() }
            }, BATCH_WINDOW_MS)
        }
    }

    /** Alles, was für die Deutung einer Benachrichtigung gebraucht wird, festgehalten im Moment des Eingangs. */
    private data class Auftrag(
        val appName: String,
        val packageName: String,
        val title: String?,
        val text: String?,
        val isMessage: Boolean,
        val isReminder: Boolean,
        val readContent: Boolean,
        /** Gemini-Schlüssel, nur gesetzt, wenn die KI für diese App erlaubt ist */
        val aiKey: String?,
    )

    /** Läuft auf dem Worker-Thread: erst feste Regeln, dann KI (falls erlaubt), sonst die einfache Ansage. */
    private fun deute(a: Auftrag): Sammelansage.Eintrag {
        Regeln.finde(a.appName, a.packageName, a.title, a.text, a.isMessage, a.isReminder)?.let { treffer ->
            return Sammelansage.Eintrag(a.appName, treffer.art, treffer.ansage)
        }

        if (a.aiKey != null) {
            val cacheKey = "${a.packageName}|${a.title}|${a.text}|${a.readContent}"
            val now = System.currentTimeMillis()
            val cached = kiCache[cacheKey]?.takeIf { now - it.first < KI_CACHE_MS }?.second
            val result = cached ?: try {
                KiDeutung.deute(a.aiKey, a.appName, a.packageName, a.title, a.text, a.readContent)
                    .also { kiCache[cacheKey] = now to it }
            } catch (e: Exception) {
                null
            }
            if (result != null) {
                val ansage = Ansage.fromKi(a.packageName, result.art, result.ansage, a.readContent)
                return Sammelansage.Eintrag(a.appName, Ansage.artFuer(a.packageName, result.art, a.readContent), ansage)
            }
        }
        return einfacheAnsage(a)
    }

    /** Ansage ohne Regeln und ohne KI */
    private fun einfacheAnsage(a: Auftrag): Sammelansage.Eintrag {
        val ansage = Ansage.build(
            a.appName, a.title, a.text, a.readContent,
            hideTitle = Ansage.hideTitleFor(a.packageName, a.readContent),
        )
        val art = Ansage.artFuer(a.packageName, Ansage.artOhneKi(a.title, a.text, a.isMessage), a.readContent)
        return Sammelansage.Eintrag(a.appName, art, ansage)
    }

    /** Läuft auf dem Worker-Thread, nachdem alle Deutungen der Sammelphase fertig sind. */
    private fun flushBatch() {
        if (batch.isEmpty()) return
        val sentence = Sammelansage.build(batch.toList(), mitInhalt = prefs.readContent)
        batch.clear()
        speakOnMain(sentence)
    }

    /**
     * Gesprochen wird erst einige Sekunden nach dem Eingang (Sammelphase, KI).
     * Deshalb wird direkt vor dem Sprechen noch einmal geprüft, ob es noch passt.
     */
    private fun speakOnMain(sentence: String) {
        mainHandler.post {
            if (!connected || worker == null) return@post
            if (!prefs.enabled || !mayTalkNow()) return@post
            speaker().speak(sentence)
        }
    }

    /** Ruhezeit, Ton und Anruf: darf gerade überhaupt gesprochen werden? */
    private fun mayTalkNow(): Boolean {
        if (isQuietTime()) return false
        if (prefs.onlyWhenSoundOn && !isSoundOn()) return false
        if (isInCall()) return false
        return true
    }

    private fun isQuietTime(): Boolean {
        if (!prefs.quietEnabled) return false
        val now = LocalTime.now()
        return Ruhezeit.aktiv(now.hour * 60 + now.minute, prefs.quietStart, prefs.quietEnd)
    }

    private fun isSoundOn(): Boolean {
        val am = getSystemService(AudioManager::class.java)
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return false
        return when (currentInterruptionFilter) {
            INTERRUPTION_FILTER_PRIORITY, INTERRUPTION_FILTER_NONE, INTERRUPTION_FILTER_ALARMS -> false
            else -> true
        }
    }

    private fun isInCall(): Boolean {
        val mode = getSystemService(AudioManager::class.java).mode
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    }

    private fun appLabel(pkg: String): String = try {
        val info = packageManager.getApplicationInfo(pkg, 0)
        packageManager.getApplicationLabel(info).toString()
    } catch (e: Exception) {
        pkg.substringAfterLast('.')
    }

    private fun prune(map: LinkedHashMap<String, Long>, now: Long, windowMs: Long) {
        val it = map.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value > windowMs) it.remove()
        }
    }

    companion object {
        private const val CONTENT_WINDOW_MS = 60_000L
        private const val KEY_WINDOW_MS = 5 * 60_000L

        /** So lange wird nach der ersten Benachrichtigung auf weitere gewartet, bevor angesagt wird. */
        private const val BATCH_WINDOW_MS = 3_000L

        private const val KI_CACHE_MS = 24 * 60 * 60_000L
        private const val KI_CACHE_SIZE = 100

        private val SKIPPED_CATEGORIES = setOf(
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_CALL,
        )
    }
}
