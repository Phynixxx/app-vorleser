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
    fun leererInhaltErgibtNurHinweis() {
        assertEquals(
            "Neue Nachricht von WhatsApp: Mama.",
            Ansage.build("WhatsApp", "Mama", null, readContent = true),
        )
    }
}
