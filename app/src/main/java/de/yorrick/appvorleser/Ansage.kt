package de.yorrick.appvorleser

/** Baut aus einer Benachrichtigung den Satz, der vorgelesen wird. */
object Ansage {

    private const val MAX_CONTENT_CHARS = 280
    private const val MAX_THEMA_WOERTER = 4
    private const val MAX_THEMA_ZEICHEN = 40

    /**
     * @param hideTitle true = nur die Art ansagen, ohne Titel (z. B. bei Claude ohne Inhalt: „Claude hat eine Rückfrage.“)
     */
    fun build(
        appName: String,
        title: String?,
        text: String?,
        readContent: Boolean,
        hideTitle: Boolean = false,
        art: KiDeutung.Art? = null,
    ): String {
        val cleanTitle = clean(title)
        val cleanText = clean(text)

        // Steht die Art fest, zählt sie: Bei Claude macht ein „?“ im Chattitel keine Rückfrage
        val isQuestion = if (art != null) art == KiDeutung.Art.RUECKFRAGE else isQuestion(cleanTitle, cleanText)
        val hint = when {
            art == KiDeutung.Art.FREIGABE -> "$appName braucht deine Freigabe"
            art == KiDeutung.Art.FERTIG -> "$appName ist fertig"
            isQuestion -> "$appName hat eine Rückfrage"
            else -> "Neue Nachricht von $appName"
        }

        val sb = StringBuilder(hint)
        if (!hideTitle && cleanTitle.isNotEmpty() && !cleanTitle.equals(appName, ignoreCase = true)) {
            sb.append(": ").append(cleanTitle)
        }
        sb.append('.')

        if (readContent && cleanText.isNotEmpty()) {
            sb.append(' ').append(shorten(cleanText))
        }
        return sb.toString()
    }

    /**
     * Macht aus dem KI-Ergebnis die endgültige Ansage.
     * Bei Claude ohne „Inhalt mit vorlesen“ gibt es nur vier feste Sätze.
     */
    fun fromKi(packageName: String, art: KiDeutung.Art, kiAnsage: String, readContent: Boolean): String =
        if (packageName == Prefs.CLAUDE_PACKAGE && !readContent) {
            when (art) {
                KiDeutung.Art.FREIGABE -> "Claude braucht deine Freigabe."
                KiDeutung.Art.RUECKFRAGE -> "Claude hat eine Rückfrage."
                KiDeutung.Art.FERTIG -> "Claude ist fertig."
                KiDeutung.Art.HINWEIS, KiDeutung.Art.ERINNERUNG, KiDeutung.Art.NACHRICHT,
                // Leermeldungen werden nie gesprochen, der Zweig ist nur für die Vollständigkeit da
                KiDeutung.Art.LEERLAUF,
                -> "Hinweis von Claude."
            }
        } else {
            kiAnsage
        }

    /**
     * Freigabe, Fertig und Leerlauf gibt es nur bei Claude, bei anderen Apps werden sie Rückfrage bzw. Hinweis.
     * Bei Claude ohne Inhalt gibt es nur Freigabe, Rückfrage, Fertig, Hinweis und Leerlauf, auch in der Sammelansage.
     */
    fun artFuer(packageName: String, art: KiDeutung.Art, readContent: Boolean): KiDeutung.Art {
        if (packageName != Prefs.CLAUDE_PACKAGE) {
            return when (art) {
                KiDeutung.Art.FREIGABE -> KiDeutung.Art.RUECKFRAGE
                KiDeutung.Art.FERTIG, KiDeutung.Art.LEERLAUF -> KiDeutung.Art.HINWEIS
                KiDeutung.Art.RUECKFRAGE, KiDeutung.Art.HINWEIS, KiDeutung.Art.ERINNERUNG, KiDeutung.Art.NACHRICHT -> art
            }
        }
        if (readContent) return art
        return when (art) {
            KiDeutung.Art.FREIGABE, KiDeutung.Art.RUECKFRAGE, KiDeutung.Art.FERTIG, KiDeutung.Art.HINWEIS,
            KiDeutung.Art.LEERLAUF,
            -> art
            KiDeutung.Art.ERINNERUNG, KiDeutung.Art.NACHRICHT -> KiDeutung.Art.HINWEIS
        }
    }

    /**
     * Sicherung für die KI-Deutung: Eine Leermeldung mit Freigabe-Wort ist eine Freigabe, außer das Wort ist verneint
     * und im selben Satzteil als erledigt oder nicht nötig beschrieben. Eine mit Frage im Text ist eine Rückfrage.
     * Leermeldungen gibt es nur bei Claude, deshalb zählt der Titel (Chattitel) nicht.
     */
    @Suppress("UNUSED_PARAMETER")
    fun rueckfrageSichern(art: KiDeutung.Art, title: String?, text: String?): KiDeutung.Art {
        if (art != KiDeutung.Art.LEERLAUF) return art
        val cleanText = clean(text)
        return when {
            ohneVerneinung(SICHERUNG_MUSTER, cleanText, FREIGABE_VERNEINUNG, NICHT_NOETIG) -> KiDeutung.Art.FREIGABE
            cleanText.contains('?') -> KiDeutung.Art.RUECKFRAGE
            else -> art
        }
    }

