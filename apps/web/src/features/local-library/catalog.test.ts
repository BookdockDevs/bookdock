import { IDBFactory, IDBObjectStore } from 'fake-indexeddb'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import type { ClientBook, ClientOrganization } from '@bookdock/shared'
import { classificationValueKey, parseLibrarySearch } from '@bookdock/shared'

import type { CatalogQuery } from '../reading-data/catalog'
import { catalogQueryKey } from '../reading-data/catalog'
import { localCatalogOperations } from './catalog'
import { LocalLibraryRepository } from './repository'

const scope = { kind: 'local' as const, vaultId: 'device' }
const query: CatalogQuery = { page: 1, pageSize: 24, search: '', sortBy: 'title', sortOrder: 'asc', shelfId: null, tagId: null, format: null, readStatus: null }
const book: ClientBook = { ref: { scope, bookId: 'same-id' }, title: 'Lighthouse', authors: ['Author'], format: 'epub', content: null, availability: 'available', size: 3, createdAt: 1, updatedAt: 1, version: 0 }
book.content = { book: book.ref, contentId: 'content' }
const categoryRoot = classificationValueKey('category', ['Fiction'])
const categoryChild = classificationValueKey('category', ['Fiction', 'Adventure'])
const organization: ClientOrganization = { version: 0, shelves: [
  { id: 'shelf', name: 'Shelf', pinned: false, hidden: false, sortOrder: 0, createdAt: 1, updatedAt: 1 },
], valueState: [
  { value: 'Favorites', kind: 'tag', pinned: false, hidden: false, sortOrder: 0, createdAt: 1, updatedAt: 1 },
  { value: categoryRoot, kind: 'category', pinned: false, hidden: false, sortOrder: 0, createdAt: 1, updatedAt: 1 },
  { value: categoryChild, kind: 'category', pinned: false, hidden: false, sortOrder: 0, createdAt: 1, updatedAt: 1 },
] }
let repository: LocalLibraryRepository
beforeEach(() => { vi.stubGlobal('indexedDB', new IDBFactory()); vi.stubGlobal('crypto', webcrypto); vi.stubGlobal('Blob', NativeBlob); repository = new LocalLibraryRepository('catalog') })
afterEach(async () => { await repository.close(); vi.unstubAllGlobals() })

