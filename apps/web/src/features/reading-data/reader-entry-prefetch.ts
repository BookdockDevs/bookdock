import { useCallback, useContext } from 'react'
import { QueryClientContext, type QueryClient } from '@tanstack/react-query'

import type { BookDetailRes, ChapterListRes } from '@bookdock/shared'

import { apiGet } from '@/api/client'
import { LOCAL_VAULT_ID } from '@/features/local-library/id'
import { openLocalReaderSession } from '@/features/local-library/reader-session'
import { withReveal } from '@/lib/reveal-hidden'
import { assertSessionEpoch, getSessionEpoch } from '@/lib/session-scope'
import { useAuthStore } from '@/stores/auth.store'

export interface WarmReaderEntryOptions {
  bookId: string
  isLocal: boolean
  prefetch?: boolean
}

interface WarmBook {
  path: string
  epoch: number
  expiresAt: number
  response?: { data: BookDetailRes }
}

const warmedBooks = new WeakMap<QueryClient, WarmBook>()

const WARM_ENTRY_DELAY_MS = 400
const HOVER_WARM_DELAY_MS = 120
let activeHoverWarmup: (() => void) | undefined

export interface ScheduleWarmReaderEntryOptions {
  bookId: string
  isLocal: boolean
  delayMs?: number
}

/** Cancels the opening warmup started by hovering a book card. */
export function cancelHoverReaderWarmup(): void {
  activeHoverWarmup?.()
  activeHoverWarmup = undefined
}

/**
 * Schedules a background opening while the user is likely to open the book
 * (detail-page dwell, card hover). Returns a cancel handle for leaving the
 * gesture; a real open claims the request instead of cancelling it.
 */
export function scheduleWarmReaderEntry(
  queryClient: QueryClient | undefined,
  { bookId, isLocal, delayMs = WARM_ENTRY_DELAY_MS }: ScheduleWarmReaderEntryOptions,
): () => void {
  if (!queryClient || !bookId || isLocal) return () => undefined
  const account = useAuthStore.getState().user
  if (!account) return () => undefined
  const epoch = getSessionEpoch()
  let closed = false
  let cancelWarm: (() => void) | undefined
  const cancel = () => {
    if (closed) return
    closed = true
    clearTimeout(timer)
    cancelWarm?.()
  }
  const timer = setTimeout(() => {
    if (getSessionEpoch() !== epoch || useAuthStore.getState().user?.id !== account.id) return
    void import('./remote-reader-opening')
      .then(({ warmRemoteReaderOpening }) => {
        if (closed) return
        cancelWarm = warmRemoteReaderOpening(queryClient, bookId, account.id)
      })
      .catch(() => undefined)
  }, delayMs)
  return cancel
}

function scheduleHoverWarmup(queryClient: QueryClient | undefined, options: WarmReaderEntryOptions): void {
  cancelHoverReaderWarmup()
  const cancel = scheduleWarmReaderEntry(queryClient, { bookId: options.bookId, isLocal: options.isLocal, delayMs: HOVER_WARM_DELAY_MS })
  activeHoverWarmup = () => {
    activeHoverWarmup = undefined
    cancel()
  }
}

export function takeWarmReaderBook(client: QueryClient, bookId: string): WarmBook['response'] | undefined {
  const warmed = warmedBooks.get(client)
  if (!warmed?.response || warmed.path !== withReveal(`/books/${encodeURIComponent(bookId)}`)) return undefined
  warmedBooks.delete(client)
  if (warmed.epoch !== getSessionEpoch() || warmed.expiresAt <= Date.now()
    || client.getQueryData(['book', bookId]) !== warmed.response) return undefined
  return warmed.response
}

export function preloadReaderRouteModule(isLocal: boolean): void {
  // Skip lazy chunk preloads under Vitest so tests that navigate and exit
  // immediately do not race Vite environment teardown mid-import.
  if (import.meta.env.MODE === 'test') return
  void (isLocal
    ? import('@/features/local-library/LocalReaderRoute')
    : import('@/features/reader/Reader')).catch(() => undefined)
}

/**
 * Seeds source dispatch and starts loading reader payloads at click/open time
 * so /books/$id does not stall behind sequential route-dispatch queries.
 */
export function warmReaderEntry(
  queryClient: QueryClient | undefined,
  { bookId, isLocal, prefetch = true }: WarmReaderEntryOptions,
): void {
  if (!bookId) return
  preloadReaderRouteModule(isLocal)
  if (!queryClient) return

  queryClient.setQueryData(['book-source-resolve', bookId], isLocal)
  if (!prefetch) {
    scheduleHoverWarmup(queryClient, { bookId, isLocal, prefetch: false })
    return
  }
  // A real navigation takes over the hover warmup; pointer-leave must no
  // longer be able to cancel the request the reader is about to reuse.
  activeHoverWarmup = undefined

  if (isLocal) {
    void queryClient.prefetchQuery({
      queryKey: ['local-library', 'session', LOCAL_VAULT_ID, bookId],
      queryFn: () => openLocalReaderSession({ scope: { kind: 'local', vaultId: LOCAL_VAULT_ID }, bookId }),
      staleTime: Infinity,
    })
    return
  }

  const account = useAuthStore.getState().user
  if (account) {
    void import('./remote-reader-opening')
      .then(({ fetchRemoteReaderOpening }) => fetchRemoteReaderOpening(queryClient, bookId, account.id, undefined, 'foreground'))
      .catch(() => {})
    return
  }
  const path = withReveal(`/books/${encodeURIComponent(bookId)}`)
  const epoch = getSessionEpoch()
  const attempt: WarmBook = { path, epoch, expiresAt: 0 }
  warmedBooks.set(queryClient, attempt)
  let fetched = false
  void queryClient.prefetchQuery({
    queryKey: ['book', bookId],
    queryFn: async ({ signal }) => {
      const response = await apiGet<{ data: BookDetailRes }>(path, signal)
      signal.throwIfAborted()
      assertSessionEpoch(epoch)
      fetched = true
      return response
    },
    staleTime: 10_000,
  }).then(() => {
    const state = queryClient.getQueryState<{ data: BookDetailRes }>(['book', bookId])
    if (!fetched || warmedBooks.get(queryClient) !== attempt || getSessionEpoch() !== epoch || !state?.data || state.status !== 'success') return
    attempt.expiresAt = state.dataUpdatedAt + 10_000
    attempt.response = state.data
  })
  void queryClient.prefetchQuery({
    queryKey: ['chapters', bookId],
    queryFn: () => apiGet<ChapterListRes>(withReveal(`/books/${encodeURIComponent(bookId)}/chapters`)),
    staleTime: 10_000,
  })
}

export function useWarmReaderEntry() {
  const queryClient = useContext(QueryClientContext)
  return useCallback(
    (options: WarmReaderEntryOptions) => warmReaderEntry(queryClient, options),
    [queryClient],
  )
}
