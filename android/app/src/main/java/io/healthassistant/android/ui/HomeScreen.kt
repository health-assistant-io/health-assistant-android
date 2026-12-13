package io.healthassistant.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.healthassistant.android.R
import io.healthassistant.android.data.ServerReachability
import io.healthassistant.android.monitoring.SyncMonitor
import io.healthassistant.android.ui.components.ListSkeleton
import io.healthassistant.android.ui.components.MetricCard
import io.healthassistant.android.ui.components.SavedDataBanner
import io.healthassistant.android.ui.components.relativeTimeMillis
import io.healthassistant.shared.data.BiomarkerReading
import io.healthassistant.shared.data.HomeViewStyle
import io.healthassistant.shared.data.displayName
import io.healthassistant.shared.richtext.toSnippet

/**
 * K.3/K.5 — the effective Home view style under the app-wide mode. SIMPLE
 * forces the large-print single-column card style (the R1 large `MetricCard`
 * variant) regardless of the stored dashboard pref, which stays untouched.
 */
fun effectiveHomeViewStyle(
    stored: HomeViewStyle,
    simpleMode: Boolean,
): HomeViewStyle = if (simpleMode) HomeViewStyle.SIMPLE else stored

/**
 * The Home tab — the single daily check-in surface (Home + Today merged).
 * Brand header, a quiet sync-status row, configurable "Today" metric cards,
 * then the check-in sections: active medications, recent results, and an
 * inbox preview — every row tappable into its native detail. Pull-to-refresh
 * triggers a sync. Pure state + lambdas so it is Compose-testable with a fake
 * [SyncMonitor].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    monitor: SyncMonitor,
    readings: List<BiomarkerReading>,
    reachability: ServerReachability,
    loading: Boolean = false,
    rateLimited: Boolean = false,
    staleMeta: io.healthassistant.shared.data.cache.CacheMetaState? = null,
    online: Boolean = true,
    medications: List<io.healthassistant.bridge.Medication> = emptyList(),
    recentExams: List<io.healthassistant.shared.data.ExaminationSummary> = emptyList(),
    inbox: List<io.healthassistant.bridge.NotificationItem> = emptyList(),
    unreadCount: Int = 0,
    viewStyle: HomeViewStyle = HomeViewStyle.GRID,
    allergies: List<io.healthassistant.bridge.Allergy> = emptyList(),
    onCycleViewStyle: ((HomeViewStyle) -> Unit)? = null,
    onOpenEdit: (() -> Unit)? = null,
    onSyncNow: () -> Unit,
    onSwitchConnection: (() -> Unit)? = null,
    onOpenSync: (() -> Unit)? = null,
    onOpenInsights: ((String) -> Unit)? = null,
    onOpenMedication: ((io.healthassistant.bridge.Medication) -> Unit)? = null,
    onOpenExam: ((String) -> Unit)? = null,
    onOpenInbox: (() -> Unit)? = null,
    onOpenAssistant: (() -> Unit)? = null,
    cleartextConnection: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val isRefreshing = monitor.progress?.active == true
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onSyncNow,
        modifier = modifier.fillMaxSize(),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            val knownSyncAt = knownSyncAtMs(monitor, staleMeta?.lastSuccessAtEpochMs)
            HomeHeader(
                monitor = monitor,
                reachability = reachability,
                loading = loading,
                knownSyncAtMs = knownSyncAt,
                staleMeta = staleMeta,
                onSwitchConnection = onSwitchConnection,
                viewStyle = viewStyle,
                onCycleViewStyle = onCycleViewStyle,
                onOpenEdit = onOpenEdit,
                onOpenAssistant = onOpenAssistant,
                onSyncNow = onSyncNow,
                cleartextConnection = cleartextConnection,
            )
            val hasSavedData = staleMeta != null && (staleMeta.rowCount > 0 || staleMeta.lastSuccessAtEpochMs > 0L)
            if (reachability != ServerReachability.Online) {
                Spacer(Modifier.height(12.dp))
                if (hasSavedData) {
                    SavedDataBanner(meta = staleMeta, online = online, onRetry = onSyncNow)
                } else {
                    OfflineBanner(reachability)
                }
            } else if (staleMeta?.lastError != null) {
                Spacer(Modifier.height(12.dp))
                SavedDataBanner(meta = staleMeta, online = online, onRetry = onSyncNow)
            }

            // Phase H (H.3) — safety-critical: the patient's active allergies are
            // always visible on Home, in both modes, above the metric cards.
            if (allergies.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                AllergiesSafetyCard(allergies)
            }

            Spacer(Modifier.height(24.dp))
            Text(stringResource(R.string.home_today), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            when (homeContentPhase(loading, readings.size, rateLimited)) {
                HomeContentPhase.LOADING -> ListSkeleton(rows = 3, modifier = Modifier.fillMaxWidth())
                HomeContentPhase.RATE_LIMITED ->
                    Text(
                        stringResource(R.string.home_rate_limited),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.outline,
                    )
                HomeContentPhase.EMPTY ->
                    Text(
                        homeEmptyMessage(homeEmptyHint(knownSyncAt)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.outline,
                    )
                HomeContentPhase.CONTENT -> MetricGrid(readings, onOpenInsights, viewStyle)
            }

            if (medications.isNotEmpty()) {
                Spacer(Modifier.height(24.dp))
                SectionHeader(icon = Icons.Outlined.Medication, title = stringResource(R.string.home_medications))
                Spacer(Modifier.height(4.dp))
                medications.forEachIndexed { index, med ->
                    MedicationRow(med, onOpenMedication)
                    if (index < medications.lastIndex) HorizontalDivider()
                }
            }

            if (recentExams.isNotEmpty()) {
                Spacer(Modifier.height(24.dp))
                SectionHeader(icon = Icons.Outlined.CalendarMonth, title = stringResource(R.string.home_recent_results))
                Spacer(Modifier.height(4.dp))
                recentExams.forEachIndexed { index, exam ->
                    ExamRow(exam, onOpenExam)
                    if (index < recentExams.lastIndex) HorizontalDivider()
                }
            }

            if (onOpenInbox != null) {
                Spacer(Modifier.height(24.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenInbox)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SectionHeader(icon = Icons.Outlined.Notifications, title = stringResource(R.string.home_inbox))
                    Spacer(Modifier.weight(1f))
                    if (unreadCount > 0) {
                        Badge {
                            Text(
                                unreadCount.coerceAtMost(99).toString(),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
                if (!loading && inbox.isEmpty()) {
                    Text(
                        stringResource(R.string.home_inbox_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                } else {
                    inbox.forEachIndexed { index, item ->
                        InboxPreviewRow(item)
                        if (index < inbox.lastIndex) HorizontalDivider()
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

/** What the content area can honestly say: nothing until the first cache read
 *  completes, then empty, content, or "the server asked us to slow down". */
