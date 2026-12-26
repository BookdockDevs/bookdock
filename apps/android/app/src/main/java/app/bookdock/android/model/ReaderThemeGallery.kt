package app.bookdock.android.model

import org.json.JSONArray
import org.json.JSONObject

data class ReaderThemeOption(
    val id: String,
    val name: String,
    val backgroundHex: String,
    val foregroundHex: String,
    val accentHex: String,
    val isBuiltIn: Boolean = false,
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
            val accent = colors?.optString("accent")?.takeIf(::isHexColor)
                ?: builtIn?.accentHex
                ?: fg
            return ReaderThemeOption(
                id = id,
                name = name,
                backgroundHex = bg,
                foregroundHex = fg,
                accentHex = accent,
                isBuiltIn = builtIn != null,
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
    val selectedThemeId: String? = null,
    val lightThemeId: String? = ReaderThemePalette.PAPER.id,
    val darkThemeId: String? = ReaderThemePalette.NIGHT.id,
    val effectivePaletteId: String? = null,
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
            return ResolvedReaderThemeState(
                themes = parseOptions(json.optJSONArray("themes")).ifEmpty { ReaderThemeOption.builtInDefaults },
                palettes = parseOptions(json.optJSONArray("palettes")).ifEmpty { ReaderThemeOption.builtInDefaults },
                selectedThemeId = optStringOrNull("selectedThemeId"),
                lightThemeId = optStringOrNull("lightThemeId"),
                darkThemeId = optStringOrNull("darkThemeId"),
                effectivePaletteId = optStringOrNull("effectivePaletteId"),
                slot = optStringOrNull("slot") ?: "light",
                pageBackgroundHex = optStringOrNull("pageBackground"),
            )
        }
    }
}
