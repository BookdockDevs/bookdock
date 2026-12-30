package app.bookdock.android.model

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewAndToolbarModelsTest {
    @Test
    fun privateReviewWithSourceCanBeSharedFromDiscussion() {
        val json = JSONObject()
            .put("id", "r1")
            .put("author", JSONObject().put("id", "me"))
            .put("own", true)
            .put("visibility", "private")
            .put("source", JSONObject().put("libraryId", "lib").put("libraryBookId", "work"))
            .put("provenance", JSONObject().put("bookVersionId", "v1").put("available", true))
        val composer = InstanceReview.fromJson(json).discussionComposer()
        assertTrue(composer.canPublishShared)
        assertTrue(composer.sourceReadable)
        assertEquals("v1", composer.bookVersionId)
        assertEquals(ReaderVisibility.PRIVATE, composer.defaultVisibility)

        json.remove("source")
        json.remove("provenance")
        val personal = InstanceReview.fromJson(json).discussionComposer()
        assertFalse(personal.canPublishShared)
        assertNull(personal.bookVersionId)
    }

    @Test
    fun deviceReviewJsonRoundTrip() {
        val original = DeviceBookReview(
            ratingHalves = 9,
            title = "Great book",
            body = "**Bold** text",
            bodyFormat = ReviewBodyFormat.MARKDOWN,
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_100_000L,
        )
        val decoded = DeviceBookReview.fromJson(original.toJson())
        assertEquals(original, decoded)
        assertEquals(4.5, decoded!!.rating!!, 0.0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun reviewDraftRejectsEmptyReview() {
        ReviewDraft(rating = null, title = "Only title", body = "   ").validatedFields()
    }

    @Test(expected = IllegalArgumentException::class)
    fun reviewDraftRejectsNonHalfStarRating() {
        ReviewDraft(rating = 3.3, body = "Text").validatedFields()
    }

    @Test
    fun reviewDraftAcceptsHalfStarWithoutBody() {
        val json = ReviewDraft(rating = 4.5, body = null).validatedFields()
        assertEquals(4.5, json.getDouble("rating"), 0.0)
        assertTrue(json.isNull("body"))
    }

    @Test
    fun markdownPlainTextExcerptStripsFormatting() {
        val excerpt = markdownPlainTextExcerpt(
            "## Heading\n\nSome **bold** and [link](https://example.com)\n![](/api/v1/content-files/cfile_123456789012345678901)",
            ReviewBodyFormat.MARKDOWN,
        )
        assertEquals("Heading Some bold and link", excerpt)
    }

    @Test
    fun profilePreferencesFallsBackToLegacyKeys() {
        val obj = JSONObject()
            .put("isPublic", false)
            .put("showStats", false)
            .put("showShowcase", true)
        val prefs = ProfilePreferences.fromJson(obj)
        assertFalse(prefs.isPublic)
        assertFalse(prefs.showPublicStats)
        assertTrue(prefs.showPublicShowcase)
        assertFalse(prefs.showPublicActivity)
    }

    @Test
    fun activityItemParsesKnownAndUnknownKinds() {
        val reviewJson = JSONObject()
            .put("eventId", "e1")
            .put("kind", "review")
            .put("eventType", "review.published")
            .put("occurredAt", 1000L)
            .put("actor", JSONObject().put("id", "u1").put("name", "Alice"))
            .put("target", JSONObject().put("reviewId", "r1"))
            .put("content", JSONObject().put("workTitle", "Dune").put("excerpt", "Classic").put("ratingHalves", 10))
        val parsed = ActivityItem.fromJson(reviewJson)
        val payload = parsed.payload as ActivityItem.Payload.Review
        assertEquals("r1", payload.reviewId)
        assertEquals(5.0, payload.rating!!, 0.0)

        val unknownJson = JSONObject()
            .put("eventId", "e2")
            .put("kind", "future-kind")
            .put("eventType", "future.event")
            .put("occurredAt", 2000L)
            .put("actor", JSONObject().put("name", "System"))
        assertEquals(ActivityItem.Payload.Other, ActivityItem.fromJson(unknownJson).payload)
    }

    @Test
    fun chromePreferencesPreserveUnsupportedActionsAndNormalizeDuplicates() {
        val raw = JSONObject()
            .put("topRightOrder", JSONArray(listOf("timer", "timer", "bookmark")))
            .put("hiddenBottomTabs", JSONArray(listOf("ai", "data")))
            .put("showTimerPill", false)
        val prefs = ReaderChromePreferences.fromJson(raw)
        assertEquals(
            listOf(
                ReaderTopRightAction.TIMER,
                ReaderTopRightAction.BOOKMARK,
                ReaderTopRightAction.SPEECH,
                ReaderTopRightAction.AUTO_READING,
            ),
            prefs.topRightOrder,
        )
        assertTrue(ReaderOptionalBottomTab.AI in prefs.hiddenBottomTabs)
        assertTrue(ReaderOptionalBottomTab.DATA in prefs.hiddenBottomTabs)
        assertFalse(prefs.showTimerPill)

        val roundTrip = ReaderChromePreferences.fromJson(prefs.toJson())
        assertEquals(prefs, roundTrip)
    }

    @Test
    fun selectionPreferencesResetHiddenWhenAllHidden() {
        val raw = JSONObject()
            .put("order", JSONArray(listOf("copy", "highlight")))
            .put("hidden", JSONArray(ReaderSelectionAction.entries.map { it.rawValue }))
        val prefs = ReaderSelectionToolbarPreferences.fromJson(raw)
        assertEquals(ReaderSelectionAction.entries.size, prefs.order.size)
        assertTrue(prefs.hidden.isEmpty())
        assertNotNull(prefs.toJson().optJSONArray("order"))
        assertNull(ReaderSelectionAction.fromRaw("unknown_action"))
    }

    @Test
    fun activityActorRejectsUnavailableNames() {
        assertFalse(ActivityActor(id = "u1", name = "账号不可用").hasNavigableProfile)
        assertFalse(ActivityActor(id = "u1", name = "Deleted user").hasNavigableProfile)
        assertFalse(ActivityActor(id = null, name = "Alice").hasNavigableProfile)
        assertTrue(ActivityActor(id = "u1", name = "Alice").hasNavigableProfile)
    }
}
