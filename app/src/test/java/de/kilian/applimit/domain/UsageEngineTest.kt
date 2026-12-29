package de.kilian.applimit.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageEngineTest {
    @Test
    fun reentryAtExactlySixtySecondsKeepsOpeningAndSession() {
        val clock = MutableClock()
        val engine = UsageEngine(clock)

        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(10_000L)
        engine.onForegroundChanged(null, AVAILABLE)
        clock.advanceBy(60_000L)
        val change = engine.onForegroundChanged(APP_A, AVAILABLE)

        val snapshot = engine.snapshot()
        assertFalse(change.sessionStarted)
        assertTrue(change.finalizedSessions.isEmpty())
        assertEquals(1, snapshot.sessions.size)
        assertEquals(1, snapshot.counterFor(APP_A).openings)
        assertEquals(10_000L, snapshot.counterFor(APP_A).durationMillis)
    }

    @Test
    fun reentryAfterMoreThanSixtySecondsCreatesNewOpeningAndSession() {
        val clock = MutableClock()
        val engine = UsageEngine(clock)

        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(10_000L)
        engine.onForegroundChanged(null, AVAILABLE)
        clock.advanceBy(60_001L)
        val change = engine.onForegroundChanged(APP_A, AVAILABLE)

        val snapshot = engine.snapshot()
        assertTrue(change.sessionStarted)
        assertEquals(1, change.finalizedSessions.size)
        assertEquals(10_000L, change.finalizedSessions.single().durationMillis)
        assertEquals(2, snapshot.counterFor(APP_A).openings)
        assertEquals(1, snapshot.sessions.size)
    }

    @Test
    fun freshOpeningAfterExpiredSessionCountsOpeningAndForegroundTimeTogether() {
        val clock = MutableClock()
        val engine = UsageEngine(clock)

        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(10_000L)
        engine.onForegroundChanged(null, AVAILABLE)

        clock.advanceBy(60_001L)
        val finalized = engine.tick()

        val reopened = engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(30_000L)
        engine.tick()

        val after = engine.snapshot().counterFor(APP_A)
        assertEquals(10_000L, finalized.finalizedSessions.single().durationMillis)
        assertTrue(reopened.sessionStarted)
        assertEquals(2, after.openings)
        assertEquals(40_000L, after.durationMillis)
    }

    @Test
    fun briefAppSwitchDoesNotCountBackgroundTimeOrAnotherOpening() {
        val clock = MutableClock()
        val engine = UsageEngine(clock)

        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(5_000L)
        engine.onForegroundChanged(APP_B, AVAILABLE)
        clock.advanceBy(30_000L)
        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(5_000L)
        engine.tick()

        val snapshot = engine.snapshot()
        assertEquals(1, snapshot.counterFor(APP_A).openings)
        assertEquals(10_000L, snapshot.counterFor(APP_A).durationMillis)
        assertEquals(1, snapshot.counterFor(APP_B).openings)
        assertEquals(30_000L, snapshot.counterFor(APP_B).durationMillis)
    }

    @Test
    fun screenOffLongerThanSixtySecondsEndsSessionAndExcludesOffTime() {
        val clock = MutableClock()
        val engine = UsageEngine(clock)

        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(12_000L)
        engine.onDeviceStateChanged(NOT_INTERACTIVE_LOCKED)
        clock.advanceBy(60_001L)
        val change = engine.onDeviceStateChanged(AVAILABLE)

        val snapshot = engine.snapshot()
        assertEquals(1, change.finalizedSessions.size)
        assertEquals(12_000L, change.finalizedSessions.single().durationMillis)
        assertEquals(12_000L, change.finalizedSessions.single().endedAtEpochMillis)
        assertEquals(2, snapshot.counterFor(APP_A).openings)
        assertEquals(12_000L, snapshot.counterFor(APP_A).durationMillis)
    }

    @Test
    fun screenOffForExactlySixtySecondsResumesSameSession() {
        val clock = MutableClock()
        val engine = UsageEngine(clock)

        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(8_000L)
        engine.onDeviceStateChanged(NOT_INTERACTIVE_LOCKED)
        clock.advanceBy(60_000L)
        val change = engine.onDeviceStateChanged(AVAILABLE)
        clock.advanceBy(2_000L)
        engine.tick()

        val snapshot = engine.snapshot()
        assertTrue(change.finalizedSessions.isEmpty())
        assertFalse(change.sessionStarted)
        assertEquals(1, snapshot.counterFor(APP_A).openings)
        assertEquals(10_000L, snapshot.counterFor(APP_A).durationMillis)
    }

    @Test
    fun recordedLockedScreenOnSequenceStartsSecondOpeningAfterUnlock() {
        val clock = MutableClock()
        val engine = UsageEngine(clock)

        // Device evidence, 17:20:37.645: Twitter becomes foreground.
        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(11_514L)
        engine.onDeviceStateChanged(NOT_INTERACTIVE_LOCKED)

        // The panel turns on after 59.814 s, but the keyguard is still active.
        clock.advanceBy(59_814L)
        val lockedScreenOn = engine.onDeviceStateChanged(INTERACTIVE_LOCKED)

        // 17:21:49.264: a Samsung Pay lock-screen window is reported.
        // UsageEngine must retain the app below the keyguard.
        clock.advanceBy(291L)
        val lockedWindow = engine.onForegroundChanged(APP_B, INTERACTIVE_LOCKED)

        // The user is present and Twitter is reported again, 62.366 s after SCREEN_OFF.
        clock.advanceBy(2_261L)
        val userPresent = engine.onDeviceStateChanged(AVAILABLE)
        engine.onForegroundChanged(APP_A, AVAILABLE)

        // The launcher appears.
        clock.advanceBy(10_079L)
        engine.onForegroundChanged(null, AVAILABLE)

        val snapshot = engine.snapshot()
        assertTrue(lockedScreenOn.finalizedSessions.isEmpty())
        assertEquals(1, lockedWindow.finalizedSessions.size)
        assertEquals(11_514L, lockedWindow.finalizedSessions.single().durationMillis)
        assertTrue(userPresent.sessionStarted)
        assertNull(engine.foregroundPackage)
        assertEquals(2, snapshot.counterFor(APP_A).openings)
        assertEquals(21_593L, snapshot.counterFor(APP_A).durationMillis)
        assertTrue(snapshot.counters.none { it.packageName == APP_B })
    }

    @Test
    fun lockedScreenOnAfterThirtySecondsResumesSameOpeningAfterUnlock() {
        val clock = MutableClock()
        val engine = UsageEngine(clock)

        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(10_000L)
        engine.onDeviceStateChanged(NOT_INTERACTIVE_LOCKED)
        clock.advanceBy(30_000L)
        engine.onDeviceStateChanged(INTERACTIVE_LOCKED)
        clock.advanceBy(2_500L)
        engine.onForegroundChanged(APP_B, INTERACTIVE_LOCKED)
        val userPresent = engine.onDeviceStateChanged(AVAILABLE)
        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(10_000L)
        engine.onForegroundChanged(null, AVAILABLE)

        val snapshot = engine.snapshot()
        assertFalse(userPresent.sessionStarted)
        assertTrue(userPresent.finalizedSessions.isEmpty())
        assertEquals(1, snapshot.counterFor(APP_A).openings)
        assertEquals(20_000L, snapshot.counterFor(APP_A).durationMillis)
        assertTrue(snapshot.counters.none { it.packageName == APP_B })
    }

    @Test
    fun recordedRegressionSequenceWithoutUserPresentResumesOnUnlockedWindow() {
        val clock = MutableClock()
        val engine = UsageEngine(clock)

        // 18:05:28.467 to 18:05:38.961: the persisted first Oura phase.
        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(10_494L)
        engine.onDeviceStateChanged(NOT_INTERACTIVE_LOCKED)

        // System UI, then the first locked SCREEN_ON after 48.871 s.
        clock.advanceBy(215L)
        engine.onDeviceStateChanged(INTERACTIVE_LOCKED)
        clock.advanceBy(48_656L)
        engine.onDeviceStateChanged(INTERACTIVE_LOCKED)

        // Samsung Pay and biometrics remain lock-screen windows.
        clock.advanceBy(257L)
        engine.onForegroundChanged(APP_B, INTERACTIVE_LOCKED)
        clock.advanceBy(291L)
        engine.onDeviceStateChanged(INTERACTIVE_LOCKED)

        // The panel switches off again, then on while still locked. Across both
        // off intervals, 61.832 s are non-interactive.
        clock.advanceBy(862L)
        engine.onDeviceStateChanged(NOT_INTERACTIVE_LOCKED)
        clock.advanceBy(12_961L)
        val secondLockedScreenOn = engine.onDeviceStateChanged(INTERACTIVE_LOCKED)

        clock.advanceBy(280L)
        engine.onForegroundChanged(APP_B, INTERACTIVE_LOCKED)
        clock.advanceBy(260L)
        engine.onDeviceStateChanged(INTERACTIVE_LOCKED)

        // No USER_PRESENT was recorded. At 18:06:44.393 the Oura window itself
        // observes interactive + unlocked and must reactivate the engine.
        clock.advanceBy(1_650L)
        engine.onForegroundChanged(APP_B, INTERACTIVE_LOCKED)
        val unlockedOuraWindow = engine.onForegroundChanged(APP_A, AVAILABLE)
        engine.onDeviceStateChanged(AVAILABLE)

        // Oura remains visible until the next tracked Pay window at 18:06:59.098.
        clock.advanceBy(14_705L)
        engine.onForegroundChanged(APP_B, AVAILABLE)

        val snapshot = engine.snapshot()
        assertEquals(1, secondLockedScreenOn.finalizedSessions.size)
        assertEquals(10_494L, secondLockedScreenOn.finalizedSessions.single().durationMillis)
        assertEquals(10_494L, secondLockedScreenOn.finalizedSessions.single().endedAtEpochMillis)
        assertTrue(unlockedOuraWindow.sessionStarted)
        assertEquals(2, snapshot.counterFor(APP_A).openings)
        assertEquals(25_199L, snapshot.counterFor(APP_A).durationMillis)
    }

    @Test
    fun processRestartWithinDebounceRestoresSessionWithoutNewOpening() {
        val clock = MutableClock()
        val beforeRestart = UsageEngine(clock)
        beforeRestart.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(7_000L)
        beforeRestart.tick()
        val persisted = beforeRestart.snapshot()

        clock.advanceBy(5_000L)
        val afterRestart = UsageEngine(clock)
        afterRestart.synchronizeCounters(persisted.counters)
        afterRestart.restoreSessions(persisted.sessions)
        val change = afterRestart.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(3_000L)
        afterRestart.tick()

        val snapshot = afterRestart.snapshot()
        assertFalse(change.sessionStarted)
        assertEquals(1, snapshot.counterFor(APP_A).openings)
        assertEquals(10_000L, snapshot.counterFor(APP_A).durationMillis)
        assertEquals(persisted.sessions.single().id, snapshot.sessions.single().id)
    }

    @Test
    fun rejectedOpeningIsNotConsumed() {
        val engine = UsageEngine(MutableClock())

        val change = engine.onForegroundChanged(APP_A, AVAILABLE)
        assertTrue(change.sessionStarted)
        engine.rejectJustStartedOpening()

        val snapshot = engine.snapshot()
        assertNull(engine.foregroundPackage)
        assertTrue(snapshot.sessions.isEmpty())
        assertEquals(0, snapshot.counterFor(APP_A).openings)
        assertEquals(0L, snapshot.counterFor(APP_A).durationMillis)
    }

    @Test
    fun clockSetBackAddsNoUsageAndCountingContinues() {
        val clock = MutableClock(Instant.parse("2026-07-10T12:00:00Z"))
        val engine = UsageEngine(clock)

        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(1_000L)
        engine.tick()
        clock.advanceBy(-3_600_000L)
        engine.onForegroundChanged(APP_B, AVAILABLE)
        clock.advanceBy(2_000L)
        engine.tick()

        assertEquals(1_000L, engine.snapshot().counterFor(APP_A).durationMillis)
        assertEquals(2_000L, engine.snapshot().counterFor(APP_B).durationMillis)
    }

    @Test
    fun zoneChangeBackToAStoredDateKeepsItsTotals() {
        val clock = MutableClock(Instant.parse("2026-07-11T01:00:00Z"), ZoneId.of("Europe/Berlin"))
        val engine = UsageEngine(clock)
        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(1_000L)

        engine.updateZone(ZoneId.of("America/New_York"))
        clock.advanceBy(5L)
        engine.synchronizeCounters(
            listOf(UsageEngine.DailyCounterSnapshot(LocalDate.parse("2026-07-10"), APP_A, 4, 60_000L)),
        )
        engine.tick()

        val stored = engine.snapshot().counters.single { it.date == LocalDate.parse("2026-07-10") }
        assertEquals(4, stored.openings)
        assertEquals(60_005L, stored.durationMillis)
    }

    @Test
    fun droppingOldCountersKeepsYesterdayComplete() {
        val clock = MutableClock(Instant.parse("2026-07-10T23:59:00Z"))
        val engine = UsageEngine(clock)
        engine.synchronizeCounters(
            listOf(UsageEngine.DailyCounterSnapshot(LocalDate.parse("2026-07-09"), APP_B, 1, 5L)),
        )

        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(90_000L)
        engine.tick()
        engine.dropCountersBefore(LocalDate.parse("2026-07-10"))
        clock.advanceBy(10_000L)
        engine.tick()

        assertEquals(
            mapOf(LocalDate.parse("2026-07-10") to 60_000L, LocalDate.parse("2026-07-11") to 40_000L),
            engine.snapshot().counters.associate { it.date to it.durationMillis },
        )
    }

    @Test
    fun springDstDayIsOneLocalDateWithTwentyThreeHours() {
        val berlin = ZoneId.of("Europe/Berlin")
        val start = Instant.parse("2026-03-28T23:00:00Z")
        val clock = MutableClock(start, berlin)
        val engine = UsageEngine(clock)

        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(23L * 60L * 60L * 1_000L + 600_000L)
        engine.tick()

        assertEquals(
            mapOf(
                LocalDate.parse("2026-03-29") to 23L * 60L * 60L * 1_000L,
                LocalDate.parse("2026-03-30") to 600_000L,
            ),
            engine.snapshot().counters.associate { it.date to it.durationMillis },
        )
    }

    @Test
    fun autumnDstDayIsOneLocalDateWithTwentyFiveHours() {
        val berlin = ZoneId.of("Europe/Berlin")
        val start = Instant.parse("2026-10-24T22:00:00Z")
        val clock = MutableClock(start, berlin)
        val engine = UsageEngine(clock)

        engine.onForegroundChanged(APP_A, AVAILABLE)
        clock.advanceBy(25L * 60L * 60L * 1_000L + 600_000L)
        engine.tick()

        assertEquals(
            mapOf(
                LocalDate.parse("2026-10-25") to 25L * 60L * 60L * 1_000L,
                LocalDate.parse("2026-10-26") to 600_000L,
            ),
            engine.snapshot().counters.associate { it.date to it.durationMillis },
        )
    }

    private fun UsageEngine.Snapshot.counterFor(
        packageName: String,
    ): UsageEngine.DailyCounterSnapshot = counters.single { it.packageName == packageName }

    private companion object {
        const val APP_A = "example.app.a"
        const val APP_B = "example.app.b"
        val AVAILABLE = DeviceStateSnapshot(
            isInteractive = true,
            isKeyguardLocked = false,
        )
        val INTERACTIVE_LOCKED = DeviceStateSnapshot(
            isInteractive = true,
            isKeyguardLocked = true,
        )
        val NOT_INTERACTIVE_LOCKED = DeviceStateSnapshot(
            isInteractive = false,
            isKeyguardLocked = true,
        )
    }
}
