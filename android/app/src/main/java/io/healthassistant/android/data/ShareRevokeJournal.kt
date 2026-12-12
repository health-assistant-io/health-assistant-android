package io.healthassistant.android.data

import android.content.Context
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.data.BridgeShareGateway
import io.healthassistant.shared.data.ShareGateway
import io.healthassistant.shared.data.ShareRevokeResult
import io.healthassistant.shared.onboarding.ConnectionCredential

/** Durable ids of links whose flow was abandoned before the patient saw the code. */
interface ShareRevokeJournal {
    fun record(linkId: String)

    fun clear(linkId: String)

    fun pending(): Set<String>
}

class PreferencesShareRevokeJournal(
    context: Context,
) : ShareRevokeJournal {
    private val prefs =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    override fun record(linkId: String) {
        prefs.edit().putBoolean(KEY_PREFIX + linkId, true).apply()
    }

    override fun clear(linkId: String) {
        prefs.edit().remove(KEY_PREFIX + linkId).apply()
    }

    override fun pending(): Set<String> =
        prefs
            .all
            .filterValues { it == true }
            .keys
            .mapNotNull { key -> key.removePrefix(KEY_PREFIX).takeIf { key.startsWith(KEY_PREFIX) && it.isNotBlank() } }
            .toSet()

    private companion object {
        const val FILE_NAME = "ha_share_pending_revokes"
        const val KEY_PREFIX = "link_"
    }
}

/**
 * Best-effort: a revoke that succeeds (or the link is already gone) clears the
 * id; disabled/forbidden/offline keeps it for the next attempt.
 */
suspend fun sweepPendingShareRevokes(
    gateway: ShareGateway,
    journal: ShareRevokeJournal,
) {
    journal.pending().forEach { id ->
        when (gateway.revoke(id)) {
            ShareRevokeResult.Revoked, ShareRevokeResult.NotFound -> journal.clear(id)
            ShareRevokeResult.FeatureDisabled,
            ShareRevokeResult.NotPermitted,
            is ShareRevokeResult.Unavailable,
            -> Unit
        }
    }
}

suspend fun sweepPendingShareRevokes(
    credentials: List<ConnectionCredential>,
    journal: ShareRevokeJournal,
) {
    credentials.forEach { credential ->
        val client = BridgeClient(credential.baseUrl, credential.integrationId, apiSecret = credential.apiSecret)
        try {
            sweepPendingShareRevokes(BridgeShareGateway(client), journal)
        } finally {
            client.close()
        }
    }
}
