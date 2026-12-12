package com.openclaw.assistant.ui.voice

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openclaw.assistant.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Colors of the dark Voice Mode surface.
 *
 * The card keeps its own dark surface instead of the app color scheme, so it
 * looks the same inside the app and as an assistant overlay above the home
 * screen.
 */
object VoiceSkin {
    /** Dark surface of the card. */
    val Surface = Color(0xFF111318)

    /** 1 dp hairline border around the card. */
    val Border = Color(0xFF262C38)

    /** Listening: calm sky blue. */
    val Listening = Color(0xFF38BDF8)

    /** Thinking: soft amber. */
    val Thinking = Color(0xFFF59E0B)

    /** Speaking: calm emerald. */
    val Speaking = Color(0xFF10B981)

    /** Idle and error accents. */
    val Idle = Color(0xFF64748B)
    val Error = Color(0xFFEF4444)

    /** Text on the card. */
    val OnSurface = Color(0xFFE8EAED)
    val Secondary = Color(0xFF9AA4B2)
}

/** Accent color for a phase: blue, amber, emerald, grey or red. */
fun phaseAccent(phase: VoicePhase): Color = when (phase) {
    VoicePhase.LISTENING -> VoiceSkin.Listening
    VoicePhase.THINKING -> VoiceSkin.Thinking
    VoicePhase.SPEAKING -> VoiceSkin.Speaking
    VoicePhase.ERROR -> VoiceSkin.Error
    VoicePhase.IDLE -> VoiceSkin.Idle
}

/**
 * Living waveform bar.
 *
 * The bars follow the microphone level and move by phase: a calm blue pulse
 * while listening, a slow amber flow while thinking and a soft emerald wave
 * while speaking.
 */
@Composable
fun LivingWaveformBar(
    phase: VoicePhase,
    audioLevel: Float,
    modifier: Modifier = Modifier,
) {
    val accent = phaseAccent(phase)
    val level by animateFloatAsState(
        targetValue = audioLevel.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 90, easing = LinearEasing),
        label = "wave_level",
    )
    val transition = rememberInfiniteTransition(label = "wave_time")
    val time by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wave_phase",
    )

    Canvas(
        modifier = modifier
            .height(64.dp)
            .semantics { contentDescription = phase.name },
    ) {
        val barCount = 29
        val gap = size.width / (barCount * 3.4f)
        val barWidth = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(1f)
        val centerY = size.height / 2f

        if (barWidth <= 0f) return@Canvas

        for (index in 0 until barCount) {
            val t = index / (barCount - 1).toFloat()
            // Taper towards the edges so the bar reads as one shape.
            val taper = (1f - abs(t - 0.5f) * 2f).coerceIn(0.18f, 1f)
            val wave = (sin(t * 5f * PI.toFloat() + time) * 0.5f + 0.5f)
            val flow = (sin(t * 3f * PI.toFloat() - time) * 0.5f + 0.5f)

            val drive = when (phase) {
                VoicePhase.LISTENING -> 0.22f + 0.78f * level
                VoicePhase.SPEAKING -> 0.30f + 0.70f * level
                VoicePhase.THINKING -> 0.28f + 0.14f * flow
                VoicePhase.ERROR -> 0.20f
                VoicePhase.IDLE -> 0.12f
            }

            val shape = when (phase) {
                VoicePhase.THINKING -> flow
                VoicePhase.IDLE, VoicePhase.ERROR -> 0.55f
                else -> wave
            }

            val halfHeight = size.height * 0.46f * drive * (0.35f + 0.65f * shape) * taper
            val x = index * (barWidth + gap)
            val alpha = (0.30f + 0.60f * drive * taper).coerceIn(0.15f, 0.95f)

            drawRoundRect(
                color = accent.copy(alpha = alpha),
                topLeft = Offset(x, centerY - halfHeight),
                size = Size(barWidth, halfHeight * 2f),
                cornerRadius = CornerRadius(barWidth / 2f),
            )
        }
    }
}

/** Small language switch: Auto, AR, TR, EN. */
@Composable
fun VoiceLanguageBar(
    selectedTag: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val auto = stringResource(R.string.voice_language_auto)
    val arabic = stringResource(R.string.voice_language_ar)
    val turkish = stringResource(R.string.voice_language_tr)
    val english = stringResource(R.string.voice_language_en)
    val selectedBase = normalizeLanguageBase(selectedTag)
    val accent = VoiceSkin.Listening

    Row(
        modifier = modifier.semantics { contentDescription = auto },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LanguagePill(
            label = auto,
            selected = selectedBase == null,
            accent = accent,
            onClick = { onSelect(null) },
        )
        LanguagePill(
            label = arabic,
            selected = selectedBase == "ar",
            accent = accent,
            onClick = { onSelect("ar-SA") },
        )
        LanguagePill(
            label = turkish,
            selected = selectedBase == "tr",
            accent = accent,
            onClick = { onSelect("tr-TR") },
        )
        LanguagePill(
            label = english,
            selected = selectedBase == "en",
            accent = accent,
            onClick = { onSelect("en-US") },
        )
    }
}

/** Language base of a BCP-47 tag: "tr-TR" and "tr" both return "tr". */
fun normalizeLanguageBase(tag: String?): String? {
    val clean = tag?.trim()?.takeIf { it.isNotEmpty() && !it.equals("auto", ignoreCase = true) }
        ?: return null
    return clean.substringBefore('-').lowercase()
}

