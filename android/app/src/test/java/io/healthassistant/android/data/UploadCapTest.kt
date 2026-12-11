package io.healthassistant.android.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.shared.data.upload.ConnectionRouter
import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.OutboxLane
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A file over the upload cap is refused locally, before it reaches the queue. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UploadCapTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private class Router : ConnectionRouter {
        override fun activeConnectionId(): String = "conn-a"

        override fun setActive(connectionId: String) = Unit
    }

    private class FakeStaged : StagedFileStore {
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
    fun `the documented cap is 25 MiB`() {
        assertEquals(25L * 1024 * 1024, DocumentUploadQueue.MAX_UPLOAD_BYTES)
    }

    @Test
    fun `a file over the cap is refused before staging or enqueue`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val staged = FakeStaged()
            val queue =
                DocumentUploadQueue(
                    store,
                    staged,
                    Router(),
                    idGenerator = { "doc-1" },
                    uploadCapBytes = 4,
                )
            val picked = File.createTempFile("huge", ".pdf").apply { writeBytes(ByteArray(5)) }

            try {
                val result = queue.enqueueStandalone(Uri.fromFile(picked), context.contentResolver, null)

                assertEquals(DocumentUploadResult.TooLarge, result)
                assertEquals("nothing is staged", 0, staged.files.size)
                assertEquals("nothing is queued", 0, store.pendingCount(OutboxLane.LARGE))
            } finally {
                picked.delete()
            }
        }

    @Test
    fun `a file exactly at the cap is accepted`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val staged = FakeStaged()
            val queue =
                DocumentUploadQueue(
                    store,
                    staged,
                    Router(),
                    idGenerator = { "doc-1" },
                    uploadCapBytes = 4,
                )
            val picked = File.createTempFile("exact", ".pdf").apply { writeBytes(ByteArray(4)) }

            try {
                val result = queue.enqueueStandalone(Uri.fromFile(picked), context.contentResolver, null)

                assertTrue("exactly at the cap is accepted: $result", result is DocumentUploadResult.Queued)
                assertEquals(1, store.pendingCount(OutboxLane.LARGE))
            } finally {
                picked.delete()
            }
        }
}
