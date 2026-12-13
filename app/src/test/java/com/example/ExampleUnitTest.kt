package com.example

import com.example.ui.components.formatDurationMillis
import com.example.ui.components.formatTimeOfDay
import org.junit.Assert.assertEquals
import org.junit.Test

class FormattingUtilsTest {

  @Test
  fun `formatDurationMillis formats minutes and hours cleanly`() {
    assertEquals("00:00", formatDurationMillis(0L))
    assertEquals("00:45", formatDurationMillis(45_000L))
    assertEquals("05:12", formatDurationMillis(312_000L))
    assertEquals("01:05:09", formatDurationMillis(3_909_000L))
  }

  @Test
  fun `formatTimeOfDay formats 12-hour AM and PM strings properly`() {
    assertEquals("12:00 AM", formatTimeOfDay(0))
    assertEquals("7:30 AM", formatTimeOfDay(7 * 60 + 30))
    assertEquals("12:05 PM", formatTimeOfDay(12 * 60 + 5))
    assertEquals("11:45 PM", formatTimeOfDay(23 * 60 + 45))
    assertEquals("12:00 AM", formatTimeOfDay(1440))
  }
}
