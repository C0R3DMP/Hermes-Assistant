package com.openclaw.assistant.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SpokenTextPreviewTest {

    @Test
    fun boldAndInlineCodeMarksAreRemoved() {
        val text = "The **volume** is `40` of __100__."

        val preview = SpokenTextPreview.strip(text)

        assertEquals("The volume is 40 of 100.", preview)
        assertFalse(preview.contains("**"))
        assertFalse(preview.contains("__"))
        assertFalse(preview.contains("`"))
    }

    @Test
    fun headingsAndLinksBecomePlainWords() {
        val text = "### Result\n[Open settings](https://example.com/settings) now"

        val preview = SpokenTextPreview.strip(text)

        assertEquals("Result\nOpen settings now", preview)
    }

    @Test
    fun fencedCodeBlocksAreDropped() {
        val preview = SpokenTextPreview.strip("Before\n```kotlin\nval x = 1\n```\nAfter")

        assertEquals("Before\n\nAfter", preview)
    }

    @Test
    fun blankInputStaysBlank() {
        assertEquals("", SpokenTextPreview.strip("   "))
    }

    @Test
    fun arabicTextKeepsItsLetters() {
        val preview = SpokenTextPreview.strip("**مستوى الصوت** 40 من 100.")

        assertEquals("مستوى الصوت 40 من 100.", preview)
    }
}
