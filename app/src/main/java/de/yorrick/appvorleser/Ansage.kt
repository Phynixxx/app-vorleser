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
    ): String {
        val cleanTitle = clean(title)
        val cleanText = clean(text)

        val isQuestion = isQuestion(cleanTitle, cleanText)
        val hint = if (isQuestion) "$appName hat eine Rückfrage" else "Neue Nachricht von $appName"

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
     * Thema aus dem Benachrichtigungstitel: bereinigt, höchstens 4 Wörter und 40 Zeichen.
     * Null, wenn der Titel leer oder nur der App-Name ist.
     */
    fun themaAusTitel(title: String?, appName: String): String? {
        val sauber = clean(title)
        if (sauber.isEmpty() || sauber.equals(appName, ignoreCase = true)) return null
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
            val inhalt = "$cleanTitle $cleanText"
            return when {
                FREIGABE_MUSTER.containsMatchIn(inhalt) -> KiDeutung.Art.FREIGABE
                isQuestion(cleanTitle, cleanText) -> KiDeutung.Art.RUECKFRAGE
                FERTIG_MUSTER.containsMatchIn(inhalt) -> KiDeutung.Art.FERTIG
                else -> KiDeutung.Art.HINWEIS
            }
        }
        return when {
            isQuestion(cleanTitle, cleanText) -> KiDeutung.Art.RUECKFRAGE
            isMessage -> KiDeutung.Art.NACHRICHT
            else -> KiDeutung.Art.HINWEIS
        }
    }

    /** Stichwörter nur am Wortanfang, wie in Regeln.kt, ohne Inline-Flags (ICU) */
    private fun wortanfang(woerter: List<String>) = Regex(
        "(?<![\\p{L}\\p{N}_])(" + woerter.joinToString("|") { Regex.escape(it) } + ")",
        RegexOption.IGNORE_CASE,
    )

    private val FREIGABE_MUSTER = wortanfang(
        listOf("Freigabe", "freigeben", "Erlaubnis", "erlauben", "zustimmen", "genehmigen", "permission", "approve", "approval", "allow"),
    )
    private val FERTIG_MUSTER = wortanfang(
        listOf("fertig", "erledigt", "abgeschlossen", "done", "finished", "completed", "complete"),
    )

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
