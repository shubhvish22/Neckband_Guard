package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkColorScheme =
  darkColorScheme(
    primary = ElectricCyan,
    onPrimary = DeepNavyBg,
    primaryContainer = DeepCyanContainer,
    onPrimaryContainer = IceCyanText,
    secondary = ShieldEmerald,
    onSecondary = DeepNavyBg,
    secondaryContainer = ShieldEmeraldContainer,
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = SnoozeAmber,
    onTertiary = DeepNavyBg,
    tertiaryContainer = SnoozeAmberContainer,
    onTertiaryContainer = Color(0xFFFDE68A),
    error = AlarmCrimson,
    onError = Color.White,
    errorContainer = AlarmCrimsonContainer,
    onErrorContainer = Color(0xFFFFCDD6),
    background = DeepNavyBg,
    onBackground = Color(0xFFF1F5F9),
    surface = MidnightSurface,
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = SlateSurfaceVariant,
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF284162),
    outlineVariant = Color(0xFF1A304D),
  )

private val LightColorScheme =
  lightColorScheme(
    primary = LightCyanPrimary,
    onPrimary = Color.White,
    primaryContainer = LightCyanContainer,
    onPrimaryContainer = Color(0xFF002029),
    secondary = LightShieldEmerald,
    onSecondary = Color.White,
    secondaryContainer = LightShieldEmeraldContainer,
    onSecondaryContainer = Color(0xFF022C22),
    tertiary = LightSnoozeAmber,
    onTertiary = Color.White,
    tertiaryContainer = LightSnoozeAmberContainer,
    onTertiaryContainer = Color(0xFF451A03),
    error = LightAlarmCrimson,
    onError = Color.White,
    errorContainer = LightAlarmCrimsonContainer,
    onErrorContainer = Color(0xFF450A0A),
    background = LightIceBg,
    onBackground = LightNavyText,
    surface = LightCardSurface,
    onSurface = LightNavyText,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightMutedText,
    outline = Color(0xFFCBD5E1),
    outlineVariant = Color(0xFFE2E8F0),
  )

@Immutable
data class GuardExtendedColors(
  val armedAccent: Color,
  val armedContainer: Color,
  val snoozedAccent: Color,
  val snoozedContainer: Color,
  val alarmAccent: Color,
  val alarmContainer: Color,
  val elevatedCard: Color,
)

private val DarkExtendedColors =
  GuardExtendedColors(
    armedAccent = ShieldEmerald,
    armedContainer = ShieldEmeraldContainer,
    snoozedAccent = SnoozeAmber,
    snoozedContainer = SnoozeAmberContainer,
    alarmAccent = AlarmCrimson,
    alarmContainer = AlarmCrimsonContainer,
    elevatedCard = ElevatedSlate,
  )

private val LightExtendedColors =
  GuardExtendedColors(
    armedAccent = LightShieldEmerald,
    armedContainer = LightShieldEmeraldContainer,
    snoozedAccent = LightSnoozeAmber,
    snoozedContainer = LightSnoozeAmberContainer,
    alarmAccent = LightAlarmCrimson,
    alarmContainer = LightAlarmCrimsonContainer,
    elevatedCard = Color(0xFFF8FAFC),
  )

val LocalGuardColors = staticCompositionLocalOf { DarkExtendedColors }

val AppShapes =
  Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
  )

@Composable
fun BluetoothGuardTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  content: @Composable () -> Unit,
) {
  val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
  val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors

  androidx.compose.runtime.CompositionLocalProvider(LocalGuardColors provides extendedColors) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = AppTypography,
      shapes = AppShapes,
      content = content,
    )
  }
}
