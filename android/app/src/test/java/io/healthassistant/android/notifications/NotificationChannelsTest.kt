package io.healthassistant.android.notifications

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.ui.navigation.HARoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** W2.4 — one channel per kind, with its importance and deep link, and the
 *  kind/type → channel mapping used when a notification is posted. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationChannelsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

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
        assertEquals(HARoutes.NOTIFICATIONS_SETTINGS, NotificationChannels.SECURITY.route)
        assertEquals(HARoutes.SYNC, NotificationChannels.SYNC.route)
        assertEquals(HARoutes.BIOMARKERS, NotificationChannels.ANOMALY.route)
        assertEquals(HARoutes.INBOX, NotificationChannels.GENERAL.route)

        val intent = NotificationChannels.openRouteIntent(context, NotificationChannels.MEDICATION.route)
        assertEquals(
            HARoutes.MEDICATIONS,
            intent.getStringExtra(io.healthassistant.android.widget.WidgetDeepLinks.EXTRA_OPEN_ROUTE),
        )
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
    fun `a push type maps to the channel that delivers its notification`() {
        assertEquals(NotificationChannels.MEDICATION, NotificationChannels.forType("medication"))
        assertEquals(NotificationChannels.MEDICATION, NotificationChannels.forType("medication_reminder"))
        assertEquals(NotificationChannels.RESULTS, NotificationChannels.forType("examination"))
        assertEquals(NotificationChannels.RESULTS, NotificationChannels.forType("clinical_alert"))
        assertEquals(NotificationChannels.SECURITY, NotificationChannels.forType("security_event"))
        assertEquals(NotificationChannels.SECURITY, NotificationChannels.forType("system_error"))
        assertEquals(NotificationChannels.SYNC, NotificationChannels.forType("sync"))
        assertEquals(NotificationChannels.ANOMALY, NotificationChannels.forType("biomarker_anomaly"))
        assertEquals(NotificationChannels.GENERAL, NotificationChannels.forType("something_else"))
    }
}
