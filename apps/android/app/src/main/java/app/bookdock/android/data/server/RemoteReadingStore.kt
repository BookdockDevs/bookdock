package app.bookdock.android.data.server

import android.content.Context
import android.os.StatFs
import android.util.Base64
import app.bookdock.android.data.device.AnnotationMutations
import app.bookdock.android.model.BookdockJson
import app.bookdock.android.model.CatalogUndoReceipt
import app.bookdock.android.model.ReaderContentImage
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReadingProgress
import app.bookdock.android.model.ReadingSyncFailureKind
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerBook
import app.bookdock.android.model.SyncStatusSummary
import app.bookdock.android.model.sha256Hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Unified reading sync outbox change mirroring iOS `RemoteReadingStore.Change`.
 */
@Serializable
sealed interface ReadingSyncChange {
    @Serializable
    @SerialName("progress")
    data class Progress(
        val cfi: String,
        val contentCfi: String? = null,
        val fraction: Double? = null,
        val chapter: String? = null,
        val chapterHref: String? = null,
        val expectedUpdatedAtMs: Long? = null,
    ) : ReadingSyncChange

    @Serializable
    @SerialName("createAnnotation")
    data class CreateAnnotation(val mark: ReaderMark) : ReadingSyncChange

    @Serializable
    @SerialName("editAnnotation")
    data class EditAnnotation(val mark: ReaderMark) : ReadingSyncChange

    @Serializable
    @SerialName("deleteAnnotation")
    data class DeleteAnnotation(val targetId: String) : ReadingSyncChange

    @Serializable
    @SerialName("restoreAnnotation")
    data class RestoreAnnotation(val record: AnnotationDeletionRecord) : ReadingSyncChange
}

/**
 * Single ordered outbox operation mirroring iOS `RemoteReadingStore.Operation`.
 */
@Serializable
data class ReadingSyncOperation(
    val id: String, // Stable requestId for idempotent retry after lost receipt
    val revisionId: String,
    val change: ReadingSyncChange,
    val recordedAtMs: Long = 0L,
    val submitted: Boolean = false,
    val failureKind: ReadingSyncFailureKind? = null,
    val uploaded: List<ReaderContentImage>? = null,
    val draftId: String? = null,
    val replacedDraft: Boolean = false,
    val deletedMark: ReaderMark? = null,
    val deletionUndoExpiresAtMs: Long? = null,
    val undoRequested: Boolean = false,
) {
    val progress: ReadingSyncChange.Progress?
        get() = change as? ReadingSyncChange.Progress

    val mark: ReaderMark?
        get() = when (change) {
            is ReadingSyncChange.CreateAnnotation -> change.mark
            is ReadingSyncChange.EditAnnotation -> change.mark
            else -> null
        }

    val targetId: String?
        get() = (change as? ReadingSyncChange.DeleteAnnotation)?.targetId

    val isAnnotation: Boolean
        get() = change !is ReadingSyncChange.Progress
}

@Serializable
data class DownloadedEdition(
    val bookId: String,
    val revisionId: String,
    val fileName: String,
    val fileSize: Long,
    val downloadedAtMs: Long,
)

data class LocalCatalogProgress(
    val progressPercent: Double,
    val lastReadAtMs: Long,
    val revisionId: String?,
)

data class CachedServerBookEntry(
    val bookId: String,
    val revisionId: String?,
    val bytes: Long,
    val isExplicitDownload: Boolean,
)

@Serializable
data class AnnotationDeletionRecord(
    val mark: ReaderMark,
    val receipt: CatalogUndoReceipt,
    val revisionId: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("mark", mark.toJson())
        put("receipt", receipt.toJson())
        put("revisionId", revisionId)
    }

    companion object {
        fun fromJson(obj: JSONObject): AnnotationDeletionRecord? {
            val mark = obj.optJSONObject("mark")?.let(ReaderMark::fromJson) ?: return null
            val receipt = CatalogUndoReceipt.fromJson(obj.optJSONObject("receipt")) ?: return null
            val rev = obj.optString("revisionId").takeIf { it.isNotBlank() } ?: return null
            return AnnotationDeletionRecord(mark = mark, receipt = receipt, revisionId = rev)
        }
    }
}

@Serializable
data class ServerBookReadingState(
    val bookId: String,
    val observedRevision: String? = null,
    val snapshotProgress: ReadingProgress? = null,
    val snapshotMarks: List<ReaderMark> = emptyList(),
    val marksConfirmed: Boolean = false,
    val download: DownloadedEdition? = null,
    val operations: List<ReadingSyncOperation> = emptyList(),
    val annotationDeletions: Map<String, AnnotationDeletionRecord> = emptyMap(),
)

data class ReaderAnnotationSnapshot(
    val marks: List<ReaderMark>,
    val confirmed: Boolean,
    val rejectedCount: Int,
)

sealed interface OpenedServerPublication {
    val book: ServerBook
    val revisionId: String
    val progress: ReadingProgress?
    val offlineMode: Boolean
    val needsBackgroundRevalidate: Boolean
    val replacementsJson: String?

    data class LocalFile(
        override val book: ServerBook,
        override val revisionId: String,
        override val progress: ReadingProgress?,
        override val offlineMode: Boolean,
        val file: File,
        override val needsBackgroundRevalidate: Boolean = false,
        val temporary: Boolean = false,
        override val replacementsJson: String? = null,
    ) : OpenedServerPublication

    data class ManifestStream(
        override val book: ServerBook,
        override val revisionId: String,
        override val progress: ReadingProgress?,
        override val offlineMode: Boolean,
        val manifestJson: String,
        override val needsBackgroundRevalidate: Boolean = false,
        override val replacementsJson: String? = null,
    ) : OpenedServerPublication
}

/**
 * Account-scoped server reading storage, auto-cache, explicit downloads, and progress outbox.
 * Mirrors iOS RemoteReadingStore.swift & ReaderContentCache.swift:
 * - Storage is isolated by `sha256(instanceUrl, userId)` and `bookId`.
 * - Personal books may resume from matching download or auto-cache while revalidating online.
 * - Shared books require an online grant before opening from auto-cache.
 * - Explicit full downloads remain readable offline on transport failure; clearing cache keeps
 *   reading progress snapshots and pending writes.
 * - Progress outbox uses stable `requestId`, `expectedUpdatedAt` preconditions + chaining,
 *   and conflict reconciliation (`READING_PROGRESS_CONFLICT` -> auto-resume newer server position).
 */
