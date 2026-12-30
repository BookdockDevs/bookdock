package app.bookdock.android.model

import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

enum class ReaderThemeResourceScope(val rawValue: String) {
    DEVICE("device"),
    ACCOUNT("account"),
    INSTANCE("instance");

    companion object {
        fun fromRaw(raw: String?): ReaderThemeResourceScope? = entries.firstOrNull { it.rawValue == raw }
    }
}

data class ReaderResourceKey(
    val kind: String,
    val id: String,
    val scope: ReaderThemeResourceScope,
)

data class ReaderImageRef(
    val id: String,
    val name: String,
    val data: ByteArray? = null,
    val mime: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ReaderImageRef) return false
        return id == other.id && name == other.name && mime == other.mime &&
            ((data == null && other.data == null) || (data != null && other.data != null && data.contentEquals(other.data)))
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + (mime?.hashCode() ?: 0)
        result = 31 * result + (data?.contentHashCode() ?: 0)
        return result
    }

    companion object {
        fun fromJson(obj: JSONObject?): ReaderImageRef? {
            if (obj == null) return null
            val id = obj.optString("id").takeIf { it.isNotBlank() && !obj.isNull("id") } ?: return null
            val name = obj.optString("name").takeIf { it.isNotBlank() && !obj.isNull("name") } ?: id
            return ReaderImageRef(id = id, name = name)
        }
    }
}

data class ReaderPaletteDraft(
    val id: String? = null,
    val name: String = "",
    val backgroundHex: String = "#F4ECE4",
    val foregroundHex: String = "#2C2622",
    val accentHex: String = "#8A7A5F",
    val scope: ReaderThemeResourceScope = ReaderThemeResourceScope.DEVICE,
    val outsideHex: String? = null,
    val wallpaper: ReaderImageRef? = null,
    val opacity: Double? = null,
    val blur: Double? = null,
    val newId: String = UUID.randomUUID().toString().lowercase(Locale.ROOT),
) {
    val resourceId: String get() = id ?: newId
}

data class ReaderCssCardDraft(
    val id: String? = null,
    val name: String = "",
    val assets: List<ReaderImageRef> = emptyList(),
    val contentCss: String = "",
    val scope: ReaderThemeResourceScope = ReaderThemeResourceScope.DEVICE,
    val newId: String = UUID.randomUUID().toString().lowercase(Locale.ROOT),
) {
    val resourceId: String get() = id ?: newId
}

data class ReaderRuleLine(
    val style: String,
    val color: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("style", style)
        if (!color.isNullOrBlank()) put("color", color)
    }

    companion object {
        fun fromJson(obj: JSONObject?): ReaderRuleLine? {
            if (obj == null) return null
            val style = obj.optString("style").takeIf { it.isNotBlank() && !obj.isNull("style") } ?: return null
            val color = if (obj.isNull("color")) null else obj.optString("color").takeIf { it.isNotBlank() }
            return ReaderRuleLine(style = style, color = color)
        }
    }
}

data class ReaderRuleStyle(
    val textColor: String? = null,
    val backgroundColor: String? = null,
    val underline: Boolean? = null,
    val line: ReaderRuleLine? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        if (!textColor.isNullOrBlank()) put("textColor", textColor)
        if (!backgroundColor.isNullOrBlank()) put("backgroundColor", backgroundColor)
        if (underline != null) put("underline", underline)
        if (line != null) put("line", line.toJson())
    }

    companion object {
        fun fromJson(obj: JSONObject?): ReaderRuleStyle? {
            if (obj == null) return null
            fun optStr(key: String) = if (obj.isNull(key)) null else obj.optString(key).takeIf { it.isNotBlank() }
            return ReaderRuleStyle(
                textColor = optStr("textColor"),
                backgroundColor = optStr("backgroundColor"),
                underline = if (obj.has("underline") && !obj.isNull("underline")) obj.optBoolean("underline") else null,
                line = ReaderRuleLine.fromJson(obj.optJSONObject("line")),
            )
        }
    }
}

data class ReaderHighlightGroup(
    val index: Int,
    val style: ReaderRuleStyle = ReaderRuleStyle(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("index", index)
        .put("style", style.toJson())

    companion object {
        fun fromJson(obj: JSONObject?): ReaderHighlightGroup? {
            if (obj == null || !obj.has("index") || obj.isNull("index")) return null
            val index = obj.optInt("index", -1)
            if (index < 1) return null
            return ReaderHighlightGroup(
                index = index,
                style = ReaderRuleStyle.fromJson(obj.optJSONObject("style")) ?: ReaderRuleStyle(),
            )
        }
    }
}

data class ReaderHighlightRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val pattern: String = "",
    val isRegex: Boolean = false,
    val enabled: Boolean = true,
    val sampleText: String? = null,
    val style: ReaderRuleStyle? = null,
    val groups: List<ReaderHighlightGroup>? = null,
) {
    fun toJson(includeId: Boolean = true): JSONObject = JSONObject().apply {
        if (includeId) put("id", id)
        put("name", name)
        put("pattern", pattern)
        put("isRegex", isRegex)
        put("enabled", enabled)
        if (!sampleText.isNullOrEmpty()) put("sampleText", sampleText)
        if (style != null) put("style", style.toJson())
        if (groups != null) {
            val arr = JSONArray()
            groups.forEach { arr.put(it.toJson()) }
            put("groups", arr)
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): ReaderHighlightRule {
            val groupsArr = obj.optJSONArray("groups")
            val groups = if (groupsArr != null) {
                buildList<ReaderHighlightGroup> {
                    for (i in 0 until groupsArr.length()) {
                        ReaderHighlightGroup.fromJson(groupsArr.optJSONObject(i))?.let { add(it) }
                    }
                }
            } else {
                null
            }
            return ReaderHighlightRule(
                id = obj.optString("id").takeIf { it.isNotBlank() && !obj.isNull("id") } ?: UUID.randomUUID().toString(),
                name = obj.optString("name", ""),
                pattern = obj.optString("pattern", ""),
                isRegex = obj.optBoolean("isRegex", false),
                enabled = if (obj.has("enabled") && !obj.isNull("enabled")) obj.optBoolean("enabled", true) else true,
                sampleText = if (obj.isNull("sampleText")) null else obj.optString("sampleText").takeIf { it.isNotEmpty() },
                style = ReaderRuleStyle.fromJson(obj.optJSONObject("style")),
                groups = groups,
            )
        }
    }
}

