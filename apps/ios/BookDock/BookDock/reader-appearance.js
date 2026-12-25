import {
  FONT_OPTIONS, HighlightEngine, applyDocHighlights, applyManualYield, collectCssAssetRefs,
  collectHighlightParagraphs, collectThemeFontRefs, collectYieldIntervals, createDocHighlightLayer,
  composeMarginalLine, countWords, estimateRemainingMinutes, isLightCssColor, resolveNativeReadingTheme,
  rewriteThemeFontRefs, validateContentCss,
} from './reader-core.js'

const systemFonts = new Map(FONT_OPTIONS.map(font => [font.id, font.value]))

export function createReaderAppearance(reader, request, source, onThemeBackground) {
  const resourceURLs = new Map()
  const wallpaperLayer = document.createElement('div')
  wallpaperLayer.setAttribute('aria-hidden', 'true')
  wallpaperLayer.style.cssText = 'position:fixed;inset:0;pointer-events:none;background:center / cover no-repeat'
  reader.before(wallpaperLayer)
  const layers = new WeakMap()
  let workerURL
  let generation = 0
  let highlightGeneration = 0
  let rules = []
  let highlightInputKey
  let manualMarks = []
  let currentStyles
  let currentSurface
  let currentFlow
  let geometry
  let marginalLayout
  let clock
  let resizeFrame
  let lastOptions
  let lastFootnoteAppearance
  let nativeCurl = false
  let lastPageAnimation = true
  let lastReduceMotion = false
  const wordCounts = new WeakMap()
  let epubChapterMetrics
  let chapterMetricsRequest
  let wordsPerMinute = window.publicationInput.wordsPerMinute ?? null

  function applyPageTurnAnimation(renderer) {
    const curl = nativeCurl && currentFlow === 'paginated'
    renderer.toggleAttribute('animated', lastPageAnimation && !lastReduceMotion && !curl)
    renderer.toggleAttribute('no-swipe', curl)
    renderer.toggleAttribute('native-page-curl', curl)
  }

  function updateMarginals() {
    if (!marginalLayout || reader.isFixedLayout) return
    const { header, footer, fontSize } = marginalLayout
    if (currentFlow !== 'scrolled' && reader.renderer?.atEnd === true) {
      reader.renderer.setMarginals({
        header: ['', '', ''], footer: ['', '', ''], fontSize,
        configuredHeader: header.map(field => field !== 'none'), configuredFooter: footer.map(field => field !== 'none'),
      })
      return
    }
    const location = reader.lastLocation
    const chapter = location?.chapterLocation
    const showRemainingTime = header.includes('chapterRemainingTime') || footer.includes('chapterRemainingTime')
    const showMetrics = showRemainingTime || header.includes('chapterWordCount') || footer.includes('chapterWordCount')
    const render = (chapterWordCount, remainingWords) => {
      const chapterRemainingTime = showRemainingTime && remainingWords != null
        ? window.publicationInput.chapterRemainingTimeTemplate.replace('{minutes}', String(estimateRemainingMinutes(remainingWords, wordsPerMinute)))
        : undefined
      const context = {
        bookTitle: window.publicationInput.title ?? '',
        chapterTitle: location?.tocItem?.label ?? '',
        chapterFraction: currentFlow === 'scrolled' ? location?.sectionFraction : (chapter?.total > 0 ? chapter.current / chapter.total : undefined),
        bookFraction: location?.fraction,
        chapterWordCount,
        chapterRemainingTime,
      }
      reader.renderer.setMarginals({
        header: composeMarginalLine(header, context), footer: composeMarginalLine(footer, context), fontSize,
        configuredHeader: header.map(field => field !== 'none'), configuredFooter: footer.map(field => field !== 'none'),
      })
    }

    chapterMetricsRequest?.abort()
    if (showMetrics && epubChapterMetrics) {
      const request = new AbortController()
      chapterMetricsRequest = request
      render()
      void epubChapterMetrics(location, request.signal).then(result => {
        if (!request.signal.aborted && result) render(result.wordCount, result.wordCount > 0 ? result.remainingWords : undefined)
      }).catch(() => {})
      return
    }

    let chapterWordCount
    if (showMetrics) {
      const content = reader.renderer.getContents().find(item => item.index === location?.section?.current)
      if (content?.doc?.body) {
        if (!wordCounts.has(content.doc)) wordCounts.set(content.doc, countWords(content.doc.body.textContent ?? ''))
        chapterWordCount = wordCounts.get(content.doc)
      }
    }
    const sectionFraction = location?.sectionFraction
    let remainingWords
    if (showRemainingTime && chapterWordCount > 0 && Number.isFinite(sectionFraction)) {
      const progress = Math.min(1, Math.max(0, sectionFraction))
      remainingWords = chapterWordCount * (1 - progress)
    }
    render(chapterWordCount, remainingWords)
  }

  const highlights = new HighlightEngine(() => new Worker(workerURL))

  async function resource(kind, id, cacheOnly) {
    const key = `${kind}/${id}`
    const existing = resourceURLs.get(key)
    if (existing?.cacheOnly && !cacheOnly) {
      const url = await existing.promise
      if (url) return [id, url]
    }
    let entry = resourceURLs.get(key)
    if (!entry) {
      entry = { cacheOnly, promise: null }
      const current = entry
      entry.promise = fetch(
        `bookdock-reader://reader/theme-resource?kind=${encodeURIComponent(kind)}&id=${encodeURIComponent(id)}&cacheOnly=${cacheOnly ? '1' : '0'}`,
      ).then(response => {
        if (!response.ok) throw new Error('Theme resource unavailable')
        return response.blob()
      }).then(blob => URL.createObjectURL(blob)).catch(() => {
        if (resourceURLs.get(key) === current) resourceURLs.delete(key)
        return null
      })
      resourceURLs.set(key, entry)
    }
    return [id, await entry.promise]
  }

  async function paint(sectionIndex) {
    const stamp = highlightGeneration
    const work = rules
    for (const { doc, index, overlayer } of reader.renderer?.getContents() ?? []) {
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
          !reader.renderer.getContents().some(item => item.doc === doc)) continue
      const annotations = marks.flatMap(({ value, style }) => {
        const target = reader.resolveNavigation(value.split('|', 1)[0])
        if (target?.index !== index || typeof target.anchor !== 'function') return []
        const range = target.anchor(doc)
        return typeof range?.comparePoint === "function" ? [{ range, line: style !== 'highlight', background: style === 'highlight' }] : []
      })
      const yields = annotations.length ? collectYieldIntervals(state.paragraphs, annotations) : []
      const visible = annotations.length ? segments.map((item, index) => applyManualYield(item, yields[index] ?? [])) : segments
      applyDocHighlights(doc, state.paragraphs, visible, state.layer, overlayer)
    }
  }

  function resize() {
    if (!lastOptions || !geometry || reader.isFixedLayout) return
    cancelAnimationFrame(resizeFrame)
    resizeFrame = requestAnimationFrame(() => void apply(lastOptions).catch(() => {}))
  }
  window.addEventListener('resize', resize)

  async function apply(options, liveUpdate = true) {
    lastOptions = options
    const stamp = ++generation
    if (Object.prototype.hasOwnProperty.call(options, 'source')) source = options.source
    const { theme, layout, pageBackground: background, ...preferences } = resolveNativeReadingTheme(source, options.systemDark)
    const { bg, fg, primary } = theme.colors
    const css = theme.contentCss ?? ''
    const allowedAssets = new Set((theme.assets ?? []).map(asset => asset.id))
    const images = new Set(collectCssAssetRefs(css).filter(id => allowedAssets.has(id)))
    if (theme.wallpaperAssetId) images.add(theme.wallpaperAssetId)

    const allowedFonts = new Set(source?.availableFonts)
    const hiddenFonts = new Set(source?.hiddenFontIDs)
    const primaryFontId = layout.fontFamily
    const fonts = [...new Set([primaryFontId, ...collectThemeFontRefs(css)])]
      .filter(id => allowedFonts.has(id) && !hiddenFonts.has(id))
    const nextRules = theme.highlightRules ?? []
    const hasRegexRules = nextRules.some(rule => rule.enabled && rule.isRegex)
    const worker = hasRegexRules && !workerURL
      ? fetch('reader-highlight-worker.js').then(response => response.blob()).then(blob => {
        workerURL = URL.createObjectURL(new Blob([blob], { type: 'text/javascript' }))
      }).catch(() => {})
      : Promise.resolve()
    const [imageResources, fontResources] = await Promise.all([
      Promise.all([...images].map(id => resource('image', id, !liveUpdate))),
      Promise.all(fonts.map(id => resource('font', id, !liveUpdate))),
      worker,
    ])
    if (stamp !== generation) return
    // Theme CSS and media queries can change which text is visible to the matcher.
    const nextHighlightInputKey = JSON.stringify([nextRules, css, background, window.innerWidth, window.innerHeight])
    const highlightsChanged = nextHighlightInputKey !== highlightInputKey
    if (highlightsChanged) {
      highlights.dispose()
      highlightGeneration++
      highlightInputKey = nextHighlightInputKey
      rules = nextRules
    }
    if (!liveUpdate && hasRegexRules && workerURL) highlights.prewarm()

    const imageURLs = new Map(imageResources)
    const fontStacks = new Map()
    const fontFaces = []
    const unavailableFontIds = []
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
    const bounded = (value, low, high, fallback) => Number.isFinite(value) ? Math.max(low, Math.min(high, value)) : fallback
    const fontSize = bounded(layout.fontSize, 12, 64, 20)
    const lineHeight = bounded(layout.lineHeight, 1, 3, 1.6)
    const scrolling = layout.readingMode === 'scroll' || Boolean(reader.book?.rendition?.duokanVerticalComic)
    const wallpaper = reader.isFixedLayout ? undefined : imageURLs.get(theme.wallpaperAssetId)
    const surface = JSON.stringify([background, fg, primary, wallpaper,
      wallpaper && theme.wallpaperOpacity, wallpaper && theme.wallpaperBlur])
    const surfaceChanged = surface !== currentSurface
    currentSurface = surface
    onThemeBackground({ bg: background, fg, primary })
    document.documentElement.style.backgroundColor = background
    if (reader.isFixedLayout) {
      if (liveUpdate) void paint()
      return {
        layout: { ...layout, ...preferences, fontSize, lineHeight, scrolling: false, background, foreground: fg, primary: primary || fg, fixed: true },
        renderedPageChanged: surfaceChanged || highlightsChanged,
      }
    }
    const flow = scrolling ? 'scrolled' : 'paginated'
    const colorScheme = isLightCssColor(background) ? 'light' : 'dark'
    // WebKit can paint a default canvas inside a mismatched iframe.
    document.documentElement.style.colorScheme = colorScheme
    // Paint behind Foliate so filters never blur the publication or its annotations.
    wallpaperLayer.style.backgroundImage = wallpaper ? `url("${wallpaper}")` : 'none'
    wallpaperLayer.style.opacity = String(theme.wallpaperOpacity ?? 1)
    wallpaperLayer.style.filter = wallpaper && theme.wallpaperBlur ? `blur(${theme.wallpaperBlur}px)` : 'none'
    const { renderer } = reader
    if (wallpaper) renderer.setAttribute('wallpaper-url', wallpaper)
    else renderer.removeAttribute('wallpaper-url')
    renderer.style.backgroundColor = wallpaper ? 'transparent' : background
    if (scrolling) {
      renderer.setAttribute('scrolled-page-color', background)
      renderer.setAttribute('scrolled-outside-color', background)
    } else {
      renderer.removeAttribute('scrolled-page-color')
      renderer.removeAttribute('scrolled-outside-color')
    }
    const fontFamily = fontStacks.get(primaryFontId) ?? systemFonts.get(primaryFontId) ?? ''
    const isText = window.publicationInput.format === 'txt'
    const cleanReading = Boolean(window.publicationInput.cleanReading) && window.publicationInput.format === 'epub' && !reader.isFixedLayout
    const forceFont = isText || layout.overrideBookFont || cleanReading
    const forceLayout = isText || layout.overrideBookLayout || cleanReading
    const inset = bounded(layout.horizontalPadding, 0, 120, 0)
    const vertical = bounded(layout.verticalPadding, 0, 120, 0)
    const cap = window.innerWidth >= 600 && layout.pageWidth > 0 ? Math.max(320, layout.pageWidth) : 100000
    const showHeader = layout.showHeader
    const showFooter = layout.showFooter
    const header = showHeader ? [layout.headerLeft, layout.headerCenter, layout.headerRight] : ['none', 'none', 'none']
    const footer = showFooter ? [layout.footerLeft, layout.footerCenter, layout.footerRight] : ['none', 'none', 'none']
    const hasHeader = header.some(field => field !== 'none')
    const hasFooter = footer.some(field => field !== 'none')
    // iOS keeps header/footer typography proportional to body text so desktop
    // presets cannot push uneditable font sizes into compact safe-area bars.
    const nextMarginals = { header, footer, fontSize: 0 }
    const pageMargin = scrolling ? 0 : Math.min(vertical, window.innerHeight * 0.25)
    const scrolledTopPad = scrolling
      ? `calc(var(--bd-safe-area-top, 0px) + ${hasHeader ? 26 : 0}px + clamp(0px, ${vertical}px, 25vh))`
      : '0px'
    const scrolledBottomPad = scrolling
      ? `calc(var(--bd-safe-area-bottom, 0px) + ${hasFooter ? 24 : 0}px + clamp(0px, ${vertical}px, 25vh))`
      : '0px'
    const nextGeometry = JSON.stringify([inset, pageMargin, cap, hasHeader, hasFooter, nextMarginals, layout.pageAnimation, options.reduceMotion, background, Boolean(wallpaper)])
    let currentThemeState = { bg, fg, fontSize, lineHeight, fontWeight: layout.fontWeight, fontFamily, forceFont, letterSpacing: layout.letterSpacing, fontFacesCss: fontFaces.join('\n') }
    lastFootnoteAppearance = currentThemeState
    const styles = `${fontFaces.join('\n')}
      html { color-scheme: ${colorScheme} !important; background-color: transparent !important; font-size: ${fontSize}px !important;
        --bd-font-size: ${fontSize}px; --bd-min-font-size: 8px; --bd-theme-bg: ${background}; --bd-theme-text: ${fg}; --bd-font-weight: ${layout.fontWeight};
        --bd-body-padding-top: ${scrolledTopPad}; }
      body { color: ${fg} !important; font-size: ${fontSize}px !important; font-weight: ${layout.fontWeight};
        -webkit-text-size-adjust: none; text-size-adjust: none; }
      body { line-height: ${lineHeight}; ${fontFamily ? `font-family: ${fontFamily};` : ''} }
      ::selection { background-color: color-mix(in srgb, ${primary || fg} 30%, transparent); color: inherit; }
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
    const stylesChanged = currentStyles !== styles
    if (geometryChanged) {
      renderer.setAttribute('page-surfaces', '')
      renderer.setAttribute('flow', flow)
      currentFlow = flow
      renderer.removeAttribute('snap-turn')
      renderer.removeAttribute('no-continuous-scroll')
      renderer.toggleAttribute('continuous', scrolling)
      lastPageAnimation = layout.pageAnimation
      lastReduceMotion = Boolean(options.reduceMotion)
      applyPageTurnAnimation(renderer)
      renderer.setAttribute('max-inline-size', String(cap))
      renderer.setAttribute('gap', '0%')
      renderer.setAttribute('gutter', `${inset}px`)
      renderer.setAttribute('top-margin', `${pageMargin}px`)
      renderer.setAttribute('bottom-margin', `${pageMargin}px`)
      renderer.setAttribute('background-color', background)
      renderer.toggleAttribute('show-header', hasHeader)
      renderer.toggleAttribute('show-footer', hasFooter)
      marginalLayout = nextMarginals
      updateMarginals()
      clearTimeout(clock)
      if (header.includes('time') || footer.includes('time')) {
        const tick = () => {
          updateMarginals()
          clock = setTimeout(tick, 60_000 - Date.now() % 60_000)
        }
        tick()
      }
      renderer.style.color = fg
    }
    if (stylesChanged) renderer.updateSectionStyles(() => renderer.setStyles(styles))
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
    setNativeCurl(enabled) {
      nativeCurl = Boolean(enabled)
      const renderer = reader.renderer
      if (renderer && !reader.isFixedLayout) applyPageTurnAnimation(renderer)
    },
    setEpubChapterMetrics(resolve) {
      epubChapterMetrics = resolve
    },
    setWordsPerMinute(value) {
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
    applyFootnoteStyles(view) {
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
        ${themeState.forceFont && themeState.fontFamily ? `body *:not(pre, code, kbd):not(pre *, code *, kbd *) { font-family: ${themeState.fontFamily} !important; }` : ''}
      `)
    },
    setManualMarks(marks) {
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
      for (const { promise } of resourceURLs.values()) void promise.then(value => value && URL.revokeObjectURL(value))
    },
  }
}
