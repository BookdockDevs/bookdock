import type { QueryClient } from '@tanstack/react-query'

import { readerManifestSchema, readerOpeningPath, type BookDetailRes, type FontListItem, type ReaderOpenRes, type ReadingProgressRes, type TextReplacementRes } from '@bookdock/shared'

import { ApiError, apiGet } from '@/api/client'
import { requestScheduler, type RequestPriority } from '@/api/request-scheduler'
import { getAuthSessionRevision } from '@/stores/auth.store'
import { idbChapterTextStore, READER_CONTENT_BUDGET_BYTES } from '@/features/reader/lib/idb-chapter-store'
import { storedOpeningText, storedReaderManifest, supplyOpeningManifest } from '@/features/reader/lib/reader-content-client'
import { mergePendingProgress } from '@/features/remote-cache/offline-sync'
import { remoteBookCache, remoteCacheScopeKey } from '@/features/remote-cache/remote-book-cache'
import { isAccessRevocationError } from '@/lib/error-message'
import { withReveal } from '@/lib/reveal-hidden'
import { assertSessionEpoch, getContentAccountScope, getSessionEpoch } from '@/lib/session-scope'

const unavailableUntil = new WeakMap<QueryClient, { epoch: number; time: number }>()
const denied = new Map<string, number>()
const openingPriorities = new Map<string, RequestPriority>()
const consumersByClient = new WeakMap<QueryClient, Map<string, Set<AbortSignal>>>()
const warmOpeningsByClient = new WeakMap<QueryClient, Map<string, Set<WarmOpening>>>()

interface WarmOpening {
  claimed: boolean
  cancel(): void
}

// How long a completed opening stays reusable by the reader, including one
// warmed while the user was still looking at the book. Keeps a warmed result
// useful across a short detail-page visit without serving stale progress.
const OPENING_STALE_MS = 20_000

function openingRequestPath(bookId: string, userId: string): string {
  return withReveal(`/books/${encodeURIComponent(bookId)}/reader/open?view=web&expectedUserId=${encodeURIComponent(userId)}`)
}

function claimWarmOpening(client: QueryClient, path: string): void {
  for (const warm of warmOpeningsByClient.get(client)?.get(path) ?? []) warm.claimed = true
}

interface PersonalOpening {
  details: BookDetailRes
  progress: ReadingProgressRes | null
  fonts: FontListItem[]
  replacements: TextReplacementRes[]
}

function personalOpeningKey(bookId: string, userId: string): string {
  return `u:${userId}|personal-opening-v1|${bookId}`
}

export function personalOpeningQueryKey(epoch: number, userId: string | undefined, bookId: string | undefined) {
  return ['reader-route-local', epoch, userId, bookId] as const
}

function isPersonal(details: BookDetailRes | undefined): boolean {
  return details?.kind === 'personal' && !details.source && details.collected !== false
}

function persistOpening(key: string, value: PersonalOpening | null, epoch: number) {
  const text = JSON.stringify(value)
  if (text.length <= 2 * 1024 * 1024) {
    void idbChapterTextStore.put(key, text, () => getSessionEpoch() === epoch)
      .then(() => idbChapterTextStore.enforceBudget(key, READER_CONTENT_BUDGET_BYTES)).catch(() => {})
  }
}

export function revokePersonalOpening(bookId: string, userId: string, epoch: number) {
  assertSessionEpoch(epoch)
  const key = personalOpeningKey(bookId, userId)
  denied.set(key, epoch)
  persistOpening(key, null, epoch)
}

export async function invalidateReaderOpeningAfterEdit(
  client: QueryClient, bookId: string, userId: string, epoch: number, source: 'editor' | 'revalidation' = 'editor',
) {
  revokePersonalOpening(bookId, userId, epoch)
  const localKey = personalOpeningQueryKey(epoch, userId, bookId)
  const path = `/books/${encodeURIComponent(bookId)}/reader/open`
  const filters = {
    predicate: ({ queryKey }: { queryKey: readonly unknown[] }) => {
      if (queryKey[0] === localKey[0]) return queryKey[1] === epoch && queryKey[2] === userId && queryKey[3] === bookId
      // Revalidation runs inside this query and must finish delivering the new position.
      if (queryKey[0] === 'reader-live-progress') return source === 'editor' && queryKey[1] === userId && queryKey[2] === bookId
      if (queryKey[0] !== 'reader-opening' || queryKey[1] !== epoch || typeof queryKey[2] !== 'string') return false
      const [pathname, search] = queryKey[2].split('?')
      return pathname === path && new URLSearchParams(search).get('expectedUserId') === userId
    },
  }
  await client.cancelQueries(filters)
  client.removeQueries({ ...filters, type: 'inactive' })
  await client.invalidateQueries({ ...filters, refetchType: 'none' })
}

