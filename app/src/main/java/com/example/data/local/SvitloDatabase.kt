package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        OutageScheduleEntity::class,
        WidgetConfigEntity::class,
        AppSettingsEntity::class,
        MusicStateEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class SvitloDatabase : RoomDatabase() {
    abstract fun outageScheduleDao(): OutageScheduleDao
    abstract fun widgetConfigDao(): WidgetConfigDao
    abstract fun appSettingsDao(): AppSettingsDao
    abstract fun musicStateDao(): MusicStateDao

    companion object {
        @Volatile
        private var INSTANCE: SvitloDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE widget_configs ADD COLUMN sizePreset TEXT NOT NULL DEFAULT 'AUTO'"
                )
            }
        }

        fun getInstance(context: Context): SvitloDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SvitloDatabase::class.java,
                    "svitlo_local.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
