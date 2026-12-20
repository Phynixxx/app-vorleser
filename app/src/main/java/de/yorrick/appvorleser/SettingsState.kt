package de.yorrick.appvorleser

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Beobachtbarer Spiegel der Einstellungen, den alle drei Ansichten teilen. Schreibt jede Änderung sofort in [Prefs]. */
@Stable
class SettingsState(private val prefs: Prefs) {
    var enabled by mutableStateOf(prefs.enabled)
        private set
    var onlySound by mutableStateOf(prefs.onlyWhenSoundOn)
        private set
    var readContent by mutableStateOf(prefs.readContent)
        private set
    var selected by mutableStateOf(prefs.packages)
        private set
    var aiEnabled by mutableStateOf(prefs.aiEnabled)
        private set
    var apiKey by mutableStateOf(prefs.geminiKey)
        private set
    var aiPackages by mutableStateOf(prefs.aiPackages)
        private set
    var batchEnabled by mutableStateOf(prefs.batchEnabled)
        private set
    var quietEnabled by mutableStateOf(prefs.quietEnabled)
        private set
    var quietStart by mutableStateOf(prefs.quietStart)
        private set
    var quietEnd by mutableStateOf(prefs.quietEnd)
        private set
    var voiceName by mutableStateOf(prefs.voiceName)
        private set

    /** Sprechtempo, während des Ziehens nur im Zustand, gespeichert erst mit [commitRate] */
    var rate by mutableStateOf(prefs.speechRate)

    /** Die Kachel kann den Schalter ändern, deshalb bei jeder Rückkehr in die App neu lesen */
    fun refreshEnabled() {
        enabled = prefs.enabled
    }

    /** Nach einem Engine-Wechsel ist die Stimmwahl zurückgesetzt */
    fun refreshVoice() {
        voiceName = prefs.voiceName
    }

    fun setEnabled(on: Boolean) { enabled = on; prefs.enabled = on }
    fun setOnlySound(on: Boolean) { onlySound = on; prefs.onlyWhenSoundOn = on }
    fun setReadContent(on: Boolean) { readContent = on; prefs.readContent = on }
    fun setAiEnabled(on: Boolean) { aiEnabled = on; prefs.aiEnabled = on }
    fun setBatchEnabled(on: Boolean) { batchEnabled = on; prefs.batchEnabled = on }
    fun setQuietEnabled(on: Boolean) { quietEnabled = on; prefs.quietEnabled = on }
    fun setQuietStart(minutes: Int) { quietStart = minutes; prefs.quietStart = minutes }
    fun setQuietEnd(minutes: Int) { quietEnd = minutes; prefs.quietEnd = minutes }
    fun setVoice(id: String) { voiceName = id; prefs.voiceName = id }
    fun commitRate() { prefs.speechRate = rate }

    fun setApiKey(key: String) {
        val clean = key.trim()
        apiKey = clean
        prefs.geminiKey = clean
    }

    fun setAppEnabled(pkg: String, on: Boolean) {
        prefs.setPackageEnabled(pkg, on)
        selected = prefs.packages
    }

    fun setAiAllowed(pkg: String, on: Boolean) {
        prefs.setAiAllowed(pkg, on)
        aiPackages = prefs.aiPackages
    }
}
