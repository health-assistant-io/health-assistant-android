package io.healthassistant.android.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.healthassistant.bridge.BridgeException
import io.healthassistant.shared.chat.AskUserCard
import io.healthassistant.shared.chat.CHAT_TEXT_MAX_CHARS
import io.healthassistant.shared.chat.ChatCitationWire
import io.healthassistant.shared.chat.ChatGateway
import io.healthassistant.shared.chat.ChatMessageWire
import io.healthassistant.shared.chat.ChatRenderGate
import io.healthassistant.shared.chat.ChatSessionWire
import io.healthassistant.shared.chat.ChatStream
import io.healthassistant.shared.chat.ChatStreamEvent
import io.healthassistant.shared.chat.ChatTaskWire
import io.healthassistant.shared.chat.ChatText
import io.healthassistant.shared.chat.ChatTextStream
import io.healthassistant.shared.chat.ChatTurnAccumulator
import io.healthassistant.shared.chat.ChatTurnState
import io.healthassistant.shared.data.repository.ConnectivityProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement

data class ChatMessageUi(
    val id: String,
    val role: String,
    val text: String,
    val citations: List<ChatCitationWire> = emptyList(),
    val tasks: List<ChatTaskWire> = emptyList(),
    val streaming: Boolean = false,
    val truncated: Boolean = false,
) {
    val isUser: Boolean get() = role == "user"
}

/** Stable local error classes. Server prose is never carried into the UI. */
enum class ChatError {
    OFFLINE,
    GUARD,
    RATE_LIMIT,
    AUTH,
    TIMEOUT,
    CONNECTION,
    CONFLICT,
    NOT_FOUND,
    GENERIC,
}

data class ChatUiState(
    val sessions: List<ChatSessionWire> = emptyList(),
    val activeSessionId: String? = null,
    val title: String? = null,
    val messages: List<ChatMessageUi> = emptyList(),
    val draft: String = "",
    val streaming: Boolean = false,
    val offline: Boolean = false,
    val error: ChatError? = null,
    val loadingHistory: Boolean = false,
    val recording: Boolean = false,
    val transcribing: Boolean = false,
    val writingAnswer: Boolean = false,
)

/**
 * Native AI chat. It renders only read-only `ask_user` cards as resolvable;
 * every write card is a preview whose action is the web hand-off. Assistant
 * text is sanitized chunk-by-chunk on the collecting coroutine, capped at
 * [CHAT_TEXT_MAX_CHARS], and no model-supplied URL is ever launched.
 */
