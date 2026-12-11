package io.healthassistant.android.data

import io.healthassistant.android.data.cache.OutboxDao

/**
 * One-time patient stamp for outbox rows written before the queue carried a
 * `connectionId`.
 *
 * The drain never guesses a patient: an unscoped row is dead-lettered
 * `connection_unknown`. That is only safe to override when the device has
 * exactly one saved connection, because then the row can belong to no other
 * patient. With zero or several connections the row stays unscoped and keeps
 * its explicit dead-letter reason.
 */
object OutboxConnectionBackfill {
    suspend fun backfill(
        dao: OutboxDao,
        connectionIds: Collection<String>,
    ): Int {
        val distinct = connectionIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (distinct.size != 1) return 0
        return dao.assignConnectionToUnscoped(distinct.single())
    }
}
