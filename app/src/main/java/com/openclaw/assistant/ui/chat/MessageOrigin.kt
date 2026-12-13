package com.openclaw.assistant.ui.chat

/** Where a chat message came from. */
enum class MessageOrigin {
    /** The user wrote or spoke it. */
    USER,

    /** An on-device command ran through `LocalVoiceIntentDispatcher`. */
    LOCAL,

    /** A model or backend produced it. */
    LLM,
}

/**
 * Marks the replies that the device produced itself.
 *
 * The chat table has no source column, so the ViewModel keeps a small list of
 * the recent local replies and the bubble checks it. Pure Kotlin: unit tested.
 */
object MessageOriginResolver {

    /** How many local replies stay marked. */
    const val LOCAL_REPLY_HISTORY: Int = 20

    fun resolve(isUser: Boolean, text: String, localReplies: List<String>): MessageOrigin {
        if (isUser) return MessageOrigin.USER
        val clean = text.trim()
        if (clean.isEmpty()) return MessageOrigin.LLM
        return if (localReplies.any { it == clean }) MessageOrigin.LOCAL else MessageOrigin.LLM
    }

    /** Adds one reply and keeps the list short and free of duplicates. */
    fun recordLocalReply(history: List<String>, reply: String): List<String> {
        val clean = reply.trim()
        if (clean.isEmpty()) return history
        return (history + clean).distinct().takeLast(LOCAL_REPLY_HISTORY)
    }
}

/** Short connection state in the chat top bar. */
enum class ChatConnectionState {
    /** A backend is enabled, so messages go to the model. */
    CONNECTED,

    /** No backend is enabled, so only on-device commands work. */
    LOCAL_ONLY,
}

object ChatConnectionBadge {
    fun resolve(hasEnabledBackend: Boolean): ChatConnectionState =
        if (hasEnabledBackend) ChatConnectionState.CONNECTED else ChatConnectionState.LOCAL_ONLY
}
