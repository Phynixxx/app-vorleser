package de.yorrick.appvorleser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import java.util.Locale

/** Anzeigename eines Gong-Tons, unbekannte Werte fallen auf den ersten Ton zurück */
internal fun gongName(ton: String): String =
    Speaker.GONG_TOENE.firstOrNull { it.first == ton }?.second ?: Speaker.GONG_TOENE.first().second

@Composable
fun StimmeScreen(
    settings: SettingsState,
    voices: List<ChoiceOption>,
    voicesLoaded: Boolean,
    engines: List<ChoiceOption>,
    currentEngine: String?,
    actions: ScreenActions,
    onBack: () -> Unit,
) {
    var openDialog by rememberSaveable { mutableStateOf<String?>(null) }

    Unterseite(title = "Stimme & Gong", onBack = onBack) {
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

        SectionTitle("Gong")
        SettingsGroup {
            row { shape ->
                SwitchRow(
                    shape = shape,
                    title = "Gong vor der Ansage",
                    subtitle = "Kurzer Ton, bevor gesprochen wird",
                    checked = settings.gongAn,
                    onChange = settings::setGongAn,
                )
            }
            row { shape ->
                ClickRow(
                    shape = shape,
                    title = "Ton",
                    subtitle = if (settings.gongAn) {
                        "${gongName(settings.gongTon)} · antippen zum Probehören"
                    } else {
                        "Erst Gong einschalten"
                    },
                    onClick = { openDialog = "gong" },
                    enabled = settings.gongAn,
                )
            }
            row { shape ->
                SwitchRow(
                    shape = shape,
                    title = "Nur bei Rückfragen und Freigaben",
                    subtitle = if (settings.gongAn) "Gong nur, wenn du etwas tun musst" else "Erst Gong einschalten",
                    checked = settings.gongNurWichtig,
                    onChange = settings::setGongNurWichtig,
                    enabled = settings.gongAn,
                )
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
