package io.healthassistant.shared.sync

import io.healthassistant.bridge.SyncResponse
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One server-side ingest outcome bucket entry. The wire carries only a metric
 *  code and a count — never a display name, value, timestamp or patient id. */
@Serializable
data class OutcomeCount(
    val code: String? = null,
    val count: Int = 0,
)

/**
 * The three counters a `/sync` answer may carry (W1.0a): rows the server
 * rejected, rows with no catalog mapping, and rows that look like duplicates.
 * Empty on a core that predates the fields — the app must keep working.
 */
@Serializable
data class SyncOutcome(
    val rejected: List<OutcomeCount> = emptyList(),
    val mappingGaps: List<OutcomeCount> = emptyList(),
    val possibleDuplicates: List<OutcomeCount> = emptyList(),
) {
    val rejectedCount: Int get() = rejected.sumOf { it.count }
    val mappingGapCount: Int get() = mappingGaps.sumOf { it.count }
    val duplicateCount: Int get() = possibleDuplicates.sumOf { it.count }
    val isEmpty: Boolean get() = rejected.isEmpty() && mappingGaps.isEmpty() && possibleDuplicates.isEmpty()

    /** Rows with no catalog mapping for [code] ("not recognised by the server"). */
    fun mappingGapFor(code: String?): Int = mappingGaps.filter { it.code == code }.sumOf { it.count }

    /** Rows the server rejected for [code] (a validation failure — not a catalog gap). */
    fun rejectedFor(code: String?): Int = rejected.filter { it.code == code }.sumOf { it.count }

    fun duplicatesFor(code: String?): Int = possibleDuplicates.filter { it.code == code }.sumOf { it.count }

    /** Add another batch's counters (one drain pass can send several batches). */
    fun plus(other: SyncOutcome): SyncOutcome =
        SyncOutcome(
            rejected = mergeCounts(rejected, other.rejected),
            mappingGaps = mergeCounts(mappingGaps, other.mappingGaps),
            possibleDuplicates = mergeCounts(possibleDuplicates, other.possibleDuplicates),
        )

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        fun from(response: SyncResponse): SyncOutcome =
            SyncOutcome(
                rejected = response.rejected.map { OutcomeCount(it.code, it.count) },
                mappingGaps = response.mappingGaps.map { OutcomeCount(it.code, it.count) },
                possibleDuplicates = response.possibleDuplicates.map { OutcomeCount(it.code, it.count) },
            )

        /** Decode a `/sync` body. Null when it is not a sync answer at all;
         *  an old core's answer decodes to an empty outcome. */
        fun parse(body: String): SyncOutcome? =
            runCatching { json.decodeFromString(SyncResponse.serializer(), body) }
                .getOrNull()
                ?.let(::from)

        private fun mergeCounts(
            first: List<OutcomeCount>,
            second: List<OutcomeCount>,
        ): List<OutcomeCount> {
            if (second.isEmpty()) return first
            if (first.isEmpty()) return second
            val counts = linkedMapOf<String?, Int>()
            (first + second).forEach { counts[it.code] = (counts[it.code] ?: 0) + it.count }
            return counts.map { (code, count) -> OutcomeCount(code, count) }
        }
    }
}
