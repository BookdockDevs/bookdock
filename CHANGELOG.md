# Changelog

All notable changes to Bookdock are documented here.

## [Unreleased]

### Added

- The external API now includes `readStatus`, `progress`, `lastReadAt`, and `pinnedAt` on `GET /api/v1/ext/books` and `GET /api/v1/ext/books/:versionId` (for private libraries), adds `readStatus` and `pinned` filters along with `author`, `lastReadAt`, and `progress` sorting, supports updating private `readStatus` and `pinned` on `PATCH /api/v1/ext/books/:versionId`, and adds `POST /api/v1/ext/books/batch` for batch organization under `ext:update-book`.
- Manual reading records on Web, iOS, and Android now support selecting start and end chapters (in addition to percentage progress) for books with chapter offsets or word counts, converting selections into compatible progress ranges, supporting single-chapter logging, and remembering your preferred input mode and start-time toggle on the device.
- Web read-aloud and Media Overlay playback now offer sleep timers. Read-aloud can stop after 15, 30, 45, or 60 minutes or at the end of the chapter, showing the countdown in the panel and on the floating player; the Media Overlay pill has a sleep timer button that cycles through 15, 30, and 60 minutes, end of chapter, and off. Playback pauses when the timer or chapter limit is reached.

### Changed

- Web library cards show `<1%` for early progress and cap rounded percentages at 99% until you reach the end. Book details offer Continue Reading even when the last recorded progress is zero.
- Web book details and the cover editor can show the cached library cover while the larger image loads.
- You can paste images directly into the text box when editing an idea on the Web. Image previews now have a close button.
- The Web library uses import time when sorting never-read books by recent activity without changing `lastReadAt`. Recently Read only includes books marked as reading with a recorded last-read time, even at zero progress.
- On the Web, you can now edit, share or delete your own ideas directly from activity and notification details. Library managers can also delete ideas they moderate.
- On iOS and Android, tap an illustration in a reflowable book to zoom, save or share it. Discussion details now link to the book and let you jump to the quoted passage when available.
- Android and iOS now follow the Web reader’s manual timer behavior. Leaving the reader suspends timing for a configurable grace period, and closing the save dialog keeps the timer paused for later. The iOS Live Activity can still keep timing in the background.
- Qidian metadata lookup now returns larger 600px covers and fills book tags from reader tags instead of editorial labels. Existing 300px cover URLs remain supported.
- The Web book detail view and cover editor now load a higher-resolution cover, while lists and grids keep the smaller cached thumbnails.
- The Web book detail view reuses loaded details for 60 seconds, matching the mobile apps.
- The Web reader now prepares a book while you pause on its detail page or hover a card, and keeps that prepared opening reusable for 20 seconds.
- Revalidating an already open Web reader now reads only book metadata and progress, instead of reloading the full publication state on focus or reconnect.
- Moved the source library out of the Web book detail header into the metadata grid (clickable to open the shared library and refreshed when a library is renamed), and added it to the More Info section on iOS and Android. On wide screens, the Web book detail header keeps status, category, and tag chips on a single line with overflowing tags folded into `+n`.
- Added a quick add-record button to the top bar of the Web reader's reading data panel, removed redundant document icons from Web AI chapter reference rows, and matched the Android reader data sheet's height and presentation to the contents and notes sheets.

### Fixed

- Web API reads now time out after 30 seconds and retry once after a brief network failure, instead of waiting indefinitely; writes still do not retry on their own.
- The Web reader keeps your view steady when synced progress points to text already on screen or arrives after you have continued reading.
- Fixed continuous scroll keeping disconnected chapters after jumping to another chapter, which could scroll into a previously loaded chapter or skip intermediate chapters, and ensured preloading resumes for the new chapter.
- Book reviews now accept titles up to 200 characters and bodies up to 100,000 characters, matching the editor limits instead of rejecting longer input at the server.
- The Web app now loads the latest app shell on a normal page load or refresh after an update, instead of serving the previous build from the offline service worker cache; hashed assets remain cached for offline use.
- Downloading or copying a book cover now fetches the current image instead of a browser-cached earlier cover after the artwork changes, and unversioned cover requests revalidate instead of caching immutable responses.
- Web metadata lookup now lets you apply a result that only adds tags or fills an empty category without updating the cover, and no longer overwrites an existing category unless "Replace existing" is selected, matching iOS and Android.
- Clicking or selecting text covered by read-aloud sentence or word highlights no longer acts as an annotation click or shows a pointer cursor; highlights no longer intercept taps or selection in the reader.

## [0.8.20] - 2026-12-27

### Changed

- The Web reader shows the reading theme immediately when opening a book. If the first page takes longer than 350 ms, the loading indicator fades in. The background overlay fades away once the page is ready, and screen readers can identify book and chapter loading separately.

### Fixed

- Fixed a Web reader hang when reopening a server book from the library with cached reading progress.

## [0.8.19] - 2026-12-26

### Highlights

