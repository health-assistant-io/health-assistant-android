package io.healthassistant.shared.sync

import io.healthassistant.bridge.SyncPayload
import io.healthassistant.shared.time.Clock
import io.healthassistant.shared.time.SystemClock
import kotlinx.serialization.json.Json
import kotlin.math.min
import kotlin.random.Random

/**
 * Drains the outbox. DEFAULT lane: groups consecutive `/sync` POST items into a
 * single `SyncPayload` (idempotent client-UUIDs preserved); non-`/sync` paths go
 * individually. LARGE lane: drained one-at-a-time. Transient failures →
 * full-jitter backoff (cap 8s) + retry; permanent failures / max-attempts →
 * DEAD_LETTER.
 *
 * HTTP 429 (rate limit) is special-cased: it means "slow down", not "broken" —
 * so it backs off for [Config.rateLimitBackoffMs] (+ jitter), NEVER counts
 * toward [Config.maxAttempts], and stops the drain pass (further requests in
 * the same window would only burn quota). The caller schedules the next pass
 * after the returned [DrainResult.rateLimitedUntil] instant.
 *
 * The coordinator never sleeps — it computes `nextAttemptAt` (relative to [now],
 * so it is fully deterministic/testable) and leaves waiting to the scheduler
 * (WorkManager / BGTaskScheduler). Pure-Kotlin + JVM-testable.
 */
