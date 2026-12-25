import Metal
import OSLog
import QuartzCore
import UIKit

/// 64-hinge 3D deformable paper mesh for realistic diagonal corner-peel page curl.
/// Each vertex packs 6 floats: (u, v, x, y, z, shade), where shade >= 1 marks back-facing triangles.
final class PageCurlMesh {
    struct Pose {
        let displacement: SIMD2<Float>
        let grabY: Float
    }

    struct ShadowEdge {
        var crest: SIMD3<Float> = .zero
        var tail: SIMD3<Float> = .zero
        var end: SIMD3<Float> = .zero
    }

    struct Shadow {
        let line: SIMD4<Float>
        let height: Float
        var coneAxis = SIMD4<Float>.zero
        var coneSource = SIMD4<Float>.zero
        var coneApexSource = SIMD2<Float>.zero
        var freeEdge = ShadowEdge()
        var topEdge = ShadowEdge()
        var bottomEdge = ShadowEdge()
        var unfoldedFreeEdge = ShadowEdge()
        var unfoldedTopEdge = ShadowEdge()
        var unfoldedBottomEdge = ShadowEdge()
    }

    static let maxFloats = 8192
    private(set) var vertices = [Float](repeating: 0, count: maxFloats)
    private(set) var count = 0
    private(set) var shadow: Shadow?

    private var rect = [Double](repeating: 0, count: 16)
    private var polyA = [Double](repeating: 0, count: 16)
    private var polyB = [Double](repeating: 0, count: 16)

    private var width = 1.0
    private var height = 1.0
    private var nx = 1.0
    private var ny = 0.0
    private var gripDistance = 0.0
    private var foldY = 0.0
    private var step = 0.0
    private var rtl = false
    private var coneActive = false
    private var coneApex = SIMD2<Double>.zero
    private var coneU = SIMD2<Double>.zero
    private var coneThetaArc = 0.0
    private var coneSinTheta = 0.0
    private var coneCosTheta = 1.0

    private struct Hinge {
        let point: SIMD2<Double>
        let tangent: SIMD2<Double>
    }

    private static let hinges: [Hinge] = {
        var point = SIMD2<Double>.zero
        return (0...64).map { band in
            let progress = Double(band) / 64
            // Spend more of the bend near vertical while keeping a gentle, continuous curve across the sheet.
            let angle = progress * (64 * Double.pi / 65) + 0.34 * sin(2 * Double.pi * progress)
            let tangent = SIMD2(cos(angle), sin(angle))
            let hinge = Hinge(point: point, tangent: tangent)
            point += tangent
            return hinge
        }
    }()
    private static let crestBand = hinges.firstIndex { $0.tangent.x <= 0 } ?? 32
    private static let tailCosine = hinges[64].tangent.x
    private static let tailSine = hinges[64].tangent.y
    private static let bendEnd = hinges[64].point.x / 64
    private static let bendEndZ = hinges[64].point.y / 64
    static let hiddenReturningDisplacement = Float(1 - tailCosine)

    private static func bendLength(distance: Double, horizontal: Double, width: Double, returning: Bool) -> Double {
        let bend = min(width * 0.62, distance * 0.95)
        // Gently tighten the roll as the free edge nears the spine while keeping the sheet 1:1 with the finger.
        let room = max(0, width - horizontal / (1 - tailCosine))
        return min(bend, room * 0.95)
    }

    private static func distanceFromFold(displacement: Double, bend: Double) -> Double {
        (displacement + bend * (bendEnd - tailCosine)) / (1 - tailCosine)
    }

    static func dragPose(
        travel: Double, lift: Double, grabX: Float? = nil, grabY: Float, width: Double, height: Double,
        returning: Bool = false
    ) -> Pose {
        let x: Double
        if returning {
            let hidden = Double(hiddenReturningDisplacement)
            let inward = grabX.map { 1 - Double($0) - travel / width } ?? hidden
            x = min(hidden, max(0, inward)) * width
        } else {
            let offset = grabX.map { 1 - Double($0) } ?? 0
            x = min(width, max(0, offset * width + travel))
        }
        let fingerY = min(height, max(0, Double(grabY) * height + lift))
        guard x > 0 else { return Pose(displacement: .zero, grabY: grabY) }
        // Bring in tilt gradually as the page opens so a small reversal
        // near the edge unwinds the fold back to flat without rotating it.
        let opening = min(1, x / (width * 0.13))
        let tiltGain = opening * opening * (3 - 2 * opening)
        let direction: Double = lift < 0 ? -1 : 1
        let room = lift < 0 ? height - fingerY : fingerY
        let requestedLift = min(room, abs(lift) * tiltGain * tiltGain)
        // Keep both spine corners on the flat side using the actual crease
        // of the current bend. Either sign of tilt is valid.
        func reachesSpine(_ y: Double) -> Bool {
            let distance = hypot(x, y)
            let bend = bendLength(distance: distance, horizontal: x, width: width, returning: returning)
            let sourceY = fingerY - direction * y
            let lever = lift < 0 ? height - sourceY : sourceY
            return lever * y + distanceFromFold(displacement: distance, bend: bend) * distance > x * width
        }
        var allowed = requestedLift
        if reachesSpine(allowed) {
            var lower = 0.0
            var upper = allowed
            for _ in 0..<18 {
                let middle = (lower + upper) * 0.5
                if reachesSpine(middle) { upper = middle } else { lower = middle }
            }
            allowed = lower
        }
        let y = allowed * direction
        return Pose(displacement: SIMD2(Float(x / width), Float(y / width)), grabY: Float((fingerY - y) / height))
    }

    private func signedDistance(_ x: Double, _ y: Double) -> Double {
        (x - width) * nx + (y - foldY) * ny + gripDistance
    }

    private func coneLocal(_ x: Double, _ y: Double) -> (u: Double, v: Double) {
        let dx = x - coneApex.x
        let dy = y - coneApex.y
        return (dx * coneU.x + dy * coneU.y, dx * nx + dy * ny)
    }

    private func clipLinear(
        _ input: [Double], _ size: Int, _ value: (Double, Double) -> Double, _ above: Bool, _ output: inout [Double]
    ) -> Int {
        var outCount = 0
        for i in 0..<size {
            let j = (i + 1) % size
            let ax = input[i * 2], ay = input[i * 2 + 1]
            let bx = input[j * 2], by = input[j * 2 + 1]
            let da = value(ax, ay)
            let db = value(bx, by)
            let ia = above ? da >= 0 : da <= 0
            let ib = above ? db >= 0 : db <= 0
            if ia {
                output[outCount * 2] = ax
                output[outCount * 2 + 1] = ay
                outCount += 1
            }
            if ia != ib {
                let t = da / (da - db)
                output[outCount * 2] = ax + (bx - ax) * t
                output[outCount * 2 + 1] = ay + (by - ay) * t
                outCount += 1
            }
        }
        return outCount
    }

