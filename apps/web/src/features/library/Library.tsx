import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { Link, useElementScrollRestoration, useLocation, useNavigate, useRouter, useSearch } from '@tanstack/react-router'

import {
  DndContext,
  DragOverlay,
  PointerSensor,
  pointerWithin,
  useDraggable,
  useSensor,
  useSensors,
  type DragEndEvent,
  type DragStartEvent,
} from '@dnd-kit/core'
import { restrictToWindowEdges, snapCenterToCursor } from '@dnd-kit/modifiers'
import { arrayMove } from '@dnd-kit/sortable'

import type { ClientLibraryBookView, CatalogBook, Library, LibraryListItem, RecentlyReadStyle } from '@bookdock/shared'

import { useCatalogRevealHidden } from '@/features/reading-data/useCatalogRevealHidden'
import { usePageTitle } from '@/hooks/usePageTitle'
import { useTranslation } from '@/hooks/useTranslation'
import { cn, formatAuthorList, formatBytes } from '@/lib/utils'
import { selectCoverDisplayMode, useUiStore } from '@/stores/ui.store'
import { useAuthStore } from '@/stores/auth.store'

import { ErrorCode, normalizeLibrarySearch, readLibrarySearchExpression } from '@bookdock/shared'

import { LocalLibraryError } from '@/features/local-library/repository'
import { CacheProgressRing } from '@/features/remote-cache/components/CacheActionControls'

import ClearBookDataOption from './components/ClearBookDataOption'
import { adoptArchiveExitRestore, clearActivityForLibraryNavigation, clearActivityForLibrarySwitch, editSearchControls, expressionDisplay, keepsSearchSession, searchExitTarget, searchProjection, searchSessionNavigation, submittedSearchPatch } from './library-search-state'
import { uploadLocalBookToServer } from './upload-to-server'

import { ApiError } from '@/api/client'
import { notify } from '@/lib/notifications'
import { getUserErrorNotification, isAccessRevocationError } from '@/lib/error-message'
import QueryErrorState from '@/components/ui/QueryErrorState'
import Modal from '@/components/ui/Modal'
import { readLibraryNames, readTaxonomyNames } from '@/lib/library-name-cache'

import type { LibrarySearch } from '@/routes/index'
import { isDeviceBook } from '@/features/reading-data/book-source'
import { catalogBookTarget } from '@/features/reading-data/catalog-navigation'
import { cancelHoverReaderWarmup, warmReaderEntry, useWarmReaderEntry } from '@/features/reading-data/reader-entry-prefetch'
import { catalogSelectionId, catalogSelectionKey } from '@/features/reading-data/catalog-selection'
import { useVaultCapable } from '@/features/reading-data/vault-availability'
import { localLibraryRepository } from '@/features/local-library/repository'

import ConfirmDialog from '@/components/ui/ConfirmDialog'
import { useInstanceInfo } from '@/features/auth/hooks'
import BookCard from './components/BookCard'
import BookCardShell from './components/BookCardShell'
import BookCover, { BOOK_COVER_RADIUS } from './components/BookCover'
import BookGrid from './components/BookGrid'
import CatalogCard from './components/CatalogCard'
import CatalogListRow from './components/CatalogListRow'
import CatalogUploadSheet from './components/CatalogUploadSheet'
import LibraryManageDialog from './components/LibraryManageDialog'
import BookDetailDialog from './components/BookDetailDialog'
import DeviceBookIndicator from './components/DeviceBookIndicator'
import PublishBookDialog from './components/PublishBookDialog'
import EmptyFilter from './components/EmptyFilter'
import EmptyLibrary from './components/EmptyLibrary'
import JoinLibraryDialog from './components/JoinLibraryDialog'
import LibraryDiscoveryDialog from './components/LibraryDiscoveryDialog'
import LibraryHeader from './components/LibraryHeader'
import NotificationDrawer from '@/features/notifications/components/NotificationDrawer'
import LibraryPagination from './components/LibraryPagination'
import LibrarySidebar from './components/LibrarySidebar'
import LibraryContextBar from './components/LibraryContextBar'
import TaxonomyDirectory from './components/TaxonomyDirectory'
import ListItemWrapper from './components/ListItemWrapper'
import { SelectionCheck } from './components/RowChrome'
import ReadingGoalsCard from './components/ReadingGoalsCard'
import RecentlyRead from './components/RecentlyRead'
import ActivityFeed from '@/features/activity/ActivityFeed'
import SelectionBar from './components/SelectionBar'
import TrashInfo from './components/TrashInfo'
import UploadSheet from './components/UploadSheet'
import { applyLibraryOrder, applyShelfOrder, applyTagOrder, isBookDrag, resolveDropShelfId, type BookDragPayload } from './dnd'
import { catalogWorkRow, privateBookRow, rowCover, type BookRow } from './book-row'
import { libraryUrlCorrection, pageRangeCorrection, resolveLibrarySort, vanishedFilterCorrection } from './library-filters'
import { sortSidebarItems } from './sort-modes'
import { categoryPath, sortCategories } from './taxonomy'
import { useLibrarySearchAuthors, booksQueryParts, loadSearchPage, loadUnifiedSearchPage, catalogQueryParts, useUnifiedBooks, prefetchBooks, prefetchLibraryCatalog, useDeleteBook, useForkBook, useRestoreBook, usePermanentDeleteBook, useEmptyTrash, useRestoreLibraryBook, usePermanentDeleteLibraryBook, useEmptyLibraryTrash, useShelves, useTags, useMoveBooksToShelf, useMoveBooksToCategory, useReorderShelves, useReorderLibraryCategories, useReorderLibraryTags, useTrashEnabled, useTrashCapBytes, useLibraryPrefsState, useHiddenLibraries, useUpdateLibraryPrefs, useLibraries, useLibraryCatalog, useCatalogBookDetail, useLibraryCategories, useLibraryTags, useLibraryRelation, useDeviceTaxonomy } from './hooks'


function estimateDynColumns(): number {  if (typeof window === 'undefined') return 4
  const isDesktop = window.innerWidth >= 768
  const estimatedContentWidth = isDesktop
    ? Math.max(320, window.innerWidth - 260 - 48)
    : Math.max(320, window.innerWidth - 32)
  const gap = 20
  const itemWidth = 176
  return Math.min(6, Math.max(2, Math.floor((estimatedContentWidth + gap) / (itemWidth + gap))))
}

let lastKnownDynColumns = typeof window !== 'undefined' ? estimateDynColumns() : 4

