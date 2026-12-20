package de.yorrick.appvorleser

import java.util.Locale

/** Ruhezeiten in Minuten seit Mitternacht, auch über Mitternacht hinweg (z. B. 22:00 bis 07:00). */
object Ruhezeit {

    fun aktiv(jetzt: Int, von: Int, bis: Int): Boolean = when {
        von == bis -> false
        von < bis -> jetzt in von until bis
        else -> jetzt >= von || jetzt < bis
    }

    fun format(minuten: Int): String =
        String.format(Locale.GERMANY, "%02d:%02d", minuten / 60, minuten % 60)
}
