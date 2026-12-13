package io.healthassistant.shared.onboarding

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionCredentialTest {
    private val credential =
        ConnectionCredential(
            baseUrl = "http://192.168.1.10:8000",
            integrationId = "123e4567-e89b-42d3-a456-426614174000",
            apiSecret = "0123456789abcdef",
        )
    private val json = Json { encodeDefaults = true }

    @Test
    fun `allowCleartext defaults to false`() {
        assertFalse(credential.allowCleartext)
        assertFalse(ConnectionCredential("https://ha.example.com", "id").allowCleartext)
    }

    @Test
    fun `changing the server address drops the cleartext exception`() {
        val consented = credential.copy(allowCleartext = true)

        assertTrue(consented.withBaseUrl("http://192.168.1.10:8000").allowCleartext)
        assertFalse(consented.withBaseUrl("http://192.168.1.20:8000").allowCleartext)
        assertFalse(consented.withBaseUrl("https://ha.example.com").allowCleartext)
    }

    @Test
    fun `round-trips the cleartext flag`() {
        val encoded = json.encodeToString(ConnectionCredential.serializer(), credential.copy(allowCleartext = true))
        val decoded = json.decodeFromString(ConnectionCredential.serializer(), encoded)

        assertEquals(credential.copy(allowCleartext = true), decoded)
    }

    @Test
    fun `credentials saved before the flag existed decode as strict`() {
        val legacy =
            """{"baseUrl":"https://ha.example.com","integrationId":"123e4567-e89b-42d3-a456-426614174000"}"""
        val decoded = json.decodeFromString(ConnectionCredential.serializer(), legacy)

        assertFalse(decoded.allowCleartext)
    }
}