export default function Library() {
  const _ = useTranslation()
  const search = useSearch({ strict: false }) as LibrarySearch
  const homePath = '/' as const
  const navigate = useNavigate()
  const location = useLocation()
  const router = useRouter()
  const windowScroll = useElementScrollRestoration({ getElement: () => window })
  const initialScroll = useRef({ key: location.state.__TSR_key, top: windowScroll?.scrollY, restored: false })
  if (initialScroll.current.key !== location.state.__TSR_key) {
    initialScroll.current = { key: location.state.__TSR_key, top: windowScroll?.scrollY, restored: false }
  }
  const queryClient = useQueryClient()

  const viewPref = useUiStore((s) => s.view)
  const storedSearchScope = useUiStore((s) => s.librarySearchScope)
  const setStoredSearchScope = useUiStore((s) => s.setLibrarySearchScope)
  const searchScope = search.searchScope ?? storedSearchScope
  const defaultAddDestination = useUiStore((s) => s.defaultAddDestination)
  const libraryPageSize = useUiStore((s) => s.libraryPageSize)
  const pageSize = libraryPageSize || 24
  const user = useAuthStore((s) => s.user)
  const userId = user?.id
  const isGuest = !user
  const vaultCapable = useVaultCapable()
  // Writes follow the row, not the session: a device row is owned by whoever
  // holds the browser (guest included), while an anonymous visitor's non-local
  // row is a shared read and stays inert. This is why `isGuest` alone can no
  // longer decide the card's readOnly/delete wiring.
  const isRowReadOnly = (book: ClientLibraryBookView) => isGuest && !isDeviceBook(book.ref)
  // Private-surface upload gate: the instance switch closes it for ordinary
  // members (fail-open while the instance query loads; the server enforces).
  const { data: instanceData } = useInstanceInfo()
  const userUploadAllowed = instanceData?.data.allowUserUpload !== false
    || (user?.role === 'owner')
  const sortByPref = useUiStore((s) => s.sortBy)
  const sortOrderPref = useUiStore((s) => s.sortOrder)
  const { revealHidden } = useCatalogRevealHidden()
  const {
    prefs: libraryPrefs,
    isReady: prefsReady,
    isError: prefsError,
    isFetching: prefsFetching,
    refetch: refetchPrefs,
  } = useLibraryPrefsState()
  const { isHidden: isLibraryHidden } = useHiddenLibraries()
  // Resolution chain: explicit URL > per-user server default (N-06) > device
  // localStorage > built-in defaults. The localStorage tier is consulted for
  // guests only: it is the sole layer a guest can write, but a signed-in user
  // reading it would inherit whatever the previous session on a shared browser
  // left behind, so a guest's sort choice would become the owner's default. A
  // linked/shared URL still controls its own view.
  const personalSort = useMemo(
    () => isGuest ? { field: sortByPref, dir: sortOrderPref } : prefsReady ? libraryPrefs?.bookSort : undefined,
    [isGuest, sortByPref, sortOrderPref, prefsReady, libraryPrefs?.bookSort],
  )
  const catalogSort = prefsReady ? libraryPrefs?.catalogBookSort : undefined
  const view = search.view ?? (prefsReady ? libraryPrefs?.view : undefined) ?? (isGuest ? viewPref : 'grid')
  const query = search.q ?? ''
  const currentPage = search.page ?? 1
  // Trash lives in the private library and, owner-only, inside a shared
  // library. A shared ?trash=1 URL for a non-owner falls back to the normal
  // catalog via the `trash` guard below.
  const requestedLibraryId = !isGuest ? (search.libraryId ?? null) : null
  const librariesQuery = useLibraries({ enabled: !isGuest })
  const librariesData = librariesQuery.data
  const libraries = useMemo(() => librariesData?.data ?? [], [librariesData])
  const cachedLibraryNames = useMemo(() => userId && !librariesData && !isAccessRevocationError(librariesQuery.error) ? readLibraryNames(userId) : [], [userId, librariesData, librariesQuery.error])
  const privateLibraryName = isGuest
    ? _('library.allBooks')
    : (libraries.find((library) => library.type === 'private')?.name || cachedLibraryNames.find((library) => library.type === 'private')?.name || (librariesQuery.isError && !librariesData ? '—' : _('library.myLibrary')))
  const privateLibraryId = user?.privateLibraryId ?? libraries.find((library) => library.type === 'private')?.id ?? null
  const privateLibraryNameLoading = !isGuest && !librariesData && !librariesQuery.isError && !cachedLibraryNames.some((library) => library.type === 'private')
  const privateLibraryNameFailed = !isGuest && !requestedLibraryId && !librariesData && librariesQuery.isError && !cachedLibraryNames.some((library) => library.type === 'private')
  const privateLibrariesFailed = !isGuest && !requestedLibraryId && !librariesData && librariesQuery.isError
  const activeLibrary = requestedLibraryId
    ? (libraries.find((library) => library.id === requestedLibraryId && library.type === 'shared') ?? null)
    : null
  // Shared-library trash is owner-only: only the library owner keeps a
  // ?trash=1 state inside a shared library; admins/members/guests fall back
  // to the normal catalog. The row relation is authoritative here because the
  // per-library relation query resolves later.
  const activeLibraryIsOwner = activeLibrary?.relation === 'owner'
  // Trash belongs to the active authority: the device vault for anonymous
  // visitors on the unified shelf (availability already gated at the route).
  const trash = (search.trash ?? false) && (!activeLibrary || activeLibraryIsOwner)
  const isLibraryActivity = Boolean(activeLibrary && search.section === 'activity' && !trash)
  const activityType = search.activityType ?? 'all'
  const privateTrashEnabled = useTrashEnabled({ enabled: !requestedLibraryId, fallbackAnonymous: true })
  const privateTrashCapBytes = useTrashCapBytes({ enabled: !requestedLibraryId, fallbackAnonymous: true })
  // Per-library switch (owner sees the value, others get null); private rows
  // never carry it. Defaults mirror the private trash: on / unlimited.
  const libraryTrashEnabled = activeLibrary ? (activeLibrary.trashEnabled ?? true) : privateTrashEnabled
  const trashEnabled = libraryTrashEnabled
  const trashCapBytes = activeLibrary ? (activeLibrary.trashMaxBytes ? Number(activeLibrary.trashMaxBytes) : undefined) : privateTrashCapBytes
  // The trash defaults to newest-deleted first; the library sort preference
  // is a separate concern and must not be overwritten by trash-only sorting
  const { sortBy, sortOrder } = resolveLibrarySort(search, activeLibrary ? catalogSort : personalSort, !!activeLibrary, trash)
  const projection = searchProjection(search.expression)
  const legacyShelfOrCategoryId = search.shelf ?? projection.shelf ?? null
  const shelfId = activeLibrary ? null : legacyShelfOrCategoryId
  const categoryId = search.category ?? projection.category ?? (activeLibrary ? legacyShelfOrCategoryId : null)
  const categoryScope = activeLibrary ? search.categoryScope ?? 'subtree' : 'subtree'
  const tagId = search.tag ?? projection.tag ?? null
  const author = search.author ?? projection.author ?? null
  const series = search.series ?? null
  const format = search.format ?? projection.format ?? null
  const readStatus = search.status ?? projection.status ?? null

  // Shared-library context: the selection lives in the URL so refresh and
  // bookmarks reproduce it; the server stays authoritative on access. Guests
  // stay on the private view.
  const libraryContextUnresolved = !!requestedLibraryId && !activeLibrary
  const libraryContextPending = libraryContextUnresolved && !librariesData && !librariesQuery.isError
  const libraryContextError = libraryContextUnresolved && !librariesData && librariesQuery.isError
  const libraryStale = !!requestedLibraryId && librariesData !== undefined && !activeLibrary
  const [manageTarget, setManageTarget] = useState<LibraryListItem | null>(null)
  const [joinTarget, setJoinTarget] = useState<Library | null>(null)
  const [discoveryOpen, setDiscoveryOpen] = useState(false)
  const [notificationsOpen, setNotificationsOpen] = useState(false)
  const notificationButtonRef = useRef<HTMLButtonElement>(null)

  const prefetchLibrary = useCallback(
    (patch: Partial<LibrarySearch>, targetLibraryId?: string | null) => {
      if (search.expression) return
      const target = targetLibraryId !== undefined ? targetLibraryId : (activeLibrary?.id ?? null)
      const switching = target !== (activeLibrary?.id ?? null)
      const nextShelfId = 'shelf' in patch ? (patch.shelf ?? null) : switching ? null : shelfId
      const nextCategoryId = 'category' in patch ? (patch.category ?? null) : switching ? null : categoryId
      const nextTagId = 'tag' in patch ? (patch.tag ?? null) : tagId
      const nextTrash = 'trash' in patch ? (patch.trash ?? false) : false
      const nextStatus = 'status' in patch ? (patch.status ?? null) : readStatus
      const { sortBy: nextSortBy, sortOrder: nextSortOrder } = switching || nextTrash !== trash
        ? resolveLibrarySort({}, target ? catalogSort : personalSort, !!target, nextTrash)
        : { sortBy, sortOrder }
      // The hovered row names its own target: inferring from the current
      // context prefetches the wrong list when leaving it (shared -> private
      // would warm the shared catalog instead of the private books).
      // Prefetch the list the reader would actually land on, which is the
      // catalog while a shared library is in context.
      if (target) {
        void prefetchLibraryCatalog(queryClient, target, {
          page: 1,
          pageSize,
          q: switching ? '' : query,
          sortBy: nextSortBy,
          sortOrder: nextSortOrder,
          categoryId: nextCategoryId ?? undefined,
          categoryScope: switching ? 'subtree' : patch.categoryScope ?? categoryScope,
          tagId: nextTagId ?? undefined,
          format: switching ? undefined : format ?? undefined,
          author: switching ? undefined : author ?? undefined,
          series: switching ? undefined : series ?? undefined,
          trash: nextTrash || undefined,
        })
        return
      }
      void prefetchBooks(queryClient, {
        page: 1,
        pageSize,
        search: switching ? '' : query,
        searchScope: switching ? undefined : searchScope,
        sortBy: nextSortBy,
        sortOrder: nextSortOrder,
        shelfId: nextShelfId,
        categoryId: nextCategoryId,
        tagId: nextTagId,
        author: switching ? null : author,
        series: switching ? null : series,
        format: switching ? null : format,
        readStatus: switching ? null : nextStatus,
        source: switching ? null : (search.source ?? null),
        trash: nextTrash,
        showHidden: revealHidden,
      })
    },
    [search.expression, searchScope, search.source, queryClient, query, trash, personalSort, catalogSort, sortBy, sortOrder, shelfId, categoryId, tagId, format, readStatus, pageSize, activeLibrary, author, series, revealHidden, categoryScope],
  )

  const [uploadOpen, setUploadOpen] = useState(false)
  // The split button's one-off destination; the default lives in device prefs.
  const [addDestination, setAddDestination] = useState<'server' | 'local' | undefined>(undefined)
  const [mobileNavOpen, setMobileNavOpen] = useState(false)
  const [deleteTarget, setDeleteTarget] = useState<ClientLibraryBookView | null>(null)
  const [clearUserDataOnRemove, setClearUserDataOnRemove] = useState(false)
  const [permanentDeleteTarget, setPermanentDeleteTarget] = useState<ClientLibraryBookView | null>(null)
  useEffect(() => { setClearUserDataOnRemove(false) }, [deleteTarget, permanentDeleteTarget])
  const [emptyTrashOpen, setEmptyTrashOpen] = useState(false)
  const [libraryPermanentTarget, setLibraryPermanentTarget] = useState<CatalogBook | null>(null)
  const [detailTarget, setDetailTarget] = useState<ClientLibraryBookView | null>(null)
  const [publishTarget, setPublishTarget] = useState<ClientLibraryBookView | null>(null)
  const [uploadToServerTarget, setUploadToServerTarget] = useState<ClientLibraryBookView | null>(null)
  const [duplicateCleanupTarget, setDuplicateCleanupTarget] = useState<ClientLibraryBookView | null>(null)
  const [uploadingToServer, setUploadingToServer] = useState(false)
  const [uploadToServerProgress, setUploadToServerProgress] = useState(0)
  const [forkTarget, setForkTarget] = useState<ClientLibraryBookView | null>(null)
  const [workDetail, setWorkDetail] = useState<CatalogBook | null>(null)
  const [activityWorkTargetId, setActivityWorkTargetId] = useState<string | null>(null)
  const activityWorkQuery = useCatalogBookDetail(activeLibrary?.id ?? null, activityWorkTargetId)
  const previousActivityLibraryIdRef = useRef(activeLibrary?.id)
  useEffect(() => {
    if (previousActivityLibraryIdRef.current !== activeLibrary?.id) {
      previousActivityLibraryIdRef.current = activeLibrary?.id
      setActivityWorkTargetId(null)
      setWorkDetail(null)
      setSelection(new Set())
    }
  }, [activeLibrary?.id])
  useEffect(() => {
    if (isLibraryActivity) {
      setSelection(new Set())
      setWorkDetail(null)
      setActivityWorkTargetId(null)
    }
  }, [isLibraryActivity])
  const [selection, setSelection] = useState<Set<string>>(new Set())
  const [selectionMode, setSelectionMode] = useState(false)
  const lastSelectIndexRef = useRef<number | null>(null)
  const selectionActive = selectionMode || selection.size > 0
  const deleteBook = useDeleteBook()
  const forkBook = useForkBook()
  const restoreBook = useRestoreBook()
  const permanentDeleteBook = usePermanentDeleteBook()
  const emptyTrash = useEmptyTrash()
  const restoreLibraryBook = useRestoreLibraryBook()
  const permanentDeleteLibraryBook = usePermanentDeleteLibraryBook()
  const emptyLibraryTrash = useEmptyLibraryTrash()
  const sharedTrash = Boolean(activeLibrary && trash)

  function toggleSelect(key: string, index?: number, shiftKey?: boolean) {
    if (activeLibrary && !isLibraryManager) return
    const targetRow = !activeLibrary ? allBooks.find((book) => catalogSelectionKey(book) === key) : undefined
    if (targetRow && isRowReadOnly(targetRow)) return
    const anchor = lastSelectIndexRef.current
    if (shiftKey && index !== undefined && anchor !== null && anchor !== index) {
      const [from, to] = anchor < index ? [anchor, index] : [index, anchor]
      // Range-select walks the rows on screen, never the other library's
      // query, or a shared Shift-click would collect private ids.
      const rangeIds = rows
        .slice(from, to + 1)
        .filter((row) => 'versions' in row || !isRowReadOnly(row))
        .map(catalogSelectionKey)
      const selecting = !selection.has(key)
      setSelection((prev) => {
        const next = new Set(prev)
        for (const rangeId of rangeIds) {
          if (selecting) next.add(rangeId)
          else next.delete(rangeId)
        }
        return next
      })
    } else {
      setSelection((prev) => {
        const next = new Set(prev)
        if (next.has(key)) next.delete(key)
        else next.add(key)
        return next
      })
    }
    if (index !== undefined) lastSelectIndexRef.current = index
  }

  function clearSelection() {
    setSelection(new Set())
    lastSelectIndexRef.current = null
  }

  function completeBatchAction() {
    setSelectionMode(false)
    clearSelection()
  }

  function deselect(id: string) {
    setSelection((prev) => {
      if (!prev.has(id)) return prev
      const next = new Set(prev)
      next.delete(id)
      return next
    })
  }

  function toggleSelectionMode() {
    if (selectionActive) {
      setSelectionMode(false)
      clearSelection()
    } else {
      setSelectionMode(true)
    }
  }

  // Reading progress no longer bumps books.updatedAt and global staleTime is
  // Infinity, so the books cache is stale after a reading session. Refetch on mount.
  useEffect(() => {
    void queryClient.invalidateQueries({ queryKey: ['books'] })
  }, [queryClient])

  // Warm up settings route during browser idle time so clicking settings opens with 0ms lag
  useEffect(() => {
    const handle = typeof requestIdleCallback !== 'undefined'
      ? requestIdleCallback(() => { void import('@/features/settings/Settings') })
      : setTimeout(() => { void import('@/features/settings/Settings') }, 1500)
    return () => {
      if (typeof cancelIdleCallback !== 'undefined') cancelIdleCallback(handle as number)
      else clearTimeout(handle)
    }
  }, [])

  // Book drag-to-shelf: the in-flight drag payload drives the overlay and the
  // sidebar drop hints; dragJustEndedRef swallows the click that fires after a
  // completed drag so the dragged card does not navigate into the reader.
  const [dragBookIds, setDragBookIds] = useState<string[] | null>(null)
  const dragJustEndedRef = useRef(false)
  const moveBooksToShelf = useMoveBooksToShelf()
  const moveBooksToCategory = useMoveBooksToCategory()
  const reorderShelves = useReorderShelves()
  const reorderLibraryCategories = useReorderLibraryCategories()
  const reorderLibraryTags = useReorderLibraryTags()
  // Drag-to-manual: a row drop materializes the visual order into sortOrder
  // and switches the default mode to 'manual' in the same gesture.
  const updateLibraryPrefs = useUpdateLibraryPrefs()
  // Which drag is in flight: drives the manual autoscroll (page for book
  // drags, sidebar nav for shelf/tag drags) and the overlay shape.
  const [dragKind, setDragKind] = useState<'book' | 'shelf' | 'tag' | 'library' | null>(null)
  // The shelf row that was just released: its transform reset gets a short
  // transition so it glides from the release position into its slot instead
  // of snapping (a snapped reset reads as a flicker).
  const [settleShelfId, setSettleShelfId] = useState<string | null>(null)
  const settleTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null)
  const [settleTagId, setSettleTagId] = useState<string | null>(null)
  const tagSettleTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null)
  useEffect(() => () => {
    if (settleTimerRef.current) clearTimeout(settleTimerRef.current)
    if (tagSettleTimerRef.current) clearTimeout(tagSettleTimerRef.current)
  }, [])
  const sidebarNavRef = useRef<HTMLDivElement | null>(null)

  const sensors = useSensors(useSensor(PointerSensor, { activationConstraint: { distance: 5 } }))

  function handleDragStart(event: DragStartEvent) {
    if (isGuest && (Boolean(activeLibrary) || !vaultCapable)) return
    const payload = event.active.data.current as unknown
    if (isBookDrag(payload)) {
      setDragBookIds(payload.bookIds)
      setDragKind('book')
    } else {
      const dragType = (payload as { type?: unknown } | null)?.type
      setDragKind(dragType === 'tag' ? 'tag' : dragType === 'library' ? 'library' : 'shelf')
    }
  }

  function endDrag() {
    setDragBookIds(null)
    setDragKind(null)
    dragJustEndedRef.current = true
    setTimeout(() => {
      dragJustEndedRef.current = false
    }, 0)
  }

  function handleDragEnd(event: DragEndEvent) {
    if (isGuest && (Boolean(activeLibrary) || !vaultCapable)) return
    endDrag()
    const { active, over } = event
    if (!over || active.id === over.id) return
    const payload = active.data.current as unknown
    if (isBookDrag(payload)) {
      // The same drop in either library: onto a category row, or onto the
      // uncategorized entry to take the row out of its category. Tag rows are
      // not drop targets in either library.
      const targetCategoryKey = resolveDropShelfId(String(over.id))
      const targetType = (over.data.current as { type?: unknown } | undefined)?.type
      const targetPath = targetCategoryKey ? categories.find((category) => category.id === targetCategoryKey)?.path ?? null : null
      if (activeLibrary) {
        const moved = payload.bookIds.filter((key) => {
          const work = catalogWorks.find((w) => catalogSelectionKey(w) === key)
          return work ? JSON.stringify(work.categoryPath) !== JSON.stringify(targetPath) : false
        }).map((key) => catalogSelectionId(key))
        if (moved.length === 0) return
        moveBooksToCategory.mutate({ libraryId: activeLibrary.id, books: moved.map((id) => ({ id })), categoryPath: targetPath })
        if (selectionActive && payload.bookIds.some((id) => selection.has(id))) {
          completeBatchAction()
        }
        return
      }
      // Mixed shelf: the dragged keys may span both stores, so the move hook
      // partitions them and each authority files its own half.
      const movedBooks = (field: 'categoryPath' | 'shelfId') => payload.bookIds.flatMap((key) => {
        const book = allBooks.find((item) => catalogSelectionKey(item) === key)
        return book && !isRowReadOnly(book) && (field === 'categoryPath' ? JSON.stringify(book.categoryPath) !== JSON.stringify(targetPath) : book.shelfId !== targetCategoryKey) ? [{ id: book.id, ref: book.ref }] : []
      })
      if (targetType === 'category') {
        const moved = movedBooks('categoryPath')
        if (moved.length === 0) return
        moveBooksToCategory.mutate({ books: moved, categoryPath: targetPath })
        if (selectionActive && payload.bookIds.some((id) => selection.has(id))) {
          completeBatchAction()
        }
        return
      }
      // No-op when every dragged book already sits in the target shelf.
      const moved = movedBooks('shelfId')
      if (moved.length === 0) return
      moveBooksToShelf.mutate({ books: moved, shelfId: targetCategoryKey })
      if (selectionActive && payload.bookIds.some((id) => selection.has(id))) {
        completeBatchAction()
      }
      return
    }
    const dragType = (payload as { type?: unknown } | null)?.type
    if (dragType === 'library') {
      // The reader's own sidebar order. There is no endpoint for it — it lives
      // in the per-user settings blob, whose optimistic merge reorders the
      // sidebar in the same frame, so no settle/override state is needed here.
      // The starting sequence has to be what the sidebar is showing, not the
      // server's join order: reordering from the raw list would drop whatever
      // the reader had already arranged.
      const ordered = applyLibraryOrder(
        libraries.filter((library) => library.type === 'shared'
          && (library.relation === 'owner' || library.relation === 'admin' || library.relation === 'member')
          && !isLibraryHidden(library.id)),
        libraryPrefs?.libraryOrder,
      ).map((library) => library.id)
      const oldIndex = ordered.indexOf(String(active.id))
      const newIndex = ordered.indexOf(String(over.id))
      if (oldIndex < 0 || newIndex < 0) return
      updateLibraryPrefs.mutate({ libraryOrder: arrayMove(ordered, oldIndex, newIndex) })
      return
    }
    if (dragType === 'tag') {
      const ordered = tags.map((tag) => tag.name)
      const oldIndex = ordered.indexOf(String(active.id))
      const newIndex = ordered.indexOf(String(over.id))
      if (oldIndex < 0 || newIndex < 0) return
      const next = arrayMove(ordered, oldIndex, newIndex)
      setTagOrderOverride(next)
      setSettleTagId(String(active.id))
      if (tagSettleTimerRef.current) clearTimeout(tagSettleTimerRef.current)
      tagSettleTimerRef.current = setTimeout(() => {
        tagSettleTimerRef.current = null
        setSettleTagId(null)
      }, 160)
      // The same drag reorders whichever taxonomy is on screen; only the
      // endpoint differs, because the rows live in different scopes.
      const source = activeLibrary ? 'server' : search.source ?? null
      const localNames = source === null ? next.filter((name) => deviceTaxonomy.data?.tags.some((tag) => tag.name === name)) : undefined
      const serverNames = source === null ? next.filter((name) => tagsData?.data.some((tag) => tag.name === name)) : undefined
      reorderLibraryTags.mutate({ libraryId: activeLibrary?.id ?? null, names: next, source, localNames, serverNames })
      updateLibraryPrefs.mutate({ tagSort: { mode: 'manual' } })
      return
    }
    const isCategoryDrag = dragType === 'category'
    if (dragType !== 'shelf' && !isCategoryDrag) return
    const categoryRows = isCategoryDrag ? categories : []
    const draggedCategory = isCategoryDrag ? categoryRows.find((category) => category.id === active.id) : undefined
    const targetCategory = isCategoryDrag ? categoryRows.find((category) => category.id === over.id) : undefined
    if (isCategoryDrag && (!draggedCategory || !targetCategory || draggedCategory.parentId !== targetCategory.parentId)) return
    const siblings = isCategoryDrag ? categoryRows.filter((category) => category.parentId === draggedCategory?.parentId) : shelves
    const ordered = siblings.map((s) => s.id)
    const oldIndex = ordered.indexOf(String(active.id))
    const newIndex = ordered.indexOf(String(over.id))
    if (oldIndex < 0 || newIndex < 0) return
    const moved = arrayMove(ordered, oldIndex, newIndex)
    let index = 0
    const next = isCategoryDrag ? categoryRows.map((row) => ordered.includes(row.id) ? moved[index++]! : row.id) : moved
    setShelfOrderOverride(next)
    setSettleShelfId(String(active.id))
    if (settleTimerRef.current) clearTimeout(settleTimerRef.current)
    settleTimerRef.current = setTimeout(() => {
      settleTimerRef.current = null
      setSettleShelfId(null)
    }, 160)
    if (isCategoryDrag) {
      const source = activeLibrary ? 'server' : search.source ?? null
      const localKeys = source === null ? next.filter((key) => deviceTaxonomy.data?.categories.some((category) => category.id === key)) : undefined
      const serverKeys = source === null ? next.filter((key) => libraryCategoriesQuery.data?.data.some((category) => category.id === key)) : undefined
      reorderLibraryCategories.mutate({ libraryId: taxonomyLibraryId, keys: next, source, localKeys, serverKeys })
      updateLibraryPrefs.mutate({ categorySort: { mode: 'manual' } })
    } else {
      reorderShelves.mutate(next)
      updateLibraryPrefs.mutate({ shelfSort: { mode: 'manual' } })
    }
  }

  function handleDragCancel() {
    endDrag()
  }

  // dnd-kit autoscroll is disabled: it scrolls the document too, which looks
  // broken when dragging a sidebar row near the bottom. Manual autoscroll
  // instead — the page for book drags, the sidebar nav for shelf/tag drags.
  useEffect(() => {
    if (dragKind === null) return
    let lastScroll = 0
    const onPointerMove = (e: PointerEvent) => {
      const now = Date.now()
      if (now - lastScroll < 50) return
      lastScroll = now
      if (dragKind === 'book') {
        const vh = window.innerHeight
        if (e.clientY < vh * 0.15) window.scrollBy({ top: -12 })
        else if (e.clientY > vh * 0.85) window.scrollBy({ top: 12 })
      } else {
        const nav = sidebarNavRef.current
        if (!nav) return
        const rect = nav.getBoundingClientRect()
        if (e.clientY < rect.top + 48) nav.scrollBy({ top: -12 })
        else if (e.clientY > rect.bottom - 48) nav.scrollBy({ top: 12 })
      }
    }
    window.addEventListener('pointermove', onPointerMove)
    return () => window.removeEventListener('pointermove', onPointerMove)
  }, [dragKind])

  // Unified shelf query params for personal/device books (shared libraries use
  // `useLibraryCatalog` instead).
  const shelfListParams = {
    page: currentPage,
    pageSize,
    expression: search.expression,
    search: query,
    searchScope,
    sortBy,
    sortOrder,
    shelfId,
    categoryId: categoryId ?? undefined,
    tagId: search.tag ?? null,
    author: search.author ?? null,
    series,
    format: search.format ?? null,
    readStatus: search.status ?? null,
    source: search.source ?? null,
    trash,
    showHidden: revealHidden,
    // Server rejects trash queries while the feature is off; the redirect
    // effect below swaps the URL out before the next render settles.
  }
  const booksEnabledBase = (!trash || trashEnabled) && !activeLibrary && !requestedLibraryId
  const unifiedShelf = !activeLibrary && !requestedLibraryId
  const unifiedListEnabled = booksEnabledBase && unifiedShelf
  // A shared library is read through useLibraryCatalog below, so the unified
  // shelf query is what the private list reads whenever it is enabled. The
  // legacy /books read that used to sit beside it was disabled by construction
  // (its guard was `booksEnabledBase && !unifiedShelf`, and booksEnabledBase
  // already implies unifiedShelf), so it never issued a request.
  const unifiedQuery = useUnifiedBooks(shelfListParams, { enabled: unifiedListEnabled })
  const { data, error: booksError, isLoading, isError, isFetching, refetch, isPlaceholderData: booksPlaceholder } = unifiedQuery

  // 0.4.0: a shared library is not a second page. It is the same list, same
  // search, same sort, same paging and same category/tag filters - read from
  // the catalog endpoint instead of /books. Both hooks are always mounted so
  // the rules of hooks hold; whichever does not match the library in context is
  // disabled and contributes nothing.
  const catalogListParams = {
    page: currentPage,
    pageSize,
    expression: search.expression,
    q: query,
    searchScope,
    sortBy,
    sortOrder,
    categoryId: categoryId ?? undefined,
    categoryScope,
    tagId: search.tag,
    format: search.format,
    author: search.author,
    series: series ?? undefined,
    trash: activeLibrary ? trash : undefined,
  }
  const relationKey = ['libraries', activeLibrary?.id ?? null, 'relation'] as const
  const categoriesKey = ['libraries', activeLibrary?.id ?? privateLibraryId, 'categories', revealHidden] as const
  const tagsKey = ['libraries', activeLibrary?.id ?? null, 'tags'] as const
  const relationState = activeLibrary ? queryClient.getQueryState(relationKey) : undefined
  const categoriesState = activeLibrary ? queryClient.getQueryState(categoriesKey) : undefined
  const tagsState = activeLibrary ? queryClient.getQueryState(tagsKey) : undefined
  const needsInitialCatalogContext = Boolean(activeLibrary) && (
    !relationState?.data || !categoriesState?.data || !tagsState?.data
  )
  const catalogQuery = useLibraryCatalog(activeLibrary?.id ?? null, catalogListParams, {
    enabled: !isLibraryActivity,
    includeContext: needsInitialCatalogContext,
  })
  const contextSettled = !activeLibrary
    || isLibraryActivity
    || catalogQuery.isFetched
    || catalogQuery.isError
  const libraryRelationQuery = useLibraryRelation(activeLibrary?.id ?? null, {
    enabled: Boolean(activeLibrary) && contextSettled,
    staleTime: 60_000,
  })

  const allBooks = useMemo(() => data?.data ?? [], [data])
  const catalogWorks = useMemo(() => catalogQuery.data?.data.items ?? [], [catalogQuery.data])
  const rows = activeLibrary ? catalogWorks : allBooks
  // Selection, range-select, select-all and the drag preview always operate
  // on the rows on screen: catalog works in a shared library, private books
  // otherwise. One list for all four keeps shared actions from reaching into
  // the other library's (usually disabled) query.
  const selectableIds = useMemo(
    () => rows.filter((row) => 'versions' in row || !isGuest || isDeviceBook(row.ref)).map(catalogSelectionKey),
    [rows, isGuest],
  )
  const previewRows: BookRow[] = useMemo(
    () => rows.map((row) => ('versions' in row ? catalogWorkRow(row) : privateBookRow(row))),
    [rows],
  )
  const listLoading = activeLibrary ? catalogQuery.isLoading : isLoading
  const listError = activeLibrary ? catalogQuery.isError : isError
  const listFetching = activeLibrary ? catalogQuery.isFetching : isFetching
  const listRefetch = activeLibrary ? catalogQuery.refetch : refetch
  const isListPlaceholder = activeLibrary ? catalogQuery.isPlaceholderData : booksPlaceholder
  const settledPageRef = useRef(currentPage)
  if (!isListPlaceholder) {
    settledPageRef.current = currentPage
  }
  const gridPageKey = settledPageRef.current

  const filterKey = `${activeLibrary?.id ?? ''}:${shelfId ?? ''}:${categoryId ?? ''}:${categoryScope}:${tagId ?? ''}:${query}:${format ?? ''}:${readStatus ?? ''}:${search.source ?? ''}:${trash}:${author ?? ''}:${series ?? ''}:${sortBy}:${sortOrder}:${pageSize}`
  const lastFilterKeyRef = useRef(filterKey)
  const lastTotalRef = useRef<number | null>(null)
  const lastTotalSizeRef = useRef<number | null>(null)

  if (lastFilterKeyRef.current !== filterKey) {
    lastFilterKeyRef.current = filterKey
    lastTotalRef.current = null
    lastTotalSizeRef.current = null
  }

  // Total comes from whichever list is in context; the private one also reports
  // bytes, which is what the trash needs and a catalog has none of.
  if (activeLibrary) {
    if (catalogQuery.data?.data.total !== undefined) lastTotalRef.current = catalogQuery.data.data.total
  } else if (data?.total !== undefined) {
    lastTotalRef.current = data.total
    lastTotalSizeRef.current = data.totalSize ?? 0
  }

  const hasLoadedTotal = lastTotalRef.current !== null && !listError
  const total = lastTotalRef.current ?? 0
  const totalSize = lastTotalSizeRef.current ?? 0
  const totalPages = Math.max(1, Math.ceil(total / pageSize))
  const isEmpty = !listLoading && !listError && rows.length === 0 && hasLoadedTotal
  // The library is gone but the URL (or a stale list cache) still names it:
  // leaving/deleting resolves in the list a beat after the catalog 403s, and
  // a resurrected ?libraryId= (back button, bookmark) never resolves at all.
  // Either way the list endpoint answers LIBRARY_NOT_FOUND, which is the
  // stale-library case, not a retryable list failure.
  const catalogGone = activeLibrary !== null
    && catalogQuery.error instanceof ApiError
    && catalogQuery.error.code === 'LIBRARY_NOT_FOUND'

  const libraryRelation = libraryRelationQuery.data?.data.relation
  const isLibraryManager = libraryRelation === 'owner' || libraryRelation === 'admin'
  const hasPublishTarget = !isGuest && !activeLibrary && libraries.some((library) => (
    library.type === 'shared' && (library.relation === 'owner' || library.relation === 'admin')
  ))
  // Device books never publish: publishing uploads server content, and a
  // local row must not offer an implicit upload path.
  const canPublishBook = (book: ClientLibraryBookView) => hasPublishTarget && !isDeviceBook(book.ref) && (book.kind === undefined || book.kind === 'personal')
  const canPublishDetail = detailTarget ? canPublishBook(detailTarget) : false
  const canUploadToServerBook = (book: ClientLibraryBookView) => !isGuest && userUploadAllowed && isDeviceBook(book.ref) && !book.deletedAt
  // The manage dialog can target a library that is not in context, so its
  // relation comes from the listed row rather than the active-library query;
  // the row's own relation is the fallback before the list loads.
  const manageRelation = manageTarget
    ? (libraries.find((l) => l.id === manageTarget.id)?.relation ?? manageTarget.relation)
    : null
  // One upload surface per context. A reader may always upload to their own
  // library; a shared library accepts files from curators, plus members when
  // the owner opened member uploads — and the drop-anywhere shortcut has to
  // obey the same rule or a file would be dragged in and silently refused.
  // The instance upload switch only closes the private surface for ordinary
  // members — managers keep curating their libraries, and the server enforces
  // all of this regardless.
  const canContribute = activeLibrary?.type === 'shared'
    && libraryRelation === 'member'
    && activeLibrary.allowMemberUpload === true
  const canUpload = !isGuest && !libraryContextUnresolved && (activeLibrary ? (isLibraryManager || canContribute) : userUploadAllowed)
  const setUploadOpenIfAllowed = useCallback((open: boolean) => {
    if (canUpload || unifiedShelf) setUploadOpen(open)
  }, [canUpload, unifiedShelf])

  const [authorSuggestionsRequested, setAuthorSuggestionsRequested] = useState(false)
  const searchAuthors = useLibrarySearchAuthors(activeLibrary?.id ?? null, trash, revealHidden, {
    enabled: authorSuggestionsRequested && !libraryContextUnresolved && !isLibraryActivity,
  })
  const shelvesQuery = useShelves({ enabled: !requestedLibraryId, fallbackAnonymous: !requestedLibraryId && vaultCapable })
  const tagsQuery = useTags({ enabled: !requestedLibraryId, fallbackAnonymous: !requestedLibraryId && vaultCapable })
  const deviceTaxonomy = useDeviceTaxonomy({ enabled: !requestedLibraryId })
  const taxonomyLibraryId = activeLibrary?.id ?? privateLibraryId
  const libraryCategoriesQuery = useLibraryCategories(taxonomyLibraryId, {
    enabled: activeLibrary ? contextSettled : Boolean(taxonomyLibraryId),
    staleTime: activeLibrary ? 60_000 : undefined,
  })
  const libraryTagsQuery = useLibraryTags(activeLibrary?.id ?? null, {
    enabled: Boolean(activeLibrary) && contextSettled,
    staleTime: 60_000,
  })
  const localSourceSelected = !activeLibrary && search.source === 'local'
  const visibleTaxonomyError = localSourceSelected
    ? deviceTaxonomy.isError
    : activeLibrary
      ? libraryCategoriesQuery.isError || libraryTagsQuery.isError
      : !requestedLibraryId && (shelvesQuery.isError || tagsQuery.isError || libraryCategoriesQuery.isError)
  const shelvesData = shelvesQuery.data
  const tagsData = tagsQuery.data
  const taxonomyRevoked = isAccessRevocationError(shelvesQuery.error) || isAccessRevocationError(tagsQuery.error)
    || isAccessRevocationError(libraryCategoriesQuery.error) || isAccessRevocationError(libraryTagsQuery.error)
  const cachedTaxonomyNames = useMemo(() => userId && !taxonomyRevoked
    ? readTaxonomyNames(userId, requestedLibraryId)
    : { categories: [], tags: [] }, [userId, requestedLibraryId, taxonomyRevoked])
  // Local mirror of the shelf order: dnd-kit clears its drag state in the same
  // event as our onDragEnd, but the react-query cache update lands a render
  // later — without this the rows would flash back to the old order for a
  // frame. The override is applied synchronously on drag end and dropped once
  // the query catches up.
  const [shelfOrderOverride, setShelfOrderOverride] = useState<string[] | null>(null)
  const [tagOrderOverride, setTagOrderOverride] = useState<string[] | null>(null)
  // Must mirror LibrarySidebar's memo: handleDragEnd materializes this exact
  // visual order when a category/tag row is dropped, in either library.
  const categorySort = libraryPrefs?.categorySort ?? libraryPrefs?.shelfSort
  const categories = useMemo(() => {
    const server = libraryCategoriesQuery.data?.data ?? []
    const device = deviceTaxonomy.data?.categories ?? []
    const source = activeLibrary ? 'server' : search.source ?? null
    if (source === 'server') return sortCategories(applyShelfOrder(server, shelfOrderOverride), categorySort)
    if (source === 'local') return sortCategories(device, categorySort)
    const merged = new Map(server.map((item) => [item.id, item]))
    for (const item of device) {
      const existing = merged.get(item.id)
      merged.set(item.id, existing ? { ...existing, bookCount: existing.bookCount + item.bookCount, subtreeBookCount: existing.subtreeBookCount + item.subtreeBookCount } : item)
    }
    return sortCategories(applyShelfOrder([...merged.values()], shelfOrderOverride), categorySort)
  }, [libraryCategoriesQuery.data, deviceTaxonomy.data, shelfOrderOverride, categorySort, activeLibrary, search.source])
  const privateShelves = useMemo(() => sortSidebarItems(applyShelfOrder(shelvesData?.data ?? [], shelfOrderOverride), libraryPrefs?.shelfSort), [shelvesData, shelfOrderOverride, libraryPrefs?.shelfSort])
  const shelves = activeLibrary ? categories : privateShelves
  const tags = useMemo(() => {
    const server = activeLibrary ? libraryTagsQuery.data?.data ?? [] : tagsData?.data ?? []
    const device = deviceTaxonomy.data?.tags ?? []
    const source = activeLibrary ? 'server' : search.source ?? null
    if (source === 'server') return sortSidebarItems(applyTagOrder(server, tagOrderOverride), libraryPrefs?.tagSort)
    if (source === 'local') return sortSidebarItems(device, libraryPrefs?.tagSort)
    const merged = new Map(server.map((item) => [item.id, item]))
    for (const item of device) {
      const existing = merged.get(item.id)
      merged.set(item.id, existing ? { ...existing, bookCount: existing.bookCount + item.bookCount } : item)
    }
    return sortSidebarItems(applyTagOrder([...merged.values()], tagOrderOverride), libraryPrefs?.tagSort)
  }, [activeLibrary, libraryTagsQuery.data, tagsData, deviceTaxonomy.data, tagOrderOverride, libraryPrefs?.tagSort, search.source])
  useEffect(() => {
    setShelfOrderOverride(null)
  }, [activeLibrary, shelvesData, libraryCategoriesQuery.data])
  useEffect(() => {
    setTagOrderOverride(null)
  }, [activeLibrary, tagsData, libraryTagsQuery.data])
  // The active category's name must resolve against the library in context: a
  // category id from one library means nothing in the other.
  const activeShelfName = shelfId
    ? (shelves.find((s) => s.id === shelfId)?.name
      ?? (requestedLibraryId
        ? libraryCategoriesQuery.data?.data.find((c) => c.id === shelfId)?.name
        : shelvesData?.data.find((s) => s.id === shelfId)?.name)
      ?? cachedTaxonomyNames.categories.find((c) => c.id === shelfId)?.name)
    : undefined
  const activeCategoryName = categoryId && categoryId !== 'none'
    ? (categories.some((category) => category.id === categoryId)
      ? categoryPath(categories, categoryId).map((category) => category.name).join(' / ')
      : cachedTaxonomyNames.categories.find((category) => category.id === categoryId)?.name)
    : undefined
  const activeTagName = tagId
    ? (tags.find((tag) => tag.id === tagId)?.name
      ?? (requestedLibraryId
        ? libraryTagsQuery.data?.data.find((tag) => tag.id === tagId)?.name
        : tagsData?.data.find((tag) => tag.id === tagId)?.name)
      ?? deviceTaxonomy.data?.tags.find((tag) => tag.id === tagId)?.name
      ?? cachedTaxonomyNames.tags.find((tag) => tag.id === tagId)?.name)
    : undefined
  const metadataFilter = author
    ? { kind: 'author' as const, value: author }
    : series
      ? { kind: 'series' as const, value: series }
      : null
  const requestedLibraryName = cachedLibraryNames.find((library) => library.id === requestedLibraryId)?.name
  const filterNameUnknown = Boolean((shelfId && shelfId !== 'none' && !activeShelfName) || (categoryId && categoryId !== 'none' && !activeCategoryName) || (tagId && !activeTagName))
  const filterNamePending = Boolean(
    (shelfId && shelfId !== 'none' && !activeShelfName && shelvesQuery.isLoading)
    || (categoryId && categoryId !== 'none' && !activeCategoryName && (libraryCategoriesQuery.isLoading || deviceTaxonomy.isLoading))
    || (tagId && !activeTagName && (requestedLibraryId ? libraryTagsQuery.isLoading : (tagsQuery.isLoading || deviceTaxonomy.isLoading))),
  )
  const viewTitle = isLibraryActivity
    ? _('library.activity')
    : trash
    ? _('library.trash')
    : shelfId === 'none'
      ? _('library.notOnShelf')
      : categoryId === 'none'
        ? _('library.uncategorized')
      : metadataFilter?.kind === 'author'
        ? _('library.authorFilterTitle', { name: metadataFilter.value })
          : metadataFilter?.kind === 'series'
            ? _('library.seriesFilterTitle', { name: metadataFilter.value })
            : (activeCategoryName ?? activeShelfName ?? activeTagName ?? (filterNameUnknown || privateLibraryNameFailed ? '' : activeLibrary?.name ?? (requestedLibraryId ? requestedLibraryName : privateLibraryName)))
  const viewTitleLoading = isLibraryActivity
    ? false
    : filterNamePending
    || (!requestedLibraryId && !shelfId && !categoryId && !tagId && !trash && privateLibraryNameLoading)
    || (libraryContextUnresolved && !viewTitle)

  const hasActiveFilter = Boolean(
    query || search.expression || author || series || format || readStatus || search.source,
  )

  const readStatusName = readStatus === 'wishlist'    ? _('library.readStatusWishlist')
    : readStatus === 'reading'
      ? _('library.readStatusReading')
      : readStatus === 'idle'
        ? _('library.readStatusIdle')
        : readStatus === 'finished'
          ? _('library.readStatusFinished')
          : readStatus === 'abandoned'
            ? _('library.readStatusAbandoned')
            : undefined
  // A shared library's category is the same row as a private shelf, so the tab
  // says 分类 there and 书架 in the private library - one wording per kind of
  // library, not one per row type.
  const libraryDocumentTitle = trash
    ? _('library.trash')
    : shelfId === 'none'
      ? `${_('app.name')} · ${_('library.uncategorized')}`
      : categoryId === 'none'
        ? `${_('app.name')} · ${_('library.uncategorized')}`
      : activeCategoryName
        ? _('library.categoryDocumentTitle', { name: activeCategoryName })
      : activeShelfName
        ? _(activeLibrary ? 'library.categoryDocumentTitle' : 'library.shelfDocumentTitle', { name: activeShelfName })
        : activeTagName
          ? _('library.tagDocumentTitle', { name: activeTagName })
          : activeLibrary
            ? `${_('app.name')} · ${activeLibrary.name}`
            : readStatusName
              ? `${_('app.name')} · ${readStatusName}`
              : format
                ? `${_('app.name')} · ${format.toUpperCase()}`
                : metadataFilter?.kind === 'author'
                  ? _('library.authorFilterTitle', { name: metadataFilter.value })
                  : metadataFilter?.kind === 'series'
                    ? _('library.seriesFilterTitle', { name: metadataFilter.value })
                    : query
                      ? _('library.searchDocumentTitle', { query })
                      : _('app.name')
  usePageTitle(libraryContextUnresolved || viewTitleLoading ? _('app.name') : libraryDocumentTitle)

  useEffect(() => {
    if (!selectionActive) return
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setSelectionMode(false)
        clearSelection()
      } else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'a') {
        e.preventDefault()
        setSelection((prev) => {
          const allCurrentSelected = selectableIds.length > 0 && selectableIds.every((id) => prev.has(id))
          const next = new Set(prev)
          if (allCurrentSelected) {
            for (const id of selectableIds) next.delete(id)
          } else {
            for (const id of selectableIds) next.add(id)
          }
          return next
        })
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [selectionActive, selectableIds])

  useGlobalDragToggle(setUploadOpenIfAllowed)

  const navSearch = useCallback(
    (patch: Partial<LibrarySearch>, options?: { replace?: boolean }) => {
      patch = editSearchControls(search, patch)
      patch = clearActivityForLibraryNavigation(patch)
      // URL sort overrides belong to the current library and list.
      const nextTrash = 'trash' in patch ? (patch.trash ?? false) : trash
      const switchingLibrary = 'libraryId' in patch && patch.libraryId !== search.libraryId
      const sortPatch = switchingLibrary || nextTrash !== trash ? { sortBy: undefined, sortOrder: undefined } : null
      const filterChanged = (['expression', 'shelf', 'category', 'tag', 'q', 'searchScope', 'format', 'status', 'trash', 'author', 'series', 'categoryScope', 'section', 'activityType'] as const)
        .some((key) => key in patch && patch[key] !== search[key])
      const activityFilterOnly = ('activityType' in patch) && !('section' in patch) && !('shelf' in patch) && !('category' in patch) && !('q' in patch) && !('expression' in patch);
      const shouldReplace = options?.replace ?? (activityFilterOnly || (!filterChanged && !('directory' in patch)));
      return navigate({ to: homePath, search: { ...search, ...sortPatch, ...(filterChanged ? { page: undefined } : null), ...patch }, state: (previous) => ({ ...previous, librarySearchReturn: keepsSearchSession(patch) ? previous.librarySearchReturn : undefined, archiveExitScroll: undefined }), replace: shouldReplace })
    },
    [navigate, search, trash, homePath],
  )

  async function submitSearch(source: string, signal: AbortSignal) {
    const patch = submittedSearchPatch(source, { shared: !!activeLibrary, tags, categories, shelves: shelvesData?.data ?? [] })
    const expression = patch.expression
    // Validate against the real list before publishing URL state. Failures leave
    // the previous cache, paging, selection and draft intact.
    const next = { ...search, ...patch }
    const normalizedExpression = expression ? JSON.stringify(normalizeLibrarySearch(readLibrarySearchExpression(expression))) : undefined
    let loaded: boolean
    if (activeLibrary) {
      const params = { page: 1, pageSize, expression, q: next.q, searchScope: next.searchScope ?? searchScope, sortBy, sortOrder, categoryId: next.category ?? next.shelf, categoryScope, tagId: next.tag, author: next.author, series: next.series, format: next.format, trash }
      const request = catalogQueryParts(activeLibrary.id, params)
      loaded = await loadSearchPage(queryClient, { path: request.path, queryKey: catalogQueryParts(activeLibrary.id, { ...params, expression: normalizedExpression }).queryKey }, signal)
    } else {
      const params = { page: 1, pageSize, expression, search: next.q ?? '', searchScope: next.searchScope ?? searchScope, sortBy, sortOrder, shelfId: next.shelf ?? null, categoryId: next.category ?? null, tagId: next.tag ?? null, author: next.author, series: next.series, format: next.format ?? null, readStatus: next.status ?? null, trash, showHidden: revealHidden }
      const request = booksQueryParts(params)
      loaded = unifiedShelf
        ? await loadUnifiedSearchPage(queryClient, { ...params, expression: normalizedExpression }, Boolean(user), signal)
        : await loadSearchPage(queryClient, { path: request.path, queryKey: booksQueryParts({ ...params, expression: normalizedExpression }).queryKey }, signal)
    }
    patch.expression = normalizedExpression
    if (loaded && !signal.aborted) {
      const saved = location.state.librarySearchReturn
      await navigate({ to: homePath, ...searchSessionNavigation(search, patch, saved, window.scrollY) })
    }
  }

  const searchScrollRestore = useRef<{ search: LibrarySearch; top: number } | undefined>(undefined)
  useLayoutEffect(() => {
    const initial = initialScroll.current
    if (initial.restored || initial.key !== location.state.__TSR_key || initial.top === undefined) return
    if (libraryContextUnresolved || listLoading || (activeLibrary ? catalogQuery.isPlaceholderData : booksPlaceholder)) return
    initial.restored = true
    window.scrollTo({ top: initial.top, behavior: 'instant' })
  }, [location.state.__TSR_key, libraryContextUnresolved, listLoading, activeLibrary, catalogQuery.isPlaceholderData, booksPlaceholder])
  // An archive exit lands here with a scroll request in history state. Adopt
  // it once per entry into the existing gated restore below, so the position
  // applies only after the matching list is actually rendered — a blind
  // scrollTo at navigation time would clamp against skeletons.
  const archiveExitAdoptedKey = useRef<string | undefined>(undefined)
  useLayoutEffect(() => {
    const adopted = adoptArchiveExitRestore(archiveExitAdoptedKey.current, location.state.__TSR_key, location.state.archiveExitScroll, search)
    if (!adopted) return
    archiveExitAdoptedKey.current = adopted.key
    searchScrollRestore.current = adopted.restore
  }, [location, search])
  useLayoutEffect(() => {
    if (libraryContextUnresolved) return
    const restore = searchScrollRestore.current
    if (!restore) return
    // A stale request (e.g. adopted, then the search moved on before the
    // list became ready) must neither scroll nor linger for a later match.
    if (JSON.stringify(search) !== JSON.stringify(restore.search)) {
      searchScrollRestore.current = undefined
      return
    }
    if (listLoading || (activeLibrary ? catalogQuery.isPlaceholderData : booksPlaceholder)) return
    searchScrollRestore.current = undefined
    window.scrollTo({ top: restore.top, behavior: 'instant' })
  }, [search, listLoading, activeLibrary, catalogQuery.isPlaceholderData, booksPlaceholder, libraryContextUnresolved])
  function exitSearch() {
    const saved = location.state.librarySearchReturn
    const target = searchExitTarget(search, saved)
    searchScrollRestore.current = { search: target, top: saved?.scrollTop ?? 0 }
    if (saved?.back && router.history.canGoBack()) { router.history.back(); return }
    void navigate({ to: homePath, search: target, state: (previous) => ({ ...previous, librarySearchReturn: undefined, archiveExitScroll: undefined }), replace: true, resetScroll: false })
  }

  // Switching libraries leaves every filter that belonged to the previous one,
  // in a single navigation: those params are scoped to a library and must never
  // leak across, and two navigations would race on stale URL state.
  const handleSwitchLibrary = useCallback((id: string | null) => {
    setSelection(new Set())
    setWorkDetail(null)
    setActivityWorkTargetId(null)
    void navSearch(clearActivityForLibrarySwitch({
      expression: undefined,
      libraryId: id ?? undefined,
      directory: undefined,
      categoryScope: undefined,
      shelf: undefined,
      category: undefined,
      tag: undefined,
      page: undefined,
      trash: undefined,
      q: undefined,
      searchScope: undefined,
      status: undefined,
      format: undefined,
      source: undefined,
      author: undefined,
      series: undefined,
      section: undefined,
    }))
  }, [navSearch])

  const clearActiveFilters = useCallback(() => {
    void navSearch({
      expression: undefined,
      shelf: undefined,
      category: undefined,
      q: undefined,
      searchScope: undefined,
      author: undefined,
      series: undefined,
      format: undefined,
      status: undefined,
      source: undefined,
      page: undefined,
    })
  }, [navSearch])

  // A shared/bookmarked ?trash=1 URL must not dead-end when the feature is
  // switched off (e.g. in another tab): bounce back to the plain library.
  useEffect(() => {
    if (libraryContextUnresolved) return
    if (trash && !trashEnabled) {
      navSearch({ trash: undefined })
    }
  }, [libraryContextUnresolved, trash, trashEnabled, navSearch])

  // The server confirmed this library is no longer visible (left, deleted,
  // access revoked): bounce to the first available library instead of
  // stranding the reader on a dead URL. Local-only staleness (libraryStale)
  // stays manual — the list cache can lag right after joining, and bouncing
  // there would evict a library the reader legitimately just entered.
  const catalogGoneRedirectedRef = useRef(false)
  useEffect(() => {
    if (!catalogGone) {
      catalogGoneRedirectedRef.current = false
      return
    }
    if (catalogGoneRedirectedRef.current) return
    catalogGoneRedirectedRef.current = true
    notify.info(_('library.libraryUnavailable'))
    handleSwitchLibrary(null)
  }, [catalogGone, handleSwitchLibrary, _])

  useEffect(() => {
    if (libraryContextUnresolved) return
    if (!activeLibrary) return
    const patch = libraryUrlCorrection({ readStatus: search.status ?? null, source: search.source ?? null, sortBy: search.sortBy, trash })
    if (Object.keys(patch).length > 0) navSearch(patch, { replace: true })
  }, [libraryContextUnresolved, activeLibrary, search.status, search.source, search.sortBy, trash, navSearch])

  useEffect(() => {
    if (libraryContextUnresolved) return
    const patch = pageRangeCorrection(total, currentPage, totalPages, listLoading, activeLibrary ? catalogQuery.isPlaceholderData : booksPlaceholder)
    if (Object.keys(patch).length) navSearch(patch)
  }, [libraryContextUnresolved, total, currentPage, totalPages, navSearch, listLoading, activeLibrary, catalogQuery.isPlaceholderData, booksPlaceholder])

  // A shelf or tag can leave the sidebar while the URL still names it - hidden
  // again, unhidden, or deleted - and the server would keep filtering by an id
  // the reader can no longer see or click. That leaves the list at zero with no
  // way out. Wait for the taxonomy to actually load first: an in-flight query
  // reports an empty list and would clear a valid filter.
  const taxonomySourceIsLocal = !activeLibrary && search.source === 'local'
  const taxonomyLoading = taxonomySourceIsLocal
    ? deviceTaxonomy.isLoading
    : libraryCategoriesQuery.isLoading || (activeLibrary ? libraryTagsQuery.isLoading : shelvesQuery.isLoading || tagsQuery.isLoading)
  const taxonomyFailed = taxonomySourceIsLocal
    ? deviceTaxonomy.isError
    : libraryCategoriesQuery.isError || (activeLibrary ? libraryTagsQuery.isError : shelvesQuery.isError || tagsQuery.isError)
  useEffect(() => {
    if (libraryContextUnresolved || taxonomyLoading || taxonomyFailed) return
    const patch = vanishedFilterCorrection({
      shelfId: search.shelf ?? null,
      categoryId: search.category ?? (activeLibrary ? search.shelf : null) ?? null,
      tagId: search.tag ?? null,
      shelfIds: privateShelves.map((shelf) => shelf.id),
      categoryIds: categories.map((category) => category.id),
      tagIds: tags.map((tag) => tag.id),
    })
    if (Object.keys(patch).length > 0) navSearch(patch)
  }, [libraryContextUnresolved, taxonomyLoading, taxonomyFailed, search.shelf, search.category, search.tag, activeLibrary, privateShelves, categories, tags, navSearch])

  const gridColumns = useUiStore((s) => s.gridColumns)
  const recentlyReadStyle = prefsReady ? (libraryPrefs?.recentlyReadStyle ?? 'off') : 'off'
  const readingGoalsEnabled = prefsReady ? (libraryPrefs?.readingGoalsEnabled === true) : false
  const gridCardFields = prefsReady ? libraryPrefs?.gridCardFields : undefined

  const containerRef = useRef<HTMLDivElement>(null)
  const [dynColumns, setDynColumns] = useState(lastKnownDynColumns)

  useLayoutEffect(() => {
    if (libraryContextUnresolved) return
    if (gridColumns !== 'auto') return
    const el = containerRef.current
    if (!el) return
    const update = (width: number) => {
      if (width <= 0) return
      const gap = 20
      const itemWidth = 176
      const next = Math.min(6, Math.max(2, Math.floor((width + gap) / (itemWidth + gap))))
      lastKnownDynColumns = next
      setDynColumns((prev) => (prev !== next ? next : prev))
    }
    const initialWidth = el.getBoundingClientRect().width || el.clientWidth
    if (initialWidth > 0) update(initialWidth)

    const observer = new ResizeObserver(([entry]) => {
      if (entry) update(entry.contentRect.width)
    })
    observer.observe(el)
    return () => observer.disconnect()
  }, [gridColumns, libraryContextUnresolved])

  const columns = gridColumns === 'auto' ? dynColumns : Number(gridColumns)

  // Pages retain selection; every query or filter change starts a new selection.
  useEffect(() => {
    clearSelection()
    setSelectionMode(false)
  }, [revealHidden, activeLibrary?.id, trash, search.expression, search.q, searchScope, search.shelf, search.category, search.tag, search.author, search.series, search.format, search.status, categoryScope])

  useEffect(() => { lastSelectIndexRef.current = null }, [currentPage, sortBy, sortOrder])

  function goToPage(targetPage: number) {
    if (targetPage < 1 || targetPage > totalPages || targetPage === currentPage) return
    void navSearch({ page: targetPage === 1 ? undefined : targetPage }).then(() => {
      window.scrollTo({ top: 0, behavior: 'smooth' })
    })
  }

  function prefetchPage(targetPage: number) {
    if (targetPage < 1 || targetPage > totalPages || targetPage === currentPage) return
    if (activeLibrary) {
      void prefetchLibraryCatalog(queryClient, activeLibrary.id, { ...catalogListParams, page: targetPage })
    } else if (unifiedListEnabled) {
      void prefetchBooks(queryClient, { ...shelfListParams, page: targetPage })
    }
  }



  if (libraryContextUnresolved) {
    const cachedTitle = viewTitle
    const contextState = libraryContextPending ? 'pending' : libraryContextError ? 'error' : 'missing'
    return (
      <div className="flex min-h-screen bg-stone-50 text-stone-900 dark:bg-stone-950 dark:text-stone-100" data-library-context={contextState}>
        <aside className="hidden w-60 shrink-0 flex-col border-r border-stone-200/60 px-3 pt-5 md:flex dark:border-stone-800/50" aria-busy={contextState === 'pending'}>
          <div className="mb-8 flex items-center gap-2.5 px-2">
            <span className="h-8 w-8 rounded-lg bg-stone-200 dark:bg-stone-800" aria-hidden="true" />
            <span className="font-serif text-base font-semibold">{_('app.name')}</span>
          </div>
          <div className={`mb-3 h-12 rounded-xl bg-stone-200/60 dark:bg-stone-800/60 ${contextState === 'pending' ? 'animate-pulse motion-reduce:animate-none' : ''}`} aria-hidden="true" />
          <div className={`h-8 rounded-lg bg-stone-200/60 dark:bg-stone-800/60 ${contextState === 'pending' ? 'animate-pulse motion-reduce:animate-none' : ''}`} aria-hidden="true" />
        </aside>
        <main className="flex min-w-0 flex-1 flex-col px-3 py-5 sm:px-4 sm:py-8 md:px-8">
          <header className="mb-6 md:mb-8">
            {cachedTitle ? <h1 className="truncate font-serif text-2xl font-semibold">{cachedTitle}</h1> : contextState === 'pending' ? <div data-testid="library-title-skeleton" aria-hidden="true" className="h-8 w-48 animate-pulse rounded bg-stone-200/70 motion-reduce:animate-none dark:bg-stone-800/70" /> : <h1 className="truncate font-serif text-2xl font-semibold">—</h1>}
          </header>
          <div className="flex-1" aria-busy={contextState === 'pending'}>
            {contextState === 'pending' && <InitialLoading view={view} columns={columns} />}
            {contextState === 'error' && <QueryErrorState isRetrying={librariesQuery.isFetching} onRetry={() => void librariesQuery.refetch()} />}
            {contextState === 'missing' && (
              <div className="flex min-h-[60vh] flex-col items-center justify-center gap-3 text-center">
                <p className="text-sm text-stone-500 dark:text-stone-400">{_('library.libraryUnavailable')}</p>
                <button type="button" onClick={() => handleSwitchLibrary(null)} className="rounded-lg border border-stone-200 bg-white px-3.5 py-2 text-xs font-medium text-stone-600 transition-colors hover:bg-stone-50 dark:border-stone-700 dark:bg-stone-800 dark:text-stone-300">{_('library.backToPrivate')}</button>
              </div>
            )}
          </div>
        </main>
      </div>
    )
  }

  return (
    <DndContext sensors={sensors} collisionDetection={pointerWithin} autoScroll={false} onDragStart={handleDragStart} onDragEnd={handleDragEnd} onDragCancel={handleDragCancel}>
      <div className="flex min-h-screen bg-stone-50 text-stone-900 dark:bg-stone-950 dark:text-stone-100" data-library-context="resolved">
        {/* The sidebar is always there (0.4.0): switching library is a sidebar
            row, so it changes what the rows below it mean rather than replacing
            the page the way the old standalone library view did. */}
        <LibrarySidebar
          key={`${user?.id ?? 'guest'}:${activeLibrary?.id ?? 'private'}`}
          sessionKey={`${user?.id ?? 'guest'}:${activeLibrary?.id ?? 'private'}`}
          navSearch={navSearch}
          onPrefetchNavigation={prefetchLibrary}
          shelfId={shelfId}
          categoryId={categoryId}
          tagId={tagId}
          trash={trash}
          readOnly={isGuest}
          mobileOpen={mobileNavOpen}
          onMobileClose={() => setMobileNavOpen(false)}
          navRef={sidebarNavRef}
          shelfOrderOverride={shelfOrderOverride}
          settleShelfId={settleShelfId}
          tagOrderOverride={tagOrderOverride}
          settleTagId={settleTagId}
          libraries={libraries}
          activeLibraryId={activeLibrary?.id ?? null}
          privateLibraryId={privateLibraryId}
          activeLibraryName={privateLibraryName}
          activeLibraryNameLoading={privateLibraryNameLoading && !requestedLibraryId}
          librariesResolved={isGuest || librariesData !== undefined}
          onSelectLibrary={handleSwitchLibrary}
          onManageLibrary={setManageTarget}
          onJoinLibrary={setJoinTarget}
          onExploreLibraries={() => setDiscoveryOpen(true)}
          onOpenNotifications={() => setNotificationsOpen((value) => !value)}
          notificationsOpen={notificationsOpen}
          notificationButtonRef={notificationButtonRef}
          directory={search.directory}
          librarySearch={search}
        />

      <main className="flex min-w-0 flex-1 flex-col px-3 py-5 sm:px-4 sm:py-8 md:px-8">
        {search.directory && !libraryStale && !catalogGone ? (
          <TaxonomyDirectory
            key={`${user?.id ?? 'guest'}:${activeLibrary?.id ?? 'private'}:${search.directory}`}
            libraryId={activeLibrary?.id ?? null}
            privateLibraryId={privateLibraryId ?? null}
            sessionKey={`${user?.id ?? 'guest'}:${activeLibrary?.id ?? 'private'}`}
            panel={search.directory}
            source={activeLibrary ? 'server' : search.source ?? null}
            canManage={(!isGuest || (!activeLibrary && vaultCapable)) && (!activeLibrary || isLibraryManager)}
            navSearch={navSearch}
            onOpenNavigation={() => setMobileNavOpen(true)}
          />
        ) : isLibraryActivity && activeLibrary ? (
          <>
            <ActivityFeed
              scope="library"
              targetId={activeLibrary.id}
              type={activityType}
              libraryName={activeLibrary.name}
              historyIndex={location.state.__TSR_index}
              title={<h1 className="font-serif text-2xl font-semibold text-stone-900 dark:text-stone-50">{_('library.activity')}</h1>}
              onOpenNavigation={() => setMobileNavOpen(true)}
              onFilterChange={(nextType) => navSearch({ activityType: nextType === 'all' ? undefined : nextType, page: undefined }, { replace: true })}
              onOpenCatalogWork={(workId) => {
                setActivityWorkTargetId(workId)
                setWorkDetail(null)
              }}
            />
            {activityWorkTargetId && !activityWorkQuery.data && (
              <Modal title={_('library.bookDetails')} onClose={() => setActivityWorkTargetId(null)} size="default">
                {activityWorkQuery.isError ? (
                  <div className="p-4"><QueryErrorState isRetrying={activityWorkQuery.isFetching} onRetry={() => void activityWorkQuery.refetch()} /></div>
                ) : (
                  <div role="status" className="m-4 h-40 animate-pulse rounded-xl bg-stone-500/10" />
                )}
              </Modal>
            )}
          </>
        ) : (<>
        <LibraryHeader key={activeLibrary?.id ?? 'private'}
          navSearch={navSearch}
          view={view}
          query={expressionDisplay(search.expression, query)}
          searchScope={searchScope}
          onSearchScopeChange={(nextScope) => {
            setStoredSearchScope(nextScope)
            if (search.searchScope !== undefined || currentPage > 1) {
              void navSearch({ searchScope: undefined, page: undefined }, { replace: true })
            }
          }}
          searchNames={{ shared: !!activeLibrary, tags, categories, shelves: shelvesData?.data ?? [], authors: searchAuthors.data?.data }}
          onSearchFocus={() => setAuthorSuggestionsRequested(true)}
          searchContext={JSON.stringify(search)}
          searchError={activeLibrary ? catalogQuery.error : booksError}
          onSearchSubmit={submitSearch}
          onSearchClear={exitSearch}
          sortBy={sortBy}
          sortOrder={sortOrder}
          format={format}
          readStatus={readStatus}
          source={search.source ?? null}
          trash={trash}
          catalogMode={activeLibrary !== null}
          categoryScope={search.categoryScope}
          canSwitchCategoryScope={Boolean(categoryId
            && libraryCategoriesQuery.data?.data.some((category) => category.id === categoryId && !category.parentId)
            && libraryCategoriesQuery.data?.data.some((category) => category.parentId === categoryId))}
          onAddClick={canUpload || unifiedShelf ? (destination) => { setAddDestination(destination); setUploadOpen(true) } : undefined}
          serverUploadDisabled={!user || !userUploadAllowed}
          trashCount={hasLoadedTotal ? total : 0}
          bookSize={trash && !activeLibrary ? (hasLoadedTotal ? totalSize : undefined) : undefined}
          trashCapBytes={trash ? trashCapBytes : undefined}
          onEmptyTrash={!isGuest || (!activeLibrary && vaultCapable) ? () => setEmptyTrashOpen(true) : undefined}
          selectionActive={selectionActive}
          onToggleSelectMode={(!isGuest || (!activeLibrary && vaultCapable)) && (!activeLibrary || isLibraryManager) ? toggleSelectionMode : undefined}
          onOpenNavigation={() => setMobileNavOpen(true)}
          title={viewTitleLoading ? undefined : viewTitle}
          titleLoading={viewTitleLoading}
          defaultAddDestination={defaultAddDestination}
          bookCount={!isLibraryActivity && hasLoadedTotal ? total : undefined}
          onResetMetadataFilter={metadataFilter ? () => navSearch({ author: undefined, series: undefined }) : undefined}
          hideBookControls={isLibraryActivity}
        />


        {!isGuest && <NotificationDrawer anchorRef={notificationButtonRef} open={notificationsOpen} onClose={() => setNotificationsOpen(false)} />}

        {/* Flex column that grows to viewport height so the single-page
            "all books shown" footer lands at the bottom instead of trailing
            the grid mid-page; plain classes would defeat the hidden attribute. */}
        <div
          hidden={isLibraryActivity}
          className={isLibraryActivity ? undefined : 'flex min-h-0 flex-1 flex-col'}
        >
        {!trash && <LibraryContextBar search={search} navSearch={navSearch} onClear={clearActiveFilters} />}

        {(privateLibrariesFailed || visibleTaxonomyError || (prefsError && !prefsReady)) && !catalogGone && (
          <QueryErrorState
            className="py-4"
            isRetrying={(privateLibrariesFailed && librariesQuery.isFetching) || (activeLibrary
              ? libraryCategoriesQuery.isFetching || libraryTagsQuery.isFetching
              : !requestedLibraryId && (shelvesQuery.isFetching || tagsQuery.isFetching)) || prefsFetching}
            onRetry={() => Promise.all([
              ...(privateLibrariesFailed ? [librariesQuery.refetch()] : []),
              ...(activeLibrary ? [libraryCategoriesQuery.refetch(), libraryTagsQuery.refetch()] : []),
              ...(!requestedLibraryId ? [shelvesQuery.refetch(), tagsQuery.refetch()] : []),
              ...(!prefsReady ? [refetchPrefs()] : []),
            ])}
          />
        )}

        {!isGuest && !requestedLibraryId && readingGoalsEnabled && !trash && !query && !metadataFilter && !selectionActive && <ReadingGoalsCard />}
        {!isGuest && !requestedLibraryId && recentlyReadStyle !== 'off' && !trash && !query && !metadataFilter && !selectionActive && <RecentlyRead style={recentlyReadStyle as Exclude<RecentlyReadStyle, 'off'>} />}

        <div
          ref={containerRef}
          className={`min-h-0 flex-1 ${totalPages > 1 ? (selectionActive ? 'pb-32 sm:pb-36' : 'pb-20 sm:pb-24') : (selectionActive ? 'pb-20' : 'pb-6')}`}
        >
          {listLoading ? (
            <InitialLoading view={view} columns={columns} />
          ) : listError && rows.length === 0 && !catalogGone ? (
            <QueryErrorState isRetrying={listFetching} onRetry={() => void listRefetch()} />
          ) : libraryStale || catalogGone ? (
            /* A ?libraryId= for a library this reader can no longer see is
               reported where any other list problem is reported - inside the
               list, with the header, sidebar and paging still around it - rather
               than by replacing the page. The one thing worth saying out loud is
               why the list is empty, and how to get somewhere else. catalogGone
               is the same case arriving through the catalog instead of the
               list: the URL (or a not-yet-refreshed list cache) still names a
               library the server already refuses. */
            <div className="flex min-h-[60vh] flex-col items-center justify-center gap-3 text-center">
              <p className="text-sm text-stone-500 dark:text-stone-400">{_('library.libraryUnavailable')}</p>
              <button
                type="button"
                onClick={() => handleSwitchLibrary(null)}
                className="rounded-lg border border-stone-200 bg-white px-3.5 py-2 text-xs font-medium text-stone-600 transition-colors hover:bg-stone-50 dark:border-stone-700 dark:bg-stone-800 dark:text-stone-300"
              >
                {_('library.backToPrivate')}
              </button>
            </div>
          ) : isEmpty ? (
            trash
              ? <EmptyTrash />
              : hasActiveFilter
                ? <EmptyFilter onClear={clearActiveFilters} />
                : <EmptyLibrary canUpload={canUpload} isView={Boolean(shelfId || tagId)} />
          ) : activeLibrary ? (
            sharedTrash ? (
              view === 'list' ? (
                <BookGrid pageKey={gridPageKey} view="list" columns={columns} isTransitioning={isListPlaceholder}>
                  {catalogWorks.map((work, index) => (
                    <LibraryTrashWorkRow
                      key={work.id}
                      work={work}
                      autoCleanDays={activeLibrary.trashAutoCleanDays ?? 30}
                      selected={selection.has(catalogSelectionKey(work))}
                      selectionActive={selectionActive}
                      onToggleSelect={(_, shiftKey) => toggleSelect(catalogSelectionKey(work), index, shiftKey)}
                      onRestore={() => {
                        deselect(catalogSelectionKey(work))
                        void restoreLibraryBook.mutateAsync({ libraryId: activeLibrary.id, libraryBookId: work.id, title: work.title }).catch(() => undefined)
                      }}
                      onPermanentDelete={() => setLibraryPermanentTarget(work)}
                    />
                  ))}
                </BookGrid>
              ) : (
                <BookGrid pageKey={gridPageKey} view={view} columns={columns} isTransitioning={isListPlaceholder}>
                  {catalogWorks.map((work, index) => (
                    <LibraryTrashWorkCard
                      key={work.id}
                      work={work}
                      autoCleanDays={activeLibrary.trashAutoCleanDays ?? 30}
                      selected={selection.has(catalogSelectionKey(work))}
                      selectionActive={selectionActive}
                      onToggleSelect={(_, shiftKey) => toggleSelect(catalogSelectionKey(work), index, shiftKey)}
                      onRestore={() => {
                        deselect(catalogSelectionKey(work))
                        void restoreLibraryBook.mutateAsync({ libraryId: activeLibrary.id, libraryBookId: work.id, title: work.title }).catch(() => undefined)
                      }}
                      onPermanentDelete={() => setLibraryPermanentTarget(work)}
                    />
                  ))}
                </BookGrid>
              )
            ) : view === 'list' ? (
              /* List view draws rows, not cards: the same data, the same
                 selection and the same drag rules, only the row chrome differs
                 the way a private list row differs from a private card. */
              <BookGrid pageKey={gridPageKey} view="list" columns={columns} isTransitioning={isListPlaceholder}>
                {catalogWorks.map((work, index) => (
                  <CatalogListRow
                    key={work.id}
                    work={work}
                    canManage={isLibraryManager}
                    canCollect={libraryRelation !== 'guest'}
                    selected={selection.has(catalogSelectionKey(work))}
                    selectionActive={selectionActive}
                    selection={selection}
                    dragJustEndedRef={dragJustEndedRef}
                    onToggleSelect={(_, shiftKey) => toggleSelect(catalogSelectionKey(work), index, shiftKey)}
                    onShowDetails={setWorkDetail}
                  />
                ))}
              </BookGrid>
            ) : (
              /* Same container, same card, same view switch and same drag rules as
                 the private list; only the row's data differs, because a catalog
                 row is a work with its versions rather than one book. */
              <BookGrid pageKey={gridPageKey} view={view} columns={columns} isTransitioning={isListPlaceholder}>
                {catalogWorks.map((work, index) => (
                  <DraggableWorkCard
                    key={work.id}
                    work={work}
                    canManage={isLibraryManager}
                    canCollect={libraryRelation !== 'guest'}
                    gridCardFields={gridCardFields}
                    selected={selection.has(catalogSelectionKey(work))}
                    selectionActive={selectionActive}
                    selection={selection}
                    dragJustEndedRef={dragJustEndedRef}
                    onToggleSelect={(_, shiftKey) => toggleSelect(catalogSelectionKey(work), index, shiftKey)}
                    onShowDetails={setWorkDetail}
                  />
                ))}
              </BookGrid>
            )
          ) : view === 'grid' ? (
            <BookGrid pageKey={gridPageKey} view="grid" columns={columns} isTransitioning={isListPlaceholder}>
              {allBooks.map((book, index) => {
                if (trash) {
                  return (
                    <div
                      key={catalogSelectionKey(book)}
                      className="rounded-xl"
                    >
                      <BookCard
                        book={book}
                        selected={selection.has(catalogSelectionKey(book))}
                        selectionActive={selectionActive}
                        gridCardFields={['title', 'author']}
                        onToggleSelect={isRowReadOnly(book) ? undefined : (_, shiftKey) => toggleSelect(catalogSelectionKey(book), index, shiftKey)}
                        onRestore={(b) => {
                          deselect(catalogSelectionKey(b))
                          void restoreBook.mutateAsync({ id: b.id, title: b.title, ref: b.ref, ...(isDeviceBook(b.ref) ? { expectedVersion: b.clientVersion } : {}) }).catch(() => undefined)
                        }}
                        onPermanentDelete={setPermanentDeleteTarget}
                      />
                    </div>
                  )
                }
                return (
                  <DraggableBookCard key={catalogSelectionKey(book)} book={book} selection={selection} selectionActive={selectionActive} disabled={isRowReadOnly(book)}>
                    <Link
                      {...catalogBookTarget(book)}
                      onPointerEnter={() => warmReaderEntry(queryClient, { bookId: book.id, isLocal: isDeviceBook(book.ref), prefetch: false })}
                      onPointerLeave={cancelHoverReaderWarmup}
                      onClick={(e) => {
                        // dnd-kit does not suppress the click after a drag;
                        // the flag is set by handleDragEnd and cleared on the
                        // next macrotask, so this runs only for genuine clicks.
                        if (dragJustEndedRef.current) {
                          e.preventDefault()
                          return
                        }
                        if (!isRowReadOnly(book) && selectionActive) {
                          e.preventDefault()
                          toggleSelect(catalogSelectionKey(book), index, e.shiftKey)
                          return
                        }
                        if (!isRowReadOnly(book) && (e.ctrlKey || e.metaKey || e.shiftKey)) {
                          e.preventDefault()
                          toggleSelect(catalogSelectionKey(book), index, e.shiftKey)
                          return
                        }
                        warmReaderEntry(queryClient, { bookId: book.id, isLocal: isDeviceBook(book.ref) })
                      }}
                      className="block rounded-xl"
                    >
                      <BookCard
                        book={book}
                        selected={selection.has(catalogSelectionKey(book))}
                        selectionActive={selectionActive}
                        gridCardFields={gridCardFields}
                        onToggleSelect={isRowReadOnly(book) ? undefined : (_, shiftKey) => toggleSelect(catalogSelectionKey(book), index, shiftKey)}
                        readOnly={isRowReadOnly(book)}
                        onDelete={isRowReadOnly(book) ? undefined : setDeleteTarget}
                        onPublish={canPublishBook(book) ? setPublishTarget : undefined}
                        onUploadToServer={canUploadToServerBook(book) ? setUploadToServerTarget : undefined}
                        onFork={isGuest ? undefined : setForkTarget}
                        onShowDetails={setDetailTarget}
                      />
                    </Link>
                  </DraggableBookCard>
                )
              })}
            </BookGrid>
          ) : (
            <BookGrid pageKey={gridPageKey} view="list" columns={columns} isTransitioning={isListPlaceholder}>
              {allBooks.map((book, index) => {
                if (trash) {
                  return (
                    <TrashListRow
                      key={catalogSelectionKey(book)}
                      book={book}
                      selected={selection.has(catalogSelectionKey(book))}
                      selectionActive={selectionActive}
                      onToggleSelect={(_, shiftKey) => toggleSelect(catalogSelectionKey(book), index, shiftKey)}
                      onRestore={(b) => {
                        deselect(catalogSelectionKey(b))
                        void restoreBook.mutateAsync({ id: b.id, title: b.title, ref: b.ref, ...(isDeviceBook(b.ref) ? { expectedVersion: b.clientVersion } : {}) }).catch(() => undefined)
                      }}
                      onPermanentDelete={setPermanentDeleteTarget}
                    />
                  )
                }
                return (
                  <ListItemWrapper
                    key={catalogSelectionKey(book)}
                    book={book}
                    selection={selection}
                    selectionActive={selectionActive}
                    dragJustEndedRef={dragJustEndedRef}
                    onToggleSelect={(_, shiftKey) => toggleSelect(catalogSelectionKey(book), index, shiftKey)}
                    readOnly={isRowReadOnly(book)}
                    onDelete={isRowReadOnly(book) ? undefined : setDeleteTarget}
                    onPublish={canPublishBook(book) ? setPublishTarget : undefined}
                    onUploadToServer={canUploadToServerBook(book) ? setUploadToServerTarget : undefined}
                    onFork={isGuest ? undefined : setForkTarget}
                    onShowDetails={setDetailTarget}
                  />
                )
              })}
            </BookGrid>
          )}
        </div>

        {!listError && (totalPages > 1 ? total > 0 : !listLoading && hasLoadedTotal) && (
          <LibraryPagination
            currentPage={currentPage}
            totalPages={totalPages}
            totalBooks={total}
            onPageChange={goToPage}
            onPrefetchPage={prefetchPage}
            selectionActive={selectionActive}
          />
        )}
        </div>
        </>)}
      </main>

      {/* Shared selections contain work ids; private selections contain version ids.
          The shared trash is owner-only (see the trash guard above), so its
          batch bar only offers restore/permanent-delete. */}
      {(!isGuest || (!activeLibrary && vaultCapable)) && !isLibraryActivity && (!activeLibrary || isLibraryManager) && selection.size > 0 && (
        <SelectionBar
          selectedKeys={Array.from(selection)}
          onClear={clearSelection}
          onComplete={completeBatchAction}
          onRetainSelection={(keys) => { setSelection(new Set(keys)); lastSelectIndexRef.current = null }}
          trash={trash}
          trashEnabled={trashEnabled}
          elevated={totalPages > 1}
          libraryId={activeLibrary?.id}
          taxonomyLibraryId={taxonomyLibraryId ?? undefined}
        />
      )}

      {/* The dialogs that make a shared library reversible from the UI instead
          of only through the API. Creating moved to the settings library list. */}
      {joinTarget && (
        <JoinLibraryDialog
          open
          libraryId={joinTarget.id}
          needsPassword={joinTarget.visibility === 'password'}
          onClose={() => setJoinTarget(null)}
        />
      )}

      {discoveryOpen && (
        <LibraryDiscoveryDialog
          open
          onClose={() => setDiscoveryOpen(false)}
          onSelectLibrary={(id) => {
            void handleSwitchLibrary(id)
            setDiscoveryOpen(false)
          }}
          onJoinWithPassword={(lib) => {
            setJoinTarget(lib)
          }}
        />
      )}

      {manageTarget && (
        <LibraryManageDialog
          library={manageTarget}
          isOwner={manageRelation === 'owner'}
          onClose={() => setManageTarget(null)}
        />
      )}

      {/* One upload window, pointed at whichever library is in context. */}
      {(canUpload || unifiedShelf) && (activeLibrary ? (
        <CatalogUploadSheet
          open={uploadOpen}
          libraryId={activeLibrary.id}
          categoryId={categoryId === 'none' ? null : categoryId}
          onClose={() => setUploadOpen(false)}
        />
      ) : (
        <UploadSheet
          open={uploadOpen}
          onClose={() => { setUploadOpen(false); setAddDestination(undefined) }}
          initialSource={addDestination ?? (defaultAddDestination === 'local' ? 'local' : 'server')}
          serverUploadDisabled={!user || !userUploadAllowed}
          shelfId={shelfId && shelfId !== 'none' ? shelfId : undefined}
          categoryId={categoryId && categoryId !== 'none' ? categoryId : undefined}
          shelfName={categoryId && categoryId !== 'none' ? categoryPath(categories, categoryId).map((category) => category.name).join(' / ') : undefined}
          isCategory={Boolean(categoryId && categoryId !== 'none')}
          tagId={tagId ?? undefined}
        />
      ))}

      <BookDetailDialog
        book={detailTarget && (revealHidden || !detailTarget.effectiveHidden) ? detailTarget : null}
        work={activeLibrary && (workDetail || activityWorkQuery.data?.data) ? {
          // Live row from the catalog query, not the click-time snapshot: menu
          // toggles and version uploads invalidate the catalog, and the open
          // dialog must follow without closing and reopening.
          work: catalogWorks.find((w) => w.id === workDetail?.id) ?? workDetail ?? activityWorkQuery.data!.data,
          library: activeLibrary,
          canManage: isLibraryManager,
          canCollect: libraryRelation !== 'guest',
          canContribute,
        } : null}
        // Device books stay editable for vault-capable guests; the guest
        // lock only covers account-owned server books.
        readOnly={isGuest && !isDeviceBook(detailTarget?.ref)}
        onClose={() => {
          setDetailTarget(null)
          setWorkDetail(null)
          setActivityWorkTargetId(null)
        }}
        onPublish={canPublishDetail ? (book) => {
          setDetailTarget(null)
          setPublishTarget(book)
        } : undefined}
        onDelete={(b) => {
          setDetailTarget(null)
          setDeleteTarget(b)
        }}
      />

      {uploadToServerTarget && user && (
        <ConfirmDialog
          icon={
            <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <path d="M12 13v8" />
              <path d="M4 14.899A7 7 0 1 1 15.71 8h1.79a4.5 4.5 0 0 1 2.5 8.242" />
              <path d="m8 17 4-4 4 4" />
            </svg>
          }
          title={_('library.uploadToServerTitle')}
          message={_('library.uploadToServerConfirm', { title: uploadToServerTarget.title })}
          confirmLabel={_('library.uploadToServer')}
          submittingLabel={_('library.uploading')}
          submittingIcon={<CacheProgressRing progress={uploadToServerProgress} size={14} />}
          confirmVariant="primary"
          confirmDisabled={uploadingToServer}
          onClose={() => { if (!uploadingToServer) setUploadToServerTarget(null) }}
          onConfirm={async () => {
            const target = uploadToServerTarget
            if (!target.ref) {
              setUploadToServerTarget(null)
              return
            }
            setUploadingToServer(true)
            setUploadToServerProgress(5)
            try {
              await uploadLocalBookToServer(target.ref, {
                accountId: user.id,
                onProgress: (percent) => setUploadToServerProgress(Math.max(5, percent)),
              })
              setUploadToServerTarget(null)
              notify.success(_('library.uploadToServerSuccess'))
            } catch (error) {
              if (error instanceof LocalLibraryError && error.category === 'pending-reading') {
                notify.error(_('library.uploadToServerPendingTimer'))
              } else if (error instanceof ApiError && error.code === ErrorCode.BOOK_DUPLICATE) {
                setUploadToServerTarget(null)
                setDuplicateCleanupTarget(target)
              } else {
                notify.error(getUserErrorNotification(error, 'library.uploadToServerFailed'))
              }
            } finally {
              setUploadingToServer(false)
              setUploadToServerProgress(0)
            }
          }}
        />
      )}

      {duplicateCleanupTarget && (
        <ConfirmDialog
          title={_('library.duplicateLocalDeleteTitle')}
          message={_('library.duplicateLocalDeleteConfirm', { title: duplicateCleanupTarget.title })}
          confirmLabel={_('library.duplicateLocalDeleteConfirmBtn')}
          confirmVariant="danger"
          onClose={() => setDuplicateCleanupTarget(null)}
          onConfirm={async () => {
            const target = duplicateCleanupTarget
            if (target.ref) {
              await localLibraryRepository.removeBook(target.ref, true)
              await Promise.all([
                queryClient.invalidateQueries({ queryKey: ['local-catalog'] }),
                queryClient.invalidateQueries({ queryKey: ['books'] }),
                queryClient.invalidateQueries({ queryKey: ['reading-records'] }),
                queryClient.invalidateQueries({ queryKey: ['archive'] }),
              ])
            }
            setDuplicateCleanupTarget(null)
            notify.success(_('library.duplicateLocalDeleteSuccess'))
          }}
        />
      )}

      {publishTarget && (
        <PublishBookDialog
          book={publishTarget}
          libraries={libraries}
          onClose={() => setPublishTarget(null)}
          onOpenLibrary={(libraryId) => {
            setPublishTarget(null)
            handleSwitchLibrary(libraryId)
          }}
        />
      )}

      {forkTarget && (
        <ConfirmDialog
          icon={
            <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <circle cx="12" cy="18" r="3" />
              <circle cx="6" cy="6" r="3" />
              <circle cx="18" cy="6" r="3" />
              <path d="M18 9v2c0 .6-.4 1-1 1H7c-.6 0-1-.4-1-1V9" />
              <path d="M12 12v3" />
            </svg>
          }
          title={_('library.forkLocalTitle')}
          message={_('library.forkLocalConfirm')}
          warning={_('library.forkLocalWarning')}
          confirmLabel={_('library.forkLocalConfirmBtn')}
          confirmVariant="primary"
          confirmDisabled={forkBook.isPending}
          onClose={() => setForkTarget(null)}
          onConfirm={() => {
            const target = forkTarget
            setForkTarget(null)
            forkBook.mutate({ bookId: target.id }, {
              onSuccess: () => notify.success(_('library.forkLocalSuccess')),
              onError: (err) => notify.error(getUserErrorNotification(err, 'library.forkLocalFailed')),
            })
          }}
        />
      )}

      {deleteTarget && (() => {
        const isCollected = Boolean(deleteTarget.source)
        if (isCollected) {
          const title = deleteTarget.title ?? ''
          return (
            <ConfirmDialog
              title={_('library.removeFromLibrary')}
              message={
                <div>
                  <div>
                    {title.startsWith('《')
                      ? _('library.removeConfirmBare', { title })
                      : _('library.removeConfirm', { title })}
                  </div>
                  <ClearBookDataOption checked={clearUserDataOnRemove} onChange={setClearUserDataOnRemove} />
                </div>
              }
              confirmLabel={_('library.removeFromLibrary')}
              confirmVariant="danger"
              onClose={() => setDeleteTarget(null)}
              onConfirm={() => {
                const target = deleteTarget
                setDeleteTarget(null)
                void deleteBook.mutateAsync({
                  id: target.id,
                  title: target.title,
                  isCollected: true,
                  deleteUserData: clearUserDataOnRemove,
                  ref: target.ref,
                }).catch(() => undefined)
              }}
            />
          )
        }
        return (
        <ConfirmDialog
          title={trashEnabled ? _('library.deleteBook') : _('library.permanentDelete')}
          message={
            <div>
              {trashEnabled ? (
                (deleteTarget.title ?? '').startsWith('《')
                  ? _('library.deleteConfirmBare', { title: deleteTarget.title ?? '' })
                  : _('library.deleteConfirm', { title: deleteTarget.title ?? '' })
              ) : (
                <>
                  {_('library.permanentDeleteConfirm')}
                  <span className="mt-1 block truncate text-stone-700 dark:text-stone-200">{deleteTarget.title ?? ''}</span>
                </>
              )}
              <ClearBookDataOption checked={clearUserDataOnRemove} onChange={setClearUserDataOnRemove} deferred={trashEnabled} />
            </div>
          }
          confirmLabel={trashEnabled ? _('library.delete') : _('library.permanentDelete')}
          confirmVariant="danger"
          warning={
            trashEnabled && trashCapBytes && deleteTarget.size !== null && deleteTarget.size > trashCapBytes
              ? _('library.trashCapImmediate', { size: formatBytes(deleteTarget.size), cap: formatBytes(trashCapBytes) })
              : undefined
          }
          onClose={() => setDeleteTarget(null)}
          onConfirm={() => {
            const target = deleteTarget
            setDeleteTarget(null)
            void deleteBook.mutateAsync({ id: target.id, title: target.title, isCollected: false, deleteUserData: clearUserDataOnRemove, ref: target.ref }).catch(() => undefined)
          }}
        />
        )
      })()}

      {permanentDeleteTarget && (
        <ConfirmDialog
          title={_('library.permanentDelete')}
          message={
            <>
              {_('library.permanentDeleteConfirm')}
              <span className="mt-1 block truncate text-stone-700 dark:text-stone-200">{permanentDeleteTarget.title ?? ''}</span>
            </>
          }
          confirmLabel={_('library.permanentDelete')}
          confirmVariant="danger"
          onClose={() => setPermanentDeleteTarget(null)}
          onConfirm={() => {
            const target = permanentDeleteTarget
            setPermanentDeleteTarget(null)
            deselect(catalogSelectionKey(target))
            void permanentDeleteBook.mutateAsync({ id: target.id, title: target.title, ref: target.ref, ...(isDeviceBook(target.ref) ? { expectedVersion: target.clientVersion } : {}) }).catch(() => undefined)
          }}
        />
      )}

      {emptyTrashOpen && (
        <ConfirmDialog
          title={_('library.emptyTrash')}
          message={
            <>
              {_('library.emptyTrashConfirm')}
              {!activeLibrary && totalSize > 0 && (
                <span className="mt-1 block text-stone-700 dark:text-stone-200">
                  {_('library.emptyTrashFrees', { size: formatBytes(totalSize) })}
                </span>
              )}
            </>
          }
          confirmLabel={_('library.emptyTrash')}
          confirmVariant="danger"
          onClose={() => setEmptyTrashOpen(false)}
          onConfirm={() => {
            setEmptyTrashOpen(false)
            if (activeLibrary) {
              void emptyLibraryTrash.mutateAsync({ libraryId: activeLibrary.id }).catch(() => undefined)
            } else {
              void emptyTrash.mutateAsync().catch(() => undefined)
            }
          }}
        />
      )}

      {libraryPermanentTarget && (
        <ConfirmDialog
          title={_('library.permanentDelete')}
          message={
            <>
              {_('library.permanentDeleteConfirm')}
              <span className="mt-1 block truncate text-stone-700 dark:text-stone-200">{libraryPermanentTarget.title}</span>
            </>
          }
          confirmLabel={_('library.permanentDelete')}
          confirmVariant="danger"
          onClose={() => setLibraryPermanentTarget(null)}
          onConfirm={() => {
            const target = libraryPermanentTarget
            setLibraryPermanentTarget(null)
            if (!activeLibrary) return
            deselect(catalogSelectionKey(target))
            void permanentDeleteLibraryBook.mutateAsync({ libraryId: activeLibrary.id, libraryBookId: target.id, title: target.title }).catch(() => undefined)
          }}
        />
      )}
      </div>

      {/* The DragOverlay mounts only during book drags: dnd-kit auto-detects
          useDragOverlay from its rect, and a mounted (even empty) overlay would
          freeze the dragged shelf row in place instead of letting it follow
          the pointer for the native drag feel. */}
      {dragBookIds !== null && (
        <DragOverlay modifiers={[snapCenterToCursor, restrictToWindowEdges]}>
          <BookDragPreview bookIds={dragBookIds} rows={previewRows} />
        </DragOverlay>
      )}    </DndContext>
  )
}

