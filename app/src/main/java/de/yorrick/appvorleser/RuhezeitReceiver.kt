package de.yorrick.appvorleser

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Wird vom Alarm zum Ende der Ruhezeit ausgelöst und weckt die Zusammenfassung im laufenden Dienst. */
class RuhezeitReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        VorleserService.ruhezeitEnde()
    }
}
