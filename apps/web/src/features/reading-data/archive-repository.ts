import type {
  ArchiveBookItem,
  ArchiveBooksQuery,
  ArchiveOverview,
  ArchivePage,
  ClientArchiveBookDetailView,
  ClientArchiveBookView,
  ClientBookRef,
  ReadingRange,
} from '@bookdock/shared'

import { apiGet } from '@/api/client'
import { withReveal } from '@/lib/reveal-hidden'
import { deviceCatalogOperations } from '@/features/local-library/catalog'
import { isDeviceBook } from './book-source'
import type { LocalReaderSession } from './reader-source-context'
import { archiveRangeParams } from '@/features/archive/archive-scope'
import { mergeArchiveOverviews, mergeArchivePage } from '@/features/archive/archive-merge'

export type ArchiveMode = 'device' | 'merged' | 'server'
type DeviceOps = ReturnType<typeof deviceCatalogOperations>

export async function readArchiveOverview(
  mode: ArchiveMode,
  device: DeviceOps | null,
  range: ReadingRange | undefined,
  params: string,
  signal?: AbortSignal,
  previousRange?: ReadingRange,
  showHidden = false,
): Promise<{ data: ArchiveOverview }> {
  const query = new URLSearchParams(params)
  if (previousRange?.from) query.set('previousFrom', previousRange.from)
  if (previousRange?.to) query.set('previousTo', previousRange.to)
  const qs = query.toString()
  const fetchRemote = async () =>
    (await apiGet<{ data: ArchiveOverview }>(withReveal(`/archive/overview${qs ? `?${qs}` : ''}`), signal)).data

  if (mode === 'server' || !device) return { data: await fetchRemote() }
  const [deviceOverview, devicePrevious] = await Promise.all([
    device.getArchiveOverview(range, showHidden),
    previousRange ? device.getArchiveOverview(previousRange, showHidden) : Promise.resolve(undefined),
  ])
  signal?.throwIfAborted()
  if (mode === 'device') {
    return { data: devicePrevious ? { ...deviceOverview, previous: devicePrevious } : deviceOverview }
  }
  if (deviceOverview.totalBooks === 0 && deviceOverview.counts.total === 0 && (!devicePrevious || devicePrevious.totalBooks === 0)) {
    return { data: await fetchRemote() }
  }
  try {
    const remote = await fetchRemote()
    const merged = mergeArchiveOverviews(remote, deviceOverview)
    const mergedPrevious = remote.previous && devicePrevious
      ? mergeArchiveOverviews(remote.previous, devicePrevious)
      : remote.previous ?? devicePrevious
    return { data: mergedPrevious ? { ...merged, previous: mergedPrevious } : merged }
  } catch (error) {
    if (signal?.aborted) throw error
    return { data: devicePrevious ? { ...deviceOverview, previous: devicePrevious } : deviceOverview }
  }
}

export interface ArchiveBookDetailFilterOptions {
  type?: 'all' | 'highlight' | 'bookmark' | 'idea' | 'review'
  sort?: 'time-desc' | 'time-asc'
  page?: number
  pageSize?: number
}

export async function readArchiveBookDetail(
  bookVersionId: string,
  local: LocalReaderSession | null,
  range: ReadingRange | undefined,
  params: string,
  signal?: AbortSignal,
  options?: ArchiveBookDetailFilterOptions,
): Promise<{ data: ClientArchiveBookDetailView }> {
  if (local) return local.getArchiveNotes(range)
  const query = new URLSearchParams(params)
  if (options?.type && options.type !== 'all') query.set('type', options.type)
  if (options?.sort) query.set('sort', options.sort)
  if (options?.page !== undefined) query.set('page', String(options.page))
  if (options?.pageSize !== undefined) query.set('pageSize', String(options.pageSize))
  const qs = query.toString()
  return apiGet<{ data: ClientArchiveBookDetailView }>(
    `/archive/books/${encodeURIComponent(bookVersionId)}${qs ? `?${qs}` : ''}`,
    signal,
  )
}

export async function resolveArchiveBookAuthority(
  bookId: string,
  device: DeviceOps | null,
  ref?: ClientBookRef | null,
): Promise<boolean> {
  if (ref) return isDeviceBook(ref)
  if (!device) return false
  return device.hasBook(bookId)
}

export async function readArchiveBooksPage(
  mode: ArchiveMode,
  device: DeviceOps | null,
  query: {
    search?: string
    type?: ArchiveBooksQuery['type']
    sort: ArchiveBooksQuery['sort']
    readStatus?: ArchiveBooksQuery['readStatus']
    tag?: string
    range?: ReadingRange
  },
  pageParam: number,
  pageSize: number,
  signal?: AbortSignal,
  showHidden = false,
): Promise<{ data: ArchivePage<ClientArchiveBookView> }> {
  const pageQuery = (page: number) => {
    const params = archiveRangeParams(query.range)
    if (query.search?.trim()) params.set('search', query.search.trim())
    if (query.type) params.set('type', query.type)
    if (query.readStatus) params.set('readStatus', query.readStatus)
    if (query.tag?.trim()) params.set('tag', query.tag.trim())
    params.set('sort', query.sort)
    params.set('page', String(page))
    params.set('pageSize', String(pageSize))
    return params.toString()
  }

  const remotePage = async (page: number) => {
    const result = await apiGet<{ data: ArchivePage<ArchiveBookItem> }>(withReveal(`/archive/books?${pageQuery(page)}`), signal)
    return {
      entries: result.data.entries.map(({ bookVersionId, ...book }): ClientArchiveBookView => ({ ...book, id: bookVersionId })),
      hasMore: result.data.hasMore,
    }
  }

  if (mode === 'server' || !device) {
    const { entries, hasMore } = await remotePage(pageParam)
    return { data: { entries, page: pageParam, hasMore } }
  }

  const deviceEntries = await device.getArchiveBookEntries({
    ...query.range,
    search: query.search,
    type: query.type,
    sort: query.sort,
    readStatus: query.readStatus,
    tag: query.tag,
    page: 1,
    pageSize: 50,
  }, showHidden)
  signal?.throwIfAborted()
  if (mode === 'device') {
    return { data: mergeArchivePage([], deviceEntries, { sort: query.sort, type: query.type, page: pageParam, pageSize }) }
  }
  if (deviceEntries.length === 0) {
    const { entries, hasMore } = await remotePage(pageParam)
    return { data: { entries, page: pageParam, hasMore } }
  }
  try {
    const pages = await Promise.all(Array.from({ length: pageParam }, (_, index) => remotePage(index + 1)))
    const remoteEntries = pages.flatMap((page) => page.entries)
    const merged = mergeArchivePage(remoteEntries, deviceEntries, { sort: query.sort, type: query.type, page: pageParam, pageSize })
    return { data: { ...merged, hasMore: merged.hasMore || pages[pages.length - 1]!.hasMore } }
  } catch (error) {
    if (signal?.aborted) throw error
    return { data: mergeArchivePage([], deviceEntries, { sort: query.sort, type: query.type, page: pageParam, pageSize }) }
  }
}
