package de.kilian.applimit.data.usage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface UsageDao {
    @Upsert
    suspend fun upsertSessions(sessions: List<UsageSessionEntity>)

    @Upsert
    suspend fun upsertDailyCounters(counters: List<DailyCounterEntity>)

    @Upsert
    suspend fun upsertDailyLimitGrants(grants: List<DailyLimitGrantEntity>)

    @Insert
    suspend fun insertRawEvent(event: RawUsageEventEntity)

    /** Keeps the blocks, because the dashboard shows them for past days. */
    @Query(
        """
        DELETE FROM raw_usage_events
        WHERE timestampEpochMillis < :cutoffEpochMillis
          AND eventType != '${RawUsageEventEntity.BLOCK_SHOWN}'
        """,
    )
    suspend fun deleteRawEventsBefore(cutoffEpochMillis: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertFrictionEvent(event: FrictionEventEntity)

    @Query(
        """
        SELECT * FROM daily_counters
        WHERE date = :date
        ORDER BY durationMillis DESC, openings DESC, packageName ASC
        """,
    )
    fun observeDailyCounters(date: String): Flow<List<DailyCounterEntity>>

    @Query("SELECT * FROM daily_counters WHERE date >= :startDate AND date <= :endDate")
    fun observeDailyCountersInRange(
        startDate: String,
        endDate: String,
    ): Flow<List<DailyCounterEntity>>

    @Query("SELECT * FROM daily_counters WHERE date = :date")
    suspend fun getDailyCounters(date: String): List<DailyCounterEntity>

    @Query("SELECT * FROM daily_limit_grants WHERE date = :date")
    suspend fun getDailyLimitGrants(date: String): List<DailyLimitGrantEntity>

    @Query("SELECT * FROM daily_limit_grants WHERE date = :date")
    fun observeDailyLimitGrants(date: String): Flow<List<DailyLimitGrantEntity>>

    @Query("SELECT * FROM usage_sessions WHERE isFinalized = 0")
    suspend fun getOpenSessions(): List<UsageSessionEntity>

    @Query(
        """
        SELECT * FROM usage_sessions
        WHERE startedAtEpochMillis < :dayEndEpochMillis
          AND endedAtEpochMillis >= :dayStartEpochMillis
        ORDER BY startedAtEpochMillis DESC
        LIMIT 300
        """,
    )
    fun observeSessionsForDay(
        dayStartEpochMillis: Long,
        dayEndEpochMillis: Long,
    ): Flow<List<UsageSessionEntity>>

    @Query(
        """
        SELECT * FROM raw_usage_events
        WHERE timestampEpochMillis >= :dayStartEpochMillis
          AND timestampEpochMillis < :dayEndEpochMillis
        ORDER BY timestampEpochMillis DESC, id DESC
        LIMIT 300
        """,
    )
    fun observeRawEventsForDay(
        dayStartEpochMillis: Long,
        dayEndEpochMillis: Long,
    ): Flow<List<RawUsageEventEntity>>

    @Query(
        """
        SELECT :date AS date, resolvedPackage AS packageName, COUNT(*) AS blocks
        FROM raw_usage_events
        WHERE timestampEpochMillis >= :dayStartEpochMillis
          AND timestampEpochMillis < :dayEndEpochMillis
          AND eventType = '${RawUsageEventEntity.BLOCK_SHOWN}'
        GROUP BY resolvedPackage
        """,
    )
    fun observeBlockCounts(
        date: String,
        dayStartEpochMillis: Long,
        dayEndEpochMillis: Long,
    ): Flow<List<BlockCount>>

    @Query(
        """
        SELECT * FROM friction_events
        WHERE date >= :startDate AND date <= :endDate
        ORDER BY timestampEpochMillis DESC, id DESC
        """,
    )
    fun observeFrictionEventsInRange(
        startDate: String,
        endDate: String,
    ): Flow<List<FrictionEventEntity>>
}
