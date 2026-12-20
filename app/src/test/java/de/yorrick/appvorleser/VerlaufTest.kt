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
    fun nurDieLetzten30BleibenUndDerAelteste_faelltWeg() {
        var liste = emptyList<Verlauf.Eintrag>()
        for (i in 1..35) liste = Verlauf.mitNeuem(liste, eintrag(i))
        assertEquals(30, liste.size)
        assertEquals(35L, liste.first().zeit)
        assertEquals(6L, liste.last().zeit)
    }
}
