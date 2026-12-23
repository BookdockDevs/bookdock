import { useEffect, useMemo, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import type { BookDetailRes, ClientLibraryDetailView, EditorAccessRes, EditorEpubLoadRes, EditorEpubOutlineRes, EditorEpubSaveReq, EditorTxtDecodeRes, EditorTxtOutlineRes, EditorTxtRechapterStep, EditorTxtSaveReq, EditorTxtSaveRes, EditorTxtSparseSaveReq } from '@bookdock/shared'

import { apiGet, apiPut, apiUpload } from '@/api/client'
import { useBook } from '@/features/library/hooks'
import { useLocalCatalog } from '@/features/reading-data/catalog-source-context'
import { invalidateReaderOpeningAfterEdit } from '@/features/reading-data/remote-reader-opening'
import { getAuthSessionRevision, useAuthStore } from '@/stores/auth.store'
import { localRecordId, localTxtEditorChapterId } from '@/features/local-library/id'
import { withReveal } from '@/lib/reveal-hidden'
import { getSessionEpoch } from '@/lib/session-scope'
import type { EditorPublicationSource } from '../lib/editor-publication-source'
import { editorSourceRevision } from '../lib/editor-publication-source'
import {
  editorEpubPath,
  fetchEditorEpubDocument,
  fetchEditorEpubSource,
  fetchEditorTxtSource,
  fetchEditorTxtBodies,
  remoteEditorEpubSourceKey,
  remoteEditorTxtSourceKey,
  type ManagedEditorTarget,
} from '../lib/editor-entry-prefetch'
import {
  readCachedRemoteEpubManifest,
  readCachedRemoteEpubSource,
  readCachedRemoteTxtSource,
  readStoredEditorManifest,
  type CachedRemoteTxtSource,
} from '../lib/editor-cache-source'
import { readEditorResource } from '@/features/local-library/epub-editor'
import { fetchReaderManifest, ReaderContentSession } from '@/features/reader/lib/reader-content-client'

export type { ManagedEditorTarget }

export function editorContentUrl(book: Pick<BookDetailRes, 'id' | 'revisionId' | 'updatedAt'>): string {
  const revisionId = book.revisionId ? `&revisionId=${encodeURIComponent(book.revisionId)}` : ''
  return withReveal(`/api/v1/books/${encodeURIComponent(book.id)}/file?reader=1${revisionId}&v=${book.updatedAt}`)
}

export function useEditorBook(bookId: string) {
  return useBook(bookId)
}

export function editorAccessPath(bookId: string, target?: ManagedEditorTarget) {
  return target
    ? `/libraries/${encodeURIComponent(target.libraryId)}/books/${encodeURIComponent(target.libraryBookId)}/versions/${encodeURIComponent(target.versionLinkId)}/content/${encodeURIComponent(bookId)}/editor-access`
    : `/books/${encodeURIComponent(bookId)}/editor-access`
}

export function fetchEditorAccess(bookId: string, target?: ManagedEditorTarget) {
  return apiGet<{ data: EditorAccessRes }>(editorAccessPath(bookId, target))
}

export function decodeEditorTxtFile(bookId: string, file: File) {
  return apiUpload<{ data: EditorTxtDecodeRes }>(`/books/${encodeURIComponent(bookId)}/editor-txt-decode`, file)
}

export function useSaveEditorTxt(bookId: string, target: ManagedEditorTarget | undefined, clearSavedDraft: () => Promise<boolean>) {
  return useSaveEditorContent<EditorTxtSparseSaveReq>('txt', bookId, target, clearSavedDraft)
}

export function useSaveEditorEpub(bookId: string, target: ManagedEditorTarget | undefined, clearSavedDraft: () => Promise<boolean>) {
  return useSaveEditorContent<EditorEpubSaveReq>('epub', bookId, target, clearSavedDraft)
}

function useSaveEditorContent<T extends EditorTxtSparseSaveReq | EditorEpubSaveReq>(
  format: 'txt' | 'epub', bookId: string, target: ManagedEditorTarget | undefined, clearSavedDraft: () => Promise<boolean>,
) {
  const queryClient = useQueryClient()
  const local = useLocalCatalog()
  const account = useAuthStore((state) => state.user)
  const epoch = getAuthSessionRevision()
  const namespace = local ? `local:${JSON.stringify(local.scope)}:${bookId}` : null
  const { identities, controllers } = useMemo(() => ({ namespace, identities: new WeakMap<T, string>(), controllers: new Set<AbortController>() }), [namespace])
  useEffect(() => () => { for (const controller of controllers) controller.abort() }, [controllers])
  return useMutation({
    mutationKey: ['save-editor', format, namespace ?? bookId, ...(local ? [] : [account?.id ?? null, epoch])], networkMode: local ? 'always' : 'online',
    mutationFn: async (draft: T) => {
      if (local) {
        let identity = identities.get(draft)
        if (!identity) { identity = localRecordId(); identities.set(draft, identity) }
        const controller = new AbortController()
        controllers.add(controller)
        try { return format === 'txt'
          ? await local.operations.saveTxt({ scope: local.scope, bookId }, draft as EditorTxtSaveReq, identity, controller.signal)
          : await local.operations.saveEpub({ scope: local.scope, bookId }, draft as EditorEpubSaveReq, identity, controller.signal) }
        finally { controllers.delete(controller) }
      }
      if (getAuthSessionRevision() !== epoch) throw new DOMException('Editor account changed', 'AbortError')
      const path = format === 'epub' ? editorEpubPath(bookId, target) : target
        ? `/libraries/${encodeURIComponent(target.libraryId)}/books/${encodeURIComponent(target.libraryBookId)}/versions/${encodeURIComponent(target.versionLinkId)}/content/${encodeURIComponent(bookId)}/editor-content`
        : `/books/${encodeURIComponent(bookId)}/editor-content`
      const result = await apiPut<{ data: EditorTxtSaveRes }>(path, draft)
      if (getAuthSessionRevision() !== epoch) throw new DOMException('Editor account changed', 'AbortError')
      return result
    },
    onSuccess: async ({ data }) => {
      if (!local && getAuthSessionRevision() !== epoch) return
      // A source refresh can restart draft recovery against the new revision.
      await clearSavedDraft()
      if (!local && getAuthSessionRevision() !== epoch) return
      if (local) {
        await queryClient.invalidateQueries({ predicate: (query) => query.queryKey[0] === 'client-catalog' || query.queryKey.some((part) => typeof part === 'string' && part.startsWith('local:') && part.includes(JSON.stringify(local.scope))) })
        return
      }
      if (data.changed) {
        if (account) await invalidateReaderOpeningAfterEdit(queryClient, bookId, account.id, getSessionEpoch())
        if (getAuthSessionRevision() !== epoch) return
        // A returning reader can mount from inactive cache entries before
        // their refetch completes. Old TXT chapter paths are ordinal.
        for (const key of ['book', 'chapters', 'progress']) {
          queryClient.removeQueries({ queryKey: [key, bookId], type: 'inactive' })
        }
      }
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['book', bookId] }),
        // The editor reads its book through ['books', 'detail', bookId]; without this the
        // stale revisionId outlives the save, so the content request keeps the old revision
        // and the server rejects it.
        queryClient.invalidateQueries({ queryKey: ['books', 'detail', bookId] }),
        queryClient.invalidateQueries({ queryKey: ['chapters', bookId] }),
        queryClient.invalidateQueries({ queryKey: ['progress', bookId] }),
        queryClient.invalidateQueries({ queryKey: ['annotations', bookId] }),
        queryClient.invalidateQueries({ queryKey: ['replacements', 'book', bookId] }),
        queryClient.invalidateQueries({ queryKey: ['content-editor', bookId] }),
        queryClient.invalidateQueries({ queryKey: ['reader-content'] }),
        ...(target ? [queryClient.invalidateQueries({ queryKey: ['libraries', target.libraryId, 'catalog'] })] : []),
      ])
    },
  })
}

