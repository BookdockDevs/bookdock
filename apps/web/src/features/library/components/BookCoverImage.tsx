import { useEffect, useState, type ReactNode } from 'react'
import type { ClientBookRef, CoverPaletteId } from '@bookdock/shared'

import { selectCoverDisplayMode, useUiStore } from '@/stores/ui.store'
import { cn } from '@/lib/utils'

import { getCoverPalette } from './cover-palettes'

/** Shared asymmetric book-cover radii: tighter at the spine, slightly eased at the fore-edge. */
export const BOOK_COVER_RADIUS = 'rounded-l-[3px] rounded-r-[6px]'
export const BOOK_COVER_RADIUS_BOTTOM = 'rounded-bl-[3px] rounded-br-[6px]'
export const BOOK_COVER_RADIUS_SMALL = 'rounded-l-[2px] rounded-r-[4px]'

/** Dual-layer subtle resting shadow matching the physical book elevation on iOS. */
export const BOOK_COVER_SHADOW =
  'shadow-[0_1px_2px_rgba(0,0,0,0.05),0_6px_12px_rgba(0,0,0,0.12)] dark:shadow-[0_1px_2px_rgba(0,0,0,0.28),0_6px_14px_rgba(0,0,0,0.44)]'

/** Five-stop spine crease lighting laid over real cover artwork. */
const BOOK_SPINE_GRADIENT =
  'bg-[linear-gradient(to_right,rgba(0,0,0,0.04)_0%,rgba(255,255,255,0.06)_1.4%,rgba(0,0,0,0.08)_3.2%,rgba(255,255,255,0.05)_5%,transparent_8.5%)]'

/** In-memory cache of cover URLs loaded during the current browser session. */
const loadedCoverCache = new Set<string>()

/**
 * Derive the equivalent medium-tier URL for a large-tier cover URL so detail
 * and editor views can bridge seamlessly from an already-loaded shelf cover.
 */
function deriveMediumBridgeSrc(source: string | null): string | null {
  if (!source || source.startsWith('blob:') || !source.includes('size=large')) return null
  const stripped = source.replace(/([?&])size=large(&|$)/, (_, prefix: string, suffix: string) =>
    prefix === '?' && suffix === '&' ? '?' : suffix === '&' ? '&' : '',
  )
  return stripped !== source ? stripped : null
}

/**
 * The only cover fields this component reads. Narrowing the prop to exactly
 * these is what lets a shared library's version reuse the same cover as a
 * private book - the two carry their artwork under different row types, but the
 * cover itself is one component with one set of rules (fit, lazy load, error
 * fallback, palette placeholder).
 */
export interface CoverSource {
  ref?: ClientBookRef
  clientVersion?: number
  id: string
  title: string
  format?: string
  coverKey?: string | null
  /** Stable content identity used for the automatic placeholder palette. */
  coverPaletteKey?: string | null
  coverPaletteId?: CoverPaletteId | null
}

export interface BookCoverProps {
  book: CoverSource
  size?: 'sm' | 'md' | 'card'
  showFormat?: boolean
  className?: string
  coverSrc?: string | null
  /** Server cover tier for the derived cover URL; omitted/medium keeps the legacy URL. */
  coverTier?: 'small' | 'medium' | 'large'
  coverPaletteId?: CoverPaletteId | null
  /**
   * Faux binding shading drawn over real artwork. It is a shelf affordance - it
   * makes a grid of rectangles read as separate volumes - so callers outside a
   * shelf rhythm (the detail hero and its cover editor) turn it off to keep the
   * artwork, and the preview of the file the user is choosing, unaltered. The
   * generated placeholder keeps its own binding design everywhere: that is its
   * artwork, not a post-effect over someone else's.
   */
  spine?: boolean
  /** Override whether artwork is cropped (e.g. 'full' on detail hero). */
  coverFit?: 'cover' | 'full'
  /** When true and cover artwork is loaded in 'full' mode, omit the fixed aspect box so border/shadow hug the image. */
  frameless?: boolean
  /** Extra classes applied directly to the visible cover surface (hugs the image in bottom-aligned 'full' mode). */
  artworkClassName?: string
  /** Overlay elements anchored directly to the visible cover surface (hugs the image in bottom-aligned 'full' mode). */
  artworkOverlay?: ReactNode
}

