package app.bookdock.android.model

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderThemeGalleryTest {

    private fun theme(id: String, name: String = id) = ReaderThemeOption(
        id = id,
        name = name,
        backgroundHex = "#F4F4F4",
        foregroundHex = "#1C1917",
        accentHex = "#57534E",
    )

    @Test
    fun `keeps first four themes when active light and dark are within top four`() {
        val state = ResolvedReaderThemeState(
            themes = listOf(theme("paper"), theme("cream"), theme("sepia"), theme("night"), theme("custom-1")),
            selectedThemeId = "cream",
            lightThemeId = "cream",
            darkThemeId = "night",
            slot = "light",
        )

        val ids = state.resolveGallerySlots().map { (it as ThemeGallerySlot.Theme).option.id }
        assertEquals(listOf("paper", "cream", "sepia", "night"), ids)
    }

    @Test
    fun `places active light theme outside top four into leading slot`() {
        val state = ResolvedReaderThemeState(
            themes = listOf(theme("paper"), theme("cream"), theme("sepia"), theme("night"), theme("morning")),
            selectedThemeId = "morning",
            lightThemeId = "morning",
            darkThemeId = "night",
            slot = "light",
        )

        val ids = state.resolveGallerySlots().map { (it as ThemeGallerySlot.Theme).option.id }
        assertEquals(listOf("morning", "cream", "sepia", "night"), ids)
    }

    @Test
    fun `places active dark theme outside top four into trailing slot without losing light`() {
        val state = ResolvedReaderThemeState(
            themes = listOf(theme("paper"), theme("cream"), theme("sepia"), theme("night"), theme("obsidian")),
            selectedThemeId = "obsidian",
            lightThemeId = "paper",
            darkThemeId = "obsidian",
            slot = "dark",
        )

        val ids = state.resolveGallerySlots().map { (it as ThemeGallerySlot.Theme).option.id }
        assertEquals(listOf("paper", "cream", "sepia", "obsidian"), ids)
    }

    @Test
    fun `preserves dark theme when it occupied slot zero and active light theme replaces slot zero`() {
        val state = ResolvedReaderThemeState(
            themes = listOf(theme("obsidian"), theme("cream"), theme("sepia"), theme("paper"), theme("morning")),
            selectedThemeId = "morning",
            lightThemeId = "morning",
            darkThemeId = "obsidian",
            slot = "light",
        )

        val ids = state.resolveGallerySlots().map { (it as ThemeGallerySlot.Theme).option.id }
        assertEquals(listOf("morning", "cream", "sepia", "obsidian"), ids)
    }

    @Test
    fun `renders custom slot in active light or dark position when selectedThemeId is null`() {
        val customPalette = theme("custom-pal", "Warm Sand")
        val state = ResolvedReaderThemeState(
            themes = listOf(theme("paper"), theme("cream"), theme("sepia"), theme("night")),
            palettes = listOf(theme("paper"), customPalette),
            selectedThemeId = null,
            lightThemeId = "cream",
            darkThemeId = "night",
            effectivePaletteId = "custom-pal",
            slot = "light",
        )

        val slots = state.resolveGallerySlots()
        assertEquals(4, slots.size)
        assertTrue(slots[1] is ThemeGallerySlot.Custom)
        assertEquals("Warm Sand", (slots[1] as ThemeGallerySlot.Custom).palette.name)
    }

    @Test
    fun `parses reader bridge themeState json including pageBg fallback`() {
        val json = JSONObject()
            .put(
                "themes",
                JSONArray().put(
                    JSONObject()
                        .put("id", "acct-1")
                        .put("name", "Evening Linen")
                        .put(
                            "colors",
                            JSONObject()
                                .put("bg", "#101010")
                                .put("pageBg", "#1A1B1E")
                                .put("fg", "#E2E4E8")
                                .put("accent", "#9FA8B8"),
                        ),
                ),
            )
            .put("palettes", JSONArray())
            .put("selectedThemeId", "acct-1")
            .put("lightThemeId", "paper")
            .put("darkThemeId", "acct-1")
            .put("effectivePaletteId", "acct-1")
            .put("slot", "dark")
            .put("pageBackground", "#1A1B1E")

        val parsed = ResolvedReaderThemeState.fromJson(json)!!
        assertEquals("acct-1", parsed.selectedThemeId)
        assertEquals("#1A1B1E", parsed.themes.first().backgroundHex)
        assertEquals("#E2E4E8", parsed.themes.first().foregroundHex)
        assertEquals("#9FA8B8", parsed.themes.first().accentHex)
        assertEquals("dark", parsed.slot)
    }
}
