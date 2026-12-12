package io.healthassistant.shared.data

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryProvenanceTest {
    private fun payload(vararg sections: SummarySection) = SummaryPayload(sections = sections.toList())

    @Test
    fun `every numeric row names the source record it proves`() {
        val view =
            assembleSummary(
                payload(
                    SummarySection(
                        "results",
                        listOf(
                            SummaryItem(
                                label = "Potassium",
                                value = JsonPrimitive(5.6),
                                unit = "mmol/L",
                                status = "high",
                                range = SummaryRange(JsonPrimitive(3.5), JsonPrimitive(5.1)),
                                date = "2026-11-03",
                                source = SummarySource("observation", "potassium", "2026-11-03"),
                            ),
                        ),
                    ),
                ),
            )

        val numeric = view.sections.flatMap { it.rows }.filter { it.numeric }

        assertTrue(numeric.isNotEmpty())
        numeric.forEach { row ->
            assertNotNull("numeric row ${row.label} has no source id", row.sourceId)
            assertTrue("numeric row ${row.label} cannot open its sheet", row.canOpenSheet)
        }
    }

    @Test
    fun `the sheet keeps the exact range the server used`() {
        val view =
            assembleSummary(
                payload(
                    SummarySection(
                        "results",
                        listOf(
                            SummaryItem(
                                label = "Potassium",
                                value = JsonPrimitive(5.6),
                                unit = "mmol/L",
                                status = "high",
                                range = SummaryRange(JsonPrimitive(3.5), JsonPrimitive(5.1)),
                                date = "2026-11-03",
                                source = SummarySource("observation", "potassium", "2026-11-03"),
                            ),
                        ),
                    ),
                ),
            )

        val row = view.section(SummarySectionKind.RESULTS)!!.rows.single()

        assertEquals(SummaryRangeText("3.5", "5.1"), row.range)
        assertEquals("2026-11-03", row.date)
        assertEquals("observation", row.sourceKind)
    }

    @Test
    fun `an observation opens the biomarker series and an examination opens the visit`() {
        val view =
            assembleSummary(
                payload(
                    SummarySection(
                        "results",
                        listOf(
                            SummaryItem(
                                label = "Potassium",
                                value = JsonPrimitive(5.6),
                                unit = "mmol/L",
                                status = "high",
                                range = SummaryRange(JsonPrimitive(3.5), JsonPrimitive(5.1)),
                                source = SummarySource("observation", "potassium"),
                            ),
                        ),
                    ),
                    SummarySection(
                        "visits",
                        listOf(
                            SummaryItem(
                                label = "Endocrinology follow-up",
                                date = "2026-11-03",
                                source = SummarySource("examination", "exam-1"),
                            ),
                        ),
                    ),
                ),
            )

        assertEquals(
            SummaryDestination.Biomarker("potassium"),
            view.section(SummarySectionKind.RESULTS)!!.rows.single().destination,
        )
        assertEquals(
            SummaryDestination.Examination("exam-1"),
            view.section(SummarySectionKind.VISITS)!!.rows.single().destination,
        )
    }

    @Test
    fun `a source kind with no app route keeps its provenance and loses the chevron`() {
        val view =
            assembleSummary(
                payload(
                    SummarySection(
                        "conditions",
                        listOf(
                            SummaryItem(
                                label = "Type 2 diabetes",
                                since = "2021-03-01",
                                source = SummarySource("future_record_kind", "x1", "2026-11-03"),
                            ),
                        ),
                    ),
                ),
            )

        val row = view.section(SummarySectionKind.CONDITIONS)!!.rows.single()

        assertEquals("future_record_kind", row.sourceKind)
        assertEquals(SummaryDestination.None, row.destination)
        assertFalse("an unknown source kind must not offer a chevron", row.tappable)
    }

    @Test
    fun `a document source routes to its parent examination when the server supplies one`() {
        val view =
            assembleSummary(
                payload(
                    SummarySection(
                        "changes",
                        listOf(
                            SummaryItem(
                                label = "Lab report",
                                verb = "new_document",
                                source = SummarySource("document", "doc-1", examId = "exam-9"),
                            ),
                        ),
                    ),
                ),
            )

        assertEquals(
            SummaryDestination.Examination("exam-9"),
            view.section(SummarySectionKind.CHANGES)!!.rows.single().destination,
        )
    }
}
