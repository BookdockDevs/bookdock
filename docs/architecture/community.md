# Activity and discussion

Public interactions are scoped to their source. A personal record does not confer access to a shared book or to another reader’s data.

[Architecture](../architecture.md) · [Developer guide](../README.md)

## Personal and library activity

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


## Reader profile v2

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

## Avatar presentation

Authentication responses for login, registration and setup include the current nullable `avatarKey`, matching the account profile. Interactive user avatars share a fixed-size circular presentation: an available image URL starts with a neutral placeholder, the image becomes visible after loading, and absent or failed images show the first Unicode character of the display name (or a person icon). Changing the URL resets the image state. Share-card export keeps its self-contained image rendering so image embedding can resolve assets during export.

## B-entry ideas and reader discussion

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

## Book reviews (书评) v1

Ratings are half-star steps from 0.5 to 5 (ten buckets, stored as integer
halves 1–10 so no float step is lost); unrated is NULL, never zero. A review
carries at most one optional rating plus one optional text body — at least one
of the two is required. Comments, replies and likes never produce a rating.
An optional plain-text title gives long reviews their own heading. Create and
update use the shared limits of 200 UTF-16 code units for the title and 100,000
for the body. The title shares the review's visibility and lifecycle and never
affects statistics.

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

## Review Markdown editing and managed content files

Markdown remains the authoritative review body, including which image
references survive an edit. The WYSIWYG editor imports and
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

## Persistent interaction notifications v3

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
