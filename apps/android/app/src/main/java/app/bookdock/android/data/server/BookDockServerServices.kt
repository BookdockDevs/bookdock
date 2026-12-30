package app.bookdock.android.data.server

import app.bookdock.android.data.device.DictionaryServerGateway
import app.bookdock.android.data.device.DictionarySource
import app.bookdock.android.data.device.DictionaryStore
import app.bookdock.android.model.DictionaryFailure
import app.bookdock.android.model.DictionaryItem
import app.bookdock.android.model.DictionaryLibrary
import app.bookdock.android.model.DictionaryResult
import app.bookdock.android.model.DictionaryRuleFile
import app.bookdock.android.model.InstanceAIStatus
import app.bookdock.android.model.ReaderServiceException
import app.bookdock.android.model.ReaderTranslationValidator
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.TranslationPreferences
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private val OCTET_STREAM_MEDIA_TYPE = "application/octet-stream".toMediaType()

// ---------------------------------------------------------------------------
// Dictionaries (mirrors apps/server/src/modules/dictionaries/dictionaries.routes.ts)
// ---------------------------------------------------------------------------

suspend fun BookDockServer.dictionaryLibrary(): DictionaryLibrary = withContext(Dispatchers.IO) {
    val data = getJson(apiUrl("dictionaries", "library")).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    DictionaryLibrary.fromJson(data)
}

suspend fun BookDockServer.importDictionaryRules(files: List<DictionaryRuleFile>): Unit = withContext(Dispatchers.IO) {
    val payload = JSONArray().apply { files.forEach { put(it.toRuleEnvelopeJson()) } }
    postJson(apiUrl("dictionaries", "rules", "import"), payload.toString())
}

suspend fun BookDockServer.createDictionaryRule(file: DictionaryRuleFile): DictionaryItem =
    withContext(Dispatchers.IO) {
        val data = postJson(apiUrl("dictionaries", "rules"), file.toRuleEnvelopeJson().toString())
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        DictionaryItem.fromJson(data)
    }

suspend fun BookDockServer.patchDictionary(id: String, patch: JSONObject): Unit = withContext(Dispatchers.IO) {
    patchJson(apiUrl("dictionaries", id), patch.toString())
}

suspend fun BookDockServer.deleteDictionary(id: String): Unit = withContext(Dispatchers.IO) {
    deleteJson(apiUrl("dictionaries", id))
}

suspend fun BookDockServer.reorderDictionaries(ids: List<String>): Unit = withContext(Dispatchers.IO) {
    val payload = JSONObject().put("ids", JSONArray(ids))
    putJson(apiUrl("dictionaries", "order"), payload.toString())
}

suspend fun BookDockServer.restoreDictionaryPresets(): Unit = withContext(Dispatchers.IO) {
    postJson(apiUrl("dictionaries", "rules", "restore"), "{}")
}

suspend fun BookDockServer.lookupMdxDictionary(id: String, word: String): DictionaryResult =
    withContext(Dispatchers.IO) {
        val url = apiUrl("dictionaries", id, "lookup").newBuilder()
            .addQueryParameter("word", word)
            .build()
        val data = getJson(url).optJSONObject("data") ?: throw ServerException.InvalidResponse()
        DictionaryResult.fromJson(data)
    }

suspend fun BookDockServer.lookupRuleDictionary(
    id: String,
    word: String,
    revision: String,
): DictionaryResult = withContext(Dispatchers.IO) {
    val payload = JSONObject()
        .put("word", word)
        .put("revision", revision)
    val data = postJson(apiUrl("dictionaries", id, "lookup"), payload.toString())
        .optJSONObject("data") ?: throw ServerException.InvalidResponse()
    DictionaryResult.fromJson(data)
}

suspend fun BookDockServer.testDictionaryRule(ruleJson: JSONObject, word: String): DictionaryResult =
    withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("rule", JSONObject(ruleJson.toString()))
            .put("word", word)
        val data = postJson(apiUrl("dictionaries", "rules", "test"), payload.toString())
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        DictionaryResult.fromJson(data)
    }

