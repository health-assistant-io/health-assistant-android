package io.healthassistant.android.work

import android.content.Context
import io.healthassistant.android.data.MedicationReminderRepository

/**
 * W2.4 — the single medication-reminder toggle path. Both the notification
 * settings surface and any future caller go through here so the server
 * capability (`reminders_enabled`) never drifts from the local switch.
 *
 * Enabling refreshes the capability and re-derives/arms the schedule;
 * disabling refreshes the capability (so the server resumes its own fan-out)
 * and cancels the local work.
 */
object MedicationReminderToggle {
    suspend fun setEnabled(
        context: Context,
        repo: MedicationReminderRepository,
        enabled: Boolean,
    ) = apply(
        enabled = enabled,
        setEnabled = { repo.setEnabled(it) },
        requestResync = { MedicationReminderResync.request(context) },
        cancelLocal = {
            repo.cacheSchedules(emptyList())
            MedicationReminderScheduler.cancel(context)
        },
        refreshCapability = { PushRegistration.refreshCapabilities(context) },
        scheduleRetry = { CapabilityRefreshScheduler.retry(context) },
    )

    /** Same contract with injectable side effects, for the JVM test. */
    suspend fun apply(
        enabled: Boolean,
        setEnabled: suspend (Boolean) -> Unit,
        requestResync: () -> Unit,
        cancelLocal: suspend () -> Unit,
        refreshCapability: suspend () -> Boolean,
        scheduleRetry: () -> Unit,
    ) {
        setEnabled(enabled)
        if (enabled) requestResync() else cancelLocal()
        if (!refreshCapability()) scheduleRetry()
    }
}
