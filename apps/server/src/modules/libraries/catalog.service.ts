import { and, asc, desc, eq, inArray, isNotNull, isNull, lt, sql, type SQL } from 'drizzle-orm'
import type { BetterSQLite3Database } from 'drizzle-orm/better-sqlite3'

import { compileSearchExpression } from './search-expression'

import { getDb } from '../../db/client'
import type * as schemaTypes from '../../db/schema'
import {
  blobs,
  bookStates,
  bookVersions,
  contentRevisions,
  libraryBooks,
  libraryBookTagValues,
  libraryBookVersions,
  libraryMemberships,
  shelves,
  libraries,
} from '../../db/schema'
import { AppError } from '../../middleware/error'
import { recordActivityEvent } from '../../lib/activity-events'
import { createId } from '../../lib/id'
import { issueUndoReceipt, sameSnapshotValue } from '../../lib/undo'
import { getStorage } from '../../storage'
import { blobKey, coverThumbnailKey, coverVariantKeys, detectImageExtension, generateCoverThumbnail } from '../../lib/cover'
import { sha256 } from '../../lib/hash'
import { effectiveBookProgressSql } from '../progress/progress-display'
import { assertLibraryBrowsable, deleteOrphanedBookVersions, getLibraryTrashSettings, getOwnsSourceVersionIds, getMaintainableVersionLinkIds as getMaintainableLinkIds, isLibraryManager, isLibraryTrashEnabled, requireLibraryManager, requireLibraryOwner, assertCanContribute, resolveContributorRelation } from './library-access'
import {
  isWorkEffectivelyHidden,
  classifyWorkHidden,
  getWorkHiddenDetail,
  likePattern,
  libraryOrderBy,
  loadLibraryHiddenTaxonomy,
  publishedWorkExists,
  sharedListConditions,
  taxonomyNameMatch,
  versionBookmetaMatch,
  versionEffectiveMatch,
  workHiddenExclusion,
  type LibraryHiddenTaxonomy,
  type LibraryListQuery,
} from './library-query'
import {
  LibrarySearchError,
  normalizeAuthors,
  normalizeCategoryPath,
  normalizeTagNames,
  type BatchOrganizeReq,
  type BatchSelectionItem,
  type CatalogBook,
  type CatalogBookUpdateReq,
  type CatalogListRes,
  type CatalogVersion,
  type CatalogVersionUpdateReq,
  type CatalogWorkSaveReq,
  type ExternalWorkPatch,
  type HiddenReason,
  type LibraryVersionKind,
  type ReadStatus,
} from '@bookdock/shared'
import { searchFieldFilter } from './search-expression'

type Database = BetterSQLite3Database<typeof schemaTypes>

/**
 * Catalog reads and metadata management (5.1/5.3). Every entry point resolves
 * permissions through library-access: browsing needs `assertLibraryBrowsable`,
 * writing needs `requireLibraryManager`. Nothing here creates content — that
 * lives in books.service so uploads and reads share one materialization path.
 */
export const CATALOG_PAGE_SIZE = 24
const SQLITE_ID_BATCH_SIZE = 400

function idBatches(ids: string[]) {
  const batches: string[][] = []
  for (let index = 0; index < ids.length; index += SQLITE_ID_BATCH_SIZE) batches.push(ids.slice(index, index + SQLITE_ID_BATCH_SIZE))
  return batches
}

function effectiveBookmeta(...layers: object[]): Record<string, unknown> {
  // Null masks an inherited field without exposing invalid null values to readers.
  return Object.fromEntries(Object.entries(Object.assign({}, ...layers)).filter(([, value]) => value !== null))
}

/**
 * Publication metadata layers for one version: parsed file, then the version's
 * own overrides.
 *
 * Shared catalogs have no work-level layer. The work row is only a projection
 * of the default version, and nothing writes its `meta` any more (every editor
 * goes through `updateCatalogVersion`), so reading it back would fold the
 * projection in as a stale middle layer: clearing a version override would
 * reveal an old work value that the UI can neither show nor delete.
 *
 * Private libraries keep the work level: there it is the book's own meta (toc
 * rules, chapters, deletion flags), not a publication layer.
 */
function resolveBookmeta(
  shared: boolean,
  revisionBookmeta: object | undefined,
  workMeta: object | null,
  versionMeta: object | null,
): Record<string, unknown> {
  return shared
    ? effectiveBookmeta(revisionBookmeta ?? {}, versionMeta ?? {})
    : effectiveBookmeta(revisionBookmeta ?? {}, workMeta ?? {}, versionMeta ?? {})
}

function getWork(libraryId: string, libraryBookId: string) {
  const db = getDb()
  const work = db.select().from(libraryBooks)
    .where(and(eq(libraryBooks.id, libraryBookId), eq(libraryBooks.libraryId, libraryId))).get()
  if (!work) throw new AppError('LIBRARY_BOOK_NOT_FOUND', 'Library book not found')
  return work
}

function isSharedLibrary(db: Pick<ReturnType<typeof getDb>, 'select'>, libraryId: string) {
  return db.select({ type: libraries.type }).from(libraries)
    .where(eq(libraries.id, libraryId)).get()?.type === 'shared'
}

/** The version the work row is projected from: the pointer, else the oldest. */
function resolveLeadLink(
  db: Pick<ReturnType<typeof getDb>, 'select'>,
  libraryId: string,
  libraryBookId: string,
) {
  const work = db.select({ defaultVersionLinkId: libraryBooks.defaultVersionLinkId }).from(libraryBooks)
    .where(and(eq(libraryBooks.id, libraryBookId), eq(libraryBooks.libraryId, libraryId))).get()
  if (!work) return undefined
  const links = db.select().from(libraryBookVersions)
    .where(eq(libraryBookVersions.libraryBookId, libraryBookId))
    .orderBy(libraryBookVersions.createdAt, libraryBookVersions.id).all()
  if (links.length === 0) return undefined
  return (work.defaultVersionLinkId
    ? links.find((link) => link.id === work.defaultVersionLinkId)
    : undefined) ?? links[0]
}

/**
 * Shared catalogs keep these scalars as a projection of the default version:
 * the work row's title/author/authors/description/coverKey mirror the lead
 * version's values, so it is not a metadata layer at all — editing the work is
 * editing the default version. Private libraries keep the work row as the
 * source of truth and are left untouched.
 *
 * The copy is one-way. Nothing here reads the current work row back into the
 * projection (except the NOT NULL text columns, which cannot be nulled); that
 * fallback would make the row an input to itself and let a stale value survive
 * a lead switch or a cover removal.
 *
 * Accepts either the db or an open write transaction; it never opens a
 * transaction and never awaits, so callers run it inside the same transaction
 * as the version-row write it reflects.
 */
function syncWorkProjection(
  db: Pick<ReturnType<typeof getDb>, 'select' | 'update'>,
  libraryId: string,
  libraryBookId: string,
) {
  const work = db.select().from(libraryBooks)
    .where(and(eq(libraryBooks.id, libraryBookId), eq(libraryBooks.libraryId, libraryId))).get()
  if (!work) return
  const library = db.select({ type: libraries.type }).from(libraries).where(eq(libraries.id, libraryId)).get()
  if (library?.type !== 'shared') return
  const links = db.select().from(libraryBookVersions)
    .where(eq(libraryBookVersions.libraryBookId, libraryBookId))
    .orderBy(libraryBookVersions.createdAt, libraryBookVersions.id).all()
  if (links.length === 0) return
  const lead = (work.defaultVersionLinkId
    ? links.find((link) => link.id === work.defaultVersionLinkId)
    : undefined) ?? links[0]!
  db.update(libraryBooks).set({
    // Pure copy: the work row never feeds the projection. Reading it here
    // would fold the previous projection back in, so a lead switch to a
    // version without its own cover would resurrect the old lead's artwork.
    // The three text columns are NOT NULL, so a version that has never been
    // written keeps the current value instead of breaking the update; the
    // startup backfill fills them in before the first write.
    title: lead.title ?? work.title,
    author: lead.author ?? work.author,
    authors: lead.authors ?? work.authors ?? [],
    description: lead.description ?? work.description,
    coverKey: lead.coverKey,
    updatedAt: Date.now(),
  }).where(eq(libraryBooks.id, libraryBookId)).run()
}

/**
 * Version rows joined with their content facts, newest work last. The latest
 * revision carries the derived chapter/word counts — older revisions of the
 * same version are history, not the current shape of the book.
 *
 * Facts come preloaded per page (see loadVersionFacts): resolving them per
 * link would be two queries per row.
 */
function toCatalogVersion(
  work: typeof libraryBooks.$inferSelect,
  link: typeof libraryBookVersions.$inferSelect,
  facts: { versions: Map<string, typeof bookVersions.$inferSelect>; revisions: Map<string, typeof contentRevisions.$inferSelect> },
  collectedVersionIds?: ReadonlySet<string>,
  ownsSourceVersionIds?: ReadonlySet<string>,
  maintainableVersionLinkIds?: ReadonlySet<string>,
  // Shared catalogs project the work row from the default version, so a
  // version's own null cover means "no cover" rather than "inherit". Private
  // libraries keep the work row as the source and do inherit it.
  workRowIsProjection = false,
): CatalogVersion {
  const version = facts.versions.get(link.bookVersionId)
  const revision = facts.revisions.get(link.bookVersionId)
  // Publication metadata travels with the version; only these two keys are
  // exposed - the revision meta also carries internal pipeline state
  // (chapters, toc scoring) that is not catalog business.
  const revisionMeta = (revision?.meta ?? {}) as { bookmeta?: CatalogVersion['effective']['bookmeta']; fileName?: unknown; coverPaletteKey?: unknown }
  return {
    id: link.id,
    libraryBookId: link.libraryBookId,
    bookVersionId: link.bookVersionId,
    kind: link.kind,
    status: link.status,
    name: link.name,
    title: link.title,
    author: link.author,
    authors: link.authors,
    description: link.description,
    coverKey: link.coverKey,
    // Raw override layer for editors; consumers read `effective`.
    meta: (link.meta ?? {}) as Record<string, unknown>,
    // Inheritance (5.3): a null override reads the work default, and the
    // resolved value is never written back onto the version row.
    inherited: {
      title: work.title, authors: work.authors ?? [], description: work.description,
      // With no work-level layer, the only thing a version inherits is the
      // parsed file — the same value a cleared override falls back to.
      bookmeta: resolveBookmeta(workRowIsProjection, revisionMeta.bookmeta, work.meta, null),
    },
    effective: {
      title: link.title ?? work.title,
      author: link.author ?? work.author,
      authors: link.authors ?? work.authors ?? [],
      description: link.description ?? work.description,
      coverKey: workRowIsProjection ? link.coverKey : (link.coverKey ?? work.coverKey),
      coverPaletteKey: typeof revisionMeta.coverPaletteKey === 'string' ? revisionMeta.coverPaletteKey : null,
      // Version wins over the parsed file: a version with its own publication
      // metadata is a distinct edition, and clearing an override reveals the
      // file's value (shared) or the work-level one (private).
      bookmeta: resolveBookmeta(workRowIsProjection, revisionMeta.bookmeta, work.meta, link.meta),
      fileName: typeof revisionMeta.fileName === 'string' ? revisionMeta.fileName : null,
    },
    collected: collectedVersionIds?.has(link.bookVersionId) ?? false,
    // Stage 5: published from a book the caller still holds and the city
    // hasn't moved past the base — collecting would just duplicate it.
    ownsSource: ownsSourceVersionIds?.has(link.bookVersionId) ?? false,
    // The write gate, resolved by the same predicate the endpoints use, so a
    // menu never offers an append or a re-split the server would refuse.
    maintainable: maintainableVersionLinkIds?.has(link.id) ?? false,
    // Per-listing anonymous switch; only meaningful with public visibility
    // and the instance guest switch (see resolveSharedVersionRead).
    guestReadable: link.guestReadable,
    format: version?.format ?? 'epub',
    size: version?.size ?? 0,
    chapterCount: revision?.chapterCount ?? 0,
    wordCount: revision?.wordCount ?? null,
    createdAt: link.createdAt,
    updatedAt: link.updatedAt,
  }
}

