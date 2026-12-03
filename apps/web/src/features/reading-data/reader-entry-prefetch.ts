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
  if (!prefetch) return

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
      .then(({ fetchRemoteReaderOpening }) => fetchRemoteReaderOpening(queryClient, bookId, account.id, undefined, 'background'))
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
