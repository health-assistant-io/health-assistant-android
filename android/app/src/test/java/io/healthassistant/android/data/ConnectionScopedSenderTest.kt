package io.healthassistant.android.data

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.onboarding.ConnectionCredential
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.SendResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A row is only sent through the client of the connection it names. */
class ConnectionScopedSenderTest {
    private val a = ConnectionCredential("https://a.example", "conn-a")
    private val b = ConnectionCredential("https://b.example", "conn-b")
    private val activeClient = BridgeClient("https://a.example", "conn-a")
    private val factoryCalls = mutableListOf<ConnectionCredential>()

    private fun sender() =
        ConnectionScopedSender(
            loadCredentials = { listOf(a, b) },
            activeClient = activeClient,
            activeConnectionId = "conn-a",
            clientFactory = { credential ->
                factoryCalls += credential
                BridgeClient(credential.baseUrl, credential.integrationId, credential.apiSecret)
            },
        )

    private fun item(connectionId: String?) = OutboxItem(id = "row", method = "POST", path = "/documents", connectionId = connectionId)

    @Test
    fun `a null connection id dead-letters instead of using the active patient`() =
        runBlocking {
            val result = sender().senderFor(item(null)).send("POST", "/documents", ByteArray(0))

            assertEquals(SendResult.Permanent(statusCode = null, message = "connection_unknown"), result)
            assertTrue("the active client is never used for an unknown row", factoryCalls.isEmpty())
        }

    @Test
    fun `a removed connection dead-letters`() =
        runBlocking {
            val result = sender().senderFor(item("conn-gone")).send("POST", "/documents", ByteArray(0))

            assertEquals(SendResult.Permanent(statusCode = null, message = "connection_gone"), result)
        }

    @Test
    fun `another patient uses that patient's client`() {
        sender().senderFor(item("conn-b"))

        assertEquals(listOf(b), factoryCalls)
    }

    @Test
    fun `the active patient uses the active client`() {
        sender().senderFor(item("conn-a"))

        assertTrue("no second client for the active connection", factoryCalls.isEmpty())
    }
}
