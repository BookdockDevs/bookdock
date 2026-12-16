# Bookdock Product Context

Bookdock combines an e-book client with a self-hosted library server. This context defines canonical product language so the same concept is named consistently across books, sources, reading, settings and authentication.

## Client, Books and Sources

**Library source**:
The authority that stores and reads a library's books and personal records: the device vault or a Bookdock Server library. A book carries its source; the source is an attribute of the book, not something the client switches into.
_Avoid_: library mode, local mode, remote mode, treating a connection as the identity of a book.

**Device library**:
The books, metadata and personal reading records held in a browser vault or the native app’s device store. A device book can still use connected services.
_Avoid_: offline mode, simplified reader, local mode.

**Server library**:
The books and authorized reading records held by a Bookdock Server instance. The same client surface presents them.
_Avoid_: remote mode.

**Unified library**:
The single bookshelf that lists device books and server books together. A source filter narrows the list; it never switches the client into another presentation. Device and server copies of the same book remain independent records; crossing between them requires an explicit user action.
_Avoid_: merged library, source switch, automatic association, treating a migration or a cache as a third source.

**Book upload migration**:
An explicit per-book action that moves a device book into the signed-in user's private server library. The server creates a new book from the device copy in one bounded transaction. Remove the device copy only after confirmed migration of the unchanged source. A duplicate file alone is not proof of migration. It is not a merge, a two-way sync, or a background association; active or unsettled reading timers block the action.
_Avoid_: synchronization, mirroring, automatic upload.

**Full-book cache**:
A removable device-resident copy of a readable server book's content, cover, structure and baseline personal records. Its purpose is fast local rendering and offline reading/writing. The server book remains the only authoritative record; a cache never becomes a second book in the unified library.
_Avoid_: device book, local copy as a new library record, offline mode.

**Offline write queue**:
Personal reading progress, annotation edits and timed captures recorded while a cached server book is offline. They are replayed against the server automatically on reconnection or returning to the page, with queued state retained until the replay succeeds.
_Avoid_: claiming offline writes are immediately durable on the server.

**Archive deletion scope**:
The `all`, `time`, or `notes` extent of a user's personal archive cleanup for one book. `time` clears sessions, completions, statistics and coverage; `notes` clears highlights, bookmarks, ideas and reviews; `all` clears both. Book files, reading position and read status are never touched.
_Avoid_: deleting the book, treating a scope as a filter for export only.

**Connected service**:
A configured network capability used by the client independently of its active library source. Availability, credentials and permission belong to that service, not to the choice of local or remote library.
_Avoid_: assuming all network services belong to the server library.

