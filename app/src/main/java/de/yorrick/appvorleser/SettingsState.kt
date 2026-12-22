package de.yorrick.appvorleser

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Beobachtbarer Spiegel der Einstellungen, den alle drei Ansichten teilen. Schreibt jede Änderung sofort in [Prefs]. */
@Stable
class SettingsState(private val prefs: Prefs) {
    private var _enabled by mutableStateOf(prefs.enabled)
    val enabled: Boolean get() = _enabled
    private var _onlySound by mutableStateOf(prefs.onlyWhenSoundOn)
    val onlySound: Boolean get() = _onlySound
    private var _readContent by mutableStateOf(prefs.readContent)
    val readContent: Boolean get() = _readContent
    var selected by mutableStateOf(prefs.packages)
        private set
    private var _aiEnabled by mutableStateOf(prefs.aiEnabled)
    val aiEnabled: Boolean get() = _aiEnabled
    private var _apiKey by mutableStateOf(prefs.geminiKey)
    val apiKey: String get() = _apiKey
    var aiPackages by mutableStateOf(prefs.aiPackages)
        private set
    private var _batchEnabled by mutableStateOf(prefs.batchEnabled)
    val batchEnabled: Boolean get() = _batchEnabled
    private var _quietEnabled by mutableStateOf(prefs.quietEnabled)
    val quietEnabled: Boolean get() = _quietEnabled
    private var _quietStart by mutableStateOf(prefs.quietStart)
    val quietStart: Int get() = _quietStart
    private var _quietEnd by mutableStateOf(prefs.quietEnd)
    val quietEnd: Int get() = _quietEnd
    private var _ruhezeitZusammenfassung by mutableStateOf(prefs.ruhezeitZusammenfassung)
    val ruhezeitZusammenfassung: Boolean get() = _ruhezeitZusammenfassung
    private var _morgenbericht by mutableStateOf(prefs.morgenbericht)
    val morgenbericht: Boolean get() = _morgenbericht
    private var _dynamicColor by mutableStateOf(prefs.dynamicColor)
    val dynamicColor: Boolean get() = _dynamicColor
    private var _gongAn by mutableStateOf(prefs.gongAn)
    val gongAn: Boolean get() = _gongAn
    private var _gongTon by mutableStateOf(prefs.gongTon)
    val gongTon: String get() = _gongTon
    private var _umdrehenStoppt by mutableStateOf(prefs.umdrehenStoppt)
    val umdrehenStoppt: Boolean get() = _umdrehenStoppt
    private var _claudeThema by mutableStateOf(prefs.claudeThema)
    val claudeThema: Boolean get() = _claudeThema
    private var _gongNurWichtig by mutableStateOf(prefs.gongNurWichtig)
    val gongNurWichtig: Boolean get() = _gongNurWichtig
    var voiceName by mutableStateOf(prefs.voiceName)
        private set

    /** Sprechtempo, während des Ziehens nur im Zustand, gespeichert erst mit [commitRate] */
    var rate by mutableStateOf(prefs.speechRate)

    /** Die Kachel kann den Schalter ändern, deshalb bei jeder Rückkehr in die App neu lesen */
    fun refreshEnabled() {
        _enabled = prefs.enabled
    }

    /** Nach einem Engine-Wechsel ist die Stimmwahl zurückgesetzt */
    fun refreshVoice() {
        voiceName = prefs.voiceName
    }

    fun setEnabled(on: Boolean) { _enabled = on; prefs.enabled = on }
    fun setOnlySound(on: Boolean) { _onlySound = on; prefs.onlyWhenSoundOn = on }
    fun setReadContent(on: Boolean) { _readContent = on; prefs.readContent = on }
    fun setAiEnabled(on: Boolean) { _aiEnabled = on; prefs.aiEnabled = on }
    fun setBatchEnabled(on: Boolean) { _batchEnabled = on; prefs.batchEnabled = on }
    fun setQuietEnabled(on: Boolean) { _quietEnabled = on; prefs.quietEnabled = on }
    fun setQuietStart(minutes: Int) { _quietStart = minutes; prefs.quietStart = minutes }
    fun setRuhezeitZusammenfassung(on: Boolean) { _ruhezeitZusammenfassung = on; prefs.ruhezeitZusammenfassung = on }
    fun setMorgenbericht(on: Boolean) { _morgenbericht = on; prefs.morgenbericht = on }
    fun setDynamicColor(on: Boolean) { _dynamicColor = on; prefs.dynamicColor = on }
    fun setGongAn(on: Boolean) { _gongAn = on; prefs.gongAn = on }
    fun setGongTon(ton: String) { _gongTon = ton; prefs.gongTon = ton }
    fun setUmdrehenStoppt(on: Boolean) { _umdrehenStoppt = on; prefs.umdrehenStoppt = on }
    fun setClaudeThema(on: Boolean) { _claudeThema = on; prefs.claudeThema = on }
    fun setGongNurWichtig(on: Boolean) { _gongNurWichtig = on; prefs.gongNurWichtig = on }
    fun setQuietEnd(minutes: Int) { _quietEnd = minutes; prefs.quietEnd = minutes }
    fun setVoice(id: String) { voiceName = id; prefs.voiceName = id }
    fun commitRate() { prefs.speechRate = rate }

    fun setApiKey(key: String) {
        val clean = key.trim()
        _apiKey = clean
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
