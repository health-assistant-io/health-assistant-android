package io.healthassistant.shared.onboarding

/** Why an onboarding connection attempt failed, in the terms a self-hoster
 *  can act on. The screen owns the copy; this enum owns the taxonomy. */
enum class ConnectFailureReason {
    /** `http://` — the platform network-security policy forbids cleartext. */
    CleartextHttp,

    /** Unknown CA, hostname mismatch, expired or otherwise untrusted cert. */
    TlsNotTrusted,

    /** DNS/connect failure or timeout — the server was never reached. */
    Unreachable,

    /** The server answered 401/403/404: bad instance id or API secret, or a
     *  disabled/deleted instance. */
    SecretRejected,

    /** 5xx / 429 — the server is reachable but cannot serve right now. */
    ServerError,

    /** Anything else; the raw detail stays in the log. */
    Unknown,
}

/**
 * Pure mapping from (URL scheme, exception type, HTTP status) to a
 * [ConnectFailureReason] — no I/O, no platform types, JVM-tested. Exception
 * types are matched on the simple class name, so a wrapped SSL/connect error
 * anywhere in a cause chain classifies the same as a top-level one.
 *
 * Precedence: an un-permitted cleartext scheme wins (a policy refusal, not a
 * transport failure), then the HTTP status, then the exception type. A
 * cleartext URL the user explicitly opted in to is classified like any other
 * URL, so a private LAN address that simply cannot be reached reads
 * [ConnectFailureReason.Unreachable], not a refusal.
 */
object ConnectFailureClassifier {
    private val TLS_TYPES =
        setOf(
            "SSLHandshakeException",
            "SSLPeerUnverifiedException",
            "SSLException",
            "SSLKeyException",
            "SSLProtocolException",
            "CertPathValidatorException",
            "CertPathBuilderException",
            "CertificateException",
            "CertificateExpiredException",
            "CertificateNotYetValidException",
            "TrustAnchorException",
        )

    private val CLEARTEXT_TYPES = setOf("UnknownServiceException")

    private val UNREACHABLE_TYPES =
        setOf(
            "ConnectException",
            "ConnectTimeoutException",
            "HttpRequestTimeoutException",
            "SocketTimeoutException",
            "SocketException",
            "UnknownHostException",
            "NoRouteToHostException",
            "PortUnreachableException",
            "InterruptedIOException",
            "TimeoutCancellationException",
            "IOException",
        )

    /** The lower-cased scheme of [baseUrl], or `null` when it has none. */
    fun schemeOf(baseUrl: String): String? {
        val trimmed = baseUrl.trim()
        val separator = trimmed.indexOf("://")
        if (separator <= 0) return null
        return trimmed.substring(0, separator).lowercase()
    }

    /** True when [baseUrl] would send health data in the clear. */
    fun isCleartext(baseUrl: String): Boolean = schemeOf(baseUrl) == "http"

    fun classify(
        urlScheme: String?,
        exceptionType: String? = null,
        httpStatus: Int? = null,
        cleartextPermitted: Boolean = false,
    ): ConnectFailureReason =
        classify(urlScheme, listOfNotNull(exceptionType), httpStatus, cleartextPermitted)

    fun classify(
        urlScheme: String?,
        exceptionTypes: List<String>,
        httpStatus: Int? = null,
        cleartextPermitted: Boolean = false,
    ): ConnectFailureReason {
        if (!cleartextPermitted && urlScheme?.equals("http", ignoreCase = true) == true) {
            return ConnectFailureReason.CleartextHttp
        }
        when (httpStatus) {
            401, 403, 404 -> return ConnectFailureReason.SecretRejected
        }
        if (httpStatus != null && (httpStatus == 429 || httpStatus in 500..599)) {
            return ConnectFailureReason.ServerError
        }
        val simpleNames = exceptionTypes.map { it.substringAfterLast('.') }
        if (simpleNames.any { it in CLEARTEXT_TYPES }) return ConnectFailureReason.CleartextHttp
        if (simpleNames.any { it in TLS_TYPES }) return ConnectFailureReason.TlsNotTrusted
        if (simpleNames.any { it in UNREACHABLE_TYPES }) return ConnectFailureReason.Unreachable
        return ConnectFailureReason.Unknown
    }
}
