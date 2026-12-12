package io.healthassistant.shared.data

import kotlinx.serialization.json.JsonPrimitive

/** The fixed order the summary, the preview and the doctor page all share. */
enum class SummarySectionKind(
    val wire: String,
    val limit: Int,
) {
    CHANGES("changes", 8),
    CONDITIONS("conditions", Int.MAX_VALUE),
    MEDICATIONS("medications", Int.MAX_VALUE),
    ALLERGIES("allergies", Int.MAX_VALUE),
    VACCINES("vaccines", 5),
    RESULTS("results", 10),
    VISITS("visits", 5),
    ;

    companion object {
        fun fromWire(raw: String?): SummarySectionKind? = entries.firstOrNull { it.wire == raw }
    }
}

enum class SummaryStatus {
    HIGH,
    LOW,
    NORMAL,
    NONE,
    ;

    companion object {
        fun fromWire(raw: String?): SummaryStatus =
            when (raw?.lowercase()) {
                "high", "severe" -> HIGH
                "low" -> LOW
                "normal" -> NORMAL
                else -> NONE
            }
    }
}

/** A tapped row may open a record sheet and/or a native source route. */
sealed interface SummaryDestination {
    data object None : SummaryDestination

    data class Biomarker(val code: String) : SummaryDestination

    data class Examination(val examId: String) : SummaryDestination
}

/** The stable provenance range the server used to flag a reading. */
data class SummaryRangeText(
    val low: String?,
    val high: String?,
) {
    val present: Boolean get() = low != null || high != null
}

/** One two-line summary row, already split from the wire shape. */
data class SummaryRow(
    val label: String,
    val value: String? = null,
    val unit: String? = null,
    val status: SummaryStatus = SummaryStatus.NONE,
    val range: SummaryRangeText? = null,
    val date: String? = null,
    val verb: String? = null,
    val detail: String? = null,
    val statusWord: String? = null,
    val dose: String? = null,
    val frequency: String? = null,
    val since: String? = null,
    val sourceKind: String? = null,
    val sourceId: String? = null,
    val sourceDate: String? = null,
    val sourceLabel: String? = null,
    val numeric: Boolean = false,
    val canOpenSheet: Boolean = false,
    val destination: SummaryDestination = SummaryDestination.None,
) {
    val tappable: Boolean get() = canOpenSheet || destination != SummaryDestination.None
}

data class SummarySectionView(
    val kind: SummarySectionKind,
    val rows: List<SummaryRow>,
    val unavailable: Boolean = false,
)

data class SummaryView(
    val patientName: String? = null,
    val since: String? = null,
    val madeAt: String? = null,
    val sections: List<SummarySectionView> = emptyList(),
    val uncheckedResults: Int? = null,
    val diffUnavailable: Boolean = false,
) {
    fun section(kind: SummarySectionKind): SummarySectionView? = sections.firstOrNull { it.kind == kind }
}

private val SHEET_KINDS: Set<String> =
    setOf(
        "observation",
        "biomarker",
        "result",
        "examination",
        "exam",
        "visit",
        "document",
        "medication",
        "allergy",
        "vaccine",
        "condition",
        "clinical_event",
        "event",
    )

/**
 * Pure assembly of the wire payload into the view the screen renders:
 * fixed section order, one row shape, no narrative, no fake zeros and no
 * numeric row that cannot name its source record.
 */
fun assembleSummary(
    payload: SummaryPayload,
    fallbackPatientName: String? = null,
): SummaryView {
    val sections =
        SummarySectionKind.entries.map { kind ->
            val wire = payload.sections.firstOrNull { it.kind == kind.wire }
            val rows = wire?.items.orEmpty().mapNotNull { item -> item.toRow(kind) }
            SummarySectionView(
                kind = kind,
                rows = rows,
                unavailable = kind == SummarySectionKind.CHANGES && payload.diffUnavailable,
            )
        }
    return SummaryView(
        patientName = payload.patient?.displayName?.takeIf { it.isNotBlank() } ?: fallbackPatientName,
        since = payload.since,
        madeAt = payload.generatedAt,
        sections = sections,
        uncheckedResults = payload.counts?.uncheckedResults,
        diffUnavailable = payload.diffUnavailable,
    )
}

private fun SummaryItem.toRow(kind: SummarySectionKind): SummaryRow? {
    val label = label?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val valueText = value?.text()
    val sourceId = source?.id?.trim()?.takeIf { it.isNotBlank() }
    val sourceKind = source?.kind?.trim()?.takeIf { it.isNotBlank() }?.lowercase()
    val numeric = valueText != null

    if (kind == SummarySectionKind.CHANGES && sourceId == null) return null
    if (numeric && sourceId == null) return null
    val rowStatus = SummaryStatus.fromWire(status ?: severity)
    if (kind == SummarySectionKind.RESULTS) {
        if (!numeric) return null
        if (rowStatus != SummaryStatus.HIGH && rowStatus != SummaryStatus.LOW) return null
        val range = range?.toText()
        if (range == null || !range.present) return null
    }

    val rangeText = range?.toText()
    val knownSource = sourceKind != null && sourceKind in SHEET_KINDS
    val destination = destinationFor(sourceKind, sourceId, source?.examId)
    return SummaryRow(
        label = label,
        value = valueText,
        unit = unit?.trim()?.takeIf { it.isNotBlank() },
        status = rowStatus,
        range = rangeText,
        date = date?.trim()?.takeIf { it.isNotBlank() },
        verb = verb?.trim()?.takeIf { it.isNotBlank() },
        detail = detailFor(kind),
        statusWord = statusWord?.trim()?.takeIf { it.isNotBlank() },
        dose = dose?.trim()?.takeIf { it.isNotBlank() },
        frequency = frequency?.trim()?.takeIf { it.isNotBlank() },
        since = since?.trim()?.takeIf { it.isNotBlank() },
        sourceKind = sourceKind,
        sourceId = sourceId,
        sourceDate = source?.date?.trim()?.takeIf { it.isNotBlank() },
        sourceLabel = source?.label?.trim()?.takeIf { it.isNotBlank() },
        numeric = numeric,
        canOpenSheet = knownSource,
        destination = destination,
    )
}

private fun SummaryItem.detailFor(kind: SummarySectionKind): String? =
    when (kind) {
        SummarySectionKind.ALLERGIES -> reaction?.trim()?.takeIf { it.isNotBlank() }
        SummarySectionKind.VISITS ->
            listOfNotNull(
                doctor?.trim()?.takeIf { it.isNotBlank() },
                specialty?.trim()?.takeIf { it.isNotBlank() },
                reason?.trim()?.takeIf { it.isNotBlank() },
            ).joinToString(" · ").takeIf { it.isNotBlank() }
        else -> null
    }

private fun destinationFor(
    sourceKind: String?,
    sourceId: String?,
    examId: String?,
): SummaryDestination =
    when (sourceKind) {
        "observation", "biomarker", "result" ->
            sourceId?.let { SummaryDestination.Biomarker(it) } ?: SummaryDestination.None
        "examination", "exam", "visit" ->
            sourceId?.let { SummaryDestination.Examination(it) } ?: SummaryDestination.None
        "document" -> examId?.let { SummaryDestination.Examination(it) } ?: SummaryDestination.None
        else -> SummaryDestination.None
    }

private fun SummaryRange.toText(): SummaryRangeText? {
    val lowText = low?.text()
    val highText = high?.text()
    return if (lowText == null && highText == null) null else SummaryRangeText(lowText, highText)
}

internal fun JsonPrimitive.text(): String? =
    content.trim().takeIf { it.isNotBlank() && it != "null" }