suspend fun BookDockServer.dictionaryResource(id: String, key: String): ByteArray =
    withContext(Dispatchers.IO) {
        val url = apiUrl("dictionaries", id, "resource").newBuilder()
            .addQueryParameter("key", key)
            .build()
        val request = Request.Builder().url(url).get().build()
        executeRaw(request) { response ->
            val body = response.body ?: throw DictionaryFailure.Unavailable()
            val stream = body.byteStream()
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val n = stream.read(buffer)
                if (n <= 0) break
                total += n
                if (total > DictionarySource.MAX_REMOTE_RESOURCE_BYTES) {
                    throw DictionaryFailure.TooLarge()
                }
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
    }

suspend fun BookDockServer.uploadDictionaryFiles(files: List<File>) = withContext(Dispatchers.IO) {
    var totalBytes = 0L
    val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
    for (file in files) {
        totalBytes += file.length()
        if (totalBytes > DictionaryStore.MAX_UPLOAD_BYTES) throw DictionaryFailure.TooLarge()
        multipart.addFormDataPart("files", file.name, file.asRequestBody(OCTET_STREAM_MEDIA_TYPE))
    }
    val request = Request.Builder()
        .url(apiUrl("dictionaries"))
        .post(multipart.build())
        .build()
    executeRaw(request) { Unit }
}

suspend fun BookDockServer.exportDictionariesZip(ids: List<String>, destinationFile: File): Unit =
    withContext(Dispatchers.IO) {
        val payload = JSONObject().put("ids", JSONArray(ids))
        val request = Request.Builder()
            .url(apiUrl("dictionaries", "export"))
            .post(payload.toString().toRequestBody(BookDockServer.JSON_MEDIA_TYPE))
            .build()
        executeRaw(request) { response ->
            val body = response.body ?: throw ServerException.InvalidResponse()
            destinationFile.outputStream().use { out ->
                body.byteStream().use { input ->
                    input.copyTo(out)
                }
            }
        }
    }

fun BookDockServer.dictionaryGateway(
    isOwner: Boolean,
    supportsUploadByPolicy: Boolean? = null,
): DictionaryServerGateway = object : DictionaryServerGateway {
    override val account: ServerAccount? get() = this@dictionaryGateway.account
    override val instanceHost: String get() = this@dictionaryGateway.baseUrl.host
    override val isOwner: Boolean get() = isOwner
    override val supportsUploadByPolicy: Boolean? get() = supportsUploadByPolicy

    override suspend fun fetchLibrary(): DictionaryLibrary = dictionaryLibrary()
    override suspend fun fetchAllowUserResourceUpload(): Boolean = fetchInstanceInfo().allowUserResourceUpload
    override suspend fun importRules(files: List<DictionaryRuleFile>) = importDictionaryRules(files)
    override suspend fun createRule(file: DictionaryRuleFile): DictionaryItem = createDictionaryRule(file)
    override suspend fun patchDictionary(id: String, patch: JSONObject) = this@dictionaryGateway.patchDictionary(id, patch)
    override suspend fun deleteDictionary(id: String) = this@dictionaryGateway.deleteDictionary(id)
    override suspend fun reorderDictionaries(ids: List<String>) = this@dictionaryGateway.reorderDictionaries(ids)
    override suspend fun restorePresets() = restoreDictionaryPresets()
    override suspend fun lookupMdx(id: String, word: String): DictionaryResult = lookupMdxDictionary(id, word)
    override suspend fun lookupRule(id: String, word: String, revision: String): DictionaryResult =
        lookupRuleDictionary(id, word, revision)
    override suspend fun fetchResource(id: String, key: String): ByteArray = dictionaryResource(id, key)
    override suspend fun uploadMdxFiles(files: List<File>) = uploadDictionaryFiles(files)
    override suspend fun exportArchive(ids: List<String>, destinationFile: File) =
        exportDictionariesZip(ids, destinationFile)
    override suspend fun testRule(ruleJson: JSONObject, word: String): DictionaryResult =
        testDictionaryRule(ruleJson, word)
}

// ---------------------------------------------------------------------------
// AI status & translation (mirrors iOS BookDockServer+Services.swift)
// ---------------------------------------------------------------------------

suspend fun BookDockServer.fetchAIStatus(force: Boolean = false): InstanceAIStatus =
    withContext(Dispatchers.IO) {
        if (!force) {
            cachedAIStatus?.let { return@withContext it }
        }
        val data = getJson(apiUrl("ai", "status")).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        val status = InstanceAIStatus.fromJson(data)
        cachedAIStatus = status
        status
    }

suspend fun BookDockServer.fetchTranslationPreferences(force: Boolean = false): TranslationPreferences =
    withContext(Dispatchers.IO) {
        if (!force) {
            cachedTranslationPreferences?.let { return@withContext it }
        }
        val data = getJson(apiUrl("translation", "config")).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        val prefs = TranslationPreferences.fromJson(data)
        cachedTranslationPreferences = prefs
        prefs
    }

suspend fun BookDockServer.saveTranslationPreferences(
    preferences: TranslationPreferences,
    expectedAccount: ServerAccount,
): TranslationPreferences = translationPreferenceMutex.withLock {
    withContext(Dispatchers.IO) {
        if (account != expectedAccount) throw CancellationException("Account changed")
        val data = putJson(apiUrl("translation", "config"), preferences.toJson().toString())
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        if (account != expectedAccount) throw CancellationException("Account changed")
        val saved = TranslationPreferences.fromJson(data)
        cachedTranslationPreferences = saved
        saved
    }
}

/**
 * Streams a translation via `/api/v1/translation/translate` (for server books)
 * or `/api/v1/translation/selected-text` (for device books).
 */
suspend fun BookDockServer.translateStream(
    text: String,
    bookId: String?,
    preferences: TranslationPreferences,
    expectedAccount: ServerAccount,
    destinationId: String?,
    onUpdate: (String) -> Unit,
): String {
    currentCoroutineContext().ensureActive()
    if (account != expectedAccount) throw CancellationException("Account changed")
    val validated = ReaderTranslationValidator.validateText(text)
    val bodyObj = JSONObject()
        .put("text", validated)
        .put("targetLang", preferences.targetLang)
        .put("channel", preferences.channel.toJson())
    if (preferences.channel.modelId != null) {
        if (destinationId.isNullOrBlank()) throw ReaderServiceException.Unavailable()
        bodyObj.put("destinationId", destinationId)
    }
    val route = if (!bookId.isNullOrBlank()) {
        bodyObj.put("bookId", bookId)
        "translate"
    } else {
        "selected-text"
    }
    val payloadBytes = bodyObj.toString().toByteArray(Charsets.UTF_8)
    if (payloadBytes.size > ReaderTranslationValidator.MAX_REQUEST_BYTES) {
        throw ReaderServiceException.InvalidInput()
    }
    val request = Request.Builder()
        .url(apiUrl("translation", route))
        .post(payloadBytes.toRequestBody(BookDockServer.JSON_MEDIA_TYPE))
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
                        if (!contentType.startsWith("application/x-ndjson", ignoreCase = true)) {
                            throw ServerException.InvalidResponse("invalid_content_type")
                        }
                        val body = response.body ?: throw ServerException.InvalidResponse()
                        body.charStream().buffered().useLines { lines ->
                            ReaderTranslationValidator.consumeStream(
                                lines = lines,
                                checkActive = {
                                    if (!continuation.isActive || account != expectedAccount) {
                                        throw CancellationException("Translation cancelled or account changed")
                                    }
                                },
                                onUpdate = onUpdate,
                            )
                        }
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
