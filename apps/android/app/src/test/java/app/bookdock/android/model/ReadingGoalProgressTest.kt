package app.bookdock.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingGoalProgressTest {
    @Test
    fun durationGoal_neverReportsHundredPercentBeforeCompletion() {
        val p = ReadingGoalProgress.duration(currentSeconds = 29 * 60 + 59, targetMinutes = 30)
        assertFalse(p.isCompleted)
        assertTrue(p.hasProgress)
        assertEquals(97, p.percent)
        assertEquals(60, p.remainingDisplaySeconds)
    }

    @Test
    fun durationGoal_handlesCompletionAndOverflow() {
        val exact = ReadingGoalProgress.duration(currentSeconds = 30 * 60, targetMinutes = 30)
        assertTrue(exact.isCompleted)
        assertFalse(exact.isOverflow)
        assertEquals(100, exact.percent)
        assertEquals(0, exact.remainingDisplaySeconds)

        val over = ReadingGoalProgress.duration(currentSeconds = 45 * 60, targetMinutes = 30)
        assertTrue(over.isCompleted)
        assertTrue(over.isOverflow)
        assertEquals(150, over.percent)
        assertEquals(1.0, over.clampedRatio, 0.0001)
    }

    @Test
    fun bookGoal_tracksRemainingAndCompletion() {
        val inProgress = ReadingGoalProgress.books(currentBooks = 3, targetBooks = 12)
        assertFalse(inProgress.isCompleted)
        assertEquals(25, inProgress.percent)
        assertEquals(9, inProgress.remainingCount)

        val done = ReadingGoalProgress.books(currentBooks = 15, targetBooks = 12)
        assertTrue(done.isCompleted)
        assertTrue(done.isOverflow)
        assertEquals(125, done.percent)
        assertEquals(0, done.remainingCount)
    }

    @Test
    fun formatArchiveDuration_matchesIosCanonicalFormat() {
        assertEquals("0分钟", formatArchiveDuration(0))
        assertEquals("< 1分钟", formatArchiveDuration(45))
        assertEquals("2分钟", formatArchiveDuration(120))
        assertEquals("1小时15分", formatArchiveDuration(4500))
        assertEquals("120小时", formatArchiveDuration(120 * 3600))
        assertEquals("0m", formatArchiveDuration(0, english = true))
        assertEquals("< 1m", formatArchiveDuration(45, english = true))
        assertEquals("1h 15m", formatArchiveDuration(4500, english = true))
    }
}
