package io.healthassistant.shared.healthconnect

import io.healthassistant.bridge.ClientRecord
import io.healthassistant.bridge.CodeableConcept
import io.healthassistant.bridge.Coding

/** The one categorical `ClientRecord.type`; every other entry is quantitative. */
const val RECORD_TYPE_CATEGORICAL = "categorical"

/** App-owned coding system for categorical state codes. */
const val STATE_CODING_SYSTEM = "urn:uuid:health-assistant:custom-state"

/** UI grouping for the permission screen; the label lives in the Android layer. */
enum class HcGroup {
    CARDIAC,
    VITALS,
    ACTIVITY,
    SLEEP,
    LIFESTYLE,
    CYCLE,
}

/**
 * Neutral health-data sample kinds (the §5 mapping table). Android's real
 * `androidx.health.connect` record types are converted to [HcType] by the
 * Android adapter (Phase 5, device-only); iOS's HealthKit samples map to the
 * same [HcType] set. This keeps the [HealthConnectMapper] pure-Kotlin and
 * JVM-testable with fakes — no Android dependency.
 */
enum class HcType(
    val code: String,
    val codingSystem: String,
    val display: String,
    val defaultUnit: String,
    val recordType: String,
    val group: HcGroup = HcGroup.VITALS,
) {
    HEART_RATE("8867-4", "loinc", "Heart Rate", "bpm", "quantitative", HcGroup.CARDIAC),
    STEPS("55423-8", "loinc", "Steps", "count", "quantitative", HcGroup.ACTIVITY),
    WEIGHT("29463-7", "loinc", "Weight", "kg", "quantitative", HcGroup.VITALS),
    OXYGEN_SATURATION("59408-5", "loinc", "Oxygen Saturation", "%", "quantitative", HcGroup.VITALS),
    SLEEP_DURATION("sleep-duration", "custom", "Sleep Duration", "min", "quantitative", HcGroup.SLEEP),

    // Phase J — expanded type set
    BLOOD_PRESSURE_SYS("8480-6", "loinc", "Blood Pressure (Systolic)", "mmHg", "quantitative", HcGroup.VITALS),
    BLOOD_PRESSURE_DIA("8462-4", "loinc", "Blood Pressure (Diastolic)", "mmHg", "quantitative", HcGroup.VITALS),
    BLOOD_GLUCOSE("2339-0", "loinc", "Blood Glucose", "mmol/L", "quantitative", HcGroup.VITALS),
    BODY_TEMPERATURE("8310-5", "loinc", "Body Temperature", "°C", "quantitative", HcGroup.VITALS),
    RESPIRATION_RATE("9279-1", "loinc", "Respiration Rate", "{breaths}/min", "quantitative", HcGroup.VITALS),
    HEIGHT("8302-2", "loinc", "Height", "m", "quantitative", HcGroup.VITALS),
    DISTANCE("ha-distance", "custom", "Distance", "m", "quantitative", HcGroup.ACTIVITY),
    CALORIES("ha-calories", "custom", "Calories Burned", "kcal", "quantitative", HcGroup.ACTIVITY),

    // W1.1 — the canonical Health Connect type map
    RESTING_HEART_RATE("40443-4", "loinc", "Resting Heart Rate", "bpm", "quantitative", HcGroup.CARDIAC),
    HRV_RMSSD("ha-hrv-rmssd", "custom", "Heart Rate Variability (RMSSD)", "ms", "quantitative", HcGroup.CARDIAC),
    VO2_MAX("ha-vo2-max", "custom", "VO2 Max", "mL/min/kg", "quantitative", HcGroup.CARDIAC),
    SLEEP_STAGE("ha-sleep-stage", "custom", "Sleep Stage", "", RECORD_TYPE_CATEGORICAL, HcGroup.SLEEP),
    EXERCISE_SESSION("ha-exercise-session", "custom", "Exercise Session Type", "", RECORD_TYPE_CATEGORICAL, HcGroup.ACTIVITY),
    EXERCISE_DURATION("ha-exercise-duration", "custom", "Exercise Duration", "min", "quantitative", HcGroup.ACTIVITY),
    EXERCISE_ENERGY("ha-exercise-energy", "custom", "Exercise Energy", "kcal", "quantitative", HcGroup.ACTIVITY),
    SPEED("ha-speed", "custom", "Speed", "m/s", "quantitative", HcGroup.ACTIVITY),
    POWER("ha-power", "custom", "Power", "W", "quantitative", HcGroup.ACTIVITY),
    FLOORS_CLIMBED("ha-floors-climbed", "custom", "Floors Climbed", "count", "quantitative", HcGroup.ACTIVITY),
    WHEELCHAIR_PUSHES("ha-wheelchair-pushes", "custom", "Wheelchair Pushes", "count", "quantitative", HcGroup.ACTIVITY),
    BODY_FAT("ha-body-fat", "custom", "Body Fat Percentage", "%", "quantitative", HcGroup.VITALS),
    LEAN_MASS("ha-lean-mass", "custom", "Lean Body Mass", "kg", "quantitative", HcGroup.VITALS),
    BONE_MASS("ha-bone-mass", "custom", "Bone Mass", "kg", "quantitative", HcGroup.VITALS),
    BASAL_METABOLIC_RATE("ha-basal-metabolic-rate", "custom", "Basal Metabolic Rate", "kcal/day", "quantitative", HcGroup.VITALS),
    NUTRITION_ENERGY("ha-nutrition-energy", "custom", "Nutrition Energy", "kcal", "quantitative", HcGroup.LIFESTYLE),
    NUTRITION_PROTEIN("ha-nutrition-protein", "custom", "Nutrition Protein", "g", "quantitative", HcGroup.LIFESTYLE),
    NUTRITION_CARBS("ha-nutrition-carbs", "custom", "Nutrition Carbohydrates", "g", "quantitative", HcGroup.LIFESTYLE),
    NUTRITION_FAT("ha-nutrition-fat", "custom", "Nutrition Fat", "g", "quantitative", HcGroup.LIFESTYLE),
    HYDRATION("ha-hydration", "custom", "Hydration", "L", "quantitative", HcGroup.LIFESTYLE),
    MINDFULNESS("ha-mindfulness", "custom", "Mindfulness", "min", "quantitative", HcGroup.LIFESTYLE),
    MENSTRUAL_FLOW("ha-menstrual-flow", "custom", "Menstrual Flow", "", RECORD_TYPE_CATEGORICAL, HcGroup.CYCLE),
    MENSTRUAL_PERIOD("ha-menstrual-period", "custom", "Menstrual Period", "d", "quantitative", HcGroup.CYCLE),
    ;

    /** True when the wire record carries a state code, never a numeric value. */
    val isCategorical: Boolean get() = recordType == RECORD_TYPE_CATEGORICAL

    companion object {
        /** Lookup by the bridge `code` (round-trip). */
        fun byCode(code: String): HcType? = entries.firstOrNull { it.code == code }
    }
}

