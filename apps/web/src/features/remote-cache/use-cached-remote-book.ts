import { useQuery } from '@tanstack/react-query'

import { remoteBookCache, remoteCacheScopeKey } from './remote-book-cache'

export function remoteBookCacheQueryKey(scopeKey: string, bookId: string | undefined) {
  return ['remote-book-cache', scopeKey, bookId] as const
}

export function useCachedRemoteBook(bookId: string | undefined, userId: string | null | undefined, enabled = true) {
  const scopeKey = remoteCacheScopeKey(userId)
  return useQuery({
    queryKey: remoteBookCacheQueryKey(scopeKey, bookId),
    queryFn: async () => {
      const record = await remoteBookCache.getBookRecord(scopeKey, bookId!)
      return record ? {
        revisionId: record.revisionId,
        promptedUpdateRevisionId: record.promptedUpdateRevisionId,
      } : null
    },
    enabled: enabled && !!bookId && typeof indexedDB !== 'undefined',
    networkMode: 'always',
    staleTime: Infinity,
    retry: false,
  })
}
