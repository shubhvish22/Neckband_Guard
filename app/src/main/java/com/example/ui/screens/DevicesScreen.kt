package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.bluetooth.BluetoothMonitorHelper
import com.example.bluetooth.PairedBluetoothDevice
import com.example.data.WatchMode
import com.example.ui.BluetoothGuardUiState
import com.example.ui.theme.LocalGuardColors

@Composable
fun DevicesScreen(
  uiState: BluetoothGuardUiState,
  onSetWatchMode: (WatchMode) -> Unit,
  onMarkWatched: (String, String) -> Unit,
  onMarkIgnored: (String, String) -> Unit,
  onMarkNeutral: (String, String) -> Unit,
  onRefreshDevices: () -> Unit,
  onRequestBluetoothPermission: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val guardColors = LocalGuardColors.current

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    // Watch Mode Card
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
            Text("Which Devices Should Ring?", style = MaterialTheme.typography.titleMedium)
            IconButton(
              onClick = onRefreshDevices,
              modifier = Modifier.minimumInteractiveComponentSize().testTag("refresh_devices_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = "Refresh paired Bluetooth devices",
              )
            }
          }

          Text(
            text =
              if (uiState.settings.watchMode == WatchMode.SPECIFIC_DEVICES) {
                "Only devices marked Watch below will ring an alarm if they connect by mistake."
              } else {
                "Every paired Bluetooth device will ring unless you mark it Trusted."
              },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          Spacer(modifier = Modifier.height(12.dp))

          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
              selected = uiState.settings.watchMode == WatchMode.SPECIFIC_DEVICES,
              onClick = { onSetWatchMode(WatchMode.SPECIFIC_DEVICES) },
              shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
              modifier = Modifier.testTag("mode_specific_devices"),
            ) {
              Text("Only Selected")
            }
            SegmentedButton(
              selected = uiState.settings.watchMode == WatchMode.ALL_PAIRED,
              onClick = { onSetWatchMode(WatchMode.ALL_PAIRED) },
              shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
              modifier = Modifier.testTag("mode_all_paired"),
            ) {
              Text("All Devices")
            }
          }
        }
      }
    }

    if (!uiState.systemHealth.hasBluetoothConnect) {
      item {
        EmptyDeviceGateCard(
          icon = Icons.Filled.Security,
          title = "Bluetooth Permission Needed",
          message =
            "Bluetooth Guard needs Nearby Devices permission to see your paired neckband, earbuds, and speakers.",
          buttonLabel = "Allow Permission",
          onClick = onRequestBluetoothPermission,
        )
      }
    } else if (!uiState.systemHealth.isBluetoothEnabled) {
      item {
        EmptyDeviceGateCard(
          icon = Icons.Filled.BluetoothDisabled,
          title = "Bluetooth Is Turned Off",
          message =
            "Turn on Bluetooth so we can show your headphones and watch for accidental connections.",
          buttonLabel = "Open Bluetooth Settings",
          onClick = {
            runCatching {
              context.startActivity(
                BluetoothMonitorHelper.bluetoothSettingsIntent()
                  .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
              )
            }
          },
        )
      }
    } else if (uiState.pairedDevices.isEmpty()) {
      item {
        EmptyDeviceGateCard(
          icon = Icons.Filled.Headphones,
          title = "No Paired Headphones Found",
          message =
            "Connect your neckband or headphones in your phone's Bluetooth Settings first, then come back and tap Refresh above.",
          buttonLabel = "Open Bluetooth Settings",
          onClick = {
            runCatching {
              context.startActivity(
                BluetoothMonitorHelper.bluetoothSettingsIntent()
                  .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
              )
            }
          },
        )
      }
    } else {
      items(uiState.pairedDevices, key = { it.address }) { device ->
        val isWatched = device.address in uiState.settings.watchedAddresses
        val isIgnored = device.address in uiState.settings.ignoredAddresses
        val onWatchedClick =
          androidx.compose.runtime.remember(device.address, device.name, onMarkWatched) {
            { onMarkWatched(device.address, device.name) }
          }
        val onNeutralClick =
          androidx.compose.runtime.remember(device.address, device.name, onMarkNeutral) {
            { onMarkNeutral(device.address, device.name) }
          }
        val onIgnoredClick =
          androidx.compose.runtime.remember(device.address, device.name, onMarkIgnored) {
            { onMarkIgnored(device.address, device.name) }
          }

        DeviceRuleCard(
          device = device,
          isWatched = isWatched,
          isIgnored = isIgnored,
          watchMode = uiState.settings.watchMode,
          armedColor = guardColors.armedAccent,
          onSelectWatched = onWatchedClick,
          onSelectNeutral = onNeutralClick,
          onSelectIgnored = onIgnoredClick,
        )
      }
    }
  }
}

