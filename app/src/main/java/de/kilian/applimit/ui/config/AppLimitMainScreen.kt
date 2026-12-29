package de.kilian.applimit.ui.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import de.kilian.applimit.R
import de.kilian.applimit.data.config.ConfigurationSnapshot

private enum class MainDestination(
    val label: String,
    val icon: Int,
) {
    DASHBOARD("Statistik", R.drawable.ic_nav_dashboard),
    APPS("Apps", R.drawable.ic_nav_apps),
    GROUPS("Gruppen", R.drawable.ic_nav_groups),
    PLANS("Pläne", R.drawable.ic_nav_plans),
    LIMITS("Limits", R.drawable.ic_nav_limits),
    MORE("Mehr", R.drawable.ic_nav_more),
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
                        icon = { Icon(painterResource(item.icon), contentDescription = null) },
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