    private func clip(
        _ input: [Double], _ size: Int, _ edge: Double, _ above: Bool, _ output: inout [Double]
    ) -> Int {
        clipLinear(input, size, { signedDistance($0, $1) - edge }, above, &output)
    }

    private func clipRay(
        _ input: [Double], _ size: Int, _ tanBeta: Double, _ above: Bool, _ output: inout [Double]
    ) -> Int {
        clipLinear(input, size, { x, y in
            let local = coneLocal(x, y)
            return local.v - tanBeta * local.u
        }, above, &output)
    }

    private func appendVertex(_ x: Double, _ y: Double, _ deform: Bool) {
        let point: SIMD3<Double>
        let shade: Float
        if deform {
            let projected = projectWithProgress(x, y)
            point = projected.point
            shade = projected.progress > 0 ? Float(max(0, 0.25 - abs(0.25 - min(1, projected.progress) * 0.5))) : 0
        } else {
            point = SIMD3(rtl ? width - x : x, y, 0)
            shade = 0
        }
        vertices[count] = Float((rtl ? width - x : x) / width)
        vertices[count + 1] = Float(y / height)
        vertices[count + 2] = Float(point.x)
        vertices[count + 3] = Float(point.y)
        vertices[count + 4] = Float(point.z)
        vertices[count + 5] = shade
        count += 6
    }

    private func evalHinge(_ progress: Double) -> SIMD2<Double> {
        let scaled = min(64, max(0, progress * 64))
        let band = min(64, Int(floor(scaled + 1e-7)))
        let hinge = Self.hinges[band]
        return (hinge.point + hinge.tangent * (scaled - Double(band))) / 64
    }

    private func projectWithProgress(_ x: Double, _ y: Double) -> (point: SIMD3<Double>, progress: Double) {
        var point = SIMD3(x, y, 0)
        var progress = 0.0
        if coneActive {
            let local = coneLocal(x, y)
            if local.v > 0, local.u > 1e-6 {
                let radius = hypot(local.u, local.v)
                let beta = atan2(local.v, local.u)
                progress = beta / coneThetaArc
                let localBend = radius * coneThetaArc
                let vn: Double
                let zn: Double
                let un: Double
                if beta <= coneThetaArc {
                    let h = evalHinge(progress)
                    vn = localBend * h.x
                    zn = localBend * h.y * coneCosTheta
                    un = radius - localBend * h.y * coneSinTheta
                } else {
                    let ds = radius * (beta - coneThetaArc)
                    vn = localBend * Self.bendEnd + ds * Self.tailCosine
                    zn = (localBend * Self.bendEndZ + ds * Self.tailSine) * coneCosTheta
                    un = radius - (localBend * Self.bendEndZ + ds * Self.tailSine) * coneSinTheta
                }
                point = SIMD3(
                    coneApex.x + un * coneU.x + vn * nx,
                    coneApex.y + un * coneU.y + vn * ny,
                    zn
                )
            }
        } else {
            let distance = signedDistance(x, y)
            if distance > 0 {
                if step > 1e-9 {
                    progress = distance / (step * 64)
                    let band = min(64, Int(floor(distance / step + 1e-7)))
                    let hinge = Self.hinges[band]
                    let bent = hinge.point * step + hinge.tangent * (distance - Double(band) * step)
                    let offset = distance - bent.x
                    point = SIMD3(x - offset * nx, y - offset * ny, bent.y)
                } else {
                    progress = 1.0
                    let offset = distance * (1 - Self.tailCosine)
                    point = SIMD3(x - offset * nx, y - offset * ny, distance * Self.tailSine)
                }
            }
        }
        if rtl { point.x = width - point.x }
        return (point, progress)
    }

    private func emit(_ polygon: [Double], _ size: Int, _ deform: Bool) {
        guard size >= 3 else { return }
        for i in 1..<(size - 1) {
            appendVertex(polygon[0], polygon[1], deform)
            appendVertex(polygon[i * 2], polygon[i * 2 + 1], deform)
            appendVertex(polygon[(i + 1) * 2], polygon[(i + 1) * 2 + 1], deform)
            let base = count - 18
            let ax = vertices[base + 2], ay = vertices[base + 3]
            let bx = vertices[base + 8], by = vertices[base + 9]
            let cx = vertices[base + 14], cy = vertices[base + 15]
            let area = ((bx - ax) * (cy - ay) - (by - ay) * (cx - ax)) * (rtl ? -1.0 : 1.0)
            if area < 0 {
                vertices[base + 5] += 1.0
                vertices[base + 11] += 1.0
                vertices[base + 17] += 1.0
            }
        }
    }

    private func edgeProgress(_ p: SIMD2<Double>) -> Double {
        let totalBend = max(1e-6, step * 64)
        if coneActive {
            let local = coneLocal(p.x, p.y)
            guard local.v > 0, local.u > 1e-6 else { return local.v / totalBend }
            return atan2(local.v, local.u) / coneThetaArc
        }
        return signedDistance(p.x, p.y) / totalBend
    }

    private func edgePoint(from a: SIMD2<Double>, to b: SIMD2<Double>, atProgress target: Double) -> SIMD3<Float> {
        if coneActive {
            let tanBeta = target <= 0 ? 0.0 : tan(min(1.45, target * coneThetaArc))
            let la = coneLocal(a.x, a.y)
            let lb = coneLocal(b.x, b.y)
            let fa = la.v - tanBeta * la.u
            let fb = lb.v - tanBeta * lb.u
            let denom = fa - fb
            let t = abs(denom) > 1e-9 ? min(1, max(0, fa / denom)) : 0
            let source = a + (b - a) * t
            return SIMD3<Float>(projectWithProgress(source.x, source.y).point)
        }
        let da = signedDistance(a.x, a.y)
        let db = signedDistance(b.x, b.y)
        let targetDist = target * step * 64
        let denom = db - da
        let t = abs(denom) > 1e-9 ? min(1, max(0, (targetDist - da) / denom)) : 0
        let source = a + (b - a) * t
        return SIMD3<Float>(projectWithProgress(source.x, source.y).point)
    }

