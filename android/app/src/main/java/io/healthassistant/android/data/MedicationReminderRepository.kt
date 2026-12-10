package io.healthassistant.android.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.healthassistant.shared.reminders.MedicationReminderPrefs
import io.healthassistant.shared.reminders.ReminderCache
import io.healthassistant.shared.reminders.ReminderDose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.medReminderDataStore: DataStore<Preferences> by preferencesDataStore(name = "ha_med_reminders")

/**
 * W2.1 (medication reminders) — DataStore-backed device state for the local
 * reminder. The *schedule* is never stored here as an independent truth: it is
 * derived from the medication record ([MedicationSchedules]) and this cache only
 * keeps the last derivation so a reminder still fires offline.
 *
 * - [prefs] — the master enable switch (there is no global "reminder hour": the
 *   medication record owns the times);
 * - [cachedSchedules] — the last derived reminder rows ([ReminderCache]).
 */
class MedicationReminderRepository(
    context: Context,
) {
    private val store = context.applicationContext.medReminderDataStore

    val prefs: Flow<MedicationReminderPrefs> =
        store.data.map { p -> MedicationReminderPrefs(enabled = p[ENABLED] ?: false) }

    val cachedSchedules: Flow<List<ReminderDose>> =
        store.data.map { p -> ReminderCache.decode(p[CACHED_SCHEDULES]) }

    suspend fun currentPrefs(): MedicationReminderPrefs = prefs.first()

    suspend fun currentCachedSchedules(): List<ReminderDose> = cachedSchedules.first()

    suspend fun setEnabled(enabled: Boolean) {
        store.edit { it[ENABLED] = enabled }
    }

    /** Cache the derived schedules for offline firing (never a second source of
     *  truth — the next read replaces them wholesale). */
    suspend fun cacheSchedules(doses: List<ReminderDose>) {
        store.edit { it[CACHED_SCHEDULES] = ReminderCache.encode(doses) }
    }

    private companion object {
        val ENABLED = booleanPreferencesKey("enabled")
        val CACHED_SCHEDULES = stringPreferencesKey("cached_schedules")
    }
}
