package io.healthassistant.android.ui

import io.healthassistant.android.notifications.DeviceNotificationRules
import io.healthassistant.bridge.NotificationTrigger
import io.healthassistant.shared.notifications.DeviceNotificationRule
import io.healthassistant.shared.notifications.ServerNotificationPreference
import io.healthassistant.shared.sync.InMemoryOutboxStore
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxItem
import io.healthassistant.shared.sync.SendResult
import io.healthassistant.shared.sync.SyncSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** W2.4 — server rules write through the outbox (offline → pending, rejected →
 *  visible), device rules stay on the phone, and muting one kind cannot mute
 *  another (security/system are always immutable). */
@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsSettingsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `an offline server edit is queued for the kind and shown pending`() =
        runTest(dispatcher) {
            val gateway = FakeGateway(listOf(kind("source:SCHEDULED", enabled = true)))
            val store = InMemoryOutboxStore()
            val sender = NotificationRecordingSender(SendResult.Transient(503))
            val vm = viewModel(gateway, store, sender)
            advanceUntilIdle()

            vm.toggleRule("source:SCHEDULED")
            advanceUntilIdle()

            val queued = store.get("outbox-1")
            assertNotNull(queued)
            assertEquals("PUT", queued!!.method)
            assertEquals("/notifications/preferences/source:SCHEDULED", queued.path)
            assertTrue(queued.payload.decodeToString().contains("\"enabled\":false"))
            assertEquals("the server is not reached twice", 1, sender.calls.size)
            val row =
                vm.state.value.rows
                    .single { it.id == "source:SCHEDULED" }
            assertTrue(row.pending)
            assertFalse(row.enabled)
            assertNull(vm.state.value.mutationIssue)
        }

    @Test
    fun `a rejected server edit surfaces and keeps the server value`() =
        runTest(dispatcher) {
            val gateway = FakeGateway(listOf(kind("source:SCHEDULED", enabled = true)))
            val store = InMemoryOutboxStore()
            val sender = NotificationRecordingSender(SendResult.Permanent(400, "cannot mute"))
            val vm = viewModel(gateway, store, sender)
            advanceUntilIdle()

            vm.toggleRule("source:SCHEDULED")
            advanceUntilIdle()

            assertEquals(MutationIssue.REJECTED, vm.state.value.mutationIssue)
            assertTrue(
                vm.state.value.rows
                    .single { it.id == "source:SCHEDULED" }
                    .enabled,
            )
            assertNull(store.get("outbox-1"))
        }

    @Test
    fun `a queued edit that later dead-letters reverts the optimistic value`() =
        runTest(dispatcher) {
            val gateway = FakeGateway(listOf(kind("source:SCHEDULED", enabled = true)))
            val store = InMemoryOutboxStore()
            val sender = NotificationRecordingSender(SendResult.Transient(503))
            val vm =
                NotificationsSettingsViewModel(
                    gateway = gateway,
                    queue = MutationQueue(store, sender, idGenerator = { "outbox-1" }, clock = { 1L }),
                    drainAfterQueue = {
                        kotlinx.coroutines.runBlocking { store.markDead("outbox-1", "permanent (400)") }
                    },
                )
            advanceUntilIdle()

            vm.toggleRule("source:SCHEDULED")
            advanceUntilIdle()

            assertEquals(MutationIssue.REJECTED, vm.state.value.mutationIssue)
            assertTrue(
                "the optimistic false must be reverted",
                vm.state.value.rows
                    .single { it.id == "source:SCHEDULED" }
                    .enabled,
            )
            assertFalse(
                vm.state.value.rows
                    .single { it.id == "source:SCHEDULED" }
                    .pending,
            )
        }

    @Test
    fun `a conflict surfaces as a conflict`() =
        runTest(dispatcher) {
            val gateway = FakeGateway(listOf(kind("source:SCHEDULED", enabled = true)))
            val store = InMemoryOutboxStore()
            val sender = NotificationRecordingSender(SendResult.Permanent(409))
            val vm = viewModel(gateway, store, sender)
            advanceUntilIdle()

            vm.toggleRule("source:SCHEDULED")
            advanceUntilIdle()

            assertEquals(MutationIssue.CONFLICT, vm.state.value.mutationIssue)
        }

    @Test
    fun `muting medication leaves security and system enabled`() =
        runTest(dispatcher) {
            val gateway =
                FakeGateway(
                    listOf(
                        kind("source:SCHEDULED", enabled = true),
                        kind("source:SYSTEM", enabled = true, mutable = true),
                        kind("source:CLINICAL", enabled = true, mutable = true),
                    ),
                )
            val store = InMemoryOutboxStore()
            val sender = NotificationRecordingSender(SendResult.Success())
            val vm = viewModel(gateway, store, sender)
            advanceUntilIdle()

            vm.toggleRule("source:SCHEDULED")
            advanceUntilIdle()

            assertFalse(
                vm.state.value.rows
                    .first { it.id == "source:SCHEDULED" }
                    .enabled,
            )
            assertTrue(
                vm.state.value.rows
                    .first { it.id == "source:SYSTEM" }
                    .enabled,
            )
            assertTrue(
                vm.state.value.rows
                    .first { it.id == "source:CLINICAL" }
                    .enabled,
            )
            assertEquals(1, sender.calls.size)
        }

    @Test
    fun `muting security is refused and leaves every other kind alone`() =
        runTest(dispatcher) {
            val gateway =
                FakeGateway(
                    listOf(
                        kind("source:SCHEDULED", enabled = true),
                        kind("source:SYSTEM", enabled = true, mutable = true),
                    ),
                )
            val store = InMemoryOutboxStore()
            val sender = NotificationRecordingSender(SendResult.Success())
            val vm = viewModel(gateway, store, sender)
            advanceUntilIdle()

            vm.toggleRule("source:SYSTEM")
            advanceUntilIdle()

            assertTrue(
                vm.state.value.rows
                    .first { it.id == "source:SYSTEM" }
                    .enabled,
            )
            assertTrue(
                vm.state.value.rows
                    .first { it.id == "source:SCHEDULED" }
                    .enabled,
            )
            assertEquals("immutable kinds never hit the network", 0, sender.calls.size)
        }

    @Test
    fun `a device rule edit never touches the bridge`() =
        runTest(dispatcher) {
            val gateway = FakeGateway(emptyList())
            val store = InMemoryOutboxStore()
            val sender = NotificationRecordingSender(SendResult.Success())
            val device = FakeDeviceRules()
            val vm =
                NotificationsSettingsViewModel(
                    gateway = gateway,
                    queue = MutationQueue(store, sender, idGenerator = { "outbox-1" }, clock = { 1L }),
                    deviceRules = device,
                )
            advanceUntilIdle()

            vm.toggleRule(DeviceNotificationRulesId.MEDICATION)
            advanceUntilIdle()

            assertFalse(
                vm.state.value.rows
                    .single()
                    .enabled,
            )
            assertEquals(listOf(DeviceNotificationRulesId.MEDICATION to false), device.edits)
            assertEquals(0, sender.calls.size)
            assertTrue(store.snapshot().isEmpty())
        }

    @Test
    fun `a queued edit is seeded back as pending after a restart`() =
        runTest(dispatcher) {
            val store = InMemoryOutboxStore()
            store.enqueue(
                OutboxItem(
                    id = "outbox-restored",
                    method = "PUT",
                    path = "/notifications/preferences/source:SCHEDULED",
                    payload = "{\"enabled\":false}".encodeToByteArray(),
                    createdAt = 1L,
                ),
            )
            val sender = NotificationRecordingSender(SendResult.Success())
            val vm =
                NotificationsSettingsViewModel(
                    gateway = FakeGateway(listOf(kind("source:SCHEDULED", enabled = true))),
                    queue = MutationQueue(store, sender, idGenerator = { "new" }, clock = { 1L }),
                )
            advanceUntilIdle()

            val row =
                vm.state.value.rows
                    .single { it.id == "source:SCHEDULED" }
            assertTrue(row.pending)
        }

    @Test
    fun `a persisted capability failure is visible`() =
        runTest(dispatcher) {
            val vm =
                NotificationsSettingsViewModel(
                    gateway = FakeGateway(emptyList()),
                    queue = null,
                    capabilityFailure = MutableStateFlow(true),
                )
            advanceUntilIdle()

            assertTrue(vm.state.value.capabilityRefreshFailed)
        }

    private fun viewModel(
        gateway: FakeGateway,
        store: InMemoryOutboxStore,
        sender: NotificationRecordingSender,
    ): NotificationsSettingsViewModel =
        NotificationsSettingsViewModel(
            gateway = gateway,
            queue = MutationQueue(store, sender, idGenerator = { "outbox-1" }, clock = { 1L }),
        )

    private fun kind(
        id: String,
        enabled: Boolean,
        mutable: Boolean = true,
    ): ServerNotificationPreference =
        ServerNotificationPreference(
            kindId = id,
            label = id,
            group = "source",
            mutable = mutable,
            defaultEnabled = true,
            enabled = enabled,
        )
}

