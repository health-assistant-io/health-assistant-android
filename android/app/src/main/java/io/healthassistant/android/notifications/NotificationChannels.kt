package io.healthassistant.android.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import io.healthassistant.android.MainActivity
import io.healthassistant.android.R
import io.healthassistant.android.ui.navigation.HARoutes
import io.healthassistant.android.widget.WidgetDeepLinks

/** The app-level notification kinds that own a channel and a destination. */
enum class NotificationCategory { MEDICATION, RESULTS, SECURITY, SYNC, ANOMALY, GENERAL }

/** One stable channel: its id, importance and the screen its notification opens. */
data class NotificationChannelSpec(
    val category: NotificationCategory,
    val id: String,
    val nameRes: Int,
    val descriptionRes: Int,
    val importance: Int,
    val route: String,
)

/**
 * W2.4 — one channel per notification kind and the only place a kind/channel
 * mapping lives.
 *
 * Importance choices:
 * - medication — HIGH: a dose reminder is time-sensitive and must make a sound.
 * - results — DEFAULT: informative, can wait for the user to look.
 * - security — HIGH: sign-in/security alerts must not be silent (at least HIGH).
 * - sync — LOW: background sync status is low-noise.
 * - anomaly — HIGH: a reading out of range is safety-relevant.
 * - general — DEFAULT: announcements.
 *
 * Every notification posted by the app selects its channel through
 * [forCategory], [forServerKind] or [forServerType] so a kind's channel always
 * matches its notification, and a kind's notification always opens its own
 * screen. Local device-only alerts use [forLocalAlert].
 */
object NotificationChannels {
    val MEDICATION =
        NotificationChannelSpec(
            category = NotificationCategory.MEDICATION,
            id = "ha_medication",
            nameRes = R.string.notif_channel_medication,
            descriptionRes = R.string.notif_channel_medication_desc,
            importance = NotificationManager.IMPORTANCE_HIGH,
            route = HARoutes.MEDICATIONS,
        )

    val RESULTS =
        NotificationChannelSpec(
            category = NotificationCategory.RESULTS,
            id = "ha_examination",
            nameRes = R.string.notif_channel_results,
            descriptionRes = R.string.notif_channel_results_desc,
            importance = NotificationManager.IMPORTANCE_DEFAULT,
            route = HARoutes.EXAMINATIONS,
        )

    val SECURITY =
        NotificationChannelSpec(
            category = NotificationCategory.SECURITY,
            id = "ha_clinical_alert",
            nameRes = R.string.notif_channel_security,
            descriptionRes = R.string.notif_channel_security_desc,
            importance = NotificationManager.IMPORTANCE_HIGH,
            route = HARoutes.INBOX,
        )

    val SYNC =
        NotificationChannelSpec(
            category = NotificationCategory.SYNC,
            id = "ha_sync",
            nameRes = R.string.notif_channel_sync,
            descriptionRes = R.string.notif_channel_sync_desc,
            importance = NotificationManager.IMPORTANCE_LOW,
            route = HARoutes.SYNC,
        )

    val ANOMALY =
        NotificationChannelSpec(
            category = NotificationCategory.ANOMALY,
            id = "ha_anomaly",
            nameRes = R.string.notif_channel_anomaly,
            descriptionRes = R.string.notif_channel_anomaly_desc,
            importance = NotificationManager.IMPORTANCE_HIGH,
            route = HARoutes.BIOMARKERS,
        )

    val GENERAL =
        NotificationChannelSpec(
            category = NotificationCategory.GENERAL,
            id = "ha_general",
            nameRes = R.string.notif_channel_general,
            descriptionRes = R.string.notif_channel_general_desc,
            importance = NotificationManager.IMPORTANCE_DEFAULT,
            route = HARoutes.INBOX,
        )

    val all: List<NotificationChannelSpec> = listOf(MEDICATION, RESULTS, SECURITY, SYNC, ANOMALY, GENERAL)

    fun forCategory(category: NotificationCategory): NotificationChannelSpec =
        when (category) {
            NotificationCategory.MEDICATION -> MEDICATION
            NotificationCategory.RESULTS -> RESULTS
            NotificationCategory.SECURITY -> SECURITY
            NotificationCategory.SYNC -> SYNC
            NotificationCategory.ANOMALY -> ANOMALY
            NotificationCategory.GENERAL -> GENERAL
        }

