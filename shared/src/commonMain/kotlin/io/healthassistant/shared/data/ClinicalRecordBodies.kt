package io.healthassistant.shared.data

import io.healthassistant.shared.reminders.DoseTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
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
     * `PUT /examinations/{id}` body (W3.0.2). The bridge narrows the REST
     * `ExaminationUpdate` to [notes] + `examination_date`; it rejects a body
     * with neither (400) and a body with `date` instead of `examination_date`
     * (the field is silently ignored), so this builder writes the exact wire
     * keys. The server also requires `CLINICAL_WRITE` + `CLINICAL_READ`; a
     * flag-off deployment answers 404 `feature_disabled` (see [ExamEdit]).
     */
    fun examinationUpdateBody(
        notes: String?,
        date: String?,
    ): ByteArray =
        encode(
            buildJsonObject {
                notes?.trim()?.takeIf { it.isNotBlank() }?.let { put("notes", it) }
                date?.trim()?.takeIf { it.isNotBlank() }?.let { put("examination_date", it) }
            },
        )

    /** `PUT /medications/{id}` body for a dose edit — only `dosage`. */
    fun medicationDoseUpdateBody(dosage: String?): ByteArray =
        encode(
            buildJsonObject {
                put("dosage", dosage?.trim()?.takeIf { it.isNotBlank() }?.let(::JsonPrimitive) ?: JsonNull)
            },
        )

    /** `PUT /medications/{id}` body for a stop — the server's `STOPPED` status. */
    fun medicationStopBody(): ByteArray =
        encode(
            buildJsonObject {
                put("status", "STOPPED")
            },
        )

    /**
     * `PUT /allergies/{id}` body. Only the supplied fields change; [name]
     * rewrites `code.text`, [clinicalStatus] resolves (`RESOLVED`) or
     * reactivates an allergy, and [criticality] is normalized exactly like the
     * create body so an unrecognized severity is dropped instead of 422ing.
     */
    fun allergyUpdateBody(
        name: String?,
        criticality: String?,
        clinicalStatus: String? = null,
    ): ByteArray =
        encode(
            buildJsonObject {
                name?.trim()?.takeIf { it.isNotBlank() }?.let { put("code", buildJsonObject { put("text", it) }) }
                criticality?.trim()?.takeIf { it.isNotBlank() }?.let(::normalizeCriticality)?.let { put("criticality", it) }
                clinicalStatus?.trim()?.takeIf { it.isNotBlank() }?.let { put("clinical_status", it.uppercase()) }
            },
        )

    /** `POST /vaccines` body. `vaccine_code.text` and `status` are the only
     *  required shape; [id] is the outbox UUID the server persists as
     *  `external_id` (idempotent create). */
    fun vaccineCreateBody(
        name: String,
        administeredAt: String? = null,
        id: String? = null,
    ): ByteArray =
        encode(
            buildJsonObject {
                id?.takeIf { it.isNotBlank() }?.let { put("id", it) }
                put("vaccine_code", buildJsonObject { put("text", name.trim()) })
                administeredAt?.trim()?.takeIf { it.isNotBlank() }?.let { put("administered_at", it) }
                // `ImmunizationStatus` is the lowercase FHIR R4 set (completed /
                // entered-in-error / not-done); "COMPLETED" is a 422/400.
                put("status", "completed")
            },
        )

    /** `PUT /vaccines/{id}` body — status/date/note/name correction. */
    fun vaccineUpdateBody(
        name: String? = null,
        status: String? = null,
        administeredAt: String? = null,
        note: String? = null,
    ): ByteArray =
        encode(
            buildJsonObject {
                name?.trim()?.takeIf { it.isNotBlank() }?.let { put("vaccine_code", buildJsonObject { put("text", it) }) }
                // `ImmunizationStatus` is lowercase (FHIR R4); do not uppercase.
                status?.trim()?.takeIf { it.isNotBlank() }?.let { put("status", it.lowercase()) }
                administeredAt?.trim()?.takeIf { it.isNotBlank() }?.let { put("administered_at", it) }
                note?.trim()?.takeIf { it.isNotBlank() }?.let { put("note", it) }
            },
        )

    /** `POST /clinical-events` body. `id` is the outbox UUID the server persists
     *  as `external_id` (idempotent create); `title` and `status` are required. */
    fun clinicalEventCreateBody(
        title: String,
        description: String? = null,
        onsetDate: String? = null,
        id: String? = null,
    ): ByteArray =
        encode(
            buildJsonObject {
                id?.takeIf { it.isNotBlank() }?.let { put("id", it) }
                put("title", title.trim())
                put("status", "ACTIVE")
                description?.trim()?.takeIf { it.isNotBlank() }?.let { put("description", it) }
                onsetDate?.trim()?.takeIf { it.isNotBlank() }?.let { put("onset_date", it) }
            },
        )

    /** `PUT /clinical-events/{id}` body — title/description/status/resolution. */
    fun clinicalEventUpdateBody(
        title: String? = null,
        description: String? = null,
        status: String? = null,
        resolvedDate: String? = null,
    ): ByteArray =
        encode(
            buildJsonObject {
                title?.trim()?.takeIf { it.isNotBlank() }?.let { put("title", it) }
                description?.trim()?.takeIf { it.isNotBlank() }?.let { put("description", it) }
                status?.trim()?.takeIf { it.isNotBlank() }?.let { put("status", it.uppercase()) }
                resolvedDate?.trim()?.takeIf { it.isNotBlank() }?.let { put("resolved_date", it) }
            },
        )

    /**
     * `POST /clinical-events/{id}/occurrences` body. `occurred_at` is required
     * server-side; the optional fields mirror `ClinicalEventOccurrenceCreate`.
     * The route appends and has no dedup key, so the caller sends it with
     * `MutationQueue.attempt` (online-only, never retried automatically).
     */
    fun clinicalEventOccurrenceBody(
        occurredAt: String,
        title: String? = null,
        severity: String? = null,
        intensity: Int? = null,
        notes: String? = null,
    ): ByteArray =
        encode(
            buildJsonObject {
                put("occurred_at", occurredAt)
                title?.trim()?.takeIf { it.isNotBlank() }?.let { put("title", it) }
                severity?.trim()?.takeIf { it.isNotBlank() }?.let { put("severity", it) }
                intensity?.takeIf { it in 1..10 }?.let { put("intensity", it) }
                notes?.trim()?.takeIf { it.isNotBlank() }?.let { put("notes", it) }
            },
        )

    /** `POST /doctors` body — `name` is required server-side. */
    fun doctorCreateBody(
        name: String,
        specialty: String? = null,
        phone: String? = null,
        email: String? = null,
        id: String? = null,
    ): ByteArray =
        encode(
            buildJsonObject {
                id?.takeIf { it.isNotBlank() }?.let { put("id", it) }
                put("name", name.trim())
                specialty?.trim()?.takeIf { it.isNotBlank() }?.let { put("specialty", it) }
                phone?.trim()?.takeIf { it.isNotBlank() }?.let { put("phone", it) }
                email?.trim()?.takeIf { it.isNotBlank() }?.let { put("email", it) }
            },
        )

    /** `PUT /doctors/{id}` body — the doctor fields the bridge accepts. */
    fun doctorUpdateBody(
        name: String? = null,
        specialty: String? = null,
        phone: String? = null,
        email: String? = null,
        officeDetails: String? = null,
    ): ByteArray =
        encode(
            buildJsonObject {
                name?.trim()?.takeIf { it.isNotBlank() }?.let { put("name", it) }
                specialty?.trim()?.takeIf { it.isNotBlank() }?.let { put("specialty", it) }
                phone?.trim()?.takeIf { it.isNotBlank() }?.let { put("phone", it) }
                email?.trim()?.takeIf { it.isNotBlank() }?.let { put("email", it) }
                officeDetails?.trim()?.takeIf { it.isNotBlank() }?.let { put("office_details", it) }
            },
        )

    /**
     * `PATCH /documents/{id}` body (W3.0.3). The bridge accepts **only**
     * `examination_id` (link/unlink) and `include_in_extraction`; filename,
     * date and type are not part of the shipped `DocumentUpdate` and are
     * rejected with 422. Set [clearExamination] to detach (an explicit
     * `null` clears it server-side).
     */
    fun documentMetadataBody(
        examinationId: String? = null,
        includeInExtraction: Boolean? = null,
        clearExamination: Boolean = false,
    ): ByteArray {
        val examId = examinationId?.trim()?.takeIf { it.isNotBlank() }
        return encode(
            buildJsonObject {
                when {
                    clearExamination -> put("examination_id", JsonNull)
                    examId != null -> put("examination_id", examId)
                }
                includeInExtraction?.let { put("include_in_extraction", it) }
            },
        )
    }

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
