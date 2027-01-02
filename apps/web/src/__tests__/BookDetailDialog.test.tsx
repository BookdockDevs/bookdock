import { describe, it, expect, vi, beforeEach } from 'vitest'
import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query'
import { act, render, screen, fireEvent, waitFor, within, cleanup } from '@testing-library/react'
import type { ReactNode } from 'react'

import type { BookListItem, CatalogBook, Category, ClientCategoryView, ClientTaxonomyView, Library } from '@bookdock/shared'

import i18n from '../i18n/i18n'
import { useBookReplacements } from '@/api/hooks/useReplacements'
import { prepareBookFile } from '../features/library/download'
import BookDetailDialog from '../features/library/components/BookDetailDialog'
import DownloadDialogHost from '../features/library/components/DownloadDialogHost'
import { useDownloadStore } from '../stores/download.store'
import { useAuthStore } from '../stores/auth.store'
import { useToastStore } from '../stores/toast.store'

const apiPatch = vi.fn()
const apiPut = vi.fn()
const apiDelete = vi.fn()
const apiUpload = vi.fn()
const apiSave = vi.fn()
let downloadRules: { enabled: boolean; effectiveEnabled: boolean }[] = []
/** Review context for the book/work under test; the review endpoints answer with it. */
let reviewContext: unknown = { composer: null, own: null, summary: null, reviews: [] }
let pendingReview: Promise<{ data: unknown }> | null = null
const apiGet = vi.fn((url: string) =>
  url.startsWith('/reviews/')
    ? pendingReview ?? Promise.resolve({ data: reviewContext })
    : url.startsWith('/replacements?bookId=')
      ? Promise.resolve({ data: downloadRules })
    : Promise.resolve({ data: [] }),
)
const createShelfMutate = vi.fn()
const updateBookMutate = vi.fn()
const updateBookMutateAsync = vi.fn()
const uploadCoverMutate = vi.fn()
const removeCoverMutate = vi.fn()
const updateMembershipMutate = vi.fn()
const collectBookMutate = vi.fn()
const updateCatalogVersionMutate = vi.fn()
const uploadVersionCoverMutate = vi.fn()
const removeVersionCoverMutate = vi.fn()
const updateCatalogBookMutate = vi.fn()
const deleteCatalogVersionMutate = vi.fn()
const vaultUpdateMock = vi.fn()
const localDraftUpdateMock = vi.fn()
const navigateMock = vi.fn()

// The dialog tests exercise opening the review form, independently of the lazy editor bundle.
vi.mock('@/features/reviews/components/ReviewRichEditor', () => ({ default: () => null }))

vi.mock('../features/local-library/catalog', async (original) => ({
  ...await original<typeof import('../features/local-library/catalog')>(),
  deviceCatalogOperations: () => ({ update: localDraftUpdateMock }),
}))

vi.mock('@/api/client', async (original) => ({
  ...await original<typeof import('@/api/client')>(),
  apiGet: (...args: unknown[]) => apiGet(...(args as [string])),
  apiPatch: (...args: unknown[]) => apiPatch(...args),
  apiPut: (...args: unknown[]) => apiPut(...args),
  apiDelete: (...args: unknown[]) => apiDelete(...args),
  apiUpload: (...args: unknown[]) => apiUpload(...args),
  apiSave: (...args: unknown[]) => apiSave(...args),
}))

vi.mock('@/api/hooks/useReplacements', () => ({
  useBookReplacements: vi.fn(() => ({ data: { data: [] } })),
}))

vi.mock('../features/library/download', () => ({
  downloadBook: vi.fn(),
  downloadEditedTxt: vi.fn(),
  downloadEpub: vi.fn(),
  downloadOriginalTxt: vi.fn(),
  prepareBookFile: vi.fn(async (request: { title: string; format: string }) => ({ blob: new Blob(), filename: `${request.title}.${request.format}` })),
  deliverBlob: vi.fn(),
}))

vi.mock('@tanstack/react-router', async () => ({
  ...await import('@/__tests__/mocks/router-link'),
  useNavigate: () => navigateMock,
}))

let membershipShelf: string | null = null
let membershipTags: string[] = []
let bookDetail: { data: unknown } | undefined
let quickEditPending = false
let membershipUnavailable = false
let sharedCategories: Category[] = []
let categoriesPending = false
let categoriesError = false
let queriedWork: CatalogBook | undefined
let deviceCategories: ClientCategoryView[] = []
let deviceTags: ClientTaxonomyView[] = []
let reactiveTaxonomy = false

vi.mock('../features/library/hooks', () => ({
  useCatalogBookDetail: () => ({ data: queriedWork ? { data: queriedWork } : undefined, isError: false }),
  useBook: () => ({ data: bookDetail }),
  useBookMembership: () => ({
    shelves: membershipUnavailable ? { data: undefined, isError: true } : { data: { data: membershipShelf } },
    tags: { data: { data: membershipTags } },
  }),
  useShelves: () => ({ data: { data: [{ id: 'shelf-1', name: 'Favorites', bookCount: 2 }] } }),
  useTags: () => ({ data: { data: [{ id: 'tag-1', name: '小说', bookCount: 1 }] } }),
  useDeviceTaxonomy: () => ({ data: { categories: deviceCategories, tags: deviceTags }, isLoading: false, isError: false }),
  useCreateShelf: () => ({ mutateAsync: createShelfMutate, isPending: false }),
  useUpdateBook: () => ({ mutate: updateBookMutate, mutateAsync: updateBookMutateAsync, isPending: quickEditPending }),
  useUpdateBookMembership: () => ({ mutate: updateMembershipMutate, isPending: quickEditPending }),
  useUploadCover: () => ({ mutate: uploadCoverMutate, mutateAsync: vi.fn(), isPending: quickEditPending }),
  useRemoveCover: () => ({ mutate: removeCoverMutate, isPending: quickEditPending }),
  useResetMetadata: () => ({ mutateAsync: vi.fn(), isPending: false }),
  useBookMetadataSource: () => ({ data: undefined, isFetching: false, isError: false, refetch: vi.fn() }),
  useCatalogVersionMetadataSource: () => ({ data: undefined, isFetching: false, isError: false, refetch: vi.fn() }),
  useCollectBook: () => ({ mutate: collectBookMutate, isPending: false }),
  useForkBook: () => ({ mutate: vi.fn(), isPending: false }),
  usePushVersion: () => ({ mutate: vi.fn(), isPending: false }),
  useVersionTocState: () => ({ data: undefined }),
  useUpdateCatalogVersion: () => ({ mutate: updateCatalogVersionMutate, mutateAsync: updateCatalogVersionMutate, isPending: quickEditPending }),
  useUpdateCatalogBook: () => ({ mutate: updateCatalogBookMutate, mutateAsync: updateCatalogBookMutate, isPending: false }),
  useLibraries: () => ({ data: { data: [{ id: 'private', type: 'private' }] } }),
  useLibraryCategories: (libraryId: string | null) => {
    const query = useQuery({ queryKey: ['libraries', libraryId, 'categories', false], queryFn: async () => ({ data: [...sharedCategories] }), enabled: reactiveTaxonomy })
    return reactiveTaxonomy ? query : { data: categoriesPending ? undefined : { data: sharedCategories }, isPending: categoriesPending, isError: categoriesError }
  },
  useLibraryTags: () => ({ data: { data: [] } }),
  useCreateLibraryCategory: () => ({ mutateAsync: vi.fn(), isPending: false }),
  useCreateLibraryTag: () => ({ mutateAsync: vi.fn(), isPending: false }),
  useUploadBooks: () => ({
    items: [], addFiles: vi.fn(), startUpload: vi.fn(), retry: vi.fn(), retryAll: vi.fn(),
    abortAll: vi.fn(), pruneSettled: vi.fn(), isUploading: false, clearQueue: vi.fn(), patchItem: vi.fn(),
  }),
  useUploadSettings: () => ({}),
  useUploadCatalogBookCover: () => ({ mutateAsync: vi.fn(), isPending: false }),
  useRemoveCatalogBookCover: () => ({ mutateAsync: vi.fn(), isPending: false }),
  useUploadCatalogVersionCover: () => ({ mutate: uploadVersionCoverMutate, mutateAsync: vi.fn(), isPending: quickEditPending }),
  useRemoveCatalogVersionCover: () => ({ mutate: removeVersionCoverMutate, mutateAsync: vi.fn(), isPending: quickEditPending }),
  useDeleteCatalogVersion: () => ({ mutate: deleteCatalogVersionMutate, mutateAsync: deleteCatalogVersionMutate, isPending: false }),
  useVaultOperations: () => ({ update: vaultUpdateMock }),
  invalidateDeviceMembershipQueries: vi.fn(),
}))

const book: BookListItem = {
  id: 'book-1',
  title: 'Test Book',
  author: 'Author',
  authors: ['Author'],
  format: 'epub',
  coverKey: null,
  size: 100,
  readStatus: 'reading',
  categoryPath: null,
  tags: [],
  progress: 0,
  createdAt: 1,
  updatedAt: 1,
}

const LONG_IDENTIFIER = 'urn:isbn:9787020002207-extra-long'

function withMeta(bookmeta: Record<string, unknown>) {
  bookDetail = { data: { ...book, meta: { bookmeta } } }
}