export function useEditorEpubSource(bookId: string, revisionId: string | null | undefined, enabled: boolean, target?: ManagedEditorTarget) {
  const local = useLocalCatalog()
  const userId = useAuthStore((state) => state.user?.id ?? null)
  const epoch = getAuthSessionRevision()
  return useQuery({
    queryKey: local
      ? ['content-editor', 'epub-source', `local:${JSON.stringify(local.scope)}:${bookId}`, revisionId]
      : remoteEditorEpubSourceKey(bookId, revisionId, target, epoch),
    networkMode: local ? 'always' : 'online',
    queryFn: async ({ signal }): Promise<{ data: EditorEpubLoadRes | EditorEpubOutlineRes }> => {
      if (local) return local.operations.readEpubSource({ scope: local.scope, bookId }, revisionId!, signal)
      if (getAuthSessionRevision() !== epoch) throw new DOMException('Editor account changed', 'AbortError')
      const cached = await readCachedRemoteEpubSource(bookId, revisionId!, userId, epoch, signal)
      if (cached) return cached
      const result = await fetchEditorEpubSource(bookId, revisionId!, target, signal)
      if (getAuthSessionRevision() !== epoch) throw new DOMException('Editor account changed', 'AbortError')
      if (result.data.revisionId !== revisionId) throw new Error('EPUB revision changed')
      return result
    },
    enabled: enabled && Boolean(revisionId),
  })
}

