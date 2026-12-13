package io.healthassistant.android.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import io.healthassistant.shared.onboarding.ConnectionCredential
import org.json.JSONArray
import org.json.JSONObject

/** Local, user-owned metadata for one saved connection. `displayName` and
 *  `relationship` are entered in the app (the bridge exposes no patient name);
 *  `lastSyncedAtMs` is stamped by a successful sync pass. */
data class ConnectionMeta(
    val displayName: String? = null,
    val relationship: String? = null,
    val lastSyncedAtMs: Long? = null,
)

/**
 * Stores one or more bridge connections (multiple patients) in
 * [EncryptedSharedPreferences], with one marked active. The dashboard's
 * switcher lists them; onboarding a new QR adds it and makes it active
 * (plan §2.1 / §8 "multi-connection is free").
 */
class CredentialStore(
    context: Context,
) {
    private val prefs =
        EncryptedSharedPreferences.create(
            context,
            FILENAME,
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )

    /** The active connection, or null if none. */
    fun load(): ConnectionCredential? {
        val all = loadAll()
        val activeId = prefs.getString(KEY_ACTIVE, null)
        return all.firstOrNull { it.integrationId == activeId } ?: all.firstOrNull()
    }

    /** All saved connections (active first), excluding ones marked revoked. */
    fun loadAll(): List<ConnectionCredential> = rawAll().filterNot { it.integrationId in revokedIds() }

    /** A saved credential even while its revocation purge is pending. */
    fun credential(integrationId: String): ConnectionCredential? = rawAll().firstOrNull { it.integrationId == integrationId }

    private fun rawAll(): List<ConnectionCredential> {
        val raw = prefs.getString(KEY_LIST, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length())
                .map { idx ->
                    val o = arr.getJSONObject(idx)
                    ConnectionCredential(
                        baseUrl = o.getString("base_url"),
                        integrationId = o.getString("integration_id"),
                        apiSecret = o.optString("api_secret").takeIf { it.isNotBlank() },
                        frontendBaseUrl = o.optString("frontend_base_url").takeIf { it.isNotBlank() },
                        allowCleartext = o.optBoolean("allow_cleartext", false),
                    )
                }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Add (or replace by integrationId) and mark active. A changed server
     *  address drops a cleartext opt-in — a LAN exception never travels to a
     *  new host. Returns the credential as stored. */
    fun save(credential: ConnectionCredential): ConnectionCredential {
        val previous = credential(credential.integrationId)
        val stored =
            if (previous != null && previous.baseUrl != credential.baseUrl) {
                credential.copy(allowCleartext = false)
            } else {
                credential
            }
        write(stored)
        return stored
    }

    /** Apply an explicit cleartext opt-in to an already-saved connection, so
     *  the consent follows the address rather than riding along with it. */
    fun setCleartextAllowed(
        integrationId: String,
        allowed: Boolean,
    ): ConnectionCredential? {
        val current = credential(integrationId) ?: return null
        val updated = current.copy(allowCleartext = allowed)
        write(updated)
        return updated
    }

    private fun write(credential: ConnectionCredential) {
        val list = (loadAll().filterNot { it.integrationId == credential.integrationId } + credential)
        val revoked = revokedIds() - credential.integrationId
        val ed =
            prefs
                .edit()
                .putString(KEY_LIST, encode(list))
                .putString(KEY_ACTIVE, credential.integrationId)
        if (revoked.isEmpty()) ed.remove(KEY_REVOKED) else ed.putStringSet(KEY_REVOKED, revoked)
        ed.apply()
    }

    fun setActive(integrationId: String) {
        prefs.edit().putString(KEY_ACTIVE, integrationId).apply()
    }

    /** Local display name, relationship label and last successful sync for a
     *  saved connection. Never a server round-trip. */
    fun meta(integrationId: String): ConnectionMeta {
        val raw = prefs.getString(KEY_META, null) ?: return ConnectionMeta()
        return try {
            val o = JSONObject(raw).optJSONObject(integrationId) ?: return ConnectionMeta()
            ConnectionMeta(
                displayName = o.optString("display_name").takeIf { it.isNotBlank() },
                relationship = o.optString("relationship").takeIf { it.isNotBlank() },
                lastSyncedAtMs = if (o.has("last_sync_ms")) o.optLong("last_sync_ms") else null,
            )
        } catch (e: Exception) {
            ConnectionMeta()
        }
    }

    fun setMeta(
        integrationId: String,
        meta: ConnectionMeta,
    ) {
        val root = readMetaRoot()
        val o = JSONObject()
        meta.displayName?.let { o.put("display_name", it) }
        meta.relationship?.let { o.put("relationship", it) }
        meta.lastSyncedAtMs?.let { o.put("last_sync_ms", it) }
        root.put(integrationId, o)
        prefs.edit().putString(KEY_META, root.toString()).apply()
    }

    /** Stamp the connection's last successful sync instant. */
    fun markSynced(
        integrationId: String,
        atMs: Long = System.currentTimeMillis(),
    ) {
        setMeta(integrationId, meta(integrationId).copy(lastSyncedAtMs = atMs))
    }

    /** Persist the revocation before the purge, so an interrupted erase can
     *  never be read as a still-valid connection. */
    fun markRevoked(integrationId: String) {
        val revoked = revokedIds() + integrationId
        prefs.edit().putStringSet(KEY_REVOKED, revoked).apply()
    }

    fun isRevoked(integrationId: String): Boolean = integrationId in revokedIds()

    /** The active id even while its revocation purge is still pending. */
    fun activeIntegrationId(): String? = prefs.getString(KEY_ACTIVE, null)

    /** Durable mark list, swept at startup for interrupted purges. */
    fun revokedIds(): Set<String> = prefs.getStringSet(KEY_REVOKED, emptySet())?.toSet() ?: emptySet()

    fun remove(integrationId: String) {
        val remaining = loadAll().filterNot { it.integrationId == integrationId }
        val ed = prefs.edit().putString(KEY_LIST, encode(remaining))
        if (prefs.getString(KEY_ACTIVE, null) == integrationId) {
            ed.putString(KEY_ACTIVE, remaining.firstOrNull()?.integrationId)
        }
        val root = readMetaRoot()
        root.remove(integrationId)
        ed.putString(KEY_META, root.toString())
        val revoked = revokedIds() - integrationId
        if (revoked.isEmpty()) ed.remove(KEY_REVOKED) else ed.putStringSet(KEY_REVOKED, revoked)
        ed.apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun readMetaRoot(): JSONObject =
        try {
            prefs.getString(KEY_META, null)?.let(::JSONObject) ?: JSONObject()
        } catch (e: Exception) {
            JSONObject()
        }

    private fun encode(list: List<ConnectionCredential>): String {
        val arr = JSONArray()
        for (c in list) {
            val o = JSONObject()
            o.put("base_url", c.baseUrl)
            o.put("integration_id", c.integrationId)
            c.apiSecret?.let { o.put("api_secret", it) }
            c.frontendBaseUrl?.let { o.put("frontend_base_url", it) }
            if (c.allowCleartext) o.put("allow_cleartext", true)
            arr.put(o)
        }
        return arr.toString()
    }

    private companion object {
        const val FILENAME = "ha_connection"
        const val KEY_LIST = "connections"
        const val KEY_ACTIVE = "active_integration_id"
        const val KEY_META = "connection_meta"
        const val KEY_REVOKED = "revoked_integration_ids"
    }
}
