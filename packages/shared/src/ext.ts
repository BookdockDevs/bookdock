import { z } from 'zod'

import { bookShareRequestSchema } from './book-shares'
import type { BookFormat, CoverPaletteId, ReadStatus } from './constants'
import type { BookMetadata, ReadingRecordCategoryItem, ReadingRecordDailyItem, ReadingRecordHourlyItem, ReadingRecordSummaryRes, ReadingRecordTagItem } from './contract'
import { categoryPathSchema, tagNameListSchema } from './classification'
import { catalogBookUpdateSchema, searchScopeSchema, type LibraryVersionKind } from './library'
import { archiveBooksQuerySchema, type ArchiveBookDetail, type ArchiveBookItem, type ArchiveOverview } from './reader-profile'
import { isOrderedReadingRange, readingRangeShape } from './reading-range'
import type { ReadingBookOverviewRes } from './reading-ledger'

export const externalLibraryIdSchema = z.string().min(1).max(128)
export const externalReadStatusSchema = z.enum(['wishlist', 'reading', 'finished', 'idle', 'abandoned'])
export const externalBookListQuerySchema = z.object({
  libraryId: externalLibraryIdSchema.optional(),
  q: z.string().trim().min(1).max(200).optional(),
  searchScope: searchScopeSchema.optional(),
  format: z.enum(['epub', 'txt']).optional(),
  author: z.string().trim().min(1).max(500).optional(),
  categoryPath: z.string().max(4096).transform((raw, ctx): unknown => {
    try { return JSON.parse(raw) } catch {
      ctx.addIssue({ code: 'custom', message: 'Expected a JSON category path' })
      return z.NEVER
    }
  }).pipe(categoryPathSchema).optional(),
  tag: z.string().trim().min(1).max(100).optional(),
  shelfId: externalLibraryIdSchema.optional(),
  readStatus: externalReadStatusSchema.optional(),
  pinned: z.enum(['true', 'false']).transform((value) => value === 'true').optional(),
  sortBy: z.enum(['title', 'author', 'createdAt', 'updatedAt', 'lastReadAt', 'progress', 'size']).optional(),
  sortOrder: z.enum(['asc', 'desc']).optional(),
  sortScope: z.enum(['library', 'global']).optional(),
  updatedSince: z.coerce.number().int().nonnegative().optional(),
  page: z.coerce.number().int().min(1).default(1),
  pageSize: z.coerce.number().int().min(1).max(100).default(50),
})
export type ExternalListParams = z.infer<typeof externalBookListQuerySchema>

export const externalBookChangesQuerySchema = z.object({
  libraryId: externalLibraryIdSchema,
  cursor: z.string().regex(/^[a-zA-Z0-9_-]{21}(?:\.[1-9]\d{0,5})?$/).optional(),
  pageSize: z.coerce.number().int().min(1).max(100).default(50),
})
export type ExternalBookChangesQuery = z.infer<typeof externalBookChangesQuerySchema>

export interface ExternalCatalogBook extends ExternalBook {
  libraryBookId: string
  libraryVersionLinkId: string
  defaultVersionLinkId: string | null
  revisionId: string
  coverVersion: string | null
  coverPaletteId?: CoverPaletteId | null
  coverPaletteKey?: string | null
  categoryPath: string[] | null
  shelfId: string | null
  kind?: LibraryVersionKind
  collected?: boolean
  ownsSource?: boolean
  series?: string | null
  seriesIndex?: number | null
}

export type ExternalBookChange =
  | { type: 'upsert'; book: ExternalCatalogBook }
  | { type: 'remove'; libraryVersionLinkId: string; bookVersionId: string }

export type ExternalBookChangesRes =
  | { mode: 'snapshot' | 'delta'; changes: ExternalBookChange[]; cursor: string; hasMore: boolean }
  | { mode: 'reset' }

export const externalWorkPatchSchema = catalogBookUpdateSchema.pick({
  title: true, author: true, authors: true, description: true, categoryPath: true, tags: true,
}).extend({
  shelfId: externalLibraryIdSchema.nullable().optional(),
  readStatus: externalReadStatusSchema.optional(),
  pinned: z.boolean().optional(),
}).strict()
  .refine((patch) => Object.keys(patch).length > 0, 'Expected at least one field')
export type ExternalWorkPatch = z.infer<typeof externalWorkPatchSchema>

export const externalBatchOrganizeSchema = z.object({
  libraryId: externalLibraryIdSchema,
  bookVersionIds: z.array(externalLibraryIdSchema).min(1).max(2000),
  categoryPath: categoryPathSchema.nullable().optional(),
  shelfId: externalLibraryIdSchema.nullable().optional(),
  addTags: tagNameListSchema.default([]),
  removeTags: tagNameListSchema.default([]),
  readStatus: externalReadStatusSchema.optional(),
  pinned: z.boolean().optional(),
}).strict().refine(
  (body) => body.categoryPath !== undefined
    || body.shelfId !== undefined
    || body.addTags.length > 0
    || body.removeTags.length > 0
    || body.readStatus !== undefined
    || body.pinned !== undefined,
  'Expected at least one update field',
)
export type ExternalBatchOrganizeReq = z.infer<typeof externalBatchOrganizeSchema>

