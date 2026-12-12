# Bookdock Architecture

## Dual-library client foundation

The accepted product target is one client experience with independent device-local and remote Server libraries. Source selection changes book/record authority, not the product UI. Existing remote-only users retain their current layout, navigation and features apart from a compact source choice. Local mode is not an offline guarantee: Web can load hosted assets and use configured network services. Data authority, execution location and service availability are independent decisions. No association, transfer, local-library upload or synchronization between libraries is implied. **Update 2026-11-08: the user confirmed the unified-bookshelf direction recorded at the end of this section; it supersedes the source-switch presentation and the "compact source choice" wording above, while the data-authority rules in this section are unchanged.** The status paragraphs in this section describe the transitional source-switch work and are historical; the shipped product (v0.8.0) is defined under "Unified bookshelf direction" below, where all six stages are implemented and the `/local` route family is retired.

During the earlier source-switch implementation, `/local` mounted the main `Library` through source-owned hooks. This work introduced common cards, detail views, forms and taxonomy, atomic local edits, and EPUB metadata and publication structure derived from the actual file. The [unified bookshelf decision](#unified-bookshelf-direction-2026-11-08-user-decision-presentation-supersedes-the-source-switch) superseded the transitional route and prototype.

Target boundaries: existing catalog/detail/reader/settings presentation, source-bound data operations, content/execution adapters, optional connected-service transport, and explicitly owned preferences/lifecycle. Local book/content/record commands use local authority; remote equivalents preserve current HTTP contracts and server ACLs. Local content search runs against local bytes; remote content search retains server execution without compulsory full-file downloads. A connected service account can remain available while the user reads a local book. Account-global settings or deliberate utility requests are not local-book record uploads; their payload/ownership must be explicit. Selected-text translation and device-local context AI chat (`POST /api/v1/ai/local-chat`) accept bounded client-supplied context distinct from remote-book authorization; server-executed full-book AI tools and server-persisted `ai_threads` remain remote-book capabilities unless a separate client-tool/sync adaptation is added. Never fabricate server book IDs or remove read guards.

The corrective catalog boundary uses scoped book references and nullable known facts, rather than a fabricated `BookDetailRes`. Portable catalog projections contain bibliographic metadata, source-owned organization, reading state and action availability; remote work/listing/version payloads remain an explicit remote extension. Missing size, metadata or reading facts remain unknown. Cover presentation distinguishes an omitted remote URL resolver from an explicit absent image; local image leases are never persisted. Local catalog attributes are optional additions to existing v2 book rows, and vault organization is stored under a namespaced settings key. Existing files, notes, state, CAS versions and deletion markers are retained. Metadata and cover changes share one transaction and expected book version; organization edits validate vault membership in that same transaction. Device presentation and connected-service authentication remain independent of this storage.

Common Web library views use `ClientLibraryBookView`, `ClientLibraryDetailView` and source-owned taxonomy projections. These retain existing display semantics while allowing unknown size and an explicit scoped local reference; local detail has no server file path, user FK or catalog-library FK. The remote content editor explicitly requests the full remote detail contract. Catalog preferences have a vault-owned settings key and never overwrite the connected account's settings cache. A local image is resolved from its source by `SourceBookCover`, with a component-owned Blob URL lease; the common cover renderer does not retain revoked Blob URLs in its loaded-image cache. Local reader detail now uses the same actual catalog projection, including metadata and percent units; content structure integration remains a separate corrective step.

Source-scoped identities include vault or connection/account/guest; remote catalog library IDs and work/listing/version relationships remain separate. The current same-origin remote adapter preserves legacy URLs/keys, while local keys encode vault/book/content identity. Routes can remain source selectors/deep-link aliases but must resolve to common product surfaces. Remote account/service errors invalidate only affected work; local data and reading remain accessible. Device display preferences, per-book overrides and account/service resources must not be reset or globally disabled by pathname.

Serializable contracts live in `packages/shared/src/client-reading.ts`; current Web DTO compatibility projections still need review and cannot become universal native models. `ReaderBookProvider` is Web-only. Swift/Kotlin clients implement shared semantics/protocols with native persistence/transport/rendering, and can execute appropriate work on-device for either library mode. The iOS implementation is described under [Native publication reader boundary](#native-publication-reader-boundary). Web application/static hosting remains necessary unless a separate offline-distribution capability is implemented; local data alone does not provide it.

`bookdock-local-library` uses version 2 stores `books`, `files`, `states`, `notes`, `deleted` and `settings`, with notes indexed by vault/book and kind. Version 2 adds indexes to the unreleased version 1 prototype without replacing its records. File, metadata, ingestion digest and thumbnail promotion share one transaction; SHA-256 only validates an ingestion retry and never associates books. State and note updates use row-version checks, highlight replacement is atomic, and deletion markers prevent replay from resurrecting records. File removal preserves content provenance and personal records; stale reader position writes fail after removal. Storage corruption, quota and transaction failures are surfaced instead of reporting optimistic success.

EPUB markup is untrusted active content. The local provider and shared Web remote-rendering transform sanitize HTML/XHTML/SVG before the engine creates resource URLs, retain inert placeholders for active elements to avoid shifting neighboring CFI element positions, and add a restrictive HTML script/frame/object/form CSP. This enforces the engine's existing default of disabled publication scripts: otherwise a remote book in the same origin could read the new local vault. Images, styles, fonts and media remain supported. Sanitization preserves server ACLs and original bytes. Web and iOS use Foliate for CFI positions.

Local publication metadata is read from the active EPUB bytes (with the book's stored original `fileName`) through the same bounded publication provider used for ingestion, matching Server's single-revision file-source semantics. The extraction projection is shared by local ingestion and the common field-restoration form; it reports file provenance only for present values, never substitutes edited catalog metadata for file-embedded metadata, and releases its content lease after success, cancellation or failure. Restoration is a draft action and does not write the repository until the user saves with the displayed CAS version. Account-backed metadata lookup remains an independent service: its entry requires the service account, not a remote-library selection, and no book identifier is sent to the lookup service.

Local EPUB structure has its own serializable publication projection: content identity, actual spine order/resource hrefs and byte sizes, optional titles, and the publication navigation tree. An EPUB resource byte size is not a plain-text offset or word count. Missing values remain null. The reader adapts this projection to presentation alongside unchanged remote chapter facts; only remote/TXT records with actual offsets can participate in offset calculations. Structure reads release the bounded provider lease and reject stale/removed content. They do not scan or upload every chapter merely to synthesize Server fields.

Reading presentation ownership is independent of library selection. `SettingsSync` remains mounted for both sources: a connected account retains its existing global profiles, themes, font preferences and toolbar settings, and deliberate edits use the existing account settings endpoint. An anonymous client retains a device presentation snapshot. The legacy `bd-local-reading-config-v1` value is preserved as the anonymous config backup, not reapplied whenever `/local` mounts. Active runtime config still uses the legacy common config key for compatibility. Authentication transitions switch the settings owner; source transitions do not. A small explicit owner binding prevents account reset/hydration from overwriting the anonymous backup. Device snapshots contain presentation values only, never book records, credentials or library relations. Per-book overrides remain in the book's own repository/API.

Device fonts are a browser-local font source alongside system, CDN-builtin and server fonts. Files live in a dedicated IndexedDB database (`bookdock-device-fonts`, stores `meta` + `blobs`) owned by the device, not by any account, vault or book: importing, renaming, disabling, reordering and deleting device fonts work identically logged in, logged out or as a guest, and logout, account switches, local-book deletion and remote-cache cleanup never touch them. Device font ids carry a `device-` prefix and the client option model carries an explicit `device` source, so identity never relies on a bare id or display name; the server font contract and its `user|instance` scope are unchanged and never accept a device scope. Blob URLs are never persisted: every use resolves the file from IndexedDB through a reference-counted URL pool, so consumers sharing one file keep it alive until each of them releases it. Device-specific presentation state (display name, enabled flag, the device-local display order, and the device font selection) stays in device-local stores and localStorage keys and never enters the account settings payload or the synced `readingConfig`. Like the unified shelf, fonts form one locally ordered list: a device-local drag can interleave device fonts anywhere among server fonts, the synced `fontOrder` carries only non-device ids and is folded back into the local order with device fonts keeping their slots; selecting a device font writes only the device selection, which overrides the account's primary/CJK font ids on this device until the user picks a non-device font or the referenced device font is deleted or disabled (then the override clears and the synced selection resumes). Import validation mirrors the server: format magic bytes (never extension-only), the 100 MB upload cap, and sfnt name extraction for TTF/OTF/WOFF1 (WOFF1 tables inflate; WOFF2 is Brotli and falls back to the file name). Extracted names include per-language display names (Windows LANGID, full name preferred over family), and the UI renders the manual rename first, then the name matching the interface language, then any other language, then the cross-language family. Server uploads extract the same records into a nullable `fonts.local_names` JSON column (0065); rows uploaded earlier keep the cross-language family as their only name. The share-card export chain embeds device font bytes as data URLs fetched from the pooled blob URL, so exported images carry the real face without network access.

Local per-book preset bindings persist in that book's local preference record, alongside its view overrides. A binding names both the preset and its presentation owner (device, or connection/account). It resolves only for the matching owner; account changes cannot reinterpret an equal preset ID from another account. Binding/unbinding is a local write, not an optimistic-only success or a Server book-settings request. Missing presets fall back through the existing presentation-resolution chain without rewriting the binding.

TXT conversion separates portable publication entries from packaging/runtime I/O. Shared normalization, TOC boundaries and XML/XHTML/NCX generation define the content semantics; the existing Server wrapper still produces its Buffer/ZIP through JSZip and preserves the current artifact version/output layout. Browser-local processing packages the same entries on-device. Generated EPUB defaults such as `Unknown`/`zh-CN` are serialization fallbacks, not original TXT metadata provenance. Local TXT ingestion must retain original bytes and promote normalized text, derived publication and owning metadata together; cancellation/worker failure cannot leave a partially added book. Initial local TXT ingestion now stores those representations atomically and the existing EPUB provider reads the generated publication. Per-book TOC rebuilding, source-neutral content maintenance and full TXT/browser acceptance remain incomplete.

Local addition serializes preparation so multiple large device files cannot multiply worker/decoded/archive memory at once; the remote upload pool keeps its existing concurrency. TXT preparation runs in a dedicated cancellable worker with a 90-second deadline, a 64 MiB input cap, the existing 24-million-character text cap, bounded chapter count and the provider's resource limits. Encoding detection reuses the installed chardet implementation with browser TextDecoder (and explicit UTF-32 decoding). These are implementation bounds, not proof of browser memory/performance acceptance.

Late service authentication failures also retain request affinity: a JSON/dictionary-upload response from an earlier authentication revision cannot clear the newly connected account or emit its login recovery event. Current-session 401 behavior is unchanged. This is a client lifecycle guard; it does not relax Server authentication or accept any rejected response as successful data.

Timed local reading facts use the existing capture validation semantics without Server transport fields. The portable capture has an explicit scoped book reference, request identity, source, known timestamps/fragments/timezone and optional revision-bound positions/counts; it excludes expected Server account and replacement commands. Unknown clock/hour/word-count facts remain unknown. Known active fragments use the same shared merge/subtraction/timezone bucketing implementation as Server, including pauses, cross-midnight and DST. No wall-clock time away is backfilled.

Local IndexedDB version 3 adds indexed reading-session facts and write receipts without replacing any v2 book/file/state/note/preference store. A vault owns these records independently of connected accounts. Fact insertion/edit/deletion and its idempotency receipt commit in one transaction, with CAS for edits/deletion. Active-time overlap is subtracted across that vault's books, never across remote records or another vault. Automatic captures below 60 seconds after subtraction do not become facts. File removal retains facts; complete book deletion removes facts but preserves replay protection. Later timer/UI integration must dispatch capture, durable pending work and leases to this source rather than calling the Server queue with local IDs. This storage slice alone does not establish timer/statistics UI acceptance.

The original validated capture is distinct from accepted active fragments and accepted duration after overlap subtraction; projections must use the accepted facts. A ledger read returns sessions and a vault fact version from one transaction. A deleted session cannot reappear when an earlier successful or skipped request is replayed. Write receipts retain a SHA-256 command fingerprint and opaque session identity, not a second copy of the capture's dates/positions/content. Portable capture rejects Server ownership/replacement fields; completion events (`reading_completions`) are decoupled from sessions. Untimed retroactive facts retain their real date and null start without invented receive-time or hour attribution.

Timer capture dispatch separates a source-owned durable outbox and lease from the capture state machine. Local pending captures and the vault's active timer lease use transactional entries in the existing IndexedDB settings store, not the Server queue or a fabricated remote user. Pending insertion must be acknowledged before its grace draft is removed; fact commit precedes outbox acknowledgement so a crash can replay safely through write receipts. Complete book deletion removes its pending plaintext captures in the same local transaction as its facts/files. Local lease policy reuses the existing explicit-manual/active-auto arbitration and expiry rules, but its authority is the vault and its device actors; it never claims the Server timer. Remote storage keys, queue and lease endpoints remain unchanged.

Local grace drafts also live in that transactional source, with suspended versus queued phases. A queued draft is immutable finalized capture to enqueue/replay, never a resumable interval whose request ID can acquire more time. Restoring a suspended draft preserves measured fragments but excludes all time away. Draft acknowledgement compares its actual snapshot so a late acknowledgement cannot delete a newer draft. Complete book deletion removes drafts with its facts/outbox, and a late checkpoint cannot recreate them without the owning book.

The existing automatic timer now accepts an explicit Web timer destination for local reading. The local adapter serializes checkpoint/finalization writes, retains unacknowledged finalized capture in memory on storage failure, and retries the source outbox without using Server record/claim/release routes. Draft loading precedes capture; local active time starts after its lease grant. Service-account transitions do not change its owner. Retry work captures the requested snapshots when scheduled, rather than reading future mutable drafts out of order. Reader startup waits for local book/revision data before mounting the engine; service login changes neither local revision ownership nor its shortcut callback identity. Manual capture and completion events use their local source adapters.

Bounded local timer captures retain a logical group identity across transport-sized chunks. All bounded chunks enter the local outbox and replace the owning grace draft in one transaction. A hashed group receipt makes the complete chunk list immutable through retries without preserving another plaintext copy after deletion. Fact promotion is also transactional for the whole group: subtract prior vault time and group-internal overlap, apply the 60-second automatic minimum to the accepted logical capture, then retain every accepted chunk, including a sub-minute tail. Splitting cannot change eligibility or discard measured time. Standalone automatic captures retain the existing minimum. Normal checkpoints rotate before exceeding capture bounds; a delayed callback can finalize multiple chunks safely. These are source-owned storage semantics, not a new Server upload/sync API or record association.

Grouped facts retain `groupId` so record projections can render one logical capture rather than exposing packaging chunks as separate user sessions. Capture positions retained on chunks are the original logical capture's measured anchors; they are not invented positions at chunk boundaries. A projection must aggregate the group in its scoped book before interpreting those anchors. Chunk calendar dates come from actual first-fragment timestamps in the recorded timezone. Time accumulation uses integer milliseconds before division, preventing floating-point drift from changing the automatic minimum or losing small measured fragments. Asynchronous timer snapshots copy fragment/coverage arrays so resumed capture cannot mutate an older pending snapshot.

Manual capture uses one state-machine factory with source adapters, preserving the existing remote store API and TimerPill/AddRecordDialog presentation. Remote identity retains its genuine account; local identity is a scoped book within a vault, never a fabricated user ID. Each source instance owns its session/position/lease state, so equal book IDs cannot collide and service-account changes do not clear local timers. Local manual snapshots preserve zero/sub-second elapsed milliseconds and explicit paused versus grace-suspended state independently of finalized fact eligibility. Explicit pause has no grace expiry; background/unmount suspension does. Source persistence must keep recoverable snapshots until final capture is durably queued, and complete local book deletion removes these snapshots too. Existing remote storage keys/session behavior remain compatible while local serialization uses the vault transaction boundary. The main Reader and existing TimerPill select the matching source store, and automatic capture waits for that store to hydrate before applying manual priority. Local manual save is serialized with snapshots and acknowledged only after the fact/finish transaction succeeds; failure leaves the paused session and existing save dialog available for retry. Expired suspended snapshots from closed device actors are recovered by the vault outbox, while explicit pauses remain indefinite; discard/empty settlement retains only opaque finalization receipts.

Local reading rounds are source-owned facts, separate from location/progress and timed sessions. Their scoped book, ordinal, status, known-or-null start, end and version live in the vault transaction boundary. Existing sessions with no round identifier belong to the first historical round; unknown historical round start is not inferred from a book timestamp or retroactive duration. New captures bind to the latest round at acceptance. Explicit reread closes an active round as abandoned and opens a new round; continue reopens the latest round, or undoes an empty newly opened reread. A local round with timer-off coverage is not empty even when it has no timed sessions; preserve that round rather than dropping its measured coverage. Server behavior and endpoints are unchanged. Finish/abandon update round and book status atomically. Version checks and hashed command receipts prevent lost edits and repeated rereads; content-only removal retains rounds, while full deletion removes them. Local UI commands must dispatch to this authority rather than send local IDs to the Server. Explicit manual saves exceeding one bounded capture use a source-owned group-entry command: every bounded part, optional finish, matching paused snapshot removal and a hashed logical-command receipt commit in one transaction. The same accepted-group writer serves outbox promotion and explicit saves. A replay cannot finish another round, and a failed later part leaves all facts and the paused snapshot unchanged. The existing form may display the actual long local manual duration without widening the Server single-entry contract. Raw manual fragments may span more than a bounded fact fragment; they preserve positive measured start/end bounds and exact elapsed milliseconds, then split at settlement. They must not inherit the 24-hour per-fragment wire validator and fail before the snapshot can be persisted. Entry creation carries finish/replacement intent outside the timed capture. Entry, explicit same-book/current-round overlap replacement, optional finish, matching manual snapshot removal and hashed receipt commit atomically; conflicts from another book or round cannot be replaced. Replay cannot finish a later round or erase a newer timer snapshot.

Local single-book reading projections read book metadata, current reading state/coverage, round history, accepted sessions and fact version in one IndexedDB transaction. Shared views preserve unknown historical round clocks and unassigned historical round ownership as null. Logical capture groups appear once, with real member IDs/versions latched by the displayed view for CAS commands. Logical deletion verifies complete membership and every version, then removes all parts with one opaque command receipt and one notification; replay cannot resurrect old parts or delete a successor. Logical manual/retroactive edits also latch complete membership/versions, retain logical identity and historical round/content basis, and replace all bounded parts atomically. Automatic sessions remain immutable except deletion. Progress-only edits preserve accepted fragments and unknown times; changed progress clears any obsolete exact anchor. Local capture/correction durations retain positive fractional seconds, including accepted subsecond time subsequently made untimed; integer-only Server wire validation does not round persisted local facts. An explicitly removed clock makes a corrected manual record retroactive/untimed rather than fabricating timer fragments, without changing Server semantics. Known long manual intervals split through the existing bounded capture path; an untimed entry remains limited to one day's duration. Dialog ownership follows the scoped source/book and remote authentication epoch; source/account changes clear old forms, and late deletion completion cannot close a new source's dialog. Connected-account changes do not clear local forms. Open edit/delete dialogs remain mounted across background query/version recovery, retaining their draft and latched versions instead of disappearing with a loading skeleton. Corrected known intervals reject overlaps with other facts instead of silently shortening a user's explicit correction. Replayed/stale commands cannot overwrite successor edits, move records into the active round, resurrect original parts or mix content revisions. Historical per-row delete remains internal/backward-compatible; bounded storage chunks are not user sessions. Duration distributions use accepted fragments and their recorded timezones, with no hour invented for untimed/zone-unknown facts. Historical words use their measured revision basis, and unmatched revisions do not become current-content coverage or positions. Empty/unknown values remain distinct. Round coverage retains its actual content basis and interval union independently of timed capture, including timer-off reading. A reread retains the prior round coverage and starts a new empty union; undoing an empty reread restores the prior basis without changing the current locator. Reading/progress CAS and round/coverage changes share the transaction/version boundary. Historical coverage with an unmatched revision remains unaligned, never rescaled or guessed. These projections feed the existing Reader/archive/statistics views through source-aware queries rather than a reduced local page.

Timer checkpoints, leases and pending acknowledgements do not change catalog/projection facts and must not invalidate every local view each second. Their transactions persist and report errors normally but suppress broad data-change notifications. Fact/round/progress/content/catalog commits continue to notify scoped consumers. Local reading queries use scoped keys and actual transaction versions; page cursors retain scope/range/version and must reject changed snapshots rather than combine different fact versions.

Local book archives compose the existing BookNotesView/BookReadingData and note editors, including records retained after content removal. The archive detail presentation separates personal annotations from review relationships: a device book now owns one private review in its vault, rendered through the same review card but with no author account, discussion payload or Server book ID; only the social half stays remote-only. Source availability comes from actual publication presence, independently of opening the archive without loading the file. A readable archive can obtain real source structure on demand and jump to its own local reader; removed or revision-mismatched anchors remain readable as records but cannot jump. Actual section href/order supplies chapter grouping; absent offsets/structure are not synthesized as Server rows.

Archive query keys, range filters, edits, single/batch deletion, modal ownership and navigation retain source scope. Anonymous device ownership can edit its notes; a connected service account does not become their owner. Note CAS uses the displayed version, and local batch deletion is one vault transaction rather than a partial loop. Device reviews live in their own vault store with local ids, one row per book, and are counted by the archive like notes. Discussion, shared publication and Server-backed attachments remain separate capabilities and never receive local IDs. Private local idea detail uses the existing card with its actual annotation/ownership and no fabricated social actor or counters. Existing client-side annotation/share presentation uses source metadata; no new library transfer, backup/export migration or automatic association is introduced.

Global local archive/statistics reads use one vault-owned readonly snapshot of books, notes, organization and reading facts/rounds. The projection reuses the single-book ledger calculation, retains recorded reading dates/timezones, and counts a reading day only after sixty accepted seconds across the selected vault. Note dates use the requested viewing timezone. Removed publications keep their private records; complete deletion excludes the book and its facts. Counts, distributions and list eligibility are computed from this same snapshot rather than concurrent per-book queries. Source-qualified archive view identities are distinct from Server book-version identifiers; cover/navigation resolution follows the source. Remote import/export, association, public discussion and library-wide record transfer do not become local operations. Existing note text/image share utilities are presentation utilities, not library transfer.

Clearing a local book's timed history is a separate source-owned command, not content deletion or library transfer. It latches the displayed vault fact version, keeps immutable replay receipts, and atomically clears that book's committed sessions, rounds and coverage while retaining notes, publication, metadata, preferences and restore position. A concurrent fact change rejects the command. Pending captures/drafts or an active vault timer must settle or stop before clearing; this avoids deleting only the visible rows while older pending measurements later recreate the history. Existing private record edit/delete remains available. The common archive manager exposes this supported command separately from remote import/export/association, with an accurate explanation of retained data.

The existing content editor is source-aware, including access, source reading, optional resources, file decoding, save commands, navigation and recovery drafts. Local editing uses the real vault/book/content identity and device execution; it does not submit bytes or fabricated book IDs to Server editor endpoints. Remote managed-library targets and read/mutation permissions remain authoritative for remote content. Recovery-draft keys keep existing remote account keys unchanged; local keys carry the actual vault scope and never an invented account ID. Connected-service account changes do not discard a local publication draft. Publication reads/resources keep revision affinity, cancellation and bounded extraction, with leases released on every exit. Content promotion uses a checked base revision and a new content identity in one local transaction, replacing the active publication file in place (no duplicate pre-edit `original:` file blob is retained, matching Server single-revision storage) while retaining unrelated metadata, the book's `fileName`, and personal history. Existing historical locators/coverage keep their original content basis; an incompatible edit does not silently rewrite them into new positions. The editor reports actual unresolved items and offers the existing reload/recovery flow. TXT normalization, chapter rules/counts and generated EPUB packaging use portable logic on-device; no network fallback is used to make local TXT editable.

Local TXT edit metadata accepts an empty normalized body and level-zero editor nodes, both already permitted by the common editor; adding a new empty device file remains rejected. Source chapter bounds cover inter-chapter separators, while Server editor offset semantics remain unchanged. Current edited bytes and the generated publication are promoted together, overwriting the prior active TXT bytes.

A local reading round may retain inactive coverage bases after a publication edit. It keeps those raw intervals with their real content references, exposes them as unaligned, and unions only the current matching basis into current progress. Editing content does not invent a reread or discard timer-off coverage when reading resumes on the new body. Local progress restoration preserves the stored position revision and refuses a mismatched/unknown basis; a new content ID is never substituted for an older locator.

Local publication recovery drafts live in book-owned settings rows in the same vault database, using the existing token CAS and bounded quota. Explicit content or complete-book removal clears those draft rows in the same transaction, and a late writer must recheck that the book/publication still exists. Remote account draft keys, their separate recovery database and existing recovery behavior remain unchanged. This is source-owned storage dispatch, not moving records between libraries or accounts.

### Unified bookshelf direction (2026-11-08 user decision; presentation supersedes the source switch)

There is no local mode and no mode switch anywhere in the product; the book is the unit and its only distinction is where it is stored — the account (server) or the device vault. One product, one surface set, one routing namespace: the `/local` route family retires in the unified-shelf slice, and each book's own scoped reference (`ref.scope`) resolves its authority, operations, cache keys and reader session. `/local` remains a redirect alias during transition. Everything built by the source-scoped refactor — operations, `ClientLibraryBookView` projections, source-isolated cache keys, trash/records/undo local implementations — is retained; the slice rebuilds the presentation/routing seam only.

The bookshelf mixes device books with the user's personal server library, with 全部/本地/服务器 filters; a book stored in both places stays two independent records without association or merging. Shared libraries remain separate scopes (`?libraryId`) — device books never mix into a shared-library view, because shared libraries are manager-curated ACL spaces and the device vault is inherently personal. Groups are one system: logged-in users' taxonomy is account data as today; a device book joins those same groups with its membership recorded in the vault referencing the group id, so the server never learns of device books and other devices simply show the groups without them. The device library was new in v0.8.0 with no earlier released local-library data (only an unreleased v1 prototype), so no migration path exists or is needed: after login the UI shows account taxonomy, and any organization created anonymously beforehand simply stops being displayed (the vault organization document remains for anonymous use). Anonymous users use device-local organization.

Instance policy stays per-book in spirit: when guest access is disabled, unauthenticated visitors are still redirected to `/login` and cannot access `/` or the device vault; once a user signs in on the browser (persisted in `authStore`) or when the instance enables guest access (cached locally for offline continuity), the unified bookshelf (`/`), device book deep links (`/books/:id`), and device-local reading/progress/notes remain usable when the instance becomes unreachable/paused/retrying (logging out never deletes device books or records, and local records never auto-sync to the instance on reconnect). Online session expiry (`401`) or explicit logout clears the session and returns to `/login` when guest access is disabled. Remote features — server books, shared libraries, account settings, remote-book caching, and local-to-server upload — remain gated by instance initialization, authentication, and server permissions, and the "allow users to upload" setting continues to govern only adding books to the server. The add-book entry becomes a split button using a new device-level "default add destination" preference (existing users default to server upload); server upload disabled by policy shows a disabled state with the reason. Trash, recently-read, statistics/archive and batch selection dispatch per book in the same slice; mixed selections split by source, execute, and merge results; selection keys become scope-qualified because raw book ids can collide across sources. Trash continues to expose per-source configuration (user settings for the private library, per-library columns for shared libraries, vault settings for device books) behind the shared view. Per-book transfer and offline caching between device and server are explicit user actions documented below.

Red lines are unchanged: server storage never holds anything about device books; no automatic association, transfer or synchronization; reading records stay with the book's own authority. The earlier plan ran P07 full-matrix acceptance against the source-switch presentation first; that order is retired. The source switch was transitional by construction and the unified shelf deletes it, so validating it would have spent the only verification budget on a discarded form. Acceptance instead runs one device-only line (no instance, no account: add EPUB, add TXT, read, note, statistics, reload, trash, restore), with remote-user regression as an increment afterwards.

**Slice progress**: all six stages are implemented 2026-11-08. Stage 1 defines scope-qualified selection keys (`features/reading-data/catalog-selection.ts`); stages 2-3 add the merged catalog query (`useUnifiedBooks`, three source filters, client-side ordering across both halves) and the single shelf surface; stage 4 adds the split add button with a device-level default destination; stage 5 retires `/local` to redirect aliases and removes the source switch; stage 6 dispatches archive, statistics and recent reads per book instead of per route, merges the device and server halves (reading totals sum; distinct-day and streak counters take the larger half, a known V1 limit), and moves the vault capability question into `features/reading-data/vault-availability.ts` so unified screens can ask "does the device half exist" without being device routes. Book-level service entries that cannot work for a book are omitted rather than greyed out: the metadata lookup entry does not render without a service account, and the AI sidebar tab is absent for device books. Focused suites and the full web suite passed at stage closure; typecheck and lint pass. The device-only browser line ran on 2026-11-08 (headless Edge, fresh profile, no account): empty shelf, EPUB and TXT through the add sheet, the same reader, a bookmark in the vault, archive counts, reload, trash and restore, with zero console exceptions. That run is what exposed three session-keyed writes that the suites could not see: guest device cards rendered read-only, the trash badge probed `/settings` and bounced guests to `/login`, and the private trash cap ignored the vault.

### Explicit local-server upload migration and browser full-book caching

- **Local-to-server upload migration (`上传`)**: An explicit per-book action moves an available device book (current active publication bytes, original `fileName`, cover, metadata/organization/status, reading state/coverage, bookmarks/highlights/ideas with images, private review, reading rounds/sessions, per-book reader overrides, and replacement rules/overrides) into the signed-in user's personal server library via an idempotent single-transaction import (`POST /api/v1/books/import-from-local`) backed by a vault-persisted `requestId` so partial failures replay safely. Unsettled active/pending local timers block migration (`pending-reading`); duplicate personal library content rejects migration (`BOOK_DUPLICATE`) and offers an explicit confirmation to remove the redundant local copy rather than creating duplicate books or double-counting reading time. After confirmed server persistence, the device book and its local records are completely deleted.
- **Server-to-browser full-book cache and offline write sync (`缓存` / `更新缓存` / `清除缓存`)**: An explicit per-book action caches a readable server book's `.epub` reader stream (`/api/v1/books/:id/file?reader=1`, covering both EPUB and TXT server books), cover, detail/structure snapshot, and baseline personal progress/notes/replacements into a dedicated persistent browser IndexedDB cache (`bookdock-remote-book-cache`) keyed by `(scopeKey, bookId)`. Cached server books remain server-scoped (`scope.kind = 'remote'`), open via `localEpubProvider` for full-book local rendering/search without server chapter streaming, and show a one-time reader notice when the server `revisionId` advances (matching `ContentUpdateNotice` semantics). For signed-in accounts, offline progress updates and note mutations (with locally staged images) persist in `remote-book-cache` outboxes with atomic `tempId -> serverId` rewrite on create, while reading timer sessions continue using the existing account-scoped `localStorage` queue (`reading-record-queue.ts`) and offline timer lease fallback; queued writes flush automatically when connectivity returns or the tab becomes visible.
  - The Web reader and book actions resolve full-book cache status by scope and book ID on demand. App startup and account changes initialize pending-write status without enumerating cached books.
- **Web offline boot for device library (ADR-30)**:
  - **Auth & instance gate decoupling**: `RootComponent` enables `VaultAvailabilityContext` when the browser has a persisted signed-in account (`authUser !== null`) or when guest access is allowed (live `instance.allowGuestAccess === true` or cached for offline continuity). For those authorized offline/device sessions, device-capable surfaces (`/`, `/archive`, `/settings`, and `/books/:id` or `/books/:id/editor` resolved as a device vault book via `readerRepository.resolveBookIsLocal`) render even when `/auth/instance` or `/auth/me` is paused, failing, or waiting for retry. When guest access is disabled, unauthenticated visitors, explicit logouts, and online `401` session expirations continue to redirect to `/login`; remote-only routes (`/profile`, `/notifications`, shared `?libraryId=...`, and non-local `/books/:id`) and cached server books retain existing initialization, authentication, and permission guards.
  - **Non-blocking local reader font preparation**: `Reader` and `useReaderRenderer` never block mounting a local book on remote `/fonts` availability. Device fonts and any already-cached font catalog apply first; when `/fonts` is pending, paused offline, or unreachable, the reader falls back to system fonts and opens immediately. When connectivity or the font query recovers, `applyFont` updates the mounted renderer in place while preserving the current reading position.
  - **Versioned static shell Service Worker (`sw.js`)**: Production builds (`vite build`) emit `dist/sw.js` with a deterministic `BUILD_VERSION` hash and precache manifest covering `index.html`, all Vite `assets/*` (entry, lazy route/reader chunks, stylesheets, and workers), `foliate-js/*`, `fonts/InterVariable.woff2`, and favicons. On first online visit, the SW precaches all listed static assets so offline home/shelf/reader boot works without opening the reader beforehand. Navigation requests (`mode === 'navigate'`) use network-first with fallback to cached `index.html` for `/` and deep links (`/books/:id`); precached static assets use cache-first; `/api/*`, auth responses, server books, and user-private responses are never cached by this SW. Cache updates are atomic per `BUILD_VERSION` and cleanup deletes only `bookdock-offline-shell-*` caches belonging to this feature.

## Personal dictionaries

Dictionary lookup is a connected-account text utility independent of book authority. Local and remote selection use the same popup and existing authenticated dictionary/resource routes, submitting only the selected bounded word and a service dictionary ID. Lists/lookups/documents are cached by the connected account; late responses check the session epoch before entering caches or updating last-used preferences. An anonymous local owner sees the service's account requirement without a failed request or loss of local write access. Switching accounts closes the old utility target and stops its media; an old target cannot automatically send text under the next account. The Server's ownership/instance-scope/enabled checks and sandboxed resource delivery remain authoritative and unchanged. This does not provide anonymous dictionary service access or migrate dictionary files into the local vault.

Registered users can import personal MDX dictionaries with optional companion MDD resources and CSS, rename, enable/disable and order them, and query selected words or short phrases. The bounded manifest and last-used dictionary live in the user's `dictionaries` settings value, inheriting its user FK and ownership; no schema migration is required. Files live exclusively under `DATA_DIR/dictionaries/<userId>/<dictionaryId>/`, using server-generated identifiers and filenames. Imports default to personal scope; only the instance owner can change a dictionary's scope to or from `instance`, making it available to all signed-in users. Imports that write files to the server are gated by the instance `allowUserResourceUpload` switch (owner bypasses); management of already-imported dictionaries — rename, enable/disable, ordering, deletion — is not. There is no cap on how many dictionaries a user may keep. Each import accepts up to 64 files with a 256 MiB combined file-size limit, with file-format validation. Lookup accepts up to 500 characters. Lists, lookups and resource requests resolve personal ownership or instance scope, and disabled dictionaries reject lookup/resources; guest access is rejected. Other users' names and enabled states for instance dictionaries are personal overrides, and ordering remains per-user. The uploader can delete their dictionary; the instance owner can also delete another user's instance dictionary. These files are utility data, not shared content-hash blobs or books. Account deletion removes the uploader's directory, including dictionaries shared at instance scope.

The dictionaries module owns import validation, manifests, lookup and resource delivery through `/api/v1/dictionaries`. MDX/MDD parsing uses the MIT-licensed `js-mdict@6.0.8` package in a bounded worker, isolating synchronous parsing from request handling and imposing memory/time limits. Uploads are validated before promotion; failure removes staged files. Querying starts with the complete normalized selection, then case variants and bounded English inflection candidates; explicit MDX redirects have a hop limit. Results identify the actual matched headword. No external network dictionaries, AI, persistent lookup history, vocabulary notebook or page-wide processing participate.

The reader's dictionary card reuses the selection utility bubble's geometry, theme, background-click guard and lifecycle; it shows the query, selected dictionary, sanitized definition and optional dictionary audio. Switching dictionaries queries immediately and remembers the selection. The settings section reuses SettingsCard, uploads, switches, ordering controls and ConfirmDialog. Definitions render in an isolated sandboxed iframe after HTML/CSS sanitization: scripts, handlers, forms, frames, remote resources and navigation are blocked; local dictionary images/audio/styles use authenticated resource URLs. Dictionary entry links trigger an in-card lookup with bounded back navigation. Closing/unmounting cancels stale client work and releases media.

## Selection toolbar preferences

Settings → Interface exposes action ordering, visibility and restore defaults for the reader selection toolbar. `selectionToolbarOrder` and `selectionToolbarHidden` are part of the shared reading-settings contract and the existing account settings synchronization flow, with local persistence for immediate rendering. At least one action must remain visible. The reader derives its actions and compact width from these preferences while retaining each action's availability rules.

## Selection translation

The existing `/translate` operation retains its required genuine Server `bookId` and ordinary book read check. A separate `/selected-text` operation accepts the strict bounded `SelectedTextTranslationRequest` (text, target language and channel only), with no book identifier, source context or file. It is an authenticated owner/member utility for an explicit selection from local reading; anonymous local ownership does not grant paid-service access. Both operations call the same provider execution with account-owned configuration, model validation, rate/concurrency limits, cancellation and no persisted chat/translation records. The new operation cannot read Server content or invoke tools. Provider credentials remain on Server; explicitly selected text is sent to that configured provider. The UI must bind target, preferences and streaming output to the initiating service account and source, discarding late output after either changes.

Translation preferences and AI configuration queries use account-qualified keys and validate their initiating session epoch before caching. AI profile/config mutations retain the initiating account through paused queues and accept responses only for that session; optimistic config edits and rollback touch only that account's cache. This does not change the configuration HTTP payload or profile ownership model. Translation is ephemeral: source/target changes cancel the result query, and authentication changes abort its stream before further chunks can reach the popup.

Selection translation is an ephemeral reading utility exposed at `/api/v1/translation`. Its provider-neutral request accepts only selected visible text, a target language and a channel selection. The first channel is AI and references a selectable `modelId` — an explicit model entry, or `null` to follow the user's default model — without changing any persisted default. No surrounding text, assistant modes, tools, chat history, translation history or book mutations participate. The remote-book operation requires ordinary read access, including shared books without collection; the bounded selected-text utility grants no book access. Translation and chat share per-user AI concurrency and rate limits; disconnects and timeouts cancel upstream work.

Translation preferences belong to the user's `translation` settings value (last-used target language, channel and model), not reading layout or AI chat settings. Both controls live only in the translation card; there is no separate translation settings section. With no remembered channel, follow the user's default AI model (falling back to the deployment default) and remember it when used. Default to Simplified Chinese and remember later selections. With no usable model, show an empty state linking to the existing AI service configuration and do not generate requests. A remembered explicit model is never silently replaced: when it was deleted, switched off or unpublished, the card keeps that selection, stops generating and asks the reader to pick another model, because inheriting the account default would change the provider and who is billed for the call. The same rule applies to the chat selector, which offers only enabled models. No new tables are required. Routes and orchestration live alongside AI in the server's AI domain; the translation adapter boundary permits future non-AI channels without changing the reader UI. Results are streamed as typed NDJSON events; errors before streaming use the standard error envelope. Only explicit successful provider completion counts as complete.

The reader uses a non-modal selection bubble following the idea editor's geometry and theme, with no original-text duplication or automatic viewport movement. A reader-owned selection snapshot outlives the toolbar; closing, navigation and account changes abort generation. The UI has target language, channel/model selection, streamed plain text, stop/retry and copy. Language/channel changes cancel the previous request and immediately retranslate. Selections exceeding 20,000 characters display a notice and submit only the first 20,000 characters; the server still rejects oversized direct requests. A temporary selection highlight is never persisted. Results are memory-only and not cached across openings.

## Avatar presentation

Authentication responses for login, registration and setup include the current nullable `avatarKey`, matching the account profile. Interactive user avatars share a fixed-size circular presentation: an available image URL starts with a neutral placeholder, the image becomes visible after loading, and absent or failed images show the first Unicode character of the display name (or a person icon). Changing the URL resets the image state. Share-card export keeps its self-contained image rendering so image embedding can resolve assets during export.

## Reading ledger maturity (2026-10-18)

Private-library removal and deletion confirmations offer explicit personal-data cleanup for both owned and collected books. When an owned book moves to trash with cleanup selected, its private work metadata records `pendingUserDataDeletion`; personal archive lists, notes and reading statistics exclude those versions, while stored facts remain intact. Restoring the work removes the flag and restores visibility. Permanent deletion, emptying trash and automatic purges honor the saved choice and clear only the acting user's data across the work's versions. Without cleanup selected, reading archives remain visible and survive content deletion. Collected-card removal and deletion with trash disabled apply cleanup immediately. Manual timer completion reports success only after the server accepts its queued records; short session durations are displayed in seconds rather than rounded up to a minute.

Personal archives retain owned highlights, bookmarks, ideas, private reviews and reading facts independently of source content. Annotation version ids and private-review work ids are provenance, without content/work deletion cascades; account deletion still cascades. Explicit personal cleanup (both via archive deletion and book removal with personal-data cleanup enabled) deletes all of the caller's owned notes, ideas, reviews (including shared ideas and source-bound reviews, recording deletion activity events and cascading their discussion threads/likes/files) and reading archive for that book; leaving personal-data cleanup unchecked on book removal retains them. A private `reading_archives` snapshot supplies title, author, format and cover after source loss, including note-only books. Snapshot covers are live blob references and use an owner-authorized archive cover endpoint. Snapshot creation uses only metadata readable by that user or their own private card; another reader's card is never a fallback.

Archive ownership authorizes reading and maintaining retained personal notes; it does not authorize reading the original file. Archive note detail, counts and list agree after source loss. Shared idea authors retain access to their own discussion, while other readers still require the exact live source ACL. Original-text location checks independently require a currently readable source and compatible revision. The archive preserves its ordinary header, cover, data/notes tabs and detail dialogs; only source details/reading controls disappear, status becomes unavailable and source jumps become non-interactive. Migration 0053 removes the content cascades while preserving note/review child interactions and backfills owner-scoped snapshots. It cannot recover personal data previously deleted by old cascades.

Ledger sessions retain recorded progress bounds and word counts as immutable historical facts unless explicitly edited. The ledger read model supplies a nullable `progressScale` from the same revision mapping used for coverage. Detail bounds, retroactive defaults and edit fields use the current-basis values; edits convert back to the recorded basis without changing untouched values or historical volume. Incompatible mappings expose no current-basis progress rather than displaying an old percentage as current. Backups retain recorded bounds, without the transient scale.

The single-book UI presents one combined history, a single retroactive-entry action, and lightweight completion-date management (`reading_completions`). Reading rounds are retired in favor of flat session facts, `book_states.read_status` as the sole reading status, and independent completion events. Compatibility and estimation flags remain internal and do not produce persistent warning banners. Automatic sessions require at least 60 seconds of effective time, including after server overlap subtraction; manual and retroactive records retain their explicitly entered durations. New entries resolve content baselines from the accessible revision or the owner's retained archive/session snapshots, so source deletion does not erase the basis for future archive maintenance.

Archive time scope is shared URL state: period, calendar anchor and optional selected day. The same resolved inclusive `from`/`to` calendar dates and viewing IANA timezone are propagated to archive counts, eligible book list, scoped reading aggregates and single-book notes/data. All-time omits date bounds. Queries validate real dates, ordered bounds and supported zones. Note/review eligibility uses live rows and creation timestamps converted against the viewing zone, with exclusive next-day end bounds so DST days are not assumed to be 24 hours. Reading dates retain their recorded attribution; retroactive date-only facts are not assigned artificial hours. Source ACLs and user ownership remain unchanged.

Range book eligibility is the union of reading activity and live notes in scope; a selected note type narrows eligibility and sorting to that type. Annotation time/count sort keys use only matching live notes. The sidebar's explicitly labelled all-archive header remains cumulative, while the list and workspace follow the scope. Note cards use scoped counts, and links preserve scope through book selection and tab changes. Book-read counts require reading activity, rather than any note; participating-book counts name the union explicitly.

Completion history and current content coverage are lifetime context, not period facts. Scoped single-book time, days, words and distributions use matching attributed contributions without changing original sessions; partial/undated historical word baselines are not reassigned into an arbitrary period. Coverage and finish estimates are omitted from a bounded-scope metric set. Current streak is labelled as current when unbounded; bounded scopes show their own longest streak. This integrates the query/read model without merging note and reading-fact storage or rewriting historical records.

Archive sidebar ordering is annotation-based: recent/earliest use the maximum/minimum creation time of live highlights, bookmarks, ideas and owned reviews; most/fewest use their counts. A selected annotation type scopes both ordering keys and book eligibility. Reading-only archives remain in the unfiltered list, with null annotation timestamps placed last in both time orders; they count as zero in count orders. Reading activity, archive maintenance and annotation edits never advance these timestamps. All ties use title ascending, then version ID. Title ordering includes reading-only archives normally. Rows without annotations show an explicit no-notes label.

The iOS archive applies the same sort keys, directions, record types and date scope to its unified list. Its statistics drill-down carries the selected period or day into the list and book details. The native home retains a short book preview and separate statistics navigation. The list includes both the device vault and all matching account pages; device reading facts use their recorded dates and notes use the viewing timezone. Archive covers use the owner-authorized archive endpoint. Account archives use the server's locator preview and confirmation to associate a book. Device-only Legado history supports scoped cleanup and export; association requires a server import and a server book.

Archive overview exposes counts and an independent `totalBooks`: distinct versions in the owner's complete archive (live notes/reviews or retained reading archives), unaffected by sidebar filters, search or pagination. The sidebar's infinite book query is the only archive book-list consumer; overview does not fetch or return a second recent-book preview. The replaced archive home/list and mixed reader-detail views have no parallel API contracts or background prefetches. Archive URL and scroll identity include only active view/filter state. The optional `view=overview` state selects the overview dashboard on mobile while the default view remains the archive records list; `from` and page-number parameters are discarded while book IDs and legacy sort aliases remain usable.

Personal reading history is independent of content availability and reader position. A user-owned `reading_archives` row identifies a book version by a plain provenance id, retains that user's permitted title/author snapshot and irreducible legacy coverage, and survives version deletion. `book_states.read_status` is the single source of truth for current reading status (`wishlist`, `reading`, `idle`, `finished`, `abandoned`). `reading_completions` records user-owned completion timestamps (`id`, `userId`, `bookVersionId`, `completedAt`, `createdAt`) independently of sessions and survives source deletion. Transitioning `read_status` into `finished` (or saving a new retroactive entry with the finish toggle) records a completion event (deduplicated per calendar day for automatic transitions). Switching `read_status` away from `finished` preserves historical completion records so rereads do not erase past statistics; an explicit Undo reverts the completion created by that status change. Users can independently add, edit, or delete completion dates. Reopening a completed book for reference records time normally without altering `read_status`.

Automatic captures require both progress bounds at the API boundary and wait for a finite book fraction. Manual timers always preserve effective time, with available positions attached automatically rather than required. Retroactive entries require a date and positive duration; progress is optional, but supplied bounds must be paired and nondecreasing. Clearing both bounds during record maintenance removes the coverage contribution without changing time. Incomplete relocation events cannot erase captured positions. Historical source-less duration writes retain their legacy contract.

`reading_sessions` becomes the canonical record layer: explicit source, account-scoped idempotency key, recorded timezone, effective timestamp fragments, discontinuous coverage contributions, and content revision/word-count baseline. User FKs cascade on account deletion; version provenance does not cascade on content deletion. `reading_records` remains a transactionally rebuilt daily projection. Legacy sessions retain their known facts; legacy interval coverage is preserved as an explicitly non-reversible baseline, never reconstructed from guessed session bounds. New timed fragments split at actual local hour/day boundaries using recorded IANA timezone, including DST. Untimed retroactive durations retain their declared date and do not participate in hourly distribution.

An entry write and its retry receipt, aggregate adjustment and coverage projection occur in one transaction. `reading_write_receipts` owns request identity independently of session lifetime: accepted, skipped and deleted outcomes survive record/archive deletion, are private to the account, and cascade only on account deletion. A replay of deleted data is acknowledged without recreating a record, so a recovered client queue can continue. Replaying a key with different facts is rejected. Edits/deletes rebuild coverage from the baseline plus surviving source contributions without moving reader restore position, acknowledging a revision or overwriting unrelated position data. Content baselines prevent later append/replacement from multiplying historical reading volume. Archives capture `legacy_revision_id` with the legacy word-count baseline. Verified tail appends retain `readingCompatibleRevisions` ancestry in revision metadata; metadata-only resets inherit it. Coverage projection scales known append ancestors by recorded/current word count as an estimate, accepts known equivalent blobs, and excludes incompatible or unknown provenance with an explicit unaligned flag. Raw contributions and captured word counts remain unchanged for historical volume and export; unavailable sources use a recorded baseline rather than current inaccessible metadata. Explicit jumps split coverage; repeated actual reading may add time/estimated volume without increasing unique coverage. Entry ownership authorizes history maintenance; reading files or opening source details independently rechecks existing content ACL. Private snapshots are never borrowed from another user's library. Archive reads remain personal even after source loss; content access does not follow from history ownership.

Session correction submits only changed fields. The finish toggle belongs to new retroactive entries, sets `read_status` to `finished` and records a completion event without inventing full coverage, and is absent from the edit form. Progress edits convert the displayed current-content basis back to the original recording basis; incompatible positions remain untouched and cannot be edited as current positions. Timed retroactive conflicts remain account-wide: overlapping records of the same book may be replaced when confirmed, while overlaps on other books return an explicit non-replaceable conflict and require adjusting the interval. Terminal client-side queue rejections remain durable but are skipped by automatic retries for the current page lifetime, allowing unrelated writes to proceed; explicit retry reconsiders them. Network errors, authentication interruptions, timeouts and rate limits retain retry behavior.

Four account preferences are supported: `auto`, `manual`, `both`, `off`. `both` uses automatic capture until explicit manual takeover, without overlapping effective time; a manual pause is not an invitation for automatic backfill. `off` stops passive capture while retaining history and explicit retroactive entry. Automatic capture uses foreground activity and a 120-second idle timeout; background time is excluded immediately. Automatic and manual sessions share the existing default five-minute suspension grace and one setting (visible whenever either timer is enabled). Leaving or hiding the reader freezes captured fragments; returning to the same book within grace restores the same request identity without backfilling time away. Per-book automatic drafts survive navigation and refresh, and reuse the durable queue's expired-snapshot recovery; expired automatic captures below 60 seconds are discarded. Explicit manual takeover settles automatic capture to keep the sources separate. Running manual sessions suspend with this shared grace; explicit pauses persist until user action. Per-account local pending facts survive refresh/network failure and are removed only after acknowledgement. Multi-device automatic ownership transfers quietly on real foreground activity; manual ownership transfers only on explicit manual start. Offline overlaps are reconciled on receipt rather than blindly summed. Reader capture, local persistence, server saves and timer ownership changes remain quiet, including failures and background retries. The reader exposes no save-status warnings or retry controls; pending facts remain available for background recovery. Explicit archive actions retain their own error feedback; confirmation failures stay inside the shared confirmation dialog, and archive restoration uses its non-destructive variant. Temporary source-load failures offer retry rather than claiming the original book is unavailable.

The existing `/archive` shell owns the Reading data and Notes views, including retroactive entries, history, calendar/trend/distribution, corrections, source imports, scoped archive deletion (`all`, `time`, `notes`), and structured export. Book details link to these views subject to existing access checks. Overall metrics share week/month/year/all scopes; reading days require 60 seconds, while shorter valid records still contribute time. Tag time is non-exclusive and uses bars. Structured JSON export is user-owned data, not a recovery contract. It includes the selected `all`, `time` or `notes` scope and may be restricted to one archive; notes scope includes book reviews. It never includes another user's content, discussions, likes, images or attachments. Reading-history JSON backup and restore are not part of the product.

Scoped archive deletion on `/archive/books/:bookVersionId?scope=...` (and the equivalent local vault clear command) aligns with the `all`, `time`, and `notes` scopes while leaving library book files, reader position (`cfi`), and reading status (`readStatus`) intact:
- `time`: Clears reading sessions, daily projections, contributions, stats, completion events, duration facts, and legacy baseline, marks write receipts as `deleted`, and resets `readFraction`/coverage intervals; retains notes and reviews.
- `notes`: Permanently removes the caller's highlights, bookmarks, ideas (including shared ideas with `idea.deleted` activity events), and attributed reviews (including shared reviews with `review.deleted` activity events), along with orphaned content blobs; retains reading time, completion events, and statistics.
- `all`: Clears both `time` and `notes`.
Whenever neither notes/reviews nor reading time/completions remain for an archive, the `reading_archives` snapshot and its `reading_import_bindings` are removed as well.

### Imported reading history (导入阅读历史)

WeRead (微信读书 Agent Gateway) and Legado ZIP imports become the current user's private reading archives. They use the existing archive list, search, filters, detail, statistics, deletion and export. Imports never create or attach a library book, content version or shelf item; same-name archives remain separate, including when matching content is uploaded later. Without readable content, archive actions cannot open a book or jump to an original passage. Missing source information remains unknown.

**Archive and notes.** Each imported title has a `reading_archives` row with its known title, author, cover snapshot, known ebook format and finished state, plus an internal source identity used only for re-import matching. No library work, book version, content or book state is created. Imported highlights and ideas are ordinary `highlights`/`ideas` rows on that archive; a verified whole-book WeRead review becomes a private `book_reviews` row. Source offsets are not Bookdock CFIs: imported positions remain null/unresolved and cannot jump into content. Legado `Bookmark.bookText` is the passage and non-empty `content` is the attached idea. Missing source records never delete local rows. Re-import updates only unchanged-by-user records; user edits are protected by comparing with the last applied source fingerprint. A deleted record may reappear if the source still includes it.

**Duration facts.** Real sessions remain in the reading ledger. Imported totals use one `reading_duration_facts` model rather than source-specific columns or a parallel day table. Each fact records user, optional archive, granularity (`book_total`, `book_day`, `account_total`, `account_day`), optional real date, seconds, additive/reference role, overlap group and source identity. Only `book_total` and `book_day` are produced. The account-scoped values remain enum members for old rows only: an importer that emits one is reported as unattributable and nothing is stored, because a bucket that belongs to no book would sit beside the per-book facts and count the same reading twice. No code reads those values or branches on a legacy account archive. Book facts require a book archive. Only day facts have a date. Source adapters convert and validate units; cumulative values replace the same source record on re-import instead of being summed as increments.

Legado `ReadRecord` is keyed by `(deviceId, bookName)`, stores accumulated milliseconds, and has no daily history. Keep each device/book source fact so updating one device replaces only that value; summing known devices follows Legado's own DAO semantics. `lastRead` is not a duration date. A book-name-only fact may be assigned only when it resolves to one source archive; ambiguous same-name books remain unassigned/unknown rather than guessed.

WeRead's Agent Gateway exposes no per-book-per-day granularity, and its per-book cumulative `readingTime` is not stored: it cannot be attributed to dates, and a lone book total would double-count the same reading once day facts exist. A WeRead import therefore contributes notes, reviews and book metadata only, and its time scope reports that the granularity requires the web-credential channel rather than returning an empty success. That channel is a separate web session: the reader starts a QR login, and the server completes WeRead's web login exchange and stores only `wr_vid` and `wr_skey` encrypted under their own settings key, never merging them with the read-only gateway key. QR sign-in is the only way a web session is created. The QR exchange uses WeRead's undocumented web login endpoints, so it is an integration with a private web protocol rather than an official login SDK. Pending QR sessions are short-lived and scoped to the initiating Bookdock user; QR login tokens, intermediate cookies and the stored session cookie never go to the browser — status responses expose only the account identifier. Web-channel durations flow only through the normal preview-then-apply import: the time scope fetches per-book `readinfo` day buckets and applies them as `book_day` facts through the same binding re-checks, transaction and conflict rules as every other import — there is no separate sync endpoint that could write through a stale binding. The web channel can import new books directly (it is not limited to already-bound ones). The skill channel is all-scope only; unsupported channel/scope combinations are rejected, not coerced. Day values are capped at 24 hours, and the reported per-book cumulative `readingTime` never fills gaps: observed day sums can fall a few seconds short of it, and that is accepted rather than reconciled. Reading-day counts use only genuine daily facts of at least 60 seconds. Imported data never creates sessions, start/end times, hourly distribution, word counts, coverage, progress or reading rounds.

Statistics, deletion and export share this fact model: additive dated facts affect the matching date and date-based summaries; additive undated facts affect only all-time duration. Clearing one archive's time deletes its sessions and all book-owned duration facts. Deletion never adjusts a fact to make totals reconcile. Notes/reviews remain when duration is cleared, and user-owned duration facts are deleted explicitly with their archive — the facts table intentionally has no foreign key, because a fact can point at a real book version that table never carried.

**Import application and export.** Import supports `all`, `time` and `notes`; books and metadata may be created in either selected scope, but time-only never changes notes/reviews and notes-only never changes duration. Preview is a book-level list: one row per source book with its note/review/duration counts and its archive status (`new`, `imported`, `mounted`), where status comes from the dataset's stored binding (`reading_import_bindings.mode`) rather than a record-by-record comparison or the archive row itself — mounting deletes the archive, so identity has to outlive it. A mounted source book is written straight into the real book on re-import instead of growing a second archive, and records that are new to it are positioned during that import: there is no archive left to mount, so waiting would leave them unplaceable forever. Existing rows keep whatever position they already carry. Books the chosen scope leaves empty stay listed and cannot be ticked. Preview stores one short-lived parsed snapshot bound to the caller and scope; confirmation applies that same snapshot once for the ticked books only, then reports actual inserted, updated, unchanged, skipped and failed records. A later user edit is checked again at application: a record whose local copy no longer matches what the source last delivered is left alone, and a record the reader deleted is restored, because importing is an explicit request rather than a background sync that has to respect a tombstone. WeRead pagination follows the current skill's cursors; individual request failures are reported without inventing missing facts. Legado import reads only known entities from the ZIP, not a whole-app restore.

Import lists expose source-provided recent reading and note activity timestamps solely for preview sorting; missing timestamps remain unknown and sort last in either direction. Sorting by reading activity, note activity, note count, or title is a browser preference stored independently for WeRead Skill, WeRead Web, and Legado. These timestamps do not create reading events or change imported records.

**Mounting locator report.** Attaching an imported archive to a real book is a separate, read-then-apply flow: a report first, the migration afterwards. The report is read-only and writes nothing. It reads the target through the reader content path chapter by chapter in spine order, because a generated position (`epubcfi(/6/N!/...)`) is addressed by spine index, not by table-of-contents order. Matching is exact first and punctuation/whitespace-insensitive second, and every normalized character keeps its offset into the original text so a tolerant match still yields an exact range. Each record ends in `located`, `ambiguous`, `missing` or `conflict`: a unique match away from existing highlights always carries a position; an ambiguous record reports that it was not unique but still carries the first candidate in book order (chapter ascending, then offset), so a rare mis-merged source record does not lose its place in the text; a colliding record migrates without one. `missing` distinguishes "not in this book" from "this chapter has no searchable text", and located-but-imperfect matches are flagged rather than rejected. No notes, positions or bindings are written by the report.

Mounting recomputes the report inside the apply request instead of trusting the copy the reader looked at, then writes everything in one synchronous transaction: every note and idea moves (with or without a position), reviews and duration facts follow, the archive row is deleted and the binding flips to `mounted`. The transaction re-resolves the target revision and re-reads occupied ranges, and it also tracks ranges used within the same batch, because the unique index cannot see records that do not exist yet. A change of revision or a range collision costs a position, never a row; there is no state where notes moved but duration did not. Mounting cannot be undone by re-importing: the binding, not the archive, is what the next import resolves.

One JSON data export supports the same scopes and optional single-archive selection. It uses the same `books` note groups, `reviews`, `sessions` and `durationFacts` shapes across native and imported data. Exported sessions are their own contract (`ArchiveDataExportSession`), each row carrying its `bookId` plus title/author attribution, because a full export flattens every book's sessions; they carry the raw session facts, not ledger projections. The export is a read-only query — requesting it never creates archives or computes projections. Notes scope includes reviews. Unknown dates and positions are null/omitted. It is not a Bookdock backup and has no restore endpoint. The old reading-record JSON backup/restore route, UI and exclusive contract are removed; normal reading-write receipts and projection maintenance remain.

Re-import identity is scoped to the importing Bookdock user, source, source dataset and stable source-record key. WeRead uses a stable account identity only if the Gateway actually returns one; otherwise the configured key fingerprint is a best-effort namespace and key rotation may form a new dataset. Legado retains its source primary keys, including device id for duration. Source absence never implies deletion.

This section defines the current implementation boundary; older descriptions below continue to describe legacy storage until the corresponding migration/writer is replaced. The code, shared contracts, and migrations are the implementation reference; historical development records are not part of this public architecture document.

### E-ink Lightweight Reader (2026-10)

The e-ink reader provides a dedicated, zero-runtime-dependency reading client served at `/eink` for resource-constrained browsers, including the tested Kindle browser:
- **Text replacements**: E Ink loads the current account's effective rules for the book during open. It shares the Web replacement engine for spine text and TOC labels. Chapter loading and prefetch reuse the transformed text cache, and regexes use a classic Worker with a timeout and a literal-only fallback. Rules are refreshed when the book is reopened.
- **Routing & Device Detection**: `/eink` serves a standalone ES2019-targeted HTML+JS bundle. Hash routes distinguish the shelf from `#/book/:id`, allowing refresh and browser history to restore the selected view. Kindle User-Agent (`Kindle/`) requests to `/` redirect to `/eink` (overridable via `?desktop=1`). Other devices can open `/eink` directly.
- **Shelf layout**: The shelf chooses columns and complete visible rows from the available viewport and uses the resulting capacity for server pagination. Resizing preserves the previous page's first item within the new page, and re-requests the new page without relying on persistent client caching.
- **Client Architecture**: Pure DOM with zero framework runtime. Integrates Foliate e-book engine using standard HTTP byte streaming (`/api/v1/books/:id/reader/manifest` and `/entry`).
- **Typography & Geometry**: Uses single-column paginated flow with device-local margin and line-spacing settings (32px and 1.25 by default), a 3% column gap, and selectable justified or left alignment. Reader styles clear body padding; code and monospace blocks are preserved.
- **Font & Theme Model**: Provides device-native Chinese font switching between 宋体 (Serif) and 黑体 (Sans-Serif / MYingHei). Visual preferences are persisted locally in `localStorage` (`bd-eink-*`) independently of desktop/mobile display settings.
- **Progress Synchronization**: Reading position (CFI and fraction percentage) synchronizes bidirectionally with the account's `/api/v1/progress/:id` endpoint through the existing progress API. Saves are serialized within the Kindle session, and an account identifier prevents a pending write from being applied after an account change. Like the ordinary reader, it does not provide cross-device conflict resolution.
- **Page-turn interaction**: Page turns show a static waiting message after two seconds, subject to main-thread availability, retain at most one subsequent turn direction during an in-flight operation, and offer retry when navigation fails. The first and last pages show boundary feedback. Bottom controls invert briefly and yield a paint opportunity before their actions. Text prefetch targets the next linear section and can be shared with foreground navigation; it is cancelled when the target changes or the reader exits.
- **Clean reading and resources**: A device-local, default-off clean-reading preference applies to reflowable EPUBs; generated TXT keeps its normal reader. Clean reading shares the normal reader's markup sanitization and resource exclusion rules, suppresses embedded imagery, fonts and authored styles, and preserves semantic structure and CFI node positions. Switching modes reopens the current revision at the current content CFI. The e-ink reader bounds its per-book text memo to five items and 4 MiB of estimated string storage; a separate per-book image Blob cache retains at most 4 MiB and 16 entries, with a 2 MiB per-image limit. On a section's last page, the paginator may prepare one next section of known size up to 256 KiB as an adjacent view; it retains at most the current and next sections and releases earlier views on crossing. Backward navigation cancels unrelated forward view preparation. Same-section page turns reuse the visible range, and unchanged reader styles are not reapplied. Generated TXT or clean reading may also prepare a small next section through the EPUB loader. The reader cancels prefetch and explicitly disposes the view and book on exit. It does not persist book content on the device. The HTML entry references the generated script with a content-derived version to prevent stale script reuse.

### Personal and library activity v1 (delivered in v0.6.3; 2026-10-22)

Personal activity includes the author's shared and private ideas and work reviews
when viewed by that author. Visitor projections contain only currently readable
shared content; private rows are always author-only, regardless of profile sharing.
Library activity projects the exact source library's public content, first work
publication, newly readable versions and formally published content revisions.
The same content retains one identity, discussion and authorization model.
Profile activity sharing is independently opt-in and defaults off. Historical
public ideas/reviews retain their known original times; unknown catalog or
deletion history is never fabricated. Reading behavior and standalone posts are
outside this scope, as are new guest entry points and activity unread alerts.

Activity uses transactional, idempotent event references with current domain ACLs
applied before projecting ordinary content or pagination. Edits do not bump
events, and visibility toggles do not create duplicate publications. Book events
identify the actual uploader or operation actor rather than attributing every
change to the original uploader. Batch operations may share a display group.

Management activity adds work trash/restore/permanent-deletion, version deletion,
and deletion of library-visible ideas/reviews and their comments/replies. It is
visible only to the source library's current owner/admin, including after the
target is gone; private content never enters this stream. These records retain
only bounded identifying facts (actor/author references, source/target identifiers,
time, book title and necessary short target label), never deleted bodies, quotes,
images or files. Deleted-object references must survive target deletion; account
deletion must remain possible. Source-library deletion ends this library-scoped
management history. Ordinary content projections hide unavailable targets rather
than exposing these management snapshots. Cascading cleanup does not emit one
management item per dependent object. This is not a general audit log.

Migration 0055 introduces `activity_events`; domain writes use the transactional
`lib/activity-events.ts` helper. Authenticated `GET /api/v1/activity` serves
personal/library views and authorized grouped child pages with viewer-bound
cursors. Catalog group summaries use existing access/hidden-taxonomy predicates
in joined queries, and management summaries use a count plus bounded preview.
The profile and library UI reuse these projections and existing content details.
Activity projection batches may share loaded source rows, owner-safe titles and
existing source-access verdicts within one bounded request batch; permission
results never persist across requests. Profile overview and activity pagination
remain independently cached queries. Profile filter changes replace the current
history entry so the page back action returns to the original entry source.
Private personal items derive from current author-owned content and reliable
original timestamps; they are excluded from all visitor/library/group projections.
Personal cards omit repeated actor identity and mark private items as author-only.
Private sources do not manufacture shared-library links or grant file access.
Library cards retain actor identity but omit the redundant current-library link.
Library activity disables unused catalog and search-author queries while retaining
their existing cache keys for the return to books. Profile settings mount on
demand and reuse the overview bio; profile requests forward cancellation signals.
Archive entry state construction stays pure during Link rendering; exit scroll
capture runs only on actual navigation clicks to avoid recursive router updates.
Detailed historical scope and acceptance evidence belong to the project history.
Earlier no-feed statements describe their original stages; this extension is
delivered in v0.6.3, while any remaining browser evidence gaps are non-blocking
follow-up evidence rather than an unimplemented product slice.

### B-entry ideas and reader discussion

Only a collected B entry may publish an idea as public (`shared` in storage).
Its immutable provenance is the source library, exact library-book-version
listing and BookVersion. Every public read and mutation rechecks that exact
listing through `library-access.ts`; identical content in another library is
never a grant to this discussion. Authenticated non-members may publish after
collecting a readable B. Uncollected direct reads and A/C entries remain private.
Historical ideas remain private. New B ideas default to public, overridden by
the account's last successful new B publication; cancelling, failed writes and
editing never change that preference. Source failure rejects public submission
without changing visibility or discarding the draft.

Private and public ideas use the same cards and discussion UI. Private content,
counts and liker identities are author-only; library managers cannot access it.
Authors edit their own content. Authors and current source managers delete
public ideas/comments/replies through the same UI. Idea deletion removes all
discussion and likes. Comment deletion removes the row and promotes surviving
replies to top level, leaving no tombstone. Replies have one top-level parent and may address another
reply under that parent. Likes are unique per account and target. Making an
idea private retains interactions, hides them from other readers, and permits
them to reappear on republication. Guests never write interaction data.

Ideas record the publication revision, original CFI, chapter identity and quote.
No cross-revision relocation is performed: revision mismatch, missing historical
revision or unresolved CFI disables markers and jumps. Personal notes retain
unlocatable ideas with a visible unavailable-position state. Public discussion
queries are separate from personal annotation queries, exports and AI tools.
Other readers contribute idea markers only, never personal highlight styling.
The reader's `showFriendIdeas` setting uses existing account-synced global and
preset settings (including the preset bound to a book), defaults to true, and never hides own ideas.
No book/library idea directory, feed, notification centre or social graph is added.

`ideas` remains author-owned with user/version cascade references. Discussion
comments and likes inherit the idea's source ACL and cascade
with the idea; likes are account-owned, while deleted comment authors become
null and their comments are removed with surviving replies promoted to top
level; source and revision provenance are retained as plain identifiers.
Account deletion deletes authored ideas and their dependent discussion. Library
deletion hides its public ideas using the existing private fallback; source
listing deletion invalidates public access. Localization must never clone or
rebind public discussion to a local C or another library.

Authenticated non-members with current source read access may comment, reply
and like. Every request rechecks the idea's ACL; guests remain read-only.

Leaving the source library or removing the collected B retains published ideas
and their discussion at the original source. Current source permissions still
govern every public read and interaction. Even removal with personal-data
cleanup preserves source-bound ideas. Localization leaves source-bound ideas
and discussion on the original version; only unbound private ideas follow C.

### Review Markdown editing and managed content files

Markdown remains the authoritative review body. The WYSIWYG editor imports and
exports Markdown through a mature MDAST-based editor, with headings, emphasis,
quotes, lists, links, GFM tables and fenced code. `bodyFormat` remains explicit:
legacy plain bodies stay plain until the author explicitly converts them.
An unchanged import must not replace the original source with editor-normalized
text. Unsupported syntax uses a visible source-editing fallback and retains the
original draft; switching modes never silently drops content. Raw HTML, JSX,
scripts, iframe and arbitrary embeds remain disabled. Comments stay plain text.
Preview and published bodies share one sanitized Markdown renderer; excerpts
come from parsed tokens, excluding block code, images and resource identifiers.
Desktop layout and keyboard editing are primary; narrow screens remain supported.

`content_files` owns each upload through a non-null author `userId` FK (cascade),
domain (`review` or `idea`), stored kind, opaque draft ID,
upload BookVersion context, optional intended content ID and readiness flag.
A ready row either remains an author-only draft or references exactly one
published review/idea through a cascading FK. One upload belongs to one content;
content-addressed blob bytes may be shared by many upload rows. Published review
resources inherit review work authorization, including author-retained reviews;
idea resources inherit exact-listing authorization. File routes use existing
domain access interfaces, never a replacement ACL or another domain's service.
Sources and intended draft targets are plain identifiers, not rebindable FKs.
`content_upload_drafts` records the author's draft context and cancellation state.
Uploads reserve that draft before decoding; cancellation closes it permanently,
so an upload finishing late cannot recreate a canceled draft's files. Draft
contexts cannot change domain, version or intended target on retry.

Images accept JPEG, PNG and static WebP up to 5 MiB, matching the existing default
avatar upload bound. Sharp validates actual decoded format, rejects animation
and caps decoded pixels at 40 million; storage uses metadata-stripped WebP fitted
inside 2048 pixels without enlargement. SVG and active images are rejected.
Ideas and reviews accept images only; PDF, TXT and other file attachments are
rejected. Ideas allow at most 9 images and reviews allow at most 20 images.
Multipart requests are limited to 5 MiB plus 64 KiB of form overhead.
The upload contract accepts only `kind: image`. The stored `attachment`
discriminator and existing file reads remain for previously saved data; this
restriction does not delete or migrate content files.
Qualification is checked before processing bytes and again before association.

Managed references use `/api/v1/content-files/<opaque-id>`, never hash URLs,
machine paths, signed credentials or external image embeds. Reads recheck the
current content ACL, use `Cache-Control: private, no-store`, vary on identity and
return a generic unavailable error without file metadata when access fails.
Changing visibility or losing a source immediately changes subsequent access;
previously downloaded bytes cannot be revoked. Authorization also precedes
metadata projection in archives, cards and notification previews.

Upload reserves a blob reference before storage writes, then marks the file ready
only after success. Saving validates managed references and associates files in
the content transaction; failed saves retain the body and draft files for retry.
Removing references or deleting content removes its file rows. Cancellation
deletes only the author's unpublished rows for that draft, never rows already
published by a racing save. Abandoned draft rows expire after 24 hours in the
existing startup/daily maintenance sweep. Account deletion cascades file rows.
Physical deletion checks the common blob-reference interface, extended to include
all ready and pending content-file references, before deleting shared bytes.
Unreferenced content blobs are reclaimed by the same maintenance orchestration;
no new queue or cross-module service dependency is introduced.
Content-file blobs stay in the existing driver's local asset tier, like covers;
they do not enter the book transfer queue or book LRU eviction. Upload and cleanup
of a content blob serialize within the single server process so cleanup cannot
race a new reservation of the same hash.

Ideas retain their existing plain-text note and quote semantics. Their image
IDs are an explicit shared-contract field, not Markdown conversion; the ordered
ID list is persisted through `content_files.sort_order` so gallery order survives
save and reload. Existing reader cards, detail and private archives display the
same managed image set.
Copy and export retain their current text scope rather than embedding private
resource URLs or adding new export capabilities.

### Persistent interaction notifications v3

The notification center is account-private server state, separate from transient
toasts. V1 covers only idea/review comments, replies and likes. Top-level comments
notify the content author; replies notify only the addressed comment author;
content/comment likes notify that target's author. Self-actions never notify.
A like by the same actor on the same target notifies at most once over its
lifetime, including unlike/re-like cycles.

Interaction writes and notification insertion share one SQLite transaction.
Comment POSTs require a client-generated request ID, reused for retries of the
same draft. Account-private receipts keyed by actor, domain and request ID store
a payload hash and result ID: identical retries return that result, conflicting
reuse is rejected, and deleting the comment does not recreate it on retry.
Notification uniqueness covers recipient, actor, domain, event and interaction
ID. No queue or background worker is introduced.

Notifications store references, never body/identity/source snapshots. Recipients
own read state; recipient or actor deletion cascades. Target IDs have no FK so
deleted targets remain unavailable without rebinding. Every list, count, preview
and target request checks current shared visibility and exact source access with
existing domain permission helpers. Private, deleted and inaccessible targets
are omitted from lists and unread counts; stale links return a generic
unavailable result without identity, body or source metadata. The unread
summary also carries an existence flag (`hasAny`) that only reports whether the
account currently stores any notification rows, including rows whose targets
are temporarily inaccessible; no exact row total is exposed, so recipients
cannot infer the number of hidden records. Restored access
restores retained events with their existing read state. Deleted interactions do
not resolve to a parent or a replacement. Revoked likes are also unavailable;
re-liking restores the existing event rather than creating another. Mark-all-read covers currently readable
events only; a recipient may mark a specific event read without exposing its
target. Receipts belong to their actor and cascade on actor deletion.

Lists paginate after authorization using bounded SQL batches and no total count.
The signed-in global entry polls the unread summary every 30 seconds, refreshes
on focus, and invalidates notification projections after local writes. A false
`hasAny` hides the sidebar entry and closes its drawer. A failed summary request
keeps the entry available for retry. Target views reuse existing cards and
discussions, focusing the exact comment or like
tab. Unresolvable reading positions never substitute a source.

The short-lived unread-count cache is valid only for the same database connection
and unchanged SQLite write count. Visibility, membership and target changes must
invalidate cached counts even when they do not insert or update a notification.

### Reader profile v2

Archive location availability is a source/revision eligibility check; the live
renderer must still resolve the stored position. A failed deep-link resolution,
including an unsupported historical TXT position, reports an unavailable reading
position and keeps the current page. It never guesses a replacement location.

The existing `/profile` page remains the account and reading dashboard. An
optional `userId` search parameter selects another reader, but the page and its
homepage projection are authenticated-only; guest access to the instance does
not grant profile access. The target user's profile setting is an ACL: by
default a profile is public, while an explicit private choice is retained. A
private profile viewed by another account projects only avatar and username.
Public profiles may independently project the reading overview and currently
reading modules; both default to enabled and their disabled choices are
retained. The owner always sees their own bio and reading data regardless of
these public-module settings. The server performs the visibility decision and
the book ACL before serializing the response, so a profile never grants new
content, cover, download, or reading access. Public overview responses contain
only aggregate numbers and never private book identifiers or counts. The
projection exposes currently readable library-visible reviews only on the
review archive surface, never private notes or private reviews.
The owner's global notes archive includes existing highlights, bookmarks and
ideas, filters by exact BookVersion and uses bounded newest-first pagination.
It is authenticated and author-only. Notes survive source access loss according
to existing annotation retention rules; source metadata and reading links require
current access to the exact recorded source. Revision mismatch or missing position
disables reading navigation without guessing or rebinding. Existing legacy CFI
positions may be attempted by the renderer, whose resolution failure must be visible.

Review archives use bounded pagination and current work ACLs before projecting
other readers' entries or counting them. Owner archives retain phase-one lifecycle
semantics. The `/archive` center reuses the same note-archive and
`myReviews`/`readerProfile` projections: per-book tallies keep orphaned
versions as unavailable entries without leaking other readers' titles.
Detail links open the exact review; read-time version provenance is
not a replacement work anchor. Profile and archive mutations refresh their Query
projections; account changes remove them through existing cache cleanup.

### Book reviews (书评) v1

Ratings are half-star steps from 0.5 to 5 (ten buckets, stored as integer
halves 1–10 so no float step is lost); unrated is NULL, never zero. A review
carries at most one optional rating plus one optional text body — at least one
of the two is required. Comments, replies and likes never produce a rating.
An optional short title (plain text, max 100 chars) gives long reviews their
own heading; short reviews may leave it empty. The title shares the review's
visibility and lifecycle and never affects statistics.

A review belongs to exactly one work, never to a file version or a content
revision. A pure private work (A/C) anchors to its private `library_books` row
(private-only visibility, FK cascade with the work). A collected B anchors to
its source work as plain-text `(sourceLibraryId, sourceLibraryBookId)`
provenance — no FK — so two collected versions of the same source work
project the same review, edits apply once, and statistics count it once.
Works from different libraries are never merged by title, author or file hash.
The read-time version (listing, version, revision ids, also plain text) is kept
as provenance for display only and never decides the review's home.

One user holds at most one live review per work (partial unique indexes on
`(sourceLibraryId, sourceLibraryBookId, userId)` and on the private work).
Visibility (`private`/`shared`, worded 书库可见) is shared by the rating and
the body. Private reviews, their discussion, likes and counts are author-only;
managers cannot see them. Publishing a review to the library folds its rating
into the shared statistics; making it private withdraws it while retaining the
hidden discussion and likes for a later republication. New-review defaults
mirror the ideas composer preference under an independent settings key:
first eligible shared publication defaults to shared, afterwards the last
successful new-review choice wins; cancelled, failed and edited writes never
move it.

Review authorization is work-level, built on the `library-access.ts`
primitives but never a copy of the version-bound idea ACL: shared reads and
interactions require the source library to be visible to the viewer, the work
to be live (not trashed/deleted), and at least one currently readable version
of that work (published, effectively visible; managers bypass hidden and
unlisted; guests additionally need the instance switch plus a guest-readable
listing of that work). Provenance names and metadata resolve through the same
per-listing read verdict and degrade to an unavailable state without leaking
hidden, unlisted or otherwise unreadable versions. Creation requires ownership for private works or a currently readable source version for shared works; collection is not required. A trashed private collection does not prevent reviewing a readable source work. When using an active collection, the shared choice additionally requires that collection's source listing to remain readable. Guests read only where the guest conditions above hold and never
write; authors edit their own content; current source managers delete shared
reviews, comments and replies through the same UI (never private content, never
editing another author's content). Statistics, lists and
interactions share one permission scope.

Lifecycle: uncollecting never deletes or re-privates a review — it stays on
the source work under current source permissions. Forking (B→C) leaves the
source review in place; the new local work starts its own private review.
Deleting one source version never deletes work reviews; provenance pointing at
a gone version reads as unavailable without rebinding. Trashing a source work
or losing access closes shared reads and interactions while the author keeps
their own review and its visibility choice; recovery restores shared access
under the retained choice, never by retitling, rehashing or rebinding to a new
library. Library deletion falls back shared reviews to private (same line as
ideas in `libraries.service.ts`), keeping provenance; the author's retained
reviews stay reachable through the minimal personal entry (`GET
/reviews/mine`). Author deletion removes the rating, title, body and dependent
discussion and likes; account deletion clears owned reviews through the user
FK cascade while review comments fall back to the deleted-author handling
below. Explicit content FKs (`reviewId`, comment `idea`-style parent linkage)
cascade with the review; source and provenance identifiers stay plain text so
no database cascade can express the retention rules above.

Bodies are lightweight Markdown (paragraphs, breaks with `breaks: on`,
bold, italic, quotes, ordered/unordered lists, links) stored raw with a
`bodyFormat` of `plain`/`markdown` owned by `@bookdock/shared`. New reviews
write `markdown`; legacy `plain` bodies are never reinterpreted. Raw HTML is
disabled and link protocols are allowlisted at render time (mature parser plus
sanitizer, never a hand-rolled regex parser); the rendered HTML is never
stored. List excerpts are readable plain text derived from the parsed token
stream, not regex-stripped markup.

Review discussion is plain text in the first phase and follows the
idea-discussion shape: one top-level parent per reply chain with an optional
addressee under it, unique likes per account and target, author-only edits,
author-or-current-source-manager deletes, and comment deletion promoting
surviving replies to top level with no tombstone. Interaction notifications
for review comments, replies and likes are covered by the persistent
interaction notifications section below. No feed, social graph,
version-quality score or review-history versions are added.

### Book classification and shelves

Categories and tags are values on a library book entry, not independently
created catalog entities. A category is a nullable path of one or two names;
tags are a deduplicated list of names. Private entries and shared works own their
values, so collection copies a snapshot into the private entry and source changes
do not propagate. Shared work classification remains work-level and does not
change with the selected/default version. EPUB subject extraction is excluded.

Shelves remain flat, owner-managed private-library entities. `shelf_id` is an
independent nullable assignment and a shelf may exist while empty. Shared works
never receive shelves. The private sidebar still offers Shelves, Categories and
Tags; category navigation aggregates full paths from books, and navigating a
root includes its descendants. Old private `shelf` URLs retain shelf meaning;
shared `shelf` URLs retain their legacy category meaning. Unshelved means null
shelf; Uncategorized means a null category path.

Category/tag candidates and counts are projections of books the viewer may
currently list. Their hidden, pinned and manual-order preferences are separate
library-scoped state keyed by kind and canonical value; they can outlive a value
temporarily absent from active books. Hidden and trashed books retain their
metadata and count as uses for lifecycle and bulk operations. Category hiding on
a root covers its full path branch; tag hiding matches the exact tag value.
Value creation time records when its first book membership was added, and value
update time advances when membership changes or the value is explicitly renamed,
pinned or hidden. Editing a book's title or description and manually reordering
the sidebar do not change these timestamps. The 0068 migration preserves legacy
category/tag entity timestamps.
Renaming and clearing a value are bulk book-metadata operations. Clearing a root
clears its entire branch. These operations include hidden and trashed entries.
Shared catalog-wide operations require a library manager. In the unified
bookshelf, operations follow the active source filter and report partial
completion when device and server writes cannot share one transaction.
The 0068 server upgrade runs after category/shelf separation: it converts the
legacy category foreign key to root/leaf names, copies tag relations and
library-scoped preferences, then drops the legacy tables in the same transaction
that records completion. Ambiguous preference collisions and cross-library
references fail the upgrade without leaving a half-converted schema. Device
vault schema v5 performs the equivalent conversion from v4 organization rows
inside the IndexedDB version-change transaction, including existing book
metadata; malformed or unresolvable references abort the upgrade. Editors and
batch operations now send paths and tag names directly, while shelves retain
their entity IDs. Local rename, clear and preference changes share one vault
transaction.

Recommended categories remain a shared static vocabulary with stable English
keys, but selection resolves directly to a path in the edit draft. Saving or
undoing a book changes its values only; it never creates or prunes taxonomy
entities. Existing collection, publication, import, navigation, search, hidden
visibility, sorting, and reading statistics preserve their behavior using the
book values and separate preference state.

On the unified private bookshelf, book detail and edit controls offer the union
of the viewer's device and private-server category paths and tag names, regardless
of the selected book's source. Choosing a value writes only to the book's own
store. A missing or unavailable server does not prevent device books from using
the device choices; shared-library controls remain scoped to that library.

The taxonomy cutover runs after historical shelf/category migrations. It copies
the category paths and tag names from legacy rows, migrates hidden/pinned/order
preferences (including empty values), verifies every active and trashed book,
then removes the old taxonomy entities and foreign-key associations in one
synchronous transaction. A completion marker makes the conversion idempotent;
unresolvable references or conflicting values abort startup instead of silently
discarding metadata. The device vault performs the equivalent conversion in its
IndexedDB upgrade transaction, retaining shelf entities and removing mirrored
server taxonomy identities.

Reading taxonomy statistics first choose one legal current holding per version:
the user's active private card wins, including empty metadata; otherwise choose
one readable shared holding ordered by joining/ownership time, library creation,
library ID, work ID and listing ID. Metadata comes from that one holding. Retained
archive facts without holdings remain Uncategorized. Pending data cleanup remains
excluded even with showHidden. Hidden private cards cannot fall back to shared
holdings. Category totals conserve the same reading facts as summary; tag links
are deduplicated per version/tag, with full duration credited to every tag.

### Library search expressions v1

Library search applies valid drafts after 300 ms of idle input. Enter or the
search button applies immediately. IME composition does not submit. Incomplete
or invalid expressions retain current results; explicit submission reveals a
positioned error. Slow requests show a delayed indicator and stale requests are
cancelled. The input clear button exits the search session and restores its
initial filters, page and scroll position. The first applied draft creates one
history entry and subsequent drafts replace it. Paging, sorting and changing
the result view retain that session; sidebar filters and library changes end it.
Its return snapshot lives in router history state, survives refresh,
and is absent from copied links (which clear only the linked search).

### Page back navigation v1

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
state (like the search return snapshot above) survives same-tab refresh but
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
Name suggestions keep focus in the input: Up/Down cycles the active option,
Enter accepts an active option (otherwise submits), Tab accepts the active or
first option, and Escape dismisses the list. Accepting resumes live search;
navigating options pauses it. IME keys retain their composition behavior.
Fixed lowercase fields are `tag`, `shelf`
(private only), `category` (shared only), `author`, `format`, and `status`
(private reading state only). Operators are `!`, `&`, `|`, and parentheses;
whitespace between conditions is AND. Precedence is NOT, AND, OR. Consecutive
ordinary words form one legacy search term, not a word-by-word conjunction.
Only tag accepts comma lists, with AND semantics. Double quotes protect spaces
and punctuation and accept escaped quotes/backslashes. Repeated fields are
independent predicates. Names match exactly; shared categories accept full
paths separated by `/`. Unknown, empty, ambiguous, missing or malformed values
produce positioned errors without applying the draft or replacing prior results.
Submission reuses fresh list cache data or loads the requested first page once. A successful page
is seeded into the list's exact query cache before URL navigation, so applying
the search reuses that result. Failed or aborted submissions do not seed results
or apply the URL. Text-only expressions do not load taxonomy for name binding.

The shared package owns parsing, bounded structured-expression validation,
name binding and serialization. Web stores the expression in URL `expression`,
including taxonomy IDs and display names, rather than flattening OR/NOT into
legacy parameters. Legacy `q` and filter links retain their literal semantics.
Simple AND predicates project to sidebar/condition controls where one value
can represent the field. Editing such a control replaces that field's predicates.
OR/NOT expressions have no single-condition projection: sidebar and filter
controls add separate AND restrictions outside the whole expression. The expression
remains a removable condition chip; no persistent explanatory banner is shown.
Removing those restrictions preserves the expression.
Clearing search clears the expression; switching libraries clears scoped filters.
Filter changes reset paging and selection; paging alone retains selection.

Server list endpoints accept the same structured expression for items, counts
and every page used in cross-page selection. Compilation uses parameterized SQL
and revalidates taxonomy IDs in the current library. Author predicates match any
effective author. Existing format and reading-status contract enums are reused.
Each shared predicate examines only versions visible to the viewer. Library
authorization, ownership, deleted-state and hidden-state conditions surround
the entire expression and cannot be negated or widened by OR. No schema changes,
saved searches, cross-library search, comparisons or chapter-body search are added.

Private-book detail chips display reading status, optional source, category and tags. Category/tag clicks navigate their independent metadata dimensions; only personal cards may edit them. Details do not display or edit shelves. The existing membership PUT accepts independent shelf/category fields and recommendation drafts; omitted fields and tags remain untouched. Saves invalidate private lists, details, reader, membership, taxonomy counts and batch selection. Shared work details keep category and tags; guests and uncollected versions remain read-only. Category names use the current library taxonomy, with null shown as Uncategorized and failed lookups kept unresolved.

Book detail action rows expose personal reading data directly and use the selected content version for the archive link. The review shortcut opens the caller's existing review, or the composer when none exists; previews, lists and detail lookup use the same visible union of shared reviews and the caller's own review, without duplicating an own shared review. Private publishing/forking and shared version uploads remain in the existing overflow menu with their original permission checks.

Displayed metadata in private details supports right-click editing through a small field dialog: title, authors, description, publisher, publication date, language, ISBN, subjects, and series with its index. Existing filter/copy/expand actions remain on left click. Only title and authors are card-local and editable on collected shared versions; revision metadata remains immutable there. File identifiers, format, size, timestamps and word count remain read-only. Optional fields may be cleared; title remains required. A metadata write preserves all unrelated bookmeta keys: the PATCH replaces the whole bookmeta object, so the client merges the editable fields over the stored bookmeta and leaves identifier/rights/contributors and other unowned keys untouched. The dialog validates with the shared bookUpdateSchema and uses the existing mutation/cache/notification path, retaining its draft on failure.

Metadata restore is draft-only: single-field and reset-all actions fetch a read-only source value and replace the open draft, never writing on fetch. Saving submits the draft through the existing PATCH path; cancelling discards it. Private A/C restore the current file: the latest revision blob is re-parsed for EPUB built-in metadata, with missing title/author falling back to the existing filename inference only when title normalization is enabled, and the preview marks file vs filename provenance separately. TXT has no embedded metadata: the generated EPUB OPF (filename inference, current edit values, or Unknown/zh-CN generator defaults) is never treated as source; only filename inference supplies title/authors and every other field reports missing. A collected B restores the exact bound shared version's current effective title/authors (sourceLibraryId + sourceLibraryBookVersionId, verified against the card's bookVersionId), never a collect-time snapshot, the work default of another version, or another library; other fields stay non-editable. Shared version editing restores that version's current file the same way, writing the result as that version's own values without touching other versions, categories/tags, covers, or revision history. Shared works have no editable work-level metadata: the work row's title, authors, description and cover are a projection of the default version, refreshed whenever the lead version's metadata or cover changes, when the default version changes, and when a version is deleted or moved. Publication metadata follows the same rule — a shared version's publisher and the rest resolve from the parsed file plus that version's own override, never from the work row, whose `meta` is dropped at startup; a work meta patch writes the default version instead. Neither the full shared editor nor the right-click single-field dialog therefore offers a re-inherit action; clearing a version override reveals the parsed file, and scalar overrides that are null still fall back onto the projected work row. Source reads reuse the existing permission boundaries (private ownership, shared version readability including trash/hidden/unlisted/membership, metadata-manager gate for catalog versions) and leak no source content on denial; failures keep the draft and offer retry instead of clearing fields, and late async responses never overwrite newer user edits.

### Metadata lookup and editing

Online metadata lookup is an explicitly initiated, single-provider read; applying a result only updates the open edit draft and existing book and version write permissions remain authoritative. Douban search returns candidates from its public search page; selecting one retrieves that book's public detail page. If details fail, the search result stays selected and a notification reports the failure; deselecting and selecting it again retries. Access restrictions and unrecognized pages are reported as failures rather than empty results. Empty provider fields never clear a draft. Built-in providers use fixed endpoints and bounded responses and timeouts; personal sources use the sandbox and network policy described below. Google Books credentials belong to the authenticated user and are encrypted at rest. Search sends the entered keyword to the selected external provider. Cover import uses the existing cover validation and draft/save path, with provider-specific restrictions for built-in sources and a public HTTPS policy for personal sources.

Personal metadata sources: each authenticated user manages their own installed sources, independently of other users and instance administrators. Sources are installed from a GitHub repository (recording the selected reference and resolved commit) or a ZIP containing a manifest and a self-contained JavaScript entry. A source provides search and may provide detail lookup. It returns candidates for the existing metadata lookup workflow under a `personal:<sourceId>` provider id and cannot directly modify books. Sources run in a QuickJS sandbox with a host-proxied bounded fetch (HTTPS-only public addresses, size and time caps).

An optional manifest `variables` array declares per-source inputs. Migration `0073_personal_source_variables` adds storage for these declarations and preserves existing installations. Overrides use the owner's settings under `personal-source-vars:<sourceId>`. `GET` and `PUT /api/v1/integrations/personal-sources/:sourceId/variables` resolve the installation by owner and report only whether each secret is set. Secrets are encrypted at rest and are available to the installed code at execution time. Replacing or removing an installation clears its overrides. Packages without declarations continue to use API version 1.

The six first-party providers are implemented in `packages/shared/src/metadata-sources`. Both kinds of source receive `context.fetch` and `context.variables`. Personal entries also retain the global `fetch` binding for existing packages. The server imports first-party modules directly and retains their HTTP handling, credential storage and cover policy. The native bundle exposes the first-party registry for JavaScriptCore with a host-provided fetch and WHATWG `URL` and `URLSearchParams` globals. See ADR-27 in the [decision index](#10-architecture-decision-records-adr).

Plain-text descriptions from WeRead, Qidian and Bangumi retain source whitespace; whitespace-only values are omitted. Metadata lookup compares descriptions without trimming meaningful whitespace when replacing a draft. Source responses have a size limit, but descriptions are not silently truncated. HTML-based provider and EPUB parsing retain their existing source-specific behavior.

WeRead credentials belong to the authenticated user and are encrypted in a dedicated user settings record. Its connection can be reused by future user-authorized imports without sharing one user's key with another. Metadata lookup lets users choose the comprehensive search scope or the ebook search scope, with the last selection remembered in the browser. Each search sends one request, extracts book entries from its result groups and fetches the selected book's details. Comprehensive results may contain fewer candidates per category than the ebook scope. On detail failure, the search result stays selected and can be retried by reselecting it. Nonempty detail fields supplement search fields, and applying them updates the editable draft. The integration does not read personal bookshelf, notes or progress for metadata lookup.

Catalog editing retains full imported descriptions in the draft. Before starting any save requests, it rejects changed descriptions exceeding the catalog's 4000-character limit and identifies the affected version so the user can edit it; it never silently truncates imported text.

Metadata field actions use compact icons inside input controls. Restore and inheritance actions appear only when the current effective draft differs from the respective target; inherited values participate in comparison, while explicit empty overrides remain empty. Inherited placeholders show the value without a follow-work suffix. Hover and keyboard focus preview the target; touch opens a preview with an explicit apply action. Inheritance remains distinct from copying a source value.

Restored catalog fields keep explicit emptiness: empty authors and descriptions are written as the version's own values, and a null publication-metadata key masks lower layers while disappearing from the effective metadata response. The shared editor starts from each version's resolved values, so there are no inheritance placeholders; restoring a missing title leaves an invalid draft until a title is supplied. Source restore controls are disabled while fetching or after a failed refresh, even if a previous source snapshot remains cached; safe translated error reasons and file-versus-filename provenance remain visible.

Right click pins the existing cover-editor overlay in private details. The cover image stays mounted while the toolbar visibility changes, preserving its loaded state. It stays visible after pointer departure until an outside click or Escape dismisses it; a palette menu consumes Escape first. Upload, removal and placeholder-palette selection save immediately through existing hooks, keep the confirmed artwork while pending, and refresh private lists/detail plus reader detail on success. Collected versions support private cover overrides and their removal (which reveals the inherited cover), but not revision-level palette writes. Read-only and uncollected views expose no cover editor. Shared-library managers may right-click displayed metadata or the cover to edit the currently selected version only. Version metadata shortcuts preserve raw unrelated meta keys; a shared version's values are the source of truth, since the work row only mirrors the default version. The full shared editor holds one form per version plus the work-level category and tags, and reuses the private detail's category/tag popovers, including category recommendations now available in shared catalogs. It edits and scrapes the selected version only, and tells readers that catalog cards follow the default version. Shared cover shortcuts upload a version cover or remove the version's own cover; the removal action is not offered for a version that only displays the projected work cover. Removing the default version's cover clears the projected work cover, and the projection is a one-way copy, so it never falls back to the previous lead's artwork or to the value it is about to overwrite. Works published before this rule are backfilled once at startup. No placeholder palette writes are offered. Cover display includes effective version artwork for TXT. These shared writes refresh catalog, personal book projections and reader/detail caches before reporting success; failures retain the confirmed value and draft. Contributors without manager rights and ordinary readers have no shortcut writes.

Desktop paginated text selection supports mouse drag continuation within one spine document. Holding a non-empty selection near an outer page corner for 450ms turns one spread without animation; continued dwell repeats after 1200ms. Corner sensing includes the adjacent margins outside the content viewport. Once selection starts, the paginator owns its visible focus and scroll position, preventing native drag autoscroll from racing controlled page turns. The original anchor remains fixed. Release, cancellation, actual window focus loss (not focus transfer into a chapter iframe), navigation, geometry changes, and flow changes cancel pending turns. Selection stops at the document boundary: native DOM ranges and annotation CFIs remain single-section. Touch selection keeps its existing behavior. The reader adapter commits the final selection, including releases outside the content iframe.

Selection toolbar geometry is captured in main-viewport coordinates after selection settles in either flow. All selected fragments are transformed and clipped to the visible reading region before choosing the fragment nearest the selection focus. Single-line selections prefer placement above; multiline forward selections prefer below the final visible fragment and backward selections prefer above the first. Initial placement evaluates both sides, the visible selection's outer boundaries, and small horizontal shifts to minimize selected-text overlap while keeping the complete action/style group inside the reading region. In scroll mode, the action/style toolbar then retains its horizontal position and direction, follows the live range's vertical displacement directly without updating React selection state, and clamps the complete group at viewport edges. It hides while the range is outside the reading region and reappears on return. Selection, layout and toolbar-size changes recompute placement. Editors and idea overlays retain their existing positioning lifecycle. Paginated multi-column layouts prefer the focus column when the group fits there, falling back to the reading region when it does not. Popup dimensions use the rendered bars, including narrow-screen constraints. Touch selection retains its existing commit timing.

> Last updated: 2026-10-03 · This document is the authoritative architecture blueprint; the code follows it. When an architectural decision changes, update this document first, then change the code.

---

## Design Principles

### Sidebar, home and taxonomy v1 (implemented functionality, 2026-10-04)

The delivered product slice is summarized by the rules in this section; current
implementation follows the shared taxonomy and permission boundaries described
above.
Taxonomy directories and sidebar entries share their context menu, count-to-menu capsule and touch/keyboard entry points. Directory management is available per item without a management mode. Grid drag sorting uses the same preferences and permissions, retains the complete identifier set when searching and only reorders categories within one parent. Selection mode follows the book-home control, changes entry clicks into selection and disables dragging; batch actions remain deferred.
Taxonomy item menus expose one Edit action. Category editing combines name and parent changes in the existing atomic write; private shelves and tags edit their names. Dialog titles describe editing rather than renaming, and parent selection retains the two-level restrictions. There is no separate Move action.
Sidebar category rows have no dedicated expansion-arrow column or empty placeholder. Entering a root category expands its children; clicking the current root again toggles expansion without navigating or closing the mobile drawer. Expansion is handled only by row clicks, including for read-only readers; context menus contain item management actions only. Child rows use indentation alone; trailing hidden/count/menu positions remain unchanged. External category navigation expands the selected root or its parent, while taxonomy refreshes preserve manual collapse.
Direct category, shelf and tag navigation selects a browsing view. These view identifiers are not removable filter chips and do not trigger Clear Filters. The home header does not repeat a library/category breadcrumb. Clearing additional search, format, reading-status, author or series conditions retains the current view and its category scope. Further presentation of two-level category context is deferred until UI polishing settles it.
Category scope is controlled by an Include subcategories switch inside the existing filter panel, only for a selected shared root category with visible children. It defaults to on (subtree); off selects direct scope. It has no standalone home control, filter chip or active-filter indicator and is retained by filter reset.
Taxonomy directories display category roots as responsive groups, two across on wide screens and one on narrow screens. Each group has one outer border, a clickable root heading and compact child entries, shown expanded by default. Roots without children have no empty child area. Flat shelves and tags use the same compact entry styling in a responsive grid; context menus, selection and sibling-only sorting retain their existing behavior.
Directory selection supports explicit pin/unpin, hide/show and confirmed deletion through existing per-item authorized endpoints. Roots and children are selected independently. Select All adds name-matching entries only, excluding ancestors retained solely as search context. The floating toolbar follows book-home selection styling, locks selection while executing, clears successful ids and retains failures for retry. Mixed states expose both target actions. Deletion preserves books and existing category promotion semantics; no taxonomy batch API or merge/reparent operation is introduced in this slice.
P0–P4 functionality is implemented locally; the plan records automated and
disposable-instance evidence. Final UI polishing and manual browser acceptance
remain pending at the user's request. Private shelves and all tags remain
flat. Private and shared categories have at most two levels; both levels accept works. The
server rejects non-root parents, self/cross-library parents,
and moving a category with children below another root. Rename and reparent are
one transaction. Deleting a category keeps works (SET NULL) and promotes its
direct children to roots. Existing anomalous data is never silently flattened.

Catalog lists accept `categoryScope=direct|subtree` (default `direct` for existing
clients). `none` always means uncategorized. Web explicitly requests `subtree`
for a selected shared root unless the user chooses direct scope; private categories always use subtree. Category and
one tag combine with AND. `bookCount` remains the direct visible-work count;
`subtreeBookCount` includes descendants. Counts exclude trash and use catalog
visibility, including existence of a published version for non-managers; shared
works count once regardless of their version count. Personal shelves retain the
private card counting unit. Taxonomy counts do not depend on additional filters.

Web URL state adds `directory=shelves|categories|tags` and `categoryScope=direct|subtree`.
Directory state never enters API list filters or query keys. Entering a directory
preserves books filters, paging, view and selection; choosing an entry changes
only that filter and resets paging. Switching libraries or trash clears selection
and scope-specific filters. Sidebar panel, expanded roots and per-panel scroll
positions are session UI state scoped by user and library; directory lookup text
is separate from book search. The sidebar has fixed navigation and account areas,
one middle segmented list and directory icon, with no search/sort/create rows.
The library dropdown has no search and a fixed discovery footer reusing the
existing discovery dialog. Mobile panel changes/expansion keep the drawer open;
navigation and directory entry close it.

Category paths are reused by upload context, publishing, work edit,
details and batch organization; private shelf selectors stay flat. Upload dialogs
keep their context-derived destination without an editable destination selector;
appending a version preserves the bound work classification. Category
management and shared work organization remain owner/admin operations. Member
upload capability does not confer taxonomy management, and shared trash remains
owner-only. Hidden ancestors affect descendants without rewriting their own
hidden flags; changing or deleting an ancestor must explain visibility effects.
Sorting/pinning stays within siblings; reorder still submits every category id.
API state remains in TanStack Query, with existing stable taxonomy query keys.
Shared work details have an independent query under
`['libraries', libraryId, 'catalog', 'detail', libraryBookId]`: moving a work out
of the current catalog filter must not revert an open detail to its click-time
snapshot. Taxonomy/work writes invalidate catalog, private details, reader
`['book']` and batch-selection caches. Private reordering includes hidden ids
from an owner-only complete read before submitting, with optimistic rollback.


1. **KISS / first principles**: inline first; only extract into functions when logic repeats ≥3 times or a single block exceeds 50 lines. Avoid over-abstraction.
2. **Evolution over prediction**: reserve interfaces only where "expensive to refactor and definitely needed" (storage driver, error-class, album-of-mapping parsing, API versioning, multi-user schema); everything else is YAGNI.
3. **Contract first**: frontend and backend share a single source of truth for types + validation (`@bookdock/shared`) to eliminate drift.
4. **Cohesive extractable modules**: the server is organized by domain modules, key capabilities exposed via interfaces (StorageDriver, FormatRegistry); only extract packages (e.g. `@bookdock/db`, `@bookdock/storage`) when the same capability is genuinely needed elsewhere.
5. **Self-hosted first, privacy first**: data is byte backup-able; default single-process single-binary container; server-held secrets are encrypted at rest and never exposed to the browser.

### UI/UX Design Language & Core Goals

Bookdock's visual and interaction design embodies a **"Restrained, Tactile Minimalism (人文主义数字书房)"**—balancing literary warmth with modern geometric clarity.

- **Dual Aesthetic Metaphor**:
  - *Library (Curated Gallery)*: Orderly, book-first presentation. Covers take center stage with Morandi tone palettes and spine binding details; typography pairs literary serif headings (`Songti` / `Source Han Serif`) with modern geometric sans-serif metadata (`Inter` / `PingFang SC`).
  - *Reader (Ambient Canvas)*: Absolute reading immersion—the interface dissolves into a pure paper canvas (`--bd-read-bg`). Controls are translucent frosted sheets (`backdrop-blur-md`, 1px hairline borders) that summon quietly on demand and tuck away completely during focused reading. Data-dense flyout menus are the exception: they use opaque cards, because a translucent panel over a high-contrast page bleeds its own content through the rows.
- **Visual Tokens**: Low-saturation warm neutral tones (`stone-*`); nested proportional radiuses (`rounded-2xl` containers/islands → `rounded-xl` buttons → `rounded-full` capsules); 1px hairline borders (`border-[var(--bd-read-accent)]/80`) paired with subtle ambient shadows.
- **Reader dialogs**: The reader supplies its occupied left width to dialogs through React context, including dialogs portaled to `document.body`. On desktop, reader-dialog backdrops cover only the visible reading region and center their panels there; the sidebar stays visible and interactive without dismissing the dialog. Touch layouts keep their existing centered or bottom-sheet placement. Dialogs outside the reader retain viewport-wide backdrops and centering.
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

---

## 1. Monorepo Overview

### Book download representations

- Every signed-in book download entry opens the same dialog, bound to a specific readable version. It offers EPUB/TXT and original/edited content where supported. Uploaded EPUB files are downloaded unchanged; edited EPUB output remains limited to TXT-source books. Both source formats support original/edited TXT using the caller's effective replacement rules before serialization. Guest download restrictions and hidden/revision read authorization remain unchanged.
- Private uploads retain exact uploaded-file hash deduplication. A Bookdock-generated EPUB may additionally identify its TXT source in the current user's private personal entries: its package identifier is only a candidate hint. Compare every non-directory ZIP entry's name and uncompressed bytes against either the candidate's latest stored artifact or its current plain EPUB export. ZIP timestamps/compression do not matter; changed body, package/spine, resources or replacement output must fail verification. This deliberately conservative comparison can miss older exports after metadata/cover changes; it is not general EPUB normalization. No persisted fingerprints or historical backfill are required. A verified correspondence returns an advisory without writing files, tags or book rows; the upload UI names the existing book and offers explicit continuation, which creates a separate EPUB entry. Exact-file deduplication still takes precedence, including on continuation. Never search other users or shared-library listings for this advisory.
- TXT export walks EPUB spine documents once, skips navigation documents, and preserves headings, paragraph boundaries, internal line breaks, scene separators, notes and captions. It never infers chapters from filename ordering or duplicates whole documents for TOC fragments. Ordinary predominantly Chinese paragraphs receive two full-width spaces; ordinary English paragraphs have blank-line separation. Headings are unindented, chapter boundaries have two blank lines, and structured content keeps its line breaks. No implicit punctuation, case, numeral or private-use-character conversion occurs. Image-only books report that no text can be exported.
- Format/content choices are remembered only after a successful download, per account on this device. Unsupported remembered combinations fall back to supported choices; the first download defaults to original EPUB. The dialog owns preparation/error state and prevents duplicate requests. The selected download target is transient UI state, never an API-data cache. Download dialogs remain mounted outside transient card menus; nested dialogs handle Escape and focus at the topmost dialog.
- EPUB heading line breaks are presentation: TXT joins them with spaces and recovers an empty heading from its `title` attribute. Prose, poetry and note line breaks retain their structure. Cover-only pages are omitted using package/body cover semantics or an image-only page with a sole Cover/封面 label; pages with substantive text remain exportable. These transformations occur after replacement matching.


| package | role | primary stack |
|---|---|---|
| `@bookdock/shared` | pure types + zod validation + API contracts + error codes + constants, **zero runtime deps exc. zod** | TypeScript 5 |
| `@bookdock/server` | API service, data access, storage, format parsing | Hono 4 / Drizzle / better-sqlite3 / jose / nanoid |
| `@bookdock/web` | browser entry (SPA) | React 19 / Vite 8 / Tailwind 4 / TanStack Router / TanStack Query / Zustand |
| `@bookdock/extension` | first-party file-drop uploader and Web reader handoff; independent version/build | TypeScript / esbuild / browser extension APIs |

**Package-splitting strategy**: do not pre-extract `@bookdock/db` / `@bookdock/storage`. The server is organized as cohesive modules + interfaces so future extraction is "move files + change imports" rather than a rewrite. Trigger for extraction: a second consumer (CLI / Tauri / Flutter) actually needs to reuse the capability. The released extension is a separate, independently versioned app in this workspace, not a second entry point inside `@bookdock/web`; a future second consumer may still justify a narrowly scoped reader-core extraction.

---

## 2. `@bookdock/shared` Contract Design

`shared` is the single source of truth. Split by responsibility, barrel-exported.

```
packages/shared/src/
  index.ts         # re-exports only, no logic
  constants.ts     # BookFormat enum, sort fields, pagination caps, error-code string constants
  domain.ts        # domain model interfaces: Book / Shelf / Tag / ReadingProgress / User / Annotation / Settings
  contract.ts      # per-endpoint Request/Response shapes (DTOs), named {Action}{Resource}{Req|Res}
  schema.ts        # zod schemas (aligned with domain), shared validation
  errors.ts        # ErrorCode union + ApiErrorBody + error→HTTP status mapping
```

Conventions:
- **domain.ts** = database row shape (snake→camel resolved by Drizzle mapping). **contract.ts** = wire shape; the two are decoupled so fields can be hidden/renamed later.
- Error codes are string constants (`'BOOK_NOT_FOUND'`, etc.); HTTP status mapping is centralized in `errors.ts` and never scattered across routes.
- API paths are uniformly prefixed `/api/v1` (see §5).

### Rule transfer files (TOC rules + global text replacements)

- Envelope: `{ kind: 'bookdock.toc-rules' | 'bookdock.text-replacements', formatVersion: 1, rules: [...] }`. Single-rule and full exports share this shape; only the array length differs. Array order is the export order; no database sort values travel in the file.
- Field whitelist only: TOC keeps `name, enabled, patterns[]` with per-level `level, regex, replacement, enabled`; replacements keep `name, group, pattern, replacement, isRegex, applyTo, enabled`. No user/book/rule ids, timestamps, `seedKey`, overrides, anchors, or effective flags.
- Flow is local validate + preview → user confirms → server re-validates → one transactional batch save. Export may reuse the loaded Query data; a failed query must never export an empty cache as "all rules". Preview shows count, config, original state, final names, and conflicts; v1 allows renaming only (no per-row selection, editing, overwrite, or merge). Save forces `enabled = false` for every imported rule (TOC keeps per-level enabled flags); the file's top-level `enabled` is display-only.
- Names compare trimmed-exact, case-sensitive, within one rule class (replacements across groups too; empty replacement names never conflict). File-internal and existing-name conflicts propose `name (import)`, `name (import 2)`, …; final conflicts block confirmation. Lengths still follow the 200-char limit.
- Whole-file reject on JSON/type/version/field errors, invalid regex, gapped levels, or over-limit files (2 MiB, max 500 rules, same on client and server) with per-row field reasons; never save a valid subset. Batch inserts run in one transaction; any failure rolls back. Never call single-create endpoints per row.
- TOC regex validation uses native `RegExp` with the scanner flags (including disabled levels) plus level-continuity checks; replacement regex validation keeps `compileReplacementRegex`. Validation never scans book text.
- Ownership: guests and signed-out users are rejected; users only export/import their own rules.
- Export validates the same format and limits before downloading; an oversized or invalid export reports an error instead of producing an unrestorable file. Import reads actual request bytes with a bounded reader, independent of Content-Length. TOC initialization and the batch insert share a transaction after file validation. Replacement name conflicts consider global pattern rules only.
- An uncertain save refreshes the list and locks the current preview against resubmission; the user closes it and checks the list before starting another import. Existing replacement order is backfilled by creation time; preserving historical chained output is not required for the current single-user deployment.
- Rule-list edit mode supports selection, selected export, and confirmed batch deletion. Normal rows show only enable switches; normal headers keep import, full export, and create. TOC edit mode retains handle-only sorting and exposes restore-built-ins (append missing presets without resetting existing rules). Empty TOC lists can still enter edit mode. Selected export follows displayed order. TOC sorting drafts retain ids only and reconcile with fresh rows after edits, deletion, and restoration.
- `POST /api/v1/toc-rules/batch-delete` and `POST /api/v1/replacements/batch-delete` accept `{ ruleIds: string[] }` (nonempty unique ids) and return `{ data: null }`. Validate every target within one transaction before deleting anything; reject guests, missing ids, foreign-user ids, and, for replacement batches, book-scoped or point rules. Replacement overrides follow the existing cascade deletion. Failures leave selection available for retry; successful deletion clears selection and retains edit mode. No schema migration is required.

**Current domain model**:
- `User(id, username, passwordHash?, disabled, avatarKey?, createdAt, updatedAt?)` — `avatarKey` is the content-hash addressed avatar blob key (`<hh>/<sha256>.<ext>`, stored at `avatars/<key>`); physical files are reference-checked across users before deletion, including account deletion. JPEG/PNG/WebP retain their existing lazy 256px-wide `.thumb.webp` thumbnail and original-byte fallback. GIF uploads retain their original bytes and generate an animated `.gif.thumb.webp` plus a static `.gif.first.webp` before updating the user reference. GIF thumbnails preserve frame timing and loop count, fit within 256×256 per frame without enlargement, and are limited to 2 MiB. GIF input is limited to 2048px per side, 200 frames, and 40 million cumulative decoded pixels; malformed or over-limit GIFs are rejected without truncation or original-byte fallback (`AVATAR_INVALID_IMAGE` / `AVATAR_ANIMATION_TOO_LARGE`). The default upload limit is 5 MiB, configurable through the existing environment variable. `GET /avatars/:key` defaults to the thumbnail, `?size=original` returns untouched bytes, and `?size=static` returns the first-frame thumbnail for GIFs (the existing thumbnail otherwise). Share-card previews and exports use the static variant. Variants retain private immutable caching and are deleted with the original once no user references the key. Avatar mutation updates the current session and invalidates account/member queries; idea detail selects its current entry by ID rather than retaining a stale author snapshot.
- `Book(id, userId, title, author, authors, format, filePath, coverKey?, size, meta, createdAt, updatedAt, deletedAt?, shelfId?)` — `shelfId` is the book's single shelf (FK `shelves.id`, `ON DELETE SET NULL`); `null` = 未分类 (a legitimate state). A book belongs to at most one shelf. `authors` is the full author list (`string[]`, max 10); `author` mirrors `authors[0] ?? ''` as a derived-at-write scalar so sort/filter/search keep working on one indexed column, exactly like `books.title`.
- `Shelf(id, userId, name, sortOrder, createdAt, updatedAt, pinned)` — `name` is unique per user after trimming surrounding whitespace; `updatedAt` records membership changes only, `pinned` is an orthogonal sidebar pin-to-top flag, and both are included in sidebar list responses
- `Tag(id, userId, name, sortOrder, createdAt, updatedAt, pinned)` — user-defined order for the library sidebar; new tags are appended and the list endpoint returns this order; `name` is unique per user after trimming surrounding whitespace. `updatedAt` records membership changes only, and `pinned` is an orthogonal pin-to-top flag
- `Settings(id, userId, key, value)` — the `ui` value holds only `{ fontPreferences?, fontOrder?, coverFit?, coverRatio?, readingTimerMode?, manualTimerGraceMinutes?, ttsEngine?, ttsServiceId?, ttsVoiceId?, ttsRate?, ttsAutoNext?, ttsFollow?, readingConfig?, customThemes? }`. `fontPreferences` is keyed by stable system/builtin/uploaded font ids and `fontOrder` is a list of those ids; these preferences control display name, visibility, and display order without turning non-file fonts into database rows. `readingConfig` is the sole carrier of reading preferences — the flat reading fields travel in `{ global, presets[] }`. The global snapshot includes theme mode, the day/night default theme IDs, the global appearance (per-slot selections, CSS mode, highlight adds/removals) and reader chrome/behavior, while preset snapshots contain layout, fonts, reader chrome and behavior only — theme and appearance keys are global-only, so the `ui` row must not grow flat copies of them; the historical 43 flat duplicates were accepted by the schema, persisted, and then never read back, and their bounds/enums had already drifted from the client. A newly added key must be backfilled by `READING_PROFILE_DEFAULTS` (or the static/derived rule in `resolveProfileSnapshot` for the three `readingMode` mirror fields) or every config blob written before that key existed resolves it to `undefined`. A `profile` value carries `{ showStats?, showShowcase?, showPublicStats?, showPublicShowcase?, isPublic? }`: `isPublic` is the server-enforced homepage ACL (default public), while `showPublicStats` and `showPublicShowcase` independently gate the public reading overview and currently-reading modules (both default enabled). The legacy `showStats` and `showShowcase` values remain as a fallback for previously saved explicit off choices, but the owner view always returns its complete overview and currently-reading data. Public projections expose only aggregate overview numbers and viewer-readable reading books; public homepage access does not grant content, download, or cover permission.

Clients can conditionally replace `readingConfig` or the personal theme library `customThemes` through `PUT /api/v1/settings`. Send `expectedReadingConfig` or `expectedCustomThemes` with the corresponding raw value from the last read, or null when absent. The server checks both preconditions before writing any settings and returns `READING_CONFIG_CONFLICT` on a mismatch. The client can reload and reapply the specific edit to the new base. Preconditions are optional for existing clients and are never stored.

**Setting ownership.** Every setting has exactly one owner, and localStorage is only ever the device's cache of it, never a second source of truth. Reading preferences are owned by `readingConfig`; library-home and library-view preferences by the `library` value; profile-page preferences by the `profile` value. The split between per-user and device-level follows the surface that owns the control: preferences on the library/library-management cards follow the user, while view preferences inside a reader or profile panel (notes sort and display types, share-card cosmetics, sidebar scroll offsets, reader toolbar/sidebar width, grid columns, page size) are device-level and deliberately stay in localStorage. `bd-notes-sort` and `bd-share-card-prefs` carry that decision in code comments; keep new panel-level preferences consistent with them. `bd-reader-sidebar-scroll-v1` is the one device-level key keyed by book id, so a shared browser shows another account's scroll offset for a book — cosmetic only, no data crosses. Device-level keys are the ones logout must preserve; logout clears the rest, because a shared browser would otherwise hand one account another's reading and profile preferences. The `library` value carries library-management preferences (`{ normalizeTitle?, shelfSort?, tagSort?, bookSort?, view?, hiddenLibraryIds?, libraryOrder?, gridCardFields?, readingStatsEnabled?, recentlyReadStyle? }`; omitted values use defaults): sidebar sort preferences support manual/name/book-count/recently-added/recently-updated modes and direction, while book-list sort/view defaults are saved per user. `gridCardFields` is the per-user set of fields a grid card renders (`title`/`author`/`progress`) and is the single source of truth for card text — there is no separate "card text on/off" flag, because the two used to be kept in sync by a setter side effect and the flag was synced while the set was not, so a card's text preference silently failed to follow the user across devices. `readingStatsEnabled` and `recentlyReadStyle` (`off`/`covers`/`cards`) gate the reading-stats banner and the recently-read shelf on the library home. `PUT /settings` merges the `library` object as a whole (`{ ...current, ...library }`), never a hand-written field list: an allowlist silently drops any field added to the contract but forgotten here. `hiddenLibraryIds` is a per-user sidebar preference, not an ACL: a joined shared library id listed there is dropped from that user's sidebar rows while the API keeps listing it, and Settings → 我的书库 still lists it with a 显示 action in the row menu, so hiding can never strand a library. The personal library is deliberately not hideable — it is the way back to your own books — and the sidebar ignores any stale id naming it. `libraryOrder` is the reader's manual order for the joined shared libraries, stored per user (a column on `libraries` would be global and would move every reader's sidebar). `GET /libraries` returns shared libraries by when *this* reader joined — the membership row's `createdAt`, or the library's own for an owner — oldest first; `libraryOrder` is applied over that in the client, and ids it does not mention (a library joined after the last drag) keep the join-time order and land at the bottom, which mirrors the `max(sortOrder) + 1` rule shelves use. Settings → 我的书库 renders the same order and offers a reset back to the join-time default. The library view resolves explicit URL state, then per-user server settings, then built-in defaults; dragging a shelf/tag returns that sidebar to manual mode. The device-localStorage tier sits between the server and the defaults **for guests only** — a guest cannot persist settings, so it is their only writable layer, but a signed-in user reading that tier would inherit whatever the previous session on a shared browser left behind (a guest's sort order becoming the owner's default), so signed-in users skip it entirely. While title normalization is on, upload/metadata reset preserves embedded title/author values and fills each missing field from the file name (`lib/book-title.ts` strips noise brackets, site suffixes and author markers, and prefers leading `《X》`), so `books.title` remains the single derived-at-write source. `GET /settings` also injects the effective instance-level `uploadMaxBytes` (owner-editable via `instance`, falling back to the `UPLOAD_MAX_BYTES` env default) for client-side display and pre-check; `settingsUpdateSchema` strips it from PUT bodies so it is never persisted.
- Reader keyboard shortcuts are an account-owned property in the synchronized user settings value. The browser cache is keyed by user ID; guest shortcuts remain local to the guest session and are never uploaded. Cross-tab settings messages carry the sender's user ID and are ignored unless it matches the receiving tab's authenticated user, so a stale tab cannot apply one account's settings to another. Reader shortcuts are suppressed while any reader modal marker or modal/alert dialog is active.
- `InstanceSettings(key, value)` — instance-level KV, no userId (see ADR-12)
- `Annotation(id, userId, bookId, cfiRange, cfiAnchor?, type, color, style, text, note?, chapter?, chapterHref?, createdAt, updatedAt)` — `chapterHref` preserves the TOC item's stable href so annotations remain distinguishable when chapter labels repeat.
- `ReadingArchive` import identity — source/dataset/book key and known cover URL; imported title remains an independent archive with no library-book relationship. Imported note/review identities use partial unique indexes; `highlights.cfi_range` is nullable for unknown positions.
- `ReadingDurationFact(id, userId, archiveId?, granularity, date?, durationSeconds, aggregationRole, overlapGroup?, source, sourceNamespace, sourceRecordKey, observedAt)` — one model for imported real-granularity totals and day buckets. Book facts reference the user's archive. Only `book_day`/`account_day` have dates. Only `book_total`/`book_day` are written; the account-scoped enum members exist for legacy rows and importers emitting them are rejected as unattributable.
- `TextReplacement(id, userId, bookId?, matchType, pattern?, replacement?, enabled, applyTo, ...)` — user-global pattern rules and book-local point patches share one table; per-book pattern overrides live in `text_replacement_overrides`. Pattern rules use Legado-compatible matching semantics: literal matching is exact by default, regular expressions are case-sensitive by default and may opt into case-insensitive matching with inline flags such as `(?i)`. Point patches remain exact snapshot anchors and always target content. Only user-global pattern rules participate in import/export; book-scoped rules and point patches are rejected, never promoted by dropping fields.
- `TextReplacementOverride(id, userId, bookId, replacementId, enabled, createdAt, updatedAt)` — per-book enablement for replacement rules. Global pattern execution order is the persisted list order (a dedicated `sortOrder` column; newly added and imported rules append at the end); the settings page must not re-sort it newest-first or by group name. A caller's personal order (`settings.replacements.order`) permutes only the global pattern ids it names and keeps every other rule — notably book-scoped patterns and point patches — in the position its definition order gives it, so reordering the settings list never changes when a book rule runs.
- `Font(id, userId, scope, family, fileName, format, contentHash, size, createdAt)` — uploaded fonts; `scope: user|instance` (instance = owner-shared, visible to all users); physical file content-hash deduped, ref-counted on delete (see ADR-13). The web font catalog also exposes stable system and CDN-builtin entries; user-level display-name/enabled overrides and display ordering live in `Settings.ui.fontPreferences` and `Settings.ui.fontOrder` so users can hide or reorder any font without deleting shared assets.
- `TocRule(id, userId, seedKey?, name, enabled, sortOrder, patterns, createdAt, updatedAt)` — user-owned TXT chapter presets; `seedKey` identifies product-provided presets for safe backfill and restore, while `patterns` stores one configured level per array position. TXT scanning compacts unobserved levels to contiguous output depth for the current book, so a missing parent pattern cannot force all matched child headings to remain nested. Legacy content-based seed backfill is one-time only: imported copies always store `seedKey = NULL` and must never be re-identified as built-in on later list/restore reads.
- `books.meta.tocExcludedChapterIds` — per-book TOC boundary overrides. These stable `ch-<offset>` ids suppress selected detected boundaries without changing the global preset; rebuilding merges the suppressed boundary's text into the preceding chapter, with the synthetic leading `序章` handled as a merge into the first real chapter. `tocExcludedLeadingText` preserves that leading text's source order across EPUB recovery.
- EPUB uploads preserve the source TOC hierarchy when the EPUB has an NCX or EPUB3 navigation document: parsed chapter levels are persisted in `books.meta.chapters[].level`, and the Legado projection derives its supported volume markers from those levels. Legacy EPUB rows are upgraded lazily on their first chapter-list read by re-parsing the stored EPUB once; the migration only changes derived chapter metadata and never rewrites book content.
- `coverPaletteId` — user-pinned placeholder-cover palette, validated against shared `COVER_PALETTE_IDS` (Morandi tones). In the versioned library model, an unset palette falls back to a deterministic hash of a stable cover-palette key, initially the immutable `bookVersion.id`; snapshot publishes carry that key forward so a new published `BookVersion` does not repaint the same coverless book. The key is not a library work/card id. Shared-library cards and collected private references therefore keep the same color. The pin is decorative and ignored while a real `coverKey` image exists. Legacy `books.meta` and current revision metadata are both exposed through `BookListItem.coverPaletteId` so grid cards do not need full metadata. Picking happens in the edit dialog's cover overlay (palette popover) and saves through `bookUpdateSchema` with the rest of the draft; there is no in-UI revert-to-auto.
- Book covers retain their original blob. `GET /books/:id/cover` serves a cached, at-most-480px WebP thumbnail by default; `?size=original` serves the source image, and `?download=1` adds an attachment filename. Missing thumbnails are generated on demand for older books, while SVG covers remain in their original format. A thumbnail is deleted only when its original cover blob has no remaining book references.
- TXT append is a two-step preview/commit flow. The preview parses the candidate text with the book's effective TOC rule, predicts a continuation point from the last 1–3 existing chapter nodes (including volume/chapter hierarchy), and returns every candidate boundary so the user can override the prediction. Commit accepts the selected normalized-text offset, discards only the candidate prefix before that boundary, then rebuilds the derived EPUB; the existing prefix remains byte-for-byte structurally stable so its CFI, bookmarks, and annotations stay valid. On success, the web mutation updates and invalidates both the library detail cache and the reader's `['book', bookId]` cache so a subsequent reader entry uses the new `updatedAt`-versioned file URL immediately.
- `ReadingRecord(id, userId, bookId, date, durationSeconds, wordUnits?, wordState, coverage, factVersion)` — user-owned versioned daily projection of the reading ledger. Version provenance survives content deletion. Known effective fragments split at recorded local day boundaries; untimed entries retain their declared date.

### Reading ledger facts and projections

The single-book trend chart retains its daily progress-increment meaning. The daily projection stores `progressDelta` separately from cumulative distinct coverage, using recorded session dates and the existing revision scale/fallback. Re-reading can increase this daily increment without increasing cumulative coverage. Editing, deleting, replacing sessions, and rebuilding projections maintain the same metric.

`ReadingSession` and the date-only baseline retained in `ReadingArchive` are
the authoritative personal reading facts. `ReadingRecord` remains the daily
additive projection used by cross-book statistics; it is not a second source
of truth. The versioned reading projection adds traceable session/date/hour
contributions and compact daily, hourly, and book summaries. Every projection
row is scoped by `userId`; session references are foreign keys, while
the book-version identity remains durable text provenance so personal facts can
survive source deletion.

Projection facts have three independent versions: the monotonically increasing
fact version changes when the user's ledger facts change; the algorithm version
identifies the rebuild/rounding rules; and the content-basis revision identifies
the revision used for current coverage/word interpretation. Reads require a
complete matching projection. A missing, stale or failed projection is an
error state, never an empty statistic. Rebuilds calculate from sessions and
archive baselines and atomically publishes the result inside one SQLite
transaction. Ordinary session writes update only the changed session's
contributions and the affected dates, hours, and book summary; the full
rebuild is retained as the repair/reference path. Content-revision triggers
mark affected user projections stale, so the next read or write rebuilds them
before serving or extending the new content basis.

Time contributions are split using the session's recorded IANA timezone and
actual fragments, including DST and non-integral offsets. Date-only legacy
facts contribute duration to a date but never to an invented hour. Hour
summaries expose cumulative duration and distinct contributing dates separately.
Word totals retain a fixed integer micro-word precision and a known/partial/
unknown state; averages use stored numerators and denominators rather than
adding averages. Coverage is an interval union for the current content basis,
so rereads add volume without duplicating coverage.

The single-book API separates `overview` (lifetime completion and coverage context),
`stats` (range-scoped daily/hourly distributions and additive totals), and
`sessions` (stable cursor pagination of unique session entities). The session
page is ordered by persisted `sort_date`, `sort_started_at` and `id`, with an
index matching that order; date-range membership still comes from contribution
dates. Date groups
are presentation only: a cross-midnight session can contribute to several
dates but is returned and edited once. Export reads the complete fact ledger
independently of the paged UI query. All three responses carry one opaque data
version for comparison; clients invalidate and refetch after a fact or content
basis change.

### Shared-library publishing boundary

Content maintenance is authorized against both the library relation and the
version link kind. A collected `kind: shared` entry is read-only even in the
reader's own private library; library-scoped append, TOC, editor and metadata
restoration endpoints cannot use it to revise the shared source. Missing version
links are rejected rather than treated as new-upload permission checks.

The instance `allowUserUpload` switch governs uploads into private libraries
only. Explicit private targets, implicit private uploads and cloud imports use
the same policy; the instance owner bypasses it. Shared-library uploads and
cloud imports follow the target library's contributor permissions independently.
Uploads do not grant metadata rights over existing works: merging tags into an
existing work, whether adding a version or reusing a duplicate, requires
library-manager permission. A member may still assign tags to a new work.

Anonymous sessions remain read-only. The POST reader search and text-batch
endpoints are read operations, explicitly allowed through the mutation guard
only with `reader=1`; they still enforce the current guest, library, listing,
visibility and revision checks before serving content.

Publishing is a snapshot action, not a transfer. An owner or admin of a shared
library may publish one private A entry from their own private library. The
private entry remains intact, while the target library receives a new
`BookVersion` and first `ContentRevision` that reuse the source revision's
content Blob. The new shared-library link is `kind: personal`, because A/B/C
describes private-library entries; its `sourceLibraryId` and
`sourceLibraryBookVersionId` remain empty because the shared library owns this
content directly.

The source must be a non-trashed private A entry with a current revision and
content file. Target categories and tags are always resolved in the target
shared library. Publishing the same current content into the same target
library is idempotent and returns the existing work/version link; it does not
create another shared card. Private shelves, tags, progress, annotations,
bookmarks, and reader settings are never copied.

The publishing dialog remembers the last successfully used target library per
signed-in user on the current device. On each open it accepts that preference
only while the user can still manage the target, otherwise it selects the first
eligible library. Cancelled or failed attempts do not replace the preference;
target categories and tags are selected afresh for each publish.

The current transition model keeps `library_books.user_id` as the actor that
wrote a shared-library catalog row, including a publish action. It is not an
ACL field: shared-library authorization continues to use the library owner and
membership role. A future contributor/reviewer model may split this into
explicit creator and submitter fields.

### Library selection and pinning

The home view determines the unit of a pin. A private-library card represents
one book version, so its pin stays on that private version link. A shared-library
card represents one work, so its pin belongs to the shared work and applies to
all of its versions. Pinned cards lead every sort mode; the selected sort orders
cards within the pinned and unpinned groups. Version order and default-version
selection are separate concerns and do not use pins. Existing shared version
pins migrate to a work pin if any version of that work was pinned.

Selection persists across pages and filters within the same library and trash state. Batch
actions use every selected identity, including identities on other pages and filters.
Switching libraries or entering/leaving trash clears the selection because private version ids and shared work ids are not interchangeable and trash offers a different action set. Changing shelf/category/tag/search/sort only resets the range-select anchor, never the selection.
"Organize" edits a private card's single shelf or a shared work's single
category and its library-scoped tags together. A tag shown on none, some, or
all selected entries respectively starts unchecked, mixed, or checked. Clicking
an unchecked or mixed tag adds it to every selected entry; clicking a checked
tag removes it from every selected entry. Untouched tags are preserved per
entry. Shelf/category changes apply only when the user explicitly chooses a
target.

The batch action labeled "Delete" follows each selection's ownership: private
A/C entries use the owner's trash setting, while a private B reference is
removed immediately and optionally clears only that user's reading data.
Deleting a shared work soft-deletes it into the library trash while the
library trash switch is on (default): any manager (owner/admin) moves a normal
work there, existing private B references keep provenance but read as
unreadable until restored, and only the library owner lists/restores/empties/
permanently-deletes it or edits its trash settings. While the switch is off
there is no trash: manager deletes hard-delete directly. Versions listed by no
library are deleted with their
database-backed personal reading records. Batch confirmation reports the
distinct effects before any write.

### Shared-library trash boundary

Trash is deletion with undo, never a visibility switch: trashed works are
excluded from every normal read for every relation (catalog, counts, Legado,
ext, direct version reads all treat `deletedAt IS NOT NULL` as `NOT_FOUND`).
Only the library owner opens the trash (`GET catalog?trash=1`), restores,
empties, permanently deletes, or changes `trashEnabled/trashAutoCleanDays/
trashMaxBytes`. Admins never see or operate the trash UI; their delete only
moves a normal work into it (or hard-deletes while disabled). Members never
see it. Trash auto-clean reuses the private rules per library (retention days,
then oldest-deleted-first capacity), triggered lazily on the owner trash list
plus a boot sweep; disabling the switch permanently deletes the current trash.

### Application undo

Undo is one volatile, user-scoped opportunity per browser session, represented
by an opaque server-issued receipt. The server stores recovery data and checks
ownership, expiry and post-operation state inside the database transaction
that restores it. Receipts expire 120 seconds after issue. Responses include a
per-user generation and absolute expiry so delayed responses cannot replace a
newer opportunity and the client never advertises a receipt beyond its
server-confirmed deadline. The operation's ordinary success notification
is augmented with the undo icon; partial success may also offer undo for the
successful changes while retaining failed items in the selection. The undo entry is
bounded by a 10-second notification lifetime and the absolute receipt deadline;
pointer/focus pauses do not extend server validity. A failed undo clears the
client opportunity and reports that undo did not complete. While a
restore request is running the notification stays visible until its response.
On success, the notification becomes a regular short-lived success notice. Removing
the focused undo control must also release the notification's focus pause, since
browsers may not dispatch blur when a focused node is removed. Closing the
notification or changing account clears the browser opportunity, and responses
from an earlier auth session are ignored. Receipts are not durable or
synchronized; successful duplicate requests are acknowledged without restoring
twice, and server restart invalidates receipts.

The supported operations are private-library shelf/category assignment, tag
membership changes, pinning, card hiding, moving a card to trash, and deleting
reader notes. A single detail save
that changes both classification and tags uses one `/books/:id/organization`
request and one receipt, so both changes undo together. Shelf moves from the
library hook use `/books/batch/organize`, which captures successful changed
rows in one receipt and preserves its per-item success/failure summary. Other
batch operations also use one
receipt containing only successful changed rows; the notification reports
success/failure counts. Retrying only failed rows is a new operation: if it
changes state, it replaces the prior receipt and its notification, and its
receipt covers only the retry's changed rows. Card-trash recovery uses the
existing restore path and is available only when user-data cleanup was not
requested; that deletion variant suspends personal reading data and is
intentionally not undoable. Reader note deletion is a soft delete: restoring a
deleted highlight or bookmark clears its deletion while restoring the record's
previous update time, and re-creating a note at the same spot before undoing
is an idempotent no-op. Batch note deletion (`POST /annotations/batch-delete`)
issues one combined receipt over the deleted records and reports
succeeded/failed counts; a partial failure keeps the selection for retry.
Idea deletion is not undoable because it cascades comments, likes and image
files as a hard delete. Deleting a shared-library work (or its last version)
issues a receipt to the manager or owner who performed the deletion: the undo
replays the owner restore with a narrow exception — the original actor must
still satisfy the manager check, and the work must still carry exactly the
recorded deletion state; an owner restore or permanent deletion in between,
or a demotion, reports a conflict. The trash page's restore action itself
stays owner-only. Recovery patches only affected
fields/relations. Tag receipts record per-book membership deltas rather than
replacing the full tag set. Any later write to a receipt's affected state
makes that item conflict instead of overwriting it. Permanent deletion, empty
trash, reading state, content changes and redo are not supported.

A private B with a readable source can be forked into a local C:
the same card keeps its work, shelf and tags, but its version link swaps to a
new independent `BookVersion` (a fresh revision reusing the pinned blob, no
physical copy) with `kind: 'local'` and cleared source binding, so local-only
operations (re-toc, append) become available on it. Forking requires the
source to still be readable — an unlisted source or a deleted/lost library is
an admin revocation, and forking past it would defeat that control. The
forker's own `User x BookVersion` reading data moves to the new version; the
shared copy is untouched.

A content write — appending, re-chaptering, or pushing a private source into a
shared version — moves **every** holder's `pinnedRevisionId` to the new revision
in the same transaction. Re-chaptering covers both the private and the shared
rebuild cores, and both metadata resets (private and catalog): any path that
appends a `content_revisions` row moves the pins with it, so a pin can never
lag behind the newest revision again. Migration `0037` repairs the pins the
deleted re-pin flow left behind: every shared pin older than its version's
newest revision is moved forward once, and from then on the writers above keep
it there. Collecting seeds `book_states.read_revision_id` with the pinned
revision, so a freshly collected card (pin == newest, nothing changed) is not
reported as updated before its first read. There is no follow-up action: a pin left behind would
keep serving bytes the write just replaced, which is what the old re-pin button
existed to resolve one reader at a time. The pin therefore stops being a choice
between readers and becomes a plain "where is this card", and what a reader is
told instead is a per-account fact: `book_states.read_revision_id` records the
revision that account last opened, so `hasUnreadUpdate` on the detail response
is true exactly when the newest revision is not the one that reader saw.
After successful rendering, the reader acknowledges the resolved revision via
`PUT /api/v1/books/:id/read-revision`. Progress writes never acknowledge content.
The file request carries that revision id and rejects a changed revision, so a
concurrent append cannot acknowledge bytes the reader did not load. Detail and
reader queries refresh on opening; the reader latches the notice from its own
fresh detail response before acknowledgment clears the cached mark. Once rendered,
it emits one `notify.info` toast through the shared notification system, using
the default duration and dismissal behavior. Detail only — a list row has no
business carrying a notice. A card whose own bytes it owns (A, C) can never fall behind
and is never marked.

That also settles progress: everyone is now reading content the write just
produced, so every stored CFI describes the previous chapter map and the
shared-holder progress policy clears all of them, relying on the reader's existing
`fraction` fallback. Percent and fraction survive; only the exact position is
re-derived.

Revision retention: only the newest revision per `BookVersion` is ever read
(private reads resolve latest, shared reads resolve the moved-forward pin),
so older revisions have no product use. `pruneOldContentRevisions`
(`books.service.ts`) keeps the latest revision per version plus any revision
still pinned by a library card, deletes the rest, and collects blobs nothing
references anymore. It runs in the boot/periodic sweep (`index.ts`), never
inside a content-write transaction, so a write can never strand its own
previous bytes. `book_states.read_revision_id` is plain text precisely so a
pruned revision dangles into "has an update" instead of violating a
constraint.

### Hidden (visibility) boundary

Hiding is a visibility switch, never deletion: hidden rows stay intact and are
excluded from normal listings. Shared-library read access follows the same
visibility rules; owners keep direct read access to their own hidden private
books, as described below. Three levels compose with AND — a row is listed as
visible only when `!work.hidden AND !categoryEffectiveHidden AND
!anyTagHidden AND version.status = 'published'`:

- `library_book_versions.status` (`published|unlisted`) is the version-level
  hide. Managers always see and read unlisted versions (badged); everyone else
  gets `NOT_FOUND`, never metadata. The UI word is 隐藏/显示 everywhere; 下架 is
  retired vocabulary for the same flag.
- `library_books.hidden` is the work-level hide, covering all its versions. It
  is independent of the version flag at every version count: neither endpoint
  writes the other, so a one-version work behaves exactly like a many-version
  one. The shared catalog marks a hidden work and, for multi-version works, the
  presence of hidden versions in both grid and list views; private library
  cards each represent one version and mark their own hidden state.
- The two hides resolve at read time into one effective state, and every
  surface that shows a hide indicator must read that same state. A work is
  effectively hidden when `work.hidden` is set, when
  `isWorkEffectivelyHidden` resolves true through a hidden category or tag, or
  when its selected version is unlisted. The catalog exposes the taxonomy
  verdict as `CatalogBook.effectiveHidden`, and every list, row, card and detail
  surface keys its indicator off `work.hidden || work.effectiveHidden` rather
  than the direct flag alone — a list that badged a work the detail dialog
  called visible is the same bug in two places.
- The verdict also names its cause: `hiddenReason` (`direct` > `category` >
  `tag`, first win) plus `hiddenVia` (nearest hidden ancestor category name,
  or the hidden tag names the work carries). Menus and details share one
  frontend helper (`getHiddenCause`) to turn the cause into a short label
  (分类已隐藏 / 标签已隐藏, 书架已隐藏 in private vocabulary) and a tooltip;
  taxonomy-hidden controls stay inert and never write `hidden` on top of the
  taxonomy hide. Cover badges keep their generic mark and borrow the same
  tooltip.
- A visibility control must act on the layer it names. For a one-version work
  the detail dialog hides or shows the work; with several versions it acts on
  the selected version only. A taxonomy-derived hide has no work-level flag to
  clear, so the dialog keeps the same hide icon, disabled, and puts the reason
  in its tooltip — it must not grow a second control shape for this state, and
  it must not offer an action that would write the wrong layer.
- `library_categories.hidden` / `library_tags.hidden` are persistent taxonomy
  hides: hiding a category hides its whole subtree (children inherit from any
  hidden ancestor) and every work filed under it; hiding a tag hides every work
  carrying it. Works filed under/tagged later are hidden automatically, so a
  hidden category behaves as a private section. No bulk backfill is needed
  because the rule is evaluated at read time.
- Shared libraries are asymmetric: owners/admins always see hidden rows
  (badged), members never do. The exemption is symmetric across all three
  levels — a work hidden directly, hidden through its category or tag, or
  through an unlisted version is listed and readable for a manager, and absent
  for a member. The badge still marks it; the exemption is behavioural, not
  visual. In a private library, hidden rows are excluded from normal library
  listings by default, but the owner retains read access and can open a hidden
  book through a direct link. Hiding controls library entry points, not the
  owner's permission to read their own book. The optional `showHidden` display
  toggle only changes whether hidden rows appear in library listings. The Web
  remembers this preference per account in
  local browser storage only, defaults to off, and restores it only after a
  confirmed authenticated session. Logout/session expiry immediately collapses
  hidden content without deleting the account's preference; another account or
  a guest never inherits it. The legacy global `bd-reveal-hidden` key is ignored.
  This is a display preference, not an unlock credential or authorization grant;
  it changes no book/shelf/tag hide flags or shared-library permission rules.
  List/search, taxonomy, detail, recent reads and statistics caches must switch
  together, discarding stale hidden-inclusive results. A hidden private book
  remains readable by its owner even after the display toggle is closed.
  Direct links never enable reveal. Session
  expiry collapses immediately even when saving is no longer possible. The Legado
  book source reads with `showHidden` set, because it deliberately lists hidden
  rows in the owner's own external reader.

Reading position fields live in the `books` row; progress history and interval data live in storage files under `DATA_DIR`.

### Reader startup readiness

Reader startup resolves account settings, the book-bound profile and per-book overrides before
creating the first chapter. Renderer settings are seeded before mounting, not replayed after
the first `rendered` event. Only the selected fonts are awaited in the chapter document, with
a bounded fallback; initial navigation settles before content is exposed, timers start or
progress writes resume. Cached account settings remain usable during background refresh;
uncached failures expose retry rather than mounting with unknown preferences.
Core reader CSS is synchronous and independent of external font imports. A font
timeout may reveal fallback glyphs, but never unstyled book content. Connected
chapter documents must expose the computed reader-style marker before reveal;
the final document and font stylesheet are rechecked after startup navigation.

### E-ink progress account binding

An e-ink progress request may include `expectedUserId`; a mismatch with the authenticated account is rejected. A changed position must not inherit chapter metadata omitted by the writer; chapter labels and indices are optional hints associated with that position. Reader TOC positioning waits for the initial renderer navigation to settle, while an explicit pending TOC selection remains usable during loading. Position updates do not provide cross-device conflict resolution.

### E-ink reader image delivery

The revision-bound reader entry endpoint accepts an optional `imageVariant=eink` for e-ink raster-image requests. JPEG, PNG, WebP and GIF images exceeding 1200 pixels on either axis are proportionally reduced before delivery, without changing the source EPUB. Images within the limit are returned unchanged. Animated oversized images that cannot be safely resized are rejected instead of falling back to the original. The service preserves alpha and raster format, bounds decoder input, conversion concurrency and in-memory derived-image caching, and checks book access and revision before any cache lookup. A failed conversion returns an error rather than silently returning an oversized original. Ordinary readers and other resources keep their existing behavior.

### Reader content delivery

If optional EPUB NCX or navigation entries are unreadable or exceed the 4 MiB startup entry limit, the EPUB index builds the table of contents from the spine.

Readable EPUB and generated-TXT sources are resolved through the existing book
ACL and current content revision before reader bytes are served. The books
module exposes a manifest of ZIP structure and startup files, bounded raw-entry
reads, and bounded text batches over the existing `StorageDriver`; the format
module owns ZIP indexing and safe entry extraction. Derived indexes are
rebuildable and keyed by immutable source blob identity, with both count and
estimated-byte limits in memory. Compressed ZIP entry bytes are bounded before
range reads; stored sizes, archive ranges, decompressed output and CRC are
checked. A bounded in-memory raw-entry cache is shared by Web and Legado.
Neither cache grants access or retains old revisions after source deletion.

The Web reader uses account, book, revision, format-version and entry scoped
browser caches. Derived text additionally uses a markup-cache version: changing
layout hints must not reuse earlier XHTML just because the source revision and
wire format are unchanged. Raw resource caches retain their source identity;
upgrading derived text does not require deleting existing browser records.
Its foreground, search and prefetch work shares a bounded scheduler. Requests
have a 30-second per-attempt timeout and at most one transport/5xx retry;
search items larger than the background byte budget may run alone while
charging only that fixed budget. Foreground callers use a batch result once
text reaches memory, without waiting for IndexedDB persistence; a foreground
caller joining an unresolved batch gets its own cancellable consumer lease and
waits for at most two seconds before using the single-entry endpoint. Explicit
access revocation blocks later reads from session and Foliate memos while
leaving already-rendered text in place. Access revocation, content revision
changes, and unavailable revision targets are handled without toast notifications.
An unavailable target retains the current text and opens the latest table of contents.
Shared
sessions use view leases, while individual scheduled reads have separate
cancellable consumer subscriptions. A shared transport is aborted only after its
last consumer leaves; removing the last queued consumer removes that task. Auth
transitions, including cross-tab account changes, invalidate
in-flight work and warm per-tab reader sessions, and prevent stale responses
from repopulating persistent content caches. During migration, only classified
transport or endpoint-availability failures may use the existing Range
reader. Permission, revision and missing-source errors never fall back. A
revision-change response must be recorded and stop background prefetch. On the
next user navigation, the reader must refresh access and the manifest, then
replace reader structure only after the target is reliably reconciled. Equal
source content hashes preserve an exact position. Existing exact-href matching
remains available for ordinary EPUB spine navigation; generated TXT EPUBs are
the exception because their filenames are ordinal and shift after chapter
insertion or deletion. Without an explicit correspondence for those generated
books, the reader must retain the old-revision view and ask the reader to
choose from the new table of contents. A replacement renderer is staged in a hidden host and only
becomes current after its first successful render; initialization failure keeps
the prior host and its revision-bound peripheral state. Dynamic resource loads
are individual consumers and are cancelled with their element/document owner.
Exact implementation and acceptance status are tracked in the reader delivery
plan.

Browser reader-cache LRU maintenance reads a separate lightweight metadata
store for text and media sizes and access times, then applies eviction and
metadata updates in one IndexedDB read/write transaction. Existing cache
records are indexed into that store during a versioned upgrade with cursors;
their text and binary payloads remain readable in the original stores. A
same-tab budget check is coalesced, while IndexedDB transaction serialization
coordinates concurrent tabs without a custom lock protocol. The limit is an
eventually enforced target: simultaneous writers may temporarily exceed it,
and quota or blocked-upgrade failures leave online reading on the network path.
Image-dimension hints required for a chapter response are prepared before the
response; rebuildable derived-index persistence and disk-budget maintenance
run asynchronously with bounded, per-source coalescing.
After a content write publishes its blob and revision, the books domain may
enqueue that immutable source for shared ZIP-index and startup-structure
preparation. The in-process queue has one background worker and at most 32
waiting sources, deduplicated by content hash (or blob key when unavailable).
Queue saturation and derivation failure are best-effort skips: they never
change the write result, and a foreground read can build or join the same
in-flight preparation. This prepares EPUB structure only; it does not prefetch
full-book text or media, preserve old revisions, change read authorization, or
replace reference-checked source deletion. Memory preparation and atomic
derived-index disk persistence are distinct completion points.
Legado consumes the same raw entries and retains its per-user chapter
projection and resource URL behavior. Verify browser, real-client, and
deployment behavior separately from unit tests and type checks.

### EPUB media delivery

EPUB audio/video entries use a separate same-origin authenticated media endpoint
bound to the current readable book revision and normalized ZIP entry path. The
endpoint rechecks current read authorization and revision on every request,
including cache hits. It serves the uncompressed media bytes with single-range
HTTP semantics; text and ordinary resources retain the existing bounded entry
endpoint and its 32 MiB limit. The media resource ceiling is 1 GiB per entry and
the independent prepared-media disk cache targets 1 GiB. Existing synthetic
delivery samples exercise media up to 8 MiB; the larger limit allows 32× the
former entry ceiling, while an equal cache target bounds derived storage to one
maximum-sized resource before eviction. These are server
resource safety limits, not promises that every browser/device can decode a
format or that a cache target is synchronously enforced during active reads.

The server prepares an immutable media file on first use by streaming the ZIP
entry through stored-copy or raw-deflate decoding into a temporary file, checking
declared length and CRC before atomically publishing it. Preparation is
single-flight per content hash and entry; distinct preparations run one at a
time. The cache budget reserves each in-progress entry's full declared size,
including its temporary output, before decompression starts. A request that
disconnects aborts a preparation once no other request is waiting for it. If a
new request arrives while that aborted task is still cleaning up, it waits for
the old task to settle and then starts a fresh preparation; it never joins the
canceled task.
Prepared cache identity excludes user and revision labels because authorization
and current revision are resolved before it is consulted. Failed preparations
remove temporary files and can be retried. Opening a cache file and registering
its active-transfer lease share the eviction lock; active leases protect the
opened file until the response stream closes, including on Windows. This permits
a cold read to wait for full decompression while keeping the large uncompressed
resource out of process memory; it does not promise decompression-time streaming.

The reader rewrites only EPUB audio/video sources to the direct media URL.
Native controls request metadata first and the browser requests media bytes on
play/seek using Range; ordinary chapter resource prefetch never fetches media
payloads. Media Overlay cue playback uses the same revision-bound endpoint while
retaining cue timing, highlighting and playback ownership. Existing Blob-based
resource APIs remain for images, fonts, small resources and controlled legacy
fallbacks. Renderer teardown, chapter/source changes and playback stop release
media element sources. Native video load errors restore the existing retry
control and loading-state cleanup; delayed button restoration is tied to the
current load generation and canceled on errors or retries. Automated checks
cover the endpoint and preparation;
browser/device playback, throttled-network seeking and real external-storage
behavior remain operator acceptance tasks.

The current forward text window targets 256 KiB of uncompressed text across at
most 16 original body files, selected in spine order from manifest entry sizes.
Cached and shared in-flight body files count toward coverage. A single next
chapter above the target may be fetched alone when it remains under the existing
single-entry prefetch safety limit; oversized or unknown next entries stop the
window. Windows may span multiple batches, each retaining the existing eight
item and server byte limits. A completed batch never advances the window. The
window does not fetch a fixed rear range; navigation recomputes forward coverage
and fills only missing content. Images keep their independent small-image
budget across the whole window, and audio/video are not prefetched with body
text. The nearest missing chapter is sent in the first small batch so a distant
chapter cannot delay its response. Candidate traversal stops as soon as a
window limit or a safety boundary is reached. These values are
engineering starting points pending performance measurement, not tuned optima.
When clean reading is effective for the current reflowable EPUB, the same
resource-skip policy used by the foreground Loader also filters opportunistic
image prefetch; fixed-layout EPUBs retain the existing clean-reading exception.
Clean reading also omits optional image-dimension preparation from entry and
text-batch requests. The batch contract defaults this option on for older
clients; the entry query does the same when omitted. Raw source entry caches
remain shared, while derived-markup caches distinguish whether dimensions were
included in the response.
The classified Range compatibility fallback does not have manifest entry sizes,
so it conservatively prefetches only the immediately following linear spine
file rather than consuming every later candidate.

### Reader book-style boundary

The reader separates format-specific book layout semantics from renderer safety
rules. TXT books are generated from plain text by Bookdock and have no authored
layout to preserve, so reader text settings (line height, paragraph spacing,
indentation, letter spacing, and alignment) are always applied to TXT content;
`overrideBookLayout` does not change that result. For EPUB books,
`overrideBookLayout` is the explicit boundary: when it is off, authored text
layout remains authoritative; when it is on, the reader's text settings and
extended compatibility rules are forced over authored layout. The settings
control remains shared and visible for stable UI behavior, even though it has
no additional effect on TXT.

Chapter-title layout is a separate reader preference: alignment (start,
center, or end), size relative to body text, and spacing above and below the
title. The spacing uses body-text units, so changing title size alone does not
change either gap. These preferences apply to generated TXT chapter headings
in both reading modes. In EPUB they apply with `overrideBookLayout` or clean
reading enabled and only to a heading that can be identified from the book's
TOC; unmatched content keeps its authored style outside clean reading. They do
not change in-body subheadings or
page geometry. Existing reading profiles without these fields resolve to the
generated TXT heading's previous appearance.

Page geometry (content width, gutters, columns, and viewport padding), theme
synchronization, and safety compatibility for overflowing media, fixed-width
legacy content, and unsupported pagination remain renderer-controlled in both
modes. Font family remains independently controlled by `overrideBookFont`,
with TXT using the reader fallback because generated TXT content has no
authored font family.

`cleanReading` is a reading-profile boolean and follows the same effective
resolution chain as the other profile keys: a user-scoped BookVersion override,
the bound preset, the device active preset, then the global snapshot. Its
effective value is passed into the renderer; the renderer never reads the
profile store directly. It applies only to reflowable EPUBs. TXT keeps its
existing generated-EPUB behavior, and fixed-layout EPUBs ignore the value and
do not expose the control.

For a reflowable EPUB, clean reading is a renderer input boundary rather than a
post-render hide-only flag. The EPUB loader blocks stylesheets, fonts, image and
audio/video resources before entry bytes are read, and the markup transform
removes source style/resource attributes while retaining text, headings, links,
footnotes, lists and tables. Bookdock's stylesheet then supplies the user's
normal typography and layout settings, with simplified table structure and
hidden media. Source presentation elements retain their positions in the body;
their styles and resource references are cleared without removing the elements.
Normal and clean parsed-book/resource caches are isolated; the
raw chapter-text cache remains shared and unmodified so search, replacement,
conversion, AI text and CFI/annotation text anchors keep their existing source
order. Toggling the value rebuilds the existing view with the saved CFI/fraction
and keeps the existing loading mask and stale-renderer guards.

Reader theme selection separates the user's mode intent from the effective
reading theme. The mode is `system`, `light`, or `dark`. The OS chooses the
applicable daytime or nighttime slot in system mode. Each slot can reference
any saved theme, regardless of its palette. A system-theme change resolves
the new slot without modifying either saved default.

---

## 3. `@bookdock/server` Module Structure

Organized by **domain module**, each module is thin routes + service; cross-module infrastructure lives in `lib()` and `middleware/`.

```
apps/server/src/
  index.ts                 # only bootstrap: read config → open db → attach storage → assemble app → serve
  app.ts                   # compose the Hono app: global middleware + format parser registration + mount routes
  config.ts                # single config source: env → zod validation → Object.freeze
  env.ts                   # process.env read + zod validation
  db/
    schema.ts              # all Drizzle table definitions (see §4)
    client.ts              # better-sqlite3 + drizzle factory singleton (incl. runMigrations)
    migrations/            # current-schema baseline plus future forward migrations
  storage/
    driver.ts              # StorageDriver interface (see §3.2)
    localfs.ts             # LocalFsDriver implementation
    index.ts               # pick driver by config
  formats/
    registry.ts            # FormatRegistry: dispatcher by extension/MIME
    epub.ts                # EpubParser (OPF/NCX/nav parsing + spine order)
    txt.ts                 # TxtParser (encoding detect + chapter heuristics + effective level normalization)
  modules/
    auth.routes.ts          # server-side sessions, instance settings, /setup, /login, /logout, /register, /password, /username, /account
    books.routes.ts         # books CRUD + upload + cover + TOC preview/rebuild + TXT append
    shelves.routes.ts       # shelves CRUD + batch move books in/out of a shelf
    tags.routes.ts          # tags CRUD + m2m book membership
    libraries/              # shared-library domain: library-access.ts (the only cross-domain permission entry) + service/routes for create, membership, visibility/join, transfer, and library-scoped categories/tags
    progress.routes.ts      # reading position
    settings.routes.ts      # user-level KV
    tokens.routes.ts        # operation-scoped access tokens: create/edit/enable/disable/delete (ADR-24)
    annotations.routes.ts   # personal highlight/bookmark/idea CRUD
    idea-discussion.routes.ts # source-scoped reader ideas, comments and likes
    undo.routes.ts          # POST /:token — application-undo receipt replay (receipts are issued by the owning domain services)
    avatars/                # user avatar upload/delete + immutable content-hash file serving (256px WebP thumbnail by default, ?size=original for the source)
    fonts/                  # custom font upload/list/delete/scope + immutable file serving; web merges these rows with the stable system/builtin catalog and user font preferences
    reading-records.routes.ts # duration upsert + aggregation
    ai/                   # Chat LLM gateway, user configuration, reader context, and bounded read-only tools
    tts/                  # user-owned AI voice services and server-side speech gateways
  middleware/
    error.ts               # AppError + errorHandler (ErrorCode → HTTP status)
    request-context.ts     # API request ID propagation and structured access log
    auth.guard.ts          # cookie/header token → verify → DB fresh user (role/disabled) → inject c.var.user; or `bd_` access token + registry permission check; or guest
    token-cors.ts          # CORS scoped to `Authorization: Bearer bd_...` requests, plus preflights that declare it
  lib/
    logger.ts              # dependency-free JSON logger with level filtering and safe fields
    id.ts                  # nanoid(21) wrapper, prefixable (book_, user_, ...)
    password.ts            # scrypt hashPassword + verifyPassword
    txt-to-epub.ts         # in-memory EPUB ZIP generation for TXT
```

### 3.1 Module conventions
- **routes**: thin. Parse params → call service → wrap errors. No business logic.
- **service**: orchestrate, return domain objects or throw `AppError(code)`. Dependencies injected via function args (db, storage) for testability & extraction.
- Modules do **not** import each other's service; cross-module orchestration goes through shared db/storage instances.

### 3.2 Reader TTS playback

Synthetic speech availability follows the selected engine rather than the book source. Local reading uses the existing panel/controller and source renderer. Browser system speech requires no Bookdock account and its network behavior depends on the installed voice/OS; it is not an offline guarantee. Edge and configured speech services use the existing authenticated same-origin gateways, whose outer auth guard rejects anonymous/guest POSTs. Local ownership does not bypass that guard. The panel preserves the selected engine and explains missing account/configuration/service failures instead of silently falling back to system speech.

An explicit play action permits sequential bounded sentence text (including the existing lookahead) to reach the selected speech gateway/provider. Requests contain text/voice/rate and, for configured speech, that account's service ID; they contain no local book identity/file, notes or progress. Secrets stay on Server and responses remain no-store audio. Account-qualified service/voice caches, queued management commands and speech clients retain their initiating owner/session. Account or source changes stop playback and release preparations/audio; late responses cannot decode/play under the next account. Existing remote guest UI and Server service ownership remain unchanged.

The reader keeps TTS navigation separate from audio acquisition. A session owns an ordered
lookahead queue of visible-DOM segments, starts from the first fully visible candidate in the
current viewport, prepares up to three online audio items concurrently, and only commits the
next reader segment when it is about to play. Online audio is decoded into
Web Audio buffers, then the current and next prepared items are scheduled on a shared
AudioContext with a small rate-scaled sentence gap, so a prepared sentence can start without
another network request or a per-sentence media-element restart. System speech keeps the session in its playing state while the short inter-sentence gap is bridged, so the controls remain enabled and stable between utterances. Pause, resume, stop, and rate changes preserve the active
session; rate changes restart from the current sentence when already-scheduled timings need to
be rebuilt. Lookahead uses the foliate TTS iterator's read-only `collectDetails` operation and
never moves the reader viewport. User jumps or invalidation abort the session generation and
discard its queue, while the per-session client cache may retain decoded buffers for reuse.
System speech must not cancel the new utterance as part of every `speak` call: cancellation is
owned by explicit stop/replace operations, because mobile Web Speech implementations can report
an immediate cancellation when `cancel()` is followed by `speak()` in the same turn. Voice
enumeration follows the browser's `voiceschanged` lifecycle and applies the selected voice's
language when available, with the browser's default voice kept as a fallback when a platform
reports no voices. Edge TTS is acquired through the authenticated same-origin
server gateway, which hides the unstable consumer WebSocket protocol from browsers and allows
the server to provide a complete audio response. Its consumer connection uses the current
upstream v2 `Sec-MS-GEC` handshake. The Edge gateway requests word-boundary
metadata and returns it with the same synthesis audio in a structured response body; the web
client maps boundary text into the visible segment and schedules highlights against the shared
AudioContext playback clock. Sentence highlighting stays visible under a deeper highlight for the
current word. Missing or unmappable boundaries retain sentence highlighting. The
web client does not open the consumer WebSocket directly; native Android/iOS TTS remains outside
the web deployment and requires a platform bridge in a future client. Real upstream boundary
quality and browser playback synchronization still require runtime acceptance.
EPUB3 Media Overlay is treated as book media, not as a synthetic-TTS voice. A media-overlay section
parses SMIL `par` entries into ordered text ranges and exposes the referenced publisher audio to an
inline reader media control. The control is shown in the current reading surface when the current
section has a valid Media Overlay audio resource, uses the browser's native audio controls, and
keeps its Blob URL scoped to the renderer lifetime. It does not require opening the TTS panel.
Playback ownership is shared with TTS and auto-reading: starting inline book media stops the other
reader playback owner, while starting TTS or auto-reading pauses/stops the inline media control.
Missing fragments or unsupported sections hide the control and degrade to ordinary reader behavior
instead of blocking the book.
The TTS session remains responsible for synthetic speech only. Its panel must not expose Media
Overlay as a voice/source choice; book media has its own page-level playback entry point. The
existing Media Overlay cue adapter and clip client may still be reused by a future synchronized
read-aloud mode, but that capability must not change the interaction boundary of the ordinary TTS
panel.
R09 does not include word-level timing, persistent/offline audio, background/media-session
playback, sleep timers, pitch-preserving time-stretching, or multi-role narration; these remain
explicit follow-up capabilities rather than implicit promises of the baseline.

### 3.3 Reader auto-reading playback

Auto-reading owns a single cancellable movement loop for the reader viewport: smooth mode uses
pixel increments and paginated mode uses the reader's existing next-page navigation. It remains
the active playback owner while the user adjusts the reading position. A user scroll, page turn,
chapter jump, or seek invalidates only the pending automatic movement and lets the manual action
settle; the next automatic movement starts from the latest reader position without changing the
session to paused or idle. Explicit pause/stop, an end-of-book condition, an unrecoverable error,
hidden document visibility, layout-affecting settings, or TTS takeover still ends or pauses the
automatic loop according to the session state machine. Speed changes apply to the next movement
without pausing. Switching between smooth and timed movement is also a live playback-parameter
change: it cancels the old loop, keeps the session running, and starts the new loop from the
current reader position. This rebase behavior keeps user navigation and automatic movement in one
reader position model and avoids a second persisted progress format. Starting a non-collapsed text
selection is different from navigation: it immediately transitions auto-reading to paused and
requires an explicit resume, so the selection toolbar can be used without the viewport moving
under it. When a click dismisses an active text selection, the renderer consumes the paired
click-to-turn/chrome-toggle event as part of the dismissal, so one gesture cannot both close the
selection UI and change reader position or chrome visibility.

### 3.4 Reader keyboard input

Keyboard paging and keyboard playback are deliberately separate concerns, and **space never pages**.
Upstream foliate treats space as "next" in the paginated flow; Bookdock removes that meaning. Paging
belongs to `ArrowLeft`/`ArrowRight` and `PageUp`/`PageDown` only, so a space press can never move
the text by surprise, and in the scrolled flow it cannot fall through to the browser's native
space-scroll either — the paginator swallows space in both flows before its flow branches, and
space is excluded from the `dockeydown` navigation-key list so the press never counts as
`userInteraction`. Space never moves the text, so rebasing timed auto-reading on it would race
the same press's pause: the rebase clears `stepStartedAt` before `pause()` can measure the
remainder, and resuming restarts the whole step with the bottom progress bar cleared.
Reading-timer ping rides on relocate, so it never depended on this press.

Space instead serves the reader's transient UI, in priority order: if a playback session owns the
coordinator and is in a pausable state, it pauses or resumes; otherwise the press toggles the
reading chrome. It never starts playback, so a stray press cannot launch TTS or auto-reading — the
owner's own state gates this through `PlaybackToggle.available`. `Ctrl`/`Alt`/`Meta`+space is left
to the system (Windows IME toggle, window menu, macOS input switcher).

The three playback owners are already mutually exclusive through `ReaderPlaybackCoordinator`, which
tracks a single `owner`, so "which session answers the press" is decided there rather than in each
panel. Each owner registers a `PlaybackToggle` alongside its existing stop registration: auto-reading
and TTS pause or resume their own session, and the media-overlay control reuses its toggle. A
stopped session leaves `owner` set but inert, which is why `canToggle()` is evaluated synchronously
against the owner's reported state — the key handler must know whether to consume the press in the
same tick, before the browser applies the default action.

Because focus lives inside the section iframe, its keydown never reaches window-level listeners.
`FoliateReader` therefore re-dispatches space on a deep parent element with `bubbles`, the same
bridge already used for Escape; paging keys are not forwarded because the paginator's own document
handler owns them inside the iframe.
- Tests live beside modules (`shelves.test.ts`, `tags.test.ts`) or centralized under `__tests__/` (books).

### 3.2 StorageDriver interface

```ts
export interface StorageDriver {
  put(key: string, data: Buffer | Readable): Promise<void>
  // range.end is inclusive, matching HTTP byte-range semantics
  get(key: string, range?: { start: number; end: number }): Promise<Readable>
  delete(key: string): Promise<void>
  exists(key: string): Promise<boolean>
  size(key: string): Promise<number>
  getUrl?(key: string): Promise<string>   // direct/presigned URL (S3)
}
```

Keys like `books/{bookId}/{filename}`, `covers/{id}.{ext}`. Current impls: `LocalFsDriver` (`DATA_DIR/files/`) and `TieredStorageDriver` (`storage/tiered.ts`), selected per boot from the `instance` row: when the owner enables the external backend, book blobs tier across local disk and WebDAV (`local` → `synced` → `remote`, tracked on `blobs.storage_tier` with `lastAccessedAt` for LRU); covers stay strictly local and are never uploaded or evicted. Reads serve locally when present and otherwise stream the remote copy into cache through an atomic temp-file pipeline; `exists()` treats a `synced`/`remote` DB tier as present because the live PROPFIND probe is too flaky to gate reads — `get()` is the source of truth. New storage = implement the interface + register, no service changes.

File response lengths and range bounds come from the actual local file, or verified remote
metadata on a cache miss, never a historical revision length. Remote range reads are used
only after validating status, Content-Range and payload length; unsupported ranges fall back
to a single shared atomic cache fill. Partial reads never mark a whole blob cached. Whole-file
responses remain buffered to preserve the Node adapter's abort safety. Failed fills leave no
published file. Failed remote metadata probes use a one-minute connection-local backoff
and fall back to downloading actual bytes. Tiny range probes slower than 1.5 seconds
fall back to full caching only for files up to 32 MiB; larger files retain bounded reads.
No automatic repair of historical revision metadata occurs on reads.

TXT uploads address the generated EPUB by its own byte hash. The original upload hash is
stored as revision provenance (`sourceContentHash`) for library-scoped, same-format duplicate detection,
including compatibility with legacy source-hash blob keys. Different generated artifacts
must never overwrite one shared source-hash key or inherit an older blob size.

### 3.3 FormatRegistry

```ts
export interface ParsedBook {
  meta: { title: string; author?: string; cover?: Buffer; bookmeta?: BookMetadata }
  chapters: { title: string; content: string; wordCount?: number }[]
}
export interface FormatParser {
  match(fileName: string, mime: string): boolean
  parse(data: Buffer | Readable): Promise<ParsedBook>
}
```

Registered in `app.ts` (EpubParser + TxtParser). Adding PDF/MOBI/CBZ means only "new Parser + register", no service changes.

**Word counting** (`lib/word-count.ts`): one counter for all formats — each CJK char (incl. full-width punctuation, excluding ideographic spaces) counts 1, each run of latin letters/digits counts 1. EpubParser counts per chapter by reading the chapter XHTML from the zip and taking `textContent` via xmldom (never regex tag-stripping), deduplicated per file so TOC entries sharing one file count it once; TxtParser chapters are counted on the normalized text slices. Upload stores per-chapter `wordCount` in `meta.chapters` and the sum as `meta.wordCount`; uploads persist chapter metadata and word counts before the book becomes readable.

---

## 4. Database Schema (multi-user pre-wired)

### Book-model retirement (0039)

The active book model is LibraryBook/LibraryBookVersion → BookVersion → ContentRevision → Blob. Migration 0039 removes the frozen `books`, `shelves`, `tags`, `book_tags` and `annotations` tables and their triggers. Existing `/books` APIs and version-bound `book_id` columns remain supported. Migration 0040 retires Guest database identities, `users.role` and `instance_settings`.

Startup applies the historical schema through 0038, completes the one-time data bridge only while legacy tables exist, retargets dependent foreign keys, then applies 0039. Retired databases never run the bridge again. The bridge does not overwrite newer metadata, organization, annotations or reading state. Complete progress JSON files move to `progress/<user>/<version>.json`; an existing newer per-user file wins, and unassignable/invalid old files are retained outside the active progress namespace. Missing physical content and orphaned legacy-only records may be discarded with counts recorded in `library_migration_log`; migration never deletes physical book or cover files. Downgrade requires restoring the complete pre-upgrade database and file snapshot with the previous application; running old code on a retired database is unsupported.

SQLite + Drizzle. User-private rows enforce user ownership; shared content and library relationships follow the documented read and mutation permissions. Shared-content and instance-level tables do not require a userId column. Anonymous requests carry `user = null` and never own persisted user data.

**Current tables** (38, including the FTS virtual table):

| Table | Key columns | Notes |
|---|---|---|
| `users` | id (text PK), username (unique), usernameNormalized? (unique, nullable until backfilled), bio, passwordHash?, role, disabled, avatarKey?, createdAt, updatedAt? | usernameNormalized is trim/NFKC/case-folded, NULL during the compat window (SQLite UNIQUE ignores NULLs); bio plain text default ''; instance ownership is not stored on users; disabled → deny; avatarKey = content-hash blob key under `avatars/`, ref-checked before physical delete |
| `settings` | id, userId FK, key, value (json) | unique (userId, key); keys: `ui` (reader/UI prefs plus `fontPreferences` display-name/enabled overrides and `fontOrder`), `trash` (`{ autoCleanDays, maxTrashBytes?, enabled? }`; omitted `enabled` = on, PUT merges partial updates and purges the trash when disabling), `library` (`{ normalizeTitle?, shelfSort?, tagSort?, bookSort?, view?, hiddenLibraryIds?, libraryOrder? }`; omitted values use defaults, URL state takes precedence over server settings, `hiddenLibraryIds` is a per-user sidebar-visibility list rather than an ACL, and `libraryOrder` is the reader's manual order for joined shared libraries), `integrations` (`{ legado?: { enabled?, authMode?: 'login'|'accessKey' } }`; omitted `enabled` = off), `ai` (personal default model, assistant modes and the last-conversation snapshot; quick-command definitions no longer live here), `aiPrompts` (per-user enable/order choices for quick-command definitions, shaped `{ enabled, order }` like the other resource preferences), `aiPromptSeeded` (one-way marker so a deleted command list is not reseeded) |
| `legado_access_keys` | id, userId FK, tokenHash, createdAt, expiresAt?, revokedAt? | one per user; token hash only, read-only Legado source access; rotating the key replaces the hash and immediately invalidates the previous secret |
| `access_tokens` | id, userId FK (cascade), name, permissions (json), tokenHash (unique), tokenLast4, createdAt, expiresAt?, disabledAt? | operation-scoped tokens for external clients (ADR-24); one row per issued token, plaintext never stored, `expiresAt` NULL = permanent, `disabledAt` NULL = enabled; deleting the row is the only terminal state (no `revokedAt`) |
| `text_replacements` | id, userId FK, bookId?, matchType, pattern/replacement?, isRegex, applyTo, enabled, availability, metadata fields | pattern rules are user-global; point patches require a book and always target content; `applyTo` is `content`, `title`, or `both`; `availability = 'instance'` lets the owner publish a `pattern` rule only (book-scoped rules and point patches stay private); per-book and per-user enablement are stored separately, and consumers always start with a shared rule disabled. The list without a `bookId` (settings manager) returns the caller's rows plus published global pattern rules, so consumers can enable and reorder what they can run. |
| `text_replacement_overrides` | id, userId FK, bookId FK, replacementId FK, enabled, createdAt, updatedAt | unique (userId, bookId, replacementId); existence means a book-specific override, owned by the reader who set it |
| `reading_records` | id, userId FK, bookId (provenance), date, durationSeconds, wordUnits?, wordState, coverage, factVersion | unique (userId, bookId, date); versioned daily ledger projection |
| `reading_sessions` | id, userId FK, bookId (provenance), source, requestId, timezone, fragments, coverage, revisionId, wordCount, sortDate, sortStartedAt | canonical effective time and coverage facts plus indexed detail ordering; no content-deletion cascade |
| `reading_contributions` | id, userId FK, bookVersionId provenance, sessionId FK?, contributionKey, date, hour?, durationSeconds, wordUnits?, coverage | traceable per-session/date contribution; unique user/contribution key; date-only facts have null hour |
| `reading_hourly_stats` | userId FK, bookVersionId, date, hour, factVersion, durationSeconds, sessionCount | versioned additive hour projection; distinct dates are counted by grouping rows, not by summing a date counter |
| `reading_round_stats` | *(Retired in 0074)* Former per-round projection summary; retired with `reading_rounds` |
| `reading_book_stats` | userId FK, bookVersionId, factVersion, algorithmVersion, contentRevisionId?, contentWordCount?, totals, word numerators/denominators, coverage | compact versioned overview and estimate inputs; average/estimate inputs store numerators and denominators |
| `reading_projection_states` | userId FK, bookVersionId, factVersion, algorithmVersion, contentRevisionId?, contentWordCount?, status, error | per-user projection generation/state; stale or failed is not zero |
| `reading_archives` | userId FK, bookVersionId (provenance), title, author, format?, coverKey?, legacyIntervals, legacyDaily, legacyWordCount, legacyRevisionId | private retained metadata, the source-unavailable snapshot (title/author/format/cover) and an explicitly limited legacy baseline |
| `reading_rounds` | *(Retired in 0074)* Former per-round lifecycle table; finished timestamps migrated to `reading_completions`, status unified on `book_states.read_status` |
| `reading_completions` | id, userId FK, bookVersionId (provenance), completedAt, createdAt | user-owned completion milestone events; survives source deletion; independently editable/deletable |
| `reading_write_receipts` | userId FK, requestId, bookVersionId, bodyHash, sessionId FK (set null), status | durable request identity, including deletion and overlap-only acknowledgement |
| `reading_timer_claims` | userId FK, deviceId, mode, activityAt, expiresAt | quiet account-wide timer lease; offline overlaps reconciled on write |
| `fonts` | id, userId FK, scope (user\|instance), family, fileName, format, contentHash, size, createdAt | uploaded font assets only; unique (userId, contentHash); file at `fonts/<hash>` in storage, ref-counted delete; uploads are gated by the instance `allowUserResourceUpload` switch (owner bypasses; scope changes stay owner-only); system/CDN-builtin entries are catalog definitions rather than rows |
| `toc_rules` | id, userId FK, seedKey?, name, enabled, sortOrder, patterns (json), availability, createdAt, updatedAt | unique (userId, seedKey); stable seed keys identify restorable built-in presets without taking ownership away from the user; `enabled`/`sortOrder` are the publisher's defaults and each consumer keeps their own enable/order choices in their `tocRules` settings value. A built-in preset is seeded once per account and is never publishable: every other account already owns the same preset, so `availability = 'instance'` would only duplicate it in their list — the editor hides the scope control, `PUT /:id` rejects it, and such listings skip other accounts' built-in rows |
| `tts_services` | id, userId FK, name, provider, baseUrl?, model?, defaultVoice?, options (json), encryptedSecrets?, availability, sortOrder, createdAt, updatedAt | multiple AI voice services; credentials are encrypted at rest and never returned; built-in system/Edge engines are not rows; guest accounts cannot configure or use user AI services. `availability` is the publisher's definition visibility; `sortOrder` is only the fallback order, because each consumer's enable/order choices live in their own `tts` settings value, where a saved order permutes only the listed service slots and leaves anything new in its definition position |
| `ai_connections` | id, userId FK (cascade), name, provider, baseUrl?, encryptedApiKey?, availability, createdAt, updatedAt | provider connection owned by the publisher; the secret is encrypted at rest and only ever surfaced as `apiKeyConfigured`; `availability = 'instance'` shares the connection (and its credential) with every user without revealing it; provider changes clear the stored secret |
| `ai_models` | id, connectionId FK (cascade), upstreamModelId, name, enabled, capabilities (json)? | selectable model entry under a connection; unique (connectionId, upstreamModelId); `enabled` is the publisher's exposure switch, and personal visibility/order live in the `ai` settings value; no second `userId` column because ownership is inherited from the connection |
| `ai_prompts` | id, userId FK (cascade), seedKey?, name, prompt, scope, enabled, sortOrder, availability, createdAt, updatedAt | one owned quick-command definition row (moved out of the personal `ai` settings array in 0066); unique (userId, seedKey); stable seed keys identify the built-in presets, which are seeded once per account and never publishable, and the boot conversion reuses legacy ids when free. `availability = 'instance'` publishes the definition to every user (owner-only action); `enabled`/`sortOrder` are the publisher's own defaults while each consumer keeps enable/order choices in their `aiPrompts` settings value, where a shared command starts disabled; the boot conversion keeps a legacy emptied list empty via a seeded marker instead of re-installing presets |
| `ai_threads` | id, userId FK, bookId FK (cascade), title, settings (json)?, createdAt, updatedAt | per-user, per-book persisted AI conversation; settings store the thread's reading-scope, read-tool, and assistant-mode snapshot, while new threads copy the user-level latest conversation settings; title is local metadata and contains no generated provider content |
| `ai_messages` | id, userId FK, threadId FK (cascade), role, content, context (json)?, retry (json)?, citations (json)?, revisionGroupId?, revision, isSelected, createdAt, aborted | user-visible prompt/answer plus bounded book-source metadata; assistant revisions share a user-turn group and only the selected revision enters the active conversation; context stores the direct receipt and per-request chapter-level scope/tool/model/mode snapshot, while citations store only chapter/offset/excerpt references; neither stores secrets, system prompt, reasoning, or raw tool payload |
| `ai_message_events` | id, userId FK, threadId FK (cascade), messageId FK (cascade), sequence, type, phase?, name?, chapterIndex?, resultChars?, citationId?, createdAt | bounded provider-neutral event summaries attached to a visible message; stores only tool lifecycle metadata and citation references, never arguments, raw results, provider artifacts, hidden prompts, or reasoning |
| `ai_generation_runs` | id, userId FK, threadId FK (cascade), targetMessageId? FK, state, stateRevision, checkpointSeq, checkpointText, checkpointEvents (json)?, checkpointUsage (json)?, diagnostics (json)?, errorCode?, errorMessage?, createdAt, updatedAt, terminalAt? | durable lifecycle for one chat generation; active states are `preparing`/`requesting`/`streaming`/`waiting_tool`, terminal states are `completed`/`failed`/`cancelled`/`interrupted`; checkpoint and diagnostics fields contain only bounded visible text, normalized tool summaries, safe timing/budget/count metadata and usage, never raw provider payloads, secrets, hidden prompts or reasoning |
| `ai_book_indexes` | *(Retired in 0045)* Former lexical-index record per user/book; replaced by on-demand chapter text search with zero storage overhead. |
| `ai_chunks` | *(Retired in 0045)* Former book-text chunks; retired in favor of streaming on-demand chapter matching. |
| `ai_chunk_embeddings` | *(Retired in 0045)* Former per-index Float32 embedding blobs; retired with on-demand retrieval. |
| `ai_chunks_fts` | *(Retired in 0045)* Former SQLite FTS5 index; retired to prevent database bloat. |
| `libraries` | id, userId (= owner, tenant key), type (private\|shared), name, description, visibility (public\|password\|private)?, accessPassword?, accessPasswordHash?, trashEnabled?, trashAutoCleanDays?, trashMaxBytes?, createdAt, updatedAt | one Private Library per real user (no membership rows); Shared Libraries carry an owner and optional memberships; `user_id` holds the owner so the per-user scoping rule needs no second column, exposed on the wire as `ownerUserId`; `access_password_hash` holds the scrypt hash the join path verifies, `access_password` the same secret in plaintext so the owner can read it back and re-share it. Both are cleared when visibility leaves `password`, and only `access_password` reaches the wire, only for the owner — a database read therefore yields the access password, which is the accepted cost of making it re-shareable (hash-only storage would make it unrecoverable). Shared-library trash is per-library here (not per-user `settings.trash`): `trashEnabled` (omitted/1 = on), `trashAutoCleanDays` (0=never/7/30, default 30), `trashMaxBytes` (0/NULL=unlimited; presets 1/2/5 GB). Only the library owner sees the trash, restores, empties, permanently deletes, or edits these fields; admins soft-delete into the trash (hard-delete directly while disabled) but never operate it; members never see it. `allowMemberUpload` (default off, owner-only switch): members may upload new works/versions and maintain versions they uploaded; uploading is deliberately not scoped to their own works — the owner opening the lane delegates adding content to the library, and a member may already create an arbitrary work outright, so filing a version under an existing one grants strictly less. Only *maintaining* is scoped: a member may change the content of the versions they uploaded, while everyone else's content stays manager-only. `CatalogVersion.maintainable` resolves that verdict per version with the same predicate the write endpoints gate on (`canContributeToVersion`), so the menu never offers an append or a re-split the server would refuse |

Private-library names are owner-editable. An empty stored name means the localized
default ("My library" / "个人书库"); a nonempty name is shown in both the library
switcher and the unfiltered private-library heading. Migration 0023 blanks every
private name unconditionally; this is safe because per-row renaming did not exist
yet, so every pre-existing value is an initialization default, never user data.
Renaming changes only `libraries.name`; private
visibility and membership remain unavailable.
| `library_memberships` | id, libraryId FK (cascade), userId FK (cascade), role (admin\|member), createdAt, updatedAt | unique (libraryId, userId); shared libraries only, never for private ones |
| `library_invites` | id, libraryId FK (cascade), userId FK (current library owner), token (unique), createdAt, revokedAt? | a shared library receives a reusable invitation automatically on creation with private visibility or on switching to private; existing private shared libraries are backfilled at startup; the link has no expiry. `token` is a 16-character Crockford base32 code (no I/L/O/U) and the link is `<origin>/library/<token>`, so the path itself states what the code joins and a future instance-level invitation can own `/instance/<token>` without colliding. Legacy tokens in any other format are re-issued at startup. Revocation retains the row so startup does not recreate it; replacement creates a new token; transfer retargets userId. Only the owner/admin management endpoint returns the current active token for copying |
| `library_books` | id, libraryId FK (cascade), userId, shelfId? FK (SET NULL), categoryRoot?, categoryLeaf?, title, author, authors?, description, coverKey?, meta?, hidden?, pinnedAt?, defaultVersionLinkId? (plain text; DB-level FK SET NULL), createdAt, updatedAt | library-scoped work entry; category is a nullable path stored as root/leaf names, and tags are stored as per-book name values; private rows own their metadata, while shared rows keep the displayed scalars as a projection of the default version; private rows use the owner and shared rows currently retain the writing actor for transition compatibility; ACL never trusts this field; needs ≥1 version to be valid; `hidden` is the work-level hide (see Hidden boundary); `pinnedAt` pins a shared work; `defaultVersionLinkId` leads cards/rows/detail with that version instead of the oldest upload; `authors` is the full author list, `author` its derived first-author mirror; `meta` carries rarely-queried publication overrides only in private libraries; shared rows no longer use it as a publication layer (the column is emptied once at startup and work patches write the default version) |
| `library_book_versions` | id, libraryId FK, libraryBookId FK (cascade), bookVersionId FK (restrict), kind (personal\|shared\|local), status, name, nullable metadata overrides, meta?, sourceLibraryId?, sourceLibraryBookVersionId?, sourceBaseVersionId?, sourceBaseRevisionId?, userId?, pinnedRevisionId?, pinnedAt?, guestReadable, createdAt, updatedAt | null override = inherit the work row (in shared catalogs, the default version's projection); `meta` (empty = inherit) merges over the parsed revision bookmeta in shared catalogs, and over the work-level `meta` as well in private libraries; `status` (`published\|unlisted`) is the version-level hide, surfaced in UI as 隐藏/显示; source ids are plain text (no FK) so provenance survives source deletion, including the publish-time base used for push and collect-dedup decisions; `user_id` is the link creator (uploader/collector/forker) and the only per-version content right: a member on the upload lane may change the content of the versions they uploaded and nothing else, while a deleted account simply leaves the column dangling and the version falls back to managers-only — it is plain text for that reason, not a FK; `pinnedAt` pins a private card only; `guest_readable` is the per-listing anonymous switch and only takes effect inside a public library on a guest-enabled instance — one library's value never opens another library's copy of the same version |
| `book_versions` | id (text PK, reuses the legacy book id for migrated A entries), format, size, createdAt, updatedAt | stable content identity shared across libraries; never merged by content hash |
| `content_revisions` | id, bookVersionId FK (cascade), revisionNo, blobKey, size, wordCount?, chapterCount, createdAt | append-only history; unique (bookVersionId, revisionNo); readers and B pins resolve through these rows; content and machine-derived changes (chapters, parsed bookmeta) always append a row reusing the blob key, while hand-filled curation (title/author/bookmeta edits, tocRuleId, coverPaletteId) and recomputable derived caches (parsed-chapters warm, cover flags) refresh in place; current = max(revisionNo), B overrides with pinnedRevisionId |
| `blobs` | key (text PK = storage key), size, kind (book\|cover), storageTier (local\|synced\|remote, default local), lastAccessedAt?, createdAt | physical-file registry; deletion only when no revision/cover references it; tier + lastAccessedAt drive the WebDAV LRU (covers stay local, never evicted) |
| `shelves` | id, libraryId FK (cascade), userId FK (cascade), name, sortOrder, pinned, hidden, createdAt, updatedAt | flat private-library storage; owner-only writes, unique (libraryId, name); hidden shelves hide their private cards |
| `library_book_tag_values` | id, libraryBookId FK (cascade), name, sortOrder | per-book tag-name values; unique (libraryBookId, name); `id` is an internal row key, not a shared tag identity |
| `library_metadata_value_state` | id, libraryId FK (cascade), kind (`category`|`tag`), value, sortOrder, pinned, hidden, createdAt, updatedAt | library-scoped sidebar preferences keyed by canonical category path or exact tag name; state may outlive a book value temporarily; it is not the category/tag catalog |
| `instance` | id (text PK, single fixed row), ownerUserId FK (restrict), registrationMode (`closed\|invite\|open`, authoritative), allowRegistration (legacy boolean synced from `registrationMode === 'open'`), allowGuestAccess, uploadMaxBytes?, allowUserCreateLibrary, allowUserUpload, allowUserResourceUpload, storageBackendEnabled, storageBackendConnectionId FK → storage_connections (set null), storageBackendBasePath, storageBackendCacheMaxMb, storageBackendStatus, storageBackendLastTestedAt?, storageBackendLatencyMs?, createdAt, updatedAt | exactly one row per deployment; null uploadMaxBytes = env default; sole source of instance ownership and configuration; `registrationMode` is the single source of truth for self-registration (`allowRegistration` stays synced for additive upgrade continuity); the storageBackend* columns are the tiered-storage switch (owner-only API), disabled = pure local disk |
| `instance_invites` | id, code (unique, normalized), label, createdByUserId? FK → users (set null), maxUses?, usedCount, expiresAt?, revokedAt?, createdAt, updatedAt | instance-level registration invitations managed solely by the instance owner; codes may be generated (6-char Crockford base32) or custom (4–64 chars, case-insensitive ASCII + Chinese characters + `-`/`_`). Creator FK uses `ON DELETE SET NULL` so deleting a former owner after transfer never removes active codes. Quota checks and `usedCount` increment run atomically inside the registration transaction |
| `instance_invite_libraries` | inviteId FK → instance_invites (cascade), libraryId FK → libraries (cascade) | composite PK `(inviteId, libraryId)`; optional shared libraries auto-joined upon redeeming the invite. Bindings must be shared libraries the creator owns/admins at creation time and act independently afterwards (`ON DELETE CASCADE` removes only a deleted library's binding while keeping the invite and remaining bindings valid) |
| `sessions` | id, userId FK (cascade), tokenHash (unique), createdAt, expiresAt | server-side login sessions; raw token in the cookie only; 30-day sliding expiry refreshed inside 7 days of expiry |
| `library_migration_log` | id, batch, status, details (json), startedAt, finishedAt? | Data-migration ledger: one row per batch, completed batches are skipped on reruns |
| `book_states` | userId FK (cascade), bookVersionId FK (cascade), readStatus, percent, cfi?, chapter?, lastReadAt?, readRevisionId?, progressRevisionId?, coverageRevisionId?, progressData? (JSON), readFraction (REAL, default 0), updatedAt | composite PK (userId, bookVersionId); `progressRevisionId` bases the current jump location and `coverageRevisionId` bases projected intervals independently; SQLite is authoritative for progress payload and read coverage |
| `highlights` | id, userId FK (cascade), bookVersionId (provenance), revisionId?, cfiRange, cfiAnchor?, color, style, text, chapter?, chapterHref?, relocation, createdAt, updatedAt, deletedAt? | revisionId has no FK so the anchor survives revision-row lifecycle; unresolved relocations are kept and flagged, never deleted; bookVersionId is plain provenance text without a content cascade since 0053, so notes survive source deletion |
| `bookmarks` | id, userId FK (cascade), bookVersionId (provenance), revisionId?, cfi?, chapter?, title?, createdAt, updatedAt, deletedAt? | same revision-anchor and content-cascade rationale as highlights |
| `ideas` | id, userId FK (cascade), bookVersionId? (provenance), revisionId?, cfiRange?, cfiAnchor?, text, note?, visibility, sharedLibraryId?, sourceLibraryBookVersionId?, chapter?, chapterHref?, editedAt?, createdAt, updatedAt, deletedAt? | source and revision IDs have no FK; library deletion makes ideas private while retaining provenance; exact source ACL gates public content; bookVersionId lost its content cascade in 0053 so a personal idea survives source deletion |
| `idea_comments` | id, ideaId FK (cascade), userId? FK (set null), parentId? FK, replyToId? FK, body, createdAt, editedAt?, deletedAt? | idea ACL; author-owned writes and current public-source manager deletes; deleted rows promote surviving replies to top level, never tombstones |
| `idea_likes` | ideaId FK (cascade), userId FK (cascade), createdAt | unique (ideaId, userId); idea ACL |
| `idea_comment_likes` | commentId FK (cascade), userId FK (cascade), createdAt | unique (commentId, userId); parent idea ACL |

`meta` is a JSON column for "may grow" metadata; frequently-queried stable fields are promoted to dedicated columns.

Private trash is stored on `library_books.deleted_at` and controlled by per-user `settings.trash`: disabled trash makes deletion permanent and rejects trash/restore endpoints with `TRASH_DISABLED`; disabling it purges existing trash. Startup and lazy trash reads enforce age and capacity limits through reference-checked deletion. Categories and tags use `library_categories`, `library_tags` and `library_book_tags`; deleting a category leaves works uncategorized, never deletes their content. Shelf APIs use the independent private `shelves` table and `library_books.shelf_id`; tag APIs project library-scoped tags.

A private work may carry `meta.pendingUserDataDeletion`, set when the owner moves it to the trash with personal-data cleanup selected. The flag is the stored decision, not an execution marker: while it is set, personal archive lists, note archives and reading statistics exclude the work's versions, and restoring the work clears the flag and restores visibility. Permanent deletion, emptying the trash and the automatic age/capacity purges honor it by deleting the acting user's own notes, reviews and reading archive for those versions. A trash move without the flag keeps the reading archive visible, so retained history survives content deletion by default.

### Drizzle conventions
- Unreleased instance-invite changes are consolidated into `0061_instance_invites.sql`, which creates the registration mode, invite records, and multi-library bindings directly. Local test databases that already applied the former 0061/0062 pair require a backed-up, schema-verified ledger adjustment before booting this consolidated history; startup does not rewrite those development records automatically.
- All ids are nanoid strings (from `lib/id.ts`), never auto-increment ints → prevents count leaks, multi-client friendliness.
- Timestamps uniform INTEGER unix ms.
- Single `db/client.ts` (WAL + foreign_keys ON); migrations via drizzle-kit (committed). The 0.2.0 release intentionally starts a new database baseline and does not support upgrading 0.1.0 data. The 0.2.1 release keeps that baseline and adds one forward migration for the tag order and TOC seed metadata. The 0.3.3 release adds the additive `0007_library_sort_timestamps.sql` migration for shelf/tag membership timestamps, pin flags, tag creation timestamps, and membership-touch triggers.
- The schema migration path is append-only and represented by Drizzle metadata through `0018_library_access.sql` (including the `0008_library_foundation.sql` library/book/blob/identity/session structure, `0009_reading_entities.sql`, and later version-reference, revision, pin, annotation, and shared-library access migrations). Migration `0042_storage_connections.sql` adds the user-scoped `storage_connections` table, and `0043_storage_backend.sql` adds the `instance` storage-backend columns, `blobs` tier columns, and the `storage_transfer_tasks` queue. Fresh databases apply the baseline followed by this chain. Startup also retains narrow idempotent guards for local databases whose consolidated migration ledger is ahead of the physical schema. The private-library data backfill runs inside startup (schema repairs first, backfill second, book-id retarget last); it is idempotent and ledger-gated, fresh installs skip it, and blocked databases fail loud instead of serving empty libraries. Docker and in-panel upgrades share this boot path, so both execute the backfill automatically.
- Unreleased content-editor migrations 0057–0062 are consolidated into `0057_content_editor.sql`. Startup recognizes only the exact historical hashes and contiguous journal prefix of those six development migrations, completes their remaining statements transactionally, and replaces only those ledger entries with the consolidated entry. Unknown or inconsistent development histories fail without ledger rewriting; released migrations remain unchanged.
- **Migrations are additive-first** (ADR-25): schema changes prefer `ADD COLUMN … DEFAULT NULL`, new tables, and new indexes so an older app version can still run against a migrated database. A destructive transform requires a documented reason and is exactly the case the pre-update snapshot (see §9) protects. Additive is the guardrail; the snapshot is the seatbelt.

---

## 5. API Design

- **Version prefix**: everything under `/api/v1/...`. Future breaking changes go to `/v2`.
- **Auth**: random server-side session tokens are stored only as hashes in SQLite and delivered via HttpOnly Cookie `bd_token` (SameSite=Strict, Path=/); Bearer header also accepts a session token. An explicit `Authorization: Bearer` token outranks the ambient cookie (v0.8.0): cookies are keyed by host and ignore the port, so a session opened on one local instance would otherwise override a valid token for another instance on the same host. A blank Bearer value is treated as absent. Sessions have a 30-day sliding expiry, refreshed inside seven days of expiry. Existing JWT cookies are not converted and require a new login. CSRF: cookie is same-site only + API is JSON-only.
- **Login and invite protection**: failed credential attempts use a process-local 60-second sliding window keyed by client address + trimmed username. Invite-code redemption throttling on `POST /api/v1/auth/register` uses a separate 60-second sliding window keyed solely by resolved client address, reserving a slot synchronously before any async password hashing or DB wait and releasing it only on non-invalid-code outcomes, so neither changing usernames/codes nor concurrent bursts can exceed the cap or waste scrypt CPU. Client address resolution inspects `X-Forwarded-For` (right-to-left, taking the first valid untrusted hop) or `X-Real-IP` only when the direct socket peer belongs to `TRUSTED_PROXIES` (default `127.0.0.1,::1`; `none` disables proxy header trust). `AUTH_RPM` (default 5, max 120) returns `AUTH_RATE_LIMITED` (429) with `Retry-After`; validation errors, successful logins, and disabled-account responses are not counted. The window resets on process restart and is not shared across replicas. Password-setting endpoints (setup/register/new password/owner reset) enforce `AUTH_PASSWORD_MIN_LENGTH`–`AUTH_PASSWORD_MAX_LENGTH` (8–128, NIST-style: length + KDF, no composition rules or rotation); login and `oldPassword` accept any non-empty string so validation never leaks credential validity. Storage is scrypt with a per-password random salt and constant-time comparison.
- **Setup concurrency**: the first owner write rechecks initialization inside a SQLite transaction so concurrent `/setup` requests can create at most one password user; a later request receives `FORBIDDEN`.
- **Username uniqueness**: username inputs are sanitized at the zod validation layer (`sanitizeUsername` strips C0/C1 control, zero-width, and bidi-control characters, then trims), so stored usernames are display-safe. Uniqueness for register/rename/setup is checked against the normalized form (`normalizeUsername` = sanitized + NFKC + lowercase), so `Admin`, `admin`, and `Ａdmin` cannot coexist as spoofing handles; the byte-exact `users.username` UNIQUE constraint remains as the race backstop. The nanoid `id` is the authorization identity; the username is only a mutable login alias and display name.
- **Guard**: resolve the existing session/access token → load the fresh account → reject disabled accounts. Instance role in API responses is derived from `instance.ownerUserId` on each request. No token means `user = null`; anonymous reads require the instance guest switch and the shared-library read gates. Anonymous mutations and personal-data reads are rejected.
- **Access tokens (ADR-24)**: external clients (companion browser extension, later bots and scripts) authenticate with a user-issued token instead of instance credentials. The format is `bd_` + 32 random bytes base64url, and only its sha256 hash plus the last four characters are ever stored. The guard keeps `bd_src_` on its existing Legado branch and resolves every other `bd_` token against `access_tokens` (unknown or expired → `UNAUTHORIZED` 401; disabled → `FORBIDDEN` 403), then runs the same fresh-user check, so disabling or deleting the owner stops the token immediately and the cascade delete removes it. Authorization is **operation-level**: the registry in `packages/shared/src/access-tokens.ts` is the single source of truth mapping each permission to explicit `METHOD /path` patterns, and any endpoint absent from it is unreachable with a token (no wildcards) — which is also how owner-only surfaces stay closed. `GET /api/v1/auth/me` needs no permission and doubles as the client connection test. `/api/v1/tokens` offers create (the plaintext is returned once, in that response only), edit, enable/disable and delete, scoped to the caller's own tokens; guest sessions are rejected outright and there is no owner-level switch or per-user count limit. Changing a password does not delete tokens. Two consequences of that registry are load-bearing rather than incidental. A `bd_` token can never reach the Legado facade: `bd_src_` resolves on its own branch in the guard and returns early, and the facade's own paths stay absent from the registry, so the discovery endpoints added for the library model are no exception. And because a `:param` segment matches any value, a literal sibling route can match a registered pattern; that is safe whenever the handler is read-only and domain-gated, which is why the ext surface registers `/ext/books/:versionId` rather than a path that would also swallow a sibling.
- **External API (`/api/v1/ext`)**: a separate surface for automation clients — read catalogs and personal archives, upload and update books, share and download files, and move private copies to trash — rather than a path-scoped subset of `/api/v1/**`. The Web's book list is a sidebar projection: `readStatus`, `progress`, `pinnedAt` and a single-valued `shelfId` whose comment says it drives drag-to-shelf no-op checks. An external client cannot tell those from domain fields, and would break every time the Web UI changed shape, so the two never share a DTO. The Legado facade is the same idea for the same reason: a client with its own needs gets its own contract. Each operation has its own permission (`ext:libraries`, `ext:books`, `ext:book`, `ext:file`, `ext:download-link`, `ext:reading-archives`, `ext:upload`, `ext:update-book`, `ext:delete`), so tokens can be limited to the operations they need. Download is a separate permission from listing on purpose: a token that can enumerate a library but not pull its files cannot exfiltrate it, which is the difference that matters if the token ever lands in a CI log. Rows are version-per-row keyed by `bookVersionId`, reusing the book source's `listLibraryVersionEntries` rather than `listBooks` (per-user reading state a client has no use for) or `listCatalogBooks` (work-grouped, the wrong unit for a downloadable file); that also makes a delete work-scoped, so one id resolves the work and no link id is needed. The list spans the private library plus joined shared libraries and excludes unjoined public ones, via `listBrowsableLibraries` — named for the rule and shared with the book source, which answers "what may this reader browse" the same way. Authorization stays in the domain layer (`assertLibraryBrowsable` inside the projection, `requireLibraryManager` for writes); the registry only says which token may reach which path. `updatedSince` exists so a syncing client can ask what moved, and it filters on the newer of a work touch and a content revision, because a content change never touches the work and the row's `updatedAt` reports the same value the filter uses — otherwise the watermark a client stores would disagree with the query it sends. The list spans libraries in one response, so its `total` is counted across every library before any rows are collected; stopping the walk when a page fills would otherwise report a total that excludes every library after the one that filled it. The cover is inlined in the detail response as a `data:` URI because the client displays it, which also means only the thumbnail is offered. `ext:file` is a GET because `Range` is only honoured on GET/HEAD, and the response is the Web's own extracted helper so the two cannot drift.

**Download is one representation, not the Web's four.** The Web serves a stored EPUB plus a 原文/校订版 export pair, but edited EPUB regeneration is TXT-source-only and an edited export’s 校订版 form is generated per caller from that user's effective text-replacement rules, so one URL returns different bytes for different users. That cannot coexist with a row carrying `size` and `updatedAt` as integrity signals, and regenerating a whole book is not an operation a syncing client has cause to perform, so this surface ships only the stored blob. Its `Content-Type` is consequently always `application/epub+zip`, which is why the field is named `sourceFormat` and not `format`: it records the uploaded format, and for a TXT book it is the *only* record of that, because the original `.txt` bytes are never stored — the server converts on upload and recovers the normalized text back out of the EPUB it wrote.

**A library row carries its counts and its whole taxonomy**, rather than the taxonomy living behind its own endpoint. A client that mirrors a folder structure needs every shelf id before it can file its first upload, and the library list is small and already fetched, so a second round trip per library would be the only expensive part of a sync. All three reads are the Web's own — `listLibraries` (already batching `memberCount`/`workCount` across rows with the role-aware rule), `listLibraryCategories` and `listLibraryTags` (the sidebar's, with the same hide asymmetry and per-library batched counts) — so these numbers are the ones the caller's own browser shows, and there is no second place for the hide rules to drift. `workCount` counts works, not files: a work with three editions is one work and three rows in the book list. The uncategorized filter is a UI sentinel, not a taxonomy value. Upload takes an optional `categoryPath` of one or two names alongside `libraryId`; a private shelf remains a separate entity assignment by `shelfId`. A duplicate upload does not move an already-filed book, because silently changing its single category path would be destructive. A row also carries `hidden`, for the same reason the library taxonomy rows do: the listing skips the hide filter for a manager — their own private library makes them one — and a listed row the client cannot then open would be a dead end. The ext reads therefore pass `showHidden`, the asymmetry the book source encodes as its own read flag. Uploads report `duplicated`, without which a client re-running the same folder cannot tell "I added a book" from "that was already there". Deletion is only ever the recoverable one: the Web owns the trash, so a token cannot leave the library in a state its owner cannot undo from the UI. Chapter bodies, TOCs, progress, taxonomy editing, version management and library administration are all absent — they have real workflows behind them in the Web.
- **External book filters**: `GET /api/v1/ext/books` accepts optional `author`, `categoryPath` (URL-encoded JSON array), `tag`, and private `shelfId`. The category follows each library's catalog matching rules. `sortScope=global` applies the selected sort across libraries without pin priority. The default `sortScope=library` preserves library grouping and pin priority.
- **External catalog sync**: `GET /api/v1/ext/books/changes?libraryId=…` uses the catalog-list permission and snapshots a single browsable library. Omit the cursor to start an authoritative snapshot. Follow the returned cursor while `hasMore` is true, then save the final cursor for the next refresh. Snapshot and delta pages carry upserts and removals keyed by library version link ID, since several links can refer to the same book version. Apply the full snapshot only once all pages arrive. The next delta compares against that same snapshot, including changes made while it was being paged. Page reads recheck visibility after database changes so a revoked entry is never sent from a cached page. On a reset, discard partial results and restart without a cursor. Snapshots are bounded, temporary server state scoped to the account and library. Expiry, eviction and service restart require a fresh snapshot. Deltas describe current catalog state and leave offline files, reading progress and annotations to their own interfaces.
- **External book targets**: `GET /api/v1/ext/books/:versionId?libraryId=…` resolves the exact edition in the named library. With the parameter omitted it prefers a visible private copy. On `DELETE`, an explicit library must be the caller's private library containing the version. Without the parameter, DELETE targets the caller's private copy.
- **External work updates**: `PATCH /api/v1/ext/books/:versionId?libraryId=…` requires `ext:update-book` and management permission in the named library. The JSON patch accepts `title`, `author` or `authors`, `description`, `categoryPath`, `tags`, and private `shelfId`. Omitted fields keep their values. `tags` replaces the list, and `null` clears `categoryPath` or `shelfId`. The version identifies the work to update. Private updates use the Web's private card save. Private descriptions are card overrides, and a blank description clears the override. Shared works follow the catalog editor's default-version projection. Success returns `libraryId`, `bookVersionId`, and `libraryBookId`.
- **External download links**: `POST /api/v1/ext/books/:versionId/download-link` uses `ext:download-link` for both actions. Send `{"duration":"1d"}` to get or create a link. An existing link can be returned with its actual duration. Send `{"action":"revoke","libraryId":"…"}` to revoke the link. `libraryId` is optional and selects the source for either action. Repeated revocation returns `{"data":null}`.
- **External reading archives**: `GET /api/v1/ext/reading-archives` requires `ext:reading-archives` and reads the current account's server-held archives. Without an archive ID it returns `view=overview`. `overview` contains archive counts and the Web's account-level reading summary, daily and hourly distributions, and category and tag breakdowns under `reading`. For example, `?from=2026-10-01&to=2026-10-31&timezone=Asia%2FShanghai` returns October's effective reading totals in `overview.reading.summary.scope`. Dates apply to both the overview and the book list. Search, record type, reading status, tag, sort and pagination apply to the book list. `?archiveId=…&view=data` returns the reading ledger, scoped statistics and initial session page, or null for an archive with only notes. `?archiveId=…&view=notes` returns personal notes and reviews. The default detail view is `data`. Both detail views accept date bounds, and note dates follow the viewing timezone. An archive may outlive its source or originate from an import. Source navigation remains independently authorized.
- **Token-scoped CORS**: CORS headers are emitted only for requests carrying `Authorization: Bearer bd_...` — the request origin is reflected with `Vary: Origin`, methods and request headers come from a fixed allowlist (including `Range` for remote EPUB reads), file response headers needed by range readers (`Accept-Ranges`, `Content-Range`, `Content-Length`, and `Content-Disposition`) are explicitly exposed, preflights are cached via `Access-Control-Max-Age`, and `Access-Control-Allow-Credentials` is never sent. Same-origin session requests carry no `Origin` at all, so the Web client gains no new cross-origin surface. A CORS preflight can never carry `Authorization`, so a preflight that declares `authorization` in `Access-Control-Request-Headers` is answered as well; the real response still only becomes readable cross-origin when a valid token is presented.
- **Identity**: User means a real account. Instance Owner is exclusively the account referenced by `instance.ownerUserId`; API `role: owner|member` is a derived presentation value, never a stored privilege. Shared-library Owner/Admin/Member remains independent. Guest means an anonymous reader with `user = null`, never a database account. Guest preferences/progress stay local; personal data, account management, downloads/exports, integrations and mutations require authentication. `/auth/me` returns `{ user: null, guest: true }` for allowed anonymous readers and the account fields plus `guest: false` for authenticated readers. Authenticated session and profile responses (`/auth/me`, login, setup, register, account update) carry the user's `privateLibraryId`, enabling client applications to resolve personal library taxonomy immediately on mount without waiting for `/libraries` requests. Setup creates the real account, private library and instance atomically.
- **Instance settings**: `registrationMode` (`closed` | `invite` | `open`, default `closed`; `allowRegistration` is derived as `registrationMode === 'open'`, and legacy `PATCH` requests carrying only `allowRegistration` map `true` → `'open'`, `false` → `'closed'`), `allowGuestAccess` (default false), `allowUserCreateLibrary` / `allowUserUpload` / `allowUserResourceUpload` (default true; the instance owner always bypasses), owner-edited via `PATCH /api/v1/auth/instance`, 5s module-level read cache. `allowUserResourceUpload` gates only writes that put reading-resource files on the server — member font uploads (`POST /fonts`) and dictionary imports (`POST /dictionaries`) — independently of the book-upload switch `allowUserUpload`; shared-library upload rules are untouched. While it is off, members can still use, rename, reorder, enable/disable and delete resources they are already allowed to manage, and system/builtin fonts (which never upload client files) are unaffected. Instance invites (`GET / POST /auth/invites`, `DELETE /auth/invites/:id`) are owner-only; invite codes are validated solely on `POST /auth/register` (no preflight lookup endpoint), with `/register?invite=CODE` simply pre-filling the input. AI configuration is user-owned and edited from the reading settings. A connection is a provider endpoint plus one encrypted credential (`ai_connections`); a model is a selectable entry under it (`ai_models`). Both may carry `availability`: on `user` only the owner sees the row, on `instance` every user can use it while the credential stays server-side (only the instance owner may publish). Sharing a connection publishes the models the owner enabled; consumers never gain endpoint rights they would not have for their own connection, because members remain limited to the catalog default endpoint. The `settings.ai` value now stores only personal choices: the `defaultModelId`, user-authored assistant modes, and the `lastUsedConversationSettings` snapshot for the next new AI thread. Enable/order selections for shared connections, models, TOC rules, replacement rules, TTS services and quick commands are per-user settings documents (`ai`, `aiPrompts`, `tocRules`, `replacements`, `tts`) shaped `{ enabled: Record<string, boolean>, order: string[] }`; the definition rows keep the publisher's defaults, so no consumer edit mutates another user's resource. Any surface that lists these resources — the settings managers and the reader's per-book replacement panel — shows published rows to consumers but offers edit/delete only for the caller's own definitions, and only the instance owner can publish from the editors. Quick commands follow the same split as definition rows: `ai_prompts` holds one owned definition per command and `POST /prompts`, `PATCH /prompts/:id`, `POST /prompts/:id/copy`, `PUT /prompts/reorder`, and `POST /prompts/restore` manage it, while a consumer may only flip the personal switch on a shared command and copy it into a private one; publishing, editing or deleting stays with the definition's owner. A built-in preset is per-account and never publishable, so `PATCH` refuses `availability = 'instance'` for a seeded row. Sharing carries no provider, model, credential or billing association: an execution always runs with the caller's current model selection and limits. Reader entry points (`/chat`, `/local-chat`) accept a `promptId` reference instead of trusting client text, and the server re-resolves it against the caller's current effective list — a command that was unshared, deleted, or switched off fails with `AI_PROMPT_UNAVAILABLE` (409) instead of replaying cached prompt text. The settings and reader surfaces consistently call these presets “quick commands”. Their editor exposes the supported `{SELTEXT}`, `{SELPARA}`, and `{CHAPTER}` context slots as cursor-insertable controls with concise behavior descriptions; the literal slot text remains in the visible/persisted user prompt and is resolved at request time only when its context value exists. The corresponding Reader-visible source remains attached as context once, so the provider does not receive a second copy through the direct context wrapper. Model discovery merges the provider response into the saved connection's entries by `upstreamModelId`: existing ids, exposure and manual metadata are preserved, newly discovered entries arrive disabled, and entries missing from the provider are never deleted. Model selectors never fetch or expose the provider's full catalog. A chat request requires a chat-capable model: entries flagged embedding (by provider metadata or the shared conservative model classifier, e.g. `embedding`/`embed`) are rejected as chat models, and retrieval selects the configured/first matching embedding entry without a second model field in the settings UI. Provider capability metadata is preserved when returned by a provider, while inferred capabilities are treated as hints and unknown capabilities are not presented as unsupported. Quick-command templates are presentation-level input presets only. Provider capability metadata is preserved when returned by a provider, while inferred capabilities are treated as hints and unknown capabilities are not presented as unsupported. Quick-command templates are presentation-level input presets only. Assistant-mode prompts are currently normalized to 2,000 characters by the service. Quick-command definitions accept up to 20,000 characters, and the chat prompt limit is 50,000 characters. The server always includes an invariant core system prompt with safety, source-boundary, tool-truthfulness, and citation rules; the built-in `助理` mode and user-authored modes supply optional mode instructions that are appended before that core. User-selected tool sets, reading boundaries, ownership, size limits, and other gateway controls remain enforced by the server independently of mode prompt text. User-authored modes can be edited or deleted through the same mode editor; the built-in `助理` mode can also be edited, while its fixed id cannot be deleted and its name/prompt can be restored to defaults. The provider catalog includes OpenAI-compatible, Anthropic, Gemini, and Ollama protocol adapters plus presets for common compatible providers. The catalog also declares whether a provider requires an API key, so local providers and hosted providers share one contract without duplicating auth rules in the UI. Connection tests remain server-side draft operations, so provider keys never enter the browser's persistent state. Members may use only the catalog default endpoint for their selected provider; custom endpoints remain Owner-controlled to prevent the AI gateway from becoming an open proxy. Chat threads persist a reading scope and user-selected read-tool defaults; the default `to_here` scope includes all chapters through the current server reading-progress chapter, including the entire current chapter, while `current_chapter` includes only the current chapter and `full_book` removes the chapter boundary. Chat requests may carry a bounded per-request tool allowlist selected by the user for that request; when omitted, the thread snapshot is used. The server validates names against the read-only registry before exposing or executing tools and does not apply a hidden scene-based tool filter. Chat context may also carry at most 32 explicit chapter references whose text is produced by the current Reader-visible transformation pipeline; explicitly selected chapters are user-authorized direct context and do not widen server-initiated AI tool access. The server still enforces ownership, size and context budgets before forwarding them. Chat requests are limited to one active request per user and a configurable `AI_RPM` sliding window (default 20); both protections are enforced before provider calls. Environment variables remain optional headless defaults. `AUTH_MODE` env removed.
- **AI context budgeting**: direct Reader context uses a high safety envelope instead of a small fixed selection limit; one provider-independent input budget covers system instructions, current Reader context, conversation history, and appended read-only tool rounds. The gateway keeps the most recent complete turns, re-trims older history after tool results are appended, and rejects an intrinsically oversized current request with a validation error before the provider call. Provider/model context-window failures remain provider errors until model metadata can drive a more precise budget.
- **Durable AI generation run (P0.1)**: every `/ai/chat` request creates one user- and thread-scoped `ai_generation_runs` row before the first provider call. The lifecycle is `preparing → requesting → streaming → waiting_tool → streaming → completed`; any active state may end in `failed`, `cancelled`, or `interrupted`. `targetMessageId` identifies the assistant message being generated and may be null only during the initial `preparing` transition. The current one-active-chat-request-per-user rule remains authoritative, backed by a partial unique index over active states and checked again by the service.
  - State transitions use expected `state` + `stateRevision` compare-and-set; every successful transition increments `stateRevision`. A stale writer must receive a transition conflict and must not overwrite a newer state. Active rows cannot have `terminalAt`; terminal rows must have it. The explicit user stop maps to `cancelled`, provider/request aborts and browser disconnects map to explainable `interrupted` reasons, and startup recovery maps leftover active rows to `interrupted` with a server-restart reason.
  - `checkpointSeq` is monotonic and checkpoint updates are accepted only for the owned run while it is active and only when the sequence is newer. The future checkpoint writer coalesces pending stream snapshots and persists only the latest bounded visible assistant prefix, bounded normalized tool-call/result summaries, and necessary usage. A finalization transaction must close the checkpoint writer, write the authoritative assistant message/context/citations/retry data, and transition the run to its terminal state; late stream writes cannot resurrect a terminal message or run.
  - Every run read or mutation filters by `userId` and verifies the owned thread and book. `GET /ai/threads/:id` exposes the latest bounded run projection needed to restore a reader, `POST /ai/runs/:id/cancel` performs an owned CAS cancellation, and `/ai/chat` returns the run id in its initial metadata/header. This first version restores the visible checkpoint and terminal reason after refresh or SSE loss; it does not attempt to resume an interrupted provider stream across processes.
- **Normalized AI events (P1.1)**: the provider gateway translates tool lifecycle notifications and source references into a small provider-neutral event union. Text deltas remain ephemeral SSE data and the final visible text remains authoritative in `ai_messages.content`; normalized events are bounded summaries attached to the finalized assistant message. Tool events contain only name, phase, bounded chapter/result metadata, and citation ids; citation events contain only a persisted citation id. Raw arguments/results, provider artifacts, hidden prompts, and reasoning are never stored. The same normalized event shape is used in run checkpoints and message history, while ownership is checked by `userId`, `threadId`, and `messageId`.
- **Evidence-backed citation integrity (P1.5)**: only citations returned by an executed read-only book or note tool enter the assistant citation registry. The registry is append-only for one generation, tool results receive a bounded citation-number manifest for the provider, and final assistant content keeps only markers actually referenced by the answer, renumbers them contiguously, and removes unsupported `[n]`/`【n】` markers before persistence. Book-search citations carry offsets for the exact query, or the first query term when a multi-term query is not contiguous, if that text occurs in the returned chunk; a semantic-only result with no query term match retains a bounded chunk anchor because no exact text is available. The web renderer also hides unresolved markers during streaming, so a model hallucinating a citation cannot create a clickable or visually valid source. Direct user-provided Reader context remains context, not a citation.
- **Context plan (P1.2)**: before each provider request, the gateway records a bounded plan in the request receipt: core system and mode prompt sizes, current request size, direct Reader context size, history budget, retained history size/count/turns, dropped history size/count/turns, source-result budget and any trimmed tool-result characters, provider-input character estimate, truncation reasons, the effective reading boundary, and the opaque Reader-visible text version when supplied. The plan is diagnostic metadata only; it never stores selected text, raw history, system prompt content, or tool payloads. Planning order remains `ownership + reading boundary → visible text version validation → direct context/tool retrieval → character budget and history selection → provider protocol conversion`; token estimation and LLM compression remain future work until real provider window pressure justifies them.
- **Retrieval quality and generation diagnostics (P1.4)**: lexical and semantic retrieval keep bounded candidate provenance—retrieval source, candidate counts, ranks, final selected count, and embedding fallback reason—while the public result score remains the existing lexical score or RRF score. Hybrid ranking remains deterministic RRF; no second reranker or remote indexing service is introduced. Each durable generation run stores a bounded operational summary covering provider/model, request count, time-to-first-token, total duration, context-budget counts, tool activity, and retrieval aggregates. These diagnostics are for troubleshooting and quality iteration only; they never store book text, prompts, credentials, reasoning, or raw provider/tool payloads.
- **Non-destructive assistant revisions (P1.3)**: regeneration reuses the matching persisted user turn instead of deleting it, keeps the previous assistant answer as an unselected revision, and creates the new answer as the selected revision in the same turn group. The latest completed assistant turn may expose its revisions through a bounded read/select projection; selection is transactional and changes only the selected answer for that turn. Active thread history, message counts, and the current Reader view expose only selected revisions. Full historical branch switching remains out of scope for the reading product.
- **Read-only AI core boundary (S0/S1 target)**: the chat runtime is intentionally limited to provider-backed conversation, exact provider transcript replay, bounded read-only book tools, lexical-first retrieval with optional embeddings, evidence-backed citations, durable history, retry, and normalized progress events. `save_as_idea`, note/highlight creation, memory search/write, and other write tools are deferred capabilities; they must not be added to the tool registry, provider schemas, request allowlist, or current implementation phases. Those capabilities are out of scope for the active AI core.
- **Read-only tool execution policy (S2 target)**: every exposed tool declares `parallelSafe`, `timeoutMs`, and a result-size limit in one server-side registry. The user-selected thread/request tool set is the provider's complete visible tool set; the gateway validates it against that registry before building provider schemas and checks the same registry again before execution. There is no hidden scene-based tool filter. Independent read-only calls from one provider response may execute concurrently within a small fixed bound, but their tool-result messages are appended in provider call order. Read tools use a 120-second default per-call timeout, while the enclosing provider run keeps its shorter overall wall-clock budget. Cancellation aborts all in-flight calls; a tool timeout becomes a bounded tool error for the model and does not silently widen the next request's budget.
- **Provider error contract (implemented)**: provider HTTP failures, connection failures, and timeouts are normalized at the gateway boundary. User-visible messages may include only a short sanitized provider diagnostic; raw response bodies, credentials, prompts, and headers never cross the API or enter run history. The normalized error carries provider status and a retryability decision so a 4xx configuration/request error is not presented as an unconditional retry, while 429/5xx/network/timeout failures remain retryable.
- **Unified responses**: success `{ data: T }`; failure `{ error: { code, message } }` (see §2.1 in shared).
- **Legado book-source adapter**: Bookdock exposes a read-only `/api/v1/legado` facade over the readable BookVersions of every library the requesting user can browse, plus chapter metadata and chapter content. It does not crawl or mirror external sites. `GET /api/v1/legado/source.json` is intentionally public because it contains only the importable source definition; search, discovery, detail, TOC, chapter, cover, and media requests remain behind the normal auth guard or a scoped Legado access key. EPUB audio/video resources support authenticated byte-range requests and stream the selected range from the shared extracted-media cache; image resources remain ordinary full responses. All generated Legado URLs use the request host and upgrade an internal HTTP scheme to HTTPS only when `X-Forwarded-Proto` is exactly `https`; malformed or multi-valued proxy headers and forwarded host values cannot change the origin. This covers TLS termination by a reverse proxy while preserving direct HTTP access. The generated source uses `/api/v1/legado/login` as a public login bridge, a dynamic `Cookie` header from the source CookieStore, and `enabledCookieJar` so the Reading/Legado app can establish the same HttpOnly-cookie session before reading. The bridge re-sets an existing `bd_token` on the WebView response before redirecting to `/login?legado=1`; the shared `/login` SPA route performs the existing `/auth/me` session probe even though it is public, and redirects an already authenticated client to `/` so reopening a valid login URL never presents a misleading login form. The Legado-marked login flow uses a full same-origin navigation after login so WebView cookies reach the source CookieStore. The facade preserves the unified `{ data: T }` response shape except for the raw top-level JSON array required by Legado source import. Search is catalog-scoped: its keyword matches title, author, format, category and tag names, and selected book metadata such as description, series, subjects, publisher, identifiers, and source; it deliberately does not scan chapter bodies. Search results include the stored book description, newline-separated `kind` labels, formatted `wordCount`, and the replacement-aware `latestChapterTitle`; Legado renders `kind` and `wordCount` as badges and the latest title in its result row. The original Book APIs remain unchanged.
- **Legado scope is version-per-row**: Legado addresses a book by `bookUrl`, and that url is a BookVersion — it has no way to switch between the versions of one work. The source therefore projects one entry per version through `libraries.listLibraryVersionEntries`, which is shared by the private library and every joined shared library, so a private book and a collected or browsed shared book are identical in the source. Collapsing a work to its default version would leave its other versions unreachable. Because Legado's own search merges hits on `name + author`, a version that carries an explicit label would otherwise fold into its siblings there. The label therefore rides in the `kind` badge list — format, category, version label, tags — and the title stays the name the reader recognises; discovery browsing does not merge on name, so every labelled version remains separately reachable through every browse path. `listBooks` remains the Web private list and `listCatalogBooks` the work-grouped Web catalog; neither is reused here, because the first carries per-user reading state and the second has the wrong granularity.
- **Legado libraries in scope**: the source exposes the reader's own private library plus the shared libraries they joined (owner, admin or member), in that order, mirroring the Web sidebar. A public library they never joined is not browsable from the source, matching the sidebar rather than the discovery API. The private library hides rows from normal Web listings, while its owner retains read access. Legado passes `showHidden` to include hidden rows in source listings; deletion and the collected-source check stay in force. A library with no readable version is omitted from the discovery configuration instead of rendering a section of buttons that lead to empty lists.
- **Legado discovery surface**: Legado's discovery list is flat — `ExploreKind.type` offers only url/text/button/toggle/select, with no folder or fold control — so a library is a full-width separator row plus its own sections rather than a collapsible group. `GET /explore/config` returns `{ libraries: [{ id, name, type, shelves, categories, tags }] }`; categories carry a `depth` the generated JS renders as full-width indentation, because the underlying taxonomy is a tree. Section headings name the library only when more than one is browsable, so a single-library reader sees the applicable shelf/category/tag headings; the private library exposes separate 书架 / 分类 / 标签 sections, while shared libraries expose 分类 / 标签; empty-dimension notices follow those names. Hidden categories and tags follow the same manager rule as hidden works and hidden versions: dropped below manager, kept (and still usable as a filter) for owners and admins. That needs no special case for the private library, whose owner is its own manager, and it is consistent there in a stronger way — the Legado source lists that owner's hidden books, so hiding their shelf rows would only make a visible book unreachable by category. A taxonomy row's count must exclude works hidden through **every** dimension, not just its own — a tag's capsule counts what the tag's list would show, so a work hidden by a sibling tag or by its category drops out of it too. Every category and tag filter is scoped to its library, since taxonomy ids are library-local and the uncategorized sentinel exists once per library. A version with no materialised revision is never listed, because it could not be read either. Section separators are rows with an empty `url` and no `type`, which is what Legado renders centred; adding an explicit `type` left-aligns them. A failed config request is classified rather than dumped: the generated JS reads the error code *and* the message, because "not signed in" arrives as 401 `UNAUTHORIZED` with guest access off and as 403 `FORBIDDEN` with it on, while a disabled integration is also `FORBIDDEN` — telling the reader to sign in there would send them down the wrong path. It offers no clickable login shortcut, because the login bridge sets its cookie in Legado's own WebView and an external browser would never reach that CookieStore. The generated source carries a monotonic `lastUpdateTime` **and** the same number inside `exploreUrl`, because Legado caches the generated rows keyed by `MD5(bookSourceUrl + exploreUrl)`: changing the script without bumping the marker leaves an already-imported source running the old one. Re-importing the same `bookSourceUrl` updates the rules while the CookieStore entry survives.
- **Legado detail projection**: book detail maps `kind` to newline-separated short badges for the format, the assigned category, the version label and the tags, read from the same library listing the result rows use — a book that lives only in a shared library used to fall back to the private library's membership here and show its format badge alone. No server-side labels are added; Legado's local reading status remains the source of truth, and `wordCount` remains a separate native Legado badge. The detail `intro` uses Legado's `<usehtml>` wrapper with escaped text, explicit blank lines, and full-width paragraph indentation so section headings stay aligned instead of being auto-indented by Legado's plain-text formatter; format is represented by the badge and is not duplicated in the intro, while file size remains in the book-information rows. Publication fields resolve through the same version-over-work-over-parsed merge the library listing uses, read via `getLibraryVersionPublication`, so a curated shared edition keeps the publisher and series its manager set instead of falling back to the flat parsed revision metadata. That lookup applies the same hide asymmetry as the listing and returns null when the caller may not see the version, so enriching a detail page can never widen access. The TOC response retains Bookdock's numeric `level`, derives `isVolume` for any node followed by a deeper level, and leaves chapter titles unpadded because Legado uses `isVolume` for volume styling rather than title whitespace. Volume nodes use Legado's title-plus-index sentinel URL so the client treats them as directory headings instead of fetching them as chapter content. TOC titles and chapter content are projected through the requesting user's effective replacement rules at response time; generated TXT content also drops one leading paragraph only when it exactly repeats the chapter heading or its parsed subtitle, because Legado renders the chapter title independently. TXT normalized-text recovery serializes an empty volume node as only its title before joining items; otherwise each volume adds two offset characters and later chapters begin too early. EPUB point patches use the stored section href and text-node offsets, while generated TXT EPUBs use their deterministic chapter hrefs. The latest chapter title in a result row is read for the whole page from the latest revision's cached chapter list rather than by loading each book's TOC.
- **Legado access keys**: Users may generate a separate read-only source key instead of signing in from Legado. The only durations are 90 days, one year, and permanent; issuing a new key revokes the previous key immediately. The plaintext key is returned only at generation time and is sent by the imported source as a bearer header, never persisted in plaintext. Key-authenticated requests are accepted only by the read-only Legado facade, are checked for expiry/revocation, the current `enabled` and `authMode` settings, and current user status, and cannot reach ordinary Bookdock write APIs. Switching the integration off or switching from access-key mode to login mode revokes the existing key immediately; the request guard also rejects legacy keys while access-key mode is disabled. On Legado routes, an explicit `bd_src_` bearer/query key takes precedence over any Bookdock session cookie, so a stale access key cannot appear to work by falling back to a different login session. The web settings query is paused while the mode mutation is pending and its cached key is removed before settings refetch, so toggling modes cannot display or re-fetch a stale key. Login-based sources remain the default and continue using CookieStore; key-based sources disable the login bridge and cookie jar. The source identity remains stable per user so rotating a key updates the existing source instead of creating an unbounded duplicate, while the generated import URL must be imported again after rotation.
- **Legado detail provenance metadata**: The adapter follows the Web book-detail view's metadata order: format stays in the native Legado badge, while file size, the original uploaded filename from `Book.meta.fileName`, and the added date from `Book.createdAt` are included in the `<usehtml>` information rows. The last-updated date is included only when `Book.updatedAt` differs from `Book.createdAt`, avoiding a duplicate timestamp for a fresh upload.
- **Legado chapter dates**: Every TOC row carries `contentUpdateDate`, a `YYYY-MM-DD HH:mm` label in the reader's own timezone, mapped through `ruleToc.updateTime` and rendered by Legado beside each chapter title. Three Legado facts shape this, all verified in the source rather than assumed. `TocRule.updateTime` is a display string, not a timestamp — `BookChapter` has no such column, the parsed value becomes `BookChapter.tag`, and the catalog adapter assigns it straight to a `TextView`, so a millisecond epoch would print as a bare number. The value therefore is a readable date and time, which also survives Legado's optional word-count extraction (its regex requires a `字` a date does not contain). `BookListRule.updateTime` and `BookInfoRule.updateTime` are declared but never read by Legado, so no book-level date is sent because it would be inert. `Book.latestChapterTime`, which drives the bookshelf's 最近更新 sort and update badge, is assigned `System.currentTimeMillis()` inside `analyzeChapterList` and only when the chapter count grew; no rule field reaches it, so that badge is a check time whatever the source returns. The date is stored as `Chapter.addedAt` (unix ms) only when it differs from the revision the chapter lives in: a fresh upload writes nothing because every chapter shares its revision, and the adapter reads `chapter.addedAt ?? revision.createdAt`. `carryChapterAddedAt` copies the time of every chapter its predecessor had, and a predecessor predating the field inherits its revision's time, so an existing book behaves exactly as before until it is appended or re-toc'd. Its three call sites are the TXT append, the TXT re-toc and the EPUB chapter-list upgrade; the TXT append is safe because it is a pure tail operation over byte-offset ids. Identity is also the limit: a different file matches no ids, so a replacement dates every chapter as new rather than guessing a correspondence that nothing records. The read core exposes `contentUpdatedAt` on the resolved book, taken from the revision it actually selected, so a `pinnedRevisionId` is not dated as freshly as the copy it is not reading. Minutes are the ceiling because one append stamps all of its chapters with the same instant; a seconds field would only expose insert latency.
- **Shared-version TOC rules are frozen, never referenced**: A private book pins a `toc_rules` id because its reader is its only reader. A shared version's chapter map is content every member reads, so it must not depend on one account's rule row: resolving a stored rule id through the caller would re-split the book with the *maintainer's* rules whenever those differ from the publisher's, and would write the maintainer's id into shared metadata where the next append would resolve it through yet another account. So a shared version stores the rule's **patterns** in `meta.customTocPatterns` with `tocRuleId: 'custom'`, and only the rule's display name travels as `meta.tocRuleLabel`. A re-split with no explicit request re-derives nothing: it reads the stored patterns back, so the same version re-splits identically whoever runs it. The one place a caller's own rules are consulted is an explicit pick (`tocRuleId` in the request), which is that person's deliberate choice and freezes onto the version like any other.
- **Only a source that leads alone may push; a two-sided edit is refused, not resolved**: `ownsSource` (collect dedup), `cityMoved` (the publish dialog) and `diverged` (push) all read the same two blob keys — the library's current content and one reference revision — and never `count(revisions)` or `revisionNo`. A revision that reuses its blob appends history without changing content (a metadata reset does exactly this), and a count-based test both unblocks collecting a byte-identical copy of the book the caller already holds and reports a divergence nothing can ever clear, since pushing identical bytes is a no-op that never advances the reference. When the library *has* moved on, push answers `VALIDATION_ERROR` instead of writing. It used to overwrite: the pin follows the newest revision and no reader surface exposes an older one, so the library's content would be discarded with no way back, and picking the private side as the winner is a decision no one made. Publishing the intended content as a **new version** is the path that keeps both sides — so the publish dialog shows the state and offers no push button for such a target. An unknown reference blob counts as moved on, since nothing may be overwritten on a guess.
- **Copy must not promise what the code cannot deliver**: a push replaces what the library serves and older content is not reachable from any surface, so the confirm names the target, says the existing content will be replaced, and says nothing about history, restoring or rolling back — the append-only revision table is an implementation fact, not something a reader can act on. Terms come from the product, not the schema: a shared library is a 多人书库 and a new upload is a 版本, while an append or a re-chapter is a 内容更新 and never a 修订.
- **A content write moves every holder's pin, and every holder's CFI with it**: the three content writers (TXT append, TXT re-toc, push) advance all `kind: 'shared'` pins in the same transaction that appends the revision, so a reader who was mid-chapter finds the new content on the next open with nothing to click. That makes the old exemption wrong in both directions: a pin held back would serve replaced bytes, and sparing pinned holders' CFI would leave a position that no longer resolves against the file being served. So the shared-holder progress policy clears the CFI for every holder, and the reader's existing `fraction` fallback (`display()` returning false) puts them back in the right neighbourhood — percent and fraction are kept, which is what still describes the right book. The same reasoning sets the write order: progress is refreshed **after** the commit, never before, so a failed write cannot leave a reader positioned for content that was never published.
- **A trashed work is not writable by any role**: trash binds every relation in the read paths, and the four shared-library content writers (append, append-preview, re-toc, toc-preview) resolve their target through the same managed-link lookup as push, which refuses a trashed work with `LIBRARY_BOOK_NOT_FOUND`. Otherwise a deleted work keeps gaining revisions — and a bumped `library_books.updated_at` floats it to the top of the owner's trash list.
- **Server-rendered dates use the reader's timezone, never the server's**: Bookdock stores unix milliseconds everywhere, which is unambiguous, but rendering is the half that is easy to get wrong — a self-hosted container almost always runs UTC while its owner does not. The Web never had to think about it because the browser formats every date it shows (`apps/web/src/lib/format-date.ts` documents local time as deliberate, so "when did I join" means when it was for them). The Legado book source is the first surface that formats a date on the server, because it prints whatever string the response carries and sends no timezone of its own. `users.timezone` therefore holds the IANA zone the browser reports on the first authenticated load (`PATCH /api/v1/auth/me`), and `lib/format-timestamp.ts` applies it to the Legado chapter labels and to the detail page's 添加时间/最后更新 rows, which were UTC-only from the start. A missing zone renders as UTC, which is the pre-existing behaviour, so the fallback is the status quo rather than a new surprise. Zones are validated on write by asking `Intl` to format them, and the formatter still falls back rather than throwing, because a restored backup or a hand-edited row must not be able to fail a whole response. The zone is per account rather than per request on purpose: a shared library's dates should read the same to every member, and a per-request zone would make one book show two different times to two readers. **Server-local time is never the answer.**
- **Legado dynamic explore**: The source enables Legado discovery with a JavaScript-generated control surface. The current user's shelves and tags are separated by full-width headings named “书架” and “标签”; shelf and tag controls are loaded from an authenticated `/api/v1/legado/explore/config` response every time the discovery surface is refreshed, so they do not require source re-import. The generated JS resolves `java` and `source` from the explore callback context first, then falls back to the standard Legado bindings, matching community source patterns across app versions. The two adjacent sort selectors for field (`title`, `createdAt`, `updatedAt`) and direction (`asc`, `desc`) appear before the direct all-books link, making their global scope clear. Buttons open paginated, replacement-aware book-list projections through authenticated `/api/v1/legado/explore/all`, `/shelves/:id`, and `/tags/:id` endpoints. The sort controls apply to all three result scopes and keep the existing pin-first ordering in effect. They do not affect search results or the order of shelf/tag controls. The source stores the selected sort state in the source variable; Legado's own discovery refresh rebuilds the generated rows and is the recovery path when the first render happened before login. That refresh is a **long press on the source row title**, which opens the per-source popup (edit / pin / login / search / refresh / delete) — Legado's discovery list is a plain RecyclerView with no swipe-refresh container, so reader-facing copy must name the long press and never a pull-down gesture. Login and refresh share that one popup, which is also why the not-signed-in row carries no clickable shortcut. Configuration failures are surfaced as a visible error heading instead of being mistaken for an empty library. The generated source carries a monotonic `lastUpdateTime` and a version marker in `exploreUrl`; re-importing the same `bookSourceUrl` updates rules while Legado's CookieStore remains keyed to that unchanged URL. It does not expose reading status as a server badge or create fake book entries.
- **Reader AI controls**: the reader separates three lifecycles in the UI. Explicit selection/chapter attachments apply only to the next request, appear as removable chips above the composer only while present, and are added from the composer attachment button. The chapter-reference picker preserves TOC nesting and lets users collapse parent sections without changing selections. Reading scope is a three-state thread setting exposed beside the AI panel title; a new thread copies the user's latest conversation settings rather than a book-specific default; clicking cycles `to_here → current_chapter → full_book → to_here`, with a visible warning when full-book access is selected. Read tools are user-controlled thread settings selected independently from a composer tools menu; every enabled tool is sent to the model, and no scene-based filter silently removes it. User-facing tool names use consistent action-oriented labels, and future allowlisted capabilities such as web search extend this menu rather than the attachment or scope controls. Existing-thread scope/tool/mode changes are debounced and persisted immediately through the thread endpoint and update the user-level latest conversation settings; opening a historical thread only restores its saved snapshot. The device also remembers the active thread and unsent composer draft per user and book: prompt text and explicit chapter-reference indexes survive reader remounts, while scope/tools/mode come from the active thread or the user-level latest conversation settings. Selected-text snapshots, open menus, streaming state, and tool progress remain ephemeral. Server thread state overrides the local draft when a remembered thread is restored. Composer controls use one icon weight and a shared subtle open-state background. The AI panel and composer respond to their sidebar containers rather than the viewport: the header tightens only its padding and action gaps at the adjustable lower limit while keeping the title on one line; the composer uses all available panel width, keeps the mode/model selector group bounded at wider sizes with the send action anchored to the trailing edge, compresses secondary brand decoration at narrow sizes, and gives the selectors their own row at the lower limit so controls never overlap or collapse into irregular gaps. The already-mounted AI panel warms the thread list and known local model-brand assets before their menus open, while query invalidation remains responsible for freshness instead of forcing a request on every history-menu click. Answer Basis is reconstructed from persisted receipt and citations, stays collapsed by default, and exposes source jumps, effective scope, usage counts, model, and mode without exposing system prompts, hidden reasoning, or raw tool payloads.
- **Reader AI message presentation**: the current assistant mode is the title-bar primary control, replacing the static panel title; the default `助理` and user-authored role names use the same bounded title slot and open the existing mode menu. Because the mode menu is space-constrained, every mode row exposes an icon-only edit button with an accessible label; it opens the shared mode editor, where the name and instruction can be updated. Custom modes expose a text delete action with confirmation, while the built-in `助理` mode exposes a text restore-default action and cannot be deleted. The composer footer is reserved for next-request attachments, read tools, the model selector, and send/stop. User and assistant messages share the same rounded bubble structure, spacing, and text scale; the assistant uses a lighter surface rather than a separate bordered card. Streaming thinking/tool status is rendered as a transient status treatment, while copy, retry, and save-as-idea actions live in a message action row outside the assistant bubble. User messages may show a compact summary of direct context sent with that request (selection, preceding text, or explicit chapter references); this summary never exposes the text itself and does not replace Answer Basis. The latest assistant answer in a restored thread remains retryable through a bounded `AiRetryRecipe` saved with its paired user message; the recipe contains the original user-supplied context and the selected mode prompt/request settings needed to reproduce that turn, never hidden reasoning, provider secrets, or raw tool payloads. Answer Basis remains collapsed and otherwise unchanged until narrow-panel and mobile testing justifies a separate presentation decision.
- **Request diagnostics**: `request-context` runs before `authGuard` on `/api/v1/*`, accepts a validated `X-Request-ID` or generates `req_<nanoid>`, echoes it on every API response, and writes one `http.request.completed` JSON record per non-successful-health request. `errorHandler` writes the single `app.unhandled_error` record for unexpected exceptions; logs never include query strings, bodies, credentials, usernames, or book content.

### Route overview

| Prefix | Module | Key endpoints |
|---|---|---|
| `/api/v1/health` | — | `GET /` |
| `/api/v1/system` | system | `GET /info` (behind the auth guard; build/version links), `GET /update-check` (owner-only cached GitHub latest-release check), `GET /update/status` `POST /update` (owner-only, in-app update per ADR-25). About remains available to members; update controls and status queries are owner-only. |
| `/api/v1/auth` | auth | `GET /instance` `PATCH /instance`(owner) `GET /invites`(owner) `POST /invites`(owner) `POST /invites/:id/revoke`(owner) `GET /invites/preview`(public, non-consuming, rate-limited) `POST /login` `POST /logout` `POST /setup` `GET /setup-required` `POST /register` `POST /password` `GET /me` `PATCH /me`(profile update: username, bio, timezone) `DELETE /account`(self-delete, password re-verified) |
| `/api/v1/legado` | books / Legado adapter | `GET /source.json` and `GET /login` (public source definition/login bridge); `POST /access-key` (authenticated generation/rotation); `GET /search` `GET /explore/config` `GET /explore/all` `GET /explore/libraries/:id` `GET /explore/libraries/:id/categories/:categoryId` `GET /explore/libraries/:id/tags/:tagId` `GET /books/:id` `GET /books/:id/cover` `GET`+`HEAD /books/:id/resource` (audio/video honor byte ranges; images return full resources) `GET /books/:id/chapters` `GET /books/:id/chapters/:index` (authenticated or scoped-key, read-only projections for Reading/Legado; search and discovery take `scope=joined\|private`) |
| `/api/v1/ext` | ext / external automation API | `GET /libraries`, `GET /books`, `GET/PATCH/DELETE /books/:versionId`, `GET/HEAD /books/:versionId/file`, `POST /books`, `POST /books/:versionId/download-link`, `GET /reading-archives`. Tokens are scoped by operation. |
| `/api/v1/ext` | Download link management | `POST /books/:versionId/download-link` gets or creates a link with the requested `duration` and optional `libraryId`. Access tokens need `ext:download-link`. |
| `/api/v1/book-shares` | Single-book download links | Session-authenticated `GET/POST/DELETE /books/:versionId` read, generate/replace or revoke a link. Public `GET /download/:token` downloads the linked file. |
| `/api/v1/users` | users | `GET /`(owner) `POST /`(owner; creates the account plus its private library, no session) `PATCH /:id`(owner; disabled/password only) `DELETE /:id`(owner; refuses instance/shared-library owners) `POST /instance-owner`(owner; atomic transfer, former owner becomes a member) |
| `/api/v1/libraries` | libraries | `GET /`(own private library + discoverable shared; each row also carries `memberCount`, `workCount` and `ownerUsername` so a list or details panel needs no second request — the work count is reader-scoped, excluding trashed works and, for a plain member, hidden and all-unlisted works) `POST /`(shared) `GET /:id` `GET /:id/relation` `GET /:id/books`(catalog listing; `includeContext=1` appends the caller's relation and the library categories and tags, `showHidden=1` includes hidden works) `GET /:id/books/:bookId`(one work with its readable versions; `includeVersionDetail=1` appends the readable `selectedBookId` version detail, defaulting to the work's default version) `POST /:id/join`(public/password) `GET/POST/DELETE /:id/invite`(owner/admin; status, replace, revoke) `POST /invites/preview`(valid token; limited metadata) `POST /invites/join`(authenticated confirmation; member seat) `PATCH /:id`(owner) `DELETE /:id`(owner; makes source ideas private while retaining provenance) `POST /:id/transfer`(owner) `GET/POST /:id/members` `PATCH/DELETE /:id/members/:userId` `PATCH /:id/versions/:versionId`(owner/admin; per-listing guest-readable flag) `GET/POST /:id/categories` `PATCH/DELETE /:id/categories/:categoryId` `PUT /:id/categories/order` `GET/POST /:id/tags` `PATCH/DELETE /:id/tags/:tagId` `PUT /:id/tags/order` `POST /:id/books/:bookId/versions/:versionLinkId/push`(contributor; updates the version with the linked private book's current bytes — refused with `VALIDATION_ERROR` when the library's own content moved on since publishing, which is no longer written over) `POST /:id/books/:bookId/versions/:versionLinkId/append` `POST /:id/books/:bookId/versions/:versionLinkId/append-preview` `POST /:id/books/:bookId/versions/:versionLinkId/re-toc` `POST /:id/books/:bookId/versions/:versionLinkId/toc-preview`(content writers; TXT only, contributor-gated, all refuse a work sitting in the library trash) `GET /:id/books/:bookId/versions/:versionLinkId/content/:bookVersionId/editor-epub-content`(revision-pinned raw EPUB editor draft for readers with access) `PUT /:id/books/:bookId/versions/:versionLinkId/content/:bookVersionId/editor-content`(TXT workbench compare-and-save; contributor-gated and migrates all readers of the shared BookVersion) `PUT /:id/books/:bookId/versions/:versionLinkId/content/:bookVersionId/editor-epub-content`(EPUB package draft compare-and-save; contributor-gated) `GET /:id/books/:bookId/versions/:versionLinkId/toc-state`(read-gated exactly like chapter reads, so the TOC picker and the outline agree on who may see a version) |
| `/api/v1/catalog` | libraries | `GET /home` (default private shelf projection for the signed-in account: session, instance info, settings, libraries, shelves, first page, recently read books, taxonomy and the effective sort; optional `pageSize`, `showHidden=1`, `client=ios`, `expectedUserId`). Authorization, sorting and the sidebar counts are computed server-side. |
| `/api/v1/avatars` | avatars | `POST /` (multipart, jpeg/png/webp/gif; default upload limit 5 MiB; GIF decoding and animation limits above) `DELETE /` `GET /<hh>/<sha256>.<ext>` (private immutable cache; default/`?size=thumb` → WebP thumbnail, animated for GIF; `?size=static` → first frame; `?size=original` → source bytes) |
| `/api/v1/books` | books | `GET /` (supports title/author search plus exact metadata filters `author` and `series`) `POST /` `GET /:id` `DELETE /:id` `GET /:id/file` `GET /:id/content` (normalized TXT source; optional `revisionId` pins it to a readable historical content revision) `GET /:id/editor-epub-content` (raw EPUB spine XHTML, TOC hierarchy and spine href order for a revision-pinned editor draft) `PUT /:id/editor-content` (TXT workbench draft + required `baseRevisionId`; optional TOC rule selection is saved in the same revision with private rule ids or shared-version frozen patterns) `PUT /:id/editor-epub-content` (EPUB draft: XHTML document patches, TOC entries and spine href order as separate inputs + required `baseRevisionId`; unpatched package files remain byte-identical) `GET /:id/cover` `POST /:id/save` (single transaction: card metadata, classification, tags, and staged cover with unified undo receipt) `PUT /:id/membership` (set category, shelf, and tags) `PATCH /batch/organize` (batch organize shelf, category, and tags) `PATCH /batch/update` `POST /batch/trash` `PATCH /:id/reader-settings` `GET /:id/chapters` `POST /:id/toc-preview` `POST /:id/re-toc` `POST /:id/append-preview` `POST /:id/append` `GET /:id/reader/open` (one-shot reader opening: book, saved progress, publication delivery mode, and with `view=web|eink` the fonts and effective replacements; `cachedRevisionId` skips the manifest, `metadataOnly=1` revalidates an open reader) |
| `/api/v1/shelves` | shelves | `GET /` `POST /` `PUT /:id` `DELETE /:id` `POST /:id/books` (batch move in) `DELETE /:id/books` (batch move out) |
| `/api/v1/tags` | tags | `GET /` `POST /` `PUT /:id` `PUT /order` `DELETE /:id` |
| `/api/v1/fonts` | fonts | `GET /` `POST /` `PATCH /:id/scope`(owner) `DELETE /:id` `GET /:id/file` |
| `/api/v1/replacements` | replacements | pattern and point-replacement CRUD plus per-book enablement; `POST /import` batch-creates global pattern rules only; `PUT /reorder` stores the caller's personal order of the settings list (own and published global pattern rules interleaved) and rejects anything but that exact set, leaving definition rows and other accounts' order untouched. The saved order is a slot permutation: listed ids swap places in the caller's definition order while book-scoped rules and point patches keep theirs, so the Server and a device-local vault produce the same execution order from the same personal order |
| `/api/v1/toc-rules` | toc-rules | `GET /` `POST /` `PUT /:id` `DELETE /:id` `PUT /reorder` `POST /seed` `POST /import` (batch create, transactional append); `PUT /:id` refuses to publish a built-in preset (`availability = 'instance'`), which stays a per-account copy rather than a shared definition |
| `/api/v1/ideas` | annotations | Composer context, exact-source reader idea projection, idea detail, comments/replies, likes and liker identities; current source ACL on every request; guests read-only |
| `/api/v1/annotations` | annotations | `GET /`(?bookId=) `POST /` `PUT /:id` `DELETE /:id` `POST /batch-delete` (batch soft-delete, one combined undo receipt) |
| `/api/v1/reading-imports` | reading-imports | `POST /weread/books` (channel book list) `POST /weread/preview` `POST /weread/import` `POST /weread/web-login` `GET|DELETE /weread/web-login/:id` `GET|DELETE /weread/web-session` `POST /weread/web-session/verify` `POST /legado/preview` `POST /legado/import` (ZIP body) `POST /archives/:id/locator-report` `POST /archives/:id/mount` (all preview/apply caller-scoped; the skill channel is all-scope only; QR sessions are short-lived and caller-bound; import converts sources into the caller's unified archive; the locator report is read-only and writes nothing) |
| `/api/v1/undo` | undo | `POST /:token` (replays one application-undo receipt issued beside an earlier action's success response; receipts are volatile, single-opportunity per user, and re-checked against post-operation state) |
| `/api/v1/progress` | reading | `GET /:bookId` `PUT /:bookId` |
| `/api/v1/settings` | settings | `GET /` `PUT /` |
| `/api/v1/tts` | tts | `GET /providers` `GET/POST /services` `PUT /services/order` `POST /services/test` `GET/PUT/DELETE /services/:id` `GET /services/:id/voices` `POST /services/:id/test` `POST /speech` (server-side provider gateways); `PUT /services/order` takes the exact current id set and applies it in one transaction; `POST /edge/speech` returns Edge audio and same-request word-boundary metadata together |
| `/api/v1/ai` | ai | `GET /providers` `GET /status` `GET/PATCH /config`(personal default model and assistant modes) `GET /connections` `POST/PATCH/DELETE /connections/:id` `POST /connections/:id/models` `POST /connections/:id/models/discover` `PATCH/DELETE /models/:id` `POST /models/:id/test` `POST /prompts` `PUT /prompts/reorder` `POST /prompts/restore` `POST /prompts/:id/copy` `PATCH/DELETE /prompts/:id` `GET/POST /threads` `GET/PATCH/DELETE /threads/:id` `GET /runs/:id` `POST /runs/:id/cancel` `POST /retrieval/search` `POST /chat` `POST /local-chat` (server-side multi-provider Chat LLM gateway). Provider connections own the endpoint and encrypted credential; model entries hang off a connection and carry `enabled` (publisher exposure) plus capabilities. Quick commands are owned definition rows: `GET /status` lists the caller's enabled commands in their own order for the reader pickers, `GET /config` additionally shows shared commands the caller keeps switched off, and consumers may only toggle the personal switch, reorder the caller's visible list, or copy a shared command; only the instance owner may publish. `GET /status` feeds the chat selector and lists only enabled chat models; `GET /config` additionally shows the caller's switched-off models so they can be managed. Both expose only entries the caller may use — their own rows plus published (`availability = 'instance'`) ones — together with the caller's `defaultModelId`. `/config` never returns a secret; only `apiKeyConfigured`. Discovery and model tests always run against a saved connection, so a draft can neither borrow another profile's stored secret nor escape the member endpoint allowlist. Request model resolution is explicit per-request/thread `modelId` → personal `defaultModelId` → deployment default (`deployment:default`, a reserved virtual id that is never persisted in a table). A model that became unavailable fails with `AI_MODEL_UNAVAILABLE` instead of silently falling back. Deleting a connection or model deliberately leaves the stored `defaultModelId` untouched for the same reason: the next resolution fails loudly and the settings page flags the broken choice, rather than repointing the account at the deployment credentials (and their billing) without consent. Retrieval search scans source chapters on demand; `/chat` may use an allowlisted, bounded read-only tool set for the owned book, accepts bounded Reader-visible chapter references and the selected assistant-mode prompt, persists user-visible messages and bounded retry recipes by thread, and exposes only bounded generation-run/checkpoint projections; `/local-chat` is the stateless, tool-free counterpart for device-local books that accepts bounded selection/paragraph/chapter-reference context and client-supplied history without touching server books or `ai_threads` |
| `/api/v1/archive` | archive | `GET /overview`(range; adding `previousFrom`/`previousTo` returns that period as `previous` in the same response) `GET /books` `GET /books/:bookVersionId`(range; optional `type`, `sort=time-asc\|time-desc`, `page`/`pageSize` page annotations and reviews in server time order and report whole-book `counts`) `GET /books/:bookVersionId/cover` `DELETE /books/:bookVersionId` `GET /data-export`(all/time/notes scope, one book or all) |
| `/api/v1/reading-records` | reading | `POST /` `GET /summary` `GET /daily` `GET /by-book` `GET /by-category` (direct category groups, including null Uncategorized; current holding metadata) `GET /by-tag` (deduplicated version/tag associations) `GET /hourly`(?from&to&tzOffset&bookId?) `GET /book/:bookId` (range aggregate) `GET /book/:bookId/ledger` (overview) `GET /book/:bookId/stats` (range projection) `GET /book/:bookId/sessions` (stable cursor page) `GET /overview/book/:bookId` (batched book ledger, stats, and recent sessions overview with snapshot consistency retry) |

**Progress storage**: SQLite (`book_states.progress_data` + `read_fraction`) is authoritative for signed-in users. Legacy per-book JSON files (`progress/{bookId}.json`, shape `{ cfi?, chapter?, chapterIndex?, percent, fraction, intervals, updatedAt }`) are imported once at startup by `importProgressFiles` (ledger batch `phase1-progress-database-migration-v2`, skips books that already have DB progress); after the batch completes there is zero file I/O. `chapterIndex` is the zero-based chapter position from the current book TOC and is persisted for server-side consumers such as AI spoiler bounds; AI applies this boundary at chapter granularity, so the whole current chapter is available and later chapters are not. `fraction` is the foliate book-wide position (0–1); `intervals` is the merged union of `[start, end]` fraction ranges the user has actually read — the web reader closes the current segment when a relocate jump exceeds `JUMP_THRESHOLD` (0.02) and reports `segmentStartFraction` on PUT. GET additionally returns `readFraction` (total union length, computed server-side). Guests never read or write this server progress; their reader position uses the browser-local `bd-guest-reading-progress` namespace instead.

AI book retrieval is an on-demand lexical scan, with no persistent chunks, full-text index, or embeddings. Search accepts an optional exact query and bounded required/alternative keyword lists; all required words and at least one alternative must occur within the same bounded passage. Exact phrases, distinct term coverage, and proximity determine ranking; overlapping passages are merged and only bounded top candidates are retained. Search and chapter excerpts use the same server chapter-text representation and offsets. Chapter reads accept a start offset and bounded length so the assistant can inspect a hit beyond the chapter prefix. Reader transformations are not applied to server tool text; visibleTextVersion does not certify that server text matches transformed reader text. Explicit Reader references remain the way to supply transformed visible text. Obsolete index endpoints, corpus-upload contracts and unused embedding execution and semantic retrieval configuration have been removed. The settings UI exposes no lexical/semantic switch. Model capability classification remains necessary to prevent embedding-only models from being selected for chat. Chat allows up to twelve tool rounds and twenty-four calls per request: select focused terms, search, inspect nearby text, and change terms if evidence is insufficient. Every tool remains independently constrained by account access, the server-derived chapter interval, cancellation and result budgets. Tool results retain a 12,000-character per-call limit and a 36,000-character aggregate limit. Reaching a round, call, or result limit closes tool use and requests one final answer from the evidence already supplied; overflow calls receive paired budget responses without execution. A provider requesting further tools after closure fails as a protocol error. Defaults remain centralized server constants for future AI settings; provider input and request timeout limits remain independent. Device-local chat remains tool-free; ordinary reader find retains its separate exact/regex search behavior.

AI source references carry bounded exact quote text and an explicit source/Reader text basis. Available content revision IDs and Reader fingerprints guard stale sources. Source offsets are not live DOM offsets: navigation verifies a unique quote in the transformed reader text (including whitespace normalization), and fails visibly rather than guessing when text changed or the quote is ambiguous. Both request attachment chips and reply source markers use verified navigation. Direct selection/paragraph/chapter attachments receive request-local citation IDs and a manifest alongside their untrusted context; local and server chat use the same source-number protocol. Citation normalization preserves code, ordinary numeric arrays and unknown legacy numeric brackets, while explicit `[[cite:n]]` markers resolve only to supplied sources. Local-chat transport retains complete visible history locally but sends only bounded complete recent turns; an oversized turn is omitted as a unit. Preparing attachments is cancellable and scoped to account, book and conversation generation. Tool JSON is bounded structurally before serialization, with source counts and citations computed from retained content. Note tools filter by stable chapter href (with unique title fallback for legacy notes), reading interval and type before limiting results. TOC tools return as much as fits the result budget, with a continuation index only when that budget is exceeded; no fixed chapter page size is imposed.

### Book download links

Migration `0070_book_share_links` adds the `book_share_links` table with one record per creating account and exact source listing. Existing books and access tokens need no backfill.

Book download links belong to the creating account and exact library listing. Only owners of independent private files and owners/admins of shared libraries may manage them. External and Web actions use the same record per account and source listing. The link pins the current revision, stores the credential encrypted for later copying, and uses its hash for lookup. The public endpoint checks current authorization and revision, and sends the stored EPUB or a plain TXT export of the pinned revision. It grants access to that file independently of guest library access. Trash, revision replacement, account suspension and loss of management access invalidate affected links in the same database write; restoring visibility or permissions never restores those links.

External clients post JSON with a required `duration` of `1h`, `1d`, `7d`, `30d`, or `permanent`. The duration only applies when creating a link. An existing valid link is returned unchanged. The response is `{ data: { url, duration, expiresAt } }` with an absolute URL, the link's actual duration, and its expiry in Unix milliseconds or `null` for permanent links. Pass `libraryId` to select a specific source library. The session-authenticated Web endpoint also accepts `replace: true` for an explicit rotation.

---

### Content editing and revision mapping

TXT chapter normalization, boundary scanning, fallback splitting, automatic
rule selection and continuation prediction are pure shared functions in
`@bookdock/shared` (`txt-chapter-tools.ts`). Upload, legacy append/re-chapter,
and the editor preview use the same semantic functions; adapters supply the
current draft text and per-book rule set. Previewed editor units are the exact
units applied to the draft and saved, so saving does not rescan a different
source revision.

TXT and EPUB editor requests have explicit shared validation bounds: 12,000
chapters/documents/TOC entries/spine items and 24 million aggregate text
characters. No smaller per-body cap duplicates the aggregate limit. Save routes also cap
the JSON request body at 128 MiB. These are resource guards with headroom above
the measured 20-million-character/10,000-chapter target, not performance claims
for payloads at the maximum.

The EPUB editor page delegates document wrapping, fragment lookup, visible
body serialization and safe heading synchronization to the web editor's
`epub-document-adapter.ts`. It patches only the existing XHTML body while
preserving the source document shell; server package loading and ZIP patching
remain in `epub-editor-package.ts` and retain the original package entries.

Undo/redo is local to the editor draft for both formats. Contiguous edits at the same
position within one field or document coalesce regardless of pauses; cursor jumps,
newlines, large pastes/deletions (>20 chars), chapter/document switches, and
structural/tool operations start a new step. History is bounded to 100 steps and a 48 MiB
estimate of retained changed text plus snapshot structure. Eviction affects
only undo/redo availability and never the current draft or save payload. Browser-local recovery stores bounded undo and redo snapshots relative to the same base revision, including redo after undoing back to the saved content. Older drafts without history still restore their current content. Recovery marks the restored draft as already stored and only writes again when the editor state changes.

The content editor creates immutable `content_revisions` and treats every editing tool as a mutation of one client draft until the user saves. Saving produces a new content blob and revision; it never bypasses revision authorization, `StorageDriver`, blob reference checks, or query-cache invalidation. TXT editing may rebuild chapter text. EPUB editing must preserve the existing package, XHTML/XML structure, images, links, navigation, and annotations while changing only the selected textual/TOC structures; TOC entries, spine documents, and spine reading order remain distinct models.

Remote TXT saves accept the final ordered list of editor units with omitted bodies for unchanged units. An omitted body resolves by unit ID against the exact `baseRevisionId`, including the synthetic units shown by the editor. An explicit empty body clears the text. The server validates the reconstructed draft against the full-content limits and runs the existing publication and reader-state remapping flow. The full-body request remains supported, and device books continue to save through their local source.

The remote EPUB workbench opens with a revision-pinned outline and reads original editable XHTML by archive href. The outline includes TOC entries, spine order, and the editable document list. Document reads share the same authorization and decoding as the editor package, and are limited to editable spine entries in the requested revision. The editor keeps original markup separate from edits and can load a missing original when displaying a recovered draft diff. The full-package editor read remains available to existing callers.

The remote TXT workbench opens with a revision-pinned list of editor units, including synthetic units and body statistics. It requests original bodies by editor unit ID, individually for editing and in a batch for operations over multiple units. Unloaded bodies are represented as references to the baseline revision in the draft and remain distinct from explicit empty text. The outline, body reads, and sparse saves use the same editor-unit projection. When a matching-revision browser offline book cache is available, both TXT and EPUB workbenches hydrate original chapter text, EPUB XHTML, and archive resources locally while keeping online edit-access verification, sparse saves, and remote TXT re-chaptering intact; otherwise, the EPUB workbench reuses stored reader manifests and a shared reader resource session across chapters.

Remote TXT rechapter previews run over the current ordered draft and return an outline with the resolved rule. Applying a preview adds a reproducible rechapter step to the draft with frozen patterns and exclusions. Later body reads and saves resolve unchanged derived units using the step and its revision-pinned inputs. Recovery drafts persist the steps beside the user edits, allowing replay after a server restart. Rechapter previews do not create a content revision. Device TXT previews continue to run locally.

Local recovery is separate from immutable revisions: browser-local records are scoped to the authenticated account, the actual private or shared content target, format, and base revision. After current read and edit authorization and source loading succeed, a valid same-revision record is restored automatically. The content-editor service owns the read-only edit-target check and shares the private mutability and shared contribution/link checks with saves; it returns the current revision for comparison. Saves independently recheck authorization and revision. A changed base revision must never be silently rebased or saved over the new content; recovery instead offers text extraction. A failed authorization or source load must retain the record. Local persistence is not a substitute for explicit save, and does not synchronize across devices. Cross-tab writes and deletion must be conditional on the record version observed by the editor, so an older tab cannot silently replace or remove a newer draft. In-app navigation offers continuing editing, preserving the latest draft and leaving, or explicitly discarding it and leaving; preserving waits for pending editor input and the IndexedDB transaction. Browser refresh or close uses the browser's native unload protection.

The EPUB workbench provides Table of Contents and Files tabs over one draft and undo history. The TOC tab navigates hierarchical entries and their fragment targets, reorders sibling subtrees independently of spine order, and offers explicit title synchronization when the corresponding heading is known. The Files tab browses revision-bound archive entries by folder, using spine order to sort editable documents within a folder. When manifest data is unavailable, it lists the editable documents from the draft. The Web workbench preserves spine order in its save payload. File creation, deletion, splitting, merging, and resource editing are outside the workbench's scope.

Editable EPUB documents offer rendered body editing and direct XHTML editing in the Source or Split view. All modes update the same draft. The client validates changed documents as XML with a body before save, and Split keeps the last valid markup for the active file during invalid intermediate edits. XHTML line-ending differences alone do not mark a document dirty or produce a diff. Package patching, authorization, conflict checks, and revision mapping apply through the existing save path.

TXT and EPUB workbenches share the two-column layout, whole-row TOC dragging, modifier-key selection, and distinct current-entry and batch-selection states. TXT chapter-rule creation and editing reuse the settings form. Reusable rules save to the rule library subject to its ownership and sharing permissions. The workbench stages book-only patterns and updates the chapter draft when the preview is applied. The book-details rule picker requests a fresh preview when the selected reusable rule changes. Both workbenches offer draft discard from change review and from the separate leave confirmation.

The EPUB workbench resolves presentation resources through the existing revision-bound reader manifest and entry access, using the reader's EPUB resource loader. The script-disabled iframe uses temporary blob URLs for archive resources and allows supported embedded data URLs. Presentation-only styles and rewritten attributes are excluded from saved XHTML. Split updates the iframe body in place after a debounce and reapplies resources to the new nodes after cleaning up the previous snapshot. Temporary URLs are released on cleanup. The preview uses a reflowable layout.

Supported XHTML and images outside the editable spine open as read-only previews through the same reader access. The Files tab also offers read-only source previews for supported CSS and package metadata such as OPF and NCX. These previews stay outside the editable draft and package patch.

Importing a TXT file decodes in the browser first, with an authenticated, bounded server decode endpoint (`decodeTextBuffer`) available as fallback. It returns decoded text only and never writes a book revision or blob; the shared contract exposes the response shape.

`content_revision_maps` is shared, version-to-version provenance with no `userId`: one immutable map is stored for each retained source-revision to target-revision pair. A map records validated textual correspondence segments, source and target section snapshots (href, text length, coverage weight and title), and structural ranges with their source anchor; it does not contain user reading or annotation data. Section snapshots let later edits and ledger reads compose/project mappings even after an older content blob is pruned. TXT segment offsets refer to the normalized text stream. EPUB segments must include both source and target spine hrefs plus text offsets resolved against the original XML/XHTML DOM; a flattened EPUB string is insufficient to relocate a CFI or preserve document identity. On each save, compose known source-to-base maps with the newly computed base-to-target map and persist the resulting source-to-target maps. Mapping must be conservative and deterministic. Exact unchanged text/anchors can be mapped; inserted or rewritten text has no inherited read coverage; uncertain or absent correspondence is `unaligned`, never a percentage-based guess. Within gaps bounded by order-consistent reliable segments, a budgeted local alignment may refine the correspondence: it emits only the stretches of equal runs whose per-character pairing is identical across every optimal alignment of the gap pair (verified with forward/backward edit-distance tables — a character that any optimal alignment deletes or pairs elsewhere is not provable), persisted as ordinary segments; anything ambiguous and oversized gaps remain unmapped. Pure structural changes (including split, merge, reorder, and title-only edits) do not create new unread text. Appended/inserted/rewritten characters do.

For server TXT workbench insertions, deletions, and moves, the draft's chapter IDs identify retained chapters within the validated base revision. When both generated spine orders and every retained chapter's text agree with those pairs, the revision map contains the complete XHTML text ranges of the retained chapters. New and deleted chapters have no segment, even when their text duplicates another chapter. Incomplete identity, changed text, and re-chaptering use the existing text correspondence path. A TXT save returns the new revision's chapter IDs in draft order so a second save in the same workbench uses the correct base IDs.

Migration `0071_annotation_revision_cfi` rebuilds the highlight and bookmark unique indexes without rewriting records. CFI deduplication is scoped to the user, book version, and content revision. A historical anchor can have the same CFI string as a different chapter in a later revision. Legacy anchors without a revision retain their own deduplication scope. Unresolved anchors are historical and never occupy a current reading location.

The map row keeps `source_revision_id` as plain provenance so history can survive source blob/revision pruning; `target_revision_id` references the extant target revision and cascades when that target is pruned. Maps for the current revision lineage are retained while the target remains retained. Before pruning a target, consumers must ensure there is a composed map from every source revision still needed by persisted progress, coverage, or anchors to a retained descendant; if not, keep the source facts and report that their current location is unaligned. No map may cause a stale CFI, chapter index, offset, or spine path to remain actionable. A missing/pruned mapping is an explicit unavailable state.

Revision writes apply to a `BookVersion`, so user-specific state migration covers every user with data for that version, including readers who reach it through shared libraries. `book_states.progress_revision_id` records the basis of the saved progress position separately from `read_revision_id` (which only acknowledges a reader opening a revision). A progress write carries the visible revision id and is rejected if that revision is no longer the reader's selected revision. For pre-field rows, `read_revision_id` is not assumed to prove the position basis. Under the content write transaction, map each user's `book_states` current position and active coverage where the anchor model supports reliable conversion; otherwise preserve the prior position and mark it unavailable in the current projection. Reading sessions, contributions, archive legacy facts, word counts, and dates stay immutable. Ledger read models project their coverage through revision maps and expose unaligned state if mapping is unavailable. New text is not marked read by inherited coverage. User-owned highlights, ideas, and bookmarks are evaluated by their own quote/context/anchor evidence: preserve their body and quote, set location unavailable when mapping cannot be proven, and disable jumps. A range anchor first migrates whole when it maps completely. When it does not, each portion still inside a reliable mapped segment that verifies verbatim at the target keeps the record located: the primary CFI is the longest surviving portion, and every surviving portion persists as `anchor_evidence` on the annotation row (device notes keep the equivalent `locatorEvidence`). Later saves re-evaluate the primary CFI and every retained portion together each round and union the survivors into the retained evidence — a portion must not be dropped while the primary still maps — so an anchor survives while any part of the originally quoted text survives and becomes unlocated only when nothing survives or correspondence cannot be proven; retained evidence is cleared once only a single piece survives; point anchors and point replacements keep their all-or-nothing rules. Point replacements with unmappable anchors are marked unresolved and excluded from matching with an explicit warning. Shared maps never cross user ownership boundaries for personal data.

  Reader progress retains its precise display location and, when available, the corresponding visible text CFI separately. This allows scroll-based locations to keep their normal restore precision while content saves resolve the visible text CFI (including a range's start) against its source XHTML. Older scroll-only positions cannot be inferred from a percentage. A content save maps the exact text-node offset through the revision map, and only then computes the target reading fraction. When a position maps, persist its revision-scoped `{ spineHref, textOffset }` anchor in `progressData` so subsequent edits can compose it after an older source blob is pruned. The save must also regenerate a target-revision CFI from that anchor and store it as the active reader position; the Reader restores this CFI before considering fractional fallback. If the target CFI cannot be regenerated, keep the prior revision basis and mark the location unavailable instead of treating a fraction as an exact current location. Unsupported CFI shapes or missing source documents remain on their historical basis and are not treated as current locations. Location and coverage remain independent: `progress_revision_id` (also represented by `progressData.progressRevisionId`) bases the current jump location, while `coverage_revision_id` / `progressData.coverageRevisionId` bases projected intervals. If a location cannot be proven, preserve its old basis and historical snapshot so the Reader disables that jump, even when some coverage projects. Coverage can advance to a new revision only for mapped unchanged text. A structural split has no source coverage for its new heading and must never create coverage; it preserves only mapped coverage from the previously read body. Edited/imported text remains uncovered unless it maps as unchanged. Reading sessions, contributions, and archive facts stay immutable. A projection that cannot be resolved retains its older coverage basis and is reported as unaligned.

  The reader reports unavailable saved position or coverage once when opening an unacknowledged content update, using the existing account-owned read-revision acknowledgment. Rendering acknowledges the update independently of progress writes; the unavailable-location notice replaces the ordinary update notice when both apply.

Repeated edits compose per-spine text maps rather than mapping an old anchor directly against only the newest text. Cross-chapter mapping is allowed only when stable textual correspondence establishes the target; ambiguous repeated quotations, changed text, or unsupported CFI shapes remain unaligned. The map is shared content metadata; projection updates fan out to every user state on the shared `bookVersionId`, while each note, bookmark, progress location and coverage remains user-owned. Maps are retained while referenced by a live progress/annotation basis, then may be pruned with the corresponding revision artifacts under an explicit retention policy. The migration and save path must be atomic for each content revision and all affected per-user current projections, or leave the old revision active. Historical records are not deleted to make the new revision appear consistent.

## 6. `@bookdock/web` Structure

```
apps/web/src/
  main.tsx                 # entry: mount AppProviders + RouterProvider
  router.ts                # TanStack Router (routeTree)
  index.css                # Tailwind entry
  routes/
    __root.tsx             # root: global error boundary + auth guard
    index.tsx              # GET / → Library
    profile.tsx            # GET /profile → current user's profile
    login.tsx              # GET /login → Login
    setup.tsx              # GET /setup → Setup (first-run wizard)
    books.$id.tsx          # GET /books/$id → Reader (lazy)
    archive.tsx            # GET /archive → reading archive records/overview
  api/
    client.ts              # fetch wrapper (baseURL=/api/v1, auth header, error normalization)
    request-scheduler.ts   # priority tiers, in-flight dedupe, cancellation, background gating
  features/
    auth/                  # Login/Setup pages, auth hooks, error-code→message
    profile/               # Current user's profile shell and account editing
    books/                 # hooks, components (BookCard/BookCover/Dialog…)
    reading-data/          # catalog/reader/archive repositories: device-vault and server dispatch, snapshots, write receipts
    reader/                # Reader orchestration + FoliateReader adapter + TtsController + AutoReadingController
    search/                # useSearch (TanStack Query), search params
    stats/                 # stats page + charts + hooks
  components/
    ui/                    # shadcn/ui primitives (owned by repo, op-needy)
      Button.tsx
      Dialog.tsx
      ...
  stores/
    auth.store.ts          # Zustand, token/user
    ui.store.ts            # Zustand, theme/reading prefs
```
(layout components etc. in features.)

### 6.1 State conventions
- **Server state**: TanStack Query hooks in `features/<mod>/hooks.ts`.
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
- **Font catalog**: the settings page and reader pickers merge system, built-in, uploaded, and device-local entries. Account display-name/enabled overrides and the shared order stay in `Settings.ui`, with the complete device order taking precedence when present. Web's font management offers full built-in downloads independently of upload permissions. The existing online proxy still observes instance policy, while direct-source fonts and local copies can be selected independently. A downloaded copy is marked in the same row and resolved locally for the reader, theme CSS, and excerpt cards. The Web catalog omits the former Latin system fonts. Existing references to those fonts and Literata fall back to the default system font without rewriting saved reader preferences. The Chinese companion picker appears only when the selected primary face is classified as Latin.

### 6.1.1 User feedback and transient notifications

The web client distinguishes three user-feedback surfaces:

- **Toast**: a transient global notification for a completed action or an immediately actionable problem.
- **Inline error**: a persistent error rendered beside the page, panel, or field that failed to load or validate, with a local retry or correction path when available.
- **Task status**: persistent progress and final outcome for work that can outlive the initiating interaction, such as uploads and storage transfers.

Not every notification is a toast. Toasts must not be the only status for page-load failures or ongoing work. The transient notification host is mounted once at the application root and owns presentation concerns such as stacking, dismissal, timing, accessibility, and responsive placement. Notification producers provide a typed intent with a severity, translation key, interpolation parameters, optional action, and optional deduplication identity; they do not provide ad hoc visual classes or raw backend error text.

Notification state is ephemeral client state: it is not persisted, is independent from TanStack Query cache, and is cleared when the authenticated session changes. Toast styling uses the application semantic theme and must not inherit per-book reading-theme variables. Success and informational notifications are polite status updates; errors and warnings remain discoverable long enough to be read and expose an explicit dismissal or recovery action when one exists.

The toast host uses a neutral application surface with severity-colored icons. At most three notifications are visible; additional notifications wait without starting their dismissal timers. Hover and keyboard focus independently pause dismissal. The notification API merges identical active feedback by severity, message key and parameters (or literal text), and title; notifications with actions or persistent lifetimes require an explicit event-and-object key to merge. Producers replace feedback by sending a new notification with the same key; task progress remains owned by the existing task panel. A replacement resets its dismissal duration and removes obsolete titles or actions without losing active pause reasons. Batch feedback distinguishes success, partial success, no change, and complete failure, and includes meaningful counts. Closing a notification never cancels its underlying task.

Visible bottom action surfaces mark their bounds with `data-toast-obstacle`; `contents` measures direct children when the wrapper includes a transparent hover corridor. The toast host measures only horizontally intersecting surfaces and raises its bottom clearance above them, constraining stack height to the remaining viewport. Changes to marked surfaces and viewport size trigger recalibration; notification producers do not choose pixel offsets. This applies to library batch actions, upload result rows and actions, modal footers, and visible reader bottom controls.

### 6.2 Reader
- Rendering engine is vendored **foliate-js** (`public/foliate-js/`, not npm epubjs). `FoliateReader.ts` adapts the vendored engine: dynamic `import()` of `reader-entry.js`, manages reader lifecycle (render, pagination, annotations, progress). The vendored source and current adapter code are the implementation reference.
- Reader media interaction stays split at the iframe boundary: vendored `view.js` recognizes standalone raster `img` and SVG `image` clicks, suppresses the generic page-turn event, and emits structured media metadata; it also routes standalone image context-menu/long-press gestures to the host, with a pointer long-press fallback for touch/pen and deduplication against browser `contextmenu`. `FoliateReader` forwards the section/CFI/source/alt payload to the host. Images inside links, buttons, footnote references, or other interactive controls retain the control's existing semantics. The host-side viewer provides fullscreen fit-to-viewport viewing, bounded zoom, wheel/double-click zoom, mouse drag, touch pinch/pan, Escape/backdrop close, download of the current Blob-backed resource, clipboard copy (normalized to PNG when required), and a compact context menu for view/save/copy. Image navigation, system sharing, and broader resource-management UI remain later capabilities.
- Inline EPUB audio/video stays native and non-blocking: the vendored core prioritizes instant text rendering over heavy media decompression. During chapter XHTML preparation, heavy video and audio sources are deferred into `data-bd-deferred-src`, allowing chapter text to render without waiting for multi-megabyte binary decompression from the EPUB archive. Once rendered, `FoliateReader` resolves the Blob URLs asynchronously via `section.loadHref()` and uses adaptive `.bd-video-wrapper` sizing: media with a poster or source preserves its natural ratio, while empty placeholders fall back to a minimum 16:9 card. Loading feedback waits for media readiness, native and custom controls do not overlap during loading, and failed media exposes a retryable error state without interrupting text rendering. The vendored core preserves controls, source, track, and poster semantics and suppresses reader page-turn handling when a media element is clicked. The Loader owns static and dynamic media Blob URLs and releases them with the section/frame lifecycle; React does not create a second media cache or custom player for this baseline.
- The vendored EPUB core is based on the reproducible upstream foliate-js baseline (revision snapshot `4512f39859280b8c1f1e6fefa4f104f9e09c55e5`, submodule `74d8022c3700ea76088afd58c3ae6dabfcaf2cc4`). Bookdock-specific behavior belongs in the adapter or an explicitly recorded `bookdock:` patch in `PATCHES.md`. The scoped compatibility refresh is closed for markup/resource recovery, dynamic resource lifecycles, scripted layout, fixed-layout bitmap sizing, image interaction, native inline media boundaries, and Media Overlay host wiring; each is recorded against the authoritative vendored snapshot. Future upstream updates must replace the core as a whole and replay this patch ledger before changing the runtime baseline.
- EPUB content is untrusted input: scripted content is denied by default at the core resource policy, and iframe sandboxing remains defense in depth. A future user/per-book permission setting may choose a different default or per-book override only after a separate threat-model and capability review; the core must still deny dangerous capabilities regardless of that setting, and URL parameters are not the product control surface. Resource resolution is manifest-first, with a bounded fallback to unambiguous, normalized entries that actually exist inside the same EPUB archive; missing or ambiguous entries must not become fabricated Blob URLs, and fallback must not bypass the script policy. When scripts are explicitly allowed, section-level dynamic resource observation remains owned by the core Loader and is attached/detached with the renderer iframe lifecycle rather than reimplemented in React.
- Reader content caching is versioned by the `/file` URL (`bookId` plus `updatedAt`). React Query caches book metadata and reader API data; the reader keeps bounded parsed-EPUB, chapter-text, and cross-mount binary-resource LRUs for the current session. Raw EPUB chapter text is also persisted in IndexedDB under the versioned book namespace with a 20 MiB per-namespace LRU budget; storage failures degrade to the network path. Binary cache entries store source data rather than permanent object URLs, so each view can create and revoke its own URLs without repeating ZIP decompression. In-flight entries are not considered warm until they resolve successfully; failed or missing entries never suppress loading feedback. No cache is unbounded, and a full page refresh clears the in-memory reader caches.
- Reader lifecycle is generation-scoped: only the active reader instance may publish readiness, TOC, relocation, navigation-pending, or error events to React. Switching books resets ephemeral reader state (including TOC and sidebar visibility) before the new view can publish content, so a previous book cannot appear while the next one is loading. Saved-progress restoration gates writes until initial navigation settles, falls back from invalid CFIs to fractional progress, and exposes retry/start-over recovery for failed initialization.
- A user TOC click records the selected href immediately, even before the renderer is available. Once available, the renderer navigates to that target ahead of saved CFI, saved fraction, or default first-chapter startup positioning. The clicked entry stays highlighted while awaiting relocation and remains selected on navigation failure; failure and retry feedback stays in the reader body. Each sidebar panel keeps a per-book scroll position, and chapter-grouped notes wait for the reader TOC before rendering.
- TOC scrolling distinguishes startup positioning from restoring browsing context. A fresh page load waits for the reader TOC and positions the current chapter without animation. Same-page remounts and panel/tab reopens restore the saved visible entry and its viewport offset when the chapter is unchanged, with a pixel-offset fallback for older saves. Chapter changes scroll only when the destination is outside the viewport; explicit locate expands its ancestors and may animate. Leaf rows have stable dimensions even when content rendering is deferred. Positioning verifies the final viewport, and user scroll input cancels pending correction. Notes/statistics updates never restore the TOC viewport; leaving the reader flushes its latest visible position.
- Text replacement is a shared, bounded execution pipeline rather than a per-DOM-node string helper. Pattern rules operate on a section text stream that can span inline markup while preserving the surrounding DOM structure; title rules operate on chapter/TOC title strings, and point patches operate only on content snapshots. The shared compiler normalizes the supported Legado inline flags before execution, validates replacement references, and runs potentially expensive regular expressions in an isolated worker with a hard timeout so a pathological rule cannot freeze the reader or server request. Rendering, match counts, search, AI visible-corpus generation, and TXT export must consume the same replacement semantics.
- Reader positions have separate persistence semantics: the progress `cfi` may remain a layout-oriented `chapter:index:fraction` coordinate in scrolled mode so resume and coverage restore the viewport proportion, while `ReaderLocation.contentCfi` is the raw EPUB CFI produced from the live visible Range. New highlights, ideas, and bookmarks persist that one content CFI in `cfiRange`; `cfiAnchor` is compatibility metadata, not a second navigation coordinate. Annotation chapter metadata also persists the TOC item's `chapterHref` alongside the display label, because labels are not unique. Bookmark activation uses CFI range containment/overlap rather than string equality, so responsive reflow does not clear the marker. `FoliateReader.display` navigates annotations by their content CFI; existing fraction-based bookmarks remain a legacy fallback and are not migrated.
- Highlight replacement may send `replaceAnnotationIds` with an annotation creation request. The server validates the readable book and performs same-user, same-book highlight retirement plus creation/restoration in one transaction; stale or foreign replacement IDs do not affect other users, and ideas, images, bookmarks, and other associated records are not part of this replacement operation.
- The selection toolbar keeps AI chat and quick commands as separate actions: AI chat carries the Reader-visible selection into the composer without sending, while the adjacent quick-command action opens a compact anchored menu and sends the chosen template immediately. The AI composer has no persistent slash button; typing `/` at the beginning of an otherwise empty prompt opens the enabled, ordered command picker above the composer, filters it as the user types, and selecting a command only prefills the prompt. An unmatched slash query renders a compact localized no-result state and remains sendable as an ordinary message. `{SELTEXT}`, `{SELPARA}`, and `{CHAPTER}` remain literal in the input and user message; at request time, each token is replaced only when its current Reader-visible value exists, otherwise the token is left unchanged. A source used by a token is not duplicated in the provider's direct context wrapper, while the message still shows that source as a quote above the prompt. Selection-toolbar and slash-menu entry points create the same quick-command invocation; they differ only in immediate-send versus draft behavior. The AI panel exposes temporary attachments, thread reading scope, and thread tool selection as separate controls; messages render a collapsed Answer Basis from persisted receipt and final citations, with source jumps and usage details available on demand but no system prompt, hidden reasoning, or raw tool payload. Tool hits remain internal while a generation is active; only after the final answer is complete are citation markers validated, renumbered, and matched to the citations actually referenced by that answer, so Answer Basis does not appear early or list unused search hits.
- Desktop reading-area taps dismiss an open sidebar only while the sidebar dock is unlocked; a locked open sidebar remains independent from the top/bottom reading chrome. Touch drawers remain dismissible from the reading area. The desktop sidebar width is device-local, uses the same 200–640 px bounds while dragging and restoring, and therefore preserves every reachable width across reader sessions. The top header and bottom progress strip use the same 300 ms translated-position transition, including Tailwind 4's individual `translate` property rather than relying on the shorthand `transform` property.
- Reader page marginals (optional book title/chapter/progress information, distinct from React reading controls) use flow-specific geometry. In paginated flow they remain outside `#container`; their rail height is the maximum of the configured page margin and the minimum needed for active configured fields, scaled to marginal font size. Empty text caused by transient chapter/time/progress state does not alter geometry, while three `none` fields add no rail minimum. In scrolled/continuous flow the rails do not reserve vertical space: stable physical L/C/R slots float over the scroll viewport, empty slots and their cells are transparent and pointer-transparent, and only rendered text receives a compact opaque reading-theme backing, without backdrop blur or whole-label opacity. Book content can scroll fully past the labels. `FoliateReader` owns three-slot text composition and font preference; the paginator owns positioning. Physical L/C/R slots stay stable across page count, flow, vertical writing, and RTL. In paginated mode, a positive `max-column-count` remains the exact user-selected 1/2/3 count; only automatic/non-positive values derive a count from width.
- Paginated spine sections may share a spread when a section ends before its final column; chapter boundaries do not insert blank columns. On a spread containing two sections, the later visible section owns the current position, chapter label, and subsequent mode switch. Switching from paginated to non-continuous scrolled flow discards adjacent section views before rendering, so the viewport contains only that current section.
- Reader appearance is stored as a versioned theme library in the account's `customThemes` settings value or in device preferences. A named theme specifies at least one component among an optional palette, an optional CSS card, and an ordered list of highlight cards. Palettes own their wallpaper references and CSS cards own their image manifest. The initial library contains four themes and four palettes with the existing built-in IDs. Legacy self-contained themes are expanded into cards on read, preserving their theme IDs. The current format preserves edits and deletions. The reader and Settings share the editors, and a trial materializes a draft in a session slot scoped to the open book.
- Appearance resolves independently of the reading preset chain. The reader's system, day, or night mode selects the active day/night slot. Account defaults refer to named themes; the global appearance may additionally hold one slot selection per tone (`globalThemeSelection`), a global CSS mode (`follow` the effective theme, explicit `off`, or one named CSS card), and ordered global highlight adds/removals. A slot selection can refer to a named theme or an explicit palette combination. The reader Theme tab is the only place a theme, palette, CSS card, or highlight rule is enabled; the settings page manages the library and import/export only. Theme and palette edits target the currently effective day/night slot, including device theme changes in system mode. Manually enabled CSS and highlights are shared across both tones. Reading presets retain typography, layout, chrome, and behavior only — theme and appearance keys are global-only and are dropped from preset snapshots on read.
- Per-book reader settings are four independent groups (font, layout, display, theme), one toggle per reader Settings tab plus the preset binding. A group enabled for a book starts from the current effective values and stores only fields explicitly changed for that book; disabling clears that group and the other groups keep working. Inheritance distinguishes "inherit" from "explicitly off": a stored book value is never dropped for coincidentally equaling the shared value. Effective resolution is per-book value → the book's bound preset → the device's active preset → the global config. While a typography, layout, or display group is off, edits write into the bound preset, device active preset, or global config in that order. Settings PATCH accepts an empty group to enable it and null to clear it. The display group covers reading mode, columns, scroll, animation, Chinese conversion, clean reading, marginals and idea display; the theme group covers the per-book day/night theme selections, CSS override (inherit / off / one card) and highlight adds/removals. Theme, palette, CSS and highlight edits in the Theme tab write to the global appearance unless the book's theme group is enabled. The user-private `readerSettings` value stores the four groups for a server or device book; legacy `viewSettings` diffs migrate field-by-field into the new groups. Legacy custom combinations retain their CSS and ordered highlight lists in their original day/night slots until the user reapplies a theme or overrides the respective component. Remote guest book choices are browser-local.
- The panel shows the chosen theme as selected while its defined components match the effective appearance. A theme-defined palette and CSS card must match, and the theme's own highlight rules must remain enabled in their original relative order. Changing the palette or CSS leaves a theme selected when it leaves that component unspecified. Extra highlight rules are allowed. If a specified component stops matching, the theme card loses its selection. Actively selecting a theme applies what it explicitly specifies and keeps compatible extras — a new theme without CSS keeps the current CSS, and its rules replace the previous theme's base rules while extra rules stay layered. Conflict resolution writes only into the current editing scope (global or the book's theme group). System day/night switching only re-resolves the effective result and the selected display; saved selections are never rewritten. Exactly one CSS card applies at a time: global CSS follows the current theme, is explicitly off, or names one card, and a book inherits that, or is explicitly off, or names another card — following a theme uses the CSS of the theme this book actually resolves to. Highlights resolve from the effective theme's rules, then the global adds and removals, then the book's adds and removals; rules dedupe keeping existing priority order, the rule count is unlimited (per-rule and per-paragraph resource budgets in the matching engine still bound pathological patterns), and an explicitly disabled rule is never restored by an inheritance-source change.
- Forced reader typography overrides (`覆盖书籍字体` / `覆盖书籍布局`) and their renderer branches apply only to normal reflowable EPUB: TXT always reads with the ordinary font and layout settings (both branches disabled), fixed-layout books skip them, and while clean reading is active the toggles are hidden because clean reading already owns original styles and media. Custom CSS does not affect their availability in reflowable EPUB.
- In scrolled flow the paginator paints the paper on the centered publication body, with the outside color visible in the gutters. Publication background behavior and the existing pagination geometry remain renderer-owned. A palette can supply a wallpaper with opacity and blur. The reader and paginator place wallpaper on separate surfaces behind content where applicable. Missing local image bytes leave the color fallback available.
- The CSS editor exposes publication CSS for TXT and reflowable EPUB. The compiler confines selector subjects to publication body descendants, and `[data-bd-chapter-title]` targets chapter titles across both formats. The section stylesheet follows the reader stylesheet, and the paginator anchors the visible range across stylesheet changes. The parser validates stored CSS as well as drafts and injection. It rejects external resource loading and global rules. The supported image form is `url("bd-asset:<assetId>")`. Runtime resolution is restricted to the effective card's manifest and drops declarations with unresolved image references. The stored package and card shapes still accept validated `uiCss` for compatibility. The current editor writes publication CSS and the reader supplies an empty UI CSS block.
- Theme CSS can use system font stacks and quoted `"bd-font:<fontId>"` tokens in `font-family`. The editor inserts the selected font and fallback stack. The reader resolves tokens through its font catalog and builds a section-local sheet for the referenced fonts, retaining authored fallbacks. Font bytes and generated URLs stay out of theme definitions and packages.
- Automatic highlight rules operate on the reader's displayed text after transformations. Paragraph and hard-break boundaries constrain matching. The matching core uses exact capture offsets, skips empty matches, and applies rule priority independently to text color, background color, and line. Capture styles override their rule's whole-match effects field by field. A worker runs regexes within per-rule and per-section budgets, with literal matching available if a worker is unavailable. Generation checks prevent stale results from painting.
- Automatic text color and backgrounds use section-local CSS Custom Highlight ranges. Solid, wavy, and dashed lines use a decorative SVG group beneath interactive annotations. The renderer reuses cached matches to repaint manual overlaps, suppressing only the shared effect within the manual marker or line interval. Automatic marks do not add annotations or change publication markup. Fixed-layout books skip this feature. The rule editor's optional sample is stored with the card and omitted from rendering rules and packages.
- Image bytes live in IndexedDB `bookdock-theme-assets` under separate signed-in account and device scopes. Theme definitions sync stable IDs. The asset store validates image bytes, dimensions, and quotas and deduplicates within a scope by content hash. Draft images stay in memory for preview and trial until save. The client limits images to 20 MiB and 8192 pixels per axis, CSS cards to 32 images, and each browser scope to 512 stored images and 512 MiB. The scoped URL pool revokes temporary URLs as consumers release them. Theme edits, deletions and imports retain saved image bytes within the scope budget. A tab's snapshot cannot establish whether another tab or a pending sync still references a local image. Delete undo restores deleted entries and conditionally reverses the affected theme references and defaults against current values.
- Migration `0069` adds `theme_assets` and `instance_theme_items`. Signed-in saves and package imports upload images under the account through `POST /api/v1/reading-themes/assets`. Rendering and packaging can fetch missing local bytes by stable ID through `GET /api/v1/reading-themes/assets/:assetId`. Server image metadata has an owning user and a personal or instance scope, with image bytes addressed by content hash through `StorageDriver`. Reads resolve the caller’s own asset first, then an instance-shared asset. Device and guest drafts remain browser-local.
- `/api/v1/reading-themes/instance` lists shared definitions. Only the instance owner can publish or unpublish items, and publishing promotes referenced wallpaper and CSS images to instance scope. Members and guests can apply shared items or copy them into their own library. Shared item selection and appearance stay personal.
- Portable theme packages are ZIPs with a versioned `manifest.json` and `assets/<assetId>.<ext>` files. The manifest carries a `themes` array, optional standalone `palettes`, `css`, and `highlights` arrays, and asset metadata. Each theme embeds its referenced card content. Export fails if any referenced image is missing. Import validates entry paths, file counts and byte limits, image metadata, CSS, and rule shapes before storing images, then remaps package asset IDs to scope-local IDs. The settings page merges cards by content against the current library after asynchronous import completes. A suffix distinguishes names when different content uses the same name. Packages omit account data, reading records, temporary URLs, fonts, and highlight samples.
- Reader font chips render each font name in its own typeface and load only visible options. The reader header retains local-font leases across settings tabs and popover close/reopen, and releases them on exit or font removal.

Server-book search identity is independent of the content provider: reading a full-book browser cache must retain online server search pinned to the cached revision. Local EPUB providers expose raw chapter markup to browser search, including when used for offline server-book caches.

Current-chapter search remains in the browser. Online full-book search scans the visible content revision on the server, in spine order, using the prepared EPUB ZIP index and existing bounded raw-entry cache; it does not build a full-text index or return chapter bodies. The authenticated streaming endpoint emits bounded batches of hit excerpts and section/offset anchors with scan progress. The client may show results while scanning, and must distinguish completed, truncated, partial (chapter failures), and canceled states. Replacing or clearing a query aborts its stream. The endpoint resolves current read access on each search and requires the reader's revision ID, so private, shared, and guest access continue through the normal reader access contract and stale renderer sessions cannot search a newer revision. Search configuration includes the reader's replacement and Chinese-conversion settings; transformations are applied to request-local text after extracting raw XHTML, and transformed text is never written to shared raw-content caches. Regex evaluation is isolated in terminable worker threads with a per-chapter deadline, bounded input size, and bounded match count; cancellation terminates the active worker. Each user can run one search at a time, and the instance allows up to four. Workers use a 256 MiB old-generation heap limit and per-chapter deadlines of three seconds for regex and ten seconds for plain text. Failed chapters are skipped, and about 30 seconds of accumulated scan timeouts ends the scan with partial results. Full-book scan reads do not promote chapter entries into the hot cache.

Server offsets are measured against a deterministic text projection matching the reader's search corpus: text nodes in document order, script/style/noscript excluded, and one virtual space between block ancestors. The renderer resolves each section/offset against its own live transformed DOM before highlighting; if content replacement or conversion changes offsets or removes the exact hit, it must locate the reported match text in order and decline to highlight when the mapping is ambiguous. Shared result caches are not introduced in the first version. Current-chapter-first ordering and merging server results with locally cached chapter scans remain out of scope. Offline search retains its existing client behavior and is labeled as device-local; online full-book search never downloads chapter bodies as a fallback.

Excerpts preserve the existing 50-character normalized-whitespace context and ellipsis semantics without normalizing the entire chapter for every hit. Each hit chapter prepares whitespace-run boundaries once so regex hits inside long whitespace runs can skip them without rescanning. Highlight drawing builds a single text-node offset map per live document batch. Development diagnostics report load, parse, replacements, conversion, extraction, matching, excerpts, highlight submission, cache hits, first-result emission, and total wall-clock time; concurrent stage totals can overlap and must not be added to infer wall-clock duration. Asynchronous paint is outside the highlight submission metric.

Per-rule replacement match counts ("N 处" badges in the per-book replacement dialog) stream from `POST /api/v1/books/:id/reader/replacement-counts` for server-backed EPUB/TXT books, so opening the dialog never pulls chapter bodies to the browser. The request carries only the match-relevant rule fields (`id`, `pattern`, `isRegex`, `applyTo`) and the reader's revision ID; rules are counted independently against original text, including currently disabled rules, exactly like the renderer's client-side counter — titles are grouped per heading, non-linear sections are excluded, and every linear chapter whose declared media type is text-like (`text/*`, XHTML, XML-family) is scanned. Counting shares the search worker entry point with a 256 MiB heap cap, per-chapter deadlines of three seconds for regex rules and ten seconds otherwise, and two instance-wide slots with one scan per user. Unlike search, the scan promises an end-to-end wall-clock budget (about 30 seconds covering manifest, entry reads and workers) and throttles progress events so NDJSON traffic stays bounded on multi-thousand-chapter books. Malformed XML chapters contribute zero, matching the renderer leaving them untransformed. DTD entities the server parser cannot resolve make the scan partial. `partial` results are never displayed or cached, only a `complete` terminal for the current revision is, and a missing endpoint on an older server is the only failure that falls back to the client-side whole-book walk. Device-local books keep counting their own markup in the browser.

### Annotation text and bookmark context

The idea editor uses the same selection-fragment placement kernel as the selection toolbar, constrained to the live reading viewport and visual viewport. Its layer sits above the reader sidebar. Page/scroll modes share one compact amber-accented editor, growing with draft content up to a bounded height; narrow or keyboard-reduced viewports constrain the entire editor and retain an internally scrollable input. It has a plain rounded outline without a pointer arrow.

Personal reader marks use deterministic SVG ink: marker backgrounds have a single theme-aware opacity, while straight and wavy strokes use subtly varying width and tapered ends. This presentation is separate from search/TTS overlays and does not alter stored annotation ranges. Notes-list backgrounds retain their existing appearance; line marks use inline SVG backgrounds with cloned fragment decoration and bottom clearance so line clamping does not cut off the ink.

- Highlights and ideas persist the complete selected plain text, including semantic paragraph and line breaks, with a shared 100,000 UTF-16-code-unit limit. Oversized selections fail before optimistic replacement; no creation entry point silently truncates text. Display clamps never affect storage, copying, or exports.
- Reader text extraction separates block boundaries with blank lines and explicit line breaks with newlines, excludes hidden and reader-owned content, and does not insert separators between inline nodes. Authored indentation is retained without adding universal paragraph indentation in sidebar cards.
- Bookmarks retain their editable title in the existing annotation `text` projection and store an independent nullable `contextText` snapshot (up to 240 Unicode code points around the content CFI). Renaming only changes the title. Old bookmarks preserve their titles and have no context; historical flattened or shortened quotes are never guessed or overwritten.
- Bookmark lists retain a fixed blue icon as the type indicator. Optional titles use the primary text hierarchy; excerpts share the same smaller, readable text treatment with or without a title. Excerpt backgrounds and borders remain subtle so nested cards do not compete with the bookmark title or icon.
- New ideas use amber independently of remembered highlight colors; existing idea colors remain intact. Idea cards use subtle amber quote treatment. All notes-list text toggles share the bookmark-style bottom-right overlay (10px text, identical chevron, background, border and shadow), visible on card hover or keyboard focus on desktop and always visible on mobile. Toggles do not reserve a separate line; temporary overlap with the last few characters is intentional. Personal idea marks use tapered dashed ink, with theme-aware opacity, without changing generic overlay defaults or annotation hit targets.
- Lists render stored paragraph separators as distinct text blocks with a compact 0.4em gap; explicit single line breaks remain within a paragraph. Highlight decorations cover non-whitespace text lines only, never paragraph spacing. Stored text, copying, and exports retain the original separators. Lists preserve plain-text paragraph structure. Bookmark searches, copying, and Markdown/text/CSV exports include the independent context. Personal ownership and content-CFI navigation remain unchanged.

- Connected readers use BookState (database-backed progress payload and readFraction), Highlight, Bookmark and Idea APIs.
- The vendored `FootnoteHandler` prefers explicit EPUB/ARIA references and uses a declared note target or a verified return link to identify undeclared markers. The popup isolates note content from chapter layout. An unlinked Duokan image with note text in its `alt` opens as plain text. Nested popups have their own back history. A popup link back to its reference leaves the main reading position intact, while ordinary book links and popup fallbacks use the reader's jump history when they actually move.
- On reflowable EPUBs, the font override changes the font family while preserving the book's sizing rules. The reader's base font size scales relative sizes and absolute font-size declarations normalized to `rem`. Clean reading uses reader-controlled sizes for known note markers and bodies and provides a text marker for Duokan controls whose image was removed.
- Reader sidebar has TOC, notes and stats tabs. Stats uses combined book history for total time, coverage, reading days and recorded word volume, with quick retroactive entry and record maintenance. The full calendar/trend/distribution view belongs to the archive; the reader panel has no separate archive-jump control. Opening stats flushes the in-progress timer. Reader prefetch warms only the live per-book total (used by the navigation badge) and ledger; the retired mixed-detail feed and chart helper have no remaining consumers. Per-book reading days in archive microcards and book-time lists use the same sixty-second threshold as the ledger; shorter sessions still count toward duration.
- Jump history (后退/前进): browser-style session history, in-memory only and cleared on book switch. `FoliateReader.display`/`scrollToPercent` is the chokepoint — every user jump (TOC, note/bookmark, search result, progress drag) emits `willJump` with the position being left, which `Reader.tsx` pushes into `features/reader/jump-history.ts` (back/forward stacks, cap 50; a new jump clears the forward stack). Internal navigation opts out via `display(target, { internal: true })`: the initial open, saved-progress re-display, and the history back/forward buttons themselves. Page turns and scrolling never enter the history.

### 6.3 Companion browser extension

The companion extension is an independently versioned `apps/extension` app in
this monorepo (ADR-22). Its single purpose is receiving EPUB/TXT files dropped on
a permitted HTTP(S) page, uploading them to the configured instance's private library,
and opening the existing Web reader or homepage. The shelved local-library/reader prototype
is not resumed. Chrome MV3 is the primary target; Firefox uses the same code and
a separately generated manifest with an event background page.

Instance URL, token, connection identity and preferences live in extension-origin
IndexedDB, never in page DOM, content-script storage, URLs, telemetry or logs.
`GET /api/v1/auth/me` exposes optional `tokenPermissions` only to authenticated
access-token requests, letting setup reject a token without `ext:upload`.
Connection setup also reads the public instance upload limit. The first release
accepts HTTP(S) instance root URLs; no password or Cookie extraction is involved.

Content scripts run in isolated worlds, only handle trusted file drags,
and leave native file inputs/editable targets, unsupported files, and Shift-held
drags to the page. Acknowledged 256 KiB chunks cross the extension messaging
boundary; an atomic IndexedDB transaction validates sender tab/frame, sequence,
declared size and connection generation while appending each chunk. Jobs capture
their destination identity, not a credential. An extension upload tab shows
handoff/network progress, cancel and retry; long network requests do not depend
on a service worker staying alive. Jobs belong to a batch; each file settles and
retries independently with the same three-request concurrency as Web. The local
file dropzone, rows, progress, status, retry and footer are one `UploadFilesPanel`
used by Web and extension; Modal, Button, ToastStack and toast state are likewise
shared. Only transport/instance handling and extension navigation are adapted.
Picker additions are staged until Upload; drag additions start immediately.
Successful rows retain metadata, never file chunks, until the batch is dismissed.
A job cannot upload after the configured
connection changes. Expiring leases prevent simultaneous uploader tabs from
submitting the same job. Successful, dismissed and expired jobs remove their
temporary chunks; complete failed/cancelled files remain recoverable for at most
24h. Interrupted handoffs retain a failed row but discard partial chunks and
require the user to select the source file again.
Alarms, startup and job operations sweep stale transfers. No local book library,
reader, synchronization or permanent reading data is created.

Automatic receipt requires access to ordinary HTTP(S) sites. Browser-internal,
store and other protected surfaces cannot be injected; the toolbar opens the
extension upload page with a file picker as a fallback. Enabling/disabling and
connection changes refresh existing permitted tabs without exposing credentials.

After an entirely successful batch, optional automatic opening navigates a single
file to `/books/{bookVersionId}?account={userId}` and multiple files to the instance
homepage. Partial failures stay visible for retry; already successful/duplicate
rows are never retried. Manual Open Bookdock follows the same single/multiple
rule, and the automatic-opening preference is stored with the connection.
`account` is a non-secret expected identity, not authorization: the server still
enforces the normal session and library ACLs. The Web preserves validated reader
destinations across login and displays an account-switch screen before mounting
the reader when the session belongs to a different account. Access tokens never
become Web sessions. Web reading remains independent of the extension.

---

## 7. Config & Env

Single `config.ts`, zod-validated then `Object.freeze`:

| Env | Default | Notes |
|---|---|---|
| `PORT` | 18423 | listen port (1–65535); shared by the server, container launcher, and image health check |
| `DATA_DIR` | `./data` (`/data` in image) | storage root for library & covers |
| `DB_PATH` | `${DATA_DIR}/bookdock.db` | SQLite path |
| `JWT_SECRET` | — | if unset: generate random hex, persist to `${DATA_DIR}/.jwt-secret` and reuse; env overrides |
| `LOG_LEVEL` | `info` | minimum structured log level; all output is one JSON object per line |
| `UPLOAD_MAX_BYTES` | `104857600` | default max book upload (100MB); runtime-overridden by the owner-set `uploadMaxBytes` instance setting |
| `FONT_UPLOAD_MAX_BYTES` | `104857600` | max font upload (100MB) |
| `AVATAR_UPLOAD_MAX_BYTES` | `5242880` | max avatar upload (5 MiB); GIF thumbnail output has a separate fixed 2 MiB limit |
| `AUTH_RPM` | `5` | per-client-address + username failed login limit, and per-client-address invite-guess limit |
| `TRUSTED_PROXIES` | `127.0.0.1,::1` | comma-separated trusted proxy IPs/CIDRs (`none` disables); only peers in this list may supply `X-Forwarded-For` / `X-Real-IP` for rate-limit client identification |
| `STORAGE_DRIVER` | `localfs` | env seam for a second `StorageDriver`; the WebDAV tier (`TieredStorageDriver`) is selected per boot from the `instance` storage-backend columns instead, and takes precedence when the owner enables it |
| `AI_PROVIDER` | `openai` | headless default only; used when the user has no stored AI profile |
| `AI_BASE_URL` | provider catalog default | headless default only |
| `AI_API_KEY` | — | headless default only |
| `AI_MODEL` | provider catalog default | headless default only |
| `AI_MAX_OUTPUT_TOKENS` | `8192` | global cap, applied regardless of profile source |
| `AI_RPM` | `20` | per-user sliding-window chat request limit; active-request concurrency remains 1 |
| `AI_TIMEOUT_MS` | `300000` | maximum wall-clock time for one provider chat/embedding operation |

The shipped `docker-compose.yml` sets no environment variables: `NODE_ENV`, `DATA_DIR`, and `PORT` are image `ENV`s and everything else runs on defaults; overrides are added as an `environment:` block. Backup = tarball `DATA_DIR`.

---

## 8. Testing / Lint / Types

| Discipline | Command |
|---|---|
| unit/integration (Vitest, hono/testing) | `pnpm test` |
| OxLint (root `oxlintrc.json`) | `pnpm lint` |
| tsc --noEmit per package | `pnpm typecheck` |
| CI (lint → typecheck → test) | GitHub Actions |

---

## 9. Deployment

- **Release version source**: the root `package.json` `version` is the only manually maintained application version. `scripts/sync-version.mjs` derives it into the workspace package manifests and `packages/shared/src/build-info.ts`, which is the runtime source consumed by the server and Web About/update surfaces. Root development and production builds run the sync first; CI and release checks fail on drift.
- **Docker**: multi-stage. The build stage compiles all packages, then deploys the server package alone with production dependencies; the web package is copied as static `dist` output. The final image contains no build toolchain and runs one Node process on one port. The server bundle includes `@bookdock/shared`; `better-sqlite3` is installed in the Linux build stage so its native binary matches the runtime image.
- **CI and release boundary**: pull requests to `main` and pushes to `main` run lint, typecheck, unit/integration tests, a production Docker build, container health smoke check, and the in-container update/rollback integration test. A `v*` tag selects a release; the release workflow must verify that the exact tagged commit has a successful `main` push CI run before publishing the Docker image and in-panel update artifacts. Release publication checks tag/package version agreement and packages the already-validated source revision; it does not use a source version change as a CI trigger.
- **docker-compose.yml**: minimal on purpose — defaults to the published `loofffff/bookdock:latest` stable image while retaining the build context for local builds; set `BOOKDOCK_IMAGE` to pin or override the image. It also defines the port mapping, `./data:/data` mount, `restart: unless-stopped`, and no `environment:` block (runtime env comes from image `ENV`s + schema defaults; overrides are added locally). The mutable `latest` tag advances on stable releases only; a version tag remains available for deployments that need a fixed release.
- **Health**: `GET /api/v1/health` → `{ data: { ok: true } }`; the image `HEALTHCHECK` probes this endpoint (compose does not duplicate it).
- **Response compression**: the server negotiates gzip/Brotli for eligible JSON and static responses while preserving `HEAD`, range/206, and non-compressible EPUB/image binary semantics required by the reader.
- **Persistence**: all mutable state lives under `DATA_DIR`, including SQLite, uploaded files, generated content, progress, `.jwt-secret`, and — once an in-app update has run — the managed application code itself (`releases/`) and pre-update snapshots (`snapshots/`). A cold backup copies the complete directory while the container is stopped; restore replaces the complete directory before startup. Preserve `.jwt-secret` because AI, TTS, and Legado encrypted settings still derive keys from it; login sessions live in SQLite.

### 9.1 In-app self-update (ADR-25)

- **Code truth is the volume, not the image.** The image ships `runtime + launcher + factory app`; PID 1 is a deliberately minimal `node /app/launcher.mjs` (no dependencies, never updated from the panel) that resolves `DATA_DIR/releases/current` (an atomically renamed pointer file) and falls back to the image's `/app` — overridable via `BOOKDOCK_FACTORY_ROOT` — when no managed release exists. If the image version is newer than the volume's current release, the image wins ("official pull always wins", strictly newer comparison), so `docker compose pull` remains a valid upgrade path forever.
- **The volume holds at most two releases** (`current` + `previous`); the rollback path must never depend on the network or on an upstream artifact still existing. The factory copy in the image is the first update's rollback target.
- **Per-release CI artifacts** accompany the image, exported from a dedicated `bundle` Dockerfile stage so image and artifact are the same tree: `bookdock-<version>-linux-x64-musl.zip` (server bundle + web `dist` + production `node_modules` with the prebuilt `better-sqlite3`, plus the `release.json` the launcher reads), a detached `<file>.sha256`, and that `release.json` also uploaded standalone as the release asset the panel reads (`version`, `nodeMajor`, `libc`, `createdAt`). Zip is deliberate: the extracting side is the running server, which already depends on `jszip` and has no tar reader or build toolchain. The artifact carries no launcher. The updater verifies sha256 before extraction, extracts zip-slip-safe and size-capped into `releases/<version>.work/`, then renames the staged `app/` tree into place and removes the work directory. A non-matching `nodeMajor`/`libc` is refused before any byte is written, with a message pointing non-alpine deployments at `docker compose pull`.
- **The update state machine** (`POST /api/v1/system/update`, watched by owner-only `GET /api/v1/system/update/status`, cancelled with owner-only `DELETE /api/v1/system/update/:progressId`; refused outright when `BOOKDOCK_LAUNCHER_NONCE` is absent): single-flight reservation keyed by the client progress id, with idempotent retries and conflicts for another active task. A bounded `releases/update-state.json` record is the authoritative resumable task/last-result snapshot; it stores lifecycle timestamps, current phase/action, phase duration, safe error code/message and request id, plus phase-specific counters, never raw logs, credentials, or full request URLs. Each independently reported phase is real work: snapshot pages/total pages, download connection/response/receiving with received bytes and optional content length, extraction file/byte counters with percentage only when a reliable total exists, and explicit checksum/promotion/launcher-check actions. No weighted aggregate percentage is used. Status carries an `active`/`terminal` outcome discriminator so transport/query errors remain distinct from completed results. The running process preserves the latest terminal result across a page reopen; the launcher updates that same record to `succeeded` or `rolled-back` after its version health gate and snapshot recovery.

  The order is check → automatic snapshot → download → verify → extract → atomic promote → `pending` marker → server exits `75` (`EX_TEMPFAIL`) → launcher re-resolves and health-gates the child on `/api/v1/health` plus the version fingerprint `GET /api/v1/internal/version` (mounted above auth, answered only with the per-boot `x-bookdock-launcher-nonce`) → commit (move `current`, keep `previous`) or roll back (restore the snapshot database and report the old running version). Cancellation is accepted only before promotion: abort the active fetch/stream or snapshot operation where supported, wait for exclusive cleanup of `.work` and snapshot retention, then record `cancelled`; once promotion starts cancellation is rejected and launcher health-gate/automatic rollback remains authoritative. Closing a failed, cancelled, or rolled-back result acknowledges it through the same DELETE endpoint, clearing the matching terminal record from memory and disk after queued writes finish; closing an active task only hides the dialog. Terminal pipeline steps reflect the last working phase, with the interrupted step and later steps left incomplete. Snapshot page counts are surfaced by the backup callback. Download has bounded connection-idle and overall timeouts, package size caps, and progress while streaming. Snapshots remain `DATA_DIR/snapshots/<version>-<ts>/bookdock.db`; retain the newest completed snapshot plus any active rollback target and reject its deletion. The in-panel updater changes managed application files only; Compose image pulls retain their independent “newer image wins” behavior. The launcher itself is still updated only through images.
- **Bootstrap**: the first release containing the launcher still arrives via `docker compose pull`; its release notes say so, and the full chain (happy path + failed-update rollback) must pass a Docker integration test with two synthetic versions before that release ships. The launcher itself is only ever updated through images and has a frozen scope.
- **Initialization**: startup applies historical migrations through 0038, runs the legacy data/file bridge only when `books` still exists, retargets dependent foreign keys atomically, then applies guarded migration 0039. Subsequent boots use only the active model. Existing TXT artifacts are preserved rather than rewritten in place; newly generated artifacts use the current generator. The supported baseline remains sequential upgrades from 0.2.0 onward; 0.1.0 is not an upgrade target. Back up the complete database and files before upgrading. A downgrade requires restoring that snapshot together with compatible previous code; the retired database cannot run previous code.
- **Registry publishing**: `.github/workflows/release.yml` publishes `v*` git tags to Docker Hub as a version tag and a major/minor tag; stable tags also advance `latest`. It requires the repository secrets `DOCKERHUB_USERNAME` and `DOCKERHUB_TOKEN`; no registry credentials are stored in the repository.
- **Release gate**: build and inspect the updater ZIP's flattened dependency closure before pushing any image tags or creating the GitHub Release. Dependencies needed after pnpm symlink flattening must remain resolvable in the extracted artifact.

---

## 10. Architecture Decision Records (ADR)

The following stable identifiers summarize the architecture decisions that
remain relevant to the implementation. Their detailed deliberation records are
not part of this public document.

| # | Decision |
|---|---|
| ADR-01 | TanStack Router over react-router-dom |
| ADR-02 | Don't extract @bookdock/db / storage packages yet |
| ADR-03 | Multi-user schema pre-wired |
| ADR-04 | StorageDriver / FormatRegistry interfaces first |
| ADR-05 | Unified `/api/v1` version prefix |
| ADR-06 | nanoid string primary keys |
| ADR-07 | shadcn/ui code ownership, on-demand generation |
| ADR-08 | JSON columns for unstable fields, columns for stable ones |
| ADR-09 | foliate-js replaces epubjs as reader engine |
| ADR-10 | annotations table + full CRUD in P0 |
| ADR-11 | HttpOnly cookie JWT + guard fresh DB user |
| ADR-12 | Historical instance settings ownership model; superseded by migration 0040 |
| ADR-13 | fonts table two-scope ownership (user/instance) |
| ADR-14 | TTS visible-DOM segments and user-owned online configuration |
| ADR-15 | unified reader TTS engines and multiple user AI services |
| ADR-16 | AI chat gateway and explicit reader context |
| ADR-17 | Historical AI lexical index (retired); bounded book retrieval |
| ADR-18 | Historical optional AI embeddings and hybrid retrieval (retired) |
| ADR-19 | persisted AI citations and source navigation |
| ADR-20 | bounded AI search over user-owned book annotations |
| ADR-21 | bounded recipe for historical AI retry |
| ADR-22 | companion browser extension as an isolated app in the monorepo; connected uploader active, local reader shelved |
| ADR-23 | Readest foliate-js as the EPUB compatibility baseline |
| ADR-24 | operation-scoped access tokens for external clients |
| ADR-25 | in-container self-update via launcher and volume-held releases |
| ADR-26 | tiered WebDAV storage backend with bounded local cache |
| ADR-27 | per-user personal metadata sources in a bounded QuickJS sandbox |
| ADR-28 | device vault and unified bookshelf as the shipped client model |
| ADR-29 | explicit one-way device-book upload migration and removable server-book full-book cache with offline write replay |
| ADR-30 | Web offline device-library boot via versioned static Service Worker and decoupled auth/font gates |

ADR identifiers remain stable even when a decision is superseded or its
implementation details change.
- **Legado media projection boundary**: EPUB chapter responses may contain a `<usehtml>` projection with same-origin `<img>` URLs. Those URLs point to an authenticated, ownership-checked media-resource route that reads only image/audio/video entries from the stored EPUB archive. The standard Legado text renderer handles images but strips or externally opens ordinary audio/video markup, so non-image media is represented by a clickable image payload that invokes Legado's built-in `java.openVideoPlayer(url, title, true)` floating player. This keeps playback available regardless of the app's image-click preference without pretending that a text source can provide inline mixed-content controls or EPUB Media Overlay synchronization.
- **Legado EPUB title de-duplication**: The adapter keeps the chapter `title` because Legado's text reader renders it independently in the chapter header, then removes only the first meaningful EPUB heading whose normalized text exactly matches that title. Leading decorative blocks without text, such as logo images, are ignored while looking for that heading; headings after real prose remain content, so in-chapter section headings are not lost.
- **Legado basic inline style projection**: EPUB text may use `<usehtml>` when the serializer finds safe inline styles or semantic emphasis. Only color, bold, italic, underline, and strikethrough are converted to Android `HtmlCompat`-compatible tags (`font`, `b`, `i`, `u`, `s`); external stylesheets, classes, layout, font declarations, backgrounds, and other full EPUB CSS are intentionally not projected through a Legado text source.
- **Legado source indentation preservation**: The EPUB-to-`<usehtml>` serializer preserves whitespace-only text nodes made of full-width spaces (`U+3000`) because they are meaningful paragraph indentation before inline elements such as colored `<span>` dialogue. Other formatting-only whitespace remains discarded, preventing XHTML pretty-printing from becoming visible in the Reading text layout.
- **EPUB source indentation normalization**: Imported EPUB paragraphs may contain literal full-width leading spaces while Bookdock's reader-layout mode also applies the user's paragraph-indent setting. When layout override is enabled, the reader removes leading whitespace from the first text node of each `p` and applies the configured `text-indent` exactly once; when it is disabled, the original prefix is restored and the book's CSS remains authoritative. The normalization is reversible at runtime, keeps generated TXT EPUBs stable, avoids double indentation in converted TXT-based books, and does not alter the Legado projection, which preserves the source text for its own renderer.

### Batch book downloads

Batch downloads remain a Web client orchestration over the existing per-book
file and export routes. The batch-selection response includes the selected
book's effective title, source format, and version id; shared-library rows use
the work's configured default version (or the same first visible version used
by catalog cards). Each prepared file still passes the ordinary per-book
authorization check and TXT exports continue to use the normalized export
pipeline. The existing dialog can keep source formats per book or normalize
every export to EPUB/TXT and keeps its single and batch preferences separate.
Edited variants are determined per book from effective replacement rules;
only failed required rule lookups fail that book. Prepared files remain
available for retry or successful-only delivery, while a failed ZIP assembly
can be retried without preparing those files again. ZIP compression observes
dialog cancellation and account teardown. The browser packages successful
files into one ZIP for multi-book downloads, with sequential file preparation
and unique archive paths; total staged Blob memory still scales with selected
file size and has not been validated for very large batches. No batch download
endpoint, durable job, or alternate permission model is added.

### Identity/configuration retirement boundary (0040)

The supported upgrade input has completed migration 0039 and contains one valid `instance` row for an initialized database. Its owner must be an enabled account with credentials. No legacy role fallback or old key/value configuration conversion runs after retirement. Existing real accounts, credentials, sessions, content and personal data are retained. Migration closes registration and guest access once; later explicit owner changes remain supported. Other effective instance switches and upload limits stay unchanged. Unknown legacy settings are discarded with the old table.

A passwordless legacy Guest may be removed only after checking that it owns no content, libraries, reading data, fonts, integrations or credentials. Only default TOC seed markers, unmodified seeded TOC rules and Guest authentication metadata may be discarded; unexpected data blocks migration rather than silently deleting content. Real-data application requires an operator-reviewed inventory and backup.

Disposable-data isolation also covers existing development watchers: stop any process holding real SQLite files and its automatic restart parent before editing migrations. Explicit environment paths for new checks do not isolate a previously running server. Verify the real database boundary after rehearsal and require approval before restoration or real-data application.

New snapshot manifests use formatVersion 2 and capture the `instance` row from the backed-up database. The database is the restore authority; manifest values are descriptive and are never replayed as configuration writes. Launcher rollback restores a whole database together with its previous release. Legacy manifests remain listable/deletable and usable only for rollback to their matching previous release; they are not imported into the current schema. A database without the required instance/owner boundary fails the retirement preflight. Downgrading current data requires restoring its pre-migration database with the matching old release, never booting old code over migrated data.


EPUB editing uses one portable ZIP/XML package algorithm in shared, with Server adapters retaining their existing spine selection and authorization. Local editing validates bounded archive entries before decompression, performs rebuilds in a cancellable worker, and promotes bytes through the vault publication CAS. Editor resource presentation accepts actual archive resource readers instead of manufacturing a Server manifest. Parsed archives and Blob URLs remain Web runtime leases, outside persistent/query data.

Local note images are book-owned Blob records in the vault files store, with scoped metadata in the note. Draft images have a bounded lifetime and are claimed atomically with note CAS; cancelling a draft deletes only unclaimed records. Note deletion releases its images, content-only removal retains them with the notes, and full book removal deletes them. The common image components resolve local resource descriptors into disposable Blob URL leases; no Server content-file identity, owner or upload endpoint is synthesized.

The common Settings surface is mounted at `/settings` for both server and device books; the transitional `/local/settings` route was retired together with the `/local` route family in the unified bookshelf slice. Device library preferences use the vault operations. Reading/device settings preserve their documented ownership; optional account services retain their actual authentication. Shared-library/instance management remains remote administration, not a fabricated local library. Reader service configuration links preserve the active source route.

Local text replacements are vault-owned utility configuration with optional actual book and content basis. The existing rule forms/panels use source-scoped operations; points retain their content revision and become unavailable after replacement. Rule edits use version checks. No local ID reaches Server replacement endpoints, and account-global remote rules remain under their existing owner. The end-of-book summary is generic; only remote review/social controls depend on a remote publication.


Revision-4 correction: local trash follows the existing product soft-delete/restore/permanent-cleanup workflow. A vault-owned deleted timestamp and deferred personal-data deletion flag do not destroy publication bytes until purge. The existing Trash settings and catalog surfaces dispatch to vault operations, including expiry/capacity cleanup. Existing removed-file rows remain removed; no deleted bytes are invented. Publication revision mapping reuses portable Server diff/CFI/coverage algorithms. Prepare mapping against immutable old/new bytes outside IndexedDB transactions, then recheck the current content and apply mappings to the latest source-owned state, notes, coverage and point rules inside the promotion transaction. Reliable mapped locators receive the new content basis; unmappable locators/history retain their actual old basis. This is same-book revision maintenance, not cross-library migration.

Publication lifecycle changes emit a source-qualified Web invalidation event distinct from ordinary record commits. Local Reader sessions refresh their file provider only when their own publication changes or is trashed/restored/removed; progress writes must not reopen the engine. Cross-tab delivery uses the existing vault broadcast channel.

Corrective closure: local permanent cleanup distinguishes an unlisted record-only book (`catalogRemoved`) from reversible trash (`deletedAt`). Batch restore/permanent-delete and source-owned undo use the same lifecycle as single-book actions. Server undo receipts are never synthesized for local operations. Shared revision relocation updates reliable progress/notes/points and projects actual coverage; old locators/history and unmatched bases remain retained. All local catalog queries and commands execute independently of network reachability. Browser acceptance remains delegated.


### Background AI chat jobs

`POST /api/v1/ai/jobs` accepts a validated book-chat or attached-context local-chat request and persists an account-owned job before returning. A detached server worker drains the existing provider/tool stream using a job-owned cancellation signal; disconnecting an observer, navigating, logging out, or closing the page does not cancel accepted work. `GET /api/v1/ai/jobs` and `/jobs/:id` expose bounded progress/results only to the owning account, with current book-read authorization also enforced for server-book jobs. Explicit `/jobs/:id/cancel` stops generation. The existing per-account generation concurrency limit remains; browsing and creating empty conversations remain independent of generation. Job input snapshots are held only for execution, not as a server-side local book corpus. Completed local results are temporary transfer records until acknowledged after an idempotent update of the original local assistant message. The local conversation and book remain device-authoritative. Other devices cannot apply a job to a different local namespace. Acknowledgment hides a transferred result from recovery lists while keeping it readable by existing observers until the seven-day retention expires; active jobs are marked interrupted at server restart and never automatically resubmitted.

`ai_chat_jobs` is private account-owned task/transfer state (`user_id` FK, owner-filtered queries), not shared book content. Its opaque local scope/thread identifiers are not server book identities and carry no book read authority. It stores progress/result snapshots and metadata, not request history or attached input text beyond the existing context receipt/result. Server-book jobs continue to use `ai_generation_runs`, messages, citations, and tool authorization. Local jobs remain tool-free. The reader may stop observing any job, then recover it by scope and thread; only explicit Stop cancels it. Local draft turns are persisted before submission, and returned results update an existing assistant message by ID without recreating deleted conversations. Pending network submissions remain scoped to the initiating account/book/thread.

OpenAI-compatible final-answer requests explicitly set `tool_choice: "none"` when the tool budget closes. If the provider still returns tool calls, the run terminates with `AI_TOOL_LIMIT_EXCEEDED`, preserving the cause in persisted runs and background jobs; the UI explains the tool-loop limit instead of presenting an internal protocol message. No extra calls execute after closure.


AI source citations use request-local passages instead of a chapter-prefix anchor. Direct chapter attachments and chapter tools split the supplied text at paragraph/sentence boundaries into bounded exact quotes, retaining their own offsets, revision/text basis and chapter identity. Prompt passages carry source IDs bound to the citation manifest; the model selects existing numbers and never invents locations. Tool JSON carries passage text once, without duplicating a full chapter alongside its pieces. Metadata-only tools such as TOC explicitly prohibit citations. Unsupported citation-shaped markers are removed outside code/links; ordinary numeric arrays are preserved. Only numbered sources actually supplied in the current request are usable. Original attachment chips stay grouped by attachment rather than expanding into one chip per passage. No vector model, persistent index, new storage, or automatic edits to existing conversations are involved.

The `search_book` tool accepts optional inclusive, zero-based `minChapterIndex` and `maxChapterIndex` from the visible TOC. Setting both to the same index searches one chapter; omitted endpoints use the allowed reading range. Tool inputs must be finite nonnegative integers with an ordered range. The server intersects the requested interval with its authoritative reading boundary and rejects a disjoint interval before reading content. Explicitly scoped results report the effective range; this capability does not change search ranking, result count, or reading permissions.


### Native publication reader boundary

The iOS app supports standalone device reading and account-authenticated instance connections. Instance guest browsing is a Web feature.

The device library, its statistics, and imports from user-selected files work without an instance or account. Local statistics count dated reading per day and keep undated imported totals out of dates, streaks, and hourly charts. On-device Legado ZIP imports create private, detached archive entries with source-scoped identities. A confirmed import atomically updates its selected records, preserves unknown positions and dates, and keeps source totals separate from timed sessions. Device metadata lookup can explicitly query supported HTTPS providers and apply reviewed fields to a device book. Instance metadata sources, account imports, and shared features remain separate service paths.

The unified iOS archive and statistics retain device data when an instance is connected. The iOS host applies the Web merge rules to the two projections. Time adds per date, hour, category and tag, while distinct counts without source dates use the larger count. The device projection remains available when the instance is unreachable.

Online iOS reading uses the same revision-bound manifest and entry endpoints as Web and the e-ink reader. The native host authenticates requests and forwards only entries named by the manifest for the open book. Foliate reads startup documents from the manifest and loads chapters and resources on demand. Online entry caches are bounded and scoped to the instance, account, book and revision. After the first rendered position, the active reader may prefetch one small next section and its first small image on any connection type. Foreground navigation has a short deadline for joining a pending prefetch. Closing the reader cancels outstanding resource requests. EPUB layout stays with Foliate, including fixed layout.

Explicit downloads and existing matching offline copies use the revision-bound full file. A supported manifest stays usable when a non-media entry exceeds the extraction cap. If Foliate requests that entry, iOS reads it from the revision-bound archive using byte ranges, with a full-file fallback if the server ignores Range. Older servers without a supported manifest retain the full-file fallback. Local media and online entries within the extraction cap play inline using WebKit media controls. Video bytes load when the reader activates the poster, and WebKit offers fullscreen from its playback controls. Online audio and video above the entry cap offer an explicit fullscreen action in the native player, which reads the authenticated media endpoint. Authentication, permission, revision, and transport errors keep their own handling. Generated server TXT is already an EPUB. Every server publication retains its instance, account, book-version and content-revision identity. Device imports are promoted from staging as one directory after the EPUB opens; local TXT retains its original bytes, normalized text, conversion facts and derived EPUB.

Browser and native WebView hosts share the TXT converter, publication markup policy, reflowable EPUB style normalization and ZIP entry checks in the Web package's reader-core. The host supplies the viewport geometry and reading preferences. Fixed-layout EPUB preserves publication geometry. The existing Web worker and local provider keep their scheduling and lifecycle. The native browser bundle exposes the same browser-compatible functions independently of React and IndexedDB.

In the iOS single-page reader, Foliate prepares one small linear section on either side of the visible section after it is positioned, prioritizing the nearer page boundary. Prepared views use the current layout and join the page strip only after rendering. Buffer insertion and eviction preserve the visible position. Page turns use a ready neighbor immediately or load the requested neighbor directly when it is still pending. Scroll and fixed-layout readers keep their own navigation strategies.

For reflowable EPUB, Web and iOS page marginals use the same chapter range and word counts. A chapter begins at its resolved table-of-contents target and runs to the next distinct target in spine reading order, including any intervening linear content. Without usable chapter targets, the current section supplies the range. The reader counts original publication body text on demand from the open revision, so chapter displays also work for already imported and offline books. Stored book totals and server chapter metadata keep their existing meaning. Remaining time uses unread words within the same chapter range. Web uses its toolbar as the fallback when no enabled page header or footer position shows the estimate, and uses measured reading speed when available. Both hosts use 800 words per minute in the absence of a measured rate. An unavailable chapter range stays blank.

Online iOS full-book search uses the revision-bound server search stream, including when a matching download supplies the book's bytes. The reader resolves a selected result against the chapter text using shared text offsets. Local and offline search use the publication on the device.


### iOS settings ownership

Account-backed iOS screens distinguish an unresolved read, a successful empty result, and a failed refresh. Lightweight AI settings and notification snapshots live in the active connection's memory. Screens can render a previous successful result while revalidating it. Requests for the same resource share in-flight work, and a successful write invalidates the affected reads. Session changes and access-denied responses discard affected snapshots. Cached AI configuration never changes the destination of an existing conversation or a settings write.

The iOS book-detail screen can warm the current revision's reading progress in the active connection. Reader entry still checks the current publication and compares the progress response with local changes before applying it.

Device preferences persist through sign-in, sign-out, and account switches. Examples include the default import destination, current reading layout, and automatic timer switch. The timer switch governs capture on the device. Captured time follows book identity.

Preferences that support both standalone and connected use share one control per task. Title cleanup and trash retention use device values when signed out and the current account's values when signed in. Signing out restores the previous standalone value. An edit writes only to the active scope. Reads during a temporary disconnect can use the current account's cache, scoped by instance and account. A failed write preserves the previous value and provides feedback.

### Native daily reading

The iOS per-book archive always loads the complete private archive, regardless of the period selected in the aggregate view that opened it. The aggregate statistics view owns calendar periods and configurable summary cards. Chart points report values per date bucket. The single-book progress chart uses the recorded daily progress delta, as Web does. Neither chart changes the reader restore position or implies a reading-round selector. The native statistics client opts into per-date word contributions and distinct completion book identities with `includeMetrics=1` on the existing daily endpoint. It uses those identities to deduplicate books in larger calendar buckets. The per-book ranking read can opt into the most recent dated reading activity in the requested period with the same flag. Existing clients can continue reading the duration-only projections.

Native device EPUB word totals are calculated offline from original linear spine body text with the shared counter. Resource hrefs are counted once. The result is cached beside the exact publication edition. Archived reading volume combines this count with recorded coverage only on the matching revision. Import starts a background count, and opening an existing archive or the reader can reuse or populate the same cache. The Web device vault uses the same spine counter. It stores counts by content identity, fills a missing count from an available publication when needed, and preserves recorded session counts when projecting historical volume.

Native archive, catalog, transfer, and reading-resource commands use the same account endpoints as Web. Device archive mutations use the local reading record, and older archives without explicit rounds belong to the first round. Native transfer retries keep one request identifier per publication and destination account until the confirmed write is complete. A native catalog snapshot belongs to one account and one library. The client commits its entries and cursor together after receiving all pages. Device resource imports remain device-owned. The iOS chapter editor requires a successful preview for the current rule before applying it. Device TXT regeneration retains the original file and assigns a new content revision when the chapter layout changes.

On iOS, publication access and service execution are independent. The reader acquires text with the open publication's revision and access scope. Apple translation and speech run on the device. Instance translation, speech and AI use the authenticated service adapters, while device AI connections send requests directly and store their credentials in Keychain. A new AI conversation can select either source, and its history stays bound to its original account or device connection and provider destination. Native AI requests carry only explicitly attached reader context and disable book retrieval tools.

The first iOS daily-reading flow stores display preferences by book and device. Built-in palette values and progress restoration are shared with Web. Foliate owns section navigation, range-to-CFI conversion and search. SwiftUI presents settings, notes and timing records. A mark can navigate or paint only when its CFI is available and applicable to the open revision.

Native full-book search uses the same revision-scoped stream and result limit as Web for instance books, and uses the Web search matcher and excerpt builder over Foliate documents for device books and downloaded copies. The native reader reports progress, partial results and truncation, and invalidates the search when the term or rendered publication changes. The search result navigator uses the reader's bottom control area while expanded. Collapsing it restores the regular controls and hides highlights. The query, results, selection and list position belong to the open reader session and survive switching between the contents and search tabs. Resuming restores the navigator and highlights without navigating or rescanning. The table of contents identifies the current entry by its publication link and keeps its browse position and collapsed branches for the open reading session.

Web and iOS use the same content-CFI matching and bookmark excerpt and title rules. On iOS the reader bridge derives bookmark state from the rendered location and the current revision's records. SwiftUI presents a selected bookmark toolbar control and native editing sheets. It sends mutations through the device repository or the existing instance outbox and offers the system undo action for removal. Both paths preserve the independent bookmark excerpt and chapter link through edits and transfers. Historical iOS records with a usable EPUB CFI retain their title and navigation. Records without an excerpt keep the title-only display.

iOS reuses the authenticated content-file, annotation undo, review, discussion, notification and account endpoints. Device books keep private reviews and idea images in device storage scoped to the book. Instance idea image edits use the account's existing reading queue and bind uploaded image IDs to the original annotation operation before submitting it. Undo cancels an unsent deletion or uses the original server receipt for a bookmark or highlight. Instance idea deletion cascades through its attachments and interactions on submission. A confirmed password change invalidates the native account session while preserving its on-device reading queue.

iOS quote and idea cards use SwiftUI for both the preview and PNG export. The iOS share sheet distributes the image. Web renders the equivalent templates in the browser.

Device reading records are written atomically under device book identity. Server changes use the original account and the existing progress, annotation, book-state and reading ledger routes. Native navigation queues progress automatically. Manual timed sessions send a stable request ID and the local start date and time zone. Local foreground elapsed time is measured independently of the wall clock.

Native automatic timing captures foreground reading as a session of effective time fragments. The host checkpoints an account- or device-book-scoped draft and recovers only measured time. A return to the same content revision within the five-minute grace can resume the draft. The first rendered position starts capture, subsequent interactive navigation renews the two-minute idle window, and explicit jumps break coverage. Manual timing takes precedence and foreground windows share one local timer owner. Device statistics derive calendar buckets from timed fragments in their recorded zone. Reading sync protocol version 2 supports `POST /api/v1/reading-records?receipt=session`, which returns the accepted session or skip receipt. Queued native automatic sessions require this response. Delayed automatic captures resolve their round from the recorded start when it predates the current round.

iOS uses device defaults, a device-selected named preset, and device per-book overrides. The account provides named presets, personal and instance theme libraries, and authorized fonts through existing authenticated endpoints. Web and iOS share theme composition and CSS validation. Native hosts pass authorized resource bytes into the isolated reader. A device book can use an account theme while its content and records stay on the device.


### Catalog home projection

The authenticated catalog-home read returns one account-scoped snapshot for the default private shelf. It includes the session and instance facts, first page, private taxonomy, recently read books and the reading settings needed at startup. Clients can merge device books locally. Filtered lists and management continue to use the normal catalog commands. Notifications, statistics and the native catalog journal refresh independently. A snapshot can paint the shelf but cannot authorize reading a shared publication.

### Native offline reading and write receipts

Native server-book storage is scoped to the instance, account, book version and content revision. Normal reading persists the publication manifest and bounded-size entries already acquired by the reader. One Storage Management row represents the local content of each book. An explicit full download replaces the partial cache after the revision-bound EPUB has been validated and published. A failed download leaves the earlier cache usable. Clearing a book's cached content preserves its reading records and pending writes. Automatic eviction responds to low device space and applies only to partial caches. Full downloads stay until removed or replaced.

The authenticated `GET /api/v1/books/:id/reader/open` entry point resolves read access and the active revision once and returns the book, account progress, and the publication delivery mode in one response. A client can identify a local revision and omit the manifest when it matches, or request metadata and progress only while revalidating an already open reader. Otherwise the response carries the manifest and may include a small initial spine entry when the position is known. The native client falls back to its existing read endpoints when connected to a server without this route.

An account-owned source with a usable cache can resume from local content and local progress while the native host revalidates access, revision and progress. A shared source requires online authorization before entry from its automatic cache. An explicit full download remains available on a transport failure. Authentication and permission denials invalidate access to matching cached content. A late server position updates the baseline for the next resume without interrupting the open page. An updated revision is used on a subsequent open, with a full download replaced only by an explicit successful download.

Authenticated Web startup shares the opening request across click prefetch, book settings, progress and Foliate. The Web projection includes the book detail, font catalog and effective replacements. A previously authorized personal book can resume from a same-site, same-account snapshot only when the manifest, saved position and target source chapter match the revision and local layout inputs are available. Readability, revision and progress are checked in the background. A transport failure leaves local reading available. An access denial invalidates the snapshot and closes the displayed content. A new revision or a later position is used on the next open, with existing revision-aware navigation and progress write conflict handling retained. Shared content from automatic caches requires an online grant for the current account and book before entry. The client can reuse a fresh grant in the same session for the same revision. Catalog cards cannot grant access. Explicit full-book downloads follow the existing offline rules.

A direct Web reader reload can mount before the instance and session probes finish when the stored account, layout inputs and personal opening snapshot agree. A confirmed session change or access denial ends this provisional entry. A compatible pending progress write can supply the initial position if its same-revision target chapter is available. The write's server baseline remains unchanged. The snapshot initializes the reader once, and subsequent detail reads use the normal query path.

E Ink uses the opening endpoint with `view=eink`, which adds effective replacements to the basic book and progress projection. It can reuse the current revision's manifest and unprocessed chapter markup after authorization. E Ink image variants use a separate cache namespace. Persistent caches are origin- and account-scoped and fall back to bounded in-memory caches when storage is unavailable. The legacy reader endpoints are used when the opening route is missing. Authorization failures are terminal for the current open. Statistics and connected utility lookups can warm after the ordinary Web reader displays its first page.

Native import prepares and validates device publications with the shared browser reader code. A separate import command publishes the validated device files. Server upload uses the original file and the existing multipart books endpoint, including duplicate and corresponding-book results. Native reading views consume reading records through the device repository or remote outbox.

Native device organization uses the shared catalog membership, shelf and value-state contracts. The device repository stores organization and book membership together independently of publication files, so books imported before organization support have empty membership. Web and iOS use the same category keys, matching, visibility and taxonomy projection. A connected instance owns its server catalog. Native directory filtering must distinguish device shelf IDs from account shelf IDs.

The native Library Directory uses device settings for shelves, categories, tags and sorting. On-device publication import preserves embedded metadata and applies the common file-name fallback. The device trash retains the book identity, files, catalog membership and reading facts until permanent removal. Remote trash follows the existing private-library API and its account policy. Recently read and storage views are projections of owned facts and never rewrite book ownership.

The iOS personal-library name applies across book source filters. Standalone use stores the name in device preferences. A signed-in session reads and renames the account's private library through the existing library API. Each scope uses the localized default when it has no custom name.

The native directory uses the existing shelf and classification write APIs for account content, and commits device classification membership and preferences in one catalog snapshot. Category and tag management follows the active book source. A combined personal directory reports failures by source. Manual order belongs to each catalog, keeps pinned items first, and preserves category sibling boundaries. Classification values appear in the directory after a book uses them. Clearing a value removes the assignment and retains its preferences.

Native shared-library cards represent one work and lead with its readable default version. The detail uses the account-authorized work response for version selection and per-version permissions. Changing the selected version changes reading, download, and collection targets. Shared metadata edits use the catalog's atomic work-save request. Classification, pinning, and the default version are work properties. Version metadata and covers belong to the selected version. Shared deletes use the work or version endpoint and honor the library trash policy.

The iOS settings design keeps device preferences, including the default import destination and the native directory layout, across account changes. Title cleanup and trash retention use editable device values in standalone use and active account values while signed in. An offline cache belongs to its original instance and account. Signing in or changing accounts does not merge settings or upload device service credentials. Device trash captures the applicable retention deadline when a book is deleted.

The native personal catalog dispatches selected device and account books to their owning stores. Batch visibility, reading status, and trash actions report per-book failures so a selection can be retried. Recently Deleted shows the recorded device deadline or the current account retention policy and lists the newest deletions first. An account byte limit applies only to its own trash.

Native file imports such as fonts and theme packages default to the device. New reusable rules and named presets use the signed-in account when available and the device during standalone use. Existing device resources retain their source. A reader may apply a rule from an authorized source to a book under that book's own identity.

An explicit iOS resource upload changes the authority of the original resource after the server confirms it. The device keeps stable references and may retain an offline copy. Rule creation accepts an optional device rule identifier so a retry for the same account and rule returns the original server row with its existing state. Transfers preserve the rule's enabled state and are limited to personal global definitions. Web file imports keep their existing behavior.

iOS presents device and account definitions together within each rule type. Each edit follows the rule's original authority. A custom order across both sources applies to the native device's rule selection and local execution. Server rules retain their account order for server-side execution.

Web and iOS share the public built-in font catalog and its stable font IDs. Web selection uses the online face unless an explicit full-font download is stored in the browser's device font database. A downloaded copy keeps the built-in ID in presets, book settings, and theme CSS. Removing the copy returns Web to online loading. The font management list marks full downloads separately from online preview status. iOS downloads the full file when a built-in font is selected and stores it on the device independently of instance and account. iOS offers one System Font option in the reader and excerpt cards. Legacy Latin system choices and retired Literata references resolve to the system face on iOS without rewriting shared preset values. Public full-font downloads use the catalog's pinned file URL directly and are independent of member resource-upload permissions. A missing download falls back to readable system fonts.

Native uploaded font files are immutable by font ID. iOS downloads an authorized, enabled font on first use and retains the bytes in an account-scoped, non-backed-up store for reuse. The account font catalog controls access. Account font preferences control selection. Disabling a font hides it from the selector and preserves its downloaded file for re-enablement. A successful catalog refresh or explicit removal drops access to unavailable fonts. Offline reading uses the last authorized, enabled selection and previously downloaded bytes.

Offline replay uses API error codes for revision and progress conflicts. Authentication, throttling and transient transport failures leave operations retryable. Terminal failures retain the original operation in its account scope and exclude it from the optimistic reading view. A deleted annotation is already in the desired state if the server reports `ANNOTATION_NOT_FOUND`. Browser and native hosts own their storage and scheduling.

Progress mutations may include the last observed progress timestamp (null for a known empty position) and a stable request ID. The server checks the timestamp and the revision in the write transaction. Legacy clients can omit this precondition. Native replay requires the server capability reported by the health response. An ordinary idea can include a stable create request ID. A per-account receipt in the same SQLite transaction binds the request to a book and payload and survives deletion of the idea. Two different request IDs may create separate ideas at the same range. Native outbox workers replay only for the bound account and retain rejected operations without rebasing CFI across revisions.

When a position conflicts, clients keep the server-confirmed position for the next resume and leave the open page where the reader is. An automatic retry must not write the rejected location against a newer version. A subsequent navigation can save from the refreshed baseline. Acknowledgments for earlier writes from the same client may advance the baseline of its queued positions. This ordering uses server versions and does not compare device clocks. Account guard fields in idea requests are validated separately from the business payload bound to the receipt.

The Web outbox retains the submitted progress request for an exact retry after a lost receipt and stores the latest subsequent position separately. A successful write can advance the queued position's baseline when it shares the submitted request's original baseline and revision and has yet to be sent.

Native startup restores disk state before refreshing the server catalog. A device publication can open with device defaults and cached account preferences while account resources refresh. Device trash commands finish against device storage. Catalog responses may update the UI only while their account, library and query are still current.

### Global request scheduling, view projections, write receipts, and dual-source repositories

Archive book notes page in server time order. Chapter order and appearance filters read the complete selection until the server can apply those orders and filters before paging. Loaded pages remain in the query cache, and note mutations refresh the affected book's page boundaries. A shared-library work projection includes version details only for a readable version of that work.

To eliminate request waterfalls, background bandwidth contention, and broad cache invalidation storms across Web, E Ink, and iOS, all network and storage-backed data flows converge on four shared architectural layers:

1. **Unified Client Request Scheduling**
   - Every client host enforces three priority tiers: `foreground` (auth/session guards, active opening, foreground reader chapters and visible images), `interactive` (search, filter, pagination, detail inspection, user-triggered actions), and `background` (prefetching, polling, offline outbox replay, utility discovery).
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
