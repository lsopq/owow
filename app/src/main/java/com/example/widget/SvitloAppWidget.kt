package com.example.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.example.MainActivity
import com.example.R
import com.example.data.local.SvitloDatabase
import com.example.data.local.toDomain
import com.example.data.repository.WidgetConfigRepository
import com.example.domain.calculator.ScheduleStatusCalculator
import com.example.domain.i18n.AppStrings
import com.example.domain.i18n.LocalizedStrings
import com.example.domain.model.AppSettings
import com.example.domain.model.KYIV_ZONE
import com.example.domain.model.MusicTrackState
import com.example.domain.model.OutageSchedule
import com.example.domain.model.PowerState
import com.example.domain.model.ScheduleStatus
import com.example.domain.model.WidgetConfig
import com.example.domain.model.WidgetSizePreset
import com.example.domain.model.WidgetThemeMode
import com.example.worker.WorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.format.DateTimeFormatter

internal enum class EffectiveWidgetSize {
    COMPACT,
    MEDIUM,
    LARGE
}

internal fun resolveEffectiveWidgetSize(
    preset: WidgetSizePreset,
    widgetSize: DpSize
): EffectiveWidgetSize = when (preset) {
    WidgetSizePreset.COMPACT -> EffectiveWidgetSize.COMPACT
    WidgetSizePreset.MEDIUM -> EffectiveWidgetSize.MEDIUM
    WidgetSizePreset.LARGE -> EffectiveWidgetSize.LARGE
    WidgetSizePreset.AUTO -> when {
        widgetSize.width < 205.dp || widgetSize.height < 96.dp -> EffectiveWidgetSize.COMPACT
        widgetSize.width >= 230.dp && widgetSize.height >= 205.dp -> EffectiveWidgetSize.LARGE
        else -> EffectiveWidgetSize.MEDIUM
    }
}

object SvitloWidgetUpdater {
    suspend fun updateAllWidgets(context: Context) {
        runCatching {
            SvitloAppWidget().updateAll(context)
        }
    }

    suspend fun updateWidget(context: Context, glanceId: GlanceId) {
        runCatching {
            SvitloAppWidget().update(context, glanceId)
        }
    }
}

class SvitloAppWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val manager = GlanceAppWidgetManager(context)
        val appWidgetId = runCatching { manager.getAppWidgetId(id) }.getOrDefault(0)

        val db = SvitloDatabase.getInstance(context)
        val configRepo = WidgetConfigRepository(db.widgetConfigDao(), db.appSettingsDao())
        val config = configRepo.getOrCreateWidgetConfig(appWidgetId)
        val settings = configRepo.getAppSettings()
        val schedule = db.outageScheduleDao().getQueue(config.queue)?.toDomain()
        val status = ScheduleStatusCalculator.calculate(schedule)
        val music = db.musicStateDao().get()?.toDomain() ?: MusicTrackState()

        val bgBitmap = WidgetBitmapHelper.loadBackgroundBitmap(context, config.backgroundUri)
        val artBitmap = if (music.hasActiveSession && config.showAlbumArt) {
            WidgetBitmapHelper.loadAlbumArt(context, music.artCachePath)
        } else {
            null
        }

        provideContent {
            SvitloWidgetContent(
                context = context,
                appWidgetId = appWidgetId,
                config = config,
                settings = settings,
                schedule = schedule,
                status = status,
                music = music,
                bgBitmap = bgBitmap,
                artBitmap = artBitmap
            )
        }
    }
}

