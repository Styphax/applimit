package de.kilian.applimit.ui.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import de.kilian.applimit.data.config.ConfigurationSnapshot
import de.kilian.applimit.data.config.PlanInput
import de.kilian.applimit.data.config.UsagePlan
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

internal data class EditablePlan(
    val localKey: String,
    val id: Long?,
    val name: String,
    val weekdays: Set<DayOfWeek>,
)

@Composable
internal fun PlansScreen(
    state: ConfigurationSnapshot,
    drafts: List<EditablePlan>,
    onDraftsChange: (List<EditablePlan>) -> Unit,
    onReplacePlans: (List<PlanInput>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var nameDialogPlan by remember { mutableStateOf<EditablePlan?>(null) }
    var creatingPlan by rememberSaveable { mutableStateOf(false) }
    var confirmingDeletion by remember { mutableStateOf(false) }

    val missingDays = DayOfWeek.entries.filter { day -> drafts.none { day in it.weekdays } }
    val namesUnique = drafts.distinctBy { it.name.lowercase(Locale.ROOT) }.size == drafts.size
    val complete = missingDays.isEmpty() && namesUnique
    val hasChanges = drafts != state.plans.toEditablePlans()
    val deletedPlansWithLimits = state.plans.filter { plan ->
        drafts.none { it.id == plan.id } && state.limitRules.any { it.planId == plan.id }
    }

    fun save() {
        onReplacePlans(drafts.map { PlanInput(it.id, it.name, it.weekdays) })
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            ScreenHeader(
                title = "Wochentagspläne",
                subtitle = "Jeder Wochentag muss genau einem Plan gehören. Eine neue Auswahl überträgt den Tag automatisch.",
            )
            Spacer(Modifier.height(16.dp))
            if (drafts.isEmpty()) {
                OutlinedButton(
                    onClick = {
                        onDraftsChange(
                            listOf(
                                newPlan("Mo–Fr", WORKDAYS),
                                newPlan("Sa–So", WEEKEND),
                            ),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Vorlage Mo–Fr / Sa–So verwenden")
                }
                Spacer(Modifier.height(8.dp))
            }
            Button(
                onClick = { creatingPlan = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Plan hinzufügen")
            }
        }

        item {
            PartitionStatusCard(
                missingDays = missingDays,
                namesUnique = namesUnique,
            )
        }

        items(
            items = drafts,
            key = EditablePlan::localKey,
        ) { plan ->
            PlanCard(
                plan = plan,
                onRename = { nameDialogPlan = plan },
                onDelete = { onDraftsChange(drafts - plan) },
                onRemoveDay = { day ->
                    onDraftsChange(
                        drafts.map { if (it == plan) it.copy(weekdays = it.weekdays - day) else it },
                    )
                },
                onAssignWeekdays = { days ->
                    onDraftsChange(
                        drafts.map {
                            it.copy(weekdays = if (it == plan) it.weekdays + days else it.weekdays - days)
                        },
                    )
                },
            )
        }

        item {
            Button(
                onClick = {
                    if (deletedPlansWithLimits.isEmpty()) save() else confirmingDeletion = true
                },
                enabled = complete && hasChanges,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp),
            ) {
                Text(if (complete && !hasChanges) "Pläne gespeichert" else "Pläne speichern")
            }
            if (!complete) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Speichern ist erst möglich, wenn jeder Wochentag vergeben und jeder Planname eindeutig ist.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }

    if (creatingPlan) {
        NameDialog(
            title = "Plan hinzufügen",
            initialValue = "",
            confirmLabel = "Hinzufügen",
            onDismiss = { creatingPlan = false },
            onConfirm = { name ->
                onDraftsChange(drafts + newPlan(name, emptySet()))
                creatingPlan = false
            },
        )
    }

    nameDialogPlan?.let { plan ->
        NameDialog(
            title = "Plan umbenennen",
            initialValue = plan.name,
            confirmLabel = "Speichern",
            onDismiss = { nameDialogPlan = null },
            onConfirm = { name ->
                onDraftsChange(drafts.map { if (it == plan) it.copy(name = name) else it })
                nameDialogPlan = null
            },
        )
    }

    if (confirmingDeletion) {
        ConfirmDialog(
            title = "Limits mitlöschen?",
            text = "Mit diesen Plänen werden auch ihre Limits gelöscht: ${deletedPlansWithLimits.joinToString { it.name }}.",
            confirmLabel = "Löschen und speichern",
            onDismiss = { confirmingDeletion = false },
            onConfirm = ::save,
        )
    }
}

@Composable
private fun PartitionStatusCard(
    missingDays: List<DayOfWeek>,
    namesUnique: Boolean,
) {
    val complete = missingDays.isEmpty() && namesUnique
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (complete) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.errorContainer
            },
        ),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = if (complete) "Woche vollständig" else "Aufteilung unvollständig",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (missingDays.isNotEmpty()) {
                Text("Fehlend: ${missingDays.joinToString { it.shortGerman() }}")
            }
            if (!namesUnique) {
                Text("Plannamen müssen eindeutig sein.")
            }
        }
    }
}

@Composable
private fun PlanCard(
    plan: EditablePlan,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onRemoveDay: (DayOfWeek) -> Unit,
    onAssignWeekdays: (Set<DayOfWeek>) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = plan.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(onClick = onRename) { Text("Umbenennen") }
                TextButton(onClick = onDelete) { Text("Löschen") }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(DayOfWeek.entries, key = DayOfWeek::name) { day ->
                    val selected = day in plan.weekdays
                    FilterChip(
                        selected = selected,
                        onClick = { if (selected) onRemoveDay(day) else onAssignWeekdays(setOf(day)) },
                        label = { Text(day.shortGerman()) },
                        modifier = Modifier.semantics {
                            contentDescription = "${day.longGerman()} dem Plan ${plan.name} zuordnen"
                        },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onAssignWeekdays(WORKDAYS) }) { Text("Mo–Fr zuordnen") }
                TextButton(onClick = { onAssignWeekdays(WEEKEND) }) { Text("Sa–So zuordnen") }
            }
        }
    }
}

private val WORKDAYS = DayOfWeek.entries.take(5).toSet()
private val WEEKEND = DayOfWeek.entries.drop(5).toSet()

private fun newPlan(name: String, weekdays: Set<DayOfWeek>) =
    EditablePlan(localKey = UUID.randomUUID().toString(), id = null, name = name, weekdays = weekdays)

internal fun List<UsagePlan>.toEditablePlans(): List<EditablePlan> = map { plan ->
    EditablePlan(
        localKey = "persisted:${plan.id}",
        id = plan.id,
        name = plan.name,
        weekdays = plan.weekdays,
    )
}

private fun DayOfWeek.shortGerman(): String =
    getDisplayName(TextStyle.SHORT_STANDALONE, Locale.GERMANY)

private fun DayOfWeek.longGerman(): String = getDisplayName(TextStyle.FULL, Locale.GERMANY)
