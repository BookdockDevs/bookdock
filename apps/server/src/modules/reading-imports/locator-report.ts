import { createHash } from 'node:crypto'

import { and, desc, eq, isNull } from 'drizzle-orm'

import { locateNotes } from '@bookdock/shared'
import type {
  LocatorNote,
  ReadingImportLocatorItem,
  ReadingImportLocatorReport,
  ReadingImportLocatorWarning,
} from '@bookdock/shared'

import { getDb } from '../../db/client'
import { contentRevisions, highlights, ideas, libraries, libraryBookVersions, readingArchives } from '../../db/schema'
import { AppError } from '../../middleware/error'
import { getActiveBook } from '../books/books.service'
import { getReaderManifest, readReaderSearchEntry, type ReaderContentBook } from '../books/reader-content.service'

export {
  buildLocatorIndexFromMarkup,
  extractChapterText,
  locateNote,
  matchChapterByTitle,
  normalizeWithMap,
  resolveByOrder,
} from '@bookdock/shared'
export type {
  LocateNotesOutput,
  LocatorChapter,
  LocatorIndex,
  LocatorNote,
  LocatedNote,
  Normalized,
  OrderAnchor,
  OrderPending,
  RawHit,
} from '@bookdock/shared'

type Db = ReturnType<typeof getDb>

function loadSourceNotes(db: Db, userId: string, archiveId: string): LocatorNote[] {
  const highlightRows = db.select({
    id: highlights.id,
    text: highlights.text,
    color: highlights.color,
    style: highlights.style,
    chapter: highlights.chapter,
    importLocator: highlights.importLocator,
    importChapterIndex: highlights.importChapterIndex,
    createdAt: highlights.createdAt,
  }).from(highlights).where(and(
    eq(highlights.userId, userId),
    eq(highlights.bookVersionId, archiveId),
    isNull(highlights.deletedAt),
  )).all()
  const ideaRows = db.select({
    id: ideas.id,
    text: ideas.text,
    color: ideas.color,
    style: ideas.style,
    chapter: ideas.chapter,
    importLocator: ideas.importLocator,
    importChapterIndex: ideas.importChapterIndex,
    createdAt: ideas.createdAt,
  }).from(ideas).where(and(
    eq(ideas.userId, userId),
    eq(ideas.bookVersionId, archiveId),
    isNull(ideas.deletedAt),
  )).all()

  const allNotes = [
    ...highlightRows.map((row) => ({
      recordId: row.id,
      kind: 'highlight' as const,
      text: row.text,
      color: row.color,
      style: row.style,
      chapter: row.chapter,
      locator: row.importLocator,
      importChapterIndex: row.importChapterIndex,
      createdAt: row.createdAt,
    })),
    ...ideaRows.map((row) => ({
      recordId: row.id,
      kind: 'idea' as const,
      text: row.text,
      color: row.color,
      style: row.style,
      chapter: row.chapter,
      locator: row.importLocator,
      importChapterIndex: row.importChapterIndex,
      createdAt: row.createdAt,
    })),
  ]

  // Sort by reading progress: source chapter ordinal first, then text offset within the chapter, then creation time.
  allNotes.sort((a, b) => {
    if (a.importChapterIndex != null && b.importChapterIndex != null && a.importChapterIndex !== b.importChapterIndex) {
      return a.importChapterIndex - b.importChapterIndex
    }
    const aLoc = Number(a.locator)
    const bLoc = Number(b.locator)
    if (Number.isFinite(aLoc) && Number.isFinite(bLoc) && aLoc !== bLoc) {
      return aLoc - bLoc
    }
    return a.createdAt - b.createdAt || a.recordId.localeCompare(b.recordId)
  })

  return allNotes.map(({ importChapterIndex: _, createdAt: __, ...note }) => note)
}

function occupiedRanges(db: Db, userId: string, bookVersionId: string): Set<string> {
  // Soft-deleted highlights still occupy their ranges in the unique index.
  return new Set(db.select({ cfiRange: highlights.cfiRange }).from(highlights).where(and(
    eq(highlights.userId, userId),
    eq(highlights.bookVersionId, bookVersionId),
  )).all().flatMap((row) => (row.cfiRange ? [row.cfiRange] : [])))
}

function previewVersion(
  archiveId: string,
  targetBookVersionId: string,
  targetRevisionId: string,
  notes: LocatorNote[],
  occupied: Set<string>,
): string {
  return createHash('sha256')
    .update(JSON.stringify([archiveId, targetBookVersionId, targetRevisionId, notes, [...occupied].sort()]))
    .digest('hex')
}

export function currentLocatorPreviewVersion(
  db: Db, userId: string, archiveId: string, targetBookVersionId: string, targetRevisionId: string,
): string {
  return previewVersion(archiveId, targetBookVersionId, targetRevisionId,
    loadSourceNotes(db, userId, archiveId), occupiedRanges(db, userId, targetBookVersionId))
}

