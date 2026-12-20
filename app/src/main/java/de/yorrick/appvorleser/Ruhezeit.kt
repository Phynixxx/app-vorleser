package de.yorrick.appvorleser

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

/** Ruhezeiten in Minuten seit Mitternacht, auch über Mitternacht hinweg (z. B. 22:00 bis 07:00). */
object Ruhezeit {

    fun aktiv(jetzt: Int, von: Int, bis: Int): Boolean = when {
        von == bis -> false
        von < bis -> jetzt in von until bis
        else -> jetzt >= von || jetzt < bis
    }

    /** Wie lange nach dem Ende der Ruhezeit eine gemerkte Zusammenfassung noch angesagt wird. */
    const val VERFALL_MS = 6 * 60 * 60_000L

    /** Das erste Ruhezeit-Ende (Uhrzeit [bis] in Minuten seit Mitternacht) nach [zeitMs], auch über Mitternacht. */
    fun naechstesEnde(zeitMs: Long, bis: Int, zone: ZoneId = ZoneId.systemDefault()): Long {
        val zeit = Instant.ofEpochMilli(zeitMs).atZone(zone)
        val uhr = LocalTime.of(bis / 60, bis % 60)
        var ende = zeit.toLocalDate().atTime(uhr).atZone(zone)
        if (!ende.toInstant().isAfter(zeit.toInstant())) ende = zeit.toLocalDate().plusDays(1).atTime(uhr).atZone(zone)
        return ende.toInstant().toEpochMilli()
    }

    /** Ob ein in der Ruhezeit gemerkter Eintrag ([eintragMs]) seit mehr als [VERFALL_MS] nach dem Ruhezeit-Ende zurückliegt. */
    fun verfallen(eintragMs: Long, jetztMs: Long, bis: Int, zone: ZoneId = ZoneId.systemDefault()): Boolean =
        jetztMs - naechstesEnde(eintragMs, bis, zone) > VERFALL_MS

    fun format(minuten: Int): String =
        String.format(Locale.GERMANY, "%02d:%02d", minuten / 60, minuten % 60)
}
