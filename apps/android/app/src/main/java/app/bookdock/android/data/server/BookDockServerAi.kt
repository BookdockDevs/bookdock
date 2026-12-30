package app.bookdock.android.data.server

import app.bookdock.android.model.InstanceAIModel
import app.bookdock.android.model.InstanceAiConfiguration
import app.bookdock.android.model.InstanceAiConnection
import app.bookdock.android.model.InstanceAiConversationSettings
import app.bookdock.android.model.InstanceAiDeviceCredential
import app.bookdock.android.model.InstanceAiFullStatus
import app.bookdock.android.model.InstanceAiJob
import app.bookdock.android.model.InstanceAiMessageRevision
import app.bookdock.android.model.InstanceAiMode
import app.bookdock.android.model.InstanceAiModelTest
import app.bookdock.android.model.InstanceAiProviderInfo
import app.bookdock.android.model.InstanceAiThread
import app.bookdock.android.model.InstanceAiThreadDetail
import app.bookdock.android.model.ReaderAiCommand
import app.bookdock.android.model.ReaderAiContext
import app.bookdock.android.model.ReaderAiConversation
import app.bookdock.android.model.ReaderAiDestination
import app.bookdock.android.model.ReaderAiMessage
import app.bookdock.android.model.ReaderAiPending
import app.bookdock.android.model.ReaderServiceException
import app.bookdock.android.model.ServerAccount
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Server AI assistant endpoints mirroring iOS `BookDockServer+Services.swift`.
 */
suspend fun BookDockServer.fetchAiConfiguration(force: Boolean = false): InstanceAiConfiguration =
    aiConfigCache.read(force) {
        withContext(Dispatchers.IO) {
            val data = getJson(apiUrl("ai", "config")).optJSONObject("data")
                ?: throw ServerException.InvalidResponse()
            InstanceAiConfiguration.fromJson(data)
        }
    }

suspend fun BookDockServer.fetchReaderAiStatus(force: Boolean = false): InstanceAiFullStatus =
    aiStatusCache.read(force) {
        withContext(Dispatchers.IO) {
            val data = getJson(apiUrl("ai", "status")).optJSONObject("data")
                ?: throw ServerException.InvalidResponse()
            val status = InstanceAiFullStatus.fromJson(data)
            cachedAIStatus = status.toBasicStatus()
            status
        }
    }

suspend fun BookDockServer.fetchAiProviders(force: Boolean = false): List<InstanceAiProviderInfo> =
    aiProvidersCache.read(force) {
        withContext(Dispatchers.IO) {
            val arr = getJson(apiUrl("ai", "providers")).optJSONArray("data")
                ?: throw ServerException.InvalidResponse()
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { runCatching { InstanceAiProviderInfo.fromJson(it) }.getOrNull() }
            }
        }
    }

suspend fun BookDockServer.aiDeviceCredential(connectionId: String): InstanceAiDeviceCredential =
    withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("ai", "connections", connectionId, "device-credential")).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        InstanceAiDeviceCredential.fromJson(data)
    }

