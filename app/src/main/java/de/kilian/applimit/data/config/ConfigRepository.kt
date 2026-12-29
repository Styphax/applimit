package de.kilian.applimit.data.config

import android.content.Context
import androidx.room.withTransaction
import de.kilian.applimit.data.usage.AppLimitDatabase
import de.kilian.applimit.domain.ConfigurationValidator
import java.time.DayOfWeek
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class ConfigRepository private constructor(
    private val database: AppLimitDatabase,
) {
    private val dao = database.configDao()

    fun observeConfiguration(): Flow<ConfigurationSnapshot> = database.invalidationTracker
        .createFlow(
            "monitored_apps",
            "app_groups",
            "plans",
            "limit_rules",
            emitInitialState = true,
        )
        .map { getConfiguration() }
        .distinctUntilChanged()

    suspend fun getConfiguration(): ConfigurationSnapshot = database.withTransaction {
        readConfiguration()
    }

    suspend fun replaceMonitoredApps(apps: List<MonitoredAppInput>) {
        ConfigurationValidator.validateMonitoredApps(apps).requireValid()
        database.withTransaction {
            val existingByPackage = dao.getMonitoredApps().associateBy { it.packageName }
            val desiredByPackage = apps.associateBy { it.packageName }

            apps.forEach { input ->
                val existing = existingByPackage[input.packageName]
                dao.upsertMonitoredApps(
                    listOf(
                        MonitoredAppEntity(
                            packageName = input.packageName,
                            label = input.label.trim(),
                            iconReference = input.iconReference,
                            groupId = existing?.groupId,
                        ),
                    ),
                )
            }
            existingByPackage.values
                .filterNot { it.packageName in desiredByPackage }
                .forEach { existing ->
                    dao.deleteLimitRulesForTarget(TARGET_APP, existing.packageName)
                    dao.deleteMonitoredApp(existing.packageName)
                }
        }
    }

    suspend fun createGroup(name: String): Long = database.withTransaction {
        dao.insertGroup(AppGroupEntity(name = normalizedName(name, "Group")))
    }

    suspend fun renameGroup(groupId: Long, name: String) {
        require(groupId > 0L) { "Group id must be positive" }
        database.withTransaction {
            check(dao.updateGroupName(groupId, normalizedName(name, "Group")) == 1) {
                "Unknown group id: $groupId"
            }
        }
    }

    suspend fun deleteGroup(groupId: Long) {
        require(groupId > 0L) { "Group id must be positive" }
        database.withTransaction {
            require(dao.groupExists(groupId)) { "Unknown group id: $groupId" }
            dao.deleteLimitRulesForTarget(TARGET_GROUP, groupId.toString())
            check(dao.deleteGroup(groupId) == 1)
        }
    }

    suspend fun assignAppToGroup(packageName: String, groupId: Long?) {
        require(packageName.isNotBlank()) { "Package name must not be blank" }
        require(groupId == null || groupId > 0L) { "Group id must be positive" }
        database.withTransaction {
            require(dao.monitoredAppExists(packageName)) { "Unknown monitored app: $packageName" }
            require(groupId == null || dao.groupExists(groupId)) { "Unknown group id: $groupId" }
            check(dao.updateAppGroup(packageName, groupId) == 1)
        }
    }

    suspend fun replacePlans(plans: List<PlanInput>): List<UsagePlan> {
        ConfigurationValidator.validateWeekdayPartition(plans).requireValid()
        return database.withTransaction {
            applyPlanReplacement(plans)
        }
    }

    suspend fun replaceTargetLimitRules(
        planId: Long,
        target: LimitTarget,
        desiredRules: List<LimitRuleInput>,
    ) {
        require(desiredRules.all { it.id == null }) {
            "Replacement rules must use their natural key, not an id"
        }
        require(desiredRules.all { it.planId == planId && it.target == target }) {
            "Every replacement rule must belong to the requested plan and target"
        }
        require(desiredRules.map { it.type }.distinct().size == desiredRules.size) {
            "Each limit rule type may appear only once"
        }
        desiredRules.forEach { ConfigurationValidator.validateLimitRule(it).requireValid() }

        database.withTransaction {
            require(dao.planExists(planId)) { "Unknown plan id: $planId" }
            validateTarget(target)
            val (targetType, targetId) = target.toStorageTarget()
            val existingByType = dao.getLimitRulesForTarget(planId, targetType, targetId)
                .associateBy { LimitRuleType.valueOf(it.ruleType) }
            val desiredByType = desiredRules.associateBy(LimitRuleInput::type)

            LimitRuleType.entries.forEach { type ->
                val existing = existingByType[type]
                val desired = desiredByType[type]
                when {
                    desired == null && existing != null -> dao.deleteLimitRule(existing.id)
                    desired != null && (
                        existing == null ||
                            existing.value != desired.value ||
                            existing.endMinute != desired.endMinute
                        ) -> applyRule(desired)
                }
            }
        }
    }

    private suspend fun readConfiguration() = ConfigurationSnapshot(
        apps = dao.getMonitoredApps().map(MonitoredAppEntity::toModel),
        groups = dao.getGroups().map(AppGroupEntity::toModel),
        plans = dao.getPlans().map(PlanEntity::toModel),
        limitRules = dao.getLimitRules().map(LimitRuleEntity::toModel),
    )

    private suspend fun applyPlanReplacement(plans: List<PlanInput>): List<UsagePlan> {
        val existingById = dao.getPlans().associateBy(PlanEntity::id)
        val retainedIds = plans.mapNotNullTo(mutableSetOf(), PlanInput::id)
        require(retainedIds.all(existingById::containsKey)) { "A plan id does not exist" }
        existingById.keys.filterNot(retainedIds::contains).forEach { dao.deletePlan(it) }
        return plans.map { input ->
            val name = normalizedName(input.name, "Plan")
            val mask = input.weekdays.toWeekdayMask()
            val id = input.id
            if (id == null) {
                val generated = dao.insertPlan(PlanEntity(name = name, weekdayMask = mask))
                UsagePlan(generated, name, input.weekdays)
            } else {
                check(dao.updatePlan(PlanEntity(id, name, mask)) == 1)
                UsagePlan(id, name, input.weekdays)
            }
        }
    }

    private suspend fun applyRule(input: LimitRuleInput): Long {
        val existing = findRule(input)
        val (targetType, targetId) = input.target.toStorageTarget()
        val entity = LimitRuleEntity(
            id = existing?.id ?: 0L,
            planId = input.planId,
            targetType = targetType,
            targetId = targetId,
            ruleType = input.type.name,
            value = input.value,
            endMinute = input.endMinute,
        )
        return if (existing == null) dao.insertLimitRule(entity) else {
            check(dao.updateLimitRule(entity) == 1)
            existing.id
        }
    }

    private suspend fun findRule(input: LimitRuleInput): LimitRuleEntity? {
        val (targetType, targetId) = input.target.toStorageTarget()
        return dao.getLimitRule(input.planId, targetType, targetId, input.type.name)
    }

    private suspend fun validateTarget(target: LimitTarget) {
        require(targetExists(target)) { "Unknown limit target: $target" }
    }

    private suspend fun targetExists(target: LimitTarget): Boolean = when (target) {
        is LimitTarget.App -> dao.monitoredAppExists(target.packageName)
        is LimitTarget.Group -> dao.groupExists(target.groupId)
    }

    companion object {
        @Volatile
        private var instance: ConfigRepository? = null

        fun get(context: Context): ConfigRepository = instance ?: synchronized(this) {
            instance ?: ConfigRepository(AppLimitDatabase.get(context)).also { instance = it }
        }

        private const val TARGET_APP = "APP"
        private const val TARGET_GROUP = "GROUP"
    }
}

