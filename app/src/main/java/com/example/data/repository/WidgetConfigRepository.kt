package com.example.data.repository

import com.example.data.local.AppSettingsDao
import com.example.data.local.WidgetConfigDao
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.domain.model.AppLanguage
import com.example.domain.model.AppSettings
import com.example.domain.model.WidgetConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class WidgetConfigRepository(
    private val widgetConfigDao: WidgetConfigDao,
    private val appSettingsDao: AppSettingsDao
) {
    companion object {
        const val PREVIEW_WIDGET_ID = 0
    }

    fun observeAllWidgetConfigs(): Flow<List<WidgetConfig>> =
        widgetConfigDao.observeAll().map { entities ->
            val mapped = entities.map { it.toDomain() }
            if (mapped.any { it.appWidgetId == PREVIEW_WIDGET_ID }) mapped
            else listOf(WidgetConfig(appWidgetId = PREVIEW_WIDGET_ID)) + mapped
        }

    fun observeWidgetConfig(appWidgetId: Int): Flow<WidgetConfig> =
        widgetConfigDao.observeById(appWidgetId).map { entity ->
            entity?.toDomain() ?: WidgetConfig(appWidgetId = appWidgetId)
        }

    suspend fun getOrCreateWidgetConfig(appWidgetId: Int): WidgetConfig {
        val existing = widgetConfigDao.getById(appWidgetId)?.toDomain()
        if (existing != null) return existing
        val template = widgetConfigDao.getById(PREVIEW_WIDGET_ID)?.toDomain()
        val created = (template ?: WidgetConfig(appWidgetId = appWidgetId)).copy(
            appWidgetId = appWidgetId,
            isExpanded = false
        )
        widgetConfigDao.upsert(created.toEntity())
        return created
    }

    suspend fun saveWidgetConfig(config: WidgetConfig) {
        widgetConfigDao.upsert(config.toEntity())
    }

    suspend fun toggleWidgetExpanded(appWidgetId: Int): WidgetConfig {
        val current = getOrCreateWidgetConfig(appWidgetId)
        val updated = current.copy(isExpanded = !current.isExpanded)
        widgetConfigDao.upsert(updated.toEntity())
        return updated
    }

    suspend fun deleteWidgetConfigs(appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            if (id != PREVIEW_WIDGET_ID) {
                widgetConfigDao.deleteById(id)
            }
        }
    }

    fun observeAppSettings(): Flow<AppSettings> =
        appSettingsDao.observe().map { it?.toDomain() ?: AppSettings() }

    suspend fun getAppSettings(): AppSettings =
        appSettingsDao.get()?.toDomain() ?: AppSettings()

    suspend fun saveAppSettings(settings: AppSettings) {
        appSettingsDao.upsert(settings.toEntity())
    }

    suspend fun updateAppLanguage(language: AppLanguage) {
        val current = getAppSettings()
        saveAppSettings(current.copy(appLanguage = language))
    }
}
