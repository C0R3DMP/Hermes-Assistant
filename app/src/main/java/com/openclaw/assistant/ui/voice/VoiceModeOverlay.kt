package com.openclaw.assistant.ui.voice

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Full-screen Voice Mode as a modern bottom sheet.
 *
 * The sheet slides up over a dimmed chat, has rounded upper corners, one
 * ambient orb and a single floating control row. X, the scrim and the system
 * back gesture all run the same close path: the exit animation plays, then
 * [onClose] tells the ViewModel to close the session and release the
 * microphone.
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
    var shown by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    val visible = shown && !closing

    LaunchedEffect(Unit) { shown = true }

    // X, the scrim and back all close the session at once, so the microphone
    // stops immediately. The exit animation plays while the host removes the
    // sheet on its next frame.
    val requestClose: () -> Unit = {
        if (!closing) {
            closing = true
            onClose()
        }
    }
    val scrimInteraction = remember { MutableInteractionSource() }

    BackHandler(enabled = !closing) { requestClose() }

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(animationSpec = tween(220)),
            exit = fadeOut(animationSpec = tween(180)),
            modifier = Modifier.fillMaxSize(),
        ) {
            // The scrim also swallows taps, so a stray tap never reaches chat.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(VoiceSkin.BackgroundTop.copy(alpha = 0.78f))
                    .clickable(
                        interactionSource = scrimInteraction,
                        indication = null,
                        onClick = requestClose,
                    ),
            )
        }

        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(
                initialOffsetY = { fullHeight -> fullHeight },
                animationSpec = tween(380, easing = FastOutSlowInEasing),
            ) + fadeIn(animationSpec = tween(240)),
            exit = slideOutVertically(
                targetOffsetY = { fullHeight -> fullHeight / 3 },
                animationSpec = tween(220),
            ) + fadeOut(animationSpec = tween(180)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Surface(
                color = VoiceSkin.BackgroundBottom,
                shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
                shadowElevation = 28.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.94f)
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top),
                    ),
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
                    onClose = requestClose,
                    isLocalFastPathRunning = isLocalFastPathRunning,
                    fillsAvailableHeight = true,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
