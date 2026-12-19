package com.openclaw.assistant.data.repository

import android.app.Application
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ChatRepositoryContextTest {
    @Test
    fun recentContextIsBoundedOrderedAndSessionScoped() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as Application
        val repo = ChatRepository.getInstance(app)
        val sessionA = repo.createSession("A")
        val sessionB = repo.createSession("B")
        repo.addMessage(sessionA, "hello", true)
        repo.addMessage(sessionA, "world", false)
        repo.addMessage(sessionB, "other", true)

        val ctx = repo.getRecentContextMessages(sessionA, maxChars = 12000)
        assertEquals(2, ctx.size)
        assertEquals("hello", ctx[0].content)
        assertEquals("world", ctx[1].content)
        assertTrue(ctx.all { it.sessionId == sessionA })
    }

    @Test
    fun recentContextRespectsCharBudget() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as Application
        val repo = ChatRepository.getInstance(app)
        val session = repo.createSession("budget")
        val longText = "x".repeat(13000)
        repo.addMessage(session, longText, true)
        repo.addMessage(session, "short", false)
        val ctx = repo.getRecentContextMessages(session, maxChars = 100)
        // newest message alone exceeds budget but is bounded to budget
        assertTrue(ctx.sumOf { it.content.length } <= 100)
    }

    @Test
    fun recentContextSkipsBlankMessages() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as Application
        val repo = ChatRepository.getInstance(app)
        val session = repo.createSession("blank")
        repo.addMessage(session, "   ", true)
        repo.addMessage(session, "real", false)
        val ctx = repo.getRecentContextMessages(session, maxChars = 12000)
        assertEquals(1, ctx.size)
        assertEquals("real", ctx[0].content)
    }
}
