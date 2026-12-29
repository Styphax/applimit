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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import de.kilian.applimit.data.config.AppGroup
import de.kilian.applimit.data.config.ConfigurationSnapshot
import de.kilian.applimit.data.config.LimitRule
import de.kilian.applimit.data.config.LimitRuleType
import de.kilian.applimit.data.config.LimitTarget
import de.kilian.applimit.data.config.MonitoredApp
import de.kilian.applimit.data.config.PlanInput
import de.kilian.applimit.data.config.UsagePlan
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

private enum class MainDestination(
    val label: String,
    val shortLabel: String,
) {
    DASHBOARD("Statistik", "S"),
    APPS("Apps", "A"),
    GROUPS("Gruppen", "G"),
    PLANS("Pläne", "P"),
    LIMITS("Limits", "L"),
    MORE("Mehr", "⋯"),
}

@Composable
fun AppLimitMainScreen(
    state: ConfigurationSnapshot,
    launcherApps: List<LauncherAppUi>,
    launcherAppsLoading: Boolean,
    launcherAppsError: String?,
    actions: ConfigurationUiActions,
    dashboardContent: @Composable (Modifier) -> Unit,
    onOpenOnboarding: () -> Unit,
    onOpenDetectionDebug: () -> Unit,
) {
    var destination by rememberSaveable { mutableStateOf(MainDestination.DASHBOARD) }
    // Lives here so that unsaved plans survive a tab change; reset when the saved plans change.
    var planDrafts by remember(state.plans) { mutableStateOf(state.plans.toEditablePlans()) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            NavigationBar {
                MainDestination.entries.forEach { item ->
                    NavigationBarItem(
                        selected = item == destination,
                        onClick = { destination = item },
                        icon = {
                            Text(
                                text = item.shortLabel,
                                modifier = Modifier.clearAndSetSemantics { },
                                fontWeight = FontWeight.Bold,
                            )
                        },
                        label = {
                            Text(
                                text = item.label,
                                maxLines = 1,
                                softWrap = false,
                            )
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        when (destination) {
            MainDestination.DASHBOARD -> dashboardContent(Modifier.padding(innerPadding))

            MainDestination.APPS -> AppSelectionScreen(
                state = state,
                launcherApps = launcherApps,
                loading = launcherAppsLoading,
                error = launcherAppsError,
                onStartMonitoring = actions.startMonitoring,
                onStopMonitoring = actions.stopMonitoring,
                modifier = Modifier.padding(innerPadding),
            )

            MainDestination.GROUPS -> GroupsScreen(
                state = state,
                actions = actions,
                onOpenApps = { destination = MainDestination.APPS },
                modifier = Modifier.padding(innerPadding),
            )

            MainDestination.PLANS -> PlansScreen(
                state = state,
                drafts = planDrafts,
                onDraftsChange = { planDrafts = it },
                onReplacePlans = actions.replacePlans,
                modifier = Modifier.padding(innerPadding),
            )

            MainDestination.LIMITS -> LimitsScreen(
                state = state,
                onSaveLimits = actions.replaceLimitRules,
                onOpenPlans = { destination = MainDestination.PLANS },
                onOpenApps = { destination = MainDestination.APPS },
                modifier = Modifier.padding(innerPadding),
            )

            MainDestination.MORE -> MoreScreen(
                onOpenOnboarding = onOpenOnboarding,
                onOpenDetectionDebug = onOpenDetectionDebug,
                modifier = Modifier.padding(innerPadding),
            )
        }
    }
}

@Composable
private fun AppSelectionScreen(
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

@Composable
private fun GroupsScreen(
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

private data class EditablePlan(
    val localKey: String,
    val id: Long?,
    val name: String,
    val weekdays: Set<DayOfWeek>,
)

@Composable
private fun PlansScreen(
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

@Composable
private fun LimitsScreen(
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

@Composable
private fun MoreScreen(
    onOpenOnboarding: () -> Unit,
    onOpenDetectionDebug: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            ScreenHeader(
                title = "Mehr",
                subtitle = "Berechtigungen prüfen und die Erkennung untersuchen.",
            )
        }
        item {
            ActionInfoCard(
                message = "Prüfe alle sechs Systemfreigaben und One-UI-Einstellungen.",
                actionLabel = "Onboarding-Status öffnen",
                onAction = onOpenOnboarding,
            )
        }
        item {
            ActionInfoCard(
                message = "Sieh live, welche Fenster, Sessions und Tageszähler AppLimit erfasst.",
                actionLabel = "Detection-Debug öffnen",
                onAction = onOpenDetectionDebug,
            )
        }
    }
}

@Composable
internal fun ScreenHeader(
    title: String,
    subtitle: String,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.headlineLarge,
        fontWeight = FontWeight.Bold,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun InfoCard(message: String) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        shape = RoundedCornerShape(18.dp),
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun ErrorCard(message: String) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
        shape = RoundedCornerShape(18.dp),
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

@Composable
private fun ActionInfoCard(
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(message, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(
                onClick = onAction,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}

@Composable
private fun NameDialog(
    title: String,
    initialValue: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    takenNames: List<String> = emptyList(),
) {
    var value by rememberSaveable { mutableStateOf(initialValue) }
    val nameTaken = value.trim() in takenNames
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text("Name") },
                singleLine = true,
                isError = nameTaken,
                supportingText = if (nameTaken) {
                    { Text("Dieser Name ist schon vergeben.") }
                } else null,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(value.trim()) },
                enabled = value.isNotBlank() && !nameTaken,
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}

private val WORKDAYS = DayOfWeek.entries.take(5).toSet()
private val WEEKEND = DayOfWeek.entries.drop(5).toSet()

private fun newPlan(name: String, weekdays: Set<DayOfWeek>) =
    EditablePlan(localKey = UUID.randomUUID().toString(), id = null, name = name, weekdays = weekdays)

private fun List<UsagePlan>.toEditablePlans(): List<EditablePlan> = map { plan ->
    EditablePlan(
        localKey = "persisted:${plan.id}",
        id = plan.id,
        name = plan.name,
        weekdays = plan.weekdays,
    )
}

private fun ConfigurationSnapshot.targetLabel(target: LimitTarget): String =
    labelOf(target) ?: target.storageId

private fun DayOfWeek.shortGerman(): String =
    getDisplayName(TextStyle.SHORT_STANDALONE, Locale.GERMANY)

private fun DayOfWeek.longGerman(): String = getDisplayName(TextStyle.FULL, Locale.GERMANY)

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
