package app.bookdock.android.model

import app.bookdock.android.data.server.ArchiveHome
import app.bookdock.android.data.server.ArchiveHomeStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

class ArchiveReadCacheTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun concurrentReadsShareWorkAndExpireAfterOneMinute() = runBlocking {
        var time = 0L
        val cache = ArchiveReadCache<String, Int>(2) { time }
        var requests = 0
        val gate = CompletableDeferred<Unit>()
        val reads = List(3) { async { cache.read(this@runBlocking, "week") { requests++; gate.await(); 42 } } }
        gate.complete(Unit)
        reads.forEach { assertEquals(42, it.await()) }
        assertEquals(1, requests)
        time = 59999
        assertEquals(42, cache.fresh("week"))
        time++
        assertNull(cache.fresh("week"))
        assertEquals(42, cache.peek("week"))
        cache.put("day", 1)
        cache.put("year", 2)
        assertNull(cache.peek("week"))
    }

    @Test
    fun invalidationCancelsPendingAndFailuresAreRetried() = runBlocking {
        supervisorScope {
            val cache = ArchiveReadCache<String, Int>(1)
            val started = CompletableDeferred<Unit>()
            val pending = async {
                cache.read(this@supervisorScope, "a") { started.complete(Unit); CompletableDeferred<Int>().await() }
            }
            started.await()
            cache.clear()
            pending.join()
            assertTrue(pending.isCancelled)
            assertTrue(runCatching { cache.read(this, "a") { error("offline") } }.isFailure)
            assertEquals(7, cache.read(this, "a") { 7 })
        }
    }

    @Test
    fun diskSnapshotIsScopedAndStaleDailyCountsRollOver() {
        val store = ArchiveHomeStore(folder.root)
        val a = ServerAccount("https://a.example", "user")
        val date = LocalDate.of(2026, 12, 31)
        val home = ArchiveHome(date, ArchiveSummary(todaySeconds = 61, weekSeconds = 61, totalSeconds = 90),
            3, listOf(ArchiveDailyPoint(date.toString(), 61)),
            listOf(ArchiveBookStat("id", "Book", durationSeconds = 90, coverKey = "thumb", reviews = 2)))
        store.save(a, home)
        assertEquals(home, store.load(a, date))
        assertNull(store.load(a.copy(instanceUrl = "https://b.example"), date))
        assertNull(store.load(a.copy(userId = "other"), date))
        val next = requireNotNull(store.load(a, date.plusDays(5)))
        assertEquals(0, next.summary.todaySeconds)
        assertEquals(0, next.summary.weekSeconds)
        assertEquals(0, next.yearFinished)
        store.clear(a)
        assertNull(store.load(a, date))
    }
}
