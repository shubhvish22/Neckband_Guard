package com.example.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.bluetooth.BluetoothMonitorHelper
import com.example.data.GuardStatus
import com.example.data.WatchMode
import com.example.guard.IdleWatchdogState
import com.example.guard.PendingGraceState
import com.example.guard.SuppressionReason
import com.example.ui.BluetoothGuardUiState
import com.example.ui.components.GuardRadarBackdrop
import com.example.ui.components.formatDurationMillis
import com.example.ui.theme.LocalGuardColors
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

@Composable
fun DashboardScreen(
  uiState: BluetoothGuardUiState,
  onToggleGuard: (Boolean) -> Unit,
  onStartSnooze: (Int) -> Unit,
  onUpdateSnoozeDuration: (Int) -> Unit,
  onResumeSnooze: () -> Unit,
  onNavigateToDevices: () -> Unit,
  onRequestMissingPermissions: () -> Unit,
  onDismissBanner: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val guardColors = LocalGuardColors.current
  var showSnoozePicker by remember { mutableStateOf(false) }
  var showUsageAccessDialog by remember { mutableStateOf(false) }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {

    if (uiState.statusBannerMessage != null) {
      item {
        Card(
          colors =
            CardDefaults.cardColors(
              containerColor = MaterialTheme.colorScheme.tertiaryContainer,
              contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            ),
          shape = MaterialTheme.shapes.medium,
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = Icons.Filled.ErrorOutline,
              contentDescription = null,
              modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
              text = uiState.statusBannerMessage,
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismissBanner) { Text("OK") }
          }
        }
      }
    }

    // Hero Guard Status Card
    item {
      val status = uiState.guardStatus
      val statusLabel =
        when {
          uiState.activeAlarm.isRinging -> "ALARM RINGING"
          status == GuardStatus.ARMED -> "PROTECTION ON"
          status == GuardStatus.SNOOZED -> "PAUSED"
          else -> "TURNED OFF"
        }
      val statusColor =
        when {
          uiState.activeAlarm.isRinging -> guardColors.alarmAccent
          status == GuardStatus.ARMED -> guardColors.armedAccent
          status == GuardStatus.SNOOZED -> guardColors.snoozedAccent
          else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
      val statusSubtitle =
        when {
          uiState.activeAlarm.isRinging ->
            uiState.activeAlarm.triggerReason.shortSummary(uiState.activeAlarm.deviceName)
          status == GuardStatus.ARMED ->
            "Watching for accidental Bluetooth connections while your phone is locked, off, or idle."
          status == GuardStatus.SNOOZED -> null
          else -> "Turn this switch ON so an alarm rings if your neckband or earbuds connect by mistake."
        }

      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      ) {
        Box(modifier = Modifier.fillMaxWidth()) {
          GuardRadarBackdrop(
            status = status,
            isAlarmRinging = uiState.activeAlarm.isRinging,
            modifier = Modifier.matchParentSize(),
            isPendingGrace = uiState.pendingGrace != null,
          )

          Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Surface(
                shape = CircleShape,
                color = statusColor.copy(alpha = 0.16f),
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Box(
                    modifier = Modifier.size(8.dp).clip(CircleShape).background(statusColor)
                  )
                  Spacer(modifier = Modifier.width(8.dp))
                  Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = statusColor,
                    fontWeight = FontWeight.Bold,
                  )
                }
              }

              Switch(
                checked = uiState.settings.isGuardArmed,
                onCheckedChange = onToggleGuard,
                modifier =
                  Modifier.testTag("guard_arm_switch").semantics {
                    contentDescription =
                      if (uiState.settings.isGuardArmed) "Disarm Bluetooth Guard"
                      else "Arm Bluetooth Guard"
                  },
                colors =
                  SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.onSecondary,
                    checkedTrackColor = guardColors.armedAccent,
                  ),
              )
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (status == GuardStatus.SNOOZED) {
              SnoozeCountdownText(
                snoozeUntilMillis = uiState.settings.snoozeUntilMillis,
                prefix = "Paused • ",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
              )
            } else {
              Text(
                text =
                  when (status) {
                    GuardStatus.ARMED -> "Your Earbuds Are Protected"
                    GuardStatus.DISARMED -> "Protection Is Off"
                    GuardStatus.SNOOZED -> ""
                  },
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
              )
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (status == GuardStatus.SNOOZED) {
              SnoozeCountdownText(
                snoozeUntilMillis = uiState.settings.snoozeUntilMillis,
                prefix = "Alerts are paused. Turns back on in ",
                suffix = ".",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            } else if (statusSubtitle != null) {
              Text(
                text = statusSubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }

            AnimatedVisibility(visible = uiState.pendingGrace != null) {
              uiState.pendingGrace?.let { grace ->
                PendingGraceBanner(grace = grace)
              }
            }

            AnimatedVisibility(visible = uiState.idleWatchdog != null) {
              uiState.idleWatchdog?.let { watchdog ->
                IdleWatchdogBanner(
                  watchdog = watchdog,
                  lastAccidentalTouchIgnoredMillis = uiState.lastAccidentalTouchIgnoredMillis,
                  onRequestUsageAccess = { showUsageAccessDialog = true },
                )
              }
            }
          }
        }
      }
    }

    // Live Guard Status & Telemetry Card
    item {
      Card(
        modifier = Modifier.fillMaxWidth().testTag("live_status_card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                imageVector = Icons.Filled.MonitorHeart,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
              )
              Spacer(modifier = Modifier.width(10.dp))
              Text("What Is Happening Now", style = MaterialTheme.typography.titleMedium)
            }

            val serviceColor =
              if (uiState.isServiceRunning) guardColors.armedAccent
              else MaterialTheme.colorScheme.onSurfaceVariant
            Surface(
              shape = CircleShape,
              color = serviceColor.copy(alpha = 0.16f),
            ) {
              Text(
                text = if (uiState.isServiceRunning) "Active" else "Stopped",
                style = MaterialTheme.typography.labelSmall,
                color = serviceColor,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
              )
            }
          }

          Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = uiState.liveStatusMessage,
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = FontWeight.Medium,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.padding(12.dp).testTag("live_status_message"),
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            ScreenStatusPill(
              isScreenUnlockedOn = uiState.isScreenUnlockedOn,
              idleWatchdog = uiState.idleWatchdog,
              lastAccidentalTouchIgnoredMillis = uiState.lastAccidentalTouchIgnoredMillis,
              modifier = Modifier.weight(1f),
            )
            TelemetryPill(
              icon = Icons.Filled.MusicNote,
              label = if (uiState.isAudioActive) "Sound Playing" else "Quiet",
              active = uiState.isAudioActive,
              modifier = Modifier.weight(1f),
            )
            TelemetryPill(
              icon = Icons.Filled.BluetoothConnected,
              label = "${uiState.connectedDevices.size} Connected",
              active = uiState.connectedDevices.isNotEmpty(),
              modifier = Modifier.weight(1f),
            )
          }

          uiState.lastSuppressionReason?.let { reason ->
            Text(
              text = "Last check: ${formatSuppressionReason(reason)}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          if (!uiState.systemHealth.hasUsageAccess && uiState.settings.idleScreenTimeoutSeconds > 0) {
            OutlinedButton(
              onClick = { showUsageAccessDialog = true },
              modifier = Modifier.fillMaxWidth().testTag("enable_usage_access_tip_button"),
            ) {
              Text(
                text = "Turn on 'Use While in Other Apps' so the sleep timer can detect touches in other apps",
                style = MaterialTheme.typography.labelMedium,
              )
            }
          }
        }
      }
    }

    // Watched Devices Card
    item {
      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      ) {
        Column(modifier = Modifier.padding(18.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                imageVector = Icons.Filled.Headphones,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
              )
              Spacer(modifier = Modifier.width(10.dp))
              Text(
                text = "My Headphones & Neckbands",
                style = MaterialTheme.typography.titleMedium,
              )
            }

            Surface(
              shape = CircleShape,
              color = MaterialTheme.colorScheme.primaryContainer,
            ) {
              Text(
                text =
                  if (uiState.settings.watchMode == WatchMode.ALL_PAIRED) "All Devices"
                  else "Selected Only",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
              )
            }
          }

          Spacer(modifier = Modifier.height(12.dp))

          val watchedList by
            remember(
              uiState.settings.watchMode,
              uiState.settings.ignoredAddresses,
              uiState.settings.watchedAddresses,
              uiState.settings.deviceAliases,
              uiState.pairedDevices,
              uiState.connectedDevices,
            ) {
              derivedStateOf {
                if (uiState.settings.watchMode == WatchMode.ALL_PAIRED) {
                  uiState.pairedDevices.filterNot { it.address in uiState.settings.ignoredAddresses }
                } else {
                  uiState.settings.watchedAddresses.map { addr ->
                    uiState.pairedDevices.firstOrNull { it.address == addr }
                      ?: com.example.bluetooth.PairedBluetoothDevice(
                        name = uiState.settings.deviceAliases[addr] ?: addr,
                        address = addr,
                        categoryLabel = "Saved Device",
                        isConnected = uiState.connectedDevices.containsKey(addr),
                      )
                  }
                }
              }
            }

          if (watchedList.isEmpty()) {
            Text(
              text =
                if (uiState.settings.watchMode == WatchMode.SPECIFIC_DEVICES) {
                  "No headphones picked yet. Tap the button below to choose which earbuds or neckband to watch."
                } else {
                  "All paired Bluetooth devices (except Trusted ones) will be watched once Bluetooth is on."
                },
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          } else {
            watchedList.take(3).forEach { device ->
              key(device.address) {
                Row(
                  modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(
                    imageVector =
                      if (device.isConnected) Icons.Filled.BluetoothConnected
                      else Icons.Filled.Bluetooth,
                    contentDescription = null,
                    tint =
                      if (device.isConnected) guardColors.armedAccent
                      else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                  )
                  Spacer(modifier = Modifier.width(10.dp))
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = device.name,
                      style = MaterialTheme.typography.bodyLarge,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                      text = device.address,
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                  Text(
                    text = if (device.isConnected) "Connected" else "Not connected",
                    style = MaterialTheme.typography.labelSmall,
                    color =
                      if (device.isConnected) guardColors.armedAccent
                      else MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
            if (watchedList.size > 3) {
              Text(
                text = "+${watchedList.size - 3} more device(s)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp),
              )
            }
          }

          Spacer(modifier = Modifier.height(12.dp))

          FilledTonalButton(
            onClick = onNavigateToDevices,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("manage_devices_button"),
          ) {
            Text("Choose Headphones & Devices")
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
              imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }
    }

    // Configurable Snooze / Pause Timer Card
    item {
      val configuredMins = uiState.settings.snoozeDurationMinutes
      val durationLabel = formatHoursAndMinutes(configuredMins)

      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      ) {
        Column(modifier = Modifier.padding(18.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                imageVector = Icons.Filled.Snooze,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
              )
              Spacer(modifier = Modifier.width(10.dp))
              Column {
                Text(
                  text = "Pause Alerts (For Now)",
                  style = MaterialTheme.typography.titleMedium,
                )
                Text(
                  text = "Pause time: $durationLabel",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }

            OutlinedButton(
              onClick = { showSnoozePicker = true },
              modifier = Modifier.minimumInteractiveComponentSize().testTag("configure_snooze_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.Tune,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text("Change Time")
            }
          }

          Spacer(modifier = Modifier.height(12.dp))

          if (uiState.guardStatus == GuardStatus.SNOOZED) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Surface(
                modifier = Modifier.weight(1f),
                shape = MaterialTheme.shapes.medium,
                color = guardColors.snoozedContainer,
              ) {
                SnoozeCountdownText(
                  snoozeUntilMillis = uiState.settings.snoozeUntilMillis,
                  prefix = "Turns back on in ",
                  style = MaterialTheme.typography.labelLarge,
                  color = guardColors.snoozedAccent,
                  modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                )
              }
              Button(
                onClick = onResumeSnooze,
                modifier = Modifier.height(48.dp).testTag("resume_snooze_button"),
              ) {
                Icon(
                  imageVector = Icons.Filled.PlayArrow,
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Turn On Now")
              }
            }
          } else {
            Button(
              onClick = { onStartSnooze(configuredMins) },
              enabled = uiState.systemHealth.allCriticalReady,
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("snooze_now_button"),
              colors =
                ButtonDefaults.buttonColors(
                  containerColor = MaterialTheme.colorScheme.secondaryContainer,
                  contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
            ) {
              Icon(
                imageVector = Icons.Filled.Snooze,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text("Pause Alerts for $durationLabel")
            }
          }
        }
      }
    }

    // Quick Settings Tile & Last Event Card
    item {
      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors =
          CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Filled.Shield,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
              text = "Quick On/Off Shortcut",
              style = MaterialTheme.typography.titleSmall,
            )
          }
          Text(
            text =
              "Swipe down from the top of your screen, tap Edit, and add \"BT Guard\" so you can turn protection on or off in one tap.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (uiState.settings.lastAlarmTimestampMillis > 0L && uiState.settings.lastAlarmDeviceName != null) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            val lastTime =
              DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(uiState.settings.lastAlarmTimestampMillis))
            Text(
              text = "Last alarm: ${uiState.settings.lastAlarmDeviceName} • $lastTime",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    // System Health & Permissions Card
    item {
      val health = uiState.systemHealth
      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      ) {
        Column(modifier = Modifier.padding(18.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Filled.Security,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
              text = "Phone Setup Checklist",
              style = MaterialTheme.typography.titleMedium,
            )
          }

          Spacer(modifier = Modifier.height(12.dp))

          HealthStatusRow(
            icon = Icons.Filled.Bluetooth,
            title = "Bluetooth Access (Nearby Devices)",
            ok = health.hasBluetoothConnect,
            okText = "Ready",
            badText = "Needed",
            actionLabel = if (health.hasBluetoothConnect) "Settings" else "Allow",
            onAction = {
              if (!health.hasBluetoothConnect) {
                onRequestMissingPermissions()
              } else {
                runCatching {
                  context.startActivity(
                    BluetoothMonitorHelper.appDetailsSettingsIntent(context)
                      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                  )
                }
              }
            },
          )

          HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
          )

          HealthStatusRow(
            icon = Icons.Filled.Notifications,
            title = "Alarm Alerts (Notifications)",
            ok = health.hasPostNotifications,
            okText = "Ready",
            badText = "Needed",
            actionLabel = if (health.hasPostNotifications) "Settings" else "Allow",
            onAction = {
              if (!health.hasPostNotifications) {
                onRequestMissingPermissions()
              } else {
                runCatching {
                  context.startActivity(
                    BluetoothMonitorHelper.notificationSettingsIntent(context)
                      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                  )
                }
              }
            },
          )

          HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
          )

          HealthStatusRow(
            icon = Icons.Filled.BluetoothConnected,
            title = "Bluetooth Switch",
            ok = health.isBluetoothEnabled,
            okText = "On",
            badText = "Turned Off",
            actionLabel = "Bluetooth",
            onAction = {
              runCatching {
                context.startActivity(
                  BluetoothMonitorHelper.bluetoothSettingsIntent()
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
              }
            },
          )

          HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
          )

          HealthStatusRow(
            icon = Icons.Filled.BatteryChargingFull,
            title = "Keep Running in Background",
            ok = health.isBatteryOptimizationIgnored,
            okText = "Always Allowed",
            badText = "May Sleep",
            actionLabel = "Battery",
            onAction = {
              runCatching {
                context.startActivity(
                  BluetoothMonitorHelper.batteryOptimizationSettingsIntent(context)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
              }
            },
          )

          HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
          )

          HealthStatusRow(
            icon = Icons.Filled.PhoneAndroid,
            title = "Use While in Other Apps",
            ok = health.hasUsageAccess,
            okText = "Allowed",
            badText = if (uiState.settings.idleScreenTimeoutSeconds > 0) "Needed" else "Optional",
            actionLabel = if (health.hasUsageAccess) "Settings" else "Turn On",
            onAction = {
              if (health.hasUsageAccess) {
                runCatching {
                  context.startActivity(
                    BluetoothMonitorHelper.usageAccessSettingsIntent()
                      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                  )
                }
              } else {
                showUsageAccessDialog = true
              }
            },
          )
        }
      }
    }
  }

  if (showUsageAccessDialog) {
    AlertDialog(
      onDismissRequest = { showUsageAccessDialog = false },
      title = { Text("Allow Use While in Other Apps?") },
      text = {
        Text(
          text =
            "This optional permission helps Bluetooth Guard see when you are reading, scrolling, or switching apps—without using motion sensors. That stops false alarms while you read quietly and turns off a ringing alarm as soon as you use your phone. Nothing leaves your phone.",
          style = MaterialTheme.typography.bodyMedium,
        )
      },
      confirmButton = {
        Button(
          onClick = {
            showUsageAccessDialog = false
            runCatching {
              context.startActivity(
                BluetoothMonitorHelper.usageAccessSettingsIntent()
                  .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
              )
            }
          }
        ) {
          Text("Open Settings")
        }
      },
      dismissButton = {
        TextButton(onClick = { showUsageAccessDialog = false }) { Text("Not Now") }
      },
    )
  }

  if (showSnoozePicker) {
    CustomSnoozeDurationDialog(
      initialTotalMinutes = uiState.settings.snoozeDurationMinutes,
      onDismiss = { showSnoozePicker = false },
      onSaveOnly = { mins ->
        onUpdateSnoozeDuration(mins)
        showSnoozePicker = false
      },
      onSaveAndSnooze = { mins ->
        onStartSnooze(mins)
        showSnoozePicker = false
      },
    )
  }
}

