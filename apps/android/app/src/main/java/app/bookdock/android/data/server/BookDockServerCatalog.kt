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

suspend fun BookDockServer.listLibraries(): List<ServerLibrary> = withContext(Dispatchers.IO) {
    val root = getJson(apiUrl("libraries"))
    val arr = root.optJSONArray("data") ?: JSONArray()
    buildList {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            add(parseLibrary(obj))
        }
    }
}

suspend fun BookDockServer.renameLibrary(libraryId: String, name: String): ServerLibrary = withContext(Dispatchers.IO) {
    val body = JSONObject().put("name", name)
    val data = patchJson(apiUrl("libraries", libraryId), body.toString()).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    parseLibrary(data)
}

suspend fun BookDockServer.previewLibraryInvite(token: String): LibraryInvitePreview = withContext(Dispatchers.IO) {
    val body = JSONObject().put("token", token)
    val data = postJson(apiUrl("libraries", "invites", "preview"), body.toString()).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    parseInvitePreview(data)
}

suspend fun BookDockServer.joinLibraryByInvite(token: String, preview: LibraryInvitePreview): ServerLibrary = withContext(Dispatchers.IO) {
    val body = JSONObject().put("token", token)
    val data = postJson(apiUrl("libraries", "invites", "join"), body.toString()).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    joinedLibrary(data, preview.library(), invite = true)
}