function BookDragPreview({ bookIds, rows }: { bookIds: string[]; rows: BookRow[] }) {
  const first = rows.find((r) => catalogSelectionKey(r) === bookIds[0] || r.id === bookIds[0])
  if (!first) return null
  const count = bookIds.length
  // The DragOverlay wrapper is sized to the measuring node and centered on the
  // cursor (official snapCenterToCursor); flex-centering the preview inside it
  // puts the cursor exactly at the preview's center. shrink-0 keeps the cover
  // at its own size when the measuring node is small (list-view cover thumb).
  return (
    <div className="flex h-full w-full items-center justify-center">
      <div className={`relative w-24 shrink-0 overflow-hidden ${BOOK_COVER_RADIUS} shadow-xl shadow-stone-900/20 ring-1 ring-stone-900/10 dark:ring-white/10`}>
        <BookCover book={rowCover(first)} coverSrc={first.coverSrc} size="md" />
        {count > 1 && (
          <span className="absolute right-1 top-1 rounded-full bg-stone-900/90 px-1.5 py-0.5 text-[10px] font-semibold text-white">
            {count}
          </span>
        )}
      </div>
    </div>
  )
}

function DraggableBookCard({
  book,
  selection,
  selectionActive,
  disabled = false,
  children,
}: {
  book: ClientLibraryBookView
  selection: Set<string>
  selectionActive: boolean
  disabled?: boolean
  children: ReactNode
}) {
  // Dragging a selected card in selection mode carries the whole selection.
  const selectionKey = catalogSelectionKey(book)
  const bookIds = selectionActive && selection.has(selectionKey) ? Array.from(selection) : [selectionKey]
  const { attributes, listeners, setNodeRef, isDragging } = useDraggable({
    id: `book:${selectionKey}`,
    data: { bookIds } satisfies BookDragPayload,
    disabled,
  })
  return (
    <div
      ref={setNodeRef}
      {...attributes}
      {...listeners}
      className={isDragging ? 'rounded-xl opacity-60' : 'rounded-xl'}
    >
      {children}
    </div>
  )
}

