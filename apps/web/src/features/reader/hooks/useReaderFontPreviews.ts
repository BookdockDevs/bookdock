import { useCallback, useEffect, useRef } from 'react'

import { useDeviceFontStore } from '@/features/device-fonts/store'
import { useUiStore } from '@/stores/ui.store'

import { buildFontOptions, ensureDeviceFontFace, releaseDeviceFontFace, stackFirstFamily, useFontLoaderStore, waitForCardFont, type FontOption } from '../fonts'

export function useReaderFontPreviews(enabled = true) {
  const deviceFonts = useDeviceFontStore((state) => state.fonts)
  const devicePreferences = useDeviceFontStore((state) => state.preferences)
  const deviceOrder = useDeviceFontStore((state) => state.order)
  const deviceStatus = useDeviceFontStore((state) => state.status)
  const entries = useRef(new Map<string, { device: boolean; failed: boolean }>())
  const heavyQueueRef = useRef<Array<() => Promise<void>>>([])
  const heavyRunningRef = useRef(false)
  const unmountedRef = useRef(false)

  const drainHeavyQueue = useCallback(() => {
    if (heavyRunningRef.current || unmountedRef.current) return
    const next = heavyQueueRef.current.shift()
    if (!next) return
    heavyRunningRef.current = true
    void next().finally(() => {
      heavyRunningRef.current = false
      if (!unmountedRef.current && heavyQueueRef.current.length > 0) {
        window.setTimeout(drainHeavyQueue, 0)
      }
    })
  }, [])

  const request = useCallback((fonts: readonly FontOption[], retry = false) => {
    const fontPreferences = useUiStore.getState().fontPreferences
    for (const font of fonts) {
      if (font.source === 'system') continue
      const isRenamedBuiltin = font.source === 'builtin' && Boolean(fontPreferences[font.id]?.displayName?.trim())
      const needsDeviceFace = Boolean(font.device) && (font.source === 'device' || isRenamedBuiltin)
      const id = needsDeviceFace ? font.device!.id : font.id
      const existing = entries.current.get(id)
      if (existing && !(retry && existing.failed && !existing.device)) continue
      const entry = { device: needsDeviceFace, failed: false }
      entries.current.set(id, entry)
      if (font.source === 'builtin' && !needsDeviceFace) {
        const loadPreview = async () => {
          if (typeof document.fonts?.load !== 'function') return true
          const faces = await document.fonts.load(`400 16px "bd-preview-${font.id}"`, font.name)
          if (faces.length > 0 || !retry) return faces.length > 0
          return waitForCardFont(font, font.name, [400])
        }
        void loadPreview().then((loaded) => {
          if (entries.current.get(id) !== entry) return
          entry.failed = !loaded
        }).catch(() => { entry.failed = true })
        continue
      }
      heavyQueueRef.current.push(async () => {
        if (unmountedRef.current || entries.current.get(id) !== entry) return
        try {
          let loaded = false
          if (needsDeviceFace && font.device) {
            const url = await ensureDeviceFontFace(font.device)
            if (!url || entries.current.get(id) !== entry) return
            if (typeof document.fonts?.load === 'function') {
              const faces = await document.fonts.load(`400 16px ${stackFirstFamily(font.stack)}`, font.name)
              loaded = faces.length > 0
            }
          } else {
            loaded = await waitForCardFont(font, font.name, [400])
          }
          if (entries.current.get(id) === entry) entry.failed = !loaded
        } catch {
          if (entries.current.get(id) === entry) entry.failed = true
        }
      })
      drainHeavyQueue()
    }
  }, [drainHeavyQueue])

  useEffect(() => {
    if (!enabled || deviceStatus !== 'ready') return
    const available = new Set(deviceFonts.filter((font) => devicePreferences[font.id]?.enabled !== false).map((font) => font.id))
    for (const [id, entry] of entries.current) {
      if (!entry.device || available.has(id)) continue
      entries.current.delete(id)
      releaseDeviceFontFace(id)
    }
  }, [deviceFonts, devicePreferences, deviceStatus, enabled])

  useEffect(() => {
    if (!enabled || deviceStatus !== 'ready') return
    const { fontPreferences, fontOrder } = useUiStore.getState()
    const options = buildFontOptions(
      [],
      useFontLoaderStore.getState(),
      fontPreferences,
      fontOrder,
      { fonts: deviceFonts, preferences: devicePreferences, order: deviceOrder },
      true,
    )
    // Prewarm tiny bundled builtin preview subsets immediately so opening the
    // font tab never triggers fresh subset fetches/decodes during its animation.
    const builtinPreviews = options.filter((option) => option.enabled && option.source === 'builtin')
    const previewTimer = builtinPreviews.length > 0
      ? window.setTimeout(() => request(builtinPreviews), 0)
      : undefined
    const runHeavy = () => {
      const deviceOnly = options.filter((option) => option.enabled && option.source === 'device')
      if (deviceOnly.length > 0) request(deviceOnly)
    }
    if (typeof window.requestIdleCallback === 'function') {
      const handle = window.requestIdleCallback(runHeavy, { timeout: 1500 })
      return () => {
        if (previewTimer !== undefined) window.clearTimeout(previewTimer)
        window.cancelIdleCallback(handle)
      }
    }
    const timer = window.setTimeout(runHeavy, 300)
    return () => {
      if (previewTimer !== undefined) window.clearTimeout(previewTimer)
      window.clearTimeout(timer)
    }
  }, [deviceFonts, deviceOrder, devicePreferences, deviceStatus, enabled, request])

  useEffect(() => {
    const held = entries.current
    unmountedRef.current = false
    return () => {
      unmountedRef.current = true
      heavyQueueRef.current = []
      for (const [id, entry] of held) if (entry.device) releaseDeviceFontFace(id)
      held.clear()
    }
  }, [])

  return request
}

export type ReaderFontPreviews = ReturnType<typeof useReaderFontPreviews>
