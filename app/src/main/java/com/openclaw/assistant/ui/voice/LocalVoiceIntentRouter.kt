package com.openclaw.assistant.ui.voice

import java.util.Locale
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Language of a matched on-device command. The spoken reply uses the same language. */
enum class LocalVoiceLanguage(val tag: String) {
    ARABIC("ar"),
    ENGLISH("en"),
    TURKISH("tr"),
}

/**
 * One on-device command that the Mobile Bridge can run without the LLM.
 *
 * [capabilityName] always names a capability that exists in
 * `com.openclaw.assistant.bridge.BridgeRegistry`; the router never invents an
 * action the bridge cannot execute.
 */
data class LocalVoiceIntent(
    val capabilityName: String,
    val language: LocalVoiceLanguage,
    val arguments: JsonObject = buildJsonObject { },
)

private data class CommandPattern(
    val capabilityName: String,
    /** Matched against the whole normalized utterance, never a substring. */
    val regex: Regex,
    /** Numeric argument name, read from capture group 1. */
    val argumentName: String? = null,
)

private data class LanguagePack(
    val language: LocalVoiceLanguage,
    val commands: List<CommandPattern>,
)

/**
 * Maps a spoken sentence to an on-device bridge capability before any network
 * or LLM call. Pure Kotlin: no Android framework types, so every branch is
 * covered by plain JVM unit tests.
 *
 * Two rules keep the fast path safe:
 *  - a pattern must match the *entire* utterance, so a keyword inside a normal
 *    sentence never triggers a device action;
 *  - explanatory questions ("how do I...", "لماذا...", "nasıl...") are always
 *    left to the LLM, even when they mention the same words.
 */
object LocalVoiceIntentRouter {

    private val POLITE_PREFIXES = listOf(
        "please", "hey hermes", "hi hermes", "hermes",
        "من فضلك", "لو سمحت", "رجاء", "يا هيرميس", "يا هيرمس", "هيرميس", "هيرمس",
        "lütfen",
    )

    private val POLITE_SUFFIXES = listOf("please", "من فضلك", "رجاء", "لطفا", "lütfen")

    private val TRAILING_PUNCTUATION = Regex("[\\s?!؟.،؛;:…]+$")

    /**
     * Speech recognizers do not always return the written form. Common Arabic
     * variants must still reach the router, or the sentence goes to the LLM.
     * Applied to the recognized text only, never to a keyword inside a word.
     */
    private val SPEECH_ALIASES = listOf(
        Regex("[\u064B-\u065F\u0670]") to "", // diacritics
        Regex("\u0640") to "", // tatweel
        Regex("(^|\\s)كام(?=\\s|$)") to "\$1كم",
        Regex("(^|\\s)مستوي(?=\\s|$)") to "\$1مستوى",
        Regex("(^|\\s)مستوا(?=\\s|$)") to "\$1مستوى",
    )

    /** Questions that ask for an explanation are never device commands. */
    private val EXPLANATION_MARKERS = listOf(
        "كيف", "لماذا", "اشرح", "شرح", "هل يمكن", "هل ينفع", "ما هي أفضل", "ما أفضل",
        "how do", "how can", "how to", "how should", "how often", "how much",
        "why ", "what does", "explain",
        "nasıl", "neden", "açıkla", "ne demek", "ne yapmalı",
    )

