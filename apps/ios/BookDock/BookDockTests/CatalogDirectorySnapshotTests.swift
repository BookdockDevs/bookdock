import Foundation
import XCTest

@testable import BookDock

final class CatalogDirectorySnapshotTests: XCTestCase {
    @MainActor
    func testDirectorySnapshotRoundTripsAndDiscardStaysInScope() throws {
        let directory = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: directory) }
        let instance = try XCTUnwrap(URL(string: "https://books.example"))
        let account = ServerAccount(instance: instance, id: "reader")
        let otherAccount = ServerAccount(instance: instance, id: "other-reader")
        let otherInstance = ServerAccount(instance: try XCTUnwrap(URL(string: "https://other.example")), id: account.id)
        let shelf = ServerShelf(id: "shelf", name: "Favorites", bookCount: 3)
        let category = ServerCategory(id: "fiction", path: ["Fiction"], name: "Fiction", parentId: nil, bookCount: 2)
        let hiddenTag = ServerTag(id: "private", name: "Private", hidden: true, bookCount: 1)
        var visibility = CatalogVisibility(shelfIDs: [], categoryPaths: [], tagNames: [Data("Private".utf8)])
        visibility.directory = CatalogDirectorySnapshot(
            shelves: [shelf], categories: [category], visibleCategories: [category],
            tags: [hiddenTag], visibleTags: []
        )

        let writer = CatalogSync(directory: directory)
        try writer.saveVisibility(visibility, for: "personal", account: account)
        try writer.saveVisibility(visibility, for: "personal", account: otherAccount)
        try writer.saveVisibility(visibility, for: "shared", account: account)
        let reader = CatalogSync(directory: directory)

        XCTAssertEqual(reader.visibility(for: "personal", account: account), visibility)
        XCTAssertNil(reader.visibility(for: "personal", account: otherInstance))

        reader.discardVisibility(for: account, libraryID: "personal")
        XCTAssertNil(reader.visibility(for: "personal", account: account))
        XCTAssertEqual(reader.visibility(for: "shared", account: account), visibility)

        reader.discardVisibility(for: account)
        XCTAssertNil(reader.visibility(for: "shared", account: account))
        XCTAssertEqual(reader.visibility(for: "personal", account: otherAccount), visibility)
    }

    func testLegacyVisibilityDoesNotClaimDirectoryIsLoaded() throws {
        let json = Data(#"{"shelfIDs":["hidden"],"categoryPaths":[],"tagNames":[]}"#.utf8)

        let visibility = try JSONDecoder().decode(CatalogVisibility.self, from: json)

        XCTAssertEqual(visibility.shelfIDs, ["hidden"])
        XCTAssertNil(visibility.directory)
    }
}
