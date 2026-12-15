package com.example

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.bluetooth.BluetoothMonitorHelper
import com.example.guard.AlarmStateHolder
import com.example.service.BluetoothGuardService
import com.example.ui.BluetoothGuardViewModel
import com.example.ui.components.ActiveAlarmBanner
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.DevicesScreen
import com.example.ui.screens.RulesScreen
import com.example.ui.theme.BluetoothGuardTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private sealed class GuardDestination(
  val route: String,
  val label: String,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val testTag: String,
) {
  data object Dashboard :
    GuardDestination(
      route = "dashboard",
      label = "Home",
      selectedIcon = Icons.Filled.Shield,
      unselectedIcon = Icons.Outlined.Shield,
      testTag = "nav_dashboard",
    )

  data object Devices :
    GuardDestination(
      route = "devices",
      label = "Devices",
      selectedIcon = Icons.Filled.Headphones,
      unselectedIcon = Icons.Outlined.Headphones,
      testTag = "nav_devices",
    )

  data object Rules :
    GuardDestination(
      route = "rules",
      label = "Settings",
      selectedIcon = Icons.Filled.Tune,
      unselectedIcon = Icons.Outlined.Tune,
      testTag = "nav_rules",
    )

  data object About :
    GuardDestination(
      route = "about",
      label = "About",
      selectedIcon = Icons.Filled.Info,
      unselectedIcon = Icons.Outlined.Info,
      testTag = "nav_about",
    )
}

