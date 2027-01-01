package app.bookdock.android.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class PageCurlMeshTest {
    @Test
    fun tapAnimatesThroughVisibleBendInBothDirectionsFromFirstRefresh() {
        for (returning in listOf(false, true)) {
            val start = PageCurlMesh.dragPose(0.0, 0.0, grabY = 0.72f, width = 360.0, height = 791.0, returning = returning)
            val animation = PageCurlAnimation(start, returning, true, 0.26) {}
            val first = 8_000_000_000L
            assertEquals(start, animation.advance(first))
            val middle = animation.advance(first + 65_000_000L)
            val mesh = PageCurlMesh()
            mesh.build(1080, 2374, middle.displacementX, middle.displacementY, middle.grabY, false, returning)
            assertNotNull(mesh.shadow)
            assertTrue(!animation.finished)
            val end = animation.advance(first + 260_000_000L)
            assertEquals(if (returning) 0f else 2f, end.displacementX, 0.0001f)
            assertTrue(animation.finished)
        }
    }

    @Test
    fun horizontalTapKeepsFlatFooterAtSourcePixelCoordinates() {
        val mesh = PageCurlMesh()
        val width = 1080
        val height = 2374
        for (returning in listOf(false, true)) {
            for (frame in 0..60) {
                val x = PageCurlMesh.hiddenReturningDisplacement * frame / 60
                mesh.build(width, height, x, 0f, 0.72f, mirrored = false, returning = returning)
                val v = mesh.vertices
                for (i in 0 until mesh.count step 6) {
                    assertEquals(v[i + 1] * height, v[i + 3], 0.001f)
                    if (v[i + 4] == 0f) assertEquals(v[i] * width, v[i + 2], 0.001f)
                }
            }
        }
    }

    @Test
    fun castShadowFollowsCurlAndClearsWhenFlat() {
        val mesh = PageCurlMesh()
        val width = 390
        val height = 844
        mesh.build(width, height, 0.53f, 0.12f, 0.7f, mirrored = false)
        val regular = mesh.shadow
        assertNotNull(regular)
        regular!!
        mesh.build(width, height, 0.53f, 0.12f, 0.7f, mirrored = true)
        val mirrored = mesh.shadow
        assertNotNull(mirrored)
        mirrored!!
        assertTrue(regular.height > 0f)
        assertEquals(regular.height, mirrored.height, 0f)
        assertEquals(-regular.lineX, mirrored.lineX, 0f)
        assertEquals(regular.lineY, mirrored.lineY, 0f)
        assertEquals(regular.lineZ - width * regular.lineX, mirrored.lineZ, 0.001f)
        for ((edge, reflected) in listOf(regular.freeEdge to mirrored.freeEdge, regular.topEdge to mirrored.topEdge)) {
            assertTrue(edge.endZ > 0f)
            assertEquals(width - edge.crestX, reflected.crestX, 0.001f)
            assertEquals(width - edge.tailX, reflected.tailX, 0.001f)
            assertEquals(width - edge.endX, reflected.endX, 0.001f)
            assertEquals(edge.crestY, reflected.crestY, 0f)
            assertEquals(edge.endY, reflected.endY, 0f)
        }
        mesh.build(width, height, 0f, 0f, 0.7f, mirrored = false)
        assertNull(mesh.shadow)
    }

    @Test
    fun bottomShadowFollowsBendBeforeEdgeReachesFlatTail() {
        val mesh = PageCurlMesh()
        mesh.build(390, 844, 0.53f, 0.12f, 0.7f, mirrored = false)
        val edge = mesh.shadow!!.bottomEdge
        assertTrue(edge.crestZ > 0f)
        assertTrue(edge.endZ > edge.crestZ)
        assertEquals(edge.endX, edge.tailX, 0f)
        assertEquals(edge.endY, edge.tailY, 0f)
        assertEquals(edge.endZ, edge.tailZ, 0f)
    }

    @Test
    fun bottomEdgeDoesNotCastRimShadowFromUnfoldedSide() {
        val mesh = PageCurlMesh()
        mesh.build(390, 844, 0.53f, 0.33f, 0.7f, mirrored = false)
        val shadow = mesh.shadow!!
        // With the developable cone enabled, the bottom-right corner can sit just past the crest
        // while the top edge carries the lifted rim shadow.
        assertTrue(shadow.topEdge.endZ > 0f)
        assertTrue(shadow.bottomEdge.endZ < shadow.topEdge.endZ * 0.6f || shadow.bottomEdge.endZ == 0f)
    }

    @Test
    fun cornerCanTiltThroughVerticalWithoutMovingSpine() {
        val mesh = PageCurlMesh()
        val width = 390
        val height = 844
        for (mirrored in listOf(false, true)) {
            for (lift in listOf(-220.0, 0.0, 220.0)) {
                val pose = PageCurlMesh.dragPose(120.0, lift, grabY = 0.92f, width = width.toDouble(), height = height.toDouble())
                if (lift < 0.0) assertTrue(pose.displacementY < 0f)
                if (lift > 0.0) assertTrue(pose.displacementY > 0f)
                if (lift == 0.0) assertEquals(0f, pose.displacementY, 0f)
                mesh.build(width, height, pose.displacementX, pose.displacementY, pose.grabY, mirrored)
                val spineU = if (mirrored) 1f else 0f
                val spine = (0 until mesh.count step 6).filter { mesh.vertices[it] == spineU }
                assertTrue(spine.size >= 2)
                for (v in spine) {
                    assertEquals(spineU * width, mesh.vertices[v + 2], 0.001f)
                    assertEquals(0f, mesh.vertices[v + 4], 0.001f)
                }
            }
        }
    }

    @Test
    fun returningFingerNearFreeEdgeUnwindsWithoutJumping() {
        val mesh = PageCurlMesh()
        val width = 390
        val height = 844
        for (lift in listOf(-600.0, 600.0)) {
            val pose = PageCurlMesh.dragPose(0.1, lift, grabY = 0.5f, width = width.toDouble(), height = height.toDouble())
            mesh.build(width, height, pose.displacementX, pose.displacementY, pose.grabY, mirrored = false)
            for (v in 0 until mesh.count step 6) {
                val x = mesh.vertices[v] * width
                val y = mesh.vertices[v + 1] * height
                assertTrue(hypot(mesh.vertices[v + 2] - x, mesh.vertices[v + 3] - y) < 1f)
            }
        }
    }

    @Test
    fun returningSheetEntersFromSpineAndUnrollsToFlat() {
        val mesh = PageCurlMesh()
        val width = 390
        val height = 844
        for (mirrored in listOf(false, true)) {
            val hidden = PageCurlMesh.dragPose(0.0, 0.0, grabY = 0.5f, width = width.toDouble(), height = height.toDouble(), returning = true)
            assertEquals(0, mesh.build(width, height, hidden.displacementX, hidden.displacementY, hidden.grabY, mirrored, returning = true))
            var previousEdge = 0f
            for (step in 1 until 200) {
                val progress = step / 200f
                mesh.build(
                    width,
                    height,
                    hidden.displacementX * (1f - progress),
                    hidden.displacementY * (1f - progress),
                    0.5f,
                    mirrored,
                    returning = true,
                )
                var leadingEdge = Float.NEGATIVE_INFINITY
                for (v in 0 until mesh.count step 6) {
                    val x = mesh.vertices[v + 2]
                    val mapped = if (mirrored) width - x else x
                    if (mapped > leadingEdge) leadingEdge = mapped
                }
                assertTrue(leadingEdge > previousEdge)
                if (step == 1) assertTrue(leadingEdge < width * 0.025f)
                previousEdge = leadingEdge
            }
            assertEquals(6, mesh.build(width, height, 0f, 0f, 0.5f, mirrored, returning = true))
            for (v in 0 until mesh.count step 6) {
                assertEquals(mesh.vertices[v] * width, mesh.vertices[v + 2], 0f)
                assertEquals(0f, mesh.vertices[v + 4], 0f)
            }
        }
    }

    @Test
    fun returningSheetTiltsTowardMovingFinger() {
        val mesh = PageCurlMesh()
        val width = 390
        val height = 844
        for (mirrored in listOf(false, true)) {
            for (lift in listOf(-95.0, 0.0, 95.0)) {
                val pose = PageCurlMesh.dragPose(32.0, lift, grabX = 0.5f, grabY = 0.5f, width = width.toDouble(), height = height.toDouble(), returning = true)
                mesh.build(width, height, pose.displacementX, pose.displacementY, pose.grabY, mirrored, returning = true)
                val fingerRow = height * 0.5f + lift.toFloat()
                val upper = freeEdge(mesh, fingerRow - 40f, width, mirrored)
                val lower = freeEdge(mesh, fingerRow + 40f, width, mirrored)
                when {
                    lift > 0.0 -> assertTrue(lower > upper)
                    lift < 0.0 -> assertTrue(upper > lower)
                    else -> assertEquals(upper, lower, 0.02f)
                }
            }
        }
    }

    @Test
    fun sheetEdgeFollowsFingerFromInsidePageInBothDirections() {
        val mesh = PageCurlMesh()
        val width = 390
        val height = 844
        val grabY = 0.74f
        for (mirrored in listOf(false, true)) {
            for (returning in listOf(false, true)) {
                for ((travel, lift) in listOf(6.0 to 0.0, 32.0 to -95.0, 32.0 to 95.0)) {
                    val pose = PageCurlMesh.dragPose(travel, lift, grabX = 0.5f, grabY = grabY, width = width.toDouble(), height = height.toDouble(), returning = returning)
                    mesh.build(width, height, pose.displacementX, pose.displacementY, pose.grabY, mirrored, returning)
                    val row = height * grabY + lift.toFloat()
                    val edge = freeEdge(mesh, row, width, mirrored)
                    val expected = width * 0.5f + if (returning) travel.toFloat() else -travel.toFloat()
                    val tolerance = if (lift == 0.0) 0.1f else 3.0f
                    assertEquals(expected, edge, tolerance)
                }
            }
        }
    }

    @Test
    fun midTurnNarrowsByBendingSheetInsteadOfLongFlatBack() {
        val mesh = PageCurlMesh()
        val width = 390
        val height = 844
        for (returning in listOf(false, true)) {
            mesh.build(width, height, 0.5f, 0f, 0.5f, mirrored = false, returning = returning)
            val lip = freeEdge(mesh, height * 0.5f, width, false)
            var crest = Float.NaN
            var flatMin = Float.POSITIVE_INFINITY
            var flatMax = Float.NEGATIVE_INFINITY
            for (v in 0 until mesh.count step 6) {
                val x = mesh.vertices[v + 2]
                crest = if (crest.isNaN()) x else max(crest, x)
                if (abs(mesh.vertices[v + 5] - 1f) < 0.00001f) {
                    flatMin = min(flatMin, x)
                    flatMax = max(flatMax, x)
                }
            }
            val flatWidth = flatMax - flatMin
            assertEquals(width * 0.5f, lip, 0.02f)
            assertTrue(crest - lip < width * 0.16f)
            assertTrue(flatWidth < (crest - lip) * 0.40f)
        }
    }

    @Test
    fun returningSheetKeepsBothSpineCornersAttached() {
        val mesh = PageCurlMesh()
        val width = 390
        val height = 844
        for (mirrored in listOf(false, true)) {
            val spineU = if (mirrored) 1f else 0f
            for (grip in listOf(0.1f, 0.5f, 0.9f)) {
                for (lift in listOf(-0.5f, -0.16f, 0f, 0.16f, 0.5f)) {
                    for (grabX in listOf(0.005f, 0.05f, 0.12f, 0.18f, 0.35f, 0.65f, 0.98f)) {
                        val pose = PageCurlMesh.dragPose(
                            0.0,
                            lift.toDouble() * height.toDouble(),
                            grabX = grabX,
                            grabY = grip,
                            width = width.toDouble(),
                            height = height.toDouble(),
                            returning = true,
                        )
                        mesh.build(width, height, pose.displacementX, pose.displacementY, pose.grabY, mirrored, returning = true)
                        val spine = (0 until mesh.count step 6).filter { mesh.vertices[it] == spineU }
                        assertTrue(spine.any { mesh.vertices[it + 1] == 0f })
                        assertTrue(spine.any { mesh.vertices[it + 1] == 1f })
                        for (v in spine) {
                            assertEquals(spineU * width, mesh.vertices[v + 2], 0.001f)
                            assertEquals(mesh.vertices[v + 1] * height, mesh.vertices[v + 3], 0.001f)
                            assertEquals(0f, mesh.vertices[v + 4], 0.001f)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun returningSheetExposesFrontOnInitialGrabInsidePage() {
        val mesh = PageCurlMesh()
        val width = 390
        val height = 844
        for (mirrored in listOf(false, true)) {
            val pose = PageCurlMesh.dragPose(6.0, 0.0, grabX = 0.5f, grabY = 0.5f, width = width.toDouble(), height = height.toDouble(), returning = true)
            mesh.build(width, height, pose.displacementX, pose.displacementY, pose.grabY, mirrored, returning = true)
            val px = width * if (mirrored) 0.91f else 0.09f
            val py = height * 0.47f
            var topDepth = Float.NEGATIVE_INFINITY
            var topShade: Float? = null
            for (v in 0 until mesh.count step 18) {
                val ax = mesh.vertices[v + 2]; val ay = mesh.vertices[v + 3]
                val bx = mesh.vertices[v + 8] - ax; val by = mesh.vertices[v + 9] - ay
                val cx = mesh.vertices[v + 14] - ax; val cy = mesh.vertices[v + 15] - ay
                val rx = px - ax; val ry = py - ay
                val area = bx * cy - by * cx
                if (abs(area) <= 0.0001f) continue
                val u = (rx * cy - ry * cx) / area
                val w = (bx * ry - by * rx) / area
                if (u >= 0f && w >= 0f && u + w <= 1f) {
                    val depth = (1f - u - w) * mesh.vertices[v + 4] + u * mesh.vertices[v + 10] + w * mesh.vertices[v + 16]
                    if (depth >= topDepth) {
                        topDepth = depth
                        topShade = mesh.vertices[v + 5]
                    }
                }
            }
            assertNotNull(topShade)
            assertTrue(topShade!! < 1f)
        }
    }

    private fun freeEdge(mesh: PageCurlMesh, row: Float, width: Int, mirrored: Boolean): Float {
        val freeEdgeU = if (mirrored) 0f else 1f
        for (tri in 0 until mesh.count step 18) {
            for (vertex in 0 until 3) {
                val a = tri + vertex * 6
                val b = tri + ((vertex + 1) % 3) * 6
                if (mesh.vertices[a] != freeEdgeU || mesh.vertices[b] != freeEdgeU) continue
                val y0 = mesh.vertices[a + 3]
                val y1 = mesh.vertices[b + 3]
                if (y0 == y1 || row < min(y0, y1) || row > max(y0, y1)) continue
                val x0 = mesh.vertices[a + 2]
                val x1 = mesh.vertices[b + 2]
                val x = x0 + (x1 - x0) * (row - y0) / (y1 - y0)
                return if (mirrored) width - x else x
            }
        }
        return Float.NaN
    }
}
