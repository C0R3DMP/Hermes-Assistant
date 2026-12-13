package com.openclaw.assistant.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageOriginTest {

    @Test
    fun userMessageIsAlwaysUser() {
        assertEquals(
            MessageOrigin.USER,
            MessageOriginResolver.resolve(isUser = true, text = "hello", localReplies = listOf("hello")),
        )
    }

    @Test
    fun recordedReplyIsLocal() {
        val history = listOf("Wi-Fi is on.")
        assertEquals(
            MessageOrigin.LOCAL,
            MessageOriginResolver.resolve(isUser = false, text = "  Wi-Fi is on. ", localReplies = history),
        )
    }

    @Test
    fun otherReplyIsLlm() {
        assertEquals(
            MessageOrigin.LLM,
            MessageOriginResolver.resolve(isUser = false, text = "Sure, here is a plan.", localReplies = listOf("Wi-Fi is on.")),
        )
        assertEquals(
            MessageOrigin.LLM,
            MessageOriginResolver.resolve(isUser = false, text = "   ", localReplies = emptyList()),
        )
    }

    @Test
    fun recordKeepsOrderAndDropsDuplicates() {
        val once = MessageOriginResolver.recordLocalReply(emptyList(), "Done.")
        assertEquals(listOf("Done."), once)
        val twice = MessageOriginResolver.recordLocalReply(listOf("A", "Done."), "Done.")
        assertEquals(listOf("A", "Done."), twice)
        assertEquals(listOf("A"), MessageOriginResolver.recordLocalReply(listOf("A"), "  "))
    }

    @Test
    fun recordKeepsOnlyRecentReplies() {
        var history = emptyList<String>()
        repeat(MessageOriginResolver.LOCAL_REPLY_HISTORY + 5) { index ->
            history = MessageOriginResolver.recordLocalReply(history, "reply $index")
        }
        assertEquals(MessageOriginResolver.LOCAL_REPLY_HISTORY, history.size)
        assertEquals("reply 24", history.last())
        assertTrue("reply 0" !in history)
    }

    @Test
    fun connectionBadgeFollowsTheBackend() {
        assertEquals(ChatConnectionState.CONNECTED, ChatConnectionBadge.resolve(true))
        assertEquals(ChatConnectionState.LOCAL_ONLY, ChatConnectionBadge.resolve(false))
    }
}
