package io.healthassistant.shared.sync

/** The user-facing mutation classes the offline queue understands. */
enum class MutationKind { CREATE, UPDATE, DELETE }

/** A mutation accepted into the DEFAULT lane; [id] is the client-generated UUID. */
data class QueuedMutation(
    val id: String,
    val kind: MutationKind,
    val method: String,
    val path: String,
    val status: OutboxStatus = OutboxStatus.PENDING,
)

/**
 * Typed result of a mutation request. [Queued] means "durably queued, drained
 * later"; [Sent] means the server accepted it; [Conflict] means an edit lost to
 * a server-side change (never silently overwritten); [Rejected] means the server
 * refused it permanently; [RetryLater] means an online-only operation did not
 * run and was NOT persisted.
 */
sealed class MutationOutcome {
    abstract val id: String?

    data class Queued(val mutation: QueuedMutation) : MutationOutcome() {
        override val id: String get() = mutation.id
    }

    data class Sent(override val id: String) : MutationOutcome()

    data class Conflict(
        override val id: String,
        val statusCode: Int?,
    ) : MutationOutcome()

    data class Rejected(
        override val id: String,
        val statusCode: Int?,
        val message: String?,
    ) : MutationOutcome()

    data class RetryLater(
        override val id: String,
        val statusCode: Int?,
    ) : MutationOutcome()
}

/** Observability projection for the Sync screen: identity + state, no payload. */
data class MutationStatus(
    val id: String,
    val kind: MutationKind,
    val status: OutboxStatus,
    val attempts: Int,
    val conflict: Boolean,
    val deadReason: String?,
)

/**
 * The durable mutation API the ViewModels call (C0.5b). Every mutation gets a
 * client-generated UUID ([idGenerator]) and the DEFAULT lane, so the existing
 * [SyncCoordinator] drains it exactly once and the dead-letter surface can show
 * its id + status.
 *
 * **Conflict policy** (documented in `docs/dev/architecture.md`):
 * - **Creates are client-wins and always queued.** The client UUID is the
 *   idempotency key; a duplicate delivery is a no-op server-side.
 * - **Edits are server-wins and attempted immediately.** A `409`/`412` returns
 *   [MutationOutcome.Conflict] and nothing is queued, so a stale local edit never
 *   overwrites the server. A transient failure queues the edit for retry; if
 *   that retry later conflicts, the coordinator dead-letters it with the status
 *   code in [MutationStatus.deadReason] and [MutationStatus.conflict] set.
 * - **Deletes are online-only by default.** They run immediately; a transient
 *   failure returns [MutationOutcome.RetryLater] and is not persisted. Callers
 *   that explicitly want an offline delete pass `queue = true`.
 *
 * This class makes no platform assumptions beyond the injected seams: the caller
 * supplies [idGenerator] and [clock] (the Android adapter uses
 * `UUID.randomUUID().toString()` / `System.currentTimeMillis()` in C0.5b), so it
 * can move to `commonMain` in C1 unchanged. It lives in the platform-neutral
 * `sync` package and is JVM-tested.
 */
