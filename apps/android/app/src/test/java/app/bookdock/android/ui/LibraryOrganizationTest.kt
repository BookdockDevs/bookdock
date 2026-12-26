package app.bookdock.android.ui

import app.bookdock.android.model.BookSortField
import app.bookdock.android.model.BookSortOrder
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryOrganizationTest {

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
        ).visibleBooks
        assertEquals(2, withHidden.size)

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
}
