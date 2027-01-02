package app.bookdock.android.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.roundToInt

@Serializable
data class ServerAccount(
    val instanceUrl: String,
    val userId: String,
) {
    val scopeKey: String
        get() = sha256Hex("$instanceUrl\u0000$userId")
}

@Serializable
data class ServerSession(
    val account: ServerAccount,
    val token: String,
    val expiresAtMs: Long? = null,
)

@Serializable
data class AccountProfile(
    val id: String,
    val username: String,
    val displayName: String? = null,
    val role: String? = null,
    val avatarKey: String? = null,
    val avatarUrl: String? = null,
    val bio: String? = null,
) {
    val title: String
        get() = displayName?.takeIf { it.isNotBlank() } ?: username
}

@Serializable
data class InstanceInfo(
    val allowUserUpload: Boolean = true,
    val allowUserResourceUpload: Boolean = true,
    val uploadMaxBytes: Long? = null,
)

@Serializable
data class ServerLibrary(
    val id: String,
    val name: String,
    val type: String, // "private" | "shared"
    val description: String? = null,
    val visibility: String? = null,
    val relation: String? = null, // "owner" | "admin" | "member"
    val workCount: Int = 0,
    val ownerUsername: String? = null,
) {
    val isPrivate: Boolean get() = type == "private"
    val isShared: Boolean get() = type == "shared"
    val canManage: Boolean get() = relation == "owner" || relation == "admin"
    val isJoined: Boolean get() = canManage || relation == "member"
}

@Serializable
data class DeviceBookMetadata(
    val title: String? = null,
    val authors: List<String> = emptyList(),
    val description: String? = null,
    val language: String? = null,
    val publisher: String? = null,
    val published: String? = null,
    val isbn: String? = null,
    val series: String? = null,
    val seriesIndex: Double? = null,
    val subjects: List<String> = emptyList(),
)

@Serializable
enum class ReaderReadStatus(val rawValue: String) {
    @SerialName("wishlist") WISHLIST("wishlist"),
    @SerialName("idle") IDLE("idle"),
    @SerialName("reading") READING("reading"),
    @SerialName("finished") FINISHED("finished"),
    @SerialName("abandoned") ABANDONED("abandoned");

    companion object {
        fun fromRaw(raw: String?): ReaderReadStatus =
            entries.firstOrNull { it.rawValue == raw } ?: IDLE
    }
}

@Serializable
data class DeviceBook(
    val id: String, // UUID string, never a server ID
    val title: String,
    val authors: List<String> = emptyList(),
    val format: String = "epub", // "epub" | "txt"
    val fileName: String = "",
    val fileSize: Long = 0L,
    val contentRevision: String = "initial",
    val hasCover: Boolean = false,
    val addedAtMs: Long = System.currentTimeMillis(),
    val lastReadAtMs: Long? = null,
    val deletedAtMs: Long? = null,
    val trashExpiresAtMs: Long? = null,
    val removeReadingData: Boolean = false,
    val progressPercent: Double = 0.0,
    val readStatus: String? = null,
    val pinned: Boolean = false,
    val hidden: Boolean = false,
    val fileMetadata: DeviceBookMetadata? = null,
    val editedMetadata: DeviceBookMetadata? = null,
    val coverPaletteId: String? = null,
    val coverRevision: Long = 0L,
) {
    val effectiveMetadata: DeviceBookMetadata
        get() = editedMetadata ?: fileMetadata ?: DeviceBookMetadata(title = title, authors = authors)

    val displayAuthor: String?
        get() {
            val list = authors.ifEmpty { effectiveMetadata.authors }
            return list.takeIf { it.isNotEmpty() }?.joinToString(" / ")
        }
}

@Serializable
data class ServerBook(
    val id: String,
    val title: String,
    val authors: List<String> = emptyList(),
    val format: String, // "epub" | "txt"
    val kind: String = "personal", // "personal" | "local" | "shared"
    val revisionId: String? = null,
    val versionId: String? = null,
    val sharedLibraryId: String? = null,
    val ideaLibraryId: String? = null,
    val ideaListingId: String? = null,
    val libraryBookId: String? = null,
    val defaultVersionLinkId: String? = null,
    val versionName: String? = null,
    val versionStatus: String? = null,
    val hiddenReason: String? = null,
    val libraryVersionLinkId: String? = null,
    val coverUrl: String? = null,
    val coverKey: String? = null,
    val coverVersion: String? = null,
    val coverPaletteKey: String? = null,
    val coverPaletteId: String? = null,
    val progressPercent: Double = 0.0,
    val readStatus: String? = null,
    val lastReadAtMs: Long? = null,
    val createdAtMs: Long? = null,
    val updatedAtMs: Long? = null,
    val deletedAtMs: Long? = null,
    val pinned: Boolean = false,
    val hidden: Boolean = false,
    val effectiveHidden: Boolean? = null,
    val workEffectiveHidden: Boolean? = null,
    val collected: Boolean? = null,
    val ownsSource: Boolean = false,
    val readable: Boolean = true,
    val maintainable: Boolean = false,
    val shelfId: String? = null,
    val categoryPath: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val fileSize: Long = 0L,
    val wordCount: Int? = null,
    val description: String? = null,
    val publisher: String? = null,
    val language: String? = null,
    val published: String? = null,
    val isbn: String? = null,
    val series: String? = null,
    val seriesIndex: Double? = null,
    val subjects: List<String> = emptyList(),
    val source: String? = null,
    val sourceLibraryName: String? = null,
    val sourceUnavailable: Boolean = false,
    val descriptionOverridden: Boolean = false,
    val rawBookmetaJson: String? = null,
) {
    val isOwned: Boolean get() = kind == "personal" || kind == "local"
    val displayAuthor: String?
        get() = authors.takeIf { it.isNotEmpty() }?.joinToString(" / ")
}

