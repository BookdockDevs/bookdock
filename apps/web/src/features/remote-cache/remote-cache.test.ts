import { Blob as NativeBlob, File as NativeFile } from 'node:buffer'
import { webcrypto } from 'node:crypto'

import { IDBFactory, IDBObjectStore } from 'fake-indexeddb'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import type { AnnotationRes, BookDetailRes, ReadingProgressRes } from '@bookdock/shared'

import { ApiError } from '@/api/client'
import { useAuthStore } from '@/stores/auth.store'
import { useToastStore } from '@/stores/toast.store'

import { remoteReaderSession } from '../reading-data/remote-reader-session'
import { applyOfflineNoteOps, flushRemoteOfflineOutbox, initRemoteOfflineSync, isOfflineOrNetworkError, mergePendingProgress } from './offline-sync'
import { RemoteBookCacheRepository, remoteBookCache, remoteCacheScopeKey } from './remote-book-cache'
import { useRemoteCacheStore } from './remote-cache.store'

const apiGetMock = vi.fn()
const apiPostMock = vi.fn()
const apiPutMock = vi.fn()
const apiPatchMock = vi.fn()
const apiDeleteMock = vi.fn()
const apiUploadMock = vi.fn()

vi.mock('@/api/client', async (original) => ({
  ...await original<typeof import('@/api/client')>(),
  BASE_URL: '/api/v1',
  apiGet: (...args: unknown[]) => apiGetMock(...args),
  apiPost: (...args: unknown[]) => apiPostMock(...args),
  apiPut: (...args: unknown[]) => apiPutMock(...args),
  apiPatch: (...args: unknown[]) => apiPatchMock(...args),
  apiDelete: (...args: unknown[]) => apiDeleteMock(...args),
  apiUpload: (...args: unknown[]) => apiUploadMock(...args),
}))

function makeDetail(overrides: Partial<BookDetailRes> = {}): BookDetailRes {
  return {
    id: 'book-1',
    title: 'Server Book',
    author: 'Writer',
    authors: ['Writer'],
    format: 'epub',
    coverKey: null,
    size: 12,
    readStatus: 'reading',
    progress: 10,
    createdAt: 1000,
    updatedAt: 2000,
    shelfId: null,
    effectiveHidden: false,
    hiddenReason: null,
    revisionId: 'rev-1',
    filePath: 'blob://rev-1',
    meta: {},
    readerSettings: {},
    ...overrides,
  }
}

let repository: RemoteBookCacheRepository

beforeEach(async () => {
  vi.stubGlobal('indexedDB', new IDBFactory())
  vi.stubGlobal('crypto', webcrypto)
  vi.stubGlobal('Blob', NativeBlob)
  vi.stubGlobal('File', NativeFile)
  apiGetMock.mockReset()
  apiPostMock.mockReset()
  apiPutMock.mockReset()
  apiPatchMock.mockReset()
  apiDeleteMock.mockReset()
  apiUploadMock.mockReset()
  useToastStore.setState({ toasts: [] })
  useAuthStore.setState({ user: { id: 'u1', username: 'alice', role: 'owner' } })
  useRemoteCacheStore.setState({ scopeKey: remoteCacheScopeKey('u1'), tasks: {}, pendingSync: {} })
  repository = new RemoteBookCacheRepository('remote-cache-test')
})

afterEach(async () => {
  await repository.close()
  await remoteBookCache.close()
  vi.unstubAllGlobals()
})