function wrapper({ children }: { children: ReactNode }) {
  return <QueryClientProvider client={new QueryClient()}>{children}<DownloadDialogHost /></QueryClientProvider>
}

/** The dialog saves everything through one request; assertions read its payload. */
function lastSave() {
  const call = apiSave.mock.calls.at(-1)
  if (!call) throw new Error('the dialog never called the save endpoint')
  const [path, payload, files] = call as [
    string,
    { book?: Record<string, unknown>; organization?: Record<string, unknown>; cover?: string },
    Record<string, File> | undefined,
  ]
  return { path, payload, files: files ?? {} }
}

function renderDialog() {
  return render(<BookDetailDialog book={book} onClose={vi.fn()} onDelete={vi.fn()} />, { wrapper })
}

beforeEach(async () => {
  vi.clearAllMocks()
  useToastStore.getState().clearToasts()
  useDownloadStore.getState().close()
  useAuthStore.setState({ user: { id: "test-user", username: "owner", role: "owner" } })
  localStorage.removeItem("bd-download-choice:test-user")
  apiPatch.mockResolvedValue({})
  apiPut.mockResolvedValue({})
  apiDelete.mockResolvedValue({})
  apiUpload.mockResolvedValue({})
  apiSave.mockResolvedValue({ data: {} })
  updateBookMutateAsync.mockResolvedValue({ data: book })
  Object.defineProperty(URL, 'createObjectURL', { configurable: true, value: vi.fn(() => 'blob:cover-preview') })
  Object.defineProperty(URL, 'revokeObjectURL', { configurable: true, value: vi.fn() })
  createShelfMutate.mockResolvedValue({ data: { id: 'shelf-new', name: '科幻' } })
  vi.mocked(useBookReplacements).mockReturnValue({ data: { data: [] } } as ReturnType<typeof useBookReplacements>)
  membershipShelf = null
  membershipTags = []
  bookDetail = undefined
  quickEditPending = false
  membershipUnavailable = false
  sharedCategories = []
  deviceCategories = []
  deviceTags = []
  reactiveTaxonomy = false
  categoriesPending = false
  categoriesError = false
  queriedWork = undefined
  reviewContext = { composer: null, own: null, summary: null, reviews: [] }
  pendingReview = null
  downloadRules = []
  await i18n.changeLanguage('zh-CN')
})

describe('unified classification choices', () => {
  it('refreshes the category picker and another catalog observer after quick creation', async () => {
    reactiveTaxonomy = true
    const category = { id: '["玄幻"]', libraryId: 'private', name: '玄幻', parentId: null, path: ['玄幻'], sortOrder: 0, pinned: false, hidden: false, createdAt: 1, updatedAt: 1, bookCount: 1, subtreeBookCount: 1 }
    apiPut.mockImplementationOnce(async () => { sharedCategories = [category]; return {} })
    function SidebarCategories() {
      const query = useQuery({ queryKey: ['libraries', 'private', 'categories', false], queryFn: async () => ({ data: [...sharedCategories] }) })
      return <div aria-label="sidebar categories">{query.data?.data.map((item) => item.name).join(', ')}</div>
    }
    const queryClient = new QueryClient({ defaultOptions: { queries: { staleTime: Infinity, retry: false } } })
    const invalidations = vi.spyOn(queryClient, 'invalidateQueries')
    render(<QueryClientProvider client={queryClient}><SidebarCategories /><BookDetailDialog book={{ ...book, categoryPath: null }} onClose={vi.fn()} onDelete={vi.fn()} /></QueryClientProvider>)
    await waitFor(() => expect(queryClient.getQueryData(['libraries', 'private', 'categories', false])).toEqual({ data: [] }))
    fireEvent.contextMenu(screen.getByRole('button', { name: '未分类' }))
    fireEvent.click(screen.getByRole('button', { name: '新建分类' }))
    fireEvent.change(screen.getByPlaceholderText('分类名称'), { target: { value: '玄幻' } })
    fireEvent.click(screen.getByRole('button', { name: '创建' }))
    await waitFor(() => expect(apiPut).toHaveBeenCalledWith('/books/book-1/organization', { categoryPath: ['玄幻'] }))
    await waitFor(() => expect(invalidations).toHaveBeenCalledWith({ queryKey: ['libraries', 'private', 'categories'] }))
    await waitFor(() => expect(queryClient.getQueryData(['libraries', 'private', 'categories', false])).toEqual({ data: [category] }))
    await waitFor(() => expect(screen.getByLabelText('sidebar categories')).toHaveTextContent('玄幻'))
    fireEvent.contextMenu(screen.getByRole('button', { name: '未分类' }))
    expect(await screen.findByRole('radio', { name: '玄幻' })).toBeInTheDocument()
  })

  it('offers server and device values on a device book and writes quick edits to the device', async () => {
    const serverCategory = { id: '["Server"]', libraryId: 'private', name: 'Server', parentId: null, path: ['Server'], sortOrder: 0, pinned: false, hidden: false, createdAt: 1, updatedAt: 1, bookCount: 1, subtreeBookCount: 1 }
    const deviceCategory = { ...serverCategory, id: '["Device"]', name: 'Device', path: ['Device'] }
    sharedCategories = [serverCategory]
    deviceCategories = [deviceCategory]
    deviceTags = [{ id: 'LocalTag', name: 'LocalTag', bookCount: 1, sortOrder: 0, pinned: false, hidden: false, createdAt: 1, updatedAt: 1 }]
    vaultUpdateMock.mockResolvedValue({})
    localDraftUpdateMock.mockResolvedValue({})
    const deviceBook = { ...book, categoryPath: null, tags: [], clientVersion: 3, ref: { scope: { kind: 'local' as const, vaultId: 'device' }, bookId: 'dev-1' } }
    render(<BookDetailDialog book={deviceBook} onClose={vi.fn()} onDelete={vi.fn()} />, { wrapper })
    fireEvent.contextMenu(screen.getByRole('button', { name: '未分类' }))
    expect(screen.getByRole('radio', { name: 'Server' })).toBeInTheDocument()
    expect(screen.getByRole('radio', { name: 'Device' })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('radio', { name: 'Server' }))
    await waitFor(() => expect(vaultUpdateMock).toHaveBeenCalledWith(deviceBook.ref, { catalog: { categoryPath: ['Server'] } }, 3))
    expect(apiPut).not.toHaveBeenCalled()

    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    fireEvent.click(screen.getByRole('button', { name: '分类' }))
    expect(screen.getByRole('radio', { name: 'Server' })).toBeInTheDocument()
    expect(screen.getByRole('radio', { name: 'Device' })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('radio', { name: 'Server' }))
    fireEvent.click(screen.getByRole('button', { name: '添加标签' }))
    expect(screen.getByRole('checkbox', { name: '小说' })).toBeInTheDocument()
    expect(screen.getByRole('checkbox', { name: 'LocalTag' })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('checkbox', { name: '小说' }))
    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(localDraftUpdateMock).toHaveBeenCalledWith(
      expect.objectContaining({ scope: deviceBook.ref.scope }),
      expect.objectContaining({ catalog: expect.objectContaining({ categoryPath: ['Server'], tags: ['小说'] }) }),
      3,
      undefined,
    ))
    expect(apiSave).not.toHaveBeenCalled()
  })

  it('lets a server book select a device category without writing the device book store', async () => {
    deviceCategories = [{ id: '["Device"]', libraryId: 'private', name: 'Device', parentId: null, path: ['Device'], sortOrder: 0, pinned: false, hidden: false, createdAt: 1, updatedAt: 1, bookCount: 1, subtreeBookCount: 1 }]
    render(<BookDetailDialog book={{ ...book, categoryPath: null }} onClose={vi.fn()} onDelete={vi.fn()} />, { wrapper })
    fireEvent.contextMenu(screen.getByRole('button', { name: '未分类' }))
    fireEvent.click(screen.getByRole('radio', { name: 'Device' }))
    await waitFor(() => expect(apiPut).toHaveBeenCalledWith('/books/book-1/organization', { categoryPath: ['Device'] }))
    expect(vaultUpdateMock).not.toHaveBeenCalled()
  })

  it('allows a device book to use local choices while the server taxonomy is unavailable', () => {
    categoriesError = true
    deviceCategories = [{ id: '["Device"]', libraryId: 'private', name: 'Device', parentId: null, path: ['Device'], sortOrder: 0, pinned: false, hidden: false, createdAt: 1, updatedAt: 1, bookCount: 1, subtreeBookCount: 1 }]
    const deviceBook = { ...book, categoryPath: null, clientVersion: 3, ref: { scope: { kind: 'local' as const, vaultId: 'device' }, bookId: 'dev-1' } }
    render(<BookDetailDialog book={deviceBook} onClose={vi.fn()} onDelete={vi.fn()} />, { wrapper })
    fireEvent.contextMenu(screen.getByRole('button', { name: '未分类' }))
    expect(screen.getByRole('radio', { name: 'Device' })).toBeInTheDocument()
  })
})

