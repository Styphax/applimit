package de.kilian.applimit.ui.onboarding

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import android.provider.Settings
import de.kilian.applimit.data.OnboardingPreferences
import de.kilian.applimit.service.AccessibilityStatus

internal data class SetupState(
    val restrictedSettingsConfirmed: Boolean,
    val accessibilityEnabled: Boolean,
    val overlayGranted: Boolean,
    val notificationsGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val neverSleepingAppConfirmed: Boolean,
) {
    val steps: List<Boolean>
        get() = listOf(
            restrictedSettingsConfirmed,
            accessibilityEnabled,
            overlayGranted,
            notificationsGranted,
            batteryOptimizationIgnored,
            neverSleepingAppConfirmed,
        )
    val isComplete: Boolean get() = steps.all { it }

    companion object {
        fun read(context: Context): SetupState {
            val preferences = OnboardingPreferences(context)
            return SetupState(
                restrictedSettingsConfirmed = preferences.restrictedSettingsConfirmed,
                accessibilityEnabled = AccessibilityStatus.isEnabled(context),
                overlayGranted = Settings.canDrawOverlays(context),
                notificationsGranted = context.checkSelfPermission(
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED,
                batteryOptimizationIgnored = context.getSystemService(PowerManager::class.java)
                    .isIgnoringBatteryOptimizations(context.packageName),
                neverSleepingAppConfirmed = preferences.neverSleepingAppConfirmed,
            )
        }
    }
}
