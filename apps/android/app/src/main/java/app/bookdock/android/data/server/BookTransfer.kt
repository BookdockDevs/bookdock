package app.bookdock.android.data.server

import app.bookdock.android.data.device.DeviceCatalogMembership
import app.bookdock.android.data.device.DeviceCatalogStore
import app.bookdock.android.data.device.DeviceVaultDatabase
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.DeviceBookMetadata
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReaderReadStatus
import app.bookdock.android.model.ReadingCompletion
import app.bookdock.android.model.ReadingProgress
import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerBook
import app.bookdock.android.model.sha256Hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

sealed class TransferException(message: String) : IOException(message) {
    class Busy : TransferException("transfer_busy")
    class AutomaticReadingPending : TransferException("automatic_reading_pending")
    class TooManyIdeaImages : TransferException("too_many_idea_images")
    class PayloadTooLarge : TransferException("transfer_payload_too_large")
    class MissingFile(detail: String) : TransferException(detail)
    class InvalidData(detail: String) : TransferException(detail)
}

data class TransferResult(
    val serverBook: ServerBook,
    val removedDeviceCopy: Boolean,
)

interface TransferSource {
    fun getBook(bookId: String, includeTrashed: Boolean): DeviceBook?
    fun sourceFile(book: DeviceBook): File
    fun coverFile(book: DeviceBook): File
    fun txtFactsFile(book: DeviceBook): File
    fun imageFile(bookId: String, imageId: String): File
    fun getProgress(bookId: String, revisionId: String): ReadingProgress?
    fun listMarks(bookId: String): List<ReaderMark>
    fun listReadingSessions(bookId: String): List<ReadingSession>
    fun listReadingCompletions(bookId: String): List<ReadingCompletion>
    fun getBookReview(bookId: String): app.bookdock.android.model.DeviceBookReview? = null
    fun hasPendingAutomaticDraft(bookId: String): Boolean
    fun loadMembership(bookId: String): DeviceCatalogMembership?
    fun loadDeviceRules(): app.bookdock.android.data.device.DeviceRules = app.bookdock.android.data.device.DeviceRules()
    fun purgeAfterMigration(bookId: String)
    fun purgeDuplicate(bookId: String)
}

class DeviceVaultTransferSource(
    private val vault: DeviceVaultDatabase,
    private val deviceCatalog: DeviceCatalogStore,
    private val hasPendingDraft: (String) -> Boolean = { false },
    private val rulesProvider: () -> app.bookdock.android.data.device.DeviceRules = { app.bookdock.android.data.device.DeviceRules() },
) : TransferSource {
    override fun getBook(bookId: String, includeTrashed: Boolean): DeviceBook? =
        vault.getBook(bookId, includeTrashed = includeTrashed)

    override fun sourceFile(book: DeviceBook): File =
        if (book.format.equals("txt", ignoreCase = true)) {
            vault.originalTxtFile(book.id)
        } else {
            vault.epubFile(book.id)
        }

    override fun coverFile(book: DeviceBook): File = vault.coverFile(book.id)

    override fun txtFactsFile(book: DeviceBook): File = vault.txtFactsFile(book)

    override fun imageFile(bookId: String, imageId: String): File =
        File(vault.imageDirectory(bookId), UUID.fromString(imageId).toString())

    override fun getProgress(bookId: String, revisionId: String): ReadingProgress? =
        vault.getProgress(bookId, revisionId)

    override fun listMarks(bookId: String): List<ReaderMark> = vault.listMarks(bookId)

    override fun listReadingSessions(bookId: String): List<ReadingSession> = vault.listReadingSessions(bookId)

    override fun listReadingCompletions(bookId: String): List<ReadingCompletion> = vault.listReadingCompletions(bookId)

    override fun getBookReview(bookId: String): app.bookdock.android.model.DeviceBookReview? = vault.getBookReview(bookId)

    override fun hasPendingAutomaticDraft(bookId: String): Boolean = hasPendingDraft(bookId)

    override fun loadMembership(bookId: String): DeviceCatalogMembership? =
        deviceCatalog.load().membership[bookId]

    override fun loadDeviceRules(): app.bookdock.android.data.device.DeviceRules = rulesProvider()

    override fun purgeAfterMigration(bookId: String) = purge(bookId, clearReadingData = true)

    override fun purgeDuplicate(bookId: String) = purge(bookId, clearReadingData = false)

    private fun purge(bookId: String, clearReadingData: Boolean) {
        // A marker can finish file cleanup only after SQLite has committed the removal.
        val marker = File(vault.booksRootDir, ".purge-$bookId")
        marker.writeText(if (clearReadingData) "all" else "publication")
        vault.deleteBook(bookId, clearReadingData)
        deviceCatalog.removeMembership(bookId)
        marker.delete()
    }

    fun recoverCleanup() {
        vault.booksRootDir.listFiles().orEmpty().filter { it.name.startsWith(".purge-") }.forEach { marker ->
            val id = marker.name.removePrefix(".purge-")
            if (runCatching { UUID.fromString(id).toString() }.getOrNull() != id) return@forEach
            val mode = marker.readText()
            if (mode != "all" && mode != "publication") return@forEach
            if (vault.finishCommittedRemoval(id, clearReadingData = mode == "all")) {
                deviceCatalog.removeMembership(id)
            }
            marker.delete()
        }
    }
}

