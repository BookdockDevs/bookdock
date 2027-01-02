// The unified bookshelf merges device-vault rows with personal-server rows in
// one client-side ordering, delegating directly to the shared book comparator
// so server-merged, local-only, and native views follow the same rules
// (including pin-first and createdAt fallback for never-read books).

import { compareBookSortItems, type BookSortItem, type BookSortKey } from '@bookdock/shared'

import type { BookRow } from '../library/book-row'

type SortableRow = Pick<BookRow, 'id' | 'title' | 'author' | 'progress' | 'pinnedAt' | 'lastReadAt' | 'createdAt' | 'updatedAt' | 'size' | 'format'>

const SORT_KEYS = new Set<BookSortKey>(['title', 'author', 'createdAt', 'updatedAt', 'lastReadAt', 'progress', 'size', 'format', 'deletedAt'])

function resolveSortKey(sortBy: string): BookSortKey {
  return SORT_KEYS.has(sortBy as BookSortKey) ? (sortBy as BookSortKey) : 'title'
}

function toBookSortItem(row: SortableRow): BookSortItem {
  return {
    id: row.id,
    title: row.title,
    author: row.author,
    createdAt: row.createdAt,
    updatedAt: row.updatedAt,
    lastReadAt: row.lastReadAt ?? null,
    progress: row.progress,
    size: row.size,
    format: row.format,
    pinnedAt: row.pinnedAt ?? null,
  }
}

export function compareUnifiedRows(a: SortableRow, b: SortableRow, sortBy: string, sortOrder: 'asc' | 'desc'): number {
  return compareBookSortItems(toBookSortItem(a), toBookSortItem(b), resolveSortKey(sortBy), sortOrder)
}

export function mergeUnifiedRows(rows: BookRow[], sortBy: string, sortOrder: 'asc' | 'desc'): BookRow[] {
  return [...rows].sort((a, b) => compareUnifiedRows(a, b, sortBy, sortOrder))
}
