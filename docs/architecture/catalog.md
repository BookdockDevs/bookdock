# Catalog and discovery

Resolve the library scope before applying filters. A search expression can narrow results but cannot grant access. See [publishing and visibility](library.md).

[Architecture](../architecture.md) · [Developer guide](../README.md)

## Library selection and pinning

Recently Read requests `readStatus=reading&hasLastReadAt=1` from the private catalog. Both device and server catalogs require a recorded last-read time before counting or paging these results. Import time is a sorting fallback only for the general bookshelf.

Web library cards, list rows, and Recently Read hide reading progress below 0.5%. The threshold applies only to the displayed percentage. The stored position and progress retain their original values.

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

## Book classification and shelves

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

## Sidebar and taxonomy directories

Taxonomy directories and sidebar entries share their context menu, count-to-menu capsule and touch/keyboard entry points. Directory management is available per item without a management mode. Grid drag sorting uses the same preferences and permissions, retains the complete identifier set when searching and only reorders categories within one parent. Selection mode follows the book-home control, changes entry clicks into selection and disables dragging; batch actions remain deferred.
Taxonomy item menus expose one Edit action. Category editing combines name and parent changes in the existing atomic write; private shelves and tags edit their names. Dialog titles describe editing rather than renaming, and parent selection retains the two-level restrictions. There is no separate Move action.
Sidebar category rows have no dedicated expansion-arrow column or empty placeholder. Entering a root category expands its children; clicking the current root again toggles expansion without navigating or closing the mobile drawer. Expansion is handled only by row clicks, including for read-only readers; context menus contain item management actions only. Child rows use indentation alone; trailing hidden/count/menu positions remain unchanged. External category navigation expands the selected root or its parent, while taxonomy refreshes preserve manual collapse.
Direct category, shelf and tag navigation selects a browsing view. These view identifiers are not removable filter chips and do not trigger Clear Filters. The home header does not repeat a library/category breadcrumb. Clearing additional search, format, reading-status, author or series conditions retains the current view and its category scope. Further presentation of two-level category context is deferred until UI polishing settles it.
Category scope is controlled by an Include subcategories switch inside the existing filter panel, only for a selected shared root category with visible children. It defaults to on (subtree); off selects direct scope. It has no standalone home control, filter chip or active-filter indicator and is retained by filter reset.
Taxonomy directories display category roots as responsive groups, two across on wide screens and one on narrow screens. Each group has one outer border, a clickable root heading and compact child entries, shown expanded by default. Roots without children have no empty child area. Flat shelves and tags use the same compact entry styling in a responsive grid; context menus, selection and sibling-only sorting retain their existing behavior.
Directory selection supports explicit pin/unpin, hide/show and confirmed deletion through existing per-item authorized endpoints. Roots and children are selected independently. Select All adds name-matching entries only, excluding ancestors retained solely as search context. The floating toolbar follows book-home selection styling, locks selection while executing, clears successful ids and retains failures for retry. Mixed states expose both target actions. Deletion preserves books and existing category promotion semantics.

Private shelves and all tags remain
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

## Library search expressions v1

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

Name suggestions keep focus in the input: Up/Down cycles the active option,
Enter accepts an active option (otherwise submits), Tab accepts the active or
first option, and Escape dismisses the list. Accepting resumes live search;
navigating options pauses it. IME keys retain their composition behavior.
Fixed lowercase fields are `tag`, `shelf`
(private only), `category`, `author`, `format`, and `status`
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

Plain-text search (`search`/`q` and text leaves inside `expression`) accepts an
explicit `searchScope=basic|full` parameter (default `basic`). Across private
server libraries, shared catalogs, Web local libraries, and native device
libraries (including pre-debounce local filtering):
- `basic` matches effective `title`, `authors`, and `series`.
- `full` adds book metadata (`description`, `descriptionOverride`, `publisher`,
  `isbn`, `subjects`) and classification (`category` path segments and `tags`).
- Container and technical fields (`shelf` name, `format`, `identifier`, `source`)
  are excluded from plain-text search in both scopes; shelves and formats are
  filtered explicitly via controls or structured expressions.

