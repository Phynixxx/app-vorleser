package de.yorrick.appvorleser

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(
    settings: SettingsState,
    apps: List<AppEntry>?,
    onBack: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    // Die Zuordnung zu „Ausgewählt“ und „Alle Apps“ gilt beim Öffnen der Seite und springt beim Antippen nicht
    val initiallySelected = remember { settings.selected }
    val sorted = remember(apps) { apps?.sortedBy { it.label.lowercase() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Apps") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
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
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("App suchen") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                    shape = CircleShape,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
                Text(
                    "Haken: wird vorgelesen. KI: darf zum Deuten an Gemini gehen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }

            if (sorted == null) {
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
                val filtered = if (q.isEmpty()) sorted else sorted.filter { it.label.contains(q, ignoreCase = true) }
                val chosen = filtered.filter { it.pkg in initiallySelected }
                val others = filtered.filter { it.pkg !in initiallySelected }

                if (chosen.isNotEmpty()) {
                    item { SectionTitle("Ausgewählt") }
                    groupedItems(chosen, key = { it.pkg }) { app, shape ->
                        AppRow(app, shape, settings)
                    }
                }
                if (others.isNotEmpty()) {
                    item { SectionTitle("Alle Apps") }
                    groupedItems(others, key = { it.pkg }) { app, shape ->
                        AppRow(app, shape, settings)
                    }
                }
                if (filtered.isEmpty()) {
                    item {
                        Text(
                            "Keine App gefunden",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppRow(app: AppEntry, shape: Shape, settings: SettingsState) {
    val checked = app.pkg in settings.selected
    val aiAllowed = app.pkg in settings.aiPackages
    RowContainer(
        shape = shape,
        modifier = Modifier.toggleable(
            value = checked,
            role = Role.Checkbox,
            onValueChange = { settings.setAppEnabled(app.pkg, it) },
        ),
    ) {
        AppIcon(app)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(app.label, style = MaterialTheme.typography.bodyLarge)
            if (checked) {
                Text(
                    if (aiAllowed) "mit KI" else "ohne KI",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (checked) {
            FilterChip(
                selected = aiAllowed,
                onClick = { settings.setAiAllowed(app.pkg, !aiAllowed) },
                label = { Text("KI") },
                modifier = Modifier.semantics { contentDescription = "KI für ${app.label}" },
                leadingIcon = if (aiAllowed) {
                    {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(FilterChipDefaults.IconSize),
                        )
                    }
                } else {
                    null
                },
            )
            Spacer(Modifier.width(8.dp))
        }
        Checkbox(checked = checked, onCheckedChange = null)
    }
}
