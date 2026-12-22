package de.yorrick.appvorleser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Dieselben Bedingungen wie `kiHindernis()` im Dienst: ohne sie gibt es keinen Morgenbericht. */
internal fun kiFuerClaudeBereit(settings: SettingsState): Boolean =
    settings.aiEnabled && settings.apiKey.isNotBlank() && Prefs.CLAUDE_PACKAGE in settings.aiPackages

/** Ob nach der Ruhezeit tatsächlich ein Morgenbericht kommen kann */
internal fun morgenberichtAktiv(settings: SettingsState): Boolean =
    settings.quietEnabled && settings.ruhezeitZusammenfassung && settings.morgenbericht &&
        kiFuerClaudeBereit(settings)

@Composable
fun RuhezeitScreen(settings: SettingsState, onBack: () -> Unit) {
    val context = LocalContext.current
    var openDialog by rememberSaveable { mutableStateOf<String?>(null) }
    val an = settings.quietEnabled
    val erstRuhezeit = "Erst Ruhezeiten einschalten"

    Unterseite(title = "Ruhezeit & Morgenbericht", onBack = onBack) {
        SectionTitle("Ruhezeit")
        SettingsGroup {
            row { shape ->
                SwitchRow(
                    shape = shape,
                    title = "Ruhezeiten",
                    subtitle = "In dieser Zeit wird nie vorgelesen",
                    checked = an,
                    onChange = { on ->
                        settings.setQuietEnabled(on)
                        // Ohne Ruhezeit gibt es keinen Morgenbericht, gemerkte Texte dann sofort löschen
                        if (!on) Morgenberichtspeicher.leeren(context)
                    },
                )
            }
            row { shape ->
                ClickRow(
                    shape = shape,
                    title = "Von",
                    subtitle = if (an) null else erstRuhezeit,
                    onClick = { openDialog = "quietStart" },
                    enabled = an,
                    trailing = { Uhrzeit(settings.quietStart) },
                )
            }
            row { shape ->
                ClickRow(
                    shape = shape,
                    title = "Bis",
                    subtitle = if (an) null else erstRuhezeit,
                    onClick = { openDialog = "quietEnd" },
                    enabled = an,
                    trailing = { Uhrzeit(settings.quietEnd) },
                )
            }
        }

        SectionTitle("Nach der Ruhezeit")
        SettingsGroup {
            row { shape ->
                SwitchRow(
                    shape = shape,
                    title = "Zusammenfassung",
                    subtitle = if (an) "Einmal sagen, was wartet: Freigaben, Rückfragen, Erinnerungen" else erstRuhezeit,
                    checked = settings.ruhezeitZusammenfassung,
                    onChange = { on ->
                        settings.setRuhezeitZusammenfassung(on)
                        if (!on) Morgenberichtspeicher.leeren(context)
                    },
                    enabled = an,
                )
            }
            row { shape ->
                val zusammenfassung = settings.ruhezeitZusammenfassung
                val kiBereit = kiFuerClaudeBereit(settings)
                SwitchRow(
                    shape = shape,
                    title = "Morgenbericht von Claude",
                    subtitle = when {
                        !an -> erstRuhezeit
                        !zusammenfassung -> "Erst Zusammenfassung einschalten"
                        !kiBereit -> "Braucht KI-Deutung mit Schlüssel und KI-Haken bei Claude"
                        else -> "Kurz erzählen, was Claude erledigt hat und was ansteht"
                    },
                    checked = settings.morgenbericht,
                    onChange = { on ->
                        settings.setMorgenbericht(on)
                        if (!on) Morgenberichtspeicher.leeren(context)
                    },
                    enabled = an && zusammenfassung && (kiBereit || settings.morgenbericht),
                )
            }
        }

        SectionTitle("So klingt der Morgenbericht")
        Text(
            "„Guten Morgen. Claude wartet auf deine Freigabe, um eine Datei zu ändern. Erledigt hat Claude die " +
                "Recherche für dein Projekt, die Tests laufen. Als Nächstes will Claude die Ergebnisse " +
                "zusammenfassen. Außerdem: zwei Erinnerungen von YAZIO.“",
            style = MaterialTheme.typography.bodyMedium,
            fontStyle = FontStyle.Italic,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 18.dp, vertical = 16.dp),
        )
        Row(
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                Icons.Filled.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Text(
                "Braucht die KI-Deutung. Claudes Texte werden nur nachts auf dem Handy gemerkt und nach dem " +
                    "Bericht gelöscht.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    when (openDialog) {
        "quietStart" -> TimeDialog(
            title = "Ruhezeit von",
            initialMinutes = settings.quietStart,
            onConfirm = { minutes ->
                settings.setQuietStart(minutes)
                openDialog = null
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
    }
}

@Composable
private fun Uhrzeit(minuten: Int) {
    Text(
        Ruhezeit.format(minuten),
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
    )
}
