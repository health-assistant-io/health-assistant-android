package io.healthassistant.android.data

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

/** Only the typed revocation code purges; 401 is attention, not data loss. */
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
    fun `a 401 is attention only and deletes nothing`() =
        runTest {
            assertEquals(
                ProbeOutcome.Attention,
                controller.handleProbeFailure("conn-b", code = null, statusCode = 401),
            )
            assertEquals("conn-b", controller.attention.value?.connectionId)
            assertTrue(calls.isEmpty())
            assertNull(controller.revoked.value)
        }

    @Test
    fun `only the typed integration_revoked code purges`() =
        runTest {
            assertEquals(
                ProbeOutcome.Retry,
                controller.handleProbeFailure("conn-b", code = "feature_disabled", statusCode = 404),
            )
            assertEquals(
                ProbeOutcome.Retry,
                controller.handleProbeFailure("conn-b", code = "not_found", statusCode = 404),
            )
            assertEquals(
                ProbeOutcome.Retry,
                controller.handleProbeFailure("conn-b", code = null, statusCode = 403),
            )
            assertTrue(calls.isEmpty())

            assertEquals(
                ProbeOutcome.Revoked,
                controller.handleProbeFailure(
                    "conn-b",
                    code = AccessRevocationController.REVOCATION_CODE,
                    statusCode = 404,
                ),
            )
            assertEquals(listOf("mark:conn-b", "purge:conn-b", "remove:conn-b"), calls)
        }

    @Test
    fun `a connection push hint is only a probe request`() =
        runTest {
            val push =
                """
                {"type":"SECURITY_EVENT","body":"Access to your record changed",
                 "payload":{"code":"access_revoked","subject":"connection","purge":true,"connection_id":"conn-b"}}
                """.trimIndent()

            assertTrue(AccessRevokedPush.isProbeHint(push))
            assertEquals("conn-b", AccessRevokedPush.reportedConnectionId(push))
            assertTrue("the broadcast alone must not purge", calls.isEmpty())
        }

    @Test
    fun `grant and non-purge hints are ignored`() =
        runTest {
            val grant =
                """
                {"type":"SECURITY_EVENT","body":"Access to your record changed",
                 "payload":{"code":"access_revoked","subject":"grant","purge":false,"grant_id":"g1"}}
                """.trimIndent()
            val wrongSubject =
                """
                {"type":"SECURITY_EVENT","body":"Access to your record changed",
                 "payload":{"code":"access_revoked","subject":"grant","purge":true,"connection_id":"conn-b"}}
                """.trimIndent()

            assertFalse(AccessRevokedPush.isProbeHint(grant))
            assertFalse(AccessRevokedPush.isProbeHint(wrongSubject))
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
    fun `the sync sender turns 401 into attention and a typed 404 into revocation`() =
        runTest {
            fun sender(
                status: Int,
                code: String? = null,
            ) = RevocationReportingSender(
                connectionId = "conn-b",
                delegate =
                    object : SyncSender {
                        override suspend fun send(
                            method: String,
                            path: String,
                            body: ByteArray,
                        ) = SendResult.Permanent(status, "status", code)
                    },
                onAttention = { calls += "attention:$it" },
                onRevoked = { calls += "revoked:$it" },
            )

            val unauthorized = sender(401).send("POST", "/documents", ByteArray(0))
            assertTrue("401 must not dead-letter", unauthorized is SendResult.Transient)
            assertEquals(listOf("attention:conn-b"), calls)

            calls.clear()
            val revoked =
                sender(404, AccessRevocationController.REVOCATION_CODE)
                    .send("POST", "/documents", ByteArray(0))
            assertTrue(revoked is SendResult.Permanent)
            assertEquals(listOf("revoked:conn-b"), calls)

            calls.clear()
            val forbidden = sender(403).send("POST", "/documents", ByteArray(0))
            assertTrue(forbidden is SendResult.Permanent)
            assertTrue(calls.isEmpty())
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
