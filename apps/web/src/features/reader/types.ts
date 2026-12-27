import type { HighlightRuleDef, MarginalField, ReaderSearchError } from '@bookdock/shared'
import type { ThemeAssetResolver } from '../../lib/theme-css-guard'
import type { EpubChapterMetrics } from '../../reader-core/epub-chapter-metrics'
import type { ReplacementCountInputRule, TextReplacementRule } from './lib/text-replacements'
import type { MediaOverlayCue } from './lib/media-overlay'

export interface ReaderLocation {
  cfi: string
  revisionId?: string
  /** Raw EPUB CFI for the live visible range; unlike cfi, this is not rewritten to a scroll fraction */
  contentCfi?: string
  percent: number
  /** Book-wide viewport-start position 0-1 from the engine, for seek and read-interval tracking */
  fraction?: number
  chapter?: string
  /** Stable TOC target used to disambiguate duplicate chapter labels. */
  chapterHref?: string
  chapterIndex?: number
  /** Position within the current chapter 0-1, when the engine exposes one */
  chapterFraction?: number
  /** Chapter number (1-based) within the book, for the progress text */
  page?: number
  total?: number
  /** Page within the current chapter, for chapter-start detection */
  pageInChapter?: number
  /** Viewport screens moved since the previous relocate (1 for a cross-chapter move), for jump-history auto-hide */
  movedScreens?: number
  /** Source of the relocation, including programmatic navigation. */
  source?: 'reader' | 'tts' | 'sync'
  /** Viewport is positioned at the very end of the book */
  atEnd?: boolean
}

/** Rect in main-viewport client coordinates, used to position popups */
export interface PopupRect {
  left: number
  top: number
  width: number
  height: number
}

export interface FootnoteEntry {
  id: number
  href: string
  type: string | null
  hidden: boolean
  view: HTMLElement
  onMount?: () => void
  reference?: { index: number; anchor: Element }
  anchorRect?: PopupRect
  canGoBack: boolean
}

export interface ImageMediaInfo {
  sectionIndex: number
  cfi: string
  src: string
  alt: string
  title: string
  kind: 'image' | 'svg-image'
}

export interface ImageMediaContextInfo extends ImageMediaInfo {
  x: number
  y: number
}

export interface MediaErrorInfo {
  sectionIndex: number
  kind: 'audio' | 'video' | 'object' | 'embed'
  src: string
}

export interface MediaPlayInfo {
  sectionIndex: number
  kind: 'audio' | 'video'
}

export interface SelectionInfo {
  cfiRange: string
  text: string
  /** Captured reader location when the selection is handed to AI. */
  chapterIndex?: number
  chapterTitle?: string
  chapterHref?: string
  /** Visible text immediately before the selection, captured for opt-in AI context. */
  beforeText?: string
  /** Visible paragraph containing the selection, used by AI quick-command templates. */
  paragraphText?: string
  // Selection.toString() keeps block-level line breaks (Range.toString() does
  // not) — preferred over `text` for annotation excerpts and copy so quotes
  // keep their paragraphs
  rawText?: string
  anchor?: string
  rect?: PopupRect
  geometry?: SelectionGeometry
  /** False while the native range is outside the clipped reading viewport. */
  visible?: boolean
  /** Point-patch anchor: character offset of the selection start in the
   * section's text content (same traversal applyReplacements counts). */
  startOffset?: number
  /** Point-patch anchor: current section's manifest href (book.sections[index].id) */
  sectionHref?: string
  /** Point-patch snapshot using the selected text nodes' concatenated content. */
  pointText?: string
  /** Kept for compatibility with callers that need to know the selection shape. */
  singleTextNode?: boolean
  /** When set on instantAnnotation, the selection toolbar stays open so the
   * user can restyle right after auto-marking ("选中即划" mode). */
  keepSelection?: boolean
  /** When set, opening the idea overlay navigates directly into this idea's detail view */
  initialDetailId?: string
  /** Whether the selection represents a note / idea (e.g. opened from badge or notes panel) */
  isIdea?: boolean
}

export interface SelectionGeometry {
  rects: PopupRect[]
  bounds: PopupRect
  columnBounds?: PopupRect
  backward: boolean
  focusX: number
}