suspend fun BookDockServer.createAiConnection(body: JSONObject): InstanceAiConnection =
    withContext(Dispatchers.IO) {
        val data = postJson(apiUrl("ai", "connections"), body.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        invalidateAiCaches(discard = false)
        InstanceAiConnection.fromJson(data)
    }

suspend fun BookDockServer.updateAiConnection(connectionId: String, body: JSONObject): InstanceAiConnection =
    withContext(Dispatchers.IO) {
        val data = patchJson(apiUrl("ai", "connections", connectionId), body.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        invalidateAiCaches(discard = false)
        InstanceAiConnection.fromJson(data)
    }

suspend fun BookDockServer.deleteAiConnection(connectionId: String): Unit =
    withContext(Dispatchers.IO) {
        deleteJson(apiUrl("ai", "connections", connectionId))
        invalidateAiCaches(discard = false)
    }

suspend fun BookDockServer.discoverAiConnectionModels(connectionId: String, kind: String = "chat"): List<InstanceAIModel> =
    withContext(Dispatchers.IO) {
        val body = JSONObject().put("kind", kind)
        val arr = postJson(apiUrl("ai", "connections", connectionId, "models", "discover"), body.toString())
            .optJSONArray("data") ?: throw ServerException.InvalidResponse()
        invalidateAiCaches(discard = false)
        (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { runCatching { InstanceAIModel.fromJson(it) }.getOrNull() }
        }
    }

suspend fun BookDockServer.createAiModel(connectionId: String, upstreamModelId: String, name: String?): InstanceAIModel =
    withContext(Dispatchers.IO) {
        val body = JSONObject().put("upstreamModelId", upstreamModelId)
        if (!name.isNullOrBlank()) body.put("name", name.trim())
        val data = postJson(apiUrl("ai", "connections", connectionId, "models"), body.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        invalidateAiCaches(discard = false)
        InstanceAIModel.fromJson(data)
    }

suspend fun BookDockServer.patchAiModel(modelId: String, body: JSONObject): Unit =
    withContext(Dispatchers.IO) {
        patchJson(apiUrl("ai", "models", modelId), body.toString())
        invalidateAiCaches(discard = false)
    }

suspend fun BookDockServer.deleteAiModel(modelId: String): Unit =
    withContext(Dispatchers.IO) {
        deleteJson(apiUrl("ai", "models", modelId))
        invalidateAiCaches(discard = false)
    }

suspend fun BookDockServer.testAiModel(modelId: String): InstanceAiModelTest =
    withContext(Dispatchers.IO) {
        val data = postJson(apiUrl("ai", "models", modelId, "test"), "{}").optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        InstanceAiModelTest.fromJson(data)
    }

suspend fun BookDockServer.createAiPrompt(body: JSONObject): ReaderAiCommand =
    withContext(Dispatchers.IO) {
        val data = postJson(apiUrl("ai", "prompts"), body.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        invalidateAiCaches(discard = false)
        ReaderAiCommand.fromJson(data) ?: throw ServerException.InvalidResponse()
    }

suspend fun BookDockServer.patchAiPrompt(promptId: String, body: JSONObject): Unit =
    withContext(Dispatchers.IO) {
        patchJson(apiUrl("ai", "prompts", promptId), body.toString())
        invalidateAiCaches(discard = false)
    }

suspend fun BookDockServer.deleteAiPrompt(promptId: String): Unit =
    withContext(Dispatchers.IO) {
        deleteJson(apiUrl("ai", "prompts", promptId))
        invalidateAiCaches(discard = false)
    }

suspend fun BookDockServer.reorderAiPrompts(ids: List<String>): List<ReaderAiCommand> =
    withContext(Dispatchers.IO) {
        val arr = putJson(apiUrl("ai", "prompts", "reorder"), JSONObject().put("ids", JSONArray(ids)).toString())
            .optJSONArray("data") ?: throw ServerException.InvalidResponse()
        invalidateAiCaches(discard = false)
        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(ReaderAiCommand::fromJson) }
    }

suspend fun BookDockServer.restoreAiPrompts(): List<ReaderAiCommand> =
    withContext(Dispatchers.IO) {
        val arr = postJson(apiUrl("ai", "prompts", "restore"), "{}").optJSONArray("data")
            ?: throw ServerException.InvalidResponse()
        invalidateAiCaches(discard = false)
        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(ReaderAiCommand::fromJson) }
    }

suspend fun BookDockServer.updateAiConversationSettings(settings: InstanceAiConversationSettings): Unit =
    withContext(Dispatchers.IO) {
        val body = JSONObject().put("lastUsedConversationSettings", settings.toJson())
        patchJson(apiUrl("ai", "config"), body.toString())
        invalidateAiCaches(discard = true)
    }

suspend fun BookDockServer.updateAiAssistantModes(
    customModes: List<InstanceAiMode>,
    defaultMode: InstanceAiMode? = null,
    resetDefault: Boolean = false,
): List<InstanceAiMode> = withContext(Dispatchers.IO) {
    val body = JSONObject().put(
        "modes",
        JSONArray().apply {
            customModes.filter { !it.builtIn }.forEach { mode ->
                put(JSONObject()
                    .put("id", mode.id)
                    .put("name", mode.name)
                    .put("prompt", mode.prompt))
            }
        },
    )
    if (resetDefault) {
        body.put("defaultAssistantMode", JSONObject.NULL)
    } else if (defaultMode != null) {
        body.put("defaultAssistantMode", JSONObject()
            .put("id", "assistant")
            .put("name", defaultMode.name)
            .put("prompt", defaultMode.prompt))
    }
    val data = patchJson(apiUrl("ai", "config"), body.toString()).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    invalidateAiCaches(discard = false)
    InstanceAiConfiguration.fromJson(data).modes
}

fun BookDockServer.cachedAiThreads(bookId: String): List<InstanceAiThread>? =
    synchronized(aiThreadsCache) { aiThreadsCache[bookId]?.second }

fun BookDockServer.cachedAiThreadDetail(threadId: String): InstanceAiThreadDetail? =
    synchronized(aiThreadDetailCache) { aiThreadDetailCache[threadId]?.second }

suspend fun BookDockServer.fetchAiThreads(
    bookId: String,
    limit: Int = 50,
    force: Boolean = false,
): List<InstanceAiThread> = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    if (!force) {
        synchronized(aiThreadsCache) {
            aiThreadsCache[bookId]?.takeIf { now - it.first < 30_000L }?.let { return@withContext it.second }
        }
    }
    val url = apiUrl("ai", "threads").newBuilder()
        .addQueryParameter("bookId", bookId)
        .addQueryParameter("limit", limit.coerceIn(1, 100).toString())
        .build()
    val arr = getJson(url).optJSONArray("data") ?: throw ServerException.InvalidResponse()
    val list = (0 until arr.length()).mapNotNull { i ->
        arr.optJSONObject(i)?.let { runCatching { InstanceAiThread.fromJson(it) }.getOrNull() }
    }
    synchronized(aiThreadsCache) { aiThreadsCache[bookId] = now to list }
    list
}

suspend fun BookDockServer.fetchAiThreadDetail(
    threadId: String,
    force: Boolean = false,
): InstanceAiThreadDetail = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    if (!force) {
        synchronized(aiThreadDetailCache) {
            aiThreadDetailCache[threadId]?.takeIf { now - it.first < 30_000L }?.let { return@withContext it.second }
        }
    }
    val data = getJson(apiUrl("ai", "threads", threadId)).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    val detail = InstanceAiThreadDetail.fromJson(data)
    synchronized(aiThreadDetailCache) { aiThreadDetailCache[threadId] = now to detail }
    detail
}