    private func shadowEdge(from a: SIMD2<Double>, to b: SIMD2<Double>) -> ShadowEdge {
        let pA = edgeProgress(a)
        let pB = edgeProgress(b)
        let lower = min(pA, pB)
        let upper = max(pA, pB)
        let crestFrac = Double(Self.crestBand) / 64
        // The unfolded side has its own contact shadow. Only the turned-over rim casts this soft edge shadow.
        guard upper > crestFrac else { return ShadowEdge() }
        guard upper - lower > 1e-6 else {
            let start = SIMD3<Float>(projectWithProgress(a.x, a.y).point)
            let end = SIMD3<Float>(projectWithProgress(b.x, b.y).point)
            return ShadowEdge(crest: start, tail: end, end: end)
        }
        let origin = pA < pB ? a : b
        let far = pA < pB ? b : a
        let crestPt = lower >= crestFrac ? SIMD3<Float>(projectWithProgress(origin.x, origin.y).point) : edgePoint(from: origin, to: far, atProgress: crestFrac)
        let tailPt: SIMD3<Float>
        if upper <= 1.0 {
            tailPt = SIMD3<Float>(projectWithProgress(far.x, far.y).point)
        } else if lower >= 1.0 {
            tailPt = SIMD3<Float>(projectWithProgress(origin.x, origin.y).point)
        } else {
            tailPt = edgePoint(from: origin, to: far, atProgress: 1.0)
        }
        let endPt = SIMD3<Float>(projectWithProgress(far.x, far.y).point)
        return ShadowEdge(crest: crestPt, tail: tailPt, end: endPt)
    }

    private func unfoldedShadowEdge(from a: SIMD2<Double>, to b: SIMD2<Double>) -> ShadowEdge {
        let pA = edgeProgress(a)
        let pB = edgeProgress(b)
        let lower = min(pA, pB)
        let upper = max(pA, pB)
        let crestFrac = Double(Self.crestBand) / 64
        // Carry the crease contact shadow smoothly along the rising front edge down to the flat sheet.
        guard upper > 0, lower < crestFrac else { return ShadowEdge() }
        guard upper - lower > 1e-6 else {
            let start = SIMD3<Float>(projectWithProgress(a.x, a.y).point)
            let end = SIMD3<Float>(projectWithProgress(b.x, b.y).point)
            return ShadowEdge(crest: start, tail: (start + end) * 0.5, end: end)
        }
        let origin = pA < pB ? a : b
        let far = pA < pB ? b : a
        let s0 = max(lower, 0)
        let s1 = min(upper, crestFrac)
        let p0 = lower >= 0 ? SIMD3<Float>(projectWithProgress(origin.x, origin.y).point) : edgePoint(from: origin, to: far, atProgress: s0)
        let p1 = edgePoint(from: origin, to: far, atProgress: (s0 + s1) * 0.5)
        let p2 = upper <= crestFrac ? SIMD3<Float>(projectWithProgress(far.x, far.y).point) : edgePoint(from: origin, to: far, atProgress: s1)
        return ShadowEdge(crest: p0, tail: p1, end: p2)
    }

