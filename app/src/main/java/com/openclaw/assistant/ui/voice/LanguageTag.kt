package com.openclaw.assistant.ui.voice

/**
 * Language base of a BCP-47 tag: "tr-TR" and "tr" both return "tr".
 *
 * Pure Kotlin, so the voice UI and the quick-action catalog share one rule.
 */
fun normalizeLanguageBase(tag: String?): String? {
    val clean = tag?.trim()?.takeIf { it.isNotEmpty() && !it.equals("auto", ignoreCase = true) }
        ?: return null
    return clean.substringBefore('-').lowercase()
}
