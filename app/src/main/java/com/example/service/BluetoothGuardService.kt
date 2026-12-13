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
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.view.Display
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.example.MainActivity
import com.example.R
import com.example.bluetooth.BluetoothMonitorHelper
import com.example.data.AppSettings
import com.example.data.GuardStatus
import com.example.data.SettingsRepository
import com.example.guard.ActiveAlarmState
import com.example.guard.AlarmStateHolder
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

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

    const val GUARD_CHANNEL_ID = "guard_monitoring_channel"
    const val ALARM_CHANNEL_ID = "accidental_connection_alarm_channel"
    const val GUARD_NOTIFICATION_ID = 1001
    const val ALARM_NOTIFICATION_ID = 1002
  }

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  private lateinit var settingsRepository: SettingsRepository
  private lateinit var alarmPlayer: AlarmPlayer
  private lateinit var notificationManager: NotificationManager
  private lateinit var powerManager: PowerManager
  private lateinit var keyguardManager: KeyguardManager
  private lateinit var audioManager: AudioManager
  private lateinit var displayManager: DisplayManager
  private lateinit var sensorManager: SensorManager
  private var usageStatsManager: UsageStatsManager? = null

  private var currentSettings = AppSettings()
  private var isReceiverRegistered = false
  private var wakeLock: PowerManager.WakeLock? = null
  private var snoozeExpiryJob: Job? = null
  private var activeAlarmWatcherJob: Job? = null

  private val touchTracker = TouchActivityTracker()
  private var lastPolledUsageTimestamp = 0L
  private var lastObservedForegroundPackage: String? = null

  private val pendingGraceJobs = ConcurrentHashMap<String, Job>()
  private val idleWatchdogJobs = ConcurrentHashMap<String, Job>()
  private val lastProfileEventByAddress = ConcurrentHashMap<String, Long>()
  private val lastAlarmTriggeredByAddress = ConcurrentHashMap<String, Long>()

  private val bluetoothAndScreenReceiver =
    object : BroadcastReceiver() {
      @SuppressLint("MissingPermission")
      override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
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
          Intent.ACTION_USER_PRESENT -> {
            handleDeviceUnlocked()
          }
          Intent.ACTION_SCREEN_ON -> {
            handleScreenTurnedOn()
          }
          Intent.ACTION_SCREEN_OFF -> {
            handleScreenTurnedOff()
          }
        }
      }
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
        currentSettings = updated
        if (!updated.isGuardArmed) {
          snoozeExpiryJob?.cancel()
          snoozeExpiryJob = null
          cancelAllPendingGrace()
          stopActiveAlarm()
          stopServiceCleanly()
        } else {
          if (updated.effectiveStatus() == GuardStatus.SNOOZED) {
            cancelAllPendingGrace()
            stopActiveAlarm()
            scheduleSnoozeExpiry(updated.snoozeUntilMillis)
          } else {
            snoozeExpiryJob?.cancel()
            snoozeExpiryJob = null
            serviceScope.launch { syncAlreadyConnectedDevices() }
          }
          updateGuardNotification()
        }
        BluetoothGuardTileService.requestTileSync(applicationContext)
      }
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (!BluetoothMonitorHelper.hasBluetoothConnectPermission(this)) {
      stopSelf()
      return START_NOT_STICKY
    }

    val fgType =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
      } else {
        0
      }

    try {
      ServiceCompat.startForeground(
        this,
        GUARD_NOTIFICATION_ID,
        buildGuardNotification(currentSettings),
        fgType,
      )
    } catch (_: SecurityException) {
      stopSelf()
      return START_NOT_STICKY
    }

    AlarmStateHolder.setServiceRunning(true)
    registerReceiversIfNeeded()

    when (intent?.action) {
      ACTION_STOP_ALARM -> stopActiveAlarm()
      ACTION_USER_USING_PHONE -> {
        touchTracker.markIntentionalUse(System.currentTimeMillis())
        val active = AlarmStateHolder.state.value.activeAlarm
        if (
          active.isRinging &&
            !currentSettings.alertWhenUnlocked &&
            powerManager.isInteractive &&
            !keyguardManager.isDeviceLocked
        ) {
          stopAlarmFromIntentionalUse(active.deviceName, active.deviceAddress)
        }
      }
      ACTION_REPORT_TOUCH -> {
        val pointerCount = intent.getIntExtra(EXTRA_POINTER_COUNT, 1)
        val dragDp = intent.getFloatExtra(EXTRA_DRAG_DP, 0f)
        val holdMillis = intent.getLongExtra(EXTRA_HOLD_MILLIS, 0L)
        handleReportedInAppTouch(pointerCount, dragDp, holdMillis)
      }
      ACTION_SNOOZE_ALARM -> {
        serviceScope.launch {
          stopActiveAlarm()
          cancelAllPendingGrace()
          val latest = settingsRepository.getCurrentSettings()
          settingsRepository.startSnooze(latest.snoozeDurationMinutes)
        }
      }
      ACTION_DISARM_GUARD -> {
        serviceScope.launch {
          stopActiveAlarm()
          cancelAllPendingGrace()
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
          if (!latest.isGuardArmed || !BluetoothMonitorHelper.isBluetoothEnabled(this@BluetoothGuardService)) {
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

  override fun onDestroy() {
    snoozeExpiryJob?.cancel()
    snoozeExpiryJob = null
    activeAlarmWatcherJob?.cancel()
    activeAlarmWatcherJob = null
    unregisterReceiversSafely()
    cancelAllPendingGrace()
    alarmPlayer.release()
    releaseWakeLockSafely()
    notificationManager.cancel(ALARM_NOTIFICATION_ID)
    AlarmStateHolder.setServiceRunning(false)
    serviceScope.cancel()
    BluetoothGuardTileService.requestTileSync(applicationContext)
    super.onDestroy()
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
    if (isReceiverRegistered) return
    val filter =
      IntentFilter().apply {
        addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
        addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
        addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
        addAction(Intent.ACTION_USER_PRESENT)
        addAction(Intent.ACTION_SCREEN_ON)
        addAction(Intent.ACTION_SCREEN_OFF)
      }
    ContextCompat.registerReceiver(
      this,
      bluetoothAndScreenReceiver,
      filter,
      ContextCompat.RECEIVER_EXPORTED,
    )
    isReceiverRegistered = true
  }

  private fun unregisterReceiversSafely() {
    if (!isReceiverRegistered) return
    runCatching { unregisterReceiver(bluetoothAndScreenReceiver) }
    isReceiverRegistered = false
  }

  @SuppressLint("MissingPermission")
  private fun handleDeviceConnected(device: BluetoothDevice) {
    val address = device.address?.uppercase() ?: return
    val deviceName =
      if (BluetoothMonitorHelper.hasBluetoothConnectPermission(this)) {
        runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
      } else {
        null
      } ?: currentSettings.deviceAliases[address] ?: address

    AlarmStateHolder.markDeviceConnected(address, deviceName)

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
    acquireWakeLockSafely((graceSeconds + 45) * 1000L)

    val job =
      serviceScope.launch {
        var result = SuppressionReason.NONE
        try {
          val preCheck =
            GuardRuleEvaluator.evaluateConnection(
              deviceAddress = address,
              settings = currentSettings,
              env = captureEnvironment(now),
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
            releaseWakeLockIfIdle()
            return@launch
          }

          result = runGraceAndTrigger(address, deviceName, graceSeconds, isScreenIdle = false)
        } finally {
          pendingGraceJobs.remove(address)
          if (AlarmStateHolder.state.value.pendingGrace?.deviceAddress == address) {
            AlarmStateHolder.setPendingGrace(null)
          }
          if (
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
      for (remaining in graceSeconds downTo 1) {
        AlarmStateHolder.setPendingGrace(
          PendingGraceState(
            deviceName = deviceName,
            deviceAddress = address,
            remainingSeconds = remaining,
          )
        )
        delay(1000L)
        if (isScreenIdle) {
          val covered =
            if (currentSettings.pocketDetectionEnabled) samplePocketCovered() else false
          pollSystemUsageEvents(covered)
          if (
            isAnyNonAlarmAudioPlaying() ||
              (!covered && touchTracker.hasRecentIntentionalUse(System.currentTimeMillis(), 3000L))
          ) {
            AlarmStateHolder.setLastSuppressionReason(
              SuppressionReason.PHONE_IN_ACTIVE_USE,
              "Intentional screen use or audio detected — alert suppressed ($deviceName)",
            )
            AlarmStateHolder.setPendingGrace(null)
            releaseWakeLockIfIdle()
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
          releaseWakeLockIfIdle()
          return midReason
        }
      }
    }

    val postNow = System.currentTimeMillis()
    val postReason =
      GuardRuleEvaluator.evaluateConnection(
        deviceAddress = address,
        settings = currentSettings,
        env = captureEnvironment(postNow, isScreenIdle = isScreenIdle),
        isAlarmCurrentlyRinging = AlarmStateHolder.state.value.activeAlarm.isRinging,
        lastTriggeredAtMillis = lastAlarmTriggeredByAddress[address],
        isStillConnected = AlarmStateHolder.state.value.connectedDevices.containsKey(address),
      )

    return if (postReason == SuppressionReason.NONE) {
      triggerAlarm(deviceName, address, postNow, triggeredBySleepIdle = isScreenIdle)
      SuppressionReason.NONE
    } else {
      AlarmStateHolder.setLastSuppressionReason(
        postReason,
        suppressionSummary(postReason, deviceName),
      )
      AlarmStateHolder.setPendingGrace(null)
      releaseWakeLockIfIdle()
      postReason
    }
  }

  private fun startIdleScreenWatchdog(address: String, deviceName: String) {
    val timeoutSeconds = currentSettings.idleScreenTimeoutSeconds
    if (timeoutSeconds <= 0) {
      AlarmStateHolder.setLiveStatusMessage(
        "Screen in active use — sleep timeout disabled ($deviceName)"
      )
      return
    }
    if (idleWatchdogJobs.containsKey(address)) return

    val watchdogJob =
      serviceScope.launch {
        lastPolledUsageTimestamp = System.currentTimeMillis()
        try {
          var idleSeconds = 0
          val stepSeconds = 1
          AlarmStateHolder.setIdleWatchdog(
            IdleWatchdogState(
              deviceName = deviceName,
              deviceAddress = address,
              idleSeconds = 0,
              targetSeconds = currentSettings.idleScreenTimeoutSeconds,
              isScreenTouched = touchTracker.hasRecentIntentionalUse(System.currentTimeMillis()),
            )
          )

          while (
            AlarmStateHolder.state.value.connectedDevices.containsKey(address) &&
              currentSettings.effectiveStatus() == GuardStatus.ARMED &&
              currentSettings.idleScreenTimeoutSeconds > 0
          ) {
            delay(stepSeconds * 1000L)
            if (!AlarmStateHolder.state.value.connectedDevices.containsKey(address)) break
            if (AlarmStateHolder.state.value.activeAlarm.isRinging) continue
            if (pendingGraceJobs.containsKey(address)) continue

            if (isAnyNonAlarmAudioPlaying() || isCallAudioModeActive()) {
              idleSeconds = 0
              AlarmStateHolder.setIdleWatchdog(
                IdleWatchdogState(
                  deviceName = deviceName,
                  deviceAddress = address,
                  idleSeconds = 0,
                  targetSeconds = currentSettings.idleScreenTimeoutSeconds,
                  isPausedByAudioOrCall = true,
                )
              )
              continue
            }

            val envNow = captureEnvironment(isScreenIdle = false)
            val screenBecameInactive =
              !envNow.isInteractive ||
                envNow.isDeviceLocked ||
                !envNow.isDisplayOn ||
                (currentSettings.pocketDetectionEnabled && envNow.isPocketCovered)

            if (screenBecameInactive) {
              AlarmStateHolder.setIdleWatchdog(null)
              val graceSeconds = currentSettings.graceDelaySeconds
              acquireWakeLockSafely((graceSeconds + 45) * 1000L)
              val graceJob =
                serviceScope.launch {
                  var result = SuppressionReason.NONE
                  try {
                    result = runGraceAndTrigger(address, deviceName, graceSeconds, isScreenIdle = false)
                  } finally {
                    pendingGraceJobs.remove(address)
                    if (AlarmStateHolder.state.value.pendingGrace?.deviceAddress == address) {
                      AlarmStateHolder.setPendingGrace(null)
                    }
                    if (
                      result == SuppressionReason.PHONE_IN_ACTIVE_USE &&
                        AlarmStateHolder.state.value.connectedDevices.containsKey(address) &&
                        currentSettings.effectiveStatus() == GuardStatus.ARMED
                    ) {
                      startIdleScreenWatchdog(address, deviceName)
                    }
                  }
                }
              pendingGraceJobs[address] = graceJob
              break
            }

            pollSystemUsageEvents(envNow.isPocketCovered)
            val now = System.currentTimeMillis()
            val intentionalTouchRecently = touchTracker.hasRecentIntentionalUse(now, windowMillis = 3500L)

            if (intentionalTouchRecently) {
              idleSeconds = 0
              AlarmStateHolder.setIdleWatchdog(
                IdleWatchdogState(
                  deviceName = deviceName,
                  deviceAddress = address,
                  idleSeconds = 0,
                  targetSeconds = currentSettings.idleScreenTimeoutSeconds,
                  isScreenTouched = true,
                )
              )
            } else {
              idleSeconds += stepSeconds
              val accidentalRecent =
                (now - AlarmStateHolder.state.value.lastAccidentalTouchIgnoredMillis) < 2500L
              AlarmStateHolder.setIdleWatchdog(
                IdleWatchdogState(
                  deviceName = deviceName,
                  deviceAddress = address,
                  idleSeconds = idleSeconds.coerceAtMost(currentSettings.idleScreenTimeoutSeconds),
                  targetSeconds = currentSettings.idleScreenTimeoutSeconds,
                  accidentalTouchIgnored = accidentalRecent,
                )
              )
              if (idleSeconds % 10 == 0) {
                updateGuardNotification()
              }
              if (idleSeconds >= currentSettings.idleScreenTimeoutSeconds) {
                AlarmStateHolder.setIdleWatchdog(null)
                val graceSeconds = currentSettings.graceDelaySeconds
                acquireWakeLockSafely((graceSeconds + 45) * 1000L)
                val graceJob =
                  serviceScope.launch {
                    var result = SuppressionReason.NONE
                    try {
                      result = runGraceAndTrigger(address, deviceName, graceSeconds, isScreenIdle = true)
                    } finally {
                      pendingGraceJobs.remove(address)
                      if (AlarmStateHolder.state.value.pendingGrace?.deviceAddress == address) {
                        AlarmStateHolder.setPendingGrace(null)
                      }
                      if (
                        result == SuppressionReason.PHONE_IN_ACTIVE_USE &&
                          AlarmStateHolder.state.value.connectedDevices.containsKey(address) &&
                          currentSettings.effectiveStatus() == GuardStatus.ARMED
                      ) {
                        startIdleScreenWatchdog(address, deviceName)
                      }
                    }
                  }
                pendingGraceJobs[address] = graceJob
                break
              }
            }
          }
        } finally {
          idleWatchdogJobs.remove(address)
          if (AlarmStateHolder.state.value.idleWatchdog?.deviceAddress == address) {
            AlarmStateHolder.setIdleWatchdog(null)
          }
        }
      }

    idleWatchdogJobs[address] = watchdogJob
  }

  private fun handleDeviceDisconnected(device: BluetoothDevice) {
    val address = device.address?.uppercase() ?: return
    AlarmStateHolder.markDeviceDisconnected(address)

    idleWatchdogJobs.remove(address)?.cancel()
    pendingGraceJobs.remove(address)?.let { job ->
      job.cancel()
      AlarmStateHolder.setPendingGrace(null)
      AlarmStateHolder.setLastSuppressionReason(SuppressionReason.DISCONNECTED_BEFORE_GRACE)
      releaseWakeLockIfIdle()
    }

    val active = AlarmStateHolder.state.value.activeAlarm
    if (active.isRinging && active.deviceAddress.equals(address, ignoreCase = true)) {
      stopActiveAlarm()
    }
  }

  private fun handleBluetoothTurnedOff() {
    cancelAllPendingGrace()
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
      if (pendingGraceJobs.isNotEmpty()) {
        pendingGraceJobs.values.forEach { it.cancel() }
        pendingGraceJobs.clear()
        AlarmStateHolder.setPendingGrace(null)
        AlarmStateHolder.setLastSuppressionReason(
          SuppressionReason.PHONE_IN_ACTIVE_USE,
          "Phone unlocked — alert suppressed",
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
          isMusicActive = audioManager.isMusicActive,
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

    val audioMode = audioManager.mode
    val isCall =
      audioMode == AudioManager.MODE_IN_CALL || audioMode == AudioManager.MODE_IN_COMMUNICATION
    if (audioManager.isMusicActive || (currentSettings.callSuppressionEnabled && isCall)) return

    connected.forEach { (address, name) ->
      if (
        GuardRuleEvaluator.isDeviceWatched(address, currentSettings) &&
          !pendingGraceJobs.containsKey(address) &&
          idleWatchdogJobs.containsKey(address)
      ) {
        idleWatchdogJobs.remove(address)?.cancel()
        AlarmStateHolder.setIdleWatchdog(null)
        val graceSeconds = currentSettings.graceDelaySeconds
        acquireWakeLockSafely((graceSeconds + 45) * 1000L)
        val graceJob =
          serviceScope.launch {
            var result = SuppressionReason.NONE
            try {
              result = runGraceAndTrigger(address, name, graceSeconds, isScreenIdle = false)
            } finally {
              pendingGraceJobs.remove(address)
              if (AlarmStateHolder.state.value.pendingGrace?.deviceAddress == address) {
                AlarmStateHolder.setPendingGrace(null)
              }
              if (
                result == SuppressionReason.PHONE_IN_ACTIVE_USE &&
                  AlarmStateHolder.state.value.connectedDevices.containsKey(address) &&
                  currentSettings.effectiveStatus() == GuardStatus.ARMED
              ) {
                startIdleScreenWatchdog(address, name)
              }
            }
          }
        pendingGraceJobs[address] = graceJob
      }
    }
  }

  private suspend fun syncAlreadyConnectedDevices() {
    val proxyConnected = BluetoothMonitorHelper.fetchConnectedAudioDevices(this)
    val pairedConnected =
      BluetoothMonitorHelper.getPairedDevices(this, proxyConnected.keys).filter { it.isConnected }
    if (pairedConnected.isEmpty() && proxyConnected.isEmpty()) return

    val merged = linkedMapOf<String, String>()
    proxyConnected.forEach { (addr, name) -> merged[addr] = name }
    pairedConnected.forEach { device -> merged[device.address] = device.name }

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
  }

  private fun suppressionSummary(reason: SuppressionReason, deviceName: String): String {
    return when (reason) {
      SuppressionReason.PHONE_IN_ACTIVE_USE ->
        "Phone in active use — watching for sleep/idle ($deviceName)"
      SuppressionReason.CALL_IN_PROGRESS -> "Suppressed: active call ($deviceName)"
      SuppressionReason.INSIDE_QUIET_HOURS -> "Suppressed: Quiet Hours active ($deviceName)"
      SuppressionReason.DEVICE_IGNORED -> "Ignored trusted device ($deviceName)"
      SuppressionReason.DEVICE_NOT_WATCHED -> "Unwatched device connected ($deviceName)"
      SuppressionReason.GUARD_SNOOZED -> "Suppressed: Guard snoozed ($deviceName)"
      SuppressionReason.GUARD_DISARMED -> "Guard disarmed"
      SuppressionReason.DISCONNECTED_BEFORE_GRACE ->
        "Disconnected before grace delay ($deviceName)"
      SuppressionReason.WITHIN_DEDUP_COOLDOWN -> "Duplicate profile event ignored ($deviceName)"
      else -> "Suppressed: ${reason.name}"
    }
  }

  private fun triggerAlarm(
    deviceName: String,
    deviceAddress: String,
    nowMillis: Long,
    triggeredBySleepIdle: Boolean = false,
  ) {
    lastAlarmTriggeredByAddress[deviceAddress] = nowMillis
    AlarmStateHolder.setLastSuppressionReason(SuppressionReason.NONE)
    AlarmStateHolder.setActiveAlarm(
      ActiveAlarmState(
        isRinging = true,
        deviceName = deviceName,
        deviceAddress = deviceAddress,
        triggeredAtMillis = nowMillis,
      )
    )
    serviceScope.launch {
      settingsRepository.recordAlarmEvent(deviceName, deviceAddress, nowMillis)
    }

    acquireWakeLockSafely(90_000L)
    alarmPlayer.startAlarm(currentSettings, deviceName)
    if (BluetoothMonitorHelper.hasPostNotificationsPermission(this)) {
      notificationManager.notify(
        ALARM_NOTIFICATION_ID,
        buildAlarmNotification(deviceName, nowMillis),
      )
    }
    if (!currentSettings.alertWhenUnlocked) {
      startActiveAlarmUsageWatcher(deviceName, deviceAddress, triggeredBySleepIdle)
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
        while (AlarmStateHolder.state.value.activeAlarm.isRinging) {
          delay(500L)
          if (!AlarmStateHolder.state.value.activeAlarm.isRinging) break
          if (currentSettings.alertWhenUnlocked) continue

          val isInteractive = powerManager.isInteractive
          val isLocked = keyguardManager.isDeviceLocked
          val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
          val isDisplayOn = display == null || display.state == Display.STATE_ON
          val isUncoveredCheckNeeded =
            isInteractive && !isLocked && isDisplayOn && currentSettings.pocketDetectionEnabled
          val isPocketCovered = if (isUncoveredCheckNeeded) samplePocketCovered() else false

          if (isInteractive && !isLocked && isDisplayOn) {
            pollSystemUsageEvents(isPocketCovered)
          }

          val hasIntentionalTouch =
            !isPocketCovered &&
              touchTracker.hasRecentIntentionalUse(System.currentTimeMillis(), windowMillis = 2500L)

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
              isMusicActive = isAnyNonAlarmAudioPlaying(),
              isCallActive = isCallAudioModeActive(),
              hasIntentionalScreenInteraction = hasIntentionalTouch,
            )
          ) {
            stopAlarmFromIntentionalUse(deviceName, deviceAddress)
            break
          }
        }
      }
  }

  private fun handleReportedInAppTouch(pointerCount: Int, dragDp: Float, holdMillis: Long) {
    serviceScope.launch {
      val covered = if (currentSettings.pocketDetectionEnabled) samplePocketCovered() else false
      val classification =
        touchTracker.recordTouchEvent(
          nowMillis = System.currentTimeMillis(),
          isPocketCovered = covered,
          pointerCount = pointerCount,
          dragDistanceDp = dragDp,
          holdDurationMillis = holdMillis,
        )
      when (classification) {
        TouchClassification.IGNORED_COVERED -> {
          AlarmStateHolder.recordAccidentalTouchIgnored("Covered pocket touch ignored")
        }
        TouchClassification.ACCIDENTAL_SINGLE_TAP -> {
          AlarmStateHolder.recordAccidentalTouchIgnored("Single accidental touch ignored")
        }
        TouchClassification.INTENTIONAL_SCREEN_USE -> {
          val active = AlarmStateHolder.state.value.activeAlarm
          if (
            active.isRinging &&
              !currentSettings.alertWhenUnlocked &&
              powerManager.isInteractive &&
              !keyguardManager.isDeviceLocked
          ) {
            stopAlarmFromIntentionalUse(active.deviceName, active.deviceAddress)
          } else {
            AlarmStateHolder.setLiveStatusMessage("Screen touched intentionally — active use")
          }
        }
      }
    }
  }

  private fun pollSystemUsageEvents(isPocketCovered: Boolean) {
    if (!BluetoothMonitorHelper.hasUsageStatsPermission(this)) return
    val mgr = usageStatsManager ?: return
    val now = System.currentTimeMillis()
    if (lastPolledUsageTimestamp <= 0L) {
      lastPolledUsageTimestamp = now
      return
    }
    if (now <= lastPolledUsageTimestamp) return

    val events = runCatching { mgr.queryEvents(lastPolledUsageTimestamp, now) }.getOrNull() ?: return
    val event = UsageEvents.Event()
    var newestTs = lastPolledUsageTimestamp
    while (events.hasNextEvent()) {
      events.getNextEvent(event)
      if (event.timeStamp <= lastPolledUsageTimestamp) continue
      if (event.timeStamp > newestTs) {
        newestTs = event.timeStamp
      }
      val pkg = event.packageName
      when (event.eventType) {
        UsageEvents.Event.ACTIVITY_RESUMED -> {
          if (pkg != null && pkg != packageName && pkg != lastObservedForegroundPackage) {
            lastObservedForegroundPackage = pkg
            touchTracker.recordSystemUsageEvent(
              nowMillis = event.timeStamp,
              isPocketCovered = isPocketCovered,
              isAppSwitch = true,
              isUnlockEvent = false,
            )
          } else if (pkg != null) {
            lastObservedForegroundPackage = pkg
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
        UsageEvents.Event.USER_INTERACTION -> {
          if (pkg != packageName) {
            val res =
              touchTracker.recordSystemUsageEvent(
                nowMillis = event.timeStamp,
                isPocketCovered = isPocketCovered,
                isAppSwitch = false,
                isUnlockEvent = false,
              )
            if (res == TouchClassification.ACCIDENTAL_SINGLE_TAP) {
              AlarmStateHolder.recordAccidentalTouchIgnored("Single accidental touch ignored")
            }
          }
        }
      }
    }
    lastPolledUsageTimestamp = newestTs
  }

  private fun stopAlarmFromIntentionalUse(deviceName: String, deviceAddress: String) {
    stopActiveAlarm("Alarm stopped — phone in intentional use ($deviceName)")
    AlarmStateHolder.setLastSuppressionReason(
      SuppressionReason.PHONE_IN_ACTIVE_USE,
      "Stopped: phone intentionally in use ($deviceName)",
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

  private fun stopActiveAlarm(statusMessage: String = "Alarm stopped — monitoring active") {
    activeAlarmWatcherJob?.cancel()
    activeAlarmWatcherJob = null
    alarmPlayer.stop()
    notificationManager.cancel(ALARM_NOTIFICATION_ID)
    AlarmStateHolder.clearActiveAlarm(statusMessage)
    releaseWakeLockIfIdle()
  }

  private fun isAnyNonAlarmAudioPlaying(): Boolean {
    if (audioManager.isMusicActive) return true
    return runCatching {
      audioManager.activePlaybackConfigurations.any { cfg ->
        val usage = cfg.audioAttributes.usage
        usage == AudioAttributes.USAGE_MEDIA ||
          usage == AudioAttributes.USAGE_GAME ||
          usage == AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
      }
    }.getOrDefault(false)
  }

  private fun isCallAudioModeActive(): Boolean {
    val audioMode = audioManager.mode
    return audioMode == AudioManager.MODE_IN_CALL ||
      audioMode == AudioManager.MODE_IN_COMMUNICATION
  }

  private fun cancelAllPendingGrace() {
    idleWatchdogJobs.values.forEach { it.cancel() }
    idleWatchdogJobs.clear()
    pendingGraceJobs.values.forEach { it.cancel() }
    pendingGraceJobs.clear()
    AlarmStateHolder.setPendingGrace(null)
  }

  private suspend fun captureEnvironment(
    nowMillis: Long = System.currentTimeMillis(),
    isScreenIdle: Boolean = false,
  ): GuardEnvironmentState {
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

    return GuardEnvironmentState(
      isInteractive = isInteractive,
      isDeviceLocked = isLocked,
      isDisplayOn = isDisplayOn,
      isPocketCovered = isPocketCovered,
      isScreenIdle = isScreenIdle,
      isCallActive = isCall,
      isBluetoothEnabled = BluetoothMonitorHelper.isBluetoothEnabled(this),
      hasRequiredPermissions = BluetoothMonitorHelper.hasAllGuardPermissions(this),
      nowMillis = nowMillis,
      localMinutesOfDay = GuardEnvironmentState.currentLocalMinutesOfDay(nowMillis),
    )
  }

  private suspend fun samplePocketCovered(): Boolean {
    val proximitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY) ?: return false
    return withTimeoutOrNull(380L) {
      suspendCancellableCoroutine { cont ->
        val listener =
          object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
              sensorManager.unregisterListener(this)
              val distance = event.values.firstOrNull() ?: proximitySensor.maximumRange
              if (cont.isActive) {
                cont.resume(distance < proximitySensor.maximumRange)
              }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
          }
        val registered =
          runCatching {
              sensorManager.registerListener(
                listener,
                proximitySensor,
                SensorManager.SENSOR_DELAY_FASTEST,
              )
            }
            .getOrDefault(false)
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
    notificationManager.notify(GUARD_NOTIFICATION_ID, buildGuardNotification(currentSettings))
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
        GuardStatus.ARMED -> "Bluetooth Guard Active"
        GuardStatus.SNOOZED -> "Bluetooth Guard Snoozed"
        GuardStatus.DISARMED -> "Bluetooth Guard Disarmed"
      }
    val text =
      when (status) {
        GuardStatus.ARMED -> {
          val watchdog = runtime.idleWatchdog
          when {
            watchdog != null && watchdog.isPausedByAudioOrCall ->
              "${watchdog.deviceName}: Sleep timer paused (audio/call active)"
            watchdog != null ->
              "${watchdog.deviceName}: Screen idle ${watchdog.idleSeconds}s / ${watchdog.targetSeconds}s"
            runtime.connectedDevices.isNotEmpty() ->
              "${runtime.connectedDevices.size} connected • Watching (${settings.graceDelaySeconds}s grace)"
            else ->
              "Watching ${if (settings.watchMode.name == "ALL_PAIRED") "all paired devices" else "${settings.watchedAddresses.size} device(s)"} (${settings.graceDelaySeconds}s grace)"
          }
        }
        GuardStatus.SNOOZED -> {
          val mins = (settings.remainingSnoozeMillis() / 60_000L).coerceAtLeast(1L)
          "Paused for ~$mins min before resuming watch"
        }
        GuardStatus.DISARMED -> "Monitoring paused"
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

  private fun buildAlarmNotification(deviceName: String, timestampMillis: Long): Notification {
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

    return NotificationCompat.Builder(this, ALARM_CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_tile_shield)
      .setContentTitle("Accidental Bluetooth Connection!")
      .setContentText("$deviceName connected at $timeLabel while phone was idle/locked.")
      .setStyle(
        NotificationCompat.BigTextStyle()
          .bigText(
            "$deviceName connected unexpectedly at $timeLabel. Tap Stop Alarm or Snooze to silence."
          )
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
      wakeLock?.acquire(timeoutMillis)
    }
  }

  private fun releaseWakeLockIfIdle() {
    if (pendingGraceJobs.isEmpty() && !AlarmStateHolder.state.value.activeAlarm.isRinging) {
      releaseWakeLockSafely()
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
    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    stopSelf()
  }
}
