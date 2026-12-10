package com.example.ui

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.SvitloDatabase
import com.example.data.repository.MusicRepository
import com.example.data.repository.OutageRepository
import com.example.data.repository.SyncResult
import com.example.data.repository.WidgetConfigRepository
import com.example.domain.calculator.ScheduleStatusCalculator
import com.example.domain.model.AppLanguage
import com.example.domain.model.AppSettings
import com.example.domain.model.MusicTrackState
import com.example.domain.model.OutageSchedule
import com.example.domain.model.ScheduleStatus
import com.example.domain.model.WidgetColorDefaults
import com.example.domain.model.WidgetConfig
import com.example.music.MusicSessionHelper
import com.example.widget.SvitloWidgetReceiver
import com.example.widget.SvitloWidgetUpdater
import com.example.widget.WidgetBitmapHelper
import com.example.worker.WorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class MainUiState(
    val selectedWidgetId: Int = WidgetConfigRepository.PREVIEW_WIDGET_ID,
    val allWidgetConfigs: List<WidgetConfig> = listOf(WidgetConfig(0)),
    val selectedWidgetConfig: WidgetConfig = WidgetConfig(0),
    val allSchedules: Map<String, OutageSchedule> = emptyMap(),
    val selectedSchedule: OutageSchedule? = null,
    val selectedStatus: ScheduleStatus = ScheduleStatusCalculator.calculate(null),
    val musicState: MusicTrackState = MusicTrackState(),
    val appSettings: AppSettings = AppSettings(),
    val notificationAccessGranted: Boolean = false,
    val isRefreshing: Boolean = false,
    val syncStatusMessage: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val db = SvitloDatabase.getInstance(application)
    private val outageRepository = OutageRepository(application, db.outageScheduleDao())
    private val configRepository = WidgetConfigRepository(db.widgetConfigDao(), db.appSettingsDao())
    private val musicRepository = MusicRepository(application, db.musicStateDao())

    private val selectedWidgetIdFlow = MutableStateFlow(WidgetConfigRepository.PREVIEW_WIDGET_ID)
    private val isRefreshingFlow = MutableStateFlow(false)
    private val syncMessageFlow = MutableStateFlow<String?>(null)
    private val notificationAccessFlow = MutableStateFlow(
        MusicSessionHelper.isNotificationAccessGranted(application)
    )

    private data class CoreSnapshot(
        val selectedId: Int,
        val configs: List<WidgetConfig>,
        val schedules: Map<String, OutageSchedule>,
        val music: MusicTrackState,
        val settings: AppSettings
    )

    private val coreFlow = combine(
        selectedWidgetIdFlow,
        configRepository.observeAllWidgetConfigs(),
        outageRepository.observeAllSchedules(),
        musicRepository.observeMusicState(),
        configRepository.observeAppSettings()
    ) { selectedId, configs, schedules, music, settings ->
        CoreSnapshot(selectedId, configs, schedules, music, settings)
    }

    val uiState: StateFlow<MainUiState> = combine(
        coreFlow,
        isRefreshingFlow,
        syncMessageFlow,
        notificationAccessFlow
    ) { core, refreshing, syncMsg, notifGranted ->
        val activeIds = queryPlacedAppWidgetIds()
        val filteredConfigs = core.configs.filter { cfg ->
            cfg.appWidgetId == WidgetConfigRepository.PREVIEW_WIDGET_ID || cfg.appWidgetId in activeIds
        }.ifEmpty { listOf(WidgetConfig(WidgetConfigRepository.PREVIEW_WIDGET_ID)) }

        val resolvedConfig = filteredConfigs.firstOrNull { it.appWidgetId == core.selectedId }
            ?: filteredConfigs.first()
        val schedule = core.schedules[resolvedConfig.queue]
        val status = ScheduleStatusCalculator.calculate(schedule)

        MainUiState(
            selectedWidgetId = resolvedConfig.appWidgetId,
            allWidgetConfigs = filteredConfigs,
            selectedWidgetConfig = resolvedConfig,
            allSchedules = core.schedules,
            selectedSchedule = schedule,
            selectedStatus = status,
            musicState = core.music,
            appSettings = core.settings,
            notificationAccessGranted = notifGranted,
            isRefreshing = refreshing,
            syncStatusMessage = syncMsg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = MainUiState()
    )

    init {
        viewModelScope.launch {
            syncWidgetConfigsWithSystem()
            val settings = configRepository.getAppSettings()
            WorkScheduler.ensurePeriodicSync(getApplication(), settings.refreshIntervalMinutes)
            val existing = outageRepository.getScheduleSnapshot("1.1")
            val staleAgeMillis = 15L * 60L * 1000L
            if (existing == null ||
                (System.currentTimeMillis() - existing.lastUpdatedMillis) > staleAgeMillis ||
                existing.officialImageUrl.isNullOrBlank()
            ) {
                refreshNow()
            }
            refreshNotificationAccess()
        }
    }

    fun selectWidgetId(appWidgetId: Int) {
        selectedWidgetIdFlow.value = appWidgetId
    }

    fun onAppResumed() {
        viewModelScope.launch {
            syncWidgetConfigsWithSystem()
        }
        refreshNotificationAccess()
    }

    fun refreshNotificationAccess() {
        val ctx = getApplication<Application>()
        val granted = MusicSessionHelper.isNotificationAccessGranted(ctx)
        notificationAccessFlow.value = granted
        if (granted) {
            viewModelScope.launch {
                MusicSessionHelper.syncCurrentSessionNow(ctx)
            }
        }
    }

    fun refreshNow() {
        if (isRefreshingFlow.value) return
        viewModelScope.launch {
            isRefreshingFlow.value = true
            syncMessageFlow.value = null
            when (val res = outageRepository.refreshSchedules()) {
                is SyncResult.Success -> {
                    syncMessageFlow.value = null
                    SvitloWidgetUpdater.updateAllWidgets(getApplication())
                    WorkScheduler.scheduleNextStatusBoundary(getApplication())
                }
                is SyncResult.PartialFallback -> {
                    syncMessageFlow.value = "${res.source}: ${res.message}"
                    SvitloWidgetUpdater.updateAllWidgets(getApplication())
                    WorkScheduler.scheduleNextStatusBoundary(getApplication())
                }
                is SyncResult.Failure -> {
                    syncMessageFlow.value = res.message
                    WorkScheduler.enqueueImmediateSyncWhenOnline(getApplication())
                }
            }
            isRefreshingFlow.value = false
        }
    }

    fun updateSelectedWidget(transform: (WidgetConfig) -> WidgetConfig) {
        viewModelScope.launch {
            val current = uiState.value.selectedWidgetConfig
            val updated = transform(current)
            configRepository.saveWidgetConfig(updated)
            SvitloWidgetUpdater.updateAllWidgets(getApplication())
            WorkScheduler.scheduleNextStatusBoundary(getApplication())
        }
    }

    fun resetSelectedWidgetColors() {
        updateSelectedWidget { cfg ->
            val defaults = WidgetColorDefaults.forTheme(cfg.themeMode)
            cfg.copy(
                textColorHex = defaults.textColorHex,
                onStatusColorHex = defaults.onStatusColorHex,
                offStatusColorHex = defaults.offStatusColorHex,
                currentTimeColorHex = defaults.currentTimeColorHex,
                scheduleBgColorHex = defaults.scheduleBgColorHex
            )
        }
    }

    fun applySelectedColorsToAllWidgets() {
        viewModelScope.launch {
            val src = uiState.value.selectedWidgetConfig
            val all = uiState.value.allWidgetConfigs
            for (cfg in all) {
                configRepository.saveWidgetConfig(
                    cfg.copy(
                        themeMode = src.themeMode,
                        textColorHex = src.textColorHex,
                        onStatusColorHex = src.onStatusColorHex,
                        offStatusColorHex = src.offStatusColorHex,
                        currentTimeColorHex = src.currentTimeColorHex,
                        scheduleBgColorHex = src.scheduleBgColorHex
                    )
                )
            }
            SvitloWidgetUpdater.updateAllWidgets(getApplication())
        }
    }

    fun saveBackgroundPhoto(pickedUri: Uri) {
        viewModelScope.launch {
            val current = uiState.value.selectedWidgetConfig
            val localFileUri = withContext(Dispatchers.IO) {
                copyUriToAppStorage(pickedUri, current.appWidgetId)
            } ?: return@launch
            WidgetBitmapHelper.clearBackgroundCache(current.backgroundUri)
            WidgetBitmapHelper.clearBackgroundCache(localFileUri)
            configRepository.saveWidgetConfig(current.copy(backgroundUri = localFileUri))
            SvitloWidgetUpdater.updateAllWidgets(getApplication())
        }
    }

    fun clearBackgroundPhoto() {
        viewModelScope.launch {
            val current = uiState.value.selectedWidgetConfig
            WidgetBitmapHelper.clearBackgroundCache(current.backgroundUri)
            configRepository.saveWidgetConfig(current.copy(backgroundUri = null))
            SvitloWidgetUpdater.updateAllWidgets(getApplication())
        }
    }

    fun updateAppSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            val updated = transform(uiState.value.appSettings)
            configRepository.saveAppSettings(updated)
            WorkScheduler.ensurePeriodicSync(getApplication(), updated.refreshIntervalMinutes)
            SvitloWidgetUpdater.updateAllWidgets(getApplication())
        }
    }

    fun setAppLanguage(language: AppLanguage) {
        updateAppSettings { it.copy(appLanguage = language) }
    }

    fun requestPinWidget(): Boolean {
        val ctx = getApplication<Application>()
        val manager = AppWidgetManager.getInstance(ctx)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.isRequestPinAppWidgetSupported) {
            val provider = ComponentName(ctx, SvitloWidgetReceiver::class.java)
            return manager.requestPinAppWidget(provider, null, null)
        }
        return false
    }

    private suspend fun syncWidgetConfigsWithSystem() {
        val placedIds = queryPlacedAppWidgetIds()
        for (id in placedIds) {
            configRepository.getOrCreateWidgetConfig(id)
        }
        if (placedIds.isNotEmpty() && selectedWidgetIdFlow.value == WidgetConfigRepository.PREVIEW_WIDGET_ID) {
            selectedWidgetIdFlow.value = placedIds.first()
        }
    }

    private fun queryPlacedAppWidgetIds(): Set<Int> {
        val ctx = getApplication<Application>()
        val manager = AppWidgetManager.getInstance(ctx)
        val provider = ComponentName(ctx, SvitloWidgetReceiver::class.java)
        return runCatching { manager.getAppWidgetIds(provider).toSet() }.getOrDefault(emptySet())
    }

    private fun copyUriToAppStorage(sourceUri: Uri, widgetId: Int): String? {
        if (sourceUri.scheme != "content") return null
        val ctx = getApplication<Application>()
        val dir = File(ctx.filesDir, "widget_bg").apply { mkdirs() }
        val target = File(dir, "bg_${widgetId}_${System.currentTimeMillis()}.jpg")
        return runCatching {
            val copiedBytes = ctx.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output)
                }
            } ?: 0L
            if (copiedBytes <= 0L) {
                target.delete()
                return@runCatching null
            }
            dir.listFiles()?.forEach { existing ->
                if (existing.name != target.name && existing.name.startsWith("bg_${widgetId}_")) {
                    existing.delete()
                }
            }
            Uri.fromFile(target).toString()
        }.onFailure {
            target.delete()
        }.getOrNull()
    }
}
