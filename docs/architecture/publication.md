# Publication delivery

Distinguish a readable first frame from complete content. Keep resources scoped to the authorized version and revision.

[Architecture](../architecture.md) · [Developer guide](../README.md)

## Reader startup readiness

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
For reflowable EPUB, the shared paginator gives initial deferred and lazy
images up to 200 ms to become ready before measuring the chapter and restoring
its anchor. An illustration before the target can change the layout of a
text-only page later in the chapter. Slow or broken images do not block
reading beyond that budget.

Web device books open with their stored metadata and reading settings. Missing
EPUB word counts are calculated after the first page is ready, then published
through the book detail query for the same publication revision.

## Reader content delivery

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

## EPUB media delivery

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

## Reader book-style boundary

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
