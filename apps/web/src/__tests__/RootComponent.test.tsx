import { describe, it, expect, vi, beforeEach } from 'vitest'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen, waitFor } from '@testing-library/react'
import { RootComponent } from '../routes/RootComponent'
import { ApiError, apiGet } from '@/api/client'
import { INSTANCE_QUERY_KEY, ME_QUERY_KEY } from '@/features/auth/hooks'
import { readPersonalOpening } from '@/features/reading-data/remote-reader-opening'
import { readerRepository } from '@/features/reading-data/reader-repository'
import { writeStoredSettings } from '@/lib/settings-cache'
import { useAuthStore } from '@/stores/auth.store'
import type { InstanceInfoRes, SettingsRes } from '@bookdock/shared'

const navigateMock = vi.fn()
let currentPath = '/'

vi.mock('@tanstack/react-router', () => ({
  useNavigate: () => navigateMock,
  useLocation: () => ({ pathname: currentPath }),
  Outlet: () => <div data-testid="outlet" />,
}))

vi.mock('@/api/client', async (importOriginal) => ({
  ...await importOriginal<typeof import('@/api/client')>(),
  apiGet: vi.fn(),
}))

vi.mock('@/features/reading-data/remote-reader-opening', async (importOriginal) => ({
  ...await importOriginal<typeof import('@/features/reading-data/remote-reader-opening')>(),
  readPersonalOpening: vi.fn(),
}))
vi.mock('@/features/reading-data/reader-repository', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/features/reading-data/reader-repository')>()
  vi.spyOn(actual.readerRepository, 'resolveBookIsLocal')
  return actual
})

function mockApi({ instance, me }: { instance: InstanceInfoRes; me?: { id: string; username: string; role: string; guest?: false } | { user: null; guest: true } }) {
  ;(apiGet as ReturnType<typeof vi.fn>).mockImplementation((path: string) => {
    if (path === '/auth/instance') return Promise.resolve({ data: instance })
    if (path === '/auth/me') {
      return me ? Promise.resolve({ data: me }) : Promise.reject(new Error('unauthorized'))
    }
    return Promise.reject(new Error(`unexpected ${path}`))
  })
}

function renderRoot(queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })) {
  return render(
    <QueryClientProvider client={queryClient}>
      <RootComponent />
    </QueryClientProvider>,
  )
}

const INITIALIZED: InstanceInfoRes = {
  initialized: true,
  registrationMode: 'closed',
  allowRegistration: false,
  allowGuestAccess: false,
  uploadMaxBytes: 104857600,
  allowUserCreateLibrary: true,
  allowUserUpload: true,
}