internal enum class HomeContentPhase { LOADING, EMPTY, CONTENT, RATE_LIMITED }

internal fun homeContentPhase(
    loading: Boolean,
    readingCount: Int,
    rateLimited: Boolean = false,
): HomeContentPhase =
    when {
        loading -> HomeContentPhase.LOADING
        readingCount > 0 -> HomeContentPhase.CONTENT
        rateLimited -> HomeContentPhase.RATE_LIMITED
        else -> HomeContentPhase.EMPTY
    }

/** Pure status derivation for the header status chip (JVM-testable).
 *
 *  [UP_TO_DATE] may only be claimed from a genuinely successful sync:
 *  [knownSyncAtMs] is a last-*successful*-sync stamp, so a failed pass reads
 *  [SYNC_FAILED] even when an earlier pass did succeed. */
internal enum class HomeStatus { LOADING, SYNCING, UP_TO_DATE, NEVER_SYNCED, NEEDS_ATTENTION, SYNC_FAILED, OFFLINE }

/** The newest known successful sync: the observations cache's stamp (this or
 *  an earlier session) or a per-source sync time. Null means nothing has ever
 *  synced, so "Up to date" would be a claim the app cannot make. */
internal fun knownSyncAtMs(
    monitor: SyncMonitor,
    cacheLastSuccessAtMs: Long?,
): Long? =
    listOfNotNull(
        cacheLastSuccessAtMs?.takeIf { it > 0L },
        monitor.sources.mapNotNull { it.lastSyncAt }.maxOrNull(),
    ).maxOrNull()

