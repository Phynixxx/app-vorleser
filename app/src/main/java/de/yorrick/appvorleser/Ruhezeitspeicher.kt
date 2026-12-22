package de.yorrick.appvorleser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Dauerhafter Speicher für das, was aus der Ruhezeit zusammengefasst wird (nur App-Name, Art, Zeit und ob Claude, nie Text).
 * Eigene SharedPreferences, älteste zuerst, höchstens [MAX] Einträge.
 */
object Ruhezeitspeicher {
    const val MAX = 50
    private const val DATEI = "ruhezeit"
    private const val KEY = "eintraege"

    data class Eintrag(val zeit: Long, val app: String, val art: KiDeutung.Art, val claude: Boolean = false)

    /** Reine Logik: neuen Eintrag hinten anfügen, die ältesten über [max] hinaus verwerfen. */
    fun mitNeuem(alt: List<Eintrag>, neu: Eintrag, max: Int = MAX): List<Eintrag> = (alt + neu).takeLast(max)

    /** Aufgerufen vom Worker-Thread (Sammeln) und vom Haupt-Thread (Ansagen, Verwerfen). */
    private val lock = Any()

    fun laden(context: Context): List<Eintrag> = synchronized(lock) { lesen(context) }

    fun hinzufuegen(context: Context, eintrag: Eintrag) {
        synchronized(lock) { schreiben(context, mitNeuem(lesen(context), eintrag)) }
    }

    /** Entfernt genau die übergebenen Einträge, später dazugekommene bleiben. */
    fun entfernen(context: Context, weg: List<Eintrag>) {
        synchronized(lock) { schreiben(context, lesen(context) - weg.toSet()) }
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
                val app = o.getString("app")
                // Ältere Einträge haben das Feld noch nicht
                Eintrag(o.getLong("zeit"), app, art, o.optBoolean("claude", app == "Claude"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun schreiben(context: Context, eintraege: List<Eintrag>) {
        val array = JSONArray()
        eintraege.forEach {
            array.put(JSONObject().put("zeit", it.zeit).put("app", it.app).put("art", it.art.name).put("claude", it.claude))
        }
        prefs(context).edit().putString(KEY, array.toString()).apply()
    }
}
