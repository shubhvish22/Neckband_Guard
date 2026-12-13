package com.example.ui

import android.app.KeyguardManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.PowerManager
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.bluetooth.BluetoothMonitorHelper
import com.example.bluetooth.PairedBluetoothDevice
import com.example.data.AlarmToneMode
import com.example.data.AppSettings
import com.example.data.GuardStatus
import com.example.data.SettingsRepository
import com.example.data.WatchMode
import com.example.guard.ActiveAlarmState
import com.example.guard.AlarmStateHolder
import com.example.guard.IdleWatchdogState
import com.example.guard.PendingGraceState
import com.example.guard.SuppressionReason
import com.example.service.AlarmPlayer
import com.example.service.BluetoothGuardService
import com.example.service.BluetoothGuardTileService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class SystemHealthState(
  val hasBluetoothConnect: Boolean = false,
  val hasPostNotifications: Boolean = false,
  val isBluetoothEnabled: Boolean = false,
  val isBatteryOptimizationIgnored: Boolean = false,
  val hasUsageAccess: Boolean = false,
) {
  val allCriticalReady: Boolean
    get() = hasBluetoothConnect && hasPostNotifications && isBluetoothEnabled
}

data class BluetoothGuardUiState(
  val settings: AppSettings = AppSettings(),
  val guardStatus: GuardStatus = GuardStatus.DISARMED,
  val remainingSnoozeMillis: Long = 0L,
  val isServiceRunning: Boolean = false,
  val activeAlarm: ActiveAlarmState = ActiveAlarmState(),
  val pendingGrace: PendingGraceState? = null,
  val idleWatchdog: IdleWatchdogState? = null,
  val liveStatusMessage: String = "Standing by",
  val lastSuppressionReason: SuppressionReason? = null,
  val isScreenUnlockedOn: Boolean = false,
  val isAudioActive: Boolean = false,
  val connectedDevices: Map<String, String> = emptyMap(),
  val pairedDevices: List<PairedBluetoothDevice> = emptyList(),
  val systemHealth: SystemHealthState = SystemHealthState(),
  val isPreviewPlaying: Boolean = false,
  val statusBannerMessage: String? = null,
)

class BluetoothGuardViewModel(application: Application) : AndroidViewModel(application) {

  private val appContext = application.applicationContext
  private val repository = SettingsRepository(appContext)
  private val previewPlayer = AlarmPlayer(appContext)

  private val pairedDevicesFlow = MutableStateFlow<List<PairedBluetoothDevice>>(emptyList())
  private val systemHealthFlow = MutableStateFlow(captureSystemHealth())
  private val tickerFlow = MutableStateFlow(System.currentTimeMillis())
  private val previewPlayingFlow = MutableStateFlow(false)
  private val bannerMessageFlow = MutableStateFlow<String?>(null)

  val uiState: StateFlow<BluetoothGuardUiState> =
    combine(
      repository.settingsFlow,
      AlarmStateHolder.state,
      pairedDevicesFlow,
      systemHealthFlow,
      tickerFlow,
    ) { settings, runtime, paired, health, nowMillis ->
      val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
      val km = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
      val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
      val isScreenUnlockedOn = (pm?.isInteractive == true) && (km?.isDeviceLocked == false)
      val isAudioActive = am?.isMusicActive == true

      BluetoothGuardUiState(
        settings = settings,
        guardStatus = settings.effectiveStatus(nowMillis),
        remainingSnoozeMillis = settings.remainingSnoozeMillis(nowMillis),
        isServiceRunning = runtime.isServiceRunning,
        activeAlarm = runtime.activeAlarm,
        pendingGrace = runtime.pendingGrace,
        idleWatchdog = runtime.idleWatchdog,
        liveStatusMessage = runtime.liveStatusMessage,
        lastSuppressionReason = runtime.lastSuppressionReason,
        isScreenUnlockedOn = isScreenUnlockedOn,
        isAudioActive = isAudioActive,
        connectedDevices = runtime.connectedDevices,
        pairedDevices = paired,
        systemHealth = health,
      )
    }
      .combine(previewPlayingFlow) { state, isPreview ->
        state.copy(isPreviewPlaying = isPreview)
      }
      .combine(bannerMessageFlow) { state, banner ->
        state.copy(statusBannerMessage = banner)
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = BluetoothGuardUiState(systemHealth = captureSystemHealth()),
      )

