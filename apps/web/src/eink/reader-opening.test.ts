import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { ReaderManifest } from '@bookdock/shared'

import { idbChapterTextStore } from '../features/reader/lib/idb-chapter-store'
import { openEinkReader } from './reader-opening'

const store = new Map<string, string>()

vi.mock('../features/reader/lib/idb-chapter-store', () => ({
  READER_CONTENT_BUDGET_BYTES: 256 * 1024 * 1024,
  idbChapterTextStore: {
    get: vi.fn(async (key: string) => {
      const text = store.get(key)
      return text === undefined ? undefined : { text, savedAt: 0, lastReadAt: 0 }
    }),
    put: vi.fn(async (key: string, text: string, canWrite?: () => boolean) => {
      if (canWrite && !canWrite()) return
      store.set(key, text)
    }),
    enforceBudget: vi.fn(async () => {}),
  },
}))

function makeManifest(bookId: string, revisionId: string): ReaderManifest {
  return {
    formatVersion: 1,
    bookId,
    revisionId,
    opfPath: 'OEBPS/content.opf',
    entries: [{ path: 'OEBPS/ch1.xhtml', mediaType: 'application/xhtml+xml', size: 120, compressedSize: 60 }],
    startupFiles: [],
    spine: [{ id: 'ch1', path: 'OEBPS/ch1.xhtml', linear: true }],
  } as unknown as ReaderManifest
}

describe('eink reader opening', () => {
  beforeEach(() => {
    store.clear()
    vi.clearAllMocks()
  })

  it('opens with a single request and reuses cached manifest for the same user and revision', async () => {
    const manifest = makeManifest('book-1', 'rev-1')
    const request = vi.fn(async (path: string) => {
      if (path.includes('cachedRevisionId=rev-1')) {
        return new Response(JSON.stringify({
          data: {
            book: { id: 'book-1', title: 'Renamed Book', format: 'epub', revisionId: 'rev-1', size: 100 },
            progress: { cfi: 'epubcfi(/6/2)', percent: 0.25 },
            publication: { mode: 'cached' },
            replacements: [],
          },
        }))
      }
      return new Response(JSON.stringify({
        data: {
          book: { id: 'book-1', title: 'E Ink Book', format: 'epub', revisionId: 'rev-1', size: 100 },
          progress: null,
          publication: {
            mode: 'manifest',
            manifest,
            initialEntry: { path: 'OEBPS/ch1.xhtml', data: { text: '<html/>' } },
          },
          replacements: [],
        },
      }))
    })

    const first = await openEinkReader(request, 'book-1', 'user-1', new AbortController().signal, () => true)
    expect(first.title).toBe('E Ink Book')
    expect(first.manifest).toEqual(manifest)
    expect(first.entry).toEqual({ path: 'OEBPS/ch1.xhtml', data: { text: '<html/>' } })
    expect(request).toHaveBeenCalledTimes(1)
    expect(request).toHaveBeenCalledWith('/books/book-1/reader/open?view=eink&expectedUserId=user-1', expect.anything())

    const second = await openEinkReader(request, 'book-1', 'user-1', new AbortController().signal, () => true)
    expect(second.title).toBe('Renamed Book')
    expect(second.manifest).toEqual(manifest)
    expect(second.entry).toBeUndefined()
    expect(request).toHaveBeenLastCalledWith(
      '/books/book-1/reader/open?view=eink&expectedUserId=user-1&cachedRevisionId=rev-1',
      expect.anything(),
    )
  })

  it('isolates cached manifests across accounts', async () => {
    const manifest = makeManifest('book-1', 'rev-1')
    const request = vi.fn(async () => new Response(JSON.stringify({
      data: {
        book: { id: 'book-1', title: 'Book', format: 'epub', revisionId: 'rev-1', size: 100 },
        progress: null,
        publication: { mode: 'manifest', manifest },
        replacements: [],
      },
    })))

    await openEinkReader(request, 'book-1', 'user-1', new AbortController().signal, () => true)
    await openEinkReader(request, 'book-1', 'user-2', new AbortController().signal, () => true)

    expect(request).toHaveBeenNthCalledWith(2, '/books/book-1/reader/open?view=eink&expectedUserId=user-2', expect.anything())
  })

  it('falls back to legacy parallel endpoints only when the opening endpoint is unsupported', async () => {
    const manifest = makeManifest('book-1', 'rev-1')
    const request = vi.fn(async (path: string) => {
      if (path.includes('/reader/open')) {
        throw Object.assign(new Error('Not Found'), { status: 404, code: 'UNKNOWN' })
      }
      if (path.includes('/reader/manifest')) return new Response(JSON.stringify({ data: manifest }))
      if (path.includes('/progress/')) return new Response(JSON.stringify({ data: null }))
      if (path.includes('/replacements')) return new Response(JSON.stringify({ data: [] }))
      throw new Error(`Unexpected: ${path}`)
    })

    const opened = await openEinkReader(request, 'book-1', 'user-1', new AbortController().signal, () => true)
    expect(opened.manifest).toEqual(manifest)
    expect(opened.title).toBeUndefined()
    expect(request).toHaveBeenCalledTimes(4)
  })

  it('does not fall back on explicit authorization or missing-book errors', async () => {
    const request = vi.fn(async () => {
      throw Object.assign(new Error('Forbidden'), { status: 403, code: 'FORBIDDEN' })
    })

    await expect(openEinkReader(request, 'book-1', 'user-1', new AbortController().signal, () => true))
      .rejects.toMatchObject({ status: 403, code: 'FORBIDDEN' })
    expect(request).toHaveBeenCalledTimes(1)
  })

  it('continues opening when persistent cache storage is unavailable', async () => {
    vi.mocked(idbChapterTextStore.get).mockResolvedValue(undefined)
    vi.mocked(idbChapterTextStore.put).mockRejectedValue(new Error('QuotaExceededError'))
    const manifest = makeManifest('book-1', 'rev-1')
    const request = vi.fn(async () => new Response(JSON.stringify({
      data: {
        book: { id: 'book-1', title: 'Book', format: 'epub', revisionId: 'rev-1', size: 100 },
        progress: null,
        publication: { mode: 'manifest', manifest },
        replacements: [],
      },
    })))

    const opened = await openEinkReader(request, 'book-1', 'user-1', new AbortController().signal, () => true)
    expect(opened.manifest).toEqual(manifest)
  })
})