/**
 * A shared library's row can be dragged onto a category row or the uncategorized
 * entry. Private books use the same handlers for their own shelf and category
 * rows. Tag rows are not drop targets in either library.
 */
function DraggableWorkCard({
  work, canManage, canCollect, gridCardFields,
  selected, selectionActive, selection, dragJustEndedRef, onToggleSelect, onShowDetails,
}: {
  work: CatalogBook
  canManage: boolean
  canCollect: boolean
  gridCardFields?: Parameters<typeof BookCard>[0]['gridCardFields']
  selected: boolean
  selectionActive: boolean
  selection: Set<string>
  dragJustEndedRef: React.MutableRefObject<boolean>
  onToggleSelect: (id: string, shiftKey?: boolean) => void
  onShowDetails: (work: CatalogBook) => void
}) {
  const warmReader = useWarmReaderEntry()
  // A selected card dragged in selection mode carries the whole selection,
  // the same rule a private card follows; a lone card carries only itself.
  const selectionKey = catalogSelectionKey(work)
  const workIds = selectionActive && selected ? Array.from(selection) : [selectionKey]
  const { attributes, listeners, setNodeRef, isDragging } = useDraggable({
    id: `book:${selectionKey}`,
    data: { bookIds: workIds } satisfies BookDragPayload,
    disabled: !canManage,
  })
  // A plain click reads the work's first version, the way a private card
  // reads its book; without a version there is no reader target to link to.
  const firstVersionId = work.versions[0]?.bookVersionId
  const card = (
    <CatalogCard
      book={work}
      canManage={canManage}
      canCollect={canCollect}
      gridCardFields={gridCardFields}
      selected={selected}
      selectionActive={selectionActive}
      onToggleSelect={onToggleSelect}
      onShowDetails={onShowDetails}
    />
  )
  return (
    <div
      ref={setNodeRef}
      {...attributes}
      {...listeners}
      className={isDragging ? 'rounded-xl opacity-60' : 'rounded-xl'}
      onClick={(e) => {
        // dnd-kit does not suppress the click after a drag; the flag is set by
        // handleDragEnd and cleared on the next macrotask.
        if (dragJustEndedRef.current) {
          e.preventDefault()
          return
        }
        if (selectionActive || e.ctrlKey || e.metaKey || e.shiftKey) {
          e.preventDefault()
          onToggleSelect(work.id, e.shiftKey)
        }
      }}
    >
      {firstVersionId ? (
        <Link
          to="/books/$id"
          params={{ id: firstVersionId }}
          onPointerEnter={() => warmReader({ bookId: firstVersionId, isLocal: false, prefetch: false })}
          onPointerLeave={cancelHoverReaderWarmup}
          onClick={(e) => {
            if (dragJustEndedRef.current) {
              e.preventDefault()
              return
            }
            if (selectionActive) {
              e.preventDefault()
              onToggleSelect(work.id, e.shiftKey)
              return
            }
            if (e.ctrlKey || e.metaKey || e.shiftKey) {
              e.preventDefault()
              onToggleSelect(work.id, e.shiftKey)
              return
            }
            if (work.hidden || work.versions[0]?.status === 'unlisted') {
              // Managers keep reading hidden works like delisted ones; only
              // ordinary readers fall through to the detail dialog.
              if (!canManage) {
                e.preventDefault()
                onShowDetails(work)
                return
              }
            }
            warmReader({ bookId: firstVersionId, isLocal: false })
          }}
          className="block rounded-xl"
        >
          {card}
        </Link>
      ) : (
        card
      )}
    </div>
  )
}

