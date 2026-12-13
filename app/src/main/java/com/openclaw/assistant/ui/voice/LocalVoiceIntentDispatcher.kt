package com.openclaw.assistant.ui.voice

import kotlinx.serialization.json.JsonObject

/** Result of one local fast-path attempt. */
enum class LocalFastPathOutcome {
    /** No on-device command matched; the request went to the LLM. */
    UNMATCHED,

    /** A command matched but the bridge could not run it; the request went to the LLM. */
    FALLBACK,

    /** The bridge ran the command and the reply is delivered locally. */
    HANDLED,
}

/**
 * Runs a matched on-device command and keeps the chat history and the voice
 * session in sync. The LLM client is only reached through [fallbackToLlm], so a
 * successful fast path never touches the network.
 */
class LocalVoiceIntentDispatcher(
    private val availableCapabilities: () -> Set<String>,
    private val executeCapability: suspend (String, JsonObject) -> JsonObject?,
    private val persistTurn: suspend (text: String, isUser: Boolean) -> Unit,
    private val deliverReply: suspend (reply: String) -> Unit,
    private val fallbackToLlm: (String) -> Unit,
) {

    suspend fun handle(utterance: String): LocalFastPathOutcome {
        val intent = LocalVoiceIntentRouter.route(utterance, availableCapabilities())
        if (intent == null) {
            fallbackToLlm(utterance)
            return LocalFastPathOutcome.UNMATCHED
        }

        val result = runCatching { executeCapability(intent.capabilityName, intent.arguments) }.getOrNull()
        if (result == null || !LocalVoiceIntentRouter.isSuccess(intent, result)) {
            fallbackToLlm(utterance)
            return LocalFastPathOutcome.FALLBACK
        }

        // The user turn is saved first, like every other backend path.
        persistTurn(utterance, true)
        val reply = LocalVoiceIntentRouter.successReply(intent, result)
        persistTurn(reply, false)
        deliverReply(reply)
        return LocalFastPathOutcome.HANDLED
    }
}
