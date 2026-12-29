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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.kilian.applimit.data.config.ConfigurationSnapshot
import de.kilian.applimit.data.config.LimitRule
import de.kilian.applimit.data.config.LimitRuleType
import de.kilian.applimit.data.config.LimitTarget
import de.kilian.applimit.data.config.UsagePlan
import java.util.Locale

@Composable
internal fun LimitsScreen(
    state: ConfigurationSnapshot,
    onSaveLimits: (Long, LimitTarget, List<LimitRule>) -> Unit,
    onOpenPlans: () -> Unit,
    onOpenApps: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedPlanId by rememberSaveable { mutableStateOf<Long?>(null) }
    var editingTarget by remember { mutableStateOf<LimitTarget?>(null) }

    val planId = (state.plans.firstOrNull { it.id == selectedPlanId } ?: state.plans.firstOrNull())?.id
    val targets = state.groups.map { LimitTarget.Group(it.id) } +
        state.apps.map { LimitTarget.App(it.packageName) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ScreenHeader(
                title = "Limits",
                subtitle = "Konfiguriere Öffnungen, Minuten und eine optionale erlaubte Nutzungszeit pro Plan. Es gilt jeweils der Plan des heutigen Wochentags.",
            )
        }

        when {
            planId == null -> item {
                ActionInfoCard(
                    message = "Lege zuerst eine vollständige Wochentagsaufteilung an.",
                    actionLabel = "Zu den Plänen",
                    onAction = onOpenPlans,
                )
            }
            targets.isEmpty() -> item {
                ActionInfoCard(
                    message = "Wähle zuerst mindestens eine überwachte App aus.",
                    actionLabel = "Zur App-Auswahl",
                    onAction = onOpenApps,
                )
            }
            else -> {
                item {
                    Text(
                        text = "Plan auswählen",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.plans, key = UsagePlan::id) { plan ->
                            FilterChip(
                                selected = plan.id == planId,
                                onClick = { selectedPlanId = plan.id },
                                label = { Text(plan.name) },
                            )
                        }
                    }
                }

                items(
                    items = targets,
                    key = LimitTarget::storageKey,
                ) { target ->
                    LimitTargetCard(
                        target = target,
                        label = state.targetLabel(target),
                        rules = state.limitRules.filter { it.planId == planId && it.target == target },
                        onEdit = { editingTarget = target },
                    )
                }
            }
        }
    }

    val target = editingTarget
    if (planId != null && target != null) {
        LimitEditorDialog(
            planId = planId,
            target = target,
            targetLabel = state.targetLabel(target),
            rules = state.limitRules.filter { it.planId == planId && it.target == target },
            onDismiss = { editingTarget = null },
            onSave = { rules ->
                onSaveLimits(planId, target, rules)
                editingTarget = null
            },
        )
    }
}

@Composable
private fun LimitTargetCard(
    target: LimitTarget,
    label: String,
    rules: List<LimitRule>,
    onEdit: () -> Unit,
) {
    val openings = rules.firstOrNull { it.type == LimitRuleType.OPENINGS }?.value
    val minutes = rules.firstOrNull { it.type == LimitRuleType.MINUTES }?.value
    val window = rules.firstOrNull { it.type == LimitRuleType.TIME_WINDOW }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = when (target) {
                    is LimitTarget.App -> "App"
                    is LimitTarget.Group -> "Gruppe · gemeinsames Budget"
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (openings == null && minutes == null && window == null) {
                Text(
                    text = "Noch kein Limit",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                if (openings != null) Text("$openings Öffnungen pro Tag")
                if (minutes != null) Text("$minutes Minuten pro Tag")
                if (window != null && window.endMinute != null) {
                    Text("Erlaubt ${formatMinute(window.value)}–${formatMinute(window.endMinute)}")
                }
            }
            OutlinedButton(
                onClick = onEdit,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Limit bearbeiten")
            }
        }
    }
}

