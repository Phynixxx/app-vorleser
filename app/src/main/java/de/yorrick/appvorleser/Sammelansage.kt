package de.yorrick.appvorleser

/**
 * Fasst mehrere Benachrichtigungen, die kurz hintereinander kommen, zu einer Ansage zusammen,
 * zum Beispiel „Drei neue Benachrichtigungen: eine Rückfrage von Claude und zwei Nachrichten von WhatsApp.“
 */
object Sammelansage {

    data class Eintrag(val appName: String, val art: KiDeutung.Art, val ansage: String)

    /**
     * @param mitInhalt true, wenn „Inhalt mit vorlesen“ an ist: dann folgen auf den Sammelsatz die einzelnen Ansagen
     */
    fun build(eintraege: List<Eintrag>, mitInhalt: Boolean = false): String {
        if (eintraege.isEmpty()) return ""
        if (eintraege.size == 1) return eintraege.first().ansage

        val gruppen = LinkedHashMap<Pair<String, KiDeutung.Art>, Int>()
        for (eintrag in eintraege) {
            val key = eintrag.appName to eintrag.art
            gruppen[key] = (gruppen[key] ?: 0) + 1
        }
        // Freigaben und Rückfragen zuerst, weil sie am wichtigsten sind (Reihenfolge des Enums)
        val teile = gruppen.entries
            .sortedBy { it.key.second.ordinal }
            .map { (key, anzahl) -> teil(key.second, anzahl, key.first) }

        val gesamt = zahl(eintraege.size).replaceFirstChar { it.uppercase() }
        val sammelsatz = "$gesamt neue Benachrichtigungen: ${aufzaehlung(teile)}."
        if (!mitInhalt) return sammelsatz
        val einzeln = eintraege
            .sortedBy { it.art.ordinal }
            .joinToString(" ") { it.ansage.trim().let { a -> if (a.endsWith('.') || a.endsWith('?') || a.endsWith('!')) a else "$a." } }
        return "$sammelsatz $einzeln"
    }

    /**
     * Ansage nach der Ruhezeit, zum Beispiel „Während der Ruhezeit: eine Rückfrage von Claude und eine Erinnerung von YAZIO.“
     * Es zählen nur Freigaben, Rückfragen und Erinnerungen, [Eintrag.ansage] wird nicht gebraucht. Ohne zählende Einträge null.
     */
    fun ruhezeit(eintraege: List<Eintrag>): String? {
        val zaehlend = eintraege.filter { zaehltInRuhezeit(it.art) }
        if (zaehlend.isEmpty()) return null
        val gruppen = LinkedHashMap<Pair<String, KiDeutung.Art>, Int>()
        for (eintrag in zaehlend) {
            val key = eintrag.appName to eintrag.art
            gruppen[key] = (gruppen[key] ?: 0) + 1
        }
        val teile = gruppen.entries
            .sortedBy { it.key.second.ordinal }
            .map { (key, anzahl) -> teil(key.second, anzahl, key.first) }
        val satz = aufzaehlung(teile)
        return "Während der Ruhezeit: $satz${if (satz.last() in ".!?") "" else "."}"
    }

    /** Wird in der Ruhezeit gemerkt und danach zusammengefasst */
    fun zaehltInRuhezeit(art: KiDeutung.Art): Boolean = when (art) {
        KiDeutung.Art.FREIGABE, KiDeutung.Art.RUECKFRAGE, KiDeutung.Art.ERINNERUNG -> true
        KiDeutung.Art.NACHRICHT, KiDeutung.Art.FERTIG, KiDeutung.Art.HINWEIS -> false
    }

    /** Soll gongen: Schalter „nur bei Rückfragen und Freigaben“ aus, oder mindestens eine Art ist wichtig. */
    fun mitGong(gongNurWichtig: Boolean, arten: List<KiDeutung.Art>): Boolean =
        !gongNurWichtig || arten.any { istWichtig(it) }

    /** Muss der Nutzer etwas tun? Dann gongt „Nur bei Rückfragen und Freigaben“. */
    fun istWichtig(art: KiDeutung.Art): Boolean = art == KiDeutung.Art.FREIGABE || art == KiDeutung.Art.RUECKFRAGE

    private fun teil(art: KiDeutung.Art, anzahl: Int, app: String): String {
        val einzahl = anzahl == 1
        val wort = when (art) {
            KiDeutung.Art.FREIGABE -> if (einzahl) "eine Freigabe" else "${zahl(anzahl)} Freigaben"
            KiDeutung.Art.FERTIG -> if (einzahl) "eine Fertigmeldung" else "${zahl(anzahl)} Fertigmeldungen"
            KiDeutung.Art.RUECKFRAGE -> if (einzahl) "eine Rückfrage" else "${zahl(anzahl)} Rückfragen"
            KiDeutung.Art.HINWEIS -> if (einzahl) "ein Hinweis" else "${zahl(anzahl)} Hinweise"
            KiDeutung.Art.ERINNERUNG -> if (einzahl) "eine Erinnerung" else "${zahl(anzahl)} Erinnerungen"
            KiDeutung.Art.NACHRICHT -> if (einzahl) "eine Nachricht" else "${zahl(anzahl)} Nachrichten"
        }
        return "$wort von $app"
    }

    private val ZAHLEN = listOf(
        "null", "eine", "zwei", "drei", "vier", "fünf", "sechs", "sieben", "acht", "neun", "zehn", "elf", "zwölf",
    )

    private fun zahl(n: Int): String = ZAHLEN.getOrNull(n) ?: n.toString()

    private fun aufzaehlung(teile: List<String>): String = when (teile.size) {
        0 -> ""
        1 -> teile[0]
        else -> teile.dropLast(1).joinToString(", ") + " und " + teile.last()
    }
}
