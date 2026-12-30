package app.bookdock.android.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class AutomaticReadingTimerTest {
    private val zone = ZoneId.of("UTC")

    @Test
    fun shortSessionBelowSixtySecondsDoesNotSettle() {
        val timer = AutomaticReadingTimer()
        timer.observe("b1", "cfi-1", 0.1, AutomaticReadingTimer.Activity.INITIAL, "r1", 1_000L, 10.0, zone)
        timer.observe("b1", "cfi-2", 0.15, AutomaticReadingTimer.Activity.CONTINUOUS, "r1", 40_000L, 49.0, zone)
        timer.pause(49.0)
        assertNull(timer.reset())
    }

    @Test
    fun sessionOverSixtySecondsSettlesAndMergesContinuousCoverage() {
        val timer = AutomaticReadingTimer()
        timer.observe("b1", "cfi-1", 0.1, AutomaticReadingTimer.Activity.INITIAL, "r1", 1_000L, 10.0, zone)
        timer.observe("b1", "cfi-2", 0.2, AutomaticReadingTimer.Activity.CONTINUOUS, "r1", 31_000L, 40.0, zone)
        timer.observe("b1", "cfi-3", 0.35, AutomaticReadingTimer.Activity.CONTINUOUS, "r1", 81_000L, 90.0, zone)
        timer.pause(90.0)
        val settled = timer.reset()
        assertNotNull(settled)
        assertEquals(80, settled!!.durationSeconds)
        assertEquals(listOf(0.1 to 0.35), settled.coverage)
    }

    @Test
    fun idleTimeoutCapsElapsedTimeAtTwoMinutes() {
        val timer = AutomaticReadingTimer()
        timer.observe("b1", "cfi-1", 0.1, AutomaticReadingTimer.Activity.INITIAL, "r1", 1_000L, 0.0, zone)
        assertTrue(timer.pauseIfIdle(150.0))
        assertFalse(timer.isRunning)
        val settled = timer.reset()
        assertNotNull(settled)
        assertEquals(120, settled!!.durationSeconds)
    }

    @Test
    fun passiveAndSyncEventsDoNotStartTimer() {
        val timer = AutomaticReadingTimer()
        timer.observe("b1", "cfi-1", 0.2, AutomaticReadingTimer.Activity.PASSIVE, "r1", 1_000L, 0.0, zone)
        timer.observe("b1", "cfi-2", 0.3, AutomaticReadingTimer.Activity.SYNC, "r1", 2_000L, 1.0, zone)
        assertFalse(timer.isRunning)
        assertNull(timer.draft)
    }

    @Test
    fun idlePausedDraftResumesWithinGraceWithSameSessionId() {
        val timer = AutomaticReadingTimer()
        timer.observe("b1", "cfi-1", 0.1, AutomaticReadingTimer.Activity.INITIAL, "r1", 1_000L, 0.0, zone)
        timer.observe("b1", "cfi-2", 0.12, AutomaticReadingTimer.Activity.CONTINUOUS, "r1", 40_000L, 39.0, zone)
        assertTrue(timer.pauseIfIdle(160.0)) // idle for 120s -> pauses, draft kept

        // 2 minutes later (within 300s grace), user turns page again
        timer.observe("b1", "cfi-3", 0.13, AutomaticReadingTimer.Activity.CONTINUOUS, "r1", 280_000L, 279.0, zone)
        timer.observe("b1", "cfi-4", 0.2, AutomaticReadingTimer.Activity.CONTINUOUS, "r1", 400_000L, 399.0, zone)
        val originalId = timer.draft!!.session.id
        timer.pause(399.0)
        val settled = timer.reset()
        assertNotNull(settled)
        assertEquals(originalId, settled!!.id)
        assertTrue(settled.durationSeconds >= 120)
    }

    @Test
    fun observeDoesNotOverwriteExpiredUnsavedDraft() {
        val timer = AutomaticReadingTimer()
        timer.observe("b1", "cfi-1", 0.1, AutomaticReadingTimer.Activity.INITIAL, "r1", 1_000L, 0.0, zone)
        timer.observe("b1", "cfi-2", 0.2, AutomaticReadingTimer.Activity.CONTINUOUS, "r1", 80_000L, 79.0, zone)
        timer.pause(79.0)
        val originalDraft = timer.draft!!
        val pastExpiry = originalDraft.expiresAt + 10_000L

        timer.observe("b1", "cfi-3", 0.3, AutomaticReadingTimer.Activity.CONTINUOUS, "r1", pastExpiry, 500.0, zone)
        assertEquals(originalDraft.session.id, timer.draft!!.session.id)
        assertTrue(timer.draft!!.session.durationSeconds >= 79)
    }

    @Test
    fun loadDraftSwapsInParkedDraftWithoutRunning() {
        val timer = AutomaticReadingTimer()
        timer.observe("b1", "cfi-1", 0.1, AutomaticReadingTimer.Activity.INITIAL, "r1", 1_000L, 0.0, zone)
        timer.observe("b1", "cfi-2", 0.2, AutomaticReadingTimer.Activity.CONTINUOUS, "r1", 30_000L, 29.0, zone)
        timer.pause(29.0)
        val draft = timer.draft!!

        timer.loadDraft(draft)
        assertFalse(timer.isRunning)
        assertEquals(draft.session.id, timer.draft!!.session.id)
    }
}