function toCatalogBook(
  work: typeof libraryBooks.$inferSelect,
  links: typeof libraryBookVersions.$inferSelect[],
  tags: string[],
  facts: { versions: Map<string, typeof bookVersions.$inferSelect>; revisions: Map<string, typeof contentRevisions.$inferSelect> },
  collectedVersionIds: ReadonlySet<string>,
  ownsSourceVersionIds: ReadonlySet<string> | undefined,
  maintainableVersionLinkIds: ReadonlySet<string>,
  // Managers receive hidden rows; members only ever see visible works, so
  // their effective flag stays false without paying for a taxonomy load.
  managerView: boolean,
  // List paths preload one taxonomy for the page and pass it down; single-work
  // reads leave it absent and pay for one load here instead.
  taxonomy: LibraryHiddenTaxonomy | undefined,
  // Decides whether a version's null cover means "no cover" (shared: the work
  // row is only a projection) or "inherit the work cover" (private).
  libraryType: 'shared' | 'private',
): CatalogBook {
  const resolved = facts ?? { versions: new Map(), revisions: new Map() }
  // Default display version leads: cards, rows and the detail dialog read
  // versions[0], so reordering here moves every surface at once. A default
  // invisible to this viewer (unlisted for members) or gone entirely simply
  // keeps the existing order — never an empty slot, never a leak.
  const ordered = [...links]
  if (work.defaultVersionLinkId) {
    const at = ordered.findIndex((link) => link.id === work.defaultVersionLinkId)
    if (at > 0) ordered.unshift(...ordered.splice(at, 1))
  }
  const categoryPath = work.categoryRoot ? [work.categoryRoot, ...(work.categoryLeaf ? [work.categoryLeaf] : [])] : null
  const hiddenDetail = !managerView ? { reason: null as HiddenReason | null } : taxonomy
    ? classifyWorkHidden(work, taxonomy, tags)
    : getWorkHiddenDetail(getDb(), work.libraryId, work)
  return {
    id: work.id,
    libraryId: work.libraryId,
    categoryPath,
    // Shared catalogs keep these scalars as a projection of the default
    // version; private libraries keep them as editable work defaults.
    title: work.title,
    author: work.author,
    authors: work.authors ?? [],
    description: work.description,
    coverKey: work.coverKey,
    // The default version's overrides in a shared catalog (the work row is only
    // its projection); a private library's own work-level meta.
    meta: ((libraryType === 'shared' ? ordered[0]?.meta : work.meta) ?? {}) as Record<string, unknown>,
    // Work-level hide; members never receive hidden works (filtered above),
    // managers receive them badged.
    hidden: work.hidden,
    // Effective hide for badging taxonomy-hidden works managers can still see.
    effectiveHidden: hiddenDetail.reason !== null,
    hiddenReason: hiddenDetail.reason,
    ...('via' in hiddenDetail && hiddenDetail.via ? { hiddenVia: hiddenDetail.via } : {}),
    pinnedAt: work.pinnedAt ?? null,
    defaultVersionLinkId: work.defaultVersionLinkId ?? null,
    deletedAt: work.deletedAt ?? null,
    tags,
    versions: ordered.map((link) => toCatalogVersion(
      work, link, resolved, collectedVersionIds, ownsSourceVersionIds, maintainableVersionLinkIds,
      libraryType === 'shared',
    )),
    createdAt: work.createdAt,
    updatedAt: work.updatedAt,
  }
}

function getCollectedVersionIds(actorId: string, versionIds: string[]) {
  const db = getDb()
  if (versionIds.length === 0) return new Set<string>()
  const privateLibrary = db.select({ id: libraries.id }).from(libraries)
    .where(and(eq(libraries.userId, actorId), eq(libraries.type, 'private'))).get()
  if (!privateLibrary) return new Set<string>()
  const collected = new Set<string>()
  for (const batch of idBatches(versionIds)) {
    for (const row of db.select({ bookVersionId: libraryBookVersions.bookVersionId })
      .from(libraryBookVersions)
      .where(and(eq(libraryBookVersions.libraryId, privateLibrary.id), inArray(libraryBookVersions.bookVersionId, batch))).all()) {
      collected.add(row.bookVersionId)
    }
  }
  return collected
}

/**
 * Which of these version links the caller may change the content of, batched:
 * one library row plus the caller's relation, then pure filtering over links
 * the caller already loaded. This is the same verdict `assertCanContribute`
 * gates the write endpoints with, so `CatalogVersion.maintainable` and what the
 * server accepts cannot drift apart.
 */
function getMaintainableVersionLinkIds(
  actorId: string,
  libraryId: string,
  links: Array<{ id: string; userId: string | null; kind: string }>,
): Set<string> {
  if (links.length === 0) return new Set<string>()
  const db = getDb()
  const library = db.select({
    type: libraries.type,
    userId: libraries.userId,
    allowMemberUpload: libraries.allowMemberUpload,
  }).from(libraries).where(eq(libraries.id, libraryId)).get()
  if (!library) return new Set<string>()
  const memberRole = library.userId === actorId
    ? undefined
    : db.select({ role: libraryMemberships.role }).from(libraryMemberships)
        .where(and(eq(libraryMemberships.libraryId, libraryId), eq(libraryMemberships.userId, actorId))).get()?.role
  const relation = resolveContributorRelation(library.userId, actorId, memberRole)
  return new Set([...getMaintainableLinkIds(actorId, library, relation, links)])
}

/**
 * One page's version facts in bounded queries, not two per link. The revision
 * predicate is database-owned so historical rows never cross the application
 * boundary when only the current facts are needed.
 */
function loadVersionFacts(bookVersionIds: string[]) {
  const db = getDb()
  const versions = new Map<string, typeof bookVersions.$inferSelect>()
  const revisions = new Map<string, typeof contentRevisions.$inferSelect>()
  if (bookVersionIds.length === 0) return { versions, revisions }
  for (const batch of idBatches(bookVersionIds)) {
    for (const row of db.select().from(bookVersions).where(inArray(bookVersions.id, batch)).all()) versions.set(row.id, row)
    for (const row of db.select().from(contentRevisions)
      .where(and(
        inArray(contentRevisions.bookVersionId, batch),
        eq(contentRevisions.revisionNo, sql`(SELECT max(latest.revision_no) FROM content_revisions AS latest WHERE latest.book_version_id = ${contentRevisions.bookVersionId})`),
      )).all()) {
      revisions.set(row.bookVersionId, row)
    }
  }
  return { versions, revisions }
}

/**
 * Tag values for a page of works, in one query. The catalog shows tags on every
 * card, so resolving them per work would be a query per row.
 */
function tagValuesByWork(db: ReturnType<typeof getDb>, workIds: string[]) {
  const map = new Map<string, string[]>()
  for (let offset = 0; offset < workIds.length; offset += 500) {
    const rows = db.select({
      libraryBookId: libraryBookTagValues.libraryBookId,
      name: libraryBookTagValues.name,
    }).from(libraryBookTagValues)
      .where(inArray(libraryBookTagValues.libraryBookId, workIds.slice(offset, offset + 500)))
      .orderBy(libraryBookTagValues.sortOrder, libraryBookTagValues.name).all()
    for (const row of rows) {
      const list = map.get(row.libraryBookId) ?? []
      list.push(row.name)
      map.set(row.libraryBookId, list)
    }
  }
  return map
}

/** Replace tag order without rewriting unchanged membership rows. */
function setWorkTags(tx: Pick<ReturnType<typeof getDb>, 'delete' | 'insert' | 'select' | 'update'>, workId: string, tags: string[]) {
  const existing = tx.select({ id: libraryBookTagValues.id, name: libraryBookTagValues.name, sortOrder: libraryBookTagValues.sortOrder })
    .from(libraryBookTagValues).where(eq(libraryBookTagValues.libraryBookId, workId)).all()
  const nextNames = new Set(tags)
  const currentNames = new Set(existing.map((row) => row.name))
  const removed = existing.filter((row) => !nextNames.has(row.name)).map((row) => row.name)
  if (removed.length) tx.delete(libraryBookTagValues).where(and(eq(libraryBookTagValues.libraryBookId, workId), inArray(libraryBookTagValues.name, removed))).run()
  const added = tags.filter((name) => !currentNames.has(name))
  if (added.length) tx.insert(libraryBookTagValues)
    .values(added.map((name) => ({ id: createId('btv'), libraryBookId: workId, name, sortOrder: tags.indexOf(name) }))).run()
  for (const row of existing) {
    const sortOrder = tags.indexOf(row.name)
    if (sortOrder >= 0 && sortOrder !== row.sortOrder) tx.update(libraryBookTagValues).set({ sortOrder }).where(eq(libraryBookTagValues.id, row.id)).run()
  }
}

/**
 * One page of the catalog, filtered and ordered by the same dimensions a
 * private library's own list uses (see library-query.ts). What a catalog cannot
 * offer is per-user reading state - progress, read status, last-read - because
 * a shared work belongs to nobody; those sort keys are simply absent here, and
 * libraryOrderBy falls through to newest-first for them.
 *
 * A private library's own books are never trashed here (trash is a
 * private-library concept until the catalog grows one), so `deletedAt` always
 * excludes. Unlisted versions are visible to managers only.
 */
