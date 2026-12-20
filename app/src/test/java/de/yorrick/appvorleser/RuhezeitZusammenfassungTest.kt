package de.yorrick.appvorleser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class RuhezeitZusammenfassungTest {

    private fun e(app: String, art: KiDeutung.Art) = Sammelansage.Eintrag(app, art, "")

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
    fun endeVorMitternachtLiegtAmSelbenTag() {
        assertEquals(ms(21, 7, 0), Ruhezeit.naechstesEnde(ms(21, 3, 0), ende, zone))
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
