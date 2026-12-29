package de.kilian.applimit.data.usage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import de.kilian.applimit.data.config.AppGroupEntity
import de.kilian.applimit.data.config.ConfigDao
import de.kilian.applimit.data.config.LimitRuleEntity
import de.kilian.applimit.data.config.MonitoredAppEntity
import de.kilian.applimit.data.config.PlanEntity

@Database(
    entities = [
        UsageSessionEntity::class,
        DailyCounterEntity::class,
        DailyLimitGrantEntity::class,
        FrictionEventEntity::class,
        RawUsageEventEntity::class,
        AppGroupEntity::class,
        MonitoredAppEntity::class,
        PlanEntity::class,
        LimitRuleEntity::class,
    ],
    version = 6,
    exportSchema = false,
)
abstract class AppLimitDatabase : RoomDatabase() {
    abstract fun usageDao(): UsageDao
    abstract fun configDao(): ConfigDao

    companion object {
        @Volatile
        private var instance: AppLimitDatabase? = null

        fun get(context: Context): AppLimitDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                AppLimitDatabase::class.java,
                "app_limit.db",
            ).addMigrations(MIGRATION_5_6)
                .build()
                .also { instance = it }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE `pending_changes`")
            }
        }
    }
}
