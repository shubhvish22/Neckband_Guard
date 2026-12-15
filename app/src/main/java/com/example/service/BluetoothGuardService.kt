package com.example.service

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.view.Display
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import com.example.MainActivity
import com.example.R
import com.example.bluetooth.BluetoothMonitorHelper
import com.example.data.AppSettings
import com.example.data.GuardStatus
import com.example.data.SettingsRepository
import com.example.guard.ActiveAlarmState
import com.example.guard.AlarmStateHolder
import com.example.guard.AlarmTriggerReason
import com.example.guard.GuardEnvironmentState
import com.example.guard.GuardRuleEvaluator
import com.example.guard.IdleWatchdogState
import com.example.guard.PendingGraceState
import com.example.guard.SuppressionReason
import com.example.guard.TouchActivityTracker
import com.example.guard.TouchClassification
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class BluetoothGuardService : Service() {

  companion object {
    const val ACTION_START_MONITORING = "com.example.action.START_MONITORING"
    const val ACTION_STOP_ALARM = "com.example.action.STOP_ALARM"
    const val ACTION_SNOOZE_ALARM = "com.example.action.SNOOZE_ALARM"
    const val ACTION_DISARM_GUARD = "com.example.action.DISARM_GUARD"
    const val ACTION_REFRESH_STATE = "com.example.action.REFRESH_STATE"
    const val ACTION_USER_USING_PHONE = "com.example.action.USER_USING_PHONE"
    const val ACTION_REPORT_TOUCH = "com.example.action.REPORT_TOUCH"

    const val EXTRA_POINTER_COUNT = "extra_pointer_count"
    const val EXTRA_DRAG_DP = "extra_drag_dp"
    const val EXTRA_HOLD_MILLIS = "extra_hold_millis"
    const val EXTRA_EXPECTS_FOREGROUND = "extra_expects_foreground"

    const val GUARD_CHANNEL_ID = "guard_monitoring_channel"
    const val ALARM_CHANNEL_ID = "accidental_connection_alarm_channel"
    const val GUARD_NOTIFICATION_ID = 1001
    const val ALARM_NOTIFICATION_ID = 1002

    private const val ALARM_WAKELOCK_TIMEOUT_MILLIS = 60_000L
    private const val ACTIVE_UI_DISPLAY_MILLIS = 15_000L
    private const val AUDIO_PAUSE_FALLBACK_CHECK_MILLIS = 15_000L
    private const val USAGE_LOOKBACK_MILLIS = 30_000L

    private val VALID_SERVICE_ACTIONS =
      setOf(
        ACTION_START_MONITORING,
        ACTION_STOP_ALARM,
        ACTION_SNOOZE_ALARM,
        ACTION_DISARM_GUARD,
        ACTION_REFRESH_STATE,
        ACTION_USER_USING_PHONE,
        ACTION_REPORT_TOUCH,
      )

    private val ALLOWED_SYSTEM_BROADCASTS =
      setOf(
        BluetoothAdapter.ACTION_STATE_CHANGED,
        BluetoothDevice.ACTION_ACL_CONNECTED,
        BluetoothDevice.ACTION_ACL_DISCONNECTED,
        BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
        BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED,
        BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
        BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED,
        Intent.ACTION_USER_PRESENT,
        Intent.ACTION_SCREEN_ON,
        Intent.ACTION_SCREEN_OFF,
      )
  }

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val mainHandler = Handler(Looper.getMainLooper())
  private val mainExecutor = Executor { runnable -> mainHandler.post(runnable) }

  private lateinit var settingsRepository: SettingsRepository
  private lateinit var alarmPlayer: AlarmPlayer
  private lateinit var notificationManager: NotificationManager
  private lateinit var powerManager: PowerManager
  private lateinit var keyguardManager: KeyguardManager
  private lateinit var audioManager: AudioManager
  private lateinit var displayManager: DisplayManager
  private lateinit var sensorManager: SensorManager
  private var usageStatsManager: UsageStatsManager? = null

  @Volatile private var currentSettings = AppSettings()
  @Volatile private var isForegroundPromoted = false
  private var isReceiverRegistered = false
  private var isAudioCallbackRegistered = false
  private var isRecordingCallbackRegistered = false
  private var isModeListenerRegistered = false
  @Volatile private var a2dpProxy: BluetoothA2dp? = null
  @Volatile private var lastGuardNotificationKey: String? = null
  @Volatile private var a2dpBroadcastPlaying: Boolean? = null

  private var wakeLock: PowerManager.WakeLock? = null
  private var wakeLockReleaseJob: Job? = null
  private var snoozeExpiryJob: Job? = null
  private var activeAlarmWatcherJob: Job? = null
  private var syncDevicesJob: Job? = null
  private var audioSettleRecheckJob: Job? = null
  private var lastSyncedArmedFlag: Boolean? = null
  private var lastSyncedSnoozedFlag: Boolean? = null

  private val touchTracker = TouchActivityTracker()
  @Volatile private var lastPolledUsageTimestamp = 0L
  @Volatile private var lastObservedActivitySignature: String? = null

  private val pendingGraceJobs = ConcurrentHashMap<String, Job>()
  private val idleWatchdogJobs = ConcurrentHashMap<String, Job>()
  private val lastProfileEventByAddress = ConcurrentHashMap<String, Long>()
  private val lastAlarmTriggeredByAddress = ConcurrentHashMap<String, Long>()

  private val bluetoothAndScreenReceiver =
    object : BroadcastReceiver() {
      @SuppressLint("MissingPermission")
      override fun onReceive(context: Context?, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in ALLOWED_SYSTEM_BROADCASTS) return

        when (action) {
          BluetoothAdapter.ACTION_STATE_CHANGED -> {
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            if (state == BluetoothAdapter.STATE_OFF || state == BluetoothAdapter.STATE_TURNING_OFF) {
              handleBluetoothTurnedOff()
            }
          }
          BluetoothDevice.ACTION_ACL_CONNECTED -> {
            val device =
              IntentCompat.getParcelableExtra(
                intent,
                BluetoothDevice.EXTRA_DEVICE,
                BluetoothDevice::class.java,
              )
            if (device != null) {
              handleDeviceConnected(device)
            }
          }
          BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
            val device =
              IntentCompat.getParcelableExtra(
                intent,
                BluetoothDevice.EXTRA_DEVICE,
                BluetoothDevice::class.java,
              )
            if (device != null) {
              handleDeviceDisconnected(device)
            }
          }
          BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
          BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
            val state =
              intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)
            val device =
              IntentCompat.getParcelableExtra(
                intent,
                BluetoothDevice.EXTRA_DEVICE,
                BluetoothDevice::class.java,
              )
            if (device != null) {
              when (state) {
                BluetoothProfile.STATE_CONNECTED -> handleDeviceConnected(device)
                BluetoothProfile.STATE_DISCONNECTED -> handleDeviceDisconnected(device)
              }
            }
          }
          BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED -> {
            val state =
              intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothA2dp.STATE_NOT_PLAYING)
            val isPlayingNow = state == BluetoothA2dp.STATE_PLAYING
            a2dpBroadcastPlaying = isPlayingNow
            handleAudioOrCallStateChanged(
              configs = null,
              a2dpPlayingHint = isPlayingNow,
            )
          }
          BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED -> {
            handleAudioOrCallStateChanged(configs = null)
          }
          Intent.ACTION_USER_PRESENT -> handleDeviceUnlocked()
          Intent.ACTION_SCREEN_ON -> handleScreenTurnedOn()
          Intent.ACTION_SCREEN_OFF -> handleScreenTurnedOff()
        }
      }
    }

  private val audioPlaybackCallback =
    object : AudioManager.AudioPlaybackCallback() {
      override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
        handleAudioOrCallStateChanged(configs)
      }
    }

  private val audioRecordingCallback =
    object : AudioManager.AudioRecordingCallback() {
      override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
        handleAudioOrCallStateChanged(null)
      }
    }

  private val a2dpProfileListener =
    object : BluetoothProfile.ServiceListener {
      override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
        if (profile == BluetoothProfile.A2DP && proxy is BluetoothA2dp) {
          a2dpProxy = proxy
          handleAudioOrCallStateChanged(null)
        }
      }

      override fun onServiceDisconnected(profile: Int) {
        if (profile == BluetoothProfile.A2DP) {
          a2dpProxy = null
          a2dpBroadcastPlaying = null
        }
      }
    }

  private val modeChangedListener: Any? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      AudioManager.OnModeChangedListener { handleAudioOrCallStateChanged(null) }
    } else {
      null
    }

  override fun onCreate() {
    super.onCreate()
    settingsRepository = SettingsRepository(applicationContext)
    alarmPlayer = AlarmPlayer(applicationContext)
    notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
    keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
    displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
    usageStatsManager = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager

    createNotificationChannels()

    serviceScope.launch {
      settingsRepository.settingsFlow.distinctUntilChanged().collect { updated ->
        val previous = currentSettings
        currentSettings = updated
        if (!updated.isGuardArmed) {
          snoozeExpiryJob?.cancel()
          snoozeExpiryJob = null
          lastSyncedArmedFlag = false
          lastSyncedSnoozedFlag = false
          cancelAllPendingGraceAndWatchdogs()
          stopActiveAlarm()
          stopServiceCleanly()
        } else {
          val isSnoozed = updated.effectiveStatus() == GuardStatus.SNOOZED
          if (isSnoozed) {
            cancelAllPendingGraceAndWatchdogs()
            stopActiveAlarm()
            scheduleSnoozeExpiry(updated.snoozeUntilMillis)
          } else {
            snoozeExpiryJob?.cancel()
            snoozeExpiryJob = null
            val shouldSyncDevices =
              lastSyncedArmedFlag != true ||
                lastSyncedSnoozedFlag == true ||
                previous.watchMode != updated.watchMode ||
                previous.watchedAddresses != updated.watchedAddresses ||
                previous.ignoredAddresses != updated.ignoredAddresses ||
                previous.idleScreenTimeoutSeconds != updated.idleScreenTimeoutSeconds
            if (shouldSyncDevices) {
              syncDevicesJob?.cancel()
              syncDevicesJob = serviceScope.launch { syncAlreadyConnectedDevices() }
            }
          }
          lastSyncedArmedFlag = true
          lastSyncedSnoozedFlag = isSnoozed
          updateGuardNotification()
        }
        BluetoothGuardTileService.requestTileSync(applicationContext)
      }
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val action = intent?.action
    val expectsForeground = intent?.getBooleanExtra(EXTRA_EXPECTS_FOREGROUND, false) == true

    if (!BluetoothMonitorHelper.hasBluetoothConnectPermission(this)) {
      if (expectsForeground && !isForegroundPromoted) {
        BluetoothMonitorHelper.debugLog("Cannot start foreground service without BLUETOOTH_CONNECT")
      }
      stopSelf()
      return START_NOT_STICKY
    }

    if (!isForegroundPromoted) {
      val shouldSkipColdStart =
        !expectsForeground &&
          (action == ACTION_USER_USING_PHONE ||
            action == ACTION_REPORT_TOUCH ||
            action == ACTION_STOP_ALARM ||
            action == ACTION_DISARM_GUARD)
      if (shouldSkipColdStart) {
        if (action == ACTION_STOP_ALARM) {
          AlarmStateHolder.clearActiveAlarm()
        }
        stopSelf()
        return START_NOT_STICKY
      }

      val fgType =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
          0
        }

      val startedForeground =
        try {
          ServiceCompat.startForeground(
            this,
            GUARD_NOTIFICATION_ID,
            buildGuardNotification(currentSettings),
            fgType,
          )
          true
        } catch (e: SecurityException) {
          BluetoothMonitorHelper.debugLog("startForeground blocked: ${e.javaClass.simpleName}")
          false
        } catch (e: IllegalStateException) {
          BluetoothMonitorHelper.debugLog("startForeground state blocked: ${e.javaClass.simpleName}")
          false
        }

      if (!startedForeground) {
        stopSelf()
        return START_NOT_STICKY
      }
      isForegroundPromoted = true
    }

    AlarmStateHolder.setServiceRunning(true)
    registerReceiversIfNeeded()

    if (action != null && action !in VALID_SERVICE_ACTIONS) {
      BluetoothMonitorHelper.debugLog("Ignored unrecognized service action")
      return START_STICKY
    }

    when (action) {
      ACTION_STOP_ALARM -> stopActiveAlarm()
      ACTION_USER_USING_PHONE -> {
        serviceScope.launch {
          val interactive = powerManager.isInteractive
          val locked = keyguardManager.isDeviceLocked
          if (!interactive || locked) return@launch
          val covered = if (currentSettings.pocketDetectionEnabled) samplePocketCovered() else false
          if (covered) return@launch

          val now = System.currentTimeMillis()
          touchTracker.markIntentionalUse(now)
          val active = AlarmStateHolder.state.value.activeAlarm
          if (active.isRinging && !currentSettings.alertWhenUnlocked) {
            stopAlarmFromIntentionalUse(active.deviceName, active.deviceAddress)
          } else {
            AlarmStateHolder.setLiveStatusMessage("Phone in active use")
            restartIdleWatchdogsOnIntentionalTouch(now)
          }
        }
      }
      ACTION_REPORT_TOUCH -> {
        val pointerCount = intent.getIntExtra(EXTRA_POINTER_COUNT, 1).coerceIn(1, 20)
        val rawDragDp = intent.getFloatExtra(EXTRA_DRAG_DP, 0f)
        val dragDp = if (rawDragDp.isFinite()) rawDragDp.coerceIn(0f, 10_000f) else 0f
        val holdMillis = intent.getLongExtra(EXTRA_HOLD_MILLIS, 0L).coerceIn(0L, 60_000L)
        handleReportedInAppTouch(pointerCount, dragDp, holdMillis)
      }
      ACTION_SNOOZE_ALARM -> {
        serviceScope.launch {
          stopActiveAlarm()
          cancelAllPendingGraceAndWatchdogs()
          val latest = settingsRepository.getCurrentSettings()
          settingsRepository.startSnooze(latest.snoozeDurationMinutes)
        }
      }
      ACTION_DISARM_GUARD -> {
        serviceScope.launch {
          stopActiveAlarm()
          cancelAllPendingGraceAndWatchdogs()
          settingsRepository.setGuardArmed(false)
          stopServiceCleanly()
        }
      }
      ACTION_START_MONITORING,
      ACTION_REFRESH_STATE,
      null -> {
        serviceScope.launch {
          val latest = settingsRepository.getCurrentSettings()
          currentSettings = latest
          if (
            !latest.isGuardArmed ||
              !BluetoothMonitorHelper.isBluetoothEnabled(this@BluetoothGuardService)
          ) {
            stopServiceCleanly()
          } else {
            syncAlreadyConnectedDevices()
            updateGuardNotification()
          }
        }
      }
    }

    return START_STICKY
  }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onTimeout(startId: Int) {
    BluetoothMonitorHelper.debugLog("Foreground service timeout ($startId)")
    stopServiceCleanly()
  }

  override fun onTimeout(startId: Int, fgsType: Int) {
    BluetoothMonitorHelper.debugLog("Foreground service timeout ($startId, type=$fgsType)")
    stopServiceCleanly()
  }

  override fun onDestroy() {
    try {
      isForegroundPromoted = false
      snoozeExpiryJob?.cancel()
      snoozeExpiryJob = null
      activeAlarmWatcherJob?.cancel()
      activeAlarmWatcherJob = null
      wakeLockReleaseJob?.cancel()
      wakeLockReleaseJob = null
      syncDevicesJob?.cancel()
      syncDevicesJob = null
      audioSettleRecheckJob?.cancel()
      audioSettleRecheckJob = null
      cancelAllPendingGraceAndWatchdogs()
      unregisterReceiversSafely()
      alarmPlayer.release()
      runCatching { notificationManager.cancel(ALARM_NOTIFICATION_ID) }
      AlarmStateHolder.setServiceRunning(false)
      serviceScope.cancel()
      BluetoothGuardTileService.requestTileSync(applicationContext)
    } finally {
      releaseWakeLockSafely()
      super.onDestroy()
    }
  }

  private fun createNotificationChannels() {
    val guardChannel =
      NotificationChannel(
        GUARD_CHANNEL_ID,
        getString(R.string.notification_channel_guard_name),
        NotificationManager.IMPORTANCE_LOW,
      )
        .apply {
          description = getString(R.string.notification_channel_guard_desc)
          setShowBadge(false)
        }

    val alarmChannel =
      NotificationChannel(
        ALARM_CHANNEL_ID,
        getString(R.string.notification_channel_alarm_name),
        NotificationManager.IMPORTANCE_HIGH,
      )
        .apply {
          description = getString(R.string.notification_channel_alarm_desc)
          enableVibration(true)
          setSound(null, null)
          lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

    notificationManager.createNotificationChannel(guardChannel)
    notificationManager.createNotificationChannel(alarmChannel)
  }

  private fun registerReceiversIfNeeded() {
    if (!isReceiverRegistered) {
      val filter =
        IntentFilter().apply {
          addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
          addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
          addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
          addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
          addAction(BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED)
          addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
          addAction(BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED)
          addAction(Intent.ACTION_USER_PRESENT)
          addAction(Intent.ACTION_SCREEN_ON)
          addAction(Intent.ACTION_SCREEN_OFF)
        }
      try {
        registerReceiver(bluetoothAndScreenReceiver, filter)
        isReceiverRegistered = true
      } catch (e: SecurityException) {
        BluetoothMonitorHelper.debugLog("Receiver registration failed: ${e.javaClass.simpleName}")
      }
    }

    if (!isAudioCallbackRegistered) {
      runCatching {
        audioManager.registerAudioPlaybackCallback(audioPlaybackCallback, mainHandler)
        isAudioCallbackRegistered = true
      }
    }

    if (!isRecordingCallbackRegistered) {
      runCatching {
        audioManager.registerAudioRecordingCallback(audioRecordingCallback, mainHandler)
        isRecordingCallbackRegistered = true
      }
    }

    if (!isModeListenerRegistered && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      val listener = modeChangedListener as? AudioManager.OnModeChangedListener
      if (listener != null) {
        runCatching {
          audioManager.addOnModeChangedListener(mainExecutor, listener)
          isModeListenerRegistered = true
        }
      }
    }

    if (a2dpProxy == null && BluetoothMonitorHelper.hasBluetoothConnectPermission(this)) {
      runCatching {
        BluetoothMonitorHelper.getBluetoothAdapter(this)
          ?.getProfileProxy(applicationContext, a2dpProfileListener, BluetoothProfile.A2DP)
      }
    }
  }

  private fun unregisterReceiversSafely() {
    if (isReceiverRegistered) {
      runCatching { unregisterReceiver(bluetoothAndScreenReceiver) }
      isReceiverRegistered = false
    }
    if (isAudioCallbackRegistered) {
      runCatching { audioManager.unregisterAudioPlaybackCallback(audioPlaybackCallback) }
      isAudioCallbackRegistered = false
    }
    if (isRecordingCallbackRegistered) {
      runCatching { audioManager.unregisterAudioRecordingCallback(audioRecordingCallback) }
      isRecordingCallbackRegistered = false
    }
    if (isModeListenerRegistered && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      val listener = modeChangedListener as? AudioManager.OnModeChangedListener
      if (listener != null) {
        runCatching { audioManager.removeOnModeChangedListener(listener) }
      }
      isModeListenerRegistered = false
    }
    val proxy = a2dpProxy
    a2dpProxy = null
    if (proxy != null) {
      runCatching {
        BluetoothMonitorHelper.getBluetoothAdapter(this)
          ?.closeProfileProxy(BluetoothProfile.A2DP, proxy)
      }
    }
  }

  @SuppressLint("MissingPermission")
  private fun handleDeviceConnected(device: BluetoothDevice) {
    val address =
      try {
        device.address?.uppercase()?.takeIf { it.isNotBlank() }
      } catch (_: SecurityException) {
        null
      } ?: return
    val deviceName =
      if (BluetoothMonitorHelper.hasBluetoothConnectPermission(this)) {
        try {
          device.name?.takeIf { it.isNotBlank() }
        } catch (_: SecurityException) {
          null
        }
      } else {
        null
      } ?: currentSettings.deviceAliases[address] ?: address

    AlarmStateHolder.markDeviceConnected(address, deviceName)
    updateGuardNotification()

    val now = System.currentTimeMillis()
    val cooldownMillis = currentSettings.dedupCooldownSeconds * 1000L
    val prevEventAt = lastProfileEventByAddress[address]
    if (
      pendingGraceJobs.containsKey(address) ||
        (prevEventAt != null && cooldownMillis > 0L && (now - prevEventAt) < cooldownMillis)
    ) {
      AlarmStateHolder.setLastSuppressionReason(SuppressionReason.WITHIN_DEDUP_COOLDOWN)
      return
    }
    lastProfileEventByAddress[address] = now

    val graceSeconds = currentSettings.graceDelaySeconds
    launchPendingGraceJob(address, deviceName, graceSeconds, isScreenIdle = false)
  }

  private fun launchPendingGraceJob(
    address: String,
    deviceName: String,
    graceSeconds: Int,
    isScreenIdle: Boolean,
  ) {
    pendingGraceJobs.remove(address)?.cancel()
    lateinit var job: Job
    job =
      serviceScope.launch {
        var result = SuppressionReason.NONE
        try {
          val now = System.currentTimeMillis()
          val preCheck =
            GuardRuleEvaluator.evaluateConnection(
              deviceAddress = address,
              settings = currentSettings,
              env = captureEnvironment(now, isScreenIdle = isScreenIdle),
              isAlarmCurrentlyRinging = AlarmStateHolder.state.value.activeAlarm.isRinging,
              lastTriggeredAtMillis = lastAlarmTriggeredByAddress[address],
              isStillConnected = AlarmStateHolder.state.value.connectedDevices.containsKey(address),
            )

          if (preCheck != SuppressionReason.NONE) {
            result = preCheck
            AlarmStateHolder.setLastSuppressionReason(
              preCheck,
              suppressionSummary(preCheck, deviceName),
            )
            return@launch
          }

          result = runGraceAndTrigger(address, deviceName, graceSeconds, isScreenIdle = isScreenIdle)
        } finally {
          pendingGraceJobs.remove(address, job)
          if (AlarmStateHolder.state.value.pendingGrace?.deviceAddress == address) {
            AlarmStateHolder.setPendingGrace(null)
          }
          if (
            isActive &&
              result == SuppressionReason.PHONE_IN_ACTIVE_USE &&
              AlarmStateHolder.state.value.connectedDevices.containsKey(address) &&
              currentSettings.effectiveStatus() == GuardStatus.ARMED
          ) {
            startIdleScreenWatchdog(address, deviceName)
          }
        }
      }
    pendingGraceJobs[address] = job
  }

  private suspend fun runGraceAndTrigger(
    address: String,
    deviceName: String,
    graceSeconds: Int,
    isScreenIdle: Boolean,
  ): SuppressionReason {
    if (graceSeconds > 0) {
      val endsAt = System.currentTimeMillis() + graceSeconds * 1000L
      AlarmStateHolder.setPendingGrace(
        PendingGraceState(
          deviceName = deviceName,
          deviceAddress = address,
          remainingSeconds = graceSeconds,
          endsAtMillis = endsAt,
        )
      )

      // Zero heavy loops: sleep cleanly across graceSeconds (only checks once per second when screen-idle grace is active).
      val checkStepMillis = 1000L
      var remainingMillis = graceSeconds * 1000L
      while (remainingMillis > 0L) {
        val slice = minOf(checkStepMillis, remainingMillis)
        delay(slice)
        remainingMillis = (endsAt - System.currentTimeMillis()).coerceAtLeast(0L)
        if (isScreenIdle) {
          val covered =
            if (currentSettings.pocketDetectionEnabled) samplePocketCovered() else false
          pollSystemUsageEvents(covered)
          if (
            isAnyNonAlarmAudioPlaying() ||
              (!covered && touchTracker.hasRecentIntentionalUse(System.currentTimeMillis(), 10_000L))
          ) {
            AlarmStateHolder.setLastSuppressionReason(
              SuppressionReason.PHONE_IN_ACTIVE_USE,
              "You are using your phone — no alarm needed ($deviceName)",
            )
            AlarmStateHolder.setPendingGrace(null)
            return SuppressionReason.PHONE_IN_ACTIVE_USE
          }
        }
        val midReason =
          GuardRuleEvaluator.evaluateConnection(
            deviceAddress = address,
            settings = currentSettings,
            env = captureEnvironment(isScreenIdle = isScreenIdle),
            isAlarmCurrentlyRinging = AlarmStateHolder.state.value.activeAlarm.isRinging,
            lastTriggeredAtMillis = lastAlarmTriggeredByAddress[address],
            isStillConnected = AlarmStateHolder.state.value.connectedDevices.containsKey(address),
          )
        if (midReason != SuppressionReason.NONE) {
          AlarmStateHolder.setLastSuppressionReason(
            midReason,
            suppressionSummary(midReason, deviceName),
          )
          AlarmStateHolder.setPendingGrace(null)
          return midReason
        }
      }
    }

    val postNow = System.currentTimeMillis()
    val postEnv = captureEnvironment(postNow, isScreenIdle = isScreenIdle)
    val postReason =
      GuardRuleEvaluator.evaluateConnection(
        deviceAddress = address,
        settings = currentSettings,
        env = postEnv,
        isAlarmCurrentlyRinging = AlarmStateHolder.state.value.activeAlarm.isRinging,
        lastTriggeredAtMillis = lastAlarmTriggeredByAddress[address],
        isStillConnected = AlarmStateHolder.state.value.connectedDevices.containsKey(address),
      )

    return if (postReason == SuppressionReason.NONE) {
      val reason = determineAlarmTriggerReason(postEnv, isScreenIdle = isScreenIdle)
      triggerAlarm(deviceName, address, postNow, triggerReason = reason)
      SuppressionReason.NONE
    } else {
      AlarmStateHolder.setLastSuppressionReason(
        postReason,
        suppressionSummary(postReason, deviceName),
      )
      AlarmStateHolder.setPendingGrace(null)
      postReason
    }
  }

  private fun startIdleScreenWatchdog(address: String, deviceName: String) {
    val timeoutSeconds = currentSettings.idleScreenTimeoutSeconds
    if (timeoutSeconds <= 0) {
      AlarmStateHolder.setLiveStatusMessage(
        "Phone in use — sleep timer is turned off ($deviceName)"
      )
      return
    }
    if (idleWatchdogJobs.containsKey(address)) return

    lateinit var watchdogJob: Job
    watchdogJob =
      serviceScope.launch {
        try {
          val coveredAtStart =
            if (currentSettings.pocketDetectionEnabled && !isScreenCurrentlyInactive()) {
              samplePocketCovered()
            } else {
              false
            }
          pollSystemUsageEvents(coveredAtStart)

          val startNow = System.currentTimeMillis()
          val initialTargetMillis = currentSettings.idleScreenTimeoutSeconds * 1000L
          val recentValidTouch =
            if (touchTracker.hasRecentIntentionalUse(startNow, windowMillis = initialTargetMillis)) {
              touchTracker.lastIntentionalUseTimestamp().takeIf { it in 1L..startNow }
            } else {
              null
            }
          var cycleStartMillis = recentValidTouch ?: startNow

          while (
            isActive &&
              AlarmStateHolder.state.value.connectedDevices.containsKey(address) &&
              currentSettings.effectiveStatus() == GuardStatus.ARMED &&
              currentSettings.idleScreenTimeoutSeconds > 0
          ) {
            if (isScreenCurrentlyInactive()) {
              AlarmStateHolder.setIdleWatchdog(null)
              launchPendingGraceJob(
                address,
                deviceName,
                currentSettings.graceDelaySeconds,
                isScreenIdle = false,
              )
              return@launch
            }

            if (isAnyNonAlarmAudioPlaying() || isCallAudioModeActive()) {
              AlarmStateHolder.setAudioOrCallActive(true)
              val existingWatchdog = AlarmStateHolder.state.value.idleWatchdog
              if (
                existingWatchdog == null ||
                  existingWatchdog.deviceAddress != address ||
                  !existingWatchdog.isPausedByAudioOrCall
              ) {
                AlarmStateHolder.setIdleWatchdog(
                  IdleWatchdogState(
                    deviceName = deviceName,
                    deviceAddress = address,
                    idleSeconds = 0,
                    targetSeconds = currentSettings.idleScreenTimeoutSeconds,
                    startedAtMillis = System.currentTimeMillis(),
                    isPausedByAudioOrCall = true,
                  )
                )
                updateGuardNotification()
              }
              // AudioPlaybackCallback / A2DP broadcasts wake us immediately on pause; keep only a slow 15s fallback with zero sensor reads.
              delay(AUDIO_PAUSE_FALLBACK_CHECK_MILLIS)
              cycleStartMillis = System.currentTimeMillis()
              continue
            }
            AlarmStateHolder.setAudioOrCallActive(false)

            val targetSeconds = currentSettings.idleScreenTimeoutSeconds
            val targetMillis = targetSeconds * 1000L
            val now = System.currentTimeMillis()
            val hasUsageAccess =
              BluetoothMonitorHelper.hasUsageStatsPermission(this@BluetoothGuardService)
            val appInForeground = AlarmStateHolder.state.value.isAppInForeground

            if (!hasUsageAccess && !appInForeground) {
              // Android does not expose touches in other apps without Usage Access; pause sleep timer instead of false-ringing while the user uses their phone.
              AlarmStateHolder.setIdleWatchdog(
                IdleWatchdogState(
                  deviceName = deviceName,
                  deviceAddress = address,
                  idleSeconds = 0,
                  targetSeconds = targetSeconds,
                  startedAtMillis = now,
                  isScreenTouched = true,
                  needsUsageAccessForOtherApps = true,
                )
              )
              updateGuardNotification()
              return@launch
            }

            val latestTouch = touchTracker.lastIntentionalUseTimestamp()
            if (latestTouch > cycleStartMillis && latestTouch <= now) {
              cycleStartMillis = latestTouch
            }

            val activeWindowMillis =
              minOf(ACTIVE_UI_DISPLAY_MILLIS, (targetMillis / 2L).coerceAtLeast(3_000L))
            val recentTouch =
              touchTracker.hasRecentIntentionalUse(now, windowMillis = activeWindowMillis)
            val accidentalRecent =
              (now - AlarmStateHolder.state.value.lastAccidentalTouchIgnoredMillis) < 2_500L

            AlarmStateHolder.setIdleWatchdog(
              IdleWatchdogState(
                deviceName = deviceName,
                deviceAddress = address,
                idleSeconds = ((now - cycleStartMillis) / 1000L).toInt().coerceIn(0, targetSeconds),
                targetSeconds = targetSeconds,
                startedAtMillis = cycleStartMillis,
                isScreenTouched = recentTouch,
                accidentalTouchIgnored = accidentalRecent,
              )
            )
            updateGuardNotification()

            val remainingMillis = (cycleStartMillis + targetMillis) - now
            if (remainingMillis > 0L) {
              // Sleep directly for the remaining timeout instead of waking every few seconds; UsageStats retains touch/switch timestamps across the full window.
              delay(remainingMillis.coerceAtLeast(500L))
            }

            if (!isActive || !AlarmStateHolder.state.value.connectedDevices.containsKey(address)) {
              break
            }
            if (AlarmStateHolder.state.value.activeAlarm.isRinging || pendingGraceJobs.containsKey(address)) {
              continue
            }
            if (isAnyNonAlarmAudioPlaying() || isCallAudioModeActive()) {
              AlarmStateHolder.setAudioOrCallActive(true)
              AlarmStateHolder.setIdleWatchdog(
                IdleWatchdogState(
                  deviceName = deviceName,
                  deviceAddress = address,
                  idleSeconds = 0,
                  targetSeconds = currentSettings.idleScreenTimeoutSeconds,
                  startedAtMillis = System.currentTimeMillis(),
                  isPausedByAudioOrCall = true,
                )
              )
              updateGuardNotification()
              cycleStartMillis = System.currentTimeMillis()
              continue
            }

            if (isScreenCurrentlyInactive()) {
              AlarmStateHolder.setIdleWatchdog(null)
              launchPendingGraceJob(
                address,
                deviceName,
                currentSettings.graceDelaySeconds,
                isScreenIdle = false,
              )
              return@launch
            }

            val hasUsageAccessAfterWait =
              BluetoothMonitorHelper.hasUsageStatsPermission(this@BluetoothGuardService)
            val appInForegroundAfterWait = AlarmStateHolder.state.value.isAppInForeground
            if (!hasUsageAccessAfterWait && !appInForegroundAfterWait) {
              AlarmStateHolder.setIdleWatchdog(
                IdleWatchdogState(
                  deviceName = deviceName,
                  deviceAddress = address,
                  idleSeconds = 0,
                  targetSeconds = currentSettings.idleScreenTimeoutSeconds,
                  startedAtMillis = System.currentTimeMillis(),
                  isScreenTouched = true,
                  needsUsageAccessForOtherApps = true,
                )
              )
              updateGuardNotification()
              return@launch
            }

            pollSystemUsageEvents(isPocketCovered = false)
            val afterPollNow = System.currentTimeMillis()
            val lastTouchAt = touchTracker.lastIntentionalUseTimestamp()
            if (lastTouchAt > cycleStartMillis && (afterPollNow - lastTouchAt) < targetMillis) {
              cycleStartMillis = lastTouchAt
              continue
            }

            if ((afterPollNow - cycleStartMillis) < targetMillis) {
              continue
            }

            // Sample proximity only once at timeout expiry after confirming no recent touches.
            val pocketCoveredAtExpiry =
              if (currentSettings.pocketDetectionEnabled) samplePocketCovered() else false
            if (pocketCoveredAtExpiry) {
              AlarmStateHolder.setIdleWatchdog(null)
              launchPendingGraceJob(
                address,
                deviceName,
                currentSettings.graceDelaySeconds,
                isScreenIdle = false,
              )
              return@launch
            }

            // Timeout elapsed with zero intentional touch or audio -> escalate to grace + alarm.
            AlarmStateHolder.setIdleWatchdog(null)
            launchPendingGraceJob(
              address,
              deviceName,
              currentSettings.graceDelaySeconds,
              isScreenIdle = true,
            )
            return@launch
          }
        } finally {
          val removedOwnJob = idleWatchdogJobs.remove(address, watchdogJob)
          if (removedOwnJob) {
            val currentWatchdog = AlarmStateHolder.state.value.idleWatchdog
            if (
              currentWatchdog?.deviceAddress == address &&
                !currentWatchdog.isPausedByAudioOrCall &&
                !currentWatchdog.needsUsageAccessForOtherApps
            ) {
              AlarmStateHolder.setIdleWatchdog(null)
            }
          }
        }
      }

    idleWatchdogJobs[address] = watchdogJob
  }

  private fun isScreenCurrentlyInactive(): Boolean {
    val interactive = powerManager.isInteractive
    val locked = keyguardManager.isDeviceLocked
    val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
    val displayOn = display == null || display.state == Display.STATE_ON
    return !interactive || locked || !displayOn
  }

  private fun restartIdleWatchdogsOnIntentionalTouch(nowMillis: Long) {
    if (currentSettings.effectiveStatus() != GuardStatus.ARMED) return
    if (currentSettings.idleScreenTimeoutSeconds <= 0) return
    if (AlarmStateHolder.state.value.activeAlarm.isRinging) return

    val watchedConnected =
      AlarmStateHolder.state.value.connectedDevices.filter { (address, _) ->
        GuardRuleEvaluator.isDeviceWatched(address, currentSettings) &&
          !pendingGraceJobs.containsKey(address)
      }
    if (watchedConnected.isNotEmpty()) {
      AlarmStateHolder.setLiveStatusMessage("Phone in active use")
    }
    val currentWatchdog = AlarmStateHolder.state.value.idleWatchdog
    watchedConnected.forEach { (address, name) ->
      if (idleWatchdogJobs.containsKey(address) && currentWatchdog?.isPausedByAudioOrCall != true) {
        // Avoid tearing down and recreating the watchdog job on every touch; update UI timestamp smoothly.
        if (
          currentWatchdog == null ||
            currentWatchdog.deviceAddress != address ||
            !currentWatchdog.isScreenTouched ||
            (nowMillis - currentWatchdog.startedAtMillis) >= 1_000L
        ) {
          AlarmStateHolder.setIdleWatchdog(
            IdleWatchdogState(
              deviceName = name,
              deviceAddress = address,
              idleSeconds = 0,
              targetSeconds = currentSettings.idleScreenTimeoutSeconds,
              startedAtMillis = nowMillis,
              isScreenTouched = true,
            )
          )
        }
      } else {
        idleWatchdogJobs.remove(address)?.cancel()
        AlarmStateHolder.setIdleWatchdog(
          IdleWatchdogState(
            deviceName = name,
            deviceAddress = address,
            idleSeconds = 0,
            targetSeconds = currentSettings.idleScreenTimeoutSeconds,
            startedAtMillis = nowMillis,
            isScreenTouched = true,
          )
        )
        startIdleScreenWatchdog(address, name)
      }
    }
  }

  private fun handleAudioOrCallStateChanged(
    configs: List<AudioPlaybackConfiguration>?,
    a2dpPlayingHint: Boolean? = null,
    fromSettleCheck: Boolean = false,
  ) {
    if (!AlarmStateHolder.state.value.isServiceRunning) return
    val active = AlarmStateHolder.state.value.activeAlarm
    val selfTtsSpeaking = active.isRinging && alarmPlayer.isTtsSpeakingOrRecent()
    val audioActive =
      if (selfTtsSpeaking) {
        false
      } else if (a2dpPlayingHint == true) {
        true
      } else {
        isAnyNonAlarmAudioPlaying(checkA2dpProxy = (a2dpPlayingHint != false))
      }
    val callActive = isCallAudioModeActive()
    val wasAudioOrCallActive = AlarmStateHolder.state.value.isAudioOrCallActive
    if (!selfTtsSpeaking) {
      AlarmStateHolder.setAudioOrCallActive(audioActive || callActive)
    }

    if (
      active.isRinging &&
        !currentSettings.alertWhenUnlocked &&
        (audioActive || (currentSettings.callSuppressionEnabled && callActive))
    ) {
      stopAlarmFromIntentionalUse(active.deviceName, active.deviceAddress)
      return
    }

    if (currentSettings.effectiveStatus() != GuardStatus.ARMED) return

    if (audioActive || callActive) {
      if (!fromSettleCheck && !callActive && (audioActive || wasAudioOrCallActive)) {
        scheduleAudioSettleRecheck()
      }
      if (pendingGraceJobs.isNotEmpty()) {
        pendingGraceJobs.values.forEach { it.cancel() }
        pendingGraceJobs.clear()
        AlarmStateHolder.setPendingGrace(null)
        AlarmStateHolder.setLastSuppressionReason(
          if (callActive) SuppressionReason.CALL_IN_PROGRESS else SuppressionReason.AUDIO_PLAYING,
          if (callActive) "Stayed quiet: you are on a call" else "Stayed quiet: audio is playing",
        )
      }
      AlarmStateHolder.state.value.connectedDevices.forEach { (address, name) ->
        if (GuardRuleEvaluator.isDeviceWatched(address, currentSettings)) {
          AlarmStateHolder.setIdleWatchdog(
            IdleWatchdogState(
              deviceName = name,
              deviceAddress = address,
              idleSeconds = 0,
              targetSeconds = currentSettings.idleScreenTimeoutSeconds,
              startedAtMillis = System.currentTimeMillis(),
              isPausedByAudioOrCall = true,
            )
          )
          if (
            powerManager.isInteractive &&
              !keyguardManager.isDeviceLocked &&
              !pendingGraceJobs.containsKey(address) &&
              !idleWatchdogJobs.containsKey(address)
          ) {
            startIdleScreenWatchdog(address, name)
          }
        }
      }
      updateGuardNotification()
    } else {
      audioSettleRecheckJob?.cancel()
      audioSettleRecheckJob = null
      val wasPaused = AlarmStateHolder.state.value.idleWatchdog?.isPausedByAudioOrCall == true
      if (wasPaused) {
        AlarmStateHolder.setIdleWatchdog(null)
      }
      if (powerManager.isInteractive && !keyguardManager.isDeviceLocked) {
        AlarmStateHolder.state.value.connectedDevices.forEach { (address, name) ->
          if (
            GuardRuleEvaluator.isDeviceWatched(address, currentSettings) &&
              !pendingGraceJobs.containsKey(address)
          ) {
            if (wasPaused || !idleWatchdogJobs.containsKey(address)) {
              idleWatchdogJobs.remove(address)?.cancel()
              startIdleScreenWatchdog(address, name)
            }
          }
        }
      }
      updateGuardNotification()
    }
  }

  private fun scheduleAudioSettleRecheck() {
    audioSettleRecheckJob?.cancel()
    audioSettleRecheckJob =
      serviceScope.launch {
        delay(700L)
        if (!isActive || !AlarmStateHolder.state.value.isServiceRunning) return@launch
        handleAudioOrCallStateChanged(configs = null, fromSettleCheck = true)
        if (!AlarmStateHolder.state.value.isAudioOrCallActive) return@launch
        delay(1_500L)
        if (!isActive || !AlarmStateHolder.state.value.isServiceRunning) return@launch
        handleAudioOrCallStateChanged(configs = null, fromSettleCheck = true)
        if (!AlarmStateHolder.state.value.isAudioOrCallActive) return@launch
        delay(2_500L)
        if (!isActive || !AlarmStateHolder.state.value.isServiceRunning) return@launch
        handleAudioOrCallStateChanged(configs = null, fromSettleCheck = true)
      }
  }

  private fun handleDeviceDisconnected(device: BluetoothDevice) {
    val address =
      try {
        device.address?.uppercase()?.takeIf { it.isNotBlank() }
      } catch (_: SecurityException) {
        null
      } ?: return
    AlarmStateHolder.markDeviceDisconnected(address)
    if (AlarmStateHolder.state.value.connectedDevices.isEmpty()) {
      a2dpBroadcastPlaying = null
      AlarmStateHolder.setAudioOrCallActive(
        isAnyNonAlarmAudioPlaying(checkA2dpProxy = false) || isCallAudioModeActive()
      )
    }

    idleWatchdogJobs.remove(address)?.cancel()
    pendingGraceJobs.remove(address)?.let { job ->
      job.cancel()
      AlarmStateHolder.setPendingGrace(null)
      AlarmStateHolder.setLastSuppressionReason(SuppressionReason.DISCONNECTED_BEFORE_GRACE)
    }

    val active = AlarmStateHolder.state.value.activeAlarm
    if (active.isRinging && active.deviceAddress.equals(address, ignoreCase = true)) {
      stopActiveAlarm()
    }
    updateGuardNotification()
  }

  private fun handleBluetoothTurnedOff() {
    cancelAllPendingGraceAndWatchdogs()
    stopActiveAlarm()
    AlarmStateHolder.setLastSuppressionReason(SuppressionReason.BLUETOOTH_OFF)
    stopServiceCleanly()
  }

  private fun handleDeviceUnlocked() {
    if (currentSettings.alertWhenUnlocked) return
    serviceScope.launch {
      var covered =
        if (currentSettings.pocketDetectionEnabled) {
          samplePocketCovered()
        } else {
          false
        }
      if (covered && AlarmStateHolder.state.value.activeAlarm.isRinging) {
        delay(350L)
        covered = samplePocketCovered()
      }
      if (covered) return@launch
      touchTracker.markIntentionalUse(System.currentTimeMillis())
      if (pendingGraceJobs.isNotEmpty()) {
        pendingGraceJobs.values.forEach { it.cancel() }
        pendingGraceJobs.clear()
        AlarmStateHolder.setPendingGrace(null)
        AlarmStateHolder.setLastSuppressionReason(
          SuppressionReason.PHONE_IN_ACTIVE_USE,
          "Phone unlocked — alarm did not ring",
        )
      }
      val active = AlarmStateHolder.state.value.activeAlarm
      if (active.isRinging) {
        stopAlarmFromIntentionalUse(active.deviceName, active.deviceAddress)
        return@launch
      }
      if (currentSettings.effectiveStatus() == GuardStatus.ARMED) {
        AlarmStateHolder.state.value.connectedDevices.forEach { (address, name) ->
          if (
            GuardRuleEvaluator.isDeviceWatched(address, currentSettings) &&
              !pendingGraceJobs.containsKey(address) &&
              !idleWatchdogJobs.containsKey(address)
          ) {
            startIdleScreenWatchdog(address, name)
          }
        }
      }
    }
  }

  private fun handleScreenTurnedOn() {
    if (currentSettings.alertWhenUnlocked) return
    val active = AlarmStateHolder.state.value.activeAlarm
    if (!active.isRinging) return

    serviceScope.launch {
      delay(400L)
      val currentActive = AlarmStateHolder.state.value.activeAlarm
      if (!currentActive.isRinging || currentSettings.alertWhenUnlocked) return@launch
      val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
      val isDisplayOn = display == null || display.state == Display.STATE_ON
      val covered =
        if (currentSettings.pocketDetectionEnabled) {
          samplePocketCovered()
        } else {
          false
        }
      if (
        GuardRuleEvaluator.shouldAutoStopActiveAlarm(
          alertWhenUnlocked = currentSettings.alertWhenUnlocked,
          callSuppressionEnabled = currentSettings.callSuppressionEnabled,
          pocketDetectionEnabled = currentSettings.pocketDetectionEnabled,
          triggeredBySleepIdle = false,
          isInteractive = powerManager.isInteractive,
          isDeviceLocked = keyguardManager.isDeviceLocked,
          isDisplayOn = isDisplayOn,
          isPocketCovered = covered,
          isMusicActive = isAnyNonAlarmAudioPlaying(),
          isCallActive = isCallAudioModeActive(),
          explicitUnlockOrWakeEvent = true,
        )
      ) {
        stopAlarmFromIntentionalUse(currentActive.deviceName, currentActive.deviceAddress)
      }
    }
  }

  private fun handleScreenTurnedOff() {
    if (currentSettings.effectiveStatus() != GuardStatus.ARMED) return
    if (AlarmStateHolder.state.value.activeAlarm.isRinging) return
    val connected = AlarmStateHolder.state.value.connectedDevices
    if (connected.isEmpty()) return

    if (
      isAnyNonAlarmAudioPlaying() ||
        (currentSettings.callSuppressionEnabled && isCallAudioModeActive())
    ) {
      AlarmStateHolder.setAudioOrCallActive(true)
      updateGuardNotification()
      return
    }

    if (currentSettings.alertWhenUnlocked) return
    connected.forEach { (address, name) ->
      if (
        GuardRuleEvaluator.isDeviceWatched(address, currentSettings) &&
          !pendingGraceJobs.containsKey(address)
      ) {
        idleWatchdogJobs.remove(address)?.cancel()
        AlarmStateHolder.setIdleWatchdog(null)
        launchPendingGraceJob(address, name, currentSettings.graceDelaySeconds, isScreenIdle = false)
      }
    }
  }

  private suspend fun syncAlreadyConnectedDevices() {
    val proxyConnected = BluetoothMonitorHelper.fetchConnectedAudioDevices(this)
    val pairedConnected =
      withContext(Dispatchers.IO) {
        BluetoothMonitorHelper.getPairedDevices(this@BluetoothGuardService, proxyConnected.keys)
          .filter { it.isConnected }
      }
    if (pairedConnected.isEmpty() && proxyConnected.isEmpty()) return

    val merged = linkedMapOf<String, String>()
    proxyConnected.forEach { (addr, name) -> merged[addr] = name }
    pairedConnected.forEach { device -> merged[device.address] = device.name }

    val audioOrCallNow = isAnyNonAlarmAudioPlaying() || isCallAudioModeActive()
    AlarmStateHolder.setAudioOrCallActive(audioOrCallNow)

    merged.forEach { (address, name) ->
      AlarmStateHolder.markDeviceConnected(address, name)
      if (
        GuardRuleEvaluator.isDeviceWatched(address, currentSettings) &&
          currentSettings.effectiveStatus() == GuardStatus.ARMED &&
          !pendingGraceJobs.containsKey(address) &&
          !idleWatchdogJobs.containsKey(address)
      ) {
        startIdleScreenWatchdog(address, name)
      }
    }
    updateGuardNotification()
  }

  private fun suppressionSummary(reason: SuppressionReason, deviceName: String): String {
    return when (reason) {
      SuppressionReason.PHONE_IN_ACTIVE_USE ->
        "You are using your phone — sleep timer watching ($deviceName)"
      SuppressionReason.AUDIO_PLAYING -> "Stayed quiet: audio is playing ($deviceName)"
      SuppressionReason.CALL_IN_PROGRESS -> "Stayed quiet: you are on a call ($deviceName)"
      SuppressionReason.INSIDE_QUIET_HOURS -> "Stayed quiet: Quiet Hours are on ($deviceName)"
      SuppressionReason.DEVICE_IGNORED -> "Trusted device — never rings ($deviceName)"
      SuppressionReason.DEVICE_NOT_WATCHED -> "Device not selected ($deviceName)"
      SuppressionReason.GUARD_SNOOZED -> "Stayed quiet: alerts are paused ($deviceName)"
      SuppressionReason.GUARD_DISARMED -> "Protection is turned off"
      SuppressionReason.DISCONNECTED_BEFORE_GRACE ->
        "Disconnected quickly before ringing ($deviceName)"
      SuppressionReason.WITHIN_DEDUP_COOLDOWN -> "Skipped extra signal ($deviceName)"
      SuppressionReason.BLUETOOTH_OFF -> "Bluetooth is turned off"
      SuppressionReason.MISSING_PERMISSIONS -> "Permissions needed"
      SuppressionReason.ALREADY_RINGING -> "Alarm is already ringing"
      SuppressionReason.NONE -> "Alarm rang ($deviceName)"
    }
  }

  private fun determineAlarmTriggerReason(
    env: GuardEnvironmentState,
    isScreenIdle: Boolean,
  ): AlarmTriggerReason {
    return when {
      env.isPocketCovered -> AlarmTriggerReason.POCKET_OR_COVERED
      !env.isDisplayOn || !env.isInteractive -> AlarmTriggerReason.SCREEN_OFF
      env.isDeviceLocked -> AlarmTriggerReason.PHONE_LOCKED
      isScreenIdle -> AlarmTriggerReason.UNLOCKED_IDLE_NO_AUDIO
      else -> AlarmTriggerReason.CONNECTED_WHILE_UNLOCKED
    }
  }

  private fun triggerAlarm(
    deviceName: String,
    deviceAddress: String,
    nowMillis: Long,
    triggerReason: AlarmTriggerReason = AlarmTriggerReason.PHONE_LOCKED,
  ) {
    lastAlarmTriggeredByAddress[deviceAddress] = nowMillis
    AlarmStateHolder.setLastSuppressionReason(SuppressionReason.NONE)
    AlarmStateHolder.setActiveAlarm(
      ActiveAlarmState(
        isRinging = true,
        deviceName = deviceName,
        deviceAddress = deviceAddress,
        triggeredAtMillis = nowMillis,
        triggerReason = triggerReason,
      )
    )
    serviceScope.launch {
      settingsRepository.recordAlarmEvent(deviceName, deviceAddress, nowMillis)
    }

    // Only hold a short timeout-bounded WakeLock while an active alarm is firing.
    acquireWakeLockSafely(ALARM_WAKELOCK_TIMEOUT_MILLIS)
    try {
      alarmPlayer.startAlarm(
        settings = currentSettings,
        deviceName = deviceName,
        triggerReason = triggerReason,
      )
      if (BluetoothMonitorHelper.hasPostNotificationsPermission(this)) {
        runCatching {
          notificationManager.notify(
            ALARM_NOTIFICATION_ID,
            buildAlarmNotification(deviceName, nowMillis, triggerReason),
          )
        }
      }
      if (!currentSettings.alertWhenUnlocked) {
        startActiveAlarmUsageWatcher(
          deviceName = deviceName,
          deviceAddress = deviceAddress,
          triggeredBySleepIdle = (triggerReason == AlarmTriggerReason.UNLOCKED_IDLE_NO_AUDIO),
        )
      } else {
        scheduleWakeLockAutoRelease(ALARM_WAKELOCK_TIMEOUT_MILLIS)
      }
    } catch (e: Exception) {
      releaseWakeLockSafely()
      BluetoothMonitorHelper.debugLog("Alarm start failed: ${e.javaClass.simpleName}")
    }
  }

  private fun scheduleWakeLockAutoRelease(timeoutMillis: Long) {
    wakeLockReleaseJob?.cancel()
    wakeLockReleaseJob =
      serviceScope.launch {
        try {
          delay(timeoutMillis)
        } finally {
          releaseWakeLockSafely()
        }
      }
  }

  private fun startActiveAlarmUsageWatcher(
    deviceName: String,
    deviceAddress: String,
    triggeredBySleepIdle: Boolean,
  ) {
    activeAlarmWatcherJob?.cancel()
    touchTracker.reset()
    lastPolledUsageTimestamp = System.currentTimeMillis()
    activeAlarmWatcherJob =
      serviceScope.launch {
        try {
          val startedAt = System.currentTimeMillis()
          while (isActive && AlarmStateHolder.state.value.activeAlarm.isRinging) {
            delay(600L)
            if (!AlarmStateHolder.state.value.activeAlarm.isRinging) break
            if ((System.currentTimeMillis() - startedAt) >= ALARM_WAKELOCK_TIMEOUT_MILLIS) {
              releaseWakeLockSafely()
            }
            if (currentSettings.alertWhenUnlocked) continue

            val isInteractive = powerManager.isInteractive
            val isLocked = keyguardManager.isDeviceLocked
            val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            val isDisplayOn = display == null || display.state == Display.STATE_ON
            val isUncoveredCheckNeeded =
              isInteractive && !isLocked && isDisplayOn && currentSettings.pocketDetectionEnabled
            val isPocketCovered = if (isUncoveredCheckNeeded) samplePocketCovered() else false

            if (isInteractive && !isLocked && isDisplayOn) {
              pollSystemUsageEvents(isPocketCovered = isPocketCovered, isAlarmRinging = true)
            }

            val hasIntentionalTouch =
              !isPocketCovered && touchTracker.lastIntentionalUseTimestamp() >= startedAt

            val musicActive =
              if (alarmPlayer.isTtsSpeakingOrRecent()) false else isAnyNonAlarmAudioPlaying()

            if (
              GuardRuleEvaluator.shouldAutoStopActiveAlarm(
                alertWhenUnlocked = currentSettings.alertWhenUnlocked,
                callSuppressionEnabled = currentSettings.callSuppressionEnabled,
                pocketDetectionEnabled = currentSettings.pocketDetectionEnabled,
                triggeredBySleepIdle = triggeredBySleepIdle,
                isInteractive = isInteractive,
                isDeviceLocked = isLocked,
                isDisplayOn = isDisplayOn,
                isPocketCovered = isPocketCovered,
                isMusicActive = musicActive,
                isCallActive = isCallAudioModeActive(),
                hasIntentionalScreenInteraction = hasIntentionalTouch,
              )
            ) {
              stopAlarmFromIntentionalUse(deviceName, deviceAddress)
              break
            }
          }
        } finally {
          releaseWakeLockSafely()
        }
      }
  }

  private fun handleReportedInAppTouch(pointerCount: Int, dragDp: Float, holdMillis: Long) {
    serviceScope.launch {
      val covered = if (currentSettings.pocketDetectionEnabled) samplePocketCovered() else false
      val now = System.currentTimeMillis()
      val active = AlarmStateHolder.state.value.activeAlarm
      val unlockedNow = powerManager.isInteractive && !keyguardManager.isDeviceLocked
      val classification =
        touchTracker.recordTouchEvent(
          nowMillis = now,
          isPocketCovered = covered,
          pointerCount = pointerCount,
          dragDistanceDp = dragDp,
          holdDurationMillis = holdMillis,
          allowSingleTap = unlockedNow && !currentSettings.alertWhenUnlocked,
        )
      when (classification) {
        TouchClassification.IGNORED_COVERED -> {
          AlarmStateHolder.recordAccidentalTouchIgnored("Pocket touch ignored")
        }
        TouchClassification.ACCIDENTAL_SINGLE_TAP -> {
          AlarmStateHolder.recordAccidentalTouchIgnored("Quick accidental tap ignored")
        }
        TouchClassification.INTENTIONAL_SCREEN_USE -> {
          if (
            active.isRinging &&
              !currentSettings.alertWhenUnlocked &&
              powerManager.isInteractive &&
              !keyguardManager.isDeviceLocked
          ) {
            stopAlarmFromIntentionalUse(active.deviceName, active.deviceAddress)
          } else {
            AlarmStateHolder.setLiveStatusMessage("Phone in active use")
            restartIdleWatchdogsOnIntentionalTouch(now)
          }
        }
      }
    }
  }

  private suspend fun pollSystemUsageEvents(
    isPocketCovered: Boolean,
    isAlarmRinging: Boolean = false,
  ) {
    if (!BluetoothMonitorHelper.hasUsageStatsPermission(this)) return
    val mgr = usageStatsManager ?: return
    val now = System.currentTimeMillis()
    val startFrom =
      if (lastPolledUsageTimestamp <= 0L) {
        (now - USAGE_LOOKBACK_MILLIS).coerceAtLeast(1L)
      } else {
        lastPolledUsageTimestamp
      }
    if (now <= startFrom) return

    withContext(Dispatchers.IO) {
      val events = runCatching { mgr.queryEvents(startFrom, now) }.getOrNull() ?: return@withContext
      val event = UsageEvents.Event()
      var newestTs = startFrom
      val unlockedAndInteractive = powerManager.isInteractive && !keyguardManager.isDeviceLocked
      runCatching {
        while (events.hasNextEvent()) {
          events.getNextEvent(event)
          if (event.timeStamp <= startFrom) continue
          if (event.timeStamp > newestTs) {
            newestTs = event.timeStamp
          }
          val pkg = event.packageName
          when (event.eventType) {
            UsageEvents.Event.ACTIVITY_RESUMED -> {
              val sig = if (pkg != null) "$pkg/${event.className ?: ""}" else null
              if (isAlarmRinging || (pkg != null && pkg != packageName)) {
                val isSwitch = isAlarmRinging || (sig != lastObservedActivitySignature)
                if (sig != null) {
                  lastObservedActivitySignature = sig
                }
                touchTracker.recordSystemUsageEvent(
                  nowMillis = event.timeStamp,
                  isPocketCovered = isPocketCovered,
                  isAppSwitch = isSwitch,
                  isUnlockEvent = false,
                )
              } else if (sig != null) {
                lastObservedActivitySignature = sig
              }
            }
            UsageEvents.Event.ACTIVITY_PAUSED -> {
              if (!isPocketCovered && unlockedAndInteractive) {
                touchTracker.recordSystemUsageEvent(
                  nowMillis = event.timeStamp,
                  isPocketCovered = false,
                  isAppSwitch = false,
                  isUnlockEvent = false,
                  treatInteractionAsIntentional = true,
                )
              }
            }
            UsageEvents.Event.KEYGUARD_HIDDEN -> {
              touchTracker.recordSystemUsageEvent(
                nowMillis = event.timeStamp,
                isPocketCovered = isPocketCovered,
                isAppSwitch = false,
                isUnlockEvent = true,
              )
            }
            UsageEvents.Event.SHORTCUT_INVOCATION -> {
              touchTracker.recordSystemUsageEvent(
                nowMillis = event.timeStamp,
                isPocketCovered = isPocketCovered,
                isAppSwitch = true,
                isUnlockEvent = false,
              )
            }
            UsageEvents.Event.SCREEN_INTERACTIVE -> {
              if (unlockedAndInteractive) {
                touchTracker.recordSystemUsageEvent(
                  nowMillis = event.timeStamp,
                  isPocketCovered = isPocketCovered,
                  isAppSwitch = false,
                  isUnlockEvent = true,
                )
              }
            }
            UsageEvents.Event.USER_INTERACTION -> {
              if (unlockedAndInteractive) {
                val res =
                  touchTracker.recordSystemUsageEvent(
                    nowMillis = event.timeStamp,
                    isPocketCovered = isPocketCovered,
                    isAppSwitch = false,
                    isUnlockEvent = false,
                    treatInteractionAsIntentional = !isPocketCovered,
                  )
                if (
                  res == TouchClassification.ACCIDENTAL_SINGLE_TAP &&
                    !touchTracker.hasRecentIntentionalUse(event.timeStamp)
                ) {
                  AlarmStateHolder.recordAccidentalTouchIgnored("Quick accidental tap ignored")
                }
              }
            }
          }
        }
      }

      if (unlockedAndInteractive && !isPocketCovered && touchTracker.lastIntentionalUseTimestamp() <= startFrom) {
        val stats =
          runCatching {
            mgr.queryUsageStats(
              UsageStatsManager.INTERVAL_DAILY,
              (now - 120_000L).coerceAtLeast(1L),
              now,
            )
          }.getOrNull().orEmpty()
        var newestStatTs = 0L
        for (stat in stats) {
          val pkg = stat.packageName
          val lastUsed = stat.lastTimeUsed
          if (pkg != packageName && lastUsed > startFrom && lastUsed <= now && lastUsed > newestStatTs) {
            newestStatTs = lastUsed
          }
        }
        if (newestStatTs > 0L) {
          touchTracker.markIntentionalUse(newestStatTs)
          if (newestStatTs > newestTs) {
            newestTs = newestStatTs
          }
        }
      }
      lastPolledUsageTimestamp = newestTs
    }
  }

  private fun stopAlarmFromIntentionalUse(deviceName: String, deviceAddress: String) {
    stopActiveAlarm("Alarm stopped — you started using your phone ($deviceName)")
    AlarmStateHolder.setLastSuppressionReason(
      SuppressionReason.PHONE_IN_ACTIVE_USE,
      "Stopped: you used your phone ($deviceName)",
    )
    if (
      currentSettings.effectiveStatus() == GuardStatus.ARMED &&
        AlarmStateHolder.state.value.connectedDevices.containsKey(deviceAddress) &&
        GuardRuleEvaluator.isDeviceWatched(deviceAddress, currentSettings) &&
        !pendingGraceJobs.containsKey(deviceAddress) &&
        !idleWatchdogJobs.containsKey(deviceAddress)
    ) {
      startIdleScreenWatchdog(deviceAddress, deviceName)
    }
  }

  private fun stopActiveAlarm(statusMessage: String = "Alarm stopped — still watching") {
    try {
      activeAlarmWatcherJob?.cancel()
      activeAlarmWatcherJob = null
      wakeLockReleaseJob?.cancel()
      wakeLockReleaseJob = null
      alarmPlayer.stop()
      runCatching { notificationManager.cancel(ALARM_NOTIFICATION_ID) }
      AlarmStateHolder.clearActiveAlarm(statusMessage)
      updateGuardNotification()
    } finally {
      releaseWakeLockSafely()
    }
  }

  @SuppressLint("MissingPermission")
  private fun isA2dpStreamingAudio(): Boolean {
    if (!BluetoothMonitorHelper.hasBluetoothConnectPermission(this)) return false
    val proxy = a2dpProxy ?: return false
    return runCatching {
      proxy.connectedDevices.any { device -> proxy.isA2dpPlaying(device) }
    }.getOrDefault(false)
  }

  private fun isAnyNonAlarmAudioPlaying(checkA2dpProxy: Boolean = true): Boolean {
    if (audioManager.isMusicActive) return true
    if (
      runCatching { audioManager.activeRecordingConfigurations.isNotEmpty() }.getOrDefault(false)
    ) {
      return true
    }
    return checkA2dpProxy &&
      a2dpBroadcastPlaying != false &&
      !AlarmStateHolder.state.value.activeAlarm.isRinging &&
      !alarmPlayer.isTtsSpeakingOrRecent() &&
      isA2dpStreamingAudio()
  }

  private fun isCallAudioModeActive(): Boolean {
    val audioMode = audioManager.mode
    if (
      audioMode == AudioManager.MODE_IN_CALL ||
        audioMode == AudioManager.MODE_IN_COMMUNICATION ||
        audioMode == AudioManager.MODE_RINGTONE
    ) {
      return true
    }
    return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
      audioMode == AudioManager.MODE_CALL_SCREENING
  }

  private fun cancelAllPendingGraceAndWatchdogs() {
    idleWatchdogJobs.values.forEach { it.cancel() }
    idleWatchdogJobs.clear()
    pendingGraceJobs.values.forEach { it.cancel() }
    pendingGraceJobs.clear()
    AlarmStateHolder.setPendingGrace(null)
    AlarmStateHolder.setIdleWatchdog(null)
  }

  private suspend fun captureEnvironment(
    nowMillis: Long = System.currentTimeMillis(),
    isScreenIdle: Boolean = false,
  ): GuardEnvironmentState =
    coroutineScope {
      val isAudio = isAnyNonAlarmAudioPlaying()
      val isCall = isCallAudioModeActive()
      val isInteractive = powerManager.isInteractive
      val isLocked = keyguardManager.isDeviceLocked
      val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
      val isDisplayOn = display == null || display.state == Display.STATE_ON
      val isPocketCovered =
        if (
          isInteractive &&
            !isLocked &&
            isDisplayOn &&
            currentSettings.pocketDetectionEnabled &&
            !currentSettings.alertWhenUnlocked
        ) {
          samplePocketCovered()
        } else {
          false
        }

      GuardEnvironmentState(
        isInteractive = isInteractive,
        isDeviceLocked = isLocked,
        isDisplayOn = isDisplayOn,
        isPocketCovered = isPocketCovered,
        isScreenIdle = isScreenIdle,
        isAudioPlaying = isAudio,
        isCallActive = isCall,
        isBluetoothEnabled = BluetoothMonitorHelper.isBluetoothEnabled(this@BluetoothGuardService),
        hasRequiredPermissions =
          BluetoothMonitorHelper.hasAllGuardPermissions(this@BluetoothGuardService),
        nowMillis = nowMillis,
        localMinutesOfDay = GuardEnvironmentState.currentLocalMinutesOfDay(nowMillis),
      )
    }

  private suspend fun samplePocketCovered(): Boolean {
    val proximitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY) ?: return false
    return withTimeoutOrNull(350L) {
      suspendCancellableCoroutine { cont ->
        val listener =
          object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
              runCatching { sensorManager.unregisterListener(this) }
              val distance = event.values.firstOrNull() ?: proximitySensor.maximumRange
              if (cont.isActive) {
                cont.resume(distance < proximitySensor.maximumRange)
              }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
          }
        val registered =
          try {
            sensorManager.registerListener(
              listener,
              proximitySensor,
              SensorManager.SENSOR_DELAY_FASTEST,
            )
          } catch (_: SecurityException) {
            false
          } catch (_: Exception) {
            false
          }
        if (!registered) {
          if (cont.isActive) cont.resume(false)
        } else {
          cont.invokeOnCancellation { runCatching { sensorManager.unregisterListener(listener) } }
        }
      }
    } ?: false
  }

  private fun updateGuardNotification() {
    if (!BluetoothMonitorHelper.hasPostNotificationsPermission(this)) return
    val runtime = AlarmStateHolder.state.value
    val status = currentSettings.effectiveStatus()
    val watchdog = runtime.idleWatchdog
    val activeAudio = runtime.isAudioOrCallActive || watchdog?.isPausedByAudioOrCall == true
    val key =
      "$status|${watchdog?.deviceName}|$activeAudio|${watchdog?.isScreenTouched}|${watchdog?.needsUsageAccessForOtherApps}|${watchdog?.targetSeconds}|${runtime.connectedDevices.size}"
    if (key == lastGuardNotificationKey) return
    lastGuardNotificationKey = key
    runCatching {
      notificationManager.notify(GUARD_NOTIFICATION_ID, buildGuardNotification(currentSettings))
    }
  }

  private fun buildGuardNotification(settings: AppSettings): Notification {
    val openIntent =
      PendingIntent.getActivity(
        this,
        10,
        Intent(this, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val disarmIntent =
      PendingIntent.getService(
        this,
        11,
        Intent(this, BluetoothGuardService::class.java).apply { action = ACTION_DISARM_GUARD },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val snoozeIntent =
      PendingIntent.getService(
        this,
        12,
        Intent(this, BluetoothGuardService::class.java).apply { action = ACTION_SNOOZE_ALARM },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val runtime = AlarmStateHolder.state.value
    val status = settings.effectiveStatus()
    val title =
      when (status) {
        GuardStatus.ARMED -> "Bluetooth Guard Is On"
        GuardStatus.SNOOZED -> "Bluetooth Guard Is Paused"
        GuardStatus.DISARMED -> "Bluetooth Guard Is Off"
      }
    val text =
      when (status) {
        GuardStatus.ARMED -> {
          val watchdog = runtime.idleWatchdog
          when {
            (watchdog != null && watchdog.isPausedByAudioOrCall) ||
              (runtime.isAudioOrCallActive && runtime.connectedDevices.isNotEmpty()) -> {
              val name =
                watchdog?.deviceName
                  ?: runtime.connectedDevices.values.firstOrNull()
                  ?: "Bluetooth"
              "$name: Sound or call playing — sleep alarm paused"
            }
            watchdog != null && watchdog.needsUsageAccessForOtherApps ->
              "${watchdog.deviceName}: Allow 'Use While in Other Apps' for sleep timer outside app"
            watchdog != null && watchdog.isScreenTouched ->
              "${watchdog.deviceName}: Phone in use — sleep timer ready (${watchdog.targetSeconds}s)"
            watchdog != null ->
              "${watchdog.deviceName}: Watching if screen sits unused (${watchdog.targetSeconds}s)"
            runtime.connectedDevices.isNotEmpty() ->
              "${runtime.connectedDevices.size} connected • Watching"
            else ->
              "Watching ${if (settings.watchMode.name == "ALL_PAIRED") "all paired devices" else "${settings.watchedAddresses.size} device(s)"}"
          }
        }
        GuardStatus.SNOOZED -> {
          val mins = (settings.remainingSnoozeMillis() / 60_000L).coerceAtLeast(1L)
          "Alerts paused for about $mins min"
        }
        GuardStatus.DISARMED -> "Protection paused"
      }

    return NotificationCompat.Builder(this, GUARD_CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_tile_shield)
      .setContentTitle(title)
      .setContentText(text)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(openIntent)
      .addAction(0, getString(R.string.action_snooze), snoozeIntent)
      .addAction(0, getString(R.string.action_disarm), disarmIntent)
      .build()
  }

  private fun buildAlarmNotification(
    deviceName: String,
    timestampMillis: Long,
    triggerReason: AlarmTriggerReason = AlarmTriggerReason.PHONE_LOCKED,
  ): Notification {
    val openIntent =
      PendingIntent.getActivity(
        this,
        20,
        Intent(this, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val stopIntent =
      PendingIntent.getService(
        this,
        21,
        Intent(this, BluetoothGuardService::class.java).apply { action = ACTION_STOP_ALARM },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val snoozeIntent =
      PendingIntent.getService(
        this,
        22,
        Intent(this, BluetoothGuardService::class.java).apply { action = ACTION_SNOOZE_ALARM },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val timeLabel = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(timestampMillis))
    val summary = triggerReason.shortSummary(deviceName)

    return NotificationCompat.Builder(this, ALARM_CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_tile_shield)
      .setContentTitle("Bluetooth Alert • $deviceName")
      .setContentText(summary)
      .setStyle(
        NotificationCompat.BigTextStyle()
          .bigText("$summary ($timeLabel). Tap Stop Alarm or Snooze to silence.")
      )
      .setPriority(NotificationCompat.PRIORITY_MAX)
      .setCategory(NotificationCompat.CATEGORY_ALARM)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setOngoing(true)
      .setAutoCancel(false)
      .setContentIntent(openIntent)
      .addAction(0, getString(R.string.action_stop_alarm), stopIntent)
      .addAction(0, getString(R.string.action_snooze), snoozeIntent)
      .build()
  }

  private fun acquireWakeLockSafely(timeoutMillis: Long) {
    runCatching {
      if (wakeLock == null) {
        wakeLock =
          powerManager
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BluetoothGuard:AlarmWakeLock")
            .apply { setReferenceCounted(false) }
      }
      wakeLock?.acquire(timeoutMillis.coerceIn(1_000L, ALARM_WAKELOCK_TIMEOUT_MILLIS))
    }
  }

  private fun releaseWakeLockSafely() {
    runCatching {
      if (wakeLock?.isHeld == true) {
        wakeLock?.release()
      }
    }
  }

  private fun scheduleSnoozeExpiry(snoozeUntilMillis: Long) {
    snoozeExpiryJob?.cancel()
    val delayMillis = (snoozeUntilMillis - System.currentTimeMillis()).coerceAtLeast(0L)
    snoozeExpiryJob =
      serviceScope.launch {
        if (delayMillis > 0L) {
          delay(delayMillis)
        }
        settingsRepository.clearSnooze()
      }
  }

  private fun stopServiceCleanly() {
    isForegroundPromoted = false
    audioSettleRecheckJob?.cancel()
    audioSettleRecheckJob = null
    syncDevicesJob?.cancel()
    syncDevicesJob = null
    runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
    stopSelf()
  }
}
