package com.example.guard

enum class TouchClassification {
  IGNORED_COVERED,
  ACCIDENTAL_SINGLE_TAP,
  INTENTIONAL_SCREEN_USE,
}

class TouchActivityTracker {

  private val recentTapMillis = ArrayDeque<Long>()
  private var lastIntentionalUseMillis: Long = 0L

  @Synchronized
  fun recordTouchEvent(
    nowMillis: Long,
    isPocketCovered: Boolean,
    pointerCount: Int,
    dragDistanceDp: Float,
    holdDurationMillis: Long,
    allowSingleTap: Boolean = false,
  ): TouchClassification {
    if (isPocketCovered) {
      recentTapMillis.clear()
      return TouchClassification.IGNORED_COVERED
    }

    if (pointerCount >= 3) {
      return TouchClassification.ACCIDENTAL_SINGLE_TAP
    }

    if (
      allowSingleTap ||
        dragDistanceDp >= DELIBERATE_DRAG_DP ||
        holdDurationMillis >= DELIBERATE_HOLD_MILLIS
    ) {
      recentTapMillis.clear()
      lastIntentionalUseMillis = nowMillis
      return TouchClassification.INTENTIONAL_SCREEN_USE
    }

    if (hasRecentIntentionalUse(nowMillis, ACTIVE_SESSION_GRACE_MILLIS)) {
      recentTapMillis.clear()
      lastIntentionalUseMillis = nowMillis
      return TouchClassification.INTENTIONAL_SCREEN_USE
    }

    return recordDiscreteInteraction(nowMillis, TAP_CONFIRM_WINDOW_MILLIS)
  }

  @Synchronized
  fun recordSystemUsageEvent(
    nowMillis: Long,
    isPocketCovered: Boolean,
    isAppSwitch: Boolean,
    isUnlockEvent: Boolean,
    treatInteractionAsIntentional: Boolean = false,
  ): TouchClassification {
    if (isPocketCovered) {
      recentTapMillis.clear()
      return TouchClassification.IGNORED_COVERED
    }

    if (isAppSwitch || isUnlockEvent || treatInteractionAsIntentional) {
      recentTapMillis.clear()
      lastIntentionalUseMillis = nowMillis
      return TouchClassification.INTENTIONAL_SCREEN_USE
    }

    if (hasRecentIntentionalUse(nowMillis, ACTIVE_SESSION_GRACE_MILLIS)) {
      recentTapMillis.clear()
      lastIntentionalUseMillis = nowMillis
      return TouchClassification.INTENTIONAL_SCREEN_USE
    }

    return recordDiscreteInteraction(nowMillis, SYSTEM_INTERACTION_CONFIRM_WINDOW_MILLIS)
  }

  @Synchronized
  fun markIntentionalUse(nowMillis: Long) {
    recentTapMillis.clear()
    lastIntentionalUseMillis = nowMillis
  }

  @Synchronized
  fun hasRecentIntentionalUse(nowMillis: Long, windowMillis: Long = INTENTIONAL_WINDOW_MILLIS): Boolean {
    return lastIntentionalUseMillis > 0L && (nowMillis - lastIntentionalUseMillis) < windowMillis
  }

  @Synchronized
  fun lastIntentionalUseTimestamp(): Long = lastIntentionalUseMillis

  @Synchronized
  fun reset() {
    recentTapMillis.clear()
    lastIntentionalUseMillis = 0L
  }

  private fun recordDiscreteInteraction(
    nowMillis: Long,
    confirmWindowMillis: Long,
  ): TouchClassification {
    while (recentTapMillis.isNotEmpty() && (nowMillis - recentTapMillis.first()) > confirmWindowMillis) {
      recentTapMillis.removeFirst()
    }
    if (recentTapMillis.isEmpty() || (nowMillis - recentTapMillis.last()) >= MIN_DISTINCT_TAP_GAP_MILLIS) {
      recentTapMillis.addLast(nowMillis)
    }
    return if (recentTapMillis.size >= 2) {
      recentTapMillis.clear()
      lastIntentionalUseMillis = nowMillis
      TouchClassification.INTENTIONAL_SCREEN_USE
    } else {
      TouchClassification.ACCIDENTAL_SINGLE_TAP
    }
  }

  companion object {
    const val DELIBERATE_DRAG_DP = 18f
    const val DELIBERATE_HOLD_MILLIS = 450L
    const val TAP_CONFIRM_WINDOW_MILLIS = 10_000L
    const val SYSTEM_INTERACTION_CONFIRM_WINDOW_MILLIS = 35_000L
    const val ACTIVE_SESSION_GRACE_MILLIS = 25_000L
    const val MIN_DISTINCT_TAP_GAP_MILLIS = 120L
    const val INTENTIONAL_WINDOW_MILLIS = 15_000L
  }
}
