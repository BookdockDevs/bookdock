# Bookdock capability matrix

Use this page to compare what a reader can do with the same book or data on different clients. The comparison tables cover Web and iOS, with Android development-build workflows in [Specialized clients](#specialized-clients). Evidence is **static code review** unless specified. A supported path here carries no claim of a shipped build, device test or live provider check. See [releases](../CHANGELOG.md) and the [iOS changelog](../apps/ios/CHANGELOG.md) for published changes.

- [Books and reading](#books-and-reading) · [Editing and export](#editing-and-export) · [Reading history](#reading-history)
- [Reader services](#reader-services) · [Connected workflows](#connected-workflows) · [Specialized clients](#specialized-clients)
- [Platform decisions](#platform-decisions) · [Alignment targets](#alignment-targets) · [Intentional differences](#intentional-differences) · [Deferred and open questions](#deferred-and-open-questions)

**Yes** means the client exposes the named operation. **No** means no supported path was found. **Partial** has a stated limit. **—** means the operation does not apply. **?** means the evidence is inconclusive. Differences remain open for product discussion unless explicitly decided below. No priority or commitment follows from a cell.

### How to read the columns

**Device** and **server** identify the [owner of the book or records](../CONTEXT.md). A downloaded server book remains tied to its instance, account, version and revision. A device book can use a connected service without moving to the server. For imports, the column identifies the destination.

- **Web** needs the app shell and a signed-in session or permitted guest access to reach the device vault. [Offline startup](architecture/device.md#offline-startup) depends on previously cached state.
- **iOS** can start, import and read device books without an instance. [Native storage and sync](architecture/native.md) govern downloads and pending writes.
- Server operations assume the required access to that library and version. Personal writes require an account. Shared edits require [management rights](../apps/server/src/modules/libraries/library-access.ts). Network services can require connectivity even when they run independently of Bookdock.

## Books and reading

| User task | Web device | Web server | iOS device | iOS server | Conditions and differences |
| --- | --- | --- | --- | --- | --- |
| Add EPUB or TXT from a file | Yes | Yes | Yes | Yes | Server uploads require an allowed destination. iOS can import from Files within the app. Signed Xcode builds with the share extension also accept files from the system share sheet. [iOS device import](../apps/web/src/reader-host/shell.js) saves a usable embedded EPUB cover with the book. |
| Search and organize books with shelves, categories and tags | Yes | Yes | Yes | Yes | Shared catalog permissions and personal organization are distinct. |
| Organize or delete a selection of books | Yes | Yes | Yes | Yes | [Web selection](../apps/web/src/features/library/components/SelectionBar.tsx) and [iOS batch actions](../apps/ios/BookDock/BookDock/Features/Library/LibraryView.swift) depend on source and permissions. |
| Restore or empty the personal trash and choose whether to clear reading data when deleting books | Yes | Yes | Yes | Yes | [Web library](../apps/web/src/features/library/Library.tsx) and [iOS library](../apps/ios/BookDock/BookDock/Features/Library/LibraryView.swift) use the [personal trash rules](architecture/library.md#shared-library-trash-boundary). Server trash requires an account with trash enabled. |
| Edit descriptive metadata and cover | Yes | Yes | Yes | Yes | Provider lookup is a separate service below. |
| Browse WebDAV or S3 and import directly | No | Yes | No | No | Web uses an instance storage connection. Selecting a file through the OS is a separate path. |
| Move a device book and reading data into the private server library | Yes | — | Yes | — | Explicit upload from the device book requires a connected account. |
| Read without a live instance | Yes | Yes | Yes | Yes | Server books require a usable full download. Opening a book online alone does not guarantee offline access. |
| Manage offline copies and storage | Yes | Yes | Yes | Yes | Removing a server download clears cached content. Device books have their own deletion and recovery workflow. |
| Navigate contents, search full text and resume | Yes | Yes | Yes | Yes | Search execution depends on publication and download availability. |
| Follow EPUB links, view footnotes and return | Yes | Yes | Yes | Yes | Requires corresponding markup in the publication. |
| Play embedded EPUB video | Yes | Yes | Yes | Yes | [Browser controls](../apps/web/src/features/reader/renderers/FoliateReader.ts) and the [native player](../apps/ios/BookDock/BookDock/Reader/ReadingScreen.swift) depend on supported media and codecs. |
| Customize the text selection toolbar | Yes | Yes | Yes | Yes | [Web preferences](../apps/web/src/features/settings/components/SelectionToolbarPreferenceRow.tsx) and [iOS preferences](../apps/ios/BookDock/BookDock/Features/Settings/SelectionToolbarSettingsView.swift) control which actions appear. |
| Adjust layout, fonts, themes and presets | Yes | Yes | Yes | Yes | Device preferences can apply to both sources. |
| Use automatic page turning and simplified/traditional Chinese conversion | Yes | Yes | Yes | Yes | Reader display operations leave the source file intact. |
| Use the paper curl page turn | No | No | Yes | Yes | iOS offers curl in the [reader mode picker](../apps/ios/BookDock/BookDock/Features/Reader/ReaderAppearanceSheet.swift). It requires Metal and follows Reduce Motion. |
| Add bookmarks, highlights, notes and images | Yes | Yes | Yes | Yes | Offline server writes stay bound to the original account. |
| Create a quote card and save an image | Yes | Yes | Yes | Yes | Web renders a card in the browser. iOS uses a native share sheet. |

Check [Web import](../apps/web/src/features/library/components/UploadSheet.tsx), [device catalog](../apps/web/src/features/local-library/catalog.ts), [remote cache](../apps/web/src/features/remote-cache), [reader](../apps/web/src/features/reader) and [publication behavior](architecture/reader.md). On iOS start with [import destination](../apps/ios/BookDock/BookDock/App/RootTabView.swift), [library](../apps/ios/BookDock/BookDock/Features/Library), [migration](../apps/ios/BookDock/BookDock/Server/BookTransfer.swift), [downloads](../apps/ios/BookDock/BookDock/Features/Settings/OfflineDownloadsView.swift) and [reader controls](../apps/ios/BookDock/BookDock/Features/Reader).

## Editing and export

| User task | Web device | Web server | iOS device | iOS server | Conditions and differences |
| --- | --- | --- | --- | --- | --- |
| Preview and rebuild TXT chapters from rules | Yes | Yes | Yes | Yes | Rebuilding a server edition requires write access. |
| Apply global and per-book text replacements | Yes | Yes | Yes | Yes | Display replacements alone do not rewrite the original. |
| Edit TXT chapters or EPUB contents and XHTML with drafts and diffs | Yes | Yes | No | No | Full editor is outside iOS scope. |
| Resume near a saved position removed by a workbench edit | Yes | Yes | No | No | Web uses revision-bound [opening targets](architecture/editor.md#revision-maps-and-relocation) for local and server editions. |
| Manually edit the table of contents | Yes | Yes | No | No | Same scope decision as the full editor. Rule-based rebuilding remains separate. |
| Export a single book file | Yes | Yes | Yes | Yes | Both clients support format selection and optional replacement rules. A server export requires a connection. |
| Convert between EPUB and TXT on download | Yes | Yes | Yes | Yes | Both Web and iOS offer output format selection for single and batch downloads. |
| Export a copy with replacement rules applied | Partial | Partial | Partial | Partial | Both Web and iOS require effective rules and TXT input or TXT output. |
| Download multiple selected books together | Yes | Yes | Yes | Yes | Both clients prepare the selection per book and package a ZIP with per-book retry on partial failure. Web downloads the file in the browser. iOS delivers it through the system share sheet. |

Downloading a server revision for offline reading does not produce a file with the reader's replacements applied.

Check [Web editor](../apps/web/src/features/content-editor), [device publication edits](../apps/web/src/features/local-library/publication-editor.ts), [download choices](../apps/web/src/features/library/components/DownloadDialog.tsx) and [download representations](architecture/integrations.md#book-download-representations). Compare iOS [chapter rebuilding](../apps/ios/BookDock/BookDock/Features/Library/BookTocRebuildSheet.swift), [reading rules](../apps/ios/BookDock/BookDock/Data/Device/ReadingRules.swift), [book actions](../apps/ios/BookDock/BookDock/Features/Library/BookDetailView.swift), [download sheet](../apps/ios/BookDock/BookDock/Features/Library/BookDownloadSheet.swift) and [export service](../apps/ios/BookDock/BookDock/Data/Device/BookExport.swift).

## Reading history

| User task | Web device | Web server | iOS device | iOS server | Conditions and differences |
| --- | --- | --- | --- | --- | --- |
| Record progress, reading time and session statistics | Yes | Yes | Yes | Yes | Device records stay on the device until explicitly transferred. |
| Add reading time manually | Yes | Yes | Yes | Yes | Applies to personal history. |
| View and manage reading completions | Yes | Yes | Yes | Yes | Completion records are separate from the current reading position. |
| Write a private review | Yes | Yes | Yes | Yes | Publishing to other readers requires an eligible server context. |
| Clear a book's notes, time or entire reading archive | Yes | Yes | Yes | Yes | Clearing personal history is independent of deleting the book. |
| Import a Legado backup ZIP | No | Yes | Yes | Yes | iOS routes the ZIP to the device importer when disconnected and to the instance when connected. |
| Import WeRead highlights and thoughts | No | Yes | Yes | Yes | iOS imports to the device with its local Skill key or with a device Web QR session while disconnected. Instance imports use the account's own service configuration. |
| Import WeRead time, completions and book reviews | No | Yes | Partial | Yes | Device Web QR import stores an undated per-book total. Instance imports support book reviews and available completion metadata, and the Web QR channel imports dated reading time. |
| Link an imported archive to a book | No | Yes | Yes | Yes | iOS links an imported device archive to an existing local book; the server path targets server versions. |
| Update WeRead records after linking the import to a book | No | Yes | No | Yes | Instance imports reuse the mounted binding. The iOS device import list shows mounted entries as linked and disables re-import for their known source identity. |
| Load chapter structure in the book archive | Yes | Yes | Yes | Yes | Web [reads device sections](../apps/web/src/features/reader/hooks/useBookChapters.ts). iOS loads local EPUB and TXT chapter structures; device marks fall back to chapter navigation when no CFI is available. |
| Export reading history as structured files | Yes | Yes | Yes | Yes | Guests with vault access and signed-in users export browser records directly; a global export selects the source when both device and account records exist. iOS offers device and instance export. Available formats depend on scope. |

Check [Web archive actions](../apps/web/src/features/archive/components/ReadingDataManagerButton.tsx), [device archive](../apps/web/src/features/local-library/LocalBookArchive.tsx), [device export](../apps/web/src/features/local-library/archive-export.ts), [server imports and matching](../apps/server/src/modules/reading-imports/reading-imports.routes.ts), iOS [source selection](../apps/ios/BookDock/BookDock/Features/Archive/ArchiveView.swift), [device WeRead import](../apps/ios/BookDock/BookDock/Data/Device/DeviceWeReadImport.swift), [device archive storage](../apps/ios/BookDock/BookDock/Data/Device/DeviceHistoryImport.swift), [chapter and link actions](../apps/ios/BookDock/BookDock/Features/Archive/BookArchiveView.swift) and [export](../apps/ios/BookDock/BookDock/Data/Device/ArchiveTransfer.swift).

## Reader services

Here the columns describe **how the client reaches a service**, independently of book ownership. Direct access can send requests to a third party. Only the connected paths require a Bookdock instance after the app has opened.

| Task | Web without instance service | iOS without instance service | Through a connected instance |
| --- | --- | --- | --- |
| Search for metadata and covers | No | Six built-in sources and installed personal sources. Providers that need credentials use device credentials or a valid grant for the active account. | Both clients use built-in and installed personal sources. iOS can execute a personal account source directly with an account grant. |
| Install and configure personal metadata sources | No | GitHub and ZIP installation and source variables under third-party services | Both clients manage the same account sources. iOS can explicitly transfer a device source to the account or choose which copy to use when the device and account have the same source ID. |
| Look up words in MDX dictionaries | No | Local MDX bundles with optional resources | Both clients query the dictionary service. Upload availability depends on instance policy. |
| Use online dictionary rules and external links | Yes | Yes | Both support account rules. Direct Web requests depend on browser access to the provider. |
| Translate a selection | No | System translation or a configured device AI connection | Both support instance translation. Web uses a separate selected-text request for device books. |
| Read aloud | System voices | System voices, Edge and device services | Web routes Edge and configured services through Bookdock. iOS also offers instance voices. |
| Ask an AI assistant about a device book | No | Device AI connection and local book tools | Both can use connected models. Web and iOS execute enabled TOC, chapter and search tools locally and stream model turns via the [instance gateway](../apps/server/src/modules/ai/ai.routes.ts). [iOS](../apps/ios/BookDock/BookDock/Reader/ReaderAI.swift) also supports direct provider streaming. |
| Use book chat, assistant modes and quick commands | Requires instance AI | Device AI | Connected AI is available on both clients. The selected model determines where context is sent. |
| Import custom fonts and exchange theme packages | Yes | Yes | Both can also use instance resources. Publishing depends on account permissions. |
| Import and export TXT chapter rules and text replacements | Yes | Yes | Device and account rule libraries have separate ownership. Cached account rules can be read-only offline. |

Check Web [metadata lookup](../apps/web/src/features/library/components/book-detail/MetadataLookupDropdown.tsx), [dictionary lookup](../apps/web/src/features/dictionaries/lookup.ts), [speech](../apps/web/src/features/reader/lib/tts-client.ts), [local AI tools](../apps/web/src/features/reader/lib/local-ai-coordinator.ts) and [service requests](../apps/web/src/api/client.ts). Compare iOS [metadata providers](../apps/ios/BookDock/BookDock/Features/Library/BookMetadataEditSheet.swift), [account sources](../apps/ios/BookDock/BookDock/Features/Settings/ThirdPartyServicesSettingsView.swift), [dictionary execution](../apps/ios/BookDock/BookDock/Data/Device/DictionaryLibrary.swift), [translation](../apps/ios/BookDock/BookDock/Features/Reader/ReaderTranslationSheet.swift), [speech](../apps/ios/BookDock/BookDock/Features/Reader/ReaderSpeechSheet.swift) and [AI](../apps/ios/BookDock/BookDock/Features/Reader/ReaderAIChatSheet.swift). See [resource ownership](architecture/resources.md) and [AI execution](architecture/ai.md).

## Connected workflows

These columns indicate which client exposes an action. A server endpoint alone does not establish a client entry point.

| Task | Web | iOS | Server responsibility or limit |
| --- | --- | --- | --- |
| Browse shared libraries, collect books and select versions | Yes | Yes | Visibility, membership and access to individual versions apply. Both clients discover public and password libraries. Web opens invitation links at their instance. Signed-in iOS users paste a link for the connected instance or enter a code in the library directory. |
| Create shared libraries and manage invitations and member roles | Yes | No | Browsing, joining and managing individual versions on iOS do not imply member administration. |
| Publish reviews, discuss ideas, react and view notifications | Yes | Yes | Shared activity follows visibility and account permissions. |
| Edit an account profile and view other profiles | Yes | Yes | Device profile fields alone do not publish an account identity. |
| Create a download link that opens without sign-in | Yes | Yes | Creation requires management rights. This is distinct from sharing a quote image. |
| Manage access tokens and generate a Legado source | Yes | No | The external client uses its own credentials and permissions. |
| Configure WebDAV or S3 as server file storage | Yes | No | Instance configuration is independent of personal import connections. |
| Manage users, registration, guests, invitations and upload policy | Yes | No | Instance owner actions. |
| Start and monitor an instance update | Yes | No | Requires owner access and a supported deployment. |
| List, create and delete instance snapshots | No | No | [Owner API](../apps/server/src/modules/system/snapshots.routes.ts) only. Follow the [deployment guide](deployment.md) for backup and recovery. |

Check [Web settings](../apps/web/src/features/settings/components), [iOS settings](../apps/ios/BookDock/BookDock/Features/Settings/SettingsView.swift), [iOS catalog actions](../apps/ios/BookDock/BookDock/Server/CatalogCommands.swift), [interactions](../apps/ios/BookDock/BookDock/Features/Interactions), [server registration](../apps/server/src/app.ts) and [download link rules](architecture/integrations.md#book-download-links).

## Specialized clients

| Surface | Supported workflow | Boundary |
| --- | --- | --- |
| [E-ink Web reader](../apps/web/src/eink/index.ts) for Kindle and similar devices | Sign in at `/eink`, browse the shelf, read paginated content, adjust page controls, apply replacements and sync progress | Uses the server library and an authenticated account. No standalone device vault in this interface. |
| [Browser extension](../apps/extension/README.md) for Chrome, Edge and Firefox | [Drop files](../apps/extension/src/content.ts) or select EPUB and TXT files and [upload](../apps/extension/src/upload-file.ts) to a private library | Independently released client with a configured instance and token. It does not use the browser's Bookdock device library. |
| [iOS share extension](../apps/ios/BookDock/BookDockShare/ShareViewController.swift) | Hand the first supported EPUB or plain text attachment to the [app inbox](../apps/ios/BookDock/BookDock/App/BookDockShareInbox.swift) for import | Requires a signed build with the extension and a shared App Group. The [public IPA](architecture/releases.md#ios-release) supports import from within the app. |
| [Legado source](../apps/server/src/modules/books/legado.routes.ts) on Android and compatible readers | Browse, search and read accessible versions from the private library and joined shared libraries | Server adapter for external readers. |
| [Bookdock Android device reading](../apps/android/README.md#source-entry-points) | Import and read EPUB and TXT on the device, with reading positions stored by book revision | Development build. Device import and reading are available without signing in. Existing device text rules and the connected account's global rules can apply in the reader. |
| [Bookdock Android reader mode](../apps/android/app/src/main/java/app/bookdock/android/ui/reader/ReaderAppearanceSheet.kt) | [Turn pages with a paper curl](../apps/android/app/src/main/java/app/bookdock/android/reader/PageCurlHostController.kt) by tapping or dragging in device and server books | Development build. The animation uses [OpenGL ES 3.0](../apps/android/app/src/main/java/app/bookdock/android/reader/PageCurlGlView.kt) for paginated, reflowable content and is disabled when the system animator duration scale is zero. |
| [Bookdock Android library](../apps/android/app/src/main/java/app/bookdock/android/ui/library/LibraryScreen.kt) | Browse grid, list and gallery views, organize personal selections, and import EPUB or TXT to the device or server | Development build. Server upload requires an authorized account. Device trash retains the expiry set at deletion. |
| [Bookdock Android directory](../apps/android/app/src/main/java/app/bookdock/android/ui/library/LibraryDirectorySheet.kt) | Organize device books in shelves, categories and tags, manage directories and join shared libraries | Development build. Device organization remains local. Shared library access and server changes require an account and applicable permissions. |
| [Bookdock Android book details](../apps/android/app/src/main/java/app/bookdock/android/ui/library/BookDetailScreen.kt) | Set personal reading status, move books between shelves, edit metadata and covers, collect shared versions and manage shared works | Development build. Shared changes depend on library and version permissions. Collected copies support a personal description. [Metadata lookup](../apps/android/app/src/main/java/app/bookdock/android/ui/library/BookMetadataLookupSheet.kt) uses the connected server. |
| [Bookdock Android download](../apps/android/app/src/main/java/app/bookdock/android/ui/library/BookDownloadSheet.kt) and [link sharing](../apps/android/app/src/main/java/app/bookdock/android/ui/library/BookShareSheet.kt) | Export one readable book as EPUB or TXT, [export multiple books as ZIP](../apps/android/app/src/main/java/app/bookdock/android/ui/library/BatchExportBooksSheet.kt), save or share files, and manage expiring links | Development build. Device export works locally. Original EPUB downloads preserve the file. Links require a connected owner or shared library administrator. |
| [Bookdock Android device migration](../apps/android/app/src/main/java/app/bookdock/android/data/server/BookTransfer.kt) | Upload a device book, catalog metadata, progress and notes to a personal server library | Development build. Requires upload permission. Reviews, reading sessions, completion milestones and replacement rules do not migrate. Preserving an explicitly removed embedded cover requires server support for [removeCover](../packages/shared/src/local-book-transfer.ts). |
| [Bookdock Android connected reading](../apps/android/app/src/main/java/app/bookdock/android/data/server/RemoteReadingStore.kt) | Open accessible server books, download full copies with their note snapshots, and replay queued position and note changes | Development build. Requires an instance account and access to the book. Replay requires the server's reading sync capability. |
| [Bookdock Android manual reading timer](../apps/android/app/src/main/java/app/bookdock/android/reader/ReadingTimerNotification.kt) | Track a [manual session](../apps/android/app/src/main/java/app/bookdock/android/ui/reader/ReaderScreen.kt) for a device or server book, pause or resume from notifications and open save confirmation | Development build. Background timing requires an open reader and an ongoing notification. Android 16+ may promote it to a Live Update with a status bar chip. Earlier versions use a [custom notification row](../apps/android/app/src/main/res/layout/notification_reading_timer.xml) with a cover, elapsed time and controls. |
| [Bookdock Android reader notes](../apps/android/app/src/main/java/app/bookdock/android/ui/reader/ReaderScreen.kt) | Add and edit bookmarks, highlights and ideas with images, and [export selected notes](../apps/android/app/src/main/java/app/bookdock/android/ui/reader/ReaderNotesSheet.kt) as JSON, Markdown, plain text or CSV | Development build. Text ideas are private for device books. Sharing a server idea depends on its source and permissions. Read [shared ideas and discussions](../apps/android/app/src/main/java/app/bookdock/android/ui/reader/ReaderDiscussion.kt) online with source access. [Excerpt cards](../apps/android/app/src/main/java/app/bookdock/android/ui/reader/ReaderShareSheet.kt) support PNG export and Android sharing. System undo for removal remains unavailable. |
| [Bookdock Android text replacements](../apps/android/app/src/main/java/app/bookdock/android/data/device/ReadingReplacementStore.kt) | Apply existing effective text replacements to the EPUB and TXT reading view | Development build. Configure account rules in Web or iOS. Android reuses previously fetched rules offline for the same account and book revision. |
| [Bookdock Android language setting](../apps/android/app/src/main/java/app/bookdock/android/ui/settings/SettingsScreen.kt) | Follow the system language or select Simplified Chinese or English | Device preference available in Settings → General. On Android 13 and later, it also appears in system app language settings. |
| [Scoped external API](../apps/server/src/modules/ext/ext.routes.ts) and [Agent Skill](https://github.com/BookdockDevs/bookdock-skill) | List libraries and changes, manage books, retrieve files, create download links and read personal archives | Token scopes and library permissions both apply. These are API capabilities. Individual integrations can expose a subset. |

## Platform decisions

The tables above describe current behavior. The decisions below guide Web and iOS alignment. Focus on workflows already available in Bookdock. Features new to both clients are outside this effort. A target does not imply a release date.

**Web.** Guests admitted by the instance and signed-in readers can both keep books in the browser. Prefer existing instance services where an account or shared resource covers the task. The instance controls access to the hosted app, while the [browser vault](../apps/web/src/features/local-library/repository.ts) holds device data separately from the account. Clearing site data can remove it, changing origin can make it inaccessible, and server backups omit it. Prioritize reading, editing and exporting records created here. Avoid relying on the vault as the primary destination for years of imported history.

**Native mobile.** A reader should be able to use the device library long term without deploying or joining an instance. Evaluate personal data management, migration and recovery from that starting point. Connecting an account adds services while existing device data retains its owner.

### Alignment targets

The rows above report the implemented workflows and their limits. The remaining platform decisions are listed below.

### Intentional differences

Keep these differences out of parity requests unless the underlying use case changes.

| Client | Task | Rationale |
| --- | --- | --- |
| Web | Run MDX dictionaries in the browser | Account uploads where allowed, instance dictionaries and online rules cover common cases. A browser MDX engine would add parsing, indexing and storage costs. |
| Web | Import Legado or WeRead history into the vault and link archives to device books | Keep migration and matching on the server. [Linking an archive](../apps/server/src/modules/reading-imports/mount-archive.ts) moves records into a target version. Moving them across storage owners would also require recovery and conflict handling. |
| iOS | Full TXT/EPUB editing and manual table of contents editing | Keep the full editor on Web. Use chapter rules, replacements and the export workflow for lightweight changes on iOS. |
| iOS | AI quick commands inside the text selection toolbar | Keep the selection menu compact on mobile. Readers open the AI panel from the selection toolbar to run quick commands. |
| iOS | Speech auto-next/follow toggles, 3× rate ceiling, and account-synced speech settings | Keep iOS speech controls simple with continuous playback, follow highlighting, and a 0.5×–2.0× rate cap. Speech preferences stay device-local because system voices differ across platforms. |

### Deferred and open questions

**Deferred** means outside current alignment work. **Open** means the product scope still needs a decision.

| Status | Client | Task and consideration |
| --- | --- | --- |
| Deferred | Web | Standalone AI, translation and metadata providers. Reuse instance services for device books where available. |
| Deferred | iOS | Shared library member and role administration. Keep administrative workflows on Web for now. |
| Deferred | iOS | Configurable grid card fields, configurable list fields, per-book device indicators in the main catalog, library search expressions, and batch selection for shared-library managers. |
| Deferred | Web and iOS | Direct device connections to WebDAV or S3. Use file pickers where possible and consider native cloud storage, including iCloud, alongside backup and sync later. |
| Deferred | Web and iOS | Apply replacements while preserving EPUB output from an EPUB input. This would extend both clients beyond current Web export. |

**Separate Web reliability review.** Evaluate requesting persistent browser storage and explaining site-data removal, origin changes and backup limits in storage settings. These are suggestions outside the alignment targets.

## Maintenance

Follow the [developer guide](README.md#documentation-maintenance). When reviewing a difference, trace the action from its entry point to the actual data or service, state the user-visible limit and link the relevant implementation. Update support cells when behavior changes and retire completed targets. Preserve applicable scope decisions. Keep verification results with the change as described in the [iOS verification guide](../apps/ios/README.md#verification).
