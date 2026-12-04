import type { ClientBookRef } from '@bookdock/shared'

const MAX_IDLE_COVER_URLS = 120

interface CoverPoolEntry {
  blob: Blob
  url: string
  refs: number
}

const pool = new Map<string, CoverPoolEntry>()
const retired = new Map<string, { url: string; refs: number }>()

export function localCoverPoolKey(ref: ClientBookRef): string {
  return JSON.stringify([ref.scope, ref.bookId])
}

function touch(key: string, entry: CoverPoolEntry): void {
  pool.delete(key)
  pool.set(key, entry)
}

function evictIdle(): void {
  let idleCount = 0
  for (const entry of pool.values()) {
    if (entry.refs === 0) idleCount++
  }
  if (idleCount <= MAX_IDLE_COVER_URLS) return
  for (const [key, entry] of pool) {
    if (idleCount <= MAX_IDLE_COVER_URLS) break
    if (entry.refs > 0) continue
    pool.delete(key)
    URL.revokeObjectURL(entry.url)
    idleCount--
  }
}

/** Synchronously return an already-pooled URL for this book and Blob without
 *  mutating refcounts, so remounted covers render on the first pass. */
export function peekLocalCoverUrl(key: string, blob: Blob | null | undefined): string | null {
  if (!blob) return null
  const entry = pool.get(key)
  return entry && entry.blob === blob ? entry.url : null
}

/** Acquire a refcounted blob URL for a local book cover, keeping idle URLs
 *  warm in a bounded LRU pool so returning to the library reuses decoded images. */
export function retainLocalCoverUrl(key: string, blob: Blob): string {
  const existing = pool.get(key)
  if (existing && existing.blob === blob) {
    existing.refs += 1
    touch(key, existing)
    return existing.url
  }
  if (existing) {
    pool.delete(key)
    if (existing.refs > 0) {
      retired.set(existing.url, { url: existing.url, refs: existing.refs })
    } else {
      URL.revokeObjectURL(existing.url)
    }
  }
  const url = URL.createObjectURL(blob)
  pool.set(key, { blob, url, refs: 1 })
  evictIdle()
  return url
}

export function releaseLocalCoverUrl(key: string, url: string): void {
  const retiredEntry = retired.get(url)
  if (retiredEntry) {
    retiredEntry.refs -= 1
    if (retiredEntry.refs <= 0) {
      retired.delete(url)
      URL.revokeObjectURL(url)
    }
    return
  }
  const entry = pool.get(key)
  if (!entry || entry.url !== url) return
  entry.refs = Math.max(0, entry.refs - 1)
  touch(key, entry)
  evictIdle()
}

export function clearLocalCoverUrlPool(): void {
  for (const entry of pool.values()) URL.revokeObjectURL(entry.url)
  for (const entry of retired.values()) URL.revokeObjectURL(entry.url)
  pool.clear()
  retired.clear()
}
