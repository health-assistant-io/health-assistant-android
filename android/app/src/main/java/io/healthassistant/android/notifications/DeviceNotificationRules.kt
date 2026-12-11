package io.healthassistant.android.notifications

import android.content.Context
import io.healthassistant.android.alerts.AlertRulesRepository
import io.healthassistant.android.data.MedicationReminderRepository
import io.healthassistant.android.work.MedicationReminderToggle
import io.healthassistant.shared.notifications.DeviceNotificationRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** Device-only rules shown beside the server kinds in notification settings. */
interface DeviceNotificationRules {
    fun observe(): Flow<List<DeviceNotificationRule>>

    suspend fun setEnabled(
        id: String,
        enabled: Boolean,
    )
}

/**
 * Reads the local alert rules and the W2.1 medication reminder master from
 * their existing device stores. An edit here never touches the bridge.
 */
class StoreDeviceNotificationRules(
    private val context: Context,
    private val alerts: AlertRulesRepository,
    private val reminders: MedicationReminderRepository,
    private val connectionId: String,
    private val medicationLabel: String,
) : DeviceNotificationRules {
    override fun observe(): Flow<List<DeviceNotificationRule>> =
        combine(alerts.rulesFor(connectionId), reminders.prefs) { rules, prefs ->
            buildList {
                add(
                    DeviceNotificationRule(
                        id = MEDICATION_RULE_ID,
                        label = medicationLabel,
                        enabled = prefs.enabled,
                        group = "medication",
                    ),
                )
                rules.forEach { rule ->
                    add(
                        DeviceNotificationRule(
                            id = alertRuleId(rule.id),
                            label = rule.biomarkerName ?: rule.biomarkerCode,
                            enabled = rule.enabled,
                            group = "alert",
                        ),
                    )
                }
            }
        }

    override suspend fun setEnabled(
        id: String,
        enabled: Boolean,
    ) {
        when {
            id == MEDICATION_RULE_ID -> MedicationReminderToggle.setEnabled(context, reminders, enabled)
            id.startsWith(ALERT_PREFIX) -> alerts.setEnabled(id.removePrefix(ALERT_PREFIX), enabled)
        }
    }

    companion object {
        const val MEDICATION_RULE_ID = "device:medication_reminders"
        private const val ALERT_PREFIX = "device:alert:"

        fun alertRuleId(alertId: String): String = "$ALERT_PREFIX$alertId"
    }
}