class MutationQueue(
    private val store: OutboxStore,
    private val sender: SyncSender,
    private val idGenerator: () -> String,
    private val clock: () -> Long,
    private val conflictCodes: Set<Int> = setOf(409, 412),
    /** The patient this queue writes for; scopes pending previews. */
    private val connectionId: String? = null,
) {
    /**
     * Queue a create (client-wins). The generated client UUID is passed to
     * [buildBody] so the caller can embed it as the server-side idempotency key;
     * a retried create then cannot duplicate the row. The same UUID is the
     * outbox item id. A caller may supply [id] (e.g. a deterministic notification
     * action id) so a duplicate delivery resolves to one row.
     */
    suspend fun create(
        path: String,
        id: String = idGenerator(),
        buildBody: (id: String) -> ByteArray,
    ): MutationOutcome {
        val item = newItem(id, "POST", path, buildBody(id))
        store.enqueue(item)
        return MutationOutcome.Queued(item.queued(MutationKind.CREATE))
    }

    /** Attempt an update now (server-wins); queue it only on a transient failure.
     *  [method] defaults to `PUT`; document metadata corrections use `PATCH`. */
    suspend fun update(
        path: String,
        body: ByteArray,
        method: String = "PUT",
    ): MutationOutcome {
        val item = newItem(idGenerator(), method, path, body)
        return when (val result = sender.send(item.method, item.path, item.payload)) {
            is SendResult.Success -> MutationOutcome.Sent(item.id)
            is SendResult.Permanent ->
                if (result.statusCode in conflictCodes) {
                    MutationOutcome.Conflict(item.id, result.statusCode)
                } else {
                    MutationOutcome.Rejected(item.id, result.statusCode, result.message)
                }
            is SendResult.Transient -> {
                store.enqueue(item)
                MutationOutcome.Queued(item.queued(MutationKind.UPDATE))
            }
        }
    }

    /**
     * Delete now by default (online-only); [queue] = true persists an explicit
     * offline delete. A `404` is an idempotent success (already gone).
     */
    suspend fun delete(
        path: String,
        queue: Boolean = false,
    ): MutationOutcome {
        val item = newItem(idGenerator(), "DELETE", path, ByteArray(0))
        if (queue) {
            store.enqueue(item)
            return MutationOutcome.Queued(item.queued(MutationKind.DELETE))
        }
        return when (val result = sender.send(item.method, item.path, item.payload)) {
            is SendResult.Success -> MutationOutcome.Sent(item.id)
            is SendResult.Permanent ->
                when {
                    result.statusCode == 404 -> MutationOutcome.Sent(item.id)
                    result.statusCode in conflictCodes -> MutationOutcome.Conflict(item.id, result.statusCode)
                    else -> MutationOutcome.Rejected(item.id, result.statusCode, result.message)
                }
            is SendResult.Transient -> MutationOutcome.RetryLater(item.id, result.statusCode)
        }
    }

    /**
     * Online-only best-effort send for a mutation that is **not** idempotent on
     * a client id (e.g. clinical-event occurrences, which append a row per
     * delivery). Nothing is persisted: a transient failure returns
     * [MutationOutcome.RetryLater] so the caller can surface "needs a
     * connection" instead of silently dropping the tap, and a permanent failure
     * is a visible [MutationOutcome.Rejected]/[MutationOutcome.Conflict].
     */
    suspend fun attempt(
        method: String,
        path: String,
        body: ByteArray,
    ): MutationOutcome {
        val id = idGenerator()
        return when (val result = sender.send(method, path, body)) {
            is SendResult.Success -> MutationOutcome.Sent(id)
            is SendResult.Permanent ->
                if (result.statusCode in conflictCodes) {
                    MutationOutcome.Conflict(id, result.statusCode)
                } else {
                    MutationOutcome.Rejected(id, result.statusCode, result.message)
                }
            is SendResult.Transient -> MutationOutcome.RetryLater(id, result.statusCode)
        }
    }

    /** The queued/known state for [id], or null once drained/never queued. */
    suspend fun status(id: String): MutationStatus? = store.get(id)?.toStatus()

    /** Payload-free PENDING rows on [pathPrefix] (restart seeding for the
     *  "pending" UI); never returns body bytes. */
    suspend fun pending(
        pathPrefix: String,
        limit: Int = 50,
    ): List<PendingPreview> = store.pendingPreviews(pathPrefix, limit, connectionId)

    /** Payload-free DEAD_LETTER rows on [pathPrefix] so a refusal survives a
     *  process restart and stays visible instead of looking queued forever. */
    suspend fun deadLetters(
        pathPrefix: String,
        limit: Int = 50,
    ): List<DeadLetterPreview> = store.deadLetterPreviews(limit).filter { it.path.startsWith(pathPrefix) }

    private fun newItem(
        id: String,
        method: String,
        path: String,
        body: ByteArray,
    ) = OutboxItem(
        id = id,
        method = method,
        path = path,
        payload = body,
        lane = OutboxLane.DEFAULT,
        createdAt = clock(),
        connectionId = connectionId,
    )

    private fun OutboxItem.queued(kind: MutationKind) =
        QueuedMutation(id = id, kind = kind, method = method, path = path, status = status)

    private fun OutboxItem.toStatus(): MutationStatus {
        val kind =
            when (method) {
                "POST" -> MutationKind.CREATE
                "DELETE" -> MutationKind.DELETE
                else -> MutationKind.UPDATE
            }
        val conflicted =
            status == OutboxStatus.DEAD_LETTER &&
                conflictCodes.any { code -> deadReason?.contains("($code)") == true }
        return MutationStatus(
            id = id,
            kind = kind,
            status = status,
            attempts = attempts,
            conflict = conflicted,
            deadReason = deadReason,
        )
    }
}
