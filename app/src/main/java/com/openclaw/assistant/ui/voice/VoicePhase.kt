package com.openclaw.assistant.ui.voice

/**
 * The five user-visible states of Voice Mode. Derived from chat state so the
 * UI has one clear source and cannot show two states at once.
 */
enum class VoicePhase {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    ERROR;

    val isBusy: Boolean get() = this == LISTENING || this == THINKING || this == SPEAKING
    val canBargeIn: Boolean get() = this == SPEAKING
    val isMicrophoneActive: Boolean get() = this == LISTENING

    companion object {
        fun from(
            isListening: Boolean,
            isThinking: Boolean,
            isPreparingSpeech: Boolean,
            isSpeaking: Boolean,
            hasError: Boolean,
        ): VoicePhase = when {
            isListening -> LISTENING
            isSpeaking || isPreparingSpeech -> SPEAKING
            isThinking -> THINKING
            hasError -> ERROR
            else -> IDLE
        }
    }
}
