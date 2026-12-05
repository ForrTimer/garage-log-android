package com.garagelog.app.data.ai

import com.garagelog.app.BuildConfig
import android.os.Looper
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSource

/** One memory as the store lists it: enough to tell whether its content needs replacing. */
data class RemoteMemory(val id: String, val path: String, val sha256: String)

/**
 * Raw HTTP for the parts of the Managed Agents API the app uses: sessions, their events, and
 * memory stores. Hand-rolled on OkHttp rather than the Anthropic Java SDK, which works on
 * Android but adds ~6.6 MB (Jackson, kotlin-reflect, HttpClient5) for a handful of JSON calls.
 *
 * Everything here is one request; the conversation logic lives in [BobAgent].
 */
class ManagedAgentsApi(
    private val keyStore: AiKeyStore,
    /**
     * True when this phone is in a shared garage: requests then go to the garage's Bob server
     * (functions/index.js), which holds the Claude key, instead of straight to Anthropic.
     */
    private val viaGarage: () -> Boolean,
    /** The shared garage this phone works in; sent as x-garage-id so the server knows which. */
    private val garageId: () -> String?,
    /** The signed-in person's Firebase ID token, which the garage server checks. */
    private val idToken: suspend () -> String?,
    /** Derived from the app's shared client by [withTimeouts], so it shares its pools. */
    private val httpClient: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * True when calls go straight to Anthropic on a key saved on this phone. Only debug builds
     * honour a saved key (design doc: Bring-your-own-key): the published app always goes through
     * the garage server, so it never needs Bob's account ids.
     */
    fun usesOwnKey(): Boolean = BuildConfig.DEBUG && !keyStore.apiKey().isNullOrBlank()

    suspend fun createSession(body: JsonObject): JsonObject =
        call(post(url("sessions"), body, AGENTS_BETA))

    suspend fun retrieveSession(sessionId: String): JsonObject =
        call(get(url("sessions", sessionId), AGENTS_BETA))

    /** Returns the events as the server echoed them, with their ids. */
    suspend fun sendEvents(sessionId: String, events: List<JsonObject>): List<JsonObject> {
        val response = call(post(url("sessions", sessionId, "events"), buildJsonObject { put("events", JsonArray(events)) }, AGENTS_BETA))
        return response.array("data")
    }

    /** Every event so far, oldest first — the gap-filler when a dropped stream reconnects. */
    suspend fun listEvents(sessionId: String): List<JsonObject> = paged(url("sessions", sessionId, "events"), AGENTS_BETA)

    /**
     * Opens the live event stream. Returns once the server has answered, so anything sent after
     * this call is guaranteed to show up on it — the stream doesn't replay what came before it.
     * Asks for live previews of the agent's text so answers can appear as they're written.
     */
    suspend fun openStream(sessionId: String): EventStream = withContext(Dispatchers.IO) {
        val streamUrl = url("sessions", sessionId, "events", "stream").newBuilder()
            .addQueryParameter("event_deltas[]", "agent.message")
            .build()
        val (request, garage) = routed(get(streamUrl, AGENTS_BETA).newBuilder().header("accept", "text/event-stream").build())
        val response = execute(request)
        if (!response.isSuccessful) {
            val body = response.body.string()
            response.close()
            throw errorFor(response.code, body, garage)
        }
        EventStream(response, json)
    }

    suspend fun listMemories(storeId: String): List<RemoteMemory> =
        paged(url("memory_stores", storeId, "memories"), MEMORY_BETA).mapNotNull { item ->
            if (item.string("type") != "memory") return@mapNotNull null
            RemoteMemory(
                id = item.string("id") ?: return@mapNotNull null,
                path = item.string("path") ?: return@mapNotNull null,
                sha256 = item.string("content_sha256").orEmpty(),
            )
        }

    /** False when something else created this path first; the next sync settles it. */
    suspend fun createMemory(storeId: String, path: String, content: String): Boolean = try {
        call(post(url("memory_stores", storeId, "memories"), buildJsonObject { put("path", path); put("content", content) }, MEMORY_BETA))
        true
    } catch (e: ClaudeException) {
        if (e.status == 409) false else throw e
    }

    /** POST, not PATCH: the API reference lists PATCH, but the live API answers it with a 405. */
    suspend fun updateMemory(storeId: String, memoryId: String, content: String) {
        call(post(url("memory_stores", storeId, "memories", memoryId), buildJsonObject { put("content", content) }, MEMORY_BETA))
    }

    suspend fun deleteMemory(storeId: String, memoryId: String) {
        try {
            call(Request.Builder().url(url("memory_stores", storeId, "memories", memoryId)).delete().headers(MEMORY_BETA).build())
        } catch (e: ClaudeException) {
            if (e.status != 404) throw e
        }
    }

    /** Follows `next_page` until the list is exhausted. */
    private suspend fun paged(base: HttpUrl, beta: String): List<JsonObject> {
        val all = mutableListOf<JsonObject>()
        var page: String? = null
        do {
            val pageUrl = base.newBuilder().apply { page?.let { addQueryParameter("page", it) } }.build()
            val response = call(get(pageUrl, beta))
            all += response.array("data")
            page = response.string("next_page")
        } while (page != null)
        return all
    }

    private fun get(url: HttpUrl, beta: String) = Request.Builder().url(url).get().headers(beta).build()

    private fun post(url: HttpUrl, body: JsonObject, beta: String) =
        Request.Builder().url(url).post(body.toString().toRequestBody(JSON_MEDIA)).headers(beta).build()

    private fun Request.Builder.headers(beta: String): Request.Builder =
        header("anthropic-version", ANTHROPIC_VERSION)
            .header("anthropic-beta", beta)
            .header("content-type", "application/json")

    /**
     * Signs [request]: to Anthropic with this phone's own key when it has one (its owner chose to
     * pay for their own calls, so it wins even in a shared garage), otherwise to the garage server
     * with the person's ID token. Returns whether it went via the garage.
     */
    private suspend fun routed(request: Request): Pair<Request, Boolean> {
        val apiKey = keyStore.apiKey()
        if (BuildConfig.DEBUG && !apiKey.isNullOrBlank()) return request.newBuilder().header("x-api-key", apiKey).build() to false
        if (viaGarage()) {
            val token = idToken() ?: throw ClaudeException(
                ClaudeErrorKind.Other,
                "Sign in to the shared garage again (Settings → Shared garage) to use $ASSISTANT_NAME.",
            )
            val url = (BuildConfig.BOB_PROXY_URL + request.url.encodedPath +
                (request.url.encodedQuery?.let { "?$it" } ?: "")).toHttpUrl()
            return request.newBuilder().url(url).header("authorization", "Bearer $token")
                .apply { garageId()?.let { header("x-garage-id", it) } }
                .build() to true
        }
        throw ClaudeException(ClaudeErrorKind.NoApiKey, "No API key")
    }

    private suspend fun call(unsigned: Request): JsonObject = withContext(Dispatchers.IO) {
        val (request, garage) = routed(unsigned)
        execute(request).use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) throw errorFor(response.code, body, garage)
            if (body.isBlank()) JsonObject(emptyMap())
            else runCatching { json.parseToJsonElement(body).jsonObject }.getOrDefault(JsonObject(emptyMap()))
        }
    }

    private fun execute(request: Request): Response = try {
        httpClient.newCall(request).execute()
    } catch (e: IOException) {
        throw networkFailure(e)
    }

    private fun errorFor(code: Int, body: String, viaGarage: Boolean): ClaudeException {
        val error = runCatching { json.parseToJsonElement(body).jsonObject["error"]?.jsonObject }.getOrNull()
        val apiMessage = error?.string("message")
        // The garage server's own refusals (not a member, Standard asking for chat) are already
        // worded for the person; Claude's errors behind it are about the garage's key, not theirs.
        if (error?.string("source") == "garage") {
            return ClaudeException(ClaudeErrorKind.Other, apiMessage ?: "The garage server refused that.", status = code)
        }
        // A 404 on the agent almost always means the API key belongs to a different workspace
        // than the one the agent was created in, which no amount of retrying fixes. (A 404 on a
        // session or a memory is handled by the caller, which checks the status, not the kind.)
        val kind = if (code == 404) ClaudeErrorKind.AgentNotFound
        else ClaudeException.kindFor(code, error?.string("type"), apiMessage)
        return ClaudeException(kind, apiMessage ?: "API error $code", status = code, viaGarage = viaGarage)
    }

    private fun url(vararg segments: String): HttpUrl =
        BASE_URL.toHttpUrl().newBuilder().apply { segments.forEach { addPathSegment(it) } }.build()

    companion object {
        private const val BASE_URL = "https://api.anthropic.com/v1"
        private const val ANTHROPIC_VERSION = "2023-06-01"
        /** Sessions and events. Memory stores have their own header, and sending both is a 400. */
        private const val AGENTS_BETA = "managed-agents-2026-04-01"
        private const val MEMORY_BETA = "agent-memory-2026-07-22"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        /**
         * The event stream sends heartbeats, so a long silence means a dead connection, not a slow
         * answer — a short read timeout is right here, unlike the Messages API stream.
         */
        fun withTimeouts(shared: OkHttpClient): OkHttpClient = shared.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build()

        internal fun networkFailure(e: IOException): ClaudeException = when (e) {
            is java.net.SocketTimeoutException -> ClaudeException(ClaudeErrorKind.Timeout, e.message ?: "Timed out")
            else -> ClaudeException(ClaudeErrorKind.Network, e.message ?: "Network error")
        }
    }
}

/** A live session event stream: one parsed event per [next] call, null when the server closes it. */
class EventStream internal constructor(private val response: Response, private val json: Json) : Closeable {
    private val source: BufferedSource = response.body.source()

    /** Blocking; call off the main thread. Throws [IOException] if the connection drops. */
    fun next(): JsonObject? {
        while (true) {
            val line = source.readUtf8Line() ?: return null
            if (!line.startsWith("data:")) continue
            val payload = line.removePrefix("data:").trim()
            if (payload.isEmpty()) continue
            return runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: continue
        }
    }

    /**
     * Closing a stream mid-body writes a reset frame, which is network I/O, and the cancel hook
     * can fire on the main thread. Off the main thread it closes inline; on it, in the background.
     */
    override fun close() {
        if (Looper.myLooper() == Looper.getMainLooper()) Thread { runCatching { response.close() } }.start()
        else runCatching { response.close() }
    }
}

internal fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.array(key: String): List<JsonObject> =
    (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

internal fun JsonElement.textBlocks(): List<String> =
    runCatching { jsonArray }.getOrNull()
        ?.mapNotNull { (it as? JsonObject)?.takeIf { block -> block.string("type") == "text" }?.string("text") }
        .orEmpty()
