import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import type { ReactElement, ReactNode } from 'react'
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render as testingRender, screen, fireEvent, within, waitFor } from '@testing-library/react'

import type { LibrarySearch } from '@/routes/index'

import i18n from '../i18n/i18n'
import LibrarySidebar from '../features/library/components/LibrarySidebar'
import * as libraryHooks from '../features/library/hooks'
import { VaultAvailabilityContext } from '@/features/reading-data/vault-availability'
import { useAuthStore } from '@/stores/auth.store'

const queryClients = new Set<QueryClient>()
function render(ui: ReactElement) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  queryClients.add(client)
  return testingRender(ui, { wrapper: ({ children }: { children: ReactNode }) => <QueryClientProvider client={client}>{children}</QueryClientProvider> })
}
afterEach(() => { for (const client of queryClients) client.clear(); queryClients.clear() })

const navSearch = vi.fn()

beforeEach(async () => {
  vi.clearAllMocks()
  await i18n.changeLanguage('zh-CN')
})

vi.mock('../features/library/hooks', () => ({
  useShelves: vi.fn(),
  useBooks: vi.fn(),
  useSidebarBookCount: vi.fn(),
  // No device vault in these fixtures unless a test supplies counts.
  useDeviceMembershipCounts: vi.fn(),
  useTags: vi.fn(),
  useTrashEnabled: vi.fn(),
  useLibraryPrefs: vi.fn(),
  useLibraryPrefsState: vi.fn(),
  useHiddenLibraries: vi.fn(),
  useUpdateLibraryPrefs: vi.fn(),
  useCreateShelf: vi.fn(),
  useRenameShelf: vi.fn(),
  useDeleteShelf: vi.fn(),
  useToggleShelfPin: vi.fn(),
  useToggleShelfHidden: vi.fn(),
  useReorderShelves: vi.fn(),
  useCreateTag: vi.fn(),
  useRenameTag: vi.fn(),
  useDeleteTag: vi.fn(),
  useToggleTagPin: vi.fn(),
  useToggleTagHidden: vi.fn(),
  useLibraryCategories: vi.fn(),
  useLibraryTags: vi.fn(),
  useLibraryCatalog: vi.fn(),
  useLibraryRelation: vi.fn(),
  useCreateLibraryCategory: vi.fn(),
  useUpdateLibraryCategory: vi.fn(),
  useDeleteLibraryCategory: vi.fn(),
  useClearLibraryCategory: vi.fn(),
  useCreateLibraryTag: vi.fn(),
  useUpdateLibraryTag: vi.fn(),
  useDeleteLibraryTag: vi.fn(),
  useClearLibraryTag: vi.fn(),
  useUpdateLibrary: vi.fn(),
}))

vi.mock('@/features/auth/AccountMenu', () => ({
  default: () => null,
}))

vi.mock('@/features/notifications/components/NotificationBell', () => ({
  default: () => null,
}))


interface ShelfItemData { id: string; name: string; bookCount: number; pinned?: boolean; hidden?: boolean }
interface TagItemData { id: string; name: string; bookCount: number; pinned?: boolean; hidden?: boolean }

