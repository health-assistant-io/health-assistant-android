package io.healthassistant.android.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import io.healthassistant.android.data.cache.OutboxDao
import kotlinx.coroutines.flow.first

private val Context.legacyOutboxBackfillDataStore: DataStore<Preferences> by preferencesDataStore(name = "ha_outbox_backfill")
private val DONE = booleanPreferencesKey("legacy_connection_backfilled")

/**
 * One-time patient stamp for outbox rows written before the queue carried a
 * `connectionId`.
 *
 * The drain never guesses a patient: an unscoped row is dead-lettered
 * `connection_unknown`. That is only safe to override when the device has
 * exactly one saved connection, because then the row can belong to no other
 * patient. The stamp runs once, at the v13 migration boundary: the persisted
 * flag means a later launch with a different connection set can never retarget
 * a row that was already queued or dead-lettered.
 *
 * [dao] and [connectionIds] are resolved only when the flag is unset, so a
 * launch after the stamp never constructs the encrypted database or reads the
 * Keystore credential store for it.
 */
object OutboxConnectionBackfill {
    suspend fun runOnce(
        context: Context,
        dao: () -> OutboxDao,
        connectionIds: () -> Collection<String>,
        dataStore: DataStore<Preferences> = context.applicationContext.legacyOutboxBackfillDataStore,
    ): Int {
        if (dataStore.data.first()[DONE] == true) return 0
        val distinct = connectionIds().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val stamped = if (distinct.size == 1) dao().assignConnectionToUnscoped(distinct.single()) else 0
        dataStore.edit { it[DONE] = true }
        return stamped
    }
}