export async function readPersonalOpening(bookId: string, userId: string) {
  const epoch = getSessionEpoch()
  const key = personalOpeningKey(bookId, userId)
  if (getContentAccountScope() !== `u:${userId}` || denied.get(key) === epoch) return null
  const [record, manifest, pending] = await Promise.all([
    idbChapterTextStore.get(key),
    storedReaderManifest(bookId),
    remoteBookCache.getPendingProgress(remoteCacheScopeKey(userId), bookId).catch(() => null),
  ])
  assertSessionEpoch(epoch)
  if (!record || !manifest) return null
  let snapshot: PersonalOpening | null
  try { snapshot = JSON.parse(record.text) } catch { return null }
  if (!snapshot || !isPersonal(snapshot.details) || snapshot.details.id !== bookId
    || snapshot.details.revisionId !== manifest.revisionId || !Array.isArray(snapshot.fonts)
    || !Array.isArray(snapshot.replacements) || (snapshot.details.effectiveHidden && !withReveal('/').includes('showHidden=1'))) return null
  if (snapshot.progress !== null) {
    const progress = snapshot.progress
    const fallbackMatches = progress?.locationAvailable === false && progress.positionFallback?.revisionId === manifest.revisionId
    if (typeof progress?.updatedAt !== 'number' || (typeof progress.cfi !== 'string' && !fallbackMatches)) return null
  }
  const projected = pending?.body.expectedUpdatedAt === (snapshot.progress?.updatedAt ?? null)
    && pending.revisionId === manifest.revisionId ? mergePendingProgress(snapshot.progress, pending) : snapshot.progress
  for (const progress of new Set([projected, snapshot.progress])) {
    const path = readerOpeningPath(manifest, progress)
    if (!path || !manifest.spine.some((item) => item.path === path)) continue
    const text = await storedOpeningText(manifest, path)
    assertSessionEpoch(epoch)
    if (text && denied.get(key) !== epoch) {
      return { snapshot, progress, manifest, entry: { path, data: { text } }, epoch }
    }
  }
  return null
}

export async function loadPersonalOpening(bookId: string, userId: string, client?: QueryClient) {
  const epoch = getSessionEpoch()
  const key = personalOpeningKey(bookId, userId)
  if (getContentAccountScope() !== `u:${userId}` || denied.get(key) === epoch) return null
  if (!client) return readPersonalOpening(bookId, userId)

  const opening = await client.fetchQuery({
    queryKey: personalOpeningQueryKey(epoch, userId, bookId),
    queryFn: () => readPersonalOpening(bookId, userId),
    networkMode: 'always',
    staleTime: Infinity,
    gcTime: 0,
    retry: false,
  })
  assertSessionEpoch(epoch)
  if (denied.get(key) === epoch || (opening?.snapshot.details.effectiveHidden && !withReveal('/').includes('showHidden=1'))) return null
  return opening
}

export async function savePersonalOpeningProgress(userId: string, bookId: string, progress: ReadingProgressRes, epoch: number) {
  const key = personalOpeningKey(bookId, userId)
  const record = await idbChapterTextStore.get(key)
  if (!record || epoch !== getSessionEpoch() || denied.get(key) === epoch) return
  try {
    const snapshot: PersonalOpening | null = JSON.parse(record.text)
    const revisionId = progress.locationAvailable === false ? progress.positionFallback?.revisionId : progress.progressRevisionId
    if (snapshot && snapshot.details.revisionId === revisionId
      && (snapshot.progress?.updatedAt ?? 0) <= progress.updatedAt) persistOpening(key, { ...snapshot, progress }, epoch)
  } catch {}
}

