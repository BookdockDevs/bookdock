package app.bookdock.android.model

import org.json.JSONArray
import org.json.JSONObject

enum class ArchiveScope(val rawValue: String) {
    ALL("all"),
    TIME("time"),
    NOTES("notes");

    companion object {
        fun fromRaw(raw: String?): ArchiveScope = entries.firstOrNull { it.rawValue == raw } ?: ALL
    }
}

enum class ArchiveExportFormat(val rawValue: String) {
    JSON("json"),
    MARKDOWN("markdown"),
    TEXT("text"),
    CSV("csv");

    companion object {
        fun availableFor(scope: ArchiveScope): List<ArchiveExportFormat> = when (scope) {
            ArchiveScope.ALL -> listOf(JSON, MARKDOWN)
            ArchiveScope.TIME -> listOf(JSON, CSV)
            ArchiveScope.NOTES -> listOf(JSON, MARKDOWN, TEXT, CSV)
        }
    }
}

enum class ReadingImportSource(val rawValue: String) {
    WEREAD("weread"),
    LEGADO("legado");

    companion object {
        fun fromRaw(raw: String?): ReadingImportSource =
            if (raw == LEGADO.rawValue) LEGADO else WEREAD
    }
}

enum class WeReadImportChannel(val rawValue: String) {
    SKILL("skill"),
    WEB("web");

    companion object {
        fun fromRaw(raw: String?): WeReadImportChannel =
            if (raw == WEB.rawValue) WEB else SKILL
    }
}

enum class ArchiveImportSortField(val rawValue: String) {
    LAST_READ_AT("lastReadAt"),
    LAST_NOTE_AT("lastNoteAt"),
    NOTE_COUNT("noteCount"),
    TITLE("title");

    companion object {
        fun fromRaw(raw: String?): ArchiveImportSortField =
            entries.firstOrNull { it.rawValue == raw } ?: LAST_READ_AT
    }
}

data class ArchiveImportBook(
    val bookKey: String,
    val title: String,
    val author: String? = null,
    val coverUrl: String? = null,
    val status: String = "new", // "new" | "imported" | "mounted"
    val notes: Int = 0,
    val reviews: Int = 0,
    val durationFacts: Int = 0,
    val lastReadAt: Long? = null,
    val lastNoteAt: Long? = null,
    val selectable: Boolean = true,
) {
    companion object {
        fun fromJson(obj: JSONObject): ArchiveImportBook? {
            val key = obj.optString("bookKey").takeIf { it.isNotBlank() } ?: return null
            val title = obj.optString("title").takeIf { it.isNotBlank() } ?: return null
            fun optStr(k: String): String? = if (obj.has(k) && !obj.isNull(k)) obj.optString(k).takeIf { it.isNotBlank() } else null
            fun optLongNullable(k: String): Long? = if (obj.has(k) && !obj.isNull(k)) obj.optLong(k) else null
            return ArchiveImportBook(
                bookKey = key,
                title = title,
                author = optStr("author"),
                coverUrl = optStr("coverUrl"),
                status = obj.optString("status", "new"),
                notes = obj.optInt("notes", 0),
                reviews = obj.optInt("reviews", 0),
                durationFacts = obj.optInt("durationFacts", 0),
                lastReadAt = optLongNullable("lastReadAt"),
                lastNoteAt = optLongNullable("lastNoteAt"),
                selectable = obj.optBoolean("selectable", true),
            )
        }
    }
}

data class ReadingImportUnprocessable(
    val reason: String,
    val count: Int,
) {
    companion object {
        fun fromJson(obj: JSONObject): ReadingImportUnprocessable = ReadingImportUnprocessable(
            reason = obj.optString("reason"),
            count = obj.optInt("count", 0),
        )
    }
}

