import JSZip from 'jszip'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { READER_MANIFEST_FORMAT_VERSION, type ReaderManifest } from '@bookdock/shared'

const mocks = vi.hoisted(() => ({
  epoch: 1,
  sessionEpoch: 1,
  accountScope: 'user:u1',
  getBook: vi.fn(),
  processEpubInWorker: vi.fn(),
  describeEditorEpub: vi.fn(),
  storedReaderManifest: vi.fn(),
}))

vi.mock('@/stores/auth.store', () => ({
  getAuthSessionRevision: () => mocks.epoch,
}))
vi.mock('@/lib/session-scope', () => ({
  getSessionEpoch: () => mocks.sessionEpoch,
  getContentAccountScope: () => mocks.accountScope,
}))
vi.mock('@/features/remote-cache/remote-book-cache', () => ({
  remoteCacheScopeKey: (userId: string | null | undefined) => (userId ? `user:${userId}` : 'guest'),
  remoteBookCache: {
    getBook: (...args: unknown[]) => mocks.getBook(...args),
  },
}))
vi.mock('@/features/local-library/epub-editor-worker', () => ({
  processEpubInWorker: (...args: unknown[]) => mocks.processEpubInWorker(...args),
}))
vi.mock('@/features/local-library/epub-editor', () => ({
  describeEditorEpub: (...args: unknown[]) => mocks.describeEditorEpub(...args),
}))
vi.mock('@/features/reader/lib/reader-content-client', () => ({
  storedReaderManifest: (...args: unknown[]) => mocks.storedReaderManifest(...args),
}))

import {
  readCachedRemoteEpubManifest,
  readCachedRemoteEpubSource,
  readCachedRemoteTxtSource,
  readStoredEditorManifest,
} from './editor-cache-source'

async function makeTxtEpubBlob(): Promise<Blob> {
  const zip = new JSZip()
  zip.file(
    'OEBPS/content.opf',
    '<package><manifest><item id="c1" href="ch1.xhtml"/></manifest><spine><itemref idref="c1"/></spine></package>',
  )
  zip.file('OEBPS/ch1.xhtml', '<html><body><h1>第一章</h1><p>第一段正文</p></body></html>')
  const bytes = await zip.generateAsync({ type: 'uint8array' })
  return new Blob([bytes as Uint8Array<ArrayBuffer>], { type: 'application/epub+zip' })
}

describe('editor-cache-source', () => {
  beforeEach(() => {
    mocks.epoch = 1
    mocks.sessionEpoch = 1
    mocks.accountScope = 'user:u1'
    mocks.getBook.mockReset()
    mocks.processEpubInWorker.mockReset()
    mocks.describeEditorEpub.mockReset()
    mocks.storedReaderManifest.mockReset()
  })

  it('hydrates EPUB source and local manifest from matching offline cache', async () => {
    const file = new Blob(['epub'], { type: 'application/epub+zip' })
    mocks.getBook.mockResolvedValue({
      record: { bookId: 'b1', revisionId: 'rev-1', format: 'epub', chapters: [] },
      file,
      cover: null,
    })
    mocks.processEpubInWorker.mockResolvedValue({
      source: {
        documents: [{ href: 'ch1.xhtml', content: '<html/>' }],
        tocEntries: [{ href: 'ch1.xhtml', title: 'Ch 1', level: 1 }],
        spineOrder: ['ch1.xhtml'],
      },
    })
    mocks.describeEditorEpub.mockResolvedValue([{ path: 'ch1.xhtml', mediaType: 'application/xhtml+xml', size: 10 }])

    const signal = new AbortController().signal
    const source = await readCachedRemoteEpubSource('b1', 'rev-1', 'u1', 1, signal)
    expect(source?.data).toEqual({
      revisionId: 'rev-1',
      documents: [{ href: 'ch1.xhtml', content: '<html/>' }],
      tocEntries: [{ href: 'ch1.xhtml', title: 'Ch 1', level: 1 }],
      spineOrder: ['ch1.xhtml'],
    })

    const manifest = await readCachedRemoteEpubManifest('b1', 'rev-1', 'u1', 1, signal)
    expect(manifest).toEqual({
      kind: 'local',
      file,
      revisionId: 'rev-1',
      entries: [{ path: 'ch1.xhtml', mediaType: 'application/xhtml+xml', size: 10 }],
    })
  })

  it('ignores offline cache when revisionId mismatches or account changes mid-read', async () => {
    const file = new Blob(['epub'], { type: 'application/epub+zip' })
    mocks.getBook.mockResolvedValue({
      record: { bookId: 'b1', revisionId: 'rev-old', format: 'epub', chapters: [] },
      file,
      cover: null,
    })
    const signal = new AbortController().signal
    expect(await readCachedRemoteEpubSource('b1', 'rev-new', 'u1', 1, signal)).toBeNull()
    expect(mocks.processEpubInWorker).not.toHaveBeenCalled()

    mocks.getBook.mockImplementation(async () => {
      mocks.epoch = 2
      return { record: { bookId: 'b1', revisionId: 'rev-1', format: 'epub', chapters: [] }, file, cover: null }
    })
    await expect(readCachedRemoteEpubSource('b1', 'rev-1', 'u1', 1, signal)).rejects.toMatchObject({ name: 'AbortError' })
  })

  it('recovers full TXT editor units from matching offline cache', async () => {
    const file = await makeTxtEpubBlob()
    const chapters = [{ id: 'ch-1', title: '第一章', level: 0, startOffset: 0, contentStartOffset: 5, endOffset: 10 }]
    mocks.getBook.mockResolvedValue({
      record: { bookId: 'b2', revisionId: 'rev-1', format: 'txt', chapters, detail: { meta: {} } },
      file,
      cover: null,
    })

    const result = await readCachedRemoteTxtSource(
      { id: 'b2', format: 'txt', revisionId: 'rev-1', meta: { chapters } },
      'u1',
      1,
      new AbortController().signal,
    )
    expect(result).toEqual({
      kind: 'cached-txt',
      revisionId: 'rev-1',
      units: [{ id: 'ch-1', title: '第一章', content: '第一段正文', level: 0 }],
    })
  })

  it('reuses stored reader manifest only when revisionId and formatVersion match', async () => {
    const manifest: ReaderManifest = {
      formatVersion: READER_MANIFEST_FORMAT_VERSION,
      bookId: 'b1',
      revisionId: 'rev-1',
      format: 'epub',
      size: 100,
      entries: [],
      startupFiles: [],
    }
    mocks.storedReaderManifest.mockResolvedValue(manifest)

    const hit = await readStoredEditorManifest('b1', 'rev-1', '/api/v1/books/b1/file?reader=1&revisionId=rev-1', 1)
    expect(hit).toEqual({
      manifest,
      contentUrl: '/api/v1/books/b1/file?reader=1&revisionId=rev-1',
      epoch: 1,
      accountScope: 'user:u1',
    })

    expect(await readStoredEditorManifest('b1', 'rev-2', '/api/v1/books/b1/file?reader=1&revisionId=rev-2', 1)).toBeNull()
  })
})