Both Web and native iOS persist the chosen `searchScope` locally (Web in
browser `localStorage`, still honoring an explicit `searchScope=full` URL
override when present; iOS in `UserDefaults`). Web exposes a scope selector
alongside library search without pushing history entries; native iOS uses the
system search scope bar (`basic` / `full`) and applies the same field set to
local/device filtering and server queries so pre-debounce and server results
stay aligned.

## Metadata presentation

Private-book detail chips display reading status, optional source, category and tags. Category/tag clicks navigate their independent metadata dimensions; only personal cards may edit them. Details do not display or edit shelves. The existing membership PUT accepts independent shelf/category fields and recommendation drafts; omitted fields and tags remain untouched. Saves invalidate private lists, details, reader, membership, taxonomy counts and batch selection. Shared work details keep category and tags; guests and uncollected versions remain read-only. Category names use the current library taxonomy, with null shown as Uncategorized and failed lookups kept unresolved.

Book detail action rows expose personal reading data directly and use the selected content version for the archive link. The review shortcut opens the caller's existing review, or the composer when none exists; previews, lists and detail lookup use the same visible union of shared reviews and the caller's own review, without duplicating an own shared review. Private publishing/forking and shared version uploads remain in the existing overflow menu with their original permission checks.

Displayed metadata in private details supports right-click editing through a small field dialog: title, authors, description, publisher, publication date, language, ISBN, subjects, and series with its index. Existing filter/copy/expand actions remain on left click. Only title and authors are card-local and editable on collected shared versions; revision metadata remains immutable there. File identifiers, format, size, timestamps and word count remain read-only. Optional fields may be cleared; title remains required. A metadata write preserves all unrelated bookmeta keys: the PATCH replaces the whole bookmeta object, so the client merges the editable fields over the stored bookmeta and leaves identifier/rights/contributors and other unowned keys untouched. The dialog validates with the shared bookUpdateSchema and uses the existing mutation/cache/notification path, retaining its draft on failure.

Metadata restore is draft-only: single-field and reset-all actions fetch a read-only source value and replace the open draft, never writing on fetch. Saving submits the draft through the existing PATCH path; cancelling discards it. Private A/C restore the current file: the latest revision blob is re-parsed for EPUB built-in metadata, with missing title/author falling back to the existing filename inference only when title normalization is enabled, and the preview marks file vs filename provenance separately. TXT has no embedded metadata: the generated EPUB OPF (filename inference, current edit values, or Unknown/zh-CN generator defaults) is never treated as source; only filename inference supplies title/authors and every other field reports missing. A collected B restores the exact bound shared version's current effective title/authors (sourceLibraryId + sourceLibraryBookVersionId, verified against the card's bookVersionId), never a collect-time snapshot, the work default of another version, or another library; other fields stay non-editable. Shared version editing restores that version's current file the same way, writing the result as that version's own values without touching other versions, categories/tags, covers, or revision history. Shared works have no editable work-level metadata: the work row's title, authors, description and cover are a projection of the default version, refreshed whenever the lead version's metadata or cover changes, when the default version changes, and when a version is deleted or moved. Publication metadata follows the same rule — a shared version's publisher and the rest resolve from the parsed file plus that version's own override, never from the work row, whose `meta` is dropped at startup; a work meta patch writes the default version instead. Neither the full shared editor nor the right-click single-field dialog therefore offers a re-inherit action; clearing a version override reveals the parsed file, and scalar overrides that are null still fall back onto the projected work row. Source reads reuse the existing permission boundaries (private ownership, shared version readability including trash/hidden/unlisted/membership, metadata-manager gate for catalog versions) and leak no source content on denial; failures keep the draft and offer retry instead of clearing fields, and late async responses never overwrite newer user edits.

## Metadata lookup and editing

Online metadata lookup is an explicitly initiated, single-provider read; applying a result only updates the open edit draft and existing book and version write permissions remain authoritative. Douban search returns candidates from its public search page; selecting one retrieves that book's public detail page. If details fail, the search result stays selected and a notification reports the failure; deselecting and selecting it again retries. Access restrictions and unrecognized pages are reported as failures rather than empty results. Empty provider fields never clear a draft. Built-in providers use fixed endpoints and bounded responses and timeouts; personal sources use the sandbox and network policy described below. Google Books credentials belong to the authenticated user and are encrypted at rest. Search sends the entered keyword to the selected external provider. Cover import uses the existing cover validation and draft/save path, with provider-specific restrictions for built-in sources and a public HTTPS policy for personal sources.

