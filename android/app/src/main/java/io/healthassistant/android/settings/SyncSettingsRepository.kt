package io.healthassistant.android.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.source.HcCursorCodec
import io.healthassistant.shared.source.HcCursorState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.syncSettingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "ha_sync_settings")

/**
 * DataStore Preferences-backed persistence for [SyncSettings] + the per-type
 * read cursors (Phase B of the health-connect-sync plan). Exposes a reactive
 * [Flow] for Compose and a small write API.
 *
 * Since W1.2 the cursor store holds an [HcCursorState] per type (an opaque
 * Health Connect change token for record types, a bounded-window watermark for
 * aggregates). The pre-W1.2 `Map<HcType, Long>` timestamps are migrated once,
 * lazily: an old value means "resume the walk from this time". The Settings UI's
 * "Reset cursors" button clears them here.
 */
class SyncSettingsRepository(
    context: Context,
    private val store: DataStore<Preferences> = context.applicationContext.syncSettingsDataStore,
) {
    val settings: Flow<SyncSettings> =
        store.data.map { it.toSettings() }

    val cursorStates: Flow<Map<HcType, HcCursorState>> =
        store.data.map { prefs ->
            val legacy =
                HcType.entries
                    .mapNotNull { type -> prefs[legacyCursorKey(type)]?.let { type to it } }
                    .toMap()
            val current =
                HcType.entries
                    .mapNotNull { type -> HcCursorCodec.decode(prefs[cursorStateKey(type)])?.let { type to it } }
                    .toMap()
            HcCursorCodec.migrateLegacy(legacy, current)
        }

    suspend fun current(): SyncSettings = settings.first()

    suspend fun setSourceEnabled(
        sourceId: String,
        enabled: Boolean,
    ) {
        store.edit { prefs ->
            prefs[sourceEnabledKey(sourceId)] = enabled
        }
    }

    suspend fun setEnabledTypes(types: Set<HcType>) {
        store.edit { prefs ->
            prefs[ENABLED_TYPES] = types.map { it.name }.toSet()
        }
    }

    suspend fun toggleType(
        type: HcType,
        enabled: Boolean,
    ) {
        val current = current()
        val updated =
            if (enabled) current.enabledTypes + type else current.enabledTypes - type
        setEnabledTypes(updated)
    }

    suspend fun setSyncIntervalMinutes(minutes: Int) {
        store.edit { prefs -> prefs[SYNC_INTERVAL] = minutes }
    }

    suspend fun setBackgroundReadsEnabled(enabled: Boolean) {
        store.edit { prefs -> prefs[BACKGROUND_READS] = enabled }
    }

    suspend fun setHistoryWindow(window: SyncHistoryWindow) {
        store.edit { prefs -> prefs[HISTORY_WINDOW] = window.name }
    }

    /** Mark a one-time history import as pending from [fromMs]. */
    suspend fun beginHistoryImport(fromMs: Long) {
        store.edit { prefs -> prefs[HISTORY_IMPORT_FROM] = fromMs }
    }

    /**
     * Finish the import identified by [fromMs]: clear the pending marker and
     * persist the actual coverage floor so the UI can show "history from …".
     * Ignores a stale completion from an earlier import that has been replaced.
     */
    suspend fun completeHistoryImport(fromMs: Long) {
        store.edit { prefs ->
            if (prefs[HISTORY_IMPORT_FROM] == fromMs) {
                prefs.remove(HISTORY_IMPORT_FROM)
                prefs[HISTORY_COVERAGE_FROM] = fromMs
            }
        }
    }

    /** Update one type's persisted cursor state. */
    suspend fun setCursorState(
        type: HcType,
        state: HcCursorState,
    ) {
        store.edit { prefs ->
            prefs[cursorStateKey(type)] = HcCursorCodec.encode(state)
            prefs.remove(legacyCursorKey(type))
        }
    }

    /** Bulk-update cursor states after a successful source read (also completes the legacy migration). */
    suspend fun setCursorStates(update: Map<HcType, HcCursorState>) {
        store.edit { prefs ->
            update.forEach { (type, state) ->
                prefs[cursorStateKey(type)] = HcCursorCodec.encode(state)
                prefs.remove(legacyCursorKey(type))
            }
        }
    }

    /** Clear all per-type cursors — the next sync re-reads from the history floor (the Settings
     *  "Reset cursors" action). */
    suspend fun resetCursors() {
        store.edit { prefs ->
            HcType.entries.forEach {
                prefs.remove(cursorStateKey(it))
                prefs.remove(legacyCursorKey(it))
            }
        }
    }

    private fun Preferences.toSettings(): SyncSettings {
        val hcKey = sourceEnabledKey(SyncSettings.SOURCE_HEALTH_CONNECT)
        val sourceMap =
            if (contains(hcKey)) {
                mapOf(SyncSettings.SOURCE_HEALTH_CONNECT to (this[hcKey] == true))
            } else {
                SyncSettings().sourceEnabled
            }
        val types =
            (this[ENABLED_TYPES] ?: emptySet())
                .mapNotNull { name -> runCatching { HcType.valueOf(name) }.getOrNull() }
                .toSet()
        return SyncSettings(
            sourceEnabled = sourceMap,
            enabledTypes = types,
            syncIntervalMinutes = this[SYNC_INTERVAL] ?: SyncSettings.INTERVAL_DEFAULT,
            backgroundReadsEnabled = this[BACKGROUND_READS] ?: SyncSettings().backgroundReadsEnabled,
            historyWindow =
                (
                    this[HISTORY_WINDOW]?.let { name -> runCatching { SyncHistoryWindow.valueOf(name) }.getOrNull() }
                        ?: SyncHistoryWindow.LAST_7_DAYS
                ),
            historyImportFromMs = this[HISTORY_IMPORT_FROM],
            historyCoverageFromMs = this[HISTORY_COVERAGE_FROM],
        )
    }

    private fun cursorStateKey(type: HcType) = stringPreferencesKey("cursor_state_${type.name}")

    private fun legacyCursorKey(type: HcType) = longPreferencesKey("cursor_${type.name}")

    private fun sourceEnabledKey(id: String) = booleanPreferencesKey("source_enabled_$id")

    private companion object {
        val ENABLED_TYPES = stringSetPreferencesKey("enabled_types")
        val SYNC_INTERVAL = intPreferencesKey("sync_interval_minutes")
        val BACKGROUND_READS = booleanPreferencesKey("background_reads_enabled")
        val HISTORY_WINDOW = stringPreferencesKey("history_window")
        val HISTORY_IMPORT_FROM = longPreferencesKey("history_import_from")
        val HISTORY_COVERAGE_FROM = longPreferencesKey("history_coverage_from")
    }
}
