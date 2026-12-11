package io.healthassistant.shared.data

import kotlin.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentHubFilterTest {
    private val now = Instant.parse("2026-12-11T12:00:00Z").toEpochMilliseconds()

    private val noExam =
        DocumentSummary(
            id = "d-nohub",
            filename = "Letter 2026.pdf",
            status = "processed",
            createdAt = "2026-12-01T09:00:00Z",
            contentType = "application/pdf",
            fileSize = 1024,
        )
    private val image =
        DocumentSummary(
            id = "d-image",
            filename = "scan.png",
            status = "processing",
            createdAt = "2026-10-01T09:00:00Z",
            contentType = "image/png",
            examinationId = "exam-1",
        )
    private val old =
        DocumentSummary(
            id = "d-old",
            filename = "old-lab.pdf",
            status = "pending",
            createdAt = "2024-01-01T09:00:00Z",
            contentType = "application/pdf",
        )
    private val unknownStatus =
        DocumentSummary(
            id = "d-unknown",
            filename = "unlabeled.bin",
            status = null,
            createdAt = null,
        )

    private val all = listOf(old, image, noExam, unknownStatus)

    @Test
    fun `a document with no examination is part of the hub`() {
        val visible = all.filterDocuments(DocumentHubFilter(), now)
        assertTrue(visible.any { it.id == "d-nohub" })
    }

    @Test
    fun `filename search is case-insensitive and keeps no-exam rows`() {
        val visible = all.filterDocuments(DocumentHubFilter(query = "LETTER"), now)
        assertEquals(listOf("d-nohub"), visible.map { it.id })
    }

    @Test
    fun `type filter separates pdf image and other`() {
        assertEquals(
            listOf("d-nohub", "d-old"),
            all.filterDocuments(DocumentHubFilter(type = DocumentTypeFilter.PDF), now).map { it.id },
        )
        assertEquals(
            listOf("d-image"),
            all.filterDocuments(DocumentHubFilter(type = DocumentTypeFilter.IMAGE), now).map { it.id },
        )
        assertEquals(
            listOf("d-unknown"),
            all.filterDocuments(DocumentHubFilter(type = DocumentTypeFilter.OTHER), now).map { it.id },
        )
    }

    @Test
    fun `ocr filter normalizes progress statuses`() {
        assertEquals(
            listOf("d-image"),
            all.filterDocuments(DocumentHubFilter(ocr = DocumentOcrFilter.PROCESSING), now).map { it.id },
        )
        assertEquals(
            listOf("d-old"),
            all.filterDocuments(DocumentHubFilter(ocr = DocumentOcrFilter.PENDING), now).map { it.id },
        )
    }

    @Test
    fun `date filter drops documents older than the window`() {
        val last30 = all.filterDocuments(DocumentHubFilter(date = DocumentDateFilter.LAST_30_DAYS), now)
        assertEquals(listOf("d-nohub"), last30.map { it.id })

        val last90 = all.filterDocuments(DocumentHubFilter(date = DocumentDateFilter.LAST_90_DAYS), now)
        assertEquals(listOf("d-nohub", "d-image"), last90.map { it.id })

        val lastYear = all.filterDocuments(DocumentHubFilter(date = DocumentDateFilter.LAST_YEAR), now)
        assertEquals(listOf("d-nohub", "d-image"), lastYear.map { it.id })
    }

    @Test
    fun `newest document sorts first`() {
        val visible = all.filterDocuments(DocumentHubFilter(), now)
        assertEquals(listOf("d-nohub", "d-image", "d-old", "d-unknown"), visible.map { it.id })
    }
}
