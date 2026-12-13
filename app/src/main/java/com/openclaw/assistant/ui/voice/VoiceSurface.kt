package com.openclaw.assistant.ui.voice

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openclaw.assistant.R
import com.openclaw.assistant.speech.VoiceLanguage
import kotlin.math.PI
import kotlin.math.sin

/**
 * Obsidian AI palette for the dark Voice Mode surface and Chat UI.
 */
object VoiceSkin {
    val BackgroundTop = Color(0xFF0B0E14)
    val BackgroundBottom = Color(0xFF131824)
    val Surface = Color(0xFF131824)
    val GlassSurface = Color(0xFF161C2B)
    val Border = Color(0xFF263248)

    val Listening = Color(0xFF38BDF8)
    val Violet = Color(0xFF818CF8)
    val Thinking = Color(0xFFF59E0B)
    val Speaking = Color(0xFF34D399)
    val LoopEmerald = Color(0xFF10B981)
    val Idle = Color(0xFF64748B)
    val Error = Color(0xFFF87171)

    val OnSurface = Color(0xFFF8FAFC)
    val Secondary = Color(0xFF94A3B8)
    val AssistantText = Color(0xFFCBD5E1)
}

/** Accent color for a phase. */
fun phaseAccent(phase: VoicePhase): Color = when (phase) {
    VoicePhase.LISTENING -> VoiceSkin.Listening
    VoicePhase.THINKING -> VoiceSkin.Thinking
    VoicePhase.SPEAKING -> VoiceSkin.Speaking
    VoicePhase.ERROR -> VoiceSkin.Error
    VoicePhase.IDLE -> VoiceSkin.Idle
}

/**
 * Animated AI Orb / Fluid Halo.
 *
 * Replaces the dotted bar with a luminous energy orb and fluid concentric
 * halo rings driven by [phase] and [audioLevel].
 */
@Composable
fun AnimatedAiOrb(
    phase: VoicePhase,
    audioLevel: Float,
    modifier: Modifier = Modifier,
) {
    val level by animateFloatAsState(
        targetValue = audioLevel.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 100, easing = FastOutSlowInEasing),
        label = "orb_level",
    )
    val transition = rememberInfiniteTransition(label = "orb_motion")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orb_pulse",
    )
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orb_rotation",
    )

    val primaryColor = when (phase) {
        VoicePhase.LISTENING -> VoiceSkin.Listening
        VoicePhase.THINKING -> VoiceSkin.Violet
        VoicePhase.SPEAKING -> VoiceSkin.Speaking
        VoicePhase.ERROR -> VoiceSkin.Error
        VoicePhase.IDLE -> VoiceSkin.Idle
    }
    val secondaryColor = when (phase) {
        VoicePhase.LISTENING -> VoiceSkin.Violet
        VoicePhase.THINKING -> VoiceSkin.Thinking
        VoicePhase.SPEAKING -> VoiceSkin.Listening
        VoicePhase.ERROR -> VoiceSkin.Error.copy(alpha = 0.6f)
        VoicePhase.IDLE -> VoiceSkin.Listening.copy(alpha = 0.45f)
    }

    val shimmerColors = remember(primaryColor, secondaryColor) {
        listOf(
            Color.Transparent,
            primaryColor.copy(alpha = 0.85f),
            secondaryColor.copy(alpha = 0.85f),
            Color.Transparent,
        )
    }
    val glowColors = remember(primaryColor, secondaryColor) {
        listOf(
            primaryColor.copy(alpha = 0.45f),
            secondaryColor.copy(alpha = 0.18f),
            Color.Transparent,
        )
    }
    val coreColors = remember(primaryColor, secondaryColor) {
        listOf(
            Color.White.copy(alpha = 0.92f),
            primaryColor,
            secondaryColor,
        )
    }
    val shimmerBrush = remember(shimmerColors) { Brush.sweepGradient(colors = shimmerColors) }

    Box(
        modifier = modifier
            .height(148.dp)
            .semantics { contentDescription = phase.name },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(148.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.24f
            val breath = sin(pulse * 2f * PI.toFloat()) * 0.5f + 0.5f

            val dynamicBoost = when (phase) {
                VoicePhase.LISTENING -> 0.15f + 0.85f * level
                VoicePhase.SPEAKING -> 0.25f + 0.75f * (0.4f * breath + 0.6f * level)
                VoicePhase.THINKING -> 0.35f + 0.20f * breath
                VoicePhase.ERROR -> 0.15f
                VoicePhase.IDLE -> 0.10f + 0.12f * breath
            }

            // Outer fluid halo rings
            val ringCount = 3
            val baseStrokePx = 2.2f.dp.toPx()
            val stepStrokePx = 0.4f.dp.toPx()
            for (i in 0 until ringCount) {
                val wavePhase = (pulse + i / ringCount.toFloat()) % 1f
                val ringRadius = baseRadius * (1.25f + wavePhase * (0.85f + 0.45f * dynamicBoost))
                val ringAlpha = ((1f - wavePhase) * (0.35f + 0.30f * dynamicBoost)).coerceIn(0f, 0.65f)
                val ringColor = if (i % 2 == 0) primaryColor else secondaryColor
                drawCircle(
                    color = ringColor.copy(alpha = ringAlpha),
                    radius = ringRadius,
                    center = center,
                    style = Stroke(width = baseStrokePx - i * stepStrokePx),
                )
            }

            // Nebula shimmer arc for Thinking / Speaking (brush cached outside draw frame)
            if (phase == VoicePhase.THINKING || phase == VoicePhase.SPEAKING) {
                val arcRadius = baseRadius * 1.38f
                rotate(degrees = rotation, pivot = center) {
                    drawArc(
                        brush = shimmerBrush,
                        startAngle = 0f,
                        sweepAngle = 210f,
                        useCenter = false,
                        topLeft = Offset(center.x - arcRadius, center.y - arcRadius),
                        size = androidx.compose.ui.geometry.Size(arcRadius * 2f, arcRadius * 2f),
                        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }

            // Soft radial glow behind the core orb
            val glowRadius = baseRadius * (1.55f + 0.35f * dynamicBoost)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = glowColors,
                    center = center,
                    radius = glowRadius,
                ),
                radius = glowRadius,
                center = center,
            )

            // Core luminous orb
            val coreRadius = baseRadius * (0.92f + 0.22f * dynamicBoost)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = coreColors,
                    center = Offset(center.x - coreRadius * 0.25f, center.y - coreRadius * 0.25f),
                    radius = coreRadius * 1.4f,
                ),
                radius = coreRadius,
                center = center,
            )
        }
    }
}

