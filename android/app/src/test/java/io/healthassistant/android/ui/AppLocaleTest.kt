package io.healthassistant.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

class AppLocaleTest {
    @Test
    fun configuration_locale_wins_over_jvm_default() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val resolved = resolveAppLocale(listOf(Locale.GERMAN), listOf(Locale.ENGLISH))
            assertEquals("de", resolved.language)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun empty_configuration_falls_back_to_default_locale_list() {
        val resolved = resolveAppLocale(emptyList(), listOf(Locale.FRENCH))
        assertEquals(Locale.FRENCH, resolved)
    }

    @Test
    fun chart_formatter_uses_the_app_locale_not_the_jvm_default() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val appLocale = resolveAppLocale(listOf(Locale.GERMAN), listOf(Locale.ENGLISH))
            val formatted =
                DateTimeFormatter
                    .ofPattern("d MMM", appLocale)
                    .format(LocalDate.of(2026, 12, 1))
            assertTrue("expected German month abbreviation, got '$formatted'", formatted.contains("Dez."))
        } finally {
            Locale.setDefault(previous)
        }
    }
}
