import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen } from '@testing-library/react'
import type { ReactNode } from 'react'

import type { BookListItem } from '@bookdock/shared'

import i18n from '../i18n/i18n'
import { useUiStore } from '@/stores/ui.store'
import ListItemWrapper from '../features/library/components/ListItemWrapper'

vi.mock('@tanstack/react-router', () => ({
  Link: ({ children }: { children: ReactNode }) => <a>{children}</a>,
  useNavigate: () => vi.fn(),
  useSearch: () => ({}),
}))

vi.mock('@/routes/index', () => ({ indexRoute: { id: '/' } }))

const book: BookListItem = {
  id: 'book-1',
  title: 'Test Book',
  author: 'Author',
  format: 'epub',
  coverKey: null,
  size: 1024,
  readStatus: 'reading',
  progress: 59,
  createdAt: new Date(2026, 0, 2).getTime(),
  updatedAt: new Date(2026, 0, 3).getTime(),
  lastReadAt: Date.now() - 2 * 3600_000,
  categoryName: 'Favorites',
  tags: ['小说', '科幻'],
}

function renderRow() {
  return render(
    <ListItemWrapper
      book={book}
      selection={new Set()}
      selectionActive={false}
      onToggleSelect={vi.fn()}
      onDelete={vi.fn()}
      onShowDetails={vi.fn()}
    />,
  )
}

beforeEach(async () => {
  localStorage.clear()
  useUiStore.setState({ listInfoItems: ['progress'] })
  await i18n.changeLanguage('zh-CN')
})

describe('Library list row', () => {

  it('marks a revealed hidden private version', () => {
    render(
      <ListItemWrapper
        book={{ ...book, hidden: true }}
        selection={new Set()}
        selectionActive={false}
        onToggleSelect={vi.fn()}
        onShowDetails={vi.fn()}
      />,
    )
    expect(screen.getByRole('img', { name: '书籍已隐藏' })).toBeInTheDocument()
  })

  it('renders enabled optional items, including category under the saved shelf preference key', () => {
    useUiStore.setState({ listInfoItems: ['size', 'shelf', 'tags', 'createdAt'] })
    renderRow()

    expect(screen.getByText('1 KB')).toBeInTheDocument()
    expect(screen.getByText('Favorites')).toBeInTheDocument()
    expect(screen.getByText('小说、科幻')).toBeInTheDocument()
    expect(screen.getByText('2026-01-02')).toBeInTheDocument()
    expect(screen.queryByText('59%')).toBeNull()
  })
})
