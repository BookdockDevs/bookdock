package app.bookdock.android.model

import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderThemeLibraryTest {

    @Test
    fun removeCardsCascadesReferencesAndRemovesOrphanedThemes() {
        val library = ReaderThemeLibraryHelper.emptyLibrary()
        library.put(
            "palettes",
            JSONArray().put(JSONObject().put("id", "p1").put("name", "P1").put("colors", JSONObject())),
        )
        library.put(
            "css",
            JSONArray().put(JSONObject().put("id", "c1").put("name", "C1").put("contentCss", "")),
        )
        library.put(
            "highlights",
            JSONArray().put(JSONObject().put("id", "h1").put("name", "H1").put("pattern", "a")),
        )
        library.put(
            "themes",
            JSONArray()
                .put(
                    JSONObject()
                        .put("id", "t-orphan")
                        .put("name", "Orphan")
                        .put("cards", JSONObject().put("paletteId", "p1").put("cssId", JSONObject.NULL).put("highlightIds", JSONArray())),
                )
                .put(
                    JSONObject()
                        .put("id", "t-kept")
                        .put("name", "Kept")
                        .put("cards", JSONObject().put("paletteId", "p1").put("cssId", "c1").put("highlightIds", JSONArray().put("h1"))),
                ),
        )

        val (affected, removed) = ReaderThemeLibraryHelper.removeCards(
            setOf(ReaderResourceKey("palettes", "p1", ReaderThemeResourceScope.DEVICE)),
            library,
        )
        assertEquals(2, affected)
        assertEquals(1, removed)
        assertEquals(0, library.getJSONArray("palettes").length())
        assertEquals(1, library.getJSONArray("themes").length())
        val kept = library.getJSONArray("themes").getJSONObject(0)
        assertEquals("t-kept", kept.getString("id"))
        assertFalse(kept.getJSONObject("cards").has("paletteId"))
        assertEquals("c1", kept.getJSONObject("cards").getString("cssId"))
    }

    @Test
    fun upsertPaletteRemovesStaleWallpaperFieldsWhenRemoved() {
        val library = ReaderThemeLibraryHelper.emptyLibrary()
        val withWallpaper = ReaderPaletteDraft(
            id = "p1",
            name = "Paper",
            backgroundHex = "#FFFFFF",
            foregroundHex = "#111111",
            accentHex = "#666666",
            wallpaper = ReaderImageRef("device-123", "bg.png"),
            opacity = 0.8,
            blur = 4.0,
        )
        library.put("palettes", JSONArray().put(JSONObject().put("id", "p1").put("name", "Old")))
        ReaderThemeLibraryHelper.upsertPalette(withWallpaper, library)
        var item = library.getJSONArray("palettes").getJSONObject(0)
        assertEquals("device-123", item.getString("wallpaperAssetId"))

        ReaderThemeLibraryHelper.upsertPalette(withWallpaper.copy(wallpaper = null), library)
        item = library.getJSONArray("palettes").getJSONObject(0)
        assertFalse(item.has("wallpaperAssetId"))
        assertFalse(item.has("wallpaperFileName"))
        assertFalse(item.has("wallpaperOpacity"))
        assertFalse(item.has("wallpaperBlur"))
    }

    @Test
    fun personalThemeLibraryPrependsMissingBuiltIns() {
        val custom = ReaderThemeLibraryHelper.emptyLibrary()
        custom.put(
            "palettes",
            JSONArray()
                .put(JSONObject().put("id", "paper").put("name", "MyPaper").put("colors", JSONObject()))
                .put(JSONObject().put("id", "p-user").put("name", "User").put("colors", JSONObject())),
        )
        val merged = ReaderThemeLibraryHelper.personalThemeLibrary(custom.toString(), defaultsRaw = null)
        val ids = (0 until merged.getJSONArray("palettes").length()).map {
            merged.getJSONArray("palettes").getJSONObject(it).getString("id")
        }
        assertEquals(listOf("cream", "sepia", "night", "paper", "p-user"), ids)
    }

    @Test
    fun selectionIndexSkipsBuiltInsAndTracksScopes() {
        val device = JSONObject(ReaderThemeLibraryHelper.emptyLibrary().toString())
            .put("palettes", JSONArray().put(JSONObject().put("id", "paper")).put(JSONObject().put("id", "p-dev")))
            .toString()
        val account = JSONObject(ReaderThemeLibraryHelper.emptyLibrary().toString())
            .put("css", JSONArray().put(JSONObject().put("id", "c-acc")))
            .toString()
        val instance = JSONObject(ReaderThemeLibraryHelper.emptyLibrary().toString())
            .put("highlights", JSONArray().put(JSONObject().put("id", "h-inst")))
            .toString()

        val index = ReaderThemeSelectionIndex(device, account, instance)
        assertNull(index.editableScope("palettes", "paper"))
        assertEquals(ReaderThemeResourceScope.DEVICE, index.editableScope("palettes", "p-dev"))
        assertEquals(ReaderThemeResourceScope.ACCOUNT, index.editableScope("css", "c-acc"))
        assertEquals(ReaderThemeResourceScope.INSTANCE, index.editableScope("highlights", "h-inst"))
    }

    @Test
    fun selectionIndexAcceptsVersionlessServerInstanceThemes() {
        val rawInstance = JSONObject()
            .put("palettes", JSONArray().put(JSONObject().put("id", "p-shared")))
            .put("css", JSONArray().put(JSONObject().put("id", "c-shared")))
            .put("highlights", JSONArray().put(JSONObject().put("id", "h-shared")))
            .put("themes", JSONArray().put(JSONObject().put("id", "t-shared")))
            .toString()

        val index = ReaderThemeSelectionIndex(device = null, account = null, ownedInstance = rawInstance)
        assertEquals(ReaderThemeResourceScope.INSTANCE, index.editableScope("palettes", "p-shared"))
        assertEquals(ReaderThemeResourceScope.INSTANCE, index.editableScope("css", "c-shared"))
        assertEquals(ReaderThemeResourceScope.INSTANCE, index.editableScope("highlights", "h-shared"))
        assertEquals(ReaderThemeResourceScope.INSTANCE, index.editableScope("themes", "t-shared"))
    }

    @Test
    fun transferResolvesClosureRemapsImagesAndBuildsPublication() = runTest {
        val device = ReaderThemeLibraryHelper.emptyLibrary().apply {
            put(
                "palettes",
                JSONArray().put(
                    JSONObject()
                        .put("id", "p-dev")
                        .put("name", "DevicePaper")
                        .put("wallpaperAssetId", "device-wall")
                        .put("colors", JSONObject().put("bg", "#FFFFFF")),
                ),
            )
            put(
                "css",
                JSONArray().put(
                    JSONObject()
                        .put("id", "c-dev")
                        .put("name", "DeviceCSS")
                        .put("contentCss", "body{background:url(\"bd-asset:device-img\");font-family:\"bd-font:device-f1\"}")
                        .put("uiCss", "")
                        .put("assets", JSONArray().put(JSONObject().put("id", "device-img").put("name", "img.png"))),
                ),
            )
            put(
                "themes",
                JSONArray().put(
                    JSONObject()
                        .put("id", "t-dev")
                        .put("name", "Combo")
                        .put("cards", JSONObject().put("paletteId", "p-dev").put("cssId", "c-dev").put("highlightIds", JSONArray())),
                ),
            )
        }.toString()

        val transfer = ReaderThemeTransfer(deviceRaw = device, accountRaw = null, instanceRaw = null)
        transfer.add(ReaderResourceKey("themes", "t-dev", ReaderThemeResourceScope.DEVICE))

        assertEquals(setOf("device-f1"), transfer.deviceFontIds { listOf("device-f1") })

        val uploads = transfer.prepareImages(
            scope = ReaderThemeResourceScope.ACCOUNT,
            fonts = mapOf("device-f1" to "srv-f1"),
            remapCss = { css, imgs, fonts ->
                var out = css
                imgs.forEach { (k, v) -> out = out.replace(k, v) }
                fonts.forEach { (k, v) -> out = out.replace(k, v) }
                out
            },
        )
        assertTrue(uploads.containsKey("device-wall"))
        assertTrue(uploads.containsKey("device-img"))
        assertFalse(uploads["device-wall"]!!.startsWith("device-"))
        assertFalse(uploads["device-img"]!!.startsWith("device-"))

        val cssOut = transfer.result.getJSONArray("css").getJSONObject(0).getString("contentCss")
        assertTrue(cssOut.contains(uploads["device-img"]!!))
        assertTrue(cssOut.contains("srv-f1"))

        val pub = transfer.publicationPayload()
        assertEquals(3, pub.getJSONArray("items").length())
        assertEquals(2, pub.getJSONArray("assetIds").length())
    }

    @Test
    fun uniqueNameHandlesCollisionsAndLimits() {
        assertEquals("Theme", ReaderThemeTransfer.uniqueName("Theme", emptySet(), 100))
        assertEquals("Theme_1", ReaderThemeTransfer.uniqueName("Theme", setOf("Theme"), 100))
        assertEquals("Theme_2", ReaderThemeTransfer.uniqueName("Theme", setOf("Theme", "Theme_1"), 100))
        assertEquals("ab_1", ReaderThemeTransfer.uniqueName("abcd", setOf("abcd"), 4))
    }

    @Test(expected = ThemeLibraryConflictException::class)
    fun deletionRestoreRejectsModifiedLibrary() {
        val before = ReaderThemeLibraryHelper.emptyLibrary()
        val after = ReaderThemeLibraryHelper.emptyLibrary().put("css", JSONArray().put(JSONObject().put("id", "c1")))
        val change = ReaderThemeDeletion.Change(before = before, after = after)
        val restored = change.restore(ReaderThemeLibraryHelper.deepCopyJsonObject(after))
        assertNotNull(restored)
        // Now pass a diverged library -> must throw ThemeLibraryConflictException.
        val diverged = ReaderThemeLibraryHelper.emptyLibrary()
        change.restore(diverged)
    }

    @Test(expected = ThemeResourceInvalidException::class)
    fun themeLibraryObjectRejectsUnsupportedVersion() {
        ReaderThemeLibraryHelper.themeLibraryObject("""{"version":1,"palettes":[],"css":[],"highlights":[],"themes":[]}""")
    }
}