describe('RemoteBookCacheRepository', () => {
  it('stores, reads, updates prompt revision, and deletes cached snapshots', async () => {
    const scope = remoteCacheScopeKey('u1')
    const detail = makeDetail()
    await repository.saveBook(
      {
        bookId: 'book-1',
        scopeKey: scope,
        revisionId: 'rev-1',
        contentUpdatedAt: 2000,
        format: 'epub',
        title: 'Server Book',
        size: 9,
        cachedAt: 3000,
        updatedAt: 3000,
        promptedUpdateRevisionId: null,
        detail,
        chapters: [],
        progress: null,
        notes: [],
        replacements: [],
      },
      new Blob(['epub-body']),
      new Blob(['cover-body']),
    )

    const loaded = await repository.getBook(scope, 'book-1')
    expect(await loaded?.file.text()).toBe('epub-body')
    expect(await loaded?.cover?.text()).toBe('cover-body')

    await repository.markUpdatePrompted(scope, 'book-1', 'rev-2')
    expect((await repository.getBookRecord(scope, 'book-1'))?.promptedUpdateRevisionId).toBe('rev-2')

    await repository.removeBook(scope, 'book-1')
    expect(await repository.getBook(scope, 'book-1')).toBeNull()
  })

  it('coalesces create+update and cancels create+delete note ops with staged images', async () => {
    const scope = remoteCacheScopeKey('u1')
    await repository.stageOutboxImage(scope, 'book-1', 'pending-img-1', new Blob(['img']))
    const baseNote: AnnotationRes = {
      id: 'tmp-1',
      userId: 'u1',
      bookId: 'book-1',
      type: 'idea',
      text: 'Quote',
      note: 'Initial',
      cfi: 'epubcfi(/6/2)',
      chapter: 'Ch 1',
      createdAt: 100,
      updatedAt: 100,
    }
    await repository.enqueueNoteOp(scope, 'book-1', {
      type: 'create',
      tempId: 'tmp-1',
      body: { type: 'idea', text: 'Quote', note: 'Initial', cfi: 'epubcfi(/6/2)', chapter: 'Ch 1' },
      pendingImageIds: ['pending-img-1'],
      optimistic: baseNote,
      createdAt: 100,
    })
    await repository.enqueueNoteOp(scope, 'book-1', {
      type: 'update',
      noteId: 'tmp-1',
      body: { note: 'Edited offline' },
      updatedAt: 200,
    })

    let ops = await repository.getPendingNoteOps(scope, 'book-1')
    expect(ops).toHaveLength(1)
    expect(ops[0]).toMatchObject({ type: 'create', body: { note: 'Edited offline' } })
    expect(applyOfflineNoteOps([], ops)[0]?.note).toBe('Edited offline')

    await repository.enqueueNoteOp(scope, 'book-1', {
      type: 'delete',
      noteId: 'tmp-1',
      deletedAt: 300,
    })
    ops = await repository.getPendingNoteOps(scope, 'book-1')
    expect(ops).toEqual([])
    expect(await repository.getOutboxImage(scope, 'book-1', 'pending-img-1')).toBeNull()
  })

  it('preserves newer pending progress when an older request is acknowledged', async () => {
    const scope = remoteCacheScopeKey('u1')
    const confirmed = { id: 'p1', bookId: 'book-1', cfi: 'epubcfi(/6/2)', percent: 10, updatedAt: 2000 } satisfies ReadingProgressRes
    await repository.savePendingProgress({
      bookId: 'book-1',
      scopeKey: scope,
      revisionId: 'rev-1',
      body: { cfi: 'epubcfi(/6/8)', percent: 75, fraction: 0.75, revisionId: 'rev-1', requestId: 'new' },
      updatedAt: 5000,
    })
    await repository.finishPendingProgress({
      bookId: 'book-1', scopeKey: scope, revisionId: 'rev-1', body: { percent: 10, requestId: 'old' }, updatedAt: 5000,
    }, confirmed)
    const merged = mergePendingProgress(confirmed, await repository.getPendingProgress(scope, 'book-1'))
    expect(merged?.percent).toBe(75)
  })
})

