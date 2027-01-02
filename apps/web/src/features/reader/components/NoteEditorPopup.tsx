import { useEffect, useLayoutEffect, useRef, useState, type CSSProperties } from 'react'

import { IDEA_IMAGE_MAX_COUNT, type AnnotationUpdateReq, type ContentFile } from '@bookdock/shared'

import IdeaImageEditor, { type IdeaImageEditorHandle } from '@/features/content-files/components/IdeaImageEditor'
import { ImageIcon } from '@/features/content-files/components/ContentUpload'

import { useTranslation } from '@/hooks/useTranslation'
import { useLocalReader } from '../../reading-data/reader-source-context'
import { cn } from '@/lib/utils'
import { useUiStore } from '@/stores/ui.store'
import { useViewSettings } from '../view-settings-context'

import type { PopupRect, SelectionGeometry } from '../types'
import { markEscConsumed } from '../lib/esc-consumed'
import { BulbIcon, CloseIcon } from './annotation-icons'
import { noteEditorPosition, type NotePlacement } from './note-editor-position'
import IdeaVisibilityControl from './IdeaVisibilityControl'

const VIEWPORT_MARGIN = 12
const EDITOR_WIDTH = 400
const MODAL_SELECTOR = '[role="dialog"][aria-modal="true"], [role="alertdialog"][aria-modal="true"]'

function hasForeignModal(root: HTMLElement | null): boolean {
  if (!root) return false
  for (const modal of document.querySelectorAll(MODAL_SELECTOR)) {
    if (!modal.contains(root)) return true
  }
  return false
}

/** Enter-animation start offset: the bubble slides in from the selection side */
const ANIMATION_OFFSET: Record<NotePlacement, { dx: string; dy: string }> = {
  below: { dx: '0px', dy: '-8px' },
  above: { dx: '0px', dy: '8px' },
  right: { dx: '-8px', dy: '0px' },
  left: { dx: '8px', dy: '0px' },
}

interface NoteEditorPopupProps {
  rect?: PopupRect
  geometry?: SelectionGeometry
  initialNote: string
  saving: boolean
  onSave: (note: string, files?: Pick<AnnotationUpdateReq, 'imageIds' | 'draftId'>) => void
  bookVersionId?: string
  targetId?: string
  initialImages?: ContentFile[]
  onClose: () => void
  initialVisibility?: 'private' | 'shared'
  visibilityEligible?: boolean
  sourceReadable?: boolean
  onSaveVisibility?: (note: string, visibility: 'private' | 'shared', files?: Pick<AnnotationUpdateReq, 'imageIds' | 'draftId'>) => void
}

