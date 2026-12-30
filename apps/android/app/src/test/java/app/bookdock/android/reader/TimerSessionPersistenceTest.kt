package app.bookdock.android.reader

import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.ReadingTimeFragment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimerSessionPersistenceTest {
    @Test
    fun storedDraftRoundTripPreservesScopeAndSessionDetails() {
        val session = ReadingSession(
            id = "sess-1",
            bookId = "book-1",
            source = "auto",
            date = "2026-12-30",
            startedAt = 1_000_000L,
            endedAt = 1_090_000L,
            durationSeconds = 90,
            timezone = "Asia/Shanghai",
            revisionId = "rev-1",
            startCfi = "epubcfi(/6/2)",
            endCfi = "epubcfi(/6/8)",
            startFraction = 0.2,
            endFraction = 0.4,
            fragments = listOf(ReadingTimeFragment(1_000_000L, 1_045_000L), ReadingTimeFragment(1_045_000L, 1_090_000L)),
            coverage = listOf(0.2 to 0.4),
            createdAtMs = 1_000_000L,
        )
        val draft = AutomaticReadingDraft(revisionId = "rev-1", expiresAt = 1_390_000L, session = session)
        val raw = encodeStoredTimerDrafts(
            listOf(
                StoredTimerDraft(
                    key = "reader.server.scopeA.book-1",
                    isDevice = false,
                    expectedUserId = "user-A",
                    expiresAt = 1_390_000L,
                    draft = draft,
                ),
            ),
        )

        val decoded = decodeStoredTimerDrafts(raw)
        val entry = decoded.values.single()
        assertEquals("user-A", entry.expectedUserId)
        assertEquals("scopeA", entry.scopeKey)
        assertEquals(false, entry.isDevice)
        assertEquals(1_390_000L, entry.expiresAt)
        assertEquals(session, entry.draft.session)
        assertEquals(session.durationSeconds, entry.draft.settled?.durationSeconds)
    }

    @Test
    fun shortDraftKeepsNullSettledButRoundTripsSession() {
        val session = ReadingSession(id = "s2", bookId = "b2", source = "auto", date = "2026-12-30", durationSeconds = 30)
        val raw = encodeStoredTimerDrafts(
            listOf(
                StoredTimerDraft("device.b2", isDevice = true, expectedUserId = null, expiresAt = 500_000L, draft = AutomaticReadingDraft("rev", 500_000L, session)),
            ),
        )
        val decoded = decodeStoredTimerDrafts(raw).values.single()
        assertNull(decoded.draft.settled)
        assertEquals(30, decoded.draft.session.durationSeconds)
    }

    @Test
    fun pendingUploadsDedupeByRequestIdAndRespectOwnerUserId() {
        val a = app.bookdock.android.model.ServerAccount("https://a.example", "user-A")
        val b = a.copy(userId = "user-B")
        val clone = a.copy(instanceUrl = "https://clone.example")
        val session = ReadingSession(id = "dup", bookId = "b1", date = "2026-12-30", durationSeconds = 120)
        val items = listOf(a, b, clone).map { PendingServerReadingSession(it.userId, session, it.scopeKey) }
        val legacy = PendingServerReadingSession(a.userId, session)
        val decoded = decodePendingServerSessions(encodePendingServerSessions(items + items.first() + legacy))
        assertEquals(4, decoded.size)
        assertEquals(items[0], decoded.single { it.belongsTo(a) })
        assertEquals(items[1], decoded.single { it.belongsTo(b) })
        assertEquals(items[2], decoded.single { it.belongsTo(clone) })
    }

    @Test
    fun settlingOldSessionPreservesNewCheckpointForSameBook() {
        fun entry(id: String, expires: Long): StoredTimerDraft {
            val session = ReadingSession(id = id, bookId = "b", date = "2026-12-29", durationSeconds = 120)
            return StoredTimerDraft("reader.device.b", true, null, expires, AutomaticReadingDraft("rev", expires, session))
        }
        val old = entry("old", 100)
        val fresh = entry("new", 200)
        val drafts = decodeStoredTimerDrafts(encodeStoredTimerDrafts(listOf(old, fresh)))
        assertEquals(2, drafts.size)
        assertEquals(old, drafts.remove(old.storageKey))
        assertEquals(fresh, drafts.values.single())
        assertEquals(emptyMap<String, StoredTimerDraft>(), decodeStoredTimerDrafts("broken"))
        val incomplete = fresh.toJson().apply { remove("session") }
        val mixed = org.json.JSONArray().put(incomplete).put(fresh.toJson()).toString()
        assertEquals(fresh, decodeStoredTimerDrafts(mixed).values.single())
    }
}