@Composable
private fun HealthStatusRow(
  icon: ImageVector,
  title: String,
  ok: Boolean,
  okText: String,
  badText: String,
  actionLabel: String,
  onAction: () -> Unit,
) {
  val guardColors = LocalGuardColors.current
  val statusColor = if (ok) guardColors.armedAccent else guardColors.snoozedAccent

  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = statusColor,
      modifier = Modifier.size(20.dp),
    )
    Spacer(modifier = Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
          contentDescription = null,
          tint = statusColor,
          modifier = Modifier.size(14.dp),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
          text = if (ok) okText else badText,
          style = MaterialTheme.typography.labelSmall,
          color = statusColor,
        )
      }
    }
    TextButton(
      onClick = onAction,
      modifier = Modifier.minimumInteractiveComponentSize(),
    ) {
      Text(actionLabel)
    }
  }
}

@Composable
private fun CustomSnoozeDurationDialog(
  initialTotalMinutes: Int,
  onDismiss: () -> Unit,
  onSaveOnly: (Int) -> Unit,
  onSaveAndSnooze: (Int) -> Unit,
) {
  var hours by remember { mutableIntStateOf((initialTotalMinutes / 60).coerceIn(0, 12)) }
  var minutes by remember { mutableIntStateOf((initialTotalMinutes % 60).coerceIn(0, 59)) }

  val totalMinutes = (hours * 60 + minutes).coerceAtLeast(1)

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Set Pause Time") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
          text = "Pick how long to pause alerts before Bluetooth Guard turns back on by itself.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceEvenly,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          DurationStepper(
            label = "Hours",
            value = hours,
            onDecrement = { if (hours > 0) hours-- },
            onIncrement = { if (hours < 12) hours++ },
          )
          DurationStepper(
            label = "Minutes",
            value = minutes,
            onDecrement = {
              if (minutes >= 5) minutes -= 5 else if (minutes > 0) minutes-- else if (hours > 0) {
                hours--
                minutes = 55
              }
            },
            onIncrement = {
              if (minutes <= 54) minutes += 5 else if (hours < 12) {
                hours++
                minutes = 0
              }
            },
          )
        }

        // Quick 1-minute fine tune
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.Center,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(
            onClick = { if (totalMinutes > 1) { val next = totalMinutes - 1; hours = next / 60; minutes = next % 60 } }
          ) {
            Text("-1m")
          }
          Text(
            text = formatHoursAndMinutes(totalMinutes),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 12.dp),
          )
          TextButton(
            onClick = { if (totalMinutes < 720) { val next = totalMinutes + 1; hours = next / 60; minutes = next % 60 } }
          ) {
            Text("+1m")
          }
        }
      }
    },
    confirmButton = {
      Button(onClick = { onSaveAndSnooze(totalMinutes) }) { Text("Pause Now") }
    },
    dismissButton = {
      Row {
        TextButton(onClick = onDismiss) { Text("Cancel") }
        TextButton(onClick = { onSaveOnly(totalMinutes) }) { Text("Save") }
      }
    },
  )
}

