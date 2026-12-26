package app.bookdock.android.data.server

import app.bookdock.android.model.AccountProfile
import app.bookdock.android.model.ReaderThemeSource
import app.bookdock.android.model.ReadingPositionAnchor
import app.bookdock.android.model.ReadingProgress
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerBook
import app.bookdock.android.model.ServerLibrary
import app.bookdock.android.model.ServerSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

sealed class ServerException(message: String) : IOException(message) {
    class InvalidAddress : ServerException("invalid_address")
    class InvalidResponse(detail: String = "invalid_response") : ServerException(detail)
    class SyncUnsupported : ServerException("sync_unsupported")
    class Transport(cause: Throwable) : ServerException(cause.message ?: "network_error") {
        init {
            initCause(cause)
        }
    }

    class Api(
        val httpStatus: Int,
        val code: String?,
        val serverMessage: String?,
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
    val initialEntryBase64: String?,
)

data class PublicationEntryBytes(
    val mime: String,
    val bytes: ByteArray,
)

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

    @Volatile
    private var readerOpenUnavailableUntilMs: Long = 0L

    private val authLock = Any()
    private var invalidated = false
    private val cookies = BdTokenCookies(
        host = baseUrl.host,
        initialToken = initialSession?.token,
        initialExpiresAtMs = initialSession?.expiresAtMs,
        isHttps = baseUrl.isHttps,
    )

    private val client: OkHttpClient = OkHttpClient.Builder()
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

