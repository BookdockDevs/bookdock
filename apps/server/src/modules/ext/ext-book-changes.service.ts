import { createHash } from 'node:crypto'
import { existsSync, mkdirSync, readdirSync, readFileSync, renameSync, statSync, unlinkSync, writeFileSync } from 'node:fs'
import path from 'node:path'

import { and, eq, inArray, isNull, sql } from 'drizzle-orm'

import type { CoverPaletteId, ExternalBookChange, ExternalBookChangesQuery, ExternalBookChangesRes, ExternalCatalogBook, ReadStatus } from '@bookdock/shared'

import { config } from '../../config'
import { getDb } from '../../db/client'
import { bookStates, contentRevisions, libraryBooks, libraryBookVersions } from '../../db/schema'
import { createId } from '../../lib/id'
import { AppError } from '../../middleware/error'
import { listBrowsableLibraries } from '../books/legado.service'
import { listLibraryVersionEntries } from '../libraries/catalog.service'
import { ensurePrivateLibrary, getOwnsSourceVersionIds, isLibraryManager, resolveSourceReadSync } from '../libraries/library-access'
import { loadLibraryHiddenTaxonomy, workHiddenExclusion } from '../libraries/library-query'
import { resolveBookProgress } from '../progress/progress-display'
import { toExternalBook } from './ext.service'

const CURSOR_TTL_MS = 24 * 60 * 60 * 1000
const MAX_SNAPSHOTS = 128
const MAX_PERSISTED_CURSORS = 256
const PERSIST_PRUNE_INTERVAL_MS = 30 * 60 * 1000
const MAX_CATALOG_ROWS = 50_000
const MAX_CACHE_BYTES = 96 * 1024 * 1024
const MAX_SNAPSHOT_BYTES = MAX_CACHE_BYTES / 4
const CURSOR_ID_RE = /^[A-Za-z0-9_-]{8,64}$/

interface RowFingerprint {
  bookVersionId: string
  hash: string
}

interface CatalogSnapshot {
  generation: string
  rows: Map<string, RowFingerprint>
  bytes: number
}

interface BuiltSnapshot extends CatalogSnapshot {
  upserts: ExternalBookChange[]
  upsertBytes: number
}

function fingerprintBytes(linkId: string, versionId: string, hash: string): number {
  return 128 + 2 * (linkId.length + versionId.length + hash.length)
}

