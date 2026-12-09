package io.healthassistant.shared.sync

import io.healthassistant.bridge.ClientRecord
import io.healthassistant.bridge.SyncPayload
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

/** C1: the persisted outbox is `SyncPayload` JSON with ISO-8601 `String`
 *  timestamps. Pin the wire form so the platform split cannot reshape it. */
class SyncPayloadGoldenTest {
    private val json = Json { encodeDefaults = false }

    @Test
    fun `SyncPayload round-trips with ISO timestamps unchanged`() {
        val payload =
            SyncPayload(
                clientVersion = "0.1",
                sourceSystem = "android-app",
                records =
                    listOf(
                        ClientRecord(
                            type = "quantitative",
                            code = "8867-4",
                            codingSystem = "loinc",
                            name = "Heart Rate",
                            value = 72.0,
                            unit = "bpm",
                            timestamp = "2026-08-12T08:00:00Z",
                        ),
                    ),
            )

        val encoded = json.encodeToString(SyncPayload.serializer(), payload)
        assertEquals(
            """{"client_version":"0.1","source_system":"android-app","records":[""" +
                """{"type":"quantitative","code":"8867-4","coding_system":"loinc","name":"Heart Rate","value":72.0,"unit":"bpm","timestamp":"2026-08-12T08:00:00Z"}]}""",
            encoded,
        )
        assertEquals(payload, json.decodeFromString(SyncPayload.serializer(), encoded))
    }
}
