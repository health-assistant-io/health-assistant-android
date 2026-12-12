package io.healthassistant.android.ui

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import io.healthassistant.shared.data.shareableCode
import java.io.File

/**
 * The two share intents. Neither ever carries the other half: the link intent
 * is the URL alone and the code intent is the digits alone. No subject and no
 * pre-filled message, so the app never composes PHI into a body.
 */
object ShareIntents {
    fun link(url: String): Intent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }

    fun code(digits: String): Intent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, shareableCode(digits))
        }

    /** A server-rendered PDF as a file stream — no text, no subject. */
    fun pdf(
        context: Context,
        file: File,
    ): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
