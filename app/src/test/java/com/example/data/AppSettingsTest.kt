package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AppSettingsTest {

  @Test
  fun `effectiveStatus reflects armed, disarmed, and snoozed states accurately`() {
    val now = 1_000_000L

    val disarmed = AppSettings(isGuardArmed = false, snoozeUntilMillis = now + 60_000L)
    assertEquals(GuardStatus.DISARMED, disarmed.effectiveStatus(now))

    val snoozed = AppSettings(isGuardArmed = true, snoozeUntilMillis = now + 60_000L)
    assertEquals(GuardStatus.SNOOZED, snoozed.effectiveStatus(now))
    assertEquals(60_000L, snoozed.remainingSnoozeMillis(now))

    val expiredSnooze = AppSettings(isGuardArmed = true, snoozeUntilMillis = now - 1L)
    assertEquals(GuardStatus.ARMED, expiredSnooze.effectiveStatus(now))
    assertEquals(0L, expiredSnooze.remainingSnoozeMillis(now))
  }
}