describe('BookDetailDialog classification editor', () => {
  it('waits for the combined save before closing the editor', async () => {
    let finishSave!: () => void
    apiSave.mockImplementationOnce(() => new Promise((resolve) => { finishSave = () => resolve({ data: {} }) }))
    renderDialog()
    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(apiSave).toHaveBeenCalledTimes(1))
    expect(screen.getByRole('button', { name: '保存...' })).toBeDisabled()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    await act(async () => { finishSave() })
    await waitFor(() => expect(screen.queryByRole('button', { name: '保存...' })).not.toBeInTheDocument())
    expect(useToastStore.getState().toasts).toHaveLength(1)
  })

  it('keeps a complete save failure as an inline error without reporting partial success', async () => {
    apiSave.mockRejectedValueOnce(new TypeError('Network failed'))
    renderDialog()
    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent(String(i18n.t('errors.network'))))
    expect(screen.getByRole('alert')).not.toHaveTextContent('已保存')
    expect(screen.getByDisplayValue('Test Book')).toBeInTheDocument()
    expect(useToastStore.getState().toasts).toHaveLength(0)
  })

  it('keeps personal status, category and tags in the header row and moves source library to the metadata grid', () => {
    membershipTags = ['小说']
    bookDetail = { data: { ...book, categoryPath: ['Fiction'], tags: ['小说'], kind: 'shared', ownsSource: true, hasUnreadUpdate: true, source: { libraryId: 'lib_city', libraryBookVersionId: 'lbv1', libraryName: 'City' } } }
    renderDialog()
    const row = screen.getByRole('button', { name: '在读' }).parentElement!.parentElement!.parentElement!
    expect(row.textContent).toBe('在读Fiction#小说')
    expect(row).not.toContainElement(screen.getByText('有更新'))
    expect(screen.getByText('来源书库')).toBeInTheDocument()
    const sourceBtn = screen.getByRole('button', { name: 'City' })
    expect(row).not.toContainElement(sourceBtn)
    // The private detail never offers a collection action any more.
    expect(screen.queryByRole('button', { name: '已在书库中' })).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: 'Fiction' }))
    expect(navigateMock).toHaveBeenCalledWith({ to: '/', search: { category: '["Fiction"]' } })
    fireEvent.click(sourceBtn)
    expect(navigateMock).toHaveBeenLastCalledWith({ to: '/', search: { libraryId: 'lib_city' } })
  })

  it('saves uncategorized as a null category path', async () => {
    sharedCategories = [{ id: '["Fiction"]', path: ['Fiction'], libraryId: 'private', userId: 'test-user', name: 'Fiction', parentId: null, sortOrder: 0, pinned: false, hidden: false, createdAt: 1, updatedAt: 1, bookCount: 1, subtreeBookCount: 1 }]
    renderDialog()

    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    fireEvent.click(screen.getByRole('button', { name: '分类' }))
    fireEvent.click(screen.getByRole('radio', { name: 'Fiction' }))
    fireEvent.click(screen.getByRole('button', { name: '分类' }))
    fireEvent.click(screen.getByRole('radio', { name: '未分类' }))
    fireEvent.click(screen.getByRole('button', { name: '保存' }))

    await waitFor(() => {
      expect(lastSave().payload.organization).toEqual({ categoryPath: null, tags: [] })
    })
  })
})

describe('BookDetailDialog tag chips', () => {
  it('selects a tag chip and saves it', async () => {
    renderDialog()

    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    const addTag = screen.getByRole('button', { name: '添加标签' })
    expect(addTag).toHaveTextContent('添加')
    expect(screen.queryByRole('button', { name: '删除 小说' })).not.toBeInTheDocument()
    fireEvent.click(addTag)
    const tag = screen.getByRole('checkbox', { name: '小说' })
    expect(tag).toHaveAttribute('aria-checked', 'false')
    fireEvent.click(tag)
    expect(tag).toHaveAttribute('aria-checked', 'true')
    expect(addTag).toHaveAttribute('aria-expanded', 'true')
    expect(addTag).toHaveTextContent('添加')
    expect(screen.getByRole('button', { name: '删除 小说' })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: '保存' }))

    await waitFor(() => {
      expect(lastSave().payload.organization).toEqual({ categoryPath: null, tags: ['小说'] })
    })
  })

  it('adds a tag value from the inline chip and auto-selects it', async () => {
    renderDialog()

    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    fireEvent.click(screen.getByRole('button', { name: '添加标签' }))
    const input = screen.getByPlaceholderText('搜索标签…')
    fireEvent.change(input, { target: { value: '科幻' } })
    fireEvent.keyDown(input, { key: 'Enter' })

    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => {
      expect(lastSave().payload.organization).toEqual({ categoryPath: null, tags: ['科幻'] })
    })
  })
})

describe('BookDetailDialog recommended categories', () => {

  it('saves a selected recommendation atomically and does not create it before save', async () => {
    renderDialog()
    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    fireEvent.click(screen.getByRole('button', { name: '分类' }))
    fireEvent.click(screen.getByText('推荐分类'))
    fireEvent.click(screen.getByRole('radio', { name: '文学 / 散文随笔' }))
    expect(apiSave).not.toHaveBeenCalled()
    expect(createShelfMutate).not.toHaveBeenCalled()
    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(lastSave().payload.organization).toEqual({ categoryPath: ['文学', '散文随笔'], tags: [] }))
  })

  it('cancels a selected recommendation without creating or saving a category', () => {
    renderDialog()
    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    fireEvent.click(screen.getByRole('button', { name: '分类' }))
    fireEvent.click(screen.getByText('推荐分类'))
    fireEvent.click(screen.getByRole('radio', { name: '文学 / 散文随笔' }))
    fireEvent.click(screen.getByRole('button', { name: '取消' }))
    expect(apiSave).not.toHaveBeenCalled()
    expect(createShelfMutate).not.toHaveBeenCalled()
  })
})

describe('BookDetailDialog cover draft', () => {
  it('previews a selected cover locally and uploads it only on save', async () => {
    renderDialog()

    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    const input = document.querySelector('input[type="file"]') as HTMLInputElement
    const file = new File(['cover'], 'cover.png', { type: 'image/png' })
    fireEvent.change(input, { target: { files: [file] } })

    await waitFor(() => expect(screen.getByRole('img')).toHaveAttribute('src', 'blob:cover-preview'))
    expect(apiSave).not.toHaveBeenCalled()

    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(lastSave().payload.cover).toBe('replace'))
    expect(lastSave().files.cover).toBe(file)
  })

  it('discards a selected cover when editing is cancelled', async () => {
    renderDialog()

    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    const input = document.querySelector('input[type="file"]') as HTMLInputElement
    fireEvent.change(input, { target: { files: [new File(['cover'], 'cover.png', { type: 'image/png' })] } })
    await waitFor(() => expect(screen.getByRole('img')).toBeInTheDocument())

    const cancelButtons = screen.getAllByRole('button', { name: '取消' })
    fireEvent.click(cancelButtons[cancelButtons.length - 1])
    expect(apiSave).not.toHaveBeenCalled()

    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    expect(screen.getByRole('img')).toHaveAttribute('src', '/api/v1/books/book-1/cover?v=auto&size=large')
  })

  it('defers cover removal until save', async () => {
    render(<BookDetailDialog book={{ ...book, coverKey: 'covers/book-1.jpg' }} onClose={vi.fn()} onDelete={vi.fn()} />, { wrapper })

    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    fireEvent.click(screen.getByRole('button', { name: '移除封面' }))
    expect(apiSave).not.toHaveBeenCalled()

    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(lastSave().payload.cover).toBe('remove'))
    expect(lastSave().files).toEqual({})
  })
})

describe('BookDetailDialog identity chips', () => {

  it('renders one filter chip per author and filters by the clicked name', () => {
    const onClose = vi.fn()
    render(
      <BookDetailDialog
        book={{ ...book, authors: ['甲', '乙'], author: '甲' }}
        onClose={onClose}
        onDelete={vi.fn()}
      />,
      { wrapper },
    )

    fireEvent.click(screen.getByRole('button', { name: '乙' }))

    expect(onClose).toHaveBeenCalled()
    expect(navigateMock).toHaveBeenCalledWith({ to: '/', search: { author: '乙' } })
  })

  it('toggles the private work hidden from its detail actions', async () => {
    renderDialog()

    fireEvent.click(screen.getByRole('button', { name: '隐藏' }))

    await waitFor(() => {
      expect(apiPatch).toHaveBeenCalledWith('/books/book-1', { hidden: true })
    })
  })

  it('files the book from a right-click on its category chip', async () => {
    sharedCategories = [
      { id: '["Fiction"]', libraryId: 'private', userId: 'test-user', name: 'Fiction', path: ['Fiction'], parentId: null, sortOrder: 0, pinned: false, hidden: false, createdAt: 1, updatedAt: 1, bookCount: 1 },
      { id: '["Nonfiction"]', libraryId: 'private', userId: 'test-user', name: 'Nonfiction', path: ['Nonfiction'], parentId: null, sortOrder: 1, pinned: false, hidden: false, createdAt: 1, updatedAt: 1, bookCount: 0 },
    ]
    bookDetail = { data: { ...book, categoryPath: ['Fiction'] } }
    renderDialog()

    fireEvent.contextMenu(screen.getByRole('button', { name: 'Fiction' }))
    fireEvent.click(screen.getByRole('radio', { name: 'Nonfiction' }))

    await waitFor(() => expect(apiPut).toHaveBeenCalledWith('/books/book-1/organization', { categoryPath: ['Nonfiction'] }))
    expect(navigateMock).not.toHaveBeenCalled()
  })
})

