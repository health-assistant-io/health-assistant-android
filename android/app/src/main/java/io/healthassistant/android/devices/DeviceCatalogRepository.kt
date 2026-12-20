package io.healthassistant.android.devices

import io.healthassistant.shared.bridge.BridgeClients
import io.healthassistant.shared.data.ServerFeature
import io.healthassistant.shared.data.ServerFeatureCache
import io.healthassistant.shared.data.isDisabled
import io.healthassistant.shared.devices.BridgeCatalog
import io.healthassistant.shared.devices.CatalogRefreshResult
import io.healthassistant.shared.devices.CatalogUnavailableReason
import io.healthassistant.shared.devices.RemoteCatalog
import io.healthassistant.shared.onboarding.ConnectionCredential
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/** How long a last-good overlay stays fresh; older entries are shown stale. */
val CATALOG_CACHE_TTL_MS: Long = TimeUnit.HOURS.toMillis(6)

sealed interface CatalogRefreshOutcome {
    data class Updated(
        val catalog: RemoteCatalog,
        val fetchedAtMs: Long,
    ) : CatalogRefreshOutcome

    data class Unavailable(
        val reason: CatalogUnavailableReason,
    ) : CatalogRefreshOutcome
}

interface DeviceCatalogRepository {
    suspend fun loadCached(credential: ConnectionCredential?): CachedRemoteCatalog?

    suspend fun refresh(credential: ConnectionCredential?): CatalogRefreshOutcome

    suspend fun clear(connectionId: String)

    fun isStale(fetchedAtMs: Long): Boolean = System.currentTimeMillis() - fetchedAtMs > CATALOG_CACHE_TTL_MS
}

private suspend fun fetchBridgeCatalog(credential: ConnectionCredential): CatalogRefreshResult {
    val client =
        BridgeClients.create(
            baseUrl = credential.baseUrl,
            integrationId = credential.integrationId,
            apiSecret = credential.apiSecret,
            allowCleartext = credential.allowCleartext,
        )
    return BridgeCatalog.fetch(client)
}

class DefaultDeviceCatalogRepository(
    private val cache: DeviceCatalogCache,
    private val clock: () -> Long = System::currentTimeMillis,
    private val fetch: suspend (ConnectionCredential) -> CatalogRefreshResult = ::fetchBridgeCatalog,
) : DeviceCatalogRepository {
    override suspend fun loadCached(credential: ConnectionCredential?): CachedRemoteCatalog? {
        val connected = credential ?: return null
        return cache.load(connected.integrationId, connected.baseUrl)
    }

    override suspend fun refresh(credential: ConnectionCredential?): CatalogRefreshOutcome {
        val connected = credential ?: return CatalogRefreshOutcome.Unavailable(CatalogUnavailableReason.NOT_CONNECTED)
        if (ServerFeatureCache.get(connected.baseUrl, connected.integrationId).isDisabled(ServerFeature.CATALOG)) {
            return CatalogRefreshOutcome.Unavailable(CatalogUnavailableReason.FEATURE_DISABLED)
        }
        val result =
            try {
                fetch(connected)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                return CatalogRefreshOutcome.Unavailable(CatalogUnavailableReason.NETWORK)
            }
        return when (result) {
            is CatalogRefreshResult.Refreshed -> {
                val fetchedAtMs = clock()
                cache.save(connected.integrationId, connected.baseUrl, result.catalog, result.rawJson, fetchedAtMs)
                CatalogRefreshOutcome.Updated(result.catalog, fetchedAtMs)
            }
            is CatalogRefreshResult.Unavailable -> CatalogRefreshOutcome.Unavailable(result.reason)
        }
    }

    override suspend fun clear(connectionId: String) {
        cache.clear(connectionId)
    }

    override fun isStale(fetchedAtMs: Long): Boolean = clock() - fetchedAtMs > CATALOG_CACHE_TTL_MS
}
