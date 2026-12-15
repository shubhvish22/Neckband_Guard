package com.example.ui.screens

import android.content.Intent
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
import androidx.compose.material.icons.automirrored.filled.VolumeUp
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.bluetooth.BluetoothMonitorHelper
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
  val context = LocalContext.current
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
          Text("When Should the Alarm Ring?", style = MaterialTheme.typography.titleMedium)

          RuleToggleRow(
            icon = Icons.Filled.Lock,
            title = "Ring even while using my phone",
            subtitle =
              if (settings.alertWhenUnlocked) {
                "Alarms will ring even when you are holding and using the phone."
              } else {
                "Recommended: Stays quiet while you are actively using your phone."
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
              "Rings even when the screen turns on by mistake inside a pocket, bag, or face-down on a table.",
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
              Text("Sleep Timer (Screen Left On)", style = MaterialTheme.typography.bodyLarge)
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
                "If your screen stays on with no music playing and no real touches, ring an alarm after this wait. Quick bumps or pocket touches will not reset it.",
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
            if (settings.idleScreenTimeoutSeconds > 0 && !uiState.systemHealth.hasUsageAccess) {
              Spacer(modifier = Modifier.height(6.dp))
              Text(
                text =
                  "To detect screen touches while you are in other apps, turn on 'Use While in Other Apps'. Screen-off and pocket alerts still work without it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
              )
              Spacer(modifier = Modifier.height(6.dp))
              OutlinedButton(
                onClick = {
                  runCatching {
                    context.startActivity(
                      BluetoothMonitorHelper.usageAccessSettingsIntent()
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                  }
                },
                modifier = Modifier.testTag("rules_usage_access_button"),
              ) {
                Text("Allow 'Use While in Other Apps'")
              }
            }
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
                Text("Wait Before Ringing", style = MaterialTheme.typography.bodyLarge)
              }
              Text(
                text = if (settings.graceDelaySeconds == 0) "Right away (0s)" else "${settings.graceDelaySeconds}s",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
              )
            }
            Text(
              text =
                "Short wait before the alarm rings. If your neckband magnets snap shut again in time, it stays quiet.",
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
              Text("Ignore Repeat Signals", style = MaterialTheme.typography.bodyLarge)
              Text(
                text = "${settings.dedupCooldownSeconds}s",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
              )
            }
            Text(
              text =
                "Stops the same connection from ringing twice in a row within a few seconds.",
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
            title = "Stay quiet during phone calls",
            subtitle = "Automatically stays silent when you are on a phone or video call.",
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
            title = "Bedtime / Quiet Hours",
            subtitle = "Stop alarms from ringing while you are sleeping or in a meeting.",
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
          Text("Alarm Sound & Vibration", style = MaterialTheme.typography.titleMedium)
          Text(
            text =
              "Plays through your phone's Alarm sound channel so it rings loudly even on Silent or Vibrate. Voice modes tell you what happened (locked, screen off, pocket, or unlocked with no audio) and remind you to turn off Bluetooth.",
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
              label = { Text("Spoken Voice") },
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
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            FilterChip(
              selected = settings.alarmToneMode == AlarmToneMode.RING_AND_VOICE,
              onClick = { onSetAlarmToneMode(AlarmToneMode.RING_AND_VOICE) },
              label = { Text("Ring + Voice") },
              leadingIcon = {
                Icon(
                  imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
              },
              modifier = Modifier.weight(1f).minimumInteractiveComponentSize(),
            )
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
                  text = settings.customAudioTitle ?: "My Sound",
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
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedButton(
              onClick = { audioPickerLauncher.launch(arrayOf("audio/*")) },
              modifier = Modifier.weight(1f).height(48.dp).testTag("pick_audio_button"),
            ) {
              Text(if (settings.customAudioUri == null) "Choose My Own Sound" else "Change Sound")
            }

            if (settings.customAudioUri != null) {
              TextButton(onClick = onClearCustomAudio) { Text("Clear") }
            }
          }

          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

          RuleToggleRow(
            icon = Icons.AutoMirrored.Filled.VolumeUp,
            title = "Make Alarm Extra Loud",
            subtitle =
              if (settings.volumeOverrideEnabled) {
                "Turns alarm volume up to ${settings.volumeOverridePercent}% while ringing."
              } else {
                "Uses your phone's normal alarm volume."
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
            title = "Strong Vibration",
            subtitle = "Vibrates strongly together with the alarm sound.",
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
              text = if (uiState.isPreviewPlaying) "Stop Test Sound" else "Test Alarm Sound & Vibration",
              fontWeight = FontWeight.SemiBold,
            )
          }
        }
      }
    }
  }

  if (pickingStartTime) {
    QuietTimePickerDialog(
      title = "Quiet Hours Start Time",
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
      title = "Quiet Hours End Time",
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
