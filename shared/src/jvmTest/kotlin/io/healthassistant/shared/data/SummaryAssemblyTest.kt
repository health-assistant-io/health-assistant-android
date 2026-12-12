package io.healthassistant.shared.data

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryAssemblyTest {
    private fun section(kind: SummarySectionKind, vararg items: SummaryItem) = SummarySection(kind.wire, items.toList())

    private fun source(kind: String, id: String? = "source-1", examId: String? = null) =
        SummarySource(kind = kind, id = id, date = "2026-11-03", examId = examId)

    @Test
    fun `fixed section order even when the server omits or reorders sections`() {
        val payload =
            SummaryPayload(
                sections =
                    listOf(
                        section(SummarySectionKind.VISITS, SummaryItem(label = "Visit", source = source("visit", "e1"))),
                        section(SummarySectionKind.ALLERGIES),
                        section(SummarySectionKind.CHANGES),
                    ),
            )

        val view = assembleSummary(payload)

        assertEquals(
            listOf(
                SummarySectionKind.CHANGES,
                SummarySectionKind.CONDITIONS,
                SummarySectionKind.MEDICATIONS,
                SummarySectionKind.ALLERGIES,
                SummarySectionKind.VACCINES,
                SummarySectionKind.RESULTS,
                SummarySectionKind.VISITS,
            ),
            view.sections.map { it.kind },
        )
    }

    @Test
    fun `a medication with no dose says nothing rather than zero milligrams`() {
        val payload =
            SummaryPayload(
                sections =
                    listOf(
                        section(
                            SummarySectionKind.MEDICATIONS,
                            SummaryItem(
                                label = "Metformin",
                                dose = null,
                                frequency = "twice a day",
                                since = "2026-03-03",
                                source = source("medication", "m1"),
                            ),
                        ),
                    ),
            )

        val row = assembleSummary(payload).section(SummarySectionKind.MEDICATIONS)!!.rows.single()

        assertNull("a missing dose must never render as 0 mg", row.dose)
        assertEquals("twice a day", row.frequency)
        assertEquals("2026-03-03", row.since)
    }

    @Test
    fun `a result without a reference range is excluded and never shown as normal`() {
        val payload =
            SummaryPayload(
                sections =
                    listOf(
                        section(
                            SummarySectionKind.RESULTS,
                            SummaryItem(label = "Potassium", value = JsonPrimitive(5.6), unit = "mmol/L", source = source("observation", "potassium")),
                            SummaryItem(
                                label = "Sodium",
                                value = JsonPrimitive(140),
                                unit = "mmol/L",
                                status = "normal",
                                range = SummaryRange(JsonPrimitive(135), JsonPrimitive(145)),
                                source = source("observation", "sodium"),
                            ),
                            SummaryItem(
                                label = "Magnesium",
                                value = JsonPrimitive(1.1),
                                unit = "mmol/L",
                                status = "high",
                                range = SummaryRange(JsonPrimitive(0.7), JsonPrimitive(1.0)),
                                source = source("observation", "magnesium"),
                            ),
                        ),
                    ),
            )

        val rows = assembleSummary(payload).section(SummarySectionKind.RESULTS)!!.rows

        assertEquals(listOf("Magnesium"), rows.map { it.label })
        assertTrue("a results section must never contain a normal row", rows.none { it.status == SummaryStatus.NORMAL })
        assertEquals(SummaryStatus.HIGH, rows.single().status)
    }

    @Test
    fun `a missing date stays missing and is not invented`() {
        val payload =
            SummaryPayload(
                sections =
                    listOf(
                        section(
                            SummarySectionKind.VACCINES,
                            SummaryItem(label = "Influenza", date = null, source = source("vaccine", "v1")),
                        ),
                        section(
                            SummarySectionKind.CONDITIONS,
                            SummaryItem(label = "Type 2 diabetes", since = null, source = source("condition", "c1")),
                        ),
                    ),
            )

        val view = assembleSummary(payload)

        assertNull(view.section(SummarySectionKind.VACCINES)!!.rows.single().date)
        assertNull(view.section(SummarySectionKind.CONDITIONS)!!.rows.single().since)
    }

    @Test
    fun `a change without a source record is dropped rather than shown unlabelled`() {
        val payload =
            SummaryPayload(
                sections =
                    listOf(
                        section(
                            SummarySectionKind.CHANGES,
                            SummaryItem(label = "Attributed", verb = "started", source = source("medication", "m1")),
                            SummaryItem(label = "Unattributed", verb = "started", source = null),
                        ),
                    ),
            )

        val rows = assembleSummary(payload).section(SummarySectionKind.CHANGES)!!.rows

        assertEquals(listOf("Attributed"), rows.map { it.label })
    }

    @Test
    fun `a numeric row without a source id is dropped`() {
        val payload =
            SummaryPayload(
                sections =
                    listOf(
                        section(
                            SummarySectionKind.RESULTS,
                            SummaryItem(
                                label = "Potassium",
                                value = JsonPrimitive(5.6),
                                unit = "mmol/L",
                                range = SummaryRange(JsonPrimitive(3.5), JsonPrimitive(5.1)),
                                source = source("observation", null),
                            ),
                        ),
                    ),
            )

        assertTrue(assembleSummary(payload).section(SummarySectionKind.RESULTS)!!.rows.isEmpty())
    }

    @Test
    fun `missing counts stay absent instead of becoming zero`() {
        val payload = SummaryPayload(sections = listOf(section(SummarySectionKind.CHANGES)))

        assertNull(assembleSummary(payload).uncheckedResults)
    }

    @Test
    fun `an explicit negative allergy section stays empty and is not a zero count`() {
        val payload = SummaryPayload(sections = listOf(section(SummarySectionKind.ALLERGIES)))

        val view = assembleSummary(payload)

        assertTrue(view.section(SummarySectionKind.ALLERGIES)!!.rows.isEmpty())
        assertFalse(view.diffUnavailable)
    }

    @Test
    fun `server limits mark the show-all cap per section`() {
        val payload = SummaryPayload()

        val view = assembleSummary(payload)

        assertEquals(8, view.section(SummarySectionKind.CHANGES)!!.kind.limit)
        assertEquals(10, view.section(SummarySectionKind.RESULTS)!!.kind.limit)
        assertEquals(5, view.section(SummarySectionKind.VISITS)!!.kind.limit)
    }
}
