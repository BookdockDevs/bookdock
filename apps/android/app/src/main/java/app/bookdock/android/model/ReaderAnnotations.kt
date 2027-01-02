package app.bookdock.android.model

import androidx.compose.ui.graphics.Color
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject

@Serializable
enum class ReaderMarkType(val rawValue: String) {
    @SerialName("bookmark") BOOKMARK("bookmark"),
    @SerialName("highlight") HIGHLIGHT("highlight"),
    @SerialName("note") NOTE("note");

    companion object {
        fun fromRaw(raw: String?): ReaderMarkType? = entries.firstOrNull { it.rawValue == raw }
    }
}

enum class ReaderHighlightStyle(val rawValue: String) {
    HIGHLIGHT("highlight"),
    UNDERLINE("underline"),
    SQUIGGLY("squiggly");

    companion object {
        fun fromRaw(raw: String?): ReaderHighlightStyle =
            entries.firstOrNull { it.rawValue == raw } ?: HIGHLIGHT
    }
}

enum class ReaderHighlightColor(val rawValue: String, val hex: String, val argb: Long) {
    RED("red", "#EF4444", 0xFFEF4444L),
    PURPLE("purple", "#A855F7", 0xFFA855F7L),
    BLUE("blue", "#3B82F6", 0xFF3B82F6L),
    GREEN("green", "#22C55E", 0xFF22C55EL),
    YELLOW("yellow", "#EAB308", 0xFFEAB308L);

    val color: Color get() = Color(argb)

    companion object {
        fun fromRaw(raw: String?): ReaderHighlightColor =
            entries.firstOrNull { it.rawValue.equals(raw, ignoreCase = true) } ?: YELLOW
    }
}

@Serializable
enum class ReaderVisibility(val rawValue: String) {
    @SerialName("private") PRIVATE("private"),
    @SerialName("shared") SHARED("shared");

    companion object {
        fun fromRaw(raw: String?): ReaderVisibility? = entries.firstOrNull { it.rawValue == raw }
    }
}

@Serializable
data class ReaderIdeaSharing(val canShare: Boolean, val defaultVisibility: ReaderVisibility)

@Serializable
data class ReaderContentImage(
    val id: String,
    val name: String,
    val mimeType: String,
    val size: Long,
    val url: String? = null,
    val localId: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("mimeType", mimeType)
        put("size", size)
        if (localId != null) put("localId", localId)
        if (url != null) put("url", url)
    }

    companion object {
        fun fromJson(obj: JSONObject): ReaderContentImage? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val name = obj.optString("name", "")
            val mimeType = obj.optString("mimeType", "application/octet-stream")
            val size = obj.optLong("size", 0L)
            val url = obj.optString("url").takeIf { it.isNotBlank() && !obj.isNull("url") }
            return ReaderContentImage(id = id, name = name, mimeType = mimeType, size = size, url = url, localId = obj.optString("localId").ifBlank { null })
        }
    }
}

/**
 * Mirrors iOS `BookmarkText` so generated bookmark labels (chapter name, default "书签",
 * or prefix of excerpt) are not rendered twice alongside the context quote.
 */
data class BookmarkText(
    val title: String?,
    val excerpt: String?,
) {
    val copyText: String?
        get() = listOfNotNull(title, excerpt).takeIf { it.isNotEmpty() }?.joinToString("\n\n")

    companion object {
        fun resolve(
            text: String,
            contextText: String?,
            chapter: String?,
            defaultBookmarkLabels: Set<String> = setOf("书签", "bookmark"),
        ): BookmarkText {
            val trimmedText = text.trim()
            val trimmedContext = contextText?.trim().orEmpty()
            val excerpt = trimmedContext.takeIf { it.isNotEmpty() }
            val normalizedTitle = trimmedText.filterNot { it.isWhitespace() }
            val normalizedContext = trimmedContext.filterNot { it.isWhitespace() }
            val generatedTitle = excerpt != null && (
                trimmedText.lowercase() in defaultBookmarkLabels.map { it.lowercase() } ||
                    trimmedText == chapter?.trim() ||
                    (normalizedTitle.isNotEmpty() && normalizedContext.startsWith(normalizedTitle))
                )
            val title = if (trimmedText.isEmpty() || generatedTitle) null else trimmedText
            return BookmarkText(title = title, excerpt = excerpt)
        }
    }
}

