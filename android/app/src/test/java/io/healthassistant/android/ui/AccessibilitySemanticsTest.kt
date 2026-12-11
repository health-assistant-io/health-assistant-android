package io.healthassistant.android.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import io.healthassistant.bridge.ClinicalEvent
import io.healthassistant.bridge.Doctor
import io.healthassistant.bridge.Vaccine
import io.healthassistant.shared.data.DocumentSummary
import io.healthassistant.shared.data.ExaminationSummary
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * W3.6 accessibility gate: every icon-only action on a surface added by the
 * records wave carries a meaningful content description, and no clickable node
 * in the merged semantics tree is left unlabelled. Fixtures carry real rows so
 * the row-level actions (download/edit/remove/email/call) are scanned, not just
 * empty-state chrome.
 */
@RunWith(RobolectricTestRunner::class)
class AccessibilitySemanticsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun family_edit_icon_carries_a_label() {
        composeRule.setContent {
            FamilyScreen(
                connections =
                    listOf(
                        FamilyConnectionItem(
                            id = "conn-1",
                            displayName = "Maria",
                            relationship = null,
                            lastSyncedAtMs = null,
                            active = true,
                        ),
                    ),
                access = AccessUiState.Hidden,
                revokingId = null,
                revokeError = null,
                onSelect = {},
                onOpen = {},
                onAddPerson = {},
                onEditPerson = {},
                onInviteCaregiver = {},
                onRevoke = {},
                onRetryAccess = {},
                onDismissRevokeError = {},
            )
        }

        composeRule.onNodeWithContentDescription("Edit person").assertIsDisplayed()
        assertAllClickablesLabelled()
    }

    @Test
    fun documents_back_and_row_download_carry_labels() {
        composeRule.setContent {
            DocumentsScreen(
                state =
                    DocumentsUiState(
                        loaded = true,
                        visible =
                            listOf(
                                DocumentSummary(id = "doc-1", filename = "report.pdf", status = "processed"),
                            ),
                    ),
                onBack = {},
                onFilterChange = {},
                onOpenDocument = {},
                onDownloadDocument = {},
                onOpenExam = {},
                onUploadClick = {},
                onCancelUpload = {},
                onRetry = {},
            )
        }

        composeRule.onNodeWithContentDescription("Back").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Download").assertIsDisplayed()
        assertAllClickablesLabelled()
    }

    @Test
    fun search_back_and_clear_carry_labels() {
        composeRule.setContent {
            SearchScreen(state = SearchUiState(query = "abc"))
        }

        composeRule.onNodeWithContentDescription("Back").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Clear search").assertIsDisplayed()
        assertAllClickablesLabelled()
    }

    @Test
    fun timeline_refresh_action_carries_a_label() {
        composeRule.setContent {
            TimelineScreen(state = TimelineUiState(phase = TimelinePhase.EMPTY))
        }

        composeRule.onNodeWithContentDescription("Refresh").assertIsDisplayed()
        assertAllClickablesLabelled()
    }

    @Test
    fun examination_create_fab_and_row_edit_carry_labels() {
        composeRule.setContent {
            ExaminationsScreen(
                state =
                    RecordsUiState.Loaded(
                        exams =
                            listOf(
                                ExaminationSummary(id = "exam-1", examinationDate = "2026-01-02", extractionStatus = "completed"),
                            ),
                    ),
                onBack = {},
                onOpenExam = {},
                onCreateExam = { _, _ -> },
                onAddReading = { _, _ -> },
            )
        }

        composeRule.onNodeWithContentDescription("Create examination or reading").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Edit").assertIsDisplayed()
        assertAllClickablesLabelled()
    }

    @Test
    fun vaccine_row_actions_carry_labels() {
        composeRule.setContent {
            VaccinesScreen(
                state =
                    VaccinesUiState(
                        loading = false,
                        vaccines = listOf(Vaccine(id = "vax-1", status = "completed", administeredAt = "2026-01-02")),
                    ),
                onBack = {},
            )
        }

        composeRule.onNodeWithContentDescription("Add vaccine").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Edit").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Remove").assertIsDisplayed()
        assertAllClickablesLabelled()
    }

    @Test
    fun clinical_event_row_actions_carry_labels() {
        composeRule.setContent {
            ClinicalEventsScreen(
                state =
                    ClinicalEventsUiState(
                        loading = false,
                        events = listOf(ClinicalEvent(id = "evt-1", typeName = "Headache", status = "ACTIVE", onsetDate = "2026-01-01")),
                    ),
                onBack = {},
            )
        }

        composeRule.onNodeWithContentDescription("Add event").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Remove").assertIsDisplayed()
        assertAllClickablesLabelled()
    }

    @Test
    fun doctor_row_actions_carry_labels() {
        composeRule.setContent {
            DoctorsScreen(
                state =
                    DoctorsUiState(
                        loading = false,
                        doctors =
                            listOf(
                                Doctor(id = "doctor-1", name = "Dr. Test", email = "doctor@example.test", phone = "+300000000000"),
                            ),
                    ),
                onBack = {},
                onRetry = {},
            )
        }

        composeRule.onNodeWithContentDescription("Add doctor").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Email doctor").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Call doctor").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Edit").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Remove").assertIsDisplayed()
        assertAllClickablesLabelled()
    }

    private fun assertAllClickablesLabelled() {
        val unlabelled =
            composeRule
                .onAllNodes(hasClickAction())
                .fetchSemanticsNodes()
                .filterNot(::isTextInput)
                .filterNot { node ->
                    val text = node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.isNotBlank() } == true
                    val description =
                        node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.isNotBlank() } == true
                    text || description
                }
        assertTrue("unlabelled clickable nodes: ${unlabelled.map { it.config }}", unlabelled.isEmpty())
    }

    private fun isTextInput(node: androidx.compose.ui.semantics.SemanticsNode): Boolean = node.config.contains(SemanticsActions.SetText)
}
