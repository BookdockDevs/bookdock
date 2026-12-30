package app.bookdock.android.data.device

import app.bookdock.android.model.ArchiveExportFormat
import app.bookdock.android.model.ArchiveScope
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.DeviceBookReview
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReadingSession
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure archive export builder mirroring iOS `ArchiveTransfer.swift` (`bookdock-data-export` v1).
 */
object ArchiveTransfer {
    fun buildDeviceExportJson(
        books: List<DeviceBook>,
        importedEntries: List<DeviceHistoryImport.Entry>,
        marksForBook: (String) -> List<ReaderMark>,
        reviewForBook: (String) -> DeviceBookReview?,
        sessionsForBook: (String) -> List<ReadingSession>,
        scope: ArchiveScope,
        bookId: String? = null,
        importedId: String? = null,
        mountedForBook: (String) -> Map<String, Int> = { emptyMap() },
        nowMs: Long = System.currentTimeMillis(),
    ): JSONObject {
        require(bookId == null || importedId == null) { "Cannot specify both bookId and importedId" }

        val notesArr = JSONArray()
        val reviewsArr = JSONArray()
        val sessionsArr = JSONArray()
        val factsArr = JSONArray()

        if (importedId == null) {
            val seen = mutableSetOf<String>()
            for (book in books) {
                if (bookId != null && book.id != bookId) continue
                if (!seen.add(book.id)) continue
                val title = book.title
                val author: Any = book.authors.firstOrNull()?.takeIf { it.isNotBlank() } ?: JSONObject.NULL

                if (scope != ArchiveScope.TIME) {
                    val review = reviewForBook(book.id)
                    if (review != null) {
                        reviewsArr.put(JSONObject().apply {
                            put("id", book.id)
                            put("rating", review.rating ?: JSONObject.NULL)
                            put("title", review.title)
                            put("body", review.body)
                            put("bodyFormat", review.bodyFormat.rawValue)
                            put("visibility", "private")
                            put("privateLibraryBookId", book.id)
                            put("sourceLibraryId", JSONObject.NULL)
                            put("sourceLibraryBookId", JSONObject.NULL)
                            put("bookVersionId", book.id)
                            put("workTitle", title)
                            put("workAuthor", author)
                            put("createdAt", review.createdAt)
                            put("updatedAt", review.updatedAt)
                            put("editedAt", if (review.updatedAt > review.createdAt) review.updatedAt else JSONObject.NULL)
                        })
                    }
                    val marks = marksForBook(book.id)
                    if (marks.isNotEmpty()) {
                        notesArr.put(exportNotes(marks, book.id, title, author, book.addedAtMs))
                    }
                }

                if (scope != ArchiveScope.NOTES) {
                    for ((entryId, seconds) in mountedForBook(book.id).toSortedMap()) {
                        if (seconds <= 0) continue
                        factsArr.put(JSONObject().apply {
                            put("archiveId", book.id)
                            put("title", title)
                            put("author", author)
                            put("granularity", "book_total")
                            put("date", JSONObject.NULL)
                            put("durationSeconds", seconds)
                            put("aggregationRole", "reference")
                            put("overlapGroup", JSONObject.NULL)
                            put("source", if (entryId.startsWith("weread:")) "weread" else "legado")
                        })
                    }
                    for (session in sessionsForBook(book.id)) {
                        sessionsArr.put(JSONObject().apply {
                            put("id", session.id)
                            put("bookId", book.id)
                            put("title", title)
                            put("author", author)
                            put("date", session.date)
                            put("durationSeconds", session.durationSeconds)
                            put("source", session.source)
                            put("timezone", session.timezone)
                            put("revisionId", session.revisionId ?: JSONObject.NULL)
                            put("startedAt", session.startedAt ?: JSONObject.NULL)
                            put("endedAt", session.endedAt ?: JSONObject.NULL)
                            put("startFraction", session.startFraction ?: JSONObject.NULL)
                            put("endFraction", session.endFraction ?: JSONObject.NULL)
                            put("startCfi", session.startCfi ?: JSONObject.NULL)
                            put("endCfi", session.endCfi ?: JSONObject.NULL)
                            put("startChapterIndex", JSONObject.NULL)
                            put("endChapterIndex", JSONObject.NULL)
                            put("wordCount", JSONObject.NULL)
                            val frags = JSONArray()
                            session.fragments.forEach { frags.put(it.toJson()) }
                            put("fragments", frags)
                            val cov = JSONArray()
                            session.coverage.forEach { (s, e) -> cov.put(JSONArray().put(s).put(e)) }
                            put("coverage", cov)
                        })
                        for (bucket in session.buckets()) {
                            factsArr.put(JSONObject().apply {
                                put("archiveId", book.id)
                                put("title", title)
                                put("author", author)
                                put("granularity", "book_day")
                                put("date", bucket.date)
                                put("durationSeconds", bucket.durationSeconds)
                                put("aggregationRole", "additive")
                                put("overlapGroup", JSONObject.NULL)
                                put("source", "native")
                            })
                        }
                    }
                }
            }
        }

        if (bookId == null) {
            val selected = importedEntries.filter { importedId == null || it.id == importedId }
            if (importedId != null && selected.isEmpty()) {
                throw IllegalStateException("Imported archive entry not found")
            }
            for (entry in selected) {
                val author: Any = entry.author?.takeIf { it.isNotBlank() } ?: JSONObject.NULL
                if (scope != ArchiveScope.TIME && entry.marks.isNotEmpty()) {
                    notesArr.put(exportNotes(entry.marks, entry.id, entry.title, author, 0L))
                }
                if (scope != ArchiveScope.NOTES) {
                    for (fact in entry.time.values.sortedBy { it.seconds }) {
                        factsArr.put(JSONObject().apply {
                            put("archiveId", entry.id)
                            put("title", entry.title)
                            put("author", author)
                            put("granularity", "book_total")
                            put("date", JSONObject.NULL)
                            put("durationSeconds", fact.seconds)
                            put("aggregationRole", "additive")
                            put("overlapGroup", JSONObject.NULL)
                            put("source", if (entry.isImportedFromWeRead) "weread" else "legado")
                        })
                    }
                }
            }
        }

        return JSONObject().apply {
            put("version", 1)
            put("kind", "bookdock-data-export")
            put("scope", scope.rawValue)
            put("exportedAt", nowMs)
            if (scope != ArchiveScope.TIME) {
                put("books", notesArr)
                put("reviews", reviewsArr)
            }
            if (scope != ArchiveScope.NOTES) {
                put("sessions", sessionsArr)
                put("durationFacts", factsArr)
            }
        }
    }

