package app.bookdock.android.ui

import app.bookdock.android.model.ArchiveSummary
import app.bookdock.android.model.CoverTier
import app.bookdock.android.model.effectiveLastReadAtMs
import app.bookdock.android.data.server.ArchiveHome
import app.bookdock.android.data.server.ArchiveHomeStore
import java.time.LocalDate
import kotlinx.coroutines.ensureActive
import app.bookdock.android.data.device.DeviceReadingStatistics
import app.bookdock.android.data.device.DeviceReadingWordCount
import app.bookdock.android.model.ArchiveStatsRange
import app.bookdock.android.model.ArchiveReadCache
import app.bookdock.android.model.MetadataExecution
import app.bookdock.android.model.MetadataSearchCandidate
import app.bookdock.android.model.MetadataSearchResult
import app.bookdock.android.model.ArchiveBookStat
import app.bookdock.android.model.ArchiveStatsSnapshot
import app.bookdock.android.model.ArchiveDailyPoint
import app.bookdock.android.model.ArchiveBookQuery
import app.bookdock.android.model.ArchiveReviewItem
import app.bookdock.android.model.BatchOperationResult
import app.bookdock.android.model.BookArchiveDetail
import app.bookdock.android.model.BookArchiveTarget
import app.bookdock.android.model.BookImportDestination
import app.bookdock.android.model.LibraryListDensity
import app.bookdock.android.model.LibraryViewMode
import app.bookdock.android.model.ReaderMark
import android.content.Context
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.LruCache
import androidx.core.content.ContextCompat
import app.bookdock.android.R
import app.bookdock.android.data.device.DeviceBookImporter
import app.bookdock.android.data.device.DeviceCatalogMembership
import app.bookdock.android.data.device.DeviceCatalogProjection
import app.bookdock.android.data.device.DeviceCatalogSnapshot
import app.bookdock.android.data.device.DeviceCatalogStore
import app.bookdock.android.data.device.DevicePreferences
import app.bookdock.android.data.device.DeviceVaultDatabase
import app.bookdock.android.data.device.ImportException
import app.bookdock.android.data.device.OpeningReplacementRules
import app.bookdock.android.data.device.ReadingReplacementStore
import app.bookdock.android.data.server.*
import app.bookdock.android.data.server.cachedMetadataConfiguration
import app.bookdock.android.data.server.cachedPersonalMetadataSources
import app.bookdock.android.data.server.cachedPersonalSourceIcon
import app.bookdock.android.data.server.dictionaryGateway
import app.bookdock.android.data.server.installMetadataSourceFromGitHub
import app.bookdock.android.data.server.installMetadataSourceFromZip
import app.bookdock.android.data.server.metadataDeviceGrant
import app.bookdock.android.data.server.metadataSourceVariables
import app.bookdock.android.data.server.removeMetadataSource
import app.bookdock.android.data.server.saveMetadataSourceVariables
import app.bookdock.android.data.server.testMetadataConnection
import app.bookdock.android.data.server.transferMetadataSource
import app.bookdock.android.data.server.updateMetadataConfiguration
import app.bookdock.android.data.server.BookTransfer
import app.bookdock.android.data.server.CachedServerBookEntry
import app.bookdock.android.data.server.CatalogSync
import app.bookdock.android.data.server.DeviceVaultTransferSource
import app.bookdock.android.data.server.LocalCatalogProgress
import app.bookdock.android.data.server.OpenedServerPublication
import app.bookdock.android.data.server.PublicationEntryBytes
import app.bookdock.android.data.server.RemoteReadingStore
import app.bookdock.android.data.server.ServerException
import app.bookdock.android.data.server.SessionStore
import app.bookdock.android.data.server.TransferException
import app.bookdock.android.data.server.UploadTransferProgress
import app.bookdock.android.data.server.retryReadingReconnect
import app.bookdock.android.model.AccountProfile
import app.bookdock.android.model.BookSortField
import app.bookdock.android.model.BookSortOrder
import app.bookdock.android.model.CatalogVisibility
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.model.DirectoryOrderGroup
import app.bookdock.android.model.DirectoryRow
import app.bookdock.android.model.DirectorySortPreference
import app.bookdock.android.model.InstanceInfo
import app.bookdock.android.model.GridColumnsMode
import app.bookdock.android.model.HiddenServerLookup
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.LibraryInvitePreview
import app.bookdock.android.model.LibrarySourceFilter
import app.bookdock.android.model.ReaderAppearanceConfig
import app.bookdock.android.model.ReaderOverrideGroup
import app.bookdock.android.model.ReaderReadStatus
import app.bookdock.android.model.ReaderThemeSource
import app.bookdock.android.model.ReadingContent
import app.bookdock.android.model.ReadingProgress
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerBook
import app.bookdock.android.model.ServerCategory
import app.bookdock.android.model.ServerLibrary
import app.bookdock.android.model.ServerShelf
import app.bookdock.android.model.ServerTag
import app.bookdock.android.model.SyncStatusSummary
import app.bookdock.android.model.ThemeMode
import app.bookdock.android.model.sha256Hex
import app.bookdock.android.model.sortDirectoryCategories
import app.bookdock.android.model.sortDirectoryShelves
import app.bookdock.android.model.sortDirectoryTags
import app.bookdock.android.reader.PublicationSource
import app.bookdock.android.reader.ReaderEndOfBookContext
import app.bookdock.android.reader.ReaderEndOfBookState
import app.bookdock.android.reader.ReaderWebViewWarmup
import app.bookdock.android.reader.ResidentReaderSlot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.format.DateTimeFormatter
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicLong

