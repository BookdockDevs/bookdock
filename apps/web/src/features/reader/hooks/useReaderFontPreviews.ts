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
      const load = async () => {
        if (needsDeviceFace && font.device) {
          const url = await ensureDeviceFontFace(font.device)
          if (!url || entries.current.get(id) !== entry) return false
          if (typeof document.fonts?.load !== 'function') return false
          const faces = await document.fonts.load(`400 16px ${stackFirstFamily(font.stack)}`, font.name)
          return faces.length > 0
        }
        if (font.source === 'builtin') {
          if (typeof document.fonts?.load !== 'function') return true
          const faces = await document.fonts.load(`400 16px "bd-preview-${font.id}"`, font.name)
          if (faces.length > 0 || !retry) return faces.length > 0
        }
        return waitForCardFont(font, font.name, [400])
      }
      void load().then((loaded) => {
        if (entries.current.get(id) !== entry) return
        entry.failed = !loaded
      }).catch(() => { entry.failed = true })
    }
  }, [])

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
    const run = () => {
      const { fontPreferences, fontOrder } = useUiStore.getState()
      const options = buildFontOptions(
        [],
        useFontLoaderStore.getState(),
        fontPreferences,
        fontOrder,
        { fonts: deviceFonts, preferences: devicePreferences, order: deviceOrder },
        true,
      )
      // Prewarm all enabled local device faces and bundled builtin preview
      // subsets during idle time so expanding "More fonts" never triggers a
      // swap/flicker; never trigger uncached remote builtin downloads here.
      const ready = options.filter((option) => option.enabled && (option.source === 'device' || option.source === 'builtin'))
      if (ready.length > 0) request(ready)
    }
    if (typeof window.requestIdleCallback === 'function') {
      const handle = window.requestIdleCallback(run, { timeout: 1500 })
      return () => window.cancelIdleCallback(handle)
    }
    const timer = window.setTimeout(run, 300)
    return () => window.clearTimeout(timer)
  }, [deviceFonts, deviceOrder, devicePreferences, deviceStatus, enabled, request])

  useEffect(() => {
    const held = entries.current
    return () => {
      for (const [id, entry] of held) if (entry.device) releaseDeviceFontFace(id)
      held.clear()
    }
  }, [])

  return request
}

export type ReaderFontPreviews = ReturnType<typeof useReaderFontPreviews>
