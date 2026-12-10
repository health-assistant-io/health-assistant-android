package io.healthassistant.shared.doses

import io.healthassistant.bridge.models.DoseEventCreateRequest
import io.healthassistant.bridge.models.DoseEventStatus
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxStatus
import kotlinx.serialization.json.Json
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The three dose actions the reminder surface exposes (W2.2.2). */
enum class DoseAction(val wire: String) {
    TAKEN("taken"),
    SKIPPED("skipped"),
    SNOOZED("snoozed"),
}

/**
 * The chosen snooze length. **30 minutes** is the default: the server's
 * missed-dose grace is 60 minutes and restarts from the synced `snoozed_until`,
 * so a 30-minute snooze keeps the dose inside the hour and still leaves room for
 * one more reminder before escalation. 10 minutes is too short to be a real
 * deferral; 60 minutes would land on the escalation boundary immediately.
 */
object SnoozeWindow {
    val DEFAULT: Duration = 30.minutes

    /** The instant a snooze chosen at [from] ends. */
    fun until(
        from: Instant,
        window: Duration = DEFAULT,
    ): Instant = from + window
}

/**
 * One dose action to report, independent of the wire/outbox ids. [at] is the
 * instant the patient acted; [scheduledAt] is the dose instant the reminder was
 * armed for (the server's escalation identity).
 */
data class DoseActionRequest(
    val medicationId: String,
    val scheduledAt: Instant,
    val action: DoseAction,
    val at: Instant,
    val note: String? = null,
    val snooze: Duration = SnoozeWindow.DEFAULT,
)

/**
 * Builds the exact `POST /dose-events` body (the generated bridge model
 * [DoseEventCreateRequest]). The app never invents a second shape: the body is
 * serialized from the shared model so the test decodes it back with the same
 * type. Timestamps are ISO-8601 UTC; null fields are omitted.
 *
 * `taken_at` is set only for [DoseAction.TAKEN], `skipped_at` only for
 * [DoseAction.SKIPPED], and `snoozed_until` only for [DoseAction.SNOOZED] — a
 * snooze is synced (never a local-only flag) so the server grace clock sees it.
 */
object DoseEventBodies {
    const val PATH = "/dose-events"

    /** The server's `DoseEventCreate.note` max length. */
    const val MAX_NOTE = 2000

    private val json =
        Json {
            encodeDefaults = false
            explicitNulls = false
        }

    fun create(
        clientUuid: String,
        request: DoseActionRequest,
    ): ByteArray {
        val status =
            when (request.action) {
                DoseAction.TAKEN -> DoseEventStatus.TAKEN
                DoseAction.SKIPPED -> DoseEventStatus.SKIPPED
                DoseAction.SNOOZED -> DoseEventStatus.SNOOZED
            }
        val model =
            DoseEventCreateRequest(
                medicationId = request.medicationId,
                scheduledAt = request.scheduledAt.toString(),
                status = status,
                takenAt = request.at.toString().takeIf { request.action == DoseAction.TAKEN },
                skippedAt = request.at.toString().takeIf { request.action == DoseAction.SKIPPED },
                snoozedUntil =
                    SnoozeWindow
                        .until(request.at, request.snooze)
                        .toString()
                        .takeIf { request.action == DoseAction.SNOOZED },
                note = request.note?.trim()?.take(MAX_NOTE)?.takeIf { it.isNotBlank() },
                clientUuid = clientUuid,
            )
        return json.encodeToString(DoseEventCreateRequest.serializer(), model).encodeToByteArray()
    }
}

/**
 * The one outbox id / `client_uuid` for a scheduled occurrence, shared by every
 * surface that can report it (notification action and detail sheet) and stable
 * across retries, so the server's `client_uuid` dedupe actually holds.
 */
fun doseClientUuid(
    medicationId: String,
    scheduledAtMs: Long,
): String = "dose-$medicationId-$scheduledAtMs"

/** Local sync state of a mirrored dose row (the outbox is the truth). */
enum class DoseSyncState {
    PENDING,
    SYNCED,
    DEAD_LETTER,
}

/**
 * The local Room mirror of a server `medication_dose_event` row (W2.2.1). The
 * primary key is the outbox id ([clientUuid] = `client_uuid`), so a replay or a
 * second tap with the same id updates one row — it can never create a second.
 * Timestamps are epoch milliseconds; [actor] is null until the device knows it
 * (the server fills the accountable user/principal).
 */
data class LocalDoseRow(
    val clientUuid: String,
    val connectionId: String,
    val medicationId: String,
    val scheduledAtMs: Long,
    val status: String,
    val takenAtMs: Long? = null,
    val skippedAtMs: Long? = null,
    val snoozedUntilMs: Long? = null,
    val actor: String? = null,
    val source: String = "app",
    val note: String? = null,
    val syncState: DoseSyncState = DoseSyncState.PENDING,
    val deadReason: String? = null,
    val createdAtMs: Long,
    val updatedAtMs: Long = createdAtMs,
)