// --- Social: Reviews, Profile, Activity & Notifications ---

fun AppViewModel.getDeviceReview(bookId: String): app.bookdock.android.model.DeviceBookReview? =
    vault.getBookReview(bookId)

fun AppViewModel.saveDeviceReview(
    bookId: String,
    draft: app.bookdock.android.model.ReviewDraft?,
    expected: app.bookdock.android.model.DeviceBookReview?,
): Result<app.bookdock.android.model.DeviceBookReview?> = runCatching {
    val review = if (draft != null) {
        draft.validatedFields()
        val now = maxOf(System.currentTimeMillis(), (expected?.updatedAt ?: 0L) + 1L)
        app.bookdock.android.model.DeviceBookReview(
            ratingHalves = draft.rating?.let { kotlin.math.round(it * 2.0).toInt() },
            title = draft.title?.trim().orEmpty(),
            body = draft.body.orEmpty(),
            bodyFormat = draft.bodyFormat,
            createdAt = expected?.createdAt ?: now,
            updatedAt = now,
        )
    } else {
        null
    }
    vault.saveBookReview(bookId, review, expected)
}

suspend fun AppViewModel.loadLocalProfileSummary(): app.bookdock.android.model.ProfileReadingSummary = withContext(Dispatchers.IO) {
    val state = _state.value
    val books = state.deviceBooks.filter { it.deletedAtMs == null && (state.showsHiddenBooks || !it.hidden) }
    val summary = app.bookdock.android.data.device.DeviceReadingStatistics.compute(
        books = books,
        memberships = state.deviceCatalogSnapshot.membership,
        sessions = vault.listReadingSessions(),
        completions = vault.listReadingCompletions(),
        range = ArchiveStatsRange.ALL,
    ).summary
    app.bookdock.android.model.ProfileReadingSummary(
        totalSeconds = summary.totalSeconds,
        totalWordsRead = summary.totalWordsRead ?: 0,
        totalBooks = maxOf(summary.booksRead, books.size),
        finishedBooks = maxOf(summary.finishedBooks, books.count { it.readStatus == "finished" }),
        totalDays = summary.totalReadingDays,
        currentStreak = summary.currentStreak,
        longestStreak = summary.longestStreak,
    )
}

fun AppViewModel.loadAllLocalReviews(): List<Pair<LibraryBookItem, app.bookdock.android.model.DeviceBookReview>> =
    _state.value.deviceBooks
        .filter { it.deletedAtMs == null }
        .mapNotNull { book ->
            vault.getBookReview(book.id)?.let { review -> LibraryBookItem.Device(book) to review }
        }
        .sortedByDescending { it.second.updatedAt }

fun AppViewModel.peekReviewContext(bookVersionId: String): app.bookdock.android.model.InstanceReviewContext? =
    activeServer?.cachedReviewContext(bookVersionId)

fun AppViewModel.peekReviewWorkContext(libraryId: String, libraryBookId: String): app.bookdock.android.model.InstanceReviewContext? =
    activeServer?.cachedReviewWorkContext(libraryId, libraryBookId)

suspend fun AppViewModel.loadReviewContext(bookVersionId: String, force: Boolean): Result<app.bookdock.android.model.InstanceReviewContext> =
    runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.reviewContext(bookVersionId, force = force)
    }

suspend fun AppViewModel.loadReviewWorkContext(
    libraryId: String,
    libraryBookId: String,
    force: Boolean,
): Result<app.bookdock.android.model.InstanceReviewContext> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.reviewWorkContext(libraryId, libraryBookId, force = force)
}

