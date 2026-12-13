package com.openclaw.assistant.ui.voice

import androidx.compose.foundation.background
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openclaw.assistant.R

/**
 * Obsidian AI palette for the dark Voice Mode sheet and Chat UI.
 */
object VoiceSkin {
    val BackgroundTop = Color(0xFF000000)
    val BackgroundBottom = Color(0xFF05060A)
    val Surface = Color(0xFF131824)
    val GlassSurface = Color(0xFF161C2B)
    val Border = Color(0xFF263248)
    val Primary = Color(0xFF2563EB)

    val RoseRed = Color(0xFFFF1744)
    val Listening = Color(0xFFFF1744)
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
 * One text element with the direction of its own content.
 *
 * The screen is never flipped as a whole. An English hint stays LTR on an
 * Arabic device, an Arabic sentence stays RTL, and mixed text keeps the
 * punctuation of its own paragraph on the correct side.
 */
@Composable
private fun VoiceText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Center,
    fontWeight: FontWeight? = null,
    direction: VoiceTextDirection = VoiceTextDirectionResolver.forContent(text),
) {
    val layout = if (direction == VoiceTextDirection.RTL) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides layout) {
        Text(
            text = text,
            style = style.copy(textDirection = TextDirection.Content),
            color = color,
            fontWeight = fontWeight,
            textAlign = textAlign,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
    }
}

