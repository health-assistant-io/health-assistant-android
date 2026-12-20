package io.healthassistant.shared.devices

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Maximum accepted signed `GET /catalog` response body (ADR-0089 §6). */
const val REMOTE_CATALOG_MAX_BYTES: Int = 256 * 1024

/** Why a catalog refresh produced no usable overlay — never shown as an error. */
enum class CatalogUnavailableReason {
    NOT_CONNECTED,
    FEATURE_DISABLED,
    NOT_FOUND,
    VALIDATION,
    NOT_PERMITTED,
    SERVER_UNAVAILABLE,
    TOO_LARGE,
    MALFORMED,
    NETWORK,
}

class RemoteCatalogException(
    val reason: CatalogUnavailableReason,
    message: String,
) : IllegalArgumentException(message)

/**
 * The installed/enabled/update overlay for one integration in the signed
 * bridge catalog. All flags default to false when absent.
 */
data class CatalogIntegrationOverlay(
    val id: String,
    val installed: Boolean,
    val enabled: Boolean,
    val updateAvailable: Boolean,
    val requiresCoreUpgrade: Boolean,
    val incompatible: Boolean,
    val revoked: Boolean,
    val status: String? = null,
    val version: String? = null,
)

/** One row of the bridge route's bound `installed` overlay list. */
data class CatalogInstalledOverlay(
    val integrationId: String,
    val enabled: Boolean,
    val status: String? = null,
)

/**
 * A parsed signed `GET /catalog` answer mapped onto the app's existing
 * [DeviceCatalog] domain model plus the caller-scoped integration overlay.
 */
data class RemoteCatalog(
    val schemaVersion: Int,
    val catalogVersion: String,
    val catalogEtag: String,
    val generatedAt: String,
    val devices: DeviceCatalog,
    val integrations: Map<String, CatalogIntegrationOverlay>,
    val installed: List<CatalogInstalledOverlay>,
)

/** Typed outcome of a signed bridge catalog fetch. */
sealed interface CatalogRefreshResult {
    data class Refreshed(
        val catalog: RemoteCatalog,
        val rawJson: String,
    ) : CatalogRefreshResult

    data class Unavailable(
        val reason: CatalogUnavailableReason,
    ) : CatalogRefreshResult
}

/**
 * Parses the signed bridge `GET /catalog` response defensively.
 *
 * Unknown fields are ignored at every level; row-level problems skip only the
 * affected integration/installed row. Document-level problems throw a typed
 * [RemoteCatalogException]: an oversize body, malformed JSON, a non-object
 * root, a missing/bad `schemaVersion`/`feature`/metadata field, or a missing
 * or unusable embedded device catalog. The embedded device catalog omits
 * `updated`, so the date is derived from `generatedAt`.
 */
