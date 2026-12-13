package io.healthassistant.android.monitoring

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.healthconnect.RawSample
import io.healthassistant.shared.source.HcAvailability
import io.healthassistant.shared.source.HcErrorClass
import io.healthassistant.shared.source.HcTypeHealth
import io.healthassistant.shared.sync.OutboxLane
import io.healthassistant.shared.sync.OutboxStore
import io.healthassistant.shared.sync.SyncOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

private val Context.syncMonitorDataStore: DataStore<Preferences> by preferencesDataStore(name = "ha_sync_monitor")

/**
 * Phase C gate: the observable monitoring state (plan §2.5). Exposes a
 * `StateFlow<SyncMonitor>` that the Compose Monitoring screen collects. Reads
 * the live outbox (pending + dead letters) via [refresh] and tracks cumulative
 * per-type synced counts + last-pass status across restarts in DataStore.
 *
 * The enhanced [io.healthassistant.android.work.SyncWorker] (Phase D) calls
 * [recordSyncResult] after each drain; the Monitoring screen's "Sync now" calls
 * [refresh] for an up-to-the-moment outbox snapshot.
 *
 * @param sourceIds the registered sources to report (initially just Health Connect).
 */
class SyncMonitorRepository(
    context: Context,
    private val outbox: OutboxStore,
    private val sourceIds: List<SourceDescriptor> = listOf(SourceDescriptor.HEALTH_CONNECT),
) {
    private val store = context.applicationContext.syncMonitorDataStore
    private val _monitor = MutableStateFlow(SyncMonitor())
    val monitor: StateFlow<SyncMonitor> = _monitor.asStateFlow()

    /** True until the first non-zero outcome of the current pass; the first one
     *  replaces the previous pass's warning, later batches merge into it. */
    private var outcomePassStarted = true

    init {
        _monitor.value =
            SyncMonitor(
                sources =
                    sourceIds.map { desc ->
                        SourceState(
                            sourceId = desc.id,
                            displayName = desc.displayName,
                            available = false,
                            permissionsGranted = false,
                        )
                    },
            )
    }

    /** Refresh the outbox-derived parts of the snapshot (pending/dead). The
     *  dead-letter list is capped (payload-free previews) so a backlog of tens
     *  of thousands of failed items can't flood memory or the UI. */
    suspend fun refresh() {
        val pending = outbox.pendingCount(OutboxLane.DEFAULT) + outbox.pendingCount(OutboxLane.LARGE)
        val deadCount = outbox.deadLetterCount()
        val deadSummaries =
            outbox.deadLetterPreviews(DEAD_PREVIEW_LIMIT).map {
                DeadLetterSummary(
                    id = it.id,
                    method = it.method,
                    path = it.path,
                    attempts = it.attempts,
                    reason = it.deadReason,
                )
            }
        val prefs = store.data.first()
        val persistedOutcome =
            if (_monitor.value.lastOutcome == null) {
                prefs[lastOutcomeKey]?.let { text ->
                    runCatching { json.decodeFromString(SyncOutcome.serializer(), text) }.getOrNull()
                }
            } else {
                _monitor.value.lastOutcome
            }
        update {
            it.copy(
                outboxPending = pending,
                outboxDeadLettered = deadCount,
                deadLetters = deadSummaries,
                lastOutcome = persistedOutcome,
                lastOutcomeAtMs = if (it.lastOutcome == null) prefs[lastOutcomeAtKey] else it.lastOutcomeAtMs,
            )
        }
    }

    /**
     * Record the outcome of one sync pass for [sourceId]. Adds [perTypeSynced] to
     * the cumulative per-type counts, sets [status], and advances
     * [SourceState.lastSyncAt] only when the pass genuinely succeeded — an error
     * or a skipped read leaves the last-successful stamp where it was, so the
     * Home chip cannot report a failed pass as "Up to date".
     * Called by the enhanced SyncWorker (Phase D) after each drain.
     */
    suspend fun recordSyncResult(
        sourceId: String,
        perTypeSynced: Map<HcType, Int>,
        status: SyncStatus,
    ) {
        val now = System.currentTimeMillis()
        val prefs = store.data.first()
        val sources =
            sourceIds.map { desc ->
                if (desc.id != sourceId) {
                    currentSource(desc, prefs)
                } else {
                    val current = currentSource(desc, prefs)
                    val mergedCounts =
                        HcType.entries.associateWith { type ->
                            (current.totalSyncedPerType[type] ?: 0) + (perTypeSynced[type] ?: 0)
                        }
                    current.copy(
                        totalSyncedPerType = mergedCounts,
                        lastSyncAt = if (status.isSuccess) now else current.lastSyncAt,
                        lastSyncStatus = status,
                    )
                }
            }
        persistCounts(sources, prefs)
        if (status is SyncStatus.Reading || status is SyncStatus.Syncing) outcomePassStarted = true
        update { it.copy(sources = sources) }
    }

    /** Persist the server's non-zero `/sync` ingest counters. A pass can send
     *  several batches, so its batches merge; the first non-zero outcome of a
     *  newer pass replaces the stored warning. An all-zero outcome never erases
     *  a warning the user has not acknowledged yet. */
    suspend fun recordSyncOutcome(outcome: SyncOutcome) {
        if (outcome.isEmpty) return
        val now = System.currentTimeMillis()
        val previous = _monitor.value.lastOutcome
        val merged = if (outcomePassStarted || previous == null) outcome else previous.plus(outcome)
        outcomePassStarted = false
        store.edit { prefs ->
            prefs[lastOutcomeKey] = json.encodeToString(SyncOutcome.serializer(), merged)
            prefs[lastOutcomeAtKey] = now
        }
        update { it.copy(lastOutcome = merged, lastOutcomeAtMs = now) }
    }

    /** The user acknowledged the server report: stop showing it. */
    suspend fun acknowledgeOutcome() {
        store.edit { prefs ->
            prefs.remove(lastOutcomeKey)
            prefs.remove(lastOutcomeAtKey)
        }
        update { it.copy(lastOutcome = null, lastOutcomeAtMs = null) }
    }

    /** Persist the per-type read health from one read pass, merging with the
     *  stored values so a success keeps the last error and vice versa. */
    suspend fun recordTypeHealth(
        sourceId: String,
        health: Map<HcType, HcTypeHealth>,
    ) {
        if (health.isEmpty()) return
        val prefs = store.data.first()
        val sources =
            sourceIds.map { desc ->
                if (desc.id != sourceId) {
                    currentSource(desc, prefs)
                } else {
                    val current = currentSource(desc, prefs)
                    val merged = current.typeHealth.toMutableMap()
                    health.forEach { (type, observed) ->
                        val prev = merged[type] ?: HcTypeHealth()
                        merged[type] = prev.afterRead(observed)
                    }
                    current.copy(typeHealth = merged)
                }
            }
        persistTypeHealth(sources)
        update { it.copy(sources = sources) }
    }

    /** Merge the latest readings observed this pass into the snapshot (keeps the
     *  newest per type across passes) and persist each sample's instant so the
     *  data-quality screen can report a last sample after a restart. */
    suspend fun reportLatestReadings(
        sourceId: String = sourceIds.first().id,
        readings: Map<HcType, RawSample>,
    ) {
        if (readings.isEmpty()) return
        val parsed = readings.mapNotNull { (type, sample) -> sampleTimestampMs(sample)?.let { type to it } }.toMap()
        if (parsed.isNotEmpty()) {
            val prefs = store.data.first()
            val sources =
                sourceIds.map { desc ->
                    if (desc.id != sourceId) {
                        currentSource(desc, prefs)
                    } else {
                        val current = currentSource(desc, prefs)
                        val merged = current.lastSampleAt.toMutableMap()
                        parsed.forEach { (type, at) ->
                            val existing = merged[type]
                            if (existing == null || at > existing) merged[type] = at
                        }
                        current.copy(lastSampleAt = merged)
                    }
                }
            store.edit { ed ->
                parsed.forEach { (type, at) -> ed[lastSampleKey(sourceId, type)] = at }
            }
            update { it.copy(sources = sources) }
        }
        update { monitor ->
            val merged = monitor.latestReadings.toMutableMap()
            readings.forEach { (type, sample) ->
                val existing = merged[type]
                merged[type] = if (existing != null && (existing.timestamp ?: "") >= (sample.timestamp ?: "")) existing else sample
            }
            monitor.copy(latestReadings = merged)
        }
    }

    private fun sampleTimestampMs(sample: RawSample): Long? =
        sample.timestamp?.let {
            runCatching {
                java.time.Instant
                    .parse(it)
                    .toEpochMilli()
            }.getOrNull()
        }

    /** Set/clear the human-readable label of the date range being read right now. */
    suspend fun reportReadingWindow(label: String?) {
        update { it.copy(readingWindow = label) }
    }

    /** Drop the entire outbox (Phase G "Clear outbox") + reset the progress snapshot. */
    suspend fun clearOutbox() {
        outbox.clear()
        clearProgress()
        refresh()
    }

    /** Revive a dead-letter item back to PENDING (Phase F dead-letter retry),
     *  then refresh the snapshot so the dashboard updates. */
    suspend fun retryDeadLetter(id: String) {
        outbox.revive(id)
        refresh()
    }

    /** Revive every dead-letter item back to PENDING (bulk "Try all again"),
     *  then refresh the snapshot. One SQL statement regardless of backlog size. */
    suspend fun retryAllDeadLetters() {
        outbox.reviveAll()
        refresh()
    }

    /** Mark the start of a drain pass with the backlog [total]. */
    suspend fun beginProgress(total: Int) {
        update {
            it.copy(
                progress =
                    SyncProgress(
                        active = true,
                        processed = 0,
                        total = total,
                        perTypeSynced = emptyMap(),
                        perTypeFailed = emptyMap(),
                    ),
            )
        }
    }

    /** Update the live progress of the active drain pass. */
    suspend fun reportProgress(
        processed: Int,
        total: Int,
        remaining: Int,
        perTypeSynced: Map<HcType, Int>,
        perTypeFailed: Map<HcType, Int>,
    ) {
        update {
            it.copy(
                outboxPending = remaining,
                progress =
                    it.progress?.copy(
                        processed = processed,
                        total = total,
                        perTypeSynced = perTypeSynced,
                        perTypeFailed = perTypeFailed,
                    ) ?: SyncProgress(true, processed, total, perTypeSynced, perTypeFailed),
            )
        }
    }

    /** Mark the drain pass finished (clears the active flag). */
    suspend fun endProgress(
        perTypeSynced: Map<HcType, Int>,
        perTypeFailed: Map<HcType, Int>,
    ) {
        update {
            it.copy(
                progress = it.progress?.copy(active = false, perTypeSynced = perTypeSynced, perTypeFailed = perTypeFailed),
            )
        }
    }

    /** Drop the progress snapshot entirely (back to idle). */
    suspend fun clearProgress() {
        update { it.copy(progress = null) }
    }

    /** Mark a source's availability / permission state (probed from the UI).
     *  Persisted so the worker's frequent recordSyncResult calls (which rebuild
     *  the source list) don't reset a known-good "Connected" back to false. */
    suspend fun setSourceAvailability(
        sourceId: String,
        available: Boolean,
        permissionsGranted: Boolean,
        backgroundReadsRequired: Boolean = false,
        backgroundReadsGranted: Boolean = true,
        availability: HcAvailability = if (available) HcAvailability.AVAILABLE else HcAvailability.NO_PROVIDER,
    ) {
        store.edit { prefs ->
            prefs[availabilityKey(sourceId)] = available
            prefs[permissionsKey(sourceId)] = permissionsGranted
            prefs[backgroundRequiredKey(sourceId)] = backgroundReadsRequired
            prefs[backgroundGrantedKey(sourceId)] = backgroundReadsGranted
            prefs[availabilityStateKey(sourceId)] = availability.name
        }
        update { monitor ->
            val sources =
                monitor.sources.map {
                    if (it.sourceId == sourceId) {
                        it.copy(
                            available = available,
                            permissionsGranted = permissionsGranted,
                            availability = availability,
                            backgroundReadsRequired = backgroundReadsRequired,
                            backgroundReadsGranted = backgroundReadsGranted,
                        )
                    } else {
                        it
                    }
                }
            monitor.copy(sources = sources)
        }
    }

    /** Reset cumulative counts (e.g. after "Reset cursors"). */
    suspend fun resetCounts() {
        store.edit { prefs ->
            sourceIds.forEach { desc ->
                HcType.entries.forEach { type ->
                    prefs.remove(countKey(desc.id, type))
                    prefs.remove(lastSampleKey(desc.id, type))
                    prefs.remove(errorClassKey(desc.id, type))
                    prefs.remove(errorAtKey(desc.id, type))
                    prefs.remove(successAtKey(desc.id, type))
                    prefs.remove(successCursorKey(desc.id, type))
                    prefs.remove(permissionKey(desc.id, type))
                }
                prefs.remove(lastSyncKey(desc.id))
                prefs.remove(availabilityStateKey(desc.id))
                prefs.remove(backgroundRequiredKey(desc.id))
                prefs.remove(backgroundGrantedKey(desc.id))
            }
        }
        val sources =
            sourceIds.map { desc ->
                SourceState(
                    sourceId = desc.id,
                    displayName = desc.displayName,
                    available = false,
                    permissionsGranted = false,
                )
            }
        update { it.copy(sources = sources, lastOutcome = null) }
    }

    private fun currentSource(
        desc: SourceDescriptor,
        prefs: Preferences,
    ): SourceState =
        SourceState(
            sourceId = desc.id,
            displayName = desc.displayName,
            available = prefs[availabilityKey(desc.id)] ?: false,
            permissionsGranted = prefs[permissionsKey(desc.id)] ?: false,
            availability =
                prefs[availabilityStateKey(desc.id)]?.let { name ->
                    runCatching { HcAvailability.valueOf(name) }.getOrNull()
                } ?: if (prefs[availabilityKey(desc.id)] == true) HcAvailability.AVAILABLE else HcAvailability.NO_PROVIDER,
            backgroundReadsRequired = prefs[backgroundRequiredKey(desc.id)] ?: false,
            backgroundReadsGranted = prefs[backgroundGrantedKey(desc.id)] ?: true,
            totalSyncedPerType =
                HcType.entries.associateWith { type -> prefs[countKey(desc.id, type)] ?: 0 },
            lastSampleAt =
                HcType.entries
                    .mapNotNull { type -> prefs[lastSampleKey(desc.id, type)]?.let { type to it } }
                    .toMap(),
            lastSyncAt = prefs[lastSyncKey(desc.id)],
            lastSyncStatus = SyncStatus.Idle,
            typeHealth =
                HcType.entries
                    .mapNotNull { type ->
                        val errorClass =
                            prefs[errorClassKey(desc.id, type)]?.let { name ->
                                runCatching { HcErrorClass.valueOf(name) }.getOrNull()
                            }
                        val errorAt = prefs[errorAtKey(desc.id, type)]
                        val successAt = prefs[successAtKey(desc.id, type)]
                        val successCursor = prefs[successCursorKey(desc.id, type)]
                        val permission = prefs[permissionKey(desc.id, type)]
                        if (errorClass == null && errorAt == null && successAt == null && successCursor == null && permission == null) {
                            null
                        } else {
                            type to
                                HcTypeHealth(
                                    lastErrorClass = errorClass,
                                    lastErrorAtMs = errorAt,
                                    lastSuccessAtMs = successAt,
                                    lastSuccessCursorMs = successCursor,
                                    permissionGranted = permission,
                                )
                        }
                    }.toMap(),
        )

    private suspend fun persistCounts(
        sources: List<SourceState>,
        prefs: Preferences,
    ) {
        store.edit { ed ->
            sources.forEach { source ->
                source.totalSyncedPerType.forEach { (type, count) -> ed[countKey(source.sourceId, type)] = count }
                source.lastSyncAt?.let { ed[lastSyncKey(source.sourceId)] = it }
            }
        }
    }

    private suspend fun persistTypeHealth(sources: List<SourceState>) {
        store.edit { ed ->
            sources.forEach { source ->
                source.typeHealth.forEach { (type, health) ->
                    val errorClass = health.lastErrorClass
                    if (errorClass == null) {
                        ed.remove(errorClassKey(source.sourceId, type))
                    } else {
                        ed[errorClassKey(source.sourceId, type)] = errorClass.name
                    }
                    val errorAt = health.lastErrorAtMs
                    if (errorAt == null) {
                        ed.remove(errorAtKey(source.sourceId, type))
                    } else {
                        ed[errorAtKey(source.sourceId, type)] = errorAt
                    }
                    health.lastSuccessAtMs?.let { ed[successAtKey(source.sourceId, type)] = it }
                    health.lastSuccessCursorMs?.let { ed[successCursorKey(source.sourceId, type)] = it }
                    val permission = health.permissionGranted
                    if (permission == null) {
                        ed.remove(permissionKey(source.sourceId, type))
                    } else {
                        ed[permissionKey(source.sourceId, type)] = permission
                    }
                }
            }
        }
    }

    private fun update(transform: (SyncMonitor) -> SyncMonitor) {
        _monitor.value = transform(_monitor.value)
    }

    private fun countKey(
        sourceId: String,
        type: HcType,
    ) = intPreferencesKey("count_${sourceId}_${type.name}")

    private fun lastSyncKey(sourceId: String) = longPreferencesKey("last_sync_$sourceId")

    private fun lastSampleKey(
        sourceId: String,
        type: HcType,
    ) = longPreferencesKey("last_sample_${sourceId}_${type.name}")

    private fun availabilityKey(sourceId: String) = booleanPreferencesKey("avail_$sourceId")

    private fun availabilityStateKey(sourceId: String) = stringPreferencesKey("avail_state_$sourceId")

    private fun permissionsKey(sourceId: String) = booleanPreferencesKey("perms_$sourceId")

    private fun backgroundRequiredKey(sourceId: String) = booleanPreferencesKey("bg_required_$sourceId")

    private fun backgroundGrantedKey(sourceId: String) = booleanPreferencesKey("bg_granted_$sourceId")

    private fun errorClassKey(
        sourceId: String,
        type: HcType,
    ) = stringPreferencesKey("hc_error_class_${sourceId}_${type.name}")

    private fun errorAtKey(
        sourceId: String,
        type: HcType,
    ) = longPreferencesKey("hc_error_at_${sourceId}_${type.name}")

    private fun successAtKey(
        sourceId: String,
        type: HcType,
    ) = longPreferencesKey("hc_success_at_${sourceId}_${type.name}")

    private fun successCursorKey(
        sourceId: String,
        type: HcType,
    ) = longPreferencesKey("hc_success_cursor_${sourceId}_${type.name}")

    private fun permissionKey(
        sourceId: String,
        type: HcType,
    ) = booleanPreferencesKey("hc_permission_${sourceId}_${type.name}")

    private companion object {
        const val DEAD_PREVIEW_LIMIT = 100
        val lastOutcomeKey = stringPreferencesKey("last_sync_outcome")
        val lastOutcomeAtKey = longPreferencesKey("last_sync_outcome_at")
        val json = Json { ignoreUnknownKeys = true }
    }
}

/** Lightweight descriptor for a registered source (Phase E formalizes this into a registry). */
data class SourceDescriptor(
    val id: String,
    val displayName: String,
) {
    companion object {
        val HEALTH_CONNECT = SourceDescriptor("health_connect", "Health Connect")
    }
}
