package app.bookdock.android.data.device

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.DeviceBookMetadata
import app.bookdock.android.model.ReadingProgress
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

internal enum class ImportFileRecovery {
    READY,
    MISSING,
    RETRY,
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
class DeviceVaultDatabase(context: Context) {
    private val appContext = context.applicationContext
    private val helper = VaultSqliteHelper(appContext)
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


    fun bookDirectory(bookId: String): File = File(booksRootDir, bookId)

    fun epubFile(bookId: String): File = File(bookDirectory(bookId), "book.epub")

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
                db.delete("books", "id = ?", arrayOf(book.id))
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
                .thenByDescending { it.lastReadAtMs ?: it.addedAtMs }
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

    fun moveToTrash(bookId: String, clearReadingData: Boolean): DeviceBook? = synchronized(lock) {
        val current = getBook(bookId) ?: return null
        val trashed = current.copy(deletedAtMs = System.currentTimeMillis())
        val db = helper.writableDatabase
        val values = ContentValues().apply {
            put("payload", encodeBook(trashed).toString())
            put("trashed", 1)
        }
        db.update("books", values, "id = ? AND pending_import = 0", arrayOf(bookId))
        if (clearReadingData) {
            db.delete("device_progress", "book_id = ?", arrayOf(bookId))
        }
        trashed
    }

    fun restoreFromTrash(bookId: String): DeviceBook? = synchronized(lock) {
        val current = getBook(bookId, includeTrashed = true) ?: return null
        if (current.deletedAtMs == null) return current
        val restored = current.copy(deletedAtMs = null)
        val db = helper.writableDatabase
        val values = ContentValues().apply {
            put("payload", encodeBook(restored).toString())
            put("trashed", 0)
        }
        db.update("books", values, "id = ? AND pending_import = 0", arrayOf(bookId))
        restored
    }

    fun permanentlyDeleteBook(bookId: String) = deleteBook(bookId, clearReadingData = true)

    fun deleteBook(bookId: String, clearReadingData: Boolean) = synchronized(lock) {
        recoverImports()
        val db = helper.writableDatabase
        db.delete("books", "id = ?", arrayOf(bookId))
        if (clearReadingData) {
            db.delete("device_progress", "book_id = ?", arrayOf(bookId))
        }
        bookDirectory(bookId).deleteRecursively()
        stagingDirectory(bookId).deleteRecursively()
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

    companion object {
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
            if (book.deletedAtMs != null) put("deletedAtMs", book.deletedAtMs)
            put("progressPercent", book.progressPercent)
            put("pinned", book.pinned)
            put("hidden", book.hidden)
            book.fileMetadata?.let { meta ->
                put(
                    "fileMetadata",
                    JSONObject().apply {
                        if (meta.title != null) put("title", meta.title)
                        put("authors", JSONArray(meta.authors))
                        if (meta.description != null) put("description", meta.description)
                        if (meta.language != null) put("language", meta.language)
                        if (meta.publisher != null) put("publisher", meta.publisher)
                        if (meta.published != null) put("published", meta.published)
                        if (meta.isbn != null) put("isbn", meta.isbn)
                        if (meta.series != null) put("series", meta.series)
                        if (meta.seriesIndex != null) put("seriesIndex", meta.seriesIndex)
                    }
                )
            }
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
            val metaObj = obj.optJSONObject("fileMetadata")
            val fileMetadata = metaObj?.let { m ->
                val mAuthors = buildList {
                    val arr = m.optJSONArray("authors")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val value = arr.optString(i)
                            if (value.isNotBlank()) add(value)
                        }
                    }
                }
                DeviceBookMetadata(
                    title = m.optString("title").takeIf { it.isNotBlank() },
                    authors = mAuthors,
                    description = m.optString("description").takeIf { it.isNotBlank() },
                    language = m.optString("language").takeIf { it.isNotBlank() },
                    publisher = m.optString("publisher").takeIf { it.isNotBlank() },
                    published = m.optString("published").takeIf { it.isNotBlank() },
                    isbn = m.optString("isbn").takeIf { it.isNotBlank() },
                    series = m.optString("series").takeIf { it.isNotBlank() },
                    seriesIndex = if (m.has("seriesIndex") && !m.isNull("seriesIndex")) m.optDouble("seriesIndex") else null,
                )
            }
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
                deletedAtMs = if (obj.has("deletedAtMs") && !obj.isNull("deletedAtMs")) obj.getLong("deletedAtMs") else null,
                progressPercent = obj.optDouble("progressPercent", 0.0),
                pinned = obj.optBoolean("pinned", false),
                hidden = obj.optBoolean("hidden", false),
                fileMetadata = fileMetadata,
            )
        } catch (_: Exception) {
            null
        }
    }
}

private class VaultSqliteHelper(context: Context) :
    SQLiteOpenHelper(context, "DeviceVault.sqlite", null, 1) {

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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
}
