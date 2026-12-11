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
 * credential. A destructive purge is only ever decided by an authenticated
 * **401** response — never by a 403 (not permitted, not revocation) and never
 * by an unauthenticated push. Idempotent, so an interrupted purge can be
 * retried by [sweepPending] at startup.
 */
class AccessRevocationController(
    private val markRevoked: (String) -> Unit,
    private val purge: suspend (String) -> Unit,
    private val removeCredential: (String) -> Unit,
    private val revokedIds: () -> Set<String> = { emptySet() },
) {
    private val mutex = Mutex()
    private val purged = mutableSetOf<String>()

    private val _revoked = MutableStateFlow<AccessRevokedEvent?>(null)
    val revoked: StateFlow<AccessRevokedEvent?> = _revoked.asStateFlow()

    /** Re-runs every purge interrupted after the durable mark. */
    suspend fun sweepPending() {
        revokedIds().forEach { connectionId ->
            runCatching { revoke(connectionId) }
        }
    }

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

    /** Returns true only for 401; 403 is "not permitted", not a revocation. */
    suspend fun revokeOnHttpStatus(
        connectionId: String?,
        status: Int,
    ): Boolean {
        if (connectionId == null || status != 401) return false
        revoke(connectionId)
        return true
    }

    /** Returns true only when [error] is a 401 [BridgeException]. */
    suspend fun revokeOnBridgeFailure(
        connectionId: String?,
        error: Throwable,
    ): Boolean = revokeOnHttpStatus(connectionId, (error as? BridgeException)?.statusCode ?: -1)

    /**
     * The only path from a push hint to a purge: a signed read of this exact
     * credential. A 401 confirms revocation; 403 and every transport failure
     * leave the data untouched.
     */
    suspend fun probeHint(
        credential: ConnectionCredential,
        client: BridgeClient,
    ): Boolean =
        try {
            client.requestText("GET", "/notifications/unread-count")
            false
        } catch (e: BridgeException) {
            revokeOnBridgeFailure(credential.integrationId, e)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }

    /**
     * Signed probe of a connection that currently looks healthy. A 401 here
     * means the credential was revoked server-side while the app kept the old
     * cache; every other failure is ignored (offline is not revocation).
     */
    suspend fun checkActive(
        credential: ConnectionCredential,
        client: BridgeClient,
    ) {
        probeHint(credential, client)
    }

    /** The UI has shown the one clear notice; a later revocation can be shown. */
    fun consume() {
        _revoked.value = null
    }
}

/**
 * The core access-revocation push is a **hint only**. It must carry
 * `purge == true`; the app never purges from the payload. The hint names a
 * connection to probe (payload/connection id, or the active credential when
 * absent); only a signed 401 from that credential can start the purge.
 */
object AccessRevokedPush {
    const val CODE = "access_revoked"
    const val BODY = "Access to your record changed"
    const val TYPE = "SECURITY_EVENT"

    fun isProbeHint(rawJson: String): Boolean {
        val envelope = runCatching { JSONObject(rawJson) }.getOrNull() ?: return false
        val payload = envelope.optJSONObject("payload")
        if (!purgeRequested(envelope, payload)) return false
        if (payload?.optString("code") == CODE || envelope.optString("code") == CODE) return true
        return envelope.optString("type").equals(TYPE, ignoreCase = true) &&
            (envelope.optString("body") == BODY || payload?.optString("body") == BODY)
    }

    /** The connection id to probe. Never a purge target by itself. */
    fun reportedConnectionId(rawJson: String): String? {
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
        ).firstOrNull { !it.isNullOrBlank() }
    }

    private fun purgeRequested(
        envelope: JSONObject,
        payload: JSONObject?,
    ): Boolean = payload?.optBoolean("purge", false) == true || envelope.optBoolean("purge", false)
}