    private val ARABIC = LanguagePack(
        LocalVoiceLanguage.ARABIC,
        listOf(
            CommandPattern("audio.volume.get", Regex("(?:كم|ما) (?:هو )?(?:مستوى |درجة )?(?:ال)?صوت(?: (?:الوسائط|الميديا|الحالي))?")),
            CommandPattern("audio.volume.get", Regex("مستوى (?:ال)?صوت(?: (?:الوسائط|الميديا))?")),
            CommandPattern("audio.volume.set", Regex("(?:اضبط |اجعل |ضبط |خفض |ارفع )?(?:ال)?صوت(?: (?:الوسائط|الميديا))? (?:على |إلى |الى |عند )?(\\d{1,3})"), "volume"),
            CommandPattern("brightness.get", Regex("(?:كم|ما) (?:هو )?(?:مستوى )?(?:ال)?سطوع(?: (?:ال)?(?:شاشة|الشاشة))?")),
            CommandPattern("brightness.get", Regex("(?:ال)?سطوع (?:ال)?شاشة")),
            CommandPattern("brightness.set", Regex("(?:اضبط |اجعل |ضبط |خفض )?(?:ال)?سطوع(?: (?:ال)?شاشة)? (?:على |إلى |الى |عند )?(\\d{1,3})"), "brightness"),
            CommandPattern("media.play_pause", Regex("(?:شغل|شغّل|شغلي|أوقف|اوقف|ايقاف|وقف|اوقفي) (?:ال)?(?:موسيقى|أغنية|اغنية|مقطع|تراك)")),
            CommandPattern("media.next", Regex("(?:انتقل إلى |انتقل الى |شغل |شغّل |تخطي |تخطى )?(?:ال)?(?:أغنية|اغنية|مقطع|تراك) (?:ال)?(?:تالي|تالية|تالى|تالية)")),
            CommandPattern("media.next", Regex("(?:المقطع|الأغنية|التراك) (?:التالي|التالية|تالى)")),
            CommandPattern("media.previous", Regex("(?:انتقل إلى |انتقل الى |شغل |شغّل |ارجع إلى |ارجع الى )?(?:ال)?(?:أغنية|اغنية|مقطع|تراك) (?:ال)?(?:سابق|سابقة)")),
            CommandPattern("media.previous", Regex("(?:المقطع|الأغنية|التراك) (?:السابق|السابقة)")),
            CommandPattern("wifi.status", Regex("هل (?:ال)?(?:واي ?فاي|وايفاي|wi-?fi) (?:مفعل|مفعلة|مفعّل|مفعّلة|متصل|متصلة|يعمل|تعمل|مفتوح|مفتوحة)")),
            CommandPattern("wifi.status", Regex("حالة (?:ال)?(?:واي ?فاي|وايفاي|wi-?fi)")),
            CommandPattern("location.get", Regex("(?:أين|اين) (?:أنا|انا)")),
            CommandPattern("location.get", Regex("(?:ما )?(?:هو )?(?:موقعي|موقعى)(?: الحالي)?")),
        ),
    )

    private val TURKISH = LanguagePack(
        LocalVoiceLanguage.TURKISH,
        listOf(
            CommandPattern("audio.volume.get", Regex("ses (?:seviyesi|düzeyi)(?: ne| nedir| kaç)?")),
            CommandPattern("audio.volume.get", Regex("ses (?:kaç|ne kadar)")),
            CommandPattern("audio.volume.set", Regex("(?:sesi|ses seviyesini|ses düzeyini) (\\d{1,3})(?: yap| ayarla|'?ye ayarla|'?ya ayarla)?"), "volume"),
            CommandPattern("brightness.get", Regex("(?:ekran parlaklığı|parlaklık)(?: ne| nedir| kaç)?")),
            CommandPattern("brightness.set", Regex("(?:ekran )?parlaklığı(?:nı)? (\\d{1,3})(?: yap| ayarla)?"), "brightness"),
            CommandPattern("media.play_pause", Regex("(?:müziği|şarkıyı|medyayı|müzik|şarkı) (?:çal|durdur|duraklat|oynat|başlat)")),
            CommandPattern("media.next", Regex("(?:sonraki|sıradaki) (?:şarkı|parça|parçaya geç|şarkıya geç)")),
            CommandPattern("media.previous", Regex("(?:önceki|bir önceki) (?:şarkı|parça|parçaya geç|şarkıya geç)")),
            CommandPattern("wifi.status", Regex("(?:wi-?fi|kablosuz ağ) (?:açık mı|kapalı mı|açık|kapalı|durumu)")),
            CommandPattern("location.get", Regex("neredeyim")),
            CommandPattern("location.get", Regex("(?:konumum|mevcut konumum)(?: ne)?")),
        ),
    )