data class ReadingImportConflict(
    val key: String,
    val kind: String, // "highlight" | "idea" | "review"
    val incomingText: String,
    val localText: String,
    val chapter: String? = null,
    val bookKey: String,
) {
    companion object {
        fun fromJson(obj: JSONObject): ReadingImportConflict? {
            val key = obj.optString("key").takeIf { it.isNotBlank() } ?: return null
            return ReadingImportConflict(
                key = key,
                kind = obj.optString("kind", "highlight"),
                incomingText = obj.optString("incomingText"),
                localText = obj.optString("localText"),
                chapter = if (obj.has("chapter") && !obj.isNull("chapter")) obj.optString("chapter").takeIf { it.isNotBlank() } else null,
                bookKey = obj.optString("bookKey"),
            )
        }
    }
}

data class ArchiveImportPreview(
    val previewId: String? = null,
    val source: ReadingImportSource,
    val scope: ArchiveScope,
    val items: List<ArchiveImportBook>,
    val skipped: Int = 0,
    val unprocessable: List<ReadingImportUnprocessable> = emptyList(),
) {
    companion object {
        fun fromJson(obj: JSONObject): ArchiveImportPreview {
            val previewId = if (obj.has("previewId") && !obj.isNull("previewId")) {
                obj.optString("previewId").takeIf { it.isNotBlank() }
            } else null
            val source = ReadingImportSource.fromRaw(obj.optString("source"))
            val scope = ArchiveScope.fromRaw(obj.optString("scope"))
            val itemsArr = obj.optJSONArray("items") ?: JSONArray()
            val items = buildList {
                for (i in 0 until itemsArr.length()) {
                    itemsArr.optJSONObject(i)?.let(ArchiveImportBook::fromJson)?.let(::add)
                }
            }
            val unprocArr = obj.optJSONArray("unprocessable") ?: JSONArray()
            val unprocessable = buildList {
                for (i in 0 until unprocArr.length()) {
                    unprocArr.optJSONObject(i)?.let(ReadingImportUnprocessable::fromJson)?.let(::add)
                }
            }
            return ArchiveImportPreview(
                previewId = previewId,
                source = source,
                scope = scope,
                items = items,
                skipped = obj.optInt("skipped", 0),
                unprocessable = unprocessable,
            )
        }
    }
}

data class ReadingImportResult(
    val source: ReadingImportSource,
    val scope: ArchiveScope,
    val booksNew: Int,
    val booksUpdated: Int,
    val notesNew: Int,
    val notesUpdated: Int,
    val notesUnchanged: Int,
    val reviewsNew: Int,
    val reviewsUpdated: Int,
    val reviewsUnchanged: Int,
    val durationsNew: Int,
    val durationsUpdated: Int,
    val durationsUnchanged: Int,
    val skipped: Int,
    val unprocessable: List<ReadingImportUnprocessable>,
    val conflicts: List<ReadingImportConflict>,
) {
    companion object {
        fun fromJson(obj: JSONObject): ReadingImportResult {
            val books = obj.optJSONObject("books")
            val notes = obj.optJSONObject("notes")
            val reviews = obj.optJSONObject("reviews")
            val durations = obj.optJSONObject("durationFacts")
            val unprocArr = obj.optJSONArray("unprocessable") ?: JSONArray()
            val conflictsArr = obj.optJSONArray("conflicts") ?: JSONArray()
            return ReadingImportResult(
                source = ReadingImportSource.fromRaw(obj.optString("source")),
                scope = ArchiveScope.fromRaw(obj.optString("scope")),
                booksNew = books?.optInt("new", 0) ?: 0,
                booksUpdated = books?.optInt("updated", 0) ?: 0,
                notesNew = notes?.optInt("new", 0) ?: 0,
                notesUpdated = notes?.optInt("updated", 0) ?: 0,
                notesUnchanged = notes?.optInt("unchanged", 0) ?: 0,
                reviewsNew = reviews?.optInt("new", 0) ?: 0,
                reviewsUpdated = reviews?.optInt("updated", 0) ?: 0,
                reviewsUnchanged = reviews?.optInt("unchanged", 0) ?: 0,
                durationsNew = durations?.optInt("new", 0) ?: 0,
                durationsUpdated = durations?.optInt("updated", 0) ?: 0,
                durationsUnchanged = durations?.optInt("unchanged", 0) ?: 0,
                skipped = obj.optInt("skipped", 0),
                unprocessable = List(unprocArr.length()) { i ->
                    unprocArr.optJSONObject(i)?.let(ReadingImportUnprocessable::fromJson)
                }.filterNotNull(),
                conflicts = List(conflictsArr.length()) { i ->
                    conflictsArr.optJSONObject(i)?.let(ReadingImportConflict::fromJson)
                }.filterNotNull(),
            )
        }
    }
}