suspend fun AppViewModel.uploadReviewImage(
    bookVersionId: String,
    draftId: String,
    targetId: String?,
    file: java.io.File,
    fileName: String,
    mimeType: String,
): Result<String> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    val placeholder = app.bookdock.android.model.ReaderContentImage(
        id = draftId,
        name = fileName,
        mimeType = mimeType,
        size = file.length(),
        url = null,
    )
    val uploaded = server.uploadContentImage(
        domain = "review",
        bookId = bookVersionId,
        target = targetId,
        draft = draftId,
        image = placeholder,
        file = file,
    )
    uploaded.url ?: "/api/v1/content-files/${uploaded.id}"
}

suspend fun AppViewModel.saveServerReview(
    bookVersionId: String,
    existing: app.bookdock.android.model.InstanceReview?,
    draft: app.bookdock.android.model.ReviewDraft,
): Result<app.bookdock.android.model.InstanceReview> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    if (existing != null) server.editReview(existing.id, draft)
    else server.createReview(draft, bookVersionId)
}

suspend fun AppViewModel.deleteServerReview(reviewId: String): Result<Unit> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.deleteReview(reviewId)
}

internal suspend fun AppViewModel.editServerIdea(
    mark: app.bookdock.android.model.ReaderMark,
    bookId: String? = null,
    imageStore: app.bookdock.android.ui.reader.IdeaImages? = null,
): Result<app.bookdock.android.model.ReaderMark> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    val resolvedBookId = bookId?.takeIf { it.isNotBlank() } ?: mark.bookId.orEmpty()
    val updated = uploadStagedIdeaImagesAndEdit(server, resolvedBookId, mark, imageStore)
    server.invalidateProfileCaches()
    server.invalidateLibraryActivityCaches()
    updated
}

suspend fun AppViewModel.deleteServerIdea(ideaId: String): Result<Unit> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.deleteMark(ideaId)
    server.invalidateProfileCaches()
    server.invalidateLibraryActivityCaches()
    server.invalidateNotificationInbox()
}

suspend fun AppViewModel.toggleReviewLike(reviewId: String, liked: Boolean): Result<Unit> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.reviewAction(reviewId, app.bookdock.android.data.server.IdeaAction.Like(null, liked))
}

suspend fun AppViewModel.loadReviewDiscussion(reviewId: String): Result<app.bookdock.android.model.ReviewDiscussion> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.reviewDiscussion(reviewId)
}

suspend fun AppViewModel.loadIdeaDiscussion(ideaId: String, revisionId: String?): Result<app.bookdock.android.data.server.IdeaDiscussion> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.ideaDiscussion(ideaId, revisionId)
}

suspend fun AppViewModel.performReviewAction(reviewId: String, action: app.bookdock.android.data.server.IdeaAction): Result<Unit> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.reviewAction(reviewId, action)
}

suspend fun AppViewModel.performIdeaAction(ideaId: String, action: app.bookdock.android.data.server.IdeaAction): Result<Unit> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.ideaAction(ideaId, action)
}

suspend fun AppViewModel.cancelReviewImageDraft(draftId: String) {
    runCatching { activeServer?.cancelImageDraft(draftId) }
}

internal fun AppViewModel.contentImageCacheKey(account: ServerAccount, fileId: String): String =
    "cf:${account.scopeKey}:${sha256Hex(fileId).take(24)}"

internal fun AppViewModel.contentImageDiskFile(account: ServerAccount, cacheKey: String): File =
    File(File(contentImageDiskCacheRoot, account.scopeKey), "${cacheKey.substringAfterLast(':')}.bin")

fun AppViewModel.peekContentImageBytes(fileId: String?): ByteArray? {
    if (fileId.isNullOrBlank()) return null
    val account = _state.value.connectedAccount ?: return null
    return contentImageCache.get(contentImageCacheKey(account, fileId))
}

