package com.openclaw.assistant.ui.voice

/**
 * Plain-text preview of a model reply for the Voice Mode card.
 *
 * The card shows one or two lines of large text, so Markdown syntax (`**`,
 * `__`, backticks, headings, bullet markers and link targets) only adds noise.
 * Pure Kotlin: unit tested on the JVM. The full reply still lives in the chat.
 */
object SpokenTextPreview {

    private val FENCED_CODE = Regex("```[\\s\\S]*?```")
    private val LINK = Regex("\\[([^\\]]+)]\\([^)]*\\)")
    private val HEADING = Regex("(?m)^#{1,6}\\s*")
    private val BULLET = Regex("(?m)^\\s*[-*+]\\s+")
    private val BOLD_STARS = Regex("\\*\\*(.*?)\\*\\*")
    private val BOLD_UNDERSCORES = Regex("__(.*?)__")
    private val INLINE_CODE = Regex("`([^`]*)`")
    private val ITALIC_STAR = Regex("(?<!\\*)\\*(?!\\*)([^*]+)(?<!\\*)\\*(?!\\*)")
    private val ITALIC_UNDERSCORE = Regex("(?<!_)_(?!_)([^_]+)(?<!_)_(?!_)")
    private val MANY_BLANK_LINES = Regex("\\n{3,}")

    fun strip(text: String): String {
        if (text.isBlank()) return ""
        var result = text.replace(FENCED_CODE, " ")
            .replace(LINK, "$1")
            .replace(HEADING, "")
            .replace(BULLET, "• ")
            .replace(BOLD_STARS, "$1")
            .replace(BOLD_UNDERSCORES, "$1")
            .replace(INLINE_CODE, "$1")
            .replace(ITALIC_STAR, "$1")
            .replace(ITALIC_UNDERSCORE, "$1")
            .replace(MANY_BLANK_LINES, "\n\n")
        result = result.lines().joinToString("\n") { it.trimEnd() }
        return result.trim()
    }
}