export function useEditorEpubDocument(bookId: string | undefined, revisionId: string | undefined, href: string | undefined, target?: ManagedEditorTarget) {
  const epoch = getAuthSessionRevision()
  return useQuery({
    queryKey: ['content-editor', 'epub-document', bookId, revisionId, target, epoch, href],
    enabled: Boolean(bookId && revisionId && href),
    staleTime: Infinity,
    queryFn: async ({ signal }) => {
      if (getAuthSessionRevision() !== epoch) throw new DOMException('Editor account changed', 'AbortError')
      const { data } = await fetchEditorEpubDocument(bookId!, revisionId!, href!, target, signal)
      if (getAuthSessionRevision() !== epoch) throw new DOMException('Editor account changed', 'AbortError')
      if (data.revisionId !== revisionId || data.href !== href) throw new Error('EPUB document changed')
      return data.content
    },
  })
}

export function useEditorChapters(bookId: string, enabled: boolean, revisionId?: string | null) {
  const local = useLocalCatalog()
  return useQuery({
    queryKey: ['content-editor', local ? `local:${JSON.stringify(local.scope)}:${bookId}` : null, 'txt-chapters', revisionId],
    networkMode: 'always', enabled: Boolean(local && enabled && revisionId),
    queryFn: async () => {
      const entry = await local!.operations.detail({ scope: local!.scope, bookId })
      if (entry.book.content?.contentId !== revisionId || !entry.book.textSource) throw new Error('TXT content revision changed')
      return { data: entry.book.textSource.chapters.map((chapter, index) => ({ ...chapter, id: localTxtEditorChapterId(chapter, index) })) }
    },
  })
}

export function useEditorTxtSource(book: ClientLibraryDetailView | undefined) {
  const local = useLocalCatalog()
  const userId = useAuthStore((state) => state.user?.id ?? null)
  const epoch = getAuthSessionRevision()
  return useQuery({
    queryKey: local
      ? ['content-editor', `local:${JSON.stringify(local.scope)}:${book?.id}`, 'txt-source', book?.revisionId]
      : remoteEditorTxtSourceKey(book?.id ?? '', book?.revisionId, epoch),
    networkMode: local ? 'always' : 'online',
    queryFn: async ({ signal }): Promise<string | EditorTxtOutlineRes | CachedRemoteTxtSource> => {
      if (!book) throw new Error('Book content is unavailable')
      if (local) return local.operations.readTxtSource({ scope: local.scope, bookId: book.id }, book.revisionId!, signal)
      if (getAuthSessionRevision() !== epoch) throw new DOMException('Editor account changed', 'AbortError')
      const cached = await readCachedRemoteTxtSource(book, userId, epoch, signal)
      if (cached) return cached
      const text = await fetchEditorTxtSource(book, signal)
      if (getAuthSessionRevision() !== epoch) throw new DOMException('Editor account changed', 'AbortError')
      return text
    },
    enabled: Boolean(book?.format === 'txt'),
  })
}

export function useEditorTxtBody(bookId: string, revisionId: string | null, unitId: string | undefined, rechapterSteps?: EditorTxtRechapterStep[]) {
  const epoch = getAuthSessionRevision()
  return useQuery({
    queryKey: ['content-editor', bookId, 'txt-body', revisionId, epoch, unitId, rechapterSteps?.map(({ id }) => id)],
    enabled: Boolean(revisionId && unitId), staleTime: Infinity,
    queryFn: async ({ signal }) => {
      const [unit] = await fetchEditorTxtBodies(bookId, { revisionId: revisionId!, unitIds: [unitId!], rechapterSteps }, signal)
      if (unit?.id !== unitId) throw new Error('TXT chapter body is unavailable')
      return unit
    },
  })
}

