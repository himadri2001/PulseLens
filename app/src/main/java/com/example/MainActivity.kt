package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.PulseLensViewModel
import com.example.ui.UiNotice
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.MonitorScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.PulseLensTheme
import java.util.Locale

private const val ROUTE_MONITOR = "monitor"
private const val ROUTE_HISTORY = "history"
private const val ROUTE_SETTINGS = "settings"

private data class NavTab(
  val route: String,
  val labelRes: Int,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
)

private val navTabs =
  listOf(
    NavTab(ROUTE_MONITOR, R.string.nav_monitor, Icons.Rounded.MonitorHeart, Icons.Outlined.MonitorHeart),
    NavTab(ROUTE_HISTORY, R.string.nav_history, Icons.Rounded.History, Icons.Outlined.History),
    NavTab(ROUTE_SETTINGS, R.string.nav_settings, Icons.Rounded.Settings, Icons.Outlined.Settings),
  )

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      val viewModel: PulseLensViewModel = viewModel()
      val settings by viewModel.settings.collectAsStateWithLifecycle()

      PulseLensTheme(themeMode = settings.themeMode) {
        PulseLensAppShell(viewModel = viewModel)
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PulseLensAppShell(viewModel: PulseLensViewModel) {
  val navController = rememberNavController()
  val navBackStackEntry by navController.currentBackStackEntryAsState()
  val currentDestination = navBackStackEntry?.destination
  val snackbarHostState = remember { SnackbarHostState() }

  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val sessions by viewModel.sessions.collectAsStateWithLifecycle()
  val scanState by viewModel.scanState.collectAsStateWithLifecycle()
  val liveSnapshot by viewModel.liveSnapshot.collectAsStateWithLifecycle()
  val selectedTag by viewModel.selectedTag.collectAsStateWithLifecycle()

  LaunchedEffect(Unit) {
    viewModel.notices.collect { notice ->
      when (notice) {
        is UiNotice.SessionSaved -> {
          val msg =
            String.format(
              Locale.US,
              "Scan saved: %.0f BPM • %.1f%% SpO2",
              notice.avgHr,
              notice.avgSpo2,
            )
          val result =
            snackbarHostState.showSnackbar(
              message = msg,
              actionLabel = "History",
              duration = SnackbarDuration.Long,
            )
          if (result == SnackbarResult.ActionPerformed) {
            navController.navigate(ROUTE_HISTORY) {
              popUpTo(navController.graph.findStartDestination().id) { saveState = true }
              launchSingleTop = true
              restoreState = true
            }
          }
        }
        is UiNotice.Message -> {
          snackbarHostState.showSnackbar(notice.text)
        }
      }
    }
  }

  fun navigateTab(route: String) {
    navController.navigate(route) {
      popUpTo(navController.graph.findStartDestination().id) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val useRail = maxWidth >= 720.dp

    Scaffold(
      modifier = Modifier.fillMaxSize(),
      contentWindowInsets = WindowInsets.safeDrawing,
      snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
      topBar = {
        CenterAlignedTopAppBar(
          title = {
            Text(
              text = stringResource(R.string.app_name),
              style = MaterialTheme.typography.titleLarge,
            )
          },
          colors =
            TopAppBarDefaults.centerAlignedTopAppBarColors(
              containerColor = MaterialTheme.colorScheme.background,
              titleContentColor = MaterialTheme.colorScheme.onBackground,
            ),
        )
      },
      bottomBar = {
        if (!useRail) {
          NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
            navTabs.forEach { tab ->
              val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
              NavigationBarItem(
                selected = selected,
                onClick = { navigateTab(tab.route) },
                icon = {
                  Icon(
                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                    contentDescription = stringResource(tab.labelRes),
                  )
                },
                label = { Text(stringResource(tab.labelRes)) },
                modifier = Modifier.testTag("nav_${tab.route}"),
              )
            }
          }
        }
      },
    ) { innerPadding ->
      Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        if (useRail) {
          NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
            navTabs.forEach { tab ->
              val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
              NavigationRailItem(
                selected = selected,
                onClick = { navigateTab(tab.route) },
                icon = {
                  Icon(
                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                    contentDescription = stringResource(tab.labelRes),
                  )
                },
                label = { Text(stringResource(tab.labelRes)) },
                modifier = Modifier.testTag("nav_${tab.route}"),
              )
            }
          }
        }

        NavHost(
          navController = navController,
          startDestination = ROUTE_MONITOR,
          modifier = Modifier.weight(1f).fillMaxSize(),
          enterTransition = { fadeIn(tween(220)) },
          exitTransition = { fadeOut(tween(220)) },
        ) {
          composable(ROUTE_MONITOR) {
            MonitorScreen(
              scanState = scanState,
              snapshot = liveSnapshot,
              settings = settings,
              selectedTag = selectedTag,
              hasExtractableVitals = viewModel::hasExtractableVitals,
              onStartScan = viewModel::startScan,
              onPauseScan = viewModel::pauseScan,
              onResumeScan = viewModel::resumeScan,
              onStopAndSave = viewModel::stopAndSaveScan,
              onResetScan = viewModel::resetScan,
              onToggleCamera = viewModel::toggleCamera,
              onToggleRoiMode = viewModel::toggleRoiMode,
              onCaptureModeChange = viewModel::setCaptureMode,
              onAeAwbLockChanged = viewModel::onAeAwbLockChanged,
              onToggleBreathingPacer = viewModel::setBreathingPacerEnabled,
              onSelectTag = viewModel::setSelectedTag,
              onCalibrateSpo2 = viewModel::calibrateSpo2WithReference,
              onResetSpo2Calibration = viewModel::resetSpo2Calibration,
              onFrameSample = viewModel::onFrameSample,
            )
          }

          composable(ROUTE_HISTORY) {
            HistoryScreen(
              sessions = sessions,
              onDeleteSession = viewModel::deleteSession,
              onUpdateTagAndNotes = viewModel::updateSessionTagAndNotes,
              onSyncToHealthConnect = viewModel::syncSessionToHealthConnect,
              onStartFirstScan = { navigateTab(ROUTE_MONITOR) },
            )
          }

          composable(ROUTE_SETTINGS) {
            SettingsScreen(
              settings = settings,
              sessions = sessions,
              onThemeModeChange = viewModel::setThemeMode,
              onCaptureModeChange = viewModel::setCaptureMode,
              onCameraChange = viewModel::setUseFrontCamera,
              onRoiModeChange = viewModel::setRoiTrackingMode,
              onDurationChange = viewModel::setTargetDuration,
              onAeAwbLockChange = viewModel::setAeAwbLockEnabled,
              onBreathingPacerChange = viewModel::setBreathingPacerEnabled,
              onSpo2OffsetChange = viewModel::setSpo2CalibrationOffset,
              onResetSpo2Calibration = viewModel::resetSpo2Calibration,
              onHealthConnectAutoSyncChange = viewModel::setHealthConnectAutoSync,
              onClearAllSessions = viewModel::clearAllSessions,
            )
          }
        }
      }
    }
  }
}
