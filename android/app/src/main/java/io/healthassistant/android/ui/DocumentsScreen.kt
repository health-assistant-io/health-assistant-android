package io.healthassistant.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.healthassistant.android.R
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.android.data.DocumentUploader
import io.healthassistant.android.data.cache.ObservationDatabase
import io.healthassistant.android.data.cache.RoomCaches
import io.healthassistant.android.data.repository.BridgeDocumentByteGateway
import io.healthassistant.android.data.repository.BridgeDocumentGateway
import io.healthassistant.android.intake.CameraCapture
import io.healthassistant.android.ui.components.ListSkeleton
import io.healthassistant.android.ui.theme.spacing
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.data.DocumentDateFilter
import io.healthassistant.shared.data.DocumentHubFilter
import io.healthassistant.shared.data.DocumentOcrFilter
import io.healthassistant.shared.data.DocumentOcrState
import io.healthassistant.shared.data.DocumentSummary
import io.healthassistant.shared.data.DocumentTypeFilter
import io.healthassistant.shared.data.cache.DocumentByteStore
import io.healthassistant.shared.data.ocrState
import io.healthassistant.shared.data.repository.ConnectivityProvider
import io.healthassistant.shared.data.repository.DocumentByteRepository
import io.healthassistant.shared.data.repository.DocumentRepository
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentsRoute(
    client: BridgeClient,
    onBack: () -> Unit,
    onOpenExam: (String) -> Unit,
    onPreviewImage: (docId: String, filename: String?) -> Unit,
    onConnectionChanged: () -> Unit = {},
) {
    SecureDocumentScreen()
    val context = androidx.compose.ui.platform.LocalContext.current
    val db: ObservationDatabase = koinInject()
    val byteStore: DocumentByteStore = koinInject()
    val connectivity: ConnectivityProvider = koinInject()
    val queueProvider: io.healthassistant.android.data.MutationQueueProvider = koinInject()
    val credentialStore: CredentialStore = koinInject()
    val queue = remember(client) { queueProvider.forClient(client) }
    val uploader: DocumentUploader = remember(context, queueProvider) { queueProvider.documentUploads(context) }
    val caches = remember(client) { RoomCaches(db, client.integrationId) }
    val docRepo =
        remember(client) {
            DocumentRepository(caches.documents, BridgeDocumentGateway(client), connectivity, caches.meta)
        }
    val byteRepo =
        remember(client) {
            DocumentByteRepository(byteStore, caches.documents, BridgeDocumentByteGateway(client), connectivity)
        }
    val vm: DocumentsViewModel =
        viewModel(
            key = "documents-${client.integrationId}",
            factory =
                DocumentsViewModel.factory(
                    docRepo = docRepo,
                    byteRepo = byteRepo,
                    queue = queue,
                    uploader = uploader,
                    credentials = credentialStore,
                    drainAfterQueue = {
                        io.healthassistant.android.work.SyncScheduler
                            .syncNow(context)
                    },
                    onConnectionChanged = onConnectionChanged,
                ),
        )
    val state by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var showTargetDialog by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf(IntakeAction.FILE) }
    var pendingTarget by remember { mutableStateOf<String?>(null) }
    var cameraUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var cameraFile by remember { mutableStateOf<java.io.File?>(null) }
    var cameraTarget by remember { mutableStateOf<String?>(null) }

    val picker =
        androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts
                .OpenDocument(),
        ) { uri ->
            if (uri != null) vm.upload(uri, context, pendingTarget)
        }
    val cameraLauncher =
        androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts
                .TakePicture(),
        ) { saved ->
            val file = cameraFile
            val uri = cameraUri
            val target = cameraTarget
            cameraFile = null
            cameraUri = null
            if (!saved) {
                CameraCapture.discard(file)
                return@rememberLauncherForActivityResult
            }
            if (file != null && uri != null) {
                scope.launch {
                    val before = credentialStore.load()?.integrationId
                    val result = CameraCapture(uploader).capture(file, uri, context.contentResolver, target)
                    vm.captured(result, context, before)
                }
            }
        }
    val launchCamera: (String) -> Unit = { target ->
        val file = CameraCapture.newPhoto(context)
        val uri = CameraCapture.uri(context, file)
        cameraFile = file
        cameraUri = uri
        cameraTarget = target
        runCatching { cameraLauncher.launch(uri) }.onFailure {
            CameraCapture.discard(file)
            cameraFile = null
            cameraUri = null
        }
    }

    DocumentsScreen(
        state = state,
        onBack = onBack,
        onFilterChange = vm::setFilter,
        onOpenDocument = { doc -> vm.openDocument(doc, context, onPreviewImage) },
        onDownloadDocument = { doc -> vm.downloadDocument(doc, context) },
        onOpenExam = onOpenExam,
        onUploadClick = {
            pendingAction = IntakeAction.FILE
            showTargetDialog = true
        },
        onCaptureClick = {
            pendingAction = IntakeAction.CAMERA
            showTargetDialog = true
        },
        onCancelUpload = vm::cancelUpload,
        onRetry = vm::reload,
    )

    if (showTargetDialog) {
        UploadTargetDialog(
            connections = state.connections,
            activeId = state.activeConnectionId,
            onPick = { id ->
                pendingTarget = id
                showTargetDialog = false
                when (pendingAction) {
                    IntakeAction.FILE -> picker.launch(arrayOf("application/pdf", "image/*", "*/*"))
                    IntakeAction.CAMERA -> launchCamera(id)
                }
            },
            onDismiss = { showTargetDialog = false },
        )
    }
}

