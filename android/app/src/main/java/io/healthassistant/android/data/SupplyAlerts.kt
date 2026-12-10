package io.healthassistant.android.data

import android.content.Context
import io.healthassistant.android.data.cache.DoseEventDao
import io.healthassistant.android.data.cache.MedicationSupplyDao
import io.healthassistant.android.data.cache.toLocalDoseRow
import io.healthassistant.android.data.cache.toMedicationSupply
import io.healthassistant.android.work.SyncNotifications
import io.healthassistant.shared.doses.SupplyEstimator

/**
 * W2.2.4 — one low-supply check after a Taken action. The estimate is the
 * user's count minus every taken dose since the count was set (one dose = one
 * unit), and the reminder fires once when it reaches the threshold. Nothing is
 * sent to the server; the notification is local and carries only a count.
 */
object SupplyAlerts {
    suspend fun maybeNotify(
        context: Context,
        supplyDao: MedicationSupplyDao,
        doseDao: DoseEventDao,
        connectionId: String,
        medicationId: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val supply = supplyDao.get(connectionId, medicationId)?.toMedicationSupply() ?: return
        if (supply.count == null || supply.lowThreshold == null) return
        val rows = doseDao.all(connectionId).map { it.toLocalDoseRow() }
        val takenSince = SupplyEstimator.takenSince(rows, medicationId, supply.countedAtMs)
        val estimate = SupplyEstimator.estimate(supply.count, takenSince) ?: return
        if (!SupplyEstimator.shouldNotify(estimate, supply.lowThreshold, supply.notifiedAtMs)) return
        SyncNotifications.postLowSupply(context, estimate)
        supplyDao.markNotified(connectionId, medicationId, nowMs)
    }
}
