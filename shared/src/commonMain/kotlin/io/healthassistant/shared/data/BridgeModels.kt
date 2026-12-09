package io.healthassistant.shared.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Summary of an examination, matching the bridge `GET /examinations` item shape (provider.py). */
@Serializable
data class ExaminationSummary(
    val id: String,
    @SerialName("examination_date") val examinationDate: String? = null,
    val notes: String? = null,
    @SerialName("patient_notes") val patientNotes: String? = null,
    @SerialName("extraction_status") val extractionStatus: String? = null,
    val diagnoses: List<String> = emptyList(),
    val impressions: String? = null,
    val category: String? = null,
    @SerialName("lab_name") val labName: String? = null,
    @SerialName("external_id") val externalId: String? = null,
)

/** Read envelope `{ data, cursor, cached_at }` returned by the bridge read paths. */
@Serializable
data class ReadEnvelope<T>(
    val data: List<T> = emptyList(),
    val cursor: String? = null,
    @SerialName("cached_at") val cachedAt: String? = null,
)

/** `GET /documents/{id}/text` — the OCR-extracted Markdown of a document,
 *  capped at 512 KiB server-side (`truncated` flags the cut). */
@Serializable
data class DocumentText(
    val id: String,
    @SerialName("extracted_text") val extractedText: String? = null,
    val status: String? = null,
    val truncated: Boolean = false,
)

/** The FHIR `code` JSONB: a coding list, e.g. `{"coding":[{"system":"http://loinc.org","code":"8867-4"}]}`. */
@Serializable
data class ObservationCode(
    val coding: List<Coding> = emptyList(),
    val text: String? = null,
) {
    @Serializable
    data class Coding(
        val code: String? = null,
        val system: String? = null,
        val display: String? = null,
    )
}

/**
 * Flat reference range `{low, high}`. The bridge normalizes both the flat
 * bridge-push shape and the FHIR list shape `[{low: {value, unit}, high: …}]`
 * to this one. Deserializes tolerantly (see [fromJsonElement]) so the app never
 * crashes on a legacy / OCR / FHIR-imported row.
 */
@Serializable(with = ReferenceRange.Serializer::class)
data class ReferenceRange(
    val low: Double? = null,
    val high: Double? = null,
) {
    /** True when at least one bound is present. */
    val present: Boolean get() = low != null || high != null

    object Serializer : KSerializer<ReferenceRange> {
        override val descriptor: SerialDescriptor =
            PrimitiveSerialDescriptor("ReferenceRange", PrimitiveKind.STRING)

        override fun serialize(encoder: Encoder, value: ReferenceRange) {
            val json = encoder as? JsonEncoder
            if (json != null) {
                json.encodeJsonElement(
                    buildJsonObject {
                        value.low?.let { put("low", it) }
                        value.high?.let { put("high", it) }
                    },
                )
            } else {
                encoder.encodeString("${value.low ?: ""}|${value.high ?: ""}")
            }
        }

        override fun deserialize(decoder: Decoder): ReferenceRange =
            (decoder as? JsonDecoder)?.let { fromJsonElement(it.decodeJsonElement()) } ?: ReferenceRange()
    }

    companion object {
        /** Tolerant parser: flat `{low, high}`, FHIR list, or an empty object. */
        fun fromJsonElement(element: JsonElement): ReferenceRange {
            var target: JsonElement = element
            if (target is JsonArray) target = target.firstOrNull() ?: JsonNull
            if (target !is JsonObject) return ReferenceRange()

            fun num(key: String): Double? {
                val raw = target[key] ?: return null
                val value = if (raw is JsonObject) raw["value"] else raw
                return (value as? JsonPrimitive)?.content?.toDoubleOrNull()
            }

            val low = num("low")
            val high = num("high")
            return ReferenceRange(low = low, high = high)
        }
    }
}

/** One observation of the time series (`GET /observations`), the FHIR
 *  Observation `to_dict()` projection. Enough fields to plot a chart, fill a
 *  dashboard card, or show a reference-range band. */
@Serializable
data class ObservationPoint(
    val id: String,
    @SerialName("effective_datetime") val effectiveDatetime: String? = null,
    @SerialName("raw_value") val rawValue: Double? = null,
    @SerialName("normalized_value") val normalizedValue: Double? = null,
    @SerialName("normalized_unit") val normalizedUnit: String? = null,
    val code: ObservationCode? = null,
    @SerialName("reference_range") val referenceRange: ReferenceRange? = null,
    @SerialName("biomarker_id") val biomarkerId: String? = null,
    @SerialName("biomarker_slug") val biomarkerSlug: String? = null,
    @SerialName("biomarker_value_type") val biomarkerValueType: String? = null,
    @SerialName("value_string") val valueString: String? = null,
    val interpretation: String? = null,
    @SerialName("relative_score") val relativeScore: Double? = null,
    @SerialName("biomarker_reference_range_min") val biomarkerReferenceRangeMin: Double? = null,
    @SerialName("biomarker_reference_range_max") val biomarkerReferenceRangeMax: Double? = null,
) {
    /** The value to plot: raw when present, else the normalized value. */
    val chartValue: Double? get() = rawValue ?: normalizedValue

    /** The biomarker code (LOINC or custom) — matches [io.healthassistant.shared.healthconnect.HcType.code]. */
    val primaryCode: String? get() = code?.coding?.firstOrNull()?.code

    /** Best display name: FHIR code text, coding display, else the biomarker slug. */
    val displayName: String?
        get() =
            code?.text
                ?: code?.coding?.firstOrNull()?.display
                ?: biomarkerSlug
                ?: primaryCode

    /** Reference range for display: the flat row value, else the definition's min/max. */
    val range: ReferenceRange?
        get() =
            referenceRange
                ?: if (biomarkerReferenceRangeMin != null || biomarkerReferenceRangeMax != null) {
                    ReferenceRange(biomarkerReferenceRangeMin, biomarkerReferenceRangeMax)
                } else {
                    null
                }
}

/** A catalog biomarker (`GET /biomarkers`) — the full list of biomarkers the
 *  instance knows about (telemetry-flagged HC types + instance-only lab
 *  definitions). Drives the Home dashboard + the Insights chooser. */
@Serializable
data class BiomarkerSummary(
    val id: String,
    val name: String,
    val slug: String? = null,
    val code: String? = null,
    @SerialName("coding_system") val codingSystem: String? = null,
    val unit: String? = null,
    @SerialName("is_telemetry") val isTelemetry: Boolean = false,
    @SerialName("reference_range_min") val referenceRangeMin: Double? = null,
    @SerialName("reference_range_max") val referenceRangeMax: Double? = null,
    @SerialName("value_type") val valueType: String? = null,
    val info: String? = null,
) {
    /** Reference range from the definition's min/max, when both present. */
    val referenceRange: ReferenceRange?
        get() =
            if (referenceRangeMin != null || referenceRangeMax != null) {
                ReferenceRange(referenceRangeMin, referenceRangeMax)
            } else {
                null
            }
}