    fun forChannelId(channelId: String): NotificationChannelSpec = all.firstOrNull { it.id == channelId } ?: GENERAL

    /** Map a server `kind_id` to the channel that delivers its notification. */
    fun forServerKind(kindId: String): NotificationChannelSpec =
        when {
            kindId == "source:SCHEDULED" -> MEDICATION
            kindId == "source:CLINICAL" || kindId == "source:RULE" -> RESULTS
            kindId == "source:SYSTEM" || kindId.uppercase().contains("SECURITY") -> SECURITY
            kindId == "source:INTEGRATION" || kindId.startsWith("integration:") -> SYNC
            else -> GENERAL
        }

    /**
     * Every value of the server `NotificationType` enum, each mapped explicitly.
     * The push envelope sends `notification.type.value` (uppercase), so a
     * lowercase/invented name must never be treated as a server type.
     *
     * Unknown/new enum values land on [SECURITY], never on [GENERAL]: a future
     * server type is safety-relevant until proven otherwise, and the noise
     * channel may already be muted by the user.
     */
    private val SERVER_TYPE_CHANNELS: Map<String, NotificationChannelSpec> =
        mapOf(
            "MEDICATION_REMINDER" to MEDICATION,
            "EXAMINATION_REMINDER" to RESULTS,
            "BIOMARKER_ALERT" to ANOMALY,
            "BIOMARKER_THRESHOLD" to ANOMALY,
            "OUT_OF_RANGE" to ANOMALY,
            "CALENDAR_EVENT" to GENERAL,
            "AI_SUGGESTION" to GENERAL,
            "HITL_TASK" to GENERAL,
            "AGENT_RESULT" to GENERAL,
            "INTEGRATION_EVENT" to SYNC,
            "SYNC_FAILURE" to SYNC,
            "SYSTEM_UPDATE" to GENERAL,
            "SYSTEM_BROADCAST" to GENERAL,
            "SYSTEM_ERROR" to SECURITY,
            "CLINICAL_EVENT" to SECURITY,
            "SECURITY_EVENT" to SECURITY,
            "CUSTOM" to SECURITY,
        )

    /** Map a server push `type` (the enum value) to its delivery channel. */
    fun forServerType(type: String): NotificationChannelSpec = SERVER_TYPE_CHANNELS[type.uppercase()] ?: SECURITY

    /** A local device-only alert (M5 threshold rule) posts on the anomaly topic. */
    fun forLocalAlert(): NotificationChannelSpec = ANOMALY

    /** The channel behind a settings row (server kind id or device rule id). */
    fun forRule(
        ruleId: String,
        device: Boolean,
    ): NotificationChannelSpec =
        if (device) {
            when {
                ruleId == "device:medication_reminders" -> MEDICATION
                ruleId.startsWith("device:alert:") -> ANOMALY
                else -> GENERAL
            }
        } else {
            forServerKind(ruleId)
        }

    /** True when the OS-level channel is muted, so the in-app row must say so. */
    fun isMuted(
        context: Context,
        spec: NotificationChannelSpec,
    ): Boolean =
        NotificationManagerCompat
            .from(context)
            .getNotificationChannel(spec.id)
            ?.importance == NotificationManager.IMPORTANCE_NONE

    fun channelSettingsIntent(
        context: Context,
        channelId: String,
    ): Intent =
        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
        }

    fun createAll(context: Context) {
        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        all.forEach { spec ->
            if (mgr.getNotificationChannel(spec.id) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(
                        spec.id,
                        context.getString(spec.nameRes),
                        spec.importance,
                    ).apply { description = context.getString(spec.descriptionRes) },
                )
            }
        }
    }

    /** Deep link into the screen that matches this kind. */
    fun contentIntent(
        context: Context,
        spec: NotificationChannelSpec,
        requestCode: Int,
    ): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            openRouteIntent(context, spec.route),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    fun openRouteIntent(
        context: Context,
        route: String,
    ): Intent =
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(WidgetDeepLinks.EXTRA_OPEN_ROUTE, route)
        }
}
