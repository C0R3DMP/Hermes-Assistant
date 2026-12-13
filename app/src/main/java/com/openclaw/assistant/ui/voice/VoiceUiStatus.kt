package com.openclaw.assistant.ui.voice

/**
 * What the Voice Mode card tells the user, in plain words.
 *
 * [LOCAL] means a matched on-device command is running through
 * `LocalVoiceIntentDispatcher`, so no network or LLM is involved. Pure Kotlin:
 * no Android or Compose types, so every branch is covered by JVM unit tests.
 */
enum class VoiceUiStatus {
    IDLE,
    LISTENING,
    LOCAL,
    THINKING,
    SPEAKING,
    ERROR;

    /** True while the device runs the command itself. */
    val isLocal: Boolean get() = this == LOCAL

    /** True while the microphone is open. */
    val isMicrophoneActive: Boolean get() = this == LISTENING
}

/**
 * Maps the voice phase plus the local fast-path flag to one visible status.
 *
 * The local command wins over "waiting for the server", because the LLM is not
 * involved in that turn. Speaking and error keep their own state so the user
 * still sees the spoken reply or the failure.
 */
object VoiceUiStatusResolver {

    fun resolve(phase: VoicePhase, localFastPathRunning: Boolean): VoiceUiStatus {
        if (localFastPathRunning && (phase == VoicePhase.IDLE || phase == VoicePhase.THINKING)) {
            return VoiceUiStatus.LOCAL
        }
        return when (phase) {
            VoicePhase.IDLE -> VoiceUiStatus.IDLE
            VoicePhase.LISTENING -> VoiceUiStatus.LISTENING
            VoicePhase.THINKING -> VoiceUiStatus.THINKING
            VoicePhase.SPEAKING -> VoiceUiStatus.SPEAKING
            VoicePhase.ERROR -> VoiceUiStatus.ERROR
        }
    }
}
