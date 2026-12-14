package com.example.guard

import com.example.data.AppSettings
import com.example.data.WatchMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardRuleEvaluatorTest {

  private val neckbandMac = "AA:BB:CC:DD:EE:01"
  private val carAudioMac = "AA:BB:CC:DD:EE:02"

  private fun armedSettings(
    watchMode: WatchMode = WatchMode.SPECIFIC_DEVICES,
    watched: Set<String> = setOf(neckbandMac),
    ignored: Set<String> = setOf(carAudioMac),
    snoozeUntilMillis: Long = 0L,
    alertWhenUnlocked: Boolean = false,
    callSuppressionEnabled: Boolean = true,
    quietHoursEnabled: Boolean = false,
    quietStart: Int = 23 * 60,
    quietEnd: Int = 7 * 60,
    dedupSeconds: Int = 5,
  ) =
    AppSettings(
      isGuardArmed = true,
      snoozeUntilMillis = snoozeUntilMillis,
      watchMode = watchMode,
      watchedAddresses = watched,
      ignoredAddresses = ignored,
      alertWhenUnlocked = alertWhenUnlocked,
      callSuppressionEnabled = callSuppressionEnabled,
      quietHoursEnabled = quietHoursEnabled,
      quietHoursStartMinutes = quietStart,
      quietHoursEndMinutes = quietEnd,
      dedupCooldownSeconds = dedupSeconds,
    )

  private fun baseEnv(
    isInteractive: Boolean = false,
    isDeviceLocked: Boolean = true,
    isDisplayOn: Boolean = true,
    isPocketCovered: Boolean = false,
    isScreenIdle: Boolean = false,
    isAudioPlaying: Boolean = false,
    isCallActive: Boolean = false,
    isBluetoothEnabled: Boolean = true,
    hasRequiredPermissions: Boolean = true,
    nowMillis: Long = 1_000_000L,
    localMinutesOfDay: Int = 14 * 60,
  ) =
    GuardEnvironmentState(
      isInteractive = isInteractive,
      isDeviceLocked = isDeviceLocked,
      isDisplayOn = isDisplayOn,
      isPocketCovered = isPocketCovered,
      isScreenIdle = isScreenIdle,
      isAudioPlaying = isAudioPlaying,
      isCallActive = isCallActive,
      isBluetoothEnabled = isBluetoothEnabled,
      hasRequiredPermissions = hasRequiredPermissions,
      nowMillis = nowMillis,
      localMinutesOfDay = localMinutesOfDay,
    )

  @Test
  fun `fires when all 8 alarm ON conditions hold`() {
    val reason =
      GuardRuleEvaluator.evaluateConnection(
        deviceAddress = neckbandMac,
        settings = armedSettings(),
        env = baseEnv(),
        isAlarmCurrentlyRinging = false,
        lastTriggeredAtMillis = null,
        isStillConnected = true,
      )
    assertEquals(SuppressionReason.NONE, reason)
  }

  @Test
  fun `suppresses when phone is unlocked and actively in use`() {
    val reason =
      GuardRuleEvaluator.evaluateConnection(
        deviceAddress = neckbandMac,
        settings = armedSettings(alertWhenUnlocked = false),
        env = baseEnv(isInteractive = true, isDeviceLocked = false),
        isAlarmCurrentlyRinging = false,
        lastTriggeredAtMillis = null,
      )
    assertEquals(SuppressionReason.PHONE_IN_ACTIVE_USE, reason)
  }

  @Test
  fun `fires when phone is unlocked if alertWhenUnlocked is enabled`() {
    val reason =
      GuardRuleEvaluator.evaluateConnection(
        deviceAddress = neckbandMac,
        settings = armedSettings(alertWhenUnlocked = true),
        env = baseEnv(isInteractive = true, isDeviceLocked = false),
        isAlarmCurrentlyRinging = false,
        lastTriggeredAtMillis = null,
      )
    assertEquals(SuppressionReason.NONE, reason)
  }

  @Test
  fun `suppresses when guard is disarmed or snoozed`() {
    val disarmed = armedSettings().copy(isGuardArmed = false)
    assertEquals(
      SuppressionReason.GUARD_DISARMED,
      GuardRuleEvaluator.evaluateConnection(
        neckbandMac,
        disarmed,
        baseEnv(nowMillis = 1_000_000L),
        false,
        null,
      ),
    )

    val snoozed = armedSettings(snoozeUntilMillis = 1_500_000L)
    assertEquals(
      SuppressionReason.GUARD_SNOOZED,
      GuardRuleEvaluator.evaluateConnection(
        neckbandMac,
        snoozed,
        baseEnv(nowMillis = 1_000_000L),
        false,
        null,
      ),
    )
  }

  @Test
  fun `respects specific vs all paired and trusted ignore list`() {
    val specific = armedSettings(watchMode = WatchMode.SPECIFIC_DEVICES)
    assertTrue(GuardRuleEvaluator.isDeviceWatched(neckbandMac, specific))
    assertFalse(GuardRuleEvaluator.isDeviceWatched(carAudioMac, specific))
    assertFalse(GuardRuleEvaluator.isDeviceWatched("11:22:33:44:55:66", specific))

    val allPaired = armedSettings(watchMode = WatchMode.ALL_PAIRED)
    assertTrue(GuardRuleEvaluator.isDeviceWatched("11:22:33:44:55:66", allPaired))
    assertFalse(GuardRuleEvaluator.isDeviceWatched(carAudioMac, allPaired))
  }

  @Test
  fun `suppresses during active call or active audio playback`() {
    val callReason =
      GuardRuleEvaluator.evaluateConnection(
        deviceAddress = neckbandMac,
        settings = armedSettings(callSuppressionEnabled = true),
        env = baseEnv(isCallActive = true),
        isAlarmCurrentlyRinging = false,
        lastTriggeredAtMillis = null,
      )
    assertEquals(SuppressionReason.CALL_IN_PROGRESS, callReason)

    val audioWhileLockedReason =
      GuardRuleEvaluator.evaluateConnection(
        deviceAddress = neckbandMac,
        settings = armedSettings(alertWhenUnlocked = false),
        env = baseEnv(isInteractive = false, isDeviceLocked = true, isAudioPlaying = true),
        isAlarmCurrentlyRinging = false,
        lastTriggeredAtMillis = null,
      )
    assertEquals(SuppressionReason.AUDIO_PLAYING, audioWhileLockedReason)
  }

  @Test
  fun `handles overnight and daytime quiet hours accurately`() {
    val overnight = armedSettings(quietHoursEnabled = true, quietStart = 23 * 60, quietEnd = 7 * 60)
    assertTrue(GuardRuleEvaluator.isWithinQuietHours(23 * 60 + 30, overnight))
    assertTrue(GuardRuleEvaluator.isWithinQuietHours(2 * 60, overnight))
    assertFalse(GuardRuleEvaluator.isWithinQuietHours(14 * 60, overnight))

    val daytime = armedSettings(quietHoursEnabled = true, quietStart = 9 * 60, quietEnd = 17 * 60)
    assertTrue(GuardRuleEvaluator.isWithinQuietHours(12 * 60, daytime))
    assertFalse(GuardRuleEvaluator.isWithinQuietHours(18 * 60, daytime))
  }

  @Test
  fun `suppresses duplicate profile callback within cooldown or disconnected before grace`() {
    val cooldownReason =
      GuardRuleEvaluator.evaluateConnection(
        deviceAddress = neckbandMac,
        settings = armedSettings(dedupSeconds = 5),
        env = baseEnv(nowMillis = 10_000L),
        isAlarmCurrentlyRinging = false,
        lastTriggeredAtMillis = 7_500L,
      )
    assertEquals(SuppressionReason.WITHIN_DEDUP_COOLDOWN, cooldownReason)

    val disconnectedReason =
      GuardRuleEvaluator.evaluateConnection(
        deviceAddress = neckbandMac,
        settings = armedSettings(),
        env = baseEnv(),
        isAlarmCurrentlyRinging = false,
        lastTriggeredAtMillis = null,
        isStillConnected = false,
      )
    assertEquals(SuppressionReason.DISCONNECTED_BEFORE_GRACE, disconnectedReason)
  }

  @Test
  fun `fires when unlocked phone with screen ON is inside a pocket`() {
    val pocketReason =
      GuardRuleEvaluator.evaluateConnection(
        deviceAddress = neckbandMac,
        settings = armedSettings(alertWhenUnlocked = false).copy(pocketDetectionEnabled = true),
        env = baseEnv(isInteractive = true, isDeviceLocked = false, isDisplayOn = true, isPocketCovered = true),
        isAlarmCurrentlyRinging = false,
        lastTriggeredAtMillis = null,
      )
    assertEquals(SuppressionReason.NONE, pocketReason)
  }

  @Test
  fun `suppresses when screen is ON unlocked and uncovered in active use even with no media playing`() {
    val activeScreenReason =
      GuardRuleEvaluator.evaluateConnection(
        deviceAddress = neckbandMac,
        settings = armedSettings(alertWhenUnlocked = false).copy(pocketDetectionEnabled = true),
        env = baseEnv(isInteractive = true, isDeviceLocked = false, isDisplayOn = true, isPocketCovered = false),
        isAlarmCurrentlyRinging = false,
        lastTriggeredAtMillis = null,
      )
    assertEquals(SuppressionReason.PHONE_IN_ACTIVE_USE, activeScreenReason)
  }

  @Test
  fun `fires when display is in Always-On or Doze state`() {
    val dozeReason =
      GuardRuleEvaluator.evaluateConnection(
        deviceAddress = neckbandMac,
        settings = armedSettings(alertWhenUnlocked = false),
        env = baseEnv(isInteractive = true, isDeviceLocked = false, isDisplayOn = false, isPocketCovered = false),
        isAlarmCurrentlyRinging = false,
        lastTriggeredAtMillis = null,
      )
    assertEquals(SuppressionReason.NONE, dozeReason)
  }

  @Test
  fun `fires when user falls asleep and screen stays ON idle and still`() {
    val sleepIdleReason =
      GuardRuleEvaluator.evaluateConnection(
        deviceAddress = neckbandMac,
        settings = armedSettings(alertWhenUnlocked = false),
        env = baseEnv(isInteractive = true, isDeviceLocked = false, isDisplayOn = true, isPocketCovered = false, isScreenIdle = true),
        isAlarmCurrentlyRinging = false,
        lastTriggeredAtMillis = null,
      )
    assertEquals(SuppressionReason.NONE, sleepIdleReason)
  }

  @Test
  fun `auto stops active alarm when unlocked uncovered phone is used or pulled from pocket`() {
    assertTrue(
      GuardRuleEvaluator.shouldAutoStopActiveAlarm(
        alertWhenUnlocked = false,
        callSuppressionEnabled = true,
        pocketDetectionEnabled = true,
        triggeredBySleepIdle = false,
        isInteractive = true,
        isDeviceLocked = false,
        isDisplayOn = true,
        isPocketCovered = false,
        isMusicActive = false,
        isCallActive = false,
        explicitUnlockOrWakeEvent = true,
      )
    )

    // Still locked -> keep ringing
    assertFalse(
      GuardRuleEvaluator.shouldAutoStopActiveAlarm(
        alertWhenUnlocked = false,
        callSuppressionEnabled = true,
        pocketDetectionEnabled = true,
        triggeredBySleepIdle = false,
        isInteractive = true,
        isDeviceLocked = true,
        isDisplayOn = true,
        isPocketCovered = false,
        isMusicActive = false,
        isCallActive = false,
        explicitUnlockOrWakeEvent = true,
      )
    )

    // Still inside pocket -> keep ringing
    assertFalse(
      GuardRuleEvaluator.shouldAutoStopActiveAlarm(
        alertWhenUnlocked = false,
        callSuppressionEnabled = true,
        pocketDetectionEnabled = true,
        triggeredBySleepIdle = false,
        isInteractive = true,
        isDeviceLocked = false,
        isDisplayOn = true,
        isPocketCovered = true,
        isMusicActive = false,
        isCallActive = false,
      )
    )
  }

  @Test
  fun `sleep alarm stays ringing until user picks up phone or starts media or wakes screen`() {
    // Resting on bed right after sleep alarm fires -> must NOT immediately stop itself
    assertFalse(
      GuardRuleEvaluator.shouldAutoStopActiveAlarm(
        alertWhenUnlocked = false,
        callSuppressionEnabled = true,
        pocketDetectionEnabled = true,
        triggeredBySleepIdle = true,
        isInteractive = true,
        isDeviceLocked = false,
        isDisplayOn = true,
        isPocketCovered = false,
        isMusicActive = false,
        isCallActive = false,
        hasIntentionalScreenInteraction = false,
      )
    )

    // User picks up / tilts phone -> stop alarm
    assertTrue(
      GuardRuleEvaluator.shouldAutoStopActiveAlarm(
        alertWhenUnlocked = false,
        callSuppressionEnabled = true,
        pocketDetectionEnabled = true,
        triggeredBySleepIdle = true,
        isInteractive = true,
        isDeviceLocked = false,
        isDisplayOn = true,
        isPocketCovered = false,
        isMusicActive = false,
        isCallActive = false,
        hasIntentionalScreenInteraction = true,
      )
    )

    // User starts playing media -> stop alarm
    assertTrue(
      GuardRuleEvaluator.shouldAutoStopActiveAlarm(
        alertWhenUnlocked = false,
        callSuppressionEnabled = true,
        pocketDetectionEnabled = true,
        triggeredBySleepIdle = true,
        isInteractive = true,
        isDeviceLocked = false,
        isDisplayOn = true,
        isPocketCovered = false,
        isMusicActive = true,
        isCallActive = false,
      )
    )

    // alertWhenUnlocked enabled -> never auto-stop for intentional use
    assertFalse(
      GuardRuleEvaluator.shouldAutoStopActiveAlarm(
        alertWhenUnlocked = true,
        callSuppressionEnabled = true,
        pocketDetectionEnabled = true,
        triggeredBySleepIdle = false,
        isInteractive = true,
        isDeviceLocked = false,
        isDisplayOn = true,
        isPocketCovered = false,
        isMusicActive = true,
        isCallActive = true,
        hasIntentionalScreenInteraction = true,
        explicitUnlockOrWakeEvent = true,
      )
    )
  }
}
