import type { LibrarySearchNames, SearchScope } from '@bookdock/shared'

import LibrarySearchInput from './LibrarySearchInput'

import { useTranslation } from '@/hooks/useTranslation'
import { cn, formatBytes } from '@/lib/utils'
import { Button } from '@/components/ui/Button'

import type { LibrarySearch } from '@/routes/index'

import ViewMenu from './ViewMenu'

interface LibraryHeaderProps {
  navSearch: (patch: Partial<LibrarySearch>) => void
  view: string
  query: string
  searchScope?: SearchScope
  onSearchScopeChange?: (scope: SearchScope) => void
  searchNames?: LibrarySearchNames
  onSearchFocus?: () => void
  searchContext?: string
  searchError?: unknown
  onSearchSubmit?: (source: string, signal: AbortSignal) => Promise<unknown>
  onSearchClear?: () => void
  sortBy: string
  sortOrder: string
  format: string | null
  readStatus: string | null
  source?: 'local' | 'server' | null
  /** Main action uses the saved default destination (or falls back to local when server upload is disabled). */
  onAddClick?: (destination: 'server' | 'local') => void
  serverUploadDisabled?: boolean
  addLabel?: string
  defaultAddDestination?: 'server' | 'local'
  trash?: boolean
  trashCount?: number
  bookSize?: number
  trashCapBytes?: number
  onEmptyTrash?: () => void
  selectionActive?: boolean
  onToggleSelectMode?: () => void
  onOpenNavigation?: () => void
  title?: string
  titleLoading?: boolean
  bookCount?: number
  onResetMetadataFilter?: () => void
  /** A shared library's list; see ViewMenu's catalogMode. */
  catalogMode?: boolean
  canSwitchCategoryScope?: boolean
  categoryScope?: LibrarySearch['categoryScope']
  hideBookControls?: boolean
}

