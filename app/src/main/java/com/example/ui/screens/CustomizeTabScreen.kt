package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.repository.WidgetConfigRepository
import com.example.domain.i18n.AppStrings
import com.example.domain.model.AppLanguage
import com.example.domain.model.WidgetConfig
import com.example.domain.model.WidgetSizePreset
import com.example.domain.model.WidgetThemeMode
import com.example.ui.MainUiState
import kotlin.math.roundToInt

private val TextColorOptions = listOf(
    0xFFF2F5F8L,
    0xFFFFFFFFL,
    0xFFD6E2F0L,
    0xFF101721L,
    0xFFF5B700L
)

private val OnColorOptions = listOf(
    0xFF2EE59DL,
    0xFF10B981L,
    0xFF38BDF8L,
    0xFF0A8754L
)

private val OffColorOptions = listOf(
    0xFFFF5C5CL,
    0xFFEF4444L,
    0xFFF97316L,
    0xFFD92D20L
)

@Composable
fun CustomizeTabScreen(
    uiState: MainUiState,
    strings: AppStrings,
    onSelectWidget: (Int) -> Unit,
    onUpdateWidget: ((WidgetConfig) -> WidgetConfig) -> Unit,
    onPickBackgroundPhoto: (Uri) -> Unit,
    onClearBackgroundPhoto: () -> Unit,
    modifier: Modifier = Modifier
) {
    val config = uiState.selectedWidgetConfig

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri ->
            if (uri != null) onPickBackgroundPhoto(uri)
        }
    )

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (uiState.allWidgetConfigs.size > 1) {
            item {
                Row(
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    uiState.allWidgetConfigs.forEachIndexed { idx, cfg ->
                        val label = if (cfg.appWidgetId == WidgetConfigRepository.PREVIEW_WIDGET_ID) {
                            strings.defaultTemplateWidget
                        } else {
                            "${strings.activeWidget} #$idx (${cfg.queue})"
                        }
                        FilterChip(
                            selected = cfg.appWidgetId == config.appWidgetId,
                            onClick = { onSelectWidget(cfg.appWidgetId) },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        // Widget Size Preset (Auto / Compact / Medium / Large)
        item {
            WidgetSizeSelectorCard(
                selectedPreset = config.sizePreset,
                strings = strings,
                onSelectPreset = { preset ->
                    onUpdateWidget { current ->
                        val nextExpanded = when (preset) {
                            WidgetSizePreset.COMPACT -> false
                            WidgetSizePreset.MEDIUM -> false
                            WidgetSizePreset.LARGE -> true
                            WidgetSizePreset.AUTO -> current.isExpanded
                        }
                        current.copy(sizePreset = preset, isExpanded = nextExpanded)
                    }
                },
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()
            )
        }

        // Widget Language Selector (UK / EN / HU / RU)
        item {
            Card(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(strings.widgetLanguageLabel, style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = config.language == lang,
                                onClick = { onUpdateWidget { it.copy(language = lang) } },
                                label = { Text(lang.nativeLabel) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("widget_lang_${lang.code}")
                            )
                        }
                    }
                }
            }
        }

        // Theme, Background Photo, Opacity, Scale, Corner Radius, Colors
        item {
            Card(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(strings.appearanceHeader, style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(10.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = config.themeMode == WidgetThemeMode.DARK,
                            onClick = {
                                onUpdateWidget {
                                    it.copy(
                                        themeMode = WidgetThemeMode.DARK,
                                        textColorHex = 0xFFF2F5F8L
                                    )
                                }
                            },
                            label = { Text(strings.themeDark) },
                            modifier = Modifier.testTag("widget_theme_dark")
                        )
                        FilterChip(
                            selected = config.themeMode == WidgetThemeMode.LIGHT,
                            onClick = {
                                onUpdateWidget {
                                    it.copy(
                                        themeMode = WidgetThemeMode.LIGHT,
                                        textColorHex = 0xFF101721L
                                    )
                                }
                            },
                            label = { Text(strings.themeLight) },
                            modifier = Modifier.testTag("widget_theme_light")
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("pick_bg_photo_button")
                        ) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.selectBackgroundPhoto)
                        }

                        if (!config.backgroundUri.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = onClearBackgroundPhoto,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("clear_bg_photo_button")
                            ) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(strings.clearBackgroundPhoto)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text("${strings.opacityLabel}: ${(config.backgroundAlpha * 100).roundToInt()}%")
                    Slider(
                        value = config.backgroundAlpha,
                        onValueChange = { v -> onUpdateWidget { it.copy(backgroundAlpha = v) } },
                        valueRange = 0.2f..1.0f,
                        modifier = Modifier.testTag("opacity_slider")
                    )

                    Text("${strings.scaleLabel}: ${(config.scaleFactor * 100).roundToInt()}%")
                    Slider(
                        value = config.scaleFactor,
                        onValueChange = { v -> onUpdateWidget { it.copy(scaleFactor = v) } },
                        valueRange = 0.85f..1.25f,
                        modifier = Modifier.testTag("scale_slider")
                    )

                    Text("${strings.cornerRadiusLabel}: ${config.cornerRadiusDp} dp")
                    Slider(
                        value = config.cornerRadiusDp.toFloat(),
                        onValueChange = { v -> onUpdateWidget { it.copy(cornerRadiusDp = v.roundToInt()) } },
                        valueRange = 4f..28f,
                        modifier = Modifier.testTag("corner_slider")
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    ColorSwatchRow(
                        label = strings.textColorLabel,
                        options = TextColorOptions,
                        selectedHex = config.textColorHex,
                        onSelect = { hex -> onUpdateWidget { it.copy(textColorHex = hex) } }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ColorSwatchRow(
                        label = strings.onColorLabel,
                        options = OnColorOptions,
                        selectedHex = config.onStatusColorHex,
                        onSelect = { hex -> onUpdateWidget { it.copy(onStatusColorHex = hex) } }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ColorSwatchRow(
                        label = strings.offColorLabel,
                        options = OffColorOptions,
                        selectedHex = config.offStatusColorHex,
                        onSelect = { hex -> onUpdateWidget { it.copy(offStatusColorHex = hex) } }
                    )
                }
            }
        }

        // Individual Element Toggles
        item {
            Card(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(strings.elementsHeader, style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(8.dp))

                    ElementSwitchRow(strings.toggleQueue, config.showQueue, "toggle_queue") { checked ->
                        onUpdateWidget { it.copy(showQueue = checked) }
                    }
                    ElementSwitchRow(strings.toggleStatus, config.showStatus, "toggle_status") { checked ->
                        onUpdateWidget { it.copy(showStatus = checked) }
                    }
                    ElementSwitchRow(strings.toggleNextSwitch, config.showNextSwitch, "toggle_next_switch") { checked ->
                        onUpdateWidget { it.copy(showNextSwitch = checked) }
                    }
                    ElementSwitchRow(strings.toggleMusicBlock, config.showMusicBlock, "toggle_music_block") { checked ->
                        onUpdateWidget { it.copy(showMusicBlock = checked) }
                    }
                    ElementSwitchRow(strings.toggleAlbumArt, config.showAlbumArt, "toggle_album_art") { checked ->
                        onUpdateWidget { it.copy(showAlbumArt = checked) }
                    }
                    ElementSwitchRow(strings.toggleTrackTitle, config.showTrackTitle, "toggle_track_title") { checked ->
                        onUpdateWidget { it.copy(showTrackTitle = checked) }
                    }
                    ElementSwitchRow(strings.toggleArtist, config.showArtist, "toggle_artist") { checked ->
                        onUpdateWidget { it.copy(showArtist = checked) }
                    }
                    ElementSwitchRow(strings.toggleFullSchedule, config.showFullSchedule, "toggle_full_schedule") { checked ->
                        onUpdateWidget { it.copy(showFullSchedule = checked) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorSwatchRow(
    label: String,
    options: List<Long>,
    selectedHex: Long,
    onSelect: (Long) -> Unit
) {
    Column {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            options.forEach { hex ->
                val isSelected = hex == selectedHex
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(hex))
                        .border(
                            width = if (isSelected) 3.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            shape = CircleShape
                        )
                        .clickable { onSelect(hex) }
                )
            }
        }
    }
}

@Composable
private fun ElementSwitchRow(
    label: String,
    checked: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag)
        )
    }
}
