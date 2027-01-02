import { useEffect, useLayoutEffect, useRef, useState } from 'react'

import type { AnnotationUpdateReq, ContentFile } from '@bookdock/shared'
import { IDEA_IMAGE_MAX_COUNT } from '@bookdock/shared'

import { ImageIcon } from '@/features/content-files/components/ContentUpload'
import IdeaImageEditor, { type IdeaImageEditorHandle } from '@/features/content-files/components/IdeaImageEditor'
import { useLocalReader } from '@/features/reading-data/reader-source-context'
import { useTranslation } from '@/hooks/useTranslation'
import { cn } from '@/lib/utils'

import { markEscConsumed } from '../lib/esc-consumed'
import type { AnnotationTextTheme } from './annotation-render'
import IdeaVisibilityControl from './IdeaVisibilityControl'

const MODAL_SELECTOR = '[role="dialog"][aria-modal="true"], [role="alertdialog"][aria-modal="true"]'

function hasForeignModal(root: HTMLElement | null): boolean {
  if (!root) return false
  for (const modal of document.querySelectorAll(MODAL_SELECTOR)) {
    if (!modal.contains(root)) return true
  }
  return false
}

function autoGrow(el: HTMLTextAreaElement): void {
  el.style.height = 'auto'
  el.style.height = `${el.scrollHeight}px`
}

/** Inline card editor replacing the prompt-based rename: auto-growing
 *  textarea, Ctrl+Enter saves, Escape / outside click cancels (mirrors the
 *  selection-toolbar NoteEditorPopup interaction) */
