package com.openclaw.assistant.ui.voice

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openclaw.assistant.R
import com.openclaw.assistant.service.AssistantState

/**
 * Full-screen Voice Mode.
 *
 * One state, one primary control. The microphone is the only large target;
 * stop, interrupt and close stay available without covering the transcript.
 */
@Composable
fun VoiceModeOverlay(
    phase: VoicePhase,
    partialText: String,
    userText: String,
    assistantText: String,
    errorMessage: String?,
    audioLevel: Float,
    onMicClick: () -> Unit,
    onStopSpeaking: () -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
) {
    val assistantState = when (phase) {
        VoicePhase.IDLE -> AssistantState.IDLE
        VoicePhase.LISTENING -> AssistantState.LISTENING
        VoicePhase.THINKING -> AssistantState.THINKING
        VoicePhase.SPEAKING -> AssistantState.SPEAKING
        VoicePhase.ERROR -> AssistantState.ERROR
    }
    val normalizedLevel = audioLevel.coerceIn(0f, 1f)

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.background,
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            MaterialTheme.colorScheme.background,
                        ),
                    ),
                )
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.voice_mode_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.voice_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                val sphereSize = (maxWidth.coerceAtMost(maxHeight * 0.9f) * 0.62f)
                    .coerceIn(150.dp, 260.dp)

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (phase == VoicePhase.LISTENING) {
                            ListeningRings(
                                audioLevel = normalizedLevel,
                                modifier = Modifier.size(sphereSize + 48.dp),
                            )
                        }
                        Box(
                            modifier = Modifier.size(sphereSize),
                            contentAlignment = Alignment.Center,
                        ) {
                            MorphingSphere(
                                state = assistantState,
                                audioLevel = normalizedLevel,
                                modifier = Modifier.size(sphereSize),
                            )
                            Icon(
                                imageVector = when (phase) {
                                    VoicePhase.LISTENING -> Icons.Default.Mic
                                    VoicePhase.ERROR -> Icons.Default.MicOff
                                    VoicePhase.SPEAKING -> Icons.Default.Stop
                                    else -> Icons.Default.Mic
                                },
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(sphereSize * 0.24f),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    Text(
                        text = phaseLabelText(phase),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = phaseHint(phase),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val liveText = partialText.ifBlank { userText }
                AnimatedVisibility(
                    visible = liveText.isNotBlank() && phase != VoicePhase.IDLE,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    TranscriptCard(
                        label = stringResource(R.string.voice_you_said),
                        text = liveText,
                        emphasized = true,
                    )
                }

                AnimatedVisibility(
                    visible = assistantText.isNotBlank() &&
                        (phase == VoicePhase.SPEAKING || phase == VoicePhase.THINKING),
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    TranscriptCard(
                        label = stringResource(R.string.voice_answer),
                        text = assistantText,
                        emphasized = false,
                    )
                }

                if (phase == VoicePhase.ERROR && !errorMessage.isNullOrBlank()) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Row {
                                TextButton(onClick = onRetry) {
                                    Text(stringResource(R.string.action_try_again))
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (phase == VoicePhase.SPEAKING) {
                    FilledTonalIconButton(
                        onClick = onStopSpeaking,
                        modifier = Modifier.size(56.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = stringResource(R.string.stop_description),
                        )
                    }
                    Spacer(modifier = Modifier.width(24.dp))
                }

                FloatingActionButton(
                    onClick = onMicClick,
                    containerColor = when (phase) {
                        VoicePhase.LISTENING -> MaterialTheme.colorScheme.error
                        VoicePhase.SPEAKING -> Color(0xFF2563EB)
                        VoicePhase.ERROR -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.primary
                    },
                    shape = CircleShape,
                    modifier = Modifier
                        .size(76.dp)
                        .semantics {
                            contentDescription = when (phase) {
                                VoicePhase.LISTENING -> "Stop listening"
                                VoicePhase.SPEAKING -> "Interrupt and speak"
                                VoicePhase.THINKING -> "Listening will cancel the request"
                                else -> "Start speaking"
                            }
                        },
                ) {
                    Icon(
                        imageVector = when (phase) {
                            VoicePhase.LISTENING -> Icons.Default.Stop
                            VoicePhase.SPEAKING -> Icons.Default.Mic
                            VoicePhase.ERROR -> Icons.Default.Mic
                            else -> Icons.Default.Mic
                        },
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(34.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = when (phase) {
                    VoicePhase.LISTENING -> stringResource(R.string.voice_hint_listening)
                    VoicePhase.THINKING -> stringResource(R.string.voice_hint_thinking)
                    VoicePhase.SPEAKING -> stringResource(R.string.voice_hint_speaking)
                    VoicePhase.ERROR -> stringResource(R.string.voice_hint_error)
                    VoicePhase.IDLE -> stringResource(R.string.voice_hint_idle)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun phaseLabelText(phase: VoicePhase): String = when (phase) {
    VoicePhase.IDLE -> stringResource(R.string.state_ready)
    VoicePhase.LISTENING -> stringResource(R.string.state_listening)
    VoicePhase.THINKING -> stringResource(R.string.state_thinking)
    VoicePhase.SPEAKING -> stringResource(R.string.state_speaking)
    VoicePhase.ERROR -> stringResource(R.string.state_error)
}

@Composable
private fun phaseHint(phase: VoicePhase): String = when (phase) {
    VoicePhase.IDLE -> stringResource(R.string.voice_hint_idle)
    VoicePhase.LISTENING -> stringResource(R.string.voice_hint_listening)
    VoicePhase.THINKING -> stringResource(R.string.voice_hint_thinking)
    VoicePhase.SPEAKING -> stringResource(R.string.voice_hint_speaking)
    VoicePhase.ERROR -> stringResource(R.string.voice_hint_error)
}

@Composable
private fun TranscriptCard(label: String, text: String, emphasized: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (emphasized) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = text,
                style = if (emphasized) {
                    MaterialTheme.typography.bodyLarge
                } else {
                    MaterialTheme.typography.bodyMedium
                },
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 8,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Two soft rings that expand with the microphone level while listening. */
@Composable
private fun ListeningRings(audioLevel: Float, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "listening_rings")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ring_pulse",
    )
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier = modifier) {
        val base = size.minDimension / 2f * 0.62f
        for (index in 0..1) {
            val progress = (pulse + index * 0.5f) % 1f
            val radius = base + (size.minDimension / 2f - base) * progress
            drawCircle(
                color = color.copy(alpha = (1f - progress) * (0.18f + 0.22f * audioLevel)),
                radius = radius,
                center = Offset(size.width / 2f, size.height / 2f),
            )
        }
    }
}
