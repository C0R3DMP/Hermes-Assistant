package com.openclaw.assistant.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechRecognizerManagerTest {

    @Test
    fun autoModeOnApi33PlusEnablesMultilingualDetectionWithoutForcingLocale() {
        val cfg33 = SpeechRecognizerManager.resolveRecognitionConfig(language = null, sdkInt = 33)
        assertTrue(cfg33.isAuto)
        assertNull(cfg33.extraLanguage)
        assertNull(cfg33.extraLanguagePreference)
        assertTrue(cfg33.enableLanguageDetection)
        assertFalse(cfg33.enableLanguageSwitch)
        assertEquals(false, cfg33.onlyReturnLanguagePreference)
        assertEquals(listOf("ar-SA", "tr-TR", "en-US"), cfg33.allowedDetectionLanguages)

        val cfg34 = SpeechRecognizerManager.resolveRecognitionConfig(language = "auto", sdkInt = 34)
        assertTrue(cfg34.isAuto)
        assertNull(cfg34.extraLanguage)
        assertTrue(cfg34.enableLanguageDetection)
        assertTrue(cfg34.enableLanguageSwitch)
        assertEquals(false, cfg34.onlyReturnLanguagePreference)
        assertEquals(listOf("ar-SA", "tr-TR", "en-US"), cfg34.allowedDetectionLanguages)
    }

    @Test
    fun explicitLanguageStrictlySetsExtraLanguageAndDisablesAutoDetection() {
        for (tag in listOf("ar-SA", "tr-TR", "en-US")) {
            val cfg = SpeechRecognizerManager.resolveRecognitionConfig(language = tag, sdkInt = 34)
            assertFalse(cfg.isAuto)
            assertEquals(tag, cfg.extraLanguage)
            assertEquals(tag, cfg.extraLanguagePreference)
            assertFalse(cfg.enableLanguageDetection)
            assertFalse(cfg.enableLanguageSwitch)
            assertNull(cfg.onlyReturnLanguagePreference)
            assertTrue(cfg.allowedDetectionLanguages.isEmpty())
        }
    }

    @Test
    fun detectsArabicTurkishAndEnglishTagsFromRecognizedText() {
        assertEquals("ar-SA", VoiceLanguage.detectBcp47Tag("مرحبا كيف حالك اليوم"))
        assertEquals("tr-TR", VoiceLanguage.detectBcp47Tag("Merhaba bugün nasılsın"))
        assertEquals("en-US", VoiceLanguage.detectBcp47Tag("How are you"))
    }

    @Test
    fun autoModeOnApi33PlusAllowsArabicTurkishAndEnglishDetection() {
        val cfg = SpeechRecognizerManager.resolveRecognitionConfig(language = null, sdkInt = 34)
        assertEquals(listOf("ar-SA", "tr-TR", "en-US"), cfg.allowedDetectionLanguages)
        assertTrue(cfg.enableLanguageDetection)
        assertTrue(cfg.enableLanguageSwitch)
    }

    @Test
    fun explicitArabicDisablesDetectionAndForcesArabic() {
        val cfg = SpeechRecognizerManager.resolveRecognitionConfig(language = "ar-SA", sdkInt = 34)
        assertFalse(cfg.isAuto)
        assertEquals("ar-SA", cfg.extraLanguage)
        assertFalse(cfg.enableLanguageDetection)
        assertTrue(cfg.allowedDetectionLanguages.isEmpty())
    }

    @Test
    fun explicitTurkishDisablesDetectionAndForcesTurkish() {
        val cfg = SpeechRecognizerManager.resolveRecognitionConfig(language = "tr-TR", sdkInt = 34)
        assertFalse(cfg.isAuto)
        assertEquals("tr-TR", cfg.extraLanguage)
        assertFalse(cfg.enableLanguageDetection)
        assertTrue(cfg.allowedDetectionLanguages.isEmpty())
    }

    @Test
    fun explicitEnglishDisablesDetectionAndForcesEnglish() {
        val cfg = SpeechRecognizerManager.resolveRecognitionConfig(language = "en-US", sdkInt = 34)
        assertFalse(cfg.isAuto)
        assertEquals("en-US", cfg.extraLanguage)
        assertFalse(cfg.enableLanguageDetection)
        assertTrue(cfg.allowedDetectionLanguages.isEmpty())
    }

    @Test
    fun emptyRecognitionTextYieldsNoLanguageTag() {
        assertNull(VoiceLanguage.detectBcp47Tag(""))
        assertNull(VoiceLanguage.detectBcp47Tag("   "))
    }

    /**
     * S4: the silence extras only advise the provider. The complete silence
     * length stays at the requested timeout so a short clause pause does not
     * finalize a turn, but the minimum speech length is short and never blocks
     * a quick answer.
     */
    @Test
    fun silenceTuningKeepsMinimumSpeechShortAndCompleteAtTimeout() {
        val timeout = 2500L
        assertEquals(timeout, SpeechRecognizerManager.completeSilenceLengthMs(timeout))
        assertEquals(timeout, SpeechRecognizerManager.possiblyCompleteSilenceLengthMs(timeout))
        assertEquals(
            SpeechRecognizerManager.MINIMUM_SPEECH_LENGTH_MS,
            SpeechRecognizerManager.minimumSpeechLengthMs(timeout),
        )
        assertTrue(
            "the minimum speech length must be shorter than the complete silence",
            SpeechRecognizerManager.minimumSpeechLengthMs(timeout) < timeout,
        )
        assertEquals("a short timeout is respected as is", 400L, SpeechRecognizerManager.minimumSpeechLengthMs(400L))
    }

    @Test
    fun voiceLanguageDetectsEachSupportedLanguage() {
        assertEquals(VoiceLanguage.SpokenLanguage.ARABIC, VoiceLanguage.detect("مرحبا"))
        assertEquals(VoiceLanguage.SpokenLanguage.TURKISH, VoiceLanguage.detect("Merhaba"))
        assertEquals(VoiceLanguage.SpokenLanguage.ENGLISH, VoiceLanguage.detect("Hello"))
    }
}
