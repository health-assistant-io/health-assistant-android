package io.healthassistant.android.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import io.healthassistant.android.data.cache.OutboxDao
import io.healthassistant.android.data.cache.OutboxEntity
import io.healthassistant.shared.sync.OutboxLane
import io.healthassistant.shared.sync.OutboxStatus
import kotlinx.coroutines.flow.first
import java.io.File

private val Context.dbMigratorDataStore: DataStore<Preferences> by preferencesDataStore(name = "ha_db_migrator")

/**
 * Phase C — the one-shot plaintext → SQLCipher migration. MUST run before the
 * encrypted Room database is opened (SQLCipher cannot read a plaintext file), so
 * [migrateIfNeeded] deletes the old cache file + reads the old outbox via the
 * platform `SQLiteDatabase` (no Room) and only resolves the encrypted DAO
 * through [outboxDaoProvider] AFTER the plaintext cache is gone.
 *
 * What it migrates:
 * - **Outbox** (`ha_outbox.db`, authoritative): every row is read from the old
 *   plaintext file + re-inserted into the encrypted Room `outbox` table. Pending
 *   health reads are preserved (no re-sync storm, no lost data). The plaintext
 *   file is deleted **only after** the rows are durably inserted — a corrupt or
 *   short-schema file, an unknown lane/status, or an insert failure leaves the
 *   file in place and does not mark the migration done, so the next launch
 *   retries. Losing the authoritative queue is worse than retrying.
 * - **Observation cache** (`ha_observations.db`, non-authoritative): the old
 *   plaintext file is deleted — it re-populates from the bridge / Health
 *   Connect on the next read.
 *
 * An unknown lane/status enum fails the whole migration (the row stays on disk)
 * rather than skipping it: a skipped row would be a silent data loss. A missing
 * old outbox file is a success (fresh install).
 *
 * Guarded by a DataStore flag so it runs exactly once after a clean copy.
 */
object DatabaseMigrator {
    internal const val OLD_OUTBOX = "ha_outbox.db"
    private const val OLD_CACHE = "ha_observations.db"
    private const val TAG = "DatabaseMigrator"

    private val DONE = booleanPreferencesKey("encrypted_v1_done")

    /**
     * Run the migration if it hasn't run yet. [outboxDaoProvider] is resolved
     * lazily (only once the plaintext cache is gone) so Room never opens a
     * plaintext file with SQLCipher. Safe to call on every launch — the
     * DataStore guard makes it a no-op after the first clean copy; a failed
     * copy is retried on the next launch.
     */
    suspend fun migrateIfNeeded(
        context: Context,
        dataStore: DataStore<Preferences> = context.applicationContext.dbMigratorDataStore,
        outboxDaoProvider: suspend () -> OutboxDao,
    ) {
        if (dataStore.data.first()[DONE] == true) return

        // 1. Drop the plaintext cache BEFORE Room opens it (non-authoritative).
        deleteOldCacheFiles(context)

        // 2. Copy the plaintext outbox (authoritative). Delete it only after the
        //    rows are safely in the encrypted store.
        val oldOutbox = context.getDatabasePath(OLD_OUTBOX)
        if (oldOutbox.exists()) {
            val rows =
                try {
                    readOldOutbox(oldOutbox)
                } catch (e: Exception) {
                    warn("read", e)
                    return
                }
            try {
                if (rows.isNotEmpty()) outboxDaoProvider().upsertAll(rows)
            } catch (e: Exception) {
                warn("insert", e)
                return
            }
            oldOutbox.delete()
            File("${oldOutbox.path}-journal").delete()
        }

        // 3. Only a complete copy (or no old file) marks the migration done.
        dataStore.edit { it[DONE] = true }
    }

    /** True once the one-shot migration completed cleanly (test seam). */
    internal suspend fun isDone(dataStore: DataStore<Preferences>): Boolean = dataStore.data.first()[DONE] == true

    /** Read every row from the old plaintext outbox. The caller owns deletion. */
    private fun readOldOutbox(file: File): List<OutboxEntity> {
        val rows = mutableListOf<OutboxEntity>()
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db
                .rawQuery(
                    "SELECT id, method, path, payload, lane, content_ref, status, attempts, next_attempt_at, created_at, dead_reason FROM outbox",
                    null,
                ).use { c ->
                    while (c.moveToNext()) {
                        rows +=
                            OutboxEntity(
                                id = c.getString(0),
                                method = c.getString(1),
                                path = c.getString(2),
                                payload = c.getBlob(3),
                                lane = OutboxLane.valueOf(c.getString(4)),
                                contentRef = c.getString(5),
                                status = OutboxStatus.valueOf(c.getString(6)),
                                attempts = c.getInt(7),
                                nextAttemptAt = c.getLong(8),
                                createdAt = c.getLong(9),
                                deadReason = c.getString(10),
                            )
                    }
                }
        }
        return rows
    }

    /** Log a non-PHI warning: exception class only, never row content. */
    private fun warn(
        stage: String,
        e: Exception,
    ) {
        Log.w(TAG, "plaintext outbox migration $stage failed (${e.javaClass.simpleName}); keeping the file for the next launch")
    }

    /** The observation cache is non-authoritative — drop the plaintext file. */
    private fun deleteOldCacheFiles(context: Context) {
        listOf(OLD_CACHE, "$OLD_CACHE-wal", "$OLD_CACHE-shm", "$OLD_CACHE-journal").forEach { name ->
            context.getDatabasePath(name).delete()
        }
    }
}
