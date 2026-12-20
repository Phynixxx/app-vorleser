package de.yorrick.appvorleser

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val UhrzeitFormat = DateTimeFormatter.ofPattern("HH:mm")
private val DatumUhrzeitFormat = DateTimeFormatter.ofPattern("dd.MM. HH:mm")

/** Uhrzeit, bei einem anderen Tag als heute mit Datum */
fun verlaufZeit(epochMs: Long): String {
    val zeit = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
    return if (zeit.toLocalDate() == LocalDate.now()) zeit.format(UhrzeitFormat) else zeit.format(DatumUhrzeitFormat)
}

/** Ergebnis, bei zusammengefassten Einträgen mit Zähler, z. B. „Vorgelesen (3×)“ */
fun verlaufErgebnis(eintrag: Verlauf.Eintrag): String =
    if (eintrag.anzahl > 1) "${eintrag.ergebnis} (${eintrag.anzahl}×)" else eintrag.ergebnis

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VerlaufScreen(
    resumeCount: Int,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var eintraege by remember { mutableStateOf<List<Verlauf.Eintrag>>(emptyList()) }

    val version by Verlauf.version.collectAsState()
    LaunchedEffect(resumeCount, version) {
        eintraege = withContext(Dispatchers.IO) { Verlauf.laden(context) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Letzte Benachrichtigungen") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = padding.calculateTopPadding())
                .verticalScroll(rememberScrollState())
                .padding(bottom = padding.calculateBottomPadding() + 24.dp),
        ) {
            Text(
                "Zeigt nur angehakte Apps. Gespeichert wird nur der gesprochene Satz, nicht Titel und Text der Benachrichtigung.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 28.dp, vertical = 12.dp),
            )
            if (eintraege.isEmpty()) {
                Text(
                    "Noch keine Benachrichtigungen.",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 12.dp),
                )
            } else {
                SettingsGroup {
                    eintraege.forEach { eintrag ->
                        row { shape ->
                            RowContainer(shape) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "${verlaufZeit(eintrag.zeit)} · ${eintrag.app}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(verlaufErgebnis(eintrag), style = MaterialTheme.typography.bodyLarge)
                                    if (eintrag.details.isNotBlank()) {
                                        Text(
                                            eintrag.details,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            TextButton(
                onClick = {
                    Verlauf.leeren(context)
                    eintraege = emptyList()
                },
                modifier = Modifier.padding(horizontal = 16.dp),
            ) { Text("Verlauf leeren") }
        }
    }
}
