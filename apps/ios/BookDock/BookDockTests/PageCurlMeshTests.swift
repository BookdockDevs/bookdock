import Foundation
import XCTest

@testable import BookDock

final class PageCurlMeshTests: XCTestCase {
    @MainActor
    func testCastShadowFollowsTheCurlAndClearsWhenThePageIsFlat() throws {
        let mesh = PageCurlMesh()
        let width = 390
        let height = 844
        let displacement = SIMD2<Float>(0.53, 0.12)
        mesh.build(width: width, height: height, displacement: displacement, grabY: 0.7, mirrored: false)
        let regular = try XCTUnwrap(mesh.shadow)
        mesh.build(width: width, height: height, displacement: displacement, grabY: 0.7, mirrored: true)
        let mirrored = try XCTUnwrap(mesh.shadow)
        XCTAssertGreaterThan(regular.height, 0)
        XCTAssertEqual(mirrored.height, regular.height)
        XCTAssertEqual(mirrored.line.x, -regular.line.x)
        XCTAssertEqual(mirrored.line.y, regular.line.y)
        XCTAssertEqual(mirrored.line.z, regular.line.z - Float(width) * regular.line.x, accuracy: 0.001)
        for (edge, reflected) in [(regular.freeEdge, mirrored.freeEdge), (regular.topEdge, mirrored.topEdge)] {
            XCTAssertGreaterThan(edge.end.z, 0)
            XCTAssertEqual(reflected.crest.x, Float(width) - edge.crest.x, accuracy: 0.001)
            XCTAssertEqual(reflected.tail.x, Float(width) - edge.tail.x, accuracy: 0.001)
            XCTAssertEqual(reflected.end.x, Float(width) - edge.end.x, accuracy: 0.001)
            XCTAssertEqual(reflected.crest.y, edge.crest.y)
            XCTAssertEqual(reflected.end.y, edge.end.y)
        }
        mesh.build(width: width, height: height, displacement: .zero, grabY: 0.7, mirrored: false)
        XCTAssertNil(mesh.shadow)
    }

    @MainActor
    func testBottomShadowFollowsTheBendBeforeTheEdgeReachesTheFlatTail() throws {
        let mesh = PageCurlMesh()
        mesh.build(width: 390, height: 844, displacement: SIMD2(0.53, 0.12), grabY: 0.7, mirrored: false)
        let edge = try XCTUnwrap(mesh.shadow).bottomEdge
        XCTAssertGreaterThan(edge.crest.z, 0)
        XCTAssertGreaterThan(edge.end.z, edge.crest.z)
        XCTAssertEqual(edge.tail, edge.end)
    }

    @MainActor
    func testBottomEdgeDoesNotCastARimShadowFromTheUnfoldedSide() throws {
        let mesh = PageCurlMesh()
        mesh.build(width: 390, height: 844, displacement: SIMD2(0.53, 0.33), grabY: 0.7, mirrored: false)
        let shadow = try XCTUnwrap(mesh.shadow)
        XCTAssertEqual(shadow.bottomEdge.end, .zero)
        XCTAssertGreaterThan(shadow.topEdge.end.z, 0)
    }

    @MainActor
    func testCornerCanTiltThroughVerticalWithoutMovingSpine() {
        let mesh = PageCurlMesh()
        let width = 390
        let height = 844
        for mirrored in [false, true] {
            for lift in [-220.0, 0, 220.0] {
                let pose = PageCurlMesh.dragPose(
                    travel: 120, lift: lift, grabY: 0.92, width: Double(width), height: Double(height)
                )
                if lift < 0 { XCTAssertLessThan(pose.displacement.y, 0) }
                if lift > 0 { XCTAssertGreaterThan(pose.displacement.y, 0) }
                if lift == 0 { XCTAssertEqual(pose.displacement.y, 0) }
                mesh.build(width: width, height: height, displacement: pose.displacement, grabY: pose.grabY, mirrored: mirrored)
                let spineU: Float = mirrored ? 1 : 0
                let spine = stride(from: 0, to: mesh.count, by: 6).filter { mesh.vertices[$0] == spineU }
                XCTAssertGreaterThanOrEqual(spine.count, 2)
                for vertex in spine {
                    XCTAssertEqual(mesh.vertices[vertex + 2], spineU * Float(width), accuracy: 0.001)
                    XCTAssertEqual(mesh.vertices[vertex + 4], 0, accuracy: 0.001)
                }
            }
        }
    }

    @MainActor
    func testReturningFingerNearTheFreeEdgeUnwindsWithoutJumping() {
        let mesh = PageCurlMesh()
        let width = 390
        let height = 844
        for lift in [-600.0, 600] {
            let pose = PageCurlMesh.dragPose(
                travel: 0.1, lift: lift, grabY: 0.5, width: Double(width), height: Double(height)
            )
            mesh.build(width: width, height: height, displacement: pose.displacement, grabY: pose.grabY, mirrored: false)
            for vertex in stride(from: 0, to: mesh.count, by: 6) {
                let x = mesh.vertices[vertex] * Float(width)
                let y = mesh.vertices[vertex + 1] * Float(height)
                XCTAssertLessThan(hypot(mesh.vertices[vertex + 2] - x, mesh.vertices[vertex + 3] - y), 1)
            }
        }
    }

