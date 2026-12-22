package de.yorrick.appvorleser

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StartScreen(
    settings: SettingsState,
    apps: List<AppEntry>?,
    granted: Boolean,
    voices: List<ChoiceOption>,
    voicesLoaded: Boolean,
    engines: List<ChoiceOption>,
    currentEngine: String?,
    aiStatus: String?,
    aiBusy: Boolean,
    update: UpdateUi,
    actions: ScreenActions,
    scrollState: ScrollState,
    onOpenApps: () -> Unit,
    onOpenKi: () -> Unit,
    onOpenVerlauf: () -> Unit,
    resumeCount: Int,
) {
    val context = LocalContext.current
    // Verbindung und Verlauf kommen live aus Flows; resumeCount lädt beim Zurückkehren in die App zusätzlich neu
    val verbunden by VorleserService.verbundenFlow.collectAsState()
    var letzterEintrag by remember { mutableStateOf<Verlauf.Eintrag?>(null) }
    val verlaufVersion by Verlauf.version.collectAsState()
    LaunchedEffect(resumeCount, verlaufVersion) {
        letzterEintrag = withContext(Dispatchers.IO) { Verlauf.laden(context).firstOrNull() }
    }
    var openDialog by rememberSaveable { mutableStateOf<String?>(null) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val selectedApps = remember(apps, settings.selected) {
        apps?.filter { it.pkg in settings.selected }?.sortedBy { it.label.lowercase() }
    }
    val keySaved = settings.apiKey.isNotBlank()
    val installedSelected = remember(apps, settings.selected) {
        apps?.filter { it.pkg in settings.selected }?.map { it.pkg }?.toSet() ?: settings.selected
    }
    val aiAppCount = settings.aiPackages.count { it in installedSelected }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("Vorleser") },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = padding.calculateTopPadding())
                .verticalScroll(scrollState)
                .padding(bottom = padding.calculateBottomPadding() + 24.dp),
        ) {
            if (!granted) {
                PermissionCard(onGrant = actions.grant, onAppInfo = actions.appInfo)
            }
            StatusCard(
                settings = settings,
                readCount = installedSelected.size,
                aiPillCount = if (settings.aiEnabled && keySaved) aiAppCount else null,
                aiBusy = aiBusy,
                aiStatus = aiStatus,
                onTest = actions.test,
            )
            if (update.state.release != null) {
                UpdateCard(update = update, onInstall = actions.installUpdate)
            }

            SectionTitle("Apps")
            SettingsGroup {
                selectedApps?.forEach { app ->
                    row { shape ->
                        SettingsRow(
                            shape = shape,
                            title = app.label,
                            subtitle = when {
                                !(settings.aiEnabled && keySaved) -> "wird vorgelesen"
                                app.pkg in settings.aiPackages -> "mit KI"
                                else -> "ohne KI"
                            },
                            leading = { AppIcon(app) },
                        )
                    }
                }
                row { shape ->
                    ClickRow(
                        shape = shape,
                        title = "Apps auswählen",
                        subtitle = if (apps != null) {
                            "${selectedApps?.size ?: 0} von ${apps.size} Apps"
                        } else {
                            "${settings.selected.size} ausgewählt"
                        },
                        onClick = onOpenApps,
                        leading = {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.Add,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        },
                    )
                }
            }

            SectionTitle("Wann")
            // Ohne Ruhezeit oder Zusammenfassung gibt es keinen Morgenbericht, gemerkte Texte dann sofort löschen
            val setRuhezeit = { on: Boolean ->
                settings.setQuietEnabled(on)
                if (!on) Morgenberichtspeicher.leeren(context)
            }
            SettingsGroup {
                row { shape ->
                    SwitchRow(
                        shape = shape,
                        title = "Nur wenn Ton an ist",
                        subtitle = "Still bei Lautlos, Vibration und während Anrufen",
                        checked = settings.onlySound,
                        onChange = settings::setOnlySound,
                    )
                }
                row { shape ->
                    SettingsRow(
                        shape = shape,
                        title = "Ruhezeiten",
                        subtitle = if (settings.quietEnabled) {
                            "${Ruhezeit.format(settings.quietStart)} – ${Ruhezeit.format(settings.quietEnd)}" +
                                " · antippen zum Ändern"
                        } else {
                            "In dieser Zeit wird nie vorgelesen"
                        },
                        modifier = Modifier.clickable(role = Role.Button) {
                            if (settings.quietEnabled) openDialog = "quietStart" else setRuhezeit(true)
                        },
                        trailing = {
                            Switch(
                                checked = settings.quietEnabled,
                                onCheckedChange = setRuhezeit,
                                modifier = Modifier.semantics { contentDescription = "Ruhezeiten" },
                            )
                        },
                    )
                }
                if (settings.quietEnabled) {
                    row { shape ->
                        SwitchRow(
                            shape = shape,
                            title = "Zusammenfassung danach",
                            subtitle = "Nach der Ruhezeit einmal Freigaben, Rückfragen, Erinnerungen und " +
                                "Claudes Fertigmeldungen ansagen",
                            checked = settings.ruhezeitZusammenfassung,
                            onChange = { on ->
                                settings.setRuhezeitZusammenfassung(on)
                                if (!on) Morgenberichtspeicher.leeren(context)
                            },
                        )
                    }
                }
                if (settings.quietEnabled && settings.ruhezeitZusammenfassung) {
                    row { shape ->
                        SwitchRow(
                            shape = shape,
                            title = "Morgenbericht von Claude",
                            subtitle = "Nach der Ruhezeit kurz erzählen, was Claude erledigt hat und was ansteht (braucht KI)",
                            checked = settings.morgenbericht,
                            onChange = { on ->
                                settings.setMorgenbericht(on)
                                if (!on) Morgenberichtspeicher.leeren(context)
                            },
                        )
                    }
                }
                row { shape ->
                    SwitchRow(
                        shape = shape,
                        title = "Mehrere zusammenfassen",
                        subtitle = "Eine Ansage für alles, was innerhalb von 3 Sekunden kommt",
                        checked = settings.batchEnabled,
                        onChange = settings::setBatchEnabled,
                    )
                }
                row { shape ->
                    SwitchRow(
                        shape = shape,
                        title = "Umdrehen stoppt die Ansage",
                        subtitle = "Handy mit dem Display nach unten hinlegen, um eine laufende Ansage abzubrechen",
                        checked = settings.umdrehenStoppt,
                        onChange = settings::setUmdrehenStoppt,
                    )
                }
            }

            SectionTitle("Was")
            SettingsGroup {
                row { shape ->
                    SwitchRow(
                        shape = shape,
                        title = "Inhalt mit vorlesen",
                        subtitle = "Aus: nur ein kurzer Hinweis, z. B. „Claude hat eine Rückfrage.“",
                        checked = settings.readContent,
                        onChange = settings::setReadContent,
                    )
                }
                if (!settings.readContent) {
                    row { shape ->
                        SwitchRow(
                            shape = shape,
                            title = "Thema nennen",
                            subtitle = "Bei Claude ein kurzes Stichwort zum Chat anhängen, z. B. „…, Thema App-Vorleser“",
                            checked = settings.claudeThema,
                            onChange = settings::setClaudeThema,
                        )
                    }
                }
                row { shape ->
                    ClickRow(
                        shape = shape,
                        title = "KI-Deutung",
                        subtitle = when {
                            !settings.aiEnabled -> "Aus"
                            !keySaved -> "Gemini · Schlüssel fehlt"
                            else -> "Gemini · Schlüssel gespeichert · ${appCountText(aiAppCount)}"
                        },
                        onClick = onOpenKi,
                    )
                }
            }

            SectionTitle("Stimme")
            SettingsGroup {
                row { shape ->
                    val engineLabel = engines.firstOrNull { it.id == currentEngine }?.label
                        ?: currentEngine
                        ?: "Wird geladen …"
                    ClickRow(
                        shape = shape,
                        title = "Sprach-Engine",
                        subtitle = engineLabel,
                        onClick = { openDialog = "engine" },
                        enabled = engines.isNotEmpty(),
                    )
                }
                row { shape ->
                    val current = voices.firstOrNull { it.id == settings.voiceName } ?: voices.firstOrNull()
                    ClickRow(
                        shape = shape,
                        title = "Stimme",
                        subtitle = when {
                            !voicesLoaded -> "Wird geladen …"
                            current == null -> "Keine deutsche Stimme · antippen zum Installieren"
                            settings.voiceName == null -> "${current.label} · automatisch"
                            else -> "${current.label} · spielt beim Auswählen eine Hörprobe"
                        },
                        onClick = { if (voices.isEmpty()) actions.openTtsSettings() else openDialog = "voice" },
                    )
                }
                row { shape ->
                    SwitchRow(
                        shape = shape,
                        title = "Gong vor der Ansage",
                        subtitle = "Kurzer Ton, bevor gesprochen wird",
                        checked = settings.gongAn,
                        onChange = settings::setGongAn,
                    )
                }
                if (settings.gongAn) {
                    row { shape ->
                        SwitchRow(
                            shape = shape,
                            title = "Nur bei Rückfragen und Freigaben",
                            subtitle = "Gong nur, wenn du etwas tun musst",
                            checked = settings.gongNurWichtig,
                            onChange = settings::setGongNurWichtig,
                        )
                    }
                    row { shape ->
                        ClickRow(
                            shape = shape,
                            title = "Ton",
                            subtitle = Speaker.GONG_TOENE.firstOrNull { it.first == settings.gongTon }?.second
                                ?: Speaker.GONG_TOENE.first().second,
                            onClick = { openDialog = "gong" },
                        )
                    }
                }
                row { shape ->
                    RowContainer(shape) {
                        Column(Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Sprechtempo", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    String.format(Locale.GERMANY, "%.1f×", settings.rate),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Slider(
                                value = settings.rate,
                                onValueChange = { settings.rate = it },
                                valueRange = 0.6f..1.6f,
                                steps = 9,
                                onValueChangeFinished = {
                                    settings.commitRate()
                                    actions.previewVoice()
                                },
                            )
                        }
                    }
                }
            }

            SectionTitle("System")
            SettingsGroup {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    row { shape ->
                        SwitchRow(
                            shape = shape,
                            title = "Farben vom Hintergrundbild",
                            subtitle = "Aus: App-Farbe Terrakotta",
                            checked = settings.dynamicColor,
                            onChange = settings::setDynamicColor,
                        )
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    row { shape ->
                        ClickRow(
                            shape = shape,
                            title = "Schnellschalter hinzufügen",
                            subtitle = "Vorleser über die Schnelleinstellungen an- und ausschalten",
                            onClick = actions.addTile,
                            trailing = {
                                Icon(
                                    Icons.Filled.Add,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                        )
                    }
                }
                row { shape ->
                    ClickRow(
                        shape = shape,
                        title = "Zugriff auf Benachrichtigungen",
                        subtitle = when {
                            !granted -> "Fehlt, antippen zum Erlauben"
                            verbunden -> "Aktiv"
                            else -> "Erlaubt, aber Dienst nicht verbunden · antippen"
                        },
                        onClick = actions.grant,
                        trailing = if (granted && verbunden) {
                            {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        } else {
                            { Chevron() }
                        },
                    )
                }
                row { shape ->
                    ClickRow(
                        shape = shape,
                        title = "Letzte Benachrichtigungen",
                        subtitle = letzterEintrag?.let { "${verlaufZeit(it.zeit)} · ${it.app} · ${verlaufErgebnis(it)}" }
                            ?: "Noch keine",
                        onClick = onOpenVerlauf,
                    )
                }
                row { shape ->
                    val phase = update.state.phase
                    ClickRow(
                        shape = shape,
                        title = "Version ${update.versionName}",
                        subtitle = update.state.message ?: "Nach Updates suchen",
                        onClick = actions.checkUpdate,
                        enabled = phase != UpdateController.Phase.CHECKING &&
                            phase != UpdateController.Phase.DOWNLOADING,
                        trailing = {
                            if (phase == UpdateController.Phase.CHECKING) {
                                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                            } else {
                                Icon(
                                    Icons.Filled.Refresh,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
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
            selectedId = settings.voiceName ?: voices.firstOrNull()?.id,
            onSelect = { id ->
                settings.setVoice(id)
                actions.previewVoice()
            },
            onDismiss = { openDialog = null },
            extra = {
                TextButton(onClick = actions.openTtsSettings) { Text("Weitere Stimmen installieren") }
            },
        )
        "gong" -> ChoiceDialog(
            title = "Ton wählen",
            options = Speaker.GONG_TOENE.map { ChoiceOption(it.first, it.second) },
            selectedId = settings.gongTon,
            onSelect = { id ->
                settings.setGongTon(id)
                actions.gongProbe(id)
            },
            onDismiss = { openDialog = null },
        )
        "quietStart" -> TimeDialog(
            title = "Ruhezeit von",
            initialMinutes = settings.quietStart,
            onConfirm = { minutes ->
                settings.setQuietStart(minutes)
                openDialog = "quietEnd"
            },
            onDismiss = { openDialog = null },
        )
        "quietEnd" -> TimeDialog(
            title = "Ruhezeit bis",
            initialMinutes = settings.quietEnd,
            onConfirm = { minutes ->
                settings.setQuietEnd(minutes)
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

internal fun appCountText(count: Int): String = if (count == 1) "1 App" else "$count Apps"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusCard(
    settings: SettingsState,
    readCount: Int,
    aiPillCount: Int?,
    aiBusy: Boolean,
    aiStatus: String?,
    onTest: () -> Unit,
) {
    val container = MaterialTheme.colorScheme.primaryContainer
    val onContainer = MaterialTheme.colorScheme.onPrimaryContainer
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(32.dp),
        colors = CardDefaults.cardColors(containerColor = container, contentColor = onContainer),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 20.dp)) {
            Row(
                modifier = Modifier.clip(RoundedCornerShape(24.dp)).toggleable(
                    value = settings.enabled,
                    role = Role.Switch,
                    onValueChange = settings::setEnabled,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Notifications,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                    )
                }
                Column(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 14.dp)
                ) {
                    Text(
                        if (settings.enabled) "Vorleser ist an" else "Vorleser ist aus",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        when {
                            !settings.enabled -> "Liest nichts vor"
                            readCount == 0 -> "Keine App ausgewählt"
                            else -> "Liest ${appCountText(readCount)} vor"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Switch(
                    checked = settings.enabled,
                    onCheckedChange = null,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp).scale(1.2f),
                )
            }

            val showPills = settings.quietEnabled || aiPillCount != null || settings.batchEnabled
            if (showPills) {
                Spacer(Modifier.height(18.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (settings.quietEnabled) {
                        StatusPill("Ruhezeit ${Ruhezeit.format(settings.quietStart)}–${Ruhezeit.format(settings.quietEnd)}")
                    }
                    if (aiPillCount != null) StatusPill("KI für ${appCountText(aiPillCount)}")
                    if (settings.batchEnabled) StatusPill("Sammelansage")
                }
            }

            Spacer(Modifier.height(18.dp))
            if (aiBusy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
            }
            Button(
                onClick = onTest,
                enabled = !aiBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.size(8.dp))
                Text("Test-Ansage")
            }
            if (aiStatus != null) {
                Spacer(Modifier.height(12.dp))
                Text(aiStatus, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun StatusPill(text: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f),
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun UpdateCard(update: UpdateUi, onInstall: () -> Unit) {
    val state = update.state
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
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
private fun PermissionCard(onGrant: () -> Unit, onAppInfo: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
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
