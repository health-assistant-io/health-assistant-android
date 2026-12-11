package io.healthassistant.android.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.data.cache.FileDocumentByteStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Disconnect must not leave document bytes or viewer copies behind. */
@RunWith(RobolectricTestRunner::class)
class DocumentPurgeTest {
    @Test
    fun `purge clears the byte store and the viewer cache`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = FileDocumentByteStore(context)
        store.write("doc-1", "pdf".encodeToByteArray())

        val viewerDir = File(context.cacheDir, DocumentPurge.VIEWER_DIR).apply { mkdirs() }
        File(viewerDir, "doc-1.pdf").writeText("viewer copy")

        DocumentPurge.purge(context, store)

        assertEquals(0L, store.totalBytes())
        assertFalse("viewer copies are deleted", viewerDir.exists())
    }
}
