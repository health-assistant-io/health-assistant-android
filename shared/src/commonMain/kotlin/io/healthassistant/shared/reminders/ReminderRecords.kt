package io.healthassistant.shared.reminders

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads the **stored** medication records out of the `GET /medications` body
 * (`{"data": [...]}`) and derives a reminder row per record.
 *
 * Going through the raw body (rather than the typed DTO) is deliberate: the
 * bridge emits the ORM dict (`provider.py::_medication_to_dict`) whose
 * `frequency` is the stored FHIR timing, and the FHIR projection puts the PRN
 * marker on `dosage[].asNeededBoolean`. Reading the body means both stored
 * shapes reach [MedicationSchedules.fromRecordJson] and a DTO gap can never
 * silently turn a PRN medication into a scheduled one.
 */
object ReminderRecords {
    private val json = Json { ignoreUnknownKeys = true }

    fun fromBridgeBody(body: String): List<ReminderDose> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        val records =
            when (root) {
                is JsonArray -> root
                is JsonObject -> root["data"] as? JsonArray
                else -> null
            } ?: return emptyList()
        return records.filterIsInstance<JsonObject>().mapNotNull(::toDose)
    }

    private fun toDose(record: JsonObject): ReminderDose? {
        val id = (record["id"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return null
        val name = ((record["code"] as? JsonObject)?.get("text") as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: id
        return ReminderDose(
            medicationId = id,
            name = name,
            dosage = dosageText(record["dosage"]),
            schedule = MedicationSchedules.fromRecordJson(record),
        )
    }

    private fun dosageText(dosage: JsonElement?): String? =
        when (dosage) {
            is JsonPrimitive -> dosage.content.takeIf { it.isNotBlank() }
            is JsonArray ->
                dosage
                    .filterIsInstance<JsonObject>()
                    .mapNotNull { (it["text"] as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }
                    .joinToString(" · ")
                    .takeIf { it.isNotBlank() }
            else -> null
        }
}
