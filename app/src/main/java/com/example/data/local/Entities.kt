package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.domain.model.AppLanguage
import com.example.domain.model.AppSettings
import com.example.domain.model.ConflictOption
import com.example.domain.model.FreshnessStatus
import com.example.domain.model.MusicTrackState
import com.example.domain.model.OutageInterval
import com.example.domain.model.OutageSchedule
import com.example.domain.model.OutageType
import com.example.domain.model.WidgetColorDefaults
import com.example.domain.model.WidgetConfig
import com.example.domain.model.WidgetSizePreset
import com.example.domain.model.WidgetThemeMode
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime

@Entity(tableName = "outage_schedules")
data class OutageScheduleEntity(
    @PrimaryKey val queue: String,
    val scheduleDateEpochDay: Long,
    val intervalsJson: String,
    val outageType: String,
    val lastUpdatedMillis: Long,
    val sourceName: String,
    val sourceUrl: String,
    val publicationDateMillis: Long?,
    val freshness: String,
    val rawSummary: String?,
    val officialImageUrl: String?,
    val conflictOptionsJson: String,
    val lastError: String?
)

@Entity(tableName = "widget_configs")
data class WidgetConfigEntity(
    @PrimaryKey val appWidgetId: Int,
    val queue: String,
    val themeMode: String,
    val backgroundUri: String?,
    val backgroundAlpha: Float,
    val textColorHex: Long,
    val onStatusColorHex: Long,
    val offStatusColorHex: Long,
    val scaleFactor: Float,
    val cornerRadiusDp: Int,
    val showQueue: Boolean,
    val showStatus: Boolean,
    val showNextSwitch: Boolean,
    val showMusicBlock: Boolean,
    val showAlbumArt: Boolean,
    val showTrackTitle: Boolean,
    val showArtist: Boolean,
    val showFullSchedule: Boolean,
    val isExpanded: Boolean,
    val languageCode: String,
    val sizePreset: String = WidgetSizePreset.AUTO.name,
    val currentTimeColorHex: Long = WidgetColorDefaults.DEFAULT_CURRENT_TIME,
    val scheduleBgColorHex: Long = WidgetColorDefaults.DARK_SCHEDULE_BG
)

@Entity(tableName = "app_settings")
data class AppSettingsEntity(
    @PrimaryKey val id: Int = 1,
    val refreshIntervalMinutes: Int,
    val appLanguageCode: String,
    val darkTheme: Boolean,
    val musicEnabled: Boolean
)

@Entity(tableName = "music_state")
data class MusicStateEntity(
    @PrimaryKey val id: Int = 1,
    val isPlaying: Boolean,
    val hasActiveSession: Boolean,
    val title: String,
    val artist: String,
    val packageName: String?,
    val artHash: String?,
    val artCachePath: String?,
    val updatedAtMillis: Long
)

object ScheduleJsonCodec {
    fun encodeIntervals(intervals: List<OutageInterval>): String {
        val arr = JSONArray()
        for (item in intervals) {
            val obj = JSONObject()
            obj.put("s", "%02d:%02d".format(item.startTime.hour, item.startTime.minute))
            if (item.endTime != null && !item.isOpenEnded) {
                obj.put("e", "%02d:%02d".format(item.endTime.hour, item.endTime.minute))
            }
            obj.put("open", item.isOpenEnded)
            obj.put("type", item.outageType.name)
            obj.put("mid", item.crossesMidnight)
            obj.put("eam", item.endsAtMidnight)
            arr.put(obj)
        }
        return arr.toString()
    }

    fun decodeIntervals(json: String?): List<OutageInterval> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            List(arr.length()) { idx ->
                val obj = arr.getJSONObject(idx)
                val start = LocalTime.parse(obj.getString("s"))
                val endStr = obj.optString("e", "")
                val end = if (endStr.isNotBlank()) LocalTime.parse(endStr) else null
                OutageInterval(
                    startTime = start,
                    endTime = end,
                    isOpenEnded = obj.optBoolean("open", end == null),
                    outageType = runCatching { OutageType.valueOf(obj.optString("type")) }
                        .getOrDefault(OutageType.PLANNED_GPV),
                    crossesMidnight = obj.optBoolean("mid", false),
                    endsAtMidnight = obj.optBoolean("eam", false)
                )
            }
        }.getOrDefault(emptyList())
    }

    fun encodeConflicts(conflicts: List<ConflictOption>): String {
        val arr = JSONArray()
        for (c in conflicts) {
            val obj = JSONObject()
            obj.put("src", c.sourceName)
            if (c.publicationDateMillis != null) {
                obj.put("pub", c.publicationDateMillis)
            }
            obj.put("sum", c.summary)
            obj.put("iv", encodeIntervals(c.intervals))
            arr.put(obj)
        }
        return arr.toString()
    }

    fun decodeConflicts(json: String?): List<ConflictOption> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            List(arr.length()) { idx ->
                val obj = arr.getJSONObject(idx)
                ConflictOption(
                    sourceName = obj.getString("src"),
                    publicationDateMillis = if (obj.has("pub")) obj.getLong("pub") else null,
                    summary = obj.getString("sum"),
                    intervals = decodeIntervals(obj.optString("iv"))
                )
            }
        }.getOrDefault(emptyList())
    }
}