/** Segmented language pill: [Auto | AR | TR | EN]. */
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

    Surface(
        modifier = modifier.semantics { contentDescription = auto },
        shape = RoundedCornerShape(50),
        color = VoiceSkin.BackgroundTop,
        border = BorderStroke(1.dp, VoiceSkin.Border),
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SegmentedLanguageOption(
                label = auto,
                selected = selectedBase == null,
                onClick = { onSelect(null) },
            )
            SegmentedLanguageOption(
                label = arabic,
                selected = selectedBase == "ar",
                onClick = { onSelect("ar-SA") },
            )
            SegmentedLanguageOption(
                label = turkish,
                selected = selectedBase == "tr",
                onClick = { onSelect("tr-TR") },
            )
            SegmentedLanguageOption(
                label = english,
                selected = selectedBase == "en",
                onClick = { onSelect("en-US") },
            )
        }
    }
}

@Composable
private fun SegmentedLanguageOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val accent = VoiceSkin.Listening
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) accent.copy(alpha = 0.22f) else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, accent.copy(alpha = 0.85f)) else null,
        modifier = Modifier.semantics {
            role = Role.Button
            contentDescription = label
        },
    ) {
        // A 48dp touch target keeps the small language pill thumb-friendly.
        Box(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .widthIn(min = 48.dp)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) VoiceSkin.OnSurface else VoiceSkin.Secondary,
            )
        }
    }
}

@Composable
private fun LoopTogglePill(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val label = stringResource(R.string.voice_loop)
    val accent = VoiceSkin.LoopEmerald
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (enabled) accent.copy(alpha = 0.18f) else VoiceSkin.BackgroundTop,
        border = BorderStroke(
            1.dp,
            if (enabled) accent.copy(alpha = 0.85f) else VoiceSkin.Border,
        ),
        modifier = Modifier.semantics {
            role = Role.Button
            contentDescription = label
        },
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Repeat,
                contentDescription = null,
                tint = if (enabled) accent else VoiceSkin.Secondary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (enabled) FontWeight.Bold else FontWeight.Medium,
                color = if (enabled) accent else VoiceSkin.Secondary,
            )
        }
    }
}

