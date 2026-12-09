package io.healthassistant.shared.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Builds the bridge `POST /examinations/{id}/documents` body for a LARGE-lane
 * item at drain time: the small [OutboxItem.payload] carries the metadata
 * (`filename`, optional `content_type`/`include_in_extraction`) and the file
 * bytes live behind [OutboxItem.contentRef]. The body's `id` is the outbox item
 * id, so a retried upload is idempotent on the server.
 */
object LargeDocumentBody {

    private val JSON = Json { encodeDefaults = false }

    @OptIn(ExperimentalEncodingApi::class)
    private fun encodeBase64(content: ByteArray): String = Base64.Default.encode(content)

    fun encode(
        item: OutboxItem,
        content: ByteArray,
    ): ByteArray {
        val meta = runCatching { JSON.parseToJsonElement(item.payload.decodeToString()).jsonObject }.getOrNull()
        val body: JsonObject = buildJsonObject {
            put("id", item.id)
            put("filename", meta?.string("filename") ?: "upload.bin")
            meta?.string("content_type")?.let { put("content_type", it) }
            meta?.boolean("include_in_extraction")?.let { put("include_in_extraction", it) }
            put("data", JsonPrimitive(encodeBase64(content)))
        }
        return JSON.encodeToString(JsonObject.serializer(), body).encodeToByteArray()
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.boolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
}