function mockHooks({ shelves = [], tags = [], uncategorizedTotal = 1, trashEnabled = true }: { shelves?: ShelfItemData[]; tags?: TagItemData[]; uncategorizedTotal?: number; trashEnabled?: boolean } = {}) {
  ;(libraryHooks.useDeviceMembershipCounts as ReturnType<typeof vi.fn>).mockReturnValue(undefined)
  ;(libraryHooks.useShelves as ReturnType<typeof vi.fn>).mockReturnValue({
    data: { data: shelves },
    isLoading: false,
  })
  ;(libraryHooks.useTrashEnabled as ReturnType<typeof vi.fn>).mockReturnValue(trashEnabled)
  ;(libraryHooks.useBooks as ReturnType<typeof vi.fn>).mockReturnValue({
    data: { data: [], total: uncategorizedTotal },
  })
  vi.mocked(libraryHooks.useSidebarBookCount).mockReturnValue({ data: uncategorizedTotal } as ReturnType<typeof libraryHooks.useSidebarBookCount>)
  ;(libraryHooks.useTags as ReturnType<typeof vi.fn>).mockReturnValue({
    data: { data: tags },
    isLoading: false,
  })
  ;(libraryHooks.useCreateShelf as ReturnType<typeof vi.fn>).mockReturnValue({ mutate: vi.fn(), isPending: false })
  ;(libraryHooks.useRenameShelf as ReturnType<typeof vi.fn>).mockReturnValue({ mutate: vi.fn(), isPending: false })
  ;(libraryHooks.useDeleteShelf as ReturnType<typeof vi.fn>).mockReturnValue({ mutateAsync: vi.fn(), isPending: false })
  ;(libraryHooks.useToggleShelfPin as ReturnType<typeof vi.fn>).mockReturnValue({ mutate: vi.fn(), isPending: false })
  ;(libraryHooks.useToggleShelfHidden as ReturnType<typeof vi.fn>).mockReturnValue({ mutate: vi.fn(), isPending: false })
  ;(libraryHooks.useReorderShelves as ReturnType<typeof vi.fn>).mockReturnValue({ mutate: vi.fn(), isPending: false })
  ;(libraryHooks.useCreateTag as ReturnType<typeof vi.fn>).mockReturnValue({ mutate: vi.fn(), isPending: false })
  ;(libraryHooks.useRenameTag as ReturnType<typeof vi.fn>).mockReturnValue({ mutate: vi.fn(), isPending: false })
  ;(libraryHooks.useDeleteTag as ReturnType<typeof vi.fn>).mockReturnValue({ mutateAsync: vi.fn(), isPending: false })
  ;(libraryHooks.useToggleTagPin as ReturnType<typeof vi.fn>).mockReturnValue({ mutate: vi.fn(), isPending: false })
  ;(libraryHooks.useToggleTagHidden as ReturnType<typeof vi.fn>).mockReturnValue({ mutate: vi.fn(), isPending: false })
  ;(libraryHooks.useUpdateLibraryCategory as ReturnType<typeof vi.fn>).mockReturnValue({ mutate: vi.fn(), isPending: false })
  ;(libraryHooks.useDeleteLibraryCategory as ReturnType<typeof vi.fn>).mockReturnValue({ mutateAsync: vi.fn(), isPending: false })
  ;(libraryHooks.useUpdateLibraryTag as ReturnType<typeof vi.fn>).mockReturnValue({ mutate: vi.fn(), isPending: false })
  ;(libraryHooks.useDeleteLibraryTag as ReturnType<typeof vi.fn>).mockReturnValue({ mutateAsync: vi.fn(), isPending: false })
  ;(libraryHooks.useUpdateLibrary as ReturnType<typeof vi.fn>).mockReturnValue({ mutate: vi.fn(), isPending: false })
  // Nothing hidden by default; the hide/show tests override this.
  ;(libraryHooks.useHiddenLibraries as ReturnType<typeof vi.fn>).mockReturnValue({
    hiddenIds: [],
    isReady: true,
    isHidden: () => false,
    setHidden: vi.fn(),
  })
  ;(libraryHooks.useLibraryPrefs as ReturnType<typeof vi.fn>).mockReturnValue(undefined)
  // Mirrors useLibraryPrefs so per-test overrides (e.g. manual library order)
  // flow through to the component's useLibraryPrefsState() call.
  ;(libraryHooks.useLibraryPrefsState as ReturnType<typeof vi.fn>).mockImplementation(() => ({
    prefs: (libraryHooks.useLibraryPrefs as ReturnType<typeof vi.fn>)(),
    isReady: true,
    isLoading: false,
    isError: false,
    isFetching: false,
    refetch: vi.fn(),
  }))
  // Inert library context: these tests are about the private library, and the
  // sidebar still calls the shared-library hooks on every render.
  mockLibraryHooks()
}

/**
 * The sidebar shows one taxonomy, read from whichever library is in context:
 * a private one lists shelves and tags, a shared one lists its categories and
 * tags. Only the endpoint changes, so these tests cover both through the same
 * row assertions.
 */
