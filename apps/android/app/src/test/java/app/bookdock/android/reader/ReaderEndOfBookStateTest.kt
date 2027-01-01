package app.bookdock.android.reader

import app.bookdock.android.model.DeviceBookReview
import app.bookdock.android.model.InstanceReview
import app.bookdock.android.model.InstanceReviewContext
import app.bookdock.android.model.InteractionAuthor
import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.ReviewComposer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderEndOfBookStateTest {
    private val chineseStrings = ReaderEndOfBookStrings(
        endTitle = "全书完",
        finishedTitle = "已读完",
        achievementLabel = "阅读成就",
        rankPrefix = "读完的第",
        rankTextFormat = "%1\$d 本",
        durationLabel = "累计时长",
        daysLabel = "阅读天数",
        notesLabel = "想法笔记",
        hoursUnit = "小时",
        minutesUnit = "分钟",
        daysUnit = "天",
        notesUnit = "条",
        finishLabel = "标记为已读完",
        busyLabel = "正在标记…",
        closeLabel = "返回书库",
        writeReviewLabel = "写书评",
        myReviewLabel = "我的书评",
        startedDateFormat = "%1\$s 开始阅读",
        dateFormat = "%1\$d月%2\$d日",
    )

    private val englishStrings = chineseStrings.copy(
        endTitle = "End of Book",
        finishedTitle = "Finished",
        achievementLabel = "Reading Achievement",
        rankPrefix = "Book #",
        rankTextFormat = "%1\$d",
        durationLabel = "Total Time",
        daysLabel = "Reading Days",
        notesLabel = "Notes & Ideas",
        hoursUnit = "h",
        minutesUnit = "m",
        daysUnit = "d",
        notesUnit = "notes",
        finishLabel = "Mark as Finished",
        busyLabel = "Marking…",
        closeLabel = "Back to Library",
        writeReviewLabel = "Write Review",
        myReviewLabel = "My Review",
        startedDateFormat = "Started %1\$s",
        dateFormat = "%1\$d/%2\$d",
    )

    @Test
    fun `sub-minute reading rounds up to one minute and hours keep raw minutes`() {
        assertEquals(0 to 0, ReaderEndOfBookState.splitDuration(0))
        assertEquals(0 to 1, ReaderEndOfBookState.splitDuration(1))
        assertEquals(0 to 1, ReaderEndOfBookState.splitDuration(30))
        assertEquals(0 to 59, ReaderEndOfBookState.splitDuration(3_599))
        assertEquals(1 to 0, ReaderEndOfBookState.splitDuration(3_600))
        assertEquals(1 to 1, ReaderEndOfBookState.splitDuration(3_660))
    }

    @Test
    fun `device completion stats bucket by day and require 60 seconds for a reading day`() {
        val sessions = listOf(
            ReadingSession(id = "1", bookId = "b", date = "2026-01-02", durationSeconds = 30, timezone = "UTC"),
            ReadingSession(id = "2", bookId = "b", date = "2026-01-02", durationSeconds = 40, timezone = "UTC"),
            ReadingSession(id = "3", bookId = "b", date = "2026-01-04", durationSeconds = 90, timezone = "UTC"),
        )
        val stats = ReaderEndOfBookState.deviceCompletionStats(sessions)
        assertEquals(160, stats.totalSeconds)
        assertEquals(2, stats.readingDays)
        assertEquals("2026-01-02", stats.earliestDate)
    }

    @Test
    fun `remote pending stats show placeholder rather than zero`() {
        val state = ReaderEndOfBookState.from(
            ReaderEndOfBookSnapshot(title = "Book", isRemote = true),
            chineseStrings,
        )
        assertTrue(state.statsPending)
        assertNull(state.startedText)
        assertEquals(0, state.durationHours)
        assertEquals(0, state.durationMinutes)
        assertEquals("全书完", state.endTitle)
        assertFalse(state.finished)
        assertEquals("标记为已读完", state.finishLabel)
    }

    @Test
    fun `finished rank uses all-time count and locale text`() {
        val finished = ReaderEndOfBookState.from(
            ReaderEndOfBookSnapshot(
                title = "Book",
                isRemote = false,
                context = ReaderEndOfBookContext(
                    readStatus = "finished",
                    durationSeconds = 3_660,
                    readingDays = 3,
                    earliestDate = "2026-01-02",
                    statsLoaded = true,
                    finishedBooksCount = 4,
                ),
            ),
            chineseStrings,
        )
        assertFalse(finished.statsPending)
        assertTrue(finished.finished)
        assertEquals("读完的第", finished.finishedRankPrefix)
        assertEquals("4 本", finished.finishedRankText)
        assertEquals(1, finished.durationHours)
        assertEquals(1, finished.durationMinutes)
        assertEquals("1月2日 开始阅读", finished.startedText)

        val unfinished = ReaderEndOfBookState.from(
            ReaderEndOfBookSnapshot(
                title = "Book",
                isRemote = false,
                context = ReaderEndOfBookContext(finishedBooksCount = 4, statsLoaded = true),
            ),
            englishStrings,
        )
        assertEquals("Book #5", unfinished.finishedRankPrefix + unfinished.finishedRankText)
    }

    @Test
    fun `repeat finishes deduplicate only within the local calendar day`() {
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val beforeMidnight = java.time.Instant.parse("2026-12-31T15:59:59Z").toEpochMilli()
        val completion = app.bookdock.android.model.ReadingCompletion("id", "book", beforeMidnight)
        assertTrue(completion.isSameDay(beforeMidnight - 60_000, zone))
        assertFalse(completion.isSameDay(beforeMidnight + 1_000, zone))
    }

    @Test
    fun `review summary follows remote composer and device review ownership`() {
        val own = InstanceReview(
            id = "r1",
            rating = 4.5,
            title = " Great read ",
            author = InteractionAuthor(id = "u1", name = "Me"),
            own = true,
            canDelete = true,
            likeCount = 0,
            liked = false,
            commentCount = 0,
            createdAt = 0L,
            updatedAt = 0L,
        )
        val snapshot = ReaderEndOfBookSnapshot(
            title = "Book",
            isRemote = true,
            context = ReaderEndOfBookContext(
                readStatus = "finished",
                statsLoaded = true,
                serverReviewContext = InstanceReviewContext(
                    composer = ReviewComposer(bookVersionId = "v1", eligible = true),
                    own = own,
                ),
            ),
        )
        assertFalse(ReaderEndOfBookState.from(snapshot, chineseStrings).canReview)
        val remote = ReaderEndOfBookState.from(snapshot.copy(serverAvailable = true), chineseStrings)
        assertTrue(remote.canReview)
        assertEquals("我的书评", remote.reviewLabel)
        assertEquals(4.5, remote.reviewRating ?: 0.0, 0.0001)
        assertEquals("Great read", remote.reviewTitle)

        val device = ReaderEndOfBookState.from(
            ReaderEndOfBookSnapshot(
                title = "Book",
                isRemote = false,
                context = ReaderEndOfBookContext(
                    readStatus = "finished",
                    statsLoaded = true,
                    deviceReview = DeviceBookReview(ratingHalves = 7, title = "Nice", createdAt = 0L, updatedAt = 0L),
                ),
            ),
            englishStrings,
        )
        assertTrue(device.canReview)
        assertEquals("My Review", device.reviewLabel)
        assertEquals(3.5, device.reviewRating ?: 0.0, 0.0001)
        assertEquals("Nice", device.reviewTitle)

        val noVersion = ReaderEndOfBookState.from(
            ReaderEndOfBookSnapshot(
                title = "Book",
                isRemote = true,
                serverAvailable = true,
                context = ReaderEndOfBookContext(serverReviewContext = InstanceReviewContext(composer = ReviewComposer())),
            ),
            englishStrings,
        )
        assertFalse(noVersion.canReview)
        assertEquals("Write Review", noVersion.reviewLabel)
    }

    @Test
    fun `json carries all shared card fields and null placeholders`() {
        val json = ReaderEndOfBookState.from(
            ReaderEndOfBookSnapshot(
                title = "Book",
                isRemote = true,
                context = ReaderEndOfBookContext(readStatus = "finished", statsLoaded = true),
                annotationCount = 3,
                busy = true,
            ),
            englishStrings,
        ).toJson()
        assertEquals("End of Book", json.getString("endTitle"))
        assertEquals("Finished", json.getString("finishedTitle"))
        assertTrue(json.getBoolean("finished"))
        assertTrue(json.getBoolean("busy"))
        assertEquals("Mark as Finished", json.getString("finishLabel"))
        assertEquals("Marking…", json.getString("busyLabel"))
        assertEquals("Book #1", json.getString("finishedRankPrefix") + json.getString("finishedRankText"))
        assertEquals(3, json.getInt("annotationCount"))
        assertTrue(json.isNull("startedText"))
        assertTrue(json.isNull("reviewRating"))
        assertTrue(json.isNull("reviewTitle"))
        assertFalse(json.getBoolean("statsPending"))
    }

    @Test
    fun `date formatting falls back to raw string`() {
        assertEquals(
            "Started 1/2",
            ReaderEndOfBookState.formatStartedDate("2026-01-02", englishStrings),
        )
        assertEquals(
            "Started 2026-01",
            ReaderEndOfBookState.formatStartedDate("2026-01", englishStrings),
        )
        assertNull(ReaderEndOfBookState.formatStartedDate(null, chineseStrings))
    }
}
