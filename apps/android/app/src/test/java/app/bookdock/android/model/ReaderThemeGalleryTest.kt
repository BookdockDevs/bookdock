package app.bookdock.android.model

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderThemeGalleryTest {

    @Test
    fun parseThemeOptionPrefersPrimaryOverAccentAndKeepsWallpaper() {
        val json = JSONObject()
            .put("id", "custom-1")
            .put("name", "Forest")
            .put(
                "colors",
                JSONObject()
                    .put("bg", "#112233")
                    .put("pageBg", "#223344")
                    .put("fg", "#EEEEEE")
                    .put("primary", "#AA5500")
                    .put("accent", "#0055AA"),
            )
            .put(
                "wallpaper",
                JSONObject()
                    .put("wallpaperAssetId", "device-abc")
                    .put("wallpaperOpacity", 0.72)
                    .put("wallpaperBlur", 6.0),
            )
            .put("hasCss", true)
            .put("highlightCount", 2)

        val option = ReaderThemeOption.fromJson(json)
        assertNotNull(option)
        assertEquals("#223344", option!!.backgroundHex)
        assertEquals("#EEEEEE", option.foregroundHex)
        assertEquals("#AA5500", option.accentHex)
        assertEquals("device-abc", option.wallpaperId)
        assertEquals(0.72, option.wallpaperOpacity, 0.0001)
        assertEquals(6.0, option.wallpaperBlur, 0.0001)
        assertTrue(option.hasCss)
        assertEquals(2, option.highlightCount)
    }

    @Test
    fun parseThemeOptionFallsBackToAccentWhenPrimaryAbsent() {
        val json = JSONObject()
            .put("id", "legacy")
            .put("name", "Legacy")
            .put("colors", JSONObject().put("bg", "#FAF9F5").put("fg", "#262522").put("accent", "#6B5B4A"))

        val option = ReaderThemeOption.fromJson(json)!!
        assertEquals("#6B5B4A", option.accentHex)
        assertNull(option.wallpaperId)
        assertEquals(1.0, option.wallpaperOpacity, 0.0001)
        assertEquals(0.0, option.wallpaperBlur, 0.0001)
    }

    @Test
    fun fromJsonParsesCssAndHighlightFields() {
        val json = JSONObject()
            .put("themes", JSONArray())
            .put("palettes", JSONArray())
            .put("cssCards", JSONArray().put(JSONObject().put("id", "css-1").put("name", "Indent")))
            .put("highlightCards", JSONArray().put(JSONObject().put("id", "hl-1").put("name", "Dialog")))
            .put("selectedThemeId", JSONObject.NULL)
            .put("lightThemeId", "paper")
            .put("darkThemeId", "night")
            .put("effectivePaletteId", "cream")
            .put("effectiveCssId", "css-1")
            .put("cssMode", "card")
            .put("effectiveHighlightIds", JSONArray().put("hl-1"))
            .put("slot", "light")
            .put("pageBackground", "#FBF7EC")

        val state = ResolvedReaderThemeState.fromJson(json)!!
        assertEquals(listOf(ReaderThemeCardItem("css-1", "Indent")), state.cssCards)
        assertEquals(listOf(ReaderThemeCardItem("hl-1", "Dialog")), state.highlightCards)
        assertEquals("css-1", state.effectiveCssId)
        assertEquals(ReaderCssMode.CARD, state.cssMode)
        assertEquals(listOf("hl-1"), state.effectiveHighlightIds)
        assertNull(state.selectedThemeId)
        assertEquals(ReaderCssMode.OFF, ReaderCssMode.fromRaw("off"))
        assertEquals(ReaderCssMode.FOLLOW, ReaderCssMode.fromRaw("unknown"))
    }

    @Test
    fun resolveGallerySlotsReplacesActiveSlotWithCustomWhenNoThemeSelected() {
        val state = ResolvedReaderThemeState(
            themes = ReaderThemeOption.builtInDefaults,
            palettes = ReaderThemeOption.builtInDefaults,
            selectedThemeId = null,
            lightThemeId = "paper",
            darkThemeId = "night",
            effectivePaletteId = "sepia",
            slot = "light",
        )
        val slots = state.resolveGallerySlots()
        assertEquals(4, slots.size)
        val first = slots[0] as ThemeGallerySlot.Custom
        assertEquals("sepia", first.palette.id)
        assertEquals("night", (slots[3] as ThemeGallerySlot.Theme).option.id)
    }

    @Test
    fun resolveGallerySlotsBringsActiveOutsideTopFourIntoSlot() {
        val themes = listOf("t1", "t2", "t3", "t4", "t5").map {
            ReaderThemeOption(it, it, "#FFFFFF", "#000000", "#888888")
        }
        val state = ResolvedReaderThemeState(
            themes = themes,
            palettes = themes,
            selectedThemeId = "t5",
            lightThemeId = "t1",
            darkThemeId = "t5",
            effectivePaletteId = "t5",
            slot = "dark",
        )
        val slots = state.resolveGallerySlots()
        assertEquals("t1", (slots[0] as ThemeGallerySlot.Theme).option.id)
        assertEquals("t5", (slots[3] as ThemeGallerySlot.Theme).option.id)
    }
}
