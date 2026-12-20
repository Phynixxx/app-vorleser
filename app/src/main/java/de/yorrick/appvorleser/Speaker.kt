package de.yorrick.appvorleser

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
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

    @Volatile
    private var ready = false
    private val pending = ArrayDeque<String>()
    private val outstanding = AtomicInteger(0)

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
            while (pending.isNotEmpty()) speakNow(pending.removeFirst(), TextToSpeech.QUEUE_ADD)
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
                pending.addLast(text)
                while (pending.size > MAX_PENDING) pending.removeFirst()
            }
            return Ausgabe.WARTET
        }
        return if (speakNow(text, TextToSpeech.QUEUE_ADD)) Ausgabe.GESPROCHEN else Ausgabe.FEHLER
    }

    /** Nimmt die noch wartenden Sätze heraus (für einen neuen Speaker), vor [shutdown] aufrufen. */
    fun uebernehmeWartende(): List<String> = synchronized(pending) {
        pending.toList().also { pending.clear() }
    }

    /** Für Hörproben in der App: bricht eine laufende Probe ab und spricht sofort die neue. */
    fun preview(text: String) {
        if (text.isBlank()) return
        if (!ready) {
            synchronized(pending) {
                pending.clear()
                pending.addLast(text)
            }
            return
        }
        tts.stop()
        speakNow(text, TextToSpeech.QUEUE_FLUSH)
    }

    private fun speakNow(text: String, queueMode: Int): Boolean {
        applyVoiceAndRate()
        if (outstanding.getAndIncrement() == 0) {
            audioManager.requestAudioFocus(focusRequest)
        }
        val result = tts.speak(text, queueMode, null, UUID.randomUUID().toString())
        if (result != TextToSpeech.SUCCESS) {
            failed = true
            onSpeakError?.invoke("speak() abgelehnt (Ergebnis $result)")
            finished()
            return false
        }
        return true
    }

    private companion object {
        /** Höchstens so viele Sätze warten auf eine noch nicht bereite Engine, die ältesten fallen raus. */
        const val MAX_PENDING = 5
    }

    private fun finished() {
        if (outstanding.decrementAndGet() <= 0) {
            outstanding.set(0)
            audioManager.abandonAudioFocusRequest(focusRequest)
        }
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
        outstanding.set(0)
        audioManager.abandonAudioFocusRequest(focusRequest)
    }
}