/**
 * Atomic, idempotent device-to-server book migration engine mirroring iOS `BookTransfer.swift`.
 *
 * Durability and safety guarantees:
 * - Persists a journal `(requestId, digest, preserveDeviceCopy, serverBook)` per `(instance, account, deviceBookId)`
 *   atomically BEFORE sending `POST /api/v1/books/import-from-local`.
 * - Reuses the same `requestId` across retries after uncertain network/5xx outcomes.
 * - Persists the confirmed `serverBook` receipt immediately upon HTTP 201 before any local deletion.
 * - Never deletes the local copy if the book, cover, progress, marks, or membership changed compared
 *   to the journal digest, if `removeDeviceCopy` is false, if cancelled, or if the active account switched.
 * - If account switches or coroutine cancels right after server confirmation, saves `serverBook` with
 *   `preserveDeviceCopy = true` in the ORIGINAL account's journal so switching back neither re-uploads
 *   nor unexpectedly removes the device copy.
 */
class BookTransfer(
    private val directory: File,
    private val source: TransferSource,
) {
    private data class JournalEntry(
        val requestId: String,
        val digest: String,
        val preserveDeviceCopy: Boolean = false,
        val serverBookJson: JSONObject? = null,
    )

    private val activeLock = Any()
    private val active = mutableSetOf<String>()

    fun isActive(bookId: String): Boolean = synchronized(activeLock) { bookId in active }

    suspend fun migrate(
        bookId: String,
        server: BookDockServer,
        account: ServerAccount,
        removeDeviceCopy: Boolean = true,
        uploadMaxBytes: Long? = null,
        canPurge: () -> Boolean = { true },
        onProgress: ((UploadTransferProgress) -> Unit)? = null,
    ): TransferResult = withContext(Dispatchers.IO) {
        if (server.account != account) {
            throw ServerException.Api(401, "UNAUTHORIZED", null)
        }
        synchronized(activeLock) {
            if (!active.add(bookId)) throw TransferException.Busy()
        }
        try {
            performMigrate(
                bookId = bookId,
                server = server,
                account = account,
                removeDeviceCopy = removeDeviceCopy,
                uploadMaxBytes = uploadMaxBytes,
                canPurge = canPurge,
                onProgress = onProgress,
            )
        } finally {
            synchronized(activeLock) { active.remove(bookId) }
        }
    }

    private suspend fun performMigrate(
        bookId: String,
        server: BookDockServer,
        account: ServerAccount,
        removeDeviceCopy: Boolean,
        uploadMaxBytes: Long?,
        canPurge: () -> Boolean,
        onProgress: ((UploadTransferProgress) -> Unit)?,
    ): TransferResult {
        onProgress?.invoke(UploadTransferProgress.Preparing)
        val journalFile = journalFile(account, bookId)
        val previous = readJournal(journalFile)

        // Short-circuit: prior attempt already confirmed by server and marked to preserve device copy.
        val priorConfirmed = previous?.serverBookJson?.let { runCatching { BookDockServer.parseServerBook(it) }.getOrNull() }
        if (priorConfirmed != null && previous.preserveDeviceCopy) {
            deleteJournal(journalFile)
            return TransferResult(serverBook = priorConfirmed, removedDeviceCopy = false)
        }

        val book = source.getBook(bookId, includeTrashed = priorConfirmed != null)
        if (book == null) {
            if (priorConfirmed != null) {
                deleteJournal(journalFile)
                return TransferResult(serverBook = priorConfirmed, removedDeviceCopy = true)
            }
            throw FileNotFoundException("Device book not found: $bookId")
        }
        if (book.deletedAtMs != null && priorConfirmed == null) {
            throw FileNotFoundException("Device book is in trash: $bookId")
        }

        val format = book.format.lowercase()
        if (format != "epub" && format != "txt") {
            throw TransferException.InvalidData("unsupported_format")
        }

        val sourceFile = source.sourceFile(book)
        if (!sourceFile.isFile || sourceFile.length() <= 0L) {
            if (priorConfirmed != null) {
                // Local source file disappeared after server confirmed; keep journal safe or report preserved.
                deleteJournal(journalFile)
                return TransferResult(serverBook = priorConfirmed, removedDeviceCopy = false)
            }
            throw TransferException.MissingFile("missing_source_file")
        }
        val effectiveMaxBytes = uploadMaxBytes ?: if (format == "txt") MAX_TXT_BYTES else MAX_EPUB_BYTES
        if (priorConfirmed == null && sourceFile.length() > effectiveMaxBytes) {
            throw ServerException.Api(413, "UPLOAD_TOO_LARGE", null)
        }

        val coverFile = source.coverFile(book)
        val hasCover = coverFile.isFile && coverFile.length() > 0L
        if (book.hasCover && !hasCover && priorConfirmed == null) throw TransferException.MissingFile("missing_cover")

        val requestId = previous?.requestId ?: UUID.randomUUID().toString()
        val progress = source.getProgress(bookId, book.contentRevision)
        val marks = source.listMarks(bookId)
        val sessions = source.listReadingSessions(bookId)
        val completions = source.listReadingCompletions(bookId)
        val review = source.getBookReview(bookId)
        val pendingDraft = source.hasPendingAutomaticDraft(bookId)
        val membership = source.loadMembership(bookId)

        if (previous == null && pendingDraft) {
            throw TransferException.AutomaticReadingPending()
        }

        var noteImages: List<ValidatedImage> = emptyList()
        var uploadPayloadString: String? = null
        var digest: String? = null
        var entry: JournalEntry

        if (priorConfirmed != null) {
            // Server already confirmed this transfer; avoid failing recovery on subsequent local edits
            // (such as deleted or excess note images). If current state cannot be hashed/validated,
            // treat the local copy as modified and preserve it.
            val currentDigest = runCatching {
                val payloadJson = buildPayload(
                    book = book,
                    progress = progress,
                    marks = marks,
                    sessions = sessions,
                    completions = completions,
                    review = review,
                    membership = membership,
                    txtFactsFile = if (format == "txt") source.txtFactsFile(book) else null,
                    requestId = requestId,
                    deviceRules = source.loadDeviceRules(),
                    account = account,
                )
                val sHash = sha256File(sourceFile)
                val cHash = if (hasCover) sha256File(coverFile) else null
                snapshotDigest(payloadJson, sHash, cHash, validateNoteImages(bookId, marks))
            }.getOrNull()
            digest = currentDigest
            entry = previous
            if (currentDigest == null || entry.digest != currentDigest || pendingDraft || !removeDeviceCopy) {
                entry = entry.copy(preserveDeviceCopy = true)
            }
        } else {
            noteImages = validateNoteImages(bookId, marks)
            val payloadJson = buildPayload(
                book = book,
                progress = progress,
                marks = marks,
                sessions = sessions,
                completions = completions,
                review = review,
                membership = membership,
                txtFactsFile = if (format == "txt") source.txtFactsFile(book) else null,
                requestId = requestId,
                deviceRules = source.loadDeviceRules(),
                account = account,
            )
            val serializedPayload = payloadJson.toString()
            if (serializedPayload.toByteArray(Charsets.UTF_8).size > MAX_PAYLOAD_BYTES) {
                throw TransferException.PayloadTooLarge()
            }
            uploadPayloadString = serializedPayload
            val sourceHash = sha256File(sourceFile)
            val coverHash = if (hasCover) sha256File(coverFile) else null
            val computedDigest = snapshotDigest(payloadJson, sourceHash, coverHash, noteImages)
            digest = computedDigest

            entry = previous ?: JournalEntry(requestId = requestId, digest = computedDigest)
            if (entry.digest != computedDigest || pendingDraft || !removeDeviceCopy) {
                entry = entry.copy(preserveDeviceCopy = true)
            }

            if (previous == null) {
                val dup = server.checkTransferDuplicate(sourceHash, format)
                if (dup.duplicated) {
                    throw ServerException.Api(409, "BOOK_DUPLICATE", dup.title)
                }
            }
        }

        currentCoroutineContext().ensureActive()
        if (server.account != account) {
            throw ServerException.Api(403, "FORBIDDEN", null)
        }
        writeJournal(journalFile, entry)

        val receiptBook: ServerBook
        if (priorConfirmed != null) {
            receiptBook = priorConfirmed
        } else {
            val parts = mutableListOf<TransferUploadPart>()
            val rawName = book.fileName.ifBlank { "${book.title}.$format" }
            val safeFileName = if (rawName.lowercase().endsWith(".$format")) rawName else "$rawName.$format"
            parts += TransferUploadPart(
                name = "file",
                file = sourceFile,
                mimeType = if (format == "txt") "text/plain" else "application/epub+zip",
                fileName = safeFileName,
            )
            if (hasCover) {
                parts += TransferUploadPart(
                    name = "cover",
                    file = coverFile,
                    mimeType = "image/jpeg",
                    fileName = "cover.jpg",
                )
            }
            for ((imageId, file, mimeType, fileName) in noteImages) {
                parts += TransferUploadPart(
                    name = "image_$imageId",
                    file = file,
                    mimeType = mimeType,
                    fileName = fileName,
                )
            }

            val receipt = try {
                server.importDeviceBook(
                    payloadJson = requireNotNull(uploadPayloadString),
                    files = parts,
                    requestId = requestId,
                    onProgress = onProgress,
                )
            } catch (e: ServerException.Api) {
                if (e.code == "BOOK_DUPLICATE" && entry.serverBookJson == null) {
                    // Server confirmed another copy exists and our requestId was never committed.
                    deleteJournal(journalFile)
                }
                throw e
            }

            receiptBook = receipt.book
            val accountStillMatches = server.account == account
            val coroutineStillActive = currentCoroutineContext().isActive
            entry = entry.copy(
                serverBookJson = receipt.rawBookJson,
                preserveDeviceCopy = entry.preserveDeviceCopy || !accountStillMatches || !coroutineStillActive,
            )
            withContext(NonCancellable) {
                writeJournal(journalFile, entry)
            }
            if (!accountStillMatches) {
                throw ServerException.Api(403, "FORBIDDEN", null)
            }
            if (!coroutineStillActive) {
                throw CancellationException("Transfer cancelled after server confirmation")
            }
        }

        if (receiptBook.deletedAtMs != null || !receiptBook.isOwned || !receiptBook.readable) {
            throw TransferException.InvalidData("invalid_destination")
        }
        if (entry.preserveDeviceCopy || (book.coverRevision > 0 && !book.hasCover &&
                (receiptBook.coverKey != null || receiptBook.coverVersion != null || receiptBook.coverUrl != null))) {
            deleteJournal(journalFile)
            return TransferResult(serverBook = receiptBook, removedDeviceCopy = false)
        }

        val latest = source.getBook(bookId, includeTrashed = true)
        if (latest == null) {
            deleteJournal(journalFile)
            return TransferResult(serverBook = receiptBook, removedDeviceCopy = true)
        }

        val unchanged = try {
            val latestSourceFile = source.sourceFile(latest)
            val latestCoverFile = source.coverFile(latest)
            val latestHasCover = latestCoverFile.isFile && latestCoverFile.length() > 0L
            if (!latestSourceFile.isFile || latestSourceFile.length() <= 0L) {
                false
            } else {
                val latestProgress = source.getProgress(bookId, latest.contentRevision)
                val latestMarks = source.listMarks(bookId)
                val latestSessions = source.listReadingSessions(bookId)
                val latestCompletions = source.listReadingCompletions(bookId)
                val latestReview = source.getBookReview(bookId)
                val latestPendingDraft = source.hasPendingAutomaticDraft(bookId)
                val latestMembership = source.loadMembership(bookId)
                val latestPayload = buildPayload(
                    book = latest,
                    progress = latestProgress,
                    marks = latestMarks,
                    sessions = latestSessions,
                    completions = latestCompletions,
                    review = latestReview,
                    membership = latestMembership,
                    txtFactsFile = if (latest.format.equals("txt", ignoreCase = true)) source.txtFactsFile(latest) else null,
                    requestId = requestId,
                    deviceRules = source.loadDeviceRules(),
                    account = account,
                )
                val latestDigest = snapshotDigest(
                    latestPayload,
                    sha256File(latestSourceFile),
                    if (latestHasCover) sha256File(latestCoverFile) else null,
                    validateNoteImages(bookId, latestMarks),
                )
                !latestPendingDraft && latestDigest == digest && latest == book && latestMembership == membership
            }
        } catch (_: Exception) {
            false
        }

        if (unchanged && priorConfirmed != null) {
            // A receipt survives process death, but the destination may have been deleted or replaced.
            val live = try {
                server.bookDetail(receiptBook.id)
            } catch (error: ServerException.Api) {
                if (error.httpStatus == 404) deleteJournal(journalFile)
                throw error
            }
            if (live.id != receiptBook.id || !live.isOwned || !live.readable || live.deletedAtMs != null ||
                live.revisionId != receiptBook.revisionId
            ) {
                throw TransferException.InvalidData("destination_changed")
            }
        }
        var removed = false
        if (unchanged && server.account == account && currentCoroutineContext().isActive && canPurge() &&
            !source.hasPendingAutomaticDraft(bookId) &&
            source.getBook(bookId, includeTrashed = true) == book && source.loadMembership(bookId) == membership &&
            source.listMarks(bookId) == marks &&
            source.listReadingSessions(bookId) == sessions &&
            source.listReadingCompletions(bookId) == completions &&
            source.getBookReview(bookId) == review &&
            source.getProgress(bookId, book.contentRevision) == progress
        ) {
            source.purgeAfterMigration(bookId)
            removed = true
        }
        deleteJournal(journalFile)
        return TransferResult(serverBook = receiptBook, removedDeviceCopy = removed)
    }

    private data class ValidatedImage(
        val imageId: String,
        val file: File,
        val mimeType: String,
        val fileName: String,
    )

    private fun validateNoteImages(bookId: String, marks: List<ReaderMark>): List<ValidatedImage> {
        val result = mutableListOf<ValidatedImage>()
        val seenIds = mutableSetOf<String>()
        for (mark in marks) {
            if (mark.type != ReaderMarkType.NOTE) continue
            val images = mark.images.orEmpty()
            if (images.size > MAX_IMAGES_PER_NOTE) {
                throw TransferException.TooManyIdeaImages()
            }
            for (img in images) {
                if (result.size >= MAX_IMAGES_TOTAL) {
                    throw TransferException.TooManyIdeaImages()
                }
                if (!seenIds.add(img.id)) continue
                if (img.size <= 0L || img.size > MAX_IMAGE_BYTES) {
                    throw TransferException.InvalidData("invalid_image_size")
                }
                val file = try {
                    source.imageFile(bookId, img.id)
                } catch (_: IllegalArgumentException) {
                    throw TransferException.InvalidData("invalid_image_id")
                }
                if (!file.isFile || file.length() != img.size) {
                    throw TransferException.MissingFile("missing_note_image")
                }
                val mime = img.mimeType.takeIf { it.isNotBlank() } ?: "image/webp"
                val name = img.name.ifBlank { "${img.id}.webp" }
                result += ValidatedImage(img.id, file, mime, name)
            }
        }
        return result
    }

    private fun journalFile(account: ServerAccount, bookId: String): File =
        File(directory, "${sha256Hex("${account.instanceUrl}\u0000${account.userId}\u0000$bookId")}.json")

    private fun readJournal(file: File): JournalEntry? {
        if (!file.isFile) return null
        val obj = JSONObject(file.readText(Charsets.UTF_8))
        val requestId = obj.optString("requestId").takeIf { it.isNotBlank() }
            ?: throw TransferException.InvalidData("corrupt_transfer_journal")
        val digest = obj.optString("digest").takeIf { it.isNotBlank() }
            ?: throw TransferException.InvalidData("corrupt_transfer_journal")
        return JournalEntry(
            requestId = requestId,
            digest = digest,
            preserveDeviceCopy = obj.optBoolean("preserveDeviceCopy", false),
            serverBookJson = obj.optJSONObject("serverBook"),
        )
    }

    private fun writeJournal(file: File, entry: JournalEntry) {
        directory.mkdirs()
        val obj = JSONObject().apply {
            put("requestId", entry.requestId)
            put("digest", entry.digest)
            put("preserveDeviceCopy", entry.preserveDeviceCopy)
            if (entry.serverBookJson != null) put("serverBook", entry.serverBookJson)
        }
        val tmp = File(directory, "${file.name}.tmp")
        tmp.writeText(obj.toString(), Charsets.UTF_8)
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    private fun deleteJournal(file: File) {
        runCatching { file.delete() }
    }

    private suspend fun snapshotDigest(
        payload: JSONObject,
        sourceHash: String,
        coverHash: String?,
        images: List<ValidatedImage>,
    ): String {
        val digest = computeDigest(canonicalJson(payload), sourceHash, coverHash)
        if (images.isEmpty()) return digest
        val hashes = images.sortedBy { it.imageId }.map { sha256File(it.file) }
        return sha256Hex(digest + hashes.joinToString(""))
    }

    private suspend fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(512 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val MAX_EPUB_BYTES = 512L * 1024L * 1024L
        const val MAX_TXT_BYTES = 64L * 1024L * 1024L
        const val MAX_PAYLOAD_BYTES = 32 * 1024 * 1024
        const val MAX_IMAGES_PER_NOTE = 9
        const val MAX_IMAGES_TOTAL = 500
        const val MAX_IMAGE_BYTES = 5L * 1024L * 1024L
        const val MAX_NOTES = 20_000
        const val MAX_SESSIONS = 50_000
        const val MAX_COMPLETIONS = 500
        const val MAX_SESSION_DURATION_SECONDS = 86_400
        const val MAX_FRAGMENTS_PER_SESSION = 10_000
        const val MAX_COVERAGE_PER_SESSION = 10_000
        const val MAX_CFI_LENGTH = 2_000
        const val MAX_BOOKMARK_TITLE_UTF16 = 500
        const val MAX_BOOKMARK_CONTEXT_LENGTH = 2_000
        const val MAX_ANNOTATION_TEXT_LENGTH = 100_000

        private val COVER_PALETTE_IDS = setOf(
            "stone", "sage", "slate", "amber", "rose", "teal", "sky", "violet", "orange", "zinc",
        )
        private val VALID_HIGHLIGHT_STYLES = setOf("underline", "squiggly", "highlight")
        private val VALID_SESSION_SOURCES = setOf("auto", "manual", "retroactive", "legacy")
        private val ISO_DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")

        internal fun buildPayload(
            book: DeviceBook,
            progress: ReadingProgress?,
            marks: List<ReaderMark>,
            membership: DeviceCatalogMembership?,
            txtFactsFile: File?,
            requestId: String,
            sessions: List<ReadingSession> = emptyList(),
            completions: List<ReadingCompletion> = emptyList(),
            review: app.bookdock.android.model.DeviceBookReview? = null,
            deviceRules: app.bookdock.android.data.device.DeviceRules = app.bookdock.android.data.device.DeviceRules(),
            account: ServerAccount? = null,
        ): JSONObject {
            if (marks.size > MAX_NOTES) {
                throw TransferException.InvalidData("too_many_notes")
            }
            if (sessions.size > MAX_SESSIONS) {
                throw TransferException.InvalidData("too_many_sessions")
            }
            if (completions.size > MAX_COMPLETIONS) {
                throw TransferException.InvalidData("too_many_completions")
            }
            val title = book.title.trim().take(500)
            if (title.isEmpty()) throw TransferException.InvalidData("missing_title")

            val revision = book.contentRevision.ifBlank { "initial" }.take(160)
            val createdAt = book.addedAtMs.coerceAtLeast(0L)
            val lastReadAt = (progress?.updatedAtMs ?: book.lastReadAtMs)?.takeIf { it >= 0L }
            val updatedAt = maxOf(createdAt, lastReadAt ?: 0L)
            val authors = book.authors
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(20)
                .map { it.take(200) }
            val format = book.format.lowercase()
            val safeFileName = book.fileName.trim().take(500).takeIf { it.isNotEmpty() }

            val metadataJson = encodeBookMetadata(book.effectiveMetadata)
            if (book.editedMetadata != null && book.effectiveMetadata.description.isNullOrBlank()) {
                metadataJson.put("description", "")
            }
            val catalogJson = JSONObject().apply {
                if (!book.hasCover && book.coverRevision > 0L) put("removeCover", true)
                put("metadata", metadataJson)
                val tags = (membership?.tags ?: emptyList())
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                put("tags", JSONArray(tags))
                put("hidden", book.hidden)
                val catPath = membership?.categoryPath?.takeIf { it.isNotEmpty() && it.size <= 2 }
                if (catPath != null) {
                    put("categoryPath", JSONArray(catPath))
                } else {
                    put("categoryPath", JSONObject.NULL)
                }
                if (book.pinned) put("pinnedAt", createdAt)
                // Omit shelfId to match iOS BookTransfer: device shelves are local-only.
                val paletteId = book.coverPaletteId?.takeIf { it in COVER_PALETTE_IDS }
                if (paletteId != null) put("coverPaletteId", paletteId)
            }

            val bookJson = JSONObject().apply {
                put("title", title)
                put("authors", JSONArray(authors))
                put("format", format)
                if (safeFileName != null) put("fileName", safeFileName)
                put("contentId", revision)
                put("createdAt", createdAt)
                put("updatedAt", updatedAt)
                put("catalog", catalogJson)
                if (format == "txt" && txtFactsFile != null && txtFactsFile.isFile) {
                    attachTxtFacts(this, txtFactsFile)
                }
            }

            val stateJson = JSONObject().apply {
                put("readStatus", ReaderReadStatus.fromRaw(book.readStatus).rawValue)
                put("coverageIntervals", JSONArray())
                val cfi = progress?.effectiveCfi?.takeIf { it.isNotBlank() }
                if (cfi != null) {
                    if (cfi.length > MAX_CFI_LENGTH) {
                        throw TransferException.InvalidData("cfi_too_long")
                    }
                    put("cfi", cfi)
                    put("positionContentId", revision)
                    progress?.chapter?.trim()?.takeIf { it.isNotEmpty() }?.take(500)?.let { put("chapter", it) }
                }
                val fraction = progress?.fraction?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0)
                    ?: (book.progressPercent / 100.0).takeIf { it.isFinite() && it > 0.0 }?.coerceIn(0.0, 1.0)
                if (fraction != null) put("fraction", fraction) else put("fraction", JSONObject.NULL)
                if (lastReadAt != null) put("lastReadAt", lastReadAt) else put("lastReadAt", JSONObject.NULL)
            }

            val notesArr = JSONArray()
            for (mark in marks) {
                notesArr.put(encodeNote(mark, revision, createdAt))
            }

            val sessionsArr = JSONArray()
            for (session in sessions.sortedBy { it.id }) {
                sessionsArr.put(encodeSession(session))
            }

            val completionsArr = JSONArray()
            for (completion in completions.sortedWith(compareBy<ReadingCompletion> { it.completedAt }.thenBy { it.createdAt })) {
                completionsArr.put(
                    JSONObject()
                        .put("completedAt", completion.completedAt.coerceAtLeast(0L))
                        .put("createdAt", completion.createdAt.coerceAtLeast(0L)),
                )
            }

            val pointRulesArr = JSONArray()
            for (rule in deviceRules.replacements) {
                if (rule.matchType != "point") continue
                if (!rule.bookId.equals(book.id, ignoreCase = true)) continue
                val href = rule.spineHref ?: continue
                val offset = rule.textOffset ?: continue
                val original = rule.originalText ?: continue
                pointRulesArr.put(
                    JSONObject()
                        .put("name", rule.name ?: JSONObject.NULL)
                        .put("group", rule.group ?: JSONObject.NULL)
                        .put("replacement", rule.replacement ?: "")
                        .put("spineHref", href)
                        .put("textOffset", offset)
                        .put("originalText", original)
                        .put("contentId", rule.revisionId ?: JSONObject.NULL)
                        .put("enabled", rule.enabled)
                        .put("relocation", if (rule.revisionId == revision) "ok" else "unresolved")
                        .put("createdAt", createdAt)
                        .put("updatedAt", createdAt),
                )
            }
            val deviceRuleIds = deviceRules.replacements.map { it.id }.toSet()
            val otherAccountRuleIds = if (account == null) {
                emptySet()
            } else {
                deviceRules.uploadedReplacements.values
                    .filterNot { it.matches(account) }
                    .map { it.id }
                    .toSet()
            }
            val bookKey = "reader.device.${book.id}"
            val overridesJson = JSONObject()
            deviceRules.overrides[bookKey]?.forEach { (ruleId, enabled) ->
                if (ruleId !in deviceRuleIds && ruleId !in otherAccountRuleIds) {
                    overridesJson.put(ruleId, enabled)
                }
            }

            return JSONObject().apply {
                put("requestId", requestId)
                put("book", bookJson)
                put("state", stateJson)
                put("notes", notesArr)
                put("sessions", sessionsArr)
                put("completions", completionsArr)
                put("pointRules", pointRulesArr)
                put("replacementOverrides", overridesJson)
                if (review != null) {
                    put(
                        "review",
                        JSONObject()
                            .put("ratingHalves", review.ratingHalves ?: JSONObject.NULL)
                            .put("title", review.title)
                            .put("body", review.body)
                            .put("bodyFormat", review.bodyFormat.rawValue)
                            .put("createdAt", review.createdAt)
                            .put("updatedAt", review.updatedAt),
                    )
                }
            }
        }

        internal fun encodeSession(session: ReadingSession): JSONObject {
            if (session.durationSeconds <= 0 || session.durationSeconds > MAX_SESSION_DURATION_SECONDS) {
                throw TransferException.InvalidData("invalid_session_duration")
            }
            if (!ISO_DATE_REGEX.matches(session.date)) {
                throw TransferException.InvalidData("invalid_session_date")
            }
            if (session.fragments.size > MAX_FRAGMENTS_PER_SESSION) {
                throw TransferException.InvalidData("too_many_session_fragments")
            }
            if (session.coverage.size > MAX_COVERAGE_PER_SESSION) {
                throw TransferException.InvalidData("too_many_session_coverage")
            }
            val startCfi = session.startCfi
            if (startCfi != null && startCfi.length > MAX_CFI_LENGTH) {
                throw TransferException.InvalidData("session_cfi_too_long")
            }
            val endCfi = session.endCfi
            if (endCfi != null && endCfi.length > MAX_CFI_LENGTH) {
                throw TransferException.InvalidData("session_cfi_too_long")
            }
            val source = session.source.takeIf { it in VALID_SESSION_SOURCES } ?: "manual"
            val fragmentsArr = JSONArray().apply {
                session.fragments.forEach { fragment ->
                    if (fragment.startedAt >= 0L && fragment.endedAt > fragment.startedAt) {
                        put(fragment.toJson())
                    }
                }
            }
            val coverageArr = JSONArray().apply {
                session.coverage.forEach { (start, end) ->
                    if (start.isFinite() && end.isFinite() && start in 0.0..1.0 && end in 0.0..1.0 && end >= start) {
                        put(JSONArray().put(start).put(end))
                    }
                }
            }
            return JSONObject().apply {
                put("requestId", session.id.take(160))
                put("source", source)
                put("date", session.date)
                put("durationSeconds", session.durationSeconds)
                put("startedAt", session.startedAt?.takeIf { it >= 0L } ?: JSONObject.NULL)
                put("endedAt", session.endedAt?.takeIf { it >= 0L } ?: JSONObject.NULL)
                put("timezone", session.timezone.trim().take(100).takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
                put("contentId", session.revisionId?.trim()?.take(160)?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
                put("startCfi", startCfi ?: JSONObject.NULL)
                put("endCfi", endCfi ?: JSONObject.NULL)
                put("startFraction", session.startFraction?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: JSONObject.NULL)
                put("endFraction", session.endFraction?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: JSONObject.NULL)
                put("fragments", fragmentsArr)
                put("coverage", coverageArr)
            }
        }

        private fun encodeBookMetadata(meta: DeviceBookMetadata): JSONObject = JSONObject().apply {
            meta.publisher?.trim()?.takeIf { it.isNotEmpty() }?.let { put("publisher", it.take(200)) }
            meta.published?.trim()?.takeIf { it.isNotEmpty() }?.let { put("published", it.take(50)) }
            meta.isbn?.trim()?.takeIf { it.isNotEmpty() }?.let { put("isbn", it.take(20)) }
            meta.language?.trim()?.takeIf { it.isNotEmpty() }?.let { put("language", it.take(20)) }
            val subjects = meta.subjects.map { it.trim() }.filter { it.isNotEmpty() }.take(20).map { it.take(100) }
            if (subjects.isNotEmpty()) put("subjects", JSONArray(subjects))
            meta.description?.trim()?.takeIf { it.isNotEmpty() }?.let { put("description", it.take(5000)) }
            meta.series?.trim()?.takeIf { it.isNotEmpty() }?.let { put("series", it.take(200)) }
            meta.seriesIndex?.takeIf { it.isFinite() }?.let { put("seriesIndex", it) }
        }

        private fun attachTxtFacts(bookJson: JSONObject, txtFactsFile: File) {
            try {
                val facts = JSONObject(txtFactsFile.readText(Charsets.UTF_8))
                val chaptersArr = facts.optJSONArray("chapters")
                if (chaptersArr != null && chaptersArr.length() <= 10_000) {
                    val validChapters = JSONArray()
                    var allValid = true
                    for (i in 0 until chaptersArr.length()) {
                        val ch = chaptersArr.optJSONObject(i) ?: run { allValid = false; break }
                        val title = ch.opt("title") as? String ?: run { allValid = false; break }
                        val level = ch.optInt("level", -1)
                        val startOffset = ch.optInt("startOffset", -1)
                        val endOffset = ch.optInt("endOffset", -1)
                        val contentStartOffset = ch.optInt("contentStartOffset", -1)
                        val wordCount = ch.optInt("wordCount", -1)
                        if (level < 0 || startOffset < 0 || endOffset < 0 || contentStartOffset < 0 || wordCount < 0) {
                            allValid = false
                            break
                        }
                        validChapters.put(
                            JSONObject()
                                .put("title", title)
                                .put("level", level)
                                .put("startOffset", startOffset)
                                .put("endOffset", endOffset)
                                .put("contentStartOffset", contentStartOffset)
                                .put("wordCount", wordCount),
                        )
                    }
                    if (allValid && validChapters.length() > 0) {
                        bookJson.put("txtChapters", validChapters)
                    }
                }
                val patterns = facts.optJSONObject("ruleSelection")?.optJSONArray("patterns")
                if (patterns != null && patterns.length() > 0) {
                    val sanitizedPatterns = JSONArray()
                    var valid = true
                    for (i in 0 until patterns.length()) {
                        val p = patterns.optJSONObject(i)
                        val regex = (p?.opt("regex") as? String)?.takeIf { it.isNotEmpty() }
                        if (p == null || p.optInt("level", -1) != i + 1 || regex == null) {
                            valid = false
                            break
                        }
                        val sanitized = JSONObject()
                            .put("level", i + 1)
                            .put("regex", regex)
                        if (p.has("replacement") && !p.isNull("replacement")) {
                            val replacement = p.opt("replacement") as? String
                            if (replacement == null) {
                                valid = false
                                break
                            }
                            sanitized.put("replacement", replacement)
                        }
                        if (p.has("enabled") && !p.isNull("enabled")) {
                            val enabled = p.opt("enabled") as? Boolean
                            if (enabled == null) {
                                valid = false
                                break
                            }
                            sanitized.put("enabled", enabled)
                        }
                        sanitizedPatterns.put(sanitized)
                    }
                    if (valid && sanitizedPatterns.length() > 0) {
                        bookJson.put("txtRulePatterns", sanitizedPatterns)
                    }
                }
            } catch (_: Exception) {
                // Keep migration usable if legacy txt.json facts are missing or incompatible.
            }
        }

        private fun encodeNote(mark: ReaderMark, revision: String, fallbackCreatedAt: Long): JSONObject {
            val cfi = mark.cfiRange ?: mark.cfiAnchor
            if (cfi != null && cfi.length > MAX_CFI_LENGTH) {
                throw TransferException.InvalidData("note_cfi_too_long")
            }
            val kind = when (mark.type) {
                ReaderMarkType.BOOKMARK -> "bookmark"
                ReaderMarkType.HIGHLIGHT -> "highlight"
                ReaderMarkType.NOTE -> "idea"
            }
            val createdAt = (mark.createdAt ?: fallbackCreatedAt).coerceAtLeast(0L)
            val updatedAt = (mark.updatedAt ?: createdAt).coerceAtLeast(0L)
            return JSONObject().apply {
                put("id", mark.id.take(160))
                put("kind", kind)
                put("createdAt", createdAt)
                put("updatedAt", updatedAt)
                put("chapter", mark.chapter?.take(500) ?: JSONObject.NULL)
                put("href", mark.chapterHref?.take(2_000) ?: JSONObject.NULL)
                put("cfi", cfi ?: JSONObject.NULL)
                put("contentId", (mark.revisionId ?: revision).take(160))
                when (mark.type) {
                    ReaderMarkType.BOOKMARK -> {
                        put("title", truncateUtf16(mark.text, MAX_BOOKMARK_TITLE_UTF16))
                        val ctx = mark.contextText?.take(MAX_BOOKMARK_CONTEXT_LENGTH)
                        if (ctx != null) put("context", ctx)
                    }
                    ReaderMarkType.HIGHLIGHT -> {
                        put("text", mark.text.take(MAX_ANNOTATION_TEXT_LENGTH))
                        val style = mark.style.takeIf { it in VALID_HIGHLIGHT_STYLES } ?: "highlight"
                        put("style", style)
                        put("color", mark.color.ifBlank { "yellow" }.take(100))
                    }
                    ReaderMarkType.NOTE -> {
                        put("text", mark.text.take(MAX_ANNOTATION_TEXT_LENGTH))
                        val style = mark.style.takeIf { it in VALID_HIGHLIGHT_STYLES } ?: "underline"
                        put("style", style)
                        put("color", mark.color.ifBlank { "yellow" }.take(100))
                        if (mark.note != null) put("body", mark.note.take(MAX_ANNOTATION_TEXT_LENGTH))
                        if (mark.images != null) {
                            put("imageIds", JSONArray(mark.images.map { it.id }))
                        }
                    }
                }
            }
        }

        private fun truncateUtf16(text: String, maxUnits: Int): String {
            if (text.length <= maxUnits) return text
            var end = maxUnits
            if (end > 0 && Character.isHighSurrogate(text[end - 1])) end -= 1
            return text.substring(0, end)
        }

        internal fun computeDigest(canonicalPayloadJson: String, sourceHash: String, coverHash: String?): String {
            val b64 = Base64.getEncoder().encodeToString(canonicalPayloadJson.toByteArray(Charsets.UTF_8))
            return sha256Hex("$b64\u0000$sourceHash\u0000${coverHash.orEmpty()}")
        }

        internal fun canonicalJson(value: Any?): String = when (value) {
            null, JSONObject.NULL -> "null"
            is JSONObject -> {
                val keys = mutableListOf<String>()
                value.keys().forEach { keys += it }
                keys.sort()
                keys.joinToString(prefix = "{", postfix = "}", separator = ",") { key ->
                    "${JSONObject.quote(key)}:${canonicalJson(value.opt(key))}"
                }
            }
            is JSONArray -> {
                (0 until value.length()).joinToString(prefix = "[", postfix = "]", separator = ",") { idx ->
                    canonicalJson(value.opt(idx))
                }
            }
            is String -> JSONObject.quote(value)
            is Number, is Boolean -> value.toString()
            else -> JSONObject.quote(value.toString())
        }
    }
}
