package app.bookdock.android.reader

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 64-hinge 3D deformable paper mesh for realistic diagonal corner-peel page curl.
 * Mirrors iOS `PageCurlMesh` in `PageCurlMetalView.swift`.
 * Each vertex packs 6 floats: (u, v, x, y, z, shade), where shade >= 1 marks back-facing triangles.
 */
class PageCurlMesh {
    data class Pose(
        val displacementX: Float,
        val displacementY: Float,
        val grabY: Float,
    )

    data class ShadowEdge(
        val crestX: Float = 0f,
        val crestY: Float = 0f,
        val crestZ: Float = 0f,
        val tailX: Float = 0f,
        val tailY: Float = 0f,
        val tailZ: Float = 0f,
        val endX: Float = 0f,
        val endY: Float = 0f,
        val endZ: Float = 0f,
    )

    data class Shadow(
        val lineX: Float,
        val lineY: Float,
        val lineZ: Float,
        val lineW: Float,
        val height: Float,
        val coneAxisX: Float = 0f,
        val coneAxisY: Float = 0f,
        val coneAxisZ: Float = 0f,
        val coneAxisW: Float = 0f,
        val coneSourceX: Float = 0f,
        val coneSourceY: Float = 0f,
        val coneSourceZ: Float = 0f,
        val coneSourceW: Float = 0f,
        val coneApexSourceX: Float = 0f,
        val coneApexSourceY: Float = 0f,
        val freeEdge: ShadowEdge = ShadowEdge(),
        val topEdge: ShadowEdge = ShadowEdge(),
        val bottomEdge: ShadowEdge = ShadowEdge(),
        val unfoldedFreeEdge: ShadowEdge = ShadowEdge(),
        val unfoldedTopEdge: ShadowEdge = ShadowEdge(),
        val unfoldedBottomEdge: ShadowEdge = ShadowEdge(),
    )

    val vertices = FloatArray(MAX_FLOATS)
    var count: Int = 0
        private set
    var shadow: Shadow? = null
        private set

    private val rect = DoubleArray(16)
    private val polyA = DoubleArray(16)
    private val polyB = DoubleArray(16)

    private var width = 1.0
    private var height = 1.0
    private var nx = 1.0
    private var ny = 0.0
    private var gripDistance = 0.0
    private var foldY = 0.0
    private var step = 0.0
    private var rtl = false
    private var coneActive = false
    private var coneApexX = 0.0
    private var coneApexY = 0.0
    private var coneUX = 0.0
    private var coneUY = 0.0
    private var coneThetaArc = 0.0
    private var coneSinTheta = 0.0
    private var coneCosTheta = 1.0

    // Reusable scratch for projectWithProgress to avoid per-vertex allocations.
    private var projX = 0.0
    private var projY = 0.0
    private var projZ = 0.0
    private var projProgress = 0.0

    private fun signedDistance(x: Double, y: Double): Double =
        (x - width) * nx + (y - foldY) * ny + gripDistance

    private fun coneLocalU(x: Double, y: Double): Double =
        (x - coneApexX) * coneUX + (y - coneApexY) * coneUY

    private fun coneLocalV(x: Double, y: Double): Double =
        (x - coneApexX) * nx + (y - coneApexY) * ny

    private fun clip(
        input: DoubleArray,
        size: Int,
        edge: Double,
        above: Boolean,
        output: DoubleArray,
    ): Int {
        var outCount = 0
        for (i in 0 until size) {
            val j = (i + 1) % size
            val ax = input[i * 2]
            val ay = input[i * 2 + 1]
            val bx = input[j * 2]
            val by = input[j * 2 + 1]
            val da = signedDistance(ax, ay) - edge
            val db = signedDistance(bx, by) - edge
            val ia = if (above) da >= 0.0 else da <= 0.0
            val ib = if (above) db >= 0.0 else db <= 0.0
            if (ia) {
                output[outCount * 2] = ax
                output[outCount * 2 + 1] = ay
                outCount++
            }
            if (ia != ib) {
                val t = da / (da - db)
                output[outCount * 2] = ax + (bx - ax) * t
                output[outCount * 2 + 1] = ay + (by - ay) * t
                outCount++
            }
        }
        return outCount
    }

