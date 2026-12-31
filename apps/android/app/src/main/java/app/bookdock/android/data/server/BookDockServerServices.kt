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
import app.bookdock.android.model.InstanceReaderServiceProvider
import app.bookdock.android.model.InstanceSpeechAudio
import app.bookdock.android.model.InstanceSpeechService
import app.bookdock.android.model.InstanceSpeechServiceDraft
import app.bookdock.android.model.InstanceSpeechVoice
import app.bookdock.android.model.InstanceTtsDeviceCredential
import app.bookdock.android.model.SpeechWordBoundary
import app.bookdock.android.model.TtsOptionValue
import app.bookdock.android.model.MetadataDeviceGrant
import app.bookdock.android.model.MetadataLookupConfiguration
import app.bookdock.android.model.PersonalMetadataSource
import app.bookdock.android.model.PersonalSourceConfiguration
import app.bookdock.android.model.ReaderServiceException
import app.bookdock.android.model.ReaderTranslationValidator
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.TranslationPreferences
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
    readSession(aiBasicStatusCache, force) {
        val data = getJson(apiUrl("ai", "status")).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        InstanceAIStatus.fromJson(data).also { cachedAIStatus = it }
    }

suspend fun BookDockServer.fetchTranslationPreferences(force: Boolean = false): TranslationPreferences =
    readSession(translationPrefsCache, force) {
        val data = getJson(apiUrl("translation", "config")).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        TranslationPreferences.fromJson(data).also { cachedTranslationPreferences = it }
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
        translationPrefsCache.store(saved)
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

// ---------------------------------------------------------------------------
// Third-party metadata services & personal sources
// Mirrors iOS CatalogCommands.swift & BookDockServer+Services.swift
// ---------------------------------------------------------------------------

private val ZIP_MEDIA_TYPE = "application/zip".toMediaType()
// A read is shared by the editor and settings. Invalidating the pending task also
// prevents its late response from replacing a newer value after an account switch.
internal class MetadataReadCache<T : Any>(
    private val maxAgeMs: Long,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private var onChange: ((T?) -> Unit)? = null

    @Synchronized
    fun observe(observer: ((T?) -> Unit)?) {
        onChange = observer
    }

    @Volatile
    var value: T? = null
        private set
    private var savedAt: Long? = null
    private var pending: Deferred<T>? = null
    private var generation = 0L

    @Synchronized
    fun invalidate(discard: Boolean = true) {
        generation++
        val old = pending
        pending = null
        savedAt = null
        if (discard) value = null
        onChange?.invoke(null)
        old?.cancel()
    }

    @Synchronized
    fun store(result: T) {
        invalidate()
        value = result
        savedAt = now()
        onChange?.invoke(result)
    }

    suspend fun read(force: Boolean, fetch: suspend () -> T): T {
        val expected: Long
        val request = synchronized(this) {
            if (!force) {
                val saved = savedAt
                if (saved != null && now() - saved < maxAgeMs) value?.let { return it }
            } else if (pending != null) {
                generation++
                val old = pending
                pending = null
                old?.cancel()
            }
            expected = generation
            pending ?: CoroutineScope(Dispatchers.IO).async(start = CoroutineStart.LAZY) {
                val job = currentCoroutineContext()[kotlinx.coroutines.Job]
                val result = try {
                    fetch()
                } catch (error: ServerException.Api) {
                    synchronized(this@MetadataReadCache) {
                        if (pending === job && error.httpStatus in setOf(401, 403, 404)) {
                            value = null
                            onChange?.invoke(null)
                            savedAt = null
                        }
                    }
                    throw error
                }
                synchronized(this@MetadataReadCache) {
                    if (pending !== job) throw CancellationException("invalidated")
                    value = result
                    savedAt = now()
                    onChange?.invoke(result)
                }
                result
            }.also { task ->
                pending = task
                task.invokeOnCompletion {
                    synchronized(this) { if (pending === task) pending = null }
                }
            }
        }
        val result = request.await()
        synchronized(this) {
            if (generation != expected) throw CancellationException("invalidated")
        }
        return result
    }
}

internal suspend fun <T : Any> BookDockServer.readMetadata(
    cache: MetadataReadCache<T>,
    force: Boolean,
    fetch: suspend () -> T,
): T {
    val original = account ?: throw CancellationException("disconnected")
    val result = cache.read(force) {
        fetch().also { if (account != original) throw CancellationException("account_changed") }
    }
    if (account != original) throw CancellationException("account_changed")
    return result
}

internal suspend fun <T : Any> BookDockServer.readSession(
    cache: SessionReadCache<T>,
    force: Boolean,
    fetch: suspend () -> T,
): T {
    val original = account ?: throw CancellationException("disconnected")
    val result = cache.read(force) {
        fetch().also { if (account != original) throw CancellationException("account_changed") }
    }
    if (account != original) throw CancellationException("account_changed")
    return result
}

internal suspend fun <K : Any, V : Any> BookDockServer.readKeyedSession(
    cache: KeyedSessionCache<K, V>,
    key: K,
    force: Boolean,
    fetch: suspend () -> V,
): V {
    val original = account ?: throw CancellationException("disconnected")
    val result = cache.read(key, force) {
        fetch().also { if (account != original) throw CancellationException("account_changed") }
    }
    if (account != original) throw CancellationException("account_changed")
    return result
}

suspend fun BookDockServer.cachedMetadataConfiguration(force: Boolean = false): MetadataLookupConfiguration =
    readMetadata(metadataConfigCache, force) { metadataConfiguration() }

suspend fun BookDockServer.updateMetadataConfiguration(
    provider: String,
    key: String?,
): MetadataLookupConfiguration = withContext(Dispatchers.IO) {
    val payload = JSONObject()
        .put("provider", provider)
        .put("key", key ?: JSONObject.NULL)
    val data = putJson(apiUrl("integrations", "metadata-lookup", "config"), payload.toString())
        .optJSONObject("data") ?: throw ServerException.InvalidResponse()
    invalidateMetadataLookupCaches(discard = true)
    parseMetadataLookupConfiguration(data).also(metadataConfigCache::store)
}

suspend fun BookDockServer.testMetadataConnection(
    provider: String,
    key: String? = null,
): Boolean = withContext(Dispatchers.IO) {
    val payload = JSONObject().put("provider", provider).apply {
        if (!key.isNullOrBlank()) put("key", key)
    }
    val data = postJson(apiUrl("integrations", "metadata-lookup", "test"), payload.toString())
        .optJSONObject("data") ?: throw ServerException.InvalidResponse()
    data.optBoolean("success", false)
}

suspend fun BookDockServer.metadataDeviceGrant(provider: String): MetadataDeviceGrant =
    withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("integrations", "metadata-lookup", "device-grant", provider))
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        MetadataDeviceGrant.fromJson(data)
    }

