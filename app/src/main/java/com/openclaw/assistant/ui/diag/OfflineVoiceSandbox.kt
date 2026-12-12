package com.openclaw.assistant.ui.diag

import com.openclaw.assistant.speech.VoiceLanguage
import com.openclaw.assistant.ui.voice.VoiceSessionGuard

interface LocalTtsSpeaker {
    fun setLanguageHint(tag: String?)
    suspend fun speak(text: String): Boolean
    fun stop()
    fun shutdown()
}

data class OfflineVoiceLoopResult(
    val transcript: String,
    val detectedLanguage: VoiceLanguage.SpokenLanguage,
    val ttsLanguageTag: String?,
    val spoken: Boolean,
)

/**
 * Pure local loopback coordinator for Offline Voice Test in SelfCheckActivity.
 * Protected by [VoiceSessionGuard] and guaranteed to never perform network calls.
 */
class OfflineVoiceSandboxController(
    private val ttsSpeaker: LocalTtsSpeaker,
    private val guard: VoiceSessionGuard = VoiceSessionGuard(),
) {
    @Volatile
    private var activeSessionToken: VoiceSessionGuard.Token? = null

    @Volatile
    private var activeRequestToken: VoiceSessionGuard.Token? = null

    fun startTest(): VoiceSessionGuard.Token {
        val session = guard.open()
        activeSessionToken = session
        val request = guard.beginRequest(fromVoiceMode = true)
        activeRequestToken = request
        return request
    }

    fun isTokenActive(token: VoiceSessionGuard.Token?): Boolean {
        return guard.isCurrent(activeSessionToken) && guard.canSpeak(token)
    }

    suspend fun handleTranscriptAndSpeak(
        token: VoiceSessionGuard.Token?,
        transcript: String,
        recognizerLanguageHint: String? = null,
        selectedLanguage: String? = null,
    ): OfflineVoiceLoopResult? {
        if (transcript.isBlank() || !isTokenActive(token)) return null

        val detected = VoiceLanguage.detect(transcript)
        val ttsTag = detected.bcp47
            ?: recognizerLanguageHint?.takeIf { it.isNotBlank() }
            ?: selectedLanguage?.takeIf { it.isNotBlank() }

        if (!isTokenActive(token)) return null

        ttsSpeaker.setLanguageHint(ttsTag)
        val spoken = ttsSpeaker.speak(transcript)
        guard.endRequest()
        activeRequestToken = null

        return OfflineVoiceLoopResult(
            transcript = transcript,
            detectedLanguage = detected,
            ttsLanguageTag = ttsTag,
            spoken = spoken,
        )
    }

    fun stopTest() {
        activeRequestToken = null
        activeSessionToken = null
        guard.close()
        ttsSpeaker.stop()
    }

    fun release() {
        stopTest()
        ttsSpeaker.shutdown()
    }
}
