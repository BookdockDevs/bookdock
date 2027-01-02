import { describe, it, expect } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import BookCover from '../features/library/components/BookCover'
import BookCardShell from '../features/library/components/BookCardShell'
import { useUiStore } from '../stores/ui.store'

const baseBook = {
  id: 'book-1',
  title: 'Test Book',
  author: '',
  format: 'txt' as const,
  coverKey: null,
  size: 1024,
  createdAt: 0,
  updatedAt: 0,
}

describe('BookCover', () => {
  it('keeps an explicitly absent EPUB cover through the shared card shell', () => {
    render(<BookCardShell row={{ ...baseBook, authors: [], format: 'epub', progress: null, coverSrc: null }} />)
    expect(screen.queryByRole('img')).not.toBeInTheDocument()
    expect(screen.getByText('Test Book', { selector: 'h3' })).toBeVisible()
  })

  it('renders fallback when coverKey is null', () => {
    render(<BookCover book={baseBook} />)
    expect(screen.queryByRole('img')).not.toBeInTheDocument()
  })

  it('renders img when coverKey is present', () => {
    render(<BookCover book={{ ...baseBook, coverKey: 'covers/book-1.jpg' }} />)
    const img = screen.getByRole('img')
    expect(img).toHaveAttribute('src', '/api/v1/books/book-1/cover?v=covers%2Fbook-1.jpg')
  })

  it('uses a 2:3 slot and bottom alignment for a full cover saved with a 3:4 ratio', () => {
    const { coverFit, coverRatio } = useUiStore.getState()
    useUiStore.setState({ coverFit: 'full', coverRatio: '3:4' })
    const { container, unmount } = render(<BookCover book={baseBook} coverSrc="blob:full-cover" />)

    try {
      expect(container.firstElementChild).toHaveClass('aspect-[2/3]')
      fireEvent.load(screen.getByRole('img'))
      expect(container.firstElementChild).toHaveClass('aspect-[2/3]')
      expect(container.firstElementChild?.firstElementChild).toHaveClass('items-end')
    } finally {
      unmount()
      useUiStore.setState({ coverFit, coverRatio })
    }
  })

  it('requests an EPUB cover when the stored cover key is missing', () => {
    render(<BookCover book={{ ...baseBook, format: 'epub' }} />)
    expect(screen.getByRole('img')).toHaveAttribute('src', '/api/v1/books/book-1/cover?v=auto')
  })

  it('shows the title under a pending EPUB cover instead of a blank card', () => {
    // The artwork is an overlay on the placeholder, so the title never waits on
    // the cover request that a coverless EPUB can only ever answer 404 to.
    render(<BookCover book={{ ...baseBook, title: 'Pending Book', format: 'epub' }} />)
    expect(screen.getByText('Pending Book')).toBeVisible()
  })

  it('hides the placeholder title when the cover has loaded', () => {
    render(<BookCover book={{ ...baseBook, title: 'Real Cover', coverKey: 'covers/book-1.jpg' }} />)
    fireEvent.load(screen.getByRole('img'))
    expect(screen.queryByText('Real Cover')).not.toBeInTheDocument()
  })

  it('renders immediately with opacity-100 when remounting a previously loaded cover', () => {
    render(<BookCover book={{ ...baseBook, title: 'Cached Cover', coverKey: 'covers/book-1.jpg' }} />)
    expect(screen.getByRole('img')).toHaveClass('opacity-100')
    // Before the browser re-decodes the cached artwork, it paints the img's alt
    // text in the corner of the box; it must never be visible.
    expect(screen.getByRole('img')).toHaveClass('text-transparent')
  })

  it('hides placeholder typography while a confirmed cover is loading and restores it on error', () => {
    render(<BookCover book={{ ...baseBook, title: 'Confirmed Cover', coverKey: 'covers/confirmed-1.jpg' }} />)
    expect(screen.queryByText('Confirmed Cover')).not.toBeInTheDocument()
    fireEvent.error(screen.getByRole('img'))
    expect(screen.getByText('Confirmed Cover')).toBeVisible()
  })

  it('bridges a large cover from an already-loaded medium cover until large finishes loading', () => {
    const book = { ...baseBook, id: 'book-bridge', title: 'Bridge Book', coverKey: 'covers/bridge-1.jpg' }
    const { unmount } = render(<BookCover book={book} />)
    fireEvent.load(screen.getByRole('img'))
    unmount()

    const { container } = render(<BookCover book={book} coverTier="large" coverFit="full" frameless />)
    const visibleImg = screen.getByRole('img')
    expect(visibleImg).toHaveAttribute('src', '/api/v1/books/book-bridge/cover?v=covers%2Fbridge-1.jpg')
    expect(visibleImg).toHaveClass('opacity-100')
    expect(screen.queryByText('Bridge Book')).not.toBeInTheDocument()

    const preloader = container.querySelector('img[aria-hidden="true"]')
    expect(preloader).toHaveAttribute('src', '/api/v1/books/book-bridge/cover?v=covers%2Fbridge-1.jpg&size=large')
    fireEvent.load(preloader!)

    expect(screen.getByRole('img')).toHaveAttribute('src', '/api/v1/books/book-bridge/cover?v=covers%2Fbridge-1.jpg&size=large')
    expect(container.querySelector('img[aria-hidden="true"]')).toBeNull()
  })

  it('renders an explicitly supplied cover source', () => {
    render(<BookCover book={baseBook} coverSrc="blob:cover-preview" />)
    expect(screen.getByRole('img')).toHaveAttribute('src', 'blob:cover-preview')
  })

  it('renders the title and format in a fallback cover', () => {
    render(<BookCover book={baseBook} />)

    expect(screen.getByText('Test Book')).toBeInTheDocument()
    expect(screen.getByText('txt')).toBeInTheDocument()
  })

  it('renders compact initial fallback for size="sm"', () => {
    render(<BookCover book={baseBook} size="sm" />)
    expect(screen.getByText('T')).toBeInTheDocument()
  })
})