/**
 * Obsidian AI Voice Mode card.
 *
 * Used both inside ChatActivity ([VoiceModeOverlay]) and above the home screen
 * ([OpenClawSession]).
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
    isLocalFastPathRunning: Boolean = false,
    /**
     * True on a full-screen host: the transcript then takes the free height.
     * False above the home screen, where the card wraps its content.
     */
    fillsAvailableHeight: Boolean = false,
) {
    val status = VoiceUiStatusResolver.resolve(phase, isLocalFastPathRunning)
    val accent = statusAccent(status)
    val transcript = rememberScrollState()
    val haptic = LocalHapticFeedback.current
    val previewText = remember(assistantText) { SpokenTextPreview.strip(assistantText) }

    LaunchedEffect(phase) {
        if (phase == VoicePhase.LISTENING) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    val cardShape = RoundedCornerShape(28.dp)
    val luminousBorder = Brush.linearGradient(
        colors = listOf(
            VoiceSkin.Listening.copy(alpha = 0.35f),
            VoiceSkin.Violet.copy(alpha = 0.35f),
        ),
    )

    Surface(
        modifier = modifier,
        color = Color.Transparent,
        shape = cardShape,
        border = BorderStroke(1.dp, luminousBorder),
        shadowElevation = 16.dp,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .clip(cardShape)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            VoiceSkin.BackgroundTop,
                            VoiceSkin.BackgroundBottom,
                        ),
                    ),
                )
                // A weighted child needs a bounded parent height.
                .then(if (fillsAvailableHeight) Modifier.fillMaxHeight() else Modifier)
                .padding(horizontal = 18.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top Control Bar: [Auto | AR | TR | EN] + [Loop].
            // Fixed LTR: the language order is not a sentence, so RTL must not
            // mirror "Auto | AR | TR | EN" or push the loop pill to the left.
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        VoiceLanguageBar(
                            selectedTag = languageTag,
                            onSelect = onLanguageSelected,
                        )
                        LoopTogglePill(
                            enabled = continuousVoiceLoop,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggleContinuousLoop()
                            },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Animated AI Orb
            AnimatedAiOrb(
                phase = phase,
                audioLevel = audioLevel,
                modifier = Modifier.fillMaxWidth(),
            )

            // LTR keeps "Speaking..." with its dots on the right side.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Text(
                    text = statusLabel(status),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { contentDescription = status.name },
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Live Transcript Glass Card. On a full-screen host it takes the
            // free height, so a long reply scrolls instead of being cut.
            val liveText = partialText.ifBlank { userText }
            val transcriptSizing = if (fillsAvailableHeight) {
                Modifier.weight(1f)
            } else {
                Modifier.heightIn(min = 96.dp, max = 240.dp)
            }
            Surface(
                modifier = Modifier.fillMaxWidth().then(transcriptSizing),
                shape = RoundedCornerShape(20.dp),
                color = VoiceSkin.GlassSurface.copy(alpha = 0.72f),
                border = BorderStroke(1.dp, VoiceSkin.Border),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(transcript)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (liveText.isNotBlank()) {
                        val userDir = directionForText(liveText)
                        CompositionLocalProvider(LocalLayoutDirection provides userDir) {
                            Text(
                                text = liveText,
                                fontSize = 19.sp,
                                lineHeight = 27.sp,
                                fontWeight = FontWeight.Medium,
                                color = VoiceSkin.OnSurface,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    if (previewText.isNotBlank()) {
                        if (liveText.isNotBlank()) {
                            Spacer(modifier = Modifier.height(10.dp))
                        }
                        val assistantDir = directionForText(previewText)
                        CompositionLocalProvider(LocalLayoutDirection provides assistantDir) {
                            Text(
                                text = previewText,
                                fontSize = 15.sp,
                                lineHeight = 23.sp,
                                color = VoiceSkin.AssistantText,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    if (liveText.isBlank() && previewText.isBlank()) {
                        Text(
                            text = statusHint(status),
                            style = MaterialTheme.typography.bodyMedium,
                            color = VoiceSkin.Secondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            LaunchedEffect(assistantText, liveText) {
                transcript.animateScrollTo(transcript.maxValue)
            }

            // Sleek Error Card
            if (phase == VoicePhase.ERROR && !errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = VoiceSkin.Error.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, VoiceSkin.Error.copy(alpha = 0.45f)),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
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
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Bottom Action Dock: [Close (X)]  [Primary Mic / Stop]  [Mute / Stop Speaking].
            // The navigation-bar inset keeps the round button off the system bar,
            // and the IME inset keeps it visible when the keyboard is open. The
            // row stays LTR so the three buttons keep their order in Arabic.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding(),
                horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DockButton(
                    icon = Icons.Default.Close,
                    description = stringResource(R.string.voice_close),
                    accent = VoiceSkin.Secondary,
                    size = 48.dp,
                    iconSize = 22.dp,
                    onClick = onClose,
                )

                val primaryIsSpeaking = phase == VoicePhase.SPEAKING
                val primaryIcon = when {
                    primaryIsSpeaking -> Icons.Default.Stop
                    micActive -> Icons.Default.Mic
                    else -> Icons.Default.MicOff
                }
                val primaryDesc = when {
                    primaryIsSpeaking -> stringResource(R.string.voice_stop_speaking)
                    micActive -> stringResource(R.string.voice_mute)
                    else -> stringResource(R.string.voice_unmute)
                }
                val primaryAccent = when {
                    primaryIsSpeaking -> VoiceSkin.Speaking
                    micActive -> VoiceSkin.Listening
                    else -> VoiceSkin.Idle
                }
                DockButton(
                    icon = primaryIcon,
                    description = primaryDesc,
                    accent = primaryAccent,
                    size = 66.dp,
                    iconSize = 28.dp,
                    glowing = primaryIsSpeaking || (micActive && phase == VoicePhase.LISTENING),
                    onClick = {
                        if (primaryIsSpeaking) {
                            onStopSpeaking()
                        } else {
                            onToggleMic()
                        }
                    },
                )

                val rightIsSpeaking = phase == VoicePhase.SPEAKING
                DockButton(
                    icon = if (rightIsSpeaking) {
                        Icons.Default.VolumeOff
                    } else if (micActive) {
                        Icons.Default.MicOff
                    } else {
                        Icons.Default.Mic
                    },
                    description = if (rightIsSpeaking) {
                        stringResource(R.string.voice_stop_speaking)
                    } else if (micActive) {
                        stringResource(R.string.voice_mute)
                    } else {
                        stringResource(R.string.voice_unmute)
                    },
                    accent = if (rightIsSpeaking) VoiceSkin.Speaking else if (!micActive) VoiceSkin.Error else VoiceSkin.Secondary,
                    size = 48.dp,
                    iconSize = 22.dp,
                    onClick = {
                        if (rightIsSpeaking) {
                            onStopSpeaking()
                        } else {
                            onToggleMic()
                        }
                    },
                )
            }
            }
        }
    }
}

private fun directionForText(text: String): LayoutDirection {
    return if (VoiceLanguage.detect(text) == VoiceLanguage.SpokenLanguage.ARABIC) {
        LayoutDirection.Rtl
    } else {
        LayoutDirection.Ltr
    }
}

@Composable
private fun DockButton(
    icon: ImageVector,
    description: String,
    accent: Color,
    size: Dp,
    iconSize: Dp,
    onClick: () -> Unit,
    enabled: Boolean = true,
    glowing: Boolean = false,
) {
    val haptic = LocalHapticFeedback.current
    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        enabled = enabled,
        shape = CircleShape,
        color = when {
            !enabled -> Color.Transparent
            glowing -> accent.copy(alpha = 0.24f)
            else -> VoiceSkin.GlassSurface
        },
        border = BorderStroke(
            width = if (glowing) 1.5.dp else 1.dp,
            color = when {
                !enabled -> VoiceSkin.Border
                glowing -> accent
                else -> accent.copy(alpha = 0.45f)
            },
        ),
        shadowElevation = if (glowing) 10.dp else 0.dp,
        modifier = Modifier
            .size(size)
            .semantics {
                role = Role.Button
                contentDescription = description
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) accent else VoiceSkin.Secondary.copy(alpha = 0.45f),
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/** Accent color for a visible status; a local command uses the emerald accent. */
fun statusAccent(status: VoiceUiStatus): Color = when (status) {
    VoiceUiStatus.LOCAL -> VoiceSkin.LoopEmerald
    VoiceUiStatus.IDLE -> VoiceSkin.Idle
    VoiceUiStatus.LISTENING -> VoiceSkin.Listening
    VoiceUiStatus.THINKING -> VoiceSkin.Thinking
    VoiceUiStatus.SPEAKING -> VoiceSkin.Speaking
    VoiceUiStatus.ERROR -> VoiceSkin.Error
}

/** Short state name on the card. */
@Composable
fun statusLabel(status: VoiceUiStatus): String = when (status) {
    VoiceUiStatus.LOCAL -> stringResource(R.string.state_local_executing)
    VoiceUiStatus.IDLE -> stringResource(R.string.state_ready)
    VoiceUiStatus.LISTENING -> stringResource(R.string.state_listening)
    VoiceUiStatus.THINKING -> stringResource(R.string.state_thinking)
    VoiceUiStatus.SPEAKING -> stringResource(R.string.state_speaking)
    VoiceUiStatus.ERROR -> stringResource(R.string.state_error)
}

/** One line that tells the user what happens now. */
@Composable
fun statusHint(status: VoiceUiStatus): String = when (status) {
    VoiceUiStatus.LOCAL -> stringResource(R.string.voice_hint_local)
    VoiceUiStatus.IDLE -> stringResource(R.string.voice_hint_idle)
    VoiceUiStatus.LISTENING -> stringResource(R.string.voice_hint_listening)
    VoiceUiStatus.THINKING -> stringResource(R.string.voice_hint_thinking)
    VoiceUiStatus.SPEAKING -> stringResource(R.string.voice_hint_speaking)
    VoiceUiStatus.ERROR -> stringResource(R.string.voice_hint_error)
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
