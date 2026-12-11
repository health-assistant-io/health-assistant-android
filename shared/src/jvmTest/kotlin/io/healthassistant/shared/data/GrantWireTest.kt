package io.healthassistant.shared.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the local grants wire DTO to the server shape: an unexpected rename
 * must fail here instead of rendering empty rows. Keys come from the bridge
 * provider's `_read_envelope` + `_grant_summary`.
 */
class GrantWireTest {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    @Test
    fun grant_row_keys_are_pinned_to_the_server_shape() {
        val row =
            GrantWire(
                id = "g1",
                granteeLabel = "Dr. Anna",
                granteeUserId = "u1",
                granteeDoctorId = "d1",
                permission = "read",
                source = "patient",
                status = "active",
                grantedAt = "2026-01-01T00:00:00Z",
                expiresAt = "2026-06-01T00:00:00Z",
            )

        assertEquals(
            setOf(
                "id",
                "grantee_label",
                "grantee_user_id",
                "grantee_doctor_id",
                "permission",
                "source",
                "status",
                "granted_at",
                "expires_at",
            ),
            wireKeys(GrantWire.serializer(), row),
        )
    }

    @Test
    fun envelope_keys_are_pinned_to_the_server_shape() {
        val envelope = GrantsEnvelope(data = listOf(GrantWire(id = "g1")))

        assertEquals(setOf("data", "cursor", "cached_at"), wireKeys(GrantsEnvelope.serializer(), envelope))
    }

    @Test
    fun decodes_the_provider_envelope() {
        val body =
            """{"data":[{"id":"g1","grantee_label":"Dr. Anna","grantee_user_id":null,""" +
                """"grantee_doctor_id":null,"permission":"read","source":"patient","status":"active",""" +
                """"granted_at":"2026-01-01T00:00:00Z","expires_at":null}],""" +
                """"cursor":null,"cached_at":"2026-01-01T00:00:00Z"}"""

        val envelope = json.decodeFromString(GrantsEnvelope.serializer(), body)

        assertEquals("Dr. Anna", envelope.data.single().granteeLabel)
        assertEquals("read", envelope.data.single().permission)
        assertEquals(null, envelope.data.single().expiresAt)
    }

    private fun <T> wireKeys(
        serializer: KSerializer<T>,
        value: T,
    ): Set<String> = Json.parseToJsonElement(json.encodeToString(serializer, value)).jsonObject.keys
}
