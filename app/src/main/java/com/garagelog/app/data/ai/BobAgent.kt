package com.garagelog.app.data.ai

import android.content.Context
import androidx.core.content.edit
import com.garagelog.app.BuildConfig
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** What one turn produced. */
data class BobTurn(
    val text: String,
    val sources: List<ClaudeSource>,
    /** JSON input of each custom tool Bob called, by tool name. */
    val toolInputs: Map<String, String>,
    /** The session hit its spend cap; [text] may be partial, and the thread starts fresh next time. */
    val budgetReached: Boolean,
)

/**
 * Bob as a server-hosted Managed Agent: one agent session per conversation thread, so follow-ups
 * continue where they left off and the instructions are cached instead of resent.
 *
 * Every session mounts two memory stores — Bob's own notes (read-write) and [GarageMirror]'s copy
 * of the app's records (read-only) — and carries a hard spend cap. A thread whose session hits the
 * cap is simply started fresh on the next question; Bob's notes carry anything worth keeping.
 */
class BobAgent(
    context: Context,
    private val api: ManagedAgentsApi,
    private val runHolder: AiRunHolder,
) {
    /** Thread key → session id. Local-only, like the AI tables: a lost mapping just starts fresh. */
    private val sessions = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Through the garage server the app sends placeholders, which the server swaps for the real
     * agent, environment and this garage's own stores (functions/index.js). Only a debug build on
     * its own key needs the real ids, from managed-agents/ids.env.
     */
    private val ids: BobIds
        get() = if (api.usesOwnKey()) BobIds(AGENT_ID, ENVIRONMENT_ID, NOTES_STORE_ID, DEBUG_DATA_STORE_ID) else GARAGE_IDS

    val isConfigured: Boolean
        get() = with(ids) { listOf(agent, environment, notes, data).all { it.isNotBlank() } }

    /** The records store the app mirrors into (GarageMirror). */
    val dataStoreId: String get() = ids.data

    fun sessionFor(threadKey: String): String? = sessions.getString(threadKey, null)

    fun adoptSession(threadKey: String, sessionId: String) = sessions.edit { putString(threadKey, sessionId) }

    fun forget(threadKey: String) = sessions.edit { remove(threadKey) }

    fun forgetAll() = sessions.edit { clear() }

    /**
     * Runs one turn in [threadKey]'s session, creating it if there isn't a usable one. [opening] is
     * the message for a brand-new session (it must stand on its own); [followUp] is what to send to
     * a session that's still going. [threadKey] null means a one-off session nobody continues.
     *
     * [onCustomTool] answers a custom tool call; its return value is sent back as the result.
     */
    suspend fun runTurn(
        runKey: String,
        threadKey: String?,
        title: String,
        opening: () -> String,
        followUp: String,
        onCustomTool: (name: String, inputJson: String) -> String = { _, _ -> "Received." },
        model: BobModel? = null,
    ): BobTurn {
        if (!isConfigured) {
            throw ClaudeException(ClaudeErrorKind.Other, "$ASSISTANT_NAME isn't set up on this build. Run managed-agents/setup.sh, then rebuild.")
        }
        val existing = threadKey?.let { sessionFor(it) }?.takeIf { usable(it) }
        if (existing != null) {
            try {
                return finishTurn(threadKey, existing, runKey, followUp, onCustomTool)
            } catch (e: ClaudeException) {
                // A session paused at its cap (the app died before forgetting it) or otherwise
                // refusing new messages: start the thread fresh rather than failing the question.
                // Not when the account is out of credit, though: a new session would fail the
                // same way, and the thread would lose its history for nothing.
                if (e.status != 400 || e.kind == ClaudeErrorKind.Billing) throw e
                forget(threadKey)
            }
        }
        val sessionId = createSession(title, model).also { id -> threadKey?.let { adoptSession(it, id) } }
        return finishTurn(threadKey, sessionId, runKey, opening(), onCustomTool)
    }

    private suspend fun finishTurn(
        threadKey: String?,
        sessionId: String,
        runKey: String,
        message: String,
        onCustomTool: (String, String) -> String,
    ): BobTurn {
        val turn = try {
            stream(runKey, sessionId, message, onCustomTool)
        } catch (e: CancellationException) {
            // The worker was stopped; don't leave the agent working (and billing) for nobody.
            withContext(NonCancellable) { runCatching { api.sendEvents(sessionId, listOf(event("user.interrupt"))) } }
            throw e
        }
        if (turn.budgetReached && threadKey != null) forget(threadKey)
        return turn
    }

    /** A session the next message can go to: not ended, and not paused at its spend cap. */
    private suspend fun usable(sessionId: String): Boolean = try {
        val session = api.retrieveSession(sessionId)
        session.string("status") != "terminated" && session.string("archived_at") == null
    } catch (e: ClaudeException) {
        if (e.status == 404) false else throw e
    }

    /**
     * [model] runs this one session on a different model than the agent's own, without a new
     * agent version. An override replaces the agent's whole model object, so it carries its own
     * effort level too.
     */
    private suspend fun createSession(title: String, model: BobModel?): String {
        val body = buildJsonObject {
            if (model == null) {
                put("agent", ids.agent)
            } else {
                putJsonObject("agent") {
                    put("type", "agent_with_overrides")
                    put("id", ids.agent)
                    putJsonObject("model") {
                        put("id", model.id)
                        put("effort", model.effort)
                    }
                }
            }
            put("environment_id", ids.environment)
            put("title", title.take(200))
            put(
                "resources",
                buildJsonArray {
                    add(memoryStore(ids.notes, "read_write"))
                    add(memoryStore(ids.data, "read_only"))
                },
            )
            putJsonObject("budget") {
                put("type", "limit")
                putJsonObject("max_list_cost") {
                    put("amount", SESSION_BUDGET_CENTS)
                    put("currency", "USD")
                }
            }
        }
        return api.createSession(body).string("id")
            ?: throw ClaudeException(ClaudeErrorKind.Other, "Couldn't start a session with $ASSISTANT_NAME.")
    }

    private fun memoryStore(id: String, access: String) = buildJsonObject {
        put("type", "memory_store")
        put("memory_store_id", id)
        put("access", access)
    }

    /**
     * Sends [message] and follows the stream until the turn ends. The stream is opened first —
     * it doesn't replay — and if it drops mid-turn, it's reopened and the gap filled from the
     * event list, deduplicated by event id.
     */
    private suspend fun stream(
        runKey: String,
        sessionId: String,
        message: String,
        onCustomTool: (String, String) -> String,
    ): BobTurn {
        // Callers include the schedule sheet, which runs on the main dispatcher; every read and
        // close below is network I/O.
        return withContext(Dispatchers.IO) { streamOnIo(runKey, sessionId, message, onCustomTool) }
    }

    private suspend fun streamOnIo(
        runKey: String,
        sessionId: String,
        message: String,
        onCustomTool: (String, String) -> String,
    ): BobTurn {
        val state = TurnState()
        runHolder.start(runKey)
        var stream = api.openStream(sessionId)
        // A blocked read doesn't notice cancellation; closing the stream unblocks it at once
        // instead of after the next heartbeat or the read timeout.
        val closeOnCancel = kotlin.coroutines.coroutineContext.job.invokeOnCompletion { stream.close() }
        try {
            val sent = api.sendEvents(sessionId, listOf(userMessage(message)))
            state.messageId = sent.firstOrNull()?.string("id")
            var reconnects = 0
            while (!state.done) {
                coroutineContextEnsureActive()
                val event = try {
                    withContext(Dispatchers.IO) { stream.next() }
                } catch (e: IOException) {
                    coroutineContextEnsureActive()
                    if (reconnects++ >= MAX_RECONNECTS) throw ManagedAgentsApi.networkFailure(e)
                    stream.close()
                    delay(1_000L * reconnects)
                    stream = api.openStream(sessionId)
                    // Anything emitted while disconnected, in order, from our message onwards.
                    api.listEvents(sessionId)
                        .dropWhile { state.messageId != null && it.string("id") != state.messageId }
                        .forEach { handle(it, state, runKey, sessionId, onCustomTool) }
                    continue
                }
                if (event == null) {
                    // Server closed the stream without an end-of-turn; reopen as for a drop.
                    if (reconnects++ >= MAX_RECONNECTS) {
                        throw ClaudeException(ClaudeErrorKind.Network, "Lost the connection to $ASSISTANT_NAME.")
                    }
                    stream.close()
                    stream = api.openStream(sessionId)
                    api.listEvents(sessionId)
                        .dropWhile { state.messageId != null && it.string("id") != state.messageId }
                        .forEach { handle(it, state, runKey, sessionId, onCustomTool) }
                    continue
                }
                handle(event, state, runKey, sessionId, onCustomTool)
            }
        } finally {
            closeOnCancel.dispose()
            stream.close()
        }

        state.closeSegment()
        val text = state.best
        state.failure?.let { failure -> if (text.isEmpty() && state.toolInputs.isEmpty()) throw failure }
        if (text.isEmpty() && state.toolInputs.isEmpty() && !state.budgetReached) {
            throw ClaudeException(ClaudeErrorKind.Other, "$ASSISTANT_NAME didn't answer. Try again.")
        }
        runHolder.finish(runKey)
        return BobTurn(text, state.sources.values.toList(), state.toolInputs, state.budgetReached)
    }

    private class TurnState {
        var messageId: String? = null
        /** Our message has been picked up; idle events before that belong to an earlier turn. */
        var started = false
        var done = false
        var budgetReached = false
        var failure: ClaudeException? = null
        val seen = HashSet<String>()
        /**
         * Text between tool calls, one stretch at a time. The answer is the longest stretch: that
         * drops "let me check" narration before research and a "noted that" line after a notes
         * update, either of which the last-stretch rule picked up instead of the answer.
         */
        val segment = StringBuilder()
        var best = ""

        fun closeSegment() {
            val text = segment.toString().trim()
            if (text.length > best.length) best = text
            segment.clear()
        }
        val sources = LinkedHashMap<String, ClaudeSource>()
        val toolInputs = HashMap<String, String>()
        /** Tool-use event id → tool name, to recognise which results are web search results. */
        val toolNames = HashMap<String, String>()
    }

    private suspend fun handle(
        event: JsonObject,
        state: TurnState,
        runKey: String,
        sessionId: String,
        onCustomTool: (String, String) -> String,
    ) {
        val type = event.string("type") ?: return
        // Live previews carry no id of their own and are never replayed, so they skip dedupe.
        when (type) {
            "event_start" -> return
            "event_delta" -> {
                val text = event.obj("delta")?.obj("content")?.takeIf { it.string("type") == "text" }?.string("text")
                if (text != null) runHolder.appendDelta(runKey, text)
                return
            }
        }
        val id = event.string("id")
        if (id != null && !state.seen.add(id)) return

        when (type) {
            "user.message" -> if (id == state.messageId || state.messageId == null) state.started = true
            "session.status_running" -> state.started = true
            "agent.message" -> {
                state.started = true
                event["content"]?.textBlocks()?.forEach { state.segment.append(it) }
            }
            "agent.tool_use" -> {
                val name = event.string("name").orEmpty()
                id?.let { state.toolNames[it] = name }
                state.closeSegment()
                // Clear the live preview of narration, but not of an answer already written: a
                // notes update after the answer would otherwise blank it on screen.
                if (state.best.length < SUBSTANTIAL_ANSWER) runHolder.start(runKey)
                if (name == "web_search" || name == "web_fetch") runHolder.markSearching(runKey) else runHolder.markReading(runKey)
            }
            "agent.tool_result" -> {
                val toolName = event.string("tool_use_id")?.let { state.toolNames[it] }
                if (toolName == null || toolName == "web_search") collectSources(event, state)
            }
            "agent.custom_tool_use" -> {
                val name = event.string("name").orEmpty()
                val input = event["input"]?.toString() ?: "{}"
                state.toolInputs[name] = input
                state.closeSegment()
                runHolder.markWriting(runKey)
                val result = onCustomTool(name, input)
                api.sendEvents(
                    sessionId,
                    listOf(
                        buildJsonObject {
                            put("type", "user.custom_tool_result")
                            put("custom_tool_use_id", id.orEmpty())
                            put("content", JsonArray(listOf(textBlock(result))))
                        },
                    ),
                )
            }
            "session.error" -> {
                // Running out of credit mid-answer arrives here rather than as an HTTP error.
                val error = event.obj("error")
                val message = error?.string("message") ?: "Something went wrong."
                state.failure = ClaudeException(ClaudeException.kindFor(null, error?.string("type"), message), message)
            }
            "session.status_idle" -> {
                if (!state.started) return
                when (event.obj("stop_reason")?.string("type")) {
                    "requires_action" -> Unit
                    "budget_reached" -> {
                        state.budgetReached = true
                        state.done = true
                    }
                    "end_turn" -> state.done = true
                    else -> {
                        if (state.failure == null) state.failure = ClaudeException(ClaudeErrorKind.Other, "$ASSISTANT_NAME stopped before finishing.")
                        state.done = true
                    }
                }
            }
            "session.status_terminated" -> state.done = true
        }
    }

    /** Web search results arrive as `search_result` items carrying the page's url and title. */
    private fun collectSources(event: JsonObject, state: TurnState) {
        val items = event["content"] as? JsonArray ?: return
        items.forEach { item ->
            val obj = item as? JsonObject ?: return@forEach
            if (obj.string("type") != "search_result") return@forEach
            val url = obj.string("source") ?: return@forEach
            state.sources.putIfAbsent(url, ClaudeSource(title = obj.string("title")?.takeIf { it.isNotBlank() } ?: url, url = url))
        }
    }

    private suspend fun coroutineContextEnsureActive() = kotlin.coroutines.coroutineContext.ensureActive()

    private fun userMessage(text: String) = buildJsonObject {
        put("type", "user.message")
        put("content", JsonArray(listOf(textBlock(text))))
    }

    private fun event(type: String) = buildJsonObject { put("type", type) }

    private fun textBlock(text: String) = buildJsonObject {
        put("type", "text")
        put("text", JsonPrimitive(text))
    }

    companion object {
        private const val PREFS_NAME = "garage_log_bob_sessions"
        private const val MAX_RECONNECTS = 3
        private const val SUBSTANTIAL_ANSWER = 300

        /** $1 per session, in cents as the API wants it — Ethan's number. */
        private const val SESSION_BUDGET_CENTS = "100"

        private val AGENT_ID = BuildConfig.BOB_AGENT_ID
        private val ENVIRONMENT_ID = BuildConfig.BOB_ENVIRONMENT_ID
        private val NOTES_STORE_ID = BuildConfig.BOB_NOTES_STORE_ID
        private val DEBUG_DATA_STORE_ID = BuildConfig.BOB_DATA_STORE_ID

        /** What the garage server expects instead of real ids (functions/index.js placeholders). */
        private val GARAGE_IDS = BobIds(agent = "bob", environment = "bob-environment", notes = "garage-notes", data = "garage-data")

        /**
         * Plain chat: Haiku 5.5 at low effort, about 20x cheaper per token than the agent's
         * Sonnet. Diagnosis and schedules keep the agent's own model and effort (bob.agent.yaml).
         */
        val CHAT_MODEL = BobModel(id = "claude-haiku-5-5", effort = "low")

        /** The custom tool Bob answers a schedule request with; its schema is in bob.agent.yaml. */
        const val PROPOSE_SCHEDULE_TOOL = "propose_schedule"

        /** The custom tool Bob answers a how-to request with; its schema is in bob.agent.yaml. */
        const val RECOMMEND_VIDEO_TOOL = "recommend_video"
    }
}

private data class BobIds(val agent: String, val environment: String, val notes: String, val data: String)

/** A model and effort level for one session, overriding the agent's. */
data class BobModel(val id: String, val effort: String)
