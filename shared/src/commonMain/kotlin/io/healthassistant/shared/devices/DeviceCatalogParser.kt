package io.healthassistant.shared.devices

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The device catalog document is structurally unusable — callers keep their fallback. */
class DeviceCatalogException(message: String) : IllegalArgumentException(message)

/**
 * Parses the official device catalog (core schemaVersion 1) defensively.
 *
 * The app is forward-tolerant so an older build survives a newer core catalog:
 * unknown fields are ignored at every object level and a document with a higher
 * `schemaVersion` is parsed best-effort. Document-level problems throw
 * [DeviceCatalogException]: malformed JSON, a non-object root, missing or
 * non-positive `schemaVersion`, missing or invalid ISO `updated` date, a
 * missing/empty/non-array/oversized `devices` list, or no usable device at all.
 *
 * Row-level problems skip only what cannot be rendered safely:
 * - an invalid or unknown device row (missing/bad `id`, `vendor`, `model`, an
 *   unknown `category` or `availability`, or no usable route) is skipped; a
 *   later duplicate `id` is skipped (first wins);
 * - an invalid route row (unknown `platform`/`kind`/`status`, a platform-only
 *   kind on the wrong platform, a status not allowed for its kind, a bad
 *   `integrationId` for that kind) is skipped, and a duplicate
 *   `platform`/`kind` route keeps the first;
 * - optional fields degrade locally: malformed aliases / companion-app entries
 *   are dropped, an invalid `icon` slug or over-long `notes` becomes null.
 *
 * Known route semantics mirror core: `health_connect` accepts `via_relay` or
 * `planned` on android, `gadgetbridge` only `planned` on android,
 * `apple_export`/`healthkit` only `planned` on ios, and `cloud` accepts
 * `supported`/`planned` (with a slug `integrationId`) or `no_public_api` (with
 * no `integrationId`). Unknown but valid slug `integrationId` values are kept —
 * the app does not pin the core integration-module list.
 */
object DeviceCatalogParser {
    private const val MAX_CATALOG_CHARS = 2 * 1024 * 1024
    private const val MAX_DEVICES = 500
    private const val MAX_ID_CHARS = 64
    private const val MAX_VENDOR_CHARS = 80
    private const val MAX_MODEL_CHARS = 120
    private const val MAX_ALIAS_CHARS = 80
    private const val MAX_ALIASES = 12
    private const val MAX_NOTES_CHARS = 2000
    private const val MAX_URL_CHARS = 512
    private const val MAX_PACKAGE_ID_CHARS = 255

    private val SLUG = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")
    private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val ANDROID_PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+$")
    private val IOS_BUNDLE = Regex("^[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+$")
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(source: String): DeviceCatalog {
        if (source.length > MAX_CATALOG_CHARS) fail("device catalog is too large")
        val root =
            try {
                json.parseToJsonElement(source)
            } catch (error: Exception) {
                fail("device catalog is not valid JSON")
            }
        val document = root as? JsonObject ?: fail("device catalog must be an object")
        val schemaVersion = document.intValue("schemaVersion") ?: fail("schemaVersion must be a positive integer")
        if (schemaVersion < 1) fail("schemaVersion must be a positive integer")
        val updated =
            document.stringValue("updated")?.takeIf { isValidIsoDate(it) }
                ?: fail("updated must be an ISO date (YYYY-MM-DD)")
        val rawDevices = document["devices"] as? JsonArray ?: fail("devices must be a non-empty list")
        if (rawDevices.isEmpty()) fail("devices must be a non-empty list")
        if (rawDevices.size > MAX_DEVICES) fail("devices has more than $MAX_DEVICES entries")
        val devices = ArrayList<Device>(rawDevices.size)
        val seenIds = HashSet<String>()
        for (rawDevice in rawDevices) {
            val device = parseDevice(rawDevice) ?: continue
            if (seenIds.add(device.id)) devices.add(device)
        }
        if (devices.isEmpty()) fail("device catalog has no valid devices")
        return DeviceCatalog(schemaVersion = schemaVersion, updated = updated, devices = devices)
    }

