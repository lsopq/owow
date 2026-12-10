package com.example.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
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
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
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
import com.example.domain.model.MusicTrackState
import com.example.domain.model.PowerState
import com.example.domain.model.ScheduleStatus
import com.example.domain.model.WidgetConfig
import com.example.domain.model.WidgetThemeMode
import com.example.worker.WorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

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
                status = status,
                music = music,
                bgBitmap = bgBitmap,
                artBitmap = artBitmap
            )
        }
    }
}

@Composable
private fun SvitloWidgetContent(
    context: Context,
    appWidgetId: Int,
    config: WidgetConfig,
    settings: AppSettings,
    status: ScheduleStatus,
    music: MusicTrackState,
    bgBitmap: android.graphics.Bitmap?,
    artBitmap: android.graphics.Bitmap?
) {
    val strings = LocalizedStrings.forLanguage(config.language)
    val scale = config.scaleFactor.coerceIn(0.8f, 1.3f)
    val isDark = config.themeMode == WidgetThemeMode.DARK
    val widgetSize = LocalSize.current
    val isCompactHeight = widgetSize.height < 165.dp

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

    // Dedicated settings button intent (opens MainActivity for this widget, NEVER a browser/URL)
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
                .padding(horizontal = 12.dp, vertical = 9.dp)
        ) {
            // Top Header + Next Switch + Expand/Collapse area (ALWAYS toggles expand via ActionCallback)
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .clickable(toggleAction)
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (config.showQueue) {
                        Box(
                            modifier = GlanceModifier
                                .cornerRadius(8.dp)
                                .background(ColorProvider(chipBgColor))
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = config.queue,
                                style = TextStyle(
                                    color = ColorProvider(textColor),
                                    fontSize = (13f * scale).sp,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                        Spacer(modifier = GlanceModifier.width(6.dp))
                    }

                    if (config.showStatus) {
                        val statusLabel = when (status.powerState) {
                            PowerState.ON -> strings.statusOn
                            PowerState.OFF -> strings.statusOff
                            PowerState.NO_DATA -> strings.statusNoData
                        }
                        Box(
                            modifier = GlanceModifier
                                .cornerRadius(8.dp)
                                .background(ColorProvider(statusColor.copy(alpha = 0.18f)))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = statusLabel,
                                style = TextStyle(
                                    color = ColorProvider(statusColor),
                                    fontSize = (13f * scale).sp,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                    }

                    if (status.isStale || status.hasConflict) {
                        Spacer(modifier = GlanceModifier.width(6.dp))
                        Text(
                            text = if (status.hasConflict) "!" else "•",
                            style = TextStyle(
                                color = ColorProvider(Color(0xFFFFB020)),
                                fontSize = (13f * scale).sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }

                    Spacer(modifier = GlanceModifier.defaultWeight())

                    // Dedicated small settings button -> opens app settings for this widget
                    Box(
                        modifier = GlanceModifier
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                            .clickable(actionStartActivity(openSettingsIntent)),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            provider = ImageProvider(R.drawable.ic_widget_settings),
                            contentDescription = strings.tabSettings,
                            modifier = GlanceModifier.size(16.dp)
                        )
                    }

                    // Dedicated expand / collapse arrow button -> ActionCallback inside widget
                    Box(
                        modifier = GlanceModifier
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                            .clickable(toggleAction),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (config.isExpanded) "▲" else "▼",
                            style = TextStyle(
                                color = ColorProvider(secondaryTextColor),
                                fontSize = (13f * scale).sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }

                if (config.showNextSwitch) {
                    Spacer(modifier = GlanceModifier.height(4.dp))
                    val nextLine = buildNextSwitchText(status, strings)
                    Text(
                        text = nextLine,
                        maxLines = 1,
                        style = TextStyle(
                            color = ColorProvider(textColor),
                            fontSize = (13.5f * scale).sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }

            // Expanded Schedule Section (tapping schedule also collapses back inside widget)
            if (config.isExpanded && config.showFullSchedule) {
                Spacer(modifier = GlanceModifier.height(4.dp))
                Box(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(ColorProvider(dividerColor))
                ) {}
                Spacer(modifier = GlanceModifier.height(4.dp))

                if (isCompactHeight) {
                    CompactExpandedSchedule(
                        status = status,
                        strings = strings,
                        textColor = textColor,
                        secondaryColor = secondaryTextColor,
                        onColor = onColor,
                        offColor = offColor,
                        scale = scale,
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .clickable(toggleAction)
                    )
                    Spacer(modifier = GlanceModifier.defaultWeight())
                } else {
                    ExpandedScheduleList(
                        status = status,
                        strings = strings,
                        textColor = textColor,
                        secondaryColor = secondaryTextColor,
                        onColor = onColor,
                        offColor = offColor,
                        scale = scale,
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .defaultWeight()
                            .clickable(toggleAction)
                    )
                }
            } else {
                Spacer(modifier = GlanceModifier.defaultWeight())
            }

            // Persistent compact Music Block (always visible when enabled)
            if (config.showMusicBlock && settings.musicEnabled) {
                Spacer(modifier = GlanceModifier.height(5.dp))
                Box(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(ColorProvider(dividerColor))
                ) {}
                Spacer(modifier = GlanceModifier.height(5.dp))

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
    textColor: Color,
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
                style = TextStyle(color = ColorProvider(secondaryColor), fontSize = (11f * scale).sp)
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
                    fontSize = (11f * scale).sp,
                    fontWeight = FontWeight.Bold
                )
            )
            val onSummary = status.lightIntervals.joinToString(", ") { it.formatRange() }
            Text(
                text = "${strings.statusOn}: $onSummary",
                maxLines = 2,
                style = TextStyle(
                    color = ColorProvider(onColor),
                    fontSize = (11f * scale).sp
                )
            )
        }
    }
}

@Composable
private fun ExpandedScheduleList(
    status: ScheduleStatus,
    strings: AppStrings,
    textColor: Color,
    secondaryColor: Color,
    onColor: Color,
    offColor: Color,
    scale: Float,
    modifier: GlanceModifier = GlanceModifier
) {
    val rows = buildList {
        if (!status.hasData) {
            add(ScheduleRowItem(label = strings.noDataExplanation, color = secondaryColor, bold = false))
        } else {
            if (status.hasConflict) {
                add(ScheduleRowItem(label = "${strings.conflictBadge}: ${strings.conflictTitle}", color = Color(0xFFFFB020), bold = true))
            } else if (status.isStale) {
                add(ScheduleRowItem(label = strings.staleBadge, color = Color(0xFFFFB020), bold = true))
            }

            add(ScheduleRowItem(label = strings.outagesHeader, color = offColor, bold = true))
            if (status.todayIntervals.isEmpty()) {
                add(ScheduleRowItem(label = "  — ${strings.noOutagesToday}", color = secondaryColor, bold = false))
            } else {
                status.todayIntervals.forEach { iv ->
                    add(
                        ScheduleRowItem(
                            label = "  • ${iv.formatRange(strings.pendingRestore)}",
                            color = textColor,
                            bold = false
                        )
                    )
                }
            }

            add(ScheduleRowItem(label = strings.powerOnHeader, color = onColor, bold = true))
            status.lightIntervals.forEach { light ->
                add(
                    ScheduleRowItem(
                        label = "  • ${light.formatRange()}",
                        color = secondaryColor,
                        bold = false
                    )
                )
            }
        }
    }

    LazyColumn(modifier = modifier) {
        items(rows) { item ->
            Text(
                text = item.label,
                maxLines = 1,
                style = TextStyle(
                    color = ColorProvider(item.color),
                    fontSize = (11.5f * scale).sp,
                    fontWeight = if (item.bold) FontWeight.Bold else FontWeight.Normal
                ),
                modifier = GlanceModifier.padding(vertical = 1.dp)
            )
        }
    }
}

private data class ScheduleRowItem(
    val label: String,
    val color: Color,
    val bold: Boolean
)

@Composable
private fun WidgetMusicStrip(
    music: MusicTrackState,
    artBitmap: android.graphics.Bitmap?,
    config: WidgetConfig,
    strings: AppStrings,
    textColor: Color,
    secondaryTextColor: Color,
    chipBgColor: Color,
    scale: Float,
    modifier: GlanceModifier = GlanceModifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (config.showAlbumArt) {
            if (artBitmap != null) {
                Image(
                    provider = ImageProvider(artBitmap),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = GlanceModifier
                        .size(26.dp)
                        .cornerRadius(6.dp)
                )
            } else {
                Box(
                    modifier = GlanceModifier
                        .size(26.dp)
                        .cornerRadius(6.dp)
                        .background(ColorProvider(chipBgColor)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        provider = ImageProvider(R.drawable.ic_widget_music_note),
                        contentDescription = null,
                        modifier = GlanceModifier.size(15.dp)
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
                if (config.showArtist && music.artist.isNotBlank()) add(music.artist)
            }
            val joined = parts.joinToString(" — ").ifBlank { strings.noMusicPlaying }
            if (!music.isPlaying) "❚❚ $joined" else joined
        }

        Text(
            text = lineText,
            maxLines = 1,
            style = TextStyle(
                color = ColorProvider(if (music.hasActiveSession) textColor else secondaryTextColor),
                fontSize = (12f * scale).sp,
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
        val widgetId = parameters[WIDGET_ID_KEY] ?: manager.getAppWidgetId(glanceId)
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

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        CoroutineScope(Dispatchers.IO).launch {
            val db = SvitloDatabase.getInstance(context)
            val repo = WidgetConfigRepository(db.widgetConfigDao(), db.appSettingsDao())
            repo.deleteWidgetConfigs(appWidgetIds)
        }
    }
}