The Web metadata configuration read and update responses send `Cache-Control: no-store`. For Google Books and WeRead, they return a configured flag and a masked display value when a key is set. Web shows the mask as a placeholder and initializes the key field empty. A connection test without a new key uses the account's stored key on the server. Saving a credential requires a new key, and the explicit clear action removes it by sending `null`. The [native execution grant](#native-metadata-sources) is a separate, owner-scoped endpoint.

Personal metadata sources: each authenticated user manages their own installed sources, independently of other users and instance administrators. Sources are installed from a GitHub repository (recording the selected reference and resolved commit) or a ZIP containing a manifest and a self-contained JavaScript entry. A source provides search and may provide detail lookup. It returns candidates for the existing metadata lookup workflow under a `personal:<sourceId>` provider id and cannot directly modify books. Sources run in a QuickJS sandbox with a host-proxied bounded fetch (HTTPS-only public addresses, size and time caps).

An optional manifest `variables` array declares per-source inputs. Migration `0073_personal_source_variables` adds storage for these declarations and preserves existing installations. Overrides use the owner's settings under `personal-source-vars:<sourceId>`. `GET` and `PUT /api/v1/integrations/personal-sources/:sourceId/variables` resolve the installation by owner and report only whether each secret is set. Secrets are encrypted at rest and are available to the installed code at execution time. Replacing or removing an installation clears its overrides. Packages without declarations continue to use API version 1.

The six first-party providers are implemented in `packages/shared/src/metadata-sources`. Both kinds of source receive `context.fetch` and `context.variables`. Personal entries also retain the global `fetch` binding for existing packages. The server imports first-party modules directly and retains their HTTP handling, credential storage and cover policy. The native bundle exposes the first-party registry for JavaScriptCore with a host-provided fetch and WHATWG `URL` and `URLSearchParams` globals. See ADR-27 in the [decision index](decisions.md).

### Native metadata sources

Source configuration and the destination of book edits are independent. The native settings page presents standalone and account sources together. New sources follow the active account when authenticated and the device otherwise. Existing device sources continue to work after sign-in. An explicit transfer changes the source's authority only after the account confirms the installation and its configuration. When both libraries have a source with the same identifier, one is active and the choice is stored per account. The device copy becomes active again when the account copy is removed. Existing account settings remain usable on Web.

The owning store is authoritative for a source's configuration and secrets. Device source secrets use Keychain. Account secrets are managed on the instance. Native execution can request a private, non-cacheable owner-scoped grant containing the current entry and its resolved variables or the credential for a keyed built-in provider. The device keeps grants in Keychain with an expiry, in their original instance and account scope. Denied grants are discarded. Signing out or changing accounts clears the original scope. An available grant permits direct execution while the account remains active. Otherwise the client can select the existing instance gateway before starting a lookup. Search, detail and cover are bound to that execution choice, including retries. Account grants are execution data and never appear as an editable device configuration. The same WeRead Key services the Skill integration.

Native personal packages use the existing version 1 package and result contracts. An isolated, interruptible runtime executes the self-contained entry without access to the reader, files, account APIs or unrelated secrets. The host enforces public HTTPS, request and result limits and cancellation. The selected fields and cover continue through the existing edit draft and save operation for the book's own identity.

Plain-text descriptions from WeRead, Qidian and Bangumi retain source whitespace; whitespace-only values are omitted. Metadata lookup compares descriptions without trimming meaningful whitespace when replacing a draft. Source responses have a size limit, but descriptions are not silently truncated. HTML-based provider and EPUB parsing retain their existing source-specific behavior.

WeRead credentials belong to the authenticated user and are encrypted in a dedicated user settings record. Its connection can be reused by future user-authorized imports without sharing one user's key with another. Metadata lookup lets users choose the comprehensive search scope or the ebook search scope, with the last selection remembered in the browser. Each search sends one request, extracts book entries from its result groups and fetches the selected book's details. Comprehensive results may contain fewer candidates per category than the ebook scope. On detail failure, the search result stays selected and can be retried by reselecting it. Nonempty detail fields supplement search fields, and applying them updates the editable draft. The integration does not read personal bookshelf, notes or progress for metadata lookup.

