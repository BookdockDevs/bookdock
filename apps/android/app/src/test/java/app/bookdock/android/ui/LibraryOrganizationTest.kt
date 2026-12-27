package app.bookdock.android.ui

import app.bookdock.android.model.BookSortField
import app.bookdock.android.model.BookSortOrder
import app.bookdock.android.model.CatalogVisibility
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.DeviceBookMetadata
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerBook
import app.bookdock.android.model.ServerLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryOrganizationTest {

    @Test
    fun `a failed hidden taxonomy fetch preserves cached rules and the server fallback`() {
        val account = ServerAccount(instanceUrl = "https://example.com", userId = "u1")
        val library = ServerLibrary("private", "My shelves", "private")
        val categorized = ServerBook("one", "Categorized", format = "epub", categoryPath = listOf("Private", "Subtree"))
        val inherited = ServerBook("two", "Inherited", format = "epub", effectiveHidden = true)
        val visible = ServerBook("three", "Visible", format = "epub")
        val state = AppUiState(
            connectedAccount = account,
            libraries = listOf(library),
            serverBooks = listOf(categorized, inherited, visible),
            visibilityLoadedLibraryId = library.id,
            catalogVisibility = CatalogVisibility(classificationsKnown = false),
            cachedCatalogVisibility = CatalogVisibility(hiddenCategoryPaths = listOf(listOf("Private"))),
        )
        assertEquals(listOf("server:three"), state.visibleBooks.map { it.stableId })
        assertEquals(listOf("server:three"), state.copy(cachedCatalogVisibility = null).visibleBooks.map { it.stableId })
        assertEquals(3, state.copy(catalogVisibility = CatalogVisibility()).visibleBooks.size)
    }

    @Test
    fun `author and series filters intersect full search without replacing it`() {
        val first = dev("first", "Dune", author = "Frank Herbert").copy(
            fileMetadata = DeviceBookMetadata(series = "Dune Saga", description = "On Arrakis"),
        )
        val second = dev("second", "Dune Companion", author = "Frank Herbert Jr").copy(fileMetadata = first.fileMetadata)
        val state = AppUiState(
            deviceBooks = listOf(first, second),
            searchQuery = "Arrakis",
            authorFilter = "Frank Herbert",
            seriesFilter = "Dune Saga",
        )
        assertTrue(state.visibleBooks.isEmpty())
        assertEquals(listOf("device:first"), state.copy(fullLibrarySearch = true).visibleBooks.map { it.stableId })
    }

    private fun dev(
        id: String,
        title: String,
        author: String? = null,
        addedAtMs: Long = 1000L,
        lastReadAtMs: Long? = null,
        pinned: Boolean = false,
        hidden: Boolean = false,
        deletedAtMs: Long? = null,
    ) = DeviceBook(
        id = id,
        title = title,
        authors = listOfNotNull(author),
        format = "epub",
        fileName = "$title.epub",
        addedAtMs = addedAtMs,
        lastReadAtMs = lastReadAtMs,
        pinned = pinned,
        hidden = hidden,
        deletedAtMs = deletedAtMs,
    )

    @Test
    fun `keeps pinned books first across all sort fields and orders`() {
        val books = listOf(
            dev("1", "Zebra", author = "Zoe", addedAtMs = 100L, lastReadAtMs = 500L),
            dev("2", "Alpha", author = "Amy", addedAtMs = 300L, lastReadAtMs = 100L),
            dev("3", "Middle", author = "Ben", addedAtMs = 200L, lastReadAtMs = 200L, pinned = true),
        )
        val byTitleAsc = AppUiState(
            deviceBooks = books,
            sortField = BookSortField.TITLE,
            sortOrder = BookSortOrder.ASC,
        ).visibleBooks
        assertEquals(listOf("device:3", "device:2", "device:1"), byTitleAsc.map { it.stableId })

        val byTitleDesc = AppUiState(
            deviceBooks = books,
            sortField = BookSortField.TITLE,
            sortOrder = BookSortOrder.DESC,
        ).visibleBooks
        assertEquals(listOf("device:3", "device:1", "device:2"), byTitleDesc.map { it.stableId })

        val byCreatedDesc = AppUiState(
            deviceBooks = books,
            sortField = BookSortField.CREATED_AT,
            sortOrder = BookSortOrder.DESC,
        ).visibleBooks
        assertEquals(listOf("device:3", "device:2", "device:1"), byCreatedDesc.map { it.stableId })

        val byAuthorAsc = AppUiState(
            deviceBooks = books,
            sortField = BookSortField.AUTHOR,
            sortOrder = BookSortOrder.ASC,
        ).visibleBooks
        assertEquals(listOf("device:3", "device:2", "device:1"), byAuthorAsc.map { it.stableId })
    }

    @Test
    fun `filters hidden books unless showsHiddenBooks is enabled and supports search`() {
        val visible = dev("1", "Dune", author = "Frank Herbert")
        val hidden = dev("2", "Hidden Dune", author = "Frank Herbert", hidden = true)

        val defaultList = AppUiState(deviceBooks = listOf(visible, hidden)).visibleBooks
        assertEquals(listOf("device:1"), defaultList.map { it.stableId })

        val withHidden = AppUiState(
            deviceBooks = listOf(visible, hidden),
            showsHiddenBooks = true,
        )
        assertEquals(2, withHidden.visibleBooks.size)
        // Mirrors iOS: showsHiddenBooks is a visibility toggle, not an active filter chip.
        assertEquals(false, withHidden.hasActiveFilters)

        val searched = AppUiState(
            deviceBooks = listOf(visible, hidden, dev("3", "Other", author = "Someone")),
            showsHiddenBooks = true,
            searchQuery = "herbert",
        ).visibleBooks
        assertEquals(2, searched.size)
        assertTrue(searched.none { it.stableId == "device:3" })
    }

    @Test
    fun `trash view lists device and server trashed books sorted by deletedAt descending`() {
        val account = ServerAccount(instanceUrl = "https://example.com", userId = "u1")
        val state = AppUiState(
            connectedAccount = account,
            viewingTrash = true,
            trashedDeviceBooks = listOf(dev("d1", "Local Trash", deletedAtMs = 2000L)),
            trashedServerBooks = listOf(
                ServerBook(id = "s1", title = "Server Trash", format = "epub", deletedAtMs = 5000L),
            ),
        )
        val trashItems = state.visibleBooks
        assertEquals(listOf("server:s1", "device:d1"), trashItems.map { it.stableId })
        assertEquals(2, state.trashCount)
    }

    @Test
    fun `resolveBookByStableId merges fetched server detail metadata`() {
        val state = AppUiState(
            serverBooks = listOf(ServerBook(id = "s1", title = "Book", format = "epub", pinned = true)),
            serverBookDetails = mapOf(
                "s1" to ServerBook(
                    id = "s1",
                    title = "Book",
                    format = "epub",
                    description = "Rich description",
                    publisher = "Bookdock Press",
                    wordCount = 120000,
                )
            ),
        )
        val resolved = state.resolveBookByStableId("server:s1") as LibraryBookItem.Server
        assertEquals("Rich description", resolved.book.description)
        assertEquals("Bookdock Press", resolved.book.publisher)
        assertEquals(120000, resolved.book.wordCount)
        assertTrue(resolved.pinned)
    }

    @Test
    fun `hides server books inherited from hidden shelf, category subtree, or tag and guards pre-directory leak`() {
        val account = ServerAccount(instanceUrl = "https://example.com", userId = "u1")
        val personalLib = ServerLibrary(id = "lib-1", name = "Personal", type = "private", relation = "owner")

        val plainBook = ServerBook(id = "b-plain", title = "Plain", format = "epub")
        val hiddenShelfBook = ServerBook(id = "b-shelf", title = "In Hidden Shelf", format = "epub", shelfId = "shelf-secret")
        val hiddenCatChildBook = ServerBook(
            id = "b-cat",
            title = "In Hidden Subcategory",
            format = "epub",
            categoryPath = listOf("Private", "Manga"),
        )
        val hiddenTagBook = ServerBook(
            id = "b-tag",
            title = "Tagged Secret",
            format = "epub",
            tags = listOf("nsfw"),
        )

        val allBooks = listOf(plainBook, hiddenShelfBook, hiddenCatChildBook, hiddenTagBook)

        // 1. Before directory visibility loads and with no cached visibility: leak guard hides books with shelf/category/tags.
        val coldNoVisibility = AppUiState(
            connectedAccount = account,
            libraries = listOf(personalLib),
            serverBooks = allBooks,
        )
        assertEquals(listOf("server:b-plain"), coldNoVisibility.visibleBooks.map { it.stableId })

        // 2. After directory visibility loads: inherited hidden books stay hidden when showsHiddenBooks=false.
        val visibility = CatalogVisibility(
            hiddenShelfIds = setOf("shelf-secret"),
            hiddenCategoryPaths = listOf(listOf("Private")),
            hiddenTagNames = setOf("nsfw"),
        )
        val loadedState = coldNoVisibility.copy(
            catalogVisibility = visibility,
            visibilityLoadedLibraryId = "lib-1",
        )
        assertEquals(listOf("server:b-plain"), loadedState.visibleBooks.map { it.stableId })
        assertFalse(loadedState.isBookEffectivelyHidden(LibraryBookItem.Server(plainBook)))
        assertTrue(loadedState.isBookEffectivelyHidden(LibraryBookItem.Server(hiddenShelfBook)))
        assertTrue(loadedState.isBookEffectivelyHidden(LibraryBookItem.Server(hiddenCatChildBook)))
        assertTrue(loadedState.isBookEffectivelyHidden(LibraryBookItem.Server(hiddenTagBook)))

        // 3. Enabling showsHiddenBooks reveals all books while keeping effective hidden badges accurate.
        val revealedState = loadedState.copy(showsHiddenBooks = true)
        assertEquals(4, revealedState.visibleBooks.size)
        assertTrue(revealedState.isBookEffectivelyHidden(LibraryBookItem.Server(hiddenShelfBook)))
    }
}
