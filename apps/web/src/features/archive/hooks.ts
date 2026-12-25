import { useMemo } from 'react'
import { useInfiniteQuery, useQuery } from '@tanstack/react-query'

import type { ArchiveBooksQuery, ClientBookRef, ReadingRange } from '@bookdock/shared'

import { isDeviceBook } from '@/features/reading-data/book-source'
import { useLocalReader } from '@/features/reading-data/reader-source-context'
import { useCatalogRevealHidden } from '@/features/reading-data/useCatalogRevealHidden'
import { useVaultCapable } from '@/features/reading-data/vault-availability'
import { deviceCatalogOperations } from '@/features/local-library/catalog'
import {
  readArchiveBookDetail,
  readArchiveBooksPage,
  readArchiveOverview,
  resolveArchiveBookAuthority,
  type ArchiveBookDetailFilterOptions,
  type ArchiveMode,
} from '@/features/reading-data/archive-repository'
import { useAuthStore } from '@/stores/auth.store'
import { archiveRangeParams } from './archive-scope'

function useArchiveMode() {
  const vaultCapable = useVaultCapable()
  const user = useAuthStore((state) => state.user)
  const device = useMemo(() => (vaultCapable ? deviceCatalogOperations() : null), [vaultCapable])
  // Without a session the server half is unreachable by policy, so it is not
  // probed at all: an anonymous visitor's archive stays device-only.
  const mode: ArchiveMode = !device ? 'server' : user ? 'merged' : 'device'
  return { mode, device }
}

function useOverviewQuery(
  kind: 'overview' | 'previous-overview',
  range: ReadingRange | undefined,
  enabled: boolean,
  previousRange?: ReadingRange,
) {
  const { mode, device } = useArchiveMode()
  const { revealHidden } = useCatalogRevealHidden()
  const bounded = range?.from || range?.to ? range : undefined
  const params = archiveRangeParams(bounded).toString()
  const prevParams = previousRange?.from || previousRange?.to ? archiveRangeParams(previousRange).toString() : ''
  return useQuery({
    queryKey: ['archive', mode, kind, params, revealHidden, ...(prevParams ? [prevParams] : [])],
    networkMode: mode === 'server' ? 'online' : 'always',
    queryFn: ({ signal }) => readArchiveOverview(mode, device, range, params, signal, previousRange, revealHidden),
    enabled,
    staleTime: 30_000,
  })
}

export function useArchiveOverview(range?: ReadingRange, enabled = true, previousRange?: ReadingRange) {
  return useOverviewQuery('overview', range, enabled, previousRange)
}

export function usePreviousArchiveOverview(range?: ReadingRange, enabled = true) {
  return useOverviewQuery('previous-overview', range, Boolean(enabled && (range?.from || range?.to)))
}

export function useInfiniteArchiveBookDetail(
  bookVersionId: string | null,
  enabled = true,
  range?: ReadingRange,
  options: Pick<ArchiveBookDetailFilterOptions, 'type' | 'sort' | 'pageSize'> = {},
) {
  const local = useLocalReader()
  const params = archiveRangeParams(range).toString()
  const { type = 'all', sort = 'time-desc', pageSize } = options
  return useInfiniteQuery({
    queryKey: ['archive', ...(local ? [local.namespace] : []), 'book', bookVersionId, params, type, sort, pageSize ?? null],
    networkMode: local ? 'always' : 'online',
    queryFn: ({ pageParam = 1, signal }) =>
      readArchiveBookDetail(bookVersionId!, local, range, params, signal, {
        type,
        sort,
        page: pageSize === undefined ? undefined : pageParam,
        pageSize,
      }),
    initialPageParam: 1,
    getNextPageParam: (lastPage) => (lastPage.data.page?.hasMore ? lastPage.data.page.page + 1 : undefined),
    enabled: Boolean(bookVersionId) && enabled,
    staleTime: 30_000,
  })
}

/**
 * Which half a selected archive row lives in. When `ref` is supplied from list
 * navigation, authority resolves without probing the device vault.
 */
export function useLocalArchiveBook(bookId: string | null, ref?: ClientBookRef | null) {
  const { device } = useArchiveMode()
  return useQuery({
    queryKey: ['archive', 'device-book', bookId, ref?.scope ?? null],
    networkMode: 'always',
    initialData: ref ? isDeviceBook(ref) : undefined,
    queryFn: () => resolveArchiveBookAuthority(bookId!, device, ref),
    enabled: Boolean(bookId) && !ref && Boolean(device),
    staleTime: 30_000,
  })
}

export function useArchiveBooksInfinite(query: {
  search?: string
  type?: ArchiveBooksQuery['type']
  sort: ArchiveBooksQuery['sort']
  readStatus?: ArchiveBooksQuery['readStatus']
  tag?: string
  pageSize?: number
  range?: ReadingRange
}) {
  const { mode, device } = useArchiveMode()
  const { revealHidden } = useCatalogRevealHidden()
  const pageSize = query.pageSize ?? 20
  const rangeParams = archiveRangeParams(query.range).toString()
  return useInfiniteQuery({
    queryKey: ['archive', mode, 'books-infinite', query.search?.trim(), query.type, query.sort, query.readStatus, query.tag?.trim(), pageSize, rangeParams, revealHidden],
    networkMode: mode === 'server' ? 'online' : 'always',
    queryFn: ({ pageParam = 1, signal }) =>
      readArchiveBooksPage(mode, device, query, pageParam, pageSize, signal, revealHidden),
    initialPageParam: 1,
    getNextPageParam: (lastPage) => {
      if (!lastPage.data.hasMore) return undefined
      return lastPage.data.page + 1
    },
    staleTime: 30_000,
  })
}