suspend fun BookDockServer.updateAiThreadTitle(threadId: String, title: String): InstanceAiThread =
    withContext(Dispatchers.IO) {
        val data = patchJson(apiUrl("ai", "threads", threadId), JSONObject().put("title", title).toString())
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        invalidateAiThreadCaches(threadId = threadId)
        InstanceAiThread.fromJson(data)
    }

suspend fun BookDockServer.updateAiThreadSettings(
    threadId: String,
    settings: InstanceAiConversationSettings,
    modelId: String? = null,
    destinationId: String? = null,
): InstanceAiThread = withContext(Dispatchers.IO) {
    val settingsJson = settings.toJson()
    if (!modelId.isNullOrBlank()) settingsJson.put("modelId", modelId)
    if (!destinationId.isNullOrBlank() && destinationId.length == 64) settingsJson.put("destinationId", destinationId)
    val data = patchJson(apiUrl("ai", "threads", threadId), JSONObject().put("settings", settingsJson).toString())
        .optJSONObject("data") ?: throw ServerException.InvalidResponse()
    invalidateAiThreadCaches(threadId = threadId)
    InstanceAiThread.fromJson(data)
}

suspend fun BookDockServer.deleteAiThread(threadId: String): Unit =
    withContext(Dispatchers.IO) {
        deleteJson(apiUrl("ai", "threads", threadId))
        invalidateAiThreadCaches(threadId = threadId)
    }

