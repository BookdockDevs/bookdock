package app.bookdock.android.data.server

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionReadCacheTest {
    @Test
    fun sessionReadCacheCoalescesRespectsTtlAndReplacesStaleForcePending() = runBlocking {
        var now = 0L
        val cache = SessionReadCache<String>(maxAgeMs = 10_000L) { now }
        val calls = AtomicInteger(0)
        val firstGate = CompletableDeferred<Unit>()
        val secondGate = CompletableDeferred<Unit>()

        // Coalesce concurrent non-forced reads.
        val r1 = async {
            cache.read {
                calls.incrementAndGet()
                firstGate.await()
                "v1"
            }
        }
        val r2 = async {
            cache.read {
                calls.incrementAndGet()
                "unexpected"
            }
        }
        firstGate.complete(Unit)
        assertEquals("v1", r1.await())
        assertEquals("v1", r2.await())
        assertEquals(1, calls.get())

        // Cached value returned within TTL; expired after TTL.
        now = 9_999L
        assertEquals("v1", cache.read { calls.incrementAndGet(); "v2" })
        assertEquals(1, calls.get())
        now = 10_000L
        assertEquals("v2", cache.read { calls.incrementAndGet(); "v2" })
        assertEquals(2, calls.get())

        // Force refresh cancels/replaces an in-flight non-forced pending read.
        now = 20_000L
        val staleEntered = CompletableDeferred<Unit>()
        val staleGate = CompletableDeferred<Unit>()
        val stale = async {
            runCatching {
                cache.read(force = false) {
                    calls.incrementAndGet()
                    staleEntered.complete(Unit)
                    staleGate.await()
                    "stale"
                }
            }
        }
        staleEntered.await()
        val freshEntered = CompletableDeferred<Unit>()
        val fresh = async {
            cache.read(force = true) {
                calls.incrementAndGet()
                freshEntered.complete(Unit)
                secondGate.await()
                "fresh"
            }
        }
        freshEntered.await()
        staleGate.complete(Unit)
        secondGate.complete(Unit)
        assertEquals("fresh", fresh.await())
        assertTrue(stale.await().isFailure)
        assertEquals("fresh", cache.peek())

        // 403/404 evicts the cached entry.
        val failure = runCatching {
            cache.read(force = true) { throw ServerException.Api(403, "FORBIDDEN", "Forbidden") }
        }
        assertTrue(failure.isFailure)
        assertNull(cache.peek())
    }

    @Test
    fun keyedSessionCacheBoundsLruAndIsolatesKeys() = runBlocking {
        var now = 0L
        val cache = KeyedSessionCache<String, Int>(maxAgeMs = 60_000L, maxEntries = 2) { now }
        assertEquals(1, cache.read("a") { 1 })
        assertEquals(2, cache.read("b") { 2 })
        // Access "a" so "b" is eldest when "c" is inserted.
        assertEquals(1, cache.read("a") { 99 })
        assertEquals(3, cache.read("c") { 3 })
        assertEquals(1, cache.peek("a"))
        assertNull(cache.peek("b"))
        assertEquals(3, cache.peek("c"))
    }
}
