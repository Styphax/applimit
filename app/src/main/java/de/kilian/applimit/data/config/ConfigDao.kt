package de.kilian.applimit.data.config

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

@Dao
interface ConfigDao {
    @Query("SELECT * FROM monitored_apps ORDER BY label COLLATE NOCASE, packageName")
    suspend fun getMonitoredApps(): List<MonitoredAppEntity>

    @Query("SELECT * FROM app_groups ORDER BY name COLLATE NOCASE, id")
    suspend fun getGroups(): List<AppGroupEntity>

    @Query("SELECT * FROM plans ORDER BY id")
    suspend fun getPlans(): List<PlanEntity>

    @Query("SELECT * FROM limit_rules")
    suspend fun getLimitRules(): List<LimitRuleEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM monitored_apps WHERE packageName = :packageName)")
    suspend fun monitoredAppExists(packageName: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM app_groups WHERE id = :groupId)")
    suspend fun groupExists(groupId: Long): Boolean

    /** Keeps the group of an app that is already monitored. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMonitoredApp(app: MonitoredAppEntity)

    @Query("DELETE FROM monitored_apps WHERE packageName = :packageName")
    suspend fun deleteMonitoredApp(packageName: String)

    @Insert
    suspend fun insertGroup(group: AppGroupEntity)

    @Query("UPDATE app_groups SET name = :name WHERE id = :groupId")
    suspend fun updateGroupName(groupId: Long, name: String): Int

    @Query("DELETE FROM app_groups WHERE id = :groupId")
    suspend fun deleteGroup(groupId: Long): Int

    @Query("UPDATE monitored_apps SET groupId = :groupId WHERE packageName = :packageName")
    suspend fun updateAppGroup(packageName: String, groupId: Long?): Int

    @Insert
    suspend fun insertPlan(plan: PlanEntity)

    @Update
    suspend fun updatePlan(plan: PlanEntity)

    @Query("DELETE FROM plans WHERE id = :planId")
    suspend fun deletePlan(planId: Long)

    @Insert
    suspend fun insertLimitRules(rules: List<LimitRuleEntity>)

    @Query(
        """
        DELETE FROM limit_rules
        WHERE planId = :planId AND targetType = :targetType AND targetId = :targetId
        """,
    )
    suspend fun deletePlanRulesForTarget(planId: Long, targetType: String, targetId: String)

    @Query("DELETE FROM limit_rules WHERE targetType = :targetType AND targetId = :targetId")
    suspend fun deleteLimitRulesForTarget(targetType: String, targetId: String)
}
