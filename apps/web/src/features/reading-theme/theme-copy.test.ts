import { beforeEach, describe, expect, it, vi } from 'vitest'

import { fetchThemeAssetFromServer, uploadThemeAssetToServer } from '@/api/hooks/useReadingThemes'
import { useAuthStore } from '@/stores/auth.store'
import { useUiStore } from '@/stores/ui.store'

import { prepareThemeAsset } from './assets'
import { copyReadingThemeItem } from './theme-copy'
import { INITIAL_THEME_LIBRARY } from './theme-library'

vi.mock('@/api/hooks/useReadingThemes', () => ({
  fetchThemeAssetFromServer: vi.fn(),
  uploadThemeAssetToServer: vi.fn(),
}))
vi.mock('@/lib/notifications', () => ({ notify: { success: vi.fn(), error: vi.fn() } }))
vi.mock('./assets', () => ({
  prepareThemeAsset: vi.fn(),
  ThemeAssetStore: class {
    getBlob = vi.fn(async () => null)
    storePrepared = storePrepared
  },
}))

const { storePrepared } = vi.hoisted(() => ({ storePrepared: vi.fn() }))
const userId = 'copy-account'
const palette = {
  id: 'wallpaper',
  name: 'Wallpaper',
  colors: { bg: '#ffffff', fg: '#000000', primary: '#999999' },
  wallpaperAssetId: 'asset-wallpaper',
}
const shared = { palettes: [palette], css: [], highlights: [], themes: [] }

describe('copyReadingThemeItem', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    useAuthStore.setState({ user: { id: userId, username: 'Copy Test', role: 'member' } })
    useUiStore.getState().setInstanceThemeLibrary(null)
    useUiStore.getState().setThemeLibrary(INITIAL_THEME_LIBRARY)
  })

  it('keeps the existing image when copying a private palette', async () => {
    useUiStore.getState().setThemeLibrary({ ...INITIAL_THEME_LIBRARY, palettes: [...INITIAL_THEME_LIBRARY.palettes, palette] })

    expect(await copyReadingThemeItem('palette', palette.id, userId)).toBe(true)
    expect(useUiStore.getState().personalThemeLibrary.palettes.at(-1)).toMatchObject({
      name: 'Wallpaper_1',
      wallpaperAssetId: palette.wallpaperAssetId,
    })
    expect(fetchThemeAssetFromServer).not.toHaveBeenCalled()
    expect(uploadThemeAssetToServer).not.toHaveBeenCalled()
    expect(storePrepared).not.toHaveBeenCalled()
  })

  it('keeps a private copy of a shared image and leaves browser storage untouched on upload failure', async () => {
    useUiStore.getState().setInstanceThemeLibrary(shared)
    const blob = new Blob(['image'], { type: 'image/png' })
    const asset = {
      id: 'asset-private-copy', scope: userId, fileName: 'wallpaper',
      width: 1, height: 1, mime: 'image/png' as const, size: blob.size,
      contentHash: 'hash', createdAt: 0,
    }
    vi.mocked(fetchThemeAssetFromServer).mockResolvedValue(blob)
    vi.mocked(prepareThemeAsset).mockResolvedValue({ asset, blob })
    vi.mocked(uploadThemeAssetToServer)
      .mockRejectedValueOnce(new Error('Offline'))
      .mockResolvedValueOnce({ ...asset, assetId: asset.id, scope: 'user' })

    expect(await copyReadingThemeItem('palette', palette.id, userId)).toBe(false)
    expect(storePrepared).not.toHaveBeenCalled()
    expect(await copyReadingThemeItem('palette', palette.id, userId)).toBe(true)
    expect(uploadThemeAssetToServer).toHaveBeenLastCalledWith(expect.objectContaining({ assetId: asset.id }))
    expect(storePrepared).toHaveBeenCalledTimes(1)

    useUiStore.getState().setInstanceThemeLibrary(null)
    expect(useUiStore.getState().themeLibrary.palettes.at(-1)).toMatchObject({
      name: 'Wallpaper_1',
      wallpaperAssetId: asset.id,
    })
  })
})