object RemoteCatalogParser {
    private const val MAX_METADATA_CHARS = 256
    private const val MAX_ID_CHARS = 128
    private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(source: String): RemoteCatalog {
        if (source.encodeToByteArray().size > REMOTE_CATALOG_MAX_BYTES) {
            fail(CatalogUnavailableReason.TOO_LARGE, "catalog response is too large")
        }
        val root =
            try {
                json.parseToJsonElement(source)
            } catch (error: Exception) {
                fail(CatalogUnavailableReason.MALFORMED, "catalog response is not valid JSON")
            }
        val document = root as? JsonObject ?: fail(CatalogUnavailableReason.MALFORMED, "catalog response must be an object")
        val schemaVersion =
            document.intValue("schemaVersion")
                ?: fail(CatalogUnavailableReason.MALFORMED, "schemaVersion must be a positive integer")
        if (schemaVersion < 1) fail(CatalogUnavailableReason.MALFORMED, "schemaVersion must be a positive integer")
        val feature =
            document.stringValue("feature")
                ?: fail(CatalogUnavailableReason.MALFORMED, "feature must be device_catalog")
        if (feature != "device_catalog") fail(CatalogUnavailableReason.MALFORMED, "feature must be device_catalog")
        val catalogVersion = metadata(document, "catalogVersion") ?: fail(CatalogUnavailableReason.MALFORMED, "catalogVersion is missing")
        val catalogEtag = metadata(document, "catalogEtag") ?: fail(CatalogUnavailableReason.MALFORMED, "catalogEtag is missing")
        val generatedAt = metadata(document, "generatedAt") ?: fail(CatalogUnavailableReason.MALFORMED, "generatedAt is missing")
        val updated =
            generatedAt.take(10).takeIf { ISO_DATE.matches(it) }
                ?: fail(CatalogUnavailableReason.MALFORMED, "generatedAt must start with an ISO date")
        val devicesObject = document["devices"] as? JsonObject ?: fail(CatalogUnavailableReason.MALFORMED, "devices must be an object")
        val devicesWithUpdated = JsonObject(devicesObject + ("updated" to JsonPrimitive(updated)))
        val devices =
            try {
                parseDeviceCatalog(devicesWithUpdated.toString())
            } catch (error: DeviceCatalogException) {
                fail(CatalogUnavailableReason.MALFORMED, error.message ?: "device catalog is malformed")
            }
        val rawIntegrations =
            document["integrations"] as? JsonArray ?: fail(CatalogUnavailableReason.MALFORMED, "integrations must be a list")
        val integrations = LinkedHashMap<String, CatalogIntegrationOverlay>()
        for (row in rawIntegrations) {
            val integration = parseIntegration(row) ?: continue
            if (integration.id !in integrations) integrations[integration.id] = integration
        }
        val rawInstalled =
            document["installed"] as? JsonArray ?: fail(CatalogUnavailableReason.MALFORMED, "installed must be a list")
        val installed = ArrayList<CatalogInstalledOverlay>(rawInstalled.size)
        for (row in rawInstalled) {
            val entry = parseInstalled(row) ?: continue
            installed.add(entry)
        }
        for (entry in installed) {
            val existing = integrations[entry.integrationId]
            integrations[entry.integrationId] =
                if (existing != null) {
                    existing.copy(
                        installed = true,
                        enabled = existing.enabled || entry.enabled,
                        status = entry.status ?: existing.status,
                    )
                } else {
                    CatalogIntegrationOverlay(
                        id = entry.integrationId,
                        installed = true,
                        enabled = entry.enabled,
                        updateAvailable = false,
                        requiresCoreUpgrade = false,
                        incompatible = false,
                        revoked = false,
                        status = entry.status,
                    )
                }
        }
        return RemoteCatalog(
            schemaVersion = schemaVersion,
            catalogVersion = catalogVersion,
            catalogEtag = catalogEtag,
            generatedAt = generatedAt,
            devices = devices,
            integrations = integrations,
            installed = installed,
        )
    }

    private fun parseIntegration(element: JsonElement): CatalogIntegrationOverlay? {
        val row = element as? JsonObject ?: return null
        val id = row.stringValue("id")?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_ID_CHARS } ?: return null
        val version = metadata(row, "version")
        return CatalogIntegrationOverlay(
            id = id,
            installed = row.boolValue("installed") ?: false,
            enabled = row.boolValue("enabled") ?: false,
            updateAvailable = row.boolValue("updateAvailable") ?: false,
            requiresCoreUpgrade = row.boolValue("requiresCoreUpgrade") ?: false,
            incompatible = row.boolValue("incompatible") ?: false,
            revoked = row.boolValue("revoked") ?: false,
            version = version,
        )
    }

    private fun parseInstalled(element: JsonElement): CatalogInstalledOverlay? {
        val row = element as? JsonObject ?: return null
        val id =
            row.stringValue("integrationId")?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_ID_CHARS }
                ?: return null
        val status = metadata(row, "status")
        return CatalogInstalledOverlay(
            integrationId = id,
            enabled = row.boolValue("enabled") ?: (status == "ACTIVE"),
            status = status,
        )
    }

    private fun metadata(
        row: JsonObject,
        key: String,
    ): String? =
        row.stringValue(key)
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= MAX_METADATA_CHARS }

    private fun JsonObject.stringValue(key: String): String? {
        val element = this[key]
        if (element is JsonNull) return null
        val primitive = element as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        return primitive.content
    }

    private fun JsonObject.boolValue(key: String): Boolean? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return when (primitive.content) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }

    private fun JsonObject.intValue(key: String): Int? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.content.toIntOrNull()
    }

    private fun fail(
        reason: CatalogUnavailableReason,
        message: String,
    ): Nothing = throw RemoteCatalogException(reason, message)
}
