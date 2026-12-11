package io.healthassistant.shared.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Two drains sharing one store each send a row at most once. */
class ConcurrentDrainTest {
    private class RecordingSender : SyncSender {
        val bodies = mutableListOf<String>()

        override suspend fun send(
            method: String,
            path: String,
            body: ByteArray,
        ): SendResult {
            bodies += body.decodeToString()
            return SendResult.Success()
        }
    }

    @Test
    fun `concurrent drains never duplicate a send`() =
        runTest {
            val store = InMemoryOutboxStore()
            (1..20).forEach { id ->
                store.enqueue(
                    OutboxItem(
                        id = "m$id",
                        method = "POST",
                        path = "/documents",
                        payload = id.toString().encodeToByteArray(),
                        createdAt = id.toLong(),
                    ),
                )
            }
            val sender = RecordingSender()

            val first = async(Dispatchers.Default) { SyncCoordinator(store, sender).drain(now = 1_000L) }
            val second = async(Dispatchers.Default) { SyncCoordinator(store, sender).drain(now = 1_000L) }
            first.await()
            second.await()

            assertEquals("each row is sent exactly once", 20, sender.bodies.size)
            assertEquals("no duplicate payload", 20, sender.bodies.toSet().size)
            assertEquals(0, store.pendingCount())
        }
}
