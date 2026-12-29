package de.kilian.applimit.ui.onboarding

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.core.net.toUri

internal fun Context.openAppDetails() {
    startFirstAvailable(
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            "package:$packageName".toUri(),
        ),
    )
}

internal fun Context.openAccessibilitySettings() {
    startFirstAvailable(
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )
}

internal fun Context.openOverlaySettings() {
    startFirstAvailable(
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            "package:$packageName".toUri(),
        ),
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
    )
}

internal fun Context.openNotificationSettings() {
    startFirstAvailable(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(
            Settings.EXTRA_APP_PACKAGE,
            packageName,
        ),
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            "package:$packageName".toUri(),
        ),
    )
}

@SuppressLint("BatteryLife")
internal fun Context.requestBatteryOptimizationExemption() {
    startFirstAvailable(
        Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            "package:$packageName".toUri(),
        ),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
    )
}

internal fun Context.openBatteryOptimizationList() {
    startFirstAvailable(
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )
}

internal fun Context.openSamsungBatterySettings() {
    startFirstAvailable(
        Intent().setComponent(
            ComponentName(
                "com.samsung.android.lool",
                "com.samsung.android.sm.ui.battery.BatteryActivity",
            ),
        ),
        Intent().setComponent(
            ComponentName(
                "com.samsung.android.sm",
                "com.samsung.android.sm.ui.battery.BatteryActivity",
            ),
        ),
        Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )
}

private fun Context.startFirstAvailable(vararg intents: Intent) {
    for (intent in intents) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
            // Try the next device-specific fallback.
        } catch (_: SecurityException) {
            // Try the next public settings fallback.
        }
    }

    Toast.makeText(
        this,
        "Die passende Systemeinstellung konnte nicht geöffnet werden.",
        Toast.LENGTH_LONG,
    ).show()
}
