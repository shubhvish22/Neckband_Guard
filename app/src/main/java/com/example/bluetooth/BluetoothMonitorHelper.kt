package com.example.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.guard.AlarmStateHolder
import com.example.service.BluetoothGuardService
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Immutable
data class PairedBluetoothDevice(
  val name: String,
  val address: String,
  val categoryLabel: String,
  val isConnected: Boolean,
)

object BluetoothMonitorHelper {

  private const val TAG = "BluetoothGuard"

  fun debugLog(message: String) {
    if (BuildConfig.DEBUG) {
      Log.d(TAG, message)
    }
  }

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
    return try {
      getBluetoothAdapter(context)?.isEnabled == true
    } catch (_: SecurityException) {
      false
    } catch (_: Exception) {
      false
    }
  }

  fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    return try {
      val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
      pm.isIgnoringBatteryOptimizations(context.packageName)
    } catch (_: Exception) {
      false
    }
  }

  fun hasUsageStatsPermission(context: Context): Boolean {
    return try {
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
      mode == AppOpsManager.MODE_ALLOWED
    } catch (_: Exception) {
      false
    }
  }

  @SuppressLint("MissingPermission")
  fun getPairedDevices(
    context: Context,
    extraConnectedAddresses: Set<String> = emptySet(),
  ): List<PairedBluetoothDevice> {
    if (!hasBluetoothConnectPermission(context)) return emptyList()
    val adapter = getBluetoothAdapter(context) ?: return emptyList()
    val bonded =
      try {
        adapter.bondedDevices
      } catch (_: SecurityException) {
        return emptyList()
      } catch (_: Exception) {
        return emptyList()
      } ?: return emptyList()

    val connectedMap = AlarmStateHolder.state.value.connectedDevices

    return bonded
      .mapNotNull { device ->
        val addr = device.address?.uppercase()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val displayName =
          try {
            device.name?.takeIf { it.isNotBlank() }
          } catch (_: SecurityException) {
            null
          } ?: addr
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
      .sortedWith(
        compareByDescending<PairedBluetoothDevice> { it.isConnected }
          .thenBy { it.name.lowercase() }
      )
  }

  @SuppressLint("MissingPermission")
  suspend fun fetchConnectedAudioDevices(context: Context): Map<String, String> =
    withContext(Dispatchers.IO) {
      if (!hasBluetoothConnectPermission(context)) return@withContext emptyMap()
      val adapter = getBluetoothAdapter(context) ?: return@withContext emptyMap()
      val enabled =
        try {
          adapter.isEnabled
        } catch (_: SecurityException) {
          false
        }
      if (!enabled) return@withContext emptyMap()

      val profiles =
        buildList {
          add(BluetoothProfile.A2DP)
          add(BluetoothProfile.HEADSET)
          if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
              runCatching { adapter.isLeAudioSupported == BluetoothStatusCodes.FEATURE_SUPPORTED }
                .getOrDefault(false)
          ) {
            add(BluetoothProfile.LE_AUDIO)
          }
        }

      val perProfileDevices =
        coroutineScope {
          profiles.map { profile ->
            async { queryProfileConnectedDevices(context, adapter, profile) }
          }.awaitAll()
        }

      val result = linkedMapOf<String, String>()
      for (devices in perProfileDevices) {
        for (device in devices) {
          val addr = device.address?.uppercase() ?: continue
          val name =
            try {
              device.name?.takeIf { it.isNotBlank() }
            } catch (_: SecurityException) {
              null
            } ?: addr
          result[addr] = name
        }
      }
      result.toMap()
    }

  @SuppressLint("MissingPermission")
  private suspend fun queryProfileConnectedDevices(
    context: Context,
    adapter: BluetoothAdapter,
    profile: Int,
  ): List<BluetoothDevice> {
    if (!hasBluetoothConnectPermission(context)) return emptyList()
    return withTimeoutOrNull(700L) {
      suspendCancellableCoroutine { cont ->
        val closed = AtomicBoolean(false)
        val listener =
          object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profileId: Int, proxy: BluetoothProfile) {
              val connected =
                try {
                  if (hasBluetoothConnectPermission(context)) {
                    proxy.connectedDevices
                  } else {
                    emptyList()
                  }
                } catch (_: SecurityException) {
                  emptyList()
                } catch (_: Exception) {
                  emptyList()
                }
              if (closed.compareAndSet(false, true)) {
                try {
                  adapter.closeProfileProxy(profileId, proxy)
                } catch (_: SecurityException) {
                } catch (_: Exception) {
                }
              }
              if (cont.isActive) {
                cont.resume(connected)
              }
            }

            override fun onServiceDisconnected(profileId: Int) = Unit
          }

        val requested =
          try {
            adapter.getProfileProxy(context.applicationContext, listener, profile)
          } catch (_: SecurityException) {
            false
          } catch (_: Exception) {
            false
          }
        if (!requested && cont.isActive) {
          cont.resume(emptyList())
        }
      }
    } ?: emptyList()
  }

  @SuppressLint("MissingPermission")
  private fun resolveDeviceCategory(device: BluetoothDevice): String {
    val major =
      try {
        device.bluetoothClass?.majorDeviceClass
      } catch (_: SecurityException) {
        null
      }
    return when (major) {
      BluetoothClass.Device.Major.AUDIO_VIDEO -> "Headphones / Speaker"
      BluetoothClass.Device.Major.WEARABLE -> "Watch / Band"
      BluetoothClass.Device.Major.PHONE -> "Phone"
      BluetoothClass.Device.Major.COMPUTER -> "Computer"
      BluetoothClass.Device.Major.PERIPHERAL -> "Accessory"
      else -> "Bluetooth Device"
    }
  }

  private fun isDeviceConnectedReflective(device: BluetoothDevice): Boolean {
    return try {
      val method = device.javaClass.getMethod("isConnected")
      method.invoke(device) as? Boolean ?: false
    } catch (_: Exception) {
      false
    }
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
        putExtra(BluetoothGuardService.EXTRA_EXPECTS_FOREGROUND, true)
      }
    return try {
      if (AlarmStateHolder.state.value.isServiceRunning) {
        context.startService(intent)
      } else {
        ContextCompat.startForegroundService(context, intent)
      }
      true
    } catch (e: SecurityException) {
      debugLog("Foreground service start blocked by permission: ${e.javaClass.simpleName}")
      false
    } catch (e: IllegalStateException) {
      debugLog("Foreground service start restricted in background: ${e.javaClass.simpleName}")
      false
    }
  }

  fun stopGuardService(context: Context) {
    try {
      val intent = Intent(context, BluetoothGuardService::class.java)
      context.stopService(intent)
    } catch (_: SecurityException) {
    } catch (_: IllegalStateException) {
    }
  }

  fun sendServiceAction(context: Context, action: String) {
    if (!hasBluetoothConnectPermission(context) || !isBluetoothEnabled(context)) {
      stopGuardService(context)
      return
    }
    val serviceRunning = AlarmStateHolder.state.value.isServiceRunning
    val passiveOrStopAction =
      action == BluetoothGuardService.ACTION_USER_USING_PHONE ||
        action == BluetoothGuardService.ACTION_REPORT_TOUCH ||
        action == BluetoothGuardService.ACTION_STOP_ALARM ||
        action == BluetoothGuardService.ACTION_SNOOZE_ALARM ||
        action == BluetoothGuardService.ACTION_DISARM_GUARD

    if (!serviceRunning && passiveOrStopAction) {
      if (action == BluetoothGuardService.ACTION_STOP_ALARM || action == BluetoothGuardService.ACTION_SNOOZE_ALARM) {
        AlarmStateHolder.clearActiveAlarm()
      }
      return
    }

    val intent = Intent(context, BluetoothGuardService::class.java).apply { this.action = action }
    try {
      if (serviceRunning) {
        context.startService(intent)
      } else if (canStartGuardService(context)) {
        intent.putExtra(BluetoothGuardService.EXTRA_EXPECTS_FOREGROUND, true)
        ContextCompat.startForegroundService(context, intent)
      }
    } catch (e: SecurityException) {
      debugLog("Service action blocked by permission: ${e.javaClass.simpleName}")
    } catch (e: IllegalStateException) {
      debugLog("Service action blocked in current state: ${e.javaClass.simpleName}")
    }
  }

  fun sendInAppTouch(
    context: Context,
    pointerCount: Int,
    dragDistanceDp: Float,
    holdDurationMillis: Long,
  ) {
    if (!AlarmStateHolder.state.value.isServiceRunning || !canStartGuardService(context)) return
    val intent =
      Intent(context, BluetoothGuardService::class.java).apply {
        action = BluetoothGuardService.ACTION_REPORT_TOUCH
        putExtra(BluetoothGuardService.EXTRA_POINTER_COUNT, pointerCount.coerceIn(1, 20))
        putExtra(
          BluetoothGuardService.EXTRA_DRAG_DP,
          if (dragDistanceDp.isFinite()) dragDistanceDp.coerceIn(0f, 10_000f) else 0f,
        )
        putExtra(
          BluetoothGuardService.EXTRA_HOLD_MILLIS,
          holdDurationMillis.coerceIn(0L, 60_000L),
        )
      }
    try {
      context.startService(intent)
    } catch (_: SecurityException) {
    } catch (_: IllegalStateException) {
    }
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
