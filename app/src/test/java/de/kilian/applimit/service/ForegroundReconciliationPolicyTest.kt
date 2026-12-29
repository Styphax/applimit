package de.kilian.applimit.service

import de.kilian.applimit.domain.DeviceStateSnapshot
import de.kilian.applimit.domain.MutableClock
import de.kilian.applimit.domain.UsageEngine
import de.kilian.applimit.service.ForegroundPackageClassifier.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundReconciliationPolicyTest {
    @Test
    fun missingLauncherEventWithIgnoredWalletStillClearsAndStopsUsage() {
        val clock = MutableClock()
        val engine = UsageEngine(clock)
        engine.onForegroundChanged(TARGET, AVAILABLE)
        clock.advanceBy(10_000L)

        val correction = ForegroundReconciliationPolicy.resolve(
            currentPackage = TARGET,
            candidates = listOf(
                candidate(WALLET, Action.IGNORE_OVERLAY),
                candidate(LAUNCHER, Action.CLEAR_FOREGROUND),
            ),
        )
        assertEquals("CLEAR", correction?.action)
        engine.onForegroundChanged(correction?.packageName, AVAILABLE)
        clock.advanceBy(60_001L)
        val finalized = engine.tick().finalizedSessions.single()

        assertNull(engine.foregroundPackage)
        assertEquals(10_000L, finalized.durationMillis)
        assertEquals(10_000L, engine.snapshot().counters.single().durationMillis)
    }

    @Test
    fun ignoredOverlayWithoutDecisiveUnderlyingWindowKeepsTrackedApp() {
        val correction = ForegroundReconciliationPolicy.resolve(
            currentPackage = TARGET,
            candidates = listOf(
                candidate(WALLET, Action.IGNORE_OVERLAY),
            ),
        )

        assertNull(correction)
    }

    @Test
    fun ignoredKeyboardAboveSameTrackedAppDoesNotInterruptSession() {
        val correction = ForegroundReconciliationPolicy.resolve(
            currentPackage = TARGET,
            candidates = listOf(
                candidate(KEYBOARD, Action.IGNORE_OVERLAY),
                candidate(TARGET, Action.TRACK),
            ),
        )

        assertNull(correction)
    }

    @Test
    fun decisiveDifferentUserAppCorrectsTrackedForeground() {
        val correction = ForegroundReconciliationPolicy.resolve(
            currentPackage = TARGET,
            candidates = listOf(
                candidate(OTHER_APP, Action.TRACK),
            ),
        )

        assertEquals(OTHER_APP, correction?.packageName)
    }

    @Test
    fun missedAppStartIsFoundWhileNoAppIsInTheForeground() {
        val correction = ForegroundReconciliationPolicy.resolve(
            currentPackage = null,
            candidates = listOf(candidate(KEYBOARD, Action.IGNORE_OVERLAY), candidate(TARGET, Action.TRACK)),
        )

        assertEquals(TARGET, correction?.packageName)
    }

    @Test
    fun launcherWithoutForegroundAppNeedsNoCorrection() {
        val correction = ForegroundReconciliationPolicy.resolve(
            currentPackage = null,
            candidates = listOf(candidate(LAUNCHER, Action.CLEAR_FOREGROUND)),
        )

        assertNull(correction)
    }

    @Test
    fun windowsBelowTheDecisiveOneAreNotRead() {
        val candidates = sequence {
            yield(candidate(TARGET, Action.TRACK))
            error("Read a window that was not needed")
        }

        assertNull(ForegroundReconciliationPolicy.resolve(TARGET, candidates.asIterable()))
    }

    private fun candidate(
        packageName: String,
        action: Action,
    ) = ForegroundReconciliationPolicy.Candidate(
        packageName = packageName,
        action = action,
        reason = action.name,
    )

    private companion object {
        const val TARGET = "com.sec.android.app.popupcalculator"
        const val OTHER_APP = "example.other"
        const val WALLET = "com.samsung.android.spay"
        const val LAUNCHER = "com.teslacoilsw.launcher"
        const val KEYBOARD = "com.google.android.inputmethod.latin"
        val AVAILABLE = DeviceStateSnapshot(isInteractive = true, isKeyguardLocked = false)
    }
}
