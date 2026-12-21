import { Blob as NativeBlob } from 'node:buffer'
import { webcrypto } from 'node:crypto'

import { IDBFactory } from 'fake-indexeddb'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import type { ClientBook, ClientBookRef } from '@bookdock/shared'

import { buildLocalArchiveExport } from './archive-export'
import { LocalLibraryRepository } from './repository'

const scope = { kind: 'local' as const, vaultId: 'export-vault' }
const ref = (id: string): ClientBookRef => ({ scope, bookId: id })
const makeBook = (id: string, title: string, author: string): ClientBook => ({
  ref: ref(id), content: { book: ref(id), contentId: `revision-${id}` }, title, authors: [author],
  format: 'epub', availability: 'available', size: 3, version: 0, createdAt: 1, updatedAt: 1,
})
let repository: LocalLibraryRepository
beforeEach(async () => {
  vi.stubGlobal('indexedDB', new IDBFactory())
  vi.stubGlobal('crypto', webcrypto)
  vi.stubGlobal('Blob', NativeBlob)
  vi.stubGlobal('fetch', vi.fn(() => { throw new Error('Local archive export must not use HTTP') }))
  repository = new LocalLibraryRepository('archive-export')
  await repository.addBook(makeBook('one', 'First', 'Author A'), new Blob(['a']))
  await repository.addBook(makeBook('two', 'Second', 'Author B'), new Blob(['b']))
})
afterEach(async () => {
  await repository.close()
  expect(fetch).not.toHaveBeenCalled()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

describe('local archive export', () => {
  it('exports notes, reviews, logical sessions and daily facts with the server payload shapes', async () => {
    const base = Date.parse('2026-11-07T23:59:30Z')
    const locator = { content: { book: ref('one'), contentId: 'revision-one' }, schemaVersion: 1 as const, kind: 'epub-cfi' as const, value: 'epubcfi(/6/4!/4/2:0)', href: 'chapter-1.xhtml' }
    await repository.saveNote({ id: 'bm', book: ref('one'), kind: 'bookmark', locator, chapter: 'Chapter 1', title: 'Bookmark', context: 'excerpt', createdAt: 5, updatedAt: 5, version: 0 }, 0)
    await repository.saveNote({ id: 'hl', book: ref('one'), kind: 'highlight', locator, chapter: 'Chapter 1', text: 'quote', color: 'blue', style: 'underline', createdAt: 2, updatedAt: 4, version: 1 }, 0)
    await repository.saveNote({ id: 'idea', book: ref('one'), kind: 'idea', locator, chapter: 'Chapter 1', text: 'quote', body: 'thought', createdAt: 3, updatedAt: 3, version: 0 }, 0)
    await repository.saveNote({ id: 'other', book: ref('two'), kind: 'highlight', locator: { ...locator, content: { book: ref('two'), contentId: 'revision-two' } }, chapter: null, text: 'other', color: 'yellow', style: 'highlight', createdAt: 1, updatedAt: 1, version: 0 }, 0)
    const review = (await repository.saveReview(ref('one'), { ratingHalves: 8, title: 'Good', body: 'Nice', bodyFormat: 'markdown' }))!
    const session = (await repository.writeReadingSession({
      book: ref('one'), source: 'manual', requestId: 'session', date: '2026-11-07', startedAt: base, endedAt: base + 90_000,
      fragments: [{ startedAt: base, endedAt: base + 90_000 }], timezone: 'UTC', durationSeconds: 90,
      revisionId: 'revision-one', startFraction: 0.1, endFraction: 0.2, coverage: [[0.1, 0.2]],
    }))!
    const snapshot = await repository.readVaultReadingSnapshot('export-vault')

    const all = buildLocalArchiveExport(snapshot, { scope: 'all', now: 123 })
    expect(all).toMatchObject({ version: 1, kind: 'bookdock-data-export', scope: 'all', exportedAt: 123 })
    expect(all.books?.map((book) => [book.bookId, book.title, book.author])).toEqual([['one', 'First', 'Author A'], ['two', 'Second', 'Author B']])
    expect(all.books?.[0]).toMatchObject({
      highlights: [expect.objectContaining({ id: 'hl', cfiRange: locator.value, cfiAnchor: null, color: 'blue', style: 'underline', text: 'quote', chapterHref: 'chapter-1.xhtml' })],
      bookmarks: [expect.objectContaining({ id: 'bm', cfi: locator.value, title: 'Bookmark', contextText: 'excerpt' })],
      ideas: [expect.objectContaining({ id: 'idea', note: 'thought', visibility: 'private', editedAt: null })],
    })
    expect(all.reviews).toEqual([expect.objectContaining({
      id: review.id, rating: 4, title: 'Good', body: 'Nice', visibility: 'private',
      privateLibraryBookId: 'one', bookVersionId: 'one', workTitle: 'First', workAuthor: 'Author A', editedAt: null,
    })])
    expect(all.sessions).toEqual([expect.objectContaining({
      bookId: 'one', title: 'First', author: 'Author A', id: session.id, source: 'manual', date: '2026-11-07',
      durationSeconds: 90, startFraction: 0.1, endFraction: 0.2, coverage: [[0.1, 0.2]],
      fragments: [{ startedAt: base, endedAt: base + 90_000 }], timezone: 'UTC', revisionId: 'revision-one',
    })])
    expect(all.durationFacts).toEqual([
      { archiveId: 'one', title: 'First', author: 'Author A', granularity: 'book_day', date: '2026-11-07', durationSeconds: 30, aggregationRole: 'additive', overlapGroup: null, source: 'native' },
      { archiveId: 'one', title: 'First', author: 'Author A', granularity: 'book_day', date: '2026-11-08', durationSeconds: 60, aggregationRole: 'additive', overlapGroup: null, source: 'native' },
    ])

    const notesOnly = buildLocalArchiveExport(snapshot, { scope: 'notes' })
    expect(notesOnly.books).toHaveLength(2)
    expect(notesOnly.sessions).toBeUndefined()
    expect(notesOnly.durationFacts).toBeUndefined()
    const timeOnly = buildLocalArchiveExport(snapshot, { scope: 'time' })
    expect(timeOnly.books).toBeUndefined()
    expect(timeOnly.reviews).toBeUndefined()
    expect(timeOnly.sessions).toHaveLength(1)
    expect(timeOnly.durationFacts).toHaveLength(2)
  })

  it('scopes a single-book export to that book only', async () => {
    await repository.saveNote({ id: 'other', book: ref('two'), kind: 'idea', locator: null, chapter: null, text: 'b', body: 'second thought', createdAt: 1, updatedAt: 1, version: 0 }, 0)
    await repository.addReadingEntry({ capture: { book: ref('one'), source: 'retroactive', requestId: 'first', date: '2026-11-07', startedAt: null, durationSeconds: 70 }, finished: false })
    const snapshot = await repository.readVaultReadingSnapshot('export-vault')

    const first = buildLocalArchiveExport(snapshot, { scope: 'all', bookId: 'one' })
    expect(first.books).toEqual([])
    expect(first.reviews).toEqual([])
    expect(first.sessions).toHaveLength(1)
    expect(first.durationFacts).toEqual([expect.objectContaining({ archiveId: 'one', granularity: 'book_day', date: '2026-11-07', durationSeconds: 70 })])

    const second = buildLocalArchiveExport(snapshot, { scope: 'all', bookId: 'two' })
    expect(second.books?.map((book) => book.bookId)).toEqual(['two'])
    expect(second.sessions).toEqual([])
    expect(second.durationFacts).toEqual([])
  })
})