private class NotificationRecordingSender(
    private val result: SendResult,
) : SyncSender {
    val calls = mutableListOf<Pair<String, String>>()

    override suspend fun send(
        method: String,
        path: String,
        body: ByteArray,
    ): SendResult {
        calls += method to path
        return result
    }
}

private class FakeGateway(
    private val kinds: List<ServerNotificationPreference>,
) : NotificationPreferencesGateway {
    override suspend fun preferences(): List<ServerNotificationPreference> = kinds

    override suspend fun triggers(): List<NotificationTrigger> = emptyList()

    override suspend fun deleteTrigger(id: String) = Unit

    override suspend fun createTrigger(payload: JsonObject): NotificationTrigger = throw UnsupportedOperationException()
}

private object DeviceNotificationRulesId {
    const val MEDICATION = "device:medication_reminders"
}

private class FakeDeviceRules : DeviceNotificationRules {
    private val rules =
        MutableStateFlow(
            listOf(DeviceNotificationRule(DeviceNotificationRulesId.MEDICATION, "Medication reminders", enabled = true)),
        )
    val edits = mutableListOf<Pair<String, Boolean>>()

    override fun observe() = rules

    override suspend fun setEnabled(
        id: String,
        enabled: Boolean,
    ) {
        edits += id to enabled
        rules.value = rules.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
    }
}
