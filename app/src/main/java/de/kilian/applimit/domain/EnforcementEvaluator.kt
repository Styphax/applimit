package de.kilian.applimit.domain

import de.kilian.applimit.data.config.ConfigurationSnapshot
import de.kilian.applimit.data.config.LimitRule
import de.kilian.applimit.data.config.LimitRuleType
import de.kilian.applimit.data.config.LimitTarget
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Android-independent evaluation of the configured limits. */
class EnforcementEvaluator(
    private val zoneId: ZoneId,
) {
    data class GrantTotals(
        val grantedMinutes: Int = 0,
        val grantedOpenings: Int = 0,
    )

    enum class WarningKind {
        MINUTES_EIGHTY_PERCENT,
        ONE_OPENING_REMAINING,
    }

    data class Warning(
        val target: LimitTarget,
        val kind: WarningKind,
        /** Includes every confirmed extension for this exact target. */
        val effectiveLimit: Long,
    )

    data class Breach(
        val target: LimitTarget,
        val type: LimitRuleType,
    )

    data class HardBlock(
        val blockedTargets: Set<LimitTarget>,
        val nextAllowedAt: Instant?,
    )

    /** An app without limits today gets an evaluation without warnings and blocks. */
    data class Evaluation(
        val date: LocalDate,
        val warnings: List<Warning> = emptyList(),
        /** Smallest remaining time budget while it is in the final minute. */
        val countdownSeconds: Int? = null,
        val breaches: List<Breach> = emptyList(),
        val hardBlock: HardBlock? = null,
    ) {
        val requiresFriction: Boolean get() = breaches.isNotEmpty()
    }

    data class GrantDelta(
        val target: LimitTarget,
        val grantedMinutes: Int,
        val grantedOpenings: Int,
    )

    /** The two extension sizes offered on the friction screen after the countdown. */
    enum class GrantVariant(val minutes: Int, val openings: Int) {
        SMALL(minutes = 1, openings = 1),
        LARGE(minutes = 5, openings = 3),
    }

    fun evaluate(
        now: Instant,
        packageName: String,
        configuration: ConfigurationSnapshot,
        counters: Collection<UsageEngine.DailyCounterSnapshot>,
        targetGrants: Map<LimitTarget, GrantTotals> = emptyMap(),
    ): Evaluation {
        val localNow = now.atZone(zoneId)
        val date = localNow.toLocalDate()
        val rules = activeRules(localNow.dayOfWeek, packageName, configuration)

        val minuteOfDay = localNow.hour * 60 + localNow.minute
        val blockedWindows = rules.filter {
            it.type == LimitRuleType.TIME_WINDOW &&
                minuteOfDay !in it.value until requireNotNull(it.endMinute)
        }
        if (blockedWindows.isNotEmpty()) {
            return Evaluation(
                date = date,
                hardBlock = HardBlock(
                    blockedTargets = blockedWindows.mapTo(linkedSetOf(), LimitRule::target),
                    nextAllowedAt = findNextAllowedAt(localNow, packageName, configuration),
                ),
            )
        }

        val todayCounters = counters.filter { it.date == date }
        val warnings = mutableListOf<Warning>()
        val breaches = mutableListOf<Breach>()
        val countdowns = mutableListOf<Int>()

        rules.forEach { rule ->
            val packages = configuration.packagesOf(rule.target)
            val usage = todayCounters.filter { it.packageName in packages }
            val grants = targetGrants[rule.target] ?: GrantTotals()
            when (rule.type) {
                LimitRuleType.OPENINGS -> {
                    val used = usage.sumOf { it.openings.toLong() }
                    val effectiveLimit = rule.value.toLong() + grants.grantedOpenings
                    // N openings are usable. The attempt that would create N+1 is blocked.
                    if (used > effectiveLimit) {
                        breaches += Breach(rule.target, rule.type)
                    } else if (effectiveLimit >= 2L && used == effectiveLimit - 1L) {
                        warnings += Warning(
                            rule.target,
                            WarningKind.ONE_OPENING_REMAINING,
                            effectiveLimit,
                        )
                    }
                }

                LimitRuleType.MINUTES -> {
                    val used = usage.sumOf { it.durationMillis }
                    val effectiveLimit =
                        (rule.value.toLong() + grants.grantedMinutes) * MILLIS_PER_MINUTE
                    val remaining = effectiveLimit - used
                    if (remaining <= 0L) {
                        breaches += Breach(rule.target, rule.type)
                    } else {
                        if (used * 5L >= effectiveLimit * 4L) {
                            warnings += Warning(
                                rule.target,
                                WarningKind.MINUTES_EIGHTY_PERCENT,
                                effectiveLimit,
                            )
                        }
                        if (remaining <= MILLIS_PER_MINUTE) {
                            countdowns += ((remaining + 999L) / 1_000L).toInt()
                        }
                    }
                }

                LimitRuleType.TIME_WINDOW -> Unit
            }
        }

        return Evaluation(
            date = date,
            warnings = warnings,
            countdownSeconds = countdowns.minOrNull(),
            breaches = breaches,
        )
    }

    /** One confirmed passage extends every exact rule target that currently blocks. */
    fun frictionGrantDeltas(
        breaches: Collection<Breach>,
        variant: GrantVariant,
    ): List<GrantDelta> = breaches
        .groupBy(Breach::target, Breach::type)
        .map { (target, types) ->
            GrantDelta(
                target = target,
                grantedMinutes = if (LimitRuleType.MINUTES in types) variant.minutes else 0,
                grantedOpenings = if (LimitRuleType.OPENINGS in types) variant.openings else 0,
            )
        }

    fun applyGrantDeltas(
        current: Map<LimitTarget, GrantTotals>,
        deltas: Collection<GrantDelta>,
    ): Map<LimitTarget, GrantTotals> = current + deltas.associate { delta ->
        val previous = current[delta.target] ?: GrantTotals()
        delta.target to GrantTotals(
            grantedMinutes = previous.grantedMinutes + delta.grantedMinutes,
            grantedOpenings = previous.grantedOpenings + delta.grantedOpenings,
        )
    }

    /** Rules of the weekday's plan for the app itself and for its group. */
    private fun activeRules(
        dayOfWeek: DayOfWeek,
        packageName: String,
        configuration: ConfigurationSnapshot,
    ): List<LimitRule> {
        val app = configuration.apps.firstOrNull { it.packageName == packageName }
            ?: return emptyList()
        val plan = configuration.plans.firstOrNull { dayOfWeek in it.weekdays }
            ?: return emptyList()
        val targets = setOfNotNull(
            LimitTarget.App(packageName),
            app.groupId?.let(LimitTarget::Group),
        )
        return configuration.limitRules.filter { it.planId == plan.id && it.target in targets }
    }

    /** Start of the next period that lies inside every time window, at most one week ahead. */
    private fun findNextAllowedAt(
        now: ZonedDateTime,
        packageName: String,
        configuration: ConfigurationSnapshot,
    ): Instant? = (0L..7L).firstNotNullOfOrNull { offset ->
        val date = now.toLocalDate().plusDays(offset)
        val windows = activeRules(date.dayOfWeek, packageName, configuration)
            .filter { it.type == LimitRuleType.TIME_WINDOW }
        val start = windows.maxOfOrNull { it.value } ?: 0
        val end = windows.minOfOrNull { requireNotNull(it.endMinute) } ?: MINUTES_PER_DAY
        date.atTime(start / 60, start % 60)
            .atZone(zoneId)
            .takeIf { start < end && it.isAfter(now) }
            ?.toInstant()
    }

    private companion object {
        const val MILLIS_PER_MINUTE = 60_000L
        const val MINUTES_PER_DAY = 24 * 60
    }
}