suspend fun AppViewModel.loadContentImageBytes(fileId: String): ByteArray? {
    val account = _state.value.connectedAccount ?: return null
    if (fileId.isBlank()) return null
    val key = contentImageCacheKey(account, fileId)
    contentImageCache.get(key)?.let { return it }
    val deferred = contentImageInFlight.computeIfAbsent(key) {
        scope.async(Dispatchers.IO) {
            try {
                val diskFile = contentImageDiskFile(account, key)
                val bytes = if (diskFile.exists() && diskFile.length() > 0L) {
                    runCatching { diskFile.readBytes() }.getOrNull()
                } else {
                    val server = activeServer
                    if (server == null || server.account != account) return@async null
                    val fetched = runCatching { server.ideaImage(fileId) }.getOrNull()
                    if (fetched != null && fetched.isNotEmpty()) {
                        runCatching {
                            diskFile.parentFile?.mkdirs()
                            val tmp = File(diskFile.parentFile, "${diskFile.name}.tmp")
                            tmp.writeBytes(fetched)
                            if (diskFile.exists()) diskFile.delete()
                            if (!tmp.renameTo(diskFile)) {
                                diskFile.writeBytes(fetched)
                                tmp.delete()
                            }
                        }
                    }
                    fetched
                }
                if (bytes != null && bytes.isNotEmpty()) {
                    contentImageCache.put(key, bytes)
                }
                bytes
            } finally {
                contentImageInFlight.remove(key)
            }
        }
    }
    return deferred.await()
}

suspend fun AppViewModel.loadAvatarByKey(avatarKey: String): ByteArray? {
    val account = _state.value.connectedAccount ?: return null
    return loadAvatarCached(account, avatarKey, null)
}

fun AppViewModel.peekReaderProfile(userId: String): app.bookdock.android.model.ReaderProfile? =
    activeServer?.cachedReaderProfile(userId)

suspend fun AppViewModel.loadReaderProfile(userId: String, force: Boolean): Result<app.bookdock.android.model.ReaderProfile> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.readerProfile(userId, force = force)
}

fun AppViewModel.peekPersonalActivity(userId: String, filter: app.bookdock.android.model.PersonalActivityFilter): app.bookdock.android.model.ActivityPage? =
    activeServer?.cachedPersonalActivity(userId, filter)

suspend fun AppViewModel.loadPersonalActivity(
    userId: String,
    filter: app.bookdock.android.model.PersonalActivityFilter,
    cursor: String?,
    force: Boolean,
): Result<app.bookdock.android.model.ActivityPage> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.personalActivity(userId, filter, cursor, force = force)
}

fun AppViewModel.peekLibraryActivity(libraryId: String, filter: app.bookdock.android.model.LibraryActivityFilter): app.bookdock.android.model.ActivityPage? =
    activeServer?.cachedLibraryActivity(libraryId, filter)

suspend fun AppViewModel.loadLibraryActivity(
    libraryId: String,
    filter: app.bookdock.android.model.LibraryActivityFilter,
    cursor: String?,
    groupEventId: String?,
    force: Boolean,
): Result<app.bookdock.android.model.ActivityPage> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.libraryActivity(libraryId, filter, cursor, groupEventId, force = force)
}

fun AppViewModel.peekNotifications(unreadOnly: Boolean): app.bookdock.android.model.InteractionPage<app.bookdock.android.model.ReaderNotification>? =
    activeServer?.cachedNotifications(unreadOnly)

suspend fun AppViewModel.loadNotifications(
    page: Int,
    unreadOnly: Boolean,
    force: Boolean,
): Result<app.bookdock.android.model.InteractionPage<app.bookdock.android.model.ReaderNotification>> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.notifications(page, unreadOnly, force = force).also {
        refreshUnreadNotifications()
    }
}

suspend fun AppViewModel.resolveNotificationTarget(id: String): Result<app.bookdock.android.model.ReaderNotificationTarget> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.notificationTarget(id)
}

suspend fun AppViewModel.setNotificationRead(id: String, read: Boolean): Result<Unit> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.setNotificationRead(id, read)
    refreshUnreadNotifications()
}

suspend fun AppViewModel.markAllNotificationsRead(): Result<Unit> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.markAllNotificationsRead()
    refreshUnreadNotifications()
}

suspend fun AppViewModel.deleteNotification(id: String): Result<Unit> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.deleteNotification(id)
    refreshUnreadNotifications()
}

fun AppViewModel.refreshUnreadNotifications() {
    val server = activeServer ?: return
    val account = _state.value.connectedAccount ?: return
    scope.launch {
        runCatching { server.unreadNotifications() }.onSuccess { res ->
            if (activeServer === server && _state.value.connectedAccount == account) {
                _state.update { it.copy(unreadNotificationCount = res.count) }
            }
        }
    }
}

suspend fun AppViewModel.refreshProfilePreferences() {
    val server = activeServer ?: return
    val account = _state.value.connectedAccount ?: return
    runCatching { server.fetchProfilePreferences() }.onSuccess { prefs ->
        if (activeServer === server && _state.value.connectedAccount == account) {
            _state.update { it.copy(profilePreferences = prefs) }
        }
    }
}

