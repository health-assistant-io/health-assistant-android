package io.healthassistant.android

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Greek resource pipeline under the `el` qualifier: the localized values-el
 * entries resolve (not the English fallbacks).
 *
 * Greek is the reference non-English locale — it predates the family
 * translation tool and is hand-maintained — so this asserts real resolution for
 * it. Parity across all six locales is `LocaleParityTest`; family keys are
 * `FamilyStringsTest`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "el")
class GreekStringsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun greek_strings_resolve() {
        assertEquals("Ενημερωμένο", context.getString(R.string.home_up_to_date))
        assertEquals("Αρχική", context.getString(R.string.nav_home))
        assertEquals("Βιοδείκτες", context.getString(R.string.biomarkers_title))
        assertEquals("Εμφάνιση", context.getString(R.string.appearance_title))
        assertEquals("Συγχρονισμός τώρα", context.getString(R.string.home_sync_now))
        assertEquals(
            "Δεν υπάρχουν μετρήσεις ακόμη. Συνδέστε μια συσκευή ή προσθέστε μια μέτρηση χειροκίνητα.",
            context.getString(R.string.home_empty_no_readings),
        )
    }

    @Test
    fun brand_names_stay_untranslated() {
        assertEquals("Health Assistant", context.getString(R.string.app_name))
        assertEquals("Health Connect", context.getString(R.string.settings_health_connect))
    }
}
