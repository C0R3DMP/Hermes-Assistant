package com.openclaw.assistant.ui.theme

import androidx.compose.ui.graphics.Color

// ---------------------------------------------------------------------------
// Hermes Slate Palette (replaces legacy neon-cyan Obsidian & lobster tokens)
// Calm, high-contrast neutral graphite with muted iris accent and soft teal.
// ---------------------------------------------------------------------------

// Dark neutrals (5-step Material 3 surface ladder)
val SlateBackground = Color(0xFF0D0F12)
val SlateSurfaceLowest = Color(0xFF0A0C0F)
val SlateSurfaceLow = Color(0xFF12151A)
val SlateSurface = Color(0xFF171B22)
val SlateSurfaceHigh = Color(0xFF1D222B)
val SlateSurfaceHighest = Color(0xFF242A35)
val SlateBorder = Color(0xFF2A313D)
val SlateTextPrimary = Color(0xFFF2F4F7)
val SlateTextSecondary = Color(0xFF98A2B3)

// Brand & semantic accents (dark)
val SlatePrimary = Color(0xFF8B9CFF)       // calm iris / periwinkle
val SlateOnPrimary = Color(0xFF11163A)
val SlatePrimaryContainer = Color(0xFF2A346A)
val SlateOnPrimaryContainer = Color(0xFFE4E8FF)
val SlateSecondary = Color(0xFF4CC9B0)     // soft muted teal
val SlateOnSecondary = Color(0xFF06251F)
val SlateSecondaryContainer = Color(0xFF183D36)
val SlateOnSecondaryContainer = Color(0xFFC9F5EB)
val SlateTertiary = Color(0xFFE8B468)      // warm muted amber
val SlateOnTertiary = Color(0xFF332100)
val SlateError = Color(0xFFF27D7D)
val SlateOnError = Color(0xFF3B0C0C)
val SlateErrorContainer = Color(0xFF561D1D)
val SlateOnErrorContainer = Color(0xFFFFDAD6)

// Light neutrals & accents (Material 3 system light mode support)
val LightBackground = Color(0xFFF6F7F9)
val LightSurfaceLowest = Color(0xFFFFFFFF)
val LightSurfaceLow = Color(0xFFF2F4F7)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceHigh = Color(0xFFECEFF3)
val LightSurfaceHighest = Color(0xFFE4E7EC)
val LightBorder = Color(0xFFD5DAE2)
val LightTextPrimary = Color(0xFF101828)
val LightTextSecondary = Color(0xFF475467)
val LightPrimary = Color(0xFF4653B8)
val LightOnPrimary = Color(0xFFFFFFFF)
val LightPrimaryContainer = Color(0xFFE2E6FF)
val LightOnPrimaryContainer = Color(0xFF141B4D)
val LightSecondary = Color(0xFF0F766E)
val LightOnSecondary = Color(0xFFFFFFFF)
val LightSecondaryContainer = Color(0xFFCCF2EC)
val LightOnSecondaryContainer = Color(0xFF042F2C)
val LightError = Color(0xFFC62828)
val LightOnError = Color(0xFFFFFFFF)

// ---------------------------------------------------------------------------
// Semantic aliases kept for existing screens so every surface inherits the
// unified Hermes Slate theme without broad, risky per-screen rewrites.
// ---------------------------------------------------------------------------
val ObsidianBackground = SlateBackground
val ObsidianSurface = SlateSurface
val ObsidianSurfaceElevated = SlateSurfaceHigh
val ObsidianTopBar = SlateSurfaceLow
val ObsidianBorder = SlateBorder
val ObsidianAccent = SlatePrimary
val ObsidianAccentDeep = SlatePrimaryContainer
val ObsidianEmerald = SlateSecondary
val ObsidianWarning = SlateTertiary
val ObsidianTextPrimary = SlateTextPrimary
val ObsidianTextSecondary = SlateTextSecondary
val ObsidianError = SlateError

// Unified Onboarding tokens (removes harsh white/indigo clash in dark flows)
val OnboardingGradientStart = SlateSurfaceLowest
val OnboardingGradientMid = SlatePrimaryContainer
val OnboardingGradientEnd = SlateSurface
val OnboardingSurface = SlateSurfaceHigh
val OnboardingBorder = SlateBorder
val OnboardingTextPrimary = SlateTextPrimary
val OnboardingTextSecondary = SlateTextSecondary
