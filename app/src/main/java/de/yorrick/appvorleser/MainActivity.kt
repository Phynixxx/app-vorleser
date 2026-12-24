package de.yorrick.appvorleser

import android.app.StatusBarManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.speech.tts.Voice
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var prefs: Prefs
    private var testSpeaker: Speaker? = null
    private var listenerGranted by mutableStateOf(false)
    private var voiceOptions by mutableStateOf<List<ChoiceOption>>(emptyList())
    private var engineOptions by mutableStateOf<List<ChoiceOption>>(emptyList())
    private var currentEngine by mutableStateOf<String?>(null)
    private var voicesLoaded by mutableStateOf(false)
    private var aiStatus by mutableStateOf<String?>(null)
    private var aiBusy by mutableStateOf(false)
    private var resumeCount by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Absturz.installieren(this)
        prefs = Prefs(this)
        testSpeaker = createSpeaker()
        // War der Prozess beendet, während der Nutzer die Erlaubnis erteilt hat, hier weitermachen
        if (savedInstanceState?.getBoolean(KEY_RESUME_AFTER_PERMISSION) == true) UpdateController.expectPermission()
        UpdateController.check(manual = false)
        // Solange die App im Vordergrund ist: nach der Erlaubnis den Download starten und den Installer
        // einmal pro Download automatisch öffnen (auch wenn der Download im Hintergrund fertig wurde)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                UpdateController.state.collect { state ->
                    val phase = state.phase
                    if (state.resumeAfterPermission &&
                        (phase == UpdateController.Phase.AVAILABLE || phase == UpdateController.Phase.ERROR) &&
                        packageManager.canRequestPackageInstalls()
                    ) {
                        UpdateController.start(applicationContext)
                    }
                    val apk = state.apk
                    if (apk != null && apk.exists() && UpdateController.claimAutoInstall()) {
                        Updater.install(this@MainActivity, apk)
                    }
                }
            }
        }
        enableEdgeToEdge()
        setContent {
            val updateState by UpdateController.state.collectAsState()
            val settings = remember { SettingsState(prefs) }
            VorleserTheme(dynamicColor = settings.dynamicColor) {
                MainScreen(
                    prefs = prefs,
                    settings = settings,
                    granted = listenerGranted,
                    voices = voiceOptions,
                    voicesLoaded = voicesLoaded,
                    engines = engineOptions,
                    currentEngine = currentEngine,
                    aiStatus = aiStatus,
                    aiBusy = aiBusy,
                    resumeCount = resumeCount,
                    update = UpdateUi(versionName = BuildConfig.VERSION_NAME, state = updateState),
                    actions = ScreenActions(
                        grant = ::openListenerSettings,
                        appInfo = ::openAppInfo,
                        test = ::speakTest,
                        previewVoice = ::previewVoice,
                        gongProbe = { ton -> testSpeaker?.gongProbe(ton) },
                        openTtsSettings = ::openTtsSettings,
                        selectEngine = ::selectEngine,
                        getKey = ::openKeyPage,
                        checkUpdate = { UpdateController.check(manual = true) },
                        installUpdate = ::installUpdate,
                        addTile = ::addTile,
                        clearAiStatus = { aiStatus = null },
                    ),
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeCount++
        val update = UpdateController.state.value
        if (update.resumeAfterPermission && update.phase != UpdateController.Phase.CHECKING &&
            !packageManager.canRequestPackageInstalls()
        ) {
            UpdateController.permissionDenied()
        }
        listenerGranted = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        // Nach einem Update bindet das System den Dienst manchmal nicht neu: erlaubt, aber nicht verbunden
        if (listenerGranted && !VorleserService.verbunden) {
            try {
                NotificationListenerService.requestRebind(ComponentName(this, VorleserService::class.java))
            } catch (e: Exception) {
                // Dann bleibt es bei der Anzeige „Dienst nicht verbunden“
            }
        }
        // Neu installierte Stimmen und Engines übernehmen, wenn man aus den Android-Einstellungen zurückkommt.
        // Die Abfrage ist langsam, deshalb im Hintergrund.
        val speaker = testSpeaker
        if (speaker != null && speaker.isReady()) {
            Thread {
                speaker.refreshVoices()
                publishSpeakerInfo(speaker)
            }.start()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_RESUME_AFTER_PERMISSION, UpdateController.state.value.resumeAfterPermission)
    }

    // Das Herunterziehen der Schnelleinstellungen löst kein onPause/onResume aus, nimmt aber den Fokus
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) resumeCount++
    }

    override fun onDestroy() {
        testSpeaker?.shutdown()
        testSpeaker = null
        super.onDestroy()
    }

    private fun createSpeaker(): Speaker {
        voicesLoaded = false
        return Speaker(this, onReady = { speaker -> publishSpeakerInfo(speaker) })
    }

    private fun publishSpeakerInfo(speaker: Speaker) {
        val voices = voiceOptionsOf(speaker)
        val engines = speaker.engines().map { (pkg, label) -> ChoiceOption(pkg, label) }
        val engine = speaker.currentEngine()
        runOnUiThread {
            if (speaker !== testSpeaker) return@runOnUiThread
            voiceOptions = voices
            engineOptions = engines
            currentEngine = engine
            voicesLoaded = true
        }
    }

    private fun selectEngine(pkg: String) {
        if (pkg == currentEngine) return
        prefs.engine = pkg
        prefs.voiceName = null
        testSpeaker?.shutdown()
        voiceOptions = emptyList()
        currentEngine = pkg
        testSpeaker = createSpeaker()
    }

    /** Hörprobe für Stimme und Tempo: schnell, ohne KI */
    private fun previewVoice() {
        vorschau(Ansage.build("Claude", "Testchat", "Soll ich so weitermachen?", false))
    }

    /** Spricht die Probe. Ist der Speaker fehlgeschlagen, wird er einmal neu erzeugt und der Aufruf einmal wiederholt. */
    private fun vorschau(text: String, mitGong: Boolean = false) {
        var sp = testSpeaker ?: return
        sp.preview(text, mitGong)
        if (sp.failed) {
            sp.shutdown()
            sp = createSpeaker()
            testSpeaker = sp
            sp.preview(text, mitGong)
        }
    }

    /** Test-Ansage über den vollen Weg, mit KI-Deutung wenn eingeschaltet */
    private fun speakTest() {
        val title = "Time Tracker"
        val text = "Ich habe die Migration vorbereitet. Soll ich sie jetzt auf der Datenbank ausführen?"
        val readContent = prefs.readContent
        val claude = Prefs.CLAUDE_PACKAGE
        val fallbackArt = Ansage.artFuer(claude, Ansage.artOhneKi(title, text, false, claude), readContent)
        val fallback = if (Ansage.hideTitleFor(claude, readContent)) {
            val thema = Ansage.thema(claude, readContent, prefs.claudeThema, false, null, title, "Claude")
            Ansage.mitThema(Ansage.fromKi(claude, fallbackArt, "", false), thema)
        } else {
            Ansage.build("Claude", title, text, readContent, art = fallbackArt)
        }
        val gongFallback = Sammelansage.mitGong(prefs.gongNurWichtig, listOf(fallbackArt))
        val key = prefs.geminiKey
        if (!prefs.aiEnabled || key.isBlank()) {
            aiStatus = if (prefs.aiEnabled) "Für die KI-Deutung fehlt noch der Schlüssel." else null
            vorschau(fallback, mitGong = gongFallback)
            return
        }
        if (aiBusy) return
        aiBusy = true
        aiStatus = "Gemini deutet die Test-Nachricht …"
        Thread {
            val (sentence, status, gong) = try {
                val result = KiDeutung.deute(key, "Claude", claude, title, text, readContent)
                val gedeutet = Ansage.artFuer(claude, result.art, readContent)
                val art = Ansage.rueckfrageSichern(gedeutet, title, text)
                val ansage = if (art != gedeutet) {
                    Ansage.fromKi(claude, art, "", false)
                } else {
                    Ansage.fromKi(claude, art, result.ansage, readContent)
                }
                val thema = Ansage.thema(claude, readContent, prefs.claudeThema, true, result.thema, title, "Claude")
                Triple(
                    Ansage.mitThema(ansage, thema),
                    "KI funktioniert: als ${art.label} erkannt (${result.modell}).",
                    Sammelansage.mitGong(prefs.gongNurWichtig, listOf(art)),
                )
            } catch (e: Exception) {
                Triple(fallback, "KI-Fehler, Ersatzansage gesprochen: ${e.message}", gongFallback)
            }
            runOnUiThread {
                aiBusy = false
                aiStatus = status
                vorschau(sentence, mitGong = gong)
            }
        }.start()
    }

    private fun installUpdate() {
        val state = UpdateController.state.value
        val apk = state.apk
        if (state.phase == UpdateController.Phase.READY && apk != null && apk.exists()) {
            Updater.install(this, apk)
            return
        }
        when (state.phase) {
            UpdateController.Phase.AVAILABLE, UpdateController.Phase.ERROR, UpdateController.Phase.READY -> {
                if (packageManager.canRequestPackageInstalls()) {
                    UpdateController.start(applicationContext)
                } else {
                    UpdateController.expectPermission()
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                }
            }
            else -> Unit
        }
    }

    private fun addTile() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val manager = getSystemService(StatusBarManager::class.java)
        manager.requestAddTileService(
            ComponentName(this, VorleserTile::class.java),
            getString(R.string.tile_label),
            Icon.createWithResource(this, R.drawable.ic_tile),
            mainExecutor,
        ) { result ->
            when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> Unit
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> Toast.makeText(
                    applicationContext,
                    "Die Kachel ist schon in den Schnelleinstellungen.",
                    Toast.LENGTH_SHORT,
                ).show()
                else -> Toast.makeText(
                    applicationContext,
                    "Schnelleinstellungen ganz aufziehen, auf den Stift tippen und „Vorleser“ hineinziehen.",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun openListenerSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val component = ComponentName(this, VorleserService::class.java).flattenToString()
            val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component)
            try {
                startActivity(detail)
                return
            } catch (e: ActivityNotFoundException) {
                // weiter unten mit der allgemeinen Liste
            }
        }
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    private fun openTtsSettings() {
        try {
            startActivity(Intent("com.android.settings.TTS_SETTINGS"))
        } catch (e: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun openKeyPage() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/app/apikey")))
        } catch (e: ActivityNotFoundException) {
            aiStatus = "Kein Browser gefunden. Öffne aistudio.google.com selbst."
        }
    }

    private fun openAppInfo() {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        )
    }
}

