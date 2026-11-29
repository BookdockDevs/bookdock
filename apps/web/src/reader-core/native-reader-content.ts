import { readerManifestSchema, readerMarkupEntryResponseSchema } from '../../../../packages/shared/src/reader-content'

import { createNextSectionPrefetch } from './next-section-prefetch'
import { createTextCache } from './text-cache'

const PREFETCH_MAX_BYTES = 256 * 1024

export async function openNativeReaderContent(request: typeof fetch = fetch) {
  const response = await request('publication-manifest')
  if (!response.ok) throw new Error('Reader manifest unavailable')
  const manifest = readerManifestSchema.parse((await response.json()).data)
  const byPath = new Map(manifest.entries.map((entry, index) => [entry.path, { ...entry, index }]))
  const byLowerPath = new Map<string, number>()
  for (const [index, entry] of manifest.entries.entries()) {
    const lower = entry.path.toLowerCase()
    if (!byLowerPath.has(lower)) byLowerPath.set(lower, index)
  }
  const startup = new Map(manifest.startupFiles.map(({ path, text }) => [path, text]))
  const textCache = createTextCache()
  let next: ReturnType<typeof createNextSectionPrefetch> | undefined

  function entryFor(name: string) {
    const exact = byPath.get(name)
    if (exact) return exact
    const index = byLowerPath.get(name.toLowerCase())
    return index === undefined ? undefined : byPath.get(manifest.entries[index]!.path)
  }

  async function loadEntry(index: number, signal: AbortSignal | undefined, prefetch = false) {
    const query = new URLSearchParams({ index: String(index) })
    if (prefetch) query.set('prefetch', '1')
    const result = await request(`publication-entry?${query}`, { signal })
    if (result.ok) return result
    const { code } = await result.json().catch(() => ({}))
    if (result.status === 404 && code === 'READER_ENTRY_NOT_FOUND') return null
    throw new Error(code || `Reader entry failed (HTTP ${result.status})`)
  }

  async function loadText(name: string, signal?: AbortSignal, prefetch = false): Promise<string | null> {
    if (signal?.aborted) throw signal.reason ?? new DOMException('Reader request cancelled', 'AbortError')
    const entry = entryFor(name)
    if (!entry) return null
    const cached = startup.get(entry.path) ?? textCache.get(entry.path)
    if (cached !== undefined) return cached
    if (!prefetch) {
      const pending = next?.waitFor(entry.path, signal)
      if (pending) {
        const text = await pending
        if (typeof text === 'string') return text
      }
    }
    const result = await loadEntry(entry.index, signal, prefetch)
    if (!result) return null
    const text = result.headers.get('content-type')?.includes('application/json')
      ? readerMarkupEntryResponseSchema.parse(await result.json()).data.text
      : await result.text()
    if (!signal?.aborted) textCache.set(entry.path, text)
    return text
  }

  return {
    entries: manifest.entries.map(entry => ({
      filename: entry.path, uncompressedSize: entry.size, compressedSize: entry.compressedSize,
    })),
    getSize: (name: string) => entryFor(name)?.size ?? 0,
    loadText,
    async loadBlob(name: string, _type?: string, signal?: AbortSignal) {
      const entry = entryFor(name)
      if (!entry) return null
      const result = await loadEntry(entry.index, signal)
      return result ? result.blob() : null
    },
    prefetchSections(sections: { id: string; linear?: string }[]) {
      next?.dispose()
      next = createNextSectionPrefetch(sections, (path, signal) => {
        const entry = entryFor(path)
        if (!entry || entry.size > PREFETCH_MAX_BYTES || !/^(application\/xhtml\+xml|text\/html)$/i.test(entry.mediaType)) {
          return Promise.resolve(null)
        }
        return loadText(path, signal, true)
      })
      return next
    },
  }
}