function InitialLoading({ view, columns }: { view: 'grid' | 'list'; columns: number }) {
  const coverDisplayMode = useUiStore(selectCoverDisplayMode)
  if (view === 'list') {
    return (
      <div className="flex flex-col divide-y divide-stone-100 py-2 dark:divide-stone-800">
        {Array.from({ length: 8 }).map((_, i) => (
          <div key={i} className="flex animate-pulse items-center gap-3 py-3 px-2">
            <div className="h-14 w-10 shrink-0 rounded bg-stone-200/70 dark:bg-stone-800/70" />
            <div className="flex-1 space-y-2">
              <div className="h-4 w-1/3 rounded bg-stone-200/70 dark:bg-stone-800/70" />
              <div className="h-3 w-1/4 rounded bg-stone-100 dark:bg-stone-800/40" />
            </div>
          </div>
        ))}
      </div>
    )
  }

  const count = Math.max(columns * 2, 8)
  return (
    <div
      className="grid gap-4 py-2"
      style={{
        gridTemplateColumns: `repeat(${columns}, minmax(0, 1fr))`,
      }}
    >
      {Array.from({ length: count }).map((_, i) => (
        <div key={i} className="flex animate-pulse flex-col gap-2 rounded-xl p-1">
          <div className={cn('w-full rounded-lg bg-stone-200/70 dark:bg-stone-800/70', coverDisplayMode === '3:4' ? 'aspect-[3/4]' : 'aspect-[2/3]')} />
          <div className="h-3.5 w-3/4 rounded bg-stone-200/70 dark:bg-stone-800/70" />
          <div className="h-3 w-1/2 rounded bg-stone-100 dark:bg-stone-800/40" />
        </div>
      ))}
    </div>
  )
}