    private val ENGLISH = LanguagePack(
        LocalVoiceLanguage.ENGLISH,
        listOf(
            CommandPattern("audio.volume.get", Regex("(?:what'?s|what is) (?:the )?(?:current |media )?volume(?: level)?")),
            CommandPattern("audio.volume.get", Regex("(?:media )?volume(?: level)?")),
            CommandPattern("audio.volume.set", Regex("(?:set|change|put|turn) (?:the )?(?:media )?volume (?:to|at|up to) (\\d{1,3})(?: percent)?"), "volume"),
            CommandPattern("audio.volume.set", Regex("(?:media )?volume (?:to )?(\\d{1,3})"), "volume"),
            CommandPattern("brightness.get", Regex("(?:what'?s|what is) (?:the )?(?:screen )?brightness(?: level)?")),
            CommandPattern("brightness.get", Regex("(?:screen )?brightness(?: level)?")),
            CommandPattern("brightness.set", Regex("(?:set|change|put|turn) (?:the )?(?:screen )?brightness (?:to|at) (\\d{1,3})"), "brightness"),
            CommandPattern("brightness.set", Regex("(?:screen )?brightness (?:to )?(\\d{1,3})"), "brightness"),
            CommandPattern("media.play_pause", Regex("(?:play|pause|resume|stop) (?:the )?(?:music|song|media|playback)")),
            CommandPattern("media.next", Regex("(?:next|skip)(?: the)? (?:track|song)")),
            CommandPattern("media.next", Regex("(?:skip|go to) (?:the )?next (?:track|song)")),
            CommandPattern("media.previous", Regex("(?:previous|last)(?: the)? (?:track|song)")),
            CommandPattern("media.previous", Regex("go back (?:a )?(?:track|song)")),
            CommandPattern("wifi.status", Regex("is (?:the )?(?:wi-?fi|wifi) (?:on|enabled|connected)")),
            CommandPattern("wifi.status", Regex("(?:wi-?fi|wifi) (?:status|state)")),
            CommandPattern("location.get", Regex("where am i")),
            CommandPattern("location.get", Regex("(?:what'?s|what is) my (?:current )?location")),
            CommandPattern("location.get", Regex("(?:current )?location")),
        ),
    )

    private val PACKS = listOf(ARABIC, TURKISH, ENGLISH)

    /**
     * Returns the on-device command for [utterance], or null when the sentence
     * must go to the LLM. Only capabilities in [availableCapabilities] match;
     * that set comes from `BridgeRegistry.visible(context, allowedGroups)`.
     */
    fun route(utterance: String, availableCapabilities: Set<String>): LocalVoiceIntent? {
        if (availableCapabilities.isEmpty()) return null
        if (isExplanatoryQuestion(utterance)) return null
        val text = normalize(utterance)
        if (text.isEmpty()) return null

        for (pack in PACKS) {
            for (command in pack.commands) {
                if (command.capabilityName !in availableCapabilities) continue
                val match = command.regex.matchEntire(text) ?: continue
                val arguments = if (command.argumentName != null) {
                    val value = match.groupValues.getOrNull(1)?.trim()?.toIntOrNull() ?: continue
                    buildJsonObject { put(command.argumentName, value) }
                } else {
                    buildJsonObject { }
                }
                return LocalVoiceIntent(command.capabilityName, pack.language, arguments)
            }
        }
        return null
    }

    /** True when the bridge result really confirms the action. */
    fun isSuccess(intent: LocalVoiceIntent, result: JsonObject): Boolean = when (intent.capabilityName) {
        "audio.volume.set", "brightness.set",
        "media.play_pause", "media.next", "media.previous" -> result.bool("ok") != false

        "audio.volume.get" -> (result.int("volume") ?: -1) >= 0
        "brightness.get" -> (result.int("brightness") ?: -1) >= 0
        "wifi.status" -> result.bool("wifiEnabled") != null
        "location.get" -> result.bool("available") == true
        else -> true
    }

