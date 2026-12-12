import type { QueryClient } from '@tanstack/react-query'

import type { ClientLibraryDetailView, EditorEpubDocumentRes, EditorEpubOutlineRes, EditorTxtBodiesReq, EditorTxtBodiesRes, EditorTxtOutlineRes, EditorTxtRechapterPreviewReq, EditorTxtRechapterPreviewRes } from '@bookdock/shared'

import { apiGet, apiPost } from '@/api/client'
import { withReveal } from '@/lib/reveal-hidden'
import { getAuthSessionRevision, useAuthStore } from '@/stores/auth.store'
import { readCachedRemoteEpubSource, readCachedRemoteTxtSource } from './editor-cache-source'

export interface ManagedEditorTarget {
  libraryId: string
  libraryBookId: string
  versionLinkId: string
}

export type EditorBookIdentity = Pick<ClientLibraryDetailView, 'id' | 'format' | 'revisionId'>

export function editorEpubPath(bookId: string, target?: ManagedEditorTarget): string {
  return target
    ? `/libraries/${encodeURIComponent(target.libraryId)}/books/${encodeURIComponent(target.libraryBookId)}/versions/${encodeURIComponent(target.versionLinkId)}/content/${encodeURIComponent(bookId)}/editor-epub-content`
    : `/books/${encodeURIComponent(bookId)}/editor-epub-content`
}

export function remoteEditorTxtSourceKey(bookId: string, revisionId: string | null | undefined, epoch: number) {
  return ['content-editor', bookId, 'txt-outline', revisionId, epoch]
}

export function remoteEditorEpubSourceKey(bookId: string, revisionId: string | null | undefined, target: ManagedEditorTarget | undefined, epoch: number) {
  return ['content-editor', 'epub-source', bookId, revisionId, target?.versionLinkId, epoch]
}

export async function fetchEditorTxtSource(book: EditorBookIdentity, signal?: AbortSignal): Promise<EditorTxtOutlineRes> {
  const { data } = await apiGet<{ data: EditorTxtOutlineRes }>(withReveal(`/books/${encodeURIComponent(book.id)}/editor-content?${new URLSearchParams({ revisionId: book.revisionId ?? '' })}`), signal)
  if (data.revisionId !== book.revisionId) throw new Error('TXT revision changed')
  return data
}

export async function fetchEditorTxtBodies(bookId: string, request: EditorTxtBodiesReq, signal?: AbortSignal): Promise<EditorTxtBodiesRes['units']> {
  const epoch = getAuthSessionRevision()
  const { data } = await apiPost<{ data: EditorTxtBodiesRes }>(withReveal(`/books/${encodeURIComponent(bookId)}/editor-txt-bodies`), request, signal)
  if (getAuthSessionRevision() !== epoch) throw new DOMException('Editor account changed', 'AbortError')
  if (data.revisionId !== request.revisionId) throw new Error('TXT revision changed')
  return data.units
}

export async function fetchEditorTxtRechapterPreview(bookId: string, request: EditorTxtRechapterPreviewReq, signal?: AbortSignal): Promise<EditorTxtRechapterPreviewRes> {
  const epoch = getAuthSessionRevision()
  const { data } = await apiPost<{ data: EditorTxtRechapterPreviewRes }>(withReveal(`/books/${encodeURIComponent(bookId)}/editor-txt-rechapter-preview`), request, signal)
  if (getAuthSessionRevision() !== epoch) throw new DOMException('Editor account changed', 'AbortError')
  if (data.revisionId !== request.baseRevisionId) throw new Error('TXT revision changed')
  return data
}

export function fetchEditorEpubSource(bookId: string, revisionId: string, target?: ManagedEditorTarget, signal?: AbortSignal) {
  return apiGet<{ data: EditorEpubOutlineRes }>(`${editorEpubPath(bookId, target)}?${new URLSearchParams({ revisionId })}`, signal)
}

export function fetchEditorEpubDocument(bookId: string, revisionId: string, href: string, target?: ManagedEditorTarget, signal?: AbortSignal) {
  return apiGet<{ data: EditorEpubDocumentRes }>(`${editorEpubPath(bookId, target)}?${new URLSearchParams({ revisionId, href })}`, signal)
}

export function preloadEditorRouteModule(): void {
  // Skip the lazy chunk preload under Vitest so tests that navigate and exit
  // immediately do not race Vite environment teardown mid-import.
  if (import.meta.env.MODE === 'test') return
  void import('@/features/content-editor/ContentEditorPage').catch(() => undefined)
}

/**
 * Starts loading the editor payload at click time, mirroring warmReaderEntry:
 * the content request overlaps the editor chunk download and route transition
 * instead of waiting for the workbench to mount. The revision comes from the
 * book detail the opening surface already cached; when it turns out to be
 * stale the editor simply fetches under its new revision key.
 */
export function warmEditorEntry(queryClient: QueryClient | undefined, { bookId, target }: { bookId: string; target?: ManagedEditorTarget }): void {
  preloadEditorRouteModule()
  if (!queryClient || !bookId) return
  const book = queryClient.getQueryData<{ data: ClientLibraryDetailView }>(['books', 'detail', bookId])?.data
  if (!book?.revisionId) return
  const epoch = getAuthSessionRevision()
  const userId = useAuthStore.getState().user?.id ?? null
  if (book.format === 'txt') {
    void queryClient.prefetchQuery({
      queryKey: remoteEditorTxtSourceKey(bookId, book.revisionId, epoch),
      queryFn: async ({ signal }) => {
        const cached = await readCachedRemoteTxtSource(book, userId, epoch, signal)
        if (cached) return cached
        return fetchEditorTxtSource(book, signal)
      },
    })
    return
  }
  if (book.format === 'epub') {
    const revisionId = book.revisionId
    void queryClient.prefetchQuery({
      queryKey: remoteEditorEpubSourceKey(bookId, revisionId, target, epoch),
      queryFn: async ({ signal }) => {
        const cached = await readCachedRemoteEpubSource(bookId, revisionId, userId, epoch, signal)
        if (cached) return cached
        return fetchEditorEpubSource(bookId, revisionId, target, signal)
      },
    })
  }
}
