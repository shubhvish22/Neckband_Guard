package com.example.ui

import android.app.Application
import android.app.KeyguardManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioRecordingConfiguration
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.OpenableColumns
import androidx.compose.runtime.Immutable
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
import com.example.guard.AlarmTriggerReason
import com.example.guard.IdleWatchdogState
import com.example.guard.PendingGraceState
import com.example.guard.SuppressionReason
import com.example.service.AlarmPlayer
import com.example.service.BluetoothGuardService
import com.example.service.BluetoothGuardTileService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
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

@Immutable
data class BluetoothGuardUiState(
  val settings: AppSettings = AppSettings(),
  val guardStatus: GuardStatus = GuardStatus.DISARMED,
  val remainingSnoozeMillis: Long = 0L,
  val isServiceRunning: Boolean = false,
  val activeAlarm: ActiveAlarmState = ActiveAlarmState(),
  val pendingGrace: PendingGraceState? = null,
  val idleWatchdog: IdleWatchdogState? = null,
  val liveStatusMessage: String = "Ready",
  val lastSuppressionReason: SuppressionReason? = null,
  val isScreenUnlockedOn: Boolean = false,
  val isAudioActive: Boolean = false,
  val connectedDevices: Map<String, String> = emptyMap(),
  val pairedDevices: List<PairedBluetoothDevice> = emptyList(),
  val systemHealth: SystemHealthState = SystemHealthState(),
  val isPreviewPlaying: Boolean = false,
  val lastAccidentalTouchIgnoredMillis: Long = 0L,
  val statusBannerMessage: String? = null,
)

class BluetoothGuardViewModel(application: Application) : AndroidViewModel(application) {

  private val appContext = application.applicationContext
  private val repository = SettingsRepository(appContext)
  private val previewPlayer by lazy { AlarmPlayer(appContext) }

  private val powerManager by lazy {
    appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
  }
  private val keyguardManager by lazy {
    appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
  }
  private val audioManager by lazy {
    appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
  }

  private val pairedDevicesFlow = MutableStateFlow<List<PairedBluetoothDevice>>(emptyList())
  private val systemHealthFlow = MutableStateFlow(SystemHealthState())
  private val previewPlayingFlow = MutableStateFlow(false)
  private val audioPlayingFlow = MutableStateFlow(false)
  private val bannerMessageFlow = MutableStateFlow<String?>(null)

