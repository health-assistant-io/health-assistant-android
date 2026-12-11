package io.healthassistant.android.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.healthassistant.android.R
import io.healthassistant.shared.chat.AskUserCard
import io.healthassistant.shared.chat.ChatCitationTarget
import io.healthassistant.shared.chat.ChatCitationWire
import io.healthassistant.shared.chat.ChatSessionWire
import io.healthassistant.shared.chat.ChatTaskWire
import io.healthassistant.shared.chat.ChatText
import io.healthassistant.shared.chat.citationTarget
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    state: ChatUiState,
    onBack: () -> Unit,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    onNewChat: () -> Unit,
    onOpenSession: (String) -> Unit,
    onRename: (String) -> Unit,
    onResolveReadOnly: (ChatTaskWire, Map<String, JsonElement>) -> Unit,
    onDismissReadOnly: (ChatTaskWire) -> Unit,
    onOpenWebApp: () -> Unit,
    onOpenCitation: (ChatCitationTarget) -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
) {
    var showSessions by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ChatSessionWire?>(null) }
    val listState = rememberLazyListState()
    val lastLength =
        state.messages
            .lastOrNull()
            ?.text
            ?.length ?: 0
    LaunchedEffect(state.messages.size, lastLength) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = state.title?.let { ChatText.sanitize(it) } ?: stringResource(R.string.chat_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = { showSessions = true }) {
                        Icon(Icons.Outlined.History, contentDescription = stringResource(R.string.chat_history))
                    }
                    IconButton(onClick = onNewChat) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.chat_new))
                    }
                },
            )
        },
        bottomBar = {
            Composer(
                draft = state.draft,
                streaming = state.streaming,
                recording = state.recording,
                transcribing = state.transcribing,
                onDraftChange = onDraftChange,
                onSend = onSend,
                onCancel = onCancel,
                onStartRecording = onStartRecording,
                onStopRecording = onStopRecording,
            )
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .imePadding(),
        ) {
            if (state.offline) {
                OfflineBanner()
            }
            state.error?.let { error ->
                ErrorBanner(errorLabel(error))
            }
            if (state.messages.isEmpty() && !state.loadingHistory) {
                EmptyChat()
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding =
                        androidx.compose.foundation.layout
                            .PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(state.messages, key = { it.id }) { message ->
                        MessageBubble(
                            message = message,
                            onResolveReadOnly = onResolveReadOnly,
                            onDismissReadOnly = onDismissReadOnly,
                            onOpenWebApp = onOpenWebApp,
                            onOpenCitation = onOpenCitation,
                        )
                    }
                    if (state.loadingHistory) {
                        item { CircularProgressIndicator(modifier = Modifier.padding(16.dp)) }
                    }
                }
            }
        }
    }

    if (showSessions) {
        ModalBottomSheet(onDismissRequest = { showSessions = false }) {
            SessionSheet(
                sessions = state.sessions,
                activeSessionId = state.activeSessionId,
                onOpen = { session ->
                    showSessions = false
                    onOpenSession(session.id)
                },
                onRename = { session -> renameTarget = session },
                onNew = {
                    showSessions = false
                    onNewChat()
                },
            )
        }
    }

    renameTarget?.let { target ->
        RenameDialog(
            initialTitle = target.title.orEmpty(),
            onDismiss = { renameTarget = null },
            onSave = { title ->
                renameTarget = null
                onRename(title)
            },
        )
    }
}

@Composable
private fun OfflineBanner() {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.errorContainer)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(R.string.chat_offline),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

