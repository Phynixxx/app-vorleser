package de.yorrick.appvorleser

import android.os.Build
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun SystemScreen(
    settings: SettingsState,
    granted: Boolean,
    update: UpdateUi,
    actions: ScreenActions,
    onOpenVerlauf: () -> Unit,
    onBack: () -> Unit,
) {
    val verbunden by VorleserService.verbundenFlow.collectAsState()

    Unterseite(title = "System", onBack = onBack) {
        // Farben vom Hintergrundbild gibt es erst ab Android 12
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SectionTitle("Darstellung")
            SettingsGroup {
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
        }

        SectionTitle("Android")
        SettingsGroup {
            row { shape ->
                ClickRow(
                    shape = shape,
                    title = "Zugriff auf Benachrichtigungen",
                    subtitle = when {
                        !granted -> "Fehlt, antippen zum Erlauben"
                        verbunden -> "Aktiv · Dienst verbunden"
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                row { shape ->
                    ClickRow(
                        shape = shape,
                        title = "Schnellschalter hinzufügen",
                        subtitle = "Vorleser in den Schnelleinstellungen an- und ausschalten",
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
        }

        SectionTitle("Fehlersuche")
        SettingsGroup {
            row { shape ->
                ClickRow(
                    shape = shape,
                    title = "Letzte Benachrichtigungen",
                    subtitle = "Was vorgelesen wurde und warum nicht",
                    onClick = onOpenVerlauf,
                )
            }
        }

        SectionTitle("App")
        SettingsGroup {
            row { shape ->
                val phase = update.state.phase
                ClickRow(
                    shape = shape,
                    title = "Version ${update.versionName}",
                    subtitle = update.state.message.takeIf { update.state.release == null } ?: "Nach Updates suchen",
                    onClick = actions.checkUpdate,
                    enabled = phase != UpdateController.Phase.CHECKING &&
                        phase != UpdateController.Phase.DOWNLOADING,
                    // Während Prüfen und Laden nicht ausgrauen, die Zeile zeigt dabei den Stand
                    gedaempft = false,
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
        if (update.state.release != null) {
            UpdateCard(update = update, onInstall = actions.installUpdate)
        }
    }
}
