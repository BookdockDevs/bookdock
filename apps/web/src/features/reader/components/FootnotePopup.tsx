import { useEffect, useLayoutEffect, useRef, useState, type CSSProperties } from 'react'

import { useTranslation } from '@/hooks/useTranslation'
import { notify } from '@/lib/notifications'
import { useUiStore } from '@/stores/ui.store'

import { useIsTouch } from '../hooks/useIsTouch'
import { useReaderApi } from '../hooks/useReaderApi'
import { markEscConsumed } from '../lib/esc-consumed'
import { footnotePopupContentHeight, footnotePopupMaxHeight } from '../lib/footnote-popup'
import type { FootnoteEntry } from '../types'
import { useViewSettings } from '../view-settings-context'
import { CheckIcon, CloseIcon } from './annotation-icons'
import { noteEditorPosition } from './note-editor-position'

interface FootnotePopupProps {
  entry: FootnoteEntry
  onBack: () => void
  onClose: () => void
  onNavigate?: (href: string) => void
}

const CHROME_HEIGHT = 44
const VIEWPORT_MARGIN = 12

type FootnoteRendererView = HTMLElement & {
  renderer?: {
    getContents?: () => Array<{ doc?: Document }>
  }
}

function getFootnoteDocument(view: HTMLElement): Document | undefined {
  return (view as FootnoteRendererView).renderer?.getContents?.()?.[0]?.doc
}

function isFoliateFootnoteView(view: HTMLElement): boolean {
  return view.tagName.toLowerCase() === 'foliate-view' || 'renderer' in view
}

function extractFootnoteText(view: HTMLElement): string {
  const doc = getFootnoteDocument(view)
  const source = doc?.body ?? view
  return (source.innerText ?? source.textContent ?? '').trim()
}

function measureFootnoteViewHeight(view: HTMLElement): number | null {
  if (isFoliateFootnoteView(view)) {
    const doc = getFootnoteDocument(view)
    if (!doc?.body) return null
    const height = Math.ceil(
      Math.max(
        doc.documentElement?.getBoundingClientRect().height ?? 0,
        doc.body.getBoundingClientRect().height,
        doc.body.scrollHeight,
      ),
    )
    return height > 0 ? height : null
  }
  const height = Math.ceil(Math.max(view.getBoundingClientRect().height, view.scrollHeight))
  return height > 0 ? height : null
}

function CopyIcon() {
  return (
    <svg
      width="14"
      height="14"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.8"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <rect x="8" y="8" width="11" height="11" rx="2" />
      <path d="M16 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h2" />
    </svg>
  )
}

function JumpToSourceIcon() {
  return (
    <svg
      width="14"
      height="14"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.8"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <path d="M15 3h6v6" />
      <path d="M10 14 21 3" />
      <path d="M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6" />
    </svg>
  )
}