function mockLibraryHooks({
  categories = [],
  tags = [],
  relation = 'owner',
  uncategorizedTotal = 0,
  trashTotal = 0,
}: {
  categories?: ShelfItemData[]
  tags?: TagItemData[]
  relation?: string
  uncategorizedTotal?: number
  trashTotal?: number
} = {}) {
  ;(libraryHooks.useLibraryCategories as ReturnType<typeof vi.fn>).mockReturnValue({
    data: { data: categories },
    isLoading: false,
  })
  ;(libraryHooks.useLibraryTags as ReturnType<typeof vi.fn>).mockReturnValue({
    data: { data: tags },
    isLoading: false,
  })
  ;(libraryHooks.useLibraryRelation as ReturnType<typeof vi.fn>).mockReturnValue({
    data: { data: { relation } },
  })
  ;(libraryHooks.useLibraryCatalog as ReturnType<typeof vi.fn>).mockImplementation(
    (_libraryId: unknown, params?: { trash?: boolean }) => ({
      data: { data: { items: [], total: params?.trash ? trashTotal : uncategorizedTotal } },
      isLoading: false,
    }),
  )
  // The name dialogs mount with the sidebar (closed), so their mutations are
  // called on every render even in a private-library test.
  ;(libraryHooks.useCreateLibraryCategory as ReturnType<typeof vi.fn>).mockReturnValue({ mutate: vi.fn(), isPending: false })
  ;(libraryHooks.useCreateLibraryTag as ReturnType<typeof vi.fn>).mockReturnValue({ mutate: vi.fn(), isPending: false })
}

function openLibrarySwitcher() {
  fireEvent.click(screen.getByRole('button', { name: '切换书库' }))
}

function showTagsPanel() {
  fireEvent.click(screen.getByText('标签'))
}

