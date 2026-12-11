package io.healthassistant.shared.chat

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Upper bound for one assistant turn's rendered text. Keeps memory and
 *  per-frame UI work bounded even if the model streams without end. */
const val CHAT_TEXT_MAX_CHARS: Int = 64_000

/** Longest SSE line accepted from the bridge. A single protocol frame never
 *  legitimately exceeds this; anything larger is dropped before parsing. */
const val MAX_SSE_LINE_CHARS: Int = 64 * 1024

/**
 * Local wire DTOs for the bridge `/ai` chat contract. Deliberately local
 * (`@Serializable`, matched against the server response) rather than a
 * generated bridge model that may not be present in the published SDK
 * artifact. The server shapes are `_ai_list_sessions`, `_ai_message_dict` and
 * `card_dict` in the bridge provider.
 */
@Serializable
data class ChatSessionWire(
    val id: String = "",
    val title: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class ChatCitationWire(
    val source: String = "",
    val label: String? = null,
)

@Serializable
data class ChatTaskWire(
    @SerialName("schema_version") val schemaVersion: Int = 0,
    @SerialName("proposal_id") val proposalId: String = "",
    @SerialName("task_type") val taskType: String = "",
    val title: String? = null,
    val status: String = "proposed",
    @SerialName("proposed_payload") val proposedPayload: JsonObject = JsonObject(emptyMap()),
    val context: JsonObject? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val resolved: ChatResolvedWire? = null,
    val resolver: String? = null,
) {
    /**
     * Default-deny: a card is resolvable from the app only when the server
     * names an explicitly allowlisted read-only resolver, or (for servers that
     * do not send a resolver) when its task type is the one read-only card
     * kind. Anything else — including an unknown resolver value — is a
     * preview that must be approved in the web app.
     */
    val isReadOnly: Boolean
        get() {
            val declared = resolver
            return if (declared != null) declared in READ_ONLY_RESOLVERS else taskType in READ_ONLY_TASK_TYPES
        }

    val isProposed: Boolean get() = status == STATUS_PROPOSED

    companion object {
        const val READ_ONLY_TASK_TYPE = "ask_user"
        const val STATUS_PROPOSED = "proposed"

        /** The only resolver the bridge credential may answer for. */
        val READ_ONLY_RESOLVERS = setOf("record_only")

        /** The only task type that is read-only on servers without a resolver. */
        val READ_ONLY_TASK_TYPES = setOf(READ_ONLY_TASK_TYPE)
    }
}

@Serializable
data class ChatResolvedWire(
    @SerialName("confirmed_by") val confirmedBy: String? = null,
    @SerialName("final_payload") val finalPayload: JsonElement? = null,
    val result: JsonElement? = null,
    val error: String? = null,
    val at: String? = null,
)

@Serializable
data class ChatMessageWire(
    val id: String = "",
    val role: String = "assistant",
    val content: JsonElement? = null,
    val tasks: List<ChatTaskWire> = emptyList(),
    val citations: List<ChatCitationWire> = emptyList(),
    @SerialName("created_at") val createdAt: String? = null,
) {
    val text: String
        get() =
            when (val body = content) {
                is JsonObject -> (body["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                is JsonPrimitive -> body.contentOrNull.orEmpty()
                else -> ""
            }
}

@Serializable
internal data class ChatSessionEnvelope(val data: List<ChatSessionWire> = emptyList())

@Serializable
internal data class ChatMessageEnvelope(val data: List<ChatMessageWire> = emptyList())

@Serializable
internal data class ChatRenameResult(
    val id: String = "",
    val title: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

/** The closed family-core + health payload vocabulary the bridge streams. */
enum class ChatStreamName(val wire: String) {
    FLOW_STARTED("flow_started"),
    NODE_STARTED("node_started"),
    NODE_FINISHED("node_finished"),
    DELTA("delta"),
    TOOL_CALL("tool_call"),
    FLOW_FINISHED("flow_finished"),
    FLOW_FAILED("flow_failed"),
    CITATION("citation"),
    TASK("task"),
    INTERRUPT("interrupt"),
    SESSION("session"),
    ;

    companion object {
        fun fromWire(value: String?): ChatStreamName? = entries.firstOrNull { it.wire == value }
    }
}

sealed interface ChatStreamEvent {
    data class Session(val sessionId: String) : ChatStreamEvent

    data class Delta(val text: String) : ChatStreamEvent

    data class Citation(val source: String) : ChatStreamEvent

    data class Task(val task: ChatTaskWire) : ChatStreamEvent

    data object Interrupt : ChatStreamEvent

    data class FlowFinished(val resultRef: String? = null) : ChatStreamEvent

    data class FlowFailed(
        val retryable: Boolean,
        val code: String?,
        val message: String?,
    ) : ChatStreamEvent

    data class Lifecycle(val name: ChatStreamName) : ChatStreamEvent
}

/**
 * Parses the bridge's SSE lines. Comment (`: keep-alive`) and non-data lines
 * are ignored; malformed frames are dropped rather than thrown — model output
 * is untrusted input.
 */
object ChatStream {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseLine(line: String): ChatStreamEvent? {
        if (line.length > MAX_SSE_LINE_CHARS) return null
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith(":")) return null
        if (!trimmed.startsWith("data:")) return null
        val payload = trimmed.removePrefix("data:").trim()
        if (payload.isEmpty()) return null
        val obj = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
        return runCatching { parseObject(obj) }.getOrNull()
    }

    fun parseObject(obj: JsonObject): ChatStreamEvent? {
        val name = ChatStreamName.fromWire(obj["event"]?.jsonPrimitive?.contentOrNull)
        return when (name) {
            ChatStreamName.SESSION -> {
                val sid = obj["session_id"]?.jsonPrimitive?.contentOrNull
                if (sid.isNullOrBlank()) null else ChatStreamEvent.Session(sid)
            }
            ChatStreamName.DELTA -> ChatStreamEvent.Delta(obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
            ChatStreamName.CITATION -> ChatStreamEvent.Citation(obj["source"]?.jsonPrimitive?.contentOrNull.orEmpty())
            ChatStreamName.TASK ->
                obj["task"]
                    ?.let { runCatching { json.decodeFromJsonElement(ChatTaskWire.serializer(), it) }.getOrNull() }
                    ?.let { ChatStreamEvent.Task(it) }
            ChatStreamName.INTERRUPT -> ChatStreamEvent.Interrupt
            ChatStreamName.FLOW_FINISHED ->
                ChatStreamEvent.FlowFinished(obj["result_ref"]?.jsonPrimitive?.contentOrNull)
            ChatStreamName.FLOW_FAILED ->
                ChatStreamEvent.FlowFailed(
                    retryable = obj["retryable"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
                    code = obj["code"]?.jsonPrimitive?.contentOrNull,
                    message = obj["message"]?.jsonPrimitive?.contentOrNull,
                )
            null -> null
            else -> ChatStreamEvent.Lifecycle(name)
        }
    }
}

data class ChatTurnState(
    val sessionId: String? = null,
    val text: String = "",
    val citations: List<ChatCitationWire> = emptyList(),
    val tasks: List<ChatTaskWire> = emptyList(),
    val interrupted: Boolean = false,
    val finished: Boolean = false,
    val failure: ChatStreamEvent.FlowFailed? = null,
    val truncated: Boolean = false,
)

/** Ordered fold of one streamed turn. Tokens accumulate in arrival order,
 *  hard-capped at [CHAT_TEXT_MAX_CHARS] so an endless stream cannot grow
 *  memory or per-frame work without bound. */
class ChatTurnAccumulator {
    var state: ChatTurnState = ChatTurnState()
        private set

    fun apply(event: ChatStreamEvent): ChatTurnState {
        state =
            when (event) {
                is ChatStreamEvent.Session -> state.copy(sessionId = event.sessionId)
                is ChatStreamEvent.Delta -> appendText(event.text)
                is ChatStreamEvent.Citation ->
                    if (state.citations.any { it.source == event.source } || state.citations.size >= MAX_CITATIONS) {
                        state
                    } else {
                        state.copy(citations = state.citations + ChatCitationWire(source = event.source))
                    }
                is ChatStreamEvent.Task ->
                    if (state.tasks.none { it.proposalId == event.task.proposalId } && state.tasks.size >= MAX_TASKS) {
                        state
                    } else {
                        state.copy(
                            tasks =
                                state.tasks.filterNot { it.proposalId == event.task.proposalId } +
                                    event.task,
                        )
                    }
                ChatStreamEvent.Interrupt -> state.copy(interrupted = true)
                is ChatStreamEvent.FlowFinished -> state.copy(finished = true)
                is ChatStreamEvent.FlowFailed -> state.copy(finished = true, failure = event)
                is ChatStreamEvent.Lifecycle -> state
            }
        return state
    }

    fun replaceTask(task: ChatTaskWire): ChatTurnState {
        state = state.copy(tasks = state.tasks.map { if (it.proposalId == task.proposalId) task else it })
        return state
    }

    private fun appendText(delta: String): ChatTurnState {
        if (state.text.length >= CHAT_TEXT_MAX_CHARS) {
            return state.copy(truncated = true)
        }
        val room = CHAT_TEXT_MAX_CHARS - state.text.length
        val appended = if (delta.length <= room) delta else delta.take(room)
        return state.copy(
            text = state.text + appended,
            truncated = state.truncated || appended.length < delta.length,
        )
    }

    companion object {
        private const val MAX_CITATIONS = 50
        private const val MAX_TASKS = 20
    }
}

/**
 * Assistant text is always rendered as plain text — never HTML and never a
 * clickable span. Each transport chunk is sanitized independently: script and
 * style blocks are removed, other tags are stripped, Markdown links are
 * flattened to their label, only `https` destinations survive (as inert
 * text), and bare unsafe URI schemes (`javascript:`, `data:`, …) are
 * replaced. A markup construct split across two transport chunks can surface
 * as literal text, which stays inert because rendering adds no markup or
 * spans.
 */
object ChatText {
    private val htmlTag = Regex("(?is)</?[a-z][^<>]{0,200}>")
    private val markdownImage = Regex("!\\[([^\\]]*)]\\(((?:[^()\\s]|\\([^()]*\\)){0,500})\\)")
    private val markdownLink = Regex("\\[([^\\]]{0,300})]\\(((?:[^()\\s]|\\([^()]*\\)){0,500})\\)")
    private val unsafeScheme = Regex("(?i)\\b(javascript|data|vbscript|file|intent|about|chrome|content):(\\S)")
    private val runsOfSpaces = Regex("[ \\t]{2,}")

    fun sanitize(raw: String): String = sanitizeChunk(raw.take(CHAT_TEXT_MAX_CHARS)).trim()

    fun sanitizeChunk(raw: String): String {
        var text = stripScriptBlocks(raw)
        text = htmlTag.replace(text, " ")
        text = markdownImage.replace(text) { it.groupValues[1] }
        text = markdownLink.replace(text) { match ->
            val label = match.groupValues[1]
            val url = match.groupValues[2]
            if (isSafeLinkUrl(url)) "$label ($url)" else label
        }
        text = unsafeScheme.replace(text) { match -> "blocked:${match.groupValues[2]}" }
        return runsOfSpaces.replace(text, " ")
    }

    fun isSafeLinkUrl(url: String): Boolean = url.trim().lowercase().startsWith("https://")

    private fun stripScriptBlocks(input: String): String {
        val lower = input.lowercase()
        val output = StringBuilder(input.length)
        var cursor = 0
        while (cursor < input.length) {
            val script = lower.indexOf("<script", cursor)
            val style = lower.indexOf("<style", cursor)
            val open =
                when {
                    script < 0 -> style
                    style < 0 -> script
                    else -> minOf(script, style)
                }
            if (open < 0) {
                output.append(input, cursor, input.length)
                break
            }
            output.append(input, cursor, open)
            val closing = if (lower.startsWith("<script", open)) "</script" else "</style"
            val close = lower.indexOf(closing, open)
            if (close < 0) break
            val end = input.indexOf('>', close)
            cursor = if (end < 0) input.length else end + 1
        }
        return output.toString()
    }
}

/**
 * Append-only sanitized transcript for one streamed turn. Each transport
 * chunk is cleaned once, so the per-delta cost depends on the chunk, not on
 * the total answer. [snapshot] is O(n) and callers should publish it at a
 * throttled cadence (first chunk, every [SNAPSHOT_EVERY_CHARS], and at the
 * end), never on every token.
 */
class ChatTextStream {
    private val output = StringBuilder()
    private var charsSinceSnapshot = 0

    var truncated: Boolean = false
        private set

    /** Increments whenever the rendered text changes, so callers can gate
     *  expensive snapshots without comparing the buffer. */
    var revision: Int = 0
        private set

    fun append(delta: String): Boolean {
        if (truncated && output.length >= CHAT_TEXT_MAX_CHARS) return false
        val chunk = if (delta.length > CHAT_TEXT_MAX_CHARS) delta.take(CHAT_TEXT_MAX_CHARS) else delta
        val wasTruncated = truncated
        val cleaned = ChatText.sanitizeChunk(chunk)
        if (chunk.length < delta.length) truncated = true
        val room = CHAT_TEXT_MAX_CHARS - output.length
        if (cleaned.length > room) {
            output.append(cleaned, 0, room.coerceAtLeast(0))
            truncated = true
        } else {
            output.append(cleaned)
        }
        if (cleaned.isNotEmpty() || wasTruncated != truncated) revision++
        charsSinceSnapshot += cleaned.length
        val firstChunk = output.length == cleaned.length
        if (truncated || firstChunk || charsSinceSnapshot >= SNAPSHOT_EVERY_CHARS) {
            charsSinceSnapshot = 0
            return true
        }
        return false
    }

    fun snapshot(): String = output.toString()

    companion object {
        const val SNAPSHOT_EVERY_CHARS = 256
    }
}

/**
 * Decides whether a rendered chat bubble actually changed. Streaming emits a
 * flood of lifecycle frames that do not alter the card text, citations or
 * task list; each of those must not trigger a full transcript snapshot.
 */
class ChatRenderGate {
    private var textRevision: Int = -1
    private var citations: List<ChatCitationWire>? = null
    private var tasks: List<ChatTaskWire>? = null
    private var interrupted: Boolean = false
    private var finished: Boolean = false
    private var truncated: Boolean = false

    fun shouldRender(
        turn: ChatTurnState,
        textRevision: Int,
        truncated: Boolean,
    ): Boolean {
        val changed =
            textRevision != this.textRevision ||
                turn.citations != citations ||
                turn.tasks != tasks ||
                turn.interrupted != interrupted ||
                turn.finished != finished ||
                truncated != this.truncated
        if (!changed) return false
        this.textRevision = textRevision
        citations = turn.citations
        tasks = turn.tasks
        interrupted = turn.interrupted
        finished = turn.finished
        this.truncated = truncated
        return true
    }
}

/** A native destination a citation chip may open. Unknown sources never
 *  navigate; they stay inert text. */
enum class ChatCitationTarget { MEDICATIONS, BIOMARKERS, RECORDS, INBOX }

fun citationTarget(source: String): ChatCitationTarget? {
    val name = source.lowercase()
    return when {
        "medication" in name || "dose" in name -> ChatCitationTarget.MEDICATIONS
        "biomarker" in name || "observation" in name -> ChatCitationTarget.BIOMARKERS
        "examination" in name || "document" in name || "clinical_event" in name || "record" in name ->
            ChatCitationTarget.RECORDS
        "notification" in name || "inbox" in name -> ChatCitationTarget.INBOX
        else -> null
    }
}

/** Lenient `ask_user` question projection. Unknown fields/kinds are dropped
 *  rather than crashing a card. */
object AskUserCard {
    data class Option(val value: String, val label: String, val detail: String? = null)

    data class Candidate(val id: String, val name: String, val type: String? = null, val detail: String? = null)

    data class Question(
        val id: String,
        val prompt: String,
        val kind: String,
        val required: Boolean,
        val options: List<Option>,
        val candidates: List<Candidate>,
    )

    fun questions(payload: JsonObject): List<Question> {
        val raw = payload["questions"] as? JsonArray ?: return emptyList()
        return raw.mapNotNull { element -> runCatching { parseQuestion(element) }.getOrNull() }
    }

    private fun parseQuestion(element: JsonElement): Question? {
        val obj = element as? JsonObject ?: return null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val prompt = obj["prompt"]?.jsonPrimitive?.contentOrNull ?: return null
        return Question(
            id = id,
            prompt = prompt,
            kind = obj["kind"]?.jsonPrimitive?.contentOrNull ?: "freetext",
            required = obj["required"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
            options =
                (obj["options"] as? JsonArray).orEmpty().mapNotNull { option ->
                    val row = option as? JsonObject ?: return@mapNotNull null
                    val value = row["value"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    Option(
                        value = value,
                        label = row["label"]?.jsonPrimitive?.contentOrNull ?: value,
                        detail = row["detail"]?.jsonPrimitive?.contentOrNull,
                    )
                },
            candidates =
                (obj["candidates"] as? JsonArray).orEmpty().mapNotNull { candidate ->
                    val row = candidate as? JsonObject ?: return@mapNotNull null
                    val id = row["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    Candidate(
                        id = id,
                        name = row["name"]?.jsonPrimitive?.contentOrNull ?: id,
                        type = row["type"]?.jsonPrimitive?.contentOrNull,
                        detail = row["detail"]?.jsonPrimitive?.contentOrNull,
                    )
                },
        )
    }

    fun answersPayload(answers: Map<String, JsonElement>): JsonObject =
        JsonObject(mapOf("answers" to JsonObject(answers.filterValues { it !is JsonNull })))

    fun textAnswer(value: String): JsonElement = JsonPrimitive(value)

    fun choiceAnswer(value: String): JsonElement = JsonPrimitive(value)

    fun multiAnswer(values: List<String>): JsonElement = JsonArray(values.map { JsonPrimitive(it) })

    fun candidateAnswer(candidate: Candidate): JsonElement =
        JsonObject(
            buildMap {
                put("id", JsonPrimitive(candidate.id))
                put("name", JsonPrimitive(candidate.name))
                candidate.type?.let { put("type", JsonPrimitive(it)) }
                candidate.detail?.let { put("detail", JsonPrimitive(it)) }
            },
        )

    fun candidatesAnswer(candidates: List<Candidate>): JsonElement =
        JsonArray(candidates.map { candidateAnswer(it) })
}
