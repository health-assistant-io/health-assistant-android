package io.healthassistant.android.ui

import io.healthassistant.bridge.Allergy
import io.healthassistant.bridge.ClinicalEvent
import io.healthassistant.bridge.Medication
import io.healthassistant.bridge.Vaccine
import io.healthassistant.shared.data.cache.CacheDomain
import io.healthassistant.shared.data.cache.CacheMetaState
import io.healthassistant.shared.data.cache.CacheMetaStore
import io.healthassistant.shared.data.cache.CacheRefreshMeta
import io.healthassistant.shared.data.cache.CachedAllergyRow
import io.healthassistant.shared.data.cache.CachedClinicalEventRow
import io.healthassistant.shared.data.cache.CachedMedicationRow
import io.healthassistant.shared.data.cache.CachedVaccineRow
import io.healthassistant.shared.data.cache.ClinicalRecordCache
import io.healthassistant.shared.data.cache.ClinicalRecordCacheMapper
import io.healthassistant.shared.data.repository.ClinicalRecordGateway
import io.healthassistant.shared.data.repository.ClinicalRecordRepository
import io.healthassistant.shared.data.repository.ConnectivityProvider
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncSender
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonPrimitive

/** Test doubles for the medication/allergy view-model gate (BUG-012): the
 *  repositories' collaborators plus a recording [SyncSender]. */
internal class FakeClinicalRecordCache : ClinicalRecordCache {
    private val meds = MutableStateFlow<List<CachedMedicationRow>>(emptyList())
    private val allergies = MutableStateFlow<List<CachedAllergyRow>>(emptyList())

    override suspend fun storeMedications(rows: List<CachedMedicationRow>) = upsert(meds, rows) { it.id }

    override suspend fun storeMedicationsSynced(
        rows: List<CachedMedicationRow>,
        meta: CacheRefreshMeta,
    ) = storeMedications(rows)

    override suspend fun reconcileMedications(ids: List<String>) {
        meds.value = meds.value.filter { it.id in ids }
    }

    override suspend fun deleteMedication(id: String) {
        meds.value = meds.value.filterNot { it.id == id }
    }

    override fun observeMedications(): Flow<List<Medication>> = meds.asStateFlow().map { it.map(ClinicalRecordCacheMapper::toModel) }

    override suspend fun storeAllergies(rows: List<CachedAllergyRow>) = upsert(allergies, rows) { it.id }

    override suspend fun storeAllergiesSynced(
        rows: List<CachedAllergyRow>,
        meta: CacheRefreshMeta,
    ) = storeAllergies(rows)

    override suspend fun reconcileAllergies(ids: List<String>) {
        allergies.value = allergies.value.filter { it.id in ids }
    }

    override suspend fun deleteAllergy(id: String) {
        allergies.value = allergies.value.filterNot { it.id == id }
    }

    override fun observeAllergies(): Flow<List<Allergy>> = allergies.asStateFlow().map { it.map(ClinicalRecordCacheMapper::toModel) }

    override suspend fun storeVaccines(rows: List<CachedVaccineRow>) = Unit

    override suspend fun storeVaccinesSynced(
        rows: List<CachedVaccineRow>,
        meta: CacheRefreshMeta,
    ) = Unit

    override suspend fun reconcileVaccines(ids: List<String>) = Unit

    override suspend fun deleteVaccine(id: String) = Unit

    override fun observeVaccines(): Flow<List<Vaccine>> = MutableStateFlow<List<Vaccine>>(emptyList()).asStateFlow()

    override suspend fun storeClinicalEvents(rows: List<CachedClinicalEventRow>) = Unit

    override suspend fun storeClinicalEventsSynced(
        rows: List<CachedClinicalEventRow>,
        meta: CacheRefreshMeta,
    ) = Unit

    override suspend fun reconcileClinicalEvents(ids: List<String>) = Unit

    override suspend fun deleteClinicalEvent(id: String) = Unit

