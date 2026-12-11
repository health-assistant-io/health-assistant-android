package io.healthassistant.android.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.healthassistant.android.R
import io.healthassistant.android.data.DoseActionService
import io.healthassistant.android.data.MutationQueueProvider
import io.healthassistant.android.data.PullSyncRepository
import io.healthassistant.android.data.RoomSupplyStore
import io.healthassistant.android.data.cache.DoseEventEntity
import io.healthassistant.android.data.cache.ObservationDatabase
import io.healthassistant.android.data.cache.RoomCaches
import io.healthassistant.android.data.cache.toLocalDoseRow
import io.healthassistant.android.data.repository.BridgeClinicalRecordGateway
import io.healthassistant.android.ui.components.DetailRow
import io.healthassistant.android.ui.components.RecordDetailSheet
import io.healthassistant.android.ui.components.StaleChipSlot
import io.healthassistant.android.work.MedicationReminderResync
import io.healthassistant.android.work.SyncScheduler
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.Medication
import io.healthassistant.shared.data.cache.CacheDomain
import io.healthassistant.shared.data.displayName
import io.healthassistant.shared.data.repository.ClinicalRecordRepository
import io.healthassistant.shared.data.repository.ConnectivityProvider
import io.healthassistant.shared.doses.AdherenceSummary
import io.healthassistant.shared.doses.DoseAction
import io.healthassistant.shared.doses.DoseAdherence
import io.healthassistant.shared.doses.DoseSyncState
import io.healthassistant.shared.doses.LocalDoseRow
import io.healthassistant.shared.doses.MedicationSupply
import io.healthassistant.shared.doses.PrintableDoseList
import io.healthassistant.shared.doses.SupplyEstimator
import io.healthassistant.shared.reminders.DoseTime
import io.healthassistant.shared.reminders.MedicationSchedule
import io.healthassistant.shared.reminders.MedicationSchedules
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.koin.compose.koinInject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

/**
 * Phase H + W2.1 — the Medications screen: a list of the patient's medications
 * with a FAB to add, a delete affordance, and a detail sheet that shows the next
 * dose and edits the reminder schedule. Pure state + lambdas; the owning route
 * ([MedicationsRoute]) builds the VM.
 */
