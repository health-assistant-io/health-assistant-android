package io.healthassistant.android.devices

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class DeviceCatalogActionsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun `allowed play store link opens a browsable view intent`() {
        DeviceCatalogActions.openCompanionStore(
            app,
            "https://play.google.com/store/apps/details?id=com.acme.demo",
            "com.acme.demo",
        )

        val intent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(intent)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertTrue(intent.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertEquals("https://play.google.com/store/apps/details?id=com.acme.demo", intent.dataString)
    }

    @Test
    fun `refused link never starts an activity`() {
        DeviceCatalogActions.openCompanionStore(app, "https://evil.example/app", "com.acme.demo")

        assertNull(Shadows.shadowOf(app).nextStartedActivity)
    }
}
