package com.openclaw.assistant.ui.voice

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/**
 * The central voice orb.
 *
 * One luminous sphere and one soft ambient glow, with a state that the user
 * can read at a glance:
 *  - IDLE: slow breathing.
 *  - LISTENING: the glow and the radius follow the real microphone level that
 *    the recognizer reports. No value is invented.
 *  - THINKING: one restrained rotating arc.
 *  - SPEAKING: slow playback waves (a reply is playing, not the microphone).
 *  - ERROR: a dim, still glow.
 *
 * All motion is created by infinite transitions inside this composable, so it
 * disposes with the sheet. The component never owns a resource.
 */
@Composable
fun VoiceOrb(
    phase: VoicePhase,
    audioLevel: Float,
    modifier: Modifier = Modifier,
) {
    val level by animateFloatAsState(
        targetValue = audioLevel.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 160, easing = LinearEasing),
        label = "voice_orb_level",
    )

    val transition = rememberInfiniteTransition(label = "voice_orb_motion")
    val breath by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "voice_orb_breath",
    )
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (phase) {
                    VoicePhase.THINKING -> 3200
                    VoicePhase.SPEAKING -> 7000
                    else -> 14000
                },
                easing = LinearEasing,
            ),
            repeatMode = RepeatMode.Restart,
        ),
        label = "voice_orb_spin",
    )
    val wave by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "voice_orb_wave",
    )

    val core = phaseAccent(phase)
    val deepCore = when (phase) {
        VoicePhase.LISTENING -> VoiceSkin.Primary
        VoicePhase.THINKING -> Color(0xFF4F46E5)
        VoicePhase.SPEAKING -> VoiceSkin.LoopEmerald
        VoicePhase.ERROR -> Color(0xFFB91C1C)
        VoicePhase.IDLE -> Color(0xFF334155)
    }

    // Brushes are built from remembered color lists, not from new lists per frame.
    val glowColors = remember(core) {
        listOf(core.copy(alpha = 0.38f), core.copy(alpha = 0.12f), Color.Transparent)
    }
    val coreColors = remember(core, deepCore) {
        listOf(
            Color.White.copy(alpha = 0.96f),
            core.copy(alpha = 0.92f),
            deepCore.copy(alpha = 0.85f),
        )
    }
    val sweepColors = remember(core) {
        listOf(Color.Transparent, core.copy(alpha = 0.85f), Color.Transparent)
    }
    val sweepBrush = remember(sweepColors) { Brush.sweepGradient(colors = sweepColors) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(248.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(248.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.135f

            // Loudness only changes the sphere while the microphone is open.
            val energy = when (phase) {
                VoicePhase.LISTENING -> 0.10f + 0.52f * level
                VoicePhase.SPEAKING -> 0.08f + 0.07f * sin(wave * 2f * PI.toFloat())
                VoicePhase.THINKING -> 0.06f + 0.04f * breath
                VoicePhase.IDLE -> 0.03f + 0.035f * breath
                VoicePhase.ERROR -> 0.02f
            }

            // Soft ambient glow.
            val glowRadius = baseRadius * (2.05f + 0.95f * energy)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = glowColors,
                    center = center,
                    radius = glowRadius,
                ),
                radius = glowRadius,
                center = center,
            )

            // Playback waves: a reply is audible, not the microphone.
            if (phase == VoicePhase.SPEAKING) {
                for (i in 0 until 2) {
                    val progress = (wave + i * 0.5f) % 1f
                    val ringRadius = baseRadius * (1.25f + progress * 2.0f)
                    drawCircle(
                        color = core.copy(alpha = (1f - progress) * 0.20f),
                        radius = ringRadius,
                        center = center,
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                }
            }

            // One restrained arc while the answer is on the way.
            if (phase == VoicePhase.THINKING) {
                val arcRadius = baseRadius * 1.55f
                rotate(degrees = spin, pivot = center) {
                    drawArc(
                        brush = sweepBrush,
                        startAngle = 0f,
                        sweepAngle = 120f,
                        useCenter = false,
                        topLeft = Offset(center.x - arcRadius, center.y - arcRadius),
                        size = androidx.compose.ui.geometry.Size(arcRadius * 2f, arcRadius * 2f),
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }

            // Core sphere.
            val coreRadius = baseRadius * (1f + energy)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = coreColors,
                    center = Offset(center.x - coreRadius * 0.28f, center.y - coreRadius * 0.30f),
                    radius = coreRadius * 1.55f,
                ),
                radius = coreRadius,
                center = center,
            )

            // Small specular highlight gives the sphere depth without a border.
            drawCircle(
                color = Color.White.copy(alpha = 0.20f),
                radius = coreRadius * 0.22f,
                center = Offset(center.x - coreRadius * 0.34f, center.y - coreRadius * 0.38f),
            )
        }
    }
}