@Composable
private fun DeviceRuleCard(
  device: PairedBluetoothDevice,
  isWatched: Boolean,
  isIgnored: Boolean,
  watchMode: WatchMode,
  armedColor: androidx.compose.ui.graphics.Color,
  onSelectWatched: () -> Unit,
  onSelectNeutral: () -> Unit,
  onSelectIgnored: () -> Unit,
) {
  val icon =
    when {
      device.categoryLabel.contains("Audio", ignoreCase = true) -> Icons.Filled.Headphones
      device.categoryLabel.contains("Wearable", ignoreCase = true) -> Icons.Filled.Watch
      else -> Icons.Filled.Bluetooth
    }

  val effectivelyMonitored =
    when {
      isIgnored -> false
      watchMode == WatchMode.ALL_PAIRED -> true
      else -> isWatched
    }

  Card(
    modifier = Modifier.fillMaxWidth().testTag("device_card_${device.address}"),
    shape = MaterialTheme.shapes.large,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
          shape = MaterialTheme.shapes.medium,
          color =
            if (effectivelyMonitored) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
          modifier = Modifier.size(44.dp),
        ) {
          Icon(
            imageVector = if (device.isConnected) Icons.Filled.BluetoothConnected else icon,
            contentDescription = null,
            tint =
              if (device.isConnected) armedColor
              else if (effectivelyMonitored) MaterialTheme.colorScheme.primary
              else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(10.dp),
          )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = device.name,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "${device.categoryLabel} • ${device.address}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Surface(
            shape = MaterialTheme.shapes.small,
            color =
              when {
                isIgnored -> MaterialTheme.colorScheme.tertiaryContainer
                effectivelyMonitored -> MaterialTheme.colorScheme.primaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
              },
          ) {
            Text(
              text =
                when {
                  isIgnored -> "Trusted"
                  effectivelyMonitored -> "Watching"
                  else -> "Off"
                },
              style = MaterialTheme.typography.labelSmall,
              color =
                when {
                  isIgnored -> MaterialTheme.colorScheme.onTertiaryContainer
                  effectivelyMonitored -> MaterialTheme.colorScheme.onPrimaryContainer
                  else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
          }
          if (device.isConnected) {
            Surface(
              shape = MaterialTheme.shapes.small,
              color = armedColor.copy(alpha = 0.16f),
            ) {
              Text(
                text = "Connected",
                style = MaterialTheme.typography.labelSmall,
                color = armedColor,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
              )
            }
          }
        }
      }

      Spacer(modifier = Modifier.height(12.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilterChip(
          selected = isWatched,
          onClick = onSelectWatched,
          label = { Text("Watch") },
          leadingIcon = {
            Icon(
              imageVector = Icons.Filled.Visibility,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
          },
          modifier = Modifier.weight(1f).minimumInteractiveComponentSize(),
        )

        FilterChip(
          selected = !isWatched && !isIgnored,
          onClick = onSelectNeutral,
          label = { Text("Off") },
          modifier = Modifier.weight(1f).minimumInteractiveComponentSize(),
        )

        FilterChip(
          selected = isIgnored,
          onClick = onSelectIgnored,
          label = { Text("Trusted") },
          leadingIcon = {
            Icon(
              imageVector = Icons.Filled.Block,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
          },
          colors =
            FilterChipDefaults.filterChipColors(
              selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
              selectedLabelColor = MaterialTheme.colorScheme.onTertiaryContainer,
            ),
          modifier = Modifier.weight(1f).minimumInteractiveComponentSize(),
        )
      }
    }
  }
}

@Composable
private fun EmptyDeviceGateCard(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  title: String,
  message: String,
  buttonLabel: String,
  onClick: () -> Unit,
) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(44.dp),
      )
      Text(text = title, style = MaterialTheme.typography.titleMedium)
      Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(modifier = Modifier.height(4.dp))
      Button(onClick = onClick, modifier = Modifier.height(48.dp)) { Text(buttonLabel) }
    }
  }
}
