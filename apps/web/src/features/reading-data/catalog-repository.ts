import type { BookDetailRes, ClientBookRef, ClientLibraryDetailView } from '@bookdock/shared'

import { apiGet } from '@/api/client'
import { withReveal } from '@/lib/reveal-hidden'
import { localCatalogDetailView } from '@/features/local-library/catalog-view'

export function guardedRemoteCatalogRead<T>(path: string, signal?: AbortSignal): Promise<T> {
  return apiGet<T>(path, { signal, priority: 'interactive' })
}

export interface CatalogVaultDetailReader {
  detail(ref: ClientBookRef, signal?: AbortSignal): Promise<{
    book: Parameters<typeof localCatalogDetailView>[0]
    state: Parameters<typeof localCatalogDetailView>[1]
    organization: Parameters<typeof localCatalogDetailView>[2]
  }>
  getBookPreferences(ref: ClientBookRef): Promise<Parameters<typeof localCatalogDetailView>[3]>
}

export async function readCatalogBookDetail(
  bookId: string,
  options: {
    isLocal: boolean
    bookRef: ClientBookRef
    vault: CatalogVaultDetailReader
    signal?: AbortSignal
  },
): Promise<{ data: ClientLibraryDetailView }> {
  if (options.isLocal) {
    const entry = await options.vault.detail(options.bookRef, options.signal)
    const settings = await options.vault.getBookPreferences(options.bookRef)
    options.signal?.throwIfAborted()
    return { data: localCatalogDetailView(entry.book, entry.state, entry.organization, settings) }
  }
  return guardedRemoteCatalogRead<{ data: BookDetailRes }>(withReveal(`/books/${encodeURIComponent(bookId)}`), options.signal)
}
