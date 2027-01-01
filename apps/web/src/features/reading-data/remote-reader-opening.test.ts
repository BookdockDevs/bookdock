import { QueryClient } from '@tanstack/react-query'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import type { BookDetailRes, ReaderManifest, ReadingProgressRes } from '@bookdock/shared'

import { ApiError, apiGet, apiPut } from '@/api/client'
import { idbChapterTextStore } from '@/features/reader/lib/idb-chapter-store'
import { fetchReaderManifest, ReaderContentSession } from '@/features/reader/lib/reader-content-client'
import { remoteBookCache } from '@/features/remote-cache/remote-book-cache'
import { notify } from '@/lib/notifications'
import { getSessionEpoch, resetSessionScope } from '@/lib/session-scope'
import { useAuthStore } from '@/stores/auth.store'

import { fetchRemoteReaderOpening, invalidateReaderOpeningAfterEdit, personalOpeningQueryKey, readPersonalOpening } from './remote-reader-opening'
import { remoteReaderSession } from './remote-reader-session'

const idbStore = new Map<string, string>()

vi.mock('@/api/client', async (importOriginal) => ({
  ...await importOriginal<typeof import('@/api/client')>(),
  apiGet: vi.fn(),
  apiPut: vi.fn(),
}))

vi.mock('@/features/reader/lib/idb-chapter-store', async (importOriginal) => ({
  ...await importOriginal<typeof import('@/features/reader/lib/idb-chapter-store')>(),
  idbChapterTextStore: {
    get: vi.fn(async (key: string) => {
      const text = idbStore.get(key)
      return text === undefined ? undefined : { text, savedAt: 0, lastReadAt: 0 }
    }),
    put: vi.fn(async (key: string, text: string, canWrite?: () => boolean) => {
      if (canWrite && !canWrite()) return
      idbStore.set(key, text)
    }),
    enforceBudget: vi.fn(async () => {}),
    removeIfUnchanged: vi.fn(async (key: string, text: string) => {
      if (idbStore.get(key) === text) idbStore.delete(key)
    }),
  },
  clearReaderContentStore: vi.fn(async () => {}),
}))

vi.mock('@/lib/notifications', () => ({
  notify: { info: vi.fn(), error: vi.fn(), success: vi.fn() },
}))

const reader = { id: 'reader', username: 'Reader', role: 'member', avatarKey: null }
const otherReader = { id: 'other', username: 'Other', role: 'member', avatarKey: null }
const detail = {
  id: 'book',
  title: 'Book',
  format: 'epub',
  revisionId: 'rev-1',
  kind: 'personal',
  collected: true,
} as unknown as BookDetailRes

function makeManifest(revisionId = 'rev-1'): ReaderManifest {
  return {
    formatVersion: 1,
    bookId: 'book',
    revisionId,
    contentHash: 'hash-1',
    size: 120,
    entryCount: 1,
    opfPath: 'OEBPS/content.opf',
    navPath: null,
    ncxPath: null,
    generated: false,
    entries: [{
      path: 'OEBPS/ch1.xhtml',
      mediaType: 'application/xhtml+xml',
      size: 120,
      compressedSize: 60,
      compression: 'deflate',
    }],
    startupFiles: [],
    spine: [{ path: 'OEBPS/ch1.xhtml', mediaType: 'application/xhtml+xml', linear: true }],
  }
}

function seedPersonalSnapshot(userId = 'reader', revisionId = 'rev-1', progress: (
  Pick<ReadingProgressRes, 'cfi' | 'percent' | 'updatedAt' | 'progressRevisionId'>
  & Partial<Pick<ReadingProgressRes, 'locationAvailable' | 'positionFallback'>>
) | null = {
  cfi: 'epubcfi(/6/2)', percent: 0.2, updatedAt: 1000, progressRevisionId: revisionId,
}) {
  const scope = `u:${userId}`
  idbStore.set(`${scope}|manifest|book`, JSON.stringify(makeManifest(revisionId)))
  idbStore.set(
    `${scope}|book|${revisionId}|v1|markup-v3|no-resource-dimensions|OEBPS/ch1.xhtml`,
    '<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml"><body><p>Cached chapter</p></body></html>',
  )
  idbStore.set(
    `${scope}|personal-opening-v1|book`,
    JSON.stringify({
      details: { ...detail, revisionId },
      progress: progress ? { ...progress, positionAnchor: { revisionId, spineHref: 'OEBPS/ch1.xhtml' } } : null,
      fonts: [],
      replacements: [],
    }),
  )
}

