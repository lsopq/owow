package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        OutageScheduleEntity::class,
        WidgetConfigEntity::class,
        AppSettingsEntity::class,
        MusicStateEntity::class
    ],
    version = 1,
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

        fun getInstance(context: Context): SvitloDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SvitloDatabase::class.java,
                    "svitlo_local.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
