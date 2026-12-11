package io.healthassistant.android.chat

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.healthassistant.bridge.BridgeClient
import io.healthassistant.shared.chat.BridgeChatGateway
import io.healthassistant.shared.chat.ChatCitationTarget
import io.healthassistant.shared.data.repository.ConnectivityProvider
import org.koin.compose.koinInject

@Composable
fun ChatRoute(
    client: BridgeClient,
    onBack: () -> Unit,
    onOpenCitation: (ChatCitationTarget) -> Unit,
    onOpenWebApp: () -> Unit,
) {
    val connectivity: ConnectivityProvider = koinInject()
    val gateway = remember(client) { BridgeChatGateway(client) }
    val vm: ChatViewModel = viewModel(factory = ChatViewModel.factory(gateway, connectivity))
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val recorder = remember { VoiceRecorder(context) }

    DisposableEffect(Unit) {
        onDispose { recorder.cancel() }
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted && recorder.start()) vm.setRecording(true)
        }

    ChatScreen(
        state = state,
        onBack = onBack,
        onDraftChange = vm::updateDraft,
        onSend = vm::send,
        onCancel = vm::cancelTurn,
        onNewChat = vm::newChat,
        onOpenSession = vm::openSession,
        onRename = vm::renameActive,
        onResolveReadOnly = vm::resolveReadOnly,
        onDismissReadOnly = vm::dismissReadOnly,
        onOpenWebApp = onOpenWebApp,
        onOpenCitation = onOpenCitation,
        onStartRecording = {
            val granted =
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
            if (granted) {
                if (recorder.start()) vm.setRecording(true)
            } else {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        },
        onStopRecording = {
            val audio = recorder.stop()
            vm.setRecording(false)
            audio?.let { vm.transcribeAudio(it.bytes, it.mime) }
        },
    )
}
