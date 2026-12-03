import { useQuery, type QueryClient } from '@tanstack/react-query'
import type { ClientBookRef } from '@bookdock/shared'

import { localLibraryRepository } from '@/features/local-library/repository'
import { LOCAL_VAULT_ID } from '@/features/local-library/id'
import { warmReaderEntry, type WarmReaderEntryOptions } from './reader-entry-prefetch'
import { remoteReaderSession } from './remote-reader-session'

export const readerRepository = {
  async resolveBookIsLocal(bookId: string): Promise<boolean> {
    const ref: ClientBookRef = { scope: { kind: 'local', vaultId: LOCAL_VAULT_ID }, bookId }
    try {
      await localLibraryRepository.getBook(ref)
      return true
    } catch {
      return false
    }
  },

  warmEntry(queryClient: QueryClient | undefined, options: WarmReaderEntryOptions): void {
    warmReaderEntry(queryClient, options)
  },

  openRemoteSession(bookId: string, guest: boolean, queryClient?: QueryClient, localOpeningUserId?: string) {
    return remoteReaderSession(bookId, guest, queryClient, localOpeningUserId)
  },
}

export function useRouteBookIsLocal(bookId: string | undefined) {
  return useQuery({
    queryKey: ['book-source-resolve', bookId],
    queryFn: () => readerRepository.resolveBookIsLocal(bookId!),
    enabled: Boolean(bookId),
    networkMode: 'always',
    staleTime: 0,
  })
}