export interface TtsSegment {
  id: string
  text: string
  cfi: string
  chapterIndex: number
  mediaOverlay?: {
    sectionIndex: number
    cueIndex: number
    cue: MediaOverlayCue
  }
}

export interface RendererEvents {
  relocated: (e: ReaderLocation) => void
  selected: (e: SelectionInfo | null) => void
  selectionPosition: (e: { cfiRange: string; rect?: PopupRect; geometry?: SelectionGeometry; visible: boolean }) => void
  /** A non-collapsed text selection has started in the reading content. */
  textSelectionStart: () => void
  annotationClicked: (e: { cfiRange: string; rect?: PopupRect }) => void
  imageClicked: (e: ImageMediaInfo) => void
  imageContextMenu: (e: ImageMediaContextInfo) => void
  mediaError: (e: MediaErrorInfo) => void
  mediaPlay: (e: MediaPlayInfo) => void
  instantAnnotation: (e: SelectionInfo) => void
  rendered: () => void
  /**
   * The view is torn down and rebuilt (content replacements, Chinese
   * conversion). The reading area is empty while it is rebuilt, so the host
   * has to cover it again instead of showing the bare frame.
   */
  viewRebuilding: (e: { pending: boolean }) => void
  tocReady: (items: { label: string; href: string; level?: number }[]) => void
  /**
   * Fired after a user-initiated jump (TOC/note/search/progress-drag) actually
   * moved the position, carrying the position being left. Chokepoint for the
   * jump-history back stack — internal navigation (initial open, history
   * back/forward) opts out via `display(target, { internal: true })`.
   */
  jumpConfirmed: (e: { cfi: string }) => void
  /**
   * Chapter-switch loading indicator: fires at navigation start with the
   * destination `target` and `started: true` (pending stays true for consumers
   * that must pause), then emits visible spinner state after the anti-flicker
   * window and again when the latest navigation settles.
   * `target.fraction` is the book-wide landing estimate (section start
   * boundary); chapter-internal position cannot be pre-computed and stays unset.
   */
  navigatePending: (e: { pending: boolean; started?: boolean; target?: { sectionIndex: number; sectionHref?: string; target?: string; fraction?: number; isJump?: boolean; chapterNavigation?: boolean } }) => void
  revisionNavigation: (e: { target?: string; sectionHref?: string; chapterNavigation: boolean; previousRevisionId: string; previousContentHash: string | null }) => void
  revisionChanged: (e: { revisionId: string }) => void
  /** The latest explicit navigation failed after the previous view was kept visible. */
  navigateError: (e: { target?: string; sectionIndex?: number; error: Error }) => void
  /**
   * Middle click-area zone tapped (tap-to-reveal the top/bottom chrome; the
   * click-area setting only governs page turning, so this fires in every mode).
   */
  chromeToggle: () => void
  /** User attempted to navigate past the end of the book (forward click/next at end) */
  atEndReached: () => void
  /** In-document mount node for end-of-book content attached/detached in the final section */
  endOfBookMount: (mountEl: HTMLElement | null) => void
  /**
   * An explicit user navigation is about to happen (TOC click, progress seek,
   * search/bookmark jump, scroll-mode chapter switch) — the reader must close
   * its reading segment so the jump stretch never counts as read coverage.
   */
  userJump: () => void
  /**
   * Point patches (文本替换) that could not be applied to a loaded section —
   * snapshot not found at/around the recorded offset. Emitted per section load;
   * the reader dedupes by patch id.
   */
  replacementInvalid: (e: { ids: string[] }) => void
  /**
   * An annotation whose CFI no longer resolves in the book's spine (or whose
   * text offset overflows the section) — it can never be drawn again.
   */
  annotationOrphaned: (e: { cfiRange: string; type: string }) => void
  footnoteOpen: (e: FootnoteEntry) => void
  footnoteClose: () => void
  ttsInvalidated: () => void
  /** A direct user gesture changed or intends to change the reading position. */
  userInteraction: () => void
  /** A touch gesture that changed the reading position has ended. */
  userInteractionEnd: () => void
  /** A live reader setting changed and may invalidate the current layout. */
  readingSettingsChanged: () => void
}

