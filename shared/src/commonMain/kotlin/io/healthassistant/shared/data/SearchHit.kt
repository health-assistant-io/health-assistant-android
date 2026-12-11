package io.healthassistant.shared.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One search hit as the bridge emits it (`POST /search`). Every field is text
 * the server already scoped to the bound patient; there is deliberately no
 * URL, link or arbitrary payload field, so a result can never be rendered as
 * a link to an untrusted destination.
 */
@Serializable
data class SearchHit(
    val type: String,
    val id: String,
    val label: String? = null,
    val subtitle: String? = null,
    val date: String? = null,
) {
    val key: String get() = "$type:$id"
}

/** The search response envelope `{results: [...]}`. */
@Serializable
data class SearchResponse(
    @SerialName("results") val results: List<SearchHit> = emptyList(),
)

/** The record types the bridge searches, in display order. */
enum class SearchSource(val wire: String) {
    PATIENT("patient"),
    EXAMINATION("examination"),
    MEDICATION("medication"),
    OBSERVATION("observation"),
    DOCUMENT("document"),
    EVENT("event"),
    ALLERGY("allergy"),
    VACCINE("vaccine"),
    ;

    companion object {
        fun fromWire(raw: String?): SearchSource? = entries.firstOrNull { it.wire == raw }
    }
}

/** One rendered group; [source] is never inferred for an unknown type. */
data class SearchGroup(
    val source: SearchSource,
    val hits: List<SearchHit>,
)

/**
 * Group hits by source in the fixed [SearchSource] order. A hit whose type is
 * not in the vocabulary is dropped rather than shown unattributed, and a
 * repeated `type:id` is shown once.
 */
fun groupSearchHits(hits: List<SearchHit>): List<SearchGroup> {
    val seen = mutableSetOf<String>()
    val bySource = mutableMapOf<SearchSource, MutableList<SearchHit>>()
    for (hit in hits) {
        if (hit.id.isBlank() || hit.key in seen) continue
        val source = SearchSource.fromWire(hit.type) ?: continue
        seen += hit.key
        bySource.getOrPut(source) { mutableListOf() } += hit
    }
    return SearchSource.entries.mapNotNull { source ->
        bySource[source]?.let { SearchGroup(source, it.toList()) }
    }
}

/** The signed `POST /search` body — the query never travels in the URL. */
fun searchRequest(
    q: String,
    types: List<String>?,
    limit: Int,
): JsonObject =
    buildJsonObject {
        put("q", q)
        types?.takeIf { it.isNotEmpty() }?.let { put("types", it.joinToString(",")) }
        put("limit", limit)
    }

/** Client-side minimum; the bridge rejects shorter queries with 422 as well. */
object SearchQuery {
    const val MIN_LENGTH = 3

    fun normalized(raw: String): String? = raw.trim().takeIf { it.length >= MIN_LENGTH }

    fun hint(raw: String): SearchHint =
        when {
            raw.isBlank() -> SearchHint.IDLE
            normalized(raw) == null -> SearchHint.TOO_SHORT
            else -> SearchHint.READY
        }
}

enum class SearchHint { IDLE, TOO_SHORT, READY }

sealed interface SearchGatewayResult {
    data class Results(val hits: List<SearchHit>) : SearchGatewayResult

    data object FeatureDisabled : SearchGatewayResult

    data object NotPermitted : SearchGatewayResult

    data object Unavailable : SearchGatewayResult
}

/** One cross-entity search read. */
fun interface SearchGateway {
    suspend fun search(
        q: String,
        types: List<String>?,
        limit: Int,
    ): SearchGatewayResult
}

sealed interface SearchRunResult {
    data class Results(val hits: List<SearchHit>) : SearchRunResult

    data object TooShort : SearchRunResult

    data object Offline : SearchRunResult

    data object FeatureDisabled : SearchRunResult

    data object NotPermitted : SearchRunResult

    data object Failed : SearchRunResult
}

/**
 * Runs one query with the client-side rules in front of the gateway: a query
 * shorter than [SearchQuery.MIN_LENGTH] is never sent, and with no network the
 * outcome is [SearchRunResult.Offline] — an explicit "needs a connection",
 * never an empty result that reads like "nothing matched".
 */
class SearchRunner(
    private val gateway: SearchGateway,
    private val network: NetworkStatus,
    private val limitPerType: Int = 5,
) {
    suspend fun run(
        raw: String,
        types: List<String>? = null,
    ): SearchRunResult {
        val q = SearchQuery.normalized(raw) ?: return SearchRunResult.TooShort
        if (!network.isOnline()) return SearchRunResult.Offline
        return when (val result = gateway.search(q, types, limitPerType)) {
            is SearchGatewayResult.Results -> SearchRunResult.Results(result.hits)
            SearchGatewayResult.FeatureDisabled -> SearchRunResult.FeatureDisabled
            SearchGatewayResult.NotPermitted -> SearchRunResult.NotPermitted
            SearchGatewayResult.Unavailable -> SearchRunResult.Failed
        }
    }
}
