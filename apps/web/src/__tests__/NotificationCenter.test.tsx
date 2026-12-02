import { act, fireEvent, render, renderHook, screen, waitFor } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { InteractionNotification } from '@bookdock/shared'
import type { RefObject } from 'react'

import * as api from '@/api/client'
import NotificationCenter from '@/features/notifications/NotificationCenter'
import NotificationBell from '@/features/notifications/components/NotificationBell'
import NotificationDrawer from '@/features/notifications/components/NotificationDrawer'
import { useUnreadNotifications } from '@/features/notifications/hooks'
import { useReviewAction } from '@/features/reviews/hooks/useReviews'
import { useIdeaAction } from '@/features/reader/hooks/useIdeas'
import i18n from '@/i18n/i18n'
import { useAuthStore } from '@/stores/auth.store'

let search: { page: number; id?: string } = { page: 1 }
const navigate = vi.fn()
vi.mock('@tanstack/react-router', async () => ({
  ...await import('@/__tests__/mocks/router-link'),
  useSearch: () => search, useNavigate: () => navigate,
}))
vi.mock('@/api/client', () => ({ apiGet: vi.fn(), apiPut: vi.fn(), apiPost: vi.fn(), apiDelete: vi.fn() }))
vi.mock('@/features/reader/components/IdeaDetailModal', () => ({ default: () => <p>Exact interaction</p> }))
vi.mock('@/features/reviews/components/ReviewCard', () => ({ default: () => <p>Exact interaction</p> }))

const entry: InteractionNotification = {
  id: 'event', domain: 'review', event: 'reply', targetId: 'review', commentId: 'reply',
  actor: { id: 'actor', name: 'Reader', avatarKey: null }, preview: 'Visible reply',
  createdAt: Date.now(), readAt: null,
}

function wrapper() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return ({ children }: { children: React.ReactNode }) => <QueryClientProvider client={client}>{children}</QueryClientProvider>
}

// Renders the unread summary so tests can wait for the query to settle even
// when the bell itself stays hidden.
function UnreadProbe() {
  const unread = useUnreadNotifications()
  if (unread.isError) return <span>probe:error</span>
  return <span>{unread.data ? `probe:${unread.data.data.hasAny}` : 'probe:loading'}</span>
}

beforeEach(async () => {
  vi.clearAllMocks()
  search = { page: 1 }
  await i18n.changeLanguage('zh-CN')
  useAuthStore.setState({ user: { id: 'recipient', username: 'Recipient', role: 'member', createdAt: 1, avatarKey: null } })
})

