package io.healthassistant.shared.push

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Client half of the bridge's challenge-gated push registration.
 *
 * A new server answers `POST /notifications/register-device` with
 * `202 {pending: true, challenge_id}` and delivers
 * `{type: "endpoint_challenge", challenge}` to the endpoint; the app confirms
 * with `POST /notifications/confirm-device`. An older server answers with the
 * registered target (`{id, device_id, …}`), which [pendingChallengeId] treats as
 * "already registered" so the app keeps working unchanged.
 */
object PushHandshake {
    private const val ENDPOINT_CHALLENGE = "endpoint_challenge"

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Envelope(
        val type: String? = null,
        val challenge: String? = null,
    )

    @Serializable
    private data class RegistrationAck(
        val pending: Boolean = false,
        @SerialName("challenge_id") val challengeId: String? = null,
    )

    @Serializable
    private data class ConfirmBody(
        @SerialName("challenge_id") val challengeId: String,
    )

    /** The endpoint challenge carried by a push message, or null for other pushes. */
    fun challengeOf(message: String): String? {
        val envelope = runCatching { json.decodeFromString<Envelope>(message) }.getOrNull() ?: return null
        if (envelope.type != ENDPOINT_CHALLENGE) return null
        return envelope.challenge?.takeIf { it.isNotBlank() }
    }

    /** The pending challenge id from a registration response, or null for the old shape. */
    fun pendingChallengeId(responseBody: String): String? {
        val ack = runCatching { json.decodeFromString<RegistrationAck>(responseBody) }.getOrNull() ?: return null
        if (!ack.pending) return null
        return ack.challengeId?.takeIf { it.isNotBlank() }
    }

    /**
     * Encoded `POST /notifications/register-device` body.
     *
     * [remindersEnabled] is the W2.1 capability report: the server suppresses
     * its own medication reminders for an app-bound patient (W2.0.7), so it must
     * be able to require that this device actually runs them. [timezone] is the
     * device's **IANA** zone (`Europe/Athens`, `America/Los_Angeles`) so the
     * server can evaluate the patient's quiet hours and next dose in the zone
     * the phone actually uses. Both fields are additive — an older bridge
     * ignores unknown keys (its handler reads the known ones individually).
     */
    fun registrationBody(
        deviceId: String,
        platform: String,
        endpointUrl: String,
        appVersion: String?,
        remindersEnabled: Boolean,
        timezone: String? = null,
    ): ByteArray =
        buildJsonObject {
            put("device_id", deviceId)
            put("platform", platform)
            put("endpoint_url", endpointUrl)
            appVersion?.takeIf { it.isNotBlank() }?.let { put("app_version", it) }
            put("reminders_enabled", remindersEnabled)
            timezone?.trim()?.takeIf { it.isNotBlank() }?.let { put("timezone", it) }
        }.let { json.encodeToString(JsonObject.serializer(), it).encodeToByteArray() }

    /** Encoded `POST /notifications/confirm-device` body. */
    fun confirmBody(challengeId: String): ByteArray =
        json.encodeToString(ConfirmBody.serializer(), ConfirmBody(challengeId)).encodeToByteArray()
}
