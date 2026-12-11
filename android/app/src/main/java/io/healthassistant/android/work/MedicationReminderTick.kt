package io.healthassistant.android.work

import io.healthassistant.shared.reminders.QuietHoursWindow
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

/** Where the medication name may be shown (W2.4 lock-screen privacy). */
enum class ReminderVisibility {
    /** Never rendered on the lock screen (the default). */
    SECRET,

    /** Explicitly opted in: the name may appear on the lock screen. */
    PUBLIC,
}

/** One reminder's copy + lock-screen visibility, resolved before building the notification. */
data class ReminderContent(
    val title: String,
    val text: String,
    val visibility: ReminderVisibility,
)

/**
 * W2.4 — the local reminder is generic unless the patient opts in to names on
 * the lock screen. Keeping this pure makes the privacy default testable without
 * a NotificationManager.
 */
object ReminderCopy {
    fun content(
        showNames: Boolean,
        genericTitle: String,
        genericBody: String,
        specificTitle: String,
        specificBody: String,
    ): ReminderContent =
        if (showNames) {
            ReminderContent(specificTitle, specificBody, ReminderVisibility.PUBLIC)
        } else {
            ReminderContent(genericTitle, genericBody, ReminderVisibility.SECRET)
        }
}

/**
 * W2.3.3 — the one fire-time decision shared by the worker and its test.
 *
 * The due occurrence is recorded **first and always** when reminders are on, so
 * a suppressed notification still leaves an honest ledger (a later Taken wins;
 * otherwise the dose counts as missed after the grace). Only the notification is
 * gated by the local quiet window; security/system kinds are never suppressed by
 * [QuietHoursWindow].
 */
object MedicationReminderTick {
    data class Outcome(
        val recordedDue: Boolean,
        val posted: Boolean,
    )

    suspend fun run(
        enabled: Boolean,
        quietHours: QuietHoursWindow?,
        nowMs: Long,
        zone: TimeZone,
        kindId: String,
        source: String,
        recordDue: suspend () -> Unit,
        post: suspend () -> Unit,
    ): Outcome {
        if (!enabled) return Outcome(recordedDue = false, posted = false)
        recordDue()
        val suppressed =
            quietHours?.suppresses(
                kindId = kindId,
                source = source,
                now = Instant.fromEpochMilliseconds(nowMs),
                fallbackZone = zone,
            ) == true
        if (!suppressed) post()
        return Outcome(recordedDue = true, posted = !suppressed)
    }
}
