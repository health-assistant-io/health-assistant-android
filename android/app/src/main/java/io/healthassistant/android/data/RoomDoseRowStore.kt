package io.healthassistant.android.data

import io.healthassistant.android.data.cache.DoseEventDao
import io.healthassistant.android.data.cache.toEntity
import io.healthassistant.android.data.cache.toLocalDoseRow
import io.healthassistant.shared.doses.DoseRowStore
import io.healthassistant.shared.doses.DoseSyncState
import io.healthassistant.shared.doses.LocalDoseRow

/**
 * W2.2.1 — the Room-backed [DoseRowStore]. Reads/writes are scoped by the
 * active connection id, so a connection switch can never surface another
 * patient's dose rows.
 */
class RoomDoseRowStore(
    private val dao: DoseEventDao,
) : DoseRowStore {
    override suspend fun upsert(row: LocalDoseRow) = dao.upsert(row.toEntity())

    override suspend fun get(
        connectionId: String,
        clientUuid: String,
    ): LocalDoseRow? = dao.get(connectionId, clientUuid)?.toLocalDoseRow()

    override suspend fun pending(connectionId: String): List<LocalDoseRow> = dao.pending(connectionId).map { it.toLocalDoseRow() }

    override suspend fun all(connectionId: String): List<LocalDoseRow> = dao.all(connectionId).map { it.toLocalDoseRow() }

    override suspend fun markSyncState(
        connectionId: String,
        clientUuid: String,
        state: DoseSyncState,
        deadReason: String?,
        updatedAtMs: Long,
    ) = dao.setSyncState(connectionId, clientUuid, state.name, deadReason, updatedAtMs)
}
