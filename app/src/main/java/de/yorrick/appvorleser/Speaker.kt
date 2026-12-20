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
import java.util.concurrent.atomic.AtomicInteger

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
    /** Wird aufgerufen, wenn eine laufende Ansage durch Umdrehen des Handys abgebrochen wurde (auf dem Haupt-Thread). */
    private val onAbgebrochen: (() -> Unit)? = null,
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

    private val pending = ArrayDeque<Wartend>()
    private val outstanding = AtomicInteger(0)

    private val mainHandler = Handler(Looper.getMainLooper())

    // Gong. Alles hier unter `lock`: MediaPlayer-Callbacks kommen auf dem Looper des erzeugenden Threads,
    // TTS-Callbacks auf Binder-Threads.
    private val lock = Any()
    private var gong: MediaPlayer? = null
    private var probe: MediaPlayer? = null
    private var gongLaeuft = false
    private val nachGong = ArrayList<Pair<String, Int>>()

    // Umdrehen. Nur auf dem Haupt-Thread benutzt (Sensor-Callbacks und mainHandler).
    private val sensorManager: SensorManager? = appContext.getSystemService(SensorManager::class.java)
    private var sensorAktiv = false
    private var lageFlach: Boolean? = null
    private var scharf = false
    private val umdrehenAbbruch = Runnable { abbrechen() }
    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            try {
                val flach = event.values[2] < FLACH_Z && kotlin.math.abs(event.values[0]) < FLACH_XY &&
                    kotlin.math.abs(event.values[1]) < FLACH_XY
                if (flach == lageFlach) return
                lageFlach = flach
                if (flach) {
                    // Nur ein Wechsel in die Lage zählt, nicht eine Lage, in der das Handy schon beim Start lag
                    if (scharf) mainHandler.postDelayed(umdrehenAbbruch, FLACH_STABIL_MS)
                } else {
                    scharf = true
                    mainHandler.removeCallbacks(umdrehenAbbruch)
                }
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
            override fun onDone(utteranceId: String?) = finished()

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                onSpeakError?.invoke("Unbekannter Fehler")
                finished()
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                onSpeakError?.invoke("Fehlercode $errorCode")
                finished()
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) = finished()
        })

        ready = true
        synchronized(pending) {
            val jetzt = SystemClock.elapsedRealtime()
            var gesprochen = 0
            while (pending.isNotEmpty()) {
                val w = pending.removeFirst()
                if (jetzt - w.zeit > MAX_PENDING_ALTER_MS) continue
                if (speakNow(w.text, TextToSpeech.QUEUE_ADD, w.mitGong)) gesprochen++
            }
            wartendeGesprochen = gesprochen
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

    /** Für Benachrichtigungen: wird hinten angestellt, nichts wird abgebrochen. */
    fun speak(text: String): Ausgabe {
        if (text.isBlank()) return Ausgabe.FEHLER
        if (!ready) {
            synchronized(pending) {
                pending.addLast(Wartend(text, SystemClock.elapsedRealtime(), true))
                while (pending.size > MAX_PENDING) pending.removeFirst()
            }
            return Ausgabe.WARTET
        }
        return if (speakNow(text, TextToSpeech.QUEUE_ADD, true)) Ausgabe.GESPROCHEN else Ausgabe.FEHLER
    }

    /** Nimmt die noch wartenden, frischen Sätze heraus (für einen neuen Speaker), vor [shutdown] aufrufen. */
    fun uebernehmeWartende(): List<String> = synchronized(pending) {
        val jetzt = SystemClock.elapsedRealtime()
        pending.filter { jetzt - it.zeit <= MAX_PENDING_ALTER_MS }.map { it.text }.also { pending.clear() }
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
        val verworfen = stopGong()
        if (verworfen > 0) outstanding.updateAndGet { maxOf(0, it - verworfen) }
        tts.stop()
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
        if (outstanding.getAndIncrement() == 0) {
            audioManager.requestAudioFocus(focusRequest)
            if (prefs.umdrehenStoppt) mainHandler.post { sensorAnmelden() }
            if (mitGong && prefs.gongAn) startGong()
        }
        synchronized(lock) {
            if (gongLaeuft) {
                nachGong.add(text to queueMode)
                return true
            }
        }
        return sprich(text, queueMode)
    }

    private fun sprich(text: String, queueMode: Int): Boolean {
        val result = tts.speak(text, queueMode, null, UUID.randomUUID().toString())
        if (result != TextToSpeech.SUCCESS) {
            failed = true
            onSpeakError?.invoke("speak() abgelehnt (Ergebnis $result)")
            finished()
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

    private fun finished() {
        if (outstanding.decrementAndGet() <= 0) {
            outstanding.set(0)
            audioManager.abandonAudioFocusRequest(focusRequest)
            mainHandler.post { sensorAbmelden() }
        }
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
        }
    }

    private fun gongFertig(p: MediaPlayer) {
        val liste: List<Pair<String, Int>>
        synchronized(lock) {
            if (gong !== p) {
                freigeben(p)
                return
            }
            gong = null
            gongLaeuft = false
            liste = nachGong.toList()
            nachGong.clear()
        }
        freigeben(p)
        liste.forEach { (text, modus) -> sprich(text, modus) }
    }

    /** Hält den Gong an und verwirft die Sätze, die auf ihn warten. Liefert, wie viele das waren. */
    private fun stopGong(): Int {
        val p: MediaPlayer?
        val verworfen: Int
        synchronized(lock) {
            p = gong
            gong = null
            gongLaeuft = false
            verworfen = nachGong.size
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
        return verworfen
    }

    // Die drei folgenden nur auf dem Haupt-Thread aufrufen.

    private fun sensorAnmelden() {
        if (sensorAktiv) return
        try {
            val sm = sensorManager ?: return
            val sensor = sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
                ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                ?: return
            lageFlach = null
            scharf = false
            sensorAktiv = sm.registerListener(sensorListener, sensor, SensorManager.SENSOR_DELAY_UI, mainHandler)
        } catch (e: Exception) {
            sensorAktiv = false
        }
    }

    private fun sensorAbmelden() {
        mainHandler.removeCallbacks(umdrehenAbbruch)
        if (!sensorAktiv) return
        sensorAktiv = false
        try {
            sensorManager?.unregisterListener(sensorListener)
        } catch (e: Exception) {
            // nichts zu tun
        }
    }

    /** Handy wurde mit dem Display nach unten hingelegt: laufende Ansage beenden. Künftige Ansagen bleiben unberührt. */
    private fun abbrechen() {
        if (outstanding.get() == 0) return
        try {
            stopGong()
            synchronized(pending) { pending.clear() }
            tts.stop()
        } catch (e: Exception) {
            // trotzdem aufräumen
        }
        outstanding.set(0)
        audioManager.abandonAudioFocusRequest(focusRequest)
        sensorAbmelden()
        onAbgebrochen?.invoke()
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
        outstanding.set(0)
        audioManager.abandonAudioFocusRequest(focusRequest)
    }
}
