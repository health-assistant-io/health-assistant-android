package io.healthassistant.shared.reminders

/**
 * Phase I → W2.1 — device-side medication reminder preference. Only the master
 * switch is left: the *times* are the medication record's schedule
 * ([MedicationSchedule]), so there is no global "reminder hour" to drift from
 * the prescription anymore.
 */
data class MedicationReminderPrefs(
    val enabled: Boolean = false,
)
