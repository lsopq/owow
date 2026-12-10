package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.domain.i18n.LocalizedStrings
import com.example.ui.MainUiState
import com.example.ui.MainViewModel
import com.example.ui.screens.CustomizeTabScreen
import com.example.ui.screens.ScheduleTabScreen
import com.example.ui.screens.SettingsTabScreen
import com.example.ui.screens.WidgetTabScreen
import com.example.ui.theme.SvitloTheme

private enum class SvitloRoute(val route: String, val icon: ImageVector) {
    WIDGETS("widgets", Icons.Default.Widgets),
    SCHEDULE("schedule", Icons.Default.Bolt),
    CUSTOMIZE("customize", Icons.Default.Palette),
    SETTINGS("settings", Icons.Default.Settings)
}

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_APP_WIDGET_ID = "extra_app_widget_id"
    }

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val initialWidgetId = intent?.getIntExtra(EXTRA_APP_WIDGET_ID, 0) ?: 0
        if (initialWidgetId != 0) {
            viewModel.selectWidgetId(initialWidgetId)
        }

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            SvitloTheme(darkTheme = uiState.appSettings.darkTheme) {
                SvitloMainScaffold(
                    uiState = uiState,
                    onSelectWidget = viewModel::selectWidgetId,
                    onSelectQueue = { q -> viewModel.updateSelectedWidget { it.copy(queue = q) } },
                    onUpdateWidget = viewModel::updateSelectedWidget,
                    onResetWidgetColors = viewModel::resetSelectedWidgetColors,
                    onApplyColorsToAll = viewModel::applySelectedColorsToAllWidgets,
                    onPickBackgroundPhoto = viewModel::saveBackgroundPhoto,
                    onClearBackgroundPhoto = viewModel::clearBackgroundPhoto,
                    onUpdateSettings = viewModel::updateAppSettings,
                    onRefreshNow = viewModel::refreshNow,
                    onRequestPinWidget = viewModel::requestPinWidget
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppResumed()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SvitloMainScaffold(
    uiState: MainUiState,
    onSelectWidget: (Int) -> Unit,
    onSelectQueue: (String) -> Unit,
    onUpdateWidget: ((com.example.domain.model.WidgetConfig) -> com.example.domain.model.WidgetConfig) -> Unit,
    onResetWidgetColors: () -> Unit,
    onApplyColorsToAll: () -> Unit,
    onPickBackgroundPhoto: (android.net.Uri) -> Unit,
    onClearBackgroundPhoto: () -> Unit,
    onUpdateSettings: ((com.example.domain.model.AppSettings) -> com.example.domain.model.AppSettings) -> Unit,
    onRefreshNow: () -> Unit,
    onRequestPinWidget: () -> Boolean
) {
    val strings = LocalizedStrings.forLanguage(uiState.appSettings.appLanguage)
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: SvitloRoute.WIDGETS.route
    val snackbarHostState = remember { SnackbarHostState() }

    val navigateTo: (SvitloRoute) -> Unit = { target ->
        navController.navigate(target.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val tabTitle: (SvitloRoute) -> String = { route ->
        when (route) {
            SvitloRoute.WIDGETS -> strings.tabWidgets
            SvitloRoute.SCHEDULE -> strings.tabSchedule
            SvitloRoute.CUSTOMIZE -> strings.tabCustomize
            SvitloRoute.SETTINGS -> strings.tabSettings
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 700.dp

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(strings.appTitle, style = MaterialTheme.typography.titleLarge)
                            Text(
                                text = strings.regionLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        SvitloRoute.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = currentRoute == tab.route,
                                onClick = { navigateTo(tab) },
                                icon = { Icon(tab.icon, contentDescription = tabTitle(tab)) },
                                label = { Text(tabTitle(tab), maxLines = 1) },
                                modifier = Modifier.testTag("nav_${tab.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail {
                        SvitloRoute.entries.forEach { tab ->
                            NavigationRailItem(
                                selected = currentRoute == tab.route,
                                onClick = { navigateTo(tab) },
                                icon = { Icon(tab.icon, contentDescription = tabTitle(tab)) },
                                label = { Text(tabTitle(tab), maxLines = 1) },
                                modifier = Modifier.testTag("rail_${tab.route}")
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = SvitloRoute.WIDGETS.route,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(SvitloRoute.WIDGETS.route) {
                        WidgetTabScreen(
                            uiState = uiState,
                            appStrings = strings,
                            snackbarHostState = snackbarHostState,
                            onSelectWidget = onSelectWidget,
                            onSelectQueue = onSelectQueue,
                            onUpdateWidget = onUpdateWidget,
                            onRefreshNow = onRefreshNow,
                            onRequestPinWidget = onRequestPinWidget
                        )
                    }
                    composable(SvitloRoute.SCHEDULE.route) {
                        ScheduleTabScreen(
                            uiState = uiState,
                            strings = strings,
                            onRefreshNow = onRefreshNow
                        )
                    }
                    composable(SvitloRoute.CUSTOMIZE.route) {
                        CustomizeTabScreen(
                            uiState = uiState,
                            strings = strings,
                            snackbarHostState = snackbarHostState,
                            onSelectWidget = onSelectWidget,
                            onUpdateWidget = onUpdateWidget,
                            onResetColors = onResetWidgetColors,
                            onApplyColorsToAll = onApplyColorsToAll,
                            onPickBackgroundPhoto = onPickBackgroundPhoto,
                            onClearBackgroundPhoto = onClearBackgroundPhoto
                        )
                    }
                    composable(SvitloRoute.SETTINGS.route) {
                        SettingsTabScreen(
                            uiState = uiState,
                            strings = strings,
                            onUpdateSettings = onUpdateSettings
                        )
                    }
                }
            }
        }
    }
}
