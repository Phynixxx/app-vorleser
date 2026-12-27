package de.yorrick.appvorleser

/**
 * Fasst mehrere Benachrichtigungen, die kurz hintereinander kommen, zu einer Ansage zusammen,
 * zum Beispiel „Drei neue Benachrichtigungen: eine Rückfrage von Claude und zwei Nachrichten von WhatsApp.“
 */
object Sammelansage {

    /** [gesichert]: Die KI meldete eine Leermeldung, die Sicherung hat die Art geändert (Vermerk im Verlauf). */
    data class Eintrag(
        val appName: String,
        val art: KiDeutung.Art,
        val ansage: String,
        val claude: Boolean = false,
        val gesichert: Boolean = false,
        /** Woher die Deutung stammt, nur für den Verlauf, nie mit Titel oder Text. */
        val quelle: String = "",
    )

    /**
     * @param mitInhalt true, wenn „Inhalt mit vorlesen“ an ist: dann folgen auf den Sammelsatz die einzelnen Ansagen
     */
    fun build(alle: List<Eintrag>, mitInhalt: Boolean = false): String {
        // Leermeldungen werden nie gesprochen und nicht mitgezählt
        val eintraege = alle.filterNot { it.art == KiDeutung.Art.LEERLAUF }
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
     * Es zählen Freigaben, Rückfragen und Erinnerungen, bei Claude auch Fertigmeldungen. [Eintrag.ansage] wird nicht
     * gebraucht. Ohne zählende Einträge null.
     */
    fun ruhezeit(eintraege: List<Eintrag>): String? = ruhezeitSatz("Während der Ruhezeit", eintraege)

    /** Zusatz hinter dem Morgenbericht: nur die anderen Apps, denn Claude steckt schon im Bericht. */
    fun ausserdem(eintraege: List<Eintrag>): String? = ruhezeitSatz("Außerdem", eintraege.filterNot { it.claude })

    /**
     * Sicherung für den Morgenbericht: Wartet Claude mit einer Freigabe oder Rückfrage und [bericht] nennt diese Art nicht,
     * kommt dieser Satz dazu. Beide Arten werden einzeln geprüft. Fehlt nichts, null.
     */
    fun offen(bericht: String, eintraege: List<Eintrag>): String? {
        val fehlend = listOf(KiDeutung.Art.FREIGABE to "Freigabe", KiDeutung.Art.RUECKFRAGE to "Rückfrage")
            .filterNot { (_, wort) -> bericht.contains(wort, ignoreCase = true) }
            .map { (art, _) -> art to eintraege.count { it.claude && it.art == art } }
            .filter { (_, anzahl) -> anzahl > 0 }
        if (fehlend.isEmpty()) return null
        val teile = fehlend.map { (art, anzahl) -> teil(art, anzahl, "Claude").removeSuffix(" von Claude") }
        val einzahl = fehlend.sumOf { it.second } == 1
        return "Offen ${if (einzahl) "ist" else "sind"} noch ${aufzaehlung(teile)} von Claude."
    }

    private fun ruhezeitSatz(anfang: String, eintraege: List<Eintrag>): String? {
        val zaehlend = eintraege.filter { zaehltInRuhezeit(it.art, it.claude) }
        if (zaehlend.isEmpty()) return null
        val gruppen = LinkedHashMap<Pair<String, KiDeutung.Art>, Int>()
        for (eintrag in zaehlend) {
            val key = eintrag.appName to eintrag.art
            gruppen[key] = (gruppen[key] ?: 0) + 1
        }
        val teile = gruppen.entries
            .sortedBy { RUHEZEIT_REIHENFOLGE.indexOf(it.key.second) }
            .map { (key, anzahl) -> teil(key.second, anzahl, key.first) }
        val satz = aufzaehlung(teile)
        return "$anfang: $satz${if (satz.last() in ".!?") "" else "."}"
    }

    /** Fertigmeldungen (nur Claude) stehen nach der Ruhezeit vor den Erinnerungen */
    private val RUHEZEIT_REIHENFOLGE = listOf(
        KiDeutung.Art.FREIGABE, KiDeutung.Art.RUECKFRAGE, KiDeutung.Art.FERTIG, KiDeutung.Art.ERINNERUNG,
    )

    /** Wird in der Ruhezeit gemerkt und danach zusammengefasst. Fertigmeldungen zählen nur bei Claude. */
    fun zaehltInRuhezeit(art: KiDeutung.Art, claude: Boolean): Boolean = when (art) {
        KiDeutung.Art.FREIGABE, KiDeutung.Art.RUECKFRAGE, KiDeutung.Art.ERINNERUNG -> true
        KiDeutung.Art.FERTIG -> claude
        KiDeutung.Art.NACHRICHT, KiDeutung.Art.HINWEIS, KiDeutung.Art.LEERLAUF -> false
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
            KiDeutung.Art.LEERLAUF -> if (einzahl) "eine Leermeldung" else "${zahl(anzahl)} Leermeldungen"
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
