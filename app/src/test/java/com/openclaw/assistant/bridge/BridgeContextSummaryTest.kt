package com.openclaw.assistant.bridge

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeContextSummaryTest {

    private fun fakeCap(
        name: String,
        group: String,
        risk: RiskLevel = RiskLevel.HIGH,
        available: Boolean = true,
    ): BridgeCapability = object : BridgeCapability {
        override val name = name
        override val description = "desc"
        override val group = group
        override val riskLevel = risk
        override fun isAvailable(context: Context): Boolean = available
        override suspend fun execute(context: Context, arguments: JsonObject): JsonObject = buildJsonObject {}
    }

    @Test
    fun `returns null when bridge is disabled`() {
        val summary = BridgeContextSummary.buildSummary(
            bridgeEnabled = false,
            port = 8765,
            approvalMode = BridgeApprovalMode.CONFIRM_MEDIUM_HIGH,
            visibleCapabilities = listOf(fakeCap("screen.screenshot", "screen")),
        )
        assertNull(summary)
    }

    @Test
    fun `returns null when no capabilities are visible`() {
        val summary = BridgeContextSummary.buildSummary(
            bridgeEnabled = true,
            port = 8765,
            approvalMode = BridgeApprovalMode.CONFIRM_MEDIUM_HIGH,
            visibleCapabilities = emptyList(),
        )
        assertNull(summary)
    }

    @Test
    fun `formats grouped capabilities and approval gate for Hermes context`() {
        val summary = BridgeContextSummary.buildSummary(
            bridgeEnabled = true,
            port = 9123,
            approvalMode = BridgeApprovalMode.CONFIRM_MEDIUM_HIGH,
            visibleCapabilities = listOf(
                fakeCap("screen.screenshot", "screen", RiskLevel.HIGH),
                fakeCap("location.get", "location", RiskLevel.MEDIUM),
                fakeCap("camera.snap", "camera", RiskLevel.HIGH),
                fakeCap("sms.send", "sms", RiskLevel.HIGH),
            ),
        )

        assertNotNull(summary)
        assertTrue(summary!!.contains("port 9123"))
        assertTrue(summary.contains("approval=CONFIRM_MEDIUM_HIGH"))
        assertTrue(summary.contains("screen: [screen.screenshot (high)]"))
        assertTrue(summary.contains("location: [location.get (medium)]"))
        assertTrue(summary.contains("camera: [camera.snap (high)]"))
        assertTrue(summary.contains("sms: [sms.send (high)]"))
        assertTrue(summary.contains("approval gate"))
    }

    @Test
    fun `buildForVoiceSession reads enabled config and filters by allowed groups`() {
        val prefs = com.openclaw.assistant.backend.InMemorySharedPreferences()
        val config = MobileBridgeConfig(prefs).apply {
            setEnabled(true)
            setPort(8888)
            setApprovalMode(BridgeApprovalMode.ALWAYS_CONFIRM)
            setAllowedCapabilityGroups(setOf("screen", "sms"))
        }
        val registry = BridgeRegistry(
            listOf(
                fakeCap("screen.screenshot", "screen", RiskLevel.HIGH, available = true),
                fakeCap("sms.send", "sms", RiskLevel.HIGH, available = true),
                fakeCap("camera.snap", "camera", RiskLevel.HIGH, available = true),
            )
        )
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context

        val summary = BridgeContextSummary.buildForVoiceSession(context, config, registry)
        assertNotNull(summary)
        assertTrue(summary!!.contains("screen.screenshot"))
        assertTrue(summary.contains("sms.send"))
        assertTrue(!summary.contains("camera.snap"))
        assertTrue(summary.contains("explicit on-device user approval"))
    }
}