    private fun clipRay(
        input: DoubleArray,
        size: Int,
        tanBeta: Double,
        above: Boolean,
        output: DoubleArray,
    ): Int {
        var outCount = 0
        for (i in 0 until size) {
            val j = (i + 1) % size
            val ax = input[i * 2]
            val ay = input[i * 2 + 1]
            val bx = input[j * 2]
            val by = input[j * 2 + 1]
            val da = coneLocalV(ax, ay) - tanBeta * coneLocalU(ax, ay)
            val db = coneLocalV(bx, by) - tanBeta * coneLocalU(bx, by)
            val ia = if (above) da >= 0.0 else da <= 0.0
            val ib = if (above) db >= 0.0 else db <= 0.0
            if (ia) {
                output[outCount * 2] = ax
                output[outCount * 2 + 1] = ay
                outCount++
            }
            if (ia != ib) {
                val t = da / (da - db)
                output[outCount * 2] = ax + (bx - ax) * t
                output[outCount * 2 + 1] = ay + (by - ay) * t
                outCount++
            }
        }
        return outCount
    }

    private fun projectWithProgress(x: Double, y: Double) {
        var px = x
        var py = y
        var pz = 0.0
        var progress = 0.0
        if (coneActive) {
            val u = coneLocalU(x, y)
            val v = coneLocalV(x, y)
            if (v > 0.0 && u > 1e-6) {
                val radius = hypot(u, v)
                val beta = atan2(v, u)
                progress = beta / coneThetaArc
                val localBend = radius * coneThetaArc
                val vn: Double
                val zn: Double
                val un: Double
                if (beta <= coneThetaArc) {
                    val scaled = min(64.0, max(0.0, progress * 64.0))
                    val band = min(64, floor(scaled + 1e-7).toInt())
                    val frac = scaled - band
                    val hx = (hingePointX[band] + hingeTangentX[band] * frac) / 64.0
                    val hy = (hingePointY[band] + hingeTangentY[band] * frac) / 64.0
                    vn = localBend * hx
                    zn = localBend * hy * coneCosTheta
                    un = radius - localBend * hy * coneSinTheta
                } else {
                    val ds = radius * (beta - coneThetaArc)
                    vn = localBend * bendEnd + ds * tailCosine
                    zn = (localBend * bendEndZ + ds * tailSine) * coneCosTheta
                    un = radius - (localBend * bendEndZ + ds * tailSine) * coneSinTheta
                }
                px = coneApexX + un * coneUX + vn * nx
                py = coneApexY + un * coneUY + vn * ny
                pz = zn
            }
        } else {
            val distance = signedDistance(x, y)
            if (distance > 0.0) {
                if (step > 1e-9) {
                    progress = distance / (step * 64.0)
                    val band = min(64, floor(distance / step + 1e-7).toInt())
                    val rem = distance - band * step
                    val bx = hingePointX[band] * step + hingeTangentX[band] * rem
                    val by = hingePointY[band] * step + hingeTangentY[band] * rem
                    val offset = distance - bx
                    px = x - offset * nx
                    py = y - offset * ny
                    pz = by
                } else {
                    progress = 1.0
                    val offset = distance * (1.0 - tailCosine)
                    px = x - offset * nx
                    py = y - offset * ny
                    pz = distance * tailSine
                }
            }
        }
        if (rtl) px = width - px
        projX = px
        projY = py
        projZ = pz
        projProgress = progress
    }

