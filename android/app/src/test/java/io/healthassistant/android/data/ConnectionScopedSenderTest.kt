package io.healthassistant.android.data

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.onboarding.ConnectionCredential
import io.healthassistant.shared.sync.BridgeSyncSender
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.SendResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W3.5.1 — the real [ConnectionScopedSender] is what keeps a queued write on its
 * own patient. A row with no/unknown connection is dead-lettered, never sent
 * through the active client; a known other connection gets its own client.
 */
class ConnectionScopedSenderTest {
    private val active = BridgeClient("http://localhost", "conn-a")

    private fun item(connectionId: String?) = OutboxItem(id = "row", method = "PUT", path = "/medications/m1", connectionId = connectionId)

    @Test
    fun `a row without a connection is dead-lettered, not sent with the active client`() =
        runBlocking {
            var factoryCalls = 0
            val sender =
                ConnectionScopedSender(
                    loadCredentials = { emptyList() },
                    activeClient = active,
                    activeConnectionId = "conn-a",
                    clientFactory = {
                        factoryCalls++
                        active
                    },
                )

            val result = sender.senderFor(item(null)).send("PUT", "/medications/m1", ByteArray(0))

            assertTrue(result is SendResult.Permanent)
            assertEquals("connection_unknown", (result as SendResult.Permanent).message)
            assertEquals("the active client is never used for an unknown patient", 0, factoryCalls)
        }

    @Test
    fun `a row for a removed connection is dead-lettered`() =
        runBlocking {
            val sender =
                ConnectionScopedSender(
                    loadCredentials = { listOf(ConnectionCredential("http://localhost", "conn-b")) },
                    activeClient = active,
                    activeConnectionId = "conn-a",
                )

            val result = sender.senderFor(item("conn-gone")).send("PUT", "/medications/m1", ByteArray(0))

            assertTrue(result is SendResult.Permanent)
            assertEquals("connection_gone", (result as SendResult.Permanent).message)
        }

    @Test
    fun `the active row uses the active client and another known row its own`() {
        var factoryCalls = 0
        val sender =
            ConnectionScopedSender(
                loadCredentials = { listOf(ConnectionCredential("http://localhost", "conn-b")) },
                activeClient = active,
                activeConnectionId = "conn-a",
                clientFactory = {
                    factoryCalls++
                    BridgeClient("http://localhost", it.integrationId)
                },
            )

        assertTrue(sender.senderFor(item("conn-a")) is BridgeSyncSender)
        assertEquals("the active row never builds a second client", 0, factoryCalls)

        assertTrue(sender.senderFor(item("conn-b")) is BridgeSyncSender)
        assertEquals("another patient gets its own client", 1, factoryCalls)
        assertFalse(
            "the same sender instance is not reused across patients",
            sender.senderFor(item("conn-b")) === sender.senderFor(item("conn-a")),
        )
    }
}