@Serializable
data class ReaderMark(
    val id: String,
    val type: ReaderMarkType,
    val cfiRange: String? = null,
    val cfiAnchor: String? = null,
    val text: String = "",
    val note: String? = null,
    val chapter: String? = null,
    val style: String = ReaderHighlightStyle.HIGHLIGHT.rawValue,
    val color: String = ReaderHighlightColor.YELLOW.rawValue,
    val revisionId: String? = null,
    val locationAvailable: Boolean? = true,
    val createdAt: Long? = null,
    val updatedAt: Long? = null,
    val visibility: ReaderVisibility? = null,
    val images: List<ReaderContentImage>? = null,
    val contextText: String? = null,
    val chapterHref: String? = null,
    val importChapterIndex: Int? = null,
    val importLocator: String? = null,
    val clientId: String? = null,
    val bookId: String? = null,
) {
    val bookmarkText: BookmarkText
        get() = BookmarkText.resolve(text = text, contextText = contextText, chapter = chapter)

    val navigableCfi: String?
        get() = listOfNotNull(cfiRange, cfiAnchor).firstOrNull { it.startsWith("epubcfi(") }

    fun navigation(inRevision: String): String? {
        if (locationAvailable == false) return null
        if (revisionId != null && revisionId != inRevision) return null
        return navigableCfi
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", type.rawValue)
        if (cfiRange != null) put("cfiRange", cfiRange) else put("cfiRange", JSONObject.NULL)
        if (cfiAnchor != null) put("cfiAnchor", cfiAnchor) else put("cfiAnchor", JSONObject.NULL)
        put("text", text)
        if (note != null) put("note", note) else put("note", JSONObject.NULL)
        if (chapter != null) put("chapter", chapter) else put("chapter", JSONObject.NULL)
        put("style", style)
        put("color", color)
        if (revisionId != null) put("revisionId", revisionId) else put("revisionId", JSONObject.NULL)
        if (locationAvailable != null) put("locationAvailable", locationAvailable)
        if (createdAt != null) put("createdAt", createdAt)
        if (updatedAt != null) put("updatedAt", updatedAt)
        if (visibility != null) put("visibility", visibility.rawValue)
        if (images != null) {
            put("images", JSONArray().apply { images.forEach { put(it.toJson()) } })
        }
        if (contextText != null) put("contextText", contextText)
        if (chapterHref != null) put("chapterHref", chapterHref)
        if (importChapterIndex != null) put("importChapterIndex", importChapterIndex)
        if (importLocator != null) put("importLocator", importLocator)
        if (clientId != null) put("clientId", clientId)
        if (bookId != null) put("bookId", bookId)
    }

    companion object {
        fun fromJson(obj: JSONObject): ReaderMark? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val type = ReaderMarkType.fromRaw(obj.optString("type")) ?: return null
            fun optStr(key: String): String? =
                if (!obj.has(key) || obj.isNull(key)) null else obj.optString(key).takeIf { it.isNotEmpty() }
            fun optLong(key: String): Long? =
                if (!obj.has(key) || obj.isNull(key)) null else obj.optLong(key)
            val imagesArr = obj.optJSONArray("images")
            val images = imagesArr?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { ReaderContentImage.fromJson(it)?.let(::add) }
                    }
                }
            }
            return ReaderMark(
                id = id,
                type = type,
                cfiRange = optStr("cfiRange"),
                cfiAnchor = optStr("cfiAnchor"),
                text = if (obj.has("text") && !obj.isNull("text")) obj.optString("text", "") else "",
                note = optStr("note"),
                chapter = optStr("chapter"),
                style = optStr("style") ?: if (type == ReaderMarkType.HIGHLIGHT) "highlight" else "underline",
                color = optStr("color") ?: "yellow",
                revisionId = optStr("revisionId"),
                locationAvailable = if (obj.has("locationAvailable") && !obj.isNull("locationAvailable")) {
                    obj.optBoolean("locationAvailable")
                } else null,
                createdAt = optLong("createdAt"),
                updatedAt = optLong("updatedAt"),
                visibility = ReaderVisibility.fromRaw(optStr("visibility")),
                images = images,
                contextText = optStr("contextText"),
                chapterHref = optStr("chapterHref"),
                importChapterIndex = if (obj.has("importChapterIndex") && !obj.isNull("importChapterIndex")) {
                    obj.optInt("importChapterIndex")
                } else null,
                importLocator = optStr("importLocator"),
                clientId = optStr("clientId"),
                bookId = optStr("bookId"),
            )
        }
    }
}

