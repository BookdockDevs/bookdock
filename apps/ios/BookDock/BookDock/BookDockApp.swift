//
//  BookDockApp.swift
//  BookDock
//
//  Created by 郏童熙 on 25/11/2026.
//

import SwiftUI
import UIKit

enum ReaderOrientationLock {
    private(set) static var portraitLocked = false

    @MainActor
    static func setPortraitLocked(_ locked: Bool) {
        guard portraitLocked != locked else { return }
        portraitLocked = locked
        for scene in UIApplication.shared.connectedScenes {
            guard let windowScene = scene as? UIWindowScene else { continue }
            for window in windowScene.windows {
                window.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
            }
            if locked {
                let orientation = windowScene.effectiveGeometry.interfaceOrientation
                if orientation.isLandscape || orientation == .portraitUpsideDown {
                    windowScene.requestGeometryUpdate(.iOS(interfaceOrientations: .portrait))
                }
            }
        }
    }
}

final class BookDockAppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        supportedInterfaceOrientationsFor window: UIWindow?
    ) -> UIInterfaceOrientationMask {
        if ReaderOrientationLock.portraitLocked {
            return .portrait
        }
        return UIDevice.current.userInterfaceIdiom == .pad ? .all : .allButUpsideDown
    }
}

@main
struct BookDockApp: App {
    @UIApplicationDelegateAdaptor(BookDockAppDelegate.self) private var appDelegate

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}
