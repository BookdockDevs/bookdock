# BookDock iOS Development

See the [iOS development rules](AGENTS.md) and [native reader architecture](../../docs/architecture/native.md) for product and implementation boundaries.

## Build and run

On macOS, install the workspace dependencies with `pnpm install`, open `BookDock/BookDock.xcodeproj`, and select the `BookDock` scheme. The app and share extension target iOS 17 or later. Xcode uses Node and the [native reader build script](../web/scripts/build-native-reader.mjs) to generate the WebView bundles from the Web workspace: the main native reader bundle plus `native-dictionary.js`, `native-theme-package.js`, `native-catalog.js`, `native-ai.js`, `native-metadata.js`, `native-reading-import.js`, `reader-highlight-worker.js`, and `reader-replacement-worker.js`, together with copied `reading-sync-failures.json`, `builtin-font-downloads.json`, and `BookDock-LICENSE.txt`. The script also writes a depfile so Xcode can track bundle inputs for incremental rebuilds.

From the repository root, build for the simulator with the following command.

```sh
xcodebuild -project apps/ios/BookDock/BookDock.xcodeproj -scheme BookDock \
  -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build
```

Debug builds install separately as BookDock Dev and omit the App Group to support free developer accounts. Use Files to import books in Debug. To test imports through the share extension, use a Release build on a device with the app and extension signed for the same App Group.

iOS signing and distribution are separate from the Docker, Linux update bundle, and browser extension releases.

## Source entry points

| Area | Start here |
| --- | --- |
| Bookshelf, account connection, and catalog | [AppModel](BookDock/BookDock/App/AppModel.swift), [BookDockServer](BookDock/BookDock/BookDockServer.swift), [CatalogCommands](BookDock/BookDock/CatalogCommands.swift), and [CatalogSync](BookDock/BookDock/CatalogSync.swift) |
| Import and explicit book migration | [ReadingPublication](BookDock/BookDock/ReadingPublication.swift) and [BookTransfer](BookDock/BookDock/BookTransfer.swift) |
| Reader and downloads | [PublicationReader](BookDock/BookDock/PublicationReader.swift), [shared reader core](../web/src/reader-core), [RemoteReadingStore](BookDock/BookDock/RemoteReadingStore.swift), and [ReaderContentCache](BookDock/BookDock/ReaderContentCache.swift) |
| Dictionary library and lookup | [DictionaryLibrary](BookDock/BookDock/DictionaryLibrary.swift), [DictionaryEngine](BookDock/BookDock/DictionaryEngine.swift), [DictionaryFiles](BookDock/BookDock/DictionaryFiles.swift), and the native dictionary bridge in the [shared reader core](../web/src/reader-core) |

## Verification

Use disposable samples and test accounts. Report build, Xcode Canvas, simulator interaction, real-instance integration, and signed-device results separately. Record the revision, environment, and observed outcome.

| Affected workflow | Checks |
| --- | --- |
| Import and sharing | Import EPUB and TXT from Files and the system share sheet. Check invalid and duplicate files, retry, and restore from Recently Deleted. Verify that the main app can read a share extension import on a signed device. |
| Account, settings, and permissions | Check sign-in, disconnect, and account switching. Confirm that device settings survive switching, account values and caches stay in their original scope, and unauthorized reads and writes are rejected. |
| Reader interaction | Check the affected flow on compact iPhone and iPad layouts. For pagination or layout changes, check EPUB resume after rotation or font changes. Check light and dark appearance, Dynamic Type, and VoiceOver where applicable. |
| Persistence and sync | Check affected upgrade, restart, disconnect, conflict, and retry paths. Exercise revision changes, replay after a lost receipt, and account-scoped pending writes where applicable. |
| System services and integrations | Verify the affected system or instance service with the intended account. Test device-only features such as background speech or the share extension on a signed device. |

For a cross-platform review, record the Web and iOS entry points, user impact, rationale, and verification status with the change. Mark each difference as a native equivalent, outside iOS scope, deferred, a gap in a supported workflow, or pending a decision. Update the existing review entry when implementation or verification changes.