describe('LibrarySidebar', () => {

  it('labels empty shared tags correctly without exposing management to readers', () => {
    mockHooks()
    mockLibraryHooks({ relation: 'member' })
    render(<LibrarySidebar sessionKey="shared-empty-tags" activeLibraryId="shared-1" navSearch={navSearch} shelfId={null} categoryId={null} tagId={null} trash={false} readOnly />)

    fireEvent.click(screen.getByRole('button', { name: '标签', exact: true }))
    expect(screen.getByText('暂无标签')).toBeInTheDocument()
    expect(screen.queryByText('暂无分类')).toBeNull()
    expect(screen.queryByRole('button', { name: '新建标签' })).toBeNull()
  })

  it('does not present a failed private category request as an empty collection', () => {
    mockHooks()
    const refetch = vi.fn()
    vi.mocked(libraryHooks.useLibraryCategories).mockReturnValue({ isLoading: false, isError: true, refetch } as unknown as ReturnType<typeof libraryHooks.useLibraryCategories>)
    render(<LibrarySidebar sessionKey="private-category-error" privateLibraryId="private-1" navSearch={navSearch} shelfId={null} categoryId={null} tagId={null} trash={false} />)

    fireEvent.click(screen.getByRole('button', { name: '分类', exact: true }))
    expect(screen.queryByText('暂无分类')).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: '重新加载目录' }))
    expect(refetch).toHaveBeenCalledOnce()
  })

  it('shows the cached private display name without opening stale switcher rows', () => {
    mockHooks()
    render(<LibrarySidebar navSearch={navSearch} shelfId={null} tagId={null} trash={false} libraries={[]} activeLibraryName="Personal shelf" librariesResolved={false} />)

    expect(screen.getByText('Personal shelf')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '切换书库' })).toBeDisabled()
  })

  it('shows populated shelf and tag groups for read-only guests', () => {
    mockHooks({ shelves: [{ id: 'shelf-1', name: '公开分类', bookCount: 1 }], tags: [{ id: 'tag-1', name: '公开标签', bookCount: 1 }] })

    render(<LibrarySidebar sessionKey="guest-populated" navSearch={navSearch} shelfId={null} tagId={null} trash={false} readOnly />)

    expect(screen.getByText('书架')).toBeInTheDocument()
    expect(screen.getByText('公开分类')).toBeInTheDocument()
    showTagsPanel()
    expect(screen.getByText('公开标签')).toBeInTheDocument()
  })

  it('switches among private shelves, categories, and tags while resetting the page and retaining independent search filters', () => {
    mockHooks({ shelves: [{ id: 'shelf-1', name: 'Favorites', bookCount: 2 }], tags: [{ id: 'tag-1', name: 'Topic', bookCount: 1 }] })
    mockLibraryHooks({ categories: [{ id: 'category-1', name: 'Fiction', bookCount: 3 }] })
    let search: Record<string, unknown> = {
      page: 4, shelf: 'old-shelf', category: undefined, tag: undefined,
      q: 'author search', author: 'An Author', format: 'epub', status: 'finished',
    }
    const navSearch = vi.fn((patch: Partial<LibrarySearch>) => {
      const filterKeys = ['expression', 'shelf', 'category', 'tag', 'q', 'format', 'status', 'trash', 'author', 'series', 'categoryScope'] as const
      const changed = filterKeys.some((key) => key in patch && patch[key] !== search[key])
      search = { ...search, ...(changed ? { page: undefined } : {}), ...patch }
    })
    render(<LibrarySidebar sessionKey="private-three-taxonomies" navSearch={navSearch} shelfId="old-shelf" categoryId={null} tagId={null} trash={false} privateLibraryId="private-lib" />)

    fireEvent.click(screen.getByText('分类'))
    fireEvent.click(screen.getByText('Fiction'))
    expect(search).toMatchObject({ page: undefined, category: 'category-1', shelf: undefined, q: 'author search', author: 'An Author', format: 'epub', status: 'finished' })

    fireEvent.click(screen.getByText('标签'))
    fireEvent.click(screen.getByText('Topic'))
    expect(search).toMatchObject({ page: undefined, category: undefined, shelf: undefined, tag: 'tag-1', q: 'author search', author: 'An Author', format: 'epub', status: 'finished' })

    fireEvent.click(screen.getByText('书架'))
    fireEvent.click(screen.getByText('Favorites'))
    expect(search).toMatchObject({ page: undefined, category: undefined, shelf: 'shelf-1', tag: undefined, q: 'author search', author: 'An Author', format: 'epub', status: 'finished' })
  })

  it('closes the mobile drawer after selecting a shelf', () => {
    const onMobileClose = vi.fn()
    mockHooks({ shelves: [{ id: 'shelf-1', name: 'Favorites', bookCount: 2 }] })

    render(
      <LibrarySidebar
        navSearch={navSearch}
        shelfId={null}
        tagId={null}
        trash={false}
        mobileOpen
        onMobileClose={onMobileClose}
      />,
    )
    fireEvent.click(screen.getByText('Favorites'))
    expect(onMobileClose).toHaveBeenCalled()
  })

  it('renders the uncategorized entry and filters with the none sentinel', () => {
    mockHooks({ shelves: [{ id: 'shelf-1', name: 'Favorites', bookCount: 2 }] })

    render(<LibrarySidebar navSearch={navSearch} shelfId={null} tagId={null} trash={false} />)
    fireEvent.click(screen.getByText('未入架'))
    expect(navSearch).toHaveBeenCalledWith({ shelf: 'none', tag: undefined, status: undefined, trash: undefined })
    expect(screen.queryByText('暂无书架')).toBeNull()
  })

  it.each(['shelves', 'private categories', 'shared categories'])('hides a selected %s entry when its count reaches zero without navigating', (context) => {
    mockHooks()
    const shared = context === 'shared categories'
    const categories = context !== 'shelves'
    if (shared) mockLibraryHooks({ uncategorizedTotal: 1 })
    const props = {
      sessionKey: `empty-selected-${context}`, navSearch, shelfId: categories ? null : 'none',
      categoryId: categories ? 'none' : null, tagId: null, trash: false,
      activeLibraryId: shared ? 'lib-1' : undefined, privateLibraryId: 'private-1',
    }
    const { rerender } = render(<LibrarySidebar {...props} />)
    if (categories && !shared) fireEvent.click(screen.getByRole('button', { name: '分类', exact: true }))
    const label = categories ? '未分类' : '未入架'
    expect(screen.getByText(label)).toBeInTheDocument()

    mockHooks({ uncategorizedTotal: 0 })
    // Mocked hooks do not emit query updates, so change a prop to refresh the memoized sidebar.
    rerender(<LibrarySidebar {...props} navSearch={(patch) => navSearch(patch)} />)

    expect(screen.queryByText(label)).toBeNull()
    expect(screen.getByText(categories ? '暂无分类' : '暂无书架')).toBeInTheDocument()
    expect(navSearch).not.toHaveBeenCalled()
  })

  it('hides the trash entry when the trash feature is disabled', () => {
    mockHooks({ trashEnabled: false })

    render(<LibrarySidebar navSearch={navSearch} shelfId={null} tagId={null} trash={false} />)
    expect(screen.queryByText('回收站')).toBeNull()
  })

  it('confirms before clearing a tag and calls the clear mutation', () => {
    const mutateAsync = vi.fn().mockResolvedValue({})
    mockHooks({ tags: [{ id: 'tag-1', name: '小说', bookCount: 3 }] })
    ;(libraryHooks.useClearLibraryTag as ReturnType<typeof vi.fn>).mockReturnValue({ mutateAsync, isPending: false })

    render(<LibrarySidebar sessionKey="tag-delete" navSearch={navSearch} shelfId={null} tagId={null} trash={false} />)
    showTagsPanel()
    fireEvent.click(screen.getAllByLabelText('更多操作')[0])
    fireEvent.click(screen.getByText('删除'))

    expect(screen.getByText('清除标签')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: '清空' }))
    expect(mutateAsync).toHaveBeenCalledWith(expect.objectContaining({ name: '小说' }))
  })

  // 0.4.0: a shared library is not a second sidebar. The rows below the library
  // switcher are the same rows, reading the library in context.
  describe('shared library context', () => {

    it('filters a shared library by one of its categories through the same navigation', () => {
      mockHooks()
      mockLibraryHooks({ categories: [{ id: 'cat-1', name: 'Sci-Fi', bookCount: 4 }] })

      render(<LibrarySidebar navSearch={navSearch} shelfId={null} tagId={null} trash={false} activeLibraryId="lib-1" />)
      fireEvent.click(screen.getByText('Sci-Fi'))

      expect(navSearch).toHaveBeenCalledWith({ category: 'cat-1', shelf: undefined, categoryScope: 'subtree', trash: undefined, directory: undefined })
    })

    it('lets an owner curate the taxonomy but not a plain member', () => {
      mockHooks()
      mockLibraryHooks({ categories: [{ id: 'cat-1', name: 'Sci-Fi', bookCount: 4, path: ['Sci-Fi'] } as unknown as ShelfItemData], memberCount: 3, workCount: 7, ownerUsername: 'u2', relation: 'member' })

      const { unmount } = render(<LibrarySidebar navSearch={navSearch} shelfId={null} tagId={null} trash={false} activeLibraryId="lib-1" />)
      expect(screen.queryByLabelText('更多操作')).toBeNull()
      expect(screen.getByText('Sci-Fi')).toBeInTheDocument()
      unmount()

      mockHooks()
      mockLibraryHooks({ categories: [{ id: 'cat-1', name: 'Sci-Fi', bookCount: 4, path: ['Sci-Fi'] } as unknown as ShelfItemData], memberCount: 3, workCount: 7, ownerUsername: 'u2', relation: 'owner' })
      render(<LibrarySidebar navSearch={navSearch} shelfId={null} tagId={null} trash={false} activeLibraryId="lib-1" />)
      expect(screen.getByLabelText('更多操作')).toBeInTheDocument()
    })

    it('says what happens to the works filed under a deleted category', async () => {
      mockHooks()
      mockLibraryHooks({ categories: [{ id: 'cat-1', name: 'Sci-Fi', bookCount: 4, path: ['Sci-Fi'] } as unknown as ShelfItemData] })
      const mutateAsync = vi.fn().mockResolvedValue({})
      ;(libraryHooks.useClearLibraryCategory as ReturnType<typeof vi.fn>).mockReturnValue({ mutateAsync, isPending: false })

      render(<LibrarySidebar navSearch={navSearch} shelfId={null} categoryId="cat-1" tagId={null} trash={false} activeLibraryId="lib-1" />)
      fireEvent.click(screen.getAllByLabelText('更多操作')[0])
      fireEvent.click(screen.getByText('删除'))

      expect(screen.getByText('清除分类')).toBeInTheDocument()
      fireEvent.click(screen.getByRole('button', { name: '清空' }))
      expect(mutateAsync).toHaveBeenCalledWith(expect.objectContaining({ path: ['Sci-Fi'] }))
      // Deleting the category being viewed is a dead end, so leave the filter.
      await waitFor(() => expect(navSearch).toHaveBeenCalledWith({ category: undefined, categoryScope: undefined, directory: undefined }))
    })

    it('shows the trash to a shared-library owner but hides it from members', () => {
      mockHooks({ trashEnabled: true })
      mockLibraryHooks({ categories: [{ id: 'cat-1', name: 'Sci-Fi', bookCount: 1 }], relation: 'owner', trashTotal: 3 })

      const { unmount } = render(<LibrarySidebar navSearch={navSearch} shelfId={null} tagId={null} trash={false} activeLibraryId="lib-1" />)
      expect(screen.getByText('回收站')).toBeInTheDocument()
      unmount()

      mockLibraryHooks({ categories: [{ id: 'cat-1', name: 'Sci-Fi', bookCount: 1 }], relation: 'member', trashTotal: 3 })
      render(<LibrarySidebar navSearch={navSearch} shelfId={null} tagId={null} trash={false} activeLibraryId="lib-1" />)
      expect(screen.queryByText('回收站')).toBeNull()
    })

    it('leaves a shared library in one navigation so the private row can get back', () => {
      mockHooks()
      const onSelectLibrary = vi.fn()
      render(
        <LibrarySidebar
          navSearch={navSearch}
          shelfId={null}
          tagId={null}
          trash={false}
          libraries={[
            { id: 'p1', type: 'private', ownerUserId: 'u1', name: '个人书库', description: '', visibility: null, createdAt: 1, updatedAt: 1, memberCount: 3, workCount: 7, ownerUsername: 'u2', relation: 'owner' },
            { id: 'lib-1', type: 'shared', ownerUserId: 'u2', name: 'City', description: '', visibility: 'public', createdAt: 1, updatedAt: 1, memberCount: 3, workCount: 7, ownerUsername: 'u2', relation: 'owner' },
          ]}
          activeLibraryId="lib-1"
          onSelectLibrary={onSelectLibrary}
        />,
      )

      openLibrarySwitcher()
      fireEvent.click(screen.getByText('个人书库'))
      expect(onSelectLibrary).toHaveBeenCalledTimes(1)
      expect(onSelectLibrary).toHaveBeenCalledWith(null)
    })

    it('renders shared libraries in the reader manual order, not the server order', () => {
      mockHooks()
      ;(libraryHooks.useLibraryPrefs as ReturnType<typeof vi.fn>).mockReturnValue({
        libraryOrder: ['lib-2', 'lib-1'],
      })

      render(
        <LibrarySidebar
          navSearch={navSearch}
          shelfId={null}
          tagId={null}
          trash={false}
          libraries={[
            { id: 'lib-1', type: 'shared', ownerUserId: 'u2', name: 'Alpha', description: '', visibility: 'public', createdAt: 1, updatedAt: 1, relation: 'owner', memberCount: 1, workCount: 1, ownerUsername: 'u2' },
            { id: 'lib-2', type: 'shared', ownerUserId: 'u2', name: 'Bravo', description: '', visibility: 'public', createdAt: 2, updatedAt: 2, relation: 'member', memberCount: 1, workCount: 1, ownerUsername: 'u2' },
          ]}
          onExploreLibraries={vi.fn()}
        />,
      )

      // The server answers in join order (Alpha first); the manual order wins.
      openLibrarySwitcher()
      const bravo = screen.getByRole('button', { name: 'Bravo' })
      const alpha = screen.getByRole('button', { name: 'Alpha' })
      expect(bravo.compareDocumentPosition(alpha) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    })

    it('hides a joined shared library without touching the others', () => {
      mockHooks()
      let hiddenIds: string[] = []
      ;(libraryHooks.useHiddenLibraries as ReturnType<typeof vi.fn>).mockImplementation(() => ({
        hiddenIds,
        isReady: true,
        isHidden: (id: string) => hiddenIds.includes(id),
        setHidden: (id: string, next: boolean) => {
          hiddenIds = next ? [...hiddenIds, id] : hiddenIds.filter((x) => x !== id)
        },
      }))

      const view = () => (
        <LibrarySidebar
          navSearch={navSearch}
          shelfId={null}
          tagId={null}
          trash={false}
          libraries={[
            { id: 'lib-1', type: 'shared', ownerUserId: 'u2', name: 'City', description: '', visibility: 'public', createdAt: 1, updatedAt: 1, memberCount: 3, workCount: 7, ownerUsername: 'u2', relation: 'owner' },
            { id: 'lib-2', type: 'shared', ownerUserId: 'u2', name: 'Book club', description: '', visibility: 'public', createdAt: 1, updatedAt: 1, memberCount: 3, workCount: 7, ownerUsername: 'u2', relation: 'member' },
          ]}
          onExploreLibraries={vi.fn()}
        />
      )

      const { rerender } = render(view())
      openLibrarySwitcher()
      const rows = screen.getAllByLabelText('更多操作')
      fireEvent.click(rows[0])
      fireEvent.click(screen.getByText('隐藏'))
      rerender(view())

      expect(screen.queryByText('City')).toBeNull()
      expect(screen.getByText('Book club')).toBeInTheDocument()
    })

    it('lists joined libraries and lets owners manage their own library', () => {
      mockHooks()
      const onJoinLibrary = vi.fn()
      const onManageLibrary = vi.fn()
      const row = (relation: string, name: string) => ({
        id: `lib-${name}`, type: 'shared' as const, ownerUserId: 'u2', name, description: '',
        visibility: 'public' as const, createdAt: 1, updatedAt: 1, relation,
      })
      render(
        <LibrarySidebar
          navSearch={navSearch}
          shelfId={null}
          tagId={null}
          trash={false}
          libraries={[row('non-member', 'Open'), row('owner', 'Mine'), row('member', 'Club')]}
          onJoinLibrary={onJoinLibrary}
          onManageLibrary={onManageLibrary}
        />,
      )

      // The unjoined library is not a switching row at all anymore.
      openLibrarySwitcher()
      expect(screen.queryByText('Open')).toBeNull()
      expect(screen.getByText('Mine')).toBeInTheDocument()
      expect(screen.getByText('Club')).toBeInTheDocument()
      fireEvent.click(screen.getAllByLabelText('更多操作')[0])
      expect(screen.queryByText('加入书库')).toBeNull()
      fireEvent.click(screen.getByText('管理'))
      expect(onManageLibrary).toHaveBeenCalledWith(expect.objectContaining({ id: 'lib-Mine' }))
    })
  })
})


