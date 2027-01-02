import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen } from '@testing-library/react'
import type { ReactNode } from 'react'

import type { BookListItem } from '@bookdock/shared'

import i18n from '../i18n/i18n'
import RecentlyRead from '../features/library/components/RecentlyRead'
import { useBooks, useUnifiedBooks } from '../features/library/hooks'

vi.mock('@tanstack/react-router', () => ({
  Link: ({ children }: { children: ReactNode }) => <a>{children}</a>,
}))

vi.mock('../features/library/hooks', () => ({
  useBooks: vi.fn(),
  // Without a catalog context the component consumes the unified query.
  useUnifiedBooks: vi.fn(),
}))

// jsdom lacks ResizeObserver (used by the scroll-state effect)
class ResizeObserverStub {
  observe() {}
  unobserve() {}
  disconnect() {}
}
vi.stubGlobal('ResizeObserver', ResizeObserverStub)

function makeBook(overrides: Partial<BookListItem>): BookListItem {
  return {
    id: 'book-1',
    title: 'Book One',
    author: 'Author',
    format: 'epub',
    coverKey: null,
    size: 1024,
    readStatus: 'reading',
    progress: 22,
    createdAt: 0,
    updatedAt: 0,
    lastReadAt: Date.now() - 2 * 3600_000,
    ...overrides,
  } as BookListItem
}

const books = [
  makeBook({ id: 'book-1', title: 'Book One', progress: 22 }),
  makeBook({ id: 'book-2', title: 'Book Two', progress: 0, lastReadAt: Date.now() - 3 * 24 * 3600_000 }),
]

beforeEach(async () => {
  localStorage.clear()
  vi.mocked(useUnifiedBooks).mockReturnValue({ data: { data: books, total: 2, page: 1, pageSize: 30 }, isLoading: false } as ReturnType<typeof useBooks>)
  await i18n.changeLanguage('zh-CN')
})

afterEach(() => {
  delete (HTMLElement.prototype as { scrollWidth?: number }).scrollWidth
  delete (HTMLElement.prototype as { clientWidth?: number }).clientWidth
})

describe('RecentlyRead covers style', () => {
  it('requests recorded reading activity and keeps opened books at zero progress', () => {
    render(<RecentlyRead style="cards" />)
    expect(useUnifiedBooks).toHaveBeenCalledWith(expect.objectContaining({
      sortBy: 'lastReadAt',
      sortOrder: 'desc',
      readStatus: 'reading',
      hasLastReadAt: true,
    }))
    expect(screen.getByRole('heading', { name: 'Book Two' })).toBeInTheDocument()
  })

  it('shows a retry state after an initial failure', () => {
    const refetch = vi.fn()
    vi.mocked(useUnifiedBooks).mockReturnValue({ data: undefined, isLoading: false, isError: true, isFetching: false, refetch } as ReturnType<typeof useBooks>)
    render(<RecentlyRead style="cards" />)

    screen.getByRole('button', { name: '重试' }).click()
    expect(refetch).toHaveBeenCalledOnce()
    expect(screen.getByRole('alert')).toBeInTheDocument()
  })
})
