import { createHash } from 'node:crypto'

import { and, eq, inArray, isNull, sql } from 'drizzle-orm'

import type { CoverPaletteId, ExternalBookChange, ExternalBookChangesQuery, ExternalBookChangesRes, ExternalCatalogBook, ReadStatus } from '@bookdock/shared'

import { getDb } from '../../db/client'
import { bookStates, contentRevisions, libraryBooks, libraryBookVersions } from '../../db/schema'
import { createId } from '../../lib/id'
import { AppError } from '../../middleware/error'
import { listBrowsableLibraries } from '../books/legado.service'
import { listLibraryVersionEntries } from '../libraries/catalog.service'
import { ensurePrivateLibrary, getOwnsSourceVersionIds, resolveSourceReadSync } from '../libraries/library-access'
import { toExternalBook } from './ext.service'

const CURSOR_TTL_MS = 24 * 60 * 60 * 1000
const MAX_SNAPSHOTS = 128
const MAX_CATALOG_ROWS = 50_000
const MAX_CACHE_BYTES = 96 * 1024 * 1024
const MAX_SNAPSHOT_BYTES = MAX_CACHE_BYTES / 4

interface CatalogRow {
  book: ExternalCatalogBook
  serialized: string
}

interface CatalogSnapshot {
  generation: string
  rows: Map<string, CatalogRow>
  bytes: number
}

interface CatalogCursor {
  userId: string
  libraryId: string
  snapshot: CatalogSnapshot
  mode: 'snapshot' | 'delta'
  changes: ExternalBookChange[]
  expiresAt: number
  bytes: number
}

const cursors = new Map<string, CatalogCursor>()
let retainedBytes = 0

function databaseGeneration() {
  const db = getDb()
  const changes = db.get<{ count: number }>(sql`SELECT total_changes() AS count`)!.count
  const version = db.get<{ data_version: number }>(sql`PRAGMA data_version`)!.data_version
  return `${version}:${changes}`
}

