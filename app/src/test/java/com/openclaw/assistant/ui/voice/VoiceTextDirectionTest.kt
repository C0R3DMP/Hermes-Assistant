package com.openclaw.assistant.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Per-element direction rules for Voice Mode.
 *
 * The regression that this file guards: an English hint was mirrored on an
 * Arabic device ("pause. you" instead of "you pause.").
 */
class VoiceTextDirectionTest {

    @Test
    fun englishAndTurkishContentStayLtr() {
        assertEquals(
            VoiceTextDirection.LTR,
            VoiceTextDirectionResolver.forContent("Speak now. The microphone stops when you pause."),
        )
        assertEquals(
            VoiceTextDirection.LTR,
            VoiceTextDirectionResolver.forContent("Merhaba, bugün nasılsın?"),
        )
    }

    @Test
    fun arabicContentIsRtl() {
        assertEquals(
            VoiceTextDirection.RTL,
            VoiceTextDirectionResolver.forContent("مرحبا كيف حالك اليوم؟"),
        )
    }

    @Test
    fun interfaceLabelsFollowTheirOwnScript() {
        assertEquals(VoiceTextDirection.LTR, VoiceTextDirectionResolver.forLabel("Listening..."))
        assertEquals(VoiceTextDirection.LTR, VoiceTextDirectionResolver.forLabel("Auto"))
        assertEquals(VoiceTextDirection.RTL, VoiceTextDirectionResolver.forLabel("جارٍ الاستماع..."))
    }

    @Test
    fun mixedSentenceKeepsItsDetectedDirection() {
        // Mostly Arabic with a Latin product name: Arabic direction wins.
        assertEquals(
            VoiceTextDirection.RTL,
            VoiceTextDirectionResolver.forContent("اسأل Hermes عن الطقس"),
        )
        // Mostly English with one Arabic word: English direction wins.
        assertEquals(
            VoiceTextDirection.LTR,
            VoiceTextDirectionResolver.forContent("Open the settings يا صديقي and tell me the time"),
        )
    }
}
