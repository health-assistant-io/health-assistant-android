package io.healthassistant.android.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.android.R
import io.healthassistant.android.alerts.AlertRulesRepository
import io.healthassistant.android.data.MedicationReminderRepository
import io.healthassistant.android.notifications.DeviceNotificationRules
import io.healthassistant.android.notifications.NotificationChannels
import io.healthassistant.android.notifications.StoreDeviceNotificationRules
import io.healthassistant.android.work.SyncScheduler
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.NotificationTrigger
import io.healthassistant.shared.notifications.NotificationRuleMerge
import io.healthassistant.shared.notifications.RuleSource
import io.healthassistant.shared.notifications.ServerNotificationPreference
import io.healthassistant.shared.notifications.ServerNotificationPreferencesEnvelope
import io.healthassistant.shared.notifications.UnifiedNotificationRule
import io.healthassistant.shared.reminders.QuietHoursWindow
import io.healthassistant.shared.sync.MutationOutcome
import io.healthassistant.shared.sync.MutationQueue
import io.healthassistant.shared.sync.OutboxStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.compose.koinInject

/** Reads the server preferences/triggers; writes go through [MutationQueue]. */
interface NotificationPreferencesGateway {
    suspend fun preferences(): List<ServerNotificationPreference>

    suspend fun triggers(): List<NotificationTrigger>

    suspend fun deleteTrigger(id: String)

    suspend fun createTrigger(payload: JsonObject): NotificationTrigger
}

class BridgeNotificationPreferencesGateway(
    private val client: BridgeClient,
) : NotificationPreferencesGateway {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun preferences(): List<ServerNotificationPreference> =
        json
            .decodeFromString(
                ServerNotificationPreferencesEnvelope.serializer(),
                client.requestText("GET", "/notifications/preferences"),
            ).data

    override suspend fun triggers(): List<NotificationTrigger> = client.getNotificationTriggers().data

    override suspend fun deleteTrigger(id: String) {
        client.deleteNotificationTrigger(id)
    }

    override suspend fun createTrigger(payload: JsonObject): NotificationTrigger = client.createNotificationTrigger(payload)
}

/** UI state for the unified server + device notification rules and triggers. */
data class NotificationsSettingsUiState(
    val loading: Boolean = true,
    val failed: Boolean = false,
    val preferences: List<ServerNotificationPreference> = emptyList(),
    val triggers: List<NotificationTrigger> = emptyList(),
    val rows: List<UnifiedNotificationRule> = emptyList(),
    val mutationIssue: MutationIssue? = null,
    val capabilityRefreshFailed: Boolean = false,
    val busy: Boolean = false,
)

/** W2.4 — one notification surface: server kinds and device-only rules are
 *  merged with their source label. A server edit is a `PUT
 *  /notifications/preferences/{kind_id}` through the durable outbox (attempted
 *  now, queued offline, rejected visibly); a device edit only touches the local
 *  store. A queued server edit is seeded back as pending after process death. */