  private val mainHandler = Handler(Looper.getMainLooper())
  private var audioSettleJob: Job? = null
  private val vmAudioPlaybackCallback =
    object : AudioManager.AudioPlaybackCallback() {
      override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
        refreshAudioPlayingWithSettle()
      }
    }
  private val vmAudioRecordingCallback =
    object : AudioManager.AudioRecordingCallback() {
      override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
        refreshAudioPlayingWithSettle()
      }
    }

  val uiState: StateFlow<BluetoothGuardUiState> =
    combine(
        repository.settingsFlow,
        AlarmStateHolder.state,
        pairedDevicesFlow,
        systemHealthFlow,
        previewPlayingFlow,
      ) { settings, runtime, paired, health, isPreview ->
        val nowMillis = System.currentTimeMillis()
        val isScreenUnlockedOn =
          (powerManager?.isInteractive == true) && (keyguardManager?.isDeviceLocked == false)
        val isAudioActive =
          if (runtime.isServiceRunning) runtime.isAudioOrCallActive else isDeviceAudioPlayingNow()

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
          isPreviewPlaying = isPreview,
          lastAccidentalTouchIgnoredMillis = runtime.lastAccidentalTouchIgnoredMillis,
        )
      }
      .combine(audioPlayingFlow) { state, polledAudio ->
        if (state.isServiceRunning) state else state.copy(isAudioActive = polledAudio)
      }
      .combine(bannerMessageFlow) { state, banner ->
        state.copy(statusBannerMessage = banner)
      }
      .flowOn(Dispatchers.Default)
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = BluetoothGuardUiState(),
      )

  init {
    runCatching {
      audioManager?.registerAudioPlaybackCallback(vmAudioPlaybackCallback, mainHandler)
      audioManager?.registerAudioRecordingCallback(vmAudioRecordingCallback, mainHandler)
    }
    refreshEnvironment()
    viewModelScope.launch(Dispatchers.IO) {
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
    viewModelScope.launch(Dispatchers.IO) {
      val health = captureSystemHealth()
      systemHealthFlow.value = health
      audioPlayingFlow.value = isDeviceAudioPlayingNow()
      if (health.hasBluetoothConnect) {
        val initialPaired = BluetoothMonitorHelper.getPairedDevices(appContext)
        pairedDevicesFlow.value = initialPaired
        val proxyConnected = BluetoothMonitorHelper.fetchConnectedAudioDevices(appContext)
        val updatedPaired =
          BluetoothMonitorHelper.getPairedDevices(appContext, proxyConnected.keys)
        pairedDevicesFlow.value = updatedPaired
        if (AlarmStateHolder.state.value.isServiceRunning && proxyConnected.isNotEmpty()) {
          val runtimeNow = AlarmStateHolder.state.value
          val knownConnected = runtimeNow.connectedDevices.keys
          val hasUntracked = proxyConnected.keys.any { it !in knownConnected }
          proxyConnected.forEach { (addr, name) ->
            AlarmStateHolder.markDeviceConnected(addr, name)
          }
          if (
            hasUntracked ||
              runtimeNow.idleWatchdog == null ||
              runtimeNow.idleWatchdog.needsUsageAccessForOtherApps
          ) {
            BluetoothMonitorHelper.sendServiceAction(
              appContext,
              BluetoothGuardService.ACTION_REFRESH_STATE,
            )
          }
        }
        repository.cacheDeviceAliases(updatedPaired.associate { it.address to it.name })
      } else {
        pairedDevicesFlow.value = emptyList()
      }
    }
  }

  fun toggleGuard(arm: Boolean) {
    viewModelScope.launch {
      val health = withContext(Dispatchers.IO) { captureSystemHealth() }
      systemHealthFlow.value = health
      if (arm) {
        when {
          !health.hasBluetoothConnect || !health.hasPostNotifications -> {
            bannerMessageFlow.value =
              "Please allow Nearby Devices and Notification permissions first."
            return@launch
          }
          !health.isBluetoothEnabled -> {
            bannerMessageFlow.value = "Please turn on Bluetooth first."
            return@launch
          }
          else -> {
            bannerMessageFlow.value = null
            repository.setGuardArmed(true)
            BluetoothMonitorHelper.startGuardServiceIfReady(appContext)
            refreshEnvironment()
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
      if (withContext(Dispatchers.IO) { BluetoothMonitorHelper.canStartGuardService(appContext) }) {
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
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) {
      bannerMessageFlow.value = "Please choose an audio file saved on your phone."
      return
    }
    viewModelScope.launch(Dispatchers.IO) {
      runCatching {
        appContext.contentResolver.takePersistableUriPermission(
          uri,
          Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
      }
      val title = resolveFileName(uri) ?: "My Audio"
      repository.setCustomAudio(uri.toString(), title)
    }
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
        triggerReason = AlarmTriggerReason.UNLOCKED_IDLE_NO_AUDIO,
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

  fun reportUserUsingPhone() {
    val runtime = AlarmStateHolder.state.value
    if (!runtime.isServiceRunning && !runtime.activeAlarm.isRinging) return
    BluetoothMonitorHelper.sendServiceAction(
      appContext,
      BluetoothGuardService.ACTION_USER_USING_PHONE,
    )
  }

  override fun onCleared() {
    audioSettleJob?.cancel()
    runCatching { audioManager?.unregisterAudioPlaybackCallback(vmAudioPlaybackCallback) }
    runCatching { audioManager?.unregisterAudioRecordingCallback(vmAudioRecordingCallback) }
    previewPlayer.release()
    super.onCleared()
  }

  private fun refreshAudioPlayingWithSettle() {
    if (AlarmStateHolder.state.value.isServiceRunning) {
      audioSettleJob?.cancel()
      audioSettleJob = null
      return
    }
    val activeNow = isDeviceAudioPlayingNow()
    audioPlayingFlow.value = activeNow
    if (activeNow) {
      audioSettleJob?.cancel()
      audioSettleJob =
        viewModelScope.launch(Dispatchers.Default) {
          delay(1_200L)
          val first = isDeviceAudioPlayingNow()
          audioPlayingFlow.value = first
          if (!first) return@launch
          delay(2_300L)
          audioPlayingFlow.value = isDeviceAudioPlayingNow()
        }
    } else {
      audioSettleJob?.cancel()
      audioSettleJob = null
    }
  }

  private fun isDeviceAudioPlayingNow(): Boolean {
    val manager = audioManager ?: return false
    if (manager.isMusicActive) return true
    if (runCatching { manager.activeRecordingConfigurations.isNotEmpty() }.getOrDefault(false)) {
      return true
    }
    val mode = manager.mode
    return mode == AudioManager.MODE_IN_CALL ||
      mode == AudioManager.MODE_IN_COMMUNICATION ||
      mode == AudioManager.MODE_RINGTONE
  }

  private fun captureSystemHealth(): SystemHealthState {
    return SystemHealthState(
      hasBluetoothConnect = BluetoothMonitorHelper.hasBluetoothConnectPermission(appContext),
      hasPostNotifications = BluetoothMonitorHelper.hasPostNotificationsPermission(appContext),
      isBluetoothEnabled = BluetoothMonitorHelper.isBluetoothEnabled(appContext),
      isBatteryOptimizationIgnored =
        BluetoothMonitorHelper.isIgnoringBatteryOptimizations(appContext),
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
