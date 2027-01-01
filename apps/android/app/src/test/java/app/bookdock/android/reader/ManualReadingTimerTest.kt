package app.bookdock.android.reader

import app.bookdock.android.model.ReadingSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class ManualReadingTimerTest {
    @Test
    fun `manual checkpoints restore measured time and explicit pauses never expire`() {
        val content = app.bookdock.android.model.ReadingContent.Device("book", "rev", "epub")
        val timer = ManualReadingTimerState(
            1000L, 500L, bookId = "book", revisionId = "rev",
            startAnchor = ManualTimerAnchor("a", 0.1),
        )
        val end = ManualTimerAnchor("b", 0.4)
        fun roundTrip(state: ManualReadingTimerState): ManualTimerDraft {
            val draft = ManualTimerDraft.capture(content, state, end, 3000L, 2750L, 1)
            return ManualTimerDraft.fromJson(org.json.JSONObject(draft.toJson().toString()))
        }
        val suspended = roundTrip(timer)
        val resumed = requireNotNull(suspended.restore(62999L, 10L))
        assertEquals(2500L, resumed.elapsedMs(260L))
        val resumedRecord = requireNotNull(resumed.finish(260L, end))
        assertEquals(1000L, resumedRecord.startedAt)
        assertEquals(63249L, resumedRecord.endedAt)
        assertEquals(2500L, resumedRecord.fragments.sumOf { it.endedAt - it.startedAt })
        assertNull(suspended.restore(63000L, 11L))
        assertFalse(suspended.shouldSettle(63000L, timer.id))
        assertTrue(suspended.shouldSettle(63000L, "another-session"))
        assertTrue(suspended.shouldSettle(63000L, null))
        val session = requireNotNull(suspended.timer.finish(0L, suspended.end))
        assertEquals(timer.id, session.id)
        assertEquals(2, session.durationSeconds)
        assertEquals("a", session.startCfi)
        assertEquals("b", session.endCfi)
        val paused = roundTrip(timer.togglePause(2750L, 3000L))
        assertFalse(paused.shouldSettle(Long.MAX_VALUE, null))
        assertTrue(requireNotNull(paused.restore(Long.MAX_VALUE, 0L)).isPaused)
        assertEquals(2250L, paused.timer.elapsedMs(90000L))
    }


    @Test
    fun `formatTimerClock formats seconds minutes and hours`() {
        assertEquals("00:00", formatTimerClock(-5))
        assertEquals("00:00", formatTimerClock(0))
        assertEquals("00:59", formatTimerClock(59))
        assertEquals("01:05", formatTimerClock(65))
        assertEquals("59:59", formatTimerClock(3599))
        assertEquals("1:00:00", formatTimerClock(3600))
        assertEquals("1:02:06", formatTimerClock(3726))
    }

    @Test
    fun `pause resume tracks monotonic elapsed seconds without wall clock drift`() {
        val zone = ZoneId.of("UTC")
        var state = ManualReadingTimerState(
            startedAtMs = 1_700_000_000_000L,
            startUptimeMs = 10_000L,
            timeZone = zone,
            bookId = "book-1",
            revisionId = "rev-1",
        )

        assertEquals(30, state.elapsedSeconds(40_000L))

        state = state.togglePause(nowUptimeMs = 40_000L, nowWallMs = 1_700_000_030_000L)
        assertTrue(state.isPaused)
        assertEquals(30, state.accumulatedSeconds)
        assertNull(state.startUptimeMs)
        assertEquals(30, state.elapsedSeconds(999_000L))

        state = state.togglePause(nowUptimeMs = 120_000L, nowWallMs = 1_700_000_500_000L)
        assertFalse(state.isPaused)
        assertEquals(45, state.elapsedSeconds(135_000L))
    }

    @Test
    fun `pause resume preserves sub-second accumulation across cycles`() {
        var state = ManualReadingTimerState(
            startedAtMs = 1_700_000_000_000L,
            startUptimeMs = 10_000L,
            bookId = "book-1",
        )
        // Run 1.8s -> pause -> wait -> run 1.8s -> pause => 3.6s total (displays 3s, not 2s)
        state = state.togglePause(nowUptimeMs = 11_800L, nowWallMs = 1_700_000_001_800L)
        assertEquals(1_800L, state.accumulatedMs)
        assertEquals(1, state.accumulatedSeconds)

        state = state.togglePause(nowUptimeMs = 50_000L, nowWallMs = 1_700_000_040_000L)
        state = state.togglePause(nowUptimeMs = 51_800L, nowWallMs = 1_700_000_041_800L)
        assertEquals(3_600L, state.accumulatedMs)
        assertEquals(3, state.elapsedSeconds(99_000L))
    }

    @Test
    fun `elapsed seconds clamp at 24 hours`() {
        val state = ManualReadingTimerState(
            startedAtMs = 1_700_000_000_000L,
            startUptimeMs = 0L,
            bookId = "book-1",
        )
        assertEquals(ManualReadingTimerState.MAX_DURATION_SECONDS, state.elapsedSeconds(200_000_000L))
    }

    @Test
    fun `finish discards sub-second sessions and enforces ordered progress anchors`() {
        val zone = ZoneId.of("UTC")
        val base = ManualReadingTimerState(
            startedAtMs = 1_700_000_000_000L,
            startUptimeMs = 1_000L,
            timeZone = zone,
            startAnchor = ManualTimerAnchor("cfi-start", 0.2),
            revisionId = "rev-1",
            bookId = "book-1",
        )

        assertNull(base.finish(nowUptimeMs = 1_900L, endAnchor = ManualTimerAnchor("cfi-end", 0.3)))

        val ordered = base.finish(
            nowUptimeMs = 61_000L,
            endAnchor = ManualTimerAnchor("cfi-end", 0.35),
            sessionId = "sess-1",
        )
        assertNotNull(ordered)
        assertEquals("manual", ordered!!.source)
        assertEquals(60, ordered.durationSeconds)
        assertEquals("cfi-start", ordered.startCfi)
        assertEquals("cfi-end", ordered.endCfi)
        assertEquals(0.2, ordered.startFraction)
        assertEquals(0.35, ordered.endFraction)

        val backward = base.finish(
            nowUptimeMs = 61_000L,
            endAnchor = ManualTimerAnchor("cfi-prev", 0.1),
            sessionId = "sess-2",
        )
        assertNotNull(backward)
        assertNull(backward!!.startCfi)
        assertNull(backward.endCfi)
        assertNull(backward.startFraction)
        assertNull(backward.endFraction)

        val afterSync = base.clearStartAnchor().finish(
            nowUptimeMs = 61_000L,
            endAnchor = ManualTimerAnchor("cfi-end", 0.5),
            sessionId = "sess-3",
        )
        assertNotNull(afterSync)
        assertNull(afterSync!!.startCfi)
        assertNull(afterSync.endCfi)
    }

    @Test
    fun `isUnchangedFrom detects edits to timing fields`() {
        val original = ReadingSession(
            id = "sess-1",
            bookId = "book-1",
            source = "manual",
            date = "2026-12-30",
            startedAt = 1_700_000_000_000L,
            endedAt = 1_700_000_045_000L,
            durationSeconds = 45,
            timezone = "Asia/Shanghai",
        )
        assertTrue(ManualReadingTimerState.isUnchangedFrom(original.copy(), original))
        assertFalse(ManualReadingTimerState.isUnchangedFrom(original.copy(durationSeconds = 60), original))
        assertFalse(ManualReadingTimerState.isUnchangedFrom(original.copy(date = "2026-12-29"), original))
        assertFalse(ManualReadingTimerState.isUnchangedFrom(original.copy(timezone = "UTC"), original))
        assertFalse(ManualReadingTimerState.isUnchangedFrom(original.copy(startFraction = 0.25), original))
        assertFalse(ManualReadingTimerState.isUnchangedFrom(original.copy(endFraction = 0.5), original))
    }
}
