package io.healthassistant.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.healthassistant.android.data.GrantsResult
import io.healthassistant.android.data.GrantsSource
import io.healthassistant.android.data.RevokeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Family surface gate. The saved-connection list is built from the local
 * credential list (no server round-trip): two people render, the active one is
 * marked, and switching marks the new active person. The scoping test proves
 * the next owner-side read is built for the switched-to connection.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FamilyScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun people() =
        listOf(
            FamilyConnectionItem(
                id = "a",
                displayName = "Maria",
                relationship = "Mother",
                lastSyncedAtMs = null,
                active = true,
            ),
            FamilyConnectionItem(
                id = "b",
                displayName = "Nikos",
                relationship = "Partner",
                lastSyncedAtMs = System.currentTimeMillis(),
                active = false,
            ),
        )

    private fun show(
        connections: List<FamilyConnectionItem> = people(),
        onSelect: (String) -> Unit = {},
        onOpen: (String) -> Unit = {},
        onAddPerson: () -> Unit = {},
        onInvite: () -> Unit = {},
    ) {
        composeRule.setContent {
            FamilyScreen(
                connections = connections,
                access = AccessUiState.Hidden,
                revokingId = null,
                revokeError = null,
                onSelect = onSelect,
                onOpen = onOpen,
                onAddPerson = onAddPerson,
                onEditPerson = {},
                onInviteCaregiver = onInvite,
                onRevoke = {},
                onRetryAccess = {},
                onDismissRevokeError = {},
            )
        }
    }

    @Test
    fun two_connections_render_with_relationship_and_sync_state() {
        show()

        composeRule.onNodeWithText("Maria").assertIsDisplayed()
        composeRule.onNodeWithText("Mother").assertIsDisplayed()
        composeRule.onNodeWithText("Nikos").assertIsDisplayed()
        composeRule.onNodeWithText("Partner").assertIsDisplayed()
        composeRule.onAllNodesWithText("Not synced yet").assertCountEquals(1)
        composeRule.onAllNodesWithText("Last sync", substring = true).assertCountEquals(1)
    }

    @Test
    fun the_active_connection_is_marked() {
        show()

        composeRule.onNodeWithTag("family_active_a", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("family_active_b", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun switching_marks_the_new_active_connection() {
        var connections by mutableStateOf(people())
        composeRule.setContent {
            FamilyScreen(
                connections = connections,
                access = AccessUiState.Hidden,
                revokingId = null,
                revokeError = null,
                onSelect = { id ->
                    connections = connections.map { it.copy(active = it.id == id) }
                },
                onOpen = {},
                onAddPerson = {},
                onEditPerson = {},
                onInviteCaregiver = {},
                onRevoke = {},
                onRetryAccess = {},
                onDismissRevokeError = {},
            )
        }

        composeRule.onNodeWithText("Nikos").performClick()

        composeRule.onNodeWithTag("family_active_b", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("family_active_a", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun opening_and_adding_people_fire_their_intents() {
        var opened: String? = null
        var added = 0
        show(onOpen = { opened = it }, onAddPerson = { added++ })

        composeRule.onAllNodesWithText("Open").onFirst().performClick()
        composeRule.onNodeWithText("Add person").performClick()

        assertEquals("a", opened)
        assertEquals(1, added)
    }

    @Test
    fun switching_the_list_makes_no_server_call_and_the_next_access_read_is_scoped() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val requested = mutableListOf<String>()
                val vm =
                    FamilyViewModel { id ->
                        requested += id
                        FakeGrantsSource(GrantsResult.Loaded(emptyList()))
                    }
                // Building/selecting the list alone never calls the grants surface.
                assertTrue(requested.isEmpty())

                vm.loadAccess("a")
                advanceUntilIdle()
                vm.loadAccess("b")
                advanceUntilIdle()

                assertEquals(listOf("a", "b"), requested)
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}

private class FakeGrantsSource(
    private val listResult: GrantsResult,
    private val revokeResult: RevokeResult = RevokeResult.Revoked,
) : GrantsSource {
    override suspend fun list(): GrantsResult = listResult

    override suspend fun revoke(grantId: String): RevokeResult = revokeResult
}
