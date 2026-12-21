import { beforeEach, describe, expect, it, vi } from 'vitest'

import { deleteThemeAssetApi, fetchThemeAssetFromServer, uploadThemeAssetToServer } from '@/api/hooks/useReadingThemes'
import { useAuthStore } from '@/stores/auth.store'
import { useUiStore } from '@/stores/ui.store'

import { prepareThemeAsset } from './assets'
import { copyReadingThemeItem } from './theme-copy'
import { INITIAL_THEME_LIBRARY, personalLibraryAfterPublish } from './theme-library'

vi.mock('@/api/hooks/useReadingThemes', () => ({
  deleteThemeAssetApi: vi.fn(),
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

  it('rolls back uploaded assets when a later upload fails', async () => {
    const cssCard = {
      id: 'css-card',
      name: 'Card',
      contentCss: '',
      uiCss: '',
      assets: [{ id: 'asset-a1', name: '1.png' }, { id: 'asset-a2', name: '2.png' }],
    }
    useUiStore.getState().setInstanceThemeLibrary({ palettes: [], css: [cssCard], highlights: [], themes: [] })
    const blob = new Blob(['image'], { type: 'image/png' })
    const asset = (id: string) => ({
      id, scope: userId, fileName: 'image', width: 1, height: 1,
      mime: 'image/png' as const, size: blob.size, contentHash: id, createdAt: 0,
    })
    vi.mocked(fetchThemeAssetFromServer).mockResolvedValue(blob)
    vi.mocked(prepareThemeAsset)
      .mockResolvedValueOnce({ asset: asset('asset-copy-1'), blob })
      .mockResolvedValueOnce({ asset: asset('asset-copy-2'), blob })
    vi.mocked(uploadThemeAssetToServer)
      .mockResolvedValueOnce({ ...asset('asset-copy-1'), assetId: 'asset-copy-1', scope: 'user' })
      .mockRejectedValueOnce(new Error('Offline'))

    expect(await copyReadingThemeItem('css', cssCard.id, userId)).toBe(false)
    expect(deleteThemeAssetApi).toHaveBeenCalledTimes(1)
    expect(deleteThemeAssetApi).toHaveBeenCalledWith('asset-copy-1')
    expect(storePrepared).not.toHaveBeenCalled()
    expect(useUiStore.getState().personalThemeLibrary.css.find((card) => card.id === 'css-card')).toBeUndefined()
  })
})

describe('personal library publication', () => {
  it('moves only published cards and rejects a simultaneous edit to the same card', () => {
    const card = { id: 'a', name: 'A', contentCss: '', uiCss: '', assets: [] }
    const other = { ...card, id: 'b', name: 'B' }
    const local = { ...INITIAL_THEME_LIBRARY, css: [card] }
    const remote = { ...local, css: [card, other] }
    const items = [{ kind: 'css' as const, itemId: card.id, payload: card }]
    expect(personalLibraryAfterPublish(local, local, remote, items)?.css).toEqual([other])
    expect(personalLibraryAfterPublish(local, local, { ...remote, css: [{ ...card, name: 'changed' }] }, items)).toBeNull()
  })
})