private const val KEY_RESUME_AFTER_PERMISSION = "resumeAfterPermission"

data class AppEntry(val pkg: String, val label: String, val icon: ImageBitmap?)

data class ChoiceOption(val id: String, val label: String)

data class UpdateUi(
    val versionName: String,
    val state: UpdateController.State,
)

data class ScreenActions(
    val grant: () -> Unit,
    val appInfo: () -> Unit,
    val test: () -> Unit,
    val previewVoice: () -> Unit,
    val gongProbe: (String) -> Unit,
    val openTtsSettings: () -> Unit,
    val selectEngine: (String) -> Unit,
    val getKey: () -> Unit,
    val checkUpdate: () -> Unit,
    val installUpdate: () -> Unit,
    val addTile: () -> Unit,
    val clearAiStatus: () -> Unit,
)

private fun voiceOptionsOf(speaker: Speaker): List<ChoiceOption> =
    speaker.germanVoices().mapIndexed { index, voice -> ChoiceOption(voice.name, voiceLabel(voice, index)) }

private fun voiceLabel(voice: Voice, index: Int): String {
    val where = if (voice.isNetworkConnectionRequired) "online" else "offline"
    val quality = when {
        voice.quality >= Voice.QUALITY_VERY_HIGH -> "sehr gut"
        voice.quality >= Voice.QUALITY_HIGH -> "gut"
        else -> "einfach"
    }
    val region = when (voice.locale.country) {
        "AT" -> " · Österreich"
        "CH" -> " · Schweiz"
        else -> ""
    }
    return "Stimme ${index + 1}$region · $where · Qualität $quality"
}