**Offline availability**:
The ability to use a particular capability without a network connection. It is distinct from where library data is stored: offline reading requires local publication bytes and an available reader. [Web startup](docs/architecture/device.md#offline-startup) also depends on the installed shell and access state. A [native cache](docs/architecture/native.md#native-offline-reading-and-write-receipts) remains scoped to its original account and permissions.
_Avoid_: reading the device library as a promise of offline availability, or assuming every server book is offline-ready.

## Reading History

**Archive time scope**:
The selected calendar period or day shared by archive metrics, participating books and note details. Notes belong to their creation day in the viewing timezone; reading belongs to the dates recorded with its reading facts.

**Participating book**:
A distinct book version with reading time or a live note in the archive time scope. A book with notes alone is not a book read during that scope.

**Reading archive**:
A user's durable history for a particular book version, independent of whether the original book remains available.
_Avoid_: treating a source file as the owner of personal history.

**Completion milestone**:
A dated record (`reading_completions`) marking when the reader finished a book version, decoupled from reading sessions and `read_status`. Marking a book as finished logs a completion date (deduplicated per day); switching status away from finished or removing the source book preserves historical completions.
_Avoid_: reading round (retired in v0.8.16), tying completion history to a single session or current status.

**Reading session**:
One automatic, manually timed or retroactively declared reading entry for a book version. Its elapsed clock span can include pauses, while its effective reading time excludes them.
_Avoid_: completion milestone when referring to a timed activity.

**Read coverage**:
The union of content ranges actually recorded as read for a book version, independent of the current restore position and repeat reading volume.
_Avoid_: current progress when referring to coverage.

**Source unavailable**:
The state of a retained archive whose original book can no longer be read. The personal notes, reviews and reading facts remain available; only the original text and its position are gone.
_Avoid_: reporting a lost source as an error, or hiding the retained content with it.

**Personal cleanup**:
The owner's decision to erase their own reading records, notes and reviews for one removed book. It applies to that owner only, and it is remembered while the book sits in the trash.
_Avoid_: deleting the book, or clearing another reader's data.

**Reading fact**:

A user-owned session, recorded time fragment, recorded local-date attribution,
completion milestone, historical word/revision basis, or retained date-only legacy
entry. Facts are never replaced by a statistic; edits remove the old fact's
derived contribution before applying the new fact.

**Reading projection**:

A rebuildable, versioned summary derived from the reading facts for one user
and book version. A projection may be stale or unavailable; that state is not
the same as a numeric zero.

**Reading contribution**:

The smallest derived time/word contribution attributable to one fact and one
recorded local date/hour. A date-only historical fact has a date contribution
but no fabricated hour contribution.

**Content basis**:

The fixed revision identity and word-count basis used to interpret a coverage
projection. The latest revision is only a candidate basis; it does not replace
the revision recorded with a historical fact.

## User Feedback

**Notification**:
A user-visible explanation of an operation or system state. A notification may be transient, inline, or attached to a longer-running task.
_Avoid_: treating every notification as a toast.

**Toast**:
A transient, global notification shown near the edge of the current page for a completed action or an immediately actionable problem.
_Avoid_: using a toast as the only status for page-loading failures or long-running work.

**Inline error**:
A persistent error state rendered beside the page, panel, or field whose content failed to load or validate.
_Avoid_: hiding a recoverable page error in a disappearing toast.

**Task status**:
The persistent progress and final outcome of work that may outlive the initiating interaction, such as an upload or index build.
_Avoid_: representing ongoing progress with repeated toasts.

## Book Content and Revisions

**Content revision**:
An immutable version of a book's stored content and structure. A shared BookVersion can advance while each reader independently acknowledges the new revision.
_Avoid_: current file when referring to historical revision content.

**Revision map**:
A conservative correspondence between unchanged locations in two content revisions. It can relocate a position or project coverage only where the source and target correspondence is unique.
_Avoid_: percentage migration when referring to position mapping.

**Current reading position**:
A reader's restorable location in a specific content revision. If its location cannot be mapped to the current revision, it is unavailable even while its old revision and historical progress remain recorded.
_Avoid_: reading history.

**Reading coverage projection**:
The portion of current book content that can be attributed to preserved read coverage from earlier revisions. New or rewritten text is not covered unless it was read after that revision.
_Avoid_: historical reading fact.

## Books and Table of Contents

**Library search expression**:
A query combining ordinary library search terms and exact metadata or classification conditions within one library. It never changes which library content the reader is permitted to see.
_Avoid_: full-text search when referring to library metadata search.

**TOC rule**:
A user-configurable preset that determines how TXT content is recognized and organized into volumes, chapters, and sections in the table of contents.
_Avoid_: chapter rule when referring to the complete table-of-contents structure.

**Built-in rule**:
A rule supplied by Bookdock that users may edit or delete. “Built-in” describes the rule’s origin, not whether its contents are immutable.
_Avoid_: system rule.

**Custom rule**:
A rule created by the user rather than supplied by Bookdock.
_Avoid_: user rule when the distinction from a built-in rule matters.

**Restore defaults**:
An action that restores missing built-in rules or resets recoverable built-in configuration to the product defaults. Unless stated otherwise, it does not affect custom rules.
_Avoid_: reset all rules.

**Automatic chaptering**:
The selection of the most suitable enabled TOC rule based on the book’s content. It is not a fixed rule selected by the user.
_Avoid_: automatic rule selection when describing the resulting chapter structure.

**Rechaptering**:
Regenerating a book’s table of contents after the user explicitly switches its TOC rule. The book content remains unchanged, but the reading position may need to be relocated when chapter boundaries change.
_Avoid_: reparsing when the user-facing result is a new chapter structure.

**Prologue**:
A chapter explicitly labeled “Prologue,” or preliminary content before the first TOC title that has not yet been assigned to another chapter. It is not present in every book.
_Avoid_: assuming every book has a prologue.

## Dictionaries and Rules

**Dictionary rule**:
A user-managed dictionary configuration used to look up a selected word or short phrase. It is either an MDX file dictionary or a versioned online/external rule; personal rules belong to the active library (standalone device or signed-in account).
_Avoid_: treating MDX files as the only dictionary kind.

**Online dictionary rule**:
A versioned rule that requests a configured source and extracts definitions with CSS selectors or JSON dot paths. Server execution enforces public HTTPS, verified addresses, no redirects, restricted headers, bounded responses and rate limits; a signed-in owner may opt a personal online rule into server-proxied lookup.
_Avoid_: assuming every online lookup runs on the server or that a personal rule is shared.

**External dictionary rule**:
A versioned rule that returns only a URL template for an explicit user click. The client substitutes the selected word locally and never sends it to Bookdock automatically.
_Avoid_: treating an external link as a server lookup or automatic navigation.

**Dictionary preset**:
A built-in dictionary template with a stable preset ID, supplied with Web, Server and iOS. Built-in presets are installed once as disabled personal copies when a device or account library is first read; restore appends only missing presets without overwriting existing copies or renewing consent.
_Avoid_: immutable built-in dictionary, or seeding presets enabled.

**Dictionary rule revision**:
Every edit to a device or account rule creates a new revision. Shared online rules keep the creator's enabled choice, while other users must explicitly enable each new revision; lookup requests carry the selected revision so stale selections are rejected. Imported rules start disabled.
_Avoid_: carrying an old enabled choice onto a new shared revision or omitting revision from lookups.

**Device rule library**:
The standalone browser-local library of TOC rules, text replacement rules and dictionary rules that exists without a signed-in account. It is never silently merged into or written to an account library; portable JSON files are the explicit transfer path, and account snapshots stay read-only.
_Avoid_: treating a signed-in account library as the standalone library or queueing account configuration writes.

**Account rule snapshot**:
A read-only local snapshot of a signed-in account's rule library keyed by origin, account and rule kind. It is used only after a transport failure; an authorization failure clears it, and it never falls back to anonymous rules or accepts queued writes.
_Avoid_: using a snapshot as an offline account write queue.

**Dictionary server proxy**:
A device-local preference, keyed by origin and account, that allows the server to fetch a personal online rule on the owner's behalf. It is stored outside portable rule files, defaults off for general hosts but applies to the known non-CORS dictionary hosts unless explicitly overridden, and is unavailable when signed out or offline.
_Avoid_: writing the proxy preference into rule files or applying it to shared rules.

## Library Concepts

**Work and book version**:
A shared work groups editions under one catalog entry. A book version identifies a particular edition; a content revision identifies a state of that version, not another edition.

**Category, tag and shelf**:
A category is a path of up to two names. Tags are independent labels. Both belong to the private entry or shared work. A shelf is a separate, private grouping that can exist while empty. See [classification rules](docs/architecture/catalog.md#book-classification-and-shelves).

**Private A entry**:
A book entry in the user's private library whose content is owned and editable by that user. It is the only private-library entry that may be published to a shared library in the current capability.
_Avoid_: treating every private-library card as an A entry; a collected B and a localized C have different ownership semantics.

**Publish snapshot**:
An action that publishes the current content of a private A entry into a shared library while keeping the private entry. The shared entry is an independent content version with the same underlying file content; later changes or deletion of the private entry do not change or remove the shared entry.
_Avoid_: transfer, move, or synchronization when describing this action.

**Shared content source**:
The content version owned by a shared library itself. It is not a private B reference: its source-library identity is empty, and another user may read it or collect it as a B into their private library.
_Avoid_: calling a shared library's own content a B entry.

**Cover-palette identity**:
The stable key used to derive an automatic placeholder-cover color. It begins as the immutable book-version identity and is carried into a published snapshot so the same coverless book keeps its default color across the private and shared cards. It is separate from a user-pinned `coverPaletteId`.

## Reader Concepts

**Note**:
Use 笔记 in Chinese reader-facing text. Keep existing technical names such as `annotation` in API contracts and storage.

**Collected B entry**:
A private-library reference bound to exactly one shared-library listing and content version. Collecting the same version elsewhere does not replace its source.

**Public idea**:
An author's thought visible to readers currently permitted to read its bound source listing and version. Public does not mean visible outside that source library.
_Avoid_: member-only idea or globally public idea.

**Private idea**:
An author's thought whose content and discussion are accessible only to that author.

**Idea discussion**:
Comments, replies and likes attached to an idea, inheriting that idea's visibility and source permissions. Replies appear beneath a top-level comment even when addressed to another reply.

**EPUB format**:
The e-book format that packages a book’s metadata, table of contents, and content resources. It is not a renderer and does not define how pages are laid out.
_Avoid_: using EPUB to mean the reading engine.

**Reading core**:
The general reading capability that loads book content and lays chapters out as readable pages. It includes the format-specific parsing, resource loading, pagination, fixed-layout handling, and chapter navigation needed to read a book.
_Avoid_: using engine as a separate architectural layer.

**Engine**:
A user-facing shorthand for the reading core, not a separate product concept.
_Avoid_: treating the engine and reading core as two different systems.

**Closed scrolling**:
The reading setting in which scrolling stays within the current chapter. Moving to another chapter requires explicit navigation, such as the TOC, progress bar, chapter controls, or left/right keyboard navigation.
_Avoid_: continuous scrolling.

**Chapter-boundary scrolling**:
The reading setting in which chapters remain separate while scrolling. Reaching a chapter boundary stops at that boundary first; another deliberate movement in the same direction changes to the next or previous chapter.
_Avoid_: chapter jumping when describing the scrolling behavior.

**Long-form scrolling**:
The continuous reading setting in which later chapters are loaded and appended while reading forward. Scrolling backward is for revisiting already loaded content and must not endlessly append history or destabilize the reading position.
_Avoid_: infinite scroll when the behavior is limited to book content.

**Viewport scrolling**:
The behavior of vertical arrow keys in a scrolling reading mode: each press moves approximately one viewport with a small overlap, while left and right arrows remain chapter navigation controls.
_Avoid_: treating left and right arrows as ordinary iframe scrolling.

## Instance Identity

**User**:
A real account that owns personal reading data and preferences.
_Avoid_: Guest account for an anonymous visitor.

**Guest**:
An anonymous reader admitted by the instance guest-access policy; guest preferences and progress belong to the local device.
_Avoid_: shared anonymous User.

**Instance Owner**:
The one real account responsible for the deployment and its configuration. Shared-library ownership and membership are separate responsibilities.
_Avoid_: global user role as an independent source of ownership.


**Trashed book**:
A book reversibly removed from the active library while its content and records remain available for restoration.

**Removed publication**:
A book whose content is no longer available, while retained personal records can still be maintained. It is distinct from a book awaiting restoration in trash.
