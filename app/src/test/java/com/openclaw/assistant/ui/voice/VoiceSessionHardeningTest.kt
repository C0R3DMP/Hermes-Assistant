package com.openclaw.assistant.ui.voice

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.openclaw.assistant.data.SettingsRepository
import com.openclaw.assistant.speech.VoiceLanguage
import com.openclaw.assistant.ui.chat.ChatViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VoiceSessionHardeningTest {

    @Test
    fun chatViewModelInitializesContinuousLoopFromSettings() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val settings = SettingsRepository.getInstance(app)
        settings.continuousVoiceLoop = false
        settings.speechLanguage = "tr-TR"

        val vm = ChatViewModel(app)
        assertFalse(vm.uiState.value.continuousVoiceLoop)
        assertEquals("tr-TR", vm.uiState.value.voiceLanguage)

        // Restore default
        settings.continuousVoiceLoop = true
        settings.speechLanguage = ""
    }

    @Test
    fun setVoiceLanguageKeepsMicMutedWhenVoiceModeIsMuted() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val settings = SettingsRepository.getInstance(app)
        settings.speechLanguage = ""

        val vm = ChatViewModel(app)
        vm.setVoiceModeActive(true)
        vm.muteVoiceMic()
        assertTrue(vm.uiState.value.isVoiceMicMuted)

        vm.setVoiceLanguage("en-US")

        assertTrue("changing language while muted must keep mic muted", vm.uiState.value.isVoiceMicMuted)
        assertFalse("changing language while muted must not start listening", vm.uiState.value.isListening)
        assertEquals("en-US", vm.uiState.value.voiceLanguage)
        assertEquals("en-US", settings.speechLanguage)

        vm.setVoiceModeActive(false)
        settings.speechLanguage = ""
    }

    @Test
    fun voiceSessionGuardIsolatesOverlaySessionAndBlocksStaleCallbacks() {
        val guard = VoiceSessionGuard()
        val firstSession = guard.open()
        val firstRequest = guard.beginRequest(fromVoiceMode = true)
        assertTrue(guard.canSpeak(firstRequest))

        val closeResult = guard.close()
        assertTrue(closeResult.cancelVoiceRequest)
        assertFalse(guard.canSpeak(firstRequest))
        assertFalse(guard.isCurrent(firstSession))

        val secondSession = guard.open()
        assertTrue(guard.isCurrent(secondSession))
        assertFalse(guard.isCurrent(firstSession))
        assertFalse(guard.canSpeak(firstRequest))
    }

    @Test
    fun voiceLanguageDetectionDistinguishesArabicAndLatinForRtlLayout() {
        assertEquals(VoiceLanguage.SpokenLanguage.ARABIC, VoiceLanguage.detect("مرحبا كيف حالك"))
        assertEquals(VoiceLanguage.SpokenLanguage.ENGLISH, VoiceLanguage.detect("How are you"))
        assertEquals(VoiceLanguage.SpokenLanguage.TURKISH, VoiceLanguage.detect("Merhaba nasılsın"))
    }
}

