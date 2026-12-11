package io.healthassistant.shared.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One row of the merged patient timeline exactly as the bridge returns it.
 *
 * `type` is the bridge's source name (`observation`, `examination`,
 * `document`, `clinical_event`, `dose`); [TimelineSource] maps it to the UI
 * vocabulary and an unknown value is kept as data but never guessed at.
 * There is no URL or patient field: a row is text the server already scoped
 * to the bound patient.
 */
@Serializable
data class TimelineItem(
    val type: String,
    val id: String,
    val title: String? = null,
    val subtitle: String? = null,
    val date: String? = null,
) {
    /** Stable identity inside a merged feed; two sources may share an id. */
    val key: String get() = "$type:$id"
}

/** The timeline read envelope `{data, cursor, cached_at}`. */
@Serializable
data class TimelinePage(
    @SerialName("data") val items: List<TimelineItem> = emptyList(),
    @SerialName("cursor") val nextCursor: String? = null,
    @SerialName("cached_at") val cachedAt: String? = null,
)