suspend fun BookDockServer.cachedPersonalMetadataSources(force: Boolean = false): List<PersonalMetadataSource> =
    readMetadata(personalSourcesCache, force) {
        val arr = getJson(apiUrl("integrations", "personal-sources"))
            .optJSONArray("data") ?: throw ServerException.InvalidResponse()
        List(arr.length()) { index ->
            val obj = arr.optJSONObject(index) ?: throw ServerException.InvalidResponse()
            PersonalMetadataSource.fromJson(obj) ?: throw ServerException.InvalidResponse()
        }
    }

suspend fun BookDockServer.installMetadataSourceFromGitHub(url: String): PersonalMetadataSource =
    withContext(Dispatchers.IO) {
        val payload = JSONObject().put("url", url)
        val data = postJson(apiUrl("integrations", "personal-sources", "install", "github"), payload.toString())
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        val installed = PersonalMetadataSource.fromJson(data) ?: throw ServerException.InvalidResponse()
        invalidateMetadataLookupCaches(discard = true)
        installed
    }

suspend fun BookDockServer.installMetadataSourceFromZip(zipFile: File): PersonalMetadataSource =
    withContext(Dispatchers.IO) {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", zipFile.name, zipFile.asRequestBody(ZIP_MEDIA_TYPE))
            .build()
        val req = Request.Builder()
            .url(apiUrl("integrations", "personal-sources", "install", "zip"))
            .post(body)
            .build()
        val installed = executeRaw(req) { response ->
            val raw = response.body?.string().orEmpty()
            val data = JSONObject(raw).optJSONObject("data") ?: throw ServerException.InvalidResponse()
            PersonalMetadataSource.fromJson(data) ?: throw ServerException.InvalidResponse()
        }
        invalidateMetadataLookupCaches(discard = true)
        installed
    }

suspend fun BookDockServer.transferMetadataSource(
    zipFile: File,
    transferId: String,
    values: Map<String, String>,
): PersonalMetadataSource = withContext(Dispatchers.IO) {
    val settingsJson = JSONObject().put("values", JSONObject(values)).toString()
    val body = MultipartBody.Builder()
        .setType(MultipartBody.FORM)
        .addFormDataPart("id", transferId)
        .addFormDataPart("settings", settingsJson)
        .addFormDataPart("file", zipFile.name, zipFile.asRequestBody(ZIP_MEDIA_TYPE))
        .build()
    val req = Request.Builder()
        .url(apiUrl("integrations", "personal-sources", "transfer"))
        .post(body)
        .build()
    val installed = executeRaw(req) { response ->
        val raw = response.body?.string().orEmpty()
        val data = JSONObject(raw).optJSONObject("data") ?: throw ServerException.InvalidResponse()
        PersonalMetadataSource.fromJson(data) ?: throw ServerException.InvalidResponse()
    }
    invalidateMetadataLookupCaches(discard = true)
    installed
}