private fun normalizedName(name: String, kind: String): String = name.trim().also {
    require(it.isNotEmpty()) { "$kind name must not be blank" }
}

private fun MonitoredAppEntity.toModel() = MonitoredApp(packageName, label, iconReference, groupId)
private fun AppGroupEntity.toModel() = AppGroup(id, name)
private fun PlanEntity.toModel() = UsagePlan(id, name, weekdayMask.toWeekdays())
private fun LimitRuleEntity.toModel() = LimitRule(
    id = id,
    planId = planId,
    target = when (targetType) {
        "APP" -> LimitTarget.App(targetId)
        "GROUP" -> LimitTarget.Group(targetId.toLong())
        else -> error("Unknown target type: $targetType")
    },
    type = LimitRuleType.valueOf(ruleType),
    value = value,
    endMinute = endMinute,
)

private fun LimitTarget.toStorageTarget(): Pair<String, String> = when (this) {
    is LimitTarget.App -> "APP" to packageName
    is LimitTarget.Group -> "GROUP" to groupId.toString()
}

private fun Set<DayOfWeek>.toWeekdayMask(): Int = fold(0) { mask, day ->
    mask or (1 shl (day.value - 1))
}
private fun Int.toWeekdays(): Set<DayOfWeek> = DayOfWeek.entries.filterTo(linkedSetOf()) { day ->
    this and (1 shl (day.value - 1)) != 0
}
