package com.example.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.guard.AlarmStateHolder
import com.example.service.BluetoothGuardService
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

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

  fun hasUsageStatsPermission(context: Context): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
    val mode =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        appOps.unsafeCheckOpNoThrow(
          AppOpsManager.OPSTR_GET_USAGE_STATS,
          Process.myUid(),
          context.packageName,
        )
      } else {
        @Suppress("DEPRECATION")
        appOps.checkOpNoThrow(
          AppOpsManager.OPSTR_GET_USAGE_STATS,
          Process.myUid(),
          context.packageName,
        )
      }
    return mode == AppOpsManager.MODE_ALLOWED
  }

  @SuppressLint("MissingPermission")
  fun getPairedDevices(
    context: Context,
    extraConnectedAddresses: Set<String> = emptySet(),
  ): List<PairedBluetoothDevice> {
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
        val connectedByProxy = addr in extraConnectedAddresses
        PairedBluetoothDevice(
          name = displayName,
          address = addr,
          categoryLabel = resolveDeviceCategory(device),
          isConnected = connectedByReflection || connectedByEvents || connectedByProxy,
        )
      }
      .sortedWith(compareByDescending<PairedBluetoothDevice> { it.isConnected }.thenBy { it.name.lowercase() })
  }

  @SuppressLint("MissingPermission")
  suspend fun fetchConnectedAudioDevices(context: Context): Map<String, String> {
    if (!hasBluetoothConnectPermission(context)) return emptyMap()
    val adapter = getBluetoothAdapter(context) ?: return emptyMap()
    if (!adapter.isEnabled) return emptyMap()

    val profiles =
      buildList {
        add(BluetoothProfile.A2DP)
        add(BluetoothProfile.HEADSET)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          add(BluetoothProfile.LE_AUDIO)
        }
      }

    val result = linkedMapOf<String, String>()
    for (profile in profiles) {
      val devices = queryProfileConnectedDevices(context, adapter, profile)
      for (device in devices) {
        val addr = device.address?.uppercase() ?: continue
        val name = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: addr
        result[addr] = name
      }
    }
    return result
  }

  @SuppressLint("MissingPermission")
  private suspend fun queryProfileConnectedDevices(
    context: Context,
    adapter: BluetoothAdapter,
    profile: Int,
  ): List<BluetoothDevice> {
    return withTimeoutOrNull(1200L) {
      suspendCancellableCoroutine { cont ->
        var closed = false
        val listener =
          object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profileId: Int, proxy: BluetoothProfile) {
              val connected = runCatching { proxy.connectedDevices }.getOrDefault(emptyList())
              if (!closed) {
                closed = true
                runCatching { adapter.closeProfileProxy(profileId, proxy) }
              }
              if (cont.isActive) {
                cont.resume(connected)
              }
            }

            override fun onServiceDisconnected(profileId: Int) = Unit
          }

        val requested =
          runCatching { adapter.getProfileProxy(context.applicationContext, listener, profile) }
            .getOrDefault(false)
        if (!requested && cont.isActive) {
          cont.resume(emptyList())
        }
      }
    } ?: emptyList()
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

  fun sendInAppTouch(
    context: Context,
    pointerCount: Int,
    dragDistanceDp: Float,
    holdDurationMillis: Long,
  ) {
    if (!canStartGuardService(context)) return
    val intent =
      Intent(context, BluetoothGuardService::class.java).apply {
        action = BluetoothGuardService.ACTION_REPORT_TOUCH
        putExtra(BluetoothGuardService.EXTRA_POINTER_COUNT, pointerCount)
        putExtra(BluetoothGuardService.EXTRA_DRAG_DP, dragDistanceDp)
        putExtra(BluetoothGuardService.EXTRA_HOLD_MILLIS, holdDurationMillis)
      }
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

  fun usageAccessSettingsIntent(): Intent {
    return Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
  }
}
