package de.yorrick.appvorleser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDateTime
import java.time.ZoneId
import javax.net.ssl.SSLException

class MorgenberichtTest {

    private val zone = ZoneId.of("Europe/Berlin")
    private fun ms(std: Int, min: Int) = LocalDateTime.of(2026, 12, 21, std, min).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun kiEingabeAeltesteZuerst() {
        val eintraege = listOf(
            Morgenberichtspeicher.eintrag(ms(7, 40), "Zweiter", "Alles erledigt.", KiDeutung.Art.FERTIG),
            Morgenberichtspeicher.eintrag(ms(2, 5), "Erster", "Soll ich pushen?", KiDeutung.Art.RUECKFRAGE),
        )
        assertEquals(
            """[{"zeit":"02:05","art":"Rückfrage","titel":"Erster","text":"Soll ich pushen?"},""" +
                """{"zeit":"07:40","art":"Fertigmeldung","titel":"Zweiter","text":"Alles erledigt."}]""",
            Morgenberichtspeicher.kiEingabe(eintraege, zone),
        )
    }

    @Test
    fun kiEingabeMaskiertSonderzeichen() {
        val eintrag = Morgenberichtspeicher.Eintrag(ms(2, 0), "a\"b", "c\\d\ne", KiDeutung.Art.HINWEIS)
        assertEquals(
            """[{"zeit":"02:00","art":"Hinweis","titel":"a\"b","text":"c\\d\u000ae"}]""",
            Morgenberichtspeicher.kiEingabe(listOf(eintrag), zone),
        )
    }

    @Test
    fun grussNachUhrzeit() {
        assertEquals("Guten Morgen.", Morgenberichtspeicher.gruss(10))
        assertEquals("Hallo.", Morgenberichtspeicher.gruss(11))
        assertEquals("Hallo.", Morgenberichtspeicher.gruss(16))
        assertEquals("Guten Abend.", Morgenberichtspeicher.gruss(17))
    }

    @Test
    fun berichtWirdAnDerSatzgrenzeGekuerzt() {
        assertEquals("Kurz.", Morgenberichtspeicher.kuerzen("Kurz.", 20))
        assertEquals("Eins. Zwei!", Morgenberichtspeicher.kuerzen("Eins. Zwei! Drei und vier.", 15))
        assertEquals("ohne Punkt.", Morgenberichtspeicher.kuerzen("ohne Punkt am Ende", 14))
        assertEquals(1000, Morgenberichtspeicher.kuerzen("a".repeat(1500)).length)
    }

    @Test
    fun verlaufEnthaeltNurZahlen() {
        assertEquals("1 Claude-Meldung · 3 Wörter", Morgenberichtspeicher.verlaufDetails(1, "Geheimes Projekt fertig."))
        assertEquals("2 Claude-Meldungen · 2 Wörter", Morgenberichtspeicher.verlaufDetails(2, "Guten  Morgen."))
    }

    @Test
    fun offeneRueckfragenWerdenNachgetragen() {
        fun e(art: KiDeutung.Art, claude: Boolean = true) = Sammelansage.Eintrag("Claude", art, "", claude)
        val wartend = listOf(e(KiDeutung.Art.RUECKFRAGE), e(KiDeutung.Art.FREIGABE), e(KiDeutung.Art.FERTIG))
        assertEquals(
            "Offen sind noch eine Freigabe und eine Rückfrage von Claude.",
            Sammelansage.offen("Guten Morgen. Alles erledigt.", wartend),
        )
        assertEquals(
            "Offen ist noch eine Rückfrage von Claude.",
            Sammelansage.offen("Guten Morgen.", listOf(e(KiDeutung.Art.RUECKFRAGE))),
        )
        assertEquals(
            "Offen sind noch zwei Freigaben von Claude.",
            Sammelansage.offen("Guten Morgen.", listOf(e(KiDeutung.Art.FREIGABE), e(KiDeutung.Art.FREIGABE))),
        )
        // Jede Art wird einzeln geprüft
        assertEquals("Offen ist noch eine Freigabe von Claude.", Sammelansage.offen("Es wartet eine RÜCKFRAGE.", wartend))
        assertEquals("Offen ist noch eine Rückfrage von Claude.", Sammelansage.offen("Eine Freigabe wartet.", wartend))
        assertEquals(
            "Offen sind noch eine Freigabe und zwei Rückfragen von Claude.",
            Sammelansage.offen(
                "Guten Morgen.",
                listOf(e(KiDeutung.Art.RUECKFRAGE), e(KiDeutung.Art.FREIGABE), e(KiDeutung.Art.RUECKFRAGE)),
            ),
        )
        assertNull(Sammelansage.offen("Eine Freigabe und eine Rückfrage warten.", wartend))
        assertNull(Sammelansage.offen("Zwei Freigaben warten.", listOf(e(KiDeutung.Art.FREIGABE))))
        assertNull(Sammelansage.offen("Guten Morgen.", listOf(e(KiDeutung.Art.FERTIG), e(KiDeutung.Art.RUECKFRAGE, claude = false))))
    }

    @Test
    fun nurVoruebergehendeFehlerWerdenVerschoben() {
        for (fehler in listOf(
            UnknownHostException(), SocketTimeoutException(), ConnectException(), SSLException("x"),
            KiDeutung.HttpFehler(429), KiDeutung.HttpFehler(500), KiDeutung.HttpFehler(503),
            IOException("unexpected end of stream"),
        )) {
            assertTrue(fehler.toString(), KiDeutung.voruebergehend(fehler))
        }
        for (fehler in listOf(
            KiDeutung.HttpFehler(400), KiDeutung.HttpFehler(401), KiDeutung.HttpFehler(403),
            KiDeutung.HttpFehler(404), KiDeutung.LeereAntwort(), IllegalStateException(),
        )) {
            assertFalse(fehler.toString(), KiDeutung.voruebergehend(fehler))
        }
    }

    @Test
    fun eintragWirdBereinigtUndGekuerzt() {
        val lang = Morgenberichtspeicher.eintrag(1L, "t".repeat(300), "x".repeat(2000), KiDeutung.Art.HINWEIS)
        assertEquals(200, lang.titel.length)
        assertEquals(1500, lang.text.length)
        val sauber = Morgenberichtspeicher.eintrag(1L, null, "**Fertig**:\n siehe https://example.com/x", KiDeutung.Art.FERTIG)
        assertEquals("", sauber.titel)
        assertEquals("Fertig: siehe Link", sauber.text)
    }

    @Test
    fun speicherBehaeltHoechstensDieNeuesten() {
        var liste = emptyList<Morgenberichtspeicher.Eintrag>()
        for (i in 1..31) {
            liste = Morgenberichtspeicher.mitNeuem(liste, Morgenberichtspeicher.eintrag(i.toLong(), "", "a", KiDeutung.Art.HINWEIS))
        }
        assertEquals(30, liste.size)
        assertEquals(2L, liste.first().zeit)
        assertEquals(31L, liste.last().zeit)
    }
}
