package io.healthassistant.android.data

import io.healthassistant.android.data.cache.MedicationSupplyDao
import io.healthassistant.android.data.cache.MedicationSupplyEntity
import io.healthassistant.android.data.cache.toMedicationSupply
import io.healthassistant.shared.doses.MedicationSupply
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * W2.2.4 — the Room-backed, connection-scoped supply store. The bridge has no
 * supply field yet, so this row is device-local; the follow-up is a server-side
 * field (see docs). A count or threshold left blank clears the row.
 */
class RoomSupplyStore(
    private val dao: MedicationSupplyDao,
    private val connectionId: String,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    fun observe(): Flow<List<MedicationSupply>> = dao.observe(connectionId).map { rows -> rows.map { it.toMedicationSupply() } }

    suspend fun get(medicationId: String): MedicationSupply? = dao.get(connectionId, medicationId)?.toMedicationSupply()

    /** A new count (or threshold) re-anchors the estimate and clears the "already reminded" marker. */
    suspend fun save(
        medicationId: String,
        count: Int?,
        lowThreshold: Int?,
    ) {
        if (count == null && lowThreshold == null) {
            dao.delete(connectionId, medicationId)
            return
        }
        val existing = dao.get(connectionId, medicationId)
        val countChanged = existing == null || existing.supplyCount != count
        dao.upsert(
            MedicationSupplyEntity(
                connectionId = connectionId,
                medicationId = medicationId,
                supplyCount = count?.coerceAtLeast(0),
                lowThreshold = lowThreshold?.coerceAtLeast(0),
                countedAtMs = if (countChanged) clock() else existing.countedAtMs,
                notifiedAtMs = if (countChanged) null else existing.notifiedAtMs,
            ),
        )
    }

    suspend fun markNotified(medicationId: String) = dao.markNotified(connectionId, medicationId, clock())
}