    @discardableResult
    func build(
        width w: Int, height h: Int, displacement: SIMD2<Float>, grabY: Float,
        mirrored: Bool, returning: Bool = false
    ) -> Int {
        width = Double(max(w, 1))
        height = Double(max(h, 1))
        rtl = mirrored
        count = 0
        shadow = nil

        rect[0] = 0; rect[1] = 0
        rect[2] = width; rect[3] = 0
        rect[4] = width; rect[5] = height
        rect[6] = 0; rect[7] = height

        if displacement.x >= Self.hiddenReturningDisplacement { return 0 }
        let x = Double(displacement.x) * width
        let y = Double(displacement.y) * width
        let distance = hypot(x, y)
        if distance < 1e-6 {
            emit(rect, 4, false)
            return count / 6
        }
        nx = x / distance
        ny = -y / distance
        foldY = Double(grabY) * height
        let bend = Self.bendLength(distance: distance, horizontal: x, width: width, returning: returning)
        step = bend / 64
        gripDistance = Self.distanceFromFold(displacement: distance, bend: bend)

        // Activate a developable cone when tilted so the wide end opens into a full curved mouth
        // while the narrow end tapers cleanly. Pure horizontal drags smoothly degrade to a cylinder.
        coneActive = false
        if abs(ny) > 1e-4, bend > 1e-3 {
            let p0 = SIMD2(width - gripDistance * nx, foldY - gripDistance * ny)
            let tangent = SIMD2(-ny, nx)
            let apexSign: Double = ny < 0 ? 1.0 : -1.0
            let uDir = -apexSign * tangent
            let desiredSin = min(0.05, abs(ny) * 0.14)
            let u0 = -p0.x * uDir.x - p0.y * uDir.y
            let u1 = (width - p0.x) * uDir.x - p0.y * uDir.y
            let u2 = -p0.x * uDir.x + (height - p0.y) * uDir.y
            let u3 = (width - p0.x) * uDir.x + (height - p0.y) * uDir.y
            let minCornerU = min(min(u0, u1), min(u2, u3))
            let apexDist = max(bend / (Double.pi * max(1e-5, desiredSin)), -minCornerU + width * 1.2)
            let thetaArc = bend / apexDist
            if thetaArc > 1e-4, thetaArc < 1.25 {
                coneActive = true
                coneU = uDir
                coneApex = p0 - apexDist * uDir
                coneThetaArc = thetaArc
                coneSinTheta = min(0.06, thetaArc / Double.pi)
                coneCosTheta = sqrt(max(0, 1.0 - coneSinTheta * coneSinTheta))

                // Refine gripDistance along the fold normal so the conical free edge still meets the finger
                // at fingerY = foldY + y without pulling either spine corner off the flat sheet.
                let fingerY = foldY + y
                let targetX = width - x
                let maxSpineGrip = min(width * nx + foldY * ny, width * nx - (height - foldY) * ny)
                if fingerY >= 0, fingerY <= height, maxSpineGrip >= gripDistance - 1e-6 {
                    let savedRtl = rtl
                    rtl = false
                    func freeEdgeX(atGrip g: Double) -> Double {
                        coneApex = SIMD2(width - g * nx, foldY - g * ny) - apexDist * uDir
                        var loY = 0.0
                        var hiY = height
                        let yLo = projectWithProgress(width, loY).point.y
                        let yHi = projectWithProgress(width, hiY).point.y
                        let increasing = yHi >= yLo
                        for _ in 0..<10 {
                            let midY = 0.5 * (loY + hiY)
                            let ym = projectWithProgress(width, midY).point.y
                            if (ym < fingerY) == increasing { loY = midY } else { hiY = midY }
                        }
                        return projectWithProgress(width, 0.5 * (loY + hiY)).point.x
                    }
                    var loG = max(0, gripDistance - width * 0.06)
                    var hiG = max(gripDistance, min(maxSpineGrip, gripDistance + width * 0.06))
                    for _ in 0..<8 {
                        let midG = 0.5 * (loG + hiG)
                        if freeEdgeX(atGrip: midG) > targetX { loG = midG } else { hiG = midG }
                    }
                    gripDistance = 0.5 * (loG + hiG)
                    coneApex = SIMD2(width - gripDistance * nx, foldY - gripDistance * ny) - apexDist * uDir
                    rtl = savedRtl
                }
            }
        }

        let shadowLine: SIMD4<Float>
        let shadowHeight: Float
        var coneAxis = SIMD4<Float>.zero
        var coneSource = SIMD4<Float>.zero
        var coneApexSource = SIMD2<Float>.zero
        if coneActive {
            let crestFrac = Double(Self.crestBand) / 64
            let betaCrest = crestFrac * coneThetaArc
            let hxCrest = Self.hinges[Self.crestBand].point.x / 64
            let hzCrest = Self.hinges[Self.crestBand].point.y / 64
            let uc = 1.0 - coneThetaArc * hzCrest * coneSinTheta
            let vc = coneThetaArc * hxCrest
            let zc = coneThetaArc * hzCrest * coneCosTheta
            let rawDir = SIMD2(uc * coneU.x + vc * nx, uc * coneU.y + vc * ny)
            let dirLen = max(1e-6, hypot(rawDir.x, rawDir.y))
            let dir = rawDir / dirLen
            var normal = SIMD2(-dir.y, dir.x)
            if normal.x * nx + normal.y * ny < 0 { normal = -normal }
            let screenApex = SIMD2(rtl ? width - coneApex.x : coneApex.x, coneApex.y)
            let screenNormal = SIMD2(rtl ? -normal.x : normal.x, normal.y)
            let screenDir = SIMD2(rtl ? -dir.x : dir.x, dir.y)
            let contour = screenApex.x * screenNormal.x + screenApex.y * screenNormal.y
            let refR = hypot(width - gripDistance * nx - coneApex.x, foldY - gripDistance * ny - coneApex.y)
            shadowLine = SIMD4(Float(screenNormal.x), Float(screenNormal.y), Float(contour), 0)
            shadowHeight = Float(refR * zc)
            coneAxis = SIMD4(Float(screenApex.x), Float(screenApex.y), Float(screenDir.x / dirLen), Float(screenDir.y / dirLen))
            let srcDir = SIMD2(
                cos(betaCrest) * coneU.x + sin(betaCrest) * nx,
                cos(betaCrest) * coneU.y + sin(betaCrest) * ny
            )
            coneSource = SIMD4(Float(srcDir.x), Float(srcDir.y), Float(zc), 1.0)
            coneApexSource = SIMD2(Float(coneApex.x), Float(coneApex.y))
        } else {
            // The vertical tangent marks the visible roll edge and maps back to the source sheet for clipping.
            let crest = Self.hinges[Self.crestBand].point * step
            let contour = (rtl ? 0 : width * nx) + foldY * ny - gripDistance + crest.x
            shadowLine = SIMD4(Float(rtl ? -nx : nx), Float(ny), Float(contour), Float(step * Double(Self.crestBand) - crest.x))
            shadowHeight = Float(crest.y)
        }
        shadow = Shadow(
            line: shadowLine,
            height: shadowHeight,
            coneAxis: coneAxis,
            coneSource: coneSource,
            coneApexSource: coneApexSource,
            freeEdge: shadowEdge(from: SIMD2(width, 0), to: SIMD2(width, height)),
            topEdge: shadowEdge(from: .zero, to: SIMD2(width, 0)),
            bottomEdge: shadowEdge(from: SIMD2(0, height), to: SIMD2(width, height)),
            unfoldedFreeEdge: unfoldedShadowEdge(from: SIMD2(width, 0), to: SIMD2(width, height)),
            unfoldedTopEdge: unfoldedShadowEdge(from: .zero, to: SIMD2(width, 0)),
            unfoldedBottomEdge: unfoldedShadowEdge(from: SIMD2(0, height), to: SIMD2(width, height))
        )

        if coneActive {
            var n = clipRay(rect, 4, 0.0, false, &polyA)
            emit(polyA, n, true)
            var tan0 = 0.0
            for band in 0..<64 {
                let tan1 = tan(Double(band + 1) / 64 * coneThetaArc)
                n = clipRay(rect, 4, tan0, true, &polyA)
                let m = clipRay(polyA, n, tan1, false, &polyB)
                emit(polyB, m, true)
                tan0 = tan1
            }
            n = clipRay(rect, 4, tan0, true, &polyA)
            emit(polyA, n, true)
        } else {
            var n = clip(rect, 4, 0.0, false, &polyA)
            emit(polyA, n, true)
            for band in 0..<64 {
                n = clip(rect, 4, Double(band) * step, true, &polyA)
                let m = clip(polyA, n, Double(band + 1) * step, false, &polyB)
                emit(polyB, m, true)
            }
            n = clip(rect, 4, 64.0 * step, true, &polyA)
            emit(polyA, n, true)
        }
        return count / 6
    }
}

/// Coalesces finger updates into one Metal pose per display refresh.
@MainActor
final class PageCurlMetalView: UIView {
    private struct GPU {
        let device: MTLDevice
        let queue: MTLCommandQueue
        let pipeline: MTLRenderPipelineState
        let depthState: MTLDepthStencilState
        let nearest: MTLSamplerState
        let linear: MTLSamplerState
    }

    private struct FragmentParams {
        var pageSize: SIMD2<Float>
        var isDark: Float
        var shadowHeight: Float
        var paperBackColor: SIMD4<Float>
        var shadowLine: SIMD4<Float>
        var coneAxis: SIMD4<Float>
        var coneSource: SIMD4<Float>
        var coneApexSource: SIMD2<Float>
        var conePadding: SIMD2<Float>
        var freeEdge: PageCurlMesh.ShadowEdge
        var topEdge: PageCurlMesh.ShadowEdge
        var bottomEdge: PageCurlMesh.ShadowEdge
        var unfoldedFreeEdge: PageCurlMesh.ShadowEdge
        var unfoldedTopEdge: PageCurlMesh.ShadowEdge
        var unfoldedBottomEdge: PageCurlMesh.ShadowEdge
    }

    private struct ActiveAnimation {
        let commit: Bool
        let startTime: CFTimeInterval
        let duration: CFTimeInterval
        let fromDisplacement: SIMD2<Float>
        let toDisplacement: SIMD2<Float>
        let completion: () -> Void
    }

    private static var sharedGPU: GPU?

    override class var layerClass: AnyClass { CAMetalLayer.self }
    private var metalLayer: CAMetalLayer { layer as! CAMetalLayer }