const EXT_RE = /\.(epub|txt|pdf|mobi|azw3?|fb2)$/i

// Titles of parsed txt files can still look like raw file names.
function displayTitle(title: string): string {
  const trimmed = title.trim()
  return trimmed.replace(EXT_RE, '') || trimmed
}

export default function BookCoverImage({ book, size = 'md', showFormat = true, className, coverSrc, coverTier = 'medium', coverPaletteId, spine = true, coverFit: coverFitOverride, frameless = false, artworkClassName, artworkOverlay }: BookCoverProps) {
  const source = coverSrc === undefined
    ? (book.coverKey || book.format === 'epub'
      ? `/api/v1/books/${book.id}/cover?v=${encodeURIComponent(book.coverKey ?? 'auto')}${coverTier !== 'medium' ? `&size=${coverTier}` : ''}`
      : null)
    : coverSrc
  const isLocalBlob = Boolean(source?.startsWith('blob:'))
  const isHeroTier = coverTier === 'large' || Boolean(source?.includes('size=large'))
  const isCached = Boolean(source && loadedCoverCache.has(source))
  const mediumBridgeCandidate = deriveMediumBridgeSrc(source)
  const bridgeSrc = !isCached && mediumBridgeCandidate && loadedCoverCache.has(mediumBridgeCandidate)
    ? mediumBridgeCandidate
    : null
  const [error, setError] = useState(false)
  const [loaded, setLoaded] = useState(isCached)
  const coverDisplayMode = useUiStore(selectCoverDisplayMode)
  const coverFit = coverFitOverride ?? (coverDisplayMode === 'full' ? 'full' : 'cover')
  // Hash by stable content identity, not a library work/card id or title:
  // moving a version between libraries and renaming it must not repaint it.
  const palette = getCoverPalette(book.coverPaletteKey ?? book.id, coverPaletteId ?? book.coverPaletteId)
  const isSm = size === 'sm'
  const isCard = size === 'card'
  const hasCover = Boolean(source) && !error
  const isConfirmedCover = Boolean(book.coverKey) || Boolean(coverSrc && !coverSrc.includes('v=auto'))
  const hasVisibleArtwork = hasCover && (loaded || Boolean(bridgeSrc))
  const activeSrc = loaded ? source : (bridgeSrc ?? source)
  const isFramelessArtwork = frameless && coverFit === 'full' && hasVisibleArtwork
  const isFullArtwork = !frameless && coverFit === 'full' && hasVisibleArtwork
  // Keep placeholder typography hidden while a known real cover is loading so
  // image covers never flash a fake default cover; speculative EPUB auto-cover
  // probes (v=auto) keep title text visible until artwork actually loads.
  const showPlaceholderText = !hasCover || (!hasVisibleArtwork && !isConfirmedCover)

  useEffect(() => {
    setError(false)
    setLoaded(Boolean(source && loadedCoverCache.has(source)))
  }, [source])

  const markLoaded = () => {
    if (source && !source.startsWith('blob:')) loadedCoverCache.add(source)
    setLoaded(true)
  }

  const title = displayTitle(book.title)
  const initial = title.match(/[\p{L}\p{N}]/u)?.[0]?.toUpperCase() ?? '?'

  if (isFullArtwork) {
    return (
      <div
        className={cn(
          'relative select-none',
          isSm
            ? 'h-16 w-12 shrink-0'
            : isCard
              ? 'h-20 w-14 shrink-0'
              : coverDisplayMode === '3:4'
                ? 'aspect-[3/4] w-full'
                : 'aspect-[2/3] w-full',
          className,
        )}
      >
        <div
          className={cn(
            'absolute inset-0 flex justify-center',
            isSm || isCard ? 'items-center' : 'items-end',
          )}
        >
          <div
            className={cn(
              'relative inline-flex max-h-full max-w-full min-h-0 min-w-0 overflow-hidden',
              isSm || isCard
                ? cn('border border-black/8 shadow-xs dark:border-white/10', BOOK_COVER_RADIUS_SMALL)
                : cn('border border-stone-200/80 dark:border-stone-700/60 dark:ring-1 dark:ring-inset dark:ring-white/10', BOOK_COVER_RADIUS, BOOK_COVER_SHADOW),
              artworkClassName,
            )}
          >
            <img
              ref={(img) => {
                if (!bridgeSrc && img?.complete && img?.naturalWidth > 0 && !loaded) {
                  markLoaded()
                }
              }}
              src={activeSrc ?? undefined}
              alt={book.title}
              decoding={isLocalBlob ? 'sync' : 'async'}
              onLoad={bridgeSrc && !loaded ? undefined : markLoaded}
              className="block h-auto max-h-full w-auto max-w-full text-transparent"
              onError={() => {
                if (activeSrc) loadedCoverCache.delete(activeSrc)
                if (!bridgeSrc || loaded) setError(true)
              }}
              loading={isLocalBlob || isHeroTier ? 'eager' : 'lazy'}
            />
            {bridgeSrc && !loaded && source && (
              <img
                ref={(img) => {
                  if (img?.complete && img?.naturalWidth > 0 && !loaded) {
                    markLoaded()
                  }
                }}
                src={source}
                alt=""
                aria-hidden="true"
                decoding="async"
                loading="eager"
                onLoad={markLoaded}
                onError={() => {
                  loadedCoverCache.delete(source)
                }}
                className="pointer-events-none absolute inset-0 h-full w-full opacity-0"
              />
            )}
            {spine && (
              <span className={cn('pointer-events-none absolute inset-0', BOOK_SPINE_GRADIENT)} />
            )}
            {artworkOverlay}
          </div>
        </div>
      </div>
    )
  }

  return (
    <div
      className={cn(
        'relative overflow-hidden',
        !isFramelessArtwork && (isSm || isCard
          ? 'border border-black/8 dark:border-white/10'
          : 'border border-stone-200/80 dark:border-stone-700/60 dark:ring-1 dark:ring-inset dark:ring-white/10'),
        !isFramelessArtwork && !isSm && !isCard && BOOK_COVER_SHADOW,
        !isFramelessArtwork && (isSm || isCard) ? 'shadow-xs' : null,
        isSm || isCard ? BOOK_COVER_RADIUS_SMALL : BOOK_COVER_RADIUS,
        isFramelessArtwork
          ? 'w-full select-none'
          : isSm
            ? 'flex h-16 w-12 shrink-0 items-center justify-center'
            : isCard
              ? 'flex h-20 w-14 shrink-0 select-none flex-col'
              : coverDisplayMode === '3:4'
                ? 'flex aspect-[3/4] w-full select-none flex-col'
                : 'flex aspect-[2/3] w-full select-none flex-col',
        !isFramelessArtwork && palette.className,
        // Keep the palette fill out from under the translucent border; otherwise
        // real artwork leaves a tinted 1px frame around its edges.
        !isFramelessArtwork && 'bg-clip-padding',
        artworkClassName,
        className,
      )}
    >
      {isSm ? (
        <>
          <span className="pointer-events-none absolute inset-0 bg-gradient-to-br from-white/10 via-transparent to-black/10 dark:from-white/5 dark:via-transparent dark:to-black/25" />
          {showPlaceholderText && <span className="pl-0.5 select-none font-serif text-base font-medium opacity-90">{initial}</span>}
        </>
      ) : isCard ? (
        <>
          {/* Surface matte sheen */}
          <span className="pointer-events-none absolute inset-0 bg-gradient-to-br from-white/10 via-transparent to-black/10 dark:from-white/5 dark:via-transparent dark:to-black/25" />

          {/* Right edge curvature */}
          <span className="pointer-events-none absolute inset-y-0 right-0 w-1 bg-gradient-to-l from-black/5 to-transparent dark:from-white/5 dark:to-transparent" />

          <div className="flex min-h-0 flex-1 flex-col items-center justify-center gap-0.5 px-1.5 pl-2.5">
            {showPlaceholderText && <span className="line-clamp-3 text-center font-serif text-[10px] font-medium leading-tight tracking-wide">{title}</span>}
          </div>
          {showPlaceholderText && showFormat && book.format && <span className="pb-1 text-center font-mono text-[8px] font-medium uppercase tracking-widest opacity-40">{book.format}</span>}
        </>
      ) : !isFramelessArtwork ? (
        <>
          {/* Surface matte sheen */}
          <span className="pointer-events-none absolute inset-0 bg-gradient-to-br from-white/10 via-transparent to-black/10 dark:from-white/5 dark:via-transparent dark:to-black/25" />

          {/* Right edge curvature */}
          <span className="pointer-events-none absolute inset-y-0 right-0 w-1.5 bg-gradient-to-l from-black/5 to-transparent dark:from-white/5 dark:to-transparent" />

          <div className="flex min-h-0 flex-1 flex-col items-center justify-center gap-1 px-4 pl-5">
            {showPlaceholderText && <span className="line-clamp-4 text-center font-serif text-[13px] font-medium leading-snug tracking-wide">{title}</span>}
          </div>
          {showPlaceholderText && showFormat && book.format && <span className="pb-2 text-center font-mono text-[9px] font-medium uppercase tracking-widest opacity-40">{book.format}</span>}
        </>
      ) : null}

      {/* Keep a quiet palette surface while a known cover loads, and hide
          placeholder typography once artwork is visible so transparent covers
          never show duplicate titles. text-transparent keeps the img's alt
          text (visible while the browser re-decodes a cached cover after a
          remount) from flashing at the top-left corner of the box. */}
      {hasCover && (
        <>
          <img
            ref={(img) => {
              if (!bridgeSrc && img?.complete && img?.naturalWidth > 0 && !loaded) {
                markLoaded()
              }
            }}
            src={activeSrc ?? undefined}
            alt={book.title}
            decoding={isLocalBlob ? 'sync' : 'async'}
            onLoad={bridgeSrc && !loaded ? undefined : markLoaded}
            className={cn(
              'block w-full text-transparent',
              isFramelessArtwork
                ? cn('h-auto border border-stone-200/80 shadow-xs dark:border-stone-700/60', BOOK_COVER_RADIUS)
                : 'absolute inset-0 h-full',
              isCached || isLocalBlob || Boolean(bridgeSrc) ? undefined : 'transition-opacity duration-300',
              hasVisibleArtwork ? 'opacity-100' : 'opacity-0',
              isFramelessArtwork
                ? undefined
                : coverFit === 'full'
                  ? 'bg-stone-100 object-contain p-1 dark:bg-stone-800'
                  : 'object-cover',
            )}
            onError={() => {
              if (activeSrc) loadedCoverCache.delete(activeSrc)
              if (!bridgeSrc || loaded) setError(true)
            }}
            loading={isLocalBlob || isHeroTier ? 'eager' : 'lazy'}
          />
          {bridgeSrc && !loaded && source && (
            <img
              ref={(img) => {
                if (img?.complete && img?.naturalWidth > 0 && !loaded) {
                  markLoaded()
                }
              }}
              src={source}
              alt=""
              aria-hidden="true"
              decoding="async"
              loading="eager"
              onLoad={markLoaded}
              onError={() => {
                loadedCoverCache.delete(source)
              }}
              className="pointer-events-none absolute inset-0 h-full w-full opacity-0"
            />
          )}
        </>
      )}

      {/* Shared spine crease lighting for both placeholders and real covers */}
      {(!hasCover || spine) && (
        <span className={cn('pointer-events-none absolute inset-0', BOOK_SPINE_GRADIENT)} />
      )}
      {artworkOverlay}
    </div>
  )
}