export async function listCatalogBooks(
  actorId: string,
  libraryId: string,
  params: Partial<LibraryListQuery> & { trash?: boolean } = {},
): Promise<CatalogListRes> {
  const db = getDb()
  // Trash is owner-only and never leaks through the normal list: even the
  // owner reads trashed works only with trash=true.
  if (params.trash) {
    await requireLibraryOwner(actorId, libraryId)
    await purgeLibraryTrashIfNeeded(libraryId)
    const page = Math.max(1, params.page ?? 1)
    const pageSize = Math.min(100, Math.max(1, params.pageSize ?? CATALOG_PAGE_SIZE))
    const filters: SQL[] = [eq(libraryBooks.libraryId, libraryId), isNotNull(libraryBooks.deletedAt)]
    const searchScope = params.searchScope ?? 'basic'
    const textMatch = (term: string): SQL => {
      const pattern = likePattern(term)
      const basicMatch = sql`(
        ${libraryBooks.title} LIKE ${pattern} ESCAPE '!'
        OR ${libraryBooks.author} LIKE ${pattern} ESCAPE '!'
        OR ${versionEffectiveMatch(pattern, libraryId, {})}
        OR ${versionBookmetaMatch(pattern, libraryId, 'basic', {})}
      )`
      if (searchScope !== 'full') return basicMatch
      return sql`(
        ${basicMatch}
        OR ${libraryBooks.description} LIKE ${pattern} ESCAPE '!'
        OR ${versionBookmetaMatch(pattern, libraryId, 'full', {})}
        OR ${taxonomyNameMatch(pattern, libraryId)}
      )`
    }
    if (params.search) filters.push(textMatch(params.search))
    if (params.expression) filters.push(compileSearchExpression(params.expression, libraryId, true, (node) => {
      if (node.kind === 'text') return textMatch(node.value)
      if (node.field === 'author') {
        const predicate = and(...sharedListConditions({ page, pageSize, author: node.value }, libraryId, {})) as SQL
        if (!db.select({ id: libraryBooks.id }).from(libraryBooks).where(and(eq(libraryBooks.libraryId, libraryId), isNotNull(libraryBooks.deletedAt), predicate)).limit(1).get()) {
          throw new LibrarySearchError(`author:${node.value} 名称不存在或不可访问`, node.start, node.end)
        }
      }
      return and(...sharedListConditions({ page, pageSize, categoryScope: params.categoryScope, ...searchFieldFilter(node) }, libraryId, {})) as SQL
    }))
    filters.push(...sharedListConditions({ page, pageSize, ...params }, libraryId, {}))
    const where = and(...filters)
    const total = db.select({ count: sql<number>`count(*)` }).from(libraryBooks).where(where).get()?.count ?? 0
    const trashWorks = db.select().from(libraryBooks).where(where)
      .orderBy(desc(libraryBooks.deletedAt), asc(libraryBooks.id))
      .limit(pageSize).offset((page - 1) * pageSize).all()
    const workIds = trashWorks.map((work) => work.id)
    const links = workIds.length ? db.select().from(libraryBookVersions)
      .where(inArray(libraryBookVersions.libraryBookId, workIds))
      .orderBy(libraryBookVersions.createdAt, libraryBookVersions.id).all() : []
    const linksByWork = new Map<string, typeof links>()
    for (const link of links) {
      const list = linksByWork.get(link.libraryBookId) ?? []
      list.push(link)
      linksByWork.set(link.libraryBookId, list)
    }
    const versionIds = [...new Set(links.map((link) => link.bookVersionId))]
    const facts = loadVersionFacts(versionIds)
    const collectedVersionIds = getCollectedVersionIds(actorId, versionIds)
    const tagMap = tagValuesByWork(db, workIds)
    const pageTaxonomy = workIds.length > 0 ? loadLibraryHiddenTaxonomy(db, libraryId) : undefined
    const items = trashWorks.map((work) => {
      const workLinks = linksByWork.get(work.id) ?? []
      return toCatalogBook(
        work,
        workLinks,
        tagMap.get(work.id) ?? [],
        facts,
        collectedVersionIds,
        undefined,
        // The trash list is owner-only, so every link there is maintainable.
        new Set(workLinks.map((link) => link.id)),
        true,
        pageTaxonomy,
        'shared',
      )
    })
    return { items, total, page, pageSize }
  }
  await assertLibraryBrowsable(actorId, libraryId)
  const includeUnlisted = await isLibraryManager(actorId, libraryId)
  const page = Math.max(1, params.page ?? 1)
  const pageSize = Math.min(100, Math.max(1, params.pageSize ?? CATALOG_PAGE_SIZE))
  const filters: SQL[] = [eq(libraryBooks.libraryId, libraryId), isNull(libraryBooks.deletedAt)]
  const searchScope = params.searchScope ?? 'basic'
  const textMatch = (term: string): SQL => {
    // Shared with private lists: `basic` matches title/authors/series across
    // visible versions; `full` adds description, publisher, isbn, subjects,
    // category and tags.
    const pattern = likePattern(term)
    const basicMatch = sql`(
      ${libraryBooks.title} LIKE ${pattern} ESCAPE '!'
      OR ${libraryBooks.author} LIKE ${pattern} ESCAPE '!'
      OR ${versionEffectiveMatch(pattern, libraryId, { publishedOnly: !includeUnlisted })}
      OR ${versionBookmetaMatch(pattern, libraryId, 'basic', { publishedOnly: !includeUnlisted })}
    )`
    if (searchScope !== 'full') return basicMatch
    return sql`(
      ${basicMatch}
      OR ${libraryBooks.description} LIKE ${pattern} ESCAPE '!'
      OR ${versionBookmetaMatch(pattern, libraryId, 'full', { publishedOnly: !includeUnlisted })}
      OR ${taxonomyNameMatch(pattern, libraryId)}
    )`
  }
  if (params.search) filters.push(textMatch(params.search))
  if (params.expression) filters.push(compileSearchExpression(params.expression, libraryId, true, (node) => {
    if (node.kind === 'text') return textMatch(node.value)
    if (node.field === 'author') {
      const predicate = and(...sharedListConditions({ page, pageSize, author: node.value }, libraryId, { publishedOnly: !includeUnlisted })) as SQL
      const boundary = [eq(libraryBooks.libraryId, libraryId), isNull(libraryBooks.deletedAt)]
      if (!includeUnlisted) boundary.push(workHiddenExclusion(loadLibraryHiddenTaxonomy(db, libraryId)))
      if (!db.select({ id: libraryBooks.id }).from(libraryBooks).where(and(...boundary, predicate)).limit(1).get()) {
        throw new LibrarySearchError(`author:${node.value} 名称不存在或不可访问`, node.start, node.end)
      }
    }
    return and(...sharedListConditions({ page, pageSize, categoryScope: params.categoryScope, ...searchFieldFilter(node) }, libraryId, { publishedOnly: !includeUnlisted })) as SQL
  }, !includeUnlisted))
  filters.push(...sharedListConditions({ page, pageSize, ...params }, libraryId, { publishedOnly: !includeUnlisted }))
  // Hidden works are invisible to non-managers, with the same no-leak rule
  // as unlisted-only works below (name, count and metadata stay hidden).
  // Managers always see hidden rows, badged by toCatalogBook.
  if (!includeUnlisted) {
    filters.push(workHiddenExclusion(loadLibraryHiddenTaxonomy(db, libraryId)))
  }
  // A work with only unlisted versions is invisible to non-managers: without
  // this, it would still occupy total/items with an empty version list and
  // leak the hidden version's name, count and metadata.
  if (!includeUnlisted) {
    filters.push(publishedWorkExists())
  }
  const where = and(...filters)
  const total = db.select({ count: sql<number>`count(*)` }).from(libraryBooks).where(where).get()?.count ?? 0
  const sizeColumn = includeUnlisted
    ? sql`coalesce((SELECT max(v.size) FROM library_book_versions v
        INNER JOIN book_versions bv ON bv.id = v.book_version_id
        WHERE v.library_book_id = ${libraryBooks.id}), 0)`
    : sql`coalesce((SELECT max(v.size) FROM library_book_versions v
        INNER JOIN book_versions bv ON bv.id = v.book_version_id
        WHERE v.library_book_id = ${libraryBooks.id} AND v.status = 'published'), 0)`
  const works = db.select().from(libraryBooks).where(where)
    // A manager's pin sorts the work first for everyone in the library, the
    // same sort-first rule private cards use, at the shared work's display unit.
    .orderBy(asc(sql`${libraryBooks.pinnedAt} IS NULL`), ...libraryOrderBy(params.sortBy, params.sortOrder, {
      title: libraryBooks.title,
      author: libraryBooks.author,
      size: sizeColumn,
      createdAt: libraryBooks.createdAt,
      updatedAt: libraryBooks.updatedAt,
    }))
    .limit(pageSize).offset((page - 1) * pageSize).all()
  const links = works.length === 0 ? [] : db.select().from(libraryBookVersions)
    .where(inArray(libraryBookVersions.libraryBookId, works.map((w) => w.id)))
    .orderBy(libraryBookVersions.createdAt, libraryBookVersions.id).all()
  const facts = loadVersionFacts([...new Set(links.map((link) => link.bookVersionId))])
  const collectedVersionIds = getCollectedVersionIds(actorId, [...new Set(links.map((link) => link.bookVersionId))])
  const ownsSourceVersionIds = getOwnsSourceVersionIds(actorId, links)
  const maintainableLinkIds = getMaintainableVersionLinkIds(actorId, libraryId, links)
  const tagMap = tagValuesByWork(db, works.map((w) => w.id))
  // One taxonomy load for the page; toCatalogBook classifies per work from it.
  const pageTaxonomy = includeUnlisted && works.length > 0 ? loadLibraryHiddenTaxonomy(db, libraryId) : undefined
  return {
    items: works.map((work) => toCatalogBook(
      work,
      links.filter((link) => link.libraryBookId === work.id && (includeUnlisted || link.status === 'published')),
      tagMap.get(work.id) ?? [],
      facts,
      collectedVersionIds,
      ownsSourceVersionIds,
      maintainableLinkIds,
      includeUnlisted,
      pageTaxonomy,
      'shared',
    )),
    total,
    page,
    pageSize,
  }
}

/**
 * One row per readable version, for any library the caller can browse.
 *
 * `listCatalogBooks` groups by work because the Web card is a work, and
 * `listBooks` in the books domain stays the private list because it carries
 * per-user reading state. Neither shape fits the book source: Legado
 * deduplicates on `bookUrl`, which is a BookVersion, so a work with three
 * versions has to be three entries or two of them become unreachable. This is
 * the one projection both library types share, which is what keeps a private
 * book and a joined shared book identical in the source.
 *
 * Visibility follows the same asymmetry as the catalog list: managers see
 * every version including hidden ones, everyone else only published versions
 * of works that are not effectively hidden. Reading state is not returned;
 * private-library ordering may consult only the requesting user's state.
 */
export interface LibraryVersionEntry {
  bookVersionId: string
  libraryBookId: string
  libraryVersionLinkId: string
  defaultVersionLinkId: string | null
  revisionId: string
  /** Version card label; empty unless the uploader named this version. */
  versionName: string
  title: string
  author: string
  authors: string[]
  format: 'epub' | 'txt'
  size: number
  coverKey: string | null
  description: string
  wordCount: number | null
  categoryPath: string[] | null
  /** Display label of `categoryPath`; the path itself stays structured. */
  categoryName: string | null
  shelfId: string | null
  shelfName: string | null
  tags: string[]
  /** Version over work over parsed-file publication metadata. */
  bookmeta: Record<string, unknown>
  fileName: string | null
  kind: LibraryVersionKind
  sourceLibraryId: string | null
  sourceLibraryBookVersionId: string | null
  hidden: boolean
  pinnedAt: number | null
  readStatus: ReadStatus | null
  progress: number | null
  lastReadAt: number | null
  createdAt: number
  /** When the work row was last touched: metadata, membership or a new version. */
  updatedAt: number
  /**
   * When the file behind this version was last revised. Separate from
   * `updatedAt` because content changes do not touch the work, and a client
   * syncing on a watermark needs to see both — `updatedSince` filters on the
   * newer of the two.
   */
  contentUpdatedAt: number
  linkUpdatedAt: number
}

