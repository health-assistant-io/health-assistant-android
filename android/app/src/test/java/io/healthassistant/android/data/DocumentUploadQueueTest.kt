package io.healthassistant.android.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.shared.data.upload.ConnectionRouter
import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.OutboxLane
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Base64

/** BUG-012 — a picked document is staged, queued on the LARGE lane, and turned
 *  into the bridge body only at drain time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DocumentUploadQueueTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private class FakeRouter(
        var current: String = "conn-a",
    ) : ConnectionRouter {
        override fun activeConnectionId(): String = current

        override fun setActive(connectionId: String) {
            current = connectionId
        }
    }

    private class FakeStagedFileStore : StagedFileStore {
        val files = LinkedHashMap<String, ByteArray>()

        override fun write(
            id: String,
            bytes: ByteArray,
        ): String = "fake://$id".also { files[it] = bytes.copyOf() }

        override fun read(contentRef: String): ByteArray? = files[contentRef]

        override fun delete(contentRef: String) {
            files.remove(contentRef)
        }
    }

    @Test
    fun `queued document is staged and builds the expected bridge body`() {
        runBlocking {
            val store = InMemoryOutboxStore()
            val staged = FakeStagedFileStore()
            val queue = DocumentUploadQueue(store, staged, FakeRouter(), idGenerator = { "doc-1" }, clock = { 7L })
            val bytes = "pdf-bytes".encodeToByteArray()
            val picked = File.createTempFile("picked", ".pdf").apply { writeBytes(bytes) }

            val result = queue.enqueue("exam-1", Uri.fromFile(picked), context.contentResolver)

            try {
                assertTrue("enqueue succeeds: $result", result is DocumentUploadResult.Queued)
                val item = store.get("doc-1")!!
                assertEquals(OutboxLane.LARGE, item.lane)
                assertEquals("POST", item.method)
                assertEquals("/examinations/exam-1/documents", item.path)
                assertEquals("conn-a", item.connectionId)
                assertEquals("fake://doc-1", item.contentRef)
                assertArrayEquals(bytes, staged.files["fake://doc-1"])

                val body = LargeDocumentFiles(staged).body(item)!!
                val json = Json.parseToJsonElement(body.decodeToString()).jsonObject
                assertEquals("doc-1", json["id"]!!.jsonPrimitive.content)
                assertEquals("upload.bin", json["filename"]!!.jsonPrimitive.content)
                assertEquals(Base64.getEncoder().encodeToString(bytes), json["data"]!!.jsonPrimitive.content)

                LargeDocumentFiles(staged).delete(item)
                assertNull("the staged file is deleted once the item settles", staged.read("fake://doc-1"))
            } finally {
                picked.delete()
            }
        }
    }

    @Test
    fun `missing staged file resolves to null so the drain dead-letters`() {
        val item =
            OutboxItem(
                id = "doc-1",
                method = "POST",
                path = "/examinations/exam-1/documents",
                lane = OutboxLane.LARGE,
                contentRef = "fake://gone",
            )

        assertNull(LargeDocumentFiles(FakeStagedFileStore()).body(item))
    }
}
