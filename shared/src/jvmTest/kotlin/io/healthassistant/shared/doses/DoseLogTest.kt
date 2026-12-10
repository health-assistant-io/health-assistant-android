package io.healthassistant.shared.doses

import io.healthassistant.bridge.models.DoseEventCreateRequest
import io.healthassistant.bridge.models.DoseEventStatus
import io.healthassistant.shared.doses.notificationDoseId
import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxStatus
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncCoordinator
import io.healthassistant.shared.sync.SyncSender
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * W2.2 — the dose-action wire shape + outbox semantics:
 * - the three bodies decode back as the generated [DoseEventCreateRequest] and
 *   carry the right timestamps (taken / skipped / snoozed, snooze synced);
 * - the outbox id is the `client_uuid`;
 * - a duplicate (HTTP 200 on replay) clears the local pending state without a
 *   second row or an error;
 * - a permanent rejection lands in the dead-letter surface with its reason;
 * - a transient failure stays queued for retry.
 */
class DoseLogTest {
    private val conn = "conn-1"
    private val at = Instant.parse("2026-12-10T09:00:00Z")
    private val scheduled = Instant.parse("2026-12-10T09:00:00Z")

    private fun request(action: DoseAction) =
        DoseActionRequest(
            medicationId = "med-1",
            scheduledAt = scheduled,
            action = action,
            at = at,
        )

    private fun decode(bytes: ByteArray): DoseEventCreateRequest =
        Json { ignoreUnknownKeys = true }.decodeFromString(DoseEventCreateRequest.serializer(), bytes.decodeToString())

    @Test
    fun `taken body carries the client uuid and taken_at`() {
        val body = decode(DoseEventBodies.create("client-1", request(DoseAction.TAKEN)))

        assertEquals("med-1", body.medicationId)
        assertEquals("client-1", body.clientUuid)
        assertEquals(DoseEventStatus.TAKEN, body.status)
        assertEquals(at.toString(), body.takenAt)
        assertNull(body.skippedAt)
        assertNull(body.snoozedUntil)
        assertEquals(scheduled.toString(), body.scheduledAt)
    }

    @Test
    fun `skipped body carries skipped_at and no taken_at`() {
        val body = decode(DoseEventBodies.create("client-2", request(DoseAction.SKIPPED)))

        assertEquals(DoseEventStatus.SKIPPED, body.status)
        assertEquals(at.toString(), body.skippedAt)
        assertNull(body.takenAt)
        assertNull(body.snoozedUntil)
    }

    @Test
    fun `snooze is synced with a 30 minute snoozed_until`() {
        val body = decode(DoseEventBodies.create("client-3", request(DoseAction.SNOOZED)))

        assertEquals(DoseEventStatus.SNOOZED, body.status)
        assertNull("a snooze is not a taken/skipped claim", body.takenAt)
        assertNull(body.skippedAt)
        assertEquals(SnoozeWindow.until(at).toString(), body.snoozedUntil)
        assertEquals("2026-12-10T09:30:00Z", body.snoozedUntil)
    }

    @Test
    fun `snooze window math uses the chosen length`() {
        assertEquals(30.minutes, SnoozeWindow.DEFAULT)
        assertEquals(Instant.parse("2026-12-10T09:30:00Z"), SnoozeWindow.until(at))
        assertEquals(Instant.parse("2026-12-10T10:00:00Z"), SnoozeWindow.until(at, 60.minutes))
    }

    @Test
    fun `a duplicate replay clears the local pending state and keeps one row`() =
        runBlocking {
            val outbox = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Success())
            val queue = MutationQueue(outbox, sender, idGenerator = { "generated" }, clock = { 1L })
            val store = InMemoryDoseRowStore()
            val log = DoseLog(queue, store, idGenerator = { "generated" }, clock = { 1_000L })

            log.record(conn, request(DoseAction.TAKEN), clientUuid = "client-dup")
            // A duplicate delivery of the same action is the SAME outbox id.
            log.record(conn, request(DoseAction.TAKEN), clientUuid = "client-dup")

