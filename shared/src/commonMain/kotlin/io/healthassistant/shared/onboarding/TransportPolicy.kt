package io.healthassistant.shared.onboarding

import io.healthassistant.shared.data.parseUrl

/** The reachability class of a connection host, in the terms the transport
 *  policy cares about. */
enum class HostClass {
    /** 127.0.0.0/8, `::1`, `localhost` (and `*.localhost`). */
    Loopback,

    /** RFC 1918: 10/8, 172.16/12, 192.168/16. */
    Private,

    /** 169.254/16 or fe80::/10. */
    LinkLocal,

    /** `.local` mDNS names and single-label hostnames. */
    LocalName,

    /** Any other valid IP literal or dotted hostname. */
    Public,

    /** Empty, malformed or otherwise unparseable host. */
    Invalid,
}

/** What the transport policy allows for one base URL. */
sealed interface CleartextDecision {
    /** `https://`, or `http://` to a local host the user opted in to. */
    data object Allowed : CleartextDecision

    /** `http://` to a private / link-local / local name host: the UI may ask
     *  the user to confirm the exception for this connection. */
    data object NeedsConsent : CleartextDecision

    /** `http://` to a public host. Never connectable, with no override. */
    data object RefusedPublic : CleartextDecision

    /** `http://` to a host the app does not offer a consent flow for
     *  (loopback) and for which the user did not explicitly opt in. */
    data object RefusedNotOptedIn : CleartextDecision
}

/** Thrown when a bridge client is asked to dial a URL the policy refuses.
 *  Typed so callers can tell a policy refusal from a transport failure. */
class CleartextNotAllowedException(
    val baseUrl: String,
    val decision: CleartextDecision,
) : IllegalArgumentException("cleartext connection refused ($decision): $baseUrl")

/**
 * The one transport-security rule: HTTPS is the default; a public address over
 * `http://` is never connectable, with no override; a private address may be
 * used over `http://` only after an explicit per-connection opt-in.
 *
 * Pure and JVM-tested. Host parsing reuses [parseUrl], so it accepts exactly
 * the URLs the rest of the app does.
 */
object TransportPolicy {
    fun isCleartext(baseUrl: String): Boolean = parseUrl(baseUrl)?.scheme == "http"

    fun classify(baseUrl: String): HostClass {
        val url = parseUrl(baseUrl) ?: return HostClass.Invalid
        return classifyHost(url.host)
    }

    fun classifyHost(host: String): HostClass {
        val normalized = host.trim().trimEnd('.').lowercase()
        if (normalized.isEmpty() || ' ' in normalized) return HostClass.Invalid

        if (normalized == "localhost" || normalized.endsWith(".localhost")) return HostClass.Loopback

        if (':' in normalized) {
            val bytes = parseIpv6(normalized) ?: return HostClass.Invalid
            return classifyIpv6(bytes)
        }

        if (normalized.all { it.isDigit() || it == '.' }) {
            val octets = parseIpv4(normalized) ?: return HostClass.Invalid
            return classifyIpv4(octets)
        }

        if (!isValidHostname(normalized)) return HostClass.Invalid
        return if ('.' !in normalized || normalized.endsWith(".local")) {
            HostClass.LocalName
        } else {
            HostClass.Public
        }
    }

    fun decision(
        baseUrl: String,
        allowCleartext: Boolean,
    ): CleartextDecision {
        val url = parseUrl(baseUrl) ?: return CleartextDecision.RefusedPublic
        if (url.scheme == "https") return CleartextDecision.Allowed
        return when (classifyHost(url.host)) {
            HostClass.Public, HostClass.Invalid -> CleartextDecision.RefusedPublic
            HostClass.Loopback ->
                if (allowCleartext) CleartextDecision.Allowed else CleartextDecision.RefusedNotOptedIn
            HostClass.Private, HostClass.LinkLocal, HostClass.LocalName ->
                if (allowCleartext) CleartextDecision.Allowed else CleartextDecision.NeedsConsent
        }
    }

    private fun classifyIpv4(octets: IntArray): HostClass =
        when {
            octets[0] == 127 -> HostClass.Loopback
            octets[0] == 10 -> HostClass.Private
            octets[0] == 172 && octets[1] in 16..31 -> HostClass.Private
            octets[0] == 192 && octets[1] == 168 -> HostClass.Private
            octets[0] == 169 && octets[1] == 254 -> HostClass.LinkLocal
            else -> HostClass.Public
        }

    private fun classifyIpv6(bytes: ByteArray): HostClass {
        val loopback = bytes.dropLast(1).all { it == 0.toByte() } && bytes.last() == 1.toByte()
        if (loopback) return HostClass.Loopback
        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        if (first == 0xfe && (second and 0xc0) == 0x80) return HostClass.LinkLocal
        return HostClass.Public
    }

    private fun parseIpv4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val octets = IntArray(4)
        parts.forEachIndexed { index, part ->
            if (part.isEmpty() || part.length > 3) return null
            octets[index] = part.toIntOrNull() ?: return null
            if (octets[index] !in 0..255) return null
        }
        return octets
    }

    private fun parseIpv6(host: String): ByteArray? {
        if (host.count { it == ':' } < 2) return null
        val halves = host.split("::")
        if (halves.size > 2) return null
        val left = halves[0].split(':').filter { it.isNotEmpty() }
        val right = if (halves.size == 2) halves[1].split(':').filter { it.isNotEmpty() } else emptyList()
        val compression = if (halves.size == 2) 8 - left.size - right.size else 0
        if (halves.size == 2 && compression < 1) return null
        val groups = left + List(compression) { "0" } + right
        if (groups.size != 8) return null
        val bytes = ByteArray(16)
        groups.forEachIndexed { index, group ->
            if (group.length !in 1..4) return null
            val value = group.toIntOrNull(16) ?: return null
            bytes[index * 2] = (value shr 8).toByte()
            bytes[index * 2 + 1] = value.toByte()
        }
        return bytes
    }

    private fun isValidHostname(host: String): Boolean =
        host.split('.').all { label ->
            label.isNotEmpty() &&
                label.length <= 63 &&
                label.first() != '-' &&
                label.last() != '-' &&
                label.all { it.isLetterOrDigit() || it == '-' }
        }
}
