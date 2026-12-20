package io.healthassistant.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import io.healthassistant.android.BuildConfig
import io.healthassistant.android.R
import io.healthassistant.android.alerts.AlertEngineHost
import io.healthassistant.android.chat.ChatRoute
import io.healthassistant.android.data.AccessRevocationController
import io.healthassistant.android.data.BridgeGrantsSource
import io.healthassistant.android.data.ConnectFailureException
import io.healthassistant.android.data.ConnectionMeta
import io.healthassistant.android.data.ConnectionPurger
import io.healthassistant.android.data.ConnectionRepository
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.android.data.DocumentOpener
import io.healthassistant.android.data.MutationQueueProvider
import io.healthassistant.android.data.ServerReachabilityMonitor
import io.healthassistant.android.debug.DebugCommand
import io.healthassistant.android.debug.DebugDriver
import io.healthassistant.android.monitoring.DataQualityRoute
import io.healthassistant.android.monitoring.SyncMonitorRepository
import io.healthassistant.android.monitoring.SyncRoute
import io.healthassistant.android.monitoring.SyncStatus
import io.healthassistant.android.settings.OnboardingPrefsRepository
import io.healthassistant.android.settings.SyncSettingsRepository
import io.healthassistant.android.settings.UiMode
import io.healthassistant.android.settings.UiPreferences
import io.healthassistant.android.settings.UiPreferencesRepository
import io.healthassistant.android.source.HealthConnectSource
import io.healthassistant.android.ui.navigation.HABottomBar
import io.healthassistant.android.ui.navigation.HARoutes
import io.healthassistant.android.ui.navigation.HATab
import io.healthassistant.android.ui.navigation.OpenRouteRequest
import io.healthassistant.android.ui.navigation.resolveOpenRoute
import io.healthassistant.android.ui.navigation.visibleTabs
import io.healthassistant.android.ui.theme.LocalReduceMotion
import io.healthassistant.android.web.WebAppLauncher
import io.healthassistant.android.web.trustedWebAppUrlOrBase
import io.healthassistant.android.work.PushRegistration
import io.healthassistant.android.work.SyncScheduler
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.bridge.BridgeClients
import io.healthassistant.shared.chat.ChatCitationTarget
import io.healthassistant.shared.data.ServerFeature
import io.healthassistant.shared.data.ServerFeatureCache
import io.healthassistant.shared.data.ServerFeatureProbe
import io.healthassistant.shared.data.ServerFeatures
import io.healthassistant.shared.data.SurfaceAvailability
import io.healthassistant.shared.healthconnect.HcType
import io.healthassistant.shared.healthconnect.HealthConnectMapper
import io.healthassistant.shared.healthconnect.RawSample
import io.healthassistant.shared.onboarding.ConnectFailureReason
import io.healthassistant.shared.onboarding.ConnectionCredential
import io.healthassistant.shared.onboarding.TransportPolicy
import io.healthassistant.shared.sync.SyncItems
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * Root nav. R1 replaces the old `enum Screen` + `when` switch with a Jetpack
 * Navigation [NavHost] + a bottom [HABottomBar] (Home, Records, Timeline,
 * Profile) and detail destinations (examinations, charts, monitoring).
 * R6: Profile owns sync settings + accessibility (embedded sections) — the
 * standalone Settings route is gone.
 * R7: first-run welcome (3 slides, once) precedes onboarding; a successful
 * fresh connect shows the Health Connect permission step once before the app.
 *
 * Onboarding adds a connection and makes it active; the dashboard's "Switch"
 * picks another saved connection. The active credential drives the [BridgeClient]
 * and the sync worker. All existing state management is preserved — only the
 * navigation shell changed.
 */