/**
 * A neutral on-device reading; produced by the platform adapter, consumed by
 * [HealthConnectMapper]. [recordId] is the Health Connect record id, [source]
 * the data-origin package, and [rowTime] the row's own time (a sample time,
 * stage start, or session start) used as the per-row identity discriminator.
 */
data class RawSample(
    val hcType: HcType,
    val value: Double? = null,
    val valueString: String? = null,
    val unit: String? = null,
    val timestamp: String? = null,
    val performer: String? = null,
    val recordId: String? = null,
    val source: String? = null,
    val rowTime: String? = null,
)

/** Maps neutral [RawSample]s → bridge [ClientRecord] per the canonical type map. Pure-Kotlin, JVM-testable. */
object HealthConnectMapper {
    fun map(sample: RawSample): ClientRecord =
        ClientRecord(
            type = sample.hcType.recordType,
            code = sample.hcType.code,
            codingSystem = sample.hcType.codingSystem,
            name = sample.hcType.display,
            value = if (sample.hcType.isCategorical) null else sample.value,
            valueString = if (sample.hcType.isCategorical) null else sample.valueString,
            valueCodeableConcept = sample.stateConcept(),
            unit = sample.unit ?: sample.hcType.defaultUnit.takeIf { it.isNotBlank() },
            timestamp = sample.timestamp,
            performer = sample.performer ?: sample.source,
            externalId = sample.externalId(),
        )

    fun mapAll(samples: List<RawSample>): List<ClientRecord> = samples.map(::map)

    private fun RawSample.externalId(): String? {
        val id = recordId?.takeIf { it.isNotBlank() } ?: return null
        val time = rowTime?.takeIf { it.isNotBlank() } ?: timestamp?.takeIf { it.isNotBlank() } ?: return null
        return HealthRecordIds.forRow(id, hcType.code, time)
    }

    private fun RawSample.stateConcept(): CodeableConcept? {
        if (!hcType.isCategorical) return null
        val code = valueString?.takeIf { it.isNotBlank() } ?: return null
        val display = StateVocabulary.displayFor(code)
        return CodeableConcept(
            coding = listOf(Coding(system = STATE_CODING_SYSTEM, code = code, display = display)),
            text = display,
        )
    }
}

/** The seeded categorical state codes and their display labels. */
object StateVocabulary {
    private val displayByCode: Map<String, String> =
        mapOf(
            "AWAKE" to "Awake",
            "LIGHT" to "Light sleep",
            "DEEP" to "Deep sleep",
            "REM" to "REM sleep",
            "EXERCISE_WALKING" to "Walking",
            "EXERCISE_RUNNING" to "Running",
            "EXERCISE_CYCLING" to "Cycling",
            "EXERCISE_SWIMMING" to "Swimming",
            "EXERCISE_STRENGTH_TRAINING" to "Strength training",
            "EXERCISE_YOGA" to "Yoga",
            "EXERCISE_HIKING" to "Hiking",
            "EXERCISE_DANCING" to "Dancing",
            "EXERCISE_ROWING" to "Rowing",
            "EXERCISE_ELLIPTICAL" to "Elliptical",
            "EXERCISE_OTHER" to "Other exercise",
            "FLOW_LIGHT" to "Light flow",
            "FLOW_MEDIUM" to "Medium flow",
            "FLOW_HEAVY" to "Heavy flow",
        )

