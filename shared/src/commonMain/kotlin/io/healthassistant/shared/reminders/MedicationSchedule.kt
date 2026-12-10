package io.healthassistant.shared.reminders

import io.healthassistant.bridge.Medication
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Instant

/** One local clock time a dose is due ([hour] 0–23, [minute] 0–59). */
data class DoseTime(
    val hour: Int,
    val minute: Int,
) : Comparable<DoseTime> {
    init {
        require(hour in 0..23 && minute in 0..59) { "invalid dose time $hour:$minute" }
    }

    /** `HH:MM` — the wire form the bridge uses for `time_of_day`. */
    val wire: String
        get() = "${pad2(hour)}:${pad2(minute)}"

    override fun compareTo(other: DoseTime): Int =
        if (hour != other.hour) hour.compareTo(other.hour) else minute.compareTo(other.minute)

    companion object {
        /** Parse `HH:MM` or `HH:MM:SS` (FHIR `timeOfDay` also allows the latter). */
        fun parse(raw: String): DoseTime? {
            val parts = raw.trim().split(':')
            if (parts.size < 2) return null
            val hour = parts[0].toIntOrNull() ?: return null
            val minute = parts[1].toIntOrNull() ?: return null
            if (hour !in 0..23 || minute !in 0..59) return null
            return DoseTime(hour, minute)
        }

        /** Days of the week (ISO 1 = Monday … 7 = Sunday) in display order. */
        val weekdays: List<Int> = (1..7).toList()
    }
}

private fun pad2(value: Int): String = if (value < 10) "0$value" else value.toString()

/**
 * A medication's reminder schedule, derived from the record's FHIR
 * `frequency` (`{"repeat": {...}}`) — never from the server's trigger rows.
 *
 * [times] are the local clock times a dose is due, [daysOfWeek] the ISO weekdays
 * it repeats on (empty = every day), [everyNDays] an interval schedule anchored
 * on [anchor] (the medication's start date; `null` anchors the interval at the
 * day the search starts). [asNeeded] is the PRN marker: a PRN medication has no
 * schedule at all, so it never produces a reminder.
 */
data class MedicationSchedule(
    val medicationId: String,
    val times: List<DoseTime> = emptyList(),
    val daysOfWeek: Set<Int> = emptySet(),
    val everyNDays: Int? = null,
    val asNeeded: Boolean = false,
    val anchor: LocalDate? = null,
) {
    val hasSchedule: Boolean get() = !asNeeded && times.isNotEmpty()

    /** Every day at the same times (no weekday or interval constraint). */
    val isDaily: Boolean get() = daysOfWeek.isEmpty() && everyNDays == null
}

/** One upcoming dose: the absolute instant plus the local date/time it maps to. */
data class NextDose(
    val time: Instant,
    val date: LocalDate,
    val dose: DoseTime,
)

/**
 * Derivation rules from the wire `frequency` block (`core` stores the FHIR
 * `Timing`: `{"repeat": {"frequency", "period", "periodUnit", "dayOfWeek",
 * "timeOfDay", "asNeeded"}}`; a flat `MedicationTiming` — `time_of_day` /
 * `days_of_week` / `as_needed` — is accepted too, so an older server still
 * yields a schedule).
 *
 * - `asNeeded`/`as_needed` → [MedicationSchedule.asNeeded], no times: a PRN
 *   medication never schedules a reminder.
 * - `timeOfDay` (or `time_of_day`) → the local dose times, sorted + de-duped.
 *   An unparseable entry is dropped rather than guessed.
 * - `dayOfWeek` (or `days_of_week`) → ISO weekdays; an unrecognized code is
 *   dropped (`mon`…`sun`, case-insensitive; `Monday` also accepted).
 * - `frequency`/`period`/`periodUnit` → an every-N-days interval when one dose
 *   repeats daily-or-less-often (`1 per 2 days`, `1 per week`). A per-day count
 *   > 1 (`2 per day`) is carried by the two `timeOfDay` entries, so it stays
 *   daily. A month/hour/minute period cannot be expressed as a local daily
 *   reminder, so it yields no schedule instead of a wrong one.
 */
object MedicationSchedules {
    /** Derive the schedule of one bridge medication row. */
    fun fromRecord(medication: Medication): MedicationSchedule =
        fromFrequency(medication.id, medication.frequency, medication.startDate)

