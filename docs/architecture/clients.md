# Web navigation and data flow

Route state identifies the view. Query caches hold server projections. Local preferences and editable drafts have independent lifetimes.

[Architecture](../architecture.md) · [Developer guide](../README.md)

## Catalog home projection

The authenticated catalog-home read returns one account-scoped snapshot for the default private shelf. It includes the session and instance facts, first page, private taxonomy, recently read books and the reading settings needed at startup. Clients can merge device books locally. Filtered lists and management continue to use the normal catalog commands. Notifications, statistics and the native catalog journal refresh independently. A snapshot can paint the shelf but cannot authorize reading a shared publication.

## Request scheduling and write receipts

These are the target responsibilities for request paths. Verify each adapter before relying on scheduling, cancellation or receipt support, especially for streams and independent clients.

1. **Unified Client Request Scheduling**
   - Scheduled requests use three priority tiers: `foreground` (auth/session guards, active opening, foreground reader chapters and visible images), `interactive` (search, filter, pagination, detail inspection, user-triggered actions), and `background` (prefetching, polling, offline outbox replay, utility discovery).
   - A shared concurrency budget limits simultaneous connections per origin and suppresses or defers `background` dispatches while `foreground` work is active. Leaving a page, switching books, or changing query inputs aborts unconsumed `AbortSignal` consumers and drops queued background work.
   - Concurrent identical `GET` reads share one in-flight waiter (promoting its priority if a `foreground` consumer joins). Interactive reads use bounded timeouts and transient-error backoff; writes never blindly retry non-idempotent mutations and preserve explicit `requestId` idempotency, version conflict detection, and outbox receipts; streams and jobs enforce explicit cancellation.
   - Web (`api/request-scheduler.ts` + `ReaderContentScheduler`), E Ink (lightweight bounded scheduler), and iOS (`URLSession`/actor task scheduler) implement the same priority, cancellation, and dedupe semantics tailored to each host.

2. **View Projections and Cross-Surface Reuse**
   - Default private home (`/api/v1/catalog/home`), shared library catalog (`/api/v1/libraries/:id/books`), read-only book detail, reader opening (`/api/v1/books/:id/reader/open`), archive overview, and single-book notes expose server-projected responses where authorization, filtering, sorting, and pagination happen on the server.
   - Edit-only inputs (full category trees, tag pools, device taxonomy lists, review/note composer context) are deferred until the user explicitly enters an editing flow.
   - Reuse across list → detail → prefetch → reader open is strictly scoped by `(origin/instance, accountScope, bookId, revisionId)`. A shared-library list card or detail projection may seed UI metadata but never authorizes offline/automatic-cache reading without a valid online grant for the current account and revision.

3. **Write Receipts and Targeted Cache Calibration**
   - Mutations for reading progress, annotations/ideas, bookmarks, catalog organization (shelves/categories/tags/visibility), and book/work metadata return structured server-confirmed write receipts carrying the authoritative entity state and server revision/timestamp baseline.
   - Clients apply write receipts directly to active query caches (updating matching detail entries, visible list rows, and outbox baselines) and only trigger targeted refetches when pagination boundaries or server-computed aggregates cannot be derived locally—replacing broad prefix `invalidateQueries` calls.
   - Conflict (`409` / revision mismatch) and offline replay receipts calibrate local baselines without clobbering the user's open reading position or discarding unacknowledged edits.

4. **Dual-Source Domain Repositories**
   - `CatalogRepository`, `ReaderRepository`, and `ArchiveRepository` encapsulate `ClientBookRef` authority dispatch, Device Vault + Server merging, offline cache fallback, and uniform error semantics behind shared domain contracts (`@bookdock/shared`).
   - Intra-app navigation from library lists and archive rows passes `ClientBookRef` directly to avoid redundant probing; direct URL/deep-link entries delegate source probing to the repository rather than UI components.
   - Legacy per-page/per-hook source probing and ad-hoc merge logic are removed as callers migrate to the repositories. Compatibility with older servers without projection/receipt fields is isolated at the repository/protocol adapter boundary.

