import { BOOK_SORT_DEFAULT_DIR, CATALOG_BOOK_SORT_PREF_FIELDS, type BookSortPrefField } from '@bookdock/shared'

import type { LibrarySearch } from '@/routes/index'

export function pageRangeCorrection(total: number, page: number, totalPages: number, loading: boolean, placeholder: boolean): Partial<LibrarySearch> {
  if (loading || placeholder || total <= 0 || page <= totalPages) return {}
  return { page: totalPages === 1 ? undefined : totalPages }
}

function supportsCatalogSort(field: string, trash: boolean): boolean {
  return (trash && field === 'deletedAt') || CATALOG_BOOK_SORT_PREF_FIELDS.some((supported) => supported === field)
}

export function resolveLibrarySort(
  search: Pick<LibrarySearch, 'sortBy' | 'sortOrder'>,
  preference: { field?: string; dir?: 'asc' | 'desc' } | undefined,
  catalog: boolean,
  trash: boolean,
) {
  const unsupported = catalog && search.sortBy !== undefined && !supportsCatalogSort(search.sortBy, trash)
  const explicitField = unsupported ? undefined : search.sortBy
  const explicitOrder = unsupported ? undefined : search.sortOrder
  const sortBy = explicitField ?? (trash ? 'deletedAt' : preference?.field ?? 'createdAt')
  const savedOrder = trash ? 'desc' : ((!catalog || sortBy === preference?.field) ? preference?.dir : undefined)
  const sortOrder = explicitOrder ?? savedOrder ?? BOOK_SORT_DEFAULT_DIR[sortBy as BookSortPrefField] ?? 'desc'
  return { sortBy, sortOrder }
}

/** Clears URL controls that the shared catalog cannot apply. */
export function libraryUrlCorrection(params: {
  readStatus: string | null
  source?: 'local' | 'server' | null
  sortBy?: string
  trash?: boolean
}): Partial<LibrarySearch> {
  const patch: Partial<LibrarySearch> = {}
  if (params.readStatus) patch.status = undefined
  if (params.source) patch.source = undefined
  if (params.sortBy !== undefined && !supportsCatalogSort(params.sortBy, params.trash ?? false)) {
    patch.sortBy = undefined
    patch.sortOrder = undefined
  }
  return patch
}

/**
 * The URL changes needed when a filter's own row is no longer reachable.
 *
 * A shelf or tag can leave the sidebar while the URL still names it: hiding it,
 * unhiding it, or deleting it. The server then keeps filtering by an id the
 * reader can no longer see or click, so the list sits at zero with no way out
 * except editing the URL by hand. Clearing the filter is the only honest state,
 * and it is the same class of dead end as the others this file already covers.
 *
 * Callers must only pass id lists that have actually loaded: an empty list from
 * a query still in flight would clear a perfectly valid filter.
 *
 * `none` is the virtual uncategorized row and is never in the shelf list, so it
 * is exempt rather than treated as vanished.
 */
export function vanishedFilterCorrection(params: {
  shelfId: string | null
  categoryId?: string | null
  tagId: string | null
  shelfIds: string[]
  categoryIds?: string[]
  tagIds: string[]
}): Partial<LibrarySearch> {
  const patch: Partial<LibrarySearch> = {}
  if (params.shelfId && params.shelfId !== 'none' && !params.shelfIds.includes(params.shelfId)) {
    patch.shelf = undefined
  }
  if (params.categoryId && params.categoryId !== 'none' && !params.categoryIds?.includes(params.categoryId)) {
    patch.category = undefined
    patch.categoryScope = undefined
  }
  if (params.tagId && !params.tagIds.includes(params.tagId)) {
    patch.tag = undefined
  }
  return patch
}
