import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  apiDelete: vi.fn(),
  apiGet: vi.fn(),
  apiPost: vi.fn(),
  apiUpload: vi.fn(),
}))

vi.mock('../client', () => mocks)

import { deleteThemeAssetApi, publishInstanceThemeItemsApi } from './useReadingThemes'

describe('reading theme API helpers', () => {
  beforeEach(() => {
    vi.resetAllMocks()
  })

  it('uses the legacy publish route without a personal library payload', async () => {
    mocks.apiPost.mockResolvedValue({ data: { palettes: [], css: [], highlights: [], themes: [] } })
    await publishInstanceThemeItemsApi({ items: [{ kind: 'palette', itemId: 'p1', payload: { id: 'p1' } }] })
    expect(mocks.apiPost).toHaveBeenCalledWith('/reading-themes/instance', { items: [{ kind: 'palette', itemId: 'p1', payload: { id: 'p1' } }] })
  })

  it('publishes instance items atomically with the personal theme library', async () => {
    mocks.apiPost.mockResolvedValue({ data: { palettes: [], css: [], highlights: [], themes: [] } })
    const body = {
      items: [{ kind: 'palette' as const, itemId: 'p1', payload: { id: 'p1' } }],
      personalLibrary: { expectedCustomThemes: '{"version":3}', customThemes: '{"version":3,"palettes":[]}' },
    }
    await publishInstanceThemeItemsApi(body)
    expect(mocks.apiPost).toHaveBeenCalledWith('/reading-themes/instance/publish', body)
  })

  it('deletes a theme asset by id', async () => {
    mocks.apiDelete.mockResolvedValue({ data: null })
    await deleteThemeAssetApi('asset-1')
    expect(mocks.apiDelete).toHaveBeenCalledWith('/reading-themes/assets/asset-1')
  })
})