    /** Hängt das Thema an den festen Satz: „Claude hat eine Rückfrage.“ wird „Claude hat eine Rückfrage, Thema X.“ */
    fun mitThema(satz: String, thema: String?): String =
        if (thema.isNullOrBlank()) satz else satz.removeSuffix(".") + ", Thema " + thema + "."

    /**
     * Entscheidet, ob und welches Thema an die Einzelansage kommt. Nur bei Claude ohne Inhalt und mit Schalter.
     * Hat die KI geantwortet, zählt nur ihr Thema (leer = kein Thema, kein Rückfall auf den Titel, wegen des Datenschutzes).
     * Der Titel ist nur der Ersatz, wenn die KI nicht benutzt wurde.
     */
    fun thema(
        packageName: String,
        readContent: Boolean,
        themaSchalter: Boolean,
        kiBenutzt: Boolean,
        kiThema: String?,
        titel: String?,
        appName: String,
    ): String? {
        if (!themaSchalter || !hideTitleFor(packageName, readContent)) return null
        return themaAusTitel(if (kiBenutzt) kiThema else titel, appName)
    }

    /**
     * Thema aus einem Text: bereinigt, höchstens 4 Wörter und 40 Zeichen.
     * Null, wenn er leer, nur der App-Name oder nur ein Link ist.
     */
    fun themaAusTitel(title: String?, appName: String): String? {
        val sauber = clean(title)
        if (sauber.isEmpty() || sauber.equals(appName, ignoreCase = true)) return null
        if (sauber.split(' ').all { it == "Link" }) return null
        val woerter = sauber.split(' ').take(MAX_THEMA_WOERTER)
        var thema = ""
        for (wort in woerter) {
            val next = if (thema.isEmpty()) wort else "$thema $wort"
            if (next.length > MAX_THEMA_ZEICHEN) break
            thema = next
        }
        // Ein einzelnes Wort über 40 Zeichen wird hart gekürzt
        if (thema.isEmpty()) thema = woerter.first().take(MAX_THEMA_ZEICHEN)
        return thema.trimEnd('.', ',', ':', ';', '-', ' ').ifEmpty { null }
    }

    /** Ohne „Inhalt mit vorlesen“ wird bei Claude nur die Art angesagt, ohne Chattitel. */
    fun hideTitleFor(packageName: String, readContent: Boolean): Boolean =
        packageName == Prefs.CLAUDE_PACKAGE && !readContent

    /** Art einer Benachrichtigung ohne KI, für die Sammelansage */
    fun artOhneKi(title: String?, text: String?, isMessage: Boolean, packageName: String = ""): KiDeutung.Art {
        val cleanTitle = clean(title)
        val cleanText = clean(text)
        if (packageName == Prefs.CLAUDE_PACKAGE) {
            // Stichwörter und „?“ nur im Text, der Chattitel heißt oft „Freigabe-Logik“ o. Ä.
            return when {
                FREIGABE_MUSTER.containsMatchIn(cleanText) -> KiDeutung.Art.FREIGABE
                cleanText.contains('?') -> KiDeutung.Art.RUECKFRAGE
                // Ohne KI bleibt nie etwas stumm: „nichts zu tun“ macht aus „fertig“ nur einen Hinweis
                istFertig(cleanText) && !NICHTS_ZU_TUN.containsMatchIn(cleanText) -> KiDeutung.Art.FERTIG
                else -> KiDeutung.Art.HINWEIS
            }
        }
        return when {
            isQuestion(cleanTitle, cleanText) -> KiDeutung.Art.RUECKFRAGE
            isMessage -> KiDeutung.Art.NACHRICHT
            else -> KiDeutung.Art.HINWEIS
        }
    }

    private const val VOR = "(?<![\\p{L}\\p{N}_])"
    private const val NACH = "(?![\\p{L}\\p{N}_])"