export function NoteEditorPopup({ rect, geometry, initialNote, saving, onSave, onClose, initialVisibility = 'private', visibilityEligible, sourceReadable = false, onSaveVisibility, bookVersionId, targetId, initialImages }: NoteEditorPopupProps) {
  const local = useLocalReader()
  const imagesEnabled = Boolean(local || bookVersionId)
  const _ = useTranslation()
  const viewSettings = useViewSettings()
  const sharedReadingMode = useUiStore((s) => s.readingMode)
  const readingMode = viewSettings?.effective.readingMode ?? sharedReadingMode
  const [draft, setDraft] = useState(initialNote)
  const [visibility, setVisibility] = useState(initialVisibility)
  const [files, setFiles] = useState<Pick<AnnotationUpdateReq, 'imageIds' | 'draftId'>>()
  const [uploading, setUploading] = useState(false)
  const [viewport, setViewport] = useState(() => ({
    width: window.visualViewport?.width ?? window.innerWidth,
    height: window.visualViewport?.height ?? window.innerHeight,
    left: window.visualViewport?.offsetLeft ?? 0,
    top: window.visualViewport?.offsetTop ?? 0,
    bounds: geometry?.bounds,
  }))
  const rootRef = useRef<HTMLDivElement>(null)
  const textareaRef = useRef<HTMLTextAreaElement>(null)
  const imageEditorRef = useRef<IdeaImageEditorHandle>(null)
  const [contentHeight, setContentHeight] = useState(88)
  const [imageCount, setImageCount] = useState(initialImages?.length ?? 0)

  useEffect(() => {
    function onKeyDown(e: KeyboardEvent) {
      if (e.key === 'Escape' && !saving) {
        if (hasForeignModal(rootRef.current)) return
        markEscConsumed()
        onClose()
      }
    }
    function onPointerDown(e: MouseEvent) {
      if (saving || hasForeignModal(rootRef.current)) return
      if (rootRef.current && !rootRef.current.contains(e.target as Node)) onClose()
    }
    window.addEventListener('keydown', onKeyDown)
    window.addEventListener('mousedown', onPointerDown)
    return () => {
      window.removeEventListener('keydown', onKeyDown)
      window.removeEventListener('mousedown', onPointerDown)
    }
  }, [onClose, saving])

  useEffect(() => {
    const visualViewport = window.visualViewport
    const readingViewport = document.querySelector('[data-reader-viewport]')
    const updateViewport = () => {
      const bounds = readingViewport?.getBoundingClientRect()
      setViewport({
        width: visualViewport?.width ?? window.innerWidth,
        height: visualViewport?.height ?? window.innerHeight,
        left: visualViewport?.offsetLeft ?? 0,
        top: visualViewport?.offsetTop ?? 0,
        bounds: bounds && bounds.width > 0 ? { left: bounds.left, top: bounds.top, width: bounds.width, height: bounds.height } : geometry?.bounds,
      })
    }
    updateViewport()
    window.addEventListener('resize', updateViewport)
    visualViewport?.addEventListener('resize', updateViewport)
    visualViewport?.addEventListener('scroll', updateViewport)
    const observer = typeof ResizeObserver !== 'undefined' ? new ResizeObserver(updateViewport) : null
    if (readingViewport) observer?.observe(readingViewport)
    return () => {
      window.removeEventListener('resize', updateViewport)
      visualViewport?.removeEventListener('resize', updateViewport)
      visualViewport?.removeEventListener('scroll', updateViewport)
      observer?.disconnect()
    }
  }, [geometry?.bounds])

  useLayoutEffect(() => {
    const textarea = textareaRef.current
    if (!textarea) return
    const previous = textarea.style.height
    const previousFlex = textarea.style.flex
    textarea.style.flex = 'none'
    textarea.style.height = '0px'
    setContentHeight(Math.max(88, textarea.scrollHeight))
    textarea.style.height = previous
    textarea.style.flex = previousFlex
  }, [draft, viewport.width, viewport.bounds?.width])

  const available = viewport.bounds
  const left = Math.max(viewport.left, available?.left ?? viewport.left)
  const top = Math.max(viewport.top, available?.top ?? viewport.top)
  const right = Math.min(viewport.left + viewport.width, available ? available.left + available.width : viewport.left + viewport.width)
  const bottom = Math.min(viewport.top + viewport.height, available ? available.top + available.height : viewport.top + viewport.height)
  const bounds = { left, top, width: Math.max(1, right - left), height: Math.max(1, bottom - top) }
  const size = {
    width: Math.max(1, Math.min(EDITOR_WIDTH, bounds.width - VIEWPORT_MARGIN * 2)),
    height: Math.min(imagesEnabled ? 520 : 380, Math.max(imagesEnabled ? 240 : 200, contentHeight + 112)),
  }
  const liveGeometry: SelectionGeometry = {
    rects: geometry?.rects ?? (rect ? [rect] : []), bounds,
    backward: geometry?.backward ?? false,
    focusX: geometry?.focusX ?? (rect ? rect.left + rect.width / 2 : left + bounds.width / 2),
  }
  const pos = noteEditorPosition(rect, readingMode, size, viewport, liveGeometry)
  const anim = ANIMATION_OFFSET[pos.placement]

  function submit() {
    const hasImages = (files?.imageIds?.length ?? 0) > 0
    if (!saving && !uploading && (draft.trim() || hasImages)) {
      if (onSaveVisibility) {
        if (files) onSaveVisibility(draft.trim(), visibility, files)
        else onSaveVisibility(draft.trim(), visibility)
      } else if (files) onSave(draft.trim(), files)
      else onSave(draft.trim())
    }
  }

  const textarea = (
    <textarea
      ref={textareaRef}
      autoFocus
      value={draft}
      onChange={(e) => setDraft(e.target.value)}
      onPaste={(e) => {
        const images = Array.from(e.clipboardData?.files ?? []).filter((file) => file.type.startsWith('image/'))
        if (images.length > 0) {
          e.preventDefault()
          e.stopPropagation()
          imageEditorRef.current?.addFiles(images)
        }
      }}
      onKeyDown={(e) => {
        if ((e.metaKey || e.ctrlKey) && e.key === 'Enter') {
          e.preventDefault()
          submit()
        }
      }}
      placeholder={_('annotation.notePlaceholder')}
      style={{ height: contentHeight }}
      className="min-h-0 w-full shrink-0 resize-none bg-transparent text-sm leading-relaxed outline-none text-[var(--bd-read-text)] placeholder:text-[var(--bd-read-sub)]"
    />
  )

  const hasDraft = draft.trim().length > 0 || (files?.imageIds?.length ?? 0) > 0
  const publishButton = (
    <button
      onClick={submit}
      disabled={saving || uploading || !hasDraft}
      className={cn(
        'rounded-full px-5 py-1.5 text-sm font-medium transition-all shadow-xs',
        hasDraft && !saving
          ? 'bg-[var(--bd-read-primary)] text-white hover:opacity-90 cursor-pointer active:scale-95'
          : 'bg-stone-200 text-stone-400 dark:bg-stone-800 dark:text-stone-500 cursor-not-allowed opacity-60',
      )}
    >
      {_(local ? 'annotation.save' : 'annotation.publish')}
    </button>
  )

  return (
    <div
      ref={rootRef}
      role="dialog"
      aria-label={_('annotation.noteTitle')}
      className="fixed z-[70]"
      style={
        {
          left: pos.left,
          top: pos.top,
          width: pos.width ?? size.width,
          height: pos.maxHeight ?? size.height,
          animation: 'note-editor-in 140ms ease-out forwards',
          '--note-dx': anim.dx,
          '--note-dy': anim.dy,
        } as CSSProperties
      }
    >
      <div
        className="relative flex h-full flex-col overflow-hidden rounded-xl border border-[var(--bd-read-accent)]/80 shadow-lg"
        style={{ backgroundColor: 'var(--bd-read-bg)', color: 'var(--bd-read-text)' }}
      >
        <div className="relative flex h-10 shrink-0 items-center gap-2 border-b border-[var(--bd-read-accent)]/40 px-4">
          <span className="text-amber-500 dark:text-amber-400"><BulbIcon /></span>
          <span className="text-sm font-medium">{_('annotation.noteTitle')}</span>
          <button
            onClick={onClose}
            disabled={saving}
            title={_('annotation.cancel')}
            className="absolute right-3 flex h-7 w-7 items-center justify-center rounded-full text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/10 hover:text-current"
          >
            <CloseIcon />
          </button>
        </div>
        <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto px-4 py-3">
          {textarea}
          {imagesEnabled && <IdeaImageEditor ref={imageEditorRef} bookVersionId={bookVersionId} targetId={targetId} initialImages={initialImages} disabled={saving} showToolbar={false} onCountChange={setImageCount} onChange={(next, pending) => { setFiles(next); setUploading(pending) }} />}
        </div>
        <div className="flex shrink-0 flex-wrap items-center justify-between gap-2 border-t border-[var(--bd-read-accent)]/25 px-4 py-2.5">
          <div className="flex min-w-0 items-center gap-3">
            {visibilityEligible && <IdeaVisibilityControl value={visibility} onChange={setVisibility} sourceReadable={sourceReadable} disabled={saving} />}
            {imagesEnabled && (
              <div className="flex items-center gap-1 text-xs text-[var(--bd-read-sub)]">
                <button
                  type="button"
                  disabled={saving || uploading || imageCount >= IDEA_IMAGE_MAX_COUNT}
                  onClick={() => imageEditorRef.current?.openFilePicker()}
                  title={_('contentFiles.addImage')}
                  aria-label={_('contentFiles.addImage')}
                  className="flex h-8 w-8 items-center justify-center rounded-full transition-colors hover:bg-stone-500/10 hover:text-current disabled:cursor-not-allowed disabled:opacity-40"
                >
                  <ImageIcon />
                </button>
                <span className="tabular-nums">{imageCount} / {IDEA_IMAGE_MAX_COUNT}</span>
              </div>
            )}
          </div>
          <div className="flex items-center gap-2.5">
            {publishButton}
          </div>
        </div>
      </div>
    </div>
  )
}
