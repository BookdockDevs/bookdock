import { deleteThemeAssetApi, fetchThemeAssetFromServer, uploadThemeAssetToServer } from '@/api/hooks/useReadingThemes'
import { localRecordId } from '@/features/local-library/id'
import { notify } from '@/lib/notifications'
import { remapCssAssetRefs } from '@/lib/theme-css-guard'
import { getAuthSessionRevision, useAuthStore } from '@/stores/auth.store'
import { useUiStore } from '@/stores/ui.store'

import { prepareThemeAsset, ThemeAssetStore, type PreparedThemeAsset } from './assets'
import { mergeInstanceThemeLibrary, uniqueName, type ReadingThemeLibrary, type ThemeCssCard, type ThemePalette } from './theme-library'

const listKey = { theme: 'themes', palette: 'palettes', css: 'css', highlight: 'highlights' } as const
type CopyKind = keyof typeof listKey
const emptyLibrary = (): ReadingThemeLibrary => ({ themes: [], palettes: [], css: [], highlights: [] })
const assetStore = new ThemeAssetStore()

function assetNames(library: ReadingThemeLibrary): Map<string, string> {
  const assets = new Map<string, string>()
  for (const palette of library.palettes) {
    if (palette.wallpaperAssetId) assets.set(palette.wallpaperAssetId, palette.wallpaperFileName ?? 'wallpaper')
  }
  for (const card of library.css) {
    for (const asset of card.assets) assets.set(asset.id, asset.name)
  }
  return assets
}

function planCopy(library: ReadingThemeLibrary, shared: ReadingThemeLibrary, kind: CopyKind, id: string) {
  const copies = emptyLibrary()
  const sharedAssets = assetNames(shared)
  const clone = <T extends { id: string }>(item: T): T => ({ ...item, id: localRecordId() })
  const needsPaletteCopy = (item: ThemePalette) => shared.palettes.some((card) => card.id === item.id)
    || Boolean(item.wallpaperAssetId && sharedAssets.has(item.wallpaperAssetId))
  const needsCssCopy = (item: ThemeCssCard) => shared.css.some((card) => card.id === item.id)
    || item.assets.some((asset) => sharedAssets.has(asset.id))

  if (kind === 'theme') {
    const source = library.themes.find((item) => item.id === id)
    if (!source) throw new Error('Theme no longer exists')
    const cards = { ...source.cards, highlightIds: [...source.cards.highlightIds] }
    if (cards.paletteId) {
      const palette = library.palettes.find((item) => item.id === cards.paletteId)
      if (!palette) throw new Error('Missing palette')
      if (needsPaletteCopy(palette)) {
        const copy = clone(palette)
        copies.palettes.push(copy)
        cards.paletteId = copy.id
      }
    }
    if (cards.cssId) {
      const css = library.css.find((item) => item.id === cards.cssId)
      if (!css) throw new Error('Missing CSS card')
      if (needsCssCopy(css)) {
        const copy = clone(css)
        copies.css.push(copy)
        cards.cssId = copy.id
      }
    }
    const copiedIds = new Map<string, string>()
    cards.highlightIds = cards.highlightIds.map((ruleId) => {
      const rule = library.highlights.find((item) => item.id === ruleId)
      if (!rule) throw new Error('Missing highlight rule')
      if (!shared.highlights.some((item) => item.id === ruleId)) return ruleId
      const existing = copiedIds.get(ruleId)
      if (existing) return existing
      const copy = clone(rule)
      copies.highlights.push(copy)
      copiedIds.set(ruleId, copy.id)
      return copy.id
    })
    copies.themes.push({ ...clone(source), cards })
  } else if (kind === 'palette') {
    const source = library.palettes.find((item) => item.id === id)
    if (!source) throw new Error('Palette no longer exists')
    copies.palettes.push(clone(source))
  } else if (kind === 'css') {
    const source = library.css.find((item) => item.id === id)
    if (!source) throw new Error('CSS card no longer exists')
    copies.css.push(clone(source))
  } else {
    const source = library.highlights.find((item) => item.id === id)
    if (!source) throw new Error('Highlight rule no longer exists')
    copies.highlights.push(clone(source))
  }
  return copies
}

