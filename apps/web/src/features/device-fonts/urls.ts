import { useEffect, useRef, useState } from 'react'

import { create } from 'zustand'

import { DeviceFontStore } from './db'

const store = new DeviceFontStore()

export interface DeviceFontUrlState {
  /** Blob URLs currently held by at least one consumer */
  urls: Record<string, string>
}

export const useDeviceFontUrlStore = create<DeviceFontUrlState>(() => ({ urls: {} }))

const refs = new Map<string, number>()
const inflight = new Map<string, Promise<string | null>>()

function bumpRef(id: string): void {
  refs.set(id, (refs.get(id) ?? 0) + 1)
}

/** Acquire a temporary blob URL for a device font. Concurrent acquirers share
 *  one URL; each must call releaseDeviceFontUrl exactly once. Resolves null
 *  when the font record or its file is gone. */
export function acquireDeviceFontUrl(id: string): Promise<string | null> {
  const held = useDeviceFontUrlStore.getState().urls[id]
  if (held) {
    bumpRef(id)
    return Promise.resolve(held)
  }
  const pending = inflight.get(id)
  if (pending) return pending.then((url) => {
    if (url) bumpRef(id)
    return url
  })
  const created = store.getBlob(id).then((blob) => {
    if (!blob) return null
    const url = URL.createObjectURL(blob)
    bumpRef(id)
    useDeviceFontUrlStore.setState((s) => ({ urls: { ...s.urls, [id]: url } }))
    return url
  }).finally(() => {
    inflight.delete(id)
  })
  inflight.set(id, created)
  return created
}

export function releaseDeviceFontUrl(id: string): void {
  const remaining = (refs.get(id) ?? 0) - 1
  if (remaining > 0) {
    refs.set(id, remaining)
    return
  }
  refs.delete(id)
  const url = useDeviceFontUrlStore.getState().urls[id]
  if (url === undefined) return
  useDeviceFontUrlStore.setState((s) => {
    const { [id]: _released, ...urls } = s.urls
    return { urls }
  })
  URL.revokeObjectURL(url)
}

export function peekDeviceFontUrl(id: string): string | null {
  return useDeviceFontUrlStore.getState().urls[id] ?? null
}

export interface UseDeviceFontUrlsOptions {
  /** Number of recently used device font URLs to keep alive across selection
   *  changes within this component's lifetime (0 releases immediately). */
  retainRecent?: number
  /** Known existing device font ids; retained inactive entries outside this
   *  set are released immediately (e.g. after the user deletes a font). */
  availableIds?: ReadonlySet<string>
}

/** Hold one pooled URL per listed device font for the lifetime of the calling
 *  component, optionally retaining a bounded LRU of recently used URLs so
 *  switching back reuses the browser's decoded font cache. `missing` lists
 *  currently requested ids whose record or file no longer resolves. */
export function useDeviceFontUrls(
  ids: string[],
  options?: UseDeviceFontUrlsOptions,
): { urls: Record<string, string>; missing: string[] } {
  const urls = useDeviceFontUrlStore((s) => s.urls)
  const key = ids.join('\u0000')
  const retainRecent = Math.max(0, options?.retainRecent ?? 0)
  const availableIds = options?.availableIds
  const [missing, setMissing] = useState<string[]>([])
  const heldRef = useRef<Set<string>>(new Set())
  const inFlightRef = useRef<Set<string>>(new Set())
  const lruRef = useRef<string[]>([])
  const activeIdsRef = useRef<Set<string>>(new Set())
  const retainLimitRef = useRef(retainRecent)
  const availableIdsRef = useRef(availableIds)
  const unmountedRef = useRef(false)

  useEffect(() => {
    unmountedRef.current = false
    const held = heldRef.current
    return () => {
      unmountedRef.current = true
      for (const id of held) releaseDeviceFontUrl(id)
      held.clear()
      lruRef.current = []
    }
  }, [])

  useEffect(() => {
    const activeIds = key ? key.split('\u0000') : []
    const activeSet = new Set(activeIds)
    activeIdsRef.current = activeSet
    retainLimitRef.current = retainRecent
    availableIdsRef.current = availableIds

    const evictOverflow = () => {
      const lru = lruRef.current
      const allowed = availableIdsRef.current
      if (allowed) {
        for (let i = lru.length - 1; i >= 0; i--) {
          const id = lru[i]!
          if (!activeIdsRef.current.has(id) && !allowed.has(id)) {
            lru.splice(i, 1)
            if (heldRef.current.delete(id)) releaseDeviceFontUrl(id)
          }
        }
      }
      const cap = Math.max(activeIdsRef.current.size, retainLimitRef.current)
      while (lru.length > cap) {
        const index = lru.findIndex((id) => !activeIdsRef.current.has(id))
        if (index === -1) break
        const [evicted] = lru.splice(index, 1)
        if (evicted && heldRef.current.delete(evicted)) releaseDeviceFontUrl(evicted)
      }
    }

    for (const id of activeIds) {
      const existingIndex = lruRef.current.indexOf(id)
      if (existingIndex !== -1) lruRef.current.splice(existingIndex, 1)
      lruRef.current.push(id)
    }
    evictOverflow()

    if (activeIds.length === 0) {
      setMissing([])
      return
    }

    setMissing((prev) => {
      const next = prev.filter((id) => activeSet.has(id))
      return next.length === prev.length ? prev : next
    })

    for (const id of activeIds) {
      if (heldRef.current.has(id) || inFlightRef.current.has(id)) continue
      inFlightRef.current.add(id)
      void acquireDeviceFontUrl(id).catch(() => null).then((url) => {
        inFlightRef.current.delete(id)
        if (!url) {
          const index = lruRef.current.indexOf(id)
          if (index !== -1) lruRef.current.splice(index, 1)
          if (!unmountedRef.current && activeIdsRef.current.has(id)) {
            setMissing((prev) => (prev.includes(id) ? prev : [...prev, id]))
          }
          return
        }
        if (unmountedRef.current || !lruRef.current.includes(id)) {
          releaseDeviceFontUrl(id)
          return
        }
        heldRef.current.add(id)
        evictOverflow()
      })
    }
  }, [key, retainRecent, availableIds])

  return { urls, missing }
}
