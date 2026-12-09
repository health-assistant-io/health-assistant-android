package io.healthassistant.android.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.OutboxLane
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Base64

/** BUG-012 — a picked document is copied into durable storage, queued on the
 *  LARGE lane, and turned into the bridge body only at drain time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DocumentUploadQueueTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `queued document lives in filesDir and builds the expected bridge body`() {
        runBlocking {
            val store = InMemoryOutboxStore()
            val queue = DocumentUploadQueue(context, store, idGenerator = { "doc-1" }, clock = { 7L })
            val bytes = "pdf-bytes".encodeToByteArray()
            val picked = File.createTempFile("picked", ".pdf").apply { writeBytes(bytes) }

            val result = queue.enqueue("exam-1", Uri.fromFile(picked), context.contentResolver)

            try {
                assertTrue("enqueue succeeds: $result", result is DocumentUploadResult.Queued)
                val item = store.get("doc-1")!!
                assertEquals(OutboxLane.LARGE, item.lane)
                assertEquals("POST", item.method)
                assertEquals("/examinations/exam-1/documents", item.path)
                assertTrue("the file is under filesDir", item.contentRef!!.startsWith(context.filesDir.absolutePath))
                assertFalse("the file is not in the cache dir", item.contentRef!!.startsWith(context.cacheDir.absolutePath))
                assertTrue("the durable file exists", File(item.contentRef!!).isFile)

                val body = LargeDocumentFiles.body(item)!!
                val json = Json.parseToJsonElement(body.decodeToString()).jsonObject
                assertEquals("doc-1", json["id"]!!.jsonPrimitive.content)
                assertEquals("upload.bin", json["filename"]!!.jsonPrimitive.content)
                assertEquals(Base64.getEncoder().encodeToString(bytes), json["data"]!!.jsonPrimitive.content)

                LargeDocumentFiles.delete(item)
                assertFalse("the durable file is deleted once the item settles", File(item.contentRef!!).exists())
            } finally {
                picked.delete()
            }
        }
    }

    @Test
    fun `missing durable file resolves to null so the drain dead-letters`() {
        val item =
            io.healthassistant.shared.sync.OutboxItem(
                id = "doc-1",
                method = "POST",
                path = "/examinations/exam-1/documents",
                lane = OutboxLane.LARGE,
                contentRef = File(context.filesDir, "ha_uploads/gone.pdf").absolutePath,
            )

        assertNull(LargeDocumentFiles.body(item))
    }
}
