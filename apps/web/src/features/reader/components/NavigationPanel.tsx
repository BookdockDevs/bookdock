import { forwardRef, memo, useCallback, useEffect, useImperativeHandle, useLayoutEffect, useMemo, useRef, useState, type CSSProperties } from 'react'
import { createPortal } from 'react-dom'
import { cn } from '@/lib/utils'
import { useTranslation } from '@/hooks/useTranslation'
import { isAccessRevocationError } from '@/lib/error-message'
import QueryErrorState from '@/components/ui/QueryErrorState'
import { useReaderApi } from '../hooks/useReaderApi'
import { useIsTouch } from '../hooks/useIsTouch'
import { captureScrollAnchor, READER_SESSION_ID, restoreScrollAnchor, useReaderState, type SidebarScrollPosition } from '../state/reader-state'
import type { NavTab, SearchResult, SearchStatus } from '../types'
import { useAnnotations, useBatchDeleteAnnotations } from '../hooks/useAnnotations'
import { useBookChapters } from '../hooks/useBookChapters'
import { kindOf, useNotesFilter, type ItemKind } from '../hooks/useNotesFilter'
import { BatchSelectIcon, CloseIcon, DocumentExportIcon, SelectionIcon, TrashIcon } from './annotation-icons'
import ConfirmDialog from '@/components/ui/ConfirmDialog'
import { ExpandingSearchBar } from './ExpandingSearchBar'
import { clearSearchHistory, loadSearchHistory, pushSearchTerm, saveSearchHistory } from '../lib/search-history'
import { formatCardExcerpt } from '../lib/book-search'
import { markEscConsumed } from '../lib/esc-consumed'
import { getUserErrorNotification } from '@/lib/error-message'
import { notify } from '@/lib/notifications'
import AnnotationExportDialog from './AnnotationExportDialog'
import { NotesFilterPanel } from './NotesFilterPanel'
import { NotesPanel } from './NotesPanel'
import StatsPanel from './StatsPanel'
import AiPanel from './AiPanel'

export interface NavigationPanelRef {
  saveScroll: () => void
}

const DISPLAY_TYPES_KEY = 'bd-notes-display-types'
const ALL_KINDS: ItemKind[] = ['highlight', 'idea', 'bookmark']

function loadDisplayTypes(): Set<ItemKind> {
  try {
    const raw = window.localStorage.getItem(DISPLAY_TYPES_KEY)
    if (raw) {
      const parsed: unknown = JSON.parse(raw)
      if (Array.isArray(parsed)) {
        const valid = parsed.filter((k): k is ItemKind => ALL_KINDS.includes(k))
        if (valid.length > 0) return new Set(valid)
      }
    }
  } catch {
    // ignore storage errors
  }
  return new Set(ALL_KINDS)
}

interface TocNode {
  index: number
  label: string
  href: string
  level: number
  displayDepth: number
  children: number[]
  parent: number | null
}

function buildTocTree(items: { label: string; href: string; level: number }[]): TocNode[] {
  const tree: TocNode[] = items.map((item, index) => ({ ...item, index, displayDepth: 0, children: [], parent: null }))
  const stack: number[] = []
  for (let i = 0; i < tree.length; i++) {
    const node = tree[i]
    while (stack.length > 0) {
      const parentIndex = stack[stack.length - 1]
      const parent = tree[parentIndex]
      if (parent.level < node.level) {
        node.parent = parentIndex
        parent.children.push(i)
        break
      }
      stack.pop()
    }
    if (stack.length === 0) {
      node.parent = null
    }
    if (node.children.length > 0 || (i < tree.length - 1 && tree[i + 1].level > node.level)) {
      stack.push(i)
    }
  }
  for (const node of tree) {
    node.displayDepth = node.parent === null ? 1 : tree[node.parent].displayDepth + 1
  }
  return tree
}

function normalizeSearchQuery(q: string, mode: 'contains' | 'regex'): string {
  return mode === 'regex' ? q.trim() : q.replace(/\s+/g, ' ').trim()
}

function computeInitialCollapsed(tree: TocNode[], currentIndex: number): Set<number> {
  const parents = tree.filter((n) => n.children.length > 0)
  if (parents.length === 0) return new Set()

  const currentAncestors = new Set<number>()
  if (currentIndex >= 0 && currentIndex < tree.length) {
    let node: TocNode | undefined = tree[currentIndex]
    while (node) {
      if (node.parent !== null) {
        currentAncestors.add(node.parent)
      }
      node = node.parent !== null ? tree[node.parent] : undefined
    }
  }

  // If no chapter is identified as current yet, expand the first volume
  if (currentAncestors.size === 0 && parents.length > 0) {
    currentAncestors.add(parents[0].index)
  }

  const initial = new Set<number>()
  for (const parent of parents) {
    if (!currentAncestors.has(parent.index)) {
      initial.add(parent.index)
    }
  }
  return initial
}

function getNodeKey(node: TocNode): string {
  return `${node.label}:::${node.href}`
}

function serializeCollapsed(collapsed: Set<number>, tree: TocNode[]): string[] {
  const keys: string[] = []
  for (const idx of collapsed) {
    const node = tree[idx]
    if (node) {
      keys.push(getNodeKey(node))
    }
  }
  return keys
}

function deserializeCollapsed(keys: string[], tree: TocNode[]): Set<number> {
  const keySet = new Set(keys)
  const indices = new Set<number>()
  for (const node of tree) {
    if (keySet.has(getNodeKey(node))) {
      indices.add(node.index)
    }
  }
  return indices
}

interface VolumeHeaderItemProps {
  node: TocNode
  isCurrent: boolean
  isFlashing: boolean
  hasChildren: boolean
  isExpanded: boolean
  isVolume: boolean
  isStuck: boolean
  onRegisterItemRef: (index: number, el: HTMLButtonElement | null) => void
  onItemClick: (node: TocNode) => void
  onExpanderClick: (e: React.MouseEvent, index: number) => void
  t: (key: string) => string
}

const VolumeHeaderItem = memo(function VolumeHeaderItem({
  node,
  isCurrent,
  isFlashing,
  hasChildren,
  isExpanded,
  isVolume,
  isStuck,
  onRegisterItemRef,
  onItemClick,
  onExpanderClick,
  t,
}: VolumeHeaderItemProps) {
  const isStickyVolume = isVolume && isExpanded
  const handleRef = useCallback((el: HTMLButtonElement | null) => {
    onRegisterItemRef(node.index, el)
  }, [node.index, onRegisterItemRef])

  return (
    <div
      className={cn(
        isStickyVolume && 'sticky top-0 z-10 -ml-2 -mr-3 pl-2 pr-3 transition-shadow duration-200',
        isStickyVolume && isStuck && 'shadow-[0_4px_16px_-2px_rgba(0,0,0,0.08)] dark:shadow-[0_4px_16px_-2px_rgba(0,0,0,0.36)]',
      )}
      style={isStickyVolume ? { backgroundColor: 'var(--bd-read-panel-bg)' } : undefined}
    >
      <button
        ref={handleRef}
        onClick={() => onItemClick(node)}
        className={cn(
          'group relative flex w-full items-center gap-1.5 rounded-lg py-1.5 pr-2 text-left text-sm transition-colors',
          isCurrent
            ? cn(
                'font-medium text-current ring-inset',
                isFlashing
                  ? 'bg-stone-500/25 ring-2 ring-stone-500/40 shadow-sm transition-all duration-300'
                  : 'bg-stone-500/12 ring-1 ring-stone-500/20 transition-all duration-300',
              )
            : isVolume
              ? 'font-semibold text-current hover:bg-stone-500/10'
              : 'text-[var(--bd-read-sub)] hover:bg-stone-500/5 hover:text-current',
        )}
        style={{ paddingLeft: `${(node.displayDepth - 1) * 14 + 8}px` }}
        title={node.label}
      >
        {isCurrent && (
          <span className="absolute left-1 top-1.5 bottom-1.5 w-1 rounded-full bg-[var(--bd-read-primary,#3b82f6)]" aria-hidden="true" />
        )}
        {hasChildren ? (
          <svg
            onClick={(e) => onExpanderClick(e, node.index)}
            className={cn('h-3.5 w-3.5 shrink-0 cursor-pointer text-[var(--bd-read-sub)] transition-transform duration-200', isExpanded && 'rotate-90')}
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth="2.5"
            strokeLinecap="round"
            strokeLinejoin="round"
            aria-label={isExpanded ? t('reader.collapseAll') : t('reader.expandAll')}
          >
            <path d="M9 18l6-6-6-6" />
          </svg>
        ) : (
          <span className="w-3.5 shrink-0" />
        )}
        <span className="flex-1 truncate">{node.label}</span>
        {isVolume && (
          <span
            className="pointer-events-none absolute right-1.5 top-1/2 -translate-y-1/2 flex items-center pl-6 pr-1.5 text-xs text-[var(--bd-read-sub)] opacity-0 transition-opacity duration-150 group-hover:opacity-100 group-focus-visible:opacity-100 tabular-nums"
            style={{
              background: 'linear-gradient(to right, transparent 0px, color-mix(in srgb, var(--color-stone-500, #78716c) 10%, var(--bd-read-panel-bg)) 20px, color-mix(in srgb, var(--color-stone-500, #78716c) 10%, var(--bd-read-panel-bg)) 100%)',
            }}
          >
            {node.children.length} {t('reader.chapters')}
          </span>
        )}
      </button>
      {isStickyVolume && isStuck && (
        <div
          className="pointer-events-none absolute left-0 right-0 top-full h-2.5 bg-gradient-to-b from-[var(--bd-read-panel-bg)] to-transparent"
          aria-hidden="true"
        />
      )}
    </div>
  )
})

// A located row counts as placed only inside the upper-half comfort zone.
// Merely visible at the bottom edge still lacks following context, so it
// gets pulled up to the 1/4 landing spot instead of staying put.
// Exception: when the container is scrolled to the bottom (or cannot scroll
// further), any fully visible row counts as placed so tail chapters commit
// their position and do not leave lastScrolledIndex stale.
function isTocRowPlaced(
  rowTop: number,
  viewportTop: number,
  viewportBottom: number,
  topInset: number,
  container?: HTMLElement | null,
): boolean {
  if (rowTop >= viewportTop + topInset && rowTop + 32 <= viewportBottom - (viewportBottom - viewportTop) * 0.5) {
    return true
  }
  if (
    container &&
    container.scrollTop > 0 &&
    container.scrollHeight > container.clientHeight &&
    Math.ceil(container.scrollTop + container.clientHeight) >= container.scrollHeight - 4 &&
    rowTop >= viewportTop + topInset &&
    rowTop + 32 <= viewportBottom + 4
  ) {
    return true
  }
  return false
}

interface NavigationPanelProps {  bookId: string
  open: boolean
  tocPositionReady?: boolean
  locked?: boolean
  sidebarWidth?: number
  statsDisabled?: boolean
  guestReadOnly?: boolean
  footerVisible?: boolean
  mobileDockVisible?: boolean
  onFooterSummon?: (summon: boolean) => void
  onClose?: () => void
}

