package io.healthassistant.android.alerts

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.healthassistant.android.R
import io.healthassistant.android.data.ConnectionNotificationLedger
import io.healthassistant.android.notifications.NotificationChannels
import io.healthassistant.android.ui.components.alertFireHaptic
import io.healthassistant.android.ui.components.formatValue
import io.healthassistant.android.ui.navigation.HARoutes
import io.healthassistant.shared.alerts.AlertRule
import io.healthassistant.shared.alerts.Breach
import io.healthassistant.shared.healthconnect.HcType

/** M5 local breach notifications. They post on the same `ha_anomaly` channel
 *  as server biomarker alerts, so muting that alert topic mutes both. One
 *  stable notification id per rule — a re-fire replaces the previous
 *  notification instead of stacking. */
object AlertNotifications {
    private const val NOTIF_ID_BASE = 3000
    private const val NOTIF_ID_SPREAD = 100_000

    fun notificationId(ruleId: String): Int = NOTIF_ID_BASE + Math.floorMod(ruleId.hashCode(), NOTIF_ID_SPREAD)

    @SuppressLint("MissingPermission")
    fun postBreach(
        context: Context,
        title: String,
        text: String,
        ruleId: String,
        biomarkerCode: String?,
    ) {
        val notifId = notificationId(ruleId)
        val contentIntent: PendingIntent? =
            biomarkerCode
                ?.takeIf { it.isNotBlank() }
                ?.let { code ->
                    PendingIntent.getActivity(
                        context,
                        notifId,
                        NotificationChannels.openRouteIntent(context, HARoutes.biomarkerDetail(code)),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                }
        val notif =
            NotificationCompat
                .Builder(context, NotificationChannels.forLocalAlert().id)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .apply { contentIntent?.let { setContentIntent(it) } }
                .setAutoCancel(true)
                .build()
        runCatching { NotificationManagerCompat.from(context).notify(notifId, notif) }
        ConnectionNotificationLedger.recordForActive(context, notifId)
    }
}

/** The engine's notification side: renders a breach in plain language —
 *  "Heart rate is above 120 for 5 minutes. Latest reading: 135 bpm." — using
 *  the rule's denormalized name (catalog name at rule-build time) with the
 *  HcType table as fallback. */
class AndroidAlertNotifier(
    private val context: Context,
) : AlertEngine.AlertNotifier {
    override fun onBreach(
        breach: Breach,
        rule: AlertRule,
    ) {
        val condition = AlertPhrases.condition(rule, ::formatValue) ?: return
        val duration = AlertPhrases.duration(rule.timeWindowSec)
        val conditionText =
            joinNotNull(
                context.getString(condition.res, *condition.args.toTypedArray()),
                duration?.let { context.getString(it.res, *it.args.toTypedArray()) },
            )
        val type = HcType.byCode(breach.biomarkerCode)
        val latest =
            joinNotNull(
                formatValue(breach.value),
                type?.defaultUnit,
            )
        alertFireHaptic(context)
        AlertNotifications.postBreach(
            context,
            title = context.getString(R.string.alert_notif_title),
            text = context.getString(R.string.alert_notif_body, displayName(breach, rule), conditionText, latest),
            ruleId = rule.id,
            biomarkerCode = breach.biomarkerCode,
        )
    }

    private fun displayName(
        breach: Breach,
        rule: AlertRule,
    ): String = rule.biomarkerName ?: HcType.byCode(breach.biomarkerCode)?.display ?: breach.biomarkerCode

    private fun joinNotNull(
        first: String,
        second: String?,
    ): String = if (second == null) first else "$first $second"
}
