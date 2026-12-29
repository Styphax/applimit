package de.kilian.applimit.domain

import de.kilian.applimit.data.config.AppGroup
import de.kilian.applimit.data.config.ConfigurationSnapshot
import de.kilian.applimit.data.config.LimitRule
import de.kilian.applimit.data.config.LimitRuleType
import de.kilian.applimit.data.config.LimitTarget
import de.kilian.applimit.data.config.MonitoredApp
import de.kilian.applimit.data.config.UsagePlan
import de.kilian.applimit.data.usage.BlockCount
import de.kilian.applimit.data.usage.DailyCounterEntity
import de.kilian.applimit.data.usage.DailyLimitGrantEntity
import de.kilian.applimit.data.usage.FrictionEventEntity
import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardAggregatorTest {
    private val monday = LocalDate.of(2026, 7, 6)

    @Test
    fun `day without data still includes monitored targets and active limits`() {
        val summary = day()

        assertEquals("Jeden Tag", summary.activePlanName)
        assertEquals(listOf("Social"), summary.groups.map { it.label })
        assertEquals(listOf("Alpha", "Beta"), summary.apps.map { it.label })
        val alpha = summary.apps.single { it.label == "Alpha" }
        assertEquals(0, alpha.openings)
        assertEquals(0L, alpha.durationMillis)
        assertEquals(10, alpha.openingLimit)
        assertFalse(alpha.highlighted)
        assertEquals(emptyList<Any>(), summary.unmonitoredApps)
    }

    @Test
    fun `app without limit keeps usage but reports no configured limit`() {
        val summary = day(
            counters = listOf(counter(monday, BETA, 3, 90_000L)),
        )

        val beta = summary.apps.single { it.label == "Beta" }
        assertEquals(3, beta.openings)
        assertEquals(90_000L, beta.durationMillis)
        assertNull(beta.openingLimit)
        assertNull(beta.minuteLimit)
    }

    @Test
    fun `group aggregation sums members and applies group grant once`() {
        val summary = day(
            counters = listOf(
                counter(monday, ALPHA, 2, 120_000L),
                counter(monday, BETA, 4, 240_000L),
            ),
            grants = listOf(DailyLimitGrantEntity(monday.toString(), "GROUP", "1", 0, 5)),
            frictionEvents = listOf(
                FrictionEventEntity("event", monday.toString(), 0L, BETA, "GROUP", "1", "MINUTES", 0, 5),
            ),
        )

        val group = summary.groups.single()
        assertEquals(6, group.openings)
        assertEquals(360_000L, group.durationMillis)
        assertEquals(15, group.minuteLimit)
        assertEquals(5, group.grantedMinutes)
        assertEquals(1, group.extensions)
        val beta = summary.apps.single { it.label == "Beta" }
        assertEquals(1, beta.extensions)
        assertTrue(beta.highlighted)
        val alpha = summary.apps.single { it.label == "Alpha" }
        assertEquals(0, alpha.extensions)
        assertFalse(alpha.highlighted)
    }

    @Test
    fun `blocks count per app and group and ignore other days`() {
        val date = LocalDate.of(2026, 12, 30)
        val summary = day(
            date = date,
            blockCounts = listOf(
                BlockCount(date.toString(), ALPHA, 3),
                BlockCount(date.toString(), BETA, 1),
                BlockCount(date.minusDays(1).toString(), ALPHA, 9),
            ),
        )

        assertEquals(4, summary.groups.single().blocks)
        val alpha = summary.apps.single { it.label == "Alpha" }
        assertEquals(3, alpha.blocks)
        assertEquals(0, alpha.extensions)
        assertTrue(alpha.highlighted)
    }

    @Test
    fun `days before blocks were logged have no block count`() {
        val date = LocalDate.of(2026, 12, 29)
        val summary = day(date = date, blockCounts = listOf(BlockCount(date.toString(), ALPHA, 1)))

        assertNull(summary.apps.single { it.label == "Alpha" }.blocks)
    }

    @Test
    fun `unmonitored tracked apps are sorted by duration`() {
        val summary = day(
            counters = listOf(
                counter(monday, "other.short", 7, 10_000L),
                counter(monday, "other.long", 1, 70_000L),
            ),
            trackedLabels = mapOf("other.long" to "Long App"),
        )

        assertEquals(
            listOf("other.long", "other.short"),
            summary.unmonitoredApps.map { it.packageName },
        )
        assertEquals("Long App", summary.unmonitoredApps.first().label)
    }

    @Test
    fun `week aggregation fills empty days and supports group selection`() {
        val usage = listOf(
            counter(monday, ALPHA, 2, 60_000L),
            counter(monday, BETA, 3, 120_000L),
            counter(monday.plusDays(6), ALPHA, 4, 300_000L),
            counter(monday.plusDays(6), "outside", 99, 999_000L),
        )

        val summary = DashboardAggregator.aggregateWeek(
            endDate = monday.plusDays(6),
            configuration = configuration(),
            counters = usage,
            target = LimitTarget.Group(1L),
        )

        assertEquals(7, summary.days.size)
        assertEquals(5, summary.days.first().openings)
        assertEquals(0, summary.days[1].openings)
        assertEquals(4, summary.days.last().openings)
        assertEquals(9, summary.totalOpenings)
        assertEquals(480_000L, summary.totalDurationMillis)
    }

    private fun day(
        date: LocalDate = monday,
        counters: List<DailyCounterEntity> = emptyList(),
        grants: List<DailyLimitGrantEntity> = emptyList(),
        frictionEvents: List<FrictionEventEntity> = emptyList(),
        blockCounts: List<BlockCount> = emptyList(),
        trackedLabels: Map<String, String> = emptyMap(),
    ) = DashboardAggregator.aggregateDay(
        date,
        configuration(),
        counters,
        grants,
        frictionEvents,
        blockCounts,
        trackedLabels,
    )

    private fun counter(date: LocalDate, packageName: String, openings: Int, durationMillis: Long) =
        DailyCounterEntity(date.toString(), packageName, openings, durationMillis)

    private fun configuration() = ConfigurationSnapshot(
        apps = listOf(
            MonitoredApp(ALPHA, "Alpha", 1L),
            MonitoredApp(BETA, "Beta", 1L),
        ),
        groups = listOf(AppGroup(1L, "Social")),
        plans = listOf(UsagePlan(10L, "Jeden Tag", DayOfWeek.entries.toSet())),
        limitRules = listOf(
            LimitRule(10L, LimitTarget.App(ALPHA), LimitRuleType.OPENINGS, 10),
            LimitRule(10L, LimitTarget.Group(1L), LimitRuleType.MINUTES, 15),
        ),
    )

    private companion object {
        const val ALPHA = "app.alpha"
        const val BETA = "app.beta"
    }
}
