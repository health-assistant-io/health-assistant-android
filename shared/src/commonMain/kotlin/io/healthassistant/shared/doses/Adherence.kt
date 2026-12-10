package io.healthassistant.shared.doses

import io.healthassistant.shared.reminders.MedicationSchedule
import io.healthassistant.shared.reminders.MedicationSchedules
import io.healthassistant.shared.reminders.NextDose
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * W2.2.3 — the adherence result for one medication over one window.
 *
 * [scheduled] is the **denominator**: occurrences whose grace has elapsed and
 * which could be judged (taken + skipped + missed). A dose still inside its
 * grace is [pending] and is **excluded** from the denominator, so a 09:00 dose
 * does not depress a 09:10 percentage. [unmatched] counts occurrences the
 * ledger cannot be tied to (a legacy row with no stored identity after a zone
 * change, or a schedule edit): they are shown, never guessed as missed.
 *
 * Invariant: `taken + skipped + missed + pending + unmatched` equals the number
 * of occurrences derived for the window.
 *
 * [percentage] is `taken / scheduled`, rounded half-up; `null` for PRN and when
 * nothing is judgeable.
 */
data class AdherenceSummary(
    val windowDays: Int,
    val scheduled: Int = 0,
    val taken: Int = 0,
    val skipped: Int = 0,
    val missed: Int = 0,
    val pending: Int = 0,
    val unmatched: Int = 0,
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
 * **Occurrence identity** — a scheduled dose is matched to the ledger by the
 * local date-time it was derived at **plus the zone id**, persisted on the dose
 * row when the action was recorded. A zone change therefore still matches the
 * same 09:00 dose instead of recomputing a different instant; a local-time match
 * in another zone counts, while a row whose identity cannot be matched at all
 * is reported as [AdherenceSummary.unmatched], never as missed. Legacy rows
 * without an identity fall back to the stored occurrence instant.
 *
 * **Window** — `(now - windowDays, now]`, half-open so a boundary dose is not
 * counted twice. Occurrences after `now` are not scheduled yet.
 *
 * **Grace** — a scheduled occurrence is missed once `occurrence + [MISSED_GRACE]`
 * has passed with no taken/skipped row. A snooze restarts the clock from
 * `snoozed_until`, matching the server's escalation.
 *
 * **PRN** — excluded from the percentage and the scheduled count; reported only
 * as a count of taken occurrences.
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
        // Rows for another medication, or far outside this window, can never
        // match an occurrence and must not inflate `unmatched`; a two-day margin
        // absorbs a zone offset change at the edge.
        val marginMs = 2.days.inWholeMilliseconds
        val byOccurrence =
            rows
                .filter {
                    it.medicationId == schedule.medicationId &&
                        it.scheduledAtMs in (fromMs - marginMs)..(nowMs + marginMs)
                }.groupBy { it.scheduledAtMs }
        if (schedule.asNeeded) {
            return AdherenceSummary(
                windowDays = windowDays,
                asNeeded = true,
                prnTaken = takenBetween(byOccurrence, schedule.medicationId, fromMs, nowMs),
            )
        }
        val occurrences = MedicationSchedules.occurrencesBetween(zone, schedule, from, now)
        val usedGroups = mutableSetOf<Long>()
        var taken = 0
        var skipped = 0
        var pending = 0
        var missedWithoutRow = 0
        for (occurrence in occurrences) {
            val group = groupForOccurrence(byOccurrence, occurrence, zone)
            if (group != null) usedGroups += group.first().scheduledAtMs
            val atMs = occurrence.time.toEpochMilliseconds()
            val state =
                group?.let { DoseLedger.occurrenceState(it, schedule.medicationId, it.first().scheduledAtMs) }
            when (state?.status) {
                DoseAction.TAKEN.wire -> taken++
                DoseAction.SKIPPED.wire -> skipped++
                else -> {
                    val graceFromMs =
                        when {
                            state?.status == DoseAction.SNOOZED.wire -> state.snoozedUntilMs ?: atMs
                            else -> atMs
                        }
                    if (graceFromMs + grace.inWholeMilliseconds > nowMs) {
                        pending++
                    } else {
                        missedWithoutRow++
                    }
                }
            }
        }
        // Only a stray row that is itself inside the window may explain a miss.
        // A row in the matching margin but outside the window must never absorb
        // a real miss (that would shrink the denominator and inflate the %).
        val unmatchedGroups =
            byOccurrence.keys.count { groupMs -> groupMs in fromMs..nowMs && groupMs !in usedGroups }
        val unmatched = minOf(unmatchedGroups, missedWithoutRow)
        val missed = missedWithoutRow - unmatched
        // Invariant: every derived occurrence is in exactly one bucket.
        require(taken + skipped + missed + pending + unmatched == occurrences.size) {
            "adherence buckets must account for every occurrence"
        }
        return AdherenceSummary(
            windowDays = windowDays,
            scheduled = taken + skipped + missed,
            taken = taken,
            skipped = skipped,
            missed = missed,
            pending = pending,
            unmatched = unmatched,
        )
    }

    private fun groupForOccurrence(
        byOccurrence: Map<Long, List<LocalDoseRow>>,
        occurrence: NextDose,
        zone: TimeZone,
    ): List<LocalDoseRow>? {
        val key = "${occurrence.date} ${occurrence.dose.wire}"
        val exact =
            byOccurrence.values.firstOrNull { group ->
                group.any { it.scheduledLocalKey == key && it.scheduledZoneId == zone.id }
            }
        val local = exact ?: byOccurrence.values.firstOrNull { group -> group.any { it.scheduledLocalKey == key } }
        return local ?: byOccurrence[occurrence.time.toEpochMilliseconds()]
    }

    private fun takenBetween(
        byOccurrence: Map<Long, List<LocalDoseRow>>,
        medicationId: String,
        fromMs: Long,
        toMs: Long,
    ): Int =
        byOccurrence.count { (atMs, group) ->
            val state = DoseLedger.occurrenceState(group, medicationId, atMs) ?: return@count false
            val actionMs = state.takenAtMs ?: state.scheduledAtMs
            state.status == DoseAction.TAKEN.wire && actionMs > fromMs && actionMs <= toMs
        }

    /** A local-date marker so callers can show the window start without a clock type. */
    fun windowStart(now: Instant, zone: TimeZone, windowDays: Int) =
        (now - windowDays.days).toLocalDateTime(zone).date
}