export async function listLibraryVersionEntries(
  actorId: string,
  libraryId: string,
  params: Partial<LibraryListQuery> = {},
  options: { bookVersionId?: string; globalSort?: boolean; matchEdition?: boolean; snapshotLimit?: number; includeBadgeFields?: boolean; includeReadingState?: boolean } = {},
): Promise<{ items: LibraryVersionEntry[]; total: number; page: number; pageSize: number }> {
  const db = getDb()
  await assertLibraryBrowsable(actorId, libraryId)
  const manager = await isLibraryManager(actorId, libraryId)
  // One lookup decides both the cover fallback and the bookmeta layers below.
  const shared = isSharedLibrary(db, libraryId)
  const page = Math.max(1, params.page ?? 1)
  const pageSize = options.snapshotLimit ?? Math.min(100, Math.max(1, params.pageSize ?? CATALOG_PAGE_SIZE))
  if (shared && params.readStatus) {
    return { items: [], total: 0, page, pageSize }
  }
  const joinReadingState = !shared && (
    params.sortBy === 'progress'
    || params.sortBy === 'lastReadAt'
    || Boolean(params.readStatus)
    || Boolean(options.includeReadingState)
  )
  // Latest-revision meta, so description/series/cover palette follow the
  // content the reader will actually open.
  const revMeta = (jsonPath: string) => sql`(SELECT json_extract(${contentRevisions.meta}, ${jsonPath}) FROM ${contentRevisions} WHERE ${contentRevisions.bookVersionId} = ${bookVersions.id} ORDER BY ${contentRevisions.revisionNo} DESC LIMIT 1)`
  const effTitle = sql<string>`coalesce(${libraryBookVersions.title}, ${libraryBooks.title})`
  const effAuthor = sql<string>`coalesce(${libraryBookVersions.author}, ${libraryBooks.author})`

  const conditions: SQL[] = [
    eq(libraryBookVersions.libraryId, libraryId),
    isNull(libraryBooks.deletedAt),
  ]
  if (options.bookVersionId) conditions.push(eq(bookVersions.id, options.bookVersionId))
  if (!manager) {
    conditions.push(workHiddenExclusion(loadLibraryHiddenTaxonomy(db, libraryId)))
    // A member never sees a hidden version. The work-level filter above is not
    // enough on its own: a work can be visible while one of its versions is not.
    conditions.push(eq(libraryBookVersions.status, 'published'))
  }
  if (params.search) {
    const pattern = likePattern(params.search)
    const searchScope = params.searchScope ?? 'basic'
    const basicMatch = sql`(
      ${effTitle} LIKE ${pattern} ESCAPE '!'
      OR ${effAuthor} LIKE ${pattern} ESCAPE '!'
      OR EXISTS (
        SELECT 1 FROM json_each(coalesce(${libraryBookVersions.authors}, ${libraryBooks.authors}, '[]'))
        WHERE value LIKE ${pattern} ESCAPE '!'
      )
      OR ${revMeta('$.bookmeta.series')} LIKE ${pattern} ESCAPE '!'
    )`
    const badgeMatch = options.includeBadgeFields
      ? sql`
          OR ${bookVersions.format} LIKE ${pattern} ESCAPE '!'
          OR ${libraryBookVersions.name} LIKE ${pattern} ESCAPE '!'
          OR EXISTS (
            SELECT 1 FROM ${shelves}
            WHERE ${shelves.id} = ${libraryBooks.shelfId}
              AND ${shelves.name} LIKE ${pattern} ESCAPE '!'
          )
        `
      : sql``
    conditions.push(searchScope === 'full'
      ? sql`(
          ${basicMatch}
          OR ${revMeta('$.bookmeta.description')} LIKE ${pattern} ESCAPE '!'
          OR ${libraryBooks.descriptionOverride} LIKE ${pattern} ESCAPE '!'
          OR ${revMeta('$.bookmeta.subjects')} LIKE ${pattern} ESCAPE '!'
          OR ${revMeta('$.bookmeta.publisher')} LIKE ${pattern} ESCAPE '!'
          OR ${revMeta('$.bookmeta.isbn')} LIKE ${pattern} ESCAPE '!'
          OR ${taxonomyNameMatch(pattern, libraryId)}
          ${badgeMatch}
        )`
      : basicMatch)
  }
  const { author, format } = params
  conditions.push(...sharedListConditions({
    page, pageSize, ...params,
    ...(options.matchEdition ? { author: undefined, format: undefined } : {}),
  }, libraryId))
  if (options.matchEdition && author) {
    conditions.push(sql`(${effAuthor} = ${author} OR EXISTS (
      SELECT 1 FROM json_each(coalesce(${libraryBookVersions.authors}, ${libraryBooks.authors}, '[]')) WHERE value = ${author}
    ))`)
  }
  if (options.matchEdition && format) conditions.push(eq(bookVersions.format, format))
  if (!shared && params.readStatus) {
    conditions.push(eq(sql<string>`coalesce(${bookStates.readStatus}, 'reading')`, params.readStatus))
  }
  if (params.pinned !== undefined) {
    conditions.push(params.pinned ? isNotNull(libraryBookVersions.pinnedAt) : isNull(libraryBookVersions.pinnedAt))
  }

  const where = and(...conditions)
  const baseQuery = () => {
    const query = db.select({
    bookVersionId: bookVersions.id,
    libraryBookId: libraryBooks.id,
    libraryVersionLinkId: libraryBookVersions.id,
    defaultVersionLinkId: libraryBooks.defaultVersionLinkId,
    revisionId: contentRevisions.id,
    versionName: libraryBookVersions.name,
    versionTitle: libraryBookVersions.title,
    versionAuthor: libraryBookVersions.author,
    versionAuthors: libraryBookVersions.authors,
    workTitle: libraryBooks.title,
    workAuthor: libraryBooks.author,
    workAuthors: libraryBooks.authors,
    workDescription: libraryBooks.description,
    descriptionOverride: libraryBooks.descriptionOverride,
    versionDescription: libraryBookVersions.description,
    format: bookVersions.format,
    size: bookVersions.size,
    // A shared version's cover is its own: the work cover is only the default
    // version's projection, so falling back onto it would lend the lead's
    // artwork to a sibling edition. Private libraries still inherit it.
    coverKey: shared
      ? sql<string | null>`${libraryBookVersions.coverKey}`
      : sql<string | null>`coalesce(${libraryBookVersions.coverKey}, ${libraryBooks.coverKey})`,
    categoryRoot: libraryBooks.categoryRoot,
    categoryLeaf: libraryBooks.categoryLeaf,
    shelfId: libraryBooks.shelfId,
    shelfName: shelves.name,
    // A real column, not json_extract on the meta blob that also stores a copy.
    wordCount: contentRevisions.wordCount,
    // Selected whole and read in JS. `json_extract` unquotes scalars but returns
    // an *object* value as its JSON text, so extracting `$.bookmeta` and then
    // spreading it produced a char-index object rather than the metadata.
    // Sync only projects catalog fields. Loading publication metadata for an
    // entire library would also pull in reader data that the client never sees.
    revisionMeta: options.snapshotLimit === undefined ? contentRevisions.meta : sql<null>`null`,
    workMeta: options.snapshotLimit === undefined ? libraryBooks.meta : sql<null>`null`,
    versionMeta: options.snapshotLimit === undefined ? libraryBookVersions.meta : sql<null>`null`,
    kind: libraryBookVersions.kind,
    sourceLibraryId: libraryBookVersions.sourceLibraryId,
    sourceLibraryBookVersionId: libraryBookVersions.sourceLibraryBookVersionId,
    hidden: sql<boolean>`${libraryBooks.hidden}`,
    pinnedAt: libraryBookVersions.pinnedAt,
    readStatus: joinReadingState ? sql<string>`coalesce(${bookStates.readStatus}, 'reading')` : sql<null>`null`,
    progress: joinReadingState ? effectiveBookProgressSql() : sql<null>`null`,
    lastReadAt: joinReadingState ? bookStates.lastReadAt : sql<null>`null`,
    createdAt: libraryBooks.createdAt,
    updatedAt: libraryBooks.updatedAt,
    contentUpdatedAt: contentRevisions.createdAt,
    linkUpdatedAt: libraryBookVersions.updatedAt,
  }).from(libraryBookVersions)
    .innerJoin(libraryBooks, eq(libraryBookVersions.libraryBookId, libraryBooks.id))
    .innerJoin(bookVersions, eq(libraryBookVersions.bookVersionId, bookVersions.id))
    .innerJoin(contentRevisions, and(
      eq(contentRevisions.bookVersionId, bookVersions.id),
      eq(contentRevisions.revisionNo, sql`(SELECT max(${contentRevisions.revisionNo}) FROM ${contentRevisions} WHERE ${contentRevisions.bookVersionId} = ${bookVersions.id})`),
    ))
    .leftJoin(shelves, eq(libraryBooks.shelfId, shelves.id))
    return joinReadingState
      ? query.leftJoin(bookStates, and(
        eq(bookStates.userId, actorId),
        eq(bookStates.bookVersionId, bookVersions.id),
      )).where(where)
      : query.where(where)
  }

  // Pin-first is universal; a manager's pin on a private card and a shared
  // work's own pin sort at the same unit here because one row is one version.
  const orderBy = libraryOrderBy(params.sortBy, params.sortOrder, {
    title: effTitle,
    author: effAuthor,
    size: bookVersions.size,
    createdAt: libraryBooks.createdAt,
    updatedAt: options.globalSort ? sql`max(${libraryBooks.updatedAt}, ${contentRevisions.createdAt})` : libraryBooks.updatedAt,
    // The global merge treats shared progress as zero, so all shared rows tie by ID.
    progress: shared ? (options.globalSort ? sql<number>`cast(0 as integer)` : undefined) : effectiveBookProgressSql(),
    lastReadAt: shared ? undefined : bookStates.lastReadAt,
  })
  const rows = baseQuery()
    .orderBy(...(options.globalSort ? [] : [asc(sql`${libraryBookVersions.pinnedAt} IS NULL`)]), ...orderBy, asc(bookVersions.id))
    .limit(pageSize).offset((page - 1) * pageSize).all()
  const totalQuery = db.select({ count: sql<number>`count(*)` })
    .from(libraryBookVersions)
    .innerJoin(libraryBooks, eq(libraryBookVersions.libraryBookId, libraryBooks.id))
    .innerJoin(bookVersions, eq(libraryBookVersions.bookVersionId, bookVersions.id))
    .innerJoin(contentRevisions, and(
      eq(contentRevisions.bookVersionId, bookVersions.id),
      eq(contentRevisions.revisionNo, sql`(SELECT max(${contentRevisions.revisionNo}) FROM ${contentRevisions} WHERE ${contentRevisions.bookVersionId} = ${bookVersions.id})`),
    ))
  const total = options.snapshotLimit !== undefined
    ? rows.length
    : (joinReadingState
      ? totalQuery.leftJoin(bookStates, and(
        eq(bookStates.userId, actorId),
        eq(bookStates.bookVersionId, bookVersions.id),
      )).where(where).get()?.count ?? 0
      : totalQuery.where(where).get()?.count ?? 0)
  // Tag names ride along in a second query: joining them into the paginated
  // query would multiply rows per version and break LIMIT/OFFSET.
  const tagNames = tagValuesByWork(db, [...new Set(rows.map((row) => row.libraryBookId))])

  return {
    items: rows.map((row) => {
      const revisionMeta = (row.revisionMeta ?? {}) as { bookmeta?: Record<string, unknown>; fileName?: unknown }
      const descriptionOverride = !shared && row.descriptionOverride?.trim() ? row.descriptionOverride : null
      const bookmeta = resolveBookmeta(shared, revisionMeta.bookmeta, row.workMeta, row.versionMeta)
      return {
        bookVersionId: row.bookVersionId,
        libraryBookId: row.libraryBookId,
        libraryVersionLinkId: row.libraryVersionLinkId,
        defaultVersionLinkId: row.defaultVersionLinkId,
        revisionId: row.revisionId,
        versionName: row.versionName,
        // Legado dedups on name+author, so two versions of one work need
        // distinguishable names or the second is folded away as a duplicate.
        title: row.versionTitle ?? row.workTitle,
        author: row.versionAuthor ?? row.workAuthor,
        authors: row.versionAuthors ?? row.workAuthors ?? [],
        format: row.format,
        size: row.size,
        coverKey: row.coverKey,
        description: descriptionOverride ?? row.versionDescription ?? row.workDescription,
        wordCount: row.wordCount,
        categoryPath: row.categoryRoot ? [row.categoryRoot, ...(row.categoryLeaf ? [row.categoryLeaf] : [])] : null,
        categoryName: row.categoryLeaf ? `${row.categoryRoot} / ${row.categoryLeaf}` : row.categoryRoot ?? null,
        shelfId: row.shelfId,
        shelfName: row.shelfName ?? null,
        tags: tagNames.get(row.libraryBookId) ?? [],
        // Merged in JS, the same way toCatalogVersion does it: SQLite's
        // json_patch applies one patch at a time, and the layers live in
        // different tables anyway.
        bookmeta: descriptionOverride === null ? bookmeta : { ...bookmeta, description: descriptionOverride },
        fileName: typeof revisionMeta.fileName === 'string' ? revisionMeta.fileName : null,
        kind: row.kind,
        sourceLibraryId: row.sourceLibraryId,
        sourceLibraryBookVersionId: row.sourceLibraryBookVersionId,
        hidden: row.hidden,
        pinnedAt: row.pinnedAt,
        readStatus: joinReadingState ? (row.readStatus as ReadStatus) : null,
        progress: joinReadingState ? row.progress : null,
        lastReadAt: joinReadingState ? row.lastReadAt : null,
        createdAt: row.createdAt,
        updatedAt: row.updatedAt,
        contentUpdatedAt: row.contentUpdatedAt,
        linkUpdatedAt: row.linkUpdatedAt,
      }
    }),
    total,
    page,
    pageSize,
  }
}

/**
 * Publication view of a single version, resolved through the same
 * version-over-work-over-parsed merge and the same visibility rule the listing
 * applies. Null when the caller may not see it, so a detail page can enrich
 * itself without ever widening access. Used by the book source, whose detail
 * route addresses a BookVersion directly.
 */
export async function getLibraryVersionPublication(
  actorId: string,
  bookVersionId: string,
): Promise<Pick<LibraryVersionEntry, 'versionName' | 'title' | 'description' | 'bookmeta' | 'fileName' | 'categoryName' | 'tags'> | null> {
  const db = getDb()
  const candidates = db.select({ libraryId: libraryBookVersions.libraryId })
    .from(libraryBookVersions)
    .where(eq(libraryBookVersions.bookVersionId, bookVersionId)).all()
  for (const candidate of candidates) {
    let manager = false
    try {
      await assertLibraryBrowsable(actorId, candidate.libraryId)
      manager = await isLibraryManager(actorId, candidate.libraryId)
    } catch (err) {
      if (err instanceof AppError) continue
      throw err
    }
    const shared = isSharedLibrary(db, candidate.libraryId)
    const row = db.select({
      versionName: libraryBookVersions.name,
      versionTitle: libraryBookVersions.title,
      versionDescription: libraryBookVersions.description,
      workTitle: libraryBooks.title,
      workDescription: libraryBooks.description,
      status: libraryBookVersions.status,
      libraryBookId: libraryBooks.id,
      categoryRoot: libraryBooks.categoryRoot,
      categoryLeaf: libraryBooks.categoryLeaf,
      // The whole meta blob, read in JS below. Extracting `$.bookmeta` in SQL
      // returned the object's JSON text (json_extract only unquotes scalars) and
      // the spread then produced a char-index object, so every publication field
      // resolved as missing. One subquery now serves both keys.
      // Typed as the raw text a sql fragment yields: it bypasses the column's
      // json mode, so the value is parsed by hand rather than by drizzle.
      revisionMeta: sql<string | null>`(SELECT ${contentRevisions.meta} FROM ${contentRevisions} WHERE ${contentRevisions.bookVersionId} = ${bookVersions.id} ORDER BY ${contentRevisions.revisionNo} DESC LIMIT 1)`,
      workMeta: libraryBooks.meta,
      versionMeta: libraryBookVersions.meta,
    }).from(libraryBookVersions)
      .innerJoin(libraryBooks, eq(libraryBookVersions.libraryBookId, libraryBooks.id))
      .innerJoin(bookVersions, eq(libraryBookVersions.bookVersionId, bookVersions.id))
      .where(and(
        eq(libraryBookVersions.libraryId, candidate.libraryId),
        eq(libraryBookVersions.bookVersionId, bookVersionId),
      )).get()
    if (!row) continue
    // Trash binds every relation here too: the content gates already refuse
    // trashed works, but a direct metadata lookup must not leak them either.
    const trashed = db.select({ deletedAt: libraryBooks.deletedAt }).from(libraryBooks)
      .where(eq(libraryBooks.id, row.libraryBookId)).get()
    if (!trashed || trashed.deletedAt) continue
    // Same asymmetry as the listing: a hidden version and an effectively hidden
    // work are both invisible below manager, and either is enough to refuse.
    if (!manager) {
      if (row.status !== 'published') continue
      const work = db.select({
        id: libraryBooks.id,
        categoryRoot: libraryBooks.categoryRoot,
        categoryLeaf: libraryBooks.categoryLeaf,
        hidden: libraryBooks.hidden,
      }).from(libraryBooks).where(eq(libraryBooks.id, row.libraryBookId)).get()
      if (!work || isWorkEffectivelyHidden(db, candidate.libraryId, work)) continue
    }
    const tagNames = db.select({ name: libraryBookTagValues.name }).from(libraryBookTagValues)
      .where(eq(libraryBookTagValues.libraryBookId, row.libraryBookId))
      .orderBy(libraryBookTagValues.sortOrder, libraryBookTagValues.name)
      .all()
      .map((tag) => tag.name)
    const revisionMeta = (row.revisionMeta ? JSON.parse(row.revisionMeta) : {}) as { bookmeta?: Record<string, unknown>; fileName?: unknown }
    return {
      versionName: row.versionName,
      title: row.versionTitle ?? row.workTitle,
      categoryName: row.categoryLeaf ? `${row.categoryRoot} / ${row.categoryLeaf}` : row.categoryRoot ?? null,
      tags: tagNames,
      description: row.versionDescription ?? row.workDescription,
      // Same version-over-file merge the listing applies.
      bookmeta: resolveBookmeta(shared, revisionMeta.bookmeta, row.workMeta, row.versionMeta),
      fileName: typeof revisionMeta.fileName === 'string' ? revisionMeta.fileName : null,
    }
  }
  return null
}

