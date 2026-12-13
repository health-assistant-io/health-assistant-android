package io.healthassistant.android.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.healthassistant.android.R
import io.healthassistant.android.data.GrantItem
import io.healthassistant.android.data.GrantsResult
import io.healthassistant.android.data.GrantsSource
import io.healthassistant.android.data.RevokeResult
import io.healthassistant.shared.data.ServerFeature
import io.healthassistant.shared.data.ServerFeatureCache
import io.healthassistant.shared.data.ServerFeatures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A surface the `GET /status` handshake reports off is hidden and never
 * requested; a surface it reports on appears normally.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FeatureSurfaceGatingTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        ServerFeatureCache.clear()
    }

    @After
    fun tearDown() {
        ServerFeatureCache.clear()
        Dispatchers.resetMain()
    }

    private fun records(showSummary: Boolean) {
        composeRule.setContent {
            RecordsScreen(
                showSummary = showSummary,
                summaryNoticeRes = if (showSummary) null else R.string.records_summary_off,
            )
        }
    }

    @Test
    fun `summary off hides the visit summary row and explains why`() {
        records(showSummary = false)

        composeRule.onNodeWithText("Visit summary").assertDoesNotExist()
        composeRule.onNodeWithText("Visit summaries are turned off on this server.").assertIsDisplayed()
    }

    @Test
    fun `summary on shows the visit summary row`() {
        records(showSummary = true)

        composeRule.onNodeWithText("Visit summary").assertIsDisplayed()
    }

    private class RecordingGrants : GrantsSource {
        var calls = 0

        override suspend fun list(): GrantsResult {
            calls++
            return GrantsResult.Loaded(listOf(GrantItem("g1", "Dr. Anna", "read", "active", null)))
        }

        override suspend fun revoke(grantId: String): RevokeResult = RevokeResult.Revoked
    }

    @Test
    fun `grants off resolves disabled without asking the server`() =
        runTest(dispatcher) {
            ServerFeatureCache.put(BASE_URL, "conn", ServerFeatures.fromEnvelope(emptyList()))
            val source = RecordingGrants()
            val vm = FamilyViewModel(grantsFor = { source }, featuresFor = { ServerFeatureCache.get(BASE_URL, it) })

            vm.loadAccess("conn")
            advanceUntilIdle()

            assertEquals(0, source.calls)
            assertEquals(AccessUiState.Disabled, vm.state.value.access)
        }

    @Test
    fun `an enabled grants surface still reads the route`() =
        runTest(dispatcher) {
            ServerFeatureCache.put(BASE_URL, "conn", ServerFeatures.fromEnvelope(listOf(ServerFeature.GRANTS.wireName)))
            val source = RecordingGrants()
            val vm = FamilyViewModel(grantsFor = { source }, featuresFor = { ServerFeatureCache.get(BASE_URL, it) })

            vm.loadAccess("conn")
            advanceUntilIdle()

            assertEquals(1, source.calls)
            assertTrue(vm.state.value.access is AccessUiState.Loaded)
        }

    private companion object {
        const val BASE_URL = "http://conn.local"
    }
}
