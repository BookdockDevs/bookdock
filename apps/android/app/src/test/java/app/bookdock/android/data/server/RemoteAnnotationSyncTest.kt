package app.bookdock.android.data.server

import app.bookdock.android.model.CatalogUndoReceipt
import app.bookdock.android.model.ReaderContentImage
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
    fun lostCreateReceiptReusesUploadedFilesAndMapsPendingAndOpenEdits() = runBlocking {
        var store = newStore()
        val key = "reader.server.${account.scopeKey}.b1"
        val image = ReaderContentImage(java.util.UUID.randomUUID().toString(), "a.png", "image/png", 3)
        val file = File(store.imageDirectory(key).apply { mkdirs() }, image.id)
        file.writeText("abc")
        val mark = ReaderMark("tmp", ReaderMarkType.NOTE, "epubcfi(/6/4)", text = "excerpt",
            images = listOf(image), revisionId = "rev-1")
        store.enqueueAnnotationCreate(account, "b1", "rev-1", mark)
        store.enqueueAnnotationEdit(account, "b1", "rev-1", mark.copy(note = "offline"))
        val other = account.copy(userId = "other")
        assertTrue(store.snapshotMarks(other, "b1", "rev-1").isEmpty())
        assertTrue(!File(store.imageDirectory("reader.server.${other.scopeKey}.b1"), image.id).exists())
        val uploaded = image.copy(id = "cfile_123456789012345678901", url = "/api/v1/content-files/123")
        var uploads = 0
        var draft: String? = null
        var receipt: String? = null
        suspend fun replay() {
            store.replayPending(account, { true }, {}, { "rev-1" }, { _, _ -> ReadingProgress() }, { null },
                createMark = { book, op ->
                    val prepared = store.prepareImages(account, book, op, { _, _, local ->
                        assertEquals("abc", local.readText())
                        uploads++
                        uploaded
                    }, { error("Unexpected cancellation") })
                    if (draft == null) {
                        draft = requireNotNull(prepared.draftId)
                        receipt = op.id
                        throw ServerException.Api(503, "UNAVAILABLE", null)
                    }
                    assertEquals(receipt, op.id)
                    assertEquals(draft, prepared.draftId)
                    assertEquals(uploaded.id, prepared.uploaded!!.single().id)
                    mark.copy(id = "server", images = listOf(uploaded))
                },
                editMark = { _, op ->
                    val edited = op.mark!!
                    assertEquals("server", edited.id)
                    assertEquals(uploaded.id, edited.images!!.single().id)
                    edited
                }, deleteMark = { _, _ -> null }, undoMutation = {}, loadMarks = { emptyList() })
        }
        replay()
        assertEquals(2, store.getSyncStatus(account).pendingCount)
        store = RemoteReadingStore(File(tempFolder.root, "reading"), File(tempFolder.root, "cache"))
        val restored = store.catalogState(account)
        assertEquals(store.getSyncStatus(account), restored.sync)
        assertEquals(store.localCatalogProgress(account), restored.progress)
        assertEquals(store.downloadedBookIds(account), restored.downloaded)
        replay()
        assertEquals(1, uploads)
        assertTrue(!file.exists())
        assertEquals(0, store.getSyncStatus(account).pendingCount)
        store.enqueueAnnotationEdit(account, "b1", "rev-1", mark.copy(note = "open draft"))
        val saved = store.snapshotMarks(account, "b1", "rev-1").single()
        assertEquals(uploaded.id, saved.images!!.single().id)
        assertEquals("open draft", saved.note)
        store.enqueueAnnotationEdit(account, "b1", "rev-1", saved.copy(images = emptyList()))
        assertTrue(store.snapshotMarks(account, "b1", "rev-1").single().images!!.isEmpty())
    }

    @Test
    fun expiredAttachmentIsReplacedOnlyOnExplicitRejection() = runBlocking {
        val store = newStore()
        val image = ReaderContentImage(java.util.UUID.randomUUID().toString(), "a.png", "image/png", 3)
        val file = File(store.imageDirectory("reader.server.${account.scopeKey}.b1").apply { mkdirs() }, image.id)
        file.writeText("abc")
        val mark = ReaderMark("tmp", ReaderMarkType.NOTE, "epubcfi(/6/4)", text = "excerpt",
            images = listOf(image), revisionId = "rev-1")
        store.enqueueAnnotationCreate(account, "b1", "rev-1", mark)
        val drafts = mutableSetOf<String>()
        store.replayPending(account, { true }, {}, { "rev-1" }, { _, _ -> ReadingProgress() }, { null },
            createMark = { book, op ->
                val prepared = store.prepareImages(account, book, op, { _, draft, local ->
                    assertTrue(local.exists())
                    assertTrue(drafts.add(draft))
                    image.copy(id = "remote-${drafts.size}", url = "/files")
                }, { error("Unexpected cancellation") })
                if (!op.replacedDraft) throw ServerException.Api(404, "CONTENT_FILE_NOT_FOUND", null)
                mark.copy(id = "server", images = prepared.uploaded)
            },
            editMark = { _, _ -> error("Unexpected edit") }, deleteMark = { _, _ -> null },
            undoMutation = {}, loadMarks = { emptyList() })
        assertEquals(2, drafts.size)
        assertEquals("remote-2", store.snapshotMarks(account, "b1", "rev-1").single().images!!.single().id)
        assertTrue(!file.exists())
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
        }
        state.writeText(legacy.toString())
        assertEquals(1, store.getSyncStatus(account).pendingCount)
        assertTrue(store.snapshotMarks(account, "b1", "rev-1").isEmpty())
    }

    @Test
    fun unifiedOperationsQueuePersistsAndReplaysInOrderAcrossRestart() = runBlocking {
        val reading = tempFolder.newFolder("unified-queue-reading")
        val cache = tempFolder.newFolder("unified-queue-cache")
        val store = RemoteReadingStore(reading, cache, availableCacheBytes = { 1024L * 1024L * 1024L })
        val mark = ReaderMark(
            id = "queued-mark-1",
            type = ReaderMarkType.HIGHLIGHT,
            cfiRange = "epubcfi(/6/4!/4/2)",
            text = "excerpt",
            style = "highlight",
            color = "yellow",
            revisionId = "rev-1",
        )
        store.enqueueProgress(
            account = account,
            bookId = "b1",
            revisionId = "rev-1",
            cfi = "epubcfi(/6/4!/4/2)",
            contentCfi = "epubcfi(/6/4!/4/2)",
            fraction = 0.42,
            chapter = "Ch 1",
            chapterHref = "ch1.xhtml",
            expectedUpdatedAtMs = null,
        )
        store.enqueueAnnotationCreate(account, "b1", "rev-1", mark)

        val reloaded = RemoteReadingStore(reading, cache, availableCacheBytes = { 1024L * 1024L * 1024L })
        assertEquals(2, reloaded.getSyncStatus(account).pendingCount)
        assertEquals(listOf("queued-mark-1"), reloaded.snapshotMarks(account, "b1", "rev-1").map { it.id })

        val replayed = mutableListOf<String>()
        reloaded.replayPending(
            account = account,
            canReplay = { true },
            requireReadingSync = {},
            loadRevision = { "rev-1" },
            saveProgress = { _, op ->
                replayed.add("progress")
                ReadingProgress(cfi = op.progress!!.cfi, fraction = op.progress!!.fraction, updatedAtMs = 2000L)
            },
            loadProgress = { null },
            createMark = { _, op ->
                replayed.add("create:${op.mark!!.id}")
                op.mark!!.copy(id = "server-mark-1")
            },
            editMark = { _, op -> op.mark!! },
            deleteMark = { _, _ -> null },
            undoMutation = {},
            loadMarks = { emptyList() },
        )

        assertEquals(listOf("progress", "create:queued-mark-1"), replayed)
        assertEquals(0, reloaded.getSyncStatus(account).pendingCount)
        assertEquals(listOf("server-mark-1"), reloaded.snapshotMarks(account, "b1", "rev-1").map { it.id })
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
                val edited = op.mark!!
                editedIds.add(edited.id)
                edited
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