    override fun observeClinicalEvents(): Flow<List<ClinicalEvent>> = MutableStateFlow<List<ClinicalEvent>>(emptyList()).asStateFlow()

    override suspend fun applyMedicationDeltas(rows: List<io.healthassistant.shared.data.cache.MedicationDeltaRow>) = Unit

    override suspend fun applyAllergyDeltas(rows: List<io.healthassistant.shared.data.cache.AllergyDeltaRow>) = Unit

    override suspend fun applyVaccineDeltas(rows: List<io.healthassistant.shared.data.cache.VaccineDeltaRow>) = Unit

    override suspend fun applyClinicalEventDeltas(rows: List<io.healthassistant.shared.data.cache.ClinicalEventDeltaRow>) = Unit

    override suspend fun clear() {
        meds.value = emptyList()
        allergies.value = emptyList()
    }

    private fun <T> upsert(
        flow: MutableStateFlow<List<T>>,
        rows: List<T>,
        idOf: (T) -> String,
    ) {
        val byId = flow.value.associateBy(idOf).toMutableMap()
        rows.forEach { byId[idOf(it)] = it }
        flow.value = byId.values.toList()
    }
}

internal class FakeClinicalRecordGateway(
    var medications: List<Medication> = emptyList(),
    var allergies: List<Allergy> = emptyList(),
) : ClinicalRecordGateway {
    override suspend fun medications(limit: Int): List<Medication> = medications

    override suspend fun allergies(limit: Int): List<Allergy> = allergies

    override suspend fun vaccines(limit: Int): List<Vaccine> = emptyList()

    override suspend fun clinicalEvents(limit: Int): List<ClinicalEvent> = emptyList()
}

internal class FakeCacheMetaStore : CacheMetaStore {
    override suspend fun recordRefresh(meta: CacheRefreshMeta) = Unit

    override fun observe(domain: CacheDomain): Flow<CacheMetaState?> = MutableStateFlow<CacheMetaState?>(null).asStateFlow()

    override fun observeAll(): Flow<List<CacheMetaState>> = MutableStateFlow<List<CacheMetaState>>(emptyList()).asStateFlow()

    override suspend fun clearDomain(domain: CacheDomain) = Unit

    override suspend fun clear() = Unit
}

internal class RecordingSender(
    var result: SendResult = SendResult.Success(),
    private val onSend: (() -> Unit)? = null,
) : SyncSender {
    val calls = mutableListOf<Triple<String, String, ByteArray>>()

    override suspend fun send(
        method: String,
        path: String,
        body: ByteArray,
    ): SendResult {
        calls += Triple(method, path, body)
        onSend?.invoke()
        return result
    }
}

internal fun testClinicalRecordRepository(
    cache: ClinicalRecordCache,
    gateway: ClinicalRecordGateway,
    online: Boolean,
) = ClinicalRecordRepository(cache, gateway, ConnectivityProvider { online }, FakeCacheMetaStore())

internal fun medicationModel(
    id: String,
    name: String,
    frequency: kotlinx.serialization.json.JsonElement? = null,
): Medication =
    Medication(
        id = id,
        status = "ACTIVE",
        code = mapOf("text" to JsonPrimitive(name)),
        frequency = frequency,
    )

internal fun allergyModel(
    id: String,
    name: String,
): Allergy = Allergy(id = id, clinicalStatus = "ACTIVE", code = mapOf("text" to JsonPrimitive(name)))

internal fun medicationRow(
    id: String,
    name: String,
): CachedMedicationRow = ClinicalRecordCacheMapper.toRow(medicationModel(id, name))

internal fun medicationRow(
    id: String,
    name: String,
    frequencyJson: String,
): CachedMedicationRow =
    ClinicalRecordCacheMapper.toRow(
        medicationModel(
            id,
            name,
            kotlinx.serialization.json.Json
                .parseToJsonElement(frequencyJson),
        ),
    )

internal fun allergyRow(
    id: String,
    name: String,
): CachedAllergyRow = ClinicalRecordCacheMapper.toRow(allergyModel(id, name))
