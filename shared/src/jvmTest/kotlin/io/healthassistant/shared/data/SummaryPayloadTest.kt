package io.healthassistant.shared.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryPayloadTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun `a payload carrying a narrative renders nothing`() {
        val payload =
            json.decodeFromString(
                SummaryPayload.serializer(),
                """
                {
                  "patient": {"display_name": "Maria"},
                  "since": "2026-11-12",
                  "generated_at": "2026-12-12T09:14:00Z",
                  "narrative": "Your health is improving. This is AI-written text.",
                  "ai_summary": "AI summary that must never render.",
                  "sections": [
                    {
                      "kind": "conditions",
                      "items": [
                        {
                          "label": "Type 2 diabetes",
                          "since": "2021-03-01",
                          "source": {"kind": "condition", "id": "c1", "date": "2026-11-03"}
                        }
                      ]
                    }
                  ]
                }
                """.trimIndent(),
            )

        val view = assembleSummary(payload)

        assertEquals("Maria", view.patientName)
        assertFalse(view.toString().contains("AI-written"))
        assertFalse(view.toString().contains("AI summary"))
        assertTrue(view.sections.flatMap { it.rows }.none { it.label.contains("AI") })
    }

    @Test
    fun `wire keys are pinned and the request body carries no URL query`() {
        val payload =
            json.decodeFromString(
                SummaryPayload.serializer(),
                """
                {
                  "patient": {"display_name": "Maria"},
                  "generated_at": "2026-12-12T09:14:00Z",
                  "counts": {"unchecked_results": 3},
                  "diff_unavailable": true,
                  "sections": [{"kind": "changes", "items": []}]
                }
                """.trimIndent(),
            )

        assertEquals("2026-12-12T09:14:00Z", payload.generatedAt)
        assertEquals(3, payload.counts?.uncheckedResults)
        assertTrue(payload.diffUnavailable)

        val body = summaryRequest("2026-11-12", "en-GB")
        assertEquals("2026-11-12", body["since"]?.jsonPrimitive?.content)
        assertEquals("en-GB", body["locale"]?.jsonPrimitive?.content)
        assertFalse(body.toString().contains("?"))
    }
}