## State conventions
- **Server state**: [TanStack Query hooks](../../apps/web/src/api/hooks).
- **Client state** (per-book, auth, UI prefs): Zustand stores in `stores/`.
- **URL state** (searchParams, pagination, filters): TanStack Router searchParams schema.
- **Library pagination**: the home library keeps its one-based page in the URL, fetches configurable page batches (24/48/96 books, default 24) through `useBooks`, and renders the current page in ordinary grid/list containers. Changing a library filter resets to page one and clears the selection; page navigation preserves selections from other pages. The numbered page capsule supports adjacent navigation, faster travel across page ranges, and direct page entry from the active page or `g` shortcut; page size is a device-local display preference.
- Never put API data in Zustand — Query cache is the single source of truth.
- Library navigation may persist a small, versioned, expiring browser snapshot of library, shelf, tag, and category IDs and display names, scoped to the signed-in account and library. This snapshot is presentation-only: it never seeds permission-bearing library/query payloads or enables reads and mutations. Current API responses remain authoritative, and logout, account/session changes, access revocation, and confirmed deletion clear affected snapshots. Storage failures are ignored.
- The navigation snapshot lives in `lib/library-name-cache.ts` under `bd-library-names:v1:<encodedUserId>`. It stores no permissions, counts, book lists, or upload/trash policy. Storage size, library/scope counts, and taxonomy entries are bounded; snapshot and taxonomy timestamps expire after 30 days. Metadata queries still run normally, replace stored names on success (including empty responses), and persist only while their AbortSignal and captured account/session revision remain current. Account or role changes advance that revision so an older response cannot recreate cleared labels.
- A requested shared-library URL has pending, failed, missing, and resolved context states. Until resolved, private-list queries, private sidebar controls, uploads, URL corrections, and scroll restoration stay gated; a failure offers retry without replacing the requested URL. Names can use the matching display snapshot, while unknown names use local skeletons only during loading. Private-list loading remains independent of private-library name loading, and auto-grid measurement runs when the actual list mounts.
- **Editable settings lists**: settings-page lists that support reordering (TOC rules, quick commands, and fonts) keep drag handles and edit/delete actions hidden in normal mode. A compact two-state edit control enters a temporary editing mode; the active mode exposes the handles and row actions, stages the reordered list locally, and the same control exits the mode and commits one ordered update. Add/restore actions are disabled while a list is being edited, and a failed commit keeps editing mode open so the user can retry.
- **TOC rule pattern editor**: within one TOC preset, each pattern row represents exactly one directory level. The row order is canonical and simultaneously defines ascending levels (`1..N`) and matching order; the editor derives these numbers from position instead of exposing a separate priority field. A single regex may contain alternatives for multiple heading forms at the same level. Saving normalizes the submitted pattern levels to the visible row positions, and the request contract requires the submitted levels to remain continuous and unique.
- **Settings row controls**: normal rows place the enable/disable switch at the trailing edge; edit mode keeps the switch first and reveals edit/delete actions to its right, so the action group remains stable and aligned across editable lists.
- **Settings list counts**: compact list counts appear immediately after the module title as a muted numeric suffix, and are omitted when the count is zero; the list body and empty state remain responsible for their own explanatory text.
- **Settings list switches**: enable/disable switches in settings lists (dictionaries, text replacements, TOC rules, TTS services, AI prompts, and access tokens) patch only the affected row optimistically and reconcile with the mutation result, so toggling one entry never dims or refetches the whole list. Offline read-only notices use consistent in-card banners.
- **Font catalog**: the settings page and reader pickers merge system, built-in, uploaded, and device-local entries. Account display-name/enabled overrides and the shared order stay in `Settings.ui`, with the complete device order taking precedence when present. Web's font management offers full built-in downloads independently of upload permissions. The existing online proxy still observes instance policy, while direct-source fonts and local copies can be selected independently. A downloaded copy is marked in the same row and resolved locally for the reader, theme CSS, and excerpt cards. The Web catalog omits the former Latin system fonts. Existing references to those fonts and Literata fall back to the default system font without rewriting saved reader preferences. The Chinese companion picker appears only when the selected primary face is classified as Latin.

## Preference ownership

Account preferences follow the authenticated user. Keep guest defaults and device-only presentation state separate. A local cache of an account preference must not become another account’s default.

Web reading goal saves send `expectedUserId` on `PUT /api/v1/settings`. The server compares it with the authenticated user before processing the update. The query parameter is optional for existing clients.

