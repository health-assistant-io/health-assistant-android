package io.healthassistant.android.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.healthassistant.shared.reminders.MedicationReminderPrefs
import io.healthassistant.shared.reminders.QuietHoursWindow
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
    private val isBound: (Context) -> Boolean = { CredentialStore(it).load() != null },
) {
    private val appContext = context.applicationContext
    private val bound: Boolean by lazy {
        runCatching { isBound(appContext) }.getOrDefault(false)
    }

    val prefs: Flow<MedicationReminderPrefs> =
        store.data.map { p ->
            val stored = p[ENABLED_V2]?.toBooleanStrictOrNull()
            val legacy = runCatching { p[LEGACY_ENABLED] }.getOrNull()
            MedicationReminderPrefs(enabled = stored ?: legacy ?: bound)
        }

    val cachedSchedules: Flow<List<ReminderDose>> =
        store.data.map { p ->
            val connectionId = activeConnectionId()
            val raw =
                when {
                    connectionId == null -> null
                    else -> p[scheduleKey(connectionId)] ?: p[CACHED_SCHEDULES]
                }
            ReminderCache.decode(raw)
        }

    /** W2.4 privacy — show the medication name on the lock screen (default off). */
    val lockScreenNames: Flow<Boolean> = store.data.map { it[LOCK_SCREEN_NAMES] ?: false }

    /** W2.3.3 — the local quiet-hours window; `null` is off. */
    val quietHours: Flow<QuietHoursWindow?> = store.data.map { p -> decodeQuietHours(p) }

    suspend fun currentPrefs(): MedicationReminderPrefs = prefs.first()

    suspend fun currentCachedSchedules(): List<ReminderDose> = cachedSchedules.first()

    private fun activeConnectionId(): String? = runCatching { CredentialStore(appContext).activeIntegrationId() }.getOrNull()

    private fun scheduleKey(connectionId: String) = stringPreferencesKey("cached_schedules:$connectionId")

    suspend fun currentLockScreenNames(): Boolean = lockScreenNames.first()

    suspend fun currentQuietHours(): QuietHoursWindow? = quietHours.first()

    suspend fun setEnabled(enabled: Boolean) {
        store.edit { it[ENABLED_V2] = enabled.toString() }
    }

    suspend fun setLockScreenNames(enabled: Boolean) {
        store.edit { it[LOCK_SCREEN_NAMES] = enabled }
    }

    /** Persist (or clear, with `null`) the local quiet-hours window. */
    suspend fun setQuietHours(window: QuietHoursWindow?) {
        store.edit { p ->
            if (window == null) {
                p.remove(QUIET_HOURS_START)
                p.remove(QUIET_HOURS_END)
                p.remove(QUIET_HOURS_ZONE)
                p.remove(QUIET_HOURS_ALLOW)
            } else {
                p[QUIET_HOURS_START] = window.start.wire
                p[QUIET_HOURS_END] = window.end.wire
                p[QUIET_HOURS_ZONE] = window.timezone
                p[QUIET_HOURS_ALLOW] = window.allowKinds.joinToString(",")
            }
        }
    }

    private fun decodeQuietHours(p: Preferences): QuietHoursWindow? =
        QuietHoursWindow.parse(
            start = p[QUIET_HOURS_START],
            end = p[QUIET_HOURS_END],
            timezone = p[QUIET_HOURS_ZONE],
            allowKinds = p[QUIET_HOURS_ALLOW]?.split(",").orEmpty(),
        )

    /** Cache the derived schedules for offline firing (never a second source of
     *  truth — the next read replaces them wholesale). */
    suspend fun cacheSchedules(doses: List<ReminderDose>) {
        val connectionId = activeConnectionId() ?: return
        store.edit {
            it[scheduleKey(connectionId)] = ReminderCache.encode(doses)
            it.remove(CACHED_SCHEDULES)
        }
    }

    /** Drop only this connection's plaintext medication-name cache. */
    suspend fun clearCachedSchedules(connectionId: String) {
        store.edit {
            it.remove(scheduleKey(connectionId))
            if (activeConnectionId() == connectionId) it.remove(CACHED_SCHEDULES)
        }
    }

    private companion object {
        /** Current key — a distinct name so the legacy Boolean is never cast. */
        val ENABLED_V2 = stringPreferencesKey("medication_reminders.enabled_v2")
        val LEGACY_ENABLED = booleanPreferencesKey("enabled")
        val CACHED_SCHEDULES = stringPreferencesKey("cached_schedules")
        val LOCK_SCREEN_NAMES = booleanPreferencesKey("medication_reminders.lock_screen_names")
        val QUIET_HOURS_START = stringPreferencesKey("quiet_hours.start")
        val QUIET_HOURS_END = stringPreferencesKey("quiet_hours.end")
        val QUIET_HOURS_ZONE = stringPreferencesKey("quiet_hours.timezone")
        val QUIET_HOURS_ALLOW = stringPreferencesKey("quiet_hours.allow")
    }
}