    fun exportNotes(
        marks: List<ReaderMark>,
        bookId: String,
        title: String,
        author: Any,
        fallbackDate: Long,
    ): JSONObject {
        val group = JSONObject().apply {
            put("bookId", bookId)
            put("title", title)
            put("author", author)
        }
        val mapping = listOf(
            ReaderMarkType.BOOKMARK to "bookmarks",
            ReaderMarkType.HIGHLIGHT to "highlights",
            ReaderMarkType.NOTE to "ideas",
        )
        for ((kind, key) in mapping) {
            val arr = JSONArray()
            marks.filter { it.type == kind }.forEach { mark ->
                arr.put(JSONObject().apply {
                    put("id", mark.id)
                    put("chapter", mark.chapter ?: JSONObject.NULL)
                    put("chapterHref", mark.chapterHref ?: JSONObject.NULL)
                    put("createdAt", mark.createdAt ?: fallbackDate)
                    put("updatedAt", mark.updatedAt ?: fallbackDate)
                    if (kind == ReaderMarkType.BOOKMARK) {
                        put("cfi", (mark.cfiAnchor ?: mark.cfiRange) ?: JSONObject.NULL)
                        put("contextText", mark.contextText ?: JSONObject.NULL)
                        put("title", mark.text)
                    } else {
                        put("cfiRange", mark.cfiRange ?: JSONObject.NULL)
                        put("cfiAnchor", mark.cfiAnchor ?: JSONObject.NULL)
                        put("color", mark.color)
                        put("style", mark.style)
                        put("text", mark.text)
                        if (kind == ReaderMarkType.NOTE) {
                            put("visibility", mark.visibility?.rawValue ?: "private")
                            put("note", mark.note ?: JSONObject.NULL)
                            put("editedAt", mark.updatedAt ?: JSONObject.NULL)
                        }
                    }
                })
            }
            group.put(key, arr)
        }
        return group
    }

    suspend fun writeExportFile(
        cacheDir: File,
        jsonPayload: JSONObject,
        scope: ArchiveScope,
        format: ArchiveExportFormat,
        language: String,
        formatViaBridge: suspend (dataJson: String, formatWire: String, language: String) -> Pair<String, String>,
    ): Pair<File, String> {
        val (text, suffix) = if (format == ArchiveExportFormat.JSON) {
            jsonPayload.toString(2) to "json"
        } else {
            formatViaBridge(jsonPayload.toString(), format.rawValue, language)
        }
        val dir = File(cacheDir, "archive-export-${UUID.randomUUID()}").apply { mkdirs() }
        val name = "bookdock-${scope.rawValue}.$suffix"
        val file = File(dir, name)
        file.writeText(text, Charsets.UTF_8)
        return file to name
    }
}