class SyncCoordinator(
    private val store: OutboxStore,
    private val sender: SyncSender,
    private val config: Config = Config(),
    private val clock: Clock = SystemClock,
) {
    data class Config(
        val defaultBatchSize: Int = 1000,
        val maxAttempts: Int = 5,
        val backoffCeilingMs: Long = 8_000L,
        /** Floor for the 429 rate-limit backoff (server windows are typically 60s). */
        val rateLimitBackoffMs: Long = 90_000L,
        /** Extra full jitter on top of [rateLimitBackoffMs] to de-herd batches. */
        val rateLimitJitterMs: Long = 30_000L,
        /**
         * Invoked with each successfully synced batch (the raw [OutboxItem]s, before
         * deletion) so callers can tally per-biomarker progress. `null` = no-op.
         */
        val onSyncedItems: (suspend (List<OutboxItem>) -> Unit)? = null,
        /** Invoked with each newly dead-lettered item (for per-type failure tally). */
        val onDeadItems: (suspend (List<OutboxItem>) -> Unit)? = null,
        /** Invoked with the server's ingest counters for each successful `/sync` batch. */
        val onSyncOutcome: (suspend (SyncOutcome) -> Unit)? = null,
        /**
         * Resolves the bytes to send for a LARGE-lane item: the Android adapter
         * reads [OutboxItem.contentRef] and merges the item's small metadata
         * payload into the bridge body. A `null` result (missing/unreadable
         * file) is a permanent failure and is dead-lettered with a clear reason.
         */
        val largeBody: ((OutboxItem) -> ByteArray?)? = null,
        /**
         * Invoked once a LARGE item is finalized with `true` when synced or
         * `false` when dead-lettered, so the owner can delete the durable
         * upload file and not leak it.
         */
        val onLargeItemSettled: ((OutboxItem, Boolean) -> Unit)? = null,
        /**
         * Optional per-item sender. The Android adapter resolves the client for
         * the row's `connectionId`, so a LARGE upload queued for patient B is
         * never sent with patient A's client after a connection switch.
         */
        val senderForItem: ((OutboxItem) -> SyncSender)? = null,
    )

    data class DrainResult(
        val attempted: Int,
        val synced: Int,
        val retried: Int,
        val deadLettered: Int,
        /** Non-null when the server returned 429: earliest epoch-ms to drain again. */
        val rateLimitedUntil: Long? = null,
    ) {
        val isEmpty: Boolean get() = attempted == 0
    }

    suspend fun drain(now: Long = clock.nowMs()): DrainResult {
        // Reclaim claims stranded by a process death mid-send before claiming.
        store.reclaimInFlight(now)
        val d = drainLane(OutboxLane.DEFAULT, groupSync = true, limit = config.defaultBatchSize, now)
        if (d.rateLimitedUntil != null) return d
        val l = drainLane(OutboxLane.LARGE, groupSync = false, limit = 1, now)
        return DrainResult(
            attempted = d.attempted + l.attempted,
            synced = d.synced + l.synced,
            retried = d.retried + l.retried,
            deadLettered = d.deadLettered + l.deadLettered,
            rateLimitedUntil = l.rateLimitedUntil,
        )
    }

    private suspend fun drainLane(lane: OutboxLane, groupSync: Boolean, limit: Int, now: Long): DrainResult {
        val batch = store.claim(lane, limit, now)
        if (batch.isEmpty()) return DrainResult(0, 0, 0, 0)

        var synced = 0
        var retried = 0
        var dead = 0
        var rateLimitedUntil: Long? = null
        val attempted = mutableSetOf<String>()

        val isSync = { it: OutboxItem -> it.method == "POST" && it.path == "/sync" }

        if (groupSync) {
            // Group per row connection: a batch may hold rows of several
            // patients, and a batch request must never be signed for the wrong
            // one. A null row resolves to a refusing sender and is dead-lettered.
            val syncs = batch.filter(isSync)
            for ((_, group) in syncs.groupBy { it.connectionId }) {
                val groupSender = config.senderForItem?.invoke(group.first()) ?: sender
                when (val outcome = sendGrouped(group, now, groupSender)) {
                    is Outcome.Synced -> {
                        store.markSynced(group.map { it.id }); synced += group.size; config.onSyncedItems?.invoke(group)
                        outcome.value?.takeIf { !it.isEmpty }?.let { config.onSyncOutcome?.invoke(it) }
                    }
                    is Outcome.Retry -> { group.forEach { store.markRetry(it.id, outcome.until) }; retried += group.size }
                    is Outcome.RateLimited -> {
                        group.forEach { store.markRetry(it.id, outcome.until) }
                        retried += group.size
                        rateLimitedUntil = outcome.until
                    }
                    is Outcome.Dead -> { group.forEach { store.markDead(it.id, outcome.reason) }; dead += group.size; config.onDeadItems?.invoke(group) }
                }
                attempted += group.map { it.id }
                if (rateLimitedUntil != null) break
            }
            if (rateLimitedUntil == null) {
                for (item in batch.filterNot(isSync)) {
                    val (s, r, dd, rl) = sendSingle(item, now)
                    synced += s; retried += r; dead += dd
                    attempted += item.id
                    if (rl != null) { rateLimitedUntil = rl; break }
                }
            }
        } else {
            for (item in batch) {
                val (s, r, dd, rl) = sendSingle(item, now)
                synced += s; retried += r; dead += dd
                attempted += item.id
                if (rl != null) { rateLimitedUntil = rl; break }
            }
        }
        // Claimed but never attempted (early stop on a 429): return them to
        // PENDING paced at the rate-limit cooldown so they aren't stranded IN_FLIGHT.
        batch.filter { it.id !in attempted }.takeIf { it.isNotEmpty() }?.let { stranded ->
            store.release(stranded.map { it.id }, rateLimitedUntil ?: now)
        }
        return DrainResult(batch.size, synced, retried, dead, rateLimitedUntil)
    }

    private sealed class Outcome {
        data class Synced(val value: SyncOutcome?) : Outcome()

        data class Retry(val until: Long) : Outcome()

        data class RateLimited(val until: Long) : Outcome()

        data class Dead(val reason: String) : Outcome()
    }

    private suspend fun sendGrouped(
        items: List<OutboxItem>,
        now: Long,
        sendBy: SyncSender,
    ): Outcome =
        when (val r = sendBy.send("POST", "/sync", mergeSync(items))) {
            is SendResult.Success -> Outcome.Synced(r.outcome)
            is SendResult.Transient -> classifyTransient(r, items.maxOf { it.attempts } + 1, now)
            is SendResult.Permanent -> Outcome.Dead("permanent (${r.statusCode}): ${r.message}")
        }

    private suspend fun sendSingle(item: OutboxItem, now: Long): Quad {
        var rateLimited: Long? = null
        val synced: Int
        val retried: Int
        val dead: Int
        val body =
            if (item.lane == OutboxLane.LARGE) {
                val resolved = config.largeBody?.invoke(item)
                if (resolved == null) {
                    val reason = "missing large body: ${item.contentRef ?: "no contentRef"}"
                    store.markDead(item.id, reason)
                    config.onDeadItems?.invoke(listOf(item))
                    config.onLargeItemSettled?.invoke(item, false)
                    return Quad(0, 0, 1, null)
                }
                resolved
            } else {
                item.payload
            }
        val itemSender = config.senderForItem?.invoke(item) ?: sender
        when (val r = itemSender.send(item.method, item.path, body)) {
            is SendResult.Success -> {
                store.markSynced(listOf(item.id))
                config.onSyncedItems?.invoke(listOf(item))
                if (item.path == "/sync") {
                    r.outcome?.takeIf { !it.isEmpty }?.let { config.onSyncOutcome?.invoke(it) }
                }
                if (item.lane == OutboxLane.LARGE) config.onLargeItemSettled?.invoke(item, true)
                synced = 1; retried = 0; dead = 0
            }
            is SendResult.Transient ->
                when (val outcome = classifyTransient(r, item.attempts + 1, now)) {
                    is Outcome.RateLimited -> {
                        store.markRetry(item.id, outcome.until)
                        rateLimited = outcome.until
                        synced = 0; retried = 1; dead = 0
                    }
                    is Outcome.Retry -> { store.markRetry(item.id, outcome.until); synced = 0; retried = 1; dead = 0 }
                    is Outcome.Dead -> {
                        store.markDead(item.id, outcome.reason)
                        config.onDeadItems?.invoke(listOf(item))
                        if (item.lane == OutboxLane.LARGE) config.onLargeItemSettled?.invoke(item, false)
                        synced = 0; retried = 0; dead = 1
                    }
                    is Outcome.Synced -> { synced = 0; retried = 0; dead = 0 }
                }
            is SendResult.Permanent ->
                if (item.method == "DELETE" && r.statusCode == 404) {
                    // A delete is idempotent: the row is already gone, so a
                    // replayed/queued DELETE that answers 404 is a success,
                    // not a dead letter.
                    store.markSynced(listOf(item.id))
                    config.onSyncedItems?.invoke(listOf(item))
                    if (item.lane == OutboxLane.LARGE) config.onLargeItemSettled?.invoke(item, true)
                    synced = 1; retried = 0; dead = 0
                } else {
                    store.markDead(item.id, "permanent (${r.statusCode}): ${r.message}")
                    config.onDeadItems?.invoke(listOf(item))
                    if (item.lane == OutboxLane.LARGE) config.onLargeItemSettled?.invoke(item, false)
                    synced = 0; retried = 0; dead = 1
                }
        }
        return Quad(synced, retried, dead, rateLimited)
    }

    /** 429 → long [Outcome.RateLimited] backoff (never dead-letters, doesn't burn
     *  the max-attempts budget); other transients → jittered retry or dead at max attempts. */
    private fun classifyTransient(
        r: SendResult.Transient,
        nextAttempt: Int,
        now: Long,
    ): Outcome =
        if (r.statusCode == 429) {
            Outcome.RateLimited(now + config.rateLimitBackoffMs + Random.nextLong(0, config.rateLimitJitterMs + 1))
        } else if (nextAttempt >= config.maxAttempts) {
            Outcome.Dead("max attempts (${r.statusCode}): ${r.message}")
        } else {
            Outcome.Retry(backoffUntil(nextAttempt, now))
        }

    private data class Quad(val synced: Int, val retried: Int, val dead: Int, val rateLimitedUntil: Long?)

    private fun backoffUntil(attempt: Int, now: Long): Long {
        val max = min(config.backoffCeilingMs, 1L shl attempt)
        return now + Random.nextLong(0, max + 1)
    }

    private fun mergeSync(items: List<OutboxItem>): ByteArray {
        val payloads = items.map { JSON.decodeFromString(SyncPayload.serializer(), it.payload.decodeToString()) }
        val merged = SyncPayload(
            clientVersion = payloads.first().clientVersion,
            sourceSystem = payloads.first().sourceSystem,
            cursor = payloads.mapNotNull { it.cursor }.maxByOrNull { it },
            records = payloads.flatMap { it.records ?: emptyList() }.takeIf { it.isNotEmpty() },
            examinations = payloads.flatMap { it.examinations ?: emptyList() }.takeIf { it.isNotEmpty() },
        )
        return JSON.encodeToString(SyncPayload.serializer(), merged).encodeToByteArray()
    }

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    }
}
