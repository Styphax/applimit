package de.kilian.applimit.data.config

import android.content.Context
import androidx.room.withTransaction
import de.kilian.applimit.data.usage.AppLimitDatabase
import de.kilian.applimit.domain.ConfigurationValidator
import java.time.DayOfWeek
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class ConfigRepository(context: Context) {
    private val database = AppLimitDatabase.get(context)
    private val dao = database.configDao()

    fun observeConfiguration(): Flow<ConfigurationSnapshot> = database.invalidationTracker
        .createFlow("monitored_apps", "app_groups", "plans", "limit_rules")
        .map { getConfiguration() }
        .distinctUntilChanged()

    suspend fun getConfiguration(): ConfigurationSnapshot = database.withTransaction {
        ConfigurationSnapshot(
            apps = dao.getMonitoredApps().map(MonitoredAppEntity::toModel),
            groups = dao.getGroups().map(AppGroupEntity::toModel),
            plans = dao.getPlans().map(PlanEntity::toModel),
            limitRules = dao.getLimitRules().map(LimitRuleEntity::toModel),
        )
    }

    suspend fun startMonitoring(packageName: String, label: String) {
        dao.insertMonitoredApp(MonitoredAppEntity(packageName, label, groupId = null))
    }

    /** Also deletes the limits of the app. */
    suspend fun stopMonitoring(packageName: String) {
        database.withTransaction {
            deleteLimitRules(LimitTarget.App(packageName))
            dao.deleteMonitoredApp(packageName)
        }
    }

    suspend fun createGroup(name: String) {
        dao.insertGroup(AppGroupEntity(name = name))
    }

    suspend fun renameGroup(groupId: Long, name: String) {
        check(dao.updateGroupName(groupId, name) == 1) { "Unknown group id: $groupId" }
    }

    suspend fun deleteGroup(groupId: Long) {
        database.withTransaction {
            deleteLimitRules(LimitTarget.Group(groupId))
            check(dao.deleteGroup(groupId) == 1) { "Unknown group id: $groupId" }
        }
    }

    suspend fun assignAppToGroup(packageName: String, groupId: Long?) {
        check(dao.updateAppGroup(packageName, groupId) == 1) {
            "Unknown monitored app: $packageName"
        }
    }

    suspend fun replacePlans(plans: List<PlanInput>) {
        ConfigurationValidator.requireValidPlans(plans)
        database.withTransaction {
            val existingIds = dao.getPlans().map(PlanEntity::id)
            val retainedIds = plans.mapNotNull(PlanInput::id)
            require(existingIds.containsAll(retainedIds)) { "A plan id does not exist" }
            (existingIds - retainedIds).forEach { dao.deletePlan(it) }
            plans.forEach { input ->
                val mask = input.weekdays.toWeekdayMask()
                if (input.id == null) {
                    dao.insertPlan(PlanEntity(name = input.name, weekdayMask = mask))
                } else {
                    dao.updatePlan(PlanEntity(input.id, input.name, mask))
                }
            }
        }
    }

    /** [rules] are all limits that [target] should have in the plan. */
    suspend fun replaceLimitRules(planId: Long, target: LimitTarget, rules: List<LimitRule>) {
        rules.forEach(ConfigurationValidator::requireValidRule)
        database.withTransaction {
            // Limits reference their target only by text, so Room cannot check this.
            require(targetExists(target)) { "Unknown limit target: $target" }
            dao.deletePlanRulesForTarget(planId, target.storageType, target.storageId)
            dao.insertLimitRules(
                rules.map { rule ->
                    LimitRuleEntity(
                        planId = planId,
                        targetType = target.storageType,
                        targetId = target.storageId,
                        ruleType = rule.type.name,
                        value = rule.value,
                        endMinute = rule.endMinute,
                    )
                },
            )
        }
    }

    private suspend fun deleteLimitRules(target: LimitTarget) {
        dao.deleteLimitRulesForTarget(target.storageType, target.storageId)
    }

    private suspend fun targetExists(target: LimitTarget): Boolean = when (target) {
        is LimitTarget.App -> dao.monitoredAppExists(target.packageName)
        is LimitTarget.Group -> dao.groupExists(target.groupId)
    }
}

private fun MonitoredAppEntity.toModel() = MonitoredApp(packageName, label, groupId)
private fun AppGroupEntity.toModel() = AppGroup(id, name)
private fun PlanEntity.toModel() = UsagePlan(id, name, weekdayMask.toWeekdays())
private fun LimitRuleEntity.toModel() = LimitRule(
    planId = planId,
    target = LimitTarget.fromStorage(targetType, targetId)
        ?: error("Unknown limit target: $targetType:$targetId"),
    type = LimitRuleType.valueOf(ruleType),
    value = value,
    endMinute = endMinute,
)

private fun Set<DayOfWeek>.toWeekdayMask(): Int = fold(0) { mask, day ->
    mask or (1 shl (day.value - 1))
}
private fun Int.toWeekdays(): Set<DayOfWeek> = DayOfWeek.entries.filterTo(linkedSetOf()) { day ->
    this and (1 shl (day.value - 1)) != 0
}
