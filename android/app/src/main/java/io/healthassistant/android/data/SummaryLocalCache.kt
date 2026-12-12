package io.healthassistant.android.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import io.healthassistant.shared.data.SummaryPayload
import kotlinx.serialization.json.Json

/** One locally saved summary, keyed by its patient connection. */
data class CachedSummary(
    val payload: SummaryPayload,
    val savedAtMs: Long,
)

/**
 * The offline fallback for the visit summary. It stores only the last payload
 * the server produced for one connection, never a merged view and never a
 * narrative; a cache miss means the offline screen has no content to claim.
 */
class SummaryLocalCache(
    context: Context,
    private val connectionId: String,
) {
    private val prefs =
        EncryptedSharedPreferences.create(
            context.applicationContext,
            "ha_summary_cache",
            MasterKey.Builder(context.applicationContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    fun load(): CachedSummary? {
        val raw = prefs.getString(payloadKey(), null) ?: return null
        val payload = runCatching { json.decodeFromString(SummaryPayload.serializer(), raw) }.getOrNull() ?: return null
        return CachedSummary(payload, prefs.getLong(savedAtKey(), 0L))
    }

    fun save(
        payload: SummaryPayload,
        atMs: Long,
    ) {
        prefs
            .edit()
            .putString(payloadKey(), json.encodeToString(SummaryPayload.serializer(), payload))
            .putLong(savedAtKey(), atMs)
            .apply()
    }

    private fun payloadKey(): String = "connection_${connectionId}_payload"

    private fun savedAtKey(): String = "connection_${connectionId}_saved_at"
}
