import {
  applyDocHighlights,
  collectHighlightParagraphs,
  collectYieldIntervals,
  createDocHighlightLayer,
} from '../features/reader/lib/highlight-render'
import { composeMarginalLine, estimateRemainingMinutes } from '../features/reader/lib/marginals'
import { FONT_OPTIONS } from '../features/reader/types'
import { isLightCssColor } from '../lib/color'
import { applyManualYield } from '../lib/highlight-match'
import {
  collectCssAssetRefs,
  collectThemeFontRefs,
  rewriteThemeFontRefs,
  validateContentCss,
} from '../lib/theme-css-guard'
import { countWords } from '../../../../packages/shared/src/text-metrics'

import { HighlightEngine } from './highlight-engine'
import { resolveNativeReadingTheme, type NativeReadingThemeInput } from './native-appearance'

const systemFonts = new Map<string, string>(FONT_OPTIONS.map(font => [font.id, font.value]))

interface ThemeColorVars {
  background: string
  fg: string
  primary: string
  colorScheme: 'light' | 'dark'
}

interface FootnoteAppearanceState {
  bg: string
  fg: string
  fontSize: number
  lineHeight: number
  fontWeight: number
  fontFamily: string
  forceFont: boolean
  letterSpacing: number
  fontFacesCss: string
  cleanReading: boolean
}

interface MarginalLayoutState {
  header: [string, string, string]
  footer: [string, string, string]
  fontSize: number
}

interface DocHighlightState {
  stamp: number
  layer: ReturnType<typeof createDocHighlightLayer>
  paragraphs: ReturnType<typeof collectHighlightParagraphs>
  pending: ReturnType<HighlightEngine['run']>
  overlayer?: unknown
  marks?: unknown[]
}

export interface NativeReaderAppearanceOptions {
  themeResourceBaseUrl?: string
  highlightWorkerUrl?: string
  hideMarginalsAtEnd?: boolean
  allowSingleLineAtPageBreak?: boolean
}

// Each chapter has its own FontFaceSet. Wait only for the selected local blob,
// never for publication fonts or other resources in the document.
export async function prepareSectionFont(doc: Document, family: string) {
  let timer: ReturnType<typeof setTimeout> | undefined
  try {
    await Promise.race([
      doc.fonts.load(`16px ${family}`),
      new Promise(resolve => { timer = setTimeout(resolve, 180) }),
    ])
  } catch {
    // Missing font APIs and rejected font data must not prevent reading.
  } finally {
    clearTimeout(timer)
  }
}

/* eslint-disable @typescript-eslint/no-explicit-any */
/**
 * Shared native WebView appearance controller consumed by both iOS and Android `reader.js`.
 * Resolves `NativeReadingThemeInput` via `resolveNativeReadingTheme` and manages CSS injection,
 * Foliate flow/geometry attributes, header/footer marginals, wallpaper, custom fonts, regex
 * highlight layers, and footnote styling.
 */