class RemoteReadingStore internal constructor(
    private val readingRoot: File,
    private val autoCacheRoot: File,
    private val availableCacheBytes: () -> Long = { StatFs(autoCacheRoot.absolutePath).availableBytes },
) {
    constructor(context: Context) : this(
        File(context.applicationContext.filesDir, "ServerReading").apply { mkdirs() },
        File(context.applicationContext.cacheDir, "ReaderContent-v1").apply { mkdirs() },
    )
    private val autoCacheLock = Any()
    private val cacheGenerations = mutableMapOf<File, Long>()
    private val temporaryReadingFiles by lazy {
        TemporaryReadingFiles(File(autoCacheRoot.parentFile, "TemporaryReadingPublications"))
    }
    private val stateMutex = Mutex()
    private val flushMutex = Mutex()
    private val _annotationChanges = MutableStateFlow(0L)
    val annotationChanges = _annotationChanges.asStateFlow()

    // In-memory shared opening grants for the current session: key = "scope:bookId:revisionId" -> timestampMs.
    private val sharedGrants = ConcurrentHashMap<String, Long>()
    private var entryMemoryBytes = 0L
    private val entryMemoryCache = LinkedHashMap<String, PublicationEntryBytes>(32, 0.75f, true)

    private fun entryMemoryKey(account: ServerAccount, bookId: String, revisionId: String, path: String): String =
        "${account.scopeKey}:${sha256Hex(bookId).take(16)}:$revisionId:${cacheGeneration(account, bookId)}:$path"

    private fun getCachedEntryMemory(key: String): PublicationEntryBytes? = synchronized(entryMemoryCache) {
        entryMemoryCache[key]
    }

    private fun putCachedEntryMemory(key: String, entry: PublicationEntryBytes) {
        if (entry.bytes.size > MAX_AUTO_CACHE_ENTRY_BYTES) return
        synchronized(entryMemoryCache) {
            entryMemoryCache.put(key, entry)?.let { prev -> entryMemoryBytes -= prev.bytes.size }
            entryMemoryBytes += entry.bytes.size
            val iter = entryMemoryCache.entries.iterator()
            while (iter.hasNext() && (entryMemoryBytes > MAX_ENTRY_MEMORY_BYTES || entryMemoryCache.size > MAX_ENTRY_MEMORY_ITEMS)) {
                val eldest = iter.next()
                entryMemoryBytes -= eldest.value.bytes.size
                iter.remove()
            }
        }
    }

    private fun clearEntryMemoryForBook(account: ServerAccount, bookId: String) {
        val prefix = "${account.scopeKey}:${sha256Hex(bookId).take(16)}:"
        synchronized(entryMemoryCache) {
            val iter = entryMemoryCache.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.key.startsWith(prefix)) {
                    entryMemoryBytes -= entry.value.bytes.size
                    iter.remove()
                }
            }
        }
    }
    private val ownProgressVersions = ConcurrentHashMap<String, Long>()

    fun imageDirectory(bookKey: String) = File(File(readingRoot.parentFile, "ReadingImages"), sha256Hex(bookKey))

    internal suspend fun prepareImages(
        account: ServerAccount, bookId: String, op: ReadingSyncOperation,
        upload: suspend (ReaderContentImage, String, File) -> ReaderContentImage,
        cancel: suspend (String) -> Unit,
    ): ReadingSyncOperation {
        val images = op.mark?.images ?: return op
        if (op.uploaded != null || images.none { it.url == null }) return op
        val draft = UUID.randomUUID().toString()
        val dir = imageDirectory("reader.server.${account.scopeKey}.$bookId")
        try {
            val files = images.map { image ->
                if (image.url != null) image else {
                    val file = File(dir, UUID.fromString(image.id).toString())
                    if (!file.isFile || file.length() != image.size) throw ServerException.InvalidResponse("missing_image")
                    upload(image, draft, file).copy(localId = image.id)
                }
            }
            // The request receipt includes the draft and ordered file IDs.
            val ready = op.copy(uploaded = files, draftId = draft)
            updateBookState(account, bookId) { state ->
                check(state.operations.any { it.id == op.id })
                state.copy(operations = state.operations.map {
                    if (it.id == op.id) it.copy(uploaded = files, draftId = draft) else it
                })
            }
            return ready
        } catch (error: Exception) {
            if (error !is CancellationException) runCatching { cancel(draft) }
            throw error
        }
    }

    fun isDownloaded(account: ServerAccount, bookId: String): Boolean {
        val state = readBookStateSync(account, bookId) ?: return false
        val dl = state.download ?: return false
        val file = File(accountReadingDir(account), dl.fileName)
        return file.exists() && file.length() > 0L
    }

    private fun syncCounts(state: ServerBookReadingState): SyncStatusSummary {
        var pending = 0
        var rejected = 0
        for (op in state.operations) {
            when (op.failureKind) {
                null, ReadingSyncFailureKind.TRANSIENT -> pending++
                ReadingSyncFailureKind.PROGRESS_CONFLICT -> Unit // Excluded from rejected badge count
                else -> rejected++
            }
        }
        return SyncStatusSummary(pendingCount = pending, rejectedCount = rejected)
    }

    internal data class CatalogState(
        val downloaded: Set<String>,
        val sync: SyncStatusSummary,
        val progress: Map<String, LocalCatalogProgress>,
    )

    internal fun catalogState(account: ServerAccount): CatalogState {
        val dir = accountReadingDir(account)
        val downloaded = mutableSetOf<String>()
        val progress = mutableMapOf<String, LocalCatalogProgress>()
        var pending = 0
        var rejected = 0
        dir.listFiles()?.forEach { file ->
            if (!file.name.endsWith(".state.json")) return@forEach
            val state = parseStateFile(file) ?: return@forEach
            state.download?.let { download ->
                if (File(dir, download.fileName).length() > 0L) downloaded.add(state.bookId)
            }
            val counts = syncCounts(state)
            pending += counts.pendingCount
            rejected += counts.rejectedCount
            computeLocalCatalogProgress(state)?.let { progress[state.bookId] = it }
        }
        return CatalogState(downloaded, SyncStatusSummary(pendingCount = pending, rejectedCount = rejected), progress)
    }

    fun downloadedBookIds(account: ServerAccount): Set<String> {
        val dir = accountReadingDir(account)
        if (!dir.exists()) return emptySet()
        val result = mutableSetOf<String>()
        dir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".state.json")) {
                val state = parseStateFile(file) ?: return@forEach
                val dl = state.download ?: return@forEach
                val epub = File(dir, dl.fileName)
                if (epub.exists() && epub.length() > 0L) {
                    result.add(state.bookId)
                }
            }
        }
        return result
    }

    /**
     * Lists every server book with local bytes (explicit full download or partial auto-cache),
     * mirroring iOS `RemoteReadingStore.cachedBooks()`.
     */
    fun listCachedBooks(account: ServerAccount): List<CachedServerBookEntry> {
        val dir = accountReadingDir(account)
        if (!dir.exists()) return emptyList()
        val result = mutableListOf<CachedServerBookEntry>()
        dir.listFiles()?.forEach { file ->
            if (!file.name.endsWith(".state.json")) return@forEach
            val state = parseStateFile(file) ?: return@forEach
            val dl = state.download
            val dlFile = dl?.let { File(dir, it.fileName) }?.takeIf { it.exists() && it.length() > 0L }
            val autoDir = File(autoCacheRoot, "${account.scopeKey}/${sha256Hex(state.bookId).take(16)}")
            val autoBytes = directoryBytes(autoDir)
            val totalBytes = (dlFile?.length() ?: 0L) + autoBytes
            if (totalBytes > 0L) {
                result.add(
                    CachedServerBookEntry(
                        bookId = state.bookId,
                        revisionId = dl?.revisionId ?: state.observedRevision,
                        bytes = totalBytes,
                        isExplicitDownload = dlFile != null,
                    )
                )
            }
        }
        return result.sortedByDescending { it.bytes }
    }

    private fun directoryBytes(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { directoryBytes(it) } ?: 0L
    }

    fun getSyncStatus(account: ServerAccount): SyncStatusSummary {
        val dir = accountReadingDir(account)
        if (!dir.exists()) return SyncStatusSummary()
        var pending = 0
        var rejected = 0
        dir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".state.json")) {
                val state = parseStateFile(file) ?: return@forEach
                val counts = syncCounts(state)
                pending += counts.pendingCount
                rejected += counts.rejectedCount
            }
        }
        return SyncStatusSummary(pendingCount = pending, rejectedCount = rejected)
    }

    /**
     * Returns local progress overlays (pending outbox + cached snapshot) for every server book
     * under [account], mirroring iOS `RemoteReadingStore.catalogState()`.
     */
    fun localCatalogProgress(account: ServerAccount): Map<String, LocalCatalogProgress> {
        val dir = accountReadingDir(account)
        if (!dir.exists()) return emptyMap()
        val result = mutableMapOf<String, LocalCatalogProgress>()
        dir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".state.json")) {
                val state = parseStateFile(file) ?: return@forEach
                computeLocalCatalogProgress(state)?.let { result[state.bookId] = it }
            }
        }
        return result
    }

    /**
     * Removes permanently failed / rejected progress operations while preserving pending
     * and transient-retry operations.
     */
    suspend fun discardFailedOps(account: ServerAccount): Int = withContext(Dispatchers.IO) {
        val dir = accountReadingDir(account)
        if (!dir.exists()) return@withContext 0
        var removed = 0
        val bookIds = dir.listFiles()
            ?.filter { it.name.endsWith(".state.json") }
            ?.mapNotNull { parseStateFile(it)?.bookId }
            .orEmpty()
        for (bookId in bookIds) {
            updateBookState(account, bookId) { current ->
                val kept = current.operations.filter { op ->
                    op.failureKind == null || op.failureKind == ReadingSyncFailureKind.TRANSIENT
                }
                removed += current.operations.size - kept.size
                if (kept.size == current.operations.size) {
                    current
                } else {
                    current.copy(operations = kept)
                }
            }
        }
        removed
    }

    fun getLocalSnapshotProgress(account: ServerAccount, bookId: String): ReadingProgress? =
        readBookStateSync(account, bookId)?.snapshotProgress

    fun snapshotMarks(account: ServerAccount, bookId: String, revisionId: String): List<ReaderMark> =
        annotationSnapshot(account, bookId, revisionId).marks

    fun annotationSnapshot(account: ServerAccount, bookId: String, revisionId: String): ReaderAnnotationSnapshot {
        val state = readBookStateSync(account, bookId) ?: ServerBookReadingState(bookId)
        return ReaderAnnotationSnapshot(
            marks = projectMarks(state, revisionId),
            confirmed = state.marksConfirmed,
            rejectedCount = state.operations.count {
                it.isAnnotation && it.revisionId == revisionId &&
                    it.failureKind != null && it.failureKind != ReadingSyncFailureKind.TRANSIENT
            },
        )
    }

    suspend fun refreshMarks(
        server: BookDockServer,
        account: ServerAccount,
        bookId: String,
    ): List<ReaderMark> = withContext(Dispatchers.IO) {
        require(server.account == account)
        val previousMarks = readBookStateSync(account, bookId)?.snapshotMarks.orEmpty()
        val fetched = server.readingMarks(bookId, background = true)
        var resulting = fetched
        updateBookState(account, bookId) { cur ->
            if (cur.snapshotMarks == previousMarks) {
                cur.copy(snapshotMarks = preserveClientIds(previousMarks, fetched), marksConfirmed = true)
            } else {
                resulting = cur.snapshotMarks
                cur
            }
        }
        resulting
    }

    private fun validateImages(
        account: ServerAccount, bookId: String, state: ServerBookReadingState,
        mark: ReaderMark, previous: ReaderMark?,
    ) {
        if (mark.type != ReaderMarkType.NOTE) return
        val images = mark.images ?: return
        require(images.isNotEmpty() || !mark.note.isNullOrBlank())
        val ids = images.map { it.id }.toSet()
        require(ids.size == images.size && ids.size <= 20)
        val dir = imageDirectory("reader.server.${account.scopeKey}.$bookId")
        for (image in images) {
            if (previous?.images?.any { it.id == image.id && it.url == image.url } == true) continue
            require(image.url == null && image.size in 1..5242880L)
            val file = File(dir, UUID.fromString(image.id).toString())
            require(file.isFile && file.length() == image.size)
        }
        require(state.operations.none { pending ->
            pending.mark != null && pending.mark!!.id != mark.id &&
                pending.mark!!.images.orEmpty().any { it.id in ids }
        })
    }

    suspend fun enqueueAnnotationCreate(
        account: ServerAccount,
        bookId: String,
        revisionId: String,
        mark: ReaderMark,
    ) = withContext(Dispatchers.IO) {
        val normalized = AnnotationMutations.putMark(emptyList(), mark).single()
        val op = ReadingSyncOperation(
            id = UUID.randomUUID().toString(),
            revisionId = revisionId,
            change = ReadingSyncChange.CreateAnnotation(normalized),
            recordedAtMs = System.currentTimeMillis(),
        )
        updateBookState(account, bookId) { cur ->
            validateImages(account, bookId, cur, mark, null)
            cur.copy(operations = cur.operations + op)
        }
    }

    suspend fun enqueueAnnotationEdit(
        account: ServerAccount,
        bookId: String,
        revisionId: String,
        mark: ReaderMark,
    ) = withContext(Dispatchers.IO) {
        updateBookState(account, bookId) { cur ->
            val existing = projectMarks(cur, revisionId).firstOrNull { it.id == mark.id || it.clientId == mark.id }
                ?: error("Annotation is no longer available")
            val edited = existing.copy(
                text = if (existing.type == ReaderMarkType.NOTE) existing.text else mark.text,
                note = if (existing.type == ReaderMarkType.NOTE) mark.note else existing.note,
                visibility = mark.visibility ?: existing.visibility,
                images = mark.images?.map { image ->
                    existing.images?.find { it.localId == image.id } ?: image
                } ?: existing.images,
                style = mark.style,
                color = mark.color,
                updatedAt = System.currentTimeMillis(),
            )
            val op = ReadingSyncOperation(
                id = UUID.randomUUID().toString(),
                revisionId = revisionId,
                change = ReadingSyncChange.EditAnnotation(edited),
                recordedAtMs = System.currentTimeMillis(),
            )
            validateImages(account, bookId, cur, edited, existing)
            cur.copy(operations = cur.operations + op)
        }
    }

    suspend fun deleteAnnotation(
        account: ServerAccount,
        bookId: String,
        revisionId: String,
        markId: String,
        nowMs: Long = System.currentTimeMillis(),
    ): String = withContext(Dispatchers.IO) {
        val receiptId = UUID.randomUUID().toString()
        updateBookState(account, bookId) { cur ->
            val visible = projectMarks(cur, revisionId)
            val target = visible.firstOrNull { it.id == markId || it.clientId == markId }
                ?: throw IllegalStateException("Mark not found: $markId")
            if (target.revisionId != null && target.revisionId != revisionId) {
                throw IllegalStateException("Cannot delete annotation from another revision")
            }
            val op = ReadingSyncOperation(
                id = receiptId,
                revisionId = revisionId,
                change = ReadingSyncChange.DeleteAnnotation(target.id),
                recordedAtMs = nowMs,
                deletedMark = target,
                deletionUndoExpiresAtMs = nowMs + AnnotationMutations.UNDO_WINDOW_MS,
            )
            cur.copy(operations = cur.operations + op)
        }
        receiptId
    }

    suspend fun deleteAnnotations(
        account: ServerAccount,
        bookId: String,
        revisionId: String,
        markIds: Set<String>,
    ) = withContext(Dispatchers.IO) {
        updateBookState(account, bookId) { cur ->
            val visible = projectMarks(cur, revisionId)
            val targets = markIds.map { id ->
                visible.firstOrNull { it.id == id || it.clientId == id }?.takeIf {
                    it.revisionId == null || it.revisionId == revisionId
                } ?: error("Annotation is no longer available")
            }
            val nowMs = System.currentTimeMillis()
            cur.copy(operations = cur.operations + targets.distinctBy { it.id }.map { target ->
                ReadingSyncOperation(
                    id = UUID.randomUUID().toString(),
                    revisionId = revisionId,
                    change = ReadingSyncChange.DeleteAnnotation(target.id),
                    recordedAtMs = nowMs,
                )
            })
        }
    }

    suspend fun undoAnnotationDeletion(
        account: ServerAccount,
        bookId: String,
        revisionId: String,
        receiptId: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = withContext(Dispatchers.IO) {
        updateBookState(account, bookId) { cur ->
            val idx = cur.operations.indexOfFirst {
                it.id == receiptId && it.revisionId == revisionId && it.deletedMark != null &&
                    (it.failureKind == null || it.failureKind == ReadingSyncFailureKind.TRANSIENT)
            }
            if (idx >= 0) {
                val op = cur.operations[idx]
                if ((op.deletionUndoExpiresAtMs ?: Long.MAX_VALUE) <= nowMs) {
                    throw IllegalStateException("Undo window expired")
                }
                val mutable = cur.operations.toMutableList()
                if (op.submitted) {
                    if (op.deletedMark?.type == ReaderMarkType.NOTE) {
                        throw IllegalStateException("Submitted note deletion cannot be undone")
                    }
                    mutable[idx] = op.copy(undoRequested = true)
                } else {
                    mutable.removeAt(idx)
                }
                return@updateBookState cur.copy(operations = mutable)
            }
            val deletions = cur.annotationDeletions.toMutableMap()
            val record = deletions.remove(receiptId)
                ?: throw IllegalStateException("Undo receipt unavailable")
            if (record.revisionId != revisionId ||
                (record.receipt.expiresAtMs ?: Long.MAX_VALUE) <= nowMs
            ) {
                throw IllegalStateException("Undo receipt expired")
            }
            val restoreOp = ReadingSyncOperation(
                id = UUID.randomUUID().toString(),
                revisionId = revisionId,
                change = ReadingSyncChange.RestoreAnnotation(record),
                recordedAtMs = nowMs,
            )
            cur.copy(
                annotationDeletions = deletions,
                operations = cur.operations + restoreOp,
            )
        }
    }

    fun acknowledgedProgressVersion(account: ServerAccount, bookId: String, revisionId: String): Long? =
        ownProgressVersions["${account.scopeKey}:$bookId:$revisionId"]

    fun clearSessionGrants() {
        sharedGrants.clear()
        ownProgressVersions.clear()
    }

    /**
     * Opens a server book applying iOS personal vs shared, auto-cache vs explicit download,
     * and offline transport fallback rules.
     */
    suspend fun open(
        server: BookDockServer,
        account: ServerAccount,
        book: ServerBook,
    ): OpenedServerPublication {
        var temporary: File? = null
        try {
            return withContext(Dispatchers.IO) {
                openPublication(server, account, book).also { publication ->
                    temporary = (publication as? OpenedServerPublication.LocalFile)?.takeIf { it.temporary }?.file
                }
            }
        } catch (cancelled: CancellationException) {
            temporary?.let(temporaryReadingFiles::release)
            throw cancelled
        }
    }

    internal suspend fun prefetchOpening(server: BookDockServer, account: ServerAccount, book: ServerBook) =
        withContext(Dispatchers.IO) {
            if (server.account != account || book.revisionId.isNullOrBlank()) return@withContext
            val state = readBookStateSync(account, book.id) ?: ServerBookReadingState(book.id)
            val revision = matchingLocalRevision(account, state, book.revisionId)
            if (book.isOwned && revision != null &&
                (state.observedRevision == null || state.observedRevision == revision) &&
                (matchingDownloadFile(account, state, revision) != null ||
                    (state.download == null && hasAnyCachedEntry(account, book.id, revision)))
            ) return@withContext
            server.prefetchReaderOpen(book.id, revision, book.revisionId)
        }

    private suspend fun openPublication(
        server: BookDockServer,
        account: ServerAccount,
        book: ServerBook,
    ): OpenedServerPublication = withContext(Dispatchers.IO) {
        val generation = cacheGeneration(account, book.id)
        val state = readBookStateSync(account, book.id) ?: ServerBookReadingState(book.id)
        val expectedRev = book.revisionId
        val hasFreshGrant = expectedRev != null && hasFreshSharedGrant(account, book.id, expectedRev)

        // 0. Local-first fast-path mirroring iOS RemoteReadingStore.open:
        // Owned books (or shared books with a fresh session grant) with a matching local download
        // or auto-cache open immediately and revalidate access/revision/progress in the background.
        if (expectedRev != null && (book.isOwned || hasFreshGrant) &&
            (state.observedRevision == null || state.observedRevision == expectedRev)
        ) {
            val dlFile = matchingDownloadFile(account, state, expectedRev)
            if (dlFile != null) {
                return@withContext OpenedServerPublication.LocalFile(
                    book = book,
                    revisionId = expectedRev,
                    progress = effectiveLocalProgress(state, expectedRev),
                    offlineMode = false,
                    file = dlFile,
                    needsBackgroundRevalidate = true,
                )
            }
            if (state.download == null) {
                val cachedManifest = readCachedManifest(account, book.id, expectedRev)
                if (cachedManifest != null && hasAnyCachedEntry(account, book.id, expectedRev)) {
                    return@withContext OpenedServerPublication.ManifestStream(
                        book = book,
                        revisionId = expectedRev,
                        progress = effectiveLocalProgress(state, expectedRev),
                        offlineMode = false,
                        manifestJson = cachedManifest,
                        needsBackgroundRevalidate = true,
                    )
                }
            }
        }

        // 1. Online open attempt via /reader/open (or legacy fallback).
        try {
            val openResp = server.readerOpen(
                bookId = book.id,
                cachedRevisionId = matchingLocalRevision(account, state, expectedRev),
                expectedRevision = expectedRev,
            )
            if (openResp != null) {
                val resolvedBook = openResp.book
                val rev = resolvedBook.revisionId ?: expectedRev
                    ?: throw ServerException.InvalidResponse("missing_revision")
                if (!resolvedBook.isOwned) {
                    recordSharedGrant(account, resolvedBook.id, rev)
                }
                val mergedProgress = recordOpeningProgress(account, resolvedBook.id, rev, openResp.progress)

                when (openResp.publicationMode) {
                    "cached" -> {
                        val dlFile = matchingDownloadFile(account, state, rev)
                        if (dlFile != null) {
                            return@withContext OpenedServerPublication.LocalFile(
                                book = resolvedBook,
                                revisionId = rev,
                                progress = mergedProgress,
                                offlineMode = false,
                                file = dlFile,
                                replacementsJson = openResp.replacementsJson,
                            )
                        }
                        val cachedManifest = readCachedManifest(account, resolvedBook.id, rev)
                        if (cachedManifest != null) {
                            return@withContext OpenedServerPublication.ManifestStream(
                                book = resolvedBook,
                                revisionId = rev,
                                progress = mergedProgress,
                                offlineMode = false,
                                manifestJson = cachedManifest,
                                replacementsJson = openResp.replacementsJson,
                            )
                        }
                    }
                    "manifest" -> {
                        val manifestJson = openResp.manifestJson
                        if (!manifestJson.isNullOrBlank()) {
                            writeCachedManifest(account, resolvedBook.id, rev, manifestJson, state.download != null, generation)
                            val initialPath = openResp.initialEntryPath
                            val entries = JSONObject(manifestJson).optJSONArray("entries")
                            if (initialPath != null && entries != null &&
                                (0 until entries.length()).any { entries.optJSONObject(it)?.optString("path") == initialPath }
                            ) {
                                val markup = openResp.initialEntryMarkup
                                val bytes = markup?.toByteArray(Charsets.UTF_8) ?: openResp.initialEntryBase64?.let {
                                    runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull()
                                }
                                if (bytes != null) {
                                    writeCachedEntry(
                                        account = account,
                                        bookId = resolvedBook.id,
                                        revisionId = rev,
                                        path = initialPath,
                                        mime = if (markup != null) "application/json"
                                            else openResp.initialEntryMime ?: "application/xhtml+xml",
                                        bytes = bytes,
                                        isPinnedDownload = state.download != null,
                                        generation = generation,
                                    )
                                }
                            }
                            return@withContext OpenedServerPublication.ManifestStream(
                                book = resolvedBook,
                                revisionId = rev,
                                progress = mergedProgress,
                                offlineMode = false,
                                manifestJson = manifestJson,
                                replacementsJson = openResp.replacementsJson,
                            )
                        }
                    }
                }
                // Fallback to full file stream if mode == "file" or cached copy missing.
                return@withContext openViaDownloadFallback(server, account, resolvedBook, rev, mergedProgress, state, openResp.replacementsJson)
            } else {
                // Legacy server without /reader/open: detail + progress + manifest/file.
                val detail = server.bookDetail(book.id)
                val rev = detail.revisionId ?: expectedRev
                    ?: throw ServerException.InvalidResponse("missing_revision")
                if (!detail.isOwned) recordSharedGrant(account, detail.id, rev)
                val remoteProgress = loadOpeningProgress(server, detail.id)
                val mergedProgress = recordOpeningProgress(account, detail.id, rev, remoteProgress)

                val dlFile = matchingDownloadFile(account, state, rev)
                if (dlFile != null) {
                    return@withContext OpenedServerPublication.LocalFile(
                        book = detail,
                        revisionId = rev,
                        progress = mergedProgress,
                        offlineMode = false,
                        file = dlFile,
                    )
                }
                val manifest = server.readerManifest(detail.id, rev)
                if (manifest != null) {
                    writeCachedManifest(account, detail.id, rev, manifest, state.download != null, generation)
                    return@withContext OpenedServerPublication.ManifestStream(
                        book = detail,
                        revisionId = rev,
                        progress = mergedProgress,
                        offlineMode = false,
                        manifestJson = manifest,
                    )
                }
                return@withContext openViaDownloadFallback(server, account, detail, rev, mergedProgress, state)
            }
        } catch (e: ServerException) {
            if (e.isUnauthorized) {
                clearSharedGrant(account, book.id)
                throw e
            }
            if (e.isPermissionOrMissing) {
                clearSharedGrant(account, book.id)
                removeDownload(account, book.id)
                throw e
            }
            if (e.isTransportFailure) {
                // Offline fallback rules:
                // 1. Explicit full download is always readable offline on transport failure.
                val dl = state.download
                if (dl != null) {
                    val file = File(accountReadingDir(account), dl.fileName)
                    if (file.exists() && file.length() > 0L) {
                        return@withContext OpenedServerPublication.LocalFile(
                            book = book.copy(revisionId = dl.revisionId),
                            revisionId = dl.revisionId,
                            progress = effectiveLocalProgress(state, dl.revisionId),
                            offlineMode = true,
                            file = file,
                        )
                    }
                }
                // 2. Personal auto-cache with matching revision can resume if manifest + entries exist.
                if (book.isOwned && expectedRev != null) {
                    val cachedManifest = readCachedManifest(account, book.id, expectedRev)
                    if (cachedManifest != null && hasAnyCachedEntry(account, book.id, expectedRev)) {
                        return@withContext OpenedServerPublication.ManifestStream(
                            book = book,
                            revisionId = expectedRev,
                            progress = effectiveLocalProgress(state, expectedRev),
                            offlineMode = true,
                            manifestJson = cachedManifest,
                        )
                    }
                }
                // 3. Shared book with fresh grant & auto-cache.
                if (!book.isOwned && hasFreshGrant) {
                    val rev = requireNotNull(expectedRev)
                    val cachedManifest = readCachedManifest(account, book.id, rev)
                    if (cachedManifest != null && hasAnyCachedEntry(account, book.id, rev)) {
                        return@withContext OpenedServerPublication.ManifestStream(
                            book = book,
                            revisionId = rev,
                            progress = effectiveLocalProgress(state, rev),
                            offlineMode = true,
                            manifestJson = cachedManifest,
                        )
                    }
                }
            }
            throw e
        }
    }

    /**
     * Fetches an entry for an online/cached manifest publication, consulting the auto-cache first.
     */
    suspend fun readManifestEntry(
        server: BookDockServer,
        account: ServerAccount,
        bookId: String,
        revisionId: String,
        path: String,
        background: Boolean = false,
    ): PublicationEntryBytes = withContext(Dispatchers.IO) {
        val generation = cacheGeneration(account, bookId)
        readCachedEntry(account, bookId, revisionId, path)?.let { return@withContext it }
        server.readerEntry(
            bookId, revisionId, path, background,
            cacheGeneration = generation,
            cached = { readCachedEntry(account, bookId, revisionId, path) },
            store = { entry ->
                val pinned = readBookStateSync(account, bookId)?.download != null
                writeCachedEntry(account, bookId, revisionId, path, entry.mime, entry.bytes, pinned, generation)
            },
        )
    }

    /**
     * Explicit full-book download. Preserves any previous valid download if the new download fails.
     */
    suspend fun downloadFullBook(
        server: BookDockServer,
        account: ServerAccount,
        book: ServerBook,
    ): DownloadedEdition = withContext(Dispatchers.IO) {
        if (server.account != account) throw CancellationException("Download account changed")
        val detail = server.bookDetail(book.id)
        if (detail.id != book.id) throw ServerException.InvalidResponse("unexpected_book")
        val rev = detail.revisionId?.takeIf { it.isNotBlank() }
            ?: throw ServerException.InvalidResponse("missing_revision")

        val dir = accountReadingDir(account).apply { mkdirs() }
        val fileName = "${UUID.randomUUID()}.epub"
        val tempFile = File(dir, "$fileName.part")
        val finalFile = File(dir, fileName)
        var published = false

        try {
            server.downloadBookFile(detail.id, rev, tempFile)
            if (!tempFile.exists() || tempFile.length() <= 0L) {
                throw ServerException.InvalidResponse("empty_download")
            }
            val baselineMarks = readBookStateSync(account, detail.id)?.snapshotMarks.orEmpty()
            val downloadedMarks = server.readingMarks(detail.id)
            val remoteProgress = loadOpeningProgress(server, detail.id)
            // Validate the revision after reading both the publication and its record snapshots.
            val checkDetail = server.bookDetail(detail.id)
            if (server.account != account) throw CancellationException("Download account changed")
            if (checkDetail.id != detail.id) throw ServerException.InvalidResponse("unexpected_book")
            if (checkDetail.revisionId != rev) {
                throw ServerException.Api(409, "READER_REVISION_CHANGED", "Book revision changed during download")
            }
            Files.move(tempFile.toPath(), finalFile.toPath(), StandardCopyOption.ATOMIC_MOVE)

            val edition = DownloadedEdition(
                bookId = detail.id,
                revisionId = rev,
                fileName = fileName,
                fileSize = finalFile.length(),
                downloadedAtMs = System.currentTimeMillis(),
            )
            var oldFileName: String? = null
            updateBookState(account, detail.id) { current ->
                oldFileName = current.download?.fileName
                current.copy(
                    observedRevision = rev,
                    snapshotProgress = mergeServerProgress(current.snapshotProgress, remoteProgress),
                    snapshotMarks = if (current.snapshotMarks == baselineMarks) {
                        preserveClientIds(baselineMarks, downloadedMarks)
                    } else current.snapshotMarks,
                    marksConfirmed = true,
                    download = edition,
                )
            }
            published = true
            if (oldFileName != null && oldFileName != fileName) {
                File(dir, oldFileName!!).delete()
            }
            // Clear auto-cache for this book since full download supersedes it.
            clearAutoCacheForBook(account, detail.id)
            edition
        } finally {
            tempFile.delete()
            if (!published) finalFile.delete()
        }
    }

    /**
     * Removes downloaded bytes and auto-cache while preserving reading progress and pending writes.
     */
    suspend fun removeDownload(account: ServerAccount, bookId: String) = withContext(Dispatchers.IO) {
        var oldFileName: String? = null
        updateBookState(account, bookId) { current ->
            oldFileName = current.download?.fileName
            current.copy(download = null)
        }
        oldFileName?.let { File(accountReadingDir(account), it).delete() }
        clearAutoCacheForBook(account, bookId)
    }

    /**
     * Enqueues a reading progress write with coalescing for unsubmitted ops on the same baseline.
     */
    suspend fun enqueueProgress(
        account: ServerAccount,
        bookId: String,
        revisionId: String,
        cfi: String,
        contentCfi: String?,
        fraction: Double?,
        chapter: String?,
        chapterHref: String?,
        expectedUpdatedAtMs: Long?,
    ) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        updateBookState(account, bookId) { current ->
            val ops = current.operations.toMutableList()
            val lastIdx = ops.indexOfLast { op ->
                val progress = op.change as? ReadingSyncChange.Progress ?: return@indexOfLast false
                !op.submitted &&
                    op.failureKind == null &&
                    op.revisionId == revisionId &&
                    progress.expectedUpdatedAtMs == expectedUpdatedAtMs
            }
            val nextOp = ReadingSyncOperation(
                id = if (lastIdx >= 0) ops[lastIdx].id else UUID.randomUUID().toString(),
                revisionId = revisionId,
                change = ReadingSyncChange.Progress(
                    cfi = cfi,
                    contentCfi = contentCfi,
                    fraction = fraction,
                    chapter = chapter,
                    chapterHref = chapterHref,
                    expectedUpdatedAtMs = expectedUpdatedAtMs,
                ),
                recordedAtMs = now,
            )
            if (lastIdx >= 0) {
                ops[lastIdx] = nextOp
            } else {
                ops.add(nextOp)
            }
            current.copy(
                observedRevision = revisionId,
                operations = ops,
            )
        }
    }

    /**
     * Replays all pending reading sync operations for [account] in unified outbox order.
     * Returns a map of `bookId -> newerServerProgress` for any book where a conflict or server
     * update should be reconciled in an active reader.
     */
    private fun ReadingSyncOperation.requestMark() = requireNotNull(mark).let { it.copy(images = uploaded ?: it.images) }

    private suspend fun prepareUpload(
        server: BookDockServer, account: ServerAccount, bookId: String, op: ReadingSyncOperation, active: () -> Boolean,
    ): ReadingSyncOperation {
        fun guard() {
            if (!active() || server.account != account) throw CancellationException()
        }
        guard()
        return prepareImages(account, bookId, op, { image, draft, file ->
            guard()
            server.uploadIdeaImage(
                bookId,
                op.mark?.id?.takeIf { op.change is ReadingSyncChange.EditAnnotation },
                draft,
                image,
                file,
            )
        }, { draft ->
            guard()
            server.cancelImageDraft(draft)
        }).also { guard() }
    }

    suspend fun flushPending(
        server: BookDockServer,
        account: ServerAccount,
        canReplay: () -> Boolean,
    ): Map<String, ReadingProgress> = replayPending(
        account = account,
        canReplay = canReplay,
        requireReadingSync = { server.requireReadingSync(minVersion = 1) },
        loadRevision = { bookId -> server.bookDetail(bookId, background = true).revisionId },
        saveProgress = { bookId, op ->
            val progress = requireNotNull(op.progress)
            server.putProgress(
                bookId = bookId,
                revisionId = op.revisionId,
                cfi = progress.cfi,
                contentCfi = progress.contentCfi,
                fraction = progress.fraction,
                chapter = progress.chapter,
                expectedUpdatedAtMs = progress.expectedUpdatedAtMs,
                requestId = op.id,
            )
        },
        loadProgress = { bookId -> server.getProgress(bookId, background = true) },
        createMark = { bookId, op ->
            val ready = prepareUpload(server, account, bookId, op, canReplay)
            server.createMark(bookId, op.revisionId, ready.requestMark(), requestId = op.id, draftId = ready.draftId)
        },
        editMark = { bookId, op ->
            val ready = prepareUpload(server, account, bookId, op, canReplay)
            server.editMark(ready.requestMark(), ready.draftId)
        },
        deleteMark = { _, op ->
            val targetId = (op.change as ReadingSyncChange.DeleteAnnotation).targetId
            server.deleteMark(targetId)
        },
        undoMutation = { token -> server.undoCatalogMutation(token) },
        loadMarks = { bookId -> server.readingMarks(bookId, background = true) },
    )

    internal suspend fun replayPending(
        account: ServerAccount,
        canReplay: () -> Boolean,
        requireReadingSync: suspend () -> Unit,
        loadRevision: suspend (bookId: String) -> String?,
        saveProgress: suspend (bookId: String, op: ReadingSyncOperation) -> ReadingProgress,
        loadProgress: suspend (bookId: String) -> ReadingProgress?,
        createMark: (suspend (bookId: String, op: ReadingSyncOperation) -> ReaderMark)? = null,
        editMark: (suspend (bookId: String, op: ReadingSyncOperation) -> ReaderMark)? = null,
        deleteMark: (suspend (bookId: String, op: ReadingSyncOperation) -> CatalogUndoReceipt?)? = null,
        undoMutation: (suspend (token: String) -> Unit)? = null,
        loadMarks: (suspend (bookId: String) -> List<ReaderMark>)? = null,
    ): Map<String, ReadingProgress> = flushMutex.withLock {
        withContext(Dispatchers.IO) {
            val reconciled = mutableMapOf<String, ReadingProgress>()
            if (!canReplay()) return@withContext reconciled
            val dir = accountReadingDir(account)
            if (!dir.exists()) return@withContext reconciled

            val canReplayAnnotations = createMark != null && editMark != null && deleteMark != null &&
                undoMutation != null && loadMarks != null

            val bookIdsWithPending = dir.listFiles()
                ?.filter { it.name.endsWith(".state.json") }
                ?.mapNotNull { parseStateFile(it) }
                ?.filter { state ->
                    state.operations.any {
                        (it.failureKind == null || it.failureKind == ReadingSyncFailureKind.TRANSIENT) &&
                            (!it.isAnnotation || canReplayAnnotations)
                    }
                }
                ?.map { it.bookId }
                .orEmpty()

            if (bookIdsWithPending.isEmpty()) return@withContext reconciled

            // Guard: verify server supports reading sync protocol >= 1.
            requireReadingSync()

            for (bookId in bookIdsWithPending) {
                if (!canReplay()) break
                val currentRev = try {
                    loadRevision(bookId)
                } catch (e: ServerException) {
                    if (!canReplay()) break
                    if (e.isPermissionOrMissing) {
                        removeDownload(account, bookId)
                        markPendingFailed(account, bookId, null, ReadingSyncFailureKind.PERMISSION)
                        continue
                    }
                    throw e
                }
                if (!canReplay()) break
                if (currentRev != null) {
                    markRevisionMismatched(account, bookId, currentRev)
                }

                val now = System.currentTimeMillis()
                while (true) {
                    if (!canReplay()) break
                    var claimed: ReadingSyncOperation? = null
                    // Select and freeze the next ordered outbox payload under the same lock used to coalesce edits.
                    updateBookState(account, bookId) { current ->
                        val index = current.operations.indexOfFirst {
                            (it.failureKind == null || it.failureKind == ReadingSyncFailureKind.TRANSIENT) &&
                                (!it.isAnnotation || canReplayAnnotations)
                        }
                        if (index < 0) return@updateBookState current
                        val mutable = current.operations.toMutableList()
                        claimed = mutable[index].copy(submitted = true, failureKind = null)
                        mutable[index] = requireNotNull(claimed)
                        current.copy(operations = mutable)
                    }
                    val op = claimed ?: break
                    if (!canReplay()) break

                    when (val change = op.change) {
                        is ReadingSyncChange.Progress -> {
                            val stopBook = replayProgressOperation(
                                account = account,
                                bookId = bookId,
                                op = op,
                                progress = change,
                                canReplay = canReplay,
                                saveProgress = saveProgress,
                                loadProgress = loadProgress,
                                reconciled = reconciled,
                            )
                            if (stopBook) break
                        }
                        is ReadingSyncChange.CreateAnnotation,
                        is ReadingSyncChange.EditAnnotation,
                        is ReadingSyncChange.DeleteAnnotation,
                        is ReadingSyncChange.RestoreAnnotation,
                        -> {
                            val stopBook = replayAnnotationOperation(
                                account = account,
                                bookId = bookId,
                                op = op,
                                now = now,
                                canReplay = canReplay,
                                createMark = requireNotNull(createMark),
                                editMark = requireNotNull(editMark),
                                deleteMark = requireNotNull(deleteMark),
                                undoMutation = requireNotNull(undoMutation),
                                loadMarks = requireNotNull(loadMarks),
                            )
                            if (stopBook) break
                        }
                    }
                }
            }
            reconciled
        }
    }

    private suspend fun replayProgressOperation(
        account: ServerAccount,
        bookId: String,
        op: ReadingSyncOperation,
        progress: ReadingSyncChange.Progress,
        canReplay: () -> Boolean,
        saveProgress: suspend (bookId: String, op: ReadingSyncOperation) -> ReadingProgress,
        loadProgress: suspend (bookId: String) -> ReadingProgress?,
        reconciled: MutableMap<String, ReadingProgress>,
    ): Boolean {
        try {
            val saved = saveProgress(bookId, op)
            val newUpdatedAt = saved.updatedAtMs
            if (newUpdatedAt != null) {
                ownProgressVersions["${account.scopeKey}:$bookId:${op.revisionId}"] = newUpdatedAt
            }
            // Remove succeeded op & chain expectedUpdatedAt for queued unsubmitted progress ops sharing the old baseline.
            updateBookState(account, bookId) { cur ->
                val remaining = cur.operations
                    .filterNot { it.id == op.id }
                    .map { other ->
                        val otherProgress = other.change as? ReadingSyncChange.Progress
                        if (otherProgress != null &&
                            !other.submitted &&
                            other.failureKind == null &&
                            other.revisionId == op.revisionId &&
                            otherProgress.expectedUpdatedAtMs == progress.expectedUpdatedAtMs &&
                            newUpdatedAt != null
                        ) {
                            other.copy(change = otherProgress.copy(expectedUpdatedAtMs = newUpdatedAt))
                        } else {
                            other
                        }
                    }
                cur.copy(
                    snapshotProgress = mergeServerProgress(cur.snapshotProgress, saved),
                    operations = remaining,
                )
            }
            return false
        } catch (e: ServerException) {
            if (e.isUnauthorized) throw e
            if (!canReplay()) return true
            when (classifySyncFailure(e)) {
                ReadingSyncFailureKind.TRANSIENT -> {
                    updateBookState(account, bookId) { cur ->
                        cur.copy(
                            operations = cur.operations.map {
                                if (it.id == op.id) it.copy(failureKind = ReadingSyncFailureKind.TRANSIENT) else it
                            },
                        )
                    }
                    return true
                }
                ReadingSyncFailureKind.PROGRESS_CONFLICT -> {
                    // Mark this op and any siblings sharing the stale expectedUpdatedAt as conflict,
                    // then fetch the newer server progress for reconciliation.
                    updateBookState(account, bookId) { cur ->
                        cur.copy(
                            operations = cur.operations.map { other ->
                                val otherProgress = other.change as? ReadingSyncChange.Progress
                                if (otherProgress != null &&
                                    (other.failureKind == null || other.failureKind == ReadingSyncFailureKind.TRANSIENT) &&
                                    other.revisionId == op.revisionId &&
                                    otherProgress.expectedUpdatedAtMs == progress.expectedUpdatedAtMs
                                ) {
                                    other.copy(failureKind = ReadingSyncFailureKind.PROGRESS_CONFLICT)
                                } else {
                                    other
                                }
                            },
                        )
                    }
                    val latest = try {
                        loadProgress(bookId)
                    } catch (error: ServerException) {
                        if (error.isUnauthorized) throw error
                        null
                    }
                    if (latest != null) {
                        updateBookState(account, bookId) { cur ->
                            cur.copy(snapshotProgress = mergeServerProgress(cur.snapshotProgress, latest))
                        }
                        reconciled[bookId] = latest
                    }
                    return false
                }
                ReadingSyncFailureKind.REVISION_CHANGED -> {
                    markPendingFailed(account, bookId, op.revisionId, ReadingSyncFailureKind.REVISION_CHANGED)
                    return true
                }
                ReadingSyncFailureKind.PERMISSION -> {
                    removeDownload(account, bookId)
                    markPendingFailed(account, bookId, null, ReadingSyncFailureKind.PERMISSION)
                    return true
                }
                ReadingSyncFailureKind.REJECTED -> {
                    updateBookState(account, bookId) { cur ->
                        cur.copy(
                            operations = cur.operations.map {
                                if (it.id == op.id) it.copy(failureKind = ReadingSyncFailureKind.REJECTED) else it
                            },
                        )
                    }
                    return false
                }
            }
        }
    }

    private suspend fun replayAnnotationOperation(
        account: ServerAccount,
        bookId: String,
        op: ReadingSyncOperation,
        now: Long,
        canReplay: () -> Boolean,
        createMark: suspend (bookId: String, op: ReadingSyncOperation) -> ReaderMark,
        editMark: suspend (bookId: String, op: ReadingSyncOperation) -> ReaderMark,
        deleteMark: suspend (bookId: String, op: ReadingSyncOperation) -> CatalogUndoReceipt?,
        undoMutation: suspend (token: String) -> Unit,
        loadMarks: suspend (bookId: String) -> List<ReaderMark>,
    ): Boolean {
        try {
            var savedMark: ReaderMark? = null
            var deleteReceipt: CatalogUndoReceipt? = null
            var deletedId: String? = null
            when (val change = op.change) {
                is ReadingSyncChange.CreateAnnotation -> {
                    savedMark = createMark(bookId, op)
                }
                is ReadingSyncChange.EditAnnotation -> {
                    savedMark = editMark(bookId, op)
                }
                is ReadingSyncChange.DeleteAnnotation -> {
                    try {
                        deleteReceipt = deleteMark(bookId, op)
                    } catch (e: ServerException.Api) {
                        if (e.httpStatus == 404 && ReadingSyncFailurePolicy.current.isDeleteAlreadyApplied(e)) {
                            deleteReceipt = null
                        } else {
                            throw e
                        }
                    }
                    deletedId = change.targetId
                }
                is ReadingSyncChange.RestoreAnnotation -> {
                    val entry = change.record
                    try {
                        undoMutation(entry.receipt.token)
                        val marks = loadMarks(bookId)
                        savedMark = marks.firstOrNull { it.id == entry.mark.id } ?: marks.firstOrNull {
                            entry.mark.type != ReaderMarkType.NOTE &&
                                it.type == entry.mark.type &&
                                it.cfiRange == entry.mark.cfiRange &&
                                it.revisionId == entry.mark.revisionId
                        }
                    } catch (e: ServerException.Api) {
                        if (e.code == "UNDO_UNAVAILABLE" || e.code == "UNDO_CONFLICT") {
                            val marks = loadMarks(bookId)
                            savedMark = marks.firstOrNull { it.id == entry.mark.id } ?: throw e
                        } else {
                            throw e
                        }
                    }
                }
                is ReadingSyncChange.Progress -> return false
            }
            if (!canReplay()) return true
            updateBookState(account, bookId) { cur ->
                val submitted = cur.operations.firstOrNull { it.id == op.id } ?: return@updateBookState cur
                var marks = cur.snapshotMarks
                val nextOps = cur.operations.toMutableList()
                val nextDeletions = cur.annotationDeletions.filterValues {
                    (it.receipt.expiresAtMs ?: Long.MAX_VALUE) > now
                }.toMutableMap()

                if (savedMark != null) {
                    val isCreate = op.change is ReadingSyncChange.CreateAnnotation
                    val localId = if (isCreate && op.mark?.id != savedMark.id) {
                        op.mark?.id
                    } else {
                        marks.firstOrNull { it.id == savedMark.id }?.clientId ?: op.mark?.clientId
                    }
                    val associated = (submitted.uploaded ?: submitted.mark?.images).orEmpty().associateBy { it.id }
                    val received = savedMark.images?.map { it.copy(localId = associated[it.id]?.localId) }
                    val replacements = received.orEmpty().filter { it.localId != null }.associateBy { it.localId }
                    for (i in nextOps.indices) {
                        val other = nextOps[i]
                        val editChange = other.change as? ReadingSyncChange.EditAnnotation ?: continue
                        if (editChange.mark.id == op.mark?.id) {
                            nextOps[i] = other.copy(
                                change = ReadingSyncChange.EditAnnotation(
                                    editChange.mark.copy(images = editChange.mark.images?.map { replacements[it.id] ?: it }),
                                ),
                            )
                        }
                    }
                    marks = AnnotationMutations.putMark(marks, savedMark.copy(clientId = localId, images = received), now)
                    if (isCreate && op.mark != null && op.mark!!.id != savedMark.id) {
                        val tempId = op.mark!!.id
                        for (i in nextOps.indices) {
                            val other = nextOps[i]
                            when (val otherChange = other.change) {
                                is ReadingSyncChange.EditAnnotation -> if (otherChange.mark.id == tempId) {
                                    nextOps[i] = other.copy(
                                        change = ReadingSyncChange.EditAnnotation(
                                            otherChange.mark.copy(id = savedMark.id, clientId = tempId),
                                        ),
                                    )
                                }
                                is ReadingSyncChange.DeleteAnnotation -> if (otherChange.targetId == tempId) {
                                    nextOps[i] = other.copy(
                                        change = ReadingSyncChange.DeleteAnnotation(savedMark.id),
                                        deletedMark = other.deletedMark?.copy(id = savedMark.id),
                                    )
                                }
                                else -> Unit
                            }
                        }
                    }
                }

                var keepFailedDelete = false
                if (deletedId != null) {
                    val original = marks.firstOrNull { it.id == deletedId } ?: submitted.deletedMark
                    if (original != null && deleteReceipt != null && submitted.deletedMark != null) {
                        val record = AnnotationDeletionRecord(original, deleteReceipt, op.revisionId)
                        if (submitted.undoRequested) {
                            nextOps.add(
                                0,
                                ReadingSyncOperation(
                                    id = UUID.randomUUID().toString(),
                                    revisionId = op.revisionId,
                                    change = ReadingSyncChange.RestoreAnnotation(record),
                                    recordedAtMs = now,
                                ),
                            )
                        } else {
                            nextDeletions[op.id] = record
                        }
                    } else if (submitted.undoRequested) {
                        keepFailedDelete = true
                        val idx = nextOps.indexOfFirst { it.id == op.id }
                        if (idx >= 0) nextOps[idx] = nextOps[idx].copy(failureKind = ReadingSyncFailureKind.REJECTED)
                    }
                    marks = marks.filterNot { it.id == deletedId }
                }

                if (!keepFailedDelete) {
                    nextOps.removeAll { it.id == op.id && it.failureKind != ReadingSyncFailureKind.REJECTED }
                }
                cur.copy(
                    snapshotMarks = marks,
                    operations = nextOps,
                    annotationDeletions = nextDeletions,
                )
            }
            return false
        } catch (e: ServerException) {
            if (e.isUnauthorized) throw e
            if (!canReplay()) return true
            // An explicit missing-file response rejects the association before commit.
            // Transport errors must keep the original receipt payload intact.
            val missingFile = e is ServerException.Api && e.code == "CONTENT_FILE_NOT_FOUND"
            if (missingFile) {
                var retryUpload = false
                updateBookState(account, bookId) { cur ->
                    cur.copy(operations = cur.operations.map { pending ->
                        if (pending.id == op.id && pending.uploaded != null && !pending.replacedDraft) {
                            retryUpload = true
                            pending.copy(uploaded = null, draftId = null, replacedDraft = true)
                        } else pending
                    })
                }
                if (retryUpload) return false
            }
            val annotationNotFound = e is ServerException.Api && ReadingSyncFailurePolicy.current.isDeleteAlreadyApplied(e)
            val failure = if (annotationNotFound || missingFile) ReadingSyncFailureKind.REJECTED else classifySyncFailure(e)
            val missingId = if (annotationNotFound && op.change is ReadingSyncChange.EditAnnotation) {
                try {
                    op.mark?.id?.takeIf { id -> loadMarks(bookId).none { it.id == id } }
                } catch (readError: ServerException) {
                    if (readError.isUnauthorized) throw readError
                    null
                }
            } else null
            if (!canReplay()) return true
            when (failure) {
                ReadingSyncFailureKind.TRANSIENT -> {
                    updateBookState(account, bookId) { cur ->
                        cur.copy(
                            operations = cur.operations.map {
                                if (it.id == op.id) it.copy(failureKind = ReadingSyncFailureKind.TRANSIENT) else it
                            },
                        )
                    }
                    return true
                }
                ReadingSyncFailureKind.PERMISSION -> {
                    removeDownload(account, bookId)
                    markPendingFailed(account, bookId, null, ReadingSyncFailureKind.PERMISSION)
                    return true
                }
                ReadingSyncFailureKind.REVISION_CHANGED -> {
                    markPendingFailed(account, bookId, op.revisionId, ReadingSyncFailureKind.REVISION_CHANGED)
                    return true
                }
                else -> {
                    updateBookState(account, bookId) { cur ->
                        val tempId = (op.change as? ReadingSyncChange.CreateAnnotation)?.mark?.id
                        cur.copy(
                            snapshotMarks = if (missingId != null) cur.snapshotMarks.filterNot { it.id == missingId } else cur.snapshotMarks,
                            operations = cur.operations.map { other ->
                                val matchesDependent = tempId != null &&
                                    (other.failureKind == null || other.failureKind == ReadingSyncFailureKind.TRANSIENT) &&
                                    when (val otherChange = other.change) {
                                        is ReadingSyncChange.EditAnnotation -> otherChange.mark.id == tempId
                                        is ReadingSyncChange.DeleteAnnotation -> otherChange.targetId == tempId
                                        else -> false
                                    }
                                if (other.id == op.id || matchesDependent) {
                                    other.copy(failureKind = failure)
                                } else {
                                    other
                                }
                            },
                        )
                    }
                    return false
                }
            }
        }
    }

    /**
     * Foreground / reconnect metadata revalidation for an open server book.
     * Returns newer server progress if available, or throws on 401/403/404 or revision change.
     */
    suspend fun revalidateOpenBook(
        server: BookDockServer,
        account: ServerAccount,
        bookId: String,
        openRevisionId: String,
    ): ReadingProgress? = withContext(Dispatchers.IO) {
        val remoteProgress = try {
            val resp = server.readerOpen(bookId = bookId, cachedRevisionId = openRevisionId, metadataOnly = true)
            val latestRev = if (resp != null) resp.book.revisionId else server.bookDetail(bookId, background = true).revisionId
            if (latestRev != null && latestRev != openRevisionId) {
                server.invalidateWarmedOpening(bookId)
                updateBookState(account, bookId) { it.copy(observedRevision = latestRev) }
                throw ServerException.Api(409, "READER_REVISION_CHANGED", "Book has a newer revision")
            }
            if (resp == null) server.getProgress(bookId, background = true) else resp.progress
        } catch (e: ServerException) {
            if (e.isUnauthorized) {
                clearSharedGrant(account, bookId)
                throw e
            }
            if (e.isPermissionOrMissing) {
                server.invalidateWarmedOpening(bookId)
                clearSharedGrant(account, bookId)
                removeDownload(account, bookId)
                throw e
            }
            throw e
        }

        if (remoteProgress != null) {
            val ownTs = acknowledgedProgressVersion(account, bookId, openRevisionId)
            if (ownTs != null && remoteProgress.updatedAtMs == ownTs) {
                return@withContext null
            }
            updateBookState(account, bookId) { cur ->
                cur.copy(snapshotProgress = mergeServerProgress(cur.snapshotProgress, remoteProgress))
            }
        }
        remoteProgress
    }

    private suspend fun loadOpeningProgress(server: BookDockServer, bookId: String): ReadingProgress? =
        try {
            server.getProgress(bookId)
        } catch (e: ServerException) {
            if (e.isUnauthorized || e.isPermissionOrMissing) throw e
            null
        }

    private suspend fun openViaDownloadFallback(
        server: BookDockServer,
        account: ServerAccount,
        book: ServerBook,
        revisionId: String,
        progress: ReadingProgress?,
        state: ServerBookReadingState,
        replacementsJson: String? = null,
    ): OpenedServerPublication {
        val dlFile = matchingDownloadFile(account, state, revisionId)
        if (dlFile != null) {
            return OpenedServerPublication.LocalFile(
                book = book,
                revisionId = revisionId,
                progress = progress,
                offlineMode = false,
                file = dlFile,
                replacementsJson = replacementsJson,
            )
        }
        val file = temporaryReadingFiles.download { destination ->
            server.downloadBookFile(book.id, revisionId, destination)
        }
        return OpenedServerPublication.LocalFile(
            book = book,
            revisionId = revisionId,
            progress = progress,
            offlineMode = false,
            file = file,
            temporary = true,
            replacementsJson = replacementsJson,
        )
    }

    fun releaseTemporaryPublication(file: File) = temporaryReadingFiles.release(file)

    private fun matchingLocalRevision(
        account: ServerAccount,
        state: ServerBookReadingState,
        expectedRev: String?,
    ): String? {
        val rev = expectedRev ?: state.observedRevision ?: return null
        if (matchingDownloadFile(account, state, rev) != null) return rev
        if (readCachedManifest(account, state.bookId, rev) != null) return rev
        return null
    }

    private fun matchingDownloadFile(
        account: ServerAccount,
        state: ServerBookReadingState,
        revisionId: String,
    ): File? {
        val dl = state.download ?: return null
        if (dl.revisionId != revisionId) return null
        val file = File(accountReadingDir(account), dl.fileName)
        return file.takeIf { it.exists() && it.length() > 0L }
    }

    private suspend fun recordOpeningProgress(
        account: ServerAccount,
        bookId: String,
        revisionId: String,
        remoteProgress: ReadingProgress?,
    ): ReadingProgress? {
        var result: ReadingProgress? = null
        updateBookState(account, bookId) { cur ->
            val merged = mergeServerProgress(cur.snapshotProgress, remoteProgress)
            val next = cur.copy(observedRevision = revisionId, snapshotProgress = merged)
            result = effectiveLocalProgress(next, revisionId)
            next
        }
        return result
    }

    private fun effectiveLocalProgress(state: ServerBookReadingState, revisionId: String): ReadingProgress? {
        val latestPending = state.operations.lastOrNull {
            it.change is ReadingSyncChange.Progress &&
                it.revisionId == revisionId &&
                (it.failureKind == null || it.failureKind == ReadingSyncFailureKind.TRANSIENT)
        }
        val progress = latestPending?.progress
        if (progress != null) {
            return ReadingProgress(
                cfi = progress.cfi,
                contentCfi = progress.contentCfi ?: progress.cfi,
                fraction = progress.fraction,
                percent = progress.fraction?.times(100.0),
                chapter = progress.chapter,
                chapterHref = progress.chapterHref,
                updatedAtMs = progress.expectedUpdatedAtMs,
                revisionId = revisionId,
            )
        }
        val snapshot = state.snapshotProgress ?: return null
        return if (snapshot.revisionId == null || snapshot.revisionId == revisionId) snapshot
        else snapshot.copy(locationAvailable = false)
    }

    private fun mergeServerProgress(current: ReadingProgress?, incoming: ReadingProgress?): ReadingProgress? {
        if (incoming == null) return current
        if (current == null) return incoming
        val curTs = current.updatedAtMs ?: 0L
        val incTs = incoming.updatedAtMs ?: 0L
        return if (incTs >= curTs) incoming else current
    }

    private fun recordSharedGrant(account: ServerAccount, bookId: String, revisionId: String) {
        sharedGrants["${account.scopeKey}:$bookId:$revisionId"] = System.nanoTime() / 1_000_000L
    }

    private fun clearSharedGrant(account: ServerAccount, bookId: String) {
        val prefix = "${account.scopeKey}:$bookId:"
        sharedGrants.keys.removeAll { it.startsWith(prefix) }
    }

    private fun hasFreshSharedGrant(account: ServerAccount, bookId: String, revisionId: String): Boolean {
        val ts = sharedGrants["${account.scopeKey}:$bookId:$revisionId"] ?: return false
        return (System.nanoTime() / 1_000_000L) - ts < SHARED_GRANT_TTL_MS
    }

    private suspend fun markPendingFailed(
        account: ServerAccount,
        bookId: String,
        onlyRevision: String?,
        kind: ReadingSyncFailureKind,
    ) {
        updateBookState(account, bookId) { cur ->
            cur.copy(
                operations = cur.operations.map { op ->
                    if ((onlyRevision == null || op.revisionId == onlyRevision) &&
                        (op.failureKind == null || op.failureKind == ReadingSyncFailureKind.TRANSIENT)
                    ) {
                        op.copy(failureKind = kind)
                    } else {
                        op
                    }
                },
            )
        }
    }

    private suspend fun markRevisionMismatched(
        account: ServerAccount,
        bookId: String,
        currentRev: String,
    ) {
        updateBookState(account, bookId) { cur ->
            cur.copy(
                observedRevision = currentRev,
                operations = cur.operations.map { op ->
                    if (op.revisionId != currentRev && (op.failureKind == null || op.failureKind == ReadingSyncFailureKind.TRANSIENT)) {
                        op.copy(failureKind = ReadingSyncFailureKind.REVISION_CHANGED)
                    } else {
                        op
                    }
                },
            )
        }
    }

    // --- Auto-Cache helpers (mirrors iOS ReaderContentCache.swift) ---

    private fun autoCacheScopeDir(account: ServerAccount): File =
        File(autoCacheRoot, account.scopeKey)

    private fun autoCacheBookRootDir(account: ServerAccount, bookId: String): File =
        File(autoCacheScopeDir(account), sha256Hex(bookId).take(16))

    private fun autoCacheBookDir(account: ServerAccount, bookId: String, revisionId: String): File =
        File(autoCacheBookRootDir(account, bookId), sha256Hex(revisionId).take(12))

    private fun cacheGeneration(account: ServerAccount, bookId: String): Long = synchronized(autoCacheLock) {
        cacheGenerations[autoCacheBookRootDir(account, bookId)] ?: 0L
    }

    private fun clearAutoCacheForBook(account: ServerAccount, bookId: String) {
        clearEntryMemoryForBook(account, bookId)
        synchronized(autoCacheLock) {
            removeCachedDirectory(autoCacheBookRootDir(account, bookId))
        }
    }

    private fun removeCachedDirectory(directory: File) {
        cacheGenerations[directory] = (cacheGenerations[directory] ?: 0L) + 1
        directory.deleteRecursively()
        val bookId = directory.name
        val scopeKey = directory.parentFile?.name
        if (scopeKey != null) {
            val prefix = "$scopeKey:$bookId:"
            synchronized(entryMemoryCache) {
                val iter = entryMemoryCache.entries.iterator()
                while (iter.hasNext()) {
                    val entry = iter.next()
                    if (entry.key.startsWith(prefix)) {
                        entryMemoryBytes -= entry.value.bytes.size
                        iter.remove()
                    }
                }
            }
        }
    }

    private fun readCachedManifest(account: ServerAccount, bookId: String, revisionId: String): String? = synchronized(autoCacheLock) {
        val file = File(autoCacheBookDir(account, bookId, revisionId), "manifest.json")
        return if (file.exists()) file.readText(Charsets.UTF_8) else null
    }

    private fun hasAnyCachedEntry(account: ServerAccount, bookId: String, revisionId: String): Boolean {
        val dir = autoCacheBookDir(account, bookId, revisionId)
        return dir.listFiles()?.any { it.name.endsWith(".entry") || it.name.endsWith(".media") } == true
    }

    /**
     * Returns an existing account/book/revision-scoped cached media file managed by
     * [RemoteReadingStore]'s unified auto-cache and Storage Management, or null on miss.
     */
    fun cachedMediaFile(
        account: ServerAccount,
        bookId: String,
        revisionId: String,
        path: String,
    ): File? = synchronized(autoCacheLock) {
        val bookRoot = autoCacheBookRootDir(account, bookId)
        val file = File(autoCacheBookDir(account, bookId, revisionId), "${sha256Hex(path).take(24)}.media")
        if (file.exists() && file.length() > 0L) {
            val now = System.currentTimeMillis()
            file.setLastModified(now)
            bookRoot.setLastModified(now)
            file
        } else {
            null
        }
    }

    /**
     * Commits a downloaded media file into the book's unified auto-cache directory under
     * [ensureCacheSpace] budget control so Storage Management accounts for and clears it.
     */
    fun storeCachedMediaFile(
        account: ServerAccount,
        bookId: String,
        revisionId: String,
        path: String,
        tempFile: File,
    ): File? = synchronized(autoCacheLock) {
        if (!tempFile.exists() || tempFile.length() <= 0L) {
            tempFile.delete()
            return null
        }
        val size = tempFile.length()
        if (!ensureCacheSpace(account, bookId, size)) {
            tempFile.delete()
            return null
        }
        val bookRoot = autoCacheBookRootDir(account, bookId)
        val dir = autoCacheBookDir(account, bookId, revisionId).apply { mkdirs() }
        val target = File(dir, "${sha256Hex(path).take(24)}.media")
        if (!tempFile.renameTo(target)) {
            tempFile.copyTo(target, overwrite = true)
            tempFile.delete()
        }
        val now = System.currentTimeMillis()
        target.setLastModified(now)
        bookRoot.setLastModified(now)
        target
    }

    private fun writeCachedManifest(
        account: ServerAccount,
        bookId: String,
        revisionId: String,
        manifestJson: String,
        isPinnedDownload: Boolean,
        generation: Long,
    ): Unit = synchronized(autoCacheLock) {
        if (isPinnedDownload || generation != cacheGeneration(account, bookId)) return
        val bytes = manifestJson.toByteArray(Charsets.UTF_8)
        val bookRoot = autoCacheBookRootDir(account, bookId)
        val revDirName = sha256Hex(revisionId).take(12)
        // Drop stale revision caches for the same book before writing the new revision manifest.
        bookRoot.listFiles()?.forEach { child ->
            if (child.name != revDirName) child.deleteRecursively()
        }
        val dir = File(bookRoot, revDirName)
        if (!ensureCacheSpace(account, bookId, bytes.size.toLong())) return
        dir.mkdirs()
        writeAtomically(File(dir, "manifest.json"), bytes)
        bookRoot.setLastModified(System.currentTimeMillis())
    }

    private fun readCachedEntry(
        account: ServerAccount,
        bookId: String,
        revisionId: String,
        path: String,
    ): PublicationEntryBytes? {
        val memKey = entryMemoryKey(account, bookId, revisionId, path)
        getCachedEntryMemory(memKey)?.let { return it }
        return synchronized(autoCacheLock) {
            val bookRoot = autoCacheBookRootDir(account, bookId)
            val file = File(autoCacheBookDir(account, bookId, revisionId), "${sha256Hex(path).take(24)}.entry")
            if (!file.exists()) return@synchronized null
            val all = file.readBytes()
            val nl = all.indexOf('\n'.code.toByte())
            if (nl <= 0 || nl >= 256) return@synchronized null
            val mime = String(all, 0, nl, Charsets.UTF_8)
            val body = all.copyOfRange(nl + 1, all.size)
            bookRoot.setLastModified(System.currentTimeMillis())
            PublicationEntryBytes(mime = mime, bytes = body).also { putCachedEntryMemory(memKey, it) }
        }
    }

    private fun writeCachedEntry(
        account: ServerAccount,
        bookId: String,
        revisionId: String,
        path: String,
        mime: String,
        bytes: ByteArray,
        isPinnedDownload: Boolean,
        generation: Long,
    ): Unit = synchronized(autoCacheLock) {
        if (isPinnedDownload || bytes.size > MAX_AUTO_CACHE_ENTRY_BYTES ||
            generation != cacheGeneration(account, bookId)
        ) return
        val bookRoot = autoCacheBookRootDir(account, bookId)
        val dir = autoCacheBookDir(account, bookId, revisionId)
        // A late entry cannot recreate an evicted or revoked revision.
        if (!File(dir, "manifest.json").isFile) return
        val header = "$mime\n".toByteArray(Charsets.UTF_8)
        if (!ensureCacheSpace(account, bookId, bytes.size.toLong() + header.size)) return
        val file = File(dir, "${sha256Hex(path).take(24)}.entry")
        val combined = ByteArray(header.size + bytes.size)
        System.arraycopy(header, 0, combined, 0, header.size)
        System.arraycopy(bytes, 0, combined, header.size, bytes.size)
        writeAtomically(file, combined)
        putCachedEntryMemory("${account.scopeKey}:${sha256Hex(bookId).take(16)}:$revisionId:$generation:$path", PublicationEntryBytes(mime, bytes))
        bookRoot.setLastModified(System.currentTimeMillis())
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: return
        parent.mkdirs()
        val tmp = File(parent, "${target.name}.tmp")
        try {
            tmp.writeBytes(bytes)
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            // A cache write failure must not break reading a validated network response.
        } finally {
            tmp.delete()
        }
    }

    internal fun ensureCacheSpace(account: ServerAccount, bookId: String, neededBytes: Long): Boolean =
        synchronized(autoCacheLock) {
            try {
                if (availableCacheBytes() >= MIN_FREE_SPACE_BYTES + neededBytes) return true

                // Match iOS: reclaim at most one sibling and leave this write to a future fetch.
                val active = autoCacheBookRootDir(account, bookId)
                autoCacheScopeDir(account).listFiles()
                    ?.filter { it != active && it.isDirectory }
                    ?.minByOrNull { it.lastModified() }
                    ?.let(::removeCachedDirectory)
                false
            } catch (_: Exception) {
                false
            }
        }

    // --- State file persistence ---

    private fun accountReadingDir(account: ServerAccount): File =
        File(readingRoot, account.scopeKey)

    private fun stateFile(account: ServerAccount, bookId: String): File =
        File(accountReadingDir(account), "${sha256Hex(bookId).take(24)}.state.json")

    private fun readBookStateSync(account: ServerAccount, bookId: String): ServerBookReadingState? =
        parseStateFile(stateFile(account, bookId))

    private suspend fun updateBookState(
        account: ServerAccount,
        bookId: String,
        transform: (ServerBookReadingState) -> ServerBookReadingState,
    ) = stateMutex.withLock {
        val target = stateFile(account, bookId)
        val current = parseStateFile(target) ?: run {
            if (target.exists()) throw java.io.IOException("Unreadable reading state")
            ServerBookReadingState(bookId)
        }
        val updated = transform(current)
        if (updated == current) return@withLock
        val dir = accountReadingDir(account).apply { mkdirs() }
        val tmp = File(dir, "${target.name}.tmp")
        try {
            tmp.writeText(encodeState(updated), Charsets.UTF_8)
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            val prevAnnotationOps = current.operations.filter { it.isAnnotation }
            val nextAnnotationOps = updated.operations.filter { it.isAnnotation }
            if (nextAnnotationOps != prevAnnotationOps) {
                // Release only staged files that lost their last reference after the atomic state write.
                fun staged(ops: List<ReadingSyncOperation>) = ops.flatMap { operation ->
                    operation.mark?.images.orEmpty().filter { it.url == null }.map { it.id }
                }.toSet()
                val directory = imageDirectory("reader.server.${account.scopeKey}.$bookId")
                for (id in staged(prevAnnotationOps) - staged(nextAnnotationOps)) {
                    runCatching { File(directory, UUID.fromString(id).toString()).delete() }
                }
            }
            if (updated.snapshotMarks != current.snapshotMarks || updated.marksConfirmed != current.marksConfirmed ||
                nextAnnotationOps != prevAnnotationOps
            ) {
                _annotationChanges.value++
            }
        } finally {
            tmp.delete()
        }
    }

    companion object {
        private const val MIN_FREE_SPACE_BYTES = 64L * 1024L * 1024L
        private const val MAX_AUTO_CACHE_ENTRY_BYTES = 4 * 1024 * 1024
        private const val MAX_ENTRY_MEMORY_BYTES = 32L * 1024L * 1024L
        private const val MAX_ENTRY_MEMORY_ITEMS = 256
        private const val SHARED_GRANT_TTL_MS = 5L * 60L * 1000L

        /**
         * Classifies sync failures using the bundled `reading-sync-failures.json` policy.
         */
        fun classifySyncFailure(error: ServerException): ReadingSyncFailureKind =
            ReadingSyncFailurePolicy.current.classify(error)

        private fun encodeState(state: ServerBookReadingState): String =
            BookdockJson.encodeToString(ServerBookReadingState.serializer(), state)

        private fun parseStateFile(file: File): ServerBookReadingState? {
            if (!file.exists()) return null
            return try {
                BookdockJson.decodeFromString(
                    ServerBookReadingState.serializer(),
                    file.readText(Charsets.UTF_8),
                )
            } catch (_: Exception) {
                null
            }
        }

        internal fun projectMarks(state: ServerBookReadingState, revisionId: String): List<ReaderMark> {
            var marks = state.snapshotMarks
            for (op in state.operations) {
                if (op.revisionId != revisionId) continue
                if (op.failureKind != null && op.failureKind != ReadingSyncFailureKind.TRANSIENT) continue
                when (val change = op.change) {
                    is ReadingSyncChange.CreateAnnotation -> marks = AnnotationMutations.putMark(marks, change.mark)
                    is ReadingSyncChange.EditAnnotation -> marks = AnnotationMutations.putMark(marks, change.mark)
                    is ReadingSyncChange.DeleteAnnotation -> marks = marks.filterNot { it.id == change.targetId }
                    is ReadingSyncChange.RestoreAnnotation, is ReadingSyncChange.Progress -> Unit
                }
            }
            return marks
        }

        private fun preserveClientIds(previous: List<ReaderMark>, fetched: List<ReaderMark>): List<ReaderMark> {
            val aliases = previous.associateBy { it.id }
            return fetched.map { mark ->
                val old = aliases[mark.id]
                mark.copy(clientId = old?.clientId, images = mark.images?.map { image ->
                    image.copy(localId = old?.images?.find { it.id == image.id }?.localId)
                })
            }
        }

        internal fun computeLocalCatalogProgress(state: ServerBookReadingState): LocalCatalogProgress? {
            val pending = state.operations.lastOrNull {
                it.change is ReadingSyncChange.Progress &&
                    (state.observedRevision == null || it.revisionId == state.observedRevision) &&
                    (it.failureKind == null || it.failureKind == ReadingSyncFailureKind.TRANSIENT)
            }
            val pendingProgress = pending?.progress
            val revision = state.observedRevision ?: pending?.revisionId ?: state.snapshotProgress?.revisionId
            val snapshot = state.snapshotProgress?.takeIf { it.revisionId == null || it.revisionId == revision }
            val snapshotTime = snapshot?.updatedAtMs
            val pendingPercent = pendingProgress?.fraction?.times(100.0)?.coerceIn(0.0, 100.0)
            if (pending != null && pendingProgress != null && pendingPercent != null &&
                (snapshotTime == null || pendingProgress.expectedUpdatedAtMs == snapshotTime)
            ) {
                return LocalCatalogProgress(pendingPercent, maxOf(pending.recordedAtMs, snapshotTime ?: 0L), revision)
            }
            val snapshotPercent = (snapshot?.percent ?: snapshot?.fraction?.times(100.0))?.coerceIn(0.0, 100.0)
            return snapshotPercent?.let { LocalCatalogProgress(it, snapshotTime ?: 0L, revision) }
        }
    }
}