    private fun appendVertex(x: Double, y: Double, deform: Boolean) {
        val px: Double
        val py: Double
        val pz: Double
        val shade: Float
        if (deform) {
            projectWithProgress(x, y)
            px = projX
            py = projY
            pz = projZ
            shade = if (projProgress > 0.0) {
                max(0.0, 0.25 - abs(0.25 - min(1.0, projProgress) * 0.5)).toFloat()
            } else {
                0f
            }
        } else {
            px = if (rtl) width - x else x
            py = y
            pz = 0.0
            shade = 0f
        }
        vertices[count] = ((if (rtl) width - x else x) / width).toFloat()
        vertices[count + 1] = (y / height).toFloat()
        vertices[count + 2] = px.toFloat()
        vertices[count + 3] = py.toFloat()
        vertices[count + 4] = pz.toFloat()
        vertices[count + 5] = shade
        count += 6
    }

    private fun emit(polygon: DoubleArray, size: Int, deform: Boolean) {
        if (size < 3) return
        val sign = if (rtl) -1.0f else 1.0f
        for (i in 1 until (size - 1)) {
            appendVertex(polygon[0], polygon[1], deform)
            appendVertex(polygon[i * 2], polygon[i * 2 + 1], deform)
            appendVertex(polygon[(i + 1) * 2], polygon[(i + 1) * 2 + 1], deform)
            val base = count - 18
            val ax = vertices[base + 2]
            val ay = vertices[base + 3]
            val bx = vertices[base + 8]
            val by = vertices[base + 9]
            val cx = vertices[base + 14]
            val cy = vertices[base + 15]
            val area = ((bx - ax) * (cy - ay) - (by - ay) * (cx - ax)) * sign
            if (area < 0f) {
                vertices[base + 5] += 1.0f
                vertices[base + 11] += 1.0f
                vertices[base + 17] += 1.0f
            }
        }
    }

    private fun edgeProgress(x: Double, y: Double): Double {
        val totalBend = max(1e-6, step * 64.0)
        if (coneActive) {
            val u = coneLocalU(x, y)
            val v = coneLocalV(x, y)
            if (v <= 0.0 || u <= 1e-6) return v / totalBend
            return atan2(v, u) / coneThetaArc
        }
        return signedDistance(x, y) / totalBend
    }

    private fun projectEdgePoint(
        ax: Double,
        ay: Double,
        bx: Double,
        by: Double,
        target: Double,
    ) {
        val t: Double
        if (coneActive) {
            val tanBeta = if (target <= 0.0) 0.0 else tan(min(1.45, target * coneThetaArc))
            val fa = coneLocalV(ax, ay) - tanBeta * coneLocalU(ax, ay)
            val fb = coneLocalV(bx, by) - tanBeta * coneLocalU(bx, by)
            val denom = fa - fb
            t = if (abs(denom) > 1e-9) min(1.0, max(0.0, fa / denom)) else 0.0
        } else {
            val da = signedDistance(ax, ay)
            val db = signedDistance(bx, by)
            val targetDist = target * step * 64.0
            val denom = db - da
            t = if (abs(denom) > 1e-9) min(1.0, max(0.0, (targetDist - da) / denom)) else 0.0
        }
        projectWithProgress(ax + (bx - ax) * t, ay + (by - ay) * t)
    }

    private fun shadowEdge(ax: Double, ay: Double, bx: Double, by: Double): ShadowEdge {
        val pA = edgeProgress(ax, ay)
        val pB = edgeProgress(bx, by)
        val lower = min(pA, pB)
        val upper = max(pA, pB)
        val crestFrac = crestBand / 64.0
        if (upper <= crestFrac) return ShadowEdge()
        if (upper - lower <= 1e-6) {
            projectWithProgress(ax, ay)
            val sx = projX.toFloat()
            val sy = projY.toFloat()
            val sz = projZ.toFloat()
            projectWithProgress(bx, by)
            val ex = projX.toFloat()
            val ey = projY.toFloat()
            val ez = projZ.toFloat()
            return ShadowEdge(sx, sy, sz, ex, ey, ez, ex, ey, ez)
        }
        val ox = if (pA < pB) ax else bx
        val oy = if (pA < pB) ay else by
        val fx = if (pA < pB) bx else ax
        val fy = if (pA < pB) by else ay
        if (lower >= crestFrac) projectWithProgress(ox, oy) else projectEdgePoint(ox, oy, fx, fy, crestFrac)
        val cx = projX.toFloat()
        val cy = projY.toFloat()
        val cz = projZ.toFloat()
        when {
            upper <= 1.0 -> projectWithProgress(fx, fy)
            lower >= 1.0 -> projectWithProgress(ox, oy)
            else -> projectEdgePoint(ox, oy, fx, fy, 1.0)
        }
        val tx = projX.toFloat()
        val ty = projY.toFloat()
        val tz = projZ.toFloat()
        projectWithProgress(fx, fy)
        return ShadowEdge(cx, cy, cz, tx, ty, tz, projX.toFloat(), projY.toFloat(), projZ.toFloat())
    }

