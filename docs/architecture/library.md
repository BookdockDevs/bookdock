# Library ownership and lifecycle

Read access, personal writes and changes to a shared publication are separate permissions. Check [library access](../../apps/server/src/modules/libraries/library-access.ts) at the point of use.

[Architecture](../architecture.md) · [Developer guide](../README.md)

## Shared-library publishing boundary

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

- **Shared-version TOC rules are frozen, never referenced**: A private book pins a `toc_rules` id because its reader is its only reader. A shared version's chapter map is content every member reads, so it must not depend on one account's rule row: resolving a stored rule id through the caller would re-split the book with the *maintainer's* rules whenever those differ from the publisher's, and would write the maintainer's id into shared metadata where the next append would resolve it through yet another account. So a shared version stores the rule's **patterns** in `meta.customTocPatterns` with `tocRuleId: 'custom'`, and only the rule's display name travels as `meta.tocRuleLabel`. A re-split with no explicit request re-derives nothing: it reads the stored patterns back, so the same version re-splits identically whoever runs it. The one place a caller's own rules are consulted is an explicit pick (`tocRuleId` in the request), which is that person's deliberate choice and freezes onto the version like any other.
- **Only a source that leads alone may push; a two-sided edit is refused, not resolved**: `ownsSource` (collect dedup), `cityMoved` (the publish dialog) and `diverged` (push) all read the same two blob keys — the library's current content and one reference revision — and never `count(revisions)` or `revisionNo`. A revision that reuses its blob appends history without changing content (a metadata reset does exactly this), and a count-based test both unblocks collecting a byte-identical copy of the book the caller already holds and reports a divergence nothing can ever clear, since pushing identical bytes is a no-op that never advances the reference. When the library *has* moved on, push answers `VALIDATION_ERROR` instead of writing. It used to overwrite: the pin follows the newest revision and no reader surface exposes an older one, so the library's content would be discarded with no way back, and picking the private side as the winner is a decision no one made. Publishing the intended content as a **new version** is the path that keeps both sides — so the publish dialog shows the state and offers no push button for such a target. An unknown reference blob counts as moved on, since nothing may be overwritten on a guess.
- **Copy must not promise what the code cannot deliver**: a push replaces what the library serves and older content is not reachable from any surface, so the confirm names the target, says the existing content will be replaced, and says nothing about history, restoring or rolling back — the append-only revision table is an implementation fact, not something a reader can act on. Terms come from the product, not the schema: a shared library is a 多人书库 and a new upload is a 版本, while an append or a re-chapter is a 内容更新 and never a 修订.
- **A content write moves every holder's pin, and every holder's CFI with it**: the three content writers (TXT append, TXT re-toc, push) advance all `kind: 'shared'` pins in the same transaction that appends the revision, so a reader who was mid-chapter finds the new content on the next open with nothing to click. That makes the old exemption wrong in both directions: a pin held back would serve replaced bytes, and sparing pinned holders' CFI would leave a position that no longer resolves against the file being served. So the shared-holder progress policy clears the CFI for every holder, and the reader's existing `fraction` fallback (`display()` returning false) puts them back in the right neighbourhood — percent and fraction are kept, which is what still describes the right book. The same reasoning sets the write order: progress is refreshed **after** the commit, never before, so a failed write cannot leave a reader positioned for content that was never published.
- **A trashed work is not writable by any role**: trash binds every relation in the read paths, and the four shared-library content writers (append, append-preview, re-toc, toc-preview) resolve their target through the same managed-link lookup as push, which refuses a trashed work with `LIBRARY_BOOK_NOT_FOUND`. Otherwise a deleted work keeps gaining revisions — and a bumped `library_books.updated_at` floats it to the top of the owner's trash list.

## Hidden (visibility) boundary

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
- `library_metadata_value_state.hidden` persists visibility for each category or tag: hiding a category hides its whole subtree (children inherit from any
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
  List/search, taxonomy, detail, recent reads, statistics, and archive overview/book-list
  caches must switch together, discarding stale hidden-inclusive results. A hidden private book
  and its direct single-book archive detail remain readable by its owner even after the display
  toggle is closed.
  Direct links never enable reveal. Session
  expiry collapses immediately even when saving is no longer possible. The Legado
  book source reads with `showHidden` set, because it deliberately lists hidden
  rows in the owner's own external reader.

## Shared-library trash boundary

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

Private trash is stored on `library_books.deleted_at` and controlled by per-user `settings.trash`: disabled trash makes deletion permanent and rejects trash/restore endpoints with `TRASH_DISABLED`; disabling it purges existing trash. Startup and lazy trash reads enforce age and capacity limits through reference-checked deletion. [Category and tag values](catalog.md#book-classification-and-shelves) belong to the work; deleting a category leaves works uncategorized, never deletes their content. Shelf APIs use the independent private `shelves` table and `library_books.shelf_id`; tag APIs project library-scoped tags.

A private work may carry `meta.pendingUserDataDeletion`, set when the owner moves it to the trash with personal-data cleanup selected. The flag is the stored decision, not an execution marker: while it is set, personal archive lists, note archives and reading statistics exclude the work's versions, and restoring the work clears the flag and restores visibility. Permanent deletion, emptying the trash and the automatic age/capacity purges honor it by deleting the acting user's own notes, reviews and reading archive for those versions. A trash move without the flag keeps the reading archive visible, so retained history survives content deletion by default.

## Application undo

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

## Collected versions and revision retention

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
