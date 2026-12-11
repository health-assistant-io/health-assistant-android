package io.healthassistant.shared.sync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BUG-012 — the mutation queue: client-generated UUID + DEFAULT lane, typed
 * outcomes, and the documented conflict policy (creates client-wins, edits
 * server-wins with a visible conflict, deletes online-only unless queued).
 */
class MutationQueueTest {
    private class FakeSender(
        var result: SendResult = SendResult.Success(),
    ) : SyncSender {
        val calls = mutableListOf<Triple<String, String, ByteArray>>()

        override suspend fun send(
            method: String,
            path: String,
            body: ByteArray,
        ): SendResult {
            calls += Triple(method, path, body)
            return result
        }
    }

    private fun queue(
        store: OutboxStore,
        sender: SyncSender,
        id: String = "client-uuid",
        connectionId: String? = null,
    ) = MutationQueue(store, sender, idGenerator = { id }, clock = { 1234L }, connectionId = connectionId)

    @Test
    fun `create is queued in the default lane with the client UUID`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = FakeSender()
            val body = "{\"id\":\"client-uuid\",\"code\":{\"text\":\"Aspirin\"}}".encodeToByteArray()

            val outcome = queue(store, sender).create("/medications") { body }

            assertEquals(
                MutationOutcome.Queued(
                    QueuedMutation(
                        id = "client-uuid",
                        kind = MutationKind.CREATE,
                        method = "POST",
                        path = "/medications",
                    ),
                ),
                outcome,
            )
            val item = store.get("client-uuid")!!
            assertEquals("POST", item.method)
            assertEquals("/medications", item.path)
            assertEquals(OutboxLane.DEFAULT, item.lane)
            assertEquals(OutboxStatus.PENDING, item.status)
            assertEquals(1234L, item.createdAt)
            assertTrue("body is stored byte-for-byte", item.payload.contentEquals(body))
            assertTrue("create must not hit the network inline", sender.calls.isEmpty())
        }

    @Test
    fun `create stamps the queue connection on the outbox row`() =
        runBlocking {
            val store = InMemoryOutboxStore()

            queue(store, FakeSender(), connectionId = "conn-a").create("/medications") { ByteArray(0) }

            assertEquals("conn-a", store.get("client-uuid")?.connectionId)
        }

    @Test
    fun `create passes the injected UUID into the body builder and item id`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val builderIds = mutableListOf<String>()
            val mutationQueue =
                MutationQueue(
                    store = store,
                    sender = FakeSender(),
                    idGenerator = { "id-42" },
                    clock = { 999L },
                )

            val outcome =
                mutationQueue.create("/medications") { id ->
                    builderIds += id
                    "{\"id\":\"$id\"}".encodeToByteArray()
                }

            assertEquals(listOf("id-42"), builderIds)
            val item = store.get("id-42")!!
            assertEquals(999L, item.createdAt)
            assertEquals("{\"id\":\"id-42\"}", item.payload.decodeToString())
            assertEquals(MutationOutcome.Queued(QueuedMutation("id-42", MutationKind.CREATE, "POST", "/medications")), outcome)
        }

    @Test
    fun `update succeeds without leaving a queued row`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = FakeSender(SendResult.Success())

            val outcome = queue(store, sender).update("/medications/1", ByteArray(0))

            assertEquals(MutationOutcome.Sent("client-uuid"), outcome)
            assertNull(store.get("client-uuid"))
        }

    @Test
    fun `update conflict is typed and never queued over the server`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = FakeSender(SendResult.Permanent(409, "conflict"))

            val outcome = queue(store, sender).update("/medications/1", ByteArray(0))

            assertEquals(MutationOutcome.Conflict("client-uuid", 409), outcome)
            assertNull("a server-wins conflict must not enqueue a retry", store.get("client-uuid"))
        }

    @Test
    fun `update transient failure is queued for retry`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = FakeSender(SendResult.Transient(503))

            val outcome = queue(store, sender).update("/medications/1", ByteArray(0))

            assertTrue(outcome is MutationOutcome.Queued)
            assertEquals(OutboxStatus.PENDING, store.get("client-uuid")!!.status)
        }

    @Test
    fun `delete runs inline and 404 is an idempotent success`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = FakeSender(SendResult.Permanent(404))

            val outcome = queue(store, sender).delete("/medications/1")

            assertEquals(MutationOutcome.Sent("client-uuid"), outcome)
            assertEquals("DELETE", sender.calls.single().first)
            assertEquals("/medications/1", sender.calls.single().second)
            assertNull(store.get("client-uuid"))
        }

    @Test
    fun `delete transient failure is online-only and not persisted`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = FakeSender(SendResult.Transient(503))

            val outcome = queue(store, sender).delete("/medications/1")

            assertEquals(MutationOutcome.RetryLater("client-uuid", 503), outcome)
            assertNull("destructive ops are online-only unless explicitly queued", store.get("client-uuid"))
        }

    @Test
    fun `delete can be explicitly queued`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = FakeSender()

            val outcome = queue(store, sender).delete("/medications/1", queue = true)

            assertTrue(outcome is MutationOutcome.Queued)
            assertEquals("DELETE", store.get("client-uuid")!!.method)
            assertTrue(sender.calls.isEmpty())
        }

    @Test
    fun `pending previews are payload-free, path-filtered and oldest first`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            store.enqueue(
                OutboxItem(id = "later", method = "POST", path = "/examinations", payload = "secret".encodeToByteArray(), createdAt = 20L),
            )
            store.enqueue(OutboxItem(id = "earlier", method = "POST", path = "/examinations", createdAt = 10L))
            store.enqueue(OutboxItem(id = "other", method = "POST", path = "/medications", createdAt = 5L))
            store.enqueue(
                OutboxItem(id = "dead", method = "POST", path = "/examinations", status = OutboxStatus.DEAD_LETTER, createdAt = 1L),
            )

            val previews = queue(store, FakeSender()).pending("/examinations")

            assertEquals(listOf("earlier", "later"), previews.map { it.id })
            assertEquals("POST", previews.first().method)
            assertEquals("/examinations", previews.first().path)
            assertEquals(10L, previews.first().createdAt)
        }

    @Test
    fun `pending previews are scoped to the queue's connection`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            store.enqueue(
                OutboxItem(id = "a", method = "POST", path = "/documents", connectionId = "conn-a", createdAt = 1L),
            )
            store.enqueue(
                OutboxItem(id = "b", method = "POST", path = "/documents", connectionId = "conn-b", createdAt = 2L),
            )

            val forB = queue(store, FakeSender(), connectionId = "conn-b").pending("/documents")

            assertEquals(listOf("b"), forB.map { it.id })
        }

    @Test
    fun `attempt is online-only and never persists a non-idempotent mutation`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = FakeSender(SendResult.Transient(503))

            val outcome =
                queue(store, sender).attempt(
                    "POST",
                    "/clinical-events/e1/occurrences",
                    "{\"occurred_at\":\"2026-12-09T10:00:00Z\"}".encodeToByteArray(),
                )

            assertEquals(MutationOutcome.RetryLater("client-uuid", 503), outcome)
            assertEquals("POST", sender.calls.single().first)
            assertEquals("/clinical-events/e1/occurrences", sender.calls.single().second)
            assertNull("a non-idempotent online-only mutation is never queued", store.get("client-uuid"))
        }

    @Test
    fun `status surfaces id, state and a dead-letter conflict`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            store.enqueue(
                OutboxItem(
                    id = "client-uuid",
                    method = "PUT",
                    path = "/medications/1",
                    status = OutboxStatus.DEAD_LETTER,
                    attempts = 3,
                    deadReason = "permanent (409): conflict",
                ),
            )

            val status = queue(store, FakeSender()).status("client-uuid")!!

            assertEquals("client-uuid", status.id)
            assertEquals(MutationKind.UPDATE, status.kind)
            assertEquals(OutboxStatus.DEAD_LETTER, status.status)
            assertEquals(3, status.attempts)
            assertTrue(status.conflict)
            assertEquals("permanent (409): conflict", status.deadReason)
        }

    @Test
    fun `dead letters on a path are listed without payloads`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            store.enqueue(
                OutboxItem(
                    id = "pref-1",
                    method = "PUT",
                    path = "/notifications/preferences/source:SCHEDULED",
                    status = OutboxStatus.DEAD_LETTER,
                    deadReason = "permanent (400)",
                ),
            )
            store.enqueue(
                OutboxItem(
                    id = "med-1",
                    method = "PUT",
                    path = "/medications/1",
                    status = OutboxStatus.DEAD_LETTER,
                    deadReason = "permanent (400)",
                ),
            )

            val dead = queue(store, FakeSender()).deadLetters("/notifications/preferences/")

            assertEquals(listOf("pref-1"), dead.map { it.id })
            assertEquals("/notifications/preferences/source:SCHEDULED", dead.single().path)
        }
}
