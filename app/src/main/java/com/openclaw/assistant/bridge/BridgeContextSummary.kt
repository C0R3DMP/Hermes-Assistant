package com.openclaw.assistant.bridge

import android.content.Context

/**
 * Builds a concise system-context summary of active Mobile Bridge capabilities
 * for Hermes Agent voice sessions so the model knows which on-device tools
 * are available and gated by user approval.
 */
object BridgeContextSummary {

    fun buildForVoiceSession(
        context: Context,
        config: MobileBridgeConfig = MobileBridgeConfig.getInstance(context),
        registry: BridgeRegistry = BridgeRegistry(),
    ): String? {
        if (!config.enabled.value) return null
        val visible = registry.visible(context, config.allowedCapabilityGroups.value)
        return buildSummary(
            bridgeEnabled = config.enabled.value,
            port = config.port.value,
            approvalMode = config.approvalMode.value,
            visibleCapabilities = visible,
        )
    }

    fun buildSummary(
        bridgeEnabled: Boolean,
        port: Int,
        approvalMode: BridgeApprovalMode,
        visibleCapabilities: List<BridgeCapability>,
    ): String? {
        if (!bridgeEnabled || visibleCapabilities.isEmpty()) return null

        val grouped = visibleCapabilities
            .groupBy { it.group }
            .entries
            .sortedBy { it.key }
            .joinToString("; ") { (group, caps) ->
                val capList = caps.joinToString(", ") { cap ->
                    "${cap.name} (${cap.riskLevel.name.lowercase()})"
                }
                "$group: [$capList]"
            }

        val approvalNote = when (approvalMode) {
            BridgeApprovalMode.ALWAYS_CONFIRM ->
                "All bridge tool calls require explicit on-device user approval."
            BridgeApprovalMode.CONFIRM_MEDIUM_HIGH ->
                "Sensitive medium/high-risk tools pass through an on-device user approval gate."
            BridgeApprovalMode.TRUSTED ->
                "Bridge tools are configured for trusted auto-approval on this device."
        }

        return "[Mobile Bridge Active on device (port $port, approval=${approvalMode.name}): " +
            "available capabilities -> $grouped. $approvalNote]"
    }
}
