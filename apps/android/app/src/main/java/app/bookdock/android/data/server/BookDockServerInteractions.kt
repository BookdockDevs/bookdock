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

suspend fun BookDockServer.ideaSharing(bookId: String, revisionId: String? = null): ReaderIdeaSharing {
    val data = getReaderJson(apiUrl("ideas", "book", bookId, "composer")).optJSONObject("data")
        ?: throw ServerException.InvalidResponse()
    val revisionMatches = revisionId.isNullOrBlank() || data.optString("revisionId") == revisionId
    val canShare = data.optBoolean("eligible") && data.optBoolean("sourceReadable") && revisionMatches
    val default = ReaderVisibility.fromRaw(data.optString("defaultVisibility"))
    return ReaderIdeaSharing(canShare, if (canShare) default ?: ReaderVisibility.PRIVATE else ReaderVisibility.PRIVATE)
}

suspend fun BookDockServer.uploadIdeaImage(
    bookId: String, target: String?, draft: String, image: ReaderContentImage, file: java.io.File,
): ReaderContentImage = uploadContentImage("idea", bookId, target, draft, image, file)

suspend fun BookDockServer.uploadContentImage(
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

suspend fun BookDockServer.cancelImageDraft(id: String) = withContext(Dispatchers.IO) {
    deleteJson(apiUrl("content-files", "drafts", id))
    Unit
}

suspend fun BookDockServer.ideaImage(id: String): ByteArray = withContext(Dispatchers.IO) {
    executeRaw(Request.Builder().url(apiUrl("content-files", id)).build()) {
        val source = it.body?.source() ?: throw ServerException.InvalidResponse()
        if (source.request(5242881L)) throw ServerException.InvalidResponse()
        source.readByteArray()
    }
}

suspend fun BookDockServer.readerIdeas(content: ReadingContent.Server, source: ServerBook?): List<ReaderIdea> {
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

suspend fun BookDockServer.discussion(content: ReadingContent.Server, id: String): IdeaDiscussion {
    check(account == content.account)
    val url = apiUrl("ideas", id).newBuilder().addQueryParameter("revisionId", content.revisionId).build()
    val data = getReaderJson(url).getJSONObject("data")
    check(account == content.account)
    return IdeaDiscussion(ReaderIdea.parse(data.getJSONObject("idea"), content.account.userId),
        data.getJSONArray("comments").objects(), data.getJSONArray("likers").likers())
}

suspend fun BookDockServer.interact(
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


suspend fun BookDockServer.deleteReview(reviewId: String) {
    withContext(Dispatchers.IO) { deleteJson(apiUrl("reviews", reviewId)) }
    invalidateReviewCaches()
    invalidateProfileCaches()
}


suspend fun BookDockServer.reviewContext(bookVersionId: String, force: Boolean = false): app.bookdock.android.model.InstanceReviewContext =
    withContext(Dispatchers.IO) {
        if (!force) reviewContextCache[bookVersionId]?.let { return@withContext it }
        val data = getJson(apiUrl("reviews", "by-book", bookVersionId)).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        app.bookdock.android.model.InstanceReviewContext.fromJson(data).also {
            reviewContextCache[bookVersionId] = it
        }
    }

suspend fun BookDockServer.reviewWorkContext(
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

suspend fun BookDockServer.reviewDiscussion(reviewId: String): app.bookdock.android.model.ReviewDiscussion =
    withContext(Dispatchers.IO) {
        val data = getJson(apiUrl("reviews", reviewId)).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        val review = app.bookdock.android.model.InstanceReview.fromJson(data.getJSONObject("review"))
        val comments = data.getJSONArray("comments").objects()
        val likers = data.getJSONArray("likers").objects().map(app.bookdock.android.model.InteractionAuthor::fromJson)
        app.bookdock.android.model.ReviewDiscussion(review, comments, likers)
    }

suspend fun BookDockServer.createReview(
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

suspend fun BookDockServer.editReview(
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

private fun BookDockServer.prepareReviewFields(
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

suspend fun BookDockServer.reviewAction(reviewId: String, action: IdeaAction) = withContext(Dispatchers.IO) {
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

suspend fun BookDockServer.ideaDiscussion(ideaId: String, revisionId: String? = null): IdeaDiscussion =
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

suspend fun BookDockServer.ideaAction(ideaId: String, action: IdeaAction) = withContext(Dispatchers.IO) {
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

suspend fun BookDockServer.reviewCommentLikers(reviewId: String, commentId: String): List<IdeaLiker> = withContext(Dispatchers.IO) {
    getJson(apiUrl("reviews", reviewId, "comments", commentId, "likers"))
        .optJSONArray("data")?.likers() ?: throw ServerException.InvalidResponse()
}

suspend fun BookDockServer.readerProfile(userId: String, page: Int = 1, pageSize: Int = 20, force: Boolean = false): app.bookdock.android.model.ReaderProfile =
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

suspend fun BookDockServer.updateAccountProfile(username: String?, bio: String?): AccountProfile = withContext(Dispatchers.IO) {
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

suspend fun BookDockServer.uploadAvatar(bytes: ByteArray, mimeType: String = "image/jpeg", fileName: String = "avatar.jpg"): AccountProfile =
    withContext(Dispatchers.IO) {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, bytes.toRequestBody(mimeType.toMediaType()))
            .build()
        val data = executeJson(Request.Builder().url(apiUrl("avatars")).post(body).build()).optJSONObject("data")
            ?: throw ServerException.InvalidResponse()
        invalidateProfileCaches()
        parseAccountProfile(data)
    }

suspend fun BookDockServer.deleteAvatar(): AccountProfile = withContext(Dispatchers.IO) {
    deleteJson(apiUrl("avatars"))
    invalidateProfileCaches()
    me()
}

suspend fun BookDockServer.fetchProfilePreferences(): app.bookdock.android.model.ProfilePreferences = withContext(Dispatchers.IO) {
    val data = getJson(apiUrl("settings")).optJSONObject("data") ?: throw ServerException.InvalidResponse()
    app.bookdock.android.model.ProfilePreferences.fromJson(data.optJSONObject("profile"))
}


suspend fun BookDockServer.updateProfilePreferences(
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

suspend fun BookDockServer.changePassword(oldPassword: String, newPassword: String) = withContext(Dispatchers.IO) {
    val body = JSONObject().put("oldPassword", oldPassword).put("newPassword", newPassword)
    postJson(apiUrl("auth", "password"), body.toString())
    Unit
}

suspend fun BookDockServer.personalActivity(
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

suspend fun BookDockServer.libraryActivity(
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

suspend fun BookDockServer.notifications(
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

suspend fun BookDockServer.unreadNotifications(): app.bookdock.android.model.UnreadNotifications = withContext(Dispatchers.IO) {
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

suspend fun BookDockServer.notificationTarget(id: String): app.bookdock.android.model.ReaderNotificationTarget = withContext(Dispatchers.IO) {
    val data = getJson(apiUrl("notifications", id, "target")).optJSONObject("data") ?: throw ServerException.InvalidResponse()
    app.bookdock.android.model.ReaderNotificationTarget(
        available = data.optBoolean("available", false),
        notification = data.optJSONObject("notification")?.let(app.bookdock.android.model.ReaderNotification::fromJson),
    )
}

suspend fun BookDockServer.setNotificationRead(id: String, read: Boolean) = withContext(Dispatchers.IO) {
    putJson(apiUrl("notifications", id, "read"), JSONObject().put("read", read).toString())
    invalidateNotificationInbox()
    Unit
}

suspend fun BookDockServer.markAllNotificationsRead() = withContext(Dispatchers.IO) {
    putJson(apiUrl("notifications", "read-all"), "{}")
    invalidateNotificationInbox()
    Unit
}

suspend fun BookDockServer.deleteNotification(id: String) = withContext(Dispatchers.IO) {
    deleteJson(apiUrl("notifications", id))
    invalidateNotificationInbox()
    Unit
}

