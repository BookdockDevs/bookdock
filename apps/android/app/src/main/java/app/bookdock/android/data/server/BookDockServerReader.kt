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

suspend fun BookDockServer.readerOpen(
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

internal suspend fun BookDockServer.prefetchReaderOpen(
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

internal fun BookDockServer.invalidateWarmedOpening(bookId: String? = null) {
    synchronized(warmOpeningLock) {
        if (bookId != null) openingGenerations[bookId] = (openingGenerations[bookId] ?: 0L) + 1
        if (bookId == null || warmedOpening?.bookId == bookId) warmedOpening = null
    }
}

private fun BookDockServer.readerOpeningUrl(bookId: String, cachedRevisionId: String?, metadataOnly: Boolean): HttpUrl {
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

private suspend fun BookDockServer.fetchReaderOpen(bookId: String, url: HttpUrl): ReaderOpenResponse? =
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

suspend fun BookDockServer.readerManifest(bookId: String, revisionId: String): String? = withContext(Dispatchers.IO) {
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

internal suspend fun BookDockServer.readerEntry(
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
fun BookDockServer.publicationMediaRequest(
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

/**
 * Builds an authenticated streaming request for an EPUB media entry by archive path
 * (used by native Media Overlay streaming over HTTP 206 Range).
 */
fun BookDockServer.publicationMediaRequestByPath(
    bookId: String,
    revisionId: String,
    path: String,
    mimeType: String = "audio/*",
): PublicationMediaRequest? {
    val activeAccount = account ?: return null
    val normalized = path.trim().removePrefix("/")
    if (normalized.isEmpty()) return null
    val url = apiUrl("books", bookId, "reader", "media").newBuilder()
        .addQueryParameter("revisionId", revisionId)
        .addQueryParameter("path", normalized)
        .build()
    val headers = cookies.session(activeAccount)?.let { session ->
        mapOf("Cookie" to "bd_token=${session.token}")
    } ?: emptyMap()
    return PublicationMediaRequest(
        url = url.toString(),
        headers = headers,
        mimeType = mimeType,
    )
}

suspend fun BookDockServer.searchPublication(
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

suspend fun BookDockServer.downloadBookRange(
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

suspend fun BookDockServer.downloadBookFile(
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

internal suspend fun BookDockServer.replacementRules(bookId: String?): JSONArray = withContext(Dispatchers.IO) {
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

internal suspend fun BookDockServer.replacementRuleList(bookId: String?): List<app.bookdock.android.data.device.ReaderReplacementRule> {
    val arr = replacementRules(bookId)
    return buildList {
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let(app.bookdock.android.data.device.ReaderReplacementRule::fromJson)?.let(::add)
        }
    }
}

internal suspend fun BookDockServer.createReplacementRule(
    fields: JSONObject,
): app.bookdock.android.data.device.ReaderReplacementRule = withContext(Dispatchers.IO) {
    val obj = postJson(apiUrl("replacements"), fields.toString()).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    app.bookdock.android.data.device.ReaderReplacementRule.fromJson(obj) ?: throw ServerException.InvalidResponse()
}

internal suspend fun BookDockServer.updateReplacementRule(
    id: String,
    fields: JSONObject,
): app.bookdock.android.data.device.ReaderReplacementRule = withContext(Dispatchers.IO) {
    val obj = putJson(apiUrl("replacements", id), fields.toString()).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    app.bookdock.android.data.device.ReaderReplacementRule.fromJson(obj) ?: throw ServerException.InvalidResponse()
}

internal suspend fun BookDockServer.deleteReplacementRule(id: String) = withContext(Dispatchers.IO) {
    deleteJson(apiUrl("replacements", id))
    Unit
}

internal suspend fun BookDockServer.setReplacementOverride(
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

internal suspend fun BookDockServer.batchDeleteReplacements(ids: List<String>) = withContext(Dispatchers.IO) {
    postJson(apiUrl("replacements", "batch-delete"), JSONObject().put("ruleIds", JSONArray(ids)).toString())
    Unit
}

internal suspend fun BookDockServer.reorderReplacements(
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

internal suspend fun BookDockServer.importReplacements(envelope: JSONObject): JSONObject = withContext(Dispatchers.IO) {
    postJson(apiUrl("replacements", "import"), envelope.toString())
}

/**
 * Streams per-rule replacement match counts from the server.
 * Returns `null` only when an older server returns a non-JSON 404, signaling local fallback.
 */
internal suspend fun BookDockServer.countReplacementMatches(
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

internal suspend fun BookDockServer.tocRules(): List<app.bookdock.android.data.device.InstanceTocRule> = withContext(Dispatchers.IO) {
    val data = getJson(apiUrl("toc-rules")).optJSONArray("data") ?: throw ServerException.InvalidResponse()
    buildList {
        for (i in 0 until data.length()) {
            data.optJSONObject(i)?.let(app.bookdock.android.data.device.InstanceTocRule::fromJson)?.let(::add)
        }
    }
}

internal suspend fun BookDockServer.createTocRule(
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

internal suspend fun BookDockServer.updateTocRule(
    id: String,
    fields: JSONObject,
): app.bookdock.android.data.device.InstanceTocRule = withContext(Dispatchers.IO) {
    val obj = putJson(apiUrl("toc-rules", id), fields.toString()).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    app.bookdock.android.data.device.InstanceTocRule.fromJson(obj) ?: throw ServerException.InvalidResponse()
}

internal suspend fun BookDockServer.deleteTocRule(id: String) = withContext(Dispatchers.IO) {
    deleteJson(apiUrl("toc-rules", id))
    Unit
}

internal suspend fun BookDockServer.seedTocRules(): List<app.bookdock.android.data.device.InstanceTocRule> = withContext(Dispatchers.IO) {
    val data = postJson(apiUrl("toc-rules", "seed"), "{}").optJSONArray("data")
        ?: throw ServerException.InvalidResponse()
    buildList {
        for (i in 0 until data.length()) {
            data.optJSONObject(i)?.let(app.bookdock.android.data.device.InstanceTocRule::fromJson)?.let(::add)
        }
    }
}

internal suspend fun BookDockServer.batchDeleteTocRules(ids: List<String>) = withContext(Dispatchers.IO) {
    postJson(apiUrl("toc-rules", "batch-delete"), JSONObject().put("ruleIds", JSONArray(ids)).toString())
    Unit
}

internal suspend fun BookDockServer.reorderTocRules(ids: List<String>): List<app.bookdock.android.data.device.InstanceTocRule> = withContext(Dispatchers.IO) {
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

internal suspend fun BookDockServer.importTocRules(envelope: JSONObject): JSONObject = withContext(Dispatchers.IO) {
    postJson(apiUrl("toc-rules", "import"), envelope.toString())
}

internal suspend fun BookDockServer.rebuildServerToc(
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

suspend fun BookDockServer.getProgress(bookId: String, background: Boolean = false): ReadingProgress? {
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

suspend fun BookDockServer.putProgress(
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

suspend fun BookDockServer.readingMarks(bookId: String, background: Boolean = false): List<ReaderMark> {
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


private fun JSONObject.attachImages(mark: ReaderMark, draftId: String?) {
    mark.images?.let { images ->
        require(images.size <= 20 && images.all { it.url != null })
        put("imageIds", JSONArray(images.map { it.id }))
        if (draftId != null) put("draftId", draftId)
    }
}

suspend fun BookDockServer.createMark(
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

suspend fun BookDockServer.editMark(mark: ReaderMark, draftId: String? = null): ReaderMark = withContext(Dispatchers.IO) {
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

suspend fun BookDockServer.deleteMark(markId: String): CatalogUndoReceipt? = withContext(Dispatchers.IO) {
    val root = deleteJson(apiUrl("annotations", markId))
    CatalogUndoReceipt.fromJson(root.optJSONObject("undo"))
        ?: CatalogUndoReceipt.fromJson(root.optJSONObject("data")?.optJSONObject("undo"))
}

suspend fun BookDockServer.undoCatalogMutation(token: String) {
    withContext(Dispatchers.IO) { postJson(apiUrl("undo", token), "{}") }
}


suspend fun BookDockServer.readerTheme(cached: ReaderThemeSource?): ReaderThemeSource =
    readerThemeWithStatus(cached).first

suspend fun BookDockServer.readerThemeWithStatus(cached: ReaderThemeSource?): Pair<ReaderThemeSource, Boolean> =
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

suspend fun BookDockServer.uploadFont(file: java.io.File, filename: String, mime: String): UploadedFont =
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

suspend fun BookDockServer.deleteFont(id: String) = withContext(Dispatchers.IO) {
    if (!Regex("^[A-Za-z0-9_-]{1,100}$").matches(id)) {
        throw ServerException.InvalidResponse("invalid_font_id")
    }
    deleteJson(apiUrl("fonts", id))
    Unit
}

suspend fun BookDockServer.updateFontOrder(ids: List<String>) = withContext(Dispatchers.IO) {
    val userId = account?.userId ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
    val route = apiUrl("settings").newBuilder().addQueryParameter("expectedUserId", userId).build()
    val payload = JSONObject().put("fontOrder", JSONArray(ids))
    putJson(route, payload.toString())
    Unit
}

suspend fun BookDockServer.updateFontPreference(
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

suspend fun BookDockServer.downloadFontExport(ids: List<String>, targetDir: java.io.File): Pair<String, java.io.File> =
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

private fun BookDockServer.parseFontPreferences(obj: JSONObject): Map<String, app.bookdock.android.model.FontPreference> =
    buildMap {
        obj.keys().forEach { id ->
            app.bookdock.android.model.FontPreference.fromJson(obj.optJSONObject(id))
                ?.let { put(id, it) }
        }
    }

internal fun BookDockServer.parseContentDispositionFilename(header: String?): String? {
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

suspend fun BookDockServer.patchReaderPreset(presetId: String, patch: JSONObject): String = updateReadingConfig { config ->
    if (!ReaderThemeSource.applyPresetPatch(config, presetId, patch)) {
        throw ServerException.InvalidResponse("missing_reader_preset")
    }
}

suspend fun BookDockServer.updateReadingConfig(edit: (JSONObject) -> Unit): String = withContext(Dispatchers.IO) {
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

suspend fun BookDockServer.readerThemeResource(kind: String, id: String): PublicationEntryBytes = withContext(Dispatchers.IO) {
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

suspend fun BookDockServer.currentInstanceThemes(): JSONObject = withContext(Dispatchers.IO) {
    val data = getJson(apiUrl("reading-themes", "instance")).optJSONObject("data")
        ?: throw ServerException.InvalidResponse("missing_instance_themes")
    data
}

suspend fun BookDockServer.uploadThemeAsset(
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

suspend fun BookDockServer.deleteThemeAsset(id: String) = withContext(Dispatchers.IO) {
    deleteJson(apiUrl("reading-themes", "assets", id))
    Unit
}

suspend fun BookDockServer.publishInstanceThemes(items: List<JSONObject>) = withContext(Dispatchers.IO) {
    val payload = JSONObject().put("items", JSONArray(items))
    postJson(apiUrl("reading-themes", "instance"), payload.toString())
    Unit
}

suspend fun BookDockServer.deleteInstanceThemeItem(apiKind: String, id: String) = withContext(Dispatchers.IO) {
    deleteJson(apiUrl("reading-themes", "instance", apiKind, id))
    Unit
}

suspend fun BookDockServer.updateThemeOrder(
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
suspend fun BookDockServer.editAccountThemes(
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

