package com.openclaw.assistant.ui.voice

/** One quick-action chip shown above the chat input. */
data class QuickActionChip(
    val id: String,
    val label: String,
    /** The exact sentence the local router must match. */
    val utterance: String,
    /** The bridge capability that runs this chip. */
    val capability: String,
)

/**
 * Chips for the common on-device commands.
 *
 * Every utterance is a full sentence that `LocalVoiceIntentRouter` already
 * matches, and every capability exists in `BridgeRegistry`. A chip is only
 * shown when the bridge currently offers its capability, so the row never
 * offers an action that cannot run. Pure Kotlin: unit tested on the JVM.
 */
object QuickActionCatalog {

    private data class Action(
        val id: String,
        val capability: String,
        val labels: Map<LocalVoiceLanguage, String>,
        val utterances: Map<LocalVoiceLanguage, String>,
    )

    private val actions = listOf(
        Action(
            id = "volume",
            capability = "audio.volume.get",
            labels = mapOf(
                LocalVoiceLanguage.ARABIC to "الصوت",
                LocalVoiceLanguage.ENGLISH to "Volume",
                LocalVoiceLanguage.TURKISH to "Ses",
            ),
            utterances = mapOf(
                LocalVoiceLanguage.ARABIC to "كم مستوى الصوت",
                LocalVoiceLanguage.ENGLISH to "media volume level",
                LocalVoiceLanguage.TURKISH to "ses seviyesi",
            ),
        ),
        Action(
            id = "brightness",
            capability = "brightness.get",
            labels = mapOf(
                LocalVoiceLanguage.ARABIC to "السطوع",
                LocalVoiceLanguage.ENGLISH to "Brightness",
                LocalVoiceLanguage.TURKISH to "Parlaklık",
            ),
            utterances = mapOf(
                LocalVoiceLanguage.ARABIC to "كم مستوى السطوع",
                LocalVoiceLanguage.ENGLISH to "brightness level",
                LocalVoiceLanguage.TURKISH to "ekran parlaklığı",
            ),
        ),
        Action(
            id = "wifi",
            capability = "wifi.status",
            labels = mapOf(
                LocalVoiceLanguage.ARABIC to "الواي فاي",
                LocalVoiceLanguage.ENGLISH to "Wi-Fi",
                LocalVoiceLanguage.TURKISH to "Wi-Fi",
            ),
            utterances = mapOf(
                LocalVoiceLanguage.ARABIC to "حالة الواي فاي",
                LocalVoiceLanguage.ENGLISH to "wifi status",
                LocalVoiceLanguage.TURKISH to "wifi durumu",
            ),
        ),
        Action(
            id = "location",
            capability = "location.get",
            labels = mapOf(
                LocalVoiceLanguage.ARABIC to "موقعي",
                LocalVoiceLanguage.ENGLISH to "Location",
                LocalVoiceLanguage.TURKISH to "Konum",
            ),
            utterances = mapOf(
                LocalVoiceLanguage.ARABIC to "أين أنا",
                LocalVoiceLanguage.ENGLISH to "location",
                LocalVoiceLanguage.TURKISH to "neredeyim",
            ),
        ),
        Action(
            id = "media",
            capability = "media.play_pause",
            labels = mapOf(
                LocalVoiceLanguage.ARABIC to "تشغيل",
                LocalVoiceLanguage.ENGLISH to "Play",
                LocalVoiceLanguage.TURKISH to "Oynat",
            ),
            utterances = mapOf(
                LocalVoiceLanguage.ARABIC to "شغل الموسيقى",
                LocalVoiceLanguage.ENGLISH to "play music",
                LocalVoiceLanguage.TURKISH to "müziği çal",
            ),
        ),
    )

    /** Language of the chips: the Voice Mode language, else the UI language. */
    fun languageFor(tag: String?): LocalVoiceLanguage = when (normalizeLanguageBase(tag)) {
        "ar" -> LocalVoiceLanguage.ARABIC
        "tr" -> LocalVoiceLanguage.TURKISH
        else -> LocalVoiceLanguage.ENGLISH
    }

    /** Chips the bridge can run now, in a stable order. */
    fun chips(
        languageTag: String?,
        availableCapabilities: Set<String>,
        limit: Int = 4,
    ): List<QuickActionChip> {
        val language = languageFor(languageTag)
        return actions
            .filter { action -> action.capability in availableCapabilities }
            .mapNotNull { action ->
                val label = action.labels[language] ?: return@mapNotNull null
                val utterance = action.utterances[language] ?: return@mapNotNull null
                QuickActionChip(action.id, label, utterance, action.capability)
            }
            .take(limit.coerceAtLeast(0))
    }

    /** All capabilities the catalog can offer. */
    fun capabilities(): Set<String> = actions.map { it.capability }.toSet()
}