export async function getCatalogBook(actorId: string, libraryId: string, libraryBookId: string) {
  const db = getDb()
  await assertLibraryBrowsable(actorId, libraryId)
  // One cheap lookup decides whether a version's null cover means "none"
  // (shared) or "inherit the work cover" (private).
  const libraryType = db.select({ type: libraries.type }).from(libraries)
    .where(eq(libraries.id, libraryId)).get()?.type ?? 'private'
  const includeUnlisted = await isLibraryManager(actorId, libraryId)
  const work = getWork(libraryId, libraryBookId)
  // Trash binds every relation in the normal read: trashed works surface only
  // through the owner trash list.
  if (work.deletedAt) throw new AppError('LIBRARY_BOOK_NOT_FOUND', 'Library book not found')
  // Hidden works read as NOT_FOUND for non-managers (same verdict as an
  // unlisted-only work); managers always see them, badged.
  if (!includeUnlisted && isWorkEffectivelyHidden(db, libraryId, work)) {
    throw new AppError('LIBRARY_BOOK_NOT_FOUND', 'Library book not found')
  }
  const links = db.select().from(libraryBookVersions)
    .where(eq(libraryBookVersions.libraryBookId, work.id))
    .orderBy(libraryBookVersions.createdAt, libraryBookVersions.id).all()
  const facts = loadVersionFacts(links.map((link) => link.bookVersionId))
  const collectedVersionIds = getCollectedVersionIds(actorId, links.map((link) => link.bookVersionId))
  const ownsSourceVersionIds = getOwnsSourceVersionIds(actorId, links)
  const maintainableLinkIds = getMaintainableVersionLinkIds(actorId, libraryId, links)
  return toCatalogBook(
    work,
    links.filter((link) => includeUnlisted || link.status === 'published'),
    tagValuesByWork(db, [work.id]).get(work.id) ?? [],
    facts,
    collectedVersionIds,
    ownsSourceVersionIds,
    maintainableLinkIds,
    includeUnlisted,
    undefined,
    libraryType,
  )
}

/**
 * Work-level fields. In a shared catalog the work row is a projection of the
 * default version, so a "work" rename is a rename of that version — anything
 * written straight onto the row would be discarded by the next projection.
 * Private libraries keep the work row as the editable source.
 */
/**
 * Apply one work patch inside the caller's transaction.
 *
 * Split out of `updateCatalogBook` so the catalog editor's single-request save
 * can compose it with version patches and cover writes in one transaction,
 * while the standalone PATCH endpoint keeps behaving exactly as before.
 */
function applyCatalogBookPatch(
  tx: Database,
  args: {
    libraryId: string
    actorId: string
    work: typeof libraryBooks.$inferSelect
    projected: boolean
    patch: CatalogBookUpdateReq
  },
): void {
  const { libraryId, work, projected, patch } = args
  const updates: Partial<typeof libraryBooks.$inferInsert> = { updatedAt: Date.now() }
  // Redirected to the default version when the row is a projection.
  const leadPatch: Partial<typeof libraryBookVersions.$inferInsert> = {}
  const fieldTarget: {
    title?: string | null
    author?: string | null
    authors?: string[] | null
    description?: string | null
  } = projected ? leadPatch : updates
  if (patch.title !== undefined) fieldTarget.title = patch.title
  if (patch.author !== undefined) fieldTarget.author = patch.author
  if (patch.description !== undefined) fieldTarget.description = patch.description
  if (patch.authors !== undefined) {
    // Same mirror rule as the version editor: the list wins, and the scalar
    // follows its first element.
    fieldTarget.authors = patch.authors
    fieldTarget.author = patch.authors[0] ?? ''
  }
  if (patch.hidden !== undefined) updates.hidden = patch.hidden
  if (patch.pinned !== undefined) updates.pinnedAt = patch.pinned ? Date.now() : null
  // Same rule as the scalars above: in a shared catalog the work patch targets
  // the default version, because the work row's meta is nobody's source. A
  // private library keeps editing its own work-level meta.
  if (patch.meta !== undefined) {
    if (projected) leadPatch.meta = patch.meta
    else updates.meta = patch.meta
  }
  if (patch.defaultVersionLinkId !== undefined) {
    // The default must be a version of this work: getVersionLink scopes the
    // lookup to this library and work, so a foreign id reads as NOT_FOUND
    // instead of leaking another work's existence.
    if (patch.defaultVersionLinkId !== null) {
      getVersionLink(libraryId, work.id, patch.defaultVersionLinkId)
    }
    updates.defaultVersionLinkId = patch.defaultVersionLinkId
  }
  // Classification is a value like the title: written with the rest of the
  // patch, never resolved into entities first.
  if (patch.categoryPath !== undefined) {
    const path = normalizeCategoryPath(patch.categoryPath)
    updates.categoryRoot = path?.[0] ?? null
    updates.categoryLeaf = path?.[1] ?? null
  }
  tx.update(libraryBooks).set(updates).where(eq(libraryBooks.id, work.id)).run()
  // Work fields belong to the default version in a shared catalog, so they
  // are written there and then projected back onto the row.
  const wroteLead = Object.keys(leadPatch).length > 0
  if (wroteLead) {
    const lead = resolveLeadLink(tx, libraryId, work.id)
    if (!lead) throw new AppError('LIBRARY_VERSION_NOT_FOUND', 'Library version not found')
    tx.update(libraryBookVersions).set({ ...leadPatch, updatedAt: Date.now() })
      .where(eq(libraryBookVersions.id, lead.id)).run()
  }
  // A new default version changes the lead, so re-project the work row from
  // the (now updated) pointer instead of keeping the old edition's values.
  if (patch.defaultVersionLinkId !== undefined || wroteLead) syncWorkProjection(tx, libraryId, work.id)
  if (patch.tags !== undefined) setWorkTags(tx, work.id, normalizeTagNames(patch.tags))
}

export async function updateCatalogBook(actorId: string, libraryId: string, libraryBookId: string, patch: CatalogBookUpdateReq) {
  const db = getDb()
  await requireLibraryManager(actorId, libraryId)
  const work = getWork(libraryId, libraryBookId)
  const projected = isSharedLibrary(db, libraryId)
  db.transaction((tx) => applyCatalogBookPatch(tx, { libraryId, actorId, work, projected, patch }))
  return getCatalogBook(actorId, libraryId, work.id)
}

export async function updateCatalogBookByVersion(actorId: string, libraryId: string, bookVersionId: string, patch: ExternalWorkPatch) {
  const db = getDb()
  await requireLibraryManager(actorId, libraryId)
  if (patch.shelfId !== undefined) throw new AppError('VALIDATION_ERROR', 'Shelves are only available in private libraries')
  const authors = patch.authors ?? (patch.author === undefined ? undefined : patch.author ? [patch.author] : [])
  return db.transaction((tx) => {
    const work = tx.select({ row: libraryBooks }).from(libraryBookVersions)
      .innerJoin(libraryBooks, eq(libraryBookVersions.libraryBookId, libraryBooks.id))
      .where(and(eq(libraryBookVersions.libraryId, libraryId), eq(libraryBookVersions.bookVersionId, bookVersionId),
        eq(libraryBooks.libraryId, libraryId), isNull(libraryBooks.deletedAt)))
      .get()?.row
    if (!work) throw new AppError('BOOK_NOT_FOUND')
    applyCatalogBookPatch(tx, { libraryId, actorId, work, projected: isSharedLibrary(tx, libraryId), patch: { ...patch, authors } })
    return { libraryId, bookVersionId, libraryBookId: work.id }
  })
}

export async function getCatalogBatchSelection(actorId: string, libraryId: string, ids: string[]): Promise<BatchSelectionItem[]> {
  await requireLibraryManager(actorId, libraryId)
  const db = getDb()
  const uniqueIds = [...new Set(ids)]
  const works = db.select().from(libraryBooks)
    .where(and(eq(libraryBooks.libraryId, libraryId), inArray(libraryBooks.id, uniqueIds))).all()
  if (works.length !== uniqueIds.length) throw new AppError('LIBRARY_BOOK_NOT_FOUND')
  const links = db.select({
    id: libraryBookVersions.id,
    libraryBookId: libraryBookVersions.libraryBookId,
    bookVersionId: libraryBookVersions.bookVersionId,
    title: libraryBookVersions.title,
    createdAt: libraryBookVersions.createdAt,
  }).from(libraryBookVersions)
    .where(inArray(libraryBookVersions.libraryBookId, uniqueIds))
    .orderBy(libraryBookVersions.createdAt, libraryBookVersions.id).all()
  const versionFacts = loadVersionFacts(links.map((link) => link.bookVersionId))
  const versionCounts = new Map<string, number>()
  for (const link of links) versionCounts.set(link.libraryBookId, (versionCounts.get(link.libraryBookId) ?? 0) + 1)
  const tagsByWork = tagValuesByWork(db, uniqueIds)
  const linksByWork = new Map<string, typeof links>()
  for (const link of links) {
    const rows = linksByWork.get(link.libraryBookId) ?? []
    rows.push(link)
    linksByWork.set(link.libraryBookId, rows)
  }
  const byId = new Map(works.map((work) => {
    const defaultLinkId = work.defaultVersionLinkId
    const selectedLink = (linksByWork.get(work.id) ?? []).find((link) => link.id === defaultLinkId)
      ?? linksByWork.get(work.id)?.[0]
    const version = selectedLink ? versionFacts.versions.get(selectedLink.bookVersionId) : undefined
    return [work.id, {
    id: work.id,
    bookVersionId: selectedLink?.bookVersionId ?? '',
    title: selectedLink?.title ?? work.title,
    format: version?.format ?? 'epub',
    categoryPath: work.categoryRoot ? [work.categoryRoot, ...(work.categoryLeaf ? [work.categoryLeaf] : [])] : null,
    shelfId: work.shelfId,
    tags: tagsByWork.get(work.id) ?? [],
    hidden: work.hidden,
    pinnedAt: work.pinnedAt,
    versionCount: versionCounts.get(work.id) ?? 0,
  }] as const
  }))
  return ids.map((id) => byId.get(id)!).filter(Boolean)
}

export async function organizeCatalogBatch(actorId: string, libraryId: string, input: BatchOrganizeReq) {
  await requireLibraryManager(actorId, libraryId)
  const db = getDb()
  const ids = [...new Set(input.ids)]
  const works = db.select({ id: libraryBooks.id }).from(libraryBooks)
    .where(and(eq(libraryBooks.libraryId, libraryId), inArray(libraryBooks.id, ids))).all()
  if (works.length !== ids.length) throw new AppError('LIBRARY_BOOK_NOT_FOUND')
  const libraryType = db.select({ type: libraries.type }).from(libraries).where(eq(libraries.id, libraryId)).get()?.type
  if (input.shelfId !== undefined && libraryType !== 'private') throw new AppError('VALIDATION_ERROR', 'Shelves are only available in private libraries')
  if (input.shelfId && !db.select({ id: shelves.id }).from(shelves)
    .where(and(eq(shelves.id, input.shelfId), eq(shelves.libraryId, libraryId))).get()) throw new AppError('SHELF_NOT_FOUND')
  const addTags = normalizeTagNames(input.addTags)
  const removeTags = normalizeTagNames(input.removeTags)
  if (addTags.some((name) => removeTags.includes(name))) throw new AppError('VALIDATION_ERROR', 'Conflicting tag changes')
  const now = Date.now()
  db.transaction((tx) => {
    const touchedShelfIds = new Set<string>()
    const existing = tx.select({ id: libraryBooks.id, shelfId: libraryBooks.shelfId }).from(libraryBooks)
      .where(inArray(libraryBooks.id, ids)).all()
    if (input.shelfId !== undefined || input.categoryPath !== undefined) {
      const updates: Partial<typeof libraryBooks.$inferInsert> = { updatedAt: now }
      if (input.shelfId !== undefined) {
        updates.shelfId = input.shelfId
        for (const row of existing) if (row.shelfId) touchedShelfIds.add(row.shelfId)
        if (input.shelfId) touchedShelfIds.add(input.shelfId)
      }
      if (input.categoryPath !== undefined) {
        const path = normalizeCategoryPath(input.categoryPath)
        updates.categoryRoot = path?.[0] ?? null
        updates.categoryLeaf = path?.[1] ?? null
      }
      tx.update(libraryBooks).set(updates).where(inArray(libraryBooks.id, ids)).run()
    }
    for (const name of removeTags) tx.delete(libraryBookTagValues)
      .where(and(inArray(libraryBookTagValues.libraryBookId, ids), eq(libraryBookTagValues.name, name))).run()
    for (const name of addTags) {
      tx.insert(libraryBookTagValues)
        .values(ids.map((libraryBookId) => ({ id: createId('btv'), libraryBookId, name })))
        .onConflictDoNothing().run()
    }
    for (const shelfId of touchedShelfIds) tx.update(shelves).set({ updatedAt: now }).where(eq(shelves.id, shelfId)).run()
  })
  return { count: ids.length }
}

/**
 * Legacy work-cover endpoints, kept for API compatibility. In shared catalogs
 * the work row is only a projection, so "the work's cover" means the default
 * version's cover and these write the lead link (anything else would be
 * discarded by the next projection). Private libraries still own the work
 * cover, and versions with a null coverKey inherit it there.
 * Manager-only like every other catalog write; mirrors the private-book cover
 * flow (5MB cap, content-hash key, derived thumbnail).
 */
