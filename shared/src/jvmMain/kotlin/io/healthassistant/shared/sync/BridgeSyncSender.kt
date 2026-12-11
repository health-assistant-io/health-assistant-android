package io.healthassistant.shared.sync

import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.BridgeException
import java.io.IOException

/**
 * Production [SyncSender] that wraps a [BridgeClient] and classifies each HTTP
 * outcome for the [SyncCoordinator]: 2xx → [SendResult.Success]; 429/5xx and
 * network errors → [SendResult.Transient] (retryable); other 4xx →
 * [SendResult.Permanent] (dead-letter).
 *
 * A `/sync` answer's body is decoded into [SyncOutcome] so the screen can show
 * the server's `rejected` / `mapping_gaps` / `possible_duplicates` counters
 * instead of silently dropping them. An old core's answer (no such fields)
 * decodes to an empty outcome.
 *
 * Uses the SDK's plain-text helpers so ktor types stay inside the SDK (this
 * module does not depend on ktor). Handles the DEFAULT lane (body bytes ready
 * in the [OutboxItem]); LARGE-lane items (document uploads with a
 * [OutboxItem.contentRef]) are read into bytes by an Android-side wrapper before
 * delegating here.
 */
class BridgeSyncSender(private val client: BridgeClient) : SyncSender {

    override suspend fun send(method: String, path: String, body: ByteArray): SendResult = try {
        val text = client.requestText(method, path, body)
        SendResult.Success(outcome = if (path == "/sync") SyncOutcome.parse(text) else null)
    } catch (e: BridgeException) {
        when (e.statusCode) {
            429, in 500..599 -> SendResult.Transient(e.statusCode, e.body, e.code)
            else -> SendResult.Permanent(e.statusCode, e.body, e.code)
        }
    } catch (e: IOException) {
        SendResult.Transient(message = e.message)
    }
}