suspend fun BookDockServer.fetchAiMessageRevisions(
    threadId: String,
    messageId: String,
): List<InstanceAiMessageRevision> = withContext(Dispatchers.IO) {
    val arr = getJson(apiUrl("ai", "threads", threadId, "messages", messageId, "revisions"))
        .optJSONArray("data") ?: throw ServerException.InvalidResponse()
    (0 until arr.length()).mapNotNull { i ->
        arr.optJSONObject(i)?.let { runCatching { InstanceAiMessageRevision.fromJson(it) }.getOrNull() }
    }
}

suspend fun BookDockServer.selectAiMessageRevision(
    threadId: String,
    messageId: String,
): InstanceAiMessageRevision = withContext(Dispatchers.IO) {
    val data = postJson(apiUrl("ai", "threads", threadId, "messages", messageId, "revisions", "select"), "{}")
        .optJSONObject("data") ?: throw ServerException.InvalidResponse()
    invalidateAiThreadCaches(threadId = threadId)
    InstanceAiMessageRevision.fromJson(data)
}

suspend fun BookDockServer.createAiJob(
    conversation: ReaderAiConversation,
    pending: ReaderAiPending,
    serverBookId: String?,
    expectedAccount: ServerAccount,
): InstanceAiJob = withContext(Dispatchers.IO) {
    val dest = conversation.destination as? ReaderAiDestination.Instance
        ?: throw ServerException.Api(403, "FORBIDDEN", null)
    if (account != expectedAccount || dest.account != expectedAccount) {
        throw ServerException.Api(403, "FORBIDDEN", null)
    }
    val isBook = !serverBookId.isNullOrBlank()
    val input = JSONObject()
        .put("prompt", pending.message.content)
        .put("context", (pending.message.context ?: ReaderAiContext.build()).toJson())
    if (dest.modelId.isNotBlank()) input.put("modelId", dest.modelId)
    if (dest.destinationId.length == 64) input.put("destinationId", dest.destinationId)
    val body = JSONObject()
        .put("clientRequestId", pending.id)
        .put("kind", if (isBook) "book" else "local")
    if (isBook) {
        input.put("bookId", serverBookId)
        conversation.serverThreadId?.takeIf { it.isNotBlank() }?.let { input.put("threadId", it) }
        input.put("enabledTools", JSONArray(pending.enabledTools))
        input.put("readingScope", pending.readingScope)
        pending.assistantModeId?.takeIf { it.isNotBlank() }?.let { input.put("assistantModeId", it) }
        pending.assistantModePrompt?.takeIf { it.isNotBlank() }?.let { input.put("assistantModePrompt", it) }
        if (pending.regenerate == true) input.put("regenerate", true)
        pending.editMessageId?.takeIf { it.isNotBlank() }?.let { input.put("editMessageId", it) }
    } else {
        body.put("scopeKey", conversation.scopeKey)
        body.put("threadId", conversation.id)
        val historyArr = JSONArray()
        conversation.messages.takeLast(12).forEach { msg ->
            val trimmed = msg.content.trim()
            if (trimmed.isNotEmpty() && (msg.role == ReaderAiMessage.Role.USER || msg.role == ReaderAiMessage.Role.ASSISTANT)) {
                val obj = JSONObject()
                    .put("role", msg.role.rawValue)
                    .put("content", trimmed.take(8_000))
                msg.context?.let { obj.put("context", it.toJson()) }
                historyArr.put(obj)
            }
        }
        input.put("history", historyArr)
        pending.assistantModeId?.takeIf { it.isNotBlank() }?.let { input.put("assistantModeId", it) }
        pending.assistantModePrompt?.takeIf { it.isNotBlank() }?.let { input.put("assistantModePrompt", it) }
    }
    pending.instancePromptId?.takeIf { it.isNotBlank() }?.let { input.put("promptId", it) }
    body.put("request", input)
    val data = postJson(apiUrl("ai", "jobs"), body.toString()).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    val job = InstanceAiJob.fromJson(data)
    val expectedScope = if (isBook) serverBookId else conversation.scopeKey
    if (account != expectedAccount || job.clientRequestId != pending.id ||
        job.kind != (if (isBook) "book" else "local") ||
        job.scopeKey != expectedScope
    ) {
        throw ServerException.InvalidResponse()
    }
    job
}

