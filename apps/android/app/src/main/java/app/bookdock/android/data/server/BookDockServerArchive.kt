package app.bookdock.android.data.server


import app.bookdock.android.model.AccountProfile
import app.bookdock.android.model.BookdockJson
import app.bookdock.android.model.CatalogUndoReceipt
import app.bookdock.android.model.ChapterProgressSource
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
import kotlinx.serialization.Serializable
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

@Serializable
private data class WireBookChapter(
    val id: String? = null,
    val title: String = "",
    val level: Int = 1,
    val startOffset: Long? = null,
    val endOffset: Long? = null,
    val wordCount: Int? = null,
)

@Serializable
private data class WireBookChaptersEnvelope(
    val data: List<WireBookChapter> = emptyList(),
)

suspend fun BookDockServer.bookChapters(
    bookId: String,
    showHidden: Boolean = false,
): List<ChapterProgressSource> = withContext(Dispatchers.IO) {
    val url = apiUrl("books", bookId, "chapters").newBuilder().apply {
        if (showHidden) addQueryParameter("showHidden", "1")
    }.build()
    val envelope = BookdockJson.decodeFromString<WireBookChaptersEnvelope>(getJson(url).toString())
    envelope.data.mapIndexed { index, ch ->
        ChapterProgressSource(
            id = ch.id?.takeIf { it.isNotBlank() } ?: "ch-$index",
            title = ch.title,
            level = ch.level,
            startOffset = ch.startOffset,
            endOffset = ch.endOffset,
            wordCount = ch.wordCount,
        )
    }
}

