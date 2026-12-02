import { describe, it, expect, vi } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import BookCard from '../features/library/components/BookCard'

const mutateMock = vi.fn()
vi.mock('../features/library/hooks', () => ({
  useUpdateBook: () => ({ mutate: mutateMock }),
  useForkBook: () => ({ mutate: vi.fn(), isPending: false }),
  // Trash cards print a retention note; these fixtures have no settings.
  useTrashAutoCleanDays: () => undefined,
}))

vi.mock('@/hooks/useTranslation', () => ({
  useTranslation: () => (key: string) => key,
}))

vi.mock('@/api/client', () => ({
  apiGet: vi.fn(async () => ({ data: {} })),
}))

vi.mock('@tanstack/react-router', () => ({
  useNavigate: () => vi.fn(),
}))

const baseBook = {
  id: 'book-1',
  title: 'Test Book',
  author: '',
  format: 'txt',
  coverKey: null,
  size: 1024,
  createdAt: 0,
  updatedAt: 0,
}

describe('BookCard', () => {

  it('badges taxonomy-hidden books without the direct flag', () => {
    render(<BookCard book={{ ...baseBook, hidden: false, effectiveHidden: true }} />)
    expect(screen.getByRole('img', { name: 'library.hiddenPrivateStatus' })).toBeInTheDocument()
  })

  it('marks a collected card whose source is gone', () => {
    const { rerender } = render(
      <BookCard book={{ ...baseBook, source: { libraryId: 'lib1', libraryBookVersionId: 'lbv1', libraryName: null } }} />,
    )
    // Nothing to show while the source is healthy...
    expect(screen.queryByText('library.sourceUnavailable')).not.toBeInTheDocument()
    rerender(
      <BookCard book={{ ...baseBook, sourceUnavailable: true, source: { libraryId: 'lib1', libraryBookVersionId: 'lbv1', libraryName: null } }} />,
    )
    // ...and a plain explanation once it is not, instead of a dead card.
    expect(screen.getByText('library.sourceUnavailable')).toBeInTheDocument()
  })

  it('ctrl+click toggles selection', () => {
    const onToggleSelect = vi.fn()
    const { container } = render(<BookCard book={baseBook} onToggleSelect={onToggleSelect} />)
    fireEvent.click(container.querySelector('article')!, { ctrlKey: true })
    expect(onToggleSelect).toHaveBeenCalledWith('book-1', false)
  })

  it('plain click does not toggle selection outside selection mode', () => {
    const onToggleSelect = vi.fn()
    const { container } = render(<BookCard book={baseBook} onToggleSelect={onToggleSelect} />)
    fireEvent.click(container.querySelector('article')!)
    expect(onToggleSelect).not.toHaveBeenCalled()
  })

  it('unpin button unpins the book without toggling selection', () => {
    const onToggleSelect = vi.fn()
    const queryClient = new QueryClient()
    render(
      <QueryClientProvider client={queryClient}>
        <BookCard book={{ ...baseBook, pinnedAt: 1 }} onToggleSelect={onToggleSelect} />
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByLabelText('library.unpin'))
    expect(mutateMock).toHaveBeenCalledWith({ bookId: 'book-1', pinned: false })
    expect(onToggleSelect).not.toHaveBeenCalled()
  })
})
