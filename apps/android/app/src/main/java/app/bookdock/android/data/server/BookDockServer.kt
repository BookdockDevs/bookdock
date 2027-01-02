package app.bookdock.android.data.server

import app.bookdock.android.model.AccountProfile
import app.bookdock.android.model.CatalogUndoReceipt
import app.bookdock.android.model.CatalogVisibility
import app.bookdock.android.model.InstanceInfo
import app.bookdock.android.model.LibraryInvitePreview
import app.bookdock.android.model.ReaderContentImage
import app.bookdock.android.model.ReaderIdeaSharing
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReaderThemeSource
import app.bookdock.android.model.ReaderVisibility
import app.bookdock.android.model.ReadingContent
import app.bookdock.android.model.ReadingPositionAnchor
import app.bookdock.android.model.ReadingProgress
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerBook
import app.bookdock.android.model.ServerCategory
import app.bookdock.android.model.ServerLibrary
import app.bookdock.android.model.ServerSession
import app.bookdock.android.model.ServerShelf
import app.bookdock.android.model.ServerTag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.Dispatcher
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer as OkioBuffer
import okio.BufferedSink
import okio.ForwardingSink
import okio.buffer
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.resume

sealed class ServerException(message: String) : IOException(message) {
    class InvalidAddress : ServerException("invalid_address")
    class InvalidResponse(detail: String = "invalid_response") : ServerException(detail)
    class SyncUnsupported : ServerException("sync_unsupported")
    class ThemePublicationUnsupported : ServerException("theme_publication_unsupported")
    class Transport(cause: Throwable) : ServerException(cause.message ?: "network_error") {
        init {
            initCause(cause)
        }
    }

    class Api(
        val httpStatus: Int,
        val code: String?,
        val serverMessage: String?,
        val details: JSONObject? = null,
    ) : ServerException(serverMessage ?: code ?: "HTTP $httpStatus")

    val isUnauthorized: Boolean
        get() = this is Api && httpStatus == 401

    val deniesAccess: Boolean
        get() = this is Api && (httpStatus == 401 || httpStatus == 403)

    /**
     * Matches `packages/shared/src/reading-sync-failures.json` permission statuses (403/404/410)
     * plus `FORBIDDEN`. Intentionally excludes 401 (expired session) so offline downloads and
     * pending writes are preserved until the user signs back in.
     */
    val isPermissionOrMissing: Boolean
        get() = this is Api && !isUnauthorized && (httpStatus in setOf(403, 404, 410) || code == "FORBIDDEN")

    val isTransportFailure: Boolean
        get() = this is Transport
}

data class HealthInfo(
    val ok: Boolean,
    val readingSyncVersion: Int,
)

data class CatalogSyncChange(
    val type: String, // "upsert" | "remove"
    val book: ServerBook?,
    val libraryVersionLinkId: String?,
)

data class CatalogSyncPage(
    val mode: String, // "snapshot" | "delta" | "reset"
    val changes: List<CatalogSyncChange>,
    val cursor: String?,
    val hasMore: Boolean,
)

data class ReaderOpenResponse(
    val book: ServerBook,
    val progress: ReadingProgress?,
    val publicationMode: String, // "manifest" | "cached" | "metadata" | "file"
    val manifestJson: String?,
    val initialEntryPath: String?,
    val initialEntryMime: String?,
    val initialEntryMarkup: String?,
    val initialEntryBase64: String?,
    val replacementsJson: String? = null,
)

data class PublicationEntryBytes(
    val mime: String,
    val bytes: ByteArray,
)

data class PublicationMediaRequest(
    val url: String,
    val headers: Map<String, String>,
    val mimeType: String,
)

sealed interface UploadTransferProgress {
    data object Preparing : UploadTransferProgress
    data class Uploading(val sent: Long, val total: Long) : UploadTransferProgress
    data object Processing : UploadTransferProgress
    data object Completed : UploadTransferProgress

