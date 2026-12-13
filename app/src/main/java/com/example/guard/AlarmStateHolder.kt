package com.example.guard

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class ActiveAlarmState(
  val isRinging: Boolean = false,
  val deviceName: String = "",
  val deviceAddress: String = "",
  val triggeredAtMillis: Long = 0L,
)

data class PendingGraceState(
  val deviceName: String,
  val deviceAddress: String,
  val remainingSeconds: Int,
)

data class IdleWatchdogState(
  val deviceName: String,
  val deviceAddress: String,
  val idleSeconds: Int,
  val targetSeconds: Int,
  val isPausedByAudioOrCall: Boolean = false,
  val isScreenTouched: Boolean = false,
  val accidentalTouchIgnored: Boolean = false,
)

data class ServiceRuntimeState(
  val isServiceRunning: Boolean = false,
  val activeAlarm: ActiveAlarmState = ActiveAlarmState(),
  val pendingGrace: PendingGraceState? = null,
  val idleWatchdog: IdleWatchdogState? = null,
  val connectedDevices: Map<String, String> = emptyMap(),
  val lastSuppressionReason: SuppressionReason? = null,
  val liveStatusMessage: String = "Standing by",
  val lastStatusUpdatedMillis: Long = 0L,
  val lastAccidentalTouchIgnoredMillis: Long = 0L,
)

object AlarmStateHolder {
  private val _state = MutableStateFlow(ServiceRuntimeState())
  val state: StateFlow<ServiceRuntimeState> = _state.asStateFlow()

  fun setServiceRunning(running: Boolean) {
    _state.update { current ->
      if (running) {
        current.copy(
          isServiceRunning = true,
          liveStatusMessage = "Monitoring Bluetooth connections",
          lastStatusUpdatedMillis = System.currentTimeMillis(),
        )
      } else {
        ServiceRuntimeState(
          isServiceRunning = false,
          liveStatusMessage = "Guard service stopped",
          lastStatusUpdatedMillis = System.currentTimeMillis(),
        )
      }
    }
  }

  fun setPendingGrace(pendingGrace: PendingGraceState?) {
    _state.update { current ->
      val msg =
        if (pendingGrace != null) {
          "Grace delay: ${pendingGrace.remainingSeconds}s before alarm (${pendingGrace.deviceName})"
        } else {
          current.liveStatusMessage
        }
      current.copy(
        pendingGrace = pendingGrace,
        idleWatchdog = if (pendingGrace != null) null else current.idleWatchdog,
        liveStatusMessage = msg,
        lastStatusUpdatedMillis = System.currentTimeMillis(),
      )
    }
  }

  fun setIdleWatchdog(watchdog: IdleWatchdogState?) {
    _state.update { current ->
      val msg =
        when {
          watchdog == null -> current.liveStatusMessage
          watchdog.isPausedByAudioOrCall ->
            "Audio/call active — sleep timer paused (${watchdog.deviceName})"
          watchdog.isScreenTouched ->
            "Screen touched intentionally — sleep timer reset (${watchdog.deviceName})"
          watchdog.accidentalTouchIgnored ->
            "Accidental touch ignored — idle ${watchdog.idleSeconds}s / ${watchdog.targetSeconds}s (${watchdog.deviceName})"
          else ->
            "No screen touch — ${watchdog.idleSeconds}s / ${watchdog.targetSeconds}s (${watchdog.deviceName})"
        }
      current.copy(
        idleWatchdog = watchdog,
        liveStatusMessage = msg,
        lastStatusUpdatedMillis = System.currentTimeMillis(),
      )
    }
  }

  fun recordAccidentalTouchIgnored(note: String = "Single accidental touch ignored") {
    val now = System.currentTimeMillis()
    _state.update { current ->
      current.copy(
        lastAccidentalTouchIgnoredMillis = now,
        liveStatusMessage = note,
        lastStatusUpdatedMillis = now,
      )
    }
  }

  fun setActiveAlarm(activeAlarm: ActiveAlarmState) {
    _state.update {
      it.copy(
        activeAlarm = activeAlarm,
        pendingGrace = null,
        idleWatchdog = null,
        liveStatusMessage = "ALARM RINGING — ${activeAlarm.deviceName}",
        lastStatusUpdatedMillis = System.currentTimeMillis(),
      )
    }
  }

  fun clearActiveAlarm(statusMessage: String = "Alarm stopped — monitoring active") {
    _state.update {
      it.copy(
        activeAlarm = ActiveAlarmState(),
        liveStatusMessage = statusMessage,
        lastStatusUpdatedMillis = System.currentTimeMillis(),
      )
    }
  }

  fun markDeviceConnected(address: String, name: String) {
    val normalized = address.uppercase()
    _state.update { current ->
      current.copy(connectedDevices = current.connectedDevices + (normalized to name))
    }
  }

  fun markDeviceDisconnected(address: String) {
    val normalized = address.uppercase()
    _state.update { current ->
      val clearedWatchdog =
        if (current.idleWatchdog?.deviceAddress == normalized) null else current.idleWatchdog
      current.copy(
        connectedDevices = current.connectedDevices - normalized,
        idleWatchdog = clearedWatchdog,
      )
    }
  }

  fun setLastSuppressionReason(reason: SuppressionReason?, customMessage: String? = null) {
    _state.update { current ->
      current.copy(
        lastSuppressionReason = reason,
        liveStatusMessage = customMessage ?: current.liveStatusMessage,
        lastStatusUpdatedMillis = System.currentTimeMillis(),
      )
    }
  }

  fun setLiveStatusMessage(message: String) {
    _state.update {
      it.copy(
        liveStatusMessage = message,
        lastStatusUpdatedMillis = System.currentTimeMillis(),
      )
    }
  }
}
