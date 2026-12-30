package app.bookdock.android.model

import org.json.JSONArray
import org.json.JSONObject

enum class ReaderCssMode(val rawValue: String) {
    FOLLOW("follow"),
    OFF("off"),
    CARD("card");

    companion object {
        fun fromRaw(raw: String?): ReaderCssMode = when (raw) {
            "off" -> OFF
            "card" -> CARD
            else -> FOLLOW
        }
    }
}

data class ReaderThemeCardItem(
    val id: String,
    val name: String,
)

data class ReaderThemeOption(
    val id: String,
    val name: String,
    val backgroundHex: String,
    val foregroundHex: String,
    val accentHex: String,
    val isBuiltIn: Boolean = false,
    val wallpaperId: String? = null,
    val wallpaperOpacity: Double = 1.0,
    val wallpaperBlur: Double = 0.0,
    val hasCss: Boolean = false,
    val highlightCount: Int = 0,
) {
    companion object {
        val builtInDefaults: List<ReaderThemeOption> = ReaderThemePalette.entries.map { palette ->
            ReaderThemeOption(
                id = palette.id,
                name = palette.id,
                backgroundHex = palette.backgroundHex,
                foregroundHex = palette.foregroundHex,
                accentHex = palette.accentHex,
                isBuiltIn = true,
            )
        }

        fun fromJson(obj: JSONObject): ReaderThemeOption? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val builtIn = ReaderThemePalette.fromId(id)
            val name = obj.optString("name").takeIf { it.isNotBlank() } ?: id
            val colors = obj.optJSONObject("colors")
            val bg = colors?.optString("pageBg")?.takeIf(::isHexColor)
                ?: colors?.optString("bg")?.takeIf(::isHexColor)
                ?: builtIn?.backgroundHex
                ?: ReaderThemePalette.PAPER.backgroundHex
            val fg = colors?.optString("fg")?.takeIf(::isHexColor)
                ?: builtIn?.foregroundHex
                ?: ReaderThemePalette.PAPER.foregroundHex
            // Match iOS ReaderAppearanceSnapshot.parseThemeOptions: prefer `primary` over legacy `accent`.
            val accent = colors?.optString("primary")?.takeIf(::isHexColor)
                ?: colors?.optString("accent")?.takeIf(::isHexColor)
                ?: builtIn?.accentHex
                ?: fg
            val wallpaper = obj.optJSONObject("wallpaper")
            val wallpaperId = wallpaper?.optString("wallpaperAssetId")
                ?.takeIf { !wallpaper.isNull("wallpaperAssetId") && it.isNotBlank() }
            val opacity = if (wallpaper != null && wallpaper.has("wallpaperOpacity") && !wallpaper.isNull("wallpaperOpacity")) {
                wallpaper.optDouble("wallpaperOpacity", 1.0).takeIf { it.isFinite() } ?: 1.0
            } else {
                1.0
            }
            val blur = if (wallpaper != null && wallpaper.has("wallpaperBlur") && !wallpaper.isNull("wallpaperBlur")) {
                wallpaper.optDouble("wallpaperBlur", 0.0).takeIf { it.isFinite() } ?: 0.0
            } else {
                0.0
            }
            return ReaderThemeOption(
                id = id,
                name = name,
                backgroundHex = bg,
                foregroundHex = fg,
                accentHex = accent,
                isBuiltIn = builtIn != null,
                wallpaperId = wallpaperId,
                wallpaperOpacity = opacity,
                wallpaperBlur = blur,
                hasCss = obj.optBoolean("hasCss", false),
                highlightCount = obj.optInt("highlightCount", 0),
            )
        }

        private fun isHexColor(raw: String): Boolean =
            raw.length == 7 && raw[0] == '#' && raw.drop(1).all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    }
}

sealed interface ThemeGallerySlot {
    data class Theme(val option: ReaderThemeOption) : ThemeGallerySlot
    data class Custom(val palette: ReaderThemeOption) : ThemeGallerySlot
}

/**
 * Resolved reader theme state mirroring iOS `ReaderAppearanceSnapshot` theme fields
 * and `ReaderAppearanceSheet.resolvedThemeGallerySlots`.
 */