Catalog editing retains full imported descriptions in the draft. Before starting any save requests, it rejects changed descriptions exceeding the catalog's 4000-character limit and identifies the affected version so the user can edit it; it never silently truncates imported text.

Metadata field actions use compact icons inside input controls. Restore and inheritance actions appear only when the current effective draft differs from the respective target; inherited values participate in comparison, while explicit empty overrides remain empty. Inherited placeholders show the value without a follow-work suffix. Hover and keyboard focus preview the target; touch opens a preview with an explicit apply action. Inheritance remains distinct from copying a source value.

Restored catalog fields keep explicit emptiness: empty authors and descriptions are written as the version's own values, and a null publication-metadata key masks lower layers while disappearing from the effective metadata response. The shared editor starts from each version's resolved values, so there are no inheritance placeholders; restoring a missing title leaves an invalid draft until a title is supplied. Source restore controls are disabled while fetching or after a failed refresh, even if a previous source snapshot remains cached; safe translated error reasons and file-versus-filename provenance remain visible.

Right click pins the existing cover-editor overlay in private details. The cover image stays mounted while the toolbar visibility changes, preserving its loaded state. It stays visible after pointer departure until an outside click or Escape dismisses it; a palette menu consumes Escape first. Upload, removal and placeholder-palette selection save immediately through existing hooks, keep the confirmed artwork while pending, and refresh private lists/detail plus reader detail on success. Collected versions support private cover overrides and their removal (which reveals the inherited cover), but not revision-level palette writes. Read-only and uncollected views expose no cover editor. Shared-library managers may right-click displayed metadata or the cover to edit the currently selected version only. Version metadata shortcuts preserve raw unrelated meta keys; a shared version's values are the source of truth, since the work row only mirrors the default version. The full shared editor holds one form per version plus the work-level category and tags, and reuses the private detail's category/tag popovers, including category recommendations now available in shared catalogs. It edits and scrapes the selected version only, and tells readers that catalog cards follow the default version. Shared cover shortcuts upload a version cover or remove the version's own cover; the removal action is not offered for a version that only displays the projected work cover. Removing the default version's cover clears the projected work cover, and the projection is a one-way copy, so it never falls back to the previous lead's artwork or to the value it is about to overwrite. Works published before this rule are backfilled once at startup. No placeholder palette writes are offered. Cover display includes effective version artwork for TXT. These shared writes refresh catalog, personal book projections and reader/detail caches before reporting success; failures retain the confirmed value and draft. Contributors without manager rights and ordinary readers have no shortcut writes.

## Cover identity and delivery

The Web and iOS bookshelves offer full artwork, 2:3 crop, and 3:4 crop. Full artwork keeps its proportions and aligns to the bottom of the grid slot. Web uses a 2:3 slot and iOS uses a 3:4 slot. Web defaults to 2:3 crop and continues to sync `coverFit` and `coverRatio` for compatibility with stored preferences and older Web clients. Web renders existing full-fit preferences in a 2:3 slot regardless of their stored ratio.

- `coverPaletteId` — user-pinned placeholder-cover palette, validated against shared `COVER_PALETTE_IDS` (Morandi tones). In the versioned library model, an unset palette falls back to a deterministic hash of a stable cover-palette key, initially the immutable `bookVersion.id`; snapshot publishes carry that key forward so a new published `BookVersion` does not repaint the same coverless book. The key is not a library work/card id. Shared-library cards and collected private references therefore keep the same color. The pin is decorative and ignored while a real `coverKey` image exists. Legacy `books.meta` and current revision metadata are both exposed through `BookListItem.coverPaletteId` so grid cards do not need full metadata. Picking happens in the edit dialog's cover overlay (palette popover) and saves through `bookUpdateSchema` with the rest of the draft; there is no in-UI revert-to-auto.
- Book covers retain their original blob. `GET /books/:id/cover` and `GET /archive/books/:id/cover` serve cached WebP derivatives selected by `size`: `small` (240px wide), `medium` (480px, the legacy `.thumb.webp`, also used when the parameter is absent or `thumb`), and `large` (960px); `?size=original` serves the source image, and `?download=1` adds an attachment filename. Tier widths are fixed because cover responses are cached as immutable; changing a tier's width requires a new tier name instead of editing the cap. Missing derivatives are generated on demand for older books, while SVG covers remain in their original format. A derived file is deleted only when its original cover blob has no remaining book references.
