package com.openclaw.assistant.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickActionCatalogTest {

    @Test
    fun chipsFollowTheVoiceLanguage() {
        val caps = QuickActionCatalog.capabilities()
        assertEquals("الصوت", QuickActionCatalog.chips("ar-SA", caps).first().label)
        assertEquals("Ses", QuickActionCatalog.chips("tr-TR", caps).first().label)
        assertEquals("Volume", QuickActionCatalog.chips("en-US", caps).first().label)
    }

    @Test
    fun autoLanguageFallsBackToEnglish() {
        assertEquals(LocalVoiceLanguage.ENGLISH, QuickActionCatalog.languageFor(null))
        assertEquals(LocalVoiceLanguage.ENGLISH, QuickActionCatalog.languageFor(""))
        assertEquals(LocalVoiceLanguage.ENGLISH, QuickActionCatalog.languageFor("auto"))
        assertEquals(LocalVoiceLanguage.ARABIC, QuickActionCatalog.languageFor("ar"))
        assertEquals(LocalVoiceLanguage.TURKISH, QuickActionCatalog.languageFor("tr"))
    }

    @Test
    fun hiddenWhenTheBridgeDoesNotOfferTheCapability() {
        val chips = QuickActionCatalog.chips(
            "en-US",
            setOf("wifi.status", "location.get"),
        )
        assertEquals(listOf("wifi", "location"), chips.map { it.id })
    }

    @Test
    fun noCapabilitiesMeansNoChips() {
        assertTrue(QuickActionCatalog.chips("ar-SA", emptySet()).isEmpty())
    }

    @Test
    fun limitCapsTheRow() {
        val caps = QuickActionCatalog.capabilities()
        assertEquals(2, QuickActionCatalog.chips("en-US", caps, limit = 2).size)
        assertTrue(QuickActionCatalog.chips("en-US", caps, limit = 0).isEmpty())
    }

    /** Every chip must be a real on-device command, or the tap goes to the LLM. */
    @Test
    fun everyChipMatchesTheLocalRouter() {
        val caps = QuickActionCatalog.capabilities()
        for (tag in listOf("ar", "en", "tr")) {
            for (chip in QuickActionCatalog.chips(tag, caps, limit = caps.size)) {
                val intent = LocalVoiceIntentRouter.route(chip.utterance, caps)
                assertEquals(chip.utterance, chip.capability, intent?.capabilityName)
            }
        }
    }
}
