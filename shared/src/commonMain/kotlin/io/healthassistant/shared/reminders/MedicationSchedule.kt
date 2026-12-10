package io.healthassistant.shared.reminders

import io.healthassistant.bridge.Medication
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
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
 * A medication's reminder schedule, derived from the medication **record**
 * (FHIR `frequency` + the prescription window) — never from the server's trigger
 * rows.
 *
 * - [times] — the local clock times a dose is due.
 * - [daysOfWeek] — ISO weekdays it repeats on (empty = every day).
 * - [everyNDays] — an interval schedule, phased on [anchor]. A meaningless
 *   interval (no real anchor date) is never produced: the record is then
 *   [unsupported] instead.
 * - [start]/[end] — the prescription window: no dose before [start], none after
 *   [end] (either may be absent).
 * - [active] — false when the record is not `ACTIVE`; an inactive record never
 *   reminds.
 * - [asNeeded] — the PRN marker: no schedule at all.
 * - [unsupported] — a shape this app cannot express as a local reminder (an
 *   N-per-week count without weekdays, a month/hour period, an interval with no
 *   anchor). The UI says "not supported yet" rather than firing a wrong time.
 */
data class MedicationSchedule(
    val medicationId: String,
    val times: List<DoseTime> = emptyList(),
    val daysOfWeek: Set<Int> = emptySet(),
    val everyNDays: Int? = null,
    val asNeeded: Boolean = false,
    val anchor: LocalDate? = null,
    val start: LocalDate? = null,
    val end: LocalDate? = null,
    val active: Boolean = true,
    val unsupported: Boolean = false,
) {
    val hasSchedule: Boolean
        get() =
            !asNeeded &&
                !unsupported &&
                active &&
                times.isNotEmpty() &&
                (everyNDays == null || everyNDays <= 1 || anchor != null)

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
 * Derivation rules (the single schedule source is the record):
 *
 * **Window** — `start_date` is a lower bound (no dose before it) and `end_date`
 * an upper bound (none after it). A record whose `status` is not `ACTIVE` never
 * reminds, and a course that has ended produces no next dose — the window is
 * applied by [nextDose], so a future start still yields its first real dose.
 *
 * **Phase anchor** — an interval's phase is anchored on a *real* date:
 * `start_date`, else the record's `created_at` date. Two doses are two days
 * apart only if the anchor says so; with no anchor there is no interval
 * schedule ([MedicationSchedule.unsupported]) instead of a guessed phase that
 * would drift on every read.
 *
 * **PRN** — `asNeeded` is read from every shape the server emits:
 * `frequency.repeat.asNeeded` (what `medication_service` persists on create/
 * update), the flat `as_needed`/`asNeeded` form, and the FHIR projection
 * `dosage[].asNeededBoolean`. Any true means "only when needed", so no times are
 * produced.
 *
 * **Frequencies** — `timeOfDay` gives the dose times; `dayOfWeek` gives the
 * weekdays. `frequency`×`period`×`periodUnit`:
 * - N per day, period 1 → daily (the times carry the count).
 * - 1 per N days → an every-N-days interval.
 * - 1 per week → every 7 days, or the `dayOfWeek` list when present.
 * - **N per week with N > 1 and no `dayOfWeek`** → unsupported (a 7-day guess
 *   would fire 7× more often than prescribed).
 * - any month/hour/minute period → unsupported.
 */
object MedicationSchedules {
    /** Derive the schedule of one bridge medication DTO (the Room-backed path). */
    fun fromRecord(medication: Medication): MedicationSchedule =
        fromFrequency(
            medicationId = medication.id,
            frequency = medication.frequency,
            startDate = medication.startDate,
            endDate = medication.endDate,
            createdAt = medication.createdAt,
            status = medication.status,
            dosageJson = null,
        )

    /**
     * Derive from the raw stored record (`GET /medications`), where `dosage` may
     * be the FHIR array form and carries `asNeededBoolean`.
     */
    fun fromRecordJson(record: JsonObject): MedicationSchedule {
        val id = (record["id"] as? JsonPrimitive)?.content.orEmpty()
        return fromFrequency(
            medicationId = id,
            frequency = record["frequency"],
            startDate = record.stringOrNull("start_date", "startDate"),
            endDate = record.stringOrNull("end_date", "endDate"),
            createdAt = record.stringOrNull("created_at", "createdAt"),
            status = record.stringOrNull("status"),
            dosageJson = record["dosage"],
        )
    }

    fun fromFrequency(
        medicationId: String,
        frequency: JsonElement?,
        startDate: String? = null,
        endDate: String? = null,
        createdAt: String? = null,
        status: String? = null,
        dosageJson: JsonElement? = null,
    ): MedicationSchedule {
        val start = parseDate(startDate)
        val empty =
            MedicationSchedule(
                medicationId = medicationId,
                start = start,
                end = parseDate(endDate),
                active = status?.trim()?.uppercase()?.let { it == "ACTIVE" } ?: true,
            )
        val createdDay = parseDate(createdAt)
        val root = frequency as? JsonObject ?: return empty
        val repeat = root["repeat"] as? JsonObject ?: root

        val asNeeded =
            repeat.bool("asNeeded", "as_needed") == true ||
                root.bool("asNeeded", "as_needed") == true ||
                dosageAsNeeded(dosageJson) == true
        if (asNeeded) return empty.copy(asNeeded = true)

        val times =
            repeat.strings("timeOfDay", "time_of_day")
                .mapNotNull(DoseTime::parse)
                .distinct()
                .sorted()
        if (times.isEmpty()) return empty

        val days = repeat.strings("dayOfWeek", "days_of_week").mapNotNull(::isoDay).toSet()
        return when (val interval = repeat.interval(days.isNotEmpty())) {
            Interval.Daily -> empty.copy(times = times, daysOfWeek = days)
            Interval.Unsupported -> empty.copy(times = times, unsupported = true)
            is Interval.Every -> {
                val phase = start ?: createdDay
                if (phase == null) {
                    empty.copy(times = times, unsupported = true)
                } else {
                    empty.copy(times = times, daysOfWeek = days, everyNDays = interval.days, anchor = phase)
                }
            }
        }
    }

    /**
     * The first dose strictly after [now] in [zone], or `null` when the schedule
     * is PRN / unsupported / inactive, has no times, or lies outside the
     * prescription window. Every local date+time maps to exactly one instant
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
        if (schedule.end != null && today > schedule.end) return null
        val anchor = schedule.anchor
        for (offset in 0..horizonDays) {
            val date = today.plus(offset, DateTimeUnit.DAY)
            if (schedule.end != null && date > schedule.end) return null
            if (schedule.start != null && date < schedule.start) continue
            if (!matches(schedule, date, anchor)) continue
            for (dose in schedule.times) {
                val instant = date.atTime(dose.hour, dose.minute).toInstant(zone)
                if (instant > now) return NextDose(instant, date, dose)
            }
        }
        return null
    }

    /**
     * The **most recent** scheduled dose at or before [now] in [zone] — the dose
     * that was due and is the one a detail-sheet action must target (W2.2 fix 2).
     * Bounded to [lookback] (default 6 h) so the action is unavailable, rather
     * than mislabelled, when the nearest dose is from a previous cycle. Returns
     * `null` for PRN/unsupported/inactive schedules, outside the prescription
     * window, or when no dose falls in `[now - lookback, now]`.
     */
    fun mostRecentDose(
        now: Instant,
        zone: TimeZone,
        schedule: MedicationSchedule,
        lookback: Duration = 6.hours,
        horizonDays: Int = 7,
    ): NextDose? {
        if (!schedule.hasSchedule) return null
        val floor = now - lookback
        val today = now.toLocalDateTime(zone).date
        val anchor = schedule.anchor
        for (offset in 0..horizonDays) {
            val date = today.minus(offset, DateTimeUnit.DAY)
            if (schedule.start != null && date < schedule.start) return null
            if (schedule.end != null && date > schedule.end) continue
            if (!matches(schedule, date, anchor)) continue
            for (dose in schedule.times.sortedDescending()) {
                val instant = date.atTime(dose.hour, dose.minute).toInstant(zone)
                if (instant > now) continue
                if (instant < floor) return null
                return NextDose(instant, date, dose)
            }
        }
        return null
    }

    /**
     * W2.2.3 — every scheduled dose in the **half-open** window `(from, to]` in
     * [zone], applying the same prescription window and cadence as [nextDose].
     * Used by the adherence view, so "scheduled" comes from the record even when
     * the patient never tapped. A PRN/unsupported/inactive schedule yields none.
     *
     * Two dose times that collapse onto the same instant in a DST gap (e.g.
     * 02:30 and 03:30 on a spring-forward day) are one occurrence, and an
     * occurrence exactly at [from] is excluded so adjacent windows cannot
     * double-count the boundary dose.
     */
    fun occurrencesBetween(
        zone: TimeZone,
        schedule: MedicationSchedule,
        from: Instant,
        to: Instant,
    ): List<NextDose> {
        if (!schedule.hasSchedule || to <= from) return emptyList()
        val anchor = schedule.anchor
        val start = schedule.start
        val end = schedule.end
        val firstDate = from.toLocalDateTime(zone).date
        val lastDate = to.toLocalDateTime(zone).date
        val occurrences = mutableListOf<NextDose>()
        var date = firstDate
        while (date <= lastDate) {
            if ((start == null || date >= start) &&
                (end == null || date <= end) &&
                matches(schedule, date, anchor)
            ) {
                for (dose in schedule.times) {
                    val instant = date.atTime(dose.hour, dose.minute).toInstant(zone)
                    if (instant > from && instant <= to && occurrences.none { it.time == instant }) {
                        occurrences += NextDose(instant, date, dose)
                    }
                }
            }
            date = date.plus(1, DateTimeUnit.DAY)
        }
        return occurrences
    }

    private fun matches(
        schedule: MedicationSchedule,
        date: LocalDate,
        anchor: LocalDate?,
    ): Boolean {
        if (schedule.daysOfWeek.isNotEmpty() && date.dayOfWeek.isoDayNumber !in schedule.daysOfWeek) return false
        val every = schedule.everyNDays
        if (every != null && every > 1) {
            val phase = anchor ?: return false
            val delta = phase.daysUntil(date)
            if (((delta % every) + every) % every != 0) return false
        }
        return true
    }

    private sealed interface Interval {
        data object Daily : Interval

        data object Unsupported : Interval

        data class Every(val days: Int) : Interval
    }

    private fun JsonObject.interval(hasWeekdays: Boolean): Interval {
        val count = int("frequency") ?: 1
        val period = int("period") ?: 1
        if (period <= 0 || count <= 0) return Interval.Daily
        val unit = string("periodUnit", "period_unit")?.trim()?.lowercase()
        return when (unit) {
            null, "", "d", "day", "days" ->
                when {
                    count > 1 && period > 1 -> Interval.Unsupported
                    count > 1 -> Interval.Daily
                    period > 1 -> Interval.Every(period)
                    else -> Interval.Daily
                }
            "wk", "w", "week", "weeks" ->
                when {
                    hasWeekdays -> Interval.Daily
                    count > 1 -> Interval.Unsupported
                    else -> Interval.Every(period * 7)
                }
            else -> Interval.Unsupported
        }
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

    private fun JsonObject.stringOrNull(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key ->
            (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content
        }

    private fun JsonObject.string(vararg keys: String): String? = stringOrNull(*keys)

    private fun JsonObject.strings(vararg keys: String): List<String> =
        keys.firstNotNullOfOrNull { key ->
            when (val value = this[key]) {
                is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.takeUnless { p -> p is JsonNull }?.content }
                is JsonPrimitive -> if (value is JsonNull) null else listOf(value.content)
                else -> null
            }
        } ?: emptyList()

    /** FHIR projection: `dosage: [{"asNeededBoolean": true}]`. */
    private fun dosageAsNeeded(dosage: JsonElement?): Boolean? {
        val entries =
            when (dosage) {
                is JsonArray -> dosage.filterIsInstance<JsonObject>()
                is JsonObject -> listOf(dosage)
                else -> emptyList()
            }
        return entries.firstNotNullOfOrNull { it.bool("asNeededBoolean", "as_needed_boolean") }
    }
}
