package app.bookdock.android.data.device

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.bookdock.android.model.DeletedReaderMark
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.DeviceBookMetadata
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReadingCompletion
import app.bookdock.android.model.ReadingProgress
import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.decodeCoverageJson
import app.bookdock.android.model.decodeFragmentsJson
import app.bookdock.android.model.effectiveLastReadAtMs
import app.bookdock.android.model.encodeCoverageJson
import app.bookdock.android.model.encodeFragmentsJson
import app.bookdock.android.model.intervalsOverlap
import app.bookdock.android.model.sessionIntervalFragments
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

internal enum class ImportFileRecovery {
    READY,
    MISSING,
    RETRY,
}

internal fun recordMountedArchive(mounted: JSONObject, entryId: String, seconds: Int): Boolean {
    // A zero-duration key still identifies a notes-only import on retry.
    if (mounted.has(entryId) && seconds <= mounted.optInt(entryId)) return false
    mounted.put(entryId, seconds.coerceAtLeast(0))
    return true
}

internal fun trashExpiry(deletedAt: Long, retentionDays: Int): Long? =
    retentionDays.takeIf { it == 7 || it == 30 }?.let { deletedAt + it * 86_400_000L }

internal fun decodeDeviceBookMetadata(metadata: JSONObject): DeviceBookMetadata {
    fun text(field: String): String? = (metadata.opt(field) as? String)?.takeIf { it.isNotBlank() }
    fun strings(field: String) = metadata.optJSONArray(field)?.let { values ->
        (0 until values.length()).mapNotNull { (values.opt(it) as? String)?.takeIf(String::isNotBlank) }
    }.orEmpty()
    return DeviceBookMetadata(
        title = text("title"),
        authors = strings("authors"),
        subjects = strings("subjects"),
        description = text("description"),
        language = text("language"),
        publisher = text("publisher"),
        published = text("published"),
        isbn = text("isbn"),
        series = text("series"),
        seriesIndex = metadata.optDouble("seriesIndex").takeIf(Double::isFinite),
    )
}

internal fun recoverImportFiles(stage: File, destination: File): ImportFileRecovery = when {
    destination.isDirectory -> ImportFileRecovery.READY
    !stage.isDirectory -> ImportFileRecovery.MISSING
    stage.renameTo(destination) -> ImportFileRecovery.READY
    else -> ImportFileRecovery.RETRY
}

internal fun removeOrphanedImportStages(root: File, activeImports: Set<String>, hasVaultRow: (String) -> Boolean) {
    root.listFiles()?.forEach { stage ->
        if (!stage.isDirectory || !stage.name.startsWith(".import-")) return@forEach
        val bookId = stage.name.removePrefix(".import-")
        if (bookId !in activeImports && !hasVaultRow(bookId)) stage.deleteRecursively()
    }
}

/**
 * Device-local SQLite vault and book directory storage.
 * Mirrors iOS DeviceVaultDatabase.swift:
 * - Books are staged under `Books/.import-<UUID>/` and promoted atomically to `Books/<UUID>/`.
 * - `pending_import = 1` guards crash recovery so half-imported books never appear in the library.
 * - Device books never invent server IDs; progress is keyed by `(book_id, revision_id)`.
 */
