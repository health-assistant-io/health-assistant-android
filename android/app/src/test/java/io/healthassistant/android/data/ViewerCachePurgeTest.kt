package io.healthassistant.android.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Decrypted viewer copies are transient: TTL plus the background/lock purge. */
@RunWith(RobolectricTestRunner::class)
class ViewerCachePurgeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `copies older than the TTL are dropped and fresh copies survive`() {
        val now = 1_000_000L
        val expired = DocumentOpener.cacheBytes(context, "old", "old".encodeToByteArray(), "old.pdf")
        val fresh = DocumentOpener.cacheBytes(context, "new", "new".encodeToByteArray(), "new.pdf")
        expired.setLastModified(now - DocumentOpener.VIEWER_TTL_MS - 1)
        fresh.setLastModified(now)

        DocumentOpener.purgeExpired(context, nowMs = now)

        assertFalse("an old viewer copy is gone", expired.exists())
        assertTrue("a fresh viewer copy survives", fresh.exists())
    }

    @Test
    fun `same filename for two documents gets distinct keyed copies and a prefix purge`() {
        val a = DocumentOpener.cacheBytes(context, "doc-a", "a".encodeToByteArray(), "scan.pdf")
        val b = DocumentOpener.cacheBytes(context, "doc-b", "b".encodeToByteArray(), "scan.pdf")
        assertNotEquals("same filename must not collide", a.name, b.name)

        DocumentOpener.purgeDocumentCopies(context, "doc-a")

        assertFalse(a.exists())
        assertTrue("the other document's copy survives", b.exists())
    }

    @Test
    fun `the lock and background purge drops every copy`() {
        val a = DocumentOpener.cacheBytes(context, "a", "a".encodeToByteArray(), "a.pdf")
        val b = DocumentOpener.cacheBytes(context, "b", "b".encodeToByteArray(), "b.pdf")

        DocumentOpener.purgeViewerCopies(context)

        assertFalse(a.exists())
        assertFalse(b.exists())
        assertFalse("the viewer cache directory is empty", File(context.cacheDir, "documents").listFiles().orEmpty().any { it.isFile })
    }
}
