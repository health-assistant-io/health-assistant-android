package io.healthassistant.android.devices

import io.healthassistant.shared.devices.CompanionApp
import io.healthassistant.shared.devices.Device
import io.healthassistant.shared.devices.DeviceCatalog
import io.healthassistant.shared.devices.DeviceCategory
import io.healthassistant.shared.devices.DevicePlatform
import java.net.URI

/**
 * The only external store hosts a catalog companion-app link may open:
 * Google Play for Android (must carry `id=<packageId>` matching the declared
 * package) and the Apple App Store for iOS (path must be `/app/id<digits>`,
 * optionally with a two-letter locale segment). Other stores stay plain text
 * in the UI and are never launched.
 */
val ALLOWED_COMPANION_STORE_HOSTS: Map<DevicePlatform, Set<String>> =
    mapOf(
        DevicePlatform.ANDROID to setOf("play.google.com"),
        DevicePlatform.IOS to setOf("apps.apple.com"),
    )

fun isAllowedCompanionStoreUrl(
    url: String,
    platform: DevicePlatform,
    packageId: String,
): Boolean {
    if (url.isBlank() || url.length > MAX_URL_CHARS || url.any { it.isWhitespace() }) return false
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    if (uri.rawUserInfo != null || uri.userInfo != null) return false
    if (uri.port != -1 && uri.port != 443) return false
    val host = uri.host?.lowercase() ?: return false
    val allowedHosts = ALLOWED_COMPANION_STORE_HOSTS[platform] ?: return false
    if (host !in allowedHosts) return false
    return when (host) {
        PLAY_STORE_HOST -> queryParameter(uri.rawQuery, "id") == packageId
        APPLE_STORE_HOST -> APPLE_APP_PATH.matches(uri.path.orEmpty())
        else -> false
    }
}

fun allowedCompanionStoreUrl(companion: CompanionApp): String? =
    companion.storeUrl.takeIf {
        isAllowedCompanionStoreUrl(it, companion.platform, companion.packageId)
    }

fun filteredAndroidDevices(
    catalog: DeviceCatalog,
    query: String,
    category: DeviceCategory?,
): List<Device> {
    val term = query.trim().lowercase()
    return catalog.androidDevices().filter { device ->
        (category == null || device.category == category) && device.matches(term)
    }
}

fun groupedDevicesByCategory(devices: List<Device>): List<Pair<DeviceCategory, List<Device>>> =
    DeviceCategory.entries.mapNotNull { category ->
        devices
            .filter { it.category == category }
            .takeIf { it.isNotEmpty() }
            ?.let { category to it }
    }

private fun Device.matches(term: String): Boolean {
    if (term.isEmpty()) return true
    if (model.lowercase().contains(term)) return true
    if (vendor.lowercase().contains(term)) return true
    return aliases.any { it.lowercase().contains(term) }
}

private fun queryParameter(
    query: String?,
    name: String,
): String? {
    if (query.isNullOrEmpty()) return null
    for (part in query.split('&')) {
        val key = part.substringBefore('=')
        if (key != name) continue
        return part.substringAfter('=', missingDelimiterValue = "")
    }
    return null
}

private const val PLAY_STORE_HOST = "play.google.com"
private const val APPLE_STORE_HOST = "apps.apple.com"
private val APPLE_APP_PATH = Regex("^/(?:[a-z]{2}/)?app/id\\d+/?$")
private const val MAX_URL_CHARS = 512
