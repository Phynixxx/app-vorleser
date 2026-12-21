package de.yorrick.appvorleser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RegelnUndSammelansageTest {

    // Regeln

    @Test
    fun wasserErinnerungWirdOhneKiErkannt() {
        val treffer = Regeln.finde(
            "YAZIO", "com.yazio.android", "Zeit für ein Glas Wasser", "Du hast heute 2 von 8 Gläsern getrunken.",
            isMessage = false, isReminder = false,
        )
        assertEquals(KiDeutung.Art.ERINNERUNG, treffer?.art)
        assertEquals("Denk dran, etwas zu trinken.", treffer?.ansage)
    }

    @Test
    fun chatNachrichtenSindVonRegelnAusgenommen() {
        assertNull(Regeln.finde("WhatsApp", "com.whatsapp", "Mama", "Wollen wir heute was trinken gehen?", true, false))
    }

    @Test
    fun claudeIstVonRegelnAusgenommen() {
        assertNull(Regeln.finde("Claude", Prefs.CLAUDE_PACKAGE, "Wasser", "Soll ich die Tabelle anlegen?", false, true))
    }

    @Test
    fun ohneStichwortGibtEsKeinenTreffer() {
        assertNull(Regeln.finde("Yazio", "com.yazio.android", "Neuer Rekord", "Du warst 5 Tage am Stück dabei.", false, false))
    }

    @Test
    fun mailsUndTermineAndererAppsSindAusgenommen() {
        assertNull(Regeln.finde("Gmail", "com.google.android.gm", "Mittagessen morgen?", "Hast du Zeit?", false, false))
    }

    @Test
    fun stichwortNurAmWortanfang() {
        assertNull(Regeln.finde("Wetter", "com.example.wetter", "Hochwasserwarnung", "Pegel steigt.", false, true))
        assertEquals(
            KiDeutung.Art.ERINNERUNG,
            Regeln.finde("Wecker", "com.example.erinnerung", "Erinnerung", "Wasser trinken", false, true)?.art,
        )
    }

    @Test
    fun keinQuelltextEnthaeltInlineFlagU() {
        // ICU auf Android kennt (?U) nicht, die JVM schon: nur der Quelltext verrät es in den Unit-Tests
        val muster = Regex("""\(\?[A-Za-z-]*U""")
        val treffer = java.io.File("src/main/java").walkTopDown()
            .filter { it.extension == "kt" && muster.containsMatchIn(it.readText()) }
            .map { it.name }.toList()
        assertTrue("Inline-Flag U in $treffer", treffer.isEmpty())
    }

    // Ruhezeit

    @Test
    fun ruhezeitUeberMitternacht() {
        val von = 22 * 60
        val bis = 7 * 60
        assertTrue(Ruhezeit.aktiv(23 * 60, von, bis))
        assertTrue(Ruhezeit.aktiv(3 * 60, von, bis))
        assertFalse(Ruhezeit.aktiv(7 * 60, von, bis))
        assertFalse(Ruhezeit.aktiv(12 * 60, von, bis))
        assertTrue(Ruhezeit.aktiv(22 * 60, von, bis))
    }

    @Test
    fun ruhezeitAmTag() {
        assertTrue(Ruhezeit.aktiv(13 * 60, 12 * 60, 14 * 60))
        assertFalse(Ruhezeit.aktiv(14 * 60, 12 * 60, 14 * 60))
    }

    @Test
    fun gleicheZeitenBedeutenKeineRuhezeit() {
        assertFalse(Ruhezeit.aktiv(8 * 60, 8 * 60, 8 * 60))
    }

    @Test
    fun zeitWirdZweistelligFormatiert() {
        assertEquals("07:05", Ruhezeit.format(7 * 60 + 5))
    }

    // Sammelansage

    @Test
    fun einzelneAnsageBleibtUnveraendert() {
        val eintrag = Sammelansage.Eintrag("Claude", KiDeutung.Art.RUECKFRAGE, "Claude hat eine Rückfrage.")
        assertEquals("Claude hat eine Rückfrage.", Sammelansage.build(listOf(eintrag)))
    }

    @Test
    fun mehrereWerdenZusammengefasstRueckfragenZuerst() {
        val eintraege = listOf(
            Sammelansage.Eintrag("WhatsApp", KiDeutung.Art.NACHRICHT, "x"),
            Sammelansage.Eintrag("Claude", KiDeutung.Art.RUECKFRAGE, "x"),
            Sammelansage.Eintrag("WhatsApp", KiDeutung.Art.NACHRICHT, "x"),
        )
        assertEquals(
            "Drei neue Benachrichtigungen: eine Rückfrage von Claude und zwei Nachrichten von WhatsApp.",
            Sammelansage.build(eintraege),
        )
    }

    @Test
    fun dreiGruppenMitKommaUndUnd() {
        val eintraege = listOf(
            Sammelansage.Eintrag("Claude", KiDeutung.Art.HINWEIS, "x"),
            Sammelansage.Eintrag("YAZIO", KiDeutung.Art.ERINNERUNG, "x"),
            Sammelansage.Eintrag("Claude", KiDeutung.Art.RUECKFRAGE, "x"),
        )
        assertEquals(
            "Drei neue Benachrichtigungen: eine Rückfrage von Claude, ein Hinweis von Claude und eine Erinnerung von YAZIO.",
            Sammelansage.build(eintraege),
        )
    }

    @Test
    fun sammelansageMitInhaltHaengtEinzelneAnsagenAn() {
        val eintraege = listOf(
            Sammelansage.Eintrag("YAZIO", KiDeutung.Art.ERINNERUNG, "Denk dran, etwas zu trinken."),
            Sammelansage.Eintrag("Claude", KiDeutung.Art.RUECKFRAGE, "Claude fragt, ob die Migration laufen soll"),
        )
        assertEquals(
            "Zwei neue Benachrichtigungen: eine Rückfrage von Claude und eine Erinnerung von YAZIO. " +
                "Claude fragt, ob die Migration laufen soll. Denk dran, etwas zu trinken.",
            Sammelansage.build(eintraege, mitInhalt = true),
        )
    }

    @Test
    fun claudeOhneInhaltIstNurRueckfrageOderHinweis() {
        assertEquals(KiDeutung.Art.HINWEIS, Ansage.artFuer(Prefs.CLAUDE_PACKAGE, KiDeutung.Art.NACHRICHT, false))
        assertEquals(KiDeutung.Art.RUECKFRAGE, Ansage.artFuer(Prefs.CLAUDE_PACKAGE, KiDeutung.Art.RUECKFRAGE, false))
        assertEquals(KiDeutung.Art.NACHRICHT, Ansage.artFuer(Prefs.CLAUDE_PACKAGE, KiDeutung.Art.NACHRICHT, true))
        assertEquals(KiDeutung.Art.NACHRICHT, Ansage.artFuer("com.whatsapp", KiDeutung.Art.NACHRICHT, false))
    }

    @Test
    fun artOhneKi() {
        assertEquals(KiDeutung.Art.RUECKFRAGE, Ansage.artOhneKi("Chat", "Soll ich weitermachen?", false))
        assertEquals(KiDeutung.Art.NACHRICHT, Ansage.artOhneKi("Mama", "Bin gleich da.", true))
        assertEquals(KiDeutung.Art.HINWEIS, Ansage.artOhneKi("Build", "Fertig.", false))
    }
}
