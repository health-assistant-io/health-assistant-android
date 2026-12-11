package io.healthassistant.android.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * W3.6 accessibility gate: every icon-only action on a surface added by the
 * records wave carries a meaningful content description, and no clickable node
 * in the merged semantics tree is left unlabelled. The descriptions assert the
 * resource string, never a raw id or a filename.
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
    fun documents_back_action_carries_a_label() {
        composeRule.setContent {
            DocumentsScreen(
                state = DocumentsUiState(loaded = true),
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
    fun timeline_filters_are_labelled() {
        composeRule.setContent {
            TimelineScreen(state = TimelineUiState(phase = TimelinePhase.EMPTY))
        }

        assertAllClickablesLabelled()
    }

    @Test
    fun examination_create_fab_carries_a_label() {
        composeRule.setContent {
            ExaminationsScreen(
                state = RecordsUiState.Loaded(exams = emptyList()),
                onBack = {},
                onOpenExam = {},
                onCreateExam = { _, _ -> },
                onAddReading = { _, _ -> },
            )
        }

        composeRule.onNodeWithContentDescription("Create").assertIsDisplayed()
        assertAllClickablesLabelled()
    }

    @Test
    fun vaccine_add_fab_carries_a_label() {
        composeRule.setContent {
            VaccinesScreen(state = VaccinesUiState(loading = false), onBack = {})
        }

        composeRule.onNodeWithContentDescription("Add vaccine").assertIsDisplayed()
        assertAllClickablesLabelled()
    }

    @Test
    fun clinical_event_add_fab_carries_a_label() {
        composeRule.setContent {
            ClinicalEventsScreen(state = ClinicalEventsUiState(loading = false), onBack = {})
        }

        composeRule.onNodeWithContentDescription("Add event").assertIsDisplayed()
        assertAllClickablesLabelled()
    }

    @Test
    fun doctor_add_fab_carries_a_label() {
        composeRule.setContent {
            DoctorsScreen(
                state = DoctorsUiState(loading = false, doctors = emptyList()),
                onBack = {},
                onRetry = {},
            )
        }

        composeRule.onNodeWithContentDescription("Add doctor").assertIsDisplayed()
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
