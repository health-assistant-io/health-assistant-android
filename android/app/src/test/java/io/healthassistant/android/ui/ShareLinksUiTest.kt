package io.healthassistant.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.healthassistant.android.data.PendingShareRevoke
import io.healthassistant.android.data.ShareRevokeJournal
import io.healthassistant.shared.data.ShareCreateResult
import io.healthassistant.shared.data.ShareGateway
import io.healthassistant.shared.data.ShareLinkRow
import io.healthassistant.shared.data.ShareListResult
import io.healthassistant.shared.data.SharePasscodeLength
import io.healthassistant.shared.data.ShareRevokeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShareLinksUiTest {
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
    fun `all four statuses render with dates only`() {
        composeRule.setContent { Screen(ShareLinksUiState.Loaded(rows())) }

        composeRule.onNodeWithContentDescription("Active", substring = true).assertExists()
        composeRule.onNodeWithContentDescription("Expired", substring = true).assertExists()
        composeRule.onNodeWithContentDescription("Revoked", substring = true).assertExists()
        composeRule.onNodeWithContentDescription("Locked", substring = true).assertExists()
        composeRule.onNodeWithContentDescription("Locked after too many wrong codes", substring = true).assertExists()
    }

    @Test
    fun `a status row is one node that reads dates and status`() {
        composeRule.setContent { Screen(ShareLinksUiState.Loaded(rows().take(1))) }

        val node =
            composeRule
                .onNodeWithContentDescription("Created", substring = true)
                .fetchSemanticsNode()
        val description =
            node.config
                .getOrNull(SemanticsProperties.ContentDescription)
                ?.joinToString(" ")
                .orEmpty()

        assertTrue(description.contains("Created"))
        assertTrue(description.contains("Expires"))
        assertTrue(description.contains("Active"))
    }

    @Test
    fun `revoke asks for confirmation and calls back with the id`() {
        var revoked: String? = null
        composeRule.setContent {
            Screen(ShareLinksUiState.Loaded(rows().take(1)), onRevoke = { revoked = it })
        }

        composeRule.onNodeWithText("Revoke").performClick()
        composeRule.onNodeWithText("Revoke this link?").assertIsDisplayed()
        composeRule.onNodeWithText("The link stops working immediately.", substring = true).assertExists()
        composeRule.onNodeWithText("Revoke link").performClick()

        assertEquals("link-active", revoked)
    }

    @Test
    fun `a second revoke 404s and the revoked row stays revoked`() {
        val gateway = RevokingGateway()
        val viewModel = ShareLinksViewModel(gateway, { true }, MemoryJournal(), "conn")

        composeRule.setContent {
            val state by viewModel.state.collectAsState()
            Screen(state)
        }

        viewModel.revoke("link-active")
        composeRule.waitForIdle()
        viewModel.revoke("link-active")
        composeRule.waitForIdle()

        assertEquals(ShareRevokeResult.NotFound, gateway.lastResult)
        val state = viewModel.state.value
        assertTrue(state is ShareLinksUiState.Loaded)
        assertEquals("revoked", (state as ShareLinksUiState.Loaded).rows.first().status)
    }

    @Composable
    private fun Screen(
        state: ShareLinksUiState,
        onRevoke: (String) -> Unit = {},
    ) {
        ShareLinksScreen(
            state = state,
            patientName = "Maria",
            revokingId = null,
            onBack = {},
            onRefresh = {},
            onRevoke = onRevoke,
            onCreateNew = {},
        )
    }

    private fun rows(): List<ShareLinkRow> =
        listOf(
            row("link-active", "active", "2026-12-19T09:14:00Z"),
            row("link-expired", "expired", "2026-11-10T09:14:00Z"),
            row("link-revoked", "revoked", "2026-10-02T09:14:00Z"),
            row("link-locked", "locked", "2026-12-19T09:14:00Z"),
        )

    private fun row(
        id: String,
        status: String,
        expires: String,
    ): ShareLinkRow =
        ShareLinkRow(
            id = id,
            createdAt = "2026-12-12T09:14:00Z",
            expiresAt = expires,
            status = status,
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

        override fun pending(): Set<PendingShareRevoke> = ids.map { PendingShareRevoke("conn", it) }.toSet()
    }

    private class RevokingGateway : ShareGateway {
        var calls = 0
        var lastResult: ShareRevokeResult? = null

        override suspend fun create(
            expiryDays: Int,
            passcodeLength: SharePasscodeLength,
            since: String?,
            locale: String?,
        ): ShareCreateResult = ShareCreateResult.Unavailable()

        override suspend fun list(): ShareListResult =
            ShareListResult.Rows(
                listOf(
                    ShareLinkRow(
                        id = "link-active",
                        createdAt = "2026-12-12T09:14:00Z",
                        expiresAt = "2026-12-19T09:14:00Z",
                        status = "active",
                    ),
                ),
            )

        override suspend fun revoke(id: String): ShareRevokeResult {
            calls += 1
            lastResult =
                if (calls == 1) {
                    ShareRevokeResult.Revoked
                } else {
                    ShareRevokeResult.NotFound
                }
            return lastResult!!
        }
    }
}
