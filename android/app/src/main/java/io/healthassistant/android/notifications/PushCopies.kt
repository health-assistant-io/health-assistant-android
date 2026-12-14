package io.healthassistant.android.notifications

import io.healthassistant.android.R

/**
 * The app's own copy for a server push, keyed by the envelope's `type`.
 *
 * The server sends a fixed, non-identifying template per notification kind
 * (`push_payload.py`: "Medication reminder" / "Time for a scheduled dose.") so
 * a lock screen never shows PHI. That template is English. Because the kind is
 * already in the envelope and the copy carries no data, the app can compose the
 * same sentence in its own language instead — the notification then matches the
 * app, the way the notification *channel* names already do.
 *
 * Unknown kinds return `null`; the receiver then falls back to the server's
 * text, so a newer server never loses a notification on an older app.
 */
internal data class PushCopy(
    val title: Int,
    val body: Int,
)

internal object PushCopies {
    private val byType: Map<String, PushCopy> =
        mapOf(
            "MEDICATION_REMINDER" to PushCopy(R.string.push_medication_reminder_title, R.string.push_medication_reminder_body),
            "EXAMINATION_REMINDER" to PushCopy(R.string.push_appointment_reminder_title, R.string.push_appointment_reminder_body),
            "BIOMARKER_ALERT" to PushCopy(R.string.push_health_alert_title, R.string.push_health_alert_body),
            "BIOMARKER_THRESHOLD" to PushCopy(R.string.push_health_alert_threshold_title, R.string.push_health_alert_threshold_body),
            "OUT_OF_RANGE" to PushCopy(R.string.push_out_of_range_title, R.string.push_out_of_range_body),
            "CALENDAR_EVENT" to PushCopy(R.string.push_calendar_reminder_title, R.string.push_calendar_reminder_body),
            "AI_SUGGESTION" to PushCopy(R.string.push_assistant_suggestion_title, R.string.push_assistant_suggestion_body),
            "HITL_TASK" to PushCopy(R.string.push_action_needed_title, R.string.push_action_needed_body),
            "AGENT_RESULT" to PushCopy(R.string.push_assistant_update_title, R.string.push_assistant_update_body),
            "INTEGRATION_EVENT" to PushCopy(R.string.push_integration_update_title, R.string.push_integration_update_body),
            "SYNC_FAILURE" to PushCopy(R.string.push_sync_problem_title, R.string.push_sync_problem_body),
            "SYSTEM_UPDATE" to PushCopy(R.string.push_system_notice_title, R.string.push_system_notice_body),
            "SYSTEM_BROADCAST" to PushCopy(R.string.push_system_broadcast_title, R.string.push_system_broadcast_body),
            "SYSTEM_ERROR" to PushCopy(R.string.push_system_error_title, R.string.push_system_error_body),
            "CLINICAL_EVENT" to PushCopy(R.string.push_clinical_update_title, R.string.push_clinical_update_body),
            "SECURITY_EVENT" to PushCopy(R.string.push_security_notice_title, R.string.push_security_notice_body),
            "DIGEST" to PushCopy(R.string.push_weekly_digest_title, R.string.push_weekly_digest_body),
            "CUSTOM" to PushCopy(R.string.push_generic_title, R.string.push_generic_body),
        )

    /** The localized copy for a server `type`, or null when this app has none. */
    fun forType(type: String): PushCopy? = byType[type.trim().uppercase()]

    /** Every type this app can render; the receiver's channel map must cover it. */
    fun types(): Set<String> = byType.keys
}
