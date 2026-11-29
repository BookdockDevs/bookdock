import { afterEach, expect, it, vi } from 'vitest'

import { openNativeReaderContent } from './native-reader-content'

const manifest = {
  formatVersion: 1, bookId: 'book', revisionId: 'revision', contentHash: null, size: 3 * 1024 * 1024,
  entryCount: 4, opfPath: 'book.opf', navPath: null, ncxPath: null, generated: false, spine: [],
  entries: [
    { path: 'book.opf', size: 80, compressedSize: 60, mediaType: 'application/oebps-package+xml', compression: 'deflate' },
    { path: 'one.xhtml', size: 100, compressedSize: 70, mediaType: 'application/xhtml+xml', compression: 'deflate' },
    { path: 'two.xhtml', size: 110, compressedSize: 75, mediaType: 'application/xhtml+xml', compression: 'deflate' },
    { path: 'image.png', size: 700_000, compressedSize: 700_000, mediaType: 'image/png', compression: 'store' },
  ],
  startupFiles: [{ path: 'book.opf', text: '<package/>' }],
}

afterEach(() => vi.useRealTimers())

it('uses startup documents from the manifest and fetches only requested entries', async () => {
  const fetch = vi.fn<typeof globalThis.fetch>()
    .mockResolvedValueOnce(Response.json({ data: manifest }))
    .mockResolvedValueOnce(Response.json({ data: { text: '<p>First chapter</p>', resources: [] } }))
    .mockResolvedValueOnce(new Response(new Uint8Array([1, 2]), { headers: { 'content-type': 'image/png' } }))
  const source = await openNativeReaderContent(fetch)

  expect(await source.loadText('BOOK.OPF')).toBe('<package/>')
  expect(await source.loadText('absent.xhtml')).toBeNull()
  expect(fetch).toHaveBeenCalledTimes(1)
  expect(await source.loadText('ONE.XHTML')).toBe('<p>First chapter</p>')
  expect(await source.loadText('one.xhtml')).toBe('<p>First chapter</p>')
  expect((await source.loadBlob('image.png'))?.type).toBe('image/png')
  expect(fetch.mock.calls.map(([url]) => url)).toEqual([
    'publication-manifest', 'publication-entry?index=1', 'publication-entry?index=3',
  ])
})

it('can reuse one prefetched chapter and passes cancellation to the bridge', async () => {
  vi.useFakeTimers()
  const fetch = vi.fn<typeof globalThis.fetch>().mockResolvedValueOnce(Response.json({ data: manifest }))
  const source = await openNativeReaderContent(fetch)
  const next = source.prefetchSections([{ id: 'one.xhtml' }, { id: 'two.xhtml' }, { id: 'image.png' }])
  fetch.mockResolvedValueOnce(Response.json({ data: { text: '<p>Second chapter</p>', resources: [] } }))
  next.schedule(0)
  await vi.advanceTimersByTimeAsync(200)

  expect(await source.loadText('two.xhtml')).toBe('<p>Second chapter</p>')
  expect(fetch).toHaveBeenCalledTimes(2)
  expect(fetch.mock.calls[1]?.[0]).toBe('publication-entry?index=2&prefetch=1')

  next.schedule(1)
  await vi.advanceTimersByTimeAsync(200)
  expect(fetch).toHaveBeenCalledTimes(2)
  const pendingFetch = vi.fn<typeof globalThis.fetch>()
    .mockResolvedValueOnce(Response.json({ data: manifest }))
    .mockImplementation(() => new Promise(() => {}))
  const pendingSource = await openNativeReaderContent(pendingFetch)
  const pendingNext = pendingSource.prefetchSections([{ id: 'one.xhtml' }, { id: 'two.xhtml' }])
  pendingNext.schedule(0)
  await vi.advanceTimersByTimeAsync(200)
  pendingNext.dispose()
  expect(pendingFetch.mock.calls[1]?.[1]?.signal?.aborted).toBe(true)
})

it('keeps a revision failure distinct from a missing resource', async () => {
  const fetch = vi.fn<typeof globalThis.fetch>()
    .mockResolvedValueOnce(Response.json({ data: manifest }))
    .mockResolvedValueOnce(Response.json({ code: 'READER_REVISION_CHANGED' }, { status: 409 }))
  const source = await openNativeReaderContent(fetch)
  await expect(source.loadText('one.xhtml')).rejects.toThrow('READER_REVISION_CHANGED')
  expect(fetch).toHaveBeenCalledTimes(2)
})