class NotificationsSettingsViewModel(
    private val gateway: NotificationPreferencesGateway,
    private val queue: MutationQueue?,
    private val deviceRules: DeviceNotificationRules? = null,
    private val drainAfterQueue: () -> Unit = {},
    capabilityFailure: kotlinx.coroutines.flow.Flow<Boolean>? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(NotificationsSettingsUiState())
    val state: StateFlow<NotificationsSettingsUiState> = _state

    private var deviceList: List<io.healthassistant.shared.notifications.DeviceNotificationRule> = emptyList()
    private val pendingMutations = mutableMapOf<String, String>()
    private val pendingPrevious = mutableMapOf<String, Boolean>()

    init {
        viewModelScope.launch {
            deviceRules?.observe()?.collect { rules ->
                deviceList = rules
                publishRows()
            }
        }
        viewModelScope.launch {
            capabilityFailure?.collect { failed ->
                _state.value = _state.value.copy(capabilityRefreshFailed = failed)
            }
        }
        viewModelScope.launch { seedPending() }
        reload()
    }

    fun reload() {
        _state.value =
            _state.value.copy(
                loading = _state.value.preferences.isEmpty() && _state.value.triggers.isEmpty(),
                failed = false,
            )
        viewModelScope.launch {
            val prefs = runCatching { gateway.preferences() }.getOrNull()
            val triggers = runCatching { gateway.triggers() }.getOrNull()
            if (prefs == null && triggers == null) {
                val hasSomething = _state.value.rows.isNotEmpty() || _state.value.triggers.isNotEmpty()
                _state.value = _state.value.copy(loading = false, failed = !hasSomething)
            } else {
                _state.value =
                    _state.value.copy(
                        loading = false,
                        failed = false,
                        preferences = prefs ?: _state.value.preferences,
                        triggers = triggers ?: _state.value.triggers,
                    )
                publishRows()
                settlePending()
            }
        }
    }

    /** Toggle one rule. Server rules use [MutationQueue.update]; device rules
     *  never leave the phone. Immutable rules are ignored. */
    fun toggleRule(id: String) {
        val row = _state.value.rows.firstOrNull { it.id == id } ?: return
        if (!row.mutable || row.pending) return
        val enabled = !row.enabled
        if (row.source == RuleSource.DEVICE) {
            viewModelScope.launch { deviceRules?.setEnabled(id, enabled) }
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(mutationIssue = null)
            val target =
                queue ?: run {
                    _state.value = _state.value.copy(mutationIssue = MutationIssue.REJECTED)
                    return@launch
                }
            val body =
                buildJsonObject { put("enabled", enabled) }
                    .toString()
                    .encodeToByteArray()
            val outcome =
                runCatching {
                    target.update("/notifications/preferences/$id", body)
                }.getOrNull()
            when (outcome) {
                is MutationOutcome.Sent -> applyServerEnabled(id, enabled)
                is MutationOutcome.Queued -> {
                    pendingPrevious[id] = row.enabled
                    applyServerEnabled(id, enabled)
                    pendingMutations[id] = outcome.mutation.id
                    publishRows()
                    drainAfterQueue()
                    awaitDrained(id, outcome.mutation.id)
                }
                is MutationOutcome.Conflict ->
                    _state.value = _state.value.copy(mutationIssue = MutationIssue.CONFLICT)
                is MutationOutcome.Rejected ->
                    _state.value = _state.value.copy(mutationIssue = MutationIssue.REJECTED)
                is MutationOutcome.RetryLater ->
                    _state.value = _state.value.copy(mutationIssue = MutationIssue.NEEDS_CONNECTION)
                null -> _state.value = _state.value.copy(mutationIssue = MutationIssue.REJECTED)
            }
        }
    }

    fun deleteTrigger(id: String) {
        viewModelScope.launch {
            runCatching { gateway.deleteTrigger(id) }
                .onSuccess {
                    _state.value = _state.value.copy(triggers = _state.value.triggers.filter { it.id != id })
                }
        }
    }

    fun createTrigger(
        ruleType: String,
        biomarkerId: String,
        operator: String,
        value: Double,
        severity: String?,
    ) {
        _state.value = _state.value.copy(busy = true)
        viewModelScope.launch {
            val payload =
                buildJsonObject {
                    put("rule_type", ruleType)
                    put("biomarker_id", biomarkerId)
                    put("operator", operator)
                    put("value", value)
                    severity?.takeIf { it.isNotBlank() }?.let { put("severity", it) }
                }
            runCatching { gateway.createTrigger(payload) }
                .onSuccess { t ->
                    _state.value = _state.value.copy(triggers = _state.value.triggers + t, busy = false)
                }.onFailure { _state.value = _state.value.copy(busy = false) }
        }
    }

    private fun applyServerEnabled(
        id: String,
        enabled: Boolean,
    ) {
        _state.value =
            _state.value.copy(
                preferences =
                    _state.value.preferences.map {
                        if (it.kindId == id) it.copy(enabled = enabled) else it
                    },
            )
        publishRows()
    }

    private fun publishRows() {
        val pending = pendingMutations.keys
        _state.value =
            _state.value.copy(
                rows =
                    NotificationRuleMerge
                        .merge(_state.value.preferences, deviceList)
                        .map { it.copy(pending = it.id in pending) },
            )
    }

    private suspend fun seedPending() {
        val target = queue ?: return
        target
            .pending(PREFERENCES_PREFIX, limit = 200)
            .forEach { preview ->
                val kindId = preview.path.removePrefix(PREFERENCES_PREFIX).takeIf { it.isNotBlank() }
                if (kindId != null) pendingMutations[kindId] = preview.id
            }
        publishRows()
    }

    private suspend fun settlePending() {
        val target = queue ?: return
        val dead = target.deadLetters(PREFERENCES_PREFIX, limit = 200)
        if (dead.isEmpty()) return
        dead.forEach { preview ->
            val kindId = preview.path.removePrefix(PREFERENCES_PREFIX).takeIf { it.isNotBlank() }
            if (kindId != null) pendingMutations.remove(kindId)
        }
        _state.value =
            _state.value.copy(
                mutationIssue =
                    if (dead.any { it.deadReason?.contains("(409)") == true || it.deadReason?.contains("(412)") == true }) {
                        MutationIssue.CONFLICT
                    } else {
                        MutationIssue.REJECTED
                    },
            )
        publishRows()
    }

    private suspend fun awaitDrained(
        kindId: String,
        outboxId: String,
    ) {
        val target = queue ?: return
        for (attempt in 0 until DRAIN_POLL_ATTEMPTS) {
            delay(DRAIN_POLL_INTERVAL_MS)
            val status = target.status(outboxId)
            when {
                status == null -> {
                    pendingMutations.remove(kindId)
                    pendingPrevious.remove(kindId)
                    publishRows()
                    reload()
                    return
                }
                status.status == OutboxStatus.DEAD_LETTER -> {
                    pendingMutations.remove(kindId)
                    pendingPrevious.remove(kindId)?.let { previous -> applyServerEnabled(kindId, previous) }
                    _state.value =
                        _state.value.copy(
                            mutationIssue =
                                if (status.conflict) MutationIssue.CONFLICT else MutationIssue.REJECTED,
                        )
                    publishRows()
                    reload()
                    return
                }
            }
        }
    }

    companion object {
        private const val PREFERENCES_PREFIX = "/notifications/preferences/"
        private const val DRAIN_POLL_ATTEMPTS = 10
        private const val DRAIN_POLL_INTERVAL_MS = 400L

        fun factory(
            gateway: NotificationPreferencesGateway,
            queue: MutationQueue?,
            deviceRules: DeviceNotificationRules? = null,
            drainAfterQueue: () -> Unit = {},
            capabilityFailure: kotlinx.coroutines.flow.Flow<Boolean>? = null,
        ) = viewModelFactory {
            initializer { NotificationsSettingsViewModel(gateway, queue, deviceRules, drainAfterQueue, capabilityFailure) }
        }
    }
}