    @MainActor
    func testReturningSheetEntersFromSpineAndUnrollsToFlat() {
        let mesh = PageCurlMesh()
        let width = 390
        let height = 844
        for mirrored in [false, true] {
            let hiddenPose = PageCurlMesh.dragPose(
                travel: 0, lift: 0, grabY: 0.5,
                width: Double(width), height: Double(height), returning: true
            )
            XCTAssertEqual(mesh.build(
                width: width, height: height, displacement: hiddenPose.displacement, grabY: hiddenPose.grabY,
                mirrored: mirrored, returning: true
            ), 0)
            var previousEdge: Float = 0
            for step in 1..<200 {
                let progress = Float(step) / 200
                mesh.build(
                    width: width, height: height, displacement: hiddenPose.displacement * (1 - progress), grabY: 0.5,
                    mirrored: mirrored, returning: true
                )
                let leadingEdge = stride(from: 0, to: mesh.count, by: 6).map { vertex in
                    let x = mesh.vertices[vertex + 2]
                    return mirrored ? Float(width) - x : x
                }.max() ?? -.infinity
                XCTAssertGreaterThan(leadingEdge, previousEdge)
                if step == 1 { XCTAssertLessThan(leadingEdge, Float(width) * 0.025) }
                previousEdge = leadingEdge
            }
            XCTAssertEqual(mesh.build(
                width: width, height: height, displacement: .zero, grabY: 0.5,
                mirrored: mirrored, returning: true
            ), 6)
            for vertex in stride(from: 0, to: mesh.count, by: 6) {
                XCTAssertEqual(mesh.vertices[vertex + 2], mesh.vertices[vertex] * Float(width))
                XCTAssertEqual(mesh.vertices[vertex + 4], 0)
            }
        }
    }

    @MainActor
    func testReturningSheetTiltsTowardTheMovingFinger() {
        let mesh = PageCurlMesh()
        let width = 390
        let height = 844
        for mirrored in [false, true] {
            for lift in [-95.0, 0, 95] {
                let pose = PageCurlMesh.dragPose(
                    travel: 32, lift: lift, grabX: 0.5, grabY: 0.5,
                    width: Double(width), height: Double(height), returning: true
                )
                mesh.build(
                    width: width, height: height, displacement: pose.displacement, grabY: pose.grabY,
                    mirrored: mirrored, returning: true
                )
                let fingerRow = Float(height) * 0.5 + Float(lift)
                let upper = freeEdge(of: mesh, at: fingerRow - 40, width: width, mirrored: mirrored)
                let lower = freeEdge(of: mesh, at: fingerRow + 40, width: width, mirrored: mirrored)
                if lift > 0 {
                    XCTAssertGreaterThan(lower, upper)
                } else if lift < 0 {
                    XCTAssertGreaterThan(upper, lower)
                } else {
                    XCTAssertEqual(upper, lower, accuracy: 0.02)
                }
            }
        }
    }

    @MainActor
    func testSheetEdgeFollowsFingerFromInsideThePageInBothDirections() {
        let mesh = PageCurlMesh()
        let width = 390
        let height = 844
        let grabY: Float = 0.74
        for mirrored in [false, true] {
            for returning in [false, true] {
                for (travel, lift) in [(6.0, 0.0), (32, -95), (32, 95)] {
                    let pose = PageCurlMesh.dragPose(
                        travel: travel, lift: lift, grabX: 0.5, grabY: grabY,
                        width: Double(width), height: Double(height), returning: returning
                    )
                    mesh.build(
                        width: width, height: height, displacement: pose.displacement, grabY: pose.grabY,
                        mirrored: mirrored, returning: returning
                    )
                    let row = Float(height) * grabY + Float(lift)
                    let edge = freeEdge(of: mesh, at: row, width: width, mirrored: mirrored)
                    let expected = Float(width) * 0.5 + (returning ? Float(travel) : -Float(travel))
                    XCTAssertEqual(edge, expected, accuracy: 0.05)
                }
            }
        }
    }

    @MainActor
    func testMidTurnNarrowsByBendingTheSheetInsteadOfShowingALongFlatBack() {
        let mesh = PageCurlMesh()
        let width = 390
        let height = 844
        for returning in [false, true] {
            mesh.build(
                width: width, height: height, displacement: SIMD2(0.5, 0), grabY: 0.5,
                mirrored: false, returning: returning
            )
            let points = stride(from: 0, to: mesh.count, by: 6)
            let lip = freeEdge(of: mesh, at: Float(height) * 0.5, width: width, mirrored: false)
            let crest = points.map { mesh.vertices[$0 + 2] }.max() ?? .nan
            let flatBack = points.filter { abs(mesh.vertices[$0 + 5] - 1) < 0.00001 }.map { mesh.vertices[$0 + 2] }
            let flatWidth = (flatBack.max() ?? .nan) - (flatBack.min() ?? .nan)

            XCTAssertEqual(lip, Float(width) * 0.5, accuracy: 0.02)
            XCTAssertLessThan(crest - lip, Float(width) * 0.16)
            XCTAssertLessThan(flatWidth, (crest - lip) * 0.40)
        }
    }

