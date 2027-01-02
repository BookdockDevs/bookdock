# Bookdock Android development

The Android development app imports and reads device EPUB and TXT books, opens authorized books from a connected instance, and supports full-book downloads for offline reading. It uses the shared Foliate reader and includes a bundled EPUB for smoke testing. The [capability matrix](../../docs/capabilities.md#specialized-clients) tracks available workflows.

## Build and run

Install the workspace dependencies from the repository root with `pnpm install --frozen-lockfile`. In Android Studio, open `apps/android` with the Android 17 SDK installed. Use the Gradle wrapper and a supported JDK such as the one bundled with Android Studio. Keep the local SDK location in `local.properties`. The app currently compiles with SDK 37, targets SDK 36, and sets API 26 as the provisional minimum.

From `apps/android`, run `gradlew.bat :app:assembleDebug` on Windows or `sh ./gradlew :app:assembleDebug` on Linux for routine local builds (add `:app:testDebugUnitTest` for logic, persistence, sync, or reader core changes). Reserve `:app:lintDebug` for manifest, permission, dependency/SDK, API-level, or resource/localization changes, and before pushing, merging, or cutting a release. Gradle builds the shared reader assets with Node. The debug APK is written under `app/build/outputs/apk/debug/`.

## Source entry points

| Area | Entry points |
| --- | --- |
| App entry, lifecycle, root tabs & state coordinator | [MainActivity](app/src/main/java/app/bookdock/android/MainActivity.kt), [RootScreen](app/src/main/java/app/bookdock/android/ui/RootScreen.kt), and [AppViewModel](app/src/main/java/app/bookdock/android/ui/AppViewModel.kt) |
| Domain models, Morandi palettes & TOC tree | [DomainModels](app/src/main/java/app/bookdock/android/model/DomainModels.kt), [MorandiPalette](app/src/main/java/app/bookdock/android/model/MorandiPalette.kt), and [TocTree](app/src/main/java/app/bookdock/android/model/TocTree.kt) |
| Device vault, import pipeline & preferences | [DeviceVaultDatabase](app/src/main/java/app/bookdock/android/data/device/DeviceVaultDatabase.kt), [DeviceBookImporter](app/src/main/java/app/bookdock/android/data/device/DeviceBookImporter.kt), and [DevicePreferences](app/src/main/java/app/bookdock/android/data/device/DevicePreferences.kt) |
| Server auth, Keystore session, catalog sync & offline store | [BookDockServer](app/src/main/java/app/bookdock/android/data/server/BookDockServer.kt), [SessionStore](app/src/main/java/app/bookdock/android/data/server/SessionStore.kt), [CatalogSync](app/src/main/java/app/bookdock/android/data/server/CatalogSync.kt), and [RemoteReadingStore](app/src/main/java/app/bookdock/android/data/server/RemoteReadingStore.kt) |
| Library cover grid & settings/login | [LibraryScreen](app/src/main/java/app/bookdock/android/ui/library/LibraryScreen.kt), [BookCoverCard](app/src/main/java/app/bookdock/android/ui/library/BookCoverCard.kt), [SettingsScreen](app/src/main/java/app/bookdock/android/ui/settings/SettingsScreen.kt), and [ServerConnectSheet](app/src/main/java/app/bookdock/android/ui/settings/ServerConnectSheet.kt) |
| Reader host, TOC, typography/theme & WebView bridge | [ReaderScreen](app/src/main/java/app/bookdock/android/ui/reader/ReaderScreen.kt), [ReaderContentsSheet](app/src/main/java/app/bookdock/android/ui/reader/ReaderContentsSheet.kt), [ReaderAppearanceSheet](app/src/main/java/app/bookdock/android/ui/reader/ReaderAppearanceSheet.kt), [PublicationWebView](app/src/main/java/app/bookdock/android/reader/PublicationWebView.kt), and the [shared reader shell](../../web/src/reader-host/shell.js) via the [Android entry](../../web/src/reader-host/android-entry.js) |
| Generated reader assets | [App build](app/build.gradle.kts), [native reader build](../web/scripts/build-native-reader.mjs), and [reader core](../web/src/reader-core) |
| Native porting reference | [iOS source map](../ios/README.md#source-entry-points), [native boundaries](../../docs/architecture/native.md#cross-client-parity-and-host-boundaries), and [cross-client verification](../../docs/architecture/client-patterns.md#high-risk-verification-matrix) |

## Dependency and library reuse

Keep the dependency footprint small, but check mature, maintained Android/Compose libraries before hand-rolling complex UI effects or infrastructure that Compose does not provide out of the box (for example, cross-layer backdrop blur with `Haze`, image loading/caching with `Coil`, color extraction with `androidx.palette:palette-ktx`, or drag-and-drop reordering with `Reorderable`). Verify compatibility with the pinned Compose BOM and Kotlin versions before adding a dependency. Prefer lightweight local composables for Bookdock-specific visuals, dialogs, sheets, and tightly coupled gesture coordination where third-party wrappers add rigidity or maintenance risk.

## Porting and verification

Trace the iOS workflow from its entry point through secondary actions, storage, state restoration, and error recovery. Use the originating Web flow, shared contracts, and server routes to verify semantics, copy, and permissions. For each workflow being ported, enumerate its supported iOS account states, book sources, permissions, and online or offline paths. Implement and verify the applicable combinations together. Record deliberate Android behavior and scope differences with their rationale and verification.

For ports of existing features, use the mature iOS implementation as the functional baseline. Complete each in-scope feature in its assigned phase, including secondary actions, applicable settings, persistence, recovery, and failure paths. A phase may schedule other features for later.

Carry applicable settings and parameters through the Android host, persistence, bridge, and shared implementation. Review that values reach the consumer, take effect, and restore where applicable. For reader pagination, trace the parameters used by iOS to their effects in the Android renderer. UI exposure and visual refinements are separate decisions. Missing behavior and discarded parameters are gaps in the port.

Use the corresponding iOS screen as the UI reference. Match the information hierarchy, control placement and order, entry points, action sequence, feedback, and state restoration. Reuse the iOS Simplified Chinese and English copy and align terminology with Web. Use Android controls for system interactions such as file picking, the back gesture, and accessibility. Verify any resulting difference against the same user task, including dismissal, cancellation, and retry. Compare the running Android screen and flow with the iOS reference before handoff.

Report build and lint, portable contract tests, emulator interactions, real-instance integration, and physical-device observations separately. Use disposable files and accounts. For a reader smoke check, open the sample, advance to the second chapter, force-stop the app, and reopen the sample. Confirm the same position is rendered.
