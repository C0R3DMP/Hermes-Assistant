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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val RoseBlack = Color(0xFF000000)
private val RoseDeep = Color(0xFF05060A)
private val RoseRed = Color(0xFFFF1744)
private val RoseRedDim = Color(0xFF8B0014)
private val RoseWhite = Color(0xFFFFFFFF)
private val RoseHud = Color(0xFFB0B0B0)

/**
 * The ROSE voice visual.
 *
 * A deep-black holographic instrument: a luminous red elliptical orbital ring
 * near the centre, several thin white orbital paths at different angles and
 * speeds, a circular HUD structure with ticks and dots, a thin red diagonal
 * axis, and the ROSE lettering in the middle. Motion is continuous while the
 * sheet is active and disposes with it.
 *
 * State behaviour:
 *  - IDLE: slow orbital rotation, soft red breathing glow.
 *  - LISTENING: the red glow and the central ring respond to the real
 *    microphone level (no invented amplitude).
 *  - PROCESSING: rotation speeds change and a scanning arc appears.
 *  - SPEAKING: subtle red pulse, no microphone analysis.
 *  - ERROR: restrained dim red state, motion calmed.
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
        label = "rose_level",
    )

    val transition = rememberInfiniteTransition(label = "rose_motion")
    // Layer rotation speeds differ by state.
    val baseSpeed = when (phase) {
        VoicePhase.PROCESSING -> 2200
        VoicePhase.LISTENING -> 6000
        VoicePhase.SPEAKING -> 9000
        VoicePhase.ERROR -> 18000
        VoicePhase.IDLE -> 14000
    }
    val spinA by transition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(baseSpeed, easing = LinearEasing), RepeatMode.Restart),
        label = "rose_spin_a",
    )
    val spinB by transition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween((baseSpeed * 1.6f).toInt(), easing = LinearEasing), RepeatMode.Restart),
        label = "rose_spin_b",
    )
    val spinC by transition.animateFloat(
        initialValue = 0f, targetValue = -360f,
        animationSpec = infiniteRepeatable(tween((baseSpeed * 2.3f).toInt(), easing = LinearEasing), RepeatMode.Restart),
        label = "rose_spin_c",
    )
    val breath by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "rose_breath",
    )
    val scan by transition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "rose_scan",
    )
    val pulse by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "rose_pulse",
    )

    val redIntensity = when (phase) {
        VoicePhase.LISTENING -> 0.55f + 0.45f * level
        VoicePhase.SPEAKING -> 0.45f + 0.25f * pulse
        VoicePhase.PROCESSING -> 0.6f + 0.25f * breath
        VoicePhase.ERROR -> 0.35f
        VoicePhase.IDLE -> 0.30f + 0.25f * breath
    }

    val glowColors = remember(RoseRed) {
        listOf(RoseRed.copy(alpha = 0.55f), RoseRed.copy(alpha = 0.18f), Color.Transparent)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(300.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(300.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val r = size.minDimension / 2f

            // Deep black base with subtle radial depth.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(RoseDeep, RoseBlack),
                    center = center,
                    radius = r,
                ),
                radius = r,
                center = center,
            )

            // Circular HUD structure behind the ring.
            val hudRadius = r * 0.78f
            drawCircle(
                color = RoseHud.copy(alpha = 0.18f),
                radius = hudRadius,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
            // Tick marks around the HUD.
            val ticks = 48
            for (i in 0 until ticks) {
                val a = (i / ticks.toFloat()) * 2f * PI.toFloat()
                val inner = hudRadius * 0.92f
                val outer = hudRadius * 1.0f
                val isMajor = i % 6 == 0
                val len = if (isMajor) 1.0f else 0.55f
                val x1 = center.x + cos(a) * inner
                val y1 = center.y + sin(a) * inner
                val x2 = center.x + cos(a) * (inner + (outer - inner) * len)
                val y2 = center.y + sin(a) * (inner + (outer - inner) * len)
                drawLine(
                    color = if (isMajor) RoseWhite.copy(alpha = 0.55f) else RoseHud.copy(alpha = 0.35f),
                    start = Offset(x1, y1),
                    end = Offset(x2, y2),
                    strokeWidth = if (isMajor) 1.6.dp.toPx() else 0.8.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            // Small dots on the HUD.
            for (i in 0 until 12) {
                val a = (i / 12f) * 2f * PI.toFloat() + 0.13f
                val dr = hudRadius * 0.62f
                drawCircle(
                    color = if (i % 3 == 0) RoseRed.copy(alpha = 0.7f) else RoseWhite.copy(alpha = 0.45f),
                    radius = if (i % 3 == 0) 2.2.dp.toPx() else 1.4.dp.toPx(),
                    center = Offset(center.x + cos(a) * dr, center.y + sin(a) * dr),
                )
            }

            // Thin red diagonal axis crossing the composition.
            val axisLen = r * 1.35f
            val axisAngle = 35f
            rotate(degrees = axisAngle, pivot = center) {
                drawLine(
                    color = RoseRed.copy(alpha = 0.35f + 0.15f * breath),
                    start = Offset(center.x - axisLen, center.y),
                    end = Offset(center.x + axisLen, center.y),
                    strokeWidth = 1.dp.toPx(),
                )
            }

            // Layer 1: luminous red elliptical orbital ring near the centre (rotating).
            rotate(degrees = spinA, pivot = center) {
                val ringRx = r * 0.42f
                val ringRy = r * 0.26f
                // glow
                drawOval(
                    brush = Brush.radialGradient(
                        colors = glowColors,
                        center = center,
                        radius = ringRx * 1.6f,
                    ),
                    topLeft = Offset(center.x - ringRx * 1.6f, center.y - ringRy * 1.6f),
                    size = Size(ringRx * 3.2f, ringRy * 3.2f),
                )
                drawOval(
                    color = RoseRed.copy(alpha = redIntensity),
                    topLeft = Offset(center.x - ringRx, center.y - ringRy),
                    size = Size(ringRx * 2f, ringRy * 2f),
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round),
                )
            }

            // Layer 2 & 3: thin white orbital paths at different angles/speeds.
            for (layer in 0 until 3) {
                val angle = layer * 60f
                val speed = if (layer == 0) spinB else if (layer == 1) spinC else spinA * 0.7f
                val rx = r * (0.55f + layer * 0.12f)
                val ry = r * (0.30f + layer * 0.06f)
                rotate(degrees = angle + speed, pivot = center) {
                    drawOval(
                        color = RoseWhite.copy(alpha = 0.22f + 0.08f * breath),
                        topLeft = Offset(center.x - rx, center.y - ry),
                        size = Size(rx * 2f, ry * 2f),
                        style = Stroke(width = 0.9.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }

            // Orbital dots moving along the white paths.
            for (i in 0 until 6) {
                val pathAngle = (i / 6f) * 360f + spinB
                val rx = r * 0.62f
                val ry = r * 0.34f
                val a = Math.toRadians(pathAngle.toDouble())
                val x = center.x + (rx * cos(a).toFloat())
                val y = center.y + (ry * sin(a).toFloat())
                drawCircle(
                    color = if (i % 2 == 0) RoseWhite.copy(alpha = 0.85f) else RoseRed.copy(alpha = 0.8f),
                    radius = 2.0.dp.toPx(),
                    center = Offset(x, y),
                )
            }

            // Scanning arc while processing.
            if (phase == VoicePhase.PROCESSING) {
                val arcR = r * 0.5f
                rotate(degrees = scan, pivot = center) {
                    drawArc(
                        color = RoseRed.copy(alpha = 0.85f),
                        startAngle = 0f,
                        sweepAngle = 70f,
                        useCenter = false,
                        topLeft = Offset(center.x - arcR, center.y - arcR),
                        size = Size(arcR * 2f, arcR * 2f),
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }

            // Central red illuminated ring (around the ROSE lettering).
            val coreRingR = r * 0.26f
            drawCircle(
                color = RoseRed.copy(alpha = 0.25f + 0.2f * redIntensity),
                radius = coreRingR * 1.7f,
                center = center,
                style = Stroke(width = 6.dp.toPx()),
            )
            drawCircle(
                color = RoseRed.copy(alpha = 0.85f + 0.15f * redIntensity),
                radius = coreRingR,
                center = center,
                style = Stroke(width = 2.dp.toPx()),
            )
            // Red glow halo behind the ring.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(RoseRed.copy(alpha = 0.35f * redIntensity), Color.Transparent),
                    center = center,
                    radius = coreRingR * 2.4f,
                ),
                radius = coreRingR * 2.4f,
                center = center,
            )

            // Error state: calm dim overlay.
            if (phase == VoicePhase.ERROR) {
                drawCircle(
                    color = RoseRed.copy(alpha = 0.08f),
                    radius = r,
                    center = center,
                )
            }
        }

        // ROSE lettering overlaid in the centre.
        Text(
            text = "ROSE",
            style = TextStyle(
                color = RoseWhite,
                fontSize = 26.sp,
                fontWeight = FontWeight.Black,
                fontStyle = FontStyle.Italic,
                fontFamily = FontFamily.SansSerif,
                letterSpacing = 2.sp,
            ),
            modifier = Modifier.align(Alignment.Center),
        )
    }
}
