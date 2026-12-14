package io.healthassistant.android.notifications

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.R
import io.healthassistant.android.work.PushNotifications
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A push must be posted in the app's language, not the phone's.
 *
 * The server's template is English by design (PHI-free), so the app composes the
 * sentence itself from the envelope `type`. On API < 33 `AppCompatDelegate`
 * swaps resources per activity, so a receiver's own `context.resources` can
 * still be the system locale — `PushNotifications.localizedContext` reads the
 * per-app choice instead.
 *
 * Robolectric does not apply `setApplicationLocales` to
 * `createConfigurationContext`, so the locale is injected explicitly here; the
 * production default argument is the AppCompat value.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class PushLocaleTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun resetLocales() {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
    }

    @Test
    fun german_resolves_its_own_copy() {
        assertEquals(
            "Medikamentenerinnerung",
            localized("de").getString(R.string.push_medication_reminder_title),
        )
        assertEquals(
            "Zeit für eine geplante Dosis.",
            localized("de").getString(R.string.push_medication_reminder_body),
        )
    }

    @Test
    fun chinese_resolves_from_the_zh_Hans_qualifier() {
        assertEquals("用药提醒", localized("zh-Hans").getString(R.string.push_medication_reminder_title))
    }

    @Test
    fun greek_and_french_resolve_their_own_copy() {
        assertEquals("Υπενθύμιση φαρμάκου", localized("el").getString(R.string.push_medication_reminder_title))
        assertEquals("Rappel de médicament", localized("fr").getString(R.string.push_medication_reminder_title))
    }

    @Test
    fun without_a_per_app_language_the_system_locale_is_used() {
        val none = LocaleListCompat.getEmptyLocaleList()
        assertEquals(context, PushNotifications.localizedContext(context, none))
    }

    private fun localized(tag: String): Context = PushNotifications.localizedContext(context, LocaleListCompat.forLanguageTags(tag))
}