fun OutageScheduleEntity.toDomain(): OutageSchedule = OutageSchedule(
    queue = queue,
    scheduleDate = LocalDate.ofEpochDay(scheduleDateEpochDay),
    intervals = ScheduleJsonCodec.decodeIntervals(intervalsJson),
    outageType = runCatching { OutageType.valueOf(outageType) }.getOrDefault(OutageType.UNKNOWN),
    lastUpdatedMillis = lastUpdatedMillis,
    sourceName = sourceName,
    sourceUrl = sourceUrl,
    publicationDateMillis = publicationDateMillis,
    freshness = runCatching { FreshnessStatus.valueOf(freshness) }.getOrDefault(FreshnessStatus.STALE),
    rawSummary = rawSummary,
    officialImageUrl = officialImageUrl,
    conflictOptions = ScheduleJsonCodec.decodeConflicts(conflictOptionsJson),
    lastError = lastError
)

fun OutageSchedule.toEntity(): OutageScheduleEntity = OutageScheduleEntity(
    queue = queue,
    scheduleDateEpochDay = scheduleDate.toEpochDay(),
    intervalsJson = ScheduleJsonCodec.encodeIntervals(intervals),
    outageType = outageType.name,
    lastUpdatedMillis = lastUpdatedMillis,
    sourceName = sourceName,
    sourceUrl = sourceUrl,
    publicationDateMillis = publicationDateMillis,
    freshness = freshness.name,
    rawSummary = rawSummary,
    officialImageUrl = officialImageUrl,
    conflictOptionsJson = ScheduleJsonCodec.encodeConflicts(conflictOptions),
    lastError = lastError
)

fun WidgetConfigEntity.toDomain(): WidgetConfig = WidgetConfig(
    appWidgetId = appWidgetId,
    queue = queue,
    themeMode = WidgetThemeMode.fromName(themeMode),
    sizePreset = WidgetSizePreset.fromName(sizePreset),
    backgroundUri = backgroundUri,
    backgroundAlpha = backgroundAlpha,
    textColorHex = textColorHex,
    onStatusColorHex = onStatusColorHex,
    offStatusColorHex = offStatusColorHex,
    currentTimeColorHex = currentTimeColorHex,
    scheduleBgColorHex = scheduleBgColorHex,
    scaleFactor = scaleFactor,
    cornerRadiusDp = cornerRadiusDp,
    showQueue = showQueue,
    showStatus = showStatus,
    showNextSwitch = showNextSwitch,
    showMusicBlock = showMusicBlock,
    showAlbumArt = showAlbumArt,
    showTrackTitle = showTrackTitle,
    showArtist = showArtist,
    showFullSchedule = showFullSchedule,
    isExpanded = isExpanded,
    language = AppLanguage.fromCode(languageCode)
)

fun WidgetConfig.toEntity(): WidgetConfigEntity = WidgetConfigEntity(
    appWidgetId = appWidgetId,
    queue = queue,
    themeMode = themeMode.name,
    sizePreset = sizePreset.name,
    backgroundUri = backgroundUri,
    backgroundAlpha = backgroundAlpha,
    textColorHex = textColorHex,
    onStatusColorHex = onStatusColorHex,
    offStatusColorHex = offStatusColorHex,
    currentTimeColorHex = currentTimeColorHex,
    scheduleBgColorHex = scheduleBgColorHex,
    scaleFactor = scaleFactor,
    cornerRadiusDp = cornerRadiusDp,
    showQueue = showQueue,
    showStatus = showStatus,
    showNextSwitch = showNextSwitch,
    showMusicBlock = showMusicBlock,
    showAlbumArt = showAlbumArt,
    showTrackTitle = showTrackTitle,
    showArtist = showArtist,
    showFullSchedule = showFullSchedule,
    isExpanded = isExpanded,
    languageCode = language.code
)

fun AppSettingsEntity.toDomain(): AppSettings = AppSettings(
    refreshIntervalMinutes = refreshIntervalMinutes,
    appLanguage = AppLanguage.fromCode(appLanguageCode),
    darkTheme = darkTheme,
    musicEnabled = musicEnabled
)

fun AppSettings.toEntity(): AppSettingsEntity = AppSettingsEntity(
    id = 1,
    refreshIntervalMinutes = refreshIntervalMinutes,
    appLanguageCode = appLanguage.code,
    darkTheme = darkTheme,
    musicEnabled = musicEnabled
)

fun MusicStateEntity.toDomain(): MusicTrackState = MusicTrackState(
    isPlaying = isPlaying,
    hasActiveSession = hasActiveSession,
    title = title,
    artist = artist,
    packageName = packageName,
    artHash = artHash,
    artCachePath = artCachePath,
    updatedAtMillis = updatedAtMillis
)

fun MusicTrackState.toEntity(): MusicStateEntity = MusicStateEntity(
    id = 1,
    isPlaying = isPlaying,
    hasActiveSession = hasActiveSession,
    title = title,
    artist = artist,
    packageName = packageName,
    artHash = artHash,
    artCachePath = artCachePath,
    updatedAtMillis = updatedAtMillis
)
