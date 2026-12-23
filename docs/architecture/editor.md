# Content editing and revision mapping

A workbench draft belongs to the device. Saving publishes a revision; undoing a draft change does not roll back a published revision. See [retention](library.md#collected-versions-and-revision-retention).

[Architecture](../architecture.md) · [Developer guide](../README.md)

## Workbench and draft history

TXT chapter normalization, boundary scanning, fallback splitting, automatic
rule selection and continuation prediction are pure shared functions in
`@bookdock/shared` (`txt-chapter-tools.ts`). Upload, legacy append/re-chapter,
and the editor preview use the same semantic functions; adapters supply the
current draft text and per-book rule set. Previewed editor units are the exact
units applied to the draft and saved, so saving does not rescan a different
source revision.

In the Web TXT chapter body, Enter inserts a blank-line paragraph separator.
Plain-text paste converts single line breaks between text lines to the same
separator before updating the draft and preserves existing blank lines.
Backspace and Delete remove a paragraph separator as one edit at the caret.
Keyboard undo and redo in the chapter body use the workbench draft history.
TXT publication uses the normalized draft's blank-line separators.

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

## Saving and previewing changes

The content editor creates immutable `content_revisions` and treats every editing tool as a mutation of one client draft until the user saves. Saving produces a new content blob and revision; it never bypasses revision authorization, `StorageDriver`, blob reference checks, or query-cache invalidation. TXT editing may rebuild chapter text. EPUB editing must preserve the existing package, XHTML/XML structure, images, links, navigation, and annotations while changing only the selected textual/TOC structures; TOC entries, spine documents, and spine reading order remain distinct models.

Remote TXT saves accept the final ordered list of editor units with omitted bodies for unchanged units. An omitted body resolves by unit ID against the exact `baseRevisionId`, including the synthetic units shown by the editor. An explicit empty body clears the text. The server validates the reconstructed draft against the full-content limits and runs the existing publication and reader-state remapping flow. The full-body request remains supported, and device books continue to save through their local source.

The remote EPUB workbench opens with a revision-pinned outline and reads original editable XHTML by archive href. The outline includes TOC entries, spine order, and the editable document list. Document reads share the same authorization and decoding as the editor package, and are limited to editable spine entries in the requested revision. The editor keeps original markup separate from edits and can load a missing original when displaying a recovered draft diff. The full-package editor read remains available to existing callers.

The remote TXT workbench opens with a revision-pinned list of editor units, including synthetic units and body statistics. It requests original bodies by editor unit ID, individually for editing and in a batch for operations over multiple units. Unloaded bodies are represented as references to the baseline revision in the draft and remain distinct from explicit empty text. The outline, body reads, and sparse saves use the same editor-unit projection. When a matching-revision browser offline book cache is available, both TXT and EPUB workbenches hydrate original chapter text, EPUB XHTML, and archive resources locally while keeping online edit-access verification, sparse saves, and remote TXT re-chaptering intact; otherwise, the EPUB workbench reuses stored reader manifests and a shared reader resource session across chapters.

An open Web TXT workbench retains its visible draft while edit access is being
rechecked for another revision in the same scope. Editing and saving stay
disabled until access and draft recovery are ready. A successful remote
content change invalidates both reader opening responses and the personal
fast-opening snapshot for the editing account and book.

Remote TXT rechapter previews run over the current ordered draft and return an outline with the resolved rule. Applying a preview adds a reproducible rechapter step to the draft with frozen patterns and exclusions. Later body reads and saves resolve unchanged derived units using the step and its revision-pinned inputs. Recovery drafts persist the steps beside the user edits, allowing replay after a server restart. Rechapter previews do not create a content revision. Device TXT previews continue to run locally.

Local recovery is separate from immutable revisions: browser-local records are scoped to the authenticated account, the actual private or shared content target, format, and base revision. After current read and edit authorization and source loading succeed, a valid same-revision record is restored automatically. The content-editor service owns the read-only edit-target check and shares the private mutability and shared contribution/link checks with saves; it returns the current revision for comparison. Saves independently recheck authorization and revision. A changed base revision must never be silently rebased or saved over the new content; recovery instead offers text extraction. A failed authorization or source load must retain the record. Local persistence is not a substitute for explicit save, and does not synchronize across devices. Cross-tab writes and deletion must be conditional on the record version observed by the editor, so an older tab cannot silently replace or remove a newer draft. In-app navigation offers continuing editing, preserving the latest draft and leaving, or explicitly discarding it and leaving; preserving waits for pending editor input and the IndexedDB transaction. Browser refresh or close uses the browser's native unload protection.

EPUB editing uses one portable ZIP/XML package algorithm in shared, with Server adapters retaining their existing spine selection and authorization. Local editing validates bounded archive entries before decompression, performs rebuilds in a cancellable worker, and promotes bytes through the vault publication CAS. Editor resource presentation accepts actual archive resource readers instead of manufacturing a Server manifest. Parsed archives and Blob URLs remain Web runtime leases, outside persistent/query data.

## EPUB documents and TXT import

The EPUB workbench provides Table of Contents and Files tabs over one draft and undo history. The TOC tab navigates hierarchical entries and their fragment targets, reorders sibling subtrees independently of spine order, and offers explicit title synchronization when the corresponding heading is known. The Files tab browses revision-bound archive entries by folder, using spine order to sort editable documents within a folder. When manifest data is unavailable, it lists the editable documents from the draft. The Web workbench preserves spine order in its save payload. File creation, deletion, splitting, merging, and resource editing are outside the workbench's scope.

Editable EPUB documents offer rendered body editing and direct XHTML editing in the Source or Split view. All modes update the same draft. The client validates changed documents as XML with a body before save, and Split keeps the last valid markup for the active file during invalid intermediate edits. XHTML line-ending differences alone do not mark a document dirty or produce a diff. Package patching, authorization, conflict checks, and revision mapping apply through the existing save path.

TXT and EPUB workbenches share the two-column layout, whole-row TOC dragging, modifier-key selection, and distinct current-entry and batch-selection states. TXT chapter-rule creation and editing reuse the settings form. Reusable rules save to the rule library subject to its ownership and sharing permissions. The workbench stages book-only patterns and updates the chapter draft when the preview is applied. The book-details rule picker requests a fresh preview when the selected reusable rule changes. Both workbenches offer draft discard from change review and from the separate leave confirmation.

The EPUB workbench resolves presentation resources through the existing revision-bound reader manifest and entry access, using the reader's EPUB resource loader. The script-disabled iframe uses temporary blob URLs for archive resources and allows supported embedded data URLs. Presentation-only styles and rewritten attributes are excluded from saved XHTML. Split updates the iframe body in place after a debounce and reapplies resources to the new nodes after cleaning up the previous snapshot. Temporary URLs are released on cleanup. The preview uses a reflowable layout.

Supported XHTML and images outside the editable spine open as read-only previews through the same reader access. The Files tab also offers read-only source previews for supported CSS and package metadata such as OPF and NCX. These previews stay outside the editable draft and package patch.

Importing a TXT file decodes in the browser first, with an authenticated, bounded server decode endpoint (`decodeTextBuffer`) available as fallback. It returns decoded text only and never writes a book revision or blob; the shared contract exposes the response shape.

## Appending TXT

TXT append is a two-step preview/commit flow. The preview parses the candidate text with the book's effective TOC rule, predicts a continuation point from the last 1–3 existing chapter nodes (including volume/chapter hierarchy), and returns every candidate boundary so the user can override the prediction. Commit accepts the selected normalized-text offset, discards only the candidate prefix before that boundary, then rebuilds the derived EPUB; the existing prefix remains byte-for-byte structurally stable so its CFI, bookmarks, and annotations stay valid. On success, the web mutation updates and invalidates both the library detail cache and the reader's `['book', bookId]` cache so a subsequent reader entry uses the new `updatedAt`-versioned file URL immediately.

## Revision maps and relocation

`content_revision_maps` is shared, version-to-version provenance with no `userId`: one immutable map is stored for each retained source-revision to target-revision pair. A map records validated textual correspondence segments, source and target section snapshots (href, text length, coverage weight and title), and structural ranges with their source anchor; it does not contain user reading or annotation data. Section snapshots let later edits and ledger reads compose/project mappings even after an older content blob is pruned. TXT segment offsets refer to the normalized text stream. EPUB segments must include both source and target spine hrefs plus text offsets resolved against the original XML/XHTML DOM; a flattened EPUB string is insufficient to relocate a CFI or preserve document identity. On each save, compose known source-to-base maps with the newly computed base-to-target map and persist the resulting source-to-target maps. Mapping must be conservative and deterministic. Exact unchanged text/anchors can be mapped; inserted or rewritten text has no inherited read coverage; uncertain or absent correspondence is `unaligned`, never a percentage-based guess. Within gaps bounded by order-consistent reliable segments, a budgeted local alignment may refine the correspondence: it emits only the stretches of equal runs whose per-character pairing is identical across every optimal alignment of the gap pair (verified with forward/backward edit-distance tables — a character that any optimal alignment deletes or pairs elsewhere is not provable), persisted as ordinary segments; anything ambiguous and oversized gaps remain unmapped. Pure structural changes (including split, merge, reorder, and title-only edits) do not create new unread text. Appended/inserted/rewritten characters do.

For server TXT workbench insertions, deletions, and moves, the draft's chapter IDs identify retained chapters within the validated base revision. When both generated spine orders and every retained chapter's text agree with those pairs, the revision map contains the complete XHTML text ranges of the retained chapters. New and deleted chapters have no segment, even when their text duplicates another chapter. Incomplete identity, changed text, and re-chaptering use the existing text correspondence path. A TXT save returns the new revision's chapter IDs in draft order so a second save in the same workbench uses the correct base IDs.

Migration `0071_annotation_revision_cfi` rebuilds the highlight and bookmark unique indexes without rewriting records. CFI deduplication is scoped to the user, book version, and content revision. A historical anchor can have the same CFI string as a different chapter in a later revision. Legacy anchors without a revision retain their own deduplication scope. Unresolved anchors are historical and never occupy a current reading location.

The map row keeps `source_revision_id` as plain provenance so history can survive source blob/revision pruning; `target_revision_id` references the extant target revision and cascades when that target is pruned. Maps for the current revision lineage are retained while the target remains retained. Before pruning a target, consumers must ensure there is a composed map from every source revision still needed by persisted progress, coverage, or anchors to a retained descendant; if not, keep the source facts and report that their current location is unaligned. No map may cause a stale CFI, chapter index, offset, or spine path to remain actionable. A missing/pruned mapping is an explicit unavailable state.

Revision writes apply to a `BookVersion`, so user-specific state migration covers every user with data for that version, including readers who reach it through shared libraries. `book_states.progress_revision_id` records the basis of the saved progress position separately from `read_revision_id` (which only acknowledges a reader opening a revision). A progress write carries the visible revision id and is rejected if that revision is no longer the reader's selected revision. For pre-field rows, `read_revision_id` is not assumed to prove the position basis. Under the content write transaction, map each user's `book_states` current position and active coverage where the anchor model supports reliable conversion; otherwise preserve the prior position and mark it unavailable in the current projection. Reading sessions, contributions, archive legacy facts, word counts, and dates stay immutable. Ledger read models project their coverage through revision maps and expose unaligned state if mapping is unavailable. New text is not marked read by inherited coverage. User-owned highlights, ideas, and bookmarks are evaluated by their own quote/context/anchor evidence: preserve their body and quote, set location unavailable when mapping cannot be proven, and disable jumps. A range anchor first migrates whole when it maps completely. When it does not, each portion still inside a reliable mapped segment that verifies verbatim at the target keeps the record located: the primary CFI is the longest surviving portion, and every surviving portion persists as `anchor_evidence` on the annotation row (device notes keep the equivalent `locatorEvidence`). Later saves re-evaluate the primary CFI and every retained portion together each round and union the survivors into the retained evidence — a portion must not be dropped while the primary still maps — so an anchor survives while any part of the originally quoted text survives and becomes unlocated only when nothing survives or correspondence cannot be proven; retained evidence is cleared once only a single piece survives; point anchors and point replacements keep their all-or-nothing rules. Point replacements with unmappable anchors are marked unresolved and excluded from matching with an explicit warning. Shared maps never cross user ownership boundaries for personal data.

  Reader progress retains its precise display location and, when available, the corresponding visible text CFI separately. This allows scroll-based locations to keep their normal restore precision while content saves resolve the visible text CFI (including a range's start) against its source XHTML. Older scroll-only positions cannot be inferred from a percentage. A content save maps the exact text-node offset through the revision map, and only then computes the target reading fraction. When a position maps, persist its revision-scoped `{ spineHref, textOffset }` anchor in `progressData` so subsequent edits can compose it after an older source blob is pruned. The save must also regenerate a target-revision CFI from that anchor and store it as the active reader position; the Reader restores this CFI before considering fractional fallback. If the target CFI cannot be regenerated, keep the prior revision basis and mark the location unavailable instead of treating a fraction as an exact current location. Unsupported CFI shapes or missing source documents remain on their historical basis and are not treated as current locations. Location and coverage remain independent: `progress_revision_id` (also represented by `progressData.progressRevisionId`) bases the current jump location, while `coverage_revision_id` / `progressData.coverageRevisionId` bases projected intervals. If a location cannot be proven, preserve its old basis and historical snapshot so the Reader disables that jump, even when some coverage projects. Coverage can advance to a new revision only for mapped unchanged text. A structural split has no source coverage for its new heading and must never create coverage; it preserves only mapped coverage from the previously read body. Edited/imported text remains uncovered unless it maps as unchanged. Reading sessions, contributions, and archive facts stay immutable. A projection that cannot be resolved retains its older coverage basis and is reported as unaligned.

  The reader reports unavailable saved position or coverage once when opening an unacknowledged content update, using the existing account-owned read-revision acknowledgment. Rendering acknowledges the update independently of progress writes; the unavailable-location notice replaces the ordinary update notice when both apply.

  When an exact saved position cannot map, the workbench can record a separate
  opening target for the new revision. Prefer the closest mapped text in the
  original section, then a confirmed retained section, then the first mapped
  text in a following section or the last mapped text in a preceding section
  in the original reading order. Generated TXT spine filenames do not establish
  section identity. This target does not replace the original position or
  contribute reading coverage. If there is no reliable target, the reader
  keeps the visible page when open or starts at the beginning on a fresh open,
  with a brief notice. The reader does not open the table of contents itself.

Repeated edits compose per-spine text maps rather than mapping an old anchor directly against only the newest text. Cross-chapter mapping is allowed only when stable textual correspondence establishes the target; ambiguous repeated quotations, changed text, or unsupported CFI shapes remain unaligned. The map is shared content metadata; projection updates fan out to every user state on the shared `bookVersionId`, while each note, bookmark, progress location and coverage remains user-owned. Maps are retained while referenced by a live progress/annotation basis, then may be pruned with the corresponding revision artifacts under an explicit retention policy. The migration and save path must be atomic for each content revision and all affected per-user current projections, or leave the old revision active. Historical records are not deleted to make the new revision appear consistent.