export function createReaderAppearance(
  reader: any,
  _request: unknown,
  source: NativeReadingThemeInput | undefined,
  onThemeBackground?: (colors: { bg: string; fg: string; primary: string }) => void,
  hostOptions?: NativeReaderAppearanceOptions,
) {
  const defaultThemeResourceBase =
    typeof location !== 'undefined' && location.protocol === 'bookdock-reader:'
      ? 'bookdock-reader://reader/theme-resource'
      : '/theme-resource'
  const themeResourceBaseUrl = hostOptions?.themeResourceBaseUrl ?? defaultThemeResourceBase
  const highlightWorkerUrl = hostOptions?.highlightWorkerUrl ?? './reader-highlight-worker.js'

  const resourceURLs = new Map<string, { cacheOnly: boolean; promise: Promise<string | null> }>()
  const resolvedURLs = new Map<string, string>()
  let openingFont: { id: string; cached: Promise<[string, string | null]> } | undefined
  const wallpaperLayer = document.createElement('div')
  wallpaperLayer.setAttribute('aria-hidden', 'true')
  wallpaperLayer.style.cssText = 'position:fixed;inset:0;pointer-events:none;background:center / cover no-repeat'
  reader.before(wallpaperLayer)

  const layers = new WeakMap<Document, DocHighlightState>()
  let workerURL: string | undefined
  let generation = 0
  let highlightGeneration = 0
  let rules: any[] = []
  let highlightInputKey: string | undefined
  let manualMarks: any[] = []
  let currentStyles: string | undefined
  let currentSurface: string | undefined
  let currentColorVars: ThemeColorVars | undefined
  let currentBackground: string | undefined
  let currentWallpaperUrl: string | undefined
  let currentFlow: string | undefined
  let geometry: string | undefined
  let marginalLayout: MarginalLayoutState | undefined
  let clock: ReturnType<typeof setTimeout> | undefined
  let resizeFrame = 0
  let lastOptions: any
  let lastFootnoteAppearance: FootnoteAppearanceState | undefined
  let nativeCurl = false
  let lastPageAnimation = true
  let lastReduceMotion = false
  const wordCounts = new WeakMap<Document, number>()
  let epubChapterMetrics: ((location: any, signal: AbortSignal) => Promise<{ wordCount: number; remainingWords: number } | null>) | undefined
  let chapterMetricsRequest: AbortController | undefined
  const pubInput = () => (window as any).publicationInput ?? {}
  let wordsPerMinute: number | null = pubInput().wordsPerMinute ?? null

  function applyDocumentColors(doc: Document | null | undefined, vars = currentColorVars) {
    if (!doc?.documentElement || !vars) return
    const root = doc.documentElement.style
    root.setProperty('color-scheme', vars.colorScheme, 'important')
    root.setProperty('--bd-theme-bg', vars.background)
    root.setProperty('--bd-theme-text', vars.fg)
    root.setProperty('--bd-theme-primary', vars.primary)
  }

  function applyPageTurnAnimation(renderer: any) {
    const curl = nativeCurl && currentFlow === 'paginated'
    renderer.toggleAttribute('animated', lastPageAnimation && !lastReduceMotion && !curl)
    renderer.toggleAttribute('no-swipe', curl)
    renderer.toggleAttribute('native-page-curl', curl)
  }

  function updateMarginals() {
    if (!marginalLayout || reader.isFixedLayout) return
    const { header, footer, fontSize } = marginalLayout
    if (hostOptions?.hideMarginalsAtEnd !== false && currentFlow !== 'scrolled' && reader.renderer?.atEnd === true) {
      reader.renderer.setMarginals?.({
        header: ['', '', ''],
        footer: ['', '', ''],
        fontSize,
        configuredHeader: header.map(field => field !== 'none'),
        configuredFooter: footer.map(field => field !== 'none'),
      })
      return
    }
    const location = reader.lastLocation
    const chapter = location?.chapterLocation
    const showRemainingTime = header.includes('chapterRemainingTime') || footer.includes('chapterRemainingTime')
    const showMetrics = showRemainingTime || header.includes('chapterWordCount') || footer.includes('chapterWordCount')
    const input = pubInput()
    const template: string = input.chapterRemainingTimeTemplate ?? '{minutes} min left'
    const render = (chapterWordCount?: number, remainingWords?: number) => {
      const chapterRemainingTime = showRemainingTime && remainingWords != null
        ? template.replace('{minutes}', String(estimateRemainingMinutes(remainingWords, wordsPerMinute)))
        : undefined
      const context = {
        bookTitle: input.title ?? '',
        chapterTitle: location?.tocItem?.label ?? '',
        chapterFraction: currentFlow === 'scrolled'
          ? location?.sectionFraction
          : (chapter?.total > 0 ? chapter.current / chapter.total : undefined),
        bookFraction: location?.fraction,
        chapterWordCount,
        chapterRemainingTime,
      }
      reader.renderer.setMarginals?.({
        header: composeMarginalLine(header as any, context),
        footer: composeMarginalLine(footer as any, context),
        fontSize,
        configuredHeader: header.map(field => field !== 'none'),
        configuredFooter: footer.map(field => field !== 'none'),
      })
    }

    chapterMetricsRequest?.abort()
    if (showMetrics && epubChapterMetrics) {
      const controller = new AbortController()
      chapterMetricsRequest = controller
      render()
      void epubChapterMetrics(location, controller.signal).then(result => {
        if (!controller.signal.aborted && result) {
          render(result.wordCount, result.wordCount > 0 ? result.remainingWords : undefined)
        }
      }).catch(() => {})
      return
    }

    let chapterWordCount: number | undefined
    if (showMetrics) {
      const content = reader.renderer?.getContents?.()?.find((item: any) => item.index === location?.section?.current)
      if (content?.doc?.body) {
        if (!wordCounts.has(content.doc)) wordCounts.set(content.doc, countWords(content.doc.body.textContent ?? ''))
        chapterWordCount = wordCounts.get(content.doc)
      }
    }
    const sectionFraction = location?.sectionFraction
    let remainingWords: number | undefined
    if (showRemainingTime && chapterWordCount && chapterWordCount > 0 && Number.isFinite(sectionFraction)) {
      const progress = Math.min(1, Math.max(0, sectionFraction))
      remainingWords = chapterWordCount * (1 - progress)
    }
    render(chapterWordCount, remainingWords)
  }

  const highlights = new HighlightEngine(() => new Worker(workerURL!))

  async function resource(kind: string, id: string, cacheOnly: boolean): Promise<[string, string | null]> {
    const key = `${kind}/${id}`
    const cached = resolvedURLs.get(key)
    if (cached) return [id, cached]
    const existing = resourceURLs.get(key)
    if (existing?.cacheOnly && !cacheOnly) {
      const url = await existing.promise
      if (url) return [id, url]
    }
    let entry = resourceURLs.get(key)
    if (!entry) {
      const promise = fetch(
        `${themeResourceBaseUrl}?kind=${encodeURIComponent(kind)}&id=${encodeURIComponent(id)}&cacheOnly=${cacheOnly ? '1' : '0'}`,
      ).then(response => {
        if (!response.ok) throw new Error('Theme resource unavailable')
        return response.blob()
      }).then(blob => {
        const url = URL.createObjectURL(blob)
        resolvedURLs.set(key, url)
        return url
      }).catch(() => {
        if (resourceURLs.get(key)?.promise === promise) resourceURLs.delete(key)
        return null
      })
      entry = { cacheOnly, promise }
      resourceURLs.set(key, entry)
    }
    return [id, await entry.promise]
  }

  async function paint(sectionIndex?: number) {
    const stamp = highlightGeneration
    const work = rules
    for (const { doc, index, overlayer } of reader.renderer?.getContents?.() ?? []) {
      if ((sectionIndex != null && sectionIndex !== index) || !doc?.body || stamp !== highlightGeneration) continue
      let state = layers.get(doc)
      if (!state || state.stamp !== stamp) {
        if (!work.length && !state) continue
        const paragraphs = work.length ? collectHighlightParagraphs(doc) : []
        const pending = work.length ? highlights.run(paragraphs.map(item => item.text), work) : Promise.resolve([])
        state = { stamp, layer: state?.layer ?? createDocHighlightLayer(), paragraphs, pending }
        layers.set(doc, state)
      }
      if (state.overlayer === overlayer && state.marks === manualMarks) continue
      state.overlayer = overlayer
      const marks = manualMarks
      state.marks = marks
      const segments = await state.pending
      if (stamp !== highlightGeneration || state.marks !== marks || state.overlayer !== overlayer ||
          !reader.renderer.getContents().some((item: any) => item.doc === doc)) continue
      const annotations = marks.flatMap(({ value, style }: any) => {
        const target = reader.resolveNavigation(value.split('|', 1)[0])
        if (target?.index !== index || typeof target.anchor !== 'function') return []
        const range = target.anchor(doc)
        return typeof range?.comparePoint === 'function'
          ? [{ range, line: style !== 'highlight', background: style === 'highlight' }]
          : []
      })
      const yields = annotations.length ? collectYieldIntervals(state.paragraphs, annotations) : []
      const visible = annotations.length ? segments.map((item, idx) => applyManualYield(item, yields[idx] ?? [])) : segments
      applyDocHighlights(doc, state.paragraphs, visible, state.layer, overlayer)
    }
  }

  function resize() {
    if (!lastOptions || !geometry || reader.isFixedLayout) return
    cancelAnimationFrame(resizeFrame)
    resizeFrame = requestAnimationFrame(() => void apply(lastOptions).catch(() => {}))
  }
  window.addEventListener('resize', resize)

  async function apply(options: any, liveUpdate = true) {
    lastOptions = options
    const stamp = ++generation
    if (Object.prototype.hasOwnProperty.call(options, 'source')) source = options.source
    const { theme, layout, pageBackground: background, ...preferences } = resolveNativeReadingTheme(source, Boolean(options.systemDark))
    const { bg, fg, primary } = theme.colors
    const css = theme.contentCss ?? ''
    const scrolling = layout.readingMode === 'scroll' || Boolean(reader.book?.rendition?.duokanVerticalComic)
    const colorScheme: 'light' | 'dark' = isLightCssColor(background) ? 'light' : 'dark'
    const nextColorVars: ThemeColorVars = { background, fg, primary: primary || fg, colorScheme }
    currentColorVars = nextColorVars

    const prevBackground = currentBackground
    const cachedWallpaper = !reader.isFixedLayout && theme.wallpaperAssetId
      ? resolvedURLs.get(`image/${theme.wallpaperAssetId}`)
      : undefined
    onThemeBackground?.({ bg: background, fg, primary: primary || fg })
    document.documentElement.style.backgroundColor = background
    document.body.style.backgroundColor = background
    document.body.style.color = fg
    if (!reader.isFixedLayout) {
      document.documentElement.style.colorScheme = colorScheme
      const { renderer } = reader
      for (const { doc } of renderer?.getContents?.() ?? []) applyDocumentColors(doc, nextColorVars)
      wallpaperLayer.style.backgroundImage = cachedWallpaper ? `url("${cachedWallpaper}")` : 'none'
      wallpaperLayer.style.opacity = String(theme.wallpaperOpacity ?? 1)
      wallpaperLayer.style.filter = cachedWallpaper && theme.wallpaperBlur ? `blur(${theme.wallpaperBlur}px)` : 'none'
      if (cachedWallpaper) renderer?.setAttribute('wallpaper-url', cachedWallpaper)
      else renderer?.removeAttribute('wallpaper-url')
      if (renderer) {
        renderer.style.color = fg
        renderer.style.backgroundColor = cachedWallpaper ? 'transparent' : background
        if (scrolling) {
          renderer.setAttribute('scrolled-page-color', background)
          renderer.setAttribute('scrolled-outside-color', background)
        } else {
          renderer.removeAttribute('scrolled-page-color')
          renderer.removeAttribute('scrolled-outside-color')
        }
        renderer.setAttribute('background-color', background)
      }
    }

    const allowedAssets = new Set((theme.assets ?? []).map((asset: any) => asset.id))
    const imageIds = [...new Set([
      ...collectCssAssetRefs(css).filter(id => allowedAssets.has(id)),
      ...(theme.wallpaperAssetId ? [theme.wallpaperAssetId] : []),
    ])]

    const allowedFonts = new Set(source?.availableFonts)
    const hiddenFonts = new Set(source?.hiddenFontIDs)
    const primaryFontId = layout.fontFamily
    const fonts = [...new Set([primaryFontId, ...collectThemeFontRefs(css)])]
      .filter((id): id is string => Boolean(id) && allowedFonts.has(id) && !hiddenFonts.has(id))
    const nextRules = theme.highlightRules ?? []
    const hasRegexRules = nextRules.some((rule: any) => rule.enabled && rule.isRegex)
    const needsWorker = hasRegexRules && !workerURL
    const hasUncachedImage = imageIds.some(id => !resolvedURLs.has(`image/${id}`))
    const hasUncachedFont = fonts.some(id => !resolvedURLs.has(`font/${id}`))

    let imageResources: [string, string | null][]
    let fontResources: [string, string | null][]
    if (needsWorker || hasUncachedImage || hasUncachedFont) {
      const worker = needsWorker
        ? fetch(highlightWorkerUrl).then(response => response.blob()).then(blob => {
          workerURL = URL.createObjectURL(new Blob([blob], { type: 'text/javascript' }))
        }).catch(() => {})
        : Promise.resolve()
      ;[imageResources, fontResources] = await Promise.all([
        Promise.all(imageIds.map(id => resource('image', id, !liveUpdate))),
        Promise.all(fonts.map(async id => {
          if (!liveUpdate && openingFont?.id === id) {
            await openingFont.cached
            // A download can finish while the publication opens. Never block
            // first paint on the network; live apply joins any pending request.
            return [id, resolvedURLs.get(`font/${id}`) ?? null] as [string, string | null]
          }
          return resource('font', id, !liveUpdate)
        })),
        worker,
      ])
      if (stamp !== generation) return
    } else {
      imageResources = imageIds.map(id => [id, resolvedURLs.get(`image/${id}`) ?? null])
      fontResources = fonts.map(id => [id, resolvedURLs.get(`font/${id}`) ?? null])
    }

    const nextHighlightInputKey = JSON.stringify([nextRules, css, css ? colorScheme : '', window.innerWidth, window.innerHeight])
    const highlightsChanged = nextHighlightInputKey !== highlightInputKey
    if (highlightsChanged) {
      if (rules.length || nextRules.length) {
        highlights.dispose()
        highlightGeneration++
      }
      highlightInputKey = nextHighlightInputKey
      rules = nextRules
    }
    if (!liveUpdate && hasRegexRules && workerURL) highlights.prewarm()

    const imageURLs = new Map(imageResources)
    const fontStacks = new Map<string, string>()
    const fontFaces: string[] = []
    const unavailableFontIds: string[] = []
    for (const [id, url] of fontResources) {
      if (!url) {
        unavailableFontIds.push(id)
        continue
      }
      const alias = `"bd-native-font-${fontStacks.size}"`
      fontStacks.set(id, alias)
      fontFaces.push(`@font-face{font-family:${alias};src:url("${url}");font-display:swap}`)
    }
    const compiled = validateContentCss(css, { resolve: id => imageURLs.get(id) ?? null }).scopedCss
    const contentCss = rewriteThemeFontRefs(compiled, fontStacks)
    const bounded = (value: number, low: number, high: number, fallback: number) =>
      Number.isFinite(value) ? Math.max(low, Math.min(high, value)) : fallback
    const fontSize = bounded(layout.fontSize, 12, 64, 20)
    const lineHeight = bounded(layout.lineHeight, 1, 3, 1.6)
    const wallpaper = reader.isFixedLayout ? undefined : (theme.wallpaperAssetId ? imageURLs.get(theme.wallpaperAssetId) ?? undefined : undefined)
    const surface = JSON.stringify([background, fg, primary, wallpaper,
      wallpaper && theme.wallpaperOpacity, wallpaper && theme.wallpaperBlur])
    const surfaceChanged = surface !== currentSurface
    currentSurface = surface
    currentBackground = background

    if (reader.isFixedLayout) {
      if (liveUpdate) void paint()
      return {
        layout: { ...layout, ...preferences, fontSize, lineHeight, scrolling: false, background, foreground: fg, primary: primary || fg, fixed: true },
        renderedPageChanged: surfaceChanged || highlightsChanged,
      }
    }

    const flow = scrolling ? 'scrolled' : 'paginated'
    const wallpaperChanged = wallpaper !== currentWallpaperUrl
    currentWallpaperUrl = wallpaper
    wallpaperLayer.style.backgroundImage = wallpaper ? `url("${wallpaper}")` : 'none'
    wallpaperLayer.style.opacity = String(theme.wallpaperOpacity ?? 1)
    wallpaperLayer.style.filter = wallpaper && theme.wallpaperBlur ? `blur(${theme.wallpaperBlur}px)` : 'none'
    const { renderer } = reader
    if (!renderer) return

    if (wallpaper) renderer.setAttribute('wallpaper-url', wallpaper)
    else renderer.removeAttribute('wallpaper-url')
    renderer.style.backgroundColor = wallpaper ? 'transparent' : background

    const primaryFace = fontStacks.get(primaryFontId)
    renderer.prepareSectionFont = primaryFace ? (doc: Document) => prepareSectionFont(doc, primaryFace) : undefined
    const fontFamily = primaryFace ?? systemFonts.get(primaryFontId) ?? ''
    const input = pubInput()
    const isText = input.format === 'txt'
    const cleanReading = Boolean((layout as any).cleanReading || input.cleanReading) && input.format === 'epub' && !reader.isFixedLayout
    const forceFont = isText || layout.overrideBookFont || cleanReading
    const forceLayout = isText || layout.overrideBookLayout || cleanReading
    const inset = bounded(layout.horizontalPadding, 0, 120, 0)
    const vertical = bounded(layout.verticalPadding, 0, 120, 0)
    const cap = window.innerWidth >= 600 && layout.pageWidth > 0 ? Math.max(320, layout.pageWidth) : 100000
    const showHeader = Boolean(layout.showHeader)
    const showFooter = Boolean(layout.showFooter)
    const header: [string, string, string] = showHeader
      ? [layout.headerLeft, layout.headerCenter, layout.headerRight]
      : ['none', 'none', 'none']
    const footer: [string, string, string] = showFooter
      ? [layout.footerLeft, layout.footerCenter, layout.footerRight]
      : ['none', 'none', 'none']
    const hasHeader = header.some(field => field && field !== 'none')
    const hasFooter = footer.some(field => field && field !== 'none')
    const nextMarginals: MarginalLayoutState = { header, footer, fontSize: 0 }
    const pageMargin = scrolling ? 0 : Math.min(vertical, window.innerHeight * 0.25)
    const scrolledTopPad = scrolling
      ? `calc(var(--bd-safe-area-top, 0px) + ${hasHeader ? 26 : 0}px + clamp(0px, ${vertical}px, 25vh))`
      : '0px'
    const scrolledBottomPad = scrolling
      ? `calc(var(--bd-safe-area-bottom, 0px) + ${hasFooter ? 24 : 0}px + clamp(0px, ${vertical}px, 25vh))`
      : '0px'
    const nextGeometry = JSON.stringify([inset, pageMargin, cap, hasHeader, hasFooter, nextMarginals, layout.pageAnimation, options.reduceMotion])

    lastFootnoteAppearance = {
      bg,
      fg,
      fontSize,
      lineHeight,
      fontWeight: layout.fontWeight,
      fontFamily,
      forceFont,
      letterSpacing: layout.letterSpacing,
      fontFacesCss: fontFaces.join('\n'),
      cleanReading,
    }

    const styles = `${fontFaces.join('\n')}
      html { background-color: transparent !important; font-size: ${fontSize}px !important;
        --bd-font-size: ${fontSize}px; --bd-min-font-size: 8px; --bd-font-weight: ${layout.fontWeight};
        --bd-body-padding-top: ${scrolledTopPad}; }
      body { color: var(--bd-theme-text) !important; font-size: ${fontSize}px !important; font-weight: ${layout.fontWeight};
        -webkit-text-size-adjust: none; text-size-adjust: none; }
      body { line-height: ${lineHeight}; ${fontFamily ? `font-family: ${fontFamily};` : ''} }
      ${isText && !wallpaper ? `html, body { background: ${background} !important; }` : ''}
      ::selection { background-color: color-mix(in srgb, var(--bd-theme-primary) 30%, transparent); color: inherit; }
      .bd-native-video { position: relative; display: grid; break-inside: avoid; }
      .bd-native-video video { display: block; width: 100%; height: auto; object-fit: contain; }
      .bd-native-video[data-no-poster] { min-height: 3rem; background: color-mix(in srgb, currentColor 12%, transparent); }
      .bd-native-video button {
        position: absolute; inset: 0; display: grid; place-items: center;
        margin: 0; padding: 0; border: 0; background: transparent; cursor: pointer;
      }
      .bd-native-video button[hidden] { display: none; }
      .bd-native-video button[data-fullscreen]::after {
        content: attr(aria-label); position: absolute; top: calc(50% + 28px);
        padding: 2px 8px; border-radius: 6px; background: rgb(0 0 0 / 65%); color: white;
      }
      .bd-native-video button span {
        width: 46px; height: 46px; border-radius: 50%; display: grid; place-items: center;
        background: rgb(0 0 0 / 65%); color: white;
      }
      .bd-native-video button span::after {
        content: ''; margin-left: 3px; border-block: 8px solid transparent;
        border-inline-start: 13px solid currentColor;
      }
      .bd-native-video button[aria-busy] span::after {
        margin: 0; width: 16px; height: 16px; border: 2px solid currentColor;
        border-top-color: transparent; border-radius: 50%; animation: bd-video-loading 0.8s linear infinite;
      }
      .bd-native-video button[data-play-failed] span::after {
        margin: 0; width: 15px; height: 15px; border: 2px solid currentColor;
        border-inline-end-color: transparent; border-radius: 50%;
      }
      .bd-native-video button[data-play-failed] span::before {
        content: ''; position: absolute; transform: translate(7px, -6px);
        border-inline: 4px solid transparent; border-block-end: 0; border-block-start: 5px solid currentColor;
      }
      @keyframes bd-video-loading { to { transform: rotate(360deg); } }
      @media (prefers-reduced-motion) { .bd-native-video button[aria-busy] span::after { animation: none; } }
      ${forceLayout ? `p, li, blockquote { line-height: ${lineHeight} !important; }` : ''}
      ${isText ? `p, li, div, pre, dd { font-size: max(var(--bd-font-size, ${fontSize}px), var(--bd-min-font-size, 8px)) !important; }` : ''}
      font[size="1"] { font-size: 8px; }
      font[size="2"] { font-size: 12px; }
      font[size="3"] { font-size: ${fontSize}px; }
      font[size="4"] { font-size: ${Number((fontSize * 1.2).toFixed(2))}px; }
      font[size="5"] { font-size: ${Number((fontSize * 1.5).toFixed(2))}px; }
      font[size="6"] { font-size: ${Number((fontSize * 2).toFixed(2))}px; }
      font[size="7"] { font-size: ${Number((fontSize * 3).toFixed(2))}px; }
      a:where(.duokan-footnote, [role~="doc-noteref"], [*|type~="noteref"], [epub\\:type~="noteref"]) { font-size: 0.9em; }
      :where(p.note, p.footnote, p.endnote, [role~="doc-footnote"], [role~="doc-endnote"], [*|type~="footnote"], [*|type~="endnote"]) { font-size: 0.9rem; }
      [data-bd-clean-hidden], [data-bd-footnote-marker] img { display: none !important; }
      img:is([data-bd-deferred-src], [data-bd-deferred-srcset]):not([src]):not([srcset]) { font-size: 0 !important; color: transparent !important; }
      ${cleanReading ? `:is(img, svg, video, audio, canvas, object, embed, iframe, source, track), [data-bd-clean-hidden] {
        display: none !important; visibility: hidden !important; max-width: 0 !important; max-height: 0 !important; }` : ''}
      [data-bd-footnote-marker]::after { content: '※'; }
      [data-bd-inline-footnote] { cursor: pointer; }
      .duokan-image-gallery {
        display: flex !important; flex-direction: row !important; overflow-x: auto !important;
        scroll-snap-type: x mandatory !important; gap: 12px !important; -webkit-overflow-scrolling: touch;
      }
      .duokan-image-gallery-cell {
        flex: 0 0 100% !important; scroll-snap-align: center !important; box-sizing: border-box !important;
        height: calc(var(--bd-available-height, 100%) * 1px);
      }
      .duokan-image-gallery-cell img { height: 90%; }
      p.duokan-image-maintitle, p.duokan-image-subtitle {
        font-size: 0.8em; opacity: 0.72; text-align: center; text-indent: 0; margin-top: 0.35em;
      }
      ${forceFont && fontFamily ? `body *:not(pre, code, kbd):not(pre *, code *, kbd *) { font-family: ${fontFamily} !important; }` : ''}
      ${forceLayout ? `p, li, blockquote, dd { letter-spacing: ${layout.letterSpacing}px !important;
        text-indent: ${layout.indent}em !important; margin-top: 0 !important; margin-bottom: ${layout.paragraphSpacing}em !important;
        text-align: ${layout.textAlignJustify ? 'justify' : 'start'} !important; }
      [data-bd-chapter-title] { text-align: ${layout.chapterTitleAlign} !important;
        font-size: ${layout.chapterTitleSize}rem !important; margin: ${layout.chapterTitleTopSpacing}em 0 ${layout.chapterTitleBottomSpacing}em !important;
        text-indent: 0 !important; }` : ''}
      body:not([data-bd-page-background]) { padding: ${scrolling ? `${scrolledTopPad} 0 ${scrolledBottomPad}` : '0'} !important; }
      ${contentCss}`

    const geometryChanged = currentFlow !== flow || geometry !== nextGeometry
    const usePaginationDefaults = hostOptions?.allowSingleLineAtPageBreak === true
    const stylesChanged = currentStyles !== styles || (usePaginationDefaults && currentFlow !== flow)
    if (geometryChanged) {
      renderer.setAttribute('page-surfaces', '')
      renderer.setAttribute('max-column-count', '1')
      renderer.setAttribute('flow', flow)
      currentFlow = flow
      renderer.removeAttribute('snap-turn')
      renderer.removeAttribute('no-continuous-scroll')
      renderer.toggleAttribute('continuous', scrolling)
      lastPageAnimation = layout.pageAnimation !== false
      lastReduceMotion = Boolean(options.reduceMotion)
      applyPageTurnAnimation(renderer)
      renderer.setAttribute('max-inline-size', String(cap))
      renderer.setAttribute('gap', '0%')
      renderer.setAttribute('gutter', `${inset}px`)
      renderer.setAttribute('top-margin', `${pageMargin}px`)
      renderer.setAttribute('bottom-margin', `${pageMargin}px`)
      renderer.toggleAttribute('show-header', hasHeader)
      renderer.toggleAttribute('show-footer', hasFooter)
      marginalLayout = nextMarginals
      updateMarginals()
      clearTimeout(clock)
      if (header.includes('time') || footer.includes('time')) {
        const tick = () => {
          updateMarginals()
          clock = setTimeout(tick, 60_000 - (Date.now() % 60_000))
        }
        tick()
      }
    }
    if (stylesChanged) {
      // Foliate prepends this fallback before publication CSS. The low-priority layer
      // lets a book override the default minimum line counts on either side of a break.
      const beforeStyles = scrolling ? '' : '@layer bookdock-pagination-defaults { :where(:root) { orphans: 1; widows: 1; } }'
      const sectionStyles = usePaginationDefaults ? [beforeStyles, styles] : styles
      if (typeof renderer.updateSectionStyles === 'function') {
        renderer.updateSectionStyles(() => renderer.setStyles?.(sectionStyles))
      } else {
        renderer.setStyles?.(sectionStyles)
      }
    } else if (wallpaper !== cachedWallpaper || (wallpaperChanged && prevBackground === background)) {
      renderer.refreshContent?.()
    }
    currentStyles = styles
    geometry = nextGeometry
    if (liveUpdate) void paint()
    return {
      layout: { ...layout, ...preferences, unavailableFontIds, fontSize, lineHeight, scrolling, background, foreground: fg, primary: primary || fg, fixed: false },
      renderedPageChanged: surfaceChanged || highlightsChanged || geometryChanged || stylesChanged,
    }
  }

  return {
    apply,
    warmOpeningFont(id: string) {
      if (!id || !source?.availableFonts?.includes(id) || source.hiddenFontIDs?.includes(id)) return
      const cached = resource('font', id, true)
      openingFont = { id, cached }
      const stamp = generation
      void cached.then(([, url]) => {
        if (!url && stamp === generation) void resource('font', id, false)
      })
    },
    applyDocumentColors,
    setNativeCurl(enabled: boolean) {
      nativeCurl = Boolean(enabled)
      const renderer = reader.renderer
      if (renderer && !reader.isFixedLayout) applyPageTurnAnimation(renderer)
    },
    setEpubChapterMetrics(resolve: typeof epubChapterMetrics) {
      epubChapterMetrics = resolve
    },
    setWordsPerMinute(value: unknown) {
      const next = typeof value === 'number' && Number.isFinite(value) ? value : null
      if (wordsPerMinute === next) return
      wordsPerMinute = next
      updateMarginals()
    },
    refresh: paint,
    updateMarginals,
    getFootnoteTheme() {
      return lastFootnoteAppearance ?? null
    },
    applyFootnoteStyles(view: any) {
      const renderer = view?.renderer
      const themeState = lastFootnoteAppearance
      if (!renderer || !themeState) return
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
      renderer.setAttribute('background-color', themeState.bg)
      const noteFontSize = Math.max(13, Math.min(20, Math.round(themeState.fontSize * 0.92)))
      const noteLineHeight = Math.max(1.5, Math.min(1.85, themeState.lineHeight))
      const family = themeState.fontFamily || 'system-ui, -apple-system, sans-serif'
      renderer.setStyles?.(`
        ${themeState.fontFacesCss}
        html, body {
          height: auto !important;
          min-height: 0 !important;
          background: transparent !important;
          font-family: ${family} !important;
          font-size: ${noteFontSize}px !important;
          line-height: ${noteLineHeight} !important;
          font-weight: ${themeState.fontWeight} !important;
          letter-spacing: ${themeState.letterSpacing}px !important;
          color: ${themeState.fg} !important;
        }
        body {
          box-sizing: border-box !important;
          margin: 0 !important;
          padding: 12px 16px !important;
          overflow-wrap: anywhere !important;
        }
        a:any-link { text-decoration: none; }
        ol { margin: 0; padding: 0; }
        p, li, blockquote, dd { margin: unset !important; text-indent: unset !important; }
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
        img:is([data-bd-deferred-src], [data-bd-deferred-srcset]):not([src]):not([srcset]) { font-size: 0 !important; color: transparent !important; }
        ${themeState.cleanReading ? `:is(img, svg, video, audio, canvas, object, embed, iframe, source, track), [data-bd-clean-hidden] {
          display: none !important; visibility: hidden !important; max-width: 0 !important; max-height: 0 !important; }` : ''}
        [data-bd-footnote-marker]::after { content: '※'; }
        [data-bd-inline-footnote] { cursor: pointer; }
        .duokan-image-gallery {
          display: flex !important; flex-direction: row !important; overflow-x: auto !important;
          scroll-snap-type: x mandatory !important; gap: 12px !important; -webkit-overflow-scrolling: touch;
        }
        .duokan-image-gallery-cell {
          flex: 0 0 100% !important; scroll-snap-align: center !important; box-sizing: border-box !important;
          height: calc(var(--bd-available-height, 100%) * 1px);
        }
        .duokan-image-gallery-cell img { height: 90%; }
        p.duokan-image-maintitle, p.duokan-image-subtitle {
          font-size: 0.8em; opacity: 0.72; text-align: center; text-indent: 0; margin-top: 0.35em;
        }
        ${themeState.forceFont && themeState.fontFamily ? `body *:not(pre, code, kbd):not(pre *, code *, kbd *) { font-family: ${themeState.fontFamily} !important; }` : ''}
      `)
    },
    setManualMarks(marks: any[]) {
      if (!manualMarks.length && !marks.length) return
      manualMarks = marks
      return paint()
    },
    dispose() {
      generation++
      highlightGeneration++
      wallpaperLayer.remove()
      chapterMetricsRequest?.abort()
      clearTimeout(clock)
      cancelAnimationFrame(resizeFrame)
      window.removeEventListener('resize', resize)
      highlights.dispose()
      if (workerURL) URL.revokeObjectURL(workerURL)
      resolvedURLs.clear()
      for (const { promise } of resourceURLs.values()) void promise.then(value => value && URL.revokeObjectURL(value))
    },
  }
}
