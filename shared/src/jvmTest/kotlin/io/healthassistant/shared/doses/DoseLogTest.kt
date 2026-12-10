package io.healthassistant.shared.doses

import io.healthassistant.shared.doses.doseClientUuid
import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxStatus
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncCoordinator
import io.healthassistant.shared.sync.SyncSender
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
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
 * - the three bodies decode back as the local [DoseEventCreateRequest] and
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
    fun `the local row persists the occurrence identity with the zone it was derived in`() =
        runBlocking {
            val athens = TimeZone.of("Europe/Athens")
            val outbox = InMemoryOutboxStore()
            val queue = MutationQueue(outbox, RecordingSender(SendResult.Success()), idGenerator = { "generated" }, clock = { 1L })
            val store = InMemoryDoseRowStore()
            val log = DoseLog(queue, store, idGenerator = { "generated" }, clock = { 1_500L })

            log.record(conn, request(DoseAction.TAKEN).copy(zone = athens), clientUuid = "client-identity")

            val row = store.get(conn, "client-identity")!!
            assertEquals("2026-12-10 11:00", row.scheduledLocalKey)
            assertEquals("Europe/Athens", row.scheduledZoneId)
        }

    @Test
    fun `the action id is the same from every surface and stable`() {
        val a = doseClientUuid("med-1", 1_765_357_200_000L, DoseAction.TAKEN)
        assertEquals("dose-med-1-1765357200000-taken", a)
        assertEquals(a, doseClientUuid("med-1", 1_765_357_200_000L, DoseAction.TAKEN))
        assertTrue(
            "a different action for the same occurrence has a different id",
            doseClientUuid("med-1", 1_765_357_200_000L, DoseAction.SNOOZED) != a,
        )
    }

    @Test
    fun `a snooze key carries its target so re-snoozing to a new time is a new row`() {
        val until = 1_765_357_200_000L + 30 * 60_000L
        val key = doseClientUuid("med-1", 1_765_357_200_000L, DoseAction.SNOOZED, until)
        assertEquals("dose-med-1-1765357200000-snoozed-1765359000000", key)
        assertEquals(
            "a retry of the same snooze target is one row",
            key,
            doseClientUuid("med-1", 1_765_357_200_000L, DoseAction.SNOOZED, until),
        )
        assertTrue(
            "a different snooze target is a new row",
            key != doseClientUuid("med-1", 1_765_357_200_000L, DoseAction.SNOOZED, until + 60_000L),
        )
    }

    @Test
    fun `notification then sheet for the same occurrence and action is one row`() =
        runBlocking {
            val outbox = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Success())
            val queue = MutationQueue(outbox, sender, idGenerator = { "generated" }, clock = { 1L })
            val store = InMemoryDoseRowStore()
            val log = DoseLog(queue, store, idGenerator = { "generated" }, clock = { 1_000L })
            val id = doseClientUuid("med-1", scheduled.toEpochMilliseconds(), DoseAction.TAKEN)

            // Notification first, then the detail sheet — same occurrence + action.
            log.record(conn, request(DoseAction.TAKEN), clientUuid = id)
            log.record(conn, request(DoseAction.TAKEN), clientUuid = id)

            assertEquals(1, store.all(conn).size)
            assertEquals(1, outbox.snapshot().size)

            SyncCoordinator(outbox, sender).drain(now = 2_000L)
            log.reconcile(conn)

            assertEquals("the second same-action tap is a duplicate, never a second request", 1, sender.calls)
            assertEquals(1, store.all(conn).size)
            assertEquals(DoseSyncState.SYNCED, store.get(conn, id)!!.syncState)
        }

    @Test
    fun `snooze then taken for the same occurrence is two truthful rows and reads as taken`() =
        runBlocking {
            val outbox = InMemoryOutboxStore()
            val sender = RecordingSender(SendResult.Success())
            val queue = MutationQueue(outbox, sender, idGenerator = { "generated" }, clock = { 1L })
            val store = InMemoryDoseRowStore()
            var now = 1_000L
            val log = DoseLog(queue, store, idGenerator = { "generated" }, clock = { now })
            val scheduledAtMs = scheduled.toEpochMilliseconds()

            log.record(
                conn,
                request(DoseAction.SNOOZED),
                clientUuid = doseClientUuid("med-1", scheduledAtMs, DoseAction.SNOOZED, now + 30 * 60_000L),
            )
            now = 2_000L
            log.record(conn, request(DoseAction.TAKEN), clientUuid = doseClientUuid("med-1", scheduledAtMs, DoseAction.TAKEN))

            assertEquals("both actions are queued, each with its own client_uuid", 2, outbox.snapshot().size)
            val bodies = outbox.snapshot().map { decode(it.payload) }
            assertEquals(setOf("snoozed", "taken"), bodies.map { it.status!!.name.lowercase() }.toSet())
            assertEquals(2, bodies.map { it.clientUuid }.distinct().size)

            SyncCoordinator(outbox, sender).drain(now = 3_000L)
            log.reconcile(conn)

            assertEquals(2, store.all(conn).size)
            val occurrence =
                DoseLedger.occurrenceState(store.all(conn), "med-1", scheduledAtMs)!!
            assertEquals("the occurrence reads as taken", DoseAction.TAKEN.wire, occurrence.status)
        }

    @Test
    fun `the local display follows newest action with taken winning`() {
        val scheduledAtMs = 1_765_357_200_000L
        fun row(status: DoseAction, createdAtMs: Long) =
            LocalDoseRow(
                clientUuid = doseClientUuid("med-1", scheduledAtMs, status),
                connectionId = conn,
                medicationId = "med-1",
                scheduledAtMs = scheduledAtMs,
                status = status.wire,
                createdAtMs = createdAtMs,
                updatedAtMs = createdAtMs,
            )
        val snoozed = row(DoseAction.SNOOZED, 1_000L)
        val taken = row(DoseAction.TAKEN, 2_000L)

        assertEquals(DoseAction.TAKEN.wire, DoseLedger.occurrenceState(listOf(snoozed, taken), "med-1", scheduledAtMs)!!.status)
        assertEquals(DoseAction.TAKEN.wire, DoseLedger.occurrenceState(listOf(taken, snoozed), "med-1", scheduledAtMs)!!.status)
        assertEquals(
            "the newest skipped row wins when nothing was taken",
            DoseAction.SKIPPED.wire,
            DoseLedger.occurrenceState(
                listOf(row(DoseAction.SNOOZED, 1_000L), row(DoseAction.SKIPPED, 3_000L)),
                "med-1",
                scheduledAtMs,
            )!!.status,
        )
    }

    @Test
    fun `the local note is truncated to the server maximum`() {
        val body =
            decode(
                DoseEventBodies.create(
                    "client-note",
                    request(DoseAction.TAKEN).copy(note = "x".repeat(2500)),
                ),
            )
        assertEquals(DoseEventBodies.MAX_NOTE, body.note!!.length)
    }

    @Test
    fun `enqueue happens before the local upsert so a crash cannot lose the dose`() =
        runBlocking {
            val outbox = InMemoryOutboxStore()
            val queue = MutationQueue(outbox, RecordingSender(SendResult.Success()), idGenerator = { "generated" }, clock = { 1L })
            var outboxHadItemAtUpsert = false
            val store = OrderCheckingStore { id -> outboxHadItemAtUpsert = outbox.get(id) != null }
            val log = DoseLog(queue, store, idGenerator = { "generated" }, clock = { 1_000L })

            log.record(conn, request(DoseAction.TAKEN), clientUuid = "client-order")

            assertTrue("the outbox item must exist before the row is mirrored", outboxHadItemAtUpsert)
            assertEquals(true, outbox.get("client-order") != null)
        }

    @Test
    fun `a queue write failure dead-letters the local row instead of dropping it`() =
        runBlocking {
            val failing = object : io.healthassistant.shared.sync.OutboxStore by InMemoryOutboxStore() {
                override suspend fun enqueue(item: io.healthassistant.shared.sync.OutboxItem) {
                    error("disk full")
                }
            }
            val queue = MutationQueue(failing, RecordingSender(SendResult.Success()), idGenerator = { "generated" }, clock = { 1L })
            val store = InMemoryDoseRowStore()
            val log = DoseLog(queue, store, idGenerator = { "generated" }, clock = { 1_000L })

            val row = log.record(conn, request(DoseAction.TAKEN), clientUuid = "client-fail")

            assertEquals(DoseSyncState.DEAD_LETTER, row.syncState)
            assertTrue(row.deadReason != null)
            assertEquals(DoseSyncState.DEAD_LETTER, store.get(conn, "client-fail")!!.syncState)
        }
}

/** Small in-memory store so the shared log is testable without Room. */
private open class InMemoryDoseRowStore : DoseRowStore {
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
    var calls = 0

    override suspend fun send(
        method: String,
        path: String,
        body: ByteArray,
    ): SendResult {
        calls++
        return result
    }
}

/** Asserts the outbox already holds the id when the local mirror is written. */
private class OrderCheckingStore(
    private val onUpsert: suspend (String) -> Unit,
) : InMemoryDoseRowStore() {
    override suspend fun upsert(row: LocalDoseRow) {
        onUpsert(row.clientUuid)
        super.upsert(row)
    }
}
