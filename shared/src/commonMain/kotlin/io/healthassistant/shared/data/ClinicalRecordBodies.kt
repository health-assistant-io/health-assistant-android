package io.healthassistant.shared.data

import io.healthassistant.shared.reminders.DoseTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Phase H — request bodies for the clinical-record create paths (`POST
 * /medications`, `POST /allergies`). The bridge create handlers take a free-form
 * JSON body; the Pydantic schemas only require `code: {"text": name}` and default
 * the rest. **Enum fields are UPPERCASE** (`MedicationStatus.ACTIVE`,
 * `AllergyClinicalStatus.ACTIVE`, `AllergyCriticality.HIGH` — see
 * `core/backend/app/models/enums.py`), which is the #1 cause of 422s from a
 * mobile client. Built in `shared` so the wire contract is JVM-testable and the
 * :app module never touches kotlinx-serialization-json directly.
 *
 * [medicationCreateBody] and [allergyCreateBody] return the exact bytes to send
 * as the request body (utf-8 encoded JSON).
 */
object ClinicalRecordBodies {
    private val json = Json { encodeDefaults = false }

    /** `POST /medications` body: `{id?, code: {text}, status: ACTIVE, dosage?}`.
     *  [id] is the client-generated UUID the server persists as `external_id`
     *  (idempotency key — a retried create never duplicates). */
    fun medicationCreateBody(
        name: String,
        dosage: String?,
        id: String? = null,
    ): ByteArray =
        encode(
            buildJsonObject {
                id?.takeIf { it.isNotBlank() }?.let { put("id", it) }
                put("code", buildJsonObject { put("text", name.trim()) })
                dosage?.takeIf { it.isNotBlank() }?.let { put("dosage", it.trim()) }
                put("status", "ACTIVE")
            },
        )

    /**
     * `PUT /medications/{id}` body for a schedule edit — only the `frequency`
     * block, so the record's name/dosage/dates are untouched. The server rebuilds
     * its reminder triggers from this timing (W2.1: the record is the one
     * schedule source; the app never posts a trigger). Fields are the bridge's
     * `MedicationTiming` snake_case vocabulary; `as_needed` makes the server and
     * the device agree that a PRN medication has no schedule.
     *
     * The cadence is **carried through, never reset**: [everyNDays] = null keeps
     * the record's existing `frequency`/`period`/`period_unit` verbatim (so
     * editing only the time of a "1 per 2 days" medication stays every 2 days);
     * 1 means daily; N > 1 writes 1-per-N-days. Only the fields the user edited
     * change.
     */
    fun medicationScheduleUpdateBody(
        times: List<DoseTime>,
        daysOfWeek: Set<Int>,
        asNeeded: Boolean,
        everyNDays: Int? = null,
        existing: JsonElement? = null,
    ): ByteArray {
        val days = daysOfWeek.sorted().mapNotNull(::weekdayCode)
        val cadence =
            when {
                everyNDays != null && everyNDays > 1 -> Cadence(1, everyNDays, "day")
                everyNDays == 1 -> Cadence(1, 1, "day")
                else -> preservedCadence(existing) ?: Cadence(1, 1, "day")
            }
        return encode(
            buildJsonObject {
                put(
                    "frequency",
                    buildJsonObject {
                        put("type", if (days.isEmpty()) "daily" else "specific_days")
                        put("frequency", cadence.count)
                        put("period", cadence.period)
                        put("period_unit", cadence.unit)
                        put(
                            "days_of_week",
                            buildJsonArray { days.forEach { add(JsonPrimitive(it)) } },
                        )
                        put(
                            "time_of_day",
                            buildJsonArray {
                                if (!asNeeded) times.distinct().sorted().forEach { add(JsonPrimitive(it.wire)) }
                            },
                        )
                        put("as_needed", asNeeded)
                    },
                )
            },
        )
    }

    private data class Cadence(
        val count: Int,
        val period: Int,
        val unit: String,
    )

    /** The record's current cadence, untouched — null when it has none. */
    private fun preservedCadence(existing: JsonElement?): Cadence? {
        val root = existing as? JsonObject ?: return null
        val repeat = root["repeat"] as? JsonObject ?: root
        val count = (repeat["frequency"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 1
        val period = (repeat["period"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 1
        val rawUnit = (repeat["periodUnit"] ?: repeat["period_unit"]) as? JsonPrimitive ?: return null
        val unit =
            when (rawUnit.content.trim().lowercase().firstOrNull()) {
                'd' -> "day"
                'w' -> "week"
                'm' -> "month"
                'h' -> "hour"
                'a' -> "year"
                else -> return null
            }
        if (count <= 0 || period <= 0) return null
        return Cadence(count, period, unit)
    }

    /** `POST /allergies` body: `{id?, code: {text}, clinical_status: ACTIVE, criticality?}`. */
    fun allergyCreateBody(
        name: String,
        criticality: String?,
        id: String? = null,
    ): ByteArray =
        encode(
            buildJsonObject {
                id?.takeIf { it.isNotBlank() }?.let { put("id", it) }
                put("code", buildJsonObject { put("text", name.trim()) })
                criticality?.takeIf { it.isNotBlank() }?.let { raw ->
                    normalizeCriticality(raw)?.let { put("criticality", it) }
                }
                put("clinical_status", "ACTIVE")
            },
        )

    /** `POST /examinations` body: `{id, date?, notes?}`. [id] is the
     *  client-generated UUID persisted server-side as `external_id`, so a
     *  retried create cannot duplicate an examination. */
    fun examinationCreateBody(
        date: String?,
        notes: String?,
        id: String? = null,
    ): ByteArray =
        encode(
            buildJsonObject {
                id?.takeIf { it.isNotBlank() }?.let { put("id", it) }
                date?.takeIf { it.isNotBlank() }?.let { put("date", it.trim()) }
                notes?.takeIf { it.isNotBlank() }?.let { put("notes", it.trim()) }
            },
        )

    /**
     * Map a user's free-text severity to the valid `AllergyCriticality` enum
     * values (case-insensitive, spaces → underscores). Anything that doesn't
     * map is dropped so the request never 422s on an unknown enum member.
     */
    private fun normalizeCriticality(raw: String): String? =
        when (raw.trim().uppercase().replace(' ', '_')) {
            "LOW", "HIGH", "UNABLE_TO_ASSESS" -> raw.trim().uppercase().replace(' ', '_')
            else -> null
        }

    private fun weekdayCode(isoDay: Int): String? =
        when (isoDay) {
            1 -> "mon"
            2 -> "tue"
            3 -> "wed"
            4 -> "thu"
            5 -> "fri"
            6 -> "sat"
            7 -> "sun"
            else -> null
        }

    private fun encode(obj: JsonObject): ByteArray =
        json.encodeToString(JsonObject.serializer(), obj).encodeToByteArray()
}
