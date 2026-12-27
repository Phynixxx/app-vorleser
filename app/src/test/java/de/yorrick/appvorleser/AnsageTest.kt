package de.yorrick.appvorleser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnsageTest {

    @Test
    fun frageWirdAlsRueckfrageAngesagt() {
        assertEquals(
            "Claude hat eine Rückfrage: Testchat.",
            Ansage.build("Claude", "Testchat", "Soll ich weitermachen?", readContent = false),
        )
    }

    @Test
    fun ohneFrageKommtNeueNachricht() {
        assertEquals(
            "Neue Nachricht von Claude: Testchat.",
            Ansage.build("Claude", "Testchat", "Fertig.", readContent = false),
        )
    }

    @Test
    fun titelGleichAppNameWirdNichtWiederholt() {
        assertEquals(
            "Neue Nachricht von Claude.",
            Ansage.build("Claude", "Claude", "Fertig.", readContent = false),
        )
    }

    @Test
    fun inhaltWirdNurMitSchalterVorgelesen() {
        assertEquals(
            "Neue Nachricht von Claude: Chat. Alles erledigt.",
            Ansage.build("Claude", "Chat", "Alles erledigt.", readContent = true),
        )
    }

    @Test
    fun markdownUndLinksWerdenBereinigt() {
        assertEquals(
            "Neue Nachricht von Claude: Chat. Siehe Link fett.",
            Ansage.build("Claude", "Chat", "Siehe https://example.com **fett**.", readContent = true),
        )
    }

    @Test
    fun langerInhaltWirdGekuerzt() {
        val lang = "wort ".repeat(100).trim()
        val result = Ansage.build("Claude", "Chat", lang, readContent = true)
        assertTrue(result.endsWith("und so weiter."))
        assertTrue(result.length < 340)
    }

    @Test
    fun claudeOhneInhaltNenntNurDieArt() {
        assertEquals(
            "Claude hat eine Rückfrage.",
            Ansage.build(
                "Claude", "Time Tracker", "Soll ich weitermachen?", readContent = false,
                hideTitle = Ansage.hideTitleFor(Prefs.CLAUDE_PACKAGE, false),
            ),
        )
    }

    @Test
    fun kiErgebnisBeiClaudeOhneInhaltIstNurRueckfrageOderHinweis() {
        assertEquals(
            "Claude hat eine Rückfrage.",
            Ansage.fromKi(Prefs.CLAUDE_PACKAGE, KiDeutung.Art.RUECKFRAGE, "Claude fragt, ob die Migration laufen soll.", false),
        )
        assertEquals(
            "Hinweis von Claude.",
            Ansage.fromKi(Prefs.CLAUDE_PACKAGE, KiDeutung.Art.HINWEIS, "Claude ist mit dem Build fertig.", false),
        )
    }

    @Test
    fun kiErgebnisAndererAppsBleibtErhalten() {
        assertEquals(
            "Denk dran, etwas zu trinken.",
            Ansage.fromKi("com.yazio.android", KiDeutung.Art.ERINNERUNG, "Denk dran, etwas zu trinken.", false),
        )
    }

    @Test
    fun ohneKiBleibtNieEineMeldungStumm() {
        val texte = listOf(
            "Nichts für dich zu tun, der nächste Check ist um 22:30.",
            "Nichts zu tun für dich.", "Es gibt nichts zu tun.", "Nichts zu tun.",
            "Nichts Neues.", "Alles ruhig.", "Keine Änderungen seit eben.", "Keine neuen Meldungen.",
            "Nächste Prüfung um 8 Uhr.", "Nächster Kontrollgang in einer Stunde.",
            "Nothing to do.", "Nothing for you to do.", "Nothing new.", "No changes.", "Next check at 10:30 pm.",
            "Erledigt, nichts für dich zu tun.", "Kontrollgang erledigt, nichts zu tun.",
        )
        for (text in texte) {
            val art = Ansage.artOhneKi("Chat", text, false, Prefs.CLAUDE_PACKAGE)
            assertTrue(text, art != KiDeutung.Art.LEERLAUF)
            assertEquals(text, KiDeutung.Art.HINWEIS, Ansage.artOhneKi("Chat", text, false, "com.example"))
        }
    }

    @Test
    fun nichtsZuTunIstOhneKiNurEinHinweis() {
        val c = Prefs.CLAUDE_PACKAGE
        for (text in listOf(
            "Kontrollgang erledigt, nichts für dich zu tun.",
            "Nichts für dich zu tun, nächster Check um 22:30.",
            "Alles ruhig im Log. Sag Bescheid, ob ich deployen soll.",
            "Bitte merge noch PR #12, ansonsten gibt es nichts für dich zu tun.",
            "Gib mir kurz dein Okay für den Merge, sonst nichts für dich zu tun.",
        )) {
            assertEquals(text, KiDeutung.Art.HINWEIS, Ansage.artOhneKi("Chat", text, false, c))
        }
        for (text in listOf(
            "Build fertig, nächster Check um 22:30.",
            "Fertig. Der Absturz hatte nichts zu tun mit deinem Code.",
        )) {
            assertEquals(text, KiDeutung.Art.FERTIG, Ansage.artOhneKi("Chat", text, false, c))
        }
    }

    @Test
    fun rueckfrageUndFreigabeGehenOhneKiVor() {
        val c = Prefs.CLAUDE_PACKAGE
        assertEquals(KiDeutung.Art.RUECKFRAGE, Ansage.artOhneKi("Chat", "Noch nichts zu tun, aber soll ich aufräumen?", false, c))
        assertEquals(KiDeutung.Art.FREIGABE, Ansage.artOhneKi("Chat", "Nichts Neues, ich brauche nur deine Freigabe.", false, c))
        assertEquals(KiDeutung.Art.FERTIG, Ansage.artOhneKi("Chat", "Build ist fertig, alle Tests grün", false, c))
    }

    @Test
    fun grenzfaelleOhneKi() {
        val c = Prefs.CLAUDE_PACKAGE
        fun art(text: String) = Ansage.artOhneKi("Chat", text, false, c)
        assertEquals(KiDeutung.Art.FERTIG, art("Fertig. Der Absturz hatte nichts zu tun mit deinem Code."))
        assertEquals(KiDeutung.Art.HINWEIS, art("Ich habe leider nichts für dich gefunden."))
        assertEquals(KiDeutung.Art.HINWEIS, art("Ich habe keine Änderungen gemacht. Du musst den Schlüssel neu setzen."))
    }

    @Test
    fun leermeldungMitFreigabeWortWirdFreigabe() {
        val leer = KiDeutung.Art.LEERLAUF
        assertEquals(
            KiDeutung.Art.FREIGABE,
            Ansage.rueckfrageSichern(leer, "Chat", "Nichts zu tun – PR #12 wartet noch auf dein Approve."),
        )
        assertEquals(leer, Ansage.rueckfrageSichern(leer, "Chat", "Keine offenen Freigaben, nichts für dich zu tun."))
    }

    @Test
    fun sicherungErkenntOffeneFreigaben() {
        for (text in listOf(
            "Keine Fehler. Freigabe für den Deploy steht noch aus.",
            "No issues. Approve the PR when ready.",
            "Kein Befund. Genehmige bitte den Deploy.",
            "Nichts zu tun – PR #12 wartet noch auf dein Approve.",
        )) {
            assertEquals(text, KiDeutung.Art.FREIGABE, Ansage.rueckfrageSichern(KiDeutung.Art.LEERLAUF, "Chat", text))
        }
    }

    @Test
    fun sicherungErkenntNochOffeneUndDoppeltVerneinteFreigaben() {
        for (text in listOf(
            "Noch keine Freigabe für PR #12, nächster Check um 15:00.",
            "Still no approval on PR #12, next check at 14:00.",
            "Kein Fehler, Freigabe steht aus.",
            "Keine Fehler – Freigabe für den Deploy steht aus.",
            "No rush, approve when ready.",
            "Das geht nicht ohne Freigabe.",
            "Bisher keine Freigabe für PR #12, nächster Check um 15:00.",
            "Weiterhin keine Freigabe für PR #12, nächster Check um 15:00.",
            "No approval yet on PR #12, next check at 14:00.",
            "Keine Fehler - Freigabe für den Deploy steht aus.",
            "No rush - approve when ready.",
        )) {
            assertEquals(text, KiDeutung.Art.FREIGABE, Ansage.rueckfrageSichern(KiDeutung.Art.LEERLAUF, "Chat", text))
        }
    }

    @Test
    fun sicherungLaesstErledigteOderVerneinteFreigabenStill() {
        for (text in listOf(
            "Nichts für dich zu tun. Alle PRs sind genehmigt.",
            "Berechtigungen ok, nichts für dich zu tun.",
            "Keinerlei Freigaben offen, nächster Check um 23:30.",
            "You don't need to approve anything, nothing to do.",
            "Keine offenen Freigaben, nichts für dich zu tun.",
            "Keine Freigabe nötig, nichts für dich zu tun.",
            "No approval needed, nothing to do.",
        )) {
            assertEquals(text, KiDeutung.Art.LEERLAUF, Ansage.rueckfrageSichern(KiDeutung.Art.LEERLAUF, "Chat", text))
        }
    }

    @Test
    fun ohneIstKeineVerneinung() {
        val text = "Ich kann ohne deine Freigabe nicht weiter."
        assertEquals(KiDeutung.Art.FREIGABE, Ansage.rueckfrageSichern(KiDeutung.Art.LEERLAUF, "Chat", text))
        assertEquals(KiDeutung.Art.FREIGABE, Ansage.artOhneKi("Chat", text, false, Prefs.CLAUDE_PACKAGE))
    }

    @Test
    fun verneinungEndetAmSatzzeichen() {
        val c = Prefs.CLAUDE_PACKAGE
        assertEquals(KiDeutung.Art.FERTIG, Ansage.artOhneKi("Chat", "Kein Fehler. Fertig.", false, c))
        assertEquals(KiDeutung.Art.HINWEIS, Ansage.artOhneKi("Chat", "noch nicht fertig", false, c))
        // Ohne KI zählt jedes Freigabe-Wort, eine verlorene Freigabe wäre schlimmer als eine falsche
        assertEquals(
            KiDeutung.Art.FREIGABE,
            Ansage.artOhneKi("Chat", "Keine offenen Freigaben, nichts für dich zu tun.", false, c),
        )
    }

    @Test
    fun leermeldungMitFrageWirdRueckfrage() {
        val leer = KiDeutung.Art.LEERLAUF
        assertEquals(KiDeutung.Art.RUECKFRAGE, Ansage.rueckfrageSichern(leer, "Chat", "Nichts Neues. Soll ich aufhören?"))
        // Der Titel ist bei Claude der Chattitel und zählt nicht
        assertEquals(leer, Ansage.rueckfrageSichern(leer, "Weiter prüfen?", "Nichts Neues."))
        assertEquals(leer, Ansage.rueckfrageSichern(leer, "Chat", "Nichts zu tun."))
        assertEquals(KiDeutung.Art.HINWEIS, Ansage.rueckfrageSichern(KiDeutung.Art.HINWEIS, "Chat", "Wirklich?"))
    }

    @Test
    fun leerlaufGibtEsNurBeiClaude() {
        for (mitInhalt in listOf(false, true)) {
            assertEquals(KiDeutung.Art.LEERLAUF, Ansage.artFuer(Prefs.CLAUDE_PACKAGE, KiDeutung.Art.LEERLAUF, mitInhalt))
            assertEquals(KiDeutung.Art.HINWEIS, Ansage.artFuer("com.whatsapp", KiDeutung.Art.LEERLAUF, mitInhalt))
        }
    }

    @Test
    fun leererInhaltErgibtNurHinweis() {
        assertEquals(
            "Neue Nachricht von WhatsApp: Mama.",
            Ansage.build("WhatsApp", "Mama", null, readContent = true),
        )
    }
}
