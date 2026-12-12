package io.healthassistant.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.healthassistant.android.R
import io.healthassistant.shared.data.ShareLinkRow
import io.healthassistant.shared.data.ShareLinkStatus

/**
 * The owner-facing list: dates and a status word only. No token, no token
 * prefix and no "last opened" claim. Revoke is a button with a confirmation,
 * never a swipe.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ShareLinksScreen(
    state: ShareLinksUiState,
    patientName: String?,
    revokingId: String?,
    offlineRetry: Boolean = false,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRevoke: (String) -> Unit,
    onCreateNew: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingRevoke by remember { mutableStateOf<String?>(null) }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.share_links_title), modifier = Modifier.semantics { heading() }) },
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
            patientName?.let {
                Text(stringResource(R.string.share_links_for, it), style = MaterialTheme.typography.titleLarge)
            }
            if (offlineRetry) {
                Text(
                    stringResource(R.string.share_links_revoke_retry),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            when (state) {
                ShareLinksUiState.Loading ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        CircularProgressIndicator()
                    }
                ShareLinksUiState.Empty ->
                    Text(stringResource(R.string.share_links_empty), style = MaterialTheme.typography.bodyMedium)
                ShareLinksUiState.Error -> {
                    Text(stringResource(R.string.share_links_load_error), style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = onRefresh) { Text(stringResource(R.string.action_retry)) }
                }
                ShareLinksUiState.Offline ->
                    Text(stringResource(R.string.share_links_offline), style = MaterialTheme.typography.bodyMedium)
                ShareLinksUiState.FeatureDisabled ->
                    Text(stringResource(R.string.share_disabled), style = MaterialTheme.typography.bodyLarge)
                ShareLinksUiState.NotPermitted ->
                    Text(stringResource(R.string.summary_not_permitted), style = MaterialTheme.typography.bodyLarge)
                is ShareLinksUiState.Loaded ->
                    state.rows.forEach { row ->
                        LinkRow(
                            row = row,
                            revoking = revokingId == row.id,
                            onRevoke = { pendingRevoke = row.id },
                        )
                    }
            }

            Text(
                stringResource(R.string.share_links_help),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onCreateNew) {
                Text(stringResource(R.string.share_links_create_new))
            }
        }
    }

    val revokeId = pendingRevoke
    if (revokeId != null) {
        AlertDialog(
            onDismissRequest = { pendingRevoke = null },
            title = { Text(stringResource(R.string.share_links_revoke_confirm_title)) },
            text = { Text(stringResource(R.string.share_links_revoke_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingRevoke = null
                    onRevoke(revokeId)
                }) { Text(stringResource(R.string.share_links_revoke_confirm_action)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRevoke = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun LinkRow(
    row: ShareLinkRow,
    revoking: Boolean,
    onRevoke: () -> Unit,
) {
    val created = formatSummaryDate(row.createdAt)
    val expires = formatSummaryDate(row.expiresAt)
    val status = statusWord(row.statusWord)
    val createdText = created?.let { stringResource(R.string.share_links_created, it) }
    val expiresText = expires?.let { stringResource(R.string.share_links_expires, it) }
    val lockedDetail =
        if (row.statusWord == ShareLinkStatus.LOCKED) {
            stringResource(R.string.share_links_locked_detail)
        } else {
            null
        }
    val description =
        listOfNotNull(createdText, expiresText, status, lockedDetail)
            .joinToString(". ") + "."

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .clearAndSetSemantics {
                        contentDescription = description
                        liveRegion = LiveRegionMode.Polite
                    },
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    createdText?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    expiresText?.let {
                        Text("·", style = MaterialTheme.typography.bodySmall)
                        Text(it, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text(status, style = MaterialTheme.typography.bodyLarge)
                lockedDetail?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (row.statusWord == ShareLinkStatus.ACTIVE || row.statusWord == ShareLinkStatus.LOCKED) {
                TextButton(onClick = onRevoke, enabled = !revoking) {
                    Text(stringResource(R.string.family_access_revoke))
                }
            }
        }
    }
}

@Composable
private fun statusWord(status: ShareLinkStatus): String =
    when (status) {
        ShareLinkStatus.ACTIVE -> stringResource(R.string.share_status_active)
        ShareLinkStatus.EXPIRED -> stringResource(R.string.share_status_expired)
        ShareLinkStatus.REVOKED -> stringResource(R.string.share_status_revoked)
        ShareLinkStatus.LOCKED -> stringResource(R.string.share_status_locked)
    }
