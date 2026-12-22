package de.yorrick.appvorleser

import android.content.Context

/** Einstellungen der App. App und Dienst laufen im selben Prozess und teilen sich diesen Speicher. */
class Prefs(context: Context) {

    private val sp = context.applicationContext.getSharedPreferences("vorleser", Context.MODE_PRIVATE)

    /** Hauptschalter */
    var enabled: Boolean
        get() = sp.getBoolean(KEY_ENABLED, true)
        set(value) = sp.edit().putBoolean(KEY_ENABLED, value).apply()

    /** Nur vorlesen, wenn das Handy auf Klingeln steht (nicht lautlos, nicht Vibration) */
    var onlyWhenSoundOn: Boolean
        get() = sp.getBoolean(KEY_ONLY_SOUND, true)
        set(value) = sp.edit().putBoolean(KEY_ONLY_SOUND, value).apply()

    /** Aus: nur kurzer Hinweis. An: Text der Benachrichtigung wird mit vorgelesen. */
    var readContent: Boolean
        get() = sp.getBoolean(KEY_READ_CONTENT, false)
        set(value) = sp.edit().putBoolean(KEY_READ_CONTENT, value).apply()

    /** Paketnamen der Apps, deren Benachrichtigungen vorgelesen werden */
    var packages: Set<String>
        get() = sp.getStringSet(KEY_PACKAGES, null)?.toSet() ?: DEFAULT_PACKAGES
        set(value) = sp.edit().putStringSet(KEY_PACKAGES, value.toSet()).apply()

    /** Name der gewählten Android-Stimme, null = automatisch die beste deutsche */
    var voiceName: String?
        get() = sp.getString(KEY_VOICE, null)
        set(value) = sp.edit().putString(KEY_VOICE, value).apply()

    /** Sprechtempo, 1.0 = normal */
    var speechRate: Float
        get() = sp.getFloat(KEY_RATE, 1.0f)
        set(value) = sp.edit().putFloat(KEY_RATE, value).apply()

    /** Paketname der Sprach-Engine, null = Android-Standard */
    var engine: String?
        get() = sp.getString(KEY_ENGINE, null)
        set(value) = sp.edit().putString(KEY_ENGINE, value).apply()

    /** KI-Deutung über die kostenlose Gemini-Schnittstelle */
    var aiEnabled: Boolean
        get() = sp.getBoolean(KEY_AI, false)
        set(value) = sp.edit().putBoolean(KEY_AI, value).apply()

    /** Gemini-API-Schlüssel, nur lokal auf dem Handy gespeichert */
    var geminiKey: String
        get() = sp.getString(KEY_GEMINI, "") ?: ""
        set(value) = sp.edit().putString(KEY_GEMINI, value).apply()

    /** Apps, deren Benachrichtigungen an die KI gehen dürfen. Standard: nur Claude. */
    var aiPackages: Set<String>
        get() = sp.getStringSet(KEY_AI_PACKAGES, null)?.toSet() ?: DEFAULT_AI_PACKAGES
        set(value) = sp.edit().putStringSet(KEY_AI_PACKAGES, value.toSet()).apply()

    fun setAiAllowed(pkg: String, on: Boolean) {
        aiPackages = if (on) aiPackages + pkg else aiPackages - pkg
    }

    /** Mehrere Benachrichtigungen kurz hintereinander zu einer Ansage zusammenfassen */
    var batchEnabled: Boolean
        get() = sp.getBoolean(KEY_BATCH, true)
        set(value) = sp.edit().putBoolean(KEY_BATCH, value).apply()

    /** Ruhezeiten: in diesem Zeitraum wird nie vorgelesen */
    var quietEnabled: Boolean
        get() = sp.getBoolean(KEY_QUIET, false)
        set(value) = sp.edit().putBoolean(KEY_QUIET, value).apply()

    /** Beginn der Ruhezeit in Minuten seit Mitternacht */
    var quietStart: Int
        get() = sp.getInt(KEY_QUIET_START, 22 * 60)
        set(value) = sp.edit().putInt(KEY_QUIET_START, value).apply()

    /** Ende der Ruhezeit in Minuten seit Mitternacht */
    var quietEnd: Int
        get() = sp.getInt(KEY_QUIET_END, 7 * 60)
        set(value) = sp.edit().putInt(KEY_QUIET_END, value).apply()