function EmptyTrash() {
  const _ = useTranslation()
  return (
    <div className="flex min-h-[60vh] flex-col items-center justify-center gap-3 text-center">
      <div className="mb-1 flex h-16 w-16 items-center justify-center rounded-2xl border border-stone-200/80 bg-white shadow-xs dark:border-stone-800 dark:bg-stone-900">
        <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round" className="text-stone-400 dark:text-stone-500">
          <path d="M3 6h18M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2m3 0v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6h14z" />
        </svg>
      </div>
      <p className="font-serif text-lg font-medium text-stone-700 dark:text-stone-200">{_('library.trashEmpty')}</p>
      <p className="text-sm text-stone-400 dark:text-stone-500">{_('library.trashEmptyHint')}</p>
    </div>
  )
}

function TrashListRow({ book, selected, selectionActive, onToggleSelect, onRestore, onPermanentDelete }: {
  book: ClientLibraryBookView
  selected: boolean
  selectionActive: boolean
  onToggleSelect: (id: string, shiftKey?: boolean) => void
  onRestore: (b: ClientLibraryBookView) => void
  onPermanentDelete: (b: ClientLibraryBookView) => void
}) {
  const _ = useTranslation()

  function handleRowClick(e: React.MouseEvent) {
    // Trash rows have no destination: plain clicks only select in selection mode
    if (selectionActive || e.ctrlKey || e.metaKey || e.shiftKey) {
      onToggleSelect(book.id, e.shiftKey)
    }
  }

  return (
    <div
      onClick={handleRowClick}
      className={`group flex items-center gap-3.5 rounded-xl px-3 py-2.5 select-none transition-all hover:bg-white hover:shadow-sm dark:hover:bg-stone-900 ${selectionActive ? 'cursor-pointer' : ''} ${selected ? 'bg-white shadow-sm ring-1 ring-stone-200 dark:bg-stone-900 dark:ring-stone-700' : ''}`}
    >
      <div className="shrink-0 opacity-80 grayscale-[60%]">
        <BookCover book={book} size="sm" />
      </div>
      <div className="min-w-0 flex-1">
        <div className="truncate font-serif text-sm font-medium text-stone-900 dark:text-stone-100">
          {book.title}
        </div>
        <div className="mt-1 flex items-center gap-2">
          {book.author && (
            <span className="truncate text-xs text-stone-500 dark:text-stone-400">{formatAuthorList(book.authors, book.author)}</span>
          )}
          <TrashInfo book={book} className="shrink-0" />
        </div>
      </div>
      {!selectionActive && isDeviceBook(book.ref) && <DeviceBookIndicator />}
      <span className="shrink-0 rounded border border-stone-200/80 px-1.5 py-0.5 text-[10px] font-medium uppercase tracking-wider text-stone-400 dark:border-stone-700 dark:text-stone-500">
        {book.format}
      </span>
      {selectionActive ? (
        <SelectionCheck selected={selected} />
      ) : (
        <div className="flex shrink-0 items-center gap-1 opacity-100 transition-opacity md:opacity-0 md:group-hover:opacity-100">
          <button
            type="button"
            aria-label={_('library.restore')}
            title={_('library.restore')}
            onClick={(e) => {
              e.preventDefault()
              e.stopPropagation()
              onRestore(book)
            }}
            className="inline-flex h-7 w-7 items-center justify-center rounded-lg text-stone-400 transition-colors hover:bg-emerald-50 hover:text-emerald-600 dark:hover:bg-emerald-950/40 dark:hover:text-emerald-400"
          >
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <path d="M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8" />
              <path d="M3 3v5h5" />
            </svg>
          </button>
          <button
            type="button"
            aria-label={_('library.permanentDelete')}
            title={_('library.permanentDelete')}
            onClick={(e) => {
              e.preventDefault()
              e.stopPropagation()
              onPermanentDelete(book)
            }}
            className="inline-flex h-7 w-7 items-center justify-center rounded-lg text-stone-400 transition-colors hover:bg-red-50 hover:text-red-600 dark:hover:bg-red-950/40 dark:hover:text-red-400"
          >
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <path d="M3 6h18M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2m3 0v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6h14z" />
              <path d="M10 11v6M14 11v6" />
            </svg>
          </button>
        </div>
      )}
    </div>
  )
}

