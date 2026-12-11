package io.healthassistant.android.intake

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShareIntentParseTest {
    private fun uri(path: String): Uri = Uri.parse("content://share/$path")

    @Test
    fun `a single send exposes its stream and declared type`() {
        val attachment = uri("one")
        val intent =
            Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, attachment)
            }

        val files = ShareIntentParse.parse(intent)

        assertEquals(1, files.size)
        assertEquals(attachment, files.single().uri)
        assertEquals("application/pdf", files.single().declaredMimeType)
    }

    @Test
    fun `send multiple exposes every stream`() {
        val first = uri("one")
        val second = uri("two")
        val intent =
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(first, second))
            }

        val files = ShareIntentParse.parse(intent)

        assertEquals(listOf(first, second), files.map { it.uri })
    }

    @Test
    fun `clip data is used when no stream extra is present`() {
        val attachment = uri("clip")
        val intent =
            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                clipData =
                    android.content.ClipData.newRawUri(
                        "attachment",
                        attachment,
                    )
            }

        val files = ShareIntentParse.parse(intent)

        assertEquals(attachment, files.single().uri)
    }

    @Test
    fun `a non-share intent exposes nothing`() {
        val intent = Intent(Intent.ACTION_VIEW).apply { data = uri("view") }

        assertTrue(ShareIntentParse.parse(intent).isEmpty())
    }
}
