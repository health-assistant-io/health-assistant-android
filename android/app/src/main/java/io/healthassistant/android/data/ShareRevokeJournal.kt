package io.healthassistant.android.data

import android.content.Context
import io.healthassistant.shared.bridge.BridgeClients
import io.healthassistant.shared.data.BridgeShareGateway
import io.healthassistant.shared.data.ShareGateway
import io.healthassistant.shared.data.ShareRevokeResult
import io.healthassistant.shared.onboarding.ConnectionCredential

data class PendingShareRevoke(
    val connectionId: String,
    val linkId: String,
)

/** Durable ids of links whose flow was abandoned before the patient saw the code. */
interface ShareRevokeJournal {
    fun record(
        connectionId: String,
        linkId: String,
    )

    fun clear(
        connectionId: String,
        linkId: String,
    )

    fun pending(): Set<PendingShareRevoke>
}

class PreferencesShareRevokeJournal(
    context: Context,
) : ShareRevokeJournal {
    private val prefs =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    override fun record(
        connectionId: String,
        linkId: String,
    ) {
        prefs.edit().putBoolean(key(connectionId, linkId), true).apply()
    }

    override fun clear(
        connectionId: String,
        linkId: String,
    ) {
        prefs.edit().remove(key(connectionId, linkId)).apply()
    }

    override fun pending(): Set<PendingShareRevoke> =
        prefs
            .all
            .filterValues { it == true }
            .keys
            .mapNotNull { raw ->
                val value = raw.removePrefix(KEY_PREFIX)
                val separator = value.indexOf(SEPARATOR)
                if (!raw.startsWith(KEY_PREFIX) || separator <= 0) {
                    null
                } else {
                    PendingShareRevoke(
                        connectionId = value.substring(0, separator),
                        linkId = value.substring(separator + 1),
                    )
                }
            }.toSet()

    private fun key(
        connectionId: String,
        linkId: String,
    ): String = KEY_PREFIX + connectionId + SEPARATOR + linkId

    private companion object {
        const val FILE_NAME = "ha_share_pending_revokes"
        const val KEY_PREFIX = "revoke_"
        const val SEPARATOR = "|"
    }
}

/**
 * Best-effort for one connection: a revoke that succeeds (or the link is
 * already gone) clears the id; disabled/forbidden/offline keeps it.
 */
suspend fun sweepPendingShareRevokes(
    gateway: ShareGateway,
    connectionId: String,
    journal: ShareRevokeJournal,
) {
    journal.pending().filter { it.connectionId == connectionId }.forEach { pending ->
        when (gateway.revoke(pending.linkId)) {
            ShareRevokeResult.Revoked, ShareRevokeResult.NotFound ->
                journal.clear(pending.connectionId, pending.linkId)
            ShareRevokeResult.FeatureDisabled,
            ShareRevokeResult.NotPermitted,
            is ShareRevokeResult.Unavailable,
            -> Unit
        }
    }
}

/** One sweep per saved connection; an entry for another connection is untouched. */
suspend fun sweepPendingShareRevokes(
    credentials: List<ConnectionCredential>,
    journal: ShareRevokeJournal,
) {
    val byConnection = journal.pending().groupBy { it.connectionId }
    credentials.forEach { credential ->
        val pending = byConnection[credential.integrationId] ?: return@forEach
        val client =
            runCatching {
                BridgeClients.create(
                    credential.baseUrl,
                    credential.integrationId,
                    apiSecret = credential.apiSecret,
                    allowCleartext = credential.allowCleartext,
                )
            }.getOrNull() ?: return@forEach
        try {
            val gateway = BridgeShareGateway(client)
            pending.forEach { entry ->
                when (gateway.revoke(entry.linkId)) {
                    ShareRevokeResult.Revoked, ShareRevokeResult.NotFound ->
                        journal.clear(entry.connectionId, entry.linkId)
                    ShareRevokeResult.FeatureDisabled,
                    ShareRevokeResult.NotPermitted,
                    is ShareRevokeResult.Unavailable,
                    -> Unit
                }
            }
        } finally {
            client.close()
        }
    }
}