/** Platform storage seam for [LocalDoseRow] (Room on Android, in-memory in tests). */
interface DoseRowStore {
    suspend fun upsert(row: LocalDoseRow)

    suspend fun get(
        connectionId: String,
        clientUuid: String,
    ): LocalDoseRow?

    suspend fun pending(connectionId: String): List<LocalDoseRow>

    suspend fun all(connectionId: String): List<LocalDoseRow>

    suspend fun markSyncState(
        connectionId: String,
        clientUuid: String,
        state: DoseSyncState,
        deadReason: String?,
        updatedAtMs: Long,
    )
}

/**
 * Writes a dose action through the durable outbox and keeps the local mirror's
 * sync state honest.
 *
 * - The outbox item id **is** the `client_uuid`: a replay of the same id returns
 *   the server's existing row (HTTP 200), which `SyncCoordinator` treats as a
 *   success and removes from the outbox. [reconcile] then flips the local row to
 *   [DoseSyncState.SYNCED] — the pending state clears, no second row, no error.
 * - A permanently rejected item is dead-lettered by the coordinator with its
 *   status/reason; [reconcile] copies that reason into the local row, and the
 *   existing Sync-screen dead-letter list already shows it (never silent).
 * - A transient failure stays `PENDING` with backoff; [reconcile] leaves it alone
 *   so the next drain retries it.
 */
class DoseLog(
    private val queue: MutationQueue,
    private val store: DoseRowStore,
    private val idGenerator: () -> String,
    private val clock: () -> Long,
) {
    /**
     * Mirror [request] locally, then queue the `POST /dose-events`. [clientUuid]
     * is supplied for a retryable notification action (deterministic id so a
     * duplicate delivery resolves to one row) and generated otherwise.
     */
    suspend fun record(
        connectionId: String,
        request: DoseActionRequest,
        clientUuid: String? = null,
    ): LocalDoseRow {
        val id = clientUuid?.takeIf { it.isNotBlank() } ?: idGenerator()
        val now = clock()
        val atMs = request.at.toEpochMilliseconds()
        val row =
            LocalDoseRow(
                clientUuid = id,
                connectionId = connectionId,
                medicationId = request.medicationId,
                scheduledAtMs = request.scheduledAt.toEpochMilliseconds(),
                status = request.action.wire,
                takenAtMs = atMs.takeIf { request.action == DoseAction.TAKEN },
                skippedAtMs = atMs.takeIf { request.action == DoseAction.SKIPPED },
                snoozedUntilMs =
                    SnoozeWindow
                        .until(request.at, request.snooze)
                        .toEpochMilliseconds()
                        .takeIf { request.action == DoseAction.SNOOZED },
                source = "app",
                note = request.note?.trim()?.take(DoseEventBodies.MAX_NOTE)?.takeIf { it.isNotBlank() },
                syncState = DoseSyncState.PENDING,
                createdAtMs = now,
                updatedAtMs = now,
            )
        // Enqueue FIRST, then mirror. A crash between the two leaves the outbox
        // item intact (it still syncs); the reverse order stranded a PENDING row
        // with no outbox item that reconcile would wrongly mark SYNCED.
        val queued =
            runCatching {
                queue.create(DoseEventBodies.PATH, id) { uid -> DoseEventBodies.create(uid, request) }
            }
        if (queued.isFailure) {
            val reason = queued.exceptionOrNull()?.javaClass?.simpleName ?: "queue failed"
            val dead = row.copy(syncState = DoseSyncState.DEAD_LETTER, deadReason = reason)
            store.upsert(dead)
            return dead
        }
        store.upsert(row)
        return store.get(connectionId, id) ?: row
    }

    /**
     * Settle every local row still marked `PENDING` against the outbox:
     * drained/duplicate (status gone) → SYNCED; dead-lettered → DEAD_LETTER + the
     * coordinator's reason; still queued/in-flight → untouched.
     */
    suspend fun reconcile(connectionId: String) {
        val now = clock()
        for (row in store.pending(connectionId)) {
            when (val status = queue.status(row.clientUuid)) {
                null -> store.markSyncState(connectionId, row.clientUuid, DoseSyncState.SYNCED, null, now)
                else ->
                    if (status.status == OutboxStatus.DEAD_LETTER) {
                        store.markSyncState(
                            connectionId,
                            row.clientUuid,
                            DoseSyncState.DEAD_LETTER,
                            status.deadReason ?: "rejected",
                            now,
                        )
                    }
            }
        }
    }
}
