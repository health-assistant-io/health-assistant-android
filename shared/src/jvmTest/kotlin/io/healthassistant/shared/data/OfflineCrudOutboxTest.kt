package io.healthassistant.shared.data

import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationOutcome
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.OutboxStatus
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
 * W3.5.1 — every clinical-record family creates/edits/deletes through the one
 * durable outbox, offline edits queue and drain, a duplicate `client_uuid`
 * resolves to one row and clears the pending item, a foreign-patient write is
 * dead-lettered instead of using the active connection, and the exam edit is
 * recognised as disabled when the bridge flag is off.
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
    fun `every edit body pins the exact bridge wire keys`() {
        assertEquals(
            setOf("notes", "examination_date"),
            obj(ClinicalRecordBodies.examinationUpdateBody("follow up", "2026-12-11")).keys,
        )
        assertEquals(setOf("dosage"), obj(ClinicalRecordBodies.medicationDoseUpdateBody("20 mg")).keys)
        assertEquals("STOPPED", obj(ClinicalRecordBodies.medicationStopBody())["status"]?.jsonPrimitive?.content)
        assertEquals(
            setOf("code", "criticality", "clinical_status"),
            obj(ClinicalRecordBodies.allergyUpdateBody("Latex", "high", "resolved")).keys,
        )
        assertEquals(
            setOf("id", "vaccine_code", "administered_at", "status"),
            obj(ClinicalRecordBodies.vaccineCreateBody("Flu", "2026-11-01", "v1")).keys,
        )
        assertEquals(
            setOf("occurred_at", "title", "client_uuid"),
            obj(ClinicalRecordBodies.clinicalEventOccurrenceBody("2026-12-11T09:00:00Z", "flare", clientUuid = "o1")).keys,
        )
        assertEquals(
            setOf("title", "status"),
            obj(ClinicalRecordBodies.clinicalEventUpdateBody(title = "flare", status = "resolved")).keys,
        )
        assertEquals(
            setOf("id", "name", "specialty"),
            obj(ClinicalRecordBodies.doctorCreateBody("Dr A", "cardiology", id = "d1")).keys,
        )
        assertEquals(
            setOf("name", "phone"),
            obj(ClinicalRecordBodies.doctorUpdateBody(name = "Dr B", phone = "555")).keys,
        )
        assertEquals(
            setOf("examination_id", "include_in_extraction"),
            obj(ClinicalRecordBodies.documentMetadataBody(examinationId = "e1", includeInExtraction = true)).keys,
        )
    }

    @Test
    fun `an offline edit and delete for every family queue and drain`() =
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
            assertTrue(edits.logOccurrence("c1", "2026-12-11T09:00:00Z") is MutationOutcome.Queued)
            assertTrue(edits.createDoctor("Dr A") is MutationOutcome.Queued)
            assertTrue(edits.editDoctor("d1", phone = "555") is MutationOutcome.Queued)
            assertTrue(edits.deleteVaccine("v2", offline = true) is MutationOutcome.Queued)
            assertTrue(edits.deleteClinicalEvent("c2", offline = true) is MutationOutcome.Queued)
            assertTrue(edits.deleteDoctor("d2", offline = true) is MutationOutcome.Queued)

            val synced = RecordingSender(SendResult.Success())
            val result = SyncCoordinator(store, synced).drain(now = 0L)

            assertEquals(12, result.synced)
            assertEquals(0, store.pendingCount())
            assertTrue(synced.calls.map { it.second }.contains("/examinations/e1"))
            assertTrue(synced.calls.map { it.second }.contains("/clinical-events/c1/occurrences"))
            assertTrue(synced.calls.map { it.first }.contains("DELETE"))
        }

    @Test
    fun `each family edit uses the right HTTP method`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender()
            val edits = RecordEdits(MutationQueue(store, sender, idGenerator = idGen(), clock = { 0L }))

            edits.editExamination("e1", "note", null)
            edits.editDoctor("d1", name = "Dr B")
            edits.logOccurrence("c1", "2026-12-11T09:00:00Z")
            edits.deleteAllergy("a1")

            assertEquals("creates stay queued for the drain", listOf("PUT", "PUT", "DELETE"), sender.calls.map { it.first })
            assertEquals(
                listOf("/examinations/e1", "/doctors/d1", "/allergies/a1"),
                sender.calls.map { it.second },
            )
            assertEquals(1, store.pendingCount())
        }

    @Test
    fun `a duplicate client_uuid returns 200, clears pending and never duplicates`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val server = DedupServer()
            val queue = MutationQueue(store, server, idGenerator = { "client-dup" }, clock = { 0L })
            // The row already exists on the server from an earlier, unacknowledged delivery.
            server.ids += "client-dup"
            queue.create("/medications") { id -> ClinicalRecordBodies.medicationCreateBody("Aspirin", null, id) }

            SyncCoordinator(store, server).drain(now = 0L)

            assertEquals("the duplicate answers 200 and settles the outbox row", 1, server.ids.size)
            assertNull(store.get("client-dup"))

            queue.create("/medications") { id -> ClinicalRecordBodies.medicationCreateBody("Aspirin", null, id) }
            SyncCoordinator(store, server).drain(now = 0L)

            assertEquals("still exactly one server row", 1, server.ids.size)
            assertNull("the replayed pending item is cleared", store.get("client-dup"))
        }

    @Test
    fun `a foreign-patient write dead-letters and never uses the active connection`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val active = RecordingSender()
            store.enqueue(
                OutboxItem(
                    id = "foreign-1",
                    method = "PUT",
                    path = "/medications/m1",
                    payload = ClinicalRecordBodies.medicationDoseUpdateBody("5 mg"),
                    connectionId = "conn-b",
                ),
            )
            val coordinator =
                SyncCoordinator(
                    store,
                    active,
                    SyncCoordinator.Config(
                        senderForItem = { item ->
                            if (item.connectionId == "conn-a") {
                                active
                            } else {
                                SyncSender { _, _, _ -> SendResult.Permanent(null, "connection_gone") }
                            }
                        },
                    ),
                )

            coordinator.drain(now = 0L)

            assertTrue("the active patient's client is never used", active.calls.isEmpty())
            val dead = store.get("foreign-1")!!
            assertEquals(OutboxStatus.DEAD_LETTER, dead.status)
            assertTrue(dead.deadReason!!.contains("connection_gone"))
        }

    @Test
    fun `a write for another known connection is sent with its own sender`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val active = RecordingSender()
            val other = RecordingSender()
            store.enqueue(
                OutboxItem(
                    id = "b-1",
                    method = "PUT",
                    path = "/allergies/a1",
                    payload = ClinicalRecordBodies.allergyUpdateBody(null, null, "RESOLVED"),
                    connectionId = "conn-b",
                ),
            )
            val coordinator =
                SyncCoordinator(
                    store,
                    active,
                    SyncCoordinator.Config(
                        senderForItem = { item -> if (item.connectionId == "conn-b") other else active },
                    ),
                )

            coordinator.drain(now = 0L)

            assertTrue(active.calls.isEmpty())
            assertEquals(1, other.calls.size)
            assertNull(store.get("b-1"))
        }

    @Test
    fun `exam edit is disabled when the bridge returns feature_disabled`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Permanent(404, "feature_disabled"))
            val edits = RecordEdits(MutationQueue(store, sender, idGenerator = idGen(), clock = { 0L }))

            val outcome = edits.editExamination("e1", "follow up", null)

            assertTrue(outcome is MutationOutcome.Rejected)
            assertEquals(ExamEditState.DISABLED, ExamEdit.stateOf(outcome))
            assertEquals("PUT", sender.calls.single().first)
            assertEquals("/examinations/e1", sender.calls.single().second)
            val body = sender.calls.single().third.decodeToString()
            assertTrue(body.contains("\"notes\":\"follow up\""))
            assertFalse("the bridge update field is examination_date, not date", body.contains("\"date\":"))

            sender.result = SendResult.Permanent(404, "not found")
            val normal = edits.editExamination("e2", "note", null)
            assertEquals(ExamEditState.AVAILABLE, ExamEdit.stateOf(normal))
        }

    private fun idGen(): () -> String {
        var next = 0
        return { "id-${next++}" }
    }
}