sealed interface LibraryBookItem {
    val stableId: String
    val title: String
    val displayAuthor: String?
    val authorNames: List<String>
        get() = when (this) {
            is Device -> book.authors.ifEmpty { book.effectiveMetadata.authors }
            is Server -> book.authors
        }
    val seriesName: String?
        get() = when (this) {
            is Device -> book.effectiveMetadata.series
            is Server -> book.series
        }
    val format: String
    val progressPercent: Double
    val lastReadAtMs: Long?
    val addedAtMs: Long

    val progressDisplayText: String?
        get() = formatReadingProgress(progressPercent)

    val hasStartedReading: Boolean
        get() = (progressPercent.isFinite() && progressPercent > 0.0) || (lastReadAtMs != null && lastReadAtMs!! > 0L)
    val deletedAtMs: Long?
    val fileSize: Long
    val pinned: Boolean
    val hidden: Boolean
    val paletteSeed: String
    val customPaletteId: String?
    val isDevice: Boolean

    /** True when the book metadata already confirms an image cover exists. */
    val hasConfirmedCover: Boolean
        get() = when (this) {
            is Device -> book.hasCover
            is Server -> !book.coverKey.isNullOrBlank() ||
                !book.coverUrl.isNullOrBlank() ||
                !book.coverVersion.isNullOrBlank()
        }

    fun coverIdentity(accountScope: String?, tier: CoverTier = CoverTier.MEDIUM): String {
        val base = when (this) {
            is Device -> "$stableId:${book.contentRevision}:${book.hasCover}:${book.coverRevision}:${book.coverPaletteId ?: ""}"
            is Server -> {
                val revision = book.coverVersion ?: book.coverKey ?: book.coverUrl ?: book.updatedAtMs ?: book.revisionId
                "$accountScope:$stableId:${book.libraryVersionLinkId}:$revision"
            }
        }
        return if (tier == CoverTier.MEDIUM) base else "$base:${tier.wire}"
    }

    data class Device(val book: DeviceBook) : LibraryBookItem {
        override val stableId: String get() = "device:${book.id}"
        override val title: String get() = book.title
        override val displayAuthor: String? get() = book.displayAuthor
        override val format: String get() = book.format
        override val progressPercent: Double get() = book.progressPercent
        override val lastReadAtMs: Long? get() = book.lastReadAtMs
        override val addedAtMs: Long get() = book.addedAtMs
        override val deletedAtMs: Long? get() = book.deletedAtMs
        override val fileSize: Long get() = book.fileSize
        override val pinned: Boolean get() = book.pinned
        override val hidden: Boolean get() = book.hidden
        override val paletteSeed: String get() = book.id
        override val customPaletteId: String? get() = book.coverPaletteId
        override val isDevice: Boolean get() = true
    }

    data class Server(
        val book: ServerBook,
        val isDownloaded: Boolean = false,
        val isAutoCached: Boolean = false,
    ) : LibraryBookItem {
        override val stableId: String get() = "server:${book.id}"
        override val title: String get() = book.title
        override val displayAuthor: String? get() = book.displayAuthor
        override val format: String get() = book.format
        override val progressPercent: Double get() = book.progressPercent
        override val lastReadAtMs: Long? get() = book.lastReadAtMs
        override val addedAtMs: Long get() = book.createdAtMs ?: book.updatedAtMs ?: 0L
        override val deletedAtMs: Long? get() = book.deletedAtMs
        override val fileSize: Long get() = book.fileSize
        override val pinned: Boolean get() = book.pinned
        override val hidden: Boolean get() = book.hidden
        override val paletteSeed: String
            get() = book.coverPaletteKey?.takeIf { it.isNotBlank() && it != "null" } ?: book.id
        override val customPaletteId: String?
            get() = book.coverPaletteId?.takeIf { it.isNotBlank() && it != "null" }
        override val isDevice: Boolean get() = false
    }
}

sealed interface ReadingContent {
    val bookKey: String
    val positionKey: String
    val format: String
    val revisionId: String

    data class Device(
        val bookId: String,
        override val revisionId: String,
        override val format: String,
    ) : ReadingContent {
        override val bookKey: String get() = "reader.device.$bookId"
        override val positionKey: String get() = "reader.device.$bookId.$revisionId"
    }

    data class Server(
        val account: ServerAccount,
        val bookId: String,
        val versionId: String?,
        override val revisionId: String,
        val kind: String,
        override val format: String,
    ) : ReadingContent {
        override val bookKey: String get() = "reader.server.${account.scopeKey}.$bookId"
        override val positionKey: String get() = "reader.server.${account.scopeKey}.$bookId.$revisionId"
        val isOwned: Boolean get() = kind == "personal" || kind == "local"
    }

    data object BundledSample : ReadingContent {
        override val bookKey: String get() = "bookdock-ios-sample-v1"
        override val positionKey: String get() = "bookdock-ios-sample-v1"
        override val format: String get() = "epub"
        override val revisionId: String get() = "sample-v1"
    }
}

@Serializable
data class ReadingPositionAnchor(val revisionId: String, val cfi: String?)

