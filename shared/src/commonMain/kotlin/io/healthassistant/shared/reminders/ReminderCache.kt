package io.healthassistant.shared.reminders

import kotlinx.datetime.LocalDate

/**
 * One medication the local reminder can fire for: the display fields plus its
 * [schedule]. This is what the device caches (see [ReminderCache]) so a reminder
 * still fires offline with the schedule it derived from the last read.
 */
data class ReminderDose(
    val medicationId: String,
    val name: String,
    val dosage: String?,
    val schedule: MedicationSchedule,
)

/**
 * Line codec for the offline schedule cache (the app's DataStore has no JSON
 * dependency; the plan keeps one string). One record per line, fields split by
 * [FIELD]; display text is sanitized so it can never break the framing. A
 * corrupt line is skipped, never thrown, and PRN/no-time schedules are not
 * stored because they can never fire.
 */
object ReminderCache {
    private const val FIELD = '\u001f'
    private const val RECORD = '\n'
    private const val FIELDS = 7

    fun encode(doses: List<ReminderDose>): String =
        doses
            .filter { it.schedule.hasSchedule }
            .joinToString(RECORD.toString()) { dose ->
                listOf(
                    dose.medicationId,
                    dose.name,
                    dose.dosage ?: "",
                    dose.schedule.times.joinToString(",") { it.wire },
                    dose.schedule.daysOfWeek.sorted().joinToString(","),
                    dose.schedule.everyNDays?.toString() ?: "",
                    dose.schedule.anchor?.toString() ?: "",
                ).joinToString(FIELD.toString(), transform = ::clean)
            }

    fun decode(raw: String?): List<ReminderDose> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence().mapNotNull(::decodeLine).toList()
    }

    private fun decodeLine(line: String): ReminderDose? {
        if (line.isBlank()) return null
        val parts = line.split(FIELD)
        if (parts.size != FIELDS) return null
        val id = parts[0].takeIf { it.isNotBlank() } ?: return null
        val times = parts[3].split(',').mapNotNull { DoseTime.parse(it) }.distinct().sorted()
        if (times.isEmpty()) return null
        val days = parts[4].split(',').mapNotNull { it.toIntOrNull()?.takeIf { day -> day in 1..7 } }.toSet()
        val every = parts[5].toIntOrNull()?.takeIf { it > 1 }
        val anchor =
            parts[6].takeIf { it.isNotBlank() }?.let { raw ->
                runCatching { LocalDate.parse(raw) }.getOrNull()
            }
        return ReminderDose(
            medicationId = id,
            name = parts[1],
            dosage = parts[2].takeIf { it.isNotBlank() },
            schedule = MedicationSchedule(
                medicationId = id,
                times = times,
                daysOfWeek = days,
                everyNDays = every,
                anchor = anchor,
            ),
        )
    }

    private fun clean(value: String): String = value.replace(FIELD, ' ').replace(RECORD, ' ')
}
