package de.yorrick.appvorleser

import org.junit.Assert.assertEquals
import org.junit.Test

class VerlaufTest {

    private fun eintrag(i: Int) = Verlauf.Eintrag(i.toLong(), "App", "Ergebnis $i", "")

    @Test
    fun neuesterEintragStehtVorn() {
        val liste = Verlauf.mitNeuem(Verlauf.mitNeuem(emptyList(), eintrag(1)), eintrag(2))
        assertEquals(listOf(2L, 1L), liste.map { it.zeit })
    }

    @Test
    fun gleicheAppUndErgebnisInnerhalb60Sekunden_werdenZusammengefasst() {
        val erster = Verlauf.Eintrag(1_000L, "App", "Vorgelesen", "a")
        val zweiter = Verlauf.Eintrag(61_000L, "App", "Vorgelesen", "b")
        val dritter = Verlauf.Eintrag(100_000L, "App", "Vorgelesen", "c")
        val liste = Verlauf.mitNeuem(Verlauf.mitNeuem(Verlauf.mitNeuem(emptyList(), erster), zweiter), dritter)
        assertEquals(1, liste.size)
        assertEquals(100_000L, liste[0].zeit)
        assertEquals("c", liste[0].details)
        assertEquals(3, liste[0].anzahl)
    }

    @Test
    fun nachMehrAls60Sekunden_oderAndereApp_oderAnderesErgebnis_gibtEsEinenNeuenEintrag() {
        val basis = Verlauf.Eintrag(1_000L, "App", "Vorgelesen", "")
        assertEquals(2, Verlauf.mitNeuem(listOf(basis), basis.copy(zeit = 61_001L)).size)
        assertEquals(2, Verlauf.mitNeuem(listOf(basis), basis.copy(zeit = 2_000L, app = "Andere")).size)
        assertEquals(2, Verlauf.mitNeuem(listOf(basis), basis.copy(zeit = 2_000L, ergebnis = "Doppelt")).size)
    }

    @Test
    fun nurDieLetzten30BleibenUndDerAelteste_faelltWeg() {
        var liste = emptyList<Verlauf.Eintrag>()
        for (i in 1..35) liste = Verlauf.mitNeuem(liste, eintrag(i))
        assertEquals(30, liste.size)
        assertEquals(35L, liste.first().zeit)
        assertEquals(6L, liste.last().zeit)
    }
}
