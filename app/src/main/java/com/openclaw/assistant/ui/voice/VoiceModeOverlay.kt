package com.openclaw.assistant.ui.voice

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Full-screen Voice Mode.
 *
 * A dark canvas holds the [VoiceModeCard]: language switch, living waveform,
 * live text of both sides and three simple controls. No bright card and no
 * wavy sphere.
 */
@Composable
fun VoiceModeOverlay(
    phase: VoicePhase,
    partialText: String,
    userText: String,
    assistantText: String,
    errorMessage: String?,
    audioLevel: Float,
    languageTag: String?,
    continuousVoiceLoop: Boolean = true,
    isMicMuted: Boolean = false,
    onLanguageSelected: (String?) -> Unit,
    onToggleContinuousLoop: () -> Unit = {},
    onToggleMic: () -> Unit,
    onStopSpeaking: () -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    isLocalFastPathRunning: Boolean = false,
) {
    Surface(
        color = VoiceSkin.BackgroundTop,
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            VoiceSkin.BackgroundTop,
                            VoiceSkin.BackgroundBottom,
                            VoiceSkin.BackgroundTop,
                        ),
                    ),
                )
                // Top and side insets only: the card's action dock owns the
                // navigation-bar and IME insets, so the round mic button can
                // never sit on the system bar.
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                    ),
                )
                .padding(horizontal = 18.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            VoiceModeCard(
                phase = phase,
                languageTag = languageTag,
                continuousVoiceLoop = continuousVoiceLoop,
                partialText = partialText,
                userText = userText,
                assistantText = assistantText,
                errorMessage = errorMessage,
                audioLevel = audioLevel,
                micActive = !isMicMuted,
                onLanguageSelected = onLanguageSelected,
                onToggleContinuousLoop = onToggleContinuousLoop,
                onToggleMic = onToggleMic,
                onStopSpeaking = onStopSpeaking,
                onRetry = onRetry,
                onClose = onClose,
                isLocalFastPathRunning = isLocalFastPathRunning,
                fillsAvailableHeight = true,
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .fillMaxHeight(),
            )
        }
    }
}
