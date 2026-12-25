import Foundation
import XCTest

@testable import BookDock

final class PersonalLibraryTitleTests: XCTestCase {
    @MainActor
    func testPreloadSavedSessionUsesCachedPersonalLibraryTitleOnInitialFrame() throws {
        let account = ServerAccount(
            instance: URL(string: "https://test-\(UUID().uuidString.lowercased()).example")!,
            id: "user-\(UUID().uuidString)"
        )
        let session = ServerSession(account: account, token: "token", expires: nil)
        let seeder = AppModel()
        let cacheKey = try XCTUnwrap(seeder.librariesCacheKey(for: account))
        defer { UserDefaults.standard.removeObject(forKey: cacheKey) }

        seeder.privateLibrary = ServerLibrary(id: "lib-private", name: "我的书房", type: "private")
        seeder.cacheLibraries(for: account)

        let previousPreferences = AppPreferences.load()
        defer { previousPreferences.save() }

        let model = AppModel(preloadSavedSession: true, savedSessionLoader: { session })
        model.appPreferences.personalLibraryName = "本地书房"

        XCTAssertTrue(model.isRestoringSession)
        XCTAssertFalse(model.canRenamePersonalLibrary)
        XCTAssertEqual(model.personalLibraryTitle, "我的书房")
        XCTAssertEqual(model.activeLibraryTitle, "我的书房")
    }

    @MainActor
    func testPreloadSavedSessionWithoutCacheDoesNotLeakLocalLibraryName() {
        let account = ServerAccount(
            instance: URL(string: "https://missing-\(UUID().uuidString.lowercased()).example")!,
            id: "user-\(UUID().uuidString)"
        )
        let session = ServerSession(account: account, token: "token", expires: nil)

        let previousPreferences = AppPreferences.load()
        defer { previousPreferences.save() }

        let model = AppModel(preloadSavedSession: true, savedSessionLoader: { session })
        model.appPreferences.personalLibraryName = "本地书房"

        XCTAssertTrue(model.isRestoringSession)
        XCTAssertEqual(model.personalLibraryTitle, bookDockText("个人书库"))
    }

    @MainActor
    func testSignedOutLaunchUsesLocalPersonalLibraryNameImmediately() {
        let previousPreferences = AppPreferences.load()
        defer { previousPreferences.save() }

        let model = AppModel(preloadSavedSession: true, savedSessionLoader: { nil })
        model.appPreferences.personalLibraryName = "本地书房"

        XCTAssertFalse(model.isRestoringSession)
        XCTAssertTrue(model.canRenamePersonalLibrary)
        XCTAssertEqual(model.personalLibraryTitle, "本地书房")
    }
}
