package app.bookdock.android.data.server

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderRequestSchedulerTest {
    private data class Entry(val path: String) : ReaderRequestScheduler.Key<String>

    @Test
    fun `one reader leaving preserves the shared fetch until the last consumer leaves`() = runTest {
        val scheduler = ReaderRequestScheduler(StandardTestDispatcher(testScheduler))
        val response = CompletableDeferred<String>()
        var starts = 0
        var stopped = false
        suspend fun read() = scheduler.read(Entry("chapter"), ReaderRequestScheduler.Priority.FOREGROUND) {
            starts++
            try {
                response.await()
            } finally {
                stopped = true
            }
        }

        val first = async { read() }
        val second = async { read() }
        runCurrent()
        assertEquals(1, starts)
        first.cancelAndJoin()
        assertFalse(stopped)

        second.cancelAndJoin()
        runCurrent()
        assertTrue(stopped)

        response.complete("chapter bytes")
        assertEquals("chapter bytes", read())
        assertEquals(2, starts)
    }

    @Test
    fun `foreground joining a running prefetch pauses the next background start`() = runTest {
        val scheduler = ReaderRequestScheduler(StandardTestDispatcher(testScheduler))
        val finishChapter = CompletableDeferred<String>()
        val prefetch = async {
            scheduler.read(Entry("chapter"), ReaderRequestScheduler.Priority.BACKGROUND) { finishChapter.await() }
        }
        runCurrent()
        val chapter = async {
            scheduler.read(Entry("chapter"), ReaderRequestScheduler.Priority.FOREGROUND) { error("Already in flight") }
        }
        var coverStarted = false
        val cover = async {
            scheduler.read(Entry("cover"), ReaderRequestScheduler.Priority.BACKGROUND) {
                coverStarted = true
                "cover"
            }
        }
        runCurrent()
        assertFalse(coverStarted)
        finishChapter.complete("chapter")
        assertEquals("chapter", chapter.await())
        assertEquals("chapter", prefetch.await())
        assertEquals("cover", cover.await())
    }

    @Test
    fun `background does not start while an independent foreground request runs`() = runTest {
        val scheduler = ReaderRequestScheduler(StandardTestDispatcher(testScheduler))
        val finishChapter = CompletableDeferred<String>()
        val chapter = async {
            scheduler.read(Entry("chapter"), ReaderRequestScheduler.Priority.FOREGROUND) { finishChapter.await() }
        }
        var prefetchStarted = false
        val prefetch = async {
            scheduler.read(Entry("next"), ReaderRequestScheduler.Priority.BACKGROUND) {
                prefetchStarted = true
                "next"
            }
        }
        runCurrent()
        assertFalse(prefetchStarted)
        finishChapter.complete("chapter")
        assertEquals("chapter", chapter.await())
        assertEquals("next", prefetch.await())
    }

    @Test
    fun `foreground joins and promotes a queued prefetch ahead of background reads`() = runTest {
        val scheduler = ReaderRequestScheduler(StandardTestDispatcher(testScheduler), maxConcurrent = 2, maxBackground = 1)
        val finishBackground = CompletableDeferred<Unit>()
        val started = mutableListOf<String>()
        fun schedule(path: String, priority: ReaderRequestScheduler.Priority) = async {
            scheduler.read(Entry(path), priority) {
                started += path
                if (path == "cover") finishBackground.await()
                path
            }
        }

        val cover = schedule("cover", ReaderRequestScheduler.Priority.BACKGROUND)
        val cancelled = schedule("cancelled", ReaderRequestScheduler.Priority.BACKGROUND)
        val other = schedule("other", ReaderRequestScheduler.Priority.BACKGROUND)
        val prefetch = schedule("chapter", ReaderRequestScheduler.Priority.BACKGROUND)
        runCurrent()
        assertEquals(listOf("cover"), started)
        cancelled.cancelAndJoin()

        val chapter = schedule("chapter", ReaderRequestScheduler.Priority.FOREGROUND)
        assertEquals("chapter", chapter.await())
        assertEquals("chapter", prefetch.await())
        assertEquals(listOf("cover", "chapter"), started)

        finishBackground.complete(Unit)
        cover.await()
        other.await()
        assertEquals(listOf("cover", "chapter", "other"), started)
    }
}
