package io.healthassistant.android.data

import androidx.room.withTransaction
import io.healthassistant.android.data.cache.ObservationDatabase
import io.healthassistant.android.data.cache.OutboxDao
import io.healthassistant.android.data.cache.toEntity
import io.healthassistant.android.data.cache.toItem
import io.healthassistant.shared.sync.DeadLetterPreview
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.OutboxLane
import io.healthassistant.shared.sync.OutboxStatus
import io.healthassistant.shared.sync.OutboxStore
import io.healthassistant.shared.sync.PendingPreview

/**
 * Phase C — the production [OutboxStore] backed by the SQLCipher-encrypted Room
 * database (replaces the plaintext hand-rolled `SqliteOutboxStore`). Implements
 * the exact same op semantics so the shared [io.healthassistant.shared.sync.SyncCoordinator]
 * drains identically:
 *
 * - `claim` runs the candidate read + PENDING → IN_FLIGHT flip in ONE Room
 *   transaction, so two workers racing the same row cannot both win it.
 * - `markRetry` advances `attempts` + backoff; `markDead`/`revive` flip state;
 *   `pendingCount`/`deadLetters` back the Sync screen.
 *
 * The one-shot plaintext→encrypted migration ([migrateFromPlaintextIfNeeded])
 * runs before this store is handed to the sync engine.
 */
class RoomOutboxStore(
    private val db: ObservationDatabase,
) : OutboxStore {
    private val dao: OutboxDao get() = db.outboxDao()

    override suspend fun enqueue(item: OutboxItem) = dao.upsert(item.toEntity())

    override suspend fun get(id: String): OutboxItem? = dao.get(id)?.toItem()

    override suspend fun claim(
        lane: OutboxLane,
        limit: Int,
        now: Long,
    ): List<OutboxItem> =
        db.withTransaction {
            val candidates =
                dao.claimCandidates(lane, OutboxStatus.PENDING, now, limit)
            if (candidates.isEmpty()) {
                emptyList()
            } else {
                val leaseUntil = now + OutboxStore.IN_FLIGHT_LEASE_MS
                dao.markInFlight(candidates.map { it.id }, OutboxStatus.IN_FLIGHT, leaseUntil)
                candidates.map {
                    it.copy(status = OutboxStatus.IN_FLIGHT, nextAttemptAt = leaseUntil).toItem()
                }
            }
        }

    override suspend fun reclaimInFlight(now: Long): Int = dao.reclaimInFlight(OutboxStatus.PENDING, OutboxStatus.IN_FLIGHT, now)

    override suspend fun release(
        ids: List<String>,
        nextAttemptAt: Long,
    ) {
        if (ids.isEmpty()) return
        dao.release(ids, OutboxStatus.PENDING, nextAttemptAt)
    }

    override suspend fun markSynced(ids: List<String>) {
        ids.forEach { dao.delete(it) }
    }

    override suspend fun markRetry(
        id: String,
        nextAttemptAt: Long,
    ) = dao.markRetry(id, OutboxStatus.PENDING, nextAttemptAt)

    override suspend fun markDead(
        id: String,
        reason: String,
    ) = dao.markDead(id, OutboxStatus.DEAD_LETTER, reason)

    override suspend fun cancel(id: String) = dao.delete(id)

    override suspend fun revive(id: String) = dao.revive(id, OutboxStatus.PENDING)

    override suspend fun clear() {
        dao.clear()
    }

    override suspend fun pendingCount(lane: OutboxLane): Int = dao.count(lane, OutboxStatus.PENDING)

    override suspend fun deadLetters(): List<OutboxItem> = dao.deadLetters(OutboxStatus.DEAD_LETTER).map { it.toItem() }

    override suspend fun deadLetterCount(): Int = dao.countByStatus(OutboxStatus.DEAD_LETTER)

    override suspend fun deadLetterPreviews(limit: Int): List<DeadLetterPreview> =
        dao.deadLetterPreviews(OutboxStatus.DEAD_LETTER, limit).map {
            DeadLetterPreview(it.id, it.method, it.path, it.attempts, it.deadReason)
        }

    override suspend fun pendingPreviews(
        pathPrefix: String,
        limit: Int,
        connectionId: String?,
    ): List<PendingPreview> =
        dao.pendingPreviews(OutboxStatus.PENDING, pathPrefix, limit, connectionId).map {
            PendingPreview(it.id, it.method, it.path, it.createdAt)
        }

    override suspend fun reviveAll(): Int = dao.reviveAll(OutboxStatus.DEAD_LETTER, OutboxStatus.PENDING)
}
