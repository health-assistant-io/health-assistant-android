package io.healthassistant.shared.doses

import io.healthassistant.shared.reminders.MedicationSchedule
import io.healthassistant.shared.reminders.MedicationSchedules
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * W2.2.3 — the adherence result for one medication over one window.
 *
 * [scheduled] comes from the **schedule**, never from the dose rows, so a day
 * with no tap is still a scheduled dose. [taken]/[skipped]/[missed] come from
 * the ledger via [DoseLedger.occurrenceState] (newest action wins, taken wins).
 * [pending] is a due occurrence still inside the grace window: it is counted as
 * scheduled but is not yet judged missed.
 *
 * [percentage] is `taken / scheduled`, rounded half-up; it is `null` for a PRN
 * medication (no schedule) and when nothing was scheduled.
 */
data class AdherenceSummary(
    val windowDays: Int,
    val scheduled: Int = 0,
    val taken: Int = 0,
    val skipped: Int = 0,
    val missed: Int = 0,
    val pending: Int = 0,
    val asNeeded: Boolean = false,
    val prnTaken: Int = 0,
) {
    val percentage: Int?
        get() =
            when {
                asNeeded || scheduled == 0 -> null
                else -> (taken * 100 + scheduled / 2) / scheduled
            }
}

/**
 * W2.2.3 — 7-day / 30-day adherence maths.
 *
 * **Grace** — a scheduled occurrence is missed once `occurrence + [MISSED_GRACE]`
 * has passed with no taken/skipped row. 60 minutes is the server's missed-dose
 * grace (W2.3), so the app and the escalation clock agree.
 *
 * **Window** — `[now - windowDays, now]`. A future prescription start yields no
 * scheduled occurrences; a course that ended before the window yields none
 * either. Occurrences after `now` are not scheduled yet and are excluded.
 *
 * **PRN** — a `asNeeded` medication has no schedule, so it is excluded from the
 * percentage and reported only as a count of taken occurrences.
 */
object DoseAdherence {
    val MISSED_GRACE: Duration = 60.minutes

    fun evaluate(
        rows: List<LocalDoseRow>,
        schedule: MedicationSchedule,
        now: Instant,
        zone: TimeZone,
        windowDays: Int,
        grace: Duration = MISSED_GRACE,
    ): AdherenceSummary {
        val from = now - windowDays.days
        val fromMs = from.toEpochMilliseconds()
        val nowMs = now.toEpochMilliseconds()
        val byOccurrence =
            rows
                .filter { it.medicationId == schedule.medicationId }
                .groupBy { it.scheduledAtMs }
        if (schedule.asNeeded) {
            return AdherenceSummary(
                windowDays = windowDays,
                asNeeded = true,
                prnTaken = takenBetween(byOccurrence, schedule.medicationId, fromMs, nowMs),
            )
        }
        val occurrences = MedicationSchedules.occurrencesBetween(zone, schedule, from, now)
        var taken = 0
        var skipped = 0
        var missed = 0
        var pending = 0
        for (occurrence in occurrences) {
            val atMs = occurrence.time.toEpochMilliseconds()
            val state =
                byOccurrence[atMs]?.let { group ->
                    DoseLedger.occurrenceState(group, schedule.medicationId, atMs)
                }
            when (state?.status) {
                DoseAction.TAKEN.wire -> taken++
                DoseAction.SKIPPED.wire -> skipped++
                else ->
                    if (atMs + grace.inWholeMilliseconds <= nowMs) missed++ else pending++
            }
        }
        return AdherenceSummary(
            windowDays = windowDays,
            scheduled = occurrences.size,
            taken = taken,
            skipped = skipped,
            missed = missed,
            pending = pending,
        )
    }

    private fun takenBetween(
        byOccurrence: Map<Long, List<LocalDoseRow>>,
        medicationId: String,
        fromMs: Long,
        toMs: Long,
    ): Int =
        byOccurrence.count { (atMs, group) ->
            val state = DoseLedger.occurrenceState(group, medicationId, atMs) ?: return@count false
            state.status == DoseAction.TAKEN.wire &&
                (state.takenAtMs ?: state.scheduledAtMs) in fromMs..toMs
        }

    /** A local-date marker so callers can show the window start without a clock type. */
    fun windowStart(now: Instant, zone: TimeZone, windowDays: Int) =
        (now - windowDays.days).toLocalDateTime(zone).date
}
