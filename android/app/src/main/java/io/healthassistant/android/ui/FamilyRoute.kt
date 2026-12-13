package io.healthassistant.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.healthassistant.android.R
import io.healthassistant.android.data.ConnectionMeta
import io.healthassistant.android.data.GrantsSource
import io.healthassistant.android.web.trustedWebAppUrl
import io.healthassistant.shared.data.ServerFeatures
import io.healthassistant.shared.onboarding.ConnectionCredential

/**
 * Stateful owner of the Family tab. The connection list is built from
 * [ConnectionCredential]s + local [ConnectionMeta] (no server round-trip); only
 * the "People with access" section reads the bridge, scoped to the active
 * connection id. The edit dialog writes the local display name / relationship.
 */
@Composable
fun FamilyRoute(
    connections: List<ConnectionCredential>,
    activeId: String?,
    metaFor: (String) -> ConnectionMeta,
    grantsFor: (String) -> GrantsSource?,
    featuresFor: (String) -> ServerFeatures,
    onSelect: (String) -> Unit,
    onOpen: (String) -> Unit,
    onAddPerson: () -> Unit,
    onSavePerson: (String, String?, String?) -> Unit,
    onOpenWebAccess: (String) -> Unit,
) {
    val vm: FamilyViewModel = viewModel(factory = FamilyViewModel.factory(grantsFor, featuresFor))
    val state by vm.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<FamilyConnectionItem?>(null) }
    var webAccessBlocked by remember { mutableStateOf(false) }
    val activeCredential = connections.firstOrNull { it.integrationId == activeId }

    LaunchedEffect(activeId) {
        vm.loadAccess(activeId)
    }

    val inviteCaregiver = {
        val url =
            trustedWebAppUrl(
                frontendOrigin = activeCredential?.frontendBaseUrl,
                connectionBaseUrl = activeCredential?.baseUrl,
                path = "admin/tenant/access",
            )
        if (url != null) {
            onOpenWebAccess(url)
        } else {
            webAccessBlocked = true
        }
    }

    FamilyScreen(
        connections = connections.map { familyConnectionItem(it, metaFor(it.integrationId), activeId) },
        access = state.access,
        revokingId = state.revokingId,
        revokeError = state.revokeError,
        onSelect = onSelect,
        onOpen = onOpen,
        onAddPerson = onAddPerson,
        onEditPerson = { editing = it },
        onInviteCaregiver = inviteCaregiver,
        onRevoke = { grant -> vm.revoke(activeId, grant.id) },
        onRetryAccess = { vm.loadAccess(activeId) },
        onDismissRevokeError = vm::dismissRevokeError,
    )

    if (webAccessBlocked) {
        AlertDialog(
            onDismissRequest = { webAccessBlocked = false },
            title = { Text(stringResource(R.string.family_web_access_blocked_title)) },
            text = { Text(stringResource(R.string.family_web_access_blocked)) },
            confirmButton = {
                TextButton(onClick = { webAccessBlocked = false }) {
                    Text(stringResource(R.string.action_close))
                }
            },
        )
    }

    editing?.let { item ->
        val meta = metaFor(item.id)
        EditPersonDialog(
            initialName = meta.displayName,
            initialRelationship = meta.relationship,
            onDismiss = { editing = null },
            onSave = { name, relationship ->
                onSavePerson(item.id, name, relationship)
                editing = null
            },
        )
    }
}

@Composable
private fun EditPersonDialog(
    initialName: String?,
    initialRelationship: String?,
    onDismiss: () -> Unit,
    onSave: (String?, String?) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName.orEmpty()) }
    var relationship by remember(initialRelationship) { mutableStateOf(initialRelationship.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.family_edit_person)) },
        text = {
            Column(modifier = Modifier.padding(top = 8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.family_name_label)) },
                    placeholder = { Text(stringResource(R.string.family_name_hint)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = relationship,
                    onValueChange = { relationship = it },
                    label = { Text(stringResource(R.string.family_relationship_label)) },
                    placeholder = { Text(stringResource(R.string.family_relationship_hint)) },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name.trim().takeIf { it.isNotBlank() }, relationship.trim().takeIf { it.isNotBlank() }) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
