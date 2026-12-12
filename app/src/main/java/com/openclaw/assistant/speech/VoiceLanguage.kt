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

    /**
     * Turkish words that carry weight on their own. They have no
     * Turkish-only letter, so a script check alone would miss them.
     */
    private val TURKISH_WORDS = setOf(
        "bir", "bu", "şu", "ve", "ile", "için", "çok", "daha", "az", "ne",
        "nasıl", "neden", "niçin", "evet", "hayır", "tamam", "değil", "var", "yok",
        "ben", "sen", "biz", "siz", "onlar", "ama", "fakat", "çünkü", "gibi", "kadar",
        "sonra", "önce", "şey", "iyi", "güzel", "kötü", "teşekkür", "teşekkürler",
        "merhaba", "günaydın", "selam", "lütfen", "bugün", "yarın", "dün", "şimdi",
        "her", "hep", "bazı", "tüm", "çocuk", "hava", "saat", "para", "su", "ekmek",
        "anne", "baba", "mümkün", "tabii", "belki", "elbette", "sadece", "yine",
        "artık", "henüz", "hâlâ", "olmaz", "olur", "demek", "anlam", "anladım",
        "bilmiyorum", "istiyorum", "yapıyorum", "gidiyorum", "geliyorum", "yapmak",
        "etmek", "olmak", "gitmek", "gelmek", "almak", "vermek", "bakmak",
        "konuşmak", "dinlemek", "okumak", "yazmak", "çalışmak", "sevmek", "istemek",
        "bilmek", "görmek", "duymak", "düşünmek", "yardım", "soru", "cevap",
        "kitap", "kitaplar", "masa", "okul", "okula", "ev", "iş", "gün", "gece",
        "sabah", "akşam", "yemek", "arkadaş", "aile", "dünya", "zaman", "konu",
        "durum",
    )

    /** English function words that make a Latin sentence look like English. */
    private val ENGLISH_WORDS = setOf(
        "the", "a", "an", "and", "or", "but", "is", "are", "was", "were", "be",
        "been", "being", "am", "do", "does", "did", "have", "has", "had", "i",
        "you", "he", "she", "it", "we", "they", "me", "him", "her", "us", "them",
        "my", "your", "his", "its", "our", "their", "this", "that", "these",
        "those", "what", "how", "why", "when", "where", "who", "which", "hello",
        "hi", "hey", "yes", "no", "not", "okay", "please", "thanks", "thank",
        "sorry", "good", "bad", "great", "sure", "can", "could", "will", "would",
        "should", "may", "might", "must", "to", "of", "in", "on", "at", "for",
        "with", "about", "from", "by", "as", "if", "then", "than", "there",
        "here", "today", "tomorrow", "yesterday", "now", "later", "very", "really",
        "just", "also", "all", "some", "any", "more", "most", "one", "two",
        "three", "time", "day", "night", "morning", "evening", "food", "water",
        "book", "books", "school", "home", "work", "world", "people", "friend",
        "family", "question", "answer", "help", "think", "know", "want", "need",
        "make", "get", "go", "come", "see", "look", "say", "tell", "speak",
        "listen", "read", "write", "play", "love", "like",
    )

    /**
     * Common Turkish suffixes. A Turkish word can be fully ASCII, so the ending
     * is often the only clue ("gidiyorum", "kitaplar", "masada").
     */
    private val TURKISH_SUFFIXES = listOf(
        "yorum", "yorsun", "yoruz", "yorlar", "yor", "mış", "miş", "muş", "müş",
        "mek", "mak", "meli", "malı", "dır", "dir", "dur", "dür", "tır", "tir",
        "tur", "tür", "acağım", "eceğim", "acak", "ecek", "ları", "leri", "ların",
        "lerin", "lık", "lik", "luk", "lük", "sız", "siz", "suz", "süz", "lar",
        "ler", "dan", "den", "tan", "ten",
    )

    private const val TURKISH_WORD_SCORE = 3
    private const val TURKISH_SUFFIX_SCORE = 2
    private const val TURKISH_LETTER_SCORE = 3
    private const val MAX_TURKISH_LETTER_HITS = 3
    private const val ENGLISH_WORD_SCORE = 3

    private val WORD_SPLIT = Regex("[^\\p{L}]+")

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
        var latin = 0
        var other = 0

        for (ch in text) {
            when {
                isArabicLetter(ch) -> arabic++
                ch in TURKISH_CHARS -> latin++
                ch.isLetter() && ch.code < 0x0250 -> latin++
                ch.isLetter() -> other++
            }
        }

        if (arabic == 0 && latin == 0 && other == 0) return SpokenLanguage.UNKNOWN
        if (arabic > latin && arabic >= other) return SpokenLanguage.ARABIC
        if (latin == 0) return SpokenLanguage.UNKNOWN
        return detectLatin(text)
    }

    /**
     * Decides between Turkish and English for Latin text.
     *
     * The decision uses the whole sentence: Turkish-only letters, common
     * Turkish words and Turkish suffixes against common English words. When
     * the two sides are equal, or nothing points either way, the result is
     * [SpokenLanguage.UNKNOWN] and the caller uses its fallback language. Short
     * unclear text is never forced into Turkish or English.
     */
    private fun detectLatin(text: String): SpokenLanguage {
        val words = text.lowercase(Locale.ROOT)
            .split(WORD_SPLIT)
            .filter { it.isNotEmpty() }
        if (words.isEmpty()) return SpokenLanguage.UNKNOWN

        var turkishScore = 0
        var englishScore = 0
        var turkishLetterHits = 0

        for (ch in text) {
            if (ch in TURKISH_CHARS) turkishLetterHits++
        }
        turkishScore += minOf(turkishLetterHits, MAX_TURKISH_LETTER_HITS) * TURKISH_LETTER_SCORE

        for (word in words) {
            if (word in TURKISH_WORDS) {
                turkishScore += TURKISH_WORD_SCORE
            } else if (word in ENGLISH_WORDS) {
                englishScore += ENGLISH_WORD_SCORE
            }
            if (word.length >= 5 && TURKISH_SUFFIXES.any { word.endsWith(it) }) {
                turkishScore += TURKISH_SUFFIX_SCORE
            }
        }

        if (turkishScore == 0 && englishScore == 0) return SpokenLanguage.UNKNOWN
        return when {
            turkishScore > englishScore -> SpokenLanguage.TURKISH
            englishScore > turkishScore -> SpokenLanguage.ENGLISH
            else -> SpokenLanguage.UNKNOWN
        }
    }

    /**
     * Locale to speak [text] in. Falls back to [fallbackTag] (then the system
     * locale) when the script is not Arabic, Turkish or Latin.
     */
    fun detectBcp47Tag(text: String): String? = when (detect(text)) {
        SpokenLanguage.ARABIC -> "ar-SA"
        SpokenLanguage.TURKISH -> "tr-TR"
        SpokenLanguage.ENGLISH -> "en-US"
        SpokenLanguage.UNKNOWN -> null
    }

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
