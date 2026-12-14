package io.healthassistant.android.ui

import android.content.Context
import android.os.LocaleList
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import java.util.Locale

/**
 * Picks the first configured locale, falling back to the default locale list
 * when the configuration is empty. This is the pure core of [appLocale].
 */
internal fun resolveAppLocale(
    configured: List<Locale>,
    fallback: List<Locale>,
): Locale = configured.firstOrNull() ?: fallback.firstOrNull() ?: Locale.ROOT

internal fun LocaleList.toLocales(): List<Locale> = (0 until size()).map { this[it] }

/**
 * The app's current locale from Compose's resource configuration. Unlike
 * `Locale.getDefault()`, this follows a per-app language switch on API < 33,
 * where AppCompat delegates swap resources without updating the JVM default.
 */
@Composable
internal fun appLocale(): Locale =
    resolveAppLocale(
        configured = LocalConfiguration.current.locales.toLocales(),
        fallback = LocaleList.getDefault().toLocales(),
    )

/** The app's current locale from a Context's resource configuration. */
internal fun appLocale(context: Context): Locale =
    resolveAppLocale(
        configured =
            context.resources.configuration.locales
                .toLocales(),
        fallback = LocaleList.getDefault().toLocales(),
    )
