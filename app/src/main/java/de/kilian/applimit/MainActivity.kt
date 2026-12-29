package de.kilian.applimit

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import de.kilian.applimit.ui.config.ConfigurationHost
import de.kilian.applimit.ui.debug.DetectionDebugScreen
import de.kilian.applimit.ui.onboarding.AppLimitOnboarding
import de.kilian.applimit.ui.onboarding.SetupState
import de.kilian.applimit.ui.theme.AppLimitTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppLimitTheme {
                AppLimitRoot()
            }
        }
    }
}

private enum class AuxiliaryDestination {
    ONBOARDING,
    DETECTION_DEBUG,
}

@Composable
private fun AppLimitRoot() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var setup by remember(context) { mutableStateOf(SetupState.read(context)) }
    var auxiliaryDestination by rememberSaveable { mutableStateOf<AuxiliaryDestination?>(null) }
    val refreshSetup = { setup = SetupState.read(context) }

    LaunchedEffect(context, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                refreshSetup()
                delay(750)
            }
        }
    }

    BackHandler(enabled = auxiliaryDestination != null) { auxiliaryDestination = null }

    val openDetectionDebug = { auxiliaryDestination = AuxiliaryDestination.DETECTION_DEBUG }
    when {
        auxiliaryDestination == AuxiliaryDestination.DETECTION_DEBUG -> DetectionDebugScreen(
            onBack = { auxiliaryDestination = null },
        )
        auxiliaryDestination == AuxiliaryDestination.ONBOARDING || !setup.isComplete ->
            AppLimitOnboarding(
                setup = setup,
                onSetupChanged = refreshSetup,
                onBackToMain = { auxiliaryDestination = null }.takeIf { setup.isComplete },
                onOpenDetectionDebug = openDetectionDebug,
            )
        else -> ConfigurationHost(
            onOpenOnboarding = { auxiliaryDestination = AuxiliaryDestination.ONBOARDING },
            onOpenDetectionDebug = openDetectionDebug,
        )
    }
}
