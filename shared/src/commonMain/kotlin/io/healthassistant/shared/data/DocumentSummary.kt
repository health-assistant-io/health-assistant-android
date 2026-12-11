package io.healthassistant.shared.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Metadata for one bridge document (`GET /documents`, `GET /documents/{id}`,
 * `GET /examinations/{id}/documents`). Unified DTO for the exam list, the
 * patient-wide hub and `/changes` deltas.
 */
@Serializable
data class DocumentSummary(
    val id: String,
    val filename: String? = null,
    val status: String? = null,
    val progress: Double? = null,
    @SerialName("external_id") val externalId: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("content_type") val contentType: String? = null,
    @SerialName("file_size") val fileSize: Long? = null,
    @SerialName("examination_id") val examinationId: String? = null,
) {
    /** Best-effort MIME-type guess: the explicit content_type, else the filename. */
    val effectiveContentType: String
        get() {
            contentType?.let { return it }
            val ext = filename?.substringAfterLast('.', missingDelimiterValue = "")?.lowercase()
            return when (ext) {
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "bmp" -> "image/bmp"
                "pdf" -> "application/pdf"
                "txt" -> "text/plain"
                "html", "htm" -> "text/html"
                else -> "application/octet-stream"
            }
        }

    val isImage: Boolean get() = effectiveContentType.startsWith("image/")

    val isPdf: Boolean get() = effectiveContentType == "application/pdf"

    /** Human-readable size label ("2.4 MB"), one decimal for MB/GB. The
     *  formatter is manual so this DTO stays in `commonMain`. */
    val displaySize: String?
        get() = fileSize?.let { bytes ->
            val kib = 1024.0
            when {
                bytes < kib -> "$bytes B"
                bytes < kib * kib -> "${(bytes / kib).toInt()} KB"
                bytes < kib * kib * kib -> "${oneDecimal(bytes / (kib * kib))} MB"
                else -> "${oneDecimal(bytes / (kib * kib * kib))} GB"
            }
        }

    private fun oneDecimal(value: Double): String {
        val scaled = kotlin.math.round(value * 10).toLong()
        return "${scaled / 10}.${kotlin.math.abs(scaled % 10)}"
    }
}
