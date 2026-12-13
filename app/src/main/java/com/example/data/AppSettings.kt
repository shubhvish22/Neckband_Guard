package com.example.data

import androidx.compose.runtime.Immutable

enum class WatchMode {
  ALL_PAIRED,
  SPECIFIC_DEVICES,
}

enum class AlarmToneMode {
  DEFAULT_ALARM,
  VOICE_ALERT,
  RING_AND_VOICE,
  CUSTOM_AUDIO,
}

enum class GuardStatus {
  ARMED,
  DISARMED,
  SNOOZED,
}

@Immutable
data class AppSettings(
  val isGuardArmed: Boolean = false,
  val snoozeUntilMillis: Long = 0L,
  val snoozeDurationMinutes: Int = 60,
  val watchMode: WatchMode = WatchMode.SPECIFIC_DEVICES,
  val watchedAddresses: Set<String> = emptySet(),
  val ignoredAddresses: Set<String> = emptySet(),
  val deviceAliases: Map<String, String> = emptyMap(),
  val alertWhenUnlocked: Boolean = false,
  val pocketDetectionEnabled: Boolean = true,
  val idleScreenTimeoutSeconds: Int = 30,
  val graceDelaySeconds: Int = 5,
  val dedupCooldownSeconds: Int = 5,
  val callSuppressionEnabled: Boolean = true,
  val quietHoursEnabled: Boolean = false,
  val quietHoursStartMinutes: Int = 23 * 60,
  val quietHoursEndMinutes: Int = 7 * 60,
  val alarmToneMode: AlarmToneMode = AlarmToneMode.DEFAULT_ALARM,
  val customAudioUri: String? = null,
  val customAudioTitle: String? = null,
  val volumeOverrideEnabled: Boolean = true,
  val volumeOverridePercent: Int = 90,
  val vibrationEnabled: Boolean = true,
  val lastAlarmDeviceName: String? = null,
  val lastAlarmDeviceAddress: String? = null,
  val lastAlarmTimestampMillis: Long = 0L,
) {
  fun effectiveStatus(nowMillis: Long = System.currentTimeMillis()): GuardStatus {
    if (!isGuardArmed) return GuardStatus.DISARMED
    if (snoozeUntilMillis > nowMillis) return GuardStatus.SNOOZED
    return GuardStatus.ARMED
  }

  fun remainingSnoozeMillis(nowMillis: Long = System.currentTimeMillis()): Long =
    (snoozeUntilMillis - nowMillis).coerceAtLeast(0L)
}
