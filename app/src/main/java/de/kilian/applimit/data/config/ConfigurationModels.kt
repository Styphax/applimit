package de.kilian.applimit.data.config

import java.time.DayOfWeek

/** Apps and groups are sorted alphabetically. */
data class ConfigurationSnapshot(
    val apps: List<MonitoredApp> = emptyList(),
    val groups: List<AppGroup> = emptyList(),
    val plans: List<UsagePlan> = emptyList(),
    val limitRules: List<LimitRule> = emptyList(),
) {
    fun packagesOf(target: LimitTarget): Set<String> = when (target) {
        is LimitTarget.App -> setOf(target.packageName)
        is LimitTarget.Group -> apps
            .filter { it.groupId == target.groupId }
            .mapTo(mutableSetOf()) { it.packageName }
    }

    /** Null if the app is no longer monitored or the group was deleted. */
    fun labelOf(target: LimitTarget): String? = when (target) {
        is LimitTarget.App -> apps.firstOrNull { it.packageName == target.packageName }?.label
        is LimitTarget.Group -> groups.firstOrNull { it.id == target.groupId }?.name
    }
}

data class MonitoredApp(
    val packageName: String,
    val label: String,
    val groupId: Long?,
)

data class AppGroup(
    val id: Long,
    val name: String,
)

data class UsagePlan(
    val id: Long,
    val name: String,
    val weekdays: Set<DayOfWeek>,
)

data class PlanInput(
    val id: Long? = null,
    val name: String,
    val weekdays: Set<DayOfWeek>,
)

/** The storage values are written to Room and must not change. */
sealed interface LimitTarget {
    val storageType: String
    val storageId: String
    val storageKey: String get() = "$storageType:$storageId"

    data class App(val packageName: String) : LimitTarget {
        override val storageType get() = "APP"
        override val storageId get() = packageName
    }

    data class Group(val groupId: Long) : LimitTarget {
        override val storageType get() = "GROUP"
        override val storageId get() = groupId.toString()
    }

    companion object {
        fun fromStorage(type: String, id: String): LimitTarget? = when (type) {
            "APP" -> App(id)
            "GROUP" -> id.toLongOrNull()?.let(::Group)
            else -> null
        }
    }
}

enum class LimitRuleType {
    OPENINGS,
    MINUTES,
    TIME_WINDOW,
}

data class LimitRule(
    val planId: Long,
    val target: LimitTarget,
    val type: LimitRuleType,
    /** OPENINGS and MINUTES: the daily amount. TIME_WINDOW: inclusive start minute of day. */
    val value: Int,
    /** Exclusive end minute of day for TIME_WINDOW, otherwise null. */
    val endMinute: Int? = null,
)