suspend fun BookDockServer.fetchAiJob(jobId: String): InstanceAiJob = withContext(Dispatchers.IO) {
    val data = getJson(apiUrl("ai", "jobs", jobId)).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    InstanceAiJob.fromJson(data)
}

suspend fun BookDockServer.fetchAiJobs(kind: String, scopeKey: String): List<InstanceAiJob> =
    withContext(Dispatchers.IO) {
        val url = apiUrl("ai", "jobs").newBuilder()
            .addQueryParameter("kind", kind)
            .addQueryParameter("scopeKey", scopeKey)
            .build()
        val arr = getJson(url).optJSONArray("data") ?: throw ServerException.InvalidResponse()
        (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { runCatching { InstanceAiJob.fromJson(it) }.getOrNull() }
        }
    }

suspend fun BookDockServer.cancelAiJob(jobId: String): InstanceAiJob = withContext(Dispatchers.IO) {
    val data = postJson(apiUrl("ai", "jobs", jobId, "cancel"), "{}").optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    InstanceAiJob.fromJson(data)
}

suspend fun BookDockServer.acknowledgeAiJob(jobId: String): Unit = withContext(Dispatchers.IO) {
    postJson(apiUrl("ai", "jobs", jobId, "acknowledge"), "{}")
}

/**
 * Streams one local-book model turn through `/api/v1/ai/local-turn` SSE gateway.
 */
suspend fun BookDockServer.localAiTurn(
    body: JSONObject,
    expectedAccount: ServerAccount,
    onDelta: suspend (String) -> Unit,
): String {
    currentCoroutineContext().ensureActive()
    if (account != expectedAccount) throw CancellationException("Account changed")
    val request = Request.Builder()
        .url(apiUrl("ai", "local-turn"))
        .header("Accept", "text/event-stream")
        .post(body.toString().toRequestBody(BookDockServer.JSON_MEDIA_TYPE))
        .build()

    return withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            if (!continuation.isActive) return@suspendCancellableCoroutine
            try {
                val result = executeRaw(
                    request = request,
                    onCall = { call -> continuation.invokeOnCancellation { call.cancel() } },
                    onSuccess = { response ->
                        val contentType = response.header("Content-Type").orEmpty()
                        if (!contentType.startsWith("text/event-stream", ignoreCase = true)) {
                            throw ReaderServiceException.InvalidResponse()
                        }
                        val source = response.body?.charStream()?.buffered()
                            ?: throw ReaderServiceException.InvalidResponse()
                        var eventName = ""
                        while (true) {
                            if (!continuation.isActive || account != expectedAccount) {
                                throw CancellationException("Cancelled or account changed")
                            }
                            val line = source.readLine() ?: break
                            if (line.startsWith("event:")) {
                                eventName = line.removePrefix("event:").trim()
                                continue
                            }
                            if (!line.startsWith("data:")) continue
                            val raw = line.removePrefix("data:").trim()
                            when (eventName) {
                                "delta" -> {
                                    val payload = runCatching { JSONObject(raw) }.getOrNull()
                                        ?: throw ReaderServiceException.InvalidResponse()
                                    val text = payload.optString("text", "")
                                    if (text.isNotEmpty()) {
                                        kotlinx.coroutines.runBlocking { onDelta(text) }
                                    }
                                }
                                "done" -> return@executeRaw raw
                                "error" -> {
                                    val payload = runCatching { JSONObject(raw) }.getOrNull()
                                    throw ReaderServiceException.Instance(
                                        code = payload?.optString("code", "").orEmpty().ifEmpty { "AI_PROVIDER_ERROR" },
                                        serverMessage = payload?.optString("message", "").orEmpty(),
                                    )
                                }
                                else -> throw ReaderServiceException.InvalidResponse()
                            }
                        }
                        throw ReaderServiceException.InvalidResponse()
                    },
                )
                continuation.resume(result)
            } catch (e: Exception) {
                val failure = if (e is IOException && e !is ServerException && e !is ReaderServiceException) {
                    ServerException.Transport(e)
                } else e
                if (continuation.isActive) continuation.resumeWithException(failure)
            }
        }
    }
}
