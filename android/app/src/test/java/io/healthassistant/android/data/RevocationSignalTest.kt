package io.healthassistant.android.data

import io.healthassistant.bridge.BridgeException
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncSender
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Both revocation signals erase that connection and sign it out, never silently. */
@RunWith(RobolectricTestRunner::class)
class RevocationSignalTest {
    private val calls = mutableListOf<String>()
    private val controller =
        AccessRevocationController(
            markRevoked = { calls += "mark:$it" },
            purge = { calls += "purge:$it" },
            removeCredential = { calls += "remove:$it" },
        )

    @Test
    fun `a 403 on B marks, purges and removes B only`() =
        runTest {
            assertTrue(controller.revokeOnHttpStatus("conn-b", 403))

            assertEquals(listOf("mark:conn-b", "purge:conn-b", "remove:conn-b"), calls)
            assertEquals("conn-b", controller.revoked.value?.connectionId)
            controller.consume()
            assertNull(controller.revoked.value)
        }

    @Test
    fun `a 401 BridgeException is a revocation but a 500 is not`() =
        runTest {
            assertFalse(controller.revokeOnBridgeFailure("conn-b", BridgeException(500, "{}")))
            assertTrue(calls.isEmpty())

            assertTrue(controller.revokeOnBridgeFailure("conn-b", BridgeException(401, "{}")))
            assertEquals(listOf("mark:conn-b", "purge:conn-b", "remove:conn-b"), calls)
        }

    @Test
    fun `the access_revoked push purges its reported connection`() =
        runTest {
            val push =
                """
                {"id":"n1","type":"SECURITY_EVENT","title":"Security",
                 "body":"Access to your record changed",
                 "payload":{"code":"access_revoked","connection_id":"conn-b"}}
                """.trimIndent()

            assertTrue(AccessRevokedPush.handle(push, activeConnectionId = "conn-a", controller))
            assertEquals(listOf("mark:conn-b", "purge:conn-b", "remove:conn-b"), calls)
        }

    @Test
    fun `the fixed body alone identifies the push and falls back to the active connection`() =
        runTest {
            val push =
                """
                {"type":"SECURITY_EVENT","body":"Access to your record changed","payload":{}}
                """.trimIndent()

            assertTrue(AccessRevokedPush.handle(push, activeConnectionId = "conn-a", controller))
            assertEquals(listOf("mark:conn-a", "purge:conn-a", "remove:conn-a"), calls)
        }

    @Test
    fun `other notifications are ignored`() =
        runTest {
            val push = """{"type":"SYSTEM_UPDATE","body":"Version 2 is ready","payload":{}}"""

            assertFalse(AccessRevokedPush.handle(push, activeConnectionId = "conn-a", controller))
            assertTrue(calls.isEmpty())
        }

    @Test
    fun `the sync sender reports a 401 from the row's own connection`() =
        runTest {
            val sender =
                RevocationReportingSender(
                    connectionId = "conn-b",
                    delegate =
                        object : SyncSender {
                            override suspend fun send(
                                method: String,
                                path: String,
                                body: ByteArray,
                            ) = SendResult.Permanent(401, "revoked")
                        },
                    onUnauthorized = { calls += "revoked:$it" },
                )

            sender.send("POST", "/documents", ByteArray(0))

            assertEquals(listOf("revoked:conn-b"), calls)
        }
}
