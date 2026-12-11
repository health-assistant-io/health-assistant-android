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
    fun `a shared pdf is staged for the chosen patient, not the active one`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val staged = FakeStagedFileStore()
            val router = FakeRouter("conn-a")
            val file = tempFile("%PDF-1.7\nbody".toByteArray(), ".pdf")

            val results =
                DocumentIntake(queue(store, staged, router))
                    .enqueue(
                        listOf(SharedFile(Uri.fromFile(file), "application/pdf")),
                        context.contentResolver,
                        targetConnectionId = "conn-b",
                    )

            try {
                assertTrue("queued: $results", results.single() is IntakeResult.Queued)
                assertEquals("conn-b", store.get("doc-1")!!.connectionId)
                assertEquals("the chosen patient becomes active for the queue", "conn-b", router.current)
            } finally {
                file.delete()
            }
        }

    @Test
    fun `an oversized share stops reading at the cap plus one buffer`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val staged = FakeStagedFileStore()
            val payload = ByteArray((16 + 8192) * 3)
            "%PDF-".encodeToByteArray().copyInto(payload)
            val counting = CountingInputStream(payload.inputStream())

            val results =
                DocumentIntake(
                    queue(store, staged),
                    maxBytes = 16,
                    openStream = { _, _ -> counting },
                ).enqueue(
                    listOf(SharedFile(Uri.parse("content://share/big"), "application/pdf")),
                    context.contentResolver,
                )

            assertEquals(IntakeResult.TooLarge, results.single())
            assertTrue(
                "read ${counting.bytesRead} bytes; the cap must stop at one buffer",
                counting.bytesRead <= 16 + 8192,
            )
            assertNull(store.get("doc-1"))
            assertTrue("nothing may be staged over the cap", staged.files.isEmpty())
        }

    private class CountingInputStream(
        private val delegate: java.io.InputStream,
    ) : java.io.InputStream() {
        var bytesRead = 0
            private set

        override fun read(): Int {
            val value = delegate.read()
            if (value >= 0) bytesRead++
            return value
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            val count = delegate.read(buffer, offset, length)
            if (count > 0) bytesRead += count
            return count
        }
    }
}
