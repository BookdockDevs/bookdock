package app.bookdock.android.data.device

import app.bookdock.android.model.ReadingSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceReadingWordCountTest {
    private fun session(
        revisionId: String? = "rev1",
        durationSeconds: Int = 60,
        coverage: List<Pair<Double, Double>> = listOf(0.0 to 0.5),
        startFraction: Double? = null,
        endFraction: Double? = null,
    ) = ReadingSession(
        id = "s",
        bookId = "b1",
        date = "2027-01-02",
        startedAt = 0L,
        endedAt = durationSeconds * 1000L,
        durationSeconds = durationSeconds,
        revisionId = revisionId,
        startFraction = startFraction,
        endFraction = endFraction,
        coverage = coverage,
    )

    @Test
    fun `pace scales word count by covered fraction`() {
        // 600 words, half covered in 60s -> 300 words read -> 300 wpm.
        val wpm = DeviceReadingWordCount.wordsPerMinute(listOf(session()), "rev1", 600)
        assertEquals(300.0, wpm!!, 0.001)
    }

    @Test
    fun `multiple sessions accumulate words and seconds`() {
        val sessions = listOf(
            session(durationSeconds = 120, coverage = listOf(0.0 to 0.25)),
            session(durationSeconds = 60, coverage = listOf(0.5 to 1.0)),
        )
        // (150 + 300) words over 180s -> 150 wpm.
        val wpm = DeviceReadingWordCount.wordsPerMinute(sessions, "rev1", 600)
        assertEquals(150.0, wpm!!, 0.001)
    }

    @Test
    fun `sessions from other revisions are ignored`() {
        assertNull(DeviceReadingWordCount.wordsPerMinute(listOf(session(revisionId = "rev2")), "rev1", 600))
    }

    @Test
    fun `fallback start and end fractions replace missing coverage`() {
        val wpm = DeviceReadingWordCount.wordsPerMinute(
            listOf(session(coverage = emptyList(), startFraction = 0.0, endFraction = 0.5)),
            "rev1",
            600,
        )
        assertEquals(300.0, wpm!!, 0.001)
    }

    @Test
    fun `sessions without any range contribute nothing`() {
        assertNull(
            DeviceReadingWordCount.wordsPerMinute(
                listOf(session(coverage = emptyList(), startFraction = null, endFraction = null)),
                "rev1",
                600,
            ),
        )
    }

    @Test
    fun `zero duration and non positive counts yield null`() {
        assertNull(DeviceReadingWordCount.wordsPerMinute(listOf(session(durationSeconds = 0)), "rev1", 600))
        assertNull(DeviceReadingWordCount.wordsPerMinute(listOf(session()), "rev1", 0))
        assertNull(DeviceReadingWordCount.wordsPerMinute(emptyList(), "rev1", 600))
    }

    @Test
    fun `overlapping coverage is summed then capped at full book`() {
        val wpm = DeviceReadingWordCount.wordsPerMinute(
            listOf(session(durationSeconds = 60, coverage = listOf(0.0 to 0.8, 0.2 to 1.0))),
            "rev1",
            600,
        )
        // Covered length 1.6 clamps to 1.0 -> 600 words / 60s -> 600 wpm.
        assertEquals(600.0, wpm!!, 0.001)
    }
}