function LibraryTrashWorkCard({ work, autoCleanDays, selected, selectionActive, onToggleSelect, onRestore, onPermanentDelete }: {
  work: CatalogBook
  autoCleanDays: number
  selected: boolean
  selectionActive: boolean
  onToggleSelect: (id: string, shiftKey?: boolean) => void
  onRestore: () => void
  onPermanentDelete: (work: CatalogBook) => void
}) {
  return (
    <BookCardShell
      row={catalogWorkRow(work)}
      gridCardFields={['title', 'author']}
      selected={selected}
      selectionActive={selectionActive}
      onToggleSelect={onToggleSelect}
      trashCard
      onRestore={onRestore}
      onPermanentDelete={() => onPermanentDelete(work)}
      coverOverlay={(
        <div className="pointer-events-none absolute right-1.5 top-1.5 z-10">
          <TrashInfo book={work} variant="pill" autoCleanDays={autoCleanDays} />
        </div>
      )}
    />
  )
}
/**
 * A trashed shared work in list view, mirroring TrashListRow: small cover,
 * title, author + retention badge, format/version badge, and the same hover
 * restore/permanent-delete icon buttons.
 */
function LibraryTrashWorkRow({ work, autoCleanDays, selected, selectionActive, onToggleSelect, onRestore, onPermanentDelete }: {
  work: CatalogBook
  autoCleanDays: number
  selected: boolean
  selectionActive: boolean
  onToggleSelect: (id: string, shiftKey?: boolean) => void
  onRestore: () => void
  onPermanentDelete: (work: CatalogBook) => void
}) {
  const _ = useTranslation()
  const row = catalogWorkRow(work)
  const versionCount = work.versions.length

  function handleRowClick(e: React.MouseEvent) {
    // Trash rows have no destination: plain clicks only select in selection mode
    if (selectionActive || e.ctrlKey || e.metaKey || e.shiftKey) {
      onToggleSelect(work.id, e.shiftKey)
    }
  }

  return (
    <div
      onClick={handleRowClick}
      className={`group flex items-center gap-3.5 rounded-xl px-3 py-2.5 select-none transition-all hover:bg-white hover:shadow-sm dark:hover:bg-stone-900 ${selectionActive ? 'cursor-pointer' : ''} ${selected ? 'bg-white shadow-sm ring-1 ring-stone-200 dark:bg-stone-900 dark:ring-stone-700' : ''}`}
    >
      <div className="shrink-0 opacity-80 grayscale-[60%]">
        <BookCover book={rowCover(row)} coverSrc={row.coverSrc} size="sm" />
      </div>
      <div className="min-w-0 flex-1">
        <div className="truncate font-serif text-sm font-medium text-stone-900 dark:text-stone-100">
          {work.title}
        </div>
        <div className="mt-1 flex items-center gap-2">
          {work.author && (
            <span className="truncate text-xs text-stone-500 dark:text-stone-400">{formatAuthorList(work.authors, work.author)}</span>
          )}
          <TrashInfo book={work} className="shrink-0" autoCleanDays={autoCleanDays} />
        </div>
      </div>
      <span className="shrink-0 rounded border border-stone-200/80 px-1.5 py-0.5 text-[10px] font-medium uppercase tracking-wider text-stone-400 dark:border-stone-700 dark:text-stone-500">
        {versionCount > 1 ? _('library.versionCount', { count: versionCount }) : (work.versions[0]?.format ?? '')}
      </span>
      {selectionActive ? (
        <SelectionCheck selected={selected} />
      ) : (
        <div className="flex shrink-0 items-center gap-1 opacity-100 transition-opacity md:opacity-0 md:group-hover:opacity-100">
          <button
            type="button"
            aria-label={_('library.restore')}
            title={_('library.restore')}
            onClick={(e) => {
              e.preventDefault()
              e.stopPropagation()
              onRestore()
            }}
            className="inline-flex h-7 w-7 items-center justify-center rounded-lg text-stone-400 transition-colors hover:bg-emerald-50 hover:text-emerald-600 dark:hover:bg-emerald-950/40 dark:hover:text-emerald-400"
          >
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <path d="M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8" />
              <path d="M3 3v5h5" />
            </svg>
          </button>
          <button
            type="button"
            aria-label={_('library.permanentDelete')}
            title={_('library.permanentDelete')}
            onClick={(e) => {
              e.preventDefault()
              e.stopPropagation()
              onPermanentDelete(work)
            }}
            className="inline-flex h-7 w-7 items-center justify-center rounded-lg text-stone-400 transition-colors hover:bg-red-50 hover:text-red-600 dark:hover:bg-red-950/40 dark:hover:text-red-400"
          >
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <path d="M3 6h18M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2V6h14z" />
              <path d="M10 11v6M14 11v6" />
            </svg>
          </button>
        </div>
      )}
    </div>
  )
}