suspend fun BookDockServer.removeMetadataSource(sourceId: String): Unit = withContext(Dispatchers.IO) {
    deleteJson(apiUrl("integrations", "personal-sources", sourceId))
    invalidateMetadataLookupCaches(discard = true)
}

suspend fun BookDockServer.metadataSourceVariables(sourceId: String): PersonalSourceConfiguration =
    withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("integrations", "personal-sources", sourceId, "variables"))
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        PersonalSourceConfiguration.fromJson(data)
    }

suspend fun BookDockServer.saveMetadataSourceVariables(
    sourceId: String,
    values: Map<String, String>,
    clearing: Set<String>,
): PersonalSourceConfiguration = withContext(Dispatchers.IO) {
    val changes = JSONObject()
    values.forEach { (k, v) -> changes.put(k, v) }
    clearing.forEach { k -> changes.put(k, JSONObject.NULL) }
    val payload = JSONObject().put("values", changes)
    val data = putJson(apiUrl("integrations", "personal-sources", sourceId, "variables"), payload.toString())
        .optJSONObject("data") ?: throw ServerException.InvalidResponse()
    invalidateMetadataLookupCaches(discard = true)
    PersonalSourceConfiguration.fromJson(data)
}

suspend fun BookDockServer.cachedPersonalSourceIcon(sourceId: String, force: Boolean = false): ByteArray? =
    try {
        readKeyedSession(personalSourceIconCache, sourceId, force) {
            personalSourceIcon(sourceId) ?: throw NoSuchElementException("missing_icon")
        }
    } catch (_: NoSuchElementException) {
        null
    }

// ---------------------------------------------------------------------------
// Text-to-Speech (mirrors apps/server/src/modules/tts/tts.routes.ts & iOS BookDockServer+Services.swift)
// ---------------------------------------------------------------------------

fun BookDockServer.cachedSpeechVoices(serviceId: String): List<InstanceSpeechVoice>? =
    speechVoicesCache.peek(serviceId)

suspend fun BookDockServer.speechProviders(): List<InstanceReaderServiceProvider> = withContext(Dispatchers.IO) {
    val array = getJson(apiUrl("tts", "providers")).optJSONArray("data") ?: JSONArray()
    val out = ArrayList<InstanceReaderServiceProvider>(array.length())
    for (i in 0 until array.length()) {
        array.optJSONObject(i)?.let(InstanceReaderServiceProvider::fromJson)?.let(out::add)
    }
    out
}

private fun JSONObject.requireSpeechServices(): List<InstanceSpeechService> {
    // Only an authoritative empty list may remove all provisioned credentials.
    val array = optJSONArray("data") ?: throw ServerException.InvalidResponse()
    val services = InstanceSpeechService.listFromJson(array)
    if (services.size != array.length()) throw ServerException.InvalidResponse()
    return services
}

suspend fun BookDockServer.speechServices(force: Boolean = false): List<InstanceSpeechService> =
    readMetadata(speechServicesCache, force) {
        getJson(apiUrl("tts", "services")).requireSpeechServices()
    }

suspend fun BookDockServer.ttsDeviceCredential(serviceId: String): InstanceTtsDeviceCredential =
    withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("tts", "services", serviceId, "device-credential")).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        InstanceTtsDeviceCredential.fromJson(data) ?: throw ServerException.InvalidResponse()
    }

suspend fun BookDockServer.speechVoices(
    serviceId: String,
    force: Boolean = false,
): List<InstanceSpeechVoice> = readKeyedSession(speechVoicesCache, serviceId, force) {
    val array = getJson(apiUrl("tts", "services", serviceId, "voices")).optJSONArray("data") ?: JSONArray()
    InstanceSpeechVoice.listFromJson(array)
}

