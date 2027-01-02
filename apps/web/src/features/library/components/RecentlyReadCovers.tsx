import { useEffect, useRef, useState } from 'react'
import { Link } from '@tanstack/react-router'

import type { ClientLibraryBookView } from '@bookdock/shared'

import { catalogBookTarget } from '@/features/reading-data/catalog-navigation'
import { isDeviceBook } from '@/features/reading-data/book-source'
import { cancelHoverReaderWarmup, useWarmReaderEntry } from '@/features/reading-data/reader-entry-prefetch'
import { useTranslation } from '@/hooks/useTranslation'
import { formatRelativeTime } from '@/features/reader/components/format-relative-time'

import { formatDisplayProgress } from '../book-row'
import BookCover, { BOOK_COVER_RADIUS_BOTTOM } from './BookCover'

interface RecentlyReadCoversProps {
  books: ClientLibraryBookView[]
}

export default function RecentlyReadCovers({ books }: RecentlyReadCoversProps) {
  const _ = useTranslation()
  const warmReader = useWarmReaderEntry()
  const scrollerRef = useRef<HTMLDivElement>(null)
  const [canScrollLeft, setCanScrollLeft] = useState(false)
  const [canScrollRight, setCanScrollRight] = useState(false)

  function updateScrollState() {
    const el = scrollerRef.current
    if (!el) return
    setCanScrollLeft(el.scrollLeft > 0)
    setCanScrollRight(el.scrollLeft + el.clientWidth < el.scrollWidth - 1)
  }

  function scrollBy(direction: -1 | 1) {
    const el = scrollerRef.current
    if (!el) return
    el.scrollBy({ left: direction * el.clientWidth * 0.8, behavior: 'smooth' })
  }

  useEffect(() => {
    updateScrollState()
    const el = scrollerRef.current
    if (!el) return
    const observer = new ResizeObserver(updateScrollState)
    observer.observe(el)
    return () => observer.disconnect()
  }, [books.length])

  const edgeFadeMask = canScrollLeft && canScrollRight
    ? 'linear-gradient(to right, transparent 0, black 28px, black calc(100% - 28px), transparent 100%)'
    : canScrollLeft
      ? 'linear-gradient(to right, transparent 0, black 28px, black 100%)'
      : canScrollRight
        ? 'linear-gradient(to right, black 0, black calc(100% - 28px), transparent 100%)'
        : undefined

  return (
    <div className="relative group/covers">
      {canScrollLeft && (
        <button
          type="button"
          onClick={() => scrollBy(-1)}
          className="absolute -left-2.5 top-[88px] z-20 flex h-8 w-8 -translate-y-1/2 items-center justify-center rounded-full border border-stone-200/80 bg-white/95 text-stone-600 shadow-md backdrop-blur-sm transition-all duration-200 hover:scale-105 hover:border-stone-300 hover:text-stone-900 focus-visible:opacity-100 opacity-0 pointer-events-none group-hover:opacity-100 group-hover:pointer-events-auto group-hover/covers:opacity-100 group-hover/covers:pointer-events-auto dark:border-stone-700 dark:bg-stone-900/95 dark:text-stone-300 dark:ring-1 dark:ring-white/10 dark:hover:border-stone-600 dark:hover:text-stone-100"
          aria-label={_('library.scrollLeft')}
        >
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
            <polyline points="15 18 9 12 15 6" />
          </svg>
        </button>
      )}
      {canScrollRight && (
        <button
          type="button"
          onClick={() => scrollBy(1)}
          className="absolute -right-2.5 top-[88px] z-20 flex h-8 w-8 -translate-y-1/2 items-center justify-center rounded-full border border-stone-200/80 bg-white/95 text-stone-600 shadow-md backdrop-blur-sm transition-all duration-200 hover:scale-105 hover:border-stone-300 hover:text-stone-900 focus-visible:opacity-100 opacity-0 pointer-events-none group-hover:opacity-100 group-hover:pointer-events-auto group-hover/covers:opacity-100 group-hover/covers:pointer-events-auto dark:border-stone-700 dark:bg-stone-900/95 dark:text-stone-300 dark:ring-1 dark:ring-white/10 dark:hover:border-stone-600 dark:hover:text-stone-100"
          aria-label={_('library.scrollRight')}
        >
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
            <polyline points="9 18 15 12 9 6" />
          </svg>
        </button>
      )}
      <div
        ref={scrollerRef}
        onScroll={updateScrollState}
        style={edgeFadeMask ? { maskImage: edgeFadeMask, WebkitMaskImage: edgeFadeMask } : undefined}
        className="-mx-2.5 -my-1.5 flex gap-4 overflow-x-auto px-2.5 py-2.5 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden"
      >
        {books.map((book) => {
          const displayProgress = formatDisplayProgress(book.progress)
          return (
          <Link
            key={book.id}
            {...catalogBookTarget(book)}
            onPointerEnter={() => warmReader({ bookId: book.id, isLocal: isDeviceBook(book.ref), prefetch: false })}
            onPointerLeave={cancelHoverReaderWarmup}
            onClick={() => warmReader({ bookId: book.id, isLocal: isDeviceBook(book.ref) })}
            className="group/item w-28 shrink-0"
          >
            <BookCover
              book={book}
              artworkClassName="transition-all duration-200 group-hover/item:-translate-y-1 group-hover/item:shadow-lg dark:group-hover/item:shadow-black/60"
              artworkOverlay={displayProgress != null ? (
                <div className={`pointer-events-none absolute inset-x-0 bottom-0 z-10 h-1 overflow-hidden ${BOOK_COVER_RADIUS_BOTTOM} bg-black/30 backdrop-blur-[1px]`}>
                  <div
                    className="h-full bg-white/95 shadow-[0_0_4px_rgba(255,255,255,0.7)] transition-all"
                    style={{ width: `${Math.min(100, Math.max(2, book.progress ?? 0))}%` }}
                  />
                </div>
              ) : undefined}
            />
            <h3
              className="mt-2 truncate font-serif text-xs font-medium text-stone-800 transition-colors group-hover/item:text-stone-900 dark:text-stone-200/90 dark:group-hover/item:text-white"
              title={book.title}
            >
              {book.title}
            </h3>
            <p className="mt-0.5 flex items-center truncate text-[11px] tabular-nums text-stone-400 dark:text-stone-400">
              {displayProgress != null && (
                <span>{displayProgress}</span>
              )}
              {displayProgress != null && book.lastReadAt != null && (
                <span className="mx-1 text-stone-300 dark:text-stone-600">·</span>
              )}
              {book.lastReadAt != null && (
                <span className="truncate">{formatRelativeTime(_, book.lastReadAt)}</span>
              )}
            </p>
          </Link>
          )
        })}
      </div>
    </div>
  )
}
