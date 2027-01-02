package app.bookdock.android.data.server

import app.bookdock.android.model.AccountProfile
import app.bookdock.android.model.BookdockJson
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
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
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

@Serializable
private data class WireAccountProfile(
    val id: String,
    val username: String = "",
    val displayName: String? = null,
    val nickname: String? = null,
    val role: String? = null,
    val avatarKey: String? = null,
    val avatarUrl: String? = null,
    val bio: String? = null,
)

@Serializable
private data class WireInvitePreview(
    val libraryId: String,
    val name: String,
    val description: String? = null,
    val workCount: Int = 0,
    val memberCount: Int = 0,
    val relation: String? = null,
)

@Serializable
private data class WireDirectoryShelf(
    val id: String,
    val name: String = "",
    val bookCount: Int? = null,
    val count: Int? = null,
    val pinned: Boolean = false,
    val hidden: Boolean = false,
    val sortOrder: Int = 0,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Serializable
private data class WireDirectoryCategory(
    val id: String,
    val path: List<String> = emptyList(),
    val name: String? = null,
    val parentId: String? = null,
    val bookCount: Int? = null,
    val count: Int? = null,
    val subtreeBookCount: Int? = null,
    val pinned: Boolean = false,
    val hidden: Boolean = false,
    val sortOrder: Int = 0,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Serializable
private data class WireDirectoryTag(
    val name: String = "",
    val bookCount: Int? = null,
    val count: Int? = null,
    val pinned: Boolean = false,
    val hidden: Boolean = false,
    val sortOrder: Int = 0,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Serializable
private data class WireReadingProgress(
    val cfi: String? = null,
    val contentCfi: String? = null,
    val fraction: Double? = null,
    val percent: Double? = null,
    val chapter: String? = null,
    val chapterHref: String? = null,
    val updatedAt: Long? = null,
    val progressRevisionId: String? = null,
    val revisionId: String? = null,
    val locationAvailable: Boolean = true,
    val positionAnchor: ReadingPositionAnchor? = null,
    val positionFallback: ReadingPositionAnchor? = null,
)

internal fun parseInstanceInfo(obj: JSONObject): InstanceInfo {
    val decoded = BookdockJson.decodeFromString(InstanceInfo.serializer(), obj.toString())
    return decoded.copy(uploadMaxBytes = decoded.uploadMaxBytes?.takeIf { it > 0L })
}

internal fun parseAccountProfile(obj: JSONObject): AccountProfile {
    val wire = BookdockJson.decodeFromString(WireAccountProfile.serializer(), obj.toString())
    return AccountProfile(
        id = wire.id,
        username = wire.username,
        displayName = wire.displayName?.takeIf { it.isNotBlank() } ?: wire.nickname?.takeIf { it.isNotBlank() },
        role = wire.role?.takeIf { it.isNotBlank() },
        avatarKey = wire.avatarKey?.takeIf { it.isNotBlank() },
        avatarUrl = wire.avatarUrl?.takeIf { it.isNotBlank() },
        bio = wire.bio?.takeIf { it.isNotBlank() },
    )
}

internal fun parseLibrary(obj: JSONObject): ServerLibrary {
    val wire = BookdockJson.decodeFromString(ServerLibrary.serializer(), obj.toString())
    return wire.copy(
        description = wire.description?.takeIf { it.isNotBlank() },
        visibility = wire.visibility?.takeIf { it.isNotBlank() },
        relation = wire.relation?.takeIf { it.isNotBlank() },
        ownerUsername = wire.ownerUsername?.takeIf { it.isNotBlank() },
    )
}

internal fun parseInvitePreview(obj: JSONObject): LibraryInvitePreview {
    val wire = BookdockJson.decodeFromString(WireInvitePreview.serializer(), obj.toString())
    return LibraryInvitePreview(
        libraryId = wire.libraryId,
        libraryName = wire.name,
        description = wire.description?.takeIf { it.isNotBlank() },
        workCount = wire.workCount,
        memberCount = wire.memberCount,
        relation = wire.relation?.takeIf { it.isNotBlank() },
    )
}

internal fun joinedLibrary(data: JSONObject, library: ServerLibrary, invite: Boolean): ServerLibrary {
    if (invite && data.getString("libraryId") != library.id) throw ServerException.InvalidResponse()
    val joined = library.copy(relation = data.getString("relation"))
    if (!joined.isJoined) throw ServerException.InvalidResponse()
    return joined
}

internal fun parseShelf(obj: JSONObject): ServerShelf {
    val wire = BookdockJson.decodeFromString(WireDirectoryShelf.serializer(), obj.toString())
    return ServerShelf(
        id = wire.id,
        name = wire.name,
        bookCount = wire.bookCount ?: wire.count ?: 0,
        pinned = wire.pinned,
        hidden = wire.hidden,
        sortOrder = wire.sortOrder,
        createdAtMs = wire.createdAt,
        updatedAtMs = wire.updatedAt,
    )
}

internal fun parseCategory(obj: JSONObject): ServerCategory {
    val wire = BookdockJson.decodeFromString(WireDirectoryCategory.serializer(), obj.toString())
    val path = wire.path.filter { it.isNotBlank() }
    if (path.size !in 1..2 || wire.id.isBlank()) throw ServerException.InvalidResponse()
    val bookCount = wire.bookCount ?: wire.count ?: 0
    return ServerCategory(
        id = wire.id,
        path = path,
        name = wire.name?.takeIf { it.isNotBlank() } ?: path.lastOrNull().orEmpty(),
        parentId = wire.parentId?.takeIf { it.isNotBlank() },
        bookCount = bookCount,
        subtreeBookCount = wire.subtreeBookCount ?: bookCount,
        pinned = wire.pinned,
        hidden = wire.hidden,
        sortOrder = wire.sortOrder,
        createdAtMs = wire.createdAt,
        updatedAtMs = wire.updatedAt,
    )
}

internal fun parseTag(obj: JSONObject): ServerTag {
    val wire = BookdockJson.decodeFromString(WireDirectoryTag.serializer(), obj.toString())
    return ServerTag(
        name = wire.name,
        bookCount = wire.bookCount ?: wire.count ?: 0,
        pinned = wire.pinned,
        hidden = wire.hidden,
        sortOrder = wire.sortOrder,
        createdAtMs = wire.createdAt,
        updatedAtMs = wire.updatedAt,
    )
}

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

internal fun parseBookMetadataSource(data: JSONObject): app.bookdock.android.model.BookMetadataSource {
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

internal fun parseMetadataCandidate(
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

internal fun parseBookShareLink(data: JSONObject): app.bookdock.android.model.BookShareLink? {
    val url = data.stringOrNull("url") ?: return null
    val duration = app.bookdock.android.model.BookShareDuration.fromRaw(data.stringOrNull("duration"))
        ?: app.bookdock.android.model.BookShareDuration.SEVEN_DAYS
    val expiresAt = if (data.has("expiresAt") && !data.isNull("expiresAt")) {
        data.optLong("expiresAt").takeIf { it > 0L }
    } else null
    return app.bookdock.android.model.BookShareLink(url = url, duration = duration, expiresAtMs = expiresAt)
}

internal fun parseProgress(obj: JSONObject): ReadingProgress {
    val wire = BookdockJson.decodeFromString(WireReadingProgress.serializer(), obj.toString())
    val fraction = wire.fraction ?: wire.percent?.div(100.0)
    fun nonBlank(raw: String?): String? = raw?.takeIf { it.isNotBlank() }
    return ReadingProgress(
        cfi = nonBlank(wire.cfi),
        contentCfi = nonBlank(wire.contentCfi),
        fraction = fraction?.coerceIn(0.0, 1.0),
        percent = fraction?.times(100.0)?.coerceIn(0.0, 100.0),
        chapter = nonBlank(wire.chapter),
        chapterHref = nonBlank(wire.chapterHref),
        updatedAtMs = wire.updatedAt,
        revisionId = nonBlank(wire.progressRevisionId) ?: nonBlank(wire.revisionId),
        locationAvailable = wire.locationAvailable,
        positionAnchor = wire.positionAnchor?.takeIf { it.revisionId.isNotBlank() }?.let {
            it.copy(cfi = nonBlank(it.cfi))
        },
        positionFallback = wire.positionFallback?.takeIf { it.revisionId.isNotBlank() }?.let {
            it.copy(cfi = nonBlank(it.cfi))
        },
    )
}

internal fun JSONObject.stringOrNull(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

internal fun parsePositionAnchor(json: JSONObject?): ReadingPositionAnchor? =
    json?.stringOrNull("revisionId")?.let { ReadingPositionAnchor(it, json.stringOrNull("cfi")) }

internal fun parseBookListPage(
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

internal fun parseSharedWorkListPage(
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
