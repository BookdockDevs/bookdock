package app.bookdock.android.model

import org.json.JSONArray
import org.json.JSONObject

/** Lightweight review row projected by `projectReview` on `/archive/books/:bookVersionId`. */
data class ArchiveReviewItem(
    val id: String,
    val title: String? = null,
    val body: String = "",
    val rating: Double? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val own: Boolean = true,
    val canDelete: Boolean = false,
) {
    companion object {
        fun fromJson(obj: JSONObject): ArchiveReviewItem? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            fun str(key: String): String? = if (obj.has(key) && !obj.isNull(key)) obj.optString(key).takeIf { it.isNotBlank() } else null
            return ArchiveReviewItem(
                id = id,
                title = str("title"),
                body = if (obj.has("body") && !obj.isNull("body")) obj.optString("body", "") else "",
                rating = if (obj.has("rating") && !obj.isNull("rating")) obj.optDouble("rating") else null,
                createdAt = obj.optLong("createdAt", 0L),
                updatedAt = obj.optLong("updatedAt", 0L),
                own = obj.optBoolean("own", true),
                canDelete = obj.optBoolean("canDelete", obj.optBoolean("own", true)),
            )
        }
    }
}

data class ArchiveBookRecordsPage(
    val marks: List<ReaderMark>,
    val reviews: List<ArchiveReviewItem>,
    val total: Int,
    val hasMore: Boolean,
) {
    companion object {
        fun fromJson(data: JSONObject): ArchiveBookRecordsPage {
            val marks = buildList {
                val arr = data.optJSONArray("annotations") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    ReaderMark.fromJson(obj)?.let(::add)
                }
            }
            val reviews = buildList {
                val arr = data.optJSONArray("reviews") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    ArchiveReviewItem.fromJson(obj)?.let(::add)
                }
            }
            val page = data.optJSONObject("page")
            val total = page?.optInt("total", marks.size + reviews.size) ?: (marks.size + reviews.size)
            val hasMore = page?.optBoolean("hasMore", false) ?: false
            return ArchiveBookRecordsPage(marks = marks, reviews = reviews, total = total, hasMore = hasMore)
        }
    }
}

/** Identity and display metadata for an archive detail page, independent of LibraryBookItem lookup. */
data class BookArchiveTarget(
    val bookId: String,
    val isDevice: Boolean,
    val title: String,
    val author: String = "",
    val accountScope: String? = null,
    val imported: Boolean = false,
    val coverUrl: String? = null,
    val referenceDurationSeconds: Int = 0,
    val sourceAvailable: Boolean = true,
) : java.io.Serializable {
    val stableId: String get() = (if (isDevice) "device:" else "server:") + bookId

    companion object {
        fun fromLibraryItem(item: LibraryBookItem): BookArchiveTarget = BookArchiveTarget(
            bookId = when (item) {
                is LibraryBookItem.Device -> item.book.id
                is LibraryBookItem.Server -> item.book.id
            },
            isDevice = item is LibraryBookItem.Device,
            title = item.title,
            author = item.authorNames.joinToString("、"),
        )

        fun fromStat(stat: ArchiveBookStat): BookArchiveTarget = BookArchiveTarget(
            bookId = stat.bookId,
            isDevice = stat.isDevice,
            title = stat.title,
            author = stat.author,
            imported = stat.imported,
            coverUrl = stat.coverUrl,
            referenceDurationSeconds = stat.referenceDurationSeconds,
            sourceAvailable = !stat.imported,
        )
    }
}

/**
 * Standalone Markdown / plain-text / CSV / JSON notes exporter for screens without a reader WebView.
 * Consumes the same `notesExportPayload` JSON produced for `NotesExportFormat`.
 */
fun formatStandaloneNotesExport(payload: JSONObject, formatWire: String, english: Boolean): String {
    if (formatWire == "json") return payload.toString(2)
    val bookObj = payload.optJSONArray("books")?.optJSONObject(0)
    val bookTitle = bookObj?.optString("title")?.takeIf { it.isNotBlank() } ?: (if (english) "Untitled" else "未命名")
    val bookmarks = bookObj?.optJSONArray("bookmarks") ?: JSONArray()
    val highlights = bookObj?.optJSONArray("highlights") ?: JSONArray()
    val ideas = bookObj?.optJSONArray("ideas") ?: JSONArray()

    fun str(row: JSONObject, key: String): String? =
        if (row.has(key) && !row.isNull(key)) row.optString(key).takeIf { it.isNotBlank() } else null

    if (formatWire == "csv") {
        fun esc(s: String?): String = "\"" + (s ?: "").replace("\"", "\"\"") + "\""
        val header = listOf("type", "title_or_excerpt", "note", "chapter", "createdAt")
        val lines = mutableListOf(header.joinToString(","))
        fun appendType(label: String, arr: JSONArray) {
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val excerpt = if (label == "bookmark") str(r, "title") ?: "" else str(r, "text") ?: ""
                val note = str(r, "note").orEmpty()
                lines.add(listOf(esc(label), esc(excerpt), esc(note), esc(str(r, "chapter")), (r.optLong("createdAt", 0L) / 1000).toString()).joinToString(","))
            }
        }
        appendType("bookmark", bookmarks)
        appendType("highlight", highlights)
        appendType("idea", ideas)
        return lines.joinToString("\n")
    }

    val sb = StringBuilder()
    val markdown = formatWire == "markdown"
    if (markdown) sb.append("# ").append(bookTitle).append("\n\n")
    else sb.append(bookTitle).append("\n\n")

    fun appendSection(title: String, arr: JSONArray, renderRow: (JSONObject) -> String) {
        if (arr.length() == 0) return
        if (markdown) sb.append("## ").append(title).append("\n\n")
        else sb.append(title).append("\n")
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val text = renderRow(r)
            if (text.isNotBlank()) sb.append(text).append("\n\n")
        }
    }

    val tBookmark = if (english) "Bookmarks" else "书签"
    val tHighlight = if (english) "Highlights" else "划线"
    val tIdea = if (english) "Ideas" else "想法"
    appendSection(tBookmark, bookmarks) { r ->
        val title = str(r, "title").orEmpty()
        val ctx = str(r, "contextText")
        if (markdown) {
            buildString {
                append("- ").append(title)
                if (!ctx.isNullOrBlank()) append("\n  > ").append(ctx.replace("\n", "\n  > "))
            }
        } else {
            if (ctx.isNullOrBlank()) title else "$title\n$ctx"
        }
    }
    appendSection(tHighlight, highlights) { r ->
        val text = str(r, "text").orEmpty()
        if (markdown) "> ${text.replace("\n", "\n> ")}" else text
    }
    appendSection(tIdea, ideas) { r ->
        val text = str(r, "text").orEmpty()
        val note = str(r, "note").orEmpty()
        buildString {
            if (text.isNotBlank()) append(if (markdown) "> ${text.replace("\n", "\n> ")}" else text)
            if (note.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append(note)
            }
        }
    }
    return sb.toString().trimEnd() + "\n"
}
