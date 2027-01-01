package app.bookdock.android.ui

import app.bookdock.android.data.device.DeviceCatalogMembership
import app.bookdock.android.data.device.DeviceCatalogSnapshot
import app.bookdock.android.data.device.DeviceCatalogStore
import app.bookdock.android.data.server.CatalogSync
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.model.LibrarySourceFilter
import app.bookdock.android.model.ServerCategory
import app.bookdock.android.model.ServerShelf
import app.bookdock.android.model.ServerTag
import app.bookdock.android.model.BookSortField
import app.bookdock.android.model.BookSortOrder
import app.bookdock.android.model.CatalogVisibility
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.DeviceBookMetadata
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerBook
import app.bookdock.android.model.ServerLibrary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryOrganizationTest {
    @Test
    fun availableBooksAreVisibleWhileRestoringTheOtherCatalog() {
        val restoring = AppUiState(deviceCatalogLoaded = true, loadingCatalog = true)
        assertFalse(restoring.awaitingLibraryContent(hasVisibleBooks = true))
        assertTrue(restoring.awaitingLibraryContent(hasVisibleBooks = false))
        val cached = restoring.copy(catalogInitialized = true, hasCatalogSnapshot = true)
        assertFalse(cached.awaitingLibraryContent(hasVisibleBooks = false))
        assertTrue(cached.copy(deviceCatalogLoaded = false).awaitingLibraryContent(hasVisibleBooks = false))
    }

    @Test
    fun newerOrExplicitLocationsOverrideTheParkedPage() {
        val progress = app.bookdock.android.model.ReadingProgress(cfi = "new", updatedAtMs = 20)
        assertFalse(app.bookdock.android.reader.canResumePosition("old", 10, progress))
        assertFalse(app.bookdock.android.reader.canResumePosition("old", 20, progress.copy(updatedAtMs = null)))
        assertTrue(app.bookdock.android.reader.canResumePosition("new", 10, progress))
        assertTrue(app.bookdock.android.reader.canResumePosition("old", 20, progress))
    }

    @Test
    fun lateBatchResultsRequireTheOriginalLibrarySession() {
        val origin = AppUiState(connectedAccount = ServerAccount("https://example.org", "alice"))
        assertTrue(origin.sameLibrarySession(origin.copy()))
        assertFalse(origin.sameLibrarySession(origin.copy(connectedAccount = ServerAccount("https://example.org", "bob"))))
        assertFalse(origin.sameLibrarySession(origin.copy(connectedAccount = ServerAccount("https://other.org", "alice"))))
        assertFalse(origin.sameLibrarySession(origin.copy(directorySession = 1)))
        assertFalse(origin.sameLibrarySession(origin.copy(activeLibrary = ServerLibrary("s", "Shared", "shared"))))
        assertFalse(origin.sameLibrarySession(origin.copy(viewingTrash = true)))
    }


    @Test
    fun `prefetch follows the visible grid even when the most recent book is filtered out`() {
        val recent = ServerBook("recent", "Recent", format = "epub", revisionId = "r1", readStatus = "reading", lastReadAtMs = 20)
        val shown = recent.copy(id = "shown", title = "Shown", lastReadAtMs = 10)
        val state = AppUiState(
            connectedAccount = ServerAccount("https://example.com", "reader"),
            serverBooks = listOf(recent, shown),
            searchQuery = "Shown",
        )
        val grid = state.visibleBooks
        assertEquals("shown", state.recentWarmupCandidate(grid)?.id)
        assertEquals(null, state.recentWarmupCandidate(emptyList()))
        assertEquals(null, state.copy(viewingTrash = true).recentWarmupCandidate(grid))
        assertEquals(null, state.copy(connectedAccount = null).recentWarmupCandidate(grid))
    }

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

    @Test
    fun `device organization survives reload and corrupt snapshots cannot be overwritten`() {
        val file = java.io.File.createTempFile("device-catalog", ".json")
        try {
            val store = DeviceCatalogStore(file)
            file.writeText("{invalid")
            assertTrue(runCatching { store.createShelf("New") }.isFailure)
            assertEquals("{invalid", file.readText())
            file.delete()
            val shelf = store.createShelf("Local")
            store.setMembership("one", DeviceCatalogMembership(shelf.id, listOf("A", "B"), listOf("X", "X")), emptySet())
            store.updateCategory(listOf("A", "B"), hidden = true)
            store.updateCategory(listOf("A"), name = "C")
            val state = AppUiState(deviceBooks = listOf(dev("one", "Book")), deviceCatalogSnapshot = DeviceCatalogStore(file).load())
            assertEquals(listOf("C", "B"), state.deviceCatalogSnapshot.membership.getValue("one").categoryPath)
            assertTrue(state.visibleBooks.isEmpty())
            assertEquals(1, state.directory(true).tags.single().bookCount)
            store.deleteShelf(shelf.id)
            assertEquals(null, store.load().membership.getValue("one").shelfId)
            store.removeMembership("one")
            assertTrue(store.load().membership.isEmpty())
        } finally {
            file.delete()
        }
    }

    @Test
    fun `mixed directory preserves ownership and hidden branches do not survive selection`() {
        val root = ServerCategory("""["A"]""", listOf("A"), "A", subtreeBookCount = 1, hidden = true)
        val leaf = ServerCategory("""["A","B"]""", listOf("A", "B"), "B", parentId = root.id, subtreeBookCount = 1)
        val base = AppUiState(
            connectedAccount = ServerAccount("https://example.org", "alice"),
            deviceBooks = listOf(dev("one", "One")),
            directoryCategories = listOf(root, leaf),
            directoryShelves = listOf(ServerShelf("s", "Shelf", bookCount = 2)),
            directoryTags = listOf(ServerTag("T", 2), ServerTag("Hidden books only", 1, visibleCount = 0)),
            selectedCategoryPath = leaf.path,
        )
        val state = base.copy(deviceCatalogSnapshot = DeviceCatalogSnapshot(membership = mapOf(
            "one" to DeviceCatalogMembership(base.accountShelfKey("s"), tags = listOf("T")),
        )))
        assertTrue(state.directory().categories.isEmpty())
        assertEquals(null, state.reconcileDirectory().selectedCategoryPath)
        assertEquals(listOf(root.id, leaf.id), state.directoryOrderGroups(DirectoryKind.CATEGORY).flatMap { it.rows }.map { it.orderKey })
        assertEquals(3, state.directory().tags.single().bookCount)
        assertEquals(3, state.directory().shelves.single().bookCount)
        assertEquals(1, state.copy(sourceFilter = LibrarySourceFilter.DEVICE).directory().tags.single().bookCount)
        assertEquals(2, state.copy(sourceFilter = LibrarySourceFilter.SERVER).directory().tags.single().bookCount)
        assertEquals(2, state.copy(sourceFilter = LibrarySourceFilter.DOWNLOADED).directory().tags.single().bookCount)
        assertEquals(2, state.directory(true).tags.size)
        assertTrue(state.copy(activeLibrary = ServerLibrary("shared", "Shared", "shared")).withoutDirectory().directory(true).tags.isEmpty())
        assertEquals(2, state.copy(connectedAccount = ServerAccount("https://example.org", "bob")).directory().shelves.single().bookCount)
    }

    @Test
    fun `directory cache preserves visible counts and is removed with a revoked catalog`() {
        val root = java.nio.file.Files.createTempDirectory("bookdock-directory").toFile()
        try {
            val catalog = CatalogSync(root)
            val account = ServerAccount("https://example.org", "alice")
            val tag = ServerTag("T", 4, visibleCount = 1)
            catalog.saveDirectorySnapshot(account, "library", emptyList(), emptyList(), listOf(tag))
            assertEquals(tag, catalog.loadDirectorySnapshot(account, "library")?.tags?.single())
            catalog.discardLibrary(account, "library") { true }
            assertEquals(null, catalog.loadDirectorySnapshot(account, "library"))
        } finally {
            root.deleteRecursively()
        }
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
    fun `reopening the same book ignores late failure and cleanup from the cancelled request`() = runTest {
        val book = ServerBook(id = "s1", title = "Book", format = "epub")
        val item = LibraryBookItem.Server(book, isDownloaded = false)
        val state = MutableStateFlow(AppUiState(detailBookId = item.stableId))
        val firstStarted = CompletableDeferred<Unit>()
        val finishFirst = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val finishSecond = CompletableDeferred<ServerBook>()
        val first = launch {
            state.refreshBookDetail(item, { true }, {
                firstStarted.complete(Unit)
                withContext(NonCancellable) {
                    finishFirst.await()
                    error("Late failure")
                }
            }, { _, _ -> error("Unexpected shared request") })
        }
        firstStarted.await()
        first.cancel()
        val second = launch {
            state.refreshBookDetail(item, { true }, {
                secondStarted.complete(Unit)
                finishSecond.await()
            }, { _, _ -> error("Unexpected shared request") })
        }
        secondStarted.await()
        finishFirst.complete(Unit)
        first.join()
        assertEquals(book.id, state.value.loadingDetailBookId)
        assertEquals(null, state.value.detailLoadErrorBookId)
        finishSecond.complete(book)
        second.join()
        assertEquals(null, state.value.loadingDetailBookId)
        assertEquals(book, state.value.serverBookDetails[book.id])
    }

    @Test
    fun `newer detail replaces catalog metadata including cleared fields but keeps shelf state`() {
        val catalog = ServerBook(
            id = "s1", title = "Old", format = "epub", updatedAtMs = 10,
            authors = listOf("Writer"), series = "Old series", seriesIndex = 2.0,
            coverKey = "old", coverVersion = "1", coverUrl = "old.jpg",
            tags = listOf("Old"), categoryPath = listOf("Old"), pinned = true,
        )
        val detail = ServerBook(
            id = "s1", title = "New", format = "epub", updatedAtMs = 20,
            tags = listOf("Tag"), categoryPath = listOf("New"), subjects = listOf("History"),
        )
        val state = AppUiState(serverBooks = listOf(catalog), serverBookDetails = mapOf("s1" to detail))
        fun resolve(state: AppUiState) = (state.resolveBookByStableId("server:s1") as LibraryBookItem.Server).book
        assertEquals(detail.copy(pinned = true), resolve(state))
        assertEquals(catalog.copy(updatedAtMs = 30), resolve(state.copy(serverBooks = listOf(catalog.copy(updatedAtMs = 30)))))
        val replacement = detail.copy(coverKey = "new", updatedAtMs = 10)
        assertEquals(replacement.copy(pinned = true), resolve(state.copy(serverBookDetails = mapOf("s1" to replacement))))
    }

    @Test
    fun `missing selection falls back to readable default before first supported version`() {
        val first = ServerBook(id = "a", title = "A", format = "epub", sharedLibraryId = "library",
            libraryVersionLinkId = "first", defaultVersionLinkId = "default")
        val preferred = first.copy(id = "b", libraryVersionLinkId = "default")
        val state = AppUiState(selectedDetailVersion = "gone")
        assertEquals(preferred, state.selectSharedDetail(listOf(first, preferred), first))
        val anchor = LibraryBookItem.Server(first)
        val changed = state.copy(detailBookId = anchor.stableId, sharedDetailAnchor = anchor,
            serverBooks = listOf(preferred)).withVersions(first, listOf(preferred))
        assertEquals(anchor, changed.detailBase())
        assertEquals(preferred, (changed.detailItem(requireNotNull(changed.detailBase())) as LibraryBookItem.Server).book)
        assertEquals(first, state.selectSharedDetail(listOf(first, preferred.copy(versionStatus = "unlisted")), first))
        assertEquals(null, state.selectSharedDetail(listOf(first.copy(effectiveHidden = true)), first))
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
