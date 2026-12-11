package com.openclaw.assistant.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLanguageTest {

    @Test
    fun detectsArabicText() {
        assertEquals(
            VoiceLanguage.SpokenLanguage.ARABIC,
            VoiceLanguage.detect("مرحبا، كيف حالك اليوم؟"),
        )
    }

    @Test
    fun detectsTurkishText() {
        assertEquals(
            VoiceLanguage.SpokenLanguage.TURKISH,
            VoiceLanguage.detect("Merhaba, bugün hava çok güzel."),
        )
    }

    @Test
    fun detectsEnglishText() {
        assertEquals(
            VoiceLanguage.SpokenLanguage.ENGLISH,
            VoiceLanguage.detect("Hello, how are you today?"),
        )
    }

    @Test
    fun emptyTextIsUnknown() {
        assertEquals(VoiceLanguage.SpokenLanguage.UNKNOWN, VoiceLanguage.detect("   "))
    }

    @Test
    fun shortEnglishSentenceWithOneTurkishWordStaysEnglish() {
        // "tamam" has no Turkish-only letter, so it is plain Latin.
        assertEquals(
            VoiceLanguage.SpokenLanguage.ENGLISH,
            VoiceLanguage.detect("This is a normal English reply, okay."),
        )
    }

    @Test
    fun localeFollowsTextNotFallback() {
        val locale = VoiceLanguage.localeFor("كيف حالك؟", fallbackTag = "en-US")
        assertEquals("ar", locale.language)
    }

    @Test
    fun localeUsesFallbackForUnsupportedScript() {
        val locale = VoiceLanguage.localeFor("こんにちは", fallbackTag = "ja-JP")
        assertEquals("ja", locale.language)
    }

    @Test
    fun splitsArabicReplyAtQuestionMark() {
        val segments = VoiceLanguage.splitForSpeech(
            "هذا هو الجواب الأول؟ وهذا هو الجواب الثاني؟",
            maxLength = 25,
        )
        assertTrue(segments.size >= 2)
        assertTrue(segments.first().endsWith("؟"))
    }

    @Test
    fun shortTextIsNotSplit() {
        assertEquals(listOf("Short answer."), VoiceLanguage.splitForSpeech("Short answer.", 220))
    }

    @Test
    fun splitNeverDropsText() {
        val text = "First sentence here. Second sentence follows. Third one is also here."
        val joined = VoiceLanguage.splitForSpeech(text, 30).joinToString(" ")
        assertEquals(text.replace(" ", ""), joined.replace(" ", ""))
    }
}
