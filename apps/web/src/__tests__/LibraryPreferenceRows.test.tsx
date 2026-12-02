import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'

import i18n from '../i18n/i18n'
import LibraryPreferenceRows from '@/features/settings/components/LibraryPreferenceRows'
import * as libraryHooks from '@/features/library/hooks'

vi.mock('@/features/library/hooks', () => ({
  useLibraryPrefs: vi.fn(),
  useUpdateLibraryPrefs: vi.fn(),
}))

vi.mock('@/lib/notifications', () => ({
  notify: {
    warning: vi.fn(),
  },
}))

describe('LibraryPreferenceRows', () => {
  const mutate = vi.fn()

  beforeEach(async () => {
    vi.clearAllMocks()
    await i18n.changeLanguage('zh-CN')
    vi.mocked(libraryHooks.useUpdateLibraryPrefs).mockReturnValue({ mutate } as never)
  })

  it('prevents deselecting the last remaining module and warns user', async () => {
    const { notify } = await import('@/lib/notifications')
    vi.mocked(libraryHooks.useLibraryPrefs).mockReturnValue({
      sidebarModules: ['categories'],
    } as never)

    render(<LibraryPreferenceRows />)

    fireEvent.click(screen.getByRole('checkbox', { name: /分类/ }))
    expect(mutate).not.toHaveBeenCalled()
    expect(notify.warning).toHaveBeenCalled()
  })

  it('preserves canonical order (shelves -> categories -> tags) when re-enabling modules', () => {
    vi.mocked(libraryHooks.useLibraryPrefs).mockReturnValue({
      sidebarModules: ['tags'],
    } as never)

    render(<LibraryPreferenceRows />)

    fireEvent.click(screen.getByRole('checkbox', { name: /分类/ }))
    expect(mutate).toHaveBeenCalledWith({ sidebarModules: ['categories', 'tags'] })
  })
})
