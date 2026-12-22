package de.yorrick.appvorleser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Claude-Meldungen aus der Ruhezeit für den Morgenbericht, mit Titel und Text. Nur app-private SharedPreferences,
 * wird nach dem Bericht oder dem Verfall gelöscht. Älteste zuerst, höchstens [MAX] Einträge.
 */
object Morgenberichtspeicher {
    const val MAX = 30
    const val MAX_TITEL = 200
    const val MAX_TEXT = 1500
    const val MAX_BERICHT = 1000
    private const val DATEI = "morgenbericht"
    private const val KEY = "eintraege"

    data class Eintrag(val zeit: Long, val titel: String, val text: String, val art: KiDeutung.Art)

    /** Reine Logik: bereinigt und kürzt Titel und Text. */
    fun eintrag(zeit: Long, titel: String?, text: String?, art: KiDeutung.Art): Eintrag =
        Eintrag(zeit, Ansage.clean(titel).take(MAX_TITEL), Ansage.clean(text).take(MAX_TEXT), art)

    /** Reine Logik: neuen Eintrag hinten anfügen, die ältesten über [max] hinaus verwerfen. */
    fun mitNeuem(alt: List<Eintrag>, neu: Eintrag, max: Int = MAX): List<Eintrag> = (alt + neu).takeLast(max)

    /**
     * Reine Logik: Eingabe für die KI als JSON-Array, älteste Meldung zuerst.
     * Von Hand gebaut, weil org.json in den Unit-Tests nicht verfügbar ist.
     */
    fun kiEingabe(eintraege: List<Eintrag>, zone: ZoneId = ZoneId.systemDefault()): String {
        val uhrzeit = DateTimeFormatter.ofPattern("HH:mm")
        return eintraege.sortedBy { it.zeit }.joinToString(",", "[", "]") {
            val zeit = Instant.ofEpochMilli(it.zeit).atZone(zone).format(uhrzeit)
            "{\"zeit\":${json(zeit)},\"art\":${json(it.art.label)},\"titel\":${json(it.titel)},\"text\":${json(it.text)}}"
        }
    }

    private fun json(s: String): String = buildString {
        append('"')
        for (c in s) {
            when {
                c == '"' || c == '\\' -> append('\\').append(c)
                c < ' ' -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> append(c)
            }
        }
        append('"')
    }

    /** Reine Logik: Gruß passend zur Uhrzeit, zu der der Bericht gesprochen wird. */
    fun gruss(stunde: Int): String = when {
        stunde < 11 -> "Guten Morgen."
        stunde < 17 -> "Hallo."
        else -> "Guten Abend."
    }

    /** Reine Logik: auf höchstens [max] Zeichen kürzen, möglichst an einer Satzgrenze. */
    fun kuerzen(text: String, max: Int = MAX_BERICHT): String {
        if (text.length <= max) return text
        val satzende = (max - 1 downTo 0).firstOrNull { text[it] in ".!?" && text[it + 1].isWhitespace() }
        if (satzende != null) return text.take(satzende + 1)
        return text.take(max - 1).substringBeforeLast(' ') + "."
    }

    /** Reine Logik: was vom Morgenbericht im Verlauf steht, nie sein Inhalt. */
    fun verlaufDetails(meldungen: Int, satz: String): String {
        val woerter = satz.split(' ').count { it.isNotBlank() }
        return "$meldungen Claude-${if (meldungen == 1) "Meldung" else "Meldungen"} · $woerter Wörter"
    }

    /** Aufgerufen vom Worker-Thread (Sammeln) und vom Haupt-Thread (Bericht, Verwerfen, Schalter). */
    private val lock = Any()

    fun laden(context: Context): List<Eintrag> = synchronized(lock) { lesen(context) }

    /** Die Schalter werden unter dem Lock geprüft, damit nach dem Ausschalten nichts mehr hineinrutscht. */
    fun hinzufuegen(context: Context, eintrag: Eintrag) {
        synchronized(lock) {
            val p = Prefs(context)
            if (p.morgenbericht && p.ruhezeitZusammenfassung && p.quietEnabled) {
                schreiben(context, mitNeuem(lesen(context), eintrag))
            }
        }
    }

    /** Entfernt genau die übergebenen Einträge, später dazugekommene bleiben. */
    fun entfernen(context: Context, weg: List<Eintrag>) {
        synchronized(lock) { schreiben(context, lesen(context) - weg.toSet()) }
    }

    fun leeren(context: Context) {
        synchronized(lock) { schreiben(context, emptyList()) }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(DATEI, Context.MODE_PRIVATE)

    private fun lesen(context: Context): List<Eintrag> {
        val roh = prefs(context).getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(roh)
            (0 until array.length()).mapNotNull { i ->
                val o = array.getJSONObject(i)
                val art = try {
                    KiDeutung.Art.valueOf(o.getString("art"))
                } catch (e: IllegalArgumentException) {
                    return@mapNotNull null
                }
                Eintrag(o.getLong("zeit"), o.getString("titel"), o.getString("text"), art)
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun schreiben(context: Context, eintraege: List<Eintrag>) {
        val array = JSONArray()
        eintraege.forEach {
            array.put(
                JSONObject().put("zeit", it.zeit).put("titel", it.titel).put("text", it.text).put("art", it.art.name),
            )
        }
        val editor = prefs(context).edit()
        if (eintraege.isEmpty()) editor.remove(KEY) else editor.putString(KEY, array.toString())
        editor.apply()
    }
}
