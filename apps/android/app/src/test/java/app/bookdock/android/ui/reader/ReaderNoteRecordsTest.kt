package app.bookdock.android.ui.reader

import app.bookdock.android.model.ReaderChapter
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderNoteRecordsTest {
    @Test
    fun unmatchedHrefAndTitleWithTheSameTextRemainSeparate() {
        val title = ReaderMark("title", ReaderMarkType.NOTE, chapter = "Part")
        val href = ReaderMark("href", ReaderMarkType.NOTE, chapterHref = "Part")
        val groups = groupMarksByChapter(listOf(title, href), emptyList(), false, "Unknown")
        assertEquals(listOf("Unknown", "Part"), groups.map { it.title })
        assertEquals(2, groups.map { it.id }.distinct().size)
    }

    @Test
    fun descendingChapterOrderReversesPositionsAndKeepsUnknownGroupsLast() {
        val chapters = listOf(
            ReaderChapter("Part", "part.xhtml#first", 0),
            ReaderChapter("Part", "part.xhtml#second", 0),
        )
        val first = ReaderMark("first", ReaderMarkType.NOTE, "epubcfi(/6/2!/4/2:2)", chapterHref = chapters[0].href)
        val late = ReaderMark("late", ReaderMarkType.HIGHLIGHT, "epubcfi(/6/2!/4/2:10)", chapterHref = chapters[0].href)
        val second = ReaderMark("second", ReaderMarkType.BOOKMARK, "epubcfi(/6/2!/4/8)", chapterHref = chapters[1].href)
        val unknown = ReaderMark("unknown", ReaderMarkType.NOTE)
        val records = listOf(unknown, late, first, second)

        assertEquals(
            listOf(listOf("first", "late"), listOf("second"), listOf("unknown")),
            groupMarksByChapter(records, chapters, false, "Uncategorized").map { group -> group.items.map { it.id } },
        )
        assertEquals(
            listOf(listOf("second"), listOf("late", "first"), listOf("unknown")),
            groupMarksByChapter(records, chapters, true, "Uncategorized").map { group -> group.items.map { it.id } },
        )
    }

    @Test
    fun fileEnvelopeKeepsBookmarkTitleAndExcerptIndependently() {
        val bookmark = ReaderMark("b1", ReaderMarkType.BOOKMARK, cfiRange = "epubcfi(/6/2)", text = "Title", contextText = "Excerpt")
        val payload = notesExportPayload("Book", listOf(bookmark), 100L)
        val entry = payload.getJSONArray("books").getJSONObject(0).getJSONArray("bookmarks").getJSONObject(0)
        assertEquals("notes", payload.getString("scope"))
        assertEquals("Title", entry.getString("title"))
        assertEquals("Excerpt", entry.getString("contextText"))
        assertEquals("epubcfi(/6/2)", entry.getString("cfi"))
    }
}