class ChatViewModel(
    private val gateway: ChatGateway,
    private val connectivity: ConnectivityProvider,
    private val parseDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    /** Snapshot publications; exposed for the bounded-render test. */
    internal var renderedSnapshots: Int = 0
        private set

    private var turnJob: Job? = null
    private var localId = 0

    init {
        refreshSessions()
    }

    fun updateDraft(value: String) {
        _state.update { it.copy(draft = value) }
    }

    fun setRecording(recording: Boolean) {
        _state.update { it.copy(recording = recording) }
    }

    fun refreshSessions() {
        viewModelScope.launch {
            runCatching { gateway.listSessions() }
                .onSuccess { sessions -> _state.update { it.copy(sessions = sessions) } }
        }
    }

    fun newChat() {
        turnJob?.cancel()
        turnJob = null
        _state.update {
            it.copy(
                activeSessionId = null,
                title = null,
                messages = emptyList(),
                draft = "",
                error = null,
                streaming = false,
                offline = !connectivity.isOnline(),
            )
        }
    }

    fun openSession(sessionId: String) {
        if (turnJob?.isActive == true || sessionId == _state.value.activeSessionId) return
        _state.update { it.copy(loadingHistory = true, offline = !connectivity.isOnline(), error = null) }
        viewModelScope.launch {
            runCatching { gateway.listMessages(sessionId) }
                .onSuccess { rows ->
                    _state.update {
                        it.copy(
                            activeSessionId = sessionId,
                            title = it.sessions.firstOrNull { session -> session.id == sessionId }?.title,
                            messages = rows.map { row -> row.toUi() },
                            loadingHistory = false,
                            error = null,
                        )
                    }
                }.onFailure { error ->
                    _state.update { it.copy(loadingHistory = false, error = error.toChatError()) }
                }
        }
    }

    fun renameActive(title: String) {
        val sessionId = _state.value.activeSessionId ?: return
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            runCatching { gateway.renameSession(sessionId, trimmed) }
                .onSuccess { renamed ->
                    _state.update {
                        it.copy(
                            title = renamed.title,
                            sessions =
                                it.sessions.map { session ->
                                    if (session.id == renamed.id) session.copy(title = renamed.title) else session
                                },
                        )
                    }
                }.onFailure { error -> _state.update { it.copy(error = error.toChatError()) } }
        }
    }

    fun send() {
        val text = _state.value.draft.trim()
        if (text.isEmpty() || _state.value.streaming) return
        if (!connectivity.isOnline()) {
            _state.update { it.copy(offline = true, error = null) }
            return
        }
        val assistantId = nextLocalId()
        _state.update {
            it.copy(
                draft = "",
                offline = false,
                error = null,
                streaming = true,
                messages = it.messages + ChatMessageUi(nextLocalId(), "user", text) + ChatMessageUi(assistantId, "assistant", ""),
            )
        }
        startTurn(gateway.streamChat(text, _state.value.activeSessionId), assistantId)
    }

    fun cancelTurn() {
        turnJob?.cancel()
        turnJob = null
        _state.update { it.copy(streaming = false) }
    }

    /**
     * Record a read-only card's answer. This is the only HITL resolution path:
     * a write card returns immediately and is never sent over the bridge (the
     * server refuses it with a typed authorization error). The read-only test
     * is an explicit allowlist, so an unknown card is a preview by default.
     */
    fun resolveReadOnly(
        task: ChatTaskWire,
        answers: Map<String, JsonElement>,
    ) {
        if (!task.isReadOnly || !task.isProposed || _state.value.writingAnswer) return
        val sessionId = _state.value.activeSessionId ?: return
        _state.update { it.copy(writingAnswer = true, error = null) }
        viewModelScope.launch {
            runCatching {
                gateway.resolveTask(
                    sessionId = sessionId,
                    proposalId = task.proposalId,
                    status = "confirmed",
                    finalPayload = AskUserCard.answersPayload(answers),
                )
            }.onSuccess {
                markTask(task.proposalId, "confirmed")
                _state.update { it.copy(writingAnswer = false) }
                resumeAfterHitl(sessionId)
            }.onFailure { error ->
                _state.update { it.copy(writingAnswer = false, error = error.toChatError()) }
            }
        }
    }

    fun dismissReadOnly(task: ChatTaskWire) {
        if (!task.isReadOnly || !task.isProposed) return
        val sessionId = _state.value.activeSessionId ?: return
        viewModelScope.launch {
            runCatching { gateway.resolveTask(sessionId, task.proposalId, "dismissed") }
                .onSuccess {
                    markTask(task.proposalId, "dismissed")
                    resumeAfterHitl(sessionId)
                }.onFailure { error -> _state.update { it.copy(error = error.toChatError()) } }
        }
    }

    fun transcribeAudio(
        audio: ByteArray,
        mime: String,
    ) {
        if (_state.value.transcribing) return
        if (!connectivity.isOnline()) {
            _state.update { it.copy(offline = true) }
            return
        }
        _state.update { it.copy(transcribing = true, error = null) }
        viewModelScope.launch {
            runCatching { gateway.transcribe(audio, mime) }
                .onSuccess { text ->
                    _state.update {
                        it.copy(
                            transcribing = false,
                            draft = if (text.isBlank()) it.draft else text.trim(),
                        )
                    }
                }.onFailure { error ->
                    _state.update { it.copy(transcribing = false, error = error.toChatError()) }
                }
        }
    }

    private fun resumeAfterHitl(sessionId: String) {
        val assistantId = nextLocalId()
        _state.update {
            it.copy(
                streaming = true,
                messages = it.messages + ChatMessageUi(assistantId, "assistant", ""),
            )
        }
        startTurn(gateway.resume(sessionId), assistantId)
    }

    private fun startTurn(
        lines: Flow<String>,
        assistantId: String,
    ) {
        val job =
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                val accumulator = ChatTurnAccumulator()
                val textStream = ChatTextStream()
                val renderGate = ChatRenderGate()
                try {
                    withContext(parseDispatcher) {
                        lines.collect { line ->
                            val event = ChatStream.parseLine(line) ?: return@collect
                            when (event) {
                                is ChatStreamEvent.Delta -> {
                                    if (textStream.append(event.text) &&
                                        renderGate.shouldRender(accumulator.state, textStream.revision, textStream.truncated)
                                    ) {
                                        renderTurn(accumulator.state, assistantId, textStream)
                                    }
                                }
                                else -> {
                                    accumulator.apply(event)
                                    if (renderGate.shouldRender(accumulator.state, textStream.revision, textStream.truncated)) {
                                        renderTurn(accumulator.state, assistantId, textStream)
                                    }
                                }
                            }
                            if (event is ChatStreamEvent.Session) {
                                _state.update { it.copy(activeSessionId = event.sessionId) }
                            }
                            if (event is ChatStreamEvent.FlowFailed) {
                                _state.update { it.copy(error = event.code.toChatError()) }
                            }
                            if (event is ChatStreamEvent.FlowFinished) refreshSessions()
                        }
                    }
                } catch (cancelled: CancellationException) {
                    renderTurn(accumulator.state, assistantId, textStream)
                    throw cancelled
                } catch (error: Exception) {
                    _state.update {
                        it.copy(
                            offline = !connectivity.isOnline(),
                            error = error.toChatError(),
                        )
                    }
                } finally {
                    val stillOurs = turnJob === coroutineContext[Job]
                    _state.update { current ->
                        current.copy(
                            streaming = if (stillOurs) false else current.streaming,
                            messages =
                                current.messages.map { message ->
                                    if (message.id == assistantId) {
                                        message.copy(
                                            text = textStream.snapshot(),
                                            truncated = textStream.truncated,
                                            streaming = false,
                                        )
                                    } else {
                                        message
                                    }
                                },
                        )
                    }
                }
            }
        turnJob = job
        job.start()
    }

    private fun renderTurn(
        turn: ChatTurnState,
        assistantId: String,
        textStream: ChatTextStream,
    ) {
        renderedSnapshots++
        val text = textStream.snapshot()
        _state.update { current ->
            current.copy(
                messages =
                    current.messages.map { message ->
                        if (message.id != assistantId) {
                            message
                        } else {
                            message.copy(
                                text = text,
                                citations = turn.citations,
                                tasks = turn.tasks,
                                streaming = !turn.finished,
                                truncated = textStream.truncated,
                            )
                        }
                    },
            )
        }
    }

    private fun markTask(
        proposalId: String,
        status: String,
    ) {
        _state.update { current ->
            current.copy(
                messages =
                    current.messages.map { message ->
                        message.copy(
                            tasks =
                                message.tasks.map { task ->
                                    if (task.proposalId == proposalId) task.copy(status = status) else task
                                },
                        )
                    },
            )
        }
    }

    private fun ChatMessageWire.toUi(): ChatMessageUi {
        val raw = text
        return ChatMessageUi(
            id = id.ifBlank { nextLocalId() },
            role = role,
            text = ChatText.sanitize(raw),
            citations = citations,
            tasks = tasks,
            truncated = raw.length > CHAT_TEXT_MAX_CHARS,
        )
    }

    private fun nextLocalId(): String = "local-${localId++}"

    private fun String?.toChatError(): ChatError =
        when (this) {
            "guard" -> ChatError.GUARD
            "rate_limit" -> ChatError.RATE_LIMIT
            "auth" -> ChatError.AUTH
            "timeout" -> ChatError.TIMEOUT
            "connection" -> ChatError.CONNECTION
            else -> ChatError.GENERIC
        }

    private fun Throwable.toChatError(): ChatError =
        when {
            !connectivity.isOnline() -> ChatError.OFFLINE
            this is BridgeException && code == "hitl_conflict" -> ChatError.CONFLICT
            this is BridgeException && code == "turn_conflict" -> ChatError.CONFLICT
            this is BridgeException && statusCode == 401 -> ChatError.AUTH
            this is BridgeException && statusCode == 404 -> ChatError.NOT_FOUND
            else -> ChatError.GENERIC
        }

    companion object {
        fun factory(
            gateway: ChatGateway,
            connectivity: ConnectivityProvider,
        ) = viewModelFactory {
            initializer { ChatViewModel(gateway, connectivity) }
        }
    }
}
