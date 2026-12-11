package io.healthassistant.android.intake

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.data.DocumentUploadQueue
import io.healthassistant.android.data.StagedFileStore
import io.healthassistant.shared.data.upload.ConnectionRouter
import io.healthassistant.shared.sync.InMemoryOutboxStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CameraCaptureTest {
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

    private fun queue(
        store: InMemoryOutboxStore,
        staged: FakeStagedFileStore,
    ) = DocumentUploadQueue(store, staged, FakeRouter(), idGenerator = { "doc-1" }, clock = { 7L })

    private fun tempPhoto(bytes: ByteArray): File = File.createTempFile("capture", ".jpg").apply { writeBytes(bytes) }

    @Test
    fun `a staged capture deletes the plaintext temporary file`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val staged = FakeStagedFileStore()
            val file = tempPhoto(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10))

            val result =
                CameraCapture(queue(store, staged))
                    .capture(file, Uri.fromFile(file), context.contentResolver, "conn-b")

            assertTrue("queued: $result", result is IntakeResult.Queued)
            assertEquals("conn-b", store.get("doc-1")!!.connectionId)
            assertFalse("the plaintext capture is deleted after staging", file.exists())
        }

    @Test
    fun `a refused capture also deletes the plaintext temporary file`() =
        runBlocking {
            val file = tempPhoto("not an image".toByteArray())

            val result =
                CameraCapture(queue(InMemoryOutboxStore(), FakeStagedFileStore()))
                    .capture(file, Uri.fromFile(file), context.contentResolver, null)

            assertEquals(IntakeResult.UnsupportedType, result)
            assertFalse("a rejected capture leaves no plaintext behind", file.exists())
        }

    @Test
    fun `a cancelled capture deletes the temporary file`() {
        val file = tempPhoto(ByteArray(0))

        CameraCapture.discard(file)

        assertFalse(file.exists())
    }
}
