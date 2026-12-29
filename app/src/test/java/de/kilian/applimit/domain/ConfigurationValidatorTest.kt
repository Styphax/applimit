package de.kilian.applimit.domain

import de.kilian.applimit.data.config.LimitRuleInput
import de.kilian.applimit.data.config.LimitRuleType
import de.kilian.applimit.data.config.LimitTarget
import de.kilian.applimit.data.config.PlanInput
import java.time.DayOfWeek
import org.junit.Assert.assertThrows
import org.junit.Test

class ConfigurationValidatorTest {
    private val weekdays = DayOfWeek.entries.take(5).toSet()
    private val weekend = DayOfWeek.entries.drop(5).toSet()

    @Test
    fun weekdayAndWeekendPlansCoverTheWeek() = ConfigurationValidator.requireValidPlans(
        listOf(PlanInput(name = "Mo-Fr", weekdays = weekdays), PlanInput(name = "Sa-So", weekdays = weekend)),
    )

    @Test
    fun missingDaysAreRejected() = assertPlansRejected(PlanInput(name = "A", weekdays = weekdays))

    @Test
    fun overlappingDaysAreRejected() = assertPlansRejected(
        PlanInput(name = "A", weekdays = weekdays + weekend),
        PlanInput(name = "B", weekdays = setOf(DayOfWeek.MONDAY)),
    )

    @Test
    fun duplicateNamesAreRejectedCaseInsensitively() = assertPlansRejected(
        PlanInput(name = "Alltag", weekdays = weekdays),
        PlanInput(name = " ALLTAG ", weekdays = weekend),
    )

    @Test
    fun limitBoundsAreAccepted() = listOf(
        rule(LimitRuleType.OPENINGS, 1),
        rule(LimitRuleType.MINUTES, 1),
        rule(LimitRuleType.MINUTES, 1_440),
        rule(LimitRuleType.TIME_WINDOW, 0, 1_440),
    ).forEach(ConfigurationValidator::requireValidRule)

    @Test
    fun outOfRangeLimitsAreRejected() = listOf(
        rule(LimitRuleType.OPENINGS, 0),
        rule(LimitRuleType.MINUTES, 0),
        rule(LimitRuleType.MINUTES, 1_441),
        rule(LimitRuleType.TIME_WINDOW, -1, 100),
        rule(LimitRuleType.TIME_WINDOW, 100, null),
        rule(LimitRuleType.TIME_WINDOW, 100, 100),
        rule(LimitRuleType.TIME_WINDOW, 1_439, 1_441),
    ).forEach { invalid ->
        assertThrows(IllegalArgumentException::class.java) {
            ConfigurationValidator.requireValidRule(invalid)
        }
    }

    private fun assertPlansRejected(vararg plans: PlanInput) {
        assertThrows(IllegalArgumentException::class.java) {
            ConfigurationValidator.requireValidPlans(plans.toList())
        }
    }

    private fun rule(type: LimitRuleType, value: Int, endMinute: Int? = null) = LimitRuleInput(
        planId = 1L,
        target = LimitTarget.App("example.app"),
        type = type,
        value = value,
        endMinute = endMinute,
    )
}
