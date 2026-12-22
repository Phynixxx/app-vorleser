package de.yorrick.appvorleser

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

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
            "Meldung um 02:05, Art: Rückfrage\nTitel: Erster\nText: Soll ich pushen?\n\n" +
                "Meldung um 07:40, Art: Fertigmeldung\nTitel: Zweiter\nText: Alles erledigt.",
            Morgenberichtspeicher.kiEingabe(eintraege, zone),
        )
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