async function readSnapshot(userId: string, libraryId: string): Promise<CatalogSnapshot | null> {
  for (let attempt = 0; attempt < 3; attempt += 1) {
    const generation = databaseGeneration()
    const library = listBrowsableLibraries(userId).find((item) => item.id === libraryId)
    let items
    try {
      items = library && (await listLibraryVersionEntries(userId, libraryId, {}, { snapshotLimit: MAX_CATALOG_ROWS + 1 })).items
    } catch (error) {
      if (error instanceof AppError && error.code === 'LIBRARY_NOT_FOUND' && generation !== databaseGeneration()) continue
      throw error
    }
    if (generation !== databaseGeneration()) continue
    if (items && items.length > MAX_CATALOG_ROWS) {
      throw new AppError('VALIDATION_ERROR', 'Library exceeds the catalog sync limit')
    }

    const rows = new Map<string, CatalogRow>()
    let bytes = 0
    if (library && items) {
      const db = getDb()
      const stateByVersion = new Map<string, { readStatus: ReadStatus; progress: number; lastReadAt: number | null }>()
      const collectedVersionIds = new Set<string>()
      const ownedSourceIds = new Set<string>()
      const paletteByRevision = new Map<string, { coverPaletteId: CoverPaletteId | null; coverPaletteKey: string | null; series: string | null; seriesIndex: number | null }>()
      const seriesByWork = new Map<string, { series: string | null; seriesIndex: number | null }>()
      const seriesByLink = new Map<string, { series: string | null; seriesIndex: number | null }>()

      if (items.length > 0) {
        if (library.private) {
          for (const state of db.select({
            bookVersionId: bookStates.bookVersionId,
            readStatus: bookStates.readStatus,
            percent: bookStates.percent,
            lastReadAt: bookStates.lastReadAt,
          }).from(bookStates).where(eq(bookStates.userId, userId)).all()) {
            stateByVersion.set(state.bookVersionId, {
              readStatus: (state.readStatus as ReadStatus) ?? 'reading',
              progress: state.percent ?? 0,
              lastReadAt: state.lastReadAt ?? null,
            })
          }
        } else {
          const privateLibId = ensurePrivateLibrary(db, userId)
          for (const link of db.select({
            bookVersionId: libraryBookVersions.bookVersionId,
            sourceLibraryBookVersionId: libraryBookVersions.sourceLibraryBookVersionId,
          }).from(libraryBookVersions)
            .innerJoin(libraryBooks, eq(libraryBookVersions.libraryBookId, libraryBooks.id))
            .where(and(eq(libraryBookVersions.libraryId, privateLibId), isNull(libraryBooks.deletedAt))).all()) {
            collectedVersionIds.add(link.bookVersionId)
            if (link.sourceLibraryBookVersionId) collectedVersionIds.add(link.sourceLibraryBookVersionId)
          }
          const versionIds = [...new Set(items.map((item) => item.bookVersionId))]
          for (let i = 0; i < versionIds.length; i += 500) {
            const chunk = versionIds.slice(i, i + 500)
            const links = db.select({
              bookVersionId: libraryBookVersions.bookVersionId,
              sourceBaseVersionId: libraryBookVersions.sourceBaseVersionId,
              sourceBaseRevisionId: libraryBookVersions.sourceBaseRevisionId,
            }).from(libraryBookVersions).where(inArray(libraryBookVersions.bookVersionId, chunk)).all()
            for (const id of getOwnsSourceVersionIds(userId, links)) ownedSourceIds.add(id)
          }
        }

        const revisionIds = [...new Set(items.map((item) => item.revisionId))]
        for (let i = 0; i < revisionIds.length; i += 500) {
          const chunk = revisionIds.slice(i, i + 500)
          for (const rev of db.select({
            id: contentRevisions.id,
            coverPaletteId: sql<CoverPaletteId | null>`json_extract(${contentRevisions.meta}, '$.coverPaletteId')`,
            coverPaletteKey: sql<string | null>`json_extract(${contentRevisions.meta}, '$.coverPaletteKey')`,
            series: sql<string | null>`json_extract(${contentRevisions.meta}, '$.bookmeta.series')`,
            seriesIndex: sql<number | null>`json_extract(${contentRevisions.meta}, '$.bookmeta.seriesIndex')`,
          }).from(contentRevisions).where(inArray(contentRevisions.id, chunk)).all()) {
            paletteByRevision.set(rev.id, {
              coverPaletteId: rev.coverPaletteId ?? null,
              coverPaletteKey: rev.coverPaletteKey ?? null,
              series: rev.series ?? null,
              seriesIndex: rev.seriesIndex ?? null,
            })
          }
        }
        const workIds = [...new Set(items.map((item) => item.libraryBookId))]
        for (let i = 0; i < workIds.length; i += 500) {
          const chunk = workIds.slice(i, i + 500)
          for (const work of db.select({
            id: libraryBooks.id,
            series: sql<string | null>`json_extract(${libraryBooks.meta}, '$.bookmeta.series')`,
            seriesIndex: sql<number | null>`json_extract(${libraryBooks.meta}, '$.bookmeta.seriesIndex')`,
          }).from(libraryBooks).where(inArray(libraryBooks.id, chunk)).all()) {
            seriesByWork.set(work.id, { series: work.series ?? null, seriesIndex: work.seriesIndex ?? null })
          }
        }
        const linkIds = [...new Set(items.map((item) => item.libraryVersionLinkId))]
        for (let i = 0; i < linkIds.length; i += 500) {
          const chunk = linkIds.slice(i, i + 500)
          for (const link of db.select({
            id: libraryBookVersions.id,
            series: sql<string | null>`json_extract(${libraryBookVersions.meta}, '$.bookmeta.series')`,
            seriesIndex: sql<number | null>`json_extract(${libraryBookVersions.meta}, '$.bookmeta.seriesIndex')`,
          }).from(libraryBookVersions).where(inArray(libraryBookVersions.id, chunk)).all()) {
            seriesByLink.set(link.id, { series: link.series ?? null, seriesIndex: link.seriesIndex ?? null })
          }
        }
      }

      for (const item of items) {
        if (library.private && item.kind === 'shared' && !resolveSourceReadSync(item, { userId }).readable) continue
        const revInfo = paletteByRevision.get(item.revisionId)
        const workSeries = seriesByWork.get(item.libraryBookId)
        const linkSeries = seriesByLink.get(item.libraryVersionLinkId)
        const series = linkSeries?.series ?? workSeries?.series ?? revInfo?.series ?? null
        const seriesIndex = linkSeries?.seriesIndex ?? workSeries?.seriesIndex ?? revInfo?.seriesIndex ?? null
        const state = library.private ? stateByVersion.get(item.bookVersionId) : undefined
        const collected = library.private ? undefined : collectedVersionIds.has(item.bookVersionId)
        const book: ExternalCatalogBook = {
          ...toExternalBook(item, libraryId, library.name),
          libraryBookId: item.libraryBookId,
          libraryVersionLinkId: item.libraryVersionLinkId,
          defaultVersionLinkId: item.defaultVersionLinkId,
          revisionId: item.revisionId,
          coverVersion: item.coverKey ? createHash('sha256').update(item.coverKey).digest('base64url') : null,
          coverPaletteId: revInfo?.coverPaletteId ?? null,
          coverPaletteKey: revInfo?.coverPaletteKey ?? null,
          categoryPath: item.categoryPath,
          shelfId: item.shelfId,
          pinnedAt: item.pinnedAt,
          kind: item.kind,
          ...(library.private
            ? {
              readStatus: state?.readStatus ?? 'reading',
              progress: state?.progress ?? 0,
              lastReadAt: state?.lastReadAt ?? null,
            }
            : {
              collected,
              ownsSource: collected === false && ownedSourceIds.has(item.bookVersionId),
            }),
          series,
          seriesIndex,
          updatedAt: Math.max(item.updatedAt, item.contentUpdatedAt, item.linkUpdatedAt),
        }
        const serialized = JSON.stringify(book)
        bytes += 4 * serialized.length + 256
        if (bytes > MAX_SNAPSHOT_BYTES) {
          throw new AppError('VALIDATION_ERROR', 'Library exceeds the catalog sync limit')
        }
        rows.set(book.libraryVersionLinkId, { book, serialized })
      }
    }
    if (generation === databaseGeneration()) return { rows, generation, bytes }
  }
  return null
}

