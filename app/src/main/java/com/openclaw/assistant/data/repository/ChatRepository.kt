package com.openclaw.assistant.data.repository

import android.content.Context
import com.openclaw.assistant.data.local.AppDatabase
import com.openclaw.assistant.data.local.entity.MessageEntity
import com.openclaw.assistant.data.local.entity.SessionEntity
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class ChatRepository private constructor(context: Context) {
    private val chatDao = AppDatabase.getDatabase(context).chatDao()
    val applicationScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    
    // Singleton
    companion object {
        @Volatile
        private var INSTANCE: ChatRepository? = null

        fun getInstance(context: Context): ChatRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: ChatRepository(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    // Sessions
    val allSessions: Flow<List<SessionEntity>> = chatDao.getAllSessions()
    val allSessionsWithLatestTime: Flow<List<com.openclaw.assistant.data.local.dao.SessionWithLatestMessageTime>> = chatDao.getAllSessionsWithLatestMessageTime()

    suspend fun createSession(title: String = "New Conversation"): String {
        val id = UUID.randomUUID().toString()
        val session = SessionEntity(id = id, title = title)
        chatDao.insertSession(session)
        return id
    }

    suspend fun deleteSession(sessionId: String) {
        chatDao.deleteSession(sessionId)
    }

    suspend fun renameSession(sessionId: String, newTitle: String) {
        chatDao.updateSessionTitle(sessionId, newTitle.trim())
    }

    suspend fun getLatestSession(): SessionEntity? {
        return chatDao.getLatestSession()
    }

    // Messages
    fun getMessages(sessionId: String): Flow<List<MessageEntity>> {
        return chatDao.getMessagesForSession(sessionId)
    }

    /**
     * Latest completed messages for one session, ordered oldest->newest, bounded
     * by a character budget. Used for same-conversation continuity. The current
     * user turn must be excluded by the caller (load before persisting it).
     */
    suspend fun getRecentContextMessages(sessionId: String, maxChars: Int = 12000): List<MessageEntity> {
        // Snapshot for this session only; never mix sessions.
        val all = chatDao.getMessagesForSessionSync(sessionId)
        if (all.isEmpty() || maxChars <= 0) return emptyList()
        val chosen = mutableListOf<MessageEntity>()
        var used = 0
        for (m in all.asReversed()) {
            // Skip blank/partial messages so they cannot pollute context.
            if (m.content.isBlank()) continue
            val remaining = maxChars - used
            if (remaining <= 0) break
            if (m.content.length <= remaining) {
                chosen.add(0, m)
                used += m.content.length
            } else if (chosen.isEmpty()) {
                // The newest message alone exceeds the budget: keep a bounded
                // in-memory copy without touching the stored record.
                chosen.add(0, m.copy(content = m.content.take(maxChars)))
                used = maxChars
            } else {
                break
            }
        }
        return chosen
    }

    suspend fun addMessage(sessionId: String, text: String, isUser: Boolean) {
        // Ensure session exists (simple check or upsert could happen here, but we rely on createSession called first usually)
        // If session doesn't exist, FK constraint fails. 
        // For robustness, we could check if session exists, if not create it? 
        // But logic dictates session should be created.
        // Let's safe-guard: if we try to add to a session that doesn't exist locally, we create it.
        val session = chatDao.getSessionById(sessionId)
        if (session == null) {
            chatDao.insertSession(SessionEntity(id = sessionId, title = text.take(20)))
        }

        val message = MessageEntity(
            sessionId = sessionId,
            content = text,
            isUser = isUser
        )
        chatDao.insertMessage(message)
        
        // Update session title if it's the first message and title is default?
        // Simplification for now: leave title as is or update logic later.
    }
}
