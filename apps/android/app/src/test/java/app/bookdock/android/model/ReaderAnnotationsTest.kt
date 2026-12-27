package app.bookdock.android.model

import app.bookdock.android.data.device.AnnotationMutations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderAnnotationsTest {

    @Test
    fun bookmarkTextDropsGeneratedLabelsWhenContextPresent() {
        val defaultLabel = BookmarkText.resolve(text = "书签", contextText = "窗外的灯熄了。", chapter = "第一章")
        assertNull(defaultLabel.title)
        assertEquals("窗外的灯熄了。", defaultLabel.excerpt)

        val chapterLabel = BookmarkText.resolve(text = "第一章", contextText = "窗外的灯熄了。", chapter = "第一章")
        assertNull(chapterLabel.title)

        val prefixLabel = BookmarkText.resolve(text = "窗外的灯", contextText = "窗外的灯熄了。", chapter = "第一章")
        assertNull(prefixLabel.title)

        val customLabel = BookmarkText.resolve(text = "重要伏笔", contextText = "窗外的灯熄了。", chapter = "第一章")
        assertEquals("重要伏笔", customLabel.title)
        assertEquals("重要伏笔\n\n窗外的灯熄了。", customLabel.copyText)
    }

    @Test
    fun navigationRespectsLocationAvailabilityAndRevision() {
        val mark = ReaderMark(
            id = "m1",
            type = ReaderMarkType.HIGHLIGHT,
            cfiRange = "epubcfi(/6/4!/4/2)",
            revisionId = "rev-1",
            locationAvailable = true,
        )
        assertEquals("epubcfi(/6/4!/4/2)", mark.navigation("rev-1"))
        assertNull(mark.navigation("rev-2"))
        assertNull(mark.copy(locationAvailable = false).navigation("rev-1"))
        assertNull(mark.copy(cfiRange = "search-hit:0:1:2", cfiAnchor = null).navigation("rev-1"))
    }

    @Test
    fun highlightMemoryRemembersPerStyleColorAndRoundTripsJson() {
        val initial = ReaderHighlightMemory()
        val updated = initial
            .remember(ReaderHighlightStyle.HIGHLIGHT, ReaderHighlightColor.GREEN)
            .remember(ReaderHighlightStyle.SQUIGGLY, ReaderHighlightColor.BLUE)

        val decoded = ReaderHighlightMemory.fromJson(updated.toJson().toString())
        assertEquals(ReaderHighlightStyle.SQUIGGLY, decoded.style)
        assertEquals(ReaderHighlightColor.GREEN, decoded.colorFor(ReaderHighlightStyle.HIGHLIGHT))
        assertEquals(ReaderHighlightColor.BLUE, decoded.colorFor(ReaderHighlightStyle.SQUIGGLY))
        assertEquals(ReaderHighlightColor.YELLOW, decoded.colorFor(ReaderHighlightStyle.UNDERLINE))
    }

    @Test
    fun putMarkDeduplicatesSameRangeForHighlightButAllowsMultipleNotes() {
        val h1 = ReaderMark(id = "h1", type = ReaderMarkType.HIGHLIGHT, cfiRange = "epubcfi(/6/4!/4/2)", revisionId = "r1")
        val h2 = ReaderMark(id = "h2", type = ReaderMarkType.HIGHLIGHT, cfiRange = "epubcfi(/6/4!/4/2)", revisionId = "r1", color = "blue")
        val highlights = AnnotationMutations.putMark(AnnotationMutations.putMark(emptyList(), h1, 100L), h2, 200L)
        assertEquals(1, highlights.size)
        assertEquals("h2", highlights.first().id)

        val n1 = ReaderMark(id = "n1", type = ReaderMarkType.NOTE, cfiRange = "epubcfi(/6/4!/4/2)", note = "first", revisionId = "r1")
        val n2 = ReaderMark(id = "n2", type = ReaderMarkType.NOTE, cfiRange = "epubcfi(/6/4!/4/2)", note = "second", revisionId = "r1")
        val notes = AnnotationMutations.putMark(AnnotationMutations.putMark(emptyList(), n1, 100L), n2, 200L)
        assertEquals(2, notes.size)
        assertTrue(AnnotationMutations.hasConflict(highlights, h1))
        assertFalse(AnnotationMutations.hasConflict(notes, n2.copy(id = "n3")))
    }
}