export function FootnotePopup({ entry, onBack, onClose, onNavigate }: FootnotePopupProps) {
  const _ = useTranslation()
  const isTouch = useIsTouch()
  const viewSettings = useViewSettings()
  const sharedMode = useUiStore((state) => state.readingMode)
  const readingMode = viewSettings?.effective.readingMode ?? sharedMode
  const { renderer } = useReaderApi()

  const rootRef = useRef<HTMLDivElement>(null)
  const contentRef = useRef<HTMLDivElement>(null)
  const closeRef = useRef(onClose)
  closeRef.current = onClose

  const isLoading = Boolean(entry.onMount)
  const [measuredHeight, setMeasuredHeight] = useState<number | null>(null)
  const [copied, setCopied] = useState(false)
  const copyTimerRef = useRef<number | null>(null)

  const [viewport, setViewport] = useState(() => ({
    width: window.innerWidth,
    height: window.innerHeight,
    bounds: undefined as { left: number; top: number; width: number; height: number } | undefined,
  }))

  useEffect(() => {
    const close = () => closeRef.current()
    const updateViewport = () => {
      const visual = window.visualViewport
      const reading = document.querySelector('[data-reader-viewport]')?.getBoundingClientRect()
      const left = Math.max(reading?.left ?? 0, visual?.offsetLeft ?? 0)
      const top = Math.max(reading?.top ?? 0, visual?.offsetTop ?? 0)
      const right = Math.min(reading?.right ?? window.innerWidth, (visual?.offsetLeft ?? 0) + (visual?.width ?? window.innerWidth))
      const bottom = Math.min(reading?.bottom ?? window.innerHeight, (visual?.offsetTop ?? 0) + (visual?.height ?? window.innerHeight))
      setViewport({
        width: window.innerWidth,
        height: window.innerHeight,
        bounds: {
          left,
          top,
          width: Math.max(1, right - left),
          height: Math.max(1, bottom - top),
        },
      })
    }

    const onOutsideClick = (event: MouseEvent) => {
      const node = event.target as Node | null
      if (rootRef.current?.contains(node)) return
      event.preventDefault()
      event.stopPropagation()
      close()
    }

    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== 'Escape') return
      event.preventDefault()
      event.stopPropagation()
      markEscConsumed()
      close()
    }

    updateViewport()
    window.addEventListener('click', onOutsideClick, true)
    window.addEventListener('keydown', onKeyDown, true)
    window.addEventListener('resize', updateViewport)
    window.visualViewport?.addEventListener('resize', updateViewport)
    const readingViewport = document.querySelector('[data-reader-viewport]')
    const observer = typeof ResizeObserver !== 'undefined' ? new ResizeObserver(updateViewport) : null
    if (readingViewport) observer?.observe(readingViewport)
    const relocated = renderer?.on('relocated', close)
    const selection = renderer?.on('textSelectionStart', close)

    return () => {
      window.removeEventListener('click', onOutsideClick, true)
      window.removeEventListener('keydown', onKeyDown, true)
      window.removeEventListener('resize', updateViewport)
      window.visualViewport?.removeEventListener('resize', updateViewport)
      observer?.disconnect()
      relocated?.()
      selection?.()
    }
  }, [renderer])

  useEffect(() => {
    setCopied(false)
    if (copyTimerRef.current !== null) {
      window.clearTimeout(copyTimerRef.current)
      copyTimerRef.current = null
    }
  }, [entry.id])

  useEffect(() => {
    return () => {
      if (copyTimerRef.current !== null) {
        window.clearTimeout(copyTimerRef.current)
      }
    }
  }, [])

  useLayoutEffect(() => {
    const host = contentRef.current
    if (!host) return
    if (entry.view.parentElement !== host) host.appendChild(entry.view)
    for (const child of Array.from(host.children) as HTMLElement[]) {
      child.style.display = child === entry.view ? 'block' : 'none'
    }
    entry.view.style.width = '100%'
    if (isLoading) {
      entry.view.style.height = '100%'
      entry.view.style.visibility = 'hidden'
      entry.view.style.pointerEvents = 'none'
      setMeasuredHeight(null)
      entry.onMount?.()
      return
    }

    entry.view.style.visibility = ''
    entry.view.style.pointerEvents = ''
    entry.view.style.height = isFoliateFootnoteView(entry.view) ? '100%' : 'auto'
    const initial = measureFootnoteViewHeight(entry.view)
    setMeasuredHeight(initial)
  }, [entry, isLoading])

  useEffect(() => {
    if (isLoading) return

    let cancelled = false
    let rafId = 0
    let observer: ResizeObserver | null = null
    const cleanups: Array<() => void> = []

    const updateHeight = () => {
      if (cancelled) return
      const next = measureFootnoteViewHeight(entry.view)
      if (next !== null) setMeasuredHeight(next)
    }

    rafId = window.requestAnimationFrame(updateHeight)

    if (isFoliateFootnoteView(entry.view)) {
      const doc = getFootnoteDocument(entry.view)
      if (doc?.body) {
        if (typeof ResizeObserver !== 'undefined') {
          observer = new ResizeObserver(updateHeight)
          observer.observe(doc.body)
        }
        void doc.fonts?.ready?.then(updateHeight)
        for (const img of Array.from(doc.querySelectorAll('img'))) {
          if (!img.complete) {
            img.addEventListener('load', updateHeight, { once: true })
            img.addEventListener('error', updateHeight, { once: true })
            cleanups.push(() => {
              img.removeEventListener('load', updateHeight)
              img.removeEventListener('error', updateHeight)
            })
          }
        }
      }
    } else if (typeof ResizeObserver !== 'undefined') {
      observer = new ResizeObserver(updateHeight)
      observer.observe(entry.view)
    }

    return () => {
      cancelled = true
      if (rafId) window.cancelAnimationFrame(rafId)
      observer?.disconnect()
      for (const cleanup of cleanups) cleanup()
    }
  }, [entry.id, entry.view, isLoading])

  const label = _(
    entry.type === 'endnote'
      ? 'footnote.endnote'
      : entry.type === 'footnote'
        ? 'footnote.footnote'
        : 'footnote.title',
  )

  const bounds = viewport.bounds ?? { left: 0, top: 0, width: viewport.width, height: viewport.height }
  const maxTotalHeight = isTouch
    ? Math.max(140, Math.min(420, Math.floor(viewport.height * 0.6)))
    : footnotePopupMaxHeight(bounds.height)
  const totalHeight = footnotePopupContentHeight(isLoading ? null : measuredHeight, maxTotalHeight, CHROME_HEIGHT)
  const width = Math.max(1, Math.min(400, bounds.width - VIEWPORT_MARGIN * 2))

  const anchor = entry.anchorRect
  const position = noteEditorPosition(
    anchor,
    readingMode,
    { width, height: totalHeight },
    viewport,
    {
      rects: anchor ? [anchor] : [],
      bounds,
      backward: false,
      focusX: anchor ? anchor.left + anchor.width / 2 : bounds.left + bounds.width / 2,
    },
  )

  function handleCopy() {
    if (isLoading) return
    const text = extractFootnoteText(entry.view)
    if (!text) return
    void navigator.clipboard.writeText(text).then(
      () => {
        setCopied(true)
        if (copyTimerRef.current !== null) window.clearTimeout(copyTimerRef.current)
        copyTimerRef.current = window.setTimeout(() => setCopied(false), 1500)
      },
      () => notify.error({ key: 'reader.copyFailed' }),
    )
  }

  const foliateView = isFoliateFootnoteView(entry.view)

  const card = (
    <div className={`flex h-full flex-col overflow-hidden border border-[var(--bd-read-accent)]/80 bg-[var(--bd-read-bg)] text-[var(--bd-read-text)] shadow-lg ${isTouch ? 'rounded-2xl' : 'rounded-xl'}`}>
      <header className={`flex h-10 shrink-0 items-center justify-between gap-2 border-b border-[var(--bd-read-accent)]/40 pr-3 ${entry.canGoBack ? 'pl-3' : 'pl-4'}`}>
        <div className="flex min-w-0 items-center gap-1.5">
          {entry.canGoBack && (
            <button
              type="button"
              aria-label={_('footnote.back')}
              title={_('footnote.back')}
              className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/10 hover:text-[var(--bd-read-text)]"
              onClick={onBack}
            >
              <svg
                width="15"
                height="15"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <path d="m15 18-6-6 6-6" />
              </svg>
            </button>
          )}
          <span className="truncate text-sm font-medium">{label}</span>
        </div>

        <div className="flex shrink-0 items-center gap-1">
          {!isLoading && (
            <button
              type="button"
              aria-label={copied ? _('footnote.copied') : _('footnote.copy')}
              title={copied ? _('footnote.copied') : _('footnote.copy')}
              onClick={handleCopy}
              className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/10 hover:text-[var(--bd-read-text)]"
            >
              {copied ? <CheckIcon size={14} className="text-[var(--bd-read-primary)]" /> : <CopyIcon />}
            </button>
          )}
          {!isLoading && Boolean(entry.href) && Boolean(onNavigate) && (
            <button
              type="button"
              aria-label={_('footnote.jumpToSource')}
              title={_('footnote.jumpToSource')}
              onClick={() => onNavigate?.(entry.href)}
              className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/10 hover:text-[var(--bd-read-text)]"
            >
              <JumpToSourceIcon />
            </button>
          )}
          <button
            type="button"
            aria-label={_('footnote.close')}
            title={_('footnote.close')}
            className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/10 hover:text-[var(--bd-read-text)]"
            onClick={onClose}
          >
            <CloseIcon />
          </button>
        </div>
      </header>

      <div ref={contentRef} className={`min-h-0 flex-1 ${foliateView ? 'overflow-hidden' : 'overflow-auto'}`} />
    </div>
  )

  const hiddenStyle: CSSProperties | undefined = isLoading
    ? { visibility: 'hidden', opacity: 0, pointerEvents: 'none' }
    : undefined

  if (isTouch) {
    return (
      <div className="fixed inset-0 z-[70]">
        {!isLoading && (
          <button
            type="button"
            aria-label={_('footnote.close')}
            className="absolute inset-0 cursor-default bg-black/15"
            onClick={onClose}
          />
        )}
        <div
          ref={rootRef}
          role="dialog"
          aria-label={label}
          aria-busy={isLoading}
          data-reader-modal=""
          data-testid="footnote-popup"
          className="fixed inset-x-2 bottom-[calc(0.5rem+env(safe-area-inset-bottom))]"
          style={{ height: totalHeight, ...hiddenStyle }}
          onClick={(event) => event.stopPropagation()}
        >
          {card}
        </div>
      </div>
    )
  }

  return (
    <div
      ref={rootRef}
      role="dialog"
      aria-label={label}
      aria-busy={isLoading}
      data-reader-modal=""
      data-testid="footnote-popup"
      className="fixed z-[70]"
      style={
        {
          left: position.left,
          top: position.top,
          width: position.width ?? width,
          height: position.maxHeight ?? totalHeight,
          ...(isLoading
            ? hiddenStyle
            : {
                animation: 'note-editor-in 140ms ease-out forwards',
                '--note-dx': '0px',
                '--note-dy': position.placement === 'above' ? '8px' : '-8px',
              }),
        } as CSSProperties
      }
    >
      {card}
    </div>
  )
}
