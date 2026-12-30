package app.bookdock.android.reader

import app.bookdock.android.data.server.ServerException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticTimerCoordinationTest {
    @Test
    fun onlyCurrentPanelJumpIsReplayedOnce() {
        val body = AutomaticTimerBody()
        assertNull(body.update(1, true, false))
        body.update(1, false, true)
        assertFalse(body.visible(1))
        assertNull(body.update(1, true, false))
        body.update(1, false, true)
        body.deferPanelJump(1, "chapter", 0.4)
        assertEquals("chapter" to 0.4, body.update(1, true, false))
        assertNull(body.update(1, true, false))
        body.update(1, false, true)
        body.deferPanelJump(1, "background", 0.5)
        body.discardJump()
        assertNull(body.update(1, true, false))
        body.update(1, false, true)
        body.deferPanelJump(1, "old", 0.6)
        assertNull(body.update(2, true, false))
        assertTrue(body.visible(2))
        assertFalse(body.visible(1))
    }

    @Test
    fun renewalsPreserveRealActivityAndIgnoreSupersededDenials() = runBlocking {
        val first = CompletableDeferred<Boolean>()
        val claims = mutableListOf<Long>()
        var paused = false
        val lease = AutomaticTimerClaim(this, {
            claims.add(it)
            if (claims.size == 1) first.await() else claims.size < 4
        }, {}, { paused = true })
        lease.update(1000, true)
        yield()
        lease.update(6000, true)
        lease.update(11000, false)
        yield()
        first.complete(false)
        yield()
        lease.update(21000, false)
        yield()
        assertFalse(paused)
        assertEquals(listOf(1000L, 6000L, 6000L), claims)
        lease.update(31000, false)
        yield()
        assertTrue(paused)
    }

    @Test
    fun releaseAlsoCleansUpLateGrant() = runBlocking {
        val result = CompletableDeferred<Boolean>()
        val releases = mutableListOf<Long>()
        val lease = AutomaticTimerClaim(this, { result.await() }, { releases.add(it) }, { error("stale denial") })
        lease.update(1000, true)
        yield()
        lease.update(2000, true)
        lease.stop()
        result.complete(true)
        yield()
        yield()
        assertEquals(listOf(2000L, 1000L), releases)
    }

    @Test
    fun accessDenialPausesButOfflineAndOldServersKeepTiming() = runBlocking {
        for (status in listOf(401, 403, 404, 503, 0)) {
            var paused = false
            val lease = AutomaticTimerClaim(this, {
                if (status == 0) throw java.io.IOException()
                throw ServerException.Api(status, null, null)
            }, {}, { paused = true })
            lease.update(1000, true)
            yield()
            assertEquals(status == 401 || status == 403, paused)
        }
    }
}
