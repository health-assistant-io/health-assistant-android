package io.healthassistant.android.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * W2.1 — re-arms the medication reminders when the device's clock or timezone
 * moves. The scheduler stores an **absolute** instant derived in the zone at
 * arming time, so a timezone change (or a manual clock/date change) would
 * otherwise keep firing at the old zone's wall clock, or skip/duplicate a dose.
 *
 * The receiver does no work itself: it asks [MedicationReminderResync] to
 * re-derive the schedules in the new zone and re-arm them (a WorkManager job, so
 * the receiver returns immediately).
 */
class MedicationReminderTimeChangeReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        when (intent.action) {
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_DATE_CHANGED,
            -> {
                Log.i(TAG, "clock/timezone changed — re-arming medication reminders")
                MedicationReminderResync.request(context)
                CapabilityHeartbeatScheduler.requestNow(context)
            }
        }
    }

    private companion object {
        const val TAG = "HAMedReminder"
    }
}
