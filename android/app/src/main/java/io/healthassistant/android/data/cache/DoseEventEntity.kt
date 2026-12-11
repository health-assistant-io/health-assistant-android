package io.healthassistant.android.data.cache

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Query
import androidx.room.Upsert
import io.healthassistant.shared.doses.DoseSyncState
import io.healthassistant.shared.doses.LocalDoseRow
import kotlinx.coroutines.flow.Flow

/**
 * W2.2.1 — the on-device mirror of a server `medication_dose_event` row. The
 * primary key is the connection + the outbox id (`client_uuid`), so a replay or
 * a second tap with the same id updates one row instead of creating a second.
 * `syncState` is the local outbox projection (`PENDING`/`SYNCED`/`DEAD_LETTER`);
 * the outbox remains the transport truth.
 */
@Entity(
    tableName = "dose_event",
    primaryKeys = ["connectionId", "clientUuid"],
    indices = [Index(value = ["connectionId", "syncState"])],
)
data class DoseEventEntity(
    val connectionId: String,
    val clientUuid: String,
    val medicationId: String,
    val scheduledAtMs: Long,
    val scheduledLocalKey: String?,
    val scheduledZoneId: String?,
    val status: String,
    val takenAtMs: Long?,
    val skippedAtMs: Long?,
    val snoozedUntilMs: Long?,
    val actor: String?,
    val source: String,
    val note: String?,
    @ColumnInfo(name = "syncState") val syncState: String,
    val deadReason: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

/** Entity ⇄ the shared [LocalDoseRow] (no Room types leak into `shared`). */
fun DoseEventEntity.toLocalDoseRow() =
    LocalDoseRow(
        clientUuid = clientUuid,
        connectionId = connectionId,
        medicationId = medicationId,
        scheduledAtMs = scheduledAtMs,
        scheduledLocalKey = scheduledLocalKey,
        scheduledZoneId = scheduledZoneId,
        status = status,
        takenAtMs = takenAtMs,
        skippedAtMs = skippedAtMs,
        snoozedUntilMs = snoozedUntilMs,
        actor = actor,
        source = source,
        note = note,
        syncState = runCatching { DoseSyncState.valueOf(syncState) }.getOrDefault(DoseSyncState.PENDING),
        deadReason = deadReason,
        createdAtMs = createdAtMs,
        updatedAtMs = updatedAtMs,
    )

/** Entity ⇄ the shared [LocalDoseRow]. */
fun LocalDoseRow.toEntity() =
    DoseEventEntity(
        connectionId = connectionId,
        clientUuid = clientUuid,
        medicationId = medicationId,
        scheduledAtMs = scheduledAtMs,
        scheduledLocalKey = scheduledLocalKey,
        scheduledZoneId = scheduledZoneId,
        status = status,
        takenAtMs = takenAtMs,
        skippedAtMs = skippedAtMs,
        snoozedUntilMs = snoozedUntilMs,
        actor = actor,
        source = source,
        note = note,
        syncState = syncState.name,
        deadReason = deadReason,
        createdAtMs = createdAtMs,
        updatedAtMs = updatedAtMs,
    )

@Dao
interface DoseEventDao {
    @Upsert
    suspend fun upsert(entity: DoseEventEntity)

    @Query("SELECT * FROM dose_event WHERE connectionId = :connectionId AND clientUuid = :clientUuid")
    suspend fun get(
        connectionId: String,
        clientUuid: String,
    ): DoseEventEntity?

    @Query("SELECT * FROM dose_event WHERE connectionId = :connectionId AND syncState = 'PENDING'")
    suspend fun pending(connectionId: String): List<DoseEventEntity>

    @Query("SELECT * FROM dose_event WHERE connectionId = :connectionId ORDER BY scheduledAtMs DESC")
    suspend fun all(connectionId: String): List<DoseEventEntity>

    @Query("SELECT * FROM dose_event WHERE connectionId = :connectionId ORDER BY scheduledAtMs DESC")
    fun observe(connectionId: String): Flow<List<DoseEventEntity>>

    @Query(
        "UPDATE dose_event SET syncState = :state, deadReason = :deadReason, updatedAtMs = :updatedAtMs " +
            "WHERE connectionId = :connectionId AND clientUuid = :clientUuid",
    )
    suspend fun setSyncState(
        connectionId: String,
        clientUuid: String,
        state: String,
        deadReason: String?,
        updatedAtMs: Long,
    )

    @Query("SELECT COUNT(*) FROM dose_event WHERE connectionId = :connectionId")
    suspend fun count(connectionId: String): Int

    @Query("DELETE FROM dose_event WHERE connectionId = :connectionId")
    suspend fun clearAll(connectionId: String)
}
