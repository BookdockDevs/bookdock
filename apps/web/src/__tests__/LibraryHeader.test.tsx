import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import LibraryHeader from '../features/library/components/LibraryHeader'

// The header's ViewMenu reads and persists library preferences through these
// hooks; stub them so the test tree needs no QueryClient.
vi.mock('../features/library/hooks', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../features/library/hooks')>()
  return {
    ...actual,
    useUpdateLibraryPrefs: () => ({ mutate: vi.fn() }),
    useLibraryPrefs: () => ({ gridCardFields: ['title', 'author', 'progress'] }),
  }
})

vi.mock('@/hooks/useTranslation', () => ({
  useTranslation: () => (key: string, options?: Record<string, unknown>) => {
    if (options && typeof options === 'object') {
      return `${key} ${JSON.stringify(options)}`
    }
    return key
  },
}))

// The header's ViewMenu resolves the hidden-content flag through this hook,
// which needs a QueryClient when bound to a catalog context; the header test
// exercises the view surface, not the vault preference.
vi.mock('@/features/reading-data/useCatalogRevealHidden', () => ({
  useCatalogRevealHidden: () => ({ revealHidden: false, toggle: vi.fn() }),
}))

const navSearch = vi.fn()

beforeEach(() => {
  vi.clearAllMocks()
})

function renderHeader(overrides = {}) {
  return render(
    <LibraryHeader
      navSearch={navSearch}
      view="grid"
      query=""
      sortBy="createdAt"
      sortOrder="desc"
      format={null}
      readStatus={null}
      onUploadClick={vi.fn()}
      {...overrides}
    />,
  )
}

describe('LibraryHeader', () => {

  it('submits search input only on Enter', async () => {
    renderHeader()
    fireEvent.change(screen.getByPlaceholderText('library.searchPlaceholder'), { target: { value: 'dune' } })
    expect(navSearch).not.toHaveBeenCalled()
    fireEvent.keyDown(screen.getByPlaceholderText('library.searchPlaceholder'), { key: 'Enter' })
    await waitFor(() => expect(navSearch).toHaveBeenCalledWith({ q: 'dune' }))
  })

  it('reflects external query changes in the input', () => {
    const { rerender } = renderHeader()
    rerender(
      <LibraryHeader
        navSearch={navSearch}
        view="grid"
        query="dune"
        sortBy="createdAt"
        sortOrder="desc"
        format={null}
        readStatus={null}
        onUploadClick={vi.fn()}
      />,
    )
    expect(screen.getByPlaceholderText('library.searchPlaceholder')).toHaveValue('dune')
  })

  it('falls back to local add button when server upload is disabled', () => {
    const onAddClick = vi.fn()
    renderHeader({ onAddClick, defaultAddDestination: 'server', serverUploadDisabled: true })
    screen.getByText('localLibrary.add').click()
    expect(onAddClick).toHaveBeenCalledWith('local')
  })

  it('trash mode hides library search/filter controls but keeps select mode', () => {
    renderHeader({ trash: true, trashCount: 3, onToggleSelectMode: vi.fn(), onEmptyTrash: vi.fn() })
    expect(screen.queryByPlaceholderText('library.searchPlaceholder')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'library.selectMode' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'library.emptyTrash' })).toBeInTheDocument()
  })

  it('shows and handles the temporary metadata-filter reset action', () => {
    const onResetMetadataFilter = vi.fn()
    renderHeader({ title: '作者：Author', onResetMetadataFilter })

    const resetButton = screen.getByRole('button', { name: 'library.resetFilter' })
    fireEvent.click(resetButton)

    expect(onResetMetadataFilter).toHaveBeenCalledOnce()
  })
})
vi.mock('@/features/notifications/components/NotificationBell', () => ({ default: () => null }))