describe('arrowless category navigation', () => {
  const rows = [
    { id: 'parent', name: 'Parent', bookCount: 1, subtreeBookCount: 2, parentId: null, pinned: false, hidden: false },
    { id: 'child', name: 'Child', bookCount: 1, subtreeBookCount: 1, parentId: 'parent', pinned: false, hidden: false },
    { id: 'other', name: 'Other', bookCount: 0, subtreeBookCount: 0, parentId: null, pinned: false, hidden: false },
  ]

  it('enters and expands a root then toggles the current root without navigating or closing the drawer', () => {
    mockHooks()
    mockLibraryHooks({ categories: rows })
    const close = vi.fn()
    const props = { sessionKey: `arrowless-${Math.random()}`, navSearch, shelfId: null as string | null, categoryId: null as string | null, tagId: null, trash: false, activeLibraryId: 'lib-1', onMobileClose: close }
    const { rerender } = render(<LibrarySidebar {...props} />)
    expect(screen.queryByText('Child')).toBeNull()
    expect(screen.queryByText('↳')).toBeNull()
    fireEvent.click(screen.getByText('Parent'))
    expect(screen.getByText('Child')).toBeInTheDocument()
    expect(navSearch).toHaveBeenCalledWith({ category: 'parent', shelf: undefined, categoryScope: 'subtree', trash: undefined, directory: undefined })
    expect(close).toHaveBeenCalledOnce()
    rerender(<LibrarySidebar {...props} categoryId="parent" />)
    fireEvent.click(screen.getByText('Parent'))
    expect(screen.queryByText('Child')).toBeNull()
    expect(navSearch).toHaveBeenCalledOnce()
    expect(close).toHaveBeenCalledOnce()
    mockLibraryHooks({ categories: rows.map((row) => ({ ...row, bookCount: row.bookCount + 1 })) })
    rerender(<LibrarySidebar {...props} categoryId="parent" />)
    expect(screen.queryByText('Child')).toBeNull()
    fireEvent.click(screen.getByText('Parent'))
    expect(screen.getByText('Child')).toBeInTheDocument()
    expect(navSearch).toHaveBeenCalledOnce()
  })

  it('expands external child navigation without offering collapse or management in a read-only menu', () => {
    mockHooks()
    mockLibraryHooks({ categories: rows, relation: 'member' })
    const close = vi.fn()
    render(<LibrarySidebar sessionKey={`arrowless-${Math.random()}`} navSearch={navSearch} shelfId={null} categoryId="child" tagId={null} trash={false} activeLibraryId="lib-1" onMobileClose={close} />)
    expect(screen.getByText('Child')).toBeInTheDocument()
    fireEvent.contextMenu(screen.getByText('Parent'))
    expect(screen.queryByRole('button', { name: '编辑' })).toBeNull()
    expect(screen.queryByRole('button', { name: '收起' })).toBeNull()
    expect(screen.queryByRole('button', { name: '展开' })).toBeNull()
    expect(navSearch).not.toHaveBeenCalled()
    expect(close).not.toHaveBeenCalled()
  })
})

