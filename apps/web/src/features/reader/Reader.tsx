import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { useParams, Link, useNavigate } from '@tanstack/react-router'
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query'

import { ApiError } from '@/api/client'
import { useBookReadingLedgerStats, usePrefetchBookReadingStats, useReadingLedger } from '@/api/hooks/reading-records'
import { useBookReplacements } from '@/api/hooks/useReplacements'
import { useUpdateBook } from '@/features/library/hooks'
import { usePageTitle } from '@/hooks/usePageTitle'
import { useTranslation } from '@/hooks/useTranslation'
import { getUserErrorMessage, getUserErrorNotification } from '@/lib/error-message'
import { notify } from '@/lib/notifications'
import { selectEffectiveHighlightRules, selectEffectiveReadingCss, selectGlobalAppearanceState, selectReadingThemeSlot, selectReadingTone, useUiStore } from '@/stores/ui.store'
import { getAuthSessionRevision, useAuthStore } from '@/stores/auth.store'
import { LOCAL_READER_SHORTCUT_SCOPE, isReaderContentTarget, isReaderModalOpen, isReaderShortcutModalOpen, readReaderShortcuts, shortcutMatches } from './lib/reader-shortcuts'
import { useSettingsSyncStore } from '@/stores/settings-sync.store'

import { cn } from '@/lib/utils'
import ErrorBoundary from '@/components/ui/ErrorBoundary'
import Modal from '@/components/ui/Modal'
import { Button } from '@/components/ui/Button'
import { DialogLayoutContext } from '@/components/ui/dialog-layout-context'

import { useReaderRenderer } from './hooks/useReaderRenderer'
import { useReadingTimer } from './hooks/useReadingTimer'
import { localAutomaticTimerDestination } from '../local-library/automatic-timer'
import { useManualTimerSource } from './hooks/useManualTimerSource'
import { useIsTouch } from './hooks/useIsTouch'
import { useReaderState } from './state/reader-state'
import { RendererContext } from './hooks/useReaderApi'
import { TtsSessionProvider } from './hooks/TtsSessionProvider'
import { AutoReadingSessionProvider } from './hooks/AutoReadingSessionProvider'
import { useBookChapters } from './hooks/useBookChapters'
import { useReaderIdeas } from './hooks/useIdeas'
import { createSegmentTracker, trackPosition, closeSegment } from './stats/reading-segments'
import { createJumpHistory } from './jump-history'
import { createHistoryAutoHide, type HistoryAutoHide } from './history-auto-hide'
import { consumeEscFlag } from './lib/esc-consumed'
import { createRestoreGate, type RestoreGate } from './lib/restore-gate'
import { getProgressRestoreTarget } from './lib/progress-restoration'
import { defaultBookmarkTitle } from './lib/annotation-text'
import { findCurrentBookmark, loadCfiModule } from './lib/cfi-overlap'
import { mergeProgressSaveCache } from './lib/progress-cache'
import { buildRevisionContentUrl, prepareRevisionNavigation } from './lib/revision-navigation'
import { clearPreparedReaderContentText, primeReaderContentText, ReaderContentError } from './lib/reader-content-client'
import { localEpubProvider } from './content/local-epub-provider'
import { remoteBookCache, remoteCacheScopeKey } from '../remote-cache/remote-book-cache'
import { remoteBookCacheQueryKey, useCachedRemoteBook } from '../remote-cache/use-cached-remote-book'
import { useLocalReader } from '../reading-data/reader-source-context'
import { remoteReaderSession } from '../reading-data/remote-reader-session'
import { takeWarmReaderBook } from '../reading-data/reader-entry-prefetch'
import { useCreateAnnotation, useAnnotations, useDeleteAnnotation } from './hooks/useAnnotations'
import { ReaderHeader } from './components/ReaderHeader'
import { ReaderSidebar } from './components/ReaderSidebar'
import { useReaderOpeningIndicator } from './components/reader-opening-indicator-context'
import { ReaderLoadingBadge, ReaderOpeningStatus } from './components/ReaderPending'
import ReaderKeyboardShortcuts from './components/ReaderKeyboardShortcuts'
import { Ribbon } from './components/Ribbon'
import { SelectionToolbar } from './components/SelectionToolbar'
import { useAiConfig } from '@/api/hooks/useAi'
import { useDictionaries } from '@/api/hooks/useDictionaries'
import { useTranslationConfig } from '@/api/hooks/useTranslationConfig'
import TranslationPopup from './components/TranslationPopup'
import DictionaryPopup from './components/DictionaryPopup'
import { clearReaderSelection } from './lib/reader-selection'
import { ImageContextMenu } from './components/ImageContextMenu'
import ShareCardDialog from './components/share/ShareCardDialog'
import { ProgressStrip } from './components/ProgressStrip'
import EndOfBookView from './components/EndOfBookView'
import ContentUpdateNotice from './components/ContentUpdateNotice'
import HistoryCapsule from './components/HistoryCapsule'
import ReaderFooterControls from './components/ReaderFooterControls'
import AutoReadingProgressBar from './components/AutoReadingProgressBar'
import { DEFAULT_IDEA_COLOR, getLastHighlightStyle } from './components/annotation-colors'
import { canUseCleanReading, setActiveReplacements, setAutoMarkSelectionMode, warmRemotePublication } from './renderers/FoliateReader'
import ReplacementForm from '../settings/components/ReplacementForm'
import { ViewSettingsContext } from './view-settings-context'
import { mergeBookSettings, settingPatchForKey, type BookSettingGroups, type GlobalReadingSettings } from './lib/view-settings'
import { getBookDeviceFonts, setBookDeviceFonts, type BookDeviceFontSelection } from './lib/book-device-fonts'
import { estimateRemainingMinutes } from './lib/marginals'
import type { EpubChapterMetrics } from '@/reader-core/epub-chapter-metrics'
import { getSessionEpoch } from '@/lib/session-scope'
import type { BookReader, FootnoteEntry, ImageMediaContextInfo, ImageMediaInfo, ReaderAnnotation, ReadingMode, SelectionInfo } from './types'
import { ReaderPlaybackCoordinator } from './lib/playback-coordinator'
import { FootnotePopup } from './components/FootnotePopup'
import { ImageViewer } from './components/ImageViewer'
import { BOOKMARK_CONTEXT_MAX_LENGTH, mergeReaderBookGroups, migrateLegacyReaderBookSettings, readerBookThemeSettingsSchema, resolveClientPresetBinding, type ReaderBookGroupsPatch } from '@bookdock/shared'
import { readingThemeSelectionStateSchema } from '@bookdock/shared'
import { findThemeCombination, materializeTheme } from '@/features/reading-theme/theme-library'
import { resolveAppearance, themeApplication, toggleAppearanceHighlight } from '@/features/reading-theme/appearance'
import type { ReaderBookSettings, ReaderBookThemeSettings } from '@bookdock/shared'
import type { BookDetailRes, ClientLibraryBookView, ClientLibraryDetailView, ClientLibraryListView, ClientPreferenceOwner, HighlightRuleDef, ReadingProgressRes, ReadingProgressUpdateReq } from '@bookdock/shared'

// Reader chrome geometry (desktop hover). The summon bands match the visible
// chrome rows exactly — the header is h-12 and the progress strip is 3rem — so
// entry and exit share one boundary. The companion capsules (history, timer,
// TTS, media) float 0.75rem ABOVE the strip, outside that boundary, so an
// already-revealed footer keeps a taller band alive: without it the pointer
// climbing towards a capsule leaves the strip and starts the hide timer
// mid-journey. 112px = 3rem strip + 0.75rem gap + 2.75rem capsule + slack.
const CHROME_HEADER_BAND = 48
const CHROME_FOOTER_BAND = 48
const CHROME_FOOTER_SUSTAIN_BAND = 112
// Hiding must outlast the 300ms reveal/hide transition, otherwise catching a
// capsule mid-flight is down to pointer speed.
const CHROME_LEAVE_GRACE_MS = 280

const RECENTLY_READ_QUERY = {
  page: 1,
  pageSize: 30,
  search: '',
  sortBy: 'lastReadAt',
  sortOrder: 'desc',
  shelfId: null,
  tagId: null,
  format: null,
  readStatus: null,
  trash: false,
  author: null,
  series: null,
  showHidden: false,
}

function isRecentlyReadQueryKey(queryKey: readonly unknown[]): boolean {
  if (queryKey[0] !== 'books' || !queryKey[1] || typeof queryKey[1] !== 'object') return false
  const params = queryKey[1] as Record<string, unknown>
  return Object.keys(params).length === Object.keys(RECENTLY_READ_QUERY).length
    && Object.entries(RECENTLY_READ_QUERY).every(([key, value]) => params[key] === value)
}

function isSelectionIdea(
  currentSelection: SelectionInfo | null,
  activeNoteEditor: string | null,
): boolean {
  if (activeNoteEditor) return true
  if (!currentSelection) return false
  return Boolean(currentSelection.isIdea || currentSelection.initialDetailId != null)
}

