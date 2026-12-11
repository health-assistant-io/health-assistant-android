package io.healthassistant.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.healthassistant.android.R
import io.healthassistant.android.data.ConnectionMeta
import io.healthassistant.android.data.GrantItem
import io.healthassistant.android.ui.components.relativeTimeMillis
import io.healthassistant.shared.onboarding.ConnectionCredential
import java.net.URI

/** One saved person/connection on the family surface. */
data class FamilyConnectionItem(
    val id: String,
    val displayName: String,
    val relationship: String?,
    val lastSyncedAtMs: Long?,
    val active: Boolean,
)

/** Build the row for a saved connection from the local credential + metadata.
 *  The alias never asks the server for a name. */
fun familyConnectionItem(
    credential: ConnectionCredential,
    meta: ConnectionMeta,
    activeId: String?,
): FamilyConnectionItem {
    val host = runCatching { URI(credential.baseUrl).host }.getOrNull()?.takeIf { !it.isNullOrBlank() }
    return FamilyConnectionItem(
        id = credential.integrationId,
        displayName = meta.displayName ?: host ?: credential.baseUrl,
        relationship = meta.relationship,
        lastSyncedAtMs = meta.lastSyncedAtMs,
        active = credential.integrationId == activeId,
    )
}

/**
 * Family surface: saved people plus the active patient's owner-side access
 * list. Pure state + lambdas; the route wires the credential store, the bridge
 * grants source and navigation. Removal is deliberately absent — it belongs to
 * the per-connection purge flow.
 */
@Composable
fun FamilyScreen(
    connections: List<FamilyConnectionItem>,
    access: AccessUiState,
    revokingId: String?,
    revokeError: RevokeError?,
    onSelect: (String) -> Unit,
    onOpen: (String) -> Unit,
    onAddPerson: () -> Unit,
    onEditPerson: (FamilyConnectionItem) -> Unit,
    onInviteCaregiver: () -> Unit,
    onRevoke: (GrantItem) -> Unit,
    onRetryAccess: () -> Unit,
    onDismissRevokeError: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.family_title), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.weight(1f))
            Button(onClick = onAddPerson) {
                Icon(Icons.Outlined.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.family_add_person))
            }
        }

        if (connections.isEmpty()) {
            Text(
                stringResource(R.string.family_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            connections.forEach { item ->
                ConnectionCard(
                    item = item,
                    onSelect = { onSelect(item.id) },
                    onOpen = { onOpen(item.id) },
                    onEdit = { onEditPerson(item) },
                )
            }
        }

        if (access !is AccessUiState.Hidden) {
            Spacer(Modifier.size(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.family_access_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onInviteCaregiver) {
                    Text(stringResource(R.string.family_access_invite))
                }
            }
            AccessSection(
                access = access,
                revokingId = revokingId,
                revokeError = revokeError,
                onInviteCaregiver = onInviteCaregiver,
                onRevoke = onRevoke,
                onRetryAccess = onRetryAccess,
                onDismissRevokeError = onDismissRevokeError,
            )
        }
    }
}

@Composable
private fun ConnectionCard(
    item: FamilyConnectionItem,
    onSelect: () -> Unit,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
) {
    val initial =
        item.displayName
            .trim()
            .take(1)
            .uppercase()
            .ifBlank { "?" }
    val container =
        if (item.active) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onSelect)
                    .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(44.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    initial,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        item.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (item.active) {
                        Spacer(Modifier.size(8.dp))
                        Icon(
                            Icons.Outlined.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            stringResource(R.string.family_active),
                            modifier = Modifier.testTag("family_active_${item.id}"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                item.relationship?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    item.lastSyncedAtMs?.let { stringResource(R.string.home_last_sync, relativeTimeMillis(it)) }
                        ?: stringResource(R.string.family_never_synced),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onEdit) {
                Icon(
                    Icons.Outlined.Edit,
                    contentDescription = stringResource(R.string.family_edit_person),
                    modifier = Modifier.size(20.dp),
                )
            }
            TextButton(onClick = onOpen) {
                Text(stringResource(R.string.family_open))
            }
        }
    }
}

@Composable
private fun AccessSection(
    access: AccessUiState,
    revokingId: String?,
    revokeError: RevokeError?,
    onInviteCaregiver: () -> Unit,
    onRevoke: (GrantItem) -> Unit,
    onRetryAccess: () -> Unit,
    onDismissRevokeError: () -> Unit,
) {
    revokeError?.let { error ->
        Text(
            stringResource(
                if (error == RevokeError.FORBIDDEN) {
                    R.string.family_revoke_forbidden
                } else {
                    R.string.family_revoke_failed
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        TextButton(onClick = onDismissRevokeError) {
            Text(stringResource(R.string.action_close))
        }
    }

    when (access) {
        AccessUiState.Loading -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.family_access_loading), style = MaterialTheme.typography.bodyMedium)
            }
        }
        AccessUiState.Disabled -> {
            Text(
                stringResource(R.string.family_access_managed_in_web),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onInviteCaregiver) {
                Text(stringResource(R.string.family_access_manage_web))
            }
        }
        AccessUiState.Error -> {
            Text(
                stringResource(R.string.family_access_error),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = onRetryAccess) {
                Text(stringResource(R.string.action_retry))
            }
        }
        is AccessUiState.Loaded -> {
            if (access.grants.isEmpty()) {
                Text(
                    stringResource(R.string.family_access_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                access.grants.forEach { grant ->
                    GrantRow(
                        grant = grant,
                        revoking = revokingId == grant.id,
                        onRevoke = { onRevoke(grant) },
                    )
                }
            }
        }
        AccessUiState.Hidden -> Unit
    }
}

@Composable
private fun GrantRow(
    grant: GrantItem,
    revoking: Boolean,
    onRevoke: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    grant.name ?: stringResource(R.string.family_access_unnamed),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(R.string.family_access_scope, grantScopeLabel(grant.scope)),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    stringResource(R.string.family_access_status, grantStatusLabel(grant.status)),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    grant.expiresAt?.let { stringResource(R.string.family_access_expires, it) }
                        ?: stringResource(R.string.family_access_no_expiry),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { confirming = true }, enabled = !revoking) {
                Text(stringResource(R.string.family_access_revoke))
            }
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.family_access_revoke_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.family_access_revoke_confirm_body,
                        grant.name ?: stringResource(R.string.family_access_unnamed),
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onRevoke()
                    },
                ) {
                    Text(stringResource(R.string.family_access_revoke_confirm_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun grantScopeLabel(scope: String): String =
    when (scope.lowercase()) {
        "read" -> stringResource(R.string.grant_scope_read)
        "write" -> stringResource(R.string.grant_scope_write)
        "admin" -> stringResource(R.string.grant_scope_admin)
        else -> scope
    }

@Composable
private fun grantStatusLabel(status: String): String =
    when (status.lowercase()) {
        "active" -> stringResource(R.string.grant_status_active)
        "pending" -> stringResource(R.string.grant_status_pending)
        "revoked" -> stringResource(R.string.grant_status_revoked)
        "expired" -> stringResource(R.string.grant_status_expired)
        else -> status
    }