    private fun unfoldedShadowEdge(ax: Double, ay: Double, bx: Double, by: Double): ShadowEdge {
        val pA = edgeProgress(ax, ay)
        val pB = edgeProgress(bx, by)
        val lower = min(pA, pB)
        val upper = max(pA, pB)
        val crestFrac = crestBand / 64.0
        if (upper <= 0.0 || lower >= crestFrac) return ShadowEdge()
        if (upper - lower <= 1e-6) {
            projectWithProgress(ax, ay)
            val sx = projX.toFloat()
            val sy = projY.toFloat()
            val sz = projZ.toFloat()
            projectWithProgress(bx, by)
            val ex = projX.toFloat()
            val ey = projY.toFloat()
            val ez = projZ.toFloat()
            return ShadowEdge(sx, sy, sz, (sx + ex) * 0.5f, (sy + ey) * 0.5f, (sz + ez) * 0.5f, ex, ey, ez)
        }
        val ox = if (pA < pB) ax else bx
        val oy = if (pA < pB) ay else by
        val fx = if (pA < pB) bx else ax
        val fy = if (pA < pB) by else ay
        val s0 = max(lower, 0.0)
        val s1 = min(upper, crestFrac)
        if (lower >= 0.0) projectWithProgress(ox, oy) else projectEdgePoint(ox, oy, fx, fy, s0)
        val p0x = projX.toFloat()
        val p0y = projY.toFloat()
        val p0z = projZ.toFloat()
        projectEdgePoint(ox, oy, fx, fy, (s0 + s1) * 0.5)
        val p1x = projX.toFloat()
        val p1y = projY.toFloat()
        val p1z = projZ.toFloat()
        if (upper <= crestFrac) projectWithProgress(fx, fy) else projectEdgePoint(ox, oy, fx, fy, s1)
        return ShadowEdge(p0x, p0y, p0z, p1x, p1y, p1z, projX.toFloat(), projY.toFloat(), projZ.toFloat())
    }

