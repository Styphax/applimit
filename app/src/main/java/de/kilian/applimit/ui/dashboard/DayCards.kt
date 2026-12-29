package de.kilian.applimit.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.kilian.applimit.data.config.LimitTarget
import de.kilian.applimit.domain.DashboardDaySummary
import de.kilian.applimit.domain.DashboardTargetSummary
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateSelector(
    date: LocalDate,
    today: LocalDate,
    onSelectDate: (LocalDate) -> Unit,
) {
    var showPicker by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(onClick = { onSelectDate(date.minusDays(1)) }) { Text("‹") }
        OutlinedButton(
            onClick = { showPicker = true },
            modifier = Modifier.weight(1f),
        ) {
            Text(if (date == today) "Heute · ${formatDate(date)}" else formatDate(date))
        }
        OutlinedButton(
            onClick = { onSelectDate(date.plusDays(1)) },
            enabled = date < today,
        ) { Text("›") }
    }

    if (showPicker) {
        val todayMillis = today.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val state = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                    utcTimeMillis <= todayMillis
            },
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        state.selectedDateMillis?.let { millis ->
                            onSelectDate(
                                Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate(),
                            )
                        }
                        showPicker = false
                    },
                ) { Text("Übernehmen") }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) { Text("Abbrechen") }
            },
        ) {
            DatePicker(state = state)
        }
    }
}

@Composable
internal fun TargetDayCard(summary: DashboardTargetSummary) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (summary.highlighted) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
        ),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = summary.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (summary.target is LimitTarget.Group) {
                        Text(
                            text = "Gruppe · ${summary.memberCount} ${if (summary.memberCount == 1) "App" else "Apps"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    text = "${formatDuration(summary.durationMillis)} · ${summary.openings}×",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
            }

            MetricProgress(
                label = "Nutzungszeit",
                usedLabel = formatDuration(summary.durationMillis),
                used = summary.durationMillis.toFloat(),
                baseLimit = summary.minuteLimit,
                grant = summary.grantedMinutes,
                unit = "Min",
                limitScale = 60_000f,
            )
            MetricProgress(
                label = "Öffnungen",
                usedLabel = summary.openings.toString(),
                used = summary.openings.toFloat(),
                baseLimit = summary.openingLimit,
                grant = summary.grantedOpenings,
                unit = "Öffn.",
                limitScale = 1f,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    summary.blocks?.let { "Blockiert: $it" } ?: "Blockiert: nicht erfasst",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Verlängert: ${summary.extensions}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun MetricProgress(
    label: String,
    usedLabel: String,
    used: Float,
    baseLimit: Int?,
    grant: Int,
    unit: String,
    limitScale: Float,
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(
                text = if (baseLimit == null) "$usedLabel · kein Limit" else {
                    "$usedLabel / ${baseLimit + grant} $unit"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (baseLimit != null) {
            val effective = (baseLimit + grant).coerceAtLeast(1) * limitScale
            LinearProgressIndicator(
                progress = { (used / effective).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(8.dp)),
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
            if (grant > 0) {
                Text(
                    text = "Basis $baseLimit $unit + $grant $unit Verlängerung",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
internal fun UnmonitoredSection(summary: DashboardDaySummary) {
    var expanded by rememberSaveable(summary.date.toString()) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        TextButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                "Nicht überwacht, aber getrackt (${summary.unmonitoredApps.size}) ${if (expanded) "▲" else "▼"}",
            )
        }
        if (expanded) {
            if (summary.unmonitoredApps.isEmpty()) {
                Text(
                    "Keine weiteren getrackten Apps an diesem Tag.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                summary.unmonitoredApps.forEach { app ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label, fontWeight = FontWeight.SemiBold)
                                if (app.label != app.packageName) {
                                    Text(
                                        app.packageName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Text("${formatDuration(app.durationMillis)} · ${app.openings}×")
                        }
                    }
                }
            }
        }
    }
}
