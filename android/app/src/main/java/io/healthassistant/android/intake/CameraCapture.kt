package io.healthassistant.android.intake

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import io.healthassistant.android.data.DocumentUploader
import java.io.File
import java.util.UUID

/**
 * Camera capture entry: the photo is written as a temporary plaintext file,
 * read through the same [DocumentIntake] validation/staging path, and deleted
 * in every outcome. A cancelled capture deletes the file explicitly.
 */
class CameraCapture(
    private val uploader: DocumentUploader,
) {
    suspend fun capture(
        file: File,
        uri: Uri,
        resolver: android.content.ContentResolver,
        targetConnectionId: String?,
    ): IntakeResult? =
        try {
            DocumentIntake(uploader)
                .enqueue(listOf(SharedFile(uri, "image/jpeg")), resolver, targetConnectionId)
                .singleOrNull()
        } finally {
            discard(file)
        }

    companion object {
        fun newPhoto(context: Context): File {
            val dir = File(context.cacheDir, "documents").apply { mkdirs() }
            return File(dir, "capture-${UUID.randomUUID()}.jpg")
        }

        fun uri(
            context: Context,
            file: File,
        ): Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

        fun discard(file: File?) {
            file?.delete()
        }
    }
}
