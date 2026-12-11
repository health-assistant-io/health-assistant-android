package io.healthassistant.shared.data.upload

import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.LargeDocumentBody
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.OutboxLane
import io.healthassistant.shared.sync.OutboxStatus
import io.healthassistant.shared.sync.OutboxStore
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncCoordinator
import io.healthassistant.shared.sync.SyncSender
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentUploadTest {
    private val bytes = "pdf-bytes".encodeToByteArray()

    private class FakeRouter(
        var current: String = "conn-a",
        private val events: MutableList<String>? = null,
    ) : ConnectionRouter {
        override fun activeConnectionId(): String = current

        override fun setActive(connectionId: String) {
            events?.add("active:$connectionId")
            current = connectionId
        }
    }

    private class FakeStaging(
        private val events: MutableList<String>? = null,
    ) : UploadStaging {
        val files = LinkedHashMap<String, ByteArray>()

        override fun write(
            id: String,
            bytes: ByteArray,
        ): String {
            events?.add("stage")
            files["stage://$id"] = bytes.copyOf()
            return "stage://$id"
        }

        override fun delete(contentRef: String) {
            files.remove(contentRef)
        }
    }

    private class RecordingStore(
        private val delegate: OutboxStore = InMemoryOutboxStore(),
        private val events: MutableList<String>? = null,
    ) : OutboxStore by delegate {
        override suspend fun enqueue(item: OutboxItem) {
            events?.add("enqueue")
            delegate.enqueue(item)
        }
    }

    private fun repository(
        store: OutboxStore,
        staging: UploadStaging,
        router: ConnectionRouter,
        cap: Long = MAX_DOCUMENT_UPLOAD_BYTES,
    ) = DocumentUploadRepository(
        store = store,
        staging = staging,
        connections = router,
        idGenerator = { "doc-1" },
        clock = { 7L },
        capBytes = cap,
    )

    @Test
    fun `standalone upload queues on the LARGE lane for the active patient`() =
        runTest {
            val store = InMemoryOutboxStore()
            val staging = FakeStaging()
            val outcome =
                repository(store, staging, FakeRouter()).upload(
                    bytes = bytes,
                    filename = "letter.pdf",
                    contentType = "application/pdf",
                )

            assertTrue(outcome is DocumentUploadOutcome.Queued)
            val item = store.get("doc-1")!!
            assertEquals(OutboxLane.LARGE, item.lane)
            assertEquals("POST", item.method)
            assertEquals("/documents", item.path)
            assertEquals("conn-a", item.connectionId)
            assertEquals("stage://doc-1", item.contentRef)
            assertArrayEquals(bytes, staging.files["stage://doc-1"])

            val body = LargeDocumentBody.encode(item, staging.files["stage://doc-1"]!!)
            val json = Json.parseToJsonElement(body.decodeToString()).jsonObject
            assertEquals("doc-1", json["id"]!!.jsonPrimitive.content)
            assertEquals("letter.pdf", json["filename"]!!.jsonPrimitive.content)
            assertEquals("application/pdf", json["content_type"]!!.jsonPrimitive.content)
        }

    @Test
    fun `choosing another patient activates it before the enqueue`() =
        runTest {
            val events = mutableListOf<String>()
            val store = RecordingStore(events = events)
            val staging = FakeStaging(events)
            val router = FakeRouter(current = "conn-a", events = events)

            repository(store, staging, router).upload(
                bytes = bytes,
                filename = "letter.pdf",
                contentType = "application/pdf",
                targetConnectionId = "conn-b",
            )

            assertEquals(listOf("active:conn-b", "stage", "enqueue"), events)
            assertEquals("conn-b", store.get("doc-1")!!.connectionId)
        }

    @Test
    fun `a file over 25 MiB is refused before staging or enqueue`() =
        runTest {
            val events = mutableListOf<String>()
            val store = RecordingStore(events = events)
            val staging = FakeStaging(events)
            val outcome =
                repository(store, staging, FakeRouter()).upload(
                    bytes = ByteArray((MAX_DOCUMENT_UPLOAD_BYTES + 1).toInt()),
                    filename = "huge.pdf",
                    contentType = "application/pdf",
                )

            assertEquals(DocumentUploadOutcome.TooLarge, outcome)
            assertTrue(events.isEmpty())
            assertTrue(staging.files.isEmpty())
            assertNull(store.get("doc-1"))
        }

    @Test
    fun `a forged tiny declared size cannot bypass the cap`() =
        runTest {
            val outcome =
                repository(InMemoryOutboxStore(), FakeStaging(), FakeRouter(), cap = 4).upload(
                    bytes = "123456".encodeToByteArray(),
                    filename = "lie.pdf",
                    contentType = "application/pdf",
                    declaredSize = 2,
                )

            assertEquals(DocumentUploadOutcome.TooLarge, outcome)
        }

    @Test
    fun `cancelling drops the row and its staged bytes`() =
        runTest {
            val store = InMemoryOutboxStore()
            val staging = FakeStaging()
            val repo = repository(store, staging, FakeRouter())
            repo.upload(bytes = bytes, filename = "letter.pdf", contentType = "application/pdf")

            repo.cancel("doc-1")

            assertNull(store.get("doc-1"))
            assertNull(staging.files["stage://doc-1"])
        }

    @Test
    fun `another connection cannot cancel the upload`() =
        runTest {
            val store = InMemoryOutboxStore()
            val staging = FakeStaging()
            val repo = repository(store, staging, FakeRouter())
            repo.upload(bytes = bytes, filename = "letter.pdf", contentType = "application/pdf")

            repo.cancel("doc-1", connectionId = "conn-b")

            assertEquals("the row survives a foreign cancel", "conn-a", store.get("doc-1")?.connectionId)
            assertTrue("the staged bytes survive a foreign cancel", staging.files.containsKey("stage://doc-1"))

            repo.cancel("doc-1", connectionId = "conn-a")
            assertNull(store.get("doc-1"))
        }

    @Test
    fun `a server 413 dead-letters instead of retrying forever`() =
        runTest {
            val store = InMemoryOutboxStore()
            val staging = FakeStaging()
            repository(store, staging, FakeRouter()).upload(
                bytes = bytes,
                filename = "huge.pdf",
                contentType = "application/pdf",
            )
            val sender =
                object : SyncSender {
                    var calls = 0

                    override suspend fun send(
                        method: String,
                        path: String,
                        body: ByteArray,
                    ): SendResult {
                        calls++
                        return SendResult.Permanent(413, "payload_too_large")
                    }
                }
            val coordinator =
                SyncCoordinator(
                    store = store,
                    sender = sender,
                    config =
                        SyncCoordinator.Config(
                            largeBody = { item ->
                                item.contentRef?.let(staging.files::get)?.let { LargeDocumentBody.encode(item, it) }
                            },
                            onLargeItemSettled = { item, _ ->
                                item.contentRef?.let(staging::delete)
                            },
                        ),
                )

            coordinator.drain(now = 1_000L)
            coordinator.drain(now = 2_000L)

            val item = store.get("doc-1")!!
            assertEquals(OutboxStatus.DEAD_LETTER, item.status)
            assertEquals("permanent (413): payload_too_large", item.deadReason)
            assertEquals("a 413 is permanent, so it is attempted once", 1, sender.calls)
        }
}