internal fun homeStatus(
    monitor: SyncMonitor,
    reachability: ServerReachability,
    loading: Boolean = false,
    knownSyncAtMs: Long? = null,
): HomeStatus =
    when {
        monitor.progress?.active == true -> HomeStatus.SYNCING
        loading -> HomeStatus.LOADING
        reachability != ServerReachability.Online -> HomeStatus.OFFLINE
        monitor.outboxDeadLettered > 0 -> HomeStatus.NEEDS_ATTENTION
        monitor.lastSyncFailed -> HomeStatus.SYNC_FAILED
        knownSyncAtMs == null -> HomeStatus.NEVER_SYNCED
        else -> HomeStatus.UP_TO_DATE
    }

/** Which empty-dashboard sentence is honest. A known successful sync means the
 *  record really is empty, so the copy must not promise that syncing will
 *  produce readings — only a state that never completed a sync may invite one.
 *  This is the pairing guard: "Up to date" and "sync to see your data" are
 *  mutually exclusive by construction. */
internal enum class HomeEmptyHint { INVITE_SYNC, NO_READINGS }

internal fun homeEmptyHint(knownSyncAtMs: Long?): HomeEmptyHint =
    if (knownSyncAtMs == null) HomeEmptyHint.INVITE_SYNC else HomeEmptyHint.NO_READINGS

/** The brand row arrangement. One row (icon · wordmark · assistant · status
 *  chip) is the default design; above the default font scale the status chip
 *  and the assistant button move below the wordmark, which then gets the width
 *  of everything but the icon — so a long word is never split at a character
 *  ("Assista / nt") at 130% or 200%. */
internal enum class HomeHeaderLayout { INLINE, STACKED }

internal fun homeHeaderLayout(fontScale: Float): HomeHeaderLayout =
    if (fontScale > 1.0f) HomeHeaderLayout.STACKED else HomeHeaderLayout.INLINE

/** The empty-dashboard sentence for [hint] (English + Greek resources). */
@Composable
private fun homeEmptyMessage(hint: HomeEmptyHint): String =
    when (hint) {
        HomeEmptyHint.INVITE_SYNC -> stringResource(R.string.home_empty_dashboard)
        HomeEmptyHint.NO_READINGS -> stringResource(R.string.home_empty_no_readings)
    }

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun HomeHeader(
    monitor: SyncMonitor,
    reachability: ServerReachability,
    loading: Boolean,
    knownSyncAtMs: Long?,
    staleMeta: io.healthassistant.shared.data.cache.CacheMetaState?,
    onSwitchConnection: (() -> Unit)?,
    viewStyle: HomeViewStyle,
    onCycleViewStyle: ((HomeViewStyle) -> Unit)?,
    onOpenEdit: (() -> Unit)?,
    onOpenAssistant: (() -> Unit)?,
    onSyncNow: () -> Unit,
    cleartextConnection: Boolean,
) {
    val assistant: (@Composable () -> Unit)? =
        onOpenAssistant?.let { open ->
            {
                FilledTonalIconButton(onClick = open) {
                    Icon(
                        Icons.Outlined.AutoAwesome,
                        contentDescription = stringResource(R.string.home_ask_assistant),
                    )
                }
            }
        }
    val title: @Composable (Modifier) -> Unit = { modifier ->
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineSmall,
            modifier = modifier,
        )
    }
    val icon: @Composable () -> Unit = {
        Image(
            painter = painterResource(R.drawable.ha_brand_icon),
            contentDescription = stringResource(R.string.app_name),
            modifier = Modifier.size(44.dp),
        )
    }
    val status: @Composable () -> Unit = {
        StatusMenuButton(
            monitor = monitor,
            reachability = reachability,
            loading = loading,
            knownSyncAtMs = knownSyncAtMs,
            staleMeta = staleMeta,
            onSwitchConnection = onSwitchConnection,
            viewStyle = viewStyle,
            onCycleViewStyle = onCycleViewStyle,
            onOpenEdit = onOpenEdit,
            onSyncNow = onSyncNow,
            cleartextConnection = cleartextConnection,
        )
    }
    when (homeHeaderLayout(LocalDensity.current.fontScale)) {
        HomeHeaderLayout.INLINE ->
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                icon()
                Spacer(Modifier.width(12.dp))
                title(Modifier.weight(1f))
                assistant?.let {
                    it()
                    Spacer(Modifier.width(8.dp))
                }
                status()
            }

        HomeHeaderLayout.STACKED ->
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    icon()
                    Spacer(Modifier.width(12.dp))
                    title(Modifier.weight(1f))
                }
                FlowRow(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    status()
                    assistant?.invoke()
                }
            }
    }
}

