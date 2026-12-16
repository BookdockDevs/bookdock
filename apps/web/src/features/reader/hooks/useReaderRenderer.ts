import { useEffect, useMemo, useRef, useCallback, useState } from 'react'
import type { BookFormat, FontListItem, HighlightRuleDef } from '@bookdock/shared'
import type { ReaderBookProvider } from '../content/book-provider'
import type { readReaderShortcuts } from '../lib/reader-shortcuts'

import { selectEffectiveCustomTheme, selectEffectiveReadingCss, selectEffectiveReadingTheme, useUiStore } from '@/stores/ui.store'
import { useAuthStore } from '@/stores/auth.store'
import { useFonts } from '@/api/hooks/useFonts'
import { useInstanceInfo } from '@/features/auth/hooks'
import { useDeviceFontStore } from '@/features/device-fonts/store'
import { useDeviceFontUrls } from '@/features/device-fonts/urls'
import { useThemeAssetUrls } from '@/features/reading-theme/asset-urls'
import { themeFontSources } from '@/features/reading-theme/font-refs'
import { collectThemeFontRefs, validateUiCss } from '@/lib/theme-css-guard'
import { notify } from '@/lib/notifications'
import { FoliateReader } from '../renderers/FoliateReader'
import { buildFontOptions, isRetiredLatinFont, resolveDualFont, useFontLoaderStore } from '../fonts'
import type { BookReader, ClickAreaMode, MarginalField, RendererEvents } from '../types'
import type { BookDeviceFontSelection } from '../lib/book-device-fonts'
import type { EffectiveReadingSettings } from '../lib/view-settings'

interface UseReaderRendererOptions {
  shortcuts?: () => ReturnType<typeof readReaderShortcuts>
  bookProvider?: ReaderBookProvider
  resolvedFonts?: FontListItem[]
  getOpeningFonts?: (signal: AbortSignal) => Promise<FontListItem[] | undefined>
  nonBlockingFonts?: boolean
  ready?: boolean
  url: string
  mountGeneration?: number
  bookId?: string
  format?: BookFormat
  /** Known file size from the book-detail response; lets the zip fallback
   *  path pick its load strategy without a HEAD probe. */
  bookSize?: number
  initialCfi?: string
  /** Fallback start position (0-1): used when no CFI was saved (stale after
   *  a re-TOC) and when the saved CFI fails to resolve (renderer falls back
   *  to fraction navigation instead of leaving the view at the book start). */
  initialFraction?: number
  /** Fully merged per-book values for every font/layout/display field. When
   *  omitted, the global store values are used. */
  settings?: EffectiveReadingSettings
  /** The book's own synced font ids (unmerged) — they shadow the global chain
   *  but lose to the book's device picks. */
  bookFonts?: { fontFamily?: string; cjkFontFamily?: string }
  /** This device's per-book font picks; they shadow everything else. */
  bookDeviceFonts?: BookDeviceFontSelection
  /** Validated phase-2 user CSS (content for section docs, outside-rooted UI
   *  subset for section canvases); the host chrome sheet stays in Reader. */
  userCss?: { content: string; ui: string }
  /** Phase-3 automatic text-highlight rules ([] = none) */
  highlightRules?: HighlightRuleDef[]
  /** Per-chapter word counts, indexed by chapter (info-bar word count field) */
  chapterWordCounts?: (number | undefined)[]
  /** Returns a user navigation target queued before the renderer became visible. */
  onReady?: () => string | undefined
  onRelocated?: (e: Parameters<RendererEvents['relocated']>[0]) => void
  onSelected?: (e: Parameters<RendererEvents['selected']>[0]) => void
  onSelectionPosition?: (e: Parameters<RendererEvents['selectionPosition']>[0]) => void
  onTextSelectionStart?: () => void
  onAnnotationClicked?: (e: Parameters<RendererEvents['annotationClicked']>[0]) => void
  onImageClicked?: (e: Parameters<RendererEvents['imageClicked']>[0]) => void
  onImageContextMenu?: (e: Parameters<RendererEvents['imageContextMenu']>[0]) => void
  onMediaError?: (e: Parameters<RendererEvents['mediaError']>[0]) => void
  onMediaPlay?: (e: Parameters<RendererEvents['mediaPlay']>[0]) => void
  onInstantAnnotation?: (e: Parameters<RendererEvents['instantAnnotation']>[0]) => void
  onRendered?: (url: string) => void
  /** The view is torn down and rebuilt; the host must cover the reading area. */
  onViewRebuilding?: (pending: boolean) => void
  onError?: (err: Error) => void
  onTocReady?: (items: { label: string; href: string; level?: number }[]) => void
  onJumpConfirmed?: (e: { cfi: string }) => void
  onNavigatePending?: (e: Parameters<RendererEvents['navigatePending']>[0]) => void
  onRevisionNavigation?: (e: Parameters<RendererEvents['revisionNavigation']>[0]) => void
  onRevisionChanged?: (e: Parameters<RendererEvents['revisionChanged']>[0]) => void
  onNavigateError?: (e: Parameters<RendererEvents['navigateError']>[0]) => void
  onChromeToggle?: () => void
  onUserJump?: () => void
  onReplacementInvalid?: (e: Parameters<RendererEvents['replacementInvalid']>[0]) => void
  onAnnotationOrphaned?: (e: Parameters<RendererEvents['annotationOrphaned']>[0]) => void
  onFootnoteOpen?: (e: Parameters<RendererEvents['footnoteOpen']>[0]) => void
  onFootnoteClose?: () => void
  onAtEndReached?: () => void
  onEndOfBookMount?: (mountEl: HTMLElement | null) => void
}

interface RendererMount {
  renderer: BookReader
  host: HTMLDivElement
  bookId: string | undefined
  url: string
  mountGeneration: number
  dispose: () => void
}

function withWallpaper(
  scrolled: { page: string; outside: string } | undefined,
  pageBg: string,
  wallpaperUrl: string | undefined,
): { page: string; outside: string; wallpaper?: string } | undefined {
  return wallpaperUrl ? { ...(scrolled ?? { page: pageBg, outside: pageBg }), wallpaper: wallpaperUrl } : scrolled
}