@Composable
private fun LanguagePill(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) accent.copy(alpha = 0.16f) else Color.Transparent,
        border = BorderStroke(1.dp, if (selected) accent else VoiceSkin.Border),
        modifier = Modifier.semantics {
            role = Role.Button
            contentDescription = label
        },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) accent else VoiceSkin.Secondary,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
        )
    }
}

/**
 * The dark Voice Mode card.
 *
 * It holds the language switch, the living waveform, the live text of both
 * sides of the talk and three simple controls. It draws on its own dark
 * surface with a 1 dp border, so it needs no bright background behind it.
 */
@Composable
fun VoiceModeCard(
    phase: VoicePhase,
    languageTag: String?,
    partialText: String,
    userText: String,
    assistantText: String,
    errorMessage: String?,
    audioLevel: Float,
    micActive: Boolean,
    onLanguageSelected: (String?) -> Unit,
    onToggleMic: () -> Unit,
    continuousVoiceLoop: Boolean = true,
    onToggleContinuousLoop: () -> Unit = {},
    onStopSpeaking: () -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = phaseAccent(phase)
    val transcript = rememberScrollState()
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(phase) {
        if (phase == VoicePhase.LISTENING) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    Surface(
        modifier = modifier,
        color = VoiceSkin.Surface,
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(1.dp, VoiceSkin.Border),
        shadowElevation = 10.dp,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.voice_mode_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = VoiceSkin.Secondary,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    VoiceLanguageBar(
                        selectedTag = languageTag,
                        onSelect = onLanguageSelected,
                    )
                    LanguagePill(
                        label = stringResource(R.string.voice_loop),
                        selected = continuousVoiceLoop,
                        accent = VoiceSkin.Listening,
                        onClick = onToggleContinuousLoop,
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            LivingWaveformBar(
                phase = phase,
                audioLevel = audioLevel,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = phaseLabel(phase),
                style = MaterialTheme.typography.labelMedium,
                color = accent,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(14.dp))

            val liveText = partialText.ifBlank { userText }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 96.dp, max = 280.dp)
                    .verticalScroll(transcript),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (liveText.isNotBlank()) {
                    Text(
                        text = liveText,
                        fontSize = 20.sp,
                        lineHeight = 28.sp,
                        fontWeight = FontWeight.Medium,
                        color = VoiceSkin.OnSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (assistantText.isNotBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = assistantText,
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                        color = VoiceSkin.Secondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (liveText.isBlank() && assistantText.isBlank()) {
                    Text(
                        text = phaseHint(phase),
                        style = MaterialTheme.typography.bodyMedium,
                        color = VoiceSkin.Secondary,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            LaunchedEffect(assistantText, liveText) {
                transcript.animateScrollTo(transcript.maxValue)
            }

            if (phase == VoicePhase.ERROR && !errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = VoiceSkin.Error,
                    textAlign = TextAlign.Center,
                )
                TextButton(onClick = onRetry) {
                    Text(
                        text = stringResource(R.string.action_try_again),
                        color = VoiceSkin.Listening,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ControlButton(
                    icon = if (micActive) Icons.Default.Mic else Icons.Default.MicOff,
                    description = stringResource(
                        if (micActive) R.string.voice_mute else R.string.voice_unmute
                    ),
                    accent = accent,
                    onClick = onToggleMic,
                )
                Spacer(modifier = Modifier.width(14.dp))
                ControlButton(
                    icon = Icons.Default.Stop,
                    description = stringResource(R.string.voice_stop_speaking),
                    accent = accent,
                    enabled = phase == VoicePhase.SPEAKING,
                    onClick = onStopSpeaking,
                )
                Spacer(modifier = Modifier.width(14.dp))
                ControlButton(
                    icon = Icons.Default.Close,
                    description = stringResource(R.string.voice_close),
                    accent = VoiceSkin.Secondary,
                    onClick = onClose,
                )
            }
        }
    }
}

@Composable
private fun ControlButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    accent: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val haptic = LocalHapticFeedback.current
    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        enabled = enabled,
        shape = CircleShape,
        color = if (enabled) accent.copy(alpha = 0.14f) else Color.Transparent,
        border = BorderStroke(
            1.dp,
            if (enabled) accent.copy(alpha = 0.55f) else VoiceSkin.Border,
        ),
        modifier = Modifier
            .size(52.dp)
            .semantics {
                role = Role.Button
                contentDescription = description
            },
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) accent else VoiceSkin.Secondary.copy(alpha = 0.5f),
            modifier = Modifier
                .padding(14.dp)
                .size(24.dp),
        )
    }
}

/** Short state name on the card. */
@Composable
fun phaseLabel(phase: VoicePhase): String = when (phase) {
    VoicePhase.IDLE -> stringResource(R.string.state_ready)
    VoicePhase.LISTENING -> stringResource(R.string.state_listening)
    VoicePhase.THINKING -> stringResource(R.string.state_thinking)
    VoicePhase.SPEAKING -> stringResource(R.string.state_speaking)
    VoicePhase.ERROR -> stringResource(R.string.state_error)
}

/** One line that tells the user what to do now. */
@Composable
fun phaseHint(phase: VoicePhase): String = when (phase) {
    VoicePhase.IDLE -> stringResource(R.string.voice_hint_idle)
    VoicePhase.LISTENING -> stringResource(R.string.voice_hint_listening)
    VoicePhase.THINKING -> stringResource(R.string.voice_hint_thinking)
    VoicePhase.SPEAKING -> stringResource(R.string.voice_hint_speaking)
    VoicePhase.ERROR -> stringResource(R.string.voice_hint_error)
}