  init {
    refreshEnvironment()
    viewModelScope.launch {
      while (isActive) {
        tickerFlow.value = System.currentTimeMillis()
        delay(1000L)
      }
    }
    viewModelScope.launch {
      repository.settingsFlow.collect { settings ->
        if (settings.isGuardArmed && settings.snoozeUntilMillis > 0L) {
          if (System.currentTimeMillis() >= settings.snoozeUntilMillis) {
            repository.clearSnooze()
          }
        }
        if (settings.isGuardArmed && BluetoothMonitorHelper.canStartGuardService(appContext)) {
          if (!AlarmStateHolder.state.value.isServiceRunning) {
            BluetoothMonitorHelper.startGuardServiceIfReady(appContext)
          }
        }
        BluetoothGuardTileService.requestTileSync(appContext)
      }
    }
  }

  fun refreshEnvironment() {
    val health = captureSystemHealth()
    systemHealthFlow.value = health
    if (health.hasBluetoothConnect) {
      val initialPaired = BluetoothMonitorHelper.getPairedDevices(appContext)
      pairedDevicesFlow.value = initialPaired
      viewModelScope.launch {
        val proxyConnected = BluetoothMonitorHelper.fetchConnectedAudioDevices(appContext)
        val updatedPaired =
          BluetoothMonitorHelper.getPairedDevices(appContext, proxyConnected.keys)
        pairedDevicesFlow.value = updatedPaired
        if (AlarmStateHolder.state.value.isServiceRunning && proxyConnected.isNotEmpty()) {
          val knownConnected = AlarmStateHolder.state.value.connectedDevices.keys
          val hasUntracked = proxyConnected.keys.any { it !in knownConnected }
          proxyConnected.forEach { (addr, name) ->
            AlarmStateHolder.markDeviceConnected(addr, name)
          }
          if (hasUntracked) {
            BluetoothMonitorHelper.sendServiceAction(
              appContext,
              BluetoothGuardService.ACTION_REFRESH_STATE,
            )
          }
        }
        repository.cacheDeviceAliases(updatedPaired.associate { it.address to it.name })
      }
    } else {
      pairedDevicesFlow.value = emptyList()
    }
  }

  fun toggleGuard(arm: Boolean) {
    viewModelScope.launch {
      refreshEnvironment()
      if (arm) {
        val health = systemHealthFlow.value
        when {
          !health.hasBluetoothConnect || !health.hasPostNotifications -> {
            bannerMessageFlow.value =
              "Grant Nearby Devices and Notification permissions before arming Bluetooth Guard."
            return@launch
          }
          !health.isBluetoothEnabled -> {
            bannerMessageFlow.value = "Turn on Bluetooth before arming Bluetooth Guard."
            return@launch
          }
          else -> {
            bannerMessageFlow.value = null
            repository.setGuardArmed(true)
            BluetoothMonitorHelper.startGuardServiceIfReady(appContext)
          }
        }
      } else {
        bannerMessageFlow.value = null
        repository.setGuardArmed(false)
        BluetoothMonitorHelper.stopGuardService(appContext)
      }
      BluetoothGuardTileService.requestTileSync(appContext)
    }
  }

  fun clearBannerMessage() {
    bannerMessageFlow.value = null
  }

  fun startSnooze(durationMinutes: Int) {
    viewModelScope.launch {
      repository.startSnooze(durationMinutes)
      if (AlarmStateHolder.state.value.activeAlarm.isRinging) {
        BluetoothMonitorHelper.sendServiceAction(
          appContext,
          BluetoothGuardService.ACTION_STOP_ALARM,
        )
      }
      BluetoothGuardTileService.requestTileSync(appContext)
    }
  }

  fun setDefaultSnoozeDuration(durationMinutes: Int) {
    viewModelScope.launch { repository.setSnoozeDurationMinutes(durationMinutes) }
  }

  fun resumeFromSnooze() {
    viewModelScope.launch {
      repository.clearSnooze()
      if (BluetoothMonitorHelper.canStartGuardService(appContext)) {
        BluetoothMonitorHelper.startGuardServiceIfReady(appContext)
      }
      BluetoothGuardTileService.requestTileSync(appContext)
    }
  }

  fun stopActiveAlarm() {
    BluetoothMonitorHelper.sendServiceAction(appContext, BluetoothGuardService.ACTION_STOP_ALARM)
  }

  fun snoozeActiveAlarm() {
    BluetoothMonitorHelper.sendServiceAction(appContext, BluetoothGuardService.ACTION_SNOOZE_ALARM)
  }

  fun setWatchMode(mode: WatchMode) {
    viewModelScope.launch { repository.setWatchMode(mode) }
  }

