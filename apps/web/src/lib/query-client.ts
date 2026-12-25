import { MutationCache, QueryCache, QueryClient } from '@tanstack/react-query'

import { ApiError } from '@/api/client'
import { isAccessRevocationError } from '@/lib/error-message'
import { fetchSettings, seedSettingsQuery } from '@/lib/settings-cache'
import { clearLibraryNamesSnapshot } from '@/lib/library-name-cache'
import { useAuthStore } from '@/stores/auth.store'
import { useUiStore } from '@/stores/ui.store'

export const queryClient = new QueryClient({
  queryCache: new QueryCache({
    onError: (error, query) => {
      if (isAccessRevocationError(error)) {
        // Access revoked: evict cached data while preserving error status and error object
        query.setState({ data: undefined })
        clearLibraryNamesSnapshot(useAuthStore.getState().user?.id)
      }
    },
  }),
  mutationCache: new MutationCache(),
  defaultOptions: {
    queries: {
      staleTime: Infinity,
      refetchOnWindowFocus: false,
      retry: (failureCount, error) => !(error instanceof ApiError) && failureCount < 1,
    },
  },
})

queryClient.setQueryDefaults(['settings'], {
  queryFn: fetchSettings,
  staleTime: 10_000,
})

// Reading sessions routinely exceed TanStack Query's 5-minute default gcTime.
// Keep lightweight library shell and list caches alive across sessions so
// returning from the reader renders immediately while refreshing in the background.
export const LIBRARY_CACHE_GC_TIME_MS = 4 * 60 * 60 * 1000
const LIBRARY_CACHE_KEYS = [
  ['books'],
  ['libraries'],
  ['shelves'],
  ['tags'],
  ['reading-records'],
  ['archive'],
  ['client-catalog'],
] as const

for (const key of LIBRARY_CACHE_KEYS) {
  queryClient.setQueryDefaults(key, { gcTime: LIBRARY_CACHE_GC_TIME_MS })
}

const initialUser = useAuthStore.getState().user
if (initialUser?.id) {
  seedSettingsQuery(queryClient, initialUser.id)
}

useAuthStore.subscribe((state, previous) => {
  if (state.user?.id === previous.user?.id && state.user?.role === previous.user?.role) return
  const filters = { predicate: (query: { queryKey: readonly unknown[] }) => query.queryKey[0] !== 'auth' && query.queryKey[0] !== 'local-library' && !(query.queryKey[0] === 'client-catalog' && query.queryKey[1] === 'local') && !query.queryKey.some((part) => typeof part === 'string' && part.startsWith('local:')) }
  void queryClient.cancelQueries(filters)
  queryClient.removeQueries(filters)
  void queryClient.invalidateQueries({ queryKey: ['auth', 'me'] })
  if (state.user?.id) {
    seedSettingsQuery(queryClient, state.user.id)
  }
})

useUiStore.subscribe((state, previous) => {
  if (state.revealHidden === previous.revealHidden) return
  const prefixes = ['books', 'book', 'shelves', 'tags', 'chapters', 'progress', 'annotations', 'reading-records', 'archive', 'batch-selection']
  const filters = { predicate: (query: { queryKey: readonly unknown[] }) => prefixes.includes(String(query.queryKey[0])) }
  // Cancel first so an older hidden-inclusive response cannot repopulate a reset cache.
  void queryClient.cancelQueries(filters)
  void queryClient.resetQueries(filters)
})