private enum class IntakeAction { FILE, CAMERA }

@Composable
internal fun UploadTargetDialog(
    connections: List<DocumentConnectionOption>,
    activeId: String?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.documents_upload_target)) },
        text = {
            Column {
                connections.forEach { connection ->
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { onPick(connection.id) }
                                .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.RadioButton(
                            selected = connection.id == activeId,
                            onClick = { onPick(connection.id) },
                        )
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(connection.label, style = MaterialTheme.typography.bodyLarge)
                            if (connection.id == activeId) {
                                Text(
                                    stringResource(R.string.documents_active_patient),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentsScreen(
    state: DocumentsUiState,
    onBack: () -> Unit,
    onFilterChange: (DocumentHubFilter) -> Unit,
    onOpenDocument: (DocumentSummary) -> Unit,
    onDownloadDocument: (DocumentSummary) -> Unit,
    onOpenExam: (String) -> Unit,
    onUploadClick: () -> Unit,
    onCaptureClick: () -> Unit = {},
    onCancelUpload: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uploadLabel = stringResource(R.string.documents_upload)
    val captureLabel = stringResource(R.string.documents_take_photo)
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.records_documents_section)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = onCaptureClick) {
                        Icon(Icons.Outlined.PhotoCamera, contentDescription = captureLabel)
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onUploadClick,
                modifier = Modifier.semantics { contentDescription = uploadLabel },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(uploadLabel) },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = state.filter.query,
                onValueChange = { onFilterChange(state.filter.copy(query = it)) },
                label = { Text(stringResource(R.string.documents_search_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.spacing.md, vertical = MaterialTheme.spacing.sm),
            )
            FilterRow {
                FilterLabel(R.string.documents_filter_type)
                TypeChip(DocumentTypeFilter.ALL, state.filter, onFilterChange)
                TypeChip(DocumentTypeFilter.PDF, state.filter, onFilterChange)
                TypeChip(DocumentTypeFilter.IMAGE, state.filter, onFilterChange)
                TypeChip(DocumentTypeFilter.OTHER, state.filter, onFilterChange)
            }
            FilterRow {
                FilterLabel(R.string.documents_filter_status)
                OcrChip(DocumentOcrFilter.ALL, state.filter, onFilterChange)
                OcrChip(DocumentOcrFilter.PENDING, state.filter, onFilterChange)
                OcrChip(DocumentOcrFilter.PROCESSING, state.filter, onFilterChange)
                OcrChip(DocumentOcrFilter.PROCESSED, state.filter, onFilterChange)
                OcrChip(DocumentOcrFilter.FAILED, state.filter, onFilterChange)
            }
            FilterRow {
                FilterLabel(R.string.documents_filter_date)
                DateChip(DocumentDateFilter.ALL, state.filter, onFilterChange)
                DateChip(DocumentDateFilter.LAST_30_DAYS, state.filter, onFilterChange)
                DateChip(DocumentDateFilter.LAST_90_DAYS, state.filter, onFilterChange)
                DateChip(DocumentDateFilter.LAST_YEAR, state.filter, onFilterChange)
            }

            if (state.pendingUploads.isNotEmpty()) {
                Column(Modifier.padding(horizontal = MaterialTheme.spacing.md)) {
                    state.pendingUploads.forEach { pending ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                pending.filename ?: stringResource(R.string.records_unnamed_document),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                stringResource(R.string.documents_status_pending),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                            IconButton(onClick = { onCancelUpload(pending.id) }) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.documents_cancel_upload),
                                )
                            }
                        }
                    }
                }
            }

            state.mutationIssue?.let { issue ->
                Text(
                    text =
                        when (issue) {
                            MutationIssue.CONFLICT -> stringResource(R.string.records_docs_load_failed)
                            MutationIssue.REJECTED -> stringResource(R.string.records_docs_load_failed)
                            MutationIssue.NEEDS_CONNECTION -> stringResource(R.string.records_doc_not_downloaded)
                            MutationIssue.FEATURE_DISABLED -> stringResource(R.string.mutation_feature_disabled)
                        },
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = MaterialTheme.spacing.md, vertical = MaterialTheme.spacing.xs),
                )
            }

            when {
                state.error ->
                    Column(Modifier.padding(MaterialTheme.spacing.md)) {
                        Text(stringResource(R.string.records_docs_load_failed))
                        TextButton(onClick = onRetry) { Text(stringResource(R.string.documents_retry)) }
                    }
                !state.loaded ->
                    ListSkeleton(
                        rows = 4,
                        modifier = Modifier.padding(MaterialTheme.spacing.md),
                    )
                state.loaded && state.visible.isEmpty() ->
                    Text(
                        stringResource(R.string.documents_empty),
                        modifier = Modifier.padding(MaterialTheme.spacing.md),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                else ->
                    LazyColumn(
                        contentPadding = PaddingValues(MaterialTheme.spacing.md),
                        verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.sm),
                    ) {
                        items(state.visible, key = { it.id }) { doc ->
                            DocumentRow(
                                doc = doc,
                                onOpen = { onOpenDocument(doc) },
                                onDownload = { onDownloadDocument(doc) },
                                onOpenExam = doc.examinationId?.let { examId -> { onOpenExam(examId) } },
                            )
                        }
                    }
            }
        }
    }
}

