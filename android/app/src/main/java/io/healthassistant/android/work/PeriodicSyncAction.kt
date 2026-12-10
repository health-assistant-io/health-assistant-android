package io.healthassistant.android.work

/**
 * WorkManager action for the user's periodic-sync preference: schedule the
 * [SyncWorker] at [Schedule.intervalMinutes], or [Cancel] the periodic work
 * when the preference is manual-only (`0`).
 */
internal sealed interface PeriodicSyncAction {
    data class Schedule(
        val intervalMinutes: Int,
    ) : PeriodicSyncAction

    data object Cancel : PeriodicSyncAction
}

/** Pure mapping from `SyncSettings.syncIntervalMinutes` to the periodic-work action. */
internal fun periodicSyncAction(intervalMinutes: Int): PeriodicSyncAction =
    if (intervalMinutes > 0) {
        PeriodicSyncAction.Schedule(intervalMinutes)
    } else {
        PeriodicSyncAction.Cancel
    }