@Composable
private fun DurationStepper(
  label: String,
  value: Int,
  onDecrement: () -> Unit,
  onIncrement: () -> Unit,
) {
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(6.dp))
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier =
        Modifier.border(
            1.dp,
            MaterialTheme.colorScheme.outline,
            MaterialTheme.shapes.medium,
          )
          .padding(4.dp),
    ) {
      FilledTonalIconButton(
        onClick = onDecrement,
        modifier = Modifier.minimumInteractiveComponentSize(),
      ) {
        Icon(Icons.Filled.Remove, contentDescription = "Decrease $label")
      }
      Text(
        text = String.format("%02d", value),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(horizontal = 12.dp),
      )
      FilledTonalIconButton(
        onClick = onIncrement,
        modifier = Modifier.minimumInteractiveComponentSize(),
      ) {
        Icon(Icons.Filled.Add, contentDescription = "Increase $label")
      }
    }
  }
}

private fun formatHoursAndMinutes(totalMinutes: Int): String {
  val h = totalMinutes / 60
  val m = totalMinutes % 60
  return when {
    h > 0 && m > 0 -> "${h}h ${m}m"
    h > 0 -> "${h}h"
    else -> "${m}m"
  }
}

@Composable
private fun TelemetryPill(
  icon: ImageVector,
  label: String,
  active: Boolean,
  modifier: Modifier = Modifier,
) {
  val guardColors = LocalGuardColors.current
  val containerColor =
    if (active) guardColors.armedAccent.copy(alpha = 0.14f)
    else MaterialTheme.colorScheme.surfaceVariant
  val contentColor =
    if (active) guardColors.armedAccent
    else MaterialTheme.colorScheme.onSurfaceVariant

  Surface(
    modifier = modifier,
    shape = MaterialTheme.shapes.medium,
    color = containerColor,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = contentColor,
        modifier = Modifier.size(15.dp),
      )
      Spacer(modifier = Modifier.width(5.dp))
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = contentColor,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun SnoozeCountdownText(
  snoozeUntilMillis: Long,
  prefix: String,
  style: TextStyle,
  color: Color,
  modifier: Modifier = Modifier,
  suffix: String = "",
) {
  val lifecycleOwner = LocalLifecycleOwner.current
  val remainingMillis by
    produceState(
      initialValue = (snoozeUntilMillis - System.currentTimeMillis()).coerceAtLeast(0L),
      key1 = snoozeUntilMillis,
      key2 = lifecycleOwner,
    ) {
      lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        while (true) {
          val next = (snoozeUntilMillis - System.currentTimeMillis()).coerceAtLeast(0L)
          value = next
          if (next <= 0L) break
          delay(1000L)
        }
      }
    }
  val label by remember { derivedStateOf { "$prefix${formatDurationMillis(remainingMillis)}$suffix" } }
  Text(
    text = label,
    style = style,
    color = color,
    modifier = modifier,
  )
}

