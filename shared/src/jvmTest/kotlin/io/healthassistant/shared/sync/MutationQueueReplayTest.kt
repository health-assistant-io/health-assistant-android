package io.healthassistant.shared.sync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * BUG-012 — a create queued by the outbox survives a process restart and
 * reaches the server exactly once: the body's client UUID (`id` → server
 * `external_id`) makes a replay idempotent, and the coordinator drains the same
 * bytes on every attempt.
 */
class MutationQueueReplayTest {
    private class RecordingSender(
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

    @Test
    fun `a queued create survives a restart and drains exactly once`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender()
            val beforeRestart = MutationQueue(store, sender, idGenerator = { "id-1" }, clock = { 0L })
            beforeRestart.create("/medications") { id -> """{"id":"$id","code":{"text":"Aspirin"}}""".encodeToByteArray() }
            assertEquals("a queued create must not hit the network", 0, sender.calls.size)

            val afterRestart = MutationQueue(store, sender, idGenerator = { "id-2" }, clock = { 1L })
            val first = SyncCoordinator(store, sender).drain(now = 0L)

            assertEquals(1, first.synced)
            assertEquals(1, sender.calls.size)
            assertEquals("POST", sender.calls.single().first)
            assertEquals("/medications", sender.calls.single().second)
            assertEquals(
                """{"id":"id-1","code":{"text":"Aspirin"}}""",
                sender.calls.single().third.decodeToString(),
            )
            assertNull("a clean send removes the outbox row", afterRestart.status("id-1"))
            assertNull(store.get("id-1"))

            val replay = SyncCoordinator(store, sender).drain(now = 0L)

            assertEquals(0, replay.synced)
            assertEquals("a replay after the drain must not duplicate the create", 1, sender.calls.size)
        }

    @Test
    fun `a transient failure retries the same idempotency key`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val queue = MutationQueue(store, sender, idGenerator = { "id-9" }, clock = { 0L })
            queue.create("/allergies") { id -> """{"id":"$id","code":{"text":"Peanuts"}}""".encodeToByteArray() }

            SyncCoordinator(store, sender).drain(now = 0L)
            sender.result = SendResult.Success()
            SyncCoordinator(store, sender).drain(now = 10_000L)

            assertEquals(2, sender.calls.size)
            assertEquals(
                "every retry must carry the same client id",
                sender.calls[0].third.decodeToString(),
                sender.calls[1].third.decodeToString(),
            )
            assertEquals("""{"id":"id-9","code":{"text":"Peanuts"}}""", sender.calls[1].third.decodeToString())
            assertNull(store.get("id-9"))
        }
}
