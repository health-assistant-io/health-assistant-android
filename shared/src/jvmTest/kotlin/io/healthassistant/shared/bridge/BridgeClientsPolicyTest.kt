package io.healthassistant.shared.bridge

import io.healthassistant.shared.onboarding.CleartextDecision
import io.healthassistant.shared.onboarding.CleartextNotAllowedException
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class BridgeClientsPolicyTest {
    private val integrationId = "123e4567-e89b-42d3-a456-426614174000"

    @Test
    fun `http without consent throws a typed refusal`() {
        val refused =
            try {
                BridgeClients.create("http://192.168.1.10:8000", integrationId, null)
                fail("expected a refusal")
                error("unreachable")
            } catch (e: CleartextNotAllowedException) {
                e
            }

        assertEquals(CleartextDecision.NeedsConsent, refused.decision)
    }

    @Test
    fun `http with consent to a private host builds a client`() {
        BridgeClients.create("http://192.168.1.10:8000", integrationId, null, allowCleartext = true).close()
    }

    @Test
    fun `loopback http without consent asks for consent`() {
        val refused =
            try {
                BridgeClients.create("http://127.0.0.1:8000", integrationId, null)
                fail("expected a refusal")
                error("unreachable")
            } catch (e: CleartextNotAllowedException) {
                e
            }

        assertEquals(CleartextDecision.NeedsConsent, refused.decision)
    }

    @Test
    fun `loopback http with consent builds a client`() {
        BridgeClients.create("http://localhost:8000", integrationId, null, allowCleartext = true).close()
    }

    @Test
    fun `http with consent to a public host still throws`() {
        val refused =
            try {
                BridgeClients.create("http://ha.example.com", integrationId, null, allowCleartext = true)
                fail("expected a refusal")
                error("unreachable")
            } catch (e: CleartextNotAllowedException) {
                e
            }

        assertEquals(CleartextDecision.RefusedPublic, refused.decision)
    }

    @Test
    fun `https builds a client`() {
        BridgeClients.create("https://ha.example.com", integrationId, null).close()
    }
}