function appendCopies<T extends { name: string }>(current: T[], copies: T[], maxLength = 100): T[] {
  if (!copies.length) return current
  const names = new Set(current.map(({ name }) => name))
  return [...current, ...copies.map((item) => {
    const name = uniqueName(item.name, names, maxLength)
    names.add(name)
    return { ...item, name }
  })]
}

export async function copyReadingThemeItem(kind: CopyKind, id: string, scope: string): Promise<boolean> {
  const revision = getAuthSessionRevision()
  const sameSession = () => revision === getAuthSessionRevision() && scope === (useAuthStore.getState().user?.id ?? 'device')
  if (!sameSession()) return false
  const uploadedAssetIds: string[] = []
  let committed = false
  const rollbackUploads = async () => {
    if (!uploadedAssetIds.length || scope === 'device' || useAuthStore.getState().user?.id !== scope) return
    await Promise.allSettled(uploadedAssetIds.map((assetId) => deleteThemeAssetApi(assetId)))
  }
  try {
    const { themeLibrary, instanceThemeLibrary } = useUiStore.getState()
    const shared = mergeInstanceThemeLibrary(emptyLibrary(), instanceThemeLibrary)
    const copies = planCopy(themeLibrary, shared, kind, id)
    const sharedAssets = assetNames(shared)
    const images = new Map<string, string>()
    const prepared: Array<{ key: string; image: PreparedThemeAsset; keepId: true }> = []
    for (const [assetId, name] of assetNames(copies)) {
      if (!sharedAssets.has(assetId)) continue
      const cached = await assetStore.getBlob(scope, assetId)
      if (!sameSession()) {
        await rollbackUploads()
        return false
      }
      const blob = cached ?? await fetchThemeAssetFromServer(assetId)
      if (!sameSession()) {
        await rollbackUploads()
        return false
      }
      if (!blob) throw new Error('Missing theme image')
      const image = await prepareThemeAsset(scope, blob, name)
      images.set(assetId, image.asset.id)
      prepared.push({ key: assetId, image, keepId: true })
    }
    if (scope !== 'device') {
      for (const { image: { asset, blob } } of prepared) {
        if (!sameSession()) {
          await rollbackUploads()
          return false
        }
        await uploadThemeAssetToServer({ assetId: asset.id, blob, fileName: asset.fileName, width: asset.width, height: asset.height })
        uploadedAssetIds.push(asset.id)
      }
    }
    if (!sameSession()) {
      await rollbackUploads()
      return false
    }
    if (prepared.length) {
      await assetStore.storePrepared(scope, prepared)
      if (!sameSession()) {
        await rollbackUploads()
        return false
      }
    }

    const current = useUiStore.getState()
    const library = current.themeLibrary
    const next = {
      themes: appendCopies(library.themes, copies.themes),
      palettes: appendCopies(library.palettes, copies.palettes.map((item) => ({
        ...item, wallpaperAssetId: item.wallpaperAssetId && (images.get(item.wallpaperAssetId) ?? item.wallpaperAssetId),
      }))),
      css: appendCopies(library.css, copies.css.map((item) => ({
        ...item,
        contentCss: images.size ? remapCssAssetRefs(item.contentCss, images) : item.contentCss,
        uiCss: images.size ? remapCssAssetRefs(item.uiCss, images) : item.uiCss,
        assets: item.assets.map((asset) => ({ ...asset, id: images.get(asset.id) ?? asset.id })),
      }))),
      highlights: appendCopies(library.highlights, copies.highlights, 50),
    }
    current.setThemeLibrary(next)
    committed = true
    notify.success({ key: 'reader.themeItemSaved', params: { name: next[listKey[kind]].at(-1)!.name } })
    return true
  } catch {
    if (!committed) await rollbackUploads()
    if (sameSession()) notify.error({ key: 'reader.themeCopyFailed' })
    return false
  }
}
