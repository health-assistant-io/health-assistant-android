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
class GlucoseLocalizationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `cgm analytics copy resolves in german`() {
        assertEquals("CGM-Analyse", context.getString(R.string.cgm_analytics_title))
        assertEquals("Zeitraum", context.getString(R.string.cgm_analytics_period))
        assertEquals("14 Tage", context.getString(R.string.cgm_period_14))
        assertNotEquals(
            "CGM analytics",
            context.getString(R.string.cgm_analytics_title),
        )
    }

    @Test
    fun `cgm analytics metrics and states resolve in german`() {
        assertNotEquals("Time in range", context.getString(R.string.cgm_metric_time_in_range))
        assertNotEquals("Mean glucose", context.getString(R.string.cgm_metric_mean))
        assertNotEquals(
            "GMI is an estimate from sensor glucose, not a lab HbA1c.",
            context.getString(R.string.cgm_gmi_caveat),
        )
        assertNotEquals(
            "Loading CGM analytics…",
            context.getString(R.string.cgm_analytics_loading),
        )
        assertNotEquals(
            "Couldn't load CGM analytics.",
            context.getString(R.string.cgm_analytics_error),
        )
        assertNotEquals(
            "Informational summary statistics from stored glucose readings, not a diagnosis or treatment recommendation.",
            context.getString(R.string.cgm_analytics_disclaimer),
        )
    }

    @Test
    fun `cgm agp copy resolves in german`() {
        assertNotEquals(
            "24-hour glucose profile (AGP)",
            context.getString(R.string.cgm_agp_title),
        )
        assertNotEquals(
            "Not enough days with data for the 24-hour profile",
            context.getString(R.string.cgm_agp_reason_days),
        )
        assertEquals("14 h", context.getString(R.string.cgm_agp_hour_label, 14))
    }
}
