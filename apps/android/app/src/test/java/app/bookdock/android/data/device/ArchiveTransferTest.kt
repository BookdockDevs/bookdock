package app.bookdock.android.data.device

import app.bookdock.android.model.ArchiveExportFormat
import app.bookdock.android.model.ArchiveImportPreview
import app.bookdock.android.model.ArchiveLocatorMatch
import app.bookdock.android.model.ArchiveLocatorReport
import app.bookdock.android.model.ArchiveScope
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.DeviceBookReview
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReadingImportResult
import app.bookdock.android.model.ReadingImportSource
import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.ReviewBodyFormat
import app.bookdock.android.model.WeReadSessionStatus
import java.io.File
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveTransferTest {
    @Test
    fun notesOnlyMountIsIdempotentAndCannotEraseRecordedTime() {
        val mounted = JSONObject()
        val id = "weread:web:ds:1"
        assertTrue(recordMountedArchive(mounted, id, 0))
        assertEquals(0, mounted.getInt(id))
        assertFalse(recordMountedArchive(mounted, id, 0))
        assertTrue(recordMountedArchive(mounted, id, 30))
        assertFalse(recordMountedArchive(mounted, id, 0))
        assertEquals(30, mounted.getInt(id))
    }

    private fun tempHistoryFile(): File =
        File(Files.createTempDirectory("bd-history-test").toFile(), "legado.json")

    @Test
    fun damagedImportHistoryIsNeverOverwrittenByAnotherImport() {
        val file = tempHistoryFile()
        try {
            val store = DeviceHistoryImport(file)
            val incoming = DeviceHistoryImport.Entry("new", "New", marks = listOf(ReaderMark("m", ReaderMarkType.NOTE)))
            val preview = DeviceHistoryImport.Preview(listOf(incoming), 0)
            val valid = DeviceHistoryImport.Entry("old", "Old").toJson()
            val damaged = DeviceHistoryImport.Entry("bad", "Bad").toJson()
            for (record in listOf(JSONObject(), JSONObject(damaged.toString()).put("marks", JSONArray().put(JSONObject())),
                JSONObject(damaged.toString()).put("time", JSONObject().put("source", JSONObject())), valid)) {
                val original = JSONArray().put(valid).put(record).toString()
                file.writeText(original)
                assertTrue(runCatching { store.apply(preview, setOf("new"), ArchiveScope.ALL) }.isFailure)
                assertEquals(original, file.readText())
            }
        } finally {
            file.delete()
            file.parentFile?.delete()
        }
    }

    @Test
    fun deviceHistoryImportMergesDeduplicatesAndMigratesDurationOwner() {
        val file = tempHistoryFile()
        val store = DeviceHistoryImport(file)

        val mark1 = ReaderMark(id = "m1", type = ReaderMarkType.HIGHLIGHT, text = "quote 1", createdAt = 100L)
        val mark2 = ReaderMark(id = "m2", type = ReaderMarkType.NOTE, text = "quote 2", note = "idea", createdAt = 200L)
        val entryA = DeviceHistoryImport.Entry(
            id = "legado:a",
            title = "Book A",
            author = "Author A",
            marks = listOf(mark1),
            time = mapOf("dur:dev1:title" to DeviceHistoryImport.UndatedTime(seconds = 300, lastReadAt = 500L)),
        )
        assertEquals(1, store.apply(DeviceHistoryImport.Preview(listOf(entryA), 0), setOf("legado:a"), ArchiveScope.ALL))

        // Re-applying with lower duration keeps max; new mark appends; duration owner moves cleanly.
        val entryA2 = entryA.copy(
            marks = listOf(mark1, mark2),
            time = mapOf("dur:dev1:title" to DeviceHistoryImport.UndatedTime(seconds = 120, lastReadAt = 900L)),
        )
        store.apply(DeviceHistoryImport.Preview(listOf(entryA2), 0), setOf("legado:a"), ArchiveScope.ALL)
        val afterA2 = store.entries().single()
        assertEquals(2, afterA2.marks.size)
        assertEquals(300, afterA2.durationSeconds)
        assertEquals(900L, afterA2.lastActivityAt)

        // Move duration ownership to Book B.
        val entryB = DeviceHistoryImport.Entry(
            id = "legado:b",
            title = "Book B",
            time = mapOf("dur:dev1:title" to DeviceHistoryImport.UndatedTime(seconds = 450, lastReadAt = 1000L)),
        )
        store.apply(DeviceHistoryImport.Preview(listOf(entryB), 0), setOf("legado:b"), ArchiveScope.TIME)
        val byId = store.entries().associateBy { it.id }
        assertEquals(0, byId["legado:a"]!!.durationSeconds)
        assertEquals(2, byId["legado:a"]!!.marks.size)
        assertEquals(450, byId["legado:b"]!!.durationSeconds)

        // Clear time removes Book B completely, leaving Book A intact.
        assertFalse(store.clear("legado:b", ArchiveScope.TIME))
        assertTrue(store.clear("legado:a", ArchiveScope.TIME))
        assertEquals(listOf("legado:a"), store.entries().map { it.id })
        assertFalse(store.clear("legado:a", ArchiveScope.NOTES))
        assertTrue(store.entries().isEmpty())
    }

    @Test
    fun buildLegadoPreviewMapsBooksNotesDurationsAndSkippedCount() {
        val raw = JSONObject()
            .put("books", JSONArray().put(
                JSONObject()
                    .put("key", "k1")
                    .put("title", "Three Body")
                    .put("author", "Cixin Liu")
                    .put("sourceTitle", "Three Body")
                    .put("sourceAuthor", "Cixin Liu")
                    .put("unattributed", JSONObject.NULL),
            ))
            .put("notes", JSONArray().put(
                JSONObject()
                    .put("book", "k1")
                    .put("time", 1_700_000_000_000L)
                    .put("text", "Do not answer")
                    .put("note", "Great line")
                    .put("chapter", "Ch 1")
                    .put("chapterIndex", 2),
            ))
            .put("durations", JSONArray().put(
                JSONObject()
                    .put("book", "k1")
                    .put("device", "phone")
                    .put("sourceTitle", "Three Body")
                    .put("lastReadAt", 1_700_000_100_000L)
                    .put("seconds", 600),
            ))
            .put("issues", JSONArray().put(JSONObject().put("count", 3)))

        val preview = DeviceHistoryImport.buildLegadoPreview(raw)
        assertEquals(3, preview.skipped)
        assertEquals(1, preview.entries.size)
        val entry = preview.entries.single()
        assertTrue(entry.id.startsWith("legado:"))
        assertEquals(600, entry.durationSeconds)
        assertEquals(1, entry.marks.size)
        val mark = entry.marks.single()
        assertEquals(ReaderMarkType.NOTE, mark.type)
        assertEquals("underline", mark.style)
        assertNull(mark.cfiRange)
        assertEquals(false, mark.locationAvailable)
        assertEquals(2, mark.importChapterIndex)
    }

    @Test
    fun archiveTransferExportsExpectedSectionsAndFormats() {
        val book = DeviceBook(
            id = "b1",
            title = "Sample",
            authors = listOf("Alice"),
            format = "epub",
            fileName = "sample.epub",
            addedAtMs = 1_000L,
        )
        val mark = ReaderMark(id = "m1", type = ReaderMarkType.HIGHLIGHT, text = "hello", cfiRange = "epubcfi(/6/2)", createdAt = 2_000L)
        val review = DeviceBookReview(ratingHalves = 9, title = "Solid", body = "Worth reading", bodyFormat = ReviewBodyFormat.MARKDOWN, createdAt = 3_000L, updatedAt = 4_000L)
        val session = ReadingSession(id = "s1", bookId = "b1", date = "2026-12-01", durationSeconds = 120)
        val imported = DeviceHistoryImport.Entry(
            id = "weread:web:ds:99",
            title = "WeRead Book",
            author = "Bob",
            marks = listOf(ReaderMark(id = "wm1", type = ReaderMarkType.NOTE, text = "excerpt", note = "thought", createdAt = 5_000L)),
            time = mapOf("weread:web:ds:99" to DeviceHistoryImport.UndatedTime(seconds = 900)),
        )

        val all = ArchiveTransfer.buildDeviceExportJson(
            books = listOf(book),
            importedEntries = listOf(imported),
            marksForBook = { listOf(mark) },
            reviewForBook = { review },
            sessionsForBook = { listOf(session) },
            scope = ArchiveScope.ALL,
            mountedForBook = { mapOf("weread:web:ds:1" to 360, "legado:2" to 0) },
            nowMs = 99_999L,
        )
        assertEquals(1, all.getInt("version"))
        assertEquals("bookdock-data-export", all.getString("kind"))
        assertEquals(2, all.getJSONArray("books").length())
        assertEquals(1, all.getJSONArray("reviews").length())
        assertEquals("markdown", all.getJSONArray("reviews").getJSONObject(0).getString("bodyFormat"))
        assertEquals(4.5, all.getJSONArray("reviews").getJSONObject(0).getDouble("rating"), 0.001)
        assertEquals(1, all.getJSONArray("sessions").length())
        val facts = all.getJSONArray("durationFacts")
        assertEquals(3, facts.length())
        val mounted = (0 until facts.length()).map(facts::getJSONObject).single { it.getString("aggregationRole") == "reference" }
        assertEquals("b1", mounted.getString("archiveId"))
        assertEquals("weread", mounted.getString("source"))
        assertEquals("book_total", mounted.getString("granularity"))
        assertTrue(mounted.isNull("date"))
        assertEquals(360, mounted.getInt("durationSeconds"))

        val notesOnly = ArchiveTransfer.buildDeviceExportJson(
            books = listOf(book),
            importedEntries = listOf(imported),
            marksForBook = { listOf(mark) },
            reviewForBook = { review },
            sessionsForBook = { listOf(session) },
            scope = ArchiveScope.NOTES,
            importedId = "weread:web:ds:99",
        )
        assertFalse(notesOnly.has("sessions"))
        assertFalse(notesOnly.has("durationFacts"))
        assertEquals(1, notesOnly.getJSONArray("books").length())
        assertEquals("weread:web:ds:99", notesOnly.getJSONArray("books").getJSONObject(0).getString("bookId"))

        assertEquals(listOf(ArchiveExportFormat.JSON, ArchiveExportFormat.MARKDOWN), ArchiveExportFormat.availableFor(ArchiveScope.ALL))
        assertEquals(listOf(ArchiveExportFormat.JSON, ArchiveExportFormat.CSV), ArchiveExportFormat.availableFor(ArchiveScope.TIME))
        assertEquals(
            listOf(ArchiveExportFormat.JSON, ArchiveExportFormat.MARKDOWN, ArchiveExportFormat.TEXT, ArchiveExportFormat.CSV),
            ArchiveExportFormat.availableFor(ArchiveScope.NOTES),
        )
    }

    @Test
    fun themePackageProtocolAllowsOnlyExpectedLegadoEntries() {
        assertNotNull(ThemePackageProtocol.allowedChunkLimit("bookshelf.json", isExport = false, isLegado = true))
        assertNotNull(ThemePackageProtocol.allowedChunkLimit("bookmark.json", isExport = false, isLegado = true))
        assertNotNull(ThemePackageProtocol.allowedChunkLimit("readRecord.json", isExport = false, isLegado = true))
        assertNull(ThemePackageProtocol.allowedChunkLimit("evil.json", isExport = false, isLegado = true))
        assertNull(ThemePackageProtocol.allowedChunkLimit("device-" + "a".repeat(64), isExport = false, isLegado = true))
    }

    @Test
    fun archiveImportAndLocatorModelsParseServerContracts() {
        val preview = ArchiveImportPreview.fromJson(JSONObject("""
            {"previewId":"p1","source":"weread","scope":"all","skipped":1,
             "items":[{"bookKey":"bk1","title":"T","author":"A","status":"new","notes":5,"reviews":1,"durationFacts":2,"selectable":true}],
             "unprocessable":[{"reason":"bad_date","count":1}]}
        """.trimIndent()))
        assertEquals(ReadingImportSource.WEREAD, preview.source)
        assertEquals("p1", preview.previewId)
        assertEquals(1, preview.items.size)
        assertEquals(1, preview.unprocessable.single().count)

        val result = ReadingImportResult.fromJson(JSONObject("""
            {"source":"legado","scope":"all","books":{"new":1,"updated":0},
             "notes":{"new":2,"updated":0,"unchanged":1},"reviews":{"new":0,"updated":0,"unchanged":0},
             "durationFacts":{"new":1,"updated":0,"unchanged":0},"skipped":0,"unprocessable":[],
             "conflicts":[{"key":"c1","kind":"idea","incomingText":"in","localText":"loc","chapter":"Ch1","bookKey":"bk1"}]}
        """.trimIndent()))
        assertEquals(1, result.booksNew)
        assertEquals(1, result.conflicts.size)
        assertEquals("loc", result.conflicts.single().localText)

        val session = WeReadSessionStatus.fromJson(JSONObject("""{"configured":true,"vid":"123","valid":true}"""))
        assertTrue(session.isConnected)

        val report = ArchiveLocatorReport.fromJson(JSONObject("""
            {"targetBookVersionId":"v1","previewVersion":"pv1","items":[
              {"recordId":"r1","text":"abc","state":"located","chapter":"C1","kind":"highlight","color":"yellow","style":"highlight"},
              {"recordId":"r2","text":"def","state":"conflict","sourceChapter":"S1","kind":"idea"}
            ]}
        """.trimIndent()))
        assertEquals("pv1", report.previewVersion)
        assertEquals(ArchiveLocatorMatch.LOCATED, report.items[0].state)
        assertEquals(ArchiveLocatorMatch.CONFLICT, report.items[1].state)
    }
}
