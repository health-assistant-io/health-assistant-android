package io.healthassistant.shared.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryUiStateTest {
    private val now = 1_000_000_000L

    private fun payload() =
        SummaryPayload(
            patient = SummaryPatient("Maria"),
            since = "2026-11-12",
            generatedAt = "2026-12-12T09:14:00Z",
            sections =
                listOf(
                    SummarySection(
                        "conditions",
                        listOf(
                            SummaryItem(
                                label = "Type 2 diabetes",
                                since = "2021-03-01",
                                source = SummarySource("condition", "c1", "2026-11-03"),
                            ),
                        ),
                    ),
                ),
        )

    @Test
    fun `loading renders the skeleton and no section empties`() {
        val state = SummaryStateMachine.reduce(SummaryStateInputs(loading = true, nowMs = now))

        assertEquals(SummaryUiState.Loading, state)
    }

    @Test
    fun `loaded carries the assembled content`() {
        val state =
            SummaryStateMachine.reduce(
                SummaryStateInputs(
                    result = SummaryGatewayResult.Content(payload()),
                    nowMs = now,
                    lastSyncAtMs = now - 60_000,
                ),
            )

        assertTrue(state is SummaryUiState.Loaded)
        val loaded = state as SummaryUiState.Loaded
        assertEquals("Maria", loaded.view.patientName)
        assertEquals(false, loaded.updated)
    }

    @Test
    fun `empty history is its own state, not an all-empty document`() {
        val state =
            SummaryStateMachine.reduce(
                SummaryStateInputs(result = SummaryGatewayResult.Content(SummaryPayload()), nowMs = now),
            )

        assertEquals(SummaryUiState.EmptyHistory, state)
    }

    @Test
    fun `unsent readings add the partial-sync banner`() {
        val state =
            SummaryStateMachine.reduce(
                SummaryStateInputs(
                    result = SummaryGatewayResult.Content(payload()),
                    outboxUnsent = 3,
                    nowMs = now,
                    lastSyncAtMs = now - 60_000,
                ),
            )

        assertEquals(3, (state as SummaryUiState.PartiallySynced).unsentCount)
        assertEquals("Maria", state.view.patientName)
    }

    @Test
    fun `a successful sync older than a day adds the stale line`() {
        val twoDays = 2L * 24 * 60 * 60 * 1000
        val state =
            SummaryStateMachine.reduce(
                SummaryStateInputs(
                    result = SummaryGatewayResult.Content(payload()),
                    nowMs = now,
                    lastSyncAtMs = now - twoDays,
                ),
            )

        assertTrue(state is SummaryUiState.Stale)
        assertEquals(now - twoDays, (state as SummaryUiState.Stale).lastSyncAtMs)
    }

    @Test
    fun `offline serves the local fallback and its saved time`() {
        val state =
            SummaryStateMachine.reduce(
                SummaryStateInputs(
                    online = false,
                    result = SummaryGatewayResult.Unavailable(),
                    localPayload = payload(),
                    localSavedAtMs = now - 7_200_000,
                    nowMs = now,
                ),
            )

        val offline = state as SummaryUiState.Offline
        assertEquals("Maria", offline.view?.patientName)
        assertEquals(now - 7_200_000, offline.savedAtMs)
    }

    @Test
    fun `back online keeps the current content until the user asks for the full summary`() {
        val view = assembleSummary(payload())
        val state = SummaryStateMachine.backOnline(view)

        assertEquals(SummaryUiState.BackOnline(view), state)
    }

    @Test
    fun `the flag-off server is explicit and never an empty document`() {
        val state =
            SummaryStateMachine.reduce(
                SummaryStateInputs(
                    result = SummaryGatewayResult.FeatureDisabled,
                    nowMs = now,
                ),
            )

        assertEquals(SummaryUiState.FlagOff, state)
    }

    @Test
    fun `a credential without clinical read is not an empty document`() {
        val state =
            SummaryStateMachine.reduce(
                SummaryStateInputs(
                    result = SummaryGatewayResult.NotPermitted,
                    nowMs = now,
                ),
            )

        assertEquals(SummaryUiState.NotPermitted, state)
    }

    @Test
    fun `a server error keeps the code but no patient data`() {
        val state =
            SummaryStateMachine.reduce(
                SummaryStateInputs(
                    result = SummaryGatewayResult.Unavailable("summary_failed"),
                    nowMs = now,
                ),
            )

        assertEquals("summary_failed", (state as SummaryUiState.Error).code)
    }

    @Test
    fun `an active patient change closes the old content`() {
        val state = SummaryStateMachine.rescope("Maria")

        assertEquals(SummaryUiState.Rescoped("Maria"), state)
    }

    @Test
    fun `a resume refetch that changed content shows the updated line`() {
        val state =
            SummaryStateMachine.reduce(
                SummaryStateInputs(
                    result = SummaryGatewayResult.Content(payload()),
                    updatedAtResume = true,
                    nowMs = now,
                    lastSyncAtMs = now - 60_000,
                ),
            )

        val loaded = state as SummaryUiState.Loaded
        assertTrue(loaded.updated)
        assertNull(loaded.view.patientName?.takeIf { it.isBlank() })
    }
}
