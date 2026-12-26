import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { useLocalReader } from '../../reading-data/reader-source-context'
import type { AnnotationRes, AnnotationStyle, AnnotationUpdateReq, SelectionToolbarActionKey } from '@bookdock/shared'
import { DEFAULT_SELECTION_TOOLBAR_ORDER } from '@bookdock/shared'

import { useTranslation } from '@/hooks/useTranslation'
import { getUserErrorNotification } from '@/lib/error-message'
import { notify } from '@/lib/notifications'
import { cn } from '@/lib/utils'
import { getUserDisplayName, useAuthStore } from '@/stores/auth.store'
import { useReaderState } from '../state/reader-state'
import { useReaderApi } from '../hooks/useReaderApi'
import { clearReaderSelection } from '../lib/reader-selection'
import type { SelectionInfo } from '../types'
import { toolbarScrollOffset, translateSelection } from './selection-toolbar-scroll'
import { useAiQuickCommands, type AiQuickCommand } from '../hooks/useAiQuickCommands'
import { useTtsSession } from '../hooks/useTtsSession'
import { useAnnotations, useCreateAnnotation, useDeleteAnnotation, useUpdateAnnotation } from '../hooks/useAnnotations'
import { useIdeaComposer, useReaderIdeas, useToggleIdeaLike } from '../hooks/useIdeas'
import { useUiStore } from '@/stores/ui.store'
import { useViewSettings } from '../view-settings-context'
import ConfirmDialog from '@/components/ui/ConfirmDialog'
import { IdeaOverlay } from './IdeaOverlay'
import type { IdeaEntry } from './IdeaOverlay'
import { IdeaPopover } from './IdeaPopover'
import { NoteEditorPopup } from './NoteEditorPopup'
import {
  COLOR_LABEL_KEYS,
  DEFAULT_IDEA_COLOR,
  HIGHLIGHT_COLORS,
  HIGHLIGHT_STYLES,
  STYLE_LABEL_KEYS,
  getLastHighlightStyle,
  getStyleColor,
  highlightHex,
  popupPosition,
  setLastHighlightStyle,
} from './annotation-colors'
import { AiSparkleIcon, BulbIcon, CopyIcon, DictionaryIcon, ExcerptShareIcon, ReplaceIcon, SearchIcon, StyleGlyph, TranslateIcon, TrashIcon, TtsIcon } from './annotation-icons'

const BAR_WIDTH = 428
const BAR_HEIGHT = 44
const STYLE_WIDTH = 236
const STYLE_HEIGHT = 40
const AI_MENU_WIDTH = 184

interface SelectionToolbarProps {
  bookId: string
  revisionId?: string
  fontStack?: string
  fontCss?: string
}

