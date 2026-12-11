package io.healthassistant.shared.data

import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationOutcome
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncCoordinator
import io.healthassistant.shared.sync.SyncSender
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W3.5.1 — the durable record edit surface. Every body builder is asserted on
 * both keys **and wire values** against the core `main` enums; online-only
 * routes (occurrence append, doctor create) never persist a retry, offline
 * edits/deletes queue and drain, and a duplicate client UUID resolves to one
 * row and clears the pending item.
 */
class OfflineCrudOutboxTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun obj(bytes: ByteArray): JsonObject = json.decodeFromString(JsonObject.serializer(), bytes.decodeToString())

    private class RecordingSender(
        var result: SendResult = SendResult.Success(),
    ) : SyncSender {
        val calls = mutableListOf<Triple<String, String, ByteArray>>()

        override suspend fun send(
            method: String,
            path: String,
            body: ByteArray,
        ): SendResult {
            calls += Triple(method, path, body)
            return result
        }
    }

    /** A stand-in server that keys rows by the body `id` and answers 200 on a
     *  duplicate — exactly the bridge's `external_id` dedup. */
    private class DedupServer : SyncSender {
        val ids = mutableSetOf<String>()

        override suspend fun send(
            method: String,
            path: String,
            body: ByteArray,
        ): SendResult {
            val id =
                Json
                    .parseToJsonElement(body.decodeToString())
                    .jsonObject["id"]
                    ?.jsonPrimitive
                    ?.content
            if (id != null) ids += id
            return SendResult.Success()
        }
    }

    @Test
    fun `every body pins the bridge keys and the core enum spellings`() {
        val exam = obj(ClinicalRecordBodies.examinationUpdateBody("follow up", "2026-12-11"))
        assertEquals(setOf("notes", "examination_date"), exam.keys)
        assertEquals("2026-12-11", exam["examination_date"]?.jsonPrimitive?.content)
        assertFalse("the update field is examination_date, not date", exam.containsKey("date"))

        assertEquals(setOf("dosage"), obj(ClinicalRecordBodies.medicationDoseUpdateBody("20 mg")).keys)
        assertEquals("STOPPED", obj(ClinicalRecordBodies.medicationStopBody())["status"]?.jsonPrimitive?.content)

        val allergy = obj(ClinicalRecordBodies.allergyUpdateBody("Latex", "high", "resolved"))
        assertEquals(setOf("code", "criticality", "clinical_status"), allergy.keys)
        assertEquals("HIGH", allergy["criticality"]?.jsonPrimitive?.content)
        assertEquals("RESOLVED", allergy["clinical_status"]?.jsonPrimitive?.content)

        val vaccine = obj(ClinicalRecordBodies.vaccineCreateBody("Flu", "2026-11-01", "v1"))
        assertEquals(setOf("id", "vaccine_code", "administered_at", "status"), vaccine.keys)
        assertEquals("completed", vaccine["status"]?.jsonPrimitive?.content)
        assertEquals("Flu", (vaccine["vaccine_code"] as JsonObject)["text"]?.jsonPrimitive?.content)
        assertEquals("completed", obj(ClinicalRecordBodies.vaccineUpdateBody(status = "COMPLETED"))["status"]?.jsonPrimitive?.content)

        val occurrence = obj(ClinicalRecordBodies.clinicalEventOccurrenceBody("2026-12-11T09:00:00Z", "flare"))
        assertEquals(setOf("occurred_at", "title"), occurrence.keys)

        val event = obj(ClinicalRecordBodies.clinicalEventUpdateBody(title = "flare", status = "resolved"))
        assertEquals(setOf("title", "status"), event.keys)
        assertEquals("RESOLVED", event["status"]?.jsonPrimitive?.content)

        val createdEvent = obj(ClinicalRecordBodies.clinicalEventCreateBody("flare", id = "c1"))
        assertEquals(setOf("id", "title", "status"), createdEvent.keys)
        assertEquals("ACTIVE", createdEvent["status"]?.jsonPrimitive?.content)

        val doctor = obj(ClinicalRecordBodies.doctorCreateBody("Dr A", "cardiology", id = "d1"))
        assertEquals(setOf("id", "name", "specialty"), doctor.keys)
        assertEquals("Dr A", doctor["name"]?.jsonPrimitive?.content)

        val doc = obj(ClinicalRecordBodies.documentMetadataBody(examinationId = "e1", includeInExtraction = true))
        assertEquals(setOf("examination_id", "include_in_extraction"), doc.keys)
    }

    @Test
    fun `an offline edit and delete for every queued family drains later`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val transient = RecordingSender(SendResult.Transient(503))
            val edits = RecordEdits(MutationQueue(store, transient, idGenerator = idGen(), clock = { 0L }))

            assertTrue(edits.editExamination("e1", "note", null) is MutationOutcome.Queued)
            assertTrue(edits.editMedicationDose("m1", "5 mg") is MutationOutcome.Queued)
            assertTrue(edits.stopMedication("m1") is MutationOutcome.Queued)
            assertTrue(edits.editAllergy("a1", clinicalStatus = "RESOLVED") is MutationOutcome.Queued)
            assertTrue(edits.editVaccine("v1", status = "COMPLETED") is MutationOutcome.Queued)
            assertTrue(edits.editClinicalEvent("c1", status = "RESOLVED") is MutationOutcome.Queued)
            assertTrue(edits.createClinicalEvent("flare") is MutationOutcome.Queued)
            assertTrue(edits.createVaccine("Flu") is MutationOutcome.Queued)
            assertTrue(edits.deleteVaccine("v2", offline = true) is MutationOutcome.Queued)
            assertTrue(edits.deleteClinicalEvent("c2", offline = true) is MutationOutcome.Queued)
            assertTrue(edits.deleteDoctor("d2", offline = true) is MutationOutcome.Queued)

            val synced = RecordingSender(SendResult.Success())
            val result = SyncCoordinator(store, synced).drain(now = 0L)

            assertEquals(11, result.synced)
            assertEquals(0, store.pendingCount())
            assertTrue(synced.calls.map { it.second }.contains("/examinations/e1"))
            assertTrue(synced.calls.map { it.second }.contains("/vaccines"))
            assertTrue(synced.calls.map { it.first }.contains("DELETE"))
        }

    @Test
    fun `an occurrence append is online-only and never queues a retry`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val edits = RecordEdits(MutationQueue(store, sender, idGenerator = idGen(), clock = { 0L }))

            val outcome = edits.logOccurrence("c1", "2026-12-11T09:00:00Z", severity = "mild")

            assertTrue(outcome is MutationOutcome.RetryLater)
            assertEquals(0, store.pendingCount())
            assertEquals("POST", sender.calls.single().first)
            assertEquals("/clinical-events/c1/occurrences", sender.calls.single().second)
            val body = obj(sender.calls.single().third)
            assertEquals(setOf("occurred_at", "severity"), body.keys)
            assertEquals("mild", body["severity"]?.jsonPrimitive?.content)
        }

    @Test
    fun `a doctor create is online-only so a lost response cannot duplicate`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val edits = RecordEdits(MutationQueue(store, sender, idGenerator = idGen(), clock = { 0L }))

            val outcome = edits.createDoctor("Dr A", "cardiology")

            assertTrue(outcome is MutationOutcome.RetryLater)
            assertEquals("nothing is persisted for a non-idempotent create", 0, store.pendingCount())
            assertEquals("POST", sender.calls.single().first)
            assertEquals("/doctors", sender.calls.single().second)
        }

    @Test
    fun `a duplicate client_uuid returns 200, clears pending and never duplicates`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val server = DedupServer()
            val queue = MutationQueue(store, server, idGenerator = { "client-dup" }, clock = { 0L })

            queue.create("/medications") { id -> ClinicalRecordBodies.medicationCreateBody("Aspirin", null, id) }
            SyncCoordinator(store, server).drain(now = 0L)
            assertEquals(1, server.ids.size)
            assertNull(store.get("client-dup"))

            // The same outbox id is re-delivered (e.g. an unacknowledged send):
            // the server answers 200 with the existing row and the pending item clears.
            queue.create("/medications") { id -> ClinicalRecordBodies.medicationCreateBody("Aspirin", null, id) }
            SyncCoordinator(store, server).drain(now = 0L)

            assertEquals("still exactly one server row", 1, server.ids.size)
            assertNull("the replayed pending item is cleared", store.get("client-dup"))
        }

    @Test
    fun `the exam-edit probe hides the route on any 404 and shows it on a live one`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Permanent(404, "feature_disabled"))
            val edits = RecordEdits(MutationQueue(store, sender, idGenerator = idGen(), clock = { 0L }))

            assertEquals(ExamEditState.DISABLED, edits.probeExamEdit())
            assertEquals("PUT", sender.calls.single().first)
            assertEquals("/examinations/exam-edit-probe", sender.calls.single().second)
            assertTrue("the probe is never persisted", store.pendingCount() == 0)

            sender.result = SendResult.Permanent(400, "No updatable fields supplied.")
            assertEquals(ExamEditState.AVAILABLE, edits.probeExamEdit())

            sender.result = SendResult.Permanent(404, "not found")
            assertEquals("an absent route also hides the edit", ExamEditState.DISABLED, edits.probeExamEdit())
        }

    private fun idGen(): () -> String {
        var next = 0
        return { "id-${next++}" }
    }
}