suspend fun BookDockServer.createSpeechService(
    name: String,
    provider: String,
    baseUrl: String?,
    model: String?,
    defaultVoice: String?,
    options: Map<String, TtsOptionValue>,
    secrets: Map<String, String>,
): InstanceSpeechService = withContext(Dispatchers.IO) {
    val body = JSONObject()
        .put("name", name)
        .put("provider", provider)
        .put("baseUrl", if (!baseUrl.isNullOrBlank()) baseUrl else JSONObject.NULL)
        .put("model", if (!model.isNullOrBlank()) model else JSONObject.NULL)
        .put("defaultVoice", if (!defaultVoice.isNullOrBlank()) defaultVoice else JSONObject.NULL)
        .put("options", TtsOptionValue.mapToJson(options))
        .put("secrets", JSONObject(secrets))
    val data = postJson(apiUrl("tts", "services"), body.toString()).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    invalidateSpeechCaches(discard = true)
    InstanceSpeechService.fromJson(data) ?: throw ServerException.InvalidResponse()
}

suspend fun BookDockServer.updateSpeechService(
    id: String,
    body: JSONObject,
): InstanceSpeechService = withContext(Dispatchers.IO) {
    val data = putJson(apiUrl("tts", "services", id), body.toString()).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    invalidateSpeechCaches(discard = true)
    InstanceSpeechService.fromJson(data) ?: throw ServerException.InvalidResponse()
}

suspend fun BookDockServer.deleteSpeechService(id: String): Unit = withContext(Dispatchers.IO) {
    deleteJson(apiUrl("tts", "services", id))
    invalidateSpeechCaches(discard = true)
}

suspend fun BookDockServer.reorderSpeechServices(ids: List<String>): List<InstanceSpeechService> =
    withContext(Dispatchers.IO) {
        val body = JSONObject().put("ids", JSONArray(ids))
        val response = putJson(apiUrl("tts", "services", "order"), body.toString())
        invalidateSpeechCaches(discard = true)
        response.requireSpeechServices()
    }

suspend fun BookDockServer.testSpeechService(id: String): Boolean = withContext(Dispatchers.IO) {
    val data = postJson(apiUrl("tts", "services", id, "test"), "{}").optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    if (!data.optBoolean("ok", false)) throw ServerException.InvalidResponse()
    true
}

suspend fun BookDockServer.testSpeechServiceDraft(draft: InstanceSpeechServiceDraft): Boolean =
    withContext(Dispatchers.IO) {
        val data = postJson(apiUrl("tts", "services", "test"), draft.toJson().toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        if (!data.optBoolean("ok", false)) throw ServerException.InvalidResponse()
        true
    }

suspend fun BookDockServer.synthesizeServerSpeech(
    text: String,
    serviceId: String?,
    voice: String?,
    rate: Double,
    expectedAccount: ServerAccount,
): InstanceSpeechAudio = withContext(Dispatchers.IO) {
    if (account != expectedAccount) throw CancellationException("Speech account context changed")
    val body = JSONObject()
        .put("text", text)
        .put("rate", rate)
    if (!voice.isNullOrBlank()) body.put("voice", voice)
    if (!serviceId.isNullOrBlank()) {
        body.put("serviceId", serviceId)
        val req = Request.Builder()
            .url(apiUrl("tts", "speech"))
            .post(body.toString().toRequestBody(BookDockServer.JSON_MEDIA_TYPE))
            .build()
        val data = suspendCancellableCoroutine { continuation ->
            if (!continuation.isActive) return@suspendCancellableCoroutine
            try {
                val bytes = executeRaw(
                    request = req,
                    onCall = { call -> continuation.invokeOnCancellation { call.cancel() } },
                    onSuccess = { response ->
                        val stream = response.body?.byteStream() ?: throw ServerException.InvalidResponse()
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        stream.use { input ->
                            while (true) {
                                val read = input.read(buf)
                                if (read == -1) break
                                if (out.size() + read > 10 * 1024 * 1024) {
                                    throw ServerException.InvalidResponse("audio_too_large")
                                }
                                out.write(buf, 0, read)
                            }
                        }
                        out.toByteArray()
                    },
                )
                continuation.resume(bytes)
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
        }
        if (account != expectedAccount || data.isEmpty()) throw ServerException.InvalidResponse()
        return@withContext InstanceSpeechAudio(data = data, boundaries = emptyList())
    }
    val edgeData = postJson(apiUrl("tts", "edge", "speech"), body.toString()).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    if (account != expectedAccount) throw CancellationException("Speech account context changed")
    val encoded = edgeData.optString("audioBase64")
    val bytes = runCatching { java.util.Base64.getDecoder().decode(encoded) }.getOrNull()
        ?: throw ServerException.InvalidResponse()
    if (bytes.isEmpty()) throw ServerException.InvalidResponse()
    val boundaries = SpeechWordBoundary.listFromJson(edgeData.optJSONArray("boundaries"))
    InstanceSpeechAudio(data = bytes, boundaries = boundaries)
}
