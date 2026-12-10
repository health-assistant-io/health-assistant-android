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
 *
 * **Default on when the patient is bound.** The server suppresses its own
 * medication reminders for an app-bound patient (W2.0.7), so a default-off local
 * toggle would mean *no* reminder at all. The stored value is tri-state: unset
 * means "on iff this install has an active bridge binding", `"true"`/`"false"`
 * is the user's explicit choice.
 *
 * **Key migration.** The pre-W2.1 key (`enabled`, a Boolean) is never read as a
 * String — that would throw `ClassCastException` on an upgrading install. The
 * current value lives under a new key name ([ENABLED_V2]); the legacy Boolean is
 * still honoured **once** when the new key is unset, so a user who had reminders
 * off stays off. A legacy value of an unexpected type is ignored (never thrown).
 */
class MedicationReminderRepository(
    context: Context,
    private val store: DataStore<Preferences> = context.applicationContext.medReminderDataStore,
) {
    private val appContext = context.applicationContext
    private val bound: Boolean by lazy {
        runCatching { CredentialStore(appContext).load() != null }.getOrDefault(false)
    }

    val prefs: Flow<MedicationReminderPrefs> =
        store.data.map { p ->
            val stored = p[ENABLED_V2]?.toBooleanStrictOrNull()
            val legacy = runCatching { p[LEGACY_ENABLED] }.getOrNull()
            MedicationReminderPrefs(enabled = stored ?: legacy ?: bound)
        }

    val cachedSchedules: Flow<List<ReminderDose>> =
        store.data.map { p -> ReminderCache.decode(p[CACHED_SCHEDULES]) }

    suspend fun currentPrefs(): MedicationReminderPrefs = prefs.first()

    suspend fun currentCachedSchedules(): List<ReminderDose> = cachedSchedules.first()

    suspend fun setEnabled(enabled: Boolean) {
        store.edit { it[ENABLED_V2] = enabled.toString() }
    }

    /** Cache the derived schedules for offline firing (never a second source of
     *  truth — the next read replaces them wholesale). */
    suspend fun cacheSchedules(doses: List<ReminderDose>) {
        store.edit { it[CACHED_SCHEDULES] = ReminderCache.encode(doses) }
    }

    private companion object {
        /** Current key — a distinct name so the legacy Boolean is never cast. */
        val ENABLED_V2 = stringPreferencesKey("medication_reminders.enabled_v2")
        val LEGACY_ENABLED = booleanPreferencesKey("enabled")
        val CACHED_SCHEDULES = stringPreferencesKey("cached_schedules")
    }
}