describe('useRemoteCacheStore & offline sync', () => {
  it('loads pending-write status at startup without enumerating cached book records', async () => {
    const scopeKey = remoteCacheScopeKey('u1')
    await remoteBookCache.savePendingProgress({
      bookId: 'book-1', scopeKey, revisionId: 'rev-1', updatedAt: 4000,
      body: { cfi: 'epubcfi(/6/6)', percent: 60, revisionId: 'rev-1' },
    })
    const readAll = vi.spyOn(IDBObjectStore.prototype, 'getAll')
    const connection = vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    const stopSync = initRemoteOfflineSync()
    try {
      await vi.waitFor(() => expect(useRemoteCacheStore.getState().pendingSync).toEqual({ 'book-1': 1 }))
      expect(readAll).not.toHaveBeenCalled()
    } finally {
      stopSync()
      readAll.mockRestore()
      connection.mockRestore()
    }
  })

  it('downloads and caches a server book with progress tracking and supports removal', async () => {
    const detail = makeDetail()
    apiGetMock.mockImplementation(async (url: string) => {
      if (url === '/books/book-1') return { data: detail }
      if (url === '/books/book-1/chapters') return { data: [] }
      if (url === '/progress/book-1') return { data: null }
      if (url === '/annotations/book/book-1') return { data: [] }
      if (url.startsWith('/replacements')) return { data: [] }
      return { data: null }
    })

    const payloadBytes = new TextEncoder().encode('cached-epub-content')
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(payloadBytes.slice(0, 6))
        controller.enqueue(payloadBytes.slice(6))
        controller.close()
      },
    })
    vi.stubGlobal('fetch', vi.fn(async () => new Response(stream, {
      status: 200,
      headers: { 'content-length': String(payloadBytes.byteLength) },
    })))

    const ok = await useRemoteCacheStore.getState().cacheBook(
      { id: 'book-1', title: 'Server Book', format: 'epub', size: payloadBytes.byteLength, revisionId: 'rev-1' },
      'u1',
      false,
      repository,
    )
    expect(ok).toBe(true)
    expect(useRemoteCacheStore.getState().tasks['book-1']).toBeUndefined()

    const loaded = await repository.getBook(remoteCacheScopeKey('u1'), 'book-1')
    expect(loaded?.record.revisionId).toBe('rev-1')
    expect(await loaded?.file.text()).toBe('cached-epub-content')

    await useRemoteCacheStore.getState().removeCache('book-1', 'u1', repository)
    expect(await repository.getBookRecord(remoteCacheScopeKey('u1'), 'book-1')).toBeNull()
  })

  it('flushes queued progress and note ops including staged images when back online', async () => {
    const scope = remoteCacheScopeKey('u1')
    await repository.saveBook(
      {
        bookId: 'book-1',
        scopeKey: scope,
        revisionId: 'rev-1',
        contentUpdatedAt: 2000,
        format: 'epub',
        title: 'Server Book',
        size: 4,
        cachedAt: 1000,
        updatedAt: 1000,
        promptedUpdateRevisionId: null,
        detail: makeDetail(),
        chapters: [],
        progress: null,
        notes: [],
        replacements: [],
      },
      new Blob(['epub']),
    )
    await repository.savePendingProgress({
      bookId: 'book-1',
      scopeKey: scope,
      revisionId: 'rev-1',
      body: { cfi: 'epubcfi(/6/6)', percent: 60, fraction: 0.6, revisionId: 'rev-1' },
      updatedAt: 4000,
    })
    await repository.stageOutboxImage(scope, 'book-1', 'pending-1', new Blob(['png-bytes'], { type: 'image/webp' }))
    await repository.enqueueNoteOp(scope, 'book-1', {
      type: 'create',
      tempId: 'tmp-note-1',
      body: { type: 'idea', text: 'Excerpt', note: 'Offline idea', cfi: 'epubcfi(/6/6)', chapter: 'Ch 3', draftId: 'draft-1' },
      pendingImageIds: ['pending-1'],
      optimistic: {
        id: 'tmp-note-1',
        userId: 'u1',
        bookId: 'book-1',
        type: 'idea',
        text: 'Excerpt',
        note: 'Offline idea',
        cfi: 'epubcfi(/6/6)',
        chapter: 'Ch 3',
        createdAt: 4000,
        updatedAt: 4000,
      },
      createdAt: 4000,
    })

    apiGetMock.mockResolvedValue({ data: null })
    apiPutMock.mockResolvedValue({ data: { id: 'p1', bookId: 'book-1', cfi: 'epubcfi(/6/6)', percent: 60, updatedAt: 4500 } })
    apiUploadMock.mockResolvedValue({ data: { id: 'srv-img-1' } })
    apiPostMock.mockRejectedValueOnce(new ApiError('UPSTREAM_TIMEOUT', 'Try again', undefined, 503))
      .mockResolvedValueOnce({ data: { id: 'srv-note-1', userId: 'u1', bookId: 'book-1', type: 'idea', createdAt: 4500, updatedAt: 4500 } })

    await flushRemoteOfflineOutbox('u1', 'book-1', repository)
    expect(await repository.getOutboxImage(scope, 'book-1', 'pending-1')).not.toBeNull()
    expect(await repository.getPendingNoteOps(scope, 'book-1')).toHaveLength(1)
    await flushRemoteOfflineOutbox('u1', 'book-1', repository)

    expect(apiPutMock).toHaveBeenCalledWith('/progress/book-1', expect.objectContaining({ percent: 60, expectedUpdatedAt: null }), { priority: 'background' })
    expect(apiUploadMock).toHaveBeenCalledTimes(1)
    expect(apiPostMock).toHaveBeenCalledWith(
      '/annotations/book/book-1',
      expect.objectContaining({ imageIds: ['srv-img-1'], note: 'Offline idea' }),
      { priority: 'background' },
    )
    expect(await repository.getPendingProgress(scope, 'book-1')).toBeNull()
    expect(await repository.getPendingNoteOps(scope, 'book-1')).toEqual([])
    expect(await repository.getOutboxImage(scope, 'book-1', 'pending-1')).toBeNull()
  })

  it('retains a guarded offline position after a server conflict', async () => {
    const scope = remoteCacheScopeKey('u1')
    const operation = {
      bookId: 'book-1',
      scopeKey: scope,
      revisionId: 'rev-1',
      body: { percent: 75, expectedUpdatedAt: 2000, requestId: 'offline-progress' },
      updatedAt: 5000,
    }
    await repository.savePendingProgress(operation)
    apiPutMock.mockRejectedValue(new ApiError('READING_PROGRESS_CONFLICT', 'Position changed', {}, 409))
    apiGetMock.mockResolvedValue({ data: { id: 'progress', bookId: 'book-1', updatedAt: 3000, percent: 20 } })
    await flushRemoteOfflineOutbox('u1', 'book-1', repository)

    expect(await repository.getPendingProgress(scope, 'book-1')).toBeNull()
    expect(await repository.getRejectedOperations(scope, 'book-1')).toEqual([
      { type: 'progress', reason: 'progressConflict', operation },
    ])
    expect(await repository.getRejectedOperations(remoteCacheScopeKey('u2'), 'book-1')).toEqual([])
    await flushRemoteOfflineOutbox('u1', 'book-1', repository)
    expect(apiPutMock).toHaveBeenCalledTimes(1)
  })

  it.each([false, true])('syncs navigation queued during an older progress write (lost response: %s)', async (loseResponse) => {
    const scope = remoteCacheScopeKey('u1')
    const older = {
      bookId: 'book-1', scopeKey: scope, revisionId: 'rev-1', updatedAt: 2500,
      body: { percent: 10, revisionId: 'rev-1', expectedUpdatedAt: 2000, requestId: 'older' },
    }
    const olderReceipt = { id: 'progress', bookId: 'book-1', percent: 10, updatedAt: 3000 }
    const newerReceipt = { ...olderReceipt, percent: 75, updatedAt: 4000 }
    const started = Promise.withResolvers<void>()
    const release = Promise.withResolvers<void>()
    await remoteBookCache.savePendingProgress(older)
    apiPutMock.mockImplementationOnce(async () => {
      started.resolve()
      await release.promise
      if (loseResponse) throw new ApiError('NETWORK_ERROR', 'Response lost', {}, 0)
      return { data: olderReceipt }
    })
    if (loseResponse) apiPutMock.mockResolvedValueOnce({ data: olderReceipt })
    apiPutMock.mockResolvedValueOnce({ data: newerReceipt })

    const flush = flushRemoteOfflineOutbox('u1', 'book-1')
    await started.promise
    try {
      const session = remoteReaderSession('book-1', false)
      const projected = await session.saveProgress({ percent: 75, revisionId: 'rev-1' })
      expect(projected.data?.percent).toBe(75)
      expect(apiPutMock).toHaveBeenCalledTimes(1)
    } finally {
      release.resolve()
      await flush
    }

    if (loseResponse) {
      expect((await remoteBookCache.getPendingProgress(scope, 'book-1'))?.body.percent).toBe(75)
      await remoteBookCache.close()
      await flushRemoteOfflineOutbox('u1', 'book-1')
      expect(apiPutMock.mock.calls[1]).toEqual(apiPutMock.mock.calls[0])
    }
    expect(apiPutMock).toHaveBeenCalledTimes(loseResponse ? 3 : 2)
    expect(apiPutMock).toHaveBeenLastCalledWith('/progress/book-1', expect.objectContaining({
      percent: 75, expectedUpdatedAt: 3000, revisionId: 'rev-1',
    }), { priority: 'background' })
    expect(await remoteBookCache.getPendingProgress(scope, 'book-1')).toBeNull()
    expect(await remoteBookCache.getRejectedOperations(scope, 'book-1')).toEqual([])
  })

  it('retains a terminal annotation operation and acknowledges only a verified missing annotation', async () => {
    const scope = remoteCacheScopeKey('u1')
    const update = { type: 'update', opId: 'edit-1', noteId: 'note-1', body: { note: 'Keep this draft' }, updatedAt: 5000 } as const
    const remove = { type: 'delete', opId: 'delete-1', noteId: 'note-2', deletedAt: 5100 } as const
    await repository.enqueueNoteOp(scope, 'book-1', update)
    await repository.enqueueNoteOp(scope, 'book-1', remove)
    apiPutMock.mockRejectedValue(new ApiError('READER_REVISION_CHANGED', 'Changed', undefined, 409))
    apiDeleteMock.mockRejectedValue(new ApiError('ANNOTATION_NOT_FOUND', 'Missing', undefined, 404))

    await flushRemoteOfflineOutbox('u1', 'book-1', repository)

    expect(await repository.getPendingNoteOps(scope, 'book-1')).toEqual([])
    expect(await repository.getRejectedOperations(scope, 'book-1')).toEqual([
      { type: 'note', reason: 'revisionChanged', operation: update },
    ])
  })

  it('uses the last observed server version when a reader saves again', async () => {
    const session = remoteReaderSession('book-1', false)
    apiGetMock.mockResolvedValue({ data: { id: 'progress', bookId: 'book-1', updatedAt: 2000, percent: 10 } })
    apiPutMock.mockResolvedValueOnce({ data: { id: 'progress', bookId: 'book-1', updatedAt: 3000, percent: 20 } })
      .mockResolvedValueOnce({ data: { id: 'progress', bookId: 'book-1', updatedAt: 4000, percent: 30 } })
    await session.getProgress()
    await session.saveProgress({ percent: 20 })
    await session.saveProgress({ percent: 30 })

    expect(apiPutMock).toHaveBeenNthCalledWith(1, '/progress/book-1',
      expect.objectContaining({ percent: 20, expectedUpdatedAt: 2000, expectedUserId: 'u1' }))
    expect(apiPutMock).toHaveBeenNthCalledWith(2, '/progress/book-1',
      expect.objectContaining({ percent: 30, expectedUpdatedAt: 3000, expectedUserId: 'u1' }))
  })

  it('does not retry a stale position or a queued save after a conflict, then accepts new navigation', async () => {
    const session = remoteReaderSession('book-1', false)
    const remote = { id: 'progress', bookId: 'book-1', updatedAt: 3000, percent: 70 }
    apiGetMock.mockResolvedValueOnce({ data: { ...remote, updatedAt: 2000, percent: 10 } })
      .mockResolvedValue({ data: remote })
    apiPutMock.mockRejectedValueOnce(new ApiError('READING_PROGRESS_CONFLICT', 'Position changed', {}, 409))
      .mockResolvedValueOnce({ data: { ...remote, updatedAt: 4000, percent: 40 } })
    await session.getProgress()

    const conflict = session.saveProgress({ percent: 20 })
    const buffered = session.saveProgress({ percent: 30 })
    await expect(conflict).rejects.toMatchObject({ code: 'READING_PROGRESS_CONFLICT' })
    await expect(buffered).rejects.toMatchObject({ name: 'AbortError' })
    expect(apiPutMock).toHaveBeenCalledTimes(1)

    const latest = await session.readLatestProgress(new AbortController().signal)
    expect(latest).toEqual(remote)
    expect(latest && session.acceptRemoteProgress(latest)).toBe(true)
    await session.saveProgress({ percent: 40 })
    expect(apiPutMock).toHaveBeenLastCalledWith('/progress/book-1',
      expect.objectContaining({ percent: 40, expectedUpdatedAt: 3000 }))
  })

  it('preserves an existing server position when a legacy offline write has no base version', async () => {
    const scope = remoteCacheScopeKey('u1')
    const operation = { bookId: 'book-1', scopeKey: scope, revisionId: 'rev-1', body: { percent: 75 }, updatedAt: 5000 }
    await repository.savePendingProgress(operation)
    apiGetMock.mockResolvedValue({ data: { id: 'progress', bookId: 'book-1', updatedAt: 3000, percent: 20 } })
    await flushRemoteOfflineOutbox('u1', 'book-1', repository)
    expect(apiPutMock).not.toHaveBeenCalled()
    expect(await repository.getRejectedOperations(scope, 'book-1')).toEqual([
      { type: 'progress', reason: 'progressConflict', operation },
    ])
  })

  it('falls back to cached snapshot when offline and emits a one-time notice on server revision mismatch', async () => {
    const scope = remoteCacheScopeKey('u1')
    await remoteBookCache.saveBook(
      {
        bookId: 'book-1',
        scopeKey: scope,
        revisionId: 'rev-1',
        contentUpdatedAt: 2000,
        format: 'epub',
        title: 'Server Book',
        size: 4,
        cachedAt: 1000,
        updatedAt: 1000,
        promptedUpdateRevisionId: null,
        detail: makeDetail({ revisionId: 'rev-1' }),
        chapters: [],
        progress: null,
        notes: [],
        replacements: [],
      },
      new Blob(['epub']),
    )

    apiGetMock.mockResolvedValue({ data: makeDetail({ revisionId: 'rev-2' }) })
    const session = remoteReaderSession('book-1', false)
    const first = await session.getBook()
    expect(first.data.revisionId).toBe('rev-2')
    expect(useToastStore.getState().toasts).toHaveLength(1)

    await session.getBook()
    expect(useToastStore.getState().toasts).toHaveLength(1)

    apiGetMock.mockRejectedValueOnce(new ApiError('NETWORK_ERROR', 'offline', undefined, 0))
    const offline = await session.getBook()
    expect(offline.data.revisionId).toBe('rev-1')
  })

  it('rewrites pending note IDs atomically across flush restarts and does not mask 5xx errors as offline', async () => {
    expect(isOfflineOrNetworkError(new ApiError('INTERNAL_ERROR', 'Bad gateway', undefined, 502))).toBe(false)
    expect(isOfflineOrNetworkError(new ApiError('NETWORK_ERROR', 'offline', undefined, 0))).toBe(true)

    const scope = remoteCacheScopeKey('u1')
    await repository.enqueueNoteOp(scope, 'book-1', {
      opId: 'op-create',
      type: 'create',
      tempId: 'tmp-1',
      body: { type: 'idea', text: 'Excerpt', note: 'V1', cfi: 'epubcfi(/6/2)', chapter: 'Ch 1' },
      optimistic: {
        id: 'tmp-1',
        bookId: 'book-1',
        revisionId: null,
        cfiRange: 'epubcfi(/6/2)',
        cfiAnchor: null,
        type: 'idea',
        color: 'yellow',
        style: 'underline',
        text: 'Excerpt',
        contextText: null,
        note: 'V1',
        chapter: 'Ch 1',
        chapterHref: null,
        createdAt: 100,
        updatedAt: 100,
      },
      createdAt: 100,
    })
    apiPostMock.mockImplementationOnce(async () => {
      await repository.enqueueNoteOp(scope, 'book-1',
        { opId: 'op-update', type: 'update', noteId: 'tmp-1', body: { note: 'V2' }, updatedAt: 200 })
      return {
      data: {
        id: 'srv-note-99',
        bookId: 'book-1',
        revisionId: null,
        cfiRange: 'epubcfi(/6/2)',
        cfiAnchor: null,
        type: 'idea',
        color: 'yellow',
        style: 'underline',
        text: 'Excerpt',
        contextText: null,
        note: 'V1',
        chapter: 'Ch 1',
        chapterHref: null,
        createdAt: 100,
        updatedAt: 100,
      },
      }
    })
    apiPutMock.mockRejectedValueOnce(new ApiError('NETWORK_ERROR', 'offline', undefined, 0))

    await flushRemoteOfflineOutbox('u1', 'book-1', repository)
    const remaining = await repository.getPendingNoteOps(scope, 'book-1')
    expect(remaining).toHaveLength(1)
    expect(remaining[0]).toMatchObject({ type: 'update', noteId: 'srv-note-99', body: { note: 'V2' } })

    apiPutMock.mockResolvedValueOnce({
      data: {
        id: 'srv-note-99',
        bookId: 'book-1',
        revisionId: null,
        cfiRange: 'epubcfi(/6/2)',
        cfiAnchor: null,
        type: 'idea',
        color: 'yellow',
        style: 'underline',
        text: 'Excerpt',
        contextText: null,
        note: 'V2',
        chapter: 'Ch 1',
        chapterHref: null,
        createdAt: 100,
        updatedAt: 200,
      },
    })
    await flushRemoteOfflineOutbox('u1', 'book-1', repository)
    expect(apiPutMock).toHaveBeenLastCalledWith('/annotations/srv-note-99', { note: 'V2' }, { priority: 'background' })
    expect(await repository.getPendingNoteOps(scope, 'book-1')).toEqual([])
  })

  it('shows a one-time warning toast only when user-authored offline notes are terminally rejected', async () => {
    const scope = remoteCacheScopeKey('u1')
    useToastStore.setState({ toasts: [] })

    await repository.enqueueNoteOp(scope, 'book-1', {
      opId: 'op-note-1',
      type: 'create',
      tempId: 'tmp-note-1',
      body: {
        cfiRange: 'epubcfi(/6/2)',
        type: 'note',
        color: 'yellow',
        style: 'underline',
        text: 'Excerpt',
        note: 'My offline thought',
      },
      optimistic: {
        id: 'tmp-note-1',
        bookId: 'book-1',
        revisionId: 'rev-1',
        cfiRange: 'epubcfi(/6/2)',
        cfiAnchor: null,
        type: 'note',
        color: 'yellow',
        style: 'underline',
        text: 'Excerpt',
        contextText: null,
        note: 'My offline thought',
        chapter: null,
        chapterHref: null,
        createdAt: 100,
        updatedAt: 100,
      },
      createdAt: 100,
    })
    await repository.enqueueNoteOp(scope, 'book-1', {
      opId: 'op-hl-1',
      type: 'create',
      tempId: 'tmp-hl-1',
      body: {
        cfiRange: 'epubcfi(/6/4)',
        type: 'highlight',
        color: 'yellow',
        style: 'highlight',
        text: 'Plain highlight',
      },
      optimistic: {
        id: 'tmp-hl-1',
        bookId: 'book-1',
        revisionId: 'rev-1',
        cfiRange: 'epubcfi(/6/4)',
        cfiAnchor: null,
        type: 'highlight',
        color: 'yellow',
        style: 'highlight',
        text: 'Plain highlight',
        contextText: null,
        note: null,
        chapter: null,
        chapterHref: null,
        createdAt: 101,
        updatedAt: 101,
      },
      createdAt: 101,
    })

    apiPostMock
      .mockRejectedValueOnce(new ApiError('READER_REVISION_CHANGED', 'changed', undefined, 409))
      .mockRejectedValueOnce(new ApiError('READER_REVISION_CHANGED', 'changed', undefined, 409))

    await flushRemoteOfflineOutbox('u1', 'book-1', repository)

    const toasts = useToastStore.getState().toasts
    expect(toasts).toHaveLength(1)
    expect(toasts[0]).toMatchObject({
      type: 'warning',
      message: { key: 'reader.offlineNotesRejected', params: { count: 1 } },
    })

    // Subsequent flushes must not re-fire the warning.
    useToastStore.setState({ toasts: [] })
    await flushRemoteOfflineOutbox('u1', 'book-1', repository)
    expect(useToastStore.getState().toasts).toHaveLength(0)
  })
})
