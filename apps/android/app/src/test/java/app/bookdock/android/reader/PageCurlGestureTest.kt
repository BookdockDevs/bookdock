package app.bookdock.android.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max

class PageCurlGestureTest {
    @Test
    fun verticalIntentStaysLockedWhileHorizontalIntentNeedsConsistentSamples() {
        val vertical = PageCurlGesture.Intent(8f, 1f)
        assertNull(vertical.claim(2f, 14f, 0.5f, 0.5f, 10))
        assertNull(vertical.claim(40f, 15f, 0.5f, 0.5f, 20))
        val horizontal = PageCurlGesture.Intent(8f, 1f)
        assertNull(horizontal.claim(8f, 1f, 0.5f, 0.5f, 10))
        assertEquals(1f, horizontal.claim(12f, 2f, 0.5f, 0.5f, 20))
    }

    @Test
    fun deliberatePullBackCancelsUntilFingerResumes() {
        val intent = PageCurlGesture.Intent(8f, 1f)
        intent.track(120f)
        intent.track(118f)
        assertFalse(intent.reversed)
        intent.track(90f)
        intent.track(92f)
        assertTrue(intent.reversed)
        intent.track(100f)
        assertFalse(intent.reversed)
    }

    @Test
    fun returningDragTracksTheFingerWhileTapTurnsWaitAtTheSpine() {
        val width = 360.0
        for (grabX in listOf(0.08f, 0.25f, 0.5f, 0.9f)) {
            for (travel in listOf(0.0, 16.0, 90.0)) {
                val pose = PageCurlMesh.dragPose(
                    travel, 0.0, grabX = grabX, grabY = 0.5f, width = width, height = 791.0, returning = true,
                )
                assertEquals(max(0.0, width * (1 - grabX) - travel), pose.displacementX * width, 0.01)
            }
        }
        // Without a grab point the sheet waits at the spine; travel alone never opens it.
        for (travel in listOf(0.0, 90.0, 360.0)) {
            val pose = PageCurlMesh.dragPose(
                travel, 0.0, grabY = 0.5f, width = width, height = 791.0, returning = true,
            )
            assertEquals(PageCurlMesh.hiddenReturningDisplacement, pose.displacementX, 0.001f)
        }
    }

    @Test
    fun edgeJitterCannotGrabOppositeSheetButDeliberateReverseStillWorks() {
        for (sign in listOf(-1f, 1f)) {
            val x = if (sign > 0) 0.9f else 0.1f
            assertNull(PageCurlGesture.direction(sign * 27, 4f, x, 0.5f, 24f, 3f))
            assertTrue(PageCurlGesture.suppressTap(x, sign * 27, 4f, 0f, 24f, 3f))
            assertEquals(sign, PageCurlGesture.direction(sign * 51, 4f, x, 0.5f, 24f, 3f))
            assertEquals(-sign, PageCurlGesture.direction(-sign * 27, 4f, x, 0.5f, 24f, 3f))
        }
    }

    @Test
    fun cornerMotionAndReleaseVelocityUseLogicalUnits() {
        for (density in listOf(1f, 2.75f, 4f)) {
            val slop = 8f * density
            assertNull(PageCurlGesture.direction(-0.9f * density, -10 * density, 0.9f, 0.9f, slop, density))
            assertEquals(-1f, PageCurlGesture.direction(-2 * density, -10 * density, 0.9f, 0.9f, slop, density))
            assertFalse(PageCurlGesture.suppressTap(0.9f, density, 0f, 70 * density, slop, density))
            assertTrue(PageCurlGesture.suppressTap(0.9f, density, 0f, 90 * density, slop, density))
        }
    }
}
