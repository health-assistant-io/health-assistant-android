package io.healthassistant.shared.data

import io.healthassistant.bridge.BridgeClient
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
