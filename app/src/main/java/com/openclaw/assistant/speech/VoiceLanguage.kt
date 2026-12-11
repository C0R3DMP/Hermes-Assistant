package com.openclaw.assistant.speech

import java.util.Locale

/**
 * Language handling for spoken replies.
 *
 * The speech recognizer language is a user setting, but a reply can switch
 * language (Arabic answer to an English question, for example). TTS must use
 * the language of the text that it reads, not the recognizer language.
 */
object VoiceLanguage {

    enum class SpokenLanguage(val bcp47: String?) {
        ARABIC("ar"),
        TURKISH("tr"),
        ENGLISH("en"),
        UNKNOWN(null)
    }

    private val TURKISH_CHARS = "çğıöşüÇĞİÖŞÜ"

    private fun isArabicLetter(ch: Char): Boolean =
        ch in '\u0600'..'\u06FF' || // Arabic
            ch in '\u0750'..'\u077F' || // Arabic Supplement
            ch in '\u08A0'..'\u08FF' || // Arabic Extended-A
            ch in '\uFB50'..'\uFDFF' || // Arabic Presentation Forms-A
            ch in '\uFE70'..'\uFEFF' // Arabic Presentation Forms-B

    /**
     * Detect the dominant language of [text] from its script.
     * Arabic script wins when it is the most frequent script.
     */
    fun detect(text: String): SpokenLanguage {
        var arabic = 0
        var turkish = 0
        var latin = 0
        var other = 0

        for (ch in text) {
            when {
                isArabicLetter(ch) -> arabic++
                ch in TURKISH_CHARS -> {
                    turkish++
                    latin++
                }
                ch.isLetter() && ch.code < 0x0250 -> latin++
                ch.isLetter() -> other++
            }
        }

        if (arabic == 0 && latin == 0 && other == 0) return SpokenLanguage.UNKNOWN
        if (arabic > latin && arabic >= other) return SpokenLanguage.ARABIC
        if (latin == 0) return SpokenLanguage.UNKNOWN
        if (turkish > 0 && turkish * 20 >= latin) return SpokenLanguage.TURKISH
        if (latin >= other) return SpokenLanguage.ENGLISH
        return SpokenLanguage.UNKNOWN
    }

    /**
     * Locale to speak [text] in. Falls back to [fallbackTag] (then the system
     * locale) when the script is not Arabic, Turkish or Latin.
     */
    fun localeFor(text: String, fallbackTag: String? = null): Locale {
        val tag = detect(text).bcp47 ?: fallbackTag?.takeIf { it.isNotBlank() }
        return if (tag != null) Locale.forLanguageTag(tag) else Locale.getDefault()
    }

    /** True when a TTS locale can pronounce the script of [text]. */
    fun matches(locale: Locale, text: String): Boolean {
        if (detect(text) == SpokenLanguage.UNKNOWN) return true
        return when (locale.language) {
            "ar" -> detect(text) == SpokenLanguage.ARABIC
            "tr" -> detect(text) == SpokenLanguage.TURKISH || detect(text) == SpokenLanguage.ENGLISH
            "en" -> detect(text) == SpokenLanguage.ENGLISH
            else -> true
        }
    }

    /**
     * Split long text into speakable segments at sentence boundaries.
     * Arabic and CJK punctuation are included, so replies in those languages
     * are not read as one long block.
     */
    fun splitForSpeech(text: String, maxLength: Int = 220): List<String> {
        val clean = text.replace(Regex("[\\t ]+"), " ").trim()
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= maxLength) return listOf(clean)

        val segments = mutableListOf<String>()
        var rest = clean
        while (rest.isNotEmpty()) {
            if (rest.length <= maxLength) {
                segments += rest.trim()
                break
            }
            val window = rest.substring(0, maxLength)
            val cut = bestCut(window)
            if (cut > 0) {
                segments += rest.substring(0, cut).trim()
                rest = rest.substring(cut).trimStart()
            } else {
                segments += window.trim()
                rest = rest.substring(maxLength).trimStart()
            }
        }
        return segments.filter { it.isNotBlank() }
    }

    private fun bestCut(window: String): Int {
        var best = -1
        for (ender in SENTENCE_ENDERS) {
            val pos = window.lastIndexOf(ender)
            if (pos > best) best = pos + ender.length
        }
        if (best > window.length / 4) return best
        for (ender in SOFT_ENDERS) {
            val pos = window.lastIndexOf(ender)
            if (pos > best) best = pos + ender.length
        }
        if (best > window.length / 3) return best
        val space = window.lastIndexOf(' ')
        return if (space > window.length / 3) space + 1 else -1
    }

    val SENTENCE_ENDERS = listOf("。", "．", ". ", "! ", "? ", "！", "？", "؟ ", "؟", "… ", "\n")
    private val SOFT_ENDERS = listOf("، ", "،", "،", "、", "，", ", ", "; ", ": ", "؛")
}
