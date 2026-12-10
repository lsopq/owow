package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PowerOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.rememberAsyncImagePainter
import com.example.data.repository.WidgetConfigRepository
import com.example.domain.i18n.AppStrings
import com.example.domain.i18n.LocalizedStrings
import com.example.domain.model.KYIV_ZONE
import com.example.domain.model.MusicTrackState
import com.example.domain.model.PowerState
import com.example.domain.model.SUPPORTED_QUEUES
import com.example.domain.model.ScheduleStatus
import com.example.domain.model.WidgetConfig
import com.example.domain.model.WidgetThemeMode
import com.example.ui.MainUiState
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.PowerOffRed
import com.example.ui.theme.PowerOnGreen
import com.example.ui.theme.StaleAmber
import com.example.widget.WidgetBitmapHelper
import com.example.widget.WidgetTimelineRenderer
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WidgetTabScreen(
    uiState: MainUiState,
    appStrings: AppStrings,
    snackbarHostState: SnackbarHostState,
    onSelectWidget: (Int) -> Unit,
    onSelectQueue: (String) -> Unit,
    onUpdateWidget: ((WidgetConfig) -> WidgetConfig) -> Unit,
    onRefreshNow: () -> Unit,
    onRequestPinWidget: () -> Boolean,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Column(modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = appStrings.widgetPreviewTitle,
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = appStrings.tapToExpandHint,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = onRefreshNow,
                        enabled = !uiState.isRefreshing,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("refresh_now_button")
                    ) {
                        if (uiState.isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = appStrings.refreshNow,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (uiState.isRefreshing) appStrings.refreshing else appStrings.refreshNow)
                    }
                }
            }
        }

        if (uiState.allWidgetConfigs.size > 1) {
            item {
                Column(modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        uiState.allWidgetConfigs.forEachIndexed { idx, cfg ->
                            val label = if (cfg.appWidgetId == WidgetConfigRepository.PREVIEW_WIDGET_ID) {
                                appStrings.defaultTemplateWidget
                            } else {
                                "${appStrings.activeWidget} #${idx} (${cfg.queue})"
                            }
                            FilterChip(
                                selected = cfg.appWidgetId == uiState.selectedWidgetId,
                                onClick = { onSelectWidget(cfg.appWidgetId) },
                                label = { Text(label) },
                                modifier = Modifier.testTag("widget_chip_${cfg.appWidgetId}")
                            )
                        }
                    }
                }
            }
        }

        // Live Interactive Widget Preview matching Glance layout & 5 schedule colors
        item {
            Box(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                WidgetLivePreviewCard(
                    config = uiState.selectedWidgetConfig,
                    musicEnabled = uiState.appSettings.musicEnabled,
                    status = uiState.selectedStatus,
                    music = uiState.musicState,
                    expanded = uiState.selectedWidgetConfig.isExpanded,
                    onToggleExpand = {
                        onUpdateWidget { it.copy(isExpanded = !it.isExpanded) }
                    }
                )
            }
        }

        // Full Schedule Summary directly on Home Screen
        item {
            HomeScheduleSummaryCard(
                uiState = uiState,
                strings = appStrings,
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()
            )
        }

        // Queue Picker for Selected Widget
        item {
            Card(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "${appStrings.selectQueue} · ${uiState.selectedWidgetConfig.queue}",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SUPPORTED_QUEUES.forEach { queue ->
                            val selected = queue == uiState.selectedWidgetConfig.queue
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectQueue(queue) },
                                label = {
                                    Text(
                                        text = queue,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("queue_chip_$queue")
                            )
                        }
                    }
                }
            }
        }

        // Add Widget to Home Screen CTA
        item {
            Column(modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
                Button(
                    onClick = {
                        val launched = onRequestPinWidget()
                        if (!launched) {
                            scope.launch {
                                snackbarHostState.showSnackbar(appStrings.pinWidgetNotSupported)
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("pin_widget_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Widgets,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(appStrings.addWidgetToHome)
                }
            }
        }

        if (!uiState.syncStatusMessage.isNullOrBlank()) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${appStrings.errorPrefix}: ${uiState.syncStatusMessage}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeScheduleSummaryCard(
    uiState: MainUiState,
    strings: AppStrings,
    modifier: Modifier = Modifier
) {
    val status = uiState.selectedStatus
    val schedule = uiState.selectedSchedule
    val statusColor = when (status.powerState) {
        PowerState.ON -> PowerOnGreen
        PowerState.OFF -> PowerOffRed
        PowerState.NO_DATA -> StaleAmber
    }
    val formatter = remember { DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm") }

    Card(
        modifier = modifier.testTag("home_schedule_summary_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (status.powerState == PowerState.OFF) Icons.Default.PowerOff else Icons.Default.Bolt,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${strings.selectQueue} ${uiState.selectedWidgetConfig.queue}",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                Text(
                    text = when (status.powerState) {
                        PowerState.ON -> strings.statusOn
                        PowerState.OFF -> strings.statusOff
                        PowerState.NO_DATA -> strings.statusNoData
                    },
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = statusColor
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            val nextText = when {
                !status.hasData -> strings.noDataExplanation
                status.nextSwitchPending -> "${strings.nextOnPrefix}: ${strings.pendingRestore}"
                status.nextSwitchTime != null -> {
                    val t = "%02d:%02d".format(status.nextSwitchTime.hour, status.nextSwitchTime.minute)
                    val p = if (status.nextSwitchIsOff) strings.nextOffPrefix else strings.nextOnPrefix
                    "$t $p"
                }
                status.todayIntervals.isEmpty() -> strings.noOutagesToday
                else -> strings.nextSwitchUnknown
            }
            Text(
                text = nextText,
                fontFamily = JetBrainsMonoFontFamily,
                style = MaterialTheme.typography.titleMedium
            )

            if (status.hasData) {
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = strings.outagesHeader,
                    style = MaterialTheme.typography.labelLarge,
                    color = PowerOffRed
                )
                Spacer(modifier = Modifier.height(4.dp))
                if (status.todayIntervals.isEmpty()) {
                    Text(
                        text = "— ${strings.noOutagesToday}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    status.todayIntervals.forEach { iv ->
                        Text(
                            text = "• ${iv.formatRange(strings.pendingRestore)}",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = strings.powerOnHeader,
                    style = MaterialTheme.typography.labelLarge,
                    color = PowerOnGreen
                )
                Spacer(modifier = Modifier.height(4.dp))
                status.lightIntervals.forEach { light ->
                    Text(
                        text = "• ${light.formatRange()}",
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (schedule != null) {
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))
                val updatedStr = Instant.ofEpochMilli(schedule.lastUpdatedMillis)
                    .atZone(KYIV_ZONE).format(formatter)
                Text(
                    text = "${strings.lastUpdatedLabel}: $updatedStr · ${schedule.sourceName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun WidgetLivePreviewCard(
    config: WidgetConfig,
    musicEnabled: Boolean,
    status: ScheduleStatus,
    music: MusicTrackState,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalizedStrings.forLanguage(config.language)
    val scale = config.scaleFactor.coerceIn(0.76f, 1.3f)
    val isDark = config.themeMode == WidgetThemeMode.DARK

    val baseBg = if (isDark) Color(0xFF0E131A) else Color(0xFFF6F8FB)
    val chipBg = if (isDark) Color(0xFF1C2430) else Color(0xFFE4E9F1)
    val dividerColor = if (isDark) Color(0x33FFFFFF) else Color(0x22000000)

    val textColor = Color(config.textColorHex)
    val secondaryColor = textColor.copy(alpha = 0.74f)
    val onColor = Color(config.onStatusColorHex)
    val offColor = Color(config.offStatusColorHex)
    val currentTimeColor = Color(config.currentTimeColorHex)
    val scheduleBgColor = Color(config.scheduleBgColorHex)
    val statusColor = when (status.powerState) {
        PowerState.ON -> onColor
        PowerState.OFF -> offColor
        PowerState.NO_DATA -> currentTimeColor
    }

    val shape = RoundedCornerShape(config.cornerRadiusDp.dp)

    val context = LocalContext.current
    val allowedBackgroundUri = WidgetBitmapHelper.resolveAllowedBackgroundUri(context, config.backgroundUri)

    val nowKyiv: ZonedDateTime = remember(System.currentTimeMillis() / 60_000L) {
        Instant.now().atZone(KYIV_ZONE)
    }
    val currentTimeStr = "%02d:%02d".format(nowKyiv.hour, nowKyiv.minute)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(baseBg.copy(alpha = config.backgroundAlpha.coerceIn(0.15f, 1.0f)))
            .border(1.dp, dividerColor, shape)
    ) {
        if (allowedBackgroundUri != null) {
            Image(
                painter = rememberAsyncImagePainter(model = allowedBackgroundUri),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
            val scrimAlpha = (1f - config.backgroundAlpha.coerceIn(0.15f, 0.95f)).coerceIn(0.18f, 0.85f)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(baseBg.copy(alpha = scrimAlpha))
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .testTag("preview_expand_toggle")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (config.showQueue) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(chipBg)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = config.queue,
                                color = textColor,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = (13f * scale).sp
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }

                    if (config.showStatus) {
                        val statusText = when (status.powerState) {
                            PowerState.ON -> strings.statusOn
                            PowerState.OFF -> strings.statusOff
                            PowerState.NO_DATA -> strings.statusNoData
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(statusColor.copy(alpha = 0.20f))
                                .padding(horizontal = 9.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = statusText,
                                color = statusColor,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = (13f * scale).sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = currentTimeStr,
                        color = currentTimeColor,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = (12f * scale).sp
                    )

                    if (status.isStale || status.hasConflict) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (status.hasConflict) strings.conflictBadge else strings.staleBadge,
                            color = currentTimeColor,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = (10f * scale).sp
                        )
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    Icon(
                        imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (expanded) strings.collapseHint else strings.expandHint,
                        tint = secondaryColor,
                        modifier = Modifier.size(22.dp)
                    )
                }

                if (config.showNextSwitch) {
                    Spacer(modifier = Modifier.height(6.dp))
                    val nextLine = when {
                        !status.hasData -> strings.statusNoData
                        status.nextSwitchPending -> "${strings.nextOnPrefix}: ${strings.pendingRestore}"
                        status.nextSwitchTime != null -> {
                            val t = "%02d:%02d".format(status.nextSwitchTime.hour, status.nextSwitchTime.minute)
                            val p = if (status.nextSwitchIsOff) strings.nextOffPrefix else strings.nextOnPrefix
                            "$t $p"
                        }
                        status.todayIntervals.isEmpty() -> strings.noOutagesToday
                        else -> strings.nextSwitchUnknown
                    }
                    Text(
                        text = nextLine,
                        color = textColor,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = (15f * scale).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (config.showFullSchedule) {
                Spacer(modifier = Modifier.height(8.dp))
                ScheduleTimelinePreviewBar(
                    status = status,
                    nowKyiv = nowKyiv,
                    onColor = onColor,
                    offColor = offColor,
                    currentTimeColor = currentTimeColor,
                    labelColor = textColor,
                    scheduleBgColor = scheduleBgColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onToggleExpand)
                )
            }

            AnimatedVisibility(
                visible = expanded && config.showFullSchedule,
                enter = androidx.compose.animation.expandVertically(spring()),
                exit = androidx.compose.animation.shrinkVertically(spring())
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(scheduleBgColor)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    if (!status.hasData) {
                        Text(
                            text = strings.noDataExplanation,
                            color = secondaryColor,
                            fontSize = (12f * scale).sp
                        )
                    } else {
                        Text(
                            text = strings.outagesHeader,
                            color = offColor,
                            fontWeight = FontWeight.Bold,
                            fontSize = (12f * scale).sp
                        )
                        if (status.todayIntervals.isEmpty()) {
                            Text(
                                text = "  — ${strings.noOutagesToday}",
                                color = secondaryColor,
                                fontSize = (12f * scale).sp
                            )
                        } else {
                            status.todayIntervals.forEach { iv ->
                                Text(
                                    text = "  • ${iv.formatRange(strings.pendingRestore)}",
                                    color = textColor,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = (12f * scale).sp
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = strings.powerOnHeader,
                            color = onColor,
                            fontWeight = FontWeight.Bold,
                            fontSize = (12f * scale).sp
                        )
                        status.lightIntervals.forEach { light ->
                            Text(
                                text = "  • ${light.formatRange()}",
                                color = secondaryColor,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = (12f * scale).sp
                            )
                        }
                    }
                }
            }

            if (config.showMusicBlock && musicEnabled) {
                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(color = dividerColor)
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (config.showAlbumArt) {
                        val artFile = WidgetBitmapHelper.isAllowedAlbumArtFile(context, music.artCachePath)
                        if (music.hasActiveSession && artFile != null) {
                            Image(
                                painter = rememberAsyncImagePainter(artFile),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(6.dp))
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(chipBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = secondaryColor,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }

                    val line = if (!music.hasActiveSession) {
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
                        text = line,
                        color = if (music.hasActiveSession) textColor else secondaryColor,
                        fontSize = (12.5f * scale).sp,
                        fontWeight = if (music.hasActiveSession && music.isPlaying) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun ScheduleTimelinePreviewBar(
    status: ScheduleStatus,
    nowKyiv: ZonedDateTime,
    onColor: Color,
    offColor: Color,
    currentTimeColor: Color,
    labelColor: Color,
    scheduleBgColor: Color,
    modifier: Modifier = Modifier
) {
    val segments = remember(status) { WidgetTimelineRenderer.buildTimelineSegments(status) }
    val currentMinute = (nowKyiv.hour * 60 + nowKyiv.minute).coerceIn(0, 1439)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(scheduleBgColor)
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(16.dp)
        ) {
            val barTop = 3.dp.toPx()
            val barBottom = size.height - 3.dp.toPx()
            val barHeight = (barBottom - barTop).coerceAtLeast(4f)
            val corner = CornerRadius(barHeight / 2f, barHeight / 2f)

            val clip = Path().apply {
                addRoundRect(
                    RoundRect(
                        left = 0f,
                        top = barTop,
                        right = size.width,
                        bottom = barBottom,
                        cornerRadius = corner
                    )
                )
            }

            clipPath(clip) {
                if (!status.hasData || segments.isEmpty()) {
                    drawRect(
                        color = labelColor.copy(alpha = 0.22f),
                        topLeft = Offset(0f, barTop),
                        size = Size(size.width, barHeight)
                    )
                } else {
                    for (seg in segments) {
                        val left = (seg.startMinute / 1440f) * size.width
                        val right = (seg.endMinute / 1440f) * size.width
                        drawRect(
                            color = if (seg.isOff) offColor else onColor,
                            topLeft = Offset(left, barTop),
                            size = Size((right - left).coerceAtLeast(1f), barHeight)
                        )
                    }
                }
                for (hour in listOf(6, 12, 18)) {
                    val x = (hour / 24f) * size.width
                    drawLine(
                        color = scheduleBgColor.copy(alpha = 0.55f),
                        start = Offset(x, barTop),
                        end = Offset(x, barBottom),
                        strokeWidth = 1.5.dp.toPx()
                    )
                }
            }

            val nowX = (currentMinute / 1440f) * size.width
            drawLine(
                color = currentTimeColor,
                start = Offset(nowX, 0f),
                end = Offset(nowX, size.height),
                strokeWidth = 2.5.dp.toPx()
            )
            drawCircle(
                color = currentTimeColor,
                radius = 3.5.dp.toPx(),
                center = Offset(nowX, 3.dp.toPx())
            )
        }

        Spacer(modifier = Modifier.height(3.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("00", "06", "12", "18", "24").forEach { hourLabel ->
                Text(
                    text = hourLabel,
                    color = labelColor.copy(alpha = 0.85f),
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.sp
                )
            }
        }
    }
}
