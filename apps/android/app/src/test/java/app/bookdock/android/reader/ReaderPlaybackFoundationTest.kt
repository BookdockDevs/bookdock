package app.bookdock.android.reader

import app.bookdock.android.model.MediaOverlayCue
import app.bookdock.android.model.ReaderSpeechPreferences
import app.bookdock.android.model.SleepTimerMode
import app.bookdock.android.model.SpeechEngineType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderPlaybackFoundationTest {
    @Test
    fun `system media labels put chapter as title and author-book as subtitle`() {
        val (title, artist) = formatSystemMediaLabels(
            chapterOrTrack = "第三十七章 风萧萧兮天雨寒",
            bookTitle = "折剑",
            author = "林间有浅水",
            fallbackTitle = "正在朗读",
        )
        assertEquals("第三十七章 风萧萧兮天雨寒", title)
        assertEquals("林间有浅水 - 折剑", artist)
    }

    @Test
    fun `system media labels fall back cleanly when chapter or author is missing`() {
        val (titleNoAuthor, artistNoAuthor) = formatSystemMediaLabels(
            chapterOrTrack = "Chapter 1",
            bookTitle = "Dune",
            author = null,
            fallbackTitle = "Reading",
        )
        assertEquals("Chapter 1", titleNoAuthor)
        assertEquals("Dune", artistNoAuthor)

        val (titleNoChapter, artistNoChapter) = formatSystemMediaLabels(
            chapterOrTrack = "  ",
            bookTitle = "Dune",
            author = "Frank Herbert",
            fallbackTitle = "Reading",
        )
        assertEquals("Dune", titleNoChapter)
        assertEquals("Frank Herbert", artistNoChapter)
    }

    @Test
    fun `media overlay cue lookup matches timestamps and boundaries`() {
        val cues = listOf(
            MediaOverlayCue(index = 0, audioHref = "audio/ch1.mp3", clipBegin = 0.0, clipEnd = 10.0),
            MediaOverlayCue(index = 1, audioHref = "audio/ch1.mp3", clipBegin = 10.0, clipEnd = 25.0),
            MediaOverlayCue(index = 2, audioHref = "audio/ch1.mp3", clipBegin = 25.0, clipEnd = null),
        )
        assertEquals(0, ReaderMediaOverlayController.findCueIndexForTime(cues, 0.0))
        assertEquals(0, ReaderMediaOverlayController.findCueIndexForTime(cues, 9.9))
        assertEquals(1, ReaderMediaOverlayController.findCueIndexForTime(cues, 10.0))
        assertEquals(1, ReaderMediaOverlayController.findCueIndexForTime(cues, 24.5))
        assertEquals(2, ReaderMediaOverlayController.findCueIndexForTime(cues, 30.0))
        assertEquals(cues, ReaderMediaOverlayController.contiguousCues(cues, 1))
        val separated = cues.take(2) + cues.last().copy(clipBegin = 30.0)
        assertEquals(cues.take(2), ReaderMediaOverlayController.contiguousCues(separated, 0))
        assertEquals(separated.takeLast(1), ReaderMediaOverlayController.contiguousCues(separated, 2))
        val differentFile = cues.take(2) + cues.last().copy(audioHref = "audio/ch2.mp3")
        assertEquals(cues.take(2), ReaderMediaOverlayController.contiguousCues(differentFile, 1))
    }

    @Test
    fun `media overlay state parses cues and section navigation flags`() {
        val json = JSONObject()
            .put("available", true)
            .put("sectionIndex", 3)
            .put("label", "Track 3")
            .put("hasPrevSection", true)
            .put("hasNextSection", false)
            .put(
                "cues",
                JSONArray().put(
                    JSONObject()
                        .put("index", 0)
                        .put("audioHref", "OEBPS/audio/ch3.mp3")
                        .put("clipBegin", 1.5)
                        .put("clipEnd", 12.25),
                ),
            )
        val state = requireNotNull(MediaOverlayState.fromJson(json))
        assertTrue(state.available)
        assertEquals(3, state.sectionIndex)
        assertTrue(state.hasPrevSection)
        assertFalse(state.hasNextSection)
        assertEquals(1, state.cues.size)
        assertEquals("OEBPS/audio/ch3.mp3", state.cues[0].audioHref)
        assertEquals(1.5, state.cues[0].clipBegin)
        assertEquals(12.25, state.cues[0].clipEnd)
    }

    @Test
    fun `sleep timer triggers once on chapter boundary and resets`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var expiredCount = 0
        val timer = ReaderSleepTimer(scope = scope, onExpired = { expiredCount++ })
        try {
            assertFalse(timer.onChapterBoundaryReached())
            timer.setEndOfChapter()
            assertEquals(SleepTimerMode.END_OF_CHAPTER, timer.state.value.mode)
            assertTrue(timer.state.value.isActive)

            assertTrue(timer.onChapterBoundaryReached())
            assertEquals(1, expiredCount)
            assertEquals(SleepTimerMode.OFF, timer.state.value.mode)
            assertFalse(timer.state.value.isActive)
            assertFalse(timer.onChapterBoundaryReached())

            timer.setChapters(2)
            assertEquals(2, timer.state.value.remainingChapters)
            assertFalse(timer.onChapterBoundaryReached())
            assertEquals(1, timer.state.value.remainingChapters)
            assertTrue(timer.onChapterBoundaryReached())
            assertEquals(2, expiredCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `clause resume offset backs up to nearest punctuation boundary`() {
        val text = "第一句话，第二句话！第三句话。"
        assertEquals(0, ReaderSpeechController.computeClauseResumeOffset(text, 2))
        assertEquals(5, ReaderSpeechController.computeClauseResumeOffset(text, 7))
        assertEquals(10, ReaderSpeechController.computeClauseResumeOffset(text, 12))
    }

    @Test
    fun `speech preferences preserve system engine package in json round trip`() {
        val prefs = ReaderSpeechPreferences(
            engine = SpeechEngineType.SYSTEM,
            voiceId = "zh-cn-x-abc",
            rate = 1.25,
            systemEnginePackage = "com.google.android.tts",
        )
        val restored = ReaderSpeechPreferences.fromJson(prefs.toJson())
        assertEquals(prefs, restored)
    }
}
