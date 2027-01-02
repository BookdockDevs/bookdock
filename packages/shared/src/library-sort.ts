import type { BookSortPrefField, LibrarySortMode, LibrarySortPreference } from './contract'

export type SortDir = 'asc' | 'desc'

/** Default direction per auto mode: names asc, counts and times newest/most first. */
export const SIDEBAR_DEFAULT_DIR: Record<Exclude<LibrarySortMode, 'manual'>, SortDir> = {
  name: 'asc',
  bookCount: 'desc',
  recentlyAdded: 'desc',
  recentlyUpdated: 'desc',
}

export const BOOK_SORT_DEFAULT_DIR: Record<BookSortPrefField, SortDir> = {
  createdAt: 'desc',
  title: 'asc',
  author: 'asc',
  size: 'desc',
  progress: 'desc',
  lastReadAt: 'desc',
}

export type BookSortKey = 'title' | 'author' | 'createdAt' | 'updatedAt' | 'lastReadAt' | 'progress' | 'size' | 'format' | 'deletedAt'

export interface BookSortItem {
  id: string
  title?: string | null
  author?: string | null
  createdAt?: number | null
  updatedAt?: number | null
  lastReadAt?: number | null
  progress?: number | null
  size?: number | null
  format?: string | null
  deletedAt?: number | null
  pinnedAt?: number | null
  pinned?: boolean
}

const catalogCollator = new Intl.Collator('zh-Hans-u-co-pinyin')
const compareID = (left: string, right: string) => left < right ? -1 : left > right ? 1 : 0

/** Never-read books fall back to their import time so newly added books surface
 * alongside recently read ones without mutating the underlying lastReadAt. */
export function effectiveLastReadAt(lastReadAt: number | null | undefined, createdAt: number | null | undefined): number | null {
  return lastReadAt ?? createdAt ?? null
}

export function resolveBookSortValue(item: BookSortItem, sortBy: BookSortKey): string | number | null {
  switch (sortBy) {
    case 'title': return item.title ?? null
    case 'author': return item.author ?? null
    case 'createdAt': return item.createdAt ?? null
    case 'updatedAt': return item.updatedAt ?? null
    case 'lastReadAt': return effectiveLastReadAt(item.lastReadAt, item.createdAt)
    case 'progress': return item.progress ?? null
    case 'size': return item.size ?? null
    case 'format': return item.format ?? null
    case 'deletedAt': return item.deletedAt ?? null
  }
}

export function compareBookSortValues(
  left: string | number | null,
  right: string | number | null,
  leftId: string,
  rightId: string,
  direction: SortDir,
): number {
  if (left === null || right === null) {
    return left === right ? compareID(leftId, rightId) : left === null ? 1 : -1
  }
  const compared = typeof left === 'number' && typeof right === 'number' ? left - right : catalogCollator.compare(String(left), String(right))
  return (direction === 'asc' ? compared : -compared) || compareID(leftId, rightId)
}

export function compareBookSortItems(left: BookSortItem, right: BookSortItem, sortBy: BookSortKey, direction: SortDir): number {
  const leftPinned = left.pinned ?? (left.pinnedAt != null && left.pinnedAt > 0)
  const rightPinned = right.pinned ?? (right.pinnedAt != null && right.pinnedAt > 0)
  if (leftPinned !== rightPinned) return leftPinned ? -1 : 1
  return compareBookSortValues(
    resolveBookSortValue(left, sortBy),
    resolveBookSortValue(right, sortBy),
    left.id,
    right.id,
    direction,
  )
}

/** Manual mode never flips: a mirrored manual view turned into a drag would
 * silently materialize the reversed order into sortOrder (data accident, not
 * a sort preference), so direction is only defined for auto modes. */
export function sidebarSortDir(pref: LibrarySortPreference | undefined): SortDir {
  if (!pref || pref.mode === 'manual') return 'asc'
  return pref.dir ?? SIDEBAR_DEFAULT_DIR[pref.mode]
}

/** Re-clicking the active mode flips the direction; another mode gets its default. */
export function nextSidebarSort(current: LibrarySortPreference | undefined, mode: LibrarySortMode): LibrarySortPreference {
  if (mode === 'manual') return { mode: 'manual' }
  if (current?.mode === mode) {
    return { mode, dir: sidebarSortDir(current) === 'asc' ? 'desc' : 'asc' }
  }
  return { mode, dir: SIDEBAR_DEFAULT_DIR[mode] }
}

export interface SidebarSortableItem {
  name: string
  bookCount: number
  createdAt: number
  updatedAt: number
  /** Pin-to-top flag; orthogonal to the mode — pinned items lead in every mode. */
  pinned: boolean
}

/** Manual mode keeps the server (sortOrder) sequence within each group; auto
 * modes re-sort client-side (stable, so equal keys stay in manual rank).
 * Pinned items always form the leading group, ordered by the same rules. */
export function sortSidebarItems<T extends SidebarSortableItem>(
  items: T[],
  pref: LibrarySortPreference | undefined,
): T[] {
  const compare = (a: T, b: T): number => {
    if (!pref || pref.mode === 'manual') return 0
    const sign = sidebarSortDir(pref) === 'asc' ? 1 : -1
    switch (pref.mode) {
      case 'name': return sign * catalogCollator.compare(a.name, b.name)
      case 'bookCount': return sign * (a.bookCount - b.bookCount)
      case 'recentlyAdded': return sign * (a.createdAt - b.createdAt)
      case 'recentlyUpdated': return sign * (a.updatedAt - b.updatedAt)
      default: return 0
    }
  }
  const sorted = pref && pref.mode !== 'manual' ? [...items].sort(compare) : items
  if (!sorted.some((item) => item.pinned)) return sorted
  return [
    ...sorted.filter((item) => item.pinned),
    ...sorted.filter((item) => !item.pinned),
  ]
}
