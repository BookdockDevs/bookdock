package app.bookdock.android.ui.reader

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import app.bookdock.android.model.ReaderChapter
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class NoteChapterGroup(val id: String, val title: String, val items: List<ReaderMark>)

private val cfiAssertion = Regex("""\[(?:\^.|[^\]])*\]""")
private val cfiNumber = Regex("""\d+(?:\.\d+)?""")

private data class MarkPosition(val start: List<Double>, val end: List<Double>) {
    val spine: Int? get() = start.getOrNull(1)
        ?.takeIf { start.first() == 6.0 && it > 0 && it.toInt().toDouble() == it }?.toInt()?.div(2)
}

private fun position(mark: ReaderMark): MarkPosition {
    val cfi = mark.cfiRange ?: mark.cfiAnchor.orEmpty()
    if (!cfi.startsWith("epubcfi(") || !cfi.endsWith(')')) return MarkPosition(emptyList(), emptyList())
    val parts = cfi.removePrefix("epubcfi(").dropLast(1).replace(cfiAssertion, "").split(',')
    val prefix = parts.first()
    fun steps(value: String) = cfiNumber.findAll(value).map { it.value.toDouble() }.toList()
    return if (parts.size == 3) MarkPosition(steps(prefix + parts[1]), steps(prefix + parts[2]))
    else MarkPosition(steps(prefix), steps(prefix))
}

private fun compareSteps(left: List<Double>, right: List<Double>): Int {
    for (index in 0 until minOf(left.size, right.size)) {
        val difference = left[index].compareTo(right[index])
        if (difference != 0) return difference
    }
    return left.size.compareTo(right.size)
}

internal fun groupMarksByChapter(
    marks: List<ReaderMark>,
    chapters: List<ReaderChapter>,
    reversed: Boolean,
    ungroupedTitle: String,
): List<NoteChapterGroup> {
    val indices = chapters.indices
    val byHref = indices.groupBy { chapters[it].href.trim() }.filterKeys(String::isNotBlank)
    val byTitle = indices.groupBy { chapters[it].title.trim() }.filterKeys(String::isNotBlank)
    val byBaseHref = indices.groupBy { chapters[it].href.trim().substringBefore('#') }.filterKeys(String::isNotBlank)
    val positions = marks.associate { it.id to position(it) }
    val direction = if (reversed) -1 else 1
    val markOrder = Comparator<ReaderMark> { left, right ->
        val a = positions.getValue(left.id)
        val b = positions.getValue(right.id)
        val byStart = compareSteps(a.start, b.start)
        val byEnd = compareSteps(a.end, b.end)
        val byLocator = (left.importLocator?.toDoubleOrNull() ?: Double.POSITIVE_INFINITY)
            .compareTo(right.importLocator?.toDoubleOrNull() ?: Double.POSITIVE_INFINITY)
        val byTime = (left.createdAt ?: 0L).compareTo(right.createdAt ?: 0L)
        direction * (listOf(byStart, byEnd, byLocator, byTime).firstOrNull { it != 0 } ?: left.id.compareTo(right.id))
    }
    data class ChapterKey(val index: Int?, val fallback: String)
    val groups = marks.groupBy { mark ->
        val href = mark.chapterHref?.trim().orEmpty()
        val title = mark.chapter?.trim().orEmpty()
        val index = byHref[href]?.firstOrNull()
            ?: byTitle[title]?.firstOrNull()
            ?: byBaseHref[href.substringBefore('#')]?.singleOrNull()
        if (index != null) ChapterKey(index, "")
        else ChapterKey(null, if (title.isEmpty() && href.isNotEmpty()) "href:$href" else "title:$title")
    }
    val sourceOrder = groups.mapValues { (_, entries) ->
        entries.mapNotNull { it.importChapterIndex }.minOrNull()
            ?: entries.mapNotNull { positions.getValue(it.id).spine }.minOrNull()
    }
    fun compareRank(a: Int?, b: Int?): Int = when {
        a == null -> if (b == null) 0 else 1
        b == null -> -1
        else -> direction * a.compareTo(b)
    }
    return groups.keys.sortedWith { a, b ->
        val toc = compareRank(a.index, b.index)
        val source = compareRank(sourceOrder[a], sourceOrder[b])
        listOf(toc, source).firstOrNull { it != 0 } ?: direction * a.fallback.compareTo(b.fallback)
    }.map { key ->
        val entries = groups.getValue(key)
        val title = key.index?.let { chapters[it].title.trim().takeIf(String::isNotBlank) }
            ?: entries.firstNotNullOfOrNull { it.chapter?.trim()?.takeIf(String::isNotBlank) }
            ?: ungroupedTitle
        NoteChapterGroup("${key.index}:${key.fallback}", title, entries.sortedWith(markOrder))
    }
}