export function useReaderRenderer({
  shortcuts,
  bookProvider,
  resolvedFonts,
  getOpeningFonts,
  nonBlockingFonts = false,
  ready = true,
  url,
  mountGeneration = 0,
  bookId,
  format,
  bookSize,
  initialCfi,
  initialFraction,
  settings,
  bookFonts,
  bookDeviceFonts,
  userCss,
  highlightRules,
  chapterWordCounts,
  onReady,
  onRelocated,
  onSelected,
  onSelectionPosition,
  onTextSelectionStart,
  onAnnotationClicked,
  onImageClicked,
  onImageContextMenu,
  onMediaError,
  onMediaPlay,
  onInstantAnnotation,
  onRendered,
  onViewRebuilding,
  onError,
  onTocReady,
  onJumpConfirmed,
  onNavigatePending,
  onRevisionNavigation,
  onRevisionChanged,
  onNavigateError,
  onChromeToggle,
  onUserJump,
  onReplacementInvalid,
  onAnnotationOrphaned,
  onFootnoteOpen,
  onFootnoteClose,
  onAtEndReached,
  onEndOfBookMount,
}: UseReaderRendererOptions) {
  const containerRef = useRef<HTMLDivElement>(null)
  const rendererRef = useRef<BookReader | null>(null)
  const activeMountRef = useRef<RendererMount | null>(null)
  const desiredUrlRef = useRef(url)
  const desiredBookIdRef = useRef(bookId)
  const desiredMountGenerationRef = useRef(mountGeneration)
  desiredUrlRef.current = url
  desiredBookIdRef.current = bookId
  desiredMountGenerationRef.current = mountGeneration
  const [renderer, setRenderer] = useState<BookReader | null>(null)
  const remountPositionRef = useRef<{ key: string; cfi: string | null; fraction: number | null } | null>(null)

  const storeFontFamily = useUiStore((s) => s.fontFamily)
  const storeCjkFontFamily = useUiStore((s) => s.cjkFontFamily)
  const fontPreferences = useUiStore((s) => s.fontPreferences)
  const fontOrder = useUiStore((s) => s.fontOrder)
  const storeFontSize = useUiStore((s) => s.fontSize)
  const storeCleanReading = useUiStore((s) => s.cleanReading)
  const storeFontWeight = useUiStore((s) => s.fontWeight)
  const storeLineHeight = useUiStore((s) => s.lineHeight)
  const storeParagraphSpacing = useUiStore((s) => s.paragraphSpacing)
  const storeChapterTitleAlign = useUiStore((s) => s.chapterTitleAlign)
  const storeChapterTitleSize = useUiStore((s) => s.chapterTitleSize)
  const storeChapterTitleTopSpacing = useUiStore((s) => s.chapterTitleTopSpacing)
  const storeChapterTitleBottomSpacing = useUiStore((s) => s.chapterTitleBottomSpacing)
  const storeLetterSpacing = useUiStore((s) => s.letterSpacing)
  const storeIndent = useUiStore((s) => s.indent)
  const storePageWidth = useUiStore((s) => s.pageWidth)
  const storeVerticalPadding = useUiStore((s) => s.verticalPadding)
  const storeHorizontalPadding = useUiStore((s) => s.horizontalPadding)
  const storeTextAlignJustify = useUiStore((s) => s.textAlignJustify)
  const storeOverrideBookFont = useUiStore((s) => s.overrideBookFont)
  const storeOverrideBookLayout = useUiStore((s) => s.overrideBookLayout)
  const storeReadingMode = useUiStore((s) => s.readingMode)
  const storePageColumns = useUiStore((s) => s.pageColumns)
  const storeColumnGap = useUiStore((s) => s.columnGap)
  const storeChineseConversion = useUiStore((s) => s.chineseConversion)
  const storeContinuousScroll = useUiStore((s) => s.continuousScroll)
  const storePageAnimation = useUiStore((s) => s.pageAnimation)
  const storeShowHeader = useUiStore((s) => s.showHeader)
  const storeShowFooter = useUiStore((s) => s.showFooter)
  const clickAreaMode = useUiStore((s) => s.clickAreaMode)
  const storeHeaderLeft = useUiStore((s) => s.headerLeft)
  const storeHeaderCenter = useUiStore((s) => s.headerCenter)
  const storeHeaderRight = useUiStore((s) => s.headerRight)
  const storeFooterLeft = useUiStore((s) => s.footerLeft)
  const storeFooterCenter = useUiStore((s) => s.footerCenter)
  const storeFooterRight = useUiStore((s) => s.footerRight)
  const storeMarginalFontSize = useUiStore((s) => s.marginalFontSize)

  // The merged per-book settings shadow the global store for every font,
  // layout and display field; the store reads remain the fallback for callers
  // that do not pass settings.
  const fontSize = settings?.fontSize ?? storeFontSize
  const cleanReading = settings?.cleanReading ?? storeCleanReading
  const fontWeight = settings?.fontWeight ?? storeFontWeight
  const lineHeight = settings?.lineHeight ?? storeLineHeight
  const paragraphSpacing = settings?.paragraphSpacing ?? storeParagraphSpacing
  const chapterTitleAlign = settings?.chapterTitleAlign ?? storeChapterTitleAlign
  const chapterTitleSize = settings?.chapterTitleSize ?? storeChapterTitleSize
  const chapterTitleTopSpacing = settings?.chapterTitleTopSpacing ?? storeChapterTitleTopSpacing
  const chapterTitleBottomSpacing = settings?.chapterTitleBottomSpacing ?? storeChapterTitleBottomSpacing
  const letterSpacing = settings?.letterSpacing ?? storeLetterSpacing
  const indent = settings?.indent ?? storeIndent
  const pageWidth = settings?.pageWidth ?? storePageWidth
  const verticalPadding = settings?.verticalPadding ?? storeVerticalPadding
  const horizontalPadding = settings?.horizontalPadding ?? storeHorizontalPadding
  const textAlignJustify = settings?.textAlignJustify ?? storeTextAlignJustify
  const overrideBookFont = settings?.overrideBookFont ?? storeOverrideBookFont
  const overrideBookLayout = settings?.overrideBookLayout ?? storeOverrideBookLayout
  const readingMode = settings?.readingMode ?? storeReadingMode
  const pageColumns = settings?.pageColumns ?? storePageColumns
  const columnGap = settings?.columnGap ?? storeColumnGap
  const chineseConversion = settings?.chineseConversion ?? storeChineseConversion
  const continuousScroll = settings?.continuousScroll ?? storeContinuousScroll
  const pageAnimation = settings?.pageAnimation ?? storePageAnimation
  const showHeader = settings?.showHeader ?? storeShowHeader
  const showFooter = settings?.showFooter ?? storeShowFooter
  const headerLeft = settings?.headerLeft ?? storeHeaderLeft
  const headerCenter = settings?.headerCenter ?? storeHeaderCenter
  const headerRight = settings?.headerRight ?? storeHeaderRight
  const footerLeft = settings?.footerLeft ?? storeFooterLeft
  const footerCenter = settings?.footerCenter ?? storeFooterCenter
  const footerRight = settings?.footerRight ?? storeFooterRight
  const marginalFontSize = settings?.marginalFontSize ?? storeMarginalFontSize

  // Registry resolution lives at this boundary: the renderer only ever
  // receives a concrete stack + optional @font-face/@import css. While the
  // fonts query is still loading an uploaded id resolves to the system
  // fallback; fontCss changing re-triggers the applyFont effect below.
  const fontsQuery = useFonts(resolvedFonts === undefined, getOpeningFonts)
  const { isError: fontsError } = fontsQuery
  const fontsData = resolvedFonts === undefined
    ? fontsQuery.data ?? (nonBlockingFonts || fontsError ? { data: [] } : undefined)
    : { data: resolvedFonts }
  useEffect(() => {
    if (resolvedFonts === undefined && fontsError) {
      notify.warning({ key: 'reader.fontServiceUnavailable' }, { dedupeKey: 'reader-font-service' })
    }
  }, [resolvedFonts, fontsError])
  // Device fonts load independently of the server font list, login state and
  // library source; the catalog must be ready before the resolution below.
  const deviceFontStatus = useDeviceFontStore((s) => s.status)
  const deviceFonts = useDeviceFontStore((s) => s.fonts)
  const devicePreferences = useDeviceFontStore((s) => s.preferences)
  const deviceOrder = useDeviceFontStore((s) => s.order)
  const deviceSelection = useDeviceFontStore((s) => s.selection)
  useEffect(() => {
    void useDeviceFontStore.getState().ensureLoaded()
  }, [])
  const deviceCatalog = useMemo(
    () => ({ fonts: deviceFonts, preferences: devicePreferences, order: deviceOrder }),
    [deviceFonts, devicePreferences, deviceOrder],
  )
  // Same builtin-download policy as the settings page: a gated member whose
  // synced selection references a never-fetched builtin falls back instead of
  // triggering an upstream fetch
  const serviceAccount = useAuthStore((s) => s.user)
  const { data: instanceInfo } = useInstanceInfo()
  const builtinDownloadsAllowed = serviceAccount?.role === 'owner' || instanceInfo?.data.allowUserResourceUpload !== false
  const preparedUrlRef = useRef('')
  if (!url || !ready) {
    preparedUrlRef.current = ''
  } else if (fontsData) {
    preparedUrlRef.current = url
  }
  // Preparation can dip back to "unknown" on a live book: signing in moves both
  // the font catalog and the replacement rule set from the device vault to the
  // account, so each reads as unresolved for a beat. A mounted book must not be
  // torn down for that — the pending queries land in the engine that is already
  // on screen (applyFont / applyTextReplacements), instead of reloading the
  // book in place. So: mount when prepared, and stay mounted while mounted.
  const liveMount = activeMountRef.current
  const mountedHere = Boolean(liveMount) && liveMount!.bookId === bookId
    && liveMount!.url === url && liveMount!.mountGeneration === mountGeneration
  const canMount = Boolean(url) && ((ready && preparedUrlRef.current === url) || mountedHere)
  const fontLoadedIds = useFontLoaderStore((s) => s.loadedIds)
  const fontLoadingIds = useFontLoaderStore((s) => s.loadingIds)
  const fontLatinIds = useFontLoaderStore((s) => s.latinIds)
  // Font chain: the book's device pick shadows its synced id, which shadows
  // the global device pick, which shadows the synced account id. A candidate
  // this device cannot resolve (font deleted/disabled) falls through instead
  // of blanking the reading font; nothing is written back for book layers.
  // Phase-5: the effective content CSS may reference device fonts too. They
  // hold their own leases (a missing theme reference must never clear the
  // reading-font selection) and are released when the reference disappears.
  const contentFontRefs = useMemo(() => collectThemeFontRefs(userCss?.content ?? ''), [userCss?.content])
  // `fontsData` is folded together every render (it carries the optional
  // resolved-list override), so the catalog list is memoized on its own
  // sources: the options below feed two further memos and a fresh array each
  // render would replay the content stylesheet on every render.
  const fontCatalog = useMemo(() => resolvedFonts ?? fontsQuery.data?.data ?? [], [resolvedFonts, fontsQuery.data])
  const fontOptions = useMemo(
    () => buildFontOptions(fontCatalog, { loadedIds: fontLoadedIds, loadingIds: fontLoadingIds, latinIds: fontLatinIds },
      fontPreferences, fontOrder, deviceCatalog, builtinDownloadsAllowed),
    [fontCatalog, fontLoadedIds, fontLoadingIds, fontLatinIds, fontPreferences, fontOrder, deviceCatalog, builtinDownloadsAllowed],
  )
  const availableFontIds = useMemo(
    () => new Set(fontOptions.filter((option) => option.enabled).map((option) => option.id)),
    [fontOptions],
  )
  // Device fonts whose bytes no longer resolve yield to the next layer for the
  // rest of this reader session. The ids accumulate (a skipped pick drops out
  // of the URL probe, so a replacing set would re-admit it and oscillate);
  // stored per-book picks are never written back, they just stop occupying
  // the top slot while their bytes are gone.
  const [unresolvableFontIds, setUnresolvableFontIds] = useState<ReadonlySet<string>>(() => new Set())
  const pickAvailableFont = (...candidates: Array<string | null | undefined>): string =>
    candidates.find((id): id is string => !!id && (availableFontIds.has(id) || isRetiredLatinFont(id)) && !unresolvableFontIds.has(id))
      ?? candidates.find((id): id is string => !!id) ?? 'sans-serif'
  const effectiveFontFamily = pickAvailableFont(bookDeviceFonts?.primary, bookFonts?.fontFamily, deviceSelection.primary, storeFontFamily)
  const effectiveCjkFontFamily = pickAvailableFont(bookDeviceFonts?.cjk, bookFonts?.cjkFontFamily, deviceSelection.cjk, storeCjkFontFamily)
  const resolvedFont = resolveDualFont(effectiveFontFamily, effectiveCjkFontFamily, fontsData?.data ?? [], fontPreferences, fontOrder, deviceCatalog, {}, builtinDownloadsAllowed)
  const selectedDeviceIds = useMemo(
    () => [...new Set([resolvedFont.primary.device?.id, resolvedFont.companion.device?.id].filter((id): id is string => Boolean(id)))],
    [resolvedFont],
  )
  const availableDeviceFontIds = useMemo(
    () => new Set(deviceCatalog.fonts.map((font) => font.id)),
    [deviceCatalog.fonts],
  )
  const { urls: deviceFontUrls, missing: missingDeviceFonts } = useDeviceFontUrls(selectedDeviceIds, {
    retainRecent: 4,
    availableIds: availableDeviceFontIds,
  })

  const themeDeviceFontIds = useMemo(() => {
    if (!contentFontRefs.length) return []
    const byId = new Map(fontOptions.filter((option) => option.enabled).map((option) => [option.id, option]))
    return contentFontRefs.filter((id) => byId.get(id)?.device)
  }, [contentFontRefs, fontOptions])
  const { urls: themeDeviceFontUrls } = useDeviceFontUrls(themeDeviceFontIds)
  const themeFonts = useMemo(
    () => themeFontSources(contentFontRefs, fontOptions, { ...deviceFontUrls, ...themeDeviceFontUrls }),
    [contentFontRefs, fontOptions, deviceFontUrls, themeDeviceFontUrls],
  )
  // Second resolution with the pooled URLs held by this reader: device faces
  // only enter the iframe stylesheet once their blob URL is available.
  const fontStack = resolvedFont.stack
  const fontCss = resolveDualFont(effectiveFontFamily, effectiveCjkFontFamily, fontsData?.data ?? [], fontPreferences, fontOrder, deviceCatalog, deviceFontUrls, builtinDownloadsAllowed).css
  const deviceCatalogReady = deviceFontStatus === 'ready' || deviceFontStatus === 'failed'
  const deviceUrlsReady = selectedDeviceIds.every((id) => Boolean(deviceFontUrls[id]) || missingDeviceFonts.includes(id))
  const initialFontsReady = Boolean(fontsData) && deviceCatalogReady && deviceUrlsReady
  const initialFontsReadyRef = useRef(initialFontsReady)
  const fontReadyWaitersRef = useRef(new Set<() => void>())
  const waitForInitialFonts = useCallback((signal: AbortSignal): Promise<void> => {
    if (initialFontsReadyRef.current || signal.aborted) return Promise.resolve()
    return new Promise((resolve) => {
      const done = () => {
        fontReadyWaitersRef.current.delete(done)
        signal.removeEventListener('abort', done)
        resolve()
      }
      fontReadyWaitersRef.current.add(done)
      signal.addEventListener('abort', done, { once: true })
    })
  }, [])
  // A device font whose file no longer resolves (record deleted elsewhere in a
  // shared browser, storage evicted, blob lost) releases its device selection
  // slot so the synced account selection resumes, and stays readable via the
  // fallback stack.
  useEffect(() => {
    if (missingDeviceFonts.length === 0) return
    setUnresolvableFontIds((current) => {
      const next = new Set(current)
      for (const id of missingDeviceFonts) {
        if (id.startsWith('device-')) next.add(id)
      }
      return next.size === current.size ? current : next
    })
    useDeviceFontStore.getState().clearSelectionFor(missingDeviceFonts)
    notify.warning({ key: 'reader.deviceFontUnavailable', params: { total: missingDeviceFonts.length } }, { dedupeKey: `device-font-missing-${missingDeviceFonts.join(',')}` })
  }, [missingDeviceFonts])

  const onRelocatedRef = useRef(onRelocated)
  const onReadyRef = useRef(onReady)
  const onSelectedRef = useRef(onSelected)
  const onSelectionPositionRef = useRef(onSelectionPosition)
  const onTextSelectionStartRef = useRef(onTextSelectionStart)
  const onAnnotationClickedRef = useRef(onAnnotationClicked)
  const onImageClickedRef = useRef(onImageClicked)
  const onImageContextMenuRef = useRef(onImageContextMenu)
  const onMediaErrorRef = useRef(onMediaError)
  const onMediaPlayRef = useRef(onMediaPlay)
  const onInstantAnnotationRef = useRef(onInstantAnnotation)
  const onRenderedRef = useRef(onRendered)
  const onViewRebuildingRef = useRef(onViewRebuilding)
  const onErrorRef = useRef(onError)
  const onTocReadyRef = useRef(onTocReady)
  const onJumpConfirmedRef = useRef(onJumpConfirmed)
  const onNavigatePendingRef = useRef(onNavigatePending)
  const onRevisionNavigationRef = useRef(onRevisionNavigation)
  const onRevisionChangedRef = useRef(onRevisionChanged)
  const onNavigateErrorRef = useRef(onNavigateError)
  const onChromeToggleRef = useRef(onChromeToggle)
  const onUserJumpRef = useRef(onUserJump)
  const onReplacementInvalidRef = useRef(onReplacementInvalid)
  const onAnnotationOrphanedRef = useRef(onAnnotationOrphaned)
  const onFootnoteOpenRef = useRef(onFootnoteOpen)
  const onFootnoteCloseRef = useRef(onFootnoteClose)
  const onAtEndReachedRef = useRef(onAtEndReached)
  const onEndOfBookMountRef = useRef(onEndOfBookMount)
  // The full appearance chain (trial / per-book composition / global palette
  // and theme layers) resolves in the store so panel, chrome and body share
  // one effective result.
  const theme = useUiStore(selectEffectiveReadingTheme)
  const themeRef = useRef(theme)
  // Phase-4 theme assets: pool the temporary URLs of every asset the effective
  // theme references (wallpaper + the CSS source's manifest) for the lifetime
  // of this reader. The JSON key keeps the selector stable across unrelated
  // store updates, mirroring the highlightRules pattern in Reader.
  const themeAssetsKey = useUiStore((st) => JSON.stringify({
    wallpaper: selectEffectiveCustomTheme(st)?.wallpaperAssetId ?? null,
    assets: selectEffectiveReadingCss(st).assets.map((ref) => ref.id),
  }))
  const parsedThemeAssets = useMemo(() => JSON.parse(themeAssetsKey) as { wallpaper: string | null; assets: string[] }, [themeAssetsKey])
  const themeAssetIds = useMemo(() => {
    const parsed = parsedThemeAssets
    return [...new Set([...(parsed.wallpaper ? [parsed.wallpaper] : []), ...parsed.assets])]
  }, [parsedThemeAssets])
  const assetScope = useAuthStore((s) => s.user?.id ?? 'device')
  const { urls: themeAssetUrls, missing: missingThemeAssets } = useThemeAssetUrls(assetScope, themeAssetIds)
  const resolveThemeAsset = useCallback(
    (id: string) => parsedThemeAssets.assets.includes(id) ? themeAssetUrls[id] ?? null : null,
    [parsedThemeAssets.assets, themeAssetUrls],
  )
  const userUiCss = useMemo(() => validateUiCss(userCss?.ui ?? '', { resolve: resolveThemeAsset }).hostCss,
    [userCss?.ui, resolveThemeAsset])
  const resolveThemeAssetRef = useRef(resolveThemeAsset)
  resolveThemeAssetRef.current = resolveThemeAsset
  const effectiveCustomTheme = useUiStore(selectEffectiveCustomTheme)
  const wallpaperOpacity = effectiveCustomTheme?.wallpaperOpacity ?? 1
  const wallpaperBlur = effectiveCustomTheme?.wallpaperBlur ?? 0
  const wallpaperOpacityRef = useRef(wallpaperOpacity)
  wallpaperOpacityRef.current = wallpaperOpacity
  const wallpaperBlurRef = useRef(wallpaperBlur)
  wallpaperBlurRef.current = wallpaperBlur
  const wallpaperUrl = parsedThemeAssets.wallpaper ? themeAssetUrls[parsedThemeAssets.wallpaper] : undefined
  const wallpaperRef = useRef(wallpaperUrl)
  wallpaperRef.current = wallpaperUrl
  // Missing bytes never block reading: the theme keeps its colors, CSS and
  // rules, and the user learns which pieces will not render.
  useEffect(() => {
    if (missingThemeAssets.length === 0) return
    notify.warning(
      { key: 'reader.themeAssetMissing', params: { count: missingThemeAssets.length } },
      { dedupeKey: `theme-assets-missing-${assetScope}-${missingThemeAssets.join(',')}` },
    )
  }, [missingThemeAssets, assetScope])
  const fontRef = useRef({ fontFamily: effectiveFontFamily, cjkFontFamily: effectiveCjkFontFamily, fontStack, fontCss, size: fontSize, lineHeight, fontWeight, overrideBookFont })
  const paragraphRef = useRef({ paragraphSpacing, chapterTitleAlign, chapterTitleSize, chapterTitleTopSpacing, chapterTitleBottomSpacing, letterSpacing, indent, verticalPadding, horizontalPadding, textAlignJustify, overrideBookLayout })
  const pageWidthRef = useRef(pageWidth)
  const chineseConversionRef = useRef(chineseConversion)
  const continuousScrollRef = useRef(continuousScroll)
  const readingModeRef = useRef(readingMode)
  const pageColumnsRef = useRef(pageColumns)
  const columnGapRef = useRef(columnGap)
  const pageAnimationRef = useRef(pageAnimation)
  const showHeaderRef = useRef(showHeader)
  const showFooterRef = useRef(showFooter)
  const clickAreaModeRef = useRef<ClickAreaMode>(clickAreaMode)
  const marginalConfigRef = useRef({
    header: [headerLeft, headerCenter, headerRight] as [MarginalField, MarginalField, MarginalField],
    footer: [footerLeft, footerCenter, footerRight] as [MarginalField, MarginalField, MarginalField],
    fontSize: marginalFontSize,
  })

  onRelocatedRef.current = onRelocated
  onReadyRef.current = onReady
  onSelectedRef.current = onSelected
  onSelectionPositionRef.current = onSelectionPosition
  onTextSelectionStartRef.current = onTextSelectionStart
  onAnnotationClickedRef.current = onAnnotationClicked
  onImageClickedRef.current = onImageClicked
  onImageContextMenuRef.current = onImageContextMenu
  onMediaErrorRef.current = onMediaError
  onMediaPlayRef.current = onMediaPlay
  onInstantAnnotationRef.current = onInstantAnnotation
  onRenderedRef.current = onRendered
  onViewRebuildingRef.current = onViewRebuilding
  onErrorRef.current = onError
  onTocReadyRef.current = onTocReady
  onJumpConfirmedRef.current = onJumpConfirmed
  onNavigatePendingRef.current = onNavigatePending
  onRevisionNavigationRef.current = onRevisionNavigation
  onRevisionChangedRef.current = onRevisionChanged
  onNavigateErrorRef.current = onNavigateError
  onChromeToggleRef.current = onChromeToggle
  onUserJumpRef.current = onUserJump
  onReplacementInvalidRef.current = onReplacementInvalid
  onAnnotationOrphanedRef.current = onAnnotationOrphaned
  onFootnoteOpenRef.current = onFootnoteOpen
  onFootnoteCloseRef.current = onFootnoteClose
  onAtEndReachedRef.current = onAtEndReached
  onEndOfBookMountRef.current = onEndOfBookMount
  themeRef.current = theme
  fontRef.current = { fontFamily: effectiveFontFamily, cjkFontFamily: effectiveCjkFontFamily, fontStack, fontCss, size: fontSize, lineHeight, fontWeight, overrideBookFont }
  paragraphRef.current = { paragraphSpacing, chapterTitleAlign, chapterTitleSize, chapterTitleTopSpacing, chapterTitleBottomSpacing, letterSpacing, indent, verticalPadding, horizontalPadding, textAlignJustify, overrideBookLayout }
  pageWidthRef.current = pageWidth
  chineseConversionRef.current = chineseConversion
  continuousScrollRef.current = continuousScroll
  readingModeRef.current = readingMode
  pageColumnsRef.current = pageColumns
  columnGapRef.current = columnGap
  pageAnimationRef.current = pageAnimation
  showHeaderRef.current = showHeader
  showFooterRef.current = showFooter
  clickAreaModeRef.current = clickAreaMode
  marginalConfigRef.current = {
    header: [headerLeft, headerCenter, headerRight],
    footer: [footerLeft, footerCenter, footerRight],
    fontSize: marginalFontSize,
  }

  const userCssRef = useRef(userCss ?? { content: '', ui: '' })
  userCssRef.current = userCss ?? { content: '', ui: '' }
  const themeFontsRef = useRef(themeFonts)
  themeFontsRef.current = themeFonts
  const highlightRulesRef = useRef<HighlightRuleDef[]>(highlightRules ?? [])
  highlightRulesRef.current = highlightRules ?? []
  const bookProviderRef = useRef(bookProvider)
  bookProviderRef.current = bookProvider
  const shortcutsRef = useRef(shortcuts)
  shortcutsRef.current = shortcuts
  const bookProviderIdentity = bookProvider?.cacheIdentity
  const stableBookProvider = useMemo<ReaderBookProvider | undefined>(
    () => (bookProviderIdentity === undefined
      ? undefined
      : {
          cacheIdentity: bookProviderIdentity,
          open: (foliate, signal) => bookProviderRef.current!.open(foliate, signal),
        }),
    [bookProviderIdentity],
  )
  const stableShortcuts = useCallback(() => shortcutsRef.current!(), [])

  const createRenderer = useCallback(
    () => new FoliateReader(url, bookId, bookSize, format, cleanReading, stableBookProvider, shortcutsRef.current ? stableShortcuts : undefined),
    [bookId, bookSize, cleanReading, format, url, stableBookProvider, stableShortcuts],
  )

  useEffect(() => {
    if (!containerRef.current || !url || !canMount) return
    const activeMount = activeMountRef.current
    if (activeMount && activeMount.bookId === bookId && activeMount.url === url
      && activeMount.mountGeneration === mountGeneration
      && rendererRef.current === activeMount.renderer) {
      setRenderer(activeMount.renderer)
      requestAnimationFrame(() => onRenderedRef.current?.(url))
      return () => {
        if (activeMountRef.current?.renderer === activeMount.renderer
          && desiredBookIdRef.current === bookId
          && (desiredUrlRef.current !== url || desiredMountGenerationRef.current !== mountGeneration)) return
        activeMount.dispose()
        setRenderer((current) => (current === activeMount.renderer ? null : current))
      }
    }
    // Wait until the start position is known ('' means "no saved progress")
    // so mount navigates exactly once instead of goTo(0) then display(cfi).
    // Safe in deps: queries have staleTime Infinity, so initialCfi only
    // transitions undefined -> value once per book.
    if (initialCfi === undefined) return

    const currentMount = activeMountRef.current
    const previousMount = currentMount && currentMount.bookId === bookId
      && (currentMount.url !== url || currentMount.mountGeneration !== mountGeneration)
      ? currentMount
      : null
    const rendererKey = `${bookId ?? ''}\u0000${url}`
    const carriedPosition = remountPositionRef.current?.key === rendererKey
      ? remountPositionRef.current
      : null
    remountPositionRef.current = null
    const newRenderer = createRenderer()
    rendererRef.current = newRenderer
    const host = document.createElement('div')
    if (getComputedStyle(containerRef.current).position === 'static') containerRef.current.style.position = 'relative'
    host.style.position = 'absolute'
    host.style.inset = '0'
    host.style.visibility = previousMount ? 'hidden' : 'visible'
    containerRef.current.append(host)
    const theme = themeRef.current

    newRenderer.applyReadingMode(readingModeRef.current)
    newRenderer.applyPageColumns(pageColumnsRef.current)
    newRenderer.applyColumnGap(columnGapRef.current)
    newRenderer.applyPageAnimation(pageAnimationRef.current)
    newRenderer.applyShowHeader(showHeaderRef.current)
    newRenderer.applyShowFooter(showFooterRef.current)
    newRenderer.applyReadingTheme({
      bg: theme.pageBg,
      text: theme.text,
      primary: theme.primary,
      scrolled: withWallpaper(theme.scrolled, theme.pageBg, wallpaperRef.current),
      wallpaper: wallpaperRef.current ? {
        url: wallpaperRef.current,
        opacity: wallpaperOpacityRef.current,
        blur: wallpaperBlurRef.current,
      } : undefined,
    })
    newRenderer.setFontReadyWaiter?.(waitForInitialFonts)
    newRenderer.applyFont(fontRef.current)
    newRenderer.applyParagraphStyle(paragraphRef.current)
    newRenderer.applyPageWidth(pageWidthRef.current)
    newRenderer.applyChineseConversion(chineseConversionRef.current)
    newRenderer.applyContinuousScroll(continuousScrollRef.current)
    newRenderer.applyClickSettings(clickAreaModeRef.current)
    newRenderer.applyMarginals(marginalConfigRef.current)
    newRenderer.applyUserContentCss(userCssRef.current.content, resolveThemeAssetRef.current, themeFontsRef.current)
    newRenderer.applyUserUiOutsideCss(userCssRef.current.ui, resolveThemeAssetRef.current)
    newRenderer.applyHighlightRules(highlightRulesRef.current)

    let cancelled = false
    const isMountedRenderer = () => !cancelled && rendererRef.current === newRenderer
    const isCurrentRenderer = () => isMountedRenderer()
      && (!previousMount || activeMountRef.current?.renderer === newRenderer)
    let disposed = false
    let teardown = () => {}
    let stagedRelocated: Parameters<RendererEvents['relocated']>[0] | undefined
    let stagedToc: { label: string; href: string; level?: number }[] | undefined
    const mountRecord: RendererMount = {
      renderer: newRenderer,
      host,
      bookId,
      url,
      mountGeneration,
      dispose: () => {
        if (disposed) return
        disposed = true
        teardown()
        newRenderer.destroy()
        host.remove()
        if (activeMountRef.current?.renderer === newRenderer) activeMountRef.current = null
        if (rendererRef.current === newRenderer) rendererRef.current = null
      },
    }
    const initialTarget = carriedPosition?.cfi ?? initialCfi
    const initialPositionFraction = carriedPosition?.fraction ?? initialFraction
    // Fires once the view is live but BEFORE the initial chapter load resolves:
    // exposing the renderer here lets TOC jumps navigate immediately (a user
    // jump supersedes the in-flight open). Record the consumed startup input,
    // not the carried live position: the saved-position effect must not replay
    // an older startup CFI over a same-book rebuild or a user jump.
    const markReady = () => {
      if (!isMountedRenderer()) return undefined
      handledInitialCfiRef.current = initialCfi
      if (!previousMount) setRenderer(newRenderer)
      return onReadyRef.current?.()
    }
    newRenderer.mount(host, initialTarget, initialPositionFraction, markReady).then(async () => {
      // StrictMode double-invokes this effect: the loser must not become the
      // current renderer — its view already bailed out of mount
      if (!isMountedRenderer()) return
      // mount already navigated (initialTarget may be '' for "book start")
      handledInitialCfiRef.current = initialCfi
      if (!previousMount) setRenderer(newRenderer)
    }).catch((err) => {
      console.error('[FoliateReader] mount failed:', err)
      if (isMountedRenderer()) {
        if (previousMount) {
          previousMount.host.style.visibility = 'visible'
          activeMountRef.current = previousMount
          rendererRef.current = previousMount.renderer
          setRenderer(previousMount.renderer)
        }
        mountRecord.dispose()
        onViewRebuildingRef.current?.(false)
        onErrorRef.current?.(err instanceof Error ? err : new Error(String(err)))
      }
    })

    const unsubRelocated = newRenderer.on('relocated', (e) => {
      if (!isMountedRenderer()) return
      if (previousMount && activeMountRef.current?.renderer !== newRenderer) stagedRelocated = e
      else onRelocatedRef.current?.(e)
    })
    const unsubSelected = newRenderer.on('selected', (e) => { if (isCurrentRenderer()) onSelectedRef.current?.(e) })
    const unsubSelectionPosition = newRenderer.on('selectionPosition', (e) => { if (isCurrentRenderer()) onSelectionPositionRef.current?.(e) })
    const unsubTextSelectionStart = newRenderer.on('textSelectionStart', () => { if (isCurrentRenderer()) onTextSelectionStartRef.current?.() })
    const unsubAnnotationClicked = newRenderer.on('annotationClicked', (e) => { if (isCurrentRenderer()) onAnnotationClickedRef.current?.(e) })
    const unsubImageClicked = newRenderer.on('imageClicked', (e) => { if (isCurrentRenderer()) onImageClickedRef.current?.(e) })
    const unsubImageContextMenu = newRenderer.on('imageContextMenu', (e) => { if (isCurrentRenderer()) onImageContextMenuRef.current?.(e) })
    const unsubMediaError = newRenderer.on('mediaError', (e) => { if (isCurrentRenderer()) onMediaErrorRef.current?.(e) })
    const unsubMediaPlay = newRenderer.on('mediaPlay', (e) => { if (isCurrentRenderer()) onMediaPlayRef.current?.(e) })
    const unsubInstantAnnotation = newRenderer.on('instantAnnotation', (e) => { if (isCurrentRenderer()) onInstantAnnotationRef.current?.(e) })
    const unsubRendered = newRenderer.on('rendered', () => {
      if (!isMountedRenderer()) return
      if (previousMount && activeMountRef.current?.renderer !== newRenderer) {
        host.style.visibility = 'visible'
        previousMount.host.style.visibility = 'hidden'
        activeMountRef.current = mountRecord
        setRenderer(newRenderer)
        previousMount.dispose()
        if (stagedToc) onTocReadyRef.current?.(stagedToc)
        if (stagedRelocated) onRelocatedRef.current?.(stagedRelocated)
      }
      onViewRebuildingRef.current?.(false)
      onRenderedRef.current?.(url)
    })
    const unsubViewRebuilding = newRenderer.on('viewRebuilding', (e) => { if (isCurrentRenderer()) onViewRebuildingRef.current?.(e.pending) })
    const unsubToc = newRenderer.on('tocReady', (items) => {
      if (!isMountedRenderer()) return
      if (previousMount && activeMountRef.current?.renderer !== newRenderer) stagedToc = items
      else onTocReadyRef.current?.(items)
    })
    const unsubJumpConfirmed = newRenderer.on('jumpConfirmed', (e) => { if (isCurrentRenderer()) onJumpConfirmedRef.current?.(e) })
    const unsubNavigatePending = newRenderer.on('navigatePending', (e) => { if (isCurrentRenderer()) onNavigatePendingRef.current?.(e) })
    const unsubRevisionNavigation = newRenderer.on('revisionNavigation', (e) => {
      if (!cancelled && (isCurrentRenderer() || activeMountRef.current?.renderer === newRenderer)) {
        onRevisionNavigationRef.current?.(e)
      }
    })
    const unsubRevisionChanged = newRenderer.on('revisionChanged', (e) => { if (isCurrentRenderer()) onRevisionChangedRef.current?.(e) })
    const unsubNavigateError = newRenderer.on('navigateError', (e) => { if (isCurrentRenderer()) onNavigateErrorRef.current?.(e) })
    const unsubChromeToggle = newRenderer.on('chromeToggle', () => { if (isCurrentRenderer()) onChromeToggleRef.current?.() })
    const unsubUserJump = newRenderer.on('userJump', () => { if (isCurrentRenderer()) onUserJumpRef.current?.() })
    const unsubReplacementInvalid = newRenderer.on('replacementInvalid', (e) => { if (isCurrentRenderer()) onReplacementInvalidRef.current?.(e) })
    const unsubAnnotationOrphaned = newRenderer.on('annotationOrphaned', (e) => { if (isCurrentRenderer()) onAnnotationOrphanedRef.current?.(e) })
    const unsubFootnoteOpen = newRenderer.on('footnoteOpen', (e) => { if (isCurrentRenderer()) onFootnoteOpenRef.current?.(e) })
    const unsubFootnoteClose = newRenderer.on('footnoteClose', () => { if (isCurrentRenderer()) onFootnoteCloseRef.current?.() })
    const unsubAtEndReached = newRenderer.on('atEndReached', () => { if (isCurrentRenderer()) onAtEndReachedRef.current?.() })
    const unsubEndOfBookMount = newRenderer.on('endOfBookMount', (el) => { if (isCurrentRenderer()) onEndOfBookMountRef.current?.(el) })
    teardown = () => {
      unsubRelocated()
      unsubSelected()
      unsubSelectionPosition()
      unsubTextSelectionStart()
      unsubAnnotationClicked()
      unsubImageClicked()
      unsubImageContextMenu()
      unsubMediaError()
      unsubMediaPlay()
      unsubInstantAnnotation()
      unsubRendered()
      unsubViewRebuilding()
      unsubToc()
      unsubJumpConfirmed()
      unsubNavigatePending()
      unsubRevisionNavigation()
      unsubRevisionChanged()
      unsubNavigateError()
      unsubChromeToggle()
      unsubUserJump()
      unsubReplacementInvalid()
      unsubAnnotationOrphaned()
      unsubFootnoteOpen()
      unsubFootnoteClose()
      unsubAtEndReached()
      unsubEndOfBookMount()
    }
    if (!previousMount) activeMountRef.current = mountRecord

    return () => {
      if (activeMountRef.current?.renderer === newRenderer
        && desiredBookIdRef.current === bookId
        && (desiredUrlRef.current !== url || desiredMountGenerationRef.current !== mountGeneration)) return
      cancelled = true
      if (previousMount && activeMountRef.current?.renderer === previousMount.renderer
        && (desiredBookIdRef.current !== bookId
          || (desiredUrlRef.current === url && desiredMountGenerationRef.current === mountGeneration))) {
        previousMount.dispose()
      }
      if (rendererRef.current === newRenderer) onViewRebuildingRef.current?.(true)
      const position = newRenderer.getCurrentPosition?.()
      if (rendererRef.current === newRenderer && position
        && (position.cfi !== null || position.fraction !== null)) {
        remountPositionRef.current = { key: rendererKey, ...position }
      }
      mountRecord.dispose()
      onEndOfBookMountRef.current?.(null)
      setRenderer((current) => (current === newRenderer ? null : current))
    }
  }, [url, bookId, createRenderer, initialCfi, initialFraction, canMount, mountGeneration, waitForInitialFonts])

  // Navigate to the saved position once both renderer and progress are ready.
  // Skipping when initialCfi is undefined avoids a spurious goTo({ index: 0 })
  // that would be immediately overwritten by the real CFI from progress.
  const handledInitialCfiRef = useRef<string | null>(null)
  useEffect(() => {
    if (!renderer) return
    if (initialCfi === undefined) return
    if (initialCfi === handledInitialCfiRef.current) return
    handledInitialCfiRef.current = initialCfi
    void renderer.display(initialCfi, { internal: true })
  }, [renderer, initialCfi])

  // The renderer is part of the dependency list on purpose: the mount itself
  // applies the settings before any section exists, so the stylesheet only
  // reaches the loaded sections when these effects replay once the renderer
  // is live. Without that, a freshly loaded section could keep the book's own
  // CSS until the next settings change.
  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyReadingTheme({
      bg: theme.pageBg,
      text: theme.text,
      primary: theme.primary,
      scrolled: withWallpaper(theme.scrolled, theme.pageBg, wallpaperUrl),
      wallpaper: wallpaperUrl ? {
        url: wallpaperUrl,
        opacity: wallpaperOpacity,
        blur: wallpaperBlur,
      } : undefined,
    })
  }, [theme, renderer, wallpaperUrl, wallpaperOpacity, wallpaperBlur])

  // Phase-2 user CSS rides the theme settings lifecycle: the mount block
  // seeds it before any section exists, and these effects replay it once the
  // renderer is live (same pattern as applyReadingTheme above). Asset URLs and
  // phase-5 font faces resolve at the injection boundary, so a late-pooled URL
  // replays the sheet.
  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyUserContentCss(userCss?.content ?? '', resolveThemeAssetRef.current, themeFonts)
  }, [userCss?.content, renderer, resolveThemeAsset, themeFonts])

  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyUserUiOutsideCss(userCss?.ui ?? '', resolveThemeAssetRef.current)
  }, [userCss?.ui, renderer, resolveThemeAsset])

  // Phase-3 highlight rules ride the same lifecycle as the CSS blocks: the
  // mount block seeds them before any section exists, this effect replays
  // them once the renderer is live.
  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyHighlightRules(highlightRules ?? [])
  }, [highlightRules, renderer])

  useEffect(() => {
    const current = rendererRef.current
    if (!current || !deviceUrlsReady) return
    current.applyFont({ fontFamily: effectiveFontFamily, fontStack, fontCss, size: fontSize, lineHeight, fontWeight, overrideBookFont })
  }, [effectiveFontFamily, effectiveCjkFontFamily, fontStack, fontCss, fontSize, lineHeight, fontWeight, overrideBookFont, renderer, deviceUrlsReady])

  useEffect(() => {
    initialFontsReadyRef.current = initialFontsReady
    if (!initialFontsReady) return
    for (const resolve of [...fontReadyWaitersRef.current]) resolve()
  }, [initialFontsReady])

  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyParagraphStyle({ paragraphSpacing, chapterTitleAlign, chapterTitleSize, chapterTitleTopSpacing, chapterTitleBottomSpacing, letterSpacing, indent, verticalPadding, horizontalPadding, textAlignJustify, overrideBookLayout })
  }, [paragraphSpacing, chapterTitleAlign, chapterTitleSize, chapterTitleTopSpacing, chapterTitleBottomSpacing, letterSpacing, indent, verticalPadding, horizontalPadding, textAlignJustify, overrideBookLayout, renderer])

  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyPageWidth(pageWidth)
  }, [pageWidth])

  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyChineseConversion(chineseConversion)
  }, [chineseConversion])

  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyContinuousScroll(continuousScroll)
  }, [continuousScroll])

  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyReadingMode(readingMode)
  }, [readingMode])

  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyPageColumns(pageColumns)
  }, [pageColumns])

  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyColumnGap(columnGap)
  }, [columnGap])

  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyPageAnimation(pageAnimation)
  }, [pageAnimation])

  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyShowHeader(showHeader)
  }, [showHeader])

  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyShowFooter(showFooter)
  }, [showFooter])

  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyClickSettings(clickAreaMode)
  }, [clickAreaMode])

  useEffect(() => {
    const current = rendererRef.current
    if (!current) return
    current.applyMarginals({
      header: [headerLeft, headerCenter, headerRight],
      footer: [footerLeft, footerCenter, footerRight],
      fontSize: marginalFontSize,
    })
  }, [headerLeft, headerCenter, headerRight, footerLeft, footerCenter, footerRight, marginalFontSize])

  // Re-runs when the renderer mounts: chapter counts often arrive while the
  // async mount is still in flight (rendererRef.current null then), and the
  // mount block above does not apply them — without the renderer dep they
  // would be dropped and the chapterWordCount marginal stays empty.
  useEffect(() => {
    const current = rendererRef.current
    if (!current || !chapterWordCounts) return
    current.setChapterWordCounts(chapterWordCounts)
  }, [chapterWordCounts, renderer])

  return {
    containerRef,
    renderer,
    fontStack,
    fontCss,
    userUiCss,
    wallpaperUrl,
    wallpaperOpacity,
    wallpaperBlur,
    hasWallpaper: Boolean(wallpaperUrl),
    preparationFailed: !fontsData && fontsQuery.isError,
    retryPreparation: fontsQuery.refetch,
  }
}
