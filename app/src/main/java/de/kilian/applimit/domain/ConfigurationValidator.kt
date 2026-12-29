package de.kilian.applimit.domain

import de.kilian.applimit.data.config.LimitRuleInput
import de.kilian.applimit.data.config.LimitRuleType
import de.kilian.applimit.data.config.PlanInput
import java.time.DayOfWeek
import java.util.Locale

/** Last check before configuration reaches Room; the screens already block invalid input. */
object ConfigurationValidator {
    fun requireValidPlans(plans: List<PlanInput>) {
        val names = plans.map { it.name.trim().lowercase(Locale.ROOT) }
        require(names.none(String::isEmpty)) { "Plan names must not be blank" }
        require(names.distinct().size == names.size) { "Plan names must be unique" }
        DayOfWeek.entries.forEach { day ->
            require(plans.count { day in it.weekdays } == 1) { "$day must belong to exactly one plan" }
        }
    }

    fun requireValidRule(input: LimitRuleInput) {
        val end = input.endMinute
        when (input.type) {
            LimitRuleType.OPENINGS -> require(input.value > 0) { "Opening limit must be positive" }
            LimitRuleType.MINUTES -> require(input.value in 1..MINUTES_PER_DAY) {
                "Minute limit must be between 1 and 1440"
            }
            LimitRuleType.TIME_WINDOW -> require(
                end != null && end <= MINUTES_PER_DAY && input.value in 0 until end,
            ) { "Allowed time window must satisfy 0 <= start < end <= 1440" }
        }
    }

    private const val MINUTES_PER_DAY = 24 * 60
}
