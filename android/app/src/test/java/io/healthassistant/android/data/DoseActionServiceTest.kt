package io.healthassistant.android.data

import io.healthassistant.shared.doses.DoseAction
import io.healthassistant.shared.doses.DoseRowStore
import io.healthassistant.shared.doses.DoseSyncState
import io.healthassistant.shared.doses.LocalDoseRow
import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * W2.2 fix 1 — [DoseActionService.record] is the single choke point: a snooze
 * from either surface reaches the arm policy and a Taken/Skipped reaches the
 * cancel policy. The worker no longer owns a second copy of the policy.
 */
class DoseActionServiceTest {
    @Test
    fun `snooze and taken both reach the reminder policy from the one choke point`() =
        runBlocking {
            val seen = mutableListOf<DoseReminderRequest>()
            val outbox = InMemoryOutboxStore()
            val queue =
                MutationQueue(
                    outbox,
                    SyncSender { _, _, _ -> SendResult.Success() },
                    idGenerator = { "generated" },
                    clock = { 1L },
                )
            val service =
                DoseActionService(
                    queue = queue,
                    store = InMemoryDoseStore(),
                    connectionId = "conn",
                    clock = { 1_000L },
                    idGenerator = { "generated" },
                    reminderPolicy = { seen += it },
                )
            val occurrence = 1_765_357_200_000L

            // Notification surface then detail-sheet surface.
            service.record("med-1", occurrence, DoseAction.SNOOZED)
            service.record("med-1", occurrence, DoseAction.TAKEN)

            assertEquals(2, seen.size)
            assertEquals(DoseAction.SNOOZED, seen[0].action)
            assertEquals(
                "the snooze arm targets snoozed_until",
                1_000L + 30 * 60_000L,
                seen[0].snoozedUntilMs,
            )
            assertEquals(DoseAction.TAKEN, seen[1].action)
        }
}

private class InMemoryDoseStore : DoseRowStore {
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

    override suspend fun all(connectionId: String): List<LocalDoseRow> = rows.values.filter { it.connectionId == connectionId }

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