            assertEquals("one local row, keyed by the outbox id", 1, store.all(conn).size)
            assertEquals("outbox holds the single client id", "client-dup", outbox.snapshot().single().id)
            val item = outbox.snapshot().single()
            assertEquals("the outbox id is the client_uuid", "client-dup", decode(item.payload).clientUuid)

            // The server answers 200 with the existing row → success → outbox clears.
            SyncCoordinator(outbox, sender).drain(now = 2_000L)
            log.reconcile(conn)

            val row = store.get(conn, "client-dup")!!
            assertEquals(DoseSyncState.SYNCED, row.syncState)
            assertNull("a duplicate must not surface an error", row.deadReason)
            assertEquals(1, store.all(conn).size)
            assertNull(queue.status("client-dup"))
        }

    @Test
    fun `a rejected dose lands in the dead letter surface with its reason`() =
        runBlocking {
            val outbox = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Permanent(422, "invalid dose"))
            val queue = MutationQueue(outbox, sender, idGenerator = { "generated" }, clock = { 1L })
            val store = InMemoryDoseRowStore()
            val log = DoseLog(queue, store, idGenerator = { "generated" }, clock = { 1_000L })

            log.record(conn, request(DoseAction.SKIPPED), clientUuid = "client-rejected")
            SyncCoordinator(outbox, sender).drain(now = 2_000L)
            log.reconcile(conn)

            val dead = outbox.deadLetters().single()
            assertEquals("client-rejected", dead.id)
            assertTrue("the status code is visible: ${dead.deadReason}", dead.deadReason!!.contains("422"))
            val row = store.get(conn, "client-rejected")!!
            assertEquals(DoseSyncState.DEAD_LETTER, row.syncState)
            assertNotNull(row.deadReason)
            assertTrue(row.deadReason!!.contains("422"))
        }

    @Test
    fun `a transient failure keeps the row pending for retry, then syncs`() =
        runBlocking {
            val outbox = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Transient(503))
            val queue = MutationQueue(outbox, sender, idGenerator = { "generated" }, clock = { 1L })
            val store = InMemoryDoseRowStore()
            val log = DoseLog(queue, store, idGenerator = { "generated" }, clock = { 1_000L })

            log.record(conn, request(DoseAction.SNOOZED), clientUuid = "client-retry")
            SyncCoordinator(outbox, sender).drain(now = 2_000L)
            log.reconcile(conn)

            assertEquals("still pending, not dead", DoseSyncState.PENDING, store.get(conn, "client-retry")!!.syncState)
            assertEquals(OutboxStatus.PENDING, outbox.get("client-retry")!!.status)
            assertFalse(outbox.deadLetters().any { it.id == "client-retry" })

            sender.result = SendResult.Success()
            SyncCoordinator(outbox, sender).drain(now = 1_000_000L)
            log.reconcile(conn)

            assertEquals(DoseSyncState.SYNCED, store.get(conn, "client-retry")!!.syncState)
            assertNull(outbox.get("client-retry"))
        }

    @Test
    fun `notification action id is deterministic per medication dose and action`() {
        val a = "dose-med-1-1765357200000-taken"
        assertEquals(a, notificationDoseId("med-1", 1_765_357_200_000L, DoseAction.TAKEN))
        assertEquals(a, notificationDoseId("med-1", 1_765_357_200_000L, DoseAction.TAKEN))
        assertTrue(
            notificationDoseId("med-1", 1_765_357_200_000L, DoseAction.SNOOZED) != a,
        )
    }
}

/** Small in-memory store so the shared log is testable without Room. */
private class InMemoryDoseRowStore : DoseRowStore {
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

private class RecordingSender(
    var result: SendResult,
) : SyncSender {
    override suspend fun send(
        method: String,
        path: String,
        body: ByteArray,
    ): SendResult = result
}
