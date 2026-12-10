package io.healthassistant.android.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.capabilitySyncDataStore: DataStore<Preferences> by preferencesDataStore(name = "ha_capability_sync")

/** Whether the last push-capability refresh could not reach the server, so the
 *  unified notification screen can surface a stale `reminders_enabled`. */
class CapabilitySyncState(
    context: Context,
    private val store: DataStore<Preferences> = context.applicationContext.capabilitySyncDataStore,
) {
    val failed: Flow<Boolean> = store.data.map { it[FAILED] ?: false }

    suspend fun markFailed() {
        store.edit { it[FAILED] = true }
    }

    suspend fun clear() {
        store.edit { it[FAILED] = false }
    }

    private companion object {
        val FAILED = booleanPreferencesKey("capability_refresh.failed")
    }
}