export function fetchRemoteReaderOpening(
  client: QueryClient,
  bookId: string,
  userId: string,
  consumerSignal?: AbortSignal,
  priority: RequestPriority = 'foreground',
  fresh = false,
): Promise<ReaderOpenRes | null> {
  if (consumerSignal?.aborted) return Promise.reject(consumerSignal.reason)
  const epoch = getSessionEpoch()
  const unavailable = unavailableUntil.get(client)
  if (unavailable?.epoch === epoch && unavailable.time > Date.now()) return Promise.resolve(null)
  const path = openingRequestPath(bookId, userId)
  if (priority === 'foreground') claimWarmOpening(client, path)
  const priorityKey = `${epoch}:${path}`
  if (priority === 'foreground' || !openingPriorities.has(priorityKey)) {
    openingPriorities.set(priorityKey, priority)
  }
  if (priority === 'foreground') {
    requestScheduler.promoteByPrefix(`GET:${getAuthSessionRevision()}:${path}`, 'foreground')
  }
  const queryKey = ['reader-opening', epoch, path]
  const request = client.fetchQuery({
    queryKey,
    staleTime: fresh ? 0 : OPENING_STALE_MS,
    gcTime: 30_000,
    retry: false,
    queryFn: async ({ signal }) => {
      try {
        const cached = await storedReaderManifest(bookId)
        signal.throwIfAborted()
        assertSessionEpoch(epoch)
        const effectivePriority = openingPriorities.get(priorityKey) ?? priority
        try {
          const url = cached ? `${path}&cachedRevisionId=${encodeURIComponent(cached.revisionId)}` : path
          const { data } = await apiGet<{ data: ReaderOpenRes }>(url, { signal, priority: effectivePriority })
          signal.throwIfAborted()
          assertSessionEpoch(epoch)
          if (!data?.details || data.details.id !== bookId || data.book.id !== bookId
            || data.details.revisionId !== data.book.revisionId) return null
          const { publication } = data
          if (publication.mode === 'cached' && cached?.revisionId === data.book.revisionId && cached) {
            supplyOpeningManifest(cached, epoch)
          } else if (publication.mode === 'manifest') {
            const parsed = readerManifestSchema.safeParse(publication.manifest)
            if (parsed.success && parsed.data.bookId === bookId && parsed.data.revisionId === data.book.revisionId) {
              supplyOpeningManifest(parsed.data, epoch, publication.initialEntry)
            }
          }
          const key = personalOpeningKey(bookId, userId)
          if (isPersonal(data.details) && data.fonts && data.replacements
            && (publication.mode === 'manifest' || publication.mode === 'cached')) {
            denied.delete(key)
            persistOpening(key, { details: data.details, progress: data.progress, fonts: data.fonts, replacements: data.replacements }, epoch)
          } else if (!isPersonal(data.details)) revokePersonalOpening(bookId, userId, epoch)
          return data
        } catch (error) {
          if (error instanceof ApiError && error.status === 404 && error.code === 'UNKNOWN') {
            assertSessionEpoch(epoch)
            unavailableUntil.set(client, { epoch, time: Date.now() + 60_000 })
            return null
          }
          if (isAccessRevocationError(error) || error instanceof ApiError && error.code === 'BOOK_NOT_FOUND') {
            revokePersonalOpening(bookId, userId, epoch)
          }
          throw error
        }
      } finally {
        openingPriorities.delete(priorityKey)
      }
    },
  })
  if (!consumerSignal) return request
  const key = JSON.stringify(queryKey)
  let byKey = consumersByClient.get(client)
  if (!byKey) { byKey = new Map(); consumersByClient.set(client, byKey) }
  const consumers = byKey.get(key) ?? new Set<AbortSignal>()
  byKey.set(key, consumers)
  consumers.add(consumerSignal)
  return new Promise((resolve, reject) => {
    const release = () => {
      consumerSignal.removeEventListener('abort', abort)
      consumers.delete(consumerSignal)
      if (consumers.size === 0 && byKey.get(key) === consumers) byKey.delete(key)
    }
    const abort = () => {
      release()
      if (consumers.size === 0) void client.cancelQueries({ queryKey, exact: true })
      reject(consumerSignal.reason)
    }
    consumerSignal.addEventListener('abort', abort, { once: true })
    void request.then((result) => { release(); resolve(result) }, (error) => { release(); reject(error) })
  })
}

/**
 * Starts the opening request ahead of navigation. The returned handle cancels
 * the request when the user leaves; a foreground open claims the warm entry
 * first, so navigating into the reader never cancels the request it reuses.
 */
export function warmRemoteReaderOpening(client: QueryClient, bookId: string, userId: string): () => void {
  const path = openingRequestPath(bookId, userId)
  let byPath = warmOpeningsByClient.get(client)
  if (!byPath) { byPath = new Map(); warmOpeningsByClient.set(client, byPath) }
  const handles = byPath.get(path) ?? new Set<WarmOpening>()
  byPath.set(path, handles)

  const controller = new AbortController()
  const warm: WarmOpening = {
    claimed: false,
    cancel: () => {
      if (!warm.claimed) controller.abort(new DOMException('Reader warmup cancelled', 'AbortError'))
    },
  }
  handles.add(warm)
  void fetchRemoteReaderOpening(client, bookId, userId, controller.signal, 'background')
    .catch(() => {})
    .finally(() => {
      handles.delete(warm)
      if (handles.size === 0 && byPath.get(path) === handles) byPath.delete(path)
    })
  return () => {
    handles.delete(warm)
    warm.cancel()
  }
}

/**
 * Revalidates an already-open reader: ownership, revision and progress only.
 * The server answers metadataOnly refreshes without manifest, fonts or
 * replacements, so focus and reconnect checks stay cheap.
 */
export async function revalidateRemoteReaderOpening(
  bookId: string,
  userId: string,
  signal?: AbortSignal,
): Promise<{ details?: BookDetailRes; progress: ReadingProgressRes | null } | null> {
  const path = withReveal(`/books/${encodeURIComponent(bookId)}/reader/open?view=web&metadataOnly=1&expectedUserId=${encodeURIComponent(userId)}`)
  const { data } = await apiGet<{ data: ReaderOpenRes }>(path, { signal, priority: 'foreground' })
  if (!data?.book || data.book.id !== bookId) return null
  if (data.details && (data.details.id !== bookId || data.details.revisionId !== data.book.revisionId)) return null
  return { details: data.details, progress: data.progress }
}