function useGlobalDragToggle(setOpen: (open: boolean) => void) {
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null)
  useEffect(() => {
    // Chrome fires a cleanup dragleave after a completed drop; only a leave
    // while the drag session is still in flight may auto-close the sheet.
    let dragging = false
    const cancelClose = () => {
      if (timer.current) {
        clearTimeout(timer.current)
        timer.current = null
      }
    }
    const onDragOver = (e: DragEvent) => {
      if (e.dataTransfer?.types.includes('Files')) {
        e.preventDefault()
        dragging = true
        setOpen(true)
        cancelClose()
      }
    }
    const onDragLeave = () => {
      if (!dragging) return
      cancelClose()
      timer.current = setTimeout(() => setOpen(false), 200)
    }
    const endSession = (e: DragEvent) => {
      if (e.dataTransfer?.types.includes('Files')) {
        e.preventDefault()
      }
      dragging = false
      cancelClose()
    }
    window.addEventListener('dragover', onDragOver)
    window.addEventListener('dragleave', onDragLeave)
    window.addEventListener('drop', endSession)
    window.addEventListener('dragend', endSession)
    return () => {
      window.removeEventListener('dragover', onDragOver)
      window.removeEventListener('dragleave', onDragLeave)
      window.removeEventListener('drop', endSession)
      window.removeEventListener('dragend', endSession)
      cancelClose()
    }
  }, [setOpen])
}
