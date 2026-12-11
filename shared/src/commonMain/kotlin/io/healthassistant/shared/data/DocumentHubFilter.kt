package io.healthassistant.shared.data

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Document kind filter for the patient-wide hub. */
enum class DocumentTypeFilter { ALL, PDF, IMAGE, OTHER }

/** OCR/extraction state filter. */
enum class DocumentOcrFilter { ALL, PENDING, PROCESSING, PROCESSED, FAILED }

/** Bounded date ranges (the created-at date), newest first. */
enum class DocumentDateFilter { ALL, LAST_30_DAYS, LAST_90_DAYS, LAST_YEAR }

data class DocumentHubFilter(
    val query: String = "",
    val type: DocumentTypeFilter = DocumentTypeFilter.ALL,
    val date: DocumentDateFilter = DocumentDateFilter.ALL,
    val ocr: DocumentOcrFilter = DocumentOcrFilter.ALL,
)

/** The normalized extraction state shown as a chip. */
enum class DocumentOcrState { PENDING, PROCESSING, PROCESSED, FAILED, UNKNOWN }

fun DocumentSummary.ocrState(): DocumentOcrState =
    when (status?.trim()?.lowercase()) {
        "pending", "queued" -> DocumentOcrState.PENDING
        "processing", "aggregating", "analyzing_text", "defining_ontology", "persisting_results" -> DocumentOcrState.PROCESSING
        "processed", "completed", "done", "success" -> DocumentOcrState.PROCESSED
        "failed", "error" -> DocumentOcrState.FAILED
        else -> DocumentOcrState.UNKNOWN
    }

/**
 * Filter the patient-wide document list by filename search, kind, creation
 * date and OCR state. [nowEpochMs] anchors the relative date ranges; an
 * unparseable/missing created-at is kept only when no date range is selected.
 */
fun List<DocumentSummary>.filterDocuments(
    filter: DocumentHubFilter,
    nowEpochMs: Long,
): List<DocumentSummary> {
    val query = filter.query.trim().lowercase()
    val cutoff = filter.date.cutoffDate(nowEpochMs)
    return asSequence()
        .filter { doc ->
            query.isEmpty() || doc.filename?.lowercase()?.contains(query) == true
        }.filter { doc ->
            when (filter.type) {
                DocumentTypeFilter.ALL -> true
                DocumentTypeFilter.PDF -> doc.isPdf
                DocumentTypeFilter.IMAGE -> doc.isImage
                DocumentTypeFilter.OTHER -> !doc.isPdf && !doc.isImage
            }
        }.filter { doc ->
            filter.ocr == DocumentOcrFilter.ALL || doc.ocrState() == filter.ocr.state
        }.filter { doc ->
            cutoff == null || doc.createdDate()?.let { it >= cutoff } == true
        }.sortedWith(compareByDescending<DocumentSummary> { it.createdAt ?: "" }.thenBy { it.filename ?: "" })
        .toList()
}

private fun DocumentDateFilter.cutoffDate(nowEpochMs: Long): String? {
    val days =
        when (this) {
            DocumentDateFilter.ALL -> return null
            DocumentDateFilter.LAST_30_DAYS -> 30
            DocumentDateFilter.LAST_90_DAYS -> 90
            DocumentDateFilter.LAST_YEAR -> 365
        }
    return Instant
        .fromEpochMilliseconds(nowEpochMs)
        .toLocalDateTime(TimeZone.UTC)
        .date
        .minus(days, DateTimeUnit.DAY)
        .toString()
}

private fun DocumentSummary.createdDate(): String? = createdAt?.take(10)?.takeIf { it.length == 10 }

private val DocumentOcrFilter.state: DocumentOcrState
    get() =
        when (this) {
            DocumentOcrFilter.ALL -> DocumentOcrState.UNKNOWN
            DocumentOcrFilter.PENDING -> DocumentOcrState.PENDING
            DocumentOcrFilter.PROCESSING -> DocumentOcrState.PROCESSING
            DocumentOcrFilter.PROCESSED -> DocumentOcrState.PROCESSED
            DocumentOcrFilter.FAILED -> DocumentOcrState.FAILED
        }