    suspend fun me(): AccountProfile = withContext(Dispatchers.IO) {
        val root = getJson(apiUrl("auth", "me"))
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
        val userObj = data.optJSONObject("user") ?: data
        parseAccountProfile(userObj)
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

    suspend fun listPersonalBooks(page: Int = 1, pageSize: Int = 50): Pair<List<ServerBook>, Boolean> =
        withContext(Dispatchers.IO) {
            val url = apiUrl("books").newBuilder()
                .addQueryParameter("page", page.toString())
                .addQueryParameter("pageSize", pageSize.toString())
                .addQueryParameter("sortBy", "recent")
                .addQueryParameter("sortOrder", "desc")
                .build()
            val root = getJson(url)
            parseBookListPage(root, page, pageSize, sharedLibraryId = null)
        }

    suspend fun listSharedLibraryBooks(
        libraryId: String,
        page: Int = 1,
        pageSize: Int = 50,
    ): Pair<List<ServerBook>, Boolean> = withContext(Dispatchers.IO) {
        val url = apiUrl("libraries", libraryId, "books").newBuilder()
            .addQueryParameter("page", page.toString())
            .addQueryParameter("pageSize", pageSize.toString())
            .addQueryParameter("sortBy", "recent")
            .addQueryParameter("sortOrder", "desc")
            .build()
        val root = getJson(url)
        parseSharedWorkListPage(root, libraryId, page, pageSize)
    }

    suspend fun bookDetail(bookId: String): ServerBook = withContext(Dispatchers.IO) {
        val root = getJson(apiUrl("books", bookId))
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
        parseServerBook(data)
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

    suspend fun moveBookToTrash(bookId: String, deleteReadingData: Boolean = false) = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("ids", JSONArray(listOf(bookId)))
            put("deleteUserData", deleteReadingData)
        }
        postJson(apiUrl("books", "batch", "trash"), payload.toString())
        Unit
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
    ): ReaderOpenResponse? = withContext(Dispatchers.IO) {
        if (System.currentTimeMillis() < readerOpenUnavailableUntilMs) return@withContext null
        val activeUserId = account?.userId ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val url = apiUrl("books", bookId, "reader", "open").newBuilder()
            .addQueryParameter("expectedUserId", activeUserId)
            .apply {
                if (!cachedRevisionId.isNullOrEmpty()) addQueryParameter("cachedRevisionId", cachedRevisionId)
                if (metadataOnly) addQueryParameter("metadataOnly", "1")
            }
            .build()
        try {
            val root = getJson(url)
            val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
            val bookObj = data.optJSONObject("book") ?: throw ServerException.InvalidResponse()
            val progressObj = data.optJSONObject("progress")
            val pubObj = data.optJSONObject("publication")
            val mode = pubObj?.optString("mode")?.takeIf { it.isNotBlank() } ?: "file"
            val manifestObj = pubObj?.optJSONObject("manifest")
            val initialEntry = pubObj?.optJSONObject("initialEntry")
            ReaderOpenResponse(
                book = parseServerBook(bookObj),
                progress = progressObj?.let { parseProgress(it) },
                publicationMode = mode,
                manifestJson = manifestObj?.toString(),
                initialEntryPath = initialEntry?.optString("path")?.takeIf { it.isNotBlank() },
                initialEntryMime = initialEntry?.optString("mediaType")?.takeIf { it.isNotBlank() }
                    ?: initialEntry?.optString("mime")?.takeIf { it.isNotBlank() },
                initialEntryBase64 = initialEntry?.optString("dataBase64")?.takeIf { it.isNotBlank() }
                    ?: initialEntry?.optString("base64")?.takeIf { it.isNotBlank() },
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
    }

    suspend fun readerManifest(bookId: String, revisionId: String): String? = withContext(Dispatchers.IO) {
        val url = apiUrl("books", bookId, "reader", "manifest").newBuilder()
            .addQueryParameter("revisionId", revisionId)
            .build()
        try {
            val root = getJson(url)
            val data = root.optJSONObject("data") ?: return@withContext null
            if (data.optInt("formatVersion", 1) != 1) return@withContext null
            data.toString()
        } catch (e: ServerException.Api) {
            if ((e.httpStatus == 404 && e.code == null) || e.httpStatus == 415) null else throw e
        }
    }

    suspend fun readerEntry(
        bookId: String,
        revisionId: String,
        path: String,
        requestTag: Any? = null,
    ): PublicationEntryBytes =
        withContext(Dispatchers.IO) {
            val url = apiUrl("books", bookId, "reader", "entry").newBuilder()
                .addQueryParameter("revisionId", revisionId)
                .addQueryParameter("path", path)
                .build()
            val req = Request.Builder()
                .url(url)
                .apply { if (requestTag != null) tag(requestTag) }
                .get()
                .build()
            executeRaw(req) { response ->
                val mime = response.header("Content-Type")?.substringBefore(';')?.trim()
                    ?: "application/octet-stream"
                val bytes = response.body?.bytes() ?: ByteArray(0)
                PublicationEntryBytes(mime = mime, bytes = bytes)
            }
        }

    suspend fun downloadBookRange(
        bookId: String,
        revisionId: String,
        offset: Long,
        length: Int,
        requestTag: Any? = null,
    ): ByteArray? = withContext(Dispatchers.IO) {
        val end = offset + length - 1
        val url = apiUrl("books", bookId, "file").newBuilder()
            .addQueryParameter("reader", "1")
            .addQueryParameter("revisionId", revisionId)
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Range", "bytes=$offset-$end")
            .apply { if (requestTag != null) tag(requestTag) }
            .get()
            .build()
        executeRaw(req) { response ->
            if (response.code != 206) return@executeRaw null
            response.body?.bytes()
        }
    }

    fun cancelRequests(tag: Any) {
        for (call in client.dispatcher.queuedCalls()) {
            if (call.request().tag() == tag) call.cancel()
        }
        for (call in client.dispatcher.runningCalls()) {
            if (call.request().tag() == tag) call.cancel()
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
        executeRaw(req) { response ->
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

    suspend fun getProgress(bookId: String): ReadingProgress? = withContext(Dispatchers.IO) {
        val activeUserId = account?.userId ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val url = apiUrl("progress", bookId).newBuilder()
            .addQueryParameter("expectedUserId", activeUserId)
            .build()
        val root = getJson(url)
        val data = root.optJSONObject("data") ?: return@withContext null
        parseProgress(data)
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
        val root = putJson(apiUrl("progress", bookId), payload.toString())
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
        parseProgress(data)
    }

    suspend fun fetchCoverBytes(bookId: String, coverUrl: String?): ByteArray? = withContext(Dispatchers.IO) {
        val url = if (!coverUrl.isNullOrBlank() && coverUrl.startsWith("/")) {
            baseUrl.resolve(coverUrl) ?: apiUrl("books", bookId, "cover")
        } else {
            apiUrl("books", bookId, "cover")
        }
        try {
            val req = Request.Builder().url(url).get().build()
            executeRaw(req) { response -> response.body?.bytes() }
        } catch (e: ServerException.Api) {
            if (e.httpStatus in setOf(401, 403, 404)) null else null
        } catch (_: Exception) {
            null
        }
    }

    suspend fun readerTheme(cached: ReaderThemeSource?): ReaderThemeSource = withContext(Dispatchers.IO) {
        val settings = readerSettings()
        val preferences = settings.optJSONObject("fontPreferences") ?: JSONObject()
        val hidden = preferences.keys().asSequence().filter {
            preferences.optJSONObject(it)?.optBoolean("enabled", true) == false
        }.toSet()
        val fonts = try {
            val entries = getJson(apiUrl("fonts")).optJSONArray("data") ?: JSONArray()
            (0 until entries.length()).mapNotNull { entries.optJSONObject(it)?.stringOrNull("id") }
        } catch (e: ServerException) {
            if (e.isTransportFailure) cached?.availableFonts.orEmpty() else emptyList()
        }
        val instanceThemes = try {
            getJson(apiUrl("reading-themes", "instance")).optJSONObject("data")?.toString()
        } catch (e: ServerException) {
            if (e.isTransportFailure) cached?.instanceThemes else null
        }
        ReaderThemeSource(
            readingConfig = settings.stringOrNull("readingConfig"),
            customThemes = settings.stringOrNull("customThemes"),
            instanceThemes = instanceThemes,
            availableFonts = fonts,
            hiddenFontIDs = hidden,
        )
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

    private fun readerSettings(): JSONObject =
        getJson(apiUrl("settings")).optJSONObject("data") ?: throw ServerException.InvalidResponse()

    private fun apiUrl(vararg segments: String): HttpUrl {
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

    private fun getJson(url: HttpUrl): JSONObject {
        val req = Request.Builder().url(url).get().build()
        return executeJson(req)
    }

    private fun postJson(url: HttpUrl, json: String): JSONObject {
        val req = Request.Builder()
            .url(url)
            .post(json.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return executeJson(req)
    }

    private fun putJson(url: HttpUrl, json: String): JSONObject {
        val req = Request.Builder()
            .url(url)
            .put(json.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return executeJson(req)
    }

    private fun patchJson(url: HttpUrl, json: String): JSONObject {
        val req = Request.Builder()
            .url(url)
            .patch(json.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return executeJson(req)
    }

    private fun executeJson(request: Request): JSONObject = executeRaw(request) { response ->
        val text = response.body?.string().orEmpty()
        try {
            JSONObject(text)
        } catch (_: Exception) {
            throw ServerException.InvalidResponse("invalid_json")
        }
    }

    private fun <T> executeRaw(request: Request, onSuccess: (okhttp3.Response) -> T): T {
        val sent = synchronized(authLock) {
            if (invalidated) throw ServerException.Api(401, "UNAUTHORIZED", null)
            cookies.current?.takeIf { it.matches(request.url) }
        }
        val authenticatedRequest = if (sent == null) request else request.newBuilder()
            .header("Cookie", "${sent.name}=${sent.value}")
            .build()
        val response = try {
            client.newCall(authenticatedRequest).execute()
        } catch (e: Exception) {
            if (e is UnknownHostException || e is ConnectException || e is SocketTimeoutException || e is IOException) {
                throw ServerException.Transport(e)
            }
            throw e
        }
        return response.use { resp ->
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
                        client.dispatcher.cancelAll()
                        onUnauthorized?.invoke(this, expiredAccount)
                    }
                }
                throw ServerException.Api(
                    httpStatus = resp.code,
                    code = errObj?.optString("code")?.takeIf { it.isNotBlank() },
                    serverMessage = errObj?.optString("message")?.takeIf { it.isNotBlank() },
                )
            }
        }
    }

    companion object {
        private const val MAX_READER_FILE_BYTES = 512L * 1024L * 1024L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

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

        internal fun parseAccountProfile(obj: JSONObject): AccountProfile = AccountProfile(
            id = obj.getString("id"),
            username = obj.optString("username", ""),
            displayName = obj.optString("displayName").takeIf { it.isNotBlank() }
                ?: obj.optString("nickname").takeIf { it.isNotBlank() },
            role = obj.optString("role").takeIf { it.isNotBlank() },
            avatarUrl = obj.optString("avatarUrl").takeIf { it.isNotBlank() },
        )

        internal fun parseLibrary(obj: JSONObject): ServerLibrary = ServerLibrary(
            id = obj.getString("id"),
            name = obj.optString("name", ""),
            type = obj.optString("type", "private"),
            visibility = obj.optString("visibility").takeIf { it.isNotBlank() },
            relation = obj.optString("relation").takeIf { it.isNotBlank() },
            workCount = obj.optInt("workCount", 0),
            ownerUsername = obj.optString("ownerUsername").takeIf { it.isNotBlank() },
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
                revisionId = obj.optString("revisionId").takeIf { it.isNotBlank() }
                    ?: obj.optString("contentRevisionId").takeIf { it.isNotBlank() }
                    ?: obj.optString("activeRevisionId").takeIf { it.isNotBlank() },
                versionId = obj.optString("versionId").takeIf { it.isNotBlank() }
                    ?: obj.optString("bookVersionId").takeIf { it.isNotBlank() },
                sharedLibraryId = sharedLibraryIdOverride
                    ?: obj.optString("sharedLibraryId").takeIf { it.isNotBlank() },
                libraryVersionLinkId = obj.optString("libraryVersionLinkId").takeIf { it.isNotBlank() },
                coverUrl = obj.optString("coverUrl").takeIf { it.isNotBlank() },
                coverPaletteKey = obj.optString("coverPaletteKey").takeIf { it.isNotBlank() },
                coverPaletteId = obj.optString("coverPaletteId").takeIf { it.isNotBlank() },
                progressPercent = progressVal.coerceIn(0.0, 100.0),
                readStatus = obj.optString("readStatus").takeIf { it.isNotBlank() },
                lastReadAtMs = obj.optLong("lastReadAt").takeIf { it > 0L },
                createdAtMs = obj.optLong("createdAt").takeIf { it > 0L },
                updatedAtMs = obj.optLong("updatedAt").takeIf { it > 0L },
                deletedAtMs = obj.optLong("deletedAt").takeIf { it > 0L },
                pinned = pinned,
                hidden = obj.optBoolean("hidden", false),
                fileSize = obj.optLong("fileSize", obj.optLong("size", 0L)),
                wordCount = obj.optInt("wordCount", 0).takeIf { it > 0 },
                description = obj.stringOrNull("description") ?: bookmeta?.stringOrNull("description"),
                publisher = obj.stringOrNull("publisher") ?: bookmeta?.stringOrNull("publisher"),
                language = obj.stringOrNull("language") ?: bookmeta?.stringOrNull("language"),
                published = obj.stringOrNull("published") ?: bookmeta?.stringOrNull("published"),
                isbn = obj.stringOrNull("isbn") ?: bookmeta?.stringOrNull("isbn"),
                series = obj.stringOrNull("series") ?: bookmeta?.stringOrNull("series"),
                seriesIndex = when {
                    obj.has("seriesIndex") && !obj.isNull("seriesIndex") -> obj.optDouble("seriesIndex")
                    bookmeta != null && bookmeta.has("seriesIndex") && !bookmeta.isNull("seriesIndex") -> bookmeta.optDouble("seriesIndex")
                    else -> null
                },
            )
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
                chapter = obj.optString("chapter").takeIf { it.isNotBlank() },
                chapterHref = obj.optString("chapterHref").takeIf { it.isNotBlank() },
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
                ?: -1
            val hasMore = if (total >= 0) page * pageSize < total else arr.length() >= pageSize
            return books to hasMore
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
                    if (versions != null && versions.length() > 0) {
                        val defaultLinkId = work.optString("defaultVersionLinkId")
                        var picked: JSONObject? = null
                        for (j in 0 until versions.length()) {
                            val v = versions.optJSONObject(j) ?: continue
                            val fmt = v.optString("format", "").lowercase()
                            if (fmt !in setOf("epub", "txt")) continue
                            if (picked == null) picked = v
                            if (v.optString("libraryVersionLinkId") == defaultLinkId || v.optString("id") == defaultLinkId) {
                                picked = v
                                break
                            }
                        }
                        if (picked != null) {
                            val merged = JSONObject(picked.toString()).apply {
                                if (!has("title") || optString("title").isBlank()) {
                                    put("title", work.optString("title", ""))
                                }
                                if (!has("authors") && work.has("authors")) {
                                    put("authors", work.optJSONArray("authors"))
                                }
                                put("kind", "shared")
                            }
                            add(parseServerBook(merged, sharedLibraryIdOverride = libraryId))
                        }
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
                ?: -1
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