@Composable
fun NotificationsSettingsRoute(
    client: BridgeClient,
    queue: MutationQueue?,
    onBack: () -> Unit,
) {
    val alertRules: AlertRulesRepository = koinInject()
    val reminders: MedicationReminderRepository = koinInject()
    val capabilitySync: io.healthassistant.android.data.CapabilitySyncState = koinInject()
    val context = LocalContext.current
    val medicationLabel = stringResource(R.string.profile_med_reminders)
    val deviceRules =
        remember(context, alertRules, reminders, client.integrationId, medicationLabel) {
            StoreDeviceNotificationRules(context, alertRules, reminders, client.integrationId, medicationLabel)
        }
    val vm: NotificationsSettingsViewModel =
        viewModel(
            factory =
                NotificationsSettingsViewModel.factory(
                    gateway = BridgeNotificationPreferencesGateway(client),
                    queue = queue,
                    deviceRules = deviceRules,
                    drainAfterQueue = { SyncScheduler.syncNow(context) },
                    capabilityFailure = capabilitySync.failed,
                ),
        )
    val state by vm.state.collectAsStateWithLifecycle()
    val lockScreenNames by reminders.lockScreenNames.collectAsStateWithLifecycle(initialValue = false)
    val quietHours by reminders.quietHours.collectAsStateWithLifecycle(initialValue = null)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val db: io.healthassistant.android.data.cache.ObservationDatabase = org.koin.compose.koinInject()
    val caches =
        remember(client) {
            io.healthassistant.android.data.cache
                .RoomCaches(db, client.integrationId)
        }
    val catalog by caches.biomarkers.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    NotificationsSettingsScreen(
        state = state,
        biomarkerNames = catalog.map { it.name to it.id },
        onBack = onBack,
        onRetry = vm::reload,
        onToggleRule = vm::toggleRule,
        onDeleteTrigger = vm::deleteTrigger,
        onCreateTrigger = vm::createTrigger,
        onOpenSystemSettings = {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            }
        },
        onOpenChannelSettings = { channelId ->
            runCatching { context.startActivity(NotificationChannels.channelSettingsIntent(context, channelId)) }
        },
        lockScreenNames = lockScreenNames,
        quietHours = quietHours,
        onLockScreenNamesChange = { enabled ->
            scope.launch { reminders.setLockScreenNames(enabled) }
        },
        onQuietHoursChange = { window ->
            scope.launch { reminders.setQuietHours(window) }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsSettingsScreen(
    state: NotificationsSettingsUiState,
    biomarkerNames: List<Pair<String, String>>,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onToggleRule: (String) -> Unit,
    onDeleteTrigger: (String) -> Unit,
    onCreateTrigger: (ruleType: String, biomarkerId: String, operator: String, value: Double, severity: String?) -> Unit,
    onOpenSystemSettings: () -> Unit,
    onOpenChannelSettings: (channelId: String) -> Unit,
    lockScreenNames: Boolean = false,
    quietHours: QuietHoursWindow? = null,
    onLockScreenNamesChange: (Boolean) -> Unit = {},
    onQuietHoursChange: (QuietHoursWindow?) -> Unit = {},
) {
    var showCreateTrigger by remember { mutableStateOf(false) }
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.notifications_settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showCreateTrigger = true }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.triggers_add))
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.failed ->
                    Column(
                        Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            stringResource(R.string.notifications_settings_failed),
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
                    }
                else ->
                    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                        item {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                stringResource(R.string.notifications_preferences_section),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Spacer(Modifier.height(4.dp))
                            OutlinedButton(
                                onClick = onOpenSystemSettings,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.profile_notifications_open_settings))
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                        state.mutationIssue?.let { issue ->
                            item {
                                Text(
                                    stringResource(issue.messageRes()),
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                        if (state.capabilityRefreshFailed) {
                            item {
                                Text(
                                    stringResource(R.string.notif_capability_failed),
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                        item {
                            HorizontalDivider()
                            Spacer(Modifier.height(12.dp))
                            Text(
                                stringResource(R.string.notif_privacy_section),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        stringResource(R.string.notif_lock_screen_names),
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                    Text(
                                        stringResource(R.string.notif_lock_screen_names_body),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.outline,
                                    )
                                }
                                Switch(
                                    checked = lockScreenNames,
                                    onCheckedChange = onLockScreenNamesChange,
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            QuietHoursEditor(quietHours, onQuietHoursChange)
                            Spacer(Modifier.height(12.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(12.dp))
                        }
                        if (state.rows.isEmpty()) {
                            item {
                                Text(
                                    stringResource(R.string.notifications_preferences_empty),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                        items(state.rows, key = { it.id }) { rule ->
                            val spec = NotificationChannels.forRule(rule.id, rule.source == RuleSource.DEVICE)
                            val systemMuted = NotificationChannels.isMuted(context, spec)
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(rule.label, style = MaterialTheme.typography.bodyLarge)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            stringResource(
                                                if (rule.source == RuleSource.SERVER) {
                                                    R.string.notif_source_server
                                                } else {
                                                    R.string.notif_source_device
                                                },
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        rule.group?.let {
                                            Text(
                                                it,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.outline,
                                            )
                                        }
                                        if (rule.pending) {
                                            Text(
                                                stringResource(R.string.notif_rule_pending),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.tertiary,
                                            )
                                        }
                                    }
                                    if (!rule.mutable) {
                                        Text(
                                            stringResource(R.string.notif_rule_locked),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.outline,
                                        )
                                    }
                                    if (systemMuted) {
                                        Text(
                                            stringResource(R.string.notif_rule_system_muted),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                        TextButton(onClick = { onOpenChannelSettings(spec.id) }) {
                                            Text(stringResource(R.string.notif_rule_open_channel))
                                        }
                                    }
                                }
                                Switch(
                                    checked = rule.enabled,
                                    enabled = rule.mutable && !rule.pending,
                                    onCheckedChange = { onToggleRule(rule.id) },
                                )
                            }
                        }
                        item {
                            Spacer(Modifier.height(16.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(12.dp))
                            Text(
                                stringResource(R.string.triggers_section),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                        if (state.triggers.isEmpty()) {
                            item {
                                Text(
                                    stringResource(R.string.triggers_empty),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                        items(state.triggers, key = { it.id }) { trigger ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        triggerLabel(trigger),
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    trigger.severity?.let {
                                        Text(
                                            it.replaceFirstChar(Char::uppercase),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                                TextButton(onClick = { onDeleteTrigger(trigger.id) }) {
                                    Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                        item { Spacer(Modifier.height(96.dp)) }
                    }
            }
        }
    }

    if (showCreateTrigger) {
        CreateTriggerDialog(
            busy = state.busy,
            biomarkerNames = biomarkerNames,
            onConfirm = { ruleType, biomarkerId, operator, value, severity ->
                onCreateTrigger(ruleType, biomarkerId, operator, value, severity)
                showCreateTrigger = false
            },
            onDismiss = { showCreateTrigger = false },
        )
    }
}

/**
 * W2.3.3 — the local quiet-hours editor. Off by default; the window is stored
 * with the device's IANA zone and an optional per-kind exemption for medication
 * reminders. Security/system kinds are never affected by the window.
 */
@Composable
private fun QuietHoursEditor(
    window: QuietHoursWindow?,
    onChange: (QuietHoursWindow?) -> Unit,
) {
    val enabled = window != null
    val zone = remember { TimeZone.currentSystemDefault().id }
    var start by remember(window) { mutableStateOf(window?.start?.wire ?: "22:00") }
    var end by remember(window) { mutableStateOf(window?.end?.wire ?: "07:00") }
    var allowMedication by remember(window) { mutableStateOf(window?.allowKinds?.contains("medication") == true) }

    fun persist(
        nextStart: String,
        nextEnd: String,
        allow: Boolean,
    ) {
        val next = QuietHoursWindow.parse(nextStart, nextEnd, zone, if (allow) setOf("medication") else emptySet())
        if (next != null) onChange(next)
    }
    val parsed = QuietHoursWindow.parse(start, end, zone, if (allowMedication) setOf("medication") else emptySet())
    val invalid = enabled && parsed == null

    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.notif_quiet_hours), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.notif_quiet_hours_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = { on ->
                onChange(
                    if (on) {
                        parsed ?: QuietHoursWindow.parse("22:00", "07:00", zone, emptySet())
                    } else {
                        null
                    },
                )
            },
        )
    }
    if (enabled) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = start,
                onValueChange = {
                    start = it
                    persist(it, end, allowMedication)
                },
                label = { Text(stringResource(R.string.notif_quiet_hours_start)) },
                singleLine = true,
                isError = invalid,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = end,
                onValueChange = {
                    end = it
                    persist(start, it, allowMedication)
                },
                label = { Text(stringResource(R.string.notif_quiet_hours_end)) },
                singleLine = true,
                isError = invalid,
                modifier = Modifier.weight(1f),
            )
        }
        if (invalid) {
            Text(
                stringResource(R.string.notif_quiet_hours_invalid),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.notif_quiet_hours_allow_medication),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = allowMedication,
                onCheckedChange = { checked ->
                    allowMedication = checked
                    persist(start, end, checked)
                },
            )
        }
    }
}

@Composable
private fun triggerLabel(trigger: NotificationTrigger): String =
    stringResource(
        R.string.triggers_rule_label,
        prettyOperator(trigger.operator ?: ">"),
        trigger.value ?: 0.0,
    )

private fun prettyOperator(op: String): String =
    when (op) {
        ">" -> "above"
        "<" -> "below"
        ">=" -> "at or above"
        else -> op
    }

@Composable
private fun CreateTriggerDialog(
    busy: Boolean,
    biomarkerNames: List<Pair<String, String>>,
    onConfirm: (ruleType: String, biomarkerId: String, operator: String, value: Double, severity: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var valueText by remember { mutableStateOf("") }
    var operator by remember { mutableStateOf(">") }
    var severity by remember { mutableStateOf("info") }
    var biomarkerId by remember { mutableStateOf(biomarkerNames.firstOrNull()?.second ?: "") }
    var biomarkerExpanded by remember { mutableStateOf(false) }
    val operators = listOf(">", "<", ">=", "<=")
    val severities = listOf("info", "warning", "critical")
    val canSubmit = valueText.toDoubleOrNull() != null && biomarkerId.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.triggers_add)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.triggers_biomarker), style = MaterialTheme.typography.titleSmall)
                Box {
                    OutlinedTextField(
                        value =
                            biomarkerNames.firstOrNull { it.second == biomarkerId }?.first
                                ?: stringResource(R.string.triggers_pick_biomarker),
                        onValueChange = {},
                        readOnly = true,
                        singleLine = true,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { biomarkerExpanded = true },
                    )
                    androidx.compose.material3.DropdownMenu(
                        expanded = biomarkerExpanded,
                        onDismissRequest = { biomarkerExpanded = false },
                    ) {
                        biomarkerNames.forEach { (name, id) ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text(name) },
                                onClick = {
                                    biomarkerId = id
                                    biomarkerExpanded = false
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.triggers_operator), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    operators.forEach { op ->
                        FilterChip(
                            selected = operator == op,
                            onClick = { operator = op },
                            label = { Text(op) },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = valueText,
                    onValueChange = { valueText = it },
                    label = { Text(stringResource(R.string.triggers_value)) },
                    singleLine = true,
                )
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.triggers_severity), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    severities.forEach { sev ->
                        FilterChip(
                            selected = severity == sev,
                            onClick = { severity = sev },
                            label = { Text(sev) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSubmit && !busy,
                onClick = {
                    onConfirm("biomarker_threshold", biomarkerId, operator, valueText.toDouble(), severity)
                },
            ) { Text(stringResource(R.string.action_add)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
