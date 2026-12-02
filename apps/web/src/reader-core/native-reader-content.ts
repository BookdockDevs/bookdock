import { READER_ENTRY_MAX_BYTES, readerManifestSchema, readerMarkupEntryResponseSchema } from '../../../../packages/shared/src/reader-content'

import { createNextSectionPrefetch } from './next-section-prefetch'
import { createTextCache } from './text-cache'

const PREFETCH_MAX_BYTES = 256 * 1024

interface NativeArchiveSource {
  loadText(name: string): Promise<string | null>
  loadBlob(name: string, type?: string): Promise<Blob | null>
}

export async function openNativeReaderContent(
  request: typeof fetch = fetch,
  openOversizedArchive?: (size: number) => Promise<NativeArchiveSource>,
) {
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
  const pendingEntries = new Map<number, { promise: Promise<Blob | null>; controller: AbortController; readers: number }>()
  let next: ReturnType<typeof createNextSectionPrefetch> | undefined
  let archive: Promise<NativeArchiveSource> | undefined
  const archiveFor = (entry: { size: number; mediaType: string }) =>
    entry.size > READER_ENTRY_MAX_BYTES && !/^(audio|video)\//i.test(entry.mediaType) && openOversizedArchive
      ? archive ??= openOversizedArchive(manifest.size).catch(error => {
        archive = undefined
        throw error
      })
      : undefined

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
    if (result.ok) return result.blob()
    const { code } = await result.json().catch(() => ({}))
    if (result.status === 404 && code === 'READER_ENTRY_NOT_FOUND') return null
    throw new Error(code || `Reader entry failed (HTTP ${result.status})`)
  }

  function readEntry(index: number, signal?: AbortSignal, prefetch = false): Promise<Blob | null> {
    if (signal?.aborted) return Promise.reject(signal.reason)
    let active = pendingEntries.get(index)
    if (!active) {
      const controller = new AbortController()
      const promise = loadEntry(index, controller.signal, prefetch).finally(() => {
        if (pendingEntries.get(index)?.controller === controller) pendingEntries.delete(index)
      })
      active = { controller, promise, readers: 0 }
      pendingEntries.set(index, active)
    }
    const shared = active
    shared.readers++
    return new Promise((resolve, reject) => {
      const release = () => {
        signal?.removeEventListener('abort', abort)
        if (--shared.readers === 0 && pendingEntries.get(index) === shared) {
          pendingEntries.delete(index)
          shared.controller.abort()
        }
      }
      const abort = () => { release(); reject(signal?.reason) }
      signal?.addEventListener('abort', abort, { once: true })
      shared.promise.then(blob => {
        if (!signal?.aborted) { release(); resolve(blob) }
      }, error => {
        if (!signal?.aborted) { release(); reject(error) }
      })
    })
  }

  async function loadText(name: string, signal?: AbortSignal, prefetch = false): Promise<string | null> {
    if (signal?.aborted) throw signal.reason ?? new DOMException('Reader request cancelled', 'AbortError')
    const entry = entryFor(name)
    if (!entry) return null
    const cached = startup.get(entry.path) ?? textCache.get(entry.path)
    if (cached !== undefined) return cached
    const oversized = archiveFor(entry)
    if (oversized) return (await oversized).loadText(entry.path)
    if (!prefetch) {
      const pending = next?.waitFor(entry.path, signal)
      if (pending) {
        const text = await pending
        if (typeof text === 'string') return text
        const warmed = textCache.get(entry.path)
        if (warmed !== undefined) return warmed
      }
    }
    const result = await (prefetch ? loadEntry(entry.index, signal, true) : readEntry(entry.index, signal))
    if (!result) return null
    const body = await result.text()
    const markup = result.type.includes('application/json')
      ? readerMarkupEntryResponseSchema.parse(JSON.parse(body)).data
      : undefined
    const text = markup?.text ?? body
    if (!signal?.aborted) {
      textCache.set(entry.path, text)
      const firstImage = prefetch && markup?.resources?.[0]
      const image = firstImage ? entryFor(firstImage.path) : undefined
      if (image?.mediaType.startsWith('image/') && image.size <= PREFETCH_MAX_BYTES) {
        await readEntry(image.index, signal, true).catch(() => null)
      }
    }
    return text
  }

  return {
    entries: manifest.entries.map(entry => ({
      filename: entry.path, uncompressedSize: entry.size, compressedSize: entry.compressedSize,
    })),
    getSize: (name: string) => entryFor(name)?.size ?? 0,
    loadText,
    nativeMediaTarget(name: string) {
      const entry = entryFor(name)
      return entry && entry.size > READER_ENTRY_MAX_BYTES && /^(audio|video)\//i.test(entry.mediaType)
        ? `bookdock-media:${entry.index}`
        : undefined
    },
    async loadBlob(name: string, type?: string, signal?: AbortSignal) {
      if (signal?.aborted) throw signal.reason
      const entry = entryFor(name)
      if (!entry) return null
      const oversized = archiveFor(entry)
      if (oversized) return (await oversized).loadBlob(entry.path, type ?? entry.mediaType)
      return readEntry(entry.index, signal)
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
