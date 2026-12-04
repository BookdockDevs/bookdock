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

it('opens the ranged archive only when the oversized non-media entry is read', async () => {
  const fetch = vi.fn<typeof globalThis.fetch>().mockResolvedValueOnce(Response.json({
    data: { ...manifest, entries: manifest.entries.map(entry => entry.path === 'image.png'
      ? { ...entry, size: 33 * 1024 * 1024 }
      : entry) },
  }))
  const image = new Blob(['image'], { type: 'image/png' })
  const loadBlob = vi.fn().mockResolvedValue(image)
  const openArchive = vi.fn().mockResolvedValue({ loadBlob })
  const source = await openNativeReaderContent(fetch, openArchive)
  expect(openArchive).not.toHaveBeenCalled()
  expect(await source.loadBlob('IMAGE.PNG')).toBe(image)
  expect(await source.loadBlob('image.png')).toBe(image)
  expect(openArchive).toHaveBeenCalledExactlyOnceWith(manifest.size)
  expect(loadBlob).toHaveBeenCalledWith('image.png', 'image/png')
  expect(fetch).toHaveBeenCalledTimes(1)
})

it('keeps bounded videos inline and routes oversized media to the native player', async () => {
  const fetch = vi.fn<typeof globalThis.fetch>().mockResolvedValueOnce(Response.json({
    data: { ...manifest, entries: manifest.entries.map(entry => {
      if (entry.path === 'image.png') return { ...entry, path: 'large.mp4', mediaType: 'video/mp4', size: 33 * 1024 * 1024 }
      if (entry.path === 'two.xhtml') return { ...entry, path: 'inline.mp4', mediaType: 'video/mp4' }
      return entry
    }) },
  })).mockResolvedValueOnce(new Response('video', { headers: { 'content-type': 'video/mp4' } }))
  const source = await openNativeReaderContent(fetch)
  expect(source.nativeMediaTarget('LARGE.MP4')).toBe('bookdock-media:3')
  expect(source.nativeMediaTarget('inline.mp4')).toBeUndefined()
  expect(source.nativeMediaTarget('one.xhtml')).toBeUndefined()
  expect(fetch).toHaveBeenCalledTimes(1)
  expect((await source.loadBlob('inline.mp4'))?.type).toBe('video/mp4')
  expect(fetch.mock.calls[1]?.[0]).toBe('publication-entry?index=2')
})

it('gives slow prefetches a deadline before issuing a foreground request', async () => {
  vi.useFakeTimers()
  const fetch = vi.fn<typeof globalThis.fetch>()
    .mockResolvedValueOnce(Response.json({ data: manifest }))
    .mockImplementationOnce(() => new Promise(() => {}))
    .mockResolvedValueOnce(new Response('chapter'))
  const source = await openNativeReaderContent(fetch)
  source.prefetchSections([{ id: 'one.xhtml' }, { id: 'two.xhtml' }]).schedule(0)
  await vi.advanceTimersByTimeAsync(200)
  const chapter = source.loadText('two.xhtml')
  await vi.advanceTimersByTimeAsync(250)
  expect(await chapter).toBe('chapter')
  expect(fetch.mock.calls[1]?.[1]?.signal?.aborted).toBe(true)
  expect(fetch.mock.calls[2]?.[0]).toBe('publication-entry?index=2')
})

it('shares foreground reads without letting one consumer cancel another', async () => {
  let respond!: (response: Response) => void
  const fetch = vi.fn<typeof globalThis.fetch>()
    .mockResolvedValueOnce(Response.json({ data: manifest }))
    .mockImplementationOnce(() => new Promise(resolve => { respond = resolve }))
  const source = await openNativeReaderContent(fetch)
  const controller = new AbortController()
  const canceled = source.loadBlob('image.png', undefined, controller.signal)
  const retained = source.loadBlob('image.png')
  controller.abort()
  await expect(canceled).rejects.toMatchObject({ name: 'AbortError' })
  expect(fetch.mock.calls[1]?.[1]?.signal?.aborted).toBe(false)
  respond(new Response('image'))
  expect(await (await retained)?.text()).toBe('image')
  expect(fetch).toHaveBeenCalledTimes(2)
})