  fun markDeviceWatched(address: String, name: String) {
    viewModelScope.launch { repository.markDeviceWatched(address, name) }
  }

  fun markDeviceIgnored(address: String, name: String) {
    viewModelScope.launch { repository.markDeviceIgnored(address, name) }
  }

  fun markDeviceNeutral(address: String, name: String) {
    viewModelScope.launch { repository.markDeviceNeutral(address, name) }
  }

  fun setAlertWhenUnlocked(enabled: Boolean) {
    viewModelScope.launch { repository.setAlertWhenUnlocked(enabled) }
  }

  fun setPocketDetectionEnabled(enabled: Boolean) {
    viewModelScope.launch { repository.setPocketDetectionEnabled(enabled) }
  }

  fun setIdleScreenTimeoutSeconds(seconds: Int) {
    viewModelScope.launch { repository.setIdleScreenTimeoutSeconds(seconds) }
  }

  fun setGraceDelaySeconds(seconds: Int) {
    viewModelScope.launch { repository.setGraceDelaySeconds(seconds) }
  }

  fun setDedupCooldownSeconds(seconds: Int) {
    viewModelScope.launch { repository.setDedupCooldownSeconds(seconds) }
  }

  fun setCallSuppressionEnabled(enabled: Boolean) {
    viewModelScope.launch { repository.setCallSuppressionEnabled(enabled) }
  }

  fun setQuietHours(enabled: Boolean, startMinutes: Int, endMinutes: Int) {
    viewModelScope.launch { repository.setQuietHours(enabled, startMinutes, endMinutes) }
  }

  fun setAlarmToneMode(mode: AlarmToneMode) {
    viewModelScope.launch { repository.setAlarmToneMode(mode) }
  }

  fun onCustomAudioPicked(uri: Uri) {
    runCatching {
      appContext.contentResolver.takePersistableUriPermission(
        uri,
        Intent.FLAG_GRANT_READ_URI_PERMISSION,
      )
    }
    val title = resolveFileName(uri) ?: "Custom Audio"
    viewModelScope.launch { repository.setCustomAudio(uri.toString(), title) }
  }

  fun clearCustomAudio() {
    viewModelScope.launch {
      repository.setCustomAudio(null, null)
      repository.setAlarmToneMode(AlarmToneMode.DEFAULT_ALARM)
    }
  }

  fun setVolumeOverride(enabled: Boolean, percent: Int) {
    viewModelScope.launch { repository.setVolumeOverride(enabled, percent) }
  }

  fun setVibrationEnabled(enabled: Boolean) {
    viewModelScope.launch { repository.setVibrationEnabled(enabled) }
  }

  fun toggleAlarmPreview() {
    if (previewPlayingFlow.value) {
      previewPlayer.stop()
      previewPlayingFlow.value = false
    } else {
      previewPlayingFlow.value = true
      previewPlayer.startAlarm(
        settings = uiState.value.settings,
        deviceName = "Neckband Headphones",
        isPreview = true,
        onPreviewFinished = { previewPlayingFlow.value = false },
      )
    }
  }

  fun reportInAppTouchGesture(
    pointerCount: Int,
    dragDistanceDp: Float,
    holdDurationMillis: Long,
  ) {
    if (!AlarmStateHolder.state.value.isServiceRunning) return
    BluetoothMonitorHelper.sendInAppTouch(
      context = appContext,
      pointerCount = pointerCount,
      dragDistanceDp = dragDistanceDp,
      holdDurationMillis = holdDurationMillis,
    )
  }

  override fun onCleared() {
    previewPlayer.release()
    super.onCleared()
  }

  private fun captureSystemHealth(): SystemHealthState {
    return SystemHealthState(
      hasBluetoothConnect = BluetoothMonitorHelper.hasBluetoothConnectPermission(appContext),
      hasPostNotifications = BluetoothMonitorHelper.hasPostNotificationsPermission(appContext),
      isBluetoothEnabled = BluetoothMonitorHelper.isBluetoothEnabled(appContext),
      isBatteryOptimizationIgnored = BluetoothMonitorHelper.isIgnoringBatteryOptimizations(appContext),
      hasUsageAccess = BluetoothMonitorHelper.hasUsageStatsPermission(appContext),
    )
  }

  private fun resolveFileName(uri: Uri): String? {
    return runCatching {
      appContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (nameIndex >= 0 && cursor.moveToFirst()) {
          cursor.getString(nameIndex)
        } else {
          null
        }
      }
    }.getOrNull()
  }
}