data class ReaderCombination(
    val paletteId: String? = null,
    val cssId: String? = null,
    val highlightIds: List<String> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        if (paletteId != null) put("paletteId", paletteId)
        if (cssId != null) put("cssId", cssId)
        put("highlightIds", JSONArray(highlightIds))
    }

    companion object {
        fun fromJson(obj: JSONObject?): ReaderCombination {
            if (obj == null) return ReaderCombination()
            val hlArr = obj.optJSONArray("highlightIds")
            val highlights = buildList {
                if (hlArr != null) {
                    for (i in 0 until hlArr.length()) {
                        val value = hlArr.optString(i)
                        if (value.isNotBlank()) add(value)
                    }
                }
            }
            return ReaderCombination(
                paletteId = if (obj.isNull("paletteId")) null else obj.optString("paletteId").takeIf { it.isNotBlank() },
                cssId = if (obj.isNull("cssId")) null else obj.optString("cssId").takeIf { it.isNotBlank() },
                highlightIds = highlights,
            )
        }
    }
}

data class ReaderDefinition(
    val id: String = UUID.randomUUID().toString().lowercase(Locale.ROOT),
    val kind: String,
    val originalId: String? = null,
    val scope: ReaderThemeResourceScope = ReaderThemeResourceScope.DEVICE,
    val rule: ReaderHighlightRule = ReaderHighlightRule(),
    val cards: ReaderCombination = ReaderCombination(),
) {
    val resourceId: String get() = originalId ?: id

    fun fields(): JSONObject = if (kind == "themes") {
        JSONObject()
            .put("name", rule.name)
            .put("cards", cards.toJson())
    } else {
        rule.toJson(includeId = false)
    }

    fun recordSavedComponent(
        draft: ReaderComponentDraft,
        components: MutableList<ReaderComponentDraft>,
    ): ReaderDefinition {
        var nextCards = cards
        val item: ReaderComponentDraft = when (draft) {
            is ReaderComponentDraft.Palette -> {
                val value = draft.draft
                if (value.id == null) nextCards = nextCards.copy(paletteId = draft.id)
                ReaderComponentDraft.Palette(
                    value.copy(
                        id = draft.id,
                        wallpaper = value.wallpaper?.copy(data = null),
                    ),
                )
            }
            is ReaderComponentDraft.Css -> {
                val value = draft.draft
                if (value.id == null) nextCards = nextCards.copy(cssId = draft.id)
                ReaderComponentDraft.Css(
                    value.copy(
                        id = draft.id,
                        assets = value.assets.map { it.copy(data = null) },
                    ),
                )
            }
            is ReaderComponentDraft.Definition -> {
                val value = draft.definition
                if (value.originalId == null && draft.id !in nextCards.highlightIds) {
                    nextCards = nextCards.copy(highlightIds = nextCards.highlightIds + draft.id)
                }
                ReaderComponentDraft.Definition(
                    ReaderDefinition(
                        kind = value.kind,
                        originalId = draft.id,
                        scope = value.scope,
                        rule = value.rule,
                    ),
                )
            }
        }
        components.removeAll { it.kind == item.kind && it.id == item.id }
        components.add(item)
        return copy(cards = nextCards)
    }
}

sealed interface ReaderComponentDraft {
    val id: String
    val name: String
    val kind: String
    val scope: ReaderThemeResourceScope

    data class Palette(val draft: ReaderPaletteDraft) : ReaderComponentDraft {
        override val id: String get() = draft.resourceId
        override val name: String get() = draft.name
        override val kind: String get() = "palettes"
        override val scope: ReaderThemeResourceScope get() = draft.scope
    }

    data class Css(val draft: ReaderCssCardDraft) : ReaderComponentDraft {
        override val id: String get() = draft.resourceId
        override val name: String get() = draft.name
        override val kind: String get() = "css"
        override val scope: ReaderThemeResourceScope get() = draft.scope
    }

    data class Definition(val definition: ReaderDefinition) : ReaderComponentDraft {
        override val id: String get() = definition.resourceId
        override val name: String get() = definition.rule.name
        override val kind: String get() = definition.kind
        override val scope: ReaderThemeResourceScope get() = definition.scope
    }
}

data class ReaderTrial(
    val id: String = UUID.randomUUID().toString(),
    val draft: ReaderComponentDraft,
    val parent: ReaderDefinition? = null,
    val saved: List<ReaderComponentDraft> = emptyList(),
    val cursorStart: Int? = null,
    val cursorEnd: Int? = null,
) {
    fun previewDraft(trialLabel: String): ReaderComponentDraft = when (draft) {
        is ReaderComponentDraft.Palette -> ReaderComponentDraft.Palette(draft.draft.copy(name = trialLabel))
        is ReaderComponentDraft.Css -> ReaderComponentDraft.Css(draft.draft.copy(name = trialLabel))
        is ReaderComponentDraft.Definition -> ReaderComponentDraft.Definition(
            draft.definition.copy(rule = draft.definition.rule.copy(name = trialLabel)),
        )
    }
}

data class ThemeCssIssue(
    val line: Int,
    val message: String,
)

/**
 * Abstraction over `native-catalog.js` so domain logic and transfer helpers
 * remain JVM-testable without an Android WebView.
 */
