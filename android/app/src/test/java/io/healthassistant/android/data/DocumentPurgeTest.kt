package io.healthassistant.android.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.data.cache.FileDocumentByteStore
import io.healthassistant.android.data.cache.PlainDocumentFileCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Disconnect must purge only the removed connection's bytes and viewer copies. */
@RunWith(RobolectricTestRunner::class)
class DocumentPurgeTest {
    @Test
    fun `disconnecting B leaves A's documents intact and removes B's`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = FileDocumentByteStore(context, PlainDocumentFileCodec())
        store.write("doc-a", "a-pdf".encodeToByteArray())
        store.write("doc-b", "b-pdf".encodeToByteArray())

        val viewerDir = File(context.cacheDir, DocumentPurge.VIEWER_DIR).apply { mkdirs() }
        val aViewer = File(viewerDir, "a.pdf").apply { writeText("a viewer copy") }
        val bViewer = File(viewerDir, "b.pdf").apply { writeText("b viewer copy") }

        DocumentPurge.purge(context, store, listOf(DocumentPurge.Target("doc-b", "b.pdf")))

        assertArrayEquals("A's bytes survive B's disconnect", "a-pdf".encodeToByteArray(), store.read("doc-a"))
        assertNull("B's bytes are gone", store.read("doc-b"))
        assertTrue("A's viewer copy survives", aViewer.exists())
        assertFalse("B's viewer copy is deleted", bViewer.exists())
    }
}