data class ResolvedReaderThemeState(
    val themes: List<ReaderThemeOption> = ReaderThemeOption.builtInDefaults,
    val palettes: List<ReaderThemeOption> = ReaderThemeOption.builtInDefaults,
    val cssCards: List<ReaderThemeCardItem> = emptyList(),
    val highlightCards: List<ReaderThemeCardItem> = emptyList(),
    val selectedThemeId: String? = null,
    val lightThemeId: String? = ReaderThemePalette.PAPER.id,
    val darkThemeId: String? = ReaderThemePalette.NIGHT.id,
    val effectivePaletteId: String? = null,
    val effectiveCssId: String? = null,
    val cssMode: ReaderCssMode = ReaderCssMode.FOLLOW,
    val effectiveHighlightIds: List<String> = emptyList(),
    val slot: String = "light",
    val pageBackgroundHex: String? = null,
) {
    fun effectivePalette(): ReaderThemeOption? {
        val targetId = effectivePaletteId ?: return null
        return palettes.firstOrNull { it.id == targetId }
            ?: ReaderThemeOption.builtInDefaults.firstOrNull { it.id == targetId }
    }

    /**
     * Exact port of iOS `ReaderAppearanceSheet.resolvedThemeGallerySlots`:
     * - Takes up to the first 4 themes in library order.
     * - Keeps existing visible slots in place; only replaces slot 0 (light) or
     *   the last slot (dark) when an active slot's theme lies outside the top 4.
     * - When `selectedThemeId == null` (custom combination), replaces the active
     *   slot's card with a selected `ThemeGallerySlot.Custom(effectivePalette)` tile.
     */
    fun resolveGallerySlots(): List<ThemeGallerySlot> {
        val ordered = themes.ifEmpty { ReaderThemeOption.builtInDefaults }
        val visible = ordered.take(4).toMutableList()
        if (visible.isEmpty()) return emptyList()

        val lightTheme = lightThemeId?.let { id -> ordered.firstOrNull { it.id == id } }
        val darkTheme = darkThemeId?.let { id -> ordered.firstOrNull { it.id == id } }

        if (lightTheme != null && visible.none { it.id == lightTheme.id }) {
            if (visible.size < 4) {
                visible.add(0, lightTheme)
            } else if (visible[0].id == darkTheme?.id) {
                val preservedDark = visible[0]
                visible[0] = lightTheme
                visible[visible.lastIndex] = preservedDark
            } else {
                visible[0] = lightTheme
            }
        }

        if (darkTheme != null && visible.none { it.id == darkTheme.id }) {
            if (visible.size < 4) {
                visible.add(darkTheme)
            } else if (visible[visible.lastIndex].id == lightTheme?.id) {
                val preservedLight = visible[visible.lastIndex]
                visible[visible.lastIndex] = darkTheme
                visible[0] = preservedLight
            } else {
                visible[visible.lastIndex] = darkTheme
            }
        }

        val slots: MutableList<ThemeGallerySlot> = visible.map { ThemeGallerySlot.Theme(it) }.toMutableList()

        if (selectedThemeId == null) {
            val customPalette = effectivePalette()
            if (customPalette != null) {
                val activeBaseId = if (slot == "dark") darkTheme?.id else lightTheme?.id
                val fallbackIndex = if (slot == "dark") slots.lastIndex else 0
                val targetIndex = activeBaseId?.let { id -> visible.indexOfFirst { it.id == id }.takeIf { it >= 0 } }
                    ?: fallbackIndex
                slots[targetIndex] = ThemeGallerySlot.Custom(customPalette)
            }
        }

        return slots
    }

    companion object {
        fun fallback(config: ReaderAppearanceConfig, systemDark: Boolean): ResolvedReaderThemeState {
            val dark = when (config.themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            val palette = config.resolvedPalette(systemDark)
            return ResolvedReaderThemeState(
                themes = ReaderThemeOption.builtInDefaults,
                palettes = ReaderThemeOption.builtInDefaults,
                selectedThemeId = palette.id,
                lightThemeId = config.lightThemeId,
                darkThemeId = config.darkThemeId,
                effectivePaletteId = palette.id,
                slot = if (dark) "dark" else "light",
                pageBackgroundHex = palette.backgroundHex,
            )
        }

        fun fromJson(json: JSONObject?): ResolvedReaderThemeState? {
            if (json == null) return null
            fun optStringOrNull(key: String): String? =
                if (json.isNull(key)) null else json.optString(key).takeIf { it.isNotBlank() }
            fun parseOptions(array: JSONArray?): List<ReaderThemeOption> = buildList {
                if (array == null) return@buildList
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    ReaderThemeOption.fromJson(obj)?.let(::add)
                }
            }
            fun parseCards(array: JSONArray?): List<ReaderThemeCardItem> = buildList {
                if (array == null) return@buildList
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val name = obj.optString("name").takeIf { it.isNotBlank() } ?: continue
                    add(ReaderThemeCardItem(id = id, name = name))
                }
            }
            fun parseStrings(array: JSONArray?): List<String> = buildList {
                if (array == null) return@buildList
                for (i in 0 until array.length()) {
                    val value = array.optString(i)
                    if (value.isNotBlank()) add(value)
                }
            }
            return ResolvedReaderThemeState(
                themes = parseOptions(json.optJSONArray("themes")).ifEmpty { ReaderThemeOption.builtInDefaults },
                palettes = parseOptions(json.optJSONArray("palettes")).ifEmpty { ReaderThemeOption.builtInDefaults },
                cssCards = parseCards(json.optJSONArray("cssCards")),
                highlightCards = parseCards(json.optJSONArray("highlightCards")),
                selectedThemeId = optStringOrNull("selectedThemeId"),
                lightThemeId = optStringOrNull("lightThemeId"),
                darkThemeId = optStringOrNull("darkThemeId"),
                effectivePaletteId = optStringOrNull("effectivePaletteId"),
                effectiveCssId = optStringOrNull("effectiveCssId"),
                cssMode = ReaderCssMode.fromRaw(optStringOrNull("cssMode")),
                effectiveHighlightIds = parseStrings(json.optJSONArray("effectiveHighlightIds")),
                slot = optStringOrNull("slot") ?: "light",
                pageBackgroundHex = optStringOrNull("pageBackground"),
            )
        }
    }
}
