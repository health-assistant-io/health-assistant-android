package io.healthassistant.android.notifications

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.ui.navigation.HARoutes
import io.healthassistant.android.widget.WidgetDeepLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** W2.4 — one channel per kind, with its importance and deep link, and the
 *  server-enum → channel mapping used when a notification is posted. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationChannelsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Copied from core `NotificationType` (backend/app/models/enums.py). */
    private val serverTypes =
        listOf(
            "MEDICATION_REMINDER",
            "EXAMINATION_REMINDER",
            "BIOMARKER_ALERT",
            "BIOMARKER_THRESHOLD",
            "OUT_OF_RANGE",
            "CALENDAR_EVENT",
            "AI_SUGGESTION",
            "HITL_TASK",
            "AGENT_RESULT",
            "INTEGRATION_EVENT",
            "SYNC_FAILURE",
            "SYSTEM_UPDATE",
            "SYSTEM_BROADCAST",
            "SYSTEM_ERROR",
            "CLINICAL_EVENT",
            "SECURITY_EVENT",
            "CUSTOM",
        )

    private val expectedChannels =
        mapOf(
            "MEDICATION_REMINDER" to NotificationChannels.MEDICATION,
            "EXAMINATION_REMINDER" to NotificationChannels.RESULTS,
            "BIOMARKER_ALERT" to NotificationChannels.ANOMALY,
            "BIOMARKER_THRESHOLD" to NotificationChannels.ANOMALY,
            "OUT_OF_RANGE" to NotificationChannels.ANOMALY,
            "CALENDAR_EVENT" to NotificationChannels.GENERAL,
            "AI_SUGGESTION" to NotificationChannels.GENERAL,
            "HITL_TASK" to NotificationChannels.GENERAL,
            "AGENT_RESULT" to NotificationChannels.GENERAL,
            "INTEGRATION_EVENT" to NotificationChannels.SYNC,
            "SYNC_FAILURE" to NotificationChannels.SYNC,
            "SYSTEM_UPDATE" to NotificationChannels.GENERAL,
            "SYSTEM_BROADCAST" to NotificationChannels.GENERAL,
            "SYSTEM_ERROR" to NotificationChannels.SECURITY,
            "CLINICAL_EVENT" to NotificationChannels.SECURITY,
            "SECURITY_EVENT" to NotificationChannels.SECURITY,
            "CUSTOM" to NotificationChannels.SECURITY,
        )

    @Test
    fun `every kind has one channel with its chosen importance`() {
        NotificationChannels.createAll(context)
        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val medication = mgr.getNotificationChannel(NotificationChannels.MEDICATION.id)
        val results = mgr.getNotificationChannel(NotificationChannels.RESULTS.id)
        val security = mgr.getNotificationChannel(NotificationChannels.SECURITY.id)
        val sync = mgr.getNotificationChannel(NotificationChannels.SYNC.id)
        val anomaly = mgr.getNotificationChannel(NotificationChannels.ANOMALY.id)
        val general = mgr.getNotificationChannel(NotificationChannels.GENERAL.id)

        assertNotNull(medication)
        assertNotNull(results)
        assertNotNull(security)
        assertNotNull(sync)
        assertNotNull(anomaly)
        assertNotNull(general)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, medication!!.importance)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, results!!.importance)
        assertEquals(NotificationManager.IMPORTANCE_LOW, sync!!.importance)
        assertTrue("security must be at least HIGH", security!!.importance >= NotificationManager.IMPORTANCE_HIGH)
        assertTrue(anomaly!!.importance >= NotificationManager.IMPORTANCE_HIGH)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, general!!.importance)
    }

    @Test
    fun `each kind deep links into its own screen`() {
        assertEquals(HARoutes.MEDICATIONS, NotificationChannels.MEDICATION.route)
        assertEquals(HARoutes.EXAMINATIONS, NotificationChannels.RESULTS.route)
        assertEquals("security opens the alert that needs attention", HARoutes.INBOX, NotificationChannels.SECURITY.route)
        assertEquals(HARoutes.SYNC, NotificationChannels.SYNC.route)
        assertEquals(HARoutes.BIOMARKERS, NotificationChannels.ANOMALY.route)
        assertEquals(HARoutes.INBOX, NotificationChannels.GENERAL.route)
        assertEquals(NotificationChannels.ANOMALY, NotificationChannels.forLocalAlert())
    }

    @Test
    fun `every server notification type maps explicitly`() {
        assertEquals("the test must cover the whole server enum", serverTypes.toSet(), expectedChannels.keys)
    }

    @Test
    fun `server type mapping uses the real enum values`() {
        serverTypes.forEach { type ->
            assertEquals(type, expectedChannels.getValue(type), NotificationChannels.forServerType(type))
        }
    }

    @Test
    fun `an unknown type cannot land on the general noise channel`() {
        val unknown = NotificationChannels.forServerType("SOME_FUTURE_TYPE")
        assertEquals(NotificationChannels.SECURITY, unknown)
        assertNotEquals(NotificationChannels.GENERAL, unknown)
        assertEquals(NotificationCategory.SECURITY, unknown.category)
    }

    @Test
    fun `a server kind maps to the channel that delivers its notification`() {
        assertEquals(NotificationChannels.MEDICATION, NotificationChannels.forServerKind("source:SCHEDULED"))
        assertEquals(NotificationChannels.RESULTS, NotificationChannels.forServerKind("source:CLINICAL"))
        assertEquals(NotificationChannels.RESULTS, NotificationChannels.forServerKind("source:RULE"))
        assertEquals(NotificationChannels.SECURITY, NotificationChannels.forServerKind("source:SYSTEM"))
        assertEquals(NotificationChannels.SYNC, NotificationChannels.forServerKind("source:INTEGRATION"))
        assertEquals(NotificationChannels.SYNC, NotificationChannels.forServerKind("integration:abc:daily"))
        assertEquals(NotificationChannels.GENERAL, NotificationChannels.forServerKind("channel:PUSH"))
    }

    @Test
    fun `an OS-muted channel is reported as muted for its rule`() {
        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.deleteNotificationChannel(NotificationChannels.ANOMALY.id)
        mgr.createNotificationChannel(
            android.app.NotificationChannel(
                NotificationChannels.ANOMALY.id,
                "muted anomaly",
                NotificationManager.IMPORTANCE_NONE,
            ),
        )

        assertTrue(NotificationChannels.isMuted(context, NotificationChannels.forRule("device:alert:1", device = true)))
        assertTrue(!NotificationChannels.isMuted(context, NotificationChannels.MEDICATION))
    }

    @Test
    fun `a notification intent cold-starts with its route and a repeat tap retargets`() {
        val first = NotificationChannels.openRouteIntent(context, NotificationChannels.MEDICATION.route)
        val second = NotificationChannels.openRouteIntent(context, NotificationChannels.SECURITY.route)

        assertEquals(HARoutes.MEDICATIONS, WidgetDeepLinks.openRoute(first))
        assertEquals(HARoutes.INBOX, WidgetDeepLinks.openRoute(second))
        assertNotEquals(WidgetDeepLinks.openRoute(first), WidgetDeepLinks.openRoute(second))
    }
}