interface ThemeCatalogOps {
    suspend fun initialThemeLibrary(): String
    suspend fun normalizeThemeLibrary(raw: String): String
    suspend fun smartColors(backgroundHex: String): Map<String, String>
    suspend fun themeFontIds(css: String): List<String>
    suspend fun remapThemeCss(css: String, images: Map<String, String>, fonts: Map<String, String>): String
    suspend fun cssIssues(css: String, assetIds: List<String>): List<ThemeCssIssue>
    suspend fun highlightIssue(ruleJson: JSONObject): String
    suspend fun captureCount(ruleJson: JSONObject): Int
}

class ThemeLibraryConflictException(message: String = "Theme resource conflict") : RuntimeException(message)
class ThemeResourceUnavailableException(message: String = "Theme resource unavailable") : RuntimeException(message)
class ThemeResourceInvalidException(message: String = "Invalid theme resource") : RuntimeException(message)

class ReaderThemeSelectionIndex(
    device: String?,
    account: String?,
    ownedInstance: String?,
) {
    private val sources = mutableMapOf<String, MutableMap<String, ReaderThemeResourceScope>>()

    init {
        val entries = listOf(
            ReaderThemeResourceScope.INSTANCE to ownedInstance,
            ReaderThemeResourceScope.ACCOUNT to account,
            ReaderThemeResourceScope.DEVICE to device,
        )
        for ((scope, raw) in entries) {
            if (raw.isNullOrBlank()) continue
            val normalized = if (scope == ReaderThemeResourceScope.INSTANCE) {
                runCatching { ReaderThemeLibraryHelper.instanceThemeLibrary(raw) }.getOrNull() ?: continue
            } else {
                raw
            }
            val library = runCatching { ReaderThemeLibraryHelper.themeLibraryObject(normalized) }.getOrNull() ?: continue
            for (kind in ReaderThemeLibraryHelper.ALL_KINDS) {
                val arr = library.optJSONArray(kind) ?: continue
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val id = item.optString("id").takeIf { it.isNotBlank() && !item.isNull("id") } ?: continue
                    if ((kind == "themes" || kind == "palettes") && id in ReaderThemeLibraryHelper.builtInPaletteIDs) continue
                    sources.getOrPut(kind) { mutableMapOf() }[id] = scope
                }
            }
        }
    }

    fun editableScope(kind: String, id: String): ReaderThemeResourceScope? = sources[kind]?.get(id)

    fun key(kind: String, id: String): ReaderResourceKey? =
        editableScope(kind, id)?.let { ReaderResourceKey(kind = kind, id = id, scope = it) }
}

object ReaderThemeLibraryHelper {
    val ALL_KINDS = listOf("themes", "palettes", "css", "highlights")
    val builtInPaletteIDs: Set<String> = setOf("paper", "cream", "sepia", "night")
    const val MAX_THEME_LIBRARY_BYTES = 32L * 1024L * 1024L
    const val MAX_CSS_ASSETS = 32

    fun emptyLibrary(): JSONObject = JSONObject()
        .put("version", 3)
        .put("palettes", JSONArray())
        .put("css", JSONArray())
        .put("highlights", JSONArray())
        .put("themes", JSONArray())

    fun themeLibraryObject(source: String?, normalizeLegacy: ((String) -> String)? = null): JSONObject {
        if (source.isNullOrBlank()) return emptyLibrary()
        val trimmed = source.trim()
        if (trimmed.startsWith("[")) {
            val normalized = normalizeLegacy?.invoke(trimmed)
                ?: throw ThemeResourceInvalidException("Legacy theme array requires normalization")
            return themeLibraryObject(normalized, normalizeLegacy = null)
        }
        val obj = runCatching { JSONObject(trimmed) }.getOrNull()
            ?: throw ThemeResourceInvalidException("Invalid theme library JSON")
        val version = obj.optInt("version", -1)
        if (version !in setOf(2, 3)) {
            throw ThemeResourceInvalidException("Unsupported theme library version: $version")
        }
        for (kind in ALL_KINDS) {
            if (obj.optJSONArray(kind) == null) {
                throw ThemeResourceInvalidException("Missing theme library array: $kind")
            }
        }
        return obj
    }

    fun instanceThemeLibrary(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val obj = runCatching { JSONObject(raw) }.getOrNull()
            ?: throw ThemeResourceInvalidException("Invalid instance theme library JSON")
        obj.put("version", 3)
        return canonicalJson(obj)
    }

