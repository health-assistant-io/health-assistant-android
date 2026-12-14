package io.healthassistant.android.ui

import android.os.LocaleList
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class AppLocaleConfigTest {
    @Test
    fun locale_list_de_wins_over_jvm_default_en() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val resolved =
                resolveAppLocale(
                    configured = LocaleList.forLanguageTags("de").toLocales(),
                    fallback = LocaleList.getDefault().toLocales(),
                )
            assertEquals("de", resolved.language)
        } finally {
            Locale.setDefault(previous)
        }
    }
}
