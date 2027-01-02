package app.bookdock.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterProgressRangeTest {
    @Test
    fun `buildChapterProgressRanges prefers offsets when valid`() {
        val ranges = buildChapterProgressRanges(
            listOf(
                ChapterProgressSource(id = "v1", title = "第一卷", level = 1, startOffset = 0, endOffset = 0, wordCount = 0),
                ChapterProgressSource(id = "c1", title = "第一章", level = 2, startOffset = 0, endOffset = 250, wordCount = 100),
                ChapterProgressSource(id = "c2", title = "第二章", level = 2, startOffset = 250, endOffset = 1000, wordCount = 900),
            ),
        )!!

        assertEquals(3, ranges.size)
        assertEquals(0, ranges[0].depth)
        assertEquals(1, ranges[1].depth)
        assertEquals(0.0, ranges[0].startPct, 1e-6)
        assertEquals(0.0, ranges[0].endPct, 1e-6)
        assertEquals(0.0, ranges[1].startPct, 1e-6)
        assertEquals(25.0, ranges[1].endPct, 1e-6)
        assertEquals(25.0, ranges[2].startPct, 1e-6)
        assertEquals(100.0, ranges[2].endPct, 1e-6)
    }

    @Test
    fun `buildChapterProgressRanges falls back to word counts and tolerates zero-word headers`() {
        val ranges = buildChapterProgressRanges(
            listOf(
                ChapterProgressSource(id = "cover", title = "封面", level = 1, startOffset = 0, endOffset = 0, wordCount = 0),
                ChapterProgressSource(id = "c1", title = "第一章", level = 1, startOffset = 0, endOffset = 0, wordCount = 200),
                ChapterProgressSource(id = "c2", title = "第二章", level = 1, startOffset = 0, endOffset = 0, wordCount = 600),
            ),
        )!!

        assertEquals(0.0, ranges[0].startPct, 1e-6)
        assertEquals(0.0, ranges[0].endPct, 1e-6)
        assertEquals(0.0, ranges[1].startPct, 1e-6)
        assertEquals(25.0, ranges[1].endPct, 1e-6)
        assertEquals(25.0, ranges[2].startPct, 1e-6)
        assertEquals(100.0, ranges[2].endPct, 1e-6)
    }

    @Test
    fun `buildChapterProgressRanges returns null when unusable`() {
        assertNull(buildChapterProgressRanges(emptyList()))
        assertNull(
            buildChapterProgressRanges(
                listOf(ChapterProgressSource(id = "c1", title = "第一章", startOffset = 0, endOffset = 0, wordCount = 0)),
            ),
        )
    }

    @Test
    fun `chapterIndexAtPercent maps percent to owning chapter`() {
        val ranges = buildChapterProgressRanges(
            listOf(
                ChapterProgressSource(id = "c1", title = "第一章", wordCount = 200),
                ChapterProgressSource(id = "c2", title = "第二章", wordCount = 300),
                ChapterProgressSource(id = "c3", title = "第三章", wordCount = 500),
            ),
        )!!

        assertEquals(0, chapterIndexAtPercent(ranges, 0.0))
        assertEquals(0, chapterIndexAtPercent(ranges, 19.9))
        assertEquals(1, chapterIndexAtPercent(ranges, 20.0))
        assertEquals(2, chapterIndexAtPercent(ranges, 50.0))
        assertEquals(2, chapterIndexAtPercent(ranges, 100.0))
    }

    @Test
    fun `ArchiveTimeInput serializes chapter indices when provided`() {
        val withChapters = ArchiveTimeInput(
            date = "2027-01-03",
            durationSeconds = 1800,
            startFraction = 0.25,
            endFraction = 0.5,
            startChapterIndex = 2,
            endChapterIndex = 2,
        )
        assertTrue(withChapters.validate())
        val payload = withChapters.toJsonPayload()
        assertEquals(2, payload.getInt("startChapterIndex"))
        assertEquals(2, payload.getInt("endChapterIndex"))

        val withoutChapters = withChapters.copy(startChapterIndex = null, endChapterIndex = null)
        val payloadWithout = withoutChapters.toJsonPayload()
        assertFalse(payloadWithout.has("startChapterIndex"))
        assertFalse(payloadWithout.has("endChapterIndex"))
    }
}