    fun build(
        widthPx: Int,
        heightPx: Int,
        displacementX: Float,
        displacementY: Float,
        grabY: Float,
        mirrored: Boolean,
        returning: Boolean = false,
    ): Int {
        width = max(widthPx, 1).toDouble()
        height = max(heightPx, 1).toDouble()
        rtl = mirrored
        count = 0
        shadow = null

        rect[0] = 0.0; rect[1] = 0.0
        rect[2] = width; rect[3] = 0.0
        rect[4] = width; rect[5] = height
        rect[6] = 0.0; rect[7] = height

        if (displacementX >= hiddenReturningDisplacement) return 0
        val x = displacementX.toDouble() * width
        val y = displacementY.toDouble() * width
        val distance = hypot(x, y)
        if (distance < 1e-6) {
            emit(rect, 4, false)
            return count / 6
        }
        nx = x / distance
        ny = -y / distance
        foldY = grabY.toDouble() * height
        val bend = bendLength(distance, x, width, returning)
        step = bend / 64.0
        gripDistance = distanceFromFold(distance, bend)

        coneActive = false
        if (abs(ny) > 1e-4 && bend > 1e-3) {
            val p0x = width - gripDistance * nx
            val p0y = foldY - gripDistance * ny
            val tanX = -ny
            val tanY = nx
            val apexSign = if (ny < 0.0) 1.0 else -1.0
            val uDirX = -apexSign * tanX
            val uDirY = -apexSign * tanY
            val desiredSin = min(0.05, abs(ny) * 0.14)
            val u0 = -p0x * uDirX - p0y * uDirY
            val u1 = (width - p0x) * uDirX - p0y * uDirY
            val u2 = -p0x * uDirX + (height - p0y) * uDirY
            val u3 = (width - p0x) * uDirX + (height - p0y) * uDirY
            val minCornerU = min(min(u0, u1), min(u2, u3))
            val apexDist = max(bend / (PI * max(1e-5, desiredSin)), -minCornerU + width * 1.2)
            val thetaArc = bend / apexDist
            if (thetaArc > 1e-4 && thetaArc < 1.25) {
                coneActive = true
                coneUX = uDirX
                coneUY = uDirY
                coneApexX = p0x - apexDist * uDirX
                coneApexY = p0y - apexDist * uDirY
                coneThetaArc = thetaArc
                coneSinTheta = min(0.06, thetaArc / PI)
                coneCosTheta = sqrt(max(0.0, 1.0 - coneSinTheta * coneSinTheta))

                val fingerY = foldY + y
                val targetX = width - x
                val maxSpineGrip = min(width * nx + foldY * ny, width * nx - (height - foldY) * ny)
                if (fingerY >= 0.0 && fingerY <= height && maxSpineGrip >= gripDistance - 1e-6) {
                    val savedRtl = rtl
                    rtl = false
                    fun freeEdgeX(atGrip: Double): Double {
                        coneApexX = (width - atGrip * nx) - apexDist * uDirX
                        coneApexY = (foldY - atGrip * ny) - apexDist * uDirY
                        var loY = 0.0
                        var hiY = height
                        projectWithProgress(width, loY)
                        val yLo = projY
                        projectWithProgress(width, hiY)
                        val yHi = projY
                        val increasing = yHi >= yLo
                        for (unused in 0 until 10) {
                            val midY = 0.5 * (loY + hiY)
                            projectWithProgress(width, midY)
                            if ((projY < fingerY) == increasing) loY = midY else hiY = midY
                        }
                        projectWithProgress(width, 0.5 * (loY + hiY))
                        return projX
                    }
                    var loG = max(0.0, gripDistance - width * 0.06)
                    var hiG = max(gripDistance, min(maxSpineGrip, gripDistance + width * 0.06))
                    for (unused in 0 until 8) {
                        val midG = 0.5 * (loG + hiG)
                        if (freeEdgeX(midG) > targetX) loG = midG else hiG = midG
                    }
                    gripDistance = 0.5 * (loG + hiG)
                    coneApexX = (width - gripDistance * nx) - apexDist * uDirX
                    coneApexY = (foldY - gripDistance * ny) - apexDist * uDirY
                    rtl = savedRtl
                }
            }
        }

        val lineX: Float
        val lineY: Float
        val lineZ: Float
        val lineW: Float
        val shadowHeight: Float
        var coneAxisX = 0f
        var coneAxisY = 0f
        var coneAxisZ = 0f
        var coneAxisW = 0f
        var coneSourceX = 0f
        var coneSourceY = 0f
        var coneSourceZ = 0f
        var coneSourceW = 0f
        var coneApexSrcX = 0f
        var coneApexSrcY = 0f
        if (coneActive) {
            val crestFrac = crestBand / 64.0
            val betaCrest = crestFrac * coneThetaArc
            val hxCrest = hingePointX[crestBand] / 64.0
            val hzCrest = hingePointY[crestBand] / 64.0
            val uc = 1.0 - coneThetaArc * hzCrest * coneSinTheta
            val vc = coneThetaArc * hxCrest
            val zc = coneThetaArc * hzCrest * coneCosTheta
            val rawDirX = uc * coneUX + vc * nx
            val rawDirY = uc * coneUY + vc * ny
            val dirLen = max(1e-6, hypot(rawDirX, rawDirY))
            val dirX = rawDirX / dirLen
            val dirY = rawDirY / dirLen
            var normX = -dirY
            var normY = dirX
            if (normX * nx + normY * ny < 0.0) {
                normX = -normX
                normY = -normY
            }
            val screenApexX = if (rtl) width - coneApexX else coneApexX
            val screenApexY = coneApexY
            val screenNormX = if (rtl) -normX else normX
            val screenDirX = if (rtl) -dirX else dirX
            val contour = screenApexX * screenNormX + screenApexY * normY
            val refR = hypot((width - gripDistance * nx) - coneApexX, (foldY - gripDistance * ny) - coneApexY)
            lineX = screenNormX.toFloat()
            lineY = normY.toFloat()
            lineZ = contour.toFloat()
            lineW = 0f
            shadowHeight = (refR * zc).toFloat()
            coneAxisX = screenApexX.toFloat()
            coneAxisY = screenApexY.toFloat()
            coneAxisZ = (screenDirX / dirLen).toFloat()
            coneAxisW = (dirY / dirLen).toFloat()
            coneSourceX = (cos(betaCrest) * coneUX + sin(betaCrest) * nx).toFloat()
            coneSourceY = (cos(betaCrest) * coneUY + sin(betaCrest) * ny).toFloat()
            coneSourceZ = zc.toFloat()
            coneSourceW = 1.0f
            coneApexSrcX = coneApexX.toFloat()
            coneApexSrcY = coneApexY.toFloat()
        } else {
            val crestX = hingePointX[crestBand] * step
            val crestY = hingePointY[crestBand] * step
            val contour = (if (rtl) 0.0 else width * nx) + foldY * ny - gripDistance + crestX
            lineX = (if (rtl) -nx else nx).toFloat()
            lineY = ny.toFloat()
            lineZ = contour.toFloat()
            lineW = (step * crestBand - crestX).toFloat()
            shadowHeight = crestY.toFloat()
        }

        shadow = Shadow(
            lineX = lineX,
            lineY = lineY,
            lineZ = lineZ,
            lineW = lineW,
            height = shadowHeight,
            coneAxisX = coneAxisX,
            coneAxisY = coneAxisY,
            coneAxisZ = coneAxisZ,
            coneAxisW = coneAxisW,
            coneSourceX = coneSourceX,
            coneSourceY = coneSourceY,
            coneSourceZ = coneSourceZ,
            coneSourceW = coneSourceW,
            coneApexSourceX = coneApexSrcX,
            coneApexSourceY = coneApexSrcY,
            freeEdge = shadowEdge(width, 0.0, width, height),
            topEdge = shadowEdge(0.0, 0.0, width, 0.0),
            bottomEdge = shadowEdge(0.0, height, width, height),
            unfoldedFreeEdge = unfoldedShadowEdge(width, 0.0, width, height),
            unfoldedTopEdge = unfoldedShadowEdge(0.0, 0.0, width, 0.0),
            unfoldedBottomEdge = unfoldedShadowEdge(0.0, height, width, height),
        )

        if (coneActive) {
            var n = clipRay(rect, 4, 0.0, false, polyA)
            emit(polyA, n, true)
            var tan0 = 0.0
            for (band in 0 until 64) {
                val tan1 = tan((band + 1) / 64.0 * coneThetaArc)
                n = clipRay(rect, 4, tan0, true, polyA)
                val m = clipRay(polyA, n, tan1, false, polyB)
                emit(polyB, m, true)
                tan0 = tan1
            }
            n = clipRay(rect, 4, tan0, true, polyA)
            emit(polyA, n, true)
        } else {
            var n = clip(rect, 4, 0.0, false, polyA)
            emit(polyA, n, true)
            for (band in 0 until 64) {
                n = clip(rect, 4, band * step, true, polyA)
                val m = clip(polyA, n, (band + 1) * step, false, polyB)
                emit(polyB, m, true)
            }
            n = clip(rect, 4, 64.0 * step, true, polyA)
            emit(polyA, n, true)
        }
        return count / 6
    }

