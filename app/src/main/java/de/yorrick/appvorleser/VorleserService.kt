package de.yorrick.appvorleser

import android.app.Notification
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
    /** Gesammelte Ansagen der laufenden Sammelphase. Nur Worker-Thread. */
    private val batch = mutableListOf<Sammelansage.Eintrag>()
    /** Zu [batch] passend: App-Name und Details für den Verlauf. Nur Worker-Thread. */
    private val batchInfo = mutableListOf<Pair<String, String>>()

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
        _verbunden.value = true
        protokoll("Vorleser", "Dienst verbunden", "")
        speaker()
    }

    override fun onListenerDisconnected() {
        if (_verbunden.compareAndSet(true, false)) protokoll("Vorleser", "Dienst getrennt", "")
        speaker?.shutdown()
        speaker = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (_verbunden.compareAndSet(true, false)) protokoll("Vorleser", "Dienst getrennt", "")
        mainHandler.removeCallbacksAndMessages(null)
        worker?.shutdownNow()
        worker = null
        speaker?.shutdown()
        speaker = null
        super.onDestroy()
    }

    /**
     * Liefert den Speaker und erzeugt ihn neu, wenn in der App eine andere Sprach-Engine gewählt wurde,
     * er fehlgeschlagen ist oder nach [SPEAKER_BEREIT_MS] noch nicht bereit ist. Nur beim Aufruf, nie per Timer.
     */
    private fun speaker(): Speaker {
        val current = speaker
        val grund = when {
            current == null -> null
            current.enginePackage != prefs.engine -> "Engine gewechselt"
            current.failed -> "Engine fehlgeschlagen"
            !current.isReady() && SystemClock.elapsedRealtime() - current.erstellt > SPEAKER_BEREIT_MS ->
                "Engine nach ${SPEAKER_BEREIT_MS / 1000} Sekunden nicht bereit"
            else -> return current
        }
        val wartende = current?.uebernehmeWartende().orEmpty()
        current?.shutdown()
        val neu = Speaker(
            this,
            onSpeakError = { protokoll("Vorleser", "Sprachausgabe-Fehler", it) },
            onReady = { sp ->
                if (sp.wartendeGesprochen > 0) {
                    protokoll("Vorleser", "${sp.wartendeGesprochen} wartende Ansagen gesprochen", "")
                }
            },
            onAbgebrochen = { protokoll("Vorleser", "Ansage durch Umdrehen abgebrochen", "") },
        )
        speaker = neu
        wartende.forEach { neu.speak(it) }
        if (grund != null) {
            val uebernommen = if (wartende.isEmpty()) "" else " · ${wartende.size} wartende Ansagen übernommen"
            protokoll("Vorleser", "Sprachausgabe neu gestartet", grund + uebernommen)
        }
        return neu
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        if (sbn.packageName !in prefs.packages) return

        val n = sbn.notification ?: return
        val appName = appLabel(sbn.packageName)
        val info = details(sbn, n)
        if (!prefs.enabled) return protokoll(appName, "Vorleser aus", info)
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return protokoll(appName, "Gruppen-Zusammenfassung", info)
        if (sbn.isOngoing) return protokoll(appName, "Laufende Benachrichtigung", info)
        val category = n.category
        if (category != null && category in SKIPPED_CATEGORIES) {
            return protokoll(appName, "Übersprungen (Kategorie $category)", info)
        }

        val blockiert = blockierGrund()
        if (blockiert != null) return protokoll(appName, "Nicht gesprochen ($blockiert)", info)

        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        if (title.isNullOrBlank() && text.isNullOrBlank()) return protokoll(appName, "Ohne Text", info)

        val now = System.currentTimeMillis()
        prune(recentContent, now, CONTENT_WINDOW_MS)
        prune(recentKeys, now, KEY_WINDOW_MS)

        // Stilles Update einer Nachricht, die schon angesagt wurde
        val alertOnce = n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0
        if (alertOnce && recentKeys.containsKey(sbn.key)) return protokoll(appName, "Stilles Update", info)

        val signature = "${sbn.packageName}|$title|$text"
        if (recentContent.containsKey(signature)) return protokoll(appName, "Doppelt", info)

        recentContent[signature] = now
        recentKeys[sbn.key] = now

        val executor = worker ?: return protokoll(appName, "Dienst wird beendet", info)
        val auftrag = Auftrag(
            appName = appName,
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
            if (batchEnabled) {
                batch.add(eintrag)
                batchInfo.add(appName to info)
            } else {
                speakOnMain(eintrag.ansage, listOf(appName to info), sammelansage = false)
            }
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
        val infos = batchInfo.toList()
        batch.clear()
        batchInfo.clear()
        speakOnMain(sentence, infos, sammelansage = true)
    }

    /**
     * Gesprochen wird erst einige Sekunden nach dem Eingang (Sammelphase, KI).
     * Deshalb wird direkt vor dem Sprechen noch einmal geprüft, ob es noch passt.
     */
    private fun speakOnMain(sentence: String, infos: List<Pair<String, String>>, sammelansage: Boolean) {
        mainHandler.post {
            val grund = when {
                !verbunden || worker == null -> "Dienst nicht verbunden"
                !prefs.enabled -> "Vorleser aus"
                else -> blockierGrund()
            }
            if (grund != null) {
                infos.forEach { (app, info) -> protokoll(app, "Nicht gesprochen ($grund)", info) }
                return@post
            }
            var sp = speaker()
            var bereit = sp.isReady()
            var ausgabe = sp.speak(sentence)
            if (ausgabe == Speaker.Ausgabe.FEHLER && sp.failed) {
                // Genau ein zweiter Versuch mit neuem Speaker, keine Schleife
                sp = speaker()
                bereit = sp.isReady()
                ausgabe = sp.speak(sentence)
            }
            val am = getSystemService(AudioManager::class.java)
            val lautstaerke = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val ergebnis = when (ausgabe) {
                Speaker.Ausgabe.GESPROCHEN -> when {
                    lautstaerke == 0 -> "Vorgelesen, aber Medienlautstärke ist 0"
                    sammelansage -> "Vorgelesen (Sammelansage)"
                    else -> "Vorgelesen"
                }
                Speaker.Ausgabe.WARTET -> "Wartet auf Sprachausgabe (nicht bereit)"
                Speaker.Ausgabe.FEHLER -> "Sprachausgabe-Fehler"
            }
            val technik = "Medienlautstärke $lautstaerke/${am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)} · " +
                "Engine bereit ${if (bereit) "ja" else "nein"}"
            infos.forEach { (app, info) -> protokoll(app, ergebnis, "„$sentence“ · $technik · $info") }
        }
    }

    /** Ruhezeit, Ton und Anruf: Grund, warum gerade nicht gesprochen werden darf, sonst null. */
    private fun blockierGrund(): String? {
        if (isQuietTime()) return "Ruhezeit"
        if (prefs.onlyWhenSoundOn) {
            val am = getSystemService(AudioManager::class.java)
            if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return "Ton aus (Lautlos/Vibration)"
        }
        if (isInCall()) return "Telefonat"
        return null
    }

    private fun protokoll(app: String, ergebnis: String, details: String) {
        Verlauf.hinzufuegen(this, Verlauf.Eintrag(System.currentTimeMillis(), app, ergebnis, details))
    }

    /** Merkmale der Benachrichtigung für den Verlauf, ohne Titel und Text. */
    private fun details(sbn: StatusBarNotification, n: Notification): String {
        fun jaNein(b: Boolean) = if (b) "ja" else "nein"
        val filter = try {
            val ranking = NotificationListenerService.Ranking()
            if (currentRanking.getRanking(sbn.key, ranking)) jaNein(ranking.matchesInterruptionFilter()) else "unbekannt"
        } catch (e: Exception) {
            "unbekannt"
        }
        return "Kategorie ${n.category ?: "keine"} · laufend ${jaNein(sbn.isOngoing)} · " +
            "einmalig ${jaNein(n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)} · " +
            "Gruppen-Zusammenfassung ${jaNein(n.flags and Notification.FLAG_GROUP_SUMMARY != 0)} · " +
            "passiert Nicht-stören-Filter: $filter"
    }

    private fun isQuietTime(): Boolean {
        if (!prefs.quietEnabled) return false
        val now = LocalTime.now()
        return Ruhezeit.aktiv(now.hour * 60 + now.minute, prefs.quietStart, prefs.quietEnd)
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
        /** Ob der Dienst gerade mit dem System verbunden ist. */
        private val _verbunden = MutableStateFlow(false)
        val verbundenFlow: StateFlow<Boolean> = _verbunden
        val verbunden: Boolean get() = _verbunden.value

        /** Nach so vielen Millisekunden ohne Bereitschaft wird der Speaker beim nächsten Sprechen neu erzeugt. */
        private const val SPEAKER_BEREIT_MS = 10_000L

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
