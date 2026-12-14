package io.healthassistant.android.ui

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.healthassistant.android.R
import io.healthassistant.android.ui.components.DetailRow
import io.healthassistant.android.ui.components.RecordDetailSheet
import io.healthassistant.shared.data.SummaryDestination
import io.healthassistant.shared.data.SummaryRangeText
import io.healthassistant.shared.data.SummaryRow
import io.healthassistant.shared.data.SummarySectionKind
import io.healthassistant.shared.data.SummarySectionView
import io.healthassistant.shared.data.SummaryStatus
import io.healthassistant.shared.data.SummaryUiState
import io.healthassistant.shared.data.SummaryView
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * The visit summary: a document for the next appointment, assembled from
 * records the patient can open. Pure state + lambdas; the route owns the VM and
 * FLAG_SECURE. No section, row or line here may carry a narrative.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SummaryScreen(
    state: SummaryUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onPickAnchor: (String?) -> Unit,
    onOpenSync: () -> Unit,
    onOpenBiomarker: (String) -> Unit,
    onOpenExam: (String) -> Unit,
    onSharePdf: () -> Unit = {},
    onCreateLink: () -> Unit = {},
    onOpenSharedLinks: () -> Unit = {},
    onGetFullSummary: () -> Unit = {},
    sharingEnabled: Boolean = true,
    linksEnabled: Boolean = true,
    sharedLinksVisible: Boolean = true,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var anchorSheet by remember { mutableStateOf(false) }
    var sheetRow by remember { mutableStateOf<Pair<SummarySectionKind, SummaryRow>?>(null) }
    val content = state.content()

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.summary_title), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.summary_refresh))
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (sharedLinksVisible) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.summary_shared_links)) },
                                    onClick = {
                                        menuOpen = false
                                        onOpenSharedLinks()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.summary_refresh)) },
                                onClick = {
                                    menuOpen = false
                                    onRefresh()
                                },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            SummaryActionBar(
                state = state,
                sharingEnabled = sharingEnabled,
                linksEnabled = linksEnabled,
                onSharePdf = onSharePdf,
                onCreateLink = onCreateLink,
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            when (state) {
                SummaryUiState.Loading -> LoadingSummary()
                SummaryUiState.EmptyHistory ->
                    MessageSummary(
                        title = stringResource(R.string.summary_empty_title),
                        body = stringResource(R.string.summary_empty_body),
                        primary = onRefresh,
                        primaryLabel = stringResource(R.string.summary_refresh),
                        secondary = onOpenSync,
                        secondaryLabel = stringResource(R.string.action_go_to_sync),
                    )
                SummaryUiState.FlagOff ->
                    MessageSummary(
                        title = stringResource(R.string.summary_disabled),
                        body = null,
                        primary = onBack,
                        primaryLabel = stringResource(R.string.action_close),
                    )
                SummaryUiState.NotPermitted ->
                    MessageSummary(
                        title = stringResource(R.string.summary_not_permitted),
                        body = null,
                        primary = onBack,
                        primaryLabel = stringResource(R.string.action_close),
                    )
                is SummaryUiState.Error ->
                    MessageSummary(
                        title = stringResource(R.string.summary_error),
                        body = state.code?.let { stringResource(R.string.summary_error_code, it) },
                        primary = onRefresh,
                        primaryLabel = stringResource(R.string.action_retry),
                    )
                is SummaryUiState.Rescoped -> Unit
                else ->
                    SummaryContent(
                        state = state,
                        view = content,
                        onRefresh = onRefresh,
                        onOpenSync = onOpenSync,
                        onGetFullSummary = onGetFullSummary,
                        onChangeAnchor = { anchorSheet = true },
                        onOpenRow = { kind, row -> sheetRow = kind to row },
                    )
            }
        }
    }

    if (anchorSheet) {
        AnchorSheet(
            since = content?.since,
            visits = content?.section(SummarySectionKind.VISITS)?.rows.orEmpty(),
            onPick = { date ->
                anchorSheet = false
                onPickAnchor(date)
            },
            onDismiss = { anchorSheet = false },
        )
    }

    val selected = sheetRow
    if (selected != null) {
        ProvenanceSheet(
            kind = selected.first,
            row = selected.second,
            onDismiss = { sheetRow = null },
            onOpenBiomarker = onOpenBiomarker,
            onOpenExam = onOpenExam,
        )
    }
}

internal fun SummaryUiState.content(): SummaryView? =
    when (this) {
        is SummaryUiState.Loaded -> view
        is SummaryUiState.PartiallySynced -> view
        is SummaryUiState.Stale -> view
        is SummaryUiState.Offline -> view
        is SummaryUiState.BackOnline -> view
        else -> null
    }