- Bookdock for iPhone and iPad has reached 1.0.0. Use it as a standalone offline reader or connect it to your self-hosted library. An unsigned IPA is available for self-signing on iOS 17 or later. [iOS 1.0.0 release](https://github.com/BookdockDevs/bookdock/releases/tag/ios-v1.0.0)
- Set daily and weekly reading-time goals and an annual target for books finished. Your goals sync between Web and compatible iOS clients on the same account.
- Pick up a server book in the Web reader from a newer position saved on another device.
- Search the Web library by title, author, or series, with an option to include more book details.

### Added

- The Reading Goals card replaces the reading statistics banner on the Web library home. Signed-in readers can see progress beyond 100%, and on wide screens the card also shows reading time by day for the current week and the current streak. Use the Home reading goals setting to show or hide the card.
- The external books API accepts an optional `searchScope` parameter. Legado book search uses the full metadata scope.

### Changed

- The Web reader keeps cached text visible while checking for a newer saved position and resumes there automatically when it finds one. It checks again when you return to the reader tab, reconnect, or move the pointer after a period of inactivity. Recently Read and library views sorted by last read refresh when you return to the library or switch back to its tab.
- Switch the Web library search scope to All Info to include descriptions, publishers, ISBNs, subjects, categories, and tags. The browser remembers your choice.
- The Web bookshelf combines cover ratio and fit into one Cover Display setting with Fit Full Cover, 2:3 Crop, and 3:4 Crop. Fit Full Cover preserves the image's proportions and aligns it to the bottom of a 2:3 slot. Grid covers use an inset outline and shadow.
- The Web reading archive and reading statistics follow the Show Hidden setting. Owners can still open a hidden book's archive directly.
- Web reading statistics, archives, and goals use the same duration format. Positive durations under a minute show as “< 1m”, and cumulative time stays in hours, with minutes omitted for whole hours and totals of 100 hours or more. Goal percentages and progress arcs use displayed whole minutes and reach 100% only when the target is met.
- When you switch themes, the Web reader updates the current chapter's colors in place.
- Clicking a single idea opens a compact preview beside the passage. Passages with multiple ideas open the full list. In scroll mode, the selection toolbar and idea, dictionary, and translation popups follow their source text.

### Fixed

- Clicking anywhere in the Web editor's Import Chapters drop zone opens the file picker.
- Fixed the tinted ring around Web book covers in dark mode.
- Web notifications and settings for AI, dictionaries, text replacements, and TOC rules keep the last loaded data visible if a background refresh fails.

## [0.8.18] - 2026-12-24

### Highlights

- Export reading time and notes for browser-stored books, even when offline or browsing as a guest.
- Ask the Web AI assistant about device books with chapter lookup, full-book search, and citations that take you back to the source.
- Resume reading after TXT and EPUB edits with better recovery when the original passage has moved or been removed.

### Added

- Web readers can export reading time and notes for one browser-stored book or their entire device library. Signed-in readers can choose device or server records when exporting across books.
- The Web AI assistant can use the table of contents, chapter text, and full-book search for device books. Replies stream with clickable citations and respect the selected reading scope, model, and tools.

### Changed

- The Web read-aloud player prefers sentences whose beginning is visible on the current page, adapts sentence and word highlights to the reading theme, and buffers more short sentences during online playback.
- The Web end-of-book page links reading time, reading days, and note counts to the relevant Statistics or Notes view for signed-in readers. It localizes dates, units, and rating labels, shows placeholders while statistics load, and hides the completion rank for guests. Scroll mode adds spacing and a divider, while paginated mode centers the final page and hides its headers and footers.
- Web reader headers and footers size their columns independently. A chapter title in the center slot can use the full row when no other fields are configured, and configured fields keep their space while their text is unavailable.
- The Web reader displays device EPUBs before calculating missing word counts and updates the count in the background without reopening the book.
- Duplicating a Web reading theme, palette, CSS card, or highlight rule now saves a copy immediately and reports failures. Readers can copy shared instance resources and their referenced images without owning the originals. Image copies are uploaded when signed in.
- When the active palette, CSS, and highlight rules uniquely match a library theme, the Web reader shows that theme as selected without changing the saved selection. CSS cards now support up to 32 images, up from 8.
- Web AI conversations stop resuming automatically after four hours of inactivity. Unsent drafts and chapter references are kept. Threads created by background tasks keep their original reading scope, tools, and mode, and can switch models.
- The Web shared library has a saved sort preference of its own, defaulting to newest added. Switching libraries clears the URL sort, unsupported shared-library sort options fall back to the saved preference, and the trash keeps its own sort.
- Web library cards, list rows, and Recently Read hide progress below 0.5%. Covers use softer corners and a more consistent spine treatment. In full-cover mode, borders, shadows, and badges follow the artwork. A divider separates Recently Read from the library below.
- The server batches revision and cover palette lookups for the Web bookshelf. The Web reading archive reuses cached covers when the original book is unavailable.
- The external catalog API can reuse completed sync cursors after a server restart while the cached cursor is available. It rechecks visibility before serving cached pages after catalog changes.
- Web metadata settings mask saved API keys. The key field can be left blank to test a saved key, and readers can replace or clear it from the same dialog.

### Removed

- Removed the Regex badge from Web text replacement lists. The regex switch remains available in the rule editor.

### Fixed

- When a TXT or EPUB edit invalidates a saved reading position, the Web reader tries nearby surviving text or a reliably matched chapter. If an open reader cannot recover after an update, it keeps the current page and shows a notice.
- Pressing Enter in the Web TXT editor starts a new paragraph with a visible gap. Backspace or Delete removes the break in one step, and undo reverses the edit. Pasting plain text treats single line breaks between text lines as paragraph breaks and preserves existing blank lines.
- The Web TXT editor keeps the current chapter visible after saving while edit permissions are checked. Saving edits to a server TXT or EPUB book also clears its stale reader startup cache.
- Switching between paginated and scroll modes preserves visible text and reading position. In paginated mode, backgrounds from older TXT chapters no longer cover the selected palette or wallpaper.
- Reduced layout shifts when opening EPUB chapters or restoring progress, including on text-only pages after an illustration. Scroll-mode chapter jumps also flicker and shift less.
- Web read-aloud word highlights stay aligned when sentences share a text node or the narration skips links. With automatic page turning enabled, highlights can follow a sentence across pages.
- The Web app warns readers when offline notes containing their own text are rejected because a book revision or permissions changed.
- The Web archive import dialog refreshes the match preview every time it opens and allows confirmation only after loading succeeds. If the match changes before confirmation, the dialog warns the reader and refreshes the preview.
- Publishing a reading theme to the instance saves the corresponding personal theme changes in the same transaction, preventing a failed publish from leaving the settings partially applied.
- Recently Read strips no longer clip card borders or shadows at the edges, and overflowing text stays inside the edge fade.

## [0.8.17] - 2026-12-17

### Highlights

- Added online and external dictionary rules alongside MDX dictionaries, with built-in presets, JSON import/export, CSS/JSON extraction, optional server proxy, and standalone local management without signing in.
- Added device-local TOC rules and text replacement rules for guest and offline reading, with read-only cached snapshots of signed-in account rules when offline.
- Refreshed the Bookdock brand logo and refined the Web reader, popups, and excerpt share card experience.

### Added

- Added online and external dictionary rules alongside MDX dictionaries across Web and Server, including built-in presets (Zdic, Youdao, Chinese Wikipedia, Free Dictionary, Baidu Baike, and Google Search), JSON rule import/export, CSS/JSON definition extraction with live preview and optional server proxy, and standalone device-local dictionary management without signing in.
- Added device-local TOC rules (with built-in presets) and text replacement rules for guest and offline reading, along with read-only cached snapshots of signed-in account rules when offline or when the server is unreachable.

### Changed

- Refreshed the Bookdock brand logo across Web, browser extension icons, and iOS app/launch icons with a balanced twin-sail open-book mark and adaptive light/dark palette.
- Improved Web reader dictionary and translation popups with selection-anchored adaptive heights, a headword and external-link header layout, wider theme-tinted selector pills, and refined dictionary iframe typography with thin themed scrollbars.
- Preloaded switched Web reader fonts before applying style changes and retained recently used device font URLs, reducing default-font flashes when switching fonts in the reader.
- Improved the Web excerpt share dialog and full-screen overlays for smoother opening and scrolling (removing full-viewport backdrop blur and optimizing the preview scroll surface), added inline copied confirmation on the copy-image button, auto-centered off-screen selected options on open, and added dynamic edge fade masks to overflowing option rows.
- Switched Web settings list toggles (Dictionaries, Text Replacements, TOC Rules, TTS Services, AI Prompts, and Access Tokens) to optimistic per-item updates so toggling one entry no longer dims or flashes the rest of the list, and aligned offline read-only notices into consistent in-card banners.
- Rebuilt the E-Ink Web client bundle with updated safe-area inset and scroll-mode page background handling.

### Fixed

- Fixed Web reader highlight overlap darkening and underline crowding at tight line heights across text selection, marker highlights, search results, TTS, and underlines.
- Fixed exported Web excerpt share cards showing an oversized blank gap below paragraphs that reflowed to fewer lines, by preserving exact fractional font sizes and natural paragraph heights during export.
- Fixed WeRead metadata lookup and reading-history imports failing on upstream minor version updates by updating the gateway version and allowing non-fatal upgrade notices alongside valid responses.

## [0.8.16] - 2026-12-12

### Highlights

- Redesigned the Web TXT and EPUB editors with on-demand chapter loading, offline cache reuse, persistent undo/redo history, and upgraded draft diff dialogs with history time-travel.
- Replaced reading rounds with independent book completion milestones, displayed as dedicated cards in the Web reading archive timeline.
- Improved Web TXT chapter importing and outline organization with an insertion marker, resume suggestions, and drag-and-drop nesting.

### Added

- Track book completion milestones independently of reading sessions across server and device libraries. Marking a book as Finished automatically records a completion date (once per day), and retroactive record entry now supports saving a completion date on its own without entering duration or progress.
- View, edit, and delete completion milestones directly inside the Web reading archive’s Reading Details timeline, with inline date editing via a calendar popover.
- Choose where to import chapters in the Web TXT editor by placing the insertion marker in the outline or jumping after the current chapter or volume. The preview suggests where to resume based on that position, and lets you inspect skipped chapters or pick a different starting chapter.
- Drag chapters and volumes before, after, or into other entries in the Web TXT editor’s outline. Moving a volume moves its nested chapters with it.
- Persist undo/redo history (up to 100 steps) in browser-local recovery drafts for both Web TXT and EPUB editors, keeping redo history intact even after undoing back to the saved state.
- Browse and step through draft undo/redo history directly inside the Web TXT and EPUB diff dialogs, including clickable step jumps, a “vs Saved” / “This step” view switch, and restoring any historical state to the draft without discarding redo history.

### Changed

- Simplified reading tracking by decoupling reading sessions, reading status, and completion milestones. Reopening a finished book no longer changes its reading status automatically, and switching away from Finished keeps historical completion dates intact.
- Unified Web reader chapter remaining-time estimates with each book’s reading-ledger speed, keeping estimates consistent with reading archive statistics and unaffected by tab switching.
- Web TXT and EPUB editors now open server books with the table of contents and current chapter, load other chapters on demand, and upload only changed chapter content and structure when saving.
- Web TXT and EPUB editors reuse matching offline book caches locally when available, and reuse cached reader manifests and resource sessions otherwise, reducing network requests and suppressing brief loading flashes on fast loads.
- Changing the TOC rule for a server TXT book previews the new chapter layout on the server against the current draft (including unsaved edits and chapter moves), and can be applied to the draft and resumed after reopening.
- Web TXT chapter import now decodes files in the browser first, keeping imported heading levels aligned with the preview and preserving the book’s current TOC rule.
- Redesigned the Web TXT and EPUB draft diff dialogs with character-level inline highlights, directional context expansion, inline title diffs, heading-level badges, consolidated reorder summaries, and unified added/deleted chapter cards. The EPUB diff dialog mirrors the workbench’s TOC and Files tabs with an integrated Text/Source switch.
- Typing undo grouping in the Web TXT and EPUB editors now merges contiguous edits at the same position regardless of typing pauses, starting a new step on cursor moves, newlines, large pastes or deletions, and structural edits.

### Removed

- Retired reading rounds, round-switching actions, and per-round summary metrics from the server API, database schema, and Web reading archive.
- Retired the separate per-progress reading-speed sample window from progress updates and reader state.

### Fixed

- In Web reader scroll mode with separate page and outside background colors, header and footer pills now match the underlying page column or outside surface color based on their position.
- Reader context menu items now follow the active reading theme’s hover and text colors instead of using hardcoded light gray backgrounds.
- The Web TXT editor’s TOC rule dialog keeps its size and action buttons steady while loading a new preview.
- Saving in the Web EPUB editor keeps the current chapter open so you can continue editing in place.
- Visual edits in the Web EPUB editor preserve compact self-closing tag syntax (such as `<img/>` and `<br/>`) when the original chapter uses it, avoiding unnecessary whitespace diffs in XHTML source.

### Upgrade notes

- The server applies migration `0074` on startup, replacing `reading_rounds` and `reading_round_stats` with `reading_completions`. Existing finished rounds and finished book states are automatically migrated into completion records, and existing reading sessions are preserved.

## [0.8.15] - 2026-12-06

### Highlights

- See how much time is left in the current chapter in the Web reader, with EPUB estimates based on the chapter’s own text.
- Choose whether to show period comparisons in the Web reading archive, which can now fill in missing word counts for device EPUBs.

### Added

- Add “Time Left” to any Web reader header or footer slot to see the current chapter’s estimated remaining reading time. If no visible slot shows it, the estimate appears in the toolbar.
- Use “Show period comparison” in the Web reading archive’s settings to show or hide comparisons with the previous period on the overview cards. The option is on by default, and your choice is saved in the current browser.

### Changed

- The Web reading archive uses word counts from device EPUBs to estimate how much you’ve read. For books already on the device, it can fill in missing counts when the book file is available.
- The Web reader and book menus check offline cache status for the book you’re using. Restoring a personal server book’s reader tab after a browser restart reuses the saved position and chapter loaded at startup.
- The Web shelf reuses recently loaded device book covers when you return from the reader, reducing placeholder flicker.
- The Web reader prepares built-in font previews as soon as it opens, so opening reading settings directly to the Fonts tab is smoother.

### Fixed

- The Web reader follows EPUB table of contents links for chapter word counts and time estimates. Chapters that share a content file or span several files now use their own text, including in books already in your library.
- In manual timer mode, the Web reader samples reading speed only while the timer is running. It also ignores unusually slow samples so idle tabs don’t inflate chapter time estimates.
- Reopening a fast-loading book in the Web reader gives device and server fonts more time to load before showing the first page, reducing flashes of the default font.

## [0.8.14] - 2026-12-05

### Highlights

- Broadened Duokan EPUB compatibility in the Web reader, including fullscreen covers, edge-to-edge chapter headers, image galleries, and vertical comic scroll mode.
- Improved EPUB page backgrounds and dark reading themes so book artwork moves with page turns and light paper textures stay readable at night.
- Eliminated font list flicker in Settings and the reader, and fixed the offline download for Chill Jinshu Song.

### Added

- Added broader Duokan EPUB compatibility in the Web reader: tall-screen `~slim` cover variants on fullscreen cover pages, `duokan-page-fitwindow` illustration centering, horizontal swipe `.duokan-image-gallery` carousels, `.duokan-image-single` captions in the image viewer, `vertical-comic` scroll layout from `META-INF/duokan-extension.xml`, and cross-platform font fallbacks for `DK-*` built-in font names.

### Changed

- In Web EPUB pagination, book backgrounds move with their text during page turns, and two-page spreads preserve each page’s own background.
- Dark reading themes apply a subtle translucent theme wash over book page background images across both paginated and scrolled modes, and lift dark book-authored text colors (while clearing light text shadows) so light paper textures and colored headings stay readable at night.
- Deferred EPUB images now start fetching immediately while still deferring DOM mutation until after first paint, and pending `alt` placeholder text is hidden until images finish loading (for example when toggling Clean Reading off).
- Font management lists in Settings and the theme font library update device font faces incrementally when a font is downloaded, imported, or removed instead of tearing down and reloading every entry; unrenamed built-in fonts continue using their bundled preview subsets.
- Downloaded built-in fonts keep their bundled preview subset in the CSS fallback stack, and the reader prewarms enabled built-in preview subsets and local device fonts during idle time so expanding "More fonts" in reading settings no longer flickers.

### Fixed

- Fixed `duokan-bleed` chapter header images failing to bleed edge-to-edge due to mismatched layout variables and book margin rules; scroll mode now aligns bleeds with page padding and centered narrow cards while keeping mid-page top bleeds from overlapping preceding content.
- Fixed `duokan-page-fullscreen` covers stretching out of aspect ratio or collapsing behind positioned ancestors; fullscreen covers now preserve aspect ratio with a black backdrop, support tall-screen `~slim` artwork in SVG covers as well, and clean up when switching to scroll mode. Single-image covers in older table layouts also occupy one page and wait for their artwork before appearing.
- Fixed scrolled-mode decorative paper backgrounds stretching short text chapters to tall portrait image heights on wide desktop screens; only image-only pages without text expand to the scaled image height, while short text pages with a background image fill at least one viewport height cleanly.
- Fixed image-led volume headings (`<h1><img/>...</h1>`) being tagged as text chapter titles, which prevented their full-bleed artwork from reaching the top of the page.
- Fixed Web reader footer chapter word counts reading the wrong chapter when EPUB spine indices are offset from TOC entries (such as cover or front-matter sections).
- Excluded hidden footnote and endnote containers (such as `.duokan-footnote-content`, EPUB3 note `aside` elements, and inline hidden nodes) from Web reader search, chapter word counts, and TTS narration.
- On mobile browsers, scrolling with the page header hidden keeps text clear of the top safe area.
- Updated the download source for the built-in Chill Jinshu Song (`chill-jinshu-song-gb`) font to `ChillJinshuSongPro_Regular.otf` (~27 MB), resolving browser OpenType validation failures that caused downloads to fail after transferring.
- Wait for local device and offline font blob URLs in parallel with book loading before revealing the initial reader page, preventing a brief flash of the system fallback font when reopening a book.

## [0.8.13] - 2026-12-04

### Highlights

- Reopen Bookdock in a new tab while offline and keep reading books stored on your device.
- Preview 11 built-in Chinese fonts in their own typefaces and download your favorites for offline reading.

### Added

- After Bookdock has loaded online, the Web app can reopen the shelf, reading archive, settings, and device books while offline. This works on production sites over HTTPS and on localhost.
- Built-in fonts work online without downloading. Download a font to use it offline, cancel a download in progress, or remove the offline copy from Settings.
- The download dialog shows transferred size and percentage when available, elapsed time while an export is being prepared, and progress when packaging multiple books as a ZIP. You can cancel from the dialog.

### Changed

- The default private shelf and reader make fewer requests on opening. Notifications, statistics, and library sync load after the first screen. The reader prioritizes the current chapter and reuses it when it has already been fetched.
- Book notes and reviews in the reading archive load in pages and show totals for the whole book. The archive overview loads the current and previous periods together.
- Repeating an EPUB export of an unchanged TXT book reuses the generated file.
- The Web reader defaults to 24px text, 1.8 line height, 0.5 letter spacing, and 40px vertical page padding. The left header is blank and reading statistics on the main shelf are off by default. Existing reading preferences are preserved.
- Signed-in users can keep using the device shelf, reading archive, settings, and device books offline even when guest access is disabled. Unauthenticated visitors are still directed to sign in when guest access is off, and server content continues to follow the instance’s access settings.

### Removed

- Removed Literata and the English serif and sans-serif options from font pickers and share cards. Existing references fall back to the system sans-serif font.

### Fixed

- Setting paragraph spacing below 1em in the reader now reduces the gap between paragraphs.

## [0.8.12] - 2026-12-03

### Changed

- After a long reading session, the Web app can show cached library and archive pages while it refreshes them in the background. The reader’s Data sidebar keeps the previous reading statistics visible while updated data loads.
- Book details show the full cover image without cropping or a frame.
- Incremental library sync now includes series and cover metadata, along with reading progress for private libraries and collection status for shared libraries.

### Fixed

- The E Ink reader applies the saved dark theme before loading, preventing a white flash at startup. Bottom controls also use softer gray press feedback.
- In continuous EPUB reading on a touch screen, dragging toward the previous chapter at the start of the loaded content can load that chapter even when the page bounces at the top.
- Retrying an upload of a device TOC or text replacement rule no longer creates a duplicate on the server.

## [0.8.11] - 2026-12-01

### Added

- Personal metadata sources can declare settings such as API keys and site URLs. Configure them in Settings and see which required fields are still missing. Secrets are encrypted at rest, and Settings shows only whether a secret is set.
- Connected clients can refresh a library incrementally with `GET /api/v1/ext/books/changes` and the `ext:books` permission. If a cursor expires, the client can fetch a fresh snapshot.

### Changed

- EPUB note popups fit their content, follow the reading theme, and open as a bottom sheet on touch screens. You can copy the note text or open its location in the book when a link is available.
- The Web reader shows a notice when it reaches the rendering limit for automatic highlights in a section.
- Text replacement match counts for server EPUB and TXT books run on the server, so the browser can show counts without downloading the whole book.
- The Web reader’s manual reading-time entry offers presets of 15 minutes, 30 minutes, 1 hour, and 2 hours.

### Fixed

- The Web reader opens more EPUB notes reliably, including mixed reference styles such as `[11]` and `(1)` and Duokan notes that store text in image descriptions. Image-only note links also work in Clean Reading mode.
- After following an in-book EPUB link, you can return to where you were reading. Following a note’s return link closes the popup and keeps the original passage in view.
- Overriding an EPUB’s font preserves the relative sizes of body text, headings, and notes.
- When a reading position conflicts with a newer save, the Web reader keeps the current page open and resumes from the latest confirmed position the next time you open the book.
- The settings API can reject outdated saves of reader settings and personal themes when the client supplies the values it last read.
- Retrying offline idea sync reuses the original idea and confirmed image uploads. Edits made during the upload sync separately.
- Automatic reading time synced after starting a new round is credited to the round in which it was recorded.
- Saving a private book’s details preserves additional metadata stored with the book.
- Book details display just the date when publication metadata contains a full ISO timestamp.
- Book descriptions in Legado indent each line consistently.

### Upgrade notes

- The server applies migrations `0072` and `0073` on startup. They add idea sync receipts and support for personal metadata source settings. Existing ideas and source installations are retained.
- Replacing a personal metadata source package clears its saved settings. Enter the required values again after installation.

## [0.8.10] - Unreleased

### Highlights

- Insert, delete, or move chapters in the server TXT workbench while keeping reading positions, notes, bookmarks, highlights, and read coverage in unchanged chapters. The fix covers chapters with identical titles and text and works across successive saves.

### Changed

- Shortened messages about saving book edits, reading data that could not be matched after an edit, and saving or publishing themes and cards. Warnings about missing theme images and full local image storage are also shorter.
- The notification popover has a more compact layout. The bell is highlighted while the popover is open, and each unread item has a dot on its avatar. Timestamps appear next to the notification text.
- Click anywhere on the additional-fields row to expand book metadata. The Add tag button appears before existing tags, and the search field stays visible as you scroll through results.
- The notification popover and download-link dialog show loading placeholders shaped like the content they replace.

### Fixed

- TXT and EPUB workbenches clear the saved local draft before refreshing, preventing false conflict prompts. Reopening an edited server book loads the updated table of contents and reading position.
- The reader stays on the requested chapter if the layout changes during loading. When a saved position falls on invisible whitespace, the reader opens at the start of that chapter.
- Toasts stay at the bottom of the window when there is room, including when a desktop upload dialog sits above them.
- Legado keeps TXT paragraph breaks intact while applying replacement rules, so regular expressions meant for a single line respect paragraph boundaries.
- Filtering a dropdown keeps it above or below its button as long as it still fits on the same side.

### Upgrade notes

- The database upgrade rebuilds the bookmark and highlight indexes and keeps existing records. Reusing a location in a later content revision can no longer block a save.

## [0.8.9] - 2026-11-24

### Highlights

- Share an EPUB or TXT download link that recipients can open without signing in.
- Use the external API to update your library and read your personal reading archives.

### Added

- Create download links from the book details or context menu for server books you manage. Choose an expiry or keep the link permanent, then copy, regenerate, or revoke it. Downloads preserve the book’s format and use the text before any reader replacements.
- The external API can get or create a download link and revoke it with `ext:download-link`. Get-or-create returns the existing link and its current expiry when the link is still valid.
- External clients with `ext:update-book` can edit a book’s title, authors, description, category, and tags in a specified library, and move private books between shelves.
- External clients with `ext:reading-archives` can read their account’s date-filtered reading statistics and archive list, or view a book’s reading data, notes, and reviews.

### Changed

- The external book list can filter by author, category, tag, and private shelf, and can sort across libraries.
- Saving or publishing a reading theme or card now confirms completion. AI quick command imports report their results, and interrupted batch deletions of quick commands, dictionaries, or instance theme items report how many items were removed and let you retry the rest.
- New access tokens appear at the end of the list. Permission summaries use the same order as the permission picker, and hovering shows the full summary.

### Fixed

- The E Ink reader applies text replacements to chapter text, headings, and the table of contents. It respects per-book rule toggles and applies individual corrections at their target passages.
- Invalid reading links show a return-to-library action and a “Book not found” tab title. If the book opens but the table of contents fails to load, you can retry from the table of contents panel.
- Account settings and keyboard shortcuts retry quietly after temporary sync failures and resume syncing when the connection returns. A rejected change stays pending and shows an error.
- The AI panel warns when an answer cannot be saved to local history and lets you retry syncing background task status or results.
- Moving an instance theme or card to personal scope now completes, and deleting an instance item confirms the result.
- External book details work for editions beyond the first 100 results and can target a specific library. Trash requests honor the specified private library and reject shared-library targets.

## [0.8.8] - 2026-11-23

### Highlights

- Edit EPUB XHTML directly and see your changes in a live side-by-side preview.
- Create and edit TXT chapter rules while previewing how they divide a book.

### Added

- The EPUB workbench offers Preview, Source, and Split modes for editable XHTML. The source editor highlights XML syntax and checks XHTML before saving. Split view keeps showing the last valid preview while the source contains an error.
- Browse the EPUB archive by folder in the Files tab. Open editable chapters and preview supported images, stylesheets, and package files.

### Changed

- Create or edit reusable TXT chapter rules from the book details or the workbench, then preview the updated chapter list. Book-only rules can still be edited in either place.
- Moved Discard draft into the change review dialog for both TXT and EPUB, so you can inspect the changes before discarding them.
- Updated the Bookdock logo and browser tab icon across light and dark themes.
- Unified form controls across the library, settings, and reader. Reader header and footer choices follow the reading theme, dropdowns support keyboard navigation, and continuous scroll and Chinese conversion options fit on one row each.

### Removed

- The EPUB Files tab no longer offers drag-and-drop reordering of the book’s reading order. The Table of Contents tab still supports reordering TOC entries.

### Fixed

- Fixed automatic highlights disappearing or shifting when switching between scrolling and paginated reading.
- Fixed clipped content in the EPUB preview and at the bottom of the TXT editor. EPUB previews also avoid missing-resource warnings for embedded data URLs and CSS fallback references.
- Fixed EPUB drafts showing a source change after the original text was restored in a file with CRLF line endings.

## [0.8.7] - 2026-11-22

### Highlights

- Build reading themes from reusable palettes, wallpapers, CSS cards, and automatic highlight rules. Try a draft in the book you are reading.
- Choose separate day and night themes, tailor the appearance of a single book, and share themes with their images.

### Added

- The reader and Settings share a theme library and editors. In scrolled reading, palettes can set separate book-page and surrounding colors and add a wallpaper. Custom CSS can style TXT and reflowable EPUB text and reference images and reading fonts.
- Automatic highlight rules can match text or regular expressions and apply colors or lines to the whole match or individual capture groups. The editor shows the result on sample text.
- Import and export themes or individual cards as ZIP packages with their images. Signed-in users can use their theme library and images across devices. Instance owners can make themes and cards available to members and guests.
- Export uploaded fonts, device fonts, and dictionary source files from Settings. Edit mode supports batch deletion for fonts and dictionaries you can manage.
- Import, export, and batch-delete AI quick commands from Settings.

### Changed

- Per-book reading settings now override font, layout, display, and theme independently. Turning off a group restores its inherited settings. Switching reading presets keeps the current theme.
- The desktop reader remembers separate widths for pinned and floating sidebars and preserves the visible note or AI message when switching between them.
- The AI conversation history is easier to scan, and message actions keep their space so bubbles stay still on hover or focus. Reader menus have clearer contrast on light and warm backgrounds.
- The sidebar shows the notification bell once the account has a record. Book batch actions report how many books were affected, and English notifications for trashing, restoring, or permanently deleting one book include its title.
- Removed entry-count limits for AI quick commands and assistant modes, personal metadata sources, book tags and authors, local AI history and batch selections, and library hide and order lists. TOC and text replacement rule packages are limited by file size.
- Raised selected-text translation and server TTS inputs to 20,000 characters, dictionary queries to 500 characters, and dictionary imports to 64 files. Increased limits for reviews, ideas, profile bios, book metadata, and attachments. Device TXT imports can include up to 30,000 chapters, and WeRead imports can scan up to 400 review pages.
- AI chat accepts up to 32 chapter references and 50,000 characters per prompt, with more room for tool output. Quick commands support up to 20,000 characters. The default `AI_RPM` is now 20.

### Fixed

- The table of contents waits for automatic scrolling to finish before showing the button for locating the current chapter. Table of contents rules with unsupported regex syntax are caught before saving or previewing.
- Rapid settings changes, such as toggling fonts, survive saving without being overwritten by an older server response.
- Full-book search skips unreadable or timed-out chapters and keeps partial results if scan timeouts total about 30 seconds. Plain-text searches show a general timeout message. Server searches allow one active search per user and up to four across the instance.
- EPUBs with unreadable or oversized navigation files still open with a table of contents based on the spine.
- AI connection forms mark the Base URL as optional. Account forms display the correct username and password length limits, and the browser extension explains when a drop exceeds 2,000 files.

### Upgrade notes

- Existing custom themes keep their IDs and become available in the new theme library. Set your day and night themes in the reader. Theme choices previously stored in reading presets are retired.
- Existing per-book font size, layout, and clean-reading overrides carry over to the corresponding groups.

## [0.8.6] - 2026-11-17

### Highlights

- Read long search results chapter by chapter, with collapsible sticky headers and a one-click fold-all toggle.
- The table of contents remembers the volumes you folded for each book, and the reader no longer animates or reflows its chrome on entry.

### Added

- Search results are grouped by chapter with collapsible, sticky chapter headers. A toolbar toggle folds or unfolds every group at once, and moving between matches expands the chapter that holds the match and scrolls it into view.
- The table of contents remembers which volumes you folded for each book and restores them next time, instead of falling back to the default folding. The first time a book is opened, only the volume holding the current chapter is expanded.

### Changed

- The desktop reader header shows a pulsing skeleton placeholder while the chapter and book titles load, instead of flashing bare title text before the reading content is ready.
- The reader progress strip captures pointer events while visible, so clicks on its labels and empty space no longer pass through to the reading area underneath.
- The floating reader sidebar keeps its resize handles, shadow, and flyouts inside its own bounds, and only reveals itself once the pointer dwells on the left edge, so sweeping past no longer flashes the tool icons.
- Floating flyout menus use solid cards instead of translucent blur, removing bleed-through from high-contrast page backgrounds. The reading-status picker in the library selection bar uses the same solid treatment.
- Sidebar note, statistics, and AI thread skeletons constrain their overflow, so narrow or resized panels no longer shift while loading.
- The library category picker shows a taxonomy icon beside the "Uncategorized" entry, matching the other entries.
- The lightweight E-Ink reader bundle picks up the latest asset caching, image variant handling, and navigation lifecycle fixes.

### Fixed

- Fixed the table of contents losing its fully expanded state on page reload. A saved empty list of folded volumes is now preserved instead of falling back to the default folding.
- Fixed the reader's tool icons disappearing and reappearing on entry: background `/auth/me` refreshes no longer unmount the routed shell, and the shell no longer paints one frame as an anonymous guest before the signed-in identity settles.
- Fixed the reader header and floating dock playing a spurious entry animation on first paint, where the header slid down from off-screen and the dock expanded from zero width and height.
- Fixed the reader header icon row shifting sideways when the reading duration arrived, and when guest mode omitted the TTS and bookmark buttons. Both now hold fixed slots, and a long duration is clipped rather than widening its slot.
- Fixed the search panel flashing "no matches" between typing and the debounced search actually running.

## [0.8.5] - 2026-11-16

### Highlights

- Manage categories and tags directly on books, with unified choices across device and server books and drag-and-drop organization.
- Apply richer metadata lookup results and save book details, classification, tags, and covers together with a single undo.
- Resize the desktop reader's floating sidebar and keep its open or collapsed state across reading sessions.

### Added

- Metadata lookup results now include series, series index, category, and tags. Applying a result fills the edit draft for review before saving.
- Collected shared-library books support a personal description override. Editing it on the collected card leaves the shared version unchanged; a restore action returns to the shared description.
- Shelf, category, and tag management supports drag ordering, responsive multi-column layouts, and floating drag previews. Move subcategories to another parent by dragging onto its card, or promote them to root categories through a drop target or row action.
- The library display menu offers a cover aspect ratio setting for grid view with 2:3 and 3:4 options, aligning cover containers and loading placeholders while syncing across devices.

### Changed

- Categories and tags are stored directly on books, and their lists are derived from book assignments. Empty categories and tags can no longer be created independently; shelves remain independent and can still be empty.
- The unified personal library offers category and tag choices from both device and server books, saving assignments with the selected book. Shared libraries retain their own classification lists.
- Renaming or clearing categories and tags updates matching books, including hidden and trashed books. Clearing a category also clears its subcategories. Bulk actions respect the selected source and report partial completion if device and server changes do not both succeed.
- Opening a filtered library view from shelf, category, or tag management selects the matching sidebar tab, expands a selected subcategory's parent, and scrolls the active filter into view.
- The desktop reader's unpinned sidebar is now a floating card with adjustable width (200–640 px) and height (from 320 px to the viewport limit). Resize from its edges or corner, double-click a handle to reset, and restore its open or collapsed state when returning to the reader.
- Metadata lookup uses compact candidate rows beside a detail preview with a large cover, publication information, classification, tags, and the full description.
- Book detail and shared-library editors save metadata, classification, tags, and cover in one request, avoiding partially applied edits. Each save produces one undo that restores these fields together and reports its result even after the original notification expires.
- Long tag lists in book details, shared libraries, and metadata lookup show the first four tags and a `+N` popover when there are more than five. Tag editors scroll within a bounded height to keep forms compact.
- Reader text replacement rows use theme-adaptive cards, compact syntax badges, quieter zero-match counts, and grouped editing controls across light, dark, and sepia themes.
- Legado discovery focuses on one selected library with a full-width picker. All libraries support author and file-size sorting; personal libraries also support last-read and reading-progress sorting. Search and discovery previews fall back to book metadata descriptions and show at most 80 characters.
- Refreshed default AI model presets for Claude, Gemini, DeepSeek, GLM, Kimi, MiniMax, and MiMo. Retained Qwen's rolling alias, corrected MiMo's fallback API URL, and renamed the Moonshot provider to Kimi.
- Reading history loads its overview, statistics, and recent sessions in one request with a consistent snapshot. Book membership checks reuse the book detail cache to avoid duplicate requests.
- Consolidated username, bio, and timezone updates into `PATCH /api/v1/auth/me`, replacing the separate profile-field endpoints.
- Disabling the trash bin preserves existing deleted books for restoration or cleanup after re-enabling it. The confirmation dialog explains this behavior.

### Fixed

- Fixed the table of contents failing to locate earlier chapters after navigating back from the end of a book, including through reading history.
- Fixed reading-history navigation hiding the footer and companion controls too early during chapter transitions.
- Fixed TXT-to-EPUB downloads flattening nested chapter navigation. Server and device exports preserve saved hierarchy, current metadata and cover, and the selected text replacements. An unreadable or unsupported cover stops export with an error.
- Fixed Qidian detail lookups failing to extract categories, tags, and multi-paragraph descriptions after changes to its mobile pages and embedded data.
- Fixed metadata lookup covers failing on hosts that block hotlinking. Loading falls back to a smaller thumbnail, then a server proxy cached for one day; a failed cover is reported separately without discarding the other metadata.
- Fixed personal metadata sources always being decoded as UTF-8. Responses now use the declared charset from HTTP headers or the document head, with UTF-8 as the fallback for unknown encodings.
- Fixed protocol-relative and plain-HTTP cover URLs from personal metadata sources being discarded or resolved against the Bookdock host. Cover URLs are normalized to HTTPS in both candidate and detail results.
- Fixed notifications moving above open dialogs instead of staying in the viewport corner.

### Upgrade notes

- Server and device libraries automatically convert existing category and tag assignments and their visibility, pinning, and order preferences to the new format. Conversion stops on data that cannot be migrated safely rather than discarding it.
- Legacy reading display preferences stored in content revisions are automatically migrated to user-scoped reader settings.

## [0.8.4] - 2026-11-15

### Highlights

- Import fonts directly into this browser for online and offline reading, with localized names and unified font management.
- Share reading resources across the instance while keeping each account's enable switches and ordering independent.
- Manage AI provider connections and models separately, with model discovery, testing, and remembered choices for chat and translation.

### Added

- Added device fonts alongside system, builtin, and server fonts. Import TTF, OTF, WOFF, and WOFF2 files up to 100 MB each into the current browser without uploading them. Device fonts work with both device and server books, including while signed out or offline, and remain available after logout or account switches. Rename, enable, reorder, and delete them from the same fonts page, mixing sources in one shared order.
- The fonts page's "+" menu offers "Add to server" and "Add to device". Device import remains available to guests and when member resource uploads are disabled; a failed server font list shows an inline error without blocking device fonts.
- Instance owners can share TOC rules, global text replacements, speech services, and AI quick commands with all accounts. Each account keeps its own enable switches and ordering, with newly shared resources disabled by default for other accounts. Shared definitions remain editable only by their publisher; quick commands can also be copied for personal editing.
- Speech services can be reordered and disabled without deleting their configuration or credentials. The reader's engine picker follows your saved order and excludes disabled services. New services append to the list, and editing or renaming no longer changes their position.
- Text replacements support drag ordering in edit mode. Personal and shared global rules can be mixed in one personal order that applies to both the settings list and reading.

### Changed

- AI settings now separate provider connections from models. Manage a connection's credentials, discover models, choose which models are available, and test saved models in one dialog. Instance owners can share connections for other accounts to use with their own model preferences.
- Chat and translation remember their last-used models separately and list only enabled models. If a selected model is no longer available, requests use the last-used available model for that surface, then the first available chat-capable model. Disabled models remain manageable in settings.
- Font display names prefer the current interface language, then other available names and the filename; manual renames take priority. Device fonts and newly uploaded server fonts extract localized names, including from WOFF files. Existing server fonts keep their previous family names.
- Raised the default per-file font limit from 20 MB to 100 MB for both device imports and server uploads (`FONT_UPLOAD_MAX_BYTES`).
- When member resource uploads are disabled, members can still use downloaded builtin fonts but no longer see undownloaded entries or trigger new upstream downloads. The instance owner retains the full catalog and download controls.
- Unified edit-mode controls across speech, fonts, dictionaries, TOC rules, and quick commands. Rows keep enable switches visible, while editing, deletion, and drag ordering appear in edit mode. Rule selection bars use consistent spacing and counts, and settings section titles show item counts.
- Built-in TOC rules and AI quick commands remain personal copies for each account and cannot be published, avoiding duplicate presets in other accounts' lists.
- Simplified labels and help text across general, library, reading, access-control, and integration settings. Clarified server disk and cache controls, device storage, trash retention, and permanent deletion; moved sidebar sorting guidance into an information popover and retained key access-link and token warnings in Legado import guidance.
- Prefetched the reader Data sidebar's statistics and first page of records after the reading overview loads, reducing the wait on first open while retaining data-version checks.
- Completed missing interface translations, including the review editor, and removed unused translation keys.

### Removed

- Replaced AI profiles and the `/api/v1/ai/profiles` endpoints with connections and models. Conversations, retry records, and translation choices now reference model IDs; the old profile fields and account default-model setting are replaced by separate last-used choices for chat and translation.

### Fixed

- Fixed replacement-rule ordering moving rules that the settings list does not show. Reordering global rules preserves book-scoped rules' execution positions, keeping server and device books consistent.
- Fixed font and dictionary row transitions interfering with drag positioning by keeping hover effects separate from sorting animations.
- Confirmation dialogs retain their action label while submitting unless a custom progress label is supplied, while preserving pending indicators and interaction locks.

### Upgrade notes

- Startup automatically migrates existing AI profiles, model selections, translation preferences, and quick commands to the new structure. Reading-resource enable switches and ordering are stored separately for each account.

## [0.8.3] - 2026-11-14

### Highlights

- Manage shared-library books with independent metadata for each version and a unified detail and editing experience.
- Open the content workbench faster, with more reliable saves, draft cleanup, and note positioning after text edits.
- Use steadier selection tools and menus, with consistent reader themes and builtin fonts served through your own instance.

### Added

- Added an "Upload reading resources" switch under Settings → Administration → Member permissions to control member font uploads and dictionary imports independently of book uploads. It defaults to on, and the instance owner is exempt. Turning it off preserves management of existing resources and access to system and builtin fonts.

### Changed

- Shared-library versions now keep their own title, authors, description, cover, and publication metadata. Catalog cards follow the default version; metadata lookup and edits apply to the selected version. Publisher, ISBN, and other publication fields use the file metadata plus that version's overrides, without inheriting work-level values or another version's cover.
- Unified private and shared-library book editors with matching metadata fields, cover controls, category and tag pickers (including category recommendations), and save actions. Shared-library editing uses one form per version, removes the separate work-info form, and uses the same "Edit" and "Edit book" labels as private books.
- Moved version switching into the title bar of the detail and edit dialogs, with current and default version indicators and a scrollable list for large version sets. Single-version works no longer show redundant version tabs.
- Unified book details across private and shared libraries, including ratings, descriptions, actions, and book information. Shared-library details show your reading progress for the selected version and offer "Continue reading" after it has been opened.
- Long descriptions now show a four-line preview and expand in place, with expand/collapse controls only when needed. Selecting text does not trigger expansion. Detail actions stay on one row, moving secondary actions into "More" as space narrows while keeping edit, download, and delete visible. Visibility actions use clearer labels for books, works, and individual versions.
- Publishing a private book now uses a two-level category tree with inline creation and a searchable tag picker. Right-clicking a category in private or shared-library book details opens the same category picker; left-clicking still filters by category. These pickers use the library's existing taxonomy without category recommendations.
- Simplified the book editor layout with a taller, resizable description field, fewer redundant headings, and a compact, click-to-copy identifier beside subjects. Restore-from-file controls appear only for metadata actually present in the source file and only while the draft differs from it; filename-derived TXT titles and authors do not qualify.
- Book details and the cover editor display cover artwork without added spine shading; shelf cards retain it, and generated placeholder covers keep their existing design throughout the app.
- The content workbench displays its header and chapter list while text loads, starts loading when "Content editing" is selected, and reuses parsed EPUB packages per revision. Revision-specific TXT responses stay in the private browser cache for five minutes, avoiding repeat downloads on reload, back navigation, or opening another tab, with caches isolated by session.
- Reader sidebars, settings, dialogs, floating menus, and idea overlays now follow the reading theme's brightness independently of the app theme. Text-replacement forms and lists, including the dialog opened from the selection toolbar, use the same reader palette.
- The replacement rule form places the regex switch beside "Match content" and shows case-sensitivity guidance in the field placeholder without resizing the dialog. Notes keep a themed skeleton while chapter grouping loads; the TOC skeleton announces loading to screen readers and respects reduced-motion preferences.
- Builtin reader fonts (LXGW WenKai, Noto Serif SC, Noto Sans SC, and Literata) now load through your instance and are cached on the server, avoiding direct reader requests to jsDelivr. Signed-out device-book readers can also use them; the first load may briefly show a fallback font while the server fetches the files.
- Detail and edit menus size to their content within viewport bounds. Floating menus track scrolling with less rendering overhead while retaining their entrance animation.

### Removed

- Removed the per-user limit of 20 dictionaries. Imports remain subject to resource-upload permissions and per-import file count, size, and format checks.
- Removed the shared-library editor's metadata inheritance/reset actions. Restoring source values now happens in the edit draft; right-click single-field editing remains available and updates the version itself.
- Removed the unused shared-library version metadata reset API (`POST /:id/books/:bookId/versions/:versionLinkId/reset-metadata`).

### Fixed

- Fixed content workbench saves leaving the editor on a content-load error or showing an outdated chapter list when reopening the reader. Saving or discarding a draft now clears it reliably, and rechecking edit permission no longer causes a false warning that another tab is editing.
- Fixed notes, highlights, and bookmarks losing their jump locations after partial edits to the quoted text. Server and device books now retain provable matches to surviving quote fragments and recheck them on later saves.
- Fixed shared-library catalog cards retaining old titles after edits or metadata lookup, and stale work covers reappearing after removal. Cover removal affects only the selected version, is offered only when it has its own cover, and no longer depends on save-request order. Book-source version lists also stop borrowing the default version's cover.
- Fixed "Show work" leaving a single-version shared work hidden when its only version was unlisted. The action now restores the version's listing and clears the work's hidden flag as needed.
- Fixed selection toolbar jitter and repeated position changes while scrolling across paragraphs. Action and style bars stay together at reading-area edges, hide when the selection leaves view, and return when it becomes visible. Notes, translation, and dictionary popups open at the selection's current position.
- Fixed the reader footer hiding while moving from the progress strip to its companion controls or across the bar's empty space. Hovering selection tools no longer unexpectedly reveals the reader header or footer.
- Fixed category and tag pickers being clipped by dialog scrolling areas or footers. They follow their fields while scrolling and open above them when space below is insufficient.
- Fixed standard dropdown menus and the translation channel picker drifting away from their triggers during scrolling. They reposition using their actual size and close when the trigger disappears or is fully clipped; scrolling inside a menu keeps it open. Touching outside dismisses menus on pointer down.
- Fixed unused space on the right of metadata and description inputs when no restore-from-file control is available, including in single-field editing dialogs.
- Fixed book-search highlights remaining visible after closing search. Reopening search restores the cached highlights without repeating the search.
- Fixed book titles briefly flashing as image alternative text while covers load in library and statistics views, while preserving screen-reader descriptions and placeholder covers.
- Fixed builtin font downloads spinning indefinitely when loading fails. A ten-second timeout returns the font to a retryable state, and late completion cannot mark a timed-out attempt as successful.

### Upgrade notes

- On startup, existing shared works have their metadata backfilled into versions, and work-level summaries are refreshed from the default version. Legacy work-level publication overrides are removed; publication fields then resolve from the file and the version's own overrides.

## [0.8.2] - 2026-11-13

### Highlights

- Choose Closed, Invite only, or Open registration, and use invite codes to bring new members into shared libraries.
- AI replies continue in the background, with passage-level citations and more precise book searches.

### Added

- Choose Closed, Invite only, or Open registration in Settings → Administration. Invite codes are required in Invite only mode and optional in Open mode; the login page shows the matching registration entry and offers guest browsing when enabled.
- Instance owners can create registration invites with a random 6-character code or a custom 4–64-character code containing Chinese characters, letters, digits, `-`, and `_`. Invites support notes, usage limits, expiration, copying codes or registration links, and deletion to stop further use. Each invite can automatically add new accounts to multiple shared libraries the creator owns or administers. Registration links prefill the code, and successful registration opens the first joined library unless a pending library invitation takes priority.
- AI replies continue on the server after leaving the reader, switching conversations, or closing the tab. Reopening the book restores the current output or completed answer, including replies saved to the original device-book conversation. New conversations and history remain accessible during generation; a second question shows that a task is still running. A server restart marks unfinished requests as interrupted without automatically retrying them.

### Changed

- AI replies cite individual passages, with separate source numbers for selections and passages from attached or retrieved chapters. Citation jumps check the quote against the current text and warn when it has changed or matches multiple locations. Legacy `[n]` citations are renumbered when reopened, while code blocks and ordinary numeric brackets remain unchanged.
- AI search supports a single chapter or chapter range within the permitted reading range. Results prioritize exact phrases and required or alternative terms found in the same passage, merge overlapping matches, and include surrounding text.
- AI tools filter notes by chapter and type before limiting results, return complete JSON within the output budget, and read long tables of contents on demand beyond the first 200 chapters.
- AI conversations support up to 12 tool rounds, 24 tool calls, and a combined source budget of 36,000 characters. Reaching a limit prompts a final answer from the evidence already gathered.
- Device-book conversations keep their full visible history while sending only bounded recent turns to the AI service. Switching accounts, books, or conversations cancels pending chapter attachments.
- Unified login, registration, and initial setup with matching card layouts, loading skeletons, brand icons, softer backgrounds, dark-mode styling, and inline field errors.
- Unified segmented selectors and library preference toggles across settings, covering display and sorting, registration, permissions, resource visibility, limits, and installation options. Simplified empty states for access tokens, external storage, replacement rules, and library members.
- Grouped "Upload books" and "Create libraries" into a single Member permissions row with independent options, while keeping Guest access separate. Closing registration hides invite management and preserves existing invites for reopening.
- Aligned account creation and password-reset dialogs with the shared form layout, added initial field focus and inline username errors, and refined the library selector in user management.
- Gave library names more room in My Libraries, kept headings and badges on one line, and adopted neutral role badges. Library creation and management now share consistent visibility cards with clearer hover feedback in light and dark modes.
- Registration invite validation now reserves rate-limit slots before password hashing, rejects invalid codes without hashing, and restores invite usage if account creation fails. Login and invite rate limits can distinguish visitors behind trusted reverse proxies using `TRUSTED_PROXIES`.

### Removed

- Removed the unused AI index pipeline, including index management APIs, index and embedding fields in AI configuration and status, retrieval-mode and embedding-model settings, and the reader corpus export API. Book search scans source text on demand without storing an index.

### Fixed

- Fixed chapter citations jumping to the chapter start instead of the quoted passage. Chapter attachments and reads now number passages separately; table-of-contents metadata cannot be cited, and unsupported citation markers are removed.
- Fixed repeated EPUB parsing during large-book AI searches by reusing the archive and table of contents within each scan.
- Fixed full-book search in cached server books scanning only loaded chapters; it now queries the server for the cached content revision.
- Fixed final-answer requests to OpenAI-compatible gateways allowing further tool calls. If the model still requests tools after reaching the limit, the response explains the cause instead of reporting a generic request failure.
- Fixed Gemini tool-call signatures being lost through OpenAI-compatible gateways, and kept tool results correctly paired when call IDs are missing or repeated.
- Failed AI requests now show the provider status and a sanitized diagnostic, with distinct timeout and rate-limit messages. Failed or stopped device-book replies remain in the conversation with their error, and deleting a conversation stops its running AI task.
- Fixed segmented selectors briefly dimming while settings are saved, including registration options when changing member permissions or guest access. Repeated clicks remain blocked during saving, and unavailable options retain their disabled styling.
- Fixed collected shared books allowing changes to source content through private-library maintenance actions, including appending text, chapter splitting, TXT/EPUB editor saves, and metadata restoration. Collected entries remain read-only references.
- Fixed inconsistent private-library upload checks across direct uploads, explicit library targets, external clients, and cloud imports, while preserving the instance owner's upload access. Cloud imports into shared libraries follow the target library's contributor permissions independently, with access checked before downloading.
- Fixed duplicate uploads and new-version uploads bypassing tag permissions for existing works. Only library owners and admins can change those tags; ordinary members can still choose tags for new works.
- Restored guest full-book search and batch text loading for readable books, with current library visibility, guest-readability, and content-revision checks.
- Restricted update checks, update controls, and update-status requests in About to the instance owner, with server-side authorization for update checks. Ordinary members can still view version and project information.

### Upgrade notes

- If your instance runs behind a reverse proxy, set `TRUSTED_PROXIES` to the proxy IP addresses or CIDR ranges seen by the server so visitors receive separate login and invite rate limits. The default is `127.0.0.1,::1`; set it to `none` to disable trust in forwarding headers. Docker deployments must configure the proxy address as seen from inside the container.

## [0.8.1] - 2026-11-12

### Added

- Migrate device books to your personal server library via "Upload" in the book card or list menu. Migration checks for duplicates (offering to remove redundant local copies), transfers the book file, cover, metadata, shelves, categories, tags, reading status and progress, notes (including images), private review, reading records, reader settings, and replacement rules, and removes the local copy once saved; active or unsettled timers must be finished first.
- Cache readable server books in your browser via "Cache" in the book card or list menu for fast local opening and offline reading. The menu tracks progress inline, lets you clear or update the cache, shows a one-time notice in the reader when server content changes, and queues offline progress, annotation changes (including images), and timed reading records for automatic sync once reconnected or when returning to the app.
- Support selecting or dropping multiple ZIP packages at once when installing personal metadata sources in Settings → Integrations, with per-package previews, sequential progress, and failure retention for retry.
- Support AI assistant conversations for device books: signed-in users can open the reader AI panel or ask about selections from the selection toolbar, quick commands, and idea notes without uploading the book file. Threads are saved per book in the browser and stream replies from your configured server AI service (without server-side book or note lookup tools).

### Changed

- Reading Archive Management now supports scoped deletion (All / Time / Notes) for individual server and device books alongside import and export: deleting Time clears sessions, rounds, statistics, and coverage while preserving notes and reviews; deleting Notes clears highlights, bookmarks, ideas, and reviews (including shared items) while keeping reading time; and All clears both. Book files, reading positions, and read statuses are always preserved, and empty archive snapshots, import bindings, and the archive detail view close only when no time or notes remain.
- Removing or uncollecting a book from a library with "Also clear my personal data" enabled now deletes your shared ideas and reviews for that book alongside private data; leaving it unchecked retains them as before.
- Reading Archive Management remembers your last used tab, import scope, export scope and format (automatically narrowing incompatible formats without overwriting your saved choice), and delete scope alongside existing source, channel, and sort preferences, with safe fallbacks for global and WeRead Skill views. Archive and personal-data wording is also unified around reading time and notes.
- Book cards and list rows keep their hover highlight, overflow button, pin indicator, and device badge visible while their context menu is open, and the device badge follows the same narrow-screen visibility rule as the menu button.
- Library pagination prefetches target pages on hover or focus, dims the current list while loading, and fades in the new page once data arrives.
- Password and secret inputs hide their visibility toggle while empty, suppress Edge's duplicate native reveal icon, and avoid showing required-field errors when blurring an untouched empty input; the login username field now shows matching invalid-border styling.
- The Add Source dialog in Settings → Integrations remembers your last used installation mode (GitHub repository or ZIP package) and keeps the dropzone fixed above the queued file list.
- Streamlined the built-in Assistant mode prompt and system instructions to reduce unnecessary refusals when no lookup tools apply, automatically omitting tool-use and citation instructions during device-book chats or when all tools are turned off.
- Refined the AI mode add and edit dialog to match the reader dialog layout: "Restore Defaults" and "Delete" use bordered icon buttons, prompt variables insert at the cursor, "Restore Defaults" resets the draft directly without a confirmation prompt (and hides when already at defaults), and "Save" stays disabled until changes are made and required fields are filled.
- Aligned the reader Data sidebar's empty state and copy with the Notes and AI sidebars, hiding the empty overview card when no reading records exist, and refined the reading-completion estimation prompt for smoother wording.

### Fixed

- Fixed dark-mode styling regressions on secondary button hover states, unchecked checkboxes, taxonomy charts, and empty year-heatmap cells.
- Fixed a brief white flash before the loading screen appears when refreshing the app in dark mode.
- Fixed the frosted-glass background on the copy and download cover buttons in book details appearing slightly after the icons on hover.
- Fixed single-book detail views in the Reading Archive inheriting the Overview's active date-range filter, which previously hid the circular progress overview card and scoped book data and notes unexpectedly.
- Fixed placeholder cover colors differing between the Reading Archive sidebar, period book lists, statistics lists, and single-book detail headers by passing the same cover palette identity and custom palette choice across all views.

## [0.8.0] - 2026-11-11

### Highlights

- Support device books saved locally in the browser without uploading them to the server, sharing the same unified library, reader, editor, trash, and reading archive workflows even offline or signed out.
- Added the standalone Bookdock browser extension (v0.1.0) to deliver EPUB and TXT files from any web page to your self-hosted library.

### Added

- Support device books (EPUB and TXT) saved on this device in the browser without uploading them to the server. Device books share the same unified library, reader, editor, trash, and reading archive workflows alongside server books — including reading progress, notes, timers, metadata/content editing, and merged statistics — and remain usable offline or without signing in.
- Choose whether newly added books are saved to this device or uploaded to the server, with a per-device default add destination in Settings (automatically defaulting to this device when signed out or server uploads are disabled).
- Filter the unified library by source (All / Device / Server), hover over cards or list rows to see a device indicator badge, and view browser device storage usage (device books, book files, and browser total usage) under Settings → General.
- Added the standalone Bookdock browser extension (v0.1.0, packaged as Chrome/Edge and Firefox ZIP archives in release assets). Connect an access token with upload permissions, drop EPUB or TXT files onto any ordinary web page, or pick multiple files from the extension toolbar to upload directly to your private library with transfer progress, duplicate recognition, and retry controls.

### Changed

- Connected-account capabilities adapt cleanly to device books: signed-in users can translate selected text from device books with server AI without uploading the file, while online-only services (such as server dictionaries, speech gateways, and metadata scraping) clearly note when signing in is required without interrupting reading on this device.
- Opening a book from library shelves, detail dialogs, upload results, or profile showcases pre-warms reader source resolution and book metadata, and keeps the pinned reader toolbar and remembered sidebar mounted immediately instead of covering the screen with a full-page loader.
- Refined the reader statistics loading placeholder into a card-shaped skeleton matching the overview layout.
- Settings tabs preserve independent scroll positions when switching sections.
- Metadata lookup preloads installed personal metadata sources in the dropdown and keeps search results visible with an inline applying indicator instead of resetting the list to a loading state when applying.

### Fixed

- Fixed the reader sidebar table of contents briefly flashing at the top or appearing blank while initial chapter positioning settles.
- Fixed remembered AI conversations briefly flashing the empty chat state while restoring historical threads, and aligned device book session loading with the reader background theme.
- Fixed explicit bearer tokens being overridden by browser session cookies on the same host, so extension and API clients targeting one local instance are not confused with another instance's login session.

## [0.7.7] - 2026-11-06

### Added

- Look up selected words and phrases with custom MDict dictionaries. Import an MDX file with optional MDD resources and CSS, switch dictionaries in the reader, and view definitions with bundled images and audio. Dictionaries support renaming, ordering and enable/disable controls; the instance owner can make dictionaries available to all signed-in users.
- Translate selected text with your configured AI services, with service, model and target-language selection. The reader remembers your choices and streams the translation in a floating card.
- Customize the reader selection toolbar in Settings → Interface: drag actions into order, show or hide individual tools while keeping at least one visible, and restore defaults. Preferences sync across devices for your account.
- Sort reading import lists by recent reading, recent notes, note count or title, in either direction. WeRead Skill, WeRead Web and Legado remember their sort preferences separately; books without activity dates stay last.

### Changed

- Refined selection toolbar icons and default action order, with a compact layout that adapts to the visible tools.
- Grouped Interface settings into General, Library and Reading sections, with steadier row heights when controls change.
- Password and secret fields now share hidden-by-default inputs with independent show/hide controls and keyboard support. Password length errors appear after leaving the field or submitting.
- WeRead Web sign-in clearly shows when signed out and offers a new QR code after one has been generated, including after expiry.

### Fixed

- Reading aloud from a selection at the start of a sentence no longer starts from the previous sentence.
- Local storage usage now includes SQLite shared-memory files and previously omitted data directories, and counts nested files recursively.
- Opening the homepage with the category sidebar active no longer briefly shows an empty category list while it loads. Personal taxonomy queries can start without waiting for the libraries list.
- Avatars use a placeholder while loading and a name initial when unavailable, preventing flashes of alternative text. Signing in preserves the avatar immediately, and avatars beside names no longer duplicate author link names for screen readers.
- Failed administrator account creation and password resets keep the dialog and entered values for retry; reopening a closed dialog clears its password draft.
- Reading import covers display correctly when cached and stay paired with their books after sorting; failed images can retry after sorting.

## [0.7.6] - 2026-11-05

### Added

- The archive gains reading history import: WeRead history (via the existing WeRead API key, or the new web channel with a one-time QR sign-in) and Legado backups can be imported as personal reading archives. Imported books, highlights, bookmarks, ideas, reviews and reading time show up in the same archive list, detail, statistics, export and deletion flows as native data — highlights keep their WeRead colors, notes appear in reading order, and associated books lend their own chapter titles. Re-importing the same source is safe: unchanged records are skipped, changed records update, and records deleted at the source stay gone.
- The archive gains structured data export: highlights, bookmarks, ideas, reviews and reading duration can be downloaded as machine-readable files, for the whole archive or a single book. JSON is always available, and Markdown, TXT, CSV or a Markdown report are offered where the format fits the chosen scope. The export is for personal keeping and analysis — it contains no images, attachments, comments or likes, and cannot be imported back yet.
- Statistics modules can be customized and reordered: data overview, reading trends, year heatmap, time distribution, categories, tags, and read books can be reordered or toggled on/off in the statistics settings, with one-click restore when modified.
- Category and tag distributions offer multi-mode visualization charts, switching between bar charts, donut charts, word clouds, treemaps, and radar charts while independently remembering display preferences.
- The archive overview dashboard adds a "Books read" section aggregating books read during the active period (week, month, year, or specific date) with covers, authors, duration, and days read, with pageable expansion and direct navigation to individual book archives.
- Library preferences support customizing sidebar navigation tabs, allowing shelves, categories, and tags to be toggled individually (keeping at least one active); categories gain an independent sort preference (custom order, title, or book count in ascending or descending order).

### Changed

- Reading data management moves out of the statistics settings dialog into its own button on the statistics page and the archive reading data view.
- Moving multiple books into a category uses a single batch request with undo support and automatically clears the active selection after completion.
- The year heatmap fits a full year on standard desktop displays without horizontal scrolling, pins weekday labels while scrolling on narrow screens, and adopts an amber color palette matching the reading archive.
- Standardized the presentation order of archive annotations and records to highlights → ideas → bookmarks → reviews across the sidebar, overview dashboard, and filter menus.
- Differentiated empty states and filter hints for each annotation tab, and standardized phrase hints without trailing periods.
- Cleaned up visual clutter on the book reading calendar by removing redundant cross-day markers and legends, letting detailed session cards clearly convey multi-day reading ranges.
- Built-in metadata provider icons (Qidian, Douban, Bangumi, Open Library, WeRead) are upgraded to vector SVGs for crisp display on high-DPI screens.
- Mobile toast notifications center horizontally with content-adaptive width, avoiding overstretched bubbles on narrow screens.

### Removed

- The old reading data JSON backup/restore and its UI are removed. Regular reading records and projections are unaffected.

### Fixed

- Fixed sharing an excerpt from an archive entry whose book is gone (imported or deleted); the share card now falls back to the archived title and author.
- Fixed a deep link to a note that is not in the current book reporting a stale position; it now says the note is missing.
- Fixed the "all books shown" footer landing in the middle of single-screen library pages; it now stays at the bottom.
- Fixed trend tooltips rounding sub-minute reading time up to a whole minute; seconds are shown now.
- Fixed reading trend charts mistakenly triggering hover tooltips over empty canvas areas when viewing a single year or sparse data.
- Fixed an inaccurate earliest reading date on individual book ledgers when imported duration facts are present.

## [0.7.5] - 2026-11-01

### Added

- The ZIP install dialog for personal metadata sources previews the packaged icon and display name before installing.
- Deleting a bookmark or highlight now shows an Undo button in the deletion notice, so an accidental deletion can be reversed on the spot; batch note deletion in the reader can be undone in one step. Undo stays available for 2 minutes and is lost after a server restart.
- Deleting a shared library book (or removing its last version) now shows the same Undo button to the manager or owner who deleted it. The undo no longer works after the owner has restored or permanently deleted the book, or if the person no longer manages the library. Restoring from the trash page itself remains owner-only.

### Changed

- Excerpt share cards now render a live preview that updates instantly when the template, font, background color, or watermark changes, without image reloads, dialog height jumps, or full-screen loading spinners.
- Short excerpt layouts in share cards group the book title and author with the quote and balance the content block vertically, so short quotes no longer push the attribution down to the card footer.
- The metadata lookup dialog allows switching the source while a search is running, sizes its source dropdown to the longest entry, and matches the height of the book editing dialog.
- Google Books metadata search matches the query against book titles instead of the full text.
- Installed personal metadata sources are listed by install time instead of alphabetically.
- Reinstalling a personal metadata source with the same ID now overwrites the installed package in place, replacing its metadata, entry, icon, and origin while keeping its position in the list.
- Undo actions across features now share a single undo endpoint. The 2-minute window is unchanged, and each account keeps only its latest undo opportunity, so a newer undoable action replaces an older one.
- Standardized delete copywriting and terminology across the reader and archive: pure highlights consistently use "highlight" (e.g., "Highlight removed"), mixed collections and batch exports use "notes", and idea deletion uses dedicated "Idea deleted" notifications.
- Reader toast notifications no longer make way for the bottom bar: toasts stay steady at the top layer without jumping, and hovering a toast quietly suppresses the bottom bar summon, keeping the Undo button steady to click.
- Idea deletion confirmation dialogs use the danger variant across the reader and archive, removing redundant nested confirmations.
- Refined the visual design and tactile feel of buttons and dialog actions across the app, with clearer borders, subtle depth, and more responsive click feedback.
- Unified the action buttons across library, shelf, tag, and rename dialogs into a consistent layout.
- In reading data management, the archive restore action is now labeled "Import" and styled to match the companion export buttons.

### Fixed

- Fixed chapter titles wrapping onto and overlapping with the author line in share cards; long titles now wrap as whole units with explicit line heights instead of breaking mid-word.
- Fixed the shelf-move notification wrapping shelf names in book title marks. Title marks (`《》`) are now reserved for books; shelves, categories, and tags use corner quotes (`「」`).
- Fixed failed metadata searches showing an unrelated privacy hint in the results area.
- Fixed metadata request errors hiding their concrete cause (timeouts, connection resets, HTTP status codes, personal-source rejection reasons).

## [0.7.4] - 2026-10-31

### Added

- Added book metadata scraping from Qidian, Douban, Bangumi, Open Library, Google Books, and WeRead. Choose a result to update book information and cover; Google Books and WeRead keys are configured in personal settings.
- Install personal book metadata sources from GitHub or ZIP in settings, and use them alongside the built-in sources when updating book information and covers. Installed sources are private to each user.

### Changed

- Improved e-ink page turns and chapter transitions, with faster button feedback and advance preparation of the next chapter.

### Fixed

- Fixed missing dependencies in the in-app update package that prevented release validation.
- Reviewing a readable shared book no longer requires restoring a collected copy from the trash. The review action is available while its information is loading.
- E-ink reading progress now includes the current chapter when available, and position updates no longer retain chapter details from a different location.
- The reader's table of contents waits for the saved reading position before scrolling to the current chapter.
- The library restores its scroll position after the book list loads when returning through browser history.

### Upgrade notes

- Back up the complete `DATA_DIR` before upgrading. Migration 0058 adds personal metadata source records, and installed source files are stored in the data volume. Downgrading requires the pre-upgrade data with the matching previous release.

## [0.7.2] - 2026-10-29

### Added

- The e-ink reader offers device-local page-turn zones: standard left/right navigation, one-handed forward navigation, or disabled tap navigation.

### Changed

- Improved e-ink page and chapter turns with adjacent-chapter preparation during reading pauses and reuse of recently loaded images. Longer page turns show a loading message, and repeated taps retain at most one subsequent page-turn request.

## [0.7.1] - 2026-10-29

### Added

- A lightweight e-ink reader at `/eink` for signed-in users, with an adaptive personal bookshelf, paginated EPUB/TXT reading, a table of contents, device-local display settings, and account reading-position synchronization. Kindle browsers are redirected from the home page; other compatible devices can open the e-ink reader directly.
- Reflowable EPUBs offer an optional clean-reading mode in the e-ink reader. It hides images and book styling, keeps the current reading location when toggled, and uses the device's reading settings.

## [0.7.0] - 2026-10-28

### Highlights

- Edit TXT and EPUB book content in the browser, with local drafts and a review of changes before saving.
- Search online books in full with streaming results and progress.

### Added

- A browser-based content editor for TXT and EPUB books, with chapter and text editing, change review, and local draft recovery. TXT editing supports chapter splitting and merging; EPUB editing offers table-of-contents and file views for adjusting navigation and reading order.
- After content edits, Bookdock maps reading progress, highlights, bookmarks, and notes to the new revision when their positions can be identified reliably. Records that cannot be safely located retain their original information instead of being assigned a guessed position.
- Online full-book search for EPUB and TXT scans the revision currently visible to the reader and streams matching excerpts and progress. Existing search settings are preserved; current-chapter and offline searches remain local.

### Fixed

- Dragging the reader sidebar scrollbar no longer resizes the sidebar. The scrollbar stays at the panel edge, with a separate resize area on the reading side and a subtle grip shown only on hover or drag.
- Selection toolbars now follow visible text while scrolling, hide when the selection leaves the reading viewport, and clear on page turns and navigation without interrupting open note editors.
- Reader bookmarks retain their content revision, restoring the active bookmark button and ribbon marker; locatable legacy bookmarks remain visible.
- Clean reading no longer leaves a black video placeholder after hiding embedded media.
- Excerpt and idea share cards embed the selected fonts, including WenKai's imported stylesheets and Unicode subsets, so copied and saved images retain the chosen typeface. The preview displays the same prepared PNG used by both actions.
- Reading activity charts use consistent 24-hour labels, and library card menus become visible with a clear focus indicator when reached by keyboard.
- Reader settings sliders expose their names to assistive technology, and the page-turn zone help pointer aligns with its trigger.
- Legado volume rows no longer show their update timestamps as reading-page content.

### Changed

- Refined reader settings contrast, segmented controls, toggle alignment, and section spacing for a more legible panel.
- Improved browser tab titles to clearly show current book titles and page names across views.
- Share cards show a loading state until image preparation finishes, disable copy/save while preparing, and offer retry after a failure. Changing the card discards outdated preparations and releases the previous preview.
- Legado EPUB audio/video resources support authenticated byte-range requests and HEAD metadata; the Vite development proxy preserves the browser-facing host so generated source URLs use the LAN address.
- Removed the obsolete update preview page.

### Upgrade notes

- Back up the complete `DATA_DIR` before upgrading. Migration 0057 adds the tables and fields used for content editing and revision mapping. Downgrading requires the pre-upgrade data with the matching previous release.

## [0.6.5] - 2026-10-25

### Highlights

- The reader adds an end-of-book flow, configurable keyboard shortcuts, EPUB media playback, and word-level Edge TTS highlighting.
- The library adds batch downloads and undo for recent private-library actions.

### Added

- The reader shows an inline end-of-book card after the final section with reading statistics and actions to mark the book finished or write a review. Stopping a manual timer opens a save dialog prefilled with the captured session; its description explains that saving adds the session to reading history, and the finished option is preselected at the book's end.
- Reader keyboard shortcuts can be customized, synchronized with the user's account, and opened directly with Shift + /. The reader supports configurable navigation history, playback, chapter-boundary, sidebar, search, settings, and font-size commands.
- Batch book downloads from the selection toolbar. Single selections use the existing download dialog and multi-book selections prepare a ZIP with each book's original or chosen export format, per-book replacement rules, partial retry, and existing permission checks.
- Undo recent private-library actions—shelf and category changes, tag adjustments, pinning, hiding, and moving books to trash—from the original notification or the configurable Ctrl/Command+Z shortcut.
- Edge TTS supports word-level highlighting from the service's real timing metadata. The sentence highlight remains visible while the current mapped word receives a deeper overlay; missing or unmappable boundaries keep sentence-level highlighting.
- EPUB embedded audio/video and Media Overlay use authenticated on-demand media URLs with HTTP Range seeking. The server prepares stored and deflated entries into a bounded disk cache, supports media up to 1 GiB per entry, and restores the existing retry control after native video errors.

### Changed

- Unified discussion threads and detail modals across book reviews and reader ideas: extracted a shared `DiscussionThread` with tabbed comments and likes, keyboard shortcuts (Ctrl/Cmd+Enter), and right-aligned publication timestamps on the tab bar. Time display logic between reviews and ideas now aligns to relative/short dates by default with full minute-accurate timestamps in hover tooltips. Standardized header action bar with consistent button ordering, tooltips, and private lock icon indicator.
- Reader sidebar idea cards now support inline expansion for long notes (> 120 chars) and bounded discussion streams, eliminating extraneous modal navigation while reading.
- Redesigned confirmation dialogs to unify standard, destructive, and text-verified confirmation flows with consistent modal chrome, header close action, balanced button proportions, Enter-key submission for text matching, and background scroll-lock guards.
- Updated the Edge TTS consumer WebSocket handshake to the upstream v2 `Sec-MS-GEC` flow. A single synthesis now returns its audio and word-boundary metadata together through the server gateway.

### Fixed

- Archive book selection and view filters replace the current history entry, so Back no longer steps through each book viewed.
- Back buttons in the archive and reader stay within the app when there is no in-app history, instead of navigating to a blank page or opening a new tab.
- Book covers in library listings retain their loaded state in client memory to eliminate placeholder flicker when navigating back from the reader.
- Reopening a book no longer waits for post-mount network checks or flashes a 200 ms loading overlay.
- Switching between scrolled and paginated reading modes preserves the reading position without cumulative drift.
- Transparent book covers no longer show duplicate placeholder text after the artwork loads.
- When reader font preparation times out, the reader silently falls back to system fonts instead of showing a warning.
- Image-led volume headings no longer split awkwardly across columns in paginated reading.

## [0.6.4] - 2026-10-24

### Highlights

- EPUB and TXT reading loads chapters on demand, prepares nearby content as you read, and keeps the current page visible until an updated revision is ready.
- Reading history now uses rebuildable server-side projections and paginated session history, improving reliability and avoiding full-history downloads.

### Added

- Reading history projections can be rebuilt from durable session facts, with bounded recovery when stored projection versions are inconsistent.

### Changed

- The default service port is now **18423** instead of **3000** for Docker and source deployments. The frontend development port remains **5173**; explicit `PORT` settings remain supported.
- Reader chapter delivery uses bounded shared caches, cancellation, and nearby-content prefetch. Reader loading and error states now use consistent, theme-aware views.
- Notification, note archive, review, and catalog trash reads batch database work while preserving existing access checks and pagination.

### Fixed

- Owners can open their hidden private books directly and continue reading them without making those books appear in default listings.
- Reader content updates keep the current page until the replacement renderer is ready; failed replacements preserve the existing reader.

### Upgrade notes

- Back up the complete `DATA_DIR` before upgrading. Migration 0056 adds reading projection state and fields used to rebuild daily projections and paginate session history. Downgrading requires the pre-upgrade data with the matching previous release.
- Update Docker port mappings and reverse-proxy upstreams for the new default, or keep the public port with a mapping such as `3000:18423`. Pull/rebuild the image and recreate the container; in-app updates do not replace the old launcher or health check. If retaining an old image for in-app updates, first recreate it with `PORT=3000` explicitly set.

## [0.6.3] - 2026-10-23

### Highlights

- Personal profiles bring your bio, reading overview, currently-reading books, ideas, and reviews together, with separate sharing controls.
- Shared-library activity brings new books, versions, content updates, and reader contributions into one filterable timeline.

### Added

- Editable profile bios and public/private profile settings. Shared profiles are available to other signed-in users; reading overviews, currently-reading books, and activity can each be shared independently, subject to current access permissions.
- Personal activity timelines for ideas and reviews. Your own timeline includes private entries; other readers see only shared content they can currently access.
- Shared-library activity for new books, versions, content updates, ideas, and reviews, with filters and expandable batch records. Deletion and restoration records are visible only to library owners and administrators.
- Profile links from ideas, reviews, comments, replies, likes, notifications, and instance-user and library-member lists.

### Changed

- Not on a shelf and Uncategorized move to the top of their respective sidebar lists and hide when empty, keeping the navigation tabs in place when switching views. Removing the last book leaves the current empty view open.
- The notification popover uses a more compact layout, and its bell stays highlighted while it is open.
- Inline idea editing groups visibility and image tools together, with theme-aware Save buttons and actions that wrap together in narrow panels.

### Fixed

- Settings retain the selected section, user-management tab, and library when returning from a user profile or refreshing the page, without adding a history entry for each tab switch.
- Reader startup no longer reports a Bookdock font timeout for fonts controlled by the book. Bookdock font overrides still wait for the fonts needed by visible text.

### Security

- Docker images and CI now use Node.js 22.23.4 with upstream runtime security fixes.

### Upgrade notes

- Back up the complete `DATA_DIR` before upgrading. Migration 0055 adds activity history and imports existing shared ideas and reviews using their original publication times; it does not reconstruct earlier book additions, updates, or deletions. Downgrading requires the pre-upgrade data with the matching previous release.
- Pull the updated Bookdock image and recreate the container, or rebuild from updated source, to receive the Node.js runtime update. In-app updates replace application files only and do not upgrade Node.js.

## [0.6.2] - 2026-10-22

### Highlights

- Reflowable EPUB clean reading mode with isolated resource styling, clean typography, and reading position preservation.
- Streamlined reader settings "Display" panel with semantic grouping, collapsible secondary controls, and compact button styles.
- Hardened reader selection toolbar, deselect cleanup, and in-flight annotation mutation safeguards.
- Independent personal-library categories, two-level category tree navigation, and personal archive retention with explicit cleanup choice on removal.

### Added

- Reflowable EPUBs offer clean reading with basic typography and hidden images and media. It supports reading presets and per-book overrides, and keeps your reading position when switched on or off.
- Personal-library categories are now independent of shelves, with two-level paths and optional recommendations created only when you save a selection.
- The reading-data API provides category breakdowns, including uncategorized reading history.
- Personal highlights, bookmarks, ideas and private reviews now stay in your archive after the original book file is deleted.
- Retained books keep their title, author, format and cover in the archive, shown as source unavailable instead of failing to open.
- Removing a book from your library, or deleting it, now offers to clear your personal data for that book: reading records, notes and more.

### Changed

- Reorganized the reader settings "Display" panel into three semantic groups: Reading Method, Text Display, and Reading Aids. Secondary options for headers, footers, and peer idea styling collapse cleanly when their toggles are off without occupying layout space or entering keyboard tab order, and secondary option buttons use a more compact style.
- Jumping to an annotation in the reader always aligns the passage near the top of the page, instead of leaving it where it happens to be.
- The personal-library sidebar separates shelves, categories and tags. Books without a shelf appear under Not on a shelf, independently of Uncategorized books.
- Book details display and edit categories and tags; shelf organization remains available from the library and batch organizer.
- Redesigned book detail category and tag pickers into compact popover attributes: category picker supports two-level hierarchy with viewport-aware auto-flip, inline category creation, and collapsible template suggestions; tag picker uses removable selected pills paired with a searchable multi-select popover and inline creation.
- Batch organization uses consistent shelf, category and tag choices, explicit keep-unchanged options, compact category trees, and fixed dialog actions.
- Collecting a shared book copies its category path and merges tags by name into your library, without copying hidden or pinned settings or following later source changes.
- Archived notes, reviews and reading statistics leave out a book as soon as you choose personal-data cleanup, and come back when you restore it from the trash.
- Permanent deletion, emptying the trash and automatic cleanup honor that choice and remove only your own data for the book.
- Batch deletion applies the personal-data choice to owned books as well as collected ones.
- Enhanced backend performance and response aggregation across core modules: `BookDetailRes` now includes shelf name, tags, and reading position directly in book details to eliminate sequential request waterfalls and layout shifting; session validation is cached in-memory with write-invalidation; SQLite connections use `busy_timeout`, `synchronous = NORMAL`, and a 20MB cache size; unread notification counts are cached with event-driven invalidation; and book search and list queries push JSON extraction inside the subquery to minimize payload evaluation overhead.
- Modal dialogs remove non-passive wheel blockers and full-screen backdrop blurs to restore native compositor-thread smooth scrolling; broad scrollbar hover pseudo-selectors are confined to dedicated scroll containers to reduce style recalculation churn.
- Manual timing confirms that the reading record was saved only after the server accepts it, and reading times below one minute are shown in seconds.

### Fixed

- Clicking actions on the reader selection toolbar (such as highlighting, restyling, or note creation) no longer misidentifies clicks as outside events that unintentionally close open popovers or dismiss the top header.
- Clearing reader selection or dismissing selection menus synchronously clears native browser text selection, highlights, and note editor ranges.
- Annotation mutations add in-flight deduplication, guard against stale response race conditions overwriting current selection state, and roll back optimistic cache updates if the request fails.
- Opening a book keeps the reader theme, font size and spacing applied even when external fonts load slowly or time out, preventing a temporary white page with the book's original formatting.
- Reader immediately clears and suppresses header and footer summon states while any fullscreen modal or overlay is active, preventing accidental toolbar reveal when moving the mouse near top or bottom edges.
- Opening replacement rules from reader settings no longer leaves the reader header stuck open.
- Switching between shelf, category and tag navigation clears the previous dimension and pagination while retaining additional filters and existing link meanings.
- Category and tag reading totals use one authorized library entry per version, respect private-library metadata and visibility, and avoid counting duplicate links. Retained history without a current library entry remains included.
- Empty shelf, category and tag views use consistent hints; empty shared tags are labeled correctly, and failed category loads show retry instead of appearing empty.
- The archive no longer labels a note's position as unavailable when the book itself is gone; only the jump back to the original text is disabled.
- Unread notification counts refresh immediately when source access or target visibility changes, including when access is restored.
- Fixed page transition delay and two-phase loading waterfalls by setting TanStack Router's pending threshold to zero, enabling intent preloading on hover, adding matching pending skeletons for the reading archive and notification center, and hooking sidebar and account navigation into router preloading.

### Upgrade notes

- Back up the complete `DATA_DIR` before upgrading. Migration 0053 keeps your notes, reviews, comments and likes, and stops deleting them when a book is removed. Downgrading requires the pre-upgrade data with the matching previous release.
- Migration 0054 preserves existing personal shelf IDs, settings and book assignments in a separate shelf table, and copies category paths and tags from valid shared sources for previously collected books. Recommended categories are not pre-created.

## [0.6.1] - 2026-10-20

### Highlights

- Track and maintain your reading history with calendars, trends, independent automatic/manual timers, and JSON backup or CSV export.
- Reader headers and footers leave unused positions clear; hidden controls no longer block text selection or links.
- More reliable book opening, remote downloads, and library navigation, with loading and retry feedback where needed.

### Added

- Per-book reading data with a calendar, daily trends, time-of-day distribution, retroactive entries, and record editing/deletion without moving the reader's saved position.
- Week, month, year, and all-time archive views with date drill-down and matching book, note, and reading statistics.
- Personal reading history remains available after the original book is removed or becomes inaccessible. Reading data can be backed up/restored as JSON or exported as CSV, for one book or the whole account.

### Changed

- Automatic and manual timing can be enabled independently, used together, or both disabled while keeping history and retroactive entry available. Both timers share a configurable suspension grace period, excluding time spent away.
- Reading captures survive page changes, refreshes, and temporary connection failures. Rejected records remain stored without blocking other books, and overlapping timed activity is counted only once per account.
- Reading statistics split known active intervals across local days and hours; a per-book reading day requires at least one minute. Historical reading volume and untouched record precision are preserved when content grows or records are corrected.
- WebDAV and S3 book reads use verified partial downloads when supported, reuse concurrent downloads, and fall back to whole-file caching when partial reads fail or small remote reads are slow.
- Reader startup waits for the fonts needed by visible text and avoids flashing a loading indicator during fast opens. If font preparation fails, reading can continue with a fallback font and a notice.
- Scrolling reader headers and footers use compact, opaque labels, leaving empty positions clear of the text. Paginated information fits within page margins without an extra band when all its fields are disabled.
- Book details provide direct access to reading data. The review shortcut opens your existing review or a new composer; publishing, converting a collected book to a personal book, and uploading another version move into More actions.
- Reader saves and background recovery stay quiet, without save-status warnings or retry buttons over the text.
- Animation now respects the operating system's reduced-motion preference across the whole app, instead of only on a handful of hand-marked elements.
- Loading screens announce themselves to screen readers and expose their busy state.

### Fixed

- Hidden reader controls no longer intercept text selection or link clicks through invisible hover areas. Sidebar resizing and floating controls keep their hit areas within their actual bounds.
- Opening a book no longer briefly shows a white page or book-defined typography before the reader theme appears, including when chapter loads overlap.
- Text replacement rules are ready before the reader opens, avoiding a second load and relocation just after the first page appears.
- Rebuilding the reader for a text replacement or a Chinese conversion now covers the reading area while it is rebuilt, instead of briefly showing an empty or unstyled page.
- Refreshing library, shelf, and tag views preserves known names or shows local loading and retry states instead of briefly showing a default or unrelated title.
- Opening a shared-library link no longer loads personal books or exposes personal actions while the requested library is unresolved. Filter corrections and scroll restoration wait for the matching view.
- Recently Read shows a loading placeholder and retry after initial failures instead of silently disappearing while books load.
- Opening a book now applies saved reading settings before displaying its text, preventing a temporary default layout while preferences load. Failed initial settings or font-list loads offer a retry.
- Books can open correctly when a stored file size differs from the actual file size, including previously cached files.
- Uploading the same TXT file in different accounts or libraries no longer overwrites another generated book; repeated uploads within the same library still reuse the existing book.
- Remote downloads retain timeout protection until the response finishes, and incomplete downloads are discarded so subsequent opens can retry.
- Confirmation dialogs lock while their request is in flight, so double-clicking can no longer send a second destructive request and a dialog can no longer be dismissed mid-request.
- Replacing a highlight no longer loses the highlights it replaced when saving the new one fails.
- Drag-reordering shelves and tags keeps hidden items in their original slots instead of dropping them, and re-syncs with the server once the change settles.
- Registering an account no longer leaves the page treating the session as a guest.
- Instance-wide settings switches and the first-owner setup form can no longer be submitted twice at once.
- A failed library-preference change now rolls back only the field that failed, instead of undoing a newer successful change to a different field.
- Storage migration and restore actions report failures instead of failing silently.
- The WebDAV import queue always releases its lock when a run finishes, so cancelling or closing the panel no longer leaves importing permanently stuck.
- Moving a book to another category in a shared library now reports a failure instead of silently doing nothing.

### Upgrade notes

- Back up the complete `DATA_DIR` before upgrading. Migration 0052 converts existing reading history to the new model automatically; downgrading requires the pre-upgrade data and matching previous release.
- Existing reading time and coverage are retained. Older records without detailed time or position information remain historical totals; the upgrade does not invent missing hourly activity or per-record coverage. Reading-data JSON exports do not replace a complete instance backup.

## [0.6.0] - 2026-10-16

### Highlights

- Rate and review books with half-star ratings, formatted text, and images; share reviews and discuss them with other readers in the source library.
- A notification center keeps comments, replies, and likes on your ideas and reviews together, with unread counts and links to the discussion.
- A new archive brings your highlights, bookmarks, ideas, reviews, and reading statistics together, with search and browsing by book.

### Added

- One review per reader per work, shared across its file versions, with an optional title, a 0.5–5 rating in half-star steps, and a body; a rating or body is required. Reviews can stay private or be shared in the source library, where visible ratings contribute to the average and rating distribution.
- A review editor with visual editing and Markdown source modes, plus comments, replies, likes, and liker lists on shared reviews.
- Image uploads for ideas and reviews: ideas support up to 9 images and reviews up to 20 images, each up to 5 MiB.
- Saved interaction notifications with unread counts, all/unread filters, mark-all-as-read, and discussion previews. Notifications and their targets follow current access permissions.
- An archive with a searchable book list, note-type filters, and a reading overview. Per-book views include reading time and progress, chapter/time sorting, highlight color/style filters, inline note editing, batch export/delete, and a start/continue-reading shortcut.
- Reader profiles show the reader's name, avatar, and shared reviews you can currently access. Your own notes and private reviews remain available only to you.
- Reading summary cards compare this month's reading time, books, and reading days with the same period last month.

### Changed

- Notes use a consistent detail and editing experience in the reader and archive; notifications open the corresponding idea or review discussion.
- Library, settings, statistics, and notes views distinguish loading, failure, and empty results. Temporary refresh failures retain available content with a retry option, while loss of access clears cached content.

### Fixed

- Back navigation in the reader, settings, statistics, and your profile falls back to the library when there is no previous in-app page, avoiding return loops or leaving the app. Exiting the archive restores the library's previous filters and scroll position.
- Switching accounts no longer reuses another account's cached settings.
- External storage connection failures are shown as errors with a retry action instead of appearing as an unconfigured connection list.
- Unresolvable reading-position links report that the position is unavailable instead of appearing to jump successfully.

### Upgrade notes

- Back up the complete `DATA_DIR` before upgrading. Migrations 0046–0051 run automatically on startup and cannot be undone in place. To downgrade, restore the pre-upgrade data with the matching previous release.
- Existing reading progress files are imported automatically into the database on the first startup after upgrading; subsequent progress is saved in the database.
- Uploaded idea/review images stay in local storage, even when book files use remote storage. Include these files in your `DATA_DIR` backup; clearing the book cache does not remove them.

## [0.5.0] - 2026-10-11

### Highlights

- Connect your NAS or object storage: browse and batch-import EPUB/TXT from WebDAV servers and S3-compatible services.
- Keep book files remotely with a configurable local cache, background archiving, and controls to migrate existing books or bring them back to local storage.
- AI searches chapters on demand within your reading scope, without a separate indexing step or persistent copies of chapter text.

### Added

- Save and test multiple WebDAV or S3-compatible connections in Settings, then browse remote files and batch-import EPUB/TXT from the upload dialog.
- The instance owner can use a remote connection for book storage and set a local cache limit. New books are saved locally before background archiving; files no longer cached locally are fetched when needed, while covers stay local.
- A storage dashboard shows storage usage and transfer progress, with cache clearing, migration of existing books with pause/resume, and restore-to-local controls. Connection and file-availability checks guard storage switches.

### Changed

- AI retrieval now searches chapters on demand and returns source citations within the selected reading scope and spoiler prevention bounds. Persistent chunk and search indexes are removed, along with the reader's manual index-building and cleanup controls.

### Fixed

- TXT chapter detection recognises more bracketed headings, Chinese volume/chapter forms, and special sections such as prefaces, finales, and afterwords. Body lines such as 正文完, 第一回合, and 第一部分 no longer create false chapters. Built-in hierarchy presets are updated while user edits are preserved.
- Switching accounts restores cached reading settings immediately instead of briefly clearing font preferences. Reading preferences are also cached locally, and font lists are reused for five minutes.
- In-app updates retry briefly when Windows temporarily locks newly extracted files during release promotion.

### Upgrade notes

- Back up the complete `DATA_DIR` before upgrading. Migrations 0042–0045 run automatically on startup and cannot be undone in place. To downgrade, restore the pre-upgrade data with the matching previous release.
- Migrations 0042–0044 add external storage connections, storage tiers, and transfer tasks. When using remote storage, back up remote book files separately: a `DATA_DIR` backup alone does not include files stored only remotely.
- Migration 0045 removes the old AI chunk and search indexes. SQLite can reuse the freed space, but the database file may not shrink automatically. An optional offline `VACUUM;` after a successful upgrade can reclaim that space.

## [0.4.4] - 2026-10-07

### Highlights

- Ideas become discussions: public ideas support comments, replies, likes and liker lists; the reader gains side-by-side drawer and floating modal modes, 280–720 px draggable width, reading margin shifting, bottom composer, and custom card styles.
- Structured search expressions: library search supports combining plain words with exact `author:`, `tag:`, etc. filters, boolean operators (`&`, `|`, `!`), and interactive condition chips.
- Simplified identity & database architecture: legacy guest database identity and obsolete instance settings are fully retired; anonymous reading is client-only, and hidden content display is isolated per local account.
- Upload duplicate warning: uploading a file that matches an existing book prompts before creating a separate copy.

### Added

- Reader ideas become discussions for collected shared books: eligible readers can publish public ideas bound to the exact source listing and version, with comments, one-level replies, likes and liker lists. Deleting a comment removes it and promotes surviving replies to top level without placeholders. Visibility defaults to the account's last successful choice and stays private until published.
- Reader ideas can be viewed in a side-by-side drawer sidebar or floating modal, with draggable width adjustment (280–720 px), bottom composer, reading margin shifting, and custom card layout styles.
- New `showFriendIdeas` reader setting (synced across devices, defaults to on): shows other readers' idea markers without ever hiding your own. Revision mismatches disable markers and jumps instead of misplacing them.
- Library search takes one expression that mixes ordinary words with exact `author:`, `series:`, `tag:`, `shelf:`, `category:`, `format:` and `status:` conditions, combined with `&`, `|`, `!` and parentheses. Names match exactly, and an unknown or malformed value reports the position to fix instead of replacing the results.
- The search box validates a draft against the real list before applying it, suggests names already in the library and shows one removable chip per condition. It applies on Enter, the search button, or 300 ms after typing stops rather than on every keystroke, and exiting restores the previous filters, page and scroll position.
- Uploading a file that matches an existing book now names it and waits for an explicit continue before adding a separate copy.

### Changed

- "Show hidden items" is remembered separately for each account in the current browser, defaults to off, and returns to the previous choice after refresh or signing in again. It is not synced across devices.
- Signing out or losing the session immediately hides private hidden content while keeping the account's local preference. Switching accounts never inherits another account's choice, and guests cannot reveal hidden items.
- Turning off hidden display while reading a hidden private book saves pending progress before leaving the reader; failed saves keep the reader open for retry.
- The instance owner is the one account named by `instance.ownerUserId`; the `owner`/`member` role is derived per request instead of stored on the account, and no account holds a `guest` role.
- Anonymous readers no longer have a database account. `GET /api/v1/auth/me` answers `{ user: null, guest: true }`, guest preferences and progress stay in the local browser, and personal data, downloads, exports and every change require a real account.

### Fixed

- Searching cross-paragraph selections with multi-line whitespace from idea menus and annotations now correctly matches occurrences in book search.
- Chinese font stacks now include common Windows face names, which may change the physical font actually rendered; Latin-first fonts still lead with the CJK companion chain.
- AI "save as idea" now shows loading feedback and offers a retry when its settings fail to load, instead of silently doing nothing.
- Hidden-display changes now clear related list, search, detail, recent-reading, taxonomy, annotation and statistics caches, preventing stale hidden content from remaining visible.
- Hidden private-book links no longer reuse hidden-inclusive cached details when display is off; direct links never enable hidden display automatically.
- Filter reset affordances in the library context bar and the view menu are now icon buttons.
- Dismissing a finished update now clears its record so the entry returns on refresh, and interrupted updates no longer show later steps as done; failed dismissals stay open for retry while closing an active update keeps it running in the background.
- A failed system update no longer rolls back to a snapshot from another release, an unknown manifest format or one without an instance owner; the current database and the pending update are left untouched.

### Upgrade notes

- The old shared browser preference is not migrated to any account. Each account starts with hidden display off until explicitly enabled.
- This switch controls display only. Book, shelf and tag hide flags and shared-library permissions are unchanged; it is not an unlock credential, and no PIN is introduced.
- Migration 0040 retires the legacy guest identity, `users.role` and `instance_settings`. It runs once, cannot be undone in place, and stops rather than deleting data it does not recognise: back up `DATA_DIR` completely first, and never boot an older release against a migrated database. It also turns registration and guest access off once, which the owner can re-enable.
- Migration 0041 adds idea discussion tables (`idea_comments`, `idea_likes`, `idea_comment_likes`), idea provenance columns (`source_library_book_version_id`, `revision_id`, `edited_at`) and an author-cleanup trigger. It applies automatically on boot and, like 0040, cannot be undone in place.
- Snapshots now record `formatVersion: 2` with the `instance` row. Earlier snapshots stay listable and deletable but only roll back to the release they came from.

## [0.4.3] - 2026-10-04

### Highlights

- Old library storage cleaned up behind the scenes: books, progress, and notes stay as-is, with a one-time automatic carry-over first.
- Rules become importable: text replacements and TOC presets support JSON import/export plus batch delete.
- Book details become editable in place: fix one field at a time, restore values from the source file, and change the cover without opening the large edit dialog.
- Dangerous actions ask for the name: deleting or transferring a library, and transferring the instance, now require typing the exact name.
- Notifications reworked: queued past three, repeats merged, and toasts clear of bottom bars; dialog save errors now show inline.
- Library navigation rewritten: sidebar rebuilt around the current library, plus a searchable right-side directory with batch actions; shared categories go two levels with subtree counts.

### Added

- JSON import/export for replacement rules and TOC presets, with a preview step, duplicate-name suggestions, and disabled-by-default imports for review.
- Batch delete for both rule lists, with a selected-count and select-all.
- Drag-to-reorder for TOC presets; the order you see is the order applied.
- Single-field edit in book details: right-click a row (title, author, series, publisher, date, language, ISBN, subjects, synopsis) to fix just that field.
- Per-field and whole-form "restore from source", showing whether each value came from inside the file, from the file name, or from the shared version.
- Inline cover editing in book details: right-click the cover to replace or remove it.
- GIF avatars, with still images used where animation doesn't fit (e.g. share cards) and clear errors for oversized or broken GIFs.
- Currently-reading rows show an inline progress bar with percentage.
- Directory view for shelves, categories and tags: grouped browsing, independent search, the same select mode, and manager batch actions (pin, hide, delete) with counts.
- Two-level shared categories with flat personal shelves: both levels hold works, parent rows show subtree counts, and the view menu offers an include-subcategories switch (on by default).
- Category plus one tag can combine as filters; publishing uses the two-level target picker, and rename-plus-move saves atomically.

### Changed

- Replacement rules are now listed in the order they take effect, with position numbers; grouping is display-only.
- Library deletion, library transfer, and instance transfer require typing the exact name, stay open and retryable on failure, and no longer confuse libraries when switching.
- Read-status and shelf labels in book details: click to filter, right-click to change the value.
- Sidebar rewritten around the current library: fixed brand, library switcher and all-books on top, shelves-or-tags panels in the middle with a directory shortcut, stats/settings/account at the bottom; panel state, expansion and scroll position are kept per library.
- Home gains a context bar listing only individually removable extra filters (keyword, format, read status, author, series).
- Toasts show at most three at once with the rest queuing; identical repeats update in place instead of stacking, and hover or keyboard focus pauses each independently.
- Toasts float above bottom action bars (batch bar, uploads, dialog footers, reader controls) and clear when switching accounts.
- Book-detail and append dialogs report save failures inline, flagging partial saves, instead of toasting.
- Toast copy names the outcome across more actions: catalog visibility per work and version, trash-empty counts, already-in-sync pushes, restored rule counts, pinning, version deletion, annotation batch delete, font uploads and settings sync.
- Scrollbars are thin and theme-aware app-wide, including the reader.
- Placeholder covers redrawn with spine lighting and a matte sheen, retuned dark-mode palettes, and a compact card size for list rows.

### Fixed

- Restoring default AI prompts no longer brings your old edits back afterward.
- Reading stats no longer double-count the same version across libraries and handle deleted books gracefully.
- Class-based dark mode (`.dark`) works again.

### Upgrade notes

- Back up the complete `DATA_DIR` before upgrading. Migrations 0038-0039 apply automatically.
- The old-storage cleanup cannot be undone in place: to go back, restore the database plus `files/` snapshot together.

## [0.4.2] - 2026-10-03

### Highlights

- Fonts can now be picked separately: reading font and CJK font are two choices in both the reader and share cards, uploaded fonts are auto-detected for CJK coverage, font names are localized, and the default reading font is now sans-serif.
- Full-text search rewritten for large books: capped results with explicit truncation/failure notices, background regex matching with timeout, and Enter/Shift+Enter navigation from a reworked directory search UI.
- Shared pins follow every content write with a 0037 repair for left-behind pins; freshly collected cards start without a false update mark, and shared-library writes retire stale reader caches.
- Personal annotation ink redrawn with tapered strokes and theme-aware repaint; selection toolbar and idea editor share one placement kernel; AI reading scope simplified to two options; unrenamed bookmarks render a single clean excerpt.

### Added

- Content revisions are pruned by the boot/periodic sweep: only the newest revision per book version (plus any still pinned by a library card) is kept, and orphaned blobs are collected.
- Every content write moves all collected shared pins to the new revision in the same transaction (private/shared re-chaptering, private/catalog metadata resets); migration 0037 moves forward pins left behind by the removed re-pin flow, and freshly collected cards start without an unread-update mark.
- Shared-library re-toc, append, and push retire version-scoped reader caches, so entering the reader no longer flashes the stale chapter list.
- Separate CJK font choice in the reader and share cards: Latin-first faces no longer rely on their own CJK coverage, uploaded fonts are auto-detected for CJK coverage, and font names are localized.
- Reader full-text search rewritten for large books: capped results with explicit truncation/failure notices, background regex matching with timeout, and Enter/Shift+Enter navigation.

### Changed

- Default reading font is now sans-serif; existing choices are preserved.
- AI reading scope simplified to two options (to here / full book); stored current-chapter values fall back to the default.
- Share cards show the full author list instead of the first author only, use slightly smaller excerpt type with looser line spacing, and give the chapter a smaller, dimmer suffix after a semibold title.
- Personal annotation ink redrawn with tapered strokes (dashed ideas, pen-style highlights repainted on theme change); notes-list styling unified.
- Selection toolbar and idea editor share one placement kernel; the idea editor is a single compact style without a pointer arrow.
- Directory search UI reworked: persistent header controls, full-width input, keyboard result navigation, and an always-visible compact result capsule.

### Fixed

- The reader directory now pulls a bottom-edge current chapter up to the landing spot instead of leaving it at the viewport edge.
- Interrupting a directory locate (wheel/touch) snaps to the landing spot instead of stranding the viewport mid-flight.
- Snap page-turns absorb residual wheel momentum for 350ms after a chapter jump; reverse scroll, touch, or keys release immediately.
- Unrenamed bookmarks render a single clean excerpt (no duplicated title) in notes, copy, and export; bookmark context aligns to sentence starts and prefers paragraph endings; custom bookmark titles can be cleared back to the excerpt.
- A settled in-app update failure can now be dismissed from the update dialog instead of lingering until the next update.
- Moving books to a shelf now refreshes the selection snapshot, so the batch organize dialog shows the current shelf instead of a stale uncategorized state.

### Upgrade notes

- Back up the complete `DATA_DIR` before upgrading. Migration 0037 applies automatically (shared pin follow-forward, idempotent).

## [0.4.1] - 2026-10-02

### Highlights

- Shared libraries grow up: member uploads, a publish dialog showing per-library sync state with push, in-place appends/re-chaptering, and "Updated" badges with a one-time notice for collectors.
- Book details gain word counts, conditional updated-time rows, expandable/copyable metadata, and file-name parsing for authors and edition tags.
- Reader behavior is refined: space pauses/resumes playback instead of turning pages, the TTS panel gains pause/resume plus stop, and paginated mode supports drag-to-select across pages with Up/Down-key turns.
- Downloads move into a unified dialog with format/content choice and a per-user remembered preference; bookmarks keep a searchable context excerpt across renames.

### Added

- Book detail pages (private and shared) show word-count and conditionally updated-time rows; long metadata values expand in place, copyable values copy on click, and compact numbers/dates reveal exact values on hover.
- File names now contribute authors and edition tags (e.g. 精校版); catalog uploads carry the edition name through.
- Catalog menus navigate from their headers and keep the collect action as a disabled already-in-library state instead of hiding it.
- Metadata grids auto-pack without holes; values wrapped onto two lines render slightly smaller.
- Shared libraries gain a member-upload switch: once opened, members can upload new works and maintain only the versions they uploaded.
- The publish dialog gains a "Published libraries" list showing each target library and its sync state (Content in sync / Content updated / Library updated / Content diverged); a push is offered only when the private copy leads.
- Shared-library versions support in-place content appends and re-chaptering, with previews (TXT only).
- Shared-library updates surface an "Updated" badge in detail and reader with a one-time notice; reading clears the mark.
- Shared versions published from a book already in the private library read as already collected instead of offering a duplicate collect.
- Hide causes are consistent everywhere: taxonomy-hidden works show an inert control naming the shelf, category, or tag responsible.
- Downloads use a unified dialog with format/content choice, a per-user remembered choice, and a version label for shared works; EPUB sources also offer TXT extraction.
- Bookmarks carry a context excerpt: renames keep the text, search matches it, and copy/export include it.
- Paginated mode supports mouse drag-to-select across pages with edge-dwell page turns; Up/Down keys turn pages in page mode.

### Changed

- The book-detail overflow menu is TXT-only; publish moved to the action bar.
- Manual source follow-up is gone: opening a book always serves the latest content, with no follow action.
- Space no longer turns pages: it pauses or resumes active playback, otherwise toggles the reader chrome, and never starts playback.
- The TTS panel primary action is now pause/resume with a separate stop button; starting playback from either panel dismisses the popover and unpins the chrome.
- Default reading layout for new users updated (type size, spacing, snap scrolling).
- The reader toolbar is locked by default.
- TXT chapter detection no longer treats "第X节" lines as chapters.
- TXT export layout is unified (Chinese paragraph indent, heading/separator rules); both formats support original/edited TXT.
- Notes render paragraph breaks with bookmark title and text shown separately, copy carries both parts; annotation export escapes Markdown and the CSV gains a Bookmark Context column.
- Delete-user confirmation no longer claims shared-library content is unaffected.

### Fixed

- Upgrading no longer refuses to boot over books whose source files are already gone; they are skipped with a migration anomaly while the rest of the library migrates.
- Reopening a book now scrolls the directory to the current chapter instead of replaying its stale position.
- The directory locate restores the sidebar scroll position and expands collapsed ancestors.
- Stacked dialogs no longer both close on Escape; menu clicks no longer trigger a parent drag.
- A corrupt EPUB export reports a missing file instead of an unsupported format; image-only books report no exportable text.
- The reader sidebar dock no longer flashes when toggling tabs, and the scrolled position holds across re-renders.
- Switching accounts after logout no longer lets reset defaults overwrite server reading settings.
- Paginated mode no longer opens short chapters half-empty or lands jumps on the wrong chapter.
- Pausing timed auto-reading with space no longer restarts the step from scratch.
- The Legado discovery login hint now names the long-press source menu instead of a pull-down gesture.
- Restored the missing English copy for the catalog upload hint.

### Upgrade notes

- Back up the complete `DATA_DIR` before upgrading. Migrations 0032–0036 apply automatically (member uploads, publish source base, read acknowledgements, bookmark context).

## [0.4.0] - 2026-09-30

### Highlights

- Shared libraries (online library): every user keeps a private library, and owners can create shared libraries with public/password/private visibility, invite codes, admin/member roles, ownership transfer, and per-library categories/tags.
- Snapshot publishing: an owner or admin publishes a private book into a shared library without moving it, and republishing identical content is idempotent. Readers collect shared works into their private library, and can fork a collected copy into an independent personal version with an explicit re-pin when the source updates.
- Catalog reading UX: shared works open directly for reading with version tabs, default-version ordering, work/version metadata overrides, and per-listing guest readability.
- Visibility is member-scoped: hiding a work, version, category, or tag hides it from ordinary members only. Managers keep reading, downloading, and collecting, with consistent badges across cards, rows, and the detail dialog.
- Shared-library trash: owner-only list/restore/empty/configure with per-library retention and capacity rules. Managers soft-delete into it, members never see it.
- Token-scoped external API at `/api/v1/ext`: six endpoints with one permission each; `/api/v1/**` is no longer reachable with an access token.
- The Legado book source now projects the live library model (private plus joined shared libraries), with timezone-aware dates and per-chapter timestamps.
- Settings ownership cleanup: library-home and profile preferences are per-user server settings, and reading preferences resolve from `readingConfig` with backfill defaults.

### Added

- Shared libraries, memberships, invites (Crockford-base32 codes), join-by-token discovery, ownership transfer, and instance switches `allowUserCreateLibrary`/`allowUserUpload`.
- Publish/collect/fork/re-pin endpoints with shared contracts; uncollecting offers an optional personal-data wipe.
- Per-book reader settings stored per user (`PATCH /books/:id/reader-settings`); legacy revision-meta values migrate on first read.
- Multi-author metadata: authors list, first-author mirror, and per-author filter chips.
- Avatar thumbnails (256px WebP, on demand, disk-cached).
- Per-library trash settings with owner trash UI; cover placeholders render the title under the artwork, and coverless-EPUB results are cached on the revision.
- External API (libraries/books/detail/file/upload/delete) with `updatedSince` sync filtering and head counts plus taxonomy per library.
- `users.timezone` with server-side date formatting for Legado; chapter `addedAt` carried across append and re-toc.
- Batch hide/show promoted to top-level selection-bar buttons; selection survives filter, search, sort, and page changes within one library.
- In-detail upload-as-new-version reusing the upload sheet with auto-select; version count badges on shared cards and rows.
- Owner user provisioning and account deletion UI with owned-library guards.

### Changed

- Catalog uploads land in the current category and private uploads on the current shelf; the upload sheet was rewritten with staged/running/settled states and per-shelf duplicate reporting.
- Hiding replaces unlisting wording everywhere (隐藏/显示); work and version hides are independent at every version count.
- The sidebar lists joined libraries with per-library taxonomy, ordering, hiding, and renaming; reveal-hidden moved to the view menu.
- Legado discovery shows one section group per browsable library; version labels ride in kind badges; search takes `scope=joined|private`.
- `PUT /settings` merges the stored library/profile blobs instead of re-listing fields; the guest sort/view fallback is guest-only; the `ui` blob drops the unread flat reading duplicates.
- The access-token permission registry covers `ext:*`; token CORS stays scoped to `Bearer bd_...` requests.
- The cover palette hashes a stable key carried across publish snapshots, so private and shared cards share one placeholder color.

### Fixed

- Similar-works suggestions withhold hidden works from non-managers.
- Fixed the `json_extract` bookmeta object bug: publication fields (publisher, series, ISBN) resolve again in book-source detail.
- Stale shelf/category/tag filters clear once the sidebar loads; the empty-filter state offers to clear filters instead of a dead retry.
- Shelf/tag counts refresh on book mutations without over-invalidation.
- Date display unified through a shared locale-pinned formatter.
- EPUB page backgrounds fill the page in paginated mode and keep painting in-document while scrolled.
- Opening a deleted shared work bounces back to the private library with a toast instead of stranding the reader.
- Notes overflow measured with clamping and uniform expand controls; bookmark cards show chapters; the notes filter fixed.

### Upgrade notes

- Back up the complete `DATA_DIR` before upgrading. Migrations 0018–0031 apply automatically (shared libraries, invites, work/version meta, default version, pins, instance switches, timezone, trash settings).
- Breaking: access tokens can no longer reach `/api/v1/**`. Grant `ext:*` permissions for automation clients and point them at `/api/v1/ext`.

## [0.3.8] - 2026-09-26

### Highlights

- Bookmark and idea annotations recovered their full content after the library-model migration: bookmarks show their saved excerpts again, and ideas keep their colors and styles.

### Fixed

- Retrying a failed in-panel update now follows the latest release instead of replaying a stale target, and the update dialog no longer shows duplicate banners or Close buttons.
- Server-sent update progress details are localized instead of leaking English action strings.
- Bookmark renames persist, and bookmark/idea reads return the stored snippet, title, color, style, and chapter reference.

## [0.3.7] - 2026-09-26

### Highlights

- Private-library book storage and reading data now use the versioned library model, laying the groundwork for future multi-library features; shared bookstores are not part of this release.
- The in-panel updater bundle now checks its production dependency closure before publication, addressing the missing-module failure that affected the 0.3.6 update package.

### Changed

- Login now uses revocable server-side sessions instead of JWTs; existing browser sessions must sign in again after upgrading.
- The library view menu groups columns and page size, uses compact controls for cover and card fields, and keeps book-display preferences in the library rather than duplicating them in Settings.
- Book cards place nonzero reading progress alongside author information, simplify the completed state, and show trash retention in a compact cover pill; list rows omit empty shelf placeholders.
- Reader dialogs, including ideas, excerpt sharing, replacement rules, and confirmations, center within the reading area and leave an open sidebar visible and interactive.

### Fixed

- The release workflow verifies imports from the flattened updater ZIP before publishing, preventing dependencies that resolve only through pnpm's symlinked store from breaking the staged server.
- Returning to the library no longer briefly changes the auto-column layout, and background data refreshes no longer dim the whole page.
- The About page has clearer copy feedback and consistent dark-theme styling.

### Upgrade notes

- Take a complete cold backup of `DATA_DIR` before upgrading; this version introduces new private-library, reading-data, and session tables. Existing JWT login cookies are not converted to sessions.
- Upgrading remarks: on first boot, an existing database automatically migrates legacy books into the private-library model (idempotent; safe to interrupt and restart). Databases that are already migrated skip this step, and fresh installs are unaffected. If the migration is blocked (for example conflicting usernames, or no unique owner) the server refuses to start with an explicit error instead of showing an empty library — restore from backup and resolve the reported issue.

## [0.3.6] - 2026-09-26

### Highlights

- Book selection now behaves consistently in grid and list views, with clearer feedback while selecting books across pages.

### Changed

- Page-wide `Ctrl+A`/`Command+A` now toggles the current page without discarding selections on other pages; shift-selection ranges reset when changing pages.
- Selection mode suppresses card hover actions that conflict with selecting books.

### Operations

- Pull requests and main-branch CI now exercise the in-container updater commit and rollback flows; release publishing requires successful CI for the exact tagged commit.
- Docker Compose now defaults to the moving `latest` stable image, with `BOOKDOCK_IMAGE` available to pin a version.

## [0.3.5] - 2026-09-26

### Highlights

- In-panel updates now show real phase progress and actionable, sanitized diagnostics, with task recovery after reopening About or reconnecting.
- Legado book sources now generate HTTPS URLs correctly behind TLS-terminating reverse proxies.

### Added

- Safe cancellation before an update switches versions, with temporary-file cleanup and a clear result that the old version remains active.
- A development-only update preview for trying progress, failure, cancellation, and recovery UI scenarios locally.

### Changed

- Update diagnostics now distinguish connection, response, download, extraction, verification, promotion, and startup health-check outcomes without combining them into a synthetic overall percentage.
- Legado source, login, import, cover, chapter, and EPUB resource links honor an exact `X-Forwarded-Proto: https` value while retaining the request host.

## [0.3.4] - 2026-09-25

### Highlights

- The library now uses numbered pages with a compact page selector, configurable page sizes, and a reorganized filter and display menu.
- Reading profiles now control chapter-title alignment, size, and spacing; TXT text layout follows reader settings while EPUB keeps its authored layout unless override is enabled.
- Book covers load through cached thumbnails, with the original image available to copy or download from book details.

### Added

- A library page selector with direct page entry, keyboard shortcut, and faster navigation across larger page ranges.
- Chapter-title controls for generated TXT headings and matching EPUB headings when book-layout override is enabled.
- Cached WebP cover thumbnails, generated for new covers and on demand for older books, plus original-cover copy and download actions.

### Changed

- Library pages load 24, 48, or 96 books at a time instead of extending a virtual list; the selected page is kept in the URL, and filters reset it to the first page.
- The library view menu separates filters from display options and groups cover appearance controls; reading selection, popovers, sidebar drawer, and floating controls received visual and interaction refinements.
- A local settings snapshot is restored at startup and synchronized with the query cache to reduce brief library-state changes while settings load.
- Reader theme colors and active book documents now stay aligned in dark mode, while interface wording and contrast were refined in both supported languages.

### Fixed

- A TOC click during reader startup or chapter loading now takes precedence over saved progress and highlights the selected entry immediately; navigation failures retain the selected entry for retry.
- Switching away from a two-section spread no longer leaves an adjacent chapter visible in non-continuous scrolling, and the later visible section identifies the current chapter.
- Reader sidebar panels retain their own scroll positions across switches, remounts, and refreshes; notes wait for the reader TOC before grouping by chapter.
- EPUB background images are preserved when applying reading themes, and TXT chapters can show the selected theme behind their generated content.
- Mixed upload results now describe successful, duplicate, and failed books accurately in both supported languages.

## [0.3.3] - 2026-09-23

### Highlights

- Owners can check and install releases from the About section, with automatic snapshots, health-gated restarts, and rollback when an update fails.
- Shelf and tag sidebars now support selectable sorting and pin-to-top, while library view defaults can be saved per user.
- Guest access is enforced as server-side read-only access, and reader themes and expired-session recovery now stay synchronized and recover cleanly.

### Added

- In-app release updates with release metadata, checksum verification, automatic database snapshots, launcher health checks, and rollback to the previous release.
- Five shelf/tag sidebar sort modes: manual, name, book count, recently added, and recently updated, with per-user direction preferences.
- About settings with runtime version information, release links, manual update checks, and copyable diagnostics.
- System, light, and dark reader theme modes, including live operating-system theme synchronization.

### Changed

- Shelf and tag membership timestamps are maintained by SQLite triggers, and pinned shelves/tags lead every sort mode without changing their membership timestamp.
- Book-list sort and grid/list defaults are now stored per user; explicit URL settings take precedence, followed by server settings, legacy local storage, and built-in defaults.
- Guest sessions are temporary and read-only: guest progress stays in the browser, unavailable actions are hidden or rejected server-side, and full TXT downloads are blocked.
- Username input is sanitized and uniqueness checks use normalized case- and width-insensitive values; password-setting endpoints now require at least eight characters while login remains non-empty-only.
- Settings were reorganized around shared cards, reading-timer controls moved to the statistics page, and the release workflow now runs the in-container update/rollback verification.

### Fixed

- Expired sessions now clear stale user caches and deduplicate concurrent recovery instead of exposing protected pages or producing duplicate redirects and error notifications.
- EPUB range loading retries recoverable failures, missing book title/author fields can be filled from filenames, and reader/TTS state transitions are safer for guest and authenticated users.

### Upgrade notes

- This is the first release containing the in-container updater. Existing deployments must perform one normal `docker compose pull` upgrade before using in-app updates; keep a complete backup of `DATA_DIR`, including `.jwt-secret`.

## [0.3.2] - 2026-09-22

### Highlights

- External clients can use operation-scoped access tokens with explicit permissions, lifecycle management, and safe cross-origin range access.
- Reader progress, TOC boundaries, annotation identity, and font fallback are more reliable across initial saves, duplicate chapter labels, cancelled chapters, and missing glyphs.
- Authentication transitions and reader loading now recover cleanly without exposing protected pages or producing duplicate redirects and error notifications.

### Added

- Operation-scoped `bd_` access tokens with hashed storage, expiration, enable/disable and delete operations, permission checks, token CORS, and redacted logging.
- Persisted annotation `chapterHref` metadata with a database migration so repeated chapter titles remain distinct in notes, exports, and AI ideas.
- Reader font fallback for CJK and symbol glyphs across system, CDN, and uploaded fonts.

### Changed

- Token authorization is limited to an explicit operation registry; range response headers are exposed for remote EPUB reads without adding credentialed cross-origin access.
- Reader progress seeding now uses the complete server response, TOC selection uses active chapter boundaries, and annotation grouping/export follows stable chapter hrefs instead of display labels.
- Web authentication revalidation keeps protected pages hidden, suppresses duplicate 401 redirects, and makes book action notifications identify the affected book.

### Fixed

- Saving the first reading progress no longer leaves the cache at `{ data: null }` when the server has already returned a complete progress record.
- The active TOC now loads the actual current directory boundaries; the first real chapter remains non-cancellable while later chapters can be cancelled and submitted correctly.
- Duplicate chapter labels no longer merge annotations, and missing CJK or symbol glyphs now fall back to an available font.

## [0.3.1] - 2026-09-20

### Highlights

- Improved reader startup and resume reliability: EPUB resource loading is more parallel and cache-aware, slow network states are visible without sticking, and invalid saved positions recover safely.
- Reader annotations, search navigation, and media handling are more stable across reflow, delayed iframe layout, chapter jumps, and deferred media loading.
- Share cards now adapt typography and layout to excerpt length, while the share editor is a single inline customization surface.

### Added

- Persisted raw EPUB chapter-text cache in browser IndexedDB with versioned namespaces and a bounded per-book LRU budget, plus bounded reader resource caching.
- Reader recovery controls for failed or slow iframe loading, invalid CFI fallback, retry, and start-over; explicit sidebar tabs and reading state restore safely.
- Deferred video/audio feedback with adaptive placeholders, readiness-aware controls, and retryable media errors.
- Active search-result highlighting, exact point-replacement jumps, stable chapter tracking, and improved replacement management UI.
- Server gzip/Brotli compression for eligible API/static responses while preserving range and binary-reader semantics.

### Changed

- EPUB loading reuses known archive sizes, bounds range reads, parallelizes resource URL resolution, and keeps heavy media off the initial text-rendering path.
- Annotation and bookmark positioning now preserves element-edge CFI ranges, orders annotations by numeric reading position, and survives iframe/layout stabilization and tab focus changes.
- Share card typography, CJK wrapping, footer anchoring, templates, and customization controls were redesigned; uncategorized library navigation now exits only when it becomes empty after a mutation.
- Reader search range mapping recognizes block boundaries and active-result state without treating transient highlights as annotations.
- Test and fixture data no longer relies on real book titles or private sample metadata.

### Fixed

- Mid-chapter bookmarks and annotations no longer collapse to the chapter start when CFI boundaries use element containers.
- Search ranges across paragraphs, delayed overlay layout, duplicate media play buttons, native loading controls, and media retry states are handled correctly.
- Saved reading positions are no longer overwritten by initial start-of-book relocations before restoration settles.

## [0.3.0] - 2026-09-20

### Highlights

- Introduced the Legado book-source integration: Bookdock can serve its library to the Legado app with category browsing and search, rich-HTML chapter content with text replacements applied, EPUB images and media-overlay audio/video, and login-free scoped access keys.
- Added a personal Profile page with reading achievements and a currently-reading showcase, replacing the account section in Settings, plus an Integrations settings section with planned-integration previews.
- New governance controls: a per-user trash capacity cap with oldest-first auto-purge, an owner-set instance upload limit, and a per-user book-title auto-detection toggle (Auto-detect book titles).
- The reader now respects each book's own typography by default, EPUB TOC keeps its native nesting, and reading-position bookmarks survive layout changes reliably.
- Library batch operations gained per-action toasts with failed-item retry, and the whole client moved onto shared Modal/ConfirmDialog/SmartMenu surfaces with consistent, action-specific toast copy.

### Added

- Legado book source service under `/api/v1/legado`: source manifest, explore with a dynamic category page (section headings, sort selector, shelf and tag buttons; chosen sort persists), search, book info, TOC with volume detection, chapter content, covers, and in-book media resources. Settings gains an Integrations section with an enable switch, access mode (Sign in before use / Sign-in-free access), an Include illustrations and media toggle, copyable source URL, one-tap import, QR import, and source-link regeneration.
- Read-only scoped access keys (one active key per user; SHA-256 hash for authentication, an AES-256-GCM encrypted copy so the key can be viewed again later) for login-free Legado access, carried as a `?key=` parameter in the generated source URL, with 90-day / 1-year / permanent durations; automatically revoked when the service is disabled or the access mode changes. New `legado_access_keys` table (migration 0004).
- Legado renders content as rich HTML (`<usehtml>`): EPUB chapters keep inline styles and paragraph indentation, book details aggregate the synopsis plus file size / original file name / added and updated dates into the intro, and search/explore items carry kind and word-count badges with covers.
- Legado media: when Include illustrations and media is on, chapters embed images, media-overlay audio becomes tap-to-play cues, and videos open through Legado's player; covers and media are served from a cache-aware, path-traversal-guarded resource route.
- Profile page (`/profile`): hero card with avatar/username/member days, Reading Achievements stat cards, a Currently Reading continue-reading shelf, a home-settings dialog for per-module visibility and public-profile preferences (stored locally); avatar/username/password management moved from Settings.
- Auto-detect book titles: title and author extracted from noisy file names (noise brackets, author suffixes, site watermark tails) at upload and metadata reset; per-user toggle, default on.
- Trash capacity cap (Unlimited / 1–5 GB): exceeding it permanently deletes the oldest trashed books, checked on trash access and at boot.
- Owner-only instance upload limit: presets from 100 MB to 5 GB in Settings, validated server-side within 5 MiB–10 GiB, enforced on upload and TXT append; the public instance endpoint exposes the effective cap so anonymous visitors see the real limit before signing in.
- Library search now also matches format, description, series, subjects, publisher, ISBN, identifier, source, shelf, and tag names; added sort by upload time.
- Batch actions report per-action results, and failed items can be retried alone; a partial shelf-move failure now warns explicitly instead of looking successful.
- Integrations settings previews planned connectors (OPDS, KOReader sync, WebDAV & cloud drives) as disabled roadmap cards.
- Reader reading-position bookmarks persist via the canonical `contentCfi` location (renamed from `anchorCfi`), which stays accurate across scroll/resize re-layouts.

### Changed

- With Override Book Layout off, the reader keeps each EPUB's own line-height, indent, paragraph spacing, and alignment (no injected paragraph CSS); the override defaults now start off.
- Snap page-turn across chapter boundaries at the scroll clamp (foliate-js patch #44); the click that refocuses the window no longer double-turns a page, and the activation-click guard was broadened to more browser focus scenarios.
- Upload sheet and book details rebuilt on the shared Modal; the add-reading-record dialog and share card moved onto the same shared surfaces; duplicate-only uploads now warn instead of silently succeeding.
- Destructive confirmations standardize on the upgraded shared ConfirmDialog (backdrop blur, focus management, contextual warnings).
- Reader side menus and the selection bar unified on SmartMenu/MenuFlyout behaviors; the reader sidebar's hover-expand zone no longer overlaps the top header strip.
- Toast copy de-genericized across the app: delete/restore/purge, upload, batch, and settings-save toasts now name the affected book or the specific failure instead of a shared success/failure string; the stats page uses loading skeletons.
- Settings reorganized into Library and Upload groups; account entry in the header now opens the Profile page with a left click.
- Chinese UI copy consistency pass: the product is written 书坞 everywhere (profile member-days and public-profile hint included), hard-coded stats/WebDAV strings moved into i18n, metadata-save and read-status labels reworded.
- Reading-position bookmark detection uses CFI range intersection; the sidebar reopens to its remembered state after toolbar unlock.
- EPUB TOC now preserves the native nesting of NCX navMap and EPUB3 nested lists; stored chapter levels of existing books are upgraded lazily (the upgrade intentionally does not bump the book's update time).
- AI citation ordering now follows the cfiRange reading order so multi-cite answers list passages in book sequence.

### Fixed

- The library header's trash-cap indicator showed a malformed raw warning string with an empty size; it now renders the short cap label with the formatted limit.
- TXT multi-volume joins no longer mis-offset chapter boundaries when volumes are merged before parsing.
- Recovering a normalized TXT no longer duplicates the first-chapter title; a duplicated leading heading inside chapter content is now removed.
- A single malformed replacement regex no longer breaks TXT export or Legado chapter delivery (rules are isolated per-rule).
- The annotation highlight bubble no longer lingers or misplaces after selection changes, and the library sidebar's uncategorized row renders correctly in both list and grid modes.

## [0.2.4] - 2026-09-19

### Highlights

- Rebuilt the legacy text-transform feature into the unified text replacement module, with global pattern rules and book-local point patches, wired through reader search, AI visible content, and TXT/EPUB export.
- Expanded the reader media experience with a media-overlay pill with scrubbing, a dedicated image viewer, and deferred, theme-aware inline video.
- Overhauled trash, upload, and cover workflows: retention countdown details and a per-user trash master switch, resilient upload feedback, and durable placeholder cover colors that users can pin.

### Added

- Media overlay pill with dual-color progress, interactive scrubbing, text-cue synchronization, SMIL time tolerance, and mutual pause coordination with TTS, plus an image viewer and image context menu with zoom, pan, save, and copy actions.
- Per-user trash master switch: turning it off permanently deletes the current trash and bypasses the trash for later deletions; the trash now also shows deleted-days and purge countdown, total and freed sizes, server-side deleted-at sorting, and list/grid parity.
- Per-item upload retry, a sheet that stays resumable when closed mid-upload, localized row errors mapped from server codes, and a read-only instance upload limit (`uploadMaxBytes`) used for client-side pre-checks.
- Pinned placeholder-cover palettes picked from the edit dialog's cover overlay; the default palette now hashes the immutable book id, and the library list surfaces the pin without shipping full book meta.
- Book details show the original uploaded file name as a copyable row, and the library list response carries the total size of all matching books.

### Changed

- The text-transform module is now text replacement: pattern rules with global and per-book scopes, book-local point patches, per-book enablement overrides, validation with isolated regex execution, management dialogs, and a migration that preserves legacy transform data.
- Inline media decompress after text is on screen instead of during chapter preparation, videos gain themed wrapper cards with tap-to-play, and legacy cover-float and 0em table styles are normalized to prevent multi-column pagination overflow.
- Duplicate uploads merge requested tags into the existing book without silently moving its shelf, and the sheet reports the already-exists outcome.
- Stabilized reader lifecycle across book switches (loading, navigation, cached content, TOC state, bookmark anchors); started books now display an explicit 0% progress bar.
- Delete confirmations and toasts switch to permanent-delete wording while the trash switch is off.

### Fixed

- Shelf and tag sidebar counts no longer include trashed books.
- The upload sheet no longer closes on mouse release after a drop (Chrome's trailing `dragleave`), reopening shows a clean queue instead of stale completed rows, and drag-over highlighting is a subtle tone swap rather than a flashing border invert.
- Navigating to chapters that begin with tall images syncs TOC and marginal titles immediately by counting viewport-overlapping replaced elements.

## [0.2.3] - 2026-09-16

### Highlights

- Refined the vendored reader baseline and book ingestion pipeline for EPUB compatibility, metadata extraction, TXT normalization, and generated TXT artifacts.
- Expanded TXT workflows with chapter-aware content append, automatic continuation prediction, per-book TOC customization, and live previews.
- Continued the library, book-details, settings, and responsive UI polish pass with stronger reader scrolling stability and clearer metadata workflows.

### Added

- TXT append from a file or pasted text, with overlap-aware chapter preview, selectable append start, progress scaling, and reader-cache invalidation after save.
- Per-book TOC previews and custom rules, including template copying, manual regex testing, hierarchy-aware chapter boundaries, and cancellable detected boundaries.
- Regression coverage for TXT parsing and append flows, TOC scoring and migration, book metadata workflows, reader continuous scrolling, and the updated UI.

### Changed

- Improved TXT chapter scanning by compacting unobserved hierarchy levels, preserving excluded leading text, and sharing merged chapter ranges with AI retrieval.
- Refined built-in TOC presets and migrated legacy seed orders and definitions while preserving user-owned rule data.
- Updated the reader's continuous-scroll loading and layout compensation for touch continuation, backward buffer recovery, and late font/image expansion.
- Polished book covers, metadata disclosure, classification controls, account management, reading-data settings, trash settings, and English/Chinese localization.

### Fixed

- Prevented unmatched parent TOC levels from artificially nesting otherwise flat TXT chapters.
- Preserved reading position and existing annotations when TXT content is appended, while rebuilding only the derived EPUB artifact and scaling progress to the new length.
- Reduced continuous-scroll jumps when preceding chapters are inserted or expand after their initial layout.

## [0.2.2] - 2026-09-14

### Highlights

- Added automatic reading in scroll mode with smooth scrolling and timed page turns, speed control, pause/resume, progress display, and coordination with TTS.
- Improved continuous-scroll loading and navigation stability when adjacent sections load or the reader moves across buffer boundaries.
- Continued the reader and library UI polish pass with responsive layouts, touch-friendly controls, themed surfaces, clearer overlays, and empty/error states.

### Added

- Automatic-reading sessions with selection-aware pausing, manual-navigation rebasing, and a dedicated progress indicator.
- Batch deletion for annotations from the reader notes panel.

### Changed

- Refined the existing TOC, search, notes, annotation export, reading-history, and statistics interfaces, including expandable long notes, clearer batch-selection controls, export previews, and localized duration/word-count display.
- Polished the existing book-detail and cover-editing screens, library selection flows, settings edit modes, and modal/flyout placement.
- Improved reader text-conversion synchronization for TOC labels and theme-aware search highlighting, plus popup and selection dismissal across pointer, keyboard, and iframe interactions.
- Updated English and Chinese localization and reader visual tokens for the revised presentation.

### Fixed

- Prevented continuous-scroll jumps and buffer races during adjacent-section loading and backward navigation.

## [0.2.1] - 2026-09-11

### Highlights

- Expanded the reader workspace with richer AI conversations, annotation and sharing flows, speech playback, text transformations, and seamless continuous scrolling.
- Improved library and settings management with responsive presentation, ordered tags, editable TOC presets, unified font management, and clearer recoverable feedback.
- Hardened account validation and failed-login protection for self-hosted users.

### Added

- Reader assistant context slots for selected text, selected paragraphs, and chapters, plus chapter reference chips, durable conversations, stale-history protection, and shared request contracts.
- AI chat from quoted selections, paragraph-aware selection handling, reader-font propagation, richer quote and idea previews, and consistent annotation/share limits and actions.
- Stable browser speech playback with selected voice languages and delayed voice-list refresh, plus an authenticated same-origin Edge TTS gateway with timeout, cancellation, framing, ordering, and shared contracts.
- Provider branding assets and icons for AI and TTS settings, including LM Studio detection.
- Seamless continuous scrolling with viewport-aware adjacent-section loading, reserved heights, edge wheel intent, retained placeholders, and distant-view virtualization.
- Stable point-patch range resolution across text nodes and shared web/server TXT export handling for patches spanning text runs.
- User-defined tag ordering with duplicate-name protection for tags and shelves.
- Stable built-in TOC preset identity, restore-missing-presets support, and an ordered pattern editor whose levels follow the visible rows.
- A unified system, built-in, and uploaded font catalog with per-user visibility, display names, ordering, and uploaded-font scope management.
- Configurable failed-login rate limiting through `AUTH_RPM`, shared validation limits for account credentials and user-owned names, inline error states, typed transient notifications, and a root error boundary.

### Changed

- Improved reader presentation and navigation on narrow screens, with more consistent touch interactions, selection lifecycle, history navigation, page titles, themed favicons, statistics, and settings editing.
- Refined book details, cover editing, context menus, shelf/tag counts, empty states, filters, responsive library styling, settings synchronization, and mobile row layout.
- Improved reader transformations, TXT exports, search/annotation behavior, sharing templates, quote actions, and user-visible text consistency across reading workflows.
- Refined reader assistant controls, context handling, model selection, restored sessions, and provider behavior without exposing secrets or hidden execution details.

### Fixed

- Preserve continuous-scroll position when adjacent chapters load or late iframe layout expansion occurs; ignore no-op anchor recalculations and invalid transient fractions so loading a chapter cannot jump back to the current chapter start.
- Prevent mixed view/placeholder geometry failures while distant continuous-scroll sections are virtualized and restored.
- Preserve leading whitespace and line breaks in edited book descriptions, while still treating whitespace-only values as empty.

## [0.2.0] - 2026-09-08

### Highlights

- Expanded the Web reader into a more complete reading workspace with mobile-friendly library and reader layouts.
- Added a bounded, read-only AI reading workflow with provider profiles, retrieval, citations, durable history, retry, and cancellation.
- Added a Web TTS baseline for transformed text, chapter and selection playback, voice and rate controls, sentence highlighting, chapter continuation, and user-owned voice services.

### Added

- Author and series navigation using existing book metadata.
- Annotation export to Markdown, plain text, and CSV, with copy actions and reversible note sorting.
- EPUB footnote handling using the existing reader engine support.
- Structured server request logs with request context for self-hosted troubleshooting.
- Reader AI tools for bounded chapter reading, lexical retrieval, citations, persisted threads, and visible checkpoint restoration after refresh or SSE loss.

### Changed

- Improved responsive layouts, touch usability, reader navigation, and library organization workflows.
- Expanded reader AI settings and assistant controls while keeping provider secrets server-side.
- Hardened AI tool execution and generation lifecycle handling, including retry, cancellation, ownership checks, and bounded diagnostics.

### Operations

- Aligned the server, Web, and shared package versions to `0.2.0`.
- Prepared the single-container Docker deployment around a persistent `DATA_DIR` and the `/api/v1/health` health check.
- Replaced the historical migration chain with a clean database baseline for the 0.2.0 release.

### Upgrade notes

- The 0.2.0 database baseline does not provide an automatic upgrade path from 0.1.0.
- Before changing deployments, make a complete cold backup of `DATA_DIR`, including the hidden `.jwt-secret` file.
- This release does not include an in-app backup center or online restore.

## 中文

### [未发布]

#### 新增

- 外部 API 的 `GET /api/v1/ext/books` 与 `GET /api/v1/ext/books/:versionId` 现在返回私有书库的 `readStatus`、`progress`、`lastReadAt` 和 `pinnedAt` 字段，新增 `readStatus`/`pinned` 筛选与 `author`/`lastReadAt`/`progress` 排序，`PATCH /api/v1/ext/books/:versionId` 支持更新私有书库的 `readStatus` 与 `pinned`，并新增 `POST /api/v1/ext/books/batch` 批量整理接口（沿用 `ext:update-book` 权限）。
- Web 朗读和 Media Overlay 播放新增定时关闭。朗读可选择 15、30、45、60 分钟或播完当前章后停止，在面板和悬浮朗读控件上显示倒计时；Media Overlay 胶囊新增定时按钮，可在 15、30、60 分钟、播完当前章和关闭之间循环切换。到点或当前章结束后会自动暂停播放。

#### 优化

- Web 书库卡片将不足 1% 的阅读进度显示为 `<1%`，未读到结尾时最高显示 99%。有阅读时间记录的书，即使进度为零，详情页也会显示「继续阅读」。
- Web 书籍详情和封面编辑器加载大图时，可先显示书库中已缓存的封面。
- 在 Web 端编辑想法时，可以直接将图片粘贴到输入框。图片预览也新增了关闭按钮。
- Web 端支持在动态和通知详情中编辑、分享或删除自己的想法。书库管理员也可以删除管理范围内的想法。
- iOS 和 Android 支持轻点流式排版书籍中的插图来放大、保存或分享。讨论详情可打开对应书籍，也可从能定位的引文跳回原文。
- Web 书库按「最近阅读」排序时，未读书籍按导入时间参与排序，不改写 `lastReadAt`。首页「继续阅读」只显示有阅读时间记录的在读书籍，进度为零也会保留。
- Android 和 iOS 现在与 Web 阅读器的手动计时行为一致。离开阅读器后，计时会在可配置的宽限期内暂停；关闭保存面板会保持暂停状态，方便稍后继续。iOS 实时活动仍支持后台计时。
- 起点元数据查询现在返回更大尺寸的 600px 封面，并从读者标签填充书籍标签，不再使用编辑标签。已有的 300px 封面链接仍然可用。
- Web 书籍详情页和封面编辑现在加载更高分辨率的封面，列表和网格继续使用较小的缓存缩略图。
- Web 书籍详情页现在会在 60 秒内复用已加载的详情，与移动端一致。
- Web 阅读器会在你停留于书籍详情页或悬浮书籍卡片时预先准备开书请求，并在 20 秒内复用这次结果。
- 已打开 Web 阅读器的重校验现在只读取书籍元数据和阅读进度，不再在切回窗口或重连时重新加载整套出版物数据。
- 将收藏书籍的「来源书库」从 Web 详情顶部标签行移至底部信息区（点击可跳转对应书库，共享书库改名后自动同步），并在 iOS 和 Android 详情的「更多信息」中同步展示；Web 详情宽屏下的状态、分类与标签行现在保持单行，超出标签自动收进 `+n`。

#### 修复

- Web 普通接口请求现在会在 30 秒后超时，并在网络短暂失败后自动重试一次，不再无限等待；写操作仍不会自动重试。
- Web 阅读器同步多端进度时，如果目标正文已在屏幕内，或你已继续滚动或翻页，会保留当前阅读位置。
- 修复 Web 阅读器连卷模式下跳转章节后仍保留不连续旧章节的问题，避免继续滚动时误入先前加载的章节或跳过中间章节，并确保新章节正常触发预加载。
- 书评现在支持最长 200 字符的标题和 100,000 字符的正文，与编辑器上限一致，不再因旧上限在服务端拒绝较长内容。
- Web 发版后普通打开页面或刷新现在会加载最新的前端壳，不再从离线 Service Worker 缓存返回旧构建；带哈希的静态资源仍保留离线缓存。
- 修改封面后，下载或复制封面现在会获取当前图片，不再拿到浏览器缓存的旧封面；未带版本参数的封面请求改为重新验证，不再按永久缓存返回。
- Web 元数据刮削现在支持仅新增标签或补全空分类时直接点击「应用」，无需更新封面；未勾选「替换已有信息」时也不再覆盖已有分类，与 iOS、Android 行为一致。
- 点击或选中朗读高亮覆盖的正文时，不再触发笔记操作或显示手型指针。

### [0.8.20] - 2026-12-27

#### 优化

- Web 打开书籍时先显示阅读主题背景。首屏加载超过 350 毫秒时，转圈才会淡入。正文就绪后遮罩淡出，读屏软件可区分正在打开书籍和正在加载章节。

#### 修复

- 修复 Web 从书库重新打开已有缓存进度的服务端书籍时，正文可能一直加载的问题。

### [0.8.19] - 2026-12-26

#### 亮点

- 书坞原生 iOS 客户端 1.0.0 正式发布，支持 iPhone 和 iPad。可作为独立的离线阅读器使用，也可连接自托管书库。适用于 iOS 17 及以上版本，提供无签名 IPA 供自行签名安装。[iOS 1.0.0 发布页](https://github.com/BookdockDevs/bookdock/releases/tag/ios-v1.0.0)
- 可设置每日和每周阅读时长目标，以及年度读完本数目标。同一账号的目标可在 Web 和兼容版本的 iOS 客户端之间同步。
- 在 Web 打开服务端书籍时，可以接着其他设备保存的最新位置读。
- Web 书库默认按书名、作者和系列搜索，也可切换范围来查找更多书籍信息。

#### 新增

- Web 书库首页用「阅读目标」卡片取代原有的阅读统计横条。登录后可查看进度及超额完成情况，宽屏下还会显示本周每天的阅读时长和当前连续阅读天数。可在设置中通过「首页阅读目标」开关控制显示。
- 外部书籍 API 支持可选的 `searchScope` 参数。「阅读」（Legado）书源搜索采用完整的书籍信息范围。

#### 优化

- Web 阅读器显示缓存正文时会同时检查更新的阅读进度，找到后自动跳转。切回阅读标签页、恢复网络连接，或闲置后移动鼠标时会再次检查。返回书库或切回书库标签页时，「最近阅读」和按最近阅读排序的书籍列表也会刷新。
- Web 书库搜索可切换到「全部信息」，同时匹配简介、出版社、ISBN、主题、分类和标签。浏览器会记住所选范围。
- Web 书架将封面比例和展示方式合并为「封面显示」，提供「完整显示」「2:3 裁剪」和「3:4 裁剪」。「完整显示」保留原图比例，在 2:3 格子里贴底显示整张封面。网格封面使用内描边和阴影。
- Web 阅读档案和阅读统计遵循「显示隐藏」设置。所有者仍可直接打开隐藏书籍的档案。
- Web 阅读统计、阅读档案和阅读目标统一使用分钟和小时显示时长。非零时长不足 1 分钟时显示「< 1 分钟」，累计时长继续以小时计，整小时或达到 100 小时时省略分钟。阅读目标的百分比和进度弧按显示的整分钟计算，达标时才显示为 100% 或以上。
- Web 阅读器切换主题时直接更新当前章节的配色。
- Web 阅读器中，点击单条想法会在原文附近打开预览，同一处有多条想法时直接打开完整列表。滚动阅读时，选区工具栏和想法、查词、翻译弹窗会跟随对应的正文位置。

#### 修复

- 点击 Web 编辑器「导入章节」弹窗中文件拖拽区域的任意位置，即可打开文件选择器。
- 修复深色模式下 Web 书籍封面边缘出现彩色描边的问题。
- 后台刷新失败时，Web 通知及 AI、词典、文本替换和目录规则设置会继续显示上次加载的数据。

### [0.8.18] - 2026-12-24

#### 亮点

- Web 支持导出浏览器本机书籍的阅读时长与笔记，离线时和访客均可使用。
- Web AI 助手可查阅本机书籍的目录与正文，支持全书搜索和引用跳转。
- 改善 Web TXT 与 EPUB 编辑后的续读体验，原落点失效时可尝试定位到附近正文。

#### 新增

- Web 支持导出单本或全部本机书籍的阅读时长与笔记。已登录用户导出全部档案时，可以选择本机或服务端记录。
- Web AI 助手支持对本机书籍查询目录、读取章节正文和搜索全书。回复以流式方式显示，支持点击引用跳回正文，并遵循所选的阅读范围、模型和工具。

#### 优化

- Web 朗读优先从当前页能看到句首的句子开始，整句和逐词高亮随阅读主题调整，在线朗读时会为连续短句预缓冲更多内容。
- Web 读完页的累计时长、阅读天数和笔记统计可跳转至侧栏对应的「统计」或「笔记」页，登录后可用。日期、单位和评分文案支持本地化，统计加载中会显示占位，访客隐藏读完排名。滚动模式增加分隔线和留白，翻页模式将读完页居中并隐藏末页的页眉和页脚。
- Web 阅读器的页眉和页脚各自分配列宽。仅配置中间的章节名时，标题可使用整行并保持居中。已配置的字段在内容暂缺时仍保留位置。
- 打开浏览器本机 EPUB 时先显示正文，再在后台补算缺失的全书字数，无需重新打开书籍。
- Web 复制阅读主题、配色、CSS 卡片或高亮规则时直接保存副本，失败时显示提示。读者可以复制实例共享资源及其引用的图片，登录后图片副本会一并上传。
- 当前配色、CSS 与高亮规则唯一匹配某个库内主题时，Web 阅读器会将该主题显示为选中，已保存的选择保持原样。CSS 卡片可引用的图片上限从 8 张提高到 32 张。
- Web AI 会话闲置四小时后不再自动恢复，未发送的草稿和章节引用仍会保留。后台任务创建的会话沿用创建时的阅读范围、工具和模式，并支持切换模型。
- Web 共享书库独立保存排序偏好，默认按最新加入排序。切换书库会清除 URL 中的排序，遇到共享书库不支持的排序时使用已保存的偏好，回收站继续独立排序。
- Web 书库卡片、列表和「最近阅读」会隐藏低于 0.5% 的进度。统一封面的书脊样式并收敛圆角，「完整显示」模式下描边、阴影与角标贴合原图。「最近阅读」与下方书库之间新增分隔线。
- 服务端批量加载 Web 书架所需的书籍修订和封面配色。原书不可用时，Web 阅读档案会复用已缓存的封面。
- 对外书库 API 可在服务重启后继续使用仍有缓存的已完成同步游标。书库变化后，服务端在返回缓存分页前会重新检查条目可见性。
- Web 元数据设置对已保存的 API 密钥脱敏显示。密钥输入框留空时仍可测试已保存的密钥，也可以在同一弹窗中更换或清除密钥。

#### 移除

- 移除 Web 文本替换列表中的「正则」徽章，规则编辑器仍提供正则开关。

#### 修复

- TXT 或 EPUB 编辑导致原阅读位置失效时，Web 阅读器会尝试定位到附近保留的正文或可可靠匹配的章节。阅读中收到更新且无法恢复时，会保留当前页并提示。
- Web TXT 编辑器按一次 Enter 即可另起一段并显示段间空白。Backspace 或 Delete 可一次删除段落间隔，撤销可回退这次编辑。粘贴纯文本时，文本行之间的单个换行也会分段，已有空行会保留。
- Web TXT 编辑器保存后保留当前章节，并在后台确认新修订的编辑权限。保存服务端 TXT 或 EPUB 修改后，会清理该书过期的阅读启动缓存。
- Web 阅读器在翻页与滚动模式之间切换时保留当前可见正文和阅读位置。旧 TXT 章节的自带背景在翻页模式下不再盖住所选配色或壁纸。
- 减少 Web 打开 EPUB 章节或恢复阅读位置时的排版跳动，也覆盖同章插图之后的纯文字页。滚动模式跨章跳转时的闪动和画面偏移也有所减少。
- Web 朗读的逐词高亮在多句共用同一文本节点或跳过链接时仍能正确对齐。开启自动翻页后，高亮可跟随跨页句子。
- 离线笔记中的自写内容因书籍修订或权限变化被拒绝同步时，Web 会汇总提示。
- Web 阅读档案导入的关联对话框每次打开时都会刷新匹配预览，加载成功后才允许确认。确认前若匹配发生变化，对话框会提示并刷新预览。
- 发布阅读主题到实例时，相关个人主题改动会在同一事务中保存，避免发布失败后只保存了部分设置。
- 修复 Web「最近阅读」横向滚动时卡片描边、阴影被边缘裁切，以及文字越过渐隐区域重新露出的问题。

### [0.8.17] - 2026-12-17

#### 亮点

- 在原有 MDX 词典基础上新增在线词典与外链词典规则，内置常用预设，支持 JSON 导入导出、CSS/JSON 释义提取、可选服务端代理以及免登录本机独立管理。
- 为游客与离线阅读新增本机目录规则与替换规则，已登录账号断网时自动回退至只读缓存快照。
- 焕新 Bookdock 品牌 Logo，并全面打磨 Web 阅读器、查词与翻译浮窗及书摘分享卡片的视觉与流畅度。

#### 新增

- Web 端与服务端在原有 MDX 词典基础上新增在线词典与外链词典规则，内置汉典、有道词典、中文维基百科、Free Dictionary、百度百科与 Google 搜索等预设，支持 JSON 规则导入导出、CSS/JSON 释义提取实时预览与可选服务端代理，未登录时也可在浏览器本地独立管理词典。
- 为游客与离线阅读新增浏览器本地目录规则（含内置预设）与全局替换规则；已登录账号离线或服务端不可达时自动降级为只读缓存快照，保留查看与使用能力。

#### 优化

- 焕新 Bookdock 品牌 Logo，在 Web 端、浏览器扩展图标与 iOS 应用及启动图标中统一采用新版双帆书脊造型与浅/深色自适应配色。
- 优化 Web 阅读器查词与翻译弹窗：改为按选区锚定的区间自适应高度，查词顶栏直接展示当前词头与外链入口，放宽并统一主题色调选择器，优化词典 iframe 排版与细滚动条。
- Web 阅读器切换字体时提前预加载目标字体，并缓存最近使用的设备字体地址，减少切换字体时的默认字体闪烁。
- 优化 Web 书摘分享弹窗与全屏弹窗遮罩：移除全屏背景模糊并优化预览滚动层以提升打开与长书摘滚动流畅度，为「复制图片」按钮补充行内已复制反馈，打开弹窗时自动将靠后的选中项居中滚入视野，并为横向溢出的选项栏增加动态边缘渐隐遮罩。
- 统一优化 Web 设置中各列表开关（词典、替换规则、目录规则、TTS 服务、AI 提示词与访问令牌），改为按条目乐观更新，消除切换单条开关时整表变暗闪烁的问题，并将离线只读提示统一收入卡片内横幅。
- 重新构建 E-Ink Web 客户端产物，同步安全区边距与滚动模式页面背景处理。

#### 修复

- 修复 Web 阅读器在较小行间距下的高亮叠加加深与划线压字问题，统一改善拖选、荧光笔高亮、搜索结果、语音朗读及划线的显示效果。
- 修复 Web 书摘导出图片时偶发段落间距异常偏大的问题：导出时完整保留小数字号且不再固定段落高度，避免重排后在段尾留出多余空白。
- 修复微信读书上游小版本更新导致书籍信息刮削与阅读记录导入失败的问题：更新网关请求版本并放行正常回包中的非致命升级提示。

### [0.8.16] - 2026-12-12

#### 亮点

- 升级 Web TXT 与 EPUB 编辑工作台：支持服务端书籍按需加载章节、复用离线缓存、本地草稿持久化撤销/重做历史，以及全新重构的草稿差异对比与历史步回溯。
- 以独立的「读完里程碑」取代「阅读轮次」，并在 Web 阅读档案的阅读明细时间线中以里程碑卡片展示。
- 增强 Web TXT 章节导入与目录整理，支持目录插入标记、智能续接建议以及拖拽调整章节与卷的层级顺序。

#### 新增

- 服务端与本机书库均支持独立记录书籍的读完里程碑。通过切换状态为「已读完」、阅读末尾标记或补录记录均可自动记入读完日期（同日去重）；补录记录现支持仅保存读完日期，无需填写时长或进度。
- Web 阅读档案的「阅读明细」时间线直接展示「读完本书」里程碑卡片，支持通过日历弹层行内修改读完日期或通过卡片菜单删除。
- Web TXT 编辑器导入章节时，可在目录中拖动插入标记，或跳到当前章、整卷之后。预览会根据插入位置建议续接起点，并可查看已忽略的章节或手动选择起始章。
- Web TXT 编辑器支持将章节或卷拖到其他目录项之前、之后或内部；移动整卷时，卷内章节随同移动。
- Web TXT 与 EPUB 编辑器的浏览器本地草稿持久化保存撤销/重做历史（最多 100 步），撤销回已保存状态后仍保留重做记录，重新打开工作台时自动恢复。
- Web TXT 与 EPUB 的草稿差异弹窗内置历史步回溯：支持前后切换步骤、点击步数跳转、切换「对比已保存 / 仅看本步」，以及将任意历史状态应用回草稿且不丢失重做历史。

#### 优化

- 简化阅读记录模型，将阅读会话、阅读状态与读完里程碑解耦：重新打开已读完的书籍不再自动改回在读状态，切换离「已读完」状态时保留历史读完日期。
- 将 Web 阅读器「章余时」的估算速度与该书阅读记录账本统一，与阅读档案统计同源，不受切换标签页影响。
- Web TXT 与 EPUB 编辑器打开服务端书籍时仅加载目录和当前章，切换章节按需读取正文，保存时仅上传改动的正文与目录结构。
- Web TXT 与 EPUB 编辑器命中同版本离线整书缓存时直接复用本机内容，未离线缓存时复用阅读器已缓存的目录清单与资源会话，同时延迟显示瞬态加载提示，减少快速加载时的闪烁与重复请求。
- 更换服务端 TXT 书籍目录规则时，服务端结合当前草稿（含未保存的正文修改与章节移动）生成分章预览，应用到草稿后重新打开可继续编辑。
- Web TXT 章节导入优先在浏览器中解码文件，导入后的章节层级与预览一致，并沿用当前目录规则。
- 重构 Web TXT 与 EPUB 草稿差异弹窗：支持字符级行内高亮、按方向渐进展开上下文、标题行内对比、层级徽章、顺序调整汇总及统一的新增/删除章节卡片；EPUB 差异弹窗与工作台的「目录 / 文件」双视图保持一致，并内置「正文 / 源码」切换。
- Web TXT 与 EPUB 编辑器的输入撤销合并改为按位置连续合并：同一位置的连续增删不受停顿时间限制，光标移位、换行、大段粘贴或删除以及结构调整会自动切分新一步。

#### 移除

- 移除了服务端接口、数据库结构与 Web 阅读档案中的「阅读轮次」、轮次切换操作及按轮次统计的指标。
- 移除了阅读进度接口与阅读器状态中独立的测速采样窗口。

#### 修复

- 修复 Web 阅读器滚动模式下区分正文背景与环境底色时，页眉和页脚槽位胶囊底色未按位置匹配下方实际区域的问题。
- 修复阅读器右键菜单项悬停高亮使用硬编码浅灰背景的问题，现跟随当前阅读主题配色。
- 修复 Web TXT 编辑器切换目录规则加载预览时，弹窗尺寸变化导致底部按钮跳动的问题。
- Web EPUB 编辑器保存后保留当前章节，可在原位继续编辑。
- 修复 Web EPUB 编辑器在可视化模式编辑时将原文紧凑自闭合标签（如 `<img/>`、`<br/>`）改写为带空格形式，避免 XHTML 源码出现多余空白差异。

#### 升级说明

- 服务端启动时自动执行 `0074` 迁移，用 `reading_completions` 替换 `reading_rounds` 和 `reading_round_stats`。原有已读完轮次及已读完书籍状态会自动迁移为读完记录，已有阅读会话完整保留。

### [0.8.15] - 2026-12-06

#### 亮点

- Web 阅读器可显示本章剩余阅读时间，EPUB 按各章正文估算。
- Web 阅读档案可开关同期对比，并为本机 EPUB 补算缺失的字数。

#### 新增

- Web 阅读器的页眉和页脚各位置均可添加「章余时」。页眉和页脚都未显示这项时，仍可在顶栏查看预计剩余时间。
- Web 阅读档案的「阅读数据设置」新增「显示同期对比」开关，可控制总览卡片是否显示较上一周期的变化。默认开启，选择保存在当前浏览器。

#### 优化

- Web 阅读档案根据本机 EPUB 的字数估算已读字数。已入库书籍的文件可用时，也可补算缺失的字数。
- Web 阅读器和书籍菜单按书查询离线缓存状态，减少应用启动时的读取。重启浏览器后恢复个人藏书的阅读标签页时，会复用启动时已加载的阅读位置和章节。
- 从 Web 阅读器返回书架时，复用近期加载过的本机书籍封面，减少占位图闪烁。
- Web 阅读器打开后即准备内置字体预览，直接进入阅读设置的「字体」标签页时更流畅。

#### 修复

- Web 阅读器根据 EPUB 目录定位各章正文，再计算章字数和剩余时间。多个章节共用一个内容文件、单章跨多个文件，以及已入库书籍均适用。
- 手动计时模式下，Web 阅读器仅在计时运行时采集阅读速度，并过滤异常缓慢的样本，避免标签页闲置拉长本章剩余时间的估算。
- 重新打开加载较快的书籍时，Web 阅读器会给本机和服务端字体留出更多加载时间，减少首屏默认字体闪现。

### [0.8.14] - 2026-12-05

#### 亮点

- 扩展 Web 阅读器对多看精排 EPUB 的支持，涵盖全屏封面、贴边章节头图、横滑画廊及条漫自动滚动等排版特性。
- 优化 EPUB 页面背景与暗色阅读主题，翻页时背景随正文同步移动，夜间模式下浅色纸纹与彩色标题依然清晰易读。
- 消除设置与阅读器中的字体列表闪烁，并修复「寒蝉锦书宋」的离线下载问题。

#### 新增

- 扩展 Web 阅读器对多看（Duokan）精排 EPUB 的兼容能力：支持全屏封面长屏 `~slim` 自动换图、`duokan-page-fitwindow` 插图居中、`.duokan-image-gallery` 横向滑动画廊、`.duokan-image-single` 主副标题带入图片查看器、`META-INF/duokan-extension.xml` 条漫（`vertical-comic`）自动滚动模式，以及 `DK-*` 内置字体名的跨平台回退映射。

#### 优化

- Web 分页阅读 EPUB 时，书籍背景随正文一起翻动，双页模式下左右页各自保留自己的背景。
- 暗色阅读主题下为原书页面背景图统一叠加半透明主题底色遮罩（兼容分页与滚动模式），并在 EPUB 样式转换阶段提亮深色文字颜色、清除刺眼的浅色 `text-shadow`，保证夜间模式下纸纹背景与彩色标题的可读性。
- 延迟加载的 EPUB 图片改为立即并行发起网络拉取（仍等首帧绘制后写回 DOM），并在图片加载完成前隐藏原生 `alt` 占位文字，避免关闭纯净阅读等场景下短暂显示 `logo` 等字样。
- 设置页字体管理与主题字体库改为按字体 ID 增量更新设备字体样式，下载、导入或删除单个字体时不再卸载并重刷其他字体条目；未重命名的内置字体继续直接使用内置预览子集，减少不必要的加载与闪烁。
- 已下载的内置字体在字体回退链中保留内置预览子集，阅读器也会在空闲时预热全部已启用的内置预览子集和本机导入字体，在阅读设置浮层展开「更多字体」时不再闪烁。

#### 修复

- 修复多看 `duokan-bleed` 章节头图因布局变量不匹配及原书 `margin` 守卫而无法贴边的问题；滚动模式下会同步抵消阅读器内边距并适配桌面居中窄版心齐平，同时限制页中元素的顶部负边距不顶穿正文。
- 修复 `duokan-page-fullscreen` 全屏封面被拉伸变形或因祖先定位上下文塌陷空白的问题，改为等比 `contain` + 黑底展示、支持 SVG 全屏封面使用长屏 `~slim` 图片，并在切回滚动模式时完整还原；旧式表格布局中的单图封面也会独占一页，并在封面图片就绪后再展示。
- 修复滚动模式下带装饰纸纹背景的短正文章节在宽屏桌面端被竖图比例拉出大段空白的问题：仅当页面完全无 DOM 文字（纯图页）时按原图等比撑高，带文字的短章节则限制在正文或一屏视口高度内。
- 修复以图片开头的分卷标题（`<h1><img/>...</h1>`）被误标为文本章节标题、导致卷头图无法贴顶的问题。
- 修复 Web 阅读器页脚章节字数统计在 EPUB spine 索引与目录条目存在偏移（如包含封面或扉页）时显示错位章节字数的问题。
- 将多看弹出注释及隐藏正文容器（如 `.duokan-footnote-content`、EPUB3 注释 `aside` 与内联隐藏节点）排除出 Web 阅读器全文搜索、章节字数统计与 TTS 朗读。
- 移动浏览器在滚动阅读中关闭页眉时，正文会避开屏幕顶部安全区。
- 将内置字体「寒蝉锦书宋」（`chill-jinshu-song-gb`）的离线下载地址替换为可通过浏览器字体解码校验的 `ChillJinshuSongPro_Regular.otf`（约 27 MB），解决此前下载完成后仍提示下载失败的问题。
- 在书籍加载的同时并行等待本机或已下载离线字体的 `blob:` URL 就绪后再展示阅读器首屏，避免退出重进书籍时正文短暂闪现系统默认字体。

### [0.8.13] - 2026-12-04

#### 亮点

- 断网后也能在新标签页重新打开书坞，继续阅读已保存在本机的书籍。
- 11 款内置中文字体均可用自身字形预览，喜欢的字体可下载到本机离线使用。

#### 新增

- 联网打开过书坞后，Web 端可以离线重新打开书架、阅读档案、设置和本机书籍。适用于通过 HTTPS 或 localhost 访问的正式部署。
- 内置字体可以直接在线使用，也可以下载到本机离线使用。下载途中可取消，下载完成后可在设置中移除离线副本。
- 下载弹窗会在可用时显示已传输大小和百分比，准备导出时显示等待时间，多本书打包为 ZIP 时显示打包进度。下载可直接在弹窗中取消。

#### 优化

- 默认私人书架和阅读器打开时需要的请求更少。通知、统计和书库同步在首屏之后加载。阅读器优先加载当前章节，已经取过的章节会直接复用。
- 阅读档案中的单书笔记和书评分页加载，标签页显示整本书的总数。档案总览一次加载当前和上一周期的统计。
- 未修改的 TXT 书籍再次导出为 EPUB 时，会复用已经生成的文件。
- Web 阅读器默认使用 24px 字号、1.8 倍行高、0.5 字距和 40px 页面上下留白，页眉左侧默认留空。书架首页的阅读统计默认关闭。已保存的阅读设置会保留。
- 即使实例关闭了访客访问，已登录用户在断网或实例不可达时仍可打开本机书架、阅读档案、设置和本机书籍；未登录访客在关闭访客访问时仍会跳转到登录页，服务端内容继续按实例的访问权限开放。

#### 移除

- 字体选择器和分享卡移除了 Literata、英文衬线和英文无衬线选项。此前使用这些字体的内容会改用系统无衬线字体。

#### 修复

- 阅读器的段间距设为低于 1em 时，段落之间的空白现在会相应缩小。

### [0.8.12] - 2026-12-03

#### 优化

- 长时间阅读后返回书库或阅读档案时，Web 可以先显示缓存内容，再在后台刷新。阅读器的「数据」侧栏在加载新数据时会继续显示上一份阅读统计。
- 书籍详情页完整显示封面图片，去掉了裁切和外框。
- 书库增量同步补充了系列和封面信息，以及私人书库的阅读进度和共享书库的收藏状态。

#### 修复

- 墨水屏阅读器在加载前应用已保存的深色主题，避免启动时白闪。底部按钮按下时也改用更柔和的灰色反馈。
- 触屏连续滚动阅读 EPUB 时，到达已加载内容的顶部后继续向上一章滑动，即使页面在顶部回弹，也能加载上一章。
- 重试上传设备上的目录规则或文本替换规则时，服务端不会创建重复规则。

### [0.8.11] - 2026-12-01

#### 新增

- 个人元数据来源可声明 API 密钥、站点地址等参数。在设置中可填写参数并查看哪些必填项尚未配置。密钥加密保存，保存后隐藏原值。
- 已连接的客户端可使用 `ext:books` 权限，通过 `GET /api/v1/ext/books/changes` 增量刷新指定书库。游标失效时可重新获取完整书库目录。

#### 优化

- Web 阅读器的 EPUB 注释浮层随内容调整高度，跟随阅读主题，在触屏上以底部面板显示。可复制注释文字，有链接时也可跳到书内对应位置。
- 章节的自动高亮达到渲染上限时，Web 阅读器会提示剩余高亮已跳过。
- 服务端书库中的 EPUB 和 TXT 由服务端统计文本替换命中次数，浏览器无需下载全书即可显示结果。
- Web 阅读器补录时长提供 15 分钟、30 分钟、1 小时和 2 小时四个快捷选项。

#### 修复

- Web 阅读器可正常打开更多 EPUB 注释，包括 `[11]` 和 `(1)` 混用的编号，以及把注释文字存放在图片描述里的多看电子书。纯净阅读中也能点击仅用图片显示的注释入口。
- 点击 EPUB 书内链接跳转后，可返回跳转前的阅读位置。点击注释里的回链会关闭浮层，留在原文。
- 覆盖 EPUB 字体时保留正文、标题和注释之间的字号比例。
- 阅读进度与其他设备的较新记录冲突时，Web 阅读器保留当前页面，下次打开书籍时从最新确认的位置续读。
- 客户端调用设置接口时可附带上次读取的值，避免保存时覆盖其他设备更新的阅读设置或个人主题。
- 离线想法重试同步时会复用原记录及已确认上传的图片。上传期间的编辑会单独同步。
- 开启新一轮阅读后才同步的自动计时时长，会计入实际发生时的阅读轮次。
- 保存私人书籍详情时，会保留书籍原有的额外元数据字段。
- 书籍详情中的出版日期如果是完整的 ISO 时间戳，只显示日期部分。
- 「阅读」书源的书籍详情中，简介逐行统一缩进。

#### 升级说明

- 服务端启动时自动执行 `0072` 和 `0073` 迁移，增加想法同步回执及个人元数据来源参数支持，保留已有想法和已安装的来源。
- 替换个人元数据来源的安装包会清空该来源已保存的配置，请在安装后重新填写必填项。

### [0.8.10] - 待发布

#### 亮点

- 在服务端 TXT 工作台新增、删除或移动章节时，未改动章节的阅读位置、笔记、书签、高亮和已读范围会随章节迁移。即使章节标题和正文完全相同，或在同一次编辑中连续保存，各章的数据也能正确对应。

#### 优化

- 精简工作台保存、编辑后阅读数据无法匹配、主题与卡片保存和发布的提示。主题图片缺失或本地图片存储已满时的提示也更简洁。
- 通知弹层布局更紧凑。弹层打开时铃铛高亮，未读圆点显示在头像旁，时间紧跟在通知文字后面。
- 点击整行即可展开更多书籍元数据。添加标签按钮置于已有标签之前，滚动标签搜索结果时搜索框保持可见。
- 通知弹层和下载链接弹窗在加载时显示与实际内容布局一致的占位。

#### 修复

- TXT 和 EPUB 工作台保存成功后先清理本地草稿再刷新，避免误报草稿冲突。重新打开编辑过的服务端书籍时，会加载更新后的目录和阅读位置。
- 加载时即使布局变化，阅读器也会保持目标章节。保存位置落在不可见的章内空白时，从该章开头打开。
- 底部提示会避开重叠的控件。桌面端上传弹窗位于右下角上方且没有重叠时，提示仍留在右下角。
- Legado 对 TXT 正文应用替换规则时保留段落换行，按行匹配的正则会遵守段落边界。
- 筛选下拉菜单时，只要按钮同一侧仍有足够空间，菜单就会留在原来的一侧。

#### 升级说明

- 数据库升级会重建书签和高亮的索引，保留已有记录。后续内容版本复用同一定位时，编辑可以正常保存。

### [0.8.9] - 2026-11-24

#### 亮点

- 分享 EPUB 或 TXT 下载链接，收件人无需登录即可下载。
- 通过外部 API 更新书库中的书籍信息，查看个人阅读档案。

#### 新增

- 在书籍详情或右键菜单中，为你有权管理的服务端书籍创建下载链接。链接可设为限时或永久，支持复制、重新生成和撤销。下载保留书籍格式，正文以应用阅读器替换规则前的内容为准。
- 外部 API 可通过 `ext:download-link` 获取、创建或撤销下载链接。已有有效链接时，获取或创建操作会返回该链接及其当前到期时间。
- 外部客户端可通过 `ext:update-book` 编辑指定书库内书籍的标题、作者、简介、分类和标签，也可调整私有库书籍所在的书架。
- 外部客户端可通过 `ext:reading-archives` 按日期查看当前账号的阅读统计与档案书单，也可查看单书的阅读数据、笔记和书评。

#### 优化

- 外部 API 的书籍列表支持按作者、分类、标签和私有书架筛选，并可跨书库排序。
- 保存或发布阅读主题与卡片后会显示完成通知。导入 AI 快捷指令后会显示导入、失败和跳过等数量。批量删除快捷指令、词典或实例主题项目中断时，会显示已删除数量，并可重试剩余项目。
- 新建访问令牌排在列表末尾。权限摘要与权限选项采用相同顺序，悬停可查看完整摘要。

#### 修复

- 墨水屏阅读器会在正文、章节标题和目录中应用文本替换，遵循单书规则的启停设置，并在指定位置应用定点替换。
- 打开失效的阅读链接时，页面提供「返回书库」入口，标签页显示「未找到书籍」。书籍打开后若目录加载失败，可在目录面板内重试。
- 账号设置和快捷键遇到临时同步失败时会静默重试，重新联网后立即补传。服务器拒绝更改时会提示，并保留待同步的改动。
- AI 回答保存到本地会话历史失败时会提示。后台任务状态或结果同步失败时，可在 AI 面板内重试。
- 修复实例主题或卡片转为个人项目时流程提前退出的问题。删除实例项目后会确认操作结果。
- 修复外部 API 无法查询前 100 条结果以外的版本详情的问题，并支持指定书库查询。移入回收站时按指定的私有库处理，共享库目标会被拒绝。

### [0.8.8] - 2026-11-23

#### 亮点

- 直接编辑 EPUB 的 XHTML 源码，在分栏中实时查看修改效果。
- 预览 TXT 分章结果时，可以直接新建或编辑目录规则。

#### 新增

- EPUB 工作台为可编辑的 XHTML 正文提供「预览」「源码」「分栏」三种模式。源码编辑支持 XML 语法高亮和保存前校验。输入有语法错误时，分栏继续显示最近一次有效的预览。
- EPUB 工作台的「文件」页按文件夹展示书籍包内容，可打开正文编辑，也能预览受支持的图片、样式表和包描述文件。

#### 优化

- 在书籍详情或工作台的分章预览中，可以新建或编辑可复用的 TXT 目录规则，保存后查看更新的章节列表。两个入口都支持编辑本书专属规则。
- TXT 与 EPUB 的「放弃草稿」移到差异弹窗，方便先检查修改再决定是否放弃。
- 更新 Bookdock 标志和浏览器标签页图标，适配浅色与深色主题。
- 统一书库、设置和阅读器的表单控件。阅读器页眉、页脚的下拉选项跟随阅读主题，支持键盘选择。「连续滚动」和「简繁转换」各占一行。

#### 移除

- EPUB 工作台的「文件」页取消拖拽调整正文阅读顺序。「目录」页仍可重新排列目录项。

#### 修复

- 修复阅读器在滚动与翻页模式间切换时自动高亮消失或错位的问题。
- 修复 EPUB 预览内容裁切和 TXT 编辑区底部遮挡，并解决 EPUB 预览对内嵌数据链接和 CSS 回退引用误报资源缺失的问题。
- 修复使用 CRLF 换行的 EPUB 文件在源码改回原文后仍显示有修改的问题。

### [0.8.7] - 2026-11-22

#### 亮点

- 用可复用的配色、壁纸、CSS 卡片和自动高亮规则组合阅读主题，并在当前书中试用草稿。
- 分别选择日间和夜间主题，为单本书设置外观，也可连同图片一起分享主题。

#### 新增

- 阅读器与设置页共用主题库和编辑器。滚动阅读可以分别设置书页和页外底色，也可添加壁纸。自定义 CSS 可调整 TXT 和可重排 EPUB 的正文样式，并引用图片和阅读字体。
- 自动高亮支持按文本或正则表达式匹配，为整个匹配或单个捕获组设置颜色和线条。编辑器可用样文预览。
- 整套主题和独立卡片可连同图片打包成 ZIP 导入和导出。登录后可跨设备使用主题库及其图片。实例所有者可将主题及卡片共享给成员和访客。
- 设置页支持导出已上传字体、本机字体和词典源文件。编辑模式可批量删除有权限管理的字体和词典。
- 设置页支持导入、导出和批量删除 AI 快捷指令。

#### 优化

- 单书设置可分别覆盖字体、布局、显示和主题。关闭某组就恢复该组的继承设置。切换阅读预设时保留当前主题。
- 桌面阅读侧栏分别记住固定和悬浮宽度，两种模式切换时会保留当前查看的笔记或 AI 消息。
- AI 会话历史更便于浏览，消息操作预留固定空间，悬停或聚焦时气泡位置保持稳定。浅色和暖色主题下的阅读器菜单更清晰。
- 有通知记录时才显示侧栏铃铛。批量操作会提示受影响的书籍数量，英文界面的单本书移入回收站、恢复及彻底删除提示会带上书名。
- 移除 AI 快捷指令与助手模式、个人元数据源、书籍标签和作者、本机 AI 会话与批量选择、书库隐藏与排序的条数上限。目录与文字替换规则包按文件大小限制处理。
- 划词翻译和服务端朗读的文本上限提高到 2 万字符，词典支持查询 500 字符、单次导入 64 个文件。书评、想法、个人简介、书籍元数据和附件也放宽了容量。本机 TXT 导入最多支持 3 万章，微信读书导入最多可抓取 400 页书评。
- AI 对话支持引用最多 32 个章节，提问可输入 5 万字符，工具也能返回更多内容。快捷指令可保存 2 万字符，默认 `AI_RPM` 提高到 20。

#### 修复

- 目录等自动滚动结束后才显示定位按钮，避免打开书籍或切换章节时按钮闪现。保存或预览目录规则前，也会拦截目录引擎不支持的正则写法。
- 连续切换字体等设置时，较早的服务端响应不会覆盖随后做出的修改。
- 全书搜索会跳过无法读取或超时的章节，累计扫描超时约 30 秒时保留已有结果。普通文本搜索会显示通用超时提示。服务端每位用户可同时运行一次搜索，整个实例最多四次。
- EPUB 导航文件无法读取或过大时，仍可打开书籍，并按正文顺序生成目录。
- AI 连接表单将 Base URL 标为选填，账号表单显示正确的用户名和密码长度限制。浏览器扩展会在单次拖入超过 2,000 个文件时给出提示。

#### 升级说明

- 原有自定义主题保留 ID，并纳入新的主题库。可在阅读器中设置日间和夜间主题，阅读预设中的旧主题选项停止生效。
- 原有的单书字号、排版和纯净阅读设置会迁移到对应分组，并继续生效。

### [0.8.6] - 2026-11-17

#### 亮点

- 搜索结果按章节分组，分组头可折叠且吸顶，一键即可全部折叠或展开，长结果列表能按章扫读。
- 目录按书记住你折叠的卷，下次打开时恢复；进入阅读器时顶栏与侧栏不再播放动画或重排。

#### 新增

- 搜索结果按章节分组，分组头可折叠并在滚动时吸顶；工具栏支持一键全部折叠或展开，用上一条/下一条在结果间跳转时会自动展开所在章节并滚动到该条。
- 目录会按书记住你手动折叠的卷，下次打开时恢复，不再回到默认折叠；某本书首次打开时只展开当前阅读章节所在的卷。

#### 优化

- 桌面阅读器顶栏在章节名和书名加载期间显示脉冲骨架占位条，不再先闪出裸标题文字再被正文替换。
- 阅读器底部进度条在显示时接管指针事件，点击标签或空白处不再穿透触发下层阅读区域。
- 悬浮阅读侧栏的调整尺寸手柄、阴影与浮层都收在自身边界内；侧栏只在指针停留后才出现，扫过左边缘时不再闪出工具栏图标。
- 悬浮菜单改用纯色卡片替代半透明背景模糊，消除高对比度书页下的透光干扰；书库选择栏的阅读状态下拉同样改为纯色。
- 侧栏笔记、统计与 AI 对话的加载骨架屏限制溢出，窄栏或调整尺寸时加载过程不再抖动布局。
- 书库分类选择弹窗在“未分类”选项前补充分类图标，与其他条目保持一致。
- 同步更新轻量级墨水屏阅读器的构建产物，包含最新的静态资源缓存、图片变体处理与页面导航生命周期修复。

#### 修复

- 修复刷新页面后目录“全部展开”状态丢失的问题。本地存储现在会保留空的折叠列表，不再错误回退到默认折叠规则。
- 修复进入阅读器时工具图标先消失再出现的问题。`/auth/me` 的后台刷新不再卸载路由外壳，外壳也不会在会话确定前先以访客身份渲染一帧。
- 修复阅读器顶栏首帧从屏幕外滑入、悬浮侧栏宽度从 0 展开的多余入场动画。
- 修复阅读时长出现、或访客态缺少 TTS 与书签按钮时顶栏图标组横向位移的问题。两者现在都占固定槽位，超长时长改为截断而不是撑宽槽位。
- 修复输入搜索词后、防抖搜索尚未开始时先闪一次“未找到匹配”的问题。

### [0.8.5] - 2026-11-16

#### 亮点

- 分类与标签直接随书籍保存，本机和服务器书籍共用候选列表，并支持拖拽整理。
- 刮削支持更多书籍信息，元数据、分类、标签和封面一次保存、一次撤销。
- 桌面阅读器悬浮侧栏支持调整尺寸，并记住展开或折叠状态。

#### 新增

- 刮削结果新增系列、系列序号、分类和标签，应用后填入编辑草稿，确认保存后生效。
- 收藏的共享书库书籍支持自定义个人简介，仅作用于当前收藏卡片，不影响共享版本，并可恢复为共享简介。
- 书架、分类与标签管理支持拖拽排序、多列自适应布局和悬浮拖拽预览。子分类可直接拖至其他一级分类下，也可通过专用拖放区域或条目菜单升为一级分类。
- 书库外观显示菜单新增网格封面比例设置，支持 2:3 与 3:4 切换，统一卡片容器与骨架屏占位，并支持跨设备同步。

#### 优化

- 分类和标签改为直接保存在书籍上，列表由书籍归属生成，不能再单独创建空分类或空标签；书架仍可独立创建并保持为空。
- 统一个人书库中的本机和服务器书籍共用两端的分类、标签候选列表，所选归属保存到对应书籍所在位置；共享书库继续使用自己的分类和标签。
- 重命名或清除分类、标签会更新关联书籍，包括隐藏和回收站中的书籍；清除分类时也会清除其子分类。批量操作遵循当前来源筛选，两端未全部成功时提示部分完成。
- 从书架、分类或标签管理页进入书库筛选时，侧栏自动切换至对应页签、展开所选子分类的父级，并将当前筛选项滚动至可视区域。
- 桌面阅读器未固定的侧栏改为悬浮卡片，宽度可在 200–640 px 间调节，高度从 320 px 起至视口上限。支持从边缘或右下角拖拽调整、双击手柄重置，并在重新进入阅读器时恢复展开或折叠状态。
- 刮削弹窗采用双栏布局：左侧紧凑展示候选结果，右侧预览大封面、出版信息、分类、标签与完整简介。
- 书籍详情和共享书库编辑改为一次请求保存元数据、分类、标签与封面，避免部分修改已生效、其余未保存的情况。一次保存对应一次完整撤销，即使原通知已过期，撤销结果仍会提示。
- 书籍详情、共享书库与刮削弹窗中的标签超过 5 个时，仅行内显示前 4 个，其余收进 `+N` 浮层。标签编辑区限制高度并支持滚动，避免长列表撑大表单。
- 阅读器文本替换列表采用适配浅色、深色和羊皮纸主题的卡片样式，精简语法标签、弱化零匹配计数，并统一编辑操作分组。
- Legado 发现页围绕当前所选书库展示入口，书库选择器独占一行。所有书库支持按作者和文件大小排序，个人书库另支持按最近阅读和阅读进度排序；搜索与发现结果缺少简介时回退到书籍元数据简介，预览最多 80 个字符。
- 更新 Claude、Gemini、DeepSeek、智谱 GLM、Kimi、MiniMax 和 MiMo 的默认模型，保留通义千问的系列别名，修正 MiMo 备用 API 地址，并将 Moonshot 供应商名称简化为“Kimi”。
- 阅读记录面板通过一次请求加载总览、统计与最近记录，保持数据快照一致；书籍归属检查复用详情缓存，减少重复请求。
- 用户名、个人简介和时区统一通过 `PATCH /api/v1/auth/me` 更新，替代原有的独立字段更新接口。
- 关闭回收站时保留已删除书籍，重新启用后可继续恢复或清理，确认弹窗同步说明该行为。

#### 修复

- 修复访问全书末尾后返回前序章节时，目录未自动定位的问题，包括通过阅读历史跳转的情况。
- 修复通过阅读历史切章时，底栏与相关操作控件过早收起的问题。
- 修复 TXT 下载为 EPUB 时目录层级被压平的问题。服务器和本机导出均保留已保存的目录层级、当前书籍信息与封面，并应用所选文本替换；封面无法读取或格式不受支持时提示并停止导出。
- 修复起点移动端页面及内嵌数据变化后，详情刮削无法提取分类、标签与多段简介的问题。
- 修复拒绝外链的图床导致刮削封面加载失败的问题，依次尝试小尺寸缩略图与缓存一天的服务端代理；封面仍失败时单独提示，不丢弃其他信息。
- 修复自定义刮削源固定按 UTF-8 解码导致乱码的问题，改为读取响应头或文档头部声明的编码，未知编码回退 UTF-8。
- 修复自定义刮削源的协议相对及 HTTP 封面地址被丢弃或解析到本站域名的问题，候选与详情结果均统一规范为 HTTPS 地址。
- 修复打开弹窗后通知被顶起的问题，通知保持在视口角落显示。

#### 升级说明

- 升级时自动转换服务器和本机书库已有的分类、标签归属及其隐藏、置顶和排序偏好；遇到无法安全迁移的数据时停止转换，不会直接丢弃。
- 此前保存在内容修订中的历史阅读显示偏好，会自动迁移至用户级阅读设置。

### [0.8.4] - 2026-11-15

#### 亮点

- 字体可直接导入当前浏览器，支持离线阅读、本地化名称和统一管理。
- 阅读资源可向实例内所有账号开放，每个账号独立管理启用状态和顺序。
- AI 设置拆分为供应商连接与模型，支持发现、测试模型，并分别记住对话和翻译的选择。

#### 新增

- 新增「本机字体」，与系统、内置、服务器字体统一管理。支持导入 TTF、OTF、WOFF、WOFF2 文件，单个最大 100 MB，仅保存在当前浏览器中，不上传服务器。本机书籍与服务器书籍均可使用，未登录或离线时也可用，退出登录和切换账号不影响。支持改名、启停、拖拽排序和删除，不同来源的字体可自由混排。
- 字体页的「+」菜单提供「添加到服务器」和「添加到本机」入口。游客及关闭成员资源上传的实例仍可导入本机字体；服务器字体列表加载失败时显示内联提示，不影响本机字体使用。
- 实例所有者可将目录规则、全局文本替换、朗读服务和 AI 快捷指令开放给所有账号。每个账号独立保存启用状态和顺序，新开放的资源对其他账号默认关闭；共享定义仅由发布者编辑，快捷指令还可复制后自行修改。
- 朗读服务支持排序和停用，无需删除配置与密钥。阅读器的引擎列表按个人顺序显示，并隐藏已停用的服务；新服务追加到末尾，改名或编辑不再改变位置。
- 文本替换支持在编辑模式中拖拽排序。自己的全局规则与共享规则可混排，个人顺序同时用于设置列表和阅读时的规则执行。

#### 优化

- AI 设置拆分为供应商连接与模型，可在同一个连接弹窗中管理凭证、发现模型、选择可用模型并测试已保存的模型。实例所有者可共享连接，其他账号独立管理模型使用偏好。
- 对话和翻译分别记住最近使用的模型，选择器仅列出已启用的模型。所选模型失效时，请求会依次尝试该场景最近使用的可用模型、首个可用的对话模型；停用的模型仍可在设置中管理。
- 字体显示名称优先匹配当前界面语言，再回退到其他可用名称和文件名，手动改名始终优先。本机字体与新上传的服务器字体会提取本地化名称，包括 WOFF 文件；已有服务器字体保留原有家族名。
- 本机导入与服务器上传的字体单文件默认上限从 20 MB 提升到 100 MB（`FONT_UPLOAD_MAX_BYTES`）。
- 关闭成员「上传阅读资源」权限后，普通成员仍可使用已下载的内置字体，但不再显示未下载条目，也不能触发新的上游下载；实例所有者保留完整目录和下载入口。
- 统一朗读、字体、词典、目录规则和快捷指令的编辑模式：启用开关常驻，编辑、删除和拖拽排序收在编辑模式中。规则列表的选择栏统一间距与数量显示，设置分区标题增加条目计数。
- 内置目录规则和 AI 快捷指令保持每个账号独立一份，不允许共享，避免在其他账号的列表中产生重复预设。
- 精简通用、书库、阅读、访问控制和集成设置的名称与说明，区分服务器磁盘、缓存和本机存储，明确回收站保留期限及永久删除行为。侧栏排序说明改为信息气泡，开源阅读导入指引保留免登录链接和访问令牌的关键提醒。
- 阅读概览加载后，提前获取阅读器数据侧页的统计和首屏记录，减少首次打开时的等待，同时保留数据版本一致性检查。
- 补齐界面翻译，包括书评编辑器，并清理不再使用的翻译键。

#### 移除

- AI 配置档及 `/api/v1/ai/profiles` 接口改由连接与模型取代。对话、重试记录和翻译选择改为引用模型 ID；旧配置档字段和账号默认模型设置改由对话、翻译各自最近使用的模型取代。

#### 修复

- 修复调整替换规则顺序时影响设置列表中不可见规则的问题。重排全局规则会保留本书规则的执行位置，使服务器书籍与本机书籍的结果保持一致。
- 修复字体和词典列表的视觉过渡干扰拖拽定位的问题，将悬停效果与排序动画分开处理。
- 确认弹窗提交期间默认保留操作按钮原文案，同时显示等待状态并锁定操作；指定进度文案时继续使用该文案。

#### 升级说明

- 启动时自动将已有 AI 配置档、模型选择、翻译偏好和快捷指令迁移到新结构；阅读资源的启用状态和顺序按账号独立保存。

### [0.8.3] - 2026-11-14

#### 亮点

- 共享书库各版本独立管理元数据，详情与编辑体验和私库保持一致。
- 编辑工作台打开更快，保存、草稿清理及正文修改后的笔记定位更可靠。
- 阅读器选区工具与菜单跟随更稳定，界面统一适配阅读主题，内置字体改由自己的实例提供。

#### 新增

- 「设置 → 管理 → 成员权限」新增「上传阅读资源」开关，独立控制普通成员上传字体和导入词典的权限。默认开启，实例所有者不受限制；关闭后仍可管理已有资源，系统字体与内置字体的使用不受影响。

#### 优化

- 共享书库的各版本独立保存书名、作者、简介、封面及出版信息。书城卡片跟随默认版本，刮削与编辑作用于当前版本；出版商、ISBN 等字段以文件元数据及该版本的自定义值为准，不再继承作品级信息或其他版本的封面。
- 统一私库与共享书库的书籍编辑体验，元数据表单、封面操作、分类与标签选择器及保存操作保持一致，并支持推荐分类。共享书库按版本编辑，取消独立的「作品信息」表单，按钮与弹窗标题统一为「编辑」和「编辑书籍」。
- 版本切换移至详情与编辑弹窗的标题栏，标明当前版本和默认版本，版本较多时可在菜单内滚动；单版本作品不再显示多余的版本页签。
- 统一私库与共享书库详情中的评分、简介、操作与书籍信息展示。共享书库详情显示当前账号在所选版本上的阅读进度，打开过的版本可直接「继续阅读」。
- 长简介改为四行预览并支持就地展开，仅在内容被截断时显示展开与收起操作，拖选文字不会误触展开。详情操作保持在同一行，窄屏时将次要操作收进「更多」，编辑、下载与删除始终可见；显隐操作按书籍、作品或单个版本使用更清晰的文案。
- 发布私库书籍时，分类与标签改用支持就地创建的两级分类树和可搜索的标签选择器。私库与共享书库详情均可右键分类标签直接修改，左键仍用于筛选；这两处分类选择沿用书库现有分类体系，不提供推荐分类。
- 精简书籍编辑布局：简介输入框默认更高且仍可调整高度，移除冗余标题，标识符与「主题」并排并保留点击复制。「恢复文件值」仅在源文件确实包含该字段、且草稿与其不同时显示；由文件名推断的 TXT 书名与作者不作为可恢复的来源值。
- 书籍详情与封面编辑器原样展示封面图片，不再叠加书脊阴影；书架卡片保留书脊效果，自动生成的占位封面在各处保持原有设计。
- 编辑工作台在正文加载期间先显示头部与章节列表，点击「内容编辑」即开始加载，并按修订复用已解析的 EPUB。按修订读取的 TXT 正文在浏览器私有缓存中保留五分钟，减少刷新、返回或新标签页打开时的重复下载，缓存按会话隔离。
- 阅读器侧栏、设置浮层、弹窗、悬浮菜单与想法浮层统一跟随阅读主题明暗，不再受应用主题干扰。文本替换表单与规则列表，以及从选区工具栏打开的替换弹窗，均使用阅读器配色。
- 文本替换表单将「正则表达式」开关移至「匹配内容」旁，大小写提示改为输入框占位文案，切换时不再改变弹窗高度。笔记按章节分组加载时持续显示适配阅读主题的骨架屏；目录骨架屏支持屏幕阅读器加载提示，并尊重减弱动画偏好。
- 内置阅读字体（霞鹜文楷、思源宋体、思源黑体、Literata）改由自己的实例加载并缓存在服务器，阅读器不再直接请求 jsDelivr。未登录的设备书籍读者同样可用；首次加载、服务器尚未完成下载时，仍可能短暂显示回退字体。
- 详情与编辑弹窗的菜单根据内容自适应宽度，并限制在视口内；浮动菜单滚动跟随时减少渲染开销，同时保留入场动画。

#### 移除

- 移除每用户 20 部词典的数量上限；导入仍受阅读资源上传权限及单次文件数量、大小和格式校验约束。
- 移除共享书库编辑中的元数据继承与重置操作，恢复文件值改在编辑草稿中完成；右键单字段编辑保留，直接修改版本自身的信息。
- 移除已无调用方的共享书库版本元数据重置接口（`POST /:id/books/:bookId/versions/:versionLinkId/reset-metadata`）。

#### 修复

- 修复编辑工作台保存后停留在正文读取错误页、重新进入阅读器仍显示旧目录的问题。保存或放弃草稿后会可靠清理本地草稿，重新检查编辑权限也不再误报其他标签页正在编辑。
- 修复部分修改引文后笔记、划线与书签丢失跳转位置的问题。服务器书籍与设备书籍均会保留可确认对应关系的原文片段，并在后续保存时重新核验。
- 修复共享书库版本编辑或刮削后书城仍显示旧书名、移除封面后旧作品封面重新出现的问题。移除封面仅作用于当前版本，且仅在该版本有独立封面时提供，不再受保存请求顺序影响；书源版本列表也不再借用默认版本封面。
- 修复单版本共享作品的唯一版本已下架时，「显示作品」仍无法将其显示的问题；现在会按需重新发布该版本并清除作品隐藏状态。
- 修复跨段选区滚动时工具气泡跟随不连贯、反复跳位的问题。操作条与样式条在阅读区边缘保持成组显示，选区离开视野时隐藏、返回后恢复；笔记、翻译与词典浮层按选区当前位置打开。
- 修复鼠标从阅读进度条移向伴随控件、或经过底栏空白处时底栏意外收起的问题；悬停选区工具也不再意外唤出阅读器顶栏与底栏。
- 修复分类与标签选择器被弹窗滚动区或底栏截断的问题；选择器随对应字段滚动，下方空间不足时向上展开。
- 修复通用下拉菜单与翻译渠道选择器在滚动中偏离触发位置的问题。菜单按实际尺寸重新定位，触发元素消失或完全移出可见区域时关闭，菜单内部滚动则保持展开；触屏在菜单外按下即可关闭。
- 修复元数据与简介输入框在没有「恢复文件值」操作时仍预留右侧空白的问题，单字段编辑弹窗同步修复。
- 修复关闭书籍搜索后正文仍残留匹配高亮的问题；重新打开搜索时直接恢复缓存高亮，无需再次搜索。
- 修复书库与统计页面的封面加载期间短暂闪现书名替代文本的问题，同时保留屏幕阅读器描述与占位封面。
- 修复内置字体加载失败后下载按钮无限转圈的问题；加载超过十秒恢复为可重试状态，超时后迟到的结果也不会被误判为成功。

#### 升级说明

- 启动时会将已有共享作品的元数据回填至版本，并按默认版本刷新作品摘要。旧的作品级出版信息覆盖值将被移除，出版字段改由文件元数据与版本自身的自定义值决定。

### [0.8.2] - 2026-11-13

#### 亮点

- 支持关闭注册、仅邀请码与开放注册三种策略，通过邀请码引导新成员加入共享书库。
- AI 回复支持后台生成，引用定位到原文片段，书内搜索更精准。

#### 新增

- 「设置 → 系统管理」支持选择「关闭注册／仅邀请码／开放注册」三种注册策略。仅邀请码模式下邀请码必填，开放注册时选填；登录页显示相应的注册入口，允许游客访问时提供「以访客身份浏览」按钮。
- 实例所有者可创建注册邀请码，默认生成 6 位随机码，也可自定义由 4–64 位汉字、字母、数字、`-` 和 `_` 组成的口令，支持备注、使用次数上限、有效期、复制邀请码或注册链接，以及删除后停止使用。一个邀请码可绑定多个创建者拥有或管理的共享书库，注册后自动加入；注册链接自动填入邀请码，注册成功后进入首个加入的书库，已有待处理书库邀请时优先返回邀请页。
- AI 回复支持在服务端后台生成，离开阅读器、切换对话或关闭页面后仍会继续，重新打开书籍可恢复生成中的内容或完整回答，本机书籍的回复也会保存到原对话。生成期间仍可新建对话、查看历史，再次提问时会提示已有任务进行中；服务重启后，未完成的请求标记为已中断，不自动重试。

#### 优化

- AI 回复按原文片段引用，选区及附带、读取章节中的各段原文分别编号；点击引用时校验当前正文，原文变更或存在多处匹配时给出提示。旧回复中的 `[n]` 引用在打开时重新编号，代码块与普通数字方括号保持原样。
- AI 搜索支持在允许阅读的范围内限定单章或章节区间，优先匹配完整短语及同一段落中的必选词、任选词，合并重叠结果，并展示命中位置的前后文。
- AI 工具先按章节与类型筛选笔记，再限制返回数量；工具结果在输出预算内保持完整 JSON，长目录可按需继续读取，不再截断于前 200 章。
- AI 对话支持最多 12 轮、24 次工具调用，累计原文预算为 36,000 字符；达到上限时使用已获取的内容完成回答。
- 本机书籍对话保留完整可见历史，仅向 AI 服务发送有长度限制的近期问答；切换账号、书籍或对话时取消待发送的章节附件。
- 统一登录、注册与首次初始化页面的卡片布局、加载骨架屏、品牌图标、柔和背景、深色模式样式及字段内联错误提示。
- 统一设置页的分段选择控件与书库偏好开关样式，覆盖展示与排序、注册策略、权限、资源可见范围、各类限制及安装选项；精简访问令牌、外部存储、文本替换规则及书库成员管理的空状态。
- 将「上传书籍」「创建书库」整合为「成员权限」一行，可分别开关，游客访问保留独立控制。关闭注册时隐藏邀请码管理并保留已有邀请码，重新开放后恢复显示。
- 统一新建用户与重置密码弹窗的表单布局，打开时自动聚焦首个输入框，用户名错误在对应字段下方显示，并优化用户管理中的书库选择菜单。
- 「我的书库」为书库名称留出更多空间，表头与标识保持单行，角色标识采用中性色；新建与管理书库共用一致的可见性选项卡片，并改善浅色、深色模式下的悬停反馈。
- 注册邀请码校验在密码哈希计算前预占限流额度，无效码直接拒绝，建号失败时恢复邀请码使用次数；登录与邀请码限流支持通过 `TRUSTED_PROXIES` 区分可信反向代理后的访客。

#### 移除

- 移除未启用的 AI 索引链路，包括索引管理接口、AI 配置与状态中的索引和 Embedding 字段、检索方式与 Embedding 模型设置，以及阅读器语料导出接口。书内搜索按需扫描原文，不保存索引。

#### 修复

- 修复章节引用跳到章首而非对应原文的问题，章节附件与章节读取分别为原文片段编号；目录信息不再作为引用来源，无有效来源的引用标记会被清理。
- 修复大型 EPUB 的 AI 搜索逐章重复解析整本书的问题，单次扫描复用归档与目录。
- 修复已缓存服务器书籍的全文搜索仅覆盖已加载章节的问题，改为按缓存的内容版本查询服务端。
- 修复 OpenAI 兼容网关的收尾请求仍允许工具调用的问题；模型达到上限后若继续请求工具，会说明原因，不再仅显示通用的请求失败提示。
- 修复通过 OpenAI 兼容网关调用 Gemini 时丢失工具调用签名的问题，并在调用 ID 缺失或重复时保持结果正确配对。
- AI 请求失败时显示上游状态与脱敏错误摘要，区分超时和限流；本机书籍中失败或被停止的回复保留在对话中并附上错误信息，删除对话时同步停止仍在生成的 AI 任务。
- 修复设置保存期间分段选择控件短暂变淡的问题，包括修改成员权限或游客访问时注册策略跟随闪烁；保存期间仍阻止重复点击，不可用的选项保持禁用样式。
- 修复通过私库收藏条目修改共享源内容的问题，覆盖追加正文、重新分章、TXT／EPUB 编辑保存及元数据恢复；收藏条目保持只读引用。
- 修复直接上传、指定书库上传、外部客户端及网盘导入中的私库上传权限检查不一致问题，实例所有者仍可上传；共享书库网盘导入独立遵循目标书库的投稿权限，并在下载前完成检查。
- 修复重复上传或新增版本时绕过已有作品标签权限的问题；已有作品的标签仅由书库所有者和管理员修改，普通成员仍可为新建作品选择标签。
- 恢复访客对可读书籍的全文搜索和批量正文加载，同时检查当前书库可见性、访客可读权限及内容版本。
- 将「关于」中的检查更新、更新操作和更新状态请求限制为实例所有者，并补齐检查更新的服务端权限校验；普通成员仍可查看版本与项目信息。

#### 升级说明

- 使用反向代理时，请将 `TRUSTED_PROXIES` 配置为服务器实际看到的代理 IP 或 CIDR 网段，使不同访客分别计算登录与邀请码限流额度。默认值为 `127.0.0.1,::1`，设为 `none` 则不信任转发头；Docker 部署需填写容器内实际看到的代理地址。

### [0.8.1] - 2026-11-12

#### 新增

- 本机书籍卡片与列表行菜单新增「上传」，支持将本机书籍迁移至服务器私人书库：先执行服务端查重（若服务端已存在相同书籍可选择删除多余本机副本），随后完整迁移书籍文件、封面、元数据、书架／分类／标签、阅读状态与进度、笔记与想法配图、个人书评、阅读记录、阅读器偏好及文本替换规则，确认成功后删除本机副本；存在未结束或待结算的阅读计时时会先提示结算。
- 服务器可读书籍卡片与列表行菜单新增「缓存」离线能力：菜单原地展示缓存进度圆环，并在完成后转为「清除缓存」；已缓存书籍支持本地快速打开、断网阅读、进度保存、笔记增删改（含带图想法）与阅读计时，联网或回到应用时自动同步待传修改；服务端内容更新后，在线打开阅读器将弹出一次性更新提醒，菜单自动切换为「更新缓存」。
- 「设置 → 集成」添加个人元数据源时支持一次性多选或拖入多个 ZIP 扩展包，逐包预览图标与名称并展示安装进度，部分失败时保留失败项以便重试或移除。
- 本机书籍支持 AI 阅读助手对话：已登录用户阅读本机书籍时，可直接通过侧边栏 AI 面板、划词工具栏、快捷指令与想法浮层发起提问，无需上传书籍文件；对话记录按书保存在本机浏览器中，由已配置的服务端 AI 服务流式回复（不启用服务端书籍／笔记检索工具）。

#### 优化

- 「阅读档案管理」的删除功能对齐导入与导出，支持按「全部 / 时长 / 笔记」范围清理单本服务端或本机书籍的档案数据：删「时长」仅清空阅读时长、轮次、统计与覆盖进度；删「笔记」清除划线、书签、想法与书评（含共享内容）并保留时长；删「全部」一并清空。书库书籍文件、阅读位置与阅读状态始终保留；仅当不再剩余任何时长或笔记时才清理档案快照与导入绑定，并退出当前详情页。
- 从书库删除书籍或移出收藏并勾选「同时清理个人数据」时，现会同步清理你为该书发布的共享想法与书评；未勾选时仍予以保留。
- 补全「阅读档案管理」弹窗的选项记忆：在原有导入来源、渠道与排序记忆的基础上，现一并记住上次使用的顶层标签页、导入范围、导出范围与格式（切换范围导致格式不兼容时自动收窄展示而不覆盖原偏好）及删除范围，并在全局或微信读书 Skill 视图下安全回退；同步统一档案管理与删书清理确认中的文案表达。
- 打开书籍卡片或列表行的更多菜单时，保持卡片浮起、行高亮、菜单按钮、置顶标与本机书籍标识可见；本机标识在窄屏下的默认显示规则同步对齐菜单按钮。
- 书库分页按钮在悬停或聚焦时预取目标页，翻页加载期间对当前列表做半透明过渡并在数据到达后淡入切换。
- 密码与密钥输入框在未输入内容时隐藏显示／隐藏切换按钮，屏蔽 Edge 浏览器重复的原生密码显示图标，仅聚焦空框并移开焦点时不再误报必填错误；登录页用户名输入框补齐校验错误边框样式。
- 「设置 → 集成」的「添加来源」弹窗记住上次使用的安装方式（GitHub 仓库或 ZIP 扩展包），并将拖放投递区固定在已选扩展包列表上方。
- 精简默认「助理」模式与系统提示词，减少无工具可用时的冗余拒答；在本机书籍对话或关闭全部工具时，自动省略工具调用与引用角标规则。
- 优化阅读器 AI「添加／编辑模式」弹窗的布局与交互：「恢复默认」与「删除」改用带边框和图标的统一按钮，提示词变量支持在光标处插入；「恢复默认」仅在草稿与默认值不同时显示，点击后直接回填草稿而不再弹出二次确认（保存后生效），未做修改或必填项为空时禁用「保存」。
- 统一阅读器「数据」侧边栏的空状态样式与文案，与「笔记」和「AI 助手」侧边栏保持一致，无阅读记录时不再显示空白数据卡片，并优化了单书详情页读完预估不足时的提示文案。

#### 修复

- 修复深色模式下多处样式异常，包括次要按钮悬停发白看不清、未勾选复选框底色过亮，以及分类/标签统计图与年度热力图空格子背景偏亮的问题。
- 修复深色模式下刷新页面时在进入加载页前短暂闪现白屏的问题。
- 修复书籍详情页鼠标悬停封面时，复制与下载封面图标先于毛玻璃模糊背景出现的问题。
- 修复阅读档案「单书详情」意外套用总览顶部时间筛选范围的问题，恢复单书全生涯总览统计与圆环进度卡片展示。
- 修复阅读档案侧栏、时段书单、统计榜单与单书详情页之间默认封面底色不一致的问题，统一传递封面调色板标识与自定义配色。

### [0.8.0] - 2026-11-11

#### 亮点

- 支持在当前设备浏览器中保存和阅读 EPUB / TXT 本机书籍，无需上传服务器，并与服务器书籍共用同一套书架、阅读器、编辑、回收站与阅读档案工作流，离线和未登录下均可使用。
- 新增独立的 Bookdock 浏览器扩展（v0.1.0），可在任意网页拖拽或从工具栏选择 EPUB / TXT 一键推送到自建书坞私人书库。

#### 新增

- 支持在当前设备（浏览器）保存和阅读 EPUB / TXT 本机书籍，无需上传到服务器。本机书籍与服务器书籍无缝融入同一套书架、阅读器、编辑、回收站与阅读档案/统计工作流，离线或访客模式下均可完整使用。
- 添加书籍时支持选择「存到本机」或「上传到服务器」，并可在设置中配置设备级的默认添加位置（未登录或禁止服务端上传时自动默认存到本机）。
- 统一书架支持按来源筛选（全部 / 本机 / 服务器），悬停卡片或列表行可显示本机标识，并在「设置 → 常规」查看本机存储占用（本机书籍数、书籍文件大小与浏览器总占用）。
- 新增独立的 Bookdock 浏览器扩展（v0.1.0，随版本附件提供 Chrome/Edge 与 Firefox 安装包）：配置勾选上传权限的访问令牌后，可在任意普通网页拖入或通过扩展工具栏批量选取 EPUB / TXT 推送到私人书库，支持分片进度、重复书籍识别与失败重试。

#### 优化

- 账号联动能力按需适配本机书籍：已登录用户可直接对本机书籍中的选中文本使用服务端 AI 划词翻译而无需上传文件；在线词典、语音网关、元数据刮削等纯联网功能在离线或未登录时给出清晰提示，不影响本机阅读。
- 从书架、书籍详情、上传完成入口或个人展示页打开书籍时预热来源解析与元数据，并在书籍加载期间直接保持常驻工具栏与已打开的阅读器侧边栏挂载，不再先显示整页加载界面。
- 统计侧页的加载占位细化为贴合概览卡片布局的结构骨架。
- 「设置」页切换各分区时独立记住各自的滚动位置。
- 元数据刮削弹窗提前加载已安装的个人源，点击「应用」时仅在按钮展示应用状态，不再将搜索结果列表切回加载态。

#### 修复

- 修复打开阅读器时目录先瞬间闪在顶部、或在章节定位完成前短暂显示空白的问题。
- 修复已记住的 AI 对话在恢复历史消息前先闪出「开始对话」空态的问题，并将本机书籍会话打开阶段的加载界面统一为阅读器主题背景。
- 修复同时存在浏览器会话 Cookie 时覆盖显式 Bearer 访问令牌的问题，避免同一主机上不同端口或实例之间的登录态互相干扰。

### [0.7.7] - 2026-11-06

#### 新增

- 支持使用自定义 MDict 词典查询选中的单词或短语：导入 MDX 文件及可选的 MDD 资源、CSS 样式，在阅读器中切换词典，查看释义、图片并播放发音。词典支持重命名、排序和启停；实例所有者可将词典设为所有已登录用户可用。
- 支持使用已配置的 AI 服务翻译选中文字，可切换服务、模型和目标语言；阅读器会记住选择，并在浮窗中逐步显示译文。
- 支持在「设置 → 界面」中自定义划词工具栏：拖拽调整操作顺序、切换各项显隐（至少保留一项），并可恢复默认；配置随账号跨设备同步。
- 阅读导入列表支持按最近阅读、最近笔记、笔记数量或书名升降序排序，分别记住微信读书 Skill、微信读书 Web 和 Legado 的排序偏好；缺少活动时间的书籍始终排在末尾。

#### 优化

- 调整划词工具栏的图标和默认操作顺序，并根据可见操作数量自适应收紧布局。
- 「界面」设置按常规、书库和阅读分组，减少控件变化时的行高抖动。
- 统一密码与密钥输入交互：默认隐藏，支持独立显示／隐藏和键盘操作；密码长度错误在失焦或提交时提示。
- 微信读书 Web 登录明确显示未登录状态，生成过二维码后可直接重新生成，过期后也可操作。

#### 修复

- 修复从句首选中文字后，朗读错误地从上一句开始的问题。
- 修复本地存储用量遗漏 SQLite 共享内存文件和部分数据目录的问题，并递归统计子目录文件。
- 修复首页分类侧栏在加载时短暂显示「暂无分类」的问题，私人分类等查询不再需要等待书库列表返回。
- 修复头像加载时闪出替代文字的问题：加载中显示占位，未设置或加载失败时显示名称首字；登录后立即保留头像信息，并避免头像使屏幕阅读器重复朗读作者链接名称。
- 修复管理员创建账号或重置密码失败后弹窗直接关闭的问题，失败时保留输入以便重试；关闭后重新打开会清空密码草稿。
- 修复阅读导入列表中缓存封面的显示，排序后保持封面与书籍对应，并允许加载失败的图片重试。

### [0.7.6] - 2026-11-05

#### 新增

- 归档新增阅读历史导入：微信读书历史（使用既有 API Key，或新的网页通道扫码登录一次）和 Legado 备份可以导入为个人阅读档案。导入的书、划线、书签、想法、书评和时长与原生数据共用同一套归档列表、详情、统计、导出和删除流程——划线保留微信读书的颜色，笔记按阅读顺序展示，已关联书籍会使用自己的章节标题。重复导入同一来源是安全的：未变化的记录跳过，有变化的更新，来源中已删除的记录不会回来。
- 归档新增结构化数据导出：划线、书签、想法、书评和阅读时长可以下载为机器可读文件，支持全量或单书。JSON 始终可选，并按范围提供 Markdown、TXT、CSV 或 Markdown 报告。导出用于个人留存与分析，不包含图片、附件、评论和点赞，也暂不支持导回。
- 统计中心支持自定义模块顺序与显隐：数据总览、阅读趋势、全年热力图、时间分布、书籍分类、书籍标签与阅读书籍等模块可在设置中自由拖拽排序或按需关闭，非默认配置下支持一键恢复初始布局。
- 统计中心书籍分类与标签新增多维图表展示，支持在柱状图、环形图、词云、矩形树图和雷达图之间自由切换，并记住各维度的独立展示偏好。
- 归档总览新增「阅读的书籍」模块，按所选周期（周、月、年或特定日期）聚合展示当期读过的书籍封面、作者、阅读时长与阅读天数，支持分页查看更多并直达单书阅读档案。
- 书库偏好支持自定义侧栏导航项，可按需开启或隐藏「书架」、「分类」、「标签」分类维度（至少保留一项）；分类列表新增独立的排序偏好，支持按自定义顺序、名称或书籍数量升降序排列。

#### 优化

- 阅读数据管理从统计设置弹窗移出，改为统计页和归档阅读数据视图的独立按钮。
- 拖拽多本书归入分类改为通过批量整理接口一次性提交，支持操作撤销，并在归类完成后自动退出多选状态。
- 全年热力图在桌面端适配为整年一屏通览，无需横向滚动；左侧星期坐标在小屏滚动时吸顶保持可见，配色升级为与阅读档案一致的暖珀色系。
- 规范归档笔记与记录类型展示顺序，侧栏、总览看板与筛选菜单中统一使用「划线 → 想法 → 书签 → 书评」。
- 单书笔记按划线、书签、想法、书评细化差异化的空状态与筛选提示。
- 精简单书阅读日历界面，移除冗余的跨天标记与图例干扰，阅读流水由详细记录卡片清晰呈现起止时间。
- 内置元数据提供商图标（起点、豆瓣、Bangumi、Open Library、微信读书）升级为矢量 SVG，消除高分屏下的模糊问题。
- 移动端 Toast 通知改为居中自适应宽度，避免短文本在窄屏下被过度拉伸。

#### 移除

- 移除旧的阅读数据 JSON 备份/还原及其界面。普通阅读记录与投影维护不受影响。

#### 修复

- 修复从原书已丢失（导入或已删书）的归档条目分享摘录失败的问题；分享卡片现在回退使用归档留档的书名与作者。
- 修复深链打开不属于当前书的笔记时误报位置失效的问题；现在提示笔记不存在。
- 修复书库单屏页面「已展示全部书籍」页脚悬在页面中间的问题；现在固定在页面底部。
- 修复趋势图把不足一分钟的阅读时长向上取整为 1 分钟的问题；现在按秒显示。
- 修复阅读趋势图在只有单个年份或数据较少时，鼠标悬停在空白区域误触发数据浮动卡片的问题。
- 修复单书阅读账本在包含导入数据时起点日期判定不准确的问题。

### [0.7.5] - 2026-11-01

#### 新增

- 个人元数据来源的 ZIP 安装对话框在安装前预览包内图标与来源名称。
- 删除书签和划线后，删除通知中会出现「撤销」按钮，误删可当场恢复；阅读器批量删除笔记也支持一键整批撤销。撤销机会保留 2 分钟，服务端重启后失效。
- 删除共享书库书籍（或删除其最后一个版本）后，执行删除的管理者或拥有者也会看到同样的「撤销」按钮。若拥有者已手动恢复或彻底删除该书，或操作者已不再拥有管理权限，则无法撤销；回收站页面的恢复仍仅拥有者可用。

#### 优化

- 书摘分享弹窗改为实时预览，切换主题模版、字体、背景色和署名微标时即时响应，消除了定制过程中的图片闪白重载、弹窗高度坍塌跳动与全屏加载遮罩。
- 优化短书摘排版与空间分布，将书名与作者出处收归正文区块紧凑排布，并通过垂直自适应居中平衡卡片上下留白，避免引文较短时出处被过度推挤到底部。
- 刮削信息弹窗支持在搜索进行中切换来源，来源下拉菜单宽度自适应最长项，弹窗高度与编辑弹窗对齐。
- Google Books 刮削改为按书名匹配，不再进行全文匹配。
- 个人元数据来源列表按安装时间排序。
- 重新安装同 ID 的个人元数据来源时改为就地覆盖已安装包（元数据、入口、图标与安装来源同步替换），列表位置保持不变。
- 各功能的撤销现在共用同一个撤销接口。撤销窗口仍为 2 分钟，且每个账号同时只保留最新一条撤销机会，新的可撤销操作会替换先前的一条。
- 规范全站删除反馈文案与术语：纯划线操作统一使用「划线」（如「划线已删除」），导出及混合集合统一使用「笔记」，想法删除使用独立的「想法已删除」通知。
- 解除阅读器底栏对 Toast 通知的避障推挤：Toast 作为最高层级元素稳定显示，不再随底栏唤起上下跳动；光标悬停 Toast 时静默抑制底栏召唤，提升点击「撤销」的稳定性。
- 统一全站想法删除确认弹窗为危险警示样式，并消除想法详情卡片内多余的二次确认弹窗。
- 优化全站按键与弹窗操作的视觉层次与交互反馈，增强轮廓与微光影质感，并增加按压回弹效果。
- 统一加入书库、书库重命名、书架与标签编辑等各类弹窗的底部按钮风格与排版。
- 优化阅读数据管理页面的归档恢复按钮，将操作文案调整为「导入」，与导出的按钮外观与视觉节奏保持一致。

#### 修复

- 修复书摘卡片中章节名过长换行时与作者名重叠的问题，长章节名现在按完整词块换行并保持稳定行高，不再中途孤字断行。
- 修复移动到书架时书架名被书名号《》包裹的问题；现在书名号《》仅用于书籍作品，书架、分类、标签等统一使用直角引号「」。
- 修复搜索失败时结果区显示无关隐私提示的问题。
- 修复元数据请求失败时不显示具体原因（超时、连接被重置、HTTP 状态码、来源脚本报错）的问题。

### [0.7.4] - 2026-10-31

#### 新增

- 新增书籍信息刮削，支持起点、豆瓣、Bangumi、Open Library、Google Books 和微信读书。可选择搜索结果更新书籍信息和封面；Google Books 和微信读书密钥可在个人设置中配置。
- 可在设置中从 GitHub 或 ZIP 安装个人书籍信息源，与内置来源一起用于更新书籍信息和封面。安装的来源仅属于当前用户。

#### 优化

- 优化墨水屏阅读器的翻页和跨章体验，提前准备下一章，并加快按钮的点击反馈。

#### 修复

- 修复应用内更新包缺少依赖、导致发布检查失败的问题。
- 书籍仍可从共享书库阅读时，无需先从回收站恢复收藏即可发表书评；书评信息加载期间也可点击书评入口。
- 墨水屏阅读进度在可获取时同步当前章节；更新阅读位置时，不再沿用其他位置的章节信息。
- 阅读器目录等待阅读位置恢复后再滚动到当前章节。
- 通过浏览器历史记录返回书库时，等待书籍列表加载后恢复滚动位置。

#### 升级说明

- 升级前请备份完整的 `DATA_DIR`。迁移 0058 新增个人书籍信息源记录，安装的来源文件保存在数据卷中。降级需要使用升级前的数据及对应的旧版本。

### [0.7.2] - 2026-10-29

#### 新增

- 墨水屏阅读版新增设备本地的翻页区域设置，可选择左右分区翻页、单手向前翻页或禁用正文点击翻页。

#### 变更

- 优化墨水屏阅读版的章内翻页和跨章体验：在阅读停顿时提前准备相邻章节，并复用近期加载的图片。翻页等待较长时显示提示；连续点击时最多保留一次后续翻页请求。

### [0.7.1] - 2026-10-29

#### 新增

- 新增 `/eink` 墨水屏轻量阅读版：登录后可使用自适应个人书库、EPUB/TXT 分页阅读、章节目录、设备本地显示设置和账号阅读进度同步。Kindle 浏览器访问首页时自动进入，其他兼容设备可直接打开墨水屏入口。
- 墨水屏阅读版为可重排 EPUB 提供纯净阅读模式，隐藏图片和书籍样式，使用设备阅读设置，并在切换时保留当前位置。

### [0.7.0] - 2026-10-28

#### 亮点

- 在网页中编辑 TXT 和 EPUB 书籍内容，支持本地草稿和保存前查看修改。
- 在线阅读时支持全书搜索，逐步显示结果与搜索进度。

#### 新增

- TXT 与 EPUB 书籍编辑工作台：支持编辑章节目录与正文、保存前查看差异，并在本地恢复草稿。TXT 支持拆分和合并章节；EPUB 提供目录和文件两种视图，分别调整导航和阅读顺序。
- 修改书籍内容后，阅读进度、划线、书签和笔记会在能够可靠定位时映射到新版本；无法安全定位的记录保留原有信息，不会猜测新位置。
- 在线阅读 EPUB/TXT 时，全书搜索按阅读器当前可见的内容版本扫描，逐批显示命中摘要和搜索进度，沿用已有搜索设置。当前章节及离线搜索仍使用本地流程。

#### 修复

- 修复拖动阅读侧页滚动条时误触宽度调整的问题。滚动条保持贴边，宽度拖拽区独立放在正文一侧，仅在悬停或拖动时显示轻量握柄。
- 阅读器选中文本工具气泡会跟随可见文字滚动，选区离开正文视口时暂时隐藏，并在翻页或导航时清除临时选区；已打开的笔记编辑器不受影响。
- 阅读器书签现在会保存所属内容修订，恢复书签按钮的激活状态和位置丝带标记；仍可定位的旧书签也会继续显示。
- 纯净阅读隐藏内嵌媒体后，不再留下黑色视频占位框。
- 书摘和想法分享卡片正确嵌入所选字体，支持霞鹜文楷的导入样式表与字符分包，避免复制或保存图片时字体与预览不一致；预览、复制和保存共用同一张准备完成的 PNG。
- 阅读时段图统一使用 24 小时刻度；键盘焦点到达书库卡片的更多操作时，按钮和焦点边框会显示。
- 阅读设置滑杆向辅助技术提供设置名称，翻页点击区说明的尖角与触发按钮对齐。
- 开源阅读书源不再把分卷更新时间显示成阅读页正文。

#### 变更

- 调整阅读设置的对比度、分段控件、开关对齐和分组间距，让面板更易读、观感更柔和。
- 优化浏览器标签页标题，在各页面统一清晰显示当前书名与页面名称。
- 分享图片准备期间显示加载态并禁用复制、保存，失败后支持重试；切换卡片配置时丢弃过期任务并释放旧预览，不再先显示默认字体再切换。
- 开源阅读书源的 EPUB 音视频资源现支持鉴权字节范围请求与 HEAD 元数据；Vite 开发代理保留浏览器访问时的 Host，生成的书源链接因此使用局域网地址。
- 移除已废弃的更新预览页面。

#### 升级说明

- 升级前请备份完整的 `DATA_DIR`。迁移 0057 增加了内容编辑和版本映射所需的数据表及字段；如需降级，须使用与旧版本匹配的升级前备份。

### [0.6.5] - 2026-10-25

#### 亮点

- 阅读器新增全书结束流程、自定义键盘快捷键、EPUB 音视频播放及 Edge TTS 词级高亮。
- 书库新增批量下载，并支持撤销近期的私有书库操作。

#### 新增

- 阅读器在末章正文后展示全书结束卡片，汇总阅读数据并提供标记读完和书评入口。停止手动计时会打开预填本次会话信息的保存弹窗，说明保存后会将记录加入阅读历史；到达书末时默认勾选“标记为读完”。
- 阅读器现支持自定义键盘快捷键并同步到当前账号，也可按 Shift + / 直接打开快捷键菜单。可配置命令涵盖阅读位置历史、朗读、章节首尾、侧页、搜索、设置和字号调整。
- 书籍批量下载：可从批量操作栏下载所选书籍。单本沿用现有下载弹窗，多本打包为 ZIP，并支持保持原格式、统一 EPUB/TXT、逐本应用可用的文本替换规则，以及失败项重试；每本书仍使用现有下载权限校验。
- 私有书库支持撤销书架/归类、标签调整、置顶、隐藏和移入回收站等操作；可点击原操作通知中的撤销图标，也可使用可配置的 Ctrl/Command+Z 快捷键。
- Edge TTS 现支持根据服务返回的真实时间元数据进行词级高亮：整句底色持续保留，当前可映射的词叠加更深的高亮；缺少或无法映射边界时继续使用句级高亮。
- EPUB 正文音视频及 Media Overlay 改用鉴权的按需媒体 URL，并支持 HTTP Range 拖动播放。服务端将 ZIP stored/deflate entry 准备到有界磁盘缓存，每个媒体 entry 支持最大 1 GiB；原生视频加载失败时恢复现有重试入口。

#### 优化

- 书评与想法详情弹窗及讨论流交互统一：抽象并共用 `DiscussionThread` 讨论流组件，将发表时间整合至 Tab 栏（评论/赞）同行右侧，消除冗余分割线与垂直空隙。想法与书评详情时间统一采用相对/短日期展示，悬停浮现精确到分钟的完整时间戳；规范作者信息栏，私密状态统一以锁图标呈现。
- 阅读器侧栏抽屉中的想法卡片支持长文本（>120字）就地折叠展开与内嵌有界讨论流，保持阅读单流连续性。
- 确认弹窗重构与交互统一：重构确认弹窗视觉与结构，统一普通确认、危险操作与文本验证输入；对齐标准窗口系统的 Header/Footer 与关闭按钮，优化按键比例，支持文本确认回车提交与页面背景防穿透。
- Edge TTS consumer WebSocket 握手更新为上游 v2 `Sec-MS-GEC` 流程；服务端在同一次合成中一并取得音频和词级时间元数据，再通过网关结构化返回。

#### 修复

- 阅读档案内点选书籍或筛选视图时替换当前历史记录，返回时不再逐本经过此前浏览过的书籍。
- 阅读档案与阅读器的返回按钮在没有应用内历史时留在应用内，避免跳转到空白页或打开新标签页。
- 书架列表封面在客户端保留已加载状态缓存，消除从阅读器返回首页时封面从占位图闪烁的问题。
- 重新打开书籍时不再等待挂载后的网络检查，也不再闪现 200ms 加载遮罩。
- 翻页与滚动模式切换时保留阅读位置，避免反复切换造成进度漂移。
- 透明封面加载完成后不再显示重复的占位书名和格式文字。
- 字体准备超时后静默回退到系统字体，不再弹出警告打断阅读。
- 分页阅读中的带图卷名标题不再在分栏间意外拆开。

### [0.6.4] - 2026-10-24

#### 亮点

- EPUB / TXT 阅读改为按需加载章节，并随阅读准备附近正文；新版本准备就绪前保留当前页面。
- 阅读历史改用服务端可重建投影并支持会话记录游标分页，提升可靠性，避免一次性下载完整历史。

#### 新增

- 阅读历史投影可根据持久化会话事实重建；检测到已存投影版本不一致时，会进行有界恢复。

#### 优化

- Docker 与源码部署的默认服务端口由 **3000** 调整为 **18423**。前端开发端口仍为 **5173**，继续支持通过 `PORT` 自定义服务端口。
- 阅读器章节传输增加有界共享缓存、请求取消与附近正文预取；阅读加载和错误状态统一为适配主题的界面。
- 通知、笔记归档、书评和书库回收站查询批量读取数据库，同时保留原有访问校验与分页行为。

#### 修复

- 书籍所有者可直接打开自己隐藏的私有书并继续阅读，书籍仍不会出现在默认列表中。
- 阅读内容更新时会保留当前页面，直到新阅读器准备完成；替换失败时继续显示原阅读器。

#### 升级说明

- 升级前请备份完整 `DATA_DIR`。迁移 0056 新增阅读投影状态及字段，用于重建每日投影并支持会话历史分页。降级须使用升级前的数据和对应旧版本。
- 请同步调整 Docker 端口映射和反向代理上游地址；如需保留原访问端口，可使用 `3000:18423` 映射。请拉取或重新构建镜像并重建容器，面板更新不会替换旧启动器和健康检查。若保留旧镜像使用面板更新，需先显式设置 `PORT=3000` 并重建容器。

### [0.6.3] - 2026-10-23

#### 亮点

- 个人主页集中展示简介、阅读概览、正在阅读的书籍、想法与书评，各展示模块可独立控制分享。
- 共享书库动态集中展示新书、新版本、正文更新与书友发布的内容，支持按类型筛选。

#### 新增

- 可编辑个人简介，将主页设为公开或私密；公开主页面向其他登录用户，阅读概览、正在阅读和动态可分别控制分享，展示内容遵循当前访问权限。
- 个人动态时间线集中展示想法与书评；本人可查看自己的私人条目，其他读者仅能看到当前有权访问的公开内容。
- 共享书库新增动态页，汇集新书、新版本、正文更新及书友想法、书评，支持筛选与展开批量记录；删除、恢复等管理记录仅书库所有者和管理员可见。
- 想法、书评、评论、回复、点赞、通知，以及实例用户和书库成员列表均可进入对应个人主页。

#### 优化

- “未入架”和“未分类”移至各自侧栏列表首位，内部为空时隐藏，切换标签不再带动顶部导航上下移动；移走或删除最后一本书后，仍保留当前空页面。
- 通知浮层采用更紧凑的布局，打开期间铃铛保持高亮。
- 就地编辑想法时，公开设置与图片工具集中排列，保存按钮跟随主题配色；窄面板内操作按钮整体换行。

#### 修复

- 从用户主页返回设置页或刷新页面后，会保留原先的设置分区、用户管理标签和选中书库；切换标签不会逐次增加返回记录。
- 书籍自行控制的字体不再被误报为 Bookdock 字体加载超时；启用 Bookdock 字体覆盖时，仍等待可见正文所需的字体。

#### 安全更新

- Docker 镜像和 CI 升级至包含上游安全修复的 Node.js 22.23.4。

#### 升级说明

- 升级前请备份完整 `DATA_DIR`。迁移 0055 新增动态历史，并按原始发布时间导入已有公开想法和书评；不会补造更早的新书入库、正文更新或删除记录。降级须使用升级前的数据和对应旧版本。
- 请拉取新版 Bookdock 镜像并重建容器，或使用更新后的源码重新构建，以更新 Node.js 运行环境；面板内更新仅替换应用文件，不会升级 Node.js。

### [0.6.2] - 2026-10-22

#### 亮点

- 可重排 EPUB 支持“纯净阅读”模式，提供纯粹排版与资源隔离，切换时无缝保持阅读进度。
- 重构阅读设置中的“显示”菜单结构，语义化分组，附属选项折叠收起且不占布局空间，采用紧凑选项样式。
- 加固划线选区工具栏交互、原生选区同步清除机制与在途标注保存保护。
- 私库分类与书架独立，支持两级分类导航树与紧凑属性选择弹层，删书留档与个人数据清理机制完善。

#### 新增

- 可重排 EPUB 新增“纯净阅读”，使用基础文字排版并隐藏图片和音视频；支持阅读预设与仅本书设置，开关切换时保留阅读位置。
- 私库分类与书架独立，支持两级分类路径；推荐分类仅在选用并保存后按需创建。
- 阅读数据 API 新增分类分布，包含未分类的历史阅读数据。
- 个人划线、书签、想法与私密书评在原书文件被删除后仍保留在归档中心。
- 保留的书籍在归档中心继续显示书名、作者、格式与封面，并标注原书不可用，而不是直接打开失败。
- 从个人书库移出或删除书籍时，可以同时选择清理这本书的个人数据，包括阅读记录、笔记等。

#### 变更

- 重构阅读设置中的“显示”菜单结构，按语义拆分为“阅读方式”、“正文显示”与“阅读辅助”三组；页眉、页脚与书友想法关闭时收起附属选项且不占用布局空间与键盘焦点顺序，简繁转换及展示方式等选项采用更紧凑的样式。
- 阅读器内跳转标注时始终把目标位置对齐到页面上方，不再因为目标恰好在可视区域而原地不动。
- 私库侧栏分为书架、分类与标签；未分配书架的书籍显示在“未入架”，与“未分类”独立。
- 书籍详情展示和编辑分类与标签；书架整理继续从书库首页和批量整理入口操作。
- 书籍详情中的分类与标签编辑交互重构为紧凑属性弹层：分类选择器支持两级层级树与视口自适应翻转、行内新建分类以及折叠式推荐分类；标签选择器支持已选标签直接快捷移除，结合支持即时过滤和行内新建的多选弹层。
- 批量整理统一书架、分类与标签的选择样式，明确提供保持不变的选项，分类树更紧凑，弹窗底部操作保持固定。
- 收藏共享书籍时，按分类路径映射到私库、按名称合并标签，不复制隐藏或置顶状态，也不自动跟随来源更新。
- 选择清理个人数据后，归档笔记、书评与阅读统计会先隐藏该书；从回收站恢复后重新出现。
- 彻底删除、清空回收站与自动清理都会遵循该选择，并且只清除你本人在这本书上的数据。
- 批量删除同样应用个人数据清理选择，个人书籍与收藏书籍一视同仁。
- 全项目核心后端性能审计与响应聚合优化：书籍详情接口直接携带书架名称、标签与阅读定位进度，消除多阶段请求瀑布与弹窗内容跳动；认证守卫引入会话 Token 内存缓存与精准失效机制，消除并发接口重复查询会话表；SQLite 数据库连接配置 `busy_timeout`、WAL `synchronous = NORMAL` 与 20MB 页面缓存提升高并发写入稳定性；通知未读数轮询引入带事件失效的轻量缓存，避免全量实体扫描；列表与搜索查询将 JSON 提取下推至子查询内部，降低元数据传输与解析开销。
- 优化模态弹窗滚动与渲染性能：移除阻塞主线程平滑滚动的非被动 onWheel 拦截与全屏背景模糊，收敛全局通配符高频伪类以消除滚动时的样式重算掉帧。
- 手动计时在服务端确认保存后才提示阅读记录已保存，不足一分钟的阅读时长改为按秒显示。

#### 修复

- 点击选区划线工具栏（包括划线、样式切换与笔记入口）时不再误触发外部点击判定，避免意外关闭设置弹层或收起阅读器顶栏。
- 关闭选区或清除选中文本时，同步清理浏览器原生选区高亮与相关气泡弹层。
- 划线与标注操作增加防重复提交限制、旧请求竞态保护以及保存失败时的乐观缓存回滚机制。
- 打开书籍时，即使外部字体加载缓慢或超时，正文仍保持阅读主题、字号与间距，不再短暂显示白底和书籍原始排版。
- 阅读器在打开任意全屏弹窗或遮罩时，立即清除并静默顶栏/底栏召唤状态，避免鼠标滑动到页面边缘时误触发栏位显隐。
- 从阅读设置打开替换规则弹窗时，顶栏不再因设置态残留而保持常显。
- 切换书架、分类与标签导航时清除前一维度条件及分页，保留附加筛选与旧链接语义。
- 分类与标签阅读统计为每个版本选定唯一合法馆藏，遵循私库元数据和可见性规则，避免重复关联造成重复计时；没有当前馆藏的保留历史仍会计入。
- 书架、分类与标签空状态统一；共享库空标签文案恢复正确，分类加载失败时提供重试，不再误显示为空。
- 原书已不存在时，归档笔记不再标注历史位置不可用，仅禁用跳转到原文的入口。
- 来源访问权限或想法、书评可见性变化后，通知未读数立即刷新；恢复访问时也会重新计入保留的未读通知。
- 修复子页面跳转卡顿与二次加载瀑布流：将 TanStack Router 挂起等待阈值设为零以消除点击无响应延迟，开启悬浮预加载，为“阅读档案”与“通知中心”补齐专属框架骨架屏，并将侧栏与账号菜单升级至标准路由预加载。

#### 升级说明

- 升级前完整备份 `DATA_DIR`。迁移 0053 会保留你的笔记、书评、评论与点赞，并停止在书籍删除时一并清除；降级需要恢复升级前的数据并使用对应旧版本。
- 迁移 0054 将已有私库书架平移到独立表，保留书架 ID、属性及成员关系，并从合法共享来源为此前收藏的书籍映射分类路径、合并标签；不会预先创建推荐分类。

### [0.6.1] - 2026-10-20

#### 主要更新

- 阅读数据支持日历、趋势与记录维护，自动记录和手动计时可独立使用，并提供 JSON 备份与 CSV 导出。
- 页眉页脚的空位置不再遮挡正文，隐藏控件不再拦截选字和链接点击。
- 改善书籍打开、远端下载与书库导航的稳定性，在需要时提供加载和重试反馈。

#### 新增

- 单书阅读数据页提供阅读日历、每日趋势、时段分布、补录与记录编辑／删除，维护记录不改变阅读器保存的位置。
- 档案支持周、月、年和全部时间范围，可下钻到具体日期，书籍、笔记与阅读统计使用同一范围。
- 原书删除或不可访问后，个人阅读档案仍保留；支持单书或全账号阅读数据的 JSON 备份／恢复与 CSV 导出。

#### 变更

- 自动记录与手动计时可分别开启、同时使用或全部关闭；关闭后仍可查看历史和补录。两种计时共用可配置的离开宽限，离开期间不计时。
- 阅读采集可在页面切换、刷新和临时断网后恢复；失败记录保留且不阻塞其他书籍保存，同一账号的重叠有效时段只计一次。
- 已知有效时段按记录时的本地日期与小时拆分，单书单日累计至少一分钟才计为阅读日；内容增长或纠正记录时，保留历史阅读量与未修改字段的原精度。
- WebDAV 和 S3 读取在支持时使用经过校验的分段下载，合并并发下载；分段读取失败或远端小段读取过慢时，回退为整文件缓存。
- 阅读器启动时等待可见正文所需的字体，快速打开时避免加载提示一闪而过；字体准备失败时会提示并使用替代字体继续阅读。
- 滚动阅读的页眉页脚改为紧凑的不透明信息标签，空位置不再遮挡正文；翻页信息栏复用页边距，整栏字段均关闭时不额外占用空间。
- 书籍详情可直接进入阅读数据；书评快捷入口打开自己的已有书评或新建编辑器，发布、转存为个人书籍和上传新版本移入“更多操作”。
- 阅读保存与后台恢复保持安静，不再在正文上显示保存状态警告或重试按钮。
- 应用内的动画现在遵循操作系统的“减少动态效果”偏好，不再只作用于少数手工标记的元素。
- 加载界面会向屏幕阅读器播报自身状态，并标记为忙碌状态。

#### 修复

- 阅读器隐藏的控制栏不再通过透明热区拦截选字和链接点击；侧栏拖动把手与浮动控件的操作范围收紧到实际边界内。
- 打开书籍时不再先显示白底或书籍自带排版，再突然切换为阅读器主题；章节加载交错时也能正确应用主题。
- 文本替换规则在阅读器打开前就绪，避免首屏出现后再次加载并重新定位。
- 文本替换或简繁转换触发阅读器重建时，阅读区会被加载层覆盖，不再短暂露出空白或未排版的页面。
- 刷新书库、书架或标签页面时，保留已知名称，或显示局部加载与重试状态，不再短暂显示默认名称或无关标题。
- 打开共享书库链接时，先确认目标书库，再决定列表和操作权限；等待期间不请求个人书籍、不显示个人操作，也不提前调整筛选或恢复滚动位置。
- 最近阅读在首次加载和失败时提供局部加载与重试反馈，不再突然插入页面或静默消失。
- 打开书籍时先应用已保存的阅读设置，再显示正文，避免偏好加载期间短暂显示默认排版；首次加载设置或字体列表失败时可重试。
- 修复记录的文件大小与实际大小不一致时书籍无法正常打开的问题，包括已有本地缓存的文件。
- 修复不同账号或书库上传相同 TXT 时，生成的书籍文件可能互相覆盖的问题；同一书库内重复上传仍复用已有书籍。
- 远端下载的超时保护持续到响应接收完成，未完成的下载会被丢弃，后续打开可重新尝试。
- 确认对话框在请求进行期间会锁定，连点不再发出第二个破坏性请求，请求中途也无法关闭或按 Esc 退出。
- 替换划线时，若新划线保存失败，被替换的旧划线不再丢失。
- 拖拽调整书架与标签顺序时，隐藏项保留在原有位置，不再被丢弃；变更结算后会与服务端重新同步。
- 注册账号后，页面不再继续把当前会话视为访客。
- 实例级设置开关与首个所有者初始化表单无法再被重复提交。
- 书库偏好某一项保存失败时，只回滚该字段，不再连带撤销其他字段上已成功的修改。
- 存储迁移与还原操作会提示失败，不再静默失败。
- WebDAV 导入队列在一轮任务结束时必定释放占用，取消或关闭面板不再导致导入永久卡住。
- 在共享书库中把书籍移动到其他分类时，失败会提示，不再静默无反应。

#### 升级说明

- 升级前完整备份 `DATA_DIR`。迁移 0052 随启动自动转换已有阅读历史；降级需要一起恢复升级前的数据与对应旧版本。
- 旧阅读时长与覆盖会保留；缺少详细时间或位置依据的记录仍作为历史汇总，不推测缺失的小时活动或逐条覆盖。阅读数据 JSON 导出不能替代完整实例备份。

### [0.6.0] - 2026-10-16

#### 主要更新

- 书籍支持半星评分与书评，可使用格式化正文与图片，并在来源书库内分享、参与讨论。
- 新增通知中心，集中查看想法与书评收到的评论、回复和点赞，支持未读计数与讨论跳转。
- 新增归档中心，集中管理划线、书签、想法与书评，按书检索浏览，并查看阅读统计。

#### 新增

- 每人每作品可写一条书评，同一作品的不同文件版本共用书评；支持可选标题、0.5–5 分的半星评分与正文，评分和正文至少填写一项。书评可保持私密或在来源书库内分享，可见评分计入作品均分与评分分布。
- 书评编辑器支持可视化编辑与 Markdown 源码模式；共享书评支持评论、回复、点赞和点赞者列表。
- 想法与书评支持上传图片：每条想法最多 9 张，每条书评最多 20 张，单张图片不超过 5 MiB。
- 互动通知可保留查看，支持未读计数、全部/未读筛选、全部标为已读与讨论预览；通知展示和跳转遵循当前访问权限。
- 归档中心提供可搜索的书籍列表、笔记类型筛选与阅读总览。单书页面支持查看阅读时长与进度、按章节或时间排序、按划线颜色或样式筛选、直接编辑笔记、批量导出或删除，以及开始/继续阅读。
- 他人主页展示读者昵称、头像及你当前有权查看的共享书评；自己的笔记与私密书评仍仅本人可见。
- 阅读汇总卡片新增本月阅读时长、阅读书籍数和阅读天数与上月同期的对比。

#### 变更

- 阅读器与归档中心采用一致的笔记详情和编辑交互，通知可直接打开对应的想法或书评讨论。
- 书库、设置、统计与笔记页面区分加载中、加载失败和空结果；临时刷新失败时保留已有内容并提供重试，失去访问权限后清除缓存内容。

#### 修复

- 阅读器、设置、统计与本人主页没有可返回的应用内页面时，返回书库，避免返回循环或跳出应用；退出归档中心时恢复进入前的书库筛选与滚动位置。
- 切换账户时不再复用其他账户缓存的设置。
- 外部存储连接列表加载失败时显示错误与重试入口，不再误显示为尚未配置连接。
- 阅读位置链接无法解析时明确提示位置不可用，不再表现为跳转成功。

#### 升级说明

- 升级前完整备份 `DATA_DIR`。迁移 0046–0051 随启动自动执行，不能原地撤销；降级需要一起恢复升级前的数据与对应旧版本。
- 升级后首次启动会自动将已有阅读进度文件导入数据库，之后的阅读进度统一保存在数据库中。
- 上传的想法/书评图片始终保存在本地，即使书籍文件使用远程存储也不例外。备份 `DATA_DIR` 时应包含这些文件；清理书籍缓存不会删除它们。

### [0.5.0] - 2026-10-11

#### 主要更新

- 接入 NAS 与对象存储：从 WebDAV 服务器和 S3 兼容服务浏览、批量导入 EPUB/TXT。
- 书籍文件可存放在远端，配合可设容量的本地缓存与后台归档，也能迁移已有书籍或还原到本地。
- AI 按阅读范围即时检索章节，无需单独建立索引，也不再持久化保存章节原文切片。

#### 新增

- 在设置中保存、测试多个 WebDAV 或 S3 兼容连接，再从上传弹窗浏览远端文件、批量导入 EPUB/TXT。
- 实例所有者可将书籍存储设为远端连接，并设置本地缓存容量。新书先保存在本地，再后台归档；未保留本地缓存的文件会在需要时取回，封面仍保存在本地。
- 存储仪表盘展示空间占用与传输进度，支持清理缓存、暂停或恢复已有书籍的迁移，以及还原到本地。切换存储前会检查连接和文件是否可用。

#### 变更

- AI 改为按需检索章节，在所选阅读范围与防剧透边界内返回原文引用。移除持久化切片与检索索引，同时取消阅读器中手动建立、清理索引的操作。

#### 修复

- TXT 章节识别支持更多带括号标题、卷/部/话/集/篇写法，以及前言、大结局、感言等特殊章节；正文完、第一回合、第一部分等正文行不再被误切成章节。内置层级预设同步更新，保留用户自己的修改。
- 切换账号时立即恢复缓存的阅读设置，避免字体偏好短暂重置。阅读偏好也在本机缓存，字体列表缓存五分钟。
- 应用内更新在 Windows 暂时锁定新解压文件时进行短暂重试，避免版本切换因此失败。

#### 升级说明

- 升级前完整备份 `DATA_DIR`。迁移 0042–0045 随启动自动执行，不能原地撤销；降级需要一起恢复升级前的数据与对应旧版本。
- 迁移 0042–0044 新增外部存储连接、文件存储分层与传输任务。使用远端存储时，请单独备份远端书籍文件：仅备份 `DATA_DIR` 不包含只存放在远端的文件。
- 迁移 0045 移除旧 AI 切片与检索索引。SQLite 可复用释放的空间，但数据库文件不一定自动缩小；如需收回这部分磁盘空间，可在升级成功后停机执行 `VACUUM;`，这不是升级的必需步骤。

### [0.4.4] - 2026-10-07

#### 主要更新

- 想法讨论区与全新侧边栏：公开想法支持评论、回复、点赞与点赞名单；阅读器新增侧边抽屉与居中弹窗双模式，支持 280–720 px 自由拖拽调宽、版心自适应避让与多种卡片样式。
- 结构化搜索表达式：书库搜索支持普通词与 `author:`、`tag:` 等精确条件自由组合，支持 `&`、`|`、`!` 逻辑运算与胶囊标签交互。
- 游客身份与数据库模型精简：彻底退场旧数据库游客账号与旧配置表，游客转为纯前端轻量会话，个人隐私与隐藏内容展示按本地账号完全隔离。
- 藏书防重提醒：上传文件与已有藏书内容一致时主动提示，明确确认后才会另存副本。

#### 新增

- 阅读想法长出讨论区：收藏过的共享书可发布公开想法，精确绑定来源书库与版本；支持评论、单层回复、点赞与点赞名单，删评论即整行删除、存活回复上提为顶级，不留占位。可见范围默认沿用上次发布成功的选择，发布前一律私密。
- 阅读器想法支持侧边抽屉与浮层弹窗双模式切换：侧边栏支持 280–720 px 拖拽调宽与阅读版心自适应避让，底部提供即时想法输入框，并支持多种卡片排版样式。
- 阅读器新增“显示书友想法”开关（多端同步，默认开）：只显示他人的想法标记，自己的想法永远可见。版本对不上时标记与跳转直接禁用，不会错位。
- 搜索支持把普通词和精确条件写进同一个表达式：`author:`、`series:`、`tag:`、`shelf:`、`category:`、`format:`、`status:`，可用 `&`、`|`、`!` 和括号组合。名称精确匹配；未知或格式错误的取值会标出要改的位置，而不是替换掉当前结果。
- 搜索框先对真实列表校验再生效：提示书库里已有的名称，每个条件显示为可单独移除的标签；改为按回车、点搜索按钮或输入停顿 300 毫秒才生效，不再逐字触发，退出搜索时恢复原来的筛选、页码和滚动位置。
- 上传文件与已有藏书内容一致时，先报出那本书的名字，等你点“继续上传”才会另存一份。

#### 变更

- “显示隐藏内容”按账号在当前浏览器中分别保存，首次默认关闭；刷新或再次登录时恢复上次选择，不跨设备同步。
- 退出登录或会话失效后立即收起私库隐藏内容，同时保留该账号的本机偏好；切换账号不继承前一个账号的选择，游客始终不能显示隐藏内容。
- 关闭显示时，若正在阅读隐藏的私库书籍，先保存待写入的阅读进度，再退出阅读；保存失败时保留阅读页面，方便重试。
- 实例所有者改为 `instance.ownerUserId` 指定的那一个账号；`owner`/`member` 每次请求实时派生，不再存进账号，账号也不再拥有 `guest` 角色。
- 匿名读者不再有数据库账号。`GET /api/v1/auth/me` 返回 `{ user: null, guest: true }`，游客的偏好与进度仍留在本机浏览器，个人数据、下载导出和一切修改都需要真实账号。

#### 修复

- 修复从想法详情或划线菜单搜索跨段落、多行空白的选中文本时无法命中正文的问题。
- 中文字体栈补齐 Windows 常用字名，同等设置下实际命中的物理字体可能变化；西文优先字体仍由西文字体打头、CJK 伴随补齐。
- AI“存为想法”在配置加载失败时显示加载或重试，不再点了没反应。
- 切换显示状态时同步清理列表、搜索、详情、最近阅读、书架、标签、标注和阅读统计等相关缓存，避免隐藏内容继续显示。
- 关闭显示后，隐藏私库书籍的链接不会复用此前包含隐藏内容的详情缓存；直接链接不会自动开启显示。
- 书库上下文栏与视图菜单的重置筛选改为图标按钮。
- 已结束的更新关闭即清理，入口刷新后恢复；中途取消不再把没走到的步骤标成完成；清理失败留窗重试，执行中关闭只隐藏、后台继续。
- 系统更新失败时，若快照来自其他版本、清单格式未知或缺少实例所有者，则拒绝回滚，保持当前数据库和待更新状态不动。

#### 升级说明

- 旧公共浏览器偏好不会迁移给任何账号；各账号首次默认关闭隐藏内容，需自行开启。
- 此开关只控制展示，不修改书籍、书架和标签的隐藏标记，也不改变共享库权限；显示偏好不作为解锁授权，本次不引入 PIN。
- 迁移 0040 清理旧游客身份、`users.role` 列和 `instance_settings` 表。它只执行一次，不能原地撤销，遇到无法识别的数据会停下而不是删除——请先完整冷备份 `DATA_DIR`，且不要用旧版本启动已迁移的数据库；同时会一次性关闭注册和游客访问，可由所有者重新开启。
- 迁移 0041 新增想法讨论表（`idea_comments`、`idea_likes`、`idea_comment_likes`）、想法来源列（`source_library_book_version_id`、`revision_id`、`edited_at`）与账号清理触发器。随启动自动执行，与 0040 一样不能原地撤销。
- 快照清单改为记录 `formatVersion: 2` 与 `instance` 行。旧快照仍可列出和删除，但只能回滚到它对应的那个版本。

### [0.4.3] - 2026-10-04

#### 主要更新

- 旧书库存储在后台清理：书籍、进度、笔记原样保留，先自动搬运一次，无需操作。
- 规则可导入导出：替换规则与目录预设支持 JSON 导入导出与批量删除。
- 书籍详情可就地改：一次只改一个字段，可从来源恢复，封面不用进大编辑框。
- 高危操作需输入名称：删库、转让书库、转让实例需输入准确名称。
- 通知重做：超过三条排队，重复合并，不再遮挡底部操作栏；弹窗保存失败改为行内报错。
- 书库导航重写：侧栏围绕当前书库重建，右侧目录支持搜索与批量操作；共享分类支持两级并显示子树数量。

#### 新增

- 两类规则的 JSON 导入导出：导入前预览，重名自动建议新名，导入项默认禁用，确认后再启用。
- 两类规则的批量删除：支持全选与已选计数。
- 目录预设支持拖拽排序，所见顺序即生效顺序。
- 详情单字段快编：右键标题、作者、丛书、出版社、日期、语言、ISBN、主题、简介等行，只改该字段。
- 逐字段与整单“从来源恢复”，恢复前说明值来自文件内、文件名推断还是共享版本。
- 详情封面内联编辑：右键封面直接换图/删图。
- GIF 头像：动图不合适的地方（如分享卡）用静态图；超大或损坏的 GIF 明确报错。
- 在读行显示带百分比的行内进度条。
- 书架/分类/标签的右侧目录：分组浏览、独立搜索、同样的选择模式，管理员可批量置顶/隐藏/删除并显示数量。
- 共享分类支持两级、私人书架保持平级：两级都可放作品，父级显示子树数量，视图菜单可开关“包含子分类”（默认开）。
- 分类可与一个标签组合筛选；发布改用两级目标选择器，改名加移动一次原子保存。

#### 变更

- 替换规则按生效顺序展示并带序号，分组只做展示标签。
- 删库、转让书库、转让实例需输入准确名称；失败留在框内可重试；中途切换书库不会串确认框。
- 详情里的阅读状态与书架标签：左键筛选，右键改值。
- 侧栏围绕当前书库重写：顶部固定品牌、书库切换与全部书籍，中部书架或分类面板加目录入口，底部统计/设置/账户；面板状态、展开与滚动位置按书库记住。
- 首页新增条件栏，只列出可单独移除的附加筛选（关键词、格式、阅读状态、作者、系列）。
- 通知最多同时显示三条，多余排队；重复通知原位更新不再堆叠，悬停或键盘聚焦可暂停。
- 通知浮于底部操作栏之上（批量操作栏、上传面板、弹窗底部、阅读器控件），切换账号清空通知。
- 书籍详情与追写弹窗的保存失败改为行内报错，部分保存明确标出，不再弹通知。
- 通知文案点名结果：目录显隐、回收站数量、已一致推送、补回规则数，以及置顶、版本删除、标注批量删除、字体上传、设置同步。
- 滚动条全应用变细并跟随主题，阅读器也一致。
- 占位封面重绘（书脊高光、哑光质感），深色配色重调，列表行用紧凑卡片尺寸。

#### 修复

- 恢复默认 AI 快捷指令后，不再把旧草稿写回去。
- 阅读统计不再跨馆重复计数，遇到已删书也能正常显示。
- `.dark` 深色切换恢复生效。

#### 升级说明

- 升级前请完整备份 `DATA_DIR`。迁移 0038–0039 自动执行。
- 旧存储清理不可原地撤销：回退需把数据库与 `files/` 快照一起恢复。

### [0.4.2] - 2026-10-03

#### 主要更新

- 字体可以分开选：阅读器与分享卡片都能单独挑一款中文字体，上传字体自动识别是否含中文，字体名中英本地化，默认阅读字体改为黑体
- 全文搜索重写，大书也能搜：结果上限并明确提示截断/失败，正则在后台线程匹配并带超时，目录搜索界面重做，Enter/Shift+Enter 直接跳转。
- 共享 pin 跟随所有内容写入，迁移 0037 一次修复落后的 pin；刚收藏的书卡不再误标「有更新」，共享书库写入后同步失效阅读器缓存。
- 个人标注墨水重绘（锥形笔画、随主题重绘），选中工具条与想法编辑器共用一套定位内核，AI 阅读范围简化为两档，未改名书签只显示一份干净摘录。

#### 新增

- 内容版本改为只保留最新：启动与定时清理会删除旧内容修订（书卡仍 pin 住的除外），并回收无引用的内容文件
- 所有内容写入在同一事务内把已收藏共享 pin 推到新版本（私人/共享重建目录、私人/目录元数据重置）；迁移 0037 把旧手动跟进时代遗留的落后 pin 一次推到最新；新收藏默认没有未读更新标记
- 共享书库重建目录/追写/推送后同步失效阅读器版本级缓存，进书不再闪旧目录
- 字体可以分开选：阅读器与分享卡片都能单独挑一款中文字体，西文主字体不再指望自己覆盖中文；上传字体自动识别是否含中文；字体名中英本地化
- 全文搜索重写：结果上限 2000 并明确提示截断/失败（正则超时、章节加载不全），正则在后台线程匹配，Enter/Shift+Enter 可直接跳转

#### 变更

- 默认阅读字体改为黑体；已有选择不受影响
- AI 阅读范围简化为两档（读到此处/全书），旧的"当前章节"存量回退默认
- 分享卡片作者行显示完整作者列表（不再只显示首作者）；摘录字号略收紧、行距放宽；标题加粗，章节变为小字弱化后缀
- 个人标注墨水重绘（虚线想法、钢笔感高亮随主题重绘）；笔记列表样式统一
- 选中工具条与想法编辑器共用一套定位内核；想法编辑器统一为紧凑单一样式（无小箭头）
- 目录搜索栏重做：常驻头部控件、全宽输入、键盘上下条跳转、常驻紧凑结果胶囊

#### 修复

- 目录切换章节时，卡在视口底边的当前章节也会被拉到上半部落点，不再只露个边
- 目录定位中途被滚轮/触摸打断时，直接落到目标位置，不再停在半道
- 跳章后 350ms 动量吸收期吞掉同次手势的残余滚轮，反向滚动、触屏或按键立即释放
- 未改名书签在笔记、复制与导出中只显示一份干净摘录（标题不再复读正文）；书签上下文对齐句首、优先段落收尾；自定义书签标题可清空恢复摘录
- 应用内更新失败后，可在更新弹窗中取消关闭，旧记录不再残留到下次更新。
- 把书拖到书架后，批量整理弹窗显示当前书架，不再是过期的未分类

#### 升级说明

- 升级前请完整备份 `DATA_DIR`。迁移 0037 自动执行（共享 pin 跟进修复，幂等）。

### [0.4.1] - 2026-10-02

#### 主要更新

- 共享书库成型：成员上传、带同步状态可推送的发布弹窗、直接追写与重建目录，收藏者有「有更新」标记与一次性提示。
- 书籍详情升级：字数与更新时间行、可展开可复制的元数据、文件名解析作者与版本标签。
- 阅读行为打磨：空格只暂停/继续播报不再翻页，TTS 面板改为暂停/继续加独立停止，分页模式支持拖选跨页与 `↑/↓` 翻页。
- 下载改为统一弹窗（格式/内容二选一，按用户记住选择）；书签上下文摘录改名不丢、可搜索。

#### 新增

- 书籍详情（私人与共享）新增字数行与按需显示的更新时间行；长元数据行内展开、可复制值点击复制，紧凑数字与日期悬停显示精确值。
- 文件名可解析出作者与版本标签（如精校版）；目录上传保留版本名。
- 目录菜单头部可点击跳转；收藏操作保留为不可用的已在书库中状态，不再隐藏。
- 元数据网格自动排满无空洞；折成两行的值字号略小。
- 共享书库新增成员上传开关：开启后，成员可上传新作品，并维护自己上传的版本。
- 发布弹窗新增「已发布书库」列表：展示本书已发布的书库与内容同步状态（内容同步 / 内容更新 / 书库已更新 / 内容已分叉）；仅「内容更新」时可推送更新。
- 共享书库版本支持直接追写内容与重建目录（仅 TXT）。
- 共享书库内容更新后，收藏者将在书籍详情与阅读器中看到「有更新」标记与更新提示，阅读后消失。
- 与私人书库藏书同源的共享版本直接显示为「已在书库中」，不再重复收藏。
- 连带隐藏的原因在各处保持一致：被书架、分类或标签隐藏时，操作入口置灰并注明原因。
- 下载改为统一弹窗：自选格式（EPUB/TXT）与内容（校订版/原文），成功后按用户记住选择；共享版本带版本标注；EPUB 源也可导出 TXT。
- 书签新增上下文摘录：改名保留正文，可搜索，复制与导出会带上。
- 分页模式支持鼠标拖选跨页（边缘停留翻页）；分页模式下 `↑/↓` 键翻页。

#### 变更

- 书籍详情更多菜单仅 TXT 显示；发布移至操作栏。
- 内容更新后打开即为最新，不再需要手动跟进。
- 空格键不再翻页：播报中按空格暂停或继续，其余场景仅开关阅读器栏，不会误启动播报。
- TTS 面板主按钮改为暂停/继续，并新增独立停止键；从面板开始播报时自动收起面板与顶栏。
- 新用户默认阅读排版更新（字号、行距、段距等）。
- 阅读器工具栏默认锁定。
- TXT 目录识别不再将「第X节」识别为章节。
- TXT 导出排版统一：中文段首空两格，标题/分隔符规则一致；两种格式都支持原文/校订版 TXT。
- 笔记按段落渲染，书签标题与正文分开显示，复制同时带两部分；标注导出转义 Markdown，CSV 新增书签上下文列。
- 删除用户确认文案不再声称共享书库内容不受影响。

#### 修复

- 源文件已丢失的书不再阻塞升级启动；它们记为迁移异常跳过，其余书正常迁移。
- 重开书籍时目录会定位到当前章节，不再停在上次记住的旧位置。
- 目录定位恢复侧栏滚动位置并自动展开折叠的祖先。
- 堆叠弹窗按 Esc 只关顶层；菜单点击不再触发父级拖拽。
- 损坏的 EPUB 导出报文件缺失而非格式不支持；纯图片书报无可导出文字。
- 阅读器侧栏切换不再闪烁；滚动位置在重排后保持。
- 退出登录后再次登录，阅读设置不再被重置时的默认值覆盖。
- 分页模式下，短章节首屏不再半空，跳转不再落到书首或跳章。
- 定时自动阅读按空格暂停后不再重头开始。
- 开源阅读发现页的登录与刷新入口改为长按书源名操作。
- 补回英文版目录上传提示缺失的文案。

#### 升级说明

- 升级前请完整备份 `DATA_DIR`。迁移 0032–0036 自动执行（成员上传、发布来源、更新提醒、书签上下文）。

### [0.4.0] - 2026-09-30

#### 主要更新

- 共享书库（在线书库）：每人保留私人书库，拥有者可创建共享书库，支持公开/密码/私密可见性、邀请码、管理员/成员角色、所有权转移，以及每个书库独立的分类/标签。
- 快照发布：拥有者或管理员把私人书籍发布到共享书库，原文不动；重复发布相同内容幂等返回。读者可收藏共享作品到私人书库，也可把收藏分叉为独立的个人版本，并在源更新后手动跟进。
- 目录阅读体验：共享作品可直接打开阅读，支持版本页签、默认版本排序、作品/版本元数据覆盖，以及按书库配置的访客可读。
- 可见性只对普通成员生效：隐藏作品、版本、分类或标签后，管理员仍可阅读、下载和收藏；卡片、列表与详情弹窗的隐藏标记保持一致。
- 共享书库回收站：仅拥有者可查看、恢复、清空和配置，每个书库独立的保留期与容量规则；管理员删除进入回收站，成员不可见。
- 令牌范围的外部接口 `/api/v1/ext`：六个端点各对应一个权限；访问令牌不再能调用 `/api/v1/**`。
- 开源阅读书源改为投影实时书库模型（私人＋已加入的共享书库），日期按用户时区渲染，章节带时间戳。
- 设置归属清理：书库主页与个人主页偏好改为按用户的服务端设置；阅读偏好统一从 `readingConfig` 解析，未填键按默认值回填。

#### 新增

- 共享书库、成员、邀请码、扫码/口令加入、所有权转移，以及 `allowUserCreateLibrary`/`allowUserUpload` 实例开关。
- 发布/收藏/分叉/跟进端点与共享契约；取消收藏时可选择同时清除个人阅读数据。
- 按用户存储的单书阅读设置（`PATCH /books/:id/reader-settings`）；旧版本元数据中的值首次读取时迁移。
- 多作者元数据：作者列表、首作者镜像与按作者筛选。
- 头像缩略图（256px WebP，按需生成，磁盘缓存）。
- 按书库的回收站设置与拥有者回收站界面；封面占位标题移到配图下方，无封面 EPUB 的解析结果缓存到版本。
- 外部接口（书库/书籍/详情/文件/上传/删除），支持 `updatedSince` 同步过滤，每个书库携带数量与分类体系。
- `users.timezone` 与服务端日期格式化；章节 `addedAt` 在追写与重建目录时保留。
- 批量隐藏/显示提升为选择栏顶层按钮；同一书库内切换筛选、搜索、排序与分页不再清空选择。
- 详情弹窗内可直接上传新版本（复用上传面板并自动选中）；共享卡片与列表行显示版本数徽标。
- 拥有者用户开通与账户删除界面（含名下书库保护）。

#### 变更

- 目录上传落到当前分类，私人上传落到当前书架；上传面板重写为待上传/进行中/已 settled 三态，并按书架报告重复。
- 隐藏取代下架文案（隐藏/显示）；作品与版本隐藏在任何版本数量下相互独立。
- 侧栏列出已加入的书库与各自的分类体系，支持排序、隐藏与重命名；显示隐藏开关移到视图菜单。
- 书源发现页按可浏览书库分组；版本标签走 kind 徽标；搜索支持 `scope=joined|private`。
- `PUT /settings` 合并已存的 library/profile 对象而不再逐字段枚举；访客排序/视图回退仅对访客生效；`ui` 去掉从未被读取的扁平阅读字段。
- 访问令牌权限表覆盖 `ext:*`；令牌 CORS 仍限定 `Bearer bd_...` 请求。
- 封面占位按稳定键哈希并随发布快照传递，私人与共享卡片同书同色。

#### 修复

- 相似推荐不再向非管理员泄露隐藏作品。
- 修复 `json_extract` 书籍元数据对象解析错误：书源详情重新显示出版社、丛书与 ISBN。
- 书架/分类/标签删除或隐藏后，过期筛选项在侧栏加载后自动清除；空筛选态提供清除筛选入口。
- 书籍变更后刷新书架/标签计数且不超范围失效。
- 日期显示统一走共享格式化器并固定语言。
- EPUB 页面背景在分页模式铺满页面，滚动模式下随正文绘制。
- 打开已被删除的共享作品时回到私人书库并提示，而不是停在原地。
- 笔记溢出按钳制测量并统一展开控件；书签卡片显示章节；笔记筛选修复。

#### 升级说明

- 升级前请完整备份 `DATA_DIR`。迁移 0018–0031 自动执行（共享书库、邀请、作品/版本元数据、默认版本、置顶、实例开关、时区、回收站设置）。
- 不兼容变更：访问令牌不再能调用 `/api/v1/**`；自动化客户端请授予 `ext:*` 权限并改用 `/api/v1/ext`。

### [0.3.8] - 2026-09-26

#### 主要更新

- 书签与想法标注在书库模型迁移后恢复完整内容：书签重新显示保存的摘录，想法保留颜色与样式。

#### 修复

- 面板内更新失败后重试改为追踪最新版本，不再重放过期目标；更新弹窗不再出现重复横幅与关闭按钮。
- 服务端下发的更新进度文案已本地化，不再透出英文。
- 书签改名可持久保存；书签/想法的读取返回已存的摘录、标题、颜色、样式与章节引用。

### [0.3.7] - 2026-09-26

#### 主要更新

- 私人书库的书籍存储与阅读数据已切换到带版本的书库模型，为后续多书库能力打基础；本版本尚不提供共享书坞。
- 应用内更新包在发布前检查生产依赖是否齐全，针对 0.3.6 更新包缺少模块导致的启动失败补上发布门槛。

#### 变更

- 登录改用可撤销的服务端会话，不再使用 JWT；升级后原有浏览器会话需要重新登录。
- 书库视图菜单将列数和每页数量归组，精简封面与卡片信息选项；书籍显示偏好集中在书库中，不再于设置页重复提供。
- 书籍卡片将非零阅读进度放在作者信息旁，简化已读完状态，并以封面上的紧凑标签显示回收站保留期；列表不再显示空书架占位。
- 想法、书摘分享、替换规则和确认窗口在阅读区内居中；已打开的侧页保持可见且可操作。

#### 修复

- 发布流程在上传前检查展开后的更新 ZIP 的模块引用，避免只在 pnpm 符号链接仓库中可解析的依赖导致新服务启动失败。
- 返回书库时自动列数不再短暂闪动，后台数据刷新也不再让整页变暗。
- 「关于」页面的复制反馈更清楚，深色主题样式保持一致。

#### 升级说明

- 升级前请停止容器并完整备份 `DATA_DIR`；此版本新增私人书库、阅读数据和会话表。旧 JWT 登录 Cookie 不会转换为新会话。
- 旧版本数据库在首次启动时自动把旧书籍数据迁入私人书库模型（幂等，中断后重启可继续）；已迁完的库直接跳过，全新安装不受影响。迁移被阻塞（如用户名冲突、Owner 不唯一）或校验失败时，服务器会明确报错并拒绝启动，而不是显示空书库，请凭备份恢复后按报错处理。

### [0.3.6] - 2026-09-26

#### 主要更新

- 书库网格和列表视图的批量选择行为保持一致，并提供更清晰的选择状态。

#### 变更

- `Ctrl+A`/`Command+A` 切换当前页的全选状态，同时保留其他页的选择；翻页时重置 Shift 范围选择锚点。
- 选择模式下隐藏会干扰书籍选择的卡片悬停操作。

#### 运维

- PR 和 main 分支 CI 现在覆盖容器内更新切换与回滚；发布前必须确认 tag 对应的提交已通过 CI。
- Docker Compose 默认使用随稳定版更新的 `latest` 镜像；需要固定版本时可通过 `BOOKDOCK_IMAGE` 指定。

### [0.3.5] - 2026-09-26

#### 主要更新

- 应用内更新现在显示各阶段的实际进度和可操作的脱敏诊断；重新打开「关于」或浏览器重连后仍可恢复任务状态。
- Legado 书源在 TLS 终止反向代理后也能正确生成 HTTPS 链接。

#### 新增

- 版本切换前可安全取消更新，服务端会清理临时文件，并明确显示旧版本仍在运行。
- 新增仅供开发环境使用的更新预览页，可在本地体验进度、失败、取消和页面重开场景。

#### 变更

- 更新诊断分别呈现连接、响应、下载、解压、校验、切换和启动健康检查结果，不再使用合成的总体百分比。
- Legado 书源、登录、导入、封面、章节和 EPUB 资源链接会识别精确的 `X-Forwarded-Proto: https`，并保留请求 Host。

### [0.3.4] - 2026-09-25

#### 主要更新

- 书库改为编号分页，提供紧凑的翻页控件、可选每页数量，以及重新整理的筛选和显示菜单。
- 阅读预设可调整章节标题的对齐、大小和间距；TXT 始终应用阅读排版设置，EPUB 仅在开启覆盖书籍排版时应用。
- 书籍封面使用缓存缩略图加载，并可在书籍详情中复制或下载原图。

#### 新增

- 书库分页支持直接输入页码、快捷键和跨较多页面时的快速跳转。
- 章节标题设置适用于生成的 TXT 标题，以及开启排版覆盖后与目录匹配的 EPUB 标题。
- 为新封面生成并缓存 WebP 缩略图，旧书封面则按需生成；书籍详情新增原图复制与下载操作。

#### 变更

- 书库以每页 24、48 或 96 本的方式加载，不再持续扩展虚拟列表；当前页保存在 URL 中，切换筛选条件时回到第一页。
- 书库视图菜单将筛选与显示选项分开，并集中管理封面外观；阅读器选中文本工具栏、提示浮层、侧栏抽屉和悬浮控件优化了外观与交互。
- 启动时恢复本地设置快照并同步查询缓存，减少设置加载期间书库状态的短暂变化。
- 深色阅读主题与当前书籍正文同步，界面文案与对比度也在中英文界面中得到调整。

#### 修复

- 阅读器启动或章节加载期间点击目录时，用户选择优先于已保存的进度并立即高亮；跳转失败时保留所选目录项以便重试。
- 双章节跨页显示时，以靠后的可见章节作为当前章节；切换到非连续滚动后不再残留相邻章节。
- 阅读器各侧栏面板在切换、重新挂载和刷新后保留各自的滚动位置；笔记按章节分组前会等待目录就绪。
- 应用阅读主题时保留 EPUB 原有背景图，生成的 TXT 章节可显示所选主题背景。
- 批量上传包含成功、重复和失败结果时，中英文提示都能准确描述各部分结果。

### [0.3.3] - 2026-09-23

#### 主要更新

- 管理员可在「关于」中检查并安装新版本；更新流程会自动创建快照、在重启后执行健康检查，失败时回滚到上一版本。
- 书架与标签侧栏支持多种排序和置顶，书库视图默认值也可以按用户保存。
- 访客访问由服务端强制为只读，阅读主题和过期会话恢复可以实时同步并稳定恢复。

#### 新增

- 应用内更新：支持读取发布元数据、校验校验和、创建数据库快照、由启动器执行健康检查，以及更新失败后的回滚。
- 书架/标签侧栏的五种排序：手动、名称、书籍数量、最近添加、最近更新，并支持按用户保存排序方向。
- 「关于」设置：显示运行时版本、发布链接、手动检查更新和可复制的诊断信息。
- 系统、浅色、深色三种阅读主题，并支持跟随操作系统主题实时变化。

#### 变更

- 书架与标签的成员变化时间由 SQLite 触发器维护；置顶项目在所有排序模式中优先显示，但不会改变成员变化时间。
- 书库排序与列表/网格视图默认值改为按用户保存；优先级为 URL 参数、服务端设置、旧版本地存储、内置默认值。
- 访客会话改为临时只读：阅读进度保存在浏览器本地，不可用操作会在界面隐藏并由服务端拒绝，访客不能下载完整 TXT 内容。
- 用户名输入会清理危险控制字符，唯一性检查按规范化后的大小写和全/半角形式处理；设置密码的接口最低要求 8 个字符，而登录仍只要求非空。
- 设置页统一使用共享卡片，阅读计时器控制移至统计页；发布工作流新增容器内更新/回滚验证。

#### 修复

- 过期会话恢复时会清理旧用户缓存并合并并发恢复请求，不再暴露受保护页面或产生重复跳转和错误提示。
- EPUB 分段读取会重试可恢复失败；缺失的书名/作者可从文件名补齐；访客和登录用户的阅读器/TTS 状态切换更加安全。

#### 升级说明

- 这是首个包含容器内更新器的版本。已有部署在使用应用内更新前，必须先正常执行一次 `docker compose pull`；请保留包含 `.jwt-secret` 的完整 `DATA_DIR` 备份。

### [0.3.2] - 2026-09-22

#### 主要更新

- 外部客户端现在可以使用按操作授权的访问令牌，并具备明确的权限、生命周期管理与安全的跨域分段读取能力。
- 阅读进度、目录边界、标注身份与字体回退在首次保存、重复章节标题、取消章节和特殊字符缺字场景下更加可靠。
- 认证状态切换与阅读器加载可以更干净地恢复，不再暴露受保护页面，也不会重复跳转或重复提示错误。

#### 新增

- 按操作授权的 `bd_` 访问令牌：哈希存储、过期、启用/禁用与删除、权限校验、令牌 CORS 和日志脱敏。
- 标注保存目录项的 `chapterHref`，并通过数据库迁移让重复章节标题在笔记、导出和 AI 想法中保持独立。
- 为系统字体、CDN 字体和上传字体补充 CJK 与符号字形回退。

#### 变更

- 令牌授权仅允许访问明确登记的操作；远程 EPUB 读取所需的 Range 响应头会被暴露，但不会增加带凭证的跨域访问面。
- 阅读进度缓存使用完整服务端响应，目录选择使用当前实际章节边界，标注分组与导出按稳定的章节 href 而不是显示标题处理。
- Web 认证重新校验期间隐藏受保护页面，抑制重复的 401 跳转，并让书籍操作提示明确指出受影响的书籍。

#### 修复

- 首次保存阅读进度后，即使原缓存是 `{ data: null }`，也不再丢失服务端已返回的完整进度记录。
- 当前实际目录会加载正确的章节边界；第一个实际章节仍不可取消，后续章节可以取消并正常提交。
- 重复章节标题不再合并标注，CJK 或符号缺字时也会回退到可用字体。

### [0.3.1] - 2026-09-20

#### 主要更新

- 优化阅读器启动与续读可靠性：EPUB 资源加载更并行、更充分利用缓存，慢网络状态不会黏住，失效的保存位置也能安全恢复。
- 阅读器标注、搜索跳转与媒体处理在重排、iframe 延迟布局、章节跳转和延迟媒体加载场景下更加稳定。
- 分享卡片会根据摘录长度自适应排版，分享编辑器改为单一的行内定制界面。

#### 新增

- 使用带版本命名空间的浏览器 IndexedDB 持久化 EPUB 原始章节文本，并按书籍限制 LRU 容量；同时补充有界的阅读器资源缓存。
- 阅读器初始化失败/缓慢加载、无效 CFI 的恢复提示，以及重试和从头开始控制；侧栏标签和阅读状态恢复也更加可靠。
- 延迟音视频的自适应占位、按媒体就绪状态显示的控件反馈，以及可重试的媒体错误状态。
- 当前搜索结果高亮、点替换后的精确跳转、稳定的章节追踪与更完善的替换管理界面。
- 为符合条件的 API 与静态响应启用 gzip/Brotli 压缩，同时保留 Range 与阅读器二进制资源语义。

#### 变更

- EPUB 加载会复用已知压缩包大小、限制 Range 入口读取、并行解析资源 URL，并将大型媒体移出初始正文渲染路径。
- 标注与书签定位保留元素边界 CFI，按数值阅读位置排序，并能跨 iframe/布局稳定阶段与标签页焦点切换保持有效。
- 分享卡片的字体、中文换行、页脚锚定、模板与定制控件全面调整；未分类书库视图仅在最后一本书因操作离开后才自动退出。
- 阅读器搜索范围映射识别块级边界与当前结果状态，不再把临时搜索高亮误当作标注。
- 测试与演示夹具不再依赖真实书名或私有样例元数据。

#### 修复

- CFI 边界落在元素容器上时，章节中部书签和标注不再错误折叠到章节开头。
- 跨段落搜索范围、延迟的覆盖层布局、重复媒体播放按钮、原生加载控件和媒体重试状态处理不再错乱。
- 保存的阅读位置在续读完成前不再被初始跳转到书首的进度写入覆盖。

### [0.3.0] - 2026-09-20

#### 主要更新

- 新增开源阅读（Legado）书源集成：书坞可将藏书作为书源接入开源阅读 APP，支持分类浏览与搜索、应用文本替换后的富文本章节、EPUB 插图与媒体同步音频/视频，并提供免登录的范围化访问凭证。
- 新增个人主页：阅读成就统计与「当前阅读」书架替代了设置中的账号区块；设置新增「集成」分区，并附后续集成路线图预览卡片。
- 补齐空间与命名治理：回收站容量上限（超限自动清理最早书籍）、实例级上传大小限制（仅管理员可设）、书名自动识别开关。
- 阅读器默认尊重书籍自身排版，EPUB 目录保留原生层级，阅读位置书签在版面变化后可稳定恢复。
- 批量操作提供逐项结果提示与失败项单独重试；全端统一使用共享弹窗与菜单组件，提示文案具体化。

#### 新增

- 开源阅读书源服务：书源清单、动态发现页（分组标题、排序选择器、书架与标签按钮，排序选择会保留）、搜索、书籍详情、含分卷识别的目录、章节正文、封面与书内媒体接口；设置「集成」分区含启用开关、访问方式（登录后使用/免登录访问）、包含插图与媒体开关、书源地址复制、一键导入与扫码导入、链接重新生成。
- 免登录访问凭证：每用户一条有效凭证（SHA-256 哈希用于鉴权，另存 AES-256-GCM 加密副本以便随时再次查看），以 `?key=` 参数编入生成的书源地址，可选 90 天 / 1 年 / 永久有效期；停用服务或切换访问方式时自动吊销。新增 `legado_access_keys` 表（迁移 0004）。
- 开源阅读内容以富文本（`<usehtml>`）呈现：EPUB 章节保留内联样式与段首缩进；书籍详情简介聚合内容简介与文件大小/原始文件名/添加与更新时间；搜索与发现列表携带分类、字数徽标与封面。
- 开启「包含插图与媒体」后，章节内嵌图片，媒体同步音频支持点按播放，视频调起开源阅读播放器；封面与媒体由带缓存、防路径穿越的资源路由提供。
- 个人主页：含头像、昵称与入驻天数的头部卡片，阅读成就统计卡，「当前阅读」续读书架，主页设置弹窗（模块展示与公开主页偏好，保存在本地）；头像/昵称/密码管理自设置迁入。
- 书名自动识别：上传与重置元数据时从文件名剥离噪声括号、作者后缀与站点尾巴，提取书名与作者；按用户启用，默认开启。
- 回收站容量上限（不限/1–5 GB）：超限时按删除时间从最早开始永久清理，在打开回收站与启动时检查。
- 仅管理员可设置的实例上传上限：设置界面提供 100 MB–5 GB 预设，服务端在 5 MiB–10 GiB 范围内校验，对上传与 TXT 追加强制生效；公开实例接口暴露实际上限值，未登录访客也能看到真实限制。
- 书库搜索扩展匹配格式、简介、丛书、主题、出版社、ISBN、标识符、来源、书架与标签名；新增按上传时间排序。
- 批量操作按动作分类提示结果，失败项可单独重试；书架移动部分失败会明确警告而不再看似成功。
- 设置「集成」分区以禁用态卡片预览规划中的连接能力（OPDS、KOReader 同步、WebDAV 与网盘）。
- 阅读位置书签改以规范化的 contentCfi 定位（自 anchorCfi 更名），在滚动/窗口缩放引发的重排后依然准确。

#### 变更

- 关闭「覆盖书籍排版」时，EPUB 保留自身行高、缩进、段距与对齐，不再注入覆盖样式；覆盖开关默认改为关闭。
- 连续滚动模式支持在章节边界吸附翻页（foliate-js 补丁 #44）；重新聚焦窗口的首次点击不再翻两页，且该防误触保护扩展覆盖更多浏览器聚焦场景。
- 上传面板与书籍详情重构为共享弹窗；添加阅读记录弹窗与分享卡片同样迁移到共享弹窗框架；重复上传会给出提醒而非静默成功。
- 所有危险操作确认统一迁移至增强版通用确认弹窗（背景虚化、焦点管理、情境警告）。
- 阅读器侧边菜单与取词栏统一到共享菜单组件行为；侧栏悬停展开区域不再与顶部工具条重叠。
- 全端提示文案具体化：删除/恢复/彻底删除、上传、批量与设置保存的提示都会点名受影响的书籍或具体失败原因；统计页改用加载骨架屏。
- 设置重组为「书库」与「上传」两组；顶部账号入口改为左键直接进入个人主页。
- 中文文案一致性梳理：应用名统一为「书坞」（含入驻天数与公开主页提示），统计与 WebDAV 卡片等硬编码文案接入本地化，元数据保存与阅读状态文案重述。
- 书签定位改用 CFI 范围相交判定；工具栏锁定解除后侧边栏恢复上次展开状态。
- EPUB 目录保留 NCX 与 EPUB3 原生嵌套层级，已入库旧书的章节层级在打开时惰性升级（升级不会改动书籍的更新时间）。
- AI 引用按 cfiRange 阅读顺序排列，多段引用的答案按书中先后呈现。

#### 修复

- 书库顶栏回收站容量提示此前渲染出残缺的警告原文与空数值，现改为简短上限标签加格式化容量。
- TXT 多卷合并不再因拼接偏移导致章节边界错位。
- 修复 TXT 规范化文本恢复时重复首章标题的问题；章节正文开头与章节标题重复的首行标题现会被去除。
- 单条损坏的正则替换规则不再导致 TXT 导出或开源阅读章节整体失败。
- 取词后高亮气泡不再残留或错位；书库侧栏「未分类」行在列表与网格两种形态下渲染正确。

### [0.2.4] - 2026-09-19

#### 主要更新

- 将原有正文变换模块重构为统一的文本替换功能，支持全局规则与书内点替换，贯通阅读器搜索、AI 可见正文与 TXT/EPUB 导出。
- 扩展阅读器媒体体验：支持拖拽进度条的媒体同步悬浮球、独立的图片查看器，以及延迟解压、贴合主题的内嵌视频。
- 全面完善回收站、上传与封面流程：保留期倒计时与回收站用户级总开关、更可靠的上传反馈，以及可持久化、可自选的占位封面配色。

#### 新增

- 媒体同步悬浮球，支持双色进度轨道、拖拽跳转、文本线索同步、SMIL 时间容错以及与 TTS 的互斥暂停；新增图片查看器与图片右键/长按菜单，支持缩放、拖移、保存和复制。
- 回收站用户级总开关：关闭时永久删除现有回收站内容，后续删除绕过回收站；回收站同时新增删除天数与清理倒计时、总大小与清空可释放空间、按删除时间服务端排序，以及列表视图对齐。
- 上传支持单条重试、中途关闭后可继续、按服务端错误码本地化的行内错误，并展示只读的实例上传大小上限（`uploadMaxBytes`）用于客户端预检。
- 占位封面配色可在编辑弹窗的封面浮层中钉选；默认配色改为按不可变的书籍 id 哈希，改名不再变色；书库列表接口以轻量字段透出钉选值。
- 书籍详情展示可复制的原始上传文件名，书库列表响应附带全部匹配书籍的总大小。

#### 变更

- 正文变换升级为文本替换：规则支持全局/按书作用域、模式与点位匹配类型、按书启用覆盖、带隔离执行的正则校验、管理对话框，以及保留旧变换数据的迁移。
- 内嵌媒体改为正文呈现后再解压，视频获得贴合主题的卡片式外框与点击播放，并规范化旧式封面浮动与 0em 表格样式，避免多栏分页溢出或塌陷。
- 重复上传会将所选标签合并进已有书籍但不再静默移动书架，并明确提示"已存在"结果。
- 提升切书场景下阅读器生命周期稳定性（加载、导航、缓存内容、目录状态、书签锚点）；已开始阅读但无进度的书籍显示明确的 0% 进度条。
- 回收站开关关闭时，删除确认与提示文案切换为永久删除语义。

#### 修复

- 修复书架和标签侧边栏计数包含已回收书籍的问题。
- 修复上传面板在拖放松开后意外关闭（Chrome 多余的 `dragleave`）、重新打开时残留已完成条目，以及拖入时高亮对比过强闪烁的问题。
- 修复跳转至以高图开头的章节时目录与页眉标题不同步的问题（可视范围计算纳入跨越视口的替换元素）。

### [0.2.3] - 2026-09-16

#### 主要更新

- 完善内置阅读器基线和书籍导入链路，改进 EPUB 兼容性、元数据提取、TXT 规范化以及 TXT 派生文件处理。
- 扩展 TXT 工作流，支持按章节追加内容、自动预测续接起点、按书自定义目录规则和即时预览。
- 延续书库、书籍详情、设置和响应式界面优化，并提升阅读器滚动稳定性与元数据编辑体验。

#### 新增

- 支持上传文件或粘贴文本追加 TXT 内容，提供基于重复内容的章节预览、追加起点选择、进度比例调整以及保存后的阅读器缓存失效。
- 支持按书预览目录和配置专属规则，包括从模板复制、手动测试正则、层级感知的章节边界以及取消误判的分章边界。
- 增加 TXT 解析与追加、目录评分和迁移、书籍元数据、阅读器连续滚动及界面更新的回归测试。

#### 变更

- 改进 TXT 分章：压平未命中的中间层级，保留被排除的前置正文，并让 AI 检索复用合并后的章节范围。
- 优化内置目录规则，并迁移旧版种子顺序和定义，同时保留用户自定义规则数据。
- 更新阅读器连续滚动加载和布局补偿，覆盖触控续接、向后缓冲恢复以及字体/图片延迟撑高。
- 优化书籍封面、元数据渐进展开、归类控件、账户管理、阅读数据设置、回收站设置以及中英文文案。

#### 修复

- 修复目录父级规则未命中时，普通 TXT 章节被错误嵌套的问题。
- 追加 TXT 内容时保留既有阅读位置和标注，仅重建派生 EPUB，并按新篇幅比例调整阅读进度。
- 减少连续滚动向前插入章节或章节首次布局后继续增高时的位置跳动。

### [0.2.2] - 2026-09-14

#### 主要更新

- 新增滚动阅读模式下的自动阅读，支持平滑滚动、定时翻页、速度调节、暂停/继续、进度显示以及与 TTS 的协作。
- 改进连卷滚动加载和导航稳定性，减少相邻章节加载或跨缓冲区导航时的位置跳动。
- 延续阅读器和书库界面优化，改进响应式布局、触控操作、主题表面、弹层以及空状态和错误状态。

#### 新增

- 自动阅读会话，支持选区感知暂停、手动导航重定位以及独立的进度提示。
- 阅读器笔记面板支持批量删除标注。

#### 变更

- 优化既有目录、搜索、笔记、标注导出、阅读记录和统计界面，包括长笔记展开、批量选择控件、导出预览以及时长/字数本地化显示。
- 优化既有书籍详情、封面编辑、书库选择、设置编辑模式以及模态框/弹出菜单定位的呈现。
- 改进目录文本转换与主题搜索高亮同步，并修正指针、键盘和 iframe 场景下的弹层关闭与选区生命周期。
- 更新中英文文案和阅读器视觉变量。

#### 修复

- 修复相邻章节加载和向后导航过程中的连卷滚动跳动与缓冲竞争问题。

### [0.2.1] - 2026-09-11

#### 主要更新

- 扩展阅读工作区，完善 AI 对话、标注与分享、语音朗读、正文变换和无缝连卷滚动。
- 改进书库和设置管理，加入响应式展示、标签排序、可编辑目录规则、统一字体管理以及更清晰的可恢复反馈。
- 加强自托管用户的账户校验和登录失败保护。

#### 新增

- 阅读助手支持选中文本、选中段落和章节上下文槽位，并加入章节引用 chips、持久化对话、旧历史保护和共享请求契约。
- 支持从引用选区发起 AI 对话，完善段落级选区处理、阅读器字体传递、引用与想法预览，以及标注/分享长度限制和操作顺序。
- 稳定浏览器系统朗读，支持指定声音语言和延迟声音列表刷新；新增带超时、取消、帧解析、顺序收集和共享契约的同源鉴权 Edge TTS 网关。
- 新增 AI/TTS Provider 品牌资源和设置图标，并支持 LM Studio 识别。
- 新增无缝连卷滚动，支持按视口加载相邻章节、预留高度、边界滚轮意图、保留占位和远处视图虚拟化。
- 统一跨文本节点的 point patch 范围解析，并让 Web 与 server TXT 导出支持跨文本运行的替换。
- 支持标签自定义排序，以及标签和书架的同用户重名保护。
- 支持内置目录规则稳定来源标识、缺失规则恢复，以及按可见行顺序确定层级的目录模式编辑器。
- 合并系统字体、内置字体和上传字体的统一目录，支持按用户控制可见性、显示名称、顺序和上传字体作用域。
- 通过 `AUTH_RPM` 配置登录失败限流，统一账户凭据和用户自建名称的校验限制，并加入页面内错误、类型化临时通知和应用根级错误边界。

#### 变更

- 改进窄屏阅读器展示和导航，统一触控交互、选区生命周期、历史导航、页面标题、主题图标、统计和设置列表编辑体验。
- 优化书籍详情、封面编辑、上下文菜单、书架/标签计数、空状态、筛选器、响应式书库样式、设置同步和移动端行布局。
- 改进正文变换、TXT 导出、搜索/标注、分享模板、引用操作，以及阅读流程中的用户可见文本一致性。
- 优化阅读助手控件、上下文处理、模型选择、恢复会话和 Provider 行为，不暴露密钥或隐藏执行细节。

#### 修复

- 相邻章节加载或 iframe 延迟布局展开时保持连卷滚动位置；忽略无变化的锚点重算和无效临时 fraction，避免加载新章节时跳回当前章开头。
- 修复远处连卷章节虚拟化和恢复过程中的视图/占位几何冲突。
- 编辑书籍简介时保留开头空白和换行，同时仍将纯空白内容视为空值。

### [0.2.0] - 2026-09-08

#### 主要更新

- 将 Web 阅读器扩展为更完整的阅读工作区，改进移动端书库和阅读器布局。
- 新增受限的只读 AI 阅读流程，支持 Provider 配置、检索、引用、持久化历史、重试和取消。
- 完成 Web TTS 基础能力，支持转换后文本、章节和选中文本播放、声音与语速控制、句子高亮、章节续播和用户自有语音服务。

#### 新增

- 使用现有书籍元数据进行作者和系列导航。
- 支持将标注导出为 Markdown、纯文本和 CSV，支持复制以及可逆的笔记排序。
- 使用现有阅读器引擎支持 EPUB 脚注。
- 新增带请求上下文的结构化服务器请求日志，便于排查自托管问题。
- 新增受限章节阅读、词法检索、引用、持久化线程，以及刷新或 SSE 断开后的可见检查点恢复。

#### 变更

- 改进响应式布局、触控操作、阅读器导航和书库整理流程。
- 扩展阅读器 AI 设置和助手控制，同时确保 Provider 密钥保留在服务器端。
- 强化 AI 工具执行和生成流程，包括重试、取消、所有权检查和有界诊断信息。

#### 运维

- 将 server、Web 和 shared package 的版本统一为 `0.2.0`。
- 围绕持久化 `DATA_DIR` 和 `/api/v1/health` 健康检查完善单容器 Docker 部署。
- 用 0.2.0 发布所需的全新数据库 baseline 替代历史迁移链。

#### 升级说明

- 0.2.0 的数据库 baseline 不提供从 0.1.0 自动升级的路径。
- 变更部署前，请对完整的 `DATA_DIR` 做冷备份，包括隐藏的 `.jwt-secret` 文件。
- 本版本不包含应用内备份中心或在线恢复功能。

## [0.1.0] - Historical

The initial published version of Bookdock. This entry is retrospective because the 0.1.0 release predates the structured changelog.

### 中文

Bookdock 的首次发布版本。本条目为历史补录，因为 0.1.0 发布时还没有维护结构化 changelog。