    private fun parseDevice(element: JsonElement): Device? {
        val row = element as? JsonObject ?: return null
        val id = row.stringValue("id")?.takeIf { isValidSlug(it, MAX_ID_CHARS) } ?: return null
        val vendor = row.stringValue("vendor")?.takeIf { isValidSlug(it, MAX_VENDOR_CHARS) } ?: return null
        val model =
            row.stringValue("model")
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it.length <= MAX_MODEL_CHARS }
                ?: return null
        val category = DeviceCategory.fromWire(row.stringValue("category")) ?: return null
        val availability = DeviceAvailability.fromWire(row.stringValue("availability")) ?: return null
        val routes = parseRoutes(row["routes"])
        if (routes.isEmpty()) return null
        val aliases = parseAliases(row["aliases"])
        val companionApps = parseCompanionApps(row["companionApps"])
        val icon = row.stringValue("icon")?.takeIf { isValidSlug(it, MAX_ID_CHARS) }
        val notes =
            row.stringValue("notes")
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it.length <= MAX_NOTES_CHARS }
        return Device(
            id = id,
            vendor = vendor,
            model = model,
            category = category,
            availability = availability,
            routes = routes,
            aliases = aliases,
            companionApps = companionApps,
            icon = icon,
            notes = notes,
        )
    }

    private fun parseRoutes(raw: JsonElement?): List<DeviceRoute> {
        val rows = raw as? JsonArray ?: return emptyList()
        val routes = ArrayList<DeviceRoute>(rows.size)
        val seen = HashSet<Pair<DevicePlatform, DeviceRouteKind>>()
        for (row in rows) {
            val route = parseRoute(row) ?: continue
            if (seen.add(route.platform to route.kind)) routes.add(route)
        }
        return routes
    }

    private fun parseRoute(element: JsonElement): DeviceRoute? {
        val row = element as? JsonObject ?: return null
        val platform = DevicePlatform.fromWire(row.stringValue("platform")) ?: return null
        val kind = DeviceRouteKind.fromWire(row.stringValue("kind")) ?: return null
        val status = DeviceRouteStatus.fromWire(row.stringValue("status")) ?: return null
        if (!platformAllowed(platform, kind)) return null
        if (!statusAllowed(kind, status)) return null
        val integrationElement = row["integrationId"]?.takeIf { it !is JsonNull }
        val integrationId =
            integrationElement
                ?.let { elementString(it) }
                ?.takeIf { isValidSlug(it, MAX_ID_CHARS) }
        if (integrationElement != null && integrationId == null) return null
        if (kind == DeviceRouteKind.CLOUD) {
            if (status == DeviceRouteStatus.NO_PUBLIC_API) {
                if (integrationElement != null) return null
            } else if (integrationId == null) {
                return null
            }
        } else if (integrationElement != null) {
            return null
        }
        return DeviceRoute(
            platform = platform,
            kind = kind,
            status = status,
            integrationId = integrationId,
        )
    }

    private fun parseAliases(raw: JsonElement?): List<String> {
        val rows = raw as? JsonArray ?: return emptyList()
        val aliases = LinkedHashSet<String>()
        for (row in rows) {
            if (aliases.size >= MAX_ALIASES) break
            val alias =
                elementString(row)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() && it.length <= MAX_ALIAS_CHARS }
                    ?: continue
            aliases.add(alias)
        }
        return aliases.toList()
    }

    private fun parseCompanionApps(raw: JsonElement?): Map<DevicePlatform, CompanionApp> {
        val objectValue = raw as? JsonObject ?: return emptyMap()
        val apps = LinkedHashMap<DevicePlatform, CompanionApp>()
        for ((key, value) in objectValue) {
            val platform = DevicePlatform.fromWire(key) ?: continue
            val row = value as? JsonObject ?: continue
            val packageId =
                row.stringValue("packageId")?.takeIf { isValidPackageId(platform, it) } ?: continue
            val storeUrl = row.stringValue("storeUrl")?.takeIf { isValidHttpsUrl(it) } ?: continue
            apps[platform] =
                CompanionApp(
                    platform = platform,
                    packageId = packageId,
                    storeUrl = storeUrl,
                )
        }
        return apps
    }

    private fun platformAllowed(platform: DevicePlatform, kind: DeviceRouteKind): Boolean =
        when (kind) {
            DeviceRouteKind.HEALTH_CONNECT, DeviceRouteKind.GADGETBRIDGE -> platform == DevicePlatform.ANDROID
            DeviceRouteKind.APPLE_EXPORT, DeviceRouteKind.HEALTHKIT -> platform == DevicePlatform.IOS
            DeviceRouteKind.CLOUD -> true
        }

    private fun statusAllowed(kind: DeviceRouteKind, status: DeviceRouteStatus): Boolean =
        when (kind) {
            DeviceRouteKind.HEALTH_CONNECT ->
                status == DeviceRouteStatus.VIA_RELAY || status == DeviceRouteStatus.PLANNED
            DeviceRouteKind.CLOUD ->
                status == DeviceRouteStatus.SUPPORTED ||
                    status == DeviceRouteStatus.PLANNED ||
                    status == DeviceRouteStatus.NO_PUBLIC_API
            DeviceRouteKind.GADGETBRIDGE,
            DeviceRouteKind.APPLE_EXPORT,
            DeviceRouteKind.HEALTHKIT -> status == DeviceRouteStatus.PLANNED
        }

    private fun isValidSlug(value: String, maxChars: Int): Boolean =
        value.isNotEmpty() && value.length <= maxChars && SLUG.matches(value)

    private fun isValidPackageId(platform: DevicePlatform, value: String): Boolean {
        if (value.isEmpty() || value.length > MAX_PACKAGE_ID_CHARS) return false
        val pattern =
            when (platform) {
                DevicePlatform.ANDROID -> ANDROID_PACKAGE
                DevicePlatform.IOS -> IOS_BUNDLE
            }
        return pattern.matches(value)
    }

    private fun isValidHttpsUrl(value: String): Boolean {
        if (value.isEmpty() || value.length > MAX_URL_CHARS) return false
        if (value.any { it.isWhitespace() }) return false
        if (!value.startsWith("https://", ignoreCase = true)) return false
        val rest = value.substring("https://".length)
        val authority =
            rest.substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
        if (authority.isEmpty() || '@' in authority) return false
        val host: String
        if (authority.startsWith("[")) {
            val end = authority.indexOf(']')
            if (end <= 1) return false
            host = authority.substring(1, end)
            val after = authority.substring(end + 1)
            if (after.isNotEmpty()) {
                if (!after.startsWith(":")) return false
                val port = after.substring(1)
                if (port.isEmpty() || port.any { !it.isDigit() }) return false
            }
        } else {
            val colon = authority.lastIndexOf(':')
            if (colon >= 0) {
                host = authority.substring(0, colon)
                val port = authority.substring(colon + 1)
                if (port.isEmpty() || port.any { !it.isDigit() }) return false
            } else {
                host = authority
            }
        }
        return host.isNotBlank()
    }

    private fun isValidIsoDate(value: String): Boolean {
        if (!ISO_DATE.matches(value)) return false
        val year = value.substring(0, 4).toIntOrNull() ?: return false
        val month = value.substring(5, 7).toIntOrNull() ?: return false
        val day = value.substring(8, 10).toIntOrNull() ?: return false
        if (month !in 1..12 || day < 1) return false
        val leap = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0
        val maxDay =
            when (month) {
                2 -> if (leap) 29 else 28
                4, 6, 9, 11 -> 30
                else -> 31
            }
        return day <= maxDay
    }

    private fun JsonObject.stringValue(key: String): String? = elementString(this[key])

    private fun JsonObject.intValue(key: String): Int? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.content.toIntOrNull()
    }

    private fun elementString(element: JsonElement?): String? {
        if (element is JsonNull) return null
        val primitive = element as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        return primitive.content
    }

    private fun fail(message: String): Nothing = throw DeviceCatalogException(message)
}

/** Parses a device catalog JSON document. See [DeviceCatalogParser] for the tolerance contract. */
fun parseDeviceCatalog(json: String): DeviceCatalog = DeviceCatalogParser.parse(json)
