package app.bookdock.android.data.server

import app.bookdock.android.model.CatalogUndoReceipt
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReadingProgress
import app.bookdock.android.model.ServerAccount
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RemoteAnnotationSyncTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val account = ServerAccount(instanceUrl = "https://example.test", userId = "u1")

    private fun newStore(): RemoteReadingStore {
        val reading = tempFolder.newFolder("reading")
        val cache = tempFolder.newFolder("cache")
        return RemoteReadingStore(reading, cache, availableCacheBytes = { 1024L * 1024L * 1024L })
    }

    @Test
    fun legacyStateJsonWithoutAnnotationFieldsLoadsCleanly() = runBlocking {
        val reading = tempFolder.newFolder("legacy-reading")
        val cache = tempFolder.newFolder("legacy-cache")
        val store = RemoteReadingStore(reading, cache, availableCacheBytes = { 1024L * 1024L * 1024L })
        store.enqueueProgress(
            account = account,
            bookId = "b1",
            revisionId = "rev-1",
            cfi = "epubcfi(/6/4!/4/2)",
            contentCfi = "epubcfi(/6/4!/4/2)",
            fraction = 0.25,
            chapter = "Ch 1",
            chapterHref = "ch1.xhtml",
            expectedUpdatedAtMs = 100L,
        )
        val state = File(reading, account.scopeKey).listFiles()!!.single { it.name.endsWith(".state.json") }
        val legacy = JSONObject(state.readText()).apply {
            remove("snapshotMarks")
            remove("marksConfirmed")
            remove("pendingAnnotations")
        }
        state.writeText(legacy.toString())
        assertEquals(1, store.getSyncStatus(account).pendingCount)
        assertTrue(store.snapshotMarks(account, "b1", "rev-1").isEmpty())
    }

    @Test
    fun replayRewritesTemporaryIdAcrossQueuedEditAndDelete() = runBlocking {
        val store = newStore()
        val tempMark = ReaderMark(
            id = "temp-1",
            type = ReaderMarkType.HIGHLIGHT,
            cfiRange = "epubcfi(/6/4!/4/2)",
            text = "hello",
            style = "highlight",
            color = "yellow",
            revisionId = "rev-1",
        )
        store.enqueueAnnotationCreate(account, "b1", "rev-1", tempMark)
        store.enqueueAnnotationEdit(account, "b1", "rev-1", tempMark.copy(color = "blue"))
        store.deleteAnnotation(account, "b1", "rev-1", "temp-1")

        val editedIds = mutableListOf<String>()
        val deletedIds = mutableListOf<String>()

        store.replayPending(
            account = account,
            canReplay = { true },
            requireReadingSync = {},
            loadRevision = { "rev-1" },
            saveProgress = { _, _ -> ReadingProgress() },
            loadProgress = { null },
            createMark = { _, op -> op.mark!!.copy(id = "srv-99") },
            editMark = { _, op ->
                editedIds.add(op.mark!!.id)
                op.mark
            },
            deleteMark = { _, op ->
                deletedIds.add(op.targetId!!)
                CatalogUndoReceipt("tok-1", System.currentTimeMillis() + 60_000L)
            },
            undoMutation = {},
            loadMarks = { emptyList() },
        )

        assertEquals(listOf("srv-99"), editedIds)
        assertEquals(listOf("srv-99"), deletedIds)
        assertEquals(0, store.getSyncStatus(account).pendingCount)
        assertTrue(store.snapshotMarks(account, "b1", "rev-1").isEmpty())
    }

    @Test
    fun editorOpenedBeforeCreateReceiptCanSaveUsingTheOriginalId() = runBlocking {
        val store = newStore()
        val draft = ReaderMark("client-id", ReaderMarkType.NOTE, note = "First draft", revisionId = "rev-1")
        store.enqueueAnnotationCreate(account, "b1", "rev-1", draft)
        store.replayPending(
            account, { true }, {}, { "rev-1" }, { _, _ -> ReadingProgress() }, { null },
            createMark = { _, op -> op.mark!!.copy(id = "server-id") },
            editMark = { _, op -> op.mark!! },
            deleteMark = { _, _ -> null },
            undoMutation = {},
            loadMarks = { emptyList() },
        )

        assertEquals("server-id", store.snapshotMarks(account, "b1", "rev-1").single().id)
        store.enqueueAnnotationEdit(account, "b1", "rev-1", draft.copy(note = "Second draft"))
        var saved: ReaderMark? = null
        store.replayPending(
            account, { true }, {}, { "rev-1" }, { _, _ -> ReadingProgress() }, { null },
            createMark = { _, op -> op.mark!! },
            editMark = { _, op -> op.mark!!.also { saved = it } },
            deleteMark = { _, _ -> null },
            undoMutation = {},
            loadMarks = { emptyList() },
        )
        assertEquals("server-id", saved?.id)
        assertEquals("Second draft", saved?.note)
    }

    @Test
    fun missingEditedAnnotationDoesNotRejectTheNextWrite() = runBlocking {
        val store = newStore()
        val note = ReaderMark("gone", ReaderMarkType.NOTE, note = "Text", revisionId = "rev-1")
        store.enqueueAnnotationCreate(account, "b1", "rev-1", note)
        store.enqueueAnnotationEdit(account, "b1", "rev-1", note.copy(note = "Late edit"))
        store.enqueueAnnotationCreate(account, "b1", "rev-1", note.copy(id = "other", note = "Keep"))
        store.replayPending(
            account, { true }, {}, { "rev-1" }, { _, _ -> ReadingProgress() }, { null },
            createMark = { _, op -> op.mark!! },
            editMark = { _, _ -> throw ServerException.Api(404, "ANNOTATION_NOT_FOUND", null) },
            deleteMark = { _, _ -> null },
            undoMutation = {},
            loadMarks = { emptyList() },
        )
        assertEquals(1, store.getSyncStatus(account).rejectedCount)
        assertEquals(0, store.getSyncStatus(account).pendingCount)
        assertEquals(listOf("other"), store.snapshotMarks(account, "b1", "rev-1").map { it.id })
    }

    @Test
    fun deleteTreatsAnnotationNotFoundAsAlreadyApplied() = runBlocking {
        val store = newStore()
        val mark = ReaderMark(
            id = "srv-1",
            type = ReaderMarkType.BOOKMARK,
            cfiRange = "epubcfi(/6/4!/4/2)",
            text = "bm",
            revisionId = "rev-1",
        )
        store.enqueueAnnotationCreate(account, "b1", "rev-1", mark)
        store.replayPending(
            account = account,
            canReplay = { true },
            requireReadingSync = {},
            loadRevision = { "rev-1" },
            saveProgress = { _, _ -> ReadingProgress() },
            loadProgress = { null },
            createMark = { _, op -> op.mark!! },
            editMark = { _, op -> op.mark!! },
            deleteMark = { _, _ -> null },
            undoMutation = {},
            loadMarks = { emptyList() },
        )
        store.deleteAnnotation(account, "b1", "rev-1", "srv-1")
        store.replayPending(
            account = account,
            canReplay = { true },
            requireReadingSync = {},
            loadRevision = { "rev-1" },
            saveProgress = { _, _ -> ReadingProgress() },
            loadProgress = { null },
            createMark = { _, op -> op.mark!! },
            editMark = { _, op -> op.mark!! },
            deleteMark = { _, _ -> throw ServerException.Api(404, "ANNOTATION_NOT_FOUND", null) },
            undoMutation = {},
            loadMarks = { emptyList() },
        )

        assertEquals(0, store.getSyncStatus(account).pendingCount)
        assertEquals(0, store.getSyncStatus(account).rejectedCount)
        assertTrue(store.snapshotMarks(account, "b1", "rev-1").isEmpty())
    }

    @Test
    fun undoBeforeReplayRemovesQueuedDeleteAndKeepsMarkVisible() = runBlocking {
        val store = newStore()
        val mark = ReaderMark(
            id = "m-local",
            type = ReaderMarkType.HIGHLIGHT,
            cfiRange = "epubcfi(/6/4!/4/6)",
            text = "keep me",
            revisionId = "rev-1",
        )
        store.enqueueAnnotationCreate(account, "b1", "rev-1", mark)
        val receipt = store.deleteAnnotation(account, "b1", "rev-1", "m-local")
        assertTrue(store.snapshotMarks(account, "b1", "rev-1").isEmpty())

        store.undoAnnotationDeletion(account, "b1", "rev-1", receipt)
        assertEquals(listOf("m-local"), store.snapshotMarks(account, "b1", "rev-1").map { it.id })
    }

    @Test
    fun revisionMismatchMarksPendingAnnotationsAsRevisionChanged() = runBlocking {
        val store = newStore()
        val mark = ReaderMark(
            id = "m-old",
            type = ReaderMarkType.NOTE,
            cfiRange = "epubcfi(/6/4!/4/2)",
            text = "old",
            note = "old note",
            revisionId = "rev-1",
        )
        store.enqueueAnnotationCreate(account, "b1", "rev-1", mark)
        store.replayPending(
            account = account,
            canReplay = { true },
            requireReadingSync = {},
            loadRevision = { "rev-2" },
            saveProgress = { _, _ -> ReadingProgress() },
            loadProgress = { null },
            createMark = { _, op -> op.mark!! },
            editMark = { _, op -> op.mark!! },
            deleteMark = { _, _ -> null },
            undoMutation = {},
            loadMarks = { emptyList() },
        )

        assertEquals(0, store.getSyncStatus(account).pendingCount)
        assertEquals(1, store.getSyncStatus(account).rejectedCount)
    }

    @Test
    fun permissionFailureRevokesDownloadAndMarksAnnotationsFailed() = runBlocking {
        val reading = tempFolder.newFolder("perm-reading")
        val cache = tempFolder.newFolder("perm-cache")
        val store = RemoteReadingStore(reading, cache, availableCacheBytes = { 1024L * 1024L * 1024L })
        val mark = ReaderMark(
            id = "m-perm",
            type = ReaderMarkType.HIGHLIGHT,
            cfiRange = "epubcfi(/6/4!/4/2)",
            text = "x",
            revisionId = "rev-1",
        )
        store.enqueueAnnotationCreate(account, "b1", "rev-1", mark)
        store.replayPending(
            account = account,
            canReplay = { true },
            requireReadingSync = {},
            loadRevision = { throw ServerException.Api(403, "FORBIDDEN", null) },
            saveProgress = { _, _ -> ReadingProgress() },
            loadProgress = { null },
            createMark = { _, op -> op.mark!! },
            editMark = { _, op -> op.mark!! },
            deleteMark = { _, _ -> null },
            undoMutation = {},
            loadMarks = { emptyList() },
        )

        assertEquals(0, store.getSyncStatus(account).pendingCount)
        assertEquals(1, store.getSyncStatus(account).rejectedCount)
        assertTrue(File(reading, account.scopeKey).exists())
    }
}