class MainActivity : ComponentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      BluetoothGuardTheme {
        BluetoothGuardApp()
      }
    }
  }

  override fun onUserLeaveHint() {
    super.onUserLeaveHint()
    if (
      !isChangingConfigurations &&
        (AlarmStateHolder.state.value.activeAlarm.isRinging || AlarmStateHolder.state.value.isServiceRunning)
    ) {
      BluetoothMonitorHelper.sendServiceAction(
        this,
        BluetoothGuardService.ACTION_USER_USING_PHONE,
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BluetoothGuardApp(
  viewModel: BluetoothGuardViewModel = viewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val navController = rememberNavController()
  val backStackEntry by navController.currentBackStackEntryAsState()
  val currentDestination = backStackEntry?.destination
  val density = LocalDensity.current
  val coroutineScope = rememberCoroutineScope()
  var suppressTouchReportUntilMillis by remember { mutableLongStateOf(0L) }

  val destinations = remember {
    listOf(
      GuardDestination.Dashboard,
      GuardDestination.Devices,
      GuardDestination.Rules,
      GuardDestination.About,
    )
  }

  val permissionsToRequest = remember {
    buildList {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        add(Manifest.permission.BLUETOOTH_CONNECT)
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        add(Manifest.permission.POST_NOTIFICATIONS)
      }
    }
  }

  var pendingArmAfterPermission by remember { mutableStateOf(false) }

  val permissionLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
      viewModel.refreshEnvironment()
      if (pendingArmAfterPermission) {
        pendingArmAfterPermission = false
        viewModel.toggleGuard(true)
      }
    }

  val lifecycleOwner = LocalLifecycleOwner.current
  var wasBackgrounded by remember { mutableStateOf(true) }
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_PAUSE -> {
          AlarmStateHolder.setAppInForeground(false)
        }
        Lifecycle.Event.ON_STOP -> {
          AlarmStateHolder.setAppInForeground(false)
          wasBackgrounded = true
        }
        Lifecycle.Event.ON_RESUME -> {
          AlarmStateHolder.setAppInForeground(true)
          viewModel.refreshEnvironment()
          if (wasBackgrounded || AlarmStateHolder.state.value.activeAlarm.isRinging) {
            wasBackgrounded = false
            if (System.currentTimeMillis() >= suppressTouchReportUntilMillis) {
              viewModel.reportUserUsingPhone()
            }
          }
        }
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      AlarmStateHolder.setAppInForeground(false)
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  val requestRuntimePermissions: () -> Unit =
    remember(permissionsToRequest, permissionLauncher, viewModel) {
      {
        if (permissionsToRequest.isNotEmpty()) {
          permissionLauncher.launch(permissionsToRequest.toTypedArray())
        } else {
          viewModel.refreshEnvironment()
        }
      }
    }

  val navigateTo: (String) -> Unit =
    remember(navController) {
      { route ->
        navController.navigate(route) {
          popUpTo(navController.graph.findStartDestination().id) { saveState = true }
          launchSingleTop = true
          restoreState = true
        }
      }
    }

  BoxWithConstraints(
    modifier =
      Modifier.fillMaxSize().pointerInput(Unit) {
        val deliberateDragPx = with(density) { com.example.guard.TouchActivityTracker.DELIBERATE_DRAG_DP.dp.toPx() }
        awaitEachGesture {
          val firstDown = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
          val startUptimeMillis = firstDown.uptimeMillis
          val initialPositions = mutableMapOf<PointerId, Offset>(firstDown.id to firstDown.position)
          var maxPointers = 1
          var maxDragPx = 0f
          var midGestureReported = false

          while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressedCount = event.changes.count { it.pressed }
            maxPointers = maxOf(maxPointers, event.changes.size, pressedCount)
            event.changes.forEach { change ->
              val startPos = initialPositions.getOrPut(change.id) { change.position }
              val distancePx = (change.position - startPos).getDistance()
              if (distancePx > maxDragPx) {
                maxDragPx = distancePx
              }
            }
            if (
              !midGestureReported &&
                maxPointers <= 2 &&
                maxDragPx >= deliberateDragPx &&
                System.currentTimeMillis() >= suppressTouchReportUntilMillis
            ) {
              midGestureReported = true
              val dragDpNow = with(density) { maxDragPx.toDp().value }
              val holdNow = (SystemClock.uptimeMillis() - startUptimeMillis).coerceAtLeast(0L)
              viewModel.reportInAppTouchGesture(
                pointerCount = maxPointers,
                dragDistanceDp = dragDpNow,
                holdDurationMillis = holdNow,
              )
            }
            if (event.changes.none { it.pressed }) {
              break
            }
          }

          if (!midGestureReported) {
            val holdMillis = (SystemClock.uptimeMillis() - startUptimeMillis).coerceAtLeast(0L)
            val dragDp = with(density) { maxDragPx.toDp().value }
            coroutineScope.launch {
              delay(60L)
              if (
                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                  System.currentTimeMillis() >= suppressTouchReportUntilMillis
              ) {
                viewModel.reportInAppTouchGesture(
                  pointerCount = maxPointers,
                  dragDistanceDp = dragDp,
                  holdDurationMillis = holdMillis,
                )
              }
            }
          }
        }
      }
  ) {
    val useNavigationRail = maxWidth >= 600.dp

    Scaffold(
      modifier = Modifier.fillMaxSize(),
      contentWindowInsets = WindowInsets.safeDrawing,
      containerColor = MaterialTheme.colorScheme.background,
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
        if (!useNavigationRail) {
          NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
            destinations.forEach { dest ->
              val selected = currentDestination?.hierarchy?.any { it.route == dest.route } == true
              NavigationBarItem(
                selected = selected,
                onClick = { navigateTo(dest.route) },
                icon = {
                  Icon(
                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                    contentDescription = dest.label,
                  )
                },
                label = { Text(dest.label) },
                modifier = Modifier.testTag(dest.testTag),
              )
            }
          }
        }
      },
    ) { innerPadding ->
      Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        if (useNavigationRail) {
          NavigationRail(
            modifier = Modifier.fillMaxHeight(),
            containerColor = MaterialTheme.colorScheme.surface,
          ) {
            destinations.forEach { dest ->
              val selected = currentDestination?.hierarchy?.any { it.route == dest.route } == true
              NavigationRailItem(
                selected = selected,
                onClick = { navigateTo(dest.route) },
                icon = {
                  Icon(
                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                    contentDescription = dest.label,
                  )
                },
                label = { Text(dest.label) },
                modifier = Modifier.testTag(dest.testTag),
              )
            }
          }
        }

        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
          Column(modifier = Modifier.widthIn(max = 720.dp).fillMaxSize()) {
            if (uiState.activeAlarm.isRinging) {
              ActiveAlarmBanner(
                activeAlarm = uiState.activeAlarm,
                onStopAlarm = {
                  suppressTouchReportUntilMillis = System.currentTimeMillis() + 600L
                  viewModel.stopActiveAlarm()
                },
                onSnoozeAlarm = {
                  suppressTouchReportUntilMillis = System.currentTimeMillis() + 600L
                  viewModel.snoozeActiveAlarm()
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
              )
            }
            NavHost(
              navController = navController,
              startDestination = GuardDestination.Dashboard.route,
              modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
              composable(GuardDestination.Dashboard.route) {
                DashboardScreen(
                  uiState = uiState,
                  onToggleGuard = { arm ->
                    if (arm && (!uiState.systemHealth.hasBluetoothConnect || !uiState.systemHealth.hasPostNotifications)) {
                      pendingArmAfterPermission = true
                      requestRuntimePermissions()
                    } else {
                      viewModel.toggleGuard(arm)
                    }
                  },
                  onStartSnooze = viewModel::startSnooze,
                  onUpdateSnoozeDuration = viewModel::setDefaultSnoozeDuration,
                  onResumeSnooze = viewModel::resumeFromSnooze,
                  onNavigateToDevices = { navigateTo(GuardDestination.Devices.route) },
                  onRequestMissingPermissions = requestRuntimePermissions,
                  onDismissBanner = viewModel::clearBannerMessage,
                )
              }
            composable(GuardDestination.Devices.route) {
              DevicesScreen(
                uiState = uiState,
                onSetWatchMode = viewModel::setWatchMode,
                onMarkWatched = viewModel::markDeviceWatched,
                onMarkIgnored = viewModel::markDeviceIgnored,
                onMarkNeutral = viewModel::markDeviceNeutral,
                onRefreshDevices = viewModel::refreshEnvironment,
                onRequestBluetoothPermission = requestRuntimePermissions,
              )
            }
            composable(GuardDestination.Rules.route) {
              RulesScreen(
                uiState = uiState,
                onSetAlertWhenUnlocked = viewModel::setAlertWhenUnlocked,
                onSetPocketDetection = viewModel::setPocketDetectionEnabled,
                onSetIdleScreenTimeout = viewModel::setIdleScreenTimeoutSeconds,
                onSetGraceDelay = viewModel::setGraceDelaySeconds,
                onSetDedupCooldown = viewModel::setDedupCooldownSeconds,
                onSetCallSuppression = viewModel::setCallSuppressionEnabled,
                onSetQuietHours = viewModel::setQuietHours,
                onSetAlarmToneMode = viewModel::setAlarmToneMode,
                onPickCustomAudio = viewModel::onCustomAudioPicked,
                onClearCustomAudio = viewModel::clearCustomAudio,
                onSetVolumeOverride = viewModel::setVolumeOverride,
                onSetVibrationEnabled = viewModel::setVibrationEnabled,
                onToggleAlarmPreview = viewModel::toggleAlarmPreview,
              )
            }
            composable(GuardDestination.About.route) { AboutScreen() }
            }
          }
        }
      }
    }
  }
}
