package io.healthassistant.shared.doses

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Instant

/**
 * Contract guard for the locally-owned `POST /dose-events` body (the published
 * bridge-models artifact has no dose types). The server schema uses snake_case
 * and `extra="forbid"`, so the keys and the status spelling must be exact.
 */
class DoseEventWireTest {
    private val at = Instant.parse("2026-12-10T09:00:00Z")
    private val scheduled = Instant.parse("2026-12-10T09:00:00Z")

    private fun request(
        action: DoseAction,
        note: String? = null,
    ) = DoseActionRequest(
        medicationId = "med-1",
        scheduledAt = scheduled,
        action = action,
        at = at,
        note = note,
    )

    private fun keys(bytes: ByteArray): Set<String> =
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject.keys

    private fun status(bytes: ByteArray): String =
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject["status"]!!.jsonPrimitive.content

    @Test
    fun `taken body has exactly the contract keys and spelling`() {
        val body = DoseEventBodies.create("client-1", request(DoseAction.TAKEN))

        assertEquals(setOf("medication_id", "scheduled_at", "status", "taken_at", "client_uuid"), keys(body))
        assertEquals("taken", status(body))
    }

    @Test
    fun `skipped body has exactly the contract keys and spelling`() {
        val body = DoseEventBodies.create("client-2", request(DoseAction.SKIPPED))

        assertEquals(setOf("medication_id", "scheduled_at", "status", "skipped_at", "client_uuid"), keys(body))
        assertEquals("skipped", status(body))
    }

    @Test
    fun `snoozed body has exactly the contract keys and spelling`() {
        val body = DoseEventBodies.create("client-3", request(DoseAction.SNOOZED))

        assertEquals(setOf("medication_id", "scheduled_at", "status", "snoozed_until", "client_uuid"), keys(body))
        assertEquals("snoozed", status(body))
    }

    @Test
    fun `note is the only extra key and is not sent when blank`() {
        val withNote = DoseEventBodies.create("client-4", request(DoseAction.TAKEN, note = "  with water  "))
        assertEquals("note", keys(withNote).single { it == "note" })

        val blank = DoseEventBodies.create("client-5", request(DoseAction.TAKEN, note = "   "))
        assertEquals("blank notes are omitted", false, "note" in keys(blank))
    }

    @Test
    fun `the body decodes back into the local wire type`() {
        val body = DoseEventBodies.create("client-6", request(DoseAction.SNOOZED))
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString(DoseEventCreateRequest.serializer(), body.decodeToString())

        assertEquals("client-6", decoded.clientUuid)
        assertEquals(DoseEventStatus.SNOOZED, decoded.status)
        assertEquals(at.toString(), decoded.scheduledAt)
    }
}
