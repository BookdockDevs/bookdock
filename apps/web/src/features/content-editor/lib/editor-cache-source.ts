import {
  createTxtEditorUnits,
  READER_MANIFEST_FORMAT_VERSION,
  recoverTxtNormalizedFromEpub,
  type Chapter,
  type ClientLibraryDetailView,
  type EditorEpubLoadRes,
  type EditorTxtSaveReq,
  type TxtRecoveryMeta,
} from '@bookdock/shared'

import { describeEditorEpub } from '@/features/local-library/epub-editor'
import { processEpubInWorker } from '@/features/local-library/epub-editor-worker'
import { storedReaderManifest } from '@/features/reader/lib/reader-content-client'
import { remoteBookCache, remoteCacheScopeKey } from '@/features/remote-cache/remote-book-cache'
import { getContentAccountScope, getSessionEpoch } from '@/lib/session-scope'
import { getAuthSessionRevision } from '@/stores/auth.store'

import type { EditorPublicationSource } from './editor-publication-source'

export interface CachedRemoteTxtSource {
  kind: 'cached-txt'
  revisionId: string
  units: EditorTxtSaveReq['chapters']
}

function assertAuthEpoch(epoch: number): void {
  if (getAuthSessionRevision() !== epoch) {
    throw new DOMException('Editor account changed', 'AbortError')
  }
}

async function readCachedRemoteBook(
  bookId: string,
  revisionId: string | null | undefined,
  format: 'txt' | 'epub',
  userId: string | null | undefined,
  epoch: number,
  signal?: AbortSignal,
) {
  if (!userId || !revisionId) return null
  signal?.throwIfAborted()
  assertAuthEpoch(epoch)
  const cached = await remoteBookCache.getBook(remoteCacheScopeKey(userId), bookId).catch(() => null)
  signal?.throwIfAborted()
  assertAuthEpoch(epoch)
  if (!cached || cached.record.revisionId !== revisionId || cached.record.format !== format) return null
  return cached
}

export async function hasMatchingRemoteBookCache(
  bookId: string,
  revisionId: string | null | undefined,
  format: 'txt' | 'epub',
  userId: string | null | undefined,
): Promise<boolean> {
  if (!userId || !revisionId) return false
  const record = await remoteBookCache.getBookRecord(remoteCacheScopeKey(userId), bookId).catch(() => null)
  return Boolean(record && record.revisionId === revisionId && record.format === format)
}

export async function readCachedRemoteEpubSource(
  bookId: string,
  revisionId: string,
  userId: string | null | undefined,
  epoch: number,
  signal: AbortSignal,
): Promise<{ data: EditorEpubLoadRes } | null> {
  const cached = await readCachedRemoteBook(bookId, revisionId, 'epub', userId, epoch, signal)
  if (!cached) return null
  try {
    const result = await processEpubInWorker({ file: cached.file }, signal)
    signal.throwIfAborted()
    assertAuthEpoch(epoch)
    return { data: { ...result.source, revisionId } }
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') throw error
    return null
  }
}

export async function readCachedRemoteEpubManifest(
  bookId: string,
  revisionId: string,
  userId: string | null | undefined,
  epoch: number,
  signal: AbortSignal,
): Promise<EditorPublicationSource | null> {
  const cached = await readCachedRemoteBook(bookId, revisionId, 'epub', userId, epoch, signal)
  if (!cached) return null
  try {
    const entries = await describeEditorEpub(cached.file, signal)
    signal.throwIfAborted()
    assertAuthEpoch(epoch)
    return { kind: 'local', file: cached.file, revisionId, entries }
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') throw error
    return null
  }
}

function resolveCachedTxtChapters(
  book: Pick<ClientLibraryDetailView, 'meta'>,
  cachedChapters: Chapter[],
): Chapter[] | null {
  const metaChapters = (book.meta as { chapters?: unknown } | undefined)?.chapters
  if (Array.isArray(metaChapters) && metaChapters.length > 0) return metaChapters as Chapter[]
  if (cachedChapters.length > 0) return cachedChapters
  return null
}

export async function readCachedRemoteTxtSource(
  book: Pick<ClientLibraryDetailView, 'id' | 'format' | 'revisionId' | 'meta'>,
  userId: string | null | undefined,
  epoch: number,
  signal?: AbortSignal,
): Promise<CachedRemoteTxtSource | null> {
  if (book.format !== 'txt' || !book.revisionId) return null
  const cached = await readCachedRemoteBook(book.id, book.revisionId, 'txt', userId, epoch, signal)
  if (!cached) return null
  const chapters = resolveCachedTxtChapters(book, cached.record.chapters)
  if (!chapters) return null
  try {
    const buffer = await cached.file.arrayBuffer()
    signal?.throwIfAborted()
    assertAuthEpoch(epoch)
    const meta = (book.meta ?? cached.record.detail?.meta) as TxtRecoveryMeta | undefined
    const recoveryMeta: TxtRecoveryMeta = {
      chapters,
      ...(typeof meta?.tocExcludedLeadingText === 'string'
        ? { tocExcludedLeadingText: meta.tocExcludedLeadingText }
        : {}),
    }
    const normalized = await recoverTxtNormalizedFromEpub(buffer, recoveryMeta)
    signal?.throwIfAborted()
    assertAuthEpoch(epoch)
    return {
      kind: 'cached-txt',
      revisionId: book.revisionId,
      units: createTxtEditorUnits(normalized, chapters),
    }
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') throw error
    return null
  }
}

export async function readStoredEditorManifest(
  bookId: string,
  revisionId: string,
  contentUrl: string,
  authEpoch: number,
  signal?: AbortSignal,
): Promise<EditorPublicationSource | null> {
  signal?.throwIfAborted()
  assertAuthEpoch(authEpoch)
  const sessionEpoch = getSessionEpoch()
  const accountScope = getContentAccountScope()
  const cached = await storedReaderManifest(bookId).catch(() => undefined)
  signal?.throwIfAborted()
  assertAuthEpoch(authEpoch)
  if (!cached || cached.revisionId !== revisionId || cached.formatVersion !== READER_MANIFEST_FORMAT_VERSION) {
    return null
  }
  if (getSessionEpoch() !== sessionEpoch) return null
  return { manifest: cached, contentUrl, epoch: sessionEpoch, accountScope }
}
