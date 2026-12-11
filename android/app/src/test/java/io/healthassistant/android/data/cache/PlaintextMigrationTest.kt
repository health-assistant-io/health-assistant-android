package io.healthassistant.android.data.cache

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A legacy plaintext `ha_docs` file is re-encrypted on first open. */
@RunWith(RobolectricTestRunner::class)
class PlaintextMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `first read migrates a plaintext file and leaves only ciphertext`() {
        val store = FileDocumentByteStore(context, SealedDocumentFileCodec())
        val legacyBytes = "legacy-plaintext-PHI".encodeToByteArray()
        store.fileFor("legacy").apply {
            parentFile?.mkdirs()
            writeBytes(legacyBytes)
        }

        assertArrayEquals(legacyBytes, store.read("legacy"))
        assertArrayEquals("a second read uses the encrypted copy", legacyBytes, store.read("legacy"))
        val raw = store.fileFor("legacy").readBytes().decodeToString()
        assertFalse(raw.contains("legacy-plaintext-PHI"))
        assertTrue(raw.startsWith("SEALED:"))
    }
}
