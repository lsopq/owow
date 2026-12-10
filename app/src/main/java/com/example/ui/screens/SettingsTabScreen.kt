package com.example.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.i18n.AppStrings
import com.example.domain.model.AppLanguage
import com.example.domain.model.AppSettings
import com.example.ui.MainUiState
import com.example.ui.theme.PowerOnGreen
import com.example.ui.theme.StaleAmber

private val RefreshIntervalOptions = listOf(15, 30, 60, 120, 240)

@Composable
fun SettingsTabScreen(
    uiState: MainUiState,
    strings: AppStrings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // App Language & Theme
        item {
            Card(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(strings.appLanguageLabel, style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = uiState.appSettings.appLanguage == lang,
                                onClick = { onUpdateSettings { it.copy(appLanguage = lang) } },
                                label = { Text(lang.nativeLabel) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("app_lang_${lang.code}")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(strings.appThemeDarkLabel, style = MaterialTheme.typography.bodyLarge)
                        Switch(
                            checked = uiState.appSettings.darkTheme,
                            onCheckedChange = { dark -> onUpdateSettings { it.copy(darkTheme = dark) } },
                            modifier = Modifier.testTag("app_dark_theme_switch")
                        )
                    }
                }
            }
        }

        // Background Sync Frequency
        item {
            Card(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(strings.syncIntervalHeader, style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RefreshIntervalOptions.forEach { minutes ->
                            FilterChip(
                                selected = uiState.appSettings.refreshIntervalMinutes == minutes,
                                onClick = {
                                    onUpdateSettings { it.copy(refreshIntervalMinutes = minutes) }
                                },
                                label = { Text("$minutes ${strings.minutesShort}") },
                                modifier = Modifier.testTag("sync_interval_$minutes")
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = strings.syncIntervalNote,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Music Integration & Notification Listener Permission Explanation
        item {
            Card(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.MusicNote, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(strings.musicSectionHeader, style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(strings.enableMusicToggle, style = MaterialTheme.typography.bodyLarge)
                        Switch(
                            checked = uiState.appSettings.musicEnabled,
                            onCheckedChange = { enabled -> onUpdateSettings { it.copy(musicEnabled = enabled) } },
                            modifier = Modifier.testTag("global_music_switch")
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        color = if (uiState.notificationAccessGranted) {
                            PowerOnGreen.copy(alpha = 0.12f)
                        } else {
                            StaleAmber.copy(alpha = 0.14f)
                        },
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (uiState.notificationAccessGranted) {
                                        Icons.Default.CheckCircle
                                    } else {
                                        Icons.Default.NotificationsActive
                                    },
                                    contentDescription = null,
                                    tint = if (uiState.notificationAccessGranted) PowerOnGreen else StaleAmber
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "${strings.notificationPermissionTitle}: ${
                                        if (uiState.notificationAccessGranted) {
                                            strings.notificationPermissionGranted
                                        } else {
                                            strings.notificationPermissionMissing
                                        }
                                    }",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = strings.notificationPermissionReason,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                    }
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("open_notification_listener_settings")
                            ) {
                                Text(strings.openSystemSettings)
                            }
                        }
                    }
                }
            }
        }

        // Widget Placement Guide
        item {
            Card(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(strings.widgetSetupGuideTitle, style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = strings.widgetSetupGuideBody,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
