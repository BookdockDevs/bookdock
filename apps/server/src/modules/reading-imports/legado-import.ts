import { createHash } from 'node:crypto'

import { LEGADO_ENTRY_MAX_BYTES, normalizeLegado } from '@bookdock/shared/legado-import'

import { lookupArchiveEntry, openEpubArchive, readArchiveEntryBuffer } from '../../formats/epub-index'
import type { ImportProposal } from './reading-imports.service'

export async function parseLegadoBackup(buffer: Buffer): Promise<ImportProposal> {
  const archive = await openEpubArchive({ size: buffer.length, read: async (start, endInclusive) => buffer.subarray(start, endInclusive + 1) })
  const unprocessable: ImportProposal['unprocessable'] = []
  async function rows(fileName: string): Promise<unknown[]> {
    const entry = lookupArchiveEntry(archive, fileName)
    if (!entry) return []
    try {
      const data = await readArchiveEntryBuffer(archive, entry, LEGADO_ENTRY_MAX_BYTES)
      const parsed: unknown = JSON.parse(data.toString('utf8'))
      if (Array.isArray(parsed)) return parsed
      unprocessable.push({ reason: `${fileName}-not-array`, count: 1 })
    } catch {
      unprocessable.push({ reason: `${fileName}-unreadable`, count: 1 })
    }
    return []
  }
  const normalized = normalizeLegado(await rows('bookshelf.json'), await rows('bookmark.json'), await rows('readRecord.json'))
  const sourceIds = new Map(normalized.books.map(({ key, title, author, unattributed }) => [
    key, unattributed === undefined ? `${title}::${author}` : `unknown:${createHash('sha256').update(unattributed).digest('hex')}`,
  ]))
  return {
    books: normalized.books.map(({ key, title, author, coverUrl, meta, lastReadAt, lastNoteAt }) => ({
      sourceBookId: sourceIds.get(key)!, title, author, coverUrl: coverUrl ?? null, finished: null, meta,
      lastReadAt: lastReadAt ?? null, lastNoteAt: lastNoteAt ?? null,
    })),
    notes: normalized.notes.map(({ book, time, text, note, chapter, chapterIndex }) => ({
      sourceBookId: sourceIds.get(book)!, sourceRecordId: `bm-${time}`, kind: note ? 'idea' : 'highlight',
      text, note, chapter, color: null, locator: null, chapterIndex, createdAt: time,
    })),
    durationFacts: normalized.durations.map(({ book, device, sourceTitle, seconds }) => ({
      sourceBookId: sourceIds.get(book)!,
      sourceRecordKey: `device-book:${createHash('sha256').update(JSON.stringify([device, sourceTitle])).digest('hex')}`,
      granularity: 'book_total', date: null, seconds, aggregationRole: 'additive',
    })),
    reviews: [], skipped: 0, unprocessable: [...unprocessable, ...normalized.issues],
  }
}