async function readSpineMarkup(book: ReaderContentBook): Promise<Array<{ spineIndex: number; href: string; markup: string }>> {
  const manifest = await getReaderManifest(book)
  const entries: Array<{ spineIndex: number; href: string; markup: string }> = []
  for (const [spineIndex, item] of manifest.spine.entries()) {
    if (!item.linear) continue
    if (!/html|xml/i.test(item.mediaType)) continue
    const entry = await readReaderSearchEntry(book, item.path)
    const markup = entry ? Buffer.from(entry.data).toString('utf8') : ''
    entries.push({ spineIndex, href: item.path, markup })
  }
  return entries
}

export async function buildLocatorReport(
  userId: string,
  archiveId: string,
  targetBookVersionId: string,
): Promise<ReadingImportLocatorReport> {
  if (!archiveId || archiveId === targetBookVersionId) {
    throw new AppError('VALIDATION_ERROR', 'Choose a different target book')
  }
  const db = getDb()
  const archive = db.select().from(readingArchives)
    .where(and(eq(readingArchives.userId, userId), eq(readingArchives.bookVersionId, archiveId))).get()
  if (!archive) throw new AppError('NOT_FOUND', 'Archive not found')

  const notes = loadSourceNotes(db, userId, archiveId)
  const occupied = occupiedRanges(db, userId, targetBookVersionId)
  const result = await locateNotesAgainstBook(userId, targetBookVersionId, notes, occupied)
  // Only records that actually kept a position are counted as warnings; CFI
  // generation can still turn one into a missing record, and a warning that
  // promised a position it does not have would be misleading.
  const locatedOnly = result.items.filter((item) => item.state === 'located')
  const warningCount = (warning: ReadingImportLocatorWarning) => locatedOnly.filter((item) => item.warning === warning).length

  return {
    archiveId,
    targetBookVersionId,
    targetRevisionId: result.targetRevisionId,
    previewVersion: previewVersion(archiveId, targetBookVersionId, result.targetRevisionId, notes, occupied),
    chapters: result.chapters,
    total: result.items.length,
    located: locatedOnly.length,
    ambiguous: result.items.filter((item) => item.state === 'ambiguous').length,
    missing: result.items.filter((item) => item.state === 'missing').length,
    conflict: result.items.filter((item) => item.state === 'conflict').length,
    warnings: {
      punctuation: warningCount('punctuation'),
      crossParagraph: warningCount('cross-paragraph'),
      chapterMismatch: warningCount('chapter-mismatch'),
    },
    items: result.items,
  }
}

/** The revision a read of this version resolves to, mirroring
 * `resolvePrivateBook`: a shared card reads its pinned revision, a personal one
 * the newest revision. Used inside the mount/import transactions to prove the
 * located positions still describe the bytes about to receive them. */
export function resolvedRevisionId(db: Db, userId: string, bookVersionId: string): string | null {
  const library = db.select({ id: libraries.id }).from(libraries)
    .where(and(eq(libraries.userId, userId), eq(libraries.type, 'private'))).get()
  if (!library) return null
  const pinned = db.select({ pinnedRevisionId: libraryBookVersions.pinnedRevisionId })
    .from(libraryBookVersions)
    .where(and(
      eq(libraryBookVersions.libraryId, library.id),
      eq(libraryBookVersions.bookVersionId, bookVersionId),
    )).get()
  if (pinned?.pinnedRevisionId) {
    const pinnedRevision = db.select({ id: contentRevisions.id }).from(contentRevisions)
      .where(and(
        eq(contentRevisions.id, pinned.pinnedRevisionId),
        eq(contentRevisions.bookVersionId, bookVersionId),
      )).get()
    if (pinnedRevision) return pinnedRevision.id
  }
  return db.select({ id: contentRevisions.id }).from(contentRevisions)
    .where(eq(contentRevisions.bookVersionId, bookVersionId))
    .orderBy(desc(contentRevisions.revisionNo)).all().at(0)?.id ?? null
}

export interface LocateNotesResult {
  targetRevisionId: string
  chapters: number
  items: ReadingImportLocatorItem[]
}

/** Locate a batch of records against a book.
 *
 * Split out of the report so that writing can use it too: a record imported
 * into an already-mounted book needs the same text match the mount performed,
 * and it has to happen at import time because there is no archive left to
 * mount afterwards. `recordId` is only a handle the caller uses to map results
 * back; nothing here reads or writes the database beyond the occupancy check. */
export async function locateNotesAgainstBook(
  userId: string,
  targetBookVersionId: string,
  notes: LocatorNote[],
  occupied?: Set<string>,
): Promise<LocateNotesResult> {
  const book = await getActiveBook(userId, targetBookVersionId)
  const entries = await readSpineMarkup(book)

  const result = locateNotes({ targetRevisionId: book.revisionId, entries, notes,
    occupied: occupied ?? occupiedRanges(getDb(), userId, targetBookVersionId) })
  return { targetRevisionId: result.targetRevisionId, chapters: result.chapters, items: result.items }
}
