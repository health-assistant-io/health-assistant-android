package io.healthassistant.android.ui

import io.healthassistant.android.data.PreferencesShareRevokeJournal
import io.healthassistant.android.data.ShareRevokeJournal
import io.healthassistant.android.data.sweepPendingShareRevokes
import io.healthassistant.shared.data.ShareCreateResult
import io.healthassistant.shared.data.ShareGateway
import io.healthassistant.shared.data.ShareLinkCreated
import io.healthassistant.shared.data.ShareLinkRow
import io.healthassistant.shared.data.ShareLinkStatus
import io.healthassistant.shared.data.ShareListResult
import io.healthassistant.shared.data.SharePasscodeLength
import io.healthassistant.shared.data.ShareRevokeResult
import io.healthassistant.shared.data.SummaryView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ShareRevokeSweepTest {
    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `abandoning the passcode step revokes the link and the list has no active row`() {
        val gateway = FakeGateway()
        val journal = MemoryJournal()
        val flow = ShareFlowViewModel(gateway, journal)
        flow.start(SummaryView(patientName = "Maria"))
        flow.continueFromPreview()
        flow.continueFromExpiry()

        assertEquals(1, journal.pending().size)
        flow.confirmLeave()

        assertEquals("revoked", gateway.statuses.values.single())
        assertTrue(journal.pending().isEmpty())

        val list = ShareLinksViewModel(gateway, { true }, journal)
        val state = list.state.value
        assertTrue(state is ShareLinksUiState.Loaded)
        assertFalse(
            (state as ShareLinksUiState.Loaded).rows.any { it.statusWord == ShareLinkStatus.ACTIVE },
        )
    }

    @Test
    fun `an offline abandon stays pending and the sweep clears it on retry`() {
        val gateway = FakeGateway()
        gateway.failRevoke = true
        val journal = MemoryJournal()
        val flow = ShareFlowViewModel(gateway, journal)
        flow.start(SummaryView(patientName = "Maria"))
        flow.continueFromPreview()
        flow.continueFromExpiry()
        flow.confirmLeave()

        assertEquals(1, journal.pending().size)

        gateway.failRevoke = false
        runBlocking { sweepPendingShareRevokes(gateway, journal) }

        assertTrue(journal.pending().isEmpty())
        assertEquals("revoked", gateway.statuses.values.single())
    }

    @Test
    fun `a pending revoke survives a new journal instance`() {
        val context = RuntimeEnvironment.getApplication()
        PreferencesShareRevokeJournal(context).record("link-1")
        val reopened = PreferencesShareRevokeJournal(context)
        assertTrue("link-1" in reopened.pending())

        val gateway = FakeGateway().apply { statuses["link-1"] = "active" }
        runBlocking { sweepPendingShareRevokes(gateway, reopened) }

        assertTrue(reopened.pending().isEmpty())
        assertEquals("revoked", gateway.statuses["link-1"])
    }

    private class MemoryJournal : ShareRevokeJournal {
        private val ids = mutableSetOf<String>()

        override fun record(linkId: String) {
            ids += linkId
        }

        override fun clear(linkId: String) {
            ids -= linkId
        }

        override fun pending(): Set<String> = ids.toSet()
    }

    private class FakeGateway : ShareGateway {
        val statuses = linkedMapOf<String, String>()
        var failRevoke = false
        private var counter = 0

        override suspend fun create(
            expiryDays: Int,
            passcodeLength: SharePasscodeLength,
        ): ShareCreateResult {
            counter += 1
            val id = "link-$counter"
            statuses[id] = "active"
            return ShareCreateResult.Created(
                ShareLinkCreated(
                    id = id,
                    expiresAt = "2026-12-19T09:14:00Z",
                    status = "active",
                    maxAttempts = 10,
                    lockoutMinutes = 15,
                    url = "https://health.example/s/$id",
                    passcode = "482913",
                ),
            )
        }

        override suspend fun list(): ShareListResult =
            ShareListResult.Rows(
                statuses.map { (id, status) ->
                    ShareLinkRow(
                        id = id,
                        createdAt = "2026-12-12T09:14:00Z",
                        expiresAt = "2026-12-19T09:14:00Z",
                        status = status,
                    )
                },
            )

        override suspend fun revoke(id: String): ShareRevokeResult {
            if (failRevoke) return ShareRevokeResult.Unavailable()
            if (statuses[id] == null) return ShareRevokeResult.NotFound
            statuses[id] = "revoked"
            return ShareRevokeResult.Revoked
        }
    }
}
