package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhonelinkLock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AlarmToneMode
import com.example.ui.BluetoothGuardUiState
import com.example.ui.components.formatTimeOfDay
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RulesScreen(
  uiState: BluetoothGuardUiState,
  onSetAlertWhenUnlocked: (Boolean) -> Unit,
  onSetPocketDetection: (Boolean) -> Unit,
  onSetIdleScreenTimeout: (Int) -> Unit,
  onSetGraceDelay: (Int) -> Unit,
  onSetDedupCooldown: (Int) -> Unit,
  onSetCallSuppression: (Boolean) -> Unit,
  onSetQuietHours: (Boolean, Int, Int) -> Unit,
  onSetAlarmToneMode: (AlarmToneMode) -> Unit,
  onPickCustomAudio: (Uri) -> Unit,
  onClearCustomAudio: () -> Unit,
  onSetVolumeOverride: (Boolean, Int) -> Unit,
  onSetVibrationEnabled: (Boolean) -> Unit,
  onToggleAlarmPreview: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val settings = uiState.settings
  var pickingStartTime by remember { mutableStateOf(false) }
  var pickingEndTime by remember { mutableStateOf(false) }

  val audioPickerLauncher =
    rememberLauncherForActivityResult(contract = ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        onPickCustomAudio(uri)
      }
    }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    // Detection Rules Section
    item {
      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
          Text("Trigger & Suppression Rules", style = MaterialTheme.typography.titleMedium)

          RuleToggleRow(
            icon = Icons.Filled.Lock,
            title = "Alert even when unlocked",
            subtitle =
              if (settings.alertWhenUnlocked) {
                "Alarms sound even while you are actively using the phone."
              } else {
                "Recommended: Stays silent while screen is uncovered and in active use."
              },
            checked = settings.alertWhenUnlocked,
            onCheckedChange = onSetAlertWhenUnlocked,
            tag = "alert_when_unlocked_switch",
          )

          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

          RuleToggleRow(
            icon = Icons.Filled.PhonelinkLock,
            title = "Pocket & Cover Detection",
            subtitle =
              "Alerts even when screen is ON and unlocked if the proximity sensor detects the phone is inside a pocket, bag, or face-down.",
            checked = settings.pocketDetectionEnabled,
            onCheckedChange = onSetPocketDetection,
            tag = "pocket_detection_switch",
          )

          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

          Column {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text("Sleep / Idle Screen Timeout", style = MaterialTheme.typography.bodyLarge)
              Text(
                text =
                  if (settings.idleScreenTimeoutSeconds == 0) "Off"
                  else "${settings.idleScreenTimeoutSeconds}s",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
              )
            }
            Text(
              text =
                "If screen stays ON without intentional touches or audio playing, alert automatically after this idle time. Single accidental taps or covered touches are ignored.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
              value = (settings.idleScreenTimeoutSeconds / 15f),
              onValueChange = { onSetIdleScreenTimeout((it.roundToInt() * 15).coerceIn(0, 300)) },
              valueRange = 0f..20f,
              steps = 19,
              modifier = Modifier.testTag("idle_screen_timeout_slider"),
            )
          }

          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

          Column {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                  imageVector = Icons.Filled.Timer,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text("Grace Delay", style = MaterialTheme.typography.bodyLarge)
              }
              Text(
                text = if (settings.graceDelaySeconds == 0) "Instant (0s)" else "${settings.graceDelaySeconds}s",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
              )
            }
            Text(
              text =
                "Wait before sounding the alarm. If the neckband magnets snap back together in time, the alarm stays silent.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
              value = settings.graceDelaySeconds.toFloat(),
              onValueChange = { onSetGraceDelay(it.roundToInt()) },
              valueRange = 0f..30f,
              steps = 29,
              modifier = Modifier.testTag("grace_delay_slider"),
            )
          }

          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

          Column {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text("Deduplication Cooldown", style = MaterialTheme.typography.bodyLarge)
              Text(
                text = "${settings.dedupCooldownSeconds}s",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
              )
            }
            Text(
              text =
                "Ignores duplicate ACL, A2DP, and HFP profile callbacks from the same connection burst.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
              value = settings.dedupCooldownSeconds.toFloat(),
              onValueChange = { onSetDedupCooldown(it.roundToInt()) },
              valueRange = 0f..30f,
              steps = 29,
              modifier = Modifier.testTag("dedup_cooldown_slider"),
            )
          }

          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

          RuleToggleRow(
            icon = Icons.Filled.Call,
            title = "Suppress during active calls",
            subtitle = "Automatically silence connection alerts during cellular or VoIP calls.",
            checked = settings.callSuppressionEnabled,
            onCheckedChange = onSetCallSuppression,
            tag = "call_suppression_switch",
          )
        }
      }
    }

    // Quiet Hours Section
    item {
      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          RuleToggleRow(
            icon = Icons.Filled.Bedtime,
            title = "Quiet Hours",
            subtitle = "Suppress alarms during scheduled sleep or meeting hours.",
            checked = settings.quietHoursEnabled,
            onCheckedChange = { enabled ->
              onSetQuietHours(enabled, settings.quietHoursStartMinutes, settings.quietHoursEndMinutes)
            },
            tag = "quiet_hours_switch",
          )

          AnimatedVisibility(visible = settings.quietHoursEnabled) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              OutlinedButton(
                onClick = { pickingStartTime = true },
                modifier = Modifier.weight(1f).height(48.dp).testTag("quiet_start_button"),
              ) {
                Text("From ${formatTimeOfDay(settings.quietHoursStartMinutes)}")
              }
              OutlinedButton(
                onClick = { pickingEndTime = true },
                modifier = Modifier.weight(1f).height(48.dp).testTag("quiet_end_button"),
              ) {
                Text("To ${formatTimeOfDay(settings.quietHoursEndMinutes)}")
              }
            }
          }
        }
      }
    }

    // Alarm Audio & Vibration Section
    item {
      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
          Text("Alarm Audio & Vibration", style = MaterialTheme.typography.titleMedium)
          Text(
            text =
              "Routed through Android Alarm audio stream (USAGE_ALARM) so silent or vibrate mode will not mute urgent alerts.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            FilterChip(
              selected = settings.alarmToneMode == AlarmToneMode.DEFAULT_ALARM,
              onClick = { onSetAlarmToneMode(AlarmToneMode.DEFAULT_ALARM) },
              label = { Text("Alarm Tone") },
              leadingIcon = {
                Icon(
                  imageVector = Icons.Filled.NotificationsActive,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
              },
              modifier = Modifier.weight(1f).minimumInteractiveComponentSize(),
            )
            FilterChip(
              selected = settings.alarmToneMode == AlarmToneMode.VOICE_ALERT,
              onClick = { onSetAlarmToneMode(AlarmToneMode.VOICE_ALERT) },
              label = { Text("Voice Alert") },
              leadingIcon = {
                Icon(
                  imageVector = Icons.Filled.RecordVoiceOver,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
              },
              modifier = Modifier.weight(1f).minimumInteractiveComponentSize(),
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            FilterChip(
              selected = settings.alarmToneMode == AlarmToneMode.CUSTOM_AUDIO,
              onClick = {
                if (settings.customAudioUri != null) {
                  onSetAlarmToneMode(AlarmToneMode.CUSTOM_AUDIO)
                } else {
                  audioPickerLauncher.launch(arrayOf("audio/*"))
                }
              },
              label = {
                Text(
                  text = settings.customAudioTitle ?: "Custom Audio File",
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              },
              leadingIcon = {
                Icon(
                  imageVector = Icons.Filled.AudioFile,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
              },
              modifier = Modifier.weight(1f).minimumInteractiveComponentSize(),
            )

            OutlinedButton(
              onClick = { audioPickerLauncher.launch(arrayOf("audio/*")) },
              modifier = Modifier.height(48.dp).testTag("pick_audio_button"),
            ) {
              Text(if (settings.customAudioUri == null) "Choose" else "Change")
            }

            if (settings.customAudioUri != null) {
              TextButton(onClick = onClearCustomAudio) { Text("Clear") }
            }
          }

          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

          RuleToggleRow(
            icon = Icons.Filled.VolumeUp,
            title = "Override Alarm Volume",
            subtitle =
              if (settings.volumeOverrideEnabled) {
                "Temporarily boosts alarm volume to ${settings.volumeOverridePercent}% while ringing."
              } else {
                "Uses your device's current alarm stream volume."
              },
            checked = settings.volumeOverrideEnabled,
            onCheckedChange = { enabled ->
              onSetVolumeOverride(enabled, settings.volumeOverridePercent)
            },
            tag = "volume_override_switch",
          )

          AnimatedVisibility(visible = settings.volumeOverrideEnabled) {
            Slider(
              value = settings.volumeOverridePercent.toFloat(),
              onValueChange = { onSetVolumeOverride(true, it.roundToInt()) },
              valueRange = 50f..100f,
              steps = 9,
            )
          }

          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

          RuleToggleRow(
            icon = Icons.Filled.Vibration,
            title = "Strong Vibration Pattern",
            subtitle = "Pulses vibration alongside audio playback.",
            checked = settings.vibrationEnabled,
            onCheckedChange = onSetVibrationEnabled,
            tag = "vibration_switch",
          )

          Button(
            onClick = onToggleAlarmPreview,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("test_alarm_button"),
            colors =
              if (uiState.isPreviewPlaying) {
                ButtonDefaults.buttonColors(
                  containerColor = MaterialTheme.colorScheme.error,
                  contentColor = MaterialTheme.colorScheme.onError,
                )
              } else {
                ButtonDefaults.buttonColors()
              },
          ) {
            Icon(
              imageVector = if (uiState.isPreviewPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = if (uiState.isPreviewPlaying) "Stop Test Alarm" else "Test Alarm Sound & Vibration",
              fontWeight = FontWeight.SemiBold,
            )
          }
        }
      }
    }
  }

  if (pickingStartTime) {
    QuietTimePickerDialog(
      title = "Quiet Hours Start",
      initialMinutes = settings.quietHoursStartMinutes,
      onDismiss = { pickingStartTime = false },
      onConfirm = { newMinutes ->
        onSetQuietHours(true, newMinutes, settings.quietHoursEndMinutes)
        pickingStartTime = false
      },
    )
  }

  if (pickingEndTime) {
    QuietTimePickerDialog(
      title = "Quiet Hours End",
      initialMinutes = settings.quietHoursEndMinutes,
      onDismiss = { pickingEndTime = false },
      onConfirm = { newMinutes ->
        onSetQuietHours(true, settings.quietHoursStartMinutes, newMinutes)
        pickingEndTime = false
      },
    )
  }
}

@Composable
private fun RuleToggleRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  tag: String,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier.size(20.dp),
    )
    Spacer(modifier = Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(text = title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Spacer(modifier = Modifier.width(10.dp))
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier = Modifier.testTag(tag),
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuietTimePickerDialog(
  title: String,
  initialMinutes: Int,
  onDismiss: () -> Unit,
  onConfirm: (Int) -> Unit,
) {
  val state =
    rememberTimePickerState(
      initialHour = (initialMinutes / 60).coerceIn(0, 23),
      initialMinute = (initialMinutes % 60).coerceIn(0, 59),
      is24Hour = false,
    )
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { TimePicker(state = state) },
    confirmButton = {
      Button(onClick = { onConfirm(state.hour * 60 + state.minute) }) { Text("Set Time") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}
