package de.yorrick.appvorleser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class RuhezeitZusammenfassungTest {

    private fun e(app: String, art: KiDeutung.Art) = Sammelansage.Eintrag(app, art, "", claude = app == "Claude")

    // Text

    @Test
    fun leereListeGibtNull() {
        assertNull(Sammelansage.ruhezeit(emptyList()))
    }

    @Test
    fun nurHinweiseUndNachrichtenGebenNull() {
        assertNull(Sammelansage.ruhezeit(listOf(e("Claude", KiDeutung.Art.HINWEIS), e("WhatsApp", KiDeutung.Art.NACHRICHT))))
    }

    @Test
    fun eineRueckfrageUndEineErinnerung() {
        val satz = Sammelansage.ruhezeit(listOf(e("YAZIO", KiDeutung.Art.ERINNERUNG), e("Claude", KiDeutung.Art.RUECKFRAGE)))
        assertEquals("Während der Ruhezeit: eine Rückfrage von Claude und eine Erinnerung von YAZIO.", satz)
    }

    @Test
    fun fertigZaehltNurBeiClaude() {
        assertTrue(Sammelansage.zaehltInRuhezeit(KiDeutung.Art.FERTIG, claude = true))
        assertFalse(Sammelansage.zaehltInRuhezeit(KiDeutung.Art.FERTIG, claude = false))
        assertFalse(Sammelansage.zaehltInRuhezeit(KiDeutung.Art.HINWEIS, claude = true))
        assertNull(Sammelansage.ruhezeit(listOf(e("Build", KiDeutung.Art.FERTIG))))
        val satz = Sammelansage.ruhezeit(
            listOf(e("YAZIO", KiDeutung.Art.ERINNERUNG), e("YAZIO", KiDeutung.Art.ERINNERUNG), e("Claude", KiDeutung.Art.FERTIG)),
        )
        assertEquals("Während der Ruhezeit: eine Fertigmeldung von Claude und zwei Erinnerungen von YAZIO.", satz)
    }

    @Test
    fun leermeldungZaehltNicht() {
        assertFalse(Sammelansage.zaehltInRuhezeit(KiDeutung.Art.LEERLAUF, claude = true))
        assertNull(Sammelansage.ruhezeit(listOf(e("Claude", KiDeutung.Art.LEERLAUF))))
    }

    @Test
    fun zusatzsatzNurFuerAndereApps() {
        val eintraege = listOf(
            e("Claude", KiDeutung.Art.FREIGABE), e("Claude", KiDeutung.Art.FERTIG),
            e("YAZIO", KiDeutung.Art.ERINNERUNG), e("YAZIO", KiDeutung.Art.ERINNERUNG),
        )
        assertEquals("Außerdem: zwei Erinnerungen von YAZIO.", Sammelansage.ausserdem(eintraege))
        assertNull(Sammelansage.ausserdem(eintraege.filter { it.claude }))
    }

    @Test
    fun zweiRueckfragenEinerApp() {
        val satz = Sammelansage.ruhezeit(listOf(e("Claude", KiDeutung.Art.RUECKFRAGE), e("Claude", KiDeutung.Art.RUECKFRAGE)))
        assertEquals("Während der Ruhezeit: zwei Rückfragen von Claude.", satz)
    }

    @Test
    fun mehrereGruppenRueckfragenZuerst() {
        val satz = Sammelansage.ruhezeit(
            listOf(
                e("YAZIO", KiDeutung.Art.ERINNERUNG), e("YAZIO", KiDeutung.Art.ERINNERUNG),
                e("Bring!", KiDeutung.Art.ERINNERUNG), e("Claude", KiDeutung.Art.RUECKFRAGE),
                e("Claude", KiDeutung.Art.HINWEIS),
            ),
        )
        assertEquals(
            "Während der Ruhezeit: eine Rückfrage von Claude, zwei Erinnerungen von YAZIO und eine Erinnerung von Bring!",
            satz,
        )
    }

    // Verfall, Zeitzone fest, damit der Test überall gleich läuft

    private val zone = ZoneId.of("Europe/Berlin")
    private fun ms(tag: Int, std: Int, min: Int) =
        LocalDateTime.of(2026, 12, tag, std, min).atZone(zone).toInstant().toEpochMilli()

    private val ende = 7 * 60

    @Test
    fun endeNachMitternachtLiegtAmNaechstenTag() {
        assertEquals(ms(21, 7, 0), Ruhezeit.naechstesEnde(ms(20, 23, 30), ende, zone))
    }

    @Test
    fun eintragNachMitternachtHatSeinEndeAmSelbenTag() {
        assertEquals(ms(21, 7, 0), Ruhezeit.naechstesEnde(ms(21, 3, 0), ende, zone))
    }

    @Test
    fun eintragGenauAufDemEndeBekommtDasEndeAmNaechstenTag() {
        assertEquals(ms(22, 7, 0), Ruhezeit.naechstesEnde(ms(21, 7, 0), ende, zone))
    }

    @Test
    fun ruhezeitTagsueberOhneMitternacht() {
        val bis = 15 * 60 // Ruhezeit 13:00 bis 15:00
        assertEquals(ms(21, 15, 0), Ruhezeit.naechstesEnde(ms(21, 13, 30), bis, zone))
        assertFalse(Ruhezeit.verfallen(ms(21, 13, 30), ms(21, 21, 0), bis, zone))
        assertTrue(Ruhezeit.verfallen(ms(21, 13, 30), ms(21, 21, 1), bis, zone))
    }

    @Test
    fun endeInDerZeitumstellungsluecke() {
        // Europe/Berlin, 29.03.2026: um 02:00 springen die Uhren auf 03:00, 02:30 gibt es nicht.
        // java.time atZone schiebt eine Zeit in der Lücke um die Länge der Lücke vor: aus 02:30 wird 03:30 (MESZ).
        val eintrag = LocalDateTime.of(2026, 3, 28, 23, 0).atZone(zone).toInstant().toEpochMilli()
        val erwartet = LocalDateTime.of(2026, 3, 29, 3, 30).atZone(zone).toInstant().toEpochMilli()
        assertEquals(erwartet, Ruhezeit.naechstesEnde(eintrag, 2 * 60 + 30, zone))
    }

    @Test
    fun eintragVerfaelltSechsStundenNachDemEnde() {
        val eintrag = ms(20, 23, 30)
        assertFalse(Ruhezeit.verfallen(eintrag, ms(21, 13, 0), ende, zone))
        assertTrue(Ruhezeit.verfallen(eintrag, ms(21, 13, 1), ende, zone))
    }

    @Test
    fun eintragNachMitternachtVerfaelltAmSelbenMorgen() {
        val eintrag = ms(21, 2, 0)
        assertFalse(Ruhezeit.verfallen(eintrag, ms(21, 12, 0), ende, zone))
        assertTrue(Ruhezeit.verfallen(eintrag, ms(21, 14, 0), ende, zone))
    }

    // Speicher

    @Test
    fun speicherBehaeltHoechstensDieNeuesten() {
        var liste = emptyList<Ruhezeitspeicher.Eintrag>()
        for (i in 1..4) liste = Ruhezeitspeicher.mitNeuem(liste, Ruhezeitspeicher.Eintrag(i.toLong(), "A", KiDeutung.Art.RUECKFRAGE), max = 3)
        assertEquals(listOf(2L, 3L, 4L), liste.map { it.zeit })
    }
}