    fun personalThemeLibrary(
        raw: String?,
        defaultsRaw: String?,
        normalizeLegacy: ((String) -> String)? = null,
    ): JSONObject {
        val library = themeLibraryObject(raw, normalizeLegacy)
        val defaults = if (!defaultsRaw.isNullOrBlank()) themeLibraryObject(defaultsRaw) else builtInDefaultsLibrary()
        for (kind in listOf("palettes", "themes")) {
            val existing = library.optJSONArray(kind) ?: JSONArray()
            val ids = mutableSetOf<String>()
            for (i in 0 until existing.length()) {
                existing.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }?.let(ids::add)
            }
            val merged = JSONArray()
            val defaultArr = defaults.optJSONArray(kind) ?: JSONArray()
            for (i in 0 until defaultArr.length()) {
                val item = defaultArr.optJSONObject(i) ?: continue
                val id = item.optString("id")
                if (id.isNotBlank() && id !in ids) {
                    merged.put(deepCopyJsonObject(item))
                }
            }
            for (i in 0 until existing.length()) {
                merged.put(existing.get(i))
            }
            library.put(kind, merged)
        }
        return library
    }

    fun builtInDefaultsLibrary(): JSONObject {
        val palettes = JSONArray()
        val themes = JSONArray()
        for (p in ReaderThemePalette.entries) {
            val colors = JSONObject()
                .put("bg", p.backgroundHex)
                .put("outsideBg", p.backgroundHex)
                .put("pageBg", p.backgroundHex)
                .put("fg", p.foregroundHex)
                .put("primary", p.accentHex)
            palettes.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.id)
                    .put("colors", colors),
            )
            themes.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.id)
                    .put(
                        "cards",
                        JSONObject()
                            .put("paletteId", p.id)
                            .put("cssId", JSONObject.NULL)
                            .put("highlightIds", JSONArray()),
                    ),
            )
        }
        return emptyLibrary()
            .put("palettes", palettes)
            .put("themes", themes)
    }

    fun findRecord(kind: String, id: String, inLibrary: JSONObject?): JSONObject? {
        val arr = inLibrary?.optJSONArray(kind) ?: return null
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.optString("id") == id) return item
        }
        return null
    }

    fun findPalette(id: String, raw: String?, defaultsRaw: String? = null): ReaderPaletteDraft? {
        val item = runCatching { findRecord("palettes", id, themeLibraryObject(raw)) }.getOrNull()
            ?: defaultsRaw?.let { runCatching { findRecord("palettes", id, themeLibraryObject(it)) }.getOrNull() }
            ?: return null
        val name = item.optString("name").takeIf { it.isNotBlank() } ?: return null
        val colors = item.optJSONObject("colors")
        val bg = colors?.optString("pageBg")?.takeIf { it.isNotBlank() }
            ?: colors?.optString("bg")?.takeIf { it.isNotBlank() }
            ?: "#F4F4F4"
        val outside = colors?.optString("outsideBg")?.takeIf { it.isNotBlank() }
            ?: colors?.optString("bg")?.takeIf { it.isNotBlank() }
        val fg = colors?.optString("fg")?.takeIf { it.isNotBlank() } ?: "#1C1917"
        val accent = colors?.optString("primary")?.takeIf { it.isNotBlank() }
            ?: colors?.optString("accent")?.takeIf { it.isNotBlank() }
            ?: "#57534E"
        val wallpaperId = item.optString("wallpaperAssetId")
            .takeIf { item.has("wallpaperAssetId") && !item.isNull("wallpaperAssetId") && it.isNotBlank() }
        val wallpaperName = item.optString("wallpaperFileName")
            .takeIf { item.has("wallpaperFileName") && !item.isNull("wallpaperFileName") && it.isNotBlank() }
        val opacity = if (item.has("wallpaperOpacity") && !item.isNull("wallpaperOpacity")) {
            item.optDouble("wallpaperOpacity").takeIf { it.isFinite() }
        } else null
        val blur = if (item.has("wallpaperBlur") && !item.isNull("wallpaperBlur")) {
            item.optDouble("wallpaperBlur").takeIf { it.isFinite() }
        } else null
        return ReaderPaletteDraft(
            id = id,
            name = name,
            backgroundHex = bg,
            foregroundHex = fg,
            accentHex = accent,
            scope = ReaderThemeResourceScope.DEVICE,
            outsideHex = if (outside != null && !outside.equals(bg, ignoreCase = true)) outside else null,
            wallpaper = wallpaperId?.let { ReaderImageRef(id = it, name = wallpaperName ?: it) },
            opacity = opacity,
            blur = blur,
        )
    }

    fun findCssCard(id: String, raw: String?): ReaderCssCardDraft? {
        val item = runCatching { findRecord("css", id, themeLibraryObject(raw)) }.getOrNull() ?: return null
        val name = item.optString("name").takeIf { it.isNotBlank() } ?: return null
        val assetsArr = item.optJSONArray("assets")
        val assets = buildList {
            if (assetsArr != null) {
                for (i in 0 until assetsArr.length()) {
                    ReaderImageRef.fromJson(assetsArr.optJSONObject(i))?.let(::add)
                }
            }
        }
        return ReaderCssCardDraft(
            id = id,
            name = name,
            assets = assets,
            contentCss = item.optString("contentCss", ""),
            scope = ReaderThemeResourceScope.DEVICE,
        )
    }

    fun findHighlight(id: String, raw: String?): ReaderHighlightRule? {
        val item = runCatching { findRecord("highlights", id, themeLibraryObject(raw)) }.getOrNull() ?: return null
        return ReaderHighlightRule.fromJson(item)
    }

    fun cardScope(
        kind: String,
        id: String,
        deviceRaw: String?,
        accountRaw: String?,
    ): ReaderThemeResourceScope? {
        if ((kind == "palettes" || kind == "themes") && id in builtInPaletteIDs) return null
        for ((scope, raw) in listOf(
            ReaderThemeResourceScope.DEVICE to deviceRaw,
            ReaderThemeResourceScope.ACCOUNT to accountRaw,
        )) {
            val library = raw?.let { runCatching { themeLibraryObject(it) }.getOrNull() } ?: continue
            if (findRecord(kind, id, library) != null) return scope
        }
        return null
    }

    fun upsert(
        kind: String,
        id: String?,
        newId: String,
        fields: JSONObject,
        library: JSONObject,
    ) {
        val list = library.optJSONArray(kind) ?: JSONArray().also { library.put(kind, it) }
        val existingIndex = if (id != null) {
            (0 until list.length()).firstOrNull { list.optJSONObject(it)?.optString("id") == id } ?: -1
        } else {
            -1
        }
        if (existingIndex >= 0) {
            val entry = deepCopyJsonObject(list.getJSONObject(existingIndex))
            if (kind == "highlights") {
                entry.remove("style")
                entry.remove("groups")
            }
            val keys = fields.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                entry.put(key, deepCopyValue(fields.get(key)))
            }
            if (kind == "palettes" && (!fields.has("wallpaperAssetId") || fields.isNull("wallpaperAssetId"))) {
                entry.remove("wallpaperAssetId")
                entry.remove("wallpaperFileName")
                entry.remove("wallpaperOpacity")
                entry.remove("wallpaperBlur")
            }
            list.put(existingIndex, entry)
        } else {
            if (id != null && !(kind in setOf("themes", "palettes") && id in builtInPaletteIDs)) {
                throw ThemeLibraryConflictException("Missing existing resource: $kind/$id")
            }
            val resolvedId = id ?: newId
            for (i in 0 until list.length()) {
                if (list.optJSONObject(i)?.optString("id") == resolvedId) {
                    throw ThemeLibraryConflictException("Duplicate resource id: $kind/$resolvedId")
                }
            }
            val entry = deepCopyJsonObject(fields)
            entry.put("id", resolvedId)
            list.put(entry)
        }
        library.put(kind, list)
    }

    fun upsertPalette(draft: ReaderPaletteDraft, library: JSONObject) {
        val outside = draft.outsideHex ?: draft.backgroundHex
        val entry = JSONObject()
            .put("name", draft.name)
            .put(
                "colors",
                JSONObject()
                    .put("bg", outside)
                    .put("outsideBg", outside)
                    .put("pageBg", draft.backgroundHex)
                    .put("fg", draft.foregroundHex)
                    .put("primary", draft.accentHex),
            )
        val wallpaper = draft.wallpaper
        if (wallpaper != null) {
            entry.put("wallpaperAssetId", wallpaper.id)
            entry.put("wallpaperFileName", wallpaper.name)
            if (draft.opacity != null) entry.put("wallpaperOpacity", draft.opacity)
            if (draft.blur != null) entry.put("wallpaperBlur", draft.blur)
        }
        upsert("palettes", draft.id, draft.newId, entry, library)
    }

    fun upsertCssCard(draft: ReaderCssCardDraft, library: JSONObject) {
        val assetsArr = JSONArray()
        for (asset in draft.assets) {
            assetsArr.put(JSONObject().put("id", asset.id).put("name", asset.name))
        }
        val entry = JSONObject()
            .put("name", draft.name)
            .put("contentCss", draft.contentCss)
            .put("uiCss", "")
            .put("assets", assetsArr)
        upsert("css", draft.id, draft.newId, entry, library)
    }

    /**
     * Exact port of iOS `ReaderThemeLibraryHelper.removeCards(_:from:)`:
     * removes selected items, strips deleted references from theme combinations,
     * and deletes any theme combination left with zero components.
     * Returns `(affected, removed)`.
     */
    fun removeCards(keys: Set<ReaderResourceKey>, library: JSONObject): Pair<Int, Int> {
        val idsByKind = keys.groupBy({ it.kind }, { it.id }).mapValues { it.value.toSet() }
        for ((kind, selectedIds) in idsByKind) {
            val items = library.optJSONArray(kind) ?: continue
            val kept = JSONArray()
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                if (item.optString("id") !in selectedIds) {
                    kept.put(item)
                }
            }
            library.put(kind, kept)
        }

        val themes = library.optJSONArray("themes") ?: return 0 to 0
        val deletedPalettes = idsByKind["palettes"].orEmpty()
        val deletedCss = idsByKind["css"].orEmpty()
        val deletedHighlights = idsByKind["highlights"].orEmpty()

        var affected = 0
        var removed = 0
        val nextThemes = JSONArray()
        for (i in 0 until themes.length()) {
            val theme = themes.optJSONObject(i) ?: continue
            val cardsObj = theme.optJSONObject("cards")
            if (cardsObj == null) {
                nextThemes.put(theme)
                continue
            }
            val cards = deepCopyJsonObject(cardsObj)
            var changed = false
            val paletteId = if (cards.isNull("paletteId")) null else cards.optString("paletteId").takeIf { it.isNotBlank() }
            if (paletteId != null && paletteId in deletedPalettes) {
                cards.remove("paletteId")
                changed = true
            }
            val cssId = if (cards.isNull("cssId")) null else cards.optString("cssId").takeIf { it.isNotBlank() }
            if (cssId != null && cssId in deletedCss) {
                cards.put("cssId", JSONObject.NULL)
                changed = true
            }
            val hlArr = cards.optJSONArray("highlightIds")
            if (hlArr != null && deletedHighlights.isNotEmpty()) {
                val remaining = JSONArray()
                var hlChanged = false
                for (j in 0 until hlArr.length()) {
                    val hid = hlArr.optString(j)
                    if (hid in deletedHighlights) {
                        hlChanged = true
                    } else {
                        remaining.put(hid)
                    }
                }
                if (hlChanged) {
                    cards.put("highlightIds", remaining)
                    changed = true
                }
            }
            if (!changed) {
                nextThemes.put(theme)
                continue
            }
            affected++
            val hasPalette = !cards.isNull("paletteId") && cards.optString("paletteId").isNotBlank()
            val hasCss = !cards.isNull("cssId") && cards.optString("cssId").isNotBlank()
            val hasHighlights = (cards.optJSONArray("highlightIds")?.length() ?: 0) > 0
            if (!hasPalette && !hasCss && !hasHighlights) {
                removed++
                continue
            }
            val updated = deepCopyJsonObject(theme)
            updated.put("cards", cards)
            nextThemes.put(updated)
        }
        library.put("themes", nextThemes)
        return affected to removed
    }

    fun isValidHexColor(raw: String): Boolean =
        raw.length == 7 && raw[0] == '#' && raw.drop(1).all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    fun hexFromRgb(r: Int, g: Int, b: Int): String =
        String.format(Locale.US, "#%02X%02X%02X", r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))

    fun deepCopyJsonObject(src: JSONObject): JSONObject = JSONObject(src.toString())

    fun deepCopyJsonArray(src: JSONArray): JSONArray = JSONArray(src.toString())

    private fun deepCopyValue(value: Any): Any = when (value) {
        is JSONObject -> deepCopyJsonObject(value)
        is JSONArray -> deepCopyJsonArray(value)
        else -> value
    }

    /**
     * Produces a deterministic JSON serialization (sorted keys recursively) for
     * optimistic equality comparisons mirroring iOS `ReaderTheme.serialize`.
     */
    fun canonicalJson(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> {
            val keys = value.keys().asSequence().toList().sorted()
            keys.joinToString(prefix = "{", postfix = "}", separator = ",") { k ->
                "${JSONObject.quote(k)}:${canonicalJson(value.opt(k))}"
            }
        }
        is JSONArray -> {
            (0 until value.length()).joinToString(prefix = "[", postfix = "]", separator = ",") { i ->
                canonicalJson(value.opt(i))
            }
        }
        is String -> JSONObject.quote(value)
        is Number, is Boolean -> value.toString()
        else -> JSONObject.quote(value.toString())
    }

    fun jsonEqual(a: JSONObject?, b: JSONObject?): Boolean =
        canonicalJson(a ?: JSONObject()) == canonicalJson(b ?: JSONObject())
}

