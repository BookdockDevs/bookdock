import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import type { ReactElement, ReactNode } from 'react'
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render as testingRender, screen, fireEvent } from '@testing-library/react'

import i18n from '../i18n/i18n'
import { useUiStore } from '@/stores/ui.store'
import { useAuthStore } from '@/stores/auth.store'
import ViewMenu from '../features/library/components/ViewMenu'

const queryClients = new Set<QueryClient>()
function render(ui: ReactElement) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  queryClients.add(client)
  return testingRender(ui, { wrapper: ({ children }: { children: ReactNode }) => <QueryClientProvider client={client}>{children}</QueryClientProvider> })
}
afterEach(() => { for (const client of queryClients) client.clear(); queryClients.clear() })

const libraryPrefsMutate = vi.fn()
let libraryPrefs: { gridCardFields?: Array<'title' | 'author' | 'progress'> } = {}
vi.mock('../features/library/hooks', () => ({
  useUpdateLibraryPrefs: () => ({ mutate: libraryPrefsMutate }),
  useLibraryPrefs: () => libraryPrefs,
}))

function renderMenu(props: Partial<Parameters<typeof ViewMenu>[0]> = {}) {
  const navSearch = vi.fn()
  render(
    <ViewMenu
      navSearch={navSearch}
      view="grid"
      sortBy="createdAt"
      sortOrder="desc"
      format={null}
      readStatus={null}
      {...props}
    />,
  )
  fireEvent.click(screen.getByRole('button', { name: '视图菜单' }))
  return navSearch
}

beforeEach(async () => {
  localStorage.clear()
  libraryPrefs = { gridCardFields: ['title', 'author', 'progress'] }
  useUiStore.setState({ libraryPageSize: 24, coverFit: 'crop', coverRatio: '2:3', sortBy: 'createdAt', sortOrder: 'desc', listInfoItems: ['progress'] })
  await i18n.changeLanguage('zh-CN')
})

describe('ViewMenu sort chips', () => {

  it('persists the default sort to server settings for signed-in users', () => {
    // Signed-in users write the N-06 bookSort preference server-side instead
    // of the device-local ui.store layer.
    useAuthStore.setState({ user: { id: 'u1', username: 'tester', role: 'member' } })
    try {
      const navSearch = renderMenu()

      fireEvent.click(screen.getByRole('button', { name: '书名' }))
      expect(libraryPrefsMutate).toHaveBeenCalledWith({ bookSort: { field: 'title', dir: 'asc' } })
      expect(navSearch).toHaveBeenCalledWith({ sortBy: 'title', sortOrder: 'asc' })
      expect(useUiStore.getState().sortBy).toBe('createdAt')
    } finally {
      useAuthStore.setState({ user: null })
    }
  })
})

describe('ViewMenu cover and card field prefs', () => {

  it('maps legacy full-fit settings and saves each display mode through the synced fields', () => {
    useUiStore.setState({ coverFit: 'full', coverRatio: '3:4' })
    renderMenu({ defaultTab: 'viewLayout' })

    const full = screen.getByRole('button', { name: '完整显示', pressed: true })
    const crop23 = screen.getByRole('button', { name: '2:3 裁剪', pressed: false })
    const crop34 = screen.getByRole('button', { name: '3:4 裁剪', pressed: false })

    fireEvent.click(crop34)
    expect(crop34).toHaveAttribute('aria-pressed', 'true')
    expect(useUiStore.getState()).toMatchObject({ coverFit: 'crop', coverRatio: '3:4' })

    fireEvent.click(crop23)
    expect(crop23).toHaveAttribute('aria-pressed', 'true')
    expect(useUiStore.getState()).toMatchObject({ coverFit: 'crop', coverRatio: '2:3' })

    fireEvent.click(full)
    expect(full).toHaveAttribute('aria-pressed', 'true')
    expect(useUiStore.getState()).toMatchObject({ coverFit: 'full', coverRatio: '2:3' })
  })

  it('sends the card field set to the server so it follows the user', () => {
    renderMenu({ defaultTab: 'viewLayout' })

    fireEvent.click(screen.getByRole('button', { name: '进度' }))
    expect(libraryPrefsMutate).toHaveBeenCalledWith({ gridCardFields: ['title', 'author'] })
    expect(localStorage.getItem('bd-grid-card-fields')).toBeNull()
  })
})