export default function Reader() {
  const showOpeningIndicator = useReaderOpeningIndicator()
  const _ = useTranslation()
  const { id } = useParams({ strict: false }) as { id: string }
  const local = useLocalReader()
  const manualTimerStore = useManualTimerSource()
  const manualTimerError = manualTimerStore((state) => state.storageError)
  const retryManualTimer = manualTimerStore((state) => state.retry)
  useEffect(() => { void manualTimerStore.getState().restore() }, [manualTimerStore])
  const cacheId = local?.namespace ?? id
  const localTimerScopeRef = useRef(cacheId)
  localTimerScopeRef.current = cacheId
  const authUser = useAuthStore((s) => s.user)
  const authRevision = getAuthSessionRevision()
  const isGuest = !authUser && !local
  const queryClient = useQueryClient()
  const deepLinkParams = new URLSearchParams(window.location.search)
  const deepLinkAnnotation = deepLinkParams.get('annotation')
  const deepLinkCfi = deepLinkParams.get('cfi')
  const localOpeningUserId = !local && !deepLinkAnnotation && !deepLinkCfi ? authUser?.id : undefined
  const remote = useMemo(() => remoteReaderSession(id, isGuest, queryClient, localOpeningUserId, authRevision), [id, isGuest, queryClient, localOpeningUserId, authRevision])
  const dataSource = local ?? remote
  const cacheScope = remoteCacheScopeKey(authUser?.id)
  const cachedBook = useCachedRemoteBook(id, authUser?.id, !local)
  const cachedRevisionId = local ? undefined : cachedBook.data?.revisionId
  const awaitingCacheRecord = !local && cachedBook.isLoading
  const awaitingCacheForOnlineQuery = !localOpeningUserId && awaitingCacheRecord
  const [localSaveError, setLocalSaveError] = useState<string | null>(null)
  const [localTimerError, setLocalTimerError] = useState<string | null>(null)
  const navigate = useNavigate()
  const [percent, setPercent] = useState(0)
  const [displayedRevisionId, setDisplayedRevisionId] = useState<string | null>(null)
  const displayedRevisionIdRef = useRef<string | null>(null)
  const [revisionQuarantined, setRevisionQuarantined] = useState(false)
  const [pageInfo, setPageInfo] = useState<{ page: number; total: number } | null>(null)
  const [currentContentCfi, setCurrentContentCfi] = useState<string | null>(null)
  const [chapterFraction, setChapterFraction] = useState<number | undefined>(undefined)
  const [_atChapterStart, setAtChapterStart] = useState(false)
  const [endOfBookMount, setEndOfBookMount] = useState<HTMLElement | null>(null)
  const updateBookMutation = useUpdateBook()
  const [settingsOpen, setSettingsOpen] = useState(false)
  const [shortcutDialogOpen, setShortcutDialogOpen] = useState(false)
  const [ttsOpen, setTtsOpen] = useState(false)
  const [autoReadingOpen, setAutoReadingOpen] = useState(false)
  const [footnoteEntry, setFootnoteEntry] = useState<FootnoteEntry | null>(null)
  const [imageViewer, setImageViewer] = useState<ImageMediaInfo | null>(null)
  const [imageContextMenu, setImageContextMenu] = useState<ImageMediaContextInfo | null>(null)
  const mediaErrorCooldownRef = useRef(false)
  // Chapter-switch loading indicator (slow cross-chapter navigation)
  const [navPending, setNavPending] = useState(false)
  const [navigationActive, setNavigationActive] = useState(false)
  const [navError, setNavError] = useState<{ target?: string; chapter?: string } | null>(null)
  // Changing the initial CFI ref alone cannot trigger the renderer effect.
  // This state records the explicit choice to bypass a failed restore.
  const [progressStartOver, setProgressStartOver] = useState(false)
  // A jump is in flight (target emitted at navigation start) — position/CFI
  // are not final until relocate, so e.g. a bookmark must not be taken mid-jump
  const navInFlightRef = useRef(false)
  // Destination chapter label shown while a jump is in flight — header display
  // only; the store's currentChapter stays the committed (relocate) value so
  // annotations saved mid-flight stay consistent.
  const [pendingNavChapter, setPendingNavChapter] = useState<string | null>(null)
  // Touch devices have no hover: the chrome hot zones stay inert and the
  // top/bottom controls are driven by the middle-tap chromePinned alone.
  const isTouch = useIsTouch()
  // Middle click-area tap reveals the top/bottom bars (mobile: no hover);
  // reading-area interactions hide them again, while footer controls keep them open for consecutive navigation
  const [chromePinned, setChromePinned] = useState(false)
  const keepChromePinnedRef = useRef(false)
  // Chrome visibility state machine: a 48px hot strip SUMMONs the header/footer, while
  // an already-revealed footer keeps a taller band alive so the pointer can climb to the
  // companion capsules. Leaving either starts a CHROME_LEAVE_GRACE_MS timer; touch uses
  // chromePinned alone. Both start hidden: entering the reader is meant to be immersive,
  // and the hot-zone sensor only needs to be right once the pointer actually moves.
  const [headerSummon, setHeaderSummon] = useState(false)
  const [footerSummon, setFooterSummon] = useState(false)
  const [cornerDwell, setCornerDwell] = useState(false)
  const headerHotRef = useRef(false)
  const footerHotRef = useRef(false)
  const headerLeaveTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null)
  const footerLeaveTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null)
  const [readerModalOpen, setReaderModalOpen] = useState(false)
  const readerModalOpenRef = useRef(false)

  const onHeaderEnter = useCallback(() => {
    if (headerLeaveTimerRef.current) {
      clearTimeout(headerLeaveTimerRef.current)
      headerLeaveTimerRef.current = null
    }
    setHeaderSummon(true)
  }, [])
  const onHeaderLeave = useCallback(() => {
    if (headerLeaveTimerRef.current) clearTimeout(headerLeaveTimerRef.current)
    headerLeaveTimerRef.current = setTimeout(() => {
      setHeaderSummon(false)
      headerLeaveTimerRef.current = null
    }, CHROME_LEAVE_GRACE_MS)
  }, [])

  const onFooterEnter = useCallback(() => {
    if (footerLeaveTimerRef.current) {
      clearTimeout(footerLeaveTimerRef.current)
      footerLeaveTimerRef.current = null
    }
    setFooterSummon(true)
  }, [])
  const onFooterLeave = useCallback(() => {
    if (footerLeaveTimerRef.current) clearTimeout(footerLeaveTimerRef.current)
    footerLeaveTimerRef.current = setTimeout(() => {
      setFooterSummon(false)
      footerLeaveTimerRef.current = null
    }, CHROME_LEAVE_GRACE_MS)
  }, [])

  const clearChromeSummon = useCallback(() => {
    headerHotRef.current = false
    footerHotRef.current = false
    setHeaderSummon(false)
    setFooterSummon(false)
    setCornerDwell(false)
    if (headerLeaveTimerRef.current) {
      clearTimeout(headerLeaveTimerRef.current)
      headerLeaveTimerRef.current = null
    }
    if (footerLeaveTimerRef.current) {
      clearTimeout(footerLeaveTimerRef.current)
      footerLeaveTimerRef.current = null
    }
  }, [])

  useEffect(() => {
    return () => {
      if (headerLeaveTimerRef.current) clearTimeout(headerLeaveTimerRef.current)
      if (footerLeaveTimerRef.current) clearTimeout(footerLeaveTimerRef.current)
    }
  }, [])

  const [isSelectingText, setIsSelectingText] = useState(false)
  useEffect(() => {
    const syncReaderModal = () => {
      const open = document.querySelector('[data-reader-modal], [aria-modal="true"]') !== null
      if (readerModalOpenRef.current === open) return
      readerModalOpenRef.current = open
      setReaderModalOpen(open)
      if (open) clearChromeSummon()
    }
    syncReaderModal()
    if (typeof MutationObserver === 'undefined') return
    const observer = new MutationObserver(syncReaderModal)
    observer.observe(document.body, { childList: true, subtree: true })
    return () => observer.disconnect()
  }, [clearChromeSummon])
  useEffect(() => {
    if (isTouch) return
    const updateHotZones = (clientX: number, clientY: number, buttons: number, hasSelection = false, target?: EventTarget | null) => {
      if (readerModalOpen || document.querySelector('[data-reader-modal], [aria-modal="true"]')) {
        clearChromeSummon()
        return
      }
      // A selection bubble floats over the reading area and, when the selection
      // sits near an edge, is clamped inside the summon band. Moves over it are
      // parent-document moves, where the iframe selection is invisible — the
      // frame path above already ignores those, so the bubble must be ignored
      // too instead of summoning the chrome the geometry happens to cover.
      const overSelectionUi = target instanceof Element && Boolean(target.closest('[data-reader-selection-toolbar]'))
      if (buttons || hasSelection || overSelectionUi || window.getSelection()?.type === 'Range') return
      const canvas = document.querySelector('[data-reader-canvas]')
      const rect = canvas?.getBoundingClientRect()
      const insideCanvas = rect && clientX >= rect.left && clientX <= rect.right && clientY >= rect.top && clientY <= rect.bottom
      const overDialog = target instanceof Element && Boolean(target.closest('[role="dialog"]'))
      const overToast = target instanceof Element && Boolean(target.closest('[data-toast-id]'))
      const overSidebar = target instanceof Element && Boolean(target.closest('#reader-navigation'))
      const overTrialBar = target instanceof Element && Boolean(target.closest('[data-theme-trial-bar]'))
      const currentReadingMode = effectiveReadingModeRef.current
      // Once the footer is up it keeps a taller keep-alive band, so the pointer can
      // travel from the strip up to a capsule without falling out of the sensor.
      const footerBand = footerVisibleRef.current ? CHROME_FOOTER_SUSTAIN_BAND : CHROME_FOOTER_BAND
      const inHeader = Boolean(insideCanvas && !overDialog && !overToast && !overSidebar && !overTrialBar && rect && clientY <= rect.top + CHROME_HEADER_BAND
        && (currentReadingMode !== 'scroll' || clientX < rect.right - 20))
      const inFooter = Boolean(insideCanvas && !overDialog && !overToast && !overSidebar && !overTrialBar && rect && clientY >= rect.bottom - footerBand
        && clientX >= rect.left
        && (currentReadingMode !== 'scroll' || clientX < rect.right - 20))
      // Staying inside a band also cancels a pending hide, not just crossing into it.
      // The bar's background is pointer-events-none, so moving off a control onto the
      // strip itself fires that control's pointerleave and can start a countdown the
      // geometry never agreed with; the sensor stays the only authority on hiding.
      if (inHeader && headerLeaveTimerRef.current) {
        clearTimeout(headerLeaveTimerRef.current)
        headerLeaveTimerRef.current = null
      }
      if (inFooter && footerLeaveTimerRef.current) {
        clearTimeout(footerLeaveTimerRef.current)
        footerLeaveTimerRef.current = null
      }
      if (inHeader !== headerHotRef.current) {
        headerHotRef.current = inHeader
        if (inHeader) onHeaderEnter()
        else onHeaderLeave()
      }
      if (inFooter !== footerHotRef.current) {
        footerHotRef.current = inFooter
        if (inFooter) onFooterEnter()
        else onFooterLeave()
      }
    }
    const onPointerMove = (event: PointerEvent) => updateHotZones(event.clientX, event.clientY, event.buttons, false, event.target)
    const clearHotZones = () => updateHotZones(-1, -1, 0)
    const onFramePointerMove = (event: Event) => {
      const detail = (event as CustomEvent<{ clientX: number; clientY: number; buttons: number; hasSelection: boolean }>).detail
      if (detail) updateHotZones(detail.clientX, detail.clientY, detail.buttons, detail.hasSelection)
    }
    window.addEventListener('pointermove', onPointerMove)
    window.addEventListener('reader-pointermove', onFramePointerMove)
    window.addEventListener('pointerleave', clearHotZones)
    window.addEventListener('blur', clearHotZones)
    return () => {
      window.removeEventListener('pointermove', onPointerMove)
      window.removeEventListener('reader-pointermove', onFramePointerMove)
      window.removeEventListener('pointerleave', clearHotZones)
      window.removeEventListener('blur', clearHotZones)
      headerHotRef.current = false
      footerHotRef.current = false
    }
  }, [clearChromeSummon, isTouch, onHeaderEnter, onHeaderLeave, onFooterEnter, onFooterLeave, readerModalOpen])
  useEffect(() => {
    function onPointerUp() {
      setIsSelectingText(false)
    }
    window.addEventListener('pointerup', onPointerUp)
    return () => window.removeEventListener('pointerup', onPointerUp)
  }, [])
  useEffect(() => {
    function onPointerDown(e: PointerEvent) {
      const target = e.target as HTMLElement | null
      if (!target?.closest?.('[data-reader-corner-control]')) {
        setCornerDwell(false)
      }
    }
    window.addEventListener('pointerdown', onPointerDown)
    return () => window.removeEventListener('pointerdown', onPointerDown)
  }, [])
  const footerVisibleRef = useRef(false)
  // Dwell on a capsule sustains an already-visible footer; the taller keep-alive band
  // above is what makes the strip → capsule handoff survivable, so this stays a latch
  // rather than a summon.
  const footerVisible = !readerModalOpen && (chromePinned || footerSummon || (footerVisibleRef.current && cornerDwell))
  const headerVisible = !readerModalOpen && (chromePinned || headerSummon || settingsOpen || ttsOpen || autoReadingOpen)
  useEffect(() => {
    footerVisibleRef.current = footerVisible
  }, [footerVisible])
  const rendererRef = useRef<BookReader | null>(null)
  const setSelection = useReaderState((s) => s.setSelection)
  const selection = useReaderState((s) => s.selection)
  const resetForBook = useReaderState((s) => s.resetForBook)
  const replaceTarget = useReaderState((s) => s.replaceTarget)
  const translationTarget = useReaderState((s) => s.translationTarget)
  const dictionaryTarget = useReaderState((s) => s.dictionaryTarget)
  const setReplaceTarget = useReaderState((s) => s.setReplaceTarget)
  const setTocItems = useReaderState((s) => s.setTocItems)
  const sidebarOpen = useReaderState((s) => s.sidebarOpen)
  const mobileDockVisible = isTouch && (chromePinned || sidebarOpen)
  const setSidebarOpen = useReaderState((s) => s.setSidebarOpen)
  const pendingTocHref = useReaderState((s) => s.pendingTocHref)
  const setPendingTocHref = useReaderState((s) => s.setPendingTocHref)
  const setPendingNavigationHref = useReaderState((s) => s.setPendingNavigationHref)
  const currentChapter = useReaderState((s) => s.currentChapter)
  const currentChapterHref = useReaderState((s) => s.currentChapterHref)
  const currentChapterIndex = useReaderState((s) => s.currentChapterIndex)
  const setCurrentChapter = useReaderState((s) => s.setCurrentChapter)
  const setCurrentChapterHref = useReaderState((s) => s.setCurrentChapterHref)
  const setCurrentChapterIndex = useReaderState((s) => s.setCurrentChapterIndex)
  const storeReadingMode = useUiStore((s) => s.readingMode)
  // The book's effective reading mode (per-book display group may differ);
  // kept in a ref so early event handlers see the current value.
  const effectiveReadingModeRef = useRef<ReadingMode>(storeReadingMode)
  const toolbarLocked = useUiStore((s) => s.toolbarLocked)
  const sidebarWidth = useUiStore((s) => s.sidebarWidth)
  const ideaSidebarWidth = useUiStore((s) => s.ideaSidebarWidth)
  // Pins the `dark:` axis for the whole reader chrome subtree to the reading
  // theme's brightness instead of the system preference (see index.css).
  const readingTone = useUiStore(selectReadingTone)
  const dialogInset = !isTouch && toolbarLocked ? 56 + (sidebarOpen ? sidebarWidth : 0) : 0
  const createAnnotation = useCreateAnnotation(id)
  const deleteAnnotation = useDeleteAnnotation(id)
  const { data: annotations } = useAnnotations(id, { enabled: !isGuest && !revisionQuarantined })
  const deepLinkHandled = useRef(false)
  const pendingDeepLink = useRef<string | null>(null)
  const annotationClickHandledRef = useRef(false)
  const annotationClickTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null)

  const bookmarks = useMemo(
    () => displayedRevisionId
      ? (annotations?.data ?? []).filter((annotation): annotation is typeof annotation & { cfiRange: string } => annotation.type === 'bookmark' && annotation.cfiRange !== null && annotation.locationAvailable !== false && (annotation.revisionId == null || annotation.revisionId === displayedRevisionId))
      : [],
    [annotations?.data, displayedRevisionId],
  )
  const [currentBookmarkId, setCurrentBookmarkId] = useState<string | null>(null)

  useEffect(() => {
    let cancelled = false
    if (!currentContentCfi || bookmarks.length === 0) {
      setCurrentBookmarkId(null)
      return () => { cancelled = true }
    }

    const exact = findCurrentBookmark(bookmarks, currentContentCfi)
    if (exact) {
      setCurrentBookmarkId(exact.id)
      return () => { cancelled = true }
    }

    setCurrentBookmarkId(null)
    void loadCfiModule()
      .then((cfi) => {
        if (cancelled) return
        const match = findCurrentBookmark(bookmarks, currentContentCfi, cfi)
        setCurrentBookmarkId(match?.id ?? null)
      })
      .catch(() => {
        if (!cancelled) setCurrentBookmarkId(null)
      })

    return () => { cancelled = true }
  }, [bookmarks, currentContentCfi])

  const currentBookmark = useMemo(
    () => bookmarks.find((bookmark) => bookmark.id === currentBookmarkId),
    [bookmarks, currentBookmarkId],
  )

  const autoMarkSelection = useUiStore((s) => s.autoMarkSelection)
  useEffect(() => {
    setAutoMarkSelectionMode(autoMarkSelection)
  }, [autoMarkSelection])

  const bookQuery = useQuery({
    queryKey: ['book', cacheId],
    networkMode: local || cachedRevisionId !== undefined || localOpeningUserId ? 'always' : 'online',
    queryFn: ({ signal }) => local ? local.getBook() : remote.getBook(takeWarmReaderBook(queryClient, id), signal),
    enabled: !!id && !revisionQuarantined && !awaitingCacheForOnlineQuery,
    staleTime: 0,
    refetchOnMount: 'always',
  })
  const bookNotFound = bookQuery.error instanceof ApiError &&
    (bookQuery.error.code === 'BOOK_NOT_FOUND' || bookQuery.error.status === 404)
  const bookMissing = !awaitingCacheForOnlineQuery && !bookQuery.isLoading && !bookQuery.data?.data
  const pageTitle = bookQuery.isError
    ? _(bookNotFound ? 'reader.notFound' : 'reader.openFailedTitle')
    : bookMissing
      ? _('reader.notFound')
      : (bookQuery.data?.data?.title ?? _('app.name'))
  usePageTitle(pageTitle)

  // Guest book theme group: browser-local storage with the same shape the
  // account syncs; legacy guest selections migrate through the shared function.
  const guestThemeKey = isGuest ? `bd-guest-book-theme:${id}` : null
  const [guestTheme, setGuestTheme] = useState<{ key: string; theme: ReaderBookThemeSettings | undefined }>()
  const storedGuestTheme = useMemo<ReaderBookThemeSettings | undefined>(() => {
    if (!guestThemeKey) return undefined
    try {
      const raw: unknown = JSON.parse(localStorage.getItem(guestThemeKey) ?? 'null')
      if (!raw || typeof raw !== 'object') return undefined
      const parsed = readingThemeSelectionStateSchema.safeParse(raw)
      if (parsed.success) return migrateLegacyReaderBookSettings({ themeSelection: parsed.data }).theme
      const group = readerBookThemeSettingsSchema.safeParse(raw)
      if (group.success) return group.data
    } catch { /* The appearance remains available for the open book in private mode. */ }
    return undefined
  }, [guestThemeKey])
  // --- Per-book reading settings (four groups) ----------------------------
  // Global chain values: every group field plus all mode-specific backings.
  const storeFontFamily = useUiStore((s) => s.fontFamily)
  const storeCjkFontFamily = useUiStore((s) => s.cjkFontFamily)
  const storeFontSize = useUiStore((s) => s.fontSize)
  const storeFontWeight = useUiStore((s) => s.fontWeight)
  const storeLineHeight = useUiStore((s) => s.lineHeight)
  const storeParagraphSpacing = useUiStore((s) => s.paragraphSpacing)
  const storeChapterTitleAlign = useUiStore((s) => s.chapterTitleAlign)
  const storeChapterTitleSize = useUiStore((s) => s.chapterTitleSize)
  const storeChapterTitleTopSpacing = useUiStore((s) => s.chapterTitleTopSpacing)
  const storeChapterTitleBottomSpacing = useUiStore((s) => s.chapterTitleBottomSpacing)
  const storeLetterSpacing = useUiStore((s) => s.letterSpacing)
  const storeIndent = useUiStore((s) => s.indent)
  const storeTextAlignJustify = useUiStore((s) => s.textAlignJustify)
  const storeOverrideBookFont = useUiStore((s) => s.overrideBookFont)
  const storeOverrideBookLayout = useUiStore((s) => s.overrideBookLayout)
  const storeCleanReading = useUiStore((s) => s.cleanReading)
  const storePageColumns = useUiStore((s) => s.pageColumns)
  const storeColumnGap = useUiStore((s) => s.columnGap)
  const storeContinuousScroll = useUiStore((s) => s.continuousScroll)
  const storePageAnimation = useUiStore((s) => s.pageAnimation)
  const storeChineseConversion = useUiStore((s) => s.chineseConversion)
  const storeShowHeader = useUiStore((s) => s.showHeader)
  const storeHeaderLeft = useUiStore((s) => s.headerLeft)
  const storeHeaderCenter = useUiStore((s) => s.headerCenter)
  const storeHeaderRight = useUiStore((s) => s.headerRight)
  const storeShowFooter = useUiStore((s) => s.showFooter)
  const storeFooterLeft = useUiStore((s) => s.footerLeft)
  const storeFooterCenter = useUiStore((s) => s.footerCenter)
  const storeFooterRight = useUiStore((s) => s.footerRight)
  const storeMarginalFontSize = useUiStore((s) => s.marginalFontSize)
  const storeShowFriendIdeas = useUiStore((s) => s.showFriendIdeas)
  const storeIdeaDisplayMode = useUiStore((s) => s.ideaDisplayMode)
  const scrollPageWidth = useUiStore((s) => s.scrollPageWidth)
  const scrollHorizontalPadding = useUiStore((s) => s.scrollHorizontalPadding)
  const scrollVerticalPadding = useUiStore((s) => s.scrollVerticalPadding)
  const pagePageWidth = useUiStore((s) => s.pagePageWidth)
  const pageHorizontalPadding = useUiStore((s) => s.pageHorizontalPadding)
  const pageVerticalPadding = useUiStore((s) => s.pageVerticalPadding)

  const globalSettings: GlobalReadingSettings = useMemo(() => ({
    fontFamily: storeFontFamily,
    cjkFontFamily: storeCjkFontFamily,
    fontSize: storeFontSize,
    fontWeight: storeFontWeight,
    overrideBookFont: storeOverrideBookFont,
    lineHeight: storeLineHeight,
    paragraphSpacing: storeParagraphSpacing,
    letterSpacing: storeLetterSpacing,
    indent: storeIndent,
    textAlignJustify: storeTextAlignJustify,
    chapterTitleAlign: storeChapterTitleAlign,
    chapterTitleSize: storeChapterTitleSize,
    chapterTitleTopSpacing: storeChapterTitleTopSpacing,
    chapterTitleBottomSpacing: storeChapterTitleBottomSpacing,
    overrideBookLayout: storeOverrideBookLayout,
    readingMode: storeReadingMode,
    pageColumns: storePageColumns,
    columnGap: storeColumnGap,
    continuousScroll: storeContinuousScroll,
    pageAnimation: storePageAnimation,
    chineseConversion: storeChineseConversion,
    cleanReading: storeCleanReading,
    showHeader: storeShowHeader,
    headerLeft: storeHeaderLeft,
    headerCenter: storeHeaderCenter,
    headerRight: storeHeaderRight,
    showFooter: storeShowFooter,
    footerLeft: storeFooterLeft,
    footerCenter: storeFooterCenter,
    footerRight: storeFooterRight,
    marginalFontSize: storeMarginalFontSize,
    showFriendIdeas: storeShowFriendIdeas,
    ideaDisplayMode: storeIdeaDisplayMode,
    scrollPageWidth,
    scrollHorizontalPadding,
    scrollVerticalPadding,
    pagePageWidth,
    pageHorizontalPadding,
    pageVerticalPadding,
  }), [
    storeFontFamily, storeCjkFontFamily, storeFontSize, storeFontWeight, storeOverrideBookFont,
    storeLineHeight, storeParagraphSpacing, storeLetterSpacing, storeIndent, storeTextAlignJustify,
    storeChapterTitleAlign, storeChapterTitleSize, storeChapterTitleTopSpacing, storeChapterTitleBottomSpacing,
    storeOverrideBookLayout, storeReadingMode, storePageColumns, storeColumnGap, storeContinuousScroll,
    storePageAnimation, storeChineseConversion, storeCleanReading, storeShowHeader, storeHeaderLeft,
    storeHeaderCenter, storeHeaderRight, storeShowFooter, storeFooterLeft, storeFooterCenter,
    storeFooterRight, storeMarginalFontSize, storeShowFriendIdeas, storeIdeaDisplayMode,
    scrollPageWidth, scrollHorizontalPadding, scrollVerticalPadding,
    pagePageWidth, pageHorizontalPadding, pageVerticalPadding,
  ])

  // Per-book settings belong to the current user and BookVersion, not to the
  // shared content revision. Guests keep their theme group in browser-local
  // storage; the other groups need the server.
  const storedReaderSettings = bookQuery.data?.data?.readerSettings
  const bookThemeGroup = guestThemeKey
    ? (guestTheme?.key === guestThemeKey ? guestTheme.theme : storedGuestTheme)
    : storedReaderSettings?.theme
  const bookGroups: BookSettingGroups = useMemo(() => ({
    font: storedReaderSettings?.font,
    layout: storedReaderSettings?.layout,
    display: storedReaderSettings?.display,
    theme: bookThemeGroup,
  }), [storedReaderSettings, bookThemeGroup])
  const effectiveSettings = useMemo(() => mergeBookSettings(globalSettings, bookGroups), [globalSettings, bookGroups])
  effectiveReadingModeRef.current = effectiveSettings.readingMode
  const { showFriendIdeas } = effectiveSettings
  const publicIdeas = useReaderIdeas(id, showFriendIdeas && !revisionQuarantined, displayedRevisionId)
  const publicMarkers = useMemo(() => publicIdeas.isError || !showFriendIdeas ? [] : (publicIdeas.data?.data ?? []).filter((idea) => !idea.own && idea.locationAvailable), [publicIdeas.isError, publicIdeas.data, showFriendIdeas])

  const settingsSessionEpoch = getSessionEpoch()
  const settingsWrites = useMemo(() => ({
    epoch: settingsSessionEpoch,
    cacheId,
    pending: null as ReaderBookSettings | null,
    timer: null as ReturnType<typeof setTimeout> | null,
    needsRefresh: false,
  }), [cacheId, settingsSessionEpoch])
  const { mutate: persistSettings } = useMutation({
    mutationKey: ['reader-book-settings', cacheId],
    scope: { id: `reader-book-settings:${cacheId}` },
    networkMode: local ? 'always' : 'online',
    mutationFn: async (write: { patch: ReaderBookGroupsPatch; save: typeof dataSource.saveSettings; queue: typeof settingsWrites }) => {
      if (write.queue.epoch === getSessionEpoch()) await write.save(write.patch)
    },
    onError: (_error, write) => {
      if (write.queue.epoch !== getSessionEpoch()) return
      write.queue.needsRefresh = true
      notify.error({ key: 'reader.settingsSaveFailed' }, { dedupeKey: `reader-settings:${write.queue.cacheId}` })
    },
    onSettled: (_data, _error, write) => {
      if (write.queue.epoch === getSessionEpoch() && write.queue.needsRefresh && write.queue.timer === null &&
        queryClient.isMutating({ mutationKey: ['reader-book-settings', write.queue.cacheId], exact: true }) <= 1) {
        write.queue.needsRefresh = false
        void queryClient.invalidateQueries({ queryKey: ['book', write.queue.cacheId] })
      }
    },
  })
  const flushSettings = useCallback(() => {
    if (settingsWrites.timer !== null) clearTimeout(settingsWrites.timer)
    settingsWrites.timer = null
    const patch = settingsWrites.pending
    settingsWrites.pending = null
    if (patch) persistSettings({ patch, save: dataSource.saveSettings, queue: settingsWrites })
  }, [dataSource.saveSettings, persistSettings, settingsWrites])
  const saveGroups = useCallback((patch: ReaderBookGroupsPatch, immediate = false) => {
    const queryKey = ['book', cacheId]
    void queryClient.cancelQueries({ queryKey })
    queryClient.setQueryData(['book', cacheId], (old: { data: BookDetailRes } | undefined) => {
      if (!old?.data) return old
      const readerSettings = mergeReaderBookGroups(old.data.readerSettings ?? {}, patch)
      return { ...old, data: { ...old.data, readerSettings } }
    })
    if (immediate) {
      // A reset followed by enable must reach storage as two ordered writes.
      flushSettings()
      persistSettings({ patch, save: dataSource.saveSettings, queue: settingsWrites })
      return
    }
    settingsWrites.pending = mergeReaderBookGroups(settingsWrites.pending ?? {}, patch)
    if (settingsWrites.timer !== null) clearTimeout(settingsWrites.timer)
    settingsWrites.timer = setTimeout(flushSettings, 400)
  }, [cacheId, dataSource.saveSettings, flushSettings, persistSettings, queryClient, settingsWrites])
  useEffect(() => () => flushSettings(), [flushSettings])

  // --- Per-book preset binding ----------------------------------------------
  // Same optimistic-cache pattern as the settings mutation above.
  const presetOwner: ClientPreferenceOwner = authUser ? { kind: 'account', connectionId: 'same-origin', accountId: authUser.id } : { kind: 'device' }
  const localPresetBinding = (bookQuery.data?.data as ClientLibraryDetailView | undefined)?.clientPresetBinding
  const boundPresetId = local ? resolveClientPresetBinding(localPresetBinding, presetOwner) : bookQuery.data?.data?.readerSettings?.boundPresetId ?? null
  const bindPresetMutation = useMutation({
    mutationFn: async (presetId: string | null) =>
      local ? await local.bindPreset(presetId, presetOwner) : await remote.bindPreset(presetId),
    onMutate: (presetId) => {
      queryClient.setQueryData(['book', cacheId], (old: { data: ClientLibraryDetailView } | undefined) => {
        if (!old?.data) return old
        if (local) return { ...old, data: { ...old.data, clientPresetBinding: presetId === null ? null : { presetId, owner: presetOwner } } }
        const readerSettings = { ...(old.data.readerSettings ?? {}) }
        if (presetId === null) delete readerSettings.boundPresetId
        else readerSettings.boundPresetId = presetId
        return { ...old, data: { ...old.data, readerSettings } }
      })
    },
    onError: () => {
      void queryClient.invalidateQueries({ queryKey: ['book', cacheId] })
      notify.error({ key: 'reader.settingsSaveFailed' }, { dedupeKey: `reader-settings:${cacheId}` })
    },
  })
  const setBoundPreset = useCallback((presetId: string | null) => {
    bindPresetMutation.mutate(presetId)
  }, [bindPresetMutation])

  // Binding resolution: the open book's bound preset heads the resolution
  // chain (bound > device active > global); leaving or switching books falls
  // back to the device chain. The store writes only on actual change, so
  // this never loops with the routing fold.
  const setBoundPresetId = useUiStore((s) => s.setBoundPresetId)
  const applyReadingResolution = useUiStore((s) => s.applyReadingResolution)
  useEffect(() => {
    setBoundPresetId(boundPresetId)
    applyReadingResolution()
    return () => {
      setBoundPresetId(null)
      applyReadingResolution()
    }
  }, [boundPresetId, setBoundPresetId, applyReadingResolution])

  type GroupKey = keyof BookSettingGroups
  const activeGroups = useRef(bookGroups)
  activeGroups.current = bookGroups
  // Field writes: into the book's group when enabled, else the shared chain
  // (bound preset first, then device active, else global) via the store's
  // key-based write, which follows the book's effective reading mode for the
  // dual-backed page geometry.
  const globalSetterForKey = useCallback(
    (key: string, value: number | boolean | string) => {
      useUiStore.getState().setReadingSetting(key, value, effectiveReadingModeRef.current)
    },
    [],
  )
  const updateField = useCallback(
    (key: string, value: number | boolean | string) => {
      const { group, patch } = settingPatchForKey(key, value as never, effectiveReadingModeRef.current)
      if (activeGroups.current[group]) saveGroups({ [group]: patch })
      else globalSetterForKey(key, value)
    },
    [saveGroups, globalSetterForKey],
  )

  // Per-book device font picks stay on this device; they shadow the group's
  // synced font ids when the font group is on.
  const bookFontKey = local ? cacheId : JSON.stringify([authUser?.id, cacheId])
  const storedBookDeviceFonts = useMemo(() => getBookDeviceFonts(bookFontKey), [bookFontKey])
  const [deviceFontEdits, setDeviceFontEdits] = useState<{ key: string; fonts?: BookDeviceFontSelection }>()
  const bookDeviceFontsState = bookGroups.font
    ? (deviceFontEdits?.key === bookFontKey ? deviceFontEdits.fonts : storedBookDeviceFonts)
    : undefined
  const setBookDeviceFont = useCallback((slot: 'primary' | 'cjk', fontId: string | null) => {
    const next = { ...bookDeviceFontsState }
    if (fontId) next[slot] = fontId
    else delete next[slot]
    const fonts = next.primary || next.cjk ? next : undefined
    setBookDeviceFonts(bookFontKey, fonts ?? null)
    setDeviceFontEdits({ key: bookFontKey, fonts })
  }, [bookDeviceFontsState, bookFontKey])
  const setGroupEnabled = useCallback((group: GroupKey, enabled: boolean) => {
    const next = enabled ? {} : null
    if (guestThemeKey) {
      if (group === 'theme') {
        activeGroups.current = { ...activeGroups.current, theme: next ?? undefined }
        setGuestTheme({ key: guestThemeKey, theme: next ?? undefined })
        try {
          if (next) localStorage.setItem(guestThemeKey, JSON.stringify(next))
          else localStorage.removeItem(guestThemeKey)
        } catch { /* The appearance remains available for the open book in private mode. */ }
      }
      return
    }
    if (group === 'font' && !enabled) {
      setBookDeviceFonts(bookFontKey, null)
      setDeviceFontEdits({ key: bookFontKey })
    }
    activeGroups.current = { ...activeGroups.current, [group]: next ?? undefined }
    saveGroups({ [group]: next }, true)
  }, [bookFontKey, saveGroups, guestThemeKey])

  const readingMode = effectiveSettings.readingMode
  const isIdeaSidebarOpen = useReaderState((s) => s.ideaSidebarOpen)

  // --- Appearance (theme group + global layers) ---------------------------
  const themeLibrary = useUiStore((s) => s.themeLibrary)
  const globalAppearanceState = useUiStore(selectGlobalAppearanceState)
  const themeSlot = useUiStore(selectReadingThemeSlot)
  const appearance = useMemo(
    () => resolveAppearance(themeLibrary, globalAppearanceState, bookThemeGroup, themeSlot),
    [themeLibrary, globalAppearanceState, bookThemeGroup, themeSlot],
  )
  // The book's resolved appearance materializes into the session override so
  // every downstream selector (colors, CSS, rules, wallpaper) sees it; without
  // a book theme group the store's global-layer selectors resolve directly.
  const composition = useMemo(() => {
    if (!bookThemeGroup) return null
    return materializeTheme(themeLibrary, {
      id: 'book-appearance',
      name: '',
      cards: { paletteId: appearance.effectivePaletteId, cssId: appearance.cssId, highlightIds: appearance.highlightIds },
    })
  }, [bookThemeGroup, themeLibrary, appearance])

  const setReaderThemeOverride = useUiStore((s) => s.setReaderThemeOverride)
  const setReaderThemeTrial = useUiStore((s) => s.setReaderThemeTrial)
  useEffect(() => {
    setReaderThemeOverride(id, null, composition)
    return () => setReaderThemeOverride(null, null)
  }, [id, composition, setReaderThemeOverride])
  useEffect(() => () => setReaderThemeTrial(null, null), [id, setReaderThemeTrial])

  // Theme-tab writes. Global scope: the store's appearance layers. Book scope
  // (theme group enabled): patch the book's theme group; conflicts resolve by
  // writing only into the current editing scope.
  const patchBookTheme = useCallback((patch: NonNullable<ReaderBookGroupsPatch['theme']>) => {
    if (guestThemeKey) {
      const next = mergeReaderBookGroups({ theme: bookThemeGroup }, { theme: patch }).theme ?? {}
      setGuestTheme({ key: guestThemeKey, theme: next })
      try {
        localStorage.setItem(guestThemeKey, JSON.stringify(next))
      } catch { /* The appearance remains available for the open book in private mode. */ }
      return
    }
    saveGroups({ theme: patch }, true)
  }, [guestThemeKey, bookThemeGroup, saveGroups])

  const pickTheme = useCallback((themeId: string) => {
    const slot = themeSlot
    const theme = findThemeCombination(themeLibrary, themeId)
    if (!theme) return
    if (activeGroups.current.theme) {
      const cssMode = bookThemeGroup?.css?.mode ?? globalAppearanceState.cssMode
      const changes = themeApplication(theme, appearance, cssMode === 'follow' || bookThemeGroup?.selections?.[slot]?.legacyCards?.cssId !== undefined,
        bookThemeGroup?.highlights ?? { adds: [], removes: [] }, globalAppearanceState.highlightRemoves)
      patchBookTheme({
        selections: { [slot]: { themeId, paletteId: theme.cards.paletteId ? null : appearance.effectivePaletteId } },
        ...changes,
      })
    } else {
      useUiStore.getState().setGlobalReadingTheme(themeId, slot)
    }
  }, [themeSlot, themeLibrary, appearance, bookThemeGroup, globalAppearanceState, patchBookTheme])

  const pickPalette = useCallback((paletteId: string) => {
    const slot = themeSlot
    if (activeGroups.current.theme) {
      patchBookTheme({ selections: { [slot]: { themeId: null, ...bookThemeGroup?.selections?.[slot], paletteId } } })
    } else {
      useUiStore.getState().setGlobalSlotPalette(slot, paletteId)
    }
  }, [themeSlot, bookThemeGroup, patchBookTheme])

  const setCssOverride = useCallback((mode: 'off' | 'card', cssId?: string | null) => {
    if (activeGroups.current.theme) {
      patchBookTheme({ css: mode === 'card' ? { mode, cssId: cssId ?? null } : { mode } })
    } else {
      useUiStore.getState().setGlobalAppearanceCss(mode, cssId)
    }
  }, [patchBookTheme])

  const toggleHighlight = useCallback((ruleId: string) => {
    const bookTheme = activeGroups.current.theme
    const layers = toggleAppearanceHighlight(themeLibrary, globalAppearanceState, bookTheme, themeSlot, ruleId)
    if (!layers) return
    if (bookTheme) patchBookTheme({ highlights: layers })
    else useUiStore.getState().setGlobalHighlightLayers(layers)
  }, [themeLibrary, globalAppearanceState, themeSlot, patchBookTheme])

  const viewSettingsContextValue = useMemo(
    () => ({
      effective: effectiveSettings,
      groups: bookGroups,
      setGroupEnabled,
      updateField,
      bookDeviceFonts: bookDeviceFontsState,
      setBookDeviceFont,
      boundPresetId,
      setBoundPreset,
      bookTheme: bookThemeGroup,
      appearance,
      pickTheme,
      pickPalette,
      setCss: setCssOverride,
      toggleHighlight,
    }),
    [effectiveSettings, bookGroups, setGroupEnabled, updateField, bookDeviceFontsState, setBookDeviceFont, boundPresetId, setBoundPreset, bookThemeGroup, appearance, pickTheme, pickPalette, setCssOverride, toggleHighlight],
  )

  const progressQuery = useQuery({
    queryKey: ['progress', cacheId, isGuest ? 'guest' : 'user'],
    networkMode: local || cachedRevisionId !== undefined || localOpeningUserId ? 'always' : 'online',
    queryFn: ({ signal }) => local ? local.getProgress() : remote.getProgress(signal),
    enabled: !!id && !awaitingCacheForOnlineQuery,
    // Signed-in startup waits for this mount's progress read, which can resolve
    // from a validated local opening even when the query already holds data.
    staleTime: local || isGuest ? Infinity : 0,
    refetchOnWindowFocus: false,
    refetchOnReconnect: !local,
  })
  const liveProgressKey = ['reader-live-progress', authUser?.id, id, authRevision]
  const liveProgress = useQuery({
    queryKey: liveProgressKey,
    queryFn: async ({ signal }) => {
      const requestedAt = Date.now()
      return { requestedAt, progress: await remote.readLatestProgress(signal) }
    },
    enabled: Boolean(id && authUser && !local && !isGuest),
    staleTime: 1_000,
    refetchOnMount: 'always',
    refetchOnWindowFocus: true,
    refetchOnReconnect: 'always',
    retry: false,
  })
  const refreshLiveProgress = liveProgress.refetch
  const liveProgressUpdatedAt = useRef(0)
  liveProgressUpdatedAt.current = liveProgress.dataUpdatedAt
  const lastReadingActivity = useRef(0)
  const markReadingActivity = useCallback(() => {
    lastReadingActivity.current = performance.now()
  }, [])
  useEffect(() => {
    if (!authUser || local || isGuest) return
    markReadingActivity()
    const onFocus = () => {
      if (document.visibilityState !== 'visible') return
      markReadingActivity()
      if (Date.now() - liveProgressUpdatedAt.current >= 1_000) {
        void refreshLiveProgress({ cancelRefetch: false })
      }
    }
    const onMovement = (event: Event) => {
      const now = performance.now()
      const idle = now - lastReadingActivity.current >= 30_000
      lastReadingActivity.current = now
      const pointer = event.type === 'reader-pointermove'
        ? (event as CustomEvent<{ buttons: number; pointerType: string; hasSelection: boolean }>).detail
        : (event as PointerEvent)
      if (idle && document.visibilityState === 'visible' && !pointer.buttons && pointer.pointerType !== 'touch'
        && !('hasSelection' in pointer && pointer.hasSelection)) {
        void refreshLiveProgress({ cancelRefetch: false })
      }
    }
    window.addEventListener('pointermove', onMovement)
    window.addEventListener('reader-pointermove', onMovement)
    window.addEventListener('focus', onFocus)
    return () => {
      window.removeEventListener('pointermove', onMovement)
      window.removeEventListener('reader-pointermove', onMovement)
      window.removeEventListener('focus', onFocus)
    }
  }, [authUser, local, isGuest, markReadingActivity, refreshLiveProgress])


  const progressMutation = useMutation({
    networkMode: local || cachedRevisionId !== undefined ? 'always' : 'online',
    mutationFn: async ({ body, generation }: { body: ReadingProgressUpdateReq; generation: number }) => {
      if (!local && !isGuest && useAuthStore.getState().user?.id !== authUser?.id) {
        throw new DOMException('Progress account changed', 'AbortError')
      }
      try {
        return await (local ? local.saveProgress(body) : remote.saveProgress(body, generation))
      } catch (error) {
        if ((local || generation === remote.progressWriteGeneration())
          && !(error instanceof ApiError && error.code === 'READING_PROGRESS_CONFLICT')
          && !(error instanceof DOMException && error.name === 'AbortError')) {
          pendingProgress.current ??= body
        }
        throw error
      }
    },
    onMutate: async ({ body, generation }) => {
      if (!authUser || local) return undefined
      const sessionRevision = getAuthSessionRevision()
      const userId = authUser.id
      await queryClient.cancelQueries({ queryKey: ['books'] })
      if (sessionRevision !== getAuthSessionRevision() || userId !== (useAuthStore.getState().user?.id ?? null)
        || generation !== remote.progressWriteGeneration()) {
        return undefined
      }
      const book = bookQuery.data?.data
      const optimisticAt = Date.now()
      const previousItems = new Map<string, { target: ClientLibraryBookView | undefined; evicted: ClientLibraryBookView | undefined }>()
      for (const query of queryClient.getQueryCache().findAll({ queryKey: ['books'] })) {
        if (!isRecentlyReadQueryKey(query.queryKey)) continue
        const keyId = JSON.stringify(query.queryKey)
        const current = queryClient.getQueryData<ClientLibraryListView>(query.queryKey)
        const target = current?.data.find((item) => item.id === id)
        const evicted = current && !target && current.data.length > 0 ? current.data[current.data.length - 1] : undefined
        previousItems.set(keyId, { target, evicted })
        queryClient.setQueryData<ClientLibraryListView>(query.queryKey, (old) => {
          if (!old) return old
          const existing = old.data.find((item) => item.id === id)
          const source = existing ?? book
          if (!source) return old
          const promoted = {
            ...source,
            progress: body.percent,
            lastReadAt: optimisticAt,
          }
          return {
            ...old,
            data: [promoted, ...old.data.filter((item) => item.id !== id)]
              .sort((a, b) => (b.lastReadAt ?? 0) - (a.lastReadAt ?? 0))
              .slice(0, old.data.length),
          }
        })
      }
      return { sessionRevision, userId, optimisticAt, previousItems }
    },
    onSuccess: (result) => {
      setLocalSaveError(null)
      if (!local && useAuthStore.getState().user?.id !== authUser?.id) return
      queryClient.setQueryData(['progress', cacheId, isGuest ? 'guest' : 'user'], (old: { data: ReadingProgressRes | null } | undefined) =>
        mergeProgressSaveCache(old, result),
      )
      void queryClient.invalidateQueries({ queryKey: ['progress', cacheId, isGuest ? 'guest' : 'user'], refetchType: 'none' })
    },
    onError: (error, _write, context) => {
      if (
        context
        && context.sessionRevision === getAuthSessionRevision()
        && context.userId === (useAuthStore.getState().user?.id ?? null)
      ) {
        for (const query of queryClient.getQueryCache().findAll({ queryKey: ['books'] })) {
          if (!isRecentlyReadQueryKey(query.queryKey)) continue
          const keyId = JSON.stringify(query.queryKey)
          if (!context.previousItems.has(keyId)) continue
          const previous = context.previousItems.get(keyId)
          queryClient.setQueryData<ClientLibraryListView>(query.queryKey, (old) => {
            if (!old) return old
            const currentItem = old.data.find((item) => item.id === id)
            // Only undo if this list still holds the exact optimistic update from this mutation.
            if (!currentItem || currentItem.lastReadAt !== context.optimisticAt) return old
            const restored = old.data.filter((item) => item.id !== id)
            if (previous?.target) restored.push(previous.target)
            else if (previous?.evicted && !restored.some((item) => item.id === previous.evicted!.id)) {
              restored.push(previous.evicted)
            }
            return {
              ...old,
              data: restored.sort((a, b) => (b.lastReadAt ?? 0) - (a.lastReadAt ?? 0)),
            }
          })
        }
      }
      if (local) setLocalSaveError(error instanceof Error ? error.message : '本地保存失败')
      if (!local && error instanceof ApiError && error.code === 'READING_PROGRESS_CONFLICT') {
        void queryClient.invalidateQueries({ queryKey: liveProgressKey, exact: true })
      }
    },
  })

  const pendingProgress = useRef<ReadingProgressUpdateReq | null>(null)
  const saveTimer = useRef<ReturnType<typeof setTimeout> | null>(null)
  const mutateProgressRef = useRef<(body: ReadingProgressUpdateReq) => void>(() => {})
  mutateProgressRef.current = (body) => progressMutation.mutate({ body, generation: remote.progressWriteGeneration() })
  const restoreGateRef = useRef<RestoreGate | null>(null)
  if (restoreGateRef.current === null) restoreGateRef.current = createRestoreGate()

  const segmentTrackerRef = useRef(createSegmentTracker())

  // Session-only jump history (browser semantics); cleared on book switch below
  const jumpHistoryRef = useRef(createJumpHistory())
  const [historyCaps, setHistoryCaps] = useState({ canBack: false, canForward: false })
  const currentCfiRef = useRef<string | null>(null)
  const syncHistoryCaps = useCallback(() => {
    setHistoryCaps({ canBack: jumpHistoryRef.current.canBack(), canForward: jumpHistoryRef.current.canForward() })
  }, [])
  // Auto-hide drops the stack (and with it the capsule) once the user keeps
  // reading or idles past the change-of-mind window
  const historyAutoHideRef = useRef<HistoryAutoHide | null>(null)
  if (historyAutoHideRef.current === null) {
    historyAutoHideRef.current = createHistoryAutoHide(() => {
      jumpHistoryRef.current.clear()
      syncHistoryCaps()
    })
  }

  const flushPendingProgress = useCallback(() => {
    if (saveTimer.current) {
      clearTimeout(saveTimer.current)
      saveTimer.current = null
    }
    // A body buffered while the restore gate is closed must never reach the
    // server — it holds a book-start position that would erase the saved one
    if (restoreGateRef.current?.isPending() || revisionQuarantinedRef.current) return
    if (pendingProgress.current) {
      mutateProgressRef.current(pendingProgress.current)
      pendingProgress.current = null
    }
  }, [])

  const openRestoreGate = useCallback(() => {
    // A body buffered while closed needs no immediate write: the next
    // relocate re-schedules it, and unmount/beforeunload flushes it
    restoreGateRef.current?.open()
  }, [])

  const scheduleProgressSave = useCallback(
    (body: ReadingProgressUpdateReq) => {
      pendingProgress.current = body
      // While a saved position awaits restore, buffer only — openRestoreGate
      // (rendered / explicit jump) re-arms the timer with the settled body
      if (restoreGateRef.current?.isPending()) return
      if (saveTimer.current) clearTimeout(saveTimer.current)
      saveTimer.current = setTimeout(flushPendingProgress, 600)
    },
    [flushPendingProgress]
  )

  useEffect(() => {
    const flush = flushPendingProgress
    window.addEventListener('beforeunload', flush)
    return () => {
      window.removeEventListener('beforeunload', flush)
      flush()
    }
  }, [flushPendingProgress])

  const chaptersQuery = useBookChapters(id, !revisionQuarantined)

  // Gated on bookQuery data: the reader mounts once bookQuery data exists (from
  // cache on reopen or after the initial fetch).
  const contentUrl = local ? (bookQuery.data?.data ? local.namespace : '') : id && bookQuery.data?.data
    ? remote.contentUrl(bookQuery.data.data)
    : ''
  const [revisionUrlOverride, setRevisionUrlOverride] = useState<string | null>(null)
  const [revisionMountGeneration, setRevisionMountGeneration] = useState(0)
  const committedMountGenerationRef = useRef(0)
  const revisionSwitchRef = useRef<{ generation: number; controller: AbortController; revisionId: string } | null>(null)
  const revisionSwitchGeneration = useRef(0)
  const revisionStartupTargetRef = useRef<string | null>(null)
  const latestTocSelectionRef = useRef<{ revisionId: string; previousRevisionId: string; previousContentHash: string | null } | null>(null)
  const revisionSwitchingRef = useRef(false)
  const revisionQuarantinedRef = useRef(false)
  const lastRenderedContentUrlRef = useRef<string | null>(null)
  const rendererContentUrl = revisionUrlOverride ?? contentUrl
  const revisionAccountId = local ? null : authUser?.id

  useEffect(() => {
    clearPreparedReaderContentText()
    revisionSwitchRef.current?.controller.abort()
    revisionSwitchRef.current = null
    revisionSwitchingRef.current = false
    revisionQuarantinedRef.current = false
    setRevisionQuarantined(false)
    displayedRevisionIdRef.current = null
    setDisplayedRevisionId(null)
    lastRenderedContentUrlRef.current = null
    revisionStartupTargetRef.current = null
    latestTocSelectionRef.current = null
    setRevisionUrlOverride(null)
    return () => {
      revisionSwitchRef.current?.controller.abort()
      revisionSwitchRef.current = null
    }
  }, [cacheId, revisionAccountId])

  // Latch initialCfi at first resolve: later refetches of ['progress'] (e.g.
  // StatsPanel mounting) must not remount the renderer
  const initialCfiRef = useRef<string | undefined>(undefined)
  const initialFractionRef = useRef<number | undefined>(undefined)
  const initialCfiScope = `${cacheId}:${authRevision}`
  const initialCfiScopeRef = useRef(initialCfiScope)
  const attemptedLiveProgress = useRef<{ session: typeof remote; checkedAt: number } | null>(null)
  if (initialCfiScopeRef.current !== initialCfiScope) {
    initialCfiScopeRef.current = initialCfiScope
    initialCfiRef.current = undefined
    initialFractionRef.current = undefined
    // The previous book's unsaved position must never flush into this one,
    // and this book's gate starts unarmed until progress latches
    restoreGateRef.current?.open()
    if (saveTimer.current) {
      clearTimeout(saveTimer.current)
      saveTimer.current = null
    }
    pendingProgress.current = null
  }
  // Success only: a failed progress fetch must not be latched as "no saved
  // progress" — the reader shows a retry/start-over prompt until it resolves
  if (initialCfiRef.current === undefined) {
    const progress = progressQuery.data?.data
    const book = bookQuery.data?.data
    const revisionReady = book && (local || isGuest || bookQuery.isFetchedAfterMount)
    if (progressQuery.isSuccess && (local || isGuest || progressQuery.isFetchedAfterMount) && (!progress?.positionFallback || revisionReady)) {
      const restoreTarget = getProgressRestoreTarget(progress, book?.revisionId)
      initialCfiRef.current = restoreTarget.cfi
      // Book-level fraction fallback: used when no CFI was saved (stale after
      // a re-TOC) and by the renderer when the saved CFI fails to resolve
      // (content is unchanged, so the fraction still lands on the same text).
      initialFractionRef.current = restoreTarget.fraction
      restoreGateRef.current?.arm()
    } else if (progressQuery.isError && book && revisionReady && book.cfi !== undefined) {
      // The progress response owns revision-scoped restore targets; book details are the error fallback.
      initialCfiRef.current = book.cfi ?? ''
      initialFractionRef.current = book.progress && book.progress > 0 ? (book.readFraction ?? book.progress / 100) : undefined
      restoreGateRef.current?.arm()
    }
  }

  const [bookReady, setBookReady] = useState(false)
  const [readyContentUrl, setReadyContentUrl] = useState<string | null>(null)
  // The view is torn down and rebuilt for content replacements and Chinese
  // conversion. While that happens the reading area is empty, so the loading
  // surface has to come back — it is keyed to the renderer, not to the file.
  const [viewRebuilding, setViewRebuilding] = useState(false)
  const readerReady = bookReady
    && (readyContentUrl === rendererContentUrl || revisionSwitchingRef.current)
    && !viewRebuilding
  const needsLocalWordCount = bookQuery.data?.data?.format === 'epub' && bookQuery.data.data.meta?.wordCount == null
  useEffect(() => {
    if (!readerReady || !local || !needsLocalWordCount) return
    void local.refreshWordCount().then((updated) => {
      if (updated) return queryClient.invalidateQueries({ queryKey: ['book', cacheId], exact: true })
    }).catch(() => {})
  }, [cacheId, local, needsLocalWordCount, queryClient, readerReady])
  const localOpeningError = liveProgress.error
  const localAccessDenied = Boolean(authUser && !local && localOpeningError instanceof ApiError
    && (localOpeningError.status === 401 || localOpeningError.status === 403 || localOpeningError.code === 'BOOK_NOT_FOUND'))
  const warmUtilities = readerReady && Boolean(authUser)
  useTranslationConfig({ enabled: warmUtilities })
  useAiConfig({ enabled: warmUtilities })
  useDictionaries({ enabled: warmUtilities })
  // kind=parse: renderer onError, the file itself failed to load
  const [loadError, setLoadError] = useState<{ kind: 'parse' } | null>(null)
  // Slow-network hint: the Range path has no global time budget, so a load
  // past 30s is slow, not failed — say "still loading" instead of the old
  // false timeout card (which then self-healed when the load arrived late).
  // Real failures keep coming through the renderer's onError.
  const [slowLoad, setSlowLoad] = useState(false)
  useEffect(() => {
    if (revisionSwitchingRef.current) return
    setBookReady(false)
    setReadyContentUrl(null)
    setLoadError(null)
    setSlowLoad(false)
  }, [rendererContentUrl])

  useEffect(() => {
    if (readerReady || !rendererContentUrl) return
    const timer = setTimeout(() => setSlowLoad(true), 30000)
    return () => clearTimeout(timer)
  }, [readerReady, rendererContentUrl])

  // Both mode uses automatic capture until the manual timer takes ownership.
  const readingTimerMode = useUiStore((s) => s.readingTimerMode)
  const localTimerDestination = useMemo(() => local ? localAutomaticTimerDestination(local.ref, () => { if (localTimerScopeRef.current === cacheId) setLocalTimerError(cacheId) }) : undefined, [local, cacheId])
  const { flush: flushReadingTimer, ping: pingReadingTimer } = useReadingTimer(
    !isGuest && !revisionQuarantined && (readingTimerMode === 'auto' || readingTimerMode === 'both') ? (readerReady ? id : undefined) : undefined,
    localTimerDestination,
    manualTimerStore,
  )
  usePrefetchBookReadingStats(readerReady && !isGuest ? id : undefined)

  const handleStatsTabOpen = useCallback(() => {
    flushReadingTimer()
    if (!localTimerDestination || !local) return
    void localTimerDestination.retry().then(() => {
      if (localTimerScopeRef.current !== cacheId) return
      return queryClient.invalidateQueries({ queryKey: ['reading-records', local.namespace] })
    }).catch(() => { if (localTimerScopeRef.current === cacheId) setLocalTimerError(cacheId) })
  }, [cacheId, flushReadingTimer, local, localTimerDestination, queryClient])

  // Per-chapter word counts for the info-bar field; must precede useReaderRenderer
  const chapterWordCounts = useMemo(() => {
    const chapters = chaptersQuery.data?.data
    if (!chapters?.length) return undefined
    return chapters.map((c) => (c.wordCount != null
      ? c.wordCount
      : c.endOffset !== null && c.startOffset !== null ? c.endOffset - (c.contentStartOffset ?? c.startOffset) : undefined))
  }, [chaptersQuery.data])

  // Text replacements (文本替换 P1): the module-level rule set must be populated
  // before the renderer mounts (replacements apply at section load time), so
  // this effect is declared before useReaderRenderer. Cleared on unmount and
  // book switch so rules never leak into another book's reader.
  // A late-arriving rule set would rebuild the whole view after the first
  // paint (close + open + re-navigate), so the renderer waits for it.
  const { data: replacementsData, isError: replacementsError } = useBookReplacements(id, undefined, local ? undefined : remote.getOpeningReplacements)
  const replacementRules = useMemo(() => (replacementsData?.data ?? []).filter((rule) => rule.locationAvailable !== false), [replacementsData])
  const replacementsReady = replacementsData !== undefined || replacementsError
  useEffect(() => {
    setActiveReplacements(replacementRules)
    return () => setActiveReplacements([])
  }, [replacementRules])

  // A stale replace dialog must not follow the reader into another book
  useEffect(() => {
    setReplaceTarget(null)
    setImageViewer(null)
    setImageContextMenu(null)
    deepLinkHandled.current = false
    pendingDeepLink.current = null
    setProgressStartOver(false)
  }, [id, setReplaceTarget])

  const dismissChrome = useCallback(() => {
    keepChromePinnedRef.current = false
    setChromePinned(false)
    setHeaderSummon(false)
    setFooterSummon(false)
    setCornerDwell(false)
    footerVisibleRef.current = false
    if (headerLeaveTimerRef.current) {
      clearTimeout(headerLeaveTimerRef.current)
      headerLeaveTimerRef.current = null
    }
    if (footerLeaveTimerRef.current) {
      clearTimeout(footerLeaveTimerRef.current)
      footerLeaveTimerRef.current = null
    }
    setSettingsOpen(false)
    const dismissibleSidebarOpen = sidebarOpen && isTouch
    if (dismissibleSidebarOpen) setSidebarOpen(false)
  }, [isTouch, setSidebarOpen, sidebarOpen])

  // One definition of "toggle the reading chrome", shared by the middle-tap
  // gesture and the space key: the dismissal rules (locked desktop sidebar is
  // persistent) are subtle enough that a second copy would drift.
  const toggleChrome = useCallback(() => {
    keepChromePinnedRef.current = false
    // Tap-to-toggle: anything visible (pinned bars, summoned bars, settings popover,
    // or a dismissible sidebar) closes on tap. A locked desktop sidebar is
    // persistent and must not participate in reading-chrome dismissal.
    const dismissibleSidebarOpen = sidebarOpen && isTouch
    const isShowing = chromePinned || headerVisible || footerVisible || settingsOpen || dismissibleSidebarOpen
    if (isShowing) {
      dismissChrome()
    } else {
      setChromePinned(true)
    }
  }, [chromePinned, headerVisible, footerVisible, settingsOpen, sidebarOpen, isTouch, dismissChrome])

  const settingsSync = useSettingsSyncStore()
  const resolvedBoundPresetId = useUiStore((s) => s.boundPresetId)
  const settingsReady = !!local || isGuest || (settingsSync.userId === authUser?.id && settingsSync.ready)
  const settingsFailed = !local && !isGuest && settingsSync.userId === authUser?.id && settingsSync.failed

  const switchRevisionForNavigation = useCallback(async (intent: {
    target?: string
    sectionHref?: string
    chapterNavigation: boolean
    previousRevisionId: string
    previousContentHash: string | null
    explicitRevisionId?: string
  }) => {
    if (!contentUrl || !bookQuery.data?.data) return
    const generation = ++revisionSwitchGeneration.current
    revisionSwitchRef.current?.controller.abort()
    const controller = new AbortController()
    revisionSwitchRef.current = { generation, controller, revisionId: '' }
    revisionSwitchingRef.current = true
    revisionQuarantinedRef.current = true
    setRevisionQuarantined(true)
    if (saveTimer.current) {
      clearTimeout(saveTimer.current)
      saveTimer.current = null
    }
    pendingProgress.current = null
    navInFlightRef.current = true

    try {
      const prepared = await prepareRevisionNavigation(contentUrl, {
        bookId: id,
        revisionId: intent.previousRevisionId,
        contentHash: intent.previousContentHash,
        generated: bookQuery.data.data.format === 'txt',
      }, intent, controller.signal)
      if (generation !== revisionSwitchGeneration.current || controller.signal.aborted) return
      const { latest, target, targetPath, targetText, toc } = prepared
      if (!target) {
        if (toc.length) {
          latestTocSelectionRef.current = {
            revisionId: latest.manifest.revisionId,
            previousRevisionId: intent.previousRevisionId,
            previousContentHash: intent.previousContentHash,
          }
          setTocItems(toc, id)
        }
        notify.info({ key: 'reader.positionUnavailableAfterEdit' }, { dedupeKey: `reader-position:${id}:${latest.manifest.revisionId}` })
        navInFlightRef.current = false
        revisionSwitchingRef.current = false
        revisionSwitchRef.current = null
        setNavPending(false)
        setPendingNavChapter(null)
        return
      }

      const latestUrl = buildRevisionContentUrl(contentUrl, latest.manifest.revisionId)
      if (generation !== revisionSwitchGeneration.current || controller.signal.aborted || getSessionEpoch() !== latest.epoch) return
      if (!targetPath || targetText === null) throw new ReaderContentError('READER_ENTRY_FAILED', 'The prepared reader chapter could not be transferred')
      primeReaderContentText(latest.manifest, latest.accountScope, targetPath, targetText)

      revisionStartupTargetRef.current = target
      if (intent.explicitRevisionId) {
        latestTocSelectionRef.current = {
          revisionId: latest.manifest.revisionId,
          previousRevisionId: intent.previousRevisionId,
          previousContentHash: intent.previousContentHash,
        }
      }
      revisionSwitchRef.current = { generation, controller, revisionId: latest.manifest.revisionId }
      setNavError(null)
      setPendingNavChapter(null)
      setNavPending(true)
      setRevisionUrlOverride(latestUrl)
      setRevisionMountGeneration((current) => current + 1)
    } catch (error) {
      if (controller.signal.aborted || generation !== revisionSwitchGeneration.current) return
      navInFlightRef.current = false
      revisionSwitchingRef.current = false
      revisionSwitchRef.current = null
      setNavPending(false)
      setPendingNavChapter(null)
      if (error instanceof ReaderContentError && ['UNAUTHORIZED', 'FORBIDDEN', 'BOOK_NOT_FOUND', 'BOOK_FILE_MISSING', 'BOOK_NOT_ACCESSIBLE'].includes(error.code)) {
        return
      }
      notify.error({ key: 'reader.navigationLoadFailed' })
    }
  }, [bookQuery.data, contentUrl, id, setTocItems])

  const cachedMatchesRevision = Boolean(
    cachedRevisionId !== undefined && (!bookQuery.data?.data?.revisionId || cachedRevisionId === bookQuery.data.data.revisionId),
  )
  const cachedBlobQuery = useQuery({
    queryKey: [...remoteBookCacheQueryKey(cacheScope, id), 'file', cachedRevisionId],
    networkMode: 'always',
    enabled: Boolean(!local && id && cachedMatchesRevision),
    queryFn: () => remoteBookCache.getBook(cacheScope, id),
    staleTime: Infinity,
  })
  const cachedRemoteProvider = useMemo(() => {
    if (!cachedMatchesRevision || !cachedBlobQuery.data?.file || cachedBlobQuery.data.record.revisionId !== cachedRevisionId) return undefined
    return localEpubProvider(
      `remote-cache:${cacheScope}:${id}:${cachedRevisionId}`,
      cachedBlobQuery.data.file,
      { cache: true },
    )
  }, [cachedBlobQuery.data, cachedMatchesRevision, cachedRevisionId, cacheScope, id])
  const awaitingCachedBlob = Boolean(!local && cachedMatchesRevision && cachedBlobQuery.isLoading)
  const warmBook = bookQuery.data?.data
  const warmAnchor = progressQuery.data?.data?.positionAnchor
  const warmPath = warmAnchor?.revisionId === warmBook?.revisionId ? warmAnchor?.spineHref : undefined
  const warmCleanReading = !!warmBook && !!effectiveSettings.cleanReading && canUseCleanReading(warmBook.format)
  useEffect(() => {
    if (import.meta.env.MODE === 'test' || local || bookQuery.isError || (!isGuest && !bookQuery.isFetchedAfterMount) || !warmBook?.revisionId
      || !contentUrl || revisionUrlOverride || revisionQuarantined || awaitingCacheRecord || cachedMatchesRevision) return
    const controller = new AbortController()
    void warmRemotePublication(contentUrl, warmBook.size ?? undefined, warmCleanReading, warmPath, controller.signal)
      .catch(() => {})
    return () => controller.abort()
  }, [local, isGuest, bookQuery.isError, bookQuery.isFetchedAfterMount, warmBook?.revisionId, warmBook?.size, contentUrl, revisionUrlOverride,
    revisionQuarantined, awaitingCacheRecord, cachedMatchesRevision, warmCleanReading, warmPath])

  const shortcutOwner = local ? LOCAL_READER_SHORTCUT_SCOPE : authUser?.id ?? null
  const resolvedShortcuts = useCallback(() => readReaderShortcuts(shortcutOwner), [shortcutOwner])
  const userContentCssRaw = useUiStore((st) => selectEffectiveReadingCss(st).contentCss)
  const userUiCssRaw = ''
  // Phase-3 automatic highlight rules: the effective (trial / per-book
  // override / follow) list; the JSON string keeps the selector stable across
  // unrelated store updates.
  const highlightRulesJson = useUiStore((st) => JSON.stringify(selectEffectiveHighlightRules(st)))
  const highlightRules = useMemo(() => JSON.parse(highlightRulesJson) as HighlightRuleDef[], [highlightRulesJson])

  const {
    containerRef,
    renderer,
    fontStack,
    fontCss,
    userUiCss,
    wallpaperUrl,
    wallpaperOpacity,
    wallpaperBlur,
    hasWallpaper,
    preparationFailed,
    retryPreparation,
  } = useReaderRenderer({
    shortcuts: resolvedShortcuts,
    bookProvider: local?.provider ?? cachedRemoteProvider,
    resolvedFonts: local && !authUser ? [] : undefined,
    getOpeningFonts: local ? undefined : remote.getOpeningFonts,
    nonBlockingFonts: Boolean(local),
    ready: settingsReady && resolvedBoundPresetId === boundPresetId && replacementsReady && !awaitingCacheRecord && !awaitingCachedBlob,
    url: !localAccessDenied && (local || isGuest || bookQuery.isFetchedAfterMount) ? rendererContentUrl : '',
    mountGeneration: revisionMountGeneration,
    bookId: id,
    format: bookQuery.data?.data?.format,
    bookSize: bookQuery.data?.data?.size ?? undefined,
    // so it navigates exactly once (to the saved CFI, or to the book start
    // when progress resolved to none)
    initialCfi: initialCfiRef.current,
    initialFraction: initialFractionRef.current,
    settings: effectiveSettings,
    bookFonts: bookGroups.font,
    bookDeviceFonts: bookDeviceFontsState,
    userCss: { content: userContentCssRaw, ui: userUiCssRaw },
    highlightRules,
    onViewRebuilding: (pending) => setViewRebuilding(pending),
    chapterWordCounts,
    onRendered: (renderedUrl) => {
      if (renderedUrl) lastRenderedContentUrlRef.current = renderedUrl
      committedMountGenerationRef.current = revisionMountGeneration
      const activeSwitch = revisionSwitchRef.current
      const renderedRevisionId = local ? bookQuery.data?.data?.revisionId : renderedUrl
        ? new URLSearchParams(new URL(renderedUrl, window.location.href).search).get('revisionId')
        : null
      if (activeSwitch?.revisionId && activeSwitch.revisionId === renderedRevisionId) {
        revisionSwitchRef.current = null
        revisionSwitchingRef.current = false
        revisionQuarantinedRef.current = false
        setRevisionQuarantined(false)
        revisionStartupTargetRef.current = null
        latestTocSelectionRef.current = null
        displayedRevisionIdRef.current = activeSwitch.revisionId
        setDisplayedRevisionId(activeSwitch.revisionId)
        void queryClient.invalidateQueries({ queryKey: ['progress', cacheId, isGuest ? 'guest' : 'user'] })
        void queryClient.invalidateQueries({ queryKey: ['chapters', cacheId] })
        void queryClient.invalidateQueries({ queryKey: ['annotations', cacheId] })
        void queryClient.invalidateQueries({ queryKey: ['reader-ideas', id] })
        void queryClient.invalidateQueries({ queryKey: ['idea-composer', id] })
      }
      if (!activeSwitch?.revisionId && renderedRevisionId) {
        displayedRevisionIdRef.current = renderedRevisionId
        setDisplayedRevisionId(renderedRevisionId)
      }
      setBookReady(true)
      if (renderedUrl) {
        setReadyContentUrl(renderedUrl)
        setRevisionUrlOverride((current) => current ?? renderedUrl)
      }
      setLoadError(null)
      // Initial navigation (saved position, fraction fallback, or book
      // start) has settled — relocate-driven saves may write back again
      openRestoreGate()
    },
    onReady: () => {
      const revisionTarget = revisionStartupTargetRef.current
      if (revisionTarget) {
        revisionStartupTargetRef.current = null
        return revisionTarget
      }
      const pendingHref = useReaderState.getState().pendingTocHref
      if (!pendingHref) return undefined
      setPendingTocHref(null)
      return pendingHref
    },
    onError: () => {
      clearPreparedReaderContentText()
      if (revisionSwitchRef.current?.revisionId) {
        revisionSwitchRef.current = null
        revisionSwitchingRef.current = false
        navInFlightRef.current = false
        setNavPending(false)
        setPendingNavChapter(null)
        setRevisionUrlOverride(lastRenderedContentUrlRef.current)
        setRevisionMountGeneration(committedMountGenerationRef.current)
        setLoadError(null)
        notify.warning(_('reader.navigationLoadFailed'))
        return
      }
      setLoadError({ kind: 'parse' })
    },
    onFootnoteOpen: (entry) => {
      clearReaderSelection(rendererRef.current)
      setSettingsOpen(false)
      setAutoReadingOpen(false)
      setFootnoteEntry(entry)
    },
    onFootnoteClose: () => setFootnoteEntry(null),
    onImageClicked: (image) => {
      setImageContextMenu(null)
      setImageViewer(image)
    },
    onImageContextMenu: (image) => {
      setImageViewer(null)
      setImageContextMenu(image)
    },
    onMediaError: () => {
      if (mediaErrorCooldownRef.current) return
      mediaErrorCooldownRef.current = true
      setTimeout(() => { mediaErrorCooldownRef.current = false }, 3000)
      notify.error({ key: 'reader.mediaLoadFailed' })
    },
    onMediaPlay: () => {
      void playbackCoordinator.claim('media')
    },
    onRelocated: (e) => {
      const pendingHref = useReaderState.getState().pendingNavigationHref
      if (pendingHref) {
        const pendingChapterIndex = pendingHref.startsWith('chapter:')
          ? Number(pendingHref.split(':')[1])
          : null
        if (e.chapterHref === pendingHref || (Number.isInteger(pendingChapterIndex) && e.chapterIndex === pendingChapterIndex)) {
          setPendingNavigationHref(null)
        }
      }
      // The destination is now the committed position — drop the pre-update
      navInFlightRef.current = false
      setPendingNavChapter(null)
      setNavError(null)
      if (e.source === 'reader' && !keepChromePinnedRef.current) {
        setChromePinned(false)
        setCornerDwell(false)
      }
      const activeNoteEditor = useReaderState.getState().noteEditorRange
      const chapterChanged = Boolean(
        (e.chapterHref && currentChapterHref && e.chapterHref !== currentChapterHref) ||
        (e.chapterIndex !== undefined && currentChapterIndex !== null && e.chapterIndex !== currentChapterIndex),
      )
      if (chapterChanged) {
        if (!activeNoteEditor) clearReaderSelection(rendererRef.current)
      }
      setPercent(e.percent)
      setCurrentContentCfi(e.contentCfi ?? null)
      currentCfiRef.current = e.cfi
      setChapterFraction(e.chapterFraction)
      if (e.page !== undefined && e.total !== undefined) {
        setPageInfo({ page: e.page, total: e.total })
      }
      setCurrentChapterHref(e.chapterHref ?? null)
      if (e.chapter) setCurrentChapter(e.chapter)
      if (e.cfi.startsWith('txt:')) {
        const offset = Number(e.cfi.split(':')[1])
        if (!Number.isNaN(offset)) {
          // TXT page/percent are book-wide, so detect chapter start by offset distance
          const chapters = chaptersQuery.data?.data
          const chapter = chapters?.find((c) => c.startOffset !== null && c.endOffset !== null && offset >= c.startOffset && offset < c.endOffset)
          setAtChapterStart(chapter?.startOffset != null && offset - chapter.startOffset < 800)
        }
      } else {
        // foliate emits per-chapter page in both paginated and scrolled flow
        setAtChapterStart((e.pageInChapter ?? 1) <= 1)
      }
      if (e.chapterIndex !== undefined) {
        setCurrentChapterIndex(e.chapterIndex)
      }
      if (e.source === 'sync' || e.source === 'tts') return
      historyAutoHideRef.current?.trackRelocate(e.movedScreens, e.chapterIndex)
      if (!local && !isGuest && restoreGateRef.current?.isPending()) return
      const eventRevisionId = local ? bookQuery.data?.data?.revisionId : e.revisionId
      const expectedRevisionId = revisionSwitchRef.current?.revisionId || displayedRevisionIdRef.current
      if (revisionQuarantinedRef.current || !expectedRevisionId || eventRevisionId !== expectedRevisionId) return
      // Navigation-aware coverage only runs while timing is active
      // (auto timer enabled, or manual timer actively running).
      const timerActive = readingTimerMode === 'auto'
        || readingTimerMode === 'both'
        || manualTimerStore.getState().sessions[id]?.phase === 'running'
      const segmentStartFraction = timerActive && e.fraction !== undefined
        ? trackPosition(segmentTrackerRef.current, e.fraction)
        : undefined
      const readingPosition = { cfi: e.cfi, fraction: e.fraction, segmentStart: segmentStartFraction,
        revisionId: expectedRevisionId, wordCount: bookQuery.data?.data?.meta?.wordCount ?? undefined }
      pingReadingTimer(readingPosition)
      manualTimerStore.getState().updatePosition(id, { ...readingPosition, fraction: e.fraction ?? null, chapterIndex: e.chapterIndex })
      scheduleProgressSave({ ...(displayedRevisionIdRef.current ? { revisionId: displayedRevisionIdRef.current } : {}), cfi: e.cfi, ...(e.contentCfi ? { contentCfi: e.contentCfi } : {}), chapter: e.chapter, ...(e.chapterIndex === undefined ? {} : { chapterIndex: e.chapterIndex }), percent: e.percent, fraction: e.fraction })
    },
    onSelected: (e) => {
      setIsSelectingText(false)
      if (!e && useReaderState.getState().noteEditorRange) return
      if (e) setChromePinned(false)
      setSelection(e)
    },
    onSelectionPosition: (e) => {
      const current = useReaderState.getState().selection
      if (!current || current.cfiRange !== e.cfiRange || (current.visible === false && !e.visible)) return
      setSelection({ ...current, rect: e.rect, geometry: e.geometry, visible: e.visible })
    },
    onTextSelectionStart: () => {
      setIsSelectingText(true)
      setFooterSummon(false)
      setHeaderSummon(false)
    },
    onAnnotationClicked: (e) => {
      annotationClickHandledRef.current = true
      if (annotationClickTimerRef.current) {
        clearTimeout(annotationClickTimerRef.current)
      }
      annotationClickTimerRef.current = setTimeout(() => {
        annotationClickHandledRef.current = false
        annotationClickTimerRef.current = null
      }, 400)

      const current = useReaderState.getState().selection
      // When a range holds both a highlight and ideas, prefer the idea when
      // clicked; drag-selecting the text opens the highlight toolbar.
      const currentRevisionAnnotations = annotations?.data?.filter((a) => a.revisionId == null || a.revisionId === displayedRevisionId)
      const annotation = currentRevisionAnnotations?.find((a) => a.cfiRange === e.cfiRange && a.type === 'note')
        ?? publicMarkers.find((idea) => idea.annotation.cfiRange === e.cfiRange)?.annotation
        ?? currentRevisionAnnotations?.find((a) => a.cfiRange === e.cfiRange && a.type === 'highlight')
        ?? currentRevisionAnnotations?.find((a) => a.cfiRange === e.cfiRange)
      const isSameSelection = current?.cfiRange === e.cfiRange && Boolean(current?.isIdea) === (annotation?.type === 'note')
      if (!annotation || isSameSelection) {
        clearReaderSelection(rendererRef.current)
        return
      }
      rendererRef.current?.deselect()
      setSelection({
        cfiRange: e.cfiRange,
        text: annotation.text,
        rect: e.rect,
        isIdea: annotation.type === 'note',
      })
    },
    onTocReady: (items) => setTocItems(items, id),
    onJumpConfirmed: (e) => {
      if (!e.cfi) return
      jumpHistoryRef.current.push(e.cfi)
      syncHistoryCaps()
      historyAutoHideRef.current?.reset()
      if (isTouch) {
        keepChromePinnedRef.current = true
        setChromePinned(true)
      }
    },
    onNavigatePending: (e) => {
      if (e.started) setNavigationActive(true)
      else if (!e.pending) setNavigationActive(false)
      // The start event carries the destination hint immediately, but the
      // spinner itself is delayed by NavigationPending to avoid fast-jump
      // flashes. A fast relocate may settle before that delayed event exists.
      if (!e.started) setNavPending(e.pending)
      if (e.started) setNavError(null)
      if (e.target) {
        const { sectionIndex, isJump } = e.target
        // Same-chapter page turns do not touch the UI, but explicit same-
        // section jumps still need the in-flight guard for bookmarks.
        if (isJump || sectionIndex !== currentChapterIndex) {
          navInFlightRef.current = true
        }
        if (sectionIndex !== currentChapterIndex) {
          const label = sectionTocLabels?.[sectionIndex]
          if (label) setPendingNavChapter(label)
        }
        // Keep progress tied to the last committed relocation. Updating it
        // optimistically would leave the progress bar on the failed target.
      }
    },
    onRevisionChanged: () => {
      revisionQuarantinedRef.current = true
      setRevisionQuarantined(true)
      void queryClient.cancelQueries({ queryKey: ['progress', cacheId, isGuest ? 'guest' : 'user'] })
      void queryClient.cancelQueries({ queryKey: ['chapters', cacheId] })
      void queryClient.cancelQueries({ queryKey: ['annotations', cacheId] })
      void queryClient.cancelQueries({ queryKey: ['reader-ideas', id] })
      closeSegment(segmentTrackerRef.current)
      if (saveTimer.current) {
        clearTimeout(saveTimer.current)
        saveTimer.current = null
      }
      pendingProgress.current = null
    },
    onRevisionNavigation: (intent) => void switchRevisionForNavigation(intent),
    onNavigateError: (e) => {
      navInFlightRef.current = false
      setNavPending(false)
      // The renderer keeps the last successfully relocated section visible.
      // Do not leave the failed destination in the header or let its
      // optimistic progress look committed.
      setPendingNavChapter(null)
      if (e.target && e.target === pendingDeepLink.current) {
        pendingDeepLink.current = null
        setNavError(null)
        notify.warning(_('profileArchive.positionUnavailable'))
        return
      }
      setNavError({
        target: e.target,
        chapter: e.sectionIndex === undefined ? undefined : sectionTocLabels?.[e.sectionIndex],
      })
    },
    onChromeToggle: toggleChrome,
    onUserJump: () => {
      markReadingActivity()
      // An explicit jump supersedes the in-flight restore: wherever the
      // user lands is their intent and may be saved
      openRestoreGate()
      closeSegment(segmentTrackerRef.current)
    },
    onReplacementInvalid: (e) => {
      // The same invalid patch is reported again on every section reload —
      // toast only the freshly discovered ones
      const known = useReaderState.getState().invalidReplacementIds
      const fresh = e.ids.filter((id) => !known.includes(id))
      if (fresh.length) {
        notify.error({ key: 'reader.replacementsInvalidToast', params: { count: fresh.length } })
      }
      useReaderState.getState().addInvalidReplacementIds(e.ids)
    },
    onAnnotationOrphaned: (e) => {
      useReaderState.getState().addOrphanedAnnotationKeys([`${e.cfiRange}|${e.type}`])
    },
    onInstantAnnotation: (e) => {
      if (revisionQuarantinedRef.current || !displayedRevisionId) return
      const lastStyle = getLastHighlightStyle()
      createAnnotation.mutate({
        cfiRange: e.cfiRange,
        cfiAnchor: e.cfiRange,
        type: 'highlight',
        // Same rawText preference as the toolbar — see SelectionToolbar.highlight
        text: e.rawText ?? e.text,
        color: lastStyle.color,
        style: lastStyle.style,
        chapter: currentChapter ?? undefined,
        revisionId: displayedRevisionId ?? undefined,
        ...(currentChapterHref ? { chapterHref: currentChapterHref } : {}),
      }, { onError: (err) => notify.error(getUserErrorNotification(err, 'annotation.saveFailed')) })
      // "选中即划" keeps the toolbar open so the fresh highlight can be restyled
      if (!e.keepSelection) clearReaderSelection(rendererRef.current)
    },
    onEndOfBookMount: (el) => {
      setEndOfBookMount(el)
    },
  })

  useEffect(() => renderer?.on('userInteraction', markReadingActivity), [renderer, markReadingActivity])

  useEffect(() => {
    const result = liveProgress.data
    const progress = result?.progress
    if (!result || !progress || !renderer || !readerReady || navigationActive || document.visibilityState !== 'visible'
      || revisionQuarantinedRef.current || revisionSwitchingRef.current
      || !displayedRevisionId || (progress.locationAvailable !== false && progress.progressRevisionId !== displayedRevisionId)
      || !remote.isNewerProgress(progress)) return
    if (attemptedLiveProgress.current?.session === remote
      && attemptedLiveProgress.current.checkedAt === liveProgress.dataUpdatedAt) return
    const target = getProgressRestoreTarget(progress, displayedRevisionId)
    const fraction = progress.locationAvailable === false ? undefined : target.fraction ?? progress.fraction ?? progress.percent / 100
    const cfi = target.contentCfi || (fraction === undefined ? target.cfi : '')
    if (!cfi && fraction === undefined && progress.locationAvailable !== false) return
    attemptedLiveProgress.current = { session: remote, checkedAt: liveProgress.dataUpdatedAt }
    const accept = (replacesLocalPosition: boolean) => {
      if (authRevision !== getAuthSessionRevision() || renderer !== rendererRef.current
        || displayedRevisionId !== displayedRevisionIdRef.current || !remote.acceptRemoteProgress(progress, replacesLocalPosition)) return
      if (replacesLocalPosition) {
        closeSegment(segmentTrackerRef.current)
        if (saveTimer.current) clearTimeout(saveTimer.current)
        saveTimer.current = null
        pendingProgress.current = null
      }
      queryClient.setQueryData(['progress', cacheId, 'user'], { data: progress })
      void queryClient.invalidateQueries({ queryKey: ['books'], predicate: (query) => isRecentlyReadQueryKey(query.queryKey) })
    }
    if (!cfi && fraction === undefined) {
      accept(false)
      return
    }
    void renderer.restoreSyncedPosition(cfi, fraction, result.requestedAt).then((restored) => {
      if (restored) accept(restored === true)
    })
  }, [authRevision, cacheId, displayedRevisionId, liveProgress.data, liveProgress.dataUpdatedAt, navigationActive, queryClient, readerReady, remote, renderer])

  // Renderer replacement briefly clears `renderer`; keep the last confirmed
  // format capability so the open settings panel does not remove and recreate
  // the clean-reading row during that transition.
  const cleanReadingSupportRef = useRef({ bookId: '', supported: false })
  const bookFormat = bookQuery.data?.data?.format
  if (cleanReadingSupportRef.current.bookId !== id) {
    cleanReadingSupportRef.current = { bookId: id, supported: false }
  }
  if (bookFormat !== 'epub') {
    cleanReadingSupportRef.current.supported = false
  } else if (renderer) {
    cleanReadingSupportRef.current.supported = !renderer.isFixedLayout
  }
  const cleanReadingSupported = bookFormat === 'epub' && cleanReadingSupportRef.current.supported

  const playbackCoordinator = useMemo(() => new ReaderPlaybackCoordinator(), [])

  // A renderer that is replaced (book switch, settings flip) must not leave
  // the loading surface stuck over a reader that is already gone.
  useEffect(() => { setViewRebuilding(false) }, [renderer])

  useEffect(() => {
    if (deepLinkHandled.current || !readerReady || !renderer) return
    const annotation = deepLinkAnnotation
      ? annotations?.data?.find((item) => item.id === deepLinkAnnotation)
      : undefined
    if (deepLinkAnnotation && !annotation) {
      if (annotations?.data) {
        deepLinkHandled.current = true
        // A different failure from "the position is stale": this id is not in
        // the book at all. Sharing one message made a cache miss (the note was
        // mounted here after this list was cached) indistinguishable from a
        // genuinely broken position.
        notify.warning(_('profileArchive.annotationMissing'))
      }
      return
    }
    // `displayedRevisionId` is the renderer's own state and is null until the
    // content URL has been parsed. Unknown is not a mismatch: the server has
    // already decided `locationAvailable` against the book's current revision,
    // so only a *known* different revision may veto the jump. Vetoing here on
    // "not yet known" hides every imported note behind a toast even though the
    // CFI is valid.
    const revisionMismatch = annotation?.revisionId != null
      && displayedRevisionId != null
      && annotation.revisionId !== displayedRevisionId
    if (annotation && (annotation.locationAvailable === false || revisionMismatch)) {
      deepLinkHandled.current = true
      notify.warning(_('profileArchive.positionUnavailable'))
      return
    }
    const target = deepLinkCfi || annotation?.cfiRange || annotation?.cfiAnchor
    if (!target) return
    deepLinkHandled.current = true
    pendingDeepLink.current = target
    void renderer.display(target).finally(() => {
      if (pendingDeepLink.current === target) pendingDeepLink.current = null
    })
  }, [annotations?.data, displayedRevisionId, readerReady, deepLinkAnnotation, deepLinkCfi, renderer, _])

  // A TOC jump clicked before the renderer became available is queued in the
  // store — apply it as soon as the live renderer can accept navigation.
  useEffect(() => {
    if (!renderer || !pendingTocHref) return
    const href = pendingTocHref
    setPendingTocHref(null)
    const latestTocSelection = latestTocSelectionRef.current
    if (latestTocSelection && revisionQuarantinedRef.current) {
      void switchRevisionForNavigation({
        target: href,
        sectionHref: href.split('#', 1)[0],
        chapterNavigation: true,
        previousRevisionId: latestTocSelection.previousRevisionId,
        previousContentHash: latestTocSelection.previousContentHash,
        explicitRevisionId: latestTocSelection.revisionId,
      })
      return
    }
    void renderer.display(href)
  }, [pendingTocHref, renderer, setPendingTocHref, switchRevisionForNavigation])

  // Rule-set changes after mount must invalidate the cached sections: the
  // renderer tears the view down and reopens it (same mechanism as the
  // Chinese-conversion switch). No-op while the query is still loading.
  useEffect(() => {
    if (!renderer || replacementsData === undefined) return
    void renderer.applyTextReplacements(replacementRules)
  }, [renderer, replacementRules, replacementsData])

  // Byte-weight section boundaries (foliate's own progress model) for the
  // progress strip's drag preview — same model the seek lands by, so the
  // previewed chapter always matches the landing chapter
  const [sectionFractions, setSectionFractions] = useState<number[] | null>(null)
  const [sectionTocLabels, setSectionTocLabels] = useState<string[] | null>(null)
  useEffect(() => {
    setSectionFractions(renderer?.getSectionFractions?.() ?? null)
    setSectionTocLabels(renderer?.getSectionTocLabels?.() ?? null)
  }, [renderer])

  // The loading/error/success branches each render their own container div, so
  // the element identity changes when the book query resolves. Effects that
  // attach listeners to the container must re-run on that swap, hence state.
  const [containerEl, setContainerEl] = useState<HTMLDivElement | null>(null)
  const containerCallbackRef = useCallback((el: HTMLDivElement | null) => {
    containerRef.current = el
    setContainerEl(el)
  }, [containerRef])

  // Push highlight/note annotations into the renderer's overlay layer
  const noteEditorRange = useReaderState((s) => s.noteEditorRange)
  useEffect(() => {
    if (!renderer?.setAnnotations) return
    const list: ReaderAnnotation[] = (annotations?.data ?? [])
      .filter((a) => a.revisionId == null || a.revisionId === displayedRevisionId)
      .filter((a) => a.type === 'highlight' || (a.type === 'note' && a.locationAvailable !== false))
      // Imported annotations without a derivable CFI never render in the reader.
      .filter((a): a is typeof a & { cfiRange: string } => a.cfiRange !== null)
      .map((a) => ({ cfiRange: a.cfiRange, type: a.type as 'highlight' | 'note', color: a.color, style: a.style, note: a.note }))
    list.push(...publicMarkers.filter((idea): idea is typeof idea & { annotation: { cfiRange: string } } => idea.annotation.cfiRange !== null).map((idea) => ({ cfiRange: idea.annotation.cfiRange, type: 'note' as const, color: DEFAULT_IDEA_COLOR, style: 'underline' as const, note: idea.annotation.note })))
    // An idea being composed has no row yet; a pseudo note keeps the dashed
    // underline on its range while the editor is open
    if (noteEditorRange) {
      list.push({ cfiRange: noteEditorRange, type: 'note', color: DEFAULT_IDEA_COLOR, style: 'underline' })
    }
    const utilityTarget = translationTarget ?? dictionaryTarget
    if (utilityTarget?.cfiRange) {
      list.push({ cfiRange: utilityTarget.cfiRange, type: 'highlight', color: 'amber', style: 'highlight' })
    }
    renderer.setAnnotations(list)
  }, [renderer, annotations?.data, publicMarkers, displayedRevisionId, noteEditorRange, translationTarget, dictionaryTarget])

  useLayoutEffect(() => {
    // Desktop toolbar reopens the sidebar if the user had it open previously,
    // whether pinned (side column) or unpinned (floating island).
    // Touch devices have no desktop dock, so the bottom sheet always starts closed.
    const ui = useUiStore.getState()
    resetForBook(
      !isTouch && ui.sidebarRememberedOpen,
      ui.navTabRemembered,
      id,
    )
    // chapterCount starts empty; the effect below syncs it when chapters arrive
    segmentTrackerRef.current = createSegmentTracker()
    jumpHistoryRef.current.clear()
    syncHistoryCaps()
    historyAutoHideRef.current?.dispose()
    currentCfiRef.current = null
    setCurrentContentCfi(null)
  }, [cacheId, id, resetForBook, syncHistoryCaps, isTouch])

  // On desktop, every open/closed toggle is a deliberate choice — remember
  // it (device-local) so the next book open honors it instead of forcing open.
  // Skip stale renders: on a cold refresh the seed effect above has already
  // opened the sidebar while this render still holds the initial `false`, and
  // recording that would wipe the memory before the seed value lands.
  useEffect(() => {
    if (isTouch) return
    if (useReaderState.getState().sidebarOpen !== sidebarOpen) return
    useUiStore.getState().setSidebarRememberedOpen(sidebarOpen)
  }, [sidebarOpen, isTouch])

  // The displacement threshold scales with the chapter count (big books cap it
  // at two chapter widths); update it once the chapters arrive
  useEffect(() => {
    const count = chaptersQuery.data?.data?.length
    if (count) segmentTrackerRef.current.chapterCount = count
  }, [chaptersQuery.data])

  useEffect(() => () => historyAutoHideRef.current?.dispose(), [])

  useEffect(() => {
    if (!readerReady && progressQuery.data?.data?.chapter) {
      setCurrentChapter(progressQuery.data.data.chapter)
    }
  }, [progressQuery.data, readerReady, setCurrentChapter])

  useEffect(() => {
    if (readerReady || !chaptersQuery.data?.data?.length) return
    const cfi = progressQuery.data?.data?.cfi
    if (!cfi?.startsWith('txt:')) return
    const offset = Number(cfi.split(':')[1])
    if (Number.isNaN(offset)) return
    const chapters = chaptersQuery.data.data
    const idx = chapters.findIndex((c) => c.startOffset !== null && c.endOffset !== null && offset >= c.startOffset && offset < c.endOffset)
    if (idx >= 0) {
      setCurrentChapterIndex(idx)
      setCurrentChapter(chapters[idx].title)
    }
  }, [chaptersQuery.data, progressQuery.data, readerReady, setCurrentChapter, setCurrentChapterIndex])

  // content-click relayed from the renderer when the reading area is clicked
  useEffect(() => {
    if (!containerEl) return
    const handler = () => {
      if (useReaderState.getState().translationTarget || useReaderState.getState().dictionaryTarget) {
        useReaderState.getState().setTranslationTarget(null)
        useReaderState.getState().setDictionaryTarget(null)
        return
      }
      if (annotationClickHandledRef.current) return
      setSettingsOpen(false)
      setTtsOpen(false)
      setAutoReadingOpen(false)
      const activeNoteEditor = useReaderState.getState().noteEditorRange
      if (useReaderState.getState().ideaSidebarOpen || Boolean(activeNoteEditor)) {
        return
      }
      clearReaderSelection(rendererRef.current)
    }
    containerEl.addEventListener('content-click', handler)
    return () => {
      containerEl.removeEventListener('content-click', handler)
      if (annotationClickTimerRef.current) clearTimeout(annotationClickTimerRef.current)
    }
  }, [containerEl, setSelection, annotations?.data, publicMarkers])

  // While a floating UI is open (selection bubble / note editor / settings
  // popover), the click that dismisses it must not also turn a page or toggle
  // chrome — the renderer swallows click-to-turn while the guard is held
  const isFloatingSelection = Boolean(selection && (!isIdeaSidebarOpen || !selection.isIdea))
  const popupOpen = isFloatingSelection || settingsOpen || ttsOpen || autoReadingOpen || !!footnoteEntry || !!translationTarget || !!dictionaryTarget
  useEffect(() => {
    if (!popupOpen || !renderer) return
    renderer.pushPopupGuard()
    return () => renderer.popPopupGuard()
  }, [popupOpen, renderer])

  useEffect(() => {
    rendererRef.current = renderer
  }, [renderer])

  const onHistoryBack = useCallback(() => {
    keepChromePinnedRef.current = true
    const target = jumpHistoryRef.current.back(currentCfiRef.current ?? '')
    if (!target) { syncHistoryCaps(); historyAutoHideRef.current?.reset(); return }
    // internal: history navigation itself must not re-enter the back stack;
    // showPending: the user did ask for it, so the indicator stays armed
    closeSegment(segmentTrackerRef.current)
    void rendererRef.current?.display(target, { internal: true, showPending: true })
    syncHistoryCaps()
    historyAutoHideRef.current?.reset()
  }, [syncHistoryCaps])

  const onHistoryForward = useCallback(() => {
    keepChromePinnedRef.current = true
    const target = jumpHistoryRef.current.forward(currentCfiRef.current ?? '')
    if (!target) { syncHistoryCaps(); historyAutoHideRef.current?.reset(); return }
    closeSegment(segmentTrackerRef.current)
    void rendererRef.current?.display(target, { internal: true, showPending: true })
    syncHistoryCaps()
    historyAutoHideRef.current?.reset()
  }, [syncHistoryCaps])

  // Re-measure against the renderer's clipped text viewport after the reading
  // area changes size; the renderer coalesces this with its own frame updates.
  useEffect(() => {
    if (!containerEl || typeof ResizeObserver === 'undefined') return
    let width = containerEl.clientWidth
    let height = containerEl.clientHeight
    const ro = new ResizeObserver(() => {
      if (containerEl.clientWidth === width && containerEl.clientHeight === height) return
      width = containerEl.clientWidth
      height = containerEl.clientHeight
      const currentSelection = useReaderState.getState().selection
      const activeNoteEditor = useReaderState.getState().noteEditorRange
      if (isSelectionIdea(currentSelection, activeNoteEditor)) return
      rendererRef.current?.refreshSelectionPositionNow?.()
    })
    ro.observe(containerEl)
    return () => ro.disconnect()
  }, [containerEl, setSelection, annotations?.data, publicMarkers])

  // Stable context value: a fresh `{ renderer }` object per render would
  // re-render every consumer on each relocate tick, defeating memo below
  const rendererContextValue = useMemo(() => ({ renderer }), [renderer])

  const handleMarkFinished = useCallback(async () => {
    flushReadingTimer()
    if (!isGuest || local) {
      try {
        if (localTimerDestination) await localTimerDestination.retry()
        await updateBookMutation.mutateAsync({ bookId: id, ...(local ? { ref: local.ref } : {}), readStatus: 'finished' })
        notify.success({ key: 'reader.markedAsFinished' })
      } catch (err) {
        notify.error(getUserErrorNotification(err, 'errors.saveFailed'))
      }
    } else {
      notify.success({ key: 'reader.markedAsFinished' })
    }
  }, [flushReadingTimer, id, isGuest, local, localTimerDestination, updateBookMutation])

  const onPrevChapter = useCallback(() => {
    keepChromePinnedRef.current = true
    void rendererRef.current?.prev()
  }, [])

  const onNextChapter = useCallback(() => {
    keepChromePinnedRef.current = true
    void rendererRef.current?.next()
  }, [])

  const onSeek = useCallback((value: number) => {
    keepChromePinnedRef.current = true
    const renderer = rendererRef.current
    if (renderer?.scrollToPercent) {
      void renderer.scrollToPercent(value)
    } else if (containerRef.current) {
      if (readingMode === 'page') {
        const max = Math.max(1, containerRef.current.scrollWidth - containerRef.current.clientWidth)
        containerRef.current.scrollLeft = Math.round((value / 100) * max)
      } else {
        const max = Math.max(1, containerRef.current.scrollHeight - containerRef.current.clientHeight)
        containerRef.current.scrollTop = Math.round((value / 100) * max)
      }
    }
  }, [containerRef, readingMode])

  const onPageUp = useCallback(() => {
    keepChromePinnedRef.current = true
    const renderer = rendererRef.current
    if (renderer?.scrollByPages) {
      void renderer.scrollByPages(-1)
    } else if (containerRef.current) {
      if (readingMode === 'page') {
        containerRef.current.scrollLeft -= containerRef.current.clientWidth
      } else {
        containerRef.current.scrollTop -= containerRef.current.clientHeight
      }
    }
  }, [containerRef, readingMode])

  const onPageDown = useCallback(() => {
    keepChromePinnedRef.current = true
    const renderer = rendererRef.current
    if (renderer?.scrollByPages) {
      void renderer.scrollByPages(1)
    } else if (containerRef.current) {
      if (readingMode === 'page') {
        containerRef.current.scrollLeft += containerRef.current.clientWidth
      } else {
        containerRef.current.scrollTop += containerRef.current.clientHeight
      }
    }
  }, [containerRef, readingMode])

  // Chapter remaining time: derived from the book's reading-ledger speed
  // (knownWords / knownDurationSeconds) when available and plausible, otherwise
  // the fixed 800 words/min default.
  const readingLedgerQuery = useReadingLedger(id, { enabled: readerReady && !isGuest })
  const readingStatsQuery = useBookReadingLedgerStats(
    id,
    undefined,
    readingLedgerQuery.data?.data.dataVersion,
    { enabled: readerReady && !isGuest && readingLedgerQuery.data?.data.dataVersion !== undefined },
  )
  const readingWordsPerMinute = readingStatsQuery.data?.data.wordsPerMinute
  const reflowableEpub = bookQuery.data?.data?.format === 'epub' && !renderer?.isFixedLayout
  const [chapterMetrics, setChapterMetrics] = useState<{
    renderer: BookReader
    cfi: string
    value: EpubChapterMetrics
  }>()
  useEffect(() => {
    if (!reflowableEpub || !renderer?.getEpubChapterMetrics || !currentContentCfi) return
    const request = new AbortController()
    void renderer.getEpubChapterMetrics(request.signal).then((value) => {
      if (!request.signal.aborted && value) setChapterMetrics({ renderer, cfi: currentContentCfi, value })
    }).catch(() => {})
    return () => request.abort()
  }, [renderer, currentContentCfi, reflowableEpub])
  const currentMetrics = chapterMetrics && chapterMetrics.renderer === renderer && chapterMetrics.cfi === currentContentCfi
    ? chapterMetrics.value : undefined
  const estimatedMinutes = useMemo(() => {
    const storedCount = currentChapterIndex == null ? undefined : chaptersQuery.data?.data[currentChapterIndex]?.wordCount
    const epubRemainingWords = currentMetrics && currentMetrics.wordCount > 0 ? currentMetrics.remainingWords : undefined
    const remainingChars = reflowableEpub
      ? epubRemainingWords
      : storedCount == null ? undefined : storedCount * (1 - (chapterFraction ?? 0))
    if (remainingChars == null) return undefined
    return estimateRemainingMinutes(remainingChars, readingWordsPerMinute)
  }, [currentChapterIndex, chapterFraction, chaptersQuery.data, currentMetrics, reflowableEpub, readingWordsPerMinute])

  const chapterRemainingTime = estimatedMinutes === undefined
    ? undefined : _('reader.chapterRemainingTime', { minutes: estimatedMinutes })
  const { showHeader, headerLeft, headerCenter, headerRight, showFooter, footerLeft, footerCenter, footerRight } = effectiveSettings
  const chapterTimeInMarginals = !renderer?.isFixedLayout && (
    (showHeader && [headerLeft, headerCenter, headerRight].includes('chapterRemainingTime'))
    || (showFooter && [footerLeft, footerCenter, footerRight].includes('chapterRemainingTime'))
  )
  useEffect(() => {
    renderer?.setChapterMarginals?.(chapterRemainingTime, currentMetrics?.wordCount)
  }, [renderer, chapterRemainingTime, currentMetrics?.wordCount])

  const onToggleSettings = useCallback(() => {
    if (isTouch) setSidebarOpen(false)
    setTtsOpen(false)
    setAutoReadingOpen(false)
    clearReaderSelection(rendererRef.current)
    setSettingsOpen((v) => !v)
  }, [isTouch, setSidebarOpen])

  const onToggleTts = useCallback(() => {
    setSettingsOpen(false)
    setAutoReadingOpen(false)
    clearReaderSelection(rendererRef.current)
    setTtsOpen((v) => !v)
  }, [])

  const onToggleAutoReading = useCallback(() => {
    setSettingsOpen(false)
    setTtsOpen(false)
    clearReaderSelection(rendererRef.current)
    setAutoReadingOpen((v) => !v)
  }, [])

  // Starting playback means eyes on the text: starting from either panel drops
  // a pinned chrome along with the popover and retracts the header so the view
  // is immediately clean.
  const onAutoReadingStart = useCallback(() => {
    keepChromePinnedRef.current = false
    setChromePinned(false)
    setHeaderSummon(false)
    if (headerLeaveTimerRef.current) {
      clearTimeout(headerLeaveTimerRef.current)
      headerLeaveTimerRef.current = null
    }
    setAutoReadingOpen(false)
  }, [])

  const onTtsStart = useCallback(() => {
    keepChromePinnedRef.current = false
    setChromePinned(false)
    setHeaderSummon(false)
    if (headerLeaveTimerRef.current) {
      clearTimeout(headerLeaveTimerRef.current)
      headerLeaveTimerRef.current = null
    }
    setTtsOpen(false)
  }, [])

  const onToggleFullscreen = useCallback(() => {
    if (!document.fullscreenElement) {
      void document.documentElement.requestFullscreen()
    } else {
      void document.exitFullscreen()
    }
  }, [])

  const onAddBookmark = useCallback(async () => {
    if (revisionQuarantinedRef.current || !displayedRevisionId) return
    const bookmarkCfi = currentContentCfi
    if (!bookmarkCfi) return
    if (currentBookmark) {
      try {
        await deleteAnnotation.mutateAsync(currentBookmark.id)
        notify.success({ key: 'reader.bookmarkRemoved' })
      } catch (err) {
        notify.error(getUserErrorNotification(err, 'reader.bookmarkFailed'))
      }
      return
    }
    // Mid-jump the committed chapter/CFI don't belong to the same position
    // yet — ignore the press until relocate lands the destination
    if (navInFlightRef.current) return
    try {
      const snippet = rendererRef.current?.getSnippet?.(bookmarkCfi, BOOKMARK_CONTEXT_MAX_LENGTH)
      await createAnnotation.mutateAsync({
        cfiRange: bookmarkCfi,
        cfiAnchor: bookmarkCfi,
        type: 'bookmark',
        revisionId: displayedRevisionId ?? undefined,
        text: defaultBookmarkTitle(snippet, currentChapter ?? undefined, _('reader.bookmark')),
        contextText: snippet || undefined,
        chapter: currentChapter ?? undefined,
        ...(currentChapterHref ? { chapterHref: currentChapterHref } : {}),
      })
      notify.success({ key: 'reader.bookmarkAdded' })
    } catch (err) {
      notify.error(getUserErrorNotification(err, 'reader.bookmarkFailed'))
    }
  }, [displayedRevisionId, currentBookmark, currentChapter, currentChapterHref, currentContentCfi, createAnnotation, deleteAnnotation, _])

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement
      const isBookSearchInput = target.matches('[data-reader-book-search]')
      const shortcuts = readReaderShortcuts(local ? LOCAL_READER_SHORTCUT_SCOPE : useAuthStore.getState().user?.id ?? null)
      if (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.isContentEditable) {
        // A focused input's own Esc handler (or a window-level popup handler)
        // marks the consumed flag synchronously. Consume it in the next tick so
        // a stale mark cannot swallow the boss key on the following press.
        if (e.key === 'Escape') {
          setTimeout(() => {
            consumeEscFlag()
          }, 0)
        }
        if (!isBookSearchInput || e.isComposing || (e as KeyboardEvent & { keyCode?: number }).keyCode === 229 || !shortcutMatches(e, shortcuts.search)) return
      }
      if (e.defaultPrevented && e.key !== 'Escape') return
      if (e.isComposing || (e as KeyboardEvent & { keyCode?: number }).keyCode === 229) return
      const state = useReaderState.getState()
      const ui = useUiStore.getState()
      const inReaderInput = target.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(target.tagName)
      const modal = isReaderModalOpen()
      const shortcutModal = isReaderShortcutModalOpen()
      const run = (id: keyof typeof shortcuts, action: () => void) => {
        if (inReaderInput && !(id === 'search' && isBookSearchInput)) return false
        if (!shortcutMatches(e, shortcuts[id])) return false
        e.preventDefault()
        e.stopPropagation()
        action()
        return true
      }
      if ((!modal || shortcutModal) && run('shortcutsMenu', () => {
        if (shortcutModal) {
          setShortcutDialogOpen(false)
          window.dispatchEvent(new Event('bd-reader-shortcuts-close'))
        } else {
          setShortcutDialogOpen(true)
        }
      })) return
      if (!modal) {
        if (run('sidebar', () => {
          if (state.sidebarOpen) state.setSidebarOpen(false)
          else {
            const remembered = ui.navTabRemembered
            state.setActiveNavTab(isGuest && remembered !== 'toc' ? 'toc' : remembered)
            state.setSidebarOpen(true)
          }
        })) return
        if (run('toc', () => { const closing = state.sidebarOpen && state.activeNavTab === 'toc'; if (!closing) { state.setActiveNavTab('toc'); ui.setNavTabRemembered('toc') }; state.setSidebarOpen(!closing) })) return
        if (run('notes', () => { const closing = state.sidebarOpen && state.activeNavTab === 'notes'; if (!closing) { state.setActiveNavTab('notes'); ui.setNavTabRemembered('notes') }; state.setSidebarOpen(!closing) })) return
        if (run('settings', onToggleSettings)) return
        if (run('fontIncrease', () => {
          const next = Math.min(64, effectiveSettings.fontSize + 1)
          if (next !== effectiveSettings.fontSize) updateField('fontSize', next)
        })) return
        if (run('fontDecrease', () => {
          const next = Math.max(12, effectiveSettings.fontSize - 1)
          if (next !== effectiveSettings.fontSize) updateField('fontSize', next)
        })) return
        if (run('search', () => {
          state.setActiveNavTab('toc')
          ui.setNavTabRemembered('toc')
          state.setSidebarOpen(true)
          window.setTimeout(() => window.dispatchEvent(new CustomEvent('bd-reader-search')), 0)
        })) return
        if (run('historyBack', onHistoryBack)) return
        if (run('historyForward', onHistoryForward)) return
        if (run('tts', () => playbackCoordinator.command('tts'))) return
        if (run('autoReading', () => playbackCoordinator.command('auto'))) return
        const isReadingBody = isReaderContentTarget(e.target, containerEl)
        if (isReadingBody && run('chapterStart', () => {
          if (currentChapterIndex != null) void rendererRef.current?.display(`chapter:${currentChapterIndex}:0`)
        })) return
        if (isReadingBody && run('chapterEnd', () => {
          if (currentChapterIndex != null) void rendererRef.current?.display(`chapter:${currentChapterIndex}:1`)
        })) return
      }
      if (e.key === 'Escape') {
        // Boss key: popups mark the consumed flag synchronously in their own
        // Esc branches; listeners run in registration order (ours first), so
        // defer the decision and exit the reader only when nothing else
        // handled the press. Progress is flushed on unmount.
        setTimeout(() => {
          if (e.defaultPrevented || consumeEscFlag()) return
          if (useReaderState.getState().selection && !useReaderState.getState().noteEditorRange) {
            clearReaderSelection(rendererRef.current)
            return
          }
          navigate({ to: '/' })
        }, 0)
        return
      }
      if (e.key === ' ') {
        // Space is a playback and chrome key, never a page turn. Paging is the
        // arrows' job: a space press is unpredictable enough that a reader
        // cannot tell in advance whether it will move the text, and in scrolled
        // mode the browser's native space-scroll would move it anyway.
        // Ctrl/Alt/Meta are left alone so the IME toggle (Ctrl+Space),
        // the window menu (Alt+Space) and the macOS input switcher
        // (Cmd+Space) still reach the system.
        if (e.ctrlKey || e.altKey || e.metaKey) return
        if (target.tagName === 'BUTTON' || target.getAttribute('role') === 'button') return
        e.preventDefault()
        if (playbackCoordinator.canToggle()) playbackCoordinator.toggle()
        else toggleChrome()
        return
      }
      if (e.altKey && (e.key === 'ArrowLeft' || e.key === 'ArrowRight')) return
      if (e.key === 'ArrowLeft' || (readingMode === 'page' && e.key === 'ArrowUp')) {
        e.preventDefault()
        if (readingMode === 'page' && rendererRef.current?.scrollByPages) {
          void rendererRef.current.scrollByPages(-1)
        } else {
          void rendererRef.current?.prev()
        }
      } else if (e.key === 'ArrowRight' || (readingMode === 'page' && e.key === 'ArrowDown')) {
        e.preventDefault()
        if (readingMode === 'page' && rendererRef.current?.scrollByPages) {
          void rendererRef.current.scrollByPages(1)
        } else {
          void rendererRef.current?.next()
        }
      } else if (e.key === 'ArrowDown' || e.key === 'PageDown' || e.key === 'ArrowUp' || e.key === 'PageUp') {
        // scroll mode: one screen per key (0.92 viewport overlap, same as the
        // bottom-bar buttons); page mode: PageUp/Down turn pages like the
        // in-iframe handler. Handled here so keys keep working after a keyboard
        // chapter switch drops focus to body.
        e.preventDefault()
        const dir = (e.key === 'ArrowDown' || e.key === 'PageDown') ? 1 : -1
        void rendererRef.current?.scrollByPages(dir)
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [playbackCoordinator, readingMode, navigate, toggleChrome, isGuest, local, onToggleSettings, onHistoryBack, onHistoryForward, currentChapterIndex, containerEl, effectiveSettings.fontSize, updateField])

  // Belt-and-braces: a stale "consumed" mark from a previous session (Esc
  // closed a popup, then the reader was left without another Esc) must not
  // swallow the first boss-key press of this session.
  useEffect(() => {
    consumeEscFlag()
  }, [])

  if (bookQuery.isError || localAccessDenied) {
    return (
      <div className="fixed inset-0 z-30 flex items-center justify-center p-4" style={{ backgroundColor: 'var(--bd-read-bg)', color: 'var(--bd-read-text)' }}>
        <div ref={containerCallbackRef} />
        <div className="flex w-full max-w-xs flex-col items-center gap-3.5 rounded-2xl border border-[var(--bd-read-accent)] bg-[var(--bd-read-bg)]/95 p-6 text-center shadow-xl backdrop-blur-md">
          <div className="flex h-11 w-11 items-center justify-center rounded-2xl bg-red-500/10 text-red-500 dark:bg-red-500/20" aria-hidden="true">
            <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round">
              <circle cx="12" cy="12" r="10" />
              <line x1="12" y1="8" x2="12" y2="12" />
              <line x1="12" y1="16" x2="12.01" y2="16" />
            </svg>
          </div>
          <span className="text-sm font-medium text-red-500">{getUserErrorMessage(localAccessDenied ? localOpeningError : bookQuery.error, _, 'errors.loadFailed')}</span>
          <div className="flex w-full items-center gap-2 pt-1">
            {!bookNotFound && !localAccessDenied && (
              <Button
                type="button"
                variant="secondary"
                size="lg"
                className="flex-1"
                disabled={bookQuery.isFetching}
                onClick={() => void bookQuery.refetch()}
              >
                {bookQuery.isFetching ? _('errors.retrying') : _('errors.retry')}
              </Button>
            )}
            <Link to="/" className="flex-1">
              <Button type="button" variant="primary" size="lg" className="w-full">
                {_('errors.backToLibrary')}
              </Button>
            </Link>
          </div>
        </div>
      </div>
    )
  }

  if (bookMissing) {
    return (
      <div className="fixed inset-0 z-30 flex items-center justify-center p-4" style={{ backgroundColor: 'var(--bd-read-bg)', color: 'var(--bd-read-text)' }}>
        <div ref={containerCallbackRef} />
        <div className="flex w-full max-w-xs flex-col items-center gap-3.5 rounded-2xl border border-[var(--bd-read-accent)] bg-[var(--bd-read-bg)]/95 p-6 text-center shadow-xl backdrop-blur-md">
          <div className="flex h-11 w-11 items-center justify-center rounded-2xl bg-stone-500/10 text-[var(--bd-read-sub)]" aria-hidden="true">
            <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round">
              <circle cx="12" cy="12" r="10" />
              <line x1="8" y1="12" x2="16" y2="12" />
            </svg>
          </div>
          <span className="text-sm text-[var(--bd-read-sub)]">{_('reader.notFound')}</span>
          <Link to="/" className="w-full pt-1">
            <Button type="button" variant="primary" size="lg" className="w-full">
              {_('errors.backToLibrary')}
            </Button>
          </Link>
        </div>
      </div>
    )
  }

  const book = bookQuery.data?.data ?? null

  return (
    <ErrorBoundary>
      <ViewSettingsContext.Provider value={viewSettingsContextValue}>
      <DialogLayoutContext.Provider value={dialogInset}>
      <RendererContext.Provider value={rendererContextValue}>
      <AutoReadingSessionProvider renderer={renderer} coordinator={playbackCoordinator} onStart={onAutoReadingStart}>
      <TtsSessionProvider renderer={renderer} coordinator={playbackCoordinator} guestReadOnly={isGuest} onStart={onTtsStart}>
      <div
        data-bd-ui="outside"
        data-bd-user-ui-root
        data-bd-has-wallpaper={hasWallpaper ? 'true' : undefined}
        className={`fixed inset-0 z-30 bg-[var(--bd-read-bg)] text-[var(--bd-read-text)] ${readingTone}`}
      >
        {wallpaperUrl && (
          <div
            data-bd-wallpaper
            aria-hidden="true"
            className="pointer-events-none fixed inset-0 z-0 overflow-hidden"
          >
            <div
              className="absolute inset-0 bg-center bg-cover bg-no-repeat transition-[opacity,filter] duration-300"
              style={{
                backgroundImage: `url("${wallpaperUrl}")`,
                opacity: wallpaperOpacity ?? 1,
                filter: wallpaperBlur ? `blur(${wallpaperBlur}px)` : undefined,
              }}
            />
          </div>
        )}
        {renderer && !renderer.isFixedLayout && userUiCss && <style data-bd-user-ui-css>{userUiCss}</style>}
        {local && localSaveError && <div role="alert" className="absolute left-1/2 top-4 z-[80] w-max max-w-[90vw] -translate-x-1/2 space-y-2 rounded-xl border border-amber-400 bg-stone-50 p-4 text-sm text-stone-900 shadow-lg">
          <p>{_('localLibrary.progressFailed')}</p>
          <div className="flex gap-3"><Button onClick={async () => { try { await local.getProgress(); flushPendingProgress() } catch (error) { setLocalSaveError(error instanceof Error ? error.message : 'Local storage is unavailable') } }}>{_('localLibrary.retryPosition')}</Button><Button onClick={() => window.location.reload()}>{_('localLibrary.restorePosition')}</Button></div>
        </div>}
        {local && (localTimerError === cacheId || manualTimerError) && <div role="alert" className="absolute bottom-16 left-1/2 z-[80] w-max max-w-[90vw] -translate-x-1/2 space-y-2 rounded-xl border border-amber-400 bg-stone-50 p-4 text-sm text-stone-900 shadow-lg">
          <p>{_('localLibrary.timerSaveFailed')}</p>
          <Button onClick={async () => { try { retryManualTimer(); flushReadingTimer(); await localTimerDestination?.retry(); if (localTimerScopeRef.current === cacheId) setLocalTimerError(null) } catch { if (localTimerScopeRef.current === cacheId) setLocalTimerError(cacheId) } }}>{_('errors.retry')}</Button>
        </div>}
        <div className="relative z-10 flex h-full w-full">
            <ReaderSidebar
              bookId={id}
              tocPositionReady={readerReady}
              onStatsTabOpen={handleStatsTabOpen}
              chromePinned={chromePinned}
              footerVisible={footerVisible}
              mobileDockVisible={mobileDockVisible}
              onFooterSummon={onFooterEnter}
              guestReadOnly={isGuest}
              hasWallpaper={hasWallpaper}
            />
          <div
            data-reader-canvas
            className="relative flex flex-1 flex-col transition-[margin] duration-150 will-change-[margin]"
            style={{
              marginRight: isIdeaSidebarOpen ? `${ideaSidebarWidth}px` : undefined,
            }}
          >
            {/* Top controls float over the reader; desktop summoning follows pointer position. */}
            <div className="absolute inset-x-0 top-0 z-50 pointer-events-none">
              <div
                className={cn('absolute inset-x-0 top-0', headerVisible ? 'pointer-events-auto' : 'pointer-events-none')}
                onPointerEnter={isTouch ? undefined : onHeaderEnter}
                onPointerLeave={isTouch ? undefined : onHeaderLeave}
              >
                <ReaderHeader
                  title={pendingNavChapter || currentChapter || book?.title || undefined}
                  loading={!pendingNavChapter && !currentChapter && !book?.title}
                  visible={headerVisible}
                  pinned={chromePinned}
                  settingsOpen={settingsOpen}
                  ttsOpen={ttsOpen}
                  autoReadingOpen={autoReadingOpen}
                  readingMode={readingMode}
                  bookId={id}
                  cleanReadingSupported={cleanReadingSupported}
                  overrideSupported={cleanReadingSupported}
                  estimatedMinutes={estimatedMinutes}
                  chapterTimeInMarginals={chapterTimeInMarginals}
                  onAddBookmark={isGuest ? undefined : onAddBookmark}
                  onToggleSettings={onToggleSettings}
                  onCloseSettings={() => setSettingsOpen(false)}
                  onCloseTts={() => setTtsOpen(false)}
                  onCloseAutoReading={() => setAutoReadingOpen(false)}
                  onToggleTts={isGuest ? undefined : onToggleTts}
                  onToggleAutoReading={onToggleAutoReading}
                  onTtsStart={onTtsStart}
                  onAutoReadingStart={onAutoReadingStart}
                  onToggleFullscreen={onToggleFullscreen}
                  bookmarkActive={!isGuest && !!currentBookmark}
                />
              </div>
            </div>
            <Ribbon visible={!!currentBookmark} />
            <div
              ref={containerCallbackRef}
              data-reader-viewport
              onPointerDown={() => {
                setCornerDwell(false)
              }}
              className={cn(
                'flex-1',
                readingMode === 'page' ? 'overflow-hidden' : 'overflow-y-auto',
                isTouch && readingMode === 'scroll' && mobileDockVisible && footerVisible && 'pb-[calc(6.5rem+2*env(safe-area-inset-bottom))]',
                isTouch && readingMode === 'scroll' && mobileDockVisible && !footerVisible && 'pb-[calc(3.5rem+env(safe-area-inset-bottom))]',
                isTouch && readingMode === 'scroll' && !mobileDockVisible && footerVisible && 'pb-[calc(3rem+env(safe-area-inset-bottom))]',
              )}
            />
            <AutoReadingProgressBar readingMode={readingMode} />
            {book && endOfBookMount && createPortal(
              <EndOfBookView
                bookId={id}
                bookTitle={book.title}
                readStatus={book.readStatus}
                guestReadOnly={isGuest}
                onMarkFinished={handleMarkFinished}
                isMarkingFinished={updateBookMutation.isPending}
                onOpenNotes={isGuest ? undefined : () => {
                  const state = useReaderState.getState()
                  state.setActiveNavTab('notes')
                  useUiStore.getState().setNavTabRemembered('notes')
                  state.setSidebarOpen(true)
                }}
                onOpenStats={isGuest ? undefined : () => {
                  const state = useReaderState.getState()
                  state.setActiveNavTab('stats')
                  useUiStore.getState().setNavTabRemembered('stats')
                  state.setSidebarOpen(true)
                }}
              />,
              endOfBookMount
            )}
            {navPending && (
              <div role="status" aria-label={_('reader.loadingChapter')} className="pointer-events-none absolute inset-0 z-30 flex items-center justify-center">
                <ReaderLoadingBadge />
              </div>
            )}
            {readerReady && navError && (
              <div className="pointer-events-none absolute inset-x-0 top-1/2 z-30 flex -translate-y-1/2 justify-center px-4">
                <div className="pointer-events-auto flex max-w-sm flex-col items-center gap-2.5 rounded-2xl border border-[var(--bd-read-accent)] bg-[var(--bd-read-page-bg)]/95 px-5 py-4 text-center text-sm shadow-xl backdrop-blur-md">
                  <span className="font-medium text-red-500">
                    {navError.chapter ? `${navError.chapter}：` : ''}{_('reader.navigationLoadFailed')}
                  </span>
                  <span className="text-xs text-[var(--bd-read-sub)]">{_('reader.navigationLoadHint')}</span>
                  {navError.target && (
                    <Button
                      type="button"
                      variant="primary"
                      size="sm"
                      className="mt-1"
                      onClick={() => {
                        const target = navError.target
                        setNavError(null)
                        void renderer?.display(target)
                      }}
                    >
                      {_('reader.retry')}
                    </Button>
                  )}
                </div>
              </div>
            )}
            {/* Cover the default iframe canvas until the styled, restored page is ready. */}
            <div
              aria-hidden="true"
              data-testid="reader-loading-backdrop"
              className={cn(
                'pointer-events-none absolute inset-0 z-30 bg-[var(--bd-read-bg)]',
                readerReady ? 'opacity-0 transition-opacity duration-200 ease-out motion-reduce:transition-none' : 'opacity-100',
              )}
            />
            {!readerReady && (
              <div data-testid="reader-loading-surface" className="pointer-events-none absolute inset-0 z-30 flex flex-col items-center justify-center gap-3 text-sm text-[var(--bd-read-sub)]">
                {settingsFailed || preparationFailed ? (
                  <div className="pointer-events-auto flex flex-col items-center gap-3">
                    <span>{_('errors.loadFailed')}</span>
                    <Button onClick={() => {
                      void queryClient.refetchQueries({ queryKey: ['settings'] })
                      void retryPreparation?.()
                    }}>{_('reader.retry')}</Button>
                  </div>
                ) : progressQuery.isError && initialCfiRef.current === undefined && !progressStartOver ? (
                  <div className="flex max-w-sm flex-col items-center gap-3.5 rounded-2xl border border-[var(--bd-read-accent)] bg-[var(--bd-read-bg)]/95 p-6 text-center shadow-xl backdrop-blur-md">
                    <div className="flex h-11 w-11 items-center justify-center rounded-2xl bg-red-500/10 text-red-500 dark:bg-red-500/20" aria-hidden="true">
                      <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round">
                        <circle cx="12" cy="12" r="10" />
                        <line x1="12" y1="8" x2="12" y2="12" />
                        <line x1="12" y1="16" x2="12.01" y2="16" />
                      </svg>
                    </div>
                    <span className="font-medium text-red-500">{_('reader.progressLoadFailed')}</span>
                    <p className="max-w-xs text-center text-xs text-[var(--bd-read-sub)]">{_('reader.progressLoadHint')}</p>
                    <div className="pointer-events-auto mt-2 flex flex-wrap items-center justify-center gap-2">
                      <Link to="/">
                        <Button type="button" variant="secondary" size="sm">
                          {_('reader.back')}
                        </Button>
                      </Link>
                      {/* Explicit user choice: starting over may overwrite the saved position */}
                      <Button
                        type="button"
                        variant="secondary"
                        size="sm"
                        onClick={() => {
                          initialCfiRef.current = ''
                          initialFractionRef.current = undefined
                          restoreGateRef.current?.open()
                          setProgressStartOver(true)
                        }}
                      >
                        {_('reader.progressStartOver')}
                      </Button>
                      <Button
                        type="button"
                        variant="primary"
                        size="sm"
                        onClick={() => void progressQuery.refetch()}
                      >
                        {_('reader.progressRetry')}
                      </Button>
                    </div>
                  </div>
                ) : loadError ? (
                  <div className="flex max-w-sm flex-col items-center gap-3.5 rounded-2xl border border-[var(--bd-read-accent)] bg-[var(--bd-read-bg)]/95 p-6 text-center shadow-xl backdrop-blur-md">
                    <div className="flex h-11 w-11 items-center justify-center rounded-2xl bg-red-500/10 text-red-500 dark:bg-red-500/20" aria-hidden="true">
                      <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round">
                        <circle cx="12" cy="12" r="10" />
                        <line x1="12" y1="8" x2="12" y2="12" />
                        <line x1="12" y1="16" x2="12.01" y2="16" />
                      </svg>
                    </div>
                    <span className="font-medium text-red-500">{_('reader.bookLoadParseFailed')}</span>
                    <p className="max-w-xs text-center text-xs text-[var(--bd-read-sub)]">
                      {_('reader.bookLoadFileHint')}
                    </p>
                    <div className="pointer-events-auto mt-2 flex items-center justify-center gap-2">
                      <Link to="/">
                        <Button type="button" variant="secondary" size="sm">
                          {_('reader.back')}
                        </Button>
                      </Link>
                      <Button
                        type="button"
                        variant="primary"
                        size="sm"
                        onClick={() => window.location.reload()}
                      >
                        {_('reader.refresh')}
                      </Button>
                    </div>
                  </div>
                ) : (
                  <ReaderOpeningStatus
                    visible={showOpeningIndicator || lastRenderedContentUrlRef.current !== null}
                    label={_('reader.openingBook')}
                  >
                    {slowLoad && (
                      <span className="text-xs text-[var(--bd-read-sub)] opacity-70 transition-opacity">
                        {_('reader.bookLoadSlow')}
                      </span>
                    )}
                  </ReaderOpeningStatus>
                )}
              </div>
            )}
            {/* Bottom controls float over the reader; desktop summoning follows pointer position.
                Capsules sit above the strip but inside the footer's keep-alive band, so the
                pointer can climb to them without the chrome collapsing. When visible, the strip
                takes pointer events so clicks on its background/labels do not pass through to
                the reading area underneath. The hover sensor above owns show/hide based on
                viewport geometry.
                Touch: summon/dwell stay inert (no sticky hover, no tap
                interception); the footer follows chromePinned alone. The
                mobile tool dock occupies the row below this progress strip. */}
            <div className="absolute inset-x-0 bottom-0 z-40 pointer-events-none">
              <div
                className={cn('absolute inset-x-0 bottom-0', footerVisible && !isSelectingText ? 'pointer-events-auto' : 'pointer-events-none')}
              >
                <ProgressStrip
                  percent={percent}
                  pageInfo={pageInfo ?? undefined}
                  visible={footerVisible}
                  pinned={chromePinned}
                  mobileDockVisible={mobileDockVisible}
                  chapters={chaptersQuery.data?.data}
                  sectionFractions={sectionFractions}
                  sectionTocLabels={sectionTocLabels}
                  onPrevChapter={onPrevChapter}
                  onNextChapter={onNextChapter}
                  onPageUp={onPageUp}
                  onPageDown={onPageDown}
                  onSeek={onSeek}


                />
              </div>
              {(historyCaps.canBack || historyCaps.canForward) && (
                <div
                  className={cn(
                    'pointer-events-none absolute left-0 z-[60] h-24 w-28 transition-[bottom,translate] duration-300',
                    mobileDockVisible
                      ? 'bottom-[calc(3.5rem+env(safe-area-inset-bottom))]'
                      : 'bottom-0',
                    footerVisible
                      ? '-translate-y-12'
                      : 'translate-y-full pointer-events-none',
                  )}
                >
                  <HistoryCapsule
                    canBack={historyCaps.canBack}
                    canForward={historyCaps.canForward}
                    onBack={onHistoryBack}
                    onForward={onHistoryForward}
                    onPointerEnter={isTouch ? undefined : () => setCornerDwell(true)}
                    onPointerLeave={isTouch ? undefined : () => setCornerDwell(false)}
                  />
                </div>
              )}
              <ReaderFooterControls
                bookId={id}
                coordinator={playbackCoordinator}
                footerVisible={footerVisible}
                isTouch={isTouch}
                mobileDockVisible={mobileDockVisible}
                onPointerEnter={() => setCornerDwell(true)}
                onPointerLeave={() => setCornerDwell(false)}
                readingTimerMode={isGuest && !local ? 'off' : readingTimerMode}
              />
            </div>
          </div>
        </div>
        <ContentUpdateNotice bookId={id} book={bookQuery.isFetchedAfterMount && bookQuery.data?.data ? { ...bookQuery.data.data, revisionId: displayedRevisionId ?? bookQuery.data.data.revisionId } : undefined} progress={progressQuery.isFetchedAfterMount ? progressQuery.data?.data : undefined} progressReady={progressQuery.isFetchedAfterMount || progressQuery.isError} ready={readerReady} guest={isGuest} />
        {!isGuest && !revisionQuarantined && displayedRevisionId && <SelectionToolbar bookId={id} revisionId={displayedRevisionId} fontStack={fontStack} fontCss={fontCss} />}
        {footnoteEntry && (
          <FootnotePopup
            entry={footnoteEntry}
            onBack={() => rendererRef.current?.backFootnote()}
            onClose={() => rendererRef.current?.closeFootnote()}
            onNavigate={(href) => {
              rendererRef.current?.closeFootnote()
              void rendererRef.current?.display(href, { bookLink: true })
            }}
          />
        )}
        <ShareCardDialog bookId={id} />
        {!isGuest && !revisionQuarantined && translationTarget && <TranslationPopup key={`${cacheId}:${translationTarget.cfiRange}`} bookId={local ? undefined : id} target={translationTarget} />}
        {!isGuest && !revisionQuarantined && dictionaryTarget && <DictionaryPopup key={`${cacheId}:${dictionaryTarget.cfiRange}`} target={dictionaryTarget} />}
        {replaceTarget && (
          <Modal
            title={_('annotation.replaceSelection')}
            onClose={() => setReplaceTarget(null)}
            variant="reader"
            containerProps={{ 'data-reader-modal': '' }}
          >
            <ReplacementForm
              bookId={id}
              selection={replaceTarget}
              onDone={() => setReplaceTarget(null)}
            />
          </Modal>
        )}
        {imageViewer && (
          <ImageViewer
            image={imageViewer}
            bookTitle={bookQuery.data?.data?.title}
            onClose={() => setImageViewer(null)}
          />
        )}
        {imageContextMenu && (
          <ImageContextMenu
            image={imageContextMenu}
            bookTitle={bookQuery.data?.data?.title}
            onClose={() => setImageContextMenu(null)}
            onView={(info) => {
              setImageContextMenu(null)
              setImageViewer(info)
            }}
          />
        )}
        {shortcutDialogOpen && <ReaderKeyboardShortcuts onClose={() => setShortcutDialogOpen(false)} />}
      </div>
      </TtsSessionProvider>
      </AutoReadingSessionProvider>
      </RendererContext.Provider>
      </DialogLayoutContext.Provider>
    </ViewSettingsContext.Provider>
    </ErrorBoundary>
  )
}
