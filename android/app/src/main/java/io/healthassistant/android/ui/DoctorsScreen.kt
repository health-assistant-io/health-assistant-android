package io.healthassistant.android.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.LocalHospital
import androidx.compose.material.icons.outlined.Phone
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.android.R
import io.healthassistant.android.data.MutationQueueProvider
import io.healthassistant.android.work.SyncScheduler
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.bridge.Doctor
import io.healthassistant.shared.data.RecordEdits
import io.healthassistant.shared.sync.MutationOutcome
import io.healthassistant.shared.sync.MutationQueue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

data class DoctorsUiState(
    val loading: Boolean = true,
    val doctors: List<Doctor> = emptyList(),
    val failed: Boolean = false,
    val mutationIssue: MutationIssue? = null,
)

/** R6 — the tenant doctor directory (`GET /doctors`, tenant-scoped) with
 *  W3.5.1 create/edit/delete through the outbox. */
class DoctorsViewModel(
    private val client: BridgeClient,
    private val queue: MutationQueue,
    private val drainAfterQueue: () -> Unit = {},
) : ViewModel() {
    private val _state = MutableStateFlow(DoctorsUiState())
    val state: StateFlow<DoctorsUiState> = _state
    private val edits = RecordEdits(queue)

    init {
        reload()
    }

    fun reload() {
        _state.value = _state.value.copy(loading = _state.value.doctors.isEmpty(), failed = false)
        viewModelScope.launch {
            val docs = runCatching { client.getDoctors().data }.getOrNull()
            _state.value =
                if (docs == null) {
                    _state.value.copy(loading = false, failed = true)
                } else {
                    _state.value.copy(loading = false, doctors = docs, failed = false)
                }
        }
    }

    fun add(
        name: String,
        specialty: String?,
        phone: String?,
        email: String?,
    ) {
        if (name.isBlank()) return
        viewModelScope.launch {
            _state.value = _state.value.copy(mutationIssue = null)
            when (
                val outcome =
                    runCatching {
                        edits.createDoctor(
                            name.trim(),
                            specialty?.trim()?.takeIf {
                                it.isNotBlank()
                            },
                            phone?.trim()?.takeIf { it.isNotBlank() },
                            email?.trim()?.takeIf { it.isNotBlank() },
                        )
                    }.getOrNull()
            ) {
                null, is MutationOutcome.Rejected -> _state.value = _state.value.copy(mutationIssue = MutationIssue.REJECTED)
                is MutationOutcome.Conflict -> _state.value = _state.value.copy(mutationIssue = MutationIssue.CONFLICT)
                is MutationOutcome.RetryLater -> _state.value = _state.value.copy(mutationIssue = MutationIssue.NEEDS_CONNECTION)
                is MutationOutcome.Queued, is MutationOutcome.Sent -> {
                    drainAfterQueue()
                    reload()
                }
            }
        }
    }

    fun edit(
        id: String,
        name: String?,
        specialty: String?,
        phone: String?,
        email: String?,
    ) {
        viewModelScope.launch {
            _state.value = _state.value.copy(mutationIssue = null)
            when (
                val outcome =
                    runCatching {
                        edits.editDoctor(
                            id,
                            name?.trim()?.takeIf {
                                it.isNotBlank()
                            },
                            specialty?.trim()?.takeIf {
                                it.isNotBlank()
                            },
                            phone?.trim()?.takeIf { it.isNotBlank() },
                            email?.trim()?.takeIf {
                                it
                                    .isNotBlank()
                            },
                        )
                    }.getOrNull()
            ) {
                null, is MutationOutcome.Rejected -> _state.value = _state.value.copy(mutationIssue = MutationIssue.REJECTED)
                is MutationOutcome.Conflict -> _state.value = _state.value.copy(mutationIssue = MutationIssue.CONFLICT)
                is MutationOutcome.RetryLater -> _state.value = _state.value.copy(mutationIssue = MutationIssue.NEEDS_CONNECTION)
                is MutationOutcome.Queued, is MutationOutcome.Sent -> {
                    drainAfterQueue()
                    reload()
                }
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(mutationIssue = null)
            when (val outcome = edits.deleteDoctor(id, offline = true)) {
                is MutationOutcome.Conflict -> _state.value = _state.value.copy(mutationIssue = MutationIssue.CONFLICT)
                is MutationOutcome.Rejected -> _state.value = _state.value.copy(mutationIssue = MutationIssue.REJECTED)
                is MutationOutcome.RetryLater -> _state.value = _state.value.copy(mutationIssue = MutationIssue.NEEDS_CONNECTION)
                is MutationOutcome.Queued, is MutationOutcome.Sent -> {
                    drainAfterQueue()
                    reload()
                }
            }
        }
    }

    companion object {
        fun factory(
            client: BridgeClient,
            queue: MutationQueue,
            drainAfterQueue: () -> Unit = {},
        ) = viewModelFactory {
            initializer { DoctorsViewModel(client, queue, drainAfterQueue) }
        }
    }
}

@Composable
fun DoctorsRoute(
    client: BridgeClient,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val queueProvider: MutationQueueProvider = koinInject()
    val queue = remember(client) { queueProvider.forClient(client) }
    val vm: DoctorsViewModel =
        viewModel(
            key = "doctors-${client.integrationId}",
            factory = DoctorsViewModel.factory(client, queue, { SyncScheduler.syncNow(context) }),
        )
    val state by vm.state.collectAsStateWithLifecycle()
    DoctorsScreen(
        state = state,
        onBack = onBack,
        onRetry = vm::reload,
        onAdd = { name, specialty, phone, email -> vm.add(name, specialty, phone, email) },
        onEdit = { id, name, specialty, phone, email -> vm.edit(id, name, specialty, phone, email) },
        onDelete = { vm.delete(it) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DoctorsScreen(
    state: DoctorsUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onAdd: (name: String, specialty: String?, phone: String?, email: String?) -> Unit = { _, _, _, _ -> },
    onEdit: (id: String, name: String?, specialty: String?, phone: String?, email: String?) -> Unit = { _, _, _, _, _ -> },
    onDelete: (id: String) -> Unit = {},
) {
    val context = LocalContext.current
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Doctor?>(null) }
    var pendingDelete by remember { mutableStateOf<Doctor?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.doctors_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { adding = true }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.doctors_add))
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
                        Text(stringResource(R.string.doctors_failed), color = MaterialTheme.colorScheme.error)
                        androidx.compose.material3.TextButton(onClick = onRetry) {
                            Text(stringResource(R.string.action_retry))
                        }
                    }
                state.doctors.isEmpty() ->
                    Text(
                        stringResource(R.string.doctors_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    )
                else ->
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(state.doctors, key = { it.id }) { doctor ->
                            ListItem(
                                leadingContent = {
                                    Icon(
                                        Icons.Outlined.LocalHospital,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                },
                                headlineContent = {
                                    Text(doctor.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = {
                                    doctor.specialty?.let {
                                        Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                },
                                trailingContent = {
                                    androidx.compose.foundation.layout.Row {
                                        doctor.email?.let { email ->
                                            IconButton(onClick = {
                                                runCatching {
                                                    context.startActivity(
                                                        Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$email")),
                                                    )
                                                }
                                            }) { Icon(Icons.Outlined.Email, contentDescription = stringResource(R.string.doctors_email)) }
                                        }
                                        doctor.phone?.let { phone ->
                                            IconButton(onClick = {
                                                runCatching {
                                                    context.startActivity(
                                                        Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")),
                                                    )
                                                }
                                            }) { Icon(Icons.Outlined.Phone, contentDescription = stringResource(R.string.doctors_call)) }
                                        }
                                        IconButton(onClick = { editing = doctor }) {
                                            Icon(
                                                Icons.Outlined.Edit,
                                                contentDescription = stringResource(R.string.action_edit),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                        IconButton(onClick = { pendingDelete = doctor }) {
                                            Icon(
                                                Icons.Outlined.DeleteOutline,
                                                contentDescription = stringResource(R.string.action_remove),
                                                tint = MaterialTheme.colorScheme.error,
                                            )
                                        }
                                    }
                                },
                            )
                        }
                    }
            }
            state.mutationIssue?.let { issue ->
                Text(
                    stringResource(issue.messageRes()),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
                )
            }
        }
    }

    if (adding) {
        DoctorEditDialog(
            title = stringResource(R.string.doctors_add),
            name = "",
            specialty = "",
            phone = "",
            email = "",
            confirmLabel = stringResource(R.string.action_add),
            onDismiss = { adding = false },
            onSubmit = { name, specialty, phone, email ->
                adding = false
                onAdd(name, specialty, phone, email)
            },
        )
    }
    editing?.let { doctor ->
        DoctorEditDialog(
            title = stringResource(R.string.doctors_edit_title),
            name = doctor.name,
            specialty = doctor.specialty.orEmpty(),
            phone = doctor.phone.orEmpty(),
            email = doctor.email.orEmpty(),
            confirmLabel = stringResource(R.string.action_save),
            onDismiss = { editing = null },
            onSubmit = { name, specialty, phone, email ->
                editing = null
                onEdit(
                    doctor.id,
                    name,
                    specialty.takeIf { it.isNotBlank() },
                    phone.takeIf { it.isNotBlank() },
                    email.takeIf { it.isNotBlank() },
                )
            },
        )
    }
    pendingDelete?.let { doctor ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.doctors_delete_confirm, doctor.name)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    onDelete(doctor.id)
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun DoctorEditDialog(
    title: String,
    name: String,
    specialty: String,
    phone: String,
    email: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onSubmit: (name: String, specialty: String, phone: String, email: String) -> Unit,
) {
    var nameText by remember { mutableStateOf(name) }
    var specialtyText by remember { mutableStateOf(specialty) }
    var phoneText by remember { mutableStateOf(phone) }
    var emailText by remember { mutableStateOf(email) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(value = nameText, onValueChange = {
                    nameText = it
                }, label = { Text(stringResource(R.string.doctors_name_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = specialtyText, onValueChange = {
                    specialtyText = it
                }, label = {
                    Text(
                        stringResource(R.string.doctors_specialty_label),
                    )
                }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = phoneText, onValueChange = {
                    phoneText = it
                }, label = { Text(stringResource(R.string.doctors_phone_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = emailText, onValueChange = {
                    emailText = it
                }, label = { Text(stringResource(R.string.doctors_email_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = nameText.isNotBlank(), onClick = {
                onSubmit(nameText.trim(), specialtyText.trim(), phoneText.trim(), emailText.trim())
            }) {
                Text(confirmLabel)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
