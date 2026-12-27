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
            "Drei neue Benachrichtigungen: eine Rückfrage von Claude, eine Erinnerung von YAZIO und ein Hinweis von Claude.",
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
    fun freigabeUndFertigWerdenGezaehltUndSortiert() {
        val eintraege = listOf(
            Sammelansage.Eintrag("Claude", KiDeutung.Art.HINWEIS, "x"),
            Sammelansage.Eintrag("Claude", KiDeutung.Art.FERTIG, "x"),
            Sammelansage.Eintrag("Claude", KiDeutung.Art.FERTIG, "x"),
            Sammelansage.Eintrag("Claude", KiDeutung.Art.RUECKFRAGE, "x"),
            Sammelansage.Eintrag("Claude", KiDeutung.Art.FREIGABE, "x"),
            Sammelansage.Eintrag("Claude", KiDeutung.Art.FREIGABE, "x"),
        )
        assertEquals(
            "Sechs neue Benachrichtigungen: zwei Freigaben von Claude, eine Rückfrage von Claude, " +
                "zwei Fertigmeldungen von Claude und ein Hinweis von Claude.",
            Sammelansage.build(eintraege),
        )
        assertEquals(
            "Zwei neue Benachrichtigungen: eine Freigabe von Claude und eine Fertigmeldung von Claude.",
            Sammelansage.build(eintraege.filter { it.art == KiDeutung.Art.FERTIG }.take(1) + eintraege[4]),
        )
    }

    @Test
    fun sammelansageLaesstLeermeldungenWeg() {
        val leer = Sammelansage.Eintrag("Claude", KiDeutung.Art.LEERLAUF, "x")
        val frage = Sammelansage.Eintrag("Claude", KiDeutung.Art.RUECKFRAGE, "Claude hat eine Rückfrage.")
        assertEquals("", Sammelansage.build(listOf(leer)))
        assertEquals("", Sammelansage.build(listOf(leer, leer), mitInhalt = true))
        assertEquals("Claude hat eine Rückfrage.", Sammelansage.build(listOf(leer, frage, leer)))
        assertEquals(
            "Zwei neue Benachrichtigungen: zwei Rückfragen von Claude.",
            Sammelansage.build(listOf(frage, leer, frage)),
        )
    }

    @Test
    fun wichtigIstNurFreigabeUndRueckfrage() {
        assertTrue(Sammelansage.istWichtig(KiDeutung.Art.FREIGABE))
        assertTrue(Sammelansage.istWichtig(KiDeutung.Art.RUECKFRAGE))
        assertFalse(Sammelansage.istWichtig(KiDeutung.Art.FERTIG))
        assertFalse(Sammelansage.istWichtig(KiDeutung.Art.ERINNERUNG))
    }

    @Test
    fun festeSaetzeFuerClaudeOhneInhalt() {
        val c = Prefs.CLAUDE_PACKAGE
        assertEquals("Claude braucht deine Freigabe.", Ansage.fromKi(c, KiDeutung.Art.FREIGABE, "x", false))
        assertEquals("Claude hat eine Rückfrage.", Ansage.fromKi(c, KiDeutung.Art.RUECKFRAGE, "x", false))
        assertEquals("Claude ist fertig.", Ansage.fromKi(c, KiDeutung.Art.FERTIG, "x", false))
        assertEquals("Hinweis von Claude.", Ansage.fromKi(c, KiDeutung.Art.HINWEIS, "x", false))
        assertEquals("Hinweis von Claude.", Ansage.fromKi(c, KiDeutung.Art.NACHRICHT, "x", false))
        assertEquals("KI-Satz", Ansage.fromKi(c, KiDeutung.Art.FERTIG, "KI-Satz", true))
    }

    @Test
    fun artFuerNormalisiertFreigabeUndFertig() {
        val c = Prefs.CLAUDE_PACKAGE
        assertEquals(KiDeutung.Art.FREIGABE, Ansage.artFuer(c, KiDeutung.Art.FREIGABE, false))
        assertEquals(KiDeutung.Art.FERTIG, Ansage.artFuer(c, KiDeutung.Art.FERTIG, false))
        assertEquals(KiDeutung.Art.HINWEIS, Ansage.artFuer(c, KiDeutung.Art.ERINNERUNG, false))
        assertEquals(KiDeutung.Art.FREIGABE, Ansage.artFuer(c, KiDeutung.Art.FREIGABE, true))
        assertEquals(KiDeutung.Art.RUECKFRAGE, Ansage.artFuer("com.whatsapp", KiDeutung.Art.FREIGABE, false))
        assertEquals(KiDeutung.Art.HINWEIS, Ansage.artFuer("com.whatsapp", KiDeutung.Art.FERTIG, true))
    }

    @Test
    fun eintragOhneQuelleHatStandardwert() {
        assertEquals("", Sammelansage.Eintrag("Claude", KiDeutung.Art.HINWEIS, "x").quelle)
    }

    @Test
    fun fragezeichenOrtNenntTextOderTitel() {
        val c = Prefs.CLAUDE_PACKAGE
        assertEquals("Text", Ansage.fragezeichenOrt("Chat", "Soll ich? Ich warte.", c))
        assertNull(Ansage.fragezeichenOrt("Weitermachen?", "Neue Antwort.", c))
        assertEquals("Titel", Ansage.fragezeichenOrt("Weitermachen?", "Neue Antwort.", "com.example"))
        assertNull(Ansage.fragezeichenOrt("Was? Ein Titel", "Neue Antwort.", "com.example"))
        // Links werden vorher entfernt, ihr Fragezeichen zählt nicht
        assertNull(Ansage.fragezeichenOrt("Chat", "Siehe https://example.com/a?b=1", c))
    }

    @Test
    fun claudeTitelMitFragezeichenIstKeineRueckfrage() {
        val c = Prefs.CLAUDE_PACKAGE
        val titel = "Soll ich das bauen?"
        val text = "Ist so beauftragt. Von dir brauche ich gerade nichts weiter."
        assertEquals(KiDeutung.Art.HINWEIS, Ansage.artOhneKi(titel, text, false, c))
        assertEquals(KiDeutung.Art.RUECKFRAGE, Ansage.artOhneKi(titel, text, false, "com.example"))
        assertEquals(KiDeutung.Art.RUECKFRAGE, Ansage.artOhneKi("Chat", "Soll ich das bauen?", false, c))
        assertEquals(
            "Neue Nachricht von Claude: Soll ich das bauen?. $text",
            Ansage.build("Claude", titel, text, true, art = KiDeutung.Art.HINWEIS),
        )
    }

    @Test
    fun fehlerKurzOhneFehlermeldung() {
        assertEquals("HTTP 429", KiDeutung.fehlerKurz(KiDeutung.HttpFehler(429, "geheim")))
        assertEquals("LeereAntwort", KiDeutung.fehlerKurz(KiDeutung.LeereAntwort()))
        assertEquals("UnknownHostException", KiDeutung.fehlerKurz(java.net.UnknownHostException("host")))
        val anonym = object : RuntimeException() {}
        assertEquals(anonym.javaClass.name, KiDeutung.fehlerKurz(anonym))
    }

    @Test
    fun artOhneKiBeiClaude() {
        val c = Prefs.CLAUDE_PACKAGE
        assertEquals(KiDeutung.Art.FREIGABE, Ansage.artOhneKi("Chat", "Claude needs your permission to run Bash", false, c))
        assertEquals(KiDeutung.Art.FREIGABE, Ansage.artOhneKi("Chat", "Darf ich das ändern? Bitte freigeben.", false, c))
        for (wort in listOf("Genehmigung", "Zustimmung", "erlaubt", "Freigabe nötig", "please allow", "approval needed")) {
            assertEquals(wort, KiDeutung.Art.FREIGABE, Ansage.artOhneKi("Chat", wort, false, c))
        }
        assertEquals(KiDeutung.Art.RUECKFRAGE, Ansage.artOhneKi("Chat", "Soll ich weitermachen?", false, c))
        assertEquals(KiDeutung.Art.FERTIG, Ansage.artOhneKi("Chat", "Aufgabe erledigt.", false, c))
        assertEquals(KiDeutung.Art.FERTIG, Ansage.artOhneKi("Chat", "Build finished", false, c))
        assertEquals(KiDeutung.Art.RUECKFRAGE, Ansage.artOhneKi("Chat", "Fertig, soll ich pushen?", false, c))
        assertEquals(KiDeutung.Art.HINWEIS, Ansage.artOhneKi("Chat", "Neue Antwort.", false, c))
        // Titel zählt nicht, englische Wörter nur ganz, Verneinung
        assertEquals(KiDeutung.Art.HINWEIS, Ansage.artOhneKi("Freigabe-Logik", "Neue Antwort.", false, c))
        for (wort in listOf("it allows this", "approved already", "two permissions")) {
            assertEquals(wort, KiDeutung.Art.HINWEIS, Ansage.artOhneKi("Chat", wort, false, c))
        }
        for (wort in listOf("noch nicht fertig", "nicht ganz fertig", "kein Build abgeschlossen", "it is not done", "it isn't done", "isn’t done")) {
            assertEquals(wort, KiDeutung.Art.HINWEIS, Ansage.artOhneKi("Chat", wort, false, c))
        }
        assertEquals(KiDeutung.Art.FERTIG, Ansage.artOhneKi("Chat", "Es ist nicht schlimm, alles fertig", false, c))
        assertEquals(KiDeutung.Art.FERTIG, Ansage.artOhneKi("Chat", "Task completed", false, c))
        assertEquals(KiDeutung.Art.HINWEIS, Ansage.artOhneKi("Chat", "Task completely open", false, c))
        // Stichwort nur am Wortanfang
        assertEquals(KiDeutung.Art.HINWEIS, Ansage.artOhneKi("Chat", "Unfertig, überallow", false, c))
        // andere Apps unverändert
        assertEquals(KiDeutung.Art.HINWEIS, Ansage.artOhneKi("Build", "Permission fertig", false, "com.example"))
    }

    @Test
    fun themaEntscheidung() {
        val c = Prefs.CLAUDE_PACKAGE
        // KI benutzt: nur ihr Thema, leer bleibt leer (kein Rückfall auf den Titel)
        assertEquals("Migration", Ansage.thema(c, false, true, true, "Migration", "Chat", "Claude"))
        assertNull(Ansage.thema(c, false, true, true, "", "Chat", "Claude"))
        assertNull(Ansage.thema(c, false, true, true, null, "Chat", "Claude"))
        // KI nicht benutzt: Titel
        assertEquals("Chat Titel", Ansage.thema(c, false, true, false, null, "Chat Titel", "Claude"))
        assertNull(Ansage.thema(c, false, true, false, null, "Claude", "Claude"))
        // Schalter aus, Inhalt an, andere App
        assertNull(Ansage.thema(c, false, false, false, null, "Chat", "Claude"))
        assertNull(Ansage.thema(c, true, true, false, null, "Chat", "Claude"))
        assertNull(Ansage.thema("com.whatsapp", false, true, false, null, "Chat", "WhatsApp"))
    }

    @Test
    fun gongEntscheidung() {
        val alle = KiDeutung.Art.entries
        assertTrue(Sammelansage.mitGong(false, listOf(KiDeutung.Art.HINWEIS)))
        assertTrue(Sammelansage.mitGong(false, emptyList()))
        assertFalse(Sammelansage.mitGong(true, listOf(KiDeutung.Art.FERTIG, KiDeutung.Art.ERINNERUNG)))
        assertTrue(Sammelansage.mitGong(true, listOf(KiDeutung.Art.FERTIG, KiDeutung.Art.FREIGABE)))
        assertTrue(Sammelansage.mitGong(true, listOf(KiDeutung.Art.RUECKFRAGE)))
        assertEquals(2, alle.count { Sammelansage.istWichtig(it) })
    }

    @Test
    fun fallbackMitInhaltNenntFreigabeUndFertig() {
        assertEquals(
            "Claude braucht deine Freigabe: Chat. Bash erlauben?",
            Ansage.build("Claude", "Chat", "Bash erlauben?", true, art = KiDeutung.Art.FREIGABE),
        )
        assertEquals(
            "Claude ist fertig: Chat. Alles erledigt.",
            Ansage.build("Claude", "Chat", "Alles erledigt.", true, art = KiDeutung.Art.FERTIG),
        )
    }

    @Test
    fun claudeOhneInhaltFallbackSatzUndThema() {
        assertEquals("Claude hat eine Rückfrage, Thema App-Vorleser.", Ansage.mitThema("Claude hat eine Rückfrage.", "App-Vorleser"))
        assertEquals("Claude ist fertig.", Ansage.mitThema("Claude ist fertig.", null))
        assertEquals("Claude ist fertig.", Ansage.mitThema("Claude ist fertig.", " "))
    }

    @Test
    fun themaAusTitelKuerztUndBereinigt() {
        assertEquals("App-Vorleser", Ansage.themaAusTitel("App-Vorleser", "Claude"))
        assertEquals("eins zwei drei vier", Ansage.themaAusTitel("eins zwei drei vier fünf sechs", "Claude"))
        assertEquals("Migration vorbereiten", Ansage.themaAusTitel("**Migration** _vorbereiten_", "Claude"))
        assertNull(Ansage.themaAusTitel("https://example.com/x", "Claude"))
        // höchstens 40 Zeichen, nur ganze Wörter
        assertEquals("Donaudampfschifffahrt Gesellschaft", Ansage.themaAusTitel("Donaudampfschifffahrt Gesellschaft Kapitaenspatent Verwaltung", "Claude"))
        assertEquals(40, Ansage.themaAusTitel("a".repeat(60), "Claude")?.length)
        assertNull(Ansage.themaAusTitel("Claude", "Claude"))
        assertNull(Ansage.themaAusTitel("  ", "Claude"))
        assertNull(Ansage.themaAusTitel(null, "Claude"))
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
