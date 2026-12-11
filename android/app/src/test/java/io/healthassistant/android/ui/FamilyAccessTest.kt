package io.healthassistant.android.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.healthassistant.android.data.GrantItem
import io.healthassistant.android.data.GrantsResult
import io.healthassistant.android.data.GrantsSource
import io.healthassistant.android.data.RevokeResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Owner-side "People with access" gate: the outbound grant list is
 * patient-scoped, the revoke confirmation calls the route, a 403 is surfaced
 * and never silently applied, and a feature-off bridge hides the list in
 * favour of the web access page. Caregiver acceptance/read is not on the phone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FamilyAccessTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun grant() =
        GrantItem(
            id = "g1",
            name = "Dr. Anna",
            scope = "read",
            status = "active",
            expiresAt = "2026-12-31",
        )

    private fun show(
        access: AccessUiState,
        revokeError: RevokeError? = null,
        onInvite: () -> Unit = {},
        onRevoke: (GrantItem) -> Unit = {},
        onRetry: () -> Unit = {},
    ) {
        composeRule.setContent {
            FamilyScreen(
                connections =
                    listOf(
                        FamilyConnectionItem(
                            id = "a",
                            displayName = "Maria",
                            relationship = "Mother",
                            lastSyncedAtMs = null,
                            active = true,
                        ),
                    ),
                access = access,
                revokingId = null,
                revokeError = revokeError,
                onSelect = {},
                onOpen = {},
                onAddPerson = {},
                onEditPerson = {},
                onInviteCaregiver = onInvite,
                onRevoke = onRevoke,
                onRetryAccess = onRetry,
                onDismissRevokeError = {},
            )
        }
    }

    @Test
    fun grant_list_renders_name_scope_status_and_expiry() {
        show(AccessUiState.Loaded(listOf(grant())))

        composeRule.onNodeWithText("Dr. Anna").assertIsDisplayed()
        composeRule.onNodeWithText("Access: Read only").assertIsDisplayed()
        composeRule.onNodeWithText("Status: Active").assertIsDisplayed()
        composeRule.onNodeWithText("Expires 2026-12-31").assertIsDisplayed()
    }

    @Test
    fun revoke_confirmation_calls_the_route() {
        var revoked: String? = null
        show(AccessUiState.Loaded(listOf(grant())), onRevoke = { revoked = it.id })

        composeRule.onNodeWithText("Revoke").performClick()
        composeRule.onNodeWithText("Revoke access?").assertIsDisplayed()
        composeRule.onNodeWithText("Revoke access").performClick()

        assertEquals("g1", revoked)
    }

    @Test
    fun flag_off_hides_the_list_and_points_to_the_web_app() {
        var invited = 0
        show(AccessUiState.Disabled, onInvite = { invited++ })

        composeRule.onNodeWithText("Access is managed in the web app.").assertIsDisplayed()
        composeRule.onNodeWithText("Dr. Anna").assertDoesNotExist()
        composeRule.onNodeWithText("Manage access on the web").performClick()

        assertEquals(1, invited)
    }

    @Test
    fun forbidden_revoke_is_surfaced_and_the_grant_remains() {
        show(AccessUiState.Loaded(listOf(grant())), revokeError = RevokeError.FORBIDDEN)

        composeRule.onNodeWithText("You do not have permission to revoke this access.").assertIsDisplayed()
        composeRule.onNodeWithText("Dr. Anna").assertIsDisplayed()
    }

    @Test
    fun invite_caregiver_opens_the_web_access_page() {
        var invited = 0
        show(AccessUiState.Loaded(emptyList()), onInvite = { invited++ })

        composeRule.onNodeWithText("Invite caregiver").performClick()

        assertEquals(1, invited)
    }

    @Test
    fun revoke_forbidden_keeps_the_grant_and_sets_the_error() {
        val source =
            FakeSource(
                list = GrantsResult.Loaded(listOf(grant())),
                revoke = RevokeResult.Failed(forbidden = true),
            )
        withMain {
            val vm = FamilyViewModel { source }
            vm.loadAccess("a")
            advanceUntilIdle()
            vm.revoke("a", "g1")
            advanceUntilIdle()

            assertEquals(RevokeError.FORBIDDEN, vm.state.value.revokeError)
            val access = vm.state.value.access as AccessUiState.Loaded
            assertTrue(access.grants.any { it.id == "g1" })
        }
    }

    @Test
    fun revoke_success_removes_the_grant() {
        val source =
            FakeSource(
                list = GrantsResult.Loaded(listOf(grant())),
                revoke = RevokeResult.Revoked,
            )
        withMain {
            val vm = FamilyViewModel { source }
            vm.loadAccess("a")
            advanceUntilIdle()
            vm.revoke("a", "g1")
            advanceUntilIdle()

            val access = vm.state.value.access as AccessUiState.Loaded
            assertFalse(access.grants.any { it.id == "g1" })
        }
    }

    @Test
    fun feature_off_maps_to_the_disabled_state() {
        val source = FakeSource(list = GrantsResult.FeatureDisabled)
        withMain {
            val vm = FamilyViewModel { source }
            vm.loadAccess("a")
            advanceUntilIdle()

            assertEquals(AccessUiState.Disabled, vm.state.value.access)
        }
    }

    @Test
    fun revoke_is_scoped_to_the_connection_id_passed_in() {
        val requested = mutableListOf<String>()
        val source = FakeSource(list = GrantsResult.Loaded(listOf(grant())))
        withMain {
            val vm =
                FamilyViewModel { id ->
                    requested += id
                    source
                }
            vm.loadAccess("b")
            advanceUntilIdle()
            vm.revoke("b", "g1")
            advanceUntilIdle()

            assertEquals(listOf("b", "b"), requested)
        }
    }

    @Test
    fun a_slow_response_for_the_previous_connection_is_discarded_after_a_switch() {
        val aResult = CompletableDeferred<GrantsResult>()
        val bResult = CompletableDeferred<GrantsResult>()
        val sources =
            mapOf(
                "a" to DeferredListSource(aResult),
                "b" to DeferredListSource(bResult),
            )
        withMain {
            val vm = FamilyViewModel { id -> sources[id] }
            vm.loadAccess("a")
            advanceUntilIdle()
            vm.loadAccess("b")
            advanceUntilIdle()

            bResult.complete(GrantsResult.Loaded(listOf(grant())))
            advanceUntilIdle()
            assertEquals("b", vm.state.value.connectionId)
            assertTrue((vm.state.value.access as AccessUiState.Loaded).grants.any { it.id == "g1" })

            aResult.complete(GrantsResult.Loaded(listOf(GrantItem("gA", "A only", "read", "active", null))))
            advanceUntilIdle()

            assertEquals("b", vm.state.value.connectionId)
            val access = vm.state.value.access as AccessUiState.Loaded
            assertTrue(access.grants.any { it.id == "g1" })
            assertFalse(access.grants.any { it.id == "gA" })
        }
    }

    @Test
    fun a_revoke_result_for_the_previous_connection_is_dropped_after_a_switch() {
        val revokeResult = CompletableDeferred<RevokeResult>()
        val bSource = DeferredRevokeSource(GrantsResult.Loaded(listOf(grant())), revokeResult)
        val aSource = FakeSource(list = GrantsResult.Loaded(listOf(GrantItem("gA", "A only", "read", "active", null))))
        withMain {
            val vm =
                FamilyViewModel { id ->
                    if (id == "b") bSource else aSource
                }
            vm.loadAccess("b")
            advanceUntilIdle()
            vm.revoke("b", "g1")
            advanceUntilIdle()

            vm.loadAccess("a")
            advanceUntilIdle()

            revokeResult.complete(RevokeResult.Failed(forbidden = true))
            advanceUntilIdle()

            assertEquals("a", vm.state.value.connectionId)
            assertEquals(null, vm.state.value.revokeError)
            assertTrue((vm.state.value.access as AccessUiState.Loaded).grants.any { it.id == "gA" })
        }
    }

    private val dispatcher = StandardTestDispatcher()

    private fun withMain(block: suspend kotlinx.coroutines.test.TestScope.() -> Unit) {
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) { block() }
        } finally {
            Dispatchers.resetMain()
        }
    }
}

private class FakeSource(
    private val list: GrantsResult,
    private val revoke: RevokeResult = RevokeResult.Revoked,
) : GrantsSource {
    override suspend fun list(): GrantsResult = list

    override suspend fun revoke(grantId: String): RevokeResult = revoke
}

/** A list read that ignores cancellation until the test releases it, so the
 *  deferred stale response really arrives after the switch. */
private class DeferredListSource(
    private val result: CompletableDeferred<GrantsResult>,
) : GrantsSource {
    override suspend fun list(): GrantsResult = withContext(NonCancellable) { result.await() }

    override suspend fun revoke(grantId: String): RevokeResult = RevokeResult.Revoked
}

private class DeferredRevokeSource(
    private val listResult: GrantsResult,
    private val revokeResult: CompletableDeferred<RevokeResult>,
) : GrantsSource {
    override suspend fun list(): GrantsResult = listResult

    override suspend fun revoke(grantId: String): RevokeResult = withContext(NonCancellable) { revokeResult.await() }
}
