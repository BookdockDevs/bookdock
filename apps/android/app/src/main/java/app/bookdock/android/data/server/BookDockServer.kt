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

    internal val fontPreferenceMutex = Mutex()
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
    internal var readerOpenUnavailableUntilMs: Long = 0L


    internal val warmOpeningLock = Any()
    internal var warmedOpening: WarmedOpening? = null
    internal val openingGenerations = mutableMapOf<String, Long>()

    internal val readerRequests = ReaderRequestScheduler()

    internal val authLock = Any()
    internal var invalidated = false
    internal val cookies = BdTokenCookies(
        host = baseUrl.host,
        initialToken = initialSession?.token,
        initialExpiresAtMs = initialSession?.expiresAtMs,
        isHttps = baseUrl.isHttps,
    )

    internal val client: OkHttpClient = OkHttpClient.Builder()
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


    internal fun readerSettings(): JSONObject =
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

    internal fun executeJson(request: Request): JSONObject = executeRaw(request, onSuccess = ::parseJsonResponse)

    internal suspend fun getReaderJson(url: HttpUrl): JSONObject =
        executeReaderRaw(Request.Builder().url(url).get().build(), onSuccess = ::parseJsonResponse)

    // Scheduled reads run on IO. Bind cancellation to the call for both headers and body reads.
    internal suspend fun <T> executeReaderRaw(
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

    internal fun parseJsonResponse(response: okhttp3.Response): JSONObject {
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


    // --- Social: Reviews, Discussions, Profile, Activity & Notifications ---

    internal val reviewContextCache = java.util.concurrent.ConcurrentHashMap<String, app.bookdock.android.model.InstanceReviewContext>()
    internal val profileCache = KeyedSessionCache<String, app.bookdock.android.model.ReaderProfile>(30_000L, 32)
    internal val personalActivityCache = KeyedSessionCache<String, app.bookdock.android.model.ActivityPage>(30_000L, 32)
    internal val libraryActivityCache = KeyedSessionCache<String, app.bookdock.android.model.ActivityPage>(30_000L, 32)
    internal val notificationInboxCache = KeyedSessionCache<Boolean, app.bookdock.android.model.InteractionPage<app.bookdock.android.model.ReaderNotification>>(30_000L, 32)
    @Volatile internal var lastUnreadNotificationCount: Int? = null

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


    companion object {
        internal val JSON_MEDIA_TYPE = app.bookdock.android.data.server.JSON_MEDIA_TYPE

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

        internal fun parseCatalogSyncPage(data: JSONObject): CatalogSyncPage =
            app.bookdock.android.data.server.parseCatalogSyncPage(data)

        internal fun parseInstanceInfo(obj: JSONObject): InstanceInfo =
            app.bookdock.android.data.server.parseInstanceInfo(obj)

        internal fun parseAccountProfile(obj: JSONObject): AccountProfile =
            app.bookdock.android.data.server.parseAccountProfile(obj)

        internal fun parseLibrary(obj: JSONObject): ServerLibrary =
            app.bookdock.android.data.server.parseLibrary(obj)

        internal fun parseInvitePreview(obj: JSONObject): LibraryInvitePreview =
            app.bookdock.android.data.server.parseInvitePreview(obj)

        internal fun joinedLibrary(data: JSONObject, library: ServerLibrary, invite: Boolean): ServerLibrary =
            app.bookdock.android.data.server.joinedLibrary(data, library, invite)

        internal fun parseShelf(obj: JSONObject): ServerShelf =
            app.bookdock.android.data.server.parseShelf(obj)

        internal fun parseCategory(obj: JSONObject): ServerCategory =
            app.bookdock.android.data.server.parseCategory(obj)

        internal fun parseTag(obj: JSONObject): ServerTag =
            app.bookdock.android.data.server.parseTag(obj)

        internal fun parseServerBook(obj: JSONObject, sharedLibraryIdOverride: String? = null): ServerBook =
            app.bookdock.android.data.server.parseServerBook(obj, sharedLibraryIdOverride)

        internal fun parseSharedVersions(work: JSONObject, libraryId: String): List<ServerBook> =
            app.bookdock.android.data.server.parseSharedVersions(work, libraryId)

        internal fun parseProgress(obj: JSONObject): ReadingProgress =
            app.bookdock.android.data.server.parseProgress(obj)
    }
}