@Composable
private fun ErrorBanner(message: String) {
    Text(
        text = message,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun EmptyChat() {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.chat_empty_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.chat_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MessageBubble(
    message: ChatMessageUi,
    onResolveReadOnly: (ChatTaskWire, Map<String, JsonElement>) -> Unit,
    onDismissReadOnly: (ChatTaskWire) -> Unit,
    onOpenWebApp: () -> Unit,
    onOpenCitation: (ChatCitationTarget) -> Unit,
) {
    val alignment = if (message.isUser) Alignment.End else Alignment.Start
    val background =
        if (message.isUser) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        }
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = alignment) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth(if (message.isUser) 0.85f else 0.95f)
                    .background(background, RoundedCornerShape(16.dp))
                    .padding(12.dp),
        ) {
            Column {
                Text(
                    text =
                        if (message.isUser) {
                            message.text
                        } else {
                            ChatText.sanitize(message.text)
                        },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (message.truncated) {
                    Text(
                        text = stringResource(R.string.chat_truncated),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (message.citations.isNotEmpty()) {
                    CitationChips(message.citations, onOpenCitation)
                }
            }
        }
        message.tasks.forEach { task ->
            HitlCard(
                task = task,
                onResolve = onResolveReadOnly,
                onDismiss = onDismissReadOnly,
                onOpenWebApp = onOpenWebApp,
            )
        }
        if (message.streaming) {
            CircularProgressIndicator(
                modifier =
                    Modifier
                        .padding(top = 4.dp)
                        .size(14.dp),
                strokeWidth = 2.dp,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CitationChips(
    citations: List<ChatCitationWire>,
    onOpenCitation: (ChatCitationTarget) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        citations.forEach { citation ->
            val target = citationTarget(citation.source)
            val label = ChatText.sanitize(citation.label ?: citation.source)
            if (target != null) {
                AssistChip(
                    onClick = { onOpenCitation(target) },
                    label = {
                        Text(
                            text = label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            } else {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun HitlCard(
    task: ChatTaskWire,
    onResolve: (ChatTaskWire, Map<String, JsonElement>) -> Unit,
    onDismiss: (ChatTaskWire) -> Unit,
    onOpenWebApp: () -> Unit,
) {
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = ChatText.sanitize(task.title ?: task.taskType),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = statusLabel(task.status),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (!task.isProposed) {
                Text(
                    text = resolvedSummary(task),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                return@Column
            }
            if (task.isReadOnly) {
                AskUserForm(task = task, onResolve = onResolve, onDismiss = onDismiss)
            } else {
                Text(
                    text = stringResource(R.string.chat_card_write_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Button(onClick = onOpenWebApp, modifier = Modifier.padding(top = 8.dp)) {
                    Text(stringResource(R.string.chat_card_open_web))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AskUserForm(
    task: ChatTaskWire,
    onResolve: (ChatTaskWire, Map<String, JsonElement>) -> Unit,
    onDismiss: (ChatTaskWire) -> Unit,
) {
    val questions = remember(task.proposalId) { AskUserCard.questions(task.proposedPayload) }
    val answers = remember(task.proposalId) { mutableStateMapOf<String, JsonElement>() }
    val textAnswers = remember(task.proposalId) { mutableStateMapOf<String, String>() }

    if (questions.isEmpty()) {
        Text(
            text = stringResource(R.string.chat_card_no_questions),
            style = MaterialTheme.typography.bodySmall,
        )
        TextButton(onClick = { onDismiss(task) }) { Text(stringResource(R.string.chat_card_dismiss)) }
        return
    }

    questions.forEach { question ->
        Text(
            text = ChatText.sanitize(question.prompt),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 8.dp),
        )
        when {
            question.candidates.isNotEmpty() -> {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    question.candidates.forEach { candidate ->
                        val selected = answers[question.id]?.toString()?.contains(candidate.id) == true
                        AssistChip(
                            onClick = {
                                answers[question.id] =
                                    if (question.kind == "catalog_ref" || question.kind == "instance_ref") {
                                        AskUserCard.candidateAnswer(candidate)
                                    } else {
                                        AskUserCard.choiceAnswer(candidate.id)
                                    }
                            },
                            enabled = !selected,
                            label = { Text(ChatText.sanitize(candidate.name)) },
                        )
                    }
                }
            }
            question.options.isNotEmpty() -> {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    question.options.forEach { option ->
                        val existing = answers[question.id]
                        val selected =
                            existing == JsonPrimitive(option.value) ||
                                (existing as? JsonArray)?.contains(JsonPrimitive(option.value)) == true
                        AssistChip(
                            onClick = {
                                answers[question.id] =
                                    if (question.kind == "multi_choice") {
                                        val current =
                                            (answers[question.id] as? JsonArray)
                                                ?.mapNotNull { (it as? JsonPrimitive)?.content }
                                                .orEmpty()
                                        val next =
                                            if (option.value in current) {
                                                current - option.value
                                            } else {
                                                current + option.value
                                            }
                                        buildJsonArray { next.forEach { add(JsonPrimitive(it)) } }
                                    } else {
                                        AskUserCard.choiceAnswer(option.value)
                                    }
                            },
                            enabled = !selected || question.kind != "multi_choice",
                            label = { Text(ChatText.sanitize(option.label)) },
                        )
                    }
                }
            }
            else -> {
                OutlinedTextField(
                    value = textAnswers[question.id].orEmpty(),
                    onValueChange = { value ->
                        textAnswers[question.id] = value
                        answers[question.id] = AskUserCard.textAnswer(value)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.chat_card_answer_hint)) },
                    maxLines = 4,
                )
            }
        }
    }

    val missingRequired = questions.any { it.required && answers[it.id] == null }
    Row(modifier = Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { onDismiss(task) }) {
            Text(stringResource(R.string.chat_card_dismiss))
        }
        Button(enabled = !missingRequired, onClick = { onResolve(task, answers.toMap()) }) {
            Text(stringResource(R.string.chat_card_submit))
        }
    }
}

@Composable
private fun errorLabel(error: ChatError): String =
    stringResource(
        when (error) {
            ChatError.OFFLINE -> R.string.chat_offline
            ChatError.GUARD -> R.string.chat_error_guard
            ChatError.RATE_LIMIT -> R.string.chat_error_rate_limit
            ChatError.AUTH -> R.string.chat_error_auth
            ChatError.TIMEOUT -> R.string.chat_error_timeout
            ChatError.CONNECTION -> R.string.chat_error_connection
            ChatError.CONFLICT -> R.string.chat_error_conflict
            ChatError.NOT_FOUND -> R.string.chat_error_not_found
            ChatError.GENERIC -> R.string.chat_error_generic
        },
    )

@Composable
private fun statusLabel(status: String): String =
    when (status) {
        "confirmed" -> stringResource(R.string.chat_card_confirmed)
        "dismissed" -> stringResource(R.string.chat_card_dismissed)
        "failed" -> stringResource(R.string.chat_card_failed)
        else -> stringResource(R.string.chat_card_proposed)
    }

@Composable
private fun resolvedSummary(task: ChatTaskWire): String =
    when (task.status) {
        "failed" -> stringResource(R.string.chat_card_failed)
        "confirmed" -> stringResource(R.string.chat_card_confirmed)
        "dismissed" -> stringResource(R.string.chat_card_dismissed)
        else -> stringResource(R.string.chat_card_proposed)
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Composer(
    draft: String,
    streaming: Boolean,
    recording: Boolean,
    transcribing: Boolean,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
) {
    HorizontalDivider()
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            modifier = Modifier.weight(1f),
            placeholder = { Text(stringResource(R.string.chat_input_hint)) },
            maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
        )
        Spacer(Modifier.width(4.dp))
        // Voice input only: photo/file attachments were deliberately removed
        // from the app until a core upload contract exists (W2.5 non-goal).
        if (transcribing) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            IconButton(onClick = if (recording) onStopRecording else onStartRecording) {
                Icon(
                    Icons.Outlined.Mic,
                    contentDescription =
                        stringResource(
                            if (recording) R.string.chat_recording else R.string.chat_voice,
                        ),
                    tint =
                        if (recording) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                )
            }
        }
        if (streaming) {
            FilledIconButton(onClick = onCancel) {
                Icon(Icons.Outlined.Stop, contentDescription = stringResource(R.string.chat_cancel))
            }
        } else {
            FilledIconButton(onClick = onSend, enabled = draft.isNotBlank()) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.chat_send))
            }
        }
    }
}

@Composable
private fun SessionSheet(
    sessions: List<ChatSessionWire>,
    activeSessionId: String?,
    onOpen: (ChatSessionWire) -> Unit,
    onRename: (ChatSessionWire) -> Unit,
    onNew: () -> Unit,
) {
    Column(Modifier.padding(16.dp)) {
        Text(
            stringResource(R.string.chat_sessions_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        TextButton(onClick = onNew) { Text(stringResource(R.string.chat_new)) }
        if (sessions.isEmpty()) {
            Text(
                stringResource(R.string.chat_no_sessions),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        sessions.forEach { session ->
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpen(session) }
                        .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = ChatText.sanitize(session.title ?: session.id),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (session.id == activeSessionId) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (session.id == activeSessionId) {
                    IconButton(onClick = { onRename(session) }) {
                        Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.chat_rename))
                    }
                }
            }
        }
    }
}

@Composable
private fun RenameDialog(
    initialTitle: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var title by remember { mutableStateOf(initialTitle) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_rename)) },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(title) }, enabled = title.isNotBlank()) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
