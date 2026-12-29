package de.kilian.applimit.domain

import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/** Reports each local date or timezone change once, so only one caller may poll. */
class DailyResetCoordinator(
    private val clock: Clock,
    private val zoneIdProvider: () -> ZoneId,
) {
    data class Transition(
        val date: LocalDate,
        val zoneId: ZoneId,
        val dateChanged: Boolean,
        val zoneChanged: Boolean,
    )

    private var activeDate: LocalDate? = null
    private var activeZoneId: ZoneId? = null

    fun poll(): Transition {
        val zoneId = zoneIdProvider()
        val date = clock.instant().atZone(zoneId).toLocalDate()
        val transition = Transition(
            date = date,
            zoneId = zoneId,
            dateChanged = activeDate != date,
            zoneChanged = activeZoneId != zoneId,
        )
        activeDate = date
        activeZoneId = zoneId
        return transition
    }
}