/** Phase-5 theme font references resolved against the reader's font catalog:
 *  `stacks` replaces each `"bd-font:<id>"` token, `faces` carries the
 *  `@import`/`@font-face` rules that make those faces available. */
export interface ThemeFontSources {
  stacks: Map<string, string>
  faces: Map<string, string>
}

/** Whole-book replacement match count ("N 处"). `status: 'complete'` carries
 * exact counts; `'partial'` means some chapters failed or the scan hit its
 * budget and the counts must not be displayed or cached. `revisionId` is the
 * server content revision the counts were computed against (null for
 * device-local books counted in the browser). */
export interface ReaderReplacementCountResult {
  counts: Record<string, number>
  status: 'complete' | 'partial'
  revisionId: string | null
}

export interface BookReader {
  readonly isFixedLayout: boolean
  /** Position to carry across a renderer replacement for the same book. */
  getCurrentPosition?(): { cfi: string | null; fraction: number | null }
  mount(container: HTMLElement, initialTarget?: string, initialFraction?: number): Promise<void>
  display(target?: string, opts?: { internal?: boolean; showPending?: boolean; bookLink?: boolean }): Promise<void>
  restoreSyncedPosition(cfi: string, fraction?: number, requestedAt?: number): Promise<boolean | 'kept'>
  next(): Promise<void>
  prev(): Promise<void>
  applyReadingMode(mode: ReadingMode): void
  applyShowHeader(enabled: boolean): void
  applyShowFooter(enabled: boolean): void
  applyPageColumns(columns: number): void
  applyColumnGap(gapPercent: number): void
  applyPageAnimation(enabled: boolean): void
  applyReadingTheme(theme: {
    bg: string
    text: string
    primary?: string
    scrolled?: { page: string; outside: string; wallpaper?: string }
    wallpaper?: { url: string; opacity?: number; blur?: number }
  }): void
  /** Phase-2 user content CSS for section documents ('' = none); phase-4 asset refs and phase-5 font refs resolve at this boundary */
  applyUserContentCss(css: string, resolveAsset?: ThemeAssetResolver, fontSources?: ThemeFontSources): void
  /** Phase-2 user UI CSS, outside-rooted subset for the section canvases (host chrome styles via React) */
  applyUserUiOutsideCss(css: string, resolveAsset?: ThemeAssetResolver): void
  /** Phase-3 automatic text-highlight rules ([] = none) */
  applyHighlightRules(rules: HighlightRuleDef[]): void
  applyFont(cfg: FontConfig): void
  applyParagraphStyle(cfg: ParagraphStyle): void
  applyPageWidth(width: number): void
  applyChineseConversion(mode: ChineseConversion): Promise<void>
  applyTextReplacements(rules: TextReplacementRule[]): Promise<void>
  applyContinuousScroll(mode: ContinuousScroll): void
  applyClickSettings(mode: ClickAreaMode): void
  /** While >0, click-to-turn and chrome-toggle are swallowed: the click that
   *  dismisses a floating UI (selection bubble, context menu…) must not also
   *  turn a page or toggle the header. Push/pop in pairs. */
  pushPopupGuard(): void
  popPopupGuard(): void
  closeFootnote(): void
  backFootnote(): void
  applyMarginals(config: MarginalConfig): void
  /** Per-chapter word counts, indexed by chapter (for the chapterWordCount field) */
  setChapterWordCounts(counts: (number | undefined)[]): void
  getEpubChapterMetrics?(signal?: AbortSignal): Promise<EpubChapterMetrics | undefined>
  setChapterMarginals?(remainingTime: string | undefined, wordCount?: number): void
  /**
   * Cumulative byte-fraction boundaries of the book's sections (foliate's own
   * progress model) — the drag preview must derive chapters from these so it
   * matches where the seek actually lands.
   */
  getSectionFractions(): number[] | null
  /** TOC labels resolved by Foliate for each spine section; section and TOC indexes are not interchangeable. */
  getSectionTocLabels?(): string[] | null
  scrollToPercent(percent: number): Promise<void>
  scrollByPages(delta: number, distanceOverride?: number, opts?: { internal?: boolean }): Promise<void>
  /** Returns false when the active reading mode blocks further auto movement. */
  scrollByPixels(delta: number): Promise<boolean>
  isAtEnd(): boolean
  getEndOfBookMount?(): HTMLElement | null
  /** Coordinates smooth auto reading with the paginator's snap boundary state. */
  setAutoReadingActive(active: boolean): void
  /**
   * Search the book. onProgress fires with partial results and the fraction of
   * the book covered so far (throttled), so callers can stream them to the UI.
   */
  search(
    query: string,
    opts?: SearchOptions,
    onProgress?: (results: SearchResult[], progress: number | null, status?: SearchStatus) => void,
  ): Promise<SearchResult[]>
  getSnippet(cfi: string, maxLength?: number): string
  /** Read the visible paragraph at the current reading position. */
  getCurrentParagraphText(maxLength?: number): string
  /** Read one transformed chapter for an explicit AI composer reference. */
  getAiChapterText(chapterIndex: number, signal?: AbortSignal): Promise<string>
  /** Stable fingerprint for the current visible text replacement and conversion settings. */
  /** Fingerprint the content revision and visible text transformations. */
  getAiCorpusVersion(): string
  /**
   * Match counts per pattern rule across the whole book ("N 处" badges).
   * Counts against the original section markup. Server-backed books stream
   * the count from the replacement-count endpoint; device-local books walk
   * their own markup. Only `status: 'complete'` carries displayable counts.
   */
  countReplacementMatches(rules: ReplacementCountInputRule[], signal?: AbortSignal): Promise<ReaderReplacementCountResult>
  /** Server content revision this renderer is pinned to (null for device-local books). */
  serverRevisionId(): string | null
  /** Render highlight/note annotations on the content and keep them in sync */
  setAnnotations(annotations: ReaderAnnotation[]): void
  /** Collapse any in-content text selection (e.g. after a toolbar action) */
  clearSelection(): void
  refreshSelectionPositionNow?(): void
  /** Follow an open toolbar without publishing per-frame selection state. */
  followSelectionScroll?(callback: (deltaY: number, visible: boolean) => void, cfiRange?: string): () => void
  /** Remove all search result highlights from the page */
  clearSearch(): void
  /** Hide (or restore) drawn search highlights without discarding cached matches */
  setSearchHighlightsVisible(visible: boolean): void
  /** Clear the DOM selection without emitting events — keeps React toolbar state */
  deselect(): void
  /** Resolve the live bounding rect of the currently clicked annotation */
  getActiveAnnotationRect?(cfiRange?: string): PopupRect | undefined
  getTtsSegment(startCfi?: string): Promise<TtsSegment | null>
  getMediaOverlayCues(sectionIndex?: number): Promise<MediaOverlayCue[]>
  hasMediaOverlay(): boolean
  getMediaOverlayCueRange(sectionIndex: number, cueIndex: number): Promise<Range | null>
  getMediaOverlaySegment(startCfi?: string): Promise<TtsSegment | null>
  nextMediaOverlaySegment(segment: TtsSegment): Promise<TtsSegment | null>
  previousMediaOverlaySegment(segment: TtsSegment): Promise<TtsSegment | null>
  getMediaOverlayAudio(segment: TtsSegment): Promise<Blob | null>
  getMediaOverlayAudioByHref(audioHref: string): Promise<Blob | null>
  getMediaOverlayAudioUrl(audioHref: string): string | null
  pauseInlineMedia(): void
  setMediaOverlayHighlight(range: Range | null): void
  clearMediaOverlayHighlight(): void
  getTtsChapterStartSegment(): Promise<TtsSegment | null>
  /** Return following segments without moving the foliate TTS cursor or viewport. */
  peekTtsSegments(count?: number): Promise<TtsSegment[]>
  nextTtsSegment(): Promise<TtsSegment | null>
  previousTtsSegment(): Promise<TtsSegment | null>
  revealTtsSegment(segment: TtsSegment): Promise<void>
  highlightTtsSegment(segment: TtsSegment): Promise<void>
  highlightTtsBoundary?(segment: TtsSegment, start: number, length: number, autoNext: boolean): Promise<boolean>
  clearTtsHighlight(): void
  on<K extends keyof RendererEvents>(type: K, fn: RendererEvents[K]): () => void
  destroy(): void
}