class DeviceVaultDatabase private constructor(
    context: Context,
    private val helper: VaultSqliteHelper,
) {
    constructor(context: Context) : this(context, VaultSqliteHelper(context.applicationContext, "DeviceVault.sqlite"))

    private val appContext = context.applicationContext
    private val lock = Any()
    private val activeImports = mutableSetOf<String>()
    private var needsImportRecovery = true

    val booksRootDir: File = File(appContext.filesDir, "Books").apply { mkdirs() }

    fun stagingDirectory(bookId: String): File = File(booksRootDir, ".import-$bookId")

    fun beginImport(bookId: String): File = synchronized(lock) {
        activeImports.add(bookId)
        stagingDirectory(bookId)
    }

    fun finishImport(bookId: String) {
        synchronized(lock) { activeImports.remove(bookId) }
    }


    fun imageDirectory(bookId: String) = File(File(appContext.filesDir, "ReadingImages"),
        app.bookdock.android.model.sha256Hex("reader.device.$bookId"))

    fun bookDirectory(bookId: String): File = File(booksRootDir, bookId)

    fun editionDirectory(bookId: String, revisionId: String): File =
        File(File(bookDirectory(bookId), "editions"), revisionId)

    fun activePublicationDirectory(book: DeviceBook): File {
        val edition = editionDirectory(book.id, book.contentRevision)
        return if (edition.isDirectory) edition else bookDirectory(book.id)
    }

    fun epubFile(book: DeviceBook): File = File(activePublicationDirectory(book), "book.epub")

    fun normalizedTxtFile(book: DeviceBook): File = File(activePublicationDirectory(book), "normalized.txt")

    fun txtFactsFile(book: DeviceBook): File = File(activePublicationDirectory(book), "txt.json")

    fun epubFile(bookId: String): File =
        getBook(bookId, includeTrashed = true)?.let(::epubFile) ?: File(bookDirectory(bookId), "book.epub")

    fun coverFile(bookId: String): File = File(bookDirectory(bookId), "cover.jpg")

    fun originalTxtFile(bookId: String): File = File(bookDirectory(bookId), "original.txt")

    fun bookStorageBytes(bookId: String): Long = directoryBytes(bookDirectory(bookId))

    fun totalStorageBytes(): Long =
        (listBooks(includeHidden = true) + listTrashedBooks()).sumOf { bookStorageBytes(it.id) }

    private fun directoryBytes(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { directoryBytes(it) } ?: 0L
    }

    /**
     * Atomically promotes a validated staging directory into the committed device vault.
     * Matches iOS DeviceVaultDatabase.publish(_:stagedAt:).
     */
    fun publish(book: DeviceBook, stagedAt: File) {
        synchronized(lock) {
            val expectedStage = stagingDirectory(book.id)
            if (stagedAt.canonicalFile != expectedStage.canonicalFile) {
                throw IOException("Unexpected staging directory for ${book.id}")
            }
            val destination = bookDirectory(book.id)
            if (destination.exists()) {
                throw IOException("Import conflict: destination already exists for ${book.id}")
            }
            val db = helper.writableDatabase
            val values = ContentValues().apply {
                put("id", book.id)
                put("payload", encodeBook(book).toString())
                put("trashed", 0)
                put("removed", 0)
                put("pending_import", 1)
            }
            val inserted = db.insertWithOnConflict("books", null, values, SQLiteDatabase.CONFLICT_ABORT)
            if (inserted == -1L) {
                throw IOException("Failed to insert pending device book ${book.id}")
            }
            val recoveryWasPending = needsImportRecovery
            needsImportRecovery = true

            val moved = stagedAt.renameTo(destination)
            if (!moved) {
                db.delete("books", "id = ? AND pending_import = 1", arrayOf(book.id))
                throw IOException("Failed to move staged book ${book.id} to committed directory")
            }

            val finishValues = ContentValues().apply { put("pending_import", 0) }
            if (db.update("books", finishValues, "id = ? AND pending_import = 1", arrayOf(book.id)) != 1) {
                throw IOException("Failed to finalize pending device book ${book.id}")
            }
            needsImportRecovery = recoveryWasPending
        }
    }

    /**
     * Recovers any rows left with `pending_import = 1` after a crash or process kill.
     */
    fun recoverImports() {
        synchronized(lock) {
            if (!needsImportRecovery) return
            val db = helper.writableDatabase
            val pendingIds = mutableListOf<String>()
            db.rawQuery("SELECT id FROM books WHERE pending_import = 1", null).use { cursor ->
                while (cursor.moveToNext()) {
                    pendingIds.add(cursor.getString(0))
                }
            }
            var allRecovered = true
            for (id in pendingIds) {
                when (recoverImportFiles(stagingDirectory(id), bookDirectory(id))) {
                    ImportFileRecovery.MISSING -> {
                        db.delete("books", "id = ? AND pending_import = 1", arrayOf(id))
                        continue
                    }
                    ImportFileRecovery.RETRY -> {
                        allRecovered = false
                        continue
                    }
                    ImportFileRecovery.READY -> Unit
                }
                val finishValues = ContentValues().apply { put("pending_import", 0) }
                if (db.update("books", finishValues, "id = ? AND pending_import = 1", arrayOf(id)) != 1) {
                    allRecovered = false
                }
            }
            // Clean up any orphaned staging directories that never made it into SQLite.
            removeOrphanedImportStages(booksRootDir, activeImports) { id ->
                db.rawQuery("SELECT 1 FROM books WHERE id = ? LIMIT 1", arrayOf(id)).use { it.moveToFirst() }
            }
            needsImportRecovery = !allRecovered
        }
    }

    fun listBooks(includeHidden: Boolean = false): List<DeviceBook> = synchronized(lock) {
        recoverImports()
        val db = helper.readableDatabase
        val result = mutableListOf<DeviceBook>()
        db.rawQuery(
            "SELECT payload FROM books WHERE trashed = 0 AND removed = 0 AND pending_import = 0",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val book = decodeBook(cursor.getString(0)) ?: continue
                if (includeHidden || !book.hidden) {
                    result.add(book)
                }
            }
        }
        result.sortedWith(
            compareByDescending<DeviceBook> { it.pinned }
                .thenByDescending { effectiveLastReadAtMs(it.lastReadAtMs, it.addedAtMs) }
                .thenBy { it.id }
        )
    }

    fun listTrashedBooks(): List<DeviceBook> = synchronized(lock) {
        recoverImports()
        val db = helper.readableDatabase
        val result = mutableListOf<DeviceBook>()
        db.rawQuery(
            "SELECT payload FROM books WHERE trashed = 1 AND removed = 0 AND pending_import = 0",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val book = decodeBook(cursor.getString(0)) ?: continue
                result.add(book)
            }
        }
        result.sortedWith(
            compareByDescending<DeviceBook> { it.deletedAtMs ?: 0L }
                .thenBy { it.id }
        )
    }

    fun getBook(bookId: String, includeTrashed: Boolean = false): DeviceBook? = synchronized(lock) {
        recoverImports()
        val db = helper.readableDatabase
        val where = if (includeTrashed) {
            "id = ? AND removed = 0 AND pending_import = 0"
        } else {
            "id = ? AND trashed = 0 AND removed = 0 AND pending_import = 0"
        }
        db.rawQuery(
            "SELECT payload FROM books WHERE $where LIMIT 1",
            arrayOf(bookId),
        ).use { cursor ->
            if (cursor.moveToFirst()) decodeBook(cursor.getString(0)) else null
        }
    }

    fun updateBook(book: DeviceBook) = synchronized(lock) {
        recoverImports()
        val db = helper.writableDatabase
        val values = ContentValues().apply {
            put("payload", encodeBook(book).toString())
            put("trashed", if (book.deletedAtMs != null) 1 else 0)
        }
        db.update("books", values, "id = ? AND pending_import = 0", arrayOf(book.id))
    }

    fun updateBookVisibility(bookId: String, pinned: Boolean? = null, hidden: Boolean? = null): DeviceBook? =
        synchronized(lock) {
            val current = getBook(bookId) ?: return null
            val updated = current.copy(
                pinned = pinned ?: current.pinned,
                hidden = hidden ?: current.hidden,
            )
            updateBook(updated)
            updated
        }

    fun updateBookReadStatus(bookId: String, readStatus: String): DeviceBook? =
        synchronized(lock) {
            val current = getBook(bookId) ?: return null
            val updated = current.copy(readStatus = readStatus)
            updateBook(updated)
            updated
        }

    fun finishReading(bookId: String) = synchronized(lock) {
        val book = checkNotNull(getBook(bookId))
        if (book.readStatus == "finished") return@synchronized
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            check(updateBook(book.copy(readStatus = "finished")) == 1)
            if (listReadingCompletions(bookId).none { it.isSameDay(now) }) {
                val completion = ReadingCompletion(java.util.UUID.randomUUID().toString(), bookId, now)
                check(saveReadingCompletion(completion) != -1L)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun editBookMetadata(
        bookId: String,
        title: String,
        authors: List<String>,
        metadata: DeviceBookMetadata,
        coverChange: app.bookdock.android.model.BookCoverChange = app.bookdock.android.model.BookCoverChange.Unchanged,
        coverPaletteId: String? = null,
        updatePalette: Boolean = false,
    ): DeviceBook? = synchronized(lock) {
        val current = getBook(bookId) ?: return@synchronized null
        var hasCover = current.hasCover
        var coverRevision = current.coverRevision
        val targetCover = coverFile(bookId)
        val backupCover = File(bookDirectory(bookId), "cover.jpg.bak")
        val tmpCover = File(bookDirectory(bookId), "cover.jpg.tmp")
        var hadOriginalCover = false
        var stagedCoverMutation = false

        try {
            when (coverChange) {
                app.bookdock.android.model.BookCoverChange.Unchanged -> Unit
                app.bookdock.android.model.BookCoverChange.Remove -> {
                    if (targetCover.exists()) {
                        hadOriginalCover = true
                        moveFileReplacing(targetCover, backupCover)
                        stagedCoverMutation = true
                    }
                    hasCover = false
                    coverRevision = System.currentTimeMillis().coerceAtLeast(coverRevision + 1)
                }
                is app.bookdock.android.model.BookCoverChange.Replace -> {
                    val compressed = normalizeCoverToJpeg(coverChange.bytes)
                        ?: throw java.io.IOException("Invalid or oversized cover image")
                    tmpCover.parentFile?.mkdirs()
                    tmpCover.writeBytes(compressed)
                    if (targetCover.exists()) {
                        hadOriginalCover = true
                        moveFileReplacing(targetCover, backupCover)
                    }
                    moveFileReplacing(tmpCover, targetCover)
                    stagedCoverMutation = true
                    hasCover = true
                    coverRevision = System.currentTimeMillis().coerceAtLeast(coverRevision + 1)
                }
            }
            val nextPaletteId = if (updatePalette) coverPaletteId else current.coverPaletteId
            val updated = current.copy(
                title = title,
                authors = authors,
                editedMetadata = metadata,
                hasCover = hasCover,
                coverRevision = coverRevision,
                coverPaletteId = nextPaletteId,
            )
            updateBook(updated)
            if (backupCover.exists()) backupCover.delete()
            updated
        } catch (e: Exception) {
            if (tmpCover.exists()) tmpCover.delete()
            if (stagedCoverMutation) {
                if (hadOriginalCover && backupCover.exists()) {
                    runCatching { moveFileReplacing(backupCover, targetCover) }
                } else if (!hadOriginalCover && targetCover.exists()) {
                    targetCover.delete()
                }
            }
            throw e
        }
    }

    private fun moveFileReplacing(source: File, target: File) {
        target.parentFile?.mkdirs()
        try {
            java.nio.file.Files.move(
                source.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(
                source.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    fun moveToTrash(bookId: String, clearReadingData: Boolean, retentionDays: Int): DeviceBook? = synchronized(lock) {
        val current = getBook(bookId) ?: return null
        val now = System.currentTimeMillis()
        val trashed = current.copy(
            deletedAtMs = now,
            trashExpiresAtMs = trashExpiry(now, retentionDays),
            removeReadingData = clearReadingData,
        )
        val db = helper.writableDatabase
        val values = ContentValues().apply {
            put("payload", encodeBook(trashed).toString())
            put("trashed", 1)
        }
        if (db.update("books", values, "id = ? AND pending_import = 0", arrayOf(bookId)) == 0) return null
        trashed
    }

    fun restoreFromTrash(bookId: String): DeviceBook? = synchronized(lock) {
        val current = getBook(bookId, includeTrashed = true) ?: return null
        if (current.deletedAtMs == null) return current
        val restored = current.copy(deletedAtMs = null, trashExpiresAtMs = null, removeReadingData = false)
        val db = helper.writableDatabase
        val values = ContentValues().apply {
            put("payload", encodeBook(restored).toString())
            put("trashed", 0)
        }
        db.update("books", values, "id = ? AND pending_import = 0", arrayOf(bookId))
        restored
    }

    fun permanentlyDeleteBook(bookId: String, expectedDeletedAt: Long): Boolean = synchronized(lock) {
        val book = getBook(bookId, includeTrashed = true) ?: return false
        if (book.deletedAtMs != expectedDeletedAt) return false
        deleteBook(bookId, clearReadingData = book.removeReadingData)
        true
    }

    fun deleteBook(bookId: String, clearReadingData: Boolean) = synchronized(lock) {
        recoverImports()
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("books", "id = ?", arrayOf(bookId))
            if (clearReadingData) {
                db.delete("device_progress", "book_id = ?", arrayOf(bookId))
                db.delete("device_marks", "book_id = ?", arrayOf(bookId))
                db.delete("device_deleted_marks", "book_id = ?", arrayOf(bookId))
                db.delete("device_reading_sessions", "book_id = ?", arrayOf(bookId))
                db.delete("device_reading_completions", "book_id = ?", arrayOf(bookId))
                db.delete("device_book_records", "book_id = ?", arrayOf(bookId))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        removePublicationFiles(bookId, clearReadingData)
    }

    fun finishCommittedRemoval(bookId: String, clearReadingData: Boolean): Boolean = synchronized(lock) {
        val exists = helper.readableDatabase.rawQuery("SELECT 1 FROM books WHERE id = ?", arrayOf(bookId))
            .use { it.moveToFirst() }
        if (exists) return@synchronized false
        removePublicationFiles(bookId, clearReadingData)
        true
    }

    private fun removePublicationFiles(bookId: String, clearReadingData: Boolean) {
        fun removeFiles(directory: File) {
            if (directory.exists() && !directory.deleteRecursively()) throw java.io.IOException("Book cleanup failed")
        }
        if (clearReadingData) removeFiles(imageDirectory(bookId))
        removeFiles(bookDirectory(bookId))
        removeFiles(stagingDirectory(bookId))
    }

    fun getProgress(bookId: String, revisionId: String): ReadingProgress? = synchronized(lock) {
        val db = helper.readableDatabase
        db.rawQuery(
            """
            SELECT cfi, fraction, chapter, chapter_href, updated_at
            FROM device_progress
            WHERE book_id = ? AND revision_id = ?
            LIMIT 1
            """.trimIndent(),
            arrayOf(bookId, revisionId),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            val cfi = cursor.getString(0)
            val fraction = if (cursor.isNull(1)) null else cursor.getDouble(1)
            val chapter = cursor.getString(2)
            val chapterHref = cursor.getString(3)
            val updatedAt = cursor.getLong(4)
            ReadingProgress(
                cfi = cfi,
                contentCfi = cfi,
                fraction = fraction,
                percent = fraction?.times(100.0),
                chapter = chapter,
                chapterHref = chapterHref,
                updatedAtMs = updatedAt,
                revisionId = revisionId,
            )
        }
    }

    fun saveProgress(bookId: String, revisionId: String, progress: ReadingProgress) = synchronized(lock) {
        val now = progress.updatedAtMs ?: System.currentTimeMillis()
        val db = helper.writableDatabase
        val values = ContentValues().apply {
            put("book_id", bookId)
            put("revision_id", revisionId)
            put("cfi", progress.effectiveCfi)
            if (progress.fraction != null) put("fraction", progress.fraction) else putNull("fraction")
            put("chapter", progress.chapter)
            put("chapter_href", progress.chapterHref)
            put("updated_at", now)
        }
        db.insertWithOnConflict("device_progress", null, values, SQLiteDatabase.CONFLICT_REPLACE)

        // Update book card progress projection & lastReadAtMs if the book exists.
        val existing = getBook(bookId)
        if (existing != null && existing.contentRevision == revisionId) {
            val pct = progress.percent ?: progress.fraction?.times(100.0) ?: existing.progressPercent
            updateBook(
                existing.copy(
                    progressPercent = pct.coerceIn(0.0, 100.0),
                    lastReadAtMs = now,
                )
            )
        }
    }

    internal fun <T> mutateMarks(bookId: String, mutation: () -> T): T = synchronized(lock) {
        checkNotNull(getBook(bookId)) { "Book is no longer available" }
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val result = mutation()
            db.setTransactionSuccessful()
            result
        } finally {
            db.endTransaction()
        }
    }

    fun listAllMarkCounts(): Map<String, DeviceReadingStatistics.MarkCounts> = synchronized(lock) {
        val result = mutableMapOf<String, DeviceReadingStatistics.MarkCounts>()
        helper.readableDatabase.rawQuery("SELECT book_id, payload FROM device_marks", null).use { cursor ->
            while (cursor.moveToNext()) {
                val mark = JSONObject(cursor.getString(1))
                val type = app.bookdock.android.model.ReaderMarkType.fromRaw(mark.optString("type")) ?: continue
                result.getOrPut(cursor.getString(0)) { DeviceReadingStatistics.MarkCounts() }
                    .add(type, mark.optLong("createdAt"))
            }
        }
        result
    }

    fun listMarks(bookId: String): List<ReaderMark> = synchronized(lock) {
        val db = helper.readableDatabase
        val result = mutableListOf<ReaderMark>()
        db.rawQuery(
            "SELECT payload FROM device_marks WHERE book_id = ? ORDER BY updated_at DESC, rowid DESC",
            arrayOf(bookId),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(checkNotNull(ReaderMark.fromJson(JSONObject(cursor.getString(0)))) {
                    "Invalid stored annotation"
                })
            }
        }
        result
    }

    fun writeMarks(bookId: String, marks: List<ReaderMark>) = synchronized(lock) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("device_marks", "book_id = ?", arrayOf(bookId))
            for (mark in marks) {
                val values = ContentValues().apply {
                    put("book_id", bookId)
                    put("id", mark.id)
                    put("payload", mark.toJson().toString())
                    put("updated_at", mark.updatedAt ?: mark.createdAt ?: System.currentTimeMillis())
                }
                db.insertOrThrow("device_marks", null, values)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun readDeletedMarks(bookId: String, nowMs: Long = System.currentTimeMillis()): Map<String, DeletedReaderMark> =
        synchronized(lock) {
            val db = helper.readableDatabase
            val result = mutableMapOf<String, DeletedReaderMark>()
            db.rawQuery(
                "SELECT receipt_id, batch_receipt_id, payload, expires_at FROM device_deleted_marks WHERE book_id = ? AND expires_at > ?",
                arrayOf(bookId, nowMs.toString()),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val receiptId = cursor.getString(0)
                    val batchId = if (cursor.isNull(1)) null else cursor.getString(1)
                    val payload = cursor.getString(2)
                    val expiresAt = cursor.getLong(3)
                    val mark = checkNotNull(ReaderMark.fromJson(JSONObject(payload))) { "Invalid stored annotation receipt" }
                    result[receiptId] = DeletedReaderMark(mark = mark, expiresAtMs = expiresAt, batchReceiptId = batchId)
                }
            }
            result
        }

    fun writeDeletedMarks(bookId: String, deleted: Map<String, DeletedReaderMark>) = synchronized(lock) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("device_deleted_marks", "book_id = ?", arrayOf(bookId))
            for ((receiptId, entry) in deleted) {
                val values = ContentValues().apply {
                    put("book_id", bookId)
                    put("receipt_id", receiptId)
                    if (entry.batchReceiptId != null) put("batch_receipt_id", entry.batchReceiptId)
                    else putNull("batch_receipt_id")
                    put("payload", entry.mark.toJson().toString())
                    put("expires_at", entry.expiresAtMs)
                }
                db.insertOrThrow("device_deleted_marks", null, values)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun listReadingSessions(bookId: String? = null): List<ReadingSession> = synchronized(lock) {
        val db = helper.readableDatabase
        val result = mutableListOf<ReadingSession>()
        val sql = if (bookId != null) {
            "SELECT book_id, id, source, date, started_at, ended_at, duration_seconds, timezone, revision_id, start_cfi, end_cfi, start_fraction, end_fraction, fragments_json, coverage_json, created_at FROM device_reading_sessions WHERE book_id = ? ORDER BY date DESC, COALESCE(started_at, created_at) DESC, id DESC"
        } else {
            "SELECT book_id, id, source, date, started_at, ended_at, duration_seconds, timezone, revision_id, start_cfi, end_cfi, start_fraction, end_fraction, fragments_json, coverage_json, created_at FROM device_reading_sessions ORDER BY date DESC, COALESCE(started_at, created_at) DESC, id DESC"
        }
        val args = if (bookId != null) arrayOf(bookId) else null
        db.rawQuery(sql, args).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    ReadingSession(
                        bookId = cursor.getString(0),
                        id = cursor.getString(1),
                        source = cursor.getString(2),
                        date = cursor.getString(3),
                        startedAt = if (cursor.isNull(4)) null else cursor.getLong(4),
                        endedAt = if (cursor.isNull(5)) null else cursor.getLong(5),
                        durationSeconds = cursor.getInt(6),
                        timezone = cursor.getString(7),
                        revisionId = if (cursor.isNull(8)) null else cursor.getString(8),
                        startCfi = if (cursor.isNull(9)) null else cursor.getString(9),
                        endCfi = if (cursor.isNull(10)) null else cursor.getString(10),
                        startFraction = if (cursor.isNull(11)) null else cursor.getDouble(11),
                        endFraction = if (cursor.isNull(12)) null else cursor.getDouble(12),
                        fragments = decodeFragmentsJson(if (cursor.isNull(13)) null else cursor.getString(13)),
                        coverage = decodeCoverageJson(if (cursor.isNull(14)) null else cursor.getString(14)),
                        createdAtMs = cursor.getLong(15),
                    ),
                )
            }
        }
        result
    }

    fun saveReadingSession(session: ReadingSession) = synchronized(lock) {
        val db = helper.writableDatabase
        writeReadingSessionRow(db, session)
    }

    /**
     * Atomically checks interval overlaps across all local sessions, optionally replaces
     * same-book overlapping sessions, and saves [session]. Matches server ledger rules.
     */
    fun saveReadingSessionWithOverlapCheck(
        session: ReadingSession,
        replaceSessionIds: Set<String> = emptySet(),
        excludeSessionId: String? = null,
        completion: ReadingCompletion? = null,
    ) = synchronized(lock) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val existing = listReadingSessionsLocked(db)
            if (excludeSessionId == null && existing.any { it.id == session.id }) {
                db.setTransactionSuccessful()
                return@synchronized
            }
            val newFragments = sessionIntervalFragments(session)
            if (newFragments.isNotEmpty()) {
                val overlapping = existing.filter { row ->
                    row.id != excludeSessionId &&
                        row.id != session.id &&
                        intervalsOverlap(sessionIntervalFragments(row), newFragments)
                }
                if (replaceSessionIds.isNotEmpty()) {
                    for (replaceId in replaceSessionIds) {
                        val match = existing.firstOrNull { it.id == replaceId && it.bookId == session.bookId }
                        if (match == null || !intervalsOverlap(sessionIntervalFragments(match), newFragments)) {
                            throw app.bookdock.android.model.ArchiveTimeConflictException(
                                app.bookdock.android.model.ReadingRecordConflictDetails(
                                    conflictingSessionIds = emptyList(),
                                    hasUnreplaceableConflicts = true,
                                ),
                            )
                        }
                    }
                }
                val remainingConflicts = overlapping.filterNot { it.id in replaceSessionIds }
                if (remainingConflicts.isNotEmpty()) {
                    val hasUnreplaceable = remainingConflicts.any { it.bookId != session.bookId }
                    throw app.bookdock.android.model.ArchiveTimeConflictException(
                        app.bookdock.android.model.ReadingRecordConflictDetails(
                            conflictingSessionIds = if (hasUnreplaceable) emptyList() else remainingConflicts.map { it.id },
                            hasUnreplaceableConflicts = hasUnreplaceable,
                        ),
                    )
                }
                for (replaceId in replaceSessionIds) {
                    db.delete(
                        "device_reading_sessions",
                        "book_id = ? AND id = ?",
                        arrayOf(session.bookId, replaceId),
                    )
                }
            }
            writeReadingSessionRow(db, session)
            if (completion != null) {
                val values = ContentValues().apply {
                    put("book_id", completion.bookId)
                    put("id", completion.id)
                    put("completed_at", completion.completedAt)
                    put("created_at", completion.createdAt)
                }
                db.insertWithOnConflict(
                    "device_reading_completions",
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun listReadingSessionsLocked(db: SQLiteDatabase): List<ReadingSession> {
        val result = mutableListOf<ReadingSession>()
        db.rawQuery(
            "SELECT book_id, id, source, date, started_at, ended_at, duration_seconds, timezone, revision_id, start_cfi, end_cfi, start_fraction, end_fraction, fragments_json, coverage_json, created_at FROM device_reading_sessions",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    ReadingSession(
                        bookId = cursor.getString(0),
                        id = cursor.getString(1),
                        source = cursor.getString(2),
                        date = cursor.getString(3),
                        startedAt = if (cursor.isNull(4)) null else cursor.getLong(4),
                        endedAt = if (cursor.isNull(5)) null else cursor.getLong(5),
                        durationSeconds = cursor.getInt(6),
                        timezone = cursor.getString(7),
                        revisionId = if (cursor.isNull(8)) null else cursor.getString(8),
                        startCfi = if (cursor.isNull(9)) null else cursor.getString(9),
                        endCfi = if (cursor.isNull(10)) null else cursor.getString(10),
                        startFraction = if (cursor.isNull(11)) null else cursor.getDouble(11),
                        endFraction = if (cursor.isNull(12)) null else cursor.getDouble(12),
                        fragments = decodeFragmentsJson(if (cursor.isNull(13)) null else cursor.getString(13)),
                        coverage = decodeCoverageJson(if (cursor.isNull(14)) null else cursor.getString(14)),
                        createdAtMs = cursor.getLong(15),
                    ),
                )
            }
        }
        return result
    }

    private fun writeReadingSessionRow(db: SQLiteDatabase, session: ReadingSession) {
        val values = ContentValues().apply {
            put("book_id", session.bookId)
            put("id", session.id)
            put("source", session.source)
            put("date", session.date)
            if (session.startedAt != null) put("started_at", session.startedAt) else putNull("started_at")
            if (session.endedAt != null) put("ended_at", session.endedAt) else putNull("ended_at")
            put("duration_seconds", session.durationSeconds)
            put("timezone", session.timezone)
            if (session.revisionId != null) put("revision_id", session.revisionId) else putNull("revision_id")
            if (session.startCfi != null) put("start_cfi", session.startCfi) else putNull("start_cfi")
            if (session.endCfi != null) put("end_cfi", session.endCfi) else putNull("end_cfi")
            if (session.startFraction != null) put("start_fraction", session.startFraction) else putNull("start_fraction")
            if (session.endFraction != null) put("end_fraction", session.endFraction) else putNull("end_fraction")
            put("fragments_json", encodeFragmentsJson(session.fragments))
            put("coverage_json", encodeCoverageJson(session.coverage))
            put("created_at", session.createdAtMs)
        }
        db.insertWithOnConflict("device_reading_sessions", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteReadingSession(bookId: String, sessionId: String) = synchronized(lock) {
        helper.writableDatabase.delete(
            "device_reading_sessions",
            "book_id = ? AND id = ?",
            arrayOf(bookId, sessionId),
        )
    }

    fun listReadingCompletions(bookId: String? = null): List<ReadingCompletion> = synchronized(lock) {
        val db = helper.readableDatabase
        val result = mutableListOf<ReadingCompletion>()
        val sql = if (bookId != null) {
            "SELECT book_id, id, completed_at, created_at FROM device_reading_completions WHERE book_id = ? ORDER BY completed_at DESC, id DESC"
        } else {
            "SELECT book_id, id, completed_at, created_at FROM device_reading_completions ORDER BY completed_at DESC, id DESC"
        }
        val args = if (bookId != null) arrayOf(bookId) else null
        db.rawQuery(sql, args).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    ReadingCompletion(
                        bookId = cursor.getString(0),
                        id = cursor.getString(1),
                        completedAt = cursor.getLong(2),
                        createdAt = cursor.getLong(3),
                    ),
                )
            }
        }
        result
    }

    fun saveReadingCompletion(completion: ReadingCompletion) = synchronized(lock) {
        val values = ContentValues().apply {
            put("book_id", completion.bookId)
            put("id", completion.id)
            put("completed_at", completion.completedAt)
            put("created_at", completion.createdAt)
        }
        helper.writableDatabase.insertWithOnConflict(
            "device_reading_completions",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun deleteReadingCompletion(bookId: String, completionId: String) = synchronized(lock) {
        helper.writableDatabase.delete(
            "device_reading_completions",
            "book_id = ? AND id = ?",
            arrayOf(bookId, completionId),
        )
    }

    fun clearBookArchive(bookId: String, scope: String): Boolean = synchronized(lock) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            if (scope != "notes") {
                db.delete("device_reading_sessions", "book_id = ?", arrayOf(bookId))
                db.delete("device_reading_completions", "book_id = ?", arrayOf(bookId))
                if (scope == "time") {
                    val obj = readBookRecordsLocked(db, bookId)
                    if (obj.has("mountedArchiveDurations")) {
                        obj.remove("mountedArchiveDurations")
                        writeBookRecordsLocked(db, bookId, obj)
                    }
                }
            }
            if (scope != "time") {
                db.delete("device_marks", "book_id = ?", arrayOf(bookId))
                db.delete("device_deleted_marks", "book_id = ?", arrayOf(bookId))
                if (scope == "notes") {
                    val obj = readBookRecordsLocked(db, bookId)
                    if (obj.has("review")) {
                        obj.remove("review")
                        writeBookRecordsLocked(db, bookId, obj)
                    }
                } else {
                    db.delete("device_book_records", "book_id = ?", arrayOf(bookId))
                }
            }
            val remaining = listOf("device_marks", "device_reading_sessions", "device_reading_completions").any { table ->
                db.rawQuery("SELECT 1 FROM $table WHERE book_id = ? LIMIT 1", arrayOf(bookId)).use { it.moveToFirst() }
            } || getBookReviewLocked(db, bookId) != null || getMountedArchiveDurationsLocked(db, bookId).isNotEmpty()
            db.setTransactionSuccessful()
            remaining
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Extensible per-book record payload matching iOS `DeviceVault.sqlite` `reading_records.payload`.
     * Houses optional per-book records (`review`, future `mountedArchiveDurations`, etc.) so future
     * fields never require bumping [VaultSqliteHelper.DATABASE_VERSION].
     */
    fun getBookReview(bookId: String): app.bookdock.android.model.DeviceBookReview? = synchronized(lock) {
        getBookReviewLocked(helper.readableDatabase, bookId)
    }

    fun saveBookReview(
        bookId: String,
        review: app.bookdock.android.model.DeviceBookReview?,
        expected: app.bookdock.android.model.DeviceBookReview?,
    ): app.bookdock.android.model.DeviceBookReview? = synchronized(lock) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val payload = readBookRecordsLocked(db, bookId)
            val current = payload.optJSONObject("review")?.let(app.bookdock.android.model.DeviceBookReview::fromJson)
            check(current == expected) { "Review changed concurrently" }
            if (review == null) {
                payload.remove("review")
            } else {
                payload.put("review", review.toJson())
            }
            writeBookRecordsLocked(db, bookId, payload)
            db.setTransactionSuccessful()
            review
        } finally {
            db.endTransaction()
        }
    }

    fun getMountedArchiveDurations(bookId: String): Map<String, Int> = synchronized(lock) {
        getMountedArchiveDurationsLocked(helper.readableDatabase, bookId)
    }

    fun getAllMountedArchiveIds(prefix: String? = null): Set<String> = synchronized(lock) {
        val db = helper.readableDatabase
        val result = mutableSetOf<String>()
        db.rawQuery(
            "SELECT r.payload, b.payload FROM device_book_records r INNER JOIN books b ON b.id = r.book_id WHERE b.pending_import = 0",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                if (JSONObject(cursor.getString(1)).optBoolean("removeReadingData")) continue
                val obj = JSONObject(cursor.getString(0))
                val mounted = obj.optJSONObject("mountedArchiveDurations") ?: continue
                val keys = mounted.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (prefix == null || k.startsWith(prefix)) result.add(k)
                }
            }
        }
        result
    }

    /**
     * Atomically applies an imported archive's marks and cumulative duration to a device book,
     * mirroring iOS `DeviceReadingRecords.applyImportedArchive`.
     */
    fun applyImportedArchive(
        bookId: String,
        entryId: String,
        marks: List<app.bookdock.android.model.ReaderMark>,
        durationSeconds: Int,
    ): Pair<Int, Int> = synchronized(lock) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val currentMarks = mutableListOf<app.bookdock.android.model.ReaderMark>()
            db.rawQuery(
                "SELECT payload FROM device_marks WHERE book_id = ? ORDER BY updated_at DESC, rowid DESC",
                arrayOf(bookId),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    app.bookdock.android.model.ReaderMark.fromJson(JSONObject(cursor.getString(0)))?.let(currentMarks::add)
                }
            }
            val existingIds = currentMarks.map { it.id }.toMutableSet()
            var inserted = 0
            var positioned = 0
            val nextMarks = currentMarks.toMutableList()
            for (mark in marks) {
                if (!existingIds.add(mark.id)) continue
                nextMarks.add(mark)
                inserted += 1
                if (mark.locationAvailable == true && mark.cfiRange?.startsWith("epubcfi(") == true) {
                    positioned += 1
                }
            }
            if (inserted > 0) {
                db.delete("device_marks", "book_id = ?", arrayOf(bookId))
                for (mark in nextMarks) {
                    val values = ContentValues().apply {
                        put("book_id", bookId)
                        put("id", mark.id)
                        put("payload", mark.toJson().toString())
                        put("updated_at", mark.updatedAt ?: mark.createdAt ?: System.currentTimeMillis())
                    }
                    db.insertOrThrow("device_marks", null, values)
                }
            }
            val payload = readBookRecordsLocked(db, bookId)
            val mounted = payload.optJSONObject("mountedArchiveDurations") ?: JSONObject()
            if (recordMountedArchive(mounted, entryId, durationSeconds)) {
                payload.put("mountedArchiveDurations", mounted)
                writeBookRecordsLocked(db, bookId, payload)
            }
            db.setTransactionSuccessful()
            inserted to positioned
        } finally {
            db.endTransaction()
        }
    }

    private fun getMountedArchiveDurationsLocked(db: SQLiteDatabase, bookId: String): Map<String, Int> {
        val mounted = readBookRecordsLocked(db, bookId).optJSONObject("mountedArchiveDurations") ?: return emptyMap()
        return buildMap {
            val keys = mounted.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = mounted.optInt(k, 0)
                if (v > 0) put(k, v)
            }
        }
    }

    private fun getBookReviewLocked(db: SQLiteDatabase, bookId: String): app.bookdock.android.model.DeviceBookReview? =
        readBookRecordsLocked(db, bookId).optJSONObject("review")?.let(app.bookdock.android.model.DeviceBookReview::fromJson)

    private fun readBookRecordsLocked(db: SQLiteDatabase, bookId: String): JSONObject =
        db.rawQuery("SELECT payload FROM device_book_records WHERE book_id = ?", arrayOf(bookId)).use { cursor ->
            if (!cursor.moveToFirst()) JSONObject()
            else runCatching { JSONObject(cursor.getString(0)) }.getOrElse { JSONObject() }
        }

    private fun writeBookRecordsLocked(db: SQLiteDatabase, bookId: String, payload: JSONObject) {
        if (payload.length() == 0) {
            db.delete("device_book_records", "book_id = ?", arrayOf(bookId))
            return
        }
        val values = ContentValues().apply {
            put("book_id", bookId)
            put("payload", payload.toString())
            put("updated_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("device_book_records", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    internal constructor(context: Context, databaseName: String) : this(context, VaultSqliteHelper(context.applicationContext, databaseName))

    companion object {
        const val MAX_COVER_BYTES = 5 * 1024 * 1024

        fun normalizeCoverToJpeg(bytes: ByteArray): ByteArray? {
            if (bytes.isEmpty()) return null
            return try {
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (maxDim / sample > 1600) sample *= 2
                val bitmap = android.graphics.BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample },
                ) ?: return null
                try {
                    for (quality in intArrayOf(88, 75, 60)) {
                        val out = java.io.ByteArrayOutputStream()
                        if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, out)) {
                            return null
                        }
                        val encoded = out.toByteArray()
                        if (encoded.isNotEmpty() && encoded.size <= MAX_COVER_BYTES) {
                            return encoded
                        }
                    }
                    null
                } finally {
                    bitmap.recycle()
                }
            } catch (_: Exception) {
                null
            }
        }

        fun encodeBook(book: DeviceBook): JSONObject = JSONObject().apply {
            put("id", book.id)
            put("title", book.title)
            put("authors", JSONArray(book.authors))
            put("format", book.format)
            put("fileName", book.fileName)
            put("fileSize", book.fileSize)
            put("contentRevision", book.contentRevision)
            put("hasCover", book.hasCover)
            put("addedAtMs", book.addedAtMs)
            if (book.lastReadAtMs != null) put("lastReadAtMs", book.lastReadAtMs)
            book.trashExpiresAtMs?.let { put("trashExpiresAtMs", it) }
            if (book.removeReadingData) put("removeReadingData", true)
            if (book.deletedAtMs != null) put("deletedAtMs", book.deletedAtMs)
            put("progressPercent", book.progressPercent)
            if (book.readStatus != null) put("readStatus", book.readStatus)
            put("pinned", book.pinned)
            put("hidden", book.hidden)
            book.fileMetadata?.let { meta ->
                put("fileMetadata", encodeMetadata(meta))
            }
            book.editedMetadata?.let { meta ->
                put("editedMetadata", encodeMetadata(meta))
            }
            if (book.coverPaletteId != null) put("coverPaletteId", book.coverPaletteId)
            if (book.coverRevision != 0L) put("coverRevision", book.coverRevision)
        }

        internal fun encodeMetadata(meta: DeviceBookMetadata): JSONObject = JSONObject().apply {
            if (meta.title != null) put("title", meta.title)
            put("authors", JSONArray(meta.authors))
            put("subjects", JSONArray(meta.subjects))
            if (meta.description != null) put("description", meta.description)
            if (meta.language != null) put("language", meta.language)
            if (meta.publisher != null) put("publisher", meta.publisher)
            if (meta.published != null) put("published", meta.published)
            if (meta.isbn != null) put("isbn", meta.isbn)
            if (meta.series != null) put("series", meta.series)
            if (meta.seriesIndex != null) put("seriesIndex", meta.seriesIndex)
        }

        fun decodeBook(raw: String): DeviceBook? = try {
            val obj = JSONObject(raw)
            val authorsArray = obj.optJSONArray("authors")
            val authors = buildList {
                if (authorsArray != null) {
                    for (i in 0 until authorsArray.length()) {
                        val value = authorsArray.optString(i)
                        if (value.isNotBlank()) add(value)
                    }
                }
            }
            val fileMetadata = obj.optJSONObject("fileMetadata")?.let(::decodeDeviceBookMetadata)
            val editedMetadata = obj.optJSONObject("editedMetadata")?.let(::decodeDeviceBookMetadata)
            DeviceBook(
                id = obj.getString("id"),
                title = obj.getString("title"),
                authors = authors,
                format = obj.optString("format", "epub"),
                fileName = obj.optString("fileName", ""),
                fileSize = obj.optLong("fileSize", 0L),
                contentRevision = obj.optString("contentRevision", "initial"),
                hasCover = obj.optBoolean("hasCover", false),
                addedAtMs = obj.optLong("addedAtMs", 0L),
                lastReadAtMs = if (obj.has("lastReadAtMs") && !obj.isNull("lastReadAtMs")) obj.getLong("lastReadAtMs") else null,
                trashExpiresAtMs = obj.optLong("trashExpiresAtMs").takeIf { it > 0L },
                removeReadingData = obj.optBoolean("removeReadingData"),
                deletedAtMs = if (obj.has("deletedAtMs") && !obj.isNull("deletedAtMs")) obj.getLong("deletedAtMs") else null,
                progressPercent = obj.optDouble("progressPercent", 0.0),
                readStatus = if (obj.has("readStatus") && !obj.isNull("readStatus")) {
                    obj.optString("readStatus").takeIf { it.isNotBlank() }
                } else {
                    null
                },
                pinned = obj.optBoolean("pinned", false),
                hidden = obj.optBoolean("hidden", false),
                fileMetadata = fileMetadata,
                editedMetadata = editedMetadata,
                coverPaletteId = if (obj.has("coverPaletteId") && !obj.isNull("coverPaletteId")) {
                    obj.optString("coverPaletteId").takeIf { it.isNotBlank() }
                } else {
                    null
                },
                coverRevision = obj.optLong("coverRevision", 0L),
            )
        } catch (_: Exception) {
            null
        }
    }
}