describe('RootComponent guard', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    currentPath = '/'
    localStorage.removeItem('bd-instance-guest-allowed')
    vi.mocked(readerRepository.resolveBookIsLocal).mockResolvedValue(false)
    useAuthStore.getState().clearAuth()
  })

  it('starts a restored account’s default shelf from one authorized catalog response', async () => {
    const user = { id: 'reader', username: 'Reader', role: 'member', avatarKey: null }
    useAuthStore.getState().setAuth(user)
    const get = vi.mocked(apiGet)
    get.mockImplementation(async (path) => {
      if (!path.startsWith('/catalog/home?')) throw new Error(`Unexpected request: ${path}`)
      const query = new URLSearchParams(path.split('?')[1])
      return { data: {
        instance: INITIALIZED, session: { ...user, guest: false }, settings: {},
        libraries: [], shelves: [], categories: [], tags: [], recent: [],
        visibleCategories: [], visibleTags: [], showHidden: false,
        sort: { field: 'createdAt', dir: 'desc' },
        books: { data: [], page: 1, pageSize: Number(query.get('pageSize')), total: 0 },
      } } as never
    })
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    renderRoot(client)
    await screen.findByTestId('outlet')
    expect(get.mock.calls.map(([path]) => path)).toEqual([expect.stringContaining('/catalog/home?expectedUserId=reader')])
    expect(client.getQueryData(ME_QUERY_KEY)).toMatchObject({ data: { id: 'reader' } })
  })

  it('mounts a cached reader during the cold probes and closes it on confirmed denial', async () => {
    currentPath = '/books/book-1'
    useAuthStore.getState().setAuth({ id: 'reader', username: 'Reader', role: 'member' })
    writeStoredSettings({} as SettingsRes, 'reader')
    vi.mocked(readPersonalOpening).mockResolvedValueOnce({} as NonNullable<Awaited<ReturnType<typeof readPersonalOpening>>>)
    let deny!: (error: Error) => void
    vi.mocked(apiGet).mockImplementation((path) => {
      if (path === '/auth/me') return new Promise((_resolve, reject) => { deny = reject })
      return new Promise(() => {})
    })
    renderRoot()
    expect(await screen.findByTestId('outlet')).toBeInTheDocument()
    expect(readPersonalOpening).toHaveBeenCalledWith('book-1', 'reader')
    await act(async () => { deny(new ApiError('FORBIDDEN', 'Denied', undefined, 403)) })
    await waitFor(() => expect(screen.queryByTestId('outlet')).not.toBeInTheDocument())
    expect(useAuthStore.getState().user).toBeNull()
  })

  it('redirects to /setup when the instance is not initialized', async () => {
    mockApi({ instance: { ...INITIALIZED, initialized: false } })
    renderRoot()
    await waitFor(() => {
      expect(navigateMock).toHaveBeenCalledWith({ to: '/setup' })
    })
  })

  it('redirects to /setup when not initialized even if guest access is on', async () => {
    mockApi({ instance: { ...INITIALIZED, initialized: false, allowGuestAccess: true } })
    renderRoot()
    await waitFor(() => {
      expect(navigateMock).toHaveBeenCalledWith({ to: '/setup' })
    })
  })

  it('keeps anonymous identity null and passes through', async () => {
    const me = { user: null, guest: true as const }
    mockApi({ instance: { ...INITIALIZED, allowGuestAccess: true }, me })
    renderRoot()
    await waitFor(() => {
      expect(screen.getByTestId('outlet')).toBeInTheDocument()
    })
    expect(useAuthStore.getState().user).toBeNull()
    expect(navigateMock).not.toHaveBeenCalledWith({ to: '/login' })
  })

  it('redirects to /login when there is no session and guest access is off', async () => {
    currentPath = '/profile'
    mockApi({ instance: INITIALIZED })
    renderRoot()
    await waitFor(() => {
      expect(navigateMock).toHaveBeenCalledWith({ to: '/login' })
    })
    expect(screen.queryByTestId('outlet')).not.toBeInTheDocument()
  })

  it('redirects home to /login when there is no session and guest access is off', async () => {
    mockApi({ instance: INITIALIZED })
    renderRoot()
    await waitFor(() => {
      expect(navigateMock).toHaveBeenCalledWith({ to: '/login' })
    })
    expect(screen.queryByTestId('outlet')).not.toBeInTheDocument()
  })

  it('opens the home shelf for a signed-in user when the instance is unreachable', async () => {
    useAuthStore.getState().setAuth({ id: 'u1', username: 'reader', role: 'member' })
    vi.mocked(apiGet).mockRejectedValue(new Error('network down'))
    renderRoot()
    expect(await screen.findByTestId('outlet')).toBeInTheDocument()
    expect(navigateMock).not.toHaveBeenCalled()
  })

  it('opens a local book deep link for a signed-in user when instance and session fail', async () => {
    currentPath = '/books/device-1'
    useAuthStore.getState().setAuth({ id: 'u1', username: 'reader', role: 'member' })
    vi.mocked(readerRepository.resolveBookIsLocal).mockResolvedValue(true)
    vi.mocked(apiGet).mockRejectedValue(new Error('network down'))
    renderRoot()
    expect(await screen.findByTestId('outlet')).toBeInTheDocument()
    expect(navigateMock).not.toHaveBeenCalled()
  })

  it('passes through as guest when guest access is on and there is no session', async () => {
    mockApi({ instance: { ...INITIALIZED, allowGuestAccess: true } })
    renderRoot()
    await waitFor(() => {
      expect(screen.getByTestId('outlet')).toBeInTheDocument()
    })
    expect(navigateMock).not.toHaveBeenCalledWith({ to: '/login' })
    expect(useAuthStore.getState().user).toBeNull()
  })

  it('stores the session user and renders when /auth/me succeeds', async () => {
    const me = { id: 'u1', username: 'admin', role: 'owner' }
    mockApi({ instance: INITIALIZED, me })
    renderRoot()
    await waitFor(() => expect(useAuthStore.getState().user).toEqual(me))
    expect(await screen.findByTestId('outlet')).toBeInTheDocument()
    expect(navigateMock).not.toHaveBeenCalled()
  })

  it('keeps protected content hidden while revalidating a cached session', async () => {
    const me = { id: 'u1', username: 'admin', role: 'owner' }
    let resolveMe: (value: { data: typeof me }) => void = () => undefined
    const mePromise = new Promise<{ data: typeof me }>((resolve) => {
      resolveMe = resolve
    })
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    queryClient.setQueryData(INSTANCE_QUERY_KEY, { data: INITIALIZED })
    queryClient.setQueryData(ME_QUERY_KEY, { data: me })
    ;(apiGet as ReturnType<typeof vi.fn>).mockImplementation((path: string) => {
      if (path === '/auth/me') return mePromise
      return Promise.reject(new Error(`unexpected ${path}`))
    })

    renderRoot(queryClient)

    await waitFor(() => expect(apiGet).toHaveBeenCalledWith('/auth/me', expect.anything()))
    expect(screen.queryByTestId('outlet')).not.toBeInTheDocument()

    resolveMe({ data: me })
    await waitFor(() => {
      expect(screen.getByTestId('outlet')).toBeInTheDocument()
    })
  })

  it('clears stale session and user query caches after concurrent unauthorized responses', async () => {
    currentPath = '/profile'
    const me = { id: 'u1', username: 'admin', role: 'owner' }
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    queryClient.setQueryData(INSTANCE_QUERY_KEY, { data: INITIALIZED })
    queryClient.setQueryData(ME_QUERY_KEY, { data: me })
    const view = renderRoot(queryClient)

    await waitFor(() => expect(apiGet).toHaveBeenCalledWith('/auth/me', expect.anything()))
    await waitFor(() => expect(useAuthStore.getState().user).toEqual(me))
    queryClient.setQueryData(['books', 'infinite'], { pages: [], pageParams: [] })
    ;(apiGet as ReturnType<typeof vi.fn>).mockRejectedValue(new Error('unauthorized'))

    act(() => {
      window.dispatchEvent(new CustomEvent('bd:unauthorized'))
      window.dispatchEvent(new CustomEvent('bd:unauthorized'))
    })

    await waitFor(() => expect(queryClient.getQueryState(ME_QUERY_KEY)?.status).toBe('error'))
    expect(apiGet).toHaveBeenCalledTimes(2)
    expect(queryClient.getQueryData(ME_QUERY_KEY)).toBeUndefined()
    expect(queryClient.getQueryData(['books', 'infinite'])).toBeUndefined()
    expect(navigateMock).toHaveBeenCalledWith({ to: '/login', replace: true })
    expect(screen.queryByTestId('outlet')).not.toBeInTheDocument()

    currentPath = '/login'
    view.rerender(
      <QueryClientProvider client={queryClient}>
        <RootComponent />
      </QueryClientProvider>,
    )

    await waitFor(() => expect(screen.getByTestId('outlet')).toBeInTheDocument())
    expect(navigateMock).not.toHaveBeenCalledWith({ to: '/', replace: true })
  })

  it('keeps the login page reachable from a guest session', async () => {
    currentPath = '/login'
    const me = { user: null, guest: true as const }
    mockApi({ instance: { ...INITIALIZED, allowGuestAccess: true }, me })
    renderRoot()

    await waitFor(() => {
      expect(screen.getByTestId('outlet')).toBeInTheDocument()
    })
    expect(navigateMock).not.toHaveBeenCalledWith({ to: '/', replace: true })
    expect(useAuthStore.getState().user).toBeNull()
  })

  it('redirects /register to /login when registration is closed', async () => {
    currentPath = '/register'
    mockApi({ instance: INITIALIZED })
    renderRoot()
    await waitFor(() => {
      expect(navigateMock).toHaveBeenCalledWith({ to: '/login' })
    })
  })

  it('allows /register in invite registration mode even without open registration', async () => {
    currentPath = '/register'
    mockApi({ instance: { ...INITIALIZED, registrationMode: 'invite', allowRegistration: false } })
    renderRoot()

    await waitFor(() => expect(screen.getByTestId('outlet')).toBeInTheDocument())
    expect(navigateMock).not.toHaveBeenCalledWith({ to: '/login' })
  })

  it('shows a retryable error when instance information cannot be loaded', async () => {
    currentPath = '/profile'
    ;(apiGet as ReturnType<typeof vi.fn>).mockRejectedValue(new Error('server unavailable'))
    renderRoot()

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent('Unable to load instance information')
    })
    expect(screen.getByRole('button', { name: 'Retry' })).toBeInTheDocument()
    expect(screen.queryByTestId('outlet')).not.toBeInTheDocument()
  })

  it('keeps the shell mounted while the session refetches in the background', async () => {
    const me = { id: 'u1', username: 'reader', role: 'owner' }
    let release: ((value: unknown) => void) | null = null
    let calls = 0
    ;(apiGet as ReturnType<typeof vi.fn>).mockImplementation((path: string) => {
      if (path === '/auth/instance') return Promise.resolve({ data: INITIALIZED })
      if (path === '/auth/me') {
        calls += 1
        if (calls === 1) return Promise.resolve({ data: me })
        return new Promise((resolve) => { release = resolve })
      }
      return Promise.reject(new Error(`unexpected ${path}`))
    })

    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    renderRoot(client)
    await waitFor(() => expect(screen.getByTestId('outlet')).toBeInTheDocument())
    await waitFor(() => expect(useAuthStore.getState().user?.id).toBe('u1'))

    act(() => { void client.invalidateQueries({ queryKey: ME_QUERY_KEY, exact: true }) })
    await waitFor(() => expect(release).not.toBeNull())

    // A background probe must not swap the shell for the loading screen: doing so
    // unmounts the reader and makes its tool icons vanish and grow back.
    expect(screen.getByTestId('outlet')).toBeInTheDocument()
    expect(screen.queryByRole('status')).toBeNull()

    await act(async () => { release!({ data: me }) })
  })

})
