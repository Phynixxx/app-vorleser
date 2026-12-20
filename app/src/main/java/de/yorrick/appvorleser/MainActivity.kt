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
import android.speech.tts.Voice
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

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
            VorleserTheme {
                MainScreen(
                    prefs = prefs,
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
                        openTtsSettings = ::openTtsSettings,
                        selectEngine = ::selectEngine,
                        getKey = ::openKeyPage,
                        checkUpdate = { UpdateController.check(manual = true) },
                        installUpdate = ::installUpdate,
                        addTile = ::addTile,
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
        return Speaker(this) { speaker -> publishSpeakerInfo(speaker) }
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
        testSpeaker?.preview(Ansage.build("Claude", "Testchat", "Soll ich so weitermachen?", false))
    }

    /** Test-Ansage über den vollen Weg, mit KI-Deutung wenn eingeschaltet */
    private fun speakTest() {
        val title = "Time Tracker"
        val text = "Ich habe die Migration vorbereitet. Soll ich sie jetzt auf der Datenbank ausführen?"
        val readContent = prefs.readContent
        val fallback = Ansage.build(
            "Claude", title, text, readContent,
            hideTitle = Ansage.hideTitleFor(Prefs.CLAUDE_PACKAGE, readContent),
        )
        val key = prefs.geminiKey
        if (!prefs.aiEnabled || key.isBlank()) {
            aiStatus = if (prefs.aiEnabled) "Für die KI-Deutung fehlt noch der Schlüssel." else null
            testSpeaker?.preview(fallback)
            return
        }
        if (aiBusy) return
        aiBusy = true
        aiStatus = "Gemini deutet die Test-Nachricht …"
        Thread {
            val (sentence, status) = try {
                val result = KiDeutung.deute(key, "Claude", Prefs.CLAUDE_PACKAGE, title, text, readContent)
                Ansage.fromKi(Prefs.CLAUDE_PACKAGE, result.art, result.ansage, readContent) to
                    "KI funktioniert: als ${result.art.label} erkannt (${result.modell})."
            } catch (e: Exception) {
                fallback to "KI-Fehler, Ersatzansage gesprochen: ${e.message}"
            }
            runOnUiThread {
                aiBusy = false
                aiStatus = status
                testSpeaker?.preview(sentence)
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
    val openTtsSettings: () -> Unit,
    val selectEngine: (String) -> Unit,
    val getKey: () -> Unit,
    val checkUpdate: () -> Unit,
    val installUpdate: () -> Unit,
    val addTile: () -> Unit,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(
    prefs: Prefs,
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
    // Die Kachel kann den Schalter ändern, deshalb bei jeder Rückkehr in die App neu lesen
    var enabled by remember(resumeCount) { mutableStateOf(prefs.enabled) }
    var onlySound by remember { mutableStateOf(prefs.onlyWhenSoundOn) }
    var readContent by remember { mutableStateOf(prefs.readContent) }
    var selected by remember { mutableStateOf(prefs.packages) }
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    var query by remember { mutableStateOf("") }
    var selectedVoice by remember { mutableStateOf(prefs.voiceName) }
    var rate by remember { mutableStateOf(prefs.speechRate) }
    var aiEnabled by remember { mutableStateOf(prefs.aiEnabled) }
    var apiKey by remember { mutableStateOf(prefs.geminiKey) }
    var openDialog by remember { mutableStateOf<String?>(null) }
    var aiPackages by remember { mutableStateOf(prefs.aiPackages) }
    var batchEnabled by remember { mutableStateOf(prefs.batchEnabled) }
    var quietEnabled by remember { mutableStateOf(prefs.quietEnabled) }
    var quietStart by remember { mutableStateOf(prefs.quietStart) }
    var quietEnd by remember { mutableStateOf(prefs.quietEnd) }

    // Nach einem Engine-Wechsel ist die Stimmwahl zurückgesetzt
    LaunchedEffect(voices) { selectedVoice = prefs.voiceName }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { loadApps(context, prefs.packages) }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("App-Vorleser") },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
        ) {
            item {
                PermissionCard(granted = granted, onGrant = actions.grant, onAppInfo = actions.appInfo)
            }

            if (update.state.release != null) {
                item {
                    UpdateCard(update = update, onInstall = actions.installUpdate)
                }
            }

            item {
                SectionTitle("Einstellungen")
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                ) {
                    SwitchRow(
                        title = "Vorlesen aktiv",
                        subtitle = null,
                        checked = enabled,
                        onChange = { enabled = it; prefs.enabled = it },
                    )
                    SwitchRow(
                        title = "Nur wenn Ton an ist",
                        subtitle = "Still bei Lautlos, Vibration, „Bitte nicht stören“ und während Anrufen",
                        checked = onlySound,
                        onChange = { onlySound = it; prefs.onlyWhenSoundOn = it },
                    )
                    SwitchRow(
                        title = "Inhalt mit vorlesen",
                        subtitle = "Aus: nur ein kurzer Hinweis, z. B. „Claude hat eine Rückfrage“",
                        checked = readContent,
                        onChange = { readContent = it; prefs.readContent = it },
                    )
                    SwitchRow(
                        title = "Mehrere zusammenfassen",
                        subtitle = "Kommen mehrere Benachrichtigungen kurz hintereinander, gibt es eine gemeinsame Ansage",
                        checked = batchEnabled,
                        onChange = { batchEnabled = it; prefs.batchEnabled = it },
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        ListItem(
                            modifier = Modifier.clickable(onClick = actions.addTile),
                            headlineContent = { Text("Schnellschalter hinzufügen") },
                            supportingContent = { Text("Kachel „Vorleser“ zu den Schnelleinstellungen hinzufügen") },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                }
            }

            item {
                SectionTitle("Ruhezeiten")
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                ) {
                    SwitchRow(
                        title = "Ruhezeiten",
                        subtitle = "In dieser Zeit wird nie vorgelesen",
                        checked = quietEnabled,
                        onChange = { quietEnabled = it; prefs.quietEnabled = it },
                    )
                    if (quietEnabled) Row(Modifier.fillMaxWidth()) {
                        ListItem(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { openDialog = "quietStart" },
                            headlineContent = { Text("Von") },
                            supportingContent = { Text(Ruhezeit.format(quietStart)) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                        ListItem(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { openDialog = "quietEnd" },
                            headlineContent = { Text("Bis") },
                            supportingContent = { Text(Ruhezeit.format(quietEnd)) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                }
            }

            item {
                SectionTitle("KI-Deutung")
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                ) {
                    SwitchRow(
                        title = "Mit Gemini deuten",
                        subtitle = "Kostenlos, braucht Internet. Gilt nur für Apps, die unten in der Liste " +
                            "„KI“ markiert haben. Deren Text geht an Google und darf dort zur Verbesserung " +
                            "genutzt werden. Erinnerungen wie „Wasser trinken“ erkennt die App auch ohne KI.",
                        checked = aiEnabled,
                        onChange = { aiEnabled = it; prefs.aiEnabled = it },
                    )
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = {
                            apiKey = it.trim()
                            prefs.geminiKey = apiKey
                        },
                        label = { Text("Gemini-API-Schlüssel") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                    )
                    if (aiBusy) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = actions.getKey) { Text("Schlüssel holen") }
                        OutlinedButton(onClick = actions.test, enabled = !aiBusy) { Text("Test-Ansage") }
                    }
                    if (aiStatus != null) {
                        Text(
                            text = aiStatus,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                        )
                    }
                }
            }

            item {
                SectionTitle("Stimme")
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                ) {
                    val engineLabel = engines.firstOrNull { it.id == currentEngine }?.label
                        ?: currentEngine
                        ?: "Wird geladen …"
                    ListItem(
                        modifier = Modifier.clickable(enabled = engines.isNotEmpty()) { openDialog = "engine" },
                        headlineContent = { Text("Sprach-Engine") },
                        supportingContent = { Text(engineLabel) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                    val current = voices.firstOrNull { it.id == selectedVoice } ?: voices.firstOrNull()
                    ListItem(
                        modifier = Modifier.clickable(enabled = voices.isNotEmpty()) { openDialog = "voice" },
                        headlineContent = { Text("Stimme") },
                        supportingContent = {
                            Text(
                                when {
                                    !voicesLoaded -> "Wird geladen …"
                                    current == null -> "Keine deutsche Stimme in dieser Engine gefunden"
                                    selectedVoice == null -> "${current.label} · automatisch"
                                    else -> current.label
                                }
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                    ListItem(
                        headlineContent = { Text("Sprechtempo") },
                        supportingContent = {
                            Slider(
                                value = rate,
                                onValueChange = { rate = it },
                                valueRange = 0.6f..1.6f,
                                steps = 9,
                                onValueChangeFinished = {
                                    prefs.speechRate = rate
                                    actions.previewVoice()
                                },
                            )
                        },
                        trailingContent = { Text(String.format(Locale.GERMANY, "%.1f×", rate)) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = actions.openTtsSettings) { Text("Stimmen verwalten") }
                    OutlinedButton(onClick = actions.previewVoice) { Text("Hörprobe") }
                }
            }

            item {
                SectionTitle("App")
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                ) {
                    ListItem(
                        headlineContent = { Text("Version ${update.versionName}") },
                        supportingContent = {
                            Column {
                                Text(update.state.message ?: "Updates kommen über GitHub.")
                                if (update.state.phase == UpdateController.Phase.CHECKING) {
                                    Spacer(Modifier.height(8.dp))
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                        },
                        trailingContent = {
                            TextButton(
                                onClick = actions.checkUpdate,
                                enabled = update.state.phase != UpdateController.Phase.CHECKING &&
                                    update.state.phase != UpdateController.Phase.DOWNLOADING,
                            ) { Text("Prüfen") }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            }

            item {
                SectionTitle("Diese Apps vorlesen")
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("App suchen") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                )
                Spacer(Modifier.height(8.dp))
            }

            val list = apps
            if (list == null) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }
                }
            } else {
                val q = query.trim()
                val filtered = if (q.isEmpty()) list else list.filter { it.label.contains(q, ignoreCase = true) }
                items(filtered, key = { it.pkg }) { app ->
                    AppRow(
                        app = app,
                        checked = app.pkg in selected,
                        onChange = { on ->
                            prefs.setPackageEnabled(app.pkg, on)
                            selected = prefs.packages
                        },
                        aiAllowed = app.pkg in aiPackages,
                        onAiChange = { on ->
                            prefs.setAiAllowed(app.pkg, on)
                            aiPackages = prefs.aiPackages
                        },
                    )
                }
            }
        }
    }

    when (openDialog) {
        "voice" -> ChoiceDialog(
            title = "Stimme wählen",
            options = voices,
            selectedId = selectedVoice ?: voices.firstOrNull()?.id,
            onSelect = { id ->
                selectedVoice = id
                prefs.voiceName = id
                actions.previewVoice()
            },
            onDismiss = { openDialog = null },
        )
        "quietStart" -> TimeDialog(
            title = "Ruhezeit von",
            initialMinutes = quietStart,
            onConfirm = { minutes ->
                quietStart = minutes
                prefs.quietStart = minutes
                openDialog = null
            },
            onDismiss = { openDialog = null },
        )
        "quietEnd" -> TimeDialog(
            title = "Ruhezeit bis",
            initialMinutes = quietEnd,
            onConfirm = { minutes ->
                quietEnd = minutes
                prefs.quietEnd = minutes
                openDialog = null
            },
            onDismiss = { openDialog = null },
        )
        "engine" -> ChoiceDialog(
            title = "Sprach-Engine wählen",
            options = engines,
            selectedId = currentEngine,
            onSelect = { id ->
                actions.selectEngine(id)
                openDialog = null
            },
            onDismiss = { openDialog = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(
    title: String,
    initialMinutes: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberTimePickerState(
        initialHour = initialMinutes / 60,
        initialMinute = initialMinutes % 60,
        is24Hour = true,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimePicker(state = state) },
        confirmButton = {
            TextButton(onClick = { onConfirm(state.hour * 60 + state.minute) }) { Text("OK") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}

@Composable
private fun ChoiceDialog(
    title: String,
    options: List<ChoiceOption>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelect(option.id) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = option.id == selectedId, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(option.label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Fertig") }
        },
    )
}

@Composable
private fun UpdateCard(update: UpdateUi, onInstall: () -> Unit) {
    val state = update.state
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Neue Version verfügbar", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text("Version ${state.release?.name}", style = MaterialTheme.typography.bodyMedium)
            val notes = state.release?.notes
            if (!notes.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(notes.lines().first(), style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(12.dp))
            if (state.phase == UpdateController.Phase.DOWNLOADING) {
                val progress = state.progress
                if (progress != null) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(12.dp))
            } else if (state.phase == UpdateController.Phase.CHECKING) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
            }
            val buttonText = when (state.phase) {
                UpdateController.Phase.DOWNLOADING ->
                    state.progress?.let { "Wird geladen … ${(it * 100).toInt()} %" } ?: "Wird geladen …"
                UpdateController.Phase.READY -> "Installieren"
                UpdateController.Phase.ERROR -> "Erneut versuchen"
                else -> "Jetzt aktualisieren"
            }
            Button(
                onClick = onInstall,
                enabled = state.phase != UpdateController.Phase.DOWNLOADING &&
                    state.phase != UpdateController.Phase.CHECKING,
            ) { Text(buttonText) }
            if (state.phase == UpdateController.Phase.DOWNLOADING || state.phase == UpdateController.Phase.READY) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Schlägt Google Play Protect einen Scan vor, wähle „App scannen“.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (state.message != null) {
                Spacer(Modifier.height(8.dp))
                Text(state.message, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun PermissionCard(granted: Boolean, onGrant: () -> Unit, onAppInfo: () -> Unit) {
    if (granted) {
        ListItem(
            headlineContent = { Text("Zugriff auf Benachrichtigungen aktiv") },
            supportingContent = { Text("Neue Benachrichtigungen der ausgewählten Apps werden vorgelesen.") },
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
        )
        return
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Zugriff fehlt noch", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "Damit die App Benachrichtigungen lesen kann, musst du den Zugriff einmal erlauben.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = onGrant) { Text("Zugriff erlauben") }
            Spacer(Modifier.height(16.dp))
            Text(
                "Schalter ausgegraut? Dann App-Info öffnen, oben rechts auf ⋮ tippen, " +
                    "„Eingeschränkte Einstellungen zulassen“ wählen und es nochmal versuchen.",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(8.dp))
            FilledTonalButton(onClick = onAppInfo) { Text("App-Info öffnen") }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 28.dp, end = 16.dp, top = 20.dp, bottom = 8.dp),
    )
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        headlineContent = { Text(title) },
        supportingContent = if (subtitle != null) {
            { Text(subtitle) }
        } else {
            null
        },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppRow(
    app: AppEntry,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    aiAllowed: Boolean,
    onAiChange: (Boolean) -> Unit,
) {
    ListItem(
        modifier = Modifier
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(16.dp))
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange),
        leadingContent = {
            if (app.icon != null) {
                Image(bitmap = app.icon, contentDescription = null, modifier = Modifier.size(40.dp))
            } else {
                Spacer(Modifier.size(40.dp))
            }
        },
        headlineContent = { Text(app.label) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (checked) {
                    FilterChip(
                        selected = aiAllowed,
                        onClick = { onAiChange(!aiAllowed) },
                        label = { Text("KI") },
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Checkbox(checked = checked, onCheckedChange = null)
            }
        },
    )
}

@Composable
private fun VorleserTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
