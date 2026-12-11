package io.healthassistant.shared.data

import io.healthassistant.shared.sync.MutationOutcome
import io.healthassistant.shared.sync.MutationQueue

/**
 * W3.5.1 — the create/edit/delete surface for the clinical-record families,
 * all routed through the one durable [MutationQueue] (never a second queue).
 *
 * Semantics inherited from the queue:
 * - **Creates** are client-wins and always queued; the client UUID is both the
 *   outbox id and the server `id`/`external_id`, so a duplicate delivery
 *   returns the existing row (200) and the coordinator clears the pending item
 *   without a second row.
 * - **Edits** are server-wins and attempted immediately; a transient failure is
 *   queued, a 409/412 is a [MutationOutcome.Conflict], anything else permanent is
 *   dead-lettered with its status/reason.
 * - **Deletes** are online-only by default; [offline] queues one and a 404 is
 *   treated as an idempotent success (already gone).
 *
 * Clinical-event occurrences are append rows with no server dedup key, so the
 * outbox UUID is carried in the body for traceability and the row is enqueued
 * once (a crash between send and settle can still duplicate — the server owns
 * that residual).
 */
class RecordEdits(private val queue: MutationQueue) {
    // --- examinations -----------------------------------------------------

    suspend fun editExamination(
        id: String,
        notes: String?,
        date: String?,
    ): MutationOutcome =
        queue.update("/examinations/$id", ClinicalRecordBodies.examinationUpdateBody(notes, date))

    suspend fun deleteExamination(
        id: String,
        offline: Boolean = false,
    ): MutationOutcome = queue.delete("/examinations/$id", queue = offline)

    // --- medications ------------------------------------------------------

    suspend fun editMedicationDose(
        id: String,
        dosage: String?,
    ): MutationOutcome =
        queue.update("/medications/$id", ClinicalRecordBodies.medicationDoseUpdateBody(dosage))

    suspend fun stopMedication(id: String): MutationOutcome =
        queue.update("/medications/$id", ClinicalRecordBodies.medicationStopBody())

    suspend fun deleteMedication(
        id: String,
        offline: Boolean = false,
    ): MutationOutcome = queue.delete("/medications/$id", queue = offline)

    // --- allergies --------------------------------------------------------

    suspend fun editAllergy(
        id: String,
        name: String? = null,
        criticality: String? = null,
        clinicalStatus: String? = null,
    ): MutationOutcome =
        queue.update("/allergies/$id", ClinicalRecordBodies.allergyUpdateBody(name, criticality, clinicalStatus))

    suspend fun deleteAllergy(
        id: String,
        offline: Boolean = false,
    ): MutationOutcome = queue.delete("/allergies/$id", queue = offline)

    // --- vaccines ---------------------------------------------------------

    suspend fun createVaccine(
        name: String,
        administeredAt: String? = null,
    ): MutationOutcome =
        queue.create("/vaccines") { id -> ClinicalRecordBodies.vaccineCreateBody(name, administeredAt, id) }

    suspend fun editVaccine(
        id: String,
        name: String? = null,
        status: String? = null,
        administeredAt: String? = null,
        note: String? = null,
    ): MutationOutcome =
        queue.update("/vaccines/$id", ClinicalRecordBodies.vaccineUpdateBody(name, status, administeredAt, note))

    suspend fun deleteVaccine(
        id: String,
        offline: Boolean = false,
    ): MutationOutcome = queue.delete("/vaccines/$id", queue = offline)

    // --- clinical events --------------------------------------------------

    suspend fun editClinicalEvent(
        id: String,
        title: String? = null,
        description: String? = null,
        status: String? = null,
        resolvedDate: String? = null,
    ): MutationOutcome =
        queue.update(
            "/clinical-events/$id",
            ClinicalRecordBodies.clinicalEventUpdateBody(title, description, status, resolvedDate),
        )

    suspend fun logOccurrence(
        eventId: String,
        occurredAt: String,
        title: String? = null,
        severity: String? = null,
        intensity: Int? = null,
        notes: String? = null,
    ): MutationOutcome =
        queue.create("/clinical-events/$eventId/occurrences") { id ->
            ClinicalRecordBodies.clinicalEventOccurrenceBody(
                occurredAt = occurredAt,
                title = title,
                severity = severity,
                intensity = intensity,
                notes = notes,
                clientUuid = id,
            )
        }

    suspend fun deleteClinicalEvent(
        id: String,
        offline: Boolean = false,
    ): MutationOutcome = queue.delete("/clinical-events/$id", queue = offline)

    // --- doctors ----------------------------------------------------------

    suspend fun createDoctor(
        name: String,
        specialty: String? = null,
        phone: String? = null,
        email: String? = null,
    ): MutationOutcome =
        queue.create("/doctors") { id -> ClinicalRecordBodies.doctorCreateBody(name, specialty, phone, email, id) }

    suspend fun editDoctor(
        id: String,
        name: String? = null,
        specialty: String? = null,
        phone: String? = null,
        email: String? = null,
        officeDetails: String? = null,
    ): MutationOutcome =
        queue.update("/doctors/$id", ClinicalRecordBodies.doctorUpdateBody(name, specialty, phone, email, officeDetails))

    suspend fun deleteDoctor(
        id: String,
        offline: Boolean = false,
    ): MutationOutcome = queue.delete("/doctors/$id", queue = offline)
}
