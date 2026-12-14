package io.healthassistant.android.ui

import androidx.annotation.StringRes
import io.healthassistant.android.R

/**
 * One shipped UI locale: its BCP-47 tag (used by `locales_config.xml` and the
 * per-app language switch), the matching resource directory, and the string
 * resource that names it in the current UI language.
 */
data class AppLocale(
    val tag: String,
    val resourceDir: String,
    @StringRes val labelRes: Int,
)

/**
 * Single app-side registry of shipped UI locales. Mirrors
 * `res/xml/locales_config.xml` and the `res/values-<code>/strings.xml`
 * directories; [AppLocalesTest] keeps all three in sync. A hyphenated BCP-47
 * tag needs a
 * `b+` resource qualifier: Simplified Chinese is `values-b+zh+Hans`, never
 * `values-zh`.
 */
object AppLocales {
    val shipped: List<AppLocale> =
        listOf(
            AppLocale(
                tag = "en",
                resourceDir = "values",
                labelRes = R.string.language_english,
            ),
            AppLocale(
                tag = "el",
                resourceDir = "values-el",
                labelRes = R.string.language_greek,
            ),
            AppLocale(
                tag = "de",
                resourceDir = "values-de",
                labelRes = R.string.language_german,
            ),
            AppLocale(
                tag = "fr",
                resourceDir = "values-fr",
                labelRes = R.string.language_french,
            ),
            AppLocale(
                tag = "es",
                resourceDir = "values-es",
                labelRes = R.string.language_spanish,
            ),
            AppLocale(
                tag = "zh-Hans",
                resourceDir = "values-b+zh+Hans",
                labelRes = R.string.language_chinese,
            ),
        )
}
