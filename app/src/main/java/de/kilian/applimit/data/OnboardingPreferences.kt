package de.kilian.applimit.data

import android.content.Context
import androidx.core.content.edit

/** Setup steps that Android cannot report, so the user confirms them. */
class OnboardingPreferences(context: Context) {
    private val preferences = context.getSharedPreferences("onboarding", Context.MODE_PRIVATE)

    var restrictedSettingsConfirmed: Boolean
        get() = preferences.getBoolean("restricted_settings_confirmed", false)
        set(value) = preferences.edit { putBoolean("restricted_settings_confirmed", value) }

    var neverSleepingAppConfirmed: Boolean
        get() = preferences.getBoolean("never_sleeping_app_confirmed", false)
        set(value) = preferences.edit { putBoolean("never_sleeping_app_confirmed", value) }
}
