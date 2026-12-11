package io.healthassistant.android.data

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.BridgeException
import io.healthassistant.shared.onboarding.ConnectionCredential
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** One connection that was signed out because its bridge access was revoked. */
data class AccessRevokedEvent(
    val connectionId: String,
)

/**
 * The single revocation path for a bridge connection: mark it revoked, erase
 * all its on-device data through [ConnectionPurger], and only then remove the
 * credential. A 401/403 from any client (the sync sender reports the row's
 * connection id) and the core `access_revoked` push both land here. Idempotent,
 * so an interrupted purge can be retried.
 */
class AccessRevocationController(
    private val markRevoked: (String) -> Unit,
    private val purge: suspend (String) -> Unit,
    private val removeCredential: (String) -> Unit,
) {
    private val mutex = Mutex()
    private val purged = mutableSetOf<String>()

    private val _revoked = MutableStateFlow<AccessRevokedEvent?>(null)
    val revoked: StateFlow<AccessRevokedEvent?> = _revoked.asStateFlow()

    suspend fun revoke(connectionId: String) {
        mutex.withLock {
            if (!purged.add(connectionId)) return
            markRevoked(connectionId)
            try {
                purge(connectionId)
            } catch (t: Throwable) {
                purged.remove(connectionId)
                throw t
            }
            removeCredential(connectionId)
            _revoked.value = AccessRevokedEvent(connectionId)
        }
    }

    /** Returns true when [status] is a revocation signal and the purge started. */
    suspend fun revokeOnHttpStatus(
        connectionId: String?,
        status: Int,
    ): Boolean {
        if (connectionId == null || status != 401 && status != 403) return false
        revoke(connectionId)
        return true
    }

    /** Returns true when [error] is a 401/403 [BridgeException]. */
    suspend fun revokeOnBridgeFailure(
        connectionId: String?,
        error: Throwable,
    ): Boolean = revokeOnHttpStatus(connectionId, (error as? BridgeException)?.statusCode ?: -1)

    /**
     * Signed probe of a connection that currently looks healthy. A 401/403
     * here means the credential was revoked server-side while the app kept the
     * old cache; every other failure is ignored (offline is not revocation).
     */
    suspend fun checkActive(
        credential: ConnectionCredential,
        client: BridgeClient,
    ) {
        try {
            client.requestText("GET", "/notifications/unread-count")
        } catch (e: BridgeException) {
            revokeOnBridgeFailure(credential.integrationId, e)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** The UI has shown the one clear notice; a later revocation can be shown. */
    fun consume() {
        _revoked.value = null
    }
}

/**
 * The core `access_revoked` push contract: a `SECURITY_EVENT` notification with
 * the fixed, non-PHI body "Access to your record changed" and payload code
 * `access_revoked`. The reported connection id is read from the payload when
 * present, otherwise the push belongs to the active connection.
 */
object AccessRevokedPush {
    const val CODE = "access_revoked"
    const val BODY = "Access to your record changed"
    const val TYPE = "SECURITY_EVENT"

    fun isAccessRevoked(rawJson: String): Boolean {
        val envelope = runCatching { JSONObject(rawJson) }.getOrNull() ?: return false
        val payload = envelope.optJSONObject("payload")
        if (payload?.optString("code") == CODE || envelope.optString("code") == CODE) return true
        return envelope.optString("type").equals(TYPE, ignoreCase = true) &&
            (envelope.optString("body") == BODY || payload?.optString("body") == BODY)
    }

    fun reportedConnectionId(
        rawJson: String,
        activeConnectionId: String?,
    ): String? {
        val envelope = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val payload = envelope.optJSONObject("payload")
        return sequenceOf(
            payload?.optString("connection_id"),
            payload?.optString("connectionId"),
            payload?.optString("integration_id"),
            payload?.optString("integrationId"),
            envelope.optString("connection_id"),
            envelope.optString("connectionId"),
            envelope.optString("integration_id"),
            envelope.optString("integrationId"),
        ).firstOrNull { !it.isNullOrBlank() } ?: activeConnectionId
    }

    /** Purges the reported connection before the receiver returns. */
    suspend fun handle(
        rawJson: String,
        activeConnectionId: String?,
        controller: AccessRevocationController,
    ): Boolean {
        if (!isAccessRevoked(rawJson)) return false
        val connectionId = reportedConnectionId(rawJson, activeConnectionId) ?: return false
        controller.revoke(connectionId)
        return true
    }
}