/** The header status chip + its dropdown: the "what's the state of my data"
 *  surface (status, last refresh, sync now) and the dashboard controls
 *  (edit + layout style) as one modern, explorable menu. */
@Composable
private fun StatusMenuButton(
    monitor: SyncMonitor,
    reachability: ServerReachability,
    loading: Boolean,
    knownSyncAtMs: Long?,
    staleMeta: io.healthassistant.shared.data.cache.CacheMetaState?,
    onSwitchConnection: (() -> Unit)?,
    viewStyle: HomeViewStyle,
    onCycleViewStyle: ((HomeViewStyle) -> Unit)?,
    onOpenEdit: (() -> Unit)?,
    onSyncNow: () -> Unit,
    cleartextConnection: Boolean = false,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val status = homeStatus(monitor, reachability, loading, knownSyncAtMs)
    val syncing = status == HomeStatus.SYNCING
    Box {
        AssistChip(
            onClick = { menuOpen = true },
            label = {
                if (syncing) {
                    Text(stringResource(R.string.home_syncing, ((monitor.progress?.fraction ?: 0f) * 100).toInt()))
                } else {
                    Text(statusShortLabel(status))
                }
            },
            leadingIcon = {
                val dotColor = statusColor(status)
                Box(Modifier.size(10.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(10.dp)) {
                        drawCircle(dotColor)
                    }
                }
            },
            trailingIcon = {
                Icon(
                    Icons.Outlined.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.home_menu_open_desc),
                )
            },
        )
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text(
                            statusTitle(status),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        statusSupporting(monitor, staleMeta, status)?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                onClick = {},
                enabled = false,
                leadingIcon = { Icon(statusIcon(status), contentDescription = null, tint = statusColor(status)) },
            )
            if (cleartextConnection) {
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(stringResource(R.string.profile_cleartext_title), style = MaterialTheme.typography.titleSmall)
                            Text(
                                stringResource(R.string.profile_cleartext_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    onClick = {},
                    enabled = false,
                    leadingIcon = { Icon(Icons.Outlined.WarningAmber, contentDescription = null) },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.home_sync_now)) },
                leadingIcon = { Icon(Icons.Outlined.Sync, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    onSyncNow()
                },
            )
            if (onOpenEdit != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.home_edit_dashboard)) },
                    leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        onOpenEdit()
                    },
                )
            }
            if (onCycleViewStyle != null) {
                HorizontalDivider()
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(R.string.home_layout_section),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                    onClick = {},
                    enabled = false,
                )
                HomeViewStyle.entries.forEach { style ->
                    DropdownMenuItem(
                        text = { Text(viewStyleLabel(style)) },
                        trailingIcon = {
                            if (style == viewStyle) {
                                Icon(Icons.Outlined.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            }
                        },
                        onClick = {
                            menuOpen = false
                            onCycleViewStyle(style)
                        },
                    )
                }
            }
            if (onSwitchConnection != null) {
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.home_switch_connection)) },
                    leadingIcon = { Icon(Icons.Outlined.SwapHoriz, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        onSwitchConnection()
                    },
                )
            }
        }
    }
}

@Composable
private fun statusShortLabel(status: HomeStatus): String =
    when (status) {
        HomeStatus.LOADING -> stringResource(R.string.home_loading)
        HomeStatus.SYNCING -> stringResource(R.string.home_syncing_short)
        HomeStatus.UP_TO_DATE -> stringResource(R.string.home_up_to_date)
        HomeStatus.NEVER_SYNCED -> stringResource(R.string.home_never_synced)
        HomeStatus.NEEDS_ATTENTION -> stringResource(R.string.home_couldnt_sync)
        HomeStatus.SYNC_FAILED -> stringResource(R.string.home_sync_failed)
        HomeStatus.OFFLINE -> stringResource(R.string.home_offline_short)
    }

