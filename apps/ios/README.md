# BookDock iOS Development

See the [iOS development rules](AGENTS.md) and [native clients architecture](../../docs/architecture/native.md) for product, parity, and implementation boundaries.

## Build and run

On macOS, install the workspace dependencies with `pnpm install`, open `BookDock/BookDock.xcodeproj`, and select the `BookDock` scheme. The app and share extension target iOS 17 or later. Xcode uses Node and the [native reader build script](../web/scripts/build-native-reader.mjs) to generate the reader, workers and shared service bundles, including personal metadata execution, archive matching and device book export. The script also copies resources and writes a depfile so Xcode can track bundle inputs for incremental rebuilds.

From the repository root, build for the simulator with the following command.

```sh
xcodebuild -project apps/ios/BookDock/BookDock.xcodeproj -scheme BookDock \
  -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build
```

Debug builds install separately as BookDock Dev and omit the App Group to support free developer accounts. Use Files to import books in Debug. To build a full signed IPA (or install to a device) with the share extension, widgets, and Live Activities, configure your signing team and a shared App Group for the app and extensions, then use a Release build (**Product → Archive**) in Xcode.

iOS signing and distribution are separate from the Docker, Linux update bundle, and browser extension releases.

## Source entry points

Read the closest data-flow exemplar below and the [interface family](../../docs/architecture/client-patterns.md#interface-families) for the affected surface.

| Pattern / Feature area | Exemplar files (read & reuse first) |
| --- | --- |
| **Bookshelf, connection, session & catalog sync** | [AppModel](BookDock/BookDock/App/AppModel.swift), [ServerSession](BookDock/BookDock/ServerSession.swift), [BookDockServer](BookDock/BookDock/BookDockServer.swift), [CatalogCommands](BookDock/BookDock/CatalogCommands.swift), [CatalogSync](BookDock/BookDock/CatalogSync.swift), [DeviceCatalogStore](BookDock/BookDock/DeviceCatalogStore.swift), [LibraryView](BookDock/BookDock/Features/Library/LibraryView.swift), [BookDetailView](BookDock/BookDock/Features/Library/BookDetailView.swift) |
| **Settings ownership & device/account preferences** | [AppPreferences](BookDock/BookDock/App/AppPreferences.swift), [SettingsView](BookDock/BookDock/Features/Settings/SettingsView.swift), [OfflineDownloadsView](BookDock/BookDock/Features/Settings/OfflineDownloadsView.swift), [SelectionToolbarSettingsView](BookDock/BookDock/Features/Settings/SelectionToolbarSettingsView.swift) |
| **SWR read caches & connection-scoped snapshots** | [SessionReadCache](BookDock/BookDock/SessionReadCache.swift), [ArchiveSnapshotCache](BookDock/BookDock/ArchiveSnapshotCache.swift), [RemoteReadingStore](BookDock/BookDock/RemoteReadingStore.swift), [ReaderContentCache](BookDock/BookDock/ReaderContentCache.swift) |
| **Mixed-source rules, ordering, batch selection & upload migration** | [ReadingRules](BookDock/BookDock/ReadingRules.swift), [ReadingResources](BookDock/BookDock/ReadingResources.swift), [ResourceOrdering](BookDock/BookDock/Features/ResourceOrdering.swift), [ResourceSelectionBar](BookDock/BookDock/Features/ResourceSelectionBar.swift), [ReadingRulesSettingsViews](BookDock/BookDock/Features/Settings/ReadingRulesSettingsViews.swift) |
| **Direct-connect + instance services & credential provisioning** | [PersonalSourceHTTP](BookDock/BookDock/PersonalSourceHTTP.swift), [DeviceTTSProvider](BookDock/BookDock/DeviceTTSProvider.swift), [ReaderSpeech](BookDock/BookDock/ReaderSpeech.swift), [TTSSettingsView](BookDock/BookDock/Features/Settings/TTSSettingsView.swift), [DeviceAIProvider](BookDock/BookDock/DeviceAIProvider.swift), [ReaderAI](BookDock/BookDock/ReaderAI.swift), [AISettingsView](BookDock/BookDock/Features/Settings/AISettingsView.swift), [DevicePersonalMetadata](BookDock/BookDock/DevicePersonalMetadata.swift), [DeviceMetadataLookup](BookDock/BookDock/DeviceMetadataLookup.swift), [ThirdPartyServicesSettingsView](BookDock/BookDock/Features/Settings/ThirdPartyServicesSettingsView.swift) |
| **Dictionary library, rules & isolated WebKit sandbox** | [DictionaryLibrary](BookDock/BookDock/DictionaryLibrary.swift), [DictionaryEngine](BookDock/BookDock/DictionaryEngine.swift), [DictionaryFiles](BookDock/BookDock/DictionaryFiles.swift), [DictionariesSettingsView](BookDock/BookDock/Features/Settings/DictionariesSettingsView.swift), [ReaderDictionarySheet](BookDock/BookDock/Features/Reader/ReaderDictionarySheet.swift) |
| **Import, share extension, export & book migration** | [ReadingPublication](BookDock/BookDock/ReadingPublication.swift), [LocalPublication](BookDock/BookDock/LocalPublication.swift), [IncomingBookImport](BookDock/BookDock/App/IncomingBookImport.swift), [BookDockShareInbox](BookDock/BookDock/App/BookDockShareInbox.swift), [BookTransfer](BookDock/BookDock/BookTransfer.swift), [BookExport](BookDock/BookDock/BookExport.swift), [CatalogUpload](BookDock/BookDock/CatalogUpload.swift) |
| **Reader host, Foliate bridge, themes & shared JS bundles** | [PublicationReader](BookDock/BookDock/PublicationReader.swift), [ReadingScreen](BookDock/BookDock/ReadingScreen.swift), [ReaderChromeView](BookDock/BookDock/Features/Reader/ReaderChromeView.swift), [ReaderTheme](BookDock/BookDock/ReaderTheme.swift), [ThemePackageBridge](BookDock/BookDock/ThemePackageBridge.swift), [iOS reader entry](../web/src/reader-host/ios-entry.js), [shared shell](../web/src/reader-host/shell.js), [shared reader core](../web/src/reader-core), [native bundle script](../web/scripts/build-native-reader.mjs) |
| **Reading records, automatic timer, archive & history import** | [ReadingRecords](BookDock/BookDock/ReadingRecords.swift), [AutomaticReadingTimer](BookDock/BookDock/AutomaticReadingTimer.swift), [DeviceReadingStatistics](BookDock/BookDock/DeviceReadingStatistics.swift), [ArchiveCommands](BookDock/BookDock/ArchiveCommands.swift), [ArchiveQuery](BookDock/BookDock/ArchiveQuery.swift), [ArchiveTransfer](BookDock/BookDock/ArchiveTransfer.swift), [DeviceHistoryImport](BookDock/BookDock/DeviceHistoryImport.swift), [DeviceWeReadImport](BookDock/BookDock/DeviceWeReadImport.swift) |
| **Annotations, ideas, reviews, notifications & share cards** | [AnnotationCommands](BookDock/BookDock/AnnotationCommands.swift), [ReaderInteractions](BookDock/BookDock/ReaderInteractions.swift), [ReaderIdeaImages](BookDock/BookDock/ReaderIdeaImages.swift), [ReaderReviews](BookDock/BookDock/ReaderReviews.swift), [ActivityCommands](BookDock/BookDock/ActivityCommands.swift), [ReaderShare](BookDock/BookDock/ReaderShare.swift) |
| **Reusable UI primitives & formatters** | [ToastBanner](BookDock/BookDock/Components/ToastBanner.swift), [LoadingPlaceholder](BookDock/BookDock/Components/LoadingPlaceholder.swift), [BookCoverView](BookDock/BookDock/Components/BookCoverView.swift), [MorandiPalette](BookDock/BookDock/Components/MorandiPalette.swift), [AIMarkdownView](BookDock/BookDock/Components/AIMarkdownView.swift), [WordCountFormatting](BookDock/BookDock/Components/WordCountFormatting.swift), [RelativeTimeFormatting](BookDock/BookDock/Components/RelativeTimeFormatting.swift), [BookTaxonomyPickers](BookDock/BookDock/Features/Library/BookTaxonomyPickers.swift) |
| **Localization (align with Web locales)** | [zh-Hans.lproj](BookDock/BookDock/zh-Hans.lproj) and [en.lproj](BookDock/BookDock/en.lproj) — benchmark copy against [Web locales](../web/src/i18n/locales) |

## Verification

Use disposable samples and test accounts. Apply the relevant [high-risk scenarios](../../docs/architecture/client-patterns.md#high-risk-verification-matrix). Report build, Xcode Canvas, simulator interaction, real-instance integration, and signed-device results separately. Record the revision, environment, and observed outcome.

| Affected workflow | Checks |
| --- | --- |
| Import and sharing | Import EPUB and TXT from Files and the system share sheet. Check invalid and duplicate files, retry, and restore from Recently Deleted. Verify that the main app can read a share extension import on a signed device. |
| Account, settings, and permissions | Check sign-in, disconnect, and account switching. Confirm that device settings survive switching, account values and caches stay in their original scope, and unauthorized reads and writes are rejected. |
| Reader interaction | Check the affected flow on compact iPhone and iPad layouts. For pagination or layout changes, check EPUB resume after rotation or font changes. Check light and dark appearance, Dynamic Type, and VoiceOver where applicable. |
| Persistence and sync | Check affected upgrade, restart, disconnect, conflict, and retry paths. Exercise revision changes, replay after a lost receipt, and account-scoped pending writes where applicable. |
| System services and integrations | Verify the affected system or instance service with the intended account. Test device-only features such as background speech or the share extension on a signed device. |

For a cross-platform review, record the Web and iOS entry points, user impact, rationale, and verification status with the change. Mark each difference as a native equivalent, outside iOS scope, deferred, a gap in a supported workflow, or pending a decision. Update the existing review entry when implementation or verification changes. Record user acceptance after the user has reviewed the result.
