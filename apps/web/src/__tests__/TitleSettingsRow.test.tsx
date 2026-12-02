import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'

import TitleSettingsRow from '../features/settings/components/TitleSettingsRow'
import { apiPut } from '@/api/client'
import { VaultAvailabilityContext } from '@/features/reading-data/vault-availability'
import { useAuthStore } from '@/stores/auth.store'
import { useUiStore } from '@/stores/ui.store'

vi.mock('../hooks/useTranslation', () => ({
  useTranslation: () => (key: string, options?: Record<string, string | number>) =>
    options ? `${key}:${Object.values(options).join(',')}` : key,
}))

vi.mock('@/api/client', () => ({
  apiGet: vi.fn(),
  apiPut: vi.fn(async () => ({ data: {} })),
}))

vi.mock('@/lib/notifications', () => ({
  notify: { success: vi.fn(), error: vi.fn() },
}))

describe('TitleSettingsRow', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('stores normalizeTitle locally for guests with device vault without calling /settings', () => {
    useAuthStore.setState({ user: null })
    useUiStore.getState().setDeviceNormalizeTitle(true)
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={queryClient}>
        <VaultAvailabilityContext.Provider value={true}>
          <TitleSettingsRow />
        </VaultAvailabilityContext.Provider>
      </QueryClientProvider>,
    )

    const toggle = screen.getByRole('switch')
    expect(toggle).toHaveAttribute('aria-checked', 'true')
    fireEvent.click(toggle)
    expect(useUiStore.getState().deviceNormalizeTitle).toBe(false)
    expect(apiPut).not.toHaveBeenCalled()
  })
})