export interface ReaderAnnotation {
  cfiRange: string
  type: 'highlight' | 'note'
  color: string
  style?: 'underline' | 'squiggly' | 'highlight'
  note?: string | null
}

export interface SearchOptions {
  scope?: 'book' | 'chapter'
  matchCase?: boolean
  mode?: 'contains' | 'regex'
}

export interface SearchStatus {
  truncated: boolean
  incomplete: boolean
  partial?: boolean
  canceled?: boolean
  offline?: boolean
  error?: ReaderSearchError | 'regex-unavailable'
}

export interface SearchResult {
  cfi: string
  text: string
  index: number
  /** Chapter title the match belongs to, when resolvable */
  chapter?: string
  excerpt?: { pre: string; match: string; post: string }
}

export type NavTab = 'toc' | 'notes' | 'stats' | 'ai'

// Font ids: the system stacks below, builtin CDN ids (fonts.ts), or
// uploaded font ids — the registry resolves any id to a concrete stack
export type FontFamily = string

/**
 * Keep rare CJK and enclosed/symbol characters visible when the selected
 * reading font does not contain them. The first family in a reader stack
 * remains authoritative; these are only consulted for missing glyphs.
 */
export const READER_GLYPH_FALLBACK = '"Microsoft YaHei UI", "Microsoft YaHei", "PingFang SC", "Segoe UI Symbol", "Noto Sans Symbols 2", "Noto Sans Symbols", "Arial Unicode MS"'

