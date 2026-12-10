package io.healthassistant.shared.doses

import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Instant

/**
 * W2.2.3 — the printable "what was actually taken" text: real Taken/Skipped
 * occurrences only, sorted by action time, localized labels supplied by the
 * caller, and nothing beyond what the screen already shows.
 */
class PrintableDoseListTest {
    private val zone = TimeZone.UTC
    private val from = Instant.parse("2026-12-01T00:00:00Z").toEpochMilliseconds()
    private val to = Instant.parse("2026-12-31T23:59:59Z").toEpochMilliseconds()

    private fun row(
        medicationId: String,
        scheduled: String,
        status: DoseAction,
        at: String,
    ): LocalDoseRow {
        val scheduledMs = Instant.parse(scheduled).toEpochMilliseconds()
        val atMs = Instant.parse(at).toEpochMilliseconds()
        return LocalDoseRow(
            clientUuid = "$medicationId-$scheduled-$status",
            connectionId = "conn-1",
            medicationId = medicationId,
            scheduledAtMs = scheduledMs,
            status = status.wire,
            takenAtMs = atMs.takeIf { status == DoseAction.TAKEN },
            skippedAtMs = atMs.takeIf { status == DoseAction.SKIPPED },
            createdAtMs = atMs,
            updatedAtMs = atMs,
        )
    }

    @Test
    fun `renders only the selected medication's doses in action order`() {
        val rows =
            listOf(
                row("med-1", "2026-12-10T09:00:00Z", DoseAction.TAKEN, "2026-12-10T09:05:00Z"),
                row("med-2", "2026-12-09T10:00:00Z", DoseAction.SKIPPED, "2026-12-09T10:02:00Z"),
                row("med-1", "2026-12-08T11:00:00Z", DoseAction.SNOOZED, "2026-12-08T11:00:00Z"),
                row("med-1", "2026-11-01T09:00:00Z", DoseAction.TAKEN, "2026-11-01T09:05:00Z"),
            )
        val names = mapOf("med-1" to "Aspirin", "med-2" to "Metformin")

        val text =
            PrintableDoseList.render(
                rows = rows,
                medicationId = "med-1",
                names = names,
                fromMs = from,
                toMs = to,
                zone = zone,
                title = "Doses taken — Aspirin",
                takenLabel = "Taken",
                skippedLabel = "Skipped",
                emptyLabel = "No doses recorded.",
            )

        assertEquals(
            """
            Doses taken — Aspirin
            2026-12-10 09:05 — Aspirin — Taken
            """.trimIndent() + "\n",
            text,
        )
        assertTrue("another medication's dose must never leak", !text.contains("Metformin"))
        assertTrue("a snooze is not an actual dose", !text.contains("Snoozed"))
        assertTrue("outside the window is excluded", !text.contains("2026-11-01"))
    }

    @Test
    fun `an empty window says so`() {
        val text =
            PrintableDoseList.render(
                rows = emptyList(),
                medicationId = "med-1",
                names = emptyMap(),
                fromMs = from,
                toMs = to,
                zone = zone,
                title = "Doses taken",
                takenLabel = "Taken",
                skippedLabel = "Skipped",
                emptyLabel = "No doses recorded.",
            )

        assertEquals("Doses taken\nNo doses recorded.\n", text)
    }

    @Test
    fun `taken wins over an older skipped row for the same occurrence`() {
        val rows =
            listOf(
                row("med-1", "2026-12-10T09:00:00Z", DoseAction.SKIPPED, "2026-12-10T09:05:00Z"),
                row("med-1", "2026-12-10T09:00:00Z", DoseAction.TAKEN, "2026-12-10T09:30:00Z"),
            )

        val entries = PrintableDoseList.entries(rows, "med-1", mapOf("med-1" to "Aspirin"), from, to)

        assertEquals(1, entries.size)
        assertEquals(DoseAction.TAKEN.wire, entries.single().status)
        assertEquals(Instant.parse("2026-12-10T09:30:00Z").toEpochMilliseconds(), entries.single().atMs)
    }
}