    companion object {
        const val MAX_FLOATS = 8192

        private val hingePointX = DoubleArray(65)
        private val hingePointY = DoubleArray(65)
        private val hingeTangentX = DoubleArray(65)
        private val hingeTangentY = DoubleArray(65)
        private val crestBand: Int
        private val tailCosine: Double
        private val tailSine: Double
        private val bendEnd: Double
        private val bendEndZ: Double
        val hiddenReturningDisplacement: Float

        init {
            var px = 0.0
            var py = 0.0
            var crest = 32
            var foundCrest = false
            for (band in 0..64) {
                val progress = band / 64.0
                val angle = progress * (64.0 * PI / 65.0) + 0.34 * sin(2.0 * PI * progress)
                val tx = cos(angle)
                val ty = sin(angle)
                hingePointX[band] = px
                hingePointY[band] = py
                hingeTangentX[band] = tx
                hingeTangentY[band] = ty
                if (!foundCrest && tx <= 0.0) {
                    crest = band
                    foundCrest = true
                }
                px += tx
                py += ty
            }
            crestBand = crest
            tailCosine = hingeTangentX[64]
            tailSine = hingeTangentY[64]
            bendEnd = hingePointX[64] / 64.0
            bendEndZ = hingePointY[64] / 64.0
            hiddenReturningDisplacement = (1.0 - tailCosine).toFloat()
        }

        private fun bendLength(distance: Double, horizontal: Double, width: Double, returning: Boolean): Double {
            val bend = min(width * 0.62, distance * 0.95)
            val room = max(0.0, width - horizontal / (1.0 - tailCosine))
            return min(bend, room * 0.95)
        }

        private fun distanceFromFold(displacement: Double, bend: Double): Double =
            (displacement + bend * (bendEnd - tailCosine)) / (1.0 - tailCosine)

        fun dragPose(
            travel: Double,
            lift: Double,
            grabX: Float? = null,
            grabY: Float,
            width: Double,
            height: Double,
            returning: Boolean = false,
        ): Pose {
            val x = if (returning) {
                val hidden = hiddenReturningDisplacement.toDouble()
                val inward = if (grabX != null) 1.0 - grabX.toDouble() - travel / width else hidden * (1.0 - travel / width)
                min(hidden, max(0.0, inward)) * width
            } else {
                val offset = if (grabX != null) 1.0 - grabX.toDouble() else 0.0
                min(width, max(0.0, offset * width + travel))
            }
            val fingerY = min(height, max(0.0, grabY.toDouble() * height + lift))
            if (x <= 0.0) return Pose(0f, 0f, grabY)
            val opening = min(1.0, x / (width * 0.13))
            val tiltGain = opening * opening * (3.0 - 2.0 * opening)
            val direction = if (lift < 0.0) -1.0 else 1.0
            val room = if (lift < 0.0) height - fingerY else fingerY
            val requestedLift = min(room, abs(lift) * tiltGain * tiltGain)
            fun reachesSpine(y: Double): Boolean {
                val distance = hypot(x, y)
                val bend = bendLength(distance, x, width, returning)
                val sourceY = fingerY - direction * y
                val lever = if (lift < 0.0) height - sourceY else sourceY
                return lever * y + distanceFromFold(distance, bend) * distance > x * width
            }
            var allowed = requestedLift
            if (reachesSpine(allowed)) {
                var lower = 0.0
                var upper = allowed
                for (unused in 0 until 18) {
                    val middle = (lower + upper) * 0.5
                    if (reachesSpine(middle)) upper = middle else lower = middle
                }
                allowed = lower
            }
            val y = allowed * direction
            return Pose(
                displacementX = (x / width).toFloat(),
                displacementY = (y / width).toFloat(),
                grabY = ((fingerY - y) / height).toFloat(),
            )
        }
    }
}
