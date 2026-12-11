package io.healthassistant.shared.doses

import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncSender
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Instant

/**
 * W2.3.3 — a quiet-hours-suppressed reminder still records that the dose was
 * due, locally and honestly: one row, no outbox item, never a fake "taken", and
 * a later real action supersedes it.
 */
class DueDoseTest {
    private val conn = "conn-1"
    private val scheduled = Instant.parse("2026-12-11T21:00:00Z")
    private val athens = TimeZone.of("Europe/Athens")

    private class NeverSendingSender : SyncSender {
        var calls = 0

        override suspend fun send(
            method: String,
            path: String,
            body: ByteArray,
        ): SendResult {
            calls++
            return SendResult.Success()
        }
    }

    private fun log(
        store: DoseRowStore,
        sender: NeverSendingSender,
    ) = DoseLog(
        queue = MutationQueue(InMemoryOutboxStore(), sender, idGenerator = { "generated" }, clock = { 1L }),
        store = store,
        idGenerator = { "generated" },
        clock = { 1_000L },
    )

    @Test
    fun `recording a due dose writes one local row and queues nothing`() =
        runBlocking {
            val store = MemoryStore()
            val sender = NeverSendingSender()

            val row = log(store, sender).recordDue(conn, "med-1", scheduled, athens)

            assertEquals(DOSE_STATUS_SCHEDULED, row.status)
            assertEquals(DoseSyncState.LOCAL, row.syncState)
            assertTrue("the due row is marked with the occurrence", row.scheduledLocalKey != null)
            assertEquals("never sent to the server", 0, sender.calls)
            assertEquals(1, store.all(conn).size)
        }

    @Test
    fun `recording the same due occurrence twice is idempotent`() =
        runBlocking {
            val store = MemoryStore()
            val log = log(store, NeverSendingSender())

            val first = log.recordDue(conn, "med-1", scheduled, athens)
            val second = log.recordDue(conn, "med-1", scheduled, athens)

            assertEquals(first.clientUuid, second.clientUuid)
            assertEquals(1, store.all(conn).size)
        }

    @Test
    fun `a later taken action supersedes the due row`() =
        runBlocking {
            val store = MemoryStore()
            val log = log(store, NeverSendingSender())
            log.recordDue(conn, "med-1", scheduled, athens)

            log.record(
                conn,
                DoseActionRequest(
                    medicationId = "med-1",
                    scheduledAt = scheduled,
                    action = DoseAction.TAKEN,
                    at = Instant.parse("2026-12-11T21:05:00Z"),
                    zone = athens,
                ),
            )

            val state = DoseLedger.occurrenceState(store.all(conn), "med-1", scheduled.toEpochMilliseconds())
            assertEquals(DoseAction.TAKEN.wire, state?.status)
        }

    @Test
    fun `a due occurrence with no action is still a miss after the grace`() =
        runBlocking {
            val store = MemoryStore()
            log(store, NeverSendingSender()).recordDue(conn, "med-1", scheduled, athens)
            val schedule =
                io.healthassistant.shared.reminders.MedicationSchedule(
                    medicationId = "med-1",
                    times = listOf(io.healthassistant.shared.reminders.DoseTime(23, 0)),
                )

            val summary =
                DoseAdherence.evaluate(
                    rows = store.all(conn),
                    schedule = schedule,
                    now = Instant.parse("2026-12-11T22:30:00Z"),
                    zone = athens,
                    windowDays = 1,
                )

            assertEquals(1, summary.missed)
            assertEquals(0, summary.taken)
            assertFalse("a due marker is never a taken dose", summary.scheduled == summary.taken)
        }

    private class MemoryStore : DoseRowStore {
        private val rows = LinkedHashMap<Pair<String, String>, LocalDoseRow>()

        override suspend fun upsert(row: LocalDoseRow) {
            rows[row.connectionId to row.clientUuid] = row
        }

        override suspend fun get(
            connectionId: String,
            clientUuid: String,
        ): LocalDoseRow? = rows[connectionId to clientUuid]

        override suspend fun pending(connectionId: String): List<LocalDoseRow> =
            rows.values.filter { it.connectionId == connectionId && it.syncState == DoseSyncState.PENDING }

        override suspend fun all(connectionId: String): List<LocalDoseRow> =
            rows.values.filter { it.connectionId == connectionId }

        override suspend fun markSyncState(
            connectionId: String,
            clientUuid: String,
            state: DoseSyncState,
            deadReason: String?,
            updatedAtMs: Long,
        ) {
            val key = connectionId to clientUuid
            rows[key]?.let { rows[key] = it.copy(syncState = state, deadReason = deadReason, updatedAtMs = updatedAtMs) }
        }
    }
}