describe('BookDetailDialog read-status chip', () => {
  it('filters the private library on status left click without saving', () => {
    renderDialog()
    fireEvent.click(screen.getByRole('button', { name: '在读' }))
    expect(navigateMock).toHaveBeenCalledWith({ to: '/', search: { status: 'reading' } })
    expect(updateBookMutate).not.toHaveBeenCalled()
    expect(screen.queryByRole('menu')).toBeNull()
  })

  it('right-clicks status, marks the current value and skips unchanged writes', () => {
    renderDialog()
    fireEvent.contextMenu(screen.getByRole('button', { name: '在读' }))
    const current = screen.getByRole('menuitemradio', { name: '在读' })
    expect(current).toHaveAttribute('aria-checked', 'true')
    fireEvent.click(current)
    expect(updateBookMutate).not.toHaveBeenCalled()
    expect(navigateMock).not.toHaveBeenCalled()
  })

  it('closes only the menu on Escape and restores the field focus', () => {
    const onClose = vi.fn()
    render(<BookDetailDialog book={book} onClose={onClose} onDelete={vi.fn()} />, { wrapper })
    const trigger = screen.getByRole('button', { name: '在读' })
    fireEvent.contextMenu(trigger)
    fireEvent.keyDown(screen.getByRole('menuitemradio', { name: '在读' }), { key: 'Escape' })
    expect(screen.queryByRole('menu')).toBeNull()
    expect(onClose).not.toHaveBeenCalled()
    expect(trigger).toHaveFocus()
  })

  it('blocks repeated edits while pending and retains the confirmed value', () => {
    quickEditPending = true
    renderDialog()
    expect(screen.queryByRole('button', { name: '修改阅读状态' })).toBeNull()
    fireEvent.contextMenu(screen.getByRole('button', { name: '未分类' }))
    expect(screen.queryByRole('menu')).toBeNull()
    fireEvent.contextMenu(screen.getByRole('button', { name: '在读' }))
    expect(screen.queryByRole('menu')).toBeNull()
    expect(updateBookMutate).not.toHaveBeenCalled()
  })

  it('does not offer edits in a read-only detail view', () => {
    render(<BookDetailDialog book={book} readOnly onClose={vi.fn()} onDelete={vi.fn()} />, { wrapper })
    expect(screen.queryByRole('button', { name: '修改阅读状态' })).toBeNull()
    expect(screen.queryByRole('button', { name: '修改书架' })).toBeNull()
    fireEvent.contextMenu(screen.getByRole('button', { name: '在读' }))
    expect(screen.queryByRole('menu')).toBeNull()
  })

  it('keeps uncollected shared details read-only when opened from an archive', () => {
    bookDetail = {
      data: {
        ...book,
        collected: false,
        source: { libraryId: 'shared-library', libraryBookVersionId: 'shared-listing', libraryName: 'Shared' },
      },
    }
    renderDialog()

    expect(screen.queryByRole('button', { name: '编辑' })).toBeNull()
    expect(screen.queryByRole('button', { name: '修改书架' })).toBeNull()
    expect(screen.queryByRole('button', { name: '移出书库' })).toBeNull()
    fireEvent.contextMenu(screen.getByRole('button', { name: '在读' }))
    expect(screen.queryByRole('menu')).toBeNull()
    expect(updateBookMutate).not.toHaveBeenCalled()
    expect(updateMembershipMutate).not.toHaveBeenCalled()

    fireEvent.click(screen.getByRole('button', { name: '开始阅读' }))
    expect(navigateMock).toHaveBeenCalledWith({ to: '/books/$id', params: { id: book.id } })
  })

  it('shows continue reading and <1% when early progress is below 1%', () => {
    const now = Date.now()
    bookDetail = { data: { ...book, progress: 0.3, lastReadAt: now } }
    renderDialog()

    expect(screen.getByRole('button', { name: '继续阅读' })).toBeInTheDocument()
    expect(screen.getByText('<1%')).toBeInTheDocument()
  })

  it('shows continue reading and 0% when opened with lastReadAt but no forward progress', () => {
    const now = Date.now()
    bookDetail = { data: { ...book, progress: 0, lastReadAt: now } }
    renderDialog()

    expect(screen.getByRole('button', { name: '继续阅读' })).toBeInTheDocument()
    expect(screen.getByText('0%')).toBeInTheDocument()
  })

  it('does not expose shelf membership data as category state', () => {
    membershipUnavailable = true
    renderDialog()
    expect(screen.getByRole('button', { name: '未分类' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Favorites' })).toBeNull()
    expect(screen.queryByRole('button', { name: '书架信息暂不可用' })).toBeNull()
  })

  it('opens the five-option menu and patches the selected status', () => {
    renderDialog()

    fireEvent.contextMenu(screen.getByRole('button', { name: '在读' }))
    for (const label of ['想读', '在读', '读完', '闲置', '弃读']) {
      expect(screen.getByRole('menuitemradio', { name: label })).toBeInTheDocument()
    }
    // current status carries a check mark; pick a different one
    fireEvent.click(screen.getByRole('menuitemradio', { name: '读完' }))

    expect(updateBookMutate).toHaveBeenCalledWith({ bookId: 'book-1', readStatus: 'finished' })
  })
})

describe('BookDetailDialog metadata rows', () => {

  it('keeps a text selection instead of hijacking it with the full value', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    Object.assign(navigator, { clipboard: { writeText } })
    bookDetail = { data: { ...book, meta: { fileName: 'my-old-book.txt' } } }
    renderDialog()

    const selection = window.getSelection()
    selection?.removeAllRanges()
    const range = document.createRange()
    range.selectNodeContents(screen.getByText('my-old-book.txt'))
    selection?.addRange(range)

    fireEvent.click(screen.getByTitle('复制文件名'))
    expect(writeText).not.toHaveBeenCalled()

    selection?.removeAllRanges()
  })
})

describe('BookDetailDialog description draft', () => {
  it('preserves leading whitespace when saving the description', async () => {
    withMeta({ description: '原简介' })
    renderDialog()

    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    const description = screen.getByRole('textbox', { name: '简介' })
    fireEvent.change(description, { target: { value: '  第一行\n第二行' } })
    fireEvent.click(screen.getByRole('button', { name: '保存' }))

    await waitFor(() => expect(apiSave).toHaveBeenCalled())
    const book = lastSave().payload.book as { bookmeta: { description?: string } }
    expect(book.bookmeta.description).toBe('  第一行\n第二行')
  })
})

describe('BookDetailDialog identifier', () => {

  it('is read-only in edit mode but preserved on save', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    Object.assign(navigator, { clipboard: { writeText } })
    withMeta({ identifier: LONG_IDENTIFIER, publisher: 'Pub' })
    renderDialog()

    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    expect(screen.queryByDisplayValue(LONG_IDENTIFIER)).toBeNull()

    fireEvent.click(screen.getByTitle('点击复制'))
    await waitFor(() => expect(writeText).toHaveBeenCalledWith(LONG_IDENTIFIER))

    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(apiSave).toHaveBeenCalled())
    const book = lastSave().payload.book as { bookmeta: Record<string, unknown> }
    expect(book.bookmeta).toHaveProperty('identifier', LONG_IDENTIFIER)
  })
})

