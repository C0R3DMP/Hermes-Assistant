package com.openclaw.assistant.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

private val HermesDarkColorScheme = darkColorScheme(
    primary = SlatePrimary,
    onPrimary = SlateOnPrimary,
    primaryContainer = SlatePrimaryContainer,
    onPrimaryContainer = SlateOnPrimaryContainer,
    secondary = SlateSecondary,
    onSecondary = SlateOnSecondary,
    secondaryContainer = SlateSecondaryContainer,
    onSecondaryContainer = SlateOnSecondaryContainer,
    tertiary = SlateTertiary,
    onTertiary = SlateOnTertiary,
    background = SlateBackground,
    onBackground = SlateTextPrimary,
    surface = SlateSurface,
    onSurface = SlateTextPrimary,
    surfaceVariant = SlateSurfaceHigh,
    onSurfaceVariant = SlateTextSecondary,
    surfaceContainerLowest = SlateSurfaceLowest,
    surfaceContainerLow = SlateSurfaceLow,
    surfaceContainer = SlateSurface,
    surfaceContainerHigh = SlateSurfaceHigh,
    surfaceContainerHighest = SlateSurfaceHighest,
    outline = SlateBorder,
    outlineVariant = SlateBorder,
    error = SlateError,
    onError = SlateOnError,
    errorContainer = SlateErrorContainer,
    onErrorContainer = SlateOnErrorContainer,
)

private val HermesLightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = LightOnPrimaryContainer,
    secondary = LightSecondary,
    onSecondary = LightOnSecondary,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = LightOnSecondaryContainer,
    tertiary = SlateTertiary,
    onTertiary = SlateOnTertiary,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceHigh,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLowest = LightSurfaceLowest,
    surfaceContainerLow = LightSurfaceLow,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightSurfaceHigh,
    surfaceContainerHighest = LightSurfaceHighest,
    outline = LightBorder,
    outlineVariant = LightBorder,
    error = LightError,
    onError = LightOnError,
)

// Kept as a public alias for any code referencing Manrope directly.
val Manrope = FontFamily.SansSerif

private val DefaultTypography = Typography()

private val AppTypography = Typography(
    headlineLarge = DefaultTypography.headlineLarge.copy(
        fontFamily = Manrope,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.4).sp,
        lineHeight = 38.sp,
    ),
    headlineMedium = DefaultTypography.headlineMedium.copy(
        fontFamily = Manrope,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.25).sp,
        lineHeight = 34.sp,
    ),
    headlineSmall = DefaultTypography.headlineSmall.copy(
        fontFamily = Manrope,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 30.sp,
    ),
    titleLarge = DefaultTypography.titleLarge.copy(
        fontFamily = Manrope,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.15).sp,
    ),
    titleMedium = DefaultTypography.titleMedium.copy(
        fontFamily = Manrope,
        fontWeight = FontWeight.Medium,
    ),
    titleSmall = DefaultTypography.titleSmall.copy(
        fontFamily = Manrope,
        fontWeight = FontWeight.Medium,
    ),
    bodyLarge = DefaultTypography.bodyLarge.copy(
        fontFamily = Manrope,
        lineHeight = 24.sp,
    ),
    bodyMedium = DefaultTypography.bodyMedium.copy(
        fontFamily = Manrope,
        lineHeight = 21.sp,
    ),
    bodySmall = DefaultTypography.bodySmall.copy(
        fontFamily = Manrope,
        lineHeight = 17.sp,
    ),
    labelLarge = DefaultTypography.labelLarge.copy(
        fontFamily = Manrope,
        fontWeight = FontWeight.Medium,
    ),
    labelMedium = DefaultTypography.labelMedium.copy(
        fontFamily = Manrope,
        fontWeight = FontWeight.Medium,
    ),
    labelSmall = DefaultTypography.labelSmall.copy(
        fontFamily = Manrope,
        fontWeight = FontWeight.Medium,
    ),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun OpenClawAssistantTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> HermesDarkColorScheme
        else -> HermesLightColorScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context as? Activity ?: return@SideEffect
            val window = activity.window
            window.statusBarColor = colorScheme.background.toArgb()
            window.navigationBarColor = colorScheme.background.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
