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

data class ServiceRuntimeState(
  val isServiceRunning: Boolean = false,
  val activeAlarm: ActiveAlarmState = ActiveAlarmState(),
  val pendingGrace: PendingGraceState? = null,
  val connectedDevices: Map<String, String> = emptyMap(),
  val lastSuppressionReason: SuppressionReason? = null,
)

object AlarmStateHolder {
  private val _state = MutableStateFlow(ServiceRuntimeState())
  val state: StateFlow<ServiceRuntimeState> = _state.asStateFlow()

  fun setServiceRunning(running: Boolean) {
    _state.update { current ->
      if (running) {
        current.copy(isServiceRunning = true)
      } else {
        ServiceRuntimeState(isServiceRunning = false)
      }
    }
  }

  fun setPendingGrace(pendingGrace: PendingGraceState?) {
    _state.update { it.copy(pendingGrace = pendingGrace) }
  }

  fun setActiveAlarm(activeAlarm: ActiveAlarmState) {
    _state.update { it.copy(activeAlarm = activeAlarm, pendingGrace = null) }
  }

  fun clearActiveAlarm() {
    _state.update { it.copy(activeAlarm = ActiveAlarmState()) }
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
      current.copy(connectedDevices = current.connectedDevices - normalized)
    }
  }

  fun setLastSuppressionReason(reason: SuppressionReason?) {
    _state.update { it.copy(lastSuppressionReason = reason) }
  }
}
