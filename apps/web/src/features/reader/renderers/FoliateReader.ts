import { remoteBookProvider } from '../content/book-provider'
import { manualHighlightOptions } from '../../../reader-core/manual-highlight'
import { securePublicationMarkup } from '../../../reader-core/secure-publication-markup'

import {
  BlobWriter as ZipBlobWriter,
  HttpReader,
  TextWriter as ZipTextWriter,
  ZipReader,
  configure as zipConfigure,
} from '@zip.js/zip.js'

import type {
  BookReader,
  ChineseConversion,
  ContinuousScroll,
  FontConfig,
  FootnoteEntry,
  ImageMediaContextInfo,
  ImageMediaInfo,
  MarginalConfig,
  MediaErrorInfo,
  MediaPlayInfo,
  ParagraphStyle,
  PopupRect,
  ReaderAnnotation,
  ReaderLocation,
  ReaderReplacementCountResult,
  ReadingMode,
  RendererEvents,
  SearchOptions,
  SearchResult,
  SearchStatus,
  SelectionInfo,
  ThemeFontSources,
  TtsSegment,
} from '../types'
import { sanitizeCleanReadingMarkup, shouldSkipCleanReadingResource } from '../lib/clean-reading'
import { THEME_CONTENT_FONT_PROPERTY, validateContentCss, validateUiCss, type ThemeAssetResolver } from '../../../lib/theme-css-guard'
import { resolveThemeFontRefs } from '../../reading-theme/font-refs'
import { sanitizeHighlightRulesField } from '../../../lib/reading-theme'
import { applyManualYield, type HighlightSegment } from '../../../lib/highlight-match'
import { HighlightEngine } from '../lib/highlight-engine'
import { applyDocHighlights, clearDocHighlights, collectHighlightParagraphs, collectYieldIntervals, createDocHighlightLayer, type DocHighlightLayer, type HighlightInkOverlay, type HighlightParagraph, type ManualAnnotation } from '../lib/highlight-render'
import type { HighlightRuleDef } from '@bookdock/shared'
import { markEpubChapterTitle } from '../lib/chapter-title'
import { transformEpubMarkup, transformEpubStylesheet, type EpubStylesheetTransformOptions } from '@/reader-core/epub-styles'
import { createEpubChapterMetrics } from '@/reader-core/epub-chapter-metrics'
import { pickVisibleTtsStartIndex, resolveTtsHighlightStyle, shouldRevealTtsSegment, type ViewportRect } from '@/reader-core/tts-helpers'

export { sanitizeCleanReadingMarkup, shouldSkipCleanReadingResource } from '../lib/clean-reading'
export { transformEpubMarkup, transformEpubStylesheet, type EpubStylesheetTransformOptions } from '@/reader-core/epub-styles'
export { markEpubChapterTitle } from '../lib/chapter-title'
import { FONT_OPTIONS } from '../types'
import { bookmarkContext, extractAnnotationText } from '../lib/annotation-text'
import { composeMarginalLine, DEFAULT_MARGINAL_CONFIG } from '../lib/marginals'
import { MediaOverlaySection, type MediaOverlayCue } from '../lib/media-overlay'
import { applyBrowserTextReplacements } from '../lib/browser-text-replacements'
import { countPatternMatches, textContentOffset, textContentRangeNearOffset, type ReplacementCountInputRule, type TextReplacementRule } from '../lib/text-replacements'
import { NavigationPending, type NavigationTarget } from '../lib/navigation-pending'
import { chapterTextNamespaceFromUrl, withTextCache } from '../lib/chapter-text-cache'
import { canFallbackReaderContent, consumePreparedReaderContentText, fetchReaderManifest, fetchReaderReplacementCounts, fetchReaderSearch, isRouteMissingResponse, ReaderContentError, ReaderContentSession } from '../lib/reader-content-client'
import { chapterIndexAtFraction, sectionFractionBoundaries } from '../lib/progress-model'
import { forwardTextPaths } from '../lib/forward-text-paths'
import { getSelectionGeometry } from '../lib/selection-geometry'
import { ttsBoundaryRange } from '../lib/tts-text-range'
import { preloadReaderFont, waitForReaderFonts } from '../lib/reader-font-ready'
import { BOOKMARK_CONTEXT_MAX_LENGTH, READER_SEARCH_RESULT_LIMIT, applyTitleReplacements, readerReplacementCountEventSchema, readerSearchEventSchema, type BookFormat, type ReaderManifestEntry, type ReaderSearchRequest } from '@bookdock/shared'

import {
  createExcerptBuilder,
  extractChapterText,
  findMatchesSafely,
  findUniqueQuoteRange,
  getChapterText,
  mapMatchTextsToOffsets,
  offsetsToRange,
  prepareSearchDocument,
  type SearchMatch,
} from '../lib/book-search'
import { convertChinese } from '@/lib/chinese'
import { isDark, isLightCssColor } from '@/lib/color'
import { getContentAccountScope, getSessionEpoch, onSessionScopeChange } from '@/lib/session-scope'
import { forwardReaderShortcut, readReaderShortcuts } from '../lib/reader-shortcuts'

const ANNOTATION_COLORS: Record<string, string> = {
  amber: '#f59e0b',
  yellow: '#eab308',
  red: '#ef4444',
  purple: '#a855f7',
  blue: '#3b82f6',
  green: '#22c55e',
}
const DEFAULT_ANNOTATION_COLOR = ANNOTATION_COLORS.yellow

// Must match SEARCH_PREFIX in foliate-js/view.js: values with this prefix are
// drawn as transient search highlights and ignored by annotation click handling
const SEARCH_ANNOTATION_PREFIX = 'foliate-search:'
const SEARCH_ACTIVE_ANNOTATION_PREFIX = 'foliate-search-active:'

function ttsTextHash(text: string): string {
  let hash = 2166136261
  for (let index = 0; index < text.length; index++) {
    hash ^= text.charCodeAt(index)
    hash = Math.imul(hash, 16777619)
  }
  return (hash >>> 0).toString(36)
}

function readerTextVersion(conversion: ChineseConversion, replacements: TextReplacementRule[], sourceVersion: string): string {
  let hash = 2166136261
  const value = JSON.stringify({ conversion, replacements, sourceVersion })
  for (let index = 0; index < value.length; index++) {
    hash ^= value.charCodeAt(index)
    hash = Math.imul(hash, 16777619)
  }
  return `reader-${(hash >>> 0).toString(36)}`
}

function normalizeBookHref(value: string): string {
  const withoutFragment = value.split('#', 1)[0]!.split('?', 1)[0]!
  try {
    return decodeURIComponent(withoutFragment)
  } catch {
    return withoutFragment
  }
}

export function ttsHighlightColor(theme: { bg: string; text: string; primary?: string }): string {
  return resolveTtsHighlightStyle({ bg: theme.bg, fg: theme.text, primary: theme.primary }).sentenceColor
}

export function ttsWordHighlightColor(theme: { bg: string; text: string; primary?: string }): string {
  return resolveTtsHighlightStyle({ bg: theme.bg, fg: theme.text, primary: theme.primary }).wordColor
}

function ttsHighlightCssVars(theme: { bg: string; text: string; primary?: string }): string {
  const style = resolveTtsHighlightStyle({ bg: theme.bg, fg: theme.text, primary: theme.primary })
  return `
        --bd-tts-highlight: ${style.sentenceColor} !important;
        --bd-tts-word-highlight: ${style.wordColor} !important;
        --bd-tts-highlight-opacity: ${style.sentenceOpacity} !important;
        --bd-tts-word-highlight-opacity: ${style.wordOpacity} !important;
        --bd-tts-highlight-blend-mode: ${style.blendMode} !important;`
}

export function searchHighlightColor(theme: { bg: string; text: string; primary?: string }): string {
  return theme.primary ?? theme.text
}

export function searchActiveHighlightColor(theme: { bg: string; text: string; primary?: string }): string {
  const dark = isDark(theme.bg)
  return dark ? '#d97706' : '#fbbf24'
}

export function searchActiveBorderColor(theme: { bg: string; text: string; primary?: string }): string {
  const dark = isDark(theme.bg)
  return dark ? '#fcd34d' : '#d97706'
}

function textBeforeSelection(doc: Document, range: Range, maxLength = 2_000): string {
  try {
    if (!doc.body) return ''
    const before = doc.createRange()
    before.selectNodeContents(doc.body)
    before.setEnd(range.startContainer, range.startOffset)
    return before.toString().replace(/\s+/g, ' ').trim().slice(-maxLength)
  } catch {
    return ''
  }
}

function textContentSelection(doc: Document, range: Range): string {
  try {
    const fragment = range.cloneContents()
    const walker = doc.createTreeWalker(fragment, NodeFilter.SHOW_TEXT)
    let text = ''
    let node = walker.nextNode()
    while (node) {
      let parent = node.parentElement
      let skipped = false
      while (parent) {
        if (parent.tagName === 'SCRIPT' || parent.tagName === 'STYLE') {
          skipped = true
          break
        }
        parent = parent.parentElement
      }
      if (!skipped) text += node.nodeValue ?? ''
      node = walker.nextNode()
    }
    return text.trim()
  } catch {
    return ''
  }
}

export function textParagraphSelection(range: Range, maxLength = 8_000): string {
  try {
    const node = range.startContainer.nodeType === Node.ELEMENT_NODE
      ? range.startContainer as Element
      : range.startContainer.parentElement
    const paragraph = node?.closest('p, li, blockquote, dd, dt, h1, h2, h3, h4, h5, h6')
    return paragraph?.textContent?.replace(/\s+/g, ' ').trim().slice(0, maxLength) ?? ''
  } catch {
    return ''
  }
}

// Click-to-turn zone config (F3). Kept pure for unit tests.
export type ClickAreaMode = 'standard' | 'fullscreen' | 'swap' | 'none'

// Middle zone never turns pages: it toggles the top/bottom chrome (tap-to-
// reveal, the mobile way to show the bars — no hover there). It stays active
// in 'none' mode because the click-area setting governs page turning only.
export type ClickDirection = 'prev' | 'next' | 'toggle' | null

// Maps a viewport-relative click x to a page-turn direction. `containerLeft`/
// `containerWidth` are the reader viewport bounds (click-view coordinates are
// window-relative). 'none' disables click-to-turn entirely.
export function resolveClickDirection(
  clientX: number,
  containerLeft: number,
  containerWidth: number,
  mode: ClickAreaMode,
): ClickDirection {
  if (containerWidth <= 0) return null
  const frac = (clientX - containerLeft) / containerWidth
  if (frac < 0 || frac > 1) return null
  if (mode === 'none') return frac < 1 / 3 || frac > 2 / 3 ? null : 'toggle'
  if (frac < 1 / 3) return mode === 'fullscreen' ? 'next' : (mode === 'swap' ? 'next' : 'prev')
  if (frac > 2 / 3) return mode === 'fullscreen' ? 'next' : (mode === 'swap' ? 'prev' : 'next')
  // middle zone never turns pages (menu/neutral)
  return 'toggle'
}

// True when a page-mode turn from the current page will cross into the
// adjacent section — mirroring the paginator's own math (`#scrollNext`:
// `page + 1 >= pages - 1`, `#scrollPrev`: `page - 1 <= 0`). The paginator's
// `atEnd`/`atStart` are NOT usable here: they mean book end, not chapter end.
// Unknown page geometry defaults to arming the indicator.
export function turnsCrossChapter(dir: 1 | -1, page: number | undefined, pages: number | undefined): boolean {
  if (page === undefined || pages === undefined) return true
  return dir === 1 ? page >= pages - 2 : page <= 1
}

// Whether an adjacent-chapter turn deserves the loading indicator: adjacent
// sections are served from the text-prefetch memo (warm) in the normal case,
// so arming the 200ms anti-flicker window would flash the spinner on every
// chapter crossing. Only cold targets (memo miss or unresolved prefetch —
// prefetch debounce skipped the turn, a slow load, or LRU eviction) arm it;
// missing/non-linear targets never load.
export function shouldArmPending(
  dir: 1 | -1,
  book: any,
  currentSectionIndex: number,
): boolean {
  const target = book?.sections?.[currentSectionIndex + dir]
  if (!target || target.linear === 'no') return false
  return !book?.loadSectionText?.has?.(target.id)
}

// Paginator scrollLeft is negative for the forward direction of vertical
// writing. Keeping this at the adapter boundary makes auto-reading use the
// same logical forward direction for horizontal and vertical books.
export function scrollForwardSign(scrollProp: string): 1 | -1 {
  return scrollProp === 'scrollLeft' ? -1 : 1
}

export type TtsViewportAction = 'stay' | 'advance' | 'return'

// Use the sentence's first line as the page-turn trigger. A sentence may span
// several lines, so using its bounding box would turn too early and scroll its
// opening lines out of view.
export function ttsViewportAction(
  segmentRect: Pick<DOMRect, 'top' | 'bottom'>,
  viewportRect: Pick<DOMRect, 'top' | 'bottom' | 'height'>,
  segmentStartRect: Pick<DOMRect, 'top' | 'bottom'> = segmentRect,
): TtsViewportAction {
  const bottomSafeZone = Math.max(48, Math.min(96, viewportRect.height * 0.12))
  if (segmentRect.bottom < viewportRect.top) return 'return'
  if (segmentStartRect.top <= viewportRect.top + 4) return 'stay'
  if (segmentStartRect.bottom <= viewportRect.bottom - bottomSafeZone) return 'stay'
  return 'advance'
}

// Module-level parse cache: fetch + unzip + EPUB.init is the dominant cost of
// entering the reader, and the parsed book is independent of the foliate view,
// so it can be reused across view mounts (StrictMode double-mount, leaving and
// re-entering the same book). Keyed by content URL + cleanReading mode.
// Rejected promises are evicted so a transient failure is retried, and the map
// is capped because an entry may retain the whole book blob via loader closures
// (fallback path). Sized for typical home libraries (5+ books) so session-wide
// book hopping never re-pays the open cost.
const PARSE_CACHE_MAX = 6
interface ParseCacheEntry {
  promise: Promise<any>
  release?: () => void
  evicted?: boolean
}
const parseCache = new Map<string, ParseCacheEntry>()

// The reader stylesheet reaches a section document through the paginator's
// per-section <style> element. A superseded section load skips that
// injection, and the document then renders the book's own CSS alone (white
// page, book typography, no theme). The injected sheet carries this marker
// so the host can tell a styled document from a bare one and repair it
// before the reader becomes visible.
const APP_STYLE_MARKER = '--bd-app-style'

// Threshold for the zip compatibility fallback path (used only when manifest/
// entry loading via ReaderContentSession is unavailable). Books at or below
// this size download whole up front instead of paying per-chapter HTTP Range
// RTTs; above the threshold, Range loading keeps the first open fast and the
// per-chapter cost is amortized by the text memo below.
export const FULL_DOWNLOAD_MAX_BYTES = 4 * 1024 * 1024

// zip.js defaults to 64 KiB. EPUB chapter entries are commonly much larger,
// and HttpReader fetches each chunk serially, so the default turns one chapter
// into dozens of local file requests before the iframe can render it.
export const RANGE_CHUNK_SIZE = 1024 * 1024

// Keep a long safety deadline for a genuinely dead connection, but do not
// reject slow Range responses at the 20s mark. The entry loader retries one
// transient timeout/network failure with a fresh signal, and memoized loaders
// never retain failures.
const ENTRY_FETCH_TIMEOUT_MS = 120000
const ENTRY_FETCH_RETRY_COUNT = 1

function isRetryableEntryError(error: unknown): boolean {
  if (!(error instanceof Error)) return false
  return error.name === 'AbortError'
    || error.name === 'TimeoutError'
    || /failed to fetch|network|timeout/i.test(error.message)
}

export type ZipLoadStrategy = 'full' | 'range'

