package io.healthassistant.android.data.cache

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Query
import androidx.room.Upsert
import io.healthassistant.shared.doses.MedicationSupply
import kotlinx.coroutines.flow.Flow

/**
 * W2.2.4 — a medication's optional supply count + low-supply threshold. Stored
 * only on the device (the bridge has no supply field yet), scoped by connection
 * so one patient's supply can never surface under another.
 */
@Entity(tableName = "medication_supply", primaryKeys = ["connectionId", "medicationId"])
data class MedicationSupplyEntity(
    val connectionId: String,
    val medicationId: String,
    val supplyCount: Int?,
    val lowThreshold: Int?,
    val countedAtMs: Long,
    val notifiedAtMs: Long?,
)

fun MedicationSupplyEntity.toMedicationSupply() =
    MedicationSupply(
        medicationId = medicationId,
        count = supplyCount,
        lowThreshold = lowThreshold,
        countedAtMs = countedAtMs,
        notifiedAtMs = notifiedAtMs,
    )

@Dao
interface MedicationSupplyDao {
    @Upsert
    suspend fun upsert(entity: MedicationSupplyEntity)

    @Query("SELECT * FROM medication_supply WHERE connectionId = :connectionId AND medicationId = :medicationId")
    suspend fun get(
        connectionId: String,
        medicationId: String,
    ): MedicationSupplyEntity?

    @Query("SELECT * FROM medication_supply WHERE connectionId = :connectionId")
    fun observe(connectionId: String): Flow<List<MedicationSupplyEntity>>

    @Query("DELETE FROM medication_supply WHERE connectionId = :connectionId AND medicationId = :medicationId")
    suspend fun delete(
        connectionId: String,
        medicationId: String,
    )

    @Query(
        "UPDATE medication_supply SET notifiedAtMs = :notifiedAtMs " +
            "WHERE connectionId = :connectionId AND medicationId = :medicationId",
    )
    suspend fun markNotified(
        connectionId: String,
        medicationId: String,
        notifiedAtMs: Long,
    )

    @Query("DELETE FROM medication_supply WHERE connectionId = :connectionId")
    suspend fun clearAll(connectionId: String)
}
