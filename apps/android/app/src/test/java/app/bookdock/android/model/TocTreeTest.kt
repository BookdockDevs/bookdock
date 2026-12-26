package app.bookdock.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TocTreeTest {
    private val sampleChapters = listOf(
        ReaderChapter("Part I", "part1.xhtml", 0),
        ReaderChapter("Chapter 1", "ch1.xhtml#s1", 1),
        ReaderChapter("Chapter 1", "ch1.xhtml#s2", 1), // duplicate title, distinct fragment href
        ReaderChapter("Section 1.1", "ch1.xhtml#s2a", 2),
        ReaderChapter("Part II", "part2.xhtml", 0),
        ReaderChapter("Chapter 2", "ch2.xhtml", 1),
    )

    @Test
    fun `computes parent indices and descendant counts accurately`() {
        val metrics = TocTree.computeMetrics(sampleChapters)
        assertEquals(setOf(0, 2, 4), metrics.parentIndices)
        assertEquals(3, metrics.descendantCounts[0])
        assertEquals(1, metrics.descendantCounts[2])
        assertEquals(1, metrics.descendantCounts[4])
    }

    @Test
    fun `matches current chapter by href before unique title fallback`() {
        // Exact href distinguishes duplicate titles & fragments
        assertEquals(2, TocTree.findCurrentChapterIndex(sampleChapters, "ch1.xhtml#s2", "Chapter 1"))
        // Ambiguous title without matching href returns null
        assertNull(TocTree.findCurrentChapterIndex(sampleChapters, null, "Chapter 1"))
        // Unique title fallback succeeds
        assertEquals(5, TocTree.findCurrentChapterIndex(sampleChapters, null, "Chapter 2"))
    }

    @Test
    fun `initial collapse hides other branches while revealing current chapter ancestors`() {
        val metrics = TocTree.computeMetrics(sampleChapters)
        val collapsed = TocTree.initialCollapsedSet(sampleChapters, metrics, currentIndex = 3)
        // Ancestors of index 3 (Section 1.1) are 2 (Chapter 1) and 0 (Part I); Part II (4) stays collapsed
        assertEquals(setOf(4), collapsed)

        val visible = TocTree.visibleRows(sampleChapters, metrics, collapsed, reversedOrder = false)
        assertEquals(listOf(0, 1, 2, 3, 4), visible.map { it.index })
    }

    @Test
    fun `reverse order preserves parent above children hierarchy`() {
        val metrics = TocTree.computeMetrics(sampleChapters)
        val visible = TocTree.visibleRows(sampleChapters, metrics, emptySet(), reversedOrder = true)
        // Top-level groups reversed: Part II -> [Chapter 2], then Part I -> [Chapter 1 (#s2) -> Section 1.1, Chapter 1 (#s1)]
        assertEquals(listOf(4, 5, 0, 2, 3, 1), visible.map { it.index })
    }
}