function checkSnapshotSize(bytes: number) {
  if (bytes > MAX_SNAPSHOT_BYTES) {
    throw new AppError('VALIDATION_ERROR', 'Library exceeds the catalog sync limit')
  }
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

interface PersistedCursor {
  userId: string
  libraryId: string
  expiresAt: number
  rows: Array<[string, string, string]>
}

const cursors = new Map<string, CatalogCursor>()
let retainedBytes = 0
let lastPersistedPruneAt = 0

function cursorDirectory(): string | null {
  if (!config.dbPath || config.dbPath === ':memory:' || !existsSync(config.dbPath)) return null
  return path.join(path.dirname(config.dbPath), 'catalog-sync-cursors')
}

function cursorFilePath(id: string): string | null {
  if (!CURSOR_ID_RE.test(id)) return null
  const dir = cursorDirectory()
  return dir ? path.join(dir, `${id}.json`) : null
}

function prunePersistedCursorsIfNeeded(dir: string): void {
  const now = Date.now()
  if (now - lastPersistedPruneAt < PERSIST_PRUNE_INTERVAL_MS) return
  lastPersistedPruneAt = now
  try {
    const entries: Array<{ filePath: string; mtimeMs: number }> = []
    for (const name of readdirSync(dir)) {
      const filePath = path.join(dir, name)
      let st
      try {
        st = statSync(filePath)
      } catch {
        continue
      }
      if (!st.isFile()) continue
      if (name.endsWith('.tmp')) {
        if (now - st.mtimeMs > 5 * 60 * 1000) {
          try { unlinkSync(filePath) } catch {}
        }
        continue
      }
      if (!name.endsWith('.json')) continue
      if (now - st.mtimeMs > CURSOR_TTL_MS) {
        try { unlinkSync(filePath) } catch {}
        continue
      }
      entries.push({ filePath, mtimeMs: st.mtimeMs })
    }
    if (entries.length > MAX_PERSISTED_CURSORS) {
      entries.sort((a, b) => a.mtimeMs - b.mtimeMs)
      for (const stale of entries.slice(0, entries.length - MAX_PERSISTED_CURSORS)) {
        try { unlinkSync(stale.filePath) } catch {}
      }
    }
  } catch {
    // Pruning is best-effort.
  }
}

function persistCursor(id: string, state: CatalogCursor): void {
  const file = cursorFilePath(id)
  if (!file) return
  try {
    const dir = path.dirname(file)
    mkdirSync(dir, { recursive: true })
    const payload: PersistedCursor = {
      userId: state.userId,
      libraryId: state.libraryId,
      expiresAt: state.expiresAt,
      rows: [...state.snapshot.rows.entries()].map(([linkId, fp]) => [linkId, fp.bookVersionId, fp.hash]),
    }
    const tmp = `${file}.${process.pid}.${Date.now()}.tmp`
    writeFileSync(tmp, JSON.stringify(payload), 'utf8')
    renameSync(tmp, file)
    prunePersistedCursorsIfNeeded(dir)
  } catch {
    // Disk persistence is best-effort; in-memory cursor still serves the sync.
  }
}

function removePersistedCursor(id: string): void {
  const file = cursorFilePath(id)
  if (!file) return
  try {
    unlinkSync(file)
  } catch {
    // Ignore missing or already-removed files.
  }
}

function loadPersistedCursor(id: string, userId: string, libraryId: string): CatalogCursor | undefined {
  const file = cursorFilePath(id)
  if (!file) return undefined
  try {
    const raw = readFileSync(file, 'utf8')
    const parsed = JSON.parse(raw) as PersistedCursor
    if (
      !parsed
      || parsed.userId !== userId
      || parsed.libraryId !== libraryId
      || typeof parsed.expiresAt !== 'number'
      || !Array.isArray(parsed.rows) || parsed.rows.length > MAX_CATALOG_ROWS
    ) {
      return undefined
    }
    const now = Date.now()
    if (parsed.expiresAt <= now) {
      removePersistedCursor(id)
      return undefined
    }
    const rows = new Map<string, RowFingerprint>()
    let snapshotBytes = 256
    for (const entry of parsed.rows) {
      if (!Array.isArray(entry) || entry.length !== 3 || !entry.every((value) => typeof value === 'string')) return undefined
      snapshotBytes += fingerprintBytes(...entry)
      if (snapshotBytes > MAX_SNAPSHOT_BYTES) return undefined
      rows.set(entry[0], { bookVersionId: entry[1], hash: entry[2] })
    }
    const state: CatalogCursor = {
      userId,
      libraryId,
      snapshot: { generation: '', rows, bytes: snapshotBytes },
      mode: 'delta',
      changes: [],
      expiresAt: now + CURSOR_TTL_MS,
      bytes: snapshotBytes,
    }
    evictForCapacity(state.bytes)
    cursors.set(id, state)
    retainedBytes += state.bytes
    return state
  } catch {
    return undefined
  }
}

function databaseGeneration() {
  const db = getDb()
  const changes = db.get<{ count: number }>(sql`SELECT total_changes() AS count`)!.count
  const version = db.get<{ data_version: number }>(sql`PRAGMA data_version`)!.data_version
  return `${version}:${changes}`
}

async function readSnapshot(userId: string, libraryId: string, previous?: CatalogSnapshot): Promise<BuiltSnapshot | null> {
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

    const rows = new Map<string, RowFingerprint>()
    const upserts: ExternalBookChange[] = []
    let upsertBytes = 0
    let bytes = 256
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
            progressData: bookStates.progressData,
            lastReadAt: bookStates.lastReadAt,
          }).from(bookStates).where(eq(bookStates.userId, userId)).all()) {
            stateByVersion.set(state.bookVersionId, {
              readStatus: (state.readStatus as ReadStatus) ?? 'reading',
              progress: resolveBookProgress(state),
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
        const hash = createHash('sha256').update(serialized).digest('base64url').slice(0, 22)
        bytes += fingerprintBytes(book.libraryVersionLinkId, book.bookVersionId, hash)
        if (previous?.rows.get(book.libraryVersionLinkId)?.hash !== hash) {
          // Budget UTF-16 text plus object and array overhead until the last page is sent.
          upsertBytes += 2 * serialized.length + 512 + 32 * (book.tags.length + book.authors.length)
          upserts.push({ type: 'upsert', book })
        }
        checkSnapshotSize(bytes + upsertBytes)
        rows.set(book.libraryVersionLinkId, { bookVersionId: book.bookVersionId, hash })
      }
    }
    if (generation === databaseGeneration()) return { rows, upserts, upsertBytes, generation, bytes }
  }
  return null
}

function removeCursor(id: string, state: CatalogCursor, expired = false) {
  cursors.delete(id)
  retainedBytes = Math.max(0, retainedBytes - state.bytes)
  if (expired) removePersistedCursor(id)
}

function evictForCapacity(incomingBytes: number) {
  const now = Date.now()
  for (const [id, existing] of cursors) {
    if (existing.expiresAt <= now) removeCursor(id, existing, true)
  }
  for (const [id, existing] of cursors) {
    if (cursors.size < MAX_SNAPSHOTS && retainedBytes + incomingBytes <= MAX_CACHE_BYTES) break
    removeCursor(id, existing, false)
  }
}

function getCursor(id: string, userId: string, libraryId: string) {
  const state = cursors.get(id)
  if (!state) return loadPersistedCursor(id, userId, libraryId)
  if (state.userId !== userId || state.libraryId !== libraryId) return undefined
  const now = Date.now()
  if (state.expiresAt <= now) {
    removeCursor(id, state, true)
    return undefined
  }
  state.expiresAt = now + CURSOR_TTL_MS
  cursors.delete(id)
  cursors.set(id, state)
  return state
}

