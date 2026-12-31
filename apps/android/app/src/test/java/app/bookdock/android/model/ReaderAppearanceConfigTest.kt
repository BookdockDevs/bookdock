package app.bookdock.android.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderAppearanceConfigTest {
    @Test
    fun presetDetailsReadSnapshotsAndPreferAccountValues() {
        val source = ReaderThemeSource(
            deviceConfig = """{"presets":[{"id":"a","name":"Reading","snapshot":{"fontSize":18}},{"id":"b","name":"Study","snapshot":{}}]}""",
            readingConfig = """{"presets":[{"id":"a","name":"Reading","snapshot":{"fontSize":24,"lineHeight":1.8}}]}""",
        )
        assertEquals(mapOf("a" to (24 to 1.8), "b" to (20 to 1.6)), source.presetDetails)
    }

    @Test
    fun `canonical settings repair legacy values and keep stored presets`() {
        val legacy = """{"global":{"chapterTitleAlign":"left","chineseConversion":"none","customField":true},"presets":[{"id":"my-preset"}]}"""
        val config = ReaderAppearanceConfig(
            chapterTitleAlign = "left",
            chineseConversion = "none",
            fontSize = 31,
            lineHeight = 2.2,
            horizontalPadding = 52,
            scrollHorizontalPadding = 52,
            pageTurnStyle = PageTurnStyle.SCROLL,
        )

        val root = JSONObject(config.toCanonicalDeviceConfigJson(legacy))
        val global = root.getJSONObject("global")
        assertEquals("start", global.getString("chapterTitleAlign"))
        assertEquals("off", global.getString("chineseConversion"))
        assertEquals(31, global.getInt("fontSize"))
        assertEquals(2.2, global.getDouble("lineHeight"), 0.001)
        assertEquals(52, global.getInt("pageHorizontalPadding"))
        assertEquals(52, global.getInt("scrollHorizontalPadding"))
        assertEquals("scroll", global.getString("readingMode"))
        assertEquals(true, global.getBoolean("customField"))
        assertEquals("my-preset", root.getJSONArray("presets").getJSONObject(0).getString("id"))
    }

    @Test
    fun `scrolling preserves the page animation setting and distinct geometries`() {
        val previous = """{"global":{"pageAnimation":false,"pageVerticalPadding":21,"scrollVerticalPadding":48}}"""
        val original = ReaderAppearanceConfig.fromSettings(JSONObject(previous).getJSONObject("global"))
        val scrolling = JSONObject(original.copy(pageTurnStyle = PageTurnStyle.SCROLL).toCanonicalDeviceConfigJson(previous))
            .getJSONObject("global")
        assertEquals(false, scrolling.getBoolean("pageAnimation"))
        assertEquals(21, scrolling.getInt("pageVerticalPadding"))
        assertEquals(48, scrolling.getInt("scrollVerticalPadding"))
    }

    @Test
    fun `updating a preset preserves the other scopes and hidden settings`() {
        val config = JSONObject(
            """{"global":{"fontSize":18},"presets":[{"id":"a","name":"Reading","snapshot":{"pagePageWidth":720,"fontSize":19}},
                {"id":"b","name":"Study","snapshot":{"fontSize":20}}]}
            """.trimIndent(),
        )
        assertTrue(ReaderThemeSource.applyPresetPatch(config, "a", JSONObject("""{"fontSize":29}""")))
        val presets = config.getJSONArray("presets")
        assertEquals(29, presets.getJSONObject(0).getJSONObject("snapshot").getInt("fontSize"))
        assertEquals(720, presets.getJSONObject(0).getJSONObject("snapshot").getInt("pagePageWidth"))
        assertEquals(20, presets.getJSONObject(1).getJSONObject("snapshot").getInt("fontSize"))
        assertEquals(18, config.getJSONObject("global").getInt("fontSize"))
    }
}
