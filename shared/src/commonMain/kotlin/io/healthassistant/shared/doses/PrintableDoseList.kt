package io.healthassistant.shared.doses

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** One actual dose in a printable list: when it was reported, what was taken and its status. */
data class PrintableDose(
    val atMs: Long,
    val medication: String,
    val status: String,
)

/**
 * W2.2.3 — the plain "what was actually taken" list.
 *
 * Only occurrences with a real Taken or Skipped action appear (a snooze is a
 * deferral, not a dose), and the time printed is the action time. The content is
 * exactly what the medication screen already shows: no extra PHI, no network,
 * nothing logged. The caller owns the localized title/status labels so the text
 * follows the app language.
 */
object PrintableDoseList {
    fun entries(
        rows: List<LocalDoseRow>,
        medicationId: String,
        names: Map<String, String>,
        fromMs: Long,
        toMs: Long,
    ): List<PrintableDose> =
        rows
            .filter { it.medicationId == medicationId }
            .groupBy { it.medicationId to it.scheduledAtMs }
            .mapNotNull { (key, group) ->
                val (medicationId, scheduledAtMs) = key
                val state = DoseLedger.occurrenceState(group, medicationId, scheduledAtMs) ?: return@mapNotNull null
                val atMs =
                    when (state.status) {
                        DoseAction.TAKEN.wire -> state.takenAtMs
                        DoseAction.SKIPPED.wire -> state.skippedAtMs
                        else -> null
                    } ?: return@mapNotNull null
                if (atMs !in fromMs..toMs) return@mapNotNull null
                PrintableDose(
                    atMs = atMs,
                    medication = names[medicationId]?.takeIf { it.isNotBlank() } ?: medicationId,
                    status = state.status,
                )
            }.sortedBy { it.atMs }

    fun render(
        rows: List<LocalDoseRow>,
        medicationId: String,
        names: Map<String, String>,
        fromMs: Long,
        toMs: Long,
        zone: TimeZone,
        title: String,
        takenLabel: String,
        skippedLabel: String,
        emptyLabel: String,
    ): String {
        val entries = entries(rows, medicationId, names, fromMs, toMs)
        return buildString {
            appendLine(title)
            if (entries.isEmpty()) {
                appendLine(emptyLabel)
            } else {
                entries.forEach { dose ->
                    val local = instantAt(dose.atMs, zone)
                    val status =
                        when (dose.status) {
                            DoseAction.TAKEN.wire -> takenLabel
                            DoseAction.SKIPPED.wire -> skippedLabel
                            else -> dose.status
                        }
                    appendLine("$local — ${dose.medication} — $status")
                }
            }
        }
    }

    private fun instantAt(
        atMs: Long,
        zone: TimeZone,
    ): String {
        val local = kotlin.time.Instant.fromEpochMilliseconds(atMs).toLocalDateTime(zone)
        return "${local.date} ${pad2(local.hour)}:${pad2(local.minute)}"
    }

    private fun pad2(value: Int): String = if (value < 10) "0$value" else value.toString()
}