@Serializable
data class ReadingProgress(
    val cfi: String? = null,
    val contentCfi: String? = null,
    val fraction: Double? = null,
    val percent: Double? = null,
    val chapter: String? = null,
    val chapterHref: String? = null,
    @SerialName("updatedAt") val updatedAtMs: Long? = null,
    @SerialName("progressRevisionId") val revisionId: String? = null,
    val locationAvailable: Boolean = true,
    val positionAnchor: ReadingPositionAnchor? = null,
    val positionFallback: ReadingPositionAnchor? = null,
) {
    val effectiveCfi: String?
        get() = contentCfi?.takeIf { it.isNotBlank() } ?: cfi?.takeIf { it.isNotBlank() }

    fun toRestoreJson(): JSONObject = JSONObject().apply {
        put("cfi", cfi)
        put("contentCfi", contentCfi)
        put("fraction", fraction ?: percent?.div(100.0))
        put("percent", percent ?: fraction?.times(100.0))
        put("progressRevisionId", revisionId)
        put("locationAvailable", locationAvailable)
        positionAnchor?.let { put("positionAnchor", JSONObject().put("revisionId", it.revisionId).put("cfi", it.cfi)) }
        positionFallback?.let { put("positionFallback", JSONObject().put("revisionId", it.revisionId).put("cfi", it.cfi)) }
    }
}

data class ReaderChapter(
    val title: String,
    val href: String,
    val depth: Int,
)

data class ReaderSearchMatch(
    val cfi: String,
    val title: String?,
    val pre: String,
    val match: String,
    val post: String,
) {
    val id: String get() = cfi
}