export function useEditorManifest(book: ClientLibraryDetailView | undefined) {
  const local = useLocalCatalog()
  const userId = useAuthStore((state) => state.user?.id ?? null)
  const epoch = getAuthSessionRevision()
  const contentUrl = book && !local ? editorContentUrl(book) : null
  return useQuery({
    queryKey: ['content-editor', 'manifest', local ? `local:${JSON.stringify(local.scope)}:${book?.id}` : book?.id, book?.revisionId, book?.updatedAt, ...(local ? [] : [epoch])],
    networkMode: local ? 'always' : 'online',
    queryFn: async ({ signal }): Promise<EditorPublicationSource> => {
      if (!book) throw new Error('Book content is unavailable')
      if (local) return local.operations.epubResources({ scope: local.scope, bookId: book.id }, book.revisionId!, signal)
      if (!contentUrl || getAuthSessionRevision() !== epoch) throw new DOMException('Editor account changed', 'AbortError')
      if (book.revisionId) {
        const cachedArchive = await readCachedRemoteEpubManifest(book.id, book.revisionId, userId, epoch, signal)
        if (cachedArchive) return cachedArchive
        const storedManifest = await readStoredEditorManifest(book.id, book.revisionId, contentUrl, epoch, signal)
        if (storedManifest) return storedManifest
      }
      const loaded = await fetchReaderManifest(contentUrl, signal)
      if (getAuthSessionRevision() !== epoch) throw new DOMException('Editor account changed', 'AbortError')
      if (book.revisionId && loaded.manifest.revisionId !== book.revisionId) throw new Error('Book content revision changed while opening the editor')
      return { ...loaded, contentUrl }
    },
    enabled: Boolean(book?.format === 'epub' && book.revisionId),
  })
}

export function useEditorReaderSession(loaded: EditorPublicationSource | undefined): ReaderContentSession | null {
  const [session, setSession] = useState<ReaderContentSession | null>(null)
  const manifest = loaded && loaded.kind !== 'local' ? loaded.manifest : null
  const accountScope = loaded && loaded.kind !== 'local' ? loaded.accountScope : null
  const epoch = loaded && loaded.kind !== 'local' ? loaded.epoch : null
  const contentUrl = loaded && loaded.kind !== 'local' ? loaded.contentUrl : null

  useEffect(() => {
    if (!manifest || accountScope === null || epoch === null || !contentUrl) {
      setSession(null)
      return
    }
    const next = new ReaderContentSession(manifest, accountScope, epoch, contentUrl, true)
    let release: (() => void) | null = null
    try {
      release = next.retain()
    } catch {
      next.destroy()
      setSession(null)
      return
    }
    setSession(next)
    return () => {
      setSession((current) => (current === next ? null : current))
      release?.()
    }
  }, [manifest, accountScope, epoch, contentUrl])

  return session
}

export function useEditorSpineText(
  book: ClientLibraryDetailView | undefined,
  loaded: EditorPublicationSource | undefined,
  path: string | undefined,
  sharedSession?: ReaderContentSession | null,
) {
  const local = useLocalCatalog()
  return useQuery({
    queryKey: ['content-editor', 'spine-text', local ? `local:${JSON.stringify(local.scope)}:${book?.id}` : book?.id, loaded && editorSourceRevision(loaded), path],
    networkMode: local ? 'always' : 'online',
    queryFn: async ({ signal }) => {
      if (!book || !loaded || !path) throw new Error('Spine content is unavailable')
      if (loaded.kind === 'local') {
        const text = await readEditorResource(loaded.file, path, undefined, signal)
        if (typeof text !== 'string') throw new Error('Spine content is unavailable')
        return text
      }
      let session: ReaderContentSession | null = null
      let release: (() => void) | null = null
      if (sharedSession) {
        try {
          release = sharedSession.retain()
          session = sharedSession
        } catch {
          // Fall back to a dedicated session if the shared one was already closed.
        }
      }
      if (!session) {
        session = new ReaderContentSession(loaded.manifest, loaded.accountScope, loaded.epoch, loaded.contentUrl, true)
        release = session.retain()
      }
      try {
        const text = await session.loadText(path, 'foreground', signal)
        if (text === null) throw new Error('Spine content is unavailable')
        return text
      } finally { release?.() }
    },
    enabled: Boolean(book && loaded && path),
  })
}
