package io.healthassistant.android.web

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import io.healthassistant.shared.onboarding.CleartextDecision
import io.healthassistant.shared.onboarding.TransportPolicy
import java.net.URI

/**
 * Joins a web-app origin with an in-app path, or `null` when no origin is
 * known. `"https://host/"` + `"ai-assistant"` → `"https://host/ai-assistant"`.
 * Internal: user-facing launches must go through the origin-validating helpers
 * below instead of joining an untrusted origin directly.
 */
internal fun webAppUrl(
    origin: String?,
    path: String = "",
): String? {
    if (origin.isNullOrBlank()) return null
    val base = origin.trim().trimEnd('/')
    if (base.startsWith("http").not()) return null
    if (path.isBlank()) return base
    return "$base/${path.trimStart('/')}"
}

const val INTEGRATIONS_WEB_PATH: String = "settings/integrations"

private const val DEFAULT_HTTPS_PORT = 443
private const val DEFAULT_HTTP_PORT = 80
private const val MAX_WEB_URL_CHARS = 512

private fun String.hasControlOrWhitespace(): Boolean = any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7f }

private fun hasEncodedAuthority(uri: URI): Boolean = uri.rawAuthority?.any { it == '%' || it == '\\' } == true

private data class TrustedOrigin(
    val scheme: String,
    val host: String,
    val effectivePort: Int,
)

private fun baseOrigin(
    connectionBaseUrl: String?,
    allowCleartext: Boolean,
): TrustedOrigin? {
    val raw = connectionBaseUrl?.takeIf { it.isNotEmpty() } ?: return null
    if (raw.hasControlOrWhitespace()) return null
    val uri = runCatching { URI(raw) }.getOrNull() ?: return null
    if (uri.rawUserInfo != null || uri.userInfo != null) return null
    if (hasEncodedAuthority(uri)) return null
    val scheme = uri.scheme?.lowercase() ?: return null
    if (scheme != "https" && scheme != "http") return null
    if (scheme == "http") {
        if (!allowCleartext) return null
        if (TransportPolicy.decision(raw, allowCleartext) != CleartextDecision.Allowed) return null
    }
    val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    val explicitPort = uri.port
    if (explicitPort != -1 && explicitPort !in 1..65535) return null
    val effectivePort = explicitPort.takeIf { it != -1 } ?: if (scheme == "https") DEFAULT_HTTPS_PORT else DEFAULT_HTTP_PORT
    return TrustedOrigin(scheme = scheme, host = host, effectivePort = effectivePort)
}

/**
 * Validates a candidate origin against the configured connection base URL:
 * - same scheme as the base URL; `https` only unless the base URL is an
 *   explicitly allowed cleartext (`http` + `allowCleartext` +
 *   `TransportPolicy.Allowed`) local connection;
 * - exact host equality with the base URL host (no subdomains, trailing-dot,
 *   IDN or encoded-host tricks);
 * - no userinfo, query, fragment, whitespace or control characters;
 * - same effective port as the base URL (a non-default base port never accepts
 *   the scheme-default port, and a default-port base never accepts an odd port).
 */
private fun trustedOriginUrl(
    candidateOrigin: String?,
    connectionBaseUrl: String?,
    path: String,
    allowCleartext: Boolean,
): String? {
    val base = baseOrigin(connectionBaseUrl, allowCleartext) ?: return null
    val origin = candidateOrigin?.takeIf { it.isNotEmpty() } ?: return null
    if (origin.hasControlOrWhitespace() || origin.length > MAX_WEB_URL_CHARS) return null
    val url = webAppUrl(origin, path) ?: return null
    if (url.length > MAX_WEB_URL_CHARS) return null
    val target = runCatching { URI(url) }.getOrNull() ?: return null
    if (target.rawUserInfo != null || target.userInfo != null) return null
    if (hasEncodedAuthority(target)) return null
    if (target.rawQuery != null || target.rawFragment != null || target.fragment != null) return null
    val scheme = target.scheme?.lowercase() ?: return null
    if (scheme != base.scheme) return null
    val host = target.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    if (host != base.host) return null
    val explicitPort = target.port
    if (explicitPort != -1 && explicitPort !in 1..65535) return null
    val defaultPort = if (scheme == "https") DEFAULT_HTTPS_PORT else DEFAULT_HTTP_PORT
    val effectivePort = explicitPort.takeIf { it != -1 } ?: defaultPort
    if (effectivePort != base.effectivePort) return null
    return url
}

/**
 * The guarded web hand-off URL: [frontendOrigin] must match the configured
 * connection's scheme, host and effective port (default port only when the
 * base is itself on the default). The frontend origin comes from the unsigned
 * `/status` probe, so a mismatched, userinfo-carrying, odd-port or cleartext
 * origin is refused instead of opening a phishing host.
 */
fun trustedWebAppUrl(
    frontendOrigin: String?,
    connectionBaseUrl: String?,
    path: String = "",
    allowCleartext: Boolean = false,
): String? = trustedOriginUrl(frontendOrigin, connectionBaseUrl, path, allowCleartext)

/**
 * A trusted advertised frontend origin for [path], or the configured
 * connection base URL path when the advertised origin is untrusted. Returns
 * null when the connection base URL itself is missing or fails the transport
 * policy (callers do not launch).
 */
fun trustedWebAppUrlOrBase(
    frontendOrigin: String?,
    connectionBaseUrl: String?,
    path: String = "",
    allowCleartext: Boolean = false,
): String? {
    trustedOriginUrl(frontendOrigin, connectionBaseUrl, path, allowCleartext)?.let { return it }
    return trustedOriginUrl(connectionBaseUrl, connectionBaseUrl, path, allowCleartext)
}

/**
 * The configured connection's Integrations page. A trusted advertised frontend
 * origin is used when it matches the connection base URL scheme/host/port;
 * otherwise the configured connection base URL path is used instead. Returns
 * null when the connection base URL itself is missing or fails the transport
 * policy (no launch, caller explains).
 */
fun integrationsWebUrl(
    frontendOrigin: String?,
    connectionBaseUrl: String?,
    allowCleartext: Boolean = false,
): String? =
    trustedWebAppUrlOrBase(
        frontendOrigin = frontendOrigin,
        connectionBaseUrl = connectionBaseUrl,
        path = INTEGRATIONS_WEB_PATH,
        allowCleartext = allowCleartext,
    )

/**
 * Opens web-app URLs in a Chrome Custom Tab (warmed via [warmUp]), falling
 * back to a plain browser view intent when no Custom Tabs provider answers.
 * The app never holds the web session — login happens in the browser.
 */
object WebAppLauncher {
    private const val WEB_THEME_COLOR = 0xFF3B82F6.toInt()

    fun warmUp(context: Context) {
        runCatching {
            val browserPackage = CustomTabsClient.getPackageName(context, emptyList()) ?: return
            CustomTabsClient.connectAndInitialize(context, browserPackage)
        }
    }

    internal fun launch(
        context: Context,
        url: String,
    ) {
        val uri = Uri.parse(url)
        val customTabsLaunched =
            runCatching {
                CustomTabsIntent
                    .Builder()
                    .setShowTitle(true)
                    .setDefaultColorSchemeParams(
                        CustomTabColorSchemeParams
                            .Builder()
                            .setToolbarColor(WEB_THEME_COLOR)
                            .build(),
                    ).build()
                    .launchUrl(context, uri)
            }.isSuccess
        if (!customTabsLaunched) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        }
    }
}
