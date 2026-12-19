package io.healthassistant.android

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "de")
class DeviceCatalogLocalizationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `health connect record type labels resolve in german`() {
        assertEquals("Herzfrequenz", context.getString(R.string.devices_hc_heart_rate))
        assertEquals("Schritte", context.getString(R.string.devices_hc_steps))
        assertNotEquals("Heart Rate", context.getString(R.string.devices_hc_heart_rate))
    }

    @Test
    fun `connected apps copy resolves in german`() {
        assertNotEquals(
            "Apps that wrote records Health Assistant reads in the last 30 days",
            context.getString(R.string.devices_connected_apps_subtitle),
        )
        assertNotEquals(
            "No apps have written the Health Assistant record types in the last 30 days yet.",
            context.getString(R.string.devices_connected_apps_empty),
        )
    }
}
