package de.yorrick.appvorleser

/**
 * Feste Regeln für typische Erinnerungen, zum Beispiel von Yazio.
 * Sie greifen vor der KI, kosten kein Kontingent und funktionieren offline.
 */
object Regeln {

    data class Treffer(val art: KiDeutung.Art, val ansage: String)

    private class Regel(stichwoerter: List<String>, val treffer: Treffer) {
        /** Stichwort nur am Wortanfang, damit „Hochwasser“ keine Trink-Erinnerung auslöst */
        val muster = Regex("(?<![\\p{L}\\p{N}_])(" + stichwoerter.joinToString("|") { Regex.escape(it) } + ")", RegexOption.IGNORE_CASE)
    }

    private val REGELN = listOf(
        Regel(
            listOf("wasser", "trinken", "getrunken", "flüssigkeit"),
            Treffer(KiDeutung.Art.ERINNERUNG, "Denk dran, etwas zu trinken."),
        ),
        Regel(
            listOf("frühstück", "mittagessen", "abendessen", "snack", "mahlzeit", "kalorien"),
            Treffer(KiDeutung.Art.ERINNERUNG, "Denk dran, dein Essen einzutragen."),
        ),
        Regel(
            listOf("medikament", "tablette", "dosis"),
            Treffer(KiDeutung.Art.ERINNERUNG, "Denk an deine Medikamente."),
        ),
    )

    /**
     * Die Regeln gelten nur für Erinnerungen: Benachrichtigungen der Kategorie „Erinnerung“
     * und Apps wie Yazio. Mails, Termine oder Chats („Mittagessen morgen?“) bleiben unberührt.
     *
     * @param isMessage true bei Chat-Nachrichten von Personen, dort gelten die Regeln nie
     * @param isReminder true, wenn die App die Benachrichtigung selbst als Erinnerung kennzeichnet
     */
    fun finde(
        appName: String,
        packageName: String,
        title: String?,
        text: String?,
        isMessage: Boolean,
        isReminder: Boolean,
    ): Treffer? {
        if (isMessage || packageName == Prefs.CLAUDE_PACKAGE) return null
        if (!isReminder && !istErinnerungsApp(appName, packageName)) return null
        val inhalt = "${title.orEmpty()} ${text.orEmpty()}"
        return REGELN.firstOrNull { it.muster.containsMatchIn(inhalt) }?.treffer
    }

    private fun istErinnerungsApp(appName: String, packageName: String): Boolean =
        ERINNERUNGS_APPS.any { appName.contains(it, ignoreCase = true) || packageName.contains(it, ignoreCase = true) }

    /** Apps, deren Benachrichtigungen praktisch immer Erinnerungen sind */
    private val ERINNERUNGS_APPS = listOf("yazio")
}
