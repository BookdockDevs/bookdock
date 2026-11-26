const MAX_ENTRY_BYTES = 64 * 1024 * 1024
const MAX_TOTAL_BYTES = 512 * 1024 * 1024

export function indexEpubEntries<Entry extends { filename: string; directory: boolean; uncompressedSize: number }>(entries: readonly Entry[]): Map<string, Entry> {
  const map = new Map<string, Entry>()
  let total = 0
  for (const entry of entries) {
    if (entry.directory) continue
    const path = entry.filename
    if (path.startsWith('/') || path.includes('\\') || path.split('/').some((part: string) => part === '..') || map.has(path)) throw new Error('Unsafe or ambiguous EPUB resource path')
    if (!Number.isSafeInteger(entry.uncompressedSize) || entry.uncompressedSize < 0 || entry.uncompressedSize > MAX_ENTRY_BYTES) throw new Error('EPUB resource exceeds the extraction limit')
    total += entry.uncompressedSize
    if (total > MAX_TOTAL_BYTES) throw new Error('EPUB exceeds the extraction limit')
    map.set(path, entry)
  }
  return map
}