@Composable
private fun PendingGraceBanner(grace: PendingGraceState) {
  val guardColors = LocalGuardColors.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val remainingSeconds by
    produceState(
      initialValue = grace.remainingSeconds,
      key1 = grace.deviceAddress,
      key2 = grace.endsAtMillis,
      key3 = lifecycleOwner,
    ) {
      if (grace.endsAtMillis <= 0L) {
        value = grace.remainingSeconds
        return@produceState
      }
      lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        while (true) {
          val left = ((grace.endsAtMillis - System.currentTimeMillis() + 999L) / 1000L).toInt().coerceAtLeast(0)
          value = left
          if (left <= 0) break
          delay(500L)
        }
      }
    }

  Spacer(modifier = Modifier.height(14.dp))
  Surface(
    shape = MaterialTheme.shapes.medium,
    color = guardColors.snoozedContainer,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = Icons.Filled.Timer,
        contentDescription = null,
        tint = guardColors.snoozedAccent,
      )
      Spacer(modifier = Modifier.width(10.dp))
      Text(
        text =
          "${grace.deviceName} just connected — ringing in ${remainingSeconds}s unless you unlock or disconnect",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onTertiaryContainer,
      )
    }
  }
}

@Composable
private fun IdleWatchdogBanner(
  watchdog: IdleWatchdogState,
  lastAccidentalTouchIgnoredMillis: Long,
  onRequestUsageAccess: () -> Unit,
) {
  val lifecycleOwner = LocalLifecycleOwner.current
  val activeGraceSeconds =
    remember(watchdog.targetSeconds) {
      minOf(15, (watchdog.targetSeconds / 2).coerceAtLeast(3))
    }

  val elapsedSeconds by
    produceState(
      initialValue = watchdog.idleSeconds,
      key1 = watchdog.startedAtMillis,
      key2 = watchdog.isPausedByAudioOrCall,
      key3 = "${watchdog.targetSeconds}|${watchdog.needsUsageAccessForOtherApps}",
    ) {
      if (
        watchdog.isPausedByAudioOrCall ||
          watchdog.needsUsageAccessForOtherApps ||
          watchdog.targetSeconds <= 0
      ) {
        value = 0
        return@produceState
      }
      lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        while (true) {
          val elapsed =
            ((System.currentTimeMillis() - watchdog.startedAtMillis) / 1000L)
              .toInt()
              .coerceIn(0, watchdog.targetSeconds)
          value = elapsed
          if (elapsed >= watchdog.targetSeconds) break
          delay(1000L)
        }
      }
    }

  val isAccidentalBumpVisible by
    produceState(
      initialValue = false,
      key1 = lastAccidentalTouchIgnoredMillis,
      key2 = watchdog.startedAtMillis,
    ) {
      val remaining = (lastAccidentalTouchIgnoredMillis + 2500L) - System.currentTimeMillis()
      if (
        lastAccidentalTouchIgnoredMillis <= 0L ||
          lastAccidentalTouchIgnoredMillis < watchdog.startedAtMillis ||
          remaining <= 0L
      ) {
        value = false
      } else {
        value = true
        delay(remaining)
        value = false
      }
    }

  val isActivelyUsingPhone =
    !watchdog.isPausedByAudioOrCall &&
      !watchdog.needsUsageAccessForOtherApps &&
      !isAccidentalBumpVisible &&
      elapsedSeconds < activeGraceSeconds

  val statusText by
    remember(watchdog, isAccidentalBumpVisible, isActivelyUsingPhone, activeGraceSeconds) {
      derivedStateOf {
        when {
          watchdog.isPausedByAudioOrCall ->
            "${watchdog.deviceName}: Sound or call playing — sleep alarm paused"
          watchdog.needsUsageAccessForOtherApps ->
            "${watchdog.deviceName}: Allow 'Use While in Other Apps' so sleep timer can detect touches in other apps"
          isAccidentalBumpVisible ->
            "${watchdog.deviceName}: Quick bump ignored — checking in ${(watchdog.targetSeconds - elapsedSeconds).coerceAtLeast(0)}s"
          isActivelyUsingPhone ->
            "${watchdog.deviceName}: Phone in use — sleep timer waits ${watchdog.targetSeconds}s if left untouched"
          else ->
            "${watchdog.deviceName}: No phone use — alarm rings in ${(watchdog.targetSeconds - elapsedSeconds).coerceAtLeast(0)}s"
        }
      }
    }

  val progress by
    remember(watchdog.targetSeconds, isActivelyUsingPhone, watchdog.needsUsageAccessForOtherApps) {
      derivedStateOf {
        if (
          watchdog.targetSeconds > 0 &&
            !watchdog.isPausedByAudioOrCall &&
            !watchdog.needsUsageAccessForOtherApps &&
            !isActivelyUsingPhone
        ) {
          (elapsedSeconds.toFloat() / watchdog.targetSeconds.toFloat()).coerceIn(0f, 1f)
        } else {
          0f
        }
      }
    }

  Spacer(modifier = Modifier.height(14.dp))
  Surface(
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.primaryContainer,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = statusText,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
      )
      if (watchdog.needsUsageAccessForOtherApps) {
        TextButton(
          onClick = onRequestUsageAccess,
          modifier = Modifier.testTag("idle_banner_usage_access_button"),
        ) {
          Text("Turn On 'Use While in Other Apps'")
        }
      } else {
        LinearProgressIndicator(
          progress = { progress },
          modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
        )
      }
    }
  }
}