@Composable
fun AppRoot(
    prefilled: ConnectionCredential? = null,
    openRoute: OpenRouteRequest? = null,
) {
    val store: CredentialStore = koinInject()
    val revocationController: AccessRevocationController = koinInject()
    val connectionPurger: ConnectionPurger = koinInject()
    val repository: ConnectionRepository = koinInject()
    val monitorRepository: SyncMonitorRepository = koinInject()
    val onboardingPrefs: OnboardingPrefsRepository = koinInject()
    val uiPrefsRepository: UiPreferencesRepository = koinInject()
    val syncSettingsRepository: SyncSettingsRepository = koinInject()
    val queueProvider: MutationQueueProvider = koinInject()
    val alertEngineHost: AlertEngineHost = koinInject()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeCred by remember { mutableStateOf(store.load()) }
    var connections by remember { mutableStateOf(store.loadAll()) }
    var connecting by remember { mutableStateOf(false) }
    var serverError by remember { mutableStateOf<ConnectFailureReason?>(null) }
    var showSwitcher by remember { mutableStateOf(false) }
    var showPostConnectHc by remember { mutableStateOf(false) }
    var addPerson by remember { mutableStateOf(false) }
    val welcomeShown by onboardingPrefs.welcomeShown.collectAsState(initial = false)
    val uiPrefs by uiPrefsRepository.uiPreferences.collectAsState(initial = UiPreferences())
    val simpleMode = uiPrefs.mode == UiMode.SIMPLE
    val simpleModeBlockedMsg = stringResource(R.string.open_route_simple_blocked)
    val summaryRescopedFmt = stringResource(R.string.summary_rescoped)
    val revocationRemovedMsg = stringResource(R.string.revocation_access_removed)
    val credentialAttentionMsg = stringResource(R.string.credential_attention)
    val reconnectLabel = stringResource(R.string.action_reconnect)
    val snackbarHostState = remember { SnackbarHostState() }

    val client =
        remember(activeCred) {
            activeCred?.let {
                runCatching {
                    BridgeClients.create(it.baseUrl, it.integrationId, it.apiSecret, it.allowCleartext)
                }.getOrNull()
            }
        }
    val queue = remember(client) { client?.let { queueProvider.forClient(it) } }
    val connected = activeCred != null
    val transportBlocked = activeCred != null && client == null
    val revokedEvent by revocationController.revoked.collectAsState()
    val attention by revocationController.attention.collectAsState()

    // A typed revocation was already purged off the main thread (sync sender
    // or push). Sign it out here with one clear notice, never a silent wipe.
    LaunchedEffect(revokedEvent) {
        if (revokedEvent == null) return@LaunchedEffect
        connections = store.loadAll()
        activeCred = store.load()
        showSwitcher = false
        android.widget.Toast
            .makeText(context, revocationRemovedMsg, android.widget.Toast.LENGTH_LONG)
            .show()
        revocationController.consume()
    }

    // A 401 is actionable attention (re-register/re-onboard), never a wipe.
    LaunchedEffect(attention) {
        if (attention == null) return@LaunchedEffect
        val result =
            snackbarHostState.showSnackbar(
                message = credentialAttentionMsg,
                actionLabel = reconnectLabel,
                withDismissAction = true,
                duration = SnackbarDuration.Long,
            )
        if (result == SnackbarResult.ActionPerformed) showSwitcher = true
    }

    // Signed probe of the active connection. Only the typed
    // `integration_revoked` code purges; 401 and every other status retry.
    LaunchedEffect(activeCred?.integrationId) {
        val credential = activeCred ?: return@LaunchedEffect
        while (true) {
            DocumentOpener.purgeExpired(context)
            revocationController.probe(credential)
            delay(REVOCATION_PROBE_MS)
        }
    }

    // Every operator kill-switch (timeline, search, summary, share links,
    // grants) arrives in one signed `GET /status` handshake. A route the
    // handshake says is off is never called and its entry point is hidden; an
    // older server that does not report flags keeps the per-route 404 path.
    var features by remember(client) {
        mutableStateOf(client?.let { ServerFeatureCache.get(it) } ?: ServerFeatures.Unreported)
    }
    LaunchedEffect(client) {
        val active = client ?: return@LaunchedEffect
        val probed = ServerFeatureProbe(active).probe()
        ServerFeatureCache.put(active, probed)
        features = probed
    }
    val timelineSurface = features.availability(ServerFeature.TIMELINE)
    val searchSurface = features.availability(ServerFeature.SEARCH)
    val summarySurface = features.availability(ServerFeature.SUMMARY)
    val shareSurface = features.availability(ServerFeature.SHARE_LINKS)
    val tabs = visibleTabs(timelineSurface, simpleMode)
    val searchVisible = searchSurface != SurfaceAvailability.DISABLED && searchSurface != SurfaceAvailability.NOT_PERMITTED
    val summaryVisible = summarySurface != SurfaceAvailability.DISABLED && summarySurface != SurfaceAvailability.NOT_PERMITTED
    val shareLinksVisible = shareSurface != SurfaceAvailability.DISABLED && shareSurface != SurfaceAvailability.NOT_PERMITTED
    val summaryNotice =
        when (summarySurface) {
            SurfaceAvailability.DISABLED -> R.string.records_summary_off
            SurfaceAvailability.NOT_PERMITTED -> R.string.summary_not_permitted
            else -> null
        }
    val activePatientLabel =
        activeCred?.let { cred ->
            store.meta(cred.integrationId).displayName?.takeIf { it.isNotBlank() }
                ?: runCatching { java.net.URI(cred.baseUrl).host }.getOrNull()
                ?: cred.integrationId
        }
    val timelineNotice =
        when (timelineSurface) {
            SurfaceAvailability.DISABLED -> R.string.records_timeline_off
            SurfaceAvailability.NOT_PERMITTED -> R.string.records_timeline_not_permitted
            else -> null
        }
    val searchNotice =
        when (searchSurface) {
            SurfaceAvailability.DISABLED -> R.string.records_search_off
            SurfaceAvailability.NOT_PERMITTED -> R.string.records_search_not_permitted
            else -> null
        }

    val online = rememberConnectivity() == Connectivity.Online
    val reduceMotion = LocalReduceMotion.current
    val reachability: ServerReachabilityMonitor = koinInject()
    LaunchedEffect(activeCred) {
        // Point the reachability monitor at the active connection (drives the
        // Home banner's Online / NoInternet / ServerUnreachable states).
        reachability.setTarget(activeCred)
    }
    LaunchedEffect(activeCred?.integrationId) {
        // M5 — the alert engine's cache subscription follows the active
        // connection (connection-scoped observation cache); no connection,
        // no evaluation.
        activeCred?.let { alertEngineHost.start(it.integrationId) } ?: alertEngineHost.stop()
    }
    LaunchedEffect(connected, online) {
        if (connected) {
            monitorRepository.refresh()
            // Phase I — register for native push on the active connection. No-op
            // until the user installs a UnifiedPush distributor; the endpoint
            // arrives async in MobilePushReceiver.onNewEndpoint.
            PushRegistration.register(context)
        }
    }

    LaunchedEffect(Unit) {
        WebAppLauncher.warmUp(context)
    }

    // Connections saved before frontend-origin resolution carry a null — or a
    // backend-baked — frontendBaseUrl (the pre-fix code stored baseUrl on probe
    // failure). Re-resolve once per launch so "Open in browser" targets the PWA
    // origin even for pre-existing connections.
    LaunchedEffect(activeCred?.integrationId, connected) {
        val cred = activeCred ?: return@LaunchedEffect
        if (!cred.frontendBaseUrl.isNullOrBlank() && cred.frontendBaseUrl != cred.baseUrl) return@LaunchedEffect
        runCatching {
            val refreshed = repository.refreshFrontendOrigin(cred)
            if (refreshed.frontendBaseUrl != null && refreshed.frontendBaseUrl != cred.frontendBaseUrl) {
                store.save(refreshed)
                activeCred = refreshed
            }
        }
    }

    if (showSwitcher && connections.isNotEmpty()) {
        ConnectionSwitcherDialog(
            connections = connections,
            activeId = activeCred?.integrationId,
            onPick = {
                store.setActive(it.integrationId)
                activeCred = store.load()
                showSwitcher = false
            },
            onRemove = { id ->
                scope.launch {
                    if (runCatching { connectionPurger.purge(id) }.isSuccess) {
                        store.remove(id)
                    }
                    connections = store.loadAll()
                    activeCred = store.load()
                    if (activeCred == null) showSwitcher = false
                }
            },
            onDismiss = { showSwitcher = false },
        )
    }

    if (!connected || transportBlocked || addPerson) {
        // Phase D migration — the onboarding form (paste-code + manual fields +
        // validation errors) lives in the VM so it survives process death. The
        // probe + credential-store flow stays here (it mutates AppRoot state),
        // driven through the VM's connect callback. QR scanning needs an
        // Activity, so it is launched here and fed back into the VM. A connected
        // user opens this same screen from Family › Add person; cancelling
        // returns to the app.
        val onboardingVm: OnboardingViewModel =
            viewModel(
                key = "onboarding-${activeCred?.integrationId ?: "new"}-$transportBlocked",
                factory =
                    OnboardingViewModel.factory(
                        prefilled ?: if (transportBlocked) activeCred else null,
                        connect = { cred ->
                            scope.launch {
                                connecting = true
                                serverError = null
                                val result = repository.probe(cred)
                                if (result.isSuccess) {
                                    val probe = result.getOrThrow()
                                    // A re-onboarded connection must never inherit
                                    // the previous connection's handshake.
                                    ServerFeatureCache.clear(probe.credential.integrationId)
                                    val saved = store.save(probe.credential)
                                    val stored =
                                        if (probe.credential.allowCleartext && !saved.allowCleartext) {
                                            store.setCleartextAllowed(saved.integrationId, true) ?: saved
                                        } else {
                                            saved
                                        }
                                    activeCred = stored
                                    connections = store.loadAll()
                                    showPostConnectHc = !connected && HealthConnectSource(context).isAvailable()
                                    addPerson = false
                                } else {
                                    serverError =
                                        (result.exceptionOrNull() as? ConnectFailureException)?.reason
                                            ?: ConnectFailureReason.Unknown
                                }
                                connecting = false
                            }
                        },
                        initialMode = uiPrefs.mode,
                        persistMode = { mode ->
                            scope.launch { uiPrefsRepository.setMode(mode) }
                        },
                    ),
            )
        val scanPrompt = stringResource(R.string.onboarding_scan_prompt)
        val scanLauncher =
            rememberLauncherForActivityResult(ScanContract()) { result ->
                // A null contents value means the user cancelled the scanner — no error.
                result.contents?.let { onboardingVm.onScanResult(it) }
            }
        val onboardingState by onboardingVm.state.collectAsStateWithLifecycle()
        if (!welcomeShown && prefilled == null && !addPerson) {
            WelcomeScreen(
                onFinish = { scope.launch { onboardingPrefs.setWelcomeShown() } },
            )
        } else {
            OnboardingScreen(
                state = onboardingState,
                connecting = connecting,
                serverError = serverError,
                onCancel = if (addPerson) ({ addPerson = false }) else null,
                onScan = {
                    val options =
                        ScanOptions()
                            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setPrompt(scanPrompt)
                            .setBeepEnabled(false)
                            .setOrientationLocked(false)
                    runCatching { scanLauncher.launch(options) }.onFailure { e ->
                        onboardingVm.onScanFailed(e.message ?: "Unable to open the scanner")
                    }
                },
                onCodeChange = onboardingVm::onCodeChange,
                onSubmitCode = { onboardingVm.submitCode(onboardingState.code.trim()) },
                onToggleManual = onboardingVm::toggleManual,
                onManualBaseChange = onboardingVm::onManualBaseChange,
                onManualIdChange = onboardingVm::onManualIdChange,
                onManualSecretChange = onboardingVm::onManualSecretChange,
                onSubmitManual = onboardingVm::submitManual,
                onConfirmCleartext = onboardingVm::confirmCleartext,
                onCancelCleartext = onboardingVm::cancelCleartext,
                onModeChange = onboardingVm::onModeChange,
            )
        }
        return
    }

    if (showPostConnectHc) {
        HealthConnectPermissionRoute(
            onDone = { showPostConnectHc = false },
        )
        return
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = HATab.entries.any { it.matches(currentRoute) }

    // M4 (widgets) — a widget/notification tap's deep link navigates once per
    // new token, so an identical repeat tap after navigating away re-fires.
    // The route resolver is the disclosure gate: in SIMPLE mode an advanced
    // destination (family/documents/search/timeline/…) is refused and Home is
    // shown with a quiet notice instead. Guarded so an unknown route can never
    // crash the shell. Behind the app-lock gate by construction — the lock
    // screen substitutes for AppRoot until the user unlocks.
    LaunchedEffect(openRoute?.token, simpleMode) {
        val request = openRoute ?: return@LaunchedEffect
        val resolved = resolveOpenRoute(request.route, simpleMode)
        runCatching {
            navController.navigate(resolved.route) {
                if (resolved.blocked) popUpTo(navController.graph.findStartDestination().id)
                launchSingleTop = true
            }
        }
        if (resolved.blocked) snackbarHostState.showSnackbar(simpleModeBlockedMsg)
    }

    if (BuildConfig.DEBUG) {
        LaunchedEffect(Unit) {
            android.util.Log.i("DebugDriver", "collector up")
            DebugDriver.commands.collect { command ->
                android.util.Log.i("DebugDriver", "collect $command")
                runCatching {
                    when (command) {
                        is DebugCommand.Navigate ->
                            navController.navigate(
                                when (command.route) {
                                    "home" -> HATab.Home.route
                                    "records" -> HATab.Records.route
                                    "profile" -> HATab.Profile.route
                                    else -> command.route
                                },
                            ) {
                                if (command.popToStart) popUpTo(navController.graph.findStartDestination().id)
                                launchSingleTop = true
                            }
                        DebugCommand.Back -> navController.popBackStack()
                        is DebugCommand.SetMode ->
                            scope.launch {
                                uiPrefsRepository.setMode(
                                    if (command.simple) UiMode.SIMPLE else UiMode.ADVANCED,
                                )
                            }
                        DebugCommand.SyncNow -> {
                            SyncScheduler.syncNow(context)
                            SyncScheduler.pullNow(context)
                        }
                        is DebugCommand.Reading -> {
                            val type = HcType.entries.firstOrNull { it.code == command.code }
                            if (type != null) {
                                scope.launch {
                                    val sample =
                                        RawSample(
                                            hcType = type,
                                            value = command.value,
                                            unit = type.defaultUnit,
                                            timestamp =
                                                java.time.Instant
                                                    .now()
                                                    .minus(
                                                        java.time.Duration.ofDays(command.daysAgo),
                                                    ).toString(),
                                        )
                                    queue?.create("/sync") {
                                        SyncItems.recordBody("0.1", "manual", HealthConnectMapper.map(sample))
                                    }
                                    SyncScheduler.syncNow(context)
                                }
                            }
                        }
                        DebugCommand.EnableAllHcTypes ->
                            scope.launch {
                                syncSettingsRepository.setEnabledTypes(HcType.entries.toSet())
                            }
                    }
                }
            }
        }
    }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                HABottomBar(
                    currentRoute = currentRoute,
                    tabs = tabs,
                    onTabSelected = { tab ->
                        navController.navigate(tab.route) {
                            popUpTo(navController.graph.findStartDestination().id)
                            launchSingleTop = true
                        }
                    },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = HATab.Home.route,
            modifier = Modifier.padding(padding),
            enterTransition = { fadeIn(tween(if (reduceMotion) 0 else 220)) },
            exitTransition = { fadeOut(tween(if (reduceMotion) 0 else 220)) },
            popEnterTransition = { fadeIn(tween(if (reduceMotion) 0 else 220)) },
            popExitTransition = { fadeOut(tween(if (reduceMotion) 0 else 220)) },
        ) {
            composable(HATab.Home.route) {
                HomeRoute(
                    client = client ?: return@composable,
                    repository = monitorRepository,
                    onSyncNow = {
                        scope.launch {
                            monitorRepository.recordSyncResult(
                                "health_connect",
                                emptyMap(),
                                SyncStatus.Syncing,
                            )
                            SyncScheduler.syncNow(context)
                            // Phase G — "Sync now" also pulls server-side clinical
                            // edits (the user expects a tap to be a full refresh).
                            SyncScheduler.pullNow(context)
                            // A normal sync re-reads the surface handshake: a
                            // kill-switch the operator turned on since the last
                            // start becomes a normal re-enable.
                            client?.let { active ->
                                val probed = ServerFeatureProbe(active).probe()
                                ServerFeatureCache.put(active, probed)
                                features = probed
                            }
                        }
                    },
                    onSwitchConnection = if (connections.size > 1) ({ showSwitcher = true }) else null,
                    onOpenSync = { navController.navigate(HARoutes.SYNC) },
                    onOpenInsights = { code ->
                        navController.navigate(HARoutes.biomarkerDetail(code)) {
                            popUpTo(navController.graph.findStartDestination().id)
                        }
                    },
                    onOpenExam = { examId ->
                        navController.navigate(HARoutes.examDetail(examId))
                    },
                    onOpenInbox = { navController.navigate(HARoutes.INBOX) },
                    onOpenAssistant = { navController.navigate(HARoutes.CHAT) },
                    simpleMode = simpleMode,
                    cleartextConnection = activeCred?.let { TransportPolicy.isCleartext(it.baseUrl) } == true,
                )
            }
            composable(HARoutes.CHAT) {
                ChatRoute(
                    client = client ?: return@composable,
                    onBack = { navController.popBackStack() },
                    onOpenCitation = { target ->
                        when (target) {
                            ChatCitationTarget.MEDICATIONS -> navController.navigate(HARoutes.MEDICATIONS)
                            ChatCitationTarget.BIOMARKERS -> navController.navigate(HARoutes.BIOMARKERS)
                            ChatCitationTarget.RECORDS -> navController.navigate(HATab.Records.route)
                            ChatCitationTarget.INBOX -> navController.navigate(HARoutes.INBOX)
                        }
                    },
                    onOpenWebApp = {
                        trustedWebAppUrlOrBase(
                            frontendOrigin = activeCred?.frontendBaseUrl,
                            connectionBaseUrl = activeCred?.baseUrl,
                            path = "ai-assistant",
                            allowCleartext = activeCred?.allowCleartext == true,
                        )?.let { WebAppLauncher.launch(context, it) }
                    },
                )
            }
            composable(HATab.Records.route) {
                RecordsRoute(
                    onOpenBiomarkers = { navController.navigate(HARoutes.BIOMARKERS) },
                    onOpenExaminations = { navController.navigate(HARoutes.EXAMINATIONS) },
                    onOpenDocuments = { navController.navigate(HARoutes.DOCUMENTS) },
                    onOpenMedications = { navController.navigate(HARoutes.MEDICATIONS) },
                    onOpenAllergies = { navController.navigate(HARoutes.ALLERGIES) },
                    onOpenVaccines = { navController.navigate(HARoutes.VACCINES) },
                    onOpenEvents = { navController.navigate(HARoutes.EVENTS) },
                    onOpenDoctors = { navController.navigate(HARoutes.DOCTORS) },
                    onOpenSearch = { navController.navigate(HARoutes.SEARCH) },
                    onOpenSummary = { navController.navigate(HARoutes.SUMMARY) },
                    showSearch = searchVisible,
                    showSummary = summaryVisible,
                    timelineNoticeRes = timelineNotice,
                    searchNoticeRes = searchNotice,
                    summaryNoticeRes = summaryNotice,
                    simpleMode = simpleMode,
                )
            }
            composable(
                route = HARoutes.SUMMARY_WITH_ARG,
                arguments =
                    listOf(
                        navArgument(HARoutes.SUMMARY_CREATE_ARG) {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
            ) { entry ->
                SummaryRoute(
                    client = client ?: return@composable,
                    patientFallback = activePatientLabel,
                    online = online,
                    onBack = { navController.popBackStack() },
                    onOpenSync = { navController.navigate(HARoutes.SYNC) },
                    onOpenBiomarker = { code -> navController.navigate(HARoutes.biomarkerDetail(code)) },
                    onOpenExam = { examId -> navController.navigate(HARoutes.examDetail(examId)) },
                    onOpenSharedLinks = { navController.navigate(HARoutes.SHARE_LINKS) },
                    shareLinksVisible = shareLinksVisible,
                    openShareOnLaunch = entry.arguments?.getString(HARoutes.SUMMARY_CREATE_ARG) == "true",
                    onRescoped = { name ->
                        val popped = navController.popBackStack(HATab.Records.route, inclusive = false)
                        if (!popped) navController.navigate(HATab.Records.route)
                        scope.launch { snackbarHostState.showSnackbar(summaryRescopedFmt.format(name.orEmpty())) }
                    },
                )
            }
            composable(HARoutes.SHARE_LINKS) {
                ShareLinksRoute(
                    client = client ?: return@composable,
                    patientFallback = activePatientLabel,
                    onBack = { navController.popBackStack() },
                    onCreateNew = {
                        navController.navigate(HARoutes.summary(createLink = true)) {
                            popUpTo(HARoutes.SHARE_LINKS) { inclusive = true }
                        }
                    },
                )
            }
            composable(HATab.Timeline.route) {
                TimelineRoute(client = client ?: return@composable)
            }
            composable(HARoutes.SEARCH) {
                SearchRoute(
                    client = client ?: return@composable,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(HATab.Family.route) {
                FamilyRoute(
                    connections = connections,
                    activeId = activeCred?.integrationId,
                    metaFor = { id -> store.meta(id) },
                    grantsFor = { id ->
                        store
                            .loadAll()
                            .firstOrNull { it.integrationId == id }
                            ?.let { BridgeGrantsSource(it.baseUrl, it.integrationId, it.apiSecret, it.allowCleartext) }
                    },
                    featuresFor = { id ->
                        store
                            .loadAll()
                            .firstOrNull { it.integrationId == id }
                            ?.let { ServerFeatureCache.get(it.baseUrl, it.integrationId) }
                            ?: ServerFeatures.Unreported
                    },
                    onSelect = { id ->
                        store.setActive(id)
                        activeCred = store.load()
                        connections = store.loadAll()
                    },
                    onOpen = { id ->
                        store.setActive(id)
                        activeCred = store.load()
                        connections = store.loadAll()
                        navController.navigate(HATab.Home.route) {
                            popUpTo(navController.graph.findStartDestination().id)
                            launchSingleTop = true
                        }
                    },
                    onAddPerson = { addPerson = true },
                    onSavePerson = { id, name, relationship ->
                        val current = store.meta(id)
                        store.setMeta(
                            id,
                            ConnectionMeta(
                                displayName = name,
                                relationship = relationship,
                                lastSyncedAtMs = current.lastSyncedAtMs,
                            ),
                        )
                        connections = store.loadAll()
                    },
                    onOpenWebAccess = { url -> WebAppLauncher.launch(context, url) },
                )
            }
            composable(HATab.Profile.route) {
                ProfileRoute(
                    credential = activeCred,
                    onSwitchConnection = if (connections.size > 1) ({ showSwitcher = true }) else null,
                    onOpenWebApp =
                        if (!simpleMode) {
                            {
                                trustedWebAppUrlOrBase(
                                    frontendOrigin = activeCred?.frontendBaseUrl,
                                    connectionBaseUrl = activeCred?.baseUrl,
                                    allowCleartext = activeCred?.allowCleartext == true,
                                )?.let { WebAppLauncher.launch(context, it) }
                            }
                        } else {
                            null
                        },
                    onOpenSync = if (!simpleMode) ({ navController.navigate(HARoutes.SYNC) }) else null,
                    onOpenSyncSettings = if (!simpleMode) ({ navController.navigate(HARoutes.SYNC_SETTINGS) }) else null,
                    onOpenDataStorage = if (!simpleMode) ({ navController.navigate(HARoutes.DATA_STORAGE) }) else null,
                    onOpenAlerts = if (!simpleMode) ({ navController.navigate(HARoutes.alertRules()) }) else null,
                    onOpenServerNotifications =
                        if (!simpleMode) {
                            activeCred?.let {
                                { navController.navigate(HARoutes.NOTIFICATIONS_SETTINGS) }
                            }
                        } else {
                            null
                        },
                    onOpenDevices = { navController.navigate(HARoutes.DEVICES) },
                    onOpenAccessibility = if (!simpleMode) ({ navController.navigate(HARoutes.ACCESSIBILITY) }) else null,
                    onOpenPrivacy = { navController.navigate(HARoutes.PRIVACY) },
                    onOpenAbout = { navController.navigate(HARoutes.ABOUT) },
                    onDisconnect = {
                        val removedId = activeCred?.integrationId
                        scope.launch {
                            if (removedId != null && runCatching { connectionPurger.purge(removedId) }.isSuccess) {
                                store.remove(removedId)
                            }
                            connections = store.loadAll()
                            activeCred = store.load()
                        }
                    },
                    onRequireHttps =
                        activeCred?.let { cred ->
                            {
                                val updated = store.setCleartextAllowed(cred.integrationId, false) ?: cred.copy(allowCleartext = false)
                                connections = store.loadAll()
                                activeCred = updated
                            }
                        },
                )
            }
            composable(
                route = HARoutes.EXAM_DETAIL_WITH_ARG,
                arguments =
                    listOf(
                        navArgument(HARoutes.EXAM_DETAIL_ARG) {
                            type = NavType.StringType
                        },
                    ),
            ) { entry ->
                val examId = entry.arguments?.getString(HARoutes.EXAM_DETAIL_ARG)
                if (examId == null) {
                    navController.popBackStack()
                    return@composable
                }
                // Phase A documents fix — native exam detail (metadata +
                // document list + per-row open). The full PWA record stays
                // reachable via the screen's "Open in browser" action.
                ExaminationDetailRoute(
                    client = client ?: return@composable,
                    examId = examId,
                    onBack = { navController.popBackStack() },
                    onOpenInBrowser = {
                        runCatching {
                            trustedWebAppUrlOrBase(
                                frontendOrigin = activeCred?.frontendBaseUrl,
                                connectionBaseUrl = activeCred?.baseUrl,
                                path = "examinations/$examId",
                                allowCleartext = activeCred?.allowCleartext == true,
                            )?.let { WebAppLauncher.launch(context, it) }
                        }
                    },
                    onPreviewImage = { docId, filename ->
                        navController.navigate(HARoutes.docPreview(docId, filename))
                    },
                )
            }
            composable(
                route = HARoutes.DOC_PREVIEW_WITH_ARG,
                arguments =
                    listOf(
                        navArgument(HARoutes.DOC_ID_ARG) { type = NavType.StringType },
                        navArgument(HARoutes.DOC_NAME_ARG) {
                            type = NavType.StringType
                            defaultValue = ""
                            nullable = true
                        },
                    ),
            ) { entry ->
                val docId = entry.arguments?.getString(HARoutes.DOC_ID_ARG)
                if (docId == null) {
                    navController.popBackStack()
                    return@composable
                }
                val filename = entry.arguments?.getString(HARoutes.DOC_NAME_ARG)?.takeIf { it.isNotBlank() }
                DocumentPreviewRoute(
                    client = client ?: return@composable,
                    docId = docId,
                    filename = filename,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(HARoutes.SYNC) {
                SyncRoute(
                    repository = monitorRepository,
                    onOpenDataQuality = { navController.navigate(HARoutes.DATA_QUALITY) },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(HARoutes.DATA_QUALITY) {
                DataQualityRoute(
                    repository = monitorRepository,
                    settingsRepository = syncSettingsRepository,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(HARoutes.GLUCOSE) {
                GlucoseRoute(
                    client = client ?: return@composable,
                    onOpenDataQuality = { navController.navigate(HARoutes.DATA_QUALITY) },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(HARoutes.BIOMARKERS) {
                BiomarkersRoute(
                    client = client ?: return@composable,
                    onOpenBiomarker = { code ->
                        navController.navigate(HARoutes.biomarkerDetail(code))
                    },
                    showOverview = !simpleMode,
                    onOpenOverview = { navController.navigate(HARoutes.OVERVIEW) },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(HARoutes.OVERVIEW) {
                OverviewRoute(
                    client = client ?: return@composable,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(
                route = HARoutes.BIOMARKER_DETAIL_WITH_ARG,
                arguments =
                    listOf(
                        navArgument(HARoutes.BIOMARKER_ARG) {
                            type = NavType.StringType
                        },
                    ),
            ) { entry ->
                val code = entry.arguments?.getString(HARoutes.BIOMARKER_ARG)
                if (code == null) {
                    navController.popBackStack()
                    return@composable
                }
                BiomarkerDetailRoute(
                    client = client ?: return@composable,
                    biomarkerCode = code,
                    onSetAlert = {
                        navController.navigate(HARoutes.alertRules(code))
                    },
                    onOpenGlucose =
                        if (code == HcType.BLOOD_GLUCOSE.code) {
                            { navController.navigate(HARoutes.GLUCOSE) }
                        } else {
                            null
                        },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(HARoutes.INBOX) {
                InboxRoute(
                    client = client ?: return@composable,
                    onBack = { navController.popBackStack() },
                    onOpenSettings =
                        if (!simpleMode) {
                            {
                                navController.navigate(HARoutes.NOTIFICATIONS_SETTINGS)
                            }
                        } else {
                            null
                        },
                )
            }
            // Phase H — the native clinical-record list screens, reached from the
            // Records tab hub.
            composable(HARoutes.EXAMINATIONS) {
                ExaminationsRoute(
                    client = client ?: return@composable,
                    onBack = { navController.popBackStack() },
                    onOpenExam = { examId ->
                        navController.navigate(HARoutes.examDetail(examId)) {
                            popUpTo(navController.graph.findStartDestination().id)
                        }
                    },
                )
            }
            composable(HARoutes.DOCUMENTS) {
                DocumentsRoute(
                    client = client ?: return@composable,
                    onBack = { navController.popBackStack() },
                    onOpenExam = { examId -> navController.navigate(HARoutes.examDetail(examId)) },
                    onPreviewImage = { docId, filename ->
                        navController.navigate(HARoutes.docPreview(docId, filename))
                    },
                    onConnectionChanged = {
                        activeCred = store.load()
                        connections = store.loadAll()
                        navController.navigate(HARoutes.DOCUMENTS) {
                            popUpTo(HARoutes.DOCUMENTS) { inclusive = true }
                        }
                    },
                )
            }
            composable(HARoutes.MEDICATIONS) {
                MedicationsRoute(
                    client = client ?: return@composable,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(HARoutes.ALLERGIES) {
                AllergiesRoute(
                    client = client ?: return@composable,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(HARoutes.VACCINES) {
                VaccinesRoute(
                    client = client ?: return@composable,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(HARoutes.EVENTS) {
                ClinicalEventsRoute(
                    client = client ?: return@composable,
                    onBack = { navController.popBackStack() },
                    onOpenEvent = { eventId ->
                        navController.navigate(HARoutes.eventDetail(eventId))
                    },
                )
            }
            composable(
                route = HARoutes.EVENT_DETAIL_WITH_ARG,
                arguments =
                    listOf(
                        navArgument(HARoutes.EVENT_DETAIL_ARG) {
                            type = NavType.StringType
                        },
                    ),
            ) { entry ->
                val eventId = entry.arguments?.getString(HARoutes.EVENT_DETAIL_ARG)
                if (eventId == null) {
                    navController.popBackStack()
                    return@composable
                }
                ClinicalEventDetailRoute(
                    client = client ?: return@composable,
                    eventId = eventId,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(HARoutes.DOCTORS) {
                DoctorsRoute(
                    client = client ?: return@composable,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(HARoutes.NOTIFICATIONS_SETTINGS) {
                NotificationsSettingsRoute(
                    client = client ?: return@composable,
                    queue = queue,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(
                route = HARoutes.ALERT_RULES_WITH_ARG,
                arguments =
                    listOf(
                        navArgument(HARoutes.ALERT_RULE_ARG) {
                            type = NavType.StringType
                            defaultValue = ""
                            nullable = true
                        },
                    ),
            ) { entry ->
                val prefillCode = entry.arguments?.getString(HARoutes.ALERT_RULE_ARG)?.takeIf { it.isNotBlank() }
                AlertRulesRoute(
                    client = client ?: return@composable,
                    prefillCode = prefillCode,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(HARoutes.SYNC_SETTINGS) {
                SyncSettingsDetailRoute(onBack = { navController.popBackStack() })
            }
            composable(HARoutes.DATA_STORAGE) {
                DataStorageRoute(
                    client = client ?: return@composable,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(HARoutes.ACCESSIBILITY) {
                AccessibilityRoute(onBack = { navController.popBackStack() })
            }
            composable(HARoutes.PRIVACY) {
                PrivacyRoute(onBack = { navController.popBackStack() })
            }
            composable(HARoutes.DEVICES) {
                DeviceCatalogRoute(
                    credential = activeCred,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(HARoutes.ABOUT) {
                AboutRoute(onBack = { navController.popBackStack() })
            }
        }
    }
}

private const val REVOCATION_PROBE_MS = 60_000L
