package de.kilian.applimit.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        WatchdogScheduler.scheduleBootCheck(context)
        if (!AccessibilityStatus.isEnabled(context)) {
            AppLimitNotifier(context).also { it.createChannels() }
                .notifyWatchdogIssue(accessibilityEnabled = false)
        }
    }
}
