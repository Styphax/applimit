package de.kilian.applimit.ui.config

import android.graphics.drawable.Drawable
import de.kilian.applimit.data.config.LimitRule
import de.kilian.applimit.data.config.LimitTarget
import de.kilian.applimit.data.config.PlanInput

data class LauncherAppUi(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
)

data class ConfigurationUiActions(
    val startMonitoring: (packageName: String, label: String) -> Unit,
    val stopMonitoring: (packageName: String) -> Unit,
    val createGroup: (String) -> Unit,
    val renameGroup: (Long, String) -> Unit,
    val deleteGroup: (Long) -> Unit,
    val assignAppToGroup: (String, Long?) -> Unit,
    val replacePlans: (List<PlanInput>) -> Unit,
    val replaceLimitRules: (Long, LimitTarget, List<LimitRule>) -> Unit,
)
