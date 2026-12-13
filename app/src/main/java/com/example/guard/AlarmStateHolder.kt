package com.example.guard

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@Immutable
data class ActiveAlarmState(
  val isRinging: Boolean = false,
  val deviceName: String = "",
  val deviceAddress: String = "",
  val triggeredAtMillis: Long = 0L,
)

@Immutable
data class PendingGraceState(
  val deviceName: String,
  val deviceAddress: String,
  val remainingSeconds: Int,
  val endsAtMillis: Long = 0L,
)

@Immutable
data class IdleWatchdogState(
  val deviceName: String,
  val deviceAddress: String,
  val idleSeconds: Int,
  val targetSeconds: Int,
  val startedAtMillis: Long = System.currentTimeMillis(),
  val isPausedByAudioOrCall: Boolean = false,
  val isScreenTouched: Boolean = false,
  val accidentalTouchIgnored: Boolean = false,
)

@Immutable
data class ServiceRuntimeState(
  val isServiceRunning: Boolean = false,
  val activeAlarm: ActiveAlarmState = ActiveAlarmState(),
  val pendingGrace: PendingGraceState? = null,
  val idleWatchdog: IdleWatchdogState? = null,
  val connectedDevices: Map<String, String> = emptyMap(),
  val lastSuppressionReason: SuppressionReason? = null,
  val liveStatusMessage: String = "Ready",
  val lastStatusUpdatedMillis: Long = 0L,
  val lastAccidentalTouchIgnoredMillis: Long = 0L,
)

object AlarmStateHolder {
  private val _state = MutableStateFlow(ServiceRuntimeState())
  val state: StateFlow<ServiceRuntimeState> = _state.asStateFlow()

  fun setServiceRunning(running: Boolean) {
    val now = System.currentTimeMillis()
    _state.update { current ->
      if (running) {
        current.copy(
          isServiceRunning = true,
          liveStatusMessage = "Watching for accidental Bluetooth connections",
          lastStatusUpdatedMillis = now,
        )
      } else {
        ServiceRuntimeState(
          isServiceRunning = false,
          liveStatusMessage = "Protection is turned off",
          lastStatusUpdatedMillis = now,
        )
      }
    }
  }

  fun setPendingGrace(pendingGrace: PendingGraceState?) {
    val now = System.currentTimeMillis()
    _state.update { current ->
      val msg =
        if (pendingGrace != null) {
          "Waiting ${pendingGrace.remainingSeconds}s before ringing (${pendingGrace.deviceName})"
        } else {
          current.liveStatusMessage
        }
      current.copy(
        pendingGrace = pendingGrace,
        idleWatchdog = if (pendingGrace != null) null else current.idleWatchdog,
        liveStatusMessage = msg,
        lastStatusUpdatedMillis = now,
      )
    }
  }

  fun setIdleWatchdog(watchdog: IdleWatchdogState?) {
    val now = System.currentTimeMillis()
    _state.update { current ->
      val msg =
        when {
          watchdog == null -> current.liveStatusMessage
          watchdog.isPausedByAudioOrCall ->
            "Sound or call playing — sleep alarm paused (${watchdog.deviceName})"
          watchdog.isScreenTouched ->
            "Phone in use — sleep timer reset (${watchdog.deviceName})"
          watchdog.accidentalTouchIgnored ->
            "Quick bump ignored — still watching (${watchdog.deviceName})"
          else ->
            "Watching if phone sits unused for ${watchdog.targetSeconds}s (${watchdog.deviceName})"
        }
      current.copy(
        idleWatchdog = watchdog,
        liveStatusMessage = msg,
        lastStatusUpdatedMillis = now,
      )
    }
  }

  fun recordAccidentalTouchIgnored(note: String = "Quick accidental tap ignored") {
    val now = System.currentTimeMillis()
    _state.update { current ->
      val updatedWatchdog =
        current.idleWatchdog?.copy(
          isScreenTouched = false,
          accidentalTouchIgnored = true,
        )
      current.copy(
        idleWatchdog = updatedWatchdog,
        lastAccidentalTouchIgnoredMillis = now,
        liveStatusMessage = note,
        lastStatusUpdatedMillis = now,
      )
    }
  }

  fun setActiveAlarm(activeAlarm: ActiveAlarmState) {
    val now = System.currentTimeMillis()
    _state.update {
      it.copy(
        activeAlarm = activeAlarm,
        pendingGrace = null,
        idleWatchdog = null,
        liveStatusMessage = "ALARM RINGING — ${activeAlarm.deviceName}",
        lastStatusUpdatedMillis = now,
      )
    }
  }

  fun clearActiveAlarm(statusMessage: String = "Alarm stopped — still watching") {
    val now = System.currentTimeMillis()
    _state.update {
      it.copy(
        activeAlarm = ActiveAlarmState(),
        liveStatusMessage = statusMessage,
        lastStatusUpdatedMillis = now,
      )
    }
  }

  fun markDeviceConnected(address: String, name: String) {
    val normalized = address.trim().uppercase()
    if (normalized.isEmpty()) return
    _state.update { current ->
      current.copy(connectedDevices = (current.connectedDevices + (normalized to name)).toMap())
    }
  }

  fun markDeviceDisconnected(address: String) {
    val normalized = address.trim().uppercase()
    _state.update { current ->
      val clearedWatchdog =
        if (current.idleWatchdog?.deviceAddress == normalized) null else current.idleWatchdog
      current.copy(
        connectedDevices = (current.connectedDevices - normalized).toMap(),
        idleWatchdog = clearedWatchdog,
      )
    }
  }

  fun setLastSuppressionReason(reason: SuppressionReason?, customMessage: String? = null) {
    val now = System.currentTimeMillis()
    _state.update { current ->
      current.copy(
        lastSuppressionReason = reason,
        liveStatusMessage = customMessage ?: current.liveStatusMessage,
        lastStatusUpdatedMillis = now,
      )
    }
  }

  fun setLiveStatusMessage(message: String) {
    val now = System.currentTimeMillis()
    _state.update {
      it.copy(
        liveStatusMessage = message,
        lastStatusUpdatedMillis = now,
      )
    }
  }
}