/**
 * Only fresh, operation-specific asset IDs are eligible for rollback cleanup.
 * Mirrors iOS `ThemeUploads` (`ReadingResources.swift`).
 */
class ThemeUploads(val account: ServerAccount?) {
    val ids = mutableListOf<String>()
    var canRollback: Boolean = true

    suspend fun rollback(deleteAsset: suspend (String) -> Unit, currentAccount: () -> ServerAccount?) {
        if (!canRollback || ids.isEmpty() || account == null) return
        for (id in ids.toList()) {
            if (currentAccount() != account) return
            runCatching { deleteAsset(id) }
        }
    }
}

data class ReaderThemeDeletion(
    val account: ServerAccount?,
    val shared: MutableList<JSONObject> = mutableListOf(),
    var personal: Change? = null,
    var device: Change? = null,
) {
    val isEmpty: Boolean get() = shared.isEmpty() && personal == null && device == null

    data class Change(
        val before: JSONObject,
        val after: JSONObject,
    ) {
        fun restore(library: JSONObject): JSONObject {
            if (!ReaderThemeLibraryHelper.jsonEqual(library, after)) {
                throw ThemeLibraryConflictException("Theme library changed since deletion")
            }
            return ReaderThemeLibraryHelper.deepCopyJsonObject(before)
        }
    }
}