beforeEach(() => {
  idbStore.clear()
  resetSessionScope()
})

afterEach(() => {
  useAuthStore.getState().clearAuth()
  vi.mocked(apiGet).mockReset()
  vi.mocked(apiPut).mockReset()
  vi.mocked(notify.info).mockReset()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

describe('remote reader opening', () => {
  it('joins the detail, progress, fonts and rules to one opening request', async () => {
    useAuthStore.getState().setAuth(reader)
    vi.mocked(apiGet).mockResolvedValue({ data: {
      book: detail, details: detail, progress: null, fonts: [], replacements: [], publication: { mode: 'file' },
    } })
    const session = remoteReaderSession('book', false, new QueryClient())
    expect(await Promise.all([
      session.getBook(), session.getProgress(), session.getOpeningFonts(), session.getOpeningReplacements(),
    ])).toEqual([{ data: detail }, { data: null }, [], []])
    expect(apiGet).toHaveBeenCalledTimes(1)
    expect(apiGet).toHaveBeenCalledWith('/books/book/reader/open?view=web&expectedUserId=reader', expect.anything())
  })

  it('uses the old detail route only when the opening route is unavailable', async () => {
    useAuthStore.getState().setAuth(reader)
    vi.mocked(apiGet)
      .mockRejectedValueOnce(new ApiError('UNKNOWN', 'Not Found', undefined, 404))
      .mockResolvedValueOnce({ data: detail })
    const session = remoteReaderSession('book', false, new QueryClient())
    expect(await session.getBook()).toEqual({ data: detail })
    expect(apiGet).toHaveBeenLastCalledWith('/books/book', undefined)
  })

  it('does not fall back after an explicit authorization denial', async () => {
    useAuthStore.getState().setAuth(reader)
    vi.mocked(apiGet).mockRejectedValue(new ApiError('BOOK_NOT_FOUND', 'Not Found', undefined, 404))
    const session = remoteReaderSession('book', false, new QueryClient())
    await expect(session.getBook()).rejects.toMatchObject({ code: 'BOOK_NOT_FOUND' })
    expect(apiGet).toHaveBeenCalledTimes(1)
  })

  it('resumes a cached personal book from the route lookup without reading the snapshot again', async () => {
    useAuthStore.getState().setAuth(reader)
    seedPersonalSnapshot('reader', 'rev-1')
    vi.mocked(idbChapterTextStore.get).mockClear()
    const client = new QueryClient()
    await client.fetchQuery({
      queryKey: personalOpeningQueryKey(getSessionEpoch(), 'reader', 'book'),
      queryFn: () => readPersonalOpening('book', 'reader'),
    })
    const session = remoteReaderSession('book', false, client, 'reader')

    const [bookRes, progressRes, fonts, replacements] = await Promise.all([
      session.getBook(),
      session.getProgress(),
      session.getOpeningFonts(),
      session.getOpeningReplacements(),
    ])
    expect(bookRes.data.revisionId).toBe('rev-1')
    expect(progressRes.data?.cfi).toBe('epubcfi(/6/2)')
    expect(fonts).toEqual([])
    expect(replacements).toEqual([])
    expect(apiGet).not.toHaveBeenCalled()
    expect(vi.mocked(idbChapterTextStore.get).mock.calls.filter(([key]) => key === 'u:reader|personal-opening-v1|book')).toHaveLength(1)

    const url = session.contentUrl(bookRes.data)
    const { manifest, epoch, accountScope } = await fetchReaderManifest(url)
    expect(manifest.revisionId).toBe('rev-1')
    const loader = new ReaderContentSession(manifest, accountScope, epoch, url)
    const network = vi.fn()
    vi.stubGlobal('fetch', network)
    const revalidation = new AbortController()
    vi.mocked(apiGet).mockImplementationOnce((_path, options) => new Promise((_resolve, reject) => {
      const signal = options instanceof AbortSignal ? options : options?.signal
      if (signal?.aborted) { reject(signal.reason); return }
      signal?.addEventListener('abort', () => reject(signal.reason), { once: true })
    }))
    const checking = session.readLatestProgress(revalidation.signal)
    await vi.waitFor(() => expect(apiGet).toHaveBeenCalledTimes(1))
    expect(await loader.loadText('OEBPS/ch1.xhtml')).toContain('Cached chapter')
    expect(network).not.toHaveBeenCalled()
    revalidation.abort()
    await expect(checking).rejects.toMatchObject({ name: 'AbortError' })
    loader.destroy()
  })

  it('uses the edited revision’s cached chapter when only a nearby position survives', async () => {
    useAuthStore.getState().setAuth(reader)
    const positionFallback = { cfi: 'epubcfi(/6/2!/4/6)', revisionId: 'rev-2', spineHref: 'OEBPS/ch1.xhtml' }
    const progress = { cfi: null, percent: 0, updatedAt: 2000, progressRevisionId: 'rev-1', locationAvailable: false }
    seedPersonalSnapshot('reader', 'rev-2', { ...progress, positionFallback })

    await expect(readPersonalOpening('book', 'reader')).resolves.toMatchObject({
      progress: { cfi: null, positionFallback },
      entry: { path: positionFallback.spineHref },
    })

    seedPersonalSnapshot('reader', 'rev-2', { ...progress, positionFallback: { ...positionFallback, revisionId: 'rev-3' } })
    await expect(readPersonalOpening('book', 'reader')).resolves.toBeNull()
  })

  it('clears live progress for the edited book and preserves other books’ progress', async () => {
    useAuthStore.getState().setAuth(reader)
    const client = new QueryClient()
    const edited = ['reader-live-progress', 'reader', 'book']
    const other = ['reader-live-progress', 'reader', 'other-book']
    client.setQueryData(edited, { cfi: 'epubcfi(/6/2)' })
    client.setQueryData(other, { cfi: 'epubcfi(/6/4)' })

    await invalidateReaderOpeningAfterEdit(client, 'book', 'reader', getSessionEpoch())

    expect(client.getQueryData(edited)).toBeUndefined()
    expect(client.getQueryData(other)).toEqual({ cfi: 'epubcfi(/6/4)' })
  })

  it('uses the server detail for later refreshes after a local start', async () => {
    useAuthStore.getState().setAuth(reader)
    seedPersonalSnapshot()
    const session = remoteReaderSession('book', false, new QueryClient(), 'reader')
    expect((await session.getBook()).data.title).toBe('Book')
    vi.mocked(apiGet).mockResolvedValueOnce({ data: { ...detail, title: 'Updated title' } })
    expect((await session.getBook()).data.title).toBe('Updated title')
  })

  it('restores a compatible queued location from cached chapter text', async () => {
    useAuthStore.getState().setAuth(reader)
    seedPersonalSnapshot()
    vi.spyOn(remoteBookCache, 'getPendingProgress').mockResolvedValue({
      bookId: 'book', scopeKey: 'scope', revisionId: 'rev-1', updatedAt: 2000,
      body: { expectedUpdatedAt: 1000, revisionId: 'rev-1', cfi: 'epubcfi(/6/2!/4/2)', chapterIndex: 0, percent: 35 },
    })
    const session = remoteReaderSession('book', false, new QueryClient(), 'reader')
    expect((await session.getProgress()).data).toMatchObject({ cfi: 'epubcfi(/6/2!/4/2)', percent: 35 })
    expect(apiGet).not.toHaveBeenCalled()
  })

  it('retains the combined request until its last reader consumer cancels', async () => {
    useAuthStore.getState().setAuth(reader)
    const client = new QueryClient()
    const first = new AbortController()
    const second = new AbortController()
    vi.mocked(apiGet).mockImplementation(() => new Promise(() => {}))
    const opening = fetchRemoteReaderOpening(client, 'book', 'reader', first.signal)
    const progress = fetchRemoteReaderOpening(client, 'book', 'reader', second.signal)
    await vi.waitFor(() => expect(apiGet).toHaveBeenCalledTimes(1))
    const requestOptions = vi.mocked(apiGet).mock.calls[0]?.[1]
    const requestSignal = requestOptions instanceof AbortSignal ? requestOptions : requestOptions?.signal
    first.abort()
    await expect(opening).rejects.toMatchObject({ name: 'AbortError' })
    expect(requestSignal?.aborted).toBe(false)
    second.abort()
    await expect(progress).rejects.toMatchObject({ name: 'AbortError' })
    expect(requestSignal?.aborted).toBe(true)
  })

  it('discards broken cached chapter text and downloads only the missing chapter after authorization', async () => {
    useAuthStore.getState().setAuth(reader)
    seedPersonalSnapshot()
    const chapterPath = 'OEBPS/ch1.xhtml'
    const key = `u:reader|book|rev-1|v1|markup-v3|no-resource-dimensions|${chapterPath}`
    idbStore.set(key, '<html><body>broken')
    vi.mocked(apiGet).mockResolvedValue({ data: {
      book: detail, details: detail, progress: null, replacements: [], fonts: [], publication: { mode: 'cached' },
    } })
    const session = remoteReaderSession('book', false, new QueryClient(), 'reader')
    const url = session.contentUrl((await session.getBook()).data)
    expect(idbStore.has(key)).toBe(false)
    const { manifest, accountScope, epoch } = await fetchReaderManifest(url)
    const network = vi.fn(async () => new Response('<html><body>Recovered chapter</body></html>'))
    vi.stubGlobal('fetch', network)
    const loader = new ReaderContentSession(manifest, accountScope, epoch, url, true)
    expect(await loader.loadText(chapterPath)).toContain('Recovered chapter')
    expect(network).toHaveBeenCalledTimes(1)
    loader.destroy()
  })

  it('revokes local personal snapshot when background revalidation reports access denial', async () => {
    useAuthStore.getState().setAuth(reader)
    seedPersonalSnapshot('reader', 'rev-1')
    const client = new QueryClient()
    const queryKey = personalOpeningQueryKey(getSessionEpoch(), 'reader', 'book')
    const routeSnapshot = await client.fetchQuery({ queryKey, queryFn: () => readPersonalOpening('book', 'reader') })
    const session = remoteReaderSession('book', false, client, 'reader')
    await session.getBook()

    vi.mocked(apiGet).mockRejectedValueOnce(new ApiError('FORBIDDEN', 'Denied', undefined, 403))
    await expect(session.readLatestProgress(new AbortController().signal)).rejects.toMatchObject({ status: 403 })

    vi.mocked(apiGet).mockResolvedValueOnce({
      data: { book: detail, details: detail, progress: null, fonts: [], replacements: [], publication: { mode: 'file' } },
    })
    client.setQueryData(queryKey, routeSnapshot)
    const nextSession = remoteReaderSession('book', false, client, 'reader')
    await nextSession.getBook()
    expect(apiGet).toHaveBeenCalledTimes(2)
  })

  it('keeps local personal snapshot readable on network failure during revalidation', async () => {
    useAuthStore.getState().setAuth(reader)
    seedPersonalSnapshot('reader', 'rev-1')
    const session = remoteReaderSession('book', false, new QueryClient(), 'reader')
    await session.getBook()

    vi.mocked(apiGet).mockRejectedValueOnce(new TypeError('Failed to fetch'))
    await expect(session.readLatestProgress(new AbortController().signal)).rejects.toThrow('Failed to fetch')

    const secondSession = remoteReaderSession('book', false, new QueryClient(), 'reader')
    await secondSession.getBook()
    expect(apiGet).toHaveBeenCalledTimes(1)
  })

  it('exposes a revision update and its revision-bound position without changing the open position', async () => {
    useAuthStore.getState().setAuth(reader)
    seedPersonalSnapshot('reader', 'rev-1')
    const client = new QueryClient()
    const session = remoteReaderSession('book', false, client, 'reader')
    vi.mocked(apiGet).mockResolvedValueOnce({ data: {
      book: detail, details: detail, progress: null, publication: { mode: 'cached' },
    } })
    await fetchRemoteReaderOpening(client, 'book', 'reader')
    const initialProgress = await session.getProgress()
    expect(initialProgress.data?.cfi).toBe('epubcfi(/6/2)')

    vi.mocked(apiGet).mockResolvedValueOnce({
      data: {
        book: { ...detail, revisionId: 'rev-2' },
        details: { ...detail, revisionId: 'rev-2' },
        progress: { cfi: 'epubcfi(/6/8)', percent: 0.8, updatedAt: 2000, progressRevisionId: 'rev-2' },
        publication: { mode: 'metadata' },
      },
    })
    const latest = await client.fetchQuery({
      queryKey: ['reader-live-progress', 'reader', 'book'],
      queryFn: ({ signal }) => session.readLatestProgress(signal),
      retry: false,
    })
    expect(latest?.progressRevisionId).toBe('rev-2')
    expect(notify.info).toHaveBeenCalledWith(
      { key: 'reader.contentUpdated' },
      { dedupeKey: 'reader-revision:book:rev-2' },
    )
    expect(initialProgress.data?.cfi).toBe('epubcfi(/6/2)')
    vi.mocked(apiGet).mockResolvedValueOnce({ data: {
      book: { ...detail, revisionId: 'rev-2' }, details: { ...detail, revisionId: 'rev-2' },
      progress: null, publication: { mode: 'file' },
    } })
    const reopened = remoteReaderSession('book', false, client, 'reader')
    expect((await reopened.getBook()).data.revisionId).toBe('rev-2')
  })

  it('holds the write baseline until a newer server position is applied', async () => {
    useAuthStore.getState().setAuth(reader)
    seedPersonalSnapshot()
    const session = remoteReaderSession('book', false, new QueryClient(), 'reader')
    await session.getProgress()
    const latest: ReadingProgressRes = {
      id: 'prog-book',
      bookId: 'book',
      progressRevisionId: 'rev-1',
      cfi: 'epubcfi(/6/2!/4/6)',
      chapter: 'Chapter',
      percent: 40,
      readFraction: 0,
      updatedAt: 2000,
    }
    vi.mocked(apiGet).mockResolvedValueOnce({ data: {
      book: detail, details: detail, progress: latest, fonts: [], replacements: [], publication: { mode: 'cached' },
    } })
    expect(await session.readLatestProgress(new AbortController().signal)).toEqual(latest)
    expect(session.isNewerProgress(latest)).toBe(true)

    vi.mocked(apiPut).mockRejectedValueOnce(new ApiError('READING_PROGRESS_CONFLICT', 'Position changed', undefined, 409))
    vi.mocked(apiGet).mockResolvedValueOnce({ data: latest })
    const position = { revisionId: 'rev-1', percent: 25, cfi: 'epubcfi(/6/2!/4/2)' }
    await expect(session.saveProgress(position)).rejects.toMatchObject({ code: 'READING_PROGRESS_CONFLICT' })
    expect(apiPut).toHaveBeenLastCalledWith('/progress/book', expect.objectContaining({ expectedUpdatedAt: 1000 }))

    const previousGeneration = session.progressWriteGeneration()
    expect(session.acceptRemoteProgress(latest)).toBe(true)
    expect(session.isNewerProgress(latest)).toBe(false)
    await expect(session.saveProgress(position, previousGeneration)).rejects.toMatchObject({ name: 'AbortError' })
    expect(apiPut).toHaveBeenCalledTimes(1)
    vi.mocked(apiPut).mockResolvedValueOnce({ data: { ...latest, ...position, updatedAt: 2001 } })
    await session.saveProgress(position)
    expect(apiPut).toHaveBeenLastCalledWith('/progress/book', expect.objectContaining({ expectedUpdatedAt: 2000 }))

    const queuedGeneration = session.progressWriteGeneration()
    const kept = { ...latest, updatedAt: 2002 }
    expect(session.acceptRemoteProgress(kept, false)).toBe(true)
    expect(session.isNewerProgress(kept)).toBe(false)
    vi.mocked(apiPut).mockResolvedValueOnce({ data: { ...latest, ...position, updatedAt: 2003 } })
    await session.saveProgress(position, queuedGeneration)
    expect(apiPut).toHaveBeenLastCalledWith('/progress/book', expect.objectContaining({ expectedUpdatedAt: 2002 }))
  })

  it('isolates personal snapshots across accounts and ignores corrupted or shared snapshots', async () => {
    seedPersonalSnapshot('reader', 'rev-1')
    useAuthStore.getState().setAuth(otherReader)
    vi.mocked(apiGet).mockResolvedValueOnce({
      data: {
        book: { ...detail, kind: 'shared' },
        details: { ...detail, kind: 'shared' },
        progress: null,
        fonts: [],
        replacements: [],
        publication: { mode: 'manifest', manifest: makeManifest('rev-1') },
      },
    })
    const otherSession = remoteReaderSession('book', false, new QueryClient(), 'other')
    const res = await otherSession.getBook()
    expect(res.data.kind).toBe('shared')
    expect(apiGet).toHaveBeenCalledTimes(1)
    expect(idbStore.get('u:other|personal-opening-v1|book')).toBe('null')

    useAuthStore.getState().setAuth(reader)
    idbStore.set('u:reader|personal-opening-v1|book', '{broken-json')
    vi.mocked(apiGet).mockResolvedValueOnce({
      data: { book: detail, details: detail, progress: null, fonts: [], replacements: [], publication: { mode: 'file' } },
    })
    const brokenSession = remoteReaderSession('book', false, new QueryClient(), 'reader')
    await brokenSession.getBook()
    expect(apiGet).toHaveBeenCalledTimes(2)
  })
})
