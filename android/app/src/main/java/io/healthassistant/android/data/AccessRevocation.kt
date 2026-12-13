package io.healthassistant.android.data

import io.healthassistant.bridge.BridgeException
import io.healthassistant.shared.bridge.BridgeClients
import io.healthassistant.shared.onboarding.CleartextNotAllowedException
import io.healthassistant.shared.onboarding.ConnectionCredential
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** A credential the server answered 401 for: actionable, never destructive. */
data class CredentialAttention(
    val connectionId: String,
)

/** One connection whose access was provably revoked and has been purged. */
data class AccessRevokedEvent(
    val connectionId: String,
)

/** The outcome of one signed probe. */
enum class ProbeOutcome {
    /** 2xx: the credential works; clear any attention state. */
    Ok,

    /** 401: HMAC/timestamp/replay failure. Re-register/re-onboard; keep data. */
    Attention,

    /** Typed `integration_revoked`: the only destructive outcome. */
    Revoked,

    /** Anything else (offline, 403, `not_found`, `feature_disabled`): retry. */
    Retry,
}

/**
 * The single revocation path for a bridge connection. A destructive purge is
 * decided only by the server's typed `integration_revoked` code from a signed
 * probe — never by a 401 (HMAC rotation/clock skew) and never by a push alone.
 * A 401 only raises [attention] for an actionable re-register/re-onboard state
 * and is retried with backoff.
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

    private val _attention = MutableStateFlow<CredentialAttention?>(null)
    val attention: StateFlow<CredentialAttention?> = _attention.asStateFlow()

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
            _attention.value = null
            _revoked.value = AccessRevokedEvent(connectionId)
        }
    }

    /**
     * Classifies one signed-probe failure. Only the typed
     * `integration_revoked` code purges; a bare 401 is non-destructive
     * attention; every other code/status is ignored for retry.
     */
    suspend fun handleProbeFailure(
        connectionId: String,
        code: String?,
        statusCode: Int?,
    ): ProbeOutcome =
        when {
            code == REVOCATION_CODE -> {
                revoke(connectionId)
                ProbeOutcome.Revoked
            }
            statusCode == 401 -> {
                _attention.value = CredentialAttention(connectionId)
                ProbeOutcome.Attention
            }
            else -> ProbeOutcome.Retry
        }

    suspend fun handleProbeFailure(
        connectionId: String,
        error: Throwable,
    ): ProbeOutcome {
        val bridge = error as? BridgeException
        return handleProbeFailure(connectionId, bridge?.code, bridge?.statusCode)
    }

    /**
     * Unsigned `GET /status` probe. A 2xx clears attention; the server's typed
     * `integration_revoked` code purges; a 401 raises attention; anything else
     * is left for the next retry. No HMAC can fail this probe.
     */
    suspend fun probe(credential: ConnectionCredential): ProbeOutcome {
        val client =
            try {
                BridgeClients.create(
                    credential.baseUrl,
                    credential.integrationId,
                    apiSecret = null,
                    allowCleartext = credential.allowCleartext,
                )
            } catch (_: CleartextNotAllowedException) {
                return ProbeOutcome.Retry
            }
        return try {
            client.getStatus()
            if (_attention.value?.connectionId == credential.integrationId) {
                _attention.value = null
            }
            ProbeOutcome.Ok
        } catch (e: BridgeException) {
            handleProbeFailure(credential.integrationId, e.code, e.statusCode)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ProbeOutcome.Retry
        } finally {
            client.close()
        }
    }

    fun clearAttention() {
        _attention.value = null
    }

    /** The UI has shown the one clear notice; a later revocation can be shown. */
    fun consume() {
        _revoked.value = null
    }

    companion object {
        const val REVOCATION_CODE = "integration_revoked"
    }
}

/**
 * The core access-revocation push is a **hint only**. Only a connection-scoped
 * event with `purge == true` is actionable, and even then the app only runs a
 * signed probe; the purge requires the typed `integration_revoked` code.
 * Grant/expiry events carry `subject == "grant"` and `purge == false`.
 */
object AccessRevokedPush {
    const val CODE = "access_revoked"
    const val BODY = "Access to your record changed"
    const val TYPE = "SECURITY_EVENT"
    const val SUBJECT_CONNECTION = "connection"

    fun isProbeHint(rawJson: String): Boolean {
        val envelope = runCatching { JSONObject(rawJson) }.getOrNull() ?: return false
        val payload = envelope.optJSONObject("payload")
        if (!isConnectionPurge(envelope, payload)) return false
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

    private fun isConnectionPurge(
        envelope: JSONObject,
        payload: JSONObject?,
    ): Boolean {
        val subject =
            payload?.optString("subject")?.takeIf { it.isNotBlank() }
                ?: envelope.optString("subject")
        val purge = payload?.optBoolean("purge", false) == true || envelope.optBoolean("purge", false)
        return subject == SUBJECT_CONNECTION && purge
    }
}