export async function updateCatalogBookCover(actorId: string, libraryId: string, libraryBookId: string, file: File) {
  const db = getDb()
  await requireLibraryManager(actorId, libraryId)
  const work = getWork(libraryId, libraryBookId)
  const projected = isSharedLibrary(db, libraryId)
  const lead = projected ? resolveLeadLink(db, libraryId, libraryBookId) : undefined
  if (projected && !lead) throw new AppError('LIBRARY_VERSION_NOT_FOUND', 'Library version not found')
  const buffer = Buffer.from(await file.arrayBuffer())
  if (buffer.length > 5 * 1024 * 1024) throw new AppError('UPLOAD_TOO_LARGE')
  const ext = detectImageExtension(buffer)
  if (!ext) throw new AppError('UNSUPPORTED_FORMAT', 'Cover must be a PNG, JPEG, GIF, SVG or WebP image')
  const storage = getStorage()
  const coverKey = blobKey(sha256(buffer), `.cover.${ext}`)
  await storage.put(coverKey, buffer)
  const thumb = await generateCoverThumbnail(buffer, ext)
  if (thumb) {
    await storage.put(coverThumbnailKey(coverKey), thumb)
  }
  const now = Date.now()
  try {
    db.transaction((tx) => {
      tx.insert(blobs).values({ key: coverKey, size: buffer.length, kind: 'cover', createdAt: now }).onConflictDoNothing().run()
      if (projected && lead) {
        tx.update(libraryBookVersions).set({ coverKey, updatedAt: now })
          .where(eq(libraryBookVersions.id, lead.id)).run()
        syncWorkProjection(tx, libraryId, libraryBookId)
      } else {
        tx.update(libraryBooks).set({ coverKey, updatedAt: now }).where(eq(libraryBooks.id, work.id)).run()
      }
    })
  } catch (err) {
    for (const key of [coverKey, ...coverVariantKeys(coverKey)]) {
      if (await storage.exists(key)) await storage.delete(key)
    }
    throw err
  }
  return getCatalogBook(actorId, libraryId, work.id)
}

export async function removeCatalogBookCover(actorId: string, libraryId: string, libraryBookId: string) {
  const db = getDb()
  await requireLibraryManager(actorId, libraryId)
  const work = getWork(libraryId, libraryBookId)
  if (isSharedLibrary(db, libraryId)) {
    const lead = resolveLeadLink(db, libraryId, libraryBookId)
    if (!lead) throw new AppError('LIBRARY_VERSION_NOT_FOUND', 'Library version not found')
    db.transaction((tx) => {
      tx.update(libraryBookVersions).set({ coverKey: null, updatedAt: Date.now() })
        .where(eq(libraryBookVersions.id, lead.id)).run()
      syncWorkProjection(tx, libraryId, libraryBookId)
    })
    return getCatalogBook(actorId, libraryId, work.id)
  }
  db.update(libraryBooks).set({ coverKey: null, updatedAt: Date.now() }).where(eq(libraryBooks.id, work.id)).run()
  return getCatalogBook(actorId, libraryId, work.id)
}

/**
 * Version-level management (5.3/5.4): overrides and publish state. A null
 * override still falls back onto the work row, which shared catalogs keep as a
 * projection of the default version rather than a second editable default;
 * editors therefore write explicit values instead of a "follow work" action.
 * A version is always addressable inside its own library only.
 */
/**
 * Apply one version patch to its row. The caller owns the transaction and the
 * work-projection refresh, because the editor save writes several versions at
 * once and only needs one refresh at the end.
 */
function applyCatalogVersionPatch(
  tx: Database,
  link: typeof libraryBookVersions.$inferSelect,
  patch: CatalogVersionUpdateReq,
) {
  const updates: Partial<typeof libraryBookVersions.$inferInsert> = { updatedAt: Date.now() }
  if (patch.name !== undefined) updates.name = patch.name
  if (patch.title !== undefined) updates.title = patch.title
  if (patch.author !== undefined || patch.authors !== undefined) {
    // Version overrides follow the same mirror rule as works: an explicit
    // authors list wins, otherwise a lone author becomes one element, and
    // null clears the override back to inheritance.
    if (patch.authors === null || (patch.authors === undefined && patch.author === null)) {
      updates.author = null
      updates.authors = null
    } else {
      const normalized = normalizeAuthors({
        author: patch.author === null ? undefined : patch.author,
        authors: patch.authors === null ? undefined : patch.authors,
      })
      updates.author = normalized.author
      updates.authors = normalized.authors
    }
  }
  if (patch.description !== undefined) updates.description = patch.description
  if (patch.status !== undefined) updates.status = patch.status
  // Version meta replaces wholesale; an editor writes null for a cleared
  // publication field so it masks the lower layers instead of inheriting them.
  if (patch.meta !== undefined) updates.meta = patch.meta ?? {}
  tx.update(libraryBookVersions).set(updates).where(eq(libraryBookVersions.id, link.id)).run()
}

export async function updateCatalogVersion(
  actorId: string,
  libraryId: string,
  libraryBookId: string,
  versionLinkId: string,
  patch: CatalogVersionUpdateReq,
) {
  const db = getDb()
  await requireLibraryManager(actorId, libraryId)
  // getVersionLink already scopes the lookup to this library and work, so it
  // also proves the work exists here; no separate work read is needed now that
  // a version patch no longer writes the work row.
  const link = getVersionLink(libraryId, libraryBookId, versionLinkId)
  db.transaction((tx) => {
    applyCatalogVersionPatch(tx, link, patch)
    syncWorkProjection(tx, libraryId, libraryBookId)
  })
  const book = await getCatalogBook(actorId, libraryId, libraryBookId)
  const updated = book.versions.find((v) => v.id === link.id)
  if (!updated) throw new AppError('LIBRARY_VERSION_NOT_FOUND', 'Library version not found')
  return updated
}

/**
 * Version cover management: a version with its own coverKey is a distinct
 * edition on the shelf; clearing it reveals the work cover. Manager-only like
 * every other catalog write; mirrors the work-cover flow (5MB cap,
 * content-hash key, derived thumbnail).
 */
export async function updateCatalogVersionCover(
  actorId: string,
  libraryId: string,
  libraryBookId: string,
  versionLinkId: string,
  file: File,
) {
  const db = getDb()
  await requireLibraryManager(actorId, libraryId)
  getWork(libraryId, libraryBookId)
  const link = getVersionLink(libraryId, libraryBookId, versionLinkId)
  const buffer = Buffer.from(await file.arrayBuffer())
  if (buffer.length > 5 * 1024 * 1024) throw new AppError('UPLOAD_TOO_LARGE')
  const ext = detectImageExtension(buffer)
  if (!ext) throw new AppError('UNSUPPORTED_FORMAT', 'Cover must be a PNG, JPEG, GIF, SVG or WebP image')
  const storage = getStorage()
  const coverKey = blobKey(sha256(buffer), `.cover.${ext}`)
  await storage.put(coverKey, buffer)
  const thumb = await generateCoverThumbnail(buffer, ext)
  if (thumb) {
    await storage.put(coverThumbnailKey(coverKey), thumb)
  }
  const now = Date.now()
  try {
    db.transaction((tx) => {
      tx.insert(blobs).values({ key: coverKey, size: buffer.length, kind: 'cover', createdAt: now }).onConflictDoNothing().run()
      tx.update(libraryBookVersions).set({ coverKey, updatedAt: now }).where(eq(libraryBookVersions.id, link.id)).run()
      syncWorkProjection(tx, libraryId, libraryBookId)
    })
  } catch (err) {
    for (const key of [coverKey, ...coverVariantKeys(coverKey)]) {
      if (await storage.exists(key)) await storage.delete(key)
    }
    throw err
  }
  const book = await getCatalogBook(actorId, libraryId, libraryBookId)
  const updated = book.versions.find((v) => v.id === link.id)
  if (!updated) throw new AppError('LIBRARY_VERSION_NOT_FOUND', 'Library version not found')
  return updated
}

export async function removeCatalogVersionCover(
  actorId: string,
  libraryId: string,
  libraryBookId: string,
  versionLinkId: string,
) {
  const db = getDb()
  await requireLibraryManager(actorId, libraryId)
  getWork(libraryId, libraryBookId)
  const link = getVersionLink(libraryId, libraryBookId, versionLinkId)
  db.transaction((tx) => {
    tx.update(libraryBookVersions).set({ coverKey: null, updatedAt: Date.now() })
      .where(eq(libraryBookVersions.id, link.id)).run()
    // No special case: the projection copies the lead, so clearing the lead's
    // cover clears the work cover and clearing any other version's cover
    // leaves it alone. Request order against a default-version switch is
    // therefore irrelevant.
    syncWorkProjection(tx, libraryId, libraryBookId)
  })
  const book = await getCatalogBook(actorId, libraryId, libraryBookId)
  const updated = book.versions.find((v) => v.id === link.id)
  if (!updated) throw new AppError('LIBRARY_VERSION_NOT_FOUND', 'Library version not found')
  return updated
}

/** Work columns a catalog save can write, in restore order. */
const SAVE_WORK_COLUMNS = [
  'title', 'author', 'authors', 'description', 'meta', 'categoryRoot', 'categoryLeaf', 'hidden', 'pinnedAt', 'coverKey', 'defaultVersionLinkId',
] as const

/** Version columns a catalog save can write, in restore order. */
const SAVE_VERSION_COLUMNS = ['name', 'title', 'author', 'authors', 'description', 'coverKey', 'meta', 'status'] as const

type SaveWorkColumn = typeof SAVE_WORK_COLUMNS[number]
type SaveVersionColumn = typeof SAVE_VERSION_COLUMNS[number]

function readWorkSaveState(reader: Pick<ReturnType<typeof getDb>, 'select'>, libraryBookId: string) {
  return reader.select({
    title: libraryBooks.title,
    author: libraryBooks.author,
    authors: libraryBooks.authors,
    description: libraryBooks.description,
    meta: libraryBooks.meta,
    categoryRoot: libraryBooks.categoryRoot,
    categoryLeaf: libraryBooks.categoryLeaf,
    hidden: libraryBooks.hidden,
    pinnedAt: libraryBooks.pinnedAt,
    coverKey: libraryBooks.coverKey,
    defaultVersionLinkId: libraryBooks.defaultVersionLinkId,
  }).from(libraryBooks).where(eq(libraryBooks.id, libraryBookId)).get()
}

function readVersionSaveState(reader: Pick<ReturnType<typeof getDb>, 'select'>, linkId: string) {
  return reader.select({
    name: libraryBookVersions.name,
    title: libraryBookVersions.title,
    author: libraryBookVersions.author,
    authors: libraryBookVersions.authors,
    description: libraryBookVersions.description,
    coverKey: libraryBookVersions.coverKey,
    meta: libraryBookVersions.meta,
    status: libraryBookVersions.status,
  }).from(libraryBookVersions).where(eq(libraryBookVersions.id, linkId)).get()
}

async function stageCoverBlob(file: File) {
  const buffer = Buffer.from(await file.arrayBuffer())
  if (buffer.length > 5 * 1024 * 1024) throw new AppError('UPLOAD_TOO_LARGE')
  const ext = detectImageExtension(buffer)
  if (!ext) throw new AppError('UNSUPPORTED_FORMAT', 'Cover must be a PNG, JPEG, GIF, SVG or WebP image')
  const storage = getStorage()
  const coverKey = blobKey(sha256(buffer), `.cover.${ext}`)
  await storage.put(coverKey, buffer)
  const thumb = await generateCoverThumbnail(buffer, ext)
  if (thumb) await storage.put(coverThumbnailKey(coverKey), thumb)
  return { coverKey, size: buffer.length }
}

async function discardStagedCover(coverKey: string) {
  const db = getDb()
  const storage = getStorage()
  for (const key of [coverKey, ...coverVariantKeys(coverKey)]) {
    if (db.select({ key: blobs.key }).from(blobs).where(eq(blobs.key, key)).get()) continue
    if (await storage.exists(key)) await storage.delete(key)
  }
}

/**
 * One catalog-editor save: work metadata, classification, every version patch
 * and every cover in a single transaction behind a single undo receipt.
 *
 * The dialog used to fan out into a work PATCH plus one PATCH and one cover
 * call per version. Nothing there was undoable, and once receipts existed they
 * would have cancelled each other out anyway (only a user's newest receipt
 * survives), so "undo my edit" could never have described the whole save.
 *
 * Tag names arrive with the save for the same reason as the private editor: an
 * abandoned dialog must not leave tag rows behind.
 */