    fun fromFrequency(
        medicationId: String,
        frequency: JsonElement?,
        startDate: String? = null,
    ): MedicationSchedule {
        val anchor = parseDate(startDate)
        val empty = MedicationSchedule(medicationId = medicationId, anchor = anchor)
        val root = frequency as? JsonObject ?: return empty
        val repeat = root["repeat"] as? JsonObject ?: root

        val asNeeded =
            repeat.bool("asNeeded", "as_needed") == true ||
                root.bool("asNeeded", "as_needed") == true
        if (asNeeded) return empty.copy(asNeeded = true)

        val times =
            repeat.strings("timeOfDay", "time_of_day")
                .mapNotNull(DoseTime::parse)
                .distinct()
                .sorted()
        if (times.isEmpty()) return empty

        val days = repeat.strings("dayOfWeek", "days_of_week").mapNotNull(::isoDay).toSet()
        return when (val interval = repeat.interval()) {
            Interval.Daily -> empty.copy(times = times, daysOfWeek = days)
            Interval.Unsupported -> empty
            is Interval.Every ->
                if (days.isNotEmpty()) {
                    empty.copy(times = times, daysOfWeek = days)
                } else {
                    empty.copy(times = times, everyNDays = interval.days)
                }
        }
    }

    /**
     * The first dose strictly after [now] in [zone], or `null` when the schedule
     * is PRN / has no times. Every local date+time maps to exactly one instant
     * (kotlinx-datetime resolves a DST gap forward and an overlap to its first
     * offset), so a DST transition yields exactly one reminder per day.
     */
    fun nextDose(
        now: Instant,
        zone: TimeZone,
        schedule: MedicationSchedule,
        horizonDays: Int = 366,
    ): NextDose? {
        if (!schedule.hasSchedule) return null
        val today = now.toLocalDateTime(zone).date
        val anchor = schedule.anchor ?: today
        for (offset in 0..horizonDays) {
            val date = today.plus(offset, DateTimeUnit.DAY)
            if (!matches(schedule, date, anchor)) continue
            for (dose in schedule.times) {
                val instant = date.atTime(dose.hour, dose.minute).toInstant(zone)
                if (instant > now) return NextDose(instant, date, dose)
            }
        }
        return null
    }

    private fun matches(
        schedule: MedicationSchedule,
        date: LocalDate,
        anchor: LocalDate,
    ): Boolean {
        if (schedule.daysOfWeek.isNotEmpty() && date.dayOfWeek.isoDayNumber !in schedule.daysOfWeek) return false
        val every = schedule.everyNDays
        if (every != null && every > 1) {
            val delta = anchor.daysUntil(date)
            if (((delta % every) + every) % every != 0) return false
        }
        return true
    }

    private sealed interface Interval {
        data object Daily : Interval

        data object Unsupported : Interval

        data class Every(val days: Int) : Interval
    }

    private fun JsonObject.interval(): Interval {
        val frequency = int("frequency")
        val period = int("period") ?: 1
        if (period <= 0) return Interval.Daily
        val unit = string("periodUnit", "period_unit")?.trim()?.lowercase()
        val daysPerUnit =
            when (unit) {
                null, "", "d", "day", "days" -> 1
                "wk", "w", "week", "weeks" -> 7
                else -> return Interval.Unsupported
            }
        val days = period * daysPerUnit
        return if ((frequency == null || frequency <= 1) && days > 1) Interval.Every(days) else Interval.Daily
    }

    private fun isoDay(raw: String): Int? =
        when (raw.trim().lowercase().take(3)) {
            "mon" -> 1
            "tue" -> 2
            "wed" -> 3
            "thu" -> 4
            "fri" -> 5
            "sat" -> 6
            "sun" -> 7
            else -> null
        }

    private fun parseDate(raw: String?): LocalDate? {
        val iso = raw?.trim()?.take(10)?.takeIf { it.length == 10 } ?: return null
        return runCatching { LocalDate.parse(iso) }.getOrNull()
    }

    private fun JsonObject.bool(vararg keys: String): Boolean? =
        keys.firstNotNullOfOrNull { key ->
            when (val value = this[key]) {
                is JsonPrimitive -> if (value is JsonNull) null else value.content.toBooleanStrictOrNull()
                else -> null
            }
        }

    private fun JsonObject.int(vararg keys: String): Int? =
        keys.firstNotNullOfOrNull { key -> (this[key] as? JsonPrimitive)?.content?.toIntOrNull() }

    private fun JsonObject.string(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key ->
            (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content
        }

    private fun JsonObject.strings(vararg keys: String): List<String> =
        keys.firstNotNullOfOrNull { key ->
            when (val value = this[key]) {
                is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.takeUnless { p -> p is JsonNull }?.content }
                is JsonPrimitive -> if (value is JsonNull) null else listOf(value.content)
                else -> null
            }
        } ?: emptyList()
}
