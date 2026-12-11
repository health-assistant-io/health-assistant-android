package io.healthassistant.android.intake

import android.content.Intent
import android.net.Uri

/** One file offered by a share sheet, with the sender's declared MIME type. */
data class SharedFile(
    val uri: Uri,
    val declaredMimeType: String?,
)

/**
 * Reads `ACTION_SEND` / `ACTION_SEND_MULTIPLE` intents into [SharedFile]s.
 *
 * The sender's declared MIME type is only a hint: the bytes are sniffed before
 * anything is staged, so a renamed or mislabelled file is refused rather than
 * trusted.
 */
object ShareIntentParse {
    @Suppress("DEPRECATION")
    fun parse(intent: Intent?): List<SharedFile> {
        if (intent == null) return emptyList()
        val action = intent.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return emptyList()

        val files = linkedMapOf<String, SharedFile>()
        if (action == Intent.ACTION_SEND_MULTIPLE) {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.forEach { uri ->
                add(files, SharedFile(uri, intent.type))
            }
        } else {
            intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { uri ->
                add(files, SharedFile(uri, intent.type))
            }
        }
        intent.clipData?.let { clip ->
            for (index in 0 until clip.itemCount) {
                val item = clip.getItemAt(index)
                add(files, SharedFile(item.uri, intent.type ?: clip.description.getMimeType(0)))
            }
        }
        return files.values.toList()
    }

    private fun add(
        files: MutableMap<String, SharedFile>,
        file: SharedFile,
    ) {
        files.putIfAbsent(file.uri.toString(), file)
    }
}