    fun displayFor(code: String): String = displayByCode[code] ?: code
}

/**
 * Per-emitted-row identity: a UUIDv5 in the URL namespace over
 * `recordId:code:rowTime`, so a series record yields one stable id per sample
 * and a replay maps onto the same row.
 */
object HealthRecordIds {
    fun forRow(recordId: String, code: String, rowTime: String): String =
        UuidV5.url("$recordId:$code:$rowTime")
}

/** Minimal RFC 4122 v5 (name-based, SHA-1) generator for commonMain. */
internal object UuidV5 {
    private const val URL_NAMESPACE = "6ba7b811-9dad-11d1-80b4-00c04fd430c8"

    fun url(name: String): String = name(URL_NAMESPACE, name)

    fun name(namespace: String, name: String): String {
        val hash = Sha1.digest(parseUuid(namespace) + name.encodeToByteArray())
        hash[6] = ((hash[6].toInt() and 0x0F) or 0x50).toByte()
        hash[8] = ((hash[8].toInt() and 0x3F) or 0x80).toByte()
        return format(hash.copyOf(16))
    }

    private fun parseUuid(uuid: String): ByteArray {
        val hex = uuid.replace("-", "")
        require(hex.length == 32) { "invalid uuid: $uuid" }
        return ByteArray(16) { i ->
            ((hex[i * 2].digitToInt(16) shl 4) or hex[i * 2 + 1].digitToInt(16)).toByte()
        }
    }

    private fun format(bytes: ByteArray): String {
        val hex =
            buildString(32) {
                bytes.forEach { append((it.toInt() and 0xFF).toString(16).padStart(2, '0')) }
            }
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-" +
            "${hex.substring(16, 20)}-${hex.substring(20)}"
    }
}

/** SHA-1 (FIPS 180-4); only UUIDv5 needs it. */
internal object Sha1 {
    fun digest(message: ByteArray): ByteArray {
        val bitLength = message.size.toLong() * 8
        val paddedLength = ((message.size + 9 + 63) / 64) * 64
        val data = ByteArray(paddedLength)
        message.copyInto(data)
        data[message.size] = 0x80.toByte()
        for (i in 0 until 8) {
            data[paddedLength - 1 - i] = (bitLength ushr (8 * i)).toByte()
        }
        var h0 = 0x67452301
        var h1 = 0xEFCDAB89.toInt()
        var h2 = 0x98BADCFE.toInt()
        var h3 = 0x10325476
        var h4 = 0xC3D2E1F0.toInt()
        val words = IntArray(80)
        var offset = 0
        while (offset < data.size) {
            for (i in 0 until 16) {
                val j = offset + i * 4
                words[i] =
                    ((data[j].toInt() and 0xFF) shl 24) or
                    ((data[j + 1].toInt() and 0xFF) shl 16) or
                    ((data[j + 2].toInt() and 0xFF) shl 8) or
                    (data[j + 3].toInt() and 0xFF)
            }
            for (i in 16 until 80) {
                words[i] = rotateLeft(words[i - 3] xor words[i - 8] xor words[i - 14] xor words[i - 16], 1)
            }
            var a = h0
            var b = h1
            var c = h2
            var d = h3
            var e = h4
            for (i in 0 until 80) {
                val f: Int
                val k: Int
                when {
                    i < 20 -> {
                        f = (b and c) or (b.inv() and d)
                        k = 0x5A827999
                    }
                    i < 40 -> {
                        f = b xor c xor d
                        k = 0x6ED9EBA1
                    }
                    i < 60 -> {
                        f = (b and c) or (b and d) or (c and d)
                        k = 0x8F1BBCDC.toInt()
                    }
                    else -> {
                        f = b xor c xor d
                        k = 0xCA62C1D6.toInt()
                    }
                }
                val temp = rotateLeft(a, 5) + f + e + k + words[i]
                e = d
                d = c
                c = rotateLeft(b, 30)
                b = a
                a = temp
            }
            h0 += a
            h1 += b
            h2 += c
            h3 += d
            h4 += e
            offset += 64
        }
        val out = ByteArray(20)
        for ((i, word) in intArrayOf(h0, h1, h2, h3, h4).withIndex()) {
            out[i * 4] = (word ushr 24).toByte()
            out[i * 4 + 1] = (word ushr 16).toByte()
            out[i * 4 + 2] = (word ushr 8).toByte()
            out[i * 4 + 3] = word.toByte()
        }
        return out
    }

    private fun rotateLeft(value: Int, bits: Int): Int = (value shl bits) or (value ushr (32 - bits))
}
