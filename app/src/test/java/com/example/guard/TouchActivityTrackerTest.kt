package com.example.guard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchActivityTrackerTest {

  @Test
  fun `single quick tap when idle is classified as accidental and does not mark intentional use`() {
    val tracker = TouchActivityTracker()

    val result =
      tracker.recordTouchEvent(
        nowMillis = 1_000L,
        isPocketCovered = false,
        pointerCount = 1,
        dragDistanceDp = 4f,
        holdDurationMillis = 80L,
      )

    assertEquals(TouchClassification.ACCIDENTAL_SINGLE_TAP, result)
    assertFalse(tracker.hasRecentIntentionalUse(1_200L))
  }

  @Test
  fun `multi pointer palm brush is ignored as accidental`() {
    val tracker = TouchActivityTracker()

    val result =
      tracker.recordTouchEvent(
        nowMillis = 1_000L,
        isPocketCovered = false,
        pointerCount = 3,
        dragDistanceDp = 40f,
        holdDurationMillis = 700L,
      )

    assertEquals(TouchClassification.ACCIDENTAL_SINGLE_TAP, result)
    assertFalse(tracker.hasRecentIntentionalUse(1_200L))
  }

  @Test
  fun `touch while pocket or pillow covered is ignored even if dragged`() {
    val tracker = TouchActivityTracker()

    val result =
      tracker.recordTouchEvent(
        nowMillis = 1_000L,
        isPocketCovered = true,
        pointerCount = 1,
        dragDistanceDp = 60f,
        holdDurationMillis = 800L,
      )

    assertEquals(TouchClassification.IGNORED_COVERED, result)
    assertFalse(tracker.hasRecentIntentionalUse(1_200L))
  }

  @Test
  fun `deliberate scroll or drag counts immediately as intentional screen use`() {
    val tracker = TouchActivityTracker()

    val result =
      tracker.recordTouchEvent(
        nowMillis = 2_000L,
        isPocketCovered = false,
        pointerCount = 1,
        dragDistanceDp = TouchActivityTracker.DELIBERATE_DRAG_DP,
        holdDurationMillis = 150L,
      )

    assertEquals(TouchClassification.INTENTIONAL_SCREEN_USE, result)
    assertTrue(tracker.hasRecentIntentionalUse(2_500L))
  }

  @Test
  fun `deliberate hold counts immediately as intentional screen use`() {
    val tracker = TouchActivityTracker()

    val result =
      tracker.recordTouchEvent(
        nowMillis = 2_000L,
        isPocketCovered = false,
        pointerCount = 1,
        dragDistanceDp = 2f,
        holdDurationMillis = TouchActivityTracker.DELIBERATE_HOLD_MILLIS,
      )

    assertEquals(TouchClassification.INTENTIONAL_SCREEN_USE, result)
    assertTrue(tracker.hasRecentIntentionalUse(2_500L))
  }

  @Test
  fun `single tap during active usage session refreshes session instead of marking accidental`() {
    val tracker = TouchActivityTracker()

    tracker.recordTouchEvent(
      nowMillis = 1_000L,
      isPocketCovered = false,
      pointerCount = 1,
      dragDistanceDp = 25f,
      holdDurationMillis = 120L,
    )

    val followUpTap =
      tracker.recordTouchEvent(
        nowMillis = 10_000L,
        isPocketCovered = false,
        pointerCount = 1,
        dragDistanceDp = 2f,
        holdDurationMillis = 80L,
      )

    assertEquals(TouchClassification.INTENTIONAL_SCREEN_USE, followUpTap)
    assertEquals(10_000L, tracker.lastIntentionalUseTimestamp())

    // After active session expires completely, a single stray tap is ignored again
    val strayAfterIdle =
      tracker.recordTouchEvent(
        nowMillis = 10_000L + TouchActivityTracker.ACTIVE_SESSION_GRACE_MILLIS + 1_000L,
        isPocketCovered = false,
        pointerCount = 1,
        dragDistanceDp = 2f,
        holdDurationMillis = 80L,
      )
    assertEquals(TouchClassification.ACCIDENTAL_SINGLE_TAP, strayAfterIdle)
  }

  @Test
  fun `two distinct quick taps within confirmation window count as intentional screen use`() {
    val tracker = TouchActivityTracker()

    val first =
      tracker.recordTouchEvent(
        nowMillis = 1_000L,
        isPocketCovered = false,
        pointerCount = 1,
        dragDistanceDp = 3f,
        holdDurationMillis = 70L,
      )
    val second =
      tracker.recordTouchEvent(
        nowMillis = 1_500L,
        isPocketCovered = false,
        pointerCount = 1,
        dragDistanceDp = 5f,
        holdDurationMillis = 90L,
      )

    assertEquals(TouchClassification.ACCIDENTAL_SINGLE_TAP, first)
    assertEquals(TouchClassification.INTENTIONAL_SCREEN_USE, second)
    assertTrue(tracker.hasRecentIntentionalUse(2_000L))
  }

  @Test
  fun `two isolated taps too far apart remain accidental`() {
    val tracker = TouchActivityTracker()

    val first =
      tracker.recordTouchEvent(
        nowMillis = 1_000L,
        isPocketCovered = false,
        pointerCount = 1,
        dragDistanceDp = 2f,
        holdDurationMillis = 60L,
      )
    val second =
      tracker.recordTouchEvent(
        nowMillis = 1_000L + TouchActivityTracker.TAP_CONFIRM_WINDOW_MILLIS + 200L,
        isPocketCovered = false,
        pointerCount = 1,
        dragDistanceDp = 2f,
        holdDurationMillis = 60L,
      )

    assertEquals(TouchClassification.ACCIDENTAL_SINGLE_TAP, first)
    assertEquals(TouchClassification.ACCIDENTAL_SINGLE_TAP, second)
    assertFalse(tracker.hasRecentIntentionalUse(15_000L))
  }

  @Test
  fun `system usage events handle throttled interactions across apps and app switches`() {
    val tracker = TouchActivityTracker()

    val singleInteraction =
      tracker.recordSystemUsageEvent(
        nowMillis = 1_000L,
        isPocketCovered = false,
        isAppSwitch = false,
        isUnlockEvent = false,
      )
    assertEquals(TouchClassification.ACCIDENTAL_SINGLE_TAP, singleInteraction)
    assertFalse(tracker.hasRecentIntentionalUse(1_200L))

    // Second OS-throttled interaction 10 seconds later confirms intentional browsing/reading
    val secondInteraction =
      tracker.recordSystemUsageEvent(
        nowMillis = 11_000L,
        isPocketCovered = false,
        isAppSwitch = false,
        isUnlockEvent = false,
      )
    assertEquals(TouchClassification.INTENTIONAL_SCREEN_USE, secondInteraction)
    assertTrue(tracker.hasRecentIntentionalUse(11_500L))

    tracker.reset()
    val appSwitch =
      tracker.recordSystemUsageEvent(
        nowMillis = 30_000L,
        isPocketCovered = false,
        isAppSwitch = true,
        isUnlockEvent = false,
      )
    assertEquals(TouchClassification.INTENTIONAL_SCREEN_USE, appSwitch)
    assertTrue(tracker.hasRecentIntentionalUse(30_500L))
  }

  @Test
  fun `single tap stops ringing alarm when uncovered and throttled OS user interaction counts immediately`() {
    val tracker = TouchActivityTracker()

    val ringingTap =
      tracker.recordTouchEvent(
        nowMillis = 5_000L,
        isPocketCovered = false,
        pointerCount = 1,
        dragDistanceDp = 2f,
        holdDurationMillis = 50L,
        allowSingleTap = true,
      )
    assertEquals(TouchClassification.INTENTIONAL_SCREEN_USE, ringingTap)
    assertTrue(tracker.hasRecentIntentionalUse(5_200L))

    // Covered pocket tap must still be ignored even when alarm is ringing
    tracker.reset()
    val coveredTap =
      tracker.recordTouchEvent(
        nowMillis = 6_000L,
        isPocketCovered = true,
        pointerCount = 1,
        dragDistanceDp = 20f,
        holdDurationMillis = 100L,
        allowSingleTap = true,
      )
    assertEquals(TouchClassification.IGNORED_COVERED, coveredTap)

    // Unlocked uncovered OS USER_INTERACTION event counts immediately
    val osInteraction =
      tracker.recordSystemUsageEvent(
        nowMillis = 8_000L,
        isPocketCovered = false,
        isAppSwitch = false,
        isUnlockEvent = false,
        treatInteractionAsIntentional = true,
      )
    assertEquals(TouchClassification.INTENTIONAL_SCREEN_USE, osInteraction)
    assertEquals(8_000L, tracker.lastIntentionalUseTimestamp())
  }
}
