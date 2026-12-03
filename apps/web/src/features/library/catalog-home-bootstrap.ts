import type { QueryClient } from '@tanstack/react-query'

import type { CatalogHomeRes, CatalogSidebarCounts } from '@bookdock/shared'

import { apiGet } from '@/api/client'
import { assertSessionEpoch, getSessionEpoch } from '@/lib/session-scope'
import { writeStoredSettings } from '@/lib/settings-cache'

const firstPages = new WeakMap<QueryClient, { home: CatalogHomeRes; epoch: number; expiresAt: number }>()

export function sidebarBookCountKey(kind: keyof CatalogSidebarCounts, showHidden: boolean) {
  return ['books', 'sidebar-count', showHidden, kind] as const
}

export function fetchCatalogHome(client: QueryClient, userId: string, pageSize: number, showHidden: boolean) {
  const epoch = getSessionEpoch()
  return client.fetchQuery({
    queryKey: ['catalog-home', epoch, userId, pageSize, showHidden],
    staleTime: 10_000,
    gcTime: 30_000,
    retry: false,
    queryFn: async ({ signal }) => {
      const query = new URLSearchParams({ expectedUserId: userId, pageSize: String(pageSize), showHidden: showHidden ? '1' : '0' })
      const { data } = await apiGet<{ data: CatalogHomeRes }>(`/catalog/home?${query}`, signal)
      signal.throwIfAborted()
      assertSessionEpoch(epoch)
      if (data?.session?.id !== userId || data.showHidden !== showHidden || data.books.pageSize !== pageSize) {
        throw new Error('Invalid catalog home response')
      }
      return data
    },
  })
}

export function primeCatalogHome(client: QueryClient, home: CatalogHomeRes): void {
  firstPages.set(client, { home, epoch: getSessionEpoch(), expiresAt: Date.now() + 10_000 })
  const privateLibrary = home.libraries.find((library) => library.type === 'private')
  client.setQueryData(['auth', 'instance'], { data: home.instance })
  client.setQueryData(['auth', 'me'], { data: home.session })
  client.setQueryData(['settings'], { data: home.settings })
  writeStoredSettings(home.settings, home.session.id)
  client.setQueryData(['libraries'], { data: home.libraries })
  client.setQueryData(['shelves', 'account', home.showHidden], { data: home.shelves })
  client.setQueryData(['tags', 'account', home.showHidden], { data: home.tags })
  const counts = home.sidebarCounts
  if (counts) {
    for (const kind of ['all', 'unshelved', 'uncategorized'] as const) {
      client.setQueryData(sidebarBookCountKey(kind, home.showHidden), counts[kind])
    }
  }
  if (privateLibrary) {
    client.setQueryData(['libraries', privateLibrary.id, 'categories', home.showHidden], { data: home.categories })
  }
}

export function takeCatalogHomePage(client: QueryClient | undefined, params: URLSearchParams): CatalogHomeRes['books'] | undefined {
  if (!client) return undefined
  const cached = firstPages.get(client)
  if (!cached || cached.epoch !== getSessionEpoch() || cached.expiresAt <= Date.now()) return undefined
  const { home } = cached
  const expected = new URLSearchParams({
    page: '1', pageSize: String(home.books.pageSize), sortBy: home.sort.field, sortOrder: home.sort.dir,
  })
  if (home.showHidden) expected.set('showHidden', '1')
  if (expected.size !== params.size || [...expected].some(([key, value]) => params.get(key) !== value)) return undefined
  firstPages.delete(client)
  return home.books
}