describe('BookDetailDialog direct metadata editing', () => {

  it('edits the title directly without writing unrelated fields', async () => {
    renderDialog()
    fireEvent.contextMenu(screen.getByRole('heading', { name: 'Test Book' }))
    const dialog = within(screen.getByRole('dialog', { name: '修改书名' }))
    fireEvent.change(dialog.getByRole('textbox', { name: '书名' }), { target: { value: ' New Title ' } })
    fireEvent.click(dialog.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(updateBookMutateAsync).toHaveBeenCalledWith({ bookId: 'book-1', title: 'New Title' }))
    expect(apiSave).not.toHaveBeenCalled()
  })

  it('edits all authors together while preserving left-click author filtering', async () => {
    renderDialog()
    fireEvent.contextMenu(screen.getByRole('button', { name: 'Author' }))
    const dialog = within(screen.getByRole('dialog', { name: '修改作者' }))
    fireEvent.change(dialog.getByRole('textbox', { name: '作者' }), { target: { value: 'Alice、Bob、Alice' } })
    fireEvent.click(dialog.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(updateBookMutateAsync).toHaveBeenCalledWith({ bookId: 'book-1', authors: ['Alice', 'Bob'], author: 'Alice' }))
    fireEvent.click(screen.getByRole('button', { name: 'Author' }))
    expect(navigateMock).toHaveBeenCalledWith({ to: '/', search: { author: 'Author' } })
  })

  it('clears an optional field without clearing other metadata', async () => {
    withMeta({ publisher: 'Pub', isbn: '9781234567890' })
    renderDialog()
    fireEvent.contextMenu(screen.getByText('Pub'))
    fireEvent.change(screen.getByRole('textbox', { name: '出版商' }), { target: { value: '' } })
    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(updateBookMutateAsync).toHaveBeenCalledWith({ bookId: 'book-1', bookmeta: { isbn: '9781234567890' } }))
  })

  it('edits series with its numeric index and rejects malformed numbers', async () => {
    withMeta({ series: 'Trilogy', seriesIndex: 2, publisher: 'Pub' })
    renderDialog()
    fireEvent.contextMenu(screen.getByRole('button', { name: 'Trilogy #2' }))
    expect(screen.getByRole('textbox', { name: '系列' })).toHaveValue('Trilogy')
    fireEvent.change(screen.getByRole('textbox', { name: '系列编号' }), { target: { value: '3abc' } })
    expect(screen.getByRole('button', { name: '保存' })).toBeDisabled()
    fireEvent.change(screen.getByRole('textbox', { name: '系列编号' }), { target: { value: '3.5' } })
    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(updateBookMutateAsync).toHaveBeenCalledWith({ bookId: 'book-1', bookmeta: { series: 'Trilogy', seriesIndex: 3.5, publisher: 'Pub' } }))
  })

  it('keeps failed edits available for retry and retains the displayed value', async () => {
    updateBookMutateAsync.mockRejectedValueOnce(new Error('Offline'))
    renderDialog()
    fireEvent.contextMenu(screen.getByRole('heading', { name: 'Test Book' }))
    fireEvent.change(screen.getByRole('textbox', { name: '书名' }), { target: { value: 'Retry Title' } })
    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(updateBookMutateAsync).toHaveBeenCalledTimes(1))
    expect(screen.getByRole('textbox', { name: '书名' })).toHaveValue('Retry Title')
    expect(screen.getByRole('heading', { name: 'Test Book' })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '修改书名' })).toBeNull())
  })

  it('rejects an empty title and closes only the field dialog on Escape', () => {
    const onClose = vi.fn()
    render(<BookDetailDialog book={book} onClose={onClose} onDelete={vi.fn()} />, { wrapper })
    fireEvent.contextMenu(screen.getByRole('heading', { name: 'Test Book' }))
    expect(screen.getByRole('button', { name: '保存' })).toBeDisabled()
    fireEvent.change(screen.getByRole('textbox', { name: '书名' }), { target: { value: '   ' } })
    expect(screen.getByRole('button', { name: '保存' })).toBeDisabled()
    fireEvent.keyDown(window, { key: 'Escape' })
    expect(screen.queryByRole('dialog', { name: '修改书名' })).toBeNull()
    expect(onClose).not.toHaveBeenCalled()
  })

  it('offers only card-local metadata edits on a collected shared version', () => {
    bookDetail = { data: { ...book, source: { libraryId: 'lib_city', libraryBookVersionId: 'lbv1', libraryName: 'City' }, meta: { bookmeta: { publisher: 'Pub', description: 'Description' } } } }
    renderDialog()
    fireEvent.contextMenu(screen.getByRole('heading', { name: 'Test Book' }))
    expect(screen.getByRole('dialog', { name: '修改书名' })).toBeInTheDocument()
    fireEvent.click(screen.getAllByRole('button', { name: '取消' }).at(-1)!)
    fireEvent.contextMenu(screen.getByRole('button', { name: 'Author' }))
    expect(screen.getByRole('dialog', { name: '修改作者' })).toBeInTheDocument()
    fireEvent.click(screen.getAllByRole('button', { name: '取消' }).at(-1)!)
    expect(screen.queryByRole('button', { name: '修改出版商' })).toBeNull()
    expect(screen.queryByRole('button', { name: '修改简介' })).toBeNull()
    fireEvent.contextMenu(screen.getByText('Pub'))
    expect(screen.queryByRole('dialog', { name: '修改出版商' })).toBeNull()
  })

  it('keeps identifiers and computed fields read-only and hides edits in read-only views', () => {
    withMeta({ identifier: 'public-source-id', publisher: 'Pub' })
    const { rerender } = renderDialog()
    expect(screen.queryByRole('button', { name: '修改标识符' })).toBeNull()
    expect(screen.queryByRole('button', { name: '修改格式' })).toBeNull()
    rerender(<BookDetailDialog book={book} readOnly onClose={vi.fn()} onDelete={vi.fn()} />)
    expect(screen.queryByRole('button', { name: '修改书名' })).toBeNull()
    expect(screen.queryByRole('button', { name: '修改出版商' })).toBeNull()
    expect(screen.queryByRole('button', { name: '修改封面' })).toBeNull()
  })
})

describe('BookDetailDialog pinned cover editing', () => {

  it('allows a collected version cover override without offering revision palette writes', () => {
    bookDetail = { data: { ...book, format: 'txt', source: { libraryId: 'lib_city', libraryBookVersionId: 'lbv1', libraryName: 'City' } } }
    renderDialog()
    fireEvent.contextMenu(document.querySelector('input[type="file"]')!.parentElement!)
    expect(screen.getByRole('button', { name: '更换封面' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '封面配色' })).toBeNull()
  })

  it('disables cover tools while a save is pending', () => {
    quickEditPending = true
    render(<BookDetailDialog book={{ ...book, coverKey: 'original-cover' }} onClose={vi.fn()} onDelete={vi.fn()} />, { wrapper })
    fireEvent.contextMenu(document.querySelector('input[type="file"]')!.parentElement!)
    expect(screen.getByRole('button', { name: '更换封面' })).toBeDisabled()
    expect(screen.getByRole('button', { name: '移除封面' })).toBeDisabled()
    fireEvent.click(screen.getByRole('button', { name: '移除封面' }))
    expect(removeCoverMutate).not.toHaveBeenCalled()
  })

  it('uploads or removes directly without changing metadata or shelf', () => {
    render(<BookDetailDialog book={{ ...book, coverKey: 'original-cover' }} onClose={vi.fn()} onDelete={vi.fn()} />, { wrapper })
    fireEvent.contextMenu(document.querySelector('input[type="file"]')!.parentElement!)
    const file = new File(['cover'], 'cover.png', { type: 'image/png' })
    fireEvent.change(document.querySelector('input[type="file"]')!, { target: { files: [file] } })
    expect(uploadCoverMutate).toHaveBeenCalledWith(expect.objectContaining({ bookId: 'book-1', file }))
    fireEvent.click(screen.getByRole('button', { name: '移除封面' }))
    // The ref travels with the call so the hook can route by book instead of
    // guessing from the surrounding view.
    expect(removeCoverMutate).toHaveBeenCalledWith(expect.objectContaining({ bookId: 'book-1' }))
    expect(apiSave).not.toHaveBeenCalled()
    expect(updateBookMutate).not.toHaveBeenCalled()
  })
})

describe('BookDetailDialog primary action', () => {
  it('shows start-reading without progress and navigates to the reader', () => {
    const onClose = vi.fn()
    render(<BookDetailDialog book={book} onClose={onClose} onDelete={vi.fn()} />, { wrapper })

    fireEvent.click(screen.getByRole('button', { name: '开始阅读' }))
    expect(onClose).toHaveBeenCalled()
    expect(navigateMock).toHaveBeenCalledWith({ to: '/books/$id', params: { id: 'book-1' } })
  })
})

describe('BookDetailDialog download dialog', () => {
  function openDownload() {
    fireEvent.click(screen.getByRole('button', { name: '下载' }))
    return within(screen.getByRole('dialog', { name: /^下载《/ }))
  }

  it('offers TXT for an EPUB and downloads extracted original text', async () => {
    renderDialog()
    const dialog = openDownload()
    fireEvent.click(dialog.getByRole('button', { name: 'TXT' }))
    fireEvent.click(dialog.getByRole('button', { name: '下载' }))
    await waitFor(() => expect(prepareBookFile).toHaveBeenCalledWith(
      { id: 'book-1', title: 'Test Book', sourceFormat: 'epub', format: 'txt', edited: false },
      expect.any(AbortSignal),
      expect.any(Function),
    ))
  })

  it.each(['epub', 'txt'] as const)('offers edited %s for a TXT source', async (format) => {
    downloadRules = [{ enabled: true, effectiveEnabled: true }]
    vi.mocked(useBookReplacements).mockReturnValue({ data: { data: [{ enabled: true, effectiveEnabled: true }] } } as ReturnType<typeof useBookReplacements>)
    bookDetail = { data: { ...book, format: 'txt' } }
    renderDialog()
    const dialog = openDownload()
    fireEvent.click(dialog.getByRole('button', { name: format.toUpperCase() }))
    fireEvent.click(await dialog.findByRole('radio', { name: '校订版' }))
    fireEvent.click(dialog.getByRole('button', { name: '下载' }))
    await waitFor(() => expect(prepareBookFile).toHaveBeenCalledWith(
      { id: 'book-1', title: 'Test Book', sourceFormat: 'txt', format, edited: true },
      expect.any(AbortSignal),
      expect.any(Function),
    ))
  })

  it('hides edited EPUB for uploaded EPUB but offers edited TXT', async () => {
    downloadRules = [{ enabled: true, effectiveEnabled: true }]
    vi.mocked(useBookReplacements).mockReturnValue({ data: { data: [{ enabled: true, effectiveEnabled: true }] } } as ReturnType<typeof useBookReplacements>)
    renderDialog()
    const dialog = openDownload()
    expect(dialog.queryByRole('radio', { name: '校订版' })).not.toBeInTheDocument()
    fireEvent.click(dialog.getByRole('button', { name: 'TXT' }))
    fireEvent.click(await dialog.findByRole('radio', { name: '校订版' }))
    fireEvent.click(dialog.getByRole('button', { name: '下载' }))
    await waitFor(() => expect(prepareBookFile).toHaveBeenCalledWith(
      { id: 'book-1', title: 'Test Book', sourceFormat: 'epub', format: 'txt', edited: true },
      expect.any(AbortSignal),
      expect.any(Function),
    ))
  })

  it('closes only the download dialog on Escape and restores focus', () => {
    renderDialog()
    const trigger = screen.getByRole('button', { name: '下载' })
    trigger.focus()
    openDownload()
    fireEvent.keyDown(window, { key: 'Escape' })
    expect(screen.queryByRole('dialog', { name: /^下载《/ })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: '编辑' })).toBeInTheDocument()
    expect(document.activeElement).toBe(trigger)
  })
})