    /** Nach der Ruhezeit einmal Freigaben, Rückfragen, Erinnerungen und Claudes Fertigmeldungen aus der Ruhezeit ansagen */
    var ruhezeitZusammenfassung: Boolean
        get() = sp.getBoolean(KEY_RUHEZEIT_ZUSAMMENFASSUNG, true)
        set(value) = sp.edit().putBoolean(KEY_RUHEZEIT_ZUSAMMENFASSUNG, value).apply()

    /** Nach der Ruhezeit ausführlicher berichten, was Claude erledigt hat (braucht KI) */
    var morgenbericht: Boolean
        get() = sp.getBoolean(KEY_MORGENBERICHT, true)
        set(value) = sp.edit().putBoolean(KEY_MORGENBERICHT, value).apply()

    /** Farben vom Hintergrundbild (Dynamic Color). Aus: App-Farbe Terrakotta. */
    var dynamicColor: Boolean
        get() = sp.getBoolean(KEY_DYNAMIC_COLOR, false)
        set(value) = sp.edit().putBoolean(KEY_DYNAMIC_COLOR, value).apply()

    /** Kurzer Ton vor der Ansage */
    var gongAn: Boolean
        get() = sp.getBoolean(KEY_GONG_AN, false)
        set(value) = sp.edit().putBoolean(KEY_GONG_AN, value).apply()

    /** Gewählter Gong-Ton: weich, zwei, gloeckchen oder tropfen */
    var gongTon: String
        get() = sp.getString(KEY_GONG_TON, "weich") ?: "weich"
        set(value) = sp.edit().putString(KEY_GONG_TON, value).apply()

    /** Handy mit dem Display nach unten hinlegen bricht eine laufende Ansage ab */
    var umdrehenStoppt: Boolean
        get() = sp.getBoolean(KEY_UMDREHEN, true)
        set(value) = sp.edit().putBoolean(KEY_UMDREHEN, value).apply()

    /** Bei Claude ohne Inhalt ein kurzes Thema an die Einzelansage hängen */
    var claudeThema: Boolean
        get() = sp.getBoolean(KEY_CLAUDE_THEMA, false)
        set(value) = sp.edit().putBoolean(KEY_CLAUDE_THEMA, value).apply()

    /** Gong nur bei Rückfragen und Freigaben */
    var gongNurWichtig: Boolean
        get() = sp.getBoolean(KEY_GONG_NUR_WICHTIG, false)
        set(value) = sp.edit().putBoolean(KEY_GONG_NUR_WICHTIG, value).apply()

    fun setPackageEnabled(pkg: String, on: Boolean) {
        packages = if (on) packages + pkg else packages - pkg
    }

    companion object {
        const val CLAUDE_PACKAGE = "com.anthropic.claude"
        private val DEFAULT_PACKAGES = setOf(CLAUDE_PACKAGE)
        private val DEFAULT_AI_PACKAGES = setOf(CLAUDE_PACKAGE)

        private const val KEY_ENABLED = "enabled"
        private const val KEY_ONLY_SOUND = "only_when_sound_on"
        private const val KEY_READ_CONTENT = "read_content"
        private const val KEY_PACKAGES = "packages"
        private const val KEY_VOICE = "voice_name"
        private const val KEY_RATE = "speech_rate"
        private const val KEY_ENGINE = "tts_engine"
        private const val KEY_AI = "ai_enabled"
        private const val KEY_GEMINI = "gemini_key"
        private const val KEY_AI_PACKAGES = "ai_packages"
        private const val KEY_BATCH = "batch_enabled"
        private const val KEY_QUIET = "quiet_enabled"
        private const val KEY_QUIET_START = "quiet_start"
        private const val KEY_QUIET_END = "quiet_end"
        private const val KEY_RUHEZEIT_ZUSAMMENFASSUNG = "ruhezeit_zusammenfassung"
        private const val KEY_MORGENBERICHT = "morgenbericht"
        private const val KEY_DYNAMIC_COLOR = "dynamic_color"
        private const val KEY_GONG_AN = "gong_an"
        private const val KEY_GONG_TON = "gong_ton"
        private const val KEY_UMDREHEN = "umdrehen_stoppt"
        private const val KEY_CLAUDE_THEMA = "claude_thema"
        private const val KEY_GONG_NUR_WICHTIG = "gong_nur_wichtig"
    }
}
