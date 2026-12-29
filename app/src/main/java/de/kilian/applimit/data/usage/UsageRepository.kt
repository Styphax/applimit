package de.kilian.applimit.data.usage

import android.content.Context
import androidx.room.withTransaction
import de.kilian.applimit.data.config.LimitTarget
import de.kilian.applimit.domain.EnforcementEvaluator
import de.kilian.applimit.domain.UsageEngine
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

class UsageRepository(context: Context) {
    data class DebugDay(
        val counters: List<DailyCounterEntity> = emptyList(),
        val sessions: List<UsageSessionEntity> = emptyList(),
        val rawEvents: List<RawUsageEventEntity> = emptyList(),
    )

    data class DashboardDay(
        val counters: List<DailyCounterEntity> = emptyList(),
        val targetGrants: List<DailyLimitGrantEntity> = emptyList(),
        val frictionEvents: List<FrictionEventEntity> = emptyList(),
        val blockCounts: List<BlockCount> = emptyList(),
    )

    private val database = AppLimitDatabase.get(context)
    private val dao = database.usageDao()

    suspend fun restoreCounters(date: LocalDate): List<UsageEngine.DailyCounterSnapshot> =
        dao.getDailyCounters(date.toString()).map { entity ->
            UsageEngine.DailyCounterSnapshot(
                date = date,
                packageName = entity.packageName,
                openings = entity.openings,
                durationMillis = entity.durationMillis,
            )
        }

    suspend fun restoreTargetGrants(
        date: LocalDate,
    ): Map<LimitTarget, EnforcementEvaluator.GrantTotals> =
        dao.getDailyLimitGrants(date.toString()).mapNotNull { entity ->
            entity.target?.let { target ->
                target to EnforcementEvaluator.GrantTotals(
                    grantedMinutes = entity.grantedMinutes,
                    grantedOpenings = entity.grantedOpenings,
                )
            }
        }.toMap()

    suspend fun restoreSessions(): List<UsageEngine.SessionSnapshot> =
        dao.getOpenSessions().map { entity ->
            UsageEngine.SessionSnapshot(
                id = entity.id,
                packageName = entity.packageName,
                startedAtEpochMillis = entity.startedAtEpochMillis,
                endedAtEpochMillis = entity.endedAtEpochMillis,
                durationMillis = entity.durationMillis,
                inactiveSinceEpochMillis = entity.inactiveSinceEpochMillis,
                isFinalized = entity.isFinalized,
            )
        }

    suspend fun insertRawEvent(event: RawUsageEventEntity) {
        dao.insertRawEvent(event)
    }

    suspend fun deleteRawEventsBefore(cutoffEpochMillis: Long) {
        dao.deleteRawEventsBefore(cutoffEpochMillis)
    }

    suspend fun persist(
        snapshot: UsageEngine.Snapshot,
        finalizedSessions: List<UsageEngine.SessionSnapshot>,
    ) {
        database.withTransaction { persistUsage(snapshot, finalizedSessions) }
    }

    suspend fun persistExtension(
        snapshot: UsageEngine.Snapshot,
        targetGrants: List<DailyLimitGrantEntity>,
        frictionEvent: FrictionEventEntity,
    ) {
        database.withTransaction {
            persistUsage(snapshot, finalizedSessions = emptyList())
            dao.upsertDailyLimitGrants(targetGrants)
            dao.insertFrictionEvent(frictionEvent)
        }
    }

    private suspend fun persistUsage(
        snapshot: UsageEngine.Snapshot,
        finalizedSessions: List<UsageEngine.SessionSnapshot>,
    ) {
        dao.upsertSessions(
            (snapshot.sessions + finalizedSessions).map { session ->
                UsageSessionEntity(
                    id = session.id,
                    packageName = session.packageName,
                    startedAtEpochMillis = session.startedAtEpochMillis,
                    endedAtEpochMillis = session.endedAtEpochMillis,
                    durationMillis = session.durationMillis,
                    inactiveSinceEpochMillis = session.inactiveSinceEpochMillis,
                    isFinalized = session.isFinalized,
                )
            },
        )
        dao.upsertDailyCounters(
            snapshot.counters.map { counter ->
                DailyCounterEntity(
                    date = counter.date.toString(),
                    packageName = counter.packageName,
                    openings = counter.openings,
                    durationMillis = counter.durationMillis,
                )
            },
        )
    }

    fun observeDebugDay(date: LocalDate): Flow<DebugDay> {
        val (dayStart, dayEnd) = dayBounds(date)
        return combine(
            dao.observeDailyCounters(date.toString()),
            dao.observeSessionsForDay(dayStart, dayEnd),
            dao.observeRawEventsForDay(dayStart, dayEnd),
            ::DebugDay,
        )
    }

    fun observeDashboardDay(date: LocalDate): Flow<DashboardDay> {
        val (dayStart, dayEnd) = dayBounds(date)
        return combine(
            dao.observeDailyCounters(date.toString()),
            dao.observeDailyLimitGrants(date.toString()),
            dao.observeFrictionEventsInRange(date.toString(), date.toString()),
            dao.observeBlockCounts(date.toString(), dayStart, dayEnd),
            ::DashboardDay,
        )
    }

    private fun dayBounds(date: LocalDate): Pair<Long, Long> {
        val zoneId = ZoneId.systemDefault()
        return date.atStartOfDay(zoneId).toInstant().toEpochMilli() to
            date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
    }

    fun observeCounters(
        startDate: LocalDate,
        endDate: LocalDate,
    ): Flow<List<DailyCounterEntity>> =
        dao.observeDailyCountersInRange(startDate.toString(), endDate.toString())

    fun observeFrictionHistory(
        startDate: LocalDate,
        endDate: LocalDate,
    ): Flow<List<FrictionEventEntity>> =
        dao.observeFrictionEventsInRange(startDate.toString(), endDate.toString())
}
