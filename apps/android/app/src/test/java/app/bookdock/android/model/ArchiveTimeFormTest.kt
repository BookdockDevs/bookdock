package app.bookdock.android.model

import app.bookdock.android.data.server.ServerException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ArchiveTimeFormTest {

    @Test
    fun validateAndSerializeTimedRetroactivePayload() {
        val zone = ZoneId.of("Asia/Shanghai")
        val date = LocalDate.of(2026, 12, 30)
        val startedAt = date.atTime(20, 15, 0).atZone(zone).toInstant().toEpochMilli()
        val input = ArchiveTimeInput(
            date = "2026-12-30",
            durationSeconds = 1800,
            startedAt = startedAt,
            timezone = zone.id,
            replaceSessionIds = listOf("s-1"),
            startFraction = 0.25,
            endFraction = 0.5,
            finished = true,
        )

        assertTrue(input.validate())
        val payload = input.toJsonPayload(includeFinished = true)
        assertEquals("2026-12-30", payload.getString("date"))
        assertEquals(1800, payload.getInt("durationSeconds"))
        assertEquals(startedAt, payload.getLong("startedAt"))
        assertEquals(startedAt + 1_800_000L, payload.getLong("endedAt"))
        assertTrue(payload.getBoolean("continuous"))
        assertEquals(0.25, payload.getDouble("startFraction"), 1e-6)
        assertEquals(0.5, payload.getDouble("endFraction"), 1e-6)
        assertTrue(payload.getBoolean("finished"))
        assertEquals("s-1", payload.getJSONArray("replaceSessionIds").getString(0))

        val editPayload = input.toJsonPayload(includeFinished = false)
        assertFalse(editPayload.has("finished"))
        assertFalse(editPayload.has("replaceSessionIds"))
    }

    @Test
    fun validateRejectsMismatchedDateAndInvalidBounds() {
        val zone = ZoneId.of("Asia/Shanghai")
        val startedAt = LocalDate.of(2026, 12, 29).atTime(23, 0, 0).atZone(zone).toInstant().toEpochMilli()
        val mismatch = ArchiveTimeInput(
            date = "2026-12-30",
            durationSeconds = 1800,
            startedAt = startedAt,
            timezone = zone.id,
        )
        assertFalse(mismatch.validate())

        val onlyStart = ArchiveTimeInput(
            date = "2026-12-30",
            durationSeconds = 1800,
            startFraction = 0.2,
            endFraction = null,
        )
        assertFalse(onlyStart.validate())

        val reversed = ArchiveTimeInput(
            date = "2026-12-30",
            durationSeconds = 1800,
            startFraction = 0.6,
            endFraction = 0.4,
        )
        assertFalse(reversed.validate())
    }

    @Test
    fun parseAndFormatProgressPercentRange() {
        assertEquals(ProgressRangeParseResult.Valid(null, null), parseFractionPercentRange("", "  "))
        assertEquals(ProgressRangeParseResult.MissingBound, parseFractionPercentRange("10", ""))
        assertEquals(ProgressRangeParseResult.OutOfRange, parseFractionPercentRange("-1", "20"))
        assertEquals(ProgressRangeParseResult.OutOfRange, parseFractionPercentRange("10", "105"))
        assertEquals(ProgressRangeParseResult.EndBeforeStart, parseFractionPercentRange("50", "30"))

        val valid = parseFractionPercentRange("12.5", "40") as ProgressRangeParseResult.Valid
        assertEquals(0.125, valid.startFraction!!, 1e-6)
        assertEquals(0.4, valid.endFraction!!, 1e-6)

        assertEquals("12.5", formatFractionPercent(0.125))
        assertEquals("40", formatFractionPercent(0.4))
        assertEquals("", formatFractionPercent(null))
    }

    @Test
    fun overlapDetectionRespectsAdjacentIntervals() {
        val a = listOf(ReadingTimeFragment(1_000L, 2_000L))
        val adjacent = listOf(ReadingTimeFragment(2_000L, 3_000L))
        val overlapping = listOf(ReadingTimeFragment(1_500L, 2_500L))

        assertFalse(intervalsOverlap(a, adjacent))
        assertTrue(intervalsOverlap(a, overlapping))
    }

    @Test
    fun extractConflictDetailsFromLocalAndServerErrors() {
        val local = ArchiveTimeConflictException(
            ReadingRecordConflictDetails(listOf("s1", "s2"), false),
        )
        val parsedLocal = extractReadingConflictDetails(local)
        assertNotNull(parsedLocal)
        assertEquals(listOf("s1", "s2"), parsedLocal!!.conflictingSessionIds)
        assertFalse(parsedLocal.hasUnreplaceableConflicts)

        val serverDetails = JSONObject()
            .put("conflictingSessionIds", JSONArray(listOf("s3")))
            .put("hasUnreplaceableConflicts", true)
        val apiErr = ServerException.Api(409, "VALIDATION_ERROR", "conflict", serverDetails)
        val parsedServer = extractReadingConflictDetails(apiErr)
        assertNotNull(parsedServer)
        assertEquals(listOf("s3"), parsedServer!!.conflictingSessionIds)
        assertTrue(parsedServer.hasUnreplaceableConflicts)

        val otherErr = ServerException.Api(400, "VALIDATION_ERROR", "bad input", JSONObject().put("field", "date"))
        assertNull(extractReadingConflictDetails(otherErr))
    }

    @Test
    fun sessionEditabilityMatchesIosRules() {
        assertFalse(ReadingSession(id = "1", bookId = "b", source = "auto", date = "2026-12-30", durationSeconds = 60).isEditable)
        assertFalse(ReadingSession(id = "2", bookId = "b", source = "legacy", date = "2026-12-30", durationSeconds = 60, endedAt = null).isEditable)
        assertTrue(ReadingSession(id = "3", bookId = "b", source = "legacy", date = "2026-12-30", durationSeconds = 60, startedAt = 1000, endedAt = 61000).isEditable)
        assertTrue(ReadingSession(id = "4", bookId = "b", source = "manual", date = "2026-12-30", durationSeconds = 60).isEditable)
        assertTrue(ReadingSession(id = "5", bookId = "b", source = "retroactive", date = "2026-12-30", durationSeconds = 60).isEditable)
    }

    @Test
    fun fingerprintChangesWhenPayloadChanges() {
        val base = ArchiveTimeInput(date = "2026-12-30", durationSeconds = 1800)
        assertEquals(base.submissionFingerprint(), base.copy().submissionFingerprint())
        assertFalse(base.submissionFingerprint() == base.copy(durationSeconds = 3600).submissionFingerprint())
        assertFalse(base.submissionFingerprint() == base.copy(replaceSessionIds = listOf("s1")).submissionFingerprint())
    }
}
