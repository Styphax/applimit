package de.kilian.applimit.domain

import de.kilian.applimit.data.config.ConfigurationSnapshot
import de.kilian.applimit.data.config.LimitRule
import de.kilian.applimit.data.config.LimitRuleType
import de.kilian.applimit.data.config.LimitTarget
import de.kilian.applimit.data.usage.BlockCount
import de.kilian.applimit.data.usage.DailyCounterEntity
import de.kilian.applimit.data.usage.DailyLimitGrantEntity
import de.kilian.applimit.data.usage.FrictionEventEntity
import java.time.LocalDate

data class DashboardTargetSummary(
    val target: LimitTarget,
    val label: String,
    val memberCount: Int,
    val openings: Int,
    val durationMillis: Long,
    val openingLimit: Int?,
    val minuteLimit: Int?,
    val grantedOpenings: Int,
    val grantedMinutes: Int,
    /** Block screens shown for the target's apps. Null for days before blocks were counted. */
    val blocks: Int?,
    /** Extensions confirmed in the target's apps. */
    val extensions: Int,
    /** At the limit now, or blocked or extended on this day. */
    val highlighted: Boolean,
)

data class UnmonitoredAppSummary(
    val packageName: String,
    val label: String,
    val openings: Int,
    val durationMillis: Long,
)

data class DashboardDaySummary(
    val date: LocalDate,
    val activePlanName: String?,
    val groups: List<DashboardTargetSummary>,
    val apps: List<DashboardTargetSummary>,
    val unmonitoredApps: List<UnmonitoredAppSummary>,
)

data class WeeklyDaySummary(
    val date: LocalDate,
    val openings: Int,
    val durationMillis: Long,
)

data class WeeklyDashboardSummary(
    val days: List<WeeklyDaySummary>,
    val totalOpenings: Int,
    val totalDurationMillis: Long,
)

object DashboardAggregator {
    fun aggregateDay(
        date: LocalDate,
        configuration: ConfigurationSnapshot,
        counters: List<DailyCounterEntity>,
        grants: List<DailyLimitGrantEntity>,
        frictionEvents: List<FrictionEventEntity>,
        blockCounts: List<BlockCount>,
        trackedLabels: Map<String, String>,
    ): DashboardDaySummary {
        // The lists can still hold the previously selected day until the new query returns.
        val day = date.toString()
        val dayCounters = counters.filter { it.date == day }
        val dayGrants = grants.filter { it.date == day }
        val dayEvents = frictionEvents.filter { it.date == day }
        val dayBlocks = blockCounts.filter { it.date == day }
        val activePlan = configuration.plans.firstOrNull { date.dayOfWeek in it.weekdays }
        val rules = configuration.limitRules.filter { it.planId == activePlan?.id }

        fun summary(target: LimitTarget, label: String): DashboardTargetSummary {
            val packages = configuration.packagesOf(target)
            return targetSummary(
                target = target,
                label = label,
                memberCount = packages.size,
                counters = dayCounters.filter { it.packageName in packages },
                rules = rules.filter { it.target == target },
                grant = dayGrants.firstOrNull { it.target == target },
                extensions = dayEvents.count { it.triggeringPackageName in packages },
                blocks = dayBlocks.filter { it.packageName in packages }.sumOf { it.blocks }
                    .takeIf { date >= FIRST_DAY_WITH_BLOCKS },
            )
        }

        val monitoredPackages = configuration.apps.map { it.packageName }
        return DashboardDaySummary(
            date = date,
            activePlanName = activePlan?.name,
            groups = configuration.groups
                .map { summary(LimitTarget.Group(it.id), it.name) }
                .filter { it.memberCount > 0 },
            apps = configuration.apps.map { summary(LimitTarget.App(it.packageName), it.label) },
            unmonitoredApps = dayCounters
                .filterNot { it.packageName in monitoredPackages }
                .map { counter ->
                    UnmonitoredAppSummary(
                        packageName = counter.packageName,
                        label = trackedLabels[counter.packageName] ?: counter.packageName,
                        openings = counter.openings,
                        durationMillis = counter.durationMillis,
                    )
                }
                .sortedWith(
                    compareByDescending<UnmonitoredAppSummary> { it.durationMillis }
                        .thenByDescending { it.openings }
                        .thenBy { it.label.lowercase() },
                ),
        )
    }

    fun aggregateWeek(
        endDate: LocalDate,
        configuration: ConfigurationSnapshot,
        counters: List<DailyCounterEntity>,
        target: LimitTarget?,
    ): WeeklyDashboardSummary {
        val packages = target?.let(configuration::packagesOf)
        val byDate = counters
            .filter { packages == null || it.packageName in packages }
            .groupBy(DailyCounterEntity::date)
        val days = (6L downTo 0L).map { daysAgo ->
            val date = endDate.minusDays(daysAgo)
            val records = byDate[date.toString()].orEmpty()
            WeeklyDaySummary(
                date = date,
                openings = records.sumOf(DailyCounterEntity::openings),
                durationMillis = records.sumOf(DailyCounterEntity::durationMillis),
            )
        }
        return WeeklyDashboardSummary(
            days = days,
            totalOpenings = days.sumOf(WeeklyDaySummary::openings),
            totalDurationMillis = days.sumOf(WeeklyDaySummary::durationMillis),
        )
    }

    private fun targetSummary(
        target: LimitTarget,
        label: String,
        memberCount: Int,
        counters: List<DailyCounterEntity>,
        rules: List<LimitRule>,
        grant: DailyLimitGrantEntity?,
        extensions: Int,
        blocks: Int?,
    ): DashboardTargetSummary {
        val openings = counters.sumOf(DailyCounterEntity::openings)
        val durationMillis = counters.sumOf(DailyCounterEntity::durationMillis)
        val openingLimit = rules.firstOrNull { it.type == LimitRuleType.OPENINGS }?.value
        val minuteLimit = rules.firstOrNull { it.type == LimitRuleType.MINUTES }?.value
        val grantedOpenings = grant?.grantedOpenings ?: 0
        val grantedMinutes = grant?.grantedMinutes ?: 0
        val currentlyAtLimit =
            (openingLimit != null && openings > openingLimit + grantedOpenings) ||
                (minuteLimit != null && durationMillis >=
                    (minuteLimit + grantedMinutes).toLong() * MILLIS_PER_MINUTE)

        return DashboardTargetSummary(
            target = target,
            label = label,
            memberCount = memberCount,
            openings = openings,
            durationMillis = durationMillis,
            openingLimit = openingLimit,
            minuteLimit = minuteLimit,
            grantedOpenings = grantedOpenings,
            grantedMinutes = grantedMinutes,
            blocks = blocks,
            extensions = extensions,
            highlighted = currentlyAtLimit || extensions > 0 || (blocks ?: 0) > 0,
        )
    }

    /** Version 1.1, the first one that logs every block, was released the day before. */
    private val FIRST_DAY_WITH_BLOCKS = LocalDate.of(2026, 12, 30)
    private const val MILLIS_PER_MINUTE = 60_000L
}
