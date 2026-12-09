package io.healthassistant.shared.data

import io.healthassistant.bridge.BridgeClient
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Typed reads against the bridge via [BridgeClient.requestText] (no ktor leak). */
object BridgeReads {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    suspend fun listExaminations(client: BridgeClient, limit: Int = 50): List<ExaminationSummary> {
        val text = client.requestText("GET", "/examinations?limit=$limit")
        return json.decodeFromString(
            ReadEnvelope.serializer(ExaminationSummary.serializer()),
            text,
        ).data
    }

    /** One examination's detail (`GET /examinations/{id}`) — a bare object
     *  (NOT the read envelope) carrying the list fields plus `diagnoses` +
     *  `impressions`. */
    suspend fun examinationDetail(
        client: BridgeClient,
        examId: String,
    ): ExaminationSummary = json.decodeFromString(ExaminationSummary.serializer(), client.requestText("GET", "/examinations/$examId"))

    /** Time series for one biomarker (`GET /observations`), newest first as the
     *  bridge returns them. [since]/[until] are ISO-8601; [limit] ≤ 500. */
    suspend fun listObservations(
        client: BridgeClient,
        biomarker: String,
        since: String,
        until: String,
        limit: Int = 200,
    ): List<ObservationPoint> {
        val text =
            client.requestText(
                "GET",
                "/observations?biomarker=$biomarker&since=$since&until=$until&limit=$limit",
            )
        return decodeEnvelope(text, ObservationPoint.serializer())
    }

    /** Latest value per biomarker (`GET /observations/latest`) for the Home
     *  dashboard cards — merged FHIR + telemetry by the bridge. */
    suspend fun listLatestObservations(
        client: BridgeClient,
        limit: Int = 50,
    ): List<ObservationPoint> {
        val text = client.requestText("GET", "/observations/latest?limit=$limit")
        return decodeEnvelope(text, ObservationPoint.serializer())
    }

    /** The patient's biomarker catalog (`GET /biomarkers`) — full list incl.
     *  instance-only lab definitions + telemetry flags + reference ranges. */
    suspend fun listBiomarkers(
        client: BridgeClient,
        limit: Int = 500,
    ): List<BiomarkerSummary> {
        val text = client.requestText("GET", "/biomarkers?limit=$limit")
        return decodeEnvelope(text, BiomarkerSummary.serializer())
    }

    // --- Phase A: documents -------------------------------------------
    //
    //  Bridge ships `GET /examinations/{id}/documents` (enriched with
    //  content_type + file_size + examination_id) and the content paths
    //  `GET /documents/{id}/content` (binary) + `GET /documents/{id}/preview`
    //  (JPEG page render). These wrappers decode the metadata envelope and
    //  surface the bytes primitives the UI renders.

    /** Documents attached to an exam (`GET /examinations/{exam_id}/documents`). */
    suspend fun listDocumentsForExam(
        client: BridgeClient,
        examId: String,
    ): List<DocumentSummary> =
        decodeEnvelope(
            client.requestText("GET", "/examinations/$examId/documents"),
            DocumentSummary.serializer(),
        )

    /** Patient-wide document list (`GET /documents?examination_id=&limit=`). */
    suspend fun listDocuments(
        client: BridgeClient,
        examinationId: String? = null,
        limit: Int = 100,
    ): List<DocumentSummary> {
        val qs = buildList {
            examinationId?.let { add("examination_id=$it") }
            add("limit=$limit")
        }.joinToString("&")
        return decodeEnvelope(
            client.requestText("GET", "/documents?$qs"),
            DocumentSummary.serializer(),
        )
    }

    /** Raw bytes of a document (`GET /documents/{id}/content`) — the file as
     *  uploaded. Use for rendering images inline or handing to a system viewer
     *  via FileProvider. Throws [io.healthassistant.bridge.BridgeException] on
     *  non-2xx (e.g. 404 cross-patient, 410 deleted). */
    suspend fun getDocumentBytes(client: BridgeClient, docId: String): ByteArray =
        client.requestBytes("GET", "/documents/$docId/content")

    /** JPEG preview of a document page (`GET /documents/{id}/preview?page=N`).
     *  For images this is the stored bytes; for PDFs/DICOMs it's a server-side
     *  page render. [page] defaults to 0 (the first page). */
    suspend fun getDocumentPreview(
        client: BridgeClient,
        docId: String,
        page: Int? = null,
    ): ByteArray =
        client.requestBytes(
            "GET",
            "/documents/$docId/preview" + (page?.let { "?page=$it" } ?: ""),
        )

    /** OCR-extracted Markdown text of a document (`GET /documents/{id}/text`),
     *  capped at 512 KiB server-side (`truncated` flags the cut). */
    suspend fun getDocumentText(
        client: BridgeClient,
        docId: String,
    ): DocumentText =
        json.decodeFromString(
            DocumentText.serializer(),
            client.requestText("GET", "/documents/$docId/text"),
        )

    /** Decode helper exposed for tests / other read paths. */
    fun <T> decodeEnvelope(text: String, element: kotlinx.serialization.KSerializer<T>): List<T> =
        json.decodeFromString(ReadEnvelope.serializer(element), text).data
}

/** Metadata for one document attached to an exam — matches the bridge's
 *  `GET /examinations/{id}/documents` item shape (enriched with content_type +
 *  file_size + examination_id in Phase 1 of the cross-repo plan).
 *
 *  JVM-only: [displaySize] uses `String.format`, which has no common stdlib
 *  equivalent yet. A neutral formatter (or `kotlinx-datetime`-style manual
 *  rounding) is required before this DTO can join `commonMain`. */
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
    /** Best-effort MIME-type guess: the explicit content_type, else guess from
     *  the filename extension. Used to pick the renderer (image inline vs PDF
     *  external viewer vs DICOM → WebView). */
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

    /** True for image MIME types — Coil renders these inline. */
    val isImage: Boolean get() = effectiveContentType.startsWith("image/")

    /** True for PDF — handed to the system PDF viewer via FileProvider. */
    val isPdf: Boolean get() = effectiveContentType == "application/pdf"

    /** Human-readable size label ("2.4 MB"), rounded to one decimal for MB/GB
     *  and to the integer for KB. */
    val displaySize: String?
        get() = fileSize?.let { bytes ->
            val kib = 1024.0
            when {
                bytes < kib -> "${bytes} B"
                bytes < kib * kib -> "${(bytes / kib).toInt()} KB"
                bytes < kib * kib * kib -> "%.1f MB".format(bytes / (kib * kib))
                else -> "%.1f GB".format(bytes / (kib * kib * kib))
            }
        }
}
