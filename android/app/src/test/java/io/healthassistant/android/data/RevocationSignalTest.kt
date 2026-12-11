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

/** A purge needs an authenticated 401; hints and 403s never destroy data. */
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
    fun `a 403 is not revocation and loses no data`() =
        runTest {
            assertFalse(controller.revokeOnHttpStatus("conn-b", 403))

            assertTrue(calls.isEmpty())
            assertNull(controller.revoked.value)
        }

    @Test
    fun `a 401 is the only purge signal`() =
        runTest {
            assertFalse(controller.revokeOnBridgeFailure("conn-b", BridgeException(500, "{}")))
            assertFalse(controller.revokeOnBridgeFailure("conn-b", BridgeException(403, "{}")))
            assertTrue(calls.isEmpty())

            assertTrue(controller.revokeOnBridgeFailure("conn-b", BridgeException(401, "{}")))
            assertEquals(listOf("mark:conn-b", "purge:conn-b", "remove:conn-b"), calls)
        }

    @Test
    fun `a purge hint is not a purge decision`() =
        runTest {
            val push =
                """
                {"id":"n1","type":"SECURITY_EVENT","title":"Security",
                 "body":"Access to your record changed",
                 "payload":{"code":"access_revoked","purge":true,"connection_id":"conn-b"}}
                """.trimIndent()

            assertTrue(AccessRevokedPush.isProbeHint(push))
            assertEquals("conn-b", AccessRevokedPush.reportedConnectionId(push))
            assertTrue("the broadcast alone must not purge", calls.isEmpty())

            assertTrue(controller.revokeOnBridgeFailure("conn-b", BridgeException(401, "{}")))
            assertEquals(listOf("mark:conn-b", "purge:conn-b", "remove:conn-b"), calls)
        }

    @Test
    fun `grant and expiry notices with purge false are ignored`() =
        runTest {
            val push =
                """
                {"type":"SECURITY_EVENT","body":"Access to your record changed",
                 "payload":{"code":"access_revoked","purge":false,"subject":"grant","connection_id":"conn-b"}}
                """.trimIndent()

            assertFalse(AccessRevokedPush.isProbeHint(push))
            assertTrue(calls.isEmpty())
        }

    @Test
    fun `a crash after the mark is retried by the startup sweep`() =
        runTest {
            val state = FakeCredentialState()
            var purges = 0
            val crashing =
                AccessRevocationController(
                    markRevoked = state::mark,
                    purge = {
                        purges++
                        error("crash before purge")
                    },
                    removeCredential = state::remove,
                    revokedIds = state::revokedIds,
                )

            runCatching { crashing.revoke("conn-b") }
            assertEquals("the revocation mark survives", setOf("conn-b"), state.marked)
            assertEquals("the secret is not deleted before the purge", emptySet<String>(), state.removed)

            val recovered =
                AccessRevocationController(
                    markRevoked = state::mark,
                    purge = { purges++ },
                    removeCredential = state::remove,
                    revokedIds = state::revokedIds,
                )
            recovered.sweepPending()

            assertEquals("the purge runs again", 2, purges)
            assertEquals("the secret is deleted only after success", setOf("conn-b"), state.removed)
        }

    @Test
    fun `the sync sender reports 401 but never 403`() =
        runTest {
            fun senderFor(status: Int) =
                RevocationReportingSender(
                    connectionId = "conn-b",
                    delegate =
                        object : SyncSender {
                            override suspend fun send(
                                method: String,
                                path: String,
                                body: ByteArray,
                            ) = SendResult.Permanent(status, "status")
                        },
                    onUnauthorized = { calls += "revoked:$it" },
                )

            senderFor(403).send("POST", "/documents", ByteArray(0))
            assertTrue("403 is not permitted, not a purge", calls.isEmpty())

            senderFor(401).send("POST", "/documents", ByteArray(0))
            assertEquals(listOf("revoked:conn-b"), calls)
        }

    private class FakeCredentialState {
        val marked = mutableSetOf<String>()
        val removed = mutableSetOf<String>()

        fun mark(connectionId: String) {
            marked += connectionId
        }

        fun remove(connectionId: String) {
            marked -= connectionId
            removed += connectionId
        }

        fun revokedIds(): Set<String> = marked.toSet()
    }
}
