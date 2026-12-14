package com.example.guard

import com.example.data.AppSettings
import com.example.data.GuardStatus
import com.example.data.WatchMode
import java.util.Calendar

enum class SuppressionReason {
  NONE,
  GUARD_DISARMED,
  GUARD_SNOOZED,
  DEVICE_IGNORED,
  DEVICE_NOT_WATCHED,
  PHONE_IN_ACTIVE_USE,
  AUDIO_PLAYING,
  CALL_IN_PROGRESS,
  INSIDE_QUIET_HOURS,
  BLUETOOTH_OFF,
  MISSING_PERMISSIONS,
  ALREADY_RINGING,
  WITHIN_DEDUP_COOLDOWN,
  DISCONNECTED_BEFORE_GRACE,
}

data class GuardEnvironmentState(
  val isInteractive: Boolean,
  val isDeviceLocked: Boolean,
  val isDisplayOn: Boolean = true,
  val isPocketCovered: Boolean = false,
  val isScreenIdle: Boolean = false,
  val isAudioPlaying: Boolean = false,
  val isCallActive: Boolean,
  val isBluetoothEnabled: Boolean,
  val hasRequiredPermissions: Boolean,
  val nowMillis: Long,
  val localMinutesOfDay: Int,
) {
  companion object {
    fun currentLocalMinutesOfDay(nowMillis: Long = System.currentTimeMillis()): Int {
      val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
      return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }
  }
}

object GuardRuleEvaluator {

  fun isDeviceWatched(address: String, settings: AppSettings): Boolean {
    val normalized = address.uppercase()
    if (normalized in settings.ignoredAddresses) return false
    return when (settings.watchMode) {
      WatchMode.ALL_PAIRED -> true
      WatchMode.SPECIFIC_DEVICES -> normalized in settings.watchedAddresses
    }
  }

  fun isPhoneNotInActiveUse(
    isInteractive: Boolean,
    isDeviceLocked: Boolean,
    isDisplayOn: Boolean = true,
    isPocketCovered: Boolean = false,
    pocketDetectionEnabled: Boolean = true,
    isScreenIdle: Boolean = false,
    alertWhenUnlocked: Boolean,
  ): Boolean {
    if (alertWhenUnlocked) return true
    if (!isInteractive || isDeviceLocked || !isDisplayOn) return true
    if (pocketDetectionEnabled && isPocketCovered) return true
    if (isScreenIdle) return true
    return false
  }

  fun isWithinQuietHours(localMinutesOfDay: Int, settings: AppSettings): Boolean {
    if (!settings.quietHoursEnabled) return false
    val start = settings.quietHoursStartMinutes.coerceIn(0, 1439)
    val end = settings.quietHoursEndMinutes.coerceIn(0, 1439)
    if (start == end) return false
    return if (start < end) {
      localMinutesOfDay in start until end
    } else {
      localMinutesOfDay >= start || localMinutesOfDay < end
    }
  }

  fun evaluateConnection(
    deviceAddress: String,
    settings: AppSettings,
    env: GuardEnvironmentState,
    isAlarmCurrentlyRinging: Boolean,
    lastTriggeredAtMillis: Long?,
    isStillConnected: Boolean = true,
  ): SuppressionReason {
    val normalized = deviceAddress.uppercase()

    if (!env.hasRequiredPermissions) return SuppressionReason.MISSING_PERMISSIONS
    if (!env.isBluetoothEnabled) return SuppressionReason.BLUETOOTH_OFF
    if (!isStillConnected) return SuppressionReason.DISCONNECTED_BEFORE_GRACE

    when (settings.effectiveStatus(env.nowMillis)) {
      GuardStatus.DISARMED -> return SuppressionReason.GUARD_DISARMED
      GuardStatus.SNOOZED -> return SuppressionReason.GUARD_SNOOZED
      GuardStatus.ARMED -> Unit
    }

    if (normalized in settings.ignoredAddresses) return SuppressionReason.DEVICE_IGNORED
    if (!isDeviceWatched(normalized, settings)) return SuppressionReason.DEVICE_NOT_WATCHED

    if (
      !isPhoneNotInActiveUse(
        isInteractive = env.isInteractive,
        isDeviceLocked = env.isDeviceLocked,
        isDisplayOn = env.isDisplayOn,
        isPocketCovered = env.isPocketCovered,
        pocketDetectionEnabled = settings.pocketDetectionEnabled,
        isScreenIdle = env.isScreenIdle,
        alertWhenUnlocked = settings.alertWhenUnlocked,
      )
    ) {
      return SuppressionReason.PHONE_IN_ACTIVE_USE
    }

    if (!settings.alertWhenUnlocked && env.isAudioPlaying) {
      return SuppressionReason.AUDIO_PLAYING
    }

    if (settings.callSuppressionEnabled && env.isCallActive) {
      return SuppressionReason.CALL_IN_PROGRESS
    }

    if (isWithinQuietHours(env.localMinutesOfDay, settings)) {
      return SuppressionReason.INSIDE_QUIET_HOURS
    }

    if (isAlarmCurrentlyRinging) {
      return SuppressionReason.ALREADY_RINGING
    }

    val cooldownMillis = settings.dedupCooldownSeconds * 1000L
    if (lastTriggeredAtMillis != null && cooldownMillis > 0L) {
      if ((env.nowMillis - lastTriggeredAtMillis) < cooldownMillis) {
        return SuppressionReason.WITHIN_DEDUP_COOLDOWN
      }
    }

    return SuppressionReason.NONE
  }

  fun shouldAutoStopActiveAlarm(
    alertWhenUnlocked: Boolean,
    callSuppressionEnabled: Boolean,
    pocketDetectionEnabled: Boolean,
    triggeredBySleepIdle: Boolean,
    isInteractive: Boolean,
    isDeviceLocked: Boolean,
    isDisplayOn: Boolean,
    isPocketCovered: Boolean,
    isMusicActive: Boolean,
    isCallActive: Boolean,
    hasIntentionalScreenInteraction: Boolean = false,
    explicitUnlockOrWakeEvent: Boolean = false,
  ): Boolean {
    if (alertWhenUnlocked) return false
    if (isMusicActive) return true
    if (callSuppressionEnabled && isCallActive) return true

    val uncoveredUnlockedActiveScreen =
      isInteractive &&
        !isDeviceLocked &&
        isDisplayOn &&
        (!pocketDetectionEnabled || !isPocketCovered)

    if (!uncoveredUnlockedActiveScreen) return false

    if (explicitUnlockOrWakeEvent) return true
    if (!triggeredBySleepIdle) return true
    return hasIntentionalScreenInteraction
  }
}
