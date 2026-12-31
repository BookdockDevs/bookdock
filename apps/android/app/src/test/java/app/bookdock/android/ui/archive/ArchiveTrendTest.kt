package app.bookdock.android.ui.archive

import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.ReadingCompletion
import java.time.ZoneId
import java.time.Instant
import app.bookdock.android.model.archiveWordMetric
import app.bookdock.android.model.ArchiveCardContent
import app.bookdock.android.R
import app.bookdock.android.model.ArchiveDailyPoint
import app.bookdock.android.model.ArchiveStatsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArchiveTrendTest {
    @Test
    fun preferenceRingSelectsClockwiseAndClearsOutsideTheBand() {
        val durations = listOf(10, 20, 10)
        assertEquals(0, preferenceSector(0f, -.8f, durations))
        assertEquals(0, preferenceSector(.6f, -.6f, durations))
        assertEquals(1, preferenceSector(0f, .8f, durations))
        assertEquals(2, preferenceSector(-.6f, -.6f, durations))
        assertNull(preferenceSector(0f, 0f, durations))
        assertNull(preferenceSector(.9f, .9f, durations))
    }

    @Test
    fun timelineKeepsDailyTotalsAndSplitsMidnightWithoutDuplicatingSessions() {
        val start = Instant.parse("2026-03-31T23:59:30Z").toEpochMilli()
        val session = ReadingSession("s", "b", date = "2026-03-31", timezone = "UTC",
            startedAt = start, endedAt = start + 90_000, durationSeconds = 90)
        val daily = listOf(ArchiveDailyPoint("2026-03-31", 120), ArchiveDailyPoint("2026-03-30", 600))
        val finished = ReadingCompletion("c", "b", start + 86_400_000 + 90_000)
        val zone = ZoneId.of("UTC")
        val days = readingTimelineDays(daily, listOf(session), listOf(finished), null, zone)
        assertEquals(listOf("2026-04-02", "2026-04-01", "2026-03-31", "2026-03-30"), days.map { it.date })
        assertEquals(listOf(0, 60, 120, 600), days.map { it.seconds })
        assertEquals(listOf(finished), days.first().completions)
        assertEquals(listOf(session), days.flatMap { it.sessions })
        val filtered = readingTimelineDays(daily, listOf(session), listOf(finished), "2026-04-01", zone).single()
        assertEquals(60, filtered.seconds)
        assertEquals(listOf(session), filtered.sessions)
    }

    @Test
    fun trendUsesTwoIntervalsAndLocalizedTimeLabels() {
        val trend = ArchiveAxis.TREND
        val upper = trend.upperBound(3599f, TrendMetric.TIME)
        val labels = (trend.divisions downTo 0).map { trend.label(upper * it / trend.divisions, TrendMetric.TIME, false) }
        assertEquals(listOf("1小时", "30分", "0"), labels)
        assertEquals("1小时30分", trend.label(5400f, TrendMetric.TIME, false))
        assertEquals("1h 30m", trend.label(5400f, TrendMetric.TIME, true))
        assertEquals(1800f, trend.upperBound(60f, TrendMetric.TIME), 0f)
        assertEquals(28800f, trend.upperBound(21601f, TrendMetric.TIME), 0f)
        assertEquals(4f, trend.upperBound(3f, TrendMetric.FINISHED), 0f)
    }

    @Test
    fun hourlyAndSingleBookChartsKeepThreeIntervals() {
        for (axis in listOf(ArchiveAxis.HOURLY, ArchiveAxis.BOOK)) {
            assertEquals(3, axis.divisions)
            assertEquals(180f, axis.upperBound(30f, TrendMetric.TIME), 0f)
        }
        assertEquals(43200f, ArchiveAxis.HOURLY.upperBound(21601f, TrendMetric.TIME), 0f)
        assertEquals(32400f, ArchiveAxis.BOOK.upperBound(21601f, TrendMetric.TIME), 0f)
    }

    @Test
    fun wordValuesAndUnitsStaySeparateAcrossTheCompactThreshold() {
        assertEquals(ArchiveCardContent("9,999", "字"), archiveWordMetric(9999, false))
        assertEquals(ArchiveCardContent("1", "万字"), archiveWordMetric(10000, false))
        assertEquals(ArchiveCardContent("1.2", "万字"), archiveWordMetric(12300, false))
        assertEquals(ArchiveCardContent("12.3", "k words"), archiveWordMetric(12300, true))
    }

    @Test
    fun zeroMetricsAndMissingWordsDoNotEraseReadingActivity() {
        val day = ArchiveDailyPoint("2026-01-03", durationSeconds = 30)
        val snapshot = ArchiveStatsSnapshot(daily = listOf(day))
        assertEquals(R.string.archive_empty_stats, ArchiveStatsSnapshot().trendEmptyLabel(TrendMetric.TIME))
        assertNull(snapshot.trendEmptyLabel(TrendMetric.DAYS))
        assertEquals(R.string.archive_empty_finished, snapshot.trendEmptyLabel(TrendMetric.FINISHED))
        assertEquals(R.string.archive_words_unavailable, snapshot.trendEmptyLabel(TrendMetric.WORDS))
        val counted = snapshot.copy(daily = listOf(day.copy(totalWordsRead = 0, finishedBookIds = setOf("book"))))
        assertNull(counted.trendEmptyLabel(TrendMetric.WORDS))
        assertNull(counted.trendEmptyLabel(TrendMetric.FINISHED))
    }
}