function storeCursor(state: CatalogCursor) {
  evictForCapacity(state.bytes)
  const id = createId()
  cursors.set(id, state)
  retainedBytes += state.bytes
  return id
}

function releaseCompletedChanges(id: string, state: CatalogCursor) {
  if (state.changes.length > 0) {
    const nextBytes = state.snapshot.bytes
    retainedBytes = Math.max(0, retainedBytes - (state.bytes - nextBytes))
    state.changes = []
    state.bytes = nextBytes
  }
  persistCursor(id, state)
}

function page(id: string, state: CatalogCursor, offset: number, pageSize: number): ExternalBookChangesRes {
  const next = offset + pageSize
  const hasMore = next < state.changes.length
  const slice = state.changes.slice(offset, next)
  if (!hasMore) releaseCompletedChanges(id, state)
  return {
    mode: state.mode,
    changes: slice,
    cursor: hasMore ? `${id}.${next}` : id,
    hasMore,
  }
}

async function validatePagedSlice(userId: string, libraryId: string, slice: ExternalBookChange[]): Promise<boolean> {
  const library = listBrowsableLibraries(userId).find((item) => item.id === libraryId)
  if (!library) return false
  const linkIds = slice
    .filter((change): change is Extract<ExternalBookChange, { type: 'upsert' }> => change.type === 'upsert')
    .map((change) => change.book.libraryVersionLinkId)
  if (linkIds.length === 0) return true
  const db = getDb()
  const manager = library.private ? true : await isLibraryManager(userId, libraryId)
  const conditions = [
    eq(libraryBookVersions.libraryId, libraryId),
    inArray(libraryBookVersions.id, linkIds),
    isNull(libraryBooks.deletedAt),
  ]
  if (!library.private && !manager) {
    conditions.push(eq(libraryBookVersions.status, 'published'))
    conditions.push(workHiddenExclusion(loadLibraryHiddenTaxonomy(db, libraryId)))
  }
  const rows = db.select({
    id: libraryBookVersions.id,
    kind: libraryBookVersions.kind,
    sourceLibraryId: libraryBookVersions.sourceLibraryId,
    sourceLibraryBookVersionId: libraryBookVersions.sourceLibraryBookVersionId,
  }).from(libraryBookVersions)
    .innerJoin(libraryBooks, eq(libraryBookVersions.libraryBookId, libraryBooks.id))
    .where(and(...conditions))
    .all()
  if (rows.length !== linkIds.length) return false
  if (library.private) {
    for (const row of rows) {
      if (row.kind === 'shared' && !resolveSourceReadSync({
        sourceLibraryId: row.sourceLibraryId,
        sourceLibraryBookVersionId: row.sourceLibraryBookVersionId,
      }, { userId }).readable) {
        return false
      }
    }
  }
  return true
}

export async function getExternalBookChanges(userId: string, query: ExternalBookChangesQuery): Promise<ExternalBookChangesRes> {
  const { libraryId, pageSize } = query
  const [id, offsetText] = query.cursor?.split('.') ?? []
  const prior = id ? getCursor(id, userId, libraryId) : undefined
  if (id && !prior) return { mode: 'reset' }

  if (id && prior && offsetText) {
    const offset = Number(offsetText)
    if (!Number.isInteger(offset) || offset < 0 || offset >= prior.changes.length) return { mode: 'reset' }
    if (prior.snapshot.generation !== databaseGeneration()) {
      const slice = prior.changes.slice(offset, offset + pageSize)
      if (!(await validatePagedSlice(userId, libraryId, slice))) return { mode: 'reset' }
    }
    return page(id, prior, offset, pageSize)
  }

  const mode = prior ? 'delta' : 'snapshot'
  const currentGeneration = databaseGeneration()
  if (id && prior && prior.snapshot.generation === currentGeneration) {
    return { mode, changes: [], cursor: id, hasMore: false }
  }
  const built = await readSnapshot(userId, libraryId, prior?.snapshot)
  if (!built) return { mode: 'reset' }
  const removals: ExternalBookChange[] = []
  let bytes = built.bytes + built.upsertBytes
  if (prior) {
    for (const [linkId, row] of prior.snapshot.rows) {
      if (!built.rows.has(linkId)) {
        bytes += 128 + 2 * (linkId.length + row.bookVersionId.length)
        checkSnapshotSize(bytes)
        removals.push({ type: 'remove', libraryVersionLinkId: linkId, bookVersionId: row.bookVersionId })
      }
    }
  }
  const changes = removals.length ? removals.concat(built.upserts) : built.upserts
  if (id && prior && changes.length === 0) {
    prior.snapshot.generation = built.generation
    persistCursor(id, prior)
    return { mode, changes, cursor: id, hasMore: false }
  }
  const snapshot: CatalogSnapshot = { generation: built.generation, rows: built.rows, bytes: built.bytes }
  const state: CatalogCursor = {
    userId, libraryId, snapshot, mode, changes,
    expiresAt: Date.now() + CURSOR_TTL_MS,
    bytes,
  }
  return page(storeCursor(state), state, 0, pageSize)
}
