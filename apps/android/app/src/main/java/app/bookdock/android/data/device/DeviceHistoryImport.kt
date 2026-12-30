package app.bookdock.android.data.device

import app.bookdock.android.model.ArchiveScope
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.sha256Hex
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists device-local imported reading history (Legado backups and device-side WeRead imports)
 * in `ReadingImports/legado.json`, matching iOS `DeviceHistoryImport.swift`.
 */
class DeviceHistoryImport(private val file: File) {
    data class UndatedTime(
        val seconds: Int,
        val lastReadAt: Long? = null,
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("seconds", seconds)
            if (lastReadAt != null) put("lastReadAt", lastReadAt) else put("lastReadAt", JSONObject.NULL)
        }

        companion object {
            fun fromJson(obj: JSONObject): UndatedTime = UndatedTime(
                seconds = obj.optInt("seconds", 0),
                lastReadAt = if (obj.has("lastReadAt") && !obj.isNull("lastReadAt")) obj.optLong("lastReadAt") else null,
            )
        }
    }

    data class Entry(
        val id: String,
        val title: String,
        val author: String? = null,
        val marks: List<ReaderMark> = emptyList(),
        val time: Map<String, UndatedTime> = emptyMap(),
    ) {
        val durationSeconds: Int get() = time.values.sumOf { it.seconds }

        val lastActivityAt: Long?
            get() {
                val times = marks.mapNotNull { it.createdAt } + time.values.mapNotNull { it.lastReadAt }
                return times.maxOrNull()
            }

        val isImportedFromWeRead: Boolean get() = id.startsWith("weread:")

        fun toJson(): JSONObject = JSONObject().apply {
            put("id", id)
            put("title", title)
            if (!author.isNullOrBlank()) put("author", author) else put("author", JSONObject.NULL)
            val marksArr = JSONArray()
            marks.forEach { marksArr.put(it.toJson()) }
            put("marks", marksArr)
            val timeObj = JSONObject()
            time.forEach { (k, v) -> timeObj.put(k, v.toJson()) }
            put("time", timeObj)
        }

        companion object {
            fun fromJson(obj: JSONObject): Entry? {
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
                val title = obj.optString("title").takeIf { it.isNotBlank() } ?: return null
                val author = if (obj.has("author") && !obj.isNull("author")) {
                    obj.optString("author").takeIf { it.isNotBlank() }
                } else null
                val marksArr = obj.optJSONArray("marks") ?: JSONArray()
                val marks = buildList {
                    for (i in 0 until marksArr.length()) {
                        marksArr.optJSONObject(i)?.let(ReaderMark::fromJson)?.let(::add)
                    }
                }
                val timeObj = obj.optJSONObject("time")
                val timeMap = buildMap {
                    if (timeObj != null) {
                        val keys = timeObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            timeObj.optJSONObject(k)?.let { put(k, UndatedTime.fromJson(it)) }
                        }
                    }
                }
                return Entry(id = id, title = title, author = author, marks = marks, time = timeMap)
            }
        }
    }

    data class Preview(
        val entries: List<Entry>,
        val skipped: Int,
    )

    private val lock = Any()

    fun entries(): List<Entry> = synchronized(lock) {
        loadLocked()
    }

    fun apply(preview: Preview, selectedIds: Set<String>, scope: ArchiveScope): Int = synchronized(lock) {
        val validIds = preview.entries.map { it.id }.toSet()
        require(selectedIds.all { it in validIds }) { "Invalid imported entry selection" }
        val saved = loadLocked().associateBy { it.id }.toMutableMap()
        val timeOwners = mutableMapOf<String, String>()
        for (entry in saved.values) {
            for (timeId in entry.time.keys) {
                if (timeId !in timeOwners) timeOwners[timeId] = entry.id
            }
        }
        var changes = 0
        for (proposed in preview.entries) {
            if (proposed.id !in selectedIds) continue
            val original = saved[proposed.id]
            var current = original ?: Entry(id = proposed.id, title = proposed.title, author = proposed.author)
            if (scope != ArchiveScope.TIME) {
                val marksById = current.marks.associateBy { it.id }.toMutableMap()
                for (mark in proposed.marks) {
                    if (mark.id !in marksById) marksById[mark.id] = mark
                }
                val sortedMarks = marksById.values.sortedWith(
                    compareByDescending<ReaderMark> { it.createdAt ?: 0L }.thenByDescending { it.id },
                )
                current = current.copy(marks = sortedMarks)
            }
            if (scope != ArchiveScope.NOTES) {
                val nextTime = current.time.toMutableMap()
                for ((timeId, incoming) in proposed.time) {
                    // A backup is a cumulative snapshot per source device, never an additional session.
                    val priorOwner = timeOwners.put(timeId, proposed.id)
                    val previous = priorOwner?.let { saved[it]?.time?.get(timeId) }
                    if (priorOwner != null && priorOwner != proposed.id) {
                        val old = saved[priorOwner]
                        if (old != null) {
                            val remainingTime = old.time.filterKeys { it != timeId }
                            val updatedOld = old.copy(time = remainingTime)
                            if (updatedOld.marks.isEmpty() && updatedOld.time.isEmpty()) {
                                saved.remove(priorOwner)
                            } else {
                                saved[priorOwner] = updatedOld
                            }
                        }
                    }
                    val mergedSeconds = maxOf(previous?.seconds ?: 0, incoming.seconds)
                    val mergedLastReadAt = listOfNotNull(previous?.lastReadAt, incoming.lastReadAt).maxOrNull()
                    nextTime[timeId] = UndatedTime(seconds = mergedSeconds, lastReadAt = mergedLastReadAt)
                }
                current = current.copy(time = nextTime)
            }
            if (current != original && (current.marks.isNotEmpty() || current.time.isNotEmpty())) {
                saved[proposed.id] = current
                changes += 1
            }
        }
        if (changes > 0) writeLocked(saved.values.toList())
        changes
    }

    fun removeEntry(id: String): Boolean = synchronized(lock) {
        val current = loadLocked().toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return false
        current.removeAt(idx)
        writeLocked(current)
        true
    }

    fun clear(id: String, scope: ArchiveScope): Boolean = synchronized(lock) {
        val current = loadLocked().toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return false
        var entry = current[idx]
        if (scope != ArchiveScope.TIME) entry = entry.copy(marks = emptyList())
        if (scope != ArchiveScope.NOTES) entry = entry.copy(time = emptyMap())
        val remaining = entry.marks.isNotEmpty() || entry.time.isNotEmpty()
        if (remaining) current[idx] = entry else current.removeAt(idx)
        writeLocked(current)
        remaining
    }

    private fun loadLocked(): List<Entry> {
        if (!file.isFile) return emptyList()
        val raw = file.readText(Charsets.UTF_8)
        val arr = JSONArray(raw)
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let(Entry::fromJson)?.let(::add)
            }
        }
    }

    private fun writeLocked(entries: List<Entry>) {
        file.parentFile?.mkdirs()
        val sorted = entries.sortedWith(
            compareByDescending<Entry> { it.lastActivityAt ?: 0L }.thenByDescending { it.id },
        )
        val arr = JSONArray()
        sorted.forEach { arr.put(it.toJson()) }
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(arr.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    companion object {
        fun defaultFile(filesDir: File): File = File(File(filesDir, "ReadingImports"), "legado.json")

        fun hashParts(parts: List<String>): String = sha256Hex(parts.joinToString("\u0000"))

        /** Converts the JSON result of `BookDockDomain.legadoPreview` into a [Preview], matching iOS. */
        fun buildLegadoPreview(previewJson: JSONObject): Preview {
            fun id(parts: List<String>): String = "legado:" + hashParts(parts)
            val booksArr = previewJson.optJSONArray("books") ?: JSONArray()
            val entries = linkedMapOf<String, Entry>()
            for (i in 0 until booksArr.length()) {
                val b = booksArr.optJSONObject(i) ?: continue
                val key = b.optString("key").takeIf { it.isNotBlank() } ?: continue
                val title = b.optString("title")
                val author = b.optString("author").takeIf { it.isNotBlank() }
                val sourceTitle = b.optString("sourceTitle")
                val sourceAuthor = b.optString("sourceAuthor")
                val unattributed = if (b.has("unattributed") && !b.isNull("unattributed")) {
                    b.optString("unattributed").takeIf { it.isNotEmpty() }
                } else null
                val entryId = if (unattributed != null) {
                    id(listOf("unattributed", unattributed.take(2_000)))
                } else {
                    id(listOf("book", sourceTitle.take(2_000), sourceAuthor.take(2_000)))
                }
                entries[key] = Entry(id = entryId, title = title, author = author)
            }

            val notesArr = previewJson.optJSONArray("notes") ?: JSONArray()
            val marksByBook = mutableMapOf<String, MutableList<ReaderMark>>()
            for (i in 0 until notesArr.length()) {
                val n = notesArr.optJSONObject(i) ?: continue
                val bookKey = n.optString("book")
                val entry = entries[bookKey] ?: continue
                val time = n.optLong("time", 0L)
                val text = n.optString("text")
                val note = if (n.has("note") && !n.isNull("note")) n.optString("note") else null
                val chapter = if (n.has("chapter") && !n.isNull("chapter")) n.optString("chapter").takeIf { it.isNotBlank() } else null
                val chapterIndex = if (n.has("chapterIndex") && !n.isNull("chapterIndex")) n.optInt("chapterIndex") else null
                val markId = id(listOf("annotation", entry.id, time.toString()))
                val mark = ReaderMark(
                    id = markId,
                    type = if (note == null) ReaderMarkType.HIGHLIGHT else ReaderMarkType.NOTE,
                    cfiRange = null,
                    text = text,
                    note = note,
                    chapter = chapter,
                    style = if (note == null) "highlight" else "underline",
                    color = "yellow",
                    locationAvailable = false,
                    createdAt = time,
                    updatedAt = time,
                    importChapterIndex = chapterIndex,
                )
                marksByBook.getOrPut(bookKey) { mutableListOf() }.add(mark)
            }

            val durationsArr = previewJson.optJSONArray("durations") ?: JSONArray()
            val timeByBook = mutableMapOf<String, MutableMap<String, UndatedTime>>()
            for (i in 0 until durationsArr.length()) {
                val d = durationsArr.optJSONObject(i) ?: continue
                val bookKey = d.optString("book")
                val device = d.optString("device")
                val sourceTitle = d.optString("sourceTitle")
                val lastReadAt = if (d.has("lastReadAt") && !d.isNull("lastReadAt")) d.optLong("lastReadAt") else null
                val seconds = d.optInt("seconds", 0)
                val timeId = id(listOf("duration", device.take(2_000), sourceTitle.take(2_000)))
                timeByBook.getOrPut(bookKey) { mutableMapOf() }[timeId] = UndatedTime(seconds = seconds, lastReadAt = lastReadAt)
            }

            val issuesArr = previewJson.optJSONArray("issues") ?: JSONArray()
            var skipped = 0
            for (i in 0 until issuesArr.length()) {
                skipped += issuesArr.optJSONObject(i)?.optInt("count", 0) ?: 0
            }

            val merged = entries.mapNotNull { (key, base) ->
                val marks = marksByBook[key].orEmpty()
                val time = timeByBook[key].orEmpty()
                if (marks.isEmpty() && time.isEmpty()) null
                else base.copy(marks = marks, time = time)
            }.sortedWith(
                compareByDescending<Entry> { it.lastActivityAt ?: 0L }.thenByDescending { it.id },
            )
            return Preview(entries = merged, skipped = skipped)
        }
    }
}