    /** Deutsche Wortstämme am Wortanfang, englische nur als ganzes Wort. Ohne Inline-Flags (ICU). */
    private val FREIGABE_MUSTER = Regex(
        "$VOR(?:freigab|freigeb|erlaub|genehmig|zustimm|berechtig|(?:allow|approve|approval|permission)$NACH)",
        RegexOption.IGNORE_CASE,
    )
    /**
     * Enger als [FREIGABE_MUSTER], für die Sicherung einer KI-Leermeldung: ohne „berechtig“ und ohne Partizipien
     * („erlaubt“, „genehmigt“).
     */
    private val SICHERUNG_MUSTER = Regex(
        "$VOR(?:freigab|freigeb|zustimm|(?:erlaub|genehmig)(?!(?:t|te|ten|tes|ter)$NACH)|" +
            "(?:allow|approve|approval|permission)$NACH)",
        RegexOption.IGNORE_CASE,
    )
    private val FERTIG_MUSTER = Regex(
        "$VOR(?:fertig|erledigt|abgeschlossen|done|finished|completed|complete)$NACH",
        RegexOption.IGNORE_CASE,
    )
    /** Eindeutige Sätze, mit denen eine Meldung ohne KI nicht als Fertigmeldung gilt */
    private val NICHTS_ZU_TUN = Regex(
        "$VOR(?:nichts für dich zu tun|nichts zu tun für dich|gibt nichts zu tun|alles ruhig|" +
            "nothing to do|nothing for you to do)$NACH",
        RegexOption.IGNORE_CASE,
    )
    private val WORT = Regex("[\\p{L}']+")
    private val VERNEINUNG = setOf("nicht", "kein", "not", "isn't")
    private val FREIGABE_VERNEINUNG =
        VERNEINUNG + setOf("keine", "keinen", "keiner", "keinerlei", "no", "don't", "dont")
    /** „don't need to approve“: ohne „need to“ rückt die Verneinung in das Fenster aus zwei Wörtern */
    private val NEED_TO = Regex("(don't|dont|not|no) (?:need|have) to", RegexOption.IGNORE_CASE)
    /** Grenzen eines Satzteils, der Bindestrich nur mit Leerzeichen auf beiden Seiten */
    private val GRENZE = Regex("[.!?;:,–—]| - ")
    /** Erledigt- oder Nicht-nötig-Hinweise, die eine verneinte Freigabe bestätigen */
    private val NICHT_NOETIG = setOf(
        "offen", "offene", "offenen", "ausstehend", "nötig", "erforderlich",
        "open", "pending", "need", "needed", "required", "anything",
    )

    /** Fertig-Stichwort ohne Verneinung („noch nicht fertig“, „not done“) in den zwei Wörtern davor */
    private fun istFertig(text: String): Boolean = ohneVerneinung(FERTIG_MUSTER, text, VERNEINUNG)

    /**
     * Mindestens ein Treffer von [muster], der nicht verneint ist. Verneint heißt: In den zwei Wörtern davor (im selben
     * Satzteil) steht eine [verneinung]. Mit [bestaetigung] zählt die Verneinung nur, wenn im Satzteil vor oder hinter
     * dem Treffer auch eines dieser Wörter steht.
     */
    private fun ohneVerneinung(
        muster: Regex,
        text: String,
        verneinung: Set<String>,
        bestaetigung: Set<String>? = null,
    ): Boolean {
        val t = text.replace('’', '\'')
        return muster.findAll(t).any { m ->
            val vor = t.substring(0, m.range.first).split(GRENZE).last()
            val verneint = woerter(vor.replace(NEED_TO, "$1")).takeLast(2).any { it in verneinung }
            if (!verneint || bestaetigung == null) {
                !verneint
            } else {
                val nach = t.substring(m.range.last + 1).split(GRENZE).first()
                (woerter(vor) + woerter(nach)).none { it in bestaetigung }
            }
        }
    }

    private fun woerter(s: String): List<String> = WORT.findAll(s).map { it.value.lowercase() }.toList()

    /** Wo das „?“ steht, das ohne KI zur Rückfrage führt („Text“, „Titel“ oder null), für den Vermerk im Verlauf. */
    fun fragezeichenOrt(title: String?, text: String?, packageName: String): String? = when {
        clean(text).contains('?') -> "Text"
        packageName != Prefs.CLAUDE_PACKAGE && isQuestion(clean(title), "") -> "Titel"
        else -> null
    }

    private fun isQuestion(cleanTitle: String, cleanText: String): Boolean =
        cleanText.contains('?') || cleanTitle.endsWith('?')

    /** Entfernt Markdown-Zeichen und Links, damit die Sprachausgabe keinen Zeichensalat vorliest. */
    fun clean(s: String?): String {
        if (s.isNullOrBlank()) return ""
        return s
            .replace(Regex("https?://\\S+"), "Link")
            .replace(Regex("[*_#`>~|]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun shorten(s: String): String {
        if (s.length <= MAX_CONTENT_CHARS) return s
        val cut = s.substring(0, MAX_CONTENT_CHARS)
        val lastSpace = cut.lastIndexOf(' ')
        val base = if (lastSpace > MAX_CONTENT_CHARS / 2) cut.substring(0, lastSpace) else cut
        return "$base und so weiter."
    }
}