describe('BookDetailDialog publish action', () => {
  it('publishes from the overflow menu for a publishable book and invokes onPublish', () => {
    const onPublish = vi.fn()
    render(<BookDetailDialog book={book} onClose={vi.fn()} onDelete={vi.fn()} onPublish={onPublish} />, { wrapper })

    fireEvent.click(screen.getByRole('button', { name: '更多操作' }))
    const publish = screen.getByRole('button', { name: '发布' })
    expect(publish.querySelector('path[d="M12 17V3"]')).not.toBeNull()
    fireEvent.click(publish)
    expect(onPublish).toHaveBeenCalledWith(expect.objectContaining({ id: book.id }))
  })

  it('does not render publish when onPublish is not provided or readOnly', () => {
    const { rerender } = render(<BookDetailDialog book={{ ...book, format: 'txt' }} onClose={vi.fn()} onDelete={vi.fn()} />, { wrapper })
    fireEvent.click(screen.getByRole('button', { name: '更多操作' }))
    expect(screen.queryByRole('button', { name: '发布' })).not.toBeInTheDocument()
    fireEvent.keyDown(document, { key: 'Escape' })

    rerender(<BookDetailDialog book={{ ...book, format: 'txt' }} readOnly onClose={vi.fn()} onDelete={vi.fn()} onPublish={vi.fn()} />)
    expect(screen.queryByRole('button', { name: '更多操作' })).not.toBeInTheDocument()
  })
})

describe('BookDetailDialog review action', () => {
  const composer = {
    anchor: 'private' as const,
    eligible: true,
    sourceReadable: false,
    canPublishShared: false,
    defaultVisibility: 'private' as const,
    existing: null,
    bookVersionId: 'book-1',
  }

  function ownReview(over: Record<string, unknown> = {}) {
    return {
      id: 'rv1',
      rating: null,
      title: null,
      body: '我的书评正文',
      bodyFormat: 'markdown' as const,
      visibility: 'private' as const,
      source: null,
      privateLibraryBookId: 'lb1',
      provenance: null,
      author: { id: 'u1', name: '烟雨生平', avatarKey: null },
      own: true,
      canDelete: true,
      likeCount: 0,
      liked: false,
      commentCount: 0,
      createdAt: 1,
      updatedAt: 1,
      editedAt: null,
      ...over,
    }
  }

  it('shows the review action before its data arrives and opens it after loading', async () => {
    let resolveReview!: (value: { data: unknown }) => void
    pendingReview = new Promise((resolve) => { resolveReview = resolve })
    renderDialog()
    const button = screen.getByRole('button', { name: '书评' })
    fireEvent.click(button)
    expect(button).toBeDisabled()
    await act(async () => { resolveReview({ data: { composer, own: null, summary: null, reviews: [] } }) })
    expect(await screen.findByText('发表书评')).toBeInTheDocument()
  })

  it('does not show the review action to guests', () => {
    useAuthStore.setState({ user: null })
    renderDialog()
    expect(screen.queryByRole('button', { name: '书评' })).not.toBeInTheDocument()
  })

  it('shows the review action to guests on a device book', () => {
    useAuthStore.setState({ user: null })
    const deviceBook: BookListItem = {
      ...book,
      ref: { scope: { kind: 'local', vaultId: 'device' }, bookId: 'dev-1' },
    }
    render(<BookDetailDialog book={deviceBook} onClose={vi.fn()} onDelete={vi.fn()} />, { wrapper })
    expect(screen.getByRole('button', { name: '书评' })).toBeInTheDocument()
  })

  it('opens the caller own review instead of the composer', async () => {
    // A private own review is never in the shared list, so the detail pane
    // has to resolve it from the caller's own review.
    reviewContext = { composer, own: ownReview(), summary: null, reviews: [] }
    renderDialog()

    fireEvent.click(await screen.findByRole('button', { name: '书评' }))
    expect(await screen.findByText('书评详情')).toBeInTheDocument()
    expect(screen.getAllByText('我的书评正文').length).toBeGreaterThan(0)
  }, 30000)
})

