package com.openclaw.assistant.backend

/**
 * Supplies the model ids advertised by a Hermes API server's `GET /v1/models`.
 * Kept as an interface so the first-run probe can be unit tested without a
 * live server.
 */
internal fun interface SetupProbeModelSource {
    suspend fun listModels(): List<String>
}

/**
 * Picks the model used by the first-run "Required live test".
 *
 * A freshly paired Hermes backend can carry the free-tier placeholder
 * `nous/welcome` as its saved model. Sending that id to a regular Hermes API
 * server (or to another provider) ends in `HTTP 404`, so the probe always
 * prefers a model the server actually advertises and never sends the
 * placeholder. When discovery fails or returns nothing, the user's configured
 * model is kept; otherwise the probe falls back to `default`, which
 * [HermesApiServerClient] already treats as "let the server decide" by
 * omitting the `model` field.
 */
internal object SetupProbeModelResolver {
    const val FALLBACK_MODEL = "default"
    const val BLOCKED_MODEL = "nous/welcome"

    fun chooseModel(availableModels: List<String>?, configuredModel: String?): String {
        val discovered = availableModels.orEmpty()
            .asSequence()
            .map(String::trim)
            .firstOrNull { it.isNotEmpty() && !it.isBlockedModel() }
        if (discovered != null) return discovered

        return configuredModel
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.isBlockedModel() }
            ?: FALLBACK_MODEL
    }

    suspend fun chooseModel(source: SetupProbeModelSource, configuredModel: String?): String {
        val available = runCatching { source.listModels() }.getOrNull()
        return chooseModel(available, configuredModel)
    }

    private fun String.isBlockedModel(): Boolean =
        equals(BLOCKED_MODEL, ignoreCase = true)
}