    /** Short spoken reply in the language of the command. */
    fun successReply(intent: LocalVoiceIntent, result: JsonObject): String {
        val language = intent.language
        return when (intent.capabilityName) {
            "audio.volume.get" -> {
                val value = result.int("volume") ?: 0
                val max = result.int("max") ?: 0
                when (language) {
                    LocalVoiceLanguage.ARABIC -> "مستوى الصوت $value من $max."
                    LocalVoiceLanguage.ENGLISH -> "The volume is $value of $max."
                    LocalVoiceLanguage.TURKISH -> "Ses düzeyi $value / $max."
                }
            }
            "audio.volume.set" -> {
                val value = result.int("volume") ?: intent.arguments.int("volume") ?: 0
                when (language) {
                    LocalVoiceLanguage.ARABIC -> "ضبطت مستوى الصوت على $value."
                    LocalVoiceLanguage.ENGLISH -> "Volume set to $value."
                    LocalVoiceLanguage.TURKISH -> "Ses $value olarak ayarlandı."
                }
            }
            "brightness.get" -> {
                val value = result.int("brightness") ?: 0
                val max = result.int("max") ?: 255
                when (language) {
                    LocalVoiceLanguage.ARABIC -> "سطوع الشاشة $value من $max."
                    LocalVoiceLanguage.ENGLISH -> "Brightness is $value of $max."
                    LocalVoiceLanguage.TURKISH -> "Ekran parlaklığı $value / $max."
                }
            }
            "brightness.set" -> {
                val value = result.int("brightness") ?: intent.arguments.int("brightness") ?: 0
                when (language) {
                    LocalVoiceLanguage.ARABIC -> "ضبطت سطوع الشاشة على $value."
                    LocalVoiceLanguage.ENGLISH -> "Brightness set to $value."
                    LocalVoiceLanguage.TURKISH -> "Parlaklık $value olarak ayarlandı."
                }
            }
            "wifi.status" -> {
                val on = result.bool("wifiEnabled") == true
                when (language) {
                    LocalVoiceLanguage.ARABIC -> if (on) "الواي فاي مفعّل." else "الواي فاي متوقف."
                    LocalVoiceLanguage.ENGLISH -> if (on) "Wi-Fi is on." else "Wi-Fi is off."
                    LocalVoiceLanguage.TURKISH -> if (on) "Wi-Fi açık." else "Wi-Fi kapalı."
                }
            }
            "media.play_pause" -> when (language) {
                LocalVoiceLanguage.ARABIC -> "تم تبديل التشغيل."
                LocalVoiceLanguage.ENGLISH -> "Playback toggled."
                LocalVoiceLanguage.TURKISH -> "Oynatma değiştirildi."
            }
            "media.next" -> when (language) {
                LocalVoiceLanguage.ARABIC -> "انتقلت إلى المقطع التالي."
                LocalVoiceLanguage.ENGLISH -> "Skipped to the next track."
                LocalVoiceLanguage.TURKISH -> "Sonraki parçaya geçildi."
            }
            "media.previous" -> when (language) {
                LocalVoiceLanguage.ARABIC -> "عدت إلى المقطع السابق."
                LocalVoiceLanguage.ENGLISH -> "Went back to the previous track."
                LocalVoiceLanguage.TURKISH -> "Önceki parçaya dönüldü."
            }
            "location.get" -> {
                val latitude = formatCoordinate(result.double("latitude"))
                val longitude = formatCoordinate(result.double("longitude"))
                when (language) {
                    LocalVoiceLanguage.ARABIC -> "موقعك: خط العرض $latitude وخط الطول $longitude."
                    LocalVoiceLanguage.ENGLISH -> "Your location is $latitude, $longitude."
                    LocalVoiceLanguage.TURKISH -> "Konumunuz $latitude, $longitude."
                }
            }
            else -> when (language) {
                LocalVoiceLanguage.ARABIC -> "تم."
                LocalVoiceLanguage.ENGLISH -> "Done."
                LocalVoiceLanguage.TURKISH -> "Tamam."
            }
        }
    }

    private fun formatCoordinate(value: Double?): String {
        if (value == null) return "0.0000"
        return String.format(Locale.US, "%.4f", value)
    }

    private fun isExplanatoryQuestion(utterance: String): Boolean {
        val text = utterance.lowercase(Locale.ROOT)
        return EXPLANATION_MARKERS.any { text.contains(it) }
    }

    private fun normalize(utterance: String): String {
        var text = utterance.trim()
            .replace(Regex("[،,]"), " ")
            .replace(TRAILING_PUNCTUATION, "")
            .replace(Regex("\\s+"), " ")
            .trim()
        for ((pattern, replacement) in SPEECH_ALIASES) {
            text = text.replace(pattern, replacement)
        }
        // Polite prefixes are compared without case, so "Please" also strips.
        for (i in 0..2) {
            val lower = text.lowercase(Locale.ROOT)
            val prefix = POLITE_PREFIXES.firstOrNull { lower.startsWith("${it.lowercase(Locale.ROOT)} ") }
            if (prefix != null) text = text.substring(prefix.length + 1).trim()
        }
        for (i in 0..2) {
            val lower = text.lowercase(Locale.ROOT)
            val suffix = POLITE_SUFFIXES.firstOrNull { lower.endsWith(" ${it.lowercase(Locale.ROOT)}") }
            if (suffix != null) text = text.substring(0, text.length - suffix.length - 1).trim()
        }
        return text.replace(TRAILING_PUNCTUATION, "").trim()
    }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

    private fun JsonObject.double(key: String): Double? =
        (this[key] as? JsonPrimitive)?.content?.toDoubleOrNull()

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
}
