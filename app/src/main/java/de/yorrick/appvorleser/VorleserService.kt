package de.yorrick.appvorleser

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaRecorder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.lang.ref.WeakReference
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
    /** Ob gerade eine Zusammenfassung oder ein Morgenbericht in Arbeit ist (nie zwei). Nur Haupt-Thread. */
    private var lieferungLaeuft = false
    /** Ob während der laufenden Lieferung entsperrt wurde. Nur Haupt-Thread. */
    private var entsperrtWaehrenddessen = false
    /** Ob der Morgenbericht schon einmal vom Alarm auf das Entsperren verschoben wurde. Nur Haupt-Thread. */
    private var verschoben = false
    /** Wird nach der Lieferung aufgerufen (gibt den Alarm-Empfang frei). Nur Haupt-Thread. */
    private val beimAbschluss = mutableListOf<() -> Unit>()
    /** Zuletzt gesprochener Morgenbericht, damit sein Text nie in den Verlauf kommt. Nur Haupt-Thread. */
    private var berichtText: String? = null
    /** Eigener Thread für den KI-Aufruf des Berichts, damit normale Benachrichtigungen nicht warten. */
    private var berichtExecutor: ExecutorService? = null

    private enum class Ausloeser { ALARM, ENTSPERREN }

    /** Der eine Wiederholversuch bei eingeschaltetem Bildschirm, zählt wie ein Entsperren. Nur Haupt-Thread. */
    private val wiederholen: Runnable = Runnable {
        try {
            // Nicht mehr, wenn inzwischen geliefert oder gelöscht wurde oder der Dienst weg ist
            if (verschoben && verbunden && Morgenberichtspeicher.laden(this).isNotEmpty()) {
                ruhezeitZusammenfassung(Ausloeser.ENTSPERREN)
            }
        } catch (e: Exception) {
            protokoll("Vorleser", "Neuer Versuch für den Morgenbericht fehlgeschlagen", e.javaClass.simpleName)
        }
    }
    /** Empfänger für „Handy entsperrt“, solange der Dienst verbunden ist. Nur Haupt-Thread. */
    private var entsperrReceiver: BroadcastReceiver? = null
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
        Absturz.installieren(this)
        prefs = Prefs(this)
        worker = Executors.newSingleThreadExecutor()
        berichtExecutor = Executors.newSingleThreadExecutor()
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        _verbunden.value = true
        protokoll("Vorleser", "Dienst verbunden", "")
        Absturz.beendigungenProtokollieren(this)
        speaker()
        instanz = WeakReference(this)
        entsperrenAnmelden()
        // Alarme überleben keinen Neustart: bei gemerkten Einträgen neu stellen (liegt das Ende zurück, feuert er sofort)
        try {
            val (frisch, frischNacht) = verfalleneEntfernen(Ruhezeitspeicher.laden(this), Morgenberichtspeicher.laden(this))
            val gemerkt = frisch.map { it.zeit } + frischNacht.map { it.zeit }
            gemerkt.minOrNull()?.let { alarmStellen(it) }
        } catch (e: Exception) {
            protokoll("Vorleser", "Alarm für Zusammenfassung fehlgeschlagen", e.javaClass.simpleName)
        }
    }

    override fun onListenerDisconnected() {
        if (_verbunden.compareAndSet(true, false)) protokoll("Vorleser", "Dienst getrennt", "")
        aufraeumenRuhezeit()
        speaker?.shutdown()
        speaker = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (_verbunden.compareAndSet(true, false)) protokoll("Vorleser", "Dienst getrennt", "")
        aufraeumenRuhezeit()
        // entfernt auch den geplanten Wiederholversuch
        mainHandler.removeCallbacksAndMessages(null)
        worker?.shutdownNow()
        worker = null
        berichtExecutor?.shutdownNow()
        berichtExecutor = null
        abschliessen()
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
            onAbgebrochen = { naehe ->
                protokoll("Vorleser", "Ansage durch Umdrehen abgebrochen (Näherungssensor: ${if (naehe) "ja" else "nein"})", "")
            },
            onNichtGesprochen = { texte -> mainHandler.post { wiederholeNichtGesprochene(texte) } },
            darfSprechen = { if (!prefs.enabled) "Vorleser aus" else blockierGrund() },
            onVerworfen = { protokoll("Vorleser", it, "") },
        )
        speaker = neu
        wartende.forEach { (text, zeit, mitGong) -> neu.speak(text, zeit, mitGong) }
        if (grund != null) {
            val uebernommen = if (wartende.isEmpty()) "" else " · ${wartende.size} wartende Ansagen übernommen"
            protokoll("Vorleser", "Sprachausgabe neu gestartet", grund + uebernommen)
        }
        return neu
    }

    /** Sätze hinter dem Gong, deren Sprachausgabe scheiterte: einmal mit neuem Speaker und ohne Gong, kein weiterer Versuch. */
    private fun wiederholeNichtGesprochene(texte: List<String>) {
        if (!verbunden || worker == null) return
        texte.forEach { text ->
            val ergebnis = when (speaker().speak(text, mitGong = false)) {
                Speaker.Ausgabe.GESPROCHEN -> "Wiederholt"
                Speaker.Ausgabe.WARTET -> "Wartet"
                Speaker.Ausgabe.FEHLER -> "Wiederholung fehlgeschlagen"
            }
            val details = if (text == berichtText) "Morgenbericht" else "„$text“"
            protokoll("Vorleser", "$ergebnis (nach Sprachausgabe-Fehler)", details)
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        if (sbn.packageName !in prefs.packages) return
        // Eingang festgehalten: stürzt es unterwegs ab, steht der Absturz-Eintrag im Verlauf
        val eingang = System.currentTimeMillis()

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

        // In der Ruhezeit wird nie gesprochen. Mit Schalter wird trotzdem gedeutet und für die Zusammenfassung gemerkt,
        // dann gelten Ton aus und Telefonat noch nicht (erst beim Sprechen der Zusammenfassung).
        val sammelnInRuhezeit = prefs.ruhezeitZusammenfassung && isQuietTime()
        if (!sammelnInRuhezeit) {
            val blockiert = blockierGrund()
            if (blockiert != null) return protokoll(appName, "Nicht gesprochen ($blockiert)", info)
        }

        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        if (title.isNullOrBlank() && text.isNullOrBlank()) return protokoll(appName, "Ohne Text", info)

        val now = eingang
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
            thema = prefs.claudeThema,
            aiKey = prefs.geminiKey.takeIf { prefs.aiEnabled && it.isNotBlank() && sbn.packageName in prefs.aiPackages },
        )
        val batchEnabled = prefs.batchEnabled
        val key = sbn.key

        executor.execute {
            try {
                // Auch ein Error (z. B. ExceptionInInitializerError) darf nicht den Prozess beenden, daher immer mit Ersatzansage
                val eintrag = try {
                    deute(auftrag)
                } catch (e: Throwable) {
                    protokoll(appName, "Deutung fehlgeschlagen, einfache Ansage", e.javaClass.simpleName)
                    einfacheAnsage(auftrag, "ohne KI (Fehler: ${KiDeutung.fehlerKurz(e)})")
                }
                val ausloeser = if (eintrag.art == KiDeutung.Art.FREIGABE) "Freigabe-Wort" else "Fragezeichen"
                val vermerkt = if (eintrag.gesichert) "KI: Leermeldung, gesichert ($ausloeser) · $info" else info
                // Leermeldungen: nie sprechen, nicht sammeln, nicht für Ruhezeit oder Morgenbericht merken
                if (eintrag.art == KiDeutung.Art.LEERLAUF) {
                    val erkannt = "${quellenVermerk(eintrag.quelle)}erkannt als ${eintrag.art.label}"
                    protokoll(appName, "Nicht gesprochen (nichts zu tun)", "$erkannt · $info")
                    // Nichts angesagt: ein späteres stilles Update desselben Keys darf nicht als „Stilles Update“ wegfallen
                    mainHandler.post { if (recentKeys[key] == now) recentKeys.remove(key) }
                } else if (sammelnInRuhezeit) {
                    morgenberichtMerken(auftrag, eintrag.art, now)
                    val mitQuelle = quellenVermerk(eintrag.quelle) + vermerkt
                    ruhezeitMerken(eintrag, auftrag.packageName == Prefs.CLAUDE_PACKAGE, appName, mitQuelle, now)
                } else if (batchEnabled) {
                    batch.add(eintrag)
                    batchInfo.add(appName to vermerkt)
                } else {
                    speakOnMain(
                        eintrag.ansage, listOf(appName to vermerkt), sammelansage = false,
                        arten = listOf(eintrag.art), quellen = listOf(eintrag.quelle),
                    )
                }
            } catch (t: Throwable) {
                protokoll(appName, "Deutung fehlgeschlagen", t.javaClass.simpleName + ": " + (t.message ?: "").take(100))
            }
        }
        if (batchEnabled && !sammelnInRuhezeit && !batchScheduled) {
            batchScheduled = true
            mainHandler.postDelayed({
                batchScheduled = false
                worker?.execute {
                    try {
                        flushBatch()
                    } catch (t: Throwable) {
                        protokoll("Vorleser", "Deutung fehlgeschlagen", t.javaClass.simpleName + ": " + (t.message ?: "").take(100))
                    }
                }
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
        /** „Thema nennen“: bei Claude ohne Inhalt in der Einzelansage */
        val thema: Boolean,
        /** Gemini-Schlüssel, nur gesetzt, wenn die KI für diese App erlaubt ist */
        val aiKey: String?,
    )

    /** Läuft auf dem Worker-Thread: erst feste Regeln, dann KI (falls erlaubt), sonst die einfache Ansage. */
    private fun deute(a: Auftrag): Sammelansage.Eintrag {
        Regeln.finde(a.appName, a.packageName, a.title, a.text, a.isMessage, a.isReminder)?.let { treffer ->
            return Sammelansage.Eintrag(a.appName, treffer.art, treffer.ansage, quelle = "Regel")
        }

        if (a.aiKey != null) {
            val cacheKey = "${a.packageName}|${a.title}|${a.text}|${a.readContent}"
            val now = System.currentTimeMillis()
            val cached = kiCache[cacheKey]?.takeIf { now - it.first < KI_CACHE_MS }?.second
            var fehler = ""
            val result = cached ?: try {
                KiDeutung.deute(a.aiKey, a.appName, a.packageName, a.title, a.text, a.readContent)
                    .also { kiCache[cacheKey] = now to it }
            } catch (e: Exception) {
                fehler = KiDeutung.fehlerKurz(e)
                null
            }
            if (result != null) {
                val gedeutet = Ansage.artFuer(a.packageName, result.art, a.readContent)
                val art = Ansage.rueckfrageSichern(gedeutet, a.title, a.text)
                // Greift die Sicherung, passt Geminis Leerlauf-Satz nicht: dann der feste Satz
                val ansage = if (art != gedeutet) {
                    Ansage.fromKi(a.packageName, art, "", false)
                } else {
                    Ansage.fromKi(a.packageName, art, result.ansage, a.readContent)
                }
                val thema = Ansage.thema(a.packageName, a.readContent, a.thema, true, result.thema, a.title, a.appName)
                return Sammelansage.Eintrag(
                    a.appName, art, Ansage.mitThema(ansage, thema), gesichert = art != gedeutet,
                    quelle = if (cached != null) "KI (Zwischenspeicher)" else "KI",
                )
            }
            return einfacheAnsage(a, "ohne KI (Fehler: $fehler)")
        }
        return einfacheAnsage(a, "ohne KI (KI aus, kein Schlüssel oder kein KI-Haken)")
    }

    /** Ansage ohne Regeln und ohne KI */
    private fun einfacheAnsage(a: Auftrag, quelle: String): Sammelansage.Eintrag {
        val art = Ansage.artFuer(a.packageName, Ansage.artOhneKi(a.title, a.text, a.isMessage, a.packageName), a.readContent)
        val ansage = if (Ansage.hideTitleFor(a.packageName, a.readContent)) {
            val thema = Ansage.thema(a.packageName, a.readContent, a.thema, false, null, a.title, a.appName)
            Ansage.mitThema(Ansage.fromKi(a.packageName, art, "", false), thema)
        } else {
            Ansage.build(a.appName, a.title, a.text, a.readContent, art = art)
        }
        val ort = Ansage.fragezeichenOrt(a.title, a.text, a.packageName).takeIf { art == KiDeutung.Art.RUECKFRAGE }
        val vermerk = if (ort != null) "$quelle · Fragezeichen im $ort" else quelle
        return Sammelansage.Eintrag(a.appName, art, ansage, quelle = vermerk)
    }

    private fun quellenVermerk(quelle: String): String = if (quelle.isEmpty()) "" else "Quelle: $quelle · "

    /** Läuft auf dem Worker-Thread, nachdem alle Deutungen der Sammelphase fertig sind. */
    private fun flushBatch() {
        if (batch.isEmpty()) return
        val sentence = Sammelansage.build(batch.toList(), mitInhalt = prefs.readContent)
        val infos = batchInfo.toList()
        val arten = batch.map { it.art }
        val quellen = batch.map { it.quelle }
        batch.clear()
        batchInfo.clear()
        if (sentence.isEmpty()) {
            infos.forEachIndexed { i, (app, info) ->
                protokoll(app, "Nicht gesprochen (leere Ansage)", quellenVermerk(quellen.getOrNull(i).orEmpty()) + info)
            }
            return
        }
        speakOnMain(sentence, infos, sammelansage = true, arten = arten, quellen = quellen)
    }

    /**
     * Gesprochen wird erst einige Sekunden nach dem Eingang (Sammelphase, KI).
     * Deshalb wird direkt vor dem Sprechen noch einmal geprüft, ob es noch passt.
     */
    private fun speakOnMain(
        sentence: String,
        infos: List<Pair<String, String>>,
        sammelansage: Boolean,
        arten: List<KiDeutung.Art>,
        quellen: List<String>,
    ) {
        mainHandler.post {
            val grund = when {
                !verbunden || worker == null -> "Dienst nicht verbunden"
                !prefs.enabled -> "Vorleser aus"
                else -> blockierGrund()
            }
            if (grund != null) {
                infos.forEachIndexed { i, (app, info) ->
                    protokoll(app, "Nicht gesprochen ($grund)", quellenVermerk(quellen.getOrNull(i).orEmpty()) + info)
                }
                return@post
            }
            val mitGong = Sammelansage.mitGong(prefs.gongNurWichtig, arten)
            var sp = speaker()
            var bereit = sp.isReady()
            var ausgabe = sp.speak(sentence, mitGong = mitGong)
            if (ausgabe == Speaker.Ausgabe.FEHLER && sp.failed) {
                // Genau ein zweiter Versuch mit neuem Speaker, keine Schleife
                sp = speaker()
                bereit = sp.isReady()
                ausgabe = sp.speak(sentence, mitGong = mitGong)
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
            infos.forEachIndexed { i, (app, info) ->
                val art = arten.getOrNull(i)?.takeIf { ausgabe == Speaker.Ausgabe.GESPROCHEN }
                val erkannt = if (art != null) "erkannt als ${art.label} · " else ""
                protokoll(app, ergebnis, "„$sentence“ · ${quellenVermerk(quellen.getOrNull(i).orEmpty())}$erkannt$technik · $info")
            }
        }
    }

    /** Läuft auf dem Worker-Thread: Claude-Meldungen der Ruhezeit mit Text für den Morgenbericht merken. */
    private fun morgenberichtMerken(a: Auftrag, art: KiDeutung.Art, eingang: Long) {
        try {
            // Nur merken, wenn die KI den Bericht auch schreiben darf, sonst wird der Text gar nicht erst gespeichert
            if (a.packageName != Prefs.CLAUDE_PACKAGE || !prefs.morgenbericht || kiHindernis() != null) return
            Morgenberichtspeicher.hinzufuegen(this, Morgenberichtspeicher.eintrag(eingang, a.title, a.text, art))
            alarmStellen(eingang)
        } catch (e: Exception) {
            protokoll(a.appName, "Merken für den Morgenbericht fehlgeschlagen", e.javaClass.simpleName)
        }
    }

    /** Läuft auf dem Worker-Thread: merken, was nach der Ruhezeit zusammengefasst wird, nie sprechen. */
    private fun ruhezeitMerken(eintrag: Sammelansage.Eintrag, claude: Boolean, appName: String, info: String, eingang: Long) {
        try {
            val art = eintrag.art
            if (Sammelansage.zaehltInRuhezeit(art, claude)) {
                Ruhezeitspeicher.hinzufuegen(this, Ruhezeitspeicher.Eintrag(eingang, appName, art, claude))
                alarmStellen(eingang)
                protokoll(appName, "Nicht gesprochen (Ruhezeit) · für Zusammenfassung gemerkt (${art.label})", info)
            } else {
                protokoll(appName, "Nicht gesprochen (Ruhezeit) · erkannt als ${art.label}", info)
            }
        } catch (e: Exception) {
            protokoll(appName, "Nicht gesprochen (Ruhezeit)", info)
        }
    }

    /** Inexakter Alarm auf das nächste Ruhezeit-Ende, ohne Berechtigung. Gleicher Auftrag ersetzt den alten. */
    private fun alarmStellen(jetzt: Long) {
        try {
            val pi = PendingIntent.getBroadcast(
                this, 0, Intent(this, RuhezeitReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            getSystemService(AlarmManager::class.java)
                .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, Ruhezeit.naechstesEnde(jetzt, prefs.quietEnd), pi)
        } catch (e: Exception) {
            protokoll("Vorleser", "Alarm für Zusammenfassung fehlgeschlagen", e.javaClass.simpleName)
        }
    }

    private fun entsperrenAnmelden() {
        try {
            entsperrReceiver?.let { unregisterReceiver(it) }
        } catch (e: Exception) {
            // war schon abgemeldet
        }
        entsperrReceiver = null
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) =
                    ruhezeitZusammenfassung(Ausloeser.ENTSPERREN)
            }
            // EXPORTED, weil SystemUI ACTION_USER_PRESENT unter fremder UID sendet. Unbedenklich: geschützter System-Broadcast,
            // andere Apps können ihn nicht senden.
            ContextCompat.registerReceiver(
                this, receiver, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_EXPORTED,
            )
            entsperrReceiver = receiver
        } catch (e: Exception) {
            protokoll("Vorleser", "Entsperr-Empfang fehlgeschlagen", e.javaClass.simpleName)
        }
    }

    private fun aufraeumenRuhezeit() {
        if (instanz?.get() === this) instanz = null
        try {
            entsperrReceiver?.let { unregisterReceiver(it) }
        } catch (e: Exception) {
            // war schon abgemeldet
        }
        entsperrReceiver = null
    }

    /**
     * Haupt-Thread, bei Alarm und Entsperren: liefert einmal den Morgenbericht oder die kurze Zusammenfassung.
     * Geht es gerade nicht, bleiben die Speicher und es wird beim nächsten Entsperren erneut versucht.
     * [fertig] wird aufgerufen, sobald nichts mehr in Arbeit ist.
     */
    private fun ruhezeitZusammenfassung(ausloeser: Ausloeser, fertig: () -> Unit = {}) {
        beimAbschluss.add(fertig)
        try {
            if (lieferungLaeuft) {
                if (ausloeser == Ausloeser.ENTSPERREN) entsperrtWaehrenddessen = true
                return
            }
            val executor = worker
            if (!verbunden || executor == null) return
            entsperrtWaehrenddessen = false
            // Auf dem Worker laden: dann sind auch Meldungen dabei, deren Deutung gerade noch läuft
            executor.execute {
                try {
                    val alle = Ruhezeitspeicher.laden(this)
                    val nacht = Morgenberichtspeicher.laden(this)
                    mainHandler.post { liefern(ausloeser, alle, nacht) }
                } catch (t: Throwable) {
                    protokoll("Vorleser", "Zusammenfassung der Ruhezeit fehlgeschlagen", t.javaClass.simpleName)
                    mainHandler.post { lieferungBeenden() }
                }
            }
            lieferungLaeuft = true
        } catch (e: Exception) {
            protokoll("Vorleser", "Zusammenfassung der Ruhezeit fehlgeschlagen", e.javaClass.simpleName)
        } finally {
            if (!lieferungLaeuft) abschliessen()
        }
    }

    private fun lieferungBeenden() {
        lieferungLaeuft = false
        abschliessen()
    }

    private fun abschliessen() {
        val offen = beimAbschluss.toList()
        beimAbschluss.clear()
        offen.forEach {
            try {
                it()
            } catch (e: Exception) {
                protokoll("Vorleser", "Alarm-Abschluss fehlgeschlagen", e.javaClass.simpleName)
            }
        }
    }

    /** Haupt-Thread, mit den auf dem Worker geladenen Einträgen. */
    private fun liefern(
        ausloeser: Ausloeser,
        alle: List<Ruhezeitspeicher.Eintrag>,
        nacht: List<Morgenberichtspeicher.Eintrag>,
    ) {
        var berichtGestartet = false
        try {
            if (!verbunden || worker == null) return
            if (alle.isEmpty() && nacht.isEmpty()) {
                verschoben = false
                return
            }
            if (isQuietTime()) {
                // Alarm kam zu früh (oder das Ende wurde geändert): auf das aktuelle Ende neu stellen
                alarmStellen(System.currentTimeMillis())
                return
            }

            val (frisch, frischNacht) = verfalleneEntfernen(alle, nacht)
            if (frisch.isEmpty() && frischNacht.isEmpty()) {
                verschoben = false
                return
            }
            if (!prefs.ruhezeitZusammenfassung) {
                loeschen(frisch, frischNacht)
                return
            }

            if (frischNacht.isEmpty() || !prefs.morgenbericht) {
                kurzeZusammenfassung(frisch, frischNacht)
                return
            }
            val hindernis = kiHindernis()
            if (hindernis != null) {
                Morgenberichtspeicher.leeren(this)
                kurzeZusammenfassung(frisch, emptyList(), hindernis)
                return
            }
            // Erst die KI fragen, wenn auch gesprochen werden darf
            val grund = if (!prefs.enabled) "Vorleser aus" else blockierGrund()
            if (grund != null) {
                protokoll("Vorleser", "Morgenbericht nicht gesprochen ($grund)", "")
                return
            }
            if (darfVerschieben(ausloeser) && !netzDa()) {
                verschieben("Kein Netz")
                return
            }
            berichtGestartet = berichtSchreiben(ausloeser, frisch, frischNacht)
        } catch (e: Exception) {
            protokoll("Vorleser", "Zusammenfassung der Ruhezeit fehlgeschlagen", e.javaClass.simpleName)
        } finally {
            if (!berichtGestartet) lieferungBeenden()
        }
    }

    /** Löscht, was nach der 6-Stunden-Regel zu alt ist, und liefert den Rest. */
    private fun verfalleneEntfernen(
        alle: List<Ruhezeitspeicher.Eintrag>,
        nacht: List<Morgenberichtspeicher.Eintrag>,
    ): Pair<List<Ruhezeitspeicher.Eintrag>, List<Morgenberichtspeicher.Eintrag>> {
        val jetzt = System.currentTimeMillis()
        val (alt, frisch) = alle.partition { Ruhezeit.verfallen(it.zeit, jetzt, prefs.quietEnd) }
        if (alt.isNotEmpty()) {
            Ruhezeitspeicher.entfernen(this, alt)
            protokoll("Vorleser", "Zusammenfassung der Ruhezeit verworfen (zu alt)", "${alt.size} Einträge")
        }
        val (altNacht, frischNacht) = nacht.partition { Ruhezeit.verfallen(it.zeit, jetzt, prefs.quietEnd) }
        if (altNacht.isNotEmpty()) {
            Morgenberichtspeicher.entfernen(this, altNacht)
            protokoll("Vorleser", "Morgenbericht verworfen (zu alt)", "${altNacht.size} Einträge")
        }
        return frisch to frischNacht
    }

    private fun loeschen(frisch: List<Ruhezeitspeicher.Eintrag>, nacht: List<Morgenberichtspeicher.Eintrag>) {
        Ruhezeitspeicher.entfernen(this, frisch)
        Morgenberichtspeicher.entfernen(this, nacht)
        verschoben = false
        mainHandler.removeCallbacks(wiederholen)
    }

    /** Nur der Alarm wird einmal verschoben, nicht wenn inzwischen entsperrt wurde. */
    private fun darfVerschieben(ausloeser: Ausloeser): Boolean =
        ausloeser == Ausloeser.ALARM && !entsperrtWaehrenddessen && !verschoben

    /** Bei ausgeschaltetem Bildschirm bis zum Entsperren, sonst käme keins: dann ein Versuch nach kurzer Zeit. */
    private fun verschieben(grund: String) {
        verschoben = true
        if (bildschirmAn()) {
            mainHandler.removeCallbacks(wiederholen)
            mainHandler.postDelayed(wiederholen, WIEDERHOLEN_MS)
            protokoll("Vorleser", "Morgenbericht: neuer Versuch in ${WIEDERHOLEN_MS / 1000} Sekunden", grund)
        } else {
            protokoll("Vorleser", "Morgenbericht verschoben bis zum Entsperren", grund)
        }
    }

    private fun bildschirmAn(): Boolean = try {
        getSystemService(PowerManager::class.java).isInteractive
    } catch (e: Exception) {
        false
    }

    /** Ob ein geprüftes Netz da ist. Bei Fehlern true, dann zeigt es der Aufruf selbst. */
    private fun netzDa(): Boolean {
        return try {
            val cm = getSystemService(ConnectivityManager::class.java)
            val netz = cm.activeNetwork ?: return false
            cm.getNetworkCapabilities(netz)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        } catch (e: Exception) {
            true
        }
    }

    /** Warum die KI den Morgenbericht nicht schreiben darf oder kann, sonst null. */
    private fun kiHindernis(): String? = when {
        !prefs.aiEnabled -> "KI-Deutung ist aus"
        prefs.geminiKey.isBlank() -> "Kein Schlüssel"
        Prefs.CLAUDE_PACKAGE !in prefs.aiPackages -> "Claude ohne KI-Haken"
        else -> null
    }

    /** Lässt den Bericht auf seinem eigenen Thread schreiben, das Ergebnis geht zurück an den Haupt-Thread. */
    private fun berichtSchreiben(
        ausloeser: Ausloeser,
        frisch: List<Ruhezeitspeicher.Eintrag>,
        nacht: List<Morgenberichtspeicher.Eintrag>,
    ): Boolean {
        val executor = berichtExecutor ?: return false
        executor.execute {
            var bericht: String? = null
            var fehler: String? = null
            var spaeterNochmal = false
            try {
                // Direkt vor dem Aufruf noch einmal prüfen, ob die Texte an Google gehen dürfen
                if (kiHindernis() == null && prefs.morgenbericht && prefs.ruhezeitZusammenfassung) {
                    val gruss = Morgenberichtspeicher.gruss(LocalTime.now().hour)
                    bericht = Morgenberichtspeicher.kuerzen(KiDeutung.morgenbericht(prefs.geminiKey, nacht, gruss))
                }
            } catch (t: Throwable) {
                fehler = if (t is KiDeutung.HttpFehler) "HTTP ${t.code}" else t.javaClass.simpleName
                spaeterNochmal = KiDeutung.voruebergehend(t)
            }
            mainHandler.post { berichtSprechen(ausloeser, bericht, fehler, spaeterNochmal, frisch, nacht) }
        }
        return true
    }

    /** Haupt-Thread: Die Bedingungen haben sich während des KI-Aufrufs vielleicht geändert, also erneut prüfen. */
    private fun berichtSprechen(
        ausloeser: Ausloeser,
        bericht: String?,
        fehler: String?,
        spaeterNochmal: Boolean,
        frisch: List<Ruhezeitspeicher.Eintrag>,
        nacht: List<Morgenberichtspeicher.Eintrag>,
    ) {
        try {
            if (!verbunden || worker == null) return
            if (!prefs.ruhezeitZusammenfassung) return loeschen(frisch, nacht)
            if (!prefs.morgenbericht) return kurzeZusammenfassung(frisch, nacht)
            val hindernis = kiHindernis()
            if (hindernis != null) {
                Morgenberichtspeicher.leeren(this)
                return kurzeZusammenfassung(frisch, emptyList(), hindernis)
            }
            if (bericht == null) {
                if (spaeterNochmal && darfVerschieben(ausloeser)) return verschieben(fehler.orEmpty())
                return kurzeZusammenfassung(frisch, nacht, fehler)
            }

            val grund = if (!prefs.enabled) "Vorleser aus" else blockierGrund()
            if (grund != null) {
                protokoll("Vorleser", "Morgenbericht nicht gesprochen ($grund)", "")
                return
            }
            val gemerkt = frisch.map { Sammelansage.Eintrag(it.app, it.art, "", it.claude) }
            val ganz = if (bericht.last() in ".!?") bericht else "$bericht."
            val satz = listOfNotNull(ganz, Sammelansage.offen(ganz, gemerkt), Sammelansage.ausserdem(gemerkt))
                .joinToString(" ")
            val arten = nacht.map { it.art } + frisch.map { it.art }
            berichtText = satz
            sprechenUndLeeren(
                "Morgenbericht", satz, arten, frisch, nacht,
                details = Morgenberichtspeicher.verlaufDetails(nacht.size, satz),
            )
        } catch (e: Exception) {
            protokoll("Vorleser", "Morgenbericht fehlgeschlagen", e.javaClass.simpleName)
        } finally {
            lieferungBeenden()
        }
    }

    /**
     * Haupt-Thread: die Zusammenfassung in einem Satz. Mit [hindernis] ist sie der Ersatz für den Morgenbericht.
     */
    private fun kurzeZusammenfassung(
        frisch: List<Ruhezeitspeicher.Eintrag>,
        nacht: List<Morgenberichtspeicher.Eintrag>,
        hindernis: String? = null,
    ) {
        val satz = Sammelansage.ruhezeit(frisch.map { Sammelansage.Eintrag(it.app, it.art, "", it.claude) })
        if (satz == null) {
            // Nur Hinweise in der Nacht: ohne Bericht gibt es nichts anzusagen
            if (hindernis != null) protokoll("Vorleser", "Morgenbericht nicht möglich", hindernis)
            loeschen(frisch, nacht)
            return
        }
        val grund = if (!prefs.enabled) "Vorleser aus" else blockierGrund()
        if (grund != null) {
            protokoll("Vorleser", "Zusammenfassung der Ruhezeit nicht gesprochen ($grund)", "")
            return
        }
        if (hindernis != null) protokoll("Vorleser", "Morgenbericht nicht möglich, kurze Zusammenfassung", hindernis)
        sprechenUndLeeren("Zusammenfassung der Ruhezeit", satz, frisch.map { it.art }, frisch, nacht, details = "„$satz“")
    }

    /** Haupt-Thread: spricht und löscht danach die verwendeten Einträge. Bei Sprachausgabe-Fehler bleiben sie. */
    private fun sprechenUndLeeren(
        was: String,
        satz: String,
        arten: List<KiDeutung.Art>,
        frisch: List<Ruhezeitspeicher.Eintrag>,
        nacht: List<Morgenberichtspeicher.Eintrag>,
        details: String,
    ) {
        var sp = speaker()
        val mitGong = Sammelansage.mitGong(prefs.gongNurWichtig, arten)
        var ausgabe = sp.speak(satz, mitGong = mitGong)
        if (ausgabe == Speaker.Ausgabe.FEHLER && sp.failed) {
            // Genau ein zweiter Versuch mit neuem Speaker, keine Schleife
            sp = speaker()
            ausgabe = sp.speak(satz, mitGong = mitGong)
        }
        if (ausgabe == Speaker.Ausgabe.FEHLER) {
            protokoll("Vorleser", "$was: Sprachausgabe-Fehler", "")
            return
        }
        loeschen(frisch, nacht)
        val lautstaerke = getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_MUSIC)
        val ergebnis = when {
            ausgabe == Speaker.Ausgabe.WARTET -> "$was an Sprachausgabe übergeben (wartet)"
            lautstaerke == 0 -> "$was gesprochen, aber Medienlautstärke ist 0"
            else -> "$was gesprochen"
        }
        protokoll("Vorleser", ergebnis, details)
    }

    /** Ruhezeit, Ton und Anruf: Grund, warum gerade nicht gesprochen werden darf, sonst null. */
    private fun blockierGrund(): String? {
        if (isQuietTime()) return "Ruhezeit"
        if (prefs.onlyWhenSoundOn) {
            val am = getSystemService(AudioManager::class.java)
            if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return "Ton aus (Lautlos/Vibration)"
        }
        telefonatArt()?.let { return "Telefonat: $it" }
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
            "passiert Nicht-stören-Filter: $filter · Audio-Modus ${audioModus()}"
    }

    private fun isQuietTime(): Boolean {
        if (!prefs.quietEnabled) return false
        val now = LocalTime.now()
        return Ruhezeit.aktiv(now.hour * 60 + now.minute, prefs.quietStart, prefs.quietEnd)
    }

    /**
     * „Anruf“ bei echtem Anruf oder Klingeln, „Sprach-App“ bei Gesprächsmodus mit laufender Sprachkommunikation,
     * sonst null. Der Gesprächsmodus allein reicht nicht, manche Apps lassen ihn hängen. Bei Fehlern null.
     */
    private fun telefonatArt(): String? = try {
        val am = getSystemService(AudioManager::class.java)
        when (am.mode) {
            AudioManager.MODE_IN_CALL, AudioManager.MODE_RINGTONE -> "Anruf"
            // MODE_CALL_SCREENING (API 30), MODE_CALL_REDIRECT und MODE_COMMUNICATION_REDIRECT (beide API 33), als Zahl
            4, 5, 6 -> "Anruf"
            AudioManager.MODE_IN_COMMUNICATION -> {
                val wiedergabe = am.activePlaybackConfigurations.any {
                    it.audioAttributes.usage == AudioAttributes.USAGE_VOICE_COMMUNICATION
                }
                val aufnahme = am.activeRecordingConfigurations.any {
                    it.clientAudioSource == MediaRecorder.AudioSource.VOICE_COMMUNICATION
                }
                when {
                    wiedergabe -> "Sprach-App (Wiedergabe)"
                    aufnahme -> "Sprach-App (Aufnahme)"
                    else -> null
                }
            }
            else -> null
        }
    } catch (e: Exception) {
        null
    }

    private fun audioModus(): String = try {
        when (val mode = getSystemService(AudioManager::class.java).mode) {
            AudioManager.MODE_NORMAL -> "NORMAL"
            AudioManager.MODE_IN_CALL -> "IN_CALL"
            AudioManager.MODE_IN_COMMUNICATION -> "IN_COMMUNICATION"
            AudioManager.MODE_RINGTONE -> "RINGTONE"
            else -> mode.toString()
        }
    } catch (e: Exception) {
        "unbekannt"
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
        /** Laufende Dienst-Instanz für den Alarm-Receiver, schwach gehalten. */
        @Volatile
        private var instanz: WeakReference<VorleserService>? = null

        /** Vom Alarm zum Ruhezeit-Ende aufgerufen. Läuft der Dienst nicht, passiert nichts (dann greift das Entsperren). */
        fun ruhezeitEnde(fertig: () -> Unit) {
            val dienst = instanz?.get() ?: return fertig()
            dienst.mainHandler.post { dienst.ruhezeitZusammenfassung(Ausloeser.ALARM, fertig) }
        }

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

        /** Wartezeit bis zum Wiederholversuch für den Morgenbericht bei eingeschaltetem Bildschirm. */
        private const val WIEDERHOLEN_MS = 60_000L

        private val SKIPPED_CATEGORIES = setOf(
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_CALL,
        )
    }
}
