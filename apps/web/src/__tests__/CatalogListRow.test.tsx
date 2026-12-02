import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { DndContext } from '@dnd-kit/core'
import type { MouseEvent, ReactNode } from 'react'

import i18n from '../i18n/i18n'
import CatalogListRow from '../features/library/components/CatalogListRow'
import type { CatalogBook } from '@bookdock/shared'

const HOOKS = vi.hoisted(() => ({
  useUpdateCatalogVersion: vi.fn(),
  useUpdateCatalogBook: vi.fn(),
  useDeleteCatalogVersion: vi.fn(),
  useLibraryCategories: vi.fn(),
  useCollectBook: vi.fn(),
}))

vi.mock('../features/library/hooks', () => HOOKS)
const navigateMock = vi.fn()
vi.mock('@tanstack/react-router', () => ({
  useNavigate: () => navigateMock,
  Link: ({ to, params, children, onClick, className }: {
    to: string
    params?: { id?: string }
    children?: ReactNode
    onClick?: (e: MouseEvent) => void
    className?: string
  }) => (
    <a href={to === '/books/$id' && params?.id ? `/books/${params.id}` : to} onClick={onClick} className={className}>
      {children}
    </a>
  ),
}))

function version(overrides: Partial<CatalogBook['versions'][number]> = {}): CatalogBook['versions'][number] {
  return {
    id: 'lbv1', libraryBookId: 'lb1', bookVersionId: 'v1', kind: 'personal', status: 'published',
    name: '', title: null, author: null, description: null, coverKey: null,
    effective: { title: 'City Book', author: 'Someone', description: '', coverKey: null, bookmeta: {}, fileName: null },
    format: 'epub', size: 10, chapterCount: 3, wordCount: 100, guestReadable: false, pinnedAt: null, createdAt: 1, updatedAt: 1,
    ...overrides,
  }
}

function work(overrides: Partial<CatalogBook> = {}): CatalogBook {
  return {
    id: 'lb1', libraryId: 'lib_city', categoryPath: null, title: 'City Book', author: 'Someone',
    authors: ['Someone'], meta: {}, hidden: false, effectiveHidden: false, hiddenReason: null,
    deletedAt: null, defaultVersionLinkId: null,
    description: '', coverKey: null, pinnedAt: null, tags: [], versions: [version()], createdAt: 1, updatedAt: 1, ...overrides,
  }
}

function renderRow(target: CatalogBook, opts: { selectionActive?: boolean; selected?: boolean; selection?: Set<string>; canManage?: boolean; canCollect?: boolean } = {}) {
  const onToggleSelect = vi.fn()
  const onShowDetails = vi.fn()
  const updateVersion = vi.fn()
  const updateBook = vi.fn()
  const deleteVersion = vi.fn()
  const collect = vi.fn()
  HOOKS.useUpdateCatalogVersion.mockReturnValue({ mutate: updateVersion })
  HOOKS.useUpdateCatalogBook.mockReturnValue({ mutate: updateBook })
  HOOKS.useDeleteCatalogVersion.mockReturnValue({ mutate: deleteVersion })
  HOOKS.useLibraryCategories.mockReturnValue({ data: { data: [{ id: 'cat-1', name: '小说分类' }] }, isLoading: false })
  HOOKS.useCollectBook.mockReturnValue({ mutate: collect, isPending: false })
  render(
    <DndContext>
      <CatalogListRow
        work={target}
        canManage={opts.canManage ?? false}
        canCollect={opts.canCollect ?? true}
        selected={opts.selected ?? false}
        selectionActive={opts.selectionActive ?? false}
        selection={opts.selection ?? new Set()}
        dragJustEndedRef={{ current: false }}
        onToggleSelect={onToggleSelect}
        onShowDetails={onShowDetails}
      />
    </DndContext>,
  )
  return { onToggleSelect, onShowDetails, updateVersion, updateBook, deleteVersion, collect }
}

/**
 * A shared library's list view draws rows, not cards: the same work data and
 * the same selection/drag rules as the grid card, only the row chrome of a
 * private list row.
 */
describe('CatalogListRow', () => {
  beforeEach(async () => {
    vi.clearAllMocks()
    await i18n.changeLanguage('zh-CN')
  })

  it('reads the first version on click, like a private row reads its book', () => {
    const { onShowDetails, onToggleSelect } = renderRow(work())
    expect(screen.getByText('City Book')).toBeInTheDocument()
    expect(screen.getByText('Someone')).toBeInTheDocument()
    expect(screen.queryByText('1 个版本')).toBeNull()
    expect(screen.getByText('City Book').closest('a')).toHaveAttribute('href', '/books/v1')
    fireEvent.click(screen.getByText('City Book'))
    expect(onShowDetails).not.toHaveBeenCalled()
    expect(onToggleSelect).not.toHaveBeenCalled()
  })

  it('distinguishes a hidden work from a work containing hidden versions', () => {
    renderRow(work({
      hidden: true,
      versions: [version(), version({ id: 'lbv2', bookVersionId: 'v2', status: 'unlisted' })],
    }))
    expect(screen.getByRole('img', { name: '作品已隐藏' })).toBeInTheDocument()
    expect(screen.getByRole('img', { name: '含隐藏版本' })).toBeInTheDocument()
  })

  it('toggles selection instead of navigating in selection mode', () => {
    const { onShowDetails, onToggleSelect } = renderRow(work(), { selectionActive: true })
    fireEvent.click(screen.getByText('City Book'))
    expect(onToggleSelect).toHaveBeenCalledWith('lb1', false)
    expect(onShowDetails).not.toHaveBeenCalled()
  })
})