export async function saveCatalogWork(
  actorId: string,
  libraryId: string,
  libraryBookId: string,
  input: CatalogWorkSaveReq,
  files: Record<string, File>,
  undo?: { token?: string },
) {
  const db = getDb()
  await requireLibraryManager(actorId, libraryId)
  const work = getWork(libraryId, libraryBookId)
  const projected = isSharedLibrary(db, libraryId)
  const workPatch: CatalogBookUpdateReq = input.work ?? {}
  const items = input.versions ?? []
  // Resolve every version up front: a foreign id must fail before anything is
  // written or any cover blob is staged.
  const targets = items.map((item) => ({ item, link: getVersionLink(libraryId, libraryBookId, item.id) }))
  if (new Set(targets.map((target) => target.link.id)).size !== targets.length) {
    throw new AppError('VALIDATION_ERROR', 'A version appears twice in one save')
  }

  const stagedCovers = new Map<string, { coverKey: string; size: number }>()
  for (const { item } of targets) {
    if (item.cover !== 'replace') continue
    const file = files[`cover:${item.id}`]
    if (!file) throw new AppError('VALIDATION_ERROR', 'Cover file is required')
    stagedCovers.set(item.id, await stageCoverBlob(file))
  }

  const beforeWork = readWorkSaveState(db, libraryBookId)
  if (!beforeWork) throw new AppError('LIBRARY_BOOK_NOT_FOUND', 'Library book not found')
  const beforeVersions = targets.map(({ link }) => ({ id: link.id, state: readVersionSaveState(db, link.id) }))
  const beforeTags = db.select({ name: libraryBookTagValues.name }).from(libraryBookTagValues)
    .where(eq(libraryBookTagValues.libraryBookId, libraryBookId))
    .orderBy(libraryBookTagValues.sortOrder, libraryBookTagValues.name).all().map((row) => row.name)
  const now = Date.now()

  try {
    db.transaction((tx) => {
      if (Object.keys(workPatch).length > 0) {
        applyCatalogBookPatch(tx, { libraryId, actorId, work, projected, patch: workPatch })
      }
      for (const { item, link } of targets) {
        if (item.patch) applyCatalogVersionPatch(tx, link, item.patch)
        const staged = stagedCovers.get(item.id)
        if (staged) {
          tx.update(libraryBookVersions).set({ coverKey: staged.coverKey, updatedAt: now })
            .where(eq(libraryBookVersions.id, link.id)).run()
          tx.insert(blobs).values({ key: staged.coverKey, size: staged.size, kind: 'cover', createdAt: now }).onConflictDoNothing().run()
        } else if (item.cover === 'remove') {
          tx.update(libraryBookVersions).set({ coverKey: null, updatedAt: now })
            .where(eq(libraryBookVersions.id, link.id)).run()
        }
      }
      // Version edits move the projection when they touch the lead version, so
      // the refresh has to run after the last version write, not in the middle.
      if (targets.length > 0) syncWorkProjection(tx, libraryId, libraryBookId)
    })
  } catch (error) {
    for (const staged of stagedCovers.values()) await discardStagedCover(staged.coverKey)
    throw error
  }

  const afterWork = readWorkSaveState(db, libraryBookId)
  const afterVersions = targets.map(({ link }) => ({ id: link.id, state: readVersionSaveState(db, link.id) }))
  const afterTags = db.select({ name: libraryBookTagValues.name }).from(libraryBookTagValues)
    .where(eq(libraryBookTagValues.libraryBookId, libraryBookId))
    .orderBy(libraryBookTagValues.sortOrder, libraryBookTagValues.name).all().map((row) => row.name)
  const changedWorkColumns = SAVE_WORK_COLUMNS.filter((column) => !sameSnapshotValue(beforeWork[column], afterWork?.[column]))
  const changedVersions = beforeVersions
    .map((before) => {
      const after = afterVersions.find((candidate) => candidate.id === before.id)?.state
      const columns = SAVE_VERSION_COLUMNS.filter((column) => !sameSnapshotValue(before.state?.[column], after?.[column]))
      return { id: before.id, columns, before: before.state, after }
    })
    .filter((entry) => entry.columns.length > 0)
  const tagsChanged = beforeTags.length !== afterTags.length || beforeTags.some((name) => !afterTags.includes(name))

  if (undo && (changedWorkColumns.length > 0 || changedVersions.length > 0 || tagsChanged)) {
    undo.token = issueUndoReceipt(actorId, () => db.transaction((tx) => {
      const currentWork = readWorkSaveState(tx, libraryBookId)
      if (!currentWork) throw new AppError('UNDO_CONFLICT', 'The work no longer exists')
      for (const column of changedWorkColumns) {
        if (!sameSnapshotValue(currentWork[column as SaveWorkColumn], afterWork?.[column as SaveWorkColumn])) {
          throw new AppError('UNDO_CONFLICT', 'The work was edited after this save')
        }
      }
      for (const version of changedVersions) {
        const current = readVersionSaveState(tx, version.id)
        if (!current) throw new AppError('UNDO_CONFLICT', 'A version was removed after this save')
        for (const column of version.columns) {
          if (!sameSnapshotValue(current[column as SaveVersionColumn], version.after?.[column as SaveVersionColumn])) {
            throw new AppError('UNDO_CONFLICT', 'A version was edited after this save')
          }
        }
      }
      if (tagsChanged) {
        const currentTags = tx.select({ name: libraryBookTagValues.name }).from(libraryBookTagValues)
          .where(eq(libraryBookTagValues.libraryBookId, libraryBookId))
          .orderBy(libraryBookTagValues.sortOrder, libraryBookTagValues.name).all().map((row) => row.name)
        const sameSet = currentTags.length === afterTags.length && currentTags.every((name) => afterTags.includes(name))
        if (!sameSet) throw new AppError('UNDO_CONFLICT', 'The work tags changed after this save')
      }
      if (changedWorkColumns.length > 0) {
        tx.update(libraryBooks).set({
          ...Object.fromEntries(changedWorkColumns.map((column) => [column, beforeWork[column as SaveWorkColumn]])),
          updatedAt: Date.now(),
        }).where(eq(libraryBooks.id, libraryBookId)).run()
      }
      for (const version of changedVersions) {
        tx.update(libraryBookVersions).set({
          ...Object.fromEntries(version.columns.map((column) => [column, version.before?.[column as SaveVersionColumn]])),
          updatedAt: Date.now(),
        }).where(eq(libraryBookVersions.id, version.id)).run()
      }
      if (tagsChanged) setWorkTags(tx, libraryBookId, beforeTags)
      // Restoring the row is not enough in a shared catalog: the work row is a
      // projection of the default version, so put it back through the same
      // one-way copy the save used instead of reconstructing it by hand.
      if (changedWorkColumns.length > 0 || changedVersions.length > 0) {
        syncWorkProjection(tx, libraryId, libraryBookId)
      }
    }))
  }

  return getCatalogBook(actorId, libraryId, libraryBookId)
}

function getVersionLink(libraryId: string, libraryBookId: string, versionLinkId: string) {
  const db = getDb()
  const link = db.select().from(libraryBookVersions)
    .where(and(
      eq(libraryBookVersions.id, versionLinkId),
      eq(libraryBookVersions.libraryId, libraryId),
      eq(libraryBookVersions.libraryBookId, libraryBookId),
    )).get()
  if (!link) throw new AppError('LIBRARY_VERSION_NOT_FOUND', 'Library version not found')
  return link
}

/**
 * Grouping hints (5.2). The catalog never groups on its own: this only ranks
 * works the admin may attach the new version to. Ranking is deliberately plain
 * — normalized title equality, then containment, then a shared author — because
 * global work recognition is explicitly out of scope.
 */
export async function findSimilarWorks(
  actorId: string,
  libraryId: string,
  query: { title: string; author?: string; excludeLibraryBookId?: string; limit?: number },
) {
  const db = getDb()
  await assertLibraryBrowsable(actorId, libraryId)
  const title = normalizeHint(query.title)
  const author = normalizeHint(query.author ?? '')
  const candidates = db.select().from(libraryBooks)
    .where(and(eq(libraryBooks.libraryId, libraryId), isNull(libraryBooks.deletedAt))).all()
    .filter((work) => work.id !== query.excludeLibraryBookId)
    .map((work) => {
      const workTitle = normalizeHint(work.title)
      const workAuthor = normalizeHint(work.author)
      let score = 0
      if (title && workTitle === title) score = 3
      else if (title && (workTitle.includes(title) || title.includes(workTitle))) score = 2
      if (author && workAuthor && workAuthor === author) score = Math.max(score, 1)
      return { work, score }
    })
    .filter((row) => row.score > 0)
    // Title matches first, then newest; the id keeps the order deterministic.
    .sort((a, b) => b.score - a.score || b.work.updatedAt - a.work.updatedAt || a.work.id.localeCompare(b.work.id))
    .slice(0, query.limit ?? 5)
  const links = candidates.length === 0 ? [] : db.select().from(libraryBookVersions)
    .where(inArray(libraryBookVersions.libraryBookId, candidates.map((c) => c.work.id))).all()
  const facts = loadVersionFacts([...new Set(links.map((link) => link.bookVersionId))])
  const collectedVersionIds = getCollectedVersionIds(actorId, [...new Set(links.map((link) => link.bookVersionId))])
  const ownsSourceVersionIds = getOwnsSourceVersionIds(actorId, links)
  const maintainableLinkIds = getMaintainableVersionLinkIds(actorId, libraryId, links)
  const includeUnlisted = await isLibraryManager(actorId, libraryId)
  const libraryType = db.select({ type: libraries.type }).from(libraries)
    .where(eq(libraries.id, libraryId)).get()?.type ?? 'private'
  const visibleLinks = (workId: string) => links.filter(
    (link) => link.libraryBookId === workId && (includeUnlisted || link.status === 'published'),
  )
  return candidates
    // Hidden works read as NOT_FOUND for non-managers — the same verdict as
    // the detail gate. Without this, a hidden work with published versions
    // would leak its title and description through suggestions.
    .filter(({ work }) => (includeUnlisted || visibleLinks(work.id).length > 0)
      && (includeUnlisted || !isWorkEffectivelyHidden(db, libraryId, work)))
    .map(({ work, score }) => ({
      ...toCatalogBook(work, visibleLinks(work.id), [], facts, collectedVersionIds, ownsSourceVersionIds, maintainableLinkIds, includeUnlisted, undefined, libraryType),
      matchScore: score,
    }))
}

function normalizeHint(value: string): string {
  return value.trim().toLowerCase().replace(/\s+/g, ' ')
}

/**
 * Version move (5.5): re-grouping after a mistake. Only the aggregate changes —
 * the BookVersion, its revisions, its blob and every User x BookVersion row
 * keep their ids. A move that would leave the source work without any version
 * is refused, because a work with no version is not a valid state.
 */
export async function moveCatalogVersion(
  actorId: string,
  libraryId: string,
  libraryBookId: string,
  versionLinkId: string,
  targetLibraryBookId: string,
) {
  const db = getDb()
  await requireLibraryManager(actorId, libraryId)
  getWork(libraryId, libraryBookId)
  const link = getVersionLink(libraryId, libraryBookId, versionLinkId)
  if (link.libraryBookId === targetLibraryBookId) {
    throw new AppError('VALIDATION_ERROR', 'Version already belongs to this work')
  }
  getWork(libraryId, targetLibraryBookId)
  const siblings = db.select({ id: libraryBookVersions.id }).from(libraryBookVersions)
    .where(eq(libraryBookVersions.libraryBookId, libraryBookId)).all()
  if (siblings.length <= 1) {
    throw new AppError('VALIDATION_ERROR', 'Move would leave the work without a version; delete it instead')
  }
  db.transaction((tx) => {
    tx.update(libraryBookVersions)
      .set({ libraryBookId: targetLibraryBookId, updatedAt: Date.now() })
      .where(eq(libraryBookVersions.id, link.id)).run()
    tx.update(libraryBooks).set({ updatedAt: Date.now() }).where(eq(libraryBooks.id, targetLibraryBookId)).run()
    // Both works' version sets changed, so either may have a new lead.
    syncWorkProjection(tx, libraryId, libraryBookId)
    syncWorkProjection(tx, libraryId, targetLibraryBookId)
  })
  return getCatalogBook(actorId, libraryId, targetLibraryBookId)
}

/**
 * Version delete (5.6). Removing the last version removes the work with it, in
 * one transaction, so a work without versions never becomes a lasting state.
 * The BookVersion itself only goes when no other library still lists it, and
 * the blob only when nothing references the file — other libraries' B rows
 * point at the source by plain text, so a deleted source keeps its provenance
 * and simply becomes unreadable.
 */
/**
 * Undo receipt for a shared-library work trash. Restore replays the owner
 * restore for the actor's own trash event within the receipt TTL: the actor
 * must still be owner/admin (a narrow exception to owner-only restore, scoped
 * to the exact recorded trash), and the work must still carry exactly that
 * trash timestamp. Anything else (hard-deleted, owner restored or re-trashed,
 * actor demoted) is a conflict or a permission failure.
 */
function issueSharedTrashUndo(libraryId: string, libraryBookId: string, actorId: string, trashedAt: number): string {
  return issueUndoReceipt(actorId, async () => {
    await requireLibraryManager(actorId, libraryId)
    const db = getDb()
    const current = db.select().from(libraryBooks)
      .where(and(eq(libraryBooks.id, libraryBookId), eq(libraryBooks.libraryId, libraryId))).get()
    if (!current || current.deletedAt !== trashedAt) {
      throw new AppError('UNDO_CONFLICT', 'The work changed after it was moved to trash')
    }
    const now = Date.now()
    db.transaction((tx) => {
      recordActivityEvent(tx, {
        idempotencyKey: `work.restored:${libraryBookId}:${trashedAt}`,
        eventType: 'work.restored', audience: 'manager', libraryId, actorUserId: actorId,
        targetKind: 'work', targetId: libraryBookId, workId: libraryBookId,
        occurredAt: now, snapshotWorkTitle: current.title,
      })
      tx.update(libraryBooks).set({ deletedAt: null, updatedAt: now }).where(eq(libraryBooks.id, libraryBookId)).run()
    })
  })
}

