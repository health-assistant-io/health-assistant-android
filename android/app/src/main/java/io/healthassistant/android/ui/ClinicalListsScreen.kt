package io.healthassistant.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.LocalHospital
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.healthassistant.android.R
import io.healthassistant.android.data.MutationQueueProvider
import io.healthassistant.android.data.PullSyncRepository
import io.healthassistant.android.data.cache.ObservationDatabase
import io.healthassistant.android.data.cache.RoomCaches
import io.healthassistant.android.data.repository.BridgeClinicalRecordGateway
import io.healthassistant.android.ui.components.DetailRow
import io.healthassistant.android.ui.components.RecordDetailSheet
import io.healthassistant.android.ui.components.StaleChipSlot
import io.healthassistant.android.work.SyncScheduler
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.ClinicalEvent
import io.healthassistant.bridge.Vaccine
import io.healthassistant.shared.data.cache.CacheDomain
import io.healthassistant.shared.data.displayName
import io.healthassistant.shared.data.repository.ClinicalRecordRepository
import io.healthassistant.shared.data.repository.ConnectivityProvider
import org.koin.compose.koinInject

/**
 * Phase H — the Vaccines screen (list-only for v2). Renders each vaccination's
 * name + administered date. Pure state + lambdas.
 */
@Composable
fun VaccinesRoute(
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
    val repo =
        remember(form) {
            ClinicalRecordRepository(caches.records, BridgeClinicalRecordGateway(form.client), connectivity, caches.meta)
        }
    val vm: VaccinesViewModel =
        viewModel(
            key = "vaccines-${form.connectionId}",
            factory = VaccinesViewModel.factory(queue, repo, { SyncScheduler.syncNow(context) }, pullSync),
        )
    val state by vm.state.collectAsStateWithLifecycle()
    val staleMeta by caches.meta.observe(CacheDomain.VACCINES).collectAsStateWithLifecycle(initialValue = null)
    val online = rememberConnectivity() == Connectivity.Online
    VaccinesScreen(
        state = state,
        staleMeta = staleMeta,
        online = online,
        onRetry = { vm.reload() },
        onBack = onBack,
        onAdd = { name, date -> vm.create(name, date) },
        onEdit = { id, name, status, date, note -> vm.edit(id, name, status, date, note) },
        onDelete = { vm.delete(it) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaccinesScreen(
    state: VaccinesUiState,
    staleMeta: io.healthassistant.shared.data.cache.CacheMetaState? = null,
    online: Boolean = true,
    onRetry: () -> Unit = {},
    onBack: () -> Unit,
    onAdd: (name: String, administeredAt: String?) -> Unit = { _, _ -> },
    onEdit: (id: String, name: String?, status: String?, administeredAt: String?, note: String?) -> Unit = { _, _, _, _, _ -> },
    onDelete: (id: String) -> Unit = {},
) {
    var selected by remember { mutableStateOf<Vaccine?>(null) }
    var editing by remember { mutableStateOf<Vaccine?>(null) }
    var pendingDelete by remember { mutableStateOf<Vaccine?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.vaccines_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAdd = true }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.vaccines_add))
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.error != null && state.vaccines.isEmpty() && state.pending.isEmpty() ->
                    Text(
                        state.error ?: "",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    )
                state.vaccines.isEmpty() && state.pending.isEmpty() ->
                    Text(
                        stringResource(R.string.vaccines_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    )
                else ->
                    LazyColumn(Modifier.fillMaxSize()) {
                        item { StaleChipSlot(meta = staleMeta, online = online, onRetry = onRetry) }
                        items(state.pending, key = { "pending-${it.id}" }) { pending ->
                            ListItem(
                                headlineContent = { Text(pending.name.ifBlank { stringResource(R.string.records_pending) }) },
                                supportingContent = { Text(stringResource(R.string.records_pending)) },
                            )
                        }
                        items(state.vaccines, key = { it.id }) { vaccine ->
                            ListItem(
                                leadingContent = {
                                    Icon(
                                        Icons.Outlined.Shield,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                },
                                headlineContent = {
                                    Text(
                                        vaccine.displayName ?: stringResource(R.string.vaccines_unknown),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                supportingContent = {
                                    vaccine.administeredAt?.takeIf { it.isNotBlank() }?.let {
                                        Text(shortDate(it), maxLines = 1)
                                    }
                                },
                                trailingContent = {
                                    Row {
                                        IconButton(onClick = { editing = vaccine }, modifier = Modifier.size(40.dp)) {
                                            Icon(
                                                Icons.Outlined.Edit,
                                                contentDescription = stringResource(R.string.action_edit),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                        IconButton(onClick = { pendingDelete = vaccine }, modifier = Modifier.size(40.dp)) {
                                            Icon(
                                                Icons.Outlined.DeleteOutline,
                                                contentDescription = stringResource(R.string.action_remove),
                                                tint = MaterialTheme.colorScheme.error,
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.clickable { selected = vaccine },
                            )
                        }
                    }
            }
            (state.error ?: state.mutationIssue?.let { stringResource(it.messageRes()) })?.let { err ->
                Text(
                    err,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
                )
            }
        }
    }

    if (showAdd) {
        VaccineEditDialog(
            title = stringResource(R.string.vaccines_add),
            name = "",
            status = "completed",
            administeredAt = "",
            note = "",
            confirmLabel = stringResource(R.string.action_add),
            onDismiss = { showAdd = false },
            onSubmit = { nameText, statusText, dateText, noteText ->
                showAdd = false
                onAdd(nameText, dateText)
            },
        )
    }
    editing?.let { vaccine ->
        VaccineEditDialog(
            title = stringResource(R.string.vaccines_edit),
            name = vaccine.displayName.orEmpty(),
            status = vaccine.status.orEmpty(),
            administeredAt = vaccine.administeredAt.orEmpty(),
            note = vaccine.note.orEmpty(),
            confirmLabel = stringResource(R.string.action_save),
            onDismiss = { editing = null },
            onSubmit = { nameText, statusText, dateText, noteText ->
                editing = null
                onEdit(
                    vaccine.id,
                    nameText,
                    statusText.takeIf { it.isNotBlank() },
                    dateText.takeIf { it.isNotBlank() },
                    noteText.takeIf { it.isNotBlank() },
                )
            },
        )
    }
    pendingDelete?.let { vaccine ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = {
                Text(
                    stringResource(
                        R.string.vaccines_delete_confirm,
                        vaccine.displayName ?: stringResource(R.string.vaccines_fallback),
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    onDelete(vaccine.id)
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    selected?.let { vaccine ->
        RecordDetailSheet(
            title = vaccine.displayName ?: stringResource(R.string.vaccines_unknown),
            rows =
                listOf(
                    DetailRow(stringResource(R.string.detail_administered), vaccine.administeredAt?.take(10)),
                    DetailRow(stringResource(R.string.detail_dose), vaccine.doseNumber),
                    DetailRow(stringResource(R.string.detail_lot), vaccine.lotNumber),
                    DetailRow(stringResource(R.string.detail_manufacturer), vaccine.manufacturer),
                    DetailRow(stringResource(R.string.detail_location), vaccine.location),
                    DetailRow(stringResource(R.string.detail_note), vaccine.note),
                ),
            onDismiss = { selected = null },
        )
    }
}

@Composable
private fun VaccineEditDialog(
    title: String,
    name: String,
    status: String,
    administeredAt: String,
    note: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onSubmit: (name: String, status: String, administeredAt: String, note: String) -> Unit,
) {
    var nameText by remember { mutableStateOf(name) }
    var statusText by remember { mutableStateOf(status) }
    var dateText by remember { mutableStateOf(administeredAt) }
    var noteText by remember { mutableStateOf(note) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(value = nameText, onValueChange = {
                    nameText = it
                }, label = { Text(stringResource(R.string.vaccine_field_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(value = statusText, onValueChange = {
                    statusText = it
                }, label = { Text(stringResource(R.string.vaccine_field_status)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(value = dateText, onValueChange = {
                    dateText = it
                }, label = {
                    Text(
                        stringResource(R.string.vaccine_field_administered),
                    )
                }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text(stringResource(R.string.detail_note)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = nameText.isNotBlank(),
                onClick = { onSubmit(nameText.trim(), statusText.trim(), dateText.trim(), noteText.trim()) },
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/**
 * Phase H — the Clinical Events screen (list-only for v2; the rich detail +
 * recurrence logging stay in the PWA). Renders each event's type name + status.
 */
@Composable
fun ClinicalEventsRoute(
    client: BridgeClient,
    onBack: () -> Unit,
    onOpenEvent: (String) -> Unit = {},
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
    val repo =
        remember(form) {
            ClinicalRecordRepository(caches.records, BridgeClinicalRecordGateway(form.client), connectivity, caches.meta)
        }
    val vm: ClinicalEventsViewModel =
        viewModel(
            key = "clinical-events-${form.connectionId}",
            factory = ClinicalEventsViewModel.factory(queue, repo, { SyncScheduler.syncNow(context) }, pullSync),
        )
    val state by vm.state.collectAsStateWithLifecycle()
    val staleMeta by caches.meta.observe(CacheDomain.CLINICAL_EVENTS).collectAsStateWithLifecycle(initialValue = null)
    val online = rememberConnectivity() == Connectivity.Online
    ClinicalEventsScreen(
        state = state,
        staleMeta = staleMeta,
        online = online,
        onRetry = { vm.reload() },
        onBack = onBack,
        onOpenEvent = onOpenEvent,
        onAdd = { vm.create(it) },
        onDelete = { vm.delete(it) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClinicalEventsScreen(
    state: ClinicalEventsUiState,
    staleMeta: io.healthassistant.shared.data.cache.CacheMetaState? = null,
    online: Boolean = true,
    onRetry: () -> Unit = {},
    onBack: () -> Unit,
    onOpenEvent: (String) -> Unit = {},
    onAdd: (title: String) -> Unit = {},
    onDelete: (id: String) -> Unit = {},
) {
    var showAdd by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ClinicalEvent?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.events_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAdd = true }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.events_add))
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.error != null && state.events.isEmpty() && state.pending.isEmpty() ->
                    Text(
                        state.error ?: "",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    )
                state.events.isEmpty() && state.pending.isEmpty() ->
                    Text(
                        stringResource(R.string.events_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    )
                else ->
                    LazyColumn(Modifier.fillMaxSize()) {
                        item { StaleChipSlot(meta = staleMeta, online = online, onRetry = onRetry) }
                        items(state.pending, key = { "pending-${it.id}" }) { pending ->
                            ListItem(
                                headlineContent = { Text(pending.title.ifBlank { stringResource(R.string.records_pending) }) },
                                supportingContent = { Text(stringResource(R.string.records_pending)) },
                            )
                        }
                        items(state.events, key = { it.id }) { event ->
                            ListItem(
                                leadingContent = {
                                    Icon(
                                        Icons.Outlined.LocalHospital,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                },
                                headlineContent = {
                                    Text(
                                        event.typeName ?: event.title ?: event.typeSlug ?: event.id,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                supportingContent = {
                                    val meta =
                                        buildList {
                                            event.status?.takeIf { it.isNotBlank() }?.let {
                                                add(it.replaceFirstChar(Char::uppercase))
                                            }
                                            event.onsetDate?.takeIf { it.isNotBlank() }?.let { add(shortDate(it)) }
                                        }
                                    if (meta.isNotEmpty()) Text(meta.joinToString(" · "), maxLines = 1)
                                },
                                trailingContent = {
                                    IconButton(onClick = { pendingDelete = event }, modifier = Modifier.size(40.dp)) {
                                        Icon(
                                            Icons.Outlined.DeleteOutline,
                                            contentDescription = stringResource(R.string.action_remove),
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                },
                                modifier = Modifier.clickable { onOpenEvent(event.id) },
                            )
                        }
                    }
            }
            (state.error ?: state.mutationIssue?.let { stringResource(it.messageRes()) })?.let { err ->
                Text(
                    err,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
                )
            }
        }
    }

    if (showAdd) {
        var title by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text(stringResource(R.string.events_add_title)) },
            text = {
                OutlinedTextField(value = title, onValueChange = {
                    title = it
                }, label = { Text(stringResource(R.string.events_field_title)) }, singleLine = true)
            },
            confirmButton = {
                TextButton(enabled = title.isNotBlank(), onClick = {
                    showAdd = false
                    onAdd(title.trim())
                }) { Text(stringResource(R.string.action_add)) }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    pendingDelete?.let { event ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.events_delete_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    onDelete(event.id)
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** Best-effort `YYYY-MM-DD` (or `YYYY-MM-DDTHH:MM…`) → a short date label. */
internal fun shortDate(iso: String): String {
    val date = iso.takeIf { it.length >= 10 }?.take(10) ?: return iso
    return date
}
