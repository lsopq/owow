package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PowerOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.rememberAsyncImagePainter
import com.example.data.remote.NetworkModule
import com.example.domain.i18n.AppStrings
import com.example.domain.model.KYIV_ZONE
import com.example.domain.model.OutageType
import com.example.domain.model.PowerState
import com.example.ui.MainUiState
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.PowerOffRed
import com.example.ui.theme.PowerOnGreen
import com.example.ui.theme.StaleAmber
import java.time.Instant
import java.time.format.DateTimeFormatter

@Composable
fun ScheduleTabScreen(
    uiState: MainUiState,
    strings: AppStrings,
    onRefreshNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val schedule = uiState.selectedSchedule
    val status = uiState.selectedStatus
    var showChartDialog by remember { mutableStateOf(false) }

    val timeFormatter = remember { DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm") }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Hero Status Card
        item {
            val statusColor = when (status.powerState) {
                PowerState.ON -> PowerOnGreen
                PowerState.OFF -> PowerOffRed
                PowerState.NO_DATA -> StaleAmber
            }
            Card(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(statusColor.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (status.powerState == PowerState.OFF) Icons.Default.PowerOff else Icons.Default.Bolt,
                                    contentDescription = null,
                                    tint = statusColor
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "${strings.selectQueue} ${uiState.selectedWidgetConfig.queue}",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = when (status.powerState) {
                                        PowerState.ON -> strings.statusOn
                                        PowerState.OFF -> strings.statusOff
                                        PowerState.NO_DATA -> strings.statusNoData
                                    },
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = statusColor,
                                    fontFamily = JetBrainsMonoFontFamily
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = onRefreshNow,
                            enabled = !uiState.isRefreshing,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("schedule_refresh_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = strings.refreshNow, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.refreshNow)
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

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
                        style = MaterialTheme.typography.titleLarge,
                        fontFamily = JetBrainsMonoFontFamily
                    )

                    if (schedule != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(10.dp))

                        val updatedText = Instant.ofEpochMilli(schedule.lastUpdatedMillis)
                            .atZone(KYIV_ZONE).format(timeFormatter)
                        val pubText = schedule.publicationDateMillis?.let {
                            Instant.ofEpochMilli(it).atZone(KYIV_ZONE).format(timeFormatter)
                        } ?: "—"
                        val typeLabel = when (schedule.outageType) {
                            OutageType.PLANNED_GPV -> strings.outageTypePlanned
                            OutageType.EMERGENCY_GAV -> strings.outageTypeEmergency
                            OutageType.UNKNOWN -> strings.outageTypeUnknown
                        }

                        MetadataRow(strings.sourceLabel, schedule.sourceName)
                        MetadataRow(strings.publishedLabel, "$pubText (Europe/Kyiv)")
                        MetadataRow(strings.lastUpdatedLabel, "$updatedText (Europe/Kyiv)")
                        MetadataRow("Type", typeLabel)
                    }
                }
            }
        }

        // Stale Warning Banner
        if (status.isStale) {
            item {
                Surface(
                    color = StaleAmber.copy(alpha = 0.16f),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.WarningAmber, contentDescription = null, tint = StaleAmber)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = strings.staleWarningText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // Source Conflict Banner (explicitly shows both conflicting options)
        if (schedule != null && schedule.conflictOptions.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = strings.conflictTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = strings.conflictDescription,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        schedule.conflictOptions.forEach { opt ->
                            val pubStr = opt.publicationDateMillis?.let {
                                Instant.ofEpochMilli(it).atZone(KYIV_ZONE).format(timeFormatter)
                            } ?: "—"
                            Text(
                                text = "• ${opt.sourceName} ($pubStr): ${opt.summary}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                        }
                    }
                }
            }
        }

        // Outages & Power On Intervals Card
        if (status.hasData) {
            item {
                Card(
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = strings.outagesHeader,
                            style = MaterialTheme.typography.titleMedium,
                            color = PowerOffRed
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        if (status.todayIntervals.isEmpty()) {
                            Text(
                                text = strings.noOutagesToday,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            status.todayIntervals.forEach { iv ->
                                Text(
                                    text = "• ${iv.formatRange(strings.pendingRestore)}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(14.dp))

                        Text(
                            text = strings.powerOnHeader,
                            style = MaterialTheme.typography.titleMedium,
                            color = PowerOnGreen
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        status.lightIntervals.forEach { light ->
                            Text(
                                text = "• ${light.formatRange()}",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                    }
                }
            }
        }

        // Raw Official Dispatch Commands + Official GPV Image & Browser Links
        if (schedule != null && !schedule.rawSummary.isNullOrBlank()) {
            item {
                Card(
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = strings.rawCommandsTitle,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = schedule.rawSummary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item {
            Column(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!schedule?.officialImageUrl.isNullOrBlank()) {
                    Button(
                        onClick = { showChartDialog = true },
                        modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Default.Image, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(strings.officialChartButton)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(NetworkModule.OFFICIAL_SCHEDULE_PAGE)))
                            }
                        },
                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(strings.openOfficialSite, maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(NetworkModule.OFFICIAL_UPDATED_INFO_PAGE)))
                            }
                        },
                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(strings.openUpdatedInfo, maxLines = 1)
                    }
                }
            }
        }
    }

    if (showChartDialog && !schedule?.officialImageUrl.isNullOrBlank()) {
        val imgRef = schedule.officialImageUrl.orEmpty()
        val model: Any? = if (imgRef.startsWith("/")) {
            val allowedDir = java.io.File(context.filesDir.canonicalPath)
            val candidate = java.io.File(imgRef).canonicalFile
            if (candidate.path.startsWith(allowedDir.path + java.io.File.separator) && candidate.isFile) {
                candidate
            } else {
                null
            }
        } else if (imgRef.startsWith("https://", ignoreCase = true)) {
            imgRef
        } else {
            null
        }
        if (model != null) {
            AlertDialog(
                onDismissRequest = { showChartDialog = false },
                title = { Text(strings.officialChartButton) },
                text = {
                    Image(
                        painter = rememberAsyncImagePainter(model),
                        contentDescription = strings.officialChartButton,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp)
                    )
                },
                confirmButton = {
                    TextButton(onClick = { showChartDialog = false }) {
                        Text("OK")
                    }
                }
            )
        }
    }
}

@Composable
private fun MetadataRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
    }
}
