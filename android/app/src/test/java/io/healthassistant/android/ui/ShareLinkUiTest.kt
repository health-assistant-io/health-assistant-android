package io.healthassistant.android.ui

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.healthassistant.android.data.ShareRevokeJournal
import io.healthassistant.shared.data.ShareCreateResult
import io.healthassistant.shared.data.ShareGateway
import io.healthassistant.shared.data.ShareLinkCreated
import io.healthassistant.shared.data.ShareListResult
import io.healthassistant.shared.data.SharePasscodeLength
import io.healthassistant.shared.data.ShareRevokeResult
import io.healthassistant.shared.data.SummaryRow
import io.healthassistant.shared.data.SummarySectionKind
import io.healthassistant.shared.data.SummarySectionView
import io.healthassistant.shared.data.SummaryStatus
import io.healthassistant.shared.data.SummaryView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ShareLinkUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `preview renders the same payload as the summary and nothing else`() {
        composeRule.setContent { Flow(ShareFlowUiState(open = true, view = view())) }

        composeRule.onNodeWithText("Preview — the sections below are what the link shows.").assertIsDisplayed()
        composeRule.onNodeWithText("In English, the language of this app.").assertIsDisplayed()
        composeRule.onNodeWithText("Visit summary").assertIsDisplayed()
        composeRule.onNodeWithText("For Maria").assertIsDisplayed()
        composeRule.onNodeWithText("HbA1c").assertIsDisplayed()
        composeRule.onNodeWithText("7.2 %").assertIsDisplayed()
        composeRule.onNodeWithText("Metformin").assertIsDisplayed()
        composeRule.onNodeWithText("No allergies recorded.").assertIsDisplayed()
        composeRule.onNodeWithText("Shared from Health Assistant. Not medical advice.").assertIsDisplayed()
    }

    @Test
    fun `created confirmation shows the server anchor and language`() {
        composeRule.setContent {
            Flow(
                ShareFlowUiState(
                    open = true,
                    view = view(),
                    step = ShareStep.CREATED,
                    created = created(since = "2026-11-12", locale = "el"),
                ),
            )
        }

        composeRule.onNodeWithText("Covers changes since", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("The link is in Greek.").assertIsDisplayed()
    }

    @Test
    fun `expiry defaults to 7 days and offers 14 and 30 with concrete dates`() {
        composeRule.setContent { Flow(ShareFlowUiState(open = true, view = view(), step = ShareStep.EXPIRY)) }

        composeRule.onAllNodes(isSelectable())[0].assertIsSelected()
        composeRule.onNodeWithText("7 days").assertIsDisplayed()
        composeRule.onNodeWithText("14 days").assertIsDisplayed()
        composeRule.onNodeWithText("30 days (maximum)").assertIsDisplayed()
        composeRule.onAllNodesWithText("Works until", substring = true)[0].assertExists()
    }

    @Test
    fun `passcode is on, six digits, grouped, and read digit by digit`() {
        composeRule.setContent { Flow(ShareFlowUiState(open = true, view = view(), step = ShareStep.PASSCODE, created = created())) }

        composeRule.onNodeWithText("Your doctor needs this 6-digit code to open the link. We show it once.").assertIsDisplayed()

        val code =
            composeRule
                .onNodeWithContentDescription("Code: 4 8 2 9 1 3")
                .assertIsDisplayed()
                .fetchSemanticsNode()
        assertEquals("Code: 4 8 2 9 1 3", code.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "))
    }

    @Test
    fun `the lockout numbers come from the server answer`() {
        composeRule.setContent {
            Flow(
                ShareFlowUiState(
                    open = true,
                    view = view(),
                    step = ShareStep.PASSCODE,
                    created = created(maxAttempts = 10, lockoutMinutes = 15),
                ),
            )
        }

        composeRule.onNodeWithText("After 10 wrong codes the link locks for 15 minutes.").assertIsDisplayed()
    }

    @Test
    fun `the share link intent carries the URL and no code`() {
        val url = "https://health.example/s/7Qm2x"
        val link = ShareIntents.link(url)
        assertEquals(Intent.ACTION_SEND, link.action)
        assertEquals(url, link.getStringExtra(Intent.EXTRA_TEXT))
        assertFalse(link.getStringExtra(Intent.EXTRA_TEXT).orEmpty().contains("482913"))
        assertFalse(link.hasExtra(Intent.EXTRA_SUBJECT))

        val code = ShareIntents.code("482913")
        assertEquals("482913", code.getStringExtra(Intent.EXTRA_TEXT))
        assertFalse(code.getStringExtra(Intent.EXTRA_TEXT).orEmpty().contains(url))
    }

    @Test
    fun `leaving the passcode step asks for confirmation`() {
        val viewModel = ShareFlowViewModel(FakeGateway(), MemoryJournal(), "conn", "en", { true })
        viewModel.start(view())
        viewModel.continueFromPreview()
        viewModel.continueFromExpiry()

        composeRule.setContent {
            val state by viewModel.state.collectAsState()
            ShareFlowScreen(
                state = state,
                onBack = viewModel::back,
                onContinuePreview = viewModel::continueFromPreview,
                onSelectExpiry = viewModel::selectExpiry,
                onContinueExpiry = viewModel::continueFromExpiry,
                onSelectPasscodeLength = viewModel::selectPasscodeLength,
                onCreateLink = viewModel::createLink,
                onCopyCode = {},
                onShareCode = {},
                onCopyLink = {},
                onShareLink = {},
                onManageLinks = {},
                onDone = {},
                onRetry = viewModel::retry,
                onLeave = viewModel::confirmLeave,
                onCancelLeave = viewModel::cancelLeave,
            )
        }

        composeRule.onNodeWithText("Back").performClick()
        composeRule.onNodeWithText("Leave without copying the code?").assertIsDisplayed()
    }

    @Test
    fun `the share code is never written to a log`() {
        val dir = File("src/main/java/io/healthassistant/android/ui")
        val shareFiles =
            listOf(
                "ShareFlowScreens.kt",
                "ShareFlowRoute.kt",
                "ShareFlowViewModel.kt",
                "ShareLinksScreen.kt",
                "ShareLinksViewModel.kt",
                "ShareLinksRoute.kt",
                "ShareIntents.kt",
            )
        shareFiles.forEach { name ->
            val text = File(dir, name).readText()
            assertFalse("$name must not log", Regex("""Log\.[dviwe]\(""").containsMatchIn(text))
        }
    }

    @Composable
    private fun Flow(state: ShareFlowUiState) {
        ShareFlowScreen(
            state = state,
            onBack = {},
            onContinuePreview = {},
            onSelectExpiry = {},
            onContinueExpiry = {},
            onSelectPasscodeLength = {},
            onCreateLink = {},
            onCopyCode = {},
            onShareCode = {},
            onCopyLink = {},
            onShareLink = {},
            onManageLinks = {},
            onDone = {},
            onRetry = {},
            onLeave = {},
            onCancelLeave = {},
        )
    }

    private fun created(
        maxAttempts: Int? = 6,
        lockoutMinutes: Int? = 15,
        since: String? = "2026-11-12",
        locale: String? = "en",
    ): ShareLinkCreated =
        ShareLinkCreated(
            id = "link-1",
            createdAt = "2026-12-12T09:14:00Z",
            expiresAt = "2026-12-19T09:14:00Z",
            status = "active",
            maxAttempts = maxAttempts,
            lockoutMinutes = lockoutMinutes,
            url = "https://health.example/s/7Qm2x",
            passcode = "482913",
            since = since,
            locale = locale,
        )

    private fun view(): SummaryView =
        SummaryView(
            patientName = "Maria",
            since = "2026-11-12",
            madeAt = "2026-12-12T09:14:00Z",
            sections =
                listOf(
                    SummarySectionView(
                        kind = SummarySectionKind.CHANGES,
                        rows =
                            listOf(
                                SummaryRow(
                                    label = "HbA1c",
                                    value = "7.2",
                                    unit = "%",
                                    status = SummaryStatus.HIGH,
                                    date = "2026-11-03",
                                    verb = "new_result",
                                    sourceKind = "observation",
                                    sourceId = "o1",
                                    sourceDate = "2026-11-03",
                                    canOpenSheet = true,
                                ),
                            ),
                    ),
                    SummarySectionView(
                        kind = SummarySectionKind.MEDICATIONS,
                        rows =
                            listOf(
                                SummaryRow(
                                    label = "Metformin",
                                    dose = "500 mg",
                                    frequency = "twice a day",
                                    sourceKind = "medication",
                                    sourceId = "m1",
                                    canOpenSheet = true,
                                ),
                            ),
                    ),
                    SummarySectionView(kind = SummarySectionKind.ALLERGIES, rows = emptyList()),
                ),
        )

    private class MemoryJournal : ShareRevokeJournal {
        val ids = mutableSetOf<String>()

        override fun record(
            connectionId: String,
            linkId: String,
        ) {
            ids += linkId
        }

        override fun clear(
            connectionId: String,
            linkId: String,
        ) {
            ids -= linkId
        }

        override fun pending(): Set<io.healthassistant.android.data.PendingShareRevoke> =
            ids
                .map {
                    io.healthassistant.android.data
                        .PendingShareRevoke("conn", it)
                }.toSet()
    }

    private class FakeGateway : ShareGateway {
        override suspend fun create(
            expiryDays: Int,
            passcodeLength: SharePasscodeLength,
            since: String?,
            locale: String?,
        ): ShareCreateResult =
            ShareCreateResult.Created(
                ShareLinkCreated(
                    id = "link-1",
                    createdAt = "2026-12-12T09:14:00Z",
                    expiresAt = "2026-12-19T09:14:00Z",
                    status = "active",
                    maxAttempts = 10,
                    lockoutMinutes = 15,
                    url = "https://health.example/s/7Qm2x",
                    passcode = "482913",
                ),
            )

        override suspend fun list(): ShareListResult = ShareListResult.Rows(emptyList())

        override suspend fun revoke(id: String): ShareRevokeResult = ShareRevokeResult.Revoked
    }
}