@Composable
private fun statusTitle(status: HomeStatus): String =
    when (status) {
        HomeStatus.LOADING -> stringResource(R.string.home_loading)
        HomeStatus.SYNCING -> stringResource(R.string.home_syncing_title)
        HomeStatus.UP_TO_DATE -> stringResource(R.string.home_up_to_date)
        HomeStatus.NEVER_SYNCED -> stringResource(R.string.home_never_synced)
        HomeStatus.NEEDS_ATTENTION -> stringResource(R.string.home_couldnt_sync)
        HomeStatus.SYNC_FAILED -> stringResource(R.string.home_sync_failed)
        HomeStatus.OFFLINE -> stringResource(R.string.home_offline_short)
    }

@Composable
private fun statusSupporting(
    monitor: SyncMonitor,
    staleMeta: io.healthassistant.shared.data.cache.CacheMetaState?,
    status: HomeStatus,
): String? =
    when (status) {
        HomeStatus.NEEDS_ATTENTION -> stringResource(R.string.home_tap_to_review)
        HomeStatus.SYNC_FAILED ->
            monitor.sources.mapNotNull { it.lastSyncAt }.maxOrNull()?.let {
                stringResource(R.string.home_sync_failed_last_success, relativeTimeMillis(it))
            } ?: stringResource(R.string.home_sync_failed_never_synced)
        HomeStatus.LOADING,
        HomeStatus.NEVER_SYNCED,
        -> null
        else -> cacheUpdatedLabel(staleMeta) ?: lastSyncLabel(monitor)
    }

@Composable
private fun statusColor(status: HomeStatus): Color =
    when (status) {
        HomeStatus.LOADING -> MaterialTheme.colorScheme.outline
        HomeStatus.SYNCING -> MaterialTheme.colorScheme.primary
        HomeStatus.UP_TO_DATE -> io.healthassistant.android.ui.theme.HAHealthColors.good
        HomeStatus.NEVER_SYNCED -> MaterialTheme.colorScheme.outline
        HomeStatus.NEEDS_ATTENTION -> MaterialTheme.colorScheme.error
        HomeStatus.SYNC_FAILED -> MaterialTheme.colorScheme.error
        HomeStatus.OFFLINE -> MaterialTheme.colorScheme.outline
    }

private fun statusIcon(status: HomeStatus) =
    when (status) {
        HomeStatus.LOADING -> Icons.Outlined.Schedule
        HomeStatus.SYNCING -> Icons.Outlined.Sync
        HomeStatus.UP_TO_DATE -> Icons.Outlined.CloudDone
        HomeStatus.NEVER_SYNCED -> Icons.Outlined.Schedule
        HomeStatus.NEEDS_ATTENTION -> Icons.Outlined.ErrorOutline
        HomeStatus.SYNC_FAILED -> Icons.Outlined.ErrorOutline
        HomeStatus.OFFLINE -> Icons.Outlined.CloudOff
    }

@Composable
fun viewStyleLabel(style: HomeViewStyle): String =
    when (style) {
        HomeViewStyle.GRID -> stringResource(R.string.home_view_grid)
        HomeViewStyle.LIST -> stringResource(R.string.home_view_list)
        HomeViewStyle.SIMPLE -> stringResource(R.string.home_view_simple)
    }

/** Header entry point into the native streaming assistant (`ChatRoute`,
 *  W2.5). The assistant renders read-only HITL cards; write proposals hand
 *  off to the web app for approval. */

