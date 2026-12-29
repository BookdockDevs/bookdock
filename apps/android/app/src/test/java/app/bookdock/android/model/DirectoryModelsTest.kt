package app.bookdock.android.model

import app.bookdock.android.data.server.BookDockServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectoryModelsTest {

    @Test
    fun extractInviteToken_handlesRawCodeAndUrls() {
        val code = "0123456789ABCDEF"
        val instance = "https://books.example.com"
        assertEquals(code, extractInviteToken(" +${code.lowercase()} "))
        assertEquals(code, extractInviteToken("$instance:443/library/+$code", instance))
        for (invalid in listOf("http://books.example.com", "$instance:8443", "https://other.example.com", "https://user@books.example.com")) {
            assertNull(extractInviteToken("$invalid/library/+$code", instance))
        }
        assertNull(extractInviteToken("$instance/register?invite=$code", instance))
        assertNull(extractInviteToken("0123456789ABCDEI"))
        assertNull(extractInviteToken("short"))
    }

    @Test
    fun sortDirectoryShelves_keepsPinnedFirstAndRespectsMode() {
        val a = ServerShelf(id = "a", name = "Beta", bookCount = 2, pinned = false, sortOrder = 1, createdAtMs = 100)
        val b = ServerShelf(id = "b", name = "Alpha", bookCount = 10, pinned = false, sortOrder = 2, createdAtMs = 200)
        val c = ServerShelf(id = "c", name = "Zeta", bookCount = 1, pinned = true, sortOrder = 3, createdAtMs = 50)

        assertEquals(
            listOf("c", "a", "b"),
            sortDirectoryShelves(listOf(b, a, c), DirectorySortPreference(DirectorySortMode.MANUAL)).map { it.id },
        )
        assertEquals(
            listOf("c", "b", "a"),
            sortDirectoryShelves(listOf(a, b, c), DirectorySortPreference(DirectorySortMode.NAME, DirectorySortDirection.ASC)).map { it.id },
        )
        assertEquals(
            listOf("c", "b", "a"),
            sortDirectoryShelves(listOf(a, b, c), DirectorySortPreference(DirectorySortMode.BOOK_COUNT, DirectorySortDirection.DESC)).map { it.id },
        )
    }

    @Test
    fun sortDirectoryCategories_preservesTreeGrouping() {
        val rootA = ServerCategory(id = "1", path = listOf("Fiction"), name = "Fiction", parentId = null, subtreeBookCount = 5, sortOrder = 0)
        val childA = ServerCategory(id = "2", path = listOf("Fiction", "Sci-Fi"), name = "Sci-Fi", parentId = "1", subtreeBookCount = 3, sortOrder = 0)
        val rootB = ServerCategory(id = "3", path = listOf("History"), name = "History", parentId = null, subtreeBookCount = 9, sortOrder = 1)

        val byCount = sortDirectoryCategories(
            listOf(childA, rootA, rootB),
            DirectorySortPreference(DirectorySortMode.BOOK_COUNT, DirectorySortDirection.DESC),
        )
        assertEquals(listOf("3", "1", "2"), byCount.map { it.id })
    }

    @Test
    fun serverParsers_parseDirectoryModels() {
        val shelf = BookDockServer.parseShelf(
            JSONObject()
                .put("id", "s1")
                .put("name", "Favorites")
                .put("bookCount", 4)
                .put("pinned", true)
                .put("hidden", false)
                .put("sortOrder", 2),
        )
        assertEquals("s1", shelf.id)
        assertEquals(4, shelf.bookCount)
        assertTrue(shelf.pinned)

        val cat = BookDockServer.parseCategory(
            JSONObject()
                .put("id", "c1")
                .put("path", JSONArray().put("Fiction").put("Fantasy"))
                .put("parentId", "c0")
                .put("bookCount", 2)
                .put("subtreeBookCount", 7),
        )
        assertEquals("Fantasy", cat.name)
        assertEquals(listOf("Fiction", "Fantasy"), cat.path)
        assertEquals(7, cat.subtreeBookCount)

        val tag = BookDockServer.parseTag(
            JSONObject()
                .put("name", "Classic")
                .put("count", 3)
                .put("hidden", true),
        )
        assertEquals("Classic", tag.name)
        assertEquals(3, tag.bookCount)
        assertTrue(tag.hidden)

        val preview = BookDockServer.parseInvitePreview(
            JSONObject()
                .put("libraryId", "lib1").put("name", "Club").put("description", "Reading club")
                .put("relation", "none"),
        )
        assertEquals("lib1", preview.libraryId)
        assertEquals("Club", preview.libraryName)
        val receipt = JSONObject().put("relation", "member")
        assertTrue(BookDockServer.joinedLibrary(receipt, preview.library(), false).isJoined)
        assertTrue(BookDockServer.joinedLibrary(receipt.put("libraryId", "lib1"), preview.library(), true).isJoined)
        assertEquals("Reading club", preview.description)
    }
}