export async function deleteCatalogBook(actorId: string, libraryId: string, libraryBookId: string, undo?: { token?: string }) {
  const { library } = await requireLibraryManager(actorId, libraryId)
  // While the trash switch is on, manager deletes only move the work into the
  // owner trash; while off, they hard-delete directly.
  const db = getDb()
  const work = getWork(libraryId, libraryBookId)
  const links = db.select().from(libraryBookVersions)
    .where(and(eq(libraryBookVersions.libraryId, libraryId), eq(libraryBookVersions.libraryBookId, libraryBookId))).all()
  if (isLibraryTrashEnabled(library)) {
    if (work.deletedAt) throw new AppError('LIBRARY_BOOK_NOT_FOUND', 'Library book not found')
    const now = Date.now()
    db.transaction((tx) => {
      recordActivityEvent(tx, {
        idempotencyKey: `work.trashed:${libraryBookId}:${now}`,
        eventType: 'work.trashed', audience: 'manager', libraryId, actorUserId: actorId,
        targetKind: 'work', targetId: libraryBookId, workId: libraryBookId,
        occurredAt: now, snapshotWorkTitle: work.title,
      })
      tx.update(libraryBooks).set({ deletedAt: now, updatedAt: now }).where(eq(libraryBooks.id, libraryBookId)).run()
    })
    if (undo) undo.token = issueSharedTrashUndo(libraryId, libraryBookId, actorId, now)
    return { id: libraryBookId, versionCount: links.length, trashed: true as const }
  }
  const orphanedVersionIds: string[] = []
  db.transaction((tx) => {
    recordActivityEvent(tx, {
      idempotencyKey: `work.deleted:${libraryBookId}`,
      eventType: 'work.deleted', audience: 'manager', libraryId, actorUserId: actorId,
      targetKind: 'work', targetId: libraryBookId, workId: libraryBookId,
      occurredAt: Date.now(), snapshotWorkTitle: work.title,
    })
    tx.delete(libraryBookVersions).where(eq(libraryBookVersions.libraryBookId, libraryBookId)).run()
    tx.delete(libraryBooks).where(eq(libraryBooks.id, libraryBookId)).run()
    for (const link of links) {
      const stillListed = tx.select({ id: libraryBookVersions.id }).from(libraryBookVersions)
        .where(eq(libraryBookVersions.bookVersionId, link.bookVersionId)).get()
      if (!stillListed) orphanedVersionIds.push(link.bookVersionId)
    }
  })
  const coverKeys = [work.coverKey, ...links.map((link) => link.coverKey)]
    .filter((key): key is string => key !== null)
  await deleteOrphanedBookVersions([...new Set(orphanedVersionIds)], { coverKeys: [...new Set(coverKeys)] })
  return { id: libraryBookId, versionCount: links.length, trashed: false as const }
}

/** Owner-only: restore one trashed work. */
export async function restoreCatalogBook(actorId: string, libraryId: string, libraryBookId: string) {
  await requireLibraryOwner(actorId, libraryId)
  const db = getDb()
  const work = getWork(libraryId, libraryBookId)
  if (!work.deletedAt) throw new AppError('LIBRARY_BOOK_NOT_FOUND', 'Library book not found')
  const now = Date.now()
  db.transaction((tx) => {
    recordActivityEvent(tx, {
      idempotencyKey: `work.restored:${libraryBookId}:${work.deletedAt}`,
      eventType: 'work.restored', audience: 'manager', libraryId, actorUserId: actorId,
      targetKind: 'work', targetId: libraryBookId, workId: libraryBookId,
      occurredAt: now, snapshotWorkTitle: work.title,
    })
    tx.update(libraryBooks).set({ deletedAt: null, updatedAt: now }).where(eq(libraryBooks.id, libraryBookId)).run()
  })
  return { id: libraryBookId }
}

async function hardDeleteCatalogWork(
  libraryId: string,
  libraryBookId: string,
  actorUserId: string | null,
  operationId?: string,
): Promise<boolean> {
  const db = getDb()
  const work = db.select().from(libraryBooks)
    .where(and(eq(libraryBooks.id, libraryBookId), eq(libraryBooks.libraryId, libraryId))).get()
  if (!work) return false
  const links = db.select().from(libraryBookVersions)
    .where(and(eq(libraryBookVersions.libraryId, libraryId), eq(libraryBookVersions.libraryBookId, libraryBookId))).all()
  const orphanedVersionIds: string[] = []
  const now = Date.now()
  db.transaction((tx) => {
    recordActivityEvent(tx, {
      idempotencyKey: `work.deleted:${libraryBookId}`,
      eventType: 'work.deleted', audience: 'manager', libraryId, actorUserId, operationId,
      targetKind: 'work', targetId: libraryBookId, workId: libraryBookId,
      occurredAt: now, snapshotWorkTitle: work.title,
    })
    tx.delete(libraryBookVersions).where(eq(libraryBookVersions.libraryBookId, libraryBookId)).run()
    tx.delete(libraryBooks).where(eq(libraryBooks.id, libraryBookId)).run()
    for (const link of links) {
      const stillListed = tx.select({ id: libraryBookVersions.id }).from(libraryBookVersions)
        .where(eq(libraryBookVersions.bookVersionId, link.bookVersionId)).get()
      if (!stillListed) orphanedVersionIds.push(link.bookVersionId)
    }
  })
  const coverKeys = [work.coverKey, ...links.map((link) => link.coverKey)]
    .filter((key): key is string => key !== null)
  await deleteOrphanedBookVersions([...new Set(orphanedVersionIds)], { coverKeys: [...new Set(coverKeys)] })
  return true
}

/** Owner-only: permanently delete one trashed work. */
export async function permanentDeleteCatalogBook(actorId: string, libraryId: string, libraryBookId: string) {
  await requireLibraryOwner(actorId, libraryId)
  const work = getWork(libraryId, libraryBookId)
  if (!work.deletedAt) throw new AppError('LIBRARY_BOOK_NOT_FOUND', 'Library book not found')
  await hardDeleteCatalogWork(libraryId, libraryBookId, actorId)
  return { id: libraryBookId }
}

/** Owner-only: empty the whole library trash. */
export async function emptyLibraryTrash(actorId: string, libraryId: string) {
  await requireLibraryOwner(actorId, libraryId)
  const db = getDb()
  const trashed = db.select({ id: libraryBooks.id }).from(libraryBooks)
    .where(and(eq(libraryBooks.libraryId, libraryId), isNotNull(libraryBooks.deletedAt))).all()
  const operationId = createId('activity-operation')
  for (const row of trashed) await hardDeleteCatalogWork(libraryId, row.id, actorId, operationId)
  return { count: trashed.length }
}

/** Retention + capacity sweep for one shared library; shared-trash twin of the private purge. */
export async function purgeLibraryTrashIfNeeded(libraryId: string): Promise<number> {
  const db = getDb()
  const library = db.select().from(libraries).where(eq(libraries.id, libraryId)).get()
  if (!library || library.type !== 'shared') return 0
  const settings = getLibraryTrashSettings(library)
  if (!settings.enabled) return 0
  const operationId = createId('activity-operation')
  let purged = 0
  if (settings.autoCleanDays > 0) {
    const cutoff = Date.now() - settings.autoCleanDays * 24 * 60 * 60 * 1000
    const expired = db.select({ id: libraryBooks.id }).from(libraryBooks)
      .where(and(eq(libraryBooks.libraryId, libraryId), isNotNull(libraryBooks.deletedAt), lt(libraryBooks.deletedAt, cutoff))).all()
    for (const row of expired) {
      if (await hardDeleteCatalogWork(libraryId, row.id, null, operationId)) purged++
    }
  }
  if (settings.maxTrashBytes > 0) {
    const rows = db.select({
      id: libraryBooks.id,
      size: sql<number>`coalesce(sum(${bookVersions.size}), 0)`,
    })
      .from(libraryBooks)
      .innerJoin(libraryBookVersions, eq(libraryBookVersions.libraryBookId, libraryBooks.id))
      .innerJoin(bookVersions, eq(libraryBookVersions.bookVersionId, bookVersions.id))
      .where(and(eq(libraryBooks.libraryId, libraryId), isNotNull(libraryBooks.deletedAt)))
      .groupBy(libraryBooks.id)
      .orderBy(asc(libraryBooks.deletedAt)).all()
    let total = rows.reduce((sum, row) => sum + row.size, 0)
    for (const row of rows) {
      if (total <= settings.maxTrashBytes) break
      if (await hardDeleteCatalogWork(libraryId, row.id, null, operationId)) {
        total -= row.size
        purged++
      }
    }
  }
  return purged
}

/** Boot-time sweep across shared libraries; fail-silent like the private one. */
export async function purgeAllLibraryTrash(): Promise<void> {
  try {
    const db = getDb()
    const sharedIds = db.select({ id: libraries.id }).from(libraries).where(eq(libraries.type, 'shared')).all()
    for (const row of sharedIds) await purgeLibraryTrashIfNeeded(row.id)
  } catch {
    // Startup sweep never blocks boot.
  }
}

export async function deleteCatalogVersion(
  actorId: string,
  libraryId: string,
  libraryBookId: string,
  versionLinkId: string,
  undo?: { token?: string },
) {
  const db = getDb()
  // Managers, or the uploading member when the library opened uploads.
  await assertCanContribute(actorId, libraryId, versionLinkId)
  const library = db.select().from(libraries).where(eq(libraries.id, libraryId)).get()!
  const work = getWork(libraryId, libraryBookId)
  if (work.deletedAt) throw new AppError('LIBRARY_BOOK_NOT_FOUND', 'Library book not found')
  const link = getVersionLink(libraryId, libraryBookId, versionLinkId)
  const now = Date.now()
  // Trash is work-scoped: removing the last version moves the work into the
  // owner trash instead of deleting it; other versions delete immediately.
  const remaining = db.select({ id: libraryBookVersions.id }).from(libraryBookVersions)
    .where(eq(libraryBookVersions.libraryBookId, libraryBookId)).all()
  if (isLibraryTrashEnabled(library) && remaining.length <= 1) {
    db.transaction((tx) => {
      recordActivityEvent(tx, {
        idempotencyKey: `work.trashed:${libraryBookId}:${now}`,
        eventType: 'work.trashed', audience: 'manager', libraryId, actorUserId: actorId,
        targetKind: 'work', targetId: libraryBookId, workId: libraryBookId,
        occurredAt: now, snapshotWorkTitle: work.title,
      })
      tx.update(libraryBooks).set({ deletedAt: now, updatedAt: now }).where(eq(libraryBooks.id, libraryBookId)).run()
    })
    if (undo) undo.token = issueSharedTrashUndo(libraryId, libraryBookId, actorId, now)
    return { id: link.id, libraryBookId, workDeleted: false, trashed: true as const }
  }
  const orphanedVersionIds: string[] = []
  let workDeleted = false
  db.transaction((tx) => {
    recordActivityEvent(tx, {
      idempotencyKey: `version.deleted:${link.id}`,
      eventType: 'version.deleted', audience: 'manager', libraryId, actorUserId: actorId,
      targetKind: 'version', targetId: link.id, workId: libraryBookId, versionId: link.bookVersionId,
      occurredAt: now,
      snapshotWorkTitle: work.title,
      snapshotObjectLabel: link.name || link.title || null,
    })
    tx.delete(libraryBookVersions).where(eq(libraryBookVersions.id, link.id)).run()
    const remaining = tx.select({ id: libraryBookVersions.id }).from(libraryBookVersions)
      .where(eq(libraryBookVersions.libraryBookId, libraryBookId)).all()
    if (remaining.length === 0) {
        tx.delete(libraryBooks).where(eq(libraryBooks.id, libraryBookId)).run()
      workDeleted = true
    } else {
      tx.update(libraryBooks).set({ updatedAt: now }).where(eq(libraryBooks.id, libraryBookId)).run()
      // Deleting the default version clears the pointer via the FK, so follow
      // the new lead (oldest remaining version) with a fresh projection.
      syncWorkProjection(tx, libraryId, libraryBookId)
    }
    const stillListed = tx.select({ id: libraryBookVersions.id }).from(libraryBookVersions)
      .where(eq(libraryBookVersions.bookVersionId, link.bookVersionId)).get()
    if (!stillListed) orphanedVersionIds.push(link.bookVersionId)
  })
  // A new work carries its cover on the work row (version overrides stay
  // null); without it the last-version delete would orphan the artwork.
  const coverKeys = [link.coverKey, ...(workDeleted && work.coverKey ? [work.coverKey] : [])]
    .filter((key): key is string => key !== null)
  await deleteOrphanedBookVersions(orphanedVersionIds, { coverKeys })
  return { id: link.id, libraryBookId, workDeleted }
}
