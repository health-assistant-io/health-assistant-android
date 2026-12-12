package io.healthassistant.android.ui

import android.content.ClipboardManager
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ShareClipboardTest {
    private val context = RuntimeEnvironment.getApplication()
    private val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    @Before
    fun clear() {
        clipboard.clearPrimaryClip()
    }

    @Test
    fun `copies are sensitive and cleared only while ours`() {
        ShareClipboard.copySensitive(context, "Code", "482913")

        assertTrue(ShareClipboard.isSensitive(clipboard.primaryClipDescription!!))
        assertEquals("482913", ShareClipboard.currentText(context))

        val guard = ShareClipboard.Guard()
        guard.remember("482913")
        guard.clearIfOurs(context)

        assertNull(ShareClipboard.currentText(context))
    }

    @Test
    fun `a later user copy is not destroyed`() {
        ShareClipboard.copySensitive(context, "Code", "482913")
        val guard = ShareClipboard.Guard()
        guard.remember("482913")
        ShareClipboard.copySensitive(context, "Note", "my own note")

        guard.clearIfOurs(context)

        assertEquals("my own note", ShareClipboard.currentText(context))
    }
}
