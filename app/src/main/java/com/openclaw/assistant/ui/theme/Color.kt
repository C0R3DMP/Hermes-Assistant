package com.openclaw.assistant.ui.theme

import androidx.compose.ui.graphics.Color

// Obsidian AI palette: one dark scheme for Home, Chat and Voice Mode.
val ObsidianBackground = Color(0xFF0B0E14)
val ObsidianSurface = Color(0xFF131824)
val ObsidianSurfaceElevated = Color(0xFF161C2B)
val ObsidianTopBar = Color(0xFF0F131C)
val ObsidianBorder = Color(0xFF1F2937)
val ObsidianAccent = Color(0xFF38BDF8) // cyan
val ObsidianAccentDeep = Color(0xFF2563EB) // blue
val ObsidianEmerald = Color(0xFF10B981)
val ObsidianWarning = Color(0xFFF59E0B)
val ObsidianTextPrimary = Color(0xFFF8FAFC)
val ObsidianTextSecondary = Color(0xFF94A3B8)
val ObsidianError = Color(0xFFF87171)

// Legacy lobster palette. Kept for the few screens that still name it.
val OpenClawOrange = Color(0xFFFF5722) // Deprecated: use ObsidianAccent
val OpenClawPopYellow = Color(0xFFFFD600) // Deprecated: use ObsidianWarning
val OpenClawDarkGrey = Color(0xFF121212) // Deprecated: use ObsidianBackground
val OpenClawSurfaceGrey = Color(0xFF1E1E1E) // Deprecated: use ObsidianSurface
val OpenClawBlue = Color(0xFF283593) // Deprecated: Kept for compat but should be avoided
val OpenClawTextPrimary = Color(0xFFEEEEEE)
val OpenClawTextSecondary = Color(0xFFB0B0B0)
val OpenClawError = Color(0xFFD32F2F)

// WakeHermesClaw onboarding tokens. Keep this flow calmer than the legacy lobster palette:
// it has to read like a setup tool for OpenClaw + Hermes, not a promo screen.
val OnboardingGradientStart = Color(0xFFF8FAFC)
val OnboardingGradientMid = Color(0xFF4F46E5)
val OnboardingGradientEnd = Color(0xFFE0F2FE)
val OnboardingSurface = Color(0xFFFFFFFF)
val OnboardingBorder = Color(0xFFE2E8F0)
val OnboardingTextPrimary = Color(0xFF0F172A)
val OnboardingTextSecondary = Color(0xFF475569)
