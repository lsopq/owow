package com.example.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import com.example.data.local.toEntity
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
import com.example.domain.model.WidgetThemeMode
import com.example.worker.WorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.format.DateTimeFormatter

internal enum class EffectiveWidgetSize {
    TINY_STRIP,
    COMPACT,
    MEDIUM,
    LARGE
}

internal fun resolveEffectiveWidgetSize(widgetSize: DpSize): EffectiveWidgetSize = when {
    widgetSize.height < 86.dp -> EffectiveWidgetSize.TINY_STRIP
    widgetSize.width < 195.dp -> EffectiveWidgetSize.COMPACT
    widgetSize.height >= 186.dp -> EffectiveWidgetSize.LARGE
    else -> EffectiveWidgetSize.MEDIUM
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

    companion object {
        private val RESPONSIVE_BUCKETS = setOf(
            DpSize(110.dp, 52.dp),   // 2x1 ultra-compact
            DpSize(220.dp, 56.dp),   // 4x1 horizontal strip
            DpSize(140.dp, 110.dp),  // 2x2 compact square
            DpSize(250.dp, 110.dp),  // 4x2 standard medium
            DpSize(250.dp, 200.dp),  // 4x3 tall
            DpSize(300.dp, 280.dp)   // 4x4 / 5x4 large
        )
    }

    override val sizeMode: SizeMode = SizeMode.Responsive(RESPONSIVE_BUCKETS)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val manager = GlanceAppWidgetManager(context)
        val appWidgetId = runCatching { manager.getAppWidgetId(id) }.getOrDefault(0)

        val db = SvitloDatabase.getInstance(context)
        val configRepo = WidgetConfigRepository(db.widgetConfigDao(), db.appSettingsDao())
        val initialConfig = configRepo.getOrCreateWidgetConfig(appWidgetId)
        val initialSettings = configRepo.getAppSettings()
        val initialSchedule = db.outageScheduleDao().getQueue(initialConfig.queue)?.toDomain()
        val initialMusic = db.musicStateDao().get()?.toDomain() ?: MusicTrackState()

        val initialBgBitmap = WidgetBitmapHelper.loadBackgroundBitmap(context, initialConfig.backgroundUri)
        val initialArtBitmap = if (initialMusic.hasActiveSession && initialConfig.showAlbumArt) {
            WidgetBitmapHelper.loadAlbumArt(context, initialMusic.artCachePath)
        } else {
            null
        }

        provideContent {
            val configEntity by db.widgetConfigDao().observeById(appWidgetId)
                .collectAsState(initial = initialConfig.toEntity())
            val config = configEntity?.toDomain() ?: initialConfig

            val settingsEntity by db.appSettingsDao().observe()
                .collectAsState(initial = initialSettings.toEntity())
            val settings = settingsEntity?.toDomain() ?: initialSettings

            val scheduleEntity by db.outageScheduleDao().observeQueue(config.queue)
                .collectAsState(initial = initialSchedule?.toEntity())
            val schedule = scheduleEntity?.toDomain()
            val status = ScheduleStatusCalculator.calculate(schedule)

            val musicEntity by db.musicStateDao().observe()
                .collectAsState(initial = initialMusic.toEntity())
            val music = musicEntity?.toDomain() ?: MusicTrackState()

            val bgBitmap by produceState(initialValue = initialBgBitmap, key1 = config.backgroundUri) {
                value = withContext(Dispatchers.IO) {
                    WidgetBitmapHelper.loadBackgroundBitmap(context, config.backgroundUri)
                }
            }
            val artBitmap by produceState(
                initialValue = initialArtBitmap,
                key1 = music.hasActiveSession,
                key2 = music.artCachePath,
                key3 = config.showAlbumArt
            ) {
                value = if (music.hasActiveSession && config.showAlbumArt) {
                    withContext(Dispatchers.IO) {
                        WidgetBitmapHelper.loadAlbumArt(context, music.artCachePath)
                    }
                } else {
                    null
                }
            }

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
    val effectiveSize = resolveEffectiveWidgetSize(widgetSize)
    val baseScale = config.scaleFactor.coerceIn(0.8f, 1.3f)
    val scale = when (effectiveSize) {
        EffectiveWidgetSize.TINY_STRIP -> (baseScale * 0.85f).coerceIn(0.74f, 1.05f)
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
    val secondaryTextColor = textColor.copy(alpha = 0.74f)
    val onColor = Color(config.onStatusColorHex)
    val offColor = Color(config.offStatusColorHex)
    val currentTimeColor = Color(config.currentTimeColorHex)
    val scheduleBgColor = Color(config.scheduleBgColorHex)
    val statusColor = when (status.powerState) {
        PowerState.ON -> onColor
        PowerState.OFF -> offColor
        PowerState.NO_DATA -> currentTimeColor
    }

    val isCompactTimeline = effectiveSize == EffectiveWidgetSize.TINY_STRIP ||
        effectiveSize == EffectiveWidgetSize.COMPACT
    val timelineBitmap = remember(
        status,
        config.onStatusColorHex,
        config.offStatusColorHex,
        config.currentTimeColorHex,
        config.textColorHex,
        config.scheduleBgColorHex,
        isCompactTimeline,
        System.currentTimeMillis() / 60_000L
    ) {
        WidgetTimelineRenderer.renderTimelineBitmap(
            status = status,
            config = config,
            compact = isCompactTimeline
        )
    }

    val currentTimeStr = remember(System.currentTimeMillis() / 60_000L) {
        val now = Instant.now().atZone(KYIV_ZONE)
        "%02d:%02d".format(now.hour, now.minute)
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
        EffectiveWidgetSize.TINY_STRIP -> 8.dp
        EffectiveWidgetSize.COMPACT -> 9.dp
        EffectiveWidgetSize.MEDIUM -> 12.dp
        EffectiveWidgetSize.LARGE -> 14.dp
    }
    val vPad = when (effectiveSize) {
        EffectiveWidgetSize.TINY_STRIP -> 5.dp
        EffectiveWidgetSize.COMPACT -> 6.dp
        EffectiveWidgetSize.MEDIUM -> 9.dp
        EffectiveWidgetSize.LARGE -> 10.dp
    }

    val showTitleChip = widgetSize.width >= 245.dp && effectiveSize != EffectiveWidgetSize.TINY_STRIP
    val showTimeChip = widgetSize.width >= 195.dp
    val showSettingsButton = widgetSize.width >= 185.dp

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
                                    horizontal = if (isCompactTimeline) 5.dp else 7.dp,
                                    vertical = 2.dp
                                )
                        ) {
                            Text(
                                text = config.queue,
                                maxLines = 1,
                                style = TextStyle(
                                    color = ColorProvider(textColor),
                                    fontSize = (12f * scale).sp,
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
                                .background(ColorProvider(statusColor.copy(alpha = 0.20f)))
                                .padding(
                                    horizontal = if (isCompactTimeline) 5.dp else 8.dp,
                                    vertical = 2.dp
                                )
                        ) {
                            Text(
                                text = statusLabel,
                                maxLines = 1,
                                style = TextStyle(
                                    color = ColorProvider(statusColor),
                                    fontSize = (12f * scale).sp,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                    }

                    if (showTimeChip) {
                        Spacer(modifier = GlanceModifier.width(6.dp))
                        Text(
                            text = currentTimeStr,
                            maxLines = 1,
                            style = TextStyle(
                                color = ColorProvider(currentTimeColor),
                                fontSize = (11.5f * scale).sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }

                    if (showTitleChip) {
                        Spacer(modifier = GlanceModifier.width(6.dp))
                        Text(
                            text = strings.appTitle,
                            maxLines = 1,
                            style = TextStyle(
                                color = ColorProvider(secondaryTextColor),
                                fontSize = (11f * scale).sp,
                                fontWeight = FontWeight.Medium
                            )
                        )
                    }

                    if (status.isStale || status.hasConflict) {
                        Spacer(modifier = GlanceModifier.width(4.dp))
                        Text(
                            text = if (status.hasConflict) "!" else "•",
                            maxLines = 1,
                            style = TextStyle(
                                color = ColorProvider(currentTimeColor),
                                fontSize = (12.5f * scale).sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }

                if (showSettingsButton) {
                    Spacer(modifier = GlanceModifier.width(4.dp))
                    Box(
                        modifier = GlanceModifier
                            .size(28.dp)
                            .cornerRadius(7.dp)
                            .clickable(actionStartActivity(openSettingsIntent)),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            provider = ImageProvider(R.drawable.ic_widget_settings),
                            contentDescription = strings.tabSettings,
                            modifier = GlanceModifier.size(15.dp)
                        )
                    }
                }

                if (config.showFullSchedule) {
                    Spacer(modifier = GlanceModifier.width(4.dp))
                    Box(
                        modifier = GlanceModifier
                            .size(width = 34.dp, height = 28.dp)
                            .cornerRadius(7.dp)
                            .background(ColorProvider(chipBgColor))
                            .clickable(toggleAction),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (config.isExpanded) "▲" else "▼",
                            style = TextStyle(
                                color = ColorProvider(textColor),
                                fontSize = (12f * scale).sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }
            }

            // Ultra-compact 1-row / 4x1 strip
            if (effectiveSize == EffectiveWidgetSize.TINY_STRIP) {
                if (config.isExpanded && config.showFullSchedule) {
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    CompactExpandedSchedule(
                        status = status,
                        strings = strings,
                        scheduleBgColor = scheduleBgColor,
                        secondaryColor = secondaryTextColor,
                        onColor = onColor,
                        offColor = offColor,
                        scale = scale,
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .clickable(toggleAction)
                    )
                } else if (config.showNextSwitch && widgetSize.width >= 165.dp) {
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(
                        text = buildNextSwitchText(status, strings),
                        maxLines = 1,
                        style = TextStyle(
                            color = ColorProvider(textColor),
                            fontSize = (11.5f * scale).sp,
                            fontWeight = FontWeight.Bold
                        ),
                        modifier = GlanceModifier.fillMaxWidth().clickable(toggleAction)
                    )
                }
                Spacer(modifier = GlanceModifier.defaultWeight())
                return@Column
            }

            // Next switch row
            if (config.showNextSwitch) {
                Spacer(modifier = GlanceModifier.height(3.dp))
                Box(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .clickable(toggleAction)
                ) {
                    Text(
                        text = buildNextSwitchText(status, strings),
                        maxLines = 1,
                        style = TextStyle(
                            color = ColorProvider(textColor),
                            fontSize = (12.5f * scale).sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }

            // 24h color schedule timeline bar using all 5 user colors
            if (config.showFullSchedule) {
                Spacer(modifier = GlanceModifier.height(4.dp))
                Image(
                    provider = ImageProvider(timelineBitmap),
                    contentDescription = strings.tabSchedule,
                    contentScale = ContentScale.FillBounds,
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .height(if (isCompactTimeline) 22.dp else 38.dp)
                        .cornerRadius(8.dp)
                        .clickable(toggleAction)
                )
            }

            // Expanded Schedule Section (Static Column with user's scheduleBgColorHex background)
            if (config.isExpanded && config.showFullSchedule) {
                Spacer(modifier = GlanceModifier.height(4.dp))
                when (effectiveSize) {
                    EffectiveWidgetSize.COMPACT -> {
                        CompactExpandedSchedule(
                            status = status,
                            strings = strings,
                            scheduleBgColor = scheduleBgColor,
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
                    EffectiveWidgetSize.MEDIUM, EffectiveWidgetSize.LARGE -> {
                        MediumOrLargeSchedule(
                            status = status,
                            schedule = schedule,
                            strings = strings,
                            scheduleBgColor = scheduleBgColor,
                            textColor = textColor,
                            secondaryColor = secondaryTextColor,
                            onColor = onColor,
                            offColor = offColor,
                            currentTimeColor = currentTimeColor,
                            scale = scale,
                            isLarge = effectiveSize == EffectiveWidgetSize.LARGE,
                            modifier = GlanceModifier
                                .fillMaxWidth()
                                .defaultWeight()
                                .clickable(toggleAction)
                        )
                    }
                    EffectiveWidgetSize.TINY_STRIP -> Unit
                }
            } else {
                Spacer(modifier = GlanceModifier.defaultWeight())
            }

            // Music Block (adapts density cleanly in Compact without clipping)
            if (config.showMusicBlock && settings.musicEnabled) {
                val showDivider = effectiveSize != EffectiveWidgetSize.COMPACT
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
                    Spacer(modifier = GlanceModifier.height(3.dp))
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
    scheduleBgColor: Color,
    secondaryColor: Color,
    onColor: Color,
    offColor: Color,
    scale: Float,
    modifier: GlanceModifier = GlanceModifier
) {
    Column(
        modifier = modifier
            .cornerRadius(8.dp)
            .background(ColorProvider(scheduleBgColor))
            .padding(horizontal = 7.dp, vertical = 4.dp)
    ) {
        if (!status.hasData) {
            Text(
                text = strings.noDataExplanation,
                maxLines = 2,
                style = TextStyle(color = ColorProvider(secondaryColor), fontSize = (10f * scale).sp)
            )
        } else {
            val offSummary = if (status.todayIntervals.isEmpty()) {
                strings.noOutagesToday
            } else {
                status.todayIntervals.joinToString(", ") { it.formatRange(strings.pendingRestore) }
            }
            Text(
                text = "${strings.statusOff}: $offSummary",
                maxLines = 1,
                style = TextStyle(
                    color = ColorProvider(offColor),
                    fontSize = (10f * scale).sp,
                    fontWeight = FontWeight.Bold
                )
            )
            val onSummary = status.lightIntervals.joinToString(", ") { it.formatRange() }
            if (onSummary.isNotBlank()) {
                Text(
                    text = "${strings.statusOn}: $onSummary",
                    maxLines = 1,
                    style = TextStyle(
                        color = ColorProvider(onColor),
                        fontSize = (10f * scale).sp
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
    scheduleBgColor: Color,
    textColor: Color,
    secondaryColor: Color,
    onColor: Color,
    offColor: Color,
    currentTimeColor: Color,
    scale: Float,
    isLarge: Boolean,
    modifier: GlanceModifier = GlanceModifier
) {
    val labelSize = if (isLarge) (11.5f * scale).sp else (10.5f * scale).sp
    val itemSize = if (isLarge) (11.5f * scale).sp else (10.5f * scale).sp

    Column(
        modifier = modifier
            .cornerRadius(10.dp)
            .background(ColorProvider(scheduleBgColor))
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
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
                        color = ColorProvider(currentTimeColor),
                        fontSize = labelSize,
                        fontWeight = FontWeight.Bold
                    )
                )
            } else if (status.isStale) {
                Text(
                    text = strings.staleBadge,
                    maxLines = 1,
                    style = TextStyle(
                        color = ColorProvider(currentTimeColor),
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
            } else if (isLarge && status.todayIntervals.size <= 4) {
                status.todayIntervals.forEach { iv ->
                    Text(
                        text = "• ${iv.formatRange(strings.pendingRestore)}",
                        maxLines = 1,
                        style = TextStyle(color = ColorProvider(textColor), fontSize = itemSize)
                    )
                }
            } else {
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

            if (isLarge && status.lightIntervals.size <= 4) {
                status.lightIntervals.forEach { light ->
                    Text(
                        text = "• ${light.formatRange()}",
                        maxLines = 1,
                        style = TextStyle(color = ColorProvider(secondaryColor), fontSize = itemSize)
                    )
                }
            } else {
                status.lightIntervals.chunked(2).forEach { pair ->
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
    strings: AppStrings,
    textColor: Color,
    secondaryTextColor: Color,
    chipBgColor: Color,
    scale: Float,
    modifier: GlanceModifier = GlanceModifier
) {
    val showArt = config.showAlbumArt && effectiveSize != EffectiveWidgetSize.COMPACT
    val showArtist = config.showArtist && effectiveSize != EffectiveWidgetSize.COMPACT

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showArt) {
            val artSize = 24.dp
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
                        modifier = GlanceModifier.size(14.dp)
                    )
                }
            }
            Spacer(modifier = GlanceModifier.width(8.dp))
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
                WorkScheduler.ensurePeriodicSyncKeep(context, interval)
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
