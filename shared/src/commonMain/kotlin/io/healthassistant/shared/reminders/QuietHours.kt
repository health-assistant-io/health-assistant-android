package io.healthassistant.shared.reminders

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * W2.3.3 (local half) — one device quiet-hours window, the same shape as the
 * server's `notifications.quiet_hours`
 * (`core/backend/app/services/notifications/quiet_hours.py`):
 *
 * - [start]/[end] are `HH:MM` wall-clock times; `start > end` wraps midnight;
 * - [timezone] is the IANA zone the window is evaluated in (a malformed id
 *   falls back to the caller's zone);
 * - [allowKinds] is the per-kind exempt list (e.g. `medication`), so the user
 *   can keep one kind audible inside the window.
 *
 * Off is represented by `null` (no window), and [parse] returns `null` for a
 * missing/malformed pair or `start == end` — a typo must never mute a patient's
 * safety alerts.
 */
data class QuietHoursWindow(
    val start: DoseTime,
    val end: DoseTime,
    val timezone: String,
    val allowKinds: Set<String> = emptySet(),
) {
    /** True when [now] falls inside the window in its own zone (or [fallback]); */
    fun isActive(
        now: Instant,
        fallbackZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Boolean {
        if (start == end) return false
        val zone = runCatching { TimeZone.of(timezone) }.getOrDefault(fallbackZone)
        val local = now.toLocalDateTime(zone)
        val current = DoseTime(local.hour, local.minute)
        return if (start < end) current >= start && current < end else current >= start || current < end
    }

    /**
     * True when a reminder of [kindId] from [source] is silenced right now.
     * Security/system/clinical alerts are never silenced, whatever the window
     * or allow list says — the same hard rule the server enforces.
     */
    fun suppresses(
        kindId: String?,
        source: String?,
        now: Instant,
        fallbackZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Boolean {
        if (!isActive(now, fallbackZone)) return false
        val kind = normalize(kindId)
        val origin = normalize(source)
        if (kind in NEVER_SUPPRESS || origin in NEVER_SUPPRESS) return false
        if (kind.isNotEmpty() && kind in allowKinds.map(::normalize)) return false
        return true
    }

    companion object {
        /** The kinds/sources a quiet window must never mute (safety-critical). */
        val NEVER_SUPPRESS: Set<String> = setOf("security", "system", "clinical")

        /**
         * Build a window from stored values; `null` means "off". Any malformed
         * part makes the whole window inert, mirroring the server.
         */
        fun parse(
            start: String?,
            end: String?,
            timezone: String?,
            allowKinds: Collection<String> = emptyList(),
        ): QuietHoursWindow? {
            val from = start?.let(DoseTime::parse) ?: return null
            val to = end?.let(DoseTime::parse) ?: return null
            if (from == to) return null
            return QuietHoursWindow(
                start = from,
                end = to,
                timezone = timezone?.trim()?.takeIf { it.isNotEmpty() } ?: "",
                allowKinds = allowKinds.map(::normalize).filter { it.isNotEmpty() }.toSet(),
            )
        }

        private fun normalize(value: String?): String =
            value.orEmpty().trim().lowercase().removePrefix("source:")
    }
}