    private var gpu: GPU?
    private let mesh = PageCurlMesh()
    private var baseVertexBuffers: [MTLBuffer] = []
    private var sheetVertexBuffers: [MTLBuffer] = []
    private let frameSlots = DispatchSemaphore(value: 2)
    private var bufferIndex = 0
    private var depthTexture: MTLTexture?
    private var pixelsWide = 0
    private var pixelsHigh = 0

    private var baseTexture: MTLTexture?
    private var sheetTexture: MTLTexture?
    private var mirrored = false
    private var returning = false
    private var displacement = SIMD2<Float>.zero
    private var grabY: Float = 0.72
    private var paperBackColor = SIMD4<Float>(0.92, 0.91, 0.88, 1.0)
    private var isDarkTheme = false

    private var displayLink: CADisplayLink?
    private var activeAnimation: ActiveAnimation?
    private var needsDraw = false

    var isMetalAvailable: Bool { gpu != nil && baseVertexBuffers.count == 3 && sheetVertexBuffers.count == 3 }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isOpaque = false
        backgroundColor = .clear
        isUserInteractionEnabled = false
        alpha = 0

        metalLayer.pixelFormat = .bgra8Unorm
        metalLayer.isOpaque = false
    }

    func setEnabled(_ enabled: Bool) {
        guard enabled else {
            stopAndClear()
            depthTexture = nil
            baseVertexBuffers.removeAll()
            sheetVertexBuffers.removeAll()
            metalLayer.device = nil
            gpu = nil
            return
        }
        guard let gpu = Self.obtainGPU() else { return }
        let length = PageCurlMesh.maxFloats * MemoryLayout<Float>.stride
        let baseBuffers = (0..<3).compactMap { _ in gpu.device.makeBuffer(length: length, options: .storageModeShared) }
        let sheetBuffers = (0..<3).compactMap { _ in gpu.device.makeBuffer(length: length, options: .storageModeShared) }
        guard baseBuffers.count == 3, sheetBuffers.count == 3 else { return }
        self.gpu = gpu
        baseVertexBuffers = baseBuffers
        sheetVertexBuffers = sheetBuffers
        metalLayer.device = gpu.device
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    private static func obtainGPU() -> GPU? {
        if let sharedGPU { return sharedGPU }
        let log = BookDockLog.reader
        guard let device = MTLCreateSystemDefaultDevice(),
              let queue = device.makeCommandQueue() else {
            log.error("PageCurl Metal device unavailable")
            return nil
        }
        do {
            let library = try device.makeLibrary(source: shaderSource, options: nil)
            guard let vertexFunc = library.makeFunction(name: "paperVertex"),
                  let fragmentFunc = library.makeFunction(name: "paperFragment") else {
                log.error("PageCurl Metal shader entry points missing")
                return nil
            }
            let descriptor = MTLRenderPipelineDescriptor()
            descriptor.vertexFunction = vertexFunc
            descriptor.fragmentFunction = fragmentFunc
            descriptor.depthAttachmentPixelFormat = .depth32Float
            let color = descriptor.colorAttachments[0]!
            color.pixelFormat = .bgra8Unorm
            color.isBlendingEnabled = true
            // Snapshot textures and the layer both use premultiplied alpha.
            color.sourceRGBBlendFactor = .one
            color.destinationRGBBlendFactor = .oneMinusSourceAlpha
            color.sourceAlphaBlendFactor = .one
            color.destinationAlphaBlendFactor = .oneMinusSourceAlpha

            let depthDescriptor = MTLDepthStencilDescriptor()
            depthDescriptor.depthCompareFunction = .lessEqual
            depthDescriptor.isDepthWriteEnabled = true

            func makeSampler(_ filter: MTLSamplerMinMagFilter) -> MTLSamplerState? {
                let d = MTLSamplerDescriptor()
                d.minFilter = filter
                d.magFilter = filter
                d.sAddressMode = .clampToEdge
                d.tAddressMode = .clampToEdge
                return device.makeSamplerState(descriptor: d)
            }

            guard let depthState = device.makeDepthStencilState(descriptor: depthDescriptor),
                  let nearest = makeSampler(.nearest),
                  let linear = makeSampler(.linear) else {
                log.error("PageCurl Metal state creation failed")
                return nil
            }

            let created = GPU(
                device: device,
                queue: queue,
                pipeline: try device.makeRenderPipelineState(descriptor: descriptor),
                depthState: depthState,
                nearest: nearest,
                linear: linear
            )
            sharedGPU = created
            return created
        } catch {
            log.error("PageCurl Metal compile failed: \(error.localizedDescription, privacy: .public)")
            return nil
        }
    }

    private func syncDrawableSize() {
        guard let gpu else { return }
        let scale = window?.screen.scale ?? UIScreen.main.scale
        contentScaleFactor = scale
        metalLayer.contentsScale = scale
        let wide = Int((bounds.width * scale).rounded())
        let high = Int((bounds.height * scale).rounded())
        guard wide > 0, high > 0, (depthTexture == nil || wide != pixelsWide || high != pixelsHigh) else { return }
        pixelsWide = wide
        pixelsHigh = high
        metalLayer.drawableSize = CGSize(width: wide, height: high)
        let desc = MTLTextureDescriptor.texture2DDescriptor(
            pixelFormat: .depth32Float, width: wide, height: high, mipmapped: false
        )
        desc.usage = .renderTarget
        desc.storageMode = .private
        depthTexture = gpu.device.makeTexture(descriptor: desc)
    }

    func configureTheme(backgroundColor: UIColor?) {
        var r: CGFloat = 0.95
        var g: CGFloat = 0.95
        var b: CGFloat = 0.94
        var a: CGFloat = 1.0
        if let bg = backgroundColor?.resolvedColor(with: traitCollection) {
            bg.getRed(&r, green: &g, blue: &b, alpha: &a)
        }
        let luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b
        isDarkTheme = luminance < 0.45
        if isDarkTheme {
            paperBackColor = SIMD4<Float>(
                Float(min(1.0, r + 0.012)),
                Float(min(1.0, g + 0.012)),
                Float(min(1.0, b + 0.012)),
                1.0
            )
        } else {
            paperBackColor = SIMD4<Float>(
                Float(max(0.0, r * 0.998)),
                Float(max(0.0, g * 0.998)),
                Float(max(0.0, b * 0.996)),
                1.0
            )
        }
    }

    func makeTextureAsync(from image: CGImage) async -> MTLTexture? {
        guard let device = gpu?.device else { return nil }
        return await Task.detached(priority: .userInitiated) {
            Self.makeTexture(from: image, device: device)
        }.value
    }

    private nonisolated static func makeTexture(from image: CGImage, device: MTLDevice) -> MTLTexture? {
        let width = image.width
        let height = image.height
        guard width > 0, height > 0 else { return nil }
        let bytesPerRow = width * 4
        guard let ctx = CGContext(
            data: nil,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: bytesPerRow,
            space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue
        ), let pixels = ctx.data else {
            return nil
        }
        ctx.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))

        let desc = MTLTextureDescriptor.texture2DDescriptor(
            pixelFormat: .bgra8Unorm, width: width, height: height, mipmapped: false
        )
        desc.usage = .shaderRead
        desc.storageMode = .shared
        guard let texture = device.makeTexture(descriptor: desc) else { return nil }
        texture.replace(
            region: MTLRegionMake2D(0, 0, width, height),
            mipmapLevel: 0,
            withBytes: pixels,
            bytesPerRow: ctx.bytesPerRow
        )
        return texture
    }

    private func ensureDisplayLink() {
        if let displayLink {
            displayLink.isPaused = false
            return
        }
        let link = CADisplayLink(target: self, selector: #selector(onDisplayRefresh(_:)))
        link.preferredFrameRateRange = CAFrameRateRange(minimum: 60, maximum: 120, preferred: 120)
        link.add(to: .main, forMode: .common)
        displayLink = link
    }

    private func stopDisplayLink() {
        displayLink?.invalidate()
        displayLink = nil
        activeAnimation = nil
        needsDraw = false
    }

    func startScene(
        current: MTLTexture,
        adjacent: MTLTexture,
        mirrored: Bool,
        returning: Bool,
        pose: PageCurlMesh.Pose
    ) {
        activeAnimation = nil
        self.sheetTexture = returning ? adjacent : current
        self.baseTexture = returning ? current : adjacent
        self.mirrored = mirrored
        self.returning = returning
        displacement = pose.displacement
        grabY = min(max(pose.grabY, 0), 1)
        syncDrawableSize()
        needsDraw = !render()
        if needsDraw { ensureDisplayLink() }
    }

    /// O(1) touch-move update: records the pose and lets CADisplayLink render at the next vsync.
    func updatePose(_ pose: PageCurlMesh.Pose) {
        displacement = pose.displacement
        grabY = min(max(pose.grabY, 0), 1)
        needsDraw = true
        ensureDisplayLink()
    }

    func animateTo(
        commit: Bool,
        duration: CFTimeInterval,
        completion: @escaping () -> Void
    ) {
        syncDrawableSize()
        let endpoint: Float = returning ? (commit ? 0 : PageCurlMesh.hiddenReturningDisplacement) : (commit ? 2 : 0)
        activeAnimation = ActiveAnimation(
            commit: commit,
            startTime: CACurrentMediaTime(),
            duration: max(0.08, duration),
            fromDisplacement: displacement,
            toDisplacement: SIMD2(endpoint, 0),
            completion: completion
        )
        needsDraw = true
        ensureDisplayLink()
    }

    @objc private func onDisplayRefresh(_ link: CADisplayLink) {
        if let anim = activeAnimation {
            let elapsed = CACurrentMediaTime() - anim.startTime
            let rawT = min(1.0, max(0.0, elapsed / anim.duration))
            let t = Float(anim.commit
                ? 1.0 - pow(1.0 - rawT, 2.4)
                : 1.0 - pow(1.0 - rawT, 2.2))
            displacement = anim.fromDisplacement + (anim.toDisplacement - anim.fromDisplacement) * t
            let drewFrame = render()
            needsDraw = !drewFrame
            if rawT >= 1.0 && (drewFrame || elapsed > anim.duration + 0.08) {
                let finish = anim.completion
                stopDisplayLink()
                finish()
            }
            return
        }

        if needsDraw {
            needsDraw = !render()
        }
        if !needsDraw { link.isPaused = true }
    }

    func stopAndClear() {
        stopDisplayLink()
        alpha = 0
        sheetTexture = nil
        baseTexture = nil
    }

    private func render() -> Bool {
        guard let gpu,
              let depthTexture,
              let baseTexture,
              let sheetTexture,
              isMetalAvailable,
              pixelsWide > 0,
              pixelsHigh > 0,
              frameSlots.wait(timeout: .now()) == .success else {
            return false
        }
        let isFirstFrame = alpha == 0
        metalLayer.presentsWithTransaction = isFirstFrame
        guard let drawable = metalLayer.nextDrawable() else {
            frameSlots.signal()
            return false
        }

        let pass = MTLRenderPassDescriptor()
        pass.colorAttachments[0].texture = drawable.texture
        pass.colorAttachments[0].loadAction = .clear
        pass.colorAttachments[0].clearColor = MTLClearColor(red: 0, green: 0, blue: 0, alpha: 0)
        pass.colorAttachments[0].storeAction = .store
        pass.depthAttachment.texture = depthTexture
        pass.depthAttachment.loadAction = .clear
        pass.depthAttachment.clearDepth = 1.0
        pass.depthAttachment.storeAction = .dontCare

        guard let commands = gpu.queue.makeCommandBuffer(),
              let encoder = commands.makeRenderCommandEncoder(descriptor: pass) else {
            frameSlots.signal()
            return false
        }
        let slot = bufferIndex
        bufferIndex = (bufferIndex + 1) % baseVertexBuffers.count

        encoder.setRenderPipelineState(gpu.pipeline)
        encoder.setDepthStencilState(gpu.depthState)

        var page = SIMD2<Float>(Float(pixelsWide), Float(pixelsHigh))
        encoder.setVertexBytes(&page, length: MemoryLayout<SIMD2<Float>>.size, index: 1)

        let sheetBuffer = sheetVertexBuffers[slot]
        let sheetVertexCount = uploadMesh(
            to: sheetBuffer, displacement: displacement, grab: grabY, returning: returning
        )
        let shadow = mesh.shadow
        let baseBuffer = baseVertexBuffers[slot]
        let baseVertexCount = uploadMesh(to: baseBuffer, displacement: .zero, grab: 0.5, returning: false)
        drawMesh(
            encoder: encoder, gpu: gpu, vertexBuffer: baseBuffer, texture: baseTexture,
            vertexCount: baseVertexCount, flat: true, shadow: shadow
        )
        if sheetVertexCount > 0 {
            drawMesh(
                encoder: encoder, gpu: gpu, vertexBuffer: sheetBuffer, texture: sheetTexture,
                vertexCount: sheetVertexCount, flat: displacement == .zero, shadow: shadow
            )
        }

        encoder.endEncoding()
        commands.addCompletedHandler { [frameSlots] _ in frameSlots.signal() }
        if isFirstFrame {
            // Reveal the sheet in the same transaction that presents its first
            // frame, so Core Animation cannot show the previous turn's pixels.
            commands.commit()
            commands.waitUntilScheduled()
            drawable.present()
            alpha = 1
        } else {
            commands.present(drawable)
            commands.commit()
        }
        return true
    }

    private func uploadMesh(to vertexBuffer: MTLBuffer, displacement: SIMD2<Float>, grab: Float, returning: Bool) -> Int {
        let vertexCount = mesh.build(
            width: pixelsWide,
            height: pixelsHigh,
            displacement: displacement,
            grabY: grab,
            mirrored: mirrored,
            returning: returning
        )
        guard vertexCount > 0 else { return 0 }
        let byteCount = mesh.count * MemoryLayout<Float>.stride
        mesh.vertices.withUnsafeBytes { raw in
            guard let src = raw.baseAddress else { return }
            memcpy(vertexBuffer.contents(), src, byteCount)
        }
        return vertexCount
    }

    private func drawMesh(
        encoder: MTLRenderCommandEncoder, gpu: GPU, vertexBuffer: MTLBuffer, texture: MTLTexture,
        vertexCount: Int, flat: Bool, shadow: PageCurlMesh.Shadow? = nil
    ) {
        var params = FragmentParams(
            pageSize: SIMD2<Float>(Float(pixelsWide), Float(pixelsHigh)),
            isDark: isDarkTheme ? 1.0 : 0.0,
            shadowHeight: flat ? shadow?.height ?? 0 : 0,
            paperBackColor: paperBackColor,
            shadowLine: shadow?.line ?? .zero,
            coneAxis: shadow?.coneAxis ?? .zero,
            coneSource: shadow?.coneSource ?? .zero,
            coneApexSource: shadow?.coneApexSource ?? .zero,
            conePadding: .zero,
            freeEdge: shadow?.freeEdge ?? PageCurlMesh.ShadowEdge(),
            topEdge: shadow?.topEdge ?? PageCurlMesh.ShadowEdge(),
            bottomEdge: shadow?.bottomEdge ?? PageCurlMesh.ShadowEdge(),
            unfoldedFreeEdge: shadow?.unfoldedFreeEdge ?? PageCurlMesh.ShadowEdge(),
            unfoldedTopEdge: shadow?.unfoldedTopEdge ?? PageCurlMesh.ShadowEdge(),
            unfoldedBottomEdge: shadow?.unfoldedBottomEdge ?? PageCurlMesh.ShadowEdge()
        )
        encoder.setVertexBuffer(vertexBuffer, offset: 0, index: 0)
        encoder.setFragmentBytes(&params, length: MemoryLayout<FragmentParams>.stride, index: 0)
        encoder.setFragmentTexture(texture, index: 0)
        encoder.setFragmentSamplerState(flat ? gpu.nearest : gpu.linear, index: 0)
        encoder.drawPrimitives(type: .triangle, vertexStart: 0, vertexCount: vertexCount)
    }

    private static let shaderSource = """
    #include <metal_stdlib>
    using namespace metal;

    struct PaperOut {
        float4 position [[position]];
        float2 uv;
        float shade;
        float height;
    };

    struct ShadowEdge {
        float3 crest;
        float3 tail;
        float3 end;
    };

    struct FragmentParams {
        float2 pageSize;
        float isDark;
        float shadowHeight;
        float4 paperBackColor;
        float4 shadowLine;
        float4 coneAxis;
        float4 coneSource;
        float2 coneApexSource;
        float2 conePadding;
        ShadowEdge freeEdge;
        ShadowEdge topEdge;
        ShadowEdge bottomEdge;
        ShadowEdge unfoldedFreeEdge;
        ShadowEdge unfoldedTopEdge;
        ShadowEdge unfoldedBottomEdge;
    };

    float paperShadowFalloff(float distance, float spread, float contactWeight, float softnessPower) {
        float t = 1.0 - smoothstep(0.0, spread, distance);
        float soft = pow(max(t, 0.0), softnessPower);
        float contact = 1.0 - smoothstep(0.0, spread * 0.34, distance);
        return mix(soft, contact, contactWeight);
    }

    float paperEdgeSegmentShadow(
        float3 start, float3 end, float2 point, float receiverHeight, float pageWidth, bool taperStart
    ) {
        float2 segment = end.xy - start.xy;
        float lengthSquared = dot(segment, segment);
        float maxSpread = pageWidth * 0.105;
        if (lengthSquared < 1.0
            || any(point < min(start.xy, end.xy) - maxSpread)
            || any(point > max(start.xy, end.xy) + maxSpread)) return 0.0;

        float t = clamp(dot(point - start.xy, segment) / lengthSquared, 0.0, 1.0);
        float heightGap = mix(start.z, end.z, t) - receiverHeight;
        if (heightGap <= 0.0) return 0.0;
        float lift = clamp(heightGap / (pageWidth * 0.14), 0.0, 1.0);
        float spread = mix(pageWidth * 0.012, maxSpread, lift);
        float contactWeight = mix(0.32, 0.08, lift);
        float strength = mix(0.185, 0.125, lift) * smoothstep(0.0, pageWidth * 0.010, heightGap);
        if (taperStart && (end.z - start.z) > pageWidth * 0.002) {
            float startTaper = smoothstep(0.0, 0.45, t);
            spread *= mix(0.28, 1.0, startTaper);
            strength *= mix(0.18, 1.0, startTaper);
        }
        float distance = length(point - (start.xy + t * segment));
        return paperShadowFalloff(distance, spread, contactWeight, 1.60) * strength * smoothstep(0.0, spread * 0.55, sqrt(lengthSquared));
    }

    float paperEdgeShadow(ShadowEdge edge, float2 point, float receiverHeight, float pageWidth) {
        float maxSpread = pageWidth * 0.105;
        float2 lower = min(edge.crest.xy, min(edge.tail.xy, edge.end.xy));
        float2 upper = max(edge.crest.xy, max(edge.tail.xy, edge.end.xy));
        if (any(point < lower - maxSpread) || any(point > upper + maxSpread)) return 0.0;
        float back = paperEdgeSegmentShadow(edge.crest, edge.tail, point, receiverHeight, pageWidth, true);
        float lip = paperEdgeSegmentShadow(edge.tail, edge.end, point, receiverHeight, pageWidth, false);
        return max(back, lip);
    }

    float paperCreaseRimSegmentShadow(float3 start, float3 end, float2 point, float pageWidth) {
        float2 segment = end.xy - start.xy;
        float lengthSquared = dot(segment, segment);
        float maxSpread = pageWidth * 0.082;
        if (lengthSquared < 1.0
            || any(point < min(start.xy, end.xy) - maxSpread)
            || any(point > max(start.xy, end.xy) + maxSpread)) return 0.0;

        float t = clamp(dot(point - start.xy, segment) / lengthSquared, 0.0, 1.0);
        float height = mix(start.z, end.z, t);
        if (height <= 0.0) return 0.0;
        float lift = clamp(height / (pageWidth * 0.10), 0.0, 1.0);
        float spread = pageWidth * mix(0.018, 0.082, lift);
        float distance = length(point - (start.xy + t * segment));
        float strength = mix(0.21, 0.165, lift) * smoothstep(0.0, pageWidth * 0.012, height);
        return paperShadowFalloff(distance, spread, 0.24, 1.25) * strength;
    }

    float paperCreaseRimShadow(ShadowEdge edge, float2 point, float pageWidth) {
        float maxSpread = pageWidth * 0.082;
        float2 lower = min(edge.crest.xy, min(edge.tail.xy, edge.end.xy));
        float2 upper = max(edge.crest.xy, max(edge.tail.xy, edge.end.xy));
        if (any(point < lower - maxSpread) || any(point > upper + maxSpread)) return 0.0;
        float first = paperCreaseRimSegmentShadow(edge.crest, edge.tail, point, pageWidth);
        float second = paperCreaseRimSegmentShadow(edge.tail, edge.end, point, pageWidth);
        return max(first, second);
    }

    vertex PaperOut paperVertex(
        uint id [[vertex_id]],
        const device float *v [[buffer(0)]],
        constant float2 &page [[buffer(1)]]
    ) {
        const device float *p = v + id * 6;
        float depth = 2.0 * p[4] / (7.0 * page.x);
        float2 clip = float2(p[2], p[3]) / page * 2.0 - 1.0;
        PaperOut out;
        out.position = float4(clip.x, -clip.y, 0.5 - depth, 1.0);
        out.uv = float2(p[0], p[1]);
        out.shade = p[5];
        out.height = p[4];
        return out;
    }

    fragment float4 paperFragment(
        PaperOut in [[stage_in]],
        texture2d<float> tex [[texture(0)]],
        sampler s [[sampler(0)]],
        constant FragmentParams &params [[buffer(0)]]
    ) {
        float4 color = tex.sample(s, in.uv);
        float back = step(0.5, in.shade);
        float bend = max(0.0, in.shade - back);
        float bendRatio = clamp(bend / 0.25, 0.0, 1.0);
        float3 rgb = color.rgb;
        if (back > 0.0) {
            float warmChroma = min(color.r, color.g) - color.b;
            float warmInk = smoothstep(0.045, 0.22, warmChroma) * smoothstep(-0.03, 0.04, color.r - color.g);
            float inkLuminance = dot(color.rgb, float3(0.2126, 0.7152, 0.0722));
            float3 showThrough = mix(color.rgb, float3(inkLuminance), 0.55 * warmInk);
            float baseOpacity = params.isDark > 0.5 ? 0.85 : 0.84;
            float creaseOpacity = params.isDark > 0.5 ? 0.91 : 0.90;
            float backOpacity = mix(baseOpacity, creaseOpacity, smoothstep(0.25, 1.0, bendRatio));
            rgb = mix(showThrough, params.paperBackColor.rgb * color.a, backOpacity);
        }

        if (in.height > 0.0) {
            float pageWidth = params.pageSize.x;
            float2 edge = min(in.uv, 1.0 - in.uv) * params.pageSize;
            if (back > 0.0) {
                float backCrease = smoothstep(0.42, 1.0, bendRatio);
                float darkFactor = params.isDark > 0.5 ? 0.15 : 0.075;
                rgb *= 1.0 - backCrease * darkFactor;
            } else {
                float frontCrease = smoothstep(0.45, 1.0, bendRatio);
                rgb *= 1.0 - frontCrease * (params.isDark > 0.5 ? 0.08 : 0.045);
            }
            rgb = min(rgb, float3(color.a));

            float border = 1.0 - smoothstep(0.0, 2.0, min(edge.x, edge.y));
            float edgeFade = smoothstep(pageWidth * 0.012, pageWidth * 0.075, in.height);
            float edgeStrength = mix(0.07, 0.015, edgeFade) * smoothstep(0.0, pageWidth * 0.006, in.height);
            float3 edgeColor = params.isDark > 0.5 ? float3(0.12) : float3(0.76);
            rgb = mix(rgb, edgeColor * color.a, border * edgeStrength);
        }

        float shadow = 0.0;
        if (params.shadowHeight > 0.0) {
            float2 normal = params.shadowLine.xy;
            float distance = dot(in.position.xy, normal) - params.shadowLine.z;
            float localHeight = params.shadowHeight;
            float2 source;
            float2 tangent;
            if (params.coneSource.w > 0.5) {
                float radius = dot(in.position.xy - params.coneAxis.xy, params.coneAxis.zw);
                localHeight = max(0.0, radius * params.coneSource.z);
                source = params.coneApexSource + radius * params.coneSource.xy;
                tangent = params.coneSource.xy;
            } else {
                source = in.position.xy + normal * (params.shadowLine.w - distance);
                tangent = float2(-normal.y, normal.x);
            }
            float lift = clamp(localHeight / (params.pageSize.x * 0.10), 0.0, 1.0);
            float fullSpread = params.pageSize.x * mix(0.018, 0.082, lift);
            float2 margins = min(source, params.pageSize - source);
            // Let the crease shadow run full width up to the boundary where the unfolded edge shadow takes over.
            float2 runToEnd = margins / max(abs(tangent), float2(0.0001));
            float endFade = smoothstep(0.0, max(2.0, fullSpread * 0.15), min(runToEnd.x, runToEnd.y));
            float penumbra = paperShadowFalloff(distance, fullSpread, 0.24, 1.25) * smoothstep(-fullSpread * 0.35, 0.0, distance);
            float strength = mix(0.21, 0.165, lift) * smoothstep(0.0, params.pageSize.x * 0.012, localHeight);
            shadow = endFade * penumbra * strength;
            shadow = max(shadow, paperCreaseRimShadow(params.unfoldedFreeEdge, in.position.xy, params.pageSize.x));
            shadow = max(shadow, paperCreaseRimShadow(params.unfoldedTopEdge, in.position.xy, params.pageSize.x));
            shadow = max(shadow, paperCreaseRimShadow(params.unfoldedBottomEdge, in.position.xy, params.pageSize.x));
        }

        if (back == 0.0) {
            float2 point = in.position.xy;
            shadow = max(shadow, paperEdgeShadow(params.freeEdge, point, in.height, params.pageSize.x));
            shadow = max(shadow, paperEdgeShadow(params.topEdge, point, in.height, params.pageSize.x));
            shadow = max(shadow, paperEdgeShadow(params.bottomEdge, point, in.height, params.pageSize.x));
        }
        rgb *= 1.0 - shadow;

        return float4(rgb, color.a);
    }
    """
}
