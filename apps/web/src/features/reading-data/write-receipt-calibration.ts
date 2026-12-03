import type { QueryClient } from '@tanstack/react-query'

import type {
  AnnotationRes,
  BookDetailRes,
  ClientLibraryBookView,
  ReadingProgressRes,
} from '@bookdock/shared'

type AnnotationsCache = { data: AnnotationRes[] }
type BooksListCache = { data: ClientLibraryBookView[]; total?: number; totalSize?: number; page?: number; pageSize?: number }

export function calibrateProgressInCaches(
  queryClient: QueryClient,
  bookId: string,
  progress: ReadingProgressRes | null,
  fallbackBook?: BookDetailRes | ClientLibraryBookView,
): void {
  if (!progress) return
  queryClient.setQueriesData<{ data: ReadingProgressRes | null }>(
    { queryKey: ['progress', bookId] },
    () => ({ data: progress }),
  )
  const patchBook = <T extends Partial<BookDetailRes> & { id?: string }>(item: T): T => {
    if (item.id !== bookId) return item
    return {
      ...item,
      progress: progress.percent,
      lastReadAt: progress.updatedAt,
    }
  }
  queryClient.setQueriesData<{ data: BookDetailRes }>({ queryKey: ['book', bookId] }, (old) =>
    old ? { ...old, data: patchBook(old.data) } : old,
  )
  queryClient.setQueriesData<{ data: BookDetailRes }>({ queryKey: ['books', 'detail', bookId] }, (old) =>
    old ? { ...old, data: patchBook(old.data) } : old,
  )

  for (const query of queryClient.getQueryCache().findAll({ queryKey: ['books'] })) {
    const data = query.state.data as BooksListCache | undefined
    if (!data?.data || !Array.isArray(data.data)) continue
    const params = Array.isArray(query.queryKey) ? query.queryKey[1] as { page?: number; sortBy?: string; readStatus?: string } | undefined : undefined
    const isLastReadFirstPage = params?.sortBy === 'lastReadAt' && (params?.page ?? 1) === 1
    const idx = data.data.findIndex((row) => row.id === bookId)
    if (idx === -1) {
      if (isLastReadFirstPage && fallbackBook) {
        const promoted: ClientLibraryBookView = {
          ...(fallbackBook as ClientLibraryBookView),
          progress: progress.percent,
          lastReadAt: progress.updatedAt,
        }
        const limit = data.pageSize ?? Math.max(data.data.length, 1)
        const next = [promoted, ...data.data]
          .sort((a, b) => (b.lastReadAt ?? 0) - (a.lastReadAt ?? 0))
          .slice(0, limit)
        queryClient.setQueryData<BooksListCache>(query.queryKey, { ...data, data: next })
      } else if (params?.readStatus) {
        void queryClient.invalidateQueries({ queryKey: query.queryKey, exact: true })
      }
      continue
    }
    const updatedRows = data.data.map((row) => (
      row.id === bookId ? { ...row, progress: progress.percent, lastReadAt: progress.updatedAt } : row
    ))
    if (isLastReadFirstPage) {
      updatedRows.sort((a, b) => (b.lastReadAt ?? 0) - (a.lastReadAt ?? 0))
    } else if (params?.sortBy === 'lastReadAt' && (params?.page ?? 1) > 1) {
      // Moving an item out of page > 1 onto page 1 requires refetching that page boundary.
      void queryClient.invalidateQueries({ queryKey: query.queryKey, exact: true })
      continue
    }
    queryClient.setQueryData<BooksListCache>(query.queryKey, { ...data, data: updatedRows })
  }
}

export function applyAnnotationCreateReceipt(
  queryClient: QueryClient,
  bookId: string,
  annotationsKey: readonly unknown[],
  created: AnnotationRes,
): void {
  queryClient.setQueryData<AnnotationsCache>(annotationsKey, (old) => {
    if (!old) return { data: [created] }
    const filtered = old.data.filter((item) => item.id !== created.id)
    return { data: [...filtered, created] }
  })
  void queryClient.invalidateQueries({ queryKey: ['archive', 'book', bookId] })
}

export function applyAnnotationUpdateReceipt(
  queryClient: QueryClient,
  bookId: string,
  annotationsKey: readonly unknown[],
  updated: AnnotationRes,
): void {
  queryClient.setQueryData<AnnotationsCache>(annotationsKey, (old) =>
    old ? { data: old.data.map((item) => (item.id === updated.id ? updated : item)) } : old,
  )
  void queryClient.invalidateQueries({ queryKey: ['archive', 'book', bookId] })
}

export function applyAnnotationDeleteReceipt(
  queryClient: QueryClient,
  bookId: string,
  annotationsKey: readonly unknown[],
  deletedIds: readonly string[],
): void {
  const deletedSet = new Set(deletedIds)
  queryClient.setQueryData<AnnotationsCache>(annotationsKey, (old) =>
    old ? { data: old.data.filter((item) => !deletedSet.has(item.id)) } : old,
  )
  void queryClient.invalidateQueries({ queryKey: ['archive', 'book', bookId] })
}

export function applyBookDetailReceipt(queryClient: QueryClient, book: BookDetailRes): void {
  queryClient.setQueriesData<{ data: BookDetailRes }>({ queryKey: ['book', book.id] }, (old) =>
    old ? { ...old, data: book } : { data: book },
  )
  queryClient.setQueriesData<{ data: BookDetailRes }>({ queryKey: ['books', 'detail', book.id] }, (old) =>
    old ? { ...old, data: book } : { data: book },
  )
  queryClient.setQueriesData<BooksListCache>({ queryKey: ['books'] }, (old) => {
    if (!old?.data || !Array.isArray(old.data)) return old
    let changed = false
    const next = old.data.map((row) => {
      if (row.id !== book.id) return row
      changed = true
      return {
        ...row,
        title: book.title,
        author: book.author,
        coverKey: book.coverKey,
        readStatus: book.readStatus,
        hidden: book.hidden,
        shelfId: book.shelfId,
        categoryPath: book.categoryPath,
        tags: book.tags,
        updatedAt: book.updatedAt,
      }
    })
    return changed ? { ...old, data: next } : old
  })
}

export function applyBookUpdateReceipt(
  queryClient: QueryClient,
  updated: ClientLibraryBookView,
  patch: { hidden?: boolean; pinned?: boolean; readStatus?: unknown; title?: string },
): void {
  queryClient.setQueriesData<{ data: ClientLibraryBookView }>({ queryKey: ['books', 'detail', updated.id] }, (old) =>
    old ? { ...old, data: { ...old.data, ...updated } } : old,
  )
  queryClient.setQueriesData<{ data: ClientLibraryBookView }>({ queryKey: ['book', updated.id] }, (old) =>
    old ? { ...old, data: { ...old.data, ...updated } } : old,
  )
  queryClient.setQueriesData<BooksListCache>({ queryKey: ['books'] }, (old) => {
    if (!old?.data || !Array.isArray(old.data)) return old
    let changed = false
    const next = old.data.map((row) => {
      if (row.id !== updated.id) return row
      changed = true
      return { ...row, ...updated }
    })
    return changed ? { ...old, data: next } : old
  })
  // Only refetch paginated/filtered lists when ordering or visibility boundaries could shift.
  if (patch.hidden !== undefined || patch.pinned !== undefined || patch.readStatus !== undefined) {
    void queryClient.invalidateQueries({ queryKey: ['books'] })
  }
}
