package io.healthassistant.shared.data

import io.healthassistant.shared.sync.MutationOutcome
import io.healthassistant.shared.sync.MutationQueue

/**
 * W3.5.2 — document operations through the durable outbox: delete, re-extract,
 * link/unlink an examination and the bridge's metadata correction.
 *
 * - **Delete** is offline-capable. With [offline] the row is queued and the
 *   local byte + cached row are purged immediately via [onPurged], so an offline
 *   delete never leaves a stale document on the device; a second delivery that
 *   answers 404 is an idempotent success (the coordinator settles a 404 DELETE
 *   as synced). A cross-tenant id answers 404 before any side effect.
 * - **Re-extract** is a queued `POST /documents/{id}/extract`.
 * - **Link/unlink/correction** is a `PATCH /documents/{id}` carrying only the
 *   keys the shipped `DocumentUpdate` accepts (`examination_id`,
 *   `include_in_extraction`). Filename/date/type are not part of W3.0.3 and a
 *   payload with them is a 422.
 * - **A patient move is refused** at this boundary: there is no queue path that
 *   carries a `patient_id`, and [moveToPatient] returns a visible rejection.
 */
class DocumentMutations(
    private val queue: MutationQueue,
    private val idGenerator: () -> String = { "document-mutation" },
) {
    /** [onPurged] runs when the delete is queued or accepted, never on a
     *  conflict/refusal — the local copy is only dropped once the delete is
     *  durable or done. */
    suspend fun delete(
        docId: String,
        offline: Boolean = true,
        onPurged: suspend (String) -> Unit = {},
    ): MutationOutcome {
        val outcome = queue.delete("/documents/$docId", queue = offline)
        if (outcome is MutationOutcome.Sent || outcome is MutationOutcome.Queued) onPurged(docId)
        return outcome
    }

    suspend fun reExtract(docId: String): MutationOutcome =
        queue.create("/documents/$docId/extract") { ByteArray(0) }

    suspend fun link(
        docId: String,
        examinationId: String,
    ): MutationOutcome =
        queue.update(
            "/documents/$docId",
            ClinicalRecordBodies.documentMetadataBody(examinationId = examinationId),
            method = "PATCH",
        )

    suspend fun unlink(docId: String): MutationOutcome =
        queue.update(
            "/documents/$docId",
            ClinicalRecordBodies.documentMetadataBody(clearExamination = true),
            method = "PATCH",
        )

    suspend fun setExtractionInclusion(
        docId: String,
        includeInExtraction: Boolean,
    ): MutationOutcome =
        queue.update(
            "/documents/$docId",
            ClinicalRecordBodies.documentMetadataBody(includeInExtraction = includeInExtraction),
            method = "PATCH",
        )

    /** Explicit refusal — the bridge has no patient-move field. */
    suspend fun moveToPatient(
        docId: String,
        patientId: String,
    ): MutationOutcome =
        MutationOutcome.Rejected(
            id = idGenerator(),
            statusCode = 422,
            message = "$PATIENT_MOVE_REFUSED: document $docId cannot be moved to patient $patientId",
        )

    companion object {
        const val PATIENT_MOVE_REFUSED = "patient_move_refused"
    }
}
