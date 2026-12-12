package com.openclaw.assistant.ui.diag

import com.openclaw.assistant.speech.VoiceLanguage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineVoiceSandboxTest {

    private class FakeLocalTtsSpeaker : LocalTtsSpeaker {
        var lastLanguageHint: String? = null
        val spokenTexts = mutableListOf<String>()
        var stopped = false
        var shutDown = false
        var speakReturnValue = true

        override fun setLanguageHint(tag: String?) {
            lastLanguageHint = tag
        }

        override suspend fun speak(text: String): Boolean {
            spokenTexts += text
            return speakReturnValue
        }

        override fun stop() {
            stopped = true
        }

        override fun shutdown() {
            shutDown = true
        }
    }

    @Test
    fun `detects Arabic, Turkish, and English locally and passes matching tag to TTS`() = runTest {
        val tts = FakeLocalTtsSpeaker()
        val controller = OfflineVoiceSandboxController(tts)

        val tokenAr = controller.startTest()
        val resAr = controller.handleTranscriptAndSpeak(tokenAr, "مرحبا كيف حالك اليوم")
        assertNotNull(resAr)
        assertEquals(VoiceLanguage.SpokenLanguage.ARABIC, resAr!!.detectedLanguage)
        assertEquals("ar", resAr.ttsLanguageTag)
        assertEquals("ar", tts.lastLanguageHint)
        assertTrue(resAr.spoken)

        val tokenTr = controller.startTest()
        val resTr = controller.handleTranscriptAndSpeak(tokenTr, "Merhaba nasılsın bugün")
        assertNotNull(resTr)
        assertEquals(VoiceLanguage.SpokenLanguage.TURKISH, resTr!!.detectedLanguage)
        assertEquals("tr", resTr.ttsLanguageTag)
        assertEquals("tr", tts.lastLanguageHint)

        val tokenEn = controller.startTest()
        val resEn = controller.handleTranscriptAndSpeak(tokenEn, "How are you doing today")
        assertNotNull(resEn)
        assertEquals(VoiceLanguage.SpokenLanguage.ENGLISH, resEn!!.detectedLanguage)
        assertEquals("en", resEn.ttsLanguageTag)
        assertEquals("en", tts.lastLanguageHint)
        assertEquals(3, tts.spokenTexts.size)
    }

    @Test
    fun `falls back to recognizer hint or selected language when detection is unknown`() = runTest {
        val tts = FakeLocalTtsSpeaker()
        val controller = OfflineVoiceSandboxController(tts)

        val token = controller.startTest()
        val res = controller.handleTranscriptAndSpeak(
            token = token,
            transcript = "12345",
            recognizerLanguageHint = "tr-TR",
            selectedLanguage = "en-US",
        )
        assertNotNull(res)
        assertEquals(VoiceLanguage.SpokenLanguage.UNKNOWN, res!!.detectedLanguage)
        assertEquals("tr-TR", res.ttsLanguageTag)
        assertEquals("tr-TR", tts.lastLanguageHint)
    }

    @Test
    fun `blocks stale transcript callbacks after stopTest or release`() = runTest {
        val tts = FakeLocalTtsSpeaker()
        val controller = OfflineVoiceSandboxController(tts)

        val staleToken = controller.startTest()
        controller.stopTest()
        assertTrue(tts.stopped)

        val blocked = controller.handleTranscriptAndSpeak(staleToken, "Hello after stop")
        assertNull("stale token after stopTest must be ignored", blocked)
        assertTrue(tts.spokenTexts.isEmpty())

        controller.release()
        assertTrue(tts.shutDown)
    }
}