@Serializable
data class CatalogUndoReceipt(
    val token: String,
    @SerialName("expiresAt") val expiresAtMs: Long? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("token", token)
        if (expiresAtMs != null) put("expiresAt", expiresAtMs)
    }

    companion object {
        fun fromJson(obj: JSONObject?): CatalogUndoReceipt? {
            if (obj == null) return null
            val token = obj.optString("token").takeIf { it.isNotBlank() && !obj.isNull("token") } ?: return null
            val expiresAt = if (obj.has("expiresAt") && !obj.isNull("expiresAt")) obj.optLong("expiresAt") else null
            return CatalogUndoReceipt(token = token, expiresAtMs = expiresAt)
        }
    }
}

data class DeletedReaderMark(
    val mark: ReaderMark,
    val expiresAtMs: Long,
    val batchReceiptId: String? = null,
)

data class ReaderHighlightMemory(
    val style: ReaderHighlightStyle = ReaderHighlightStyle.UNDERLINE,
    val colors: Map<String, ReaderHighlightColor> = emptyMap(),
) {
    fun colorFor(style: ReaderHighlightStyle): ReaderHighlightColor =
        colors[style.rawValue] ?: ReaderHighlightColor.YELLOW

    fun remember(style: ReaderHighlightStyle, color: ReaderHighlightColor): ReaderHighlightMemory =
        copy(
            style = style,
            colors = colors.toMutableMap().apply { put(style.rawValue, color) },
        )

    fun toJson(): JSONObject = JSONObject().apply {
        put("style", style.rawValue)
        put("colors", JSONObject().apply {
            colors.forEach { (k, v) -> put(k, v.rawValue) }
        })
    }

    companion object {
        fun fromJson(raw: String?): ReaderHighlightMemory {
            if (raw.isNullOrBlank()) return ReaderHighlightMemory()
            return runCatching {
                val obj = JSONObject(raw)
                val style = ReaderHighlightStyle.fromRaw(obj.optString("style"))
                val colorsObj = obj.optJSONObject("colors")
                val map = mutableMapOf<String, ReaderHighlightColor>()
                if (colorsObj != null) {
                    val keys = colorsObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        map[k] = ReaderHighlightColor.fromRaw(colorsObj.optString(k))
                    }
                }
                ReaderHighlightMemory(style = style, colors = map)
            }.getOrDefault(ReaderHighlightMemory())
        }
    }
}

enum class BookNoteSort(val rawValue: String) {
    CHAPTER("chapter"),
    CHAPTER_DESCENDING("chapterDescending"),
    RECENT("recent"),
    EARLIEST("earliest");

    val isChapter: Boolean get() = this == CHAPTER || this == CHAPTER_DESCENDING

    companion object {
        fun fromRaw(raw: String?): BookNoteSort =
            entries.firstOrNull { it.rawValue == raw } ?: CHAPTER
    }
}

data class ReaderRect(
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double,
) {
    companion object {
        fun fromJson(obj: JSONObject?): ReaderRect? {
            if (obj == null) return null
            val x = obj.optDouble("x")
            val y = obj.optDouble("y")
            val w = obj.optDouble("width")
            val h = obj.optDouble("height")
            if (!x.isFinite() || !y.isFinite() || !w.isFinite() || !h.isFinite()) return null
            return ReaderRect(x, y, w, h)
        }
    }
}

data class ReaderSelectionGeometry(
    val rect: ReaderRect?,
    val focusRect: ReaderRect?,
    val lineHeight: Double,
    val fontSize: Double,
    val preferBelow: Boolean,
    val isNative: Boolean,
) {
    companion object {
        fun fromJson(obj: JSONObject?): ReaderSelectionGeometry? {
            if (obj == null) return null
            return ReaderSelectionGeometry(
                rect = ReaderRect.fromJson(obj.optJSONObject("rect")),
                focusRect = ReaderRect.fromJson(obj.optJSONObject("focusRect")),
                lineHeight = obj.optDouble("lineHeight", 27.0).takeIf { it.isFinite() } ?: 27.0,
                fontSize = obj.optDouble("fontSize", 18.0).takeIf { it.isFinite() } ?: 18.0,
                preferBelow = obj.optBoolean("preferBelow", false),
                isNative = obj.optBoolean("isNative", false),
            )
        }
    }
}

data class ReaderSelectionEvent(
    val cfi: String,
    val text: String,
    val chapter: String?,
    val rect: ReaderRect?,
    val geometry: ReaderSelectionGeometry?,
    val spineHref: String?,
    val textOffset: Int?,
    val annotationId: String? = null,
    val chapterHref: String? = null,
)

data class BookmarkAction(
    val id: String? = null,
    val cfi: String? = null,
    val text: String? = null,
    val chapter: String? = null,
    val chapterHref: String? = null,
    val contextText: String? = null,
)

data class BookmarkState(
    val id: String? = null,
    val cfi: String? = null,
    val canToggle: Boolean = false,
)