enum class ThemeMode(val id: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    companion object {
        fun fromId(id: String?): ThemeMode = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

enum class ReaderThemePalette(
    val id: String,
    val backgroundHex: String,
    val foregroundHex: String,
    val accentHex: String,
    val isDark: Boolean,
) {
    PAPER("paper", "#F4F4F4", "#1C1917", "#57534E", false),
    CREAM("cream", "#F4ECE4", "#2C2622", "#8A7A5F", false),
    SEPIA("sepia", "#DFECE4", "#3C342F", "#5F7D5F", false),
    NIGHT("night", "#111111", "#D6D6D6", "#8A8A8A", true),
    ;

    companion object {
        fun fromId(id: String?): ReaderThemePalette? = entries.firstOrNull { it.id == id }
    }
}

enum class PageTurnStyle(val id: String) {
    SLIDE("slide"),
    CURL("curl"),
    FAST("fast"),
    SCROLL("scroll"),
    ;

    val isScrolled: Boolean get() = this == SCROLL
    val isCurl: Boolean get() = this == CURL
    val isAnimated: Boolean get() = this == SLIDE || this == CURL

    companion object {
        fun fromId(id: String?): PageTurnStyle = entries.firstOrNull { it.id == id } ?: SLIDE
    }
}

enum class CoverDisplayMode(val id: String) {
    FULL_BOTTOM("fullBottom"),
    CROP_2X3("crop2x3"),
    CROP_3X4("crop3x4"),
    ;

    companion object {
        fun fromId(id: String?): CoverDisplayMode = entries.firstOrNull { it.id == id } ?: FULL_BOTTOM
    }
}

enum class GridColumnsMode(val id: String) {
    AUTO("auto"),
    TWO("grid2"),
    THREE("grid3"),
    ;

    companion object {
        fun fromId(id: String?): GridColumnsMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class BookImportDestination(val id: String) {
    DEVICE("device"),
    SERVER("server"),
    ;

    companion object {
        fun fromId(id: String?): BookImportDestination = entries.firstOrNull { it.id == id } ?: DEVICE
    }
}

enum class LibraryViewMode(val id: String) {
    GRID("grid"),
    LIST("list"),
    GALLERY("gallery"),
    ;

    companion object {
        fun fromId(id: String?): LibraryViewMode = entries.firstOrNull { it.id == id } ?: GRID
    }
}

enum class LibraryListDensity(val id: String) {
    COMPACT("compact"),
    COMFORTABLE("comfortable"),
    EDITORIAL("editorial"),
    ;

    val showsAmbientBackground: Boolean get() = this == EDITORIAL
    val showsProgressBar: Boolean get() = this != COMPACT
    val showsTaxonomy: Boolean get() = this != COMPACT
    val showsMetadata: Boolean get() = this != COMPACT
    val showsActionButton: Boolean get() = this != COMPACT

    companion object {
        fun fromId(id: String?): LibraryListDensity = entries.firstOrNull { it.id == id } ?: COMPACT
    }
}

@Serializable
data class ServerGeneralSettings(
    val normalizeTitle: Boolean = true,
    val trashAutoCleanDays: Int = 30,
    val trashEnabled: Boolean = true,
    val maxTrashBytes: Long? = null,
)

data class BatchOperationResult(
    val succeededIds: List<String> = emptyList(),
    val failedIds: List<String> = emptyList(),
    val errorMessage: String? = null,
)

enum class LibrarySourceFilter(val id: String) {
    ALL("all"),
    DEVICE("device"),
    SERVER("server"),
    DOWNLOADED("downloaded"),
    ;

    companion object {
        fun fromId(id: String?): LibrarySourceFilter = entries.firstOrNull { it.id == id } ?: ALL
    }
}

/** Never-read books fall back to their import time so newly added books surface
 * alongside recently read ones without mutating the underlying lastReadAtMs. */
fun effectiveLastReadAtMs(lastReadAtMs: Long?, addedAtMs: Long): Long = lastReadAtMs ?: addedAtMs

enum class BookSortField(val id: String, val defaultOrder: BookSortOrder) {
    LAST_READ("lastReadAt", BookSortOrder.DESC),
    CREATED_AT("createdAt", BookSortOrder.DESC),
    PROGRESS("progress", BookSortOrder.DESC),
    TITLE("title", BookSortOrder.ASC),
    AUTHOR("author", BookSortOrder.ASC),
    SIZE("size", BookSortOrder.DESC);

    val availableInSharedLibrary: Boolean get() = this != LAST_READ && this != PROGRESS

    companion object {
        fun fromId(id: String?): BookSortField = entries.firstOrNull { it.id == id } ?: LAST_READ
    }
}

enum class BookSortOrder(val id: String) {
    DESC("desc"),
    ASC("asc"),
    ;

    fun toggled(): BookSortOrder = if (this == DESC) ASC else DESC

    companion object {
        fun fromId(id: String?): BookSortOrder = entries.firstOrNull { it.id == id } ?: DESC
    }
}

/**
 * Persisted hidden directory rules per (account, library), mirroring iOS `CatalogVisibility`.
 */
@Serializable
data class CatalogVisibility(
    val hiddenShelfIds: Set<String> = emptySet(),
    val hiddenCategoryPaths: List<List<String>> = emptyList(),
    val hiddenTagNames: Set<String> = emptySet(),
    val shelvesKnown: Boolean = true,
    val classificationsKnown: Boolean = true,
) {
    fun fillingMissingFrom(cached: CatalogVisibility?): CatalogVisibility = copy(
        hiddenShelfIds = if (shelvesKnown) hiddenShelfIds else cached?.hiddenShelfIds.orEmpty(),
        hiddenCategoryPaths = if (classificationsKnown) hiddenCategoryPaths else cached?.hiddenCategoryPaths.orEmpty(),
        hiddenTagNames = if (classificationsKnown) hiddenTagNames else cached?.hiddenTagNames.orEmpty(),
        shelvesKnown = shelvesKnown || cached?.shelvesKnown == true,
        classificationsKnown = classificationsKnown || cached?.classificationsKnown == true,
    )
}

/**
 * Effective hidden-book evaluator mirroring iOS `AppModel.HiddenServerLookup`.
 * Covers direct book hidden flag, hidden shelves, hidden category subtrees, hidden tags,
 * `effectiveHidden` fallback, and pre-directory privacy leak guard (`needsDirectory`).
 */
data class HiddenServerLookup(
    val hiddenShelfIds: Set<String>,
    val hiddenCategoryPaths: List<List<String>>,
    val hiddenTagNames: Set<String>,
    val fallbackToEffectiveHidden: Boolean,
    val shelvesKnown: Boolean,
    val classificationsKnown: Boolean,
) {
    fun needsDirectory(book: ServerBook): Boolean {
        if (book.effectiveHidden != null) return false
        val needsShelf = !shelvesKnown && book.sharedLibraryId == null && book.shelfId != null
        val needsClass = !classificationsKnown && (book.categoryPath.isNotEmpty() || book.tags.isNotEmpty())
        return needsShelf || needsClass
    }

    fun isHidden(book: ServerBook): Boolean {
        if (book.hidden || (book.sharedLibraryId != null && book.effectiveHidden == true)) return true
        if (book.sharedLibraryId == null && book.shelfId != null && book.shelfId in hiddenShelfIds) {
            return true
        }
        if (hiddenCategoryPaths.isNotEmpty() && book.categoryPath.isNotEmpty()) {
            val matchesHiddenCategory = hiddenCategoryPaths.any { prefix ->
                prefix.isNotEmpty() &&
                    book.categoryPath.size >= prefix.size &&
                    book.categoryPath.subList(0, prefix.size) == prefix
            }
            if (matchesHiddenCategory) return true
        }
        if (hiddenTagNames.isNotEmpty() && book.tags.isNotEmpty()) {
            if (book.tags.any { it in hiddenTagNames }) return true
        }
        return fallbackToEffectiveHidden && book.effectiveHidden == true
    }
}

/**
 * Canonical native reading theme source mirroring iOS `ReaderTheme` and
 * `reader-core/native-appearance.ts` (`NativeReadingThemeInput`).
 * Every field is passed through to `resolveNativeReadingTheme` even when not yet exposed in UI.
 */
data class ReaderThemeSource(
    val readingConfig: String? = null,
    val deviceConfig: String? = null,
    val trial: String? = null,
    val customThemes: String? = null,
    val deviceThemes: String? = null,
    val instanceThemes: String? = null,
    val bookSettings: String? = null,
    val activePresetId: String? = null,
    val availableFonts: List<String> = emptyList(),
    val hiddenFontIDs: Set<String> = emptySet(),
    val availableFontNames: Map<String, String> = emptyMap(),
    val ownedAccountFontIDs: Set<String> = emptySet(),
    val instanceFontIDs: Set<String> = emptySet(),
    val fontPreferences: Map<String, FontPreference> = emptyMap(),
    val accountFontOrder: List<String> = emptyList(),
    val fontAliases: Map<String, String> = emptyMap(),
    val allowUserResourceUpload: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("readingConfig", readingConfig)
        put("deviceConfig", deviceConfig)
        put("trial", trial)
        put("customThemes", customThemes)
        put("deviceThemes", deviceThemes)
        put("instanceThemes", instanceThemes)
        put("bookSettings", bookSettings)
        put("activePresetId", activePresetId)
        put("availableFonts", JSONArray(availableFonts))
        put("hiddenFontIDs", JSONArray(hiddenFontIDs.toList()))
        if (availableFontNames.isNotEmpty()) {
            put("availableFontNames", JSONObject(availableFontNames))
        }
        if (ownedAccountFontIDs.isNotEmpty()) {
            put("ownedAccountFontIDs", JSONArray(ownedAccountFontIDs.toList()))
        }
        if (instanceFontIDs.isNotEmpty()) {
            put("instanceFontIDs", JSONArray(instanceFontIDs.toList()))
        }
        if (fontPreferences.isNotEmpty()) {
            put("fontPreferences", JSONObject().apply {
                fontPreferences.forEach { (id, pref) -> put(id, pref.toJson()) }
            })
        }
        if (accountFontOrder.isNotEmpty()) {
            put("accountFontOrder", JSONArray(accountFontOrder))
        }
        if (fontAliases.isNotEmpty()) {
            put("fontAliases", JSONObject(fontAliases))
        }
        put("allowUserResourceUpload", allowUserResourceUpload)
    }

    val presets: Map<String, String>
        get() = presetNames(deviceConfig) + presetNames(readingConfig)

    val presetDetails: Map<String, Pair<Int, Double>>
        get() = presetMetrics(deviceConfig) + presetMetrics(readingConfig)

    fun isAccountPreset(id: String): Boolean = presetNames(readingConfig).containsKey(id)

    companion object {
        private fun presetNames(config: String?): Map<String, String> = buildMap {
            val presets = config?.let { runCatching { JSONObject(it).optJSONArray("presets") }.getOrNull() }
                ?: return@buildMap
            for (index in 0 until presets.length()) {
                val preset = presets.optJSONObject(index) ?: continue
                val id = preset.optString("id")
                val name = preset.optString("name")
                if (id.isNotBlank() && name.isNotBlank()) put(id, name)
            }
        }

        private fun presetMetrics(config: String?): Map<String, Pair<Int, Double>> = buildMap {
            val presets = config?.let { runCatching { JSONObject(it).optJSONArray("presets") }.getOrNull() }
                ?: return@buildMap
            for (index in 0 until presets.length()) {
                val preset = presets.optJSONObject(index) ?: continue
                val id = preset.optString("id").takeIf(String::isNotBlank) ?: continue
                val snapshot = preset.optJSONObject("snapshot") ?: continue
                put(id, snapshot.optInt("fontSize", 20) to snapshot.optDouble("lineHeight", 1.6))
            }
        }

        fun addPreset(config: JSONObject, preset: JSONObject) {
            val presets = config.optJSONArray("presets") ?: JSONArray()
            presets.put(preset)
            config.put("presets", presets)
        }

        fun removePreset(config: JSONObject, id: String) {
            val presets = config.optJSONArray("presets") ?: return
            for (index in 0 until presets.length()) {
                if (presets.optJSONObject(index)?.optString("id") != id) continue
                presets.remove(index)
                return
            }
        }

        fun fromJson(json: JSONObject): ReaderThemeSource {
            fun string(key: String) = if (json.isNull(key)) null else json.optString(key).takeIf { it.isNotBlank() }
            fun strings(key: String) = json.optJSONArray(key)?.let { array ->
                (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
            }.orEmpty()
            fun stringMap(key: String): Map<String, String> = json.optJSONObject(key)?.let { obj ->
                buildMap {
                    obj.keys().forEach { k ->
                        val v = obj.optString(k)
                        if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                    }
                }
            }.orEmpty()
            val prefs = json.optJSONObject("fontPreferences")?.let { obj ->
                buildMap {
                    obj.keys().forEach { k ->
                        FontPreference.fromJson(obj.optJSONObject(k))?.let { put(k, it) }
                    }
                }
            }.orEmpty()
            return ReaderThemeSource(
                readingConfig = string("readingConfig"),
                customThemes = string("customThemes"),
                instanceThemes = string("instanceThemes"),
                availableFonts = strings("availableFonts"),
                hiddenFontIDs = strings("hiddenFontIDs").toSet(),
                availableFontNames = stringMap("availableFontNames"),
                ownedAccountFontIDs = strings("ownedAccountFontIDs").toSet(),
                instanceFontIDs = strings("instanceFontIDs").toSet(),
                fontPreferences = prefs,
                accountFontOrder = strings("accountFontOrder"),
                fontAliases = stringMap("fontAliases"),
                allowUserResourceUpload = if (json.has("allowUserResourceUpload")) {
                    json.optBoolean("allowUserResourceUpload", true)
                } else {
                    true
                },
            )
        }

        fun applyPresetPatch(config: JSONObject, presetId: String, patch: JSONObject): Boolean {
            val presets = config.optJSONArray("presets") ?: return false
            for (index in 0 until presets.length()) {
                val preset = presets.optJSONObject(index) ?: continue
                if (preset.optString("id") != presetId) continue
                val snapshot = preset.optJSONObject("snapshot") ?: JSONObject()
                patch.keys().forEach { key -> snapshot.put(key, patch.get(key)) }
                preset.put("snapshot", snapshot)
                return true
            }
            return false
        }
    }
}

enum class ReaderOverrideGroup(val key: String) {
    FONT("font"),
    LAYOUT("layout"),
    DISPLAY("display"),
    THEME("theme");

    companion object {
        fun forField(key: String) = when (key) {
            "fontFamily", "fontSize", "fontWeight", "overrideBookFont" -> FONT
            "readingMode", "pageAnimation", "pageCurlEnabled", "chineseConversion", "cleanReading", "showFriendIdeas",
            "showHeader", "headerLeft", "headerCenter", "headerRight",
            "showFooter", "footerLeft", "footerCenter", "footerRight" -> DISPLAY
            "lightReadingThemeId", "darkReadingThemeId", "readingThemeMode" -> THEME
            else -> LAYOUT
        }
    }
}

/**
 * Full canonical device reader configuration mirroring `NATIVE_READING_DEFAULTS` in
 * `apps/web/src/reader-core/native-appearance.ts` and iOS `ReaderTheme`.
 */
data class ReaderAppearanceConfig(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val lightThemeId: String = ReaderThemePalette.PAPER.id,
    val darkThemeId: String = ReaderThemePalette.NIGHT.id,
    val fontSize: Int = 20,
    val lineHeight: Double = 1.6,
    val fontFamily: String = "system",
    val fontWeight: Int = 400,
    val overrideBookFont: Boolean = false,
    val paragraphSpacing: Double = 0.5,
    val letterSpacing: Double = 0.0,
    val indent: Double = 2.0,
    val textAlignJustify: Boolean = true,
    val horizontalPadding: Int = 24,
    val scrollHorizontalPadding: Int = 24,
    val verticalPadding: Int = 0,
    val scrollVerticalPadding: Int = 0,
    val pageWidth: Int = 0,
    val scrollPageWidth: Int = 0,
    val overrideBookLayout: Boolean = false,
    val pageTurnStyle: PageTurnStyle = PageTurnStyle.SLIDE,
    val pageAnimationWhenPaged: Boolean = true,
    val showHeader: Boolean = false,
    val showFooter: Boolean = true,
    val headerLeft: String = "none",
    val headerCenter: String = "none",
    val headerRight: String = "none",
    val footerLeft: String = "none",
    val footerCenter: String = "chapter",
    val footerRight: String = "none",
    val chapterTitleAlign: String = "start",
    val chapterTitleSize: Double = 1.4,
    val chapterTitleTopSpacing: Double = 1.5,
    val chapterTitleBottomSpacing: Double = 1.0,
    val chineseConversion: String = "off",
    val cleanReading: Boolean = false,
    val showFriendIdeas: Boolean = true,
) {
    companion object {
        fun fromSettings(g: JSONObject): ReaderAppearanceConfig {
            val readingMode = g.optString("readingMode", "page")
            val pageAnim = g.optBoolean("pageAnimation", true)
            val pageCurl = g.optBoolean("pageCurlEnabled", false)
            val style = when {
                readingMode == "scroll" -> PageTurnStyle.SCROLL
                pageCurl -> PageTurnStyle.CURL
                pageAnim -> PageTurnStyle.SLIDE
                else -> PageTurnStyle.FAST
            }
            return ReaderAppearanceConfig(
                themeMode = ThemeMode.fromId(g.optString("readingThemeMode", ThemeMode.SYSTEM.id)),
                lightThemeId = g.optString("lightReadingThemeId", ReaderThemePalette.PAPER.id),
                darkThemeId = g.optString("darkReadingThemeId", ReaderThemePalette.NIGHT.id),
                fontSize = g.optInt("fontSize", 20).coerceIn(12, 64),
                lineHeight = g.optDouble("lineHeight", 1.6).coerceIn(1.0, 3.0),
                fontFamily = g.optString("fontFamily", "system"),
                fontWeight = g.optInt("fontWeight", 400),
                overrideBookFont = g.optBoolean("overrideBookFont", false),
                paragraphSpacing = g.optDouble("paragraphSpacing", 0.5),
                letterSpacing = g.optDouble("letterSpacing", 0.0),
                indent = g.optDouble("indent", 2.0),
                textAlignJustify = g.optBoolean("textAlignJustify", true),
                horizontalPadding = g.optInt("pageHorizontalPadding", 24).coerceIn(0, 120),
                scrollHorizontalPadding = g.optInt("scrollHorizontalPadding", 24).coerceIn(0, 120),
                verticalPadding = g.optInt("pageVerticalPadding", 0).coerceIn(0, 120),
                scrollVerticalPadding = g.optInt("scrollVerticalPadding", 0).coerceIn(0, 120),
                pageWidth = g.optInt("pagePageWidth", 0),
                scrollPageWidth = g.optInt("scrollPageWidth", 0),
                overrideBookLayout = g.optBoolean("overrideBookLayout", false),
                pageTurnStyle = style,
                pageAnimationWhenPaged = pageAnim,
                showHeader = g.optBoolean("showHeader", false),
                showFooter = g.optBoolean("showFooter", true),
                headerLeft = g.optString("headerLeft", "none"),
                headerCenter = g.optString("headerCenter", "none"),
                headerRight = g.optString("headerRight", "none"),
                footerLeft = g.optString("footerLeft", "none"),
                footerCenter = g.optString("footerCenter", "chapter"),
                footerRight = g.optString("footerRight", "none"),
                chapterTitleAlign = g.optString("chapterTitleAlign", "start"),
                chapterTitleSize = g.optDouble("chapterTitleSize", 1.4),
                chapterTitleTopSpacing = g.optDouble("chapterTitleTopSpacing", 1.5),
                chapterTitleBottomSpacing = g.optDouble("chapterTitleBottomSpacing", 1.0),
                chineseConversion = g.optString("chineseConversion", "off"),
                showFriendIdeas = g.optBoolean("showFriendIdeas", true),
                cleanReading = g.optBoolean("cleanReading", false),
            )
        }
    }

    fun resolvedPalette(systemDark: Boolean): ReaderThemePalette {
        val useDark = when (themeMode) {
            ThemeMode.SYSTEM -> systemDark
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
        }
        val id = if (useDark) darkThemeId else lightThemeId
        return ReaderThemePalette.fromId(id) ?: if (useDark) ReaderThemePalette.NIGHT else ReaderThemePalette.PAPER
    }

    fun toCanonicalDeviceConfigJson(storedConfig: String? = null): String {
        val root = storedConfig?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        val global = (root.optJSONObject("global") ?: JSONObject()).apply {
            put("readingThemeMode", themeMode.id)
            put("lightReadingThemeId", lightThemeId)
            put("darkReadingThemeId", darkThemeId)
            put("fontSize", fontSize.coerceIn(12, 64))
            put("lineHeight", lineHeight.coerceIn(1.0, 3.0))
            put("fontFamily", fontFamily)
            put("fontWeight", fontWeight)
            put("overrideBookFont", overrideBookFont)
            put("paragraphSpacing", paragraphSpacing)
            put("letterSpacing", letterSpacing)
            put("indent", indent)
            put("textAlignJustify", textAlignJustify)
            put("pageHorizontalPadding", horizontalPadding.coerceIn(0, 120))
            put("scrollHorizontalPadding", scrollHorizontalPadding.coerceIn(0, 120))
            put("pageVerticalPadding", verticalPadding.coerceIn(0, 120))
            put("scrollVerticalPadding", scrollVerticalPadding.coerceIn(0, 120))
            put("pagePageWidth", pageWidth)
            put("scrollPageWidth", scrollPageWidth)
            put("overrideBookLayout", overrideBookLayout)
            put("readingMode", if (pageTurnStyle.isScrolled) "scroll" else "page")
            put("pageAnimation", if (pageTurnStyle.isScrolled) pageAnimationWhenPaged else pageTurnStyle.isAnimated)
            put("pageCurlEnabled", pageTurnStyle.isCurl)
            put("showHeader", showHeader)
            put("showFooter", showFooter)
            put("headerLeft", headerLeft)
            put("headerCenter", headerCenter)
            put("headerRight", headerRight)
            put("footerLeft", footerLeft)
            put("footerCenter", footerCenter)
            put("footerRight", footerRight)
            put("chapterTitleAlign", when (chapterTitleAlign) {
                "center" -> "center"
                "end", "right" -> "end"
                else -> "start"
            })
            put("chapterTitleSize", chapterTitleSize)
            put("chapterTitleTopSpacing", chapterTitleTopSpacing)
            put("chapterTitleBottomSpacing", chapterTitleBottomSpacing)
            put("chineseConversion", when (chineseConversion) {
                "simplified", "traditional" -> chineseConversion
                else -> "off"
            })
            put("cleanReading", cleanReading)
            put("showFriendIdeas", showFriendIdeas)
        }
        root.put("global", global)
        if (!root.has("presets")) root.put("presets", JSONArray())
        return root.toString()
    }
}

@Serializable
enum class ReadingSyncFailureKind {
    PROGRESS_CONFLICT,
    REVISION_CHANGED,
    PERMISSION,
    REJECTED,
    TRANSIENT,
}

@Serializable
data class SyncStatusSummary(
    val pendingCount: Int = 0,
    val rejectedCount: Int = 0,
    val lastSyncedAtMs: Long? = null,
)

sealed interface BookCoverChange {
    data object Unchanged : BookCoverChange
    data class Replace(val bytes: ByteArray, val mimeType: String = "image/jpeg", val extension: String = "jpg") : BookCoverChange
    data object Remove : BookCoverChange
}

enum class BookMetadataSourceField {
    TITLE, AUTHORS, DESCRIPTION, PUBLISHER, PUBLISHED, LANGUAGE, ISBN, SUBJECTS, SERIES, SERIES_INDEX;

    companion object {
        val privateAll: List<BookMetadataSourceField> = entries
        val collectedShared: List<BookMetadataSourceField> = listOf(TITLE, AUTHORS)
    }
}

data class BookMetadataSource(
    val kind: String, // "file" | "shared"
    val format: String? = null,
    val fileName: String? = null,
    val values: DeviceBookMetadata,
    val provenance: Map<String, String> = emptyMap(),
) {
    val isShared: Boolean get() = kind == "shared"

    fun textValue(field: BookMetadataSourceField): String = when (field) {
        BookMetadataSourceField.TITLE -> values.title.orEmpty()
        BookMetadataSourceField.AUTHORS -> values.authors.joinToString("、")
        BookMetadataSourceField.DESCRIPTION -> values.description.orEmpty()
        BookMetadataSourceField.PUBLISHER -> values.publisher.orEmpty()
        BookMetadataSourceField.PUBLISHED -> values.published.orEmpty()
        BookMetadataSourceField.LANGUAGE -> values.language.orEmpty()
        BookMetadataSourceField.ISBN -> values.isbn.orEmpty()
        BookMetadataSourceField.SUBJECTS -> values.subjects.joinToString(", ")
        BookMetadataSourceField.SERIES -> values.series.orEmpty()
        BookMetadataSourceField.SERIES_INDEX -> values.seriesIndex?.let {
            if (it % 1.0 == 0.0) it.toLong().toString() else it.toString()
        }.orEmpty()
    }

    fun hasSource(field: BookMetadataSourceField): Boolean {
        val key = when (field) {
            BookMetadataSourceField.TITLE -> "title"
            BookMetadataSourceField.AUTHORS -> "authors"
            BookMetadataSourceField.DESCRIPTION -> "description"
            BookMetadataSourceField.PUBLISHER -> "publisher"
            BookMetadataSourceField.PUBLISHED -> "published"
            BookMetadataSourceField.LANGUAGE -> "language"
            BookMetadataSourceField.ISBN -> "isbn"
            BookMetadataSourceField.SUBJECTS -> "subjects"
            BookMetadataSourceField.SERIES -> "series"
            BookMetadataSourceField.SERIES_INDEX -> "seriesIndex"
        }
        val prov = provenance[key]
        if (prov != null) return prov != "missing"
        return textValue(field).isNotBlank()
    }

    fun canRestore(field: BookMetadataSourceField, current: String): Boolean {
        if (!hasSource(field)) return false
        return current.trim() != textValue(field).trim()
    }

    fun hasAnyRestorableField(allowed: List<BookMetadataSourceField>, currentValue: (BookMetadataSourceField) -> String): Boolean =
        allowed.any { canRestore(it, currentValue(it)) }

    companion object {
        fun fromDeviceBook(book: DeviceBook): BookMetadataSource? {
            val fileMeta = book.fileMetadata ?: return null
            val prov = buildMap {
                if (!fileMeta.title.isNullOrBlank()) put("title", "file")
                if (fileMeta.authors.isNotEmpty()) put("authors", "file")
                if (!fileMeta.description.isNullOrBlank()) put("description", "file")
                if (!fileMeta.publisher.isNullOrBlank()) put("publisher", "file")
                if (!fileMeta.published.isNullOrBlank()) put("published", "file")
                if (!fileMeta.language.isNullOrBlank()) put("language", "file")
                if (!fileMeta.isbn.isNullOrBlank()) put("isbn", "file")
                if (fileMeta.subjects.isNotEmpty()) put("subjects", "file")
                if (!fileMeta.series.isNullOrBlank()) put("series", "file")
                if (fileMeta.seriesIndex != null) put("seriesIndex", "file")
            }
            return BookMetadataSource(
                kind = "file",
                format = book.format,
                fileName = book.fileName,
                values = fileMeta,
                provenance = prov,
            )
        }
    }
}

@Serializable
enum class BookShareDuration(val rawValue: String) {
    @SerialName("1h") ONE_HOUR("1h"),
    @SerialName("1d") ONE_DAY("1d"),
    @SerialName("7d") SEVEN_DAYS("7d"),
    @SerialName("30d") THIRTY_DAYS("30d"),
    @SerialName("permanent") PERMANENT("permanent");

    companion object {
        fun fromRaw(raw: String?): BookShareDuration? = entries.firstOrNull { it.rawValue == raw }
    }
}

@Serializable
data class BookShareLink(
    val url: String,
    val duration: BookShareDuration,
    @SerialName("expiresAt") val expiresAtMs: Long? = null,
)

data class BookShareContext(
    val versionId: String,
    val libraryId: String?,
    val title: String,
    val versionLabel: String?,
    val format: String,
    val userId: String,
) {
    val badge: String
        get() = listOfNotNull(versionLabel?.takeIf { it.isNotBlank() }, format.uppercase(Locale.ROOT).takeIf { it.isNotBlank() })
            .joinToString(" · ")
}

@Serializable
data class MetadataLookupKeys(
    val googlebooks: String? = null,
    val weread: String? = null,
)

@Serializable
data class MetadataLookupConfiguration(
    val googlebooks: Boolean = false,
    val weread: Boolean = false,
    val keys: MetadataLookupKeys? = null,
)

data class MetadataLookupProvider(
    val id: String,
    val label: String,
    val isPersonal: Boolean = false,
    val hasDetail: Boolean = false,
    val hasIcon: Boolean = false,
    val isDevicePersonal: Boolean = false,
)

data class MetadataSearchCandidate(
    val id: String,
    val provider: String,
    val title: String,
    val authors: List<String> = emptyList(),
    val description: String? = null,
    val publisher: String? = null,
    val published: String? = null,
    val isbn: String? = null,
    val language: String? = null,
    val coverUrl: String? = null,
    val sourceUrl: String = "",
    val series: String? = null,
    val seriesIndex: String? = null,
    val subjects: List<String> = emptyList(),
    val category: String? = null,
    val tags: List<String> = emptyList(),
    val execution: MetadataExecution? = null,
) {
    fun merging(detail: MetadataSearchCandidate): MetadataSearchCandidate {
        fun pick(primary: String?, fallback: String?): String? =
            primary?.takeIf { it.isNotBlank() } ?: fallback
        return copy(
            title = detail.title.takeIf { it.isNotBlank() } ?: title,
            authors = detail.authors.ifEmpty { authors },
            description = pick(detail.description, description),
            publisher = pick(detail.publisher, publisher),
            published = pick(detail.published, published),
            isbn = pick(detail.isbn, isbn),
            language = pick(detail.language, language),
            coverUrl = pick(detail.coverUrl, coverUrl),
            sourceUrl = if (detail.sourceUrl.isBlank() || detail.sourceUrl == "https://weread.qq.com/") {
                sourceUrl.ifBlank { detail.sourceUrl }
            } else {
                detail.sourceUrl
            },
            series = pick(detail.series, series),
            seriesIndex = pick(detail.seriesIndex, seriesIndex),
            subjects = detail.subjects.ifEmpty { subjects },
            category = pick(detail.category, category),
            tags = detail.tags.ifEmpty { tags },
        )
    }
}

data class MetadataLookupDraft(
    val title: String = "",
    val authors: List<String> = emptyList(),
    val description: String = "",
    val categoryPath: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val publisher: String = "",
    val published: String = "",
    val language: String = "",
    val isbn: String = "",
    val series: String = "",
    val seriesIndex: String = "",
    val subjects: List<String> = emptyList(),
    val hasCover: Boolean = false,
)

data class MetadataLookupSelection(
    val title: String? = null,
    val authors: List<String>? = null,
    val description: String? = null,
    val publisher: String? = null,
    val published: String? = null,
    val language: String? = null,
    val isbn: String? = null,
    val series: String? = null,
    val seriesIndex: String? = null,
    val subjects: List<String>? = null,
    val category: String? = null,
    val tags: List<String>? = null,
    val coverBytes: ByteArray? = null,
    val coverDownloadFailed: Boolean = false,
)

enum class BookExportFormatChoice(val format: String) {
    EPUB("epub"),
    TXT("txt"),
}

sealed interface BookExportProgress {
    data object Waiting : BookExportProgress
    data class Downloading(val loadedBytes: Long, val totalBytes: Long?) : BookExportProgress
}

data class BookExportTarget(
    val id: String,
    val title: String,
    val sourceFormat: String,
    val versionLabel: String? = null,
    val deviceBook: DeviceBook? = null,
    val serverBook: ServerBook? = null,
) {
    val isDevice: Boolean get() = deviceBook != null
    val badge: String
        get() = listOfNotNull(versionLabel?.takeIf { it.isNotBlank() }, sourceFormat.uppercase(Locale.ROOT))
            .joinToString(" · ")
}

fun formatReadingProgress(progressPercent: Double): String? {
    if (!progressPercent.isFinite() || progressPercent <= 0.0) return null
    if (progressPercent < 1.0) return "<1%"
    if (progressPercent >= 100.0) return "100%"
    return "${progressPercent.roundToInt().coerceAtMost(99)}%"
}

fun sha256Hex(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(Locale.US, it) }
}
