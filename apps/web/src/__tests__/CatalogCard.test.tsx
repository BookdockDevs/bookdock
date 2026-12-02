import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent, within, waitFor } from '@testing-library/react'
import type { ReactElement } from 'react'

import i18n from '../i18n/i18n'
import CatalogCard from '../features/library/components/CatalogCard'
import type { CatalogBook } from '@bookdock/shared'

const HOOKS = vi.hoisted(() => ({
  useUpdateCatalogVersion: vi.fn(),
  useUpdateCatalogBook: vi.fn(),
  useMoveCatalogVersion: vi.fn(),
  useDeleteCatalogVersion: vi.fn(),
  useCollectBook: vi.fn(),
  useLibraries: vi.fn(),
}))

vi.mock('../features/library/hooks', () => HOOKS)
vi.mock('@/lib/notifications', () => ({ notify: { success: vi.fn(), info: vi.fn(), error: vi.fn() } }))

const navigateMock = vi.fn()
vi.mock('@tanstack/react-router', () => ({ useNavigate: () => navigateMock }))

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
    id: 'lb1', libraryId: 'lib_city', categoryId: null, title: 'City Book', author: 'Someone',
    description: '', coverKey: null, pinnedAt: null, tags: [], versions: [version()], createdAt: 1, updatedAt: 1, hiddenReason: null, ...overrides,
  }
}

function renderRow(element: ReactElement) {
  return render(<ul>{element}</ul>)
}

function renderCard(book: CatalogBook, { canManage = false, canCollect = true } = {}) {
  const updateVersion = vi.fn()
  const updateBook = vi.fn()
  const moveVersion = vi.fn()
  const deleteVersion = vi.fn()
  const collect = vi.fn()
  const onShowDetails = vi.fn()
  HOOKS.useUpdateCatalogVersion.mockReturnValue({ mutate: updateVersion })
  HOOKS.useUpdateCatalogBook.mockReturnValue({ mutate: updateBook })
  HOOKS.useMoveCatalogVersion.mockReturnValue({ mutate: moveVersion })
  HOOKS.useDeleteCatalogVersion.mockReturnValue({ mutate: deleteVersion, mutateAsync: deleteVersion })
  HOOKS.useCollectBook.mockReturnValue({ mutate: collect, isPending: false })
  HOOKS.useLibraries.mockReturnValue({ data: undefined })
  const { container } = renderRow(
    <CatalogCard
      book={book}
      canManage={canManage}
      canCollect={canCollect}
      onShowDetails={onShowDetails}
    />,
  )
  return { container, updateVersion, updateBook, moveVersion, deleteVersion, collect, onShowDetails }
}

/** Opens the row's overflow menu, the way a reader does. */
function openMenu(container: HTMLElement) {
  fireEvent.contextMenu(container.querySelector('article')!)
}

