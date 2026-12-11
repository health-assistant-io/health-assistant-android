package io.healthassistant.android.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.shared.data.TimelineCacheSnapshot
import io.healthassistant.shared.data.TimelineItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The encrypted timeline snapshot store: a round-trip through the codec seam,
 * ciphertext at rest (the file never holds the plaintext JSON), a per-connection
 * scope, and the clear the disconnect path calls. The production codec wraps
 * [androidx.security.crypto.EncryptedFile]; Robolectric has no AndroidKeyStore,
 * so the seam is a reversible fake that still proves the store never writes
 * the plaintext itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EncryptedTimelineCacheStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Reversible stand-in for the Keystore cipher: marks then reverses the bytes. */
    private class SealingCodec : TimelineFileCodec {
        override fun write(
            file: File,
            bytes: ByteArray,
        ) {
            file.writeBytes(SEAL + bytes.reversedArray())
        }

        override fun read(file: File): ByteArray {
            val raw = file.readBytes()
            if (raw.size < SEAL.size) throw IllegalArgumentException("not sealed")
            val body = raw.copyOfRange(SEAL.size, raw.size)
            return body.reversedArray()
        }

        private companion object {
            val SEAL = "SEALED:".encodeToByteArray()
        }
    }

    private fun snapshot(id: String) =
        TimelineCacheSnapshot(
            filterKey = "|",
            items = listOf(TimelineItem(type = "document", id = id, title = "Letter $id", date = "2026-01-01T00:00:00Z")),
            nextCursor = "c1",
            hasMore = true,
            cachedAtMs = 1_000L,
        )

    private fun store() = EncryptedTimelineCacheStore(context, SealingCodec())

    @Test
    fun `round-trips through the codec, scopes by connection and clears on disconnect`() =
        runBlocking {
            val store = store()
            store.save("connection-a", snapshot("a1"))
            store.save("connection-b", snapshot("b1"))

            val a = store.load("connection-a")!!
            assertEquals("a1", a.items.single().id)
            assertEquals("c1", a.nextCursor)
            assertEquals(
                "b1",
                store
                    .load("connection-b")!!
                    .items
                    .single()
                    .id,
            )

            val file = File(context.filesDir, "${AndroidTimelineCache.DIR}/timeline-connection-a.bin")
            assertTrue(file.isFile)
            val raw = file.readBytes().decodeToString()
            assertFalse("the plaintext id must not be readable at rest", raw.contains("a1"))
            assertFalse("the plaintext title must not be readable at rest", raw.contains("Letter a1"))

            store.clear("connection-a")
            assertNull(store.load("connection-a"))
            assertEquals(
                "the other connection survives",
                "b1",
                store
                    .load("connection-b")!!
                    .items
                    .single()
                    .id,
            )
            assertFalse(file.exists())
        }

    @Test
    fun `a corrupt snapshot reads as no cache instead of crashing`() =
        runBlocking {
            val store = store()
            val dir = File(context.filesDir, AndroidTimelineCache.DIR).apply { mkdirs() }
            File(dir, "timeline-connection-c.bin").writeText("not ciphertext")
            assertNull(store.load("connection-c"))
        }
}
