package io.healthassistant.android.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle

/** Sensitive clipboard writes for the link and the code, with a guarded clear. */
object ShareClipboard {
    const val SENSITIVE_EXTRA: String = "android.content.extra.IS_SENSITIVE"

    fun copySensitive(
        context: Context,
        label: String,
        text: String,
    ) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, text)
        clip.description.extras = PersistableBundle().apply { putBoolean(SENSITIVE_EXTRA, true) }
        clipboard.setPrimaryClip(clip)
    }

    fun currentText(context: Context): String? {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).text?.toString()
    }

    fun isSensitive(description: ClipDescription): Boolean = description.extras?.getBoolean(SENSITIVE_EXTRA) == true

    /** Remembers the last value we put on the clipboard and clears only that. */
    class Guard {
        private var ours: String? = null

        fun remember(text: String) {
            ours = text
        }

        fun clearIfOurs(context: Context) {
            val expected = ours ?: return
            ours = null
            if (currentText(context) == expected) {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.clearPrimaryClip()
            }
        }
    }
}
