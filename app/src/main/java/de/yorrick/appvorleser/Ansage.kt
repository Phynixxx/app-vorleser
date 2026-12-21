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

        val isQuestion = isQuestion(cleanTitle, cleanText)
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
                KiDeutung.Art.HINWEIS, KiDeutung.Art.ERINNERUNG, KiDeutung.Art.NACHRICHT -> "Hinweis von Claude."
            }
        } else {
            kiAnsage
        }

    /**
     * Freigabe und Fertig gibt es nur bei Claude, bei anderen Apps werden sie Rückfrage und Hinweis.
     * Bei Claude ohne Inhalt gibt es nur Freigabe, Rückfrage, Fertig und Hinweis, auch in der Sammelansage.
     */
    fun artFuer(packageName: String, art: KiDeutung.Art, readContent: Boolean): KiDeutung.Art {
        if (packageName != Prefs.CLAUDE_PACKAGE) {
            return when (art) {
                KiDeutung.Art.FREIGABE -> KiDeutung.Art.RUECKFRAGE
                KiDeutung.Art.FERTIG -> KiDeutung.Art.HINWEIS
                KiDeutung.Art.RUECKFRAGE, KiDeutung.Art.HINWEIS, KiDeutung.Art.ERINNERUNG, KiDeutung.Art.NACHRICHT -> art
            }
        }
        if (readContent) return art
        return when (art) {
            KiDeutung.Art.FREIGABE, KiDeutung.Art.RUECKFRAGE, KiDeutung.Art.FERTIG, KiDeutung.Art.HINWEIS -> art
            KiDeutung.Art.ERINNERUNG, KiDeutung.Art.NACHRICHT -> KiDeutung.Art.HINWEIS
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
            // Stichwörter nur im Text, der Chattitel heißt oft „Freigabe-Logik“ o. Ä.
            return when {
                FREIGABE_MUSTER.containsMatchIn(cleanText) -> KiDeutung.Art.FREIGABE
                isQuestion(cleanTitle, cleanText) -> KiDeutung.Art.RUECKFRAGE
                istFertig(cleanText) -> KiDeutung.Art.FERTIG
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
    private val FERTIG_MUSTER = Regex(
        "$VOR(?:fertig|erledigt|abgeschlossen|done|finished|completed|complete)$NACH",
        RegexOption.IGNORE_CASE,
    )
    private val WORT = Regex("[\\p{L}']+")
    private val VERNEINUNG = setOf("nicht", "kein", "not", "isn't")

    /** Fertig-Stichwort ohne Verneinung („noch nicht fertig“, „not done“) in den zwei Wörtern davor */
    private fun istFertig(text: String): Boolean {
        val t = text.replace('’', '\'')
        return FERTIG_MUSTER.findAll(t).any { m ->
            val davor = WORT.findAll(t.substring(0, m.range.first)).map { it.value.lowercase() }.toList().takeLast(2)
            davor.none { it in VERNEINUNG }
        }
    }

    private fun isQuestion(cleanTitle: String, cleanText: String): Boolean =
        cleanText.contains('?') || cleanTitle.endsWith('?')

    /** Entfernt Markdown-Zeichen und Links, damit die Sprachausgabe keinen Zeichensalat vorliest. */
    private fun clean(s: String?): String {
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