describe('device vault sidebar integration', () => {
  it('adds device unshelved count rather than uncategorized count to the unshelved row', () => {
    mockHooks({
      shelves: [{ id: 'shelf-1', name: 'Favorites', bookCount: 2 }],
      uncategorizedTotal: 1,
    })
    ;(libraryHooks.useDeviceMembershipCounts as ReturnType<typeof vi.fn>).mockReturnValue({
      shelves: new Map(),
      categories: new Map(),
      tags: new Map(),
      unshelved: 2,
      uncategorized: 5,
    })

    render(<LibrarySidebar navSearch={navSearch} shelfId={null} tagId={null} trash={false} />)

    const unshelvedButton = screen.getByText('未入架').closest('button')!
    expect(within(unshelvedButton).getByText('3')).toBeInTheDocument()
  })

  it('keeps the private trash entry enabled for read-only guests when a device vault is available', () => {
    mockHooks({ shelves: [{ id: 'shelf-1', name: 'Public Shelf', bookCount: 1 }], trashEnabled: true })

    render(
      <VaultAvailabilityContext.Provider value={true}>
        <LibrarySidebar navSearch={navSearch} shelfId={null} tagId={null} trash={false} readOnly />
      </VaultAvailabilityContext.Provider>,
    )

    expect(libraryHooks.useTrashEnabled).toHaveBeenCalledWith({ enabled: true, fallbackAnonymous: true })
    expect(screen.getByText('回收站')).toBeInTheDocument()
  })

  it('overlays device category and shelf counts on signed-in private sidebar rows including parent subtrees', () => {
    useAuthStore.setState({ user: { id: 'u1', username: 'owner', role: 'owner' } })
    try {
      mockHooks({
        shelves: [{ id: 'shelf-1', name: 'Favorites', bookCount: 1 }],
        uncategorizedTotal: 1,
      })
      mockLibraryHooks({
        categories: [
          { id: 'cat-root', name: '文学', bookCount: 1, subtreeBookCount: 2, parentId: null, path: ['文学'], pinned: false, hidden: false },
          { id: 'cat-leaf', name: '小说', bookCount: 1, subtreeBookCount: 1, parentId: 'cat-root', path: ['文学', '小说'], pinned: false, hidden: false },
        ] as unknown as ShelfItemData[],
      })
      ;(libraryHooks.useDeviceMembershipCounts as ReturnType<typeof vi.fn>).mockReturnValue({
        shelves: new Map([['shelf-1', 2]]),
        categories: new Map(),
        tags: new Map(),
        unshelved: 0,
        uncategorized: 0,
        taxonomy: {
          categories: [
            { id: 'cat-root', name: '文学', bookCount: 1, subtreeBookCount: 1, parentId: null, path: ['文学'], pinned: false, hidden: false },
            { id: 'cat-leaf', name: '小说', bookCount: 1, subtreeBookCount: 1, parentId: 'cat-root', path: ['文学', '小说'], pinned: false, hidden: false },
          ],
          tags: [],
        },
      })

      render(
        <LibrarySidebar
          sessionKey="overlay-signed-in-categories"
          privateLibraryId="private-1"
          navSearch={navSearch}
          shelfId={null}
          categoryId="cat-leaf"
          tagId={null}
          trash={false}
        />,
      )

      expect(within(screen.getByText('Favorites').closest('button')!).getByText('3')).toBeInTheDocument()
      fireEvent.click(screen.getByRole('button', { name: '分类', exact: true }))
      expect(within(screen.getByText('文学').closest('button')!).getByText('3')).toBeInTheDocument()
      expect(within(screen.getByText('小说').closest('button')!).getByText('2')).toBeInTheDocument()
    } finally {
      useAuthStore.setState({ user: null })
    }
  })
})
