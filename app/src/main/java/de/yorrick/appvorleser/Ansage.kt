package de.yorrick.appvorleser

/** Baut aus einer Benachrichtigung den Satz, der vorgelesen wird. */
object Ansage {

    private const val MAX_CONTENT_CHARS = 280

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
     * Bei Claude ohne „Inhalt mit vorlesen“ zählt nur, ob es eine Rückfrage ist oder nicht.
     */
    fun fromKi(packageName: String, art: KiDeutung.Art, kiAnsage: String, readContent: Boolean): String =
        if (packageName == Prefs.CLAUDE_PACKAGE && !readContent) {
            if (art == KiDeutung.Art.RUECKFRAGE) "Claude hat eine Rückfrage." else "Hinweis von Claude."
        } else {
            kiAnsage
        }

    /** Bei Claude ohne Inhalt gibt es nur „Rückfrage“ oder „Hinweis“, auch in der Sammelansage. */
    fun artFuer(packageName: String, art: KiDeutung.Art, readContent: Boolean): KiDeutung.Art =
        if (packageName == Prefs.CLAUDE_PACKAGE && !readContent && art != KiDeutung.Art.RUECKFRAGE) {
            KiDeutung.Art.HINWEIS
        } else {
            art
        }

    /** Ohne „Inhalt mit vorlesen“ wird bei Claude nur die Art angesagt, ohne Chattitel. */
    fun hideTitleFor(packageName: String, readContent: Boolean): Boolean =
        packageName == Prefs.CLAUDE_PACKAGE && !readContent

    /** Art einer Benachrichtigung ohne KI, für die Sammelansage */
    fun artOhneKi(title: String?, text: String?, isMessage: Boolean): KiDeutung.Art = when {
        isQuestion(clean(title), clean(text)) -> KiDeutung.Art.RUECKFRAGE
        isMessage -> KiDeutung.Art.NACHRICHT
        else -> KiDeutung.Art.HINWEIS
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