/**
 * Obsidian AI Voice Mode sheet content.
 *
 * Used inside [VoiceModeOverlay] (in-app chat) and above the home screen
 * ([AssistantUI]). One background, one orb, three controls and short text:
 * there are no nested bordered cards.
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
     * True on a full-screen host: the middle area takes the free height.
     * False above the home screen, where the card wraps its content.
     */
    fillsAvailableHeight: Boolean = false,
) {
    val status = VoiceUiStatusResolver.resolve(phase, isLocalFastPathRunning)
    val accent = statusAccent(status)
    val haptic = LocalHapticFeedback.current
    val previewText = remember(assistantText) { SpokenTextPreview.strip(assistantText) }
    val liveText = partialText.ifBlank { userText }.trim()
    val transcript = rememberScrollState()

    LaunchedEffect(phase) {
        if (phase == VoicePhase.LISTENING) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    val sheetShape = if (fillsAvailableHeight) {
        RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
    } else {
        RoundedCornerShape(30.dp)
    }

    Surface(
        modifier = modifier,
        color = Color.Transparent,
        shape = sheetShape,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .clip(sheetShape)
                .background(
                    Brush.verticalGradient(
                        listOf(VoiceSkin.BackgroundTop, VoiceSkin.BackgroundBottom),
                    ),
                )
                .then(if (fillsAvailableHeight) Modifier.fillMaxHeight() else Modifier)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 24.dp)
                .padding(top = 10.dp, bottom = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Header: title and one close control. Fixed LTR, so the X stays on
            // the right and is never mirrored into the title.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    VoiceText(
                        text = stringResource(R.string.voice_mode_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = VoiceSkin.Secondary,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Start,
                        direction = VoiceTextDirectionResolver.forLabel(
                            stringResource(R.string.voice_mode_title),
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    RoundControlButton(
                        icon = Icons.Default.Close,
                        description = stringResource(R.string.voice_close),
                        size = 48.dp,
                        iconSize = 20.dp,
                        container = VoiceSkin.GlassSurface.copy(alpha = 0.65f),
                        tint = VoiceSkin.OnSurface,
                        onClick = onClose,
                    )
                }
            }

            // The orb is the focus. It gets every free pixel on a full screen.
            Box(
                modifier = if (fillsAvailableHeight) {
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                } else {
                    Modifier.fillMaxWidth()
                },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    VoiceOrb(
                        phase = phase,
                        audioLevel = audioLevel,
                        modifier = Modifier.widthIn(max = 360.dp),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    VoiceText(
                        text = statusLabel(status),
                        style = MaterialTheme.typography.titleSmall,
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                        direction = VoiceTextDirectionResolver.forLabel(statusLabel(status)),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    VoiceText(
                        text = statusHint(status),
                        style = MaterialTheme.typography.bodySmall,
                        color = VoiceSkin.Secondary,
                        direction = VoiceTextDirectionResolver.forLabel(statusHint(status)),
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }

            // Live text: two plain lines on the background, no glass card.
            if (liveText.isNotBlank() || previewText.isNotBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 190.dp)
                        .verticalScroll(transcript),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (liveText.isNotBlank()) {
                        VoiceText(
                            text = liveText,
                            style = TextStyle(fontSize = 20.sp, lineHeight = 28.sp),
                            color = VoiceSkin.OnSurface,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (previewText.isNotBlank()) {
                        if (liveText.isNotBlank()) Spacer(modifier = Modifier.height(8.dp))
                        VoiceText(
                            text = previewText,
                            style = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
                            color = VoiceSkin.AssistantText,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                LaunchedEffect(liveText, previewText) {
                    transcript.animateScrollTo(transcript.maxValue)
                }
            }

            if (phase == VoicePhase.ERROR && !errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                VoiceText(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = VoiceSkin.Error,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
                TextButton(onClick = onRetry) {
                    Text(
                        text = stringResource(R.string.action_try_again),
                        color = VoiceSkin.Listening,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            VoiceLanguageSelector(
                selectedTag = languageTag,
                onSelect = onLanguageSelected,
            )

            Spacer(modifier = Modifier.height(18.dp))

            // Floating controls. The row keeps its LTR order in every language;
            // the icons are controls, not text, so they must not mirror.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LoopControl(
                        enabled = continuousVoiceLoop,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleContinuousLoop()
                        },
                    )

                    val speaking = phase == VoicePhase.SPEAKING
                    val primaryIcon = when {
                        speaking -> Icons.Default.Stop
                        micActive -> Icons.Default.Mic
                        else -> Icons.Default.MicOff
                    }
                    val primaryDescription = when {
                        speaking -> stringResource(R.string.voice_stop_speaking)
                        micActive -> stringResource(R.string.voice_mute)
                        else -> stringResource(R.string.voice_unmute)
                    }
                    val primaryBrush = when {
                        speaking -> Brush.linearGradient(listOf(VoiceSkin.Speaking, VoiceSkin.LoopEmerald))
                        micActive -> Brush.linearGradient(listOf(Color(0xFF3B82F6), VoiceSkin.Primary))
                        else -> Brush.linearGradient(
                            listOf(VoiceSkin.GlassSurface, VoiceSkin.BackgroundBottom),
                        )
                    }

                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (speaking) onStopSpeaking() else onToggleMic()
                        },
                        shape = CircleShape,
                        color = Color.Transparent,
                        shadowElevation = 10.dp,
                        modifier = Modifier
                            .semantics {
                                role = Role.Button
                                contentDescription = primaryDescription
                            },
                    ) {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .background(primaryBrush, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = primaryIcon,
                                contentDescription = null,
                                tint = if (micActive || speaking) Color.White else VoiceSkin.Secondary,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }

                    RoundControlButton(
                        icon = if (micActive) Icons.Default.MicOff else Icons.Default.Mic,
                        description = if (micActive) {
                            stringResource(R.string.voice_mute)
                        } else {
                            stringResource(R.string.voice_unmute)
                        },
                        size = 52.dp,
                        iconSize = 22.dp,
                        container = VoiceSkin.GlassSurface.copy(alpha = 0.65f),
                        tint = if (micActive) VoiceSkin.Secondary else VoiceSkin.Error,
                        onClick = onToggleMic,
                    )
                }
            }
        }
    }
}

/** Segmented language choice: [Auto | AR | TR | EN], no outline. */
@Composable
fun VoiceLanguageSelector(
    selectedTag: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedBase = normalizeLanguageBase(selectedTag)
    val options = listOf(
        stringResource(R.string.voice_language_auto) to null,
        stringResource(R.string.voice_language_ar) to "ar-SA",
        stringResource(R.string.voice_language_tr) to "tr-TR",
        stringResource(R.string.voice_language_en) to "en-US",
    )

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = VoiceSkin.GlassSurface.copy(alpha = 0.55f),
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                modifier = Modifier.padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                options.forEach { (label, tag) ->
                    val selected = if (tag == null) selectedBase == null else selectedBase == tag.substringBefore('-')
                    Surface(
                        onClick = { onSelect(tag) },
                        shape = RoundedCornerShape(50),
                        color = if (selected) VoiceSkin.Primary.copy(alpha = 0.30f) else Color.Transparent,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .widthIn(min = 52.dp)
                            .semantics {
                                role = Role.Button
                                contentDescription = label
                            },
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) VoiceSkin.OnSurface else VoiceSkin.Secondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LoopControl(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val label = stringResource(R.string.voice_loop)
    val accent = VoiceSkin.LoopEmerald
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (enabled) accent.copy(alpha = 0.16f) else VoiceSkin.GlassSurface.copy(alpha = 0.55f),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics {
                role = Role.Button
                contentDescription = label
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Repeat,
                contentDescription = null,
                tint = if (enabled) accent else VoiceSkin.Secondary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (enabled) FontWeight.Bold else FontWeight.Medium,
                color = if (enabled) accent else VoiceSkin.Secondary,
            )
        }
    }
}

@Composable
private fun RoundControlButton(
    icon: ImageVector,
    description: String,
    size: androidx.compose.ui.unit.Dp,
    iconSize: androidx.compose.ui.unit.Dp,
    container: Color,
    tint: Color,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        shape = CircleShape,
        color = container,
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
                tint = tint,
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

/** Short state name on the sheet. */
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