export interface ExternalBatchOrganizeRes {
  libraryId: string
  updated: number
}

export const externalDownloadLinkSchema = z.union([
  z.object({ action: z.literal('revoke'), libraryId: externalLibraryIdSchema.optional() }),
  bookShareRequestSchema.extend({ action: z.literal('get-or-create').optional() }),
])

export const externalArchiveListQuerySchema = archiveBooksQuerySchema.innerType().strict()
  .refine(isOrderedReadingRange, { message: 'Range ends before it starts', path: ['to'] })
export const externalArchiveDetailQuerySchema = z.object({
  ...readingRangeShape,
  archiveId: externalLibraryIdSchema,
  view: z.enum(['data', 'notes']).default('data'),
}).strict().refine(isOrderedReadingRange, { message: 'Range ends before it starts', path: ['to'] })

export type ExternalArchiveItem = Omit<ArchiveBookItem, 'bookVersionId' | 'coverKey' | 'coverPaletteKey' | 'coverPaletteId'> & {
  archiveId: string
}
export interface ExternalArchiveOverview extends ArchiveOverview {
  reading: {
    summary: ReadingRecordSummaryRes
    daily: ReadingRecordDailyItem[]
    hourly: ReadingRecordHourlyItem[]
    byCategory: ReadingRecordCategoryItem[]
    byTag: ReadingRecordTagItem[]
  }
}
export type ExternalArchiveRes =
  | { view: 'overview'; overview: ExternalArchiveOverview; entries: ExternalArchiveItem[]; page: number; hasMore: boolean }
  | ({ view: 'notes'; archiveId: string } & ArchiveBookDetail)
  | { view: 'data'; archiveId: string; data: Omit<ReadingBookOverviewRes, 'ledger'> & { ledger: Omit<ReadingBookOverviewRes['ledger'], 'coverKey'> } | null }

export interface ExternalWorkPatchRes {
  libraryId: string
  bookVersionId: string
  libraryBookId: string
}

/**
 * Wire shapes for the external `/api/v1/ext` surface.
 *
 * This is a separate contract from the Web API on purpose. `/api/v1/books`
 * returns a sidebar projection - `readStatus`, `progress`, `pinnedAt` and a
 * single-valued `shelfId` that exists to make drag-to-shelf no-op checks work.
 * An external sync client cannot tell those apart from real domain fields, and
 * would break every time the Web UI changed shape, so the two never share a DTO.
 *
 * The catalog operations work with editions for reads and with the selected
 * library's work for organization and trash. Personal reading history has its
 * own read-only endpoint and permission.
 *
 * Download is likewise one representation, not the Web's four. The Web's export
 * pair is TXT-only, and its 校订版 form is regenerated per caller from that
 * user's text-replacement rules — one URL, different bytes per user — which is
 * not something a row advertising `size` and `updatedAt` can honestly promise.
 * So `GET /books/:bookVersionId/file` always returns the stored blob as
 * `application/epub+zip`, and `sourceFormat` records what was uploaded.
 *
 * Each library row carries its categories, private shelves and tags, which
 * clients can reference in the catalog filters and work updates.
 */

/**
 * A library category value, or a flat private shelf when returned in `shelves`.
 *
 * A category is a value, so `id` is its canonical key (`JSON.stringify(path)`)
 * and `path` carries the names themselves — a client that files an upload by
 * name never has to decode the key. A shelf is still an entity, so its `id` is
 * a real row id and `path` is null. The two arrays stay independent.
 */
export interface ExternalCategory {
  id: string
  /** Category names from the root down; `null` for a shelf. */
  path: string[] | null
  name: string
  /** `null` for a root category or any shelf. */
  parentId: string | null
  /**
   * Nesting level from the tree root, so a client can indent without walking
   * `parentId` itself. The tree is cycle-free by construction, and the server
   * bounds the walk anyway so a malformed row cannot hang the request.
   */
  depth: number
  /** Works filed here, counting only what this caller is allowed to see. */
  bookCount: number
  /**
   * Hidden shelves are a member-facing switch, so a manager receives them and a
   * member never does. Carried because the row can arrive at all.
   */
  hidden: boolean
}

export interface ExternalTag {
  /** A tag value is its name, so `id` repeats `name` for clients that key by id. */
  id: string
  name: string
  bookCount: number
  hidden: boolean
}

