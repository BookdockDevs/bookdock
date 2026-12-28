package app.bookdock.android.model

import app.bookdock.android.data.ResourceOrderDraft
import app.bookdock.android.data.device.ReadingResourcesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderFontCatalogTest {

    @Test
    fun resourceOrderDraftReordersSubsetWithoutMovingUnlistedItems() {
        val current = listOf("a", "b", "c", "d", "e")
        val reordered = ResourceOrderDraft.reordered(current, listOf("d", "b"))
        assertEquals(listOf("a", "d", "c", "b", "e"), reordered)
    }

    @Test
    fun resourceOrderDraftIsolatesScopes() {
        val draft = ResourceOrderDraft()
        draft.move(listOf("a", "b", "c"), 0, 2, scope = "account-1")
        assertEquals(listOf("a", "b", "c"), draft.arranged(listOf("a", "b", "c"), "account-2") { it })
        assertEquals(listOf("b", "c", "a"), draft.arranged(listOf("a", "b", "c"), "account-1") { it })
        assertNull(draft.finish(listOf("a", "b", "c"), scope = "account-2"))
    }

    @Test
    fun orderedFontIdsMergesLocalAndSyncedOrder() {
        val available = listOf("sans-serif", "device-1", "remote-a", "remote-b", "builtin-1")
        val local = listOf("sans-serif", "device-1", "remote-a", "remote-b")
        val synced = listOf("remote-b", "remote-a")
        val result = ReaderFontOrdering.orderedFontIds(available, local, synced)
        assertEquals(listOf("sans-serif", "device-1", "remote-b", "remote-a", "builtin-1"), result)
    }

    @Test
    fun orderedFontIdsIgnoresDeletedIdsInSyncedOrder() {
        val available = listOf("sans-serif", "B", "C")
        val local = listOf("sans-serif", "B", "C")
        val synced = listOf("deleted-A", "B")
        val result = ReaderFontOrdering.orderedFontIds(available, local, synced)
        assertEquals(listOf("sans-serif", "B", "C"), result)
    }

    @Test
    fun mergeSavedOrderPreservesHiddenItemPositions() {
        val previous = listOf("sans-serif", "hidden-1", "a", "b")
        val merged = ReaderFontOrdering.mergeSavedOrder(previous, listOf("b", "a"))
        assertEquals(listOf("sans-serif", "hidden-1", "b", "a"), merged)
    }

    @Test
    fun replaceFontInOrderReplacesLocalIdInPlaceAndDeduplicates() {
        val order = listOf("sans-serif", "device-1", "remote-a")
        assertEquals(
            listOf("sans-serif", "remote-new", "remote-a"),
            ReaderFontOrdering.replaceFontInOrder(order, "device-1", "remote-new"),
        )
        assertEquals(
            listOf("sans-serif", "remote-a"),
            ReaderFontOrdering.replaceFontInOrder(order, "device-1", "remote-a"),
        )
        assertEquals(
            order,
            ReaderFontOrdering.replaceFontInOrder(order, "missing-local", "remote-new"),
        )
    }

    @Test
    fun resolveDisplayNameFollowsPriorityAndAliases() {
        val source = ReaderThemeSource(
            availableFonts = listOf("device-1", "remote-1", "remote-2"),
            availableFontNames = mapOf("remote-1" to "Catalog Serif", "remote-2" to "Catalog Sans"),
            fontPreferences = mapOf("remote-1" to FontPreference(displayName = "Account Serif")),
            fontAliases = mapOf("device-1" to "remote-1"),
        )
        assertEquals(
            "System",
            ReaderFontOrdering.resolveDisplayName("sans-serif", "System", "Default", source),
        )
        assertEquals(
            "Account Serif",
            ReaderFontOrdering.resolveDisplayName("device-1", "System", "Default", source),
        )
        assertEquals(
            "Local Alias",
            ReaderFontOrdering.resolveDisplayName(
                "zhuque-fangsong",
                "System",
                "Default",
                source,
                localAlias = { id, isServer -> if (id == "zhuque-fangsong" && !isServer) "Local Alias" else null },
                builtinCatalogName = { if (it == "zhuque-fangsong") "朱雀仿宋" else null },
            ),
        )
        assertEquals(
            "Default",
            ReaderFontOrdering.resolveDisplayName("unknown-id", "System", "Default", source),
        )
    }

    @Test
    fun detectMimeFromHeaderRecognizesSupportedFormats() {
        assertEquals("font/ttf", ReadingResourcesStore.detectMimeFromHeader(byteArrayOf(0, 1, 0, 0)))
        assertEquals("font/ttf", ReadingResourcesStore.detectMimeFromHeader(byteArrayOf(116, 114, 117, 101)))
        assertEquals("font/otf", ReadingResourcesStore.detectMimeFromHeader(byteArrayOf(79, 84, 84, 79)))
        assertEquals("font/woff", ReadingResourcesStore.detectMimeFromHeader(byteArrayOf(119, 79, 70, 70)))
        assertEquals("font/woff2", ReadingResourcesStore.detectMimeFromHeader(byteArrayOf(119, 79, 70, 50)))
        assertNull(ReadingResourcesStore.detectMimeFromHeader(byteArrayOf(0x25, 0x50, 0x44, 0x46)))
    }

    @Test
    fun readerThemeSourceRoundTripsFontMetadata() {
        val source = ReaderThemeSource(
            availableFonts = listOf("f1", "f2"),
            hiddenFontIDs = setOf("f2"),
            availableFontNames = mapOf("f1" to "My Serif", "f2" to "My Sans"),
            ownedAccountFontIDs = setOf("f1"),
            instanceFontIDs = setOf("f2"),
            fontPreferences = mapOf(
                "f1" to FontPreference(displayName = "Custom Serif", enabled = true),
                "f2" to FontPreference(enabled = false),
            ),
            accountFontOrder = listOf("f2", "f1"),
        )
        val restored = ReaderThemeSource.fromJson(source.toJson())
        assertEquals(source.availableFonts, restored.availableFonts)
        assertEquals(source.hiddenFontIDs, restored.hiddenFontIDs)
        assertEquals(source.availableFontNames, restored.availableFontNames)
        assertEquals(source.ownedAccountFontIDs, restored.ownedAccountFontIDs)
        assertEquals(source.instanceFontIDs, restored.instanceFontIDs)
        assertEquals(source.fontPreferences, restored.fontPreferences)
        assertEquals(source.accountFontOrder, restored.accountFontOrder)
    }
}
