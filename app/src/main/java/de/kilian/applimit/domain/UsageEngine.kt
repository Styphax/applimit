package de.kilian.applimit.domain

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * Android-independent state machine for foreground usage.
 *
 * A logical session remains resumable for [DEBOUNCE_MILLIS] after the app leaves
 * the foreground or the screen turns off. Time in that grace period is never
 * counted. A re-entry after strictly more than the debounce interval starts a
 * new session and opening.
 */
class UsageEngine(
    private val clock: Clock,
    private var zoneId: ZoneId = clock.zone,
) {
    data class SessionSnapshot(
        val id: String,
        val packageName: String,
        val startedAtEpochMillis: Long,
        val endedAtEpochMillis: Long,
        val durationMillis: Long,
        val inactiveSinceEpochMillis: Long?,
        val isFinalized: Boolean,
    )

    data class DailyCounterSnapshot(
        val date: LocalDate,
        val packageName: String,
        val openings: Int,
        val durationMillis: Long,
    )

    data class Snapshot(
        val sessions: List<SessionSnapshot>,
        val counters: List<DailyCounterSnapshot>,
    )

    data class Change(
        val finalizedSessions: List<SessionSnapshot> = emptyList(),
        val sessionStarted: Boolean = false,
    )

    private data class CounterKey(
        val date: LocalDate,
        val packageName: String,
    )

    private class MutableCounter {
        var openings = 0
        var durationMillis = 0L
    }

    private class MutableSession(
        val id: String,
        val packageName: String,
        val startedAtEpochMillis: Long,
        var endedAtEpochMillis: Long,
        var durationMillis: Long = 0L,
        var activeSinceEpochMillis: Long? = null,
        var inactiveSinceEpochMillis: Long? = null,
    ) {
        fun snapshot(isFinalized: Boolean): SessionSnapshot = SessionSnapshot(
            id = id,
            packageName = packageName,
            startedAtEpochMillis = startedAtEpochMillis,
            endedAtEpochMillis = endedAtEpochMillis,
            durationMillis = durationMillis,
            inactiveSinceEpochMillis = inactiveSinceEpochMillis,
            isFinalized = isFinalized,
        )
    }

    private val liveSessions = linkedMapOf<String, MutableSession>()
    private val counters = linkedMapOf<CounterKey, MutableCounter>()
    private var lastProcessedEpochMillis: Long? = null

    var foregroundPackage: String? = null
        private set
    var screenOn: Boolean = true
        private set

    /**
     * Merges the stored counters on startup and when the local date changes. A timezone
     * change can move the device onto a date that already has persisted usage.
     */
    fun synchronizeCounters(restoredCounters: Collection<DailyCounterSnapshot>) {
        restoredCounters.forEach { restored ->
            val counter = counters.getOrPut(
                CounterKey(restored.date, restored.packageName),
                ::MutableCounter,
            )
            counter.openings = maxOf(counter.openings, restored.openings)
            counter.durationMillis = maxOf(counter.durationMillis, restored.durationMillis)
        }
    }

    /** Call only after [tick] and a flush, or time that is not yet counted would restart at zero. */
    fun dropCountersBefore(date: LocalDate) {
        counters.keys.removeAll { it.date < date }
    }

    /**
     * Restores sessions from the last Room flush after a process restart.
     * They resume as dormant at their last persisted end timestamp, so a quick
     * reconnect preserves the 60-second debounce without inventing usage time.
     */
    fun restoreSessions(restoredSessions: Collection<SessionSnapshot>) {
        check(lastProcessedEpochMillis == null && liveSessions.isEmpty()) {
            "Sessions can only be restored before usage processing starts"
        }
        restoredSessions
            .filterNot(SessionSnapshot::isFinalized)
            .forEach { restored ->
                liveSessions[restored.packageName] = MutableSession(
                    id = restored.id,
                    packageName = restored.packageName,
                    startedAtEpochMillis = restored.startedAtEpochMillis,
                    endedAtEpochMillis = restored.endedAtEpochMillis,
                    durationMillis = restored.durationMillis,
                    inactiveSinceEpochMillis = restored.inactiveSinceEpochMillis
                        ?: restored.endedAtEpochMillis,
                )
            }
    }

    /**
     * Applies a resolved foreground window together with device state captured
     * for that same event. Accessibility can report keyguard, wallet or biometric
     * windows while the panel is on but the device is still locked. The underlying
     * app is then kept as foreground until usage becomes possible again.
     */
    fun onForegroundChanged(
        packageName: String?,
        deviceState: DeviceStateSnapshot,
    ): Change {
        if (!deviceState.isAvailable) return onDeviceStateChanged(deviceState)

        val now = clock.millis()
        val finalized = advanceTo(now)
        if (foregroundPackage != packageName) foregroundPackage?.let { pauseSession(it, now) }
        screenOn = true
        foregroundPackage = packageName
        return Change(
            finalizedSessions = finalized,
            sessionStarted = packageName != null && activateSession(packageName, now),
        )
    }

    /** Reconciles an event that does not replace the resolved foreground app. */
    fun onDeviceStateChanged(deviceState: DeviceStateSnapshot): Change {
        val now = clock.millis()
        val finalized = advanceTo(now)
        val packageName = foregroundPackage
        var sessionStarted = false
        if (packageName != null && screenOn != deviceState.isAvailable) {
            if (deviceState.isAvailable) {
                sessionStarted = activateSession(packageName, now)
            } else {
                pauseSession(packageName, now)
            }
        }
        screenOn = deviceState.isAvailable
        return Change(finalizedSessions = finalized, sessionStarted = sessionStarted)
    }

    fun tick(): Change = Change(finalizedSessions = advanceTo(clock.millis()))

    /** Advances in the old zone before adopting a new device timezone. */
    fun updateZone(newZoneId: ZoneId): Change {
        val change = tick()
        zoneId = newZoneId
        return change
    }

    fun snapshot(): Snapshot = Snapshot(
        sessions = liveSessions.values.map { it.snapshot(isFinalized = false) },
        counters = counters.map { (key, counter) ->
            DailyCounterSnapshot(
                date = key.date,
                packageName = key.packageName,
                openings = counter.openings,
                durationMillis = counter.durationMillis,
            )
        },
    )

    fun requiresTicking(): Boolean = liveSessions.isNotEmpty()

    /**
     * Removes a just-created opening when enforcement immediately rejects the launch. This
     * keeps blocked attempts out of the user's allowance; a later confirmed friction grant
     * therefore makes exactly one real opening available.
     */
    fun rejectJustStartedOpening() {
        val session = liveSessions.remove(foregroundPackage) ?: return
        foregroundPackage = null
        counterAt(session.startedAtEpochMillis, session.packageName).openings -= 1
    }

    private fun activateSession(packageName: String, now: Long): Boolean {
        val existing = liveSessions[packageName]
        val session = existing ?: MutableSession(
            id = UUID.randomUUID().toString(),
            packageName = packageName,
            startedAtEpochMillis = now,
            endedAtEpochMillis = now,
        ).also {
            liveSessions[packageName] = it
            counterAt(now, packageName).openings += 1
        }

        session.inactiveSinceEpochMillis = null
        session.activeSinceEpochMillis = now
        session.endedAtEpochMillis = maxOf(session.endedAtEpochMillis, now)
        return existing == null
    }

    private fun pauseSession(packageName: String, now: Long) {
        val session = liveSessions[packageName] ?: return
        session.activeSinceEpochMillis = null
        session.inactiveSinceEpochMillis = session.inactiveSinceEpochMillis ?: now
        session.endedAtEpochMillis = maxOf(session.endedAtEpochMillis, now)
    }

    private fun advanceTo(now: Long): List<SessionSnapshot> {
        if (now < (lastProcessedEpochMillis ?: now)) restartTimersAt(now)
        lastProcessedEpochMillis = now

        liveSessions.values.forEach { session ->
            val activeSince = session.activeSinceEpochMillis ?: return@forEach
            if (now > activeSince) {
                session.durationMillis += now - activeSince
                session.endedAtEpochMillis = now
                session.activeSinceEpochMillis = now
                addDuration(session.packageName, activeSince, now)
            }
        }

        val expired = liveSessions.values.filter { session ->
            session.inactiveSinceEpochMillis?.let { now - it > DEBOUNCE_MILLIS } == true
        }
        return expired.map { session ->
            liveSessions.remove(session.packageName)
            session.endedAtEpochMillis = checkNotNull(session.inactiveSinceEpochMillis)
            session.snapshot(isFinalized = true)
        }
    }

    /** The device clock was set back: count on from the new time instead of adding the jump. */
    private fun restartTimersAt(now: Long) {
        liveSessions.values.forEach { session ->
            session.activeSinceEpochMillis = session.activeSinceEpochMillis?.let { now }
            session.inactiveSinceEpochMillis =
                session.inactiveSinceEpochMillis?.coerceAtMost(now)
        }
    }

    private fun addDuration(
        packageName: String,
        startEpochMillis: Long,
        endEpochMillis: Long,
    ) {
        var segmentStart = startEpochMillis
        while (segmentStart < endEpochMillis) {
            val nextDayStart = dateAt(segmentStart)
                .plusDays(1)
                .atStartOfDay(zoneId)
                .toInstant()
                .toEpochMilli()
            val segmentEnd = minOf(endEpochMillis, nextDayStart)
            counterAt(segmentStart, packageName).durationMillis += segmentEnd - segmentStart
            segmentStart = segmentEnd
        }
    }

    private fun counterAt(epochMillis: Long, packageName: String): MutableCounter =
        counters.getOrPut(CounterKey(dateAt(epochMillis), packageName), ::MutableCounter)

    private fun dateAt(epochMillis: Long): LocalDate = Instant
        .ofEpochMilli(epochMillis)
        .atZone(zoneId)
        .toLocalDate()

    private companion object {
        const val DEBOUNCE_MILLIS = 60_000L
    }
}