export function SelectionToolbar({ bookId, revisionId, fontStack, fontCss }: SelectionToolbarProps) {
  const _ = useTranslation()
  const selection = useReaderState((s) => s.selection)
  const viewSettings = useViewSettings()
  const sharedReadingMode = useUiStore((s) => s.readingMode)
  const readingMode = viewSettings?.effective.readingMode ?? sharedReadingMode
  const liveSelection = useRef<{ source: SelectionInfo; value: SelectionInfo; deltaY: number; visible: boolean } | null>(null)
  const setAiContext = useReaderState((s) => s.setAiContext)
  const setAiPendingCommand = useReaderState((s) => s.setAiPendingCommand)
  const currentChapter = useReaderState((s) => s.currentChapter)
  const currentChapterHref = useReaderState((s) => s.currentChapterHref)
  const currentChapterIndex = useReaderState((s) => s.currentChapterIndex)
  const setActiveNavTab = useReaderState((s) => s.setActiveNavTab)
  const setSidebarOpen = useReaderState((s) => s.setSidebarOpen)
  const setPendingSearchQuery = useReaderState((s) => s.setPendingSearchQuery)
  const setNoteEditorRange = useReaderState((s) => s.setNoteEditorRange)
  const setShareTarget = useReaderState((s) => s.setShareTarget)
  const setReplaceTarget = useReaderState((s) => s.setReplaceTarget)
  const setTranslationTarget = useReaderState((s) => s.setTranslationTarget)
  const setDictionaryTarget = useReaderState((s) => s.setDictionaryTarget)
  const { renderer } = useReaderApi()
  const { controller: ttsController } = useTtsSession()
  const user = useAuthStore((s) => s.user)
  const local = useLocalReader()
  const create = useCreateAnnotation(bookId)
  const update = useUpdateAnnotation(bookId)
  const del = useDeleteAnnotation(bookId)
  const { data: annotations } = useAnnotations(bookId, { enabled: !!user || !!local })
  const sharedShowFriendIdeas = useUiStore((state) => state.showFriendIdeas)
  const showFriendIdeas = viewSettings?.effective.showFriendIdeas ?? sharedShowFriendIdeas
  const selectionToolbarOrder = useUiStore((state) => state.selectionToolbarOrder)
  const selectionToolbarHidden = useUiStore((state) => state.selectionToolbarHidden)
  const publicIdeas = useReaderIdeas(bookId, showFriendIdeas, revisionId)
  const composer = useIdeaComposer(bookId, !!user)
  const orphanedKeys = useReaderState((state) => state.orphanedAnnotationKeys)
  const { commands: aiCommands } = useAiQuickCommands()

  const highlightPendingRef = useRef(false)
  const [highlightPending, setHighlightPending] = useState(false)
  const [createdLocal, setCreatedLocal] = useState<AnnotationRes | null>(null)
  const [noteEditing, setNoteEditing] = useState(false)
  const editingVersion = useRef<number | undefined>(undefined)
  const [aiMenuAnchor, setAiMenuAnchor] = useState<{ left: number; top: number; bottom: number } | null>(null)
  const aiMenuButtonRef = useRef<HTMLButtonElement>(null)
  const aiMenuRef = useRef<HTMLDivElement>(null)
  const barRef = useRef<HTMLDivElement>(null)
  const styleRef = useRef<HTMLDivElement>(null)
  const [barSize, setBarSize] = useState({ width: BAR_WIDTH, height: BAR_HEIGHT })
  const [styleSize, setStyleSize] = useState({ width: STYLE_WIDTH, height: STYLE_HEIGHT })
  // A brand-new idea stays local until published — nothing hits the server
  // before the user commits, so cancels leave no placeholder row behind
  const [noteDraft, setNoteDraft] = useState(false)
  const [ideaDetailId, setIdeaDetailId] = useState<string | null>(null)
  const [deleteTarget, setDeleteTarget] = useState<IdeaEntry | null>(null)
  const authorName = getUserDisplayName(user, _('auth.guest'))
  const avatarKey = useAuthStore((s) => s.user?.avatarKey)
  const toggleIdeaLike = useToggleIdeaLike(bookId)

  const iconBtn = (active?: boolean, danger?: boolean) => cn(
    'flex h-9 w-9 shrink-0 items-center justify-center rounded-full transition-colors active:scale-95',
    danger
      ? 'text-red-500 hover:bg-red-500/10 hover:text-red-600'
      : active
        ? 'bg-stone-500/20 text-[var(--bd-read-text)] font-medium shadow-xs'
        : 'text-[var(--bd-read-text)]/75 hover:bg-stone-500/12 hover:text-[var(--bd-read-text)]',
  )
  useEffect(() => {
    setCreatedLocal(null)
    setNoteEditing(false)
    setNoteDraft(false)
    setIdeaDetailId(null)
    setNoteEditorRange(null)
    setAiMenuAnchor(null)
  }, [selection?.cfiRange, setNoteEditorRange])
  useEffect(() => {
    if (!aiMenuAnchor) return
    const dismiss = (event: PointerEvent) => {
      const target = event.target
      if (!(target instanceof Node) || (!aiMenuButtonRef.current?.contains(target) && !aiMenuRef.current?.contains(target))) {
        setAiMenuAnchor(null)
      }
    }
    const closeOnEscape = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setAiMenuAnchor(null)
    }
    document.addEventListener('pointerdown', dismiss, true)
    document.addEventListener('keydown', closeOnEscape)
    return () => {
      document.removeEventListener('pointerdown', dismiss, true)
      document.removeEventListener('keydown', closeOnEscape)
    }
  }, [aiMenuAnchor])

  const created = annotations?.data?.find((a) => a.id === createdLocal?.id) ?? createdLocal
  // Clicking an idea marker (isIdea / initialDetailId) opens the idea popover
  // or overlay. Drag-selecting text always opens the selection / highlight
  // toolbar so users can restyle or delete a highlight even when ideas exist
  // on the same range.
  const allReaderIdeas = publicIdeas.data?.data ?? []
  const publicAtRange = !showFriendIdeas || publicIdeas.isError ? [] : allReaderIdeas.filter((idea) => !idea.own && idea.locationAvailable)
  const existingHighlight = selection
    ? (annotations?.data?.find((a) => a.cfiRange === selection.cfiRange && a.type === 'highlight') ?? null)
    : null
  const existingNote = selection
    ? (annotations?.data?.find((a) => a.cfiRange === selection.cfiRange && a.type === 'note')
      ?? publicAtRange.find((idea) => idea.annotation.cfiRange === selection.cfiRange)?.annotation
      ?? null)
    : null
  const existing = !createdLocal && selection
    ? (selection.isIdea || selection.initialDetailId != null
      ? (existingNote ?? existingHighlight)
      : existingHighlight)
    : null
  const target = created ?? existing
  const hasStyleBar = Boolean(target)
  useLayoutEffect(() => {
    const measure = () => {
      for (const [element, setSize] of [[barRef.current, setBarSize], [styleRef.current, setStyleSize]] as const) {
        if (!element) continue
        const rect = element.getBoundingClientRect()
        if (!rect.width || !rect.height) continue
        // scrollWidth retains the natural action width when a narrow bar scrolls.
        const width = Math.max(rect.width, element.scrollWidth + rect.width - element.clientWidth)
        setSize(previous => previous.width === width && previous.height === rect.height
          ? previous : { width, height: rect.height })
      }
    }
    measure()
    if (typeof ResizeObserver === 'undefined') return
    const observer = new ResizeObserver(measure)
    if (barRef.current) observer.observe(barRef.current)
    if (styleRef.current) observer.observe(styleRef.current)
    return () => observer.disconnect()
  }, [selection?.cfiRange, hasStyleBar, noteEditing])

  const bar = useMemo(() => popupPosition(selection?.rect, barSize.width, barSize.height,
    hasStyleBar ? styleSize.height + 8 : 0, selection?.geometry, styleSize.width),
  [selection, barSize, hasStyleBar, styleSize])

  useLayoutEffect(() => {
    const elements = [barRef.current, styleRef.current].filter((element): element is HTMLDivElement => Boolean(element))
    if (!selection || !barRef.current || noteEditing || target?.type === 'note'
      || readingMode !== 'scroll' || !renderer?.followSelectionScroll) return
    const snapshot = liveSelection.current?.source === selection
      ? translateSelection(liveSelection.current.value, liveSelection.current.deltaY, liveSelection.current.visible) : selection
    const position = popupPosition(snapshot.rect, barSize.width, barSize.height,
      hasStyleBar ? styleSize.height + 8 : 0, snapshot.geometry, styleSize.width)
    const top = hasStyleBar ? Math.min(position.top, position.styleTop) : position.top
    const bottom = hasStyleBar
      ? Math.max(position.top + barSize.height, position.styleTop + styleSize.height)
      : position.top + barSize.height
    const visual = window.visualViewport
    const boundsTop = Math.max(snapshot.geometry?.bounds.top ?? 0, visual?.offsetTop ?? 0) + 8
    const boundsBottom = Math.min(snapshot.geometry
      ? snapshot.geometry.bounds.top + snapshot.geometry.bounds.height : window.innerHeight,
    (visual?.offsetTop ?? 0) + (visual?.height ?? window.innerHeight)) - 8
    barRef.current.style.left = `${position.left}px`
    barRef.current.style.top = `${position.top}px`
    if (styleRef.current) {
      styleRef.current.style.left = `${position.styleLeft}px`
      styleRef.current.style.top = `${position.styleTop}px`
    }
    const stop = renderer.followSelectionScroll((deltaY, visible) => {
      liveSelection.current = { source: selection, value: snapshot, deltaY, visible }
      const offset = toolbarScrollOffset(deltaY, top, bottom, boundsTop, boundsBottom)
      for (const element of elements) {
        element.style.transform = `translateY(${offset}px)`
        element.style.visibility = visible ? '' : 'hidden'
      }
      if (deltaY && aiMenuRef.current) setAiMenuAnchor(null)
    })
    return () => {
      stop()
      for (const element of elements) {
        element.style.transform = ''
        element.style.visibility = ''
      }
    }
  }, [selection, renderer, readingMode, noteEditing, target?.type, barSize, styleSize, hasStyleBar])

  if (!selection || (selection.visible === false && !noteEditing)) return null

  function close() {
    clearReaderSelection(renderer)
  }

  function currentSelection() {
    const live = liveSelection.current
    return live?.source === selection ? translateSelection(live.value, live.deltaY, live.visible) : selection
  }

  async function highlight() {
    if (!selection || highlightPendingRef.current) return
    const snapshot = selection
    highlightPendingRef.current = true
    setHighlightPending(true)
    performance.mark('bd:hl:click')
    const last = getLastHighlightStyle()
    try {
      const promise = create.mutateAsync({
        cfiRange: selection.cfiRange,
        cfiAnchor: selection.cfiRange,
        type: 'highlight',
        revisionId,
        color: last.color,
        style: last.style,
        // rawText keeps block-level line breaks; `text` is whitespace-collapsed
        // and would squash the quote into one paragraph on the idea/share cards
        text: selection.rawText ?? selection.text,
        chapter: currentChapter ?? undefined,
        ...(currentChapterHref ? { chapterHref: currentChapterHref } : {}),
      })
      // The optimistic cache entry (inserted by the mutation's onMutate) is
      // what renders the highlight, so the native selection can go away
      // immediately instead of waiting for the POST round-trip
      renderer?.deselect()
      const res = await promise
      performance.mark('bd:hl:post-done')
      if (useReaderState.getState().selection === snapshot) setCreatedLocal(res.data)
    } catch (err) {
      notify.error(getUserErrorNotification(err, 'annotation.saveFailed'))
    } finally {
      highlightPendingRef.current = false
      setHighlightPending(false)
    }
  }

  async function restyle(patch: { color?: string; style?: AnnotationStyle }) {
    if (!target || highlightPendingRef.current || target.id.startsWith('temp-')) return
    const style = patch.style ?? target.style
    // Each style remembers its own color: switching styles restores that style's color
    const color = patch.color ?? (patch.style ? getStyleColor(style) : target.color)
    setLastHighlightStyle(color, style)
    if (createdLocal && created) setCreatedLocal({ ...created, color, style })
    try {
      await update.mutateAsync({ id: target.id, body: patch.color ? patch : { style, color }, expectedVersion: target.clientVersion })
    } catch (err) {
      notify.error(getUserErrorNotification(err, 'annotation.styleUpdateFailed'))
    }
  }

  async function removeAnnotation(id?: string) {
    const annotationId = id ?? target?.id
    if (!annotationId || highlightPendingRef.current || annotationId.startsWith('temp-')) return
    try {
      const result = await del.mutateAsync(annotationId)
      const isIdea = Boolean(id || target?.type === 'note')
      notify.success({ key: isIdea ? 'annotation.ideaDeleted' : 'annotation.deleted' }, { undo: result?.undo })
      if (createdLocal?.id === annotationId) setCreatedLocal(null)
      // Deleting one of several ideas at the same range drops back to the
      // overlay's list level; only the last remaining idea closes it
      const remaining = id
        ? [...(annotations?.data ?? []), ...publicAtRange.map((idea) => idea.annotation)].filter(
            (a) => a.id !== annotationId && a.type === 'note' && a.cfiRange === selection?.cfiRange,
          )
        : []
      if (remaining.length === 0) close()
      return true
    } catch (err) {
      notify.error(getUserErrorNotification(err, 'annotation.deleteFailed'))
      return false
    }
  }

  function createNote() {
    if (!selection) return
    useReaderState.getState().setSelection(currentSelection())
    setNoteDraft(true)
    // Keep the native selection until the editor closes; clearing it here emits
    // selectionchange and unmounts this toolbar before the popup can render.
    setNoteEditorRange(selection.cfiRange)
    setNoteEditing(true)
  }

  async function handleSaveNote(note: string, visibility?: 'private' | 'shared', files?: Pick<AnnotationUpdateReq, 'imageIds' | 'draftId'>) {
    if (!selection) return
    try {
      if (noteDraft) {
        await create.mutateAsync({
          cfiRange: selection.cfiRange,
          cfiAnchor: selection.cfiRange,
          type: 'note',
          visibility,
          ...files,
          revisionId,
          color: DEFAULT_IDEA_COLOR,
          style: 'underline',
          text: selection.rawText ?? selection.text,
          chapter: currentChapter ?? undefined,
          ...(currentChapterHref ? { chapterHref: currentChapterHref } : {}),
          note: note || undefined,
        })
      } else if (target) {
        await update.mutateAsync({ id: target.id, body: { note: note || undefined, visibility, ...files }, expectedVersion: editingVersion.current })
      }
      close()
    } catch (err) {
      notify.error(getUserErrorNotification(err, 'annotation.saveFailed'))
    }
  }

  function handleCloseNoteEditor() {
    setNoteEditing(false)
    setNoteDraft(false)
    // Without close() the stale selection rect would re-open the bubble once
    // noteEditing resets
    close()
  }

  async function copyText() {
    const text = selection?.rawText || selection?.text
    if (!text) return
    try {
      await navigator.clipboard.writeText(text)
      notify.success({ key: 'reader.copied' })
      // Keep the toolbar open only right after creating a highlight (restyle context)
      if (!createdLocal) close()
    } catch {
      notify.error({ key: 'reader.copyFailed' })
    }
  }

  async function copyNote(entry: IdeaEntry) {
    const text = entry.annotation.note
    if (!text) return
    try {
      await navigator.clipboard.writeText(text)
      notify.success({ key: 'reader.copied' })
    } catch {
      notify.error({ key: 'reader.copyFailed' })
    }
  }

  // Copying inside the idea overlay never dismisses it — the user may copy
  // several fragments from the quote and ideas in one go
  async function copyQuoteText() {
    const text = selection?.rawText || selection?.text
    if (!text) return
    try {
      await navigator.clipboard.writeText(text)
      notify.success({ key: 'reader.copied' })
    } catch {
      notify.error({ key: 'reader.copyFailed' })
    }
  }

  function searchSelection() {
    const text = (selection?.text ?? '').replace(/\s+/g, ' ').trim()
    if (!text) return
    setPendingSearchQuery(text)
    setActiveNavTab('toc')
    setSidebarOpen(true)
    close()
  }

  function runAiCommand(command: AiQuickCommand) {
    if (!selection) return
    setAiContext({
      ...selection,
      chapterIndex: selection.chapterIndex ?? currentChapterIndex ?? undefined,
      chapterTitle: selection.chapterTitle ?? currentChapter ?? undefined,
      ...(currentChapterHref ? { chapterHref: currentChapterHref } : {}),
    })
    setAiPendingCommand(command)
    clearReaderSelection(renderer)
    setAiMenuAnchor(null)
    setActiveNavTab('ai')
    setSidebarOpen(true)
  }

  function openAiChat() {
    if (!selection) return
    setAiContext({
      ...selection,
      chapterIndex: selection.chapterIndex ?? currentChapterIndex ?? undefined,
      chapterTitle: selection.chapterTitle ?? currentChapter ?? undefined,
      ...(currentChapterHref ? { chapterHref: currentChapterHref } : {}),
    })
    setAiPendingCommand(null)
    clearReaderSelection(renderer)
    setAiMenuAnchor(null)
    setActiveNavTab('ai')
    setSidebarOpen(true)
  }

  function toggleAiMenu() {
    if (aiMenuAnchor) {
      setAiMenuAnchor(null)
      return
    }
    const rect = aiMenuButtonRef.current?.getBoundingClientRect()
    if (rect) setAiMenuAnchor({ left: rect.left, top: rect.top, bottom: rect.bottom })
  }

  function readSelection() {
    if (!selection) return
    void ttsController?.start(selection.cfiRange)
    close()
  }

  // Sharing is ephemeral: the card dialog takes the excerpt text and chapter,
  // no annotation is created for a bare selection
  function shareExcerpt(keepOpen = false) {
    if (!selection) return
    setShareTarget({
      text: selection.rawText || selection.text,
      chapter: target?.chapter ?? currentChapter ?? null,
    })
    if (!keepOpen) close()
  }

  function shareIdea(entry: IdeaEntry) {
    setShareTarget({
      text: entry.annotation.text,
      chapter: entry.annotation.chapter ?? currentChapter ?? null,
      note: entry.annotation.note ?? undefined,
      createdAt: entry.annotation.createdAt,
    })
  }

  if (noteEditing) {
    if (!composer.data) return <button onClick={() => void composer.refetch()} className="fixed bottom-6 left-1/2 z-[70] rounded-lg bg-stone-100 p-3 text-sm text-stone-700">{composer.isError ? '想法设置加载失败，点击重试' : '加载想法设置…'}</button>
    return (
      <NoteEditorPopup
        rect={selection.rect}
        geometry={selection.geometry}
        initialNote={noteDraft ? '' : (target?.note ?? '')}
        bookVersionId={local ? undefined : bookId}
        targetId={noteDraft ? undefined : target?.id}
        initialImages={noteDraft ? undefined : target?.images}
        initialVisibility={noteDraft ? composer.data?.data.defaultVisibility : target?.visibility ?? 'private'}
        visibilityEligible={composer.data?.data.eligible}
        sourceReadable={composer.data?.data.sourceReadable}
        onSaveVisibility={handleSaveNote}
        saving={create.isPending || update.isPending}
        onSave={(note, files) => void handleSaveNote(note, undefined, files)}
        onClose={handleCloseNoteEditor}
      />
    )
  }

  // Ideas open the lightweight anchored popover for 1-3 entries in popover
  // mode (escalating to detail/list on demand, or directly for 4+ entries),
  // while desktop sidebar mode opens the side drawer directly.
  if (target?.type === 'note') {
    const atRange = annotations?.data?.filter((a) => a.cfiRange === target.cfiRange && a.type === 'note') ?? []
    const entries: IdeaEntry[] = atRange.map((a) => {
      const pub = allReaderIdeas.find((p) => p.annotation.id === a.id)
      return {
        annotation: a,
        authorId: user?.id,
        authorName,
        authorAvatarKey: avatarKey,
        own: true,
        canDelete: true,
        liked: pub?.liked ?? a.liked ?? false,
        likeCount: pub?.likeCount ?? a.likeCount ?? 0,
        commentCount: pub?.commentCount ?? a.commentCount ?? 0,
        locationAvailable: a.locationAvailable !== false && !orphanedKeys.includes(`${a.cfiRange}|${a.type}`),
      }
    })
    entries.push(...publicAtRange.filter((idea) => idea.annotation.cfiRange === target.cfiRange && !atRange.some((a) => a.id === idea.annotation.id)).map((idea) => ({
      annotation: idea.annotation,
      authorId: idea.author.id,
      authorName: idea.author.name,
      authorAvatarKey: idea.author.avatarKey,
      own: false,
      canDelete: idea.canDelete,
      liked: idea.liked,
      likeCount: idea.likeCount,
      commentCount: idea.commentCount,
      locationAvailable: idea.locationAvailable && !orphanedKeys.includes(`${idea.annotation.cfiRange}|note`),
    })))
    // Only use the anchored popover for a single idea clicked inline in the
    // reading text. Multiple ideas or entries opened from NotesPanel (no inline
    // anchor) open the full IdeaOverlay directly.
    const showPopover =
      !ideaDetailId &&
      !selection.initialDetailId &&
      Boolean(selection.rect || selection.geometry) &&
      entries.length === 1
    const editEntry = (entry: IdeaEntry) => {
      editingVersion.current = entry.annotation.clientVersion
      setCreatedLocal(entry.annotation)
      setNoteEditorRange(entry.annotation.cfiRange)
      setNoteEditing(true)
    }
    return (
      <>
        {showPopover ? (
          <IdeaPopover
            target={selection}
            entry={entries[0]}
            local={Boolean(local)}
            onEdit={editEntry}
            onCopy={(entry) => void copyNote(entry)}
            onShare={shareIdea}
            onDelete={(entry) => setDeleteTarget(entry)}
            onWriteOwnIdea={() => void createNote()}
            onOpenDetail={(entry) => setIdeaDetailId(entry.annotation.id)}
            onClose={close}
          />
        ) : (
          <IdeaOverlay
            bookId={bookId}
            entries={entries}
            quoteText={selection.text}
            initialDetailId={ideaDetailId ?? selection.initialDetailId}
            fontStack={fontStack}
            fontCss={fontCss}
            onCopyQuote={() => void copyQuoteText()}
            onHighlight={() => void highlight()}
            onWriteNote={() => void createNote()}
            onSaveIdea={async (note, visibility, files) => {
              if (!selection) return
              await create.mutateAsync({
                cfiRange: selection.cfiRange,
                cfiAnchor: selection.cfiRange,
                type: 'note',
                visibility,
                ...files,
                revisionId,
                color: DEFAULT_IDEA_COLOR,
                style: 'underline',
                text: selection.rawText ?? selection.text,
                chapter: currentChapter ?? undefined,
                ...(currentChapterHref ? { chapterHref: currentChapterHref } : {}),
                note: note || undefined,
              })
            }}
            defaultVisibility={composer.data?.data.defaultVisibility ?? 'private'}
            visibilityEligible={composer.data?.data.eligible}
            sourceReadable={composer.data?.data.sourceReadable}
            onAiChat={openAiChat}
            onShareQuote={() => shareExcerpt(true)}
            onSearch={searchSelection}
            onCopyNote={(entry) => void copyNote(entry)}
            onShareNote={shareIdea}
            onEdit={editEntry}
            onDelete={(entry) => setDeleteTarget(entry)}
            onToggleLike={local ? undefined : (entry) => {
              toggleIdeaLike.mutate({ ideaId: entry.annotation.id, liked: !entry.liked })
            }}
            onJump={(entry) => { if (entry.locationAvailable !== false && entry.annotation.cfiRange) { void renderer?.display(entry.annotation.cfiRange); close() } }}
            onClose={close}
          />
        )}
        {deleteTarget && <ConfirmDialog title={_('archive.deleteIdeaTitle')} message={_('archive.deleteIdeaMessage')} confirmLabel={_('reader.delete')} confirmVariant="danger" confirmDisabled={del.isPending} onClose={() => { if (!del.isPending) setDeleteTarget(null) }} onConfirm={async () => {
          if (await removeAnnotation(deleteTarget.annotation.id)) setDeleteTarget(null)
        }} />}
      </>
    )
  }

  // Same bubble for a fresh selection and an existing annotation — once a
  // highlight exists the primary action flips from 划线 to 删除划线.
  // Grouped logically: Annotation (highlight/note/copy) -> Lookup (dict/trans/search) -> AI & Audio -> Output
  const actionMap: Record<SelectionToolbarActionKey, { key: string; label: string; icon: React.ReactNode; danger: boolean; onClick: () => void }> = {
    highlight: target
      ? { key: 'delete', label: _('annotation.deleteHighlight'), icon: <TrashIcon />, danger: true, onClick: () => removeAnnotation() }
      : { key: 'highlight', label: _('annotation.drawHighlight'), icon: <StyleGlyph style={getLastHighlightStyle().style} />, danger: false, onClick: highlight },
    note: { key: 'note', label: _('annotation.writeNote'), icon: <BulbIcon />, danger: false, onClick: () => void createNote() },
    copy: { key: 'copy', label: _('annotation.copy'), icon: <CopyIcon />, danger: false, onClick: copyText },
    dictionary: { key: 'dictionary', label: _('dictionary.title'), icon: <DictionaryIcon />, danger: false, onClick: () => {
      if (!selection) return
      setDictionaryTarget(currentSelection())
      close()
    } },
    translate: { key: 'translate', label: _('translation.title'), icon: <TranslateIcon size={18} />, danger: false, onClick: () => {
      if (!selection) return
      setTranslationTarget(currentSelection())
      close()
    } },
    search: { key: 'search', label: _('reader.search'), icon: <SearchIcon />, danger: false, onClick: searchSelection },
    'ai-chat': { key: 'ai-chat', label: _('reader.aiChatSelection'), icon: <AiSparkleIcon size={20} />, danger: false, onClick: openAiChat },
    'ai-commands': { key: 'ai-commands', label: _('reader.aiQuickCommands'), icon: (
      <span className="flex items-center justify-center gap-0.5">
        <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round">
          <path d="m13 2-8 12h7l-1 8 8-12h-7z" />
        </svg>
        <svg className={`h-2 w-2 transition-transform ${aiMenuAnchor ? 'rotate-180' : ''}`} viewBox="0 0 10 10" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <path d="m2.5 3.5 2.5 2.5 2.5-2.5" />
        </svg>
      </span>
    ), danger: false, onClick: toggleAiMenu },
    tts: { key: 'tts', label: _('reader.ttsFromSelection'), icon: <TtsIcon />, danger: false, onClick: readSelection },
    share: { key: 'share', label: _('annotation.shareExcerpt'), icon: <ExcerptShareIcon />, danger: false, onClick: () => shareExcerpt(false) },
    replace: { key: 'replace', label: _('annotation.replace'), icon: <ReplaceIcon />, danger: false, onClick: () => {
      if (!selection) return
      setReplaceTarget(selection)
      close()
    } },
  }

  const baseOrder = selectionToolbarOrder.length > 0 ? selectionToolbarOrder : DEFAULT_SELECTION_TOOLBAR_ORDER
  const visibleKeys = baseOrder.filter((k) => !selectionToolbarHidden.includes(k))
  // When an existing highlight is clicked, ensure delete action is available even if highlight creation is hidden
  const effectiveKeys = [
    ...(target && !visibleKeys.includes('highlight') ? ['highlight' as const] : []),
    ...(visibleKeys.length > 0 ? visibleKeys : ['highlight' as const]),
  ]
  const actions = effectiveKeys.map((k) => actionMap[k]).filter(Boolean)

  return (
    <>
      {target && (
        <div
          ref={styleRef}
          data-reader-selection-toolbar
          onPointerDown={(event) => { if (event.button === 0 && event.pointerType !== 'touch' && (event.target as Element).closest('button')) event.preventDefault() }}
          className="fixed z-[60] flex h-10 w-max max-w-[calc(100vw-1rem)] items-center gap-0.5 overflow-x-auto rounded-2xl border border-[var(--bd-read-accent)]/80 bg-[var(--bd-read-bg)]/95 px-2 text-[var(--bd-read-text)] shadow-[0_2px_6px_rgba(0,0,0,0.06),0_6px_16px_-4px_rgba(0,0,0,0.12)] backdrop-blur-md dark:border-stone-700/80 dark:shadow-[0_4px_24px_rgba(0,0,0,0.65)] dark:ring-1 dark:ring-white/10 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden"
          style={{ left: bar.styleLeft, top: bar.styleTop, maxWidth: bar.styleWidth }}
        >
          {HIGHLIGHT_STYLES.map((s) => (
            <button
              key={s}
              disabled={highlightPending || target.id.startsWith('temp-')}
              onClick={() => restyle({ style: s })}
              className={iconBtn(target.style === s)}
              title={_(STYLE_LABEL_KEYS[s])}
            >
              <StyleGlyph
                style={s}
                active={target.style === s}
                color={target.style === s ? highlightHex(target.color) : undefined}
              />
            </button>
          ))}
          <span className="mx-1 h-5 w-px bg-[var(--bd-read-accent)]/80" />
          {HIGHLIGHT_COLORS.map((c) => {
            const isSelected = target.color === c.name
            const checkmarkStroke = c.name === 'yellow' || c.name === 'green' ? '#1c1917' : '#ffffff'
            return (
              <button
                key={c.name}
                disabled={highlightPending || target.id.startsWith('temp-')}
                onClick={() => restyle({ color: c.name })}
                className={cn(
                  'flex h-8 w-8 shrink-0 items-center justify-center rounded-full transition-transform active:scale-90',
                  isSelected ? 'scale-105' : 'hover:scale-110',
                )}
                title={_(COLOR_LABEL_KEYS[c.name])}
              >
                <span
                  className={cn(
                    'flex h-5 w-5 items-center justify-center rounded-full shadow-[inset_0_0_0_1px_rgba(0,0,0,0.15)] transition-all',
                    isSelected && 'ring-2 ring-stone-400/80 ring-offset-2 ring-offset-[var(--bd-read-bg)] dark:ring-stone-400',
                  )}
                  style={{ backgroundColor: c.hex }}
                >
                  {isSelected && (
                    <svg
                      viewBox="0 0 24 24"
                      width="11"
                      height="11"
                      fill="none"
                      stroke={checkmarkStroke}
                      strokeWidth="3.5"
                      strokeLinecap="round"
                      strokeLinejoin="round"
                      aria-hidden="true"
                    >
                      <path d="m5 13 4 4 10-10" />
                    </svg>
                  )}
                </span>
              </button>
            )
          })}
        </div>
      )}
      <div
        ref={barRef}
        data-reader-selection-toolbar
        onPointerDown={(event) => { if (event.button === 0 && event.pointerType !== 'touch' && (event.target as Element).closest('button')) event.preventDefault() }}
        className="fixed z-[60] flex h-11 w-max max-w-[calc(100vw-1rem)] items-center gap-0.5 overflow-x-auto rounded-2xl border border-[var(--bd-read-accent)]/80 bg-[var(--bd-read-bg)]/95 px-2 text-[var(--bd-read-text)] shadow-[0_2px_8px_rgba(0,0,0,0.08),0_10px_25px_-5px_rgba(0,0,0,0.18)] backdrop-blur-md dark:border-stone-700/80 dark:shadow-[0_4px_24px_rgba(0,0,0,0.65)] dark:ring-1 dark:ring-white/10 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden"
        style={{ left: bar.left, top: bar.top, maxWidth: bar.width }}
      >
        {actions.map((a) => (
          <button
            key={a.key}
            ref={a.key === 'ai-commands' ? aiMenuButtonRef : undefined}
            disabled={(a.key === 'highlight' || a.key === 'delete' || a.key === 'note') && (highlightPending || Boolean(target?.id.startsWith('temp-')))}
            onClick={a.onClick}
            title={a.label}
            aria-haspopup={a.key === 'ai-commands' ? 'menu' : undefined}
            aria-expanded={a.key === 'ai-commands' ? Boolean(aiMenuAnchor) : undefined}
            className={iconBtn(a.key === 'ai-commands' && Boolean(aiMenuAnchor), a.danger)}
          >
            {a.icon}
          </button>
        ))}
      </div>
      {aiMenuAnchor && (
        <div
          ref={aiMenuRef}
          data-reader-selection-toolbar
          onPointerDown={(event) => { if (event.button === 0 && event.pointerType !== 'touch' && (event.target as Element).closest('button')) event.preventDefault() }}
          role="menu"
          data-testid="selection-ai-commands"
          aria-label={_('reader.aiQuickCommands')}
          className="fixed z-[61] overflow-y-auto reader-scrollbar [scrollbar-gutter:stable] rounded-xl border border-[var(--bd-read-accent)]/80 bg-[var(--bd-read-bg)]/95 p-1.5 text-[var(--bd-read-text)] shadow-[0_4px_12px_rgba(0,0,0,0.1),0_12px_28px_-6px_rgba(0,0,0,0.2)] backdrop-blur-md"
          style={{
            left: Math.min(
              Math.max(8, aiMenuAnchor.left - 8),
              Math.max(8, window.innerWidth - AI_MENU_WIDTH - 8),
            ),
            ...(window.innerHeight - aiMenuAnchor.bottom >= 120
              ? { top: aiMenuAnchor.bottom + 6, maxHeight: Math.max(80, window.innerHeight - aiMenuAnchor.bottom - 14) }
              : { bottom: window.innerHeight - aiMenuAnchor.top + 6, maxHeight: Math.max(80, aiMenuAnchor.top - 14) }),
            width: AI_MENU_WIDTH,
          }}
        >
          {aiCommands.length > 0 ? aiCommands.map((command) => (
            <button
              key={command.id}
              type="button"
              role="menuitem"
              onClick={() => runAiCommand(command)}
              className="flex min-h-9 w-full items-center rounded-lg px-3 text-left text-sm text-[var(--bd-read-text)] transition-colors hover:bg-stone-500/10 focus-visible:bg-stone-500/10"
            >
              <span className="min-w-0 flex-1 truncate">{command.name}</span>
            </button>
          )) : (
            <p className="px-3 py-3 text-xs text-[var(--bd-read-sub)]">
              {_('reader.aiPromptsEmpty')}
            </p>
          )}
        </div>
      )}
    </>
  )
}
