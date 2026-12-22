package de.yorrick.appvorleser

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StartScreen(
    settings: SettingsState,
    apps: List<AppEntry>?,
    granted: Boolean,
    voices: List<ChoiceOption>,
    voicesLoaded: Boolean,
    aiStatus: String?,
    aiBusy: Boolean,
    update: UpdateUi,
    actions: ScreenActions,
    scrollState: ScrollState,
    onOpenApps: () -> Unit,
    onOpenAnsagen: () -> Unit,
    onOpenRuhezeit: () -> Unit,
    onOpenStimme: () -> Unit,
    onOpenKi: () -> Unit,
    onOpenSystem: () -> Unit,
    onOpenVerlauf: () -> Unit,
    resumeCount: Int,
    zuletzt: MutableState<Verlauf.Eintrag?>,
) {
    val context = LocalContext.current
    // Verbindung und Verlauf kommen live aus Flows; resumeCount lädt beim Zurückkehren in die App zusätzlich neu
    val verbunden by VorleserService.verbundenFlow.collectAsState()
    // Der Stand liegt außerhalb, damit beim Zurückkehren von einer Unterseite nicht kurz „noch nichts“ erscheint
    var letzterEintrag by zuletzt
    val verlaufVersion by Verlauf.version.collectAsState()
    LaunchedEffect(resumeCount, verlaufVersion) {
        letzterEintrag = withContext(Dispatchers.IO) { Verlauf.laden(context).firstOrNull() }
    }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val selectedApps = remember(apps, settings.selected) {
        apps?.filter { it.pkg in settings.selected }?.sortedBy { it.label.lowercase() }
    }
    val keySaved = settings.apiKey.isNotBlank()
    val installedSelected = remember(apps, settings.selected) {
        apps?.filter { it.pkg in settings.selected }?.map { it.pkg }?.toSet() ?: settings.selected
    }
    val aiApps = settings.aiPackages.filter { it in installedSelected }
    val kiAn = settings.aiEnabled && keySaved
    // Wird bei jeder Rückkehr in die App neu berechnet, weil sich dann resumeCount ändert
    val jetzt = LocalTime.now()
    val ruhezeitAktiv = settings.quietEnabled &&
        Ruhezeit.aktiv(jetzt.hour * 60 + jetzt.minute, settings.quietStart, settings.quietEnd)
    val pills = listOfNotNull(
        when {
            !settings.quietEnabled -> null
            ruhezeitAktiv -> "Ruhezeit bis ${Ruhezeit.format(settings.quietEnd)}"
            else -> "Ruhezeit ab ${Ruhezeit.format(settings.quietStart)}"
        },
        when {
            !kiAn -> null
            aiApps == listOf(Prefs.CLAUDE_PACKAGE) -> "KI für Claude"
            else -> "KI für ${appCountText(aiApps.size)}"
        },
        if (morgenberichtAktiv(settings)) "Morgenbericht" else null,
        if (settings.batchEnabled) "Sammelansage" else null,
    )

    val appsInfo = run {
        val namen = when {
            selectedApps == null -> "${settings.selected.size} ausgewählt"
            selectedApps.isEmpty() -> "Keine App ausgewählt"
            else -> selectedApps.take(2).joinToString(", ") { it.label } +
                if (selectedApps.size > 2) " +${selectedApps.size - 2}" else ""
        }
        if (kiAn) "$namen · KI für ${aiApps.size}" else namen
    }
    val ansagenInfo = listOfNotNull(
        if (settings.readContent) "Mit Inhalt" else "Kurzhinweis",
        if (!settings.readContent && settings.claudeThema) "Thema" else null,
        if (settings.batchEnabled) "Sammelansage" else null,
    ).joinToString(" · ")
    val ruhezeitInfo = if (settings.quietEnabled) {
        "${Ruhezeit.format(settings.quietStart)}–${Ruhezeit.format(settings.quietEnd)} · " +
            if (morgenberichtAktiv(settings)) "Bericht an" else "Bericht aus"
    } else {
        "Aus"
    }
    val stimmeInfo = run {
        val current = voices.firstOrNull { it.id == settings.voiceName } ?: voices.firstOrNull()
        val stimme = when {
            !voicesLoaded -> "Wird geladen …"
            current == null -> "Keine deutsche Stimme"
            else -> current.label.substringBefore(" · ")
        }
        "$stimme · " + if (settings.gongAn) "Gong: ${gongName(settings.gongTon)}" else "Gong aus"
    }
    val kiInfo = when {
        !settings.aiEnabled -> "Aus"
        !keySaved -> "Gemini · Schlüssel fehlt"
        else -> "Gemini · Schlüssel gespeichert · ${appCountText(aiApps.size)}"
    }
    val systemInfo = when {
        !granted -> "Zugriff fehlt"
        verbunden -> "Zugriff aktiv"
        else -> "Dienst nicht verbunden"
    } + if (update.state.release != null) " · Update verfügbar" else ""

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
                pills = pills,
                aiBusy = aiBusy,
                aiStatus = aiStatus,
                onTest = actions.test,
            )
            if (update.state.release != null) {
                UpdateCard(update = update, onInstall = actions.installUpdate)
            }

            SettingsGroup(Modifier.padding(top = 12.dp)) {
                row { shape ->
                    NavRow(
                        shape = shape,
                        icon = Icons.Filled.Refresh,
                        title = "Zuletzt: ${letzterEintrag?.let { verlaufErgebnis(it) } ?: "noch nichts"}",
                        subtitle = letzterEintrag?.let { "${verlaufZeit(it.zeit)} · ${it.app}" },
                        onClick = onOpenVerlauf,
                        titleMaxLines = 2,
                    )
                }
            }

            SettingsGroup(Modifier.padding(top = 12.dp)) {
                row { shape -> NavRow(shape, Icons.AutoMirrored.Filled.List, "Apps", appsInfo, onOpenApps) }
                row { shape -> NavRow(shape, Icons.Filled.Notifications, "Ansagen", ansagenInfo, onOpenAnsagen) }
                row { shape ->
                    NavRow(shape, Icons.Filled.DateRange, "Ruhezeit & Morgenbericht", ruhezeitInfo, onOpenRuhezeit)
                }
                row { shape -> NavRow(shape, Icons.Filled.PlayArrow, "Stimme & Gong", stimmeInfo, onOpenStimme) }
                row { shape -> NavRow(shape, Icons.Filled.Star, "KI-Deutung", kiInfo, onOpenKi) }
                row { shape -> NavRow(shape, Icons.Filled.Settings, "System", systemInfo, onOpenSystem) }
            }
        }
    }
}

/** Zeile der Übersicht: Icon im runden Feld, Titel, einzeilige Kurzinfo und Pfeil */
@Composable
private fun NavRow(
    shape: Shape,
    icon: ImageVector,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    titleMaxLines: Int = Int.MAX_VALUE,
) {
    ClickRow(
        shape = shape,
        title = title,
        subtitle = subtitle,
        onClick = onClick,
        titleMaxLines = titleMaxLines,
        subtitleMaxLines = 1,
        leading = {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        },
    )
}

internal fun appCountText(count: Int): String = if (count == 1) "1 App" else "$count Apps"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusCard(
    settings: SettingsState,
    readCount: Int,
    pills: List<String>,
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

            if (pills.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    pills.forEach { StatusPill(it) }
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
internal fun UpdateCard(update: UpdateUi, onInstall: () -> Unit) {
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
