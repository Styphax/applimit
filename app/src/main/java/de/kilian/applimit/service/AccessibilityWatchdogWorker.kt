package de.kilian.applimit.service

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

class AccessibilityWatchdogWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : Worker(appContext, workerParams) {
    override fun doWork(): Result {
        val notifier = AppLimitNotifier(applicationContext).also { it.createChannels() }
        val accessibilityEnabled = AccessibilityStatus.isEnabled(applicationContext)
        if (accessibilityEnabled && isServiceAlive()) {
            notifier.cancelWatchdogIssue()
        } else {
            notifier.notifyWatchdogIssue(accessibilityEnabled)
        }
        return Result.success()
    }

    /** WorkManager may have just started the process, so the service gets time to connect. */
    private fun isServiceAlive(): Boolean {
        if (AccessibilityServiceHealthProbe.ping()) return true
        Thread.sleep(5_000L)
        return AccessibilityServiceHealthProbe.ping()
    }
}

object WatchdogScheduler {
    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<AccessibilityWatchdogWorker>(
            15,
            TimeUnit.MINUTES,
            5,
            TimeUnit.MINUTES,
        ).build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun scheduleBootCheck(context: Context) {
        val request = OneTimeWorkRequestBuilder<AccessibilityWatchdogWorker>()
            .setInitialDelay(2, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            BOOT_CHECK_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    private const val PERIODIC_WORK_NAME = "accessibility-watchdog-periodic"
    private const val BOOT_CHECK_WORK_NAME = "accessibility-watchdog-after-boot"
}