@Composable
private fun LoadingSummary() {
    Column(
        Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.summary_loading), style = MaterialTheme.typography.bodyLarge)
        repeat(3) {
            Surface(
                Modifier
                    .fillMaxWidth()
                    .height(64.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {}
        }
    }
}

@Composable
private fun MessageSummary(
    title: String,
    body: String?,
    primary: () -> Unit,
    primaryLabel: String,
    secondary: (() -> Unit)? = null,
    secondaryLabel: String? = null,
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        body?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        Button(onClick = primary) { Text(primaryLabel) }
        if (secondary != null && secondaryLabel != null) {
            OutlinedButton(onClick = secondary) { Text(secondaryLabel) }
        }
    }
}

@Composable
private fun SummaryContent(
    state: SummaryUiState,
    view: SummaryView?,
    onRefresh: () -> Unit,
    onOpenSync: () -> Unit,
    onGetFullSummary: () -> Unit,
    onChangeAnchor: () -> Unit,
    onOpenRow: (SummarySectionKind, SummaryRow) -> Unit,
) {
    if (view == null) {
        MessageSummary(
            title = stringResource(R.string.summary_offline_title),
            body = stringResource(R.string.summary_offline_no_saved),
            primary = onRefresh,
            primaryLabel = stringResource(R.string.action_retry),
        )
        return
    }

    var showAll by remember { mutableStateOf(emptySet<SummarySectionKind>()) }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        view.patientName?.let { name ->
            Text(stringResource(R.string.summary_for, name), style = MaterialTheme.typography.titleLarge)
        }

        AnchorBlock(
            since = view.since,
            onChange = onChangeAnchor,
        )

        view.madeAt?.let { madeAt ->
            formatSummaryDateTime(madeAt)?.let { formatted ->
                Text(
                    stringResource(R.string.summary_made, formatted),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Text(
            stringResource(R.string.summary_framing),
            style = MaterialTheme.typography.bodyMedium,
        )

        if (state is SummaryUiState.Loaded && state.updated) {
            Text(
                stringResource(R.string.summary_updated),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        when (state) {
            is SummaryUiState.PartiallySynced ->
                Banner(
                    text = stringResource(R.string.summary_partial_unsent, state.unsentCount),
                    action = onOpenSync,
                    actionLabel = stringResource(R.string.action_sync_now),
                    secondaryAction = onRefresh,
                    secondaryLabel = stringResource(R.string.summary_refresh),
                )
            is SummaryUiState.Stale ->
                Banner(
                    text = stringResource(R.string.summary_partial_sync, relativeTime(state.lastSyncAtMs)),
                    action = onRefresh,
                    actionLabel = stringResource(R.string.summary_refresh),
                )
            is SummaryUiState.Offline ->
                Banner(
                    title = stringResource(R.string.summary_offline_title),
                    text =
                        state.savedAtMs?.let { stringResource(R.string.summary_offline_body, relativeTime(it)) }
                            ?: stringResource(R.string.summary_offline_no_saved),
                    action = onRefresh,
                    actionLabel = stringResource(R.string.action_retry),
                )
            is SummaryUiState.BackOnline ->
                Banner(
                    text = stringResource(R.string.summary_back_online),
                    action = onGetFullSummary,
                    actionLabel = stringResource(R.string.summary_back_online),
                )
            else -> Unit
        }

        view.sections.forEach { section ->
            SectionBlock(
                section = section,
                showAll = section.kind in showAll,
                onShowAll = { showAll = showAll + section.kind },
                onOpenRow = { row -> onOpenRow(section.kind, row) },
            )
        }

        view.uncheckedResults?.takeIf { it > 0 }?.let { count ->
            Text(
                stringResource(R.string.summary_unchecked_note, count),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun AnchorBlock(
    since: String?,
    onChange: () -> Unit,
) {
    val sinceText = since?.let { formatSummaryDate(it) }
    val label =
        if (sinceText !=
            null
        ) {
            stringResource(R.string.summary_since, sinceText)
        } else {
            stringResource(R.string.summary_since_no_visit)
        }
    val description = stringResource(R.string.summary_a11y_anchor, sinceText ?: stringResource(R.string.summary_since_no_visit))
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable(onClick = onChange)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick {
                    onChange()
                    true
                }
            }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(
            stringResource(R.string.summary_since_change),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
internal fun SectionBlock(
    section: SummarySectionView,
    showAll: Boolean,
    onShowAll: () -> Unit,
    onOpenRow: (SummaryRow) -> Unit,
    interactive: Boolean = true,
) {
    Spacer(Modifier.height(4.dp))
    Text(
        stringResource(sectionTitleRes(section.kind)),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
    when {
        section.unavailable ->
            Text(
                stringResource(R.string.summary_changes_unknown),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        section.rows.isEmpty() -> EmptySection(section.kind)
        else -> {
            val visible = if (showAll) section.rows else section.rows.take(section.kind.limit)
            visible.forEach { row -> RowItem(section.kind, row, onOpenRow, interactive) }
            if (section.rows.size > section.kind.limit) {
                TextButton(onClick = onShowAll) {
                    Text(stringResource(R.string.biomarkers_show_all, section.rows.size))
                }
            }
        }
    }
}

@Composable
internal fun EmptySection(kind: SummarySectionKind) {
    Text(
        stringResource(emptyTextRes(kind)),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (kind == SummarySectionKind.ALLERGIES) {
        Text(
            stringResource(R.string.summary_allergies_add),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun RowItem(
    kind: SummarySectionKind,
    row: SummaryRow,
    onOpenRow: (SummaryRow) -> Unit,
    interactive: Boolean = true,
) {
    val lineTwo = provenanceLine(kind, row)
    val lineTwoA11y = provenanceLine(kind, row, a11y = true)
    val description = rowDescription(row, lineTwoA11y)
    val base =
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
    val tappableModifier =
        if (row.tappable && interactive) {
            base
                .clickable { onOpenRow(row) }
                .clearAndSetSemantics {
                    contentDescription = description
                    role = Role.Button
                    onClick {
                        onOpenRow(row)
                        true
                    }
                }
        } else {
            base.clearAndSetSemantics { contentDescription = description }
        }
    Column(
        tappableModifier.padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            row.verb?.let { verb ->
                Text(
                    verbLabel(verb),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(row.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            firstLineValue(row)?.let {
                Text(it, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            }
            if (row.status != SummaryStatus.NONE) {
                StatusChip(row.status)
            }
            if (row.tappable && interactive) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        lineTwo?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatusChip(status: SummaryStatus) {
    val color =
        when (status) {
            SummaryStatus.HIGH, SummaryStatus.LOW -> MaterialTheme.colorScheme.error
            SummaryStatus.NORMAL -> MaterialTheme.colorScheme.primary
            SummaryStatus.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
        }
    Surface(
        color = color.copy(alpha = 0.12f),
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            statusLabel(status).orEmpty(),
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun Banner(
    text: String,
    action: () -> Unit,
    actionLabel: String,
    title: String? = null,
    secondaryAction: (() -> Unit)? = null,
    secondaryLabel: String? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            title?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = action) { Text(actionLabel) }
                if (secondaryAction != null && secondaryLabel != null) {
                    TextButton(onClick = secondaryAction) { Text(secondaryLabel) }
                }
            }
        }
    }
}

@Composable
private fun SummaryActionBar(
    state: SummaryUiState,
    sharingEnabled: Boolean,
    linksEnabled: Boolean,
    onSharePdf: () -> Unit,
    onCreateLink: () -> Unit,
) {
    val offline = state is SummaryUiState.Offline
    val empty = state is SummaryUiState.EmptyHistory
    val blocked =
        state is SummaryUiState.Loading ||
            state is SummaryUiState.FlagOff ||
            state is SummaryUiState.NotPermitted ||
            state is SummaryUiState.Error ||
            state is SummaryUiState.Rescoped
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            when {
                empty -> Text(stringResource(R.string.summary_empty_no_share), style = MaterialTheme.typography.bodySmall)
                offline -> Text(stringResource(R.string.share_offline), style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onSharePdf,
                    enabled = sharingEnabled && !blocked && !empty && !offline,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.share_as_pdf)) }
                if (linksEnabled) {
                    OutlinedButton(
                        onClick = onCreateLink,
                        enabled = sharingEnabled && !blocked && !empty && !offline,
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.share_create_link)) }
                }
            }
            if (sharingEnabled && (state is SummaryUiState.Loaded || state is SummaryUiState.PartiallySynced)) {
                Text(
                    stringResource(R.string.share_pdf_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnchorSheet(
    since: String?,
    visits: List<SummaryRow>,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            Text(stringResource(R.string.summary_since_pick_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            if (visits.isEmpty()) {
                Text(stringResource(R.string.summary_since_no_visit), style = MaterialTheme.typography.bodyMedium)
            } else {
                visits.forEach { visit ->
                    val date = visit.date
                    ListItem(
                        headlineContent = { Text(formatSummaryDate(date) ?: stringResource(R.string.summary_date_unrecorded)) },
                        supportingContent = visit.detail?.let { { Text(it) } },
                        modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable { onPick(date) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProvenanceSheet(
    kind: SummarySectionKind,
    row: SummaryRow,
    onDismiss: () -> Unit,
    onOpenBiomarker: (String) -> Unit,
    onOpenExam: (String) -> Unit,
) {
    val dateText = row.date?.let { formatSummaryDate(it) ?: it }
    val details =
        buildList {
            firstLineValue(row)?.let { add(DetailRow(stringResource(R.string.summary_sheet_reading), it)) }
            if (dateText != null) add(DetailRow(stringResource(R.string.exam_field_date), dateText))
            row.range?.let {
                add(DetailRow(stringResource(R.string.summary_sheet_range), rangeText(it, row.unit)))
            }
            provenanceLine(kind, row)?.let { add(DetailRow(stringResource(R.string.summary_sheet_source), it)) }
        }
    RecordDetailSheet(
        title = row.label,
        rows = details,
        onDismiss = onDismiss,
        extraContent = {
            when (val destination = row.destination) {
                is SummaryDestination.Biomarker ->
                    TextButton(onClick = {
                        onDismiss()
                        onOpenBiomarker(destination.code)
                    }) { Text(stringResource(R.string.summary_open_reading)) }
                is SummaryDestination.Examination ->
                    TextButton(onClick = {
                        onDismiss()
                        onOpenExam(destination.examId)
                    }) { Text(stringResource(R.string.summary_open_visit)) }
                SummaryDestination.None -> Unit
            }
        },
    )
}

@Composable
internal fun firstLineValue(row: SummaryRow): String? =
    when {
        row.value != null -> listOfNotNull(row.value, row.unit).joinToString(" ")
        row.dose != null -> row.dose
        else -> null
    }

@Composable
internal fun provenanceLine(
    kind: SummarySectionKind,
    row: SummaryRow,
    a11y: Boolean = false,
): String? {
    val parts = mutableListOf<String>()
    if (kind == SummarySectionKind.RESULTS) {
        row.range?.let { range ->
            val low = range.low
            val high = range.high
            if (low != null && high != null) {
                parts +=
                    if (a11y) {
                        stringResource(R.string.summary_row_range_a11y, low, high)
                    } else {
                        stringResource(R.string.summary_row_range, low, high)
                    }
            } else {
                parts += listOfNotNull(low, high).joinToString("–")
            }
        }
    }
    if (kind == SummarySectionKind.MEDICATIONS) {
        if (row.dose == null) parts += stringResource(R.string.summary_dose_unrecorded)
        row.frequency?.let { parts += it }
        row.since?.let { parts += stringResource(R.string.summary_since_date, formatSummaryDate(it) ?: it) }
    }
    if (kind == SummarySectionKind.ALLERGIES) {
        row.detail?.let { parts += it }
        row.statusWord?.let { parts += it }
    }
    if (kind == SummarySectionKind.VISITS) {
        (row.date ?: row.sourceDate)?.let { parts += formatSummaryDate(it) ?: it }
        row.detail?.let { parts += it }
    }
    if (kind == SummarySectionKind.RESULTS) {
        (row.date ?: row.sourceDate)?.let { parts += formatSummaryDate(it) ?: it }
    }
    if (kind == SummarySectionKind.CONDITIONS) {
        row.since?.let { parts += stringResource(R.string.summary_since_date, formatSummaryDate(it) ?: it) }
        row.statusWord?.let { parts += it }
    }
    if (kind == SummarySectionKind.VACCINES || kind == SummarySectionKind.CHANGES) {
        (row.date ?: row.sourceDate)?.let { parts += formatSummaryDate(it) ?: it }
    }
    parts += sourceLine(row)
    return parts.filter { it.isNotBlank() }.joinToString(" · ").takeIf { it.isNotBlank() }
}

@Composable
private fun sourceLine(row: SummaryRow): String =
    when (row.sourceKind) {
        "observation", "biomarker", "result" -> stringResource(R.string.summary_row_source_sync)
        "examination", "exam", "visit" -> {
            val date = row.sourceDate ?: row.date
            if (date != null) {
                stringResource(R.string.summary_row_source_exam, formatSummaryDate(date) ?: date)
            } else {
                stringResource(R.string.summary_row_source_sync)
            }
        }
        else -> {
            val date = row.sourceDate ?: row.date
            if (date != null) stringResource(R.string.summary_row_updated, formatSummaryDate(date) ?: date) else ""
        }
    }

@Composable
internal fun rowDescription(
    row: SummaryRow,
    lineTwo: String?,
): String {
    val status = statusLabel(row.status)?.takeIf { row.status != SummaryStatus.NONE }
    val lineOne =
        listOfNotNull(
            row.label,
            listOfNotNull(row.value, row.unit).joinToString(" ").takeIf { it.isNotBlank() },
            row.dose,
            status,
        ).joinToString(", ")
    val parts = mutableListOf(lineOne + ".")
    lineTwo?.takeIf { it.isNotBlank() }?.let { parts += it + "." }
    when (val destination = row.destination) {
        is SummaryDestination.Biomarker -> parts += stringResource(R.string.summary_a11y_open_reading)
        is SummaryDestination.Examination -> parts += stringResource(R.string.summary_a11y_open_visit)
        SummaryDestination.None ->
            if (row.canOpenSheet) parts += stringResource(R.string.summary_a11y_open_record)
    }
    return parts.joinToString(" ")
}

@Composable
internal fun statusLabel(status: SummaryStatus): String? =
    when (status) {
        SummaryStatus.HIGH -> stringResource(R.string.status_high)
        SummaryStatus.LOW -> stringResource(R.string.status_low)
        SummaryStatus.NORMAL -> stringResource(R.string.status_normal)
        SummaryStatus.NONE -> null
    }

@Composable
internal fun verbLabel(verb: String): String =
    when (verb.lowercase()) {
        "new_result" -> stringResource(R.string.summary_change_new_result)
        "new_visit" -> stringResource(R.string.summary_change_new_visit)
        "new_document" -> stringResource(R.string.summary_change_new_document)
        "started" -> stringResource(R.string.summary_change_started)
        "stopped" -> stringResource(R.string.summary_change_stopped)
        "dose_changed", "dose" -> stringResource(R.string.summary_change_dose)
        else -> verb
    }

internal fun sectionTitleRes(kind: SummarySectionKind): Int =
    when (kind) {
        SummarySectionKind.CHANGES -> R.string.summary_section_changes
        SummarySectionKind.CONDITIONS -> R.string.summary_section_conditions
        SummarySectionKind.MEDICATIONS -> R.string.summary_section_medications
        SummarySectionKind.ALLERGIES -> R.string.summary_section_allergies
        SummarySectionKind.VACCINES -> R.string.summary_section_vaccines
        SummarySectionKind.RESULTS -> R.string.summary_section_results
        SummarySectionKind.VISITS -> R.string.summary_section_visits
    }

internal fun emptyTextRes(kind: SummarySectionKind): Int =
    when (kind) {
        SummarySectionKind.CHANGES -> R.string.summary_none_changes
        SummarySectionKind.CONDITIONS -> R.string.summary_none_conditions
        SummarySectionKind.MEDICATIONS -> R.string.summary_none_medications
        SummarySectionKind.ALLERGIES -> R.string.summary_none_allergies
        SummarySectionKind.VACCINES -> R.string.summary_none_vaccines
        SummarySectionKind.RESULTS -> R.string.summary_none_results
        SummarySectionKind.VISITS -> R.string.summary_none_visits
    }

internal fun rangeText(
    range: SummaryRangeText,
    unit: String?,
): String {
    val body =
        when {
            range.low != null && range.high != null -> "${range.low}–${range.high}"
            else -> listOfNotNull(range.low, range.high).joinToString("–")
        }
    return listOfNotNull(body, unit).joinToString(" ")
}

@Composable
internal fun formatSummaryDate(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val locale = appLocale()
    val local =
        runCatching { OffsetDateTime.parse(raw).toLocalDate() }.getOrNull()
            ?: runCatching { LocalDate.parse(raw) }.getOrNull()
            ?: runCatching { Instant.parse(raw).atZone(ZoneId.systemDefault()).toLocalDate() }.getOrNull()
            ?: return raw
    return DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(local)
}

@Composable
internal fun formatSummaryDateTime(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val locale = appLocale()
    val local =
        runCatching { OffsetDateTime.parse(raw).toLocalDateTime() }.getOrNull()
            ?: runCatching { Instant.parse(raw).atZone(ZoneId.systemDefault()).toLocalDateTime() }.getOrNull()
            ?: return raw
    return DateTimeFormatter
        .ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(locale)
        .format(local)
}

private fun relativeTime(atMs: Long): String =
    DateUtils.getRelativeTimeSpanString(atMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
