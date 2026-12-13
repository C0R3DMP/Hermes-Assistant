package com.openclaw.assistant.ui.theme

import android.app.Activity
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.openclaw.assistant.R
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val OpenClawColorScheme = darkColorScheme(
    primary = ObsidianAccent,
    onPrimary = Color(0xFF04121B),
    primaryContainer = ObsidianAccentDeep,
    onPrimaryContainer = Color.White,
    secondary = ObsidianEmerald,
    onSecondary = Color(0xFF04140E),
    tertiary = ObsidianAccentDeep,
    onTertiary = Color.White,
    background = ObsidianBackground,
    onBackground = ObsidianTextPrimary,
    surface = ObsidianSurface,
    onSurface = ObsidianTextPrimary,
    surfaceVariant = ObsidianSurfaceElevated,
    onSurfaceVariant = ObsidianTextSecondary,
    surfaceContainerHighest = ObsidianSurfaceElevated,
    outline = ObsidianBorder,
    outlineVariant = ObsidianBorder,
    error = ObsidianError,
    onError = Color(0xFF2B0B0B)
)

// Manrope TTF not bundled — use system sans-serif to avoid FontNotFoundException
val Manrope = FontFamily.SansSerif

private val AppTypography = Typography(
    headlineLarge = Typography().headlineLarge.copy(fontFamily = Manrope),
    headlineMedium = Typography().headlineMedium.copy(fontFamily = Manrope),
    headlineSmall = Typography().headlineSmall.copy(fontFamily = Manrope),
    titleLarge = Typography().titleLarge.copy(fontFamily = Manrope),
    titleMedium = Typography().titleMedium.copy(fontFamily = Manrope),
    titleSmall = Typography().titleSmall.copy(fontFamily = Manrope),
    bodyLarge = Typography().bodyLarge.copy(fontFamily = Manrope),
    bodyMedium = Typography().bodyMedium.copy(fontFamily = Manrope),
    bodySmall = Typography().bodySmall.copy(fontFamily = Manrope),
    labelLarge = Typography().labelLarge.copy(fontFamily = Manrope),
    labelMedium = Typography().labelMedium.copy(fontFamily = Manrope),
    labelSmall = Typography().labelSmall.copy(fontFamily = Manrope)
)

@Composable
fun OpenClawAssistantTheme(
    content: @Composable () -> Unit
) {
    // Always use the OpenClaw dark scheme
    val colorScheme = OpenClawColorScheme
    
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val context = view.context
            if (context is Activity) {
                val window = context.window
                window.statusBarColor = colorScheme.background.toArgb()
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        content = content
    )
}