describe('CatalogCard', () => {
  beforeEach(async () => {
    vi.clearAllMocks()
    await i18n.changeLanguage('zh-CN')
  })

  it('shows independent work and hidden-version indicators on a multi-version card', () => {
    renderCard(work({
      hidden: true,
      versions: [version(), version({ id: 'lbv2', bookVersionId: 'v2', status: 'unlisted' })],
    }))
    expect(screen.getByRole('img', { name: '作品已隐藏' })).toBeInTheDocument()
    expect(screen.getByRole('img', { name: '含隐藏版本' })).toBeInTheDocument()
  })

  it('shows the title placeholder at once for a coverless txt, with no doomed fetch', () => {
    const { container } = renderRow(
      <CatalogCard
        book={work({ coverKey: null, versions: [version({ format: 'txt' })] })}
        canManage={false}
        canCollect
        onShowDetails={vi.fn()}
      />,
    )
    // No artwork can exist, so no request is issued: the placeholder title is
    // already on screen instead of arriving with the cover 404.
    expect(container.querySelector('img')).toBeNull()
    expect(screen.getAllByText('City Book')).toHaveLength(2)
  })

  it('offers details and download to a reader, nothing managerial', () => {
    const { container } = renderCard(work())
    openMenu(container)
    expect(screen.getByText('详情')).toBeInTheDocument()
    expect(screen.getByText('下载')).toBeInTheDocument()
    expect(screen.queryByText('置顶')).toBeNull()
    expect(screen.queryByText('删除')).toBeNull()
  })

  it('offers collect to a reader in the menu when canCollect is true', () => {
    const { container, collect } = renderCard(work(), { canCollect: true })
    openMenu(container)
    expect(screen.getByText('加入书库')).toBeInTheDocument()
    fireEvent.click(screen.getByText('加入书库'))
    expect(collect).toHaveBeenCalledWith(
      { libraryId: 'lib_city', versionLinkId: 'lbv1' },
      expect.any(Object),
    )
  })

  it('shows collect as disabled when the first version is already in the private library', () => {
    const { container } = renderCard(work({ versions: [version({ collected: true })] }))
    openMenu(container)
    expect(screen.queryByText('加入书库')).not.toBeInTheDocument()
    const collectedItem = screen.getByText('已在书库中')
    expect(collectedItem).toBeInTheDocument()
    expect(collectedItem.closest('button')).toBeDisabled()
  })

  it('withholds download for an unlisted version the server would refuse', () => {
    const { container } = renderCard(work({ versions: [version({ status: 'unlisted' })] }))
    openMenu(container)
    expect(screen.getByText('详情')).toBeInTheDocument()
    expect(screen.queryByText('下载')).toBeNull()
  })

  it('pins and deletes through the manager-only items', () => {
    const { container, updateBook, deleteVersion } = renderCard(work(), { canManage: true })
    openMenu(container)
    fireEvent.click(screen.getByText('置顶'))
    expect(updateBook).toHaveBeenCalledWith(expect.objectContaining({
      libraryId: 'lib_city', libraryBookId: 'lb1', patch: { pinned: true },
    }), expect.objectContaining({ onError: expect.any(Function) }))
    // Deleting the last version removes the whole work: confirmed first.
    openMenu(container)
    fireEvent.click(screen.getByText('删除'))
    expect(deleteVersion).not.toHaveBeenCalled()
    const dialog = screen.getByRole('alertdialog')
    expect(within(dialog).getByText(/将整体移入回收站/)).toBeInTheDocument()
    fireEvent.click(within(dialog).getByRole('button', { name: '删除' }))
    expect(deleteVersion).toHaveBeenCalledWith({ libraryId: 'lib_city', libraryBookId: 'lb1', versionLinkId: 'lbv1' })
  })

  it('preselects every version when deleting a multi-version work from the menu', async () => {
    const { container, deleteVersion } = renderCard(
      work({ versions: [version(), version({ id: 'lbv2', bookVersionId: 'v2' })] }),
      { canManage: true },
    )
    openMenu(container)
    fireEvent.click(screen.getByText('删除'))
    const dialog = screen.getByRole('alertdialog')
    const boxes = within(dialog).getAllByRole('checkbox') as HTMLInputElement[]
    expect(boxes).toHaveLength(2)
    expect(boxes.every((box) => box.checked)).toBe(true)
    fireEvent.click(boxes[0]!)
    fireEvent.click(within(dialog).getByRole('button', { name: '删除' }))
    await waitFor(() => expect(deleteVersion).toHaveBeenCalledTimes(1))
    expect(deleteVersion).toHaveBeenCalledWith(
      { libraryId: 'lib_city', libraryBookId: 'lb1', versionLinkId: 'lbv2' },
    )
  })

  it('renders read-only pin indicator on the card for members without unpin affordance', () => {
    renderCard(work({ pinnedAt: 99 }), { canManage: false })
    expect(screen.getByLabelText('置顶')).toBeInTheDocument()
    expect(screen.queryByLabelText('取消置顶')).toBeNull()
  })
})