internal fun AppViewModel.checkProfileSession(server: BookDockServer, account: ServerAccount) {
    if (currentServer(account) !== server) throw CancellationException("Profile session changed")
}

suspend fun AppViewModel.saveProfile(name: String, bio: String): Result<Pair<String, String>> = runCatching {
    val server = activeServer
    if (server == null) {
        val next = app.bookdock.android.data.device.LocalProfile(displayName = name, bio = bio)
        localProfileStore.save(next)
        _state.update { it.copy(localProfile = next) }
        name to bio
    } else {
        val account = _state.value.connectedAccount ?: throw CancellationException("Not connected")
        val current = _state.value.accountProfile
        val nextUsername = name.takeIf { current == null || it != current.username }
        val nextBio = bio.takeIf { current == null || it != current.bio.orEmpty() }
        if (nextUsername == null && nextBio == null) {
            return@runCatching (current?.username ?: name) to current?.bio.orEmpty()
        }
        val updated = server.updateAccountProfile(nextUsername, nextBio)
        checkProfileSession(server, account)
        val merged = updated.copy(
            displayName = updated.displayName ?: current?.displayName,
            bio = updated.bio ?: nextBio ?: current?.bio,
        )
        _state.update { it.copy(accountProfile = merged) }
        (merged.username.ifBlank { name }) to merged.bio.orEmpty()
    }
}

suspend fun AppViewModel.uploadProfileAvatar(rawBytes: ByteArray): Result<Pair<String?, ByteArray?>> = runCatching {
    val compressed = app.bookdock.android.data.device.LocalProfileStore.compressToMaxSide(rawBytes, 512)
        ?: throw IllegalArgumentException("Invalid image")
    val server = activeServer
    if (server == null) {
        val saved = localProfileStore.saveAvatarBytes(compressed)
        _state.update { it.copy(localAvatarBytes = saved) }
        null to saved
    } else {
        val account = _state.value.connectedAccount ?: throw IllegalStateException("Not connected")
        val updated = server.uploadAvatar(compressed, "image/jpeg", "avatar.jpg")
        checkProfileSession(server, account)
        avatarCacheKey(account, updated.avatarKey, updated.avatarUrl)?.let { key ->
            avatarCache.put(key, compressed)
            runCatching {
                val diskFile = avatarDiskFile(account, key)
                diskFile.parentFile?.mkdirs()
                diskFile.writeBytes(compressed)
            }
        }
        _state.update { st ->
            val prev = st.accountProfile
            st.copy(
                accountProfile = updated.copy(
                    displayName = updated.displayName ?: prev?.displayName,
                    bio = updated.bio ?: prev?.bio,
                ),
            )
        }
        updated.avatarKey to compressed
    }
}

suspend fun AppViewModel.removeProfileAvatar(): Result<Unit> = runCatching {
    val server = activeServer
    if (server == null) {
        localProfileStore.removeAvatar()
        _state.update { it.copy(localAvatarBytes = null) }
    } else {
        val prevKey = _state.value.accountProfile?.avatarKey
        val prevUrl = _state.value.accountProfile?.avatarUrl
        val account = _state.value.connectedAccount ?: throw CancellationException("Not connected")
        val updated = server.deleteAvatar()
        checkProfileSession(server, account)
        avatarCacheKey(account, prevKey, prevUrl)?.let { key ->
            avatarCache.remove(key)
            runCatching { avatarDiskFile(account, key).delete() }
        }
        _state.update { st ->
            val prev = st.accountProfile
            st.copy(
                accountProfile = updated.copy(
                    displayName = updated.displayName ?: prev?.displayName,
                    bio = updated.bio ?: prev?.bio,
                ),
            )
        }
    }
}

suspend fun AppViewModel.updateAccountPrivacy(
    isPublic: Boolean?,
    showStats: Boolean?,
    showShowcase: Boolean?,
    showActivity: Boolean?,
): Result<app.bookdock.android.model.ProfilePreferences> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    val account = _state.value.connectedAccount ?: throw CancellationException("Not connected")
    val updated = server.updateProfilePreferences(isPublic, showStats, showShowcase, showActivity)
    checkProfileSession(server, account)
    _state.update { it.copy(profilePreferences = updated) }
    updated
}

suspend fun AppViewModel.changeAccountPassword(oldPassword: String, newPassword: String): Result<Unit> = runCatching {
    val server = activeServer ?: throw IllegalStateException("Not connected")
    server.changePassword(oldPassword, newPassword)
    // Per native architecture rule: confirmed password change invalidates session
    // while preserving any pending on-device reading queue.
    logout()
}

