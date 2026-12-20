package io.healthassistant.shared.devices

/** The device catalog schema version this build understands (higher versions parse best-effort). */
const val DEVICE_CATALOG_SCHEMA_VERSION: Int = 1

/** Device categories declared by the core device catalog (schemaVersion 1). */
enum class DeviceCategory(val wire: String) {
    WEARABLES("wearables"),
    RINGS_BANDS("rings_bands"),
    BLOOD_PRESSURE("blood_pressure"),
    SCALES_BODY("scales_body"),
    CGM_GLUCOSE("cgm_glucose"),
    OXIMETRY_THERMOMETRY("oximetry_thermometry"),
    ;

    companion object {
        fun fromWire(value: String?): DeviceCategory? = entries.firstOrNull { it.wire == value }
    }
}

/** Platforms a device route or companion app can target. */
enum class DevicePlatform(val wire: String) {
    ANDROID("android"),
    IOS("ios"),
    ;

    companion object {
        fun fromWire(value: String?): DevicePlatform? = entries.firstOrNull { it.wire == value }
    }
}

/** How a device's data reaches Health Assistant on a platform. */
enum class DeviceRouteKind(val wire: String) {
    HEALTH_CONNECT("health_connect"),
    CLOUD("cloud"),
    GADGETBRIDGE("gadgetbridge"),
    APPLE_EXPORT("apple_export"),
    HEALTHKIT("healthkit"),
    ;

    companion object {
        fun fromWire(value: String?): DeviceRouteKind? = entries.firstOrNull { it.wire == value }
    }
}

/** Route availability status; status lives on the route, never on the device. */
enum class DeviceRouteStatus(val wire: String) {
    SUPPORTED("supported"),
    VIA_RELAY("via_relay"),
    PLANNED("planned"),
    NO_PUBLIC_API("no_public_api"),
    ;

    companion object {
        fun fromWire(value: String?): DeviceRouteStatus? = entries.firstOrNull { it.wire == value }
    }
}

/** Catalog listing availability for a device model. */
enum class DeviceAvailability(val wire: String) {
    AVAILABLE("available"),
    PLANNED("planned"),
    ;

    companion object {
        fun fromWire(value: String?): DeviceAvailability? = entries.firstOrNull { it.wire == value }
    }
}

/** One platform route for a [Device]. [integrationId] is set only on cloud routes. */
data class DeviceRoute(
    val platform: DevicePlatform,
    val kind: DeviceRouteKind,
    val status: DeviceRouteStatus,
    val integrationId: String? = null,
)

/** The vendor companion app that writes data or pairs with a device on [platform]. */
data class CompanionApp(
    val platform: DevicePlatform,
    val packageId: String,
    val storeUrl: String,
)

/** One model-level device entry in the official vendor-integration catalog. */
data class Device(
    val id: String,
    val vendor: String,
    val model: String,
    val category: DeviceCategory,
    val availability: DeviceAvailability,
    val routes: List<DeviceRoute>,
    val aliases: List<String> = emptyList(),
    val companionApps: Map<DevicePlatform, CompanionApp> = emptyMap(),
    val icon: String? = null,
    val notes: String? = null,
) {
    /** Routes usable on Android, in catalog order. */
    val androidRoutes: List<DeviceRoute> get() = routes.filter { it.platform == DevicePlatform.ANDROID }

    fun route(platform: DevicePlatform, kind: DeviceRouteKind): DeviceRoute? =
        routes.firstOrNull { it.platform == platform && it.kind == kind }

    fun companionApp(platform: DevicePlatform): CompanionApp? = companionApps[platform]
}

/**
 * The parsed device catalog document (schemaVersion 1 shape). Order is the
 * catalog's ranked order; ids are unique.
 */
data class DeviceCatalog(
    val schemaVersion: Int,
    val updated: String,
    val devices: List<Device>,
) {
    private val devicesById: Map<String, Device> = devices.associateBy { it.id }

    fun find(id: String): Device? = devicesById[id]

    fun forCategory(category: DeviceCategory): List<Device> = devices.filter { it.category == category }

    /** Devices with at least one Android route — the Android screen's working set. */
    fun androidDevices(): List<Device> = devices.filter { it.androidRoutes.isNotEmpty() }
}

/** The bundled catalog, parsed once on first access — the offline fallback. */
fun defaultDeviceCatalog(): DeviceCatalog = BundledDeviceCatalog.catalog

object BundledDeviceCatalog {
    val json: String get() = defaultDeviceCatalogJson
    val catalog: DeviceCatalog = parseDeviceCatalog(defaultDeviceCatalogJson)
}