suspend fun BookDockServer.joinLibrary(library: ServerLibrary, accessPassword: String? = null): ServerLibrary =
    withContext(Dispatchers.IO) {
        val body = JSONObject()
        if (!accessPassword.isNullOrEmpty()) {
            body.put("accessPassword", accessPassword)
        }
        val data = postJson(apiUrl("libraries", library.id, "join"), body.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        joinedLibrary(data, library, invite = false)
    }

suspend fun BookDockServer.listShelves(showHidden: Boolean = true): List<ServerShelf> = withContext(Dispatchers.IO) {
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

suspend fun BookDockServer.createShelf(name: String): ServerShelf = withContext(Dispatchers.IO) {
    val body = JSONObject().put("name", name)
    val data = postJson(apiUrl("shelves"), body.toString()).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    parseShelf(data)
}

suspend fun BookDockServer.updateShelf(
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

suspend fun BookDockServer.deleteShelf(id: String) = withContext(Dispatchers.IO) {
    deleteJson(apiUrl("shelves", id))
}

suspend fun BookDockServer.reorderShelves(shelfIds: List<String>) = withContext(Dispatchers.IO) {
    val body = JSONObject().put("shelfIds", JSONArray(shelfIds))
    putJson(apiUrl("shelves", "order"), body.toString())
}

suspend fun BookDockServer.listCategories(libraryId: String, showHidden: Boolean = true): List<ServerCategory> =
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

suspend fun BookDockServer.updateCategory(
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

suspend fun BookDockServer.clearCategory(libraryId: String, path: List<String>) = withContext(Dispatchers.IO) {
    val body = JSONObject().put("path", JSONArray(path))
    postJson(apiUrl("libraries", libraryId, "categories", "clear"), body.toString())
}

suspend fun BookDockServer.reorderCategories(libraryId: String, keys: List<String>) = withContext(Dispatchers.IO) {
    val body = JSONObject().put("keys", JSONArray(keys))
    putJson(apiUrl("libraries", libraryId, "categories", "order"), body.toString())
}

suspend fun BookDockServer.listTags(libraryId: String, isPersonal: Boolean, showHidden: Boolean = true): List<ServerTag> =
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

suspend fun BookDockServer.updateTag(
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

suspend fun BookDockServer.clearTag(libraryId: String, isPersonal: Boolean, name: String) = withContext(Dispatchers.IO) {
    val url = if (isPersonal) apiUrl("tags", "clear") else apiUrl("libraries", libraryId, "tags", "clear")
    val body = JSONObject().put("name", name)
    postJson(url, body.toString())
}

suspend fun BookDockServer.reorderTags(libraryId: String, isPersonal: Boolean, names: List<String>) = withContext(Dispatchers.IO) {
    val url = if (isPersonal) apiUrl("tags", "order") else apiUrl("libraries", libraryId, "tags", "order")
    val body = JSONObject().put("names", JSONArray(names))
    putJson(url, body.toString())
}

suspend fun BookDockServer.fetchCatalogVisibility(libraryId: String, isPersonal: Boolean): CatalogVisibility =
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

suspend fun BookDockServer.catalogChanges(libraryId: String, cursor: String? = null, pageSize: Int = 100): CatalogSyncPage =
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

suspend fun BookDockServer.listPersonalBooks(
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

suspend fun BookDockServer.listSharedLibraryBooks(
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

suspend fun BookDockServer.sharedBookVersions(libraryId: String, workId: String): List<ServerBook> = withContext(Dispatchers.IO) {
    val data = getJson(apiUrl("libraries", libraryId, "books", workId)).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    parseSharedVersions(data, libraryId)
}

suspend fun BookDockServer.collectSharedVersion(libraryId: String, versionLinkId: String): Boolean = withContext(Dispatchers.IO) {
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

suspend fun BookDockServer.setSharedWorkHidden(libraryId: String, workId: String, hidden: Boolean): String? =
    saveSharedWork(libraryId, workId, hidden = hidden).undoToken

suspend fun BookDockServer.setSharedVersionListed(libraryId: String, workId: String, linkId: String, listed: Boolean): String? =
    saveSharedWork(libraryId, workId, versionLinkId = linkId, listed = listed).undoToken

suspend fun BookDockServer.saveSharedWork(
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

suspend fun BookDockServer.deleteSharedBook(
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

suspend fun BookDockServer.undoSharedVisibility(token: String) {
    withContext(Dispatchers.IO) { postJson(apiUrl("undo", token), "{}") }
}

suspend fun BookDockServer.bookDetail(bookId: String, background: Boolean = false): ServerBook {
    val url = apiUrl("books", bookId).newBuilder().addQueryParameter("showHidden", "1").build()
    val priority = if (background) ReaderRequestScheduler.Priority.BACKGROUND else ReaderRequestScheduler.Priority.FOREGROUND
    return readerRequests.read(DetailRead(url), priority) {
        val root = getReaderJson(url)
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
        parseServerBook(data)
    }
}

suspend fun BookDockServer.updateBookVisibility(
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

suspend fun BookDockServer.updateReadStatus(bookId: String, readStatus: String): ServerBook = withContext(Dispatchers.IO) {
    val payload = JSONObject().put("readStatus", readStatus)
    val root = patchJson(apiUrl("books", bookId), payload.toString())
    val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
    parseServerBook(data)
}

suspend fun BookDockServer.savePrivateBookShelf(bookId: String, shelfId: String?): ServerBook = withContext(Dispatchers.IO) {
    val org = JSONObject().put("shelfId", shelfId ?: JSONObject.NULL)
    val payload = JSONObject().put("organization", org)
    val root = postJson(apiUrl("books", bookId, "save"), payload.toString())
    val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
    parseServerBook(data)
}

suspend fun BookDockServer.savePrivateBook(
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

suspend fun BookDockServer.saveSharedWorkMetadata(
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

private fun BookDockServer.parseSharedSaveReceipt(root: JSONObject, libraryId: String, workId: String): SharedWorkSaveResult {
    val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
    if (data.opt("id") != workId) throw ServerException.InvalidResponse()
    return SharedWorkSaveResult(parseSharedVersions(data, libraryId), root.optJSONObject("undo")?.stringOrNull("token"))
}

suspend fun BookDockServer.bookMetadataSource(bookId: String): app.bookdock.android.model.BookMetadataSource? =
    withContext(Dispatchers.IO) {
        val root = getJson(apiUrl("books", bookId, "metadata-source"))
        val data = root.optJSONObject("data") ?: return@withContext null
        parseBookMetadataSource(data)
    }

suspend fun BookDockServer.sharedVersionMetadataSource(
    libraryId: String,
    workId: String,
    versionLinkId: String,
): app.bookdock.android.model.BookMetadataSource? = withContext(Dispatchers.IO) {
    val root = getJson(apiUrl("libraries", libraryId, "books", workId, "versions", versionLinkId, "metadata-source"))
    val data = root.optJSONObject("data") ?: return@withContext null
    parseBookMetadataSource(data)
}

suspend fun BookDockServer.metadataConfiguration(): app.bookdock.android.model.MetadataLookupConfiguration =
    withContext(Dispatchers.IO) {
        val root = getJson(apiUrl("integrations", "metadata-lookup", "config"))
        val data = root.optJSONObject("data") ?: throw ServerException.InvalidResponse()
        parseMetadataLookupConfiguration(data)
    }

internal fun BookDockServer.parseMetadataLookupConfiguration(data: JSONObject): app.bookdock.android.model.MetadataLookupConfiguration {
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

suspend fun BookDockServer.metadataSources(): List<app.bookdock.android.model.MetadataLookupProvider> =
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

suspend fun BookDockServer.personalSourceIcon(sourceId: String): ByteArray? = withContext(Dispatchers.IO) {
    val url = apiUrl("integrations", "personal-sources", sourceId, "icon")
    executeReaderRaw(Request.Builder().url(url).get().build()) { it.body?.bytes() }
}

suspend fun BookDockServer.searchMetadata(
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

suspend fun BookDockServer.metadataDetail(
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

suspend fun BookDockServer.metadataCover(provider: String, coverUrl: String): ByteArray = withContext(Dispatchers.IO) {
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

suspend fun BookDockServer.exportBookFile(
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

suspend fun BookDockServer.bookShare(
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

suspend fun BookDockServer.createBookShare(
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

suspend fun BookDockServer.revokeBookShare(versionId: String, libraryId: String? = null) = withContext(Dispatchers.IO) {
    val url = apiUrl("book-shares", "books", versionId).newBuilder().apply {
        if (!libraryId.isNullOrBlank()) addQueryParameter("libraryId", libraryId)
    }.build()
    deleteJson(url)
}

fun BookDockServer.resolveShareUrl(rawUrl: String): String {
    val parsed = rawUrl.toHttpUrlOrNull()
    if (parsed != null) return parsed.toString()
    return baseUrl.resolve(rawUrl)?.toString() ?: rawUrl
}

suspend fun BookDockServer.listTrashBooks(): List<ServerBook> = withContext(Dispatchers.IO) {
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

suspend fun BookDockServer.moveBookToTrash(bookId: String, deleteReadingData: Boolean = false): String? = withContext(Dispatchers.IO) {
    val url = apiUrl("books", bookId).newBuilder()
        .addQueryParameter("deleteUserData", if (deleteReadingData) "true" else "false")
        .build()
    val root = deleteJson(url)
    root.optJSONObject("undo")?.stringOrNull("token")
}

suspend fun BookDockServer.restoreBookFromTrash(bookId: String) = withContext(Dispatchers.IO) {
    postJson(apiUrl("books", bookId, "restore"), "{}")
    Unit
}

suspend fun BookDockServer.permanentlyDeleteBook(bookId: String, expectedDeletedAtMs: Long) = withContext(Dispatchers.IO) {
    val url = apiUrl("books", bookId, "permanent").newBuilder()
        .addQueryParameter("expectedDeletedAt", expectedDeletedAtMs.toString())
        .build()
    executeRaw(Request.Builder().url(url).delete().build()) { Unit }
}


suspend fun BookDockServer.fetchAvatarBytes(avatarKey: String?, avatarUrl: String?): ByteArray? = withContext(Dispatchers.IO) {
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

suspend fun BookDockServer.fetchArchiveCover(bookId: String, importedUrl: String?, tier: app.bookdock.android.model.CoverTier = app.bookdock.android.model.CoverTier.MEDIUM): ByteArray? {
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

suspend fun BookDockServer.fetchCoverBytes(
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


suspend fun BookDockServer.fetchSystemVersion(): String? = withContext(Dispatchers.IO) {
    val data = getJson(apiUrl("system", "info")).optJSONObject("data") ?: return@withContext null
    data.stringOrNull("version")
}

suspend fun BookDockServer.fetchGeneralSettings(): app.bookdock.android.model.ServerGeneralSettings = withContext(Dispatchers.IO) {
    val data = getJson(apiUrl("settings")).optJSONObject("data") ?: throw ServerException.InvalidResponse()
    parseGeneralSettings(data)
}

suspend fun BookDockServer.setNormalizeTitle(enabled: Boolean): app.bookdock.android.model.ServerGeneralSettings =
    withContext(Dispatchers.IO) {
        val payload = JSONObject().put("library", JSONObject().put("normalizeTitle", enabled))
        val data = putJson(apiUrl("settings"), payload.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        parseGeneralSettings(data)
    }

suspend fun BookDockServer.setTrashAutoCleanDays(days: Int): app.bookdock.android.model.ServerGeneralSettings =
    withContext(Dispatchers.IO) {
        val payload = JSONObject().put("trash", JSONObject().put("autoCleanDays", days))
        val data = putJson(apiUrl("settings"), payload.toString()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        parseGeneralSettings(data)
    }

private fun BookDockServer.parseGeneralSettings(data: JSONObject): app.bookdock.android.model.ServerGeneralSettings {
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

suspend fun BookDockServer.batchOrganizePrivateBooks(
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

suspend fun BookDockServer.batchUpdatePrivateBooks(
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

suspend fun BookDockServer.batchTrashPrivateBooks(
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

private fun BookDockServer.parseBatchOperationResult(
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

