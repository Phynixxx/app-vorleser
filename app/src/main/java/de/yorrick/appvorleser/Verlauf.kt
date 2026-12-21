package de.yorrick.appvorleser

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/**
 * Verlauf der letzten Benachrichtigungen angehakter Apps mit dem Ergebnis (vorgelesen oder warum nicht).
 * Titel und Text der Benachrichtigungen werden nie gespeichert, nur der gesprochene Satz.
 * Eigene SharedPreferences, neueste Einträge zuerst, höchstens [MAX] Stück.
 */
object Verlauf {
    const val MAX = 30
    const val DATEI = "verlauf"
    private const val KEY = "eintraege"

    /** Gleiche App und gleiches Ergebnis innerhalb dieser Zeit werden zu einem Eintrag zusammengefasst. */
    const val ZUSAMMENFASSEN_MS = 60_000L

    data class Eintrag(
        val zeit: Long,
        val app: String,
        val ergebnis: String,
        val details: String,
        val anzahl: Int = 1,
    )

    /**
     * Reine Logik: neuen Eintrag nach vorn, auf [max] kürzen.
     * Hat er dieselbe App und dasselbe Ergebnis wie der jüngste Eintrag und liegt höchstens
     * [ZUSAMMENFASSEN_MS] danach, werden stattdessen Zeit und Details des jüngsten aktualisiert und [Eintrag.anzahl] erhöht.
     */
    fun mitNeuem(alt: List<Eintrag>, neu: Eintrag, max: Int = MAX): List<Eintrag> {
        val juengster = alt.firstOrNull()
        if (juengster != null && juengster.app == neu.app && juengster.ergebnis == neu.ergebnis &&
            neu.zeit - juengster.zeit in 0..ZUSAMMENFASSEN_MS
        ) {
            return listOf(juengster.copy(zeit = neu.zeit, details = neu.details, anzahl = juengster.anzahl + 1)) +
                alt.drop(1)
        }
        return (listOf(neu) + alt).take(max)
    }

    /** Geschrieben wird vom Haupt-Thread und von den Binder-Threads der Sprachausgabe (Fehler-Rückmeldungen). */
    private val lock = Any()

    private val _version = MutableStateFlow(0)

    /** Zählt bei jedem Schreiben und Leeren hoch, damit Ansichten live neu laden. */
    val version: StateFlow<Int> = _version

    fun laden(context: Context): List<Eintrag> = synchronized(lock) { lesen(context) }

    fun hinzufuegen(context: Context, eintrag: Eintrag) {
        synchronized(lock) { schreiben(context, mitNeuem(lesen(context), eintrag)) }
        _version.update { it + 1 }
    }

    /** Wie [hinzufuegen], aber synchron gespeichert (commit), für den Absturz-Handler kurz vor dem Prozessende. */
    fun hinzufuegenSofort(context: Context, eintrag: Eintrag) {
        synchronized(lock) { schreiben(context, mitNeuem(lesen(context), eintrag), sofort = true) }
    }

    fun leeren(context: Context) {
        synchronized(lock) { schreiben(context, emptyList()) }
        _version.update { it + 1 }
    }

    private fun lesen(context: Context): List<Eintrag> {
        val json = context.applicationContext.getSharedPreferences(DATEI, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(json)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                Eintrag(o.getLong("zeit"), o.getString("app"), o.getString("ergebnis"), o.getString("details"), o.optInt("anzahl", 1))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun schreiben(context: Context, eintraege: List<Eintrag>, sofort: Boolean = false) {
        val array = JSONArray()
        eintraege.forEach {
            array.put(
                JSONObject()
                    .put("zeit", it.zeit)
                    .put("app", it.app)
                    .put("ergebnis", it.ergebnis)
                    .put("details", it.details)
                    .put("anzahl", it.anzahl)
            )
        }
        val editor = context.applicationContext.getSharedPreferences(DATEI, Context.MODE_PRIVATE)
            .edit().putString(KEY, array.toString())
        if (sofort) editor.commit() else editor.apply()
    }
}
