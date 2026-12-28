package app.bookdock.android.ui.reader

import app.bookdock.android.data.server.ReaderIdea
import app.bookdock.android.model.ReaderContentImage
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReaderVisibility
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReaderIdeaTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun onlyDraftFilesAreRemovedOnCancellationAndFailedWritesStayEditable() = runBlocking {
        val store = IdeaImages(folder.root) { null }
        fun stage(): ReaderContentImage {
            val image = ReaderContentImage(UUID.randomUUID().toString(), "a", "image/jpeg", 1)
            store.file(image).writeText("a")
            return image
        }
        val original = stage()
        val added = stage()
        val draft = ImageDraft(store, listOf(original))
        draft.remove(original)
        draft.add(added)
        assertTrue(runCatching { draft.persist { error("disk full") } }.isFailure)
        assertEquals(listOf(added), draft.images)
        assertTrue(store.file(added).exists())
        draft.dispose()
        assertFalse(store.file(added).exists())
        assertTrue(store.file(original).exists())
        val saved = stage()
        val next = ImageDraft(store, emptyList())
        next.add(saved)
        next.persist { next.dispose() }
        assertTrue(store.file(saved).exists())
        val mark = ReaderMark("id", ReaderMarkType.NOTE, images = next.images)
        assertEquals(next.images, ReaderMark.fromJson(JSONObject(mark.toJson().toString()))!!.images)
    }

    @Test
    fun readerMarksRequireSharedVisibilityMatchingRevisionAndLocation() {
        val mark = ReaderMark("idea", ReaderMarkType.NOTE, "epubcfi(/6/2)", revisionId = "r", visibility = ReaderVisibility.SHARED)
        val json = JSONObject().put("annotation", mark.toJson()).put("own", false).put("canDelete", true)
            .put("author", JSONObject().put("id", "writer").put("name", "Author")).put("liked", false)
            .put("likeCount", 1).put("commentCount", 2).put("locationAvailable", true)
        val idea = ReaderIdea.parse(json, "manager")
        assertTrue(idea.visibleAt("r"))
        assertFalse(idea.visibleAt("other"))
        assertFalse(idea.copy(located = false).visibleAt("r"))
        assertFalse(idea.copy(own = true).visibleAt("r"))
        assertTrue(runCatching { ReaderIdea.parse(json, "writer") }.isFailure)
        json.put("annotation", mark.copy(visibility = ReaderVisibility.PRIVATE).toJson())
        assertTrue(runCatching { ReaderIdea.parse(json, "manager") }.isFailure)
        assertTrue(ReaderIdea.parse(json.put("own", true), "writer").own)
    }

    @Test
    fun commentRightsFollowServerAndDeletedRowsHaveNoActions() {
        val comment = JSONObject().put("own", false).put("canDelete", false)
        assertEquals(CommentAccess(true, false, false), commentAccess(comment))
        assertEquals(CommentAccess(true, false, true), commentAccess(comment.put("canDelete", true)))
        assertEquals(CommentAccess(true, true, true), commentAccess(comment.put("own", true)))
        assertEquals(CommentAccess(false, false, false), commentAccess(comment.put("deletedAt", 1)))
    }

    @Test
    fun popoverKeepsRelativeUnitsWhileDiscussionSwitchesToDatesAtThirtyDays() {
        val now = Instant.parse("2026-12-27T09:00:00Z").toEpochMilli()
        fun elapsed(seconds: Long, discussion: Boolean = false) =
            ideaTime(now - seconds * 1000, now, ZoneOffset.UTC, discussion)
        assertEquals(IdeaTime(0, IdeaTimeUnit.NOW), elapsed(59))
        assertEquals(IdeaTime(1, IdeaTimeUnit.MINUTES), elapsed(60))
        assertEquals(IdeaTime(1, IdeaTimeUnit.HOURS), elapsed(3600))
        assertEquals(IdeaTime(1, IdeaTimeUnit.DAYS), elapsed(86400))
        assertEquals(IdeaTime(2, IdeaTimeUnit.WEEKS), elapsed(14 * 86400))
        assertEquals(IdeaTime(1, IdeaTimeUnit.MONTHS), elapsed(30 * 86400))
        assertEquals(IdeaTime(1, IdeaTimeUnit.YEARS), elapsed(365 * 86400))
        assertEquals(IdeaTime(29, IdeaTimeUnit.DAYS), elapsed(29 * 86400, true))
        assertEquals(IdeaTimeUnit.DATE, elapsed(30 * 86400, true).unit)
    }

    @Test
    fun shareLimitsRespectUnicodeCodePoints() {
        val body = "书".repeat(599) + "📖"
        assertEquals(body, cardText(body, 600))
        assertEquals(body + "……", cardText(body + "！", 600))
        assertEquals("书".repeat(200) + "……", cardText(body, 200))
    }
}