@Composable
private fun OfflineBanner(reachability: ServerReachability) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors =
            androidx.compose.material3.CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
            ),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Outlined.ErrorOutline,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(
                    if (reachability == ServerReachability.NoInternet) R.string.home_offline else R.string.home_server_unreachable,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

@Composable
private fun lastSyncLabel(monitor: SyncMonitor): String? {
    val lastSyncAt = monitor.sources.mapNotNull { it.lastSyncAt }.maxOrNull()
    return lastSyncAt?.let { stringResource(R.string.home_last_sync, relativeTimeMillis(it)) }
}

/** M9 pull-to-refresh polish: the synced "Updated X ago" line prefers the
 *  observations cache's last-success stamp (the same StaleChip source) — it
 *  updates on every pull refresh, not only when a push sync runs. */
@Composable
private fun cacheUpdatedLabel(meta: io.healthassistant.shared.data.cache.CacheMetaState?): String? =
    meta?.lastSuccessAtEpochMs?.takeIf { it > 0L }?.let {
        stringResource(R.string.stale_updated, relativeTimeMillis(it))
    }

/** The GRID column count. 1.0 and 1.3 keep the two-column design; above that
 *  each card gets the full width, so "Oxygen Saturation" wraps at the space
 *  instead of splitting inside a word at 200%. */
internal fun metricGridColumns(fontScale: Float): Int = if (fontScale > 1.3f) 1 else 2

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun MetricGrid(
    readings: List<BiomarkerReading>,
    onOpenInsights: ((String) -> Unit)?,
    viewStyle: HomeViewStyle,
) {
    when (viewStyle) {
        HomeViewStyle.GRID ->
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                maxItemsInEachRow = metricGridColumns(LocalDensity.current.fontScale),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                readings.forEach { reading ->
                    MetricCard(
                        reading = reading,
                        onClick = onOpenInsights?.let { cb -> { cb(reading.code) } },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

        HomeViewStyle.LIST ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                readings.forEach { reading ->
                    MetricCard(
                        reading = reading,
                        onClick = onOpenInsights?.let { cb -> { cb(reading.code) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

        HomeViewStyle.SIMPLE ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                readings.forEach { reading ->
                    MetricCard(
                        reading = reading,
                        large = true,
                        onClick = onOpenInsights?.let { cb -> { cb(reading.code) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
    }
}

@Composable
private fun SectionHeader(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun MedicationRow(
    med: io.healthassistant.bridge.Medication,
    onOpenMedication: ((io.healthassistant.bridge.Medication) -> Unit)?,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .let { m -> if (onOpenMedication != null) m.clickable(onClick = { onOpenMedication(med) }) else m }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.Medication,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val name = med.displayName ?: med.dosage ?: stringResource(R.string.home_medication_fallback)
            Text(
                name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            // Dosage as subtitle only when it isn't already the title (no
            // displayName → the title IS the dosage; don't render it twice).
            med.dosage?.takeIf { it.isNotBlank() && it != name }?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ExamRow(
    exam: io.healthassistant.shared.data.ExaminationSummary,
    onOpenExam: ((String) -> Unit)?,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .let { m -> if (onOpenExam != null) m.clickable(onClick = { onOpenExam(exam.id) }) else m }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.CalendarMonth,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                exam.examinationDate ?: exam.id,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
            )
            val sub =
                buildList {
                    exam.notes?.let { notes -> toSnippet(notes, 80)?.let { add(it) } }
                    exam.extractionStatus?.let { add(prettyExamStatus(it)) }
                }.joinToString(" · ")
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun InboxPreviewRow(item: io.healthassistant.bridge.NotificationItem) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(
            item.notification?.title ?: stringResource(R.string.home_notification_fallback),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            fontWeight =
                if (item.status ==
                    "unread"
                ) {
                    androidx.compose.ui.text.font.FontWeight.Bold
                } else {
                    androidx.compose.ui.text.font.FontWeight.Normal
                },
        )
        item.notification?.body?.let { body ->
            toSnippet(body, 80)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun prettyExamStatus(status: String): String =
    when (status.lowercase()) {
        "completed" -> "Ready"
        "failed" -> "Failed"
        "pending" -> "Pending"
        else -> "Processing"
    }

/** Phase H (H.3) — the safety-critical allergies card. Lists the active
 *  allergies in plain language ("Allergies: Penicillin, Latex") so a care
 *  giver or the user themselves never has to dig for them. Shown whenever the
 *  list is non-empty (in both Simple and Advanced mode). */
@Composable
private fun AllergiesSafetyCard(allergies: List<io.healthassistant.bridge.Allergy>) {
    val names = allergies.mapNotNull { it.displayName }.filter { it.isNotBlank() }
    if (names.isEmpty()) return
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors =
            androidx.compose.material3.CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
            ),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Outlined.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.home_allergies_safety, names.take(3).joinToString(", ")),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
}
