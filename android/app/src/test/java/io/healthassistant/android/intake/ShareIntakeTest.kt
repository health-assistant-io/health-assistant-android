package io.healthassistant.android.intake

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.data.DocumentUploadQueue
import io.healthassistant.android.data.StagedFileStore
import io.healthassistant.shared.data.upload.ConnectionRouter
import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.OutboxLane
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShareIntakeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private class FakeRouter(
        var current: String? = "conn-a",
    ) : ConnectionRouter {
        override fun activeConnectionId(): String? = current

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

    private fun tempFile(
        bytes: ByteArray,
        suffix: String,
    ): File = File.createTempFile("share", suffix).apply { writeBytes(bytes) }

    private fun queue(
        store: InMemoryOutboxStore,
        staged: FakeStagedFileStore,
        router: FakeRouter = FakeRouter(),
    ) = DocumentUploadQueue(store, staged, router, idGenerator = { "doc-1" }, clock = { 7L })

    @Test
    fun `a shared pdf is staged for the active patient`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val staged = FakeStagedFileStore()
            val file = tempFile("%PDF-1.7\nreceipt bytes".toByteArray(), ".pdf")

            // The declared type is deliberately wrong: the bytes decide.
            val results =
                DocumentIntake(queue(store, staged))
                    .enqueue(listOf(SharedFile(Uri.fromFile(file), "text/plain")), context.contentResolver)

            try {
                assertTrue("queued: $results", results.single() is IntakeResult.Queued)
                val item = store.get("doc-1")!!
                assertEquals("conn-a", item.connectionId)
                assertEquals(OutboxLane.LARGE, item.lane)
                assertEquals("/documents", item.path)
                assertArrayEquals(file.readBytes(), staged.files[item.contentRef!!])
            } finally {
                file.delete()
            }
        }

    @Test
    fun `a file whose bytes are not pdf or image is refused without staging`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val staged = FakeStagedFileStore()
            val file = tempFile("just some text, not a document".toByteArray(), ".pdf")

            val results =
                DocumentIntake(queue(store, staged))
                    .enqueue(listOf(SharedFile(Uri.fromFile(file), "application/pdf")), context.contentResolver)

            try {
                assertEquals(IntakeResult.UnsupportedType, results.single())
                assertNull(store.get("doc-1"))
                assertTrue(staged.files.isEmpty())
            } finally {
                file.delete()
            }
        }

    @Test
    fun `an oversized share is refused before staging`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val staged = FakeStagedFileStore()
            val file = tempFile(("%PDF-1.7\n" + "x".repeat(64)).toByteArray(), ".pdf")

            val results =
                DocumentIntake(queue(store, staged), maxBytes = 16)
                    .enqueue(listOf(SharedFile(Uri.fromFile(file), "application/pdf")), context.contentResolver)

            try {
                assertEquals(IntakeResult.TooLarge, results.single())
                assertNull(store.get("doc-1"))
                assertTrue("nothing may be staged over the cap", staged.files.isEmpty())
            } finally {
                file.delete()
            }
        }
}