describe('notification center', () => {

  it('shares unread state with the global entry and refreshes it after a read write', async () => {
    let read = false
    vi.mocked(api.apiGet).mockImplementation(async (path) => path === '/notifications/unread'
      ? { data: { count: read ? 0 : 1, hasAny: true } }
      : { data: { entries: [{ ...entry, readAt: read ? 1 : null }], page: 1, hasMore: false } })
    vi.mocked(api.apiPut).mockImplementation(async () => { read = true; return { data: null } })
    render(<><NotificationBell /><NotificationCenter /></>, { wrapper: wrapper() })
    expect(await screen.findByText('Visible reply')).toBeInTheDocument()
    await waitFor(() => expect(screen.getAllByTestId('notification-unread-dot')).toHaveLength(2))
    fireEvent.click(screen.getByRole('button', { name: '标为已读' }))
    await waitFor(() => expect(screen.queryByTestId('notification-unread-dot')).not.toBeInTheDocument())
    expect(api.apiPut).toHaveBeenCalledWith('/notifications/event/read', { read: true })
    const actorLinks = screen.getAllByRole('link', { name: 'Reader' })
    expect(actorLinks).toHaveLength(2)
    for (const link of actorLinks) expect(link).toHaveAttribute('href', '/profile?userId=actor')
    expect(screen.getByRole('link', { name: /Visible reply/ })).toHaveAttribute('href', '/notifications?page=1&id=event')
  })

  it('hides the bell until any notification was received and keeps it on query failure', async () => {
    vi.mocked(api.apiGet).mockImplementation(async () => ({ data: { count: 0, hasAny: false } }))
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const mount = ({ children }: { children: React.ReactNode }) => <QueryClientProvider client={client}>{children}</QueryClientProvider>
    const view = render(<><NotificationBell /><UnreadProbe /></>, { wrapper: mount })
    expect(await screen.findByText('probe:false')).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: '通知中心' })).not.toBeInTheDocument()

    vi.mocked(api.apiGet).mockImplementation(async () => ({ data: { count: 0, hasAny: true } }))
    await act(() => client.invalidateQueries({ queryKey: ['notifications', 'recipient'] }))
    expect(await screen.findByText('probe:true')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '通知中心' })).toBeInTheDocument()
    expect(screen.queryByTestId('notification-unread-dot')).not.toBeInTheDocument()

    vi.mocked(api.apiGet).mockImplementation(async () => ({ data: { count: 0, hasAny: false } }))
    await act(() => client.invalidateQueries({ queryKey: ['notifications', 'recipient'] }))
    expect(await screen.findByText('probe:false')).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: '通知中心' })).not.toBeInTheDocument()
    view.unmount()

    vi.mocked(api.apiGet).mockRejectedValue(new Error('network'))
    render(<NotificationBell />, { wrapper: wrapper() })
    expect(await screen.findByRole('link', { name: '通知中心' })).toBeInTheDocument()
  })

  it('closes the open drawer after its last entry is deleted', async () => {
    let emptied = false
    vi.mocked(api.apiGet).mockImplementation(async (path) => path.endsWith('/unread')
      ? { data: emptied ? { count: 0, hasAny: false } : { count: 1, hasAny: true } }
      : { data: { entries: emptied ? [] : [entry], page: 1, hasMore: false } })
    vi.mocked(api.apiDelete).mockImplementation(async () => { emptied = true; return { data: null } })
    const onClose = vi.fn()
    const anchor = document.createElement('button')
    document.body.appendChild(anchor)
    const anchorRef = { current: anchor } as RefObject<HTMLButtonElement | null>
    try {
      render(<NotificationDrawer anchorRef={anchorRef} open={true} onClose={onClose} />, { wrapper: wrapper() })
      fireEvent.click(await screen.findByRole('button', { name: '删除通知' }))
      await waitFor(() => expect(api.apiDelete).toHaveBeenCalledWith('/notifications/event'))
      await waitFor(() => expect(onClose).toHaveBeenCalled())
    } finally {
      anchor.remove()
    }
  })

  it('shows only an unavailable state for stale or inaccessible target links', async () => {
    search = { page: 1, id: 'hidden' }
    vi.mocked(api.apiGet).mockImplementation(async (path) => path.endsWith('/target')
      ? { data: { available: false } }
      : path.endsWith('/unread') ? { data: { count: 0, hasAny: false } } : { data: { entries: [], page: 1, hasMore: false } })
    render(<NotificationCenter />, { wrapper: wrapper() })
    expect(await screen.findByText(/这条互动已不可用/)).toBeInTheDocument()
    expect(screen.queryByText('Exact interaction')).not.toBeInTheDocument()
    expect(api.apiPut).not.toHaveBeenCalled()
  })

  it.each(['idea', 'review'])('reuses request IDs for failed %s comment retries and starts a new ID after success', async (domain) => {
    vi.mocked(api.apiPost).mockRejectedValueOnce(new Error('response lost')).mockResolvedValue({ data: { id: 'comment' } })
    const { result } = renderHook(() => domain === 'idea' ? useIdeaAction('target', 'book') : useReviewAction('target'), { wrapper: wrapper() })
    await act(async () => { await result.current.mutateAsync({ type: 'comment', body: 'draft' }).catch(() => undefined) })
    await act(async () => { await result.current.mutateAsync({ type: 'comment', body: 'draft' }) })
    const first = vi.mocked(api.apiPost).mock.calls[0][1]
    expect(vi.mocked(api.apiPost).mock.calls[1][1]).toEqual(first)
    expect(first).toMatchObject({ requestId: expect.stringMatching(/^[a-f0-9]{32}$/) })
    await act(async () => { await result.current.mutateAsync({ type: 'comment', body: 'draft' }) })
    expect(vi.mocked(api.apiPost).mock.calls[2][1]).not.toEqual(first)
  })
})
