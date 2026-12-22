package de.yorrick.appvorleser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
fun AnsagenScreen(settings: SettingsState, onBack: () -> Unit) {
    Unterseite(title = "Ansagen", onBack = onBack) {
        SectionTitle("Wann vorlesen")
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
                SwitchRow(
                    shape = shape,
                    title = "Mehrere zusammenfassen",
                    subtitle = "Eine Ansage für alles innerhalb von 3 Sekunden",
                    checked = settings.batchEnabled,
                    onChange = settings::setBatchEnabled,
                )
            }
            row { shape ->
                SwitchRow(
                    shape = shape,
                    title = "Umdrehen stoppt die Ansage",
                    subtitle = "Handy mit dem Display nach unten hinlegen",
                    checked = settings.umdrehenStoppt,
                    onChange = settings::setUmdrehenStoppt,
                )
            }
        }

        SectionTitle("Was vorlesen")
        SettingsGroup {
            row { shape ->
                SwitchRow(
                    shape = shape,
                    title = "Inhalt mit vorlesen",
                    subtitle = "Aus: nur ein kurzer Hinweis",
                    checked = settings.readContent,
                    onChange = settings::setReadContent,
                )
            }
            row { shape ->
                SwitchRow(
                    shape = shape,
                    title = "Thema nennen",
                    subtitle = if (settings.readContent) {
                        "Ist im Inhalt schon enthalten"
                    } else {
                        "Bei Claude ein Stichwort anhängen, z. B. „…, Thema App-Vorleser“"
                    },
                    checked = settings.claudeThema,
                    onChange = settings::setClaudeThema,
                    enabled = !settings.readContent,
                )
            }
        }

        SectionTitle("So klingt es bei Claude")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Beispiel("Freigabe", "„Claude braucht deine Freigabe.“", wichtig = true)
            Beispiel("Rückfrage", "„Claude hat eine Rückfrage.“", wichtig = true)
            Beispiel("Fertig", "„Claude ist fertig.“", wichtig = false)
            Beispiel("Hinweis", "„Hinweis von Claude.“", wichtig = false)
        }
    }
}

/** Ein fester Satz mit farbigem Schild; [wichtig] hebt das hervor, was eine Reaktion braucht. */
@Composable
private fun Beispiel(art: String, satz: String, wichtig: Boolean) {
    val farben = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            art,
            style = MaterialTheme.typography.labelMedium,
            color = if (wichtig) farben.onPrimary else farben.onSecondaryContainer,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .alignByBaseline()
                .width(80.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (wichtig) farben.primary else farben.secondaryContainer)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
        Text(
            satz,
            style = MaterialTheme.typography.bodyMedium,
            fontStyle = FontStyle.Italic,
            modifier = Modifier.alignByBaseline(),
        )
    }
}
