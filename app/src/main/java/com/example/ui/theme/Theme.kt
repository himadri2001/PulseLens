package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.data.ThemeMode

@Immutable
data class BiometricPalette(
  val heartPulse: Color,
  val respMint: Color,
  val spo2Cyan: Color,
  val signalGood: Color,
  val signalFair: Color,
  val signalLow: Color,
  val isDark: Boolean,
)

private val DarkBiometricPalette =
  BiometricPalette(
    heartPulse = BioCoralDark,
    respMint = PulmonaryMintDark,
    spo2Cyan = OxygenCyanDark,
    signalGood = SignalEmeraldDark,
    signalFair = SignalAmberDark,
    signalLow = BioCoralDark,
    isDark = true,
  )

private val LightBiometricPalette =
  BiometricPalette(
    heartPulse = BioCoralLight,
    respMint = PulmonaryMintLight,
    spo2Cyan = OxygenCyanLight,
    signalGood = SignalEmeraldLight,
    signalFair = SignalAmberLight,
    signalLow = BioCoralLight,
    isDark = false,
  )

val LocalBiometricPalette = staticCompositionLocalOf { DarkBiometricPalette }

private val DarkColorScheme =
  darkColorScheme(
    primary = OxygenCyanDark,
    onPrimary = DarkBackground,
    primaryContainer = Color(0xFF0C354D),
    onPrimaryContainer = Color(0xFFBAE6FD),
    secondary = PulmonaryMintDark,
    onSecondary = DarkBackground,
    secondaryContainer = Color(0xFF0E3734),
    onSecondaryContainer = Color(0xFF99F6E4),
    tertiary = BioCoralDark,
    onTertiary = DarkBackground,
    tertiaryContainer = Color(0xFF4C1120),
    onTertiaryContainer = Color(0xFFFFCCD5),
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
    error = BioCoralDark,
  )

private val LightColorScheme =
  lightColorScheme(
    primary = OxygenCyanLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = PulmonaryMintLight,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCFBF1),
    onSecondaryContainer = Color(0xFF134E4A),
    tertiary = BioCoralLight,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE4E6),
    onTertiaryContainer = Color(0xFF881337),
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
    error = BioCoralLight,
  )

private val PulseLensShapes =
  Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
  )

@Composable
fun PulseLensTheme(
  themeMode: ThemeMode = ThemeMode.SYSTEM,
  content: @Composable () -> Unit,
) {
  val useDark =
    when (themeMode) {
      ThemeMode.SYSTEM -> isSystemInDarkTheme()
      ThemeMode.DARK -> true
      ThemeMode.LIGHT -> false
    }

  val colorScheme = if (useDark) DarkColorScheme else LightColorScheme
  val bioPalette = if (useDark) DarkBiometricPalette else LightBiometricPalette

  val view = LocalView.current
  if (!view.isInEditMode) {
    SideEffect {
      val window = (view.context as? Activity)?.window
      if (window != null) {
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !useDark
        WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !useDark
      }
    }
  }

  CompositionLocalProvider(LocalBiometricPalette provides bioPalette) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = PulseLensTypography,
      shapes = PulseLensShapes,
      content = content,
    )
  }
}