/** One library the caller can browse, with what they are allowed to do to it. */
export interface ExternalLibrary {
  id: string
  name: string
  type: 'private' | 'shared'
  role: 'owner' | 'admin' | 'member'
  /**
   * Whether upload and delete will be accepted here. Carried on the row so a
   * client does not have to discover it by collecting a 403, and so a library
   * the caller can only read is visibly different from one they manage.
   */
  canWrite: boolean
  /** The owner plus every member; a private library is always just its owner. */
  memberCount: number
  /**
   * Works, not files. A work with three editions is one work and three rows in
   * the book list, so this is not a page count to page against — it is there to
   * tell an empty library from a populated one.
   */
  workCount: number
  /**
   * The whole taxonomy travels with the row rather than behind its own endpoint.
   * A client that mirrors a folder structure needs every shelf id before it can
   * file its first upload, and the library list is small enough that a second
   * round trip per library would be the only expensive part of a sync. It is
   * read through the same two functions the Web sidebar uses, so these counts
   * and the hide rules are the ones the caller's own browser would show.
   */
  categories: ExternalCategory[]
  shelves: ExternalCategory[]
  tags: ExternalTag[]
}

/**
 * One book, one row per version.
 *
 * A downloadable thing is a version, not a work: a work with three editions is
 * three files and the client may want any of them. Keyed by `bookVersionId`
 * for file requests. When a version is linked into several libraries, each
 * library has its own catalog row and library-specific fields.
 */
export interface ExternalBook {
  bookVersionId: string
  libraryId: string
  libraryName: string
  title: string
  author: string
  authors: string[]
  /** Uploader-supplied edition label; empty when the version is unnamed. */
  versionName: string
  /**
   * The format the book was uploaded as. Named `sourceFormat` because it does
   * *not* describe what a download returns: **the download is always
   * `application/epub+zip`**.
   *
   * - An uploaded EPUB comes back byte-identical to what was stored.
   * - A TXT book is served the EPUB the server derived from its normalized
   *   text. The original `.txt` bytes are never stored, so there is nothing to
   *   hand back — the closest thing to the original is the unreplaced
   *   normalized text, which the Web's export produces and this surface
   *   deliberately does not.
   *
   * A client mirroring this library stores EPUB files either way, and should
   * name them from this field's source rather than from the bytes it receives.
   */
  sourceFormat: BookFormat
  /** Bytes the download will return, which is the stored blob's size. */
  size: number
  /**
   * Whether a cover exists. The row carries no cover bytes and no blob key,
   * because a client cannot resolve a key here — the image is inlined in the
   * detail response instead.
   */
  hasCover: boolean
  categoryName: string | null
  shelfName?: string | null
  tags: string[]
  /**
   * The work is hidden in its library. Only ever true for a manager: the
   * listing skips the hide filter for them, so a listed row has to say so — the
   * Web badges hidden rows for the same reason. A member never receives one.
   */
  hidden: boolean
  pinnedAt: number | null
  readStatus: ReadStatus | null
  progress: number | null
  lastReadAt: number | null
  wordCount: number | null
  /**
   * Unix ms. A syncing client keeps the highest value it has seen and passes it
   * back as `updatedSince`, which is what makes an incremental sync possible
   * without fetching the whole library every run.
   */
  createdAt: number
  updatedAt: number
}

/**
 * Detail adds what a list must not carry: publication metadata and a
 * description are heavy enough that inlining them per row would put a list
 * response into the megabytes, and the cover is a base64 data URI.
 */
export interface ExternalBookDetail extends ExternalBook {
  description: string
  /** Version over work over parsed-file publication metadata. */
  bookmeta: BookMetadata
  /**
   * Original uploaded file name, surviving later title edits. Recorded for
   * provenance, not as a download template: a TXT upload keeps its `.txt` name
   * here while `GET /books/:bookVersionId/file` hands back an EPUB, so name the
   * saved file from the download's own `Content-Disposition`.
   */
  fileName: string | null
  /**
   * Cover thumbnail as a `data:` URI, or null when the book has no cover. Only
   * the thumbnail: a client displays this, it does not archive it, and the
   * full-size original stays in the Web.
   */
  cover: string | null
}

export interface ExternalBookListRes {
  items: ExternalBook[]
  total: number
  page: number
  pageSize: number
  /**
   * Whether another page follows. Cheaper than comparing against `total` for a
   * client that is deleting as it syncs, where the total drifts mid-run and
   * `total` would send it through a pointless empty page.
   */
  hasMore: boolean
}

export interface ExternalLibrariesRes {
  libraries: ExternalLibrary[]
}

export interface ExternalUploadRes {
  bookVersionId: string
  title: string
  author: string
  /** As on ExternalBook: what was uploaded, not what a download returns. */
  sourceFormat: BookFormat
  size: number
  /**
   * The server already held this exact file, so nothing new was added. A client
   * that re-runs the same folder cannot otherwise tell "I added a book" from
   * "that was already there", which is the difference between an idempotent
   * sync and one that keeps reporting phantom changes.
   */
  duplicated: boolean
}