internal enum class NotesExportFormat(val label: String?, val suffix: String, val mime: String) {
    MARKDOWN("Markdown", "md", "text/markdown"),
    TEXT(null, "txt", "text/plain"),
    JSON("JSON", "json", "application/json"),
    CSV("CSV", "csv", "text/csv"),
}

internal fun notesExportPayload(bookTitle: String, marks: List<ReaderMark>, now: Long): JSONObject {
    fun rows(type: ReaderMarkType) = JSONArray().apply {
        for (mark in marks.filter { it.type == type }) {
            put(JSONObject().apply {
                put("id", mark.id)
                put("chapter", mark.chapter ?: JSONObject.NULL)
                put("chapterHref", mark.chapterHref ?: JSONObject.NULL)
                put("createdAt", mark.createdAt ?: now)
                put("updatedAt", mark.updatedAt ?: now)
                if (type == ReaderMarkType.BOOKMARK) {
                    put("cfi", mark.cfiAnchor ?: mark.cfiRange ?: JSONObject.NULL)
                    put("title", mark.text)
                    put("contextText", mark.contextText ?: JSONObject.NULL)
                } else {
                    put("cfiRange", mark.cfiRange ?: JSONObject.NULL)
                    put("cfiAnchor", mark.cfiAnchor ?: JSONObject.NULL)
                    put("style", mark.style)
                    put("color", mark.color)
                    put("text", mark.text)
                    if (type == ReaderMarkType.NOTE) {
                        put("note", mark.note ?: JSONObject.NULL)
                        put("visibility", mark.visibility?.rawValue ?: "private")
                        put("editedAt", mark.updatedAt ?: JSONObject.NULL)
                    }
                }
            })
        }
    }
    return JSONObject().apply {
        put("version", 1)
        put("kind", "bookdock-data-export")
        put("scope", "notes")
        put("exportedAt", now)
        put("reviews", JSONArray())
        put("books", JSONArray().put(JSONObject().apply {
            put("bookId", "")
            put("title", bookTitle)
            put("author", JSONObject.NULL)
            put("bookmarks", rows(ReaderMarkType.BOOKMARK))
            put("highlights", rows(ReaderMarkType.HIGHLIGHT))
            put("ideas", rows(ReaderMarkType.NOTE))
        }))
    }
}

internal suspend fun shareNotesFile(context: Context, content: String, format: NotesExportFormat) {
    val file = withContext(Dispatchers.IO) {
        val root = File(context.cacheDir, "note-exports")
        val now = System.currentTimeMillis()
        root.listFiles()?.filter { now - it.lastModified() > 24 * 60 * 60 * 1000L }?.forEach { old ->
            old.listFiles()?.forEach(File::delete)
            old.delete()
        }
        val directory = File(root, UUID.randomUUID().toString()).apply { mkdirs() }
        File(directory, "bookdock-notes.${format.suffix}").apply { writeText(content) }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.note-exports", file)
    val share = Intent(Intent.ACTION_SEND).apply {
        type = format.mime
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(share, null))
}