@Composable
fun MedicationsRoute(
    client: BridgeClient,
    onBack: () -> Unit,
    targetConnectionId: String? = null,
) {
    val pullSync: PullSyncRepository = koinInject()
    val db: ObservationDatabase = koinInject()
    val connectivity: ConnectivityProvider = koinInject()
    val queueProvider: MutationQueueProvider = koinInject()
    val context = LocalContext.current
    val form = rememberFormConnection(client, queueProvider, targetConnectionId)
    val queue = form.queue
    val caches = remember(form) { RoomCaches(db, form.connectionId) }
    val doseActions =
        remember(form) {
            DoseActionService.forConnection(
                queue,
                db.doseEventDao(),
                form.connectionId,
                context,
                supplyDao = db.supplyDao(),
            )
        }
    val supplyStore = remember(db, form) { RoomSupplyStore(db.supplyDao(), form.connectionId) }
    val doseRows by
        db
            .doseEventDao()
            .observe(form.connectionId)
            .collectAsStateWithLifecycle(initialValue = emptyList<DoseEventEntity>())
    val supplyRows by supplyStore.observe().collectAsStateWithLifecycle(initialValue = emptyList())
    val doseLedger = remember(doseRows) { doseRows.map { it.toLocalDoseRow() } }
    val supplies = remember(supplyRows) { supplyRows.associateBy { it.medicationId } }
    val zone = MedicationReminderResync.reminderZone()
    val scope = rememberCoroutineScope()
    val repo =
        remember(form) {
            ClinicalRecordRepository(caches.records, BridgeClinicalRecordGateway(form.client), connectivity, caches.meta)
        }
    val vm: MedicationsViewModel =
        viewModel(
            key = "medications-${form.connectionId}",
            factory =
                MedicationsViewModel.factory(
                    queue,
                    repo,
                    { SyncScheduler.syncNow(context) },
                    pullSync,
                    { MedicationReminderResync.request(context) },
                    zone = zone,
                ),
        )
    val state by vm.state.collectAsStateWithLifecycle()
    val staleMeta by caches.meta.observe(CacheDomain.MEDICATIONS).collectAsStateWithLifecycle(initialValue = null)
    val online = rememberConnectivity() == Connectivity.Online
    MedicationsScreen(
        state = state,
        staleMeta = staleMeta,
        online = online,
        onRetry = { vm.reload() },
        onBack = onBack,
        onAdd = { name, dosage -> vm.add(name, dosage) },
        onDelete = { vm.delete(it) },
        onEditDose = { id, dosage -> vm.editDose(id, dosage) },
        onStop = { vm.stop(it) },
        onEditSchedule = { id, times, days, asNeeded, everyNDays ->
            vm.editSchedule(id, times, days, asNeeded, everyNDays)
        },
        onDoseAction = { id, scheduledAtMs, action ->
            scope.launch {
                val row = doseActions.record(id, scheduledAtMs, action)
                if (row.syncState == DoseSyncState.DEAD_LETTER) {
                    Toast.makeText(context, R.string.dose_action_failed_body, Toast.LENGTH_LONG).show()
                }
                SyncScheduler.syncNow(context)
            }
        },
        zone = zone,
        doseRows = doseLedger,
        supplies = supplies,
        onSaveSupply = { id, count, threshold ->
            scope.launch { supplyStore.save(id, count, threshold) }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MedicationsScreen(
    state: MedicationsUiState,
    staleMeta: io.healthassistant.shared.data.cache.CacheMetaState? = null,
    online: Boolean = true,
    onRetry: () -> Unit = {},
    onBack: () -> Unit,
    onAdd: (name: String, dosage: String?) -> Unit,
    onDelete: (id: String) -> Unit,
    onEditDose: (id: String, dosage: String?) -> Unit = { _, _ -> },
    onStop: (id: String) -> Unit = {},
    onEditSchedule: (id: String, times: List<DoseTime>, days: Set<Int>, asNeeded: Boolean, everyNDays: Int?) -> Unit =
        { _, _, _, _, _ -> },
    onDoseAction: (id: String, scheduledAtMs: Long, action: DoseAction) -> Unit = { _, _, _ -> },
    zone: TimeZone = TimeZone.currentSystemDefault(),
    doseRows: List<LocalDoseRow> = emptyList(),
    supplies: Map<String, MedicationSupply> = emptyMap(),
    onSaveSupply: (id: String, count: Int?, lowThreshold: Int?) -> Unit = { _, _, _ -> },
) {
    val context = LocalContext.current
    var showAdd by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Medication?>(null) }
    var selected by remember { mutableStateOf<Medication?>(null) }
    var editingSchedule by remember { mutableStateOf<Medication?>(null) }
    var editingSupply by remember { mutableStateOf<Medication?>(null) }
    var editingDose by remember { mutableStateOf<Medication?>(null) }
    var stopping by remember { mutableStateOf<Medication?>(null) }
    // W2.2 — the due occurrence moves out of the 6 h window while the sheet is
    // open; re-derive on a minute tick so the actions do not go stale.
    val now by produceState(initialValue = Clock.System.now()) {
        while (true) {
            delay(60_000L)
            value = Clock.System.now()
        }
    }
    val mutationMessage = state.mutationIssue?.let { stringResource(it.messageRes()) }
    val medicationNames = remember(state.medications) { state.medications.associate { it.id to (it.displayName ?: it.id) } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.medications_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAdd = true }) {
                Icon(Icons.Outlined.Medication, contentDescription = stringResource(R.string.medications_add_title))
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.error != null && state.medications.isEmpty() && state.pending.isEmpty() ->
                    Text(
                        state.error ?: "",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    )
                state.medications.isEmpty() && state.pending.isEmpty() ->
                    Text(
                        stringResource(R.string.medications_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    )
                else ->
                    LazyColumn(Modifier.fillMaxSize()) {
                        item { StaleChipSlot(meta = staleMeta, online = online, onRetry = onRetry) }
                        items(state.pending, key = { "pending-${it.id}" }) { med ->
                            ListItem(
                                headlineContent = {
                                    Text(
                                        med.name.ifBlank { stringResource(R.string.records_pending) },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                supportingContent = {
                                    Column {
                                        med.dosage?.takeIf { it.isNotBlank() }?.let { Text(it, maxLines = 2) }
                                        Text(
                                            stringResource(R.string.records_pending),
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    }
                                },
                            )
                        }
                        items(state.medications, key = { it.id }) { med ->
                            val name = med.displayName ?: med.id
                            ListItem(
                                headlineContent = {
                                    Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = {
                                    Column {
                                        med.dosage?.takeIf { it.isNotBlank() }?.let { Text(it, maxLines = 2) }
                                        if (med.id in state.pendingSchedules) {
                                            Text(
                                                stringResource(R.string.medications_schedule_saving),
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        }
                                    }
                                },
                                trailingContent = {
                                    IconButton(
                                        onClick = { pendingDelete = med },
                                        modifier = Modifier.size(40.dp),
                                    ) {
                                        Icon(
                                            Icons.Outlined.DeleteOutline,
                                            contentDescription = stringResource(R.string.action_remove),
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                },
                                modifier = Modifier.clickable { selected = med },
                            )
                        }
                    }
            }
            (state.error ?: mutationMessage)?.let { err ->
                if (!state.loading && (state.medications.isNotEmpty() || state.pending.isNotEmpty())) {
                    Text(
                        err,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
                    )
                }
            }
        }
    }

    if (showAdd) {
        MedicationAddDialog(
            title = stringResource(R.string.medications_add_title),
            nameLabel = stringResource(R.string.medications_name_label),
            nameHint = stringResource(R.string.medications_name_hint),
            dosageLabel = stringResource(R.string.medications_dosage_label),
            dosageHint = stringResource(R.string.medications_dosage_hint),
            cancelLabel = stringResource(R.string.action_cancel),
            addLabel = stringResource(R.string.action_add),
            busy = state.submitting,
            onDismiss = { showAdd = false },
            onSubmit = { name, dosage ->
                showAdd = false
                onAdd(name, dosage)
            },
        )
    }

    pendingDelete?.let { med ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.medications_delete_confirm, med.displayName ?: med.id)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        onDelete(med.id)
                    },
                ) {
                    Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    selected?.let { med ->
        val schedule = state.schedules[med.id]
        val saving = med.id in state.pendingSchedules
        val nextDose = state.nextDoses[med.id]
        val dueDose = state.schedules[med.id]?.let { MedicationSchedules.mostRecentDose(now, zone, it) }
        val today = now.toLocalDateTime(zone).date
        val nextDoseLabel =
            nextDose?.let { next ->
                val time = next.dose.wire
                when (next.date) {
                    today -> stringResource(R.string.medications_next_dose_today, time)
                    today.plus(1, DateTimeUnit.DAY) -> stringResource(R.string.medications_next_dose_tomorrow, time)
                    else -> stringResource(R.string.medications_next_dose_on, next.date.toString(), time)
                }
            }
        val intervalDays = schedule?.everyNDays
        val scheduleLabel =
            when {
                saving -> stringResource(R.string.medications_schedule_saving)
                schedule == null -> null
                schedule.asNeeded -> stringResource(R.string.medications_repeat_as_needed)
                schedule.unsupported -> stringResource(R.string.medications_schedule_unsupported)
                !schedule.hasSchedule -> null
                intervalDays != null && intervalDays > 1 ->
                    stringResource(
                        R.string.medications_repeat_every_days,
                        intervalDays,
                        schedule.times.joinToString(", ") { it.wire },
                    )
                else -> schedule.times.joinToString(", ") { it.wire }
            }
        val adherence7 = schedule?.let { DoseAdherence.evaluate(doseRows, it, now, zone, 7) }
        val adherence30 = schedule?.let { DoseAdherence.evaluate(doseRows, it, now, zone, 30) }
        val supply = supplies[med.id]
        val takenSince = supply?.let { SupplyEstimator.takenSince(doseRows, med.id, it.countedAtMs) } ?: 0
        val shareSubject = stringResource(R.string.medications_share_subject, med.displayName ?: med.id)
        val shareTitle = stringResource(R.string.medications_share_title, med.displayName ?: med.id)
        val shareChooserLabel = stringResource(R.string.medications_share_chooser)
        val takenLabel = stringResource(R.string.dose_action_taken)
        val skippedLabel = stringResource(R.string.dose_action_skipped)
        val emptyDoseLabel = stringResource(R.string.medications_share_empty)
        RecordDetailSheet(
            title = med.displayName ?: med.id,
            rows =
                listOf(
                    DetailRow(stringResource(R.string.medications_next_dose), nextDoseLabel),
                    DetailRow(stringResource(R.string.medications_schedule), scheduleLabel),
                    DetailRow(stringResource(R.string.medications_adherence_7), adherenceValue(adherence7)),
                    DetailRow(stringResource(R.string.medications_adherence_30), adherenceValue(adherence30)),
                    DetailRow(
                        stringResource(R.string.medications_adherence_missed_label),
                        stringResource(R.string.medications_adherence_grace),
                    ),
                    DetailRow(stringResource(R.string.medications_supply), supplyValue(supply, takenSince)),
                    DetailRow(stringResource(R.string.detail_dosage), med.dosage),
                    DetailRow(stringResource(R.string.detail_reason), med.reason),
                    DetailRow(stringResource(R.string.detail_note), med.note),
                    DetailRow(stringResource(R.string.detail_status), med.status?.replaceFirstChar(Char::uppercase)),
                    DetailRow(stringResource(R.string.detail_start), med.startDate?.take(10)),
                    DetailRow(stringResource(R.string.detail_end), med.endDate?.take(10)),
                ),
            onDismiss = { selected = null },
            extraContent = {
                if (!saving) {
                    Column {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { editingSchedule = med }) {
                                Text(stringResource(R.string.medications_schedule_edit))
                            }
                            TextButton(onClick = { editingSupply = med }) {
                                Text(stringResource(R.string.medications_supply_edit))
                            }
                            TextButton(onClick = { editingDose = med }) {
                                Text(stringResource(R.string.medications_edit_dose))
                            }
                            TextButton(onClick = { stopping = med }) {
                                Text(stringResource(R.string.medications_stop), color = MaterialTheme.colorScheme.error)
                            }
                            TextButton(
                                onClick = {
                                    val toMs = now.toEpochMilliseconds()
                                    val text =
                                        PrintableDoseList.render(
                                            rows = doseRows,
                                            medicationId = med.id,
                                            names = medicationNames,
                                            fromMs = toMs - 30.days.inWholeMilliseconds,
                                            toMs = toMs,
                                            zone = zone,
                                            title = shareTitle,
                                            takenLabel = takenLabel,
                                            skippedLabel = skippedLabel,
                                            emptyLabel = emptyDoseLabel,
                                        )
                                    val send =
                                        Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_SUBJECT, shareSubject)
                                            putExtra(Intent.EXTRA_TEXT, text)
                                        }
                                    context.startActivity(Intent.createChooser(send, shareChooserLabel))
                                },
                            ) {
                                Icon(
                                    Icons.Outlined.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(stringResource(R.string.medications_share))
                            }
                        }
                        dueDose?.let { due ->
                            val atMs = due.time.toEpochMilliseconds()
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { onDoseAction(med.id, atMs, DoseAction.TAKEN) }) {
                                    Text(stringResource(R.string.dose_action_taken))
                                }
                                TextButton(onClick = { onDoseAction(med.id, atMs, DoseAction.SKIPPED) }) {
                                    Text(stringResource(R.string.dose_action_skipped))
                                }
                                TextButton(onClick = { onDoseAction(med.id, atMs, DoseAction.SNOOZED) }) {
                                    Text(stringResource(R.string.dose_action_snooze))
                                }
                            }
                        }
                    }
                }
            },
        )
    }

    editingSchedule?.let { med ->
        MedicationScheduleDialog(
            title = stringResource(R.string.medications_schedule_edit),
            timesLabel = stringResource(R.string.medications_schedule_times),
            timesHint = stringResource(R.string.medications_schedule_times_hint),
            invalidTimesLabel = stringResource(R.string.medications_schedule_times_invalid),
            daysLabel = stringResource(R.string.medications_schedule_days),
            dayLabels = weekdayLabels(),
            asNeededLabel = stringResource(R.string.medications_schedule_as_needed),
            intervalLabel = stringResource(R.string.medications_schedule_interval),
            intervalHint = stringResource(R.string.medications_schedule_interval_hint),
            intervalInvalidLabel = stringResource(R.string.medications_schedule_interval_invalid),
            cancelLabel = stringResource(R.string.action_cancel),
            saveLabel = stringResource(R.string.medications_schedule_save),
            initial = state.schedules[med.id],
            onDismiss = { editingSchedule = null },
            onSave = { times, days, asNeeded, everyNDays ->
                editingSchedule = null
                onEditSchedule(med.id, times, days, asNeeded, everyNDays)
            },
        )
    }

    editingSupply?.let { med ->
        MedicationSupplyDialog(
            title = stringResource(R.string.medications_supply_dialog_title, med.displayName ?: med.id),
            countLabel = stringResource(R.string.medications_supply_count_label),
            thresholdLabel = stringResource(R.string.medications_supply_threshold_label),
            invalidLabel = stringResource(R.string.medications_supply_invalid),
            note = stringResource(R.string.medications_supply_estimate_note),
            cancelLabel = stringResource(R.string.action_cancel),
            saveLabel = stringResource(R.string.medications_supply_save),
            initial = supplies[med.id],
            onDismiss = { editingSupply = null },
            onSave = { count, threshold ->
                editingSupply = null
                onSaveSupply(med.id, count, threshold)
            },
        )
    }

    editingDose?.let { med ->
        var dosageText by remember(med.id) { mutableStateOf(med.dosage.orEmpty()) }
        AlertDialog(
            onDismissRequest = { editingDose = null },
            title = { Text(stringResource(R.string.medications_edit_dose)) },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = dosageText,
                    onValueChange = { dosageText = it },
                    label = { Text(stringResource(R.string.medications_dosage_label)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    editingDose = null
                    onEditDose(med.id, dosageText.trim().takeIf { it.isNotEmpty() })
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { editingDose = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    stopping?.let { med ->
        AlertDialog(
            onDismissRequest = { stopping = null },
            title = {
                Text(
                    stringResource(
                        R.string.medications_stop_confirm,
                        med.displayName ?: stringResource(R.string.medications_fallback),
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    stopping = null
                    onStop(med.id)
                }) { Text(stringResource(R.string.medications_stop), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { stopping = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun adherenceValue(summary: AdherenceSummary?): String =
    when {
        summary == null -> stringResource(R.string.medications_adherence_none)
        summary.asNeeded -> stringResource(R.string.medications_adherence_as_needed, summary.prnTaken)
        summary.scheduled == 0 && summary.pending == 0 && summary.unmatched == 0 ->
            stringResource(R.string.medications_adherence_no_scheduled)
        summary.scheduled == 0 ->
            stringResource(R.string.medications_adherence_not_judged, summary.pending, summary.unmatched)
        summary.unmatched > 0 ->
            stringResource(
                R.string.medications_adherence_value_unmatched,
                summary.percentage ?: 0,
                summary.taken,
                summary.skipped,
                summary.missed,
                summary.pending,
                summary.unmatched,
            )
        else ->
            stringResource(
                R.string.medications_adherence_value,
                summary.percentage ?: 0,
                summary.taken,
                summary.skipped,
                summary.missed,
                summary.pending,
            )
    }

@Composable
private fun supplyValue(
    supply: MedicationSupply?,
    takenSince: Int,
): String {
    val estimate = SupplyEstimator.estimate(supply?.count, takenSince)
    val threshold = supply?.lowThreshold
    return when {
        supply?.count == null -> stringResource(R.string.medications_supply_none)
        threshold != null -> stringResource(R.string.medications_supply_value, estimate ?: 0, threshold)
        else -> stringResource(R.string.medications_supply_count_only, estimate ?: 0)
    }
}

/**
 * W2.2.4 — optional supply count + low-supply threshold, stored only on the
 * device. Blank count/threshold clears the tracking; a new count re-anchors the
 * estimate (one taken dose = one unit since the count was set).
 */
@Composable
fun MedicationSupplyDialog(
    title: String,
    countLabel: String,
    thresholdLabel: String,
    invalidLabel: String,
    note: String,
    cancelLabel: String,
    saveLabel: String,
    initial: MedicationSupply?,
    onDismiss: () -> Unit,
    onSave: (count: Int?, lowThreshold: Int?) -> Unit,
) {
    var countText by remember { mutableStateOf(initial?.count?.toString() ?: "") }
    var thresholdText by remember { mutableStateOf(initial?.lowThreshold?.toString() ?: "") }
    val count = countText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
    val threshold = thresholdText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
    val countInvalid = countText.isNotBlank() && count == null
    val thresholdInvalid = thresholdText.isNotBlank() && threshold == null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(note, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(
                    value = countText,
                    onValueChange = { countText = it },
                    label = { Text(countLabel) },
                    isError = countInvalid,
                    supportingText =
                        if (countInvalid) {
                            { Text(invalidLabel, color = MaterialTheme.colorScheme.error) }
                        } else {
                            null
                        },
                    singleLine = true,
                )
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(
                    value = thresholdText,
                    onValueChange = { thresholdText = it },
                    label = { Text(thresholdLabel) },
                    isError = thresholdInvalid,
                    supportingText =
                        if (thresholdInvalid) {
                            { Text(invalidLabel, color = MaterialTheme.colorScheme.error) }
                        } else {
                            null
                        },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !countInvalid && !thresholdInvalid,
                onClick = { onSave(count, threshold) },
            ) {
                Text(saveLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(cancelLabel) }
        },
    )
}

/** Weekday labels Mon…Sun in ISO order, for the schedule-day chips. */
@Composable
private fun weekdayLabels(): List<String> =
    listOf(
        R.string.medications_day_mon,
        R.string.medications_day_tue,
        R.string.medications_day_wed,
        R.string.medications_day_thu,
        R.string.medications_day_fri,
        R.string.medications_day_sat,
        R.string.medications_day_sun,
    ).map { stringResource(it) }

/** Phase H — a simple two-field add dialog (name required, dosage optional). */
@Composable
fun MedicationAddDialog(
    title: String,
    nameLabel: String,
    nameHint: String,
    dosageLabel: String,
    dosageHint: String,
    cancelLabel: String,
    addLabel: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (name: String, dosage: String?) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var dosage by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(nameLabel) },
                    placeholder = { Text(nameHint) },
                    singleLine = true,
                )
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(
                    value = dosage,
                    onValueChange = { dosage = it },
                    label = { Text(dosageLabel) },
                    placeholder = { Text(dosageHint) },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && !busy,
                onClick = { onSubmit(name.trim(), dosage.trim().takeIf { it.isNotEmpty() }) },
            ) {
                Text(addLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(cancelLabel) }
        },
    )
}

/**
 * W2.1 — the schedule editor. Times are a comma-separated 24-hour list (the
 * record's `timeOfDay`), the days are optional chips (empty = every day), the
 * interval is "every N days" (1 = daily), and "no reminder" is the PRN switch:
 * saving writes the whole thing through `PUT /medications/{id}` with the record's
 * existing cadence preserved when the interval field is untouched, so the server
 * rebuilds its triggers from the same record.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MedicationScheduleDialog(
    title: String,
    timesLabel: String,
    timesHint: String,
    invalidTimesLabel: String,
    daysLabel: String,
    dayLabels: List<String>,
    asNeededLabel: String,
    intervalLabel: String,
    intervalHint: String,
    intervalInvalidLabel: String,
    cancelLabel: String,
    saveLabel: String,
    initial: MedicationSchedule?,
    onDismiss: () -> Unit,
    onSave: (times: List<DoseTime>, days: Set<Int>, asNeeded: Boolean, everyNDays: Int?) -> Unit,
) {
    var timesText by remember { mutableStateOf(initial?.times?.joinToString(", ") { it.wire } ?: "") }
    var days by remember { mutableStateOf(initial?.daysOfWeek ?: emptySet()) }
    var asNeeded by remember { mutableStateOf(initial?.asNeeded ?: false) }
    var invalid by remember { mutableStateOf(false) }
    var intervalInvalid by remember { mutableStateOf(false) }
    // Untouched = null → the PUT carries the record's existing cadence.
    var intervalText by remember { mutableStateOf(initial?.everyNDays?.takeIf { it > 1 }?.toString() ?: "") }

    fun parsedTimes(): List<DoseTime> =
        timesText
            .split(',')
            .map(String::trim)
            .filter { it.isNotEmpty() }
            .map { DoseTime.parse(it) }
            .takeIf { list -> list.all { it != null } }
            ?.filterNotNull()
            ?: emptyList()

    fun parsedInterval(): Int? =
        when {
            intervalText.isBlank() -> null
            else -> intervalText.trim().toIntOrNull()?.takeIf { it >= 1 }
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(asNeededLabel, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = asNeeded, onCheckedChange = { asNeeded = it })
                }
                if (!asNeeded) {
                    OutlinedTextField(
                        value = timesText,
                        onValueChange = {
                            timesText = it
                            invalid = false
                        },
                        label = { Text(timesLabel) },
                        placeholder = { Text(timesHint) },
                        isError = invalid,
                        supportingText =
                            if (invalid) {
                                { Text(invalidTimesLabel, color = MaterialTheme.colorScheme.error) }
                            } else {
                                null
                            },
                        singleLine = true,
                    )
                    Spacer(Modifier.size(8.dp))
                    OutlinedTextField(
                        value = intervalText,
                        onValueChange = {
                            intervalText = it
                            intervalInvalid = false
                        },
                        label = { Text(intervalLabel) },
                        placeholder = { Text(intervalHint) },
                        isError = intervalInvalid,
                        supportingText =
                            if (intervalInvalid) {
                                { Text(intervalInvalidLabel, color = MaterialTheme.colorScheme.error) }
                            } else {
                                null
                            },
                        singleLine = true,
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(daysLabel, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        dayLabels.forEachIndexed { index, label ->
                            val isoDay = index + 1
                            FilterChip(
                                selected = isoDay in days,
                                onClick = {
                                    days = if (isoDay in days) days - isoDay else days + isoDay
                                },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val times = parsedTimes()
                    val interval = parsedInterval()
                    when {
                        asNeeded -> onSave(emptyList(), days, true, interval)
                        intervalText.isNotBlank() && interval == null -> intervalInvalid = true
                        times.isNotEmpty() -> onSave(times, days, false, interval)
                        else -> invalid = true
                    }
                },
            ) {
                Text(saveLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(cancelLabel) }
        },
    )
}
