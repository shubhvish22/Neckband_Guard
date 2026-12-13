package com.example.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.MainActivity
import com.example.R
import com.example.bluetooth.BluetoothMonitorHelper
import com.example.data.GuardStatus
import com.example.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class BluetoothGuardTileService : TileService() {

  companion object {
    fun requestTileSync(context: Context) {
      runCatching {
        requestListeningState(
          context,
          ComponentName(context, BluetoothGuardTileService::class.java),
        )
      }
    }
  }

  private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  override fun onStartListening() {
    super.onStartListening()
    syncTileState()
  }

  override fun onClick() {
    super.onClick()
    val repo = SettingsRepository(applicationContext)
    tileScope.launch {
      val settings = repo.getCurrentSettings()
      if (settings.isGuardArmed) {
        repo.setGuardArmed(false)
        BluetoothMonitorHelper.stopGuardService(applicationContext)
        applyTileVisuals(armed = false, snoozed = false, subtitleOverride = null)
      } else {
        if (BluetoothMonitorHelper.canStartGuardService(applicationContext)) {
          repo.setGuardArmed(true)
          BluetoothMonitorHelper.startGuardServiceIfReady(applicationContext)
          applyTileVisuals(armed = true, snoozed = false, subtitleOverride = null)
        } else {
          val reason =
            when {
              !BluetoothMonitorHelper.hasAllGuardPermissions(applicationContext) -> "Tap to allow"
              !BluetoothMonitorHelper.isBluetoothEnabled(applicationContext) -> "Bluetooth off"
              else -> "Setup needed"
            }
          applyTileVisuals(armed = false, snoozed = false, subtitleOverride = reason)
          openAppForSetup()
        }
      }
    }
  }

  override fun onDestroy() {
    tileScope.cancel()
    super.onDestroy()
  }

  private fun syncTileState() {
    val repo = SettingsRepository(applicationContext)
    tileScope.launch {
      val settings = repo.getCurrentSettings()
      val status = settings.effectiveStatus()
      applyTileVisuals(
        armed = settings.isGuardArmed,
        snoozed = status == GuardStatus.SNOOZED,
        subtitleOverride = null,
      )
    }
  }

  private fun applyTileVisuals(armed: Boolean, snoozed: Boolean, subtitleOverride: String?) {
    val tile = qsTile ?: return
    runCatching {
      tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_shield)
      tile.label = getString(R.string.tile_label)
      tile.state = if (armed) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        tile.subtitle =
          subtitleOverride
            ?: when {
              !armed -> "Off"
              snoozed -> "Paused"
              else -> "On"
            }
      }
      tile.updateTile()
    }
  }

  @SuppressLint("StartActivityAndCollapseDeprecated")
  private fun openAppForSetup() {
    val intent =
      Intent(this, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      }
    runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val pendingIntent =
          PendingIntent.getActivity(
            this,
            30,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
          )
        startActivityAndCollapse(pendingIntent)
      } else {
        @Suppress("DEPRECATION") startActivityAndCollapse(intent)
      }
    }
  }
}