`fontPreferences` is keyed by stable system/builtin/uploaded font ids and `fontOrder` is a list of those ids; these preferences control display name, visibility, and display order without turning non-file fonts into database rows. `readingConfig` is the sole carrier of reading preferences — the flat reading fields travel in `{ global, presets[] }`. The global snapshot includes theme mode, the day/night default theme IDs, the global appearance (per-slot selections, CSS modes and highlight adds/removals with legacy shared defaults) and reader chrome/behavior, while preset snapshots contain layout, fonts, reader chrome and behavior only — theme and appearance keys are global-only, so the `ui` row must not grow flat copies of them; the historical 43 flat duplicates were accepted by the schema, persisted, and then never read back, and their bounds/enums had already drifted from the client. A newly added key must be backfilled by `READING_PROFILE_DEFAULTS` (or the static/derived rule in `resolveProfileSnapshot` for the three `readingMode` mirror fields) or every config blob written before that key existed resolves it to `undefined`.

A `profile` value carries `{ showStats?, showShowcase?, showPublicStats?, showPublicShowcase?, isPublic? }`: `isPublic` is the server-enforced homepage ACL (default public), while `showPublicStats` and `showPublicShowcase` independently gate the public reading overview and currently-reading modules (both default enabled). The legacy `showStats` and `showShowcase` values remain as a fallback for previously saved explicit off choices, but the owner view always returns its complete overview and currently-reading data. Public projections expose only aggregate overview numbers and viewer-readable reading books; public homepage access does not grant content, download, or cover permission.

Clients can conditionally replace `readingConfig` or the personal theme library `customThemes` through `PUT /api/v1/settings`. Send `expectedReadingConfig` or `expectedCustomThemes` with the corresponding raw value from the last read, or null when absent. The server checks both preconditions before writing any settings and returns `READING_CONFIG_CONFLICT` on a mismatch. The client can reload and reapply the specific edit to the new base. Preconditions are optional for existing clients and are never stored.

Reading preferences are owned by `readingConfig`; library-home and library-view preferences by the `library` value; profile-page preferences by the `profile` value; account-synced reading goals (`{ dailyMinutes?, weeklyMinutes?, yearlyBooks? }`, nullable per goal) by the top-level `readingGoals` value so targets stay consistent across devices for the same account while each client controls where goals are displayed. The split between per-user and device-level follows the surface that owns the control: preferences on the library/library-management cards follow the user, while view preferences inside a reader or profile panel (notes sort and display types, share-card cosmetics, sidebar scroll offsets, reader toolbar/sidebar width, grid columns, page size) are device-level and deliberately stay in localStorage. `bd-notes-sort` and `bd-share-card-prefs` carry that decision in code comments; keep new panel-level preferences consistent with them. `bd-reader-sidebar-scroll-v1` is the one device-level key keyed by book id, so a shared browser shows another account's scroll offset for a book — cosmetic only, no data crosses. Device-level keys are the ones logout must preserve; logout clears the rest, because a shared browser would otherwise hand one account another's reading and profile preferences.

The `library` value carries library-management preferences (`{ normalizeTitle?, shelfSort?, tagSort?, bookSort?, catalogBookSort?, view?, hiddenLibraryIds?, libraryOrder?, gridCardFields?, readingGoalsEnabled?, recentlyReadStyle? }`; omitted values use defaults): sidebar sort preferences support manual/name/book-count/recently-added/recently-updated modes and direction, while book-list sort/view defaults are saved per user. `gridCardFields` is the per-user set of fields a grid card renders (`title`/`author`/`progress`) and is the single source of truth for card text — there is no separate "card text on/off" flag, because the two used to be kept in sync by a setter side effect and the flag was synced while the set was not, so a card's text preference silently failed to follow the user across devices. `readingGoalsEnabled` and `recentlyReadStyle` (`off`/`covers`/`cards`) gate the reading-goals card and the recently-read shelf on the library home. `PUT /settings` merges the `library` object as a whole (`{ ...current, ...library }`), never a hand-written field list: an allowlist silently drops any field added to the contract but forgotten here.