data class WeReadSessionStatus(
    val configured: Boolean,
    val vid: String? = null,
    val updatedAt: Long? = null,
    val valid: Boolean? = null,
) {
    val isConnected: Boolean get() = configured && valid != false

    companion object {
        fun fromJson(obj: JSONObject): WeReadSessionStatus = WeReadSessionStatus(
            configured = obj.optBoolean("configured", false),
            vid = if (obj.has("vid") && !obj.isNull("vid")) obj.optString("vid").takeIf { it.isNotBlank() } else null,
            updatedAt = if (obj.has("updatedAt") && !obj.isNull("updatedAt")) obj.optLong("updatedAt") else null,
            valid = if (obj.has("valid") && !obj.isNull("valid")) obj.optBoolean("valid") else null,
        )
    }
}

data class WeReadLoginStart(
    val id: String,
    val confirmUrl: String,
    val expiresAt: Long,
) {
    companion object {
        fun fromJson(obj: JSONObject): WeReadLoginStart? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val url = obj.optString("confirmUrl").takeIf { it.isNotBlank() } ?: return null
            return WeReadLoginStart(id = id, confirmUrl = url, expiresAt = obj.optLong("expiresAt", 0L))
        }
    }
}

data class WeReadLoginStatus(
    val status: String, // "pending" | "complete" | "expired" | "failed"
    val session: WeReadSessionStatus? = null,
) {
    companion object {
        fun fromJson(obj: JSONObject): WeReadLoginStatus = WeReadLoginStatus(
            status = obj.optString("status", "failed"),
            session = obj.optJSONObject("session")?.let(WeReadSessionStatus::fromJson),
        )
    }
}

enum class ArchiveLocatorMatch(val rawValue: String) {
    LOCATED("located"),
    AMBIGUOUS("ambiguous"),
    MISSING("missing"),
    CONFLICT("conflict");

    companion object {
        fun fromRaw(raw: String?): ArchiveLocatorMatch? = entries.firstOrNull { it.rawValue == raw }
    }
}

data class ArchiveLocatorItem(
    val recordId: String,
    val text: String,
    val state: ArchiveLocatorMatch,
    val chapter: String? = null,
    val sourceChapter: String? = null,
    val kind: String? = null,
    val color: String? = null,
    val style: String? = null,
) {
    companion object {
        fun fromJson(obj: JSONObject): ArchiveLocatorItem? {
            val id = obj.optString("recordId").takeIf { it.isNotBlank() } ?: return null
            val state = ArchiveLocatorMatch.fromRaw(obj.optString("state")) ?: return null
            fun optStr(k: String): String? = if (obj.has(k) && !obj.isNull(k)) obj.optString(k).takeIf { it.isNotBlank() } else null
            return ArchiveLocatorItem(
                recordId = id,
                text = obj.optString("text"),
                state = state,
                chapter = optStr("chapter"),
                sourceChapter = optStr("sourceChapter"),
                kind = optStr("kind"),
                color = optStr("color"),
                style = optStr("style"),
            )
        }
    }
}

data class ArchiveLocatorReport(
    val targetBookVersionId: String,
    val previewVersion: String? = null,
    val items: List<ArchiveLocatorItem>,
) {
    companion object {
        fun fromJson(obj: JSONObject): ArchiveLocatorReport {
            val arr = obj.optJSONArray("items") ?: JSONArray()
            val items = buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let(ArchiveLocatorItem::fromJson)?.let(::add)
                }
            }
            return ArchiveLocatorReport(
                targetBookVersionId = obj.optString("targetBookVersionId"),
                previewVersion = if (obj.has("previewVersion") && !obj.isNull("previewVersion")) {
                    obj.optString("previewVersion").takeIf { it.isNotBlank() }
                } else null,
                items = items,
            )
        }
    }
}
