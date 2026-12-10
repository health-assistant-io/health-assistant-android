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
) {
    /**
     * Only the `ask_user` card is read-only over the bridge. The server's
     * the bridge guard allows just the `record_only` resolver
     * (`HITL_BRIDGE_READ_ONLY_RESOLVERS`); every other card is a preview and
     * must be approved in the web app.
     */
    val isReadOnly: Boolean get() = taskType == READ_ONLY_TASK_TYPE

    val isProposed: Boolean get() = status == STATUS_PROPOSED

    companion object {
        const val READ_ONLY_TASK_TYPE = "ask_user"
        const val STATUS_PROPOSED = "proposed"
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
)

/** Ordered fold of one streamed turn. Tokens accumulate in arrival order. */
class ChatTurnAccumulator {
    var state: ChatTurnState = ChatTurnState()
        private set

    fun apply(event: ChatStreamEvent): ChatTurnState {
        state =
            when (event) {
                is ChatStreamEvent.Session -> state.copy(sessionId = event.sessionId)
                is ChatStreamEvent.Delta -> state.copy(text = state.text + event.text)
                is ChatStreamEvent.Citation ->
                    if (state.citations.any { it.source == event.source }) {
                        state
                    } else {
                        state.copy(citations = state.citations + ChatCitationWire(source = event.source))
                    }
                is ChatStreamEvent.Task ->
                    state.copy(
                        tasks =
                            state.tasks.filterNot { it.proposalId == event.task.proposalId } +
                                event.task,
                    )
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
}

/**
 * Model output is untrusted. Assistant text is never rendered as HTML and
 * never becomes a clickable span: `<script>`/`<style>` blocks and tags are
 * removed, and Markdown links are flattened to plain text. Only HTTP(S) URLs
 * survive, as inert text; `javascript:`, `intent:`, `file:` and every other
 * scheme are dropped.
 */
object ChatText {
    private val scriptBlock = Regex("(?is)<(script|style)\\b[^>]*>.*?</\\1>")
    private val htmlTag = Regex("(?is)</?[a-z][^>]*>")
    private val markdownImage = Regex("!\\[([^\\]]*)]\\(((?:[^()\\s]|\\([^()]*\\)){0,500})\\)")
    private val markdownLink = Regex("\\[([^\\]]{0,300})]\\(((?:[^()\\s]|\\([^()]*\\)){0,500})\\)")

    fun sanitize(raw: String): String {
        var text = scriptBlock.replace(raw, " ")
        text = htmlTag.replace(text, " ")
        text = markdownImage.replace(text) { it.groupValues[1] }
        text = markdownLink.replace(text) { match ->
            val label = match.groupValues[1]
            val url = match.groupValues[2]
            if (isSafeHttpUrl(url)) "$label ($url)" else label
        }
        return text.replace(Regex("[ \\t]{2,}"), " ").trim()
    }

    fun isSafeHttpUrl(url: String): Boolean {
        val lower = url.trim().lowercase()
        return lower.startsWith("https://") || lower.startsWith("http://")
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
