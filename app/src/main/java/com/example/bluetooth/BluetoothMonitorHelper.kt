package com.example.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.guard.AlarmStateHolder
import com.example.service.BluetoothGuardService

data class PairedBluetoothDevice(
  val name: String,
  val address: String,
  val categoryLabel: String,
  val isConnected: Boolean,
)

object BluetoothMonitorHelper {

  fun hasBluetoothConnectPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
        PackageManager.PERMISSION_GRANTED
    } else {
      true
    }
  }

  fun hasPostNotificationsPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    } else {
      true
    }
  }

  fun hasAllGuardPermissions(context: Context): Boolean =
    hasBluetoothConnectPermission(context) && hasPostNotificationsPermission(context)

  fun getBluetoothAdapter(context: Context): BluetoothAdapter? {
    val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    return manager?.adapter
  }

  fun isBluetoothEnabled(context: Context): Boolean {
    return getBluetoothAdapter(context)?.isEnabled == true
  }

  fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
    return pm.isIgnoringBatteryOptimizations(context.packageName)
  }

  @SuppressLint("MissingPermission")
  fun getPairedDevices(context: Context): List<PairedBluetoothDevice> {
    if (!hasBluetoothConnectPermission(context)) return emptyList()
    val adapter = getBluetoothAdapter(context) ?: return emptyList()
    val bonded = runCatching { adapter.bondedDevices }.getOrNull() ?: return emptyList()
    val connectedMap = AlarmStateHolder.state.value.connectedDevices

    return bonded
      .map { device ->
        val addr = device.address?.uppercase().orEmpty()
        val displayName = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: addr
        val connectedByReflection = isDeviceConnectedReflective(device)
        val connectedByEvents = connectedMap.containsKey(addr)
        PairedBluetoothDevice(
          name = displayName,
          address = addr,
          categoryLabel = resolveDeviceCategory(device),
          isConnected = connectedByReflection || connectedByEvents,
        )
      }
      .sortedWith(compareByDescending<PairedBluetoothDevice> { it.isConnected }.thenBy { it.name.lowercase() })
  }

  @SuppressLint("MissingPermission")
  private fun resolveDeviceCategory(device: BluetoothDevice): String {
    val major = runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull()
    return when (major) {
      BluetoothClass.Device.Major.AUDIO_VIDEO -> "Audio / Neckband"
      BluetoothClass.Device.Major.WEARABLE -> "Wearable"
      BluetoothClass.Device.Major.PHONE -> "Phone"
      BluetoothClass.Device.Major.COMPUTER -> "Computer"
      BluetoothClass.Device.Major.PERIPHERAL -> "Peripheral"
      else -> "Bluetooth Device"
    }
  }

  private fun isDeviceConnectedReflective(device: BluetoothDevice): Boolean {
    return runCatching {
      val method = device.javaClass.getMethod("isConnected")
      method.invoke(device) as? Boolean ?: false
    }.getOrDefault(false)
  }

  fun canStartGuardService(context: Context): Boolean {
    return hasBluetoothConnectPermission(context) &&
      hasPostNotificationsPermission(context) &&
      isBluetoothEnabled(context)
  }

  fun startGuardServiceIfReady(context: Context): Boolean {
    if (!canStartGuardService(context)) return false
    val intent =
      Intent(context, BluetoothGuardService::class.java).apply {
        action = BluetoothGuardService.ACTION_START_MONITORING
      }
    ContextCompat.startForegroundService(context, intent)
    return true
  }

  fun stopGuardService(context: Context) {
    val intent = Intent(context, BluetoothGuardService::class.java)
    context.stopService(intent)
  }

  fun sendServiceAction(context: Context, action: String) {
    if (!hasBluetoothConnectPermission(context) || !isBluetoothEnabled(context)) {
      stopGuardService(context)
      return
    }
    val intent = Intent(context, BluetoothGuardService::class.java).apply { this.action = action }
    ContextCompat.startForegroundService(context, intent)
  }

  fun bluetoothSettingsIntent(): Intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS)

  fun notificationSettingsIntent(context: Context): Intent =
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
      putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }

  fun appDetailsSettingsIntent(context: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
      data = Uri.fromParts("package", context.packageName, null)
    }

  fun batteryOptimizationSettingsIntent(context: Context): Intent {
    return Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
  }
}
