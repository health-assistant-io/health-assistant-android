package io.healthassistant.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.healthassistant.android.R

@Composable
fun ShareFlowRoute(
    state: ShareFlowUiState,
    viewModel: ShareFlowViewModel,
    onManageLinks: () -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val codeCopied = stringResource(R.string.share_code_copied)
    val linkCopied = stringResource(R.string.share_link_copied)
    val shareChooser = stringResource(R.string.share_send_link)
    val codeShareChooser = stringResource(R.string.share_code_share)
    val codeLabel = stringResource(R.string.share_field_code)
    val linkLabel = stringResource(R.string.share_field_link)

    BackHandler(enabled = true) { viewModel.back() }

    ShareFlowScreen(
        state = state,
        onBack = viewModel::back,
        onContinuePreview = viewModel::continueFromPreview,
        onSelectExpiry = viewModel::selectExpiry,
        onContinueExpiry = viewModel::continueFromExpiry,
        onSelectPasscodeLength = viewModel::selectPasscodeLength,
        onCreateLink = viewModel::createLink,
        onCopyCode = { code ->
            copyText(context, codeLabel, code)
            Toast.makeText(context, codeCopied, Toast.LENGTH_SHORT).show()
        },
        onShareCode = { code ->
            startShare(context, ShareIntents.code(code), codeShareChooser)
        },
        onCopyLink = { url ->
            copyText(context, linkLabel, url)
            Toast.makeText(context, linkCopied, Toast.LENGTH_SHORT).show()
        },
        onShareLink = { url ->
            startShare(context, ShareIntents.link(url), shareChooser)
        },
        onManageLinks = onManageLinks,
        onDone = {
            viewModel.close()
            onDone()
        },
        onRetry = viewModel::retry,
        onLeave = viewModel::confirmLeave,
        onCancelLeave = viewModel::cancelLeave,
    )
}

private fun copyText(
    context: Context,
    label: String,
    text: String,
) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun startShare(
    context: Context,
    intent: Intent,
    chooser: String,
) {
    context.startActivity(Intent.createChooser(intent, chooser))
}
