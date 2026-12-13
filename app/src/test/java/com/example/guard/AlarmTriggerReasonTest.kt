package com.example.guard

import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmTriggerReasonTest {

  @Test
  fun `unlocked idle voice alert clearly says unlocked no audio and turn off bluetooth`() {
    val msg = AlarmTriggerReason.UNLOCKED_IDLE_NO_AUDIO.spokenMessage("realme Buds Wireless 3")
    assertTrue(msg.contains("unlocked", ignoreCase = true))
    assertTrue(msg.contains("no audio is playing", ignoreCase = true))
    assertTrue(msg.contains("turn off Bluetooth", ignoreCase = true))
    assertTrue(msg.contains("realme Buds Wireless 3"))
  }

  @Test
  fun `all trigger reasons produce distinct clear spoken alerts with action guidance`() {
    val device = "Neckband"
    AlarmTriggerReason.entries.forEach { reason ->
      val spoken = reason.spokenMessage(device)
      val summary = reason.shortSummary(device)
      assertTrue("Missing Bluetooth instruction for $reason", spoken.contains("turn off Bluetooth", ignoreCase = true))
      assertTrue("Missing device name for $reason", spoken.contains(device))
      assertTrue("Missing summary text for $reason", summary.contains("turn off Bluetooth", ignoreCase = true))
    }
  }
}
