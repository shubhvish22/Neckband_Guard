package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.GuardStatus
import com.example.guard.ActiveAlarmState
import com.example.ui.theme.LocalGuardColors
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ActiveAlarmBanner(
  activeAlarm: ActiveAlarmState,
  onStopAlarm: () -> Unit,
  onSnoozeAlarm: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val guardColors = LocalGuardColors.current
  val pulseTransition = rememberInfiniteTransition(label = "alarm_pulse")
  val pulseAlphaState =
    pulseTransition.animateFloat(
      initialValue = 0.28f,
      targetValue = 0.72f,
      animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
      label = "pulse_alpha",
    )
  val formattedTime =
    remember(activeAlarm.triggeredAtMillis) {
      if (activeAlarm.triggeredAtMillis > 0L) {
        DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(activeAlarm.triggeredAtMillis))
      } else {
        "Just now"
      }
    }

  Card(
    modifier = modifier.fillMaxWidth().testTag("active_alarm_banner"),
    shape = MaterialTheme.shapes.large,
    colors =
      CardDefaults.cardColors(
        containerColor = guardColors.alarmContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
      ),
  ) {
    Column(modifier = Modifier.padding(18.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
          modifier =
            Modifier.size(44.dp)
              .clip(CircleShape)
              .drawBehind {
                drawCircle(color = guardColors.alarmAccent.copy(alpha = pulseAlphaState.value))
              },
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Filled.Warning,
            contentDescription = "Active alarm alert",
            tint = Color.White,
            modifier = Modifier.size(24.dp),
          )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "BLUETOOTH CONNECTED BY MISTAKE",
            style = MaterialTheme.typography.labelMedium,
            color = guardColors.alarmAccent,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = activeAlarm.deviceName.ifBlank { "Bluetooth Headphones" },
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onErrorContainer,
          )
          Text(
            text = "${activeAlarm.triggerReason.shortSummary(activeAlarm.deviceName)} • $formattedTime",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f),
          )
        }
      }

      Spacer(modifier = Modifier.height(14.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Button(
          onClick = onStopAlarm,
          modifier = Modifier.weight(1f).height(48.dp).testTag("stop_alarm_button"),
          colors =
            ButtonDefaults.buttonColors(
              containerColor = guardColors.alarmAccent,
              contentColor = Color.White,
            ),
        ) {
          Icon(
            imageVector = Icons.Filled.NotificationsOff,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text("Stop Alarm", fontWeight = FontWeight.Bold)
        }

        OutlinedButton(
          onClick = onSnoozeAlarm,
          modifier = Modifier.weight(1f).height(48.dp).testTag("snooze_alarm_button"),
        ) {
          Icon(
            imageVector = Icons.Filled.Snooze,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text("Snooze")
        }
      }
    }
  }
}

@Composable
fun GuardRadarBackdrop(
  status: GuardStatus,
  isAlarmRinging: Boolean,
  modifier: Modifier = Modifier,
  isPendingGrace: Boolean = false,
) {
  val guardColors = LocalGuardColors.current
  val targetColor =
    when {
      isAlarmRinging -> guardColors.alarmAccent
      status == GuardStatus.ARMED -> guardColors.armedAccent
      status == GuardStatus.SNOOZED -> guardColors.snoozedAccent
      else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    }

  val animatedColorState =
    animateColorAsState(
      targetValue = targetColor,
      animationSpec = tween(400),
      label = "radar_color",
    )

  val animateRings = isAlarmRinging || isPendingGrace
  val sweepProgressState =
    if (animateRings) {
      val infiniteTransition = rememberInfiniteTransition(label = "radar_rings")
      infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec =
          infiniteRepeatable(
            animation =
              tween(
                durationMillis = if (isAlarmRinging) 1100 else 2200,
                easing = FastOutSlowInEasing,
              ),
            repeatMode = RepeatMode.Restart,
          ),
        label = "sweep",
      )
    } else {
      null
    }

  Canvas(modifier = modifier) {
    val animatedColor = animatedColorState.value
    val sweepProgress = sweepProgressState?.value ?: 0f
    val center = Offset(size.width * 0.84f, size.height * 0.48f)
    val maxRadius = size.minDimension * 0.85f

    drawCircle(
      brush =
        Brush.radialGradient(
          colors = listOf(animatedColor.copy(alpha = 0.22f), Color.Transparent),
          center = center,
          radius = maxRadius * 1.1f,
        ),
      radius = maxRadius * 1.1f,
      center = center,
    )

    val ringCount = 3
    for (i in 0 until ringCount) {
      val phase = ((sweepProgress + i / ringCount.toFloat()) % 1f)
      val radius = maxRadius * (0.25f + phase * 0.75f)
      val alpha =
        if (!animateRings) {
          0.08f * (1f - phase)
        } else {
          0.35f * (1f - phase)
        }
      drawCircle(
        color = animatedColor.copy(alpha = alpha),
        radius = radius,
        center = center,
        style = Stroke(width = 2.dp.toPx()),
      )
    }
  }
}

fun formatDurationMillis(millis: Long): String {
  val totalSeconds = (millis / 1000L).coerceAtLeast(0L)
  val hours = totalSeconds / 3600L
  val minutes = (totalSeconds % 3600L) / 60L
  val seconds = totalSeconds % 60L
  return if (hours > 0L) {
    String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
  } else {
    String.format(Locale.US, "%02d:%02d", minutes, seconds)
  }
}

fun formatTimeOfDay(totalMinutes: Int): String {
  val normalized = ((totalMinutes % 1440) + 1440) % 1440
  val hour24 = normalized / 60
  val minute = normalized % 60
  val amPm = if (hour24 < 12) "AM" else "PM"
  val hour12 =
    when {
      hour24 == 0 -> 12
      hour24 > 12 -> hour24 - 12
      else -> hour24
    }
  return String.format(Locale.US, "%d:%02d %s", hour12, minute, amPm)
}
