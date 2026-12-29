package de.kilian.applimit.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
import de.kilian.applimit.MainActivity
import de.kilian.applimit.R

/** Android silently drops notifications while POST_NOTIFICATIONS is missing. */
class AppLimitNotifier(private val context: Context) {
    private val notificationManager = context.getSystemService(NotificationManager::class.java)

    fun createChannels() {
        notificationManager.createNotificationChannels(
            listOf(
                channel(
                    WARNING_CHANNEL_ID,
                    "Limit-Warnungen",
                    NotificationManager.IMPORTANCE_DEFAULT,
                    "Vorwarnungen für Öffnungs- und Zeitbudgets",
                ),
                channel(
                    OVERLAY_ERROR_CHANNEL_ID,
                    "Sperre nicht möglich",
                    NotificationManager.IMPORTANCE_HIGH,
                    "Hinweise, wenn AppLimit einen Block nicht anzeigen kann",
                ),
                channel(
                    ANCHOR_CHANNEL_ID,
                    "AppLimit aktiv",
                    NotificationManager.IMPORTANCE_LOW,
                    "Unauffälliger permanenter Status der App-Überwachung",
                ),
                channel(
                    WATCHDOG_CHANNEL_ID,
                    "Überwachung ausgefallen",
                    NotificationManager.IMPORTANCE_HIGH,
                    "Warnt, wenn die AppLimit-Bedienungshilfe nicht zuverlässig läuft",
                ),
            ),
        )
    }

    /** A later warning with the same [key] replaces the notification without another alert. */
    fun notifyMinuteBudgetWarning(key: String, label: String) {
        notifyBudgetWarning(
            key = key,
            title = "$label: 80 % verbraucht",
            text = "Dein heutiges Zeitbudget nähert sich dem Limit.",
        )
    }

    fun notifyOpeningBudgetWarning(key: String, label: String) {
        notifyBudgetWarning(
            key = key,
            title = "$label: noch eine Öffnung",
            text = "Die vorletzte erlaubte Öffnung ist verbraucht.",
        )
    }

    fun notifyOverlayUnavailable() {
        notificationManager.notify(
            OVERLAY_ERROR_NOTIFICATION_ID,
            builder(OVERLAY_ERROR_CHANNEL_ID, appIntent())
                .setContentTitle("AppLimit kann nichts über anderen Apps anzeigen")
                .setContentText("Bitte die Berechtigung „Über anderen Apps anzeigen“ prüfen.")
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_ERROR)
                .build(),
        )
    }

    fun anchorNotification(): Notification = builder(ANCHOR_CHANNEL_ID, appIntent())
        .setContentTitle("AppLimit ist aktiv")
        .setContentText("App-Nutzung und Limits werden lokal überwacht.")
        .setCategory(Notification.CATEGORY_SERVICE)
        .setOngoing(true)
        .build()

    fun notifyWatchdogIssue(accessibilityEnabled: Boolean) {
        val text = if (accessibilityEnabled) {
            "AppLimit meldet kein Lebenszeichen mehr. Bitte die Bedienungshilfe neu aktivieren."
        } else {
            "Die AppLimit-Bedienungshilfe ist deaktiviert. Bitte wieder einschalten."
        }
        val settingsIntent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        notificationManager.notify(
            WATCHDOG_NOTIFICATION_ID,
            builder(WATCHDOG_CHANNEL_ID, settingsIntent)
                .setContentTitle("AppLimit-Überwachung prüfen")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_ERROR)
                .build(),
        )
    }

    fun cancelWatchdogIssue() {
        notificationManager.cancel(WATCHDOG_NOTIFICATION_ID)
    }

    private fun notifyBudgetWarning(key: String, title: String, text: String) {
        notificationManager.notify(
            key,
            BUDGET_WARNING_NOTIFICATION_ID,
            builder(WARNING_CHANNEL_ID, appIntent())
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .build(),
        )
    }

    private fun channel(id: String, name: String, importance: Int, text: String) =
        NotificationChannel(id, name, importance).apply {
            description = text
            setShowBadge(false)
        }

    private fun builder(channelId: String, target: Intent): Notification.Builder =
        Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_app_limit)
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    0,
                    target.setFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP,
                    ),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .setOnlyAlertOnce(true)

    private fun appIntent() = Intent(context, MainActivity::class.java)

    companion object {
        const val ANCHOR_NOTIFICATION_ID = 49_001

        // Android keeps the user's settings per channel id, so these must not change.
        private const val WARNING_CHANNEL_ID = "limit_warnings_v1"
        private const val OVERLAY_ERROR_CHANNEL_ID = "enforcement_status_v1"
        private const val ANCHOR_CHANNEL_ID = "foreground_anchor_v1"
        private const val WATCHDOG_CHANNEL_ID = "accessibility_watchdog_v1"

        private const val BUDGET_WARNING_NOTIFICATION_ID = 47_001
        private const val OVERLAY_ERROR_NOTIFICATION_ID = 48_001
        private const val WATCHDOG_NOTIFICATION_ID = 49_002
    }
}
