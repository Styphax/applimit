package de.kilian.applimit.data.usage

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import de.kilian.applimit.data.config.LimitTarget

@Entity(
    tableName = "usage_sessions",
    indices = [Index(value = ["isFinalized"])],
)
data class UsageSessionEntity(
    @PrimaryKey
    val id: String,
    val packageName: String,
    val startedAtEpochMillis: Long,
    val endedAtEpochMillis: Long,
    val durationMillis: Long,
    val inactiveSinceEpochMillis: Long?,
    val isFinalized: Boolean,
)

@Entity(
    tableName = "daily_counters",
    primaryKeys = ["date", "packageName"],
)
data class DailyCounterEntity(
    val date: String,
    val packageName: String,
    val openings: Int,
    val durationMillis: Long,
)

/**
 * Extension totals for one rule target on one local date. Keyed by target instead of package,
 * so that extending an app limit does not also extend the budget of its group.
 */
@Entity(
    tableName = "daily_limit_grants",
    primaryKeys = ["date", "targetType", "targetId"],
)
data class DailyLimitGrantEntity(
    val date: String,
    val targetType: String,
    val targetId: String,
    @ColumnInfo(defaultValue = "0")
    val grantedOpenings: Int,
    @ColumnInfo(defaultValue = "0")
    val grantedMinutes: Int,
) {
    val target: LimitTarget? get() = LimitTarget.fromStorage(targetType, targetId)
}

/** One confirmed extension on the friction screen. */
@Entity(
    tableName = "friction_events",
    indices = [Index(value = ["date"])],
)
data class FrictionEventEntity(
    @PrimaryKey
    val id: String,
    val date: String,
    val timestampEpochMillis: Long,
    val triggeringPackageName: String,
    /** APP, GROUP or MULTIPLE. */
    val targetType: String,
    /** Target id, or a comma-separated list of APP: and GROUP: keys for MULTIPLE. */
    val targetId: String,
    /** OPENINGS, MINUTES or MULTIPLE. */
    val ruleType: String,
    val grantedOpenings: Int,
    val grantedMinutes: Int,
) {
    companion object {
        const val MULTIPLE = "MULTIPLE"
    }
}

@Entity(
    tableName = "raw_usage_events",
    indices = [Index(value = ["timestampEpochMillis"])],
)
data class RawUsageEventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val timestampEpochMillis: Long,
    val eventType: String,
    val reportedPackage: String?,
    val resolvedPackage: String?,
    val decision: String,
    val className: String?,
    val screenOn: Boolean,
) {
    companion object {
        /** One block screen shown for resolvedPackage. The dashboard counts these. */
        const val BLOCK_SHOWN = "BLOCK_SHOWN"
    }
}

/** How often one app was blocked on [date]. */
data class BlockCount(
    val date: String,
    val packageName: String,
    val blocks: Int,
)