export const FONT_OPTIONS: { id: FontFamily; name: string; value: string }[] = [
  { id: 'sans-serif', name: '黑体', value: `"PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", "微软雅黑", "Microsoft YaHei UI", "Noto Sans SC", "Source Han Sans SC", ${READER_GLYPH_FALLBACK}, sans-serif` },
  { id: 'serif', name: '宋体', value: `"Songti SC", "SimSun", "宋体", "STSong", "Noto Serif SC", "Source Han Serif SC", "Source Han Serif", ${READER_GLYPH_FALLBACK}, serif` },
  { id: 'kaiti', name: '楷体', value: `"Kaiti SC", "KaiTi", "楷体", "STKaiti", "KaiTi_GB2312", "BiauKai", ${READER_GLYPH_FALLBACK}, serif` },
  { id: 'fangsong', name: '仿宋', value: `"FangSong", "仿宋", "STFangsong", "FangSong_GB2312", ${READER_GLYPH_FALLBACK}, serif` },
]

export function isRetiredLatinFont(id: string): boolean {
  return id === 'serif-en' || id === 'sans-en' || id === 'literata'
}

export interface FontConfig {
  fontFamily: FontFamily
  /** Pre-resolved CSS font stack (registry lookup happens at the hook boundary,
   *  the renderer never sees font ids); falls back to FONT_OPTIONS[0] when unset */
  fontStack?: string
  /** @font-face / @import snippet injected at the top of the iframe stylesheet */
  fontCss?: string
  size: number
  lineHeight: number
  fontWeight: number
  overrideBookFont: boolean
}

export interface ParagraphStyle {
  paragraphSpacing: number
  chapterTitleAlign: 'start' | 'center' | 'end'
  chapterTitleSize: number
  chapterTitleTopSpacing: number
  chapterTitleBottomSpacing: number
  letterSpacing: number
  indent: number
  verticalPadding: number
  horizontalPadding: number
  textAlignJustify: boolean
  overrideBookLayout: boolean
}

export type ReadingMode = 'scroll' | 'page'

export type IdeaDisplayMode = 'sidebar' | 'modal'

export type AutoReadingMode = 'smooth' | 'timed'

export type ChineseConversion = 'off' | 'simplified' | 'traditional'

export type ContinuousScroll = 'off' | 'snap' | 'seamless'

// Fields available on the header/footer info bar (F4).
export type { MarginalField } from '@bookdock/shared'

// Click-to-turn zone modes (F3): 'none' = no mode selected = disabled.
export type ClickAreaMode = 'standard' | 'fullscreen' | 'swap' | 'none'

export type MarginalConfig = {
  header: [MarginalField, MarginalField, MarginalField]
  footer: [MarginalField, MarginalField, MarginalField]
  /** 0 = auto (.75em of the reading font) */
  fontSize: number
}
