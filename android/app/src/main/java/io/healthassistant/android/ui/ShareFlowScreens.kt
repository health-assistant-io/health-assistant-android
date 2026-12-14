package io.healthassistant.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.healthassistant.android.R
import io.healthassistant.shared.data.SHARE_EXPIRY_OPTIONS
import io.healthassistant.shared.data.ShareLinkCreated
import io.healthassistant.shared.data.SharePasscodeLength
import io.healthassistant.shared.data.SummaryRow
import io.healthassistant.shared.data.SummarySectionKind
import io.healthassistant.shared.data.SummarySectionView
import io.healthassistant.shared.data.SummaryStatus
import io.healthassistant.shared.data.SummaryView
import io.healthassistant.shared.data.groupedPasscode
import io.healthassistant.shared.data.spokenPasscode
import java.time.LocalDate
import java.util.Locale

/**
 * The link flow's four screens. Pure state + lambdas; the route owns clipboard,
 * the system share sheet, FLAG_SECURE and the leave confirmation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareFlowScreen(
    state: ShareFlowUiState,
    onBack: () -> Unit,
    onContinuePreview: () -> Unit,
    onSelectExpiry: (Int) -> Unit,
    onContinueExpiry: () -> Unit,
    onSelectPasscodeLength: (SharePasscodeLength) -> Unit,
    onCreateLink: () -> Unit,
    onCopyCode: (String) -> Unit,
    onShareCode: (String) -> Unit,
    onCopyLink: (String) -> Unit,
    onShareLink: (String) -> Unit,
    onManageLinks: () -> Unit,
    onDone: () -> Unit,
    onRetry: () -> Unit,
    onLeave: () -> Unit,
    onCancelLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title =
        when (state.step) {
            ShareStep.PREVIEW -> R.string.share_preview_title
            ShareStep.EXPIRY -> R.string.share_expiry_title
            ShareStep.PASSCODE -> R.string.share_code_title
            ShareStep.CREATED -> R.string.share_created_title
        }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(title), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (state.step) {
                ShareStep.PREVIEW ->
                    PreviewStep(
                        view = state.view,
                        onContinue = onContinuePreview,
                    )
                ShareStep.EXPIRY ->
                    ExpiryStep(
                        selectedDays = state.expiryDays,
                        offline = state.offline,
                        onSelect = onSelectExpiry,
                        onContinue = onContinueExpiry,
                    )
                ShareStep.PASSCODE ->
                    PasscodeStep(
                        state = state,
                        onSelectLength = onSelectPasscodeLength,
                        onCreateLink = onCreateLink,
                        onCopyCode = onCopyCode,
                        onShareCode = onShareCode,
                        onRetry = onRetry,
                    )
                ShareStep.CREATED ->
                    CreatedStep(
                        created = state.created,
                        onCopyLink = onCopyLink,
                        onShareLink = onShareLink,
                        onCopyCode = onCopyCode,
                        onManageLinks = onManageLinks,
                        onDone = onDone,
                    )
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (state.leaveDialog) {
        AlertDialog(
            onDismissRequest = onCancelLeave,
            title = { Text(stringResource(R.string.share_code_leave_title)) },
            text = { Text(stringResource(R.string.share_code_leave_body)) },
            confirmButton = {
                TextButton(onClick = onLeave) { Text(stringResource(R.string.share_code_leave_action)) }
            },
            dismissButton = {
                TextButton(onClick = onCancelLeave) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun PreviewStep(
    view: SummaryView?,
    onContinue: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.share_preview_banner), style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(R.string.share_preview_language, appLanguageName()),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    if (view == null) {
        Text(stringResource(R.string.summary_error), style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onContinue, enabled = false) { Text(stringResource(R.string.share_continue)) }
        return
    }

    Text(
        stringResource(R.string.summary_title),
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.semantics { heading() },
    )
    view.patientName?.let {
        Text(stringResource(R.string.summary_for, it), style = MaterialTheme.typography.titleLarge)
    }
    val sinceText = view.since?.let { formatSummaryDate(it) }
    if (sinceText != null) {
        Text(stringResource(R.string.summary_since, sinceText), style = MaterialTheme.typography.titleMedium)
    }
    Text(stringResource(R.string.summary_framing), style = MaterialTheme.typography.bodyMedium)

    view.sections.forEach { section ->
        ArtifactSection(section)
    }

    view.uncheckedResults?.takeIf { it > 0 }?.let { count ->
        Text(
            stringResource(R.string.summary_unchecked_note, count),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    view.madeAt?.let { made ->
        formatSummaryDateTime(made)?.let {
            Text(
                stringResource(R.string.summary_made, it),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Text(
        stringResource(R.string.share_page_footer),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(onClick = onContinue, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.share_continue))
    }
}

@Composable
private fun ArtifactSection(section: SummarySectionView) {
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
            )
        section.rows.isEmpty() -> EmptySection(section.kind)
        else ->
            section.rows.forEach { row ->
                ArtifactRow(section.kind, row)
            }
    }
}

@Composable
private fun ArtifactRow(
    kind: SummarySectionKind,
    row: SummaryRow,
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            row.verb?.let {
                Text(
                    verbLabel(it),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(row.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            firstLineValue(row)?.let {
                Text(it, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            }
            if (row.status != SummaryStatus.NONE) {
                Text(statusLabel(row.status).orEmpty(), style = MaterialTheme.typography.labelLarge)
            }
        }
        provenanceLine(kind, row)?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ExpiryStep(
    selectedDays: Int,
    offline: Boolean,
    onSelect: (Int) -> Unit,
    onContinue: () -> Unit,
) {
    SHARE_EXPIRY_OPTIONS.forEach { option ->
        val selected = option.days == selectedDays
        val label =
            if (option.maximum) {
                stringResource(R.string.share_expiry_30)
            } else {
                stringResource(R.string.share_expiry_days, option.days)
            }
        val date = formatSummaryDate(LocalDate.now().plusDays(option.days.toLong()).toString()).orEmpty()
        Row(
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .selectable(selected = selected, onClick = { onSelect(option.days) })
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RadioButton(selected = selected, onClick = { onSelect(option.days) })
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.share_expiry_until, date),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    Text(
        stringResource(R.string.share_expiry_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (offline) {
        Text(
            stringResource(R.string.share_offline),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    Button(onClick = onContinue, enabled = !offline, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.share_continue))
    }
}

@Composable
private fun PasscodeStep(
    state: ShareFlowUiState,
    onSelectLength: (SharePasscodeLength) -> Unit,
    onCreateLink: () -> Unit,
    onCopyCode: (String) -> Unit,
    onShareCode: (String) -> Unit,
    onRetry: () -> Unit,
) {
    when {
        state.featureDisabled -> {
            Text(stringResource(R.string.share_disabled), style = MaterialTheme.typography.bodyLarge)
            return
        }
        state.notPermitted -> {
            Text(stringResource(R.string.summary_not_permitted), style = MaterialTheme.typography.bodyLarge)
            return
        }
        state.working -> {
            Text(stringResource(R.string.share_creating), style = MaterialTheme.typography.bodyLarge)
            return
        }
        state.failed || state.created == null -> {
            Text(stringResource(R.string.share_error), style = MaterialTheme.typography.bodyLarge)
            Button(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
            return
        }
    }

    val created = state.created
    Text(
        stringResource(R.string.share_code_explain, created.passcode.length),
        style = MaterialTheme.typography.bodyMedium,
    )
    CodeDisplay(created.passcode, style = MaterialTheme.typography.headlineSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { onCopyCode(created.passcode) }, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.share_code_copy))
        }
        OutlinedButton(onClick = { onShareCode(created.passcode) }, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.share_code_share))
        }
    }
    Text(stringResource(R.string.share_code_separate), style = MaterialTheme.typography.bodyMedium)
    OutlinedButton(onClick = { onSelectLength(state.passcodeLength.toggled()) }) {
        Text(
            stringResource(
                if (state.passcodeLength == SharePasscodeLength.SIX) {
                    R.string.share_code_longer
                } else {
                    R.string.share_code_shorter
                },
            ),
        )
    }
    val maxAttempts = created.maxAttempts
    val lockoutMinutes = created.lockoutMinutes
    if (maxAttempts != null && lockoutMinutes != null) {
        Text(
            stringResource(R.string.share_code_lock_note, maxAttempts, lockoutMinutes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Text(
        stringResource(R.string.share_code_lost),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(onClick = onCreateLink, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.share_create_action))
    }
}

@Composable
private fun CreatedStep(
    created: ShareLinkCreated?,
    onCopyLink: (String) -> Unit,
    onShareLink: (String) -> Unit,
    onCopyCode: (String) -> Unit,
    onManageLinks: () -> Unit,
    onDone: () -> Unit,
) {
    if (created == null) {
        Text(stringResource(R.string.share_error), style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onDone) { Text(stringResource(R.string.share_done)) }
        return
    }
    Text(stringResource(R.string.share_field_link), style = MaterialTheme.typography.labelLarge)
    Text(created.url, style = MaterialTheme.typography.bodyMedium)
    OutlinedButton(onClick = { onCopyLink(created.url) }) {
        Text(stringResource(R.string.share_copy_link))
    }
    HorizontalDivider()
    Text(stringResource(R.string.share_field_code), style = MaterialTheme.typography.labelLarge)
    CodeDisplay(created.passcode, style = MaterialTheme.typography.headlineSmall)
    OutlinedButton(onClick = { onCopyCode(created.passcode) }) {
        Text(stringResource(R.string.share_code_copy))
    }
    created.since?.let { since ->
        Text(
            stringResource(R.string.share_created_since, formatSummaryDate(since) ?: since),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    created.locale?.let { tag ->
        Text(
            stringResource(R.string.share_created_language, languageNameForTag(tag)),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    val expires = formatSummaryDate(created.expiresAt).orEmpty()
    Text(
        stringResource(R.string.share_created_expiry, expires),
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        stringResource(R.string.share_warning, expires),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Button(onClick = { onShareLink(created.url) }, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.share_send_link))
        }
        OutlinedButton(onClick = onManageLinks, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.share_manage_links))
        }
    }
    TextButton(onClick = onDone) { Text(stringResource(R.string.share_done)) }
}

@Composable
private fun CodeDisplay(
    digits: String,
    style: androidx.compose.ui.text.TextStyle,
) {
    val spoken = stringResource(R.string.share_code_a11y, spokenPasscode(digits))
    Text(
        groupedPasscode(digits),
        style = style,
        modifier =
            Modifier
                .fillMaxWidth()
                .clearAndSetSemantics { contentDescription = spoken },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfShareSheet(
    loading: Boolean,
    failed: Boolean,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            Text(stringResource(R.string.share_pdf_warning), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            if (loading) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator()
                }
            } else {
                if (failed) {
                    Text(
                        stringResource(R.string.share_error),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Button(onClick = onShare, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.share_as_pdf))
                }
            }
        }
    }
}

@Composable
private fun appLanguageName(): String {
    val locale = appLocale()
    return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
}

@Composable
private fun languageNameForTag(tag: String): String {
    val locale = Locale.forLanguageTag(tag)
    val display = appLocale()
    return locale.getDisplayLanguage(display).replaceFirstChar { it.titlecase(display) }
}
