package io.healthassistant.android.data.cache

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** `ha_docs` bytes are ciphertext at rest and round-trip through the store. */
@RunWith(RobolectricTestRunner::class)
class DocumentByteStoreEncryptionTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `round-trips and never writes the plaintext to disk`() {
        val store = FileDocumentByteStore(context, SealedDocumentFileCodec())
        val bytes = "PDF-PHI-marker".encodeToByteArray()

        store.write("doc-1", bytes)

        assertArrayEquals(bytes, store.read("doc-1"))
        val raw = store.fileFor("doc-1").readBytes().decodeToString()
        assertFalse("the plaintext must not be readable at rest", raw.contains("PDF-PHI-marker"))
        assertTrue("the file is sealed", raw.startsWith("SEALED:"))
    }

    @Test
    fun `a transient decrypt failure is fail-closed and never re-encrypts ciphertext`() {
        val store = FileDocumentByteStore(context, SealedDocumentFileCodec())
        val corrupted = "not-valid-ciphertext".encodeToByteArray()
        store.fileFor("broken").apply {
            parentFile?.mkdirs()
            writeBytes(corrupted)
        }

        assertNull(store.read("broken"))
        assertArrayEquals(
            "ciphertext is left untouched for a later retry",
            corrupted,
            store.fileFor("broken").readBytes(),
        )
    }
}