@Composable
private fun ScreenStatusPill(
  isScreenUnlockedOn: Boolean,
  idleWatchdog: IdleWatchdogState?,
  lastAccidentalTouchIgnoredMillis: Long,
  modifier: Modifier = Modifier,
) {
  val lifecycleOwner = LocalLifecycleOwner.current
  val activeGraceMillis =
    remember(idleWatchdog?.targetSeconds) {
      val targetSeconds = idleWatchdog?.targetSeconds ?: 120
      minOf(15_000L, (targetSeconds * 500L).coerceAtLeast(3_000L))
    }

  val isAccidentalBumpVisible by
    produceState(
      initialValue = false,
      key1 = isScreenUnlockedOn,
      key2 = lastAccidentalTouchIgnoredMillis,
      key3 = idleWatchdog?.startedAtMillis,
    ) {
      val startedAt = idleWatchdog?.startedAtMillis ?: 0L
      val remaining = (lastAccidentalTouchIgnoredMillis + 2500L) - System.currentTimeMillis()
      if (
        !isScreenUnlockedOn ||
          lastAccidentalTouchIgnoredMillis <= 0L ||
          lastAccidentalTouchIgnoredMillis < startedAt ||
          remaining <= 0L
      ) {
        value = false
      } else {
        value = true
        delay(remaining)
        value = false
      }
    }

  val passedGraceWindow by
    produceState(
      false,
      isScreenUnlockedOn,
      idleWatchdog?.startedAtMillis,
      "${idleWatchdog?.isPausedByAudioOrCall}|${idleWatchdog?.needsUsageAccessForOtherApps}|$activeGraceMillis",
    ) {
      if (
        !isScreenUnlockedOn ||
          idleWatchdog == null ||
          idleWatchdog.isPausedByAudioOrCall ||
          idleWatchdog.needsUsageAccessForOtherApps
      ) {
        value = false
        return@produceState
      }
      lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        val elapsed = System.currentTimeMillis() - idleWatchdog.startedAtMillis
        if (elapsed >= activeGraceMillis) {
          value = true
        } else {
          value = false
          delay(activeGraceMillis - elapsed)
          value = true
        }
      }
    }

  val screenIdleCounting =
    isScreenUnlockedOn &&
      idleWatchdog != null &&
      !idleWatchdog.isPausedByAudioOrCall &&
      !idleWatchdog.needsUsageAccessForOtherApps &&
      !isAccidentalBumpVisible &&
      (passedGraceWindow || (idleWatchdog.idleSeconds * 1000L) >= activeGraceMillis)

  val screenLabel =
    when {
      !isScreenUnlockedOn -> "Locked / Off"
      isAccidentalBumpVisible -> "Bump Ignored"
      screenIdleCounting -> "Phone Idle"
      else -> "In Use"
    }

  TelemetryPill(
    icon = Icons.Filled.PhoneAndroid,
    label = screenLabel,
    active =
      !isScreenUnlockedOn ||
        (isScreenUnlockedOn && !screenIdleCounting && !isAccidentalBumpVisible),
    modifier = modifier,
  )
}