/**
 * Exact port of iOS `ReaderThemeTransfer` (`Features/Reader/ReaderThemeTransfer.swift`):
 * resolves theme dependencies across device/account/instance scopes, remaps image &
 * font references, builds atomic publication payloads, and enforces optimistic checks.
 */
class ReaderThemeTransfer(
    deviceRaw: String?,
    accountRaw: String?,
    instanceRaw: String?,
    defaultsRaw: String? = null,
) {
    private val libraries: Map<ReaderThemeResourceScope, JSONObject> = mapOf(
        ReaderThemeResourceScope.DEVICE to ReaderThemeLibraryHelper.themeLibraryObject(deviceRaw),
        ReaderThemeResourceScope.ACCOUNT to ReaderThemeLibraryHelper.personalThemeLibrary(accountRaw, defaultsRaw),
        ReaderThemeResourceScope.INSTANCE to ReaderThemeLibraryHelper.themeLibraryObject(
            ReaderThemeLibraryHelper.instanceThemeLibrary(instanceRaw),
        ),
    )
    private val defaults: JSONObject = if (!defaultsRaw.isNullOrBlank()) {
        ReaderThemeLibraryHelper.themeLibraryObject(defaultsRaw)
    } else {
        ReaderThemeLibraryHelper.builtInDefaultsLibrary()
    }
    private val mapped = linkedMapOf<ReaderResourceKey, String>()
    val result: JSONObject = ReaderThemeLibraryHelper.emptyLibrary()
    val selection = mutableSetOf<ReaderResourceKey>()

    fun contains(kind: String, id: String, scope: ReaderThemeResourceScope): Boolean =
        ReaderThemeLibraryHelper.findRecord(kind, id, libraries[scope]) != null

    fun source(kind: String, id: String, preferred: ReaderThemeResourceScope? = null): ReaderThemeResourceScope? {
        if (preferred != null && contains(kind, id, preferred)) return preferred
        return ReaderThemeResourceScope.entries.firstOrNull { contains(kind, id, it) }
    }

    fun add(key: ReaderResourceKey, edited: JSONObject? = null) {
        val id = append(key, edited = edited, copying = false)
        selection.add(ReaderResourceKey(kind = key.kind, id = id, scope = key.scope))
    }

    fun addPersonalCopy(key: ReaderResourceKey) {
        append(key, edited = null, copying = true)
    }

    private fun append(key: ReaderResourceKey, edited: JSONObject?, copying: Boolean): String {
        mapped[key]?.let { return it }
        val base = edited?.let(ReaderThemeLibraryHelper::deepCopyJsonObject)
            ?: ReaderThemeLibraryHelper.findRecord(key.kind, key.id, libraries[key.scope])
                ?.let(ReaderThemeLibraryHelper::deepCopyJsonObject)
            ?: ReaderThemeLibraryHelper.findRecord(key.kind, key.id, defaults)
                ?.let(ReaderThemeLibraryHelper::deepCopyJsonObject)
            ?: throw ThemeResourceUnavailableException("Missing resource ${key.kind}/${key.id}")

        if (key.kind == "themes") {
            val cardsObj = base.optJSONObject("cards")
            if (cardsObj != null) {
                val cards = ReaderThemeLibraryHelper.deepCopyJsonObject(cardsObj)
                fun dependency(depKind: String, depId: String): String {
                    val builtin = depKind == "palettes" && depId in ReaderThemeLibraryHelper.builtInPaletteIDs
                    val origin = source(depKind, depId, preferred = if (edited == null) key.scope else null)
                    if (builtin && (edited != null || origin == null)) return depId
                    if (origin == null) {
                        throw ThemeResourceUnavailableException("Missing dependency $depKind/$depId")
                    }
                    val depKey = ReaderResourceKey(kind = depKind, id = depId, scope = origin)
                    if (copying && origin != ReaderThemeResourceScope.INSTANCE) {
                        val card = ReaderThemeLibraryHelper.findRecord(depKind, depId, libraries[origin])
                        if (card != null && imageIds(card).intersect(sharedImageIds()).isEmpty()) {
                            return depId
                        }
                    }
                    if (edited != null && origin == ReaderThemeResourceScope.DEVICE && depKey !in mapped &&
                        (contains(depKind, depId, ReaderThemeResourceScope.ACCOUNT) ||
                            contains(depKind, depId, ReaderThemeResourceScope.INSTANCE))
                    ) {
                        val replacement = UUID.randomUUID().toString().lowercase(Locale.ROOT)
                        val copy = ReaderThemeLibraryHelper.findRecord(depKind, depId, libraries[origin])
                            ?.let(ReaderThemeLibraryHelper::deepCopyJsonObject)
                            ?: throw ThemeResourceUnavailableException("Missing dependency $depKind/$depId")
                        copy.put("id", replacement)
                        mapped[depKey] = replacement
                        appendToResult(depKind, copy)
                        return replacement
                    }
                    return append(depKey, edited = null, copying = copying)
                }

                if (cards.has("paletteId") && !cards.isNull("paletteId")) {
                    val pid = cards.optString("paletteId")
                    if (pid.isNotBlank()) cards.put("paletteId", dependency("palettes", pid))
                }
                if (cards.has("cssId") && !cards.isNull("cssId")) {
                    val cid = cards.optString("cssId")
                    if (cid.isNotBlank()) cards.put("cssId", dependency("css", cid))
                }
                val hlArr = cards.optJSONArray("highlightIds")
                if (hlArr != null) {
                    val nextHl = JSONArray()
                    for (i in 0 until hlArr.length()) {
                        val hid = hlArr.optString(i)
                        if (hid.isNotBlank()) nextHl.put(dependency("highlights", hid))
                    }
                    cards.put("highlightIds", nextHl)
                }
                base.put("cards", cards)
            }
        }

        val conflict = ReaderThemeLibraryHelper.findRecord(key.kind, key.id, result) != null
        val id = if (copying || conflict) UUID.randomUUID().toString().lowercase(Locale.ROOT) else key.id
        mapped[key] = id
        base.put("id", id)
        appendToResult(key.kind, base)
        return id
    }

    private fun appendToResult(kind: String, record: JSONObject) {
        val list = result.optJSONArray(kind) ?: JSONArray().also { result.put(kind, it) }
        list.put(record)
    }

    suspend fun deviceFontIds(collectFontIds: suspend (String) -> List<String>): Set<String> {
        val cssList = result.optJSONArray("css") ?: return emptySet()
        val ids = mutableSetOf<String>()
        for (i in 0 until cssList.length()) {
            val contentCss = cssList.optJSONObject(i)?.optString("contentCss").orEmpty()
            if (contentCss.isEmpty()) continue
            collectFontIds(contentCss).filter { it.startsWith("device-") }.forEach(ids::add)
        }
        return ids
    }

    private fun sharedImageIds(): Set<String> {
        val shared = libraries[ReaderThemeResourceScope.INSTANCE] ?: return emptySet()
        val ids = mutableSetOf<String>()
        for (kind in listOf("palettes", "css")) {
            val arr = shared.optJSONArray(kind) ?: continue
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { ids.addAll(imageIds(it)) }
            }
        }
        return ids
    }

    suspend fun prepareImages(
        scope: ReaderThemeResourceScope,
        fonts: Map<String, String>,
        copying: Boolean = false,
        fresh: Set<String> = emptySet(),
        remapCss: suspend (String, Map<String, String>, Map<String, String>) -> String,
    ): Map<String, String> {
        val uploads = linkedMapOf<String, String>()
        fun remoteId(id: String): String {
            val isDevice = id.startsWith("device-")
            val needsRemap = if (scope == ReaderThemeResourceScope.DEVICE) {
                !isDevice
            } else {
                isDevice || copying || id in fresh
            }
            if (!needsRemap) return id
            val prefix = if (scope == ReaderThemeResourceScope.DEVICE) "device-" else ""
            return uploads.getOrPut(id) { prefix + UUID.randomUUID().toString().lowercase(Locale.ROOT) }
        }

        val palettes = result.optJSONArray("palettes") ?: JSONArray()
        for (i in 0 until palettes.length()) {
            val card = palettes.optJSONObject(i) ?: continue
            if (card.has("wallpaperAssetId") && !card.isNull("wallpaperAssetId")) {
                val id = card.optString("wallpaperAssetId")
                if (id.isNotBlank()) card.put("wallpaperAssetId", remoteId(id))
            }
        }

        val cssList = result.optJSONArray("css") ?: JSONArray()
        for (i in 0 until cssList.length()) {
            val card = cssList.optJSONObject(i) ?: continue
            val assets = card.optJSONArray("assets")
            if (assets != null) {
                for (j in 0 until assets.length()) {
                    val item = assets.optJSONObject(j) ?: continue
                    val id = item.optString("id")
                    if (id.isNotBlank()) item.put("id", remoteId(id))
                }
            }
            if (uploads.isNotEmpty() || fonts.isNotEmpty()) {
                for (field in listOf("contentCss", "uiCss")) {
                    if (card.has(field) && !card.isNull(field)) {
                        val css = card.optString(field)
                        card.put(field, remapCss(css, uploads, fonts))
                    }
                }
            }
        }
        return uploads
    }

    fun writePersonalCopy(library: JSONObject) {
        for (kind in KINDS.keys) {
            val copies = result.optJSONArray(kind) ?: continue
            if (copies.length() == 0) continue
            val existing = library.optJSONArray(kind) ?: JSONArray()
            val existingIds = mutableSetOf<String>()
            for (i in 0 until existing.length()) {
                existing.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }?.let(existingIds::add)
            }
            for (i in 0 until copies.length()) {
                val cid = copies.optJSONObject(i)?.optString("id").orEmpty()
                if (cid in existingIds) throw ThemeLibraryConflictException("Copy id collision: $kind/$cid")
            }
            val takenNames = mutableSetOf<String>()
            for (lib in libraries.values) {
                collectNames(lib.optJSONArray(kind), takenNames)
            }
            collectNames(defaults.optJSONArray(kind), takenNames)
            collectNames(existing, takenNames)
            val limit = if (kind == "highlights") 50 else 100
            val next = ReaderThemeLibraryHelper.deepCopyJsonArray(existing)
            for (i in 0 until copies.length()) {
                val raw = copies.optJSONObject(i) ?: continue
                val baseName = raw.optString("name").takeIf { it.isNotBlank() && !raw.isNull("name") }
                    ?: throw ThemeResourceInvalidException("Missing name on copied resource")
                val copy = ReaderThemeLibraryHelper.deepCopyJsonObject(raw)
                val unique = uniqueName(baseName, takenNames, limit)
                takenNames.add(unique)
                copy.put("name", unique)
                next.put(copy)
            }
            library.put(kind, next)
        }
    }

    fun publicationPayload(): JSONObject {
        val assets = linkedSetOf<String>()
        val items = JSONArray()
        for ((kind, apiKind) in KINDS) {
            val arr = result.optJSONArray(kind) ?: continue
            for (i in 0 until arr.length()) {
                val card = arr.optJSONObject(i) ?: continue
                val id = card.optString("id").takeIf { it.isNotBlank() } ?: continue
                if (card.has("wallpaperAssetId") && !card.isNull("wallpaperAssetId")) {
                    card.optString("wallpaperAssetId").takeIf { it.isNotBlank() }?.let(assets::add)
                }
                val cardAssets = card.optJSONArray("assets")
                if (cardAssets != null) {
                    for (j in 0 until cardAssets.length()) {
                        cardAssets.optJSONObject(j)?.optString("id")?.takeIf { it.isNotBlank() }?.let(assets::add)
                    }
                }
                items.put(
                    JSONObject()
                        .put("kind", apiKind)
                        .put("itemId", id)
                        .put("payload", ReaderThemeLibraryHelper.deepCopyJsonObject(card)),
                )
            }
        }
        return JSONObject()
            .put("items", items)
            .put("assetIds", JSONArray(assets.toList()))
    }

    fun writePersonal(library: JSONObject, root: ReaderResourceKey, publishing: Boolean) {
        for ((key, id) in mapped) {
            val card = ReaderThemeLibraryHelper.findRecord(key.kind, id, result)
                ?: throw ThemeResourceInvalidException("Missing mapped card ${key.kind}/$id")
            val list = library.optJSONArray(key.kind)?.let(ReaderThemeLibraryHelper::deepCopyJsonArray) ?: JSONArray()
            val index = (0 until list.length()).firstOrNull { list.optJSONObject(it)?.optString("id") == id } ?: -1
            if (key.scope == ReaderThemeResourceScope.ACCOUNT) {
                val previous = ReaderThemeLibraryHelper.findRecord(key.kind, id, libraries[ReaderThemeResourceScope.ACCOUNT])
                val current = ReaderThemeLibraryHelper.findRecord(key.kind, id, library)
                if (!ReaderThemeLibraryHelper.jsonEqual(previous, current)) {
                    throw ThemeLibraryConflictException("Concurrent edit detected on ${key.kind}/$id")
                }
            }
            if (publishing) {
                if (key.scope == ReaderThemeResourceScope.ACCOUNT && index >= 0) {
                    list.remove(index)
                }
            } else if (key == root) {
                if (index >= 0) list.put(index, ReaderThemeLibraryHelper.deepCopyJsonObject(card))
                else list.put(ReaderThemeLibraryHelper.deepCopyJsonObject(card))
            } else if (key.scope == ReaderThemeResourceScope.DEVICE) {
                if (index >= 0) throw ThemeLibraryConflictException("Device card already exists in account: ${key.kind}/$id")
                list.put(ReaderThemeLibraryHelper.deepCopyJsonObject(card))
            }
            library.put(key.kind, list)
        }
    }

    companion object {
        val KINDS: Map<String, String> = linkedMapOf(
            "themes" to "theme",
            "palettes" to "palette",
            "css" to "css",
            "highlights" to "highlight",
        )

        fun apiKindToLibraryKind(apiKind: String): String? =
            KINDS.entries.firstOrNull { it.value == apiKind }?.key

        private fun imageIds(card: JSONObject): Set<String> {
            val ids = mutableSetOf<String>()
            if (card.has("wallpaperAssetId") && !card.isNull("wallpaperAssetId")) {
                card.optString("wallpaperAssetId").takeIf { it.isNotBlank() }?.let(ids::add)
            }
            val assets = card.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    assets.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }?.let(ids::add)
                }
            }
            return ids
        }

        private fun collectNames(arr: JSONArray?, out: MutableSet<String>) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let(out::add)
            }
        }

        internal fun uniqueName(base: String, taken: Set<String>, limit: Int): String {
            val trimmed = base.trim()
            val root = trimmed.take(limit)
            if (root !in taken) return root
            var index = 1
            while (true) {
                val suffix = "_$index"
                val candidate = root.take((limit - suffix.length).coerceAtLeast(0)) + suffix
                if (candidate !in taken) return candidate
                index++
            }
        }
    }
}