private fun loadApps(context: Context, selected: Set<String>): List<AppEntry> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val infos: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(intent, 0)
    }
    val iconPx = (40 * context.resources.displayMetrics.density).toInt()

    return infos
        .distinctBy { it.activityInfo.packageName }
        .filter { it.activityInfo.packageName != context.packageName }
        .map { info ->
            val app = info.activityInfo.applicationInfo
            val icon = try {
                app.loadIcon(pm).toBitmap(iconPx, iconPx).asImageBitmap()
            } catch (e: Exception) {
                null
            }
            AppEntry(info.activityInfo.packageName, app.loadLabel(pm).toString(), icon)
        }
        .sortedWith(compareByDescending<AppEntry> { it.pkg in selected }.thenBy { it.label.lowercase() })
}

private enum class Ansicht { START, APPS, KI, VERLAUF, ANSAGEN, RUHEZEIT, STIMME, SYSTEM }

@Composable
private fun MainScreen(
    prefs: Prefs,
    settings: SettingsState,
    granted: Boolean,
    voices: List<ChoiceOption>,
    voicesLoaded: Boolean,
    engines: List<ChoiceOption>,
    currentEngine: String?,
    aiStatus: String?,
    aiBusy: Boolean,
    resumeCount: Int,
    update: UpdateUi,
    actions: ScreenActions,
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    val startScroll = rememberScrollState()
    val zuletzt = remember { mutableStateOf<Verlauf.Eintrag?>(null) }
    // Als Name gespeichert, damit die Ansicht ein Neuerstellen der Activity übersteht
    var ansichtName by rememberSaveable { mutableStateOf(Ansicht.START.name) }
    val ansicht = Ansicht.valueOf(ansichtName)
    // Von der KI-Seite zur Apps-Seite: Zurück führt wieder zur KI-Seite
    var appsVonKi by rememberSaveable { mutableStateOf(false) }
    val appsBack = {
        ansichtName = if (appsVonKi) Ansicht.KI.name else Ansicht.START.name
        appsVonKi = false
    }

    // Der Verlauf ist von Start und System aus erreichbar, Zurück führt dorthin, woher man kam
    var verlaufVonSystem by rememberSaveable { mutableStateOf(false) }
    val verlaufBack = {
        ansichtName = if (verlaufVonSystem) Ansicht.SYSTEM.name else Ansicht.START.name
        verlaufVonSystem = false
    }

    // Die Kachel kann den Schalter ändern, deshalb bei jeder Rückkehr in die App neu lesen
    LaunchedEffect(resumeCount) { settings.refreshEnabled() }

    // Nach einem Engine-Wechsel ist die Stimmwahl zurückgesetzt
    LaunchedEffect(voices) { settings.refreshVoice() }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { loadApps(context, prefs.packages) }
    }

    BackHandler(enabled = ansicht != Ansicht.START) {
        when (ansicht) {
            Ansicht.APPS -> appsBack()
            Ansicht.VERLAUF -> verlaufBack()
            else -> ansichtName = Ansicht.START.name
        }
    }

    when (ansicht) {
        Ansicht.START -> StartScreen(
            settings = settings,
            apps = apps,
            granted = granted,
            voices = voices,
            voicesLoaded = voicesLoaded,
            aiStatus = aiStatus,
            aiBusy = aiBusy,
            update = update,
            actions = actions,
            scrollState = startScroll,
            onOpenApps = { ansichtName = Ansicht.APPS.name },
            onOpenAnsagen = { ansichtName = Ansicht.ANSAGEN.name },
            onOpenRuhezeit = { ansichtName = Ansicht.RUHEZEIT.name },
            onOpenStimme = { ansichtName = Ansicht.STIMME.name },
            onOpenKi = { ansichtName = Ansicht.KI.name },
            onOpenSystem = { ansichtName = Ansicht.SYSTEM.name },
            onOpenVerlauf = { verlaufVonSystem = false; ansichtName = Ansicht.VERLAUF.name },
            resumeCount = resumeCount,
            zuletzt = zuletzt,
        )
        Ansicht.APPS -> AppsScreen(
            settings = settings,
            apps = apps,
            onBack = appsBack,
        )
        Ansicht.KI -> KiScreen(
            settings = settings,
            apps = apps,
            aiStatus = aiStatus,
            onGetKey = actions.getKey,
            onKeyRemoved = actions.clearAiStatus,
            onOpenApps = { appsVonKi = true; ansichtName = Ansicht.APPS.name },
            onBack = { ansichtName = Ansicht.START.name },
        )
        Ansicht.VERLAUF -> VerlaufScreen(
            resumeCount = resumeCount,
            onBack = verlaufBack,
        )
        Ansicht.ANSAGEN -> AnsagenScreen(
            settings = settings,
            onBack = { ansichtName = Ansicht.START.name },
        )
        Ansicht.RUHEZEIT -> RuhezeitScreen(
            settings = settings,
            onBack = { ansichtName = Ansicht.START.name },
        )
        Ansicht.STIMME -> StimmeScreen(
            settings = settings,
            voices = voices,
            voicesLoaded = voicesLoaded,
            engines = engines,
            currentEngine = currentEngine,
            actions = actions,
            onBack = { ansichtName = Ansicht.START.name },
        )
        Ansicht.SYSTEM -> SystemScreen(
            settings = settings,
            granted = granted,
            update = update,
            actions = actions,
            onOpenVerlauf = { verlaufVonSystem = true; ansichtName = Ansicht.VERLAUF.name },
            onBack = { ansichtName = Ansicht.START.name },
        )
    }
}

@Composable
private fun VorleserTheme(dynamicColor: Boolean, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> Farben.dunkel
        else -> Farben.hell
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
