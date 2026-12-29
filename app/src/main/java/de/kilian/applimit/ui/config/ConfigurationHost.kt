package de.kilian.applimit.ui.config

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import de.kilian.applimit.data.config.ConfigRepository
import de.kilian.applimit.ui.dashboard.DashboardHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ConfigurationHost(
    onOpenOnboarding: () -> Unit,
    onOpenDetectionDebug: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val repository = remember(context) { ConfigRepository(context) }
    val snapshot by remember(repository) { repository.observeConfiguration() }
        .collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    var launcherApps by remember { mutableStateOf<List<LauncherAppUi>?>(null) }
    var launcherAppsError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(context, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                launcherApps = loadLauncherApps(context)
                launcherAppsError = null
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                launcherAppsError = "Launcher-Apps konnten nicht geladen werden."
            }
        }
    }

    fun persist(change: suspend () -> Unit) {
        scope.launch {
            // A write that has started also finishes when the screen goes away.
            runCatching { withContext(NonCancellable) { change() } }.onFailure { throwable ->
                Toast.makeText(
                    context,
                    "Änderung konnte nicht gespeichert werden: ${throwable.message ?: "unbekannter Fehler"}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    // Wait for Room, or the screens would briefly show an empty configuration.
    val configuration = snapshot ?: return

    AppLimitMainScreen(
        state = configuration,
        launcherApps = launcherApps.orEmpty(),
        launcherAppsLoading = launcherApps == null && launcherAppsError == null,
        launcherAppsError = launcherAppsError,
        actions = ConfigurationUiActions(
            startMonitoring = { packageName, label ->
                persist { repository.startMonitoring(packageName, label) }
            },
            stopMonitoring = { packageName -> persist { repository.stopMonitoring(packageName) } },
            createGroup = { name -> persist { repository.createGroup(name) } },
            renameGroup = { id, name -> persist { repository.renameGroup(id, name) } },
            deleteGroup = { id -> persist { repository.deleteGroup(id) } },
            assignAppToGroup = { packageName, groupId ->
                persist { repository.assignAppToGroup(packageName, groupId) }
            },
            replacePlans = { plans -> persist { repository.replacePlans(plans) } },
            replaceLimitRules = { planId, target, rules ->
                persist { repository.replaceLimitRules(planId, target, rules) }
            },
        ),
        dashboardContent = { modifier ->
            DashboardHost(
                configuration = configuration,
                knownAppLabels = launcherApps.orEmpty().associate { it.packageName to it.label },
                modifier = modifier,
            )
        },
        onOpenOnboarding = onOpenOnboarding,
        onOpenDetectionDebug = onOpenDetectionDebug,
    )
}
