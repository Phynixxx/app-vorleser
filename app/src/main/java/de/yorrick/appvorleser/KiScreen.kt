package de.yorrick.appvorleser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KiScreen(
    settings: SettingsState,
    apps: List<AppEntry>?,
    aiStatus: String?,
    onGetKey: () -> Unit,
    onKeyRemoved: () -> Unit,
    onOpenApps: () -> Unit,
    onBack: () -> Unit,
) {
    // Der Schlüssel selbst wird bewusst nicht mit rememberSaveable gesichert
    var editing by rememberSaveable { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    val saved = settings.apiKey
    val showField = saved.isBlank() || editing

    val aiApps = apps
        ?.filter { it.pkg in settings.selected && it.pkg in settings.aiPackages }
        ?.sortedBy { it.label.lowercase() }
        .orEmpty()

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Schlüssel entfernen?") },
            text = {
                Text(
                    "Ohne Schlüssel liest die App wieder die einfache Ansage vor. " +
                        "Du kannst jederzeit einen neuen eintragen."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    settings.setApiKey("")
                    draft = ""
                    editing = false
                    onKeyRemoved()
                }) { Text("Entfernen") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text("Abbrechen") }
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("KI-Deutung") },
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
            SettingsGroup(Modifier.padding(top = 12.dp)) {
                row { shape ->
                    SwitchRow(
                        shape = shape,
                        title = "Mit Gemini deuten",
                        subtitle = "Kostenlos, braucht Internet",
                        checked = settings.aiEnabled,
                        onChange = settings::setAiEnabled,
                    )
                }
            }

            SectionTitle("Schlüssel")
            SettingsGroup {
                row { shape ->
                    if (showField) {
                        RowContainer(shape) {
                            Column(Modifier.weight(1f)) {
                                OutlinedTextField(
                                    value = draft,
                                    onValueChange = { draft = it },
                                    label = { Text("Gemini-API-Schlüssel") },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (saved.isNotBlank()) {
                                        TextButton(onClick = { editing = false; draft = "" }) { Text("Abbrechen") }
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Button(
                                        onClick = {
                                            settings.setApiKey(draft)
                                            editing = false
                                            draft = ""
                                        },
                                        enabled = draft.isNotBlank(),
                                    ) { Text("Speichern") }
                                }
                            }
                        }
                    } else {
                        RowContainer(shape) {
                            Column(Modifier.weight(1f)) {
                                Text("Gemini-API-Schlüssel", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "Gespeichert, endet auf …${saved.takeLast(3)}. Bleibt nur auf deinem Handy.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(onClick = { confirmRemove = true }) { Text("Entfernen") }
                                    Spacer(Modifier.width(8.dp))
                                    OutlinedButton(onClick = { draft = ""; editing = true }) { Text("Ändern") }
                                }
                            }
                        }
                    }
                }
                row { shape ->
                    ClickRow(
                        shape = shape,
                        title = "Kostenlosen Schlüssel holen",
                        subtitle = "Öffnet Google AI Studio",
                        onClick = onGetKey,
                    )
                }
            }
            if (aiStatus != null) {
                Text(
                    aiStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
                )
            }

            SectionTitle("So klingt es")
            SettingsGroup {
                row { shape -> ExampleRow(shape, "Claude wartet auf deine Erlaubnis", "„Claude braucht deine Freigabe.“") }
                row { shape -> ExampleRow(shape, "Claude wartet auf dich", "„Claude hat eine Rückfrage.“") }
                row { shape -> ExampleRow(shape, "Claude hat die Aufgabe erledigt", "„Claude ist fertig.“") }
                row { shape -> ExampleRow(shape, "Claude informiert", "„Hinweis von Claude.“") }
                row { shape -> ExampleRow(shape, "Erinnerung, z. B. von YAZIO", "„Denk dran, etwas zu trinken.“") }
                row { shape ->
                    RowContainer(shape) {
                        Text(
                            "Typische Erinnerungen erkennt die App auch ohne KI.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            SectionTitle("Apps mit KI")
            SettingsGroup {
                if (apps == null) {
                    row { shape ->
                        SettingsRow(shape = shape, title = "Apps werden geladen …")
                    }
                } else if (aiApps.isEmpty()) {
                    row { shape ->
                        ClickRow(
                            shape = shape,
                            title = "Keine App mit KI-Haken",
                            subtitle = "Antippen, um Apps auszuwählen",
                            onClick = onOpenApps,
                        )
                    }
                } else {
                    aiApps.forEach { app ->
                        row { shape ->
                            ClickRow(
                                shape = shape,
                                title = app.label,
                                subtitle = null,
                                onClick = onOpenApps,
                                leading = { AppIcon(app) },
                            )
                        }
                    }
                }
            }
            Text(
                "Andere Apps gehen nie an Google, solange ihr KI-Haken fehlt.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
            )

            Row(
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(20.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    Icons.Filled.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    "Im kostenlosen Modell darf Google die Texte zur Verbesserung nutzen. " +
                        "Ohne Internet gibt es die einfache Ansage.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ExampleRow(shape: Shape, label: String, example: String) {
    RowContainer(shape) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                example,
                style = MaterialTheme.typography.bodyLarge,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