@Composable
private fun FilterRow(content: @Composable () -> Unit) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = MaterialTheme.spacing.md),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.xs),
    ) {
        content()
    }
}

@Composable
private fun FilterLabel(labelRes: Int) {
    Text(
        text = stringResource(labelRes),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = MaterialTheme.spacing.sm),
    )
}

@Composable
private fun TypeChip(
    value: DocumentTypeFilter,
    filter: DocumentHubFilter,
    onFilterChange: (DocumentHubFilter) -> Unit,
) {
    FilterChip(
        selected = filter.type == value,
        onClick = { onFilterChange(filter.copy(type = value)) },
        label = { Text(stringResource(typeLabel(value))) },
    )
}

@Composable
private fun OcrChip(
    value: DocumentOcrFilter,
    filter: DocumentHubFilter,
    onFilterChange: (DocumentHubFilter) -> Unit,
) {
    FilterChip(
        selected = filter.ocr == value,
        onClick = { onFilterChange(filter.copy(ocr = value)) },
        label = { Text(stringResource(ocrLabel(value))) },
    )
}

@Composable
private fun DateChip(
    value: DocumentDateFilter,
    filter: DocumentHubFilter,
    onFilterChange: (DocumentHubFilter) -> Unit,
) {
    FilterChip(
        selected = filter.date == value,
        onClick = { onFilterChange(filter.copy(date = value)) },
        label = { Text(stringResource(dateLabel(value))) },
    )
}

@Composable
private fun DocumentRow(
    doc: DocumentSummary,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onOpenExam: (() -> Unit)?,
) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(MaterialTheme.spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Description, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(horizontal = MaterialTheme.spacing.md)) {
                Text(
                    doc.filename ?: stringResource(R.string.records_unnamed_document),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(doc.createdAt?.take(10), doc.displaySize).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Text(
                        stringResource(ocrStateLabel(doc.ocrState())),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
            if (onOpenExam != null) {
                TextButton(onClick = onOpenExam) { Text(stringResource(R.string.documents_open_exam)) }
            }
            IconButton(onClick = onDownload) {
                Icon(Icons.Outlined.Download, contentDescription = stringResource(R.string.documents_download))
            }
        }
    }
}

private fun typeLabel(value: DocumentTypeFilter): Int =
    when (value) {
        DocumentTypeFilter.ALL -> R.string.documents_filter_all
        DocumentTypeFilter.PDF -> R.string.documents_type_pdf
        DocumentTypeFilter.IMAGE -> R.string.documents_type_image
        DocumentTypeFilter.OTHER -> R.string.documents_type_other
    }

private fun dateLabel(value: DocumentDateFilter): Int =
    when (value) {
        DocumentDateFilter.ALL -> R.string.documents_filter_all
        DocumentDateFilter.LAST_30_DAYS -> R.string.documents_date_30
        DocumentDateFilter.LAST_90_DAYS -> R.string.documents_date_90
        DocumentDateFilter.LAST_YEAR -> R.string.documents_date_year
    }

private fun ocrLabel(value: DocumentOcrFilter): Int =
    when (value) {
        DocumentOcrFilter.ALL -> R.string.documents_filter_all
        DocumentOcrFilter.PENDING -> R.string.documents_status_pending
        DocumentOcrFilter.PROCESSING -> R.string.documents_status_processing
        DocumentOcrFilter.PROCESSED -> R.string.documents_status_processed
        DocumentOcrFilter.FAILED -> R.string.documents_status_failed
    }

private fun ocrStateLabel(value: DocumentOcrState): Int =
    when (value) {
        DocumentOcrState.PENDING -> R.string.documents_status_pending
        DocumentOcrState.PROCESSING -> R.string.documents_status_processing
        DocumentOcrState.PROCESSED -> R.string.documents_status_processed
        DocumentOcrState.FAILED -> R.string.documents_status_failed
        DocumentOcrState.UNKNOWN -> R.string.documents_status_unknown
    }
