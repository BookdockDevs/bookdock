import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { StrictMode, type ReactNode } from 'react'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { READER_MANIFEST_FORMAT_VERSION, type ReaderManifest } from '@bookdock/shared'

import * as apiClient from '@/api/client'
import { personalOpeningQueryKey } from '@/features/reading-data/remote-reader-opening'
import { getSessionEpoch } from '@/lib/session-scope'
import { ReaderContentSession } from '@/features/reader/lib/reader-content-client'

vi.mock('@/api/client', async (importOriginal) => {
  const actual = await importOriginal<typeof apiClient>()
  return { ...actual, apiPut: vi.fn() }
})
vi.mock('@/features/reading-data/catalog-source-context', () => ({ useLocalCatalog: () => null }))

import { useAuthStore } from '@/stores/auth.store'
import { useEditorReaderSession, useEditorSpineText, useSaveEditorEpub, useSaveEditorTxt } from './useEditorContent'

const bookId = 'book-1'
const readerEntryKeys = [['book', bookId], ['chapters', bookId], ['progress', bookId, 'user']]
const editorKeys = [['books', 'detail', bookId], ['content-editor', bookId]]
const paintedKeys = [...readerEntryKeys, ...editorKeys]

function wrapper(queryClient: QueryClient) {
  return function Wrapper({ children }: { children: ReactNode }) {
    return <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
  }
}

describe('editor save retires the caches it paints from', () => {
  let queryClient: QueryClient

  beforeEach(() => {
    useAuthStore.setState({ user: { id: 'user', username: 'user', role: 'owner' } as never })
    queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    for (const key of paintedKeys) queryClient.setQueryData(key, { data: { revisionId: 'rev-1' } })
  })

  it.each([['TXT', useSaveEditorTxt], ['EPUB', useSaveEditorEpub]] as const)('clears the %s draft before refreshing the saved revision', async (_format, useSave) => {
    const epoch = getSessionEpoch()
    const openingKeys = [
      personalOpeningQueryKey(epoch, 'user', bookId),
      ['reader-opening', epoch, `/books/${bookId}/reader/open?view=web&expectedUserId=user`],
      ['reader-opening', epoch, `/books/${bookId}/reader/open?view=web&expectedUserId=user&showHidden=1`],
    ]
    const otherOpening = ['reader-opening', epoch, '/books/other/reader/open?view=web&expectedUserId=user']
    for (const key of [...openingKeys, otherOpening]) queryClient.setQueryData(key, { revisionId: 'rev-1' })
    let finishClear!: (cleared: boolean) => void
    const clearSavedDraft = vi.fn(() => new Promise<boolean>((resolve) => { finishClear = resolve }))
    vi.mocked(apiClient.apiPut).mockResolvedValue({ data: { revisionId: 'rev-2', changed: true, unlocated: {} } } as never)
    const { result } = renderHook(() => useSave(bookId, undefined, clearSavedDraft), { wrapper: wrapper(queryClient) })

    result.current.mutate({ baseRevisionId: 'rev-1', chapters: [], tocRuleSelection: { ruleId: null, patterns: null, label: null, auto: false } } as never)

    await waitFor(() => expect(clearSavedDraft).toHaveBeenCalledOnce())
    for (const key of paintedKeys) expect(queryClient.getQueryState(key)?.isInvalidated).toBe(false)
    for (const key of openingKeys) expect(queryClient.getQueryData(key)).toEqual({ revisionId: 'rev-1' })
    finishClear(true)
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    // The reader can mount from inactive query data before the background refetch.
    for (const key of readerEntryKeys) expect(queryClient.getQueryData(key)).toBeUndefined()
    for (const key of openingKeys) expect(queryClient.getQueryData(key)).toBeUndefined()
    expect(queryClient.getQueryData(otherOpening)).toEqual({ revisionId: 'rev-1' })
    for (const key of editorKeys) expect(queryClient.getQueryState(key)?.isInvalidated).toBe(true)
  })

  it('preserves the draft when saving the book fails', async () => {
    const clearSavedDraft = vi.fn(async () => true)
    vi.mocked(apiClient.apiPut).mockRejectedValue(new Error('Save failed'))
    const { result } = renderHook(() => useSaveEditorTxt(bookId, undefined, clearSavedDraft), { wrapper: wrapper(queryClient) })
    result.current.mutate({ baseRevisionId: 'rev-1', chapters: [] })

    await waitFor(() => expect(result.current.isError).toBe(true))
    expect(clearSavedDraft).not.toHaveBeenCalled()
  })
})

describe('useEditorReaderSession and useEditorSpineText lifecycle', () => {
  const manifest: ReaderManifest = {
    formatVersion: READER_MANIFEST_FORMAT_VERSION,
    bookId: 'book-1',
    revisionId: 'rev-1',
    format: 'epub',
    size: 100,
    entries: [{ path: 'OEBPS/style.css', mediaType: 'text/css', size: 12 }],
    startupFiles: [{ path: 'OEBPS/style.css', text: 'body{margin:0}' }],
  }

  it('survives React StrictMode remount with a live session and destroys it on unmount', async () => {
    const loaded = {
      manifest,
      contentUrl: '/api/v1/books/book-1/file?reader=1&revisionId=rev-1',
      epoch: getSessionEpoch(),
      accountScope: 'user:u1',
    }
    const strictWrapper = ({ children }: { children: ReactNode }) => <StrictMode>{children}</StrictMode>
    const { result, unmount } = renderHook(() => useEditorReaderSession(loaded), { wrapper: strictWrapper })

    await waitFor(() => expect(result.current).toBeInstanceOf(ReaderContentSession))
    const active = result.current!
    // Must still be retainable/readable after StrictMode double-effect cycle.
    expect(() => active.assertReadable()).not.toThrow()
    expect(await active.loadText('OEBPS/style.css')).toBe('body{margin:0}')

    unmount()
    expect(() => active.assertReadable()).toThrow()
  })

  it('falls back to a fresh session in useEditorSpineText when the shared session is already destroyed', async () => {
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const loaded = {
      manifest,
      contentUrl: '/api/v1/books/book-1/file?reader=1&revisionId=rev-1',
      epoch: getSessionEpoch(),
      accountScope: 'user:u1',
    }
    const destroyed = new ReaderContentSession(manifest, loaded.accountScope, loaded.epoch, loaded.contentUrl, true)
    destroyed.destroy()

    const book = { id: 'book-1', format: 'epub', revisionId: 'rev-1' } as never
    const { result } = renderHook(
      () => useEditorSpineText(book, loaded, 'OEBPS/style.css', destroyed),
      { wrapper: wrapper(queryClient) },
    )

    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(result.current.data).toBe('body{margin:0}')
  })
})
