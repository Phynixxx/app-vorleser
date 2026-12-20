package de.yorrick.appvorleser

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Dünne Hülle um die Android-Sprachausgabe.
 * Merkt sich Texte, bis die Sprachausgabe bereit ist, nutzt die in der App gewählte deutsche Stimme
 * und senkt währenddessen kurz die Lautstärke anderer Audio-Wiedergabe (z. B. Musik).
 *
 * Die Stimmenliste wird einmal geladen und zwischengespeichert, weil die Abfrage beim
 * Sprach-Dienst langsam ist und sonst jede Ansage und jeden Klick ausbremst.
 */
class Speaker(
    context: Context,
    /** Wird bei Fehlern der Sprachausgabe mit einer kurzen Beschreibung aufgerufen (auch von fremden Threads). */
    private val onSpeakError: ((String) -> Unit)? = null,
    private val onReady: ((Speaker) -> Unit)? = null,
    /** Wird aufgerufen, wenn eine laufende Ansage durch Umdrehen des Handys abgebrochen wurde (auf dem Haupt-Thread). Parameter: Näherungssensor war beteiligt. */
    private val onAbgebrochen: ((Boolean) -> Unit)? = null,
    /** Sätze hinter dem Gong, bei denen tts.speak danach scheiterte. Der Aufrufer sollte sie mit einem neuen Speaker wiederholen. */
    private val onNichtGesprochen: ((List<String>) -> Unit)? = null,
    /** Direkt vor jedem Nachholen (wartende Sätze, Sätze hinter dem Gong) geprüft. Liefert den Sperrgrund, null = erlaubt. */
    private val darfSprechen: (() -> String?)? = null,
    /** Kurze Beschreibung, wenn Sätze verworfen wurden (zu alt oder beim Nachholen gesperrt). */
    private val onVerworfen: ((String) -> Unit)? = null,
) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val prefs = Prefs(appContext)
    private val audioManager = appContext.getSystemService(AudioManager::class.java)

    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attrs)
        .build()

    /** Sprach-Engine, mit der dieser Speaker erzeugt wurde (null = Android-Standard) */
    val enginePackage: String? = prefs.engine

    // Diese Felder stehen vor `tts`, weil onInit schon synchron im Konstruktor von TextToSpeech kommen kann.

    /** Zeitpunkt der Erstellung (SystemClock.elapsedRealtime) */
    val erstellt: Long = SystemClock.elapsedRealtime()

    /** Wird true, wenn die Engine nicht startet oder speak() mit einem Fehler abgelehnt wird. Dann sollte ein neuer Speaker her. */
    @Volatile
    var failed = false
        private set

    /** Für die deutsche Sprache gab es keine nutzbare Stimme, die Engine nimmt ihre Standardstimme. */
    @Volatile
    var keineSprache = false
        private set

    /** Wie viele wartende Sätze beim letzten Bereitwerden gesprochen wurden, gilt schon beim Aufruf von onReady. */
    @Volatile
    var wartendeGesprochen = 0
        private set

    @Volatile
    private var ready = false
    private class Wartend(val text: String, val zeit: Long, val mitGong: Boolean)

    private class Gewartet(val id: String, val text: String, val modus: Int)

    private val pending = ArrayDeque<Wartend>()
    /** IDs der Sätze, die gesprochen werden oder auf den Gong warten. Nicht leer = Fokus und Sensor sind offen. */
    private val aktiv: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val mainHandler = Handler(Looper.getMainLooper())

    // Gong. Alles hier unter `lock`: MediaPlayer-Callbacks kommen auf dem Looper des erzeugenden Threads,
    // TTS-Callbacks auf Binder-Threads.
    private val lock = Any()
    private var gong: MediaPlayer? = null
    private var probe: MediaPlayer? = null
    private var gongLaeuft = false
    private val nachGong = ArrayList<Gewartet>()

    /** Kommt vom MediaPlayer nach [GONG_MAX_MS] weder Ende noch Fehler, wird der Gong trotzdem beendet. */
    private val gongWaechter = Runnable {
        val p = synchronized(lock) { gong }
        if (p != null) gongFertig(p)
    }

    // Umdrehen. Nur auf dem Haupt-Thread benutzt (Sensor-Callbacks und mainHandler).
    private val sensorManager: SensorManager? = appContext.getSystemService(SensorManager::class.java)
    private var sensorAktiv = false
    private var hatNaehe = false
    private var lageFlach: Boolean? = null
    private var nah: Boolean? = null
    private var nichtFlachOk = false
    private var ferngemeldet = false
    private val fernStabil = Runnable {
        ferngemeldet = true
        pruefeUmdrehen()
    }
    private var abbruchGeplant = false
    private var wacheLeer = 0
    private val umdrehenAbbruch = Runnable { abbrechen() }
    private val nichtFlachStabil = Runnable {
        nichtFlachOk = true
        pruefeUmdrehen()
    }
    private val wache = object : Runnable {
        override fun run() {
            if (aktiv.isEmpty()) return
            val spricht = try {
                tts.isSpeaking
            } catch (e: Exception) {
                false
            }
            val laeuft = spricht || synchronized(lock) { gongLaeuft }
            if (laeuft) {
                wacheLeer = 0
            } else if (++wacheLeer >= 2) {
                zuruecksetzen()
                return
            }
            mainHandler.postDelayed(this, WACHE_MS)
        }
    }
    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            try {
                if (event.sensor.type == Sensor.TYPE_PROXIMITY) {
                    val fern = event.values[0] >= minOf(event.sensor.maximumRange, NAEHE_FERN_CM)
                    // „Fern“ zählt erst nach 300 ms, manche Sensoren melden beim Anmelden einmal „fern“ als Startwert
                    if (fern && nah != false) mainHandler.postDelayed(fernStabil, NICHT_FLACH_STABIL_MS)
                    if (!fern) mainHandler.removeCallbacks(fernStabil)
                    nah = !fern
                } else {
                    val flach = event.values[2] < FLACH_Z && kotlin.math.abs(event.values[0]) < FLACH_XY &&
                        kotlin.math.abs(event.values[1]) < FLACH_XY
                    if (flach == lageFlach) return
                    lageFlach = flach
                    if (flach) {
                        mainHandler.removeCallbacks(nichtFlachStabil)
                    } else if (!nichtFlachOk) {
                        mainHandler.removeCallbacks(nichtFlachStabil)
                        mainHandler.postDelayed(nichtFlachStabil, NICHT_FLACH_STABIL_MS)
                    }
                }
                pruefeUmdrehen()
            } catch (e: Exception) {
                // Ein Sensorfehler darf nie die Ansage stören
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    @Volatile
    private var cachedVoices: List<Voice> = emptyList()
    private var appliedVoiceName: String? = null
    private var appliedRate: Float? = null

    private val tts = if (enginePackage != null) {
        TextToSpeech(appContext, this, enginePackage)
    } else {
        TextToSpeech(appContext, this)
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            failed = true
            onSpeakError?.invoke("Sprach-Engine nicht gestartet (Status $status)")
            return
        }

        tts.setAudioAttributes(attrs)
        refreshVoices()
        applyVoiceAndRate()
        if (keineSprache) {
            onSpeakError?.invoke("Keine deutsche Sprache gefunden, Engine nutzt ihre Standardstimme")
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = finished(utteranceId)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                onSpeakError?.invoke("Unbekannter Fehler")
                finished(utteranceId)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                onSpeakError?.invoke("Fehlercode $errorCode")
                finished(utteranceId)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId)
        })

        ready = true
        synchronized(pending) {
            val jetzt = SystemClock.elapsedRealtime()
            var gesprochen = 0
            var zuAlt = 0
            while (pending.isNotEmpty()) {
                val w = pending.removeFirst()
                val grund = if (jetzt - w.zeit > MAX_PENDING_ALTER_MS) null else sperrgrund()
                if (jetzt - w.zeit > MAX_PENDING_ALTER_MS) {
                    zuAlt++
                } else if (grund != null) {
                    onVerworfen?.invoke("Nicht gesprochen (beim Nachholen gesperrt: $grund)")
                } else if (speakNow(w.text, TextToSpeech.QUEUE_ADD, w.mitGong)) {
                    gesprochen++
                }
            }
            wartendeGesprochen = gesprochen
            if (zuAlt > 0) onVerworfen?.invoke("$zuAlt veraltete wartende Ansagen verworfen")
        }
        onReady?.invoke(this)
    }

    /** Lädt die Liste der deutschen Stimmen neu (langsam, nicht bei jedem Klick aufrufen). */
    fun refreshVoices() {
        cachedVoices = try {
            tts.voices.orEmpty()
                .filter { it.locale.language == "de" || it.locale.language == "deu" }
                .filter { it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true }
                .sortedWith(
                    compareByDescending<Voice> { it.quality }
                        .thenBy { it.isNetworkConnectionRequired }
                        .thenBy { it.name }
                )
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun isReady(): Boolean = ready

    /** Installierte Sprach-Engines als (Paketname, Anzeigename) */
    fun engines(): List<Pair<String, String>> = try {
        tts.engines.map { it.name to it.label }
    } catch (e: Exception) {
        emptyList()
    }

    /** Die Engine, die tatsächlich spricht */
    fun currentEngine(): String? = enginePackage ?: try {
        tts.defaultEngine
    } catch (e: Exception) {
        null
    }

    /** Alle installierten deutschen Stimmen, beste Qualität zuerst, bei Gleichstand offline vor online. */
    fun germanVoices(): List<Voice> = cachedVoices

    private fun applyVoiceAndRate() {
        val voices = cachedVoices
        val voice = voices.firstOrNull { it.name == prefs.voiceName } ?: voices.firstOrNull()
        if (voice != null) {
            if (appliedVoiceName != voice.name) {
                tts.voice = voice
                appliedVoiceName = voice.name
            }
        } else if (appliedVoiceName == null) {
            val result = tts.setLanguage(Locale.GERMANY)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                val fallback = tts.setLanguage(Locale.getDefault())
                if (fallback == TextToSpeech.LANG_MISSING_DATA || fallback == TextToSpeech.LANG_NOT_SUPPORTED) {
                    keineSprache = true
                }
            }
            appliedVoiceName = ""
        }
        val rate = prefs.speechRate
        if (appliedRate != rate) {
            tts.setSpeechRate(rate)
            appliedRate = rate
        }
    }

    /** Was mit einem Satz bei [speak] passiert ist */
    enum class Ausgabe { GESPROCHEN, WARTET, FEHLER }

    /**
     * Für Benachrichtigungen: wird hinten angestellt, nichts wird abgebrochen.
     * [zeit] ist der ursprüngliche Zeitpunkt (SystemClock.elapsedRealtime) bei übernommenen wartenden Sätzen.
     * Ohne [mitGong] gibt es nie einen Gong, und ein Fehler kommt sofort als [Ausgabe.FEHLER] zurück.
     */
    fun speak(text: String, zeit: Long = SystemClock.elapsedRealtime(), mitGong: Boolean = true): Ausgabe {
        if (text.isBlank()) return Ausgabe.FEHLER
        if (!ready) {
            synchronized(pending) {
                pending.addLast(Wartend(text, zeit, mitGong))
                while (pending.size > MAX_PENDING) pending.removeFirst()
            }
            return Ausgabe.WARTET
        }
        return if (speakNow(text, TextToSpeech.QUEUE_ADD, mitGong)) Ausgabe.GESPROCHEN else Ausgabe.FEHLER
    }

    /** Nimmt die noch wartenden, frischen Sätze mit ihrem ursprünglichen Zeitpunkt heraus, vor [shutdown] aufrufen. */
    fun uebernehmeWartende(): List<Triple<String, Long, Boolean>> = synchronized(pending) {
        val jetzt = SystemClock.elapsedRealtime()
        val (frisch, alt) = pending.partition { jetzt - it.zeit <= MAX_PENDING_ALTER_MS }
        pending.clear()
        if (alt.isNotEmpty()) onVerworfen?.invoke("${alt.size} veraltete wartende Ansagen verworfen")
        frisch.map { Triple(it.text, it.zeit, it.mitGong) }
    }

    /**
     * Für Hörproben in der App: bricht eine laufende Probe ab und spricht sofort die neue.
     * Der Gong kommt nur mit [mitGong] (Test-Ansage), nicht bei Stimme und Tempo.
     */
    fun preview(text: String, mitGong: Boolean = false) {
        if (text.isBlank()) return
        if (!ready) {
            synchronized(pending) {
                pending.clear()
                pending.addLast(Wartend(text, SystemClock.elapsedRealtime(), mitGong))
            }
            return
        }
        stopGong()
        tts.stop()
        // Späte onStop-Rückmeldungen der alten Sätze finden ihre ID nicht mehr und sind harmlos
        aktiv.clear()
        speakNow(text, TextToSpeech.QUEUE_FLUSH, mitGong)
    }

    /** Spielt einen Gong-Ton zur Probe, unabhängig von Ansagen und Schalter. */
    fun gongProbe(ton: String) {
        synchronized(lock) {
            probe?.let { freigeben(it) }
            probe = spieleTon(ton) { p ->
                synchronized(lock) { if (probe === p) probe = null }
                freigeben(p)
            }
        }
    }

    private fun speakNow(text: String, queueMode: Int, mitGong: Boolean): Boolean {
        applyVoiceAndRate()
        val id = UUID.randomUUID().toString()
        val erste = synchronized(lock) { aktiv.isEmpty().also { aktiv.add(id) } }
        if (erste) {
            audioManager.requestAudioFocus(focusRequest)
            mainHandler.post { serieStart() }
            if (mitGong && prefs.gongAn) startGong()
        }
        synchronized(lock) {
            if (gongLaeuft) {
                nachGong.add(Gewartet(id, text, queueMode))
                return true
            }
        }
        return sprich(id, text, queueMode)
    }

    private fun sprich(id: String, text: String, queueMode: Int): Boolean {
        val result = tts.speak(text, queueMode, null, id)
        if (result != TextToSpeech.SUCCESS) {
            failed = true
            onSpeakError?.invoke("speak() abgelehnt (Ergebnis $result)")
            finished(id)
            return false
        }
        return true
    }

    companion object {
        /** Höchstens so viele Sätze warten auf eine noch nicht bereite Engine, die ältesten fallen raus. */
        const val MAX_PENDING = 5

        /** Wartende Sätze, die älter sind, werden nicht mehr gesprochen. */
        const val MAX_PENDING_ALTER_MS = 2 * 60 * 1000L

        /** Display nach unten: Schwerkraft zeigt in -z, kaum Neigung. Werte in m/s². */
        const val FLACH_Z = -8.5f
        const val FLACH_XY = 2.5f
        const val FLACH_STABIL_MS = 400L

        /** Vorher muss das Handy so lange nicht flach gelegen haben, damit Umdrehen scharf ist. */
        const val NICHT_FLACH_STABIL_MS = 300L

        /** Näherungssensor: ab diesem Abstand (oder dem Höchstwert des Sensors) gilt „fern“. */
        const val NAEHE_FERN_CM = 5f

        /** Längste Dauer eines Gongs, danach wird gesprochen, auch wenn der MediaPlayer sich nicht meldet. */
        const val GONG_MAX_MS = 3000L

        /** So oft prüft die Wache, ob noch etwas läuft, wenn Fokus und Sensor offen sind. */
        const val WACHE_MS = 5000L

        val GONG_TOENE = listOf(
            "weich" to "Weicher Gong",
            "zwei" to "Zwei Töne",
            "gloeckchen" to "Glöckchen",
            "tropfen" to "Tropfen",
        )

        private fun gongRes(ton: String): Int = when (ton) {
            "zwei" -> R.raw.gong_zwei
            "gloeckchen" -> R.raw.gong_gloeckchen
            "tropfen" -> R.raw.gong_tropfen
            else -> R.raw.gong_weich
        }
    }

    /** Ein Satz ist fertig, abgebrochen oder gescheitert. Der letzte einer Reihe gibt Fokus und Sensor frei. */
    private fun finished(id: String?) {
        if (id == null) return
        val letzter = synchronized(lock) { aktiv.remove(id) && aktiv.isEmpty() }
        if (letzter) serieEnde()
    }

    private fun serieEnde() {
        // Auf dem Haupt-Thread prüfen, ob inzwischen eine neue Reihe begonnen hat
        mainHandler.post {
            if (aktiv.isEmpty()) {
                audioManager.abandonAudioFocusRequest(focusRequest)
                sensorAbmelden()
            }
        }
    }

    /** Grund, warum gerade nicht nachgeholt werden darf, sonst null. Eine Exception der Prüfung sperrt. */
    private fun sperrgrund(): String? = try {
        darfSprechen?.invoke()
    } catch (e: Exception) {
        "Prüfung fehlgeschlagen"
    }

    /** Spielt den Ton im eigenen Prozess (nicht per TTS), [fertig] kommt bei Ende und bei Fehler. Null, wenn es nicht ging. */
    private fun spieleTon(ton: String, fertig: (MediaPlayer) -> Unit): MediaPlayer? {
        val mp = MediaPlayer()
        return try {
            mp.setAudioAttributes(attrs)
            appContext.resources.openRawResourceFd(gongRes(ton)).use {
                mp.setDataSource(it.fileDescriptor, it.startOffset, it.length)
            }
            mp.setOnCompletionListener { fertig(it) }
            mp.setOnErrorListener { p, _, _ -> fertig(p); true }
            mp.prepare()
            mp.start()
            mp
        } catch (e: Exception) {
            freigeben(mp)
            null
        }
    }

    private fun freigeben(mp: MediaPlayer) {
        try {
            mp.release()
        } catch (e: Exception) {
            // schon freigegeben
        }
    }

    /** Gong vor der ersten Ansage einer Reihe. Folgende Sätze warten in [nachGong], bis der Ton zu Ende ist. */
    private fun startGong() {
        synchronized(lock) {
            val p = spieleTon(prefs.gongTon, ::gongFertig) ?: return
            gong = p
            gongLaeuft = true
            mainHandler.postDelayed(gongWaechter, GONG_MAX_MS)
        }
    }

    private fun gongFertig(p: MediaPlayer) {
        val liste: List<Gewartet>
        synchronized(lock) {
            if (gong !== p) {
                freigeben(p)
                return
            }
            mainHandler.removeCallbacks(gongWaechter)
            gong = null
            gongLaeuft = false
            liste = nachGong.toList()
            nachGong.clear()
        }
        freigeben(p)
        val nicht = ArrayList<String>()
        liste.forEach { g ->
            val grund = sperrgrund()
            if (grund != null) {
                onVerworfen?.invoke("Nicht gesprochen (beim Nachholen gesperrt: $grund)")
                finished(g.id)
            } else if (!sprich(g.id, g.text, g.modus)) {
                nicht.add(g.text)
            }
        }
        if (nicht.isNotEmpty()) onNichtGesprochen?.invoke(nicht)
    }

    /** Hält den Gong an und verwirft die Sätze, die auf ihn warten (ihre IDs bleiben in [aktiv]). */
    private fun stopGong() {
        val p: MediaPlayer?
        synchronized(lock) {
            mainHandler.removeCallbacks(gongWaechter)
            p = gong
            gong = null
            gongLaeuft = false
            nachGong.clear()
        }
        if (p != null) {
            try {
                p.stop()
            } catch (e: Exception) {
                // egal, wird freigegeben
            }
            freigeben(p)
        }
    }

    // Die folgenden nur auf dem Haupt-Thread aufrufen.

    private fun serieStart() {
        if (prefs.umdrehenStoppt) sensorAnmelden()
        wacheLeer = 0
        mainHandler.removeCallbacks(wache)
        mainHandler.postDelayed(wache, WACHE_MS)
    }

    private fun sensorAnmelden() {
        if (sensorAktiv) return
        try {
            val sm = sensorManager ?: return
            val sensor = sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
                ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                ?: return
            lageFlach = null
            nah = null
            nichtFlachOk = false
            ferngemeldet = false
            abbruchGeplant = false
            mainHandler.removeCallbacks(fernStabil)
            mainHandler.removeCallbacks(nichtFlachStabil)
            mainHandler.removeCallbacks(umdrehenAbbruch)
            sensorAktiv = sm.registerListener(sensorListener, sensor, SensorManager.SENSOR_DELAY_UI, mainHandler)
            val naehe = sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)
            hatNaehe = sensorAktiv && naehe != null &&
                sm.registerListener(sensorListener, naehe, SensorManager.SENSOR_DELAY_UI, mainHandler)
        } catch (e: Exception) {
            sensorAktiv = false
            hatNaehe = false
            try {
                sensorManager?.unregisterListener(sensorListener)
            } catch (e2: Exception) {
                // nichts zu tun
            }
        }
    }

    private fun sensorAbmelden() {
        mainHandler.removeCallbacks(umdrehenAbbruch)
        mainHandler.removeCallbacks(nichtFlachStabil)
        mainHandler.removeCallbacks(fernStabil)
        mainHandler.removeCallbacks(wache)
        abbruchGeplant = false
        if (!sensorAktiv) return
        sensorAktiv = false
        try {
            sensorManager?.unregisterListener(sensorListener)
        } catch (e: Exception) {
            // nichts zu tun
        }
    }

    /**
     * Scharf ist Umdrehen erst, wenn das Handy in dieser Ansage 300 ms nicht flach lag und (mit Näherungssensor)
     * einmal „fern“ gemeldet wurde. Ausgelöst wird bei flach (und mit Näherungssensor nah), 400 ms stabil.
     */
    private fun pruefeUmdrehen() {
        val scharf = nichtFlachOk && (!hatNaehe || ferngemeldet)
        val ausloesen = scharf && lageFlach == true && (!hatNaehe || nah == true)
        if (ausloesen) {
            if (!abbruchGeplant) {
                abbruchGeplant = true
                mainHandler.postDelayed(umdrehenAbbruch, FLACH_STABIL_MS)
            }
        } else {
            abbruchGeplant = false
            mainHandler.removeCallbacks(umdrehenAbbruch)
        }
    }

    /** Wache: seit 10 s spricht nichts und kein Gong läuft, aber Fokus und Sensor sind noch offen. */
    private fun zuruecksetzen() {
        synchronized(lock) { aktiv.clear() }
        audioManager.abandonAudioFocusRequest(focusRequest)
        sensorAbmelden()
        onVerworfen?.invoke("Sprachausgabe zurückgesetzt (nichts lief mehr)")
    }

    /** Handy wurde mit dem Display nach unten hingelegt: laufende Ansage beenden. Künftige Ansagen bleiben unberührt. */
    private fun abbrechen() {
        if (aktiv.isEmpty()) return
        try {
            stopGong()
            synchronized(pending) { pending.clear() }
            tts.stop()
        } catch (e: Exception) {
            // trotzdem aufräumen
        }
        synchronized(lock) { aktiv.clear() }
        audioManager.abandonAudioFocusRequest(focusRequest)
        sensorAbmelden()
        onAbgebrochen?.invoke(hatNaehe)
    }

    fun shutdown() {
        mainHandler.post { sensorAbmelden() }
        stopGong()
        synchronized(lock) {
            probe?.let { freigeben(it) }
            probe = null
        }
        tts.stop()
        tts.shutdown()
        synchronized(lock) { aktiv.clear() }
        audioManager.abandonAudioFocusRequest(focusRequest)
    }
}
