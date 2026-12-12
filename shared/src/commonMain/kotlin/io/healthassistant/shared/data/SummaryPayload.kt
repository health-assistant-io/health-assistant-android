package io.healthassistant.shared.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Local wire DTOs for the bridge's `POST /summary` envelope. The fields are
 * deliberately local rather than imported from the SDK: the summary contract is
 * still B3-owned and the app must keep decoding when the server adds fields.
 * The body carries the anchor and locale, never the URL.
 */
@Serializable
data class SummaryPatient(
    @SerialName("display_name") val displayName: String? = null,
)

@Serializable
data class SummaryRange(
    val low: JsonPrimitive? = null,
    val high: JsonPrimitive? = null,
)

@Serializable
data class SummarySource(
    val kind: String? = null,
    val id: String? = null,
    val date: String? = null,
    val label: String? = null,
    @SerialName("exam_id") val examId: String? = null,
)

@Serializable
data class SummaryItem(
    val label: String? = null,
    val value: JsonPrimitive? = null,
    val unit: String? = null,
    val status: String? = null,
    val range: SummaryRange? = null,
    val date: String? = null,
    val verb: String? = null,
    val source: SummarySource? = null,
    val dose: String? = null,
    val frequency: String? = null,
    val since: String? = null,
    val reaction: String? = null,
    val severity: String? = null,
    val statusWord: String? = null,
    val doctor: String? = null,
    val specialty: String? = null,
    val reason: String? = null,
)

@Serializable
data class SummarySection(
    val kind: String = "",
    val items: List<SummaryItem> = emptyList(),
)

@Serializable
data class SummaryCounts(
    @SerialName("unchecked_results") val uncheckedResults: Int? = null,
)

@Serializable
data class SummaryPayload(
    val patient: SummaryPatient? = null,
    val since: String? = null,
    @SerialName("generated_at") val generatedAt: String? = null,
    val locale: String? = null,
    val sections: List<SummarySection> = emptyList(),
    val counts: SummaryCounts? = null,
    @SerialName("diff_unavailable") val diffUnavailable: Boolean = false,
    val narrative: String? = null,
    @SerialName("ai_summary") val aiSummary: String? = null,
) {
    /** True when the server sent no row for any section (explicit negatives stay empty). */
    fun isEmptyHistory(): Boolean = !diffUnavailable && sections.all { it.items.isEmpty() }
}

/** Named gateway outcomes; a disabled or forbidden route is never "no records". */
sealed interface SummaryGatewayResult {
    data class Content(val payload: SummaryPayload) : SummaryGatewayResult

    data object FeatureDisabled : SummaryGatewayResult

    data object NotPermitted : SummaryGatewayResult

    data class Unavailable(val code: String? = null) : SummaryGatewayResult
}

/** One `POST /summary` read; the body carries the anchor and locale. */
fun interface SummaryGateway {
    suspend fun summary(
        since: String?,
        locale: String?,
    ): SummaryGatewayResult
}

/** The signed body — no query string, per the bridge's no-URL-parameter rule. */
fun summaryRequest(
    since: String?,
    locale: String?,
): JsonObject =
    buildJsonObject {
        since?.takeIf { it.isNotBlank() }?.let { put("since", it) }
        locale?.takeIf { it.isNotBlank() }?.let { put("locale", it) }
    }
