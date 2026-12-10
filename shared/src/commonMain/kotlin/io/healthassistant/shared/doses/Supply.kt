package io.healthassistant.shared.doses

/**
 * W2.2.4 — the locally stored supply plan for one medication.
 *
 * There is no server field for this yet (see `docs/dev/architecture.md`), so the
 * count/threshold live only in the on-device Room DB. [count] is the user's
 * count at [countedAtMs]; [notifiedAtMs] records the last low-supply reminder
 * so one crossing does not notify on every taken dose.
 */
data class MedicationSupply(
    val medicationId: String,
    val count: Int? = null,
    val lowThreshold: Int? = null,
    val countedAtMs: Long = 0L,
    val notifiedAtMs: Long? = null,
)

/**
 * W2.2.4 — the supply estimate and threshold trigger, shared so the UI and the
 * notification path agree.
 *
 * **Assumption:** the user's count is the supply at [MedicationSupply.countedAtMs]
 * and one *taken* dose consumes one unit. Every taken occurrence after that
 * instant is subtracted; the estimate is floored at zero. Skipped and snoozed
 * rows never consume a unit. Because the count is anchored to when the user
 * entered it, the estimate does not double-count doses already reflected in the
 * count (the window is "since the count was set").
 */
object SupplyEstimator {
    /** Distinct taken occurrences at/after [sinceMs]. */
    fun takenSince(
        rows: List<LocalDoseRow>,
        medicationId: String,
        sinceMs: Long,
    ): Int =
        rows
            .filter { it.medicationId == medicationId }
            .groupBy { it.scheduledAtMs }
            .count { (scheduledAtMs, group) ->
                val state = DoseLedger.occurrenceState(group, medicationId, scheduledAtMs) ?: return@count false
                state.status == DoseAction.TAKEN.wire &&
                    (state.takenAtMs ?: state.scheduledAtMs) >= sinceMs
            }

    fun estimate(
        count: Int?,
        takenSince: Int,
    ): Int? = count?.let { (it - takenSince).coerceAtLeast(0) }

    /** One reminder per crossing; a user-supplied count resets [notifiedAtMs]. */
    fun shouldNotify(
        estimate: Int?,
        lowThreshold: Int?,
        notifiedAtMs: Long?,
    ): Boolean = estimate != null && lowThreshold != null && estimate <= lowThreshold && notifiedAtMs == null
}
