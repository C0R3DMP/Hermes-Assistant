package com.openclaw.assistant.ui.voice

import com.openclaw.assistant.speech.VoiceLanguage

/**
 * Text direction of one Voice Mode text element.
 *
 * The direction is resolved per element from the element's own text, never
 * from a global RTL/LTR flip of the whole screen. English and Turkish stay LTR
 * even on an Arabic device, Arabic content stays RTL, and a mixed sentence
 * keeps its punctuation on the correct side.
 *
 * Pure Kotlin, so the rules are covered by JVM unit tests.
 */
enum class VoiceTextDirection {
    LTR,
    RTL,
}

object VoiceTextDirectionResolver {

    /** Direction of user or assistant content. Arabic script wins. */
    fun forContent(text: String): VoiceTextDirection =
        if (VoiceLanguage.detect(text) == VoiceLanguage.SpokenLanguage.ARABIC) {
            VoiceTextDirection.RTL
        } else {
            VoiceTextDirection.LTR
        }

    /**
     * Direction of a short interface label such as "Listening..." or "Auto".
     *
     * It follows the label's own script, so an English hint is not mirrored on
     * an Arabic device, while an Arabic label is still RTL.
     */
    fun forLabel(label: String): VoiceTextDirection = forContent(label)
}
