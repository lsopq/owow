package com.example.domain.model

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

val KYIV_ZONE: ZoneId = ZoneId.of("Europe/Kyiv")

val SUPPORTED_QUEUES: List<String> = listOf(
    "1.1", "1.2",
    "2.1", "2.2",
    "3.1", "3.2",
    "4.1", "4.2",
    "5.1", "5.2",
    "6.1", "6.2"
)

enum class AppLanguage(val code: String, val nativeLabel: String) {
    UK("uk", "Українська"),
    EN("en", "English"),
    HU("hu", "Magyar"),
    RU("ru", "Русский");

    companion object {
        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: UK
    }
}

enum class OutageType {
    PLANNED_GPV,
    EMERGENCY_GAV,
    UNKNOWN
}

enum class PowerState {
    ON,
    OFF,
    NO_DATA
}

enum class FreshnessStatus {
    FRESH,
    STALE,
    CONFLICT,
    NO_DATA
}

enum class WidgetThemeMode {
    DARK,
    LIGHT;

    companion object {
        fun fromName(name: String?): WidgetThemeMode =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: DARK
    }
}

enum class WidgetSizePreset {
    AUTO,
    COMPACT,
    MEDIUM,
    LARGE;

    companion object {
        fun fromName(name: String?): WidgetSizePreset =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: AUTO
    }
}

data class OutageInterval(
    val startTime: LocalTime,
    val endTime: LocalTime?,
    val isOpenEnded: Boolean = endTime == null,
    val outageType: OutageType = OutageType.PLANNED_GPV,
    val crossesMidnight: Boolean = endTime != null && endTime != LocalTime.MIDNIGHT && endTime.isBefore(startTime),
    val endsAtMidnight: Boolean = endTime == LocalTime.MIDNIGHT && startTime != LocalTime.MIDNIGHT && !crossesMidnight
) {
    fun formatRange(pendingLabel: String = "..."): String {
        val startStr = "%02d:%02d".format(startTime.hour, startTime.minute)
        val endStr = when {
            endTime == null || isOpenEnded -> pendingLabel
            endsAtMidnight -> "24:00"
            else -> "%02d:%02d".format(endTime.hour, endTime.minute)
        }
        return "$startStr–$endStr"
    }
}

data class LightInterval(
    val startTime: LocalTime,
    val endTime: LocalTime,
    val endsAtMidnight: Boolean = false
) {
    fun formatRange(): String {
        val startStr = "%02d:%02d".format(startTime.hour, startTime.minute)
        val endStr = if (endsAtMidnight) "24:00" else "%02d:%02d".format(endTime.hour, endTime.minute)
        return "$startStr–$endStr"
    }
}

data class ConflictOption(
    val sourceName: String,
    val publicationDateMillis: Long?,
    val summary: String,
    val intervals: List<OutageInterval>
)

data class OutageSchedule(
    val queue: String,
    val scheduleDate: LocalDate,
    val intervals: List<OutageInterval>,
    val outageType: OutageType,
    val lastUpdatedMillis: Long,
    val sourceName: String,
    val sourceUrl: String,
    val publicationDateMillis: Long?,
    val freshness: FreshnessStatus,
    val rawSummary: String? = null,
    val officialImageUrl: String? = null,
    val conflictOptions: List<ConflictOption> = emptyList(),
    val lastError: String? = null
)

data class ScheduleStatus(
    val powerState: PowerState,
    val nextSwitchTime: LocalTime?,
    val nextSwitchIsOff: Boolean,
    val nextSwitchPending: Boolean,
    val currentInterval: OutageInterval?,
    val todayIntervals: List<OutageInterval>,
    val lightIntervals: List<LightInterval>,
    val isStale: Boolean,
    val hasConflict: Boolean,
    val hasData: Boolean
)

object WidgetColorDefaults {
    const val DARK_TEXT = 0xFFF2F5F8L
    const val LIGHT_TEXT = 0xFF101721L
    const val DARK_SCHEDULE_BG = 0xFF151C26L
    const val LIGHT_SCHEDULE_BG = 0xFFE8EEF5L
    const val DEFAULT_ON = 0xFF2EE59DL
    const val DEFAULT_OFF = 0xFFFF5C5CL
    const val DEFAULT_CURRENT_TIME = 0xFFFFD166L

    fun forTheme(themeMode: WidgetThemeMode): WidgetColorPalette = when (themeMode) {
        WidgetThemeMode.DARK -> WidgetColorPalette(
            textColorHex = DARK_TEXT,
            onStatusColorHex = DEFAULT_ON,
            offStatusColorHex = DEFAULT_OFF,
            currentTimeColorHex = DEFAULT_CURRENT_TIME,
            scheduleBgColorHex = DARK_SCHEDULE_BG
        )
        WidgetThemeMode.LIGHT -> WidgetColorPalette(
            textColorHex = LIGHT_TEXT,
            onStatusColorHex = 0xFF0E9F6EL,
            offStatusColorHex = 0xFFE02424L,
            currentTimeColorHex = 0xFFD97706L,
            scheduleBgColorHex = LIGHT_SCHEDULE_BG
        )
    }
}

data class WidgetColorPalette(
    val textColorHex: Long,
    val onStatusColorHex: Long,
    val offStatusColorHex: Long,
    val currentTimeColorHex: Long,
    val scheduleBgColorHex: Long
)

data class WidgetConfig(
    val appWidgetId: Int,
    val queue: String = "1.1",
    val themeMode: WidgetThemeMode = WidgetThemeMode.DARK,
    val sizePreset: WidgetSizePreset = WidgetSizePreset.AUTO,
    val backgroundUri: String? = null,
    val backgroundAlpha: Float = 0.92f,
    val textColorHex: Long = WidgetColorDefaults.DARK_TEXT,
    val onStatusColorHex: Long = WidgetColorDefaults.DEFAULT_ON,
    val offStatusColorHex: Long = WidgetColorDefaults.DEFAULT_OFF,
    val currentTimeColorHex: Long = WidgetColorDefaults.DEFAULT_CURRENT_TIME,
    val scheduleBgColorHex: Long = WidgetColorDefaults.DARK_SCHEDULE_BG,
    val scaleFactor: Float = 1.0f,
    val cornerRadiusDp: Int = 20,
    val showQueue: Boolean = true,
    val showStatus: Boolean = true,
    val showNextSwitch: Boolean = true,
    val showMusicBlock: Boolean = true,
    val showAlbumArt: Boolean = true,
    val showTrackTitle: Boolean = true,
    val showArtist: Boolean = true,
    val showFullSchedule: Boolean = true,
    val isExpanded: Boolean = false,
    val language: AppLanguage = AppLanguage.UK
)

data class MusicTrackState(
    val isPlaying: Boolean = false,
    val hasActiveSession: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val packageName: String? = null,
    val artHash: String? = null,
    val artCachePath: String? = null,
    val updatedAtMillis: Long = 0L
)

data class AppSettings(
    val refreshIntervalMinutes: Int = 30,
    val appLanguage: AppLanguage = AppLanguage.UK,
    val darkTheme: Boolean = true,
    val musicEnabled: Boolean = true
)
