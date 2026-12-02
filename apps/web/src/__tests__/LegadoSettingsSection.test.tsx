import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'

import type { SettingsRes } from '@bookdock/shared'

import { apiGet, apiPost, apiPut } from '@/api/client'
import LegadoSettingsSection from '@/features/settings/components/LegadoSettingsSection'
import i18n from '@/i18n/i18n'

vi.mock('@/api/client', () => ({
  apiGet: vi.fn(),
  apiPost: vi.fn(async () => ({ data: {} })),
  apiPut: vi.fn(async () => ({ data: {} })),
}))

vi.mock('@/lib/notifications', () => ({
  notify: { success: vi.fn(), error: vi.fn() },
}))

function renderSection(integrations?: SettingsRes['integrations']) {
  vi.mocked(apiGet).mockImplementation(async (path) => {
    if (path === '/settings') return { data: { integrations } } as { data: SettingsRes }
    return {
      data: {
        active: true,
        createdAt: 100,
        expiresAt: null,
        sourceUrl: 'http://bookdock.test/api/v1/legado/source.json?key=bd_src_secret',
        importUrl: 'legado://import/bookSource?src=encoded',
      },
    }
  })
  vi.mocked(apiPut).mockClear()
  vi.mocked(apiPost).mockClear()
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  queryClient.setQueryData(['settings'], { data: { integrations } satisfies SettingsRes })
  return render(
    <QueryClientProvider client={queryClient}>
      <LegadoSettingsSection />
    </QueryClientProvider>,
  )
}

describe('LegadoSettingsSection', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('zh-CN')
    vi.clearAllMocks()
    Object.assign(navigator, {
      clipboard: {
        writeText: vi.fn().mockResolvedValue(undefined),
      },
    })
  })

  it('toggles disabled and calls apiPut', async () => {
    renderSection({ legado: { enabled: true } })

    const toggle = screen.getByRole('switch', { name: '启用书源服务' })
    fireEvent.click(toggle)

    await waitFor(() => {
      expect(apiPut).toHaveBeenCalledWith('/settings', {
        integrations: { legado: { enabled: false } },
      })
    })
  })

  it('loads and displays a sign-in-free source link automatically', async () => {
    renderSection({ legado: { enabled: true, authMode: 'accessKey' } })

    expect(screen.getByRole('switch', { name: '免登录访问' })).toHaveAttribute('aria-checked', 'true')
    expect(screen.getByText('链接包含访问凭证，持有者可通过书源使用你有权访问的书籍。请勿公开分享。')).toBeVisible()
    await waitFor(() => {
      expect((screen.getByRole('textbox') as HTMLTextAreaElement).value).toContain('key=bd_src_secret')
    })
  })

  it('toggles sign-in-free access mode', async () => {
    renderSection({ legado: { enabled: true, authMode: 'login' } })

    const toggle = screen.getByRole('switch', { name: '免登录访问' })
    expect(toggle).toHaveAttribute('aria-checked', 'false')
    fireEvent.click(toggle)

    await waitFor(() => {
      expect(apiPut).toHaveBeenCalledWith('/settings', {
        integrations: { legado: { authMode: 'accessKey' } },
      })
    })
  })

  it('rotates the sign-in-free link after confirmation dialog', async () => {
    vi.mocked(apiPost).mockResolvedValueOnce({
      data: {
        sourceUrl: 'http://bookdock.test/api/v1/legado/source.json?key=bd_src_new',
        importUrl: 'legado://import/bookSource?src=new_encoded',
        createdAt: 200,
        expiresAt: null,
      },
    })
    renderSection({ legado: { enabled: true, authMode: 'accessKey' } })

    const rotateBtn = await screen.findByRole('button', { name: '重新生成' })
    await waitFor(() => expect(rotateBtn).not.toBeDisabled())
    fireEvent.click(rotateBtn)

    expect(screen.getByRole('alertdialog')).toHaveTextContent('旧链接将立即失效')

    // Cancel doesn't trigger rotation
    const cancelBtn = screen.getByRole('button', { name: '取消' })
    fireEvent.click(cancelBtn)
    expect(apiPost).not.toHaveBeenCalled()
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()

    // Open again and confirm
    fireEvent.click(rotateBtn)
    const confirmBtn = screen.getAllByRole('button', { name: '重新生成' }).find((b) => b.closest('[role="alertdialog"]'))!
    fireEvent.click(confirmBtn)

    await waitFor(() => {
      expect(apiPost).toHaveBeenCalledWith('/legado/access-key', {})
    })
    // The confirm releases only once the rotation has settled.
    await waitFor(() => expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument())
  })

  it('toggles EPUB media inclusion', async () => {
    renderSection({ legado: { enabled: true, includeEpubMedia: true } })

    const toggle = screen.getByRole('switch', { name: '包含 EPUB 媒体' })
    expect(toggle).toHaveAttribute('aria-checked', 'true')
    fireEvent.click(toggle)

    await waitFor(() => {
      expect(apiPut).toHaveBeenCalledWith('/settings', {
        integrations: { legado: { includeEpubMedia: false } },
      })
    })
  })
})