function normalizeZipEntryPath(value: string): string {
  let path = value.trim().split(/[?#]/, 1)[0] ?? ''
  path = path.replace(/\\/g, '/')
  try {
    path = decodeURIComponent(path)
  } catch {
    // Keep the original path when a malformed percent escape is present.
  }

  const parts: string[] = []
  for (const part of path.split('/')) {
    if (!part || part === '.') continue
    if (part === '..') parts.pop()
    else parts.push(part)
  }
  return parts.join('/')
}

export function createZipEntryMap(entries: any[]) {
  const exact = new Map<string, any>()
  const insensitive = new Map<string, any | null>()

  for (const entry of entries) {
    if (!entry?.filename) continue
    const path = normalizeZipEntryPath(entry.filename)
    if (!exact.has(entry.filename)) exact.set(entry.filename, entry)
    if (!exact.has(path)) exact.set(path, entry)

    const key = path.toLowerCase()
    if (!insensitive.has(key)) insensitive.set(key, entry)
    else if (insensitive.get(key) !== entry) insensitive.set(key, null)
  }

  return {
    get(name: string) {
      const normalized = normalizeZipEntryPath(name)
      return exact.get(name) ?? exact.get(normalized) ?? insensitive.get(normalized.toLowerCase()) ?? undefined
    },
  }
}

export interface NormalizeEpubDocumentOptions {
  sectionIndex?: number
  section?: { id?: string; loadHref?: (href: string) => Promise<string> }
  onMediaError?: (detail: MediaErrorInfo) => void
}

function firstParagraphTextNode(node: Node): Text | null {
  for (const child of Array.from(node.childNodes)) {
    if (child.nodeType === Node.TEXT_NODE) return child as Text
    if (child.nodeType !== Node.ELEMENT_NODE) continue
    const tag = (child as Element).tagName.toLowerCase()
    if (tag === 'br' || tag === 'img' || tag === 'svg') return null
    const textNode = firstParagraphTextNode(child)
    if (textNode) return textNode
  }
  return null
}

const paragraphWhitespacePrefixes = new WeakMap<Element, string>()

export function setEpubParagraphWhitespace(doc: Document, normalize: boolean): void {
  for (const paragraph of Array.from(doc.querySelectorAll('p'))) {
    const textNode = firstParagraphTextNode(paragraph)
    if (!textNode?.nodeValue) continue

    let prefix = paragraphWhitespacePrefixes.get(paragraph)
    if (prefix === undefined) {
      prefix = textNode.nodeValue.match(/^[\s\u3000]*/)?.[0] ?? ''
      paragraphWhitespacePrefixes.set(paragraph, prefix)
    }

    const content = textNode.nodeValue.replace(/^[\s\u3000]+/, '')
    textNode.nodeValue = normalize ? content : `${prefix}${content}`
  }
}

export function normalizeEpubParagraphWhitespace(doc: Document): void {
  setEpubParagraphWhitespace(doc, true)
}

export function keepEpubTextAlignment(doc: Document): void {
  const view = doc.defaultView ?? (typeof window === 'undefined' ? null : window)
  if (!view) return

  const elements = Array.from(doc.querySelectorAll('div, p, blockquote, dd'))
  const alignmentClasses = elements.map((element) => {
    const alignment = view.getComputedStyle(element).textAlign
    if (alignment === 'center') return 'aligned-center'
    if (alignment === 'left') return 'aligned-left'
    if (alignment === 'right') return 'aligned-right'
    if (alignment === 'justify') return 'aligned-justify'
    return null
  })

  elements.forEach((element, index) => {
    const alignmentClass = alignmentClasses[index]
    if (alignmentClass) element.classList.add(alignmentClass)
  })
}

export function normalizeEpubDocumentImages(doc: Document, options?: NormalizeEpubDocumentOptions): void {
  const view = doc.defaultView ?? (typeof window === 'undefined' ? null : window)
  if (!view) return

  const vertical = !!doc.body && /^vertical-(?:rl|lr)$/i.test(view.getComputedStyle(doc.body).writingMode)
  if (vertical) {
    doc.documentElement.classList.add('vertical-writing')
    doc.body?.classList.add('vertical-writing')
  }
  const plans = Array.from(doc.querySelectorAll('img')).map((image) => {
    const width = image.getAttribute('width') ?? ''
    const height = image.getAttribute('height') ?? ''
    const widthValue = /^(\d+(?:\.\d+)?)(%|vw)$/i.exec(width)
    const heightValue = /^(\d+(?:\.\d+)?)(%|vh)$/i.exec(height)
    const parent = image.parentElement
    const hasTextSibling = !!parent
      && Array.from(parent.childNodes).some((node) => node.nodeType === Node.TEXT_NODE && !!node.textContent?.trim())
      && Array.from(parent.children).every((child) => child.tagName !== 'BR')
    const computedStyle = view.getComputedStyle(image)
    const keepBaseline = hasTextSibling
      && (computedStyle.verticalAlign === '' || computedStyle.verticalAlign === 'baseline')
    return { image, widthValue, heightValue, hasTextSibling, keepBaseline, vertical }
  })

  for (const { image, widthValue, heightValue, hasTextSibling, keepBaseline, vertical } of plans) {
    if (widthValue && view.innerWidth > 0) {
      image.style.width = String(Number(widthValue[1]) * view.innerWidth / 100) + 'px'
      image.removeAttribute('width')
    }
    if (heightValue && view.innerHeight > 0) {
      image.style.height = String(Number(heightValue[1]) * view.innerHeight / 100) + 'px'
      image.removeAttribute('height')
    }
    if (hasTextSibling) {
      image.classList.add('has-text-siblings')
      if (vertical) image.classList.add('has-text-siblings-vertical')
      if (keepBaseline) image.classList.add('has-text-siblings-baseline')
    }
  }

  for (const rule of Array.from(doc.querySelectorAll('hr'))) {
    if (view.getComputedStyle(rule).backgroundImage !== 'none') rule.classList.add('background-img')
  }

  // Legacy cover float-hack normalization: legacy authoring tools insert a float wedge (.wedge)
  // with negative margin-bottom and a 0em container (.container) wrapping a
  // fixed-height table. In multi-column pagination this collapses the cover into
  // a thin horizontal strip. Reset them to normal flow and auto heights.
  for (const wedge of Array.from(doc.querySelectorAll('.wedge'))) {
    ;(wedge as HTMLElement).style.setProperty('display', 'none', 'important')
    const parent = wedge.parentElement
    if (parent) {
      for (const container of Array.from(parent.querySelectorAll('.container'))) {
        ;(container as HTMLElement).style.setProperty('height', 'auto', 'important')
        ;(container as HTMLElement).style.setProperty('min-height', 'auto', 'important')
        ;(container as HTMLElement).style.setProperty('position', 'static', 'important')
        const table = container.querySelector('table')
        if (table) {
          table.style.setProperty('height', 'auto', 'important')
          for (const cell of Array.from(table.querySelectorAll('tr, td, th'))) {
            ;(cell as HTMLElement).style.setProperty('height', 'auto', 'important')
          }
        }
      }
    }
  }

  for (const container of Array.from(doc.querySelectorAll('.container'))) {
    const table = container.querySelector('table')
    if (table && table.querySelector('img')) {
      ;(container as HTMLElement).style.setProperty('height', 'auto', 'important')
      ;(container as HTMLElement).style.setProperty('min-height', 'auto', 'important')
      ;(container as HTMLElement).style.setProperty('position', 'static', 'important')
      table.style.setProperty('height', 'auto', 'important')
      for (const cell of Array.from(table.querySelectorAll('tr, td, th'))) {
        ;(cell as HTMLElement).style.setProperty('height', 'auto', 'important')
      }
    }
  }

  // Ensure embedded media (e.g. legacy video markup) expose native
  // playback controls, metadata-only preloading, and click-to-play when authoring markup omits them.
  for (const video of Array.from(doc.querySelectorAll('video'))) {
    // Clean-reading markup keeps hidden media nodes to preserve EPUB CFI paths;
    // wrapping one would leave the empty black player placeholder visible.
    if (video.hasAttribute('data-bd-clean-hidden')) continue

    const isDeferred = !video.src && Boolean(
      video.dataset.bdDeferredSrc
      || video.querySelector('[data-bd-deferred-src]')?.getAttribute('data-bd-deferred-src')
    )
    if (!video.hasAttribute('controls') && !isDeferred) {
      video.setAttribute('controls', '')
      video.controls = true
    }
    if (!video.hasAttribute('playsinline')) {
      video.setAttribute('playsinline', '')
    }
    video.setAttribute('preload', 'metadata')
    video.preload = 'metadata'

    if (!video.hasAttribute('controlslist')) {
      video.setAttribute('controlslist', 'nodownload noplaybackrate')
    }

    // Assigned in the deferred-media branch below; the click handlers close
    // over it and invoke it once the user asks to play.
    let startDeferredFetch: (() => void) | undefined

    // Wrap video in card container with frosted-glass center play button overlay
    let wrapper = video.parentElement?.classList.contains('bd-video-wrapper')
      ? (video.parentElement as HTMLElement)
      : null

    if (!wrapper && video.parentNode) {
      wrapper = doc.createElement('div')
      wrapper.className = 'bd-video-wrapper'
      const hasPosterOrSrc = video.hasAttribute('poster') || Boolean(video.src)
      if (!hasPosterOrSrc) wrapper.classList.add('is-empty-placeholder')
      video.parentNode.insertBefore(wrapper, video)
      wrapper.appendChild(video)
    }

    if (wrapper) {
      // Clean up any extraneous duplicate play buttons within this wrapper
      const existingBtns = Array.from(wrapper.querySelectorAll('.bd-video-play-btn'))
      for (let i = 1; i < existingBtns.length; i++) {
        existingBtns[i].remove()
      }

      let playBtn = existingBtns[0] as HTMLButtonElement | undefined
      if (!playBtn) {
        playBtn = doc.createElement('button')
        playBtn.className = 'bd-video-play-btn'
        playBtn.type = 'button'
        playBtn.setAttribute('aria-label', 'Play')

        const svg = doc.createElementNS('http://www.w3.org/2000/svg', 'svg')
        svg.setAttribute('viewBox', '0 0 24 24')
        svg.setAttribute('width', '28')
        svg.setAttribute('height', '28')
        const polygon = doc.createElementNS('http://www.w3.org/2000/svg', 'polygon')
        polygon.setAttribute('points', '6,3 20,12 6,21')
        polygon.setAttribute('fill', 'white')
        svg.appendChild(polygon)
        playBtn.appendChild(svg)

        playBtn.addEventListener('click', (e) => {
          e.stopPropagation()
          e.preventDefault()
          if (startDeferredFetch && !video.src) {
            video.dataset.bdMediaPlayIntent = 'true'
            startDeferredFetch()
            return
          }
          if (video.paused) {
            void video.play().catch(() => {})
          } else {
            video.pause()
          }
        })

        wrapper.appendChild(playBtn)
      }

      if (wrapper.classList.contains('is-media-loading') || wrapper.classList.contains('is-media-error')) {
        playBtn.style.setProperty('display', 'none', 'important')
        playBtn.setAttribute('aria-hidden', 'true')
      }

      video.addEventListener('play', () => wrapper?.classList.add('is-playing'))
      video.addEventListener('pause', () => wrapper?.classList.remove('is-playing'))
      video.addEventListener('ended', () => wrapper?.classList.remove('is-playing'))
      if (!video.paused) wrapper.classList.add('is-playing')
    }

    // Resolve heavy media in the background after the chapter has had one task
    // boundary to paint its text. A chapter iframe is sized to its full
    // document, so an IntersectionObserver would effectively eager-load every
    // media element while still making the behavior depend on iframe layout.
    const deferredSrc = video.dataset.bdDeferredSrc
      || video.querySelector('[data-bd-deferred-src]')?.getAttribute('data-bd-deferred-src')

    if (!video.src && deferredSrc && wrapper) {
      const isJsdom = typeof navigator !== 'undefined' && navigator.userAgent.includes('jsdom')
      let loadGeneration = 0
      let fadeTimer: ReturnType<typeof setTimeout> | null = null
      const showMediaFailure = () => {
        if (!video.isConnected || video.dataset.bdMediaErrorHandled === 'true') return
        loadGeneration += 1
        if (fadeTimer !== null) clearTimeout(fadeTimer)
        fadeTimer = null
        video.dataset.bdMediaErrorHandled = 'true'
        wrapper?.classList.remove('is-media-loading')
        wrapper?.classList.add('is-media-error')
        wrapper?.querySelector('.bd-video-spinner')?.remove()
        delete video.dataset.bdMediaFetchStarted
        delete video.dataset.bdMediaPlayIntent

        const btn = wrapper?.querySelector('.bd-video-play-btn') as HTMLElement | null
        if (btn) {
          btn.style.setProperty('display', 'none', 'important')
          btn.setAttribute('aria-hidden', 'true')
        }

        let errorBadge = wrapper?.querySelector('.bd-video-error-badge') as HTMLButtonElement | null
        if (!errorBadge && wrapper) {
          errorBadge = doc.createElement('button')
          errorBadge.className = 'bd-video-error-badge'
          errorBadge.type = 'button'
          errorBadge.setAttribute('aria-label', 'Retry loading media')
          const icon = doc.createElement('span')
          icon.className = 'bd-video-error-icon'
          icon.textContent = '!'
          const text = doc.createElement('span')
          text.className = 'bd-video-error-text'
          text.textContent = '媒体加载失败，点击重试'
          errorBadge.appendChild(icon)
          errorBadge.appendChild(text)
          errorBadge.addEventListener('click', (e) => {
            e.stopPropagation()
            e.preventDefault()
            errorBadge?.remove()
            wrapper?.classList.remove('is-media-error')
            video.removeAttribute('src')
            video.querySelector('source')?.removeAttribute('src')
            delete video.dataset.bdMediaErrorHandled
            startFetch()
          })
          wrapper.appendChild(errorBadge)
        }
        options?.onMediaError?.({
          sectionIndex: options.sectionIndex ?? 0,
          kind: 'video',
          src: deferredSrc,
        })
      }
      const startFetch = () => {
        if (video.dataset.bdMediaFetchStarted || video.src) return
        if (fadeTimer !== null) clearTimeout(fadeTimer)
        fadeTimer = null
        const generation = ++loadGeneration
        video.dataset.bdMediaFetchStarted = 'true'
        delete video.dataset.bdMediaErrorHandled
        wrapper.classList.add('is-media-loading')
        wrapper.classList.remove('is-media-error')
        wrapper.querySelector('.bd-video-error-badge')?.remove()

        if (video.hasAttribute('controls')) {
          video.removeAttribute('controls')
          video.controls = false
        }

        const playBtn = wrapper.querySelector('.bd-video-play-btn') as HTMLElement | null
        if (playBtn) {
          playBtn.style.setProperty('display', 'none', 'important')
          playBtn.setAttribute('aria-hidden', 'true')
        }

        let spinner = wrapper.querySelector('.bd-video-spinner')
        if (!spinner) {
          spinner = doc.createElement('div')
          spinner.className = 'bd-video-spinner'
          spinner.setAttribute('aria-label', 'Loading media')
          const ring = doc.createElement('div')
          ring.className = 'bd-video-spinner-ring'
          const label = doc.createElement('span')
          label.className = 'bd-video-spinner-label'
          label.textContent = '媒体加载中...'
          spinner.appendChild(ring)
          spinner.appendChild(label)
          wrapper.appendChild(spinner)
        }

        if (options?.section?.loadHref) {
          options.section.loadHref(deferredSrc)
            .then((blobUrl: string) => {
              if (!video.isConnected || generation !== loadGeneration) return
              const firstSource = video.querySelector('source')
              if (firstSource) {
                firstSource.src = blobUrl
                firstSource.removeAttribute('data-bd-deferred-src')
              }
              video.src = blobUrl
              video.removeAttribute('data-bd-deferred-src')
              wrapper?.classList.remove('is-empty-placeholder')

              const finishLoading = (immediate = false) => {
                if (!video.isConnected || generation !== loadGeneration || video.dataset.bdMediaErrorHandled === 'true') return
                if (!video.hasAttribute('controls')) {
                  video.setAttribute('controls', '')
                  video.controls = true
                }
                const restorePlayBtn = () => {
                  if (!video.isConnected || generation !== loadGeneration || video.dataset.bdMediaErrorHandled === 'true') return
                  wrapper?.classList.remove('is-media-loading')
                  const btn = wrapper?.querySelector('.bd-video-play-btn') as HTMLElement | null
                  if (btn) {
                    btn.style.removeProperty('display')
                    btn.removeAttribute('aria-hidden')
                  }
                }

                if (immediate || isJsdom) {
                  spinner?.remove()
                  restorePlayBtn()
                } else if (spinner) {
                  spinner.classList.add('is-fade-out')
                  const timer = setTimeout(() => {
                    if (fadeTimer === timer) fadeTimer = null
                    if (generation !== loadGeneration || video.dataset.bdMediaErrorHandled === 'true') return
                    spinner?.remove()
                    restorePlayBtn()
                  }, 250)
                  fadeTimer = timer
                } else {
                  restorePlayBtn()
                }

                if (video.dataset.bdMediaPlayIntent) {
                  delete video.dataset.bdMediaPlayIntent
                  void video.play().catch(() => {})
                }
              }

              if (video.readyState >= 2 || isJsdom) {
                finishLoading(true)
              } else {
                let finished = false
                const onReady = () => {
                  if (finished) return
                  finished = true
                  video.removeEventListener('loadeddata', onReady)
                  video.removeEventListener('canplay', onReady)
                  clearTimeout(timer)
                  finishLoading()
                }
                video.addEventListener('loadeddata', onReady)
                video.addEventListener('canplay', onReady)
                const timer = setTimeout(onReady, 1200)
              }
            })
            .catch(() => {
              if (generation === loadGeneration) showMediaFailure()
            })
        }
      }
      video.addEventListener('error', () => {
        if (video.dataset.bdMediaFetchStarted === 'true') showMediaFailure()
      })
      startDeferredFetch = startFetch
      const mediaWindow = (video.ownerDocument as Document | null)?.defaultView ?? view
      if (mediaWindow) mediaWindow.setTimeout(startFetch, 0)
      else startFetch()
    } else {
      // Directly bind the first source's blob URL to the video element if unset.
      const firstSource = video.querySelector('source')
      if (firstSource?.src && !video.src) {
        video.src = firstSource.src
      }
    }

    if (!video.dataset.bdMediaNormalized) {
      video.dataset.bdMediaNormalized = 'true'
      // Click-to-play on video body: native desktop browsers do not play when
      // clicking the video canvas/poster. Clicking the upper body toggles playback,
      // while preserving clicks on the bottom 48px native control bar (scrubber/volume/fullscreen).
      video.addEventListener('click', (e) => {
        const rect = video.getBoundingClientRect()
        if (e.clientY > rect.bottom - 48) return
        e.preventDefault()
        if (video.paused) {
          if (startDeferredFetch && !video.src) {
            video.dataset.bdMediaPlayIntent = 'true'
            startDeferredFetch()
          } else {
            void video.play().catch(() => {})
          }
        } else {
          video.pause()
        }
      })
    }
  }
  for (const audio of Array.from(doc.querySelectorAll('audio'))) {
    if (!audio.hasAttribute('controls')) {
      audio.setAttribute('controls', '')
      audio.controls = true
    }
    audio.setAttribute('preload', 'metadata')
    audio.preload = 'metadata'

    const deferredAudioSrc = audio.dataset.bdDeferredSrc
      || audio.querySelector('[data-bd-deferred-src]')?.getAttribute('data-bd-deferred-src')

    if (!audio.src && deferredAudioSrc && options?.section?.loadHref) {
      const loadMediaHref = options.section.loadHref
      const startFetch = () => {
        if (audio.dataset.bdMediaFetchStarted || audio.src) return
        audio.dataset.bdMediaFetchStarted = 'true'
        audio.classList.add('bd-audio-loading')
        loadMediaHref(deferredAudioSrc)
          .then((blobUrl: string) => {
            if (!audio.isConnected) return
            const firstSource = audio.querySelector('source')
            if (firstSource) {
              firstSource.src = blobUrl
              firstSource.removeAttribute('data-bd-deferred-src')
            }
            audio.src = blobUrl
            audio.removeAttribute('data-bd-deferred-src')
            audio.classList.remove('bd-audio-loading')
          })
          .catch((_err: unknown) => {
            if (!audio.isConnected) return
            audio.classList.remove('bd-audio-loading')
            options?.onMediaError?.({
              sectionIndex: options.sectionIndex ?? 0,
              kind: 'audio',
              src: deferredAudioSrc,
            })
          })
      }
      const mediaWindow = (audio.ownerDocument as Document | null)?.defaultView ?? view
      if (mediaWindow) mediaWindow.setTimeout(startFetch, 0)
      else startFetch()
      // Native control clicks may not surface on the element, but a tap on its
      // box should still start the fetch if the scheduled task has not run.
      audio.addEventListener('click', () => { if (!audio.src) startFetch() })
    } else {
      const firstSource = audio.querySelector('source')
      if (firstSource?.src && !audio.src) {
        audio.src = firstSource.src
      }
    }
  }
}

// Local/offline search results per (book, query, mode, conversion, replacements):
// re-searching the same term in a session skips the per-chapter matching pass
// (online server books use `searchOnline` before consulting this cache). Survives
// leaving and re-entering the book (parseCache lifecycle), capped by LRU.
const SEARCH_CACHE_MAX = 20
const SEARCH_CHAPTER_CONCURRENCY = 4
interface SearchCacheEntry {
  results: SearchResult[]
  matches: Map<number, SearchMatch[]>
  matchTexts: Map<number, string[]>
  status: SearchStatus
}
const searchCache = new Map<string, SearchCacheEntry>()

// Kept pure for unit tests: a known size at or under the threshold downloads
// whole; an unknown size (HEAD missing/failed) keeps the Range-first default.
export function selectZipLoadStrategy(size: number | null): ZipLoadStrategy {
  return size !== null && size <= FULL_DOWNLOAD_MAX_BYTES ? 'full' : 'range'
}

// The URL is same-origin, so fetch sends the auth cookie by default.
async function probeFileSize(url: string): Promise<number | null> {
  try {
    const res = await fetch(url, { method: 'HEAD' })
    const length = Number(res.headers.get('content-length'))
    return res.ok && Number.isFinite(length) && length > 0 ? length : null
  } catch {
    return null
  }
}

// Compatibility fallback when manifest/entry loading is unavailable: opens the
// epub zip through HTTP range requests (reading the central directory from the
// file tail and pulling entry bytes lazily). Small books skip Range and
// download whole; the whole-file path is also the fallback when the server does
// not speak Range.
async function openZipEntryMap(url: string, foliate: any, bookSize?: number) {
  // Book.size already rides on the book-detail response, so the HEAD probe is
  // only paid when it is missing — one less serial RTT before first paint
  const size = bookSize ?? await probeFileSize(url)
  if (selectZipLoadStrategy(size) === 'full') {
    return openZipFromWholeFile(url, foliate)
  }
  try {
    zipConfigure({ useWebWorkers: false, chunkSize: RANGE_CHUNK_SIZE })
    // The init probe (Range: bytes=0-0) throws ERR_HTTP_RANGE when the server
    // ignores Range, which lands us in the fallback below.
    const reader = new ZipReader(new HttpReader(url, { useRangeHeader: true }))
    const entries: any[] = await reader.getEntries()
    return {
      map: createZipEntryMap(entries),
      entries,
      TextWriter: ZipTextWriter,
      BlobWriter: ZipBlobWriter,
    }
  } catch (err) {
    console.warn('[FoliateReader] range loading unavailable, falling back to full download:', err)
    return openZipFromWholeFile(url, foliate)
  }
}

export async function openZipFromWholeFile(url: string, foliate: any) {
  const { configure, ZipReader: VendoredZipReader, BlobReader, TextWriter, BlobWriter } = foliate
  const ac = new AbortController()
  const timeoutId = setTimeout(() => ac.abort(), 60000)
  let file: Blob
  try {
    const res = await fetch(url, { signal: ac.signal })
    if (!res.ok) throw new Error(`fetch epub failed: ${res.status} ${res.statusText}`)
    file = await res.blob()
    const expected = res.headers.get('content-length')
    const encoding = res.headers.get('content-encoding')
    const isEncoded = encoding !== null && encoding !== '' && encoding.toLowerCase() !== 'identity'
    if (!isEncoded && expected !== null && file.size !== Number(expected)) {
      throw new Error('Incomplete EPUB response')
    }
  } finally {
    clearTimeout(timeoutId)
  }
  configure({ useWebWorkers: false })
  const reader = new VendoredZipReader(new BlobReader(file))
  const entries: any[] = await reader.getEntries()
  return {
    map: createZipEntryMap(entries),
    entries,
    TextWriter,
    BlobWriter,
  }
}

// Chapter text memo: the paginator clears the Loader's object-URL cache when
// it unloads a section (paginator.js), so loadText is re-invoked for chapters
// the user already read. Caching the resolved text per href makes revisits
// local across both the manifest/entry path and the zip/Range fallback paths.
// The memo stores raw (unconverted) text; Chinese conversion happens
// downstream on the Loader's data event. Promises are stored to dedupe
// concurrent loads, and the memo lives inside the book's loader closures, so
// it is GC'd when the parse cache evicts the book.
const TEXT_MEMO_MAX = 20

export type MemoizedLoadText = ((name: string, signal?: AbortSignal) => Promise<string | null>) & {
  has: (name: string) => boolean
}

export function memoizeLoadText(
  loadText: (name: string, signal?: AbortSignal) => Promise<string | null> | string | null,
  assertReadable?: () => void,
): MemoizedLoadText {
  const memo = new Map<string, {
    promise: Promise<string | null>
    resolved: boolean
    controller: AbortController
    consumers: number
    hasUncancellableConsumer: boolean
    settled: boolean
  }>()
  const memoized = (name: string, signal?: AbortSignal) => {
    assertReadable?.()
    if (signal?.aborted) return Promise.reject(signal.reason ?? new DOMException('Reader text request was cancelled', 'AbortError'))
    let cached = memo.get(name)
    if (cached) {
      // refresh recency
      memo.delete(name)
      memo.set(name, cached)
    } else {
      cached = {
        promise: null as unknown as Promise<string | null>, resolved: false,
        controller: new AbortController(), consumers: 0, hasUncancellableConsumer: false, settled: false,
      }
      const entry = cached
      entry.promise = Promise.resolve()
        .then(() => loadText(name, entry.controller.signal))
        .then((value) => {
          entry.settled = true
          entry.resolved = value !== null
          return value
        })
        .catch((error) => {
          entry.settled = true
          if (memo.get(name) === entry) memo.delete(name)
          throw error
        })
      void entry.promise.catch(() => {})
      memo.set(name, entry)
      while (memo.size > TEXT_MEMO_MAX) {
        const oldest = memo.keys().next().value
        if (oldest === undefined) break
        memo.delete(oldest)
      }
    }
    if (!signal) {
      cached.hasUncancellableConsumer = true
      return cached.promise
    }
    const entry = cached
    entry.consumers += 1
    return new Promise<string | null>((resolve, reject) => {
      let settled = false
      const release = () => {
        if (settled) return
        settled = true
        signal.removeEventListener('abort', onAbort)
        entry.consumers = Math.max(0, entry.consumers - 1)
        if (!entry.settled && entry.consumers === 0 && !entry.hasUncancellableConsumer) {
          if (memo.get(name) === entry) memo.delete(name)
          entry.controller.abort(new DOMException('Reader text has no remaining consumers', 'AbortError'))
        }
      }
      const onAbort = () => {
        release()
        reject(signal.reason ?? new DOMException('Reader text request was cancelled', 'AbortError'))
      }
      signal.addEventListener('abort', onAbort, { once: true })
      entry.promise.then(
        (value) => { if (!settled) { release(); resolve(value) } },
        (error) => { if (!settled) { release(); reject(error) } },
      )
    })
  }
  // Only resolved, non-missing text is warm. A prefetch inserts its promise
  // immediately, so treating every map entry as warm hides the spinner while
  // the paginator has already blanked the old section.
  memoized.has = (name: string) => memo.get(name)?.resolved === true
  return memoized
}

const RESOURCE_BLOB_CACHE_MAX_ENTRIES = 256
const RESOURCE_BLOB_CACHE_MAX_BYTES = 64 * 1024 * 1024

interface ResourceBlobCacheEntry {
  promise: Promise<Blob | null>
  size: number
  ready: boolean
  controller: AbortController
  consumers: number
  hasUncancellableConsumer: boolean
  settled: boolean
}

const resourceBlobCache = new Map<string, ResourceBlobCacheEntry>()
let resourceBlobCacheBytes = 0

function evictResourceBlobCache() {
  while (resourceBlobCache.size > RESOURCE_BLOB_CACHE_MAX_ENTRIES
    || resourceBlobCacheBytes > RESOURCE_BLOB_CACHE_MAX_BYTES) {
    const oldest = resourceBlobCache.entries().next().value as [string, ResourceBlobCacheEntry] | undefined
    if (!oldest) break
    const [key, entry] = oldest
    resourceBlobCache.delete(key)
    resourceBlobCacheBytes -= entry.size
  }
}

// One controlled fallback per cached parse. Evicting the parse entry removes
// the marker so reopening probes the shared index again.
const fallbackReaderContent = new Set<string>()

function evictParseCache(cacheKey: string): void {
  const entry = parseCache.get(cacheKey)
  if (entry) {
    entry.evicted = true
    parseCache.delete(cacheKey)
    entry.release?.()
  }
  fallbackReaderContent.delete(cacheKey)
}

function clearReaderRuntimeCaches(): void {
  for (const key of [...parseCache.keys()]) evictParseCache(key)
  searchCache.clear()
  resourceBlobCache.clear()
  resourceBlobCacheBytes = 0
  fallbackReaderContent.clear()
}

onSessionScopeChange(clearReaderRuntimeCaches)

export type MemoizedLoadBlob = (name: string, type?: string, signal?: AbortSignal) => Promise<Blob | null>
export function memoizeLoadBlob(
  cacheKey: string,
  loadBlob: (name: string, type?: string, signal?: AbortSignal) => Promise<Blob | null> | Blob | null,
  assertReadable?: () => void,
): MemoizedLoadBlob {
  return (name, type, signal) => {
    assertReadable?.()
    if (signal?.aborted) return Promise.reject(signal.reason ?? new DOMException('Reader resource request was cancelled', 'AbortError'))
    const key = `${cacheKey}\u0000${name}`
    let entry = resourceBlobCache.get(key)
    if (!entry) {
      entry = {
        promise: null as unknown as Promise<Blob | null>, size: 0, ready: false,
        controller: new AbortController(), consumers: 0, hasUncancellableConsumer: false, settled: false,
      }
      const currentEntry = entry
      currentEntry.promise = Promise.resolve()
        .then(() => loadBlob(name, type, currentEntry.controller.signal))
        .then((blob) => {
          currentEntry.settled = true
          if (!blob) {
            if (resourceBlobCache.get(key) === currentEntry) resourceBlobCache.delete(key)
            return null
          }
          if (resourceBlobCache.get(key) === currentEntry) {
            currentEntry.size = blob.size
            currentEntry.ready = true
            resourceBlobCacheBytes += currentEntry.size
            evictResourceBlobCache()
          }
          return blob
        })
        .catch((error) => {
          currentEntry.settled = true
          if (resourceBlobCache.get(key) === currentEntry) resourceBlobCache.delete(key)
          throw error
        })
      void currentEntry.promise.catch(() => {})
      resourceBlobCache.set(key, currentEntry)
      evictResourceBlobCache()
    } else {
      resourceBlobCache.delete(key)
      resourceBlobCache.set(key, entry)
    }
    if (!signal) {
      entry.hasUncancellableConsumer = true
      return entry.promise
    }
    const sharedEntry = entry
    sharedEntry.consumers += 1
    return new Promise<Blob | null>((resolve, reject) => {
      let settled = false
      const release = () => {
        if (settled) return
        settled = true
        signal.removeEventListener('abort', onAbort)
        sharedEntry.consumers = Math.max(0, sharedEntry.consumers - 1)
        if (!sharedEntry.settled && sharedEntry.consumers === 0 && !sharedEntry.hasUncancellableConsumer) {
          if (resourceBlobCache.get(key) === sharedEntry) resourceBlobCache.delete(key)
          sharedEntry.controller.abort(new DOMException('Reader resource has no remaining consumers', 'AbortError'))
        }
      }
      const onAbort = () => {
        release()
        reject(signal.reason ?? new DOMException('Reader resource request was cancelled', 'AbortError'))
      }
      signal.addEventListener('abort', onAbort, { once: true })
      sharedEntry.promise.then(
        (blob) => { if (!settled) { release(); resolve(blob) } },
        (error) => { if (!settled) { release(); reject(error) } },
      )
    })
  }
}

function isMemoizedLoadBlobReady(cacheKey: string, name: string): boolean {
  const key = `${cacheKey}\u0000${name}`
  const entry = resourceBlobCache.get(key)
  if (!entry?.ready) return false
  resourceBlobCache.delete(key)
  resourceBlobCache.set(key, entry)
  return true
}

// Attached once per book (the parse cache hands the same book object to
// successive view mounts), mirroring the transformedBooks guard below.
const prefetchAttachedBooks = new WeakSet<object>()

// Pre-decompresses the sections adjacent to the current one so a chapter
// switch is served from the text memo instead of the network/inflate path.
// Also exposes the memoized loadText as `book.loadSectionText` so the book
// search (lib/book-search.ts) reads raw section markup through the same memo.
export function attachTextPrefetch(
  book: any,
  loadText: (name: string) => Promise<unknown>,
  prefetchTexts?: (paths: Iterable<string>) => void,
  loadSearchText?: (name: string, signal?: AbortSignal) => Promise<unknown>,
) {
  if (!book || prefetchAttachedBooks.has(book)) return
  prefetchAttachedBooks.add(book)
  book.loadSectionText = loadSearchText ?? loadText
  book.textPrefetch = (index: number) => {
    const paths = forwardTextPaths(book.sections ?? [], index)
    if (prefetchTexts) {
      prefetchTexts(paths)
      return
    }
    // The Range compatibility path has no reader session to enforce the byte window.
    const next = paths.next()
    if (!next.done) Promise.resolve(loadText(next.value)).catch(() => {})
  }
}

export function canUseCleanReading(bookFormat: BookFormat, layout?: string): boolean {
  return bookFormat === 'epub' && layout !== 'pre-paginated'
}

function manifestSizeLookup(entries: ReaderManifestEntry[]): (name: string) => number {
  const sizes = new Map<string, number>()
  for (const entry of entries) {
    sizes.set(entry.path, entry.size)
    const lower = entry.path.toLowerCase()
    if (!sizes.has(lower)) sizes.set(lower, entry.size)
  }
  return (name: string) => sizes.get(name) ?? sizes.get(name.toLowerCase()) ?? 0
}

async function openManifestBook(
  url: string,
  foliate: any,
  cacheKey: string,
  cleanReading: boolean,
): Promise<any> {
  const { manifest, epoch, accountScope } = await fetchReaderManifest(url)
  const session = new ReaderContentSession(manifest, accountScope, epoch, url, cleanReading)
  try {
    const entries = manifest.entries.map((entry) => ({
      filename: entry.path,
      uncompressedSize: entry.size,
      compressedSize: entry.compressedSize,
    }))
    const getSize = manifestSizeLookup(manifest.entries)
    const loadText = memoizeLoadText((name: string, signal?: AbortSignal) => session.loadText(name, 'foreground', signal), () => session.assertReadable())
    let cleanResources = false
    const loadBlob = memoizeLoadBlob(cacheKey, (name: string, type?: string, signal?: AbortSignal) => {
      if (cleanResources && shouldSkipCleanReadingResource(type, name)) return null
      return session.loadBlob(name, type, 'foreground', signal)
    }, () => session.assertReadable())
    const book = await new foliate.EPUB({
      entries,
      loadText,
      loadBlob,
      getSize,
      assertReadable: () => session.assertReadable(),
      isBlobCached: (name: string) => isMemoizedLoadBlobReady(cacheKey, name),
    }).init()
    cleanResources = cleanReading && canUseCleanReading('epub', book?.rendition?.layout)
    session.setResourcePrefetchFilter(cleanResources ? shouldSkipCleanReadingResource : null)
    attachBookDataTransform(book, cleanResources, (name) => session.mediaUrl(name))
    attachTextPrefetch(book, loadText, (paths) => session.prefetchTextWindow(paths), (name, signal) => session.loadText(name, 'search', signal))
    book.contentSession = session
    book.contentSource = 'manifest'
    return book
  } catch (error) {
    session.destroy()
    throw error
  }
}

async function loadFoliateScript(): Promise<any> {
  if (typeof window === 'undefined') throw new Error('FoliateReader requires a browser environment')
  const existing = (window as any).FoliateReader
  if (existing) return existing
  try {
    const dynamicImport = new Function('url', 'return import(url)') as (url: string) => Promise<Record<string, unknown>>
    const mod = await dynamicImport('/foliate-js/reader-entry.js')
    const foliate = (window as any).FoliateReader ?? mod?.FoliateReader
    if (!foliate) throw new Error('FoliateReader global not set — module may have thrown during evaluation')
    return foliate
  } catch (error) {
    console.error('[FoliateReader] dynamic import error:', error)
    throw error
  }
}

export async function warmRemotePublication(
  url: string, size: number | undefined, cleanReading: boolean, path: string | undefined, signal: AbortSignal,
): Promise<void> {
  const epoch = getSessionEpoch()
  const foliate = await loadFoliateScript()
  if (signal.aborted || epoch !== getSessionEpoch()) return
  const book = await getParsedBook(url, foliate, size, cleanReading)
  if (signal.aborted || epoch !== getSessionEpoch() || !path || !(book.contentSession instanceof ReaderContentSession)) return
  if (book.sections?.some((section: { id: string }) => section.id === path)) {
    await book.contentSession.loadText(path, 'foreground', signal)
  }
}

function getParsedBook(url: string, foliate: any, bookSize?: number, cleanReading = false): Promise<any> {
  const cacheKey = `${url}\u0000${cleanReading ? 'clean' : 'normal'}`
  const cached = parseCache.get(cacheKey)
  if (cached) {
    // refresh recency
    parseCache.delete(cacheKey)
    parseCache.set(cacheKey, cached)
    return cached.promise.then((book) => {
      const session = book?.contentSession
      if (session instanceof ReaderContentSession) {
        try {
          session.assertReadable()
          if (session.hasRevisionChanged) {
            throw new ReaderContentError('READER_REVISION_CHANGED', 'Reader content revision changed', 409)
          }
        } catch {
          if (parseCache.get(cacheKey) === cached) evictParseCache(cacheKey)
          return getParsedBook(url, foliate, bookSize, cleanReading)
        }
        consumePreparedReaderContentText(session)
      }
      return book
    })
  }
  const sessionEpoch = getSessionEpoch()
  const entry: ParseCacheEntry = { promise: null as unknown as Promise<any> }
  const promise = (async () => {
    if (!fallbackReaderContent.has(cacheKey)) {
      try {
        const book = await openManifestBook(url, foliate, cacheKey, cleanReading)
        if (book?.contentSession instanceof ReaderContentSession && parseCache.get(cacheKey) === entry && !entry.evicted) {
          // Hold a cache-level lease so leaving the reader does not destroy the
          // session's in-memory chapter/resource caches until LRU eviction or invalidation.
          entry.release = book.contentSession.retain()
        }
        return book
      } catch (error) {
        if (!canFallbackReaderContent(error)) throw error
        fallbackReaderContent.add(cacheKey)
        console.warn('[FoliateReader] shared reader content unavailable; using the Range fallback:', error)
      }
    }

    const { EPUB } = foliate
    const { map, entries, TextWriter, BlobWriter } = await openZipEntryMap(url, foliate, bookSize)

    const load = (fn: (entry: any, type?: string) => any) => (name: string, type?: string) => {
      const entry = map.get(name)
      return entry ? fn(entry, type) : null
    }

    const loadEntryData = async (entry: any, createWriter: () => any) => {
      for (let attempt = 0; attempt <= ENTRY_FETCH_RETRY_COUNT; attempt++) {
        try {
          return await entry.getData(createWriter(), {
            signal: AbortSignal.timeout(ENTRY_FETCH_TIMEOUT_MS),
          })
        } catch (error) {
          if (attempt >= ENTRY_FETCH_RETRY_COUNT || !isRetryableEntryError(error)) throw error
          console.warn(`[FoliateReader] retrying entry load: ${entry.filename}`, error)
        }
      }
      return null
    }
    // memo (this mount) → IndexedDB (cross-session, account+revision scoped)
    // → network. Only reached on a miss, so reopen reloads nothing that was
    // cached before; imported TXT artifacts use the same EPUB loading path.
    const loadText = memoizeLoadText(withTextCache(
      load((entry: any) => loadEntryData(entry, () => new TextWriter())),
      {
        namespace: chapterTextNamespaceFromUrl(url, getContentAccountScope()),
        canWrite: () => getSessionEpoch() === sessionEpoch,
      },
    ))
    let cleanResources = false
    const loadBlob = memoizeLoadBlob(cacheKey, (name: string, type?: string) => {
      if (cleanResources && shouldSkipCleanReadingResource(type, name)) return null
      return load((entry: any, entryType?: string) =>
        loadEntryData(entry, () => new BlobWriter(entryType)))(name, type)
    })
    const getSize = (name: string) => map.get(name)?.uncompressedSize ?? 0

    const book = await new EPUB({
      entries,
      loadText,
      loadBlob,
      getSize,
      isBlobCached: (name: string) => isMemoizedLoadBlobReady(cacheKey, name),
    }).init()
    cleanResources = cleanReading && canUseCleanReading('epub', book?.rendition?.layout)
    attachBookDataTransform(book, cleanResources)
    attachTextPrefetch(book, loadText)
    book.contentSource = 'range'
    return book
  })()
  entry.promise = promise
  // never cache a failure — the next mount must retry
  promise.catch(() => {
    if (parseCache.get(cacheKey) === entry) evictParseCache(cacheKey)
  })
  parseCache.set(cacheKey, entry)
  while (parseCache.size > PARSE_CACHE_MAX) {
    const oldest = parseCache.keys().next().value
    if (oldest === undefined) break
    evictParseCache(oldest)
  }
  return promise
}

// Book data replacements run before foliate parses a section: the Loader
// dispatches a `data` event on book.transformTarget before caching each
// resource URL (epub.js createURL), so replacing detail.data changes the
// cached content. The parse cache reuses the same book object across view
// mounts — track which books already carry the listener to avoid stacking
// duplicates.
const transformedBooks = new WeakSet<object>()

interface FoliateTocItem {
  label?: string
  href?: string
  subitems?: FoliateTocItem[] | null
  [key: string]: unknown
}

const originalTocs = new WeakMap<object, FoliateTocItem[]>()

function cloneToc(items: FoliateTocItem[]): FoliateTocItem[] {
  return items.map((item) => ({
    ...item,
    ...(Array.isArray(item.subitems) ? { subitems: cloneToc(item.subitems) } : {}),
  }))
}

function originalToc(book: object & { toc?: unknown }): FoliateTocItem[] {
  const cached = originalTocs.get(book)
  if (cached) return cached
  const source = Array.isArray(book.toc) ? cloneToc(book.toc as FoliateTocItem[]) : []
  originalTocs.set(book, source)
  return source
}

export async function convertTocLabels(
  items: FoliateTocItem[],
  mode: ChineseConversion,
  rules: TextReplacementRule[] = [],
): Promise<FoliateTocItem[]> {
  // Same activation gate as the content engine (effectiveEnabled ?? enabled):
  // a rule toggled off must not keep transforming TOC labels.
  const activeRules = rules.filter((r) => (r.effectiveEnabled ?? r.enabled) && r.matchType === 'pattern')
  return Promise.all(items.map(async (item) => ({
    ...item,
    ...(typeof item.label === 'string'
      ? { label: await convertChinese(applyTitleReplacements(item.label, activeRules), mode) }
      : {}),
    ...(Array.isArray(item.subitems) ? { subitems: await convertTocLabels(item.subitems, mode, activeRules) } : {}),
  })))
}

async function applyTocConversion(book: object & { toc?: unknown }, mode: ChineseConversion) {
  if (!Array.isArray(book.toc)) return
  book.toc = await convertTocLabels(originalToc(book), mode, activeReplacements)
}

// The transform listener outlives any single FoliateReader (the parse cache
// keeps the book alive after destroy), so the current mode is module-level and
// updated per book from merged display settings.
let conversionMode: ChineseConversion = 'off'
// Active text-replacement rules, module-level for the same reason
// as conversionMode. Rules are per-book/per-user data, not a global setting,
// so Reader clears them on unmount/book switch to avoid leaking across books.
let activeReplacements: TextReplacementRule[] = []
export function setActiveReplacements(rules: TextReplacementRule[]) {
  activeReplacements = rules
}
// Invalid point-patch reporter (P2): attachBookDataTransform runs outside any
// instance (module-level book listener), so the current instance registers a
// callback here on mount and clears it on destroy — same pattern as the rule
// set above. Without a live reader the report is dropped, which is correct.
let replacementInvalidListener: ((ids: string[]) => void) | null = null
export function setReplacementInvalidListener(fn: ((ids: string[]) => void) | null): () => void {
  replacementInvalidListener = fn
  return () => {
    if (replacementInvalidListener === fn) replacementInvalidListener = null
  }
}
export function reportInvalidReplacementIds(ids: string[]): void {
  replacementInvalidListener?.(ids)
}
// "选中即划": auto-create a highlight the moment a selection settles, keeping
// the toolbar open for restyling. Module-level like conversionMode because the
// selection handlers live on iframe documents owned by the renderer.
let autoMarkSelectionMode = false
export function setAutoMarkSelectionMode(enabled: boolean) {
  autoMarkSelectionMode = enabled
}
// Sentinel for "the replacement-count endpoint does not exist on this server"
// (404 without an error envelope). The only failure that may fall back to the
// client-side whole-book walk; every other failure ends the count.
class ReplacementCountRouteMissingError extends Error {}

const CONVERTIBLE_MEDIA_TYPES = new Set(['application/xhtml+xml', 'text/html'])

function attachBookDataTransform(book: any, cleanReading = false, mediaUrl?: (path: string) => string) {
  const target = book?.transformTarget as EventTarget | undefined
  if (!target || transformedBooks.has(book)) return
  transformedBooks.add(book)
  const isFixedLayout = book?.rendition?.layout === 'pre-paginated'
  target.addEventListener('load', (event: Event) => {
    const detail = (event as CustomEvent).detail
    const type = typeof detail?.type === 'string' ? detail.type.toLowerCase() : ''
    if (mediaUrl && (type.startsWith('audio/') || type.startsWith('video/')) && typeof detail?.href === 'string') {
      detail.allow = true
      detail.url = mediaUrl(detail.href)
      return
    }
    if (!cleanReading || isFixedLayout) return
    if (!shouldSkipCleanReadingResource(detail?.type, detail?.href)) return
    // Loader.loadItem checks this event before touching loadBlob. Returning a
    // tiny data URL keeps dynamic resource observation ordered without reading
    // the omitted ZIP entry or accidentally treating a body link as media.
    detail.allow = true
    detail.url = 'data:text/plain,'
  })
  target.addEventListener('data', (event: Event) => {
    const detail = (event as CustomEvent).detail
    const mediaType = typeof detail?.type === 'string' ? detail.type.toLowerCase() : ''
    const isMarkup = CONVERTIBLE_MEDIA_TYPES.has(mediaType)
    const isStylesheet = mediaType === 'text/css'
    const applySecurityTransform = !book.publicationMarkupSecured && ['application/xhtml+xml', 'text/html', 'image/svg+xml'].includes(mediaType)
    const applyBookStyleTransform = !isFixedLayout && !cleanReading && (isMarkup || isStylesheet)
    const applyMarkupTransform = isMarkup && (cleanReading || conversionMode !== 'off' || activeReplacements.length > 0)
    if (!applyBookStyleTransform && !applyMarkupTransform && !applySecurityTransform) return
    const mode = conversionMode
    const rules = activeReplacements
    const docType = mediaType as DOMParserSupportedType
    const viewportWidth = typeof window === 'undefined' ? 0 : window.innerWidth
    const viewportHeight = typeof window === 'undefined' ? 0 : window.innerHeight
    const fontScale = typeof navigator !== 'undefined' && /android|iphone|ipad|ipod|mobile/i.test(navigator.userAgent)
      ? 1.25
      : 1
    const themeBg = typeof document === 'undefined'
      ? ''
      : getComputedStyle(document.documentElement).getPropertyValue('--bd-read-bg').trim()
    const darkTheme = themeBg !== '' && !isLightCssColor(themeBg)
    // detail.data may be a promise; the Loader awaits it either way.
    detail.data = Promise.resolve(detail.data).then(async (data: unknown) => {
      if (typeof data !== 'string') return data
      let transformed = applySecurityTransform ? securePublicationMarkup(data, mediaType) : data
      if (applyBookStyleTransform) {
        const transformOptions: EpubStylesheetTransformOptions = {
          darkTheme,
          verticalWriting: /(?:-epub-)?writing-mode\s*:\s*vertical-(?:rl|lr)\b/i.test(data),
        }
        transformed = isStylesheet
          ? transformEpubStylesheet(transformed, viewportWidth, viewportHeight, fontScale, transformOptions)
          : transformEpubMarkup(transformed, viewportWidth, viewportHeight, fontScale, transformOptions)
      }
      if (isMarkup) {
        if (cleanReading) transformed = sanitizeCleanReadingMarkup(transformed, mediaType)
        // Text replacements run after book CSS normalization, and only markup
        // receives text conversion; images, fonts and CSS remain untouched.
        transformed = rules.length
          ? await applyBrowserTextReplacements(transformed, rules, docType, detail.name, reportInvalidReplacementIds)
          : transformed
        if (mode !== 'off') transformed = await convertChinese(transformed, mode)
      }
      return transformed
    })
  })
}

// Spine part of a CFI (`epubcfi(/6/NN!...`), the bucketing key for annotations.
// Returns null for non-EPUB CFIs (defensive; bookdock annotates via view.getCFI
// which always produces `epubcfi(/6/...` from section cfis or fake.fromIndex).
export function cfiSpinePrefix(cfi: string): string | null {
  return /^epubcfi\((\/6\/\d+)/.exec(cfi)?.[1] ?? null
}

// Expected spine prefix of a section index: foliate fake CFIs are
// `/6/` + (index + 1) * 2, and real section cfis follow the same mapping.
export function sectionSpinePrefix(index: number): string {
  return `/6/${2 * (index + 1)}`
}

// Destination section index of a navigateTo target, resolvable before the
// navigation completes (used for the chapter-name/progress pre-update).
// Mirrors navigateTo's own parsing; returns null when unresolvable.
export function resolveNavigationSectionIndex(target?: string): number | null {
  if (!target) return 0
  if (target.startsWith('chapter:')) {
    const index = Number(target.split(':')[1])
    return Number.isNaN(index) ? null : index
  }
  // search-hit-chapter: carries an AI-corpus index, not a section index —
  // the mapping needs instance state, so no pre-update for those targets
  if (target.startsWith('search-hit:')) {
    const index = Number(target.split(':')[1])
    return Number.isFinite(index) ? index : null
  }
  if (/^epubcfi\(/.test(target)) {
    const step = Number(/^epubcfi\(\/6\/(\d+)/.exec(target)?.[1])
    return Number.isFinite(step) && step % 2 === 0 ? step / 2 - 1 : null
  }
  return null
}

export interface ReplacementHitTarget {
  spineHref: string
  textOffset: number
  replacement: string
}

export function parseReplacementHitTarget(target?: string): ReplacementHitTarget | null {
  if (!target?.startsWith('replacement-hit:')) return null
  const parts = target.split(':')
  const textOffset = Number(parts[2])
  if (!parts[1] || !Number.isInteger(textOffset) || textOffset < 0) return null
  try {
    return {
      spineHref: decodeURIComponent(parts[1]),
      textOffset,
      replacement: decodeURIComponent(parts[3] ?? ''),
    }
  } catch {
    return null
  }
}

export function buildAnnotationBuckets(annotations: ReaderAnnotation[]): {
  buckets: Map<string, Set<string>>
  uncategorized: Set<string>
} {
  const buckets = new Map<string, Set<string>>()
  const uncategorized = new Set<string>()
  for (const a of annotations) {
    const value = `${a.cfiRange}|${a.type}`
    const prefix = cfiSpinePrefix(a.cfiRange)
    if (prefix) {
      let bucket = buckets.get(prefix)
      if (!bucket) buckets.set(prefix, (bucket = new Set()))
      bucket.add(value)
    } else {
      uncategorized.add(value)
    }
  }
  return { buckets, uncategorized }
}

export class FoliateReader implements BookReader {
  private releaseBookLease: (() => void) | null = null
  private url: string
  private bookId: string
  private bookSize?: number
  private bookFormat: BookFormat
  private cleanReading = false
  private container: HTMLElement | null = null
  private view: any | null = null
  private book: any | null = null
  private contentSession: ReaderContentSession | null = null
  private releaseContentSession: (() => void) | null = null
  private releaseReplacementInvalidListener: (() => void) | null = null
  private unsubscribeRevisionChanged: (() => void) | null = null
  private listeners: { type: string; fn: (...args: unknown[]) => void }[] = []
  private tocHrefToIndex = new Map<string, number>()
  private readingMode: ReadingMode = 'scroll'
  private pageColumns = 2
  private columnGap = 5
  private font: FontConfig = {
    fontFamily: 'serif',
    size: 18,
    lineHeight: 1.8,
    fontWeight: 400,
    overrideBookFont: false,
  }
  private paragraph: ParagraphStyle = {
    paragraphSpacing: 0.5,
    chapterTitleAlign: 'center',
    chapterTitleSize: 1.5,
    chapterTitleTopSpacing: 1.5,
    chapterTitleBottomSpacing: 2.25,
    letterSpacing: 0,
    indent: 2,
    verticalPadding: 0,
    horizontalPadding: 0,
    textAlignJustify: false,
    overrideBookLayout: false,
  }
  private theme: {
    bg: string
    text: string
    primary?: string
    scrolled?: { page: string; outside: string; wallpaper?: string }
    wallpaper?: { url: string; opacity?: number; blur?: number }
  } = { bg: '#ffffff', text: '#000000' }
  private pageWidth = 0
  private lastFraction: number | null = null
  private lastCfi: string | null = null
  // Position at the previous relocate, used to derive how many screens the
  // user moved since — continuous scroll emits many small relocates, so the
  // auto-hide tracker needs a mode-independent movement unit
  private lastRelocatePos: { chapterIndex?: number; start?: number; page?: number } | null = null
  // Departure point of an in-flight user jump, confirmed by handleRelocate
  // once the position actually changed
  private pendingJumpFrom: string | null = null
  // Chapter-switch loading indicator: shows only for navigations that outlive
  // the anti-flicker window; the newest navigation always wins. The target
  // hint for UI pre-update is emitted separately at navigation start by
  // beginPendingNavigation, not through this callback.
  private navigationPending = new NavigationPending((pending) => {
    this.emit('navigatePending', { pending })
  })
  private navigationIntent = 0
  private lastRange: Range | null = null
  private conversion: ChineseConversion = conversionMode
  // Snapshot of the rules this instance last applied, for change detection —
  // the same rule set re-delivered by a query refetch must not reload the view.
  private replacementsJson = JSON.stringify(activeReplacements)
  private replacements: TextReplacementRule[] = activeReplacements
  private continuousScroll: ContinuousScroll = 'off'
  private pageAnimation = true
  private showHeader = true
  private showFooter = true
  private currentSectionIndex = 0
  private mediaOverlaySections = new Map<number, MediaOverlaySection>()
  private ttsNavigation = false
  private syncNavigation = false
  private autoReadingActive = false
  private autoReadingSnapTurn: boolean | null = null
  private resizeObserver: ResizeObserver | null = null
  private lastScrollVPad = -1
  private activeDocs = new Set<Document>()
  private endOfBookMountEl: HTMLElement | null = null
  private endOfBookResizeObserver: ResizeObserver | null = null
  private marginalPointerListeners = new Map<Document, (event: PointerEvent) => void>()
  // The last reader stylesheet that was handed to the renderer; reused when a
  // section document has to be styled directly.
  private appStyleSheet = ''
  private fontStyleSheet = ''
  private fontReadyWaiter: ((signal: AbortSignal) => Promise<void>) | null = null
  private fontStyles = new Map<Document, HTMLStyleElement>()
  private fontSwapAbort: AbortController | null = null
  private pendingFont: FontConfig | null = null
  private preloadingFontStyles = new Map<Document, HTMLStyleElement>()
  // Documents whose stylesheet the paginator never wrote (a superseded
  // section load). They get the same sheet injected directly, so a bare
  // section can never be shown.
  private repairedStyles = new Map<Document, HTMLStyleElement>()
  private userContentStyleSheet = ''
  private userUiOutsideStyleSheet = ''
  private userUiDecorationStyleSheet = ''
  private readonly userContentStyles = new Map<Document, HTMLStyleElement>()
  private readonly userUiStyles = new Map<Document, HTMLStyleElement>()
  // Phase-5 theme font references: the face rules and the rewritten content
  // sheet are produced together at the injection boundary.
  private themeFontFacesCss = ''
  private readonly themeFontStyles = new Map<Document, HTMLStyleElement>()
  // Automatic text highlights share the section's CSS color and SVG ink layers.
  private highlightRules: HighlightRuleDef[] = []
  private highlightRulesJson = ''
  private highlightGeneration = 0
  private readonly highlightEngine = new HighlightEngine()
  private readonly docHighlightLayers = new Map<Document, DocHighlightLayer>()
  // The match result is cached per document so an annotation change repaints
  // (manual-overlap yield) without re-running the worker.
  private readonly docHighlightResults = new Map<Document, { paragraphs: HighlightParagraph[]; segments: HighlightSegment[][] }>()
  private readonly docManualOverlaps = new WeakMap<Document, { signature: string; annotations: ManualAnnotation[] }>()
  private manualOverlapSignature = ''
  private readonly docHighlightJobs = new WeakMap<Document, object>()
  // Sections seen before their text existed: the attach path skips docs it has
  // already handled, so these need a retry from the next sync.
  private readonly docHighlightEmpty = new Set<Document>()
  private selectionDocs = new Map<Document, { index: number; handler: () => void; selectionChangeHandler: () => void; startHandler: () => void; dblHandler: () => void; keyForwardHandler: (e: KeyboardEvent) => void }>()
  private selectionActive = false
  private selectionDismissPending = false
  private activeSelectionRange: Range | null = null
  private activeSelectionInfo: SelectionInfo | null = null
  private selectionPositionFrame = 0
  private selectionPositionRenderer: EventTarget | null = null
  private selectionScrollFollower: (() => void) | null = null
  private selectionScrollRange: Range | null = null
  private readonly refreshSelectionScroll = () => {
    if (this.readingMode !== 'scroll' || !this.selectionScrollFollower) {
      this.refreshSelectionPosition()
      return
    }
    // Native scroll events already arrive at rendering cadence; another RAF
    // would delay the toolbar relative to the browser's scrolling content.
    this.selectionScrollFollower()
  }
  private readonly refreshSelectionPosition = () => {
    if (this.selectionPositionFrame || (!this.activeSelectionRange && !this.lastClickedAnnotation)) return
    this.selectionPositionFrame = requestAnimationFrame(() => {
      this.selectionPositionFrame = 0
      const range = this.activeSelectionRange
      const info = this.activeSelectionInfo
      if ((!range || !info || !this.selectionActive) && this.lastClickedAnnotation) {
        const { cfiRange, doc, range: annotationRange } = this.lastClickedAnnotation
        const rect = this.popupRect(doc, annotationRange)
        const viewport = this.container?.getBoundingClientRect()
        const visible = Boolean(rect && viewport && rect.left + rect.width > viewport.left
          && rect.left < viewport.right && rect.top + rect.height > viewport.top && rect.top < viewport.bottom)
        const clipped = rect && viewport && visible ? {
          left: Math.max(rect.left, viewport.left),
          top: Math.max(rect.top, viewport.top),
          width: Math.min(rect.left + rect.width, viewport.right) - Math.max(rect.left, viewport.left),
          height: Math.min(rect.top + rect.height, viewport.bottom) - Math.max(rect.top, viewport.top),
        } : undefined
        this.emit('selectionPosition', { cfiRange, rect: clipped, visible })
        return
      }
      if (!range || !info || !this.selectionActive) return
      try {
        const doc = range.startContainer.ownerDocument
        if (!doc) return
        const selection = doc.getSelection()
        const viewport = this.container?.getBoundingClientRect()
        const geometry = selection && viewport ? getSelectionGeometry(
          doc, range, selection, viewport,
          this.readingMode === 'page' ? this.view?.renderer?.columnCount ?? 1 : 1,
        ) : undefined
        const rect = geometry ? (geometry.backward ? geometry.rects[0] : geometry.rects.at(-1)) : undefined
        this.activeSelectionInfo = { ...info, rect, geometry, visible: Boolean(geometry) }
        this.emit('selectionPosition', { cfiRange: info.cfiRange, rect, geometry, visible: Boolean(geometry) })
      } catch {
        this.activeSelectionInfo = { ...info, rect: undefined, geometry: undefined, visible: false }
        this.emit('selectionPosition', { cfiRange: info.cfiRange, visible: false })
      }
    })
  }
  private foliateOverlayer: any = null
  // `${cfiRange}|${type}` -> annotation; a range may hold a highlight and an
  // idea at once, so the bare cfiRange cannot be the key
  private annotationMap = new Map<string, ReaderAnnotation>()
  private prefetchTimer: ReturnType<typeof setTimeout> | null = null
  // `${cfiRange}|${type}` value -> render key (`${type}|${color}|${style}`); a key change means remove + re-add
  private renderedAnnotations = new Map<string, string>()
  // Annotation values bucketed by CFI spine prefix (`epubcfi(/6/NN`); create-overlay
  // re-applies only the current section's bucket instead of every annotation.
  private annotationBuckets = new Map<string, Set<string>>()
  // Values whose CFI has no extractable spine prefix (defensive fallback: re-applied
  // on every create-overlay, same as the pre-bucketing behavior).
  private uncategorizedAnnotations = new Set<string>()
  // Generation token of the in-flight search: starting a new search, clearing
  // or destroying bumps it, and the search loop stops at the next chapter
  // boundary when its own generation goes stale
  private searchGen = 0
  private searchAbort: AbortController | null = null
  // Latest search's matches per section (plain-text offsets), kept so
  // highlights can be drawn lazily when a section gets rendered
  private searchMatchOffsets = new Map<number, SearchMatch[]>()
  // The matched strings let live DOM ranges be recovered when rendering has
  // changed text-node boundaries or whitespace since the search pass.
  private searchMatchTexts = new Map<number, string[]>()
  // Search-highlight annotation values currently handed to the view, per section
  private drawnSearchValues = new Map<number, string[]>()
  // Whether drawn highlights should be visible; matches stay cached while the
  // search bar is collapsed so reopening restores them without re-searching
  private searchHighlightsVisible = true
  private activeSearchTarget: { index: number; start: number; end: number } | null = null
  private activeSearchValue: string | null = null
  private activeSearchClearTimer: ReturnType<typeof setTimeout> | null = null
  private footnoteHandler: any = null
  private footnoteEntries: FootnoteEntry[] = []
  private footnoteEntryId = 0
  private footnoteGeneration = 0
  private footnoteRequests = new Set<number>()
  private handleDocInteraction = (e: MouseEvent) => {
    if (this.footnoteEntries.length > 0) this.closeFootnote()
    const sel = (e.target as Node | null)?.ownerDocument?.defaultView?.getSelection?.()
    if (sel && !sel.isCollapsed && sel.rangeCount > 0) return
    // Must bubble: listeners on document (e.g. popup dismiss handlers) rely on
    // the event travelling up from the container
    this.container?.dispatchEvent(new CustomEvent('content-click', { bubbles: true }))
  }

  private handleWheel = () => {
    this.emit('userInteraction')
  }

  // Click-to-turn (F3): the vendored view emits window-relative `click-view`
  // coordinates on every click; map them to a page-turn direction. Page mode
  // turns pages, scrolled mode scrolls by one viewport (same as the page-up/
  // page-down buttons) — same zones, same direction semantics.
  private clickAreaMode: ClickAreaMode = 'standard'
  // Floating UIs (selection bubble, note editor, notes context menu) push this
  // while open; a guarded click only dismisses the float, never turns pages
  private popupGuardCount = 0
  pushPopupGuard() {
    this.popupGuardCount += 1
  }
  popPopupGuard() {
    this.popupGuardCount = Math.max(0, this.popupGuardCount - 1)
  }
  // Activation-click guard: when the browser window regains OS focus through
  // a click, that same click must not turn a page or toggle the chrome.
  // Engine facts this walks between (verified on the user's machines):
  // - Chromium keeps `document.hasFocus()` true after the window loses OS
  //   focus and dispatches the activating click AFTER the window `focus`
  //   event; Firefox reports hasFocus() false on real blur and dispatches the
  //   activating click BEFORE `focus`.
  // - Once focus sits inside a book iframe, the top window stops seeing blur
  //   at all when the app is left — the section contentWindow gets it, so
  //   every live section window is watched too.
  // - Turning a page / the OS activation itself makes foliate move focus
  //   between our documents, producing blur/focus pairs WHILE the app stays
  //   active. A blur within the gap window of the last click we handled (or a
  //   parent pointerdown) is post-activity fallout and ignored. An in-app
  //   shuffle blur never satisfies the hasFocus() arm condition, so a focus
  //   landing back-to-back on a blur only voids that blur's timestamp — the
  //   arm state survives (Firefox's real deactivate fires a frame focus 0ms
  //   after the leave blur; disarming there cost the guard its first switch).
  // Armed = a blur that reported real focus loss (Firefox) or a focus >300ms
  // after a pending blur (Chromium, where hasFocus never goes false).
  // click-view consumes an arm only while no fresh blur has re-stamped the
  // window, so same-gesture focus steals still turn pages.
  // Tab switches are NOT reactivations: Chromium fires a blur/focus pair and
  // flips hasFocus() with tab visibility while the window never lost OS
  // focus. The click that takes a tab from hidden to visible lands on the tab
  // strip / taskbar, never on page content, so becoming visible disarms the
  // guard and the first in-page click counts as real intent.
  private activationGuardReady = false
  private startupClickPending = false
  private awaitingActivationClick = false
  private lastBlurAt = 0
  private lastBlurFromFrame = false
  private activationReturnPending = false
  private lastActivationActivityAt = 0
  private static ACTIVATION_GAP_MS = 300
  // section contentWindows currently watched for blur/focus -> their handlers
  private frameFocusWatch = new Map<Window, { blur: () => void; focus: () => void }>()
  private markActivationActivity = () => {
    this.lastActivationActivityAt = performance.now()
    if (!this.awaitingActivationClick) {
      this.lastBlurAt = 0
      this.lastBlurFromFrame = false
      this.activationReturnPending = false
    }
  }
  private handleWindowBlur = () => this.handleActivationBlur(document, false)
  private handleWindowFocus = () => this.handleActivationRefocus(false)
  private handleActivationVisibilityChange = () => {
    if (document.hidden) {
      this.contentSession?.pauseBackgroundPrefetch()
      if (!this.activationGuardReady) return
      return
    }
    this.contentSession?.resumeBackgroundPrefetch()
    if (this.currentSectionIndex >= 0) this.scheduleTextPrefetch(this.currentSectionIndex)
    if (!this.activationGuardReady) return
    this.awaitingActivationClick = false
    this.lastBlurAt = 0
    this.lastBlurFromFrame = false
    this.activationReturnPending = false
  }
  private handleActivationBlur = (blurredDoc: Document, fromFrame: boolean) => {
    const now = performance.now()
    const topHasFocus = document.hasFocus()
    if (!this.activationGuardReady) return
    if (now - this.lastActivationActivityAt < FoliateReader.ACTIVATION_GAP_MS) return
    this.lastBlurAt = now
    this.lastBlurFromFrame = fromFrame
    const topLost = !topHasFocus
    // A frame blur only counts when the whole app lost focus (Firefox leave);
    // in Chromium top hasFocus stays true, so its frame blurs never arm —
    // the return-focus path covers Chromium instead
    if (fromFrame ? topLost && !blurredDoc.hasFocus() : topLost) {
      this.startupClickPending = false
      this.awaitingActivationClick = true
    }
  }
  private handleActivationRefocus = (fromFrame = false) => {
    const now = performance.now()
    if (!this.activationGuardReady) return
    const gap = now - this.lastBlurAt
    if (this.lastBlurAt === 0) return
    if (gap <= FoliateReader.ACTIVATION_GAP_MS) {
      if (fromFrame && this.awaitingActivationClick && !this.lastBlurFromFrame && !this.activationReturnPending) {
        this.awaitingActivationClick = false
        this.lastBlurAt = 0
        this.lastBlurFromFrame = false
        this.markActivationActivity()
        return
      }
      // Back-to-back blur+focus: this focus says nothing about the arm — an
      // in-app shuffle blur never armed, and Firefox's real deactivate is
      // followed by a spurious frame focus 0ms later. Keep a possible frame
      // blur pending so a later top-level focus can still confirm Chromium's
      // return from another app; a confirmed arm may safely discard its stamp.
      if (!fromFrame && this.awaitingActivationClick) this.activationReturnPending = true
      if (!fromFrame || this.awaitingActivationClick) this.lastBlurAt = 0
      return
    }
    // A book iframe can regain focus during normal rendering or chapter
    // switches while the browser window remains active. It is not enough to
    // identify a return from another app, and arming here swallows the first
    // click after refresh. Firefox is covered by the blur path above; on
    // Chromium the top-level focus event is the activation signal.
    if (fromFrame) return
    this.startupClickPending = false
    this.awaitingActivationClick = true
    this.activationReturnPending = true
  }
  private handleActivationPointerDown = () => {
    this.startupClickPending = false
    this.awaitingActivationClick = false
    this.lastBlurAt = 0
    this.activationReturnPending = false
    this.markActivationActivity()
  }
  private watchFrameFocus(win: Window) {
    if (win === window || this.frameFocusWatch.has(win)) return
    const blur = () => this.handleActivationBlur(win.document, true)
    const focus = () => this.handleActivationRefocus(true)
    win.addEventListener('blur', blur)
    win.addEventListener('focus', focus)
    this.frameFocusWatch.set(win, { blur, focus })
  }
  private unwatchFrameFocus(win: Window | null) {
    if (!win) return
    const handlers = this.frameFocusWatch.get(win)
    if (!handlers) return
    win.removeEventListener('blur', handlers.blur)
    win.removeEventListener('focus', handlers.focus)
    this.frameFocusWatch.delete(win)
  }

  private invalidateFootnoteRequests() {
    this.footnoteGeneration += 1
    for (const requestId of this.footnoteRequests) this.footnoteHandler?.cancel?.(requestId)
    this.footnoteRequests.clear()
  }

  private disposeFootnoteView(view: HTMLElement) {
    view.removeEventListener('link', this.handleFootnoteLink)
    if (this.footnoteHandler?.dispose) this.footnoteHandler.dispose(view)
    else {
      try { (view as any).close?.() } catch { /* partial init */ }
      view.remove()
    }
  }

  private disposeFootnoteEntries() {
    for (const entry of this.footnoteEntries) this.disposeFootnoteView(entry.view)
    this.footnoteEntries = []
  }

  closeFootnote() {
    const hadSession = this.footnoteEntries.length > 0 || this.footnoteRequests.size > 0
    this.invalidateFootnoteRequests()
    this.footnoteHandler?.disposeAll?.()
    this.disposeFootnoteEntries()
    if (hadSession) this.emit('footnoteClose')
  }

  backFootnote() {
    if (this.footnoteEntries.length < 2) return
    this.invalidateFootnoteRequests()
    const current = this.footnoteEntries.pop()
    if (current) this.disposeFootnoteView(current.view)
    const previous = this.footnoteEntries[this.footnoteEntries.length - 1]
    if (previous) this.emit('footnoteOpen', { ...previous, canGoBack: this.footnoteEntries.length > 1 })
  }

  private footnoteAnchorRect(anchor: any): PopupRect | undefined {
    try {
      const doc = anchor?.ownerDocument as Document | undefined
      if (!doc) return undefined
      const range = doc.createRange()
      range.selectNode(anchor)
      return this.popupRect(doc, range)
    } catch {
      return undefined
    }
  }

  private handleFootnoteLink = (event: Event) => {
    const detail = (event as CustomEvent).detail ?? {}
    const href = typeof detail.href === 'string' ? detail.href : ''
    const sourceView = event.currentTarget as HTMLElement
    const mainView = this.view
    const isMainView = sourceView === mainView
    if (!this.footnoteHandler || !this.book) return
    const returnReference = this.footnoteEntries.find(entry => entry.view === sourceView)?.reference
    if (href && returnReference && this.footnoteHandler.isReturnLink(
      this.book, href, returnReference.index, returnReference.anchor,
    )) {
      event.preventDefault()
      if (this.footnoteEntries.length > 1) this.backFootnote()
      else this.closeFootnote()
      return
    }

    let entry: FootnoteEntry | undefined
    const showEntry = (view: HTMLElement, type: string | null, onMount?: () => void) => {
      entry = {
        id: ++this.footnoteEntryId,
        href,
        type,
        hidden: false,
        view,
        onMount,
        reference: Number.isInteger(detail.index) && detail.a ? { index: detail.index, anchor: detail.a } : undefined,
        anchorRect: this.footnoteAnchorRect(detail.a),
        canGoBack: this.footnoteEntries.length > 0,
      }
      view.addEventListener('link', this.handleFootnoteLink)
      this.footnoteEntries.push(entry)
      this.emit('footnoteOpen', entry)
    }
    const mount = (view: HTMLElement) => new Promise<void>((resolve) => {
      if (generation !== this.footnoteGeneration || this.destroyed) {
        resolve()
        return
      }
      this.applyFootnoteStyles(view)
      // The paginator's iframe can only load while the popup view is connected.
      showEntry(view, null, resolve)
    })
    const request = this.footnoteHandler.handle(this.book, event, mount) as
      (Promise<any> & { requestId?: number }) | undefined
    if (!request) {
      if (href) {
        event.preventDefault()
        if (this.footnoteRequests.size || this.footnoteEntries.length) this.closeFootnote()
        void this.display(href, { bookLink: true })
      }
      return
    }

    if (isMainView && this.footnoteEntries.length > 0) this.closeFootnote()
    else this.invalidateFootnoteRequests()
    const generation = this.footnoteGeneration
    const requestId = request.requestId as number | undefined
    if (requestId !== undefined) this.footnoteRequests.add(requestId)
    void Promise.resolve(request).then((result) => {
      if (requestId !== undefined) this.footnoteRequests.delete(requestId)
      if (!result || result.kind === 'cancelled') return
      if (generation !== this.footnoteGeneration || this.destroyed) {
        if (result.view) this.disposeFootnoteView(result.view)
        return
      }
      if (result.kind === 'fallback') {
        this.closeFootnote()
        void this.display(href, { bookLink: true })
        return
      }
      if (result.kind === 'inline') {
        const view = document.createElement('div')
        const noteFontSize = Math.max(13, Math.min(18, Math.round(this.font.size * 0.92)))
        const noteLineHeight = Math.max(1.5, Math.min(1.8, this.font.lineHeight))
        view.textContent = result.text
        view.style.cssText = 'box-sizing: border-box; overflow: auto; overflow-wrap: anywhere; white-space: pre-wrap; padding: 12px 16px'
        view.style.fontFamily = this.font.fontStack ?? FONT_OPTIONS[0].value
        view.style.fontSize = `${noteFontSize}px`
        view.style.lineHeight = String(noteLineHeight)
        showEntry(view, result.type)
      } else if (entry) {
        const ready = { ...entry, type: result.type ?? null, hidden: Boolean(result.hidden), onMount: undefined }
        const index = this.footnoteEntries.indexOf(entry)
        if (index < 0) return
        this.footnoteEntries[index] = ready
        this.emit('footnoteOpen', ready)
      }
    }).catch(() => {
      if (generation !== this.footnoteGeneration || this.destroyed) return
      this.closeFootnote()
      if (href) void this.display(href, { bookLink: true })
    })
  }

  private applyFootnoteStyles(view: any) {
    const renderer = view?.renderer
    if (!renderer) return
    renderer.setAttribute('flow', 'scrolled')
    renderer.setAttribute('max-inline-size', '100000px')
    renderer.setAttribute('gap', '0%')
    renderer.setAttribute('gutter', '0px')
    renderer.setAttribute('top-margin', '0px')
    renderer.setAttribute('bottom-margin', '0px')
    renderer.setAttribute('margin-top', '0px')
    renderer.setAttribute('margin-bottom', '0px')
    renderer.setAttribute('margin-left', '0px')
    renderer.setAttribute('margin-right', '0px')
    renderer.removeAttribute('snap-turn')
    renderer.removeAttribute('continuous')
    renderer.setAttribute('no-continuous-scroll', '')
    renderer.removeAttribute('show-header')
    renderer.removeAttribute('show-footer')
    renderer.setAttribute('background-color', this.theme.bg)
    this.applyScrolledThemeAttributes(renderer, this.theme)
    const fontStack = this.font.fontStack ?? FONT_OPTIONS[0].value
    const noteFontSize = Math.max(13, Math.min(18, Math.round(this.font.size * 0.92)))
    const noteLineHeight = Math.max(1.5, Math.min(1.8, this.font.lineHeight))
    renderer.setStyles?.(`
      ${this.font.fontCss ?? ''}
      html, body {
        height: auto !important;
        min-height: 0 !important;
        font-family: ${fontStack} !important;
        font-size: ${noteFontSize}px !important;
        line-height: ${noteLineHeight} !important;
        font-weight: ${this.font.fontWeight} !important;
        letter-spacing: ${this.paragraph.letterSpacing}px !important;
        color: ${this.theme.text} !important;${ttsHighlightCssVars(this.theme)}
        --bd-search-highlight: ${searchHighlightColor(this.theme)} !important;
        --bd-search-active-highlight: ${searchActiveHighlightColor(this.theme)} !important;
        --bd-search-active-border: ${searchActiveBorderColor(this.theme)} !important;
      }
     body {
       box-sizing: border-box !important;
       margin: 0 !important;
       padding: 12px 16px !important;
       overflow-wrap: anywhere !important;
     }
      a:any-link {
        color: var(--bd-theme-primary) !important;
        text-decoration: none;
        padding: unset;
        margin: unset;
      }
      ol {
        margin: 0;
        padding: 0;
      }
      p, li, blockquote, dd {
        margin: unset !important;
        text-indent: unset !important;
      }
      [data-bd-footnote-body] {
        font-size: inherit !important;
        position: static !important;
        float: none !important;
        inline-size: auto !important;
        block-size: auto !important;
        min-inline-size: 0 !important;
        max-inline-size: 100% !important;
      }
      [data-bd-clean-hidden], [data-bd-footnote-marker] img { display: none !important; }
      [data-bd-footnote-marker]::after { content: '※'; }
      [data-bd-inline-footnote] { cursor: pointer; }
      ${this.shouldForceBookdockFont() ? `
        body *:not(pre, code, kbd, .code):not(pre *, code *, kbd *, .code *) {
          font-family: ${fontStack} !important;
        }
      ` : ''}
      div {
        margin: unset !important;
        padding: unset !important;
      }
      dt {
        font-weight: bold;
        line-height: 1.6;
      }
      .epubtype-footnote,
      aside[*|type~="endnote"],
      aside[*|type~="footnote"],
      aside[*|type~="note"],
      aside[*|type~="rearnote"] {
        display: block !important;
      }
     p {
        text-indent: 0 !important;
        margin-bottom: 0.5em !important;
        text-align: ${this.paragraph.textAlignJustify ? 'justify' : 'start'} !important;
      }
      p:last-child {
        margin-bottom: 0 !important;
      }
      img { max-width: 100% !important; height: auto !important; }
      audio, video, object, embed { max-width: 100% !important; box-sizing: border-box !important; }
      table { max-width: 100% !important; overflow-x: auto !important; }
    `)
  }

  private handleClickView = (event: Event) => {
    if (this.startupClickPending) {
      this.startupClickPending = false
      this.awaitingActivationClick = false
      this.lastBlurAt = 0
      this.lastBlurFromFrame = false
      this.activationReturnPending = false
    }
    if (this.activationGuardReady && this.awaitingActivationClick) {
      if (performance.now() - this.lastBlurAt > FoliateReader.ACTIVATION_GAP_MS) {
        this.awaitingActivationClick = false
        this.lastBlurAt = 0
        this.lastBlurFromFrame = false
        this.activationReturnPending = false
        this.markActivationActivity()
        return
      }
      // blur younger than the gap: same-gesture iframe focus steal, not an
      // OS reactivation — let the click through and disarm
      this.awaitingActivationClick = false
      this.lastBlurAt = 0
    }
    // Every handled click anchors the activity window: blur/focus fallout
    // from the resulting page turn must not re-arm the guard
    this.markActivationActivity()
    if (this.selectionDismissPending) {
      this.selectionDismissPending = false
      return
    }
    if (this.popupGuardCount > 0) {
      if (this.footnoteEntries.length > 0) this.closeFootnote()
      return
    }
    const rect = this.container?.getBoundingClientRect()
    if (!rect) return
    const detail = (event as CustomEvent).detail
    const direction = resolveClickDirection(Number(detail?.x), rect.left, rect.width, this.clickAreaMode)
    if (direction === 'prev') {
      this.emit('userInteraction')
      if (this.readingMode === 'page') void this.prev()
      else void this.scrollByPages(-1)
    } else if (direction === 'next') {
      this.emit('userInteraction')
      if (this.readingMode === 'page') void this.next()
      else void this.scrollByPages(1)
    } else if (direction === 'toggle') {
      this.emit('chromeToggle')
    }
  }

  applyClickSettings(mode: ClickAreaMode) {
    this.clickAreaMode = mode
  }

  // Header/footer info bar (F4): fields per L/C/R position, composed from the
  // latest relocate state; the time field refreshes on a minute-aligned timer.
  private marginalConfig: MarginalConfig = DEFAULT_MARGINAL_CONFIG
  private lastTocLabel = ''
  private lastTocHref = ''
  private lastChapterFraction: number | undefined
  private chapterWordCounts: (number | undefined)[] = []
  private chapterRemainingTime: string | undefined
  private epubChapterWordCount: number | undefined
  private epubChapterMetrics: ReturnType<typeof createEpubChapterMetrics> | undefined
  private marginalTimer: ReturnType<typeof setTimeout> | null = null

  applyMarginals(config: MarginalConfig) {
    this.marginalConfig = config
    this.updateMarginals()
  }

  setChapterWordCounts(counts: (number | undefined)[]) {
    this.chapterWordCounts = counts
    this.updateMarginals()
  }

  getEpubChapterMetrics(signal?: AbortSignal) {
    return this.epubChapterMetrics?.(this.view?.lastLocation, signal) ?? Promise.resolve(undefined)
  }

  setChapterMarginals(remainingTime: string | undefined, wordCount?: number) {
    this.chapterRemainingTime = remainingTime
    this.epubChapterWordCount = wordCount
    this.updateMarginals()
  }

  // Byte-weight section boundaries mirroring foliate's SectionProgress sizes
  // (`linear != 'no' && size > 0`), i.e. the exact model the seek and relocate
  // use — the progress strip's drag preview must be consistent with it.
  getSectionFractions(): number[] | null {
    if (!this.book?.sections) return null
    return sectionFractionBoundaries(
      this.book.sections.map((s: any) => (s.linear !== 'no' && s.size > 0 ? s.size : 0)),
    )
  }

  getSectionTocLabels(): string[] | null {
    if (!this.book?.sections || !this.view?.getProgressOf) return null
    return this.book.sections.map((_: unknown, index: number) => {
      try {
        const label = this.view.getProgressOf(index)?.tocItem?.label
        return typeof label === 'string' ? label : ''
      } catch {
        return ''
      }
    })
  }

  private handleOpenMedia = (event: Event) => {
    const detail = (event as CustomEvent).detail as Partial<ImageMediaInfo> | undefined
    if (!detail || typeof detail.sectionIndex !== 'number' || typeof detail.src !== 'string' || !detail.src) return
    this.emit('imageClicked', {
      sectionIndex: detail.sectionIndex,
      cfi: typeof detail.cfi === 'string' ? detail.cfi : '',
      src: detail.src,
      alt: typeof detail.alt === 'string' ? detail.alt : '',
      title: typeof detail.title === 'string' ? detail.title : '',
      kind: detail.kind === 'svg-image' ? 'svg-image' : 'image',
    })
  }

  private handleOpenMediaMenu = (event: Event) => {
    const detail = (event as CustomEvent).detail as Partial<ImageMediaContextInfo> | undefined
    if (!detail || typeof detail.sectionIndex !== 'number' || typeof detail.src !== 'string' || !detail.src) return
    if (typeof detail.x !== 'number' || typeof detail.y !== 'number') return
    this.emit('imageContextMenu', {
      sectionIndex: detail.sectionIndex,
      cfi: typeof detail.cfi === 'string' ? detail.cfi : '',
      src: detail.src,
      alt: typeof detail.alt === 'string' ? detail.alt : '',
      title: typeof detail.title === 'string' ? detail.title : '',
      kind: detail.kind === 'svg-image' ? 'svg-image' : 'image',
      x: detail.x,
      y: detail.y,
    })
  }

  private handleMediaError = (event: Event) => {
    const detail = (event as CustomEvent).detail as Partial<MediaErrorInfo> | undefined
    if (!detail || typeof detail.sectionIndex !== 'number') return
    const kind = detail.kind === 'video' || detail.kind === 'object' || detail.kind === 'embed'
      ? detail.kind
      : 'audio'
    this.emit('mediaError', {
      sectionIndex: detail.sectionIndex,
      kind,
      src: typeof detail.src === 'string' ? detail.src : '',
    })
  }

  private handleMediaPlay = (event: Event) => {
    const detail = (event as CustomEvent).detail as Partial<MediaPlayInfo> | undefined
    if (!detail || typeof detail.sectionIndex !== 'number') return
    const kind = detail.kind === 'video' ? 'video' : 'audio'
    this.emit('mediaPlay', {
      sectionIndex: detail.sectionIndex,
      kind,
    })
  }

  private currentChapterWordCount(): number | undefined {
    if (this.epubChapterMetrics) return this.epubChapterWordCount
    if (!this.chapterWordCounts.length || this.currentSectionIndex == null) return undefined
    if (this.bookFormat === 'epub' && Array.isArray(this.book?.toc) && this.book.toc.length > 0) {
      if (this.lastTocHref) {
        const items = this.tocItems()
        let tocIdx = items.findIndex((item) => item.href === this.lastTocHref)
        if (tocIdx < 0) {
          const target = normalizeBookHref(this.lastTocHref)
          tocIdx = items.findIndex((item) => normalizeBookHref(item.href) === target)
        }
        if (tocIdx >= 0) return this.chapterWordCounts[tocIdx]
      }
      const sectionIdx = this.aiCorpusSectionIndices().indexOf(this.currentSectionIndex)
      return sectionIdx >= 0 ? this.chapterWordCounts[sectionIdx] : undefined
    }
    return this.chapterWordCounts[this.currentSectionIndex]
  }

  private updateMarginals() {
    if (!this.view?.renderer?.setMarginals) return
    const hideEndPageMarginals = this.readingMode === 'page' && this.view.renderer.atEnd === true
    if (hideEndPageMarginals) {
      try {
        this.view.renderer.setMarginals({
          header: ['', '', ''],
          footer: ['', '', ''],
          fontSize: this.marginalConfig.fontSize,
          configuredHeader: this.marginalConfig.header.map((field) => field !== 'none'),
          configuredFooter: this.marginalConfig.footer.map((field) => field !== 'none'),
        })
      } catch {
        // renderer not ready
      }
      return
    }
    const ctx = {
      bookTitle: this.bookTitle(),
      chapterTitle: this.lastTocLabel,
      chapterFraction: this.lastChapterFraction,
      bookFraction: this.lastFraction ?? undefined,
      chapterWordCount: this.currentChapterWordCount(),
      chapterRemainingTime: this.chapterRemainingTime,
    }
    try {
      this.view.renderer.setMarginals({
        header: composeMarginalLine(this.marginalConfig.header, ctx),
        footer: composeMarginalLine(this.marginalConfig.footer, ctx),
        fontSize: this.marginalConfig.fontSize,
        configuredHeader: this.marginalConfig.header.map((field) => field !== 'none'),
        configuredFooter: this.marginalConfig.footer.map((field) => field !== 'none'),
      })
    } catch {
      // renderer not ready
    }
  }

  // The first tick aligns to the next minute boundary so the displayed time
  // doesn't lag by up to 60s after mount.
  private scheduleMarginalTick() {
    if (this.marginalTimer !== null) return
    const msToNextMinute = (60 - new Date().getSeconds()) * 1000
    this.marginalTimer = setTimeout(() => {
      this.marginalTimer = null
      if (this.destroyed) return
      this.updateMarginals()
      this.marginalTimer = setInterval(() => {
        if (this.destroyed) return
        this.updateMarginals()
      }, 60000)
    }, msToNextMinute)
  }

  private destroyed = false
  private mountFailed = false
  private startupAbort = new AbortController()

  constructor(url: string, bookId = '', bookSize?: number, bookFormat: BookFormat = 'epub', cleanReading = false, private bookProvider?: import('../content/book-provider').ReaderBookProvider, private shortcuts = () => readReaderShortcuts(null)) {
    this.url = url
    this.bookId = bookId
    this.bookSize = bookSize
    this.bookFormat = bookFormat
    this.cleanReading = cleanReading && canUseCleanReading(bookFormat)
  }

  get isFixedLayout(): boolean {
    return this.view?.isFixedLayout === true
  }

  get hasRevisionChanged(): boolean {
    return this.contentSession?.hasRevisionChanged === true
  }

  getCurrentPosition(): { cfi: string | null; fraction: number | null } {
    return { cfi: this.lastCfi, fraction: this.lastFraction }
  }

  async mount(container: HTMLElement, initialTarget?: string, initialFraction?: number, onReady?: () => string | undefined) {
    this.container = container
    // [bd] mount timing: the first open pays the one-time costs below (module
    // load, zip open, parse); re-entries hit the parse cache and only rebuild
    // the view. Summary line below isolates a slow open.
    const tMount0 = performance.now()
    try {
      const foliate = await loadFoliateScript()
      this.foliateOverlayer = foliate.Overlayer
      const FootnoteHandler = foliate.FootnoteHandler
      if (FootnoteHandler) {
        this.footnoteHandler = new FootnoteHandler()
      }
      const tMount1 = performance.now()

      const lease = await (this.bookProvider ?? remoteBookProvider(this.url, (engine) => getParsedBook(this.url, engine, this.bookSize, this.cleanReading))).open(foliate, this.startupAbort.signal)
      if (this.destroyed) {
        if (lease.book?.contentSession instanceof ReaderContentSession) {
          try { lease.book.contentSession.retain()() } catch { /* session already invalidated */ }
        }
        lease.release()
        return
      }
      this.releaseBookLease = lease.release
      const epub = lease.book
      const tMount2 = performance.now()
      // StrictMode mounts twice: the first instance is destroyed while its
      // async mount is still in flight — bail out instead of becoming a
      // zombie view stacked on top of the surviving one
      if (this.destroyed) return
      this.book = epub
      this.contentSession = epub?.contentSession ?? null
      this.releaseContentSession = this.contentSession?.retain() ?? null
      if (!document.hidden) this.contentSession?.resumeBackgroundPrefetch()
      this.unsubscribeRevisionChanged = this.contentSession?.onRevisionChanged((revisionId) => {
        this.emit('revisionChanged', { revisionId })
      }) ?? null
      // Snapshot the rules in force at open time; later rule changes go
      // through applyTextReplacements, which detects the diff and reloads.
      this.replacementsJson = JSON.stringify(activeReplacements)
      // Point patches report their invalid ids here (P2); the module-level
      // listener is shared with the load-time data pipeline.
      this.releaseReplacementInvalidListener?.()
      this.releaseReplacementInvalidListener = setReplacementInvalidListener((ids) => this.emit('replacementInvalid', { ids }))
      attachBookDataTransform(epub, this.cleanReading && canUseCleanReading(this.bookFormat, epub?.rendition?.layout))
      await applyTocConversion(epub, this.conversion)
      if (canUseCleanReading(this.bookFormat, epub?.rendition?.layout)) {
        this.epubChapterMetrics = createEpubChapterMetrics(epub)
      }

      const view = document.createElement('foliate-view') as any
      view.style.display = 'block'
      view.style.width = '100%'
      view.style.height = '100%'
      this.view = view
      view.addEventListener('link', this.handleFootnoteLink)

      view.addEventListener('relocate', (event: Event) => {
        this.handleRelocate((event as CustomEvent).detail)
        this.syncDoc()
      })
      view.addEventListener('load', () => this.syncDoc())
      view.addEventListener('click-view', this.handleClickView)
      view.addEventListener('open-media', this.handleOpenMedia)
      view.addEventListener('open-media-menu', this.handleOpenMediaMenu)
      view.addEventListener('media-error', this.handleMediaError)
      view.addEventListener('media-play', this.handleMediaPlay)
      view.addEventListener('wheel', this.handleWheel, { passive: true })
      view.addEventListener('doctouchstart', () => this.emit('userInteraction'))
      view.addEventListener('doctouchend', () => this.emit('userInteractionEnd'))
      view.addEventListener('docwheel', this.handleWheel, { passive: true })
      view.addEventListener('dockeydown', (event: Event) => {
        // Space never moves the text, so it must not rebase timed auto-reading:
        // the same press pauses the session, and a rebase would clear the step
        // countdown before pause() can measure the remainder. The paginator no
        // longer reports space at all; this guards cached paginator copies.
        if ((event as CustomEvent).detail?.key === ' ') return
        this.emit('userInteraction')
      })
      view.addEventListener('draw-annotation', (event: Event) =>
        this.handleDrawAnnotation((event as CustomEvent).detail))
      view.addEventListener('show-annotation', (event: Event) =>
        this.handleShowAnnotation((event as CustomEvent).detail))
      // Newly rendered sections get their annotations re-applied. Bucketed by
      // spine prefix so only the current section's annotations are re-resolved
      // (CFI parsing per annotation dominates once the note count grows).
      view.addEventListener('create-overlay', (event: Event) => {
        const index = (event as CustomEvent).detail?.index
        const reapply = new Set<string>()
        if (typeof index === 'number') {
          const bucket = this.annotationBuckets.get(sectionSpinePrefix(index))
          if (bucket) {
            for (const value of bucket) {
              if (this.renderedAnnotations.has(value)) reapply.add(value)
            }
          }
        }
        for (const value of this.uncategorizedAnnotations) {
          if (this.renderedAnnotations.has(value)) reapply.add(value)
        }
        for (const value of reapply) {
          this.addAnnotationValue(value)
        }
        // …and any pending search highlights for that section
        const matches = this.searchMatchOffsets.get(index)
        if (this.searchHighlightsVisible && matches?.length) this.drawSearchHighlights(index, matches)
        const section = view.renderer?.getContents?.().find((item: { index: number }) => item.index === index)
        if (section?.doc) this.paintDocHighlights(section.doc)
      })
      view.addEventListener('stabilized', () => {
        const reapply = new Set<string>()
        const contents = (this.view?.renderer?.getContents?.() ?? []) as Array<{ index?: number; doc?: Document }>
        for (const content of contents) {
          if (content.doc && this.docHighlightResults.has(content.doc)) this.paintDocHighlights(content.doc)
          if (typeof content.index !== 'number') continue
          const bucket = this.annotationBuckets.get(sectionSpinePrefix(content.index))
          if (!bucket) continue
          for (const value of bucket) {
            if (this.renderedAnnotations.has(value)) reapply.add(value)
          }
        }
        for (const value of reapply) this.addAnnotationValue(value)
      })

      container.appendChild(view)
      this.resizeObserver = new ResizeObserver(() => {
        this.refreshSelectionPosition()
        if (this.destroyed || this.readingMode !== 'scroll') return
        if (this.scrollBlockPadding() !== this.lastScrollVPad) this.applyStyles()
      })
      this.resizeObserver.observe(container)
      window.addEventListener('resize', this.refreshSelectionPosition, { passive: true })
      window.visualViewport?.addEventListener('resize', this.refreshSelectionPosition, { passive: true })
      await view.open(epub)
      if (this.destroyed) {
        try { view.close() } catch { /* partial init */ }
        view.remove()
        return
      }
      // Registered past the destroyed bails so a StrictMode zombie instance
      // can never leave listeners behind (destroy() has already run by then)
      window.addEventListener('blur', this.handleWindowBlur)
      window.addEventListener('focus', this.handleWindowFocus)
      document.addEventListener('visibilitychange', this.handleActivationVisibilityChange)
      document.addEventListener('pointerdown', this.handleActivationPointerDown, true)
      this.emitTocReady()

      this.applyAllSettings()
      // The view is live (TOC emitted, settings applied). Hand control back to
      // the host before the initial navigation so a queued directory jump can
      // replace the startup restore instead of waiting for it to finish.
      const userTarget = onReady?.()
      // Navigate to saved position before mount completes, so the user never
      // sees the default chapter. Internal: the initial open is not a "jump";
      // a queued user target always takes precedence over the startup target.
      if (userTarget) {
        await this.display(userTarget)
        if (this.destroyed) return
      } else if (initialTarget) {
        const ok = await this.display(initialTarget, { internal: true })
        if (this.destroyed) return
        if (ok === false && initialFraction != null && initialFraction > 0) {
          // Saved position unresolvable against the current book — land on
          // the book fraction instead of leaving the view at the book start
          await this.view?.goToFraction(Math.max(0, Math.min(1, initialFraction)))
          if (this.destroyed) return
        }
      } else if (initialFraction != null && initialFraction > 0) {
        // Stale CFI after a re-TOC: land on the book fraction instead
        await this.view?.goToFraction(Math.max(0, Math.min(1, initialFraction)))
        if (this.destroyed) return
      } else {
        // Ensure first section is visible after applyAllSettings re-render
        await this.view?.renderer?.goTo?.({ index: 0 })
      }
      const startupIntent = this.navigationIntent
      const startupCfi = this.lastCfi
      const prepared = await this.prepareVisibleContents()
      if (this.destroyed) return
      if (startupCfi && startupIntent === this.navigationIntent) await this.display(startupCfi, { internal: true })
      // Navigation and settings changes can replace the prepared document.
      await this.prepareVisibleContents(prepared)
      if (this.destroyed) return
      // Initial view creation and saved-position navigation can move focus
      // between the host document and book iframes. Do not let that startup
      // choreography consume the first real user click; subsequent focus
      // changes are handled by the activation guard above.
      this.awaitingActivationClick = false
      this.lastBlurAt = 0
      this.lastBlurFromFrame = false
      this.activationReturnPending = false
      this.activationGuardReady = true
      this.startupClickPending = true
      // Do not treat renderer readiness as user activity. A real window blur
      // immediately after opening the book must still arm reactivation guard.
      this.lastActivationActivityAt = 0
      const tMount3 = performance.now()
      console.debug(
        `[bd] reader mount: foliate ${(tMount1 - tMount0).toFixed(0)}ms, ` +
        `parse ${(tMount2 - tMount1).toFixed(0)}ms, view+display ${(tMount3 - tMount2).toFixed(0)}ms, ` +
        `total ${(tMount3 - tMount0).toFixed(0)}ms`,
      )
      this.syncAnnotations()
      this.scheduleMarginalTick()
      view.startViewportActivityTracking?.()
      this.emit('rendered')
      this.syncDoc()
    } catch (err) {
      if (!this.destroyed) this.mountFailed = true
      console.error('[FoliateReader] mount error:', err)
      throw err
    }
  }

  private handleRelocate(detail: any) {
    if (detail.reason === 'page' || detail.reason === 'snap' || detail.reason === 'navigation') this.clearSelection()
    const { cfi, fraction, startFraction, tocItem, section, chapterLocation, range } = detail
    // The content has become visible at this point. Do not keep a spinner up
    // while a paginator background-fill or font/layout promise finishes.
    this.navigationPending.settle()
    this.emit('navigatePending', { pending: false })
    // Firefox can report the old section iframe losing focus while a user
    // jump is loading. Once the destination is visible, that blur belongs to
    // the internal section swap, not to an OS reactivation.
    this.awaitingActivationClick = false
    this.lastBlurAt = 0
    this.lastBlurFromFrame = false
    this.activationReturnPending = false
    if (this.startupClickPending) this.lastActivationActivityAt = 0
    else this.markActivationActivity()
    this.lastRange = range ?? null
    // fraction is NaN on transient relocate paths (section reload with zero viewSize)
    // Paginated foliate progress includes the visible page tail in `fraction`.
    // Product progress is a viewport-start coordinate, matching goToFraction;
    // using the tail here made the slider display a different point than the
    // point it navigated to.
    const frac = Number.isFinite(startFraction)
      ? startFraction
      : Number.isFinite(fraction) ? fraction : this.lastFraction
    if (frac != null) this.lastFraction = frac
    // Foliate's section index is a spine-resource coordinate. It is not the
    // server chapter/TOC index: one XHTML resource may contain multiple TOC
    // entries, and a TOC entry may share a resource with its neighbors.
    const chapterIndex = Number.isFinite(section?.current) ? section.current : undefined
    const contentCfi = typeof cfi === 'string' && cfi ? cfi : undefined
    if (chapterIndex !== undefined) {
      this.currentSectionIndex = chapterIndex
      this.scheduleTextPrefetch(chapterIndex)
    }
    const chapterTotal = Number.isFinite(section?.total) ? section.total : undefined
    let pageInChapter = chapterLocation?.current
    let effectiveCfi = cfi ?? ''
    let chapterFraction: number | undefined
    let movedScreens = 0
    try {
      const r = this.view?.renderer
      const scrolled = r?.getAttribute?.('flow') === 'scrolled'
      const start = scrolled && Number.isFinite(r.start) ? (r.start as number) : undefined
      const page = !scrolled && Number.isFinite(chapterLocation?.current) ? (chapterLocation.current as number) : undefined
      const prev = this.lastRelocatePos
      if (prev) {
        if (chapterIndex !== undefined && prev.chapterIndex !== undefined && chapterIndex !== prev.chapterIndex) {
          // a cross-chapter move counts as one screen — the auto-hide tracker
          // gates on the chapter change itself
          movedScreens = 1
        } else if (start !== undefined && prev.start !== undefined && r.size > 0) {
          // renderer.size is the paginator's viewport size (height when scrolled)
          movedScreens = Math.abs(start - prev.start) / r.size
        } else if (page !== undefined && prev.page !== undefined) {
          movedScreens = Math.abs(page - prev.page)
        }
      }
      this.lastRelocatePos = { chapterIndex, start, page }
      if (scrolled && r.size > 0) {
        // in scrolled flow chapterLocation is the section index, not a page —
        // approximate pages-into-chapter by container screens instead
        pageInChapter = Math.floor(r.start / r.size)
        // CFI-based restore pinpoints to an element's bounding rect, putting
        // it at the viewport top — that shifts the position down vs. where the
        // user actually was.  Encode the viewport-relative scroll fraction so
        // goTo({ index, anchor }) restores the exact scrollTop.
        if (chapterIndex !== undefined) {
          // Use r.viewSize (iframe content height), not r.size (viewport height)
          // — scrollToAnchor(anchor) does anchor * viewSize on restore.
          const viewSize = r.viewSize
          if (viewSize > 0) {
            const scrollFrac = r.start / viewSize
            chapterFraction = scrollFrac
            effectiveCfi = `chapter:${chapterIndex}:${scrollFrac.toFixed(6)}`
          }
        }
      }
    } catch {
      // renderer not ready
    }
    const rangeDocument = range?.startContainer?.nodeType === 9
      ? range.startContainer as Document
      : range?.startContainer?.ownerDocument
    const mount = rangeDocument?.getElementById('bookdock-end-of-book')
    if (chapterIndex !== undefined && mount) {
      try {
        const endpointInMount = (node: Node | null | undefined) => {
          while (node) {
            if (node === mount) return true
            node = node.parentNode
          }
          return false
        }
        if (endpointInMount(range?.startContainer) || endpointInMount(range?.endContainer) || range?.intersectsNode?.(mount)) {
          effectiveCfi = `chapter:${chapterIndex}:1`
        }
      } catch {
        // Ignore ranges from a detached section.
      }
    }
    if (chapterFraction === undefined && chapterLocation && Number.isFinite(chapterLocation.current) && Number.isFinite(chapterLocation.total) && chapterLocation.total > 0) {
      chapterFraction = chapterLocation.current / chapterLocation.total
    }
    if (effectiveCfi) this.lastCfi = effectiveCfi
    // Confirm a pending jump only when the position actually moved — a no-op
    // navigation (target resolved to the current location) must not enter the
    // history. Keep pendingJumpFrom intact if relocate fired for the unchanged
    // position (e.g. intermediate container resize while async navigation is
    // still in flight) so the destination arrival can still confirm the jump.
    if (this.pendingJumpFrom !== null && effectiveCfi && effectiveCfi !== this.pendingJumpFrom) {
      this.emit('jumpConfirmed', { cfi: this.pendingJumpFrom })
      this.pendingJumpFrom = null
    }
    const location: ReaderLocation = {
      cfi: effectiveCfi,
      revisionId: this.contentSession?.manifest.revisionId,
      contentCfi,
      percent: frac != null ? Math.round(frac * 100) : 0,
      fraction: frac ?? undefined,
      chapter: tocItem?.label,
      chapterHref: typeof tocItem?.href === 'string' ? tocItem.href : undefined,
      chapterIndex,
      chapterFraction,
      page: chapterIndex != null ? chapterIndex + 1 : undefined,
      total: chapterTotal,
      pageInChapter,
      movedScreens,
      source: this.syncNavigation ? 'sync' : this.ttsNavigation ? 'tts' : 'reader',
      atEnd: this.isAtEnd(),
    }
    this.lastTocLabel = tocItem?.label ?? ''
    this.lastTocHref = typeof tocItem?.href === 'string' ? tocItem.href : ''
    this.lastChapterFraction = chapterFraction
    if (frac != null) this.lastFraction = frac
    this.updateMarginals()
    this.emit('relocated', location)
  }

  // Debounced prefetch of the sections adjacent to the current one: rapid
  // chapter hops restart the timer so only the section the user settles on
  // gets its neighbors warmed in the text memo.
  private scheduleTextPrefetch(chapterIndex: number) {
    if (this.prefetchTimer !== null) clearTimeout(this.prefetchTimer)
    this.prefetchTimer = setTimeout(() => {
      this.prefetchTimer = null
      if (this.destroyed || document.hidden) return
      try { this.book?.textPrefetch?.(chapterIndex) } catch { /* prefetch is best-effort */ }
    }, 300)
  }

  // Destination hint of a user navigation, resolvable synchronously at
  // navigation start. fraction is only known for a chapter start/seek landing
  // (byte-boundary model); a CFI's in-chapter position cannot be pre-computed.
  private resolveNavigationTarget(target?: string): NavigationTarget | null {
    const replacementHit = parseReplacementHitTarget(target)
    let index = resolveNavigationSectionIndex(target)
    const hrefTarget = replacementHit?.spineHref ?? target
    if (index === null && hrefTarget && this.book) {
      const resolved = this.book.resolveHref?.(hrefTarget) ?? this.book.resolveHref?.(decodeURI(hrefTarget))
      const viaMap = this.tocHrefToIndex.get(hrefTarget)
      const hrefIndex = resolved?.index ?? viaMap
      index = typeof hrefIndex === 'number' ? hrefIndex : null
    }
    if (index === null || index < 0 || index >= (this.book?.sections?.length ?? 0)) return null
    const sectionHref = this.book?.sections?.[index]?.id
    const chapterNavigation = Boolean(target && !/^(?:epubcfi\(|search-hit:|chapter:|\d+(?:\.\d+)?$)/.test(target))
    return { sectionIndex: index, ...(sectionHref ? { sectionHref } : {}), ...(target ? { target } : {}), isJump: true, chapterNavigation }
  }

  private emitRevisionNavigation(target?: string, sectionIndex = this.resolveNavigationTarget(target)?.sectionIndex, chapterNavigation?: boolean) {
    const sectionHref = sectionIndex === undefined ? undefined : this.book?.sections?.[sectionIndex]?.id
    this.emit('revisionNavigation', {
      ...(target ? { target } : {}),
      ...(sectionHref ? { sectionHref } : {}),
      chapterNavigation: chapterNavigation ?? Boolean(target && !/^(?:epubcfi\(|search-hit:|chapter:|\d+(?:\.\d+)?$)/.test(target)),
      previousRevisionId: this.contentSession?.manifest.revisionId ?? '',
      previousContentHash: this.contentSession?.manifest.contentHash ?? null,
    })
  }

  // Arm the loading indicator and publish the destination hint immediately —
  // the pre-update must not wait for the anti-flicker flip.
  private beginPendingNavigation(target?: NavigationTarget) {
    // Keep consumers such as auto-reading blocked immediately, while the
    // Reader UI waits for NavigationPending's anti-flicker timer. Otherwise a
    // fast relocate can leave a pre-update spinner with no matching false
    // event because the visible phase never started.
    this.emit('navigatePending', { pending: true, started: true, ...(target ? { target } : {}) })
    return this.navigationPending.begin()
  }

  async restoreSyncedPosition(cfi: string, fraction?: number, requestedAt?: number): Promise<boolean | 'kept'> {
    if (!this.view || this.hasRevisionChanged || this.syncNavigation) return false
    if (this.view.keepsSyncedPosition?.(cfi, requestedAt)) return 'kept'
    const intent = ++this.navigationIntent
    const generation = this.beginPendingNavigation()
    this.syncNavigation = true
    try {
      if (cfi && await this.navigateTo(cfi, { internal: true }) !== false) {
        return !this.destroyed && intent === this.navigationIntent
      }
      if (fraction === undefined || this.destroyed || intent !== this.navigationIntent) return false
      await this.view?.goToFraction(Math.max(0, Math.min(1, fraction)))
      return !this.destroyed && intent === this.navigationIntent
    } catch (error) {
      if ((error as Error & { code?: string }).code === 'READER_REVISION_CHANGED') {
        this.emitRevisionNavigation()
      }
      return false
    } finally {
      this.syncNavigation = false
      this.navigationPending.end(generation)
      if (intent === this.navigationIntent) this.emit('navigatePending', { pending: false })
    }
  }

  async display(target?: string, opts?: { internal?: boolean; showPending?: boolean; bookLink?: boolean }) {
    if (!this.view) return
    if (this.hasRevisionChanged && !opts?.internal) {
      this.emitRevisionNavigation(target)
      return
    }
    // History back/forward is user-initiated but marks itself internal so it
    // doesn't re-enter the back stack; showPending re-arms the indicator.
    if (!opts?.internal || opts?.showPending) {
      const resolvedTarget = this.resolveNavigationTarget(target) ?? undefined
      const intent = ++this.navigationIntent
      const gen = this.beginPendingNavigation(resolvedTarget)
      try {
        if (opts?.bookLink && target) {
          const view = this.view
          const book = this.book
          const destination = book?.resolveHref?.(target) ?? book?.resolveHref?.(decodeURI(target))
          const section = book?.sections?.[destination?.index]
          if (!section) throw new Error('Reading position is unavailable')
          if (target.split('#')[1] && typeof destination.anchor === 'function') {
            const currentDoc = view.renderer?.getContents?.().find(
              (content: { index: number }) => content.index === destination.index,
            )?.doc
            const doc = currentDoc ?? await section.createDocument?.()
            if (intent !== this.navigationIntent || view !== this.view || this.destroyed) return
            if (doc && destination.anchor(doc) == null) throw new Error('Reading position is unavailable')
          }
        }
        const resolved = await this.navigateTo(target, opts)
        if (resolved === false) throw new Error('Reading position is unavailable')
      } catch (err) {
        // User-triggered navigation is commonly fire-and-forget from React
        // handlers. Keep a failed chapter load from becoming an unhandled
        // rejection; initial internal navigation still reaches mount's error
        // path below.
        const error = err instanceof Error ? err : new Error(String(err))
        if ((error as Error & { code?: string }).code === 'READER_REVISION_CHANGED') {
          this.emitRevisionNavigation(target, resolvedTarget?.sectionIndex, resolvedTarget?.chapterNavigation)
          return
        }
        if (target?.startsWith('ai-quote:')) throw error
        console.warn('[FoliateReader] navigation failed:', error)
        if (intent === this.navigationIntent) {
          this.emit('navigateError', {
            target,
            ...(resolvedTarget ? { sectionIndex: resolvedTarget.sectionIndex } : {}),
            error,
          })
        }
        if (opts?.internal && !opts.showPending) throw err
      } finally {
        this.navigationPending.end(gen)
        if (intent === this.navigationIntent) {
          this.emit('navigatePending', { pending: false })
          this.pendingJumpFrom = null
        }
      }
      return
    }
    return this.navigateTo(target, opts)
  }

  private resolveSearchMatchRange(
    doc: Document,
    index: number,
    match: SearchMatch,
    matchIndex?: number,
  ): Range | null {
    const matchTexts = this.searchMatchTexts.get(index)
    if (matchIndex !== undefined && matchIndex >= 0 && matchTexts?.length) {
      const liveText = extractChapterText(doc).text
      const liveRanges = mapMatchTextsToOffsets(liveText, matchTexts.slice(0, matchIndex + 1))
      const liveMatch = liveRanges[matchIndex]
      if (liveMatch) return offsetsToRange(doc, liveMatch.start, liveMatch.start + (match.end - match.start))
      return null
    }
    return offsetsToRange(doc, match.start, match.end)
  }

  private async navigateTo(target?: string, opts?: { internal?: boolean; showPending?: boolean }) {
    if (!this.view) return
    // Only explicit caller-driven navigation counts as a jump; internal
    // re-displays (initial open, history back/forward) pass `internal: true`.
    // The entry is not pushed yet — handleRelocate confirms it once the
    // position actually changed.
    if (!opts?.internal) {
      this.pendingJumpFrom = this.lastCfi ?? ''
      // explicit jump: close the reading segment so the jump stretch never
      // enters the read-union (history back/forward closes in Reader itself)
      this.emit('userJump')
    }
    const renderer = this.view.renderer
    if (!target) {
      if (renderer) return renderer.goTo({ index: 0 })
      return this.view.goTo(0)
    }
    if (target.startsWith('chapter:')) {
      const parts = target.split(':')
      const index = Number(parts[1])
      // Out-of-range section (e.g. after a re-conversion): report failure so
      // the caller can fall back — foliate's own clamp would silently land
      // the view somewhere else and the first relocate would overwrite the
      // saved position with it
      if (Number.isNaN(index) || index >= (this.book?.sections?.length ?? Infinity)) return false
      // chapter:{index}:{scrollFrac} — restore exact scroll proportion
      if (parts[2] !== undefined) {
        const anchor = Number(parts[2])
        if (!Number.isNaN(anchor) && renderer) {
          await renderer.goTo({ index, anchor })
          return true
        }
      }
      // chapter:{index} — navigate to section start (backward compat)
      if (renderer) {
        await renderer.goTo({ index })
        return true
      }
      return false
    }

    const replacementHit = parseReplacementHitTarget(target)
    if (replacementHit) {
      let resolved = this.book?.resolveHref?.(replacementHit.spineHref)
      if (!resolved) resolved = this.book?.resolveHref?.(decodeURI(replacementHit.spineHref))
      const index = resolved?.index ?? this.tocHrefToIndex.get(replacementHit.spineHref)
      if (typeof index !== 'number' || index < 0 || index >= (this.book?.sections?.length ?? Infinity)) return false
      this.activeSearchTarget = null
      this.clearActiveSearchHighlight()
      if (renderer) {
        return renderer.goTo({
          index,
          anchor: (doc: Document) => {
            const range = textContentRangeNearOffset(doc, replacementHit.replacement, replacementHit.textOffset)
            if (range) {
              this.setActiveSearchRange(index, range)
              this.scheduleActiveSearchHighlightClear(2200)
            }
            return range
          },
        })
      }
      return false
    }

    if (target.startsWith('ai-quote:')) {
      const citation = JSON.parse(decodeURIComponent(target.slice('ai-quote:'.length))) as {
        chapterIndex: number; quote: string; sourceCfi?: string; revisionId?: string; chapterHref?: string; textBasis?: string; visibleTextVersion?: string
      }
      if (!Number.isSafeInteger(citation.chapterIndex) || citation.chapterIndex < 0 || !citation.quote || citation.quote.length > 1000) throw new Error('Invalid AI source')
      if (citation.revisionId && this.contentSession?.manifest.revisionId && citation.revisionId !== this.contentSession.manifest.revisionId) throw new Error('AI source revision has changed')
      if (citation.textBasis === 'reader' && citation.visibleTextVersion && citation.visibleTextVersion !== this.getAiCorpusVersion()) throw new Error('AI source text has changed')
      let sectionIndex = this.aiCorpusSectionIndices()[citation.chapterIndex]
      if (citation.chapterHref) {
        const matches = (this.book?.sections ?? []).flatMap((section: { id?: string }, index: number) =>
          section.id && normalizeBookHref(section.id) === normalizeBookHref(citation.chapterHref!) ? [index] : [])
        if (matches.length !== 1) throw new Error('AI source chapter is unavailable')
        sectionIndex = matches[0]
      }
      if (sectionIndex === undefined || !this.book || !renderer) throw new Error('AI source chapter is unavailable')
      const readingVersion = this.getAiCorpusVersion()
      let quote = citation.quote
      if (citation.textBasis !== 'reader') {
        const escaped = quote.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
        let markup = `<html><body><p>${escaped}</p></body></html>`
        if (this.replacements.length) markup = await applyBrowserTextReplacements(markup, this.replacements, 'text/html')
        if (this.conversion !== 'off') markup = await convertChinese(markup, this.conversion)
        quote = extractChapterText(new DOMParser().parseFromString(markup, 'text/html')).text
      }
      if (citation.sourceCfi?.startsWith('epubcfi(')) {
        const resolved = this.book.resolveCFI?.(citation.sourceCfi)
        if (!resolved || resolved.index !== sectionIndex) throw new Error('AI source anchor has changed')
        return renderer.goTo({ index: sectionIndex, anchor: (doc: Document) => {
          if (this.getAiCorpusVersion() !== readingVersion) throw new Error('AI source text has changed')
          const range = resolved.anchor(doc) as Range | null
          if (!range || !range.toString().replace(/\s+/g, '').startsWith(quote.replace(/\s+/g, ''))) throw new Error('AI source anchor has changed')
          this.setActiveSearchRange(sectionIndex!, range)
          this.scheduleActiveSearchHighlightClear(4000)
          return range
        } })
      }
      const chapter = await getChapterText(this.book, sectionIndex, { chineseConversion: this.conversion, replacements: this.replacements })
      if (this.destroyed || this.getAiCorpusVersion() !== readingVersion || !chapter || !findUniqueQuoteRange(chapter.text, quote)) throw new Error('AI source is missing or ambiguous')
      return renderer.goTo({ index: sectionIndex, anchor: (doc: Document) => {
        if (this.getAiCorpusVersion() !== readingVersion) throw new Error('AI source text has changed')
        const prepared = prepareSearchDocument(doc)
        const hit = findUniqueQuoteRange(prepared.text, quote)
        const range = hit ? prepared.toRange(hit.start, hit.end) : null
        if (!range) throw new Error('AI source is missing or ambiguous')
        this.setActiveSearchRange(sectionIndex!, range)
        this.scheduleActiveSearchHighlightClear(4000)
        return range
      } })
    }

    // search-hit-chapter:{chapterIndex}:{start}:{end} — AI citation target.
    // AI chapter indexes follow the visible TOC corpus, not raw Foliate sections.
    if (target.startsWith('search-hit-chapter:')) {
      const parts = target.split(':')
      const chapterIndex = Number(parts[1])
      const start = Number(parts[2])
      const end = Number(parts[3])
      const sectionIndex = this.aiCorpusSectionIndices()[chapterIndex]
      if (![chapterIndex, start, end, sectionIndex].every(Number.isFinite)) return
      if (renderer) {
        return renderer.goTo({
          index: sectionIndex,
          anchor: (doc: Document) => {
            const range = offsetsToRange(doc, start, end)
            if (range) {
              this.setActiveSearchRange(sectionIndex, range)
              this.scheduleActiveSearchHighlightClear(4000)
            }
            return range
          },
        })
      }
      return
    }

    // search-hit:{sectionIndex}:{start}:{end} — lazy jump target for reader search results.
    // No CFI is computed at search time; the anchor resolves the plain-text
    // span to a Range on the freshly loaded section document, so both reading
    // modes land on the exact match (paginator treats Range anchors uniformly).
    if (target.startsWith('search-hit:')) {
      const parts = target.split(':')
      const index = Number(parts[1])
      const start = Number(parts[2])
      const end = Number(parts[3])
      if (![index, start, end].every(Number.isFinite)) return
      this.activeSearchTarget = { index, start, end }
      if (renderer) {
        const match = { start, end }
        const matchIndex = this.searchMatchOffsets
          .get(index)
          ?.findIndex((item) => item.start === start && item.end === end)
        return renderer.goTo({
          index,
          anchor: (doc: Document) => {
            const range = this.resolveSearchMatchRange(doc, index, match, matchIndex)
            if (range) this.setActiveSearchRange(index, range)
            return range
          },
        })
      }
      return
    }

    // CFI locations (search results, bookmarks, selections) go straight to
    // View.goTo — href resolution would mangle or reject them
    if (/^epubcfi\(/.test(target)) {
      try {
        const resolved = await this.view.goTo(target)
        if (!resolved) {
          console.warn('[FoliateReader] CFI navigation returned nothing:', target)
          return false
        }
        return true
      } catch (err) {
        console.error('[FoliateReader] CFI navigation failed:', target, err)
        return false
      }
    }

    // Try EPUB's built-in href resolver (handles path normalization)
    let resolved = this.book?.resolveHref?.(target)
    if (!resolved) {
      // Try decoding the path — sometimes there's an encoding mismatch
      resolved = this.book?.resolveHref?.(decodeURI(target))
    }
    if (!resolved) {
      // Fallback: look up TOC href in our index map
      const index = this.tocHrefToIndex.get(target)
      if (index !== undefined) resolved = { index }
    }
    if (resolved && renderer) {
      return renderer.goTo(resolved)
    }

    // View.goTo catches unresolved locations internally. Preserve that failure
    // for the existing navigation-error event instead of claiming a jump.
    return Boolean(await this.view.goTo(target))
  }

  // Page turns only arm the indicator when they will cross a chapter
  // boundary — an animated intra-chapter turn alone takes >200ms, which would
  // flash the spinner on every page flip. Crossing turns arm it only when the
  // adjacent chapter's text is cold (prefetch miss) — warm turns load too
  // fast to need the spinner (see shouldArmPending).
  async next() {
    if (!this.view) return
    this.navigationIntent++
    this.emit('userInteraction')
    if (this.readingMode === 'page'
      && !turnsCrossChapter(1, this.view.renderer?.page, this.view.renderer?.pages)) {
      try {
        await this.view.next()
      } catch (err) {
        console.warn('[FoliateReader] next-page navigation failed:', err)
      }
      return
    }
    // scroll-mode chapter switch skips the current chapter's tail — an explicit
    // jump, so close the reading segment; a page-mode turn merely crossing the
    // boundary is continuous reading (that page was read) and must not close
    if (this.readingMode === 'scroll') this.emit('userJump')
    const nextIndex = this.currentSectionIndex + 1
    if (this.hasRevisionChanged) {
      if (nextIndex < (this.book?.sections?.length ?? 0)) this.emitRevisionNavigation(undefined, nextIndex, true)
      return
    }
    const armTarget = nextIndex < (this.book?.sections?.length ?? 0) ? { sectionIndex: nextIndex } : undefined
    const pending = shouldArmPending(1, this.book, this.currentSectionIndex) || armTarget
      ? this.beginPendingNavigation(armTarget)
      : null
    try {
      if (this.readingMode === 'page') {
        await this.view?.next()
      } else {
        await this.view?.renderer?.nextSection()
      }
    } catch (err) {
      const error = err instanceof Error ? err : new Error(String(err))
      if ((error as Error & { code?: string }).code === 'READER_REVISION_CHANGED') {
        this.emitRevisionNavigation(undefined, nextIndex, true)
        return
      }
      console.warn('[FoliateReader] next navigation failed:', error)
      this.emit('navigateError', { target: `chapter:${nextIndex}`, sectionIndex: nextIndex, error })
    } finally {
      if (pending !== null) {
        this.navigationPending.end(pending)
        this.emit('navigatePending', { pending: false })
      }
    }
  }

  async prev() {
    if (!this.view) return
    this.navigationIntent++
    this.emit('userInteraction')
    if (this.readingMode === 'page'
      && !turnsCrossChapter(-1, this.view.renderer?.page, this.view.renderer?.pages)) {
      try {
        await this.view.prev()
      } catch (err) {
        console.warn('[FoliateReader] previous-page navigation failed:', err)
      }
      return
    }
    if (this.readingMode === 'scroll') this.emit('userJump')
    const prevIndex = this.currentSectionIndex - 1
    if (this.hasRevisionChanged) {
      if (prevIndex >= 0) this.emitRevisionNavigation(undefined, prevIndex, true)
      return
    }
    const armTarget = prevIndex >= 0 ? { sectionIndex: prevIndex } : undefined
    const pending = shouldArmPending(-1, this.book, this.currentSectionIndex) || armTarget
      ? this.beginPendingNavigation(armTarget)
      : null
    try {
      if (this.readingMode === 'page') {
        await this.view?.prev()
      } else {
        await this.view?.renderer?.prevSection()
      }
    } catch (err) {
      const error = err instanceof Error ? err : new Error(String(err))
      if ((error as Error & { code?: string }).code === 'READER_REVISION_CHANGED') {
        this.emitRevisionNavigation(undefined, prevIndex, true)
        return
      }
      console.warn('[FoliateReader] previous navigation failed:', error)
      this.emit('navigateError', { target: `chapter:${prevIndex}`, sectionIndex: prevIndex, error })
    } finally {
      if (pending !== null) {
        this.navigationPending.end(pending)
        this.emit('navigatePending', { pending: false })
      }
    }
  }

  applyReadingMode(mode: ReadingMode) {
    const effectiveMode = this.book?.rendition?.duokanVerticalComic ? 'scroll' : mode
    this.readingMode = effectiveMode
    this.emit('readingSettingsChanged')
    if (!this.view?.renderer) return
    this.view.renderer.setAttribute('flow', effectiveMode === 'page' ? 'paginated' : 'scrolled')
    this.updateLayout()
    this.applyStyles()
    const repaintHighlights = () => {
      for (const doc of this.docHighlightResults.keys()) this.paintDocHighlights(doc)
    }
    repaintHighlights()
    requestAnimationFrame(() => {
      if (this.destroyed || this.readingMode !== mode) return
      repaintHighlights()
    })
  }

  applyPageColumns(columns: number) {
    this.pageColumns = Math.max(1, Math.min(3, columns))
    this.emit('readingSettingsChanged')
    if (!this.view?.renderer) return
    this.view.renderer.setAttribute('max-column-count', String(this.pageColumns))
  }

  applyColumnGap(gapPercent: number) {
    this.columnGap = Math.max(0, Math.min(15, gapPercent))
    this.emit('readingSettingsChanged')
    if (!this.view?.renderer) return
    this.view.renderer.setAttribute('gap', `${this.columnGap}%`)
  }

  applyPageAnimation(enabled: boolean) {
    this.pageAnimation = enabled
    this.emit('readingSettingsChanged')
    if (!this.view?.renderer) return
    this.view.renderer.toggleAttribute('animated', enabled)
  }

  applyShowHeader(enabled: boolean) {
    this.showHeader = enabled
    this.emit('readingSettingsChanged')
    if (!this.view?.renderer) return
    this.view.renderer.toggleAttribute('show-header', enabled)
    if (this.readingMode !== 'page') this.applyStyles()
  }

  applyShowFooter(enabled: boolean) {
    this.showFooter = enabled
    this.emit('readingSettingsChanged')
    if (!this.view?.renderer) return
    this.view.renderer.toggleAttribute('show-footer', enabled)
  }

  private bookTitle(): string {
    const title = this.book?.metadata?.title
    return typeof title === 'string' ? title : ''
  }

  // Phase-2 user stylesheets: content CSS rides the same per-document
  // lifecycle as the reader stylesheet (ensureDocumentStyles), the UI
  // outside-rooted subset mirrors it onto the section canvases. Both are
  // re-validated here so a stale or corrupted payload can never inject.
  // Phase-4 asset references resolve to temporary URLs at this boundary only
  // (the flowing CSS keeps its author form), so re-validation cannot reject a
  // legal image and no arbitrary URL gets through.
  applyUserContentCss(css: string, resolveAsset: ThemeAssetResolver = () => null, fontSources?: ThemeFontSources) {
    const { scopedCss } = validateContentCss(css, { resolve: resolveAsset })
    // Phase-5 font references resolve after validation: `bd-font:` tokens are
    // plain quoted family strings there, and only known ids are rewritten, so
    // injection re-validation never sees a resolved family and an unresolvable
    // reference simply stays an unknown family the declaration falls through.
    const resolved = resolveThemeFontRefs(scopedCss, fontSources)
    if (this.userContentStyleSheet === resolved.css && this.themeFontFacesCss === resolved.faces) return
    this.userContentStyleSheet = resolved.css
    this.themeFontFacesCss = resolved.faces
    this.syncUserStyleSheets()
    if (this.highlightRules.length) this.refreshDocHighlights()
  }

  applyUserUiOutsideCss(css: string, resolveAsset: ThemeAssetResolver = () => null) {
    const { outsideCss, decorationCss } = validateUiCss(css, { resolve: resolveAsset })
    // A decoration-only change still needs the background repaint (the
    // transparent-canvas mode depends on the decoration sheet being non-empty)
    if (this.userUiOutsideStyleSheet === outsideCss && this.userUiDecorationStyleSheet === decorationCss) return
    this.userUiOutsideStyleSheet = outsideCss
    this.userUiDecorationStyleSheet = decorationCss
    this.view?.renderer?.setOutsideDecoration?.(decorationCss)
    this.syncUserStyleSheets()
  }

  // Phase-3 automatic highlights: re-validate at the injection boundary and
  // recompute every live section when the rule set changes; an empty list
  // clears whatever is drawn. Rules are matched against the live displayed
  // text (post conversion/replacement), never on the UI thread for regexes.
  applyHighlightRules(rules: HighlightRuleDef[]) {
    const normalized = sanitizeHighlightRulesField(rules).map(({ sampleText: _sampleText, ...rule }) => rule)
    const json = JSON.stringify(normalized)
    if (json === this.highlightRulesJson) return
    this.highlightRulesJson = json
    this.highlightRules = normalized
    this.refreshDocHighlights()
  }

  private refreshDocHighlights() {
    this.highlightGeneration++
    this.highlightEngine.dispose()
    for (const doc of this.activeDocs) this.computeDocHighlights(doc)
  }

  private clearDocHighlightLayer(doc: Document) {
    this.docHighlightJobs.delete(doc)
    this.docHighlightResults.delete(doc)
    this.docHighlightEmpty.delete(doc)
    const layer = this.docHighlightLayers.get(doc)
    if (!layer) return
    clearDocHighlights(doc, layer)
    this.docHighlightLayers.delete(doc)
  }

  private computeDocHighlights(doc: Document) {
    if (this.view?.isFixedLayout) return
    if (!this.highlightRules.length) {
      this.clearDocHighlightLayer(doc)
      return
    }
    const paragraphs = collectHighlightParagraphs(doc)
    const texts = paragraphs.map((p) => p.text)
    if (!paragraphs.length) {
      this.clearDocHighlightLayer(doc)
      // The section is attached but has no text yet: leave a marker so the
      // next sync retries instead of leaving the chapter unhighlighted until a
      // full remount.
      this.docHighlightEmpty.add(doc)
      return
    }
    this.docHighlightEmpty.delete(doc)
    const generation = this.highlightGeneration
    const job = {}
    this.docHighlightJobs.set(doc, job)
    void this.highlightEngine.run(texts, this.highlightRules).then((segments) => {
      // Stale replies — rule set changed, book closed, section unloaded —
      // must never paint into the current document.
      if (this.destroyed || generation !== this.highlightGeneration || this.docHighlightJobs.get(doc) !== job || !this.activeDocs.has(doc)) return
      this.docHighlightResults.set(doc, { paragraphs, segments })
      this.paintDocHighlights(doc)
    })
  }

  /** Paint the cached match result of one section, letting manual annotations
   *  win the effects they cover. Nothing here re-runs the matcher, so an
   *  annotation change only repaints. */
  private paintDocHighlights(doc: Document) {
    const result = this.docHighlightResults.get(doc)
    if (!result || this.view?.isFixedLayout) return
    let layer = this.docHighlightLayers.get(doc)
    if (!layer) {
      layer = createDocHighlightLayer()
      this.docHighlightLayers.set(doc, layer)
    }
    const annotations = this.manualOverlapRanges(doc)
    const yields = annotations.length ? collectYieldIntervals(result.paragraphs, annotations) : []
    const painted = annotations.length
      ? result.segments.map((segments, index) => applyManualYield(segments, yields[index] ?? []))
      : result.segments
    const section = this.view?.renderer?.getContents?.().find((item: { doc: Document }) => item.doc === doc)
    const overlay = section?.overlayer as HighlightInkOverlay | undefined
    applyDocHighlights(doc, result.paragraphs, painted, layer,
      typeof overlay?.setHighlightInk === 'function' ? overlay : null, this.noteInkOpacity())
  }

  /** Manual annotations of this section as paint-yield intervals. A manual line
   *  mark suppresses only the automatic line; a marker suppresses only the
   *  automatic background. Cached by annotation signature: the ranges only
   *  depend on the document, so a repaint for another reason reuses them. */
  private manualOverlapRanges(doc: Document): ManualAnnotation[] {
    if (!this.annotationMap.size) return []
    const signature = this.manualOverlapSignature
    const cached = this.docManualOverlaps.get(doc)
    if (cached?.signature === signature) return cached.annotations
    const contents = this.view?.renderer?.getContents?.() ?? []
    const content = contents.find((item: { doc: Document }) => item.doc === doc)
    if (!content) return []
    const annotations: ManualAnnotation[] = []
    for (const annotation of this.annotationMap.values()) {
      // Mirrors handleDrawAnnotation: a note and an unstyled/underlined/
      // squiggly highlight draw ink, only the marker style fills a background.
      const line = annotation.type === 'note' || annotation.style !== 'highlight'
      const background = annotation.type === 'highlight' && annotation.style === 'highlight'
      if (!line && !background) continue
      const range = this.rangeForAnnotationCfi(annotation.cfiRange, doc, content.index)
      if (!range) continue
      annotations.push({ range, line, background })
    }
    this.docManualOverlaps.set(doc, { signature, annotations })
    return annotations
  }

  private rangeForAnnotationCfi(cfi: string, doc: Document, index: number): Range | null {
    if (!cfi.startsWith('epubcfi(')) return null
    try {
      const resolved = this.view?.resolveCFI?.(cfi)
      if (resolved?.index !== index || typeof resolved.anchor !== 'function') return null
      const range = resolved.anchor(doc) as Range | null
      return range?.startContainer ? range : null
    } catch {
      return null
    }
  }

  private syncUserStyleSheets() {
    const update = () => {
      for (const doc of this.activeDocs) this.ensureUserStyleSheets(doc)
    }
    const renderer = this.view?.renderer
    if (renderer?.updateSectionStyles) renderer.updateSectionStyles(update)
    else update()
  }

  /** Create/update/move/remove this document's user style sheets. Always
   *  appended last so user rules keep their place after the reader's own
   *  sheet (later sheets win ties, and `!important` beats the reader's). */
  private ensureUserStyleSheets(doc: Document) {
    if (this.view?.isFixedLayout) return
    const sync = (current: string, map: Map<Document, HTMLStyleElement>, kind: string) => {
      const existing = map.get(doc)
      if (!current) {
        existing?.remove()
        if (existing) map.delete(doc)
        return
      }
      const head = doc.head
      if (!head) return
      const el = existing ?? (() => {
        const next = doc.createElement('style')
        next.dataset.bdUserThemeCss = kind
        map.set(doc, next)
        head.appendChild(next)
        return next
      })()
      if (el.textContent !== current) el.textContent = current
      head.appendChild(el)
    }
    sync(this.userContentStyleSheet, this.userContentStyles, 'content')
    sync(this.userUiOutsideStyleSheet, this.userUiStyles, 'ui-outside')
    // Theme font faces live in their own sheet: `@import` is only valid at the
    // top of a stylesheet, and this element is rewritten whenever a referenced
    // face resolves or disappears.
    const fontSheet = this.themeFontStyles.get(doc)
    if (!this.themeFontFacesCss) {
      fontSheet?.remove()
      this.themeFontStyles.delete(doc)
    } else if (doc.head) {
      const el = fontSheet ?? (() => {
        const next = doc.createElement('style')
        next.dataset.bdThemeFonts = ''
        this.themeFontStyles.set(doc, next)
        doc.head.appendChild(next)
        return next
      })()
      if (el.textContent !== this.themeFontFacesCss) el.textContent = this.themeFontFacesCss
      if (el.parentNode !== doc.head) doc.head.appendChild(el)
    }
  }

  applyReadingTheme(theme: {
    bg: string
    text: string
    primary?: string
    scrolled?: { page: string; outside: string; wallpaper?: string }
    wallpaper?: { url: string; opacity?: number; blur?: number }
  }) {
    const prevDark = !isLightCssColor(this.theme.bg)
    const prevBg = this.theme.bg
    const prevScrolledPage = this.theme.scrolled?.page
    const prevScrolledOutside = this.theme.scrolled?.outside
    const prevWallpaper = this.theme.wallpaper?.url ?? this.theme.scrolled?.wallpaper ?? null
    this.theme = theme
    this.emit('readingSettingsChanged')
    if (!this.view?.renderer) return
    const nextDark = !isLightCssColor(theme.bg)
    const ttsStyle = resolveTtsHighlightStyle({
      bg: this.readingMode === 'scroll' ? (theme.scrolled?.page ?? theme.bg) : theme.bg,
      fg: theme.text,
      primary: theme.primary,
    })
    this.view.renderer.style.setProperty('--bd-tts-highlight', ttsStyle.sentenceColor)
    this.view.renderer.style.setProperty('--bd-tts-word-highlight', ttsStyle.wordColor)
    this.view.renderer.style.setProperty('--bd-tts-highlight-opacity', String(ttsStyle.sentenceOpacity))
    this.view.renderer.style.setProperty('--bd-tts-word-highlight-opacity', String(ttsStyle.wordOpacity))
    this.view.renderer.style.setProperty('--bd-tts-highlight-blend-mode', ttsStyle.blendMode)
    this.view.renderer.style.setProperty('--bd-search-highlight', searchHighlightColor(theme))
    this.view.renderer.style.setProperty('--bd-search-active-highlight', searchActiveHighlightColor(theme))
    this.view.renderer.style.setProperty('--bd-search-active-border', searchActiveBorderColor(theme))
    const hasWp = Boolean(theme.wallpaper?.url)
    const nextWallpaper = theme.wallpaper?.url ?? theme.scrolled?.wallpaper ?? null
    this.view.renderer.style.setProperty('background-color', hasWp ? 'transparent' : theme.bg)
    if (theme.wallpaper?.url) {
      this.view.renderer.setAttribute('wallpaper-url', theme.wallpaper.url)
      this.view.renderer.style.setProperty('--bg-texture-id', 'custom-wallpaper')
    } else {
      this.view.renderer.removeAttribute('wallpaper-url')
      this.view.renderer.style.removeProperty('--bg-texture-id')
    }
    if (this.view.isFixedLayout) {
      const contents = this.view.renderer.getContents?.() as Array<{ doc?: Document }> | undefined
      for (const { doc } of contents ?? []) {
        if (doc) this.applyFixedLayoutDocumentStyles(doc)
      }
    }
    // Sync iframe CSS custom properties, wallpaper state, and dark class before
    // mutating renderer attributes so paginator's `#replaceBackground()` reads
    // the new values without needing a full stylesheet rebuild.
    this.syncActiveDocsTheme()
    this.applyScrolledThemeAttributes(this.view.renderer, theme)
    this.view.renderer.setAttribute('background-color', theme.bg)
    const colorAttrsChanged = prevBg !== theme.bg
      || prevScrolledPage !== theme.scrolled?.page
      || prevScrolledOutside !== theme.scrolled?.outside
    if (!this.appStyleSheet) {
      this.applyStyles()
    } else if (prevWallpaper !== nextWallpaper && !colorAttrsChanged) {
      this.view.renderer.refreshContent?.()
    }
    if (prevDark !== nextDark) {
      for (const doc of this.docHighlightResults.keys()) this.paintDocHighlights(doc)
      for (const value of this.renderedAnnotations.keys()) {
        const annotation = this.annotationMap.get(value)
        if (annotation?.style === 'highlight' || annotation?.type === 'note') this.addAnnotationValue(value, false)
      }
    }
  }

  // Scrolled-flow dual colors (phase-1 rolling book page): the paginator reads
  // these attributes when it paints the section canvas and body column. The
  // `background-color` attribute stays the single paginated/fixed-layout
  // canvas; absent scrolled attributes keep the legacy single-canvas path.
  // Phase-4: the resolved wallpaper URL rides the same attributes (absent =
  // plain outside color; the URL is a pooled temporary blob URL).
  private applyScrolledThemeAttributes(renderer: HTMLElement, theme: {
    scrolled?: { page: string; outside: string; wallpaper?: string }
    wallpaper?: { url: string; opacity?: number; blur?: number }
  }) {
    if (theme.scrolled) {
      renderer.setAttribute('scrolled-page-color', theme.scrolled.page)
      renderer.setAttribute('scrolled-outside-color', theme.scrolled.outside)
      if (!theme.wallpaper?.url && theme.scrolled.wallpaper) {
        renderer.setAttribute('scrolled-outside-image', theme.scrolled.wallpaper)
      } else {
        renderer.removeAttribute('scrolled-outside-image')
      }
    } else {
      renderer.removeAttribute('scrolled-page-color')
      renderer.removeAttribute('scrolled-outside-color')
      renderer.removeAttribute('scrolled-outside-image')
    }
  }

  private syncDocTheme(doc: Document) {
    const isDarkTheme = !isLightCssColor(this.theme.bg)
    const scheme = isDarkTheme ? 'dark' : 'light'
    const hasWallpaper = Boolean(this.theme.wallpaper?.url)
    const ttsStyle = resolveTtsHighlightStyle({
      bg: this.readingMode === 'scroll' ? (this.theme.scrolled?.page ?? this.theme.bg) : this.theme.bg,
      fg: this.theme.text,
      primary: this.theme.primary,
    })
    try {
      const rootStyle = doc.documentElement.style
      rootStyle.colorScheme = scheme
      rootStyle.setProperty('--bd-theme-bg', this.theme.bg)
      rootStyle.setProperty('--theme-bg-color', this.theme.bg)
      rootStyle.setProperty('--bd-theme-text', this.theme.text)
      rootStyle.setProperty('--bd-theme-primary', this.theme.primary ?? this.theme.text)
      rootStyle.setProperty('--bd-tts-highlight', ttsStyle.sentenceColor)
      rootStyle.setProperty('--bd-tts-word-highlight', ttsStyle.wordColor)
      rootStyle.setProperty('--bd-tts-highlight-opacity', String(ttsStyle.sentenceOpacity))
      rootStyle.setProperty('--bd-tts-word-highlight-opacity', String(ttsStyle.wordOpacity))
      rootStyle.setProperty('--bd-tts-highlight-blend-mode', ttsStyle.blendMode)
      rootStyle.setProperty('--bd-search-highlight', searchHighlightColor(this.theme))
      rootStyle.setProperty('--bd-search-active-highlight', searchActiveHighlightColor(this.theme))
      rootStyle.setProperty('--bd-search-active-border', searchActiveBorderColor(this.theme))
      if (hasWallpaper) {
        rootStyle.setProperty('--bg-texture-id', 'custom-wallpaper')
        rootStyle.setProperty('--bd-selection-mix-base', 'transparent')
        doc.documentElement.setAttribute('data-bd-has-wallpaper', 'true')
      } else {
        rootStyle.removeProperty('--bg-texture-id')
        rootStyle.removeProperty('--bd-selection-mix-base')
        doc.documentElement.removeAttribute('data-bd-has-wallpaper')
      }
      doc.documentElement.setAttribute('data-theme', scheme)
      doc.documentElement.classList.toggle('dark', isDarkTheme)
      doc.body?.classList.toggle('dark', isDarkTheme)
    } catch {
      // iframe doc may be detached
    }
  }

  private syncActiveDocsTheme() {
    for (const doc of this.activeDocs) this.syncDocTheme(doc)
  }

  setFontReadyWaiter(waiter: ((signal: AbortSignal) => Promise<void>) | null) {
    this.fontReadyWaiter = waiter
  }

  private clearPendingFontSwap() {
    this.fontSwapAbort?.abort()
    this.fontSwapAbort = null
    this.pendingFont = null
    for (const style of this.preloadingFontStyles.values()) style.remove()
    this.preloadingFontStyles.clear()
  }

  private commitFont(cfg: FontConfig) {
    this.font = cfg
    this.emit('readingSettingsChanged')
    this.applyStyles()
  }

  private createFontStyleElement(doc: Document, css: string): HTMLStyleElement {
    const style = doc.createElement('style')
    style.dataset.bdReaderFonts = ''
    style.dataset.loadState = css.includes('@import') ? 'loading' : 'loaded'
    style.onload = () => { style.dataset.loadState = 'loaded' }
    style.onerror = () => { style.dataset.loadState = 'error' }
    style.textContent = css
    return style
  }

  applyFont(cfg: FontConfig) {
    const nextCss = cfg.fontCss ?? ''
    const prevCss = this.font.fontCss ?? ''
    const forceFont = this.bookFormat === 'txt'
      || (this.bookFormat === 'epub' && !this.view?.isFixedLayout && cfg.overrideBookFont)
      || this.shouldApplyCleanReading()
    const contents = this.view?.renderer?.getContents?.() ?? []
    const visibleDoc = (contents.find((content: { index: number }) => content.index === this.currentSectionIndex)?.doc
      ?? contents[0]?.doc) as Document | undefined

    const shouldPreload = Boolean(nextCss)
      && nextCss !== prevCss
      && forceFont
      && !this.view?.isFixedLayout
      && Boolean(visibleDoc)
      && typeof visibleDoc?.fonts?.load === 'function'
      && this.documentHasAppStyles(visibleDoc)

    if (!shouldPreload || !visibleDoc) {
      this.clearPendingFontSwap()
      this.commitFont(cfg)
      return
    }

    if (this.pendingFont && (this.pendingFont.fontCss ?? '') === nextCss) {
      this.pendingFont = cfg
      return
    }

    this.clearPendingFontSwap()
    const controller = new AbortController()
    this.fontSwapAbort = controller
    this.pendingFont = cfg
    for (const content of contents) {
      const doc = content.doc as Document | undefined
      if (!doc?.head) continue
      const preloadStyle = this.createFontStyleElement(doc, nextCss)
      doc.head.prepend(preloadStyle)
      this.preloadingFontStyles.set(doc, preloadStyle)
    }

    const stack = cfg.fontStack ?? FONT_OPTIONS[0].value
    void preloadReaderFont(
      visibleDoc,
      { stack, size: cfg.size, weight: cfg.fontWeight },
      controller.signal,
      this.container?.getBoundingClientRect(),
      this.fontWaitTimeoutMs(nextCss),
    ).finally(() => {
      if (this.destroyed || controller.signal.aborted || this.fontSwapAbort !== controller) return
      const next = this.pendingFont ?? cfg
      for (const [doc, preloadStyle] of this.preloadingFontStyles) {
        const previous = this.fontStyles.get(doc)
        if (previous && previous !== preloadStyle) previous.remove()
        this.fontStyles.set(doc, preloadStyle)
      }
      this.preloadingFontStyles.clear()
      this.fontSwapAbort = null
      this.pendingFont = null
      this.commitFont(next)
    })
  }

  applyParagraphStyle(cfg: ParagraphStyle) {
    this.paragraph = cfg
    this.emit('readingSettingsChanged')
    for (const doc of this.activeDocs) setEpubParagraphWhitespace(doc, this.shouldNormalizeParagraphWhitespace())
    this.applyStyles()
    this.updateLayout()
  }

  // The forced-override toggles apply only inside normal reflowable EPUB; TXT
  // (generated content, no authored typography to preserve) and clean reading
  // always read with the reader's own settings regardless of the toggles, and
  // fixed-layout books skip the overrides entirely.
  private shouldForceBookLayout(): boolean {
    return this.bookFormat === 'txt'
      || (this.bookFormat === 'epub' && !this.view?.isFixedLayout && this.paragraph.overrideBookLayout)
  }

  private shouldApplyCleanReading(): boolean {
    return this.cleanReading && canUseCleanReading(this.bookFormat, this.view?.isFixedLayout ? 'pre-paginated' : undefined)
  }

  private shouldForceBookdockFont(): boolean {
    return this.bookFormat === 'txt'
      || (this.bookFormat === 'epub' && !this.view?.isFixedLayout && this.font.overrideBookFont)
      || this.shouldApplyCleanReading()
  }

  // 段落前导空白归一是格式行为：TXT 生成段落自带全角缩进（与阅读器的缩进
  // 设置二选一），与覆盖开关无关。
  private shouldNormalizeParagraphWhitespace(): boolean {
    return this.shouldForceBookLayout() || this.shouldApplyCleanReading()
  }

  applyPageWidth(width: number) {
    this.pageWidth = width
    this.emit('readingSettingsChanged')
    this.updateLayout()
  }

  // Width semantics are shared between modes: effective content width =
  // min(pageWidth, viewport - 2 * horizontalPadding), pageWidth = 0 means
  // "auto" (no cap). In page mode the paginator resolves this from two
  // independent inputs — `max-inline-size` (the cap; a huge sentinel for
  // auto) and `gutter` (the minimum distance to the viewport edges) —
  // because body padding inside the iframe only applies to the first/last
  // page of the fragmented flow. In scrolled mode the same formula falls
  // out of body max-width + body padding (body stays content-box, so
  // max-width caps the text and the padding sits outside it). Vertical
  // insets in page mode go through the paginator's top/bottom-margin.
  private updateLayout() {
    if (!this.view?.renderer) return
    const isPage = this.readingMode === 'page'
    const cap = this.pageWidth > 0 ? Math.max(320, this.pageWidth) : 100000
    this.view.renderer.setAttribute('max-inline-size', String(cap))
    this.view.renderer.setAttribute('gutter', `${this.paragraph.horizontalPadding}px`)
    const vPad = isPage ? this.paragraph.verticalPadding : 0
    this.view.renderer.setAttribute('top-margin', `${vPad}px`)
    this.view.renderer.setAttribute('bottom-margin', `${vPad}px`)
  }

  private conversionReload: Promise<void> = Promise.resolve()

  applyChineseConversion(mode: ChineseConversion): Promise<void> {
    if (mode === this.conversion) return this.conversionReload
    this.searchAbort?.abort()
    this.conversion = mode
    this.emit('readingSettingsChanged')
    conversionMode = mode
    if (!this.view || !this.book) return Promise.resolve()
    // Serialize reloads: rapid toggles must not interleave close/open, or two
    // renderer elements would stack inside the view.
    this.conversionReload = this.conversionReload
      .catch(() => {})
      .then(() => this.reloadViewForConversion())
    return this.conversionReload
  }

  // Text replacements (文本替换 P1): same load-time caching as Chinese
  // conversion, so a rule-set change takes effect via the same close/reopen
  // reload. The module-level rules are always updated — they are what the
  // transformTarget listener reads for sections loaded after this call.
  applyTextReplacements(rules: TextReplacementRule[]): Promise<void> {
    this.replacements = rules
    const json = JSON.stringify(rules)
    if (json === this.replacementsJson) return this.conversionReload
    this.searchAbort?.abort()
    this.replacementsJson = json
    this.emit('readingSettingsChanged')
    setActiveReplacements(rules)
    if (!this.view || !this.book) return Promise.resolve()
    this.conversionReload = this.conversionReload
      .catch(() => {})
      .then(() => this.reloadViewForConversion())
    return this.conversionReload
  }

  private async reloadViewForConversion() {
    // Load-time content replacements (text replacements, Chinese conversion) are
    // cached per section URL, so a change only takes effect by tearing the
    // view down — paginator
    // destroy() unloads every loaded section (adjacent preloads in continuous
    // mode included), clearing the loader cache — and reopening it.
    this.emit('ttsInvalidated')
    this.clearTtsHighlight()
    const cfi = this.lastCfi
    const fraction = this.lastFraction
    // The view is gone while it is rebuilt: the host must cover the reading
    // area again, otherwise the empty/bare frame is shown as-is.
    this.emit('viewRebuilding', { pending: true })
    try {
      try { this.view.close() } catch { /* partial init */ }
      if (this.destroyed) return
      await applyTocConversion(this.book, this.conversion)
      await this.view.open(this.book)
      if (this.destroyed) return
      this.emitTocReady()
      // close() drops the renderer element, so renderer-level attributes and
      // styles must be re-applied.
      this.applyAllSettings()
      try {
        if (cfi) await this.display(cfi, { internal: true })
        else if (fraction != null) await this.view.goToFraction(fraction)
      } catch {
        // position may no longer resolve after conversion
      }
      // The rebuilt view starts from an empty renderer: the sections that
      // come back must be styled before the reader is shown again.
      for (const content of this.view?.renderer?.getContents?.() ?? []) {
        this.ensureDocumentStyles((content as { doc?: Document }).doc)
      }
    } finally {
      if (!this.destroyed) this.emit('viewRebuilding', { pending: false })
    }
  }

  applyContinuousScroll(mode: ContinuousScroll) {
    this.continuousScroll = mode
    this.emit('readingSettingsChanged')
    if (mode === 'seamless') this.applyReadingMode('scroll')
    const renderer = this.view?.renderer
    if (!renderer) return
    // snap-turn and continuous are mutually exclusive in the paginator
    if (mode === 'snap') {
      renderer.setAttribute('snap-turn', '')
      renderer.removeAttribute('continuous')
      renderer.setAttribute('no-continuous-scroll', '')
    } else if (mode === 'seamless') {
      renderer.removeAttribute('snap-turn')
      renderer.setAttribute('continuous', '')
      renderer.removeAttribute('no-continuous-scroll')
    } else {
      renderer.removeAttribute('snap-turn')
      renderer.removeAttribute('continuous')
      renderer.setAttribute('no-continuous-scroll', '')
    }
  }

  async scrollToPercent(percent: number) {
    // The progress-strip drag is a user jump — record the position being left,
    // confirmed by handleRelocate once the position actually changed
    this.pendingJumpFrom = this.lastCfi ?? ''
    // …and close the reading segment so the seek stretch never joins the union
    this.emit('userJump')
    const clamped = Math.max(0, Math.min(1, percent / 100))
    const boundaries = this.getSectionFractions()
    const index = chapterIndexAtFraction(boundaries, clamped * 100)
    const target = index === null ? undefined : {
      sectionIndex: index,
      fraction: clamped,
      isJump: true,
    }
    const gen = this.beginPendingNavigation(target)
    try {
      await this.view?.goToFraction(clamped)
    } catch (err) {
      console.warn('[FoliateReader] progress seek failed:', err)
    } finally {
      this.navigationPending.end(gen)
      this.emit('navigatePending', { pending: false })
      this.pendingJumpFrom = null
    }
  }

  async scrollByPages(delta: number, distanceOverride?: number, opts?: { internal?: boolean }) {
    if (!opts?.internal) this.emit('userInteraction')
    // In scrolled mode a full-viewport jump drops the half line at the page
    // edge; overlap 8% so the old page's last line reappears on the new one.
    // renderer.size is the paginator's viewport size (height when scrolled).
    const size = this.view?.renderer?.size
    const pageDistance = this.readingMode === 'scroll' && size ? Math.round(size * 0.92) : undefined
    const distance = this.readingMode === 'scroll'
      ? distanceOverride ?? pageDistance
      : undefined
    const steps = Math.abs(delta)
    const renderer = this.view?.renderer
    if (this.readingMode === 'scroll' && !opts?.internal
      && typeof renderer?.scrollByViewport === 'function') {
      for (let i = 0; i < steps; i++)
        await renderer.scrollByViewport(delta > 0 ? 1 : -1, distance)
      return
    }
    for (let i = 0; i < steps; i++) {
      if (delta > 0) await this.view?.next(distance)
      else await this.view?.prev(distance)
    }
  }

  async scrollByPixels(delta: number) {
    const renderer = this.view?.renderer
    if (!renderer || this.readingMode !== 'scroll' || !Number.isFinite(delta) || delta === 0) return false
    if (typeof renderer.scrollByPixels === 'function') {
      const result = await renderer.scrollByPixels(delta)
      return result !== false
    }
    const before = renderer.containerPosition
    renderer.containerPosition = before + scrollForwardSign(renderer.scrollProp) * delta
    const moved = renderer.containerPosition !== before
    if (moved) return true
    if (renderer.hasAttribute('continuous')) {
      // A continuous buffer can be temporarily exhausted while the next
      // section is still inflating. Explicitly advance in that stalled case;
      // otherwise auto-reading reaches a chapter boundary and silently stops.
      if (delta > 0 && !renderer.atEnd) {
        await renderer.next(0)
        return true
      }
      if (delta < 0 && !renderer.atStart) {
        await renderer.prev(0)
        return true
      }
      return false
    }
    if (renderer.hasAttribute('snap-turn')
      && delta > 0 && renderer.start + renderer.size >= renderer.viewSize - 2) {
      await renderer.next(0)
      return true
    } else if (renderer.hasAttribute('snap-turn') && delta < 0 && renderer.start <= 2) {
      await renderer.prev(0)
      return true
    }
    return false
  }

  private getLastSectionIndex(): number {
    const sections = this.book?.sections
    if (!sections || sections.length === 0) return 0
    for (let i = sections.length - 1; i >= 0; i--) {
      if (sections[i]?.linear !== 'no') return i
    }
    return Math.max(0, sections.length - 1)
  }

  isAtEnd(): boolean {
    const renderer = this.view?.renderer
    if (!renderer) return false
    const lastSectionIndex = this.getLastSectionIndex()
    const isLastSection = this.currentSectionIndex >= lastSectionIndex
    if (isLastSection) {
      if (renderer.atBookEnd || renderer.atEnd) return true
      if (this.readingMode === 'page' && renderer.page != null && renderer.pages != null && renderer.page >= renderer.pages - 1) return true
      if (this.readingMode === 'scroll') {
        if (typeof renderer.end === 'number' && typeof renderer.viewSize === 'number' && renderer.viewSize - renderer.end <= 10) {
          return true
        }
      }
    }
    return Boolean(renderer.atBookEnd || renderer.atEnd)
  }

  getEndOfBookMount(): HTMLElement | null {
    return this.endOfBookMountEl
  }

  private clearEndOfBookMount() {
    this.endOfBookResizeObserver?.disconnect()
    this.endOfBookResizeObserver = null
    if (!this.endOfBookMountEl) return
    this.endOfBookMountEl = null
    this.emit('endOfBookMount', null)
  }

  setAutoReadingActive(active: boolean) {
    if (active === this.autoReadingActive) return
    this.autoReadingActive = active
    const renderer = this.view?.renderer
    if (active) {
      if (this.continuousScroll !== 'snap' || this.readingMode !== 'scroll' || !renderer) return
      this.autoReadingSnapTurn = renderer.hasAttribute('snap-turn')
      // Keep snap-turn enabled. Paginator owns the same-direction boundary
      // accumulation for both wheel input and smooth auto-reading frames.
      return
    }
    if (this.autoReadingSnapTurn !== null && renderer) {
      if (this.autoReadingSnapTurn) renderer.setAttribute('snap-turn', '')
      else renderer.removeAttribute('snap-turn')
    }
    this.autoReadingSnapTurn = null
  }

  private async ensureTts(): Promise<any | null> {
    if (!this.view?.renderer?.getContents) return null
    try {
      return await this.view.initTTS(false) ?? this.view.tts ?? null
    } catch {
      return null
    }
  }

  async getMediaOverlayCues(sectionIndex = this.currentSectionIndex): Promise<MediaOverlayCue[]> {
    const section = this.book?.sections?.[sectionIndex]
    const mediaOverlayHref = section?.mediaOverlay?.href
    const loadText = this.book?.loadSectionText ?? this.book?.loadText
    if (!section?.id || typeof mediaOverlayHref !== 'string' || typeof loadText !== 'function') return []
    let adapter = this.mediaOverlaySections.get(sectionIndex)
    if (!adapter) {
      adapter = new MediaOverlaySection({
        sectionIndex,
        sectionHref: section.id,
        mediaOverlayHref,
        loadText: (href) => loadText.call(this.book, href),
      })
      this.mediaOverlaySections.set(sectionIndex, adapter)
    }
    return adapter.load()
  }

  hasMediaOverlay(): boolean {
    return Boolean(this.book?.sections?.some((section: any) => section.mediaOverlay))
  }

  async getMediaOverlayCueRange(sectionIndex: number, cueIndex: number): Promise<Range | null> {
    const cues = await this.getMediaOverlayCues(sectionIndex)
    const cue = cues[cueIndex]
    if (!cue) return null
    const content = this.view?.renderer?.getContents?.().find((item: any) => item.index === sectionIndex)
    if (!content?.doc) return null
    const adapter = this.mediaOverlaySections.get(sectionIndex)
    return adapter?.resolveRange(cue, content.doc) ?? null
  }

  private async mediaOverlaySegmentAt(sectionIndex: number, cueIndex: number): Promise<TtsSegment | null> {
    const cues = await this.getMediaOverlayCues(sectionIndex)
    const cue = cues[cueIndex]
    const adapter = this.mediaOverlaySections.get(sectionIndex)
    if (!cue || !adapter) return null
    let range = await this.getMediaOverlayCueRange(sectionIndex, cueIndex)
    if (!range && this.view?.renderer?.goTo) {
      this.ttsNavigation = true
      try {
        await this.view.renderer.goTo({
          index: sectionIndex,
          anchor: (doc: Document) => adapter.resolveRange(cue, doc),
        })
      } finally {
        this.ttsNavigation = false
      }
      range = await this.getMediaOverlayCueRange(sectionIndex, cueIndex)
    }
    if (!range) return null
    const text = range.toString().replace(/\s+/g, ' ').trim()
    if (!text) return null
    let cfi = ''
    try {
      cfi = this.view?.getCFI?.(sectionIndex, range) ?? ''
    } catch {
      cfi = ''
    }
    if (!cfi) return null
    return {
      id: `${this.bookId}:${sectionIndex}:media-overlay:${cueIndex}:${ttsTextHash(text)}`,
      text,
      cfi,
      chapterIndex: sectionIndex,
      mediaOverlay: { sectionIndex, cueIndex, cue },
    }
  }

  async getMediaOverlaySegment(startCfi?: string): Promise<TtsSegment | null> {
    let startIndex = this.currentSectionIndex
    if (startCfi?.startsWith('epubcfi(')) {
      startIndex = this.view?.resolveCFI?.(startCfi)?.index ?? startIndex
    }
    for (let sectionIndex = Math.max(0, startIndex); sectionIndex < (this.book?.sections?.length ?? 0); sectionIndex++) {
      const cues = await this.getMediaOverlayCues(sectionIndex)
      for (let cueIndex = 0; cueIndex < cues.length; cueIndex++) {
        const segment = await this.mediaOverlaySegmentAt(sectionIndex, cueIndex)
        if (segment) return segment
      }
    }
    return null
  }

  async nextMediaOverlaySegment(segment: TtsSegment): Promise<TtsSegment | null> {
    const metadata = segment.mediaOverlay
    if (!metadata) return this.getMediaOverlaySegment()
    const sectionCount = this.book?.sections?.length ?? 0
    for (let sectionIndex = metadata.sectionIndex; sectionIndex < sectionCount; sectionIndex++) {
      const cues = await this.getMediaOverlayCues(sectionIndex)
      const firstCue = sectionIndex === metadata.sectionIndex ? metadata.cueIndex + 1 : 0
      for (let cueIndex = firstCue; cueIndex < cues.length; cueIndex++) {
        const next = await this.mediaOverlaySegmentAt(sectionIndex, cueIndex)
        if (next) return next
      }
    }
    return null
  }

  async previousMediaOverlaySegment(segment: TtsSegment): Promise<TtsSegment | null> {
    const metadata = segment.mediaOverlay
    if (!metadata) return this.getMediaOverlaySegment()
    for (let sectionIndex = metadata.sectionIndex; sectionIndex >= 0; sectionIndex--) {
      const cues = await this.getMediaOverlayCues(sectionIndex)
      const firstCue = sectionIndex === metadata.sectionIndex ? metadata.cueIndex - 1 : cues.length - 1
      for (let cueIndex = firstCue; cueIndex >= 0; cueIndex--) {
        const previous = await this.mediaOverlaySegmentAt(sectionIndex, cueIndex)
        if (previous) return previous
      }
    }
    return null
  }

  async getMediaOverlayAudio(segment: TtsSegment): Promise<Blob | null> {
    const cue = segment.mediaOverlay?.cue
    return cue ? this.getMediaOverlayAudioByHref(cue.audioHref) : null
  }

  async getMediaOverlayAudioByHref(audioHref: string): Promise<Blob | null> {
    const loadBlob = this.book?.loadBlob
    if (!audioHref || typeof loadBlob !== 'function') return null
    return loadBlob.call(this.book, audioHref)
  }

  getMediaOverlayAudioUrl(audioHref: string): string | null {
    const session = this.book?.contentSession as ReaderContentSession | undefined
    if (!audioHref || !session || this.book?.contentSource !== 'manifest') return null
    return session.mediaUrl(audioHref)
  }

  private ttsDetailToSegment(detail: any): TtsSegment | null {
    const text = typeof detail?.text === 'string' ? detail.text.replace(/\s+/g, ' ').trim() : ''
    const cfi = typeof detail?.cfi === 'string' ? detail.cfi : ''
    if (!text || !cfi) return null
    return {
      id: `${this.bookId}:${this.currentSectionIndex}:${cfi}:${ttsTextHash(text)}`,
      text,
      cfi,
      chapterIndex: this.currentSectionIndex,
    }
  }

  private rangeForTtsCfi(cfi: string): Range | null {
    const resolved = this.book?.resolveCFI?.(cfi)
    if (!resolved?.anchor) return null
    const contents = this.view?.renderer?.getContents?.() ?? []
    const content = contents.find((item: any) => item.index === resolved.index)
    if (!content?.doc) return null
    try {
      return resolved.anchor(content.doc) as Range
    } catch {
      return null
    }
  }

  private rangeViewportRects(doc: Document, range: Range): ViewportRect[] {
    const rects: ViewportRect[] = []
    for (const rect of Array.from(range.getClientRects())) {
      const mapped = this.popupRect(doc, range, rect)
      if (!mapped || mapped.width <= 0 || mapped.height <= 0) continue
      rects.push({
        left: mapped.left,
        top: mapped.top,
        right: mapped.left + mapped.width,
        bottom: mapped.top + mapped.height,
      })
    }
    return rects
  }

  private ttsSegmentViewportRects(segment: TtsSegment): ViewportRect[] {
    const range = this.rangeForTtsCfi(segment.cfi)
    const doc = range?.startContainer.ownerDocument
    if (!range || !doc) return []
    return this.rangeViewportRects(doc, range)
  }

  async getTtsSegment(startCfi?: string): Promise<TtsSegment | null> {
    let tts = await this.ensureTts()
    if (!tts) return null
    let detail: any = null
    if (startCfi?.startsWith('epubcfi(')) {
      const range = this.rangeForTtsCfi(startCfi)
      if (range) {
        tts.from(range, { highlight: false })
        detail = tts.currentDetail?.()
      } else {
        this.ttsNavigation = true
        try { await this.view?.goTo(startCfi) } finally { this.ttsNavigation = false }
        tts = await this.ensureTts()
        detail = tts?.currentDetail?.()
      }
    } else if (this.lastRange) {
      try {
        tts.from(this.lastRange.cloneRange(), { highlight: false })
        const currentDetail = tts.currentDetail?.()
        const viewport = this.container?.getBoundingClientRect()
        const details = tts.collectDetails?.(24, { includeCurrent: true, offset: 1 }) ?? (currentDetail ? [currentDetail] : [])
        if (details.length > 1 && viewport && viewport.width > 0 && viewport.height > 0) {
          const candidateRects = details.map((candidate: any) => {
            const segment = this.ttsDetailToSegment(candidate)
            return segment ? this.ttsSegmentViewportRects(segment) : []
          })
          const chosenIndex = pickVisibleTtsStartIndex(candidateRects, {
            left: viewport.left,
            top: viewport.top,
            right: viewport.right,
            bottom: viewport.bottom,
          })
          for (let step = 0; step < chosenIndex; step++) {
            if (!tts.next?.()) break
          }
          detail = details[chosenIndex] ?? currentDetail
        } else {
          detail = currentDetail
        }
      } catch { /* stale iframe range */ }
    }
    detail ??= tts.currentDetail?.()
    return this.ttsDetailToSegment(detail)
  }

  async getTtsChapterStartSegment(): Promise<TtsSegment | null> {
    const tts = await this.ensureTts()
    if (!tts) return null
    tts.start?.({ highlight: false })
    return this.ttsDetailToSegment(tts.currentDetail?.())
  }

  async peekTtsSegments(count = 4): Promise<TtsSegment[]> {
    const tts = await this.ensureTts()
    if (!tts?.collectDetails) return []
    const details = tts.collectDetails(count, { offset: 1 })
    return details.map((detail: any) => this.ttsDetailToSegment(detail)).filter((segment: TtsSegment | null): segment is TtsSegment => Boolean(segment))
  }

  private async moveTtsChapter(direction: 'next' | 'previous'): Promise<boolean> {
    const renderer = this.view?.renderer
    if (!renderer) return false
    const before = this.currentSectionIndex
    this.clearTtsHighlight()
    this.ttsNavigation = true
    try {
      if (direction === 'next') await renderer.nextSection?.()
      else await renderer.prevSection?.()
    } finally {
      this.ttsNavigation = false
    }
    return this.currentSectionIndex !== before
  }

  async nextTtsSegment(): Promise<TtsSegment | null> {
    const tts = await this.ensureTts()
    if (!tts) return null
    const nextText = tts.next?.()
    let detail = nextText ? tts.currentDetail?.() : null
    if (!nextText && await this.moveTtsChapter('next')) {
      detail = (await this.ensureTts())?.currentDetail?.()
    }
    return this.ttsDetailToSegment(detail)
  }

  async previousTtsSegment(): Promise<TtsSegment | null> {
    const tts = await this.ensureTts()
    if (!tts) return null
    const previousText = tts.prev?.()
    let detail = previousText ? tts.currentDetail?.() : null
    if (!previousText && await this.moveTtsChapter('previous')) {
      const previous = await this.ensureTts()
      previous?.end?.({ highlight: false })
      detail = previous?.currentDetail?.()
    }
    return this.ttsDetailToSegment(detail)
  }

  async revealTtsSegment(segment: TtsSegment): Promise<void> {
    const range = this.rangeForTtsCfi(segment.cfi)
    const viewport = this.container?.getBoundingClientRect()
    const rangeDocument = range?.startContainer.ownerDocument
    const firstLineClientRect = range?.getClientRects?.()[0]
    const segmentRect = range && rangeDocument
      ? this.popupRect(rangeDocument, range)
      : undefined
    const segmentStartRect = range && rangeDocument && firstLineClientRect
      ? this.popupRect(rangeDocument, range, firstLineClientRect)
      : undefined
    if (segmentRect && viewport && viewport.height > 0) {
      const action = ttsViewportAction(
        { top: segmentRect.top, bottom: segmentRect.top + segmentRect.height },
        viewport,
        segmentStartRect
          ? { top: segmentStartRect.top, bottom: segmentStartRect.top + segmentStartRect.height }
          : { top: segmentRect.top, bottom: segmentRect.top + segmentRect.height },
      )
      if (action === 'stay') return
      if (action === 'advance') {
        const topInset = 16
        const safeDistance = segmentStartRect
          ? Math.max(1, Math.round(segmentStartRect.top - viewport.top - topInset))
          : undefined
        const size = this.view?.renderer?.size
        const pageDistance = this.readingMode === 'scroll' && size ? Math.round(size * 0.92) : undefined
        const distance = pageDistance !== undefined && safeDistance !== undefined
          ? Math.min(pageDistance, safeDistance)
          : undefined
        this.ttsNavigation = true
        try { await this.scrollByPages(1, distance, { internal: true }) } finally { this.ttsNavigation = false }
        return
      }
    }
    this.ttsNavigation = true
    try { await this.view?.goTo(segment.cfi) } finally { this.ttsNavigation = false }
  }

  async highlightTtsSegment(segment: TtsSegment): Promise<void> {
    const tts = await this.ensureTts()
    tts?.clearWordHighlight?.()
    tts?.highlightCfi?.(segment.cfi)
  }

  async highlightTtsBoundary(segment: TtsSegment, start: number, length: number, autoNext: boolean): Promise<boolean> {
    const base = this.rangeForTtsCfi(segment.cfi)
    if (!base) return false
    const range = ttsBoundaryRange(base, segment.text, start, length)
    if (!range) return false
    try {
      const tts = await this.ensureTts()
      const doc = range.startContainer.ownerDocument
      if (!doc || tts?.doc !== doc) return false
      const viewport = autoNext && !this.ttsNavigation ? this.container?.getBoundingClientRect() : undefined
      if (viewport && viewport.width > 0 && viewport.height > 0) {
        const wordRects = this.rangeViewportRects(doc, range)
        if (wordRects.length > 0 && shouldRevealTtsSegment(wordRects, {
          left: viewport.left,
          top: viewport.top,
          right: viewport.right,
          bottom: viewport.bottom,
        })) {
          const resolved = this.book?.resolveCFI?.(segment.cfi)
          const sectionIndex = typeof resolved?.index === 'number' ? resolved.index : this.currentSectionIndex
          const wordCfi = this.view?.getCFI?.(sectionIndex, range)
          if (wordCfi) {
            this.ttsNavigation = true
            try { await this.view?.goTo(wordCfi) } finally { this.ttsNavigation = false }
          }
        }
      }
      return Boolean(tts.highlightRange?.(range))
    } catch {
      return false
    }
  }

  clearTtsHighlight() {
    try { this.view?.initTTS?.(true) } catch { /* view may be between reloads */ }
  }

  pauseInlineMedia(): void {
    for (const doc of this.activeDocs) {
      for (const el of doc.querySelectorAll('audio, video')) {
        try {
          const media = el as HTMLMediaElement
          if (!media.paused) media.pause()
        } catch { /* ignore */ }
      }
    }
  }

  setMediaOverlayHighlight(range: Range | null): void {
    if (!range) {
      this.clearMediaOverlayHighlight()
      return
    }
    try {
      const cfi = this.view?.getCFI?.(this.currentSectionIndex, range)
      if (cfi) {
        this.view?.tts?.highlightCfi?.(cfi)
      }
    } catch { /* ignore */ }
  }

  clearMediaOverlayHighlight(): void {
    this.clearTtsHighlight()
  }

  // --- Selection & annotations -------------------------------------------

  private popupRect(doc: Document, range: Range, clientRect?: DOMRect): PopupRect | undefined {
    try {
      const frame = doc.defaultView?.frameElement as HTMLElement | null
      if (!frame) return undefined
      const transform = getComputedStyle(frame).transform
      const matrix = transform?.match(/matrix\((.+)\)/)
      const [sx, , , sy] = matrix?.[1]?.split(/\s*,\s*/)?.map(Number) ?? []
      const scaleX = Number.isFinite(sx) ? sx! : 1
      const scaleY = Number.isFinite(sy) ? sy! : 1
      const frameRect = frame.getBoundingClientRect()
      const rect = clientRect ?? range.getBoundingClientRect()
      if (!rect || (rect.width === 0 && rect.height === 0)) return undefined
      return {
        left: scaleX * rect.left + frameRect.left,
        top: scaleY * rect.top + frameRect.top,
        width: scaleX * rect.width,
        height: scaleY * rect.height,
      }
    } catch {
      return undefined
    }
  }

  private handleSelection(doc: Document, index: number) {
    // The selection is not final yet on the commit event — read it after this tick.
    setTimeout(() => {
      try {
        const sel = doc.defaultView?.getSelection?.()
        const range = sel && !sel.isCollapsed && sel.rangeCount > 0 ? sel.getRangeAt(0) : null
        const text = range?.toString().replace(/\s+/g, ' ').trim() ?? ''
        const rawText = range ? extractAnnotationText(range) : ''
        if (!range || !text) {
          if (this.selectionActive) {
            this.selectionActive = false
            this.activeSelectionRange = null
            this.activeSelectionInfo = null
            this.emit('selected', null)
          }
          return
        }
        const cfiRange = this.view?.getCFI?.(index, range)
        if (!cfiRange) return
        this.selectionActive = true
        const startNode = range.startContainer
        const beforeText = textBeforeSelection(doc, range)
        const paragraphText = textParagraphSelection(range)
        const viewport = this.container?.getBoundingClientRect()
        const geometry = viewport && sel ? getSelectionGeometry(
          doc, range, sel, viewport,
          this.readingMode === 'page' ? this.view?.renderer?.columnCount ?? 1 : 1,
        ) : undefined
        const info: SelectionInfo = {
          cfiRange,
          text: text.slice(0, 500),
          rawText,
          chapterIndex: index,
          ...(beforeText ? { beforeText } : {}),
          ...(paragraphText ? { paragraphText } : {}),
          rect: geometry ? (geometry.backward ? geometry.rects[0] : geometry.rects.at(-1)) : undefined,
          geometry,
          visible: Boolean(geometry),
          pointText: textContentSelection(doc, range),
          // Point-patch anchors (P2): the offset is counted on the rendered
          // document (conversion is length-preserving, so it equals the
          // engine's coordinate system); pointText preserves cross-node text.
          startOffset: startNode.nodeType === Node.TEXT_NODE
            ? textContentOffset(doc, startNode as Text, range.startOffset) ?? undefined
            : undefined,
          sectionHref: this.book?.sections?.[index]?.id as string | undefined,
          singleTextNode: startNode === range.endContainer && startNode.nodeType === Node.TEXT_NODE,
        }
        this.activeSelectionRange = range
        this.activeSelectionInfo = info
        if (autoMarkSelectionMode) {
          // 选中即划: create immediately but keep the toolbar open (restyle)
          this.emit('instantAnnotation', { ...info, keepSelection: true })
        }
        this.emit('selected', info)
      } catch {
        // ignore selection errors
      }
    }, 0)
  }

  private handleSelectionChange(doc: Document) {
    const sel = doc.defaultView?.getSelection?.()
    if (sel && !sel.isCollapsed && sel.rangeCount > 0 && !this.selectionActive) {
      this.selectionDismissPending = false
      this.emit('textSelectionStart')
    }
    if ((!sel || sel.isCollapsed || sel.rangeCount === 0) && this.selectionActive) {
      this.selectionActive = false
      this.activeSelectionRange = null
      this.activeSelectionInfo = null
      this.emit('selected', null)
    }
  }

  deselect() {
    // Silent on purpose: without clearing the flag first the doc's
    // selectionchange listener emits ('selected', null) and unmounts the
    // toolbar before it can show the fresh highlight's restyle state.
    // Callers that DO want the bubble gone emit the event themselves.
    this.selectionActive = false
    this.activeSelectionRange = null
    this.activeSelectionInfo = null
    if (this.selectionPositionFrame) cancelAnimationFrame(this.selectionPositionFrame)
    this.selectionPositionFrame = 0
    try { this.view?.deselect?.() } catch { /* view may be gone */ }
  }

  clearSelection() {
    const wasActive = this.selectionActive || Boolean(this.lastClickedAnnotation)
    this.lastClickedAnnotation = null
    this.selectionScrollRange = null
    this.deselect()
    if (wasActive) this.emit('selected', null)
  }

  refreshSelectionPositionNow() {
    this.refreshSelectionPosition()
  }

  followSelectionScroll(callback: (deltaY: number, visible: boolean) => void, cfiRange?: string) {
    const range =
      (this.selectionActive ? this.activeSelectionRange : this.lastClickedAnnotation?.range)
      ?? this.selectionScrollRange
      ?? (cfiRange ? this.rangeForTtsCfi(cfiRange) : null)
    const doc = range?.startContainer.ownerDocument
    const initial = range && doc ? this.popupRect(doc, range) : undefined
    if (!range || !doc || !initial) return () => {}
    this.selectionScrollRange = range
    const update = () => {
      const rect = this.popupRect(doc, range)
      const viewport = this.container?.getBoundingClientRect()
      const visible = Boolean(range.startContainer.isConnected && rect && viewport
        && rect.left + rect.width > viewport.left && rect.left < viewport.right
        && rect.top + rect.height > viewport.top && rect.top < viewport.bottom)
      callback(rect ? rect.top - initial.top : 0, visible)
    }
    this.selectionScrollFollower = update
    update()
    return () => {
      if (this.selectionScrollFollower === update) this.selectionScrollFollower = null
    }
  }

  setAnnotations(annotations: ReaderAnnotation[]) {
    performance.mark('bd:ann:set')
    this.annotationMap = new Map(annotations.map((a) => [`${a.cfiRange}|${a.type}`, a]))
    const { buckets, uncategorized } = buildAnnotationBuckets(annotations)
    this.annotationBuckets = buckets
    this.uncategorizedAnnotations = uncategorized
    this.syncAnnotations()
    const signature = Array.from(this.annotationMap.values(), (a) => `${a.cfiRange}|${a.type}|${a.style ?? ''}`).join('\n')
    if (signature === this.manualOverlapSignature) return
    this.manualOverlapSignature = signature
    // Creating, editing, or deleting a manual annotation changes which
    // automatic effects must yield; the cached match result repaints as is.
    for (const doc of this.docHighlightResults.keys()) this.paintDocHighlights(doc)
  }

  private syncAnnotations() {
    if (!this.view) return
    const next = new Map<string, string>(
      Array.from(this.annotationMap.values(), (a) => [`${a.cfiRange}|${a.type}`, `${a.type}|${a.color}|${a.style ?? ''}`] as const),
    )
    for (const value of Array.from(this.renderedAnnotations.keys())) {
      if (!next.has(value)) {
        this.renderedAnnotations.delete(value)
        Promise.resolve(this.view.deleteAnnotation({ value })).catch(() => {})
      }
    }
    for (const [value, key] of next) {
      if (this.renderedAnnotations.get(value) === key) continue
      if (this.renderedAnnotations.has(value)) {
        Promise.resolve(this.view.deleteAnnotation({ value })).catch(() => {})
      }
      this.renderedAnnotations.set(value, key)
      this.addAnnotationValue(value)
    }
  }

  // addAnnotation with orphan detection (P2): the promise resolves with
  // `{ index: -1 }` when the CFI's spine part cannot be resolved, and rejects
  // when the text offset overflows the section (CFI.toRange throws) — both
  // mean the annotation can never be drawn again. Deletion and search
  // highlights keep the fire-and-forget path: a delete of an unresolvable
  // annotation would otherwise report a false orphan.
  private addAnnotationValue(value: string, detectOrphan = true) {
    const promise = Promise.resolve(this.view?.addAnnotation({ value }))
    if (!detectOrphan) {
      promise.catch(() => {})
      return
    }
    promise
      .then((res: unknown) => {
        const r = res as { index?: number } | null
        if (r && typeof r.index === 'number' && r.index < 0) this.reportOrphan(value)
      })
      .catch(() => this.reportOrphan(value))
  }

  private reportOrphan(value: string) {
    const ann = this.annotationMap.get(value)
    if (!ann) return
    this.emit('annotationOrphaned', { cfiRange: ann.cfiRange, type: ann.type })
  }

  private noteInkOpacity(): number {
    return isLightCssColor(this.theme.bg) ? 0.68 : 0.85
  }

  private handleDrawAnnotation(detail: any) {
    const { draw, annotation, doc, range } = detail ?? {}
    if (!draw || !annotation?.value || !this.foliateOverlayer) return
    const ann = this.annotationMap.get(annotation.value)
    if (!ann) return // skip if annotation data isn't in map yet — syncAnnotations will re-trigger
    const color = ANNOTATION_COLORS[ann.color ?? ''] ?? DEFAULT_ANNOTATION_COLOR
    const element = range?.startContainer?.nodeType === 1 ? range.startContainer : range?.startContainer?.parentElement
    const writingMode = element && doc?.defaultView?.getComputedStyle(element).writingMode
    if (ann.type === 'note') {
      draw(this.foliateOverlayer.ink, {
        color, style: 'dashed', writingMode,
        opacity: this.noteInkOpacity(),
      })
    } else if (ann.style === 'highlight') {
      draw(this.foliateOverlayer.highlight, manualHighlightOptions(color, !isLightCssColor(this.theme.bg), writingMode))
    } else {
      draw(this.foliateOverlayer.ink, { color, style: ann.style, writingMode })
    }
    performance.mark('bd:ann:draw')
    this.reportHighlightTiming()
  }

  // Segment timing for highlight creation: click → POST done → cache pushed
  // into the renderer → drawn. Reports once per highlight click, then clears.
  private reportHighlightTiming() {
    if (!performance.getEntriesByName('bd:hl:click').length) return
    const segments: string[] = []
    const measure = (name: string, from: string, to: string) => {
      try {
        const m = performance.measure(name, from, to)
        if (m.duration >= 0) segments.push(`${name}=${m.duration.toFixed(1)}ms`)
      } catch { /* one of the marks is missing */ }
    }
    measure('bd:click→post', 'bd:hl:click', 'bd:hl:post-done')
    measure('bd:click→set', 'bd:hl:click', 'bd:ann:set')
    measure('bd:click→draw', 'bd:hl:click', 'bd:ann:draw')
    if (segments.length) console.debug(`[bd] highlight ${segments.join(' ')}`)
    for (const name of ['bd:hl:click', 'bd:hl:post-done', 'bd:ann:set', 'bd:ann:draw']) performance.clearMarks(name)
    for (const name of ['bd:click→post', 'bd:click→set', 'bd:click→draw']) performance.clearMeasures(name)
  }

  private lastClickedAnnotation: { cfiRange: string; doc: Document; range: Range } | null = null

  private handleShowAnnotation(detail: any) {
    const { value, range } = detail ?? {}
    if (!value) return
    // values are `${cfiRange}|${type}`; strip the type suffix before emitting
    const cfiRange = typeof value === 'string' && value.includes('|')
      ? value.slice(0, value.lastIndexOf('|'))
      : value
    try {
      const doc = range && (range as Range).startContainer?.ownerDocument as Document | undefined
      const rect = doc && range ? this.popupRect(doc, range as Range) : undefined
      this.lastClickedAnnotation = doc && range ? { cfiRange, doc, range: range as Range } : null
      this.emit('annotationClicked', { cfiRange, rect })
    } catch {
      this.lastClickedAnnotation = null
      this.emit('annotationClicked', { cfiRange })
    }
  }

  getActiveAnnotationRect(cfiRange?: string): PopupRect | undefined {
    if (!this.lastClickedAnnotation) return undefined
    if (cfiRange && this.lastClickedAnnotation.cfiRange !== cfiRange) return undefined
    const { doc, range } = this.lastClickedAnnotation
    return this.popupRect(doc, range)
  }

  async search(
    query: string,
    opts?: SearchOptions,
    onProgress?: (results: SearchResult[], progress: number | null, status?: SearchStatus) => void,
  ): Promise<SearchResult[]> {
    const q = opts?.mode === 'regex' ? query.trim() : query.replace(/\s+/g, ' ').trim()
    if (!q || !this.view || !this.book) return []
    // New search supersedes any in-flight one: the old loop observes the
    // generation bump and stops consuming chapters at the next boundary
    const gen = ++this.searchGen
    this.searchAbort?.abort()
    const controller = new AbortController()
    this.searchAbort = controller
    this.clearSearchHighlights()
    const book = this.book
    const conversion = this.conversion
    const replacements = [...this.replacements]
    const serverRevisionId = this.serverRevisionId()
    if (opts?.scope !== 'chapter' && serverRevisionId && typeof navigator !== 'undefined' && navigator.onLine) {
      const results = await this.searchOnline(q, opts, onProgress, controller, serverRevisionId)
      if (this.searchAbort === controller) this.searchAbort = null
      return results
    }
    const started = performance.now()
    const timings = { load: 0, parse: 0, replacements: 0, conversion: 0, extract: 0, chapterCacheHits: 0 }
    let matchingMs = 0
    let excerptMs = 0
    let highlightMs = 0
    let firstResultMs: number | null = null
    let longestBatchMs = 0

    // Session cache hit: replay the results and restore highlight state for
    // the currently rendered sections (chapter-scoped searches are instant and
    // their key would need the section index, so they're never cached)
    const cacheable = opts?.scope !== 'chapter'
    const replacementKey = JSON.stringify(replacements)
    const cacheKey = cacheable
      ? `${this.url}|${opts?.scope ?? 'book'}|${opts?.mode ?? 'contains'}|${opts?.matchCase ?? false}|${conversion}|${replacementKey}|${q}`
      : ''
    const cached = cacheable ? searchCache.get(cacheKey) : undefined
    if (cached) {
      // refresh recency
      searchCache.delete(cacheKey)
      searchCache.set(cacheKey, cached)
      const highlightStarted = performance.now()
      for (const [index, matches] of cached.matches) {
        this.searchMatchOffsets.set(index, matches)
        this.searchMatchTexts.set(index, cached.matchTexts.get(index) ?? [])
        this.drawSearchHighlights(index, matches)
      }
      highlightMs = performance.now() - highlightStarted
      if (onProgress) onProgress(cached.results, 1, { ...cached.status })
      if (import.meta.env.DEV) console.debug('[bd] reader search', {
        resultCacheHit: true, totalMs: performance.now() - started,
        highlightSubmissionMs: highlightMs, results: cached.results.length,
      })
      if (this.searchAbort === controller) this.searchAbort = null
      return cached.results
    }

    const sections: any[] = book.sections ?? []
    const indices: number[] = []
    if (opts?.scope === 'chapter') {
      if (sections[this.currentSectionIndex]?.id) indices.push(this.currentSectionIndex)
    } else {
      for (let i = 0; i < sections.length; i++) {
        // sections[i].id is the manifest href — the loadSectionText key;
        // non-linear sections (cover pages etc.) are skipped
        if (sections[i]?.id && sections[i].linear !== 'no') indices.push(i)
      }
    }

    const results: SearchResult[] = []
    let scannedChapters = 0
    const status: SearchStatus = { truncated: false, incomplete: false, offline: opts?.scope !== 'chapter' }
    let progress: number | null = null
    let lastEmit = 0
    // Throttle partial-result emits: hundreds of matches arrive in quick bursts
    const emit = (force = false) => {
      if (!onProgress) return
      const now = Date.now()
      if (!force && now - lastEmit < 80) return
      lastEmit = now
      if (results.length && firstResultMs === null) firstResultMs = performance.now() - started
      onProgress([...results], progress, { ...status })
    }
    const stale = () => gen !== this.searchGen || this.destroyed || controller.signal.aborted
      || book !== this.book || conversion !== this.conversion || replacementKey !== this.replacementsJson
    let batchStarted = performance.now()
    const pendingChapters = new Map<number, ReturnType<typeof getChapterText>>()
    const chapterControllers = new Map<number, AbortController>()
    let nextChapter = 0
    const searchSession = this.contentSession
    searchSession?.beginSearch()

    try {
    for (let done = 0; done < indices.length; done++) {
      if (stale()) break
      // Bound both active loads and completed chapters waiting behind a slow one.
      while (nextChapter < indices.length && pendingChapters.size < SEARCH_CHAPTER_CONCURRENCY) {
        const chapterController = new AbortController()
        const abortChapter = () => chapterController.abort(controller.signal.reason)
        controller.signal.addEventListener('abort', abortChapter, { once: true })
        if (controller.signal.aborted) abortChapter()
        chapterControllers.set(nextChapter, chapterController)
        pendingChapters.set(nextChapter, getChapterText(book, indices[nextChapter]!, {
          chineseConversion: conversion,
          replacements,
        }, timings, chapterController.signal).finally(() => controller.signal.removeEventListener('abort', abortChapter)))
        nextChapter++
      }
      const index = indices[done]!
      let chapterText
      try {
        chapterText = await pendingChapters.get(done)!
      } catch (error) {
        if (controller.signal.aborted) break
        throw error
      }
      pendingChapters.delete(done)
      chapterControllers.delete(done)
      if (stale()) break
      if (!chapterText) status.incomplete = true
      scannedChapters++
      if (chapterText?.text) {
        const matchingStarted = performance.now()
        const found = await findMatchesSafely(chapterText.text, q, {
          mode: opts?.mode, matchCase: opts?.matchCase, limit: READER_SEARCH_RESULT_LIMIT - results.length + 1,
        }, controller.signal)
        matchingMs += performance.now() - matchingStarted
        if (stale()) break
        if (found.error) {
          status.incomplete = true
          status.error = found.error
          break
        }
        const remaining = READER_SEARCH_RESULT_LIMIT - results.length
        status.truncated = found.matches.length > remaining
        const matches = found.matches.slice(0, remaining)
        if (matches.length) {
          const chapter = this.chapterLabel(index)
          const excerptStarted = performance.now()
          const excerptFor = createExcerptBuilder(chapterText.text)
          for (const m of matches) {
            const excerpt = excerptFor(m.start, m.end)
            results.push({
              // not a CFI — a lazy jump target resolved by display()
              cfi: `search-hit:${index}:${m.start}:${m.end}`,
              text: `${excerpt.pre}${excerpt.match}${excerpt.post}`,
              index: results.length,
              chapter,
              excerpt,
            })
          }
          excerptMs += performance.now() - excerptStarted
          this.searchMatchTexts.set(
            index,
            matches.map((match) => chapterText.text.slice(match.start, match.end)),
          )
          this.searchMatchOffsets.set(index, matches)
          const highlightStarted = performance.now()
          this.drawSearchHighlights(index, matches)
          highlightMs += performance.now() - highlightStarted
        }
      }
      progress = (done + 1) / indices.length
      emit()
      const batchMs = performance.now() - batchStarted
      longestBatchMs = Math.max(longestBatchMs, batchMs)
      if (status.truncated) break
      if (batchMs >= 12) {
        await new Promise<void>((resolve) => setTimeout(resolve, 0))
        batchStarted = performance.now()
      }
    }
    } finally {
      for (const chapterController of chapterControllers.values()) {
        chapterController.abort(new DOMException('Reader search no longer needs pending chapters', 'AbortError'))
      }
      await Promise.allSettled(pendingChapters.values())
      searchSession?.endSearch()
    }
    if (!stale()) {
      if (cacheable && !status.incomplete) {
        const entry: SearchCacheEntry = {
          results: results.slice(),
          matches: new Map(this.searchMatchOffsets),
          matchTexts: new Map(
            [...this.searchMatchTexts].map(([index, matchTexts]) => [index, [...matchTexts]]),
          ),
          status: { ...status },
        }
        searchCache.set(cacheKey, entry)
        while (searchCache.size > SEARCH_CACHE_MAX) {
          const oldest = searchCache.keys().next().value
          if (oldest === undefined) break
          searchCache.delete(oldest)
        }
      }
      if (!status.truncated && !status.incomplete) progress = 1
      emit(true)
    }
    if (import.meta.env.DEV) console.debug('[bd] reader search', {
      ...timings, matchingMs, excerptMs, highlightSubmissionMs: highlightMs,
      firstResultEmissionMs: firstResultMs, totalMs: performance.now() - started,
      resultCacheHit: false, longestBatchWallMs: longestBatchMs, results: results.length, scannedChapters,
      canceled: stale(), ...status,
    })
    if (this.searchAbort === controller) this.searchAbort = null
    return results
  }

  private async searchOnline(
    query: string,
    opts: SearchOptions | undefined,
    onProgress: ((results: SearchResult[], progress: number | null, status?: SearchStatus) => void) | undefined,
    controller: AbortController,
    revisionId: string,
  ): Promise<SearchResult[]> {
    const session = this.contentSession
    const results: SearchResult[] = []
    const bySection = new Map<number, SearchMatch[]>()
    const textsBySection = new Map<number, string[]>()
    let progress: number | null = 0
    let status: SearchStatus = { truncated: false, incomplete: false }
    let terminal = false
    try {
      const request: Omit<ReaderSearchRequest, 'revisionId'> = {
        query,
        mode: opts?.mode ?? 'contains',
        matchCase: opts?.matchCase ?? false,
        chineseConversion: this.conversion,
        replacements: this.replacements,
      }
      const response = await (session
        ? session.search(request, controller.signal)
        : fetchReaderSearch(this.url, revisionId, request, controller.signal))
      if (!response.ok || !response.body) throw new Error(`Reader search failed (${response.status})`)
      const reader = response.body.getReader()
      const decoder = new TextDecoder()
      let pending = ''
      while (!controller.signal.aborted) {
        const { value, done } = await reader.read()
        pending += decoder.decode(value, { stream: !done })
        const lines = pending.split('\n')
        pending = lines.pop() ?? ''
        for (const line of lines) {
          if (!line) continue
          const parsed = readerSearchEventSchema.safeParse(JSON.parse(line))
          if (!parsed.success || parsed.data.revisionId !== revisionId) throw new Error('Invalid reader search response')
          const event = parsed.data
          progress = event.total ? event.scanned / event.total : 1
          if (event.type === 'batch') {
            for (const hit of event.hits) {
              const sectionMatches = bySection.get(hit.sectionIndex) ?? []
              const match = { start: hit.start, end: hit.end }
              sectionMatches.push(match)
              bySection.set(hit.sectionIndex, sectionMatches)
              const sectionTexts = textsBySection.get(hit.sectionIndex) ?? []
              sectionTexts.push(hit.end - hit.start > hit.excerpt.match.length
                ? hit.excerpt.match.slice(0, -1)
                : hit.excerpt.match)
              textsBySection.set(hit.sectionIndex, sectionTexts)
              results.push({
                cfi: `search-hit:${hit.sectionIndex}:${hit.start}:${hit.end}`,
                text: `${hit.excerpt.pre}${hit.excerpt.match}${hit.excerpt.post}`,
                excerpt: hit.excerpt,
                index: results.length,
                chapter: this.chapterLabel(hit.sectionIndex),
              })
            }
            for (const [index, matches] of bySection) {
              this.searchMatchOffsets.set(index, matches)
              this.searchMatchTexts.set(index, textsBySection.get(index) ?? [])
              this.drawSearchHighlights(index, matches)
            }
            onProgress?.([...results], progress, { ...status })
          } else {
            terminal = true
            status = {
              truncated: event.status === 'truncated',
              incomplete: event.status === 'partial',
              partial: event.status === 'partial',
              canceled: event.status === 'canceled',
              error: event.error,
            }
            progress = event.status === 'complete' ? 1 : progress
            onProgress?.([...results], progress, { ...status })
          }
        }
        if (done) break
      }
      if (controller.signal.aborted) status = { ...status, canceled: true }
      if (pending.trim()) throw new Error('Incomplete reader search response')
      if (!terminal && !controller.signal.aborted) {
        status = { ...status, incomplete: true, partial: true }
        onProgress?.([...results], progress, { ...status })
      }
    } catch (error) {
      if (controller.signal.aborted) status = { ...status, canceled: true }
      else status = { ...status, incomplete: true, partial: true }
      onProgress?.([...results], progress, { ...status })
      if (!controller.signal.aborted && import.meta.env.DEV) console.warn('[bd] reader search stream failed', error)
    }
    return results
  }

  // Search highlights are drawn only for currently rendered sections:
  // computing a CFI needs a live Range, and the paginator drops sections it
  // isn't showing. Best-effort while an unloaded section is waiting to render.
  private drawSearchHighlights(index: number, matches: SearchMatch[]) {
    try {
      const contents = (this.view?.renderer?.getContents?.() ?? []) as Array<{ index: number; doc?: Document }>
      const content = contents.find((c) => c.index === index && c.doc)
      if (!content?.doc) return
      const values: string[] = []
      const prepared = prepareSearchDocument(content.doc)
      const liveRanges = mapMatchTextsToOffsets(prepared.text, this.searchMatchTexts.get(index) ?? [])
      let activeRange: Range | null = null
      for (const [matchIndex, m] of matches.entries()) {
        const liveMatch = liveRanges[matchIndex]
        const range = liveMatch
          ? prepared.toRange(liveMatch.start, liveMatch.end)
          : prepared.toRange(m.start, m.end)
        if (!range) continue
        const cfi = this.view.getCFI(index, range)
        if (cfi) values.push(`${SEARCH_ANNOTATION_PREFIX}${cfi}`)
        if (
          this.activeSearchTarget &&
          this.activeSearchTarget.index === index &&
          this.activeSearchTarget.start === m.start &&
          this.activeSearchTarget.end === m.end
        ) {
          activeRange = range
        }
      }
      for (const value of values) {
        Promise.resolve(this.view?.addAnnotation({ value })).catch(() => {})
      }
      this.drawnSearchValues.set(index, values)
      if (activeRange) {
        this.setActiveSearchRange(index, activeRange)
      }
    } catch {
      // highlight drawing is best-effort
    }
  }

  private setActiveSearchRange(index: number, range: Range) {
    try {
      if (this.activeSearchValue) {
        Promise.resolve(this.view?.deleteAnnotation?.({ value: this.activeSearchValue })).catch(() => {})
        this.activeSearchValue = null
      }
      const cfi = this.view.getCFI(index, range)
      if (cfi) {
        const activeValue = `${SEARCH_ACTIVE_ANNOTATION_PREFIX}${cfi}`
        this.activeSearchValue = activeValue
        Promise.resolve(this.view?.addAnnotation({ value: activeValue })).catch(() => {})
      }
    } catch {
      // highlight drawing is best-effort
    }
  }

  private scheduleActiveSearchHighlightClear(delayMs: number) {
    if (this.activeSearchClearTimer) clearTimeout(this.activeSearchClearTimer)
    this.activeSearchClearTimer = setTimeout(() => {
      this.activeSearchClearTimer = null
      this.clearActiveSearchHighlight()
    }, delayMs)
  }

  clearActiveSearchHighlight() {
    if (this.activeSearchClearTimer) {
      clearTimeout(this.activeSearchClearTimer)
      this.activeSearchClearTimer = null
    }
    if (this.activeSearchValue) {
      Promise.resolve(this.view?.deleteAnnotation?.({ value: this.activeSearchValue })).catch(() => {})
      this.activeSearchValue = null
    }
  }

  // Remove drawn highlight annotations (including the active one) but keep the
  // cached matches so the highlights can be restored on `setSearchHighlightsVisible(true)`
  private hideSearchHighlights() {
    this.clearActiveSearchHighlight()
    for (const values of this.drawnSearchValues.values()) {
      for (const value of values) {
        Promise.resolve(this.view?.deleteAnnotation?.({ value })).catch(() => {})
      }
    }
    this.drawnSearchValues.clear()
  }

  private clearSearchHighlights() {
    this.hideSearchHighlights()
    this.activeSearchTarget = null
    this.searchMatchOffsets.clear()
    this.searchMatchTexts.clear()
  }

  setSearchHighlightsVisible(visible: boolean) {
    if (visible === this.searchHighlightsVisible) return
    this.searchHighlightsVisible = visible
    if (!visible) {
      this.hideSearchHighlights()
      return
    }
    try {
      const contents = (this.view?.renderer?.getContents?.() ?? []) as Array<{ index: number }>
      for (const content of contents) {
        const matches = this.searchMatchOffsets.get(content.index)
        if (matches?.length) this.drawSearchHighlights(content.index, matches)
      }
    } catch {
      // highlight drawing is best-effort
    }
  }

  clearSearch() {
    // bump the generation so an in-flight search loop stops feeding results
    this.searchGen++
    this.searchAbort?.abort()
    this.searchAbort = null
    this.searchHighlightsVisible = true
    this.clearSearchHighlights()
    try { this.view?.clearSearch?.() } catch { /* view may be partially initialized */ }
  }

  /** Best-effort chapter label for a section index: TOC item label */
  private chapterLabel(index: number): string | undefined {
    try {
      return this.view?.getProgressOf?.(index)?.tocItem?.label ?? undefined
    } catch {
      return undefined
    }
  }

  /** The server content revision this renderer reads, mirroring the search
   * gate: the reader session's manifest revision, else the /file URL query
   * (Range fallback path has no session). Null for device-local books. */
  serverRevisionId(): string | null {
    const [contentPath, contentQuery = ''] = this.url.split('?', 2)
    return this.contentSession?.manifest.revisionId
      ?? (/^\/api\/v1\/books\/[^/]+\/file$/.test(contentPath) ? new URLSearchParams(contentQuery).get('revisionId') : null)
  }

  // Match counts per pattern rule across the whole book ("N 处" badges in the
  // reader's per-book dialog). Server-backed books stream counts from the
  // replacement-count endpoint so the dialog never pulls the whole book over
  // the network; device-local books walk their own markup locally. Counts run
  // against original text (pre-replacements), one parse per chapter, so the
  // caller shows it async and caches by rule signature.
  async countReplacementMatches(rules: ReplacementCountInputRule[], signal?: AbortSignal): Promise<ReaderReplacementCountResult> {
    const book = this.book
    if (!book) return { counts: {}, status: 'complete', revisionId: null }
    const patternRules = rules.filter((r) => r.matchType === 'pattern' && r.pattern && r.id)
    if (!patternRules.length) return { counts: {}, status: 'complete', revisionId: this.serverRevisionId() }
    const serverRevisionId = this.serverRevisionId()
    if (serverRevisionId && typeof navigator !== 'undefined' && navigator.onLine) {
      try {
        return await this.countReplacementMatchesOnline(patternRules, serverRevisionId, signal)
      } catch (error) {
        // Only a missing endpoint (older server) falls back to the client-side
        // walk; busy, permission, revision-conflict and stream failures end
        // this count instead of pulling the whole book over the network.
        if (error instanceof ReplacementCountRouteMissingError) return this.countReplacementMatchesLocally(patternRules, serverRevisionId, signal)
        throw error
      }
    }
    return this.countReplacementMatchesLocally(patternRules, serverRevisionId, signal)
  }

  private async countReplacementMatchesOnline(
    patternRules: ReplacementCountInputRule[],
    revisionId: string,
    signal?: AbortSignal,
  ): Promise<ReaderReplacementCountResult> {
    const request = {
      rules: patternRules.map((rule) => ({
        id: rule.id,
        pattern: rule.pattern ?? '',
        isRegex: rule.isRegex,
        applyTo: rule.applyTo ?? 'content',
      })),
    }
    const effectiveSignal = signal ?? new AbortController().signal
    const session = this.contentSession
    const epoch = getSessionEpoch()
    const response = await (session
      ? session.countReplacements(request, effectiveSignal)
      : fetchReaderReplacementCounts(this.url, revisionId, request, effectiveSignal))
    effectiveSignal.throwIfAborted()
    if (!response.ok) {
      if (await isRouteMissingResponse(response)) throw new ReplacementCountRouteMissingError()
      throw new Error(`Reader replacement count failed (${response.status})`)
    }
    if (!response.body) throw new Error('Reader replacement count response has no body')
    const reader = response.body.getReader()
    const decoder = new TextDecoder()
    let pending = ''
    let result: ReaderReplacementCountResult | undefined
    try {
      while (!effectiveSignal.aborted) {
        const { value, done } = await reader.read()
        effectiveSignal.throwIfAborted()
        session?.assertReadable()
        if (this.destroyed || epoch !== getSessionEpoch() || this.serverRevisionId() !== revisionId) {
          throw new DOMException('Reader replacement count is no longer current', 'AbortError')
        }
        pending += decoder.decode(value, { stream: !done })
        const lines = pending.split('\n')
        pending = lines.pop() ?? ''
        for (const line of lines) {
          if (!line) continue
          const parsed = readerReplacementCountEventSchema.safeParse(JSON.parse(line))
          if (result || !parsed.success || parsed.data.revisionId !== revisionId) throw new Error('Invalid reader replacement count response')
          const event = parsed.data
          if (event.type === 'progress') continue
          if (event.status === 'canceled') throw new DOMException('Reader replacement count was canceled', 'AbortError')
          result = { counts: event.status === 'complete' ? event.counts : {}, status: event.status, revisionId }
        }
        if (done) break
      }
      effectiveSignal.throwIfAborted()
      if (pending.trim()) throw new Error('Incomplete reader replacement count response')
      if (!result) throw new Error('Reader replacement count stream ended without a terminal event')
      return result
    } finally {
      void reader.cancel().catch(() => {})
      reader.releaseLock()
    }
  }

  // Device-local books (and the legacy fallback for servers without the count
  // endpoint): read the raw section markup through the same memoized loader
  // the render pipeline uses, so counting never re-applies the rules.
  private async countReplacementMatchesLocally(patternRules: ReplacementCountInputRule[], revisionId: string | null, signal?: AbortSignal): Promise<ReaderReplacementCountResult> {
    const book = this.book
    if (!book) return { counts: {}, status: 'partial', revisionId }
    const counts = Object.fromEntries(patternRules.map((r) => [r.id, 0]))
    const indices: number[] = []
    for (let i = 0; i < (book.sections ?? []).length; i++) {
      const section = book.sections[i]
      if (section?.id && section.linear !== 'no') indices.push(i)
    }
    let incomplete = false
    for (const index of indices) {
      if (this.destroyed || signal?.aborted) return { counts: {}, status: 'partial', revisionId }
      let markup: unknown
      try {
        markup = await book.loadSectionText?.(book.sections[index].id, signal)
      } catch {
        incomplete = true
        continue
      }
      if (typeof markup !== 'string') {
        incomplete = true
        continue
      }
      const per = countPatternMatches(markup, patternRules, 'application/xhtml+xml')
      for (const [id, n] of Object.entries(per)) counts[id] = (counts[id] ?? 0) + n
    }
    if (incomplete || this.destroyed || signal?.aborted) return { counts: {}, status: 'partial', revisionId }
    return { counts, status: 'complete', revisionId }
  }

  private aiCorpusSectionIndices(): number[] {
    const sections: any[] = this.book?.sections ?? []
    const sectionByHref = new Map<string, number>()
    for (let index = 0; index < sections.length; index++) {
      const href = sections[index]?.id
      if (typeof href !== 'string' || !href) continue
      const normalized = normalizeBookHref(href)
      if (!sectionByHref.has(normalized)) sectionByHref.set(normalized, index)
    }

    const indices: number[] = []
    let tocHrefCount = 0
    const visit = (items: any[]) => {
      for (const item of items) {
        if (typeof item?.href === 'string' && item.href) {
          tocHrefCount++
          const index = sectionByHref.get(normalizeBookHref(item.href))
          if (index !== undefined) indices.push(index)
        }
        if (Array.isArray(item?.subitems)) visit(item.subitems)
      }
    }
    if (Array.isArray(this.book?.toc)) visit(this.book.toc)
    if (tocHrefCount > 0 && indices.length === tocHrefCount) return indices

    return sections.flatMap((section, index) => section?.id ? [index] : [])
  }

  getAiCorpusVersion(): string {
    return readerTextVersion(this.conversion, this.replacements, this.contentSession?.manifest.revisionId ?? this.url)
  }

  async getAiChapterText(chapterIndex: number, signal?: AbortSignal): Promise<string> {
    const book = this.book
    if (!book) throw new Error('Reader is not ready')
    const sectionIndex = this.aiCorpusSectionIndices()[chapterIndex]
    if (sectionIndex === undefined) throw new Error('Reader chapter is not available')
    if (signal?.aborted || this.destroyed) throw new DOMException('The reader chapter request was aborted', 'AbortError')
    const chapterText = await getChapterText(book, sectionIndex, {
      chineseConversion: this.conversion,
      replacements: this.replacements,
    }, undefined, signal)
    if (signal?.aborted || this.destroyed) throw new DOMException('The reader chapter request was aborted', 'AbortError')
    if (!chapterText) throw new Error('Reader chapter content is not available')
    return chapterText.text
  }

  getSnippet(cfi: string, maxLength = BOOKMARK_CONTEXT_MAX_LENGTH): string {
    try {
      // chapter:{index}:{fraction} — scrolled-mode positions without a content CFI
      if (cfi.startsWith('chapter:')) {
        return this.lastRange ? this.snippetFromRange(this.lastRange, maxLength) : ''
      }
      const resolved = this.book?.resolveCFI?.(cfi)
      if (!resolved) return ''
      const contents = this.view?.renderer?.getContents?.() ?? []
      // the bookmark is always created on a currently rendered section
      const match = contents.find((c: any) => c.index === resolved.index)
      if (!match?.doc) return ''
      const range = resolved.anchor(match.doc)
      // the range comes from the iframe's realm, so instanceof checks fail;
      // duck-type it instead
      if (!range?.startContainer || typeof range.toString !== 'function') return ''
      return this.snippetFromRange(range, maxLength)
    } catch {
      return ''
    }
  }

  getCurrentParagraphText(maxLength = 8_000): string {
    return this.lastRange ? textParagraphSelection(this.lastRange, maxLength) : ''
  }

  // Context surrounds the content anchor and remains independent of its title.
  private snippetFromRange(range: Range, maxLength: number): string {
    return bookmarkContext(range, maxLength)
  }

  private buildTocIndex() {
    this.tocHrefToIndex.clear()
    const visit = (items: any[], baseIndex: number) => {
      for (let i = 0; i < items.length; i++) {
        const item = items[i]
        if (item.href) this.tocHrefToIndex.set(item.href, baseIndex + i)
        if (item.subitems) visit(item.subitems, baseIndex + i + 1)
      }
    }
    if (this.book?.toc) visit(this.book.toc, 0)
  }

  private tocItems(): { label: string; href: string; level: number }[] {
    const result: { label: string; href: string; level: number }[] = []
    const visit = (items: FoliateTocItem[], level: number) => {
      for (const item of items) {
        if (typeof item.label === 'string' && typeof item.href === 'string') {
          result.push({ label: item.label, href: item.href, level })
        }
        if (Array.isArray(item.subitems)) visit(item.subitems, level + 1)
      }
    }
    if (Array.isArray(this.book?.toc)) visit(this.book.toc, 1)
    return result
  }

  private emitTocReady() {
    this.buildTocIndex()
    this.emit('tocReady', this.tocItems())
  }

  on<K extends keyof RendererEvents>(type: K, fn: RendererEvents[K]) {
    this.listeners.push({ type, fn: fn as (...args: unknown[]) => void })
    if (type === 'tocReady' && this.book) this.emitTocReady()
    return () => {
      this.listeners = this.listeners.filter((l) => l.fn !== fn)
    }
  }

  private syncDoc() {
    try {
      const contents = this.view?.renderer?.getContents?.() as Array<{ doc: Document; index: number }> | undefined
      if (!contents) return

      const positionRenderer = this.view?.renderer as (EventTarget & { addEventListener: EventTarget['addEventListener']; removeEventListener: EventTarget['removeEventListener'] }) | undefined
      if (positionRenderer !== this.selectionPositionRenderer) {
        if (typeof this.selectionPositionRenderer?.removeEventListener === 'function') {
          this.selectionPositionRenderer.removeEventListener('scroll', this.refreshSelectionScroll)
        }
        if (typeof positionRenderer?.addEventListener === 'function') {
          positionRenderer.addEventListener('scroll', this.refreshSelectionScroll, { passive: true } as AddEventListenerOptions)
          this.selectionPositionRenderer = positionRenderer
        } else {
          this.selectionPositionRenderer = null
        }
      }

      const docs = new Set<Document>(contents.map((c) => c.doc).filter(Boolean))
      for (const doc of this.activeDocs) {
        if (!docs.has(doc)) {
          if (this.endOfBookMountEl && doc.contains(this.endOfBookMountEl)) {
            this.clearEndOfBookMount()
          }
          doc.removeEventListener('click', this.handleDocInteraction)
          doc.removeEventListener('wheel', this.handleWheel)
          const pointerListener = this.marginalPointerListeners.get(doc)
          if (pointerListener) {
            doc.removeEventListener('pointermove', pointerListener)
            this.marginalPointerListeners.delete(doc)
          }
          this.unwatchFrameFocus(doc.defaultView)
          // A section that is gone takes its repaired stylesheet with it.
          this.repairedStyles.get(doc)?.remove()
          this.repairedStyles.delete(doc)
          this.userContentStyles.get(doc)?.remove()
          this.userContentStyles.delete(doc)
          this.userUiStyles.get(doc)?.remove()
          this.userUiStyles.delete(doc)
          this.themeFontStyles.get(doc)?.remove()
          this.themeFontStyles.delete(doc)
          this.fontStyles.get(doc)?.remove()
          this.fontStyles.delete(doc)
          this.preloadingFontStyles.get(doc)?.remove()
          this.preloadingFontStyles.delete(doc)
          this.clearDocHighlightLayer(doc)
          const sel = this.selectionDocs.get(doc)
          if (sel) {
            doc.removeEventListener('pointerdown', sel.startHandler)
            doc.removeEventListener('mouseup', sel.handler)
            doc.removeEventListener('selection-drag-end', sel.handler)
            doc.removeEventListener('keyup', sel.handler)
            doc.removeEventListener('selectionchange', sel.selectionChangeHandler)
            doc.removeEventListener('touchend', sel.handler)
            doc.removeEventListener('dblclick', sel.dblHandler)
            doc.removeEventListener('keydown', sel.keyForwardHandler, true)
            this.selectionDocs.delete(doc)
          }
        }
      }
      const lastIndex = this.getLastSectionIndex()
      for (const { doc, index } of contents) {
        if (!doc || index !== lastIndex || !doc.body) continue
        let mountEl = doc.getElementById('bookdock-end-of-book')
        if (!mountEl) {
          mountEl = doc.createElement('div')
          mountEl.id = 'bookdock-end-of-book'
          doc.body.appendChild(mountEl)
        }
        mountEl.className = 'bookdock-end-of-book-mount'
        mountEl.dataset.readingMode = this.readingMode
        if (mountEl !== this.endOfBookMountEl) {
          this.endOfBookResizeObserver?.disconnect()
          this.endOfBookMountEl = mountEl
          this.endOfBookResizeObserver = new ResizeObserver(() => {
            if (this.destroyed || this.endOfBookMountEl !== mountEl) return
            this.view?.renderer?.refreshContent?.(index)
          })
          this.endOfBookResizeObserver.observe(mountEl)
          this.emit('endOfBookMount', mountEl)
        }
      }
      for (const { doc, index } of contents) {
        if (!doc) continue
        if (this.activeDocs.has(doc)) {
          // Attached earlier while its text was still missing: the block below
          // only styles new docs, so retry here once content has arrived.
          if (this.docHighlightEmpty.has(doc) && this.highlightRules.length) this.computeDocHighlights(doc)
          continue
        }
        // A section whose load was superseded never received the reader
        // stylesheet; style it here so it cannot render the book's own CSS
        // alone (white page, book typography) before the reader is shown.
        this.ensureDocumentStyles(doc)
        this.applyFixedLayoutDocumentStyles(doc)
        this.syncDocTheme(doc)
        keepEpubTextAlignment(doc)
        setEpubParagraphWhitespace(doc, this.shouldNormalizeParagraphWhitespace())
        if (this.bookFormat === 'epub' && !this.view?.isFixedLayout) {
          const label = this.view?.getProgressOf?.(index)?.tocItem?.label
          if (typeof label === 'string') markEpubChapterTitle(doc, label)
        }
        if (!this.view?.isFixedLayout) {
          // Phase-2 public style hooks: TXT joins EPUB on the same unified
          // chapter-title target, and the section canvas joins the React
          // reader root as the [data-bd-ui="outside"] UI target.
          if (this.bookFormat === 'txt') doc.body?.querySelector(':scope > h1:first-child')?.setAttribute('data-bd-chapter-title', '')
          doc.documentElement.setAttribute('data-bd-ui', 'outside')
        }
        normalizeEpubDocumentImages(doc, {
          section: this.book?.sections?.[index],
          onMediaError: (detail) => this.emit('mediaError', detail),
        })
        doc.addEventListener('click', this.handleDocInteraction)
        doc.addEventListener('wheel', this.handleWheel, { passive: true })
        const pointerListener = (event: PointerEvent) => {
          if (!doc.defaultView?.frameElement || event.pointerType === 'touch') return
          const frameRect = doc.defaultView.frameElement.getBoundingClientRect()
          const parentWindow = this.container?.ownerDocument.defaultView
          parentWindow?.dispatchEvent(new CustomEvent('reader-pointermove', {
            detail: {
              clientX: frameRect.left + event.clientX,
              clientY: frameRect.top + event.clientY,
              buttons: event.buttons,
              pointerType: event.pointerType,
              hasSelection: doc.getSelection()?.type === 'Range',
            },
          }))
        }
        doc.addEventListener('pointermove', pointerListener)
        this.marginalPointerListeners.set(doc, pointerListener)
        if (doc.defaultView) this.watchFrameFocus(doc.defaultView)
        const handler = () => this.handleSelection(doc, index)
        const selectionChangeHandler = () => this.handleSelectionChange(doc)
        const startHandler = () => {
          this.lastClickedAnnotation = null
          if (this.selectionActive) {
            this.selectionDismissPending = true
            this.selectionActive = false
            this.emit('selected', null)
          }
        }
        doc.addEventListener('pointerdown', startHandler)
        doc.addEventListener('mouseup', handler)
        doc.addEventListener('selection-drag-end', handler)
        doc.addEventListener('keyup', handler)
        doc.addEventListener('selectionchange', selectionChangeHandler)
        doc.addEventListener('touchend', handler, { passive: true })
        const dblHandler = () => {
          setTimeout(() => {
            try {
              const sel = doc.defaultView?.getSelection?.()
              if (!sel || sel.isCollapsed || sel.rangeCount === 0 || typeof Intl.Segmenter !== 'function') return
              const range = sel.getRangeAt(0)
              const node = range.startContainer
              if (node.nodeType !== Node.TEXT_NODE || range.startContainer !== range.endContainer) return
              const text = node.textContent ?? ''
              const lang = doc.documentElement.lang || undefined
              const segmenter = new Intl.Segmenter(lang, { granularity: 'word' })
              for (const seg of segmenter.segment(text)) {
                if (!seg.isWordLike) continue
                if (seg.index <= range.startOffset && seg.index + seg.segment.length >= range.endOffset) {
                  const newRange = doc.createRange()
                  newRange.setStart(node, seg.index)
                  newRange.setEnd(node, seg.index + seg.segment.length)
                  sel.removeAllRanges()
                  sel.addRange(newRange)
                  this.handleSelection(doc, index)
                  break
                }
              }
            } catch { /* segmenter may fail */ }
          }, 0)
        }
        doc.addEventListener('dblclick', dblHandler)
        // Focus lives inside the section iframe, so parent-window keydown
        // listeners (popup Esc handlers, the boss key, the space key) never
        // fire. Re-dispatch those keys on a deep parent element with bubbles:
        // dispatching on `document` directly would NOT reach window-level
        // listeners — the event path is built from the parentNode chain, which
        // stops at the document (document.parentNode is null, window is never
        // appended). Paging keys are not forwarded: the paginator's own doc
        // handler already owns them inside the iframe.
        const forwardedKeys = ['Escape', ' ']
        const keyForwardHandler = (e: KeyboardEvent) => {
          const shortcuts = this.shortcuts()
          const host = this.container ?? document.body
          if (!host) return
          if (forwardReaderShortcut(e, host, shortcuts)) return
          if (!forwardedKeys.includes(e.key)) return
          host.dispatchEvent(new KeyboardEvent('keydown', { key: e.key, bubbles: true }))
        }
        // Configured shortcuts must run before Foliate's own document handler;
        // Alt+ArrowLeft/Right otherwise can turn a page before the host sees it.
        doc.addEventListener('keydown', keyForwardHandler, true)
        this.selectionDocs.set(doc, { index, handler, selectionChangeHandler, startHandler, dblHandler, keyForwardHandler })
        // Phase-3 automatic highlights: match the freshly rendered section's
        // displayed text and paint the matched spans.
        this.computeDocHighlights(doc)
      }
      this.activeDocs = docs
    } catch {
      // ignore sync errors — the renderer may not be fully initialized yet
    }
  }

  private applyFixedLayoutDocumentStyles(doc: Document) {
    if (!this.view?.isFixedLayout) return
    doc.documentElement.style.setProperty('background-color', this.theme.bg, 'important')
    doc.body?.style.setProperty('background-color', this.theme.bg, 'important')
    doc.body?.style.setProperty('position', 'relative')
  }

  destroy() {
    this.startupAbort.abort()
    this.clearPendingFontSwap()
    this.releaseBookLease?.()
    this.releaseBookLease = null
    this.userContentStyles.clear()
    this.userUiStyles.clear()
    for (const style of this.themeFontStyles.values()) style.remove()
    this.themeFontStyles.clear()
    this.themeFontFacesCss = ''
    this.docHighlightResults.clear()
    this.highlightEngine.dispose()
    for (const doc of this.docHighlightLayers.keys()) this.clearDocHighlightLayer(doc)
    this.setAutoReadingActive(false)
    this.destroyed = true
    // stop any in-flight search loop at the next chapter boundary; the
    // highlight overlays die with the view, so only the bookkeeping is dropped
    this.searchGen++
    this.searchAbort?.abort()
    this.searchAbort = null
    this.activeSearchTarget = null
    this.activeSearchValue = null
    if (this.activeSearchClearTimer) clearTimeout(this.activeSearchClearTimer)
    this.activeSearchClearTimer = null
    this.drawnSearchValues.clear()
    this.searchMatchOffsets.clear()
    this.searchMatchTexts.clear()
    this.invalidateFootnoteRequests()
    this.footnoteHandler?.disposeAll?.()
    this.disposeFootnoteEntries()
    this.footnoteHandler = null
    this.releaseReplacementInvalidListener?.()
    this.releaseReplacementInvalidListener = null
    this.navigationPending.dispose()
    window.removeEventListener('blur', this.handleWindowBlur)
    window.removeEventListener('focus', this.handleWindowFocus)
    document.removeEventListener('visibilitychange', this.handleActivationVisibilityChange)
    document.removeEventListener('pointerdown', this.handleActivationPointerDown, true)
    for (const win of this.frameFocusWatch.keys()) this.unwatchFrameFocus(win)
    this.resizeObserver?.disconnect()
    this.resizeObserver = null
    window.removeEventListener('resize', this.refreshSelectionPosition)
    window.visualViewport?.removeEventListener('resize', this.refreshSelectionPosition)
    this.selectionPositionRenderer?.removeEventListener('scroll', this.refreshSelectionScroll)
    this.selectionScrollFollower = null
    this.selectionScrollRange = null
    this.selectionPositionRenderer = null
    if (this.selectionPositionFrame) cancelAnimationFrame(this.selectionPositionFrame)
    this.selectionPositionFrame = 0
    if (this.prefetchTimer !== null) { clearTimeout(this.prefetchTimer); this.prefetchTimer = null }
    if (this.marginalTimer !== null) { clearTimeout(this.marginalTimer); this.marginalTimer = null }
    this.view?.removeEventListener('link', this.handleFootnoteLink)
    this.view?.removeEventListener('open-media', this.handleOpenMedia)
    this.view?.removeEventListener('open-media-menu', this.handleOpenMediaMenu)
    this.view?.removeEventListener('media-error', this.handleMediaError)
    this.view?.removeEventListener('media-play', this.handleMediaPlay)
    try { this.view?.close() } catch { /* view may be partially initialized */ }
    try { this.view?.remove() } catch { /* ignore */ }
    for (const doc of this.activeDocs) {
      doc.removeEventListener('click', this.handleDocInteraction)
      doc.removeEventListener('wheel', this.handleWheel)
      const pointerListener = this.marginalPointerListeners.get(doc)
      if (pointerListener) doc.removeEventListener('pointermove', pointerListener)
      const sel = this.selectionDocs.get(doc)
      if (sel) {
        doc.removeEventListener('mouseup', sel.handler)
        doc.removeEventListener('selection-drag-end', sel.handler)
        doc.removeEventListener('keyup', sel.handler)
        doc.removeEventListener('selectionchange', sel.handler)
        doc.removeEventListener('touchend', sel.handler)
        doc.removeEventListener('dblclick', sel.dblHandler)
      }
    }
    if (this.endOfBookMountEl) {
      this.clearEndOfBookMount()
    }
    this.selectionDocs.clear()
    this.marginalPointerListeners.clear()
    this.activeDocs.clear()
    this.repairedStyles.clear()
    this.fontStyles.clear()
    this.mediaOverlaySections.clear()
    this.listeners = []
    this.view = null
    this.book = null
    this.epubChapterMetrics = undefined
    const session = this.contentSession
    let keepCached = !this.mountFailed && !session?.hasRevisionChanged
    if (keepCached && session) {
      try {
        session.assertReadable()
      } catch {
        keepCached = false
      }
    }
    session?.pauseBackgroundPrefetch()
    this.unsubscribeRevisionChanged?.()
    this.unsubscribeRevisionChanged = null
    this.releaseContentSession?.()
    this.releaseContentSession = null
    this.contentSession = null
    if (!keepCached) {
      evictParseCache(`${this.url}\u0000${this.cleanReading ? 'clean' : 'normal'}`)
    }
    this.container = null
  }

  private applyAllSettings() {
    this.view?.renderer?.setAttribute('book-format', this.bookFormat)
    if (!this.view?.isFixedLayout) this.view?.renderer?.setAttribute('page-artwork', '')
    this.applyReadingMode(this.readingMode)
    this.applyPageColumns(this.pageColumns)
    this.applyColumnGap(this.columnGap)
    // re-apply the current width — applyPageWidth(0) would mean "auto"
    this.applyPageWidth(this.pageWidth)
    this.applyReadingTheme(this.theme)
    this.applyPageAnimation(this.pageAnimation)
    this.applyShowHeader(this.showHeader)
    this.applyShowFooter(this.showFooter)
    this.applyContinuousScroll(this.continuousScroll)
    // The rebuilt view starts with an empty decoration sheet: re-push the
    // phase-4 outside decoration before the first background replace.
    this.view?.renderer?.setOutsideDecoration?.(this.userUiDecorationStyleSheet)
    this.applyStyles()
  }

  // Scrolled-flow chapter boundaries need breathing room proportional to the
  // viewport, like the horizontal gap (a percentage of container width) — a
  // fixed px value reads as cramped on large windows. Quantized to 8px steps
  // so window drags don't re-apply styles every frame. The user's vertical
  // padding setting is added on top.
  private scrollBlockPadding(): number {
    const height = this.container?.clientHeight ?? 0
    return this.paragraph.verticalPadding + Math.round(height / 100) * 8
  }

  private applyStyles() {
    if (!this.view?.renderer?.setStyles) return
    const fontStack = this.font.fontStack ?? FONT_OPTIONS[0].value
    const vPad = this.readingMode === 'page' ? 0 : this.scrollBlockPadding()
    this.lastScrollVPad = vPad
    const fontCss = this.font.fontCss ?? ''
    const isDarkTheme = !isLightCssColor(this.theme.bg)
    const cleanReadingActive = this.shouldApplyCleanReading()
    const forceBookdockFont = this.shouldForceBookdockFont()
    const forceBookdockLayout = cleanReadingActive || this.shouldForceBookLayout()
    const chapterTitleStyles = forceBookdockLayout ? `
      [data-bd-chapter-title] {
        text-align: ${this.paragraph.chapterTitleAlign} !important;
        font-size: ${this.paragraph.chapterTitleSize}rem !important;
        padding-top: ${this.paragraph.chapterTitleTopSpacing}rem !important;
        margin-top: 0 !important;
        margin-bottom: ${this.paragraph.chapterTitleBottomSpacing}rem !important;
        text-indent: 0 !important;
        break-inside: avoid;
      }` : ''
    const paginatedHeadingImageStyles = this.readingMode === 'page' ? `
      /* Override legacy EPUB bleed rules only for image-led volume headings. */
      h1:has(> img + div):not(#bd-volume-title-page) {
        display: block !important;
        overflow: visible !important;
        break-inside: auto !important;
        page-break-inside: auto !important;
      }
      h1:has(> img + div):not(#bd-volume-title-page) > img + div {
        break-before: column !important;
        -webkit-column-break-before: always !important;
        page-break-before: always !important;
      }` : ''
    const fontDeclarations = `
        font-size: ${this.font.size}px !important;
        font-weight: ${this.font.fontWeight};
        -webkit-text-size-adjust: none;
        text-size-adjust: none;
        ${forceBookdockFont ? `font-family: ${fontStack} !important;` : ''}`
    const fontDescendantStyles = forceBookdockFont
      ? `
      body *:not(pre, code, kbd, .code):not(pre *, code *, kbd *, .code *) {
        font-family: var(${THEME_CONTENT_FONT_PROPERTY}, ${fontStack}) !important;
      }`
      : ''
    const fontBodySizeStyles = this.bookFormat === 'txt'
      ? `
      p, li, div, pre, dd {
        font-size: max(1rem, var(--bd-min-font-size, 8px)) !important;
      }`
      : ''
    const fontLegacySizeStyles = `
      font[size="1"] { font-size: 8px; }
      font[size="2"] { font-size: 12px; }
      font[size="3"] { font-size: ${this.font.size}px; }
      font[size="4"] { font-size: ${Number((this.font.size * 1.2).toFixed(2))}px; }
      font[size="5"] { font-size: ${Number((this.font.size * 1.5).toFixed(2))}px; }
      font[size="6"] { font-size: ${Number((this.font.size * 2).toFixed(2))}px; }
      font[size="7"] { font-size: ${Number((this.font.size * 3).toFixed(2))}px; }
      [style*="font-size: 16px"], [style*="font-size:16px"] { font-size: 1rem !important; }`
    const layoutDeclarations = forceBookdockLayout ? `
        line-height: ${this.font.lineHeight} !important;
        letter-spacing: ${this.paragraph.letterSpacing}px !important;` : ''
    const paragraphStyles = forceBookdockLayout ? (`
      p {
        line-height: ${this.font.lineHeight} !important;
        letter-spacing: ${this.paragraph.letterSpacing}px !important;
        text-indent: ${this.paragraph.indent}em !important;
        margin-top: 0 !important;
        margin-bottom: ${this.paragraph.paragraphSpacing}em !important;
        text-align: ${this.paragraph.textAlignJustify ? 'justify' : 'start'} !important;
      }`
      + `
      html {
        hanging-punctuation: allow-end last;
        orphans: 2;
        widows: 2;
      }
      p {
        -webkit-hyphens: manual !important;
        hyphens: manual !important;
        -webkit-hyphenate-limit-before: 3;
        -webkit-hyphenate-limit-after: 2;
        -webkit-hyphenate-limit-lines: 2;
      }`
      + `
      blockquote, dd, li, div:not(:has(*:not(b, a, em, i, strong, u, span))) {
        line-height: ${this.font.lineHeight} !important;
        letter-spacing: ${this.paragraph.letterSpacing}px !important;
        text-indent: ${this.paragraph.indent}em !important;
        margin-top: 0 !important;
        margin-bottom: ${this.paragraph.paragraphSpacing}em !important;
        text-align: ${this.paragraph.textAlignJustify ? 'justify' : 'start'} !important;
        hanging-punctuation: allow-end last;
        widows: 2;
        orphans: 2;
        hyphens: manual;
        -webkit-hyphenate-limit-before: 3;
        -webkit-hyphenate-limit-after: 2;
        -webkit-hyphenate-limit-lines: 2;
      }
      [align="left"] { text-align: left !important; }
      [align="right"] { text-align: right !important; }
      [align="center"] { text-align: center !important; }
      [align="justify"] { text-align: justify !important; }
      .aligned-left { ${this.paragraph.textAlignJustify ? 'text-align: justify !important;' : ''} }
      .aligned-center { text-align: center !important; }
      .aligned-right { text-align: right !important; }
      .aligned-justify { text-align: justify !important; }
      p > font:only-child {
        display: flow-root;
      }
      .nonindent, .noindent {
        text-indent: unset !important;
      }
      :is(hgroup, header) p {
        text-align: unset;
        hyphens: unset;
      }
      :lang(zh), :lang(ja), :lang(ko) {
        widows: 1;
        orphans: 1;
      }
      div.left *, p.left * { text-align: left; }
      div.right *, p.right * { text-align: right; }
      div.center *, p.center * { text-align: center; }
      div.justify *, p.justify * { text-align: justify; }
      li p, ol p, ul p, td p,
      p:has(> img:only-child),
      p:has(> span:only-child > img:only-child),
      p:has(> img:not(.has-text-siblings)),
      p:has(> a:first-child + img:last-child),
      blockquote[align="center"], div[align="center"], p[align="center"], dd[align="center"],
      .aligned-center {
        text-indent: 0 !important;
      }`
      ) : ''
    const contentOverflowStyles = this.view?.isFixedLayout
      ? ''
      : `
      html, body {
        box-sizing: border-box;
        max-height: none;
        -webkit-touch-callout: none;
        -webkit-user-select: text;
      }
      body {
        margin: 0 !important;
        overflow: unset;
        ${forceBookdockLayout ? 'line-height: unset !important;' : ''}
      }
      img {
        -webkit-touch-callout: none;
        -webkit-user-drag: none;
      }
      img, svg, video, audio, canvas, object, embed, iframe {
        max-width: 100% !important;
        object-fit: contain;
        break-inside: avoid;
        page-break-inside: avoid;
        box-sizing: border-box;
      }
      img:where(:not([width])), svg:where(:not([width])) {
        width: auto;
      }
      img:where(:not([height])), svg:where(:not([height])) {
        height: auto;
      }
      video {
        max-height: calc(var(--bd-available-height, 100%) * 1px);
        height: auto;
        cursor: pointer;
      }
      .ie6 img {
        width: unset;
        height: unset;
      }
      a {
        position: relative !important;
      }
      a::before {
        content: '';
        position: absolute;
        inset: -10px;
      }
      a:any-link {
        color: var(--bd-theme-primary) !important;
        text-decoration: none;
      }
      .vertical-writing img.pi {
        transform: rotate(90deg);
        transform-origin: center;
        height: 2em;
        width: ${this.font.lineHeight}em;
        vertical-align: unset;
      }
      img.has-text-siblings {
        height: 1em;
      }
      img.has-text-siblings-vertical {
        width: 1em;
        height: auto;
      }
      img.has-text-siblings-baseline {
        vertical-align: baseline;
      }
      :is(div) > img.has-text-siblings[style*="object-fit"] {
        display: block;
        height: auto;
        vertical-align: unset;
      }
      .duokan-image-gallery {
        display: flex !important;
        flex-direction: row !important;
        overflow-x: auto !important;
        scroll-snap-type: x mandatory !important;
        gap: 12px !important;
        -webkit-overflow-scrolling: touch;
      }
      .duokan-image-gallery-cell {
        flex: 0 0 100% !important;
        scroll-snap-align: center !important;
        box-sizing: border-box !important;
        height: calc(var(--bd-available-height, 100%) * 1px);
      }
      .duokan-image-gallery-cell img {
        height: 90%;
      }
      p.duokan-image-maintitle, p.duokan-image-subtitle {
        font-size: 0.8em;
        opacity: 0.72;
        text-align: center;
        text-indent: 0;
        margin-top: 0.35em;
      }
      .duokan-footnote img:not([class]) {
        width: 0.8em;
        height: 0.8em;
      }
      [data-bd-footnote-marker] img { display: none !important; }
      [data-bd-footnote-marker]::after { content: '※'; }
      [data-bd-inline-footnote] { cursor: pointer; }
      sup img {
        height: 1em;
      }
      div:has(img.singlepage) {
        position: relative;
        width: auto;
        height: auto;
      }
      p[width][height] > img:only-child {
        width: unset !important;
        height: unset !important;
      }
      figure > div:has(img) {
        height: auto !important;
      }
      figure.code {
        overflow: unset !important;
      }
      div:has(> img, > svg) {
        max-width: 100%;
      }
      p img.has-text-siblings, span img.has-text-siblings, sup img.has-text-siblings {
        mix-blend-mode: multiply;
      }
      p[width][height] > img:only-child {
        mix-blend-mode: multiply;
      }
      html.dark p img.has-text-siblings, html.dark span img.has-text-siblings, html.dark sup img.has-text-siblings {
        mix-blend-mode: screen;
      }
      html.dark p[width][height] > img:only-child {
        mix-blend-mode: screen;
      }
      p {
        display: block;
      }
      .br {
        display: flow-root;
      }
      .h5_mainbody {
        overflow: unset !important;
      }
      pre, code, math {
        white-space: pre-wrap !important;
        overflow-wrap: anywhere;
        scrollbar-width: none;
      }
      math {
        overflow: auto;
      }
      .epubtype-footnote,
      .duokan-footnote-content,
      .duokan-footnote-item,
      aside[*|type~="endnote"],
      aside[*|type~="footnote"],
      aside[*|type~="note"],
      aside[*|type~="rearnote"] {
        display: none;
      }
      table, math {
        max-width: 100% !important;
      }
      [style*="page-break-after: always"], [style*="page-break-after:always"] {
        margin-bottom: var(--bd-page-break-margin, 100vh) !important;
      }
      table {
        overflow-x: auto !important;
        max-height: calc(var(--bd-available-height, 100%) * 1px);
      }
      body.paginated-mode td:has(img), body.paginated-mode td :has(img) {
        max-height: calc(var(--bd-available-height, 100%) * 0.8 * 1px);
      }
      table:has(> colgroup) {
        table-layout: fixed;
      }
      td, th {
        word-break: break-word;
        overflow-wrap: anywhere;
      }
      *:has(> hr.background-img):not(body) {
        background-color: var(--bd-theme-bg) !important;
      }
      hr.background-img {
        mix-blend-mode: multiply;
      }
      math {
        max-height: calc(var(--bd-available-height, 100%) * 1px);
      }`
    const templateCompatibilityStyles = `
      ${paginatedHeadingImageStyles}
      #pg-header * {
        color: inherit !important;
      }
      .x-ebookmaker, .x-ebookmaker-cover, .x-ebookmaker-coverpage {
        background-color: unset !important;
      }
      .chapterHeader, .chapterHeader * {
        border-color: unset;
        background-color: var(--bd-theme-bg) !important;
      }
      .calibre {
        color: unset;
        background-color: unset;
      }
      /* Legacy cover float-hack reset */
      .wedge {
        display: none !important;
        float: none !important;
        height: 0 !important;
        margin: 0 !important;
      }
      .wedge ~ .container,
      .container:has(table img) {
        height: auto !important;
        min-height: auto !important;
        position: static !important;
      }
      .wedge ~ .container table,
      .wedge ~ .container tr,
      .wedge ~ .container th,
      .wedge ~ .container td,
      .container:has(table img) table,
      .container:has(table img) tr,
      .container:has(table img) th,
      .container:has(table img) td {
        height: auto !important;
      }
      /* Video card styling and play overlay */
      .bd-video-wrapper {
        position: relative !important;
        display: inline-block !important;
        width: fit-content !important;
        max-width: 100% !important;
        margin: 0.8em auto !important;
        line-height: 0 !important;
        text-align: center !important;
        border-radius: 8px !important;
        overflow: hidden !important;
        box-shadow: 0 4px 16px -2px rgba(0, 0, 0, 0.12), 0 2px 6px -1px rgba(0, 0, 0, 0.08) !important;
        outline: 1px solid rgba(128, 128, 128, 0.18) !important;
        background-color: #0b0f19 !important;
      }
      .bd-video-wrapper.is-empty-placeholder {
        min-width: 240px !important;
        min-height: 135px !important;
        aspect-ratio: 16 / 9;
      }
      .bd-video-wrapper video {
        display: block !important;
        width: 100% !important;
        max-width: 100% !important;
        max-height: calc(var(--bd-available-height, 100%) * 1px) !important;
        height: auto !important;
        border-radius: 8px !important;
        accent-color: var(--bd-theme-primary) !important;
        cursor: pointer !important;
      }
      /* Suppress native browser overlay play buttons in favor of custom .bd-video-play-btn */
      video::-webkit-media-controls-overlay-play-button,
      .bd-video-wrapper video::-webkit-media-controls-overlay-play-button {
        display: none !important;
        -webkit-appearance: none !important;
        opacity: 0 !important;
        pointer-events: none !important;
      }
      video::-webkit-media-controls-start-playback-button,
      .bd-video-wrapper video::-webkit-media-controls-start-playback-button {
        display: none !important;
        -webkit-appearance: none !important;
        opacity: 0 !important;
        pointer-events: none !important;
      }
      video::-webkit-media-controls-overlay-enclosure,
      .bd-video-wrapper video::-webkit-media-controls-overlay-enclosure {
        display: none !important;
      }
      .bd-video-play-btn {
        position: absolute !important;
        top: 50% !important;
        left: 50% !important;
        transform: translate(-50%, -50%) !important;
        width: 54px !important;
        height: 54px !important;
        border-radius: 50% !important;
        border: none !important;
        padding: 0 !important;
        margin: 0 !important;
        background: rgba(0, 0, 0, 0.5) !important;
        backdrop-filter: blur(8px) !important;
        -webkit-backdrop-filter: blur(8px) !important;
        box-shadow: 0 4px 14px rgba(0, 0, 0, 0.35) !important;
        cursor: pointer !important;
        display: flex !important;
        align-items: center !important;
        justify-content: center !important;
        transition: opacity 0.2s ease, transform 0.2s ease, background-color 0.2s ease !important;
        pointer-events: auto !important;
        z-index: 5 !important;
      }
      .bd-video-play-btn:hover {
        background: rgba(0, 0, 0, 0.72) !important;
        transform: translate(-50%, -50%) scale(1.08) !important;
      }
      .bd-video-play-btn svg {
        margin-left: 3px !important;
        width: 24px !important;
        height: 24px !important;
        fill: #ffffff !important;
        filter: drop-shadow(0 1px 2px rgba(0, 0, 0, 0.4)) !important;
      }
      .bd-video-wrapper.is-playing .bd-video-play-btn {
        opacity: 0 !important;
        pointer-events: none !important;
        transform: translate(-50%, -50%) scale(0.85) !important;
      }
      .bd-video-wrapper.is-media-loading .bd-video-play-btn,
      .bd-video-wrapper.is-media-error .bd-video-play-btn,
      .bd-video-wrapper:has(.bd-video-spinner) .bd-video-play-btn,
      .bd-video-wrapper:has(.bd-video-error-badge) .bd-video-play-btn {
        display: none !important;
        opacity: 0 !important;
        visibility: hidden !important;
        pointer-events: none !important;
        transition: none !important;
      }
      .bd-video-spinner {
        position: absolute !important;
        top: 50% !important;
        left: 50% !important;
        transform: translate(-50%, -50%) !important;
        display: flex !important;
        flex-direction: row !important;
        align-items: center !important;
        justify-content: center !important;
        gap: 8px !important;
        z-index: 6 !important;
        pointer-events: none !important;
        background: rgba(10, 15, 26, 0.76) !important;
        backdrop-filter: blur(12px) !important;
        -webkit-backdrop-filter: blur(12px) !important;
        padding: 8px 16px !important;
        border-radius: 9999px !important;
        box-shadow: 0 4px 16px rgba(0, 0, 0, 0.4) !important;
        border: 1px solid rgba(255, 255, 255, 0.15) !important;
        transition: opacity 0.25s ease !important;
        box-sizing: border-box !important;
        line-height: 1 !important;
      }
      .bd-video-spinner.is-fade-out {
        opacity: 0 !important;
      }
      .bd-video-spinner-ring {
        box-sizing: border-box !important;
        width: 16px !important;
        height: 16px !important;
        flex-shrink: 0 !important;
        border-radius: 50% !important;
        border: 2px solid rgba(255, 255, 255, 0.25) !important;
        border-top-color: #ffffff !important;
        animation: bd-media-spin 0.8s linear infinite !important;
        margin: 0 !important;
        padding: 0 !important;
      }
      .bd-video-spinner-label {
        box-sizing: border-box !important;
        display: inline-flex !important;
        align-items: center !important;
        height: 16px !important;
        font-size: 13px !important;
        line-height: 1 !important;
        color: #ffffff !important;
        font-family: system-ui, -apple-system, sans-serif !important;
        font-weight: 500 !important;
        letter-spacing: 0.02em !important;
        white-space: nowrap !important;
        margin: 0 !important;
        padding: 0 !important;
      }
      .bd-video-error-badge {
        position: absolute !important;
        top: 50% !important;
        left: 50% !important;
        transform: translate(-50%, -50%) !important;
        display: flex !important;
        flex-direction: row !important;
        align-items: center !important;
        justify-content: center !important;
        gap: 8px !important;
        z-index: 6 !important;
        pointer-events: auto !important;
        background: rgba(220, 38, 38, 0.85) !important;
        backdrop-filter: blur(10px) !important;
        -webkit-backdrop-filter: blur(10px) !important;
        padding: 8px 16px !important;
        border-radius: 9999px !important;
        border: 1px solid rgba(255, 255, 255, 0.25) !important;
        box-shadow: 0 4px 14px rgba(0, 0, 0, 0.35) !important;
        color: #ffffff !important;
        cursor: pointer !important;
        transition: background-color 0.2s ease, transform 0.2s ease !important;
        box-sizing: border-box !important;
        line-height: 1 !important;
      }
      .bd-video-error-badge:hover {
        background: rgba(185, 28, 28, 0.95) !important;
        transform: translate(-50%, -50%) scale(1.04) !important;
      }
      .bd-video-error-icon {
        box-sizing: border-box !important;
        display: inline-flex !important;
        align-items: center !important;
        justify-content: center !important;
        width: 16px !important;
        height: 16px !important;
        border-radius: 50% !important;
        background: rgba(255, 255, 255, 0.2) !important;
        font-size: 11px !important;
        font-weight: bold !important;
        line-height: 1 !important;
        margin: 0 !important;
        padding: 0 !important;
      }
      .bd-video-error-text {
        box-sizing: border-box !important;
        display: inline-flex !important;
        align-items: center !important;
        height: 16px !important;
        font-size: 12px !important;
        font-family: system-ui, -apple-system, sans-serif !important;
        font-weight: 500 !important;
        line-height: 1 !important;
        white-space: nowrap !important;
        margin: 0 !important;
        padding: 0 !important;
      }
      @keyframes bd-media-spin {
        to { transform: rotate(360deg); }
      }
      audio.bd-audio-loading {
        opacity: 0.6 !important;
        filter: grayscale(0.5) !important;
        pointer-events: none !important;
      }
      /* Embedded video container compatibility */
      .videoplay {
        max-width: 100% !important;
        box-sizing: border-box !important;
        text-align: center !important;
      }`
    const themeCompatibilityStyles = `
      html.dark { color-scheme: dark; }
      html.dark blockquote {
        background: color-mix(in srgb, var(--bd-theme-bg) 80%, #000);
        background-color: color-mix(in srgb, var(--bd-theme-bg) 80%, #000);
      }
      html.dark code {
        color: color-mix(in srgb, var(--bd-theme-text) 80%, transparent);
        background-color: color-mix(in srgb, var(--bd-theme-bg) 90%, #000);
      }
      html.dark body.pbg {
        background-color: var(--bd-theme-bg) !important;
      }`
    const cleanReadingStyles = cleanReadingActive ? `
      body * {
        color: inherit !important;
        background: transparent !important;
        border-color: transparent !important;
        box-shadow: none !important;
        text-shadow: none !important;
        font-style: normal !important;
        font-weight: inherit !important;
        text-align: inherit !important;
      }
      body :is(strong, b, em, i, u, s, del, mark, small, big, font) {
        font-style: normal !important;
        font-weight: inherit !important;
        text-decoration: none !important;
      }
      body :is(h1, h2, h3, h4, h5, h6):not([data-bd-chapter-title]) {
        font-weight: 600 !important;
        text-align: start !important;
        text-indent: 0 !important;
      }
      p, blockquote, dd, li, div:not(:has(*:not(b, a, em, i, strong, u, span))) {
        line-height: ${this.font.lineHeight} !important;
        letter-spacing: ${this.paragraph.letterSpacing}px !important;
        text-indent: ${this.paragraph.indent}em !important;
        margin-top: 0 !important;
        margin-bottom: ${this.paragraph.paragraphSpacing}em !important;
        text-align: ${this.paragraph.textAlignJustify ? 'justify' : 'start'} !important;
      }
      a:any-link {
        color: var(--bd-theme-primary) !important;
        text-decoration: none !important;
      }
      a:where(.duokan-footnote, [role~="doc-noteref"], [*|type~="noteref"], [epub\\:type~="noteref"]) {
        font-size: 0.9em;
        color: var(--bd-theme-primary) !important;
      }
      :where(p.note, p.footnote, p.endnote, [role~="doc-footnote"], [role~="doc-endnote"], [*|type~="footnote"], [*|type~="endnote"]) {
        font-size: 0.9rem;
      }
      table {
        display: table !important;
        width: auto !important;
        max-width: 100% !important;
        border-collapse: collapse !important;
        table-layout: auto !important;
      }
      tr { display: table-row !important; }
      td, th {
        display: table-cell !important;
        min-width: 2em;
        padding: 0.25em 0.5em !important;
        border: 1px solid color-mix(in srgb, var(--bd-theme-text) 35%, transparent) !important;
        text-align: start !important;
        vertical-align: top !important;
        white-space: normal !important;
        overflow-wrap: anywhere !important;
      }
      hr {
        height: 0 !important;
        border: 0 !important;
        border-top: 1px solid currentColor !important;
        background: transparent !important;
      }
      :is(img, svg, video, audio, canvas, object, embed, iframe, source, track),
      [data-bd-clean-hidden] {
        display: none !important;
        visibility: hidden !important;
        max-width: 0 !important;
        max-height: 0 !important;
      }` : ''
    const scrollTopPad = this.readingMode !== 'page' && !this.showHeader
      ? `calc(var(--bd-safe-area-top, 0px) + ${vPad}px)`
      : `${vPad}px`
    const ttsStyle = resolveTtsHighlightStyle({
      bg: this.readingMode === 'scroll' ? (this.theme.scrolled?.page ?? this.theme.bg) : this.theme.bg,
      fg: this.theme.text,
      primary: this.theme.primary,
    })
    const fontVariables = `
      html {
        --bd-serif: ${fontStack};
        --bd-sans-serif: ${fontStack};
        --bd-monospace: ui-monospace, SFMono-Regular, Consolas, monospace;
        --bd-font-size: ${this.font.size}px;
        --bd-min-font-size: 8px;
        --bd-font-weight: ${this.font.fontWeight};
        --bd-theme-bg: ${this.theme.bg};
        --theme-bg-color: ${this.theme.bg};
        --bd-theme-text: ${this.theme.text};
        --bd-theme-primary: ${this.theme.primary ?? this.theme.text};
        --bd-tts-highlight: ${ttsStyle.sentenceColor};
        --bd-tts-word-highlight: ${ttsStyle.wordColor};
        --bd-tts-highlight-opacity: ${ttsStyle.sentenceOpacity};
        --bd-tts-word-highlight-opacity: ${ttsStyle.wordOpacity};
        --bd-tts-highlight-blend-mode: ${ttsStyle.blendMode};
        --bd-search-highlight: ${searchHighlightColor(this.theme)};
        --bd-search-active-highlight: ${searchActiveHighlightColor(this.theme)};
        --bd-search-active-border: ${searchActiveBorderColor(this.theme)};
        --bd-eob-divider: rgba(0, 0, 0, 0.12);
        --bd-eob-badge-label: color-mix(in srgb, currentColor 60%, transparent);
        --bd-eob-card-border: rgba(0, 0, 0, 0.05);
        --bd-eob-card-bg: rgba(0, 0, 0, 0.025);
        --bd-eob-col-hover: rgba(0, 0, 0, 0.04);
        --bd-eob-btn-bg: #18181b;
        --bd-eob-btn-fg: #ffffff;
        --bd-eob-btn-shadow: 0 4px 14px rgba(24, 24, 27, 0.18);
        --bd-eob-btn-hover-shadow: 0 6px 18px rgba(24, 24, 27, 0.25);
        --bd-eob-sec-bg: rgba(0, 0, 0, 0.04);
        --bd-eob-sec-border: rgba(0, 0, 0, 0.08);
        --bd-eob-sec-hover-bg: rgba(0, 0, 0, 0.08);
        --bd-body-padding-top: ${scrollTopPad};
        --bd-body-padding-left: ${this.readingMode === 'page' ? 0 : this.paragraph.horizontalPadding}px;
        --bd-body-padding-right: ${this.readingMode === 'page' ? 0 : this.paragraph.horizontalPadding}px;
        ${APP_STYLE_MARKER}: 1;
        color-scheme: ${isDarkTheme ? 'dark' : 'light'};
      }
      html[data-bd-has-wallpaper="true"] {
        --bg-texture-id: custom-wallpaper;
        --bd-selection-mix-base: transparent;
      }
      html.dark {
        --bd-eob-divider: rgba(255, 255, 255, 0.14);
        --bd-eob-badge-label: #94a3b8;
        --bd-eob-card-border: rgba(255, 255, 255, 0.08);
        --bd-eob-card-bg: rgba(255, 255, 255, 0.04);
        --bd-eob-col-hover: rgba(255, 255, 255, 0.06);
        --bd-eob-btn-bg: #ffffff;
        --bd-eob-btn-fg: #09090b;
        --bd-eob-btn-shadow: 0 4px 16px rgba(255, 255, 255, 0.15), 0 2px 4px rgba(0, 0, 0, 0.4);
        --bd-eob-btn-hover-shadow: 0 6px 20px rgba(255, 255, 255, 0.22);
        --bd-eob-sec-bg: rgba(255, 255, 255, 0.08);
        --bd-eob-sec-border: rgba(255, 255, 255, 0.12);
        --bd-eob-sec-hover-bg: rgba(255, 255, 255, 0.12);
      }`
    const inlineThemeStyles = `
      *[style*="color: black"], *[style*="color:black"],
      *[style*="color: #000"], *[style*="color:#000"],
      *[style*="color: rgb(0"], *[style*="color:rgb(0"] {
        color: var(--bd-theme-text) !important;
      }
      *[style*="background: white"], *[style*="background:white"],
      *[style*="background-color: white"], *[style*="background-color:white"],
      *[style*="background: #fff"], *[style*="background:#fff"],
      *[style*="background: #ffffff"], *[style*="background:#ffffff"],
      *[style*="background-color: #fff"], *[style*="background-color:#fff"] {
        background-color: var(--bd-theme-bg) !important;
      }
      *[style*="background: rgb(255"], *[style*="background:rgb(255"],
      *[style*="background-color: rgb(255"], *[style*="background-color:rgb(255"] {
        background-color: var(--bd-theme-bg) !important;
      }
      font[color="#000000"], font[color="#000"], font[color="black"],
      font[color="rgb(0,0,0)"], font[color="rgb(0, 0, 0)"] {
        color: var(--bd-theme-text) !important;
      }`
    // External imports must never delay the core theme and layout rules.
    const css = `
      ${fontVariables}
      ${forceBookdockFont
        ? `html body {
        font-family: ${fontStack} !important;
      }`
        : `:where(html) {
        font-family: ${fontStack};
      }`}
      html, body {
        ${fontDeclarations}
        ${layoutDeclarations}
        color: var(--bd-theme-text) !important;
      }
      ${forceBookdockFont ? 'html body :is(pre, code, kbd)' : ':where(pre, code, kbd)'} {
        font-family: var(--bd-monospace, ui-monospace, SFMono-Regular, Consolas, monospace)${forceBookdockFont ? ' !important' : ''};
        font-variant-ligatures: none;
      }
      ::selection {
        background-color: color-mix(in srgb, var(--bd-theme-primary) 30%, var(--bd-selection-mix-base, var(--bd-theme-bg)));
        color: inherit;
      }
      ${fontDescendantStyles}
      ${fontBodySizeStyles}
      ${fontLegacySizeStyles}
      ${inlineThemeStyles}
      ${paragraphStyles}
      ${chapterTitleStyles}
      ${contentOverflowStyles}
      ${themeCompatibilityStyles}
      ${templateCompatibilityStyles}
      ${cleanReadingStyles}
      img:is([data-bd-deferred-src], [data-bd-deferred-srcset]):not([src]):not([srcset]) {
        font-size: 0 !important;
        color: transparent !important;
      }
      html { background-color: transparent !important; }
      ${this.readingMode === 'page'
        ? 'body { background-color: transparent !important; }'
        : 'html[data-bd-has-wallpaper="true"] body { background-color: transparent !important; }'}
      body {
        padding-top: ${scrollTopPad} !important;
        padding-bottom: ${vPad}px !important;
        padding-left: ${this.readingMode === 'page' ? 0 : this.paragraph.horizontalPadding}px !important;
        padding-right: ${this.readingMode === 'page' ? 0 : this.paragraph.horizontalPadding}px !important;
      }
      .bookdock-end-of-book {
        display: flex !important;
        flex-direction: column !important;
        align-items: center !important;
        box-sizing: border-box !important;
        margin: 24px auto 16px !important;
        padding: 12px 16px 8px !important;
        max-width: 420px !important;
        width: 100% !important;
        text-align: center !important;
        color: inherit !important;
        user-select: none !important;
        -webkit-user-select: none !important;
        text-indent: 0 !important;
      }
      .bookdock-end-of-book-mount {
        display: flow-root !important;
      }
      .bookdock-end-of-book-mount[data-reading-mode="page"] .bookdock-end-of-book {
        min-height: calc(100vh - ${Math.max(96, vPad * 2 + 48)}px) !important;
        margin: 0 auto !important;
        padding: 12px 16px 7vh !important;
        justify-content: center !important;
      }
      .bookdock-end-of-book-mount[data-reading-mode="scroll"] .bookdock-end-of-book {
        margin: 56px auto 24px !important;
        padding: 8px 16px 24px !important;
      }
      .bookdock-eob-divider {
        display: none !important;
      }
      .bookdock-end-of-book-mount[data-reading-mode="scroll"] .bookdock-eob-divider {
        display: block !important;
        width: 44px !important;
        height: 1px !important;
        margin: 0 auto 28px !important;
        background: var(--bd-eob-divider) !important;
      }
      .bookdock-end-of-book-mount:has(> .bookdock-end-of-book) {
        break-before: column !important;
        -webkit-column-break-before: always !important;
        break-inside: avoid-column !important;
        -webkit-column-break-inside: avoid !important;
      }
      .bookdock-end-of-book,
      .bookdock-end-of-book * {
        box-sizing: border-box !important;
        text-indent: 0 !important;
        margin: 0;
        padding: 0;
      }
      .bookdock-eob-title {
        font-family: "Songti SC", "Source Han Serif SC", "Noto Serif CJK SC", "SimSun", "STSong", serif !important;
        font-size: 30px !important;
        font-weight: 600 !important;
        letter-spacing: 0.12em !important;
        margin: 0 0 6px !important;
        line-height: 1.2 !important;
        text-align: center !important;
      }
      .bookdock-eob-booktitle {
        font-size: 13px !important;
        opacity: 0.45 !important;
        margin: 0 auto 20px !important;
        white-space: nowrap !important;
        overflow: hidden !important;
        text-overflow: ellipsis !important;
        max-width: 85% !important;
        text-align: center !important;
        letter-spacing: 0.04em !important;
        font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "PingFang SC", sans-serif !important;
      }
      .bookdock-eob-badge-wrap {
        display: flex !important;
        flex-direction: column !important;
        align-items: center !important;
        margin-bottom: 24px !important;
      }
      .bookdock-eob-circle {
        width: 76px !important;
        height: 76px !important;
        border-radius: 50% !important;
        display: flex !important;
        flex-direction: column !important;
        align-items: center !important;
        justify-content: center !important;
      }
      .bookdock-eob-circle-finished {
        background: linear-gradient(145deg, #2563eb 0%, #1d4ed8 100%) !important;
        box-shadow: 0 8px 24px -2px rgba(37, 99, 235, 0.4), inset 0 1px 1px rgba(255, 255, 255, 0.3) !important;
        color: #ffffff !important;
        border: none !important;
      }
      .bookdock-eob-circle-sub {
        font-size: 11px !important;
        font-weight: 500 !important;
        letter-spacing: 0.05em !important;
        opacity: 0.9 !important;
        margin-bottom: 2px !important;
      }
      .bookdock-eob-circle-main {
        font-size: 22px !important;
        font-weight: 800 !important;
        line-height: 1 !important;
        letter-spacing: -0.01em !important;
      }
      .bookdock-eob-badge-label {
        margin-top: 10px !important;
        font-size: 12px !important;
        color: var(--bd-eob-badge-label) !important;
        font-weight: 500 !important;
        letter-spacing: 0.05em !important;
      }
      .bookdock-eob-card {
        width: 100% !important;
        border-radius: 16px !important;
        border: 1px solid var(--bd-eob-card-border) !important;
        background: var(--bd-eob-card-bg) !important;
        padding: 16px 16px !important;
        margin: 0 0 16px !important;
        text-align: center !important;
      }
      .bookdock-eob-card.has-start-date {
        padding: 16px 16px 13px !important;
      }
      .bookdock-eob-grid-three {
        display: grid !important;
        grid-template-columns: repeat(3, 1fr) !important;
        gap: 6px !important;
        align-items: flex-start !important;
        margin: 0 !important;
        padding: 0 !important;
      }
      .bookdock-eob-col {
        display: flex !important;
        flex-direction: column !important;
        align-items: center !important;
        text-align: center !important;
        margin: 0 !important;
        padding: 6px 4px !important;
        border: none !important;
        border-radius: 10px !important;
        background: transparent !important;
        color: inherit !important;
        font: inherit !important;
        transition: background 0.15s !important;
      }
      .bookdock-eob-col:disabled {
        cursor: default !important;
      }
      .bookdock-eob-col-interactive {
        cursor: pointer !important;
      }
      .bookdock-eob-col-interactive:hover {
        background: var(--bd-eob-col-hover) !important;
      }
      .bookdock-eob-placeholder {
        opacity: 0.45 !important;
      }
      .bookdock-eob-label {
        font-size: 12px !important;
        line-height: 1.2 !important;
        opacity: 0.5 !important;
        font-weight: 500 !important;
        margin: 0 0 6px !important;
        padding: 0 !important;
        letter-spacing: 0.02em !important;
        font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "PingFang SC", sans-serif !important;
      }
      .bookdock-eob-val {
        display: flex !important;
        align-items: baseline !important;
        justify-content: center !important;
        line-height: 1 !important;
        margin: 0 !important;
        padding: 0 !important;
        font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", "Segoe UI", Roboto, sans-serif !important;
      }
      .bookdock-eob-num {
        font-size: 26px !important;
        font-weight: 700 !important;
        letter-spacing: -0.02em !important;
        font-variant-numeric: tabular-nums !important;
        line-height: 1 !important;
        margin: 0 !important;
        padding: 0 !important;
      }
      .bookdock-eob-unit {
        font-size: 13px !important;
        font-weight: 500 !important;
        opacity: 0.55 !important;
        margin: 0 0 0 2px !important;
        padding: 0 !important;
        line-height: 1 !important;
      }
      .bookdock-eob-start-date {
        margin: 10px 0 0 !important;
        padding: 0 !important;
        line-height: 1.2 !important;
        font-size: 11px !important;
        opacity: 0.45 !important;
        text-align: center !important;
        letter-spacing: 0.02em !important;
        font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "PingFang SC", sans-serif !important;
      }
      .bookdock-eob-actions {
        display: flex !important;
        flex-direction: column !important;
        align-items: center !important;
        gap: 10px !important;
        width: 100% !important;
      }
      .bookdock-eob-btn-primary {
        width: 100% !important;
        max-width: 320px !important;
        height: 48px !important;
        border-radius: 9999px !important;
        background: var(--bd-eob-btn-bg) !important;
        color: var(--bd-eob-btn-fg) !important;
        font-size: 15px !important;
        font-weight: 600 !important;
        letter-spacing: 0.04em !important;
        border: none !important;
        cursor: pointer !important;
        display: flex !important;
        align-items: center !important;
        justify-content: center !important;
        box-shadow: var(--bd-eob-btn-shadow) !important;
        transition: opacity 0.15s, transform 0.1s, box-shadow 0.15s !important;
        font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "PingFang SC", sans-serif !important;
        margin: 0 auto !important;
      }
      .bookdock-eob-btn-primary:hover {
        opacity: 0.94 !important;
        transform: scale(1.01) !important;
        box-shadow: var(--bd-eob-btn-hover-shadow) !important;
      }
      .bookdock-eob-btn-primary:active {
        transform: scale(0.985) !important;
      }
      .bookdock-eob-btn-primary:disabled {
        opacity: 0.65 !important;
        cursor: not-allowed !important;
      }
      @keyframes bookdock-spin {
        from { transform: rotate(0deg); }
        to { transform: rotate(360deg); }
      }
      .bookdock-eob-spinner {
        animation: bookdock-spin 0.8s linear infinite !important;
        margin-right: 8px !important;
        flex-shrink: 0 !important;
      }
      .bookdock-eob-review-wrap {
        display: flex !important;
        flex-direction: column !important;
        align-items: center !important;
        gap: 8px !important;
        width: 100% !important;
      }
      .bookdock-eob-review-meta {
        display: flex !important;
        flex-direction: column !important;
        align-items: center !important;
        gap: 4px !important;
        margin-bottom: 2px !important;
      }
      .bookdock-eob-stars-row {
        display: flex !important;
        align-items: center !important;
        gap: 6px !important;
      }
      .bookdock-eob-stars {
        display: inline-flex !important;
        align-items: center !important;
        gap: 2.5px !important;
        line-height: 1 !important;
      }
      .bookdock-eob-star {
        width: 15px !important;
        height: 15px !important;
        min-width: 15px !important;
        max-width: 15px !important;
        flex-shrink: 0 !important;
        display: block !important;
      }
      .bookdock-eob-rating-num {
        font-size: 13px !important;
        font-weight: 600 !important;
        opacity: 0.8 !important;
      }
      .bookdock-eob-review-preview-title {
        font-size: 12px !important;
        opacity: 0.55 !important;
        max-width: 280px !important;
        overflow: hidden !important;
        text-overflow: ellipsis !important;
        white-space: nowrap !important;
      }
      .bookdock-eob-btn-secondary {
        width: 100% !important;
        max-width: 320px !important;
        height: 44px !important;
        border-radius: 9999px !important;
        background: var(--bd-eob-sec-bg) !important;
        color: inherit !important;
        border: 1px solid var(--bd-eob-sec-border) !important;
        font-size: 14px !important;
        font-weight: 500 !important;
        cursor: pointer !important;
        display: flex !important;
        align-items: center !important;
        justify-content: center !important;
        gap: 6px !important;
        transition: background 0.15s, border-color 0.15s !important;
      }
      .bookdock-eob-btn-secondary:hover {
        background: var(--bd-eob-sec-hover-bg) !important;
      }
    `
    this.appStyleSheet = css
    this.fontStyleSheet = fontCss
    this.view.renderer.setStyles(css)
    this.syncRepairedStyles()
    for (const content of this.view.renderer.getContents?.() ?? []) {
      this.ensureDocumentStyles(content.doc)
    }
    if (this.endOfBookMountEl) {
      this.endOfBookMountEl.dataset.readingMode = this.readingMode
    }
  }

  private fontWaitTimeoutMs(css = this.fontStyleSheet): number {
    if (!css) return 400
    const hasRemoteUrl = /https?:\/\//i.test(css) || css.includes('@import')
    if (!hasRemoteUrl) return 1500
    const origin = typeof window !== 'undefined' ? window.location.origin : ''
    const urls = Array.from(css.matchAll(/url\(\s*["']?([^"')]+)["']?\s*\)/gi), (m) => m[1])
    const allSameOrigin = urls.length > 0 && urls.every((url) =>
      url.startsWith('blob:') || url.startsWith('data:') || url.startsWith('/') || (origin && url.startsWith(origin)),
    )
    return allSameOrigin ? 800 : 400
  }

  private async prepareVisibleContents(prepared?: { doc: Document; fontCss: string }) {
    while (!this.destroyed) {
      if (this.shouldForceBookdockFont() && this.fontReadyWaiter) {
        await this.fontReadyWaiter(this.startupAbort.signal)
        if (this.destroyed) return
      }
      const contents = this.view?.renderer?.getContents?.() ?? []
      for (const content of contents) {
        if (!this.ensureDocumentStyles(content.doc)) throw new Error('Reader styles are not ready')
      }
      if (this.view?.isFixedLayout) return
      const doc = contents.find((content: { index: number }) => content.index === this.currentSectionIndex)?.doc as Document | undefined
      if (!doc) throw new Error('Reader chapter is not ready')
      if (doc === prepared?.doc && this.fontStyleSheet === prepared.fontCss) return prepared
      const snapshot = { doc, fontCss: this.fontStyleSheet }
      // When book typography remains authoritative, a slow or device-specific
      // book font must not be reported as a failed Bookdock font.
      if (!this.shouldForceBookdockFont()) return snapshot
      await waitForReaderFonts(doc, this.startupAbort.signal, this.container?.getBoundingClientRect(), this.fontWaitTimeoutMs())
      if (this.destroyed) return
      // Font loading can finish after this bounded startup wait; the browser
      // applies the loaded face automatically, so keep the fallback silent.
      await new Promise<void>((resolve) => requestAnimationFrame(() => resolve()))
      prepared = snapshot
    }
  }

  /** Whether the document carries the reader stylesheet. The marker is read
   *  from the computed style; documents without a browsing context (detached
   *  or test documents) are checked through the sheet content instead. */
  private documentHasAppStyles(doc: Document | null | undefined): boolean {
    if (!doc?.documentElement) return false
    try {
      const value = doc.defaultView?.getComputedStyle(doc.documentElement).getPropertyValue(APP_STYLE_MARKER)
      if (doc.defaultView) return value?.trim() === '1'
    } catch {
      if (doc.defaultView) return false
    }
    // Documents without a browsing context cannot be inspected through
    // getComputedStyle; the marker in the sheet itself is enough there.
    for (const style of Array.from(doc.querySelectorAll('style'))) {
      if (style.textContent?.includes(APP_STYLE_MARKER)) return true
    }
    return false
  }

  /** Make sure the section document carries the reader stylesheet. The
   *  paginator injects it into every section it keeps in its style map; a
   *  section whose load was superseded is not in that map, so the sheet is
   *  injected here instead. Returns whether the document is styled. */
  private ensureDocumentStyles(doc: Document | null | undefined): boolean {
    if (!doc) return true
    // Fixed-layout books are styled through their own renderer path; the
    // reflowable sheet must not be injected into them.
    if (this.view?.isFixedLayout) return true
    if (this.fontStyleSheet) {
      const fontStyle = this.fontStyles.get(doc)
      if (!fontStyle || fontStyle.textContent !== this.fontStyleSheet) {
        fontStyle?.remove()
        const next = this.createFontStyleElement(doc, this.fontStyleSheet)
        this.fontStyles.set(doc, next)
        doc.head?.prepend(next)
      }
    } else {
      this.fontStyles.get(doc)?.remove()
      this.fontStyles.delete(doc)
    }
    this.ensureUserStyleSheets(doc)
    if (this.documentHasAppStyles(doc)) return true
    if (!this.appStyleSheet) return false
    let el = this.repairedStyles.get(doc)
    if (!el) {
      el = doc.createElement('style')
      el.dataset.bdAppStyle = 'repaired'
      doc.head?.appendChild(el)
      this.repairedStyles.set(doc, el)
    }
    if (el.textContent !== this.appStyleSheet) el.textContent = this.appStyleSheet
    this.ensureUserStyleSheets(doc)
    return this.documentHasAppStyles(doc)
  }

  /** Keep the repaired sheets in sync with the current settings. */
  private syncRepairedStyles() {
    if (this.repairedStyles.size === 0) return
    for (const [doc, el] of this.repairedStyles) {
      if (!doc.isConnected) {
        this.repairedStyles.delete(doc)
        continue
      }
      if (el.textContent !== this.appStyleSheet) el.textContent = this.appStyleSheet
    }
  }

  private emit<K extends keyof RendererEvents>(type: K, data?: Parameters<RendererEvents[K]>[0]) {
    if (type === 'readingSettingsChanged') {
      this.refreshSelectionPosition()
    }
    this.listeners
      .filter((l) => l.type === type)
      .forEach((l) => l.fn(data))
  }
}
