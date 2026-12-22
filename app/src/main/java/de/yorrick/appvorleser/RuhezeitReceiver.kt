package de.yorrick.appvorleser

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/** Wird vom Alarm zum Ende der Ruhezeit ausgelöst und weckt die Zusammenfassung im laufenden Dienst. */
class RuhezeitReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // goAsync hält das Gerät wach, bis der Morgenbericht fertig ist
        val ergebnis = goAsync()
        var beendet = false
        // Nur Haupt-Thread, finish darf nur einmal aufgerufen werden
        val beenden = {
            if (!beendet) {
                beendet = true
                ergebnis.finish()
            }
        }
        var uebergeben = false
        try {
            Handler(Looper.getMainLooper()).postDelayed({ beenden() }, SPAETESTENS_MS)
            VorleserService.ruhezeitEnde(beenden)
            uebergeben = true
        } finally {
            if (!uebergeben) beenden()
        }
    }

    private companion object {
        const val SPAETESTENS_MS = 25_000L
    }
}
