import { useEffect, useLayoutEffect, useRef, useState, type CSSProperties, type ReactNode } from 'react'

import { useAuthStore } from '@/stores/auth.store'
import { useUiStore } from '@/stores/ui.store'
import { useViewSettings } from '../view-settings-context'

import { useReaderApi } from '../hooks/useReaderApi'
import { markEscConsumed } from '../lib/esc-consumed'
import type { SelectionInfo } from '../types'
import { noteEditorPosition } from './note-editor-position'

interface SelectionUtilityPopupProps {
  title: string
  kind: 'translation' | 'dictionary' | 'idea'
  target: SelectionInfo
  onClose: () => void
  /** Maximum card width in pixels; defaults to 420. */
  maxWidth?: number
  /** Explicit pixel height (clamped to [minHeight, maxHeight]); omit for CSS content-adaptive sizing. */
  height?: number
  minHeight?: number
  maxHeight?: number
  children: ReactNode
}

const MODAL_GUARD_SELECTOR =
  '[role="alertdialog"][aria-modal="true"], [role="dialog"][aria-modal="true"], [data-reader-translation-popover], [data-reader-dictionary-popover], [data-reader-idea-popover]'

export default function SelectionUtilityPopup({
  title,
  kind,
  target,
  onClose,
  maxWidth = 420,
  height,
  minHeight = 160,
  maxHeight = 360,
  children,
}: SelectionUtilityPopupProps) {
  const root = useRef<HTMLDivElement>(null)
  const closeRef = useRef(onClose)
  closeRef.current = onClose
  const viewSettings = useViewSettings()
  const sharedMode = useUiStore((state) => state.readingMode)
  const mode = viewSettings?.effective.readingMode ?? sharedMode
  const user = useAuthStore((state) => state.user)
  const initialUserId = useRef(user?.id ?? null)
  const { renderer } = useReaderApi()
  const [viewport, setViewport] = useState(() => ({ width: window.innerWidth, height: window.innerHeight, bounds: target.geometry?.bounds }))
  useEffect(() => {
    const close = () => closeRef.current()
    const update = () => {
      const visual = window.visualViewport
      const reading = document.querySelector('[data-reader-viewport]')?.getBoundingClientRect()
      const left = Math.max(reading?.left ?? 0, visual?.offsetLeft ?? 0)
      const top = Math.max(reading?.top ?? 0, visual?.offsetTop ?? 0)
      const right = Math.min(reading?.right ?? window.innerWidth, (visual?.offsetLeft ?? 0) + (visual?.width ?? window.innerWidth))
      const bottom = Math.min(reading?.bottom ?? window.innerHeight, (visual?.offsetTop ?? 0) + (visual?.height ?? window.innerHeight))
      setViewport({ width: window.innerWidth, height: window.innerHeight, bounds: { left, top, width: Math.max(1, right - left), height: Math.max(1, bottom - top) } })
    }
    const outside = (event: MouseEvent) => {
      const node = event.target as Node | null
      if (root.current?.contains(node)) return
      const element = node instanceof Element ? node : node?.parentElement
      if (element?.closest(MODAL_GUARD_SELECTOR) || document.querySelector('[role="alertdialog"][aria-modal="true"], [role="dialog"][aria-modal="true"]')) return
      event.preventDefault(); event.stopPropagation(); close()
    }
    const escape = (event: KeyboardEvent) => {
      if (event.key !== 'Escape' || document.querySelector(MODAL_GUARD_SELECTOR)) return
      markEscConsumed(); event.preventDefault(); event.stopPropagation(); close()
    }
    update()
    window.addEventListener('click', outside, true)
    window.addEventListener('keydown', escape, true)
    window.addEventListener('resize', update)
    window.visualViewport?.addEventListener('resize', update)
    const selection = renderer?.on('textSelectionStart', close)
    return () => {
      window.removeEventListener('click', outside, true)
      window.removeEventListener('keydown', escape, true)
      window.removeEventListener('resize', update)
      window.visualViewport?.removeEventListener('resize', update)
      selection?.()
    }
  }, [renderer])
  useLayoutEffect(() => {
    const close = () => closeRef.current()
    const element = root.current
    if (mode !== 'scroll' || !renderer?.followSelectionScroll) {
      const relocated = renderer?.on('relocated', close)
      return () => { relocated?.() }
    }
    let attached = false
    let hasSeenVisible = false
    const stop = renderer.followSelectionScroll((deltaY, visible) => {
      attached = true
      if (visible) {
        hasSeenVisible = true
        if (element) element.style.transform = deltaY ? `translateY(${deltaY}px)` : ''
      } else if (hasSeenVisible || deltaY !== 0) {
        close()
      }
    }, target.cfiRange)
    if (!attached) {
      stop()
      const relocated = renderer.on('relocated', close)
      return () => { relocated?.() }
    }
    return () => {
      stop()
      if (element) element.style.transform = ''
    }
  }, [mode, renderer, target.cfiRange])
  useEffect(() => { if ((user?.id ?? null) !== initialUserId.current) closeRef.current() }, [user])
  const bounds = viewport.bounds ?? { left: 0, top: 0, width: viewport.width, height: viewport.height }
  const maxAvailableHeight = Math.max(1, bounds.height - 24)
  const targetMaxHeight = Math.max(1, Math.min(maxHeight, maxAvailableHeight))
  const size = { width: Math.max(1, Math.min(maxWidth, bounds.width - 24)), height: targetMaxHeight }
  const defaultFocusX = target.rect ? target.rect.left + target.rect.width / 2 : bounds.left + bounds.width / 2
  const position = noteEditorPosition(target.rect, mode, size, viewport, { rects: target.geometry?.rects ?? (target.rect ? [target.rect] : []), backward: target.geometry?.backward ?? false, focusX: target.geometry?.focusX ?? defaultFocusX, ...target.geometry, bounds })
  const effectiveMaxHeight = position.maxHeight ?? size.height
  const effectiveMinHeight = Math.min(minHeight, effectiveMaxHeight)
  const effectiveHeight = height !== undefined ? Math.min(Math.max(height, effectiveMinHeight), effectiveMaxHeight) : undefined
  const verticalAnchor: CSSProperties = position.placement === 'above'
    ? { bottom: Math.max(0, viewport.height - (position.top + effectiveMaxHeight)) }
    : { top: position.top }
  return <div ref={root} role="dialog" aria-label={title} data-reader-modal data-reader-translation={kind === 'translation' ? '' : undefined} data-reader-dictionary={kind === 'dictionary' ? '' : undefined} data-reader-idea={kind === 'idea' ? '' : undefined} className="fixed z-[70] flex flex-col transition-[height] duration-150 ease-out" style={{ left: position.left, ...verticalAnchor, width: position.width ?? size.width, minHeight: effectiveMinHeight, maxHeight: effectiveMaxHeight, ...(effectiveHeight !== undefined ? { height: effectiveHeight } : {}) }}>
    <div
      className="flex min-h-0 flex-1 flex-col overflow-hidden rounded-xl border border-[var(--bd-read-accent)]/80 bg-[var(--bd-read-bg)] text-[var(--bd-read-text)] shadow-xl ring-1 ring-black/5 dark:ring-white/10"
      style={{ animation: 'note-editor-in 140ms ease-out forwards', '--note-dx': '0px', '--note-dy': position.placement === 'above' ? '8px' : '-8px' } as CSSProperties}
    >{children}</div>
  </div>
}
