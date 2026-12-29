package de.kilian.applimit.service

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.ComponentName
import android.os.Build
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.kilian.applimit.data.config.ConfigRepository
import de.kilian.applimit.data.config.LimitRule
import de.kilian.applimit.data.config.LimitRuleType
import de.kilian.applimit.data.config.LimitTarget
import de.kilian.applimit.data.config.PlanInput
import de.kilian.applimit.data.usage.AppLimitDatabase
import de.kilian.applimit.data.usage.DailyCounterEntity
import de.kilian.applimit.data.usage.RawUsageEventEntity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the real accessibility service against Android Settings. The "e2e" build has its own
 * application id, because Android uninstalls the tested app after a run.
 */
@RunWith(AndroidJUnit4::class)
class EnforcementTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val automation =
        instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val database = AppLimitDatabase.get(context)
    private val configuration = ConfigRepository(context)
    private val today = LocalDate.now()
    private var servicesBefore = ""

    @Before
    fun reset() {
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        servicesBefore = shell("settings get secure enabled_accessibility_services")
            .takeUnless { it == "null" }.orEmpty()
        shell("input keyevent WAKEUP")
        shell("wm dismiss-keyguard")
        home()
        shell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        database.clearAllTables()
    }

    @After
    fun restoreServices() {
        if (servicesBefore.isEmpty()) {
            shell("settings delete secure enabled_accessibility_services")
        } else {
            shell("settings put secure enabled_accessibility_services $servicesBefore")
        }
        home()
    }

    @Test
    fun openingBeyondTheLimitIsBlockedOnceAndNotCounted() {
        startServiceWith(LimitRuleType.OPENINGS, value = 1, openings = 1)

        openTarget()
        waitFor("block screen") { blockButton(ABORT) }
        assertEquals(1, blocks())
        assertEquals(1, targetCounter().openings)

        blockButton(ABORT)!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        waitFor("no block screen") { true.takeIf { blockWindow() == null } }
        assertFalse(targetInFront())
    }

    @Test
    fun timeRunningOutDuringUseIsBlockedAndCanBeExtended() {
        startServiceWith(LimitRuleType.MINUTES, value = 1, durationMillis = 56_000L)

        openTarget()
        assertNull(blockWindow())
        waitFor("block screen", timeoutMillis = 12_000L) { blockWindow() }
        assertEquals(1, blocks())

        waitFor("unlocked button", timeoutMillis = 8_000L) {
            blockButton("+1 Minute freigeben")?.takeIf { it.isEnabled }
        }.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        waitFor("target app") { true.takeIf { targetInFront() } }
        val extension = runBlocking {
            database.usageDao().observeFrictionEvents().first().single()
        }
        assertEquals(1, extension.grantedMinutes)
        assertEquals(1, blocks())
    }

    @Test
    fun blockedTimeWindowIsCountedOnceUntilItIsLeft() {
        // A one-minute window that is over, or still ahead just after midnight.
        val start = if (LocalTime.now().hour >= 1) 0 else 23 * 60
        startServiceWith(LimitRuleType.TIME_WINDOW, value = start, endMinute = start + 1)

        openTarget()
        waitFor("block screen") { blockButton("Zum Home-Screen") }
        openTarget()
        assertEquals(1, blocks())

        blockButton("Zum Home-Screen")!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        waitFor("no block screen") { true.takeIf { blockWindow() == null } }
        assertFalse(targetInFront())
    }

    private fun startServiceWith(
        type: LimitRuleType,
        value: Int,
        endMinute: Int? = null,
        openings: Int = 0,
        durationMillis: Long = 0L,
    ) {
        runBlocking {
            configuration.startMonitoring(TARGET, "Einstellungen")
            configuration.replacePlans(listOf(PlanInput(null, "Test", DayOfWeek.entries.toSet())))
            val planId = configuration.getConfiguration().plans.single().id
            val target = LimitTarget.App(TARGET)
            configuration.replaceLimitRules(
                planId,
                target,
                listOf(LimitRule(planId, target, type, value, endMinute)),
            )
            database.usageDao().upsertDailyCounters(
                listOf(DailyCounterEntity(today.toString(), TARGET, openings, durationMillis)),
            )
        }
        val service = ComponentName(context, AppLimitAccessibilityService::class.java)
            .flattenToString()
        val services = listOf(servicesBefore, service).filter(String::isNotEmpty).joinToString(":")
        shell("settings put secure enabled_accessibility_services $services")
        shell("settings put secure accessibility_enabled 1")
        waitFor("service") { true.takeIf { AccessibilityServiceHealthProbe.ping() } }
    }

    private fun openTarget() {
        shell("am start -W -a android.settings.SETTINGS")
        Thread.sleep(1_000L)
    }

    private fun home() {
        shell("input keyevent HOME")
        Thread.sleep(500L)
    }

    private fun blocks(): Int = runBlocking {
        val zone = ZoneId.systemDefault()
        database.usageDao().observeRawEventsForDay(
            today.atStartOfDay(zone).toInstant().toEpochMilli(),
            today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
        ).first().count { it.eventType == RawUsageEventEntity.BLOCK_SHOWN }
    }

    private fun targetCounter(): DailyCounterEntity = runBlocking {
        database.usageDao().getDailyCounters(today.toString()).single { it.packageName == TARGET }
    }

    private fun blockWindow(): AccessibilityNodeInfo? = automation.windows
        .mapNotNull { it.root }
        .firstOrNull {
            it.packageName == context.packageName &&
                it.findAccessibilityNodeInfosByText("Home-Screen").isNotEmpty()
        }

    private fun blockButton(text: String): AccessibilityNodeInfo? =
        blockWindow()?.findAccessibilityNodeInfosByText(text)?.firstOrNull()

    private fun targetInFront(): Boolean = automation.windows
        .firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
        ?.root?.packageName == TARGET

    private fun <T : Any> waitFor(what: String, timeoutMillis: Long = 5_000L, read: () -> T?): T {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            read()?.let { return it }
            Thread.sleep(100L)
        }
        throw AssertionError("Timed out waiting for: $what")
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
            .bufferedReader().use { it.readText().trim() }

    companion object {
        /** The tests press keys, open apps and change settings, so they never run on a phone. */
        @JvmStatic
        @BeforeClass
        fun requireEmulator() {
            assumeTrue("Runs only on an emulator", Build.HARDWARE == "ranchu")
        }

        private const val TARGET = "com.android.settings"
        private const val ABORT = "Abbrechen und zum Home-Screen"
    }
}