    private func freeEdge(of mesh: PageCurlMesh, at row: Float, width: Int, mirrored: Bool) -> Float {
        let freeEdgeU: Float = mirrored ? 0 : 1
        for triangle in stride(from: 0, to: mesh.count, by: 18) {
            for vertex in 0..<3 {
                let a = triangle + vertex * 6
                let b = triangle + ((vertex + 1) % 3) * 6
                guard mesh.vertices[a] == freeEdgeU, mesh.vertices[b] == freeEdgeU else { continue }
                let y0 = mesh.vertices[a + 3], y1 = mesh.vertices[b + 3]
                guard y0 != y1, row >= min(y0, y1), row <= max(y0, y1) else { continue }
                let x0 = mesh.vertices[a + 2], x1 = mesh.vertices[b + 2]
                let x = x0 + (x1 - x0) * (row - y0) / (y1 - y0)
                return mirrored ? Float(width) - x : x
            }
        }
        return .nan
    }

    @MainActor
    func testReturningSheetKeepsBothSpineCornersAttached() {
        let mesh = PageCurlMesh()
        let width = 390
        let height = 844
        for mirrored in [false, true] {
            let spineU: Float = mirrored ? 1 : 0
            for grip: Float in [0.1, 0.5, 0.9] {
                for lift: Float in [-0.5, -0.16, 0, 0.16, 0.5] {
                    for grabX: Float in [0.005, 0.05, 0.12, 0.18, 0.35, 0.65, 0.98] {
                        let pose = PageCurlMesh.dragPose(
                            travel: 0, lift: Double(lift) * Double(height), grabX: grabX, grabY: grip,
                            width: Double(width), height: Double(height), returning: true
                        )
                        mesh.build(
                            width: width, height: height, displacement: pose.displacement,
                            grabY: pose.grabY, mirrored: mirrored, returning: true
                        )
                        let spine = stride(from: 0, to: mesh.count, by: 6).filter { mesh.vertices[$0] == spineU }
                        XCTAssertTrue(spine.contains { mesh.vertices[$0 + 1] == 0 })
                        XCTAssertTrue(spine.contains { mesh.vertices[$0 + 1] == 1 })
                        for vertex in spine {
                            XCTAssertEqual(mesh.vertices[vertex + 2], spineU * Float(width), accuracy: 0.001)
                            XCTAssertEqual(mesh.vertices[vertex + 3], mesh.vertices[vertex + 1] * Float(height), accuracy: 0.001)
                            XCTAssertEqual(mesh.vertices[vertex + 4], 0, accuracy: 0.001)
                        }
                    }
                }
            }
        }
    }

    @MainActor
    func testReturningSheetExposesItsFrontOnInitialGrabInsidePage() throws {
        let mesh = PageCurlMesh()
        let width = 390
        let height = 844
        for mirrored in [false, true] {
            let pose = PageCurlMesh.dragPose(
                travel: 6, lift: 0, grabX: 0.5, grabY: 0.5,
                width: Double(width), height: Double(height), returning: true
            )
            mesh.build(
                width: width, height: height, displacement: pose.displacement, grabY: pose.grabY,
                mirrored: mirrored, returning: true
            )
            let point = SIMD2(Float(width) * (mirrored ? 0.91 : 0.09), Float(height) * 0.47)
            var topDepth: Float = -.infinity
            var topShade: Float?
            for vertex in stride(from: 0, to: mesh.count, by: 18) {
                let a = SIMD2(mesh.vertices[vertex + 2], mesh.vertices[vertex + 3])
                let b = SIMD2(mesh.vertices[vertex + 8], mesh.vertices[vertex + 9]) - a
                let c = SIMD2(mesh.vertices[vertex + 14], mesh.vertices[vertex + 15]) - a
                let relative = point - a
                let area = b.x * c.y - b.y * c.x
                guard abs(area) > 0.0001 else { continue }
                let u = (relative.x * c.y - relative.y * c.x) / area
                let v = (b.x * relative.y - b.y * relative.x) / area
                guard u >= 0, v >= 0, u + v <= 1 else { continue }
                let depth = (1 - u - v) * mesh.vertices[vertex + 4]
                    + u * mesh.vertices[vertex + 10] + v * mesh.vertices[vertex + 16]
                if depth >= topDepth {
                    topDepth = depth
                    topShade = mesh.vertices[vertex + 5]
                }
            }
            XCTAssertLessThan(try XCTUnwrap(topShade), 1)
        }
    }
}
