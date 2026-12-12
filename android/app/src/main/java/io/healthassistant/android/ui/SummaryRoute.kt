package io.healthassistant.android.ui

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.healthassistant.android.R
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.android.data.DocumentOpener
import io.healthassistant.android.data.MutationQueueProvider
import io.healthassistant.android.data.PreferencesShareRevokeJournal
import io.healthassistant.android.data.SummaryLocalCache
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.data.BridgeShareGateway
import io.healthassistant.shared.data.BridgeSummaryGateway
import io.healthassistant.shared.data.SummaryPdfResult
import io.healthassistant.shared.data.SummaryUiState
import io.healthassistant.shared.data.repository.ConnectivityProvider
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import java.util.Locale

/**
 * The stateful summary destination: builds the per-connection VM, applies
 * FLAG_SECURE for the whole screen, and turns an active-patient change into a
 * close-and-notice instead of relabelling the old content. The link flow is
 * hosted here so the preview renders the exact [SummaryView] the summary shows.
 */
@Composable
fun SummaryRoute(
    client: BridgeClient,
    patientFallback: String?,
    online: Boolean,
    onBack: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenBiomarker: (String) -> Unit,
    onOpenExam: (String) -> Unit,
    onOpenSharedLinks: () -> Unit = {},
    shareLinksVisible: Boolean = true,
    openShareOnLaunch: Boolean = false,
    onRescoped: (String?) -> Unit = {},
) {
    val queueProvider: MutationQueueProvider = koinInject()
    val connectivity: ConnectivityProvider = koinInject()
    val credentials: CredentialStore = koinInject()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pdfShareLabel = stringResource(R.string.share_as_pdf)
    val connectionId = client.integrationId
    val queue = remember(connectionId) { queueProvider.forClient(client) }
    val cache = remember(connectionId) { SummaryLocalCache(context, connectionId) }
    val gateway = remember(client) { BridgeSummaryGateway(client) }
    val shareGateway = remember(client) { BridgeShareGateway(client) }
    val revokeJournal = remember(context) { PreferencesShareRevokeJournal(context) }
    val locale = remember { Locale.getDefault().toLanguageTag() }

    val viewModel: SummaryViewModel =
        viewModel(
            key = connectionId,
            factory =
                SummaryViewModel.factory(
                    gateway = gateway,
                    queue = queue,
                    cache = cache,
                    network = { connectivity.isOnline() },
                    connectionId = connectionId,
                    patientFallback = patientFallback,
                    lastSyncAtMs = { credentials.meta(connectionId).lastSyncedAtMs },
                    locale = locale,
                ),
        )
    val shareViewModel: ShareFlowViewModel =
        viewModel(
            key = "share-$connectionId",
            factory =
                ShareFlowViewModel.factory(
                    gateway = shareGateway,
                    journal = revokeJournal,
                    connectionId = connectionId,
                    locale = locale,
                    network = { connectivity.isOnline() },
                ),
        )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val shareState by shareViewModel.state.collectAsStateWithLifecycle()

    var previousConnectionId by remember { mutableStateOf(connectionId) }
    LaunchedEffect(connectionId) {
        if (shouldRescope(previousConnectionId, connectionId)) {
            previousConnectionId = connectionId
            shareViewModel.close()
            viewModel.onActivePatientChanged(patientFallback)
        }
    }
    var pdfOpen by remember { mutableStateOf(false) }
    var pdfLoading by remember { mutableStateOf(false) }
    var pdfFailed by remember { mutableStateOf(false) }

    fun sharePdf() {
        pdfLoading = true
        pdfFailed = false
        scope.launch {
            when (val result = shareGateway.pdfSummary(state.content()?.since)) {
                is SummaryPdfResult.Pdf -> {
                    val file =
                        DocumentOpener.cacheBytes(
                            context,
                            docId = "visit-summary",
                            bytes = result.bytes,
                            filename = "visit-summary.pdf",
                        )
                    pdfOpen = false
                    context.startActivity(
                        Intent.createChooser(
                            ShareIntents.pdf(context, file),
                            pdfShareLabel,
                        ),
                    )
                }
                else -> pdfFailed = true
            }
            pdfLoading = false
        }
    }

    var launchedShare by remember { mutableStateOf(false) }
    LaunchedEffect(openShareOnLaunch, state) {
        if (openShareOnLaunch && !launchedShare) {
            state.content()?.let {
                launchedShare = true
                shareViewModel.start(it)
            }
        }
    }
    LaunchedEffect(online) { viewModel.onConnectivityChanged(online) }
    LifecycleResumeEffect(viewModel) {
        viewModel.onResume()
        onPauseOrDispose { }
    }

    SecureDocumentScreen()

    if (shareState.open) {
        ShareFlowRoute(
            state = shareState,
            viewModel = shareViewModel,
            onManageLinks = {
                shareViewModel.close()
                onOpenSharedLinks()
            },
            onDone = {},
        )
    } else {
        SummaryScreen(
            state = state,
            onBack = onBack,
            onRefresh = viewModel::refresh,
            onPickAnchor = viewModel::changeAnchor,
            onOpenSync = onOpenSync,
            onOpenBiomarker = onOpenBiomarker,
            onOpenExam = onOpenExam,
            onOpenSharedLinks = onOpenSharedLinks,
            sharedLinksVisible = shareLinksVisible,
            linksEnabled = shareLinksVisible,
            onSharePdf = {
                pdfOpen = true
                pdfFailed = false
            },
            onCreateLink = { state.content()?.let(shareViewModel::start) },
            onGetFullSummary = viewModel::getFullSummary,
        )
    }

    if (pdfOpen) {
        PdfShareSheet(
            loading = pdfLoading,
            failed = pdfFailed,
            onDismiss = { if (!pdfLoading) pdfOpen = false },
            onShare = ::sharePdf,
        )
    }

    val current = state
    LaunchedEffect(current) {
        if (current is SummaryUiState.Rescoped) onRescoped(current.patientName)
    }
}

internal fun shouldRescope(
    previousConnectionId: String?,
    connectionId: String,
): Boolean = previousConnectionId != null && previousConnectionId != connectionId
