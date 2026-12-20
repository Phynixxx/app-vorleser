package de.yorrick.appvorleser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Verlauf der letzten Benachrichtigungen angehakter Apps mit dem Ergebnis (vorgelesen oder warum nicht).
 * Titel und Text der Benachrichtigungen werden nie gespeichert, nur der gesprochene Satz.
 * Eigene SharedPreferences, neueste Einträge zuerst, höchstens [MAX] Stück.
 */
object Verlauf {
    const val MAX = 30
    private const val DATEI = "verlauf"
    private const val KEY = "eintraege"

    data class Eintrag(val zeit: Long, val app: String, val ergebnis: String, val details: String)

    /** Reine Logik: neuen Eintrag nach vorn, auf [max] kürzen. */
    fun mitNeuem(alt: List<Eintrag>, neu: Eintrag, max: Int = MAX): List<Eintrag> =
        (listOf(neu) + alt).take(max)

    /** Geschrieben wird vom Haupt- und vom Worker-Thread. */
    private val lock = Any()

    fun laden(context: Context): List<Eintrag> = synchronized(lock) { lesen(context) }

    fun hinzufuegen(context: Context, eintrag: Eintrag) {
        synchronized(lock) { schreiben(context, mitNeuem(lesen(context), eintrag)) }
    }

    fun leeren(context: Context) {
        synchronized(lock) { schreiben(context, emptyList()) }
    }

    private fun lesen(context: Context): List<Eintrag> {
        val json = context.applicationContext.getSharedPreferences(DATEI, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(json)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                Eintrag(o.getLong("zeit"), o.getString("app"), o.getString("ergebnis"), o.getString("details"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun schreiben(context: Context, eintraege: List<Eintrag>) {
        val array = JSONArray()
        eintraege.forEach {
            array.put(
                JSONObject()
                    .put("zeit", it.zeit)
                    .put("app", it.app)
                    .put("ergebnis", it.ergebnis)
                    .put("details", it.details)
            )
        }
        context.applicationContext.getSharedPreferences(DATEI, Context.MODE_PRIVATE)
            .edit().putString(KEY, array.toString()).apply()
    }
}
