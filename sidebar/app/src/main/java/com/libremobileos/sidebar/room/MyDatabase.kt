package com.libremobileos.sidebar.room

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * @author sunshine
 * @date 2021/1/31
 */
@Database(entities = [SidebarAppsEntity::class], version = 6, exportSchema = false)
abstract class MyDatabase : RoomDatabase() {
    abstract val sidebarAppsDao: SidebarAppsDao

    companion object {
        private var database: MyDatabase? = null

        // Keeps the pinned apps, dropping duplicates the unique index does not allow.
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM SidebarAppsEntity WHERE sortNum NOT IN " +
                        "(SELECT MIN(sortNum) FROM SidebarAppsEntity " +
                        "GROUP BY packageName, activityName, userId)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "`index_SidebarAppsEntity_packageName_activityName_userId` " +
                        "ON `SidebarAppsEntity` (`packageName`, `activityName`, `userId`)")
            }
        }

        @Synchronized
        fun getDatabase(context: Context): MyDatabase {
            if (database == null) {
                database = Room.databaseBuilder(context.applicationContext, MyDatabase::class.java, "database.db")
                    .allowMainThreadQueries()
                    .addMigrations(MIGRATION_5_6)
                    .fallbackToDestructiveMigration()
                    .build()
            }
            return database!!
        }
    }
}
