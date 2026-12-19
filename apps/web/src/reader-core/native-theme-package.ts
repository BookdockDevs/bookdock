import JSZip from 'jszip'

import { ThemeAssetStore, prepareThemeAsset, type PreparedThemeAsset } from '../features/reading-theme/assets'
import { INITIAL_THEME_LIBRARY, mergeThemeBundle, readThemeLibrary, serializeThemeLibrary } from '../features/reading-theme/theme-library'
import { buildThemeLibraryPackage, importThemePackage, inspectDirectory, readEntry } from '../features/reading-theme/theme-package'

interface NativeResources {
  postMessage(message: Record<string, unknown>): Promise<unknown>
}

const host = (window as unknown as { webkit: { messageHandlers: { themePackage: NativeResources } } }).webkit.messageHandlers.themePackage

async function write(name: string, data: Blob) {
  for (let offset = 0; offset < data.size; offset += 256 * 1024) {
    const bytes = new Uint8Array(await data.slice(offset, offset + 256 * 1024).arrayBuffer())
    let binary = ''
    for (const byte of bytes) binary += String.fromCharCode(byte)
    await host.postMessage({ type: 'chunk', name, offset, bytes: btoa(binary) })
  }
}

let hashSequence = 0
async function hashImage(bytes: Uint8Array<ArrayBuffer>): Promise<string> {
  const name = 'hash-' + ++hashSequence
  await write(name, new Blob([bytes]))
  const digest = await host.postMessage({ type: 'hash', name })
  if (typeof digest !== 'string') throw new Error('Unable to hash a theme image')
  return digest
}

class NativeThemeAssets extends ThemeAssetStore {
  override async storePrepared(_scope: string, entries: Array<{ key: string; image: PreparedThemeAsset }>) {
    const assets = new Map<string, PreparedThemeAsset['asset']>()
    const written = new Set<string>()
    for (const { key, image } of entries) {
      const id = 'device-' + image.asset.contentHash
      if (!written.has(id)) {
        await write(id, image.blob)
        written.add(id)
      }
      assets.set(key, { ...image.asset, id })
    }
    return assets
  }

  override async getBlob(_scope: string, id: string) {
    if (!id.startsWith('device-')) return null
    const response = await fetch('asset/' + encodeURIComponent(id))
    return response.ok ? response.blob() : null
  }

  override async list(): Promise<PreparedThemeAsset['asset'][]> {
    return []
  }
}

class ExportAssets extends NativeThemeAssets {
  constructor(private readonly ids: string[]) { super() }

  override async getBlob(_scope: string, id: string) {
    if (!this.ids.includes(id)) return null
    const response = await fetch('asset/' + encodeURIComponent(id))
    return response.ok ? response.blob() : null
  }

  override async list(): Promise<PreparedThemeAsset['asset'][]> {
    const result: PreparedThemeAsset['asset'][] = []
    for (const id of this.ids) {
      const blob = await this.getBlob('device', id)
      if (blob) result.push({ ...(await prepareThemeAsset('device', blob, undefined, hashImage)).asset, id })
    }
    return result
  }
}

function selectItems<T extends { id: string }>(items: T[], ids: string[] = []): T[] {
  const wanted = new Set(ids)
  const result = items.filter(item => wanted.has(item.id))
  if (result.length !== wanted.size) throw new Error('Theme resource unavailable')
  return result
}

interface Request {
  operation: 'import' | 'export' | 'legado'
  library?: string
  selection?: Partial<Record<'themes' | 'palettes' | 'css' | 'highlights', string[]>> | null
  assets: string[]
}

export async function run(request: Request) {
  try {
    if (request.operation === 'legado') {
      const response = await fetch('input')
      if (!response.ok) throw new Error('Legado backup unavailable')
      const bytes = new Uint8Array(await response.arrayBuffer())
      const names = inspectDirectory(bytes, 4096)
      const matching = ['bookshelf.json', 'bookmark.json', 'readRecord.json'].filter(name => names.has(name))
      if (!matching.length) throw new Error('Legado backup is missing its data files')
      const zip = await JSZip.loadAsync(bytes)
      for (const name of matching) {
        const entry = zip.file(name)
        if (!entry || (entry.unsafeOriginalName ?? entry.name) !== name) throw new Error('Invalid Legado data file')
        const data = await readEntry(entry, 64 * 1024 * 1024)
        // Empty files are passed through to the native validation path.
        await write(name, new Blob([data.length ? data : new Uint8Array([32])]))
      }
      await host.postMessage({ type: 'done' })
      return
    }
    const library = readThemeLibrary(request.library) ?? INITIAL_THEME_LIBRARY
    if (request.operation === 'import') {
      const response = await fetch('input')
      if (!response.ok) throw new Error('Theme package unavailable')
      const file = new File([await response.blob()], 'import.zip', { type: 'application/zip' })
      const bundle = await importThemePackage(file, new NativeThemeAssets(), 'device', hashImage)
      const merged = mergeThemeBundle(library, bundle)
      await host.postMessage({ type: 'done', library: serializeThemeLibrary(merged.library) })
    } else {
      const baseline = INITIAL_THEME_LIBRARY
      const selected = request.selection
      // Device v3 libraries can omit built-ins even when a combination references them.
      if (selected) {
        library.themes = [...library.themes, ...baseline.themes.filter(t => !library.themes.some(item => item.id === t.id))]
        library.palettes = [...library.palettes, ...baseline.palettes.filter(p => !library.palettes.some(item => item.id === p.id))]
      }
      const selection = selected ? {
        themes: selectItems(library.themes, selected.themes),
        palettes: selectItems(library.palettes, selected.palettes),
        css: selectItems(library.css, selected.css),
        highlights: selectItems(library.highlights, selected.highlights),
      } : {
        themes: library.themes.filter(theme => !baseline.themes.some(item => item.id === theme.id)),
        palettes: library.palettes.filter(palette => !baseline.palettes.some(item => item.id === palette.id)),
        css: library.css,
        highlights: library.highlights,
      }
      const { blob } = await buildThemeLibraryPackage(selection, library, new ExportAssets(request.assets), 'device')
      if (!blob) throw new Error('Theme package contains missing assets')
      await write('package.zip', blob)
      await host.postMessage({ type: 'done' })
    }
  } catch (error) {
    await host.postMessage({ type: 'error', message: error instanceof Error ? error.message : 'Theme package failed' })
  }
}