`hiddenLibraryIds` is a per-user sidebar preference, not an ACL: a joined shared library id listed there is dropped from that user's sidebar rows while the API keeps listing it, and Settings → 我的书库 still lists it with a 显示 action in the row menu, so hiding can never strand a library. The personal library is deliberately not hideable — it is the way back to your own books — and the sidebar ignores any stale id naming it. `libraryOrder` is the reader's manual order for the joined shared libraries, stored per user (a column on `libraries` would be global and would move every reader's sidebar). `GET /libraries` returns shared libraries by when *this* reader joined — the membership row's `createdAt`, or the library's own for an owner — oldest first; `libraryOrder` is applied over that in the client, and ids it does not mention (a library joined after the last drag) keep the join-time order and land at the bottom, which mirrors the `max(sortOrder) + 1` rule shelves use. Settings → 我的书库 renders the same order and offers a reset back to the join-time default.

Personal book-list sorting uses `bookSort`. Shared catalogs use the reader’s separate `catalogBookSort` across all shared libraries and default to newest added first. Switching libraries clears the current URL sort. A supported explicit URL sort takes precedence within its destination, and trash has its own URL sort and newest-deleted default.

The library view resolves explicit URL state, then per-user server settings, then built-in defaults; dragging a shelf/tag returns that sidebar to manual mode. The device-localStorage tier sits between the server and the defaults **for guests only** — a guest cannot persist settings, so it is their only writable layer, but a signed-in user reading that tier would inherit whatever the previous session on a shared browser left behind (a guest's sort order becoming the owner's default), so signed-in users skip it entirely. While title normalization is on, upload/metadata reset preserves embedded title/author values and fills each missing field from the file name (`lib/book-title.ts` strips noise brackets, site suffixes and author markers, and prefers leading `《X》`), so the effective title is derived at write time. `GET /settings` also injects the effective instance-level `uploadMaxBytes` (owner-editable via `instance`, falling back to the `UPLOAD_MAX_BYTES` env default) for client-side display and pre-check; `settingsUpdateSchema` strips it from PUT bodies so it is never persisted.

Reader keyboard shortcuts are an account-owned property in the synchronized user settings value. The browser cache is keyed by user ID; guest shortcuts remain local to the guest session and are never uploaded. Cross-tab settings messages carry the sender's user ID and are ignored unless it matches the receiving tab's authenticated user, so a stale tab cannot apply one account's settings to another. Reader shortcuts are suppressed while any reader modal marker or modal/alert dialog is active.

## User feedback and transient notifications

The web client distinguishes three user-feedback surfaces:

- **Toast**: a transient global notification for a completed action or an immediately actionable problem.
- **Inline error**: a persistent error rendered beside the page, panel, or field that failed to load or validate, with a local retry or correction path when available.
- **Task status**: persistent progress and final outcome for work that can outlive the initiating interaction, such as uploads and storage transfers.

Not every notification is a toast. Toasts must not be the only status for page-load failures or ongoing work. The transient notification host is mounted once at the application root and owns presentation concerns such as stacking, dismissal, timing, accessibility, and responsive placement. Notification producers provide a typed intent with a severity, translation key, interpolation parameters, optional action, and optional deduplication identity; they do not provide ad hoc visual classes or raw backend error text.

Notification state is ephemeral client state: it is not persisted, is independent from TanStack Query cache, and is cleared when the authenticated session changes. Toast styling uses the application semantic theme and must not inherit per-book reading-theme variables. Success and informational notifications are polite status updates; errors and warnings remain discoverable long enough to be read and expose an explicit dismissal or recovery action when one exists.

The toast host uses a neutral application surface with severity-colored icons. At most three notifications are visible; additional notifications wait without starting their dismissal timers. Hover and keyboard focus independently pause dismissal. The notification API merges identical active feedback by severity, message key and parameters (or literal text), and title; notifications with actions or persistent lifetimes require an explicit event-and-object key to merge. Producers replace feedback by sending a new notification with the same key; task progress remains owned by the existing task panel. A replacement resets its dismissal duration and removes obsolete titles or actions without losing active pause reasons. Batch feedback distinguishes success, partial success, no change, and complete failure, and includes meaningful counts. Closing a notification never cancels its underlying task.

Visible bottom action surfaces mark their bounds with `data-toast-obstacle`; `contents` measures direct children when the wrapper includes a transparent hover corridor. The toast host measures only horizontally intersecting surfaces and raises its bottom clearance above them, constraining stack height to the remaining viewport. Changes to marked surfaces and viewport size trigger recalibration; notification producers do not choose pixel offsets. This applies to library batch actions, upload result rows and actions, modal footers, and visible reader bottom controls.

## Page back navigation v1

Settings navigation uses the existing `/settings` search parameters: `section` selects the settings section, while `userTab` and `libraryId` select the user-management context. User-driven context changes replace the current history entry and preserve its history state, so returning from a profile restores the same settings context without adding a history entry for every tab switch. Switching sections clears the one-shot `focus` target; mounted-section bookkeeping remains local UI state.

Page-level back affordances (bare left arrows on reader, archive overview, settings and
profile pages) return to the in-app source page when the router
history proves one exists, otherwise they navigate to the agreed fallback
(the library home `/` by default). The proof is TanStack Router's
`history.canGoBack()`, i.e. `__TSR_index !== 0`: every entry since the
document loaded was an in-app SPA navigation, so stepping back cannot leave
the app. `document.referrer` and `window.history.length` are never used as
return evidence: they cannot identify the previous entry's destination, and
the router guard already covers the cases they could.
Full-document navigation (plain `<a href>` to an in-app URL) starts a fresh
router index and destroys that proof, so in-app jumps must use TanStack
`Link`/`navigate` (normal entry as push, which preserves new-tab opening);
only external links, downloads and file URLs keep native anchors. History
state (like the [search return snapshot](catalog.md#library-search-expressions-v1)) survives same-tab refresh but
is absent from direct opens, copied links and new tabs, which therefore take
the fallback. Fallback navigation uses `replace: true` so the dead-end page
does not stay behind the fallback as a return loop.
The archive top bar is an explicit exit from the archive session, not a single
history step: in-archive moves (overview, single book, filters, sort) push
entries, so one `back()` could never leave the feature. Entering the archive
records the source history index, destination/search context and window scroll
once in `archiveReturn`; every in-archive navigation forwards all history state
unchanged (navigating without `state` resets it). When that source index is
still valid in the same SPA history, the top bar traverses directly back to
the original source entry, so it never creates a duplicate profile or library
entry. The library consumes the source entry's `archiveExitScroll` through its
existing list-ready gate; a blind scroll at navigation time would clamp
against skeletons, and in-library moves clear the request. The original
`librarySearchReturn` snapshot remains on the source entry, so search cleanup
can use its normal back path after archive entries have been skipped. Direct
opens, copied links, refreshes without a usable source index, and other
record-less entries fall back to `/` with replace.
Archive interior scroll (both desktop containers plus window) is saved by
scroll listeners into a ref — DOM refs are already detached when unmount
cleanups run — and restored on a same-view return with a bounded retry that
never mistakes a static skeleton for a settled layout; retries cancel on
unmount so they cannot scroll a page that is already gone.
In-feature back (archive book view to list, dialog sub-views) navigates to
the parent view with its context instead of stepping history, so it never
exits the feature. Buttons explicitly labelled with a destination (`reader.back`:
返回书库) always navigate to that destination. Profile pages use the
page-level history back affordance for both the owner and visitor views, with
`/` only as the direct-entry fallback. In-reader location back/forward and footnote return are separate
from page back and never share its affordance.
Reader entries opened from a profile carry an explicit `readerReturn` history
state with the profile route, source history index and visitor `userId` when
applicable. The reader header traverses directly to that source index before
falling back to generic history, so returning does not create a duplicate
profile entry or depend on a stale intermediate history entry. Profile reading
cards use an explicit router navigation for the same-tab primary click while
retaining their generated anchor for modified or new-tab clicks; this avoids a
TanStack Router transition-state update leaving the URL and mounted reader
outlet out of sync. Direct reader links and non-profile sources retain the
generic history/fallback behavior.

## UI/UX Design Language & Core Goals

Bookdock's visual and interaction design embodies a **"Restrained, Tactile Minimalism (人文主义数字书房)"**—balancing literary warmth with modern geometric clarity.

- **Dual Aesthetic Metaphor**:
  - *Library (Curated Gallery)*: Orderly, book-first presentation. Covers take center stage with Morandi tone palettes and spine binding details; typography pairs literary serif headings (`Songti` / `Source Han Serif`) with modern geometric sans-serif metadata (`Inter` / `PingFang SC`).
  - *Reader (Ambient Canvas)*: Absolute reading immersion—the interface dissolves into a pure paper canvas (`--bd-read-bg`). Controls are translucent frosted sheets (`backdrop-blur-md`, 1px hairline borders) that summon quietly on demand and tuck away completely during focused reading. Data-dense flyout menus are the exception: they use opaque cards, because a translucent panel over a high-contrast page bleeds its own content through the rows.
- **Visual Tokens**: Low-saturation warm neutral tones (`stone-*`); nested proportional radiuses (`rounded-2xl` containers/islands → `rounded-xl` buttons → `rounded-full` capsules); 1px hairline borders (`border-[var(--bd-read-accent)]/80`) paired with subtle ambient shadows.
- **Reader dialogs**: The reader supplies its occupied left width to dialogs through React context, including dialogs portaled to `document.body`. On desktop, reader-dialog backdrops cover only the visible reading region and center their panels there; the sidebar stays visible and interactive without dismissing the dialog. Touch layouts keep their existing centered or bottom-sheet placement. Dialogs outside the reader retain viewport-wide backdrops and centering.
- **Reader overlays and share cards**: Full-screen overlays (share card, confirmation, idea overlay, image viewer, and system update dialogs) align with `Modal` and omit full-viewport `backdrop-blur`; the share card dialog gives its preview scroller an opaque composited surface so opening and scrolling stay smooth. Excerpt share cards are prepared once as an SVG `foreignObject` snapshot rasterized to a 2x PNG (canvas capped at 16,384 px per axis, 30-second timeout) with verbatim computed styles, preserving fractional font sizes and natural paragraph/inline heights; that single Blob supplies the preview, clipboard copy, and download. The share dialog centers off-screen selected options on open, applies dynamic edge fade masks to overflowing option strips, and shows inline copied confirmation on the copy-image button.
- **Dual theme axes**: The app theme (system light/dark, `html.dark`) and the reading theme (`--bd-read-*`) are independent. Reader chrome surfaces carry tone classes (`bd-tone-light`/`bd-tone-dark`, derived from the reading theme's brightness) that pin the `dark:` variant axis to the reading surface, so mixed combinations (e.g. system dark + reader day) stay coherent; body-portaled reader surfaces (`Modal`/`SmartMenu` reader variants, idea overlay) carry the class themselves. Shared form controls consume semantic tokens (`--bd-field-*`, `--bd-seg-*`, `--bd-toggle-*`, …) defined for the app light/dark axis and overridden on `.bd-reader-surface` with reading-theme derivatives, so the same controls look native in settings pages and reader dialogs without per-call-site branching.
- **Core Design Goals**:
  1. *Content Sovereignty (零排版干扰)*: Reading flow is sacred. Transient controls (header, footer, capsules, overlay panels) float above content and must NEVER shift, shrink, or reflow book text (CLS = 0). Persistent split views reflow once on explicit user pin and remain stable.
  2. *Intent Determinism (意图确定性与热区互斥)*: Interaction territories are strictly isolated. Text selection freezes header/footer summons; vertical scrollbar preserves a dedicated right-hand clearance corridor; top, bottom, and side summon zones never compete or accidentally cross-trigger.
  3. *Companion Lifecycle (随行收纳哲学)*: Ephemeral indicators (reading timer, jump history, audio pill) share a unified lifecycle with the bottom control hub. They vanish when the footer closes to maintain an unblemished page, and elevate in harmony when the footer reveals.
  4. *Calm Micro-Interactions (从容自然的微交互)*: Smooth cubic transitions without frantic popping. Hover triggers feature generous detection boundaries and a 180–300ms leave grace period to absorb minor pointer drift. Summon bands match the visible chrome rows exactly (48px: the header row and the progress strip), so entry and exit share one boundary. Because the companion capsules float above the strip rather than inside it, an already-revealed footer keeps a taller keep-alive band (112px) covering the gap and the capsules — otherwise the pointer travelling from the strip to a capsule leaves the sensor and the chrome collapses mid-journey. Keep-alive never widens the summon band: a closed footer still only opens from the 48px strip, and leaving the band within the grace period cancels the pending hide. The hover sensor is the sole authority on hiding: the progress strip's own background is `pointer-events-none` (only its buttons and slider take the pointer), so a `pointerleave` inside the bar subtree merely means the pointer slid off a control onto the bar — it must not start a countdown the geometry never agreed with, and staying inside a band cancels any pending one.

When the desktop reader's sidebar is unpinned and closed, its floating tool dock
can be summoned across the dock's projected left-side footprint (about 70px
wide) between the header and the lower reading area. This hover region floats
over the page without changing its layout; the header remains outside it.
Reveal requires a short dwell (about 140ms) inside that footprint: it is a
corridor the pointer crosses on its way elsewhere, so revealing on the first
pointer move would flash the dock in and straight back out. Leaving still hides
it immediately.
