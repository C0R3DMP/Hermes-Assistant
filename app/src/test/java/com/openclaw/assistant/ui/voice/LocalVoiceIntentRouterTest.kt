package com.openclaw.assistant.ui.voice

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalVoiceIntentRouterTest {

    private val allCapabilities = setOf(
        "audio.volume.get",
        "audio.volume.set",
        "media.play_pause",
        "media.next",
        "media.previous",
        "brightness.get",
        "brightness.set",
        "wifi.status",
        "location.get",
    )

    private data class Case(
        val utterance: String,
        val capability: String,
        val language: LocalVoiceLanguage,
        val argument: String? = null,
        val argumentValue: Int? = null,
    )

    private fun assertCases(cases: List<Case>) {
        for (case in cases) {
            val intent = LocalVoiceIntentRouter.route(case.utterance, allCapabilities)
            assertNotNull("no match for \"${case.utterance}\"", intent)
            assertEquals("capability for \"${case.utterance}\"", case.capability, intent!!.capabilityName)
            assertEquals("language for \"${case.utterance}\"", case.language, intent.language)
            if (case.argument != null) {
                val value = (intent.arguments[case.argument] as? kotlinx.serialization.json.JsonPrimitive)?.content
                assertEquals("argument for \"${case.utterance}\"", case.argumentValue.toString(), value)
            }
        }
    }

    @Test
    fun arabicCommandsMatchEverySupportedCapability() {
        assertCases(
            listOf(
                Case("كم مستوى الصوت", "audio.volume.get", LocalVoiceLanguage.ARABIC),
                Case("مستوى الصوت", "audio.volume.get", LocalVoiceLanguage.ARABIC),
                Case("اضبط الصوت على 40", "audio.volume.set", LocalVoiceLanguage.ARABIC, "volume", 40),
                Case("شغّل الموسيقى", "media.play_pause", LocalVoiceLanguage.ARABIC),
                Case("الأغنية التالية", "media.next", LocalVoiceLanguage.ARABIC),
                Case("المقطع السابق", "media.previous", LocalVoiceLanguage.ARABIC),
                Case("كم سطوع الشاشة", "brightness.get", LocalVoiceLanguage.ARABIC),
                Case("اضبط السطوع على 120", "brightness.set", LocalVoiceLanguage.ARABIC, "brightness", 120),
                Case("هل الواي فاي مفعل", "wifi.status", LocalVoiceLanguage.ARABIC),
                Case("أين أنا", "location.get", LocalVoiceLanguage.ARABIC),
            )
        )
    }

    @Test
    fun englishCommandsMatchEverySupportedCapability() {
        assertCases(
            listOf(
                Case("what is the volume", "audio.volume.get", LocalVoiceLanguage.ENGLISH),
                Case("set the volume to 40", "audio.volume.set", LocalVoiceLanguage.ENGLISH, "volume", 40),
                Case("pause the music", "media.play_pause", LocalVoiceLanguage.ENGLISH),
                Case("next track", "media.next", LocalVoiceLanguage.ENGLISH),
                Case("previous track", "media.previous", LocalVoiceLanguage.ENGLISH),
                Case("what is the brightness", "brightness.get", LocalVoiceLanguage.ENGLISH),
                Case("set the brightness to 120", "brightness.set", LocalVoiceLanguage.ENGLISH, "brightness", 120),
                Case("is wifi on", "wifi.status", LocalVoiceLanguage.ENGLISH),
                Case("where am i", "location.get", LocalVoiceLanguage.ENGLISH),
            )
        )
    }

    @Test
    fun turkishCommandsMatchEverySupportedCapability() {
        assertCases(
            listOf(
                Case("ses seviyesi ne", "audio.volume.get", LocalVoiceLanguage.TURKISH),
                Case("sesi 40 yap", "audio.volume.set", LocalVoiceLanguage.TURKISH, "volume", 40),
                Case("müziği duraklat", "media.play_pause", LocalVoiceLanguage.TURKISH),
                Case("sonraki şarkı", "media.next", LocalVoiceLanguage.TURKISH),
                Case("önceki şarkı", "media.previous", LocalVoiceLanguage.TURKISH),
                Case("ekran parlaklığı ne", "brightness.get", LocalVoiceLanguage.TURKISH),
                Case("ekran parlaklığını 120 yap", "brightness.set", LocalVoiceLanguage.TURKISH, "brightness", 120),
                Case("wifi açık mı", "wifi.status", LocalVoiceLanguage.TURKISH),
                Case("neredeyim", "location.get", LocalVoiceLanguage.TURKISH),
            )
        )
    }

    @Test
    fun politePrefixAndTrailingQuestionMarkStillMatch() {
        assertCases(
            listOf(
                Case(" يا هيرميس، كم مستوى الصوت؟", "audio.volume.get", LocalVoiceLanguage.ARABIC),
                Case("Please set the volume to 30.", "audio.volume.set", LocalVoiceLanguage.ENGLISH, "volume", 30),
                Case("lütfen sonraki şarkı", "media.next", LocalVoiceLanguage.TURKISH),
            )
        )
    }

    @Test
    fun speechVariantsOfArabicCommandsStillMatch() {
        assertCases(
            listOf(
                // "كام" and "مستوي" are common speech-recognizer spellings.
                Case("كام مستوى الصوت", "audio.volume.get", LocalVoiceLanguage.ARABIC),
                Case("كم مستوي الصوت", "audio.volume.get", LocalVoiceLanguage.ARABIC),
                Case("مستوي الصوت", "audio.volume.get", LocalVoiceLanguage.ARABIC),
                Case("كم مستوى الصوت ؟", "audio.volume.get", LocalVoiceLanguage.ARABIC),
                Case("كَم مستوى الصوت", "audio.volume.get", LocalVoiceLanguage.ARABIC),
            )
        )
    }

    @Test
    fun aliasNeverMatchesInsideALongerWord() {
        // "كاميرا" contains "كام", but it is not the question word.
        assertNull(LocalVoiceIntentRouter.route("الكاميرا", allCapabilities))
        assertNull(LocalVoiceIntentRouter.route("افتح الكاميرا", allCapabilities))
    }

    @Test
    fun generalQuestionsAreLeftToTheLlm() {
        val questions = listOf(
            "كيف أحافظ على البطارية؟",
            "لماذا تفرغ البطارية بسرعة؟",
            "اشرح لي إعدادات الواي فاي",
            "what is battery health?",
            "how do I keep my battery healthy",
            "why is my wifi slow?",
            "how can I save battery",
            "battery health",
            "nasıl pil tasarrufu yaparım",
            "neden wifi yavaş",
        )
        for (question in questions) {
            assertNull("must go to the LLM: $question", LocalVoiceIntentRouter.route(question, allCapabilities))
        }
    }

    @Test
    fun sentencesWithKeywordsInsideAreNotCommands() {
        val sentences = listOf(
            "أريد أن أعرف كل شيء عن الصوت في هذا الهاتف",
            "tell me a story about the volume of the sea",
            "ses seviyesi hakkında bir şiir yaz",
        )
        for (sentence in sentences) {
            assertNull("must go to the LLM: $sentence", LocalVoiceIntentRouter.route(sentence, allCapabilities))
        }
    }

    @Test
    fun unavailableCapabilitiesAreNeverRouted() {
        assertNull(LocalVoiceIntentRouter.route("where am i", emptySet()))
        assertNull(LocalVoiceIntentRouter.route("where am i", setOf("audio.volume.get")))
    }

    @Test
    fun repliesUseTheLanguageOfTheCommand() {
        val volumeGet = LocalVoiceIntent("audio.volume.get", LocalVoiceLanguage.ARABIC)
        val result = buildJsonObject { put("volume", 40); put("max", 100) }
        assertTrue(LocalVoiceIntentRouter.successReply(volumeGet, result).contains("40"))
        assertTrue(LocalVoiceIntentRouter.successReply(volumeGet.copy(language = LocalVoiceLanguage.ENGLISH), result).contains("40"))
        assertTrue(LocalVoiceIntentRouter.successReply(volumeGet.copy(language = LocalVoiceLanguage.TURKISH), result).contains("40"))
    }

    @Test
    fun wifiReplyStatesTheRealSwitchPosition() {
        val intent = LocalVoiceIntent("wifi.status", LocalVoiceLanguage.ENGLISH)
        assertTrue(LocalVoiceIntentRouter.successReply(intent, buildJsonObject { put("wifiEnabled", true) }).contains("on"))
        assertTrue(LocalVoiceIntentRouter.successReply(intent, buildJsonObject { put("wifiEnabled", false) }).contains("off"))
    }

    @Test
    fun failedBridgeResultsAreNotSuccessful() {
        val setVolume = LocalVoiceIntent("audio.volume.set", LocalVoiceLanguage.ENGLISH)
        assertTrue(LocalVoiceIntentRouter.isSuccess(setVolume, buildJsonObject { put("ok", true) }))
        assertTrue(!LocalVoiceIntentRouter.isSuccess(setVolume, buildJsonObject { put("ok", false) }))

        val location = LocalVoiceIntent("location.get", LocalVoiceLanguage.ENGLISH)
        assertTrue(!LocalVoiceIntentRouter.isSuccess(location, buildJsonObject { put("available", false) }))
        assertTrue(LocalVoiceIntentRouter.isSuccess(location, buildJsonObject { put("available", true) }))
    }
}