function removeCursor(id: string, state: CatalogCursor) {
  cursors.delete(id)
  retainedBytes -= state.bytes
}

function getCursor(id: string, userId: string, libraryId: string) {
  const state = cursors.get(id)
  if (!state || state.userId !== userId || state.libraryId !== libraryId) return undefined
  const now = Date.now()
  if (state.expiresAt <= now) {
    removeCursor(id, state)
    return undefined
  }
  state.expiresAt = now + CURSOR_TTL_MS
  cursors.delete(id)
  cursors.set(id, state)
  return state
}

function storeCursor(state: CatalogCursor) {
  for (const [id, existing] of cursors) {
    if (existing.expiresAt <= Date.now()) removeCursor(id, existing)
  }
  for (const [id, existing] of cursors) {
    if (cursors.size < MAX_SNAPSHOTS && retainedBytes + state.bytes <= MAX_CACHE_BYTES) break
    removeCursor(id, existing)
  }
  const id = createId()
  cursors.set(id, state)
  retainedBytes += state.bytes
  return id
}

function page(id: string, state: CatalogCursor, offset: number, pageSize: number): ExternalBookChangesRes {
  const next = offset + pageSize
  const hasMore = next < state.changes.length
  return {
    mode: state.mode,
    changes: state.changes.slice(offset, next),
    cursor: hasMore ? `${id}.${next}` : id,
    hasMore,
  }
}

export async function getExternalBookChanges(userId: string, query: ExternalBookChangesQuery): Promise<ExternalBookChangesRes> {
  const { libraryId, pageSize } = query
  const [id, offsetText] = query.cursor?.split('.') ?? []
  const prior = id ? getCursor(id, userId, libraryId) : undefined
  if (id && !prior) return { mode: 'reset' }

  if (id && prior && offsetText) {
    const offset = Number(offsetText)
    if (offset >= prior.changes.length) return { mode: 'reset' }
    if (prior.snapshot.generation !== databaseGeneration()) {
      const current = await readSnapshot(userId, libraryId)
      if (!current || prior.changes.slice(offset, offset + pageSize).some(
        (change) => change.type === 'upsert' && !current.rows.has(change.book.libraryVersionLinkId),
      )) return { mode: 'reset' }
    }
    return page(id, prior, offset, pageSize)
  }

  const mode = prior ? 'delta' : 'snapshot'
  if (id && prior && prior.snapshot.generation === databaseGeneration()) {
    return { mode, changes: [], cursor: id, hasMore: false }
  }
  const snapshot = await readSnapshot(userId, libraryId)
  if (!snapshot) return { mode: 'reset' }
  const changes: ExternalBookChange[] = []
  if (prior) {
    for (const [linkId, row] of prior.snapshot.rows) {
      if (!snapshot.rows.has(linkId)) {
        changes.push({ type: 'remove', libraryVersionLinkId: linkId, bookVersionId: row.book.bookVersionId })
      }
    }
  }
  for (const [linkId, row] of snapshot.rows) {
    if (row.serialized !== prior?.snapshot.rows.get(linkId)?.serialized) changes.push({ type: 'upsert', book: row.book })
  }
  if (id && prior && changes.length === 0) {
    prior.snapshot.generation = snapshot.generation
    return { mode, changes, cursor: id, hasMore: false }
  }
  const state: CatalogCursor = {
    userId, libraryId, snapshot, mode, changes,
    expiresAt: Date.now() + CURSOR_TTL_MS,
    bytes: snapshot.bytes + changes.length * 128,
  }
  return page(storeCursor(state), state, 0, pageSize)
}
