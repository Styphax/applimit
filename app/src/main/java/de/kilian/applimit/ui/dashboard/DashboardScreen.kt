package de.kilian.applimit.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.kilian.applimit.data.config.ConfigurationSnapshot
import de.kilian.applimit.data.config.LimitTarget
import de.kilian.applimit.data.usage.DailyCounterEntity
import de.kilian.applimit.data.usage.FrictionEventEntity
import de.kilian.applimit.data.usage.UsageRepository
import de.kilian.applimit.domain.DashboardAggregator
import de.kilian.applimit.domain.DashboardDaySummary
import de.kilian.applimit.domain.DashboardTargetSummary
import de.kilian.applimit.domain.WeeklyDashboardSummary
import de.kilian.applimit.ui.config.InfoCard
import de.kilian.applimit.ui.config.ScreenHeader
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.delay

private enum class DashboardSection(val label: String) {
    DAY("Tag"),
    WEEK("Woche"),
    FRICTION("Friction"),
}

@Composable
fun DashboardHost(
    configuration: ConfigurationSnapshot,
    knownAppLabels: Map<String, String>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val repository = remember(context) { UsageRepository(context) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    // Null follows the current day across midnight.
    var pickedDate by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    val selectedDate = pickedDate ?: today
    var historyDays by rememberSaveable { mutableIntStateOf(90) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            today = LocalDate.now()
        }
    }

    val dayData by remember(repository, selectedDate) {
        repository.observeDashboardDay(selectedDate)
    }.collectAsStateWithLifecycle(initialValue = UsageRepository.DashboardDay())
    val weekStart = today.minusDays(6)
    val weekCounters by remember(repository, weekStart, today) {
        repository.observeCounters(weekStart, today)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val historyStart = today.minusDays(historyDays.toLong() - 1L)
    val frictionHistory by remember(repository, historyStart, today) {
        repository.observeFrictionHistory(historyStart, today)
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    val labels = remember(configuration, knownAppLabels) {
        knownAppLabels + configuration.apps.associate { it.packageName to it.label }
    }
    val daySummary = remember(selectedDate, configuration, dayData, labels) {
        DashboardAggregator.aggregateDay(
            date = selectedDate,
            configuration = configuration,
            counters = dayData.counters,
            grants = dayData.targetGrants,
            frictionEvents = dayData.frictionEvents,
            trackedLabels = labels,
        )
    }

    DashboardScreen(
        daySummary = daySummary,
        configuration = configuration,
        weekCounters = weekCounters,
        frictionHistory = frictionHistory,
        knownAppLabels = labels,
        today = today,
        selectedDate = selectedDate,
        historyDays = historyDays,
        onSelectDate = { date -> pickedDate = date.takeIf { it < today } },
        onLoadOlderHistory = { historyDays += 90 },
        modifier = modifier,
    )
}

@Composable
private fun DashboardScreen(
    daySummary: DashboardDaySummary,
    configuration: ConfigurationSnapshot,
    weekCounters: List<DailyCounterEntity>,
    frictionHistory: List<FrictionEventEntity>,
    knownAppLabels: Map<String, String>,
    today: LocalDate,
    selectedDate: LocalDate,
    historyDays: Int,
    onSelectDate: (LocalDate) -> Unit,
    onLoadOlderHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var section by rememberSaveable { mutableStateOf(DashboardSection.DAY) }
    // Storage key of the target, or null for all apps together.
    var selectedWeekKey by rememberSaveable { mutableStateOf<String?>(null) }
    val weekTargets = remember(configuration) {
        configuration.groups.map { LimitTarget.Group(it.id) }
            .filter { configuration.packagesOf(it).isNotEmpty() } +
            configuration.apps.map { LimitTarget.App(it.packageName) }
    }
    val weekTarget = weekTargets.firstOrNull { it.storageKey == selectedWeekKey }
    val weekSummary = remember(today, configuration, weekCounters, weekTarget) {
        DashboardAggregator.aggregateWeek(today, configuration, weekCounters, weekTarget)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            ScreenHeader(
                title = "Dashboard",
                subtitle = "Nutzung, Öffnungen, Limits und Friction im Zeitverlauf.",
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DashboardSection.entries.forEach { item ->
                    FilterChip(
                        selected = item == section,
                        onClick = { section = item },
                        label = { Text(item.label) },
                    )
                }
            }
        }

        when (section) {
            DashboardSection.DAY -> dayContent(
                summary = daySummary,
                today = today,
                selectedDate = selectedDate,
                onSelectDate = onSelectDate,
            )

            DashboardSection.WEEK -> weekContent(
                summary = weekSummary,
                targets = weekTargets,
                configuration = configuration,
                selectedTarget = weekTarget,
                onSelectTarget = { selectedWeekKey = it?.storageKey },
            )

            DashboardSection.FRICTION -> frictionContent(
                events = frictionHistory,
                configuration = configuration,
                knownAppLabels = knownAppLabels,
                historyDays = historyDays,
                onLoadOlder = onLoadOlderHistory,
            )
        }
    }
}

private fun LazyListScope.dayContent(
    summary: DashboardDaySummary,
    today: LocalDate,
    selectedDate: LocalDate,
    onSelectDate: (LocalDate) -> Unit,
) {
    item {
        DateSelector(
            date = selectedDate,
            today = today,
            onSelectDate = onSelectDate,
        )
        Text(
            text = summary.activePlanName?.let { "Aktiver Plan: $it" }
                ?: "Für diesen Wochentag ist kein Plan aktiv.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        if (selectedDate < today) {
            Text(
                text = "Verglichen mit deinen heutigen Limits, Plänen und Gruppen.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (summary.groups.isNotEmpty()) {
        item { DashboardSectionHeader("Gruppen") }
        items(summary.groups, key = { it.target.storageKey }) { TargetDayCard(it) }
    }
    item { DashboardSectionHeader("Überwachte Apps") }
    if (summary.apps.isEmpty()) {
        item { InfoCard("Noch keine Apps überwacht.") }
    } else {
        items(summary.apps, key = { it.target.storageKey }) { TargetDayCard(it) }
    }
    item { UnmonitoredSection(summary) }
}

private fun LazyListScope.weekContent(
    summary: WeeklyDashboardSummary,
    targets: List<LimitTarget>,
    configuration: ConfigurationSnapshot,
    selectedTarget: LimitTarget?,
    onSelectTarget: (LimitTarget?) -> Unit,
) {
    item {
        Text(
            text = "Letzte 7 Tage",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(10.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf(null) + targets, key = { it?.storageKey ?: "TOTAL" }) { target ->
                FilterChip(
                    selected = target == selectedTarget,
                    onClick = { onSelectTarget(target) },
                    label = { Text(target?.let(configuration::labelOf) ?: "Gesamt") },
                )
            }
        }
    }
    item {
        WeeklySummaryCard(summary)
    }
    item {
        BarChartCard(
            title = "Nutzungszeit pro Tag",
            summary = summary,
            values = summary.days.map { it.durationMillis.toFloat() },
            valueLabel = { formatDuration(it.toLong()) },
            color = MaterialTheme.colorScheme.primary,
        )
    }
    item {
        BarChartCard(
            title = "Öffnungen pro Tag",
            summary = summary,
            values = summary.days.map { it.openings.toFloat() },
            valueLabel = { it.toInt().toString() },
            color = MaterialTheme.colorScheme.tertiary,
        )
    }
}

private fun LazyListScope.frictionContent(
    events: List<FrictionEventEntity>,
    configuration: ConfigurationSnapshot,
    knownAppLabels: Map<String, String>,
    historyDays: Int,
    onLoadOlder: () -> Unit,
) {
    item {
        Text(
            text = "Friction-Historie",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(5.dp))
        Text(
            text = "${events.size} Durchgänge in den letzten $historyDays Tagen · neueste zuerst",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (events.isEmpty()) {
        item { InfoCard("In diesem Zeitraum wurden keine Friction-Durchgänge bestätigt.") }
    } else {
        items(events, key = FrictionEventEntity::id) { event ->
            FrictionEventCard(event, configuration, knownAppLabels)
        }
    }
    item {
        OutlinedButton(
            onClick = onLoadOlder,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Weitere 90 Tage laden")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateSelector(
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
private fun TargetDayCard(summary: DashboardTargetSummary) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (summary.limitHits > 0) {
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
                verticalAlignment = Alignment.Top,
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
                Text("Limit-Treffer: ${summary.limitHits}", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Friction: ${summary.frictionPassages}",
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
private fun UnmonitoredSection(summary: DashboardDaySummary) {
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

@Composable
private fun WeeklySummaryCard(summary: WeeklyDashboardSummary) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        shape = RoundedCornerShape(22.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Wochensumme", style = MaterialTheme.typography.labelLarge)
            Text(
                "${formatDuration(summary.totalDurationMillis)} · ${summary.totalOpenings} Öffnungen",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun BarChartCard(
    title: String,
    summary: WeeklyDashboardSummary,
    values: List<Float>,
    valueLabel: (Float) -> String,
    color: Color,
) {
    val max = values.max()
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(145.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                summary.days.zip(values).forEach { (day, value) ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom,
                    ) {
                        Text(
                            valueLabel(value),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .width(20.dp),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            if (value > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .fillMaxHeight((value / max).coerceAtLeast(0.04f))
                                        .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                                        .background(color)
                                        .semantics {
                                            contentDescription =
                                                "${formatShortDate(day.date)}: ${valueLabel(value)}"
                                        },
                                )
                            }
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(formatWeekday(day.date), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun FrictionEventCard(
    event: FrictionEventEntity,
    configuration: ConfigurationSnapshot,
    knownAppLabels: Map<String, String>,
) {
    val appLabel = knownAppLabels[event.triggeringPackageName] ?: event.triggeringPackageName
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(appLabel, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(formatTimestamp(event.timestampEpochMillis), style = MaterialTheme.typography.labelMedium)
            }
            Text(
                "${event.ruleType.ruleLabel()} · ${event.targetLabel(configuration)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                event.extensionLabel(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun DashboardSectionHeader(title: String) {
    Column(modifier = Modifier.padding(top = 6.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    }
}

private fun FrictionEventEntity.targetLabel(configuration: ConfigurationSnapshot): String {
    if (targetType == FrictionEventEntity.MULTIPLE) return "mehrere Limits"
    return LimitTarget.fromStorage(targetType, targetId)?.let(configuration::labelOf)
        ?: if (targetType == "GROUP") "Gelöschte Gruppe" else targetId
}

private fun FrictionEventEntity.extensionLabel(): String = listOfNotNull(
    "+$grantedMinutes Min".takeIf { grantedMinutes > 0 },
    "+$grantedOpenings Öffn.".takeIf { grantedOpenings > 0 },
).joinToString(" · ")

private fun String.ruleLabel(): String = when (this) {
    "OPENINGS" -> "Öffnungslimit"
    "MINUTES" -> "Minutenlimit"
    else -> "Mehrere Regeltypen"
}

private fun formatDuration(millis: Long): String {
    val totalSeconds = millis / 1_000L
    val hours = totalSeconds / 3_600L
    val minutes = totalSeconds % 3_600L / 60L
    val seconds = totalSeconds % 60L
    return when {
        hours > 0 -> "${hours}h ${minutes}m"
        minutes > 0 -> "${minutes}m ${seconds}s"
        else -> "${seconds}s"
    }
}

private fun formatDate(date: LocalDate): String = date.format(
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.GERMANY),
)

private fun formatTimestamp(epochMillis: Long): String = Instant.ofEpochMilli(epochMillis)
    .atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("dd.MM. · HH:mm", Locale.GERMANY))

private fun formatWeekday(date: LocalDate): String = date.format(
    DateTimeFormatter.ofPattern("EE", Locale.GERMANY),
)

private fun formatShortDate(date: LocalDate): String = date.format(
    DateTimeFormatter.ofPattern("dd.MM.", Locale.GERMANY),
)