internal class VaultSqliteHelper(context: Context, databaseName: String = "DeviceVault.sqlite") :
    SQLiteOpenHelper(context, databaseName, null, DATABASE_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE books (
                id TEXT PRIMARY KEY NOT NULL,
                payload TEXT NOT NULL,
                trashed INTEGER NOT NULL,
                removed INTEGER NOT NULL,
                pending_import INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE device_progress (
                book_id TEXT NOT NULL,
                revision_id TEXT NOT NULL,
                cfi TEXT,
                fraction REAL,
                chapter TEXT,
                chapter_href TEXT,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (book_id, revision_id)
            )
            """.trimIndent()
        )
        createAnnotationTables(db)
        createArchiveTables(db)
        createBookRecordsTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createAnnotationTables(db)
        }
        if (oldVersion < 3) {
            createArchiveTables(db)
        }
        if (oldVersion < 4) {
            createBookRecordsTable(db)
        }
    }

    private fun createBookRecordsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS device_book_records (
                book_id TEXT PRIMARY KEY NOT NULL,
                payload TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun createArchiveTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS device_reading_sessions (
                book_id TEXT NOT NULL,
                id TEXT NOT NULL,
                source TEXT NOT NULL,
                date TEXT NOT NULL,
                started_at INTEGER,
                ended_at INTEGER,
                duration_seconds INTEGER NOT NULL,
                timezone TEXT NOT NULL,
                revision_id TEXT,
                start_cfi TEXT,
                end_cfi TEXT,
                start_fraction REAL,
                end_fraction REAL,
                fragments_json TEXT,
                coverage_json TEXT,
                created_at INTEGER NOT NULL,
                PRIMARY KEY (book_id, id)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS idx_device_reading_sessions_date
            ON device_reading_sessions (date, book_id)
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS device_reading_completions (
                book_id TEXT NOT NULL,
                id TEXT NOT NULL,
                completed_at INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                PRIMARY KEY (book_id, id)
            )
            """.trimIndent()
        )
    }

    private fun createAnnotationTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS device_marks (
                book_id TEXT NOT NULL,
                id TEXT NOT NULL,
                payload TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (book_id, id)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS device_deleted_marks (
                book_id TEXT NOT NULL,
                receipt_id TEXT NOT NULL,
                batch_receipt_id TEXT,
                payload TEXT NOT NULL,
                expires_at INTEGER NOT NULL,
                PRIMARY KEY (book_id, receipt_id)
            )
            """.trimIndent()
        )
    }

    companion object {
        const val DATABASE_VERSION = 4
    }
}
