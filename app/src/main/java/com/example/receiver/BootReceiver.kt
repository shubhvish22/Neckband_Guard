package com.example.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.bluetooth.BluetoothMonitorHelper
import com.example.data.SettingsRepository
import com.example.service.BluetoothGuardTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class BootReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context?, intent: Intent?) {
    val safeContext = context ?: return
    val action = intent?.action ?: return
    if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
      return
    }

    val pendingResult = goAsync()
    val appContext = safeContext.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    scope.launch {
      try {
        withTimeoutOrNull(8_000L) {
          val repo = SettingsRepository(appContext)
          val settings = repo.getCurrentSettings()
          if (settings.isGuardArmed && BluetoothMonitorHelper.canStartGuardService(appContext)) {
            BluetoothMonitorHelper.startGuardServiceIfReady(appContext)
          }
          BluetoothGuardTileService.requestTileSync(appContext)
        }
      } finally {
        runCatching { pendingResult.finish() }
        scope.cancel()
      }
    }
  }
}
