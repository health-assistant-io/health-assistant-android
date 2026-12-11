package io.healthassistant.shared.data.upload

import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.LargeDocumentBody
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.OutboxLane
import io.healthassistant.shared.sync.OutboxStore
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncCoordinator
import io.healthassistant.shared.sync.SyncSender
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * An offline upload survives the store being closed and reopened: the staged
 * LARGE row is sent exactly once, and a later drain cannot duplicate it.
 */
class OfflineDocumentDrainTest {
    private class FakeStaging : UploadStaging {
        val files = LinkedHashMap<String, ByteArray>()

        override fun write(
            id: String,
            bytes: ByteArray,
        ): String = "stage://$id".also { files[it] = bytes.copyOf() }

        override fun delete(contentRef: String) {
            files.remove(contentRef)
        }
    }

    private class DurableStore(
        private val backing: InMemoryOutboxStore,
    ) : OutboxStore by backing

    private class CountingSender : SyncSender {
        var calls = 0

        override suspend fun send(
            method: String,
            path: String,
            body: ByteArray,
        ): SendResult {
            calls++
            return SendResult.Success()
        }
    }

    private class Router : ConnectionRouter {
        override fun activeConnectionId(): String = "conn-a"

        override fun setActive(connectionId: String) = Unit
    }

    @Test
    fun `staged LARGE row is sent once and cannot duplicate after reopen`() =
        runTest {
            val backing = InMemoryOutboxStore()
            val staging = FakeStaging()
            val repository =
                DocumentUploadRepository(
                    store = DurableStore(backing),
                    staging = staging,
                    connections = Router(),
                    idGenerator = { "doc-1" },
                    clock = { 7L },
                )
            repository.upload(
                bytes = "pdf-bytes".encodeToByteArray(),
                filename = "letter.pdf",
                contentType = "application/pdf",
            )
            assertEquals("queued while offline", 1, backing.pendingCount(OutboxLane.LARGE))

            val sender = CountingSender()
            val body = { item: OutboxItem ->
                item.contentRef?.let(staging.files::get)?.let { LargeDocumentBody.encode(item, it) }
            }

            val firstDrain =
                SyncCoordinator(
                    store = DurableStore(backing),
                    sender = sender,
                    config =
                        SyncCoordinator.Config(
                            largeBody = body,
                            onLargeItemSettled = { item, _ -> item.contentRef?.let(staging::delete) },
                        ),
                )
            firstDrain.drain(now = 1_000L)

            assertEquals("exactly one send", 1, sender.calls)
            assertNull("the row is gone after success", backing.get("doc-1"))

            val secondDrain =
                SyncCoordinator(
                    store = DurableStore(backing),
                    sender = sender,
                    config = SyncCoordinator.Config(largeBody = body),
                )
            secondDrain.drain(now = 2_000L)

            assertEquals("a reopen + drain does not duplicate the upload", 1, sender.calls)
            assertEquals(0, backing.pendingCount(OutboxLane.LARGE))
        }
}