export const NavigationPanel = memo(forwardRef<NavigationPanelRef, NavigationPanelProps>(function NavigationPanel(
  { bookId, open, tocPositionReady = true, locked, sidebarWidth, statsDisabled, guestReadOnly = false, footerVisible: _footerVisible = true, mobileDockVisible = false, onFooterSummon: _onFooterSummon, onClose },
  ref,
) {
  const _ = useTranslation()
  const isTouch = useIsTouch()
  const tab = useReaderState((s) => s.activeNavTab)
  const tocItems = useReaderState((s) => s.tocItems)
  const tocBookId = useReaderState((s) => s.tocBookId)
  const currentChapter = useReaderState((s) => s.currentChapter)
  const currentChapterHref = useReaderState((s) => s.currentChapterHref)
  const currentChapterIndex = useReaderState((s) => s.currentChapterIndex)
  const pendingNavigationHref = useReaderState((s) => s.pendingNavigationHref)
  const setPendingTocHref = useReaderState((s) => s.setPendingTocHref)
  const setPendingNavigationHref = useReaderState((s) => s.setPendingNavigationHref)
  const setSidebarScrollPosition = useReaderState((s) => s.setSidebarScrollPosition)
  const { renderer } = useReaderApi()
  const annotationsQuery = useAnnotations(bookId, { enabled: !guestReadOnly })
  const { data: annotations } = annotationsQuery
  const chaptersQuery = useBookChapters(bookId)

  const listRef = useRef<HTMLDivElement>(null)
  const itemRefs = useRef<Map<number, HTMLButtonElement>>(new Map())
  const volumeLiRefs = useRef<Map<number, HTMLLIElement>>(new Map())
  const [stuckVolumeIndex, setStuckVolumeIndex] = useState<number | null>(null)
  const rememberedScrollPositions = useReaderState.getState().sidebarScrollPositions[bookId] ?? {}
  // Only a position saved during this page load is fresh enough to replay. A
  // cross-session reopen replays a stale viewport while the current chapter
  // matches the remembered index, which would satisfy the auto-scroll guard
  // without any scroll ever happening.
  const rememberedTocPosition = rememberedScrollPositions.toc
  const tocPositionFresh = rememberedTocPosition?.sessionId === READER_SESSION_ID
  const savedScrollTop = useRef<Partial<Record<NavTab, number>>>({
    toc: tocPositionFresh ? rememberedTocPosition?.top : undefined,
    notes: rememberedScrollPositions.notes?.top,
    stats: rememberedScrollPositions.stats?.top,
    ai: rememberedScrollPositions.ai?.top,
  })
  // A stale (cross-session) position must neither replay its viewport nor
  // satisfy the auto-scroll guard: the reopen earns its own locate scroll.
  // A fresh (same-session) position replays exactly and suppresses it.
  const lastScrolledIndex = useRef<number | null>(tocPositionFresh ? (rememberedTocPosition?.currentIndex ?? null) : null)
  const savedTocPosition = useRef(tocPositionFresh ? rememberedTocPosition : undefined)
  const savedNotesPosition = useRef(rememberedScrollPositions.notes)
  const savedAiPosition = useRef(rememberedScrollPositions.ai)
  const locateFrame = useRef<number | null>(null)
  const hasPositioned = useRef(false)
  const collapsedRef = useRef<Set<number>>(new Set())
  const treeRef = useRef<TocNode[]>([])

  const rememberSidebarScroll = useCallback((tabToRemember: NavTab, top: number, index?: number, persist = true) => {
    savedScrollTop.current[tabToRemember] = top
    const position: SidebarScrollPosition = {
      top,
      ...(tabToRemember === 'toc' && index !== undefined && index >= 0 ? { currentIndex: index } : {}),
    }
    if (tabToRemember === 'toc') {
      const anchor = captureScrollAnchor(listRef.current, '[data-toc-href]', 'tocHref', 40)
      const collapsedKeys = serializeCollapsed(collapsedRef.current, treeRef.current)
      savedTocPosition.current = {
        ...position,
        collapsedKeys,
        ...(anchor ? { anchorHref: anchor.id, anchorOffset: anchor.offset } : {}),
      }
      if (persist) setSidebarScrollPosition(bookId, tabToRemember, savedTocPosition.current)
    } else if (tabToRemember === 'notes') {
      const anchor = captureScrollAnchor(listRef.current, '[data-note-id]', 'noteId', 0)
      savedNotesPosition.current = {
        ...position,
        ...(anchor ? { anchorId: anchor.id, anchorOffset: anchor.offset } : {}),
      }
      if (persist) setSidebarScrollPosition(bookId, tabToRemember, savedNotesPosition.current)
    } else if (persist) setSidebarScrollPosition(bookId, tabToRemember, position)
  }, [bookId, setSidebarScrollPosition])

  const rememberAiScroll = useCallback((position: SidebarScrollPosition) => {
    savedScrollTop.current.ai = position.top
    savedAiPosition.current = position
    setSidebarScrollPosition(bookId, 'ai', position)
  }, [bookId, setSidebarScrollPosition])

  const annotationItems = useMemo(() => annotations?.data ?? [], [annotations?.data])
  const [displayTypes, setDisplayTypes] = useState<Set<ItemKind>>(loadDisplayTypes)
  const notesFilter = useNotesFilter(annotationItems, displayTypes)
  const [notesSearchExpanded, setNotesSearchExpanded] = useState(false)
  const [statsAddSignal, setStatsAddSignal] = useState(0)
  const [notesFilterOpen, setNotesFilterOpen] = useState(false)
  const [notesSelectionMode, setNotesSelectionMode] = useState(false)
  const [allNotesExpanded, setAllNotesExpanded] = useState(false)
  const notesFilterBtnRef = useRef<HTMLButtonElement>(null)

  function toggleAllNotesExpand() {
    setAllNotesExpanded((prev) => !prev)
  }

  useEffect(() => {
    try {
      window.localStorage.setItem(DISPLAY_TYPES_KEY, JSON.stringify(Array.from(displayTypes)))
    } catch {
      // ignore storage errors
    }
  }, [displayTypes])

  function toggleDisplayType(kind: ItemKind) {
    setDisplayTypes((prev) => {
      const next = new Set(prev)
      if (next.has(kind)) next.delete(kind)
      else next.add(kind)
      return next
    })
  }

  function resetNotesFilter() {
    notesFilter.reset()
    setDisplayTypes(new Set(ALL_KINDS))
  }

  function toggleNotesSearchBar() {
    if (notesSearchExpanded) {
      setNotesSearchExpanded(false)
      setNotesFilterOpen(false)
      notesFilter.setQuery('')
    } else {
      setNotesSearchExpanded(true)
    }
  }

  const [selectedNoteIds, setSelectedNoteIds] = useState<Set<string>>(new Set())
  const [notesExportOpen, setNotesExportOpen] = useState(false)
  const [batchDeleteConfirmOpen, setBatchDeleteConfirmOpen] = useState(false)
  const batchDeleteMutation = useBatchDeleteAnnotations(bookId)
  const batchDeleteLock = useRef(false)

  async function handleBatchDelete() {
    if (selectedNoteIds.size === 0 || batchDeleteLock.current) return
    batchDeleteLock.current = true
    try {
      const result = await batchDeleteMutation.mutateAsync(Array.from(selectedNoteIds))
      // The batch endpoint reports only counts; keep the selection on a
      // partial failure so the surviving items stay visible and retryable.
      if (result.failed === 0) setSelectedNoteIds(new Set())
      setBatchDeleteConfirmOpen(false)
      if (result.failed > 0) {
        const showResult = result.succeeded > 0 ? notify.warning : notify.error
        showResult({ key: 'annotation.batchDeletePartial', params: { succeeded: result.succeeded, failed: result.failed } }, { undo: result.undo })
      } else notify.success({ key: 'annotation.batchDeleted', params: { count: result.succeeded } }, { undo: result.undo })
    } catch (error) {
      notify.error(getUserErrorNotification(error, 'annotation.deleteFailed'))
    } finally {
      batchDeleteLock.current = false
    }
  }

  function enterNotesSelectionMode() {
    setSelectedNoteIds(new Set(notesFilter.filtered.map((item) => item.id)))
    setNotesSelectionMode(true)
  }

  function exitNotesSelectionMode() {
    setNotesSelectionMode(false)
    setSelectedNoteIds(new Set())
    setNotesExportOpen(false)
    setBatchDeleteConfirmOpen(false)
  }

  function selectAllNotes() {
    const visibleIds = notesFilter.filtered.map((item) => item.id)
    const allSelected = visibleIds.length > 0 && visibleIds.every((id) => selectedNoteIds.has(id))
    setSelectedNoteIds((prev) => {
      const next = new Set(prev)
      for (const id of visibleIds) {
        if (allSelected) next.delete(id)
        else next.add(id)
      }
      return next
    })
  }

  function toggleSelectNote(id: string) {
    setSelectedNoteIds((prev) => {
      const next = new Set(prev)
      if (next.has(id)) next.delete(id)
      else next.add(id)
      return next
    })
  }

  const notesSelectionState = useMemo(() => {
    const visible = notesFilter.filtered
    if (visible.length === 0) return 'none'
    if (visible.every((item) => selectedNoteIds.has(item.id))) return 'all'
    if (visible.some((item) => selectedNoteIds.has(item.id))) return 'partial'
    return 'none'
  }, [notesFilter.filtered, selectedNoteIds])

  const hasExpandableNotes = useMemo(() => {
    return notesFilter.filtered.some((a) => {
      const kind = kindOf(a)
      if (kind === 'idea') {
        return (
          (a.note?.length ?? 0) > 60 ||
          (a.note?.includes('\n') ?? false) ||
          (a.text?.length ?? 0) > 40 ||
          (a.text?.includes('\n') ?? false)
        )
      }
      if (kind === 'highlight') {
        return (a.text?.length ?? 0) > 65 || (a.text?.includes('\n') ?? false)
      }
      return false
    })
  }, [notesFilter.filtered])

  useEffect(() => {
    if (tab !== 'notes' && notesSelectionMode) {
      exitNotesSelectionMode()
    }
  }, [tab, notesSelectionMode])

  const tocChapters = useMemo(() => {
    const currentBookTocItems = tocBookId === null || tocBookId === bookId ? tocItems : []
    if (currentBookTocItems.length) {
      return currentBookTocItems.map((item) => ({ ...item, level: item.level ?? 1 }))
    }
    if (chaptersQuery.data?.data?.length) {
      return chaptersQuery.data.data.map((c, i) => ({ label: c.title, href: c.href ?? `chapter:${i}`, level: c.level }))
    }
    return []
  }, [bookId, chaptersQuery.data, tocBookId, tocItems])

  const tree = useMemo(() => buildTocTree(tocChapters), [tocChapters])
  treeRef.current = tree
  const chapterOrder = useMemo(() => tocChapters.map((c) => ({ label: c.label, href: c.href })), [tocChapters])
  const chapterOrderReady = tocBookId === bookId && chapterOrder.length > 0
  const rootNodes = useMemo(() => tree.filter((n) => n.parent === null), [tree])

  const currentIndex = useMemo(() => {
    if (pendingNavigationHref) {
      const idx = tree.findIndex((n) => n.href === pendingNavigationHref)
      if (idx >= 0) return idx
    }
    if (currentChapterHref) {
      const idx = tree.findIndex((n) => n.href === currentChapterHref)
      if (idx >= 0) return idx
    }
    if (currentChapter) {
      const trimmed = currentChapter.trim()
      let idx = tree.findIndex((n) => n.label.trim() === trimmed)
      if (idx < 0) {
        idx = tree.findIndex((n) => {
          const label = n.label.trim()
          return label.includes(trimmed) || trimmed.includes(label)
        })
      }
      if (idx >= 0) return idx
    }
    // The renderer index is a spine index, while `tree` also contains volume
    // nodes. Use it only when no TOC label is available to avoid highlighting
    // the next chapter after a volume header.
    return currentChapterIndex !== null && currentChapterIndex >= 0 && currentChapterIndex < tree.length
      ? currentChapterIndex
      : -1
  }, [currentChapter, currentChapterHref, currentChapterIndex, pendingNavigationHref, tree])

  const handleRegisterItemRef = useCallback((index: number, el: HTMLButtonElement | null) => {
    if (el) itemRefs.current.set(index, el)
    else itemRefs.current.delete(index)
  }, [])

  const handleRegisterVolumeLiRef = useCallback((index: number, el: HTMLLIElement | null) => {
    if (el) volumeLiRefs.current.set(index, el)
    else volumeLiRefs.current.delete(index)
  }, [])

  const scrollDebounceTimer = useRef<ReturnType<typeof setTimeout> | null>(null)
  const stuckVolumeRaf = useRef<number | null>(null)

  useEffect(() => () => {
    if (scrollDebounceTimer.current) clearTimeout(scrollDebounceTimer.current)
    if (stuckVolumeRaf.current !== null) cancelAnimationFrame(stuckVolumeRaf.current)
    if (locateFrame.current !== null) cancelAnimationFrame(locateFrame.current)
    if (savedTocPosition.current) setSidebarScrollPosition(bookId, 'toc', savedTocPosition.current)
    if (savedNotesPosition.current) setSidebarScrollPosition(bookId, 'notes', savedNotesPosition.current)
    if (savedAiPosition.current) setSidebarScrollPosition(bookId, 'ai', savedAiPosition.current)
    const statsTop = savedScrollTop.current.stats
    if (statsTop !== undefined) setSidebarScrollPosition(bookId, 'stats', { top: statsTop })
  }, [bookId, setSidebarScrollPosition])

  useImperativeHandle(ref, () => ({
    saveScroll: () => {
      if (scrollDebounceTimer.current) {
        clearTimeout(scrollDebounceTimer.current)
        scrollDebounceTimer.current = null
      }
      const container = listRef.current
      if (container && open && container.clientHeight > 0 && tab !== 'ai') {
        savedScrollTop.current[tab] = container.scrollTop
        rememberSidebarScroll(tab, container.scrollTop, tab === 'toc' ? currentIndex : undefined)
      }
    },
  }), [currentIndex, open, rememberSidebarScroll, tab])

  const rememberedCollapsedKeys = rememberedTocPosition?.collapsedKeys

  const [collapsed, setCollapsed] = useState<Set<number>>(() => {
    if (rememberedCollapsedKeys !== undefined && tree.length > 0) {
      return deserializeCollapsed(rememberedCollapsedKeys, tree)
    }
    return computeInitialCollapsed(tree, currentIndex)
  })
  const isInitiallyReady = tree.length > 0 && (rememberedCollapsedKeys !== undefined || currentIndex >= 0 || tocPositionReady)
  const initializedTreeRef = useRef(isInitiallyReady)
  useEffect(() => {
    if (initializedTreeRef.current || tree.length === 0) return
    if (rememberedCollapsedKeys !== undefined) {
      initializedTreeRef.current = true
      setCollapsed(deserializeCollapsed(rememberedCollapsedKeys, tree))
    } else if (currentIndex >= 0 || tocPositionReady) {
      initializedTreeRef.current = true
      setCollapsed(computeInitialCollapsed(tree, currentIndex))
    }
  }, [tree, currentIndex, rememberedCollapsedKeys, tocPositionReady])
  collapsedRef.current = collapsed
  const scrollAnchorRef = useRef<{ index: number; visualTop: number } | null>(null)

  const [query, setQuery] = useState('')
  const [searchExpanded, setSearchExpanded] = useState(false)
  const searchInputRef = useRef<HTMLInputElement>(null)
  /** Book-search mode: results overlay the TOC list while the bar is open with a query */
  const searchActive = searchExpanded && query.trim().length > 0

  // Highlights follow the search bar's visibility: collapsing hides them while
  // the cached matches survive, so reopening restores the highlights instantly
  useEffect(() => {
    renderer?.setSearchHighlightsVisible(searchExpanded)
  }, [searchExpanded, renderer])

  useEffect(() => {
    const toggleSearch = () => setSearchExpanded((expanded) => !expanded)
    window.addEventListener('bd-reader-search', toggleSearch)
    return () => window.removeEventListener('bd-reader-search', toggleSearch)
  }, [])

  useEffect(() => {
    if (tab === 'toc' && searchExpanded) {
      searchInputRef.current?.focus()
    }
  }, [tab, searchExpanded])

  // Tracks whether the current-chapter TOC entry is inside the scroll
  // viewport; drives the "locate current chapter" button in the header.
  // Sampling is deferred until startup positioning has placed the list
  // (tocPlaced) and suppressed while a programmatic locate scroll is in
  // flight (locating): before that, the list sits at a known-wrong scroll
  // offset, so the raw observation only produces a show-then-hide flash.
  const [currentInView, setCurrentInView] = useState(true)
  const [locating, setLocating] = useState(false)
  const [tocPlaced, setTocPlaced] = useState(false)

  useEffect(() => {
    if (tab !== 'toc' || !open || currentIndex < 0 || searchExpanded || !tocPlaced || locating) return
    const item = itemRefs.current.get(currentIndex)
    const container = listRef.current
    if (!item) {
      setCurrentInView(false)
      return
    }
    if (!container || typeof IntersectionObserver === 'undefined') return
    const observer = new IntersectionObserver(
      (entries) => setCurrentInView(entries[0]?.isIntersecting ?? true),
      { root: container },
    )
    observer.observe(item)
    return () => observer.disconnect()
  }, [tab, open, currentIndex, searchExpanded, tocPlaced, locating, collapsed, tree])

  const showLocate = tab === 'toc' && currentIndex >= 0 && !searchExpanded && tocPlaced && !locating && !currentInView

  const [flashChapterIndex, setFlashChapterIndex] = useState<number | null>(null)
  const [locateRequest, setLocateRequest] = useState(0)
  const handledLocateRequest = useRef(0)
  const flashTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null)

  useEffect(() => {
    return () => {
      if (flashTimerRef.current) clearTimeout(flashTimerRef.current)
    }
  }, [])

  // Same landing spot as the chapter-change auto-scroll: item at top 1/4 of the viewport
  const scrollToCurrentChapter = useCallback((smooth = true) => {
    const item = itemRefs.current.get(currentIndex)
    const container = listRef.current
    if (!item || !container) return
    setLocating(true)
    const containerRect = container.getBoundingClientRect()
    // Deferred descendants can have stale bounds; the stable row stays in flow.
    const row = item.closest('li') ?? item
    const itemRect = row.getBoundingClientRect()
    const target = Math.max(0, container.scrollTop + (itemRect.top - containerRect.top) - container.clientHeight * 0.25)
    if (locateFrame.current !== null) cancelAnimationFrame(locateFrame.current)
    if (typeof container.scrollTo === 'function') {
      container.scrollTo({ top: target, behavior: smooth ? 'smooth' : 'instant' })
    } else {
      item.scrollIntoView({ block: 'start', behavior: smooth ? 'smooth' : 'instant' })
    }
    const started = performance.now()
    let previousTop = container.scrollTop
    let stableFrames = 0
    const settle = () => {
      stableFrames = Math.abs(container.scrollTop - previousTop) < 0.5 ? stableFrames + 1 : 0
      previousTop = container.scrollTop
      if (stableFrames < 3 && performance.now() - started < 1500) {
        locateFrame.current = requestAnimationFrame(settle)
        return
      }
      const bounds = row.getBoundingClientRect()
      const viewport = container.getBoundingClientRect()
      const topInset = tree[currentIndex]?.parent === null ? 0 : 40
      if (!isTocRowPlaced(bounds.top, viewport.top, viewport.bottom, topInset, container)) {
        container.scrollTop = Math.max(0, container.scrollTop + bounds.top - viewport.top - container.clientHeight * 0.25)
      }
      const finalBounds = row.getBoundingClientRect()
      if (isTocRowPlaced(finalBounds.top, viewport.top, viewport.bottom, topInset, container)) {
        lastScrolledIndex.current = currentIndex
        hasPositioned.current = true
      }
      locateFrame.current = null
      setLocating(false)
      rememberSidebarScroll('toc', container.scrollTop, lastScrolledIndex.current ?? undefined)
    }
    locateFrame.current = requestAnimationFrame(settle)

    // Trigger pulse/flash highlight on the located chapter
    setFlashChapterIndex(currentIndex)
    if (flashTimerRef.current) clearTimeout(flashTimerRef.current)
    flashTimerRef.current = setTimeout(() => {
      setFlashChapterIndex(null)
    }, 1200)
  }, [currentIndex, rememberSidebarScroll, tree])

  const cancelLocate = useCallback(() => {
    if (locateFrame.current === null) return
    cancelAnimationFrame(locateFrame.current)
    locateFrame.current = null
    setLocating(false)
    // Snap instantly to the intended landing spot instead of halting mid-flight:
    // halting here used to record the chapter as positioned while the viewport
    // sat at an arbitrary offset (which the unmount flush then persisted, so
    // reopening restored the interrupted offset forever). The snap is one-shot;
    // manual browsing right after is unaffected.
    const item = itemRefs.current.get(currentIndex)
    const container = listRef.current
    if (item && container) {
      const row = item.closest('li') ?? item
      const itemRect = row.getBoundingClientRect()
      const containerRect = container.getBoundingClientRect()
      const target = Math.max(0, container.scrollTop + (itemRect.top - containerRect.top) - container.clientHeight * 0.25)
      if (typeof container.scrollTo === 'function') {
        container.scrollTo({ top: target, behavior: 'instant' })
      } else {
        item.scrollIntoView({ block: 'start', behavior: 'instant' })
      }
      rememberSidebarScroll('toc', container.scrollTop, currentIndex)
    } else if (container) {
      container.scrollTo?.({ top: container.scrollTop, behavior: 'instant' })
    }
    lastScrolledIndex.current = currentIndex
    hasPositioned.current = true
  }, [currentIndex, rememberSidebarScroll])

  // Collapsing only hides the bar — query and results survive the round trip,
  // so reopening restores the search instantly instead of re-running it.
  function toggleSearchBar() {
    setSearchExpanded((v) => !v)
  }

  function collapseSearchBar() {
    setSearchExpanded(false)
  }

  const hasMultiLevel = useMemo(() => tree.some((n) => n.children.length > 0), [tree])
  const allParentCollapsed = useMemo(() => {
    const parents = tree.filter((n) => n.children.length > 0)
    return parents.length > 0 && parents.every((n) => collapsed.has(n.index))
  }, [tree, collapsed])
  const volumeIndices = useMemo(() => {
    return tree.filter((n) => n.displayDepth === 1 && n.children.length > 0).map((n) => n.index)
  }, [tree])

  const prevChapterIndexRef = useRef<number | null>(null)

  // Auto-expand path to current chapter when chapter changes during reading.
  useEffect(() => {
    if (!open || tab !== 'toc' || currentIndex < 0) return
    if (prevChapterIndexRef.current === null) {
      prevChapterIndexRef.current = currentIndex
      return
    }
    if (prevChapterIndexRef.current === currentIndex) return
    prevChapterIndexRef.current = currentIndex

    const next = new Set<number>()
    let node: TocNode | undefined = tree[currentIndex]
    while (node) {
      if (node.parent !== null) {
        next.add(node.parent)
      }
      node = node.parent !== null ? tree[node.parent] : undefined
    }
    setCollapsed((prev) => {
      if (next.size === 0) return prev
      let hasCollapsedAncestor = false
      for (const n of next) {
        if (prev.has(n)) {
          hasCollapsedAncestor = true
          break
        }
      }
      if (!hasCollapsedAncestor) return prev
      const merged = new Set(prev)
      for (const n of next) merged.delete(n)
      collapsedRef.current = merged
      const container = listRef.current
      if (container) {
        rememberSidebarScroll('toc', container.scrollTop, currentIndex)
      }
      return merged
    })
  }, [currentIndex, tree, open, tab, rememberSidebarScroll])

  const updateCollapsed = useCallback((updater: (prev: Set<number>) => Set<number>) => {
    setCollapsed((prev) => {
      const next = updater(prev)
      collapsedRef.current = next
      const container = listRef.current
      if (container) {
        rememberSidebarScroll('toc', container.scrollTop, currentIndex)
      }
      return next
    })
  }, [currentIndex, rememberSidebarScroll])

  const goTo = useCallback((href: string) => {
    setPendingNavigationHref(href)
    // Clicks can land while the book is still mounting — queue the jump for
    // Reader instead of dropping it. The directory keeps the clicked item
    // highlighted independently of when relocation confirms the destination.
    if (renderer) void renderer.display(href)
    else setPendingTocHref(href)
    if (!locked && isTouch) onClose?.()
  }, [isTouch, locked, onClose, renderer, setPendingNavigationHref, setPendingTocHref])

  const handleItemClick = useCallback((node: TocNode) => {
    goTo(node.href)
    if (node.children.length > 0) {
      updateCollapsed((prev) => {
        if (!prev.has(node.index)) return prev
        const next = new Set(prev)
        next.delete(node.index)
        return next
      })
    }
  }, [goTo, updateCollapsed])

  const handleExpanderClick = useCallback((e: React.MouseEvent, index: number) => {
    e.stopPropagation()
    const container = listRef.current
    const itemEl = itemRefs.current.get(index)
    if (container && itemEl) {
      const containerRect = container.getBoundingClientRect()
      const itemRect = itemEl.getBoundingClientRect()
      const isDockedAtTop = stuckVolumeIndex === index || itemRect.top <= containerRect.top + 4
      scrollAnchorRef.current = {
        index,
        visualTop: isDockedAtTop ? 0 : Math.max(0, itemRect.top - containerRect.top),
      }
    }
    updateCollapsed((prev) => {
      const next = new Set(prev)
      if (next.has(index)) next.delete(index)
      else next.add(index)
      return next
    })
  }, [stuckVolumeIndex, updateCollapsed])

  function toggleAllCollapse() {
    const container = listRef.current
    if (container && tab === 'toc') {
      let anchorIndex: number | null = null
      if (stuckVolumeIndex !== null && itemRefs.current.has(stuckVolumeIndex)) {
        anchorIndex = stuckVolumeIndex
      } else if (currentIndex >= 0 && tree[currentIndex]?.parent !== null) {
        anchorIndex = tree[currentIndex].parent
      }
      if (anchorIndex === null) {
        const cTop = container.getBoundingClientRect().top
        for (const vIdx of volumeIndices) {
          const el = itemRefs.current.get(vIdx)
          if (!el) continue
          if (el.getBoundingClientRect().bottom > cTop) {
            anchorIndex = vIdx
            break
          }
        }
      }
      if (anchorIndex !== null) {
        const itemEl = itemRefs.current.get(anchorIndex)
        if (itemEl) {
          const containerRect = container.getBoundingClientRect()
          const itemRect = itemEl.getBoundingClientRect()
          const isDockedAtTop = stuckVolumeIndex === anchorIndex || itemRect.top <= containerRect.top + 4
          scrollAnchorRef.current = {
            index: anchorIndex,
            visualTop: isDockedAtTop ? 0 : Math.max(0, itemRect.top - containerRect.top),
          }
        }
      }
    }
    if (allParentCollapsed) {
      updateCollapsed(() => new Set())
      return
    }
    const parentIndices = tree.filter((n) => n.children.length > 0).map((n) => n.index)
    updateCollapsed((prev) => {
      const next = new Set(prev)
      for (const i of parentIndices) next.add(i)
      return next
    })
  }

  const updateStuckVolume = useCallback(() => {
    const container = listRef.current
    if (!container || tab !== 'toc' || searchExpanded) {
      setStuckVolumeIndex((prev) => (prev !== null ? null : prev))
      return
    }
    if (container.scrollTop <= 2 || volumeIndices.length === 0) {
      setStuckVolumeIndex((prev) => (prev !== null ? null : prev))
      return
    }

    const cTop = container.getBoundingClientRect().top
    let activeStuckIndex: number | null = null

    for (const vIdx of volumeIndices) {
      if (collapsed.has(vIdx)) continue
      const el = volumeLiRefs.current.get(vIdx)
      if (!el) continue
      const rect = el.getBoundingClientRect()
      if (rect.top <= cTop + 1 && rect.bottom > cTop + 28) {
        activeStuckIndex = vIdx
        break
      }
    }

    setStuckVolumeIndex((prev) => (prev !== activeStuckIndex ? activeStuckIndex : prev))
  }, [tab, searchExpanded, volumeIndices, collapsed])

  const scheduleUpdateStuckVolume = useCallback(() => {
    if (stuckVolumeRaf.current !== null) return
    stuckVolumeRaf.current = requestAnimationFrame(() => {
      stuckVolumeRaf.current = null
      updateStuckVolume()
    })
  }, [updateStuckVolume])

  useLayoutEffect(() => {
    const anchor = scrollAnchorRef.current
    if (!anchor || tab !== 'toc' || !listRef.current) return
    scrollAnchorRef.current = null
    const container = listRef.current
    const itemEl = itemRefs.current.get(anchor.index)
    if (!itemEl) return
    const containerRect = container.getBoundingClientRect()
    const itemRect = itemEl.getBoundingClientRect()
    const currentVisualTop = itemRect.top - containerRect.top
    const delta = currentVisualTop - anchor.visualTop
    if (Math.abs(delta) > 0.5) {
      container.scrollTop += delta
      rememberSidebarScroll('toc', container.scrollTop, tab === 'toc' ? currentIndex : undefined, false)
    }
    updateStuckVolume()
  }, [collapsed, currentIndex, rememberSidebarScroll, tab, updateStuckVolume])

  // Remember each scrollable side page independently so switching tabs does not
  // move the user to a different position when they return.
  function handleScroll() {
    const container = listRef.current
    if (container && container.clientHeight > 0 && open && tab !== 'ai' && !(tab === 'toc' && searchExpanded) && locateFrame.current === null) {
      rememberSidebarScroll(tab, container.scrollTop, tab === 'toc' ? currentIndex : undefined, false)
      if (scrollDebounceTimer.current) clearTimeout(scrollDebounceTimer.current)
      scrollDebounceTimer.current = setTimeout(() => {
        rememberSidebarScroll(tab, container.scrollTop, tab === 'toc' ? currentIndex : undefined)
      }, 150)
      if (tab === 'toc') scheduleUpdateStuckVolume()
    }
  }

  useEffect(() => {
    if (tab === 'toc' && open && !searchExpanded) {
      const timer = setTimeout(() => {
        updateStuckVolume()
      }, 220)
      return () => clearTimeout(timer)
    }
  }, [tab, open, searchExpanded, updateStuckVolume])

  // On reopen or tab change, restore the saved side-page position. When the
  // chapter changes, the TOC auto-scroll effect below takes precedence.
  // useLayoutEffect restores before paint so the panel doesn't flash at the wrong position.
  const restoredPanel = useRef<NavTab | null>(null)
  useLayoutEffect(() => {
    const container = listRef.current
    if (!container || !open || (tab === 'toc' && searchExpanded)) {
      restoredPanel.current = null
      return
    }
    if (tab === 'ai' || restoredPanel.current === tab) {
      if (tab === 'toc') setTocPlaced(true)
      return
    }
    const sameSessionTocReady = tab === 'toc'
      && tocPositionFresh
      && tocBookId === bookId
      && tocItems.length > 0
      && savedScrollTop.current.toc !== undefined
      && currentIndex >= 0
      && currentIndex === lastScrolledIndex.current
    if (tab === 'toc' && ((!tocPositionReady && !sameSessionTocReady) || !tocItems.length || (tocBookId !== null && tocBookId !== bookId))) {
      if (tab === 'toc' && tocPositionReady && !tocItems.length) setTocPlaced(true)
      return
    }
    const saved = savedScrollTop.current[tab]
    if (tab === 'toc') {
      if (saved !== undefined && currentIndex === lastScrolledIndex.current) {
        const position = savedTocPosition.current
        const anchorIndex = position?.anchorHref ? tree.findIndex((node) => node.href === position.anchorHref) : -1
        const anchor = itemRefs.current.get(anchorIndex)?.closest('li') ?? null
        restoreScrollAnchor(container, saved, anchor, position?.anchorOffset)
        restoredPanel.current = tab
        hasPositioned.current = true
        setTocPlaced(true)
      } else if (tocPositionReady && (currentIndex < 0 || currentIndex === lastScrolledIndex.current)) {
        setTocPlaced(true)
      }
      return
    }
    if (tab === 'notes') {
      if (annotationsQuery.isLoading && !annotations?.data) return
      const position = savedNotesPosition.current
      const anchor = position?.anchorId
        ? Array.from(container.querySelectorAll<HTMLElement>('[data-note-id]'))
            .find((el) => el.dataset.noteId === position.anchorId) ?? null
        : null
      restoreScrollAnchor(container, saved ?? 0, anchor, position?.anchorOffset)
      restoredPanel.current = tab
      return
    }
    container.scrollTop = saved ?? 0
    restoredPanel.current = tab
  }, [annotations?.data, annotationsQuery.isLoading, bookId, currentIndex, open, searchExpanded, tab, tocBookId, tocItems.length, tocPositionFresh, tocPositionReady, tree])

  // The parsed TOC is authoritative; a synthesized tree must not consume startup positioning.
  useEffect(() => {
    if (tab !== 'toc' || !open || currentIndex < 0 || searchExpanded || (!tocPositionReady && !pendingNavigationHref)) return
    if (!tocItems.length || (tocBookId !== null && tocBookId !== bookId)) return
    if (currentIndex === lastScrolledIndex.current) {
      setTocPlaced(true)
      return
    }
    const item = itemRefs.current.get(currentIndex)
    const container = listRef.current
    if (!item || !container) {
      if (tocPositionReady) setTocPlaced(true)
      return
    }
    const bounds = (item.closest('li') ?? item).getBoundingClientRect()
    const viewport = container.getBoundingClientRect()
    const topInset = tree[currentIndex]?.parent === null ? 0 : 40
    if (lastScrolledIndex.current !== null && isTocRowPlaced(bounds.top, viewport.top, viewport.bottom, topInset, container)) {
      lastScrolledIndex.current = currentIndex
      hasPositioned.current = true
      rememberSidebarScroll('toc', container.scrollTop, currentIndex)
      setTocPlaced(true)
      return
    }
    scrollToCurrentChapter(hasPositioned.current)
    restoredPanel.current = 'toc'
    setTocPlaced(true)
    return () => {
      if (locateFrame.current !== null) cancelAnimationFrame(locateFrame.current)
      locateFrame.current = null
      setLocating(false)
    }
  }, [bookId, tab, open, currentIndex, collapsed, searchExpanded, scrollToCurrentChapter, rememberSidebarScroll, tocBookId, tocItems.length, tocPositionReady, pendingNavigationHref, tree])

  useEffect(() => {
    if (locateRequest === handledLocateRequest.current) return
    handledLocateRequest.current = locateRequest
    if (!open || tab !== 'toc' || searchExpanded) return
    scrollToCurrentChapter()
    return () => {
      if (locateFrame.current !== null) cancelAnimationFrame(locateFrame.current)
      locateFrame.current = null
      setLocating(false)
    }
  }, [locateRequest, open, tab, searchExpanded, scrollToCurrentChapter])

  const pendingSearchQuery = useReaderState((s) => s.pendingSearchQuery)
  const setPendingSearchQuery = useReaderState((s) => s.setPendingSearchQuery)

  // "Search selection" from the toolbar lands here
  useEffect(() => {
    if (pendingSearchQuery == null) return
    const normalized = pendingSearchQuery.replace(/\s+/g, ' ').trim()
    setQuery(normalized)
    setSearchExpanded(true)
    setPendingSearchQuery(null)
  }, [pendingSearchQuery, setPendingSearchQuery])
  const [searchResults, setSearchResults] = useState<SearchResult[]>([])
  const [searching, setSearching] = useState(false)
  const [searchProgress, setSearchProgress] = useState<number | null>(null)
  const [searchStatus, setSearchStatus] = useState<SearchStatus>({ truncated: false, incomplete: false })
  const [searchIndex, setSearchIndex] = useState(-1)
  const autoJumpOnCompleteRef = useRef(false)
  const [searchScope, setSearchScope] = useState<'book' | 'chapter'>('book')
  const [searchMatchCase, setSearchMatchCase] = useState(false)
  const [searchMode, setSearchMode] = useState<'contains' | 'regex'>('contains')
  const searchGenRef = useRef(0)
  const normalizedSearchQuery = normalizeSearchQuery(query, searchMode)
  const currentSearchKey = `${searchScope}:${searchMode}:${searchMatchCase}:${normalizedSearchQuery}`
  const [executedSearchKey, setExecutedSearchKey] = useState<string | null>(null)
  const isSearchPending = normalizedSearchQuery.length > 0 && (searching || executedSearchKey !== currentSearchKey)
  // Search-history chips are per-book, deduped, and capped at 10;
  // only completed searches with hits are recorded
  const [searchHistory, setSearchHistory] = useState<string[]>(() => loadSearchHistory(bookId))
  // Mirror of `open` for the debounced search: `open` is deliberately out of
  // the effect deps (reopening must not re-run the search), so the timer
  // checks this ref to avoid searching in the background while closed
  const openRef = useRef(open)
  openRef.current = open
  // Same trick for `tab`: switching to notes and back must keep the cached
  // results, so the debounced effect reads the tab through this ref instead
  const tabRef = useRef(tab)
  tabRef.current = tab

  // Consecutive matches from the same chapter collapse into one group, in book order
  const resultGroups = useMemo(() => {
    const groups: { chapter: string | null; items: SearchResult[] }[] = []
    for (const r of searchResults) {
      const chapter = r.chapter ?? null
      const last = groups[groups.length - 1]
      if (last && last.chapter === chapter) last.items.push(r)
      else groups.push({ chapter, items: [r] })
    }
    return groups
  }, [searchResults])

  const [collapsedSearchChapters, setCollapsedSearchChapters] = useState<Set<string>>(new Set())
  const searchItemRefs = useRef<Map<number, HTMLButtonElement>>(new Map())
  const searchChapterHeaderRefs = useRef<Map<string, HTMLDivElement>>(new Map())
  const searchScrollAnchorRef = useRef<{ chapterKey: string; visualTop: number } | null>(null)

  const allSearchChaptersCollapsed = useMemo(() => {
    const namedGroups = resultGroups.filter((g) => g.chapter)
    if (namedGroups.length === 0) return false
    return namedGroups.every((g) => collapsedSearchChapters.has(g.chapter!))
  }, [resultGroups, collapsedSearchChapters])

  const toggleAllSearchCollapse = useCallback(() => {
    const container = listRef.current
    if (container) {
      const cTop = container.getBoundingClientRect().top
      let anchorKey: string | null = null
      for (const group of resultGroups) {
        if (!group.chapter) continue
        const el = searchChapterHeaderRefs.current.get(group.chapter)
        if (!el) continue
        if (el.getBoundingClientRect().bottom > cTop) {
          anchorKey = group.chapter
          break
        }
      }
      if (anchorKey) {
        const el = searchChapterHeaderRefs.current.get(anchorKey)
        if (el) {
          const containerRect = container.getBoundingClientRect()
          const headerRect = el.getBoundingClientRect()
          const isDockedAtTop = headerRect.top <= containerRect.top + 4
          searchScrollAnchorRef.current = {
            chapterKey: anchorKey,
            visualTop: isDockedAtTop ? 0 : Math.max(0, headerRect.top - containerRect.top),
          }
        }
      }
    }
    if (allSearchChaptersCollapsed) {
      setCollapsedSearchChapters(new Set())
    } else {
      const allKeys = new Set<string>()
      for (const g of resultGroups) {
        if (g.chapter) allKeys.add(g.chapter)
      }
      setCollapsedSearchChapters(allKeys)
    }
  }, [allSearchChaptersCollapsed, resultGroups])

  const toggleSearchChapterCollapse = useCallback((key: string) => {
    const container = listRef.current
    const headerEl = searchChapterHeaderRefs.current.get(key)
    if (container && headerEl) {
      const containerRect = container.getBoundingClientRect()
      const headerRect = headerEl.getBoundingClientRect()
      const isDockedAtTop = headerRect.top <= containerRect.top + 4
      searchScrollAnchorRef.current = {
        chapterKey: key,
        visualTop: isDockedAtTop ? 0 : Math.max(0, headerRect.top - containerRect.top),
      }
    }
    setCollapsedSearchChapters((prev) => {
      const next = new Set(prev)
      if (next.has(key)) next.delete(key)
      else next.add(key)
      return next
    })
  }, [])

  useLayoutEffect(() => {
    const anchor = searchScrollAnchorRef.current
    if (!anchor || !listRef.current || !searchExpanded) return
    searchScrollAnchorRef.current = null
    const container = listRef.current
    const headerEl = searchChapterHeaderRefs.current.get(anchor.chapterKey)
    if (!headerEl) return
    const containerRect = container.getBoundingClientRect()
    const headerRect = headerEl.getBoundingClientRect()
    const currentVisualTop = headerRect.top - containerRect.top
    const delta = currentVisualTop - anchor.visualTop
    if (Math.abs(delta) > 0.5) {
      container.scrollTop += delta
    }
  }, [collapsedSearchChapters, searchExpanded])

  async function doSearch() {
    const trimmed = normalizeSearchQuery(query, searchMode)
    if (!trimmed || !renderer?.search) return
    const gen = ++searchGenRef.current
    const thisSearchKey = `${searchScope}:${searchMode}:${searchMatchCase}:${trimmed}`
    setSearching(true)
    setSearchProgress(0)
    setSearchStatus({ truncated: false, incomplete: false })
    setSearchResults([])
    setSearchIndex(-1)
    setCollapsedSearchChapters(new Set())
    try {
      const results = await renderer.search(
        trimmed,
        { scope: searchScope, matchCase: searchMatchCase, mode: searchMode },
        (partial, progress, status) => {
          if (gen !== searchGenRef.current) return
          setSearchResults(partial)
          setSearchProgress(progress)
          if (status) setSearchStatus(status)
        },
      )
      if (gen !== searchGenRef.current) return
      setSearchResults(results)
      setExecutedSearchKey(thisSearchKey)
      if (results.length > 0) {
        setSearchHistory((prev) => {
          const next = pushSearchTerm(prev, query.trim())
          saveSearchHistory(bookId, next)
          return next
        })
        if (autoJumpOnCompleteRef.current) {
          autoJumpOnCompleteRef.current = false
          setSearchIndex(0)
          scrollSearchResultIntoView(0)
          void renderer.display(results[0].cfi)
          if (!locked && isTouch) onClose?.()
        }
      }
    } finally {
      if (gen === searchGenRef.current) {
        setSearching(false)
        setSearchProgress(null)
      }
    }
  }

  function clearSearch() {
    autoJumpOnCompleteRef.current = false
    setQuery('')
    setSearchResults([])
    searchGenRef.current++
    setSearching(false)
    setExecutedSearchKey(null)
    setSearchProgress(null)
    setSearchStatus({ truncated: false, incomplete: false })
    setSearchIndex(-1)
    setCollapsedSearchChapters(new Set())
    renderer?.clearSearch()
  }

  function exitSearch() {
    clearSearch()
    setSearchExpanded(false)
  }

  const scrollSearchResultIntoView = useCallback((index: number, retries = 3) => {
    requestAnimationFrame(() => {
      const container = listRef.current
      if (!container) return
      const el = searchItemRefs.current.get(index)
      if (!el) {
        if (retries > 0) {
          scrollSearchResultIntoView(index, retries - 1)
        }
        return
      }
      const cRect = container.getBoundingClientRect()
      const eRect = el.getBoundingClientRect()
      const topLimit = cRect.top + 40
      const bottomLimit = cRect.bottom - 10

      if (eRect.top < topLimit) {
        container.scrollTop += (eRect.top - topLimit)
      } else if (eRect.bottom > bottomLimit) {
        container.scrollTop += (eRect.bottom - bottomLimit)
      }
    })
  }, [])

  // Navigate to a result — via list click or the prev/next card — keeping the
  // pointer in sync so "next" always continues from what's on screen
  function goToResult(index: number) {
    const r = searchResults[index]
    if (!r) return
    setSearchIndex(index)
    if (r.chapter) {
      setCollapsedSearchChapters((prev) => {
        if (!prev.has(r.chapter!)) return prev
        const next = new Set(prev)
        next.delete(r.chapter!)
        return next
      })
    }
    scrollSearchResultIntoView(index)
    void renderer?.display(r.cfi)
    if (!locked && isTouch) onClose?.()
  }

  function handleNextResult() {
    if (searchResults.length === 0) return
    const nextIndex = searchIndex < 0 ? 0 : (searchIndex + 1) % searchResults.length
    goToResult(nextIndex)
  }

  function handlePrevResult() {
    if (searchResults.length === 0) return
    const prevIndex = searchIndex < 0 ? searchResults.length - 1 : (searchIndex - 1 + searchResults.length) % searchResults.length
    goToResult(prevIndex)
  }

  // Search as you type, debounced. Invalid regex just yields no results.
  // `open` and `tab` stay out of the deps: state survives while the panel is
  // closed or another tab is active, so returning here renders the cached
  // results instantly instead of re-searching.
  useEffect(() => {
    if (tabRef.current !== 'toc' || !open) return
    if (!normalizeSearchQuery(query, searchMode)) {
      setSearchResults([])
      setExecutedSearchKey(null)
      return
    }
    const timer = setTimeout(() => {
      if (openRef.current) void doSearch()
    }, 400)
    return () => clearTimeout(timer)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [query, searchScope, searchMode, searchMatchCase])

  function renderSubtree(nodes: number[]) {
    return (
      <ul className="space-y-0.5">
        {nodes.map((index) => {
          const node = tree[index]
          const isCurrent = index === currentIndex
          const isFlashing = index === flashChapterIndex
          const hasChildren = node.children.length > 0
          const isExpanded = !collapsed.has(index)
          const hidden = node.parent !== null && collapsed.has(node.parent)
          if (hidden) return null

          const isVolume = node.displayDepth === 1 && hasChildren

          return (
            <li
              key={index}
              data-toc-href={node.href}
              ref={
                isVolume
                  ? (el) => handleRegisterVolumeLiRef(index, el)
                  : undefined
              }
              className={cn(
                isVolume && 'mt-1.5 first:mt-0',
                !hasChildren && 'h-8 [content-visibility:auto] [contain-intrinsic-size:0_32px]',
              )}
            >
              <VolumeHeaderItem
                node={node}
                isCurrent={isCurrent}
                isFlashing={isFlashing}
                hasChildren={hasChildren}
                isExpanded={isExpanded}
                isVolume={isVolume}
                isStuck={isVolume && isExpanded && stuckVolumeIndex === index}
                onRegisterItemRef={handleRegisterItemRef}
                onItemClick={handleItemClick}
                onExpanderClick={handleExpanderClick}
                t={_}
              />
              {hasChildren && isExpanded && renderSubtree(node.children)}
            </li>
          )
        })}
      </ul>
    )
  }

  return (
    <div data-sidebar-panel="true" className="flex h-full flex-col">
      {tab === 'notes' && notesSelectionMode ? (
        <div
          className="sticky top-0 z-10 flex h-12 items-center border-b border-[var(--bd-read-accent)] px-3"
          style={{ backgroundColor: 'var(--bd-read-panel-bg)' }}
        >
          <button
            type="button"
            onClick={selectAllNotes}
            title={_('annotation.selectAll')}
            aria-label={_('annotation.selectAll')}
            className="flex items-center gap-2 rounded-lg px-2 py-1 text-xs text-[var(--bd-read-sub)] hover:bg-stone-500/10 hover:text-current transition-colors"
          >
            <SelectionIcon state={notesSelectionState} />
            <span className="tabular-nums font-medium text-current">
              {_('annotation.exportSelected', { n: selectedNoteIds.size })}
            </span>
          </button>

          <div className="ml-auto flex items-center gap-1.5 shrink-0">
            {<button
              type="button"
              onClick={() => setNotesExportOpen(true)}
              disabled={selectedNoteIds.size === 0}
              title={_('annotation.exportTitle')}
              aria-label={_('annotation.exportTitle')}
              className="flex h-7 w-7 items-center justify-center rounded-lg text-[var(--bd-read-sub)] hover:bg-stone-500/10 hover:text-current disabled:opacity-35 transition-colors"
            >
              <DocumentExportIcon size={16} />
            </button>}
            <button
              type="button"
              onClick={() => setBatchDeleteConfirmOpen(true)}
              disabled={selectedNoteIds.size === 0}
              title={_('annotation.batchDelete')}
              aria-label={_('annotation.batchDelete')}
              className="flex h-7 w-7 items-center justify-center rounded-lg text-[var(--bd-read-sub)] hover:bg-red-500/10 hover:text-red-500 disabled:opacity-35 transition-colors"
            >
              <TrashIcon size={16} />
            </button>
            <button
              type="button"
              onClick={exitNotesSelectionMode}
              title={_('annotation.cancel')}
              aria-label={_('annotation.cancel')}
              className="ml-1 flex h-7 w-7 items-center justify-center rounded-lg text-[var(--bd-read-sub)] hover:bg-stone-500/10 hover:text-current transition-colors"
            >
              <CloseIcon size={16} />
            </button>
          </div>
        </div>
      ) : tab !== 'ai' && (
        <div
          className="sticky top-0 z-10 flex h-12 items-center border-b border-[var(--bd-read-accent)] px-3"
          style={{ backgroundColor: 'var(--bd-read-panel-bg)' }}
        >
          {tab === 'toc' && searchExpanded ? (
            <div className="flex items-center gap-2 min-w-0">
              <span className="text-sm font-semibold text-current">{_('reader.search')}</span>
              <button
                type="button"
                onClick={() => setSearchScope((s) => (s === 'book' ? 'chapter' : 'book'))}
                title={searchScope === 'book' ? _('reader.searchScopeBook') : _('reader.searchScopeChapter')}
                aria-label={searchScope === 'book' ? _('reader.searchScopeBook') : _('reader.searchScopeChapter')}
                className="flex h-7 w-7 items-center justify-center rounded-lg text-[var(--bd-read-sub)] transition-all hover:bg-stone-500/10 hover:text-current active:scale-95"
              >
                {searchScope === 'book' ? (
                  <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                    <path d="M2 3h6a4 4 0 0 1 4 4v14a3 3 0 0 0-3-3H2z" />
                    <path d="M22 3h-6a4 4 0 0 0-4 4v14a3 3 0 0 1 3-3h7z" />
                  </svg>
                ) : (
                  <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                    <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
                    <path d="M14 2v6h6M9 13h6M9 17h4" />
                  </svg>
                )}
              </button>
            </div>
          ) : tab === 'toc' ? (
            <div className="flex items-center gap-1.5 min-w-0">
              <span className="text-sm font-semibold text-current">{_('reader.toc')}</span>
              {tree.length > 0 && (
                <span className="inline-flex items-center rounded-full bg-stone-500/10 px-1.5 py-0.5 text-[11px] font-medium tabular-nums text-[var(--bd-read-sub)]">
                  {tree.length}
                </span>
              )}
            </div>
          ) : tab === 'notes' ? (
            <div className="flex items-center gap-1.5 min-w-0">
              <span className="text-sm font-semibold text-current">{_('reader.notes')}</span>
              {annotationItems.length > 0 && (
                <span className="inline-flex items-center rounded-full bg-stone-500/10 px-1.5 py-0.5 text-[11px] font-medium tabular-nums text-[var(--bd-read-sub)]">
                  {notesFilter.filtered.length !== annotationItems.length
                    ? `${notesFilter.filtered.length}/${annotationItems.length}`
                    : annotationItems.length}
                </span>
              )}
            </div>
          ) : tab === 'stats' ? (
            <div className="flex items-center gap-1.5 min-w-0">
              <span className="text-sm font-semibold text-current">{_('reader.stats')}</span>
            </div>
          ) : (
            <span className="text-sm font-semibold text-current">
              {_('reader.ai')}
            </span>
          )}

          <div className="ml-auto flex items-center gap-1 shrink-0">
            {tab === 'toc' && searchExpanded ? (
              <>
                {/* Result counts arrive a beat after the bar opens, so this button appears
                    mid-session. It sits leftmost in the right-aligned group: inserting it
                    there only claims free space, while inserting it to the right of Aa / .*
                    would shove those buttons sideways. */}
                {searchActive && resultGroups.filter((g) => g.chapter).length > 1 && (
                  <button
                    type="button"
                    onClick={toggleAllSearchCollapse}
                    title={allSearchChaptersCollapsed ? _('reader.expandAll') : _('reader.collapseAll')}
                    aria-label={allSearchChaptersCollapsed ? _('reader.expandAll') : _('reader.collapseAll')}
                    className="flex h-7 w-7 items-center justify-center rounded-lg text-[var(--bd-read-sub)] hover:bg-stone-500/10 hover:text-current transition-colors active:scale-95"
                  >
                    {allSearchChaptersCollapsed ? (
                      <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round">
                        <path d="m7 15 5 5 5-5" />
                        <path d="m7 9 5-5 5 5" />
                      </svg>
                    ) : (
                      <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round">
                        <path d="m7 20 5-5 5 5" />
                        <path d="m7 4 5 5 5-5" />
                      </svg>
                    )}
                  </button>
                )}
                <button
                  type="button"
                  onClick={() => setSearchMatchCase((v) => !v)}
                  title={_('reader.searchMatchCase')}
                  aria-label={_('reader.searchMatchCase')}
                  className={cn(
                    'flex h-7 px-1.5 items-center justify-center rounded-lg text-xs font-semibold font-mono transition-colors active:scale-95',
                    searchMatchCase
                      ? 'bg-[var(--bd-read-primary)]/20 text-[var(--bd-read-primary)]'
                      : 'text-[var(--bd-read-sub)] hover:bg-stone-500/10 hover:text-current',
                  )}
                >
                  Aa
                </button>
                <button
                  type="button"
                  onClick={() => setSearchMode((m) => (m === 'regex' ? 'contains' : 'regex'))}
                  title={_('reader.searchModeRegex')}
                  aria-label={_('reader.searchModeRegex')}
                  className={cn(
                    'flex h-7 px-1.5 items-center justify-center rounded-lg text-xs font-mono font-bold transition-colors active:scale-95',
                    searchMode === 'regex'
                      ? 'bg-[var(--bd-read-primary)]/20 text-[var(--bd-read-primary)]'
                      : 'text-[var(--bd-read-sub)] hover:bg-stone-500/10 hover:text-current',
                  )}
                >
                  .*
                </button>
                <button
                  type="button"
                  onClick={collapseSearchBar}
                  title={_('reader.backToToc')}
                  aria-label={_('reader.backToToc')}
                  className="flex h-7 w-7 items-center justify-center rounded-lg text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/10 hover:text-current active:scale-95"
                >
                  <CloseIcon size={16} />
                </button>
              </>
            ) : null}
            {/* Appears only once the reader scrolls away from the current chapter, so it
                must sit left of the always-present toggle: the group is right-aligned, and a
                late insertion anywhere further right would shift its neighbours sideways. */}
            {showLocate && (
              <button
                type="button"
                onClick={() => {
                  updateCollapsed((prev) => {
                    const next = new Set(prev)
                    let parent = tree[currentIndex]?.parent
                    while (parent != null) {
                      next.delete(parent)
                      parent = tree[parent]?.parent
                    }
                    return next
                  })
                  setLocateRequest((request) => request + 1)
                }}
                title={_('reader.locateChapter')}
                aria-label={_('reader.locateChapter')}
                className="flex h-7 w-7 items-center justify-center rounded-lg text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/10 hover:text-current"
              >
                <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round">
                  <circle cx="12" cy="12" r="7" />
                  <circle cx="12" cy="12" r="1.5" fill="currentColor" stroke="none" />
                  <path d="M12 2v3M12 19v3M2 12h3M19 12h3" />
                </svg>
              </button>
            )}
            {tab === 'toc' && !searchExpanded && hasMultiLevel && (
              <button
                type="button"
                onClick={toggleAllCollapse}
                className="flex h-7 w-7 items-center justify-center rounded-lg text-[var(--bd-read-sub)] hover:bg-stone-500/10 hover:text-current transition-colors"
                aria-label={allParentCollapsed ? _('reader.expandAll') : _('reader.collapseAll')}
                title={allParentCollapsed ? _('reader.expandAll') : _('reader.collapseAll')}
              >
                {allParentCollapsed ? (
                  <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round">
                    <path d="m7 15 5 5 5-5" />
                    <path d="m7 9 5-5 5 5" />
                  </svg>
                ) : (
                  <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round">
                    <path d="m7 20 5-5 5 5" />
                    <path d="m7 4 5 5 5-5" />
                  </svg>
                )}
              </button>
            )}
            {tab === 'toc' && !searchExpanded && (
              <button
                type="button"
                onClick={toggleSearchBar}
                title={_('reader.search')}
                aria-label={_('reader.search')}
                className="flex h-7 w-7 items-center justify-center rounded-lg text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/10 hover:text-current"
              >
                <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round">
                  <circle cx="11" cy="11" r="7" />
                  <path d="m20 20-3.5-3.5" />
                </svg>
              </button>
            )}
            {tab === 'notes' && hasExpandableNotes && (
              <button
                type="button"
                onClick={toggleAllNotesExpand}
                className="flex h-7 w-7 items-center justify-center rounded-lg text-[var(--bd-read-sub)] hover:bg-stone-500/10 hover:text-current transition-colors"
                aria-label={allNotesExpanded ? _('reader.collapseAll') : _('reader.expandAll')}
                title={allNotesExpanded ? _('reader.collapseAll') : _('reader.expandAll')}
              >
                {allNotesExpanded ? (
                  <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round">
                    <path d="m7 15 5 5 5-5" />
                    <path d="m7 9 5-5 5 5" />
                  </svg>
                ) : (
                  <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round">
                    <path d="m7 20 5-5 5 5" />
                    <path d="m7 4 5 5 5-5" />
                  </svg>
                )}
              </button>
            )}
            {tab === 'notes' && (
              <button
                type="button"
                onClick={toggleNotesSearchBar}
                title={_('reader.search')}
                aria-label={_('reader.search')}
                className={cn(
                  'flex h-7 w-7 items-center justify-center rounded-lg transition-colors',
                  notesSearchExpanded
                    ? 'bg-stone-500/10 text-current'
                    : 'text-[var(--bd-read-sub)] hover:bg-stone-500/10 hover:text-current',
                )}
              >
                <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round">
                  <circle cx="11" cy="11" r="7" />
                  <path d="m20 20-3.5-3.5" />
                </svg>
              </button>
            )}
            {tab === 'notes' && (
              <button
                ref={notesFilterBtnRef}
                type="button"
                onClick={() => setNotesFilterOpen((v) => !v)}
                title={_('annotation.filter')}
                aria-label={_('annotation.filter')}
                className={cn(
                  'relative flex h-7 w-7 items-center justify-center rounded-lg transition-colors',
                  notesFilterOpen || notesFilter.hasActiveFilter || displayTypes.size < ALL_KINDS.length
                    ? 'bg-stone-500/10 text-current'
                    : 'text-[var(--bd-read-sub)] hover:bg-stone-500/10 hover:text-current',
                )}
              >
                <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
                  <path d="M22 3H2l8 9.46V19l4 2v-8.54L22 3z" />
                </svg>
                {(notesFilter.hasActiveFilter || displayTypes.size < ALL_KINDS.length) && (
                  <span className="absolute right-1 top-1 h-1.5 w-1.5 rounded-full bg-[var(--bd-read-primary)] ring-1 ring-[var(--bd-read-panel-bg)]" />
                )}
              </button>
            )}
            {tab === 'notes' && (
              <button
                type="button"
                onClick={enterNotesSelectionMode}
                title={_('annotation.batchManage')}
                aria-label={_('annotation.batchManage')}
                className="flex h-7 w-7 items-center justify-center rounded-lg text-[var(--bd-read-sub)] hover:bg-stone-500/10 hover:text-current transition-colors"
              >
                <BatchSelectIcon size={16} />
              </button>
            )}
            {tab === 'stats' && !statsDisabled && !guestReadOnly && (
              <button
                type="button"
                onClick={() => setStatsAddSignal((n) => n + 1)}
                title={_('reader.addRecord')}
                aria-label={_('reader.addRecord')}
                className="flex h-7 w-7 items-center justify-center rounded-lg text-[var(--bd-read-sub)] hover:bg-stone-500/10 hover:text-current transition-colors"
              >
                <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                  <path d="M12 5v14M5 12h14" />
                </svg>
              </button>
            )}
          </div>
        </div>
      )}


      {/* Notes tab search bar & filter */}
      {tab === 'notes' && (
        <div className="px-4">
          <ExpandingSearchBar
            expanded={notesSearchExpanded}
            query={notesFilter.query}
            placeholder={_('reader.noteSearchPlaceholder')}
            onQueryChange={notesFilter.setQuery}
            onCollapse={toggleNotesSearchBar}
          />
          <NotesFilterPanel
            open={notesFilterOpen}
            anchorRef={notesFilterBtnRef}
            onClose={() => setNotesFilterOpen(false)}
            displayTypes={displayTypes}
            onToggleType={toggleDisplayType}
            sort={notesFilter.sort}
            onSortChange={notesFilter.setSort}
            styleFilter={notesFilter.styleFilter}
            colorFilter={notesFilter.colorFilter}
            onToggleStyle={notesFilter.toggleStyle}
            onToggleColor={notesFilter.toggleColor}
            onReset={resetNotesFilter}
            hasActiveFilter={notesFilter.hasActiveFilter}
          />
        </div>
      )}

      {/* Body: TOC Search Mode or Normal Tabs */}
      {tab === 'toc' && searchExpanded ? (
        <div className="flex flex-1 flex-col overflow-hidden">
          {/* Dedicated full-width search input & progress indicator */}
          <div className="relative border-b border-[var(--bd-read-accent)]/20 px-3 py-2">
            <div className="relative flex items-center">
              <input
                ref={searchInputRef}
                data-reader-book-search
                type="text"
                value={query}
                onChange={(e) => {
                  autoJumpOnCompleteRef.current = false
                  const val = e.target.value
                  if (val.trim()) setQuery(val)
                  else clearSearch()
                }}
                onKeyDown={(e) => {
                  if (e.key === 'Escape') {
                    markEscConsumed()
                    if (query) clearSearch()
                    else collapseSearchBar()
                  } else if (e.key === 'Enter') {
                    e.preventDefault()
                    if (searchResults.length > 0) {
                      if (e.shiftKey) {
                        handlePrevResult()
                      } else {
                        handleNextResult()
                      }
                    } else if (query.trim()) {
                      autoJumpOnCompleteRef.current = true
                      if (!searching) {
                        void doSearch()
                      }
                    }
                  }
                }}
                placeholder={searchScope === 'book' ? _('reader.searchPlaceholder') : _('reader.searchPlaceholderChapter')}
                className="h-9 w-full rounded-lg border border-stone-200/80 bg-stone-500/5 py-1.5 pl-3 pr-8 text-sm leading-normal text-current outline-none transition-all placeholder:text-[var(--bd-read-sub)] hover:border-stone-300 hover:bg-stone-500/10 focus:border-stone-400 focus:bg-transparent focus:ring-2 focus:ring-stone-400/20 dark:border-stone-800/80 dark:hover:border-stone-700 dark:focus:border-stone-600 dark:focus:ring-white/10"
              />
              {query && (
                <button
                  type="button"
                  onClick={clearSearch}
                  className="absolute right-1.5 top-1/2 flex h-6 w-6 -translate-y-1/2 items-center justify-center rounded-full text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/15 hover:text-current active:scale-95"
                  title={_('reader.clear')}
                  aria-label="清除"
                >
                  <CloseIcon size={14} />
                </button>
              )}
            </div>
            {/* Pinned Search Progress Bar (Hairline, zero layout shift) */}
            {searchProgress != null && searchProgress < 1 && (
              <div className="absolute inset-x-0 -bottom-[1px] h-0.5 overflow-hidden bg-stone-500/10">
                <div
                  data-testid="search-progress"
                  className="h-full bg-gradient-to-r from-[var(--bd-read-primary)]/60 via-[var(--bd-read-primary)] to-[var(--bd-read-primary)] shadow-xs transition-[width] duration-150 ease-out"
                  style={{ width: `${Math.round(searchProgress * 100)}%` }}
                />
              </div>
            )}
          </div>

          {/* pt is deliberately tighter than pb: the input row already ends with py-2, and
              the history label sat ~24px away from it, reading as a detached block. */}
          {!query.trim() ? (
            <div className="flex-1 overflow-y-auto reader-scrollbar px-4 pb-4 pt-2.5 space-y-5">
              {searchHistory.length > 0 ? (
                <div className="space-y-2">
                  <div className="flex items-center justify-between text-xs text-[var(--bd-read-sub)]">
                    <span className="font-medium">{_('reader.searchRecent')}</span>
                    <button
                      type="button"
                      onClick={() => {
                        clearSearchHistory(bookId)
                        setSearchHistory([])
                      }}
                      title={_('reader.clearSearchHistory')}
                      aria-label={_('reader.clearSearchHistory')}
                      className="flex h-6 w-6 items-center justify-center rounded text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/10 hover:text-current"
                    >
                      <TrashIcon size={14} />
                    </button>
                  </div>
                  <div className="flex flex-wrap gap-1.5">
                    {searchHistory.map((term) => (
                      <button
                        key={term}
                        type="button"
                        onClick={() => setQuery(term)}
                        title={term}
                        className="max-w-full truncate rounded-full border border-stone-200/80 bg-stone-500/5 px-3 py-1 text-xs text-[var(--bd-read-sub)] transition-colors hover:border-stone-400 hover:bg-stone-500/10 hover:text-current dark:border-stone-800"
                      >
                        {term}
                      </button>
                    ))}
                  </div>
                </div>
              ) : (
                <div className="flex flex-col items-center justify-center py-12 text-center text-[var(--bd-read-sub)]">
                  <svg className="mb-2.5 h-8 w-8 opacity-35" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.5">
                    <circle cx="11" cy="11" r="7" />
                    <path d="m20 20-3.5-3.5" />
                  </svg>
                  <p className="text-xs">{_('reader.searchHint')}</p>
                </div>
              )}
            </div>
          ) : (
            <>
              {/* Pinned Search Header Summary Bar (Hairline bottom border, stays pinned while scrolling results) */}
              {searchResults.length > 0 && (
                <div className="flex items-center justify-between border-b border-[var(--bd-read-accent)]/20 px-3 py-1.5 text-xs text-[var(--bd-read-sub)] shrink-0 bg-[var(--bd-read-panel-bg)]">
                  <div className="flex items-center gap-2 min-w-0">
                    <span>
                      {searchResults.length} {_('reader.matches')}
                    </span>
                    {searching && searchProgress != null && searchProgress < 1 && (
                      <span className="flex items-center gap-1 text-[11px] font-mono tabular-nums text-[var(--bd-read-primary)]">
                        <span className="inline-block h-1.5 w-1.5 animate-pulse rounded-full bg-current" />
                        <span>{Math.round(searchProgress * 100)}%</span>
                      </span>
                    )}
                  </div>
                  {resultGroups.length > 1 && (
                    <span className="text-[11px] opacity-70">
                      {resultGroups.length} {_('reader.chapters')}
                    </span>
                  )}
                </div>
              )}
              {searchStatus.truncated && (
                <div role="status" className="border-b border-[var(--bd-read-accent)]/20 px-3 py-1 text-xs text-[var(--bd-read-sub)] shrink-0 bg-[var(--bd-read-panel-bg)]">
                  {_('reader.searchTruncated', { count: searchResults.length })}
                </div>
              )}
              {searchStatus.incomplete && (
                <div role="status" className="border-b border-[var(--bd-read-accent)]/20 px-3 py-1 text-xs text-[var(--bd-read-sub)] shrink-0 bg-[var(--bd-read-panel-bg)]">
                  {_(searchStatus.error === 'regex-timeout' ? 'reader.searchRegexTimeout'
                    : searchStatus.error === 'chapter-timeout' ? 'reader.searchChapterTimeout'
                    : searchStatus.error ? 'reader.searchRegexFailed' : 'reader.searchIncomplete')}
                </div>
              )}

              <div
                ref={listRef}
                onScroll={handleScroll}
                className="flex-1 overflow-y-auto reader-scrollbar [scrollbar-gutter:stable] pl-2 pr-3 pt-0 pb-3 text-sm"
              >
                {searchResults.length === 0 && !isSearchPending && !searchStatus.incomplete && (
                  <p className="text-xs text-[var(--bd-read-sub)] px-1 py-8 text-center">{_('reader.noMatches')}</p>
                )}
                {searchResults.length === 0 && isSearchPending && (
                  <div className="flex flex-col items-center justify-center py-10 text-center text-[var(--bd-read-sub)]">
                    <span className="mb-2 inline-block h-2 w-2 animate-ping rounded-full bg-[var(--bd-read-primary)] opacity-75" />
                    <p className="text-xs text-[var(--bd-read-sub)]/80">
                      {_('reader.searching')} {searchProgress != null ? `${Math.round(searchProgress * 100)}%` : ''}
                    </p>
                  </div>
                )}
                {resultGroups.map((group, gi) => {
                  const chapterKey = group.chapter ?? `group-${gi}`
                  const isCollapsed = group.chapter ? collapsedSearchChapters.has(group.chapter) : false
                  return (
                    <div key={chapterKey} className="mt-1.5 first:mt-0 space-y-1.5">
                      {group.chapter && (
                        <div
                          ref={(el) => {
                            if (el) searchChapterHeaderRefs.current.set(group.chapter!, el)
                            else searchChapterHeaderRefs.current.delete(group.chapter!)
                          }}
                          className="sticky top-0 z-10 -ml-2 -mr-3 pl-2 pr-3 py-0.5 transition-shadow"
                          style={{ backgroundColor: 'var(--bd-read-panel-bg)' }}
                        >
                          {/* Row height carries the hit area: with py-1 the highlight was a
                              24px band floating inside a ~42px pitch, so collapsed groups read
                              as thin clickable slivers with wide dead gaps. Keep the pitch but
                              give the button 32px and take the slack out of the wrapper. */}
                          <button
                            type="button"
                            onClick={() => toggleSearchChapterCollapse(group.chapter!)}
                            className="group/ch flex min-h-8 w-full items-center justify-between rounded-lg px-1.5 py-1.5 text-left text-xs font-semibold text-current hover:bg-stone-500/10 transition-colors"
                          >
                            <div className="flex items-center gap-1.5 min-w-0">
                              <svg
                                className={cn(
                                  'h-3.5 w-3.5 shrink-0 text-[var(--bd-read-sub)] transition-transform duration-150',
                                  isCollapsed ? '-rotate-90' : 'rotate-0',
                                )}
                                viewBox="0 0 24 24"
                                fill="none"
                                stroke="currentColor"
                                strokeWidth="2"
                                strokeLinecap="round"
                                strokeLinejoin="round"
                              >
                                <path d="m6 9 6 6 6-6" />
                              </svg>
                              <span className="truncate" title={group.chapter}>
                                {group.chapter}
                              </span>
                            </div>
                            <span className="shrink-0 pl-2 text-[11px] font-mono tabular-nums text-[var(--bd-read-sub)]/65 transition-colors group-hover/ch:text-current">
                              {group.items.length}
                            </span>
                          </button>
                        </div>
                      )}
                      {!isCollapsed && (
                        <ul className="space-y-1.5">
                          {group.items.map((r) => {
                            const isActive = searchIndex === r.index
                            return (
                              <li key={r.index}>
                                <button
                                  ref={(el) => {
                                    if (el) searchItemRefs.current.set(r.index, el)
                                    else searchItemRefs.current.delete(r.index)
                                  }}
                                  type="button"
                                  onClick={() => goToResult(r.index)}
                                  className={cn(
                                    'group/item relative flex w-full items-start gap-2 rounded-lg border p-2.5 text-left text-xs leading-relaxed transition-all',
                                    isActive
                                      ? 'border-[var(--bd-read-primary)]/40 bg-[var(--bd-read-primary)]/10 text-current shadow-xs'
                                      : 'border-transparent bg-stone-500/5 text-[var(--bd-read-sub)] hover:border-stone-200/60 hover:bg-stone-500/10 hover:text-current dark:hover:border-stone-800/60',
                                  )}
                                >
                                  <span
                                    className={cn(
                                      'mt-0.5 flex h-4 w-4.5 shrink-0 items-center justify-center rounded text-[10px] font-mono font-medium tabular-nums select-none transition-colors',
                                      isActive
                                        ? 'bg-[var(--bd-read-primary)]/25 text-current'
                                        : 'bg-stone-500/10 text-[var(--bd-read-sub)] group-hover/item:bg-stone-500/15 group-hover/item:text-current',
                                    )}
                                  >
                                    {r.index + 1}
                                  </span>
                                  <div className="min-w-0 flex-1 line-clamp-3">
                                    {r.excerpt ? (
                                      (() => {
                                        const ex = formatCardExcerpt(r.excerpt)
                                        return (
                                          <>
                                            {ex.pre}
                                            <mark className="rounded-xs bg-[var(--bd-read-primary)]/25 px-0.5 font-semibold text-current selection:bg-transparent">
                                              {ex.match}
                                            </mark>
                                            {ex.post}
                                          </>
                                        )
                                      })()
                                    ) : (
                                      r.text
                                    )}
                                  </div>
                                </button>
                              </li>
                            )
                          })}
                        </ul>
                      )}
                    </div>
                  )
                })}
              </div>
            </>
          )}
        </div>
      ) : (
        <div
          ref={listRef}
          onScroll={handleScroll}
          onWheelCapture={cancelLocate}
          onTouchStart={cancelLocate}
          onPointerDown={cancelLocate}
          className={cn(
            'flex-1',
            tab === 'ai'
              ? 'overflow-hidden px-0 py-0'
              : 'overflow-y-auto reader-scrollbar [scrollbar-gutter:stable] pl-2 pr-3 pt-0 pb-2 text-sm',
            (tab === 'notes' || tab === 'stats') && 'flex flex-col',
          )}
        >
          {tab === 'toc' && (() => {
            if (open && tocPositionReady && rootNodes.length === 0 && chaptersQuery.isError && !chaptersQuery.data) {
              return (
                <QueryErrorState
                  className="py-8 text-[var(--bd-read-sub)]"
                  message={_('reader.chapterLoadFailed')}
                  isRetrying={chaptersQuery.isFetching}
                  onRetry={chaptersQuery.refetch}
                />
              )
            }
            const showTocSkeleton = rootNodes.length === 0
              ? (chaptersQuery.isLoading || !tocPositionReady)
              : (!searchExpanded && open && !tocPlaced)
            return (
              <div className={cn('relative', showTocSkeleton && rootNodes.length === 0 && 'min-h-60')}>
                {showTocSkeleton && (
                  <div
                    role="status"
                    aria-busy="true"
                    data-testid="toc-loading-skeleton"
                    className="pointer-events-none absolute inset-x-0 top-0 space-y-2 px-2 pt-2 overflow-hidden"
                  >
                    {[78, 64, 88, 72, 60, 84, 70, 76].map((width, index) => (
                      <div
                        key={index}
                        className="h-6 animate-pulse rounded-md bg-stone-500/10 motion-reduce:animate-none"
                        style={{ width: `${width}%` }}
                      />
                    ))}
                  </div>
                )}
                <ul className={cn('space-y-0.5 pt-1', !searchExpanded && open && !tocPlaced && 'opacity-0')}>
                  {renderSubtree(rootNodes.map((n) => n.index))}
                </ul>
              </div>
            )
          })()}
        {tab === 'notes' && !guestReadOnly && annotationsQuery.isError && (!annotations?.data || isAccessRevocationError(annotationsQuery.error)) ? (
          <QueryErrorState
            className="py-8 text-[var(--bd-read-sub)]"
            isRetrying={annotationsQuery.isFetching}
            onRetry={annotationsQuery.refetch}
          />
        ) : tab === 'notes' && !guestReadOnly && (
          <NotesPanel
            isLoading={annotationsQuery.isLoading && !annotations?.data}
            items={notesFilter.filtered}
            allItems={annotationItems}
            total={annotationItems.length}
            sort={notesFilter.sort}
            locked={locked}
            onClose={onClose}
            chapterOrder={chapterOrder}
            chapterOrderReady={chapterOrderReady}
            bookId={bookId}
            selectionMode={notesSelectionMode}
            onExitSelection={exitNotesSelectionMode}
            allExpanded={allNotesExpanded}
            selectedIds={selectedNoteIds}
            onToggleSelected={toggleSelectNote}
            hideSelectionToolbar={true}
          />
        )}
        {!statsDisabled && !guestReadOnly && (
          <div className={tab === 'stats' ? 'contents' : 'hidden'}>
            <StatsPanel bookId={bookId} addRecordSignal={statsAddSignal} />
          </div>
        )}
        <div className={tab === 'ai' && !guestReadOnly ? 'h-full' : 'hidden'}>
          {!guestReadOnly && (
            <AiPanel
              bookId={bookId}
              initialScrollPosition={savedAiPosition.current}
              open={open}
              onScrollPositionChange={rememberAiScroll}
            />
          )}
        </div>
      </div>
      )}
      {searchActive && searchResults.length > 0 && typeof document !== 'undefined' && createPortal(
        <div
          data-testid="search-nav-capsule"
          className={cn(
            'fixed z-[60] flex h-11 -translate-x-1/2 items-center gap-1 rounded-full border border-[var(--bd-read-accent)] bg-[var(--bd-read-bg)]/95 px-2 shadow-xl backdrop-blur-md transition-[left] duration-200 ease-out select-none whitespace-nowrap',
            mobileDockVisible
              ? 'bottom-[calc(4.75rem+env(safe-area-inset-bottom))]'
              : 'bottom-16',
          )}
          style={{
            left: `calc(50% + ${(!mobileDockVisible && locked ? (open ? 56 + (sidebarWidth ?? 288) : 56) : 0) / 2}px)`,
            animation: 'note-editor-in 140ms ease-out forwards',
            '--note-dx': '0px',
            '--note-dy': '6px',
          } as CSSProperties}
        >
          {/* Search Icon & Count Badge */}
          <div
            className="flex items-center gap-1.5 pl-1 pr-1 text-xs text-[var(--bd-read-text)] select-none"
            title={`${_('reader.search')}: “${query.trim()}”`}
          >
            <svg
              className="h-4 w-4 shrink-0 text-[var(--bd-read-sub)]"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth="2"
              strokeLinecap="round"
              strokeLinejoin="round"
              aria-hidden="true"
            >
              <circle cx="11" cy="11" r="7" />
              <path d="m20 20-3.5-3.5" />
            </svg>
            <span className="font-mono text-xs tabular-nums font-semibold">
              {searchIndex >= 0
                ? `${searchIndex + 1}/${searchResults.length}`
                : _('reader.matchTotal', { count: searchResults.length })}
            </span>
          </div>

          {/* Navigation Stepper (Prev / Next) */}
          <button
            type="button"
            onClick={handlePrevResult}
            title={_('reader.prev')}
            aria-label={_('reader.prev')}
            className="flex h-8 w-8 items-center justify-center rounded-full text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/15 hover:text-current active:scale-95"
          >
            <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <path d="M15 18l-6-6 6-6" />
            </svg>
          </button>
          <button
            type="button"
            onClick={handleNextResult}
            title={_('reader.next')}
            aria-label={_('reader.next')}
            className="flex h-8 w-8 items-center justify-center rounded-full text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/15 hover:text-current active:scale-95"
          >
            <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <path d="M9 18l6-6-6-6" />
            </svg>
          </button>

          {/* Close button */}
          <button
            type="button"
            onClick={exitSearch}
            title={_('annotation.cancel')}
            aria-label={_('annotation.cancel')}
            className="flex h-8 w-8 items-center justify-center rounded-full text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/15 hover:text-current active:scale-95"
          >
            <CloseIcon size={14} />
          </button>
        </div>,
        document.body,
      )}
      {notesExportOpen && (
        <AnnotationExportDialog
          bookId={bookId}
          annotations={annotationItems.filter((item) => selectedNoteIds.has(item.id))}
          sort={notesFilter.sort}
          chapterOrder={chapterOrder}
          onClose={() => setNotesExportOpen(false)}
        />
      )}
      {batchDeleteConfirmOpen && (
        <ConfirmDialog
          title={_('annotation.batchDelete')}
          message={_('annotation.batchDeleteConfirm', { n: selectedNoteIds.size })}
          confirmLabel={_('annotation.batchDelete')}
          confirmVariant="danger"
          confirmDisabled={batchDeleteMutation.isPending}
          onConfirm={handleBatchDelete}
          onClose={() => { if (!batchDeleteLock.current) setBatchDeleteConfirmOpen(false) }}
        />
      )}
    </div>
  )
}))
