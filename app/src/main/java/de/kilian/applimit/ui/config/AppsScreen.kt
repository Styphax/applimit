package de.kilian.applimit.ui.config

import android.widget.ImageView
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import de.kilian.applimit.data.config.ConfigurationSnapshot
import de.kilian.applimit.data.config.LimitTarget
import de.kilian.applimit.data.config.MonitoredApp

@Composable
internal fun AppSelectionScreen(
    state: ConfigurationSnapshot,
    launcherApps: List<LauncherAppUi>,
    loading: Boolean,
    error: String?,
    onStartMonitoring: (packageName: String, label: String) -> Unit,
    onStopMonitoring: (packageName: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var appToRemove by remember { mutableStateOf<MonitoredApp?>(null) }
    val monitoredByPackage = state.apps.associateBy(MonitoredApp::packageName)
    val installedPackages = remember(launcherApps) {
        launcherApps.mapTo(mutableSetOf(), LauncherAppUi::packageName)
    }
    val allApps = remember(launcherApps, state.apps) {
        launcherApps + state.apps
            .filterNot { it.packageName in installedPackages }
            .map { LauncherAppUi(it.packageName, it.label, icon = null) }
    }
    val normalizedQuery = query.trim()
    val filteredApps = remember(allApps, normalizedQuery) {
        allApps.filter { app ->
            app.label.contains(normalizedQuery, ignoreCase = true) ||
                app.packageName.contains(normalizedQuery, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ScreenHeader(
                title = "Überwachte Apps",
                subtitle = "Wähle alle Apps aus, für die du Limits konfigurieren möchtest.",
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Apps durchsuchen") },
                placeholder = { Text("Name oder Paketname") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "${state.apps.size} ausgewählt · ${allApps.size} Launcher-Apps",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (loading) {
            item { InfoCard("Launcher-Apps werden geladen …") }
        } else if (error != null) {
            item { ErrorCard(error) }
        } else if (filteredApps.isEmpty()) {
            item {
                InfoCard(
                    if (query.isBlank()) "Keine Launcher-Apps gefunden."
                    else "Keine App passt zu „$query“.",
                )
            }
        } else {
            items(
                items = filteredApps,
                key = LauncherAppUi::packageName,
            ) { app ->
                val monitoredApp = monitoredByPackage[app.packageName]
                AppSelectionCard(
                    app = app,
                    selected = monitoredApp != null,
                    noLongerInstalled = app.packageName !in installedPackages,
                    onSelectedChange = {
                        val target = LimitTarget.App(app.packageName)
                        when {
                            monitoredApp == null -> onStartMonitoring(app.packageName, app.label)
                            monitoredApp.groupId != null ||
                                state.limitRules.any { it.target == target } ->
                                appToRemove = monitoredApp
                            else -> onStopMonitoring(app.packageName)
                        }
                    },
                )
            }
        }
    }

    appToRemove?.let { app ->
        ConfirmDialog(
            title = "${app.label} nicht mehr überwachen?",
            text = "Limits und Gruppenzuordnung dieser App werden entfernt. Die bisherige Statistik bleibt erhalten.",
            confirmLabel = "Entfernen",
            onDismiss = { appToRemove = null },
            onConfirm = { onStopMonitoring(app.packageName) },
        )
    }
}

@Composable
private fun AppSelectionCard(
    app: LauncherAppUi,
    selected: Boolean,
    noLongerInstalled: Boolean,
    onSelectedChange: (Boolean) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
        ),
        shape = RoundedCornerShape(18.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(app)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (noLongerInstalled) {
                    Text(
                        text = "Nicht mehr als Launcher-App gefunden",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            Checkbox(
                checked = selected,
                onCheckedChange = onSelectedChange,
                modifier = Modifier.semantics {
                    contentDescription = "${app.label} überwachen"
                },
            )
        }
    }
}

@Composable
private fun AppIcon(app: LauncherAppUi) {
    if (app.icon == null) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clearAndSetSemantics { },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = app.label.firstOrNull()?.uppercase() ?: "?",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        }
    } else {
        AndroidView(
            factory = { context ->
                ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                }
            },
            update = { imageView -> imageView.setImageDrawable(app.icon) },
            modifier = Modifier.size(46.dp),
        )
    }
}
