package io.healthassistant.shared.data

import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationOutcome
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncCoordinator
import io.healthassistant.shared.sync.SyncSender
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W3.5.2 — document operations through the outbox: link/unlink and the
 * supported metadata correction (PATCH), re-extract, an offline delete that
 * purges the local byte + row immediately, an idempotent second delete (404),
 * a cross-tenant 404 that is a refusal, and a refused patient move.
 */
class DocumentMutationTest {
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

    private fun queue(
        store: InMemoryOutboxStore,
        sender: SyncSender,
    ) = MutationQueue(store, sender, idGenerator = idGen(), clock = { 0L })

    @Test
    fun `link and unlink are PATCHes with only the accepted keys`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender()
            val docs = DocumentMutations(queue(store, sender))

            assertTrue(docs.link("d1", "e9") is MutationOutcome.Sent)
            assertEquals("PATCH", sender.calls.single().first)
            assertEquals("/documents/d1", sender.calls.single().second)
            val link = obj(sender.calls.single().third)
            assertEquals(setOf("examination_id"), link.keys)
            assertEquals("e9", link["examination_id"]?.let { (it as kotlinx.serialization.json.JsonPrimitive).content })

            assertTrue(docs.unlink("d1") is MutationOutcome.Sent)
            val unlink = obj(sender.calls.last().third)
            assertEquals(setOf("examination_id"), unlink.keys)
            assertTrue("an explicit null detaches the examination", unlink["examination_id"] is JsonNull)
        }

    @Test
    fun `a metadata correction never carries a patient or filename`() {
        val body = obj(ClinicalRecordBodies.documentMetadataBody(examinationId = "e1", includeInExtraction = true))
        assertEquals(setOf("examination_id", "include_in_extraction"), body.keys)
        assertFalse(body.containsKey("patient_id"))
        assertFalse(body.containsKey("filename"))
        assertFalse(body.containsKey("date"))
    }

    @Test
    fun `a patient move is refused and never queued`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender()
            val docs = DocumentMutations(queue(store, sender))

            val outcome = docs.moveToPatient("d1", "patient-2") as MutationOutcome.Rejected

            assertEquals(422, outcome.statusCode)
            assertTrue(outcome.message!!.contains(DocumentMutations.PATIENT_MOVE_REFUSED))
            assertTrue("nothing is queued for a move", store.snapshot().isEmpty())
            assertTrue(sender.calls.isEmpty())
        }

    @Test
    fun `a second delete answering 404 is an idempotent success`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Success())
            val purged = mutableListOf<String>()
            val docs = DocumentMutations(queue(store, sender))

            assertTrue(docs.delete("d1", offline = false) { purged += it } is MutationOutcome.Sent)
            sender.result = SendResult.Permanent(404, "already gone")

            val second = docs.delete("d1", offline = false) { purged += it }

            assertTrue("404 on a delete is success, not a refusal", second is MutationOutcome.Sent)
            assertEquals(listOf("d1", "d1"), purged)
        }

    @Test
    fun `a cross-tenant metadata correction 404 is a refusal`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Permanent(404, "not found"))
            val docs = DocumentMutations(queue(store, sender))

            val outcome = docs.setExtractionInclusion("d1", true)

            assertTrue(outcome is MutationOutcome.Rejected)
            assertEquals(404, (outcome as MutationOutcome.Rejected).statusCode)
            assertTrue(sender.calls.single().first == "PATCH")
        }

    @Test
    fun `an offline delete purges the local byte and row immediately`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Permanent(404, "already gone"))
            val purged = mutableListOf<String>()
            val docs = DocumentMutations(queue(store, sender))

            val queued = docs.delete("d1", offline = true) { purged += it } as MutationOutcome.Queued

            assertEquals("the local copy is gone before the drain", listOf("d1"), purged)
            val item = store.get(queued.mutation.id)!!
            assertEquals("DELETE", item.method)
            assertEquals("/documents/d1", item.path)

            val drained = SyncCoordinator(store, sender).drain(now = 0L)

            assertEquals("a queued DELETE that answers 404 settles as success", 1, drained.synced)
            assertNull(store.get(queued.mutation.id))
        }

    @Test
    fun `re-extract is queued as a POST`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val sender = RecordingSender()
            val docs = DocumentMutations(queue(store, sender))

            val queued = docs.reExtract("d1") as MutationOutcome.Queued
            val item = store.get(queued.mutation.id)!!
            assertEquals("POST", item.method)
            assertEquals("/documents/d1/extract", item.path)
            assertTrue(sender.calls.isEmpty())
        }

    @Test
    fun `an offline link queues and drains its PATCH`() =
        runBlocking {
            val store = InMemoryOutboxStore()
            val transient = RecordingSender(SendResult.Transient(503))
            val docs = DocumentMutations(queue(store, transient))

            assertTrue(docs.link("d1", "e9") is MutationOutcome.Queued)

            val synced = RecordingSender()
            SyncCoordinator(store, synced).drain(now = 0L)

            assertEquals("PATCH", synced.calls.single().first)
            assertEquals("/documents/d1", synced.calls.single().second)
            assertEquals(0, store.pendingCount())
        }

    private fun idGen(): () -> String {
        var next = 0
        return { "doc-id-${next++}" }
    }
}