describe('BookDetailDialog shared work mode', () => {
  const cityLibrary: Library = {
    id: 'lib_city', userId: 'u2', type: 'shared', name: 'City', description: '',
    visibility: 'public', createdAt: 1, updatedAt: 1,
  }

  function catalogVersion(overrides: Partial<CatalogBook['versions'][number]> = {}): CatalogBook['versions'][number] {
    return {
      id: 'lbv1', libraryBookId: 'lb1', bookVersionId: 'v1', kind: 'personal', status: 'published',
      name: '', title: null, author: null, description: null, coverKey: null,
      inherited: { title: 'Work Title', authors: ['Work Author'], description: 'Work description', bookmeta: { publisher: 'Work Press', series: 'Work Series', seriesIndex: 1 } },
      effective: {
        title: 'City Book', author: 'Someone', description: 'A tale', coverKey: null,
        bookmeta: { publisher: 'Pub House', series: 'Trilogy', seriesIndex: 2 },
        fileName: 'city-book.txt',
      },
      format: 'txt', size: 160900, chapterCount: 220, wordCount: 454385, guestReadable: false, pinnedAt: null, createdAt: 1, updatedAt: 1,
      ...overrides,
    }
  }

  function catalogWork(overrides: Partial<CatalogBook> = {}): CatalogBook {
    return {
      id: 'lb1', libraryId: 'lib_city', categoryPath: null, title: 'City Book', author: 'Someone',
      authors: ['Someone'],
      description: 'A tale', coverKey: null, hidden: false, effectiveHidden: false, hiddenReason: null,
      meta: {},
      tags: ['classic'],
      versions: [catalogVersion()], createdAt: 1710000000000, updatedAt: 1710000000000, ...overrides,
    }
  }

  function renderWorkDialog(target: CatalogBook, { canManage = false, canCollect = true, canContribute = false } = {}) {
    const onClose = vi.fn()
    const rendered = render(
      <BookDetailDialog
        book={null}
        work={{ work: target, library: cityLibrary, canManage, canCollect, canContribute }}
        onClose={onClose}
        onDelete={vi.fn()}
      />,
      { wrapper },
    )
    return { onClose, container: rendered.container }
  }

  /** Picks a version from the dialog-title menu, the only version switch. */
  function selectVersion(name: string | RegExp) {
    fireEvent.click(screen.getByRole('button', { name: '版本' }))
    fireEvent.click(screen.getByRole('menuitemradio', { name }))
  }


  it('uses refreshed detail when the work has left the current catalog filter', () => {
    const old = catalogWork({ categoryPath: ['old'] })
    queriedWork = {
      ...old,
      title: 'Moved work',
      categoryPath: ['New root', 'Moved'],
      versions: [catalogVersion({ effective: { ...catalogVersion().effective, title: 'Moved work' } })],
    }
    sharedCategories = [
      { id: 'root', name: 'New root', path: ['New root'], parentId: null } as Category,
      { id: 'child', name: 'Moved', path: ['New root', 'Moved'], parentId: 'root' } as Category,
    ]
    renderWorkDialog(old)
    expect(screen.getByRole('heading', { name: 'Moved work' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'New root / Moved' })).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'City Book' })).toBeNull()
  })

  it('shows category before shared tags and filters within the current library', () => {
    sharedCategories = [{ id: '["Fiction"]', libraryId: 'lib_city', userId: 'u2', name: 'Fiction', path: ['Fiction'], parentId: null, sortOrder: 0, pinned: false, hidden: false, createdAt: 1, updatedAt: 1, bookCount: 1 }]
    const { onClose } = renderWorkDialog(catalogWork({ categoryPath: ['Fiction'] }))
    const category = screen.getByRole('button', { name: 'Fiction' })
    const tag = screen.getByRole('button', { name: 'classic' })
    expect(category.compareDocumentPosition(tag) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(screen.queryByText('City', { exact: true })).toBeNull()
    fireEvent.click(category)
    expect(onClose).toHaveBeenCalled()
    expect(navigateMock).toHaveBeenCalledWith({ to: '/', search: { libraryId: 'lib_city', shelf: undefined, tag: undefined, category: '["Fiction"]', categoryScope: 'subtree' } })
    fireEvent.click(tag)
    expect(navigateMock).toHaveBeenLastCalledWith({ to: '/', search: { libraryId: 'lib_city', tag: 'classic' } })
    expect(updateCatalogBookMutate).not.toHaveBeenCalled()
  })

  it('files the work from a right-click on its category chip for a manager', async () => {
    sharedCategories = [
      { id: '["Fiction"]', libraryId: 'lib_city', userId: 'u2', name: 'Fiction', path: ['Fiction'], parentId: null, sortOrder: 0, pinned: false, hidden: false, createdAt: 1, updatedAt: 1, bookCount: 1 },
      { id: '["Nonfiction"]', libraryId: 'lib_city', userId: 'u2', name: 'Nonfiction', path: ['Nonfiction'], parentId: null, sortOrder: 1, pinned: false, hidden: false, createdAt: 1, updatedAt: 1, bookCount: 0 },
    ]
    renderWorkDialog(catalogWork({ categoryPath: ['Fiction'] }), { canManage: true })

    fireEvent.contextMenu(screen.getByRole('button', { name: 'Fiction' }))
    fireEvent.click(screen.getByRole('radio', { name: 'Nonfiction' }))

    await waitFor(() => expect(updateCatalogBookMutate).toHaveBeenCalledWith({ libraryId: 'lib_city', libraryBookId: 'lb1', patch: { categoryPath: ['Nonfiction'] } }))
    expect(navigateMock).not.toHaveBeenCalled()
  })

  it('offers no category quick edit to a reader', () => {
    sharedCategories = [
      { id: '["Fiction"]', libraryId: 'lib_city', userId: 'u2', name: 'Fiction', path: ['Fiction'], parentId: null, sortOrder: 0, pinned: false, hidden: false, createdAt: 1, updatedAt: 1, bookCount: 1 },
    ]
    renderWorkDialog(catalogWork({ categoryPath: ['Fiction'] }))

    fireEvent.contextMenu(screen.getByRole('button', { name: 'Fiction' }))

    expect(screen.queryByRole('radio')).toBeNull()
  })

  it.each(['loading', 'error', 'missing'])('never labels an unresolved category as uncategorized (%s)', (state) => {
    categoriesPending = state === 'loading'
    categoriesError = state === 'error'
    sharedCategories = state === 'error' ? [{ id: '["Stale"]', name: 'Stale', path: ['Stale'] } as Category] : []
    renderWorkDialog(catalogWork({ categoryPath: [] }))
    expect(screen.queryByRole('button', { name: '未分类' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Stale' })).toBeNull()
    expect(screen.getByText(state === 'loading' ? '分类' : '分类信息暂不可用')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'classic' })).toBeInTheDocument()
  })


  it('edits only the selected shared version metadata and preserves raw overrides', async () => {
    const version = catalogVersion({ id: 'lbv2', name: 'Second Edition', bookVersionId: 'v2', meta: { rights: 'Keep', language: null } })
    renderWorkDialog(catalogWork({ defaultVersionLinkId: 'lbv2', versions: [catalogVersion(), version] }), { canManage: true })
    fireEvent.click(screen.getByRole('button', { name: '版本' }))
    fireEvent.click(screen.getByRole('menuitemradio', { name: /Second Edition/ }))
    fireEvent.contextMenu(screen.getByText('Pub House'))
    fireEvent.change(screen.getByRole('textbox', { name: '出版商' }), { target: { value: 'New Pub' } })
    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(updateCatalogVersionMutate).toHaveBeenCalledWith({ libraryId: 'lib_city', libraryBookId: 'lb1', versionLinkId: 'lbv2', patch: { meta: { rights: 'Keep', language: null, publisher: 'New Pub' } } }))
    expect(updateCatalogBookMutate).not.toHaveBeenCalled()
    expect(updateBookMutateAsync).not.toHaveBeenCalled()
  })

  it('writes an explicit null mask when a publication field is cleared, with no inherit action', async () => {
    renderWorkDialog(catalogWork({ versions: [catalogVersion({ meta: { publisher: 'Override', rights: 'Keep' } })] }), { canManage: true })
    fireEvent.contextMenu(screen.getByText('Pub House'))
    expect(screen.queryByRole('button', { name: '恢复跟随' })).not.toBeInTheDocument()
    fireEvent.change(screen.getByRole('textbox', { name: '出版商' }), { target: { value: '' } })
    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(updateCatalogVersionMutate).toHaveBeenCalledWith({ libraryId: 'lib_city', libraryBookId: 'lb1', versionLinkId: 'lbv1', patch: { meta: { publisher: null, rights: 'Keep' } } }))
  })


  it('clears series and index together with explicit null masks while preserving other keys', async () => {
    renderWorkDialog(catalogWork({ versions: [catalogVersion({ meta: { series: 'Override', seriesIndex: 0, publisher: null, rights: 'Keep' } })] }), { canManage: true })
    fireEvent.contextMenu(screen.getByRole('button', { name: 'Trilogy #2' }))
    expect(screen.queryByRole('button', { name: '恢复跟随' })).not.toBeInTheDocument()
    fireEvent.change(screen.getByRole('textbox', { name: '系列' }), { target: { value: '' } })
    fireEvent.change(screen.getByRole('textbox', { name: '系列编号' }), { target: { value: '' } })
    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(updateCatalogVersionMutate).toHaveBeenCalledWith({
      libraryId: 'lib_city', libraryBookId: 'lb1', versionLinkId: 'lbv1',
      patch: { meta: { series: null, seriesIndex: null, publisher: null, rights: 'Keep' } },
    }))
  })

  it('blocks shared cover tools during writes', () => {
    quickEditPending = true
    const version = catalogVersion({ coverKey: 'version-cover', effective: { ...catalogVersion().effective, coverKey: 'version-cover' } })
    renderWorkDialog(catalogWork({ versions: [version] }), { canManage: true })
    fireEvent.contextMenu(screen.getByRole('img', { name: 'City Book' }))
    expect(screen.getByRole('button', { name: '更换封面' })).toBeDisabled()
    expect(screen.getByRole('button', { name: '移除版本封面' })).toBeDisabled()
    fireEvent.click(screen.getByRole('button', { name: '移除版本封面' }))
    expect(removeVersionCoverMutate).not.toHaveBeenCalled()
  })

  it('retains a failed shared edit draft for retry', async () => {
    updateCatalogVersionMutate.mockRejectedValueOnce(new Error('Offline'))
    renderWorkDialog(catalogWork(), { canManage: true })
    fireEvent.contextMenu(screen.getByRole('heading', { name: 'City Book' }))
    fireEvent.change(screen.getByRole('textbox', { name: '书名' }), { target: { value: 'Retry Title' } })
    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(updateCatalogVersionMutate).toHaveBeenCalledTimes(1))
    expect(screen.getByRole('textbox', { name: '书名' })).toHaveValue('Retry Title')
    expect(screen.getByRole('heading', { name: 'City Book' })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '修改书名' })).toBeNull())
  })

  it('shows a TXT version cover, preserves its image and uploads/removes only the version override', () => {
    const version = catalogVersion({ coverKey: 'version-cover', effective: { ...catalogVersion().effective, coverKey: 'version-cover' } })
    renderWorkDialog(catalogWork({ versions: [version] }), { canManage: true })
    const image = screen.getByRole('img', { name: 'City Book' })
    fireEvent.load(image)
    fireEvent.contextMenu(image)
    expect(screen.queryByRole('button', { name: '封面配色' })).toBeNull()
    const file = new File(['cover'], 'cover.png', { type: 'image/png' })
    fireEvent.change(document.querySelector('input[type="file"]')!, { target: { files: [file] } })
    expect(uploadVersionCoverMutate).toHaveBeenCalledWith(expect.objectContaining({ libraryId: 'lib_city', libraryBookId: 'lb1', versionLinkId: 'lbv1', file }), expect.any(Object))
    fireEvent.click(screen.getByRole('button', { name: '移除版本封面' }))
    expect(removeVersionCoverMutate).toHaveBeenCalledWith(expect.objectContaining({ versionLinkId: 'lbv1' }), expect.any(Object))
    fireEvent.pointerDown(screen.getByRole('heading', { name: 'City Book' }))
    expect(screen.getByRole('img', { name: 'City Book' })).toBe(image)
    expect(removeCoverMutate).not.toHaveBeenCalled()
  })

  it('does not offer removal of inherited artwork', () => {
    const version = catalogVersion({ effective: { ...catalogVersion().effective, coverKey: 'work-cover' } })
    renderWorkDialog(catalogWork({ coverKey: 'work-cover', versions: [version] }), { canManage: true })
    fireEvent.contextMenu(screen.getByRole('img', { name: 'City Book' }))
    expect(screen.getByRole('button', { name: '更换封面' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '移除版本封面' })).toBeNull()
  })

  it.each([false, true])('rejects shortcuts for ordinary readers and contributors (%s)', (canContribute) => {
    renderWorkDialog(catalogWork({ versions: [catalogVersion({ maintainable: true })] }), { canContribute })
    fireEvent.contextMenu(screen.getByRole('heading', { name: 'City Book' }))
    fireEvent.contextMenu(screen.getByText('Pub House'))
    expect(screen.queryByRole('dialog', { name: /修改/ })).toBeNull()
    expect(screen.queryByRole('button', { name: '更换封面' })).toBeNull()
    expect(updateCatalogVersionMutate).not.toHaveBeenCalled()
  })

  it('hides content edits from a contributor on a version they did not upload', () => {
    // canContribute is a library-level right; the per-version `maintainable`
    // flag is what the server actually gates on, and it says no here.
    renderWorkDialog(catalogWork({ versions: [catalogVersion({ maintainable: false })] }), { canContribute: true })
    expect(screen.queryByRole('button', { name: '追加内容' })).toBeNull()
    expect(screen.queryByRole('button', { name: '更换目录规则' })).toBeNull()
    // Uploading a version for the work is still theirs to do, from the
    // overflow menu.
    fireEvent.click(screen.getByRole('button', { name: '更多操作' }))
    expect(screen.getByRole('button', { name: '上传新版本' })).toBeInTheDocument()
  })

  it('offers the content editor to a contributor on a version they uploaded', () => {
    renderWorkDialog(catalogWork({ versions: [catalogVersion({ maintainable: true })] }), { canContribute: true })
    // Content editing stays in the overflow menu rather than adding a second
    // pair of maintenance buttons to the action row.
    fireEvent.click(screen.getByRole('button', { name: '更多操作' }))
    expect(screen.getByRole('button', { name: '编辑内容' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '追加内容' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '更换目录规则' })).not.toBeInTheDocument()
  })

  it('offers delete to a contributor on their own version only', () => {
    const work = catalogWork({ versions: [catalogVersion({ id: 'lbv1', maintainable: true }), catalogVersion({ id: 'lbv2', maintainable: false })] })
    renderWorkDialog(work, { canContribute: true })
    expect(screen.getByRole('button', { name: '删除' })).toBeInTheDocument()
  })

  it('hides delete from a contributor who maintains nothing on this work', () => {
    renderWorkDialog(catalogWork({ versions: [catalogVersion({ maintainable: false })] }), { canContribute: true })
    expect(screen.queryByRole('button', { name: '删除' })).toBeNull()
  })

  it('manages through the hide toggle and delete', () => {
    // A one-version work reads its control as a work-level switch, so hiding it
    // needs no confirmation: the version layer is never written.
    renderWorkDialog(catalogWork(), { canManage: true })
    fireEvent.click(screen.getByRole('button', { name: '隐藏作品' }))
    expect(updateCatalogBookMutate).toHaveBeenCalledWith(
      expect.objectContaining({ libraryId: 'lib_city', libraryBookId: 'lb1', patch: { hidden: true } }),
      expect.anything(),
    )
    cleanup()

    // Deleting the last version removes the whole work: confirmed.
    renderWorkDialog(catalogWork(), { canManage: true })
    fireEvent.click(screen.getByLabelText('删除'))
    expect(deleteCatalogVersionMutate).not.toHaveBeenCalled()
    const deleteDialog = screen.getByRole('alertdialog')
    expect(within(deleteDialog).getByText(/将整体移入回收站/)).toBeInTheDocument()
    fireEvent.click(within(deleteDialog).getByRole('button', { name: '删除' }))
    expect(deleteCatalogVersionMutate).toHaveBeenCalledWith({ libraryId: 'lib_city', libraryBookId: 'lb1', versionLinkId: 'lbv1' })
  })

  it('confirms before hiding the last published version of a many-version work', () => {
    // The other version is already hidden, so hiding this one leaves the work
    // with no published version and breaks every collected B at once.
    renderWorkDialog(catalogWork({
      versions: [catalogVersion(), catalogVersion({ id: 'lbv2', bookVersionId: 'v2', status: 'unlisted' })],
    }), { canManage: true })

    fireEvent.click(screen.getByRole('button', { name: '隐藏此版本' }))
    expect(updateCatalogVersionMutate).not.toHaveBeenCalled()
    const unlistDialog = screen.getByRole('alertdialog')
    expect(within(unlistDialog).getByText(/隐藏后，已收藏的成员将无法继续阅读/)).toBeInTheDocument()
    fireEvent.click(within(unlistDialog).getByRole('button', { name: '隐藏' }))
    expect(updateCatalogVersionMutate).toHaveBeenCalledWith(
      expect.objectContaining({
        libraryId: 'lib_city', libraryBookId: 'lb1', versionLinkId: 'lbv1', patch: { status: 'unlisted' },
      }),
      expect.anything(),
    )
    // With several versions the control is a version control, not a work one.
    expect(updateCatalogBookMutate).not.toHaveBeenCalled()
  })

  it('shows a directly hidden one-version work as hidden, and only for managers', () => {
    renderWorkDialog(catalogWork({ hidden: true, effectiveHidden: true }), { canManage: true })
    expect(screen.getByRole('button', { name: '显示作品' })).toBeInTheDocument()
    cleanup()
    renderWorkDialog(catalogWork({ hidden: true, effectiveHidden: true }))
    expect(screen.queryByRole('button', { name: '显示作品' })).not.toBeInTheDocument()
  })

  it('switches the visible version from the tabs and acts on it', () => {
    renderWorkDialog(catalogWork({
      versions: [
        catalogVersion({ name: '初版' }),
        catalogVersion({ id: 'lbv2', bookVersionId: 'v2', name: '修订版', effective: { title: 'City Book 修订版', author: 'Someone', description: '', coverKey: null, bookmeta: {}, fileName: null } }),
      ],
    }), { canManage: true })

    // Header follows the first version until another tab is picked.
    expect(screen.getByRole('heading', { name: 'City Book' })).toBeInTheDocument()
    selectVersion(/修订版/)
    expect(screen.getByRole('heading', { name: 'City Book 修订版' })).toBeInTheDocument()

    // Manager delete presets the visible version.
    fireEvent.click(screen.getByLabelText('删除'))
    const dialog = screen.getByRole('alertdialog')
    const boxes = within(dialog).getAllByRole('checkbox') as HTMLInputElement[]
    expect(boxes).toHaveLength(2)
    expect(boxes[1]!.checked).toBe(true)
    expect(boxes[0]!.checked).toBe(false)
  })

  it('downloads the selected shared version with its effective title and version label', async () => {
    renderWorkDialog(catalogWork({ versions: [catalogVersion({ name: '初版' }),
      catalogVersion({ id: 'lbv2', bookVersionId: 'v2', name: '修订版', format: 'epub', effective: { title: '修订书名', author: 'Someone', description: '', coverKey: null, bookmeta: {}, fileName: null } }),
    ] }), { canManage: true })
    selectVersion(/修订版/)
    fireEvent.click(screen.getByRole('button', { name: '下载' }))
    const dialog = within(screen.getByRole('dialog', { name: /^下载《/ }))
    expect(dialog.getByRole('heading', { name: '下载《修订书名》' })).toBeInTheDocument()
    expect(dialog.getByText('修订版')).toBeInTheDocument()
    fireEvent.click(dialog.getByRole('button', { name: '下载' }))
    await waitFor(() => expect(prepareBookFile).toHaveBeenCalledWith(
      { id: 'v2', title: '修订书名', sourceFormat: 'epub', format: 'epub', edited: false },
      expect.any(AbortSignal),
      expect.any(Function),
    ))
    await waitFor(() => expect(screen.queryByRole('dialog', { name: /^下载《/ })).not.toBeInTheDocument())
  })

  it('opens the work editor for managers only', () => {
    renderWorkDialog(catalogWork(), { canManage: true })
    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    expect(screen.getByRole('textbox', { name: '书名' })).toHaveValue('City Book')
    expect(screen.queryByRole('button', { name: '作品信息' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /版本 1/ })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '版本' })).not.toBeInTheDocument()
    cleanup()

    renderWorkDialog(catalogWork())
    expect(screen.queryByRole('button', { name: '编辑' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '上传新版本' })).not.toBeInTheDocument()
  })

  it('locks reading and download on a hidden version for members', () => {
    renderWorkDialog(catalogWork({ versions: [catalogVersion({ status: 'unlisted' })] }), { canManage: false })

    expect(screen.getByRole('button', { name: '开始阅读' })).toBeDisabled()
    expect(screen.queryByLabelText('下载')).toBeNull()
  })

  it('keeps a hidden version readable and collectable for managers', () => {
    renderWorkDialog(catalogWork({ versions: [catalogVersion({ status: 'unlisted' })] }), { canManage: true })

    // Hiding is a member-facing switch; the curator keeps full access.
    expect(screen.getByRole('button', { name: '开始阅读' })).not.toBeDisabled()
    expect(screen.getByLabelText('下载')).toBeInTheDocument()
  })

  it('shows a one-version work whose only version was unlisted by publishing it', async () => {
    // The lone version can still be unlisted (unlist it while a sibling existed,
    // then delete the sibling), and the work flag was never set. Showing the
    // work must therefore republish the version instead of writing the flag.
    renderWorkDialog(catalogWork({ versions: [catalogVersion({ status: 'unlisted' })] }), { canManage: true })

    fireEvent.click(screen.getByRole('button', { name: '显示作品' }))

    await waitFor(() => expect(updateCatalogVersionMutate).toHaveBeenCalledWith(
      expect.objectContaining({ libraryBookId: 'lb1', versionLinkId: 'lbv1', patch: { status: 'published' } }),
    ))
    expect(updateCatalogBookMutate).not.toHaveBeenCalled()
  })

  it('clears both hiding layers when showing a one-version work hidden twice', async () => {
    renderWorkDialog(catalogWork({
      hidden: true,
      effectiveHidden: true,
      versions: [catalogVersion({ status: 'unlisted' })],
    }), { canManage: true })

    fireEvent.click(screen.getByRole('button', { name: '显示作品' }))

    await waitFor(() => expect(updateCatalogBookMutate).toHaveBeenCalledWith(
      expect.objectContaining({ libraryBookId: 'lb1', patch: { hidden: false } }),
    ))
    expect(updateCatalogVersionMutate).toHaveBeenCalledWith(
      expect.objectContaining({ versionLinkId: 'lbv1', patch: { status: 'published' } }),
    )
  })
})
