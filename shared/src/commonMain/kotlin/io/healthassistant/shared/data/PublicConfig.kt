package io.healthassistant.shared.data

/** Frontend/PWA-origin resolution for the mobile app's "Open in browser" deep
 *  links. The advertised origin (from the bridge `GET /status` response) may be
 *  loopback (the server's own `localhost:PORT`); it is rewritten to the
 *  connection's reachable host, keeping the advertised frontend port — so
 *  `http://localhost:3000` + connection `http://10.0.0.5:8000` resolves to
 *  `http://10.0.0.5:3000`. */
object PublicConfig {
    fun isLoopback(url: String): Boolean {
        val host = (parseUrl(url)?.host ?: legacyHost(url)).lowercase()
        return host == "localhost" || host == "::1" || host.startsWith("127.")
    }

    /**
     * Resolve a device-reachable frontend origin from the server's advertised
     * [frontendBaseUrl] (falling back to [clientBaseUrl]). A reachable
     * (non-loopback) origin is used as-is; a loopback origin is rewritten to the
     * connection's reachable host, keeping the advertised scheme + port. Returns
     * null when nothing usable is available.
     */
    fun resolveFrontendOrigin(
        frontendBaseUrl: String?,
        clientBaseUrl: String?,
        connectionBaseUrl: String,
    ): String? {
        val advertised = frontendBaseUrl?.trim()?.takeIf { it.isNotBlank() }
            ?: clientBaseUrl?.trim()?.takeIf { it.isNotBlank() }
            ?: return null
        if (!isLoopback(advertised)) return advertised.trimEnd('/')
        return runCatching {
            val advertisedUrl = parseUrl(advertised) ?: return@runCatching null
            val connectionUrl = parseUrl(connectionBaseUrl) ?: return@runCatching null
            val scheme = advertisedUrl.scheme
            val port = advertisedUrl.effectivePort
            val host = connectionUrl.host.withIpv6Brackets()
            val portSuffix =
                if (port in 1..65535 && !(scheme == "http" && port == 80) && !(scheme == "https" && port == 443)) {
                    ":$port"
                } else {
                    ""
                }
            "$scheme://$host$portSuffix"
        }.getOrNull()
    }

    private fun legacyHost(url: String): String =
        url.substringAfter("://").substringBefore("/").substringBefore(":")
}

/**
 * A minimal absolute-URL split for the subset the app needs: scheme, authority
 * host (without userinfo/brackets) and an optional explicit port. IPv6 hosts are
 * accepted in brackets; unknown schemes are rejected.
 */
internal data class ParsedUrl(
    val scheme: String,
    val host: String,
    val port: Int?,
) {
    val effectivePort: Int
        get() = port ?: defaultPort

    val defaultPort: Int
        get() = when (scheme) {
            "http" -> 80
            "https" -> 443
            else -> -1
        }
}

internal fun parseUrl(raw: String): ParsedUrl? {
    val value = raw.trim()
    val separator = value.indexOf("://")
    if (separator <= 0) return null
    val scheme = value.substring(0, separator).lowercase()
    if (scheme != "http" && scheme != "https") return null

    val authority =
        value.substring(separator + 3)
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
    if (authority.isBlank()) return null

    val hostPort = authority.substringAfterLast('@')
    val host: String
    val port: Int?
    if (hostPort.startsWith("[")) {
        val end = hostPort.indexOf(']')
        if (end <= 1) return null
        host = hostPort.substring(1, end)
        val rest = hostPort.substring(end + 1)
        port =
            when {
                rest.isEmpty() -> null
                rest.startsWith(":") -> rest.drop(1).toIntOrNull() ?: return null
                else -> return null
            }
    } else {
        val colon = hostPort.lastIndexOf(':')
        if (colon >= 0) {
            host = hostPort.substring(0, colon)
            port = hostPort.substring(colon + 1).toIntOrNull() ?: return null
        } else {
            host = hostPort
            port = null
        }
    }
    if (host.isBlank()) return null
    if (port != null && port !in 1..65535) return null
    return ParsedUrl(scheme, host, port)
}

private fun String.withIpv6Brackets(): String =
    if (':' in this && !startsWith("[")) "[$this]" else this