describe('ViewMenu hidden-content reveal', () => {
  function signIn() {
    useAuthStore.getState().setAuth({ id: 'u1', username: 'tester', role: 'member' })
  }

  it('toggles the reveal flag for signed-in private libraries', () => {
    signIn()
    try {
      useUiStore.setState({ revealHidden: false })
      renderMenu()

      const toggle = screen.getByRole('switch', { name: '显示隐藏内容' })
      expect(toggle).toHaveAttribute('aria-checked', 'false')
      fireEvent.click(toggle)
      expect(useUiStore.getState().revealHidden).toBe(true)
      expect(toggle).toHaveAttribute('aria-checked', 'true')
    } finally {
      useAuthStore.setState({ user: null })
      useUiStore.setState({ revealHidden: false })
    }
  })

  it('hides the switch for guests, shared libraries and trash', () => {
    renderMenu()
    expect(screen.queryByRole('switch', { name: '显示隐藏内容' })).toBeNull()
  })
})


describe('ViewMenu category scope', () => {

  it('enables subtree scope and keeps scope out of filter reset', () => {
    const navigate = renderMenu({ catalogMode: true, canSwitchCategoryScope: true, categoryScope: 'direct', format: 'epub' })
    const toggle = screen.getByRole('switch', { name: '包含子分类' })
    expect(toggle).toHaveAttribute('aria-checked', 'false')
    fireEvent.click(toggle)
    expect(navigate).toHaveBeenLastCalledWith({ categoryScope: 'subtree' })
    fireEvent.click(screen.getByText(i18n.t('library.resetFilter')))
    expect(navigate).toHaveBeenLastCalledWith({ format: undefined, status: undefined, source: undefined })
  })
})

describe('ViewMenu source filter', () => {
  it('shows source filter only for signed-in non-catalog views including trash', () => {
    useAuthStore.setState({ user: { id: 'u1', username: 'tester', role: 'member' } })
    try {
      const navSearch = renderMenu({ source: 'local' })
      expect(screen.getByText('来源')).toBeInTheDocument()
      expect(screen.getByRole('button', { name: '本机' })).toHaveAttribute('aria-pressed', 'true')
      fireEvent.click(screen.getByRole('button', { name: '服务器' }))
      expect(navSearch).toHaveBeenLastCalledWith({ source: 'server' })
      fireEvent.click(screen.getByText(i18n.t('library.resetFilter')))
      expect(navSearch).toHaveBeenLastCalledWith({ format: undefined, status: undefined, source: undefined })
    } finally {
      useAuthStore.setState({ user: null })
    }
  })

  it('keeps source filter available in signed-in trash and hides it for guests or shared catalogs', () => {
    useAuthStore.setState({ user: { id: 'u1', username: 'tester', role: 'member' } })
    try {
      const props = { navSearch: vi.fn(), view: 'grid', sortBy: 'deletedAt', sortOrder: 'desc', format: null, readStatus: null }
      const { rerender } = render(<ViewMenu {...props} trash />)
      fireEvent.click(screen.getByRole('button', { name: '视图菜单' }))
      expect(screen.getByRole('button', { name: '本机' })).toBeInTheDocument()

      rerender(<ViewMenu {...props} catalogMode />)
      expect(screen.queryByText('来源')).toBeNull()

      useAuthStore.setState({ user: null })
      rerender(<ViewMenu {...props} />)
      expect(screen.queryByText('来源')).toBeNull()
    } finally {
      useAuthStore.setState({ user: null })
    }
  })
})