export default function AnnotationInlineEditor({
  initial,
  placeholder,
  allowEmpty = false,
  saving,
  error,
  onSave,
  onCancel,
  visibilityEligible,
  sourceReadable,
  initialVisibility = 'private',
  bookVersionId, targetId, initialImages,
  theme = 'reader',
  closeOnOutsideClick = true,
  minRows,
  className,
}: {
  initial: string
  placeholder: string
  allowEmpty?: boolean
  saving: boolean
  error: string | null
  onSave: (value: string, visibility?: 'private' | 'shared', files?: Pick<AnnotationUpdateReq, 'imageIds' | 'draftId'>) => void
  bookVersionId?: string
  targetId?: string
  initialImages?: ContentFile[]
  onCancel: () => void
  visibilityEligible?: boolean
  sourceReadable?: boolean
  initialVisibility?: 'private' | 'shared'
  theme?: AnnotationTextTheme
  closeOnOutsideClick?: boolean
  minRows?: number
  className?: string
}) {
  const local = useLocalReader()
  const imagesEnabled = Boolean(local || bookVersionId)
  const _ = useTranslation()
  const [draft, setDraft] = useState(initial)
  const [files, setFiles] = useState<Pick<AnnotationUpdateReq, 'imageIds' | 'draftId'>>()
  const [uploading, setUploading] = useState(false)
  const [visibility, setVisibility] = useState(initialVisibility)
  const rootRef = useRef<HTMLDivElement>(null)
  const textareaRef = useRef<HTMLTextAreaElement>(null)
  const imageEditorRef = useRef<IdeaImageEditorHandle>(null)
  const [imageCount, setImageCount] = useState(initialImages?.length ?? 0)
  const effectiveMinRows = minRows ?? (allowEmpty ? 1 : 3)

  useLayoutEffect(() => {
    if (textareaRef.current) autoGrow(textareaRef.current)
  }, [draft])

  useEffect(() => {
    function onKeyDown(e: KeyboardEvent) {
      if (e.key === 'Escape') {
        if (hasForeignModal(rootRef.current)) return
        markEscConsumed()
        if (!saving) onCancel()
      }
    }
    function onPointerDown(e: globalThis.MouseEvent) {
      if (!closeOnOutsideClick || saving) return
      if (hasForeignModal(rootRef.current)) return
      if (rootRef.current && !rootRef.current.contains(e.target as Node)) onCancel()
    }
    window.addEventListener('keydown', onKeyDown)
    if (closeOnOutsideClick) window.addEventListener('mousedown', onPointerDown)
    textareaRef.current?.focus()
    return () => {
      window.removeEventListener('keydown', onKeyDown)
      if (closeOnOutsideClick) window.removeEventListener('mousedown', onPointerDown)
    }
  }, [closeOnOutsideClick, onCancel, saving])

  function submit() {
    if (saving || uploading) return
    const value = draft.trim()
    if (value) onSave(value, visibilityEligible ? visibility : undefined, files)
    else if ((files?.imageIds?.length ?? 0) > 0) onSave('', visibilityEligible ? visibility : undefined, files)
    else if (allowEmpty && initial.trim()) onSave('')
    else onCancel()
  }

  const initialImageKey = (initialImages ?? []).map((img) => img.id).join('|')
  const currentImageKey = files?.imageIds ? files.imageIds.join('|') : initialImageKey
  const imagesChanged = currentImageKey !== initialImageKey
  const isChanged = draft.trim() !== initial.trim() || visibility !== initialVisibility || imagesChanged
  const canSave = allowEmpty ? isChanged || (files?.imageIds?.length ?? 0) > 0 : Boolean(draft.trim()) || (files?.imageIds?.length ?? 0) > 0

  return (
    <div ref={rootRef} className={cn('p-3', className)} onContextMenu={(e) => e.stopPropagation()}>
      <textarea
        ref={textareaRef}
        rows={effectiveMinRows}
        value={draft}
        disabled={saving}
        onChange={(e) => {
          setDraft(e.target.value)
          autoGrow(e.target)
        }}
        onPaste={(e) => {
          if (!imagesEnabled) return
          const pasted = Array.from(e.clipboardData?.files ?? []).filter((file) => file.type.startsWith('image/'))
          if (pasted.length > 0) {
            e.preventDefault()
            e.stopPropagation()
            imageEditorRef.current?.addFiles(pasted)
          }
        }}
        onKeyDown={(e) => {
          if ((e.metaKey || e.ctrlKey) && e.key === 'Enter') {
            e.preventDefault()
            submit()
          } else if (e.key === 'Escape') {
            if (hasForeignModal(rootRef.current)) return
            e.stopPropagation()
            if (!saving) onCancel()
          }
        }}
        placeholder={placeholder}
        className={cn(
          'w-full resize-none bg-transparent text-sm leading-relaxed outline-none',
          theme === 'reader'
            ? 'text-current placeholder:text-[var(--bd-read-sub)]'
            : 'text-stone-800 placeholder:text-stone-400 dark:text-stone-200',
        )}
      />
      {imagesEnabled && <IdeaImageEditor ref={imageEditorRef} bookVersionId={bookVersionId} targetId={targetId} initialImages={initialImages} disabled={saving} showToolbar={false} onCountChange={setImageCount} onChange={(next, pending) => { setFiles(next); setUploading(pending) }} />}
      {error && <p role="alert" className="mt-2 text-xs text-red-600 dark:text-red-400">{error}</p>}
      <div className={cn(
        'mt-3 flex flex-wrap items-center justify-between gap-2 border-t pt-2.5',
        theme === 'reader' ? 'border-[var(--bd-read-accent)]/25' : 'border-stone-200 dark:border-stone-800',
      )}>
        {(visibilityEligible || imagesEnabled) && <div className="flex min-w-0 items-center gap-3">
          {visibilityEligible && <IdeaVisibilityControl value={visibility} onChange={setVisibility} sourceReadable={sourceReadable ?? false} disabled={saving} />}
          {imagesEnabled && <div className={cn('flex shrink-0 items-center gap-1 text-xs', theme === 'reader' ? 'text-[var(--bd-read-sub)]' : 'text-stone-500 dark:text-stone-400')}>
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
            <span className="whitespace-nowrap tabular-nums">{imageCount} / {IDEA_IMAGE_MAX_COUNT}</span>
          </div>}
        </div>}
        <div className="ml-auto flex shrink-0 items-center gap-2">
          <button
            type="button"
            disabled={saving}
            onClick={onCancel}
            className={cn(
              'rounded-full px-3 py-1.5 text-sm transition-colors hover:bg-stone-500/10 hover:text-current disabled:cursor-not-allowed disabled:opacity-40',
              theme === 'reader' ? 'text-[var(--bd-read-sub)]' : 'text-stone-500 dark:text-stone-400',
            )}
          >
            {_('annotation.cancel')}
          </button>
          <button
            type="button"
            onClick={submit}
            disabled={saving || uploading || !canSave}
            className={cn(
              'rounded-full px-5 py-1.5 text-sm font-medium shadow-xs transition-all enabled:cursor-pointer enabled:hover:opacity-90 enabled:active:scale-95 disabled:cursor-not-allowed',
              saving || uploading || !canSave
                ? 'bg-stone-200 text-stone-400 opacity-60 dark:bg-stone-800 dark:text-stone-500'
                : theme === 'reader'
                  ? 'bg-[var(--bd-read-primary)] text-white'
                  : 'bg-stone-900 text-white dark:bg-white dark:text-stone-900',
            )}
          >
            {_('annotation.save')}
          </button>
        </div>
      </div>
    </div>
  )
}