describe('scoped catalog operations', () => {
  it('excludes newer unopened imports before paging Recently Read', async () => {
    await repository.addBook(book, new Blob(['abc']))
    await repository.saveState({ book: book.ref, readStatus: 'reading', position: null, fraction: 0,
      coverage: { content: book.content!, fraction: 0, available: true }, lastReadAt: 10, updatedAt: 10, version: 0 }, 0)
    const ref = { scope, bookId: 'new' }
    await repository.addBook({ ...book, ref, createdAt: 20, content: { book: ref, contentId: 'new' } }, new Blob(['xyz']))
    const result = await localCatalogOperations(scope, repository).list({
      ...query, sortBy: 'lastReadAt', sortOrder: 'desc', pageSize: 1, readStatus: 'reading', hasLastReadAt: true,
    })
    expect(result.total).toBe(1)
    expect(result.entries[0]?.book.ref).toEqual(book.ref)
  })

  it('rejects invalid initial placement without promoting the file, digest or cover', async () => {
    const writes = vi.spyOn(IDBObjectStore.prototype, 'put')
    try {
      await expect(repository.addBook({ ...book, catalog: { shelfId: 'missing-shelf' } }, new Blob(['abc']), new Blob(['cover']))).rejects.toMatchObject({ category: 'invalid-input' })
      expect(writes).not.toHaveBeenCalled()
      expect(await repository.listBooks(scope.vaultId)).toEqual([])
      expect(await repository.getCover(book.ref)).toBeNull()
      await repository.saveOrganization(scope.vaultId, organization, 0)
      await repository.addBook({ ...book, catalog: { shelfId: 'shelf' } }, new Blob(['abc']), new Blob(['cover']))
      expect((await repository.getBook(book.ref)).catalog?.shelfId).toBe('shelf')
      expect((await repository.getFile(book.ref)).size).toBe(3)
    } finally { writes.mockRestore() }
  })

  it('rolls back the first written book when a later selected book has a stale version', async () => {
    await repository.addBook(book, new Blob(['abc']))
    const secondRef = { scope, bookId: 'second' }
    await repository.addBook({ ...book, ref: secondRef, content: { book: secondRef, contentId: 'second-content' } }, new Blob(['xyz']))
    const operations = localCatalogOperations(scope, repository)
    const selected = await operations.selection([book.ref.bookId, secondRef.bookId])
    expect(selected[0]).not.toHaveProperty('bookVersionId')
    expect(selected[0]).not.toHaveProperty('versionCount')
    expect(selected[0]).not.toHaveProperty('kind')
    await repository.updateMetadata(secondRef, { title: 'Concurrent edit' }, 0)
    const writes = vi.spyOn(IDBObjectStore.prototype, 'put')
    try {
      await expect(operations.updateSelection(selected, { pinned: true })).rejects.toMatchObject({ category: 'conflict' })
      expect(writes.mock.calls.map(([value]) => value)).toContainEqual(expect.objectContaining({ ref: book.ref, version: 1, catalog: expect.objectContaining({ pinnedAt: expect.any(Number) }) }))
    } finally { writes.mockRestore() }
    expect(await repository.getBook(book.ref)).toMatchObject({ version: 0 })
    expect((await repository.getBook(book.ref)).catalog?.pinnedAt).toBeUndefined()
    expect(await repository.getBook(secondRef)).toMatchObject({ title: 'Concurrent edit', version: 1 })
    await operations.updateSelection(await operations.selection([book.ref.bookId, secondRef.bookId]), { pinned: true })
    expect((await repository.getBook(book.ref)).catalog?.pinnedAt).toBeTypeOf('number')
    expect((await repository.getBook(secondRef)).catalog?.pinnedAt).toBeTypeOf('number')
  })

  it('rolls back invalid metadata and cover changes', async () => {
    await repository.addBook(book, new Blob(['abc']), new Blob(['old']))
    await expect(repository.updateMetadata(book.ref, { title: 'Rejected', catalog: { categoryPath: ['Fiction', 'Adventure', 'Extra'] } }, 0, new Blob(['replacement']))).rejects.toMatchObject({ category: 'invalid-input' })
    expect((await repository.getOrganization(scope.vaultId)).valueState).toEqual([])
    expect((await repository.getBook(book.ref))).toMatchObject({ title: 'Lighthouse', version: 0 })
    expect((await repository.getCover(book.ref))?.size).toBe(3)
    await repository.updateMetadata(book.ref, { catalog: { categoryPath: ['Fiction', 'Adventure'], tags: ['Favorite'] } }, 0)
    expect((await repository.getBook(book.ref)).catalog).toMatchObject({ categoryPath: ['Fiction', 'Adventure'], tags: ['Favorite'] })
  })

  it('retains v2 records across catalog edits, cover promotion and reopening', async () => {
    await repository.addBook(book, new Blob(['abc']), new Blob(['old']))
    await repository.saveOrganization(scope.vaultId, organization, 0)
    const operations = localCatalogOperations(scope, repository)
    const next = await operations.update(book.ref, { title: 'Updated', catalog: { metadata: { publisher: 'Publisher' }, shelfId: 'shelf', categoryPath: ['Fiction', 'Adventure'], tags: ['Favorites'] } }, 0, new Blob(['new-cover']))
    expect(next.version).toBe(1)
    await repository.close()
    expect((await operations.detail(book.ref)).metadata?.publisher).toBe('Publisher')
    expect((await repository.getCover(book.ref))?.size).toBe(9)
    expect((await repository.getFile(book.ref)).size).toBe(3)
    await expect(operations.update(book.ref, { title: 'stale' }, 0, null)).rejects.toMatchObject({ category: 'conflict' })
    expect((await repository.getCover(book.ref))?.size).toBe(9)
  })

  it('rejects another vault and rolls back invalid organization with its cover', async () => {
    await repository.addBook(book, new Blob(['abc']), new Blob(['old']))
    const operations = localCatalogOperations(scope, repository)
    await expect(operations.detail({ ...book.ref, scope: { kind: 'local', vaultId: 'other' } })).rejects.toThrow('different data source')
    await expect(operations.update(book.ref, { title: 'Rejected', catalog: { categoryPath: ['a', 'b', 'c'] } }, 0, null)).rejects.toMatchObject({ category: 'invalid-input' })
    expect((await repository.getBook(book.ref)).title).toBe('Lighthouse')
    expect((await repository.getCover(book.ref))?.size).toBe(3)
  })

  it('supports compound search, descendant categories, hidden taxonomy and stable pagination', async () => {
    await repository.addBook(book, new Blob(['abc']))
    await repository.saveOrganization(scope.vaultId, organization, 0)
    await repository.updateMetadata(book.ref, { catalog: { categoryPath: ['Fiction', 'Adventure'], tags: ['Favorites'] } }, 0)
    const second = { ...book, ref: { scope, bookId: 'second' }, title: 'Another', content: null, size: null }
    await repository.addBook({ ...second, content: { book: second.ref, contentId: 'second-content' } }, new Blob(['xyz']))
    await repository.updateMetadata(second.ref, { catalog: { categoryPath: ['Science'], tags: ['none'] } }, 0)
    const operations = localCatalogOperations(scope, repository)
    expect((await operations.list({ ...query, category: ['Fiction'] })).entries.map((row) => row.book.ref.bookId)).toEqual(['same-id'])
    expect((await operations.list({ ...query, expression: JSON.stringify(parseLibrarySearch('tag:Favorites & !author:Other')) })).total).toBe(1)
    expect((await operations.list({ ...query, expression: JSON.stringify({ kind: 'field', field: 'category', value: categoryRoot, id: categoryRoot, start: 0, end: 1 }) })).entries.map((row) => row.book.ref.bookId)).toEqual(['same-id'])
    expect((await operations.list({ ...query, expression: JSON.stringify({ kind: 'field', field: 'tag', value: 'none', id: 'none', start: 0, end: 1 }) })).entries.map((row) => row.book.ref.bookId)).toEqual(['second'])
    const page = await operations.list({ ...query, pageSize: 1 })
    expect(page.total).toBe(2)
    expect(page.totalSize).toBeNull()
    expect(page.entries[0].book.title).toBe('Another')
    const currentOrganization = await repository.getOrganization(scope.vaultId)
    await repository.saveOrganization(scope.vaultId, { ...currentOrganization, valueState: currentOrganization.valueState.map((item) => ({ ...item, hidden: item.value === categoryRoot })) }, currentOrganization.version)
    expect((await operations.list(query)).total).toBe(1)
    expect((await operations.list({ ...query, showHidden: true })).total).toBe(2)
  })

  it('matches series in basic searchScope and metadata/taxonomy only in full searchScope', async () => {
    await repository.addBook(book, new Blob(['abc']))
    await repository.saveOrganization(scope.vaultId, organization, 0)
    await repository.updateMetadata(book.ref, {
      catalog: {
        shelfId: 'shelf',
        categoryPath: ['Fiction', 'Adventure'],
        tags: ['Favorites'],
        metadata: {
          series: 'Foundation Saga',
          description: 'Galactic empire chronicle',
          publisher: 'Starlight Press',
          isbn: '9780000000001',
          subjects: ['Space Opera'],
        },
      },
    }, 0)
    const operations = localCatalogOperations(scope, repository)
    expect((await operations.list({ ...query, search: 'Foundation' })).total).toBe(1)
    expect((await operations.list({ ...query, search: 'Galactic' })).total).toBe(0)
    expect((await operations.list({ ...query, search: 'Starlight' })).total).toBe(0)
    expect((await operations.list({ ...query, search: 'Adventure' })).total).toBe(0)
    expect((await operations.list({ ...query, search: 'Favorites' })).total).toBe(0)

    expect((await operations.list({ ...query, search: 'Galactic', searchScope: 'full' })).total).toBe(1)
    expect((await operations.list({ ...query, search: 'Starlight', searchScope: 'full' })).total).toBe(1)
    expect((await operations.list({ ...query, search: '9780000000001', searchScope: 'full' })).total).toBe(1)
    expect((await operations.list({ ...query, search: 'Space Opera', searchScope: 'full' })).total).toBe(1)
    expect((await operations.list({ ...query, search: 'Adventure', searchScope: 'full' })).total).toBe(1)
    expect((await operations.list({ ...query, search: 'Favorites', searchScope: 'full' })).total).toBe(1)
    expect((await operations.list({ ...query, search: 'epub', searchScope: 'full' })).total).toBe(0)
  })

  it('renames a category branch and its sidebar preferences in one vault operation', async () => {
    await repository.addBook(book, new Blob(['abc']))
    const withPreferences = { ...organization, valueState: organization.valueState.map((state) => ({ ...state, pinned: true })) }
    await repository.saveOrganization(scope.vaultId, withPreferences, 0)
    await repository.updateMetadata(book.ref, { catalog: { categoryPath: ['Fiction', 'Adventure'] } }, 0)
    await localCatalogOperations(scope, repository).rewriteValue('category', categoryRoot, JSON.stringify(['Novel']))

    expect((await repository.getBook(book.ref)).catalog?.categoryPath).toEqual(['Novel', 'Adventure'])
    expect((await repository.getOrganization(scope.vaultId)).valueState).toEqual(expect.arrayContaining([
      expect.objectContaining({ kind: 'category', value: '["Novel"]', pinned: true }),
      expect.objectContaining({ kind: 'category', value: '["Novel","Adventure"]', pinned: true }),
    ]))
  })

  it('moves a category leaf to a different parent', async () => {
    await repository.addBook(book, new Blob(['abc']))
    await repository.updateMetadata(book.ref, { catalog: { categoryPath: ['Fiction', 'Adventure'] } }, 0)
    await localCatalogOperations(scope, repository).rewriteValue('category', categoryChild, JSON.stringify(['Science', 'Adventure']))
    expect((await repository.getBook(book.ref)).catalog?.categoryPath).toEqual(['Science', 'Adventure'])
  })

  it('clears removed memberships atomically and rejects cycles and stale organization', async () => {
    await repository.addBook(book, new Blob(['abc']))
    await repository.saveOrganization(scope.vaultId, organization, 0)
    await repository.updateMetadata(book.ref, { catalog: { shelfId: 'shelf', tags: ['Favorites'] } }, 0)
    const beforeClear = await repository.getOrganization(scope.vaultId)
    await repository.saveOrganization(scope.vaultId, { version: beforeClear.version, shelves: [], valueState: [] }, beforeClear.version)
    expect((await repository.getBook(book.ref)).catalog).toMatchObject({ shelfId: null, tags: ['Favorites'] })
    await expect(repository.updateMetadata(book.ref, { title: 'stale' }, 1)).rejects.toMatchObject({ category: 'conflict' })
    const afterClear = await repository.getOrganization(scope.vaultId)
    await expect(repository.saveOrganization(scope.vaultId, organization, afterClear.version - 1)).rejects.toMatchObject({ category: 'conflict' })
    await expect(repository.saveOrganization(scope.vaultId, { ...organization, valueState: [{ ...organization.valueState[0]!, value: '' }] }, afterClear.version)).rejects.toThrow()
    expect((await repository.getOrganization(scope.vaultId)).valueState).toEqual([])
  })

  it('keeps missing state unknown and scopes same raw IDs by vault, account and guest', async () => {
    await repository.addBook(book, new Blob(['abc']))
    const operations = localCatalogOperations(scope, repository)
    const page = await operations.list(query)
    expect(page.entries[0]).toMatchObject({ state: null, metadata: null })
    expect(page.entries[0]).not.toHaveProperty('remote')
    const keys = [scope, { kind: 'local', vaultId: 'other' }, { kind: 'remote', connectionId: 'same', accountId: 'a' }, { kind: 'remote', connectionId: 'same', accountId: 'b' }, { kind: 'remote-guest', connectionId: 'same', guestScopeId: 'g' }] as const
    expect(new Set(keys.map((value) => JSON.stringify(catalogQueryKey(value, 'book', 'same-id')))).size).toBe(keys.length)
    const controller = new AbortController(); controller.abort()
    await expect(operations.list(query, controller.signal)).rejects.toThrow()
  })

  it('batch reads local covers in one call', async () => {
    await repository.addBook(book, new Blob(['abc']), new Blob(['cover-one']))
    const second = { ...book, ref: { scope, bookId: 'second' }, title: 'Second', content: { book: { scope, bookId: 'second' }, contentId: 'c2' } }
    await repository.addBook(second, new Blob(['xyz']))
    const operations = localCatalogOperations(scope, repository)
    const covers = await operations.getCovers([book.ref, second.ref])
    expect(covers.get('same-id')?.size).toBe(9)
    expect(covers.get('second')).toBeNull()
  })
})
import { Blob as NativeBlob } from 'node:buffer'
import { webcrypto } from 'node:crypto'

