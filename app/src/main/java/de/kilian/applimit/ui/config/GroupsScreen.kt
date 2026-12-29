package de.kilian.applimit.ui.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.kilian.applimit.data.config.AppGroup
import de.kilian.applimit.data.config.ConfigurationSnapshot
import de.kilian.applimit.data.config.MonitoredApp

@Composable
internal fun GroupsScreen(
    state: ConfigurationSnapshot,
    actions: ConfigurationUiActions,
    onOpenApps: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var createDialogOpen by rememberSaveable { mutableStateOf(false) }
    var renameGroup by remember { mutableStateOf<AppGroup?>(null) }
    var deleteGroup by remember { mutableStateOf<AppGroup?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            ScreenHeader(
                title = "Gruppen",
                subtitle = "Eine App kann höchstens einer Gruppe angehören. Beim Zuordnen zu einer neuen Gruppe wird sie aus der bisherigen gelöst.",
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { createDialogOpen = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Neue Gruppe anlegen")
            }
        }

        if (state.apps.isEmpty()) {
            item {
                ActionInfoCard(
                    message = "Wähle zuerst mindestens eine überwachte App aus.",
                    actionLabel = "Zur App-Auswahl",
                    onAction = onOpenApps,
                )
            }
        } else if (state.groups.isEmpty()) {
            item { InfoCard("Noch keine Gruppe angelegt.") }
        }
        items(
            items = state.groups,
            key = AppGroup::id,
        ) { group ->
            GroupCard(
                group = group,
                groups = state.groups,
                apps = state.apps,
                onRename = { renameGroup = group },
                onDelete = { deleteGroup = group },
                onAssignmentChange = actions.assignAppToGroup,
            )
        }

        val count = state.apps.count { it.groupId == null }
        if (count > 0) {
            item {
                Text(
                    text = "$count ${if (count == 1) "App ist" else "Apps sind"} keiner Gruppe zugeordnet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (createDialogOpen) {
        NameDialog(
            title = "Neue Gruppe",
            initialValue = "",
            confirmLabel = "Anlegen",
            takenNames = state.groups.map(AppGroup::name),
            onDismiss = { createDialogOpen = false },
            onConfirm = { name ->
                actions.createGroup(name)
                createDialogOpen = false
            },
        )
    }

    renameGroup?.let { group ->
        NameDialog(
            title = "Gruppe umbenennen",
            initialValue = group.name,
            confirmLabel = "Speichern",
            takenNames = state.groups.map(AppGroup::name) - group.name,
            onDismiss = { renameGroup = null },
            onConfirm = { name ->
                actions.renameGroup(group.id, name)
                renameGroup = null
            },
        )
    }

    deleteGroup?.let { group ->
        ConfirmDialog(
            title = "„${group.name}“ löschen?",
            text = "Die Apps bleiben überwacht, werden aber aus der Gruppe gelöst. Limits dieser Gruppe werden entfernt.",
            confirmLabel = "Löschen",
            onDismiss = { deleteGroup = null },
            onConfirm = { actions.deleteGroup(group.id) },
        )
    }
}

@Composable
private fun GroupCard(
    group: AppGroup,
    groups: List<AppGroup>,
    apps: List<MonitoredApp>,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onAssignmentChange: (String, Long?) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val memberCount = apps.count { it.groupId == group.id }
                    Text(
                        text = "$memberCount ${if (memberCount == 1) "App" else "Apps"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onRename) { Text("Umbenennen") }
                TextButton(onClick = onDelete) { Text("Löschen") }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            apps.forEach { app ->
                val assignedHere = app.groupId == group.id
                val otherGroupName = app.groupId
                    ?.takeUnless { it == group.id }
                    ?.let { id -> groups.firstOrNull { it.id == id }?.name }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.label, style = MaterialTheme.typography.bodyLarge)
                        if (otherGroupName != null) {
                            Text(
                                text = "Derzeit: $otherGroupName",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Checkbox(
                        checked = assignedHere,
                        onCheckedChange = { checked ->
                            onAssignmentChange(app.packageName, if (checked) group.id else null)
                        },
                        modifier = Modifier.semantics {
                            contentDescription = "${app.label} der Gruppe ${group.name} zuordnen"
                        },
                    )
                }
            }
        }
    }
}