suspend fun BookDockServer.readingSummary(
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

suspend fun BookDockServer.readingDaily(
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

suspend fun BookDockServer.readingHourly(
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

suspend fun BookDockServer.readingByBook(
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

suspend fun BookDockServer.readingByCategory(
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

suspend fun BookDockServer.readingByTag(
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
suspend fun BookDockServer.archiveBooks(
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

suspend fun BookDockServer.archiveBookRecords(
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


suspend fun BookDockServer.fetchReadingGoals(): Pair<app.bookdock.android.model.ReadingGoals, Boolean> =
    withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("settings")).optJSONObject("data") ?: throw ServerException.InvalidResponse()
        if (data.has("readingGoals")) {
            Pair(app.bookdock.android.model.ReadingGoals.fromJson(data.optJSONObject("readingGoals")), true)
        } else {
            Pair(app.bookdock.android.model.ReadingGoals(), false)
        }
    }

suspend fun BookDockServer.updateReadingGoals(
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

suspend fun BookDockServer.readingBookOverview(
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

suspend fun BookDockServer.readingBookSessionsPage(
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

suspend fun BookDockServer.updateReadingSession(
    sessionId: String,
    input: app.bookdock.android.model.ArchiveTimeInput,
) = withContext(Dispatchers.IO) {
    val body = input.toJsonPayload(includeFinished = false)
    putJson(apiUrl("reading-records", "sessions", sessionId), body.toString())
}

suspend fun BookDockServer.updateReadingCompletion(
    completionId: String,
    completedAt: Long,
) = withContext(Dispatchers.IO) {
    val body = JSONObject().put("completedAt", completedAt)
    putJson(apiUrl("reading-records", "completions", completionId), body.toString())
}

/** Deletes server archive data in `scope` (`time`, `notes`, `all`); returns whether any archive remains. */
suspend fun BookDockServer.deleteBookArchive(bookVersionId: String, scope: String): Boolean = withContext(Dispatchers.IO) {
    val url = apiUrl("archive", "books", bookVersionId).newBuilder()
        .addQueryParameter("scope", scope)
        .build()
    val root = deleteJson(url)
    val data = root.optJSONObject("data")
    data?.getBoolean("remaining") ?: throw ServerException.InvalidResponse()
}

suspend fun BookDockServer.archiveDataExport(
    scope: app.bookdock.android.model.ArchiveScope,
    bookId: String? = null,
): JSONObject = withContext(Dispatchers.IO) {
    val url = apiUrl("archive", "data-export").newBuilder().apply {
        addQueryParameter("scope", scope.rawValue)
        if (!bookId.isNullOrBlank()) addQueryParameter("bookId", bookId)
    }.build()
    getJson(url).optJSONObject("data") ?: throw ServerException.InvalidResponse()
}

suspend fun BookDockServer.weReadImportBooks(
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

suspend fun BookDockServer.previewWeReadImport(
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

suspend fun BookDockServer.previewLegadoImport(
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

suspend fun BookDockServer.importReadingHistory(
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

suspend fun BookDockServer.startWeReadLogin(): app.bookdock.android.model.WeReadLoginStart = withContext(Dispatchers.IO) {
    val data = postJson(apiUrl("reading-imports", "weread", "web-login"), "{}")
        .optJSONObject("data") ?: throw ServerException.InvalidResponse()
    app.bookdock.android.model.WeReadLoginStart.fromJson(data) ?: throw ServerException.InvalidResponse()
}

suspend fun BookDockServer.weReadLoginStatus(id: String): app.bookdock.android.model.WeReadLoginStatus = withContext(Dispatchers.IO) {
    val data = getJson(apiUrl("reading-imports", "weread", "web-login", id))
        .optJSONObject("data") ?: throw ServerException.InvalidResponse()
    app.bookdock.android.model.WeReadLoginStatus.fromJson(data)
}

suspend fun BookDockServer.cancelWeReadLogin(id: String) = withContext(Dispatchers.IO) {
    deleteJson(apiUrl("reading-imports", "weread", "web-login", id))
}

suspend fun BookDockServer.weReadSessionStatus(): app.bookdock.android.model.WeReadSessionStatus = withContext(Dispatchers.IO) {
    val data = getJson(apiUrl("reading-imports", "weread", "web-session"))
        .optJSONObject("data") ?: throw ServerException.InvalidResponse()
    app.bookdock.android.model.WeReadSessionStatus.fromJson(data)
}

suspend fun BookDockServer.disconnectWeReadSession() = withContext(Dispatchers.IO) {
    deleteJson(apiUrl("reading-imports", "weread", "web-session"))
}

suspend fun BookDockServer.archiveLocatorReport(
    archiveId: String,
    targetBookVersionId: String,
): app.bookdock.android.model.ArchiveLocatorReport = withContext(Dispatchers.IO) {
    val body = JSONObject().put("targetBookVersionId", targetBookVersionId)
    val data = postJson(apiUrl("reading-imports", "archives", archiveId, "locator-report"), body.toString())
        .optJSONObject("data") ?: throw ServerException.InvalidResponse()
    app.bookdock.android.model.ArchiveLocatorReport.fromJson(data)
}

suspend fun BookDockServer.mountArchive(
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

suspend fun BookDockServer.claimReadingTimer(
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

suspend fun BookDockServer.releaseReadingTimer(userId: String, deviceId: String, activityAt: Long) =
    withContext(Dispatchers.IO) {
        val body = JSONObject().put("expectedUserId", userId).put("deviceId", deviceId)
            .put("activityAt", activityAt)
        val data = postJson(apiUrl("reading-records", "release"), body.toString()).optJSONObject("data")
        if (data?.opt("ok") != true) throw ServerException.InvalidResponse()
    }

suspend fun BookDockServer.addReadingSession(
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

suspend fun BookDockServer.deleteReadingSession(sessionId: String) = withContext(Dispatchers.IO) {
    deleteJson(apiUrl("reading-records", "sessions", sessionId))
}

suspend fun BookDockServer.addReadingCompletion(bookId: String, completedAtMs: Long): app.bookdock.android.model.ReadingCompletion =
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

suspend fun BookDockServer.deleteReadingCompletion(completionId: String) = withContext(Dispatchers.IO) {
    deleteJson(apiUrl("reading-records", "completions", completionId))
}

private fun BookDockServer.parseReadingSession(obj: JSONObject, fallbackBookId: String): app.bookdock.android.model.ReadingSession? {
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

