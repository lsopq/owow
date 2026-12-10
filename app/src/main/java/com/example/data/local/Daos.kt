package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface OutageScheduleDao {
    @Query("SELECT * FROM outage_schedules ORDER BY queue ASC")
    fun observeAll(): Flow<List<OutageScheduleEntity>>

    @Query("SELECT * FROM outage_schedules WHERE queue = :queue LIMIT 1")
    fun observeQueue(queue: String): Flow<OutageScheduleEntity?>

    @Query("SELECT * FROM outage_schedules WHERE queue = :queue LIMIT 1")
    suspend fun getQueue(queue: String): OutageScheduleEntity?

    @Query("SELECT * FROM outage_schedules")
    suspend fun getAll(): List<OutageScheduleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<OutageScheduleEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: OutageScheduleEntity)
}

@Dao
interface WidgetConfigDao {
    @Query("SELECT * FROM widget_configs ORDER BY appWidgetId ASC")
    fun observeAll(): Flow<List<WidgetConfigEntity>>

    @Query("SELECT * FROM widget_configs WHERE appWidgetId = :appWidgetId LIMIT 1")
    fun observeById(appWidgetId: Int): Flow<WidgetConfigEntity?>

    @Query("SELECT * FROM widget_configs WHERE appWidgetId = :appWidgetId LIMIT 1")
    suspend fun getById(appWidgetId: Int): WidgetConfigEntity?

    @Query("SELECT * FROM widget_configs")
    suspend fun getAll(): List<WidgetConfigEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(config: WidgetConfigEntity)

    @Query("DELETE FROM widget_configs WHERE appWidgetId = :appWidgetId")
    suspend fun deleteById(appWidgetId: Int)
}

@Dao
interface AppSettingsDao {
    @Query("SELECT * FROM app_settings WHERE id = 1 LIMIT 1")
    fun observe(): Flow<AppSettingsEntity?>

    @Query("SELECT * FROM app_settings WHERE id = 1 LIMIT 1")
    suspend fun get(): AppSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(settings: AppSettingsEntity)
}

@Dao
interface MusicStateDao {
    @Query("SELECT * FROM music_state WHERE id = 1 LIMIT 1")
    fun observe(): Flow<MusicStateEntity?>

    @Query("SELECT * FROM music_state WHERE id = 1 LIMIT 1")
    suspend fun get(): MusicStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: MusicStateEntity)
}