@Composable
private fun LimitEditorDialog(
    planId: Long,
    target: LimitTarget,
    targetLabel: String,
    rules: List<LimitRule>,
    onDismiss: () -> Unit,
    onSave: (List<LimitRule>) -> Unit,
) {
    val openingRule = rules.firstOrNull { it.type == LimitRuleType.OPENINGS }
    val minuteRule = rules.firstOrNull { it.type == LimitRuleType.MINUTES }
    val windowRule = rules.firstOrNull { it.type == LimitRuleType.TIME_WINDOW }
    var openingsText by remember(targetLabel, rules) {
        mutableStateOf(openingRule?.value?.toString().orEmpty())
    }
    var minutesText by remember(targetLabel, rules) {
        mutableStateOf(minuteRule?.value?.toString().orEmpty())
    }
    var windowEnabled by remember(targetLabel, rules) { mutableStateOf(windowRule != null) }
    var startText by remember(targetLabel, rules) {
        mutableStateOf(formatMinute(windowRule?.value ?: 9 * 60))
    }
    var endText by remember(targetLabel, rules) {
        mutableStateOf(formatMinute(windowRule?.endMinute ?: 22 * 60))
    }

    val openings = openingsText.toIntOrNull()
    val minutes = minutesText.toIntOrNull()
    val startMinute = parseMinute(startText, allowEndOfDay = false)
    val endMinute = parseMinute(endText, allowEndOfDay = true)
    val openingsValid = openingsText.isBlank() || (openings != null && openings > 0)
    val minutesValid = minutesText.isBlank() || (minutes != null && minutes in 1..1_440)
    val windowValid = !windowEnabled || (
        startMinute != null && endMinute != null && startMinute < endMinute
        )
    val valid = openingsValid && minutesValid && windowValid

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(targetLabel) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 600.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Leere Felder bedeuten: kein Limit dieses Typs.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = openingsText,
                    onValueChange = { openingsText = it.filter(Char::isDigit) },
                    label = { Text("Öffnungen pro Tag") },
                    singleLine = true,
                    isError = !openingsValid,
                    supportingText = if (!openingsValid) {
                        { Text("Mindestens 1 Öffnung") }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = minutesText,
                    onValueChange = { minutesText = it.filter(Char::isDigit) },
                    label = { Text("Minuten pro Tag") },
                    singleLine = true,
                    isError = !minutesValid,
                    supportingText = if (!minutesValid) {
                        { Text("1 bis 1.440 Minuten") }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Erlaubte Nutzungszeit",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = "Außerhalb dieses Fensters gesperrt",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Checkbox(
                        checked = windowEnabled,
                        onCheckedChange = { windowEnabled = it },
                        modifier = Modifier.semantics {
                            contentDescription = "Zeitfenster aktivieren"
                        },
                    )
                }
                if (windowEnabled) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = startText,
                            onValueChange = { startText = it.take(5) },
                            label = { Text("Von") },
                            placeholder = { Text("09:00") },
                            singleLine = true,
                            isError = !windowValid,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = endText,
                            onValueChange = { endText = it.take(5) },
                            label = { Text("Bis") },
                            placeholder = { Text("22:00") },
                            singleLine = true,
                            isError = !windowValid,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (!windowValid) {
                        Text(
                            text = "Gültiges Fenster im Format HH:mm, z. B. 09:00–22:00.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        listOfNotNull(
                            openings?.let { LimitRule(planId, target, LimitRuleType.OPENINGS, it) },
                            minutes?.let { LimitRule(planId, target, LimitRuleType.MINUTES, it) },
                            startMinute?.takeIf { windowEnabled }?.let {
                                LimitRule(planId, target, LimitRuleType.TIME_WINDOW, it, endMinute)
                            },
                        ),
                    )
                },
                enabled = valid,
            ) {
                Text("Speichern")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}

private fun ConfigurationSnapshot.targetLabel(target: LimitTarget): String =
    labelOf(target) ?: target.storageId

private fun formatMinute(minute: Int): String {
    if (minute == 1_440) return "24:00"
    return String.format(Locale.GERMANY, "%02d:%02d", minute / 60, minute % 60)
}

private fun parseMinute(value: String, allowEndOfDay: Boolean): Int? {
    val parts = value.trim().split(':')
    if (parts.size != 2) return null
    val hour = parts[0].toIntOrNull() ?: return null
    val minute = parts[1].toIntOrNull() ?: return null
    if (allowEndOfDay && hour == 24 && minute == 0) return 1_440
    if (hour !in 0..23 || minute !in 0..59) return null
    return hour * 60 + minute
}
