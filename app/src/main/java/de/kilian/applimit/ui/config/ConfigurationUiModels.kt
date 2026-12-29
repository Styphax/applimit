package de.kilian.applimit.ui.config

import android.graphics.drawable.Drawable
import de.kilian.applimit.data.config.LimitTarget
import de.kilian.applimit.data.config.MonitoredAppInput
import de.kilian.applimit.data.config.PlanInput

data class LauncherAppUi(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
)

data class TargetLimitsInputUi(
    val openingsPerDay: Int?,
    val minutesPerDay: Int?,
    val allowedTimeWindow: AllowedTimeWindowUi?,
)

data class AllowedTimeWindowUi(
    val startMinute: Int,
    val endMinute: Int,
)

data class ConfigurationUiActions(
    val replaceMonitoredApps: (List<MonitoredAppInput>) -> Unit,
    val createGroup: (String) -> Unit,
    val renameGroup: (Long, String) -> Unit,
    val deleteGroup: (Long) -> Unit,
    val assignAppToGroup: (String, Long?) -> Unit,
    val replacePlans: (List<PlanInput>) -> Unit,
    val saveTargetLimits: (Long, LimitTarget, TargetLimitsInputUi) -> Unit,
)
