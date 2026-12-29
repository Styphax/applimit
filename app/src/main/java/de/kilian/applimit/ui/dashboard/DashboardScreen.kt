package de.kilian.applimit.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import de.kilian.applimit.domain.WeeklyDashboardSummary
import de.kilian.applimit.ui.config.InfoCard
import de.kilian.applimit.ui.config.ScreenHeader
import java.time.LocalDate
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
            blockCounts = dayData.blockCounts,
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

@Composable
private fun DashboardSectionHeader(title: String) {
    Column(modifier = Modifier.padding(top = 6.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    }
}

internal fun formatDuration(millis: Long): String {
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

internal fun formatDate(date: LocalDate): String = date.format(
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.GERMANY),
)
