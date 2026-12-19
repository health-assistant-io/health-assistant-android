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
 */
fun webAppUrl(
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

private data class TrustedOrigin(
    val scheme: String,
    val host: String,
    val effectivePort: Int,
)

private fun baseOrigin(
    connectionBaseUrl: String?,
    allowCleartext: Boolean,
): TrustedOrigin? {
    val raw = connectionBaseUrl?.trim().orEmpty()
    if (raw.isEmpty() || raw.any { it.isWhitespace() }) return null
    val uri = runCatching { URI(raw) }.getOrNull() ?: return null
    if (uri.rawUserInfo != null || uri.userInfo != null) return null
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
 * - `https` only, unless the base URL is an explicitly allowed cleartext
 *   (`http` + `allowCleartext` + `TransportPolicy.Allowed`) local connection;
 * - exact host equality with the base URL host (no subdomains);
 * - no userinfo, query or fragment;
 * - port is the scheme default (443/80) or the base URL's own effective port.
 */
private fun trustedOriginUrl(
    candidateOrigin: String?,
    connectionBaseUrl: String?,
    path: String,
    allowCleartext: Boolean,
): String? {
    val base = baseOrigin(connectionBaseUrl, allowCleartext) ?: return null
    val origin = candidateOrigin?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (origin.any { it.isWhitespace() } || origin.length > MAX_WEB_URL_CHARS) return null
    val url = webAppUrl(origin, path) ?: return null
    if (url.length > MAX_WEB_URL_CHARS) return null
    val target = runCatching { URI(url) }.getOrNull() ?: return null
    if (target.rawUserInfo != null || target.userInfo != null) return null
    if (target.rawQuery != null || target.rawFragment != null) return null
    val scheme = target.scheme?.lowercase() ?: return null
    if (scheme != "https" && scheme != "http") return null
    if (scheme == "http" && base.scheme != "http") return null
    val host = target.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    if (host != base.host) return null
    val explicitPort = target.port
    if (explicitPort != -1 && explicitPort !in 1..65535) return null
    val defaultPort = if (scheme == "https") DEFAULT_HTTPS_PORT else DEFAULT_HTTP_PORT
    val effectivePort = explicitPort.takeIf { it != -1 } ?: defaultPort
    val allowedPorts =
        buildSet {
            add(defaultPort)
            if (scheme == base.scheme) add(base.effectivePort)
        }
    if (effectivePort !in allowedPorts) return null
    return url
}

/**
 * The guarded web hand-off URL: [frontendOrigin] must be **https**, on the
 * connection's configured host, on the scheme default port or the base URL's
 * own port. The frontend origin comes from the unsigned `/status` probe, so a
 * mismatched, userinfo-carrying, odd-port or cleartext origin is refused
 * instead of opening a phishing host.
 */
fun trustedWebAppUrl(
    frontendOrigin: String?,
    connectionBaseUrl: String?,
    path: String = "",
): String? = trustedOriginUrl(frontendOrigin, connectionBaseUrl, path, allowCleartext = false)

/**
 * The configured connection's Integrations page. A trusted advertised frontend
 * origin is used when it matches the connection base URL host and port policy;
 * otherwise the configured connection base URL path is used instead. Returns
 * null when the connection base URL itself is missing or fails the transport
 * policy (no launch, caller explains).
 */
fun integrationsWebUrl(
    frontendOrigin: String?,
    connectionBaseUrl: String?,
    allowCleartext: Boolean = false,
): String? {
    trustedOriginUrl(frontendOrigin, connectionBaseUrl, INTEGRATIONS_WEB_PATH, allowCleartext)?.let { return it }
    return trustedOriginUrl(connectionBaseUrl, connectionBaseUrl, INTEGRATIONS_WEB_PATH, allowCleartext)
}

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

    fun launch(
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