    val fraction: Float?
        get() = when (this) {
            is Uploading -> if (total > 0L) (sent.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
            else -> null
        }

    val percent: Int?
        get() = fraction?.let { (it * 100f).toInt().coerceIn(0, 100) }
}

data class TransferUploadPart(
    val name: String,
    val file: File,
    val mimeType: String,
    val fileName: String,
)

data class LocalBookDuplicateResult(
    val duplicated: Boolean,
    val bookId: String? = null,
    val title: String? = null,
)

data class ImportDeviceBookReceipt(
    val book: ServerBook,
    val rawBookJson: JSONObject,
    val requestId: String,
)

private class CountingRequestBody(
    private val delegate: RequestBody,
    private val onProgress: (UploadTransferProgress) -> Unit,
) : RequestBody() {
    override fun contentType(): MediaType? = delegate.contentType()
    override fun contentLength(): Long = delegate.contentLength()

    override fun writeTo(sink: BufferedSink) {
        val total = contentLength()
        var written = 0L
        var lastReportedSent = -1L
        var lastReportNanos = 0L
        var reportedProcessing = false
        val countingSink = object : ForwardingSink(sink) {
            override fun write(source: OkioBuffer, byteCount: Long) {
                super.write(source, byteCount)
                if (total <= 0L) return
                written = (written + byteCount).coerceAtMost(total)
                if (written >= total) {
                    if (!reportedProcessing) {
                        reportedProcessing = true
                        lastReportedSent = written
                        onProgress(UploadTransferProgress.Processing)
                    }
                } else {
                    val now = System.nanoTime()
                    if (written != lastReportedSent && (lastReportNanos == 0L || now - lastReportNanos >= 100_000_000L)) {
                        lastReportedSent = written
                        lastReportNanos = now
                        onProgress(UploadTransferProgress.Uploading(written, total))
                    }
                }
            }
        }
        val buffered = countingSink.buffer()
        delegate.writeTo(buffered)
        buffered.flush()
    }
}

/**
 * HTTP client for a single Bookdock server instance & authenticated session.
 * Mirrors iOS BookDockServer.swift:
 * - Blocks all HTTP redirects.
 * - Uses HttpOnly `bd_token` cookie (not Bearer) and rotates persisted cookie on 2xx responses.
 * - Rejects credentials/query/fragment in server URLs and traversal in API path segments.
 */
class BookDockServer internal constructor(
    val baseUrl: HttpUrl,
    private val saveSession: (ServerSession) -> Unit,
    private val replaceSession: (ServerSession, ServerSession?) -> Unit,
    initialSession: ServerSession?,
    private val onUnauthorized: ((BookDockServer, ServerAccount) -> Unit)? = null,
    configureHttpClient: OkHttpClient.Builder.() -> Unit = {},
) {
    @Volatile
    var account: ServerAccount? = initialSession?.account
        private set

    private val fontPreferenceMutex = Mutex()
    internal val translationPreferenceMutex = Mutex()

    internal val aiBasicStatusCache = SessionReadCache<app.bookdock.android.model.InstanceAIStatus>(30_000L)
    internal val translationPrefsCache = SessionReadCache<app.bookdock.android.model.TranslationPreferences>(120_000L)

    @Volatile
    internal var cachedAIStatus: app.bookdock.android.model.InstanceAIStatus? = null

    @Volatile
    internal var cachedTranslationPreferences: app.bookdock.android.model.TranslationPreferences? = null

    internal val metadataConfigCache = MetadataReadCache<app.bookdock.android.model.MetadataLookupConfiguration>(60_000L)
    internal val personalSourcesCache = MetadataReadCache<List<app.bookdock.android.model.PersonalMetadataSource>>(30_000L)
    internal val speechServicesCache = MetadataReadCache<List<app.bookdock.android.model.InstanceSpeechService>>(120_000L)
    internal val speechVoicesCache = KeyedSessionCache<String, List<app.bookdock.android.model.InstanceSpeechVoice>>(300_000L, 16)
    internal val aiConfigCache = MetadataReadCache<app.bookdock.android.model.InstanceAiConfiguration>(60_000L)
    internal val aiStatusCache = MetadataReadCache<app.bookdock.android.model.InstanceAiFullStatus>(30_000L)
    internal val aiProvidersCache = MetadataReadCache<List<app.bookdock.android.model.InstanceAiProviderInfo>>(300_000L)
    internal val aiThreadsCache = KeyedSessionCache<String, List<app.bookdock.android.model.InstanceAiThread>>(30_000L, 32)
    internal val aiThreadDetailCache = KeyedSessionCache<String, app.bookdock.android.model.InstanceAiThreadDetail>(30_000L, 32)
    internal val cachedAiConfiguration get() = aiConfigCache.value
    internal val cachedAiFullStatus get() = aiStatusCache.value
    internal val cachedMetadataConfig get() = metadataConfigCache.value
    internal val cachedPersonalSources get() = personalSourcesCache.value
    internal val cachedSpeechServices get() = speechServicesCache.value
    internal val personalSourceIconCache = KeyedSessionCache<String, ByteArray>(300_000L, 32)

    @Volatile
    private var readerOpenUnavailableUntilMs: Long = 0L

    private data class OpeningRead(val url: HttpUrl, val generation: Long) :
        ReaderRequestScheduler.Key<ReaderOpenResponse?>
    private class WarmedOpening(val bookId: String, val url: HttpUrl, val expectedRevision: String?) {
        var response: ReaderOpenResponse? = null
        var fetchedAtNanos: Long = 0L
    }

    private val warmOpeningLock = Any()
    private var warmedOpening: WarmedOpening? = null
    private val openingGenerations = mutableMapOf<String, Long>()
    private data class ManifestRead(val url: HttpUrl) : ReaderRequestScheduler.Key<String?>
    private data class CoverRead(val url: HttpUrl) : ReaderRequestScheduler.Key<ByteArray?>
    private data class DetailRead(val url: HttpUrl) : ReaderRequestScheduler.Key<ServerBook>
    private data class ProgressRead(val url: HttpUrl) : ReaderRequestScheduler.Key<ReadingProgress?>
    private data class AnnotationsRead(val url: HttpUrl) : ReaderRequestScheduler.Key<List<ReaderMark>>
    private data class EntryRead(val bookId: String, val revisionId: String, val path: String, val cacheGeneration: Long?) :
        ReaderRequestScheduler.Key<PublicationEntryBytes>

    internal val readerRequests = ReaderRequestScheduler()

    private val authLock = Any()
    private var invalidated = false
    private val cookies = BdTokenCookies(
        host = baseUrl.host,
        initialToken = initialSession?.token,
        initialExpiresAtMs = initialSession?.expiresAtMs,
        isHttps = baseUrl.isHttps,
    )

    private val client: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 12
        })
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .apply(configureHttpClient)
        .build()

    val normalizedBaseUrl: String
        get() = baseUrl.toString().trimEnd('/')

    suspend fun health(): HealthInfo = withContext(Dispatchers.IO) {
        val root = getJson(apiUrl("health"))
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
        HealthInfo(
            ok = data.optBoolean("ok", false),
            readingSyncVersion = data.optInt("readingSyncVersion", 0),
        )
    }

    suspend fun requireReadingSync(minVersion: Int = 1): HealthInfo {
        val info = health()
        if (!info.ok || info.readingSyncVersion < minVersion) {
            throw ServerException.SyncUnsupported()
        }
        return info
    }

    suspend fun login(username: String, password: String): AccountProfile = withContext(Dispatchers.IO) {
        val h = health()
        if (!h.ok) throw ServerException.InvalidResponse("health_not_ok")

        val body = JSONObject()
            .put("username", username)
            .put("password", password)
            .toString()
        val loginRoot = postJson(apiUrl("auth", "login"), body)
        val userObj = loginRoot.optJSONObject("data")?.optJSONObject("user")
            ?: throw ServerException.InvalidResponse("missing_user")
        val loginProfile = parseAccountProfile(userObj)

        val meProfile = me()
        if (meProfile.id != loginProfile.id) {
            throw ServerException.InvalidResponse("account_mismatch")
        }

        val newAccount = ServerAccount(instanceUrl = normalizedBaseUrl, userId = meProfile.id)
        synchronized(authLock) {
            val saved = cookies.session(newAccount) ?: throw ServerException.InvalidResponse("missing_bd_token")
            saveSession(saved)
            account = newAccount
        }
        meProfile
    }

    private val editableProfileCache = SessionReadCache<AccountProfile>(30_000L)

    suspend fun editableProfile(): AccountProfile = readSession(editableProfileCache, force = false) { me() }

    suspend fun me(): AccountProfile = withContext(Dispatchers.IO) {
        val root = getJson(apiUrl("auth", "me"))
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
        val userObj = data.optJSONObject("user") ?: data
        parseAccountProfile(userObj)
    }

    suspend fun fetchInstanceInfo(): InstanceInfo = withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("auth", "instance")).optJSONObject("data")
            ?: throw ServerException.InvalidResponse("missing_instance_info")
        parseInstanceInfo(data)
    }

    suspend fun checkTransferDuplicate(sha256: String, format: String): LocalBookDuplicateResult =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("sha256", sha256)
                .put("format", format)
                .toString()
            val data = postJson(apiUrl("books", "duplicate-check"), body).optJSONObject("data")
                ?: throw ServerException.InvalidResponse("missing_duplicate_check")
            LocalBookDuplicateResult(
                duplicated = data.optBoolean("duplicated", false),
                bookId = data.stringOrNull("bookId"),
                title = data.stringOrNull("title"),
            )
        }

    data class LibraryUpload(val id: String, val duplicated: Boolean, val correspondingTitle: String?)

    suspend fun uploadLibraryFile(file: java.io.File, name: String, allowCorresponding: Boolean): LibraryUpload =
        withContext(Dispatchers.IO) {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", name, file.asRequestBody("application/octet-stream".toMediaType()))
                .apply { if (allowCorresponding) addFormDataPart("allowCorresponding", "true") }
                .build()
            val root = executeJson(Request.Builder().url(apiUrl("books")).post(body).build())
            LibraryUpload(
                root.optJSONObject("data")?.stringOrNull("id") ?: throw ServerException.InvalidResponse(),
                root.optBoolean("duplicated"),
                root.optJSONObject("corresponding")?.stringOrNull("title"),
            )
        }

    suspend fun importDeviceBook(
        payloadJson: String,
        files: List<TransferUploadPart>,
        requestId: String,
        onProgress: ((UploadTransferProgress) -> Unit)? = null,
    ): ImportDeviceBookReceipt = withContext(Dispatchers.IO) {
        val uploadClient = client.newBuilder()
            .callTimeout(0, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("payload", payloadJson)
        for (part in files) {
            val size = part.file.length()
            if (!part.file.isFile || size <= 0L) {
                throw IOException("Invalid upload file part: ${part.name}")
            }
            val safeName = part.fileName.map { ch ->
                if (ch == '"' || ch == '\\' || ch == '\r' || ch == '\n') '_' else ch
            }.joinToString("")
            multipart.addFormDataPart(
                part.name,
                safeName,
                part.file.asRequestBody(part.mimeType.toMediaType()),
            )
        }
        val rawBody: RequestBody = multipart.build()
        val body = if (onProgress != null) CountingRequestBody(rawBody, onProgress) else rawBody
        val request = Request.Builder()
            .url(apiUrl("books", "import-from-local"))
            .post(body)
            .build()
        val root = suspendCancellableCoroutine<JSONObject> { cont ->
            var activeCall: Call? = null
            cont.invokeOnCancellation { activeCall?.cancel() }
            try {
                val parsed = executeRaw(
                    request = request,
                    onCall = { call ->
                        activeCall = call
                        if (cont.isCancelled) call.cancel()
                    },
                    httpClient = uploadClient,
                    onSuccess = { response ->
                        if (response.code != 201) throw ServerException.InvalidResponse("unconfirmed_import")
                        parseJsonResponse(response)
                    },
                )
                if (cont.isActive) cont.resume(parsed)
            } catch (e: Throwable) {
                if (cont.isActive) cont.resumeWithException(e)
            }
        }
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse("missing_import_receipt")
        val receiptRequestId = data.stringOrNull("requestId")
            ?: throw ServerException.InvalidResponse("missing_import_request_id")
        if (receiptRequestId != requestId) {
            throw ServerException.InvalidResponse("import_request_id_mismatch")
        }
        val bookObj = data.optJSONObject("book") ?: throw ServerException.InvalidResponse("missing_imported_book")
        ImportDeviceBookReceipt(
            book = parseServerBook(bookObj),
            rawBookJson = JSONObject(bookObj.toString()),
            requestId = receiptRequestId,
        )
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        try {
            postJson(apiUrl("auth", "logout"), "{}")
        } catch (_: Exception) {
            // Best-effort server logout; local session is already cleared.
        }
    }

    suspend fun listLibraries(): List<ServerLibrary> = withContext(Dispatchers.IO) {
        val root = getJson(apiUrl("libraries"))
        val arr = root.optJSONArray("data") ?: JSONArray()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                add(parseLibrary(obj))
            }
        }
    }

    suspend fun renameLibrary(libraryId: String, name: String): ServerLibrary = withContext(Dispatchers.IO) {
        val body = JSONObject().put("name", name)
        val data = patchJson(apiUrl("libraries", libraryId), body.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        parseLibrary(data)
    }

    suspend fun previewLibraryInvite(token: String): LibraryInvitePreview = withContext(Dispatchers.IO) {
        val body = JSONObject().put("token", token)
        val data = postJson(apiUrl("libraries", "invites", "preview"), body.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        parseInvitePreview(data)
    }

    suspend fun joinLibraryByInvite(token: String, preview: LibraryInvitePreview): ServerLibrary = withContext(Dispatchers.IO) {
        val body = JSONObject().put("token", token)
        val data = postJson(apiUrl("libraries", "invites", "join"), body.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        joinedLibrary(data, preview.library(), invite = true)
    }

    suspend fun joinLibrary(library: ServerLibrary, accessPassword: String? = null): ServerLibrary =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
            if (!accessPassword.isNullOrEmpty()) {
                body.put("accessPassword", accessPassword)
            }
            val data = postJson(apiUrl("libraries", library.id, "join"), body.toString()).optJSONObject("data")
                ?: throw ServerException.InvalidResponse()
            joinedLibrary(data, library, invite = false)
        }

    suspend fun listShelves(showHidden: Boolean = true): List<ServerShelf> = withContext(Dispatchers.IO) {
        val url = apiUrl("shelves").newBuilder().apply {
            if (showHidden) addQueryParameter("showHidden", "1")
        }.build()
        val arr = getJson(url).optJSONArray("data") ?: throw ServerException.InvalidResponse()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                add(parseShelf(obj))
            }
        }
    }

    suspend fun createShelf(name: String): ServerShelf = withContext(Dispatchers.IO) {
        val body = JSONObject().put("name", name)
        val data = postJson(apiUrl("shelves"), body.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        parseShelf(data)
    }

    suspend fun updateShelf(
        id: String,
        name: String? = null,
        pinned: Boolean? = null,
        hidden: Boolean? = null,
    ): ServerShelf = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            if (name != null) put("name", name)
            if (pinned != null) put("pinned", pinned)
            if (hidden != null) put("hidden", hidden)
        }
        val data = putJson(apiUrl("shelves", id), body.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        parseShelf(data)
    }

    suspend fun deleteShelf(id: String) = withContext(Dispatchers.IO) {
        deleteJson(apiUrl("shelves", id))
    }

    suspend fun reorderShelves(shelfIds: List<String>) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("shelfIds", JSONArray(shelfIds))
        putJson(apiUrl("shelves", "order"), body.toString())
    }

    suspend fun listCategories(libraryId: String, showHidden: Boolean = true): List<ServerCategory> =
        withContext(Dispatchers.IO) {
            val url = apiUrl("libraries", libraryId, "categories").newBuilder().apply {
                if (showHidden) addQueryParameter("showHidden", "1")
            }.build()
            val arr = getJson(url).optJSONArray("data") ?: throw ServerException.InvalidResponse()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(parseCategory(obj))
                }
            }
        }

    suspend fun updateCategory(
        libraryId: String,
        path: List<String>,
        name: String? = null,
        parentPath: List<String>? = null,
        updateParent: Boolean = false,
        pinned: Boolean? = null,
        hidden: Boolean? = null,
    ) = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("path", JSONArray(path))
            if (name != null) put("name", name)
            if (updateParent) {
                put("parentPath", if (parentPath == null) JSONObject.NULL else JSONArray(parentPath))
            }
            if (pinned != null) put("pinned", pinned)
            if (hidden != null) put("hidden", hidden)
        }
        patchJson(apiUrl("libraries", libraryId, "categories"), body.toString())
    }

    suspend fun clearCategory(libraryId: String, path: List<String>) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("path", JSONArray(path))
        postJson(apiUrl("libraries", libraryId, "categories", "clear"), body.toString())
    }

    suspend fun reorderCategories(libraryId: String, keys: List<String>) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("keys", JSONArray(keys))
        putJson(apiUrl("libraries", libraryId, "categories", "order"), body.toString())
    }

    suspend fun listTags(libraryId: String, isPersonal: Boolean, showHidden: Boolean = true): List<ServerTag> =
        withContext(Dispatchers.IO) {
            val baseUrl = if (isPersonal) apiUrl("tags") else apiUrl("libraries", libraryId, "tags")
            val url = baseUrl.newBuilder().apply {
                if (showHidden) addQueryParameter("showHidden", "1")
            }.build()
            val arr = getJson(url).optJSONArray("data") ?: throw ServerException.InvalidResponse()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(parseTag(obj))
                }
            }
        }

    suspend fun updateTag(
        libraryId: String,
        isPersonal: Boolean,
        name: String,
        renamedTo: String? = null,
        pinned: Boolean? = null,
        hidden: Boolean? = null,
    ) = withContext(Dispatchers.IO) {
        val url = if (isPersonal) apiUrl("tags") else apiUrl("libraries", libraryId, "tags")
        val body = JSONObject().apply {
            put("name", name)
            if (renamedTo != null) put("renamedTo", renamedTo)
            if (pinned != null) put("pinned", pinned)
            if (hidden != null) put("hidden", hidden)
        }
        patchJson(url, body.toString())
    }

    suspend fun clearTag(libraryId: String, isPersonal: Boolean, name: String) = withContext(Dispatchers.IO) {
        val url = if (isPersonal) apiUrl("tags", "clear") else apiUrl("libraries", libraryId, "tags", "clear")
        val body = JSONObject().put("name", name)
        postJson(url, body.toString())
    }

    suspend fun reorderTags(libraryId: String, isPersonal: Boolean, names: List<String>) = withContext(Dispatchers.IO) {
        val url = if (isPersonal) apiUrl("tags", "order") else apiUrl("libraries", libraryId, "tags", "order")
        val body = JSONObject().put("names", JSONArray(names))
        putJson(url, body.toString())
    }

    suspend fun fetchCatalogVisibility(libraryId: String, isPersonal: Boolean): CatalogVisibility =
        withContext(Dispatchers.IO) {
            fun <T> readRules(read: () -> T): T? = try {
                read()
            } catch (error: CancellationException) {
                throw error
            } catch (error: ServerException) {
                if (error.isPermissionOrMissing || (error is ServerException.Api && error.httpStatus == 401)) {
                    throw error
                }
                null
            }

            fun <T> hiddenValues(vararg segments: String, value: (JSONObject) -> T): List<T> {
                val url = apiUrl(*segments).newBuilder().addQueryParameter("showHidden", "1").build()
                return try {
                    val rows = getJson(url).getJSONArray("data")
                    buildList {
                        for (index in 0 until rows.length()) {
                            val row = rows.getJSONObject(index)
                            if (row.optBoolean("hidden")) add(value(row))
                        }
                    }
                } catch (_: JSONException) {
                    throw ServerException.InvalidResponse()
                }
            }

            val (shelves, categories, tags) = coroutineScope {
                val shelvesJob = if (isPersonal) {
                    async { readRules { hiddenValues("shelves") { it.getString("id") }.toSet() } }
                } else null
                val categoriesJob = async {
                    readRules {
                        hiddenValues("libraries", libraryId, "categories") { row ->
                            val path = row.getJSONArray("path")
                            List(path.length()) { path.getString(it) }
                        }
                    }
                }
                val tagsJob = async {
                    readRules {
                        if (isPersonal) {
                            hiddenValues("tags") { it.getString("name") }.toSet()
                        } else {
                            hiddenValues("libraries", libraryId, "tags") { it.getString("name") }.toSet()
                        }
                    }
                }
                Triple(shelvesJob?.await() ?: emptySet(), categoriesJob.await(), tagsJob.await())
            }
            CatalogVisibility(
                hiddenShelfIds = shelves.orEmpty(),
                hiddenCategoryPaths = categories.orEmpty(),
                hiddenTagNames = tags.orEmpty(),
                shelvesKnown = shelves != null,
                classificationsKnown = categories != null && tags != null,
            )
        }

    suspend fun catalogChanges(libraryId: String, cursor: String? = null, pageSize: Int = 100): CatalogSyncPage =
        withContext(Dispatchers.IO) {
            val url = apiUrl("ext", "books", "changes").newBuilder()
                .addQueryParameter("libraryId", libraryId)
                .addQueryParameter("pageSize", pageSize.toString())
                .apply { if (!cursor.isNullOrEmpty()) addQueryParameter("cursor", cursor) }
                .build()
            val root = getJson(url)
            val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
            parseCatalogSyncPage(data)
        }

    suspend fun listPersonalBooks(
        page: Int = 1,
        pageSize: Int = 50,
        search: String = "",
        fullSearch: Boolean = false,
        showHidden: Boolean = false,
    ): Pair<List<ServerBook>, Boolean> =
        withContext(Dispatchers.IO) {
            val url = apiUrl("books").newBuilder()
                .addQueryParameter("page", page.toString())
                .addQueryParameter("pageSize", pageSize.toString())
                .addQueryParameter("sortBy", "recent")
                .addQueryParameter("sortOrder", "desc")
                .apply {
                    if (showHidden) addQueryParameter("showHidden", "1")
                    if (search.isNotBlank()) addQueryParameter("search", search)
                    if (fullSearch) addQueryParameter("searchScope", "full")
                }
                .build()
            val root = getJson(url)
            parseBookListPage(root, page, pageSize, sharedLibraryId = null)
        }

    suspend fun listSharedLibraryBooks(
        libraryId: String,
        page: Int = 1,
        pageSize: Int = 50,
        search: String = "",
        fullSearch: Boolean = false,
        showHidden: Boolean = false,
    ): Pair<List<ServerBook>, Boolean> = withContext(Dispatchers.IO) {
        val url = apiUrl("libraries", libraryId, "books").newBuilder()
            .addQueryParameter("page", page.toString())
            .addQueryParameter("pageSize", pageSize.toString())
            .addQueryParameter("sortBy", "recent")
            .addQueryParameter("sortOrder", "desc")
            .apply {
                if (showHidden) addQueryParameter("showHidden", "1")
                if (search.isNotBlank()) addQueryParameter("search", search)
                if (fullSearch) addQueryParameter("searchScope", "full")
            }
            .build()
        val root = getJson(url)
        parseSharedWorkListPage(root, libraryId, page, pageSize)
    }

    suspend fun sharedBookVersions(libraryId: String, workId: String): List<ServerBook> = withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("libraries", libraryId, "books", workId)).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        parseSharedVersions(data, libraryId)
    }

    suspend fun collectSharedVersion(libraryId: String, versionLinkId: String): Boolean = withContext(Dispatchers.IO) {
        val root = postJson(apiUrl("libraries", libraryId, "versions", versionLinkId, "collect"), "{}")
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
        data.receiptFlag("alreadyExists")
    }

    private fun JSONObject.receiptFlag(key: String): Boolean =
        if (isNull(key)) false else opt(key) as? Boolean ?: throw ServerException.InvalidResponse()

    data class SharedWorkSaveResult(
        val versions: List<ServerBook>,
        val undoToken: String?,
    )

    data class SharedBookRemoval(
        val workDeleted: Boolean,
        val trashed: Boolean,
        val undoToken: String?,
    )

    suspend fun setSharedWorkHidden(libraryId: String, workId: String, hidden: Boolean): String? =
        saveSharedWork(libraryId, workId, hidden = hidden).undoToken

    suspend fun setSharedVersionListed(libraryId: String, workId: String, linkId: String, listed: Boolean): String? =
        saveSharedWork(libraryId, workId, versionLinkId = linkId, listed = listed).undoToken

    suspend fun saveSharedWork(
        libraryId: String,
        workId: String,
        pinned: Boolean? = null,
        hidden: Boolean? = null,
        versionLinkId: String? = null,
        listed: Boolean? = null,
    ): SharedWorkSaveResult = withContext(Dispatchers.IO) {
        val workPatch = JSONObject().apply {
            if (pinned != null) put("pinned", pinned)
            if (hidden != null) put("hidden", hidden)
        }
        val versionPatch = if (versionLinkId != null && listed != null) {
            JSONObject().put("status", if (listed) "published" else "unlisted")
        } else {
            null
        }
        val payload = JSONObject().apply {
            if (workPatch.length() > 0) put("work", workPatch)
            if (versionLinkId != null && versionPatch != null) {
                put("versions", JSONArray().put(JSONObject().put("id", versionLinkId).put("patch", versionPatch)))
            }
        }
        try {
            val root = postJson(apiUrl("libraries", libraryId, "books", workId, "save"), payload.toString())
            parseSharedSaveReceipt(root, libraryId, workId)
        } catch (e: ServerException.Api) {
            if (e.code != null || e.httpStatus !in setOf(404, 405)) throw e
            if (workPatch.length() > 0) {
                patchJson(apiUrl("libraries", libraryId, "books", workId), workPatch.toString())
            }
            if (versionLinkId != null && versionPatch != null) {
                patchJson(apiUrl("libraries", libraryId, "books", workId, "versions", versionLinkId), versionPatch.toString())
            }
            SharedWorkSaveResult(versions = emptyList(), undoToken = null)
        }
    }

    suspend fun deleteSharedBook(
        libraryId: String,
        workId: String,
        versionLinkId: String? = null,
    ): SharedBookRemoval = withContext(Dispatchers.IO) {
        val url = if (versionLinkId != null) {
            apiUrl("libraries", libraryId, "books", workId, "versions", versionLinkId)
        } else {
            apiUrl("libraries", libraryId, "books", workId)
        }
        val root = deleteJson(url)
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
        SharedBookRemoval(
            workDeleted = data.receiptFlag("workDeleted"),
            trashed = data.receiptFlag("trashed"),
            undoToken = root.optJSONObject("undo")?.stringOrNull("token"),
        )
    }

    suspend fun undoSharedVisibility(token: String) {
        withContext(Dispatchers.IO) { postJson(apiUrl("undo", token), "{}") }
    }

    suspend fun bookDetail(bookId: String, background: Boolean = false): ServerBook {
        val url = apiUrl("books", bookId).newBuilder().addQueryParameter("showHidden", "1").build()
        val priority = if (background) ReaderRequestScheduler.Priority.BACKGROUND else ReaderRequestScheduler.Priority.FOREGROUND
        return readerRequests.read(DetailRead(url), priority) {
            val root = getReaderJson(url)
            val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
            parseServerBook(data)
        }
    }

    suspend fun updateBookVisibility(
        bookId: String,
        pinned: Boolean? = null,
        hidden: Boolean? = null,
    ): ServerBook = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            if (pinned != null) put("pinned", pinned)
            if (hidden != null) put("hidden", hidden)
        }
        val root = patchJson(apiUrl("books", bookId), payload.toString())
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
        parseServerBook(data)
    }

    suspend fun updateReadStatus(bookId: String, readStatus: String): ServerBook = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("readStatus", readStatus)
        val root = patchJson(apiUrl("books", bookId), payload.toString())
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
        parseServerBook(data)
    }

    suspend fun savePrivateBookShelf(bookId: String, shelfId: String?): ServerBook = withContext(Dispatchers.IO) {
        val org = JSONObject().put("shelfId", shelfId ?: JSONObject.NULL)
        val payload = JSONObject().put("organization", org)
        val root = postJson(apiUrl("books", bookId, "save"), payload.toString())
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
        parseServerBook(data)
    }

    suspend fun savePrivateBook(
        bookId: String,
        bookPatch: JSONObject? = null,
        organizationPatch: JSONObject? = null,
        coverChange: app.bookdock.android.model.BookCoverChange = app.bookdock.android.model.BookCoverChange.Unchanged,
    ): Pair<ServerBook, String?> = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            if (bookPatch != null && bookPatch.length() > 0) put("book", bookPatch)
            if (organizationPatch != null && organizationPatch.length() > 0) put("organization", organizationPatch)
            when (coverChange) {
                app.bookdock.android.model.BookCoverChange.Unchanged -> Unit
                app.bookdock.android.model.BookCoverChange.Remove -> put("cover", "remove")
                is app.bookdock.android.model.BookCoverChange.Replace -> put("cover", "replace")
            }
        }
        val url = apiUrl("books", bookId, "save")
        val root = if (coverChange is app.bookdock.android.model.BookCoverChange.Replace) {
            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("payload", payload.toString())
                .addFormDataPart(
                    "cover",
                    "cover.${coverChange.extension}",
                    coverChange.bytes.toRequestBody(coverChange.mimeType.toMediaType()),
                )
                .build()
            val req = Request.Builder().url(url).post(multipart).build()
            executeJson(req)
        } else {
            postJson(url, payload.toString())
        }
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
        val undoToken = root.optJSONObject("undo")?.stringOrNull("token")
        parseServerBook(data) to undoToken
    }

    suspend fun saveSharedWorkMetadata(
        libraryId: String,
        workId: String,
        workPatch: JSONObject,
        versionLinkId: String,
        versionPatch: JSONObject,
        coverChange: app.bookdock.android.model.BookCoverChange = app.bookdock.android.model.BookCoverChange.Unchanged,
    ): SharedWorkSaveResult = withContext(Dispatchers.IO) {
        val versionsArray = JSONArray()
        val hasVersionChanges = versionPatch.length() > 0 ||
            coverChange !is app.bookdock.android.model.BookCoverChange.Unchanged
        if (hasVersionChanges) {
            val entry = JSONObject()
                .put("id", versionLinkId)
                .put("patch", versionPatch)
            when (coverChange) {
                app.bookdock.android.model.BookCoverChange.Unchanged -> Unit
                app.bookdock.android.model.BookCoverChange.Remove -> entry.put("cover", "remove")
                is app.bookdock.android.model.BookCoverChange.Replace -> entry.put("cover", "replace")
            }
            versionsArray.put(entry)
        }
        val payload = JSONObject().apply {
            if (workPatch.length() > 0) put("work", workPatch)
            if (versionsArray.length() > 0) put("versions", versionsArray)
        }
        val url = apiUrl("libraries", libraryId, "books", workId, "save")
        val root = if (coverChange is app.bookdock.android.model.BookCoverChange.Replace) {
            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("payload", payload.toString())
                .addFormDataPart(
                    "cover:$versionLinkId",
                    "cover.${coverChange.extension}",
                    coverChange.bytes.toRequestBody(coverChange.mimeType.toMediaType()),
                )
                .build()
            val req = Request.Builder().url(url).post(multipart).build()
            executeJson(req)
        } else {
            postJson(url, payload.toString())
        }
        parseSharedSaveReceipt(root, libraryId, workId)
    }

    private fun parseSharedSaveReceipt(root: JSONObject, libraryId: String, workId: String): SharedWorkSaveResult {
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
        if (data.opt("id") != workId) throw ServerException.InvalidResponse()
        return SharedWorkSaveResult(parseSharedVersions(data, libraryId), root.optJSONObject("undo")?.stringOrNull("token"))
    }

    suspend fun bookMetadataSource(bookId: String): app.bookdock.android.model.BookMetadataSource? =
        withContext(Dispatchers.IO) {
            val root = getJson(apiUrl("books", bookId, "metadata-source"))
            val data = root.optJSONObject("data") ?: return@withContext null
            parseBookMetadataSource(data)
        }

    suspend fun sharedVersionMetadataSource(
        libraryId: String,
        workId: String,
        versionLinkId: String,
    ): app.bookdock.android.model.BookMetadataSource? = withContext(Dispatchers.IO) {
        val root = getJson(apiUrl("libraries", libraryId, "books", workId, "versions", versionLinkId, "metadata-source"))
        val data = root.optJSONObject("data") ?: return@withContext null
        parseBookMetadataSource(data)
    }

    suspend fun metadataConfiguration(): app.bookdock.android.model.MetadataLookupConfiguration =
        withContext(Dispatchers.IO) {
            val root = getJson(apiUrl("integrations", "metadata-lookup", "config"))
            val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
            parseMetadataLookupConfiguration(data)
        }

    internal fun parseMetadataLookupConfiguration(data: JSONObject): app.bookdock.android.model.MetadataLookupConfiguration {
        val keysObj = data.optJSONObject("keys")
        val keys = if (keysObj != null) {
            app.bookdock.android.model.MetadataLookupKeys(
                googlebooks = if (keysObj.has("googlebooks") && !keysObj.isNull("googlebooks")) {
                    keysObj.optString("googlebooks").takeIf { it.isNotBlank() }
                } else null,
                weread = if (keysObj.has("weread") && !keysObj.isNull("weread")) {
                    keysObj.optString("weread").takeIf { it.isNotBlank() }
                } else null,
            )
        } else null
        return app.bookdock.android.model.MetadataLookupConfiguration(
            googlebooks = data.optBoolean("googlebooks", false),
            weread = data.optBoolean("weread", false),
            keys = keys,
        )
    }

    suspend fun metadataSources(): List<app.bookdock.android.model.MetadataLookupProvider> =
        withContext(Dispatchers.IO) {
            val root = getJson(apiUrl("integrations", "personal-sources"))
            val arr = root.optJSONArray("data") ?: return@withContext emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val sourceId = obj.stringOrNull("sourceId") ?: continue
                    val name = obj.stringOrNull("name") ?: sourceId
                    add(
                        app.bookdock.android.model.MetadataLookupProvider(
                            id = "personal:$sourceId",
                            label = name,
                            isPersonal = true,
                            hasDetail = obj.optBoolean("hasDetail", false),
                            hasIcon = obj.optBoolean("hasIcon"),
                        ),
                    )
                }
            }
        }

    suspend fun personalSourceIcon(sourceId: String): ByteArray? = withContext(Dispatchers.IO) {
        val url = apiUrl("integrations", "personal-sources", sourceId, "icon")
        executeReaderRaw(Request.Builder().url(url).get().build()) { it.body?.bytes() }
    }

    suspend fun searchMetadata(
        provider: String,
        query: String,
        weReadScope: String? = null,
    ): List<app.bookdock.android.model.MetadataSearchCandidate> = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("provider", provider)
            .put("query", query)
            .apply {
                if (provider == "weread" && !weReadScope.isNullOrBlank()) {
                    put("weReadScope", weReadScope)
                }
            }
        val root = postJson(apiUrl("integrations", "metadata-lookup", "search"), payload.toString())
        val arr = root.optJSONArray("data") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parseMetadataCandidate(obj, provider)?.let(this::add)
            }
        }
    }

    suspend fun metadataDetail(
        provider: String,
        id: String,
    ): app.bookdock.android.model.MetadataSearchCandidate? = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("provider", provider)
            .put("id", id)
        val root = postJson(apiUrl("integrations", "metadata-lookup", "detail"), payload.toString())
        val data = root.optJSONObject("data") ?: return@withContext null
        parseMetadataCandidate(data, provider)
    }

    suspend fun metadataCover(provider: String, coverUrl: String): ByteArray = withContext(Dispatchers.IO) {
        val url = apiUrl("integrations", "metadata-lookup", "cover").newBuilder()
            .addQueryParameter("provider", provider)
            .addQueryParameter("url", coverUrl)
            .build()
        val req = Request.Builder().url(url).get().build()
        executeRaw(req) { resp ->
            val type = resp.header("Content-Type")?.lowercase().orEmpty()
            if (!type.startsWith("image/")) throw ServerException.InvalidResponse("metadata_cover_not_image")
            resp.body?.bytes() ?: throw ServerException.InvalidResponse("empty_metadata_cover")
        }
    }

    suspend fun exportBookFile(
        book: ServerBook,
        targetFormat: String,
        destination: File,
        applyReplacements: Boolean = false,
        onProgress: (app.bookdock.android.model.BookExportProgress) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        if (!book.readable || account == null) throw ServerException.Api(403, "FORBIDDEN", null)
        val format = targetFormat.lowercase()
        val rawEpub = format == "epub" && book.format.equals("epub", ignoreCase = true)
        val endpoint = if (rawEpub) "file" else "export.$format"
        val urlBuilder = apiUrl("books", book.id, endpoint).newBuilder()
            .addQueryParameter("showHidden", "1")
        if (!rawEpub) {
            if (!applyReplacements) urlBuilder.addQueryParameter("plain", "1")
        } else if (!book.revisionId.isNullOrBlank()) {
            urlBuilder.addQueryParameter("revisionId", book.revisionId)
        }
        onProgress(app.bookdock.android.model.BookExportProgress.Waiting)
        val req = Request.Builder().url(urlBuilder.build()).get().build()
        executeReaderRaw(req) { resp ->
            val total = resp.body?.contentLength()?.takeIf { it > 0L }
            onProgress(app.bookdock.android.model.BookExportProgress.Downloading(0L, total))
            val disposition = resp.header("Content-Disposition")
            val parsedName = disposition?.let {
                Regex("""filename\*=UTF-8''([^;]+)""", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)
            }?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }
                ?.takeIf { it.isNotBlank() }
            val fallbackName = "${book.title.ifBlank { "book" }}.$format"
            destination.parentFile?.mkdirs()
            val body = resp.body ?: throw ServerException.InvalidResponse("empty_export_body")
            var loaded = 0L
            var lastReported = 0L
            val buffer = ByteArray(65_536)
            body.byteStream().use { input ->
                FileOutputStream(destination).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        loaded += read
                        if (loaded - lastReported >= 65_536L) {
                            lastReported = loaded
                            onProgress(app.bookdock.android.model.BookExportProgress.Downloading(loaded, total))
                        }
                    }
                }
            }
            onProgress(app.bookdock.android.model.BookExportProgress.Downloading(loaded, total ?: loaded.takeIf { it > 0L }))
            parsedName ?: fallbackName
        }
    }

    suspend fun bookShare(
        versionId: String,
        libraryId: String? = null,
    ): app.bookdock.android.model.BookShareLink? = withContext(Dispatchers.IO) {
        val url = apiUrl("book-shares", "books", versionId).newBuilder().apply {
            if (!libraryId.isNullOrBlank()) addQueryParameter("libraryId", libraryId)
        }.build()
        val root = getJson(url)
        val data = root.optJSONObject("data") ?: return@withContext null
        parseBookShareLink(data)
    }

    suspend fun createBookShare(
        versionId: String,
        libraryId: String? = null,
        duration: app.bookdock.android.model.BookShareDuration,
        replace: Boolean,
    ): app.bookdock.android.model.BookShareLink = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("duration", duration.rawValue)
            .put("replace", replace)
            .apply {
                if (!libraryId.isNullOrBlank()) put("libraryId", libraryId)
            }
        val root = postJson(apiUrl("book-shares", "books", versionId), payload.toString())
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
        parseBookShareLink(data) ?: throw ServerException.InvalidResponse()
    }

    suspend fun revokeBookShare(versionId: String, libraryId: String? = null) = withContext(Dispatchers.IO) {
        val url = apiUrl("book-shares", "books", versionId).newBuilder().apply {
            if (!libraryId.isNullOrBlank()) addQueryParameter("libraryId", libraryId)
        }.build()
        deleteJson(url)
    }

    fun resolveShareUrl(rawUrl: String): String {
        val parsed = rawUrl.toHttpUrlOrNull()
        if (parsed != null) return parsed.toString()
        return baseUrl.resolve(rawUrl)?.toString() ?: rawUrl
    }

    suspend fun listTrashBooks(): List<ServerBook> = withContext(Dispatchers.IO) {
        val all = mutableListOf<ServerBook>()
        var page = 1
        while (page <= 100) {
            val url = apiUrl("books").newBuilder()
                .addQueryParameter("page", page.toString())
                .addQueryParameter("pageSize", "50")
                .addQueryParameter("trash", "1")
                .build()
            val root = getJson(url)
            val (books, hasMore) = parseBookListPage(root, page, 50, sharedLibraryId = null)
            all.addAll(books)
            if (!hasMore || books.isEmpty()) break
            page++
        }
        all.sortedByDescending { it.deletedAtMs ?: 0L }
    }

    suspend fun moveBookToTrash(bookId: String, deleteReadingData: Boolean = false): String? = withContext(Dispatchers.IO) {
        val url = apiUrl("books", bookId).newBuilder()
            .addQueryParameter("deleteUserData", if (deleteReadingData) "true" else "false")
            .build()
        val root = deleteJson(url)
        root.optJSONObject("undo")?.stringOrNull("token")
    }

    suspend fun restoreBookFromTrash(bookId: String) = withContext(Dispatchers.IO) {
        postJson(apiUrl("books", bookId, "restore"), "{}")
        Unit
    }

    suspend fun permanentlyDeleteBook(bookId: String, expectedDeletedAtMs: Long) = withContext(Dispatchers.IO) {
        val url = apiUrl("books", bookId, "permanent").newBuilder()
            .addQueryParameter("expectedDeletedAt", expectedDeletedAtMs.toString())
            .build()
        executeRaw(Request.Builder().url(url).delete().build()) { Unit }
    }

    suspend fun readerOpen(
        bookId: String,
        cachedRevisionId: String? = null,
        metadataOnly: Boolean = false,
        expectedRevision: String? = null,
    ): ReaderOpenResponse? {
        val url = readerOpeningUrl(bookId, cachedRevisionId, metadataOnly)
        val key = synchronized(warmOpeningLock) {
            if (!metadataOnly) {
                val candidate = warmedOpening
                warmedOpening = null
                val warm = candidate?.takeIf {
                    it.url == url && it.expectedRevision == expectedRevision &&
                        System.nanoTime() - it.fetchedAtNanos < TimeUnit.SECONDS.toNanos(45)
                }?.response
                if (warm != null) return warm
            }
            OpeningRead(url, openingGenerations[bookId] ?: 0L)
        }
        if (System.currentTimeMillis() < readerOpenUnavailableUntilMs) return null
        val priority = if (metadataOnly) ReaderRequestScheduler.Priority.BACKGROUND else ReaderRequestScheduler.Priority.FOREGROUND
        return readerRequests.read(key, priority) { fetchReaderOpen(bookId, url) }
    }

    internal suspend fun prefetchReaderOpen(
        bookId: String,
        cachedRevisionId: String?,
        expectedRevision: String?,
    ) {
        if (System.currentTimeMillis() < readerOpenUnavailableUntilMs) return
        val url = readerOpeningUrl(bookId, cachedRevisionId, metadataOnly = false)
        val candidate = WarmedOpening(bookId, url, expectedRevision)
        val key = synchronized(warmOpeningLock) {
            warmedOpening = candidate
            OpeningRead(url, openingGenerations[bookId] ?: 0L)
        }
        try {
            readerRequests.read(key, ReaderRequestScheduler.Priority.BACKGROUND) {
                val response = fetchReaderOpen(bookId, url)
                synchronized(warmOpeningLock) {
                    if (warmedOpening === candidate && response != null) {
                        candidate.response = response
                        candidate.fetchedAtNanos = System.nanoTime()
                    }
                }
                response
            }
        } finally {
            synchronized(warmOpeningLock) {
                if (warmedOpening === candidate && candidate.response == null) warmedOpening = null
            }
        }
    }

    internal fun invalidateWarmedOpening(bookId: String? = null) {
        synchronized(warmOpeningLock) {
            if (bookId != null) openingGenerations[bookId] = (openingGenerations[bookId] ?: 0L) + 1
            if (bookId == null || warmedOpening?.bookId == bookId) warmedOpening = null
        }
    }

    private fun readerOpeningUrl(bookId: String, cachedRevisionId: String?, metadataOnly: Boolean): HttpUrl {
        val activeUserId = synchronized(authLock) {
            if (invalidated) null else account?.userId
        } ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        return apiUrl("books", bookId, "reader", "open").newBuilder()
            .addQueryParameter("expectedUserId", activeUserId)
            .apply {
                if (!cachedRevisionId.isNullOrEmpty()) addQueryParameter("cachedRevisionId", cachedRevisionId)
                if (metadataOnly) addQueryParameter("metadataOnly", "1")
            }
            .build()
    }

    private suspend fun fetchReaderOpen(bookId: String, url: HttpUrl): ReaderOpenResponse? =
        try {
            val root = getReaderJson(url)
            val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
            val bookObj = data.optJSONObject("book") ?: throw ServerException.InvalidResponse()
            val progressObj = data.optJSONObject("progress")
            val pubObj = data.optJSONObject("publication")
            val mode = pubObj?.optString("mode") ?: throw ServerException.InvalidResponse("missing_publication_mode")
            val manifestObj = pubObj.optJSONObject("manifest")
            val initialEntry = pubObj.optJSONObject("initialEntry")
            val book = parseServerBook(bookObj)
            if (book.id != bookId || book.revisionId.isNullOrBlank()) {
                throw ServerException.InvalidResponse("opening_book_mismatch")
            }
            val metadataOnly = url.queryParameter("metadataOnly") == "1"
            val validDelivery = when (mode) {
                "metadata" -> metadataOnly
                "file" -> !metadataOnly
                "cached" -> !metadataOnly && url.queryParameter("cachedRevisionId") == book.revisionId
                "manifest" -> !metadataOnly && manifestObj?.optString("bookId") == bookId &&
                    manifestObj.optString("revisionId") == book.revisionId
                else -> false
            }
            if (!validDelivery) throw ServerException.InvalidResponse("opening_publication_mismatch")
            val useFile = mode == "manifest" && manifestObj?.optInt("formatVersion", 1) != 1
            val replacementsArray = data.optJSONArray("replacements")
            val replacementsJson = if (replacementsArray != null) {
                for (index in 0 until replacementsArray.length()) {
                    val rule = replacementsArray.optJSONObject(index)
                        ?: throw ServerException.InvalidResponse("invalid_replacement_rule")
                    if (rule.opt("id") !is String || rule.opt("matchType") !is String || rule.opt("enabled") !is Boolean) {
                        throw ServerException.InvalidResponse("invalid_replacement_rule")
                    }
                }
                replacementsArray.toString()
            } else null
            ReaderOpenResponse(
                book = book,
                progress = progressObj?.let { parseProgress(it) },
                publicationMode = if (useFile) "file" else mode,
                manifestJson = manifestObj?.toString(),
                initialEntryPath = initialEntry?.stringOrNull("path"),
                initialEntryMime = initialEntry?.stringOrNull("mediaType")
                    ?: initialEntry?.stringOrNull("mime"),
                initialEntryMarkup = initialEntry?.optJSONObject("data")?.let { markup ->
                    JSONObject().put("data", markup).toString()
                },
                initialEntryBase64 = initialEntry?.stringOrNull("dataBase64")
                    ?: initialEntry?.stringOrNull("base64"),
                replacementsJson = replacementsJson,
            )
        } catch (e: ServerException.Api) {
            // Bare 404 (no structured error code) means older server without /reader/open.
            if (e.httpStatus == 404 && e.code == null) {
                readerOpenUnavailableUntilMs = System.currentTimeMillis() + 60_000L
                null
            } else {
                throw e
            }
        }

    suspend fun readerManifest(bookId: String, revisionId: String): String? = withContext(Dispatchers.IO) {
        val url = apiUrl("books", bookId, "reader", "manifest").newBuilder()
            .addQueryParameter("revisionId", revisionId)
            .build()
        readerRequests.read(ManifestRead(url), ReaderRequestScheduler.Priority.FOREGROUND) {
            try {
                val root = getReaderJson(url)
                val data = root.optJSONObject("data") ?: return@read null
                if (data.optInt("formatVersion", 1) != 1) return@read null
                data.toString()
            } catch (e: ServerException.Api) {
                if ((e.httpStatus == 404 && e.code == null) || e.httpStatus == 415) null else throw e
            }
        }
    }

    internal suspend fun readerEntry(
        bookId: String,
        revisionId: String,
        path: String,
        background: Boolean = false,
        cacheGeneration: Long? = null,
        cached: () -> PublicationEntryBytes? = { null },
        store: (PublicationEntryBytes) -> Unit = {},
    ): PublicationEntryBytes {
        val key = EntryRead(bookId, revisionId, path, cacheGeneration)
        val priority = if (background) ReaderRequestScheduler.Priority.BACKGROUND else ReaderRequestScheduler.Priority.FOREGROUND
        return readerRequests.read(key, priority) {
            cached()?.let { return@read it }
            val url = apiUrl("books", bookId, "reader", "entry").newBuilder()
                .addQueryParameter("revisionId", revisionId)
                .addQueryParameter("path", path)
                .build()
            val entry = executeReaderRaw(Request.Builder().url(url).get().build()) { response ->
                val mime = response.header("Content-Type")?.substringBefore(';')?.trim()
                    ?: "application/octet-stream"
                PublicationEntryBytes(mime, response.body?.bytes() ?: ByteArray(0))
            }
            store(entry)
            entry
        }
    }

    /**
     * Builds an authenticated streaming request for an oversized remote publication media entry.
     * Mirrors iOS `BookDockServer.publicationPlayerItem`.
     */
    fun publicationMediaRequest(
        bookId: String,
        revisionId: String,
        manifestJson: String,
        entryIndex: Int,
    ): PublicationMediaRequest? {
        val activeAccount = account ?: return null
        if (entryIndex < 0) return null
        val entries = try {
            JSONObject(manifestJson).optJSONArray("entries")
        } catch (_: JSONException) {
            return null
        } ?: return null
        if (entryIndex >= entries.length()) return null
        val entry = entries.optJSONObject(entryIndex) ?: return null
        val path = entry.optString("path").takeIf { it.isNotBlank() } ?: return null
        val mediaType = entry.optString("mediaType").takeIf { it.isNotBlank() } ?: return null
        if (!mediaType.startsWith("audio/", ignoreCase = true) && !mediaType.startsWith("video/", ignoreCase = true)) {
            return null
        }
        val url = apiUrl("books", bookId, "reader", "media").newBuilder()
            .addQueryParameter("revisionId", revisionId)
            .addQueryParameter("path", path)
            .build()
        val headers = cookies.session(activeAccount)?.let { session ->
            mapOf("Cookie" to "bd_token=${session.token}")
        } ?: emptyMap()
        return PublicationMediaRequest(
            url = url.toString(),
            headers = headers,
            mimeType = mediaType,
        )
    }

    suspend fun searchPublication(
        bookId: String,
        revisionId: String,
        parameters: JSONObject,
        onEventLine: (String) -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        val payload = JSONObject(parameters.toString()).put("revisionId", revisionId)
        val url = apiUrl("books", bookId, "reader", "search")
        val request = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeReaderRaw(request, allowPlainNotFound = true) { resp ->
            if (resp.code == 404) return@executeReaderRaw false
            val source = resp.body?.source() ?: return@executeReaderRaw true
            while (!source.exhausted()) {
                val line = source.readUtf8Line() ?: break
                if (line.isBlank()) continue
                val event = try {
                    JSONObject(line)
                } catch (_: JSONException) {
                    throw ServerException.InvalidResponse("invalid_search_event")
                }
                val eventRevision = event.optString("revisionId")
                if (eventRevision.isNotEmpty() && eventRevision != revisionId) {
                    throw ServerException.Api(409, "REVISION_CHANGED", "Search revision changed")
                }
                onEventLine(line)
                if (event.optString("type") == "terminal") break
            }
            true
        }
    }

    suspend fun downloadBookRange(
        bookId: String,
        revisionId: String,
        offset: Long,
        length: Int,
    ): ByteArray? = withContext(Dispatchers.IO) {
        val end = offset + length - 1
        val url = apiUrl("books", bookId, "file").newBuilder()
            .addQueryParameter("reader", "1")
            .addQueryParameter("revisionId", revisionId)
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Range", "bytes=$offset-$end")
            .get()
            .build()
        executeReaderRaw(req) { response ->
            if (response.code != 206) return@executeReaderRaw null
            response.body?.bytes()
        }
    }

    suspend fun downloadBookFile(
        bookId: String,
        revisionId: String,
        destination: File,
    ) = withContext(Dispatchers.IO) {
        val url = apiUrl("books", bookId, "file").newBuilder()
            .addQueryParameter("reader", "1")
            .addQueryParameter("revisionId", revisionId)
            .build()
        val req = Request.Builder().url(url).get().build()
        executeReaderRaw(req) { response ->
            val body = response.body ?: throw ServerException.InvalidResponse("empty_body")
            val contentType = response.header("Content-Type")?.substringBefore(';')?.trim()
            if (!contentType.equals("application/epub+zip", ignoreCase = true)) {
                throw ServerException.InvalidResponse("invalid_publication_type")
            }
            if (body.contentLength() > MAX_READER_FILE_BYTES) {
                throw ServerException.InvalidResponse("publication_too_large")
            }
            destination.parentFile?.mkdirs()
            var written = 0L
            body.byteStream().use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        written += read
                        if (written > MAX_READER_FILE_BYTES) throw ServerException.InvalidResponse("publication_too_large")
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (written == 0L) throw ServerException.InvalidResponse("empty_download")
        }
    }

    internal suspend fun replacementRules(bookId: String?): JSONArray = withContext(Dispatchers.IO) {
        val url = apiUrl("replacements").newBuilder().apply {
            if (bookId != null) addQueryParameter("bookId", bookId)
        }.build()
        val data = getReaderJson(url).optJSONArray("data") ?: throw ServerException.InvalidResponse()
        for (index in 0 until data.length()) {
            val rule = data.optJSONObject(index) ?: throw ServerException.InvalidResponse()
            if (rule.opt("id") !is String || rule.opt("matchType") !is String || rule.opt("enabled") !is Boolean) {
                throw ServerException.InvalidResponse("invalid_replacement_rule")
            }
        }
        data
    }

    internal suspend fun replacementRuleList(bookId: String?): List<app.bookdock.android.data.device.ReaderReplacementRule> {
        val arr = replacementRules(bookId)
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let(app.bookdock.android.data.device.ReaderReplacementRule::fromJson)?.let(::add)
            }
        }
    }

    internal suspend fun createReplacementRule(
        fields: JSONObject,
    ): app.bookdock.android.data.device.ReaderReplacementRule = withContext(Dispatchers.IO) {
        val obj = postJson(apiUrl("replacements"), fields.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        app.bookdock.android.data.device.ReaderReplacementRule.fromJson(obj) ?: throw ServerException.InvalidResponse()
    }

    internal suspend fun updateReplacementRule(
        id: String,
        fields: JSONObject,
    ): app.bookdock.android.data.device.ReaderReplacementRule = withContext(Dispatchers.IO) {
        val obj = putJson(apiUrl("replacements", id), fields.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        app.bookdock.android.data.device.ReaderReplacementRule.fromJson(obj) ?: throw ServerException.InvalidResponse()
    }

    internal suspend fun deleteReplacementRule(id: String) = withContext(Dispatchers.IO) {
        deleteJson(apiUrl("replacements", id))
        Unit
    }

    internal suspend fun setReplacementOverride(
        id: String,
        bookId: String,
        enabled: Boolean?,
    ): app.bookdock.android.data.device.ReaderReplacementRule = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("bookId", bookId)
            .put("enabled", enabled ?: JSONObject.NULL)
        val obj = putJson(apiUrl("replacements", id, "override"), body.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        app.bookdock.android.data.device.ReaderReplacementRule.fromJson(obj) ?: throw ServerException.InvalidResponse()
    }

    internal suspend fun batchDeleteReplacements(ids: List<String>) = withContext(Dispatchers.IO) {
        postJson(apiUrl("replacements", "batch-delete"), JSONObject().put("ruleIds", JSONArray(ids)).toString())
        Unit
    }

    internal suspend fun reorderReplacements(
        ids: List<String>,
    ): List<app.bookdock.android.data.device.ReaderReplacementRule> = withContext(Dispatchers.IO) {
        val write: (List<String>) -> List<app.bookdock.android.data.device.ReaderReplacementRule> = { order ->
            val data = putJson(
                apiUrl("replacements", "reorder"),
                JSONObject().put("replacementIds", JSONArray(order)).toString(),
            ).optJSONArray("data") ?: throw ServerException.InvalidResponse()
            buildList {
                for (i in 0 until data.length()) {
                    data.optJSONObject(i)?.let(app.bookdock.android.data.device.ReaderReplacementRule::fromJson)?.let(::add)
                }
            }
        }
        try {
            write(ids)
        } catch (e: ServerException.Api) {
            if (e.httpStatus != 404) throw e
            val current = replacementRuleList(null)
            val currentIds = current.filter { it.matchType == "pattern" && it.bookId.isNullOrEmpty() }.map { it.id }
            val reordered = app.bookdock.android.data.ResourceOrderDraft.reordered(currentIds, ids)
            if (reordered == currentIds) current else write(reordered)
        }
    }

    internal suspend fun importReplacements(envelope: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        postJson(apiUrl("replacements", "import"), envelope.toString())
    }

    /**
     * Streams per-rule replacement match counts from the server.
     * Returns `null` only when an older server returns a non-JSON 404, signaling local fallback.
     */
    internal suspend fun countReplacementMatches(
        bookId: String,
        revisionId: String,
        rules: JSONArray,
    ): Pair<Map<String, Int>, Boolean>? = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("revisionId", revisionId)
            .put("rules", rules)
        val url = apiUrl("books", bookId, "reader", "replacement-counts")
        val request = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeReaderRaw(request, allowPlainNotFound = true) { resp ->
            if (resp.code == 404) return@executeReaderRaw null
            val source = resp.body?.source() ?: throw ServerException.InvalidResponse()
            var result: Pair<Map<String, Int>, Boolean>? = null
            while (!source.exhausted()) {
                val line = source.readUtf8Line() ?: break
                if (line.isBlank()) continue
                val event = try {
                    JSONObject(line)
                } catch (_: JSONException) {
                    throw ServerException.InvalidResponse("invalid_replacement_count_event")
                }
                val eventRevision = event.optString("revisionId")
                if (eventRevision.isNotEmpty() && eventRevision != revisionId) {
                    throw ServerException.Api(409, "REVISION_CHANGED", "Revision changed")
                }
                if (event.optString("type") == "progress") continue
                if (event.optString("type") != "terminal" || result != null) {
                    throw ServerException.InvalidResponse("invalid_replacement_count_event")
                }
                val status = event.optString("status")
                if (status == "canceled") throw kotlinx.coroutines.CancellationException()
                val complete = status == "complete"
                val counts = if (complete) {
                    val countsObj = event.optJSONObject("counts")
                    buildMap {
                        countsObj?.keys()?.forEach { key ->
                            put(key, countsObj.optInt(key, 0))
                        }
                    }
                } else {
                    emptyMap()
                }
                result = counts to complete
                break
            }
            result ?: throw ServerException.InvalidResponse()
        }
    }

    internal suspend fun tocRules(): List<app.bookdock.android.data.device.InstanceTocRule> = withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("toc-rules")).optJSONArray("data") ?: throw ServerException.InvalidResponse()
        buildList {
            for (i in 0 until data.length()) {
                data.optJSONObject(i)?.let(app.bookdock.android.data.device.InstanceTocRule::fromJson)?.let(::add)
            }
        }
    }

    internal suspend fun createTocRule(
        name: String,
        patterns: List<app.bookdock.android.data.device.DeviceTocPattern>,
        enabled: Boolean = true,
        availability: String? = null,
        deviceRuleId: String? = null,
    ): app.bookdock.android.data.device.InstanceTocRule = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("name", name)
            .put("enabled", enabled)
            .put("patterns", JSONArray().apply { patterns.forEach { put(it.toJson()) } })
            .apply {
                if (availability != null) put("availability", availability)
                if (deviceRuleId != null) put("deviceRuleId", deviceRuleId)
            }
        val obj = postJson(apiUrl("toc-rules"), body.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        app.bookdock.android.data.device.InstanceTocRule.fromJson(obj) ?: throw ServerException.InvalidResponse()
    }

    internal suspend fun updateTocRule(
        id: String,
        fields: JSONObject,
    ): app.bookdock.android.data.device.InstanceTocRule = withContext(Dispatchers.IO) {
        val obj = putJson(apiUrl("toc-rules", id), fields.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        app.bookdock.android.data.device.InstanceTocRule.fromJson(obj) ?: throw ServerException.InvalidResponse()
    }

    internal suspend fun deleteTocRule(id: String) = withContext(Dispatchers.IO) {
        deleteJson(apiUrl("toc-rules", id))
        Unit
    }

    internal suspend fun seedTocRules(): List<app.bookdock.android.data.device.InstanceTocRule> = withContext(Dispatchers.IO) {
        val data = postJson(apiUrl("toc-rules", "seed"), "{}").optJSONArray("data")
            ?: throw ServerException.InvalidResponse()
        buildList {
            for (i in 0 until data.length()) {
                data.optJSONObject(i)?.let(app.bookdock.android.data.device.InstanceTocRule::fromJson)?.let(::add)
            }
        }
    }

    internal suspend fun batchDeleteTocRules(ids: List<String>) = withContext(Dispatchers.IO) {
        postJson(apiUrl("toc-rules", "batch-delete"), JSONObject().put("ruleIds", JSONArray(ids)).toString())
        Unit
    }

    internal suspend fun reorderTocRules(ids: List<String>): List<app.bookdock.android.data.device.InstanceTocRule> = withContext(Dispatchers.IO) {
        val write: (List<String>) -> List<app.bookdock.android.data.device.InstanceTocRule> = { order ->
            val data = putJson(
                apiUrl("toc-rules", "reorder"),
                JSONObject().put("tocRuleIds", JSONArray(order)).toString(),
            ).optJSONArray("data") ?: throw ServerException.InvalidResponse()
            buildList {
                for (i in 0 until data.length()) {
                    data.optJSONObject(i)?.let(app.bookdock.android.data.device.InstanceTocRule::fromJson)?.let(::add)
                }
            }
        }
        try {
            write(ids)
        } catch (e: ServerException.Api) {
            if (e.httpStatus != 404) throw e
            val current = tocRules()
            val currentIds = current.map { it.id }
            val reordered = app.bookdock.android.data.ResourceOrderDraft.reordered(currentIds, ids)
            if (reordered == currentIds) current else write(reordered)
        }
    }

    internal suspend fun importTocRules(envelope: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        postJson(apiUrl("toc-rules", "import"), envelope.toString())
    }

    internal suspend fun rebuildServerToc(
        bookId: String,
        libraryId: String? = null,
        workId: String? = null,
        linkId: String? = null,
        preview: Boolean,
        fields: JSONObject,
    ): JSONObject = withContext(Dispatchers.IO) {
        val action = if (preview) "toc-preview" else "re-toc"
        val url = if (libraryId != null && workId != null && linkId != null) {
            apiUrl("libraries", libraryId, "books", workId, "versions", linkId, action)
        } else {
            apiUrl("books", bookId, action)
        }
        return@withContext postJson(url, fields.toString()).optJSONObject("data") ?: JSONObject()
    }

    suspend fun getProgress(bookId: String, background: Boolean = false): ReadingProgress? {
        val activeUserId = account?.userId ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val url = apiUrl("progress", bookId).newBuilder()
            .addQueryParameter("expectedUserId", activeUserId)
            .build()
        val priority = if (background) ReaderRequestScheduler.Priority.BACKGROUND else ReaderRequestScheduler.Priority.FOREGROUND
        return readerRequests.read(ProgressRead(url), priority) {
            val root = getReaderJson(url)
            root.optJSONObject("data")?.let(::parseProgress)
        }
    }

    suspend fun putProgress(
        bookId: String,
        revisionId: String,
        cfi: String,
        contentCfi: String?,
        fraction: Double?,
        chapter: String?,
        expectedUpdatedAtMs: Long?,
        requestId: String,
    ): ReadingProgress = withContext(Dispatchers.IO) {
        invalidateWarmedOpening(bookId)
        val activeUserId = account?.userId ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val payload = JSONObject().apply {
            put("expectedUserId", activeUserId)
            put("revisionId", revisionId)
            put("cfi", cfi)
            if (!contentCfi.isNullOrEmpty()) put("contentCfi", contentCfi)
            if (fraction != null) {
                put("fraction", fraction)
                put("percent", (fraction * 100.0).coerceIn(0.0, 100.0))
            }
            if (!chapter.isNullOrEmpty()) put("chapter", chapter)
            if (expectedUpdatedAtMs != null) {
                put("expectedUpdatedAt", expectedUpdatedAtMs)
            } else {
                put("expectedUpdatedAt", JSONObject.NULL)
            }
            put("requestId", requestId)
        }
        try {
            val root = putJson(apiUrl("progress", bookId), payload.toString())
            val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
            parseProgress(data)
        } finally {
            // A fetch started during the write may still carry the previous position.
            invalidateWarmedOpening(bookId)
        }
    }

    suspend fun readingMarks(bookId: String, background: Boolean = false): List<ReaderMark> {
        val url = apiUrl("annotations", "book", bookId)
        val priority = if (background) ReaderRequestScheduler.Priority.BACKGROUND else ReaderRequestScheduler.Priority.FOREGROUND
        return readerRequests.read(AnnotationsRead(url), priority) {
            val arr = getReaderJson(url).optJSONArray("data") ?: throw ServerException.InvalidResponse()
            buildList {
                val ids = mutableSetOf<String>()
                for (i in 0 until arr.length()) {
                    val mark = arr.optJSONObject(i)?.let(ReaderMark::fromJson)
                        ?: throw ServerException.InvalidResponse("invalid_annotation")
                    if (!ids.add(mark.id)) throw ServerException.InvalidResponse("duplicate_annotation")
                    add(mark.copy(clientId = null))
                }
            }
        }
    }

    suspend fun ideaSharing(bookId: String, revisionId: String? = null): ReaderIdeaSharing {
        val data = getReaderJson(apiUrl("ideas", "book", bookId, "composer")).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        val revisionMatches = revisionId.isNullOrBlank() || data.optString("revisionId") == revisionId
        val canShare = data.optBoolean("eligible") && data.optBoolean("sourceReadable") && revisionMatches
        val default = ReaderVisibility.fromRaw(data.optString("defaultVisibility"))
        return ReaderIdeaSharing(canShare, if (canShare) default ?: ReaderVisibility.PRIVATE else ReaderVisibility.PRIVATE)
    }

    suspend fun uploadIdeaImage(
        bookId: String, target: String?, draft: String, image: ReaderContentImage, file: java.io.File,
    ): ReaderContentImage = uploadContentImage("idea", bookId, target, draft, image, file)

    suspend fun uploadContentImage(
        domain: String, bookId: String, target: String?, draft: String, image: ReaderContentImage, file: java.io.File,
    ): ReaderContentImage = withContext(Dispatchers.IO) {
        val url = apiUrl("content-files").newBuilder().addQueryParameter("domain", domain)
            .addQueryParameter("kind", "image").addQueryParameter("draftId", draft)
            .addQueryParameter("bookVersionId", bookId)
            .apply { if (target != null) addQueryParameter("targetId", target) }.build()
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", image.name, file.readBytes().toRequestBody(image.mimeType.toMediaType())).build()
        executeJson(Request.Builder().url(url).post(body).build()).optJSONObject("data")
            ?.let(ReaderContentImage::fromJson)?.takeIf { it.url != null && it.id.startsWith("cfile_") }
            ?: throw ServerException.InvalidResponse()
    }

    suspend fun cancelImageDraft(id: String) = withContext(Dispatchers.IO) {
        deleteJson(apiUrl("content-files", "drafts", id))
        Unit
    }

    suspend fun ideaImage(id: String): ByteArray = withContext(Dispatchers.IO) {
        executeRaw(Request.Builder().url(apiUrl("content-files", id)).build()) {
            val source = it.body?.source() ?: throw ServerException.InvalidResponse()
            if (source.request(5242881L)) throw ServerException.InvalidResponse()
            source.readByteArray()
        }
    }

    suspend fun readerIdeas(content: ReadingContent.Server, source: ServerBook?): List<ReaderIdea> {
        check(account == content.account)
        val book = source?.takeIf {
            (it.ideaLibraryId ?: it.sharedLibraryId) != null && (it.ideaListingId ?: it.libraryVersionLinkId) != null
        } ?: bookDetail(content.bookId)
        val library = source?.ideaLibraryId ?: source?.sharedLibraryId
            ?: book.ideaLibraryId ?: book.sharedLibraryId ?: return emptyList()
        val listing = source?.ideaListingId ?: source?.libraryVersionLinkId
            ?: book.ideaListingId ?: book.libraryVersionLinkId ?: return emptyList()
        check(account == content.account)
        val url = apiUrl("ideas", "book", content.bookId).newBuilder()
            .addQueryParameter("libraryId", library).addQueryParameter("listingId", listing)
            .addQueryParameter("revisionId", content.revisionId).build()
        val data = getReaderJson(url).getJSONArray("data")
        check(account == content.account)
        return List(data.length()) { ReaderIdea.parse(data.getJSONObject(it), content.account.userId) }
    }

    suspend fun discussion(content: ReadingContent.Server, id: String): IdeaDiscussion {
        check(account == content.account)
        val url = apiUrl("ideas", id).newBuilder().addQueryParameter("revisionId", content.revisionId).build()
        val data = getReaderJson(url).getJSONObject("data")
        check(account == content.account)
        return IdeaDiscussion(ReaderIdea.parse(data.getJSONObject("idea"), content.account.userId),
            data.getJSONArray("comments").objects(), data.getJSONArray("likers").likers())
    }

    suspend fun interact(
        content: ReadingContent.Server, idea: String, action: IdeaAction,
    ): Unit = withContext(Dispatchers.IO) {
        check(account == content.account)
        val root = apiUrl("ideas", idea).newBuilder()
        if (action.comment != null) root.addPathSegment("comments").addPathSegment(action.comment)
        when (action) {
            is IdeaAction.Like -> putJson(root.addPathSegment("like").build(),
                JSONObject().put("liked", action.liked).toString())
            is IdeaAction.Send -> {
                val body = JSONObject().put("body", action.text)
                if (action.comment == null) postJson(root.addPathSegment("comments").build(),
                    body.put("requestId", action.requestId).put("replyToId", action.reply).toString())
                else putJson(root.build(), body.toString())
            }
            is IdeaAction.Delete -> deleteJson(root.build())
        }
        check(account == content.account)
    }

    private fun JSONObject.attachImages(mark: ReaderMark, draftId: String?) {
        mark.images?.let { images ->
            require(images.size <= 20 && images.all { it.url != null })
            put("imageIds", JSONArray(images.map { it.id }))
            if (draftId != null) put("draftId", draftId)
        }
    }

    suspend fun createMark(
        bookId: String,
        revisionId: String,
        mark: ReaderMark,
        requestId: String? = null,
        draftId: String? = null,
    ): ReaderMark = withContext(Dispatchers.IO) {
        val activeUserId = account?.userId ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val body = JSONObject().apply {
            put("expectedUserId", activeUserId)
            put("type", mark.type.rawValue)
            put("revisionId", revisionId)
            put("cfiRange", mark.cfiRange.orEmpty())
            put("text", mark.text)
            put("style", mark.style)
            put("color", mark.color)
            if (mark.cfiAnchor != null) put("cfiAnchor", mark.cfiAnchor)
            if (mark.chapter != null) put("chapter", mark.chapter)
            if (mark.chapterHref != null) put("chapterHref", mark.chapterHref)
            if (mark.contextText != null) put("contextText", mark.contextText)
            if (mark.note != null) put("note", mark.note)
            if (mark.type == ReaderMarkType.NOTE) {
                if (requestId != null) put("requestId", requestId)
                attachImages(mark, draftId)
                put("visibility", mark.visibility?.rawValue ?: "private")
            }
        }
        val data = postJson(apiUrl("annotations", "book", bookId), body.toString())
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        ReaderMark.fromJson(data) ?: throw ServerException.InvalidResponse("invalid_annotation")
    }

    suspend fun editMark(mark: ReaderMark, draftId: String? = null): ReaderMark = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            if (mark.type == ReaderMarkType.NOTE) {
                attachImages(mark, draftId)
                put("note", mark.note.orEmpty())
                if (mark.visibility != null) put("visibility", mark.visibility.rawValue)
            } else {
                put("text", mark.text)
            }
            if (mark.type == ReaderMarkType.HIGHLIGHT) {
                put("style", mark.style)
                put("color", mark.color)
            }
        }
        val data = putJson(apiUrl("annotations", mark.id), body.toString())
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        ReaderMark.fromJson(data) ?: throw ServerException.InvalidResponse("invalid_annotation")
    }

    suspend fun deleteMark(markId: String): CatalogUndoReceipt? = withContext(Dispatchers.IO) {
        val root = deleteJson(apiUrl("annotations", markId))
        CatalogUndoReceipt.fromJson(root.optJSONObject("undo"))
            ?: CatalogUndoReceipt.fromJson(root.optJSONObject("data")?.optJSONObject("undo"))
    }

    suspend fun undoCatalogMutation(token: String) {
        withContext(Dispatchers.IO) { postJson(apiUrl("undo", token), "{}") }
    }

    suspend fun fetchAvatarBytes(avatarKey: String?, avatarUrl: String?): ByteArray? = withContext(Dispatchers.IO) {
        val url = when {
            !avatarKey.isNullOrBlank() -> {
                val parts = avatarKey.split('/')
                if (parts.size == 2 && parts[0].length == 2 && parts[1].isNotBlank()) {
                    apiUrl("avatars", parts[0], parts[1]).newBuilder()
                        .addQueryParameter("size", "static")
                        .build()
                } else {
                    null
                }
            }
            !avatarUrl.isNullOrBlank() && avatarUrl.startsWith("/") -> baseUrl.resolve(avatarUrl)
            else -> null
        } ?: return@withContext null
        try {
            val req = Request.Builder().url(url).get().build()
            executeRaw(req) { response -> response.body?.bytes() }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun fetchArchiveCover(bookId: String, importedUrl: String?, tier: app.bookdock.android.model.CoverTier = app.bookdock.android.model.CoverTier.MEDIUM): ByteArray? {
        val url = if (importedUrl.isNullOrBlank()) apiUrl("archive", "books", bookId, "cover").newBuilder()
            .setQueryParameter("size", tier.wire).build()
            else apiUrl("reading-imports", "cover-proxy").newBuilder().addQueryParameter("url", importedUrl).build()
        return try {
            readerRequests.read(CoverRead(url), ReaderRequestScheduler.Priority.BACKGROUND) {
                executeReaderRaw(Request.Builder().url(url).get().build()) { it.body?.bytes() }
            }
        } catch (_: IOException) {
            null
        }
    }

    suspend fun fetchCoverBytes(
        bookId: String,
        coverUrl: String?,
        tier: app.bookdock.android.model.CoverTier = app.bookdock.android.model.CoverTier.MEDIUM,
    ): ByteArray? {
        val url = if (!coverUrl.isNullOrBlank() && coverUrl.startsWith("/")) {
            baseUrl.resolve(coverUrl) ?: apiUrl("books", bookId, "cover")
        } else {
            apiUrl("books", bookId, "cover")
        }
        val priority = if (tier == app.bookdock.android.model.CoverTier.LARGE) {
            ReaderRequestScheduler.Priority.FOREGROUND
        } else {
            ReaderRequestScheduler.Priority.BACKGROUND
        }
        return try {
            val target = url.newBuilder().setQueryParameter("size", tier.wire).build()
            readerRequests.read(CoverRead(target), priority) {
                executeReaderRaw(Request.Builder().url(target).get().build()) { response -> response.body?.bytes() }
            }
        } catch (error: ServerException.Api) {
            if (error.httpStatus == 404 && error.code == "BOOK_NOT_FOUND") throw error
            null
        } catch (_: IOException) {
            null
        }
    }

    data class UploadedFont(
        val id: String,
        val family: String,
        val scope: String,
    )

    data class FontPreferenceUpdateResult(
        val savedScope: String?,
        val savedPreferences: Map<String, app.bookdock.android.model.FontPreference>?,
    )

    suspend fun readerTheme(cached: ReaderThemeSource?): ReaderThemeSource =
        readerThemeWithStatus(cached).first

    suspend fun readerThemeWithStatus(cached: ReaderThemeSource?): Pair<ReaderThemeSource, Boolean> =
        withContext(Dispatchers.IO) {
            val (settings, fontsData, instanceThemes, allowUserResourceUpload) = coroutineScope {
                val settingsJob = async { readerSettings() }
                val fontsJob = async {
                    try {
                        val entries = getJson(apiUrl("fonts")).optJSONArray("data") ?: JSONArray()
                        val parsedIds = mutableListOf<String>()
                        val parsedNames = mutableMapOf<String, String>()
                        val parsedOwned = mutableSetOf<String>()
                        val parsedInstance = mutableSetOf<String>()
                        for (i in 0 until entries.length()) {
                            val entry = entries.optJSONObject(i) ?: continue
                            val id = entry.stringOrNull("id") ?: continue
                            parsedIds.add(id)
                            entry.stringOrNull("family")?.let { parsedNames[id] = it }
                            val scope = entry.stringOrNull("scope")
                            if (scope == "instance") parsedInstance.add(id)
                            // Server returns per-user `mine` boolean instead of `userId`.
                            if (entry.optBoolean("mine", false)) parsedOwned.add(id)
                        }
                        Pair(listOf(parsedIds, parsedOwned, parsedInstance), parsedNames to true)
                    } catch (e: ServerException) {
                        if (e is ServerException.Api && e.httpStatus == 401) throw e
                        if (!e.isTransportFailure) {
                            Pair(listOf(emptyList<String>(), emptySet<String>(), emptySet<String>()), emptyMap<String, String>() to false)
                        } else {
                            null
                        }
                    }
                }
                val themesJob = async {
                    try {
                        getJson(apiUrl("reading-themes", "instance")).optJSONObject("data")?.toString()
                    } catch (e: ServerException) {
                        if (e.isTransportFailure) cached?.instanceThemes else null
                    }
                }
                val instanceJob = async {
                    try {
                        val instanceData = getJson(apiUrl("auth", "instance")).optJSONObject("data")
                        instanceData?.optBoolean("allowUserResourceUpload", true) ?: (cached?.allowUserResourceUpload ?: true)
                    } catch (e: ServerException) {
                        if (e is ServerException.Api && e.httpStatus == 401) throw e
                        cached?.allowUserResourceUpload ?: true
                    }
                }
                listOf(settingsJob.await(), fontsJob.await(), themesJob.await(), instanceJob.await())
            }
            @Suppress("UNCHECKED_CAST")
            val settingsJson = settings as JSONObject
            val preferencesJson = settingsJson.optJSONObject("fontPreferences") ?: JSONObject()
            val fontPreferences = parseFontPreferences(preferencesJson)
            val hidden = fontPreferences.filterValues { it.enabled == false }.keys
            val accountFontOrder = settingsJson.optJSONArray("fontOrder")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            }.orEmpty()
            @Suppress("UNCHECKED_CAST")
            val parsedFonts = fontsData as? Pair<List<Collection<String>>, Pair<Map<String, String>, Boolean>>
            val fontIds = parsedFonts?.first?.get(0)?.toList() ?: cached?.availableFonts.orEmpty()
            val ownedIds = parsedFonts?.first?.get(1)?.toSet() ?: cached?.ownedAccountFontIDs.orEmpty()
            val instanceIds = parsedFonts?.first?.get(2)?.toSet() ?: cached?.instanceFontIDs.orEmpty()
            val fontNames = parsedFonts?.second?.first ?: cached?.availableFontNames.orEmpty()
            val fontsFetched = parsedFonts?.second?.second ?: false
            val source = ReaderThemeSource(
                readingConfig = settingsJson.stringOrNull("readingConfig"),
                customThemes = settingsJson.stringOrNull("customThemes"),
                instanceThemes = instanceThemes as String?,
                availableFonts = fontIds,
                hiddenFontIDs = hidden,
                availableFontNames = fontNames,
                ownedAccountFontIDs = ownedIds,
                instanceFontIDs = instanceIds,
                fontPreferences = fontPreferences,
                accountFontOrder = accountFontOrder,
                allowUserResourceUpload = allowUserResourceUpload as Boolean,
            )
            source to fontsFetched
        }

    suspend fun uploadFont(file: java.io.File, filename: String, mime: String): UploadedFont =
        withContext(Dispatchers.IO) {
            val url = apiUrl("fonts")
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", filename, file.asRequestBody(mime.toMediaType()))
                .build()
            val data = executeJson(Request.Builder().url(url).post(body).build()).optJSONObject("data")
                ?: throw ServerException.InvalidResponse()
            UploadedFont(
                id = data.stringOrNull("id") ?: throw ServerException.InvalidResponse(),
                family = data.stringOrNull("family") ?: filename.substringBeforeLast('.'),
                scope = data.stringOrNull("scope") ?: "user",
            )
        }

    suspend fun deleteFont(id: String) = withContext(Dispatchers.IO) {
        if (!Regex("^[A-Za-z0-9_-]{1,100}$").matches(id)) {
            throw ServerException.InvalidResponse("invalid_font_id")
        }
        deleteJson(apiUrl("fonts", id))
        Unit
    }

    suspend fun updateFontOrder(ids: List<String>) = withContext(Dispatchers.IO) {
        val userId = account?.userId ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val route = apiUrl("settings").newBuilder().addQueryParameter("expectedUserId", userId).build()
        val payload = JSONObject().put("fontOrder", JSONArray(ids))
        putJson(route, payload.toString())
        Unit
    }

    suspend fun updateFontPreference(
        id: String,
        displayName: String? = null,
        enabled: Boolean? = null,
        scope: String? = null,
        onScopeSaved: ((String) -> Unit)? = null,
    ): FontPreferenceUpdateResult = fontPreferenceMutex.withLock {
        withContext(Dispatchers.IO) {
            val userId = account?.userId ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
            val savedScope = if (scope != null) {
                val body = JSONObject().put("scope", scope)
                val resp = patchJson(apiUrl("fonts", id, "scope"), body.toString())
                val resolved = resp.optJSONObject("data")?.stringOrNull("scope") ?: scope
                onScopeSaved?.invoke(resolved)
                resolved
            } else {
                null
            }
            val savedPrefs = if (displayName != null || enabled != null) {
                val settings = readerSettings()
                val prefs = settings.optJSONObject("fontPreferences") ?: JSONObject()
                val entry = prefs.optJSONObject(id) ?: JSONObject()
                if (displayName != null) {
                    if (displayName.isBlank()) entry.remove("displayName") else entry.put("displayName", displayName)
                }
                if (enabled != null) entry.put("enabled", enabled)
                prefs.put(id, entry)
                val route = apiUrl("settings").newBuilder().addQueryParameter("expectedUserId", userId).build()
                val updated = putJson(route, JSONObject().put("fontPreferences", prefs).toString())
                parseFontPreferences(updated.optJSONObject("data")?.optJSONObject("fontPreferences") ?: prefs)
            } else {
                null
            }
            FontPreferenceUpdateResult(savedScope = savedScope, savedPreferences = savedPrefs)
        }
    }

    suspend fun downloadFontExport(ids: List<String>, targetDir: java.io.File): Pair<String, java.io.File> =
        withContext(Dispatchers.IO) {
            targetDir.mkdirs()
            if (ids.size == 1) {
                val id = ids.first()
                val url = apiUrl("fonts", id, "file").newBuilder().addQueryParameter("download", "1").build()
                executeRaw(Request.Builder().url(url).get().build()) { response ->
                    val rawName = parseContentDispositionFilename(response.header("Content-Disposition"))
                        ?: "$id.font"
                    val safeName = if (rawName in setOf(".", "..") || rawName.isBlank()) "$id.font" else rawName
                    val itemDir = java.io.File(targetDir, java.util.UUID.randomUUID().toString()).apply { mkdirs() }
                    val out = java.io.File(itemDir, safeName)
                    response.body?.byteStream()?.use { input ->
                        out.outputStream().buffered().use { output -> input.copyTo(output) }
                    } ?: throw ServerException.InvalidResponse("empty_font_export")
                    safeName to out
                }
            } else {
                val payload = JSONObject().put("ids", JSONArray(ids)).toString()
                    .toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url(apiUrl("fonts", "export")).post(payload).build()
                executeRaw(req) { response ->
                    val name = "bookdock-fonts.zip"
                    val out = java.io.File(targetDir, name)
                    response.body?.byteStream()?.use { input ->
                        out.outputStream().buffered().use { output -> input.copyTo(output) }
                    } ?: throw ServerException.InvalidResponse("empty_font_export")
                    name to out
                }
            }
        }

    private fun parseFontPreferences(obj: JSONObject): Map<String, app.bookdock.android.model.FontPreference> =
        buildMap {
            obj.keys().forEach { id ->
                app.bookdock.android.model.FontPreference.fromJson(obj.optJSONObject(id))
                    ?.let { put(id, it) }
            }
        }

    internal fun parseContentDispositionFilename(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val utf8Match = Regex("filename\\*\\s*=\\s*UTF-8''([^;]+)", RegexOption.IGNORE_CASE).find(header)
        if (utf8Match != null) {
            val decoded = runCatching {
                java.net.URLDecoder.decode(utf8Match.groupValues[1].trim(), "UTF-8")
            }.getOrNull()
            if (!decoded.isNullOrBlank()) {
                return decoded.substringAfterLast('/').substringAfterLast('\\')
            }
        }
        val quotedMatch = Regex("filename\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(header)
        if (quotedMatch != null) {
            return quotedMatch.groupValues[1].substringAfterLast('/').substringAfterLast('\\')
                .takeIf { it.isNotBlank() }
        }
        val plainMatch = Regex("filename\\s*=\\s*([^;]+)", RegexOption.IGNORE_CASE).find(header)
        return plainMatch?.groupValues?.get(1)?.trim()
            ?.substringAfterLast('/')?.substringAfterLast('\\')
            ?.takeIf { it.isNotBlank() }
    }

    suspend fun patchReaderPreset(presetId: String, patch: JSONObject): String = updateReadingConfig { config ->
        if (!ReaderThemeSource.applyPresetPatch(config, presetId, patch)) {
            throw ServerException.InvalidResponse("missing_reader_preset")
        }
    }

    suspend fun updateReadingConfig(edit: (JSONObject) -> Unit): String = withContext(Dispatchers.IO) {
        val userId = account?.userId ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val route = apiUrl("settings").newBuilder().addQueryParameter("expectedUserId", userId).build()
        repeat(3) { attempt ->
            val previous = readerSettings().stringOrNull("readingConfig")
            val config = previous?.let(::JSONObject) ?: JSONObject().put("global", JSONObject())
            edit(config)
            val payload = JSONObject()
                .put("expectedReadingConfig", previous ?: JSONObject.NULL)
                .put("readingConfig", config.toString())
            try {
                return@withContext putJson(route, payload.toString()).optJSONObject("data")
                    ?.stringOrNull("readingConfig") ?: throw ServerException.InvalidResponse()
            } catch (e: ServerException.Api) {
                if (e.code != "READING_CONFIG_CONFLICT" || attempt == 2) throw e
            }
        }
        error("Unreachable retry state")
    }

    suspend fun readerThemeResource(kind: String, id: String): PublicationEntryBytes = withContext(Dispatchers.IO) {
        val url = when (kind) {
            "image" -> apiUrl("reading-themes", "assets", id)
            "font" -> apiUrl("fonts", id, "file")
            else -> throw ServerException.InvalidResponse("invalid_theme_resource")
        }
        val maxBytes = if (kind == "image") 20L * 1024 * 1024 else 100L * 1024 * 1024
        executeRaw(Request.Builder().url(url).get().build()) { response ->
            val mime = response.header("Content-Type")?.substringBefore(';')?.trim()
            val supported = when (kind) {
                "image" -> mime in setOf("image/png", "image/jpeg", "image/webp")
                else -> mime in setOf("font/ttf", "font/otf", "font/woff", "font/woff2")
            }
            val body = response.body ?: throw ServerException.InvalidResponse("empty_theme_resource")
            val input = body.source()
            if (!supported || body.contentLength() > maxBytes || input.request(maxBytes + 1)) {
                throw ServerException.InvalidResponse("invalid_theme_resource")
            }
            val bytes = input.readByteArray()
            if (bytes.isEmpty()) throw ServerException.InvalidResponse("empty_theme_resource")
            PublicationEntryBytes(requireNotNull(mime), bytes)
        }
    }

    // --- Reading Theme Library & Assets (mirroring iOS ReadingResources.swift) ---

    suspend fun currentInstanceThemes(): JSONObject = withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("reading-themes", "instance")).optJSONObject("data")
            ?: throw ServerException.InvalidResponse("missing_instance_themes")
        data
    }

    suspend fun uploadThemeAsset(
        file: File,
        mime: String,
        assetId: String,
        fileName: String = file.name,
    ): String = withContext(Dispatchers.IO) {
        if (mime !in setOf("image/jpeg", "image/png", "image/webp")) {
            throw ServerException.InvalidResponse("unsupported_theme_asset")
        }
        val safeName = fileName.map { ch ->
            if (ch == '"' || ch == '\\' || ch == '\r' || ch == '\n') '_' else ch
        }.joinToString("").ifBlank { "asset.bin" }
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("assetId", assetId)
            .addFormDataPart("file", safeName, file.asRequestBody(mime.toMediaType()))
            .build()
        val data = executeJson(Request.Builder().url(apiUrl("reading-themes", "assets")).post(body).build())
            .optJSONObject("data") ?: throw ServerException.InvalidResponse("missing_uploaded_asset")
        data.stringOrNull("assetId") ?: throw ServerException.InvalidResponse("missing_uploaded_asset_id")
    }

    suspend fun deleteThemeAsset(id: String) = withContext(Dispatchers.IO) {
        deleteJson(apiUrl("reading-themes", "assets", id))
        Unit
    }

    suspend fun publishInstanceThemes(items: List<JSONObject>) = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("items", JSONArray(items))
        postJson(apiUrl("reading-themes", "instance"), payload.toString())
        Unit
    }

    suspend fun deleteInstanceThemeItem(apiKind: String, id: String) = withContext(Dispatchers.IO) {
        deleteJson(apiUrl("reading-themes", "instance", apiKind, id))
        Unit
    }

    suspend fun updateThemeOrder(
        kind: String,
        ids: List<String>,
        expectedAccount: ServerAccount,
        defaultsRaw: String? = null,
        normalizeLegacy: ((String) -> String)? = null,
    ) {
        if (account != expectedAccount) throw CancellationException("Account changed")
        try {
            editAccountThemes(
                expectedAccount = expectedAccount,
                defaultsRaw = defaultsRaw,
                normalizeLegacy = normalizeLegacy,
            ) { library ->
                val arr = library.optJSONArray(kind) ?: JSONArray()
                val byId = LinkedHashMap<String, JSONObject>(arr.length())
                val current = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                    byId.putIfAbsent(id, item)
                    current.add(id)
                }
                val reordered = app.bookdock.android.data.ResourceOrderDraft.reordered(current, ids)
                val next = JSONArray()
                reordered.forEach { id -> byId[id]?.let(next::put) }
                library.put(kind, next)
            }
        } catch (e: Exception) {
            if (account != expectedAccount) throw CancellationException("Account changed")
            throw e
        }
    }

    /**
     * Atomically updates `customThemes` via `PUT /api/v1/settings` (with `expectedCustomThemes`
     * optimistic concurrency and up to 3 attempts on HTTP 409) or publishes to instance via
     * `POST /api/v1/reading-themes/instance/publish` when [publishing] is provided.
     * Mirrors iOS `BookDockServer.editAccountThemes`.
     */
    suspend fun editAccountThemes(
        expectedAccount: ServerAccount? = account,
        publishing: JSONObject? = null,
        uploads: app.bookdock.android.model.ThemeUploads? = null,
        defaultsRaw: String? = null,
        normalizeLegacy: ((String) -> String)? = null,
        edit: (JSONObject) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        val targetAccount = expectedAccount ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        for (attempt in 0 until 3) {
            if (account != targetAccount) throw ServerException.Api(403, "FORBIDDEN", null)
            val previousSettings = readerSettings()
            val previousRaw = previousSettings.stringOrNull("customThemes")
            val library = app.bookdock.android.model.ReaderThemeLibraryHelper.personalThemeLibrary(
                previousRaw,
                defaultsRaw,
                normalizeLegacy,
            )
            edit(library)
            val next = app.bookdock.android.model.ReaderThemeLibraryHelper.canonicalJson(library)
            if (account != targetAccount) throw ServerException.Api(403, "FORBIDDEN", null)
            try {
                val change = JSONObject()
                    .put("customThemes", next)
                    .put("expectedCustomThemes", previousRaw ?: JSONObject.NULL)
                kotlinx.coroutines.currentCoroutineContext().let { ctx ->
                    if (ctx[kotlinx.coroutines.Job]?.isCancelled == true) {
                        throw CancellationException("Theme edit cancelled")
                    }
                }
                uploads?.canRollback = false
                if (publishing != null) {
                    val pubPayload = JSONObject(publishing.toString()).put("personalLibrary", change)
                    postJson(apiUrl("reading-themes", "instance", "publish"), pubPayload.toString())
                    if (account != targetAccount) throw CancellationException("Account changed")
                    return@withContext next
                }
                val resp = putJson(apiUrl("settings"), change.toString())
                if (account != targetAccount) throw ServerException.Api(403, "FORBIDDEN", null)
                val updated = resp.optJSONObject("data")?.stringOrNull("customThemes") ?: next
                return@withContext updated
            } catch (e: ServerException.Api) {
                if (e.httpStatus in setOf(400, 401, 403, 404, 409, 413, 422)) {
                    if (account != targetAccount) throw CancellationException("Account changed")
                    uploads?.canRollback = true
                    if (e.httpStatus == 409 && attempt < 2) continue
                    if (publishing != null && e.httpStatus == 404) {
                        throw ServerException.ThemePublicationUnsupported()
                    }
                }
                throw e
            }
        }
        throw ServerException.Api(409, "CONFLICT", "Theme settings conflict")
    }

    private fun readerSettings(): JSONObject =
        getJson(apiUrl("settings")).optJSONObject("data") ?: throw ServerException.InvalidResponse()

    internal fun apiUrl(vararg segments: String): HttpUrl {
        val builder = baseUrl.newBuilder()
            .addPathSegment("api")
            .addPathSegment("v1")
        for (segment in segments) {
            if (segment.isEmpty() || segment == "." || segment == ".." || segment.contains('/') || segment.contains('\\')) {
                throw ServerException.InvalidAddress()
            }
            builder.addPathSegment(segment)
        }
        return builder.build()
    }

    internal fun getJson(url: HttpUrl): JSONObject {
        val req = Request.Builder().url(url).get().build()
        return executeJson(req)
    }

    internal fun postJson(url: HttpUrl, json: String): JSONObject {
        val req = Request.Builder()
            .url(url)
            .post(json.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return executeJson(req)
    }

    internal fun putJson(url: HttpUrl, json: String): JSONObject {
        val req = Request.Builder()
            .url(url)
            .put(json.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return executeJson(req)
    }

    internal fun patchJson(url: HttpUrl, json: String): JSONObject {
        val req = Request.Builder()
            .url(url)
            .patch(json.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return executeJson(req)
    }

    internal fun deleteJson(url: HttpUrl): JSONObject {
        val req = Request.Builder()
            .url(url)
            .delete()
            .build()
        return executeJson(req)
    }

    private fun executeJson(request: Request): JSONObject = executeRaw(request, onSuccess = ::parseJsonResponse)

    private suspend fun getReaderJson(url: HttpUrl): JSONObject =
        executeReaderRaw(Request.Builder().url(url).get().build(), onSuccess = ::parseJsonResponse)

    // Scheduled reads run on IO. Bind cancellation to the call for both headers and body reads.
    private suspend fun <T> executeReaderRaw(
        request: Request,
        allowPlainNotFound: Boolean = false,
        onSuccess: (okhttp3.Response) -> T,
    ): T =
        suspendCancellableCoroutine { continuation ->
            if (!continuation.isActive) return@suspendCancellableCoroutine
            try {
                val result = executeRaw(request, allowPlainNotFound = allowPlainNotFound, onCall = { call ->
                    continuation.invokeOnCancellation { call.cancel() }
                }, onSuccess = onSuccess)
                continuation.resume(result)
            } catch (error: Exception) {
                val failure = if (error is IOException && error !is ServerException) ServerException.Transport(error) else error
                continuation.resumeWithException(failure)
            }
        }

    private fun parseJsonResponse(response: okhttp3.Response): JSONObject {
        val text = response.body?.string().orEmpty()
        return try {
            JSONObject(text)
        } catch (_: JSONException) {
            throw ServerException.InvalidResponse("invalid_json")
        }
    }

    internal fun <T> executeRaw(
        request: Request,
        allowPlainNotFound: Boolean = false,
        onCall: (Call) -> Unit = {},
        httpClient: OkHttpClient = client,
        onSuccess: (okhttp3.Response) -> T,
    ): T {
        val sent = synchronized(authLock) {
            if (invalidated) throw ServerException.Api(401, "UNAUTHORIZED", null)
            cookies.current?.takeIf { it.matches(request.url) }
        }
        val authenticatedRequest = if (sent == null) request else request.newBuilder()
            .header("Cookie", "${sent.name}=${sent.value}")
            .build()
        val call = httpClient.newCall(authenticatedRequest)
        onCall(call)
        val response = try {
            call.execute()
        } catch (e: Exception) {
            if (e is UnknownHostException || e is ConnectException || e is SocketTimeoutException || e is IOException) {
                throw ServerException.Transport(e)
            }
            throw e
        }
        return response.use { resp ->
            if (call.isCanceled()) throw ServerException.Transport(IOException("Request cancelled"))
            if (resp.isSuccessful) {
                synchronized(authLock) {
                    if (invalidated) throw ServerException.Api(401, "UNAUTHORIZED", null)
                    // A late response carrying an older token cannot replace the current one.
                    if (cookies.isCurrent(sent)) {
                        val previous = account?.let(cookies::session)
                        cookies.update(resp.request.url, resp.headers)
                        if (previous != null) {
                            replaceSession(previous, cookies.session(previous.account))
                        }
                    }
                }
                onSuccess(resp)
            } else if (allowPlainNotFound && resp.code == 404 &&
                resp.header("Content-Type")?.contains("application/json", ignoreCase = true) != true
            ) {
                onSuccess(resp)
            } else {
                val body = resp.body?.string().orEmpty()
                val errObj = try {
                    JSONObject(body).optJSONObject("error")
                } catch (_: Exception) {
                    null
                }
                if (resp.code == 401) {
                    val expiredAccount = synchronized(authLock) {
                        val activeAccount = account
                        if (!invalidated && activeAccount != null && cookies.isCurrent(sent)) {
                            val previous = cookies.session(activeAccount)
                            invalidated = true
                            cookies.current = null
                            if (previous != null) replaceSession(previous, null)
                            activeAccount
                        } else null
                    }
                    if (expiredAccount != null) {
                        invalidateWarmedOpening()
                        client.dispatcher.cancelAll()
                        onUnauthorized?.invoke(this, expiredAccount)
                    }
                }
                throw ServerException.Api(
                    httpStatus = resp.code,
                    code = errObj?.stringOrNull("code"),
                    serverMessage = errObj?.stringOrNull("message"),
                    details = errObj?.optJSONObject("details"),
                )
            }
        }
    }

    suspend fun readingSummary(
        today: String,
        from: String? = null,
        to: String? = null,
        showHidden: Boolean = false,
        timezone: String = java.time.ZoneId.systemDefault().id,
    ): app.bookdock.android.model.ArchiveSummary = withContext(Dispatchers.IO) {
        val url = apiUrl("reading-records", "summary").newBuilder().apply {
            addQueryParameter("today", today)
            addQueryParameter("timezone", timezone)
            if (!from.isNullOrBlank()) addQueryParameter("from", from)
            if (!to.isNullOrBlank()) addQueryParameter("to", to)
            if (showHidden) addQueryParameter("showHidden", "1")
        }.build()
        val data = getJson(url).optJSONObject("data") ?: throw ServerException.InvalidResponse()
        val scope = data.optJSONObject("scope")
        val scopeSeconds = scope?.optInt("totalSeconds", 0) ?: 0
        app.bookdock.android.model.ArchiveSummary(
            todaySeconds = data.optInt("todaySeconds", 0),
            weekSeconds = data.optInt("weekSeconds", 0),
            monthSeconds = data.optInt("monthSeconds", 0),
            yearSeconds = if (data.has("yearSeconds")) data.optInt("yearSeconds", 0) else 0,
            totalSeconds = data.optInt("totalSeconds", 0),
            totalReadingDays = scope?.optInt("totalDays", 0)
                ?: data.optInt("totalDays", data.optInt("totalReadingDays", data.optInt("readingDays", 0))),
            currentStreak = data.optInt("currentStreak", 0),
            longestStreak = data.optInt("longestStreak", 0),
            booksRead = scope?.optInt("totalBooks", 0)
                ?: data.optInt("totalBooks", data.optInt("booksRead", 0)),
            finishedBooks = data.optInt("finishedBooks", 0),
            scopeFinishedBooks = scope?.optInt("finishedBooks", 0) ?: 0,
            yearlyFinishedBooks = data.optInt("yearlyFinishedBooks", 0),
            scopeSeconds = scopeSeconds,
            scopeLongestStreak = scope?.optInt("longestStreak", 0) ?: 0,
            scopeWordsRead = if (scope != null && scope.has("totalWordsRead") && !scope.isNull("totalWordsRead")) {
                scope.optInt("totalWordsRead")
            } else {
                null
            },
            scopeWordsPartial = scope?.optBoolean("wordsPartial", false) ?: false,
            totalWordsRead = data.optInt("totalWordsRead", 0),
        )
    }

    suspend fun readingDaily(
        from: String? = null,
        to: String? = null,
        showHidden: Boolean = false,
        includeMetrics: Boolean = true,
    ): List<app.bookdock.android.model.ArchiveDailyPoint> = withContext(Dispatchers.IO) {
        val url = apiUrl("reading-records", "daily").newBuilder().apply {
            if (includeMetrics) addQueryParameter("includeMetrics", "1")
            if (!from.isNullOrBlank()) addQueryParameter("from", from)
            if (!to.isNullOrBlank()) addQueryParameter("to", to)
            if (showHidden) addQueryParameter("showHidden", "1")
        }.build()
        val arr = getJson(url).optJSONArray("data") ?: throw ServerException.InvalidResponse()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val date = obj.stringOrNull("date") ?: continue
                add(
                    app.bookdock.android.model.ArchiveDailyPoint(
                        date = date,
                        durationSeconds = obj.optInt("durationSeconds", 0),
                        totalWordsRead = if (obj.has("totalWordsRead") && !obj.isNull("totalWordsRead")) obj.optInt("totalWordsRead") else null,
                        finishedBookIds = obj.optJSONArray("finishedBookIds")?.let { ids ->
                            (0 until ids.length()).mapNotNull { ids.optString(it).takeIf(String::isNotBlank) }.toSet()
                        }.orEmpty(),
                        progressDelta = if (obj.has("progressDelta") && !obj.isNull("progressDelta")) obj.optDouble("progressDelta") else null,
                    ),
                )
            }
        }
    }

    suspend fun readingHourly(
        from: String? = null,
        to: String? = null,
        timezone: String? = null,
        showHidden: Boolean = false,
    ): List<app.bookdock.android.model.ArchiveHourlyPoint> = withContext(Dispatchers.IO) {
        val url = apiUrl("reading-records", "hourly").newBuilder().apply {
            if (!from.isNullOrBlank()) addQueryParameter("from", from)
            if (!to.isNullOrBlank()) addQueryParameter("to", to)
            if (!timezone.isNullOrBlank()) addQueryParameter("timezone", timezone)
            if (showHidden) addQueryParameter("showHidden", "1")
        }.build()
        val arr = getJson(url).optJSONArray("data") ?: throw ServerException.InvalidResponse()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val hour = obj.optInt("hour", -1)
                val secs = obj.optInt("durationSeconds", 0)
                if (hour in 0..23 && secs > 0) {
                    add(app.bookdock.android.model.ArchiveHourlyPoint(hour, secs))
                }
            }
        }
    }

    suspend fun readingByBook(
        from: String? = null,
        to: String? = null,
        showHidden: Boolean = false,
    ): List<app.bookdock.android.model.ArchiveBookStat> = withContext(Dispatchers.IO) {
        val url = apiUrl("reading-records", "by-book").newBuilder().apply {
            addQueryParameter("includeMetrics", "1")
            if (!from.isNullOrBlank()) addQueryParameter("from", from)
            if (!to.isNullOrBlank()) addQueryParameter("to", to)
            if (showHidden) addQueryParameter("showHidden", "1")
        }.build()
        val arr = getJson(url).optJSONArray("data") ?: throw ServerException.InvalidResponse()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val bookId = obj.stringOrNull("bookId") ?: continue
                add(
                    app.bookdock.android.model.ArchiveBookStat(
                        bookId = bookId,
                        title = obj.optString("title", ""),
                        author = obj.optString("author", ""),
                        durationSeconds = obj.optInt("durationSeconds", 0),
                        isDevice = false,
                        days = obj.optInt("days", 0),
                        coverUrl = obj.stringOrNull("coverUrl"),
                    ),
                )
            }
        }
    }

    suspend fun readingByCategory(
        from: String? = null,
        to: String? = null,
        showHidden: Boolean = false,
    ): List<app.bookdock.android.model.ArchiveCategoryStat> = withContext(Dispatchers.IO) {
        val url = apiUrl("reading-records", "by-category").newBuilder().apply {
            if (!from.isNullOrBlank()) addQueryParameter("from", from)
            if (!to.isNullOrBlank()) addQueryParameter("to", to)
            if (showHidden) addQueryParameter("showHidden", "1")
        }.build()
        val arr = getJson(url).optJSONArray("data") ?: throw ServerException.InvalidResponse()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val pathArr = obj.optJSONArray("categoryPath")
                val label = if (pathArr != null && pathArr.length() > 0) {
                    (0 until pathArr.length()).mapNotNull { pathArr.optString(it).takeIf(String::isNotBlank) }
                        .joinToString(" / ")
                } else {
                    ""
                }
                add(app.bookdock.android.model.ArchiveCategoryStat(label, obj.optInt("durationSeconds", 0), obj.optInt("bookCount").takeIf { it > 0 }))
            }
        }
    }

    suspend fun readingByTag(
        from: String? = null,
        to: String? = null,
        showHidden: Boolean = false,
    ): List<app.bookdock.android.model.ArchiveTagStat> = withContext(Dispatchers.IO) {
        val url = apiUrl("reading-records", "by-tag").newBuilder().apply {
            if (!from.isNullOrBlank()) addQueryParameter("from", from)
            if (!to.isNullOrBlank()) addQueryParameter("to", to)
            if (showHidden) addQueryParameter("showHidden", "1")
        }.build()
        val arr = getJson(url).optJSONArray("data") ?: throw ServerException.InvalidResponse()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.stringOrNull("tag") ?: obj.stringOrNull("name") ?: continue
                add(app.bookdock.android.model.ArchiveTagStat(name, obj.optInt("durationSeconds", 0), obj.optInt("bookCount").takeIf { it > 0 }))
            }
        }
    }

    // Server caps pageSize at 50; larger values fail query validation with 400.
    suspend fun archiveBooks(
        page: Int = 1,
        pageSize: Int = 50,
        showHidden: Boolean = false,
        sort: String = "recent",
        search: String? = null,
        type: String? = null,
        readStatus: String? = null,
        tag: String? = null,
    ): app.bookdock.android.model.ArchiveBooksPage = withContext(Dispatchers.IO) {
        val safePageSize = pageSize.coerceIn(1, 50)
        val url = apiUrl("archive", "books").newBuilder().apply {
            addQueryParameter("page", page.coerceAtLeast(1).toString())
            addQueryParameter("pageSize", safePageSize.toString())
            addQueryParameter("sort", sort)
            if (!search.isNullOrBlank()) addQueryParameter("search", search.trim().take(200))
            if (!type.isNullOrBlank()) addQueryParameter("type", type)
            if (!readStatus.isNullOrBlank()) addQueryParameter("readStatus", readStatus)
            if (!tag.isNullOrBlank()) addQueryParameter("tag", tag)
            if (showHidden) addQueryParameter("showHidden", "1")
        }.build()
        val data = getJson(url).optJSONObject("data") ?: throw ServerException.InvalidResponse()
        val arr = data.optJSONArray("entries") ?: JSONArray()
        val items = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val bookId = obj.stringOrNull("bookVersionId") ?: continue
                val secs = obj.optInt("durationSeconds", 0)
                val refSecs = obj.optInt("referenceDurationSeconds", 0)
                add(
                    app.bookdock.android.model.ArchiveBookStat(
                        bookId = bookId,
                        title = obj.stringOrNull("title").orEmpty(),
                        author = obj.stringOrNull("author").orEmpty(),
                        durationSeconds = secs,
                        isDevice = false,
                        highlights = obj.optInt("highlights", 0),
                        ideas = obj.optInt("ideas", 0),
                        bookmarks = obj.optInt("bookmarks", 0),
                        lastActivityAt = obj.optLong("lastRecordAt", 0L),
                        reviews = obj.optInt("reviews", 0),
                        firstRecordAt = obj.optLong("firstRecordAt", 0L),
                        format = obj.stringOrNull("format"),
                        coverKey = obj.stringOrNull("coverKey"),
                        coverUrl = obj.stringOrNull("coverUrl"),
                        coverPaletteId = obj.stringOrNull("coverPaletteId"),
                        imported = obj.optBoolean("imported", false),
                        referenceDurationSeconds = refSecs,
                        readStatus = obj.stringOrNull("readStatus"),
                    ),
                )
            }
        }
        app.bookdock.android.model.ArchiveBooksPage(
            items = items,
            hasMore = data.getBoolean("hasMore"),
        )
    }

    suspend fun archiveBookRecords(
        bookVersionId: String,
        page: Int = 1,
        pageSize: Int = 100,
        type: String = "all",
        sort: String? = null,
    ): app.bookdock.android.model.ArchiveBookRecordsPage = withContext(Dispatchers.IO) {
        val url = apiUrl("archive", "books", bookVersionId).newBuilder().apply {
            addQueryParameter("page", page.coerceAtLeast(1).toString())
            addQueryParameter("pageSize", pageSize.coerceIn(1, 200).toString())
            if (type != "all") addQueryParameter("type", type)
            if (!sort.isNullOrBlank()) addQueryParameter("sort", sort)
        }.build()
        val data = getJson(url).optJSONObject("data") ?: throw ServerException.InvalidResponse()
        app.bookdock.android.model.ArchiveBookRecordsPage.fromJson(data)
    }

    suspend fun deleteReview(reviewId: String) {
        withContext(Dispatchers.IO) { deleteJson(apiUrl("reviews", reviewId)) }
        invalidateReviewCaches()
        invalidateProfileCaches()
    }

    // --- Social: Reviews, Discussions, Profile, Activity & Notifications ---

    private val reviewContextCache = java.util.concurrent.ConcurrentHashMap<String, app.bookdock.android.model.InstanceReviewContext>()
    private val profileCache = KeyedSessionCache<String, app.bookdock.android.model.ReaderProfile>(30_000L, 32)
    private val personalActivityCache = KeyedSessionCache<String, app.bookdock.android.model.ActivityPage>(30_000L, 32)
    private val libraryActivityCache = KeyedSessionCache<String, app.bookdock.android.model.ActivityPage>(30_000L, 32)
    private val notificationInboxCache = KeyedSessionCache<Boolean, app.bookdock.android.model.InteractionPage<app.bookdock.android.model.ReaderNotification>>(30_000L, 32)
    @Volatile private var lastUnreadNotificationCount: Int? = null

    fun invalidateReviewCaches() { reviewContextCache.clear() }
    fun invalidateProfileCaches() {
        editableProfileCache.invalidate(discard = true)
        profileCache.invalidateAll(discard = true)
        personalActivityCache.invalidateAll(discard = true)
    }
    fun invalidateLibraryActivityCaches() { libraryActivityCache.invalidateAll(discard = true) }
    fun invalidateNotificationInbox() { notificationInboxCache.invalidateAll(discard = true) }
    fun invalidateMetadataLookupCaches(discard: Boolean = true) {
        metadataConfigCache.invalidate(discard)
        personalSourcesCache.invalidate(discard)
        if (discard) personalSourceIconCache.invalidateAll(discard = true)
    }
    fun invalidateSpeechCaches(discard: Boolean = true) {
        speechServicesCache.invalidate(discard)
        if (discard) speechVoicesCache.invalidateAll(discard = true)
    }
    fun invalidateAiCaches(discard: Boolean = true) {
        aiConfigCache.invalidate(discard)
        aiStatusCache.invalidate(discard)
        aiProvidersCache.invalidate(discard)
        aiBasicStatusCache.invalidate(discard)
        if (discard) {
            cachedAIStatus = null
            invalidateAiThreadCaches(bookId = null, threadId = null)
        }
    }
    fun invalidateAiThreadCaches(bookId: String? = null, threadId: String? = null) {
        if (bookId != null) aiThreadsCache.invalidate(bookId, discard = true) else if (threadId == null) aiThreadsCache.invalidateAll(discard = true)
        if (threadId != null) aiThreadDetailCache.invalidate(threadId, discard = true) else if (bookId == null) aiThreadDetailCache.invalidateAll(discard = true)
    }
    internal var settingsPreview: SettingsPreview? = null
        private set

    internal fun attachPreview(preview: SettingsPreview) {
        settingsPreview = preview
        aiConfigCache.observe { config ->
            preview.save("connections", config?.connections?.map { it.name })
            preview.save("commands", config?.prompts?.map { it.name })
        }
        speechServicesCache.observe { services -> preview.save("speech", services?.map { it.name }) }
        personalSourcesCache.observe { sources -> preview.save("sources", sources?.map { it.name }) }
        metadataConfigCache.observe { config ->
            preview.save("providers", config?.let {
                buildList {
                    if (it.googlebooks) add("googlebooks")
                    if (it.weread) add("weread")
                }
            })
        }
    }

    fun clearSocialCaches() {
        aiConfigCache.observe(null)
        speechServicesCache.observe(null)
        personalSourcesCache.observe(null)
        metadataConfigCache.observe(null)
        settingsPreview?.clear()
        settingsPreview = null
        invalidateReviewCaches()
        invalidateProfileCaches()
        invalidateLibraryActivityCaches()
        invalidateNotificationInbox()
        invalidateMetadataLookupCaches(discard = true)
        invalidateSpeechCaches(discard = true)
        invalidateAiCaches(discard = true)
        translationPrefsCache.invalidate(discard = true)
        cachedTranslationPreferences = null
        lastUnreadNotificationCount = null
    }

    fun cachedReviewContext(bookVersionId: String): app.bookdock.android.model.InstanceReviewContext? =
        reviewContextCache[bookVersionId]

    fun cachedReviewWorkContext(libraryId: String, libraryBookId: String): app.bookdock.android.model.InstanceReviewContext? =
        reviewContextCache["work:$libraryId:$libraryBookId"]

    fun cachedReaderProfile(userId: String): app.bookdock.android.model.ReaderProfile? =
        profileCache.peek(userId)

    fun cachedPersonalActivity(userId: String, type: app.bookdock.android.model.PersonalActivityFilter): app.bookdock.android.model.ActivityPage? =
        personalActivityCache.peek("$userId:${type.rawValue}")

    fun cachedLibraryActivity(libraryId: String, type: app.bookdock.android.model.LibraryActivityFilter): app.bookdock.android.model.ActivityPage? =
        libraryActivityCache.peek("$libraryId:${type.rawValue}")

    fun cachedNotifications(unreadOnly: Boolean): app.bookdock.android.model.InteractionPage<app.bookdock.android.model.ReaderNotification>? =
        notificationInboxCache.peek(unreadOnly)

    suspend fun reviewContext(bookVersionId: String, force: Boolean = false): app.bookdock.android.model.InstanceReviewContext =
        withContext(Dispatchers.IO) {
            if (!force) reviewContextCache[bookVersionId]?.let { return@withContext it }
            val data = getJson(apiUrl("reviews", "by-book", bookVersionId)).optJSONObject("data")
                ?: throw ServerException.InvalidResponse()
            app.bookdock.android.model.InstanceReviewContext.fromJson(data).also {
                reviewContextCache[bookVersionId] = it
            }
        }

    suspend fun reviewWorkContext(
        libraryId: String,
        libraryBookId: String,
        force: Boolean = false,
    ): app.bookdock.android.model.InstanceReviewContext = withContext(Dispatchers.IO) {
        val cacheKey = "work:$libraryId:$libraryBookId"
        if (!force) reviewContextCache[cacheKey]?.let { return@withContext it }
        val url = apiUrl("reviews", "work").newBuilder()
            .addQueryParameter("libraryId", libraryId)
            .addQueryParameter("libraryBookId", libraryBookId)
            .build()
        val data = getJson(url).optJSONObject("data") ?: throw ServerException.InvalidResponse()
        app.bookdock.android.model.InstanceReviewContext.fromJson(data).also {
            reviewContextCache[cacheKey] = it
        }
    }

    suspend fun reviewDiscussion(reviewId: String): app.bookdock.android.model.ReviewDiscussion =
        withContext(Dispatchers.IO) {
            val data = getJson(apiUrl("reviews", reviewId)).optJSONObject("data")
                ?: throw ServerException.InvalidResponse()
            val review = app.bookdock.android.model.InstanceReview.fromJson(data.getJSONObject("review"))
            val comments = data.getJSONArray("comments").objects()
            val likers = data.getJSONArray("likers").objects().map(app.bookdock.android.model.InteractionAuthor::fromJson)
            app.bookdock.android.model.ReviewDiscussion(review, comments, likers)
        }

    suspend fun createReview(
        draft: app.bookdock.android.model.ReviewDraft,
        bookVersionId: String,
    ): app.bookdock.android.model.InstanceReview = withContext(Dispatchers.IO) {
        val fields = prepareReviewFields(draft).apply {
            put("bookVersionId", bookVersionId)
        }
        val data = postJson(apiUrl("reviews"), fields.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        invalidateReviewCaches()
        invalidateProfileCaches()
        app.bookdock.android.model.InstanceReview.fromJson(data)
    }

    suspend fun editReview(
        reviewId: String,
        draft: app.bookdock.android.model.ReviewDraft,
    ): app.bookdock.android.model.InstanceReview = withContext(Dispatchers.IO) {
        val fields = prepareReviewFields(draft)
        val data = putJson(apiUrl("reviews", reviewId), fields.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        invalidateReviewCaches()
        invalidateProfileCaches()
        app.bookdock.android.model.InstanceReview.fromJson(data)
    }

    private fun prepareReviewFields(
        draft: app.bookdock.android.model.ReviewDraft,
    ): JSONObject {
        val fields = draft.validatedFields()
        fields.remove("imageIds")
        val desired = draft.imageIds ?: return fields
        val imageRegex = Regex("""!\[(?:\\.|[^\]\n])*\]\(<?/api/v1/content-files/(cfile_[A-Za-z0-9_-]{21})>?(?:[ \t]+["'][^\n]*?["'])?\)""")
        var body = draft.body.orEmpty()
        val currentIds = imageRegex.findAll(body).map { it.groupValues[1] }.toList()
        require(desired.size <= 100 && desired.all { it.matches(Regex("""^cfile_[A-Za-z0-9_-]{21}$""")) })
        val wanted = desired.toSet()
        body = imageRegex.replace(body) { match ->
            if (match.groupValues[1] in wanted) match.value else ""
        }
        val present = currentIds.toMutableSet()
        for (id in desired) {
            if (present.add(id)) {
                body += (if (body.isEmpty()) "" else "\n\n") + "![](/api/v1/content-files/$id)"
            }
        }
        require(body.length <= app.bookdock.android.model.ReviewDraft.MAX_BODY_UTF16)
        require(draft.rating != null || body.isNotBlank())
        fields.put("body", body)
        if (desired.isNotEmpty()) fields.put("bodyFormat", app.bookdock.android.model.ReviewBodyFormat.MARKDOWN.rawValue)
        return fields
    }

    suspend fun reviewAction(reviewId: String, action: IdeaAction) = withContext(Dispatchers.IO) {
        val route = if (action.comment != null) arrayOf("reviews", reviewId, "comments", action.comment) else arrayOf("reviews", reviewId)
        when (action) {
            is IdeaAction.Like -> putJson(apiUrl(*route, "like"), JSONObject().put("liked", action.liked).toString())
            is IdeaAction.Send -> if (action.comment != null) {
                putJson(apiUrl(*route), JSONObject().put("body", action.text).toString())
            } else {
                val payload = JSONObject()
                    .put("requestId", action.requestId)
                    .put("body", action.text)
                    .apply { if (action.reply != null) put("replyToId", action.reply) }
                postJson(apiUrl(*route, "comments"), payload.toString())
            }
            is IdeaAction.Delete -> deleteJson(apiUrl(*route))
        }
        invalidateReviewCaches()
        Unit
    }

    suspend fun ideaDiscussion(ideaId: String, revisionId: String? = null): IdeaDiscussion =
        withContext(Dispatchers.IO) {
            val activeAccount = account ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
            val url = apiUrl("ideas", ideaId).newBuilder().apply {
                if (!revisionId.isNullOrBlank()) addQueryParameter("revisionId", revisionId)
            }.build()
            val data = getJson(url).optJSONObject("data") ?: throw ServerException.InvalidResponse()
            IdeaDiscussion(
                ReaderIdea.parse(data.getJSONObject("idea"), activeAccount.userId),
                data.getJSONArray("comments").objects(),
                data.getJSONArray("likers").likers(),
            )
        }

    suspend fun ideaAction(ideaId: String, action: IdeaAction) = withContext(Dispatchers.IO) {
        val route = if (action.comment != null) arrayOf("ideas", ideaId, "comments", action.comment) else arrayOf("ideas", ideaId)
        when (action) {
            is IdeaAction.Like -> putJson(apiUrl(*route, "like"), JSONObject().put("liked", action.liked).toString())
            is IdeaAction.Send -> if (action.comment != null) {
                putJson(apiUrl(*route), JSONObject().put("body", action.text).toString())
            } else {
                val payload = JSONObject()
                    .put("requestId", action.requestId)
                    .put("body", action.text)
                    .apply { if (action.reply != null) put("replyToId", action.reply) }
                postJson(apiUrl(*route, "comments"), payload.toString())
            }
            is IdeaAction.Delete -> deleteJson(apiUrl(*route))
        }
        Unit
    }

    suspend fun reviewCommentLikers(reviewId: String, commentId: String): List<IdeaLiker> = withContext(Dispatchers.IO) {
        getJson(apiUrl("reviews", reviewId, "comments", commentId, "likers"))
            .optJSONArray("data")?.likers() ?: throw ServerException.InvalidResponse()
    }

    suspend fun readerProfile(userId: String, page: Int = 1, pageSize: Int = 20, force: Boolean = false): app.bookdock.android.model.ReaderProfile =
        withContext(Dispatchers.IO) {
            suspend fun fetch(): app.bookdock.android.model.ReaderProfile {
                val today = java.time.LocalDate.now().toString()
                val url = apiUrl("reviews", "author", userId).newBuilder()
                    .addQueryParameter("profile", "1")
                    .addQueryParameter("page", page.toString())
                    .addQueryParameter("pageSize", pageSize.toString())
                    .addQueryParameter("today", today)
                    .build()
                val data = getJson(url).optJSONObject("data") ?: throw ServerException.InvalidResponse()
                return app.bookdock.android.model.ReaderProfile.fromJson(data)
            }
            if (page == 1 && pageSize == 20) readKeyedSession(profileCache, userId, force) { fetch() } else fetch()
        }

    suspend fun updateAccountProfile(username: String?, bio: String?): AccountProfile = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            if (username != null) put("username", username)
            if (bio != null) put("bio", bio)
        }
        require(body.length() > 0) { "At least one profile field is required" }
        val data = patchJson(apiUrl("auth", "me"), body.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        invalidateProfileCaches()
        parseAccountProfile(data)
    }

    suspend fun uploadAvatar(bytes: ByteArray, mimeType: String = "image/jpeg", fileName: String = "avatar.jpg"): AccountProfile =
        withContext(Dispatchers.IO) {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", fileName, bytes.toRequestBody(mimeType.toMediaType()))
                .build()
            val data = executeJson(Request.Builder().url(apiUrl("avatars")).post(body).build()).optJSONObject("data")
                ?: throw ServerException.InvalidResponse()
            invalidateProfileCaches()
            parseAccountProfile(data)
        }

    suspend fun deleteAvatar(): AccountProfile = withContext(Dispatchers.IO) {
        deleteJson(apiUrl("avatars"))
        invalidateProfileCaches()
        me()
    }

    suspend fun fetchProfilePreferences(): app.bookdock.android.model.ProfilePreferences = withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("settings")).optJSONObject("data") ?: throw ServerException.InvalidResponse()
        app.bookdock.android.model.ProfilePreferences.fromJson(data.optJSONObject("profile"))
    }

    suspend fun fetchSystemVersion(): String? = withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("system", "info")).optJSONObject("data") ?: return@withContext null
        data.stringOrNull("version")
    }

    suspend fun fetchGeneralSettings(): app.bookdock.android.model.ServerGeneralSettings = withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("settings")).optJSONObject("data") ?: throw ServerException.InvalidResponse()
        parseGeneralSettings(data)
    }

    suspend fun setNormalizeTitle(enabled: Boolean): app.bookdock.android.model.ServerGeneralSettings =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().put("library", JSONObject().put("normalizeTitle", enabled))
            val data = putJson(apiUrl("settings"), payload.toString()).optJSONObject("data")
                ?: throw ServerException.InvalidResponse()
            parseGeneralSettings(data)
        }

    suspend fun setTrashAutoCleanDays(days: Int): app.bookdock.android.model.ServerGeneralSettings =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().put("trash", JSONObject().put("autoCleanDays", days))
            val data = putJson(apiUrl("settings"), payload.toString()).optJSONObject("data")
                ?: throw ServerException.InvalidResponse()
            parseGeneralSettings(data)
        }

    private fun parseGeneralSettings(data: JSONObject): app.bookdock.android.model.ServerGeneralSettings {
        val library = data.optJSONObject("library")
        val trash = data.optJSONObject("trash")
        return app.bookdock.android.model.ServerGeneralSettings(
            normalizeTitle = if (library != null && library.has("normalizeTitle") && !library.isNull("normalizeTitle")) {
                library.optBoolean("normalizeTitle", true)
            } else true,
            trashAutoCleanDays = if (trash != null && trash.has("autoCleanDays") && !trash.isNull("autoCleanDays")) {
                trash.optInt("autoCleanDays", 30)
            } else 30,
            trashEnabled = if (trash != null && trash.has("enabled") && !trash.isNull("enabled")) {
                trash.optBoolean("enabled", true)
            } else true,
            maxTrashBytes = trash?.takeIf { it.has("maxTrashBytes") && !it.isNull("maxTrashBytes") }
                ?.optLong("maxTrashBytes", 0L)?.takeIf { it > 0L },
        )
    }

    suspend fun batchOrganizePrivateBooks(
        ids: List<String>,
        shelfChanged: Boolean = false,
        shelfId: String? = null,
        categoryChanged: Boolean = false,
        categoryPath: List<String>? = null,
        addTags: List<String> = emptyList(),
        removeTags: List<String> = emptyList(),
    ): app.bookdock.android.model.BatchOperationResult = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("ids", JSONArray(ids))
            if (shelfChanged) {
                put("shelfId", shelfId ?: JSONObject.NULL)
            }
            if (categoryChanged) {
                put("categoryPath", if (categoryPath != null) JSONArray(categoryPath) else JSONObject.NULL)
            }
            if (addTags.isNotEmpty()) put("addTags", JSONArray(addTags))
            if (removeTags.isNotEmpty()) put("removeTags", JSONArray(removeTags))
        }
        val data = patchJson(apiUrl("books", "batch", "organize"), payload.toString()).optJSONObject("data")
            ?: return@withContext app.bookdock.android.model.BatchOperationResult(succeededIds = ids)
        parseBatchOperationResult(ids, data)
    }

    suspend fun batchUpdatePrivateBooks(
        ids: List<String>,
        pinned: Boolean? = null,
        hidden: Boolean? = null,
    ): app.bookdock.android.model.BatchOperationResult = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("ids", JSONArray(ids))
            pinned?.let { put("pinned", it) }
            hidden?.let { put("hidden", it) }
        }
        val data = patchJson(apiUrl("books", "batch", "update"), payload.toString()).optJSONObject("data")
            ?: return@withContext app.bookdock.android.model.BatchOperationResult(succeededIds = ids)
        parseBatchOperationResult(ids, data)
    }

    suspend fun batchTrashPrivateBooks(
        ids: List<String>,
        deleteUserData: Boolean,
    ): app.bookdock.android.model.BatchOperationResult = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("ids", JSONArray(ids))
            .put("deleteUserData", deleteUserData)
        val data = postJson(apiUrl("books", "batch", "trash"), payload.toString()).optJSONObject("data")
            ?: return@withContext app.bookdock.android.model.BatchOperationResult(succeededIds = ids)
        parseBatchOperationResult(ids, data)
    }

    private fun parseBatchOperationResult(
        requestedIds: List<String>,
        data: JSONObject,
    ): app.bookdock.android.model.BatchOperationResult {
        val failedArr = data.optJSONArray("failedIds")
        val failed = if (failedArr != null) {
            List(failedArr.length()) { failedArr.optString(it) }.filter { it.isNotBlank() }
        } else emptyList()
        val failedSet = failed.toSet()
        val succeededArr = data.optJSONArray("succeededIds")
        val succeeded = if (succeededArr != null) {
            List(succeededArr.length()) { succeededArr.optString(it) }.filter { it.isNotBlank() }
        } else {
            requestedIds.filterNot { it in failedSet }
        }
        return app.bookdock.android.model.BatchOperationResult(
            succeededIds = succeeded,
            failedIds = failed,
        )
    }

    suspend fun updateProfilePreferences(
        isPublic: Boolean? = null,
        showPublicStats: Boolean? = null,
        showPublicShowcase: Boolean? = null,
        showPublicActivity: Boolean? = null,
    ): app.bookdock.android.model.ProfilePreferences = withContext(Dispatchers.IO) {
        val patch = JSONObject().apply {
            isPublic?.let { put("isPublic", it) }
            showPublicStats?.let { put("showPublicStats", it) }
            showPublicShowcase?.let { put("showPublicShowcase", it) }
            showPublicActivity?.let { put("showPublicActivity", it) }
        }
        val data = putJson(apiUrl("settings"), JSONObject().put("profile", patch).toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        invalidateProfileCaches()
        app.bookdock.android.model.ProfilePreferences.fromJson(data.optJSONObject("profile"))
    }

    suspend fun changePassword(oldPassword: String, newPassword: String) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("oldPassword", oldPassword).put("newPassword", newPassword)
        postJson(apiUrl("auth", "password"), body.toString())
        Unit
    }

    suspend fun personalActivity(
        userId: String?,
        type: app.bookdock.android.model.PersonalActivityFilter = app.bookdock.android.model.PersonalActivityFilter.ALL,
        cursor: String? = null,
        limit: Int = 20,
        force: Boolean = false,
    ): app.bookdock.android.model.ActivityPage = withContext(Dispatchers.IO) {
        val cacheKey = if (cursor == null && userId != null) "$userId:${type.rawValue}" else null
        suspend fun fetch(): app.bookdock.android.model.ActivityPage {
            val url = apiUrl("activity").newBuilder()
                .addQueryParameter("scope", "personal")
                .addQueryParameter("type", type.rawValue)
                .addQueryParameter("limit", limit.toString())
                .apply {
                    if (!userId.isNullOrBlank()) addQueryParameter("userId", userId)
                    if (!cursor.isNullOrBlank()) addQueryParameter("cursor", cursor)
                }
                .build()
            val data = getJson(url).optJSONObject("data") ?: throw ServerException.InvalidResponse()
            return app.bookdock.android.model.ActivityPage.fromJson(data)
        }
        if (cacheKey != null && limit == 20) readKeyedSession(personalActivityCache, cacheKey, force) { fetch() } else fetch()
    }

    suspend fun libraryActivity(
        libraryId: String,
        type: app.bookdock.android.model.LibraryActivityFilter = app.bookdock.android.model.LibraryActivityFilter.ALL,
        cursor: String? = null,
        groupEventId: String? = null,
        limit: Int = 20,
        force: Boolean = false,
    ): app.bookdock.android.model.ActivityPage = withContext(Dispatchers.IO) {
        val cacheKey = if (cursor == null && groupEventId == null) "$libraryId:${type.rawValue}" else null
        suspend fun fetch(): app.bookdock.android.model.ActivityPage {
            val url = apiUrl("activity").newBuilder()
                .addQueryParameter("scope", "library")
                .addQueryParameter("libraryId", libraryId)
                .addQueryParameter("type", type.rawValue)
                .addQueryParameter("limit", limit.toString())
                .apply {
                    if (!cursor.isNullOrBlank()) addQueryParameter("cursor", cursor)
                    if (!groupEventId.isNullOrBlank()) addQueryParameter("groupEventId", groupEventId)
                }
                .build()
            val data = getJson(url).optJSONObject("data") ?: throw ServerException.InvalidResponse()
            return app.bookdock.android.model.ActivityPage.fromJson(data)
        }
        if (cacheKey != null && limit == 20) readKeyedSession(libraryActivityCache, cacheKey, force) { fetch() } else fetch()
    }

    suspend fun notifications(
        page: Int = 1,
        unreadOnly: Boolean = false,
        force: Boolean = false,
    ): app.bookdock.android.model.InteractionPage<app.bookdock.android.model.ReaderNotification> = withContext(Dispatchers.IO) {
        suspend fun fetch(): app.bookdock.android.model.InteractionPage<app.bookdock.android.model.ReaderNotification> {
            val url = apiUrl("notifications").newBuilder()
                .addQueryParameter("page", page.toString())
                .addQueryParameter("unread", unreadOnly.toString())
                .build()
            val data = getJson(url).optJSONObject("data") ?: throw ServerException.InvalidResponse()
            val entries = data.optJSONArray("entries")?.let { arr ->
                List(arr.length()) { app.bookdock.android.model.ReaderNotification.fromJson(arr.getJSONObject(it)) }
            }.orEmpty()
            return app.bookdock.android.model.InteractionPage(
                entries = entries,
                page = data.optInt("page", page),
                hasMore = data.optBoolean("hasMore", false),
            )
        }
        if (page == 1) readKeyedSession(notificationInboxCache, unreadOnly, force) { fetch() } else fetch()
    }

    suspend fun unreadNotifications(): app.bookdock.android.model.UnreadNotifications = withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("notifications", "unread")).optJSONObject("data") ?: throw ServerException.InvalidResponse()
        val count = data.optInt("count", 0)
        val prev = lastUnreadNotificationCount
        if (prev != null && prev != count) {
            invalidateNotificationInbox()
        }
        lastUnreadNotificationCount = count
        app.bookdock.android.model.UnreadNotifications(
            count = count,
            hasAny = data.optBoolean("hasAny", false),
        )
    }

    suspend fun notificationTarget(id: String): app.bookdock.android.model.ReaderNotificationTarget = withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("notifications", id, "target")).optJSONObject("data") ?: throw ServerException.InvalidResponse()
        app.bookdock.android.model.ReaderNotificationTarget(
            available = data.optBoolean("available", false),
            notification = data.optJSONObject("notification")?.let(app.bookdock.android.model.ReaderNotification::fromJson),
        )
    }

    suspend fun setNotificationRead(id: String, read: Boolean) = withContext(Dispatchers.IO) {
        putJson(apiUrl("notifications", id, "read"), JSONObject().put("read", read).toString())
        invalidateNotificationInbox()
        Unit
    }

    suspend fun markAllNotificationsRead() = withContext(Dispatchers.IO) {
        putJson(apiUrl("notifications", "read-all"), "{}")
        invalidateNotificationInbox()
        Unit
    }

    suspend fun deleteNotification(id: String) = withContext(Dispatchers.IO) {
        deleteJson(apiUrl("notifications", id))
        invalidateNotificationInbox()
        Unit
    }

    suspend fun fetchReadingGoals(): Pair<app.bookdock.android.model.ReadingGoals, Boolean> =
        withContext(Dispatchers.IO) {
            val data = getJson(apiUrl("settings")).optJSONObject("data") ?: throw ServerException.InvalidResponse()
            if (data.has("readingGoals")) {
                Pair(app.bookdock.android.model.ReadingGoals.fromJson(data.optJSONObject("readingGoals")), true)
            } else {
                Pair(app.bookdock.android.model.ReadingGoals(), false)
            }
        }

    suspend fun updateReadingGoals(
        goals: app.bookdock.android.model.ReadingGoals,
        expectedUserId: String,
    ): Boolean = withContext(Dispatchers.IO) {
        val route = apiUrl("settings").newBuilder()
            .addQueryParameter("expectedUserId", expectedUserId)
            .build()
        val body = JSONObject().put("readingGoals", goals.toJson())
        val data = putJson(route, body.toString()).optJSONObject("data") ?: throw ServerException.InvalidResponse()
        data.has("readingGoals")
    }

    suspend fun readingBookOverview(
        bookId: String,
        limit: Int = 50,
        showHidden: Boolean = false,
    ): app.bookdock.android.model.BookArchiveDetail = withContext(Dispatchers.IO) {
        val url = apiUrl("reading-records", "book", bookId, "overview").newBuilder().apply {
            addQueryParameter("limit", limit.coerceIn(1, 100).toString())
            if (showHidden) addQueryParameter("showHidden", "1")
        }.build()
        val data = getJson(url).optJSONObject("data") ?: throw ServerException.InvalidResponse()
        val ledger = data.optJSONObject("ledger") ?: JSONObject()
        val stats = data.optJSONObject("stats") ?: JSONObject()
        val sessionsObj = data.optJSONObject("sessions") ?: JSONObject()
        val completionsArr = ledger.optJSONArray("completions") ?: JSONArray()
        val sessionsArr = sessionsObj.optJSONArray("items") ?: JSONArray()
        val dailyArr = stats.optJSONArray("daily") ?: JSONArray()
        val hourlyArr = stats.optJSONArray("hourly") ?: JSONArray()

        val completions = buildList {
            for (i in 0 until completionsArr.length()) {
                val obj = completionsArr.optJSONObject(i) ?: continue
                val id = obj.stringOrNull("id") ?: continue
                val completedAt = obj.optLong("completedAt", 0L)
                if (completedAt <= 0L) continue
                add(
                    app.bookdock.android.model.ReadingCompletion(
                        id = id,
                        bookId = bookId,
                        completedAt = completedAt,
                        createdAt = obj.optLong("createdAt", completedAt),
                    ),
                )
            }
        }
        val sessions = buildList {
            for (i in 0 until sessionsArr.length()) {
                val obj = sessionsArr.optJSONObject(i) ?: continue
                parseReadingSession(obj, bookId)?.let { add(it) }
            }
        }
        val daily = buildList {
            for (i in 0 until dailyArr.length()) {
                val obj = dailyArr.optJSONObject(i) ?: continue
                val date = obj.stringOrNull("date") ?: continue
                add(
                    app.bookdock.android.model.ArchiveDailyPoint(
                        date = date,
                        durationSeconds = obj.optInt("durationSeconds", 0),
                        totalWordsRead = if (obj.has("totalWordsRead") && !obj.isNull("totalWordsRead")) obj.optInt("totalWordsRead") else null,
                        progressDelta = if (obj.has("progressDelta") && !obj.isNull("progressDelta")) obj.optDouble("progressDelta") else null,
                    ),
                )
            }
        }
        val hourly = buildList {
            for (i in 0 until hourlyArr.length()) {
                val obj = hourlyArr.optJSONObject(i) ?: continue
                val hour = obj.optInt("hour", -1)
                val secs = obj.optInt("durationSeconds", 0)
                if (hour in 0..23 && secs > 0) add(app.bookdock.android.model.ArchiveHourlyPoint(hour, secs))
            }
        }
        val coverage = ledger.optDouble("coverage", Double.NaN).takeIf { it.isFinite() }?.let { it * 100.0 }
        val coverageIntervals = ledger.optJSONArray("coverageIntervals")?.let { arr ->
            buildList {
                for (i in 0 until arr.length()) {
                    val pair = arr.optJSONArray(i) ?: continue
                    if (pair.length() < 2) continue
                    val start = pair.optDouble(0, Double.NaN).takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: continue
                    val end = pair.optDouble(1, Double.NaN).takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: continue
                    if (end > start) add(start to end)
                }
            }
        }.orEmpty()
        val readStatus = ledger.stringOrNull("readStatus")
        val nextCursor = if (sessionsObj.has("nextCursor") && !sessionsObj.isNull("nextCursor")) {
            sessionsObj.optString("nextCursor").takeIf { it.isNotBlank() }
        } else {
            null
        }
        val totalWords = if (stats.has("totalWordsRead") && !stats.isNull("totalWordsRead")) stats.optInt("totalWordsRead") else null
        app.bookdock.android.model.BookArchiveDetail(
            bookId = bookId,
            title = ledger.optString("title", ""),
            author = ledger.optString("author", ""),
            totalSeconds = stats.optInt("totalSeconds", 0),
            readingDays = stats.optInt("readingDays", 0),
            coveragePercent = coverage,
            coverageIntervals = coverageIntervals,
            readStatus = readStatus,
            sessions = sessions,
            completions = completions,
            daily = daily,
            hourly = hourly,
            totalWordsRead = totalWords,
            wordState = stats.optString("wordState", if (totalWords == null) "unknown" else "known"),
            referenceDurationSeconds = stats.optInt("referenceDurationSeconds", 0),
            remainingSeconds = if (stats.has("remainingSeconds") && !stats.isNull("remainingSeconds")) {
                stats.optDouble("remainingSeconds").toInt()
            } else {
                null
            },
            wordsPerMinute = if (stats.has("wordsPerMinute") && !stats.isNull("wordsPerMinute")) {
                stats.optDouble("wordsPerMinute")
            } else {
                null
            },
            earliestDate = ledger.stringOrNull("earliestDate") ?: daily.firstOrNull()?.date,
            dataVersion = data.getLong("dataVersion"),
            nextSessionCursor = nextCursor,
            sessionsHasMore = nextCursor != null,
        )
    }

    suspend fun readingBookSessionsPage(
        bookId: String,
        cursor: String? = null,
        limit: Int = 50,
        showHidden: Boolean = false,
    ): app.bookdock.android.model.ArchiveSessionsPage = withContext(Dispatchers.IO) {
        val url = apiUrl("reading-records", "book", bookId, "sessions").newBuilder().apply {
            addQueryParameter("limit", limit.coerceIn(1, 100).toString())
            if (!cursor.isNullOrBlank()) addQueryParameter("cursor", cursor)
            if (showHidden) addQueryParameter("showHidden", "1")
        }.build()
        val data = getJson(url).optJSONObject("data") ?: throw ServerException.InvalidResponse()
        val arr = data.optJSONArray("items") ?: JSONArray()
        val items = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parseReadingSession(obj, bookId)?.let { add(it) }
            }
        }
        val nextCursor = if (data.has("nextCursor") && !data.isNull("nextCursor")) {
            data.optString("nextCursor").takeIf { it.isNotBlank() }
        } else {
            null
        }
        app.bookdock.android.model.ArchiveSessionsPage(
            items = items,
            dataVersion = data.getLong("dataVersion"),
            nextCursor = nextCursor,
            hasMore = nextCursor != null,
        )
    }

    suspend fun updateReadingSession(
        sessionId: String,
        input: app.bookdock.android.model.ArchiveTimeInput,
    ) = withContext(Dispatchers.IO) {
        val body = input.toJsonPayload(includeFinished = false)
        putJson(apiUrl("reading-records", "sessions", sessionId), body.toString())
    }

    suspend fun updateReadingCompletion(
        completionId: String,
        completedAt: Long,
    ) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("completedAt", completedAt)
        putJson(apiUrl("reading-records", "completions", completionId), body.toString())
    }

    /** Deletes server archive data in `scope` (`time`, `notes`, `all`); returns whether any archive remains. */
    suspend fun deleteBookArchive(bookVersionId: String, scope: String): Boolean = withContext(Dispatchers.IO) {
        val url = apiUrl("archive", "books", bookVersionId).newBuilder()
            .addQueryParameter("scope", scope)
            .build()
        val root = deleteJson(url)
        val data = root.optJSONObject("data")
        data?.getBoolean("remaining") ?: throw ServerException.InvalidResponse()
    }

    suspend fun archiveDataExport(
        scope: app.bookdock.android.model.ArchiveScope,
        bookId: String? = null,
    ): JSONObject = withContext(Dispatchers.IO) {
        val url = apiUrl("archive", "data-export").newBuilder().apply {
            addQueryParameter("scope", scope.rawValue)
            if (!bookId.isNullOrBlank()) addQueryParameter("bookId", bookId)
        }.build()
        getJson(url).optJSONObject("data") ?: throw ServerException.InvalidResponse()
    }

    suspend fun weReadImportBooks(
        channel: app.bookdock.android.model.WeReadImportChannel,
        scope: app.bookdock.android.model.ArchiveScope,
    ): app.bookdock.android.model.ArchiveImportPreview = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("channel", channel.rawValue)
            .put("scope", scope.rawValue)
        val data = postJson(apiUrl("reading-imports", "weread", "books"), body.toString())
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        app.bookdock.android.model.ArchiveImportPreview.fromJson(data)
    }

    suspend fun previewWeReadImport(
        channel: app.bookdock.android.model.WeReadImportChannel,
        scope: app.bookdock.android.model.ArchiveScope,
        bookKeys: List<String>? = null,
    ): app.bookdock.android.model.ArchiveImportPreview = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("channel", channel.rawValue)
            .put("scope", scope.rawValue)
            .apply {
                if (bookKeys != null) put("bookKeys", JSONArray(bookKeys))
            }
        val data = postJson(apiUrl("reading-imports", "weread", "preview"), body.toString())
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        app.bookdock.android.model.ArchiveImportPreview.fromJson(data)
    }

    suspend fun previewLegadoImport(
        zipFile: java.io.File,
        scope: app.bookdock.android.model.ArchiveScope,
    ): app.bookdock.android.model.ArchiveImportPreview = withContext(Dispatchers.IO) {
        val url = apiUrl("reading-imports", "legado", "preview").newBuilder()
            .addQueryParameter("scope", scope.rawValue)
            .build()
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", zipFile.name, zipFile.asRequestBody("application/zip".toMediaType()))
            .build()
        val data = executeJson(Request.Builder().url(url).post(body).build())
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        app.bookdock.android.model.ArchiveImportPreview.fromJson(data)
    }

    suspend fun importReadingHistory(
        source: app.bookdock.android.model.ReadingImportSource,
        previewId: String,
        bookKeys: List<String>? = null,
        overwrite: List<String> = emptyList(),
    ): app.bookdock.android.model.ReadingImportResult = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("previewId", previewId)
            .put("overwrite", JSONArray(overwrite))
            .apply {
                if (bookKeys != null) put("bookKeys", JSONArray(bookKeys))
            }
        val data = postJson(apiUrl("reading-imports", source.rawValue, "import"), body.toString())
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        app.bookdock.android.model.ReadingImportResult.fromJson(data)
    }

    suspend fun startWeReadLogin(): app.bookdock.android.model.WeReadLoginStart = withContext(Dispatchers.IO) {
        val data = postJson(apiUrl("reading-imports", "weread", "web-login"), "{}")
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        app.bookdock.android.model.WeReadLoginStart.fromJson(data) ?: throw ServerException.InvalidResponse()
    }

    suspend fun weReadLoginStatus(id: String): app.bookdock.android.model.WeReadLoginStatus = withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("reading-imports", "weread", "web-login", id))
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        app.bookdock.android.model.WeReadLoginStatus.fromJson(data)
    }

    suspend fun cancelWeReadLogin(id: String) = withContext(Dispatchers.IO) {
        deleteJson(apiUrl("reading-imports", "weread", "web-login", id))
    }

    suspend fun weReadSessionStatus(): app.bookdock.android.model.WeReadSessionStatus = withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("reading-imports", "weread", "web-session"))
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        app.bookdock.android.model.WeReadSessionStatus.fromJson(data)
    }

    suspend fun disconnectWeReadSession() = withContext(Dispatchers.IO) {
        deleteJson(apiUrl("reading-imports", "weread", "web-session"))
    }

    suspend fun archiveLocatorReport(
        archiveId: String,
        targetBookVersionId: String,
    ): app.bookdock.android.model.ArchiveLocatorReport = withContext(Dispatchers.IO) {
        val body = JSONObject().put("targetBookVersionId", targetBookVersionId)
        val data = postJson(apiUrl("reading-imports", "archives", archiveId, "locator-report"), body.toString())
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        app.bookdock.android.model.ArchiveLocatorReport.fromJson(data)
    }

    suspend fun mountArchive(
        archiveId: String,
        targetBookVersionId: String,
        previewVersion: String?,
    ): String = withContext(Dispatchers.IO) {
        val body = JSONObject().put("targetBookVersionId", targetBookVersionId).apply {
            if (!previewVersion.isNullOrBlank()) put("previewVersion", previewVersion)
        }
        val data = postJson(apiUrl("reading-imports", "archives", archiveId, "mount"), body.toString())
            .optJSONObject("data") ?: throw ServerException.InvalidResponse()
        data.stringOrNull("targetBookVersionId") ?: throw ServerException.InvalidResponse()
    }

    suspend fun claimReadingTimer(
        userId: String,
        deviceId: String,
        activityAt: Long,
        manual: Boolean = false,
        explicit: Boolean = false,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("expectedUserId", userId).put("deviceId", deviceId)
                .put("activityAt", activityAt)
                .put("mode", if (manual) "manual" else "auto")
                .put("explicit", explicit)
            val data = postJson(apiUrl("reading-records", "claim"), body.toString()).optJSONObject("data")
            data?.opt("granted") as? Boolean ?: throw ServerException.InvalidResponse()
        }

    suspend fun releaseReadingTimer(userId: String, deviceId: String, activityAt: Long) =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("expectedUserId", userId).put("deviceId", deviceId)
                .put("activityAt", activityAt)
            val data = postJson(apiUrl("reading-records", "release"), body.toString()).optJSONObject("data")
            if (data?.opt("ok") != true) throw ServerException.InvalidResponse()
        }

    suspend fun addReadingSession(
        session: app.bookdock.android.model.ReadingSession,
        expectedUserId: String?,
        finished: Boolean = false,
        replaceSessionIds: List<String> = emptyList(),
        deviceId: String? = null,
    ): app.bookdock.android.model.ReadingSession? = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("bookId", session.bookId)
            if (!session.revisionId.isNullOrBlank()) put("revisionId", session.revisionId)
            put("requestId", session.id)
            if (!expectedUserId.isNullOrBlank()) put("expectedUserId", expectedUserId)
            if (deviceId != null) put("deviceId", deviceId)
            put("source", session.source)
            put("date", session.date)
            put("durationSeconds", session.durationSeconds)
            put("timezone", session.timezone)
            if (session.startedAt != null) put("startedAt", session.startedAt) else put("startedAt", JSONObject.NULL)
            if (session.endedAt != null) put("endedAt", session.endedAt)
            if (session.source == "retroactive" && session.startedAt != null && session.endedAt != null) {
                put("continuous", true)
            }
            if (session.startCfi != null) put("startCfi", session.startCfi)
            if (session.endCfi != null) put("endCfi", session.endCfi)
            if (session.startFraction != null) put("startFraction", session.startFraction) else if (session.source == "retroactive") put("startFraction", JSONObject.NULL)
            if (session.endFraction != null) put("endFraction", session.endFraction) else if (session.source == "retroactive") put("endFraction", JSONObject.NULL)
            if (session.fragments.isNotEmpty()) {
                put("fragments", JSONArray().apply { session.fragments.forEach { put(it.toJson()) } })
            }
            if (session.source == "auto" || session.coverage.isNotEmpty()) {
                put("coverage", JSONArray().apply { session.coverage.forEach { (s, e) -> put(JSONArray().put(s).put(e)) } })
            }
            if (finished) put("finished", true)
            if (replaceSessionIds.isNotEmpty()) put("replaceSessionIds", JSONArray(replaceSessionIds))
        }
        val url = apiUrl("reading-records").newBuilder()
            .addQueryParameter("receipt", "session")
            .build()
        val data = postJson(url, body.toString()).optJSONObject("data") ?: throw ServerException.InvalidResponse()
        if (data.optBoolean("skipped", false)) return@withContext null
        parseReadingSession(data, session.bookId) ?: throw ServerException.InvalidResponse()
    }

    suspend fun deleteReadingSession(sessionId: String) = withContext(Dispatchers.IO) {
        deleteJson(apiUrl("reading-records", "sessions", sessionId))
    }

    suspend fun addReadingCompletion(bookId: String, completedAtMs: Long): app.bookdock.android.model.ReadingCompletion =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("completedAt", completedAtMs).toString()
            val data = postJson(apiUrl("reading-records", "book", bookId, "completions"), body)
                .optJSONObject("data") ?: throw ServerException.InvalidResponse()
            app.bookdock.android.model.ReadingCompletion(
                id = data.getString("id"),
                bookId = bookId,
                completedAt = data.optLong("completedAt", completedAtMs),
                createdAt = data.optLong("createdAt", completedAtMs),
            )
        }

    suspend fun deleteReadingCompletion(completionId: String) = withContext(Dispatchers.IO) {
        deleteJson(apiUrl("reading-records", "completions", completionId))
    }

    private fun parseReadingSession(obj: JSONObject, fallbackBookId: String): app.bookdock.android.model.ReadingSession? {
        val id = obj.stringOrNull("id") ?: return null
        val date = obj.stringOrNull("date") ?: return null
        val fragmentsArr = obj.optJSONArray("fragments")
        val fragments = if (fragmentsArr != null) {
            buildList {
                for (i in 0 until fragmentsArr.length()) {
                    val f = fragmentsArr.optJSONObject(i) ?: continue
                    app.bookdock.android.model.ReadingTimeFragment.fromJson(f)?.let { add(it) }
                }
            }
        } else emptyList()
        val covArr = obj.optJSONArray("coverage")
        val coverage = if (covArr != null) {
            buildList {
                for (i in 0 until covArr.length()) {
                    val pair = covArr.optJSONArray(i) ?: continue
                    if (pair.length() != 2) continue
                    val s = pair.optDouble(0, Double.NaN)
                    val e = pair.optDouble(1, Double.NaN)
                    if (s.isFinite() && e.isFinite() && s in 0.0..1.0 && e in 0.0..1.0 && s < e) add(s to e)
                }
            }
        } else emptyList()
        return app.bookdock.android.model.ReadingSession(
            id = id,
            bookId = fallbackBookId,
            source = obj.optString("source", "retroactive"),
            date = date,
            startedAt = if (obj.has("startedAt") && !obj.isNull("startedAt")) obj.optLong("startedAt") else null,
            endedAt = if (obj.has("endedAt") && !obj.isNull("endedAt")) obj.optLong("endedAt") else null,
            durationSeconds = obj.optInt("durationSeconds", 0),
            timezone = obj.optString("timezone", java.time.ZoneId.systemDefault().id).ifBlank {
                java.time.ZoneId.systemDefault().id
            },
            revisionId = obj.stringOrNull("revisionId"),
            startCfi = obj.stringOrNull("startCfi"),
            endCfi = obj.stringOrNull("endCfi"),
            startFraction = if (obj.has("startFraction") && !obj.isNull("startFraction")) obj.optDouble("startFraction") else null,
            endFraction = if (obj.has("endFraction") && !obj.isNull("endFraction")) obj.optDouble("endFraction") else null,
            fragments = fragments,
            coverage = coverage,
        )
    }

    companion object {
        private const val MAX_READER_FILE_BYTES = 512L * 1024L * 1024L
        internal val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        internal fun parseCatalogSyncPage(data: JSONObject): CatalogSyncPage {
            val mode = data.opt("mode") as? String
            if (mode == "reset") return CatalogSyncPage(mode, emptyList(), null, false)
            if (mode != "snapshot" && mode != "delta") throw ServerException.InvalidResponse("invalid_sync_mode")
            val cursor = (data.opt("cursor") as? String)?.takeIf { it.isNotBlank() }
                ?: throw ServerException.InvalidResponse("missing_sync_cursor")
            val hasMore = data.opt("hasMore") as? Boolean
                ?: throw ServerException.InvalidResponse("missing_sync_has_more")
            val changes = data.optJSONArray("changes") ?: throw ServerException.InvalidResponse("missing_sync_changes")
            return CatalogSyncPage(mode, List(changes.length()) { index ->
                val item = changes.optJSONObject(index) ?: throw ServerException.InvalidResponse("invalid_sync_change")
                when (item.opt("type")) {
                    "upsert" -> {
                        val book = item.optJSONObject("book")
                            ?: throw ServerException.InvalidResponse("missing_upsert_book")
                        val linkId = (book.opt("libraryVersionLinkId") as? String)?.takeIf { it.isNotBlank() }
                            ?: throw ServerException.InvalidResponse("missing_upsert_link_id")
                        CatalogSyncChange("upsert", parseServerBook(book), linkId)
                    }
                    "remove" -> {
                        val linkId = (item.opt("libraryVersionLinkId") as? String)?.takeIf { it.isNotBlank() }
                            ?: throw ServerException.InvalidResponse("missing_remove_id")
                        if ((item.opt("bookVersionId") as? String).isNullOrBlank()) {
                            throw ServerException.InvalidResponse("missing_remove_version_id")
                        }
                        CatalogSyncChange("remove", null, linkId)
                    }
                    else -> throw ServerException.InvalidResponse("invalid_sync_change")
                }
            }, cursor, hasMore)
        }

        fun normalizeBaseUrl(rawAddress: String): HttpUrl {
            val trimmed = rawAddress.trim()
            if (trimmed.isEmpty()) throw ServerException.InvalidAddress()
            val parsed = trimmed.toHttpUrlOrNull() ?: throw ServerException.InvalidAddress()
            if (parsed.scheme !in setOf("http", "https")) throw ServerException.InvalidAddress()
            if (parsed.host.isEmpty()) throw ServerException.InvalidAddress()
            if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) throw ServerException.InvalidAddress()
            if (parsed.query != null || parsed.fragment != null) throw ServerException.InvalidAddress()
            return parsed
        }

        fun create(
            rawAddress: String,
            sessionStore: SessionStore,
            onUnauthorized: ((BookDockServer, ServerAccount) -> Unit)? = null,
        ): BookDockServer =
            BookDockServer(
                normalizeBaseUrl(rawAddress),
                sessionStore::save,
                sessionStore::replaceIfActive,
                initialSession = null,
                onUnauthorized = onUnauthorized,
            )

        fun restore(
            session: ServerSession,
            sessionStore: SessionStore,
            onUnauthorized: ((BookDockServer, ServerAccount) -> Unit)? = null,
        ): BookDockServer =
            BookDockServer(
                normalizeBaseUrl(session.account.instanceUrl),
                sessionStore::save,
                sessionStore::replaceIfActive,
                initialSession = session,
                onUnauthorized = onUnauthorized,
            )

        internal fun parseInstanceInfo(obj: JSONObject): InstanceInfo = InstanceInfo(
            allowUserUpload = if (obj.has("allowUserUpload") && !obj.isNull("allowUserUpload")) {
                obj.optBoolean("allowUserUpload", true)
            } else true,
            allowUserResourceUpload = if (obj.has("allowUserResourceUpload") && !obj.isNull("allowUserResourceUpload")) {
                obj.optBoolean("allowUserResourceUpload", true)
            } else true,
            uploadMaxBytes = if (obj.has("uploadMaxBytes") && !obj.isNull("uploadMaxBytes")) {
                obj.optLong("uploadMaxBytes", 0L).takeIf { it > 0L }
            } else null,
        )

        internal fun parseAccountProfile(obj: JSONObject): AccountProfile = AccountProfile(
            id = obj.getString("id"),
            username = obj.optString("username", ""),
            displayName = obj.stringOrNull("displayName")
                ?: obj.stringOrNull("nickname"),
            role = obj.stringOrNull("role"),
            avatarKey = obj.stringOrNull("avatarKey"),
            avatarUrl = obj.stringOrNull("avatarUrl"),
            bio = obj.stringOrNull("bio"),
        )

        internal fun parseLibrary(obj: JSONObject): ServerLibrary = ServerLibrary(
            id = obj.getString("id"),
            name = obj.optString("name", ""),
            type = obj.optString("type", "private"),
            description = obj.stringOrNull("description"),
            visibility = obj.stringOrNull("visibility"),
            relation = obj.stringOrNull("relation"),
            workCount = obj.optInt("workCount", 0),
            ownerUsername = obj.stringOrNull("ownerUsername"),
        )

        internal fun parseInvitePreview(obj: JSONObject) = LibraryInvitePreview(
            libraryId = obj.getString("libraryId"),
            libraryName = obj.getString("name"),
            description = obj.stringOrNull("description"),
            workCount = obj.optInt("workCount"),
            memberCount = obj.optInt("memberCount"),
            relation = obj.stringOrNull("relation"),
        )

        internal fun joinedLibrary(data: JSONObject, library: ServerLibrary, invite: Boolean): ServerLibrary {
            if (invite && data.getString("libraryId") != library.id) throw ServerException.InvalidResponse()
            val joined = library.copy(relation = data.getString("relation"))
            if (!joined.isJoined) throw ServerException.InvalidResponse()
            return joined
        }

        internal fun parseShelf(obj: JSONObject): ServerShelf = ServerShelf(
            id = obj.getString("id"),
            name = obj.optString("name", ""),
            bookCount = obj.optInt("bookCount", obj.optInt("count", 0)),
            pinned = obj.optBoolean("pinned", false),
            hidden = obj.optBoolean("hidden", false),
            sortOrder = obj.optInt("sortOrder", 0),
            createdAtMs = obj.optLong("createdAt", 0L),
            updatedAtMs = obj.optLong("updatedAt", 0L),
        )

        internal fun parseCategory(obj: JSONObject): ServerCategory {
            val pathArr = obj.optJSONArray("path")
            val path = if (pathArr != null) {
                buildList {
                    for (i in 0 until pathArr.length()) {
                        val s = pathArr.optString(i)
                        if (s.isNotBlank()) add(s)
                    }
                }
            } else {
                emptyList()
            }
            val name = obj.stringOrNull("name") ?: path.lastOrNull().orEmpty()
            val id = obj.getString("id")
            if (path.size !in 1..2 || id.isBlank()) throw ServerException.InvalidResponse()
            val bookCount = obj.optInt("bookCount", obj.optInt("count", 0))
            return ServerCategory(
                id = id,
                path = path,
                name = name,
                parentId = obj.stringOrNull("parentId"),
                bookCount = bookCount,
                subtreeBookCount = obj.optInt("subtreeBookCount", bookCount),
                pinned = obj.optBoolean("pinned", false),
                hidden = obj.optBoolean("hidden", false),
                sortOrder = obj.optInt("sortOrder", 0),
                createdAtMs = obj.optLong("createdAt", 0L),
                updatedAtMs = obj.optLong("updatedAt", 0L),
            )
        }

        internal fun parseTag(obj: JSONObject): ServerTag = ServerTag(
            name = obj.optString("name", ""),
            bookCount = obj.optInt("bookCount", obj.optInt("count", 0)),
            pinned = obj.optBoolean("pinned", false),
            hidden = obj.optBoolean("hidden", false),
            sortOrder = obj.optInt("sortOrder", 0),
            createdAtMs = obj.optLong("createdAt", 0L),
            updatedAtMs = obj.optLong("updatedAt", 0L),
        )

        internal fun parseServerBook(obj: JSONObject, sharedLibraryIdOverride: String? = null): ServerBook {
            val authors = mutableListOf<String>()
            val authorsArr = obj.optJSONArray("authors")
            if (authorsArr != null) {
                for (i in 0 until authorsArr.length()) {
                    val a = authorsArr.optString(i)
                    if (a.isNotBlank()) authors.add(a)
                }
            } else {
                val single = obj.optString("author")
                if (single.isNotBlank()) authors.add(single)
            }
            val progressVal = when {
                obj.has("progress") && !obj.isNull("progress") -> {
                    val p = obj.opt("progress")
                    when (p) {
                        is Number -> p.toDouble()
                        is JSONObject -> p.optDouble("percent", p.optDouble("fraction", 0.0) * 100.0)
                        else -> 0.0
                    }
                }
                obj.has("progressPercent") && !obj.isNull("progressPercent") -> obj.optDouble("progressPercent", 0.0)
                else -> 0.0
            }
            val id = obj.optString("id").takeIf { it.isNotBlank() }
                ?: obj.optString("bookVersionId").takeIf { it.isNotBlank() }
                ?: throw ServerException.InvalidResponse("missing_book_id")
            val format = (obj.optString("format").takeIf { it.isNotBlank() }
                ?: obj.optString("sourceFormat").takeIf { it.isNotBlank() }
                ?: "epub").lowercase()
            val pinned = obj.optBoolean("pinned", false) || (obj.has("pinnedAt") && !obj.isNull("pinnedAt"))
            val bookmeta = obj.optJSONObject("meta")?.optJSONObject("bookmeta")
                ?: obj.optJSONObject("bookmeta")
            return ServerBook(
                id = id,
                title = obj.optString("title", ""),
                authors = authors,
                format = format,
                kind = obj.optString("kind", if (sharedLibraryIdOverride != null) "shared" else "personal"),
                revisionId = obj.stringOrNull("revisionId")
                    ?: obj.stringOrNull("contentRevisionId")
                    ?: obj.stringOrNull("activeRevisionId"),
                versionId = obj.stringOrNull("versionId")
                    ?: obj.stringOrNull("bookVersionId"),
                sharedLibraryId = sharedLibraryIdOverride
                    ?: obj.stringOrNull("sharedLibraryId"),
                ideaLibraryId = obj.optJSONObject("source")?.stringOrNull("libraryId"),
                ideaListingId = obj.optJSONObject("source")?.stringOrNull("libraryBookVersionId")
                    ?: obj.stringOrNull("sharedVersionLinkId"),
                libraryVersionLinkId = obj.stringOrNull("libraryVersionLinkId"),
                libraryBookId = obj.stringOrNull("libraryBookId"),
                defaultVersionLinkId = obj.stringOrNull("defaultVersionLinkId"),
                versionName = obj.stringOrNull("versionName"),
                versionStatus = obj.stringOrNull("versionStatus"),
                hiddenReason = obj.stringOrNull("hiddenReason"),
                coverUrl = obj.stringOrNull("coverUrl"),
                coverKey = obj.stringOrNull("coverKey"),
                // The incremental catalog sends the URL-safe digest instead of the raw detail key.
                coverVersion = obj.stringOrNull("coverVersion") ?: obj.stringOrNull("coverKey")?.let { key ->
                    Base64.getUrlEncoder().withoutPadding().encodeToString(
                        MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8)),
                    )
                },
                coverPaletteKey = obj.stringOrNull("coverPaletteKey"),
                coverPaletteId = obj.stringOrNull("coverPaletteId"),
                progressPercent = progressVal.coerceIn(0.0, 100.0),
                readStatus = obj.stringOrNull("readStatus"),
                lastReadAtMs = obj.optLong("lastReadAt").takeIf { it > 0L },
                createdAtMs = obj.optLong("createdAt").takeIf { it > 0L },
                updatedAtMs = obj.optLong("updatedAt").takeIf { it > 0L },
                deletedAtMs = obj.optLong("deletedAt").takeIf { it > 0L },
                pinned = pinned,
                hidden = obj.optBoolean("hidden", false),
                effectiveHidden = if (obj.has("effectiveHidden") && !obj.isNull("effectiveHidden")) {
                    obj.optBoolean("effectiveHidden")
                } else {
                    null
                },
                workEffectiveHidden = if (obj.has("workEffectiveHidden") && !obj.isNull("workEffectiveHidden")) {
                    obj.optBoolean("workEffectiveHidden")
                } else {
                    null
                },
                collected = if (obj.has("collected") && !obj.isNull("collected")) {
                    obj.optBoolean("collected")
                } else {
                    null
                },
                ownsSource = obj.optBoolean("ownsSource", false),
                readable = obj.optBoolean("readable", true),
                maintainable = obj.optBoolean("maintainable", false),
                shelfId = obj.stringOrNull("shelfId"),
                categoryPath = buildList {
                    val arr = obj.optJSONArray("categoryPath")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val seg = arr.optString(i)
                            if (seg.isNotBlank()) add(seg)
                        }
                    }
                },
                tags = buildList {
                    val arr = obj.optJSONArray("tags")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val t = arr.optString(i)
                            if (t.isNotBlank()) add(t)
                        }
                    }
                },
                fileSize = obj.optLong("fileSize", obj.optLong("size", 0L)),
                wordCount = obj.optInt("wordCount", 0).takeIf { it > 0 },
                description = if (obj.has("description")) obj.stringOrNull("description")
                    else bookmeta?.stringOrNull("description"),
                publisher = obj.stringOrNull("publisher") ?: bookmeta?.stringOrNull("publisher"),
                subjects = bookmeta?.optJSONArray("subjects")?.let { values ->
                    (0 until values.length()).mapNotNull { (values.opt(it) as? String)?.takeIf(String::isNotBlank) }
                }.orEmpty(),
                language = obj.stringOrNull("language") ?: bookmeta?.stringOrNull("language"),
                published = obj.stringOrNull("published") ?: bookmeta?.stringOrNull("published"),
                isbn = obj.stringOrNull("isbn") ?: bookmeta?.stringOrNull("isbn"),
                series = obj.stringOrNull("series") ?: bookmeta?.stringOrNull("series"),
                seriesIndex = when {
                    obj.has("seriesIndex") && !obj.isNull("seriesIndex") -> obj.optDouble("seriesIndex")
                    bookmeta != null && bookmeta.has("seriesIndex") && !bookmeta.isNull("seriesIndex") -> bookmeta.optDouble("seriesIndex")
                    else -> null
                },
                source = obj.optJSONObject("source")?.stringOrNull("libraryBookVersionId"),
                sourceLibraryName = obj.optJSONObject("source")?.stringOrNull("libraryName"),
                sourceUnavailable = obj.optBoolean("sourceUnavailable", false),
                descriptionOverridden = obj.has("descriptionOverride") && !obj.isNull("descriptionOverride"),
                rawBookmetaJson = bookmeta?.toString(),
            )
        }

        private fun parseBookMetadataSource(data: JSONObject): app.bookdock.android.model.BookMetadataSource {
            val valuesObj = data.optJSONObject("values") ?: JSONObject()
            val authors = valuesObj.optJSONArray("authors")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            }.orEmpty()
            val subjects = valuesObj.optJSONArray("subjects")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            }.orEmpty()
            val provObj = data.optJSONObject("provenance")
            val provenance = buildMap {
                provObj?.keys()?.forEach { key ->
                    val v = provObj.optString(key)
                    if (v.isNotBlank()) put(key, v)
                }
            }
            return app.bookdock.android.model.BookMetadataSource(
                kind = data.optString("kind", "file"),
                format = data.stringOrNull("format"),
                fileName = data.stringOrNull("fileName"),
                values = app.bookdock.android.model.DeviceBookMetadata(
                    title = valuesObj.stringOrNull("title"),
                    authors = authors,
                    description = valuesObj.stringOrNull("description"),
                    language = valuesObj.stringOrNull("language"),
                    publisher = valuesObj.stringOrNull("publisher"),
                    published = valuesObj.stringOrNull("published"),
                    isbn = valuesObj.stringOrNull("isbn"),
                    series = valuesObj.stringOrNull("series"),
                    seriesIndex = if (valuesObj.has("seriesIndex") && !valuesObj.isNull("seriesIndex")) {
                        valuesObj.optDouble("seriesIndex").takeIf { !it.isNaN() }
                    } else null,
                    subjects = subjects,
                ),
                provenance = provenance,
            )
        }

        private fun parseMetadataCandidate(
            obj: JSONObject,
            fallbackProvider: String,
        ): app.bookdock.android.model.MetadataSearchCandidate? {
            val id = obj.stringOrNull("id") ?: return null
            val title = obj.stringOrNull("title") ?: ""
            val authors = obj.optJSONArray("authors")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            }.orEmpty()
            val tags = obj.optJSONArray("tags")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            }.orEmpty()
            val subjects = obj.optJSONArray("subjects")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            }.orEmpty()
            return app.bookdock.android.model.MetadataSearchCandidate(
                id = id,
                provider = obj.stringOrNull("provider") ?: fallbackProvider,
                title = title,
                authors = authors,
                description = obj.stringOrNull("description"),
                publisher = obj.stringOrNull("publisher"),
                published = obj.stringOrNull("published"),
                isbn = obj.stringOrNull("isbn"),
                language = obj.stringOrNull("language"),
                coverUrl = obj.stringOrNull("coverUrl"),
                sourceUrl = obj.stringOrNull("sourceUrl").orEmpty(),
                series = obj.stringOrNull("series"),
                seriesIndex = obj.stringOrNull("seriesIndex"),
                subjects = subjects,
                category = obj.stringOrNull("category"),
                tags = tags,
            )
        }

        private fun parseBookShareLink(data: JSONObject): app.bookdock.android.model.BookShareLink? {
            val url = data.stringOrNull("url") ?: return null
            val duration = app.bookdock.android.model.BookShareDuration.fromRaw(data.stringOrNull("duration"))
                ?: app.bookdock.android.model.BookShareDuration.SEVEN_DAYS
            val expiresAt = if (data.has("expiresAt") && !data.isNull("expiresAt")) {
                data.optLong("expiresAt").takeIf { it > 0L }
            } else null
            return app.bookdock.android.model.BookShareLink(url = url, duration = duration, expiresAtMs = expiresAt)
        }

        internal fun parseProgress(obj: JSONObject): ReadingProgress {
            val fraction = if (obj.has("fraction") && !obj.isNull("fraction")) {
                obj.optDouble("fraction")
            } else if (obj.has("percent") && !obj.isNull("percent")) {
                obj.optDouble("percent") / 100.0
            } else {
                null
            }
            return ReadingProgress(
                cfi = obj.stringOrNull("cfi"),
                contentCfi = obj.stringOrNull("contentCfi"),
                fraction = fraction?.coerceIn(0.0, 1.0),
                percent = fraction?.times(100.0)?.coerceIn(0.0, 100.0),
                chapter = obj.stringOrNull("chapter"),
                chapterHref = obj.stringOrNull("chapterHref"),
                updatedAtMs = if (obj.has("updatedAt") && !obj.isNull("updatedAt")) obj.optLong("updatedAt") else null,
                revisionId = obj.stringOrNull("progressRevisionId") ?: obj.stringOrNull("revisionId"),
                locationAvailable = obj.optBoolean("locationAvailable", true),
                positionAnchor = parsePositionAnchor(obj.optJSONObject("positionAnchor")),
                positionFallback = parsePositionAnchor(obj.optJSONObject("positionFallback")),
            )
        }

        private fun JSONObject.stringOrNull(key: String): String? =
            if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

        private fun parsePositionAnchor(json: JSONObject?): ReadingPositionAnchor? =
            json?.stringOrNull("revisionId")?.let { ReadingPositionAnchor(it, json.stringOrNull("cfi")) }

        private fun parseBookListPage(
            root: JSONObject,
            page: Int,
            pageSize: Int,
            sharedLibraryId: String?,
        ): Pair<List<ServerBook>, Boolean> {
            val dataAny = root.opt("data")
            val arr = when (dataAny) {
                is JSONArray -> dataAny
                is JSONObject -> dataAny.optJSONArray("items")
                    ?: dataAny.optJSONArray("books")
                    ?: dataAny.optJSONArray("data")
                    ?: JSONArray()
                else -> JSONArray()
            }
            val books = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val fmt = obj.optString("format", "epub").lowercase()
                    if (fmt == "epub" || fmt == "txt") {
                        add(parseServerBook(obj, sharedLibraryId))
                    }
                }
            }
            val total = root.optJSONObject("meta")?.optInt("total", -1)
                ?: (dataAny as? JSONObject)?.optInt("total", -1)
                ?: root.optInt("total", -1)
            val hasMore = if (total >= 0) page * pageSize < total else arr.length() >= pageSize
            return books to hasMore
        }

        internal fun parseSharedVersions(work: JSONObject, libraryId: String): List<ServerBook> {
            val versions = work.optJSONArray("versions") ?: throw ServerException.InvalidResponse()
            return buildList {
                for (index in 0 until versions.length()) {
                    val version = versions.optJSONObject(index) ?: continue
                    if (version.optString("format").lowercase() !in setOf("epub", "txt")) continue
                    val versionId = version.stringOrNull("bookVersionId") ?: continue
                    val merged = JSONObject(version.toString()).apply {
                        put("id", versionId)
                        put("libraryVersionLinkId", version.stringOrNull("libraryVersionLinkId") ?: version.stringOrNull("id"))
                        put("libraryBookId", work.stringOrNull("id"))
                        put("defaultVersionLinkId", work.stringOrNull("defaultVersionLinkId"))
                        put("versionName", version.stringOrNull("name"))
                        put("versionStatus", version.stringOrNull("status"))
                        put("hiddenReason", work.stringOrNull("hiddenReason"))
                        put("hidden", work.optBoolean("hidden"))
                        put("workEffectiveHidden", work.optBoolean("effectiveHidden"))
                        put("effectiveHidden", work.optBoolean("effectiveHidden") || version.optString("status") == "unlisted")
                        put("pinnedAt", work.opt("pinnedAt"))
                        put("categoryPath", work.optJSONArray("categoryPath"))
                        put("tags", work.optJSONArray("tags"))
                        val effective = version.optJSONObject("effective")
                        put("title", effective?.stringOrNull("title") ?: version.stringOrNull("title") ?: work.optString("title"))
                        put("author", effective?.stringOrNull("author") ?: version.stringOrNull("author") ?: work.stringOrNull("author"))
                        put("authors", effective?.optJSONArray("authors") ?: version.optJSONArray("authors") ?: work.optJSONArray("authors"))
                        put("bookmeta", effective?.optJSONObject("bookmeta") ?: version.optJSONObject("meta"))
                        put("description", effective?.opt("description"))
                        put("coverKey", if (effective == null) work.stringOrNull("coverKey") else effective.stringOrNull("coverKey"))
                        put(
                            "coverPaletteKey",
                            effective?.stringOrNull("coverPaletteKey")
                                ?: version.stringOrNull("coverPaletteKey")
                                ?: work.stringOrNull("coverPaletteKey"),
                        )
                        put(
                            "coverPaletteId",
                            effective?.stringOrNull("coverPaletteId")
                                ?: version.stringOrNull("coverPaletteId")
                                ?: work.stringOrNull("coverPaletteId"),
                        )
                        put("kind", "shared")
                    }
                    add(parseServerBook(merged, sharedLibraryIdOverride = libraryId).copy(
                        rawBookmetaJson = version.optJSONObject("meta")?.toString(),
                    ))
                }
            }
        }

        private fun parseSharedWorkListPage(
            root: JSONObject,
            libraryId: String,
            page: Int,
            pageSize: Int,
        ): Pair<List<ServerBook>, Boolean> {
            val dataAny = root.opt("data")
            val arr = when (dataAny) {
                is JSONArray -> dataAny
                is JSONObject -> dataAny.optJSONArray("items")
                    ?: dataAny.optJSONArray("works")
                    ?: dataAny.optJSONArray("data")
                    ?: JSONArray()
                else -> JSONArray()
            }
            val books = buildList {
                for (i in 0 until arr.length()) {
                    val work = arr.optJSONObject(i) ?: continue
                    val versions = work.optJSONArray("versions")
                    if (versions != null) {
                        val supported = parseSharedVersions(work, libraryId)
                        val defaultLinkId = work.stringOrNull("defaultVersionLinkId")
                        val picked = supported.firstOrNull { it.libraryVersionLinkId == defaultLinkId }
                            ?: supported.firstOrNull()
                        if (picked != null) add(picked)
                    } else if (work.has("id")) {
                        val fmt = work.optString("format", "epub").lowercase()
                        if (fmt == "epub" || fmt == "txt") {
                            add(parseServerBook(work, sharedLibraryIdOverride = libraryId))
                        }
                    }
                }
            }
            val total = root.optJSONObject("meta")?.optInt("total", -1)
                ?: (dataAny as? JSONObject)?.optInt("total", -1)
                ?: root.optInt("total", -1)
            val hasMore = if (total >= 0) page * pageSize < total else arr.length() >= pageSize
            return books to hasMore
        }
    }
}

internal class BdTokenCookies(
    private val host: String,
    initialToken: String?,
    initialExpiresAtMs: Long?,
    isHttps: Boolean,
) {
    var current: Cookie? = initialToken?.let { token ->
        Cookie.Builder()
            .name(COOKIE_NAME)
            .value(token)
            .domain(host)
            .path("/")
            .apply {
                if (isHttps) secure()
                if (initialExpiresAtMs != null) expiresAt(initialExpiresAtMs)
            }
            .httpOnly()
            .build()
    }

    fun update(url: HttpUrl, headers: Headers) {
        if (!url.host.equals(host, ignoreCase = true)) return
        val updated = Cookie.parseAll(url, headers).lastOrNull { it.name == COOKIE_NAME } ?: return
        current = updated.takeIf { it.value.isNotEmpty() && it.expiresAt > System.currentTimeMillis() }
    }

    fun session(account: ServerAccount): ServerSession? = current?.let { cookie ->
        ServerSession(account, cookie.value, cookie.expiresAt.takeIf { cookie.persistent })
    }

    fun isCurrent(sent: Cookie?): Boolean = current === sent

    private companion object {
        const val COOKIE_NAME = "bd_token"
    }
}
