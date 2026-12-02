import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import LibraryPagination from './LibraryPagination'

vi.mock('@/hooks/useTranslation', () => ({
  useTranslation: () => (key: string, params?: Record<string, unknown>) => {
    if (key === 'library.pageNumber') return `Page ${params?.page}`
    return key
  },
}))

describe('LibraryPagination prefetching', () => {
  it('prefetches adjacent, numbered, and ellipsis-jump pages on hover and focus without prefetching the current page', () => {
    const onPageChange = vi.fn()
    const onPrefetchPage = vi.fn()

    render(
      <LibraryPagination
        currentPage={5}
        totalPages={10}
        totalBooks={240}
        onPageChange={onPageChange}
        onPrefetchPage={onPrefetchPage}
      />,
    )

    fireEvent.mouseEnter(screen.getByRole('button', { name: 'Page 5' }))
    expect(onPrefetchPage).not.toHaveBeenCalled()

    fireEvent.mouseEnter(screen.getByRole('button', { name: 'library.nextPage' }))
    expect(onPrefetchPage).toHaveBeenLastCalledWith(6)

    fireEvent.focus(screen.getByRole('button', { name: 'library.previousPage' }))
    expect(onPrefetchPage).toHaveBeenLastCalledWith(4)

    fireEvent.mouseEnter(screen.getByRole('button', { name: 'Page 10' }))
    expect(onPrefetchPage).toHaveBeenLastCalledWith(10)

    fireEvent.mouseEnter(screen.getByRole('button', { name: 'library.jumpForward' }))
    expect(onPrefetchPage).toHaveBeenLastCalledWith(10)

    fireEvent.focus(screen.getByRole('button', { name: 'library.jumpBackward' }))
    expect(onPrefetchPage).toHaveBeenLastCalledWith(1)
  })
})