private fun formatSuppressionReason(reason: SuppressionReason): String {
  return when (reason) {
    SuppressionReason.NONE -> "Alarm rang"
    SuppressionReason.GUARD_DISARMED -> "Protection is turned off"
    SuppressionReason.GUARD_SNOOZED -> "Alerts are paused"
    SuppressionReason.DEVICE_IGNORED -> "Trusted device (never rings)"
    SuppressionReason.DEVICE_NOT_WATCHED -> "Device not selected"
    SuppressionReason.PHONE_IN_ACTIVE_USE -> "You are using your phone"
    SuppressionReason.AUDIO_PLAYING -> "Audio is playing"
    SuppressionReason.CALL_IN_PROGRESS -> "You are on a call"
    SuppressionReason.INSIDE_QUIET_HOURS -> "Quiet Hours are on"
    SuppressionReason.BLUETOOTH_OFF -> "Bluetooth is turned off"
    SuppressionReason.MISSING_PERMISSIONS -> "Permissions needed"
    SuppressionReason.ALREADY_RINGING -> "Alarm is already ringing"
    SuppressionReason.WITHIN_DEDUP_COOLDOWN -> "Skipped extra signal"
    SuppressionReason.DISCONNECTED_BEFORE_GRACE -> "Disconnected quickly before ringing"
  }
}