export default function LibraryHeader({ navSearch, view, query, searchScope, onSearchScopeChange, searchNames, onSearchFocus, searchContext, searchError, onSearchSubmit, onSearchClear, sortBy, sortOrder, format, readStatus, source = null, onAddClick, defaultAddDestination = 'server', serverUploadDisabled = false, addLabel, trash = false, trashCount = 0, bookSize, trashCapBytes, onEmptyTrash, selectionActive = false, onToggleSelectMode, onOpenNavigation, title, titleLoading = false, bookCount, onResetMetadataFilter, catalogMode = false, canSwitchCategoryScope = false, categoryScope, hideBookControls = false }: LibraryHeaderProps) {
  const _ = useTranslation()
  const effectiveAddDestination: 'server' | 'local' = addLabel
    ? 'local'
    : defaultAddDestination === 'server' && !serverUploadDisabled
      ? 'server'
      : 'local'

  return (
    <header className={cn('mb-6 md:mb-8', hideBookControls && 'mb-4 md:mb-6')}>
      <div className="flex flex-wrap items-center justify-between gap-3 md:items-end md:gap-x-6 md:gap-y-4">
        <div className="flex w-full min-w-0 items-center gap-2 md:w-auto md:flex-none">
          {onOpenNavigation && (
            <button
              type="button"
              aria-label={_('library.openNavigation')}
              title={_('library.openNavigation')}
              onClick={onOpenNavigation}
              className="inline-flex h-10 w-10 shrink-0 items-center justify-center rounded-xl border border-stone-200 bg-white text-stone-500 transition-colors hover:border-stone-300 hover:text-stone-900 dark:border-stone-800 dark:bg-stone-900 dark:text-stone-400 dark:hover:border-stone-700 dark:hover:text-stone-100 md:hidden"
            >
              <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round">
                <path d="M4 6h16M4 12h16M4 18h16" />
              </svg>
            </button>
          )}
          <div className="min-w-0">
            <h1 className="truncate font-serif text-2xl font-semibold text-stone-900 dark:text-stone-50">
              {titleLoading ? <span aria-hidden="true" data-testid="library-title-skeleton" className="inline-block h-7 w-48 animate-pulse rounded bg-stone-200/70 align-middle motion-reduce:animate-none dark:bg-stone-800/70" /> : title ?? _('library.allBooks')}
            </h1>
            {(bookCount !== undefined || onResetMetadataFilter) && (
              <div className="mt-1 flex items-center gap-4">
                {bookCount !== undefined && (
                  <p className="text-xs tabular-nums text-stone-400 dark:text-stone-500">
                    {_('library.bookCount', { count: bookCount })}
                    {bookSize !== undefined && bookSize > 0 && <> · {formatBytes(bookSize)}</>}
                    {trashCapBytes !== undefined && <> · {_('settings.trashCap')} {formatBytes(trashCapBytes)}</>}
                  </p>
                )}
                {onResetMetadataFilter && (
                  <button
                    type="button"
                    onClick={onResetMetadataFilter}
                    className="ml-auto inline-flex shrink-0 items-center gap-1 rounded-md px-1.5 py-0.5 text-xs text-stone-500 transition-colors hover:bg-stone-100 hover:text-stone-800 dark:text-stone-400 dark:hover:bg-stone-800 dark:hover:text-stone-200"
                  >
                    <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round">
                      <path d="M6 6l12 12M18 6L6 18" />
                    </svg>
                    {_('library.resetFilter')}
                  </button>
                )}
              </div>
            )}
          </div>
        </div>

        {!hideBookControls && <div className="flex w-full min-w-0 flex-1 flex-wrap items-center justify-end gap-2 md:w-auto">
          {!trash && (
            <LibrarySearchInput query={query} searchScope={searchScope} onSearchScopeChange={onSearchScopeChange} names={searchNames} context={searchContext} appliedError={searchError} onClear={onSearchClear} onFocus={onSearchFocus} placeholder={searchScope === 'full' ? _('library.searchPlaceholderFull') : _('library.searchPlaceholder')} onSubmit={onSearchSubmit ?? (async (source) => { navSearch({ q: source || undefined }) })} />
          )}

          {onToggleSelectMode && (
            <button
              type="button"
              aria-label={_('library.selectMode')}
              aria-pressed={selectionActive}
              title={_('library.selectMode')}
              onClick={onToggleSelectMode}
              className={`inline-flex h-10 w-10 items-center justify-center rounded-xl border transition-colors ${
                selectionActive
                  ? 'border-stone-900 bg-stone-900 text-white dark:border-stone-100 dark:bg-stone-100 dark:text-stone-900'
                  : 'border-stone-200 bg-white text-stone-400 hover:border-stone-300 hover:text-stone-700 dark:border-stone-800 dark:bg-stone-900 dark:hover:border-stone-700 dark:hover:text-stone-200'
              }`}
            >
              <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
                <polyline points="9 11 12 14 22 4" />
                <path d="M21 12v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11" />
              </svg>
            </button>
          )}

          <ViewMenu
            navSearch={navSearch}
            view={view}
            sortBy={sortBy}
            sortOrder={sortOrder}
            format={format}
            readStatus={readStatus}
            source={source}
            trash={trash}
            catalogMode={catalogMode}
            canSwitchCategoryScope={canSwitchCategoryScope}
            categoryScope={categoryScope}
          />

          {trash ? (
            trashCount > 0 && (
              <button
                type="button"
                aria-label={_('library.emptyTrash')}
                title={_('library.emptyTrash')}
                onClick={onEmptyTrash}
                className="inline-flex h-10 w-10 items-center justify-center rounded-xl border border-stone-200 bg-white text-stone-400 transition-colors hover:border-red-300 hover:bg-red-50 hover:text-red-600 dark:border-stone-800 dark:bg-stone-900 dark:text-stone-400 dark:hover:border-red-800 dark:hover:bg-red-950/40 dark:hover:text-red-300"
              >
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
                  <path d="M21 3L12 12" />
                  <path d="M8 8l8 8" />
                  <path d="M9.5 9.5L3 13c-.6.4-.8 1.2-.4 1.8l5.6 5.6c.6.6 1.4.4 1.8-.4l4.5-6.5" />
                  <path d="M6 16l3-3" />
                  <path d="M8 18l3-3" />
                </svg>
              </button>
            )
          ) : onAddClick ? (
            <Button onClick={() => onAddClick(effectiveAddDestination)}>
              {effectiveAddDestination === 'local' ? addLabel ?? _('localLibrary.add') : _('library.upload')}
            </Button>
          ) : null}
        </div>}
      </div>
    </header>
  )
}