@Composable
internal fun SvitloWidgetContent(
    context: Context,
    appWidgetId: Int,
    config: WidgetConfig,
    settings: AppSettings,
    schedule: OutageSchedule?,
    status: ScheduleStatus,
    music: MusicTrackState,
    bgBitmap: android.graphics.Bitmap?,
    artBitmap: android.graphics.Bitmap?
) {
    val strings = LocalizedStrings.forLanguage(config.language)
    val widgetSize = LocalSize.current
    val effectiveSize = resolveEffectiveWidgetSize(config.sizePreset, widgetSize)
    val baseScale = config.scaleFactor.coerceIn(0.8f, 1.3f)
    val scale = when (effectiveSize) {
        EffectiveWidgetSize.COMPACT -> (baseScale * 0.9f).coerceIn(0.76f, 1.15f)
        EffectiveWidgetSize.MEDIUM -> baseScale
        EffectiveWidgetSize.LARGE -> baseScale
    }
    val isDark = config.themeMode == WidgetThemeMode.DARK

    val baseBgColor = if (isDark) Color(0xFF0E131A) else Color(0xFFF6F8FB)
    val surfaceColor = baseBgColor.copy(alpha = config.backgroundAlpha.coerceIn(0.15f, 1.0f))
    val chipBgColor = if (isDark) Color(0xFF1C2430) else Color(0xFFE4E9F1)
    val dividerColor = if (isDark) Color(0x33FFFFFF) else Color(0x22000000)

    val textColor = Color(config.textColorHex)
    val secondaryTextColor = textColor.copy(alpha = 0.72f)
    val onColor = Color(config.onStatusColorHex)
    val offColor = Color(config.offStatusColorHex)
    val statusColor = when (status.powerState) {
        PowerState.ON -> onColor
        PowerState.OFF -> offColor
        PowerState.NO_DATA -> Color(0xFFFFB020)
    }

    val toggleAction = actionRunCallback<ToggleExpandAction>(
        actionParametersOf(ToggleExpandAction.WIDGET_ID_KEY to appWidgetId)
    )

    val openSettingsIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(MainActivity.EXTRA_APP_WIDGET_ID, appWidgetId)
    }

    val musicPlayerIntent = if (music.hasActiveSession && !music.packageName.isNullOrBlank()) {
        context.packageManager.getLaunchIntentForPackage(music.packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
    } else {
        null
    }

    val hPad = when (effectiveSize) {
        EffectiveWidgetSize.COMPACT -> 9.dp
        EffectiveWidgetSize.MEDIUM -> 12.dp
        EffectiveWidgetSize.LARGE -> 14.dp
    }
    val vPad = when (effectiveSize) {
        EffectiveWidgetSize.COMPACT -> 6.dp
        EffectiveWidgetSize.MEDIUM -> 9.dp
        EffectiveWidgetSize.LARGE -> 10.dp
    }

    val showTitleChip = effectiveSize != EffectiveWidgetSize.COMPACT && widgetSize.width >= 250.dp
    val showSettingsButton = effectiveSize != EffectiveWidgetSize.COMPACT || widgetSize.width >= 190.dp
    val showNextLine = config.showNextSwitch &&
        (effectiveSize != EffectiveWidgetSize.COMPACT || widgetSize.height >= 72.dp || !config.isExpanded)

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(config.cornerRadiusDp.dp)
            .background(ColorProvider(surfaceColor))
    ) {
        if (bgBitmap != null) {
            Image(
                provider = ImageProvider(bgBitmap),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = GlanceModifier
                    .fillMaxSize()
                    .cornerRadius(config.cornerRadiusDp.dp)
            )
            val scrimAlpha = (1f - config.backgroundAlpha.coerceIn(0.15f, 0.95f)).coerceIn(0.18f, 0.85f)
            Box(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(ColorProvider(baseBgColor.copy(alpha = scrimAlpha)))
            ) {}
        }

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(horizontal = hPad, vertical = vPad)
        ) {
            // Top Header Row: Left info toggles expand; separate Settings and Expand buttons have no nested clickable
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .clickable(toggleAction),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (config.showQueue) {
                        Box(
                            modifier = GlanceModifier
                                .cornerRadius(7.dp)
                                .background(ColorProvider(chipBgColor))
                                .padding(
                                    horizontal = if (effectiveSize == EffectiveWidgetSize.COMPACT) 6.dp else 7.dp,
                                    vertical = 3.dp
                                )
                        ) {
                            Text(
                                text = config.queue,
                                maxLines = 1,
                                style = TextStyle(
                                    color = ColorProvider(textColor),
                                    fontSize = (12.5f * scale).sp,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                        Spacer(modifier = GlanceModifier.width(5.dp))
                    }

                    if (config.showStatus) {
                        val statusLabel = when (status.powerState) {
                            PowerState.ON -> strings.statusOn
                            PowerState.OFF -> strings.statusOff
                            PowerState.NO_DATA -> strings.statusNoData
                        }
                        Box(
                            modifier = GlanceModifier
                                .cornerRadius(7.dp)
                                .background(ColorProvider(statusColor.copy(alpha = 0.18f)))
                                .padding(
                                    horizontal = if (effectiveSize == EffectiveWidgetSize.COMPACT) 6.dp else 8.dp,
                                    vertical = 3.dp
                                )
                        ) {
                            Text(
                                text = statusLabel,
                                maxLines = 1,
                                style = TextStyle(
                                    color = ColorProvider(statusColor),
                                    fontSize = (12.5f * scale).sp,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                    }

                    if (showTitleChip) {
                        Spacer(modifier = GlanceModifier.width(6.dp))
                        Text(
                            text = strings.appTitle,
                            maxLines = 1,
                            style = TextStyle(
                                color = ColorProvider(secondaryTextColor),
                                fontSize = (11.5f * scale).sp,
                                fontWeight = FontWeight.Medium
                            )
                        )
                    }

                    if (status.isStale || status.hasConflict) {
                        Spacer(modifier = GlanceModifier.width(5.dp))
                        Text(
                            text = if (status.hasConflict) "!" else "•",
                            maxLines = 1,
                            style = TextStyle(
                                color = ColorProvider(Color(0xFFFFB020)),
                                fontSize = (13f * scale).sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }

                if (showSettingsButton) {
                    Spacer(modifier = GlanceModifier.width(4.dp))
                    Box(
                        modifier = GlanceModifier
                            .size(32.dp)
                            .cornerRadius(8.dp)
                            .clickable(actionStartActivity(openSettingsIntent)),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            provider = ImageProvider(R.drawable.ic_widget_settings),
                            contentDescription = strings.tabSettings,
                            modifier = GlanceModifier.size(16.dp)
                        )
                    }
                }

                if (config.showFullSchedule) {
                    Spacer(modifier = GlanceModifier.width(4.dp))
                    Box(
                        modifier = GlanceModifier
                            .size(width = 36.dp, height = 32.dp)
                            .cornerRadius(8.dp)
                            .background(ColorProvider(chipBgColor))
                            .clickable(toggleAction),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (config.isExpanded) "▲" else "▼",
                            style = TextStyle(
                                color = ColorProvider(textColor),
                                fontSize = (12.5f * scale).sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }
            }

            if (showNextLine) {
                Spacer(modifier = GlanceModifier.height(if (effectiveSize == EffectiveWidgetSize.COMPACT) 2.dp else 4.dp))
                val nextLine = buildNextSwitchText(status, strings)
                Box(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .clickable(toggleAction)
                ) {
                    Text(
                        text = nextLine,
                        maxLines = 1,
                        style = TextStyle(
                            color = ColorProvider(textColor),
                            fontSize = (13f * scale).sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }

            // Expanded Schedule Section (Static Column avoids MIUI/HyperOS RemoteViewsService blank list issues)
            if (config.isExpanded && config.showFullSchedule) {
                Spacer(modifier = GlanceModifier.height(4.dp))
                Box(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(ColorProvider(dividerColor))
                ) {}
                Spacer(modifier = GlanceModifier.height(4.dp))

                when (effectiveSize) {
                    EffectiveWidgetSize.COMPACT -> {
                        CompactExpandedSchedule(
                            status = status,
                            strings = strings,
                            secondaryColor = secondaryTextColor,
                            onColor = onColor,
                            offColor = offColor,
                            scale = scale,
                            modifier = GlanceModifier
                                .fillMaxWidth()
                                .clickable(toggleAction)
                        )
                        Spacer(modifier = GlanceModifier.defaultWeight())
                    }
                    EffectiveWidgetSize.MEDIUM -> {
                        MediumOrLargeSchedule(
                            status = status,
                            schedule = schedule,
                            strings = strings,
                            textColor = textColor,
                            secondaryColor = secondaryTextColor,
                            onColor = onColor,
                            offColor = offColor,
                            scale = scale,
                            isLarge = false,
                            modifier = GlanceModifier
                                .fillMaxWidth()
                                .defaultWeight()
                                .clickable(toggleAction)
                        )
                    }
                    EffectiveWidgetSize.LARGE -> {
                        MediumOrLargeSchedule(
                            status = status,
                            schedule = schedule,
                            strings = strings,
                            textColor = textColor,
                            secondaryColor = secondaryTextColor,
                            onColor = onColor,
                            offColor = offColor,
                            scale = scale,
                            isLarge = true,
                            modifier = GlanceModifier
                                .fillMaxWidth()
                                .defaultWeight()
                                .clickable(toggleAction)
                        )
                    }
                }
            } else {
                Spacer(modifier = GlanceModifier.defaultWeight())
            }

            // Music Block (adapts density cleanly in Compact without clipping)
            if (config.showMusicBlock && settings.musicEnabled) {
                val showDivider = effectiveSize != EffectiveWidgetSize.COMPACT || widgetSize.height >= 92.dp
                if (showDivider) {
                    Spacer(modifier = GlanceModifier.height(4.dp))
                    Box(
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(ColorProvider(dividerColor))
                    ) {}
                    Spacer(modifier = GlanceModifier.height(4.dp))
                } else {
                    Spacer(modifier = GlanceModifier.height(2.dp))
                }

                val stripModifier = if (musicPlayerIntent != null) {
                    GlanceModifier
                        .fillMaxWidth()
                        .clickable(actionStartActivity(musicPlayerIntent))
                } else {
                    GlanceModifier.fillMaxWidth()
                }

                WidgetMusicStrip(
                    music = music,
                    artBitmap = artBitmap,
                    config = config,
                    effectiveSize = effectiveSize,
                    compactHeight = widgetSize.height < 92.dp,
                    strings = strings,
                    textColor = textColor,
                    secondaryTextColor = secondaryTextColor,
                    chipBgColor = chipBgColor,
                    scale = scale,
                    modifier = stripModifier
                )
            }
        }
    }
}

@Composable
private fun CompactExpandedSchedule(
    status: ScheduleStatus,
    strings: AppStrings,
    secondaryColor: Color,
    onColor: Color,
    offColor: Color,
    scale: Float,
    modifier: GlanceModifier = GlanceModifier
) {
    Column(modifier = modifier) {
        if (!status.hasData) {
            Text(
                text = strings.noDataExplanation,
                maxLines = 2,
                style = TextStyle(color = ColorProvider(secondaryColor), fontSize = (10.5f * scale).sp)
            )
        } else {
            val offSummary = if (status.todayIntervals.isEmpty()) {
                strings.noOutagesToday
            } else {
                status.todayIntervals.joinToString(", ") { it.formatRange(strings.pendingRestore) }
            }
            Text(
                text = "${strings.statusOff}: $offSummary",
                maxLines = 2,
                style = TextStyle(
                    color = ColorProvider(offColor),
                    fontSize = (10.5f * scale).sp,
                    fontWeight = FontWeight.Bold
                )
            )
            val onSummary = status.lightIntervals.joinToString(", ") { it.formatRange() }
            if (onSummary.isNotBlank()) {
                Text(
                    text = "${strings.statusOn}: $onSummary",
                    maxLines = 2,
                    style = TextStyle(
                        color = ColorProvider(onColor),
                        fontSize = (10.5f * scale).sp
                    )
                )
            }
        }
    }
}

@Composable
private fun MediumOrLargeSchedule(
    status: ScheduleStatus,
    schedule: OutageSchedule?,
    strings: AppStrings,
    textColor: Color,
    secondaryColor: Color,
    onColor: Color,
    offColor: Color,
    scale: Float,
    isLarge: Boolean,
    modifier: GlanceModifier = GlanceModifier
) {
    val labelSize = if (isLarge) (12f * scale).sp else (11f * scale).sp
    val itemSize = if (isLarge) (12f * scale).sp else (11f * scale).sp

    Column(modifier = modifier) {
        if (!status.hasData) {
            Text(
                text = strings.noDataExplanation,
                maxLines = 3,
                style = TextStyle(
                    color = ColorProvider(secondaryColor),
                    fontSize = itemSize
                )
            )
        } else {
            if (status.hasConflict) {
                Text(
                    text = "${strings.conflictBadge}: ${strings.conflictTitle}",
                    maxLines = 1,
                    style = TextStyle(
                        color = ColorProvider(Color(0xFFFFB020)),
                        fontSize = labelSize,
                        fontWeight = FontWeight.Bold
                    )
                )
            } else if (status.isStale) {
                Text(
                    text = strings.staleBadge,
                    maxLines = 1,
                    style = TextStyle(
                        color = ColorProvider(Color(0xFFFFB020)),
                        fontSize = labelSize,
                        fontWeight = FontWeight.Bold
                    )
                )
            }

            Text(
                text = strings.outagesHeader,
                maxLines = 1,
                style = TextStyle(
                    color = ColorProvider(offColor),
                    fontSize = labelSize,
                    fontWeight = FontWeight.Bold
                )
            )

            if (status.todayIntervals.isEmpty()) {
                Text(
                    text = "— ${strings.noOutagesToday}",
                    maxLines = 1,
                    style = TextStyle(color = ColorProvider(secondaryColor), fontSize = itemSize)
                )
            } else if (isLarge || status.todayIntervals.size <= 3) {
                status.todayIntervals.forEach { iv ->
                    Text(
                        text = "• ${iv.formatRange(strings.pendingRestore)}",
                        maxLines = 1,
                        style = TextStyle(color = ColorProvider(textColor), fontSize = itemSize)
                    )
                }
            } else {
                // Pair intervals in 2-column lines for Medium widgets so none are clipped
                status.todayIntervals.chunked(2).forEach { pair ->
                    Text(
                        text = pair.joinToString("   ") { "• ${it.formatRange(strings.pendingRestore)}" },
                        maxLines = 1,
                        style = TextStyle(color = ColorProvider(textColor), fontSize = itemSize)
                    )
                }
            }

            Spacer(modifier = GlanceModifier.height(if (isLarge) 4.dp else 2.dp))
            Text(
                text = strings.powerOnHeader,
                maxLines = 1,
                style = TextStyle(
                    color = ColorProvider(onColor),
                    fontSize = labelSize,
                    fontWeight = FontWeight.Bold
                )
            )

            if (isLarge && status.lightIntervals.size <= 5) {
                status.lightIntervals.forEach { light ->
                    Text(
                        text = "• ${light.formatRange()}",
                        maxLines = 1,
                        style = TextStyle(color = ColorProvider(secondaryColor), fontSize = itemSize)
                    )
                }
            } else {
                val onChunks = status.lightIntervals.chunked(2)
                onChunks.forEach { pair ->
                    Text(
                        text = pair.joinToString("   ") { "• ${it.formatRange()}" },
                        maxLines = 1,
                        style = TextStyle(color = ColorProvider(secondaryColor), fontSize = itemSize)
                    )
                }
            }

            if (isLarge && schedule != null) {
                Spacer(modifier = GlanceModifier.height(3.dp))
                val updatedStr = Instant.ofEpochMilli(schedule.lastUpdatedMillis)
                    .atZone(KYIV_ZONE)
                    .format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))
                Text(
                    text = "${strings.lastUpdatedLabel}: $updatedStr",
                    maxLines = 1,
                    style = TextStyle(
                        color = ColorProvider(secondaryColor),
                        fontSize = (10f * scale).sp
                    )
                )
            }
        }
    }
}

@Composable
private fun WidgetMusicStrip(
    music: MusicTrackState,
    artBitmap: android.graphics.Bitmap?,
    config: WidgetConfig,
    effectiveSize: EffectiveWidgetSize,
    compactHeight: Boolean,
    strings: AppStrings,
    textColor: Color,
    secondaryTextColor: Color,
    chipBgColor: Color,
    scale: Float,
    modifier: GlanceModifier = GlanceModifier
) {
    val showArt = config.showAlbumArt && !(effectiveSize == EffectiveWidgetSize.COMPACT && compactHeight)
    val showArtist = config.showArtist && effectiveSize != EffectiveWidgetSize.COMPACT

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showArt) {
            val artSize = if (effectiveSize == EffectiveWidgetSize.COMPACT) 20.dp else 26.dp
            if (artBitmap != null) {
                Image(
                    provider = ImageProvider(artBitmap),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = GlanceModifier
                        .size(artSize)
                        .cornerRadius(6.dp)
                )
            } else {
                Box(
                    modifier = GlanceModifier
                        .size(artSize)
                        .cornerRadius(6.dp)
                        .background(ColorProvider(chipBgColor)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        provider = ImageProvider(R.drawable.ic_widget_music_note),
                        contentDescription = null,
                        modifier = GlanceModifier.size(if (effectiveSize == EffectiveWidgetSize.COMPACT) 12.dp else 15.dp)
                    )
                }
            }
            Spacer(modifier = GlanceModifier.width(if (effectiveSize == EffectiveWidgetSize.COMPACT) 6.dp else 8.dp))
        }

        val lineText = if (!music.hasActiveSession) {
            strings.noMusicPlaying
        } else {
            val parts = buildList {
                if (config.showTrackTitle && music.title.isNotBlank()) add(music.title)
                if (showArtist && music.artist.isNotBlank()) add(music.artist)
            }
            val joined = parts.joinToString(" — ").ifBlank { strings.noMusicPlaying }
            if (!music.isPlaying) "❚❚ $joined" else joined
        }

        Text(
            text = lineText,
            maxLines = 1,
            style = TextStyle(
                color = ColorProvider(if (music.hasActiveSession) textColor else secondaryTextColor),
                fontSize = ((if (effectiveSize == EffectiveWidgetSize.COMPACT) 11f else 12f) * scale).sp,
                fontWeight = if (music.hasActiveSession && music.isPlaying) FontWeight.Medium else FontWeight.Normal
            ),
            modifier = GlanceModifier.defaultWeight()
        )
    }
}

private fun buildNextSwitchText(status: ScheduleStatus, strings: AppStrings): String {
    if (!status.hasData) return strings.statusNoData
    if (status.nextSwitchPending) return "${strings.nextOnPrefix}: ${strings.pendingRestore}"
    val next = status.nextSwitchTime
    if (next == null) {
        return if (status.todayIntervals.isEmpty()) {
            strings.noOutagesToday
        } else {
            strings.nextSwitchUnknown
        }
    }
    val timeStr = "%02d:%02d".format(next.hour, next.minute)
    val prefix = if (status.nextSwitchIsOff) strings.nextOffPrefix else strings.nextOnPrefix
    return "$timeStr $prefix"
}

class ToggleExpandAction : ActionCallback {
    companion object {
        val WIDGET_ID_KEY = ActionParameters.Key<Int>("app_widget_id")
    }

    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val manager = GlanceAppWidgetManager(context)
        val fromGlance = runCatching { manager.getAppWidgetId(glanceId) }
            .getOrNull()
            ?.takeIf { it > 0 && it != AppWidgetManager.INVALID_APPWIDGET_ID }
        val widgetId = fromGlance ?: parameters[WIDGET_ID_KEY] ?: 0
        val db = SvitloDatabase.getInstance(context)
        val repo = WidgetConfigRepository(db.widgetConfigDao(), db.appSettingsDao())
        repo.toggleWidgetExpanded(widgetId)
        SvitloWidgetUpdater.updateWidget(context, glanceId)
    }
}

class SvitloWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SvitloAppWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        CoroutineScope(Dispatchers.IO).launch {
            val db = SvitloDatabase.getInstance(context)
            val interval = db.appSettingsDao().get()?.refreshIntervalMinutes ?: 30
            WorkScheduler.ensurePeriodicSync(context, interval)
            WorkScheduler.enqueueImmediateSyncWhenOnline(context)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val db = SvitloDatabase.getInstance(context)
                val interval = db.appSettingsDao().get()?.refreshIntervalMinutes ?: 30
                WorkScheduler.ensurePeriodicSync(context, interval)
                WorkScheduler.enqueueSyncIfMissingOrStale(context)
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        CoroutineScope(Dispatchers.IO).launch {
            val db = SvitloDatabase.getInstance(context)
            val repo = WidgetConfigRepository(db.widgetConfigDao(), db.appSettingsDao())
            repo.deleteWidgetConfigs(appWidgetIds)
        }
    }
}
