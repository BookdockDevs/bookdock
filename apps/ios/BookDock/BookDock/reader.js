import './foliate-js/reader-entry.js'
import * as CFI from './foliate-js/epubcfi.js'
import { AutoReadingController, buildTxtFileMetadataSource, convertPublicationText, countEpubWords, createHistoryAutoHide, createJumpHistory, getChineseConverter, getProgressRestoreTarget, indexEpubEntries, isLightCssColor, manualHighlightOptions, markEpubChapterTitle, openNativeReaderContent, prepareLocalTxt, publicationMetadata, resolveNativeAppearancePatch, resolveNativeReadingTheme, securePublicationMarkup } from './reader-core.js'
import { bookmarkContext, BOOKMARK_CONTEXT_MAX_LENGTH, defaultBookmarkTitle, findCurrentBookmark } from './reader-core.js'
import { createReaderAppearance } from './reader-appearance.js'
import { createEpubChapterMetrics } from './reader-core.js'
import { TTS_PREFETCH_MAX_SEGMENTS, pickVisibleTtsStartIndex, resolveTtsHighlightStyle, selectTtsPrefetchWindow, shouldRevealTtsSegment, ttsBoundaryRange } from './reader-core.js'
import { applyReplacementsWithWorker, applyTitleReplacementsWithWorker, countPatternMatches, textContentRangeNearOffset } from './reader-core.js'
import { transformEpubMarkup, transformEpubStylesheet, sanitizeCleanReadingMarkup, shouldSkipCleanReadingResource } from './reader-core.js'
import { READER_SEARCH_RESULT_LIMIT, createExcerptBuilder, findMatches, findUniqueQuoteRange, prepareSearchDocument, pushSearchTerm, readerSearchEventSchema, readerSearchRequestSchema } from './reader-core.js'
import { createTextCache } from './reader-core.js'

const reader = document.querySelector('foliate-view')
reader.setAttribute('touch-annotation-hit-area', '')
const send = (type, fields = {}) => window.webkit.messageHandlers.reader.postMessage({ type, ...fields })
const { EPUB, configure, ZipReader, BlobReader, BlobWriter, TextWriter, FootnoteHandler } = globalThis.FoliateReader

async function persist(kind, blob) {
  for (let offset = 0; offset < blob.size; offset += 256 * 1024) {
    const bytes = new Uint8Array(await blob.slice(offset, offset + 256 * 1024).arrayBuffer())
    let binary = ''
    for (const byte of bytes) binary += String.fromCharCode(byte)
    await send('chunk', { kind, offset, base64: btoa(binary) })
  }
}

function chapters(items, depth = 0) {
  return (items ?? []).flatMap(item => [
    ...(item.href || item.subitems?.length ? [{ title: (item.label ?? '').trim(), href: item.href ?? '', depth }] : []),
    ...chapters(item.subitems, depth + 1),
  ])
}

function pauseInlineMedia() {
  for (const { doc } of reader.renderer?.getContents?.() ?? []) {
    for (const media of doc?.querySelectorAll('audio, video') ?? []) media.pause()
  }
}

let preparingEmbeddedMedia = false
let activeInlineMedia
let mediaVisibility

function prepareInlineMedia(doc, section, index, remoteMediaTarget) {
  if (!doc || window.publicationInput.cleanReading) return
  const isMounted = () => doc.defaultView?.frameElement?.isConnected
  const isCurrent = () => isMounted() && reader.lastLocation?.section?.current === index
  const reportFailure = () => { if (isMounted()) void send('inline-media-failed').catch(() => {}) }
  for (const media of doc.querySelectorAll('audio, video')) {
    media.autoplay = false
    const sources = [media, ...media.querySelectorAll('source')].flatMap(element => {
      const href = element.getAttribute('data-bd-deferred-src') ?? element.getAttribute('src')
      if (!href || (element.type && !media.canPlayType(element.type))) return []
      return [{ href, fallback: remoteMediaTarget?.(section?.resolveHref?.(href) ?? href) }]
    })
    const loadSource = async () => {
      for (const { href, fallback } of sources) {
        if (fallback) continue
        const url = await section.loadHref(href)
        if (url?.startsWith('blob:')) return url
      }
      throw new Error('No playable source')
    }
    if (!section?.loadHref || !sources.length) continue

    const fallback = sources.every(source => source.fallback)
      ? Number(sources[0].fallback.slice('bookdock-media:'.length)) : null
    if (media.localName === 'audio' && fallback === null) {
      media.controls = true
      media.preload = 'none'
      void loadSource().then(url => {
        if (isMounted()) media.src = url
      }).catch(reportFailure)
      continue
    }

    media.controls = false
    media.preload = 'none'
    media.setAttribute('playsinline', '')
    const frame = doc.createElement('div')
    frame.className = 'bd-native-video'
    if (!media.getAttribute('poster')) frame.setAttribute('data-no-poster', '')
    media.replaceWith(frame)
    frame.append(media)
    const button = doc.createElement('button')
    button.type = 'button'
    if (fallback !== null) button.setAttribute('data-fullscreen', '')
    const label = fallback === null ? window.publicationInput.playMediaLabel : window.publicationInput.fullscreenMediaLabel
    button.setAttribute('aria-label', label)
    const glyph = doc.createElement('span')
    glyph.setAttribute('aria-hidden', 'true')
    button.append(glyph)
    frame.append(button)

    const showFailure = () => {
      if (!isCurrent()) return
      media.controls = false
      button.hidden = false
      button.setAttribute('data-play-failed', '')
      button.setAttribute('aria-label', fallback === null ? window.publicationInput.retryMediaLabel : label)
      reportFailure()
    }
    media.addEventListener('error', () => {
      if (!button.hidden) return
      media.removeAttribute('src')
      showFailure()
    })
    button.addEventListener('click', async event => {
      event.stopPropagation()
      if (!event.isTrusted || preparingEmbeddedMedia) return
      preparingEmbeddedMedia = true
      button.removeAttribute('data-play-failed')
      button.setAttribute('aria-label', label)
      button.setAttribute('aria-busy', 'true')
      try {
        if (fallback !== null) {
          pauseInlineMedia()
          await send('open-publication-media', { index: fallback })
          return
        }
        const url = media.getAttribute('src') ?? await loadSource()
        if (!isCurrent()) return
        const { width, height } = media.getBoundingClientRect()
        if (width > 0 && height > 0 && media.getAttribute('poster'))
          media.style.aspectRatio = `${width} / ${height}`
        if (!media.hasAttribute('src')) media.src = url
        await media.play()
        if (!isCurrent()) { media.pause(); return }
        media.controls = true
        button.hidden = true
        for (const track of media.querySelectorAll('track[data-bd-deferred-src]')) {
          const href = track.getAttribute('data-bd-deferred-src')
          void section.loadHref(href).then(src => {
            if (isMounted() && src?.startsWith('blob:')) {
              track.src = src
              track.removeAttribute('data-bd-deferred-src')
            }
          }).catch(() => {})
        }
      } catch {
        media.removeAttribute('src')
        showFailure()
      } finally {
        preparingEmbeddedMedia = false
        button.removeAttribute('aria-busy')
      }
    })
  }
  doc.addEventListener('play', event => {
    const media = event.target
    if (!media?.matches?.('audio, video')) return
    if (!prefetchActive || document.hidden || !isCurrent()) { media.pause(); return }
    if (activeInlineMedia !== media) activeInlineMedia?.pause()
    activeInlineMedia = media
    if (media.localName === 'video' && globalThis.IntersectionObserver) {
      mediaVisibility ??= new IntersectionObserver(([entry]) => {
        const video = entry.target
        if (!entry.isIntersecting && !video.webkitDisplayingFullscreen
          && video.ownerDocument.fullscreenElement !== video) video.pause()
      })
      mediaVisibility.observe(media)
    }
    void autoReading?.pause()
    if (speechActive) stopSpeech()
    void window.bookdockReader?.mediaOverlay('pause')
  }, true)
  doc.addEventListener('pause', event => {
    if (activeInlineMedia !== event.target) return
    mediaVisibility?.unobserve(activeInlineMedia)
    activeInlineMedia = undefined
  }, true)
  doc.addEventListener('error', event => {
    if (event.target?.localName === 'audio' && event.target.currentSrc) reportFailure()
  }, true)
}

let paintedMarks = []
let focusedIdeaMark = null
let speechActive = false
let speechGeneration = 0
let speechBoundaryGeneration = 0
let activeSpeechCfi = null
function stopSpeech(notify = true) {
  speechActive = false
  speechGeneration++
  speechBoundaryGeneration++
  activeSpeechCfi = null
  void reader.initTTS(true)
  if (notify) void send('speech-interrupted').catch(() => {})
}
function speechDetail(tts) {
  const detail = tts?.currentDetail()
  if (!detail?.cfi) return null
  const root = tts.doc.documentElement
  return { ...detail, language: root.getAttribute('lang') || root.getAttribute('xml:lang') || '' }
}
function speechViewport() {
  return { left: 0, top: 0, right: window.innerWidth, bottom: window.innerHeight }
}
function rangeViewportRects(doc, range) {
  if (!doc || !range?.getClientRects) return []
  const frame = doc.defaultView?.frameElement?.getBoundingClientRect()
  if (!frame) return []
  const rects = []
  for (const rect of Array.from(range.getClientRects())) {
    if (rect.width <= 0 || rect.height <= 0) continue
    rects.push({
      left: rect.left + frame.left,
      top: rect.top + frame.top,
      right: rect.right + frame.left,
      bottom: rect.bottom + frame.top,
    })
  }
  return rects
}
function cfiViewportRects(cfi) {
  if (!cfi) return []
  const resolved = reader.resolveCFI(cfi)
  if (!resolved?.anchor) return []
  const { doc } = reader.renderer.getContents().find(item => item.index === resolved.index) ?? {}
  if (!doc) return []
  let range
  try {
    range = resolved.anchor(doc)
  } catch {
    return []
  }
  return rangeViewportRects(doc, range)
}
let ttsHighlightStyle = resolveTtsHighlightStyle({ bg: '#F4F4F4', fg: '#1c1917', primary: '#57534e' })
function applyTtsHighlightVars(element) {
  if (!element?.style) return
  element.style.setProperty('--bd-tts-highlight', ttsHighlightStyle.sentenceColor)
  element.style.setProperty('--bd-tts-word-highlight', ttsHighlightStyle.wordColor)
  element.style.setProperty('--bd-tts-highlight-opacity', String(ttsHighlightStyle.sentenceOpacity))
  element.style.setProperty('--bd-tts-word-highlight-opacity', String(ttsHighlightStyle.wordOpacity))
  element.style.setProperty('--bd-tts-highlight-blend-mode', ttsHighlightStyle.blendMode)
}
let darkAnnotationTheme = false
let searchGeneration = 0
const searchHits = new Map()
const searchHitsBySection = new Map()
const paintedSearchHits = new Map()

const appearance = createReaderAppearance(reader, send, window.publicationInput.theme, themeColors => {
  ttsHighlightStyle = resolveTtsHighlightStyle(themeColors)
  applyTtsHighlightVars(reader.renderer)
  for (const { doc } of reader.renderer?.getContents?.() ?? []) {
    applyTtsHighlightVars(doc?.documentElement)
  }
  const dark = !isLightCssColor(themeColors.bg)
  if (dark === darkAnnotationTheme) return
  darkAnnotationTheme = dark
  for (const mark of paintedMarks) {
    if (mark.style === 'highlight') void reader.addAnnotation(mark).catch(() => {})
  }
})

let activeSearchMark
let searchHighlightsVisible = false
let onlineSearchTerminal = false
let searchTerm = ''
let searchHistory = window.publicationInput.searchHistory

function rememberSearchHit(hit) {
  const { sectionIndex, start, end, excerpt } = hit
  const cfi = `search-hit:${sectionIndex}:${start}:${end}`
  searchHits.set(cfi, hit)
  const sectionHits = searchHitsBySection.get(sectionIndex) ?? []
  sectionHits.push(cfi)
  searchHitsBySection.set(sectionIndex, sectionHits)
  return { cfi, title: hit.chapter ?? reader.getProgressOf(sectionIndex)?.tocItem?.label, ...excerpt }
}

function resolveSearchRange(prepared, hit) {
  const { start, end, excerpt } = hit
  const quote = end - start > excerpt.match.length ? excerpt.match.slice(0, -1) : excerpt.match
  const offsets = prepared.text.slice(start, start + quote.length) === quote
    ? hit : findUniqueQuoteRange(prepared.text, quote)
  return offsets ? prepared.toRange(offsets.start, offsets.end) : null
}

function paintSearchHits(changedSections) {
  if (!searchHighlightsVisible) return
  const contents = reader.renderer?.getContents?.() ?? []
  const mounted = new Set(contents.map(content => content.overlayer))
  for (const [overlayer, painted] of paintedSearchHits) {
    if (mounted.has(overlayer)) continue
    for (const key of painted) overlayer.remove(key)
    paintedSearchHits.delete(overlayer)
  }
  for (const { doc, index, overlayer } of contents) {
    if (!doc?.body || !overlayer || !changedSections.has(index)) continue
    const hits = searchHitsBySection.get(index)
    if (!hits?.length) continue
    const painted = paintedSearchHits.get(overlayer) ?? new Set()
    const prepared = prepareSearchDocument(doc)
    for (const cfi of hits) {
      const key = `foliate-search:${cfi}`
      if (painted.has(key)) continue
      const range = resolveSearchRange(prepared, searchHits.get(cfi))
      if (!range) continue
      overlayer.add(key, range, globalThis.FoliateReader.Overlayer.highlight, {
        color: 'var(--bd-search-highlight, #facc15)', fillOpacity: 0.32,
      })
      painted.add(key)
    }
    paintedSearchHits.set(overlayer, painted)
  }
}

async function finishSearch(generation, progress, matches, status, count) {
  if (generation !== searchGeneration) return
  if (count) searchHistory = pushSearchTerm(searchHistory, searchTerm)
  await send('search', { generation, progress, matches, status, searchHistory })
}

function removePaintedSearchHits() {
  for (const [overlayer, painted] of paintedSearchHits) {
    for (const key of painted) overlayer.remove(key)
  }
  paintedSearchHits.clear()
}

async function setSearchHighlightsVisible(visible) {
  if (visible === searchHighlightsVisible) return
  searchHighlightsVisible = visible
  if (visible) {
    paintSearchHits(searchHitsBySection)
    if (activeSearchMark) await reader.addAnnotation(activeSearchMark)
  } else {
    removePaintedSearchHits()
    if (activeSearchMark) await reader.deleteAnnotation(activeSearchMark)
  }
}

async function clearSearch(generation) {
  searchGeneration = generation
  searchHits.clear()
  searchHitsBySection.clear()
  removePaintedSearchHits()
  onlineSearchTerminal = false
  const previous = activeSearchMark
  activeSearchMark = null
  if (previous) await reader.deleteAnnotation(previous)
}

async function receiveSearchEvent(line, generation) {
  if (generation !== searchGeneration) return
  const event = readerSearchEventSchema.parse(JSON.parse(line))
  if (event.revisionId !== window.publicationInput.revisionId) throw new Error('Search revision changed')
  const progress = event.total ? event.scanned / event.total : 1
  if (event.type === 'terminal') {
    onlineSearchTerminal = true
    await finishSearch(generation, progress, [], event.status, searchHits.size)
    return
  }
  const matches = event.hits.map(rememberSearchHit)
  if (matches.length) paintSearchHits(new Set(event.hits.map(hit => hit.sectionIndex)))
  await send('search', { generation, progress, matches })
}

async function search({ query, generation }) {
  query = query.replace(/\s+/g, ' ').trim()
  await clearSearch(generation)
  if (generation !== searchGeneration) return
  searchTerm = query
  try {
    if (generation !== searchGeneration) return
    if (window.publicationInput.serverSearch) {
      const { chineseConversion, replacements, revisionId } = window.publicationInput
      const parsed = readerSearchRequestSchema.safeParse({
        query, revisionId, chineseConversion,
        replacements: replacements.filter(rule => rule.effectiveEnabled ?? rule.enabled).map(rule => ({
          ...rule,
          pattern: rule.pattern ?? null,
          replacement: rule.replacement ?? null,
          spineHref: rule.spineHref ?? null,
          textOffset: rule.textOffset ?? null,
          originalText: rule.originalText ?? null,
        })),
      })
      const streamed = parsed.success && await send('search-publication', { generation, parameters: parsed.data })
      if (generation !== searchGeneration) return
      if (streamed) {
        if (!onlineSearchTerminal) await finishSearch(generation, undefined, [], 'partial', searchHits.size)
        return
      }
    }
    const sections = book.sections
      .map((section, index) => ({ section, index }))
      .filter(({ section }) => section.id && section.linear !== 'no' && section.createDocument)
    let count = 0
    let matches = []
    let lastUpdate = performance.now()
    let incomplete = false
    for (const [done, { section, index }] of sections.entries()) {
      if (generation !== searchGeneration) return
      const doc = await section.createDocument().catch(() => null)
      if (generation !== searchGeneration) return
      if (!doc?.body) incomplete = true
      const text = doc?.body ? prepareSearchDocument(doc).text : ''
      const excerptFor = createExcerptBuilder(text)
      const previousCount = count
      const progress = (done + 1) / sections.length
      for (const { start, end } of findMatches(text, query, { limit: READER_SEARCH_RESULT_LIMIT - count + 1 })) {
        if (count === READER_SEARCH_RESULT_LIMIT) {
          if (count > previousCount) paintSearchHits(new Set([index]))
          await finishSearch(generation, progress, matches, 'truncated', count)
          return
        }
        matches.push(rememberSearchHit({ sectionIndex: index, start, end, excerpt: excerptFor(start, end) }))
        count++
      }
      if (count > previousCount) paintSearchHits(new Set([index]))
      if (performance.now() - lastUpdate >= 80 || matches.length >= 50) {
        await send('search', { generation, progress, matches })
        matches = []
        lastUpdate = performance.now()
        await new Promise(resolve => setTimeout(resolve, 0))
      }
    }
    await finishSearch(generation, 1, matches, incomplete ? 'partial' : 'complete', count)
  } catch {
    await finishSearch(generation, undefined, [], 'partial', searchHits.size)
  }
}

let zip
let book
let publicationSource
let nextSection
let prefetchActive = true
let autoReading
const footnoteHandler = FootnoteHandler ? new FootnoteHandler() : null
const jumpHistory = createJumpHistory()
let historyAutoHide

function createFootnoteOverlay(onJumpToHref) {
  const backdrop = document.createElement('div')
  backdrop.style.cssText = 'position:fixed;inset:0;z-index:9999;display:none;align-items:center;justify-content:center;padding:16px;background:rgba(0,0,0,0.28);backdrop-filter:blur(2px);box-sizing:border-box;'

  const card = document.createElement('div')
  card.style.cssText = 'width:100%;max-width:460px;max-height:68vh;display:flex;flex-direction:column;border-radius:14px;overflow:hidden;box-shadow:0 12px 32px rgba(0,0,0,0.24);border:1px solid rgba(128,128,128,0.22);'

  const header = document.createElement('div')
  header.style.cssText = 'height:42px;flex:none;display:flex;align-items:center;justify-content:space-between;padding:0 10px;border-bottom:1px solid rgba(128,128,128,0.18);font-family:-apple-system,BlinkMacSystemFont,sans-serif;font-size:14px;font-weight:600;'

  const labels = window.readerLabels || {}
  const leftGroup = document.createElement('div')
  leftGroup.style.cssText = 'display:flex;align-items:center;gap:4px;'
  const backBtn = document.createElement('button')
  backBtn.type = 'button'
  backBtn.textContent = '‹'
  backBtn.setAttribute('aria-label', labels.back || 'Back')
  backBtn.style.cssText = 'display:none;border:0;background:transparent;color:inherit;font-size:20px;line-height:1;padding:4px 8px;cursor:pointer;'
  const titleEl = document.createElement('span')
  titleEl.textContent = labels.note || '注释'
  leftGroup.append(backBtn, titleEl)

  const rightGroup = document.createElement('div')
  rightGroup.style.cssText = 'display:flex;align-items:center;gap:4px;'
  const btnStyle = 'border:0;background:transparent;color:inherit;font-size:13px;padding:5px 8px;border-radius:6px;cursor:pointer;'
  const copyBtn = document.createElement('button')
  copyBtn.type = 'button'
  copyBtn.textContent = labels.copy || '复制'
  copyBtn.style.cssText = btnStyle
  const jumpBtn = document.createElement('button')
  jumpBtn.type = 'button'
  jumpBtn.textContent = labels.jump || '跳转'
  jumpBtn.style.cssText = btnStyle
  const closeBtn = document.createElement('button')
  closeBtn.type = 'button'
  closeBtn.textContent = '✕'
  closeBtn.setAttribute('aria-label', labels.close || 'Close')
  closeBtn.style.cssText = btnStyle + 'font-size:15px;'
  rightGroup.append(copyBtn, jumpBtn, closeBtn)

  header.append(leftGroup, rightGroup)

  const body = document.createElement('div')
  body.style.cssText = 'flex:1;min-height:64px;max-height:calc(68vh - 42px);overflow:auto;position:relative;'

  card.append(header, body)
  backdrop.append(card)
  document.body.append(backdrop)

  const entries = []
  const pendingRequests = new Set()
  let generation = 0

  function applyTheme() {
    const t = appearance.getFootnoteTheme()
    card.style.background = t?.bg || '#ffffff'
    card.style.color = t?.fg || '#1f2937'
  }

  function extractText(view) {
    if (!view) return ''
    if (view.tagName?.toLowerCase() === 'foliate-view' || view.renderer) {
      const doc = view.renderer?.getContents?.()?.[0]?.doc
      return (doc?.body?.innerText ?? doc?.body?.textContent ?? '').trim()
    }
    return (view.innerText ?? view.textContent ?? '').trim()
  }

  function syncChrome() {
    const top = entries[entries.length - 1]
    if (!top) {
      backdrop.style.display = 'none'
      void send('footnote-state', { open: false }).catch(() => {})
      return
    }
    applyTheme()
    backdrop.style.display = 'flex'
    backBtn.style.display = entries.length > 1 ? 'inline-block' : 'none'
    const labelMap = {
      footnote: labels.footnote || '脚注',
      endnote: labels.endnote || '尾注',
      biblioentry: labels.biblioentry || '参考文献',
      definition: labels.definition || '释义',
      note: labels.note || '注释',
    }
    titleEl.textContent = labelMap[top.type] || labels.note || '注释'
    jumpBtn.style.display = top.href ? 'inline-block' : 'none'
    for (let i = 0; i < entries.length; i++) {
      entries[i].container.style.display = i === entries.length - 1 ? 'block' : 'none'
    }
    void send('footnote-state', { open: true }).catch(() => {})
  }

  function cancelPending() {
    generation++
    for (const id of pendingRequests) footnoteHandler?.cancel(id)
    pendingRequests.clear()
  }

  function disposeEntry(entry) {
    entry.view.removeEventListener?.('link', onLink)
    if (entry.view.tagName?.toLowerCase() === 'foliate-view' || entry.view.renderer) {
      footnoteHandler?.dispose(entry.view)
    } else {
      entry.view.remove()
    }
    entry.container.remove()
  }

  function closeAll() {
    cancelPending()
    while (entries.length) disposeEntry(entries.pop())
    syncChrome()
  }

  function back() {
    cancelPending()
    if (entries.length <= 1) {
      closeAll()
      return
    }
    disposeEntry(entries.pop())
    syncChrome()
  }

  backBtn.addEventListener('click', back)
  closeBtn.addEventListener('click', closeAll)
  backdrop.addEventListener('click', event => {
    if (event.target === backdrop) closeAll()
  })
  copyBtn.addEventListener('click', async () => {
    const top = entries[entries.length - 1]
    const text = extractText(top?.view)
    if (!text) return
    try {
      await navigator.clipboard.writeText(text)
    } catch {
      // Fallback via native pasteboard if clipboard API is restricted
      void send('copy-text', { text }).catch(() => {})
    }
    copyBtn.textContent = labels.copied || '已复制'
    setTimeout(() => { copyBtn.textContent = labels.copy || '复制' }, 1200)
  })
  jumpBtn.addEventListener('click', () => {
    const top = entries[entries.length - 1]
    const href = top?.href
    closeAll()
    if (href) void onJumpToHref(href)
  })

  function onLink(event) {
    const detail = event.detail ?? {}
    const href = typeof detail.href === 'string' ? detail.href : ''
    const sourceView = event.currentTarget
    const isMainView = sourceView === reader
    if (!footnoteHandler || !book) return

    const activeEntry = entries.find(item => item.view === sourceView)
    const ref = activeEntry?.reference
    if (href && ref && footnoteHandler.isReturnLink(book, href, ref.index, ref.anchor)) {
      event.preventDefault()
      if (entries.length > 1) back()
      else closeAll()
      return
    }

    const mount = view => new Promise(resolve => {
      if (currentGen !== generation) {
        resolve()
        return
      }
      appearance.applyFootnoteStyles(view)
      const container = document.createElement('div')
      container.style.cssText = 'width:100%;min-height:64px;'
      view.style.cssText = 'display:block;width:100%;'
      container.append(view)
      body.append(container)
      const entry = {
        href,
        type: null,
        view,
        container,
        reference: Number.isInteger(detail.index) && detail.a ? { index: detail.index, anchor: detail.a } : null,
      }
      view.addEventListener('link', onLink)
      entries.push(entry)
      syncChrome()
      resolve()
    })

    const request = footnoteHandler.handle(book, event, mount)
    if (!request) {
      if (href) {
        event.preventDefault()
        closeAll()
        void onJumpToHref(href)
      }
      return
    }

    if (isMainView && entries.length > 0) closeAll()
    else cancelPending()

    const currentGen = generation
    const requestId = request.requestId
    if (requestId !== undefined) pendingRequests.add(requestId)
    void Promise.resolve(request).then(result => {
      if (requestId !== undefined) pendingRequests.delete(requestId)
      if (!result || result.kind === 'cancelled') return
      if (currentGen !== generation) {
        if (result.view) footnoteHandler.dispose(result.view)
        return
      }
      if (result.kind === 'fallback') {
        closeAll()
        if (href) void onJumpToHref(href)
        return
      }
      if (result.kind === 'inline') {
        const t = appearance.getFootnoteTheme()
        const noteFontSize = Math.max(13, Math.min(20, Math.round((t?.fontSize ?? 18) * 0.92)))
        const noteLineHeight = Math.max(1.5, Math.min(1.85, t?.lineHeight ?? 1.6))
        const view = document.createElement('div')
        view.textContent = result.text
        view.style.cssText = `box-sizing:border-box;padding:12px 16px;overflow-wrap:anywhere;white-space:pre-wrap;font-size:${noteFontSize}px;line-height:${noteLineHeight};`
        if (t?.fontFamily) view.style.fontFamily = t.fontFamily
        const container = document.createElement('div')
        container.style.cssText = 'width:100%;'
        container.append(view)
        body.append(container)
        entries.push({ href: '', type: result.type ?? 'footnote', view, container, reference: null })
        syncChrome()
        return
      }
      const matched = entries.find(item => item.view === result.view)
      if (matched) {
        matched.type = result.type ?? null
        const doc = result.view?.renderer?.getContents?.()?.[0]?.doc
        if (doc?.body) {
          const measured = Math.ceil(Math.max(
            doc.documentElement?.getBoundingClientRect?.().height ?? 0,
            doc.body.getBoundingClientRect?.().height ?? 0,
            doc.body.scrollHeight ?? 0,
          ))
          if (measured > 0) result.view.style.height = `${Math.min(measured + 4, Math.round(window.innerHeight * 0.68) - 44)}px`
        }
        syncChrome()
      }
    }).catch(() => {
      if (currentGen !== generation) return
      closeAll()
      if (href) void onJumpToHref(href)
    })
  }

  return {
    onLink,
    closeAll,
    isOpen: () => entries.length > 0,
  }
}

function archiveSource(archive) {
  return archive.getEntries().then(zipEntries => {
    const entries = indexEpubEntries(zipEntries)
    const textCache = createTextCache()
    const read = async (name, writer) => {
      const controller = new AbortController()
      const timer = setTimeout(() => controller.abort(), 30_000)
      try {
        return await entries.get(name)?.getData(writer, { signal: controller.signal, checkSignature: true }) ?? null
      } finally {
        clearTimeout(timer)
      }
    }
    return {
      entries: [...entries.values()],
      async loadText(name) {
        const cached = textCache.get(name)
        if (cached !== undefined) return cached
        const text = await read(name, new TextWriter())
        if (text !== null) textCache.set(name, text)
        return text
      },
      loadBlob: (name, type) => read(name, new BlobWriter(type)),
      getSize: name => entries.get(name)?.uncompressedSize ?? 0,
    }
  })
}

async function openOversizedArchive(size) {
  const chunkSize = 1024 * 1024
  class RangeUnavailable extends Error {}
  class RangeReader extends BlobReader {
    constructor() {
      super(new Blob())
      this.size = size
    }

    async readUint8Array(offset, length) {
      const end = Math.min(offset + length, this.size)
      const result = new Uint8Array(Math.max(0, end - offset))
      for (let start = offset; start < end; start += chunkSize) {
        const count = Math.min(chunkSize, end - start)
        const response = await fetch(`publication-range?offset=${start}&length=${count}`)
        if (response.status === 501) throw new RangeUnavailable()
        if (!response.ok) throw new Error(`Publication range failed (HTTP ${response.status})`)
        const bytes = new Uint8Array(await response.arrayBuffer())
        if (bytes.length !== count) throw new Error('Incomplete publication range')
        result.set(bytes, start - offset)
      }
      return result
    }
  }
  configure({ useWebWorkers: false, chunkSize })
  let archive = new ZipReader(new RangeReader())
  try {
    const source = await archiveSource(archive)
    zip = archive
    return source
  } catch (error) {
    await archive.close()
    if (!(error instanceof RangeUnavailable)) throw error
    const response = await fetch('publication-download')
    if (!response.ok) throw new Error(`Publication download failed (HTTP ${response.status})`)
    archive = new ZipReader(new BlobReader(await response.blob()))
    try {
      const source = await archiveSource(archive)
      zip = archive
      return source
    } catch (error) {
      await archive.close()
      throw error
    }
  }
}

async function openArchive() {
  const conversion = window.publicationInput.conversion
  if (!conversion && window.publicationInput.localArchiveSize > 0) {
    try {
      return { source: await openOversizedArchive(window.publicationInput.localArchiveSize) }
    } catch {}
  }
  const response = await fetch('publication')
  if (!response.ok) throw new Error('Publication request failed')
  let publication = await response.blob()
  const { normalizeTitle } = window.publicationInput
  let sourceMetadata
  if (conversion) {
    sourceMetadata = buildTxtFileMetadataSource(conversion.fileName, normalizeTitle, true)
    const result = await prepareLocalTxt(publication, conversion.fileName, sourceMetadata.values.title ?? conversion.title,
      conversion.contentRevision ?? conversion.id, window.publicationInput.tocRule)
    publication = result.publication
    await persist('epub', result.publication)
    await persist('text', result.normalizedText)
    await persist('facts', new Blob([JSON.stringify(result.source)]))
    if (window.publicationInput.conversionOnly) return { conversionOnly: true }
  }

  configure({ useWebWorkers: false })
  zip = new ZipReader(new BlobReader(publication))
  return { source: await archiveSource(zip), sourceMetadata }
}

async function loadPublication() {
  const { normalizeTitle, fileName, online, chineseConversion, active, replacements = [] } = window.publicationInput
  prefetchActive = active
  const remote = online ? await openNativeReaderContent(fetch, openOversizedArchive) : null
  const { source, sourceMetadata, conversionOnly } = remote ? { source: remote } : await openArchive()
  publicationSource = source
  if (conversionOnly) {
    await send('validated', { metadata: {} })
    return
  }
  book = await new EPUB(source).init()
  if (window.publicationInput.wordCountOnly) {
    const wordCount = await countEpubWords(book)
    await send('validated', { metadata: { wordCount } })
    return
  }
  if (remote) book.transformTarget.addEventListener('load', ({ detail }) => {
    const url = remote.nativeMediaTarget(detail.href)
    if (url) detail.url = url
  })
  const convert = chineseConversion === 'simplified' || chineseConversion === 'traditional'
    ? await getChineseConverter(chineseConversion) : null
  let workerURL
  if (replacements.some(rule => rule.isRegex)) {
    workerURL = await fetch('reader-replacement-worker.js').then(response => response.blob())
      .then(blob => URL.createObjectURL(new Blob([blob], { type: 'text/javascript' })))
    window.addEventListener('pagehide', () => URL.revokeObjectURL(workerURL), { once: true })
  }
  const worker = () => new Worker(workerURL)
  const reflowable = window.publicationInput.format === 'epub' && book.rendition?.layout !== 'pre-paginated'
  if (reflowable) appearance.setEpubChapterMetrics(createEpubChapterMetrics(book))
  const cleanReading = Boolean(window.publicationInput.cleanReading) && reflowable
  if (cleanReading) book.transformTarget.addEventListener('load', ({ detail }) => {
    if (!shouldSkipCleanReadingResource(detail.type, detail.href)) return
    detail.allow = true
    detail.url = 'data:text/plain,'
  })
  function normalizeStyles(source, type) {
    const options = { responsiveWidth: true, darkTheme: darkAnnotationTheme, verticalWriting: /(?:-epub-)?writing-mode\s*:\s*vertical-(?:rl|lr)\b/i.test(source) }
    return type === 'text/css'
      ? transformEpubStylesheet(source, 0, 0, 1, options)
      : transformEpubMarkup(source, 0, 0, 1, options)
  }
  const rewrite = async (markup, type, href) => {
    const secured = securePublicationMarkup(markup, type)
    const safe = reflowable
      ? (cleanReading ? sanitizeCleanReadingMarkup(secured, type) : normalizeStyles(secured, type))
      : secured
    const replaced = replacements.length ? await applyReplacementsWithWorker(worker, safe, replacements, type, href) : safe
    if (!convert) return replaced
    const doc = new DOMParser().parseFromString(replaced, type)
    return doc.querySelector('parsererror') ? replaced : new XMLSerializer().serializeToString(convertPublicationText(doc, convert))
  }
  if (convert || replacements.length) {
    const titleRules = replacements.filter(rule => (rule.effectiveEnabled ?? rule.enabled) && rule.matchType === 'pattern' && rule.applyTo !== 'content')
    if (book.toc?.length) {
      const labels = []
      const collect = items => {
        for (const item of items ?? []) {
          if (typeof item.label === 'string') labels.push(item.label)
          collect(item.subitems)
        }
      }
      if (titleRules.length) collect(book.toc)
      const replaced = titleRules.length && labels.length
        ? await applyTitleReplacementsWithWorker(labels, titleRules, worker)
        : null
      let index = 0
      const apply = items => items?.map(item => {
        let label = item.label
        if (typeof label === 'string') {
          if (replaced) label = replaced[index++]
          if (convert) label = convert(label)
        }
        return { ...item, label, subitems: apply(item.subitems) }
      })
      book.toc = apply(book.toc)
    }
    for (const section of book.sections) {
      const createDocument = section.createDocument
      if (createDocument) section.createDocument = async () => {
        const doc = await createDocument.call(section)
        if (!doc) return doc
        const type = doc.contentType === 'text/html' ? 'text/html' : 'application/xhtml+xml'
        const markup = new XMLSerializer().serializeToString(doc)
        return new DOMParser().parseFromString(await rewrite(markup, type, section.id), type)
      }
    }
  }

  book.transformTarget.addEventListener('data', ({ detail }) => {
    if (!['application/xhtml+xml', 'text/html', 'image/svg+xml'].includes(detail.type)
      && !(reflowable && detail.type === 'text/css')) return
    detail.data = Promise.resolve(detail.data).then(source => {
      if (typeof source !== 'string') return source
      if (detail.type === 'text/css') return cleanReading ? '' : normalizeStyles(source, detail.type)
      if (detail.type === 'image/svg+xml') return securePublicationMarkup(source, detail.type)
      return rewrite(source, detail.type, detail.name)
    })
  })

  if (window.publicationInput.validatingImport) {
    await reader.open(book)
    await reader.init({ showTextStart: true })
    if (!reader.lastLocation?.cfi) throw new Error('No readable page')
    const metadata = sourceMetadata ?? publicationMetadata(book.metadata ?? {}, fileName, normalizeTitle)
    await send('validated', { metadata: metadata.values })
    return
  }

  let position
  let loaded = false
  let navigationKind
  let bookmarks
  let lastBookmarkState
  function bookmarkState() {
    const cfi = reader.lastLocation?.cfi
    if (!bookmarks || !cfi) return null
    const id = findCurrentBookmark(bookmarks, cfi, CFI)?.id ?? null
    return { cfi, id, canToggle: !navigationKind }
  }
  function publishBookmarkState() {
    const state = bookmarkState()
    if (!state || (state.cfi === lastBookmarkState?.cfi && state.id === lastBookmarkState.id
      && state.canToggle === lastBookmarkState.canToggle)) return
    lastBookmarkState = state
    void send('bookmark-state', state).catch(() => {})
  }
  let gestureAt = -Infinity
  let touchOrigin = null
  const autoEvents = new EventTarget()
  const publishAutoEvent = (event, detail) => autoEvents.dispatchEvent(new CustomEvent(event, { detail }))
  const observeGesture = event => {
    if (!event.isTrusted) return
    if (event.type === 'wheel') {
      gestureAt = performance.now()
      publishAutoEvent('userInteraction')
      return
    }
    if (event.type === 'touchstart') {
      const touch = event.touches?.[0]
      touchOrigin = touch ? { x: touch.screenX, y: touch.screenY, dragged: false } : null
      return
    }
    if (event.type === 'touchmove') {
      const touch = event.touches?.[0]
      if (!touch) return
      if (!touchOrigin) {
        touchOrigin = { x: touch.screenX, y: touch.screenY, dragged: false }
        return
      }
      if (!touchOrigin.dragged && Math.hypot(touch.screenX - touchOrigin.x, touch.screenY - touchOrigin.y) < 10) {
        return
      }
      touchOrigin.dragged = true
      gestureAt = performance.now()
      publishAutoEvent('userInteraction')
      return
    }
    if (event.type === 'touchend' || event.type === 'touchcancel') {
      const dragged = Boolean(touchOrigin?.dragged)
      touchOrigin = null
      if (!dragged) return
      gestureAt = performance.now()
      publishAutoEvent('userInteractionEnd')
    }
  }
  const jumpThreshold = Math.min(0.02, 2 / Math.max(1, book.sections.length))
  let lastRelocatePos
  let mediaOverlayStatus = 'stopped'
  let mediaOverlayPreparing = false
  let mediaOverlayRequest = 0
  let activeMediaOverlayTitle = ''
  let bgAudio = null
  let bgAudioUrl = null
  const stopBgAudio = () => {
    if (bgAudio) {
      bgAudio.pause()
      bgAudio.src = ''
      bgAudio = null
    }
    if (bgAudioUrl) {
      URL.revokeObjectURL(bgAudioUrl)
      bgAudioUrl = null
    }
    mediaOverlayStatus = 'stopped'
    activeMediaOverlayTitle = ''
  }
  const currentSectionMediaTitle = idx => {
    const doc = reader.renderer?.getContents?.()?.find(item => item.index === idx)?.doc
    const heading = doc?.querySelector?.('.musicname, h1, h2, h3')?.textContent?.trim()
    return (heading || reader.lastLocation?.tocItem?.label || '').trim()
  }
  const resolveSmilAudioHref = async section => {
    const smilHref = section?.mediaOverlay?.href
    if (!smilHref) return null
    const xml = await source.loadText(smilHref)
    if (!xml) return null
    const doc = new DOMParser().parseFromString(xml, 'application/xml')
    const audioEl = doc.querySelector('audio[src]')
    const rawSrc = audioEl?.getAttribute('src')?.trim()
    if (!rawSrc) return null
    const root = 'https://book.local'
    const url = new URL(rawSrc, `${root}/${smilHref.replace(/^\/+/, '')}`)
    if (url.origin !== root) return null
    return decodeURIComponent(url.pathname.slice(1).replace(/%2f/gi, '%252f'))
  }
  const publishMediaOverlayState = () => {
    const currentIdx = reader.lastLocation?.section?.current
    const section = typeof currentIdx === 'number' ? book.sections?.[currentIdx] : null
    const available = Boolean(section?.mediaOverlay)
    const label = mediaOverlayStatus !== 'stopped' && activeMediaOverlayTitle
      ? activeMediaOverlayTitle
      : (available ? currentSectionMediaTitle(currentIdx) : '')
    void send('media-overlay-state', {
      available,
      playing: mediaOverlayStatus === 'playing',
      loading: mediaOverlayPreparing,
      paused: mediaOverlayStatus === 'paused',
      label,
    }).catch(() => {})
  }
  window.addEventListener('pagehide', stopBgAudio, { once: true })
  reader.addEventListener('relocate', ({ detail }) => {
    appearance.updateMarginals()
    const chapterIndex = detail.section?.current
    const r = reader.renderer
    const scrolled = r?.getAttribute?.('flow') === 'scrolled'
    const start = scrolled && Number.isFinite(r?.start) ? r.start : undefined
    const page = !scrolled && Number.isFinite(detail.chapterLocation?.current) ? detail.chapterLocation.current : undefined
    let movedScreens = 0
    if (lastRelocatePos) {
      if (chapterIndex !== undefined && lastRelocatePos.chapterIndex !== undefined && chapterIndex !== lastRelocatePos.chapterIndex) {
        movedScreens = 1
      } else if (start !== undefined && lastRelocatePos.start !== undefined && r?.size > 0) {
        movedScreens = Math.abs(start - lastRelocatePos.start) / r.size
      } else if (page !== undefined && lastRelocatePos.page !== undefined) {
        movedScreens = Math.abs(page - lastRelocatePos.page)
      }
    }
    if (lastRelocatePos && chapterIndex !== lastRelocatePos.chapterIndex
        && !activeInlineMedia?.webkitDisplayingFullscreen
        && activeInlineMedia?.ownerDocument.fullscreenElement !== activeInlineMedia) activeInlineMedia?.pause()
    lastRelocatePos = { chapterIndex, start, page }
    if (loaded && navigationKind !== 'jump') historyAutoHide?.trackRelocate(movedScreens, chapterIndex)
    const interactive = performance.now() - gestureAt < 1800
      && ['scroll', 'container-scroll', 'snap', 'page'].includes(detail.reason)
    const jump = detail.reason === 'navigation' || (interactive && Math.abs(detail.fraction - position?.fraction) > jumpThreshold)
    const activity = navigationKind ?? (autoReading?.getSnapshot().status === 'running' && !interactive
      ? 'passive' : jump ? 'jump' : interactive ? 'continuous' : 'passive')
    position = { position: detail.cfi, fraction: detail.fraction, chapter: detail.tocItem?.label, chapterHref: detail.tocItem?.href,
      activity, atBookEnd: reader.renderer?.atEnd === true }
    if (loaded && position.position) {
      void send('position', position).catch(() => {})
      publishBookmarkState()
      publishMediaOverlayState()
      schedulePrefetch()
    }
  })
  const selectionTextOffset = (doc, range) => {
    const skipped = new Set(['SCRIPT', 'STYLE', 'HEAD'])
    const isSkipped = node => {
      let ancestor = node.parentElement
      while (ancestor) {
        if (skipped.has(ancestor.tagName.toUpperCase())) return true
        ancestor = ancestor.parentElement
      }
      return false
    }
    let targetNode = null
    let localOffset = 0
    if (range.startContainer.nodeType === 3) {
      targetNode = range.startContainer
      localOffset = range.startOffset
    } else {
      const startChild = range.startContainer.childNodes?.[range.startOffset] ?? range.startContainer
      const startWalker = doc.createTreeWalker(doc, 4)
      startWalker.currentNode = startChild
      let next = startChild.nodeType === 3 ? startChild : startWalker.nextNode()
      while (next && isSkipped(next)) next = startWalker.nextNode()
      targetNode = next
      localOffset = 0
    }
    if (!targetNode || isSkipped(targetNode)) return null
    const walker = doc.createTreeWalker(doc, 4)
    let offset = 0
    let node = walker.nextNode()
    while (node) {
      if (!isSkipped(node)) {
        if (node === targetNode) return offset + localOffset
        offset += node.nodeValue?.length ?? 0
      }
      node = walker.nextNode()
    }
    return null
  }
  let nativeSelectionDocument
  const selectionGeometry = (doc, range, rawSelection = null) => {
    const frame = doc?.defaultView?.frameElement?.getBoundingClientRect?.()
    const offsetX = frame ? frame.left : 0
    const offsetY = frame ? frame.top : 0
    const clientRects = Array.from(range?.getClientRects?.() ?? [])
      .filter(r => r.width >= 2 && r.height >= 2)
      .map(r => ({
        x: offsetX + r.left,
        y: offsetY + r.top,
        width: r.width,
        height: r.height,
      }))
    let rect = null
    if (clientRects.length > 0) {
      let minX = clientRects[0].x
      let minY = clientRects[0].y
      let maxX = clientRects[0].x + clientRects[0].width
      let maxY = clientRects[0].y + clientRects[0].height
      for (let i = 1; i < clientRects.length; i++) {
        const r = clientRects[i]
        if (r.x < minX) minX = r.x
        if (r.y < minY) minY = r.y
        if (r.x + r.width > maxX) maxX = r.x + r.width
        if (r.y + r.height > maxY) maxY = r.y + r.height
      }
      rect = { x: minX, y: minY, width: maxX - minX, height: maxY - minY }
    } else {
      const box = range?.getBoundingClientRect?.()
      if (box && (box.width > 0 || box.height > 0)) {
        rect = {
          x: offsetX + box.left,
          y: offsetY + box.top,
          width: box.width,
          height: box.height,
        }
      }
    }
    const first = clientRects[0] ?? rect
    const last = clientRects[clientRects.length - 1] ?? rect
    const multiline = Boolean(
      first && last && clientRects.length > 1 &&
      Math.abs(last.y - first.y) > Math.min(first.height, last.height) * 0.5
    )
    let backward = false
    if (rawSelection?.focusNode && doc?.createRange) {
      try {
        const focus = doc.createRange()
        focus.setStart(rawSelection.focusNode, rawSelection.focusOffset)
        focus.collapse(true)
        backward = focus.compareBoundaryPoints(Range.START_TO_START, range) === 0
      } catch {}
    }
    const preferBelow = Boolean(rawSelection && multiline && !backward)
    const focusRect = (preferBelow ? last : first) ?? rect
    const element = range?.startContainer?.nodeType === 1 ? range.startContainer : range?.startContainer?.parentElement
    const computedStyle = element && doc?.defaultView?.getComputedStyle?.(element)
    const fontSize = parseFloat(computedStyle?.fontSize) || 18
    const parsedLineHeight = parseFloat(computedStyle?.lineHeight)
    const lineHeight = Number.isFinite(parsedLineHeight) ? parsedLineHeight : fontSize * 1.5
    return {
      rect,
      focusRect,
      lineHeight,
      fontSize,
      preferBelow,
      isNative: Boolean(rawSelection),
    }
  }
  const selection = (doc, index) => {
    const value = doc.getSelection()
    const text = value?.toString().trim()
    if (!value?.rangeCount || value.isCollapsed || !text) {
      if (doc !== nativeSelectionDocument) return
      nativeSelectionDocument = null
      void send('selection').catch(() => {})
      return
    }
    nativeSelectionDocument = doc
    const range = value.getRangeAt(0)
    publishAutoEvent('textSelectionStart')
    const cfi = reader.getCFI(index, range)
    const geometry = selectionGeometry(doc, range, value)
    const spineHref = typeof book.sections?.[index]?.id === 'string' ? book.sections[index].id : null
    const textOffset = selectionTextOffset(doc, range)
    void send('selection', {
      cfi,
      text,
      chapter: position?.chapter,
      rect: geometry.rect,
      geometry,
      spineHref,
      textOffset,
    }).catch(() => {})
  }
  reader.addEventListener('load', ({ detail: { doc, index } }) => {
    applyTtsHighlightVars(doc?.documentElement)
    if (doc && !reader.isFixedLayout) {
      if (window.publicationInput.format === 'txt') {
        doc.body?.querySelector(':scope > h1:first-child')?.setAttribute('data-bd-chapter-title', '')
      } else {
        const label = reader.getProgressOf(index)?.tocItem?.label
        if (typeof label === 'string') markEpubChapterTitle(doc, label)
      }
    }
    doc?.addEventListener('selectionchange', () => selection(doc, index))
    for (const anchor of doc?.querySelectorAll('a.duokan-footnote:not([href])') ?? []) {
      const alt = anchor.querySelector('img[alt]')?.getAttribute('alt')?.trim()
      if (!alt) continue
      anchor.setAttribute('data-bd-inline-footnote', '')
      anchor.setAttribute('data-bd-footnote-marker', '')
      anchor.addEventListener('click', event => {
        event.preventDefault()
        event.stopPropagation()
        footnoteOverlay?.onLink({
          currentTarget: reader,
          detail: { a: anchor, href: '', index },
          preventDefault: () => event.preventDefault(),
        })
      })
    }
    prepareInlineMedia(doc, book.sections[index], index, remote?.nativeMediaTarget)
    for (const name of ['touchstart', 'touchmove', 'touchend', 'touchcancel', 'wheel']) {
      doc?.addEventListener(name, observeGesture, { passive: true, capture: true })
    }
  })
  reader.addEventListener('click-view', ({ detail: { x } }) => {
    const ratio = x / (window.innerWidth || 1)
    const zone = ratio < 0.28 ? 'left' : ratio > 0.72 ? 'right' : 'center'
    void send('tap', { zone }).catch(() => {})
  })
  reader.addEventListener('open-media', ({ detail }) => {
    const x = typeof detail?.x === 'number' ? detail.x : (window.innerWidth || 1) * 0.5
    const ratio = x / (window.innerWidth || 1)
    const zone = ratio < 0.28 ? 'left' : ratio > 0.72 ? 'right' : 'center'
    void send('tap', { zone }).catch(() => {})
  })
  reader.addEventListener('draw-annotation', ({ detail: { draw, annotation, doc, range } }) => {
    const colors = { yellow: '#eab308', red: '#ef4444', purple: '#a855f7', blue: '#3b82f6', green: '#22c55e' }
    const color = /^#[\da-f]{6}$/i.test(annotation.color) ? annotation.color : colors[annotation.color] ?? '#eab308'
    const { Overlayer } = globalThis.FoliateReader
    const element = range?.startContainer?.nodeType === 1 ? range.startContainer : range?.startContainer?.parentElement
    const computedStyle = element && doc?.defaultView?.getComputedStyle(element)
    const writingMode = computedStyle?.writingMode
    const fontSize = parseFloat(computedStyle?.fontSize) || 18
    const parsedLineHeight = parseFloat(computedStyle?.lineHeight)
    const lineGap = Number.isFinite(parsedLineHeight) ? Math.max(0, (parsedLineHeight - fontSize) / 2) : fontSize * 0.25
    const inkOffset = Math.max(0, Math.min(3, lineGap * 0.45))
    if (annotation.type === 'idea-focus') {
      const focusColor = annotation.isFriend
        ? (darkAnnotationTheme ? '#e5e7eb' : '#4b5563')
        : (darkAnnotationTheme ? '#facc15' : '#b45309')
      draw(Overlayer.ink, {
        color: focusColor,
        style: 'dashed',
        writingMode,
        opacity: 1,
        offset: inkOffset,
        thicknessScale: 1.35,
      })
      return
    }
    if (annotation.type === 'note') {
      draw(Overlayer.ink, {
        color,
        style: 'dashed',
        writingMode,
        opacity: darkAnnotationTheme ? 0.85 : 0.68,
        offset: inkOffset,
      })
    } else if (annotation.style === 'highlight') {
      draw(Overlayer.highlight, manualHighlightOptions(color, darkAnnotationTheme, writingMode))
    } else {
      draw(Overlayer.ink, { color, style: annotation.style, writingMode, offset: inkOffset })
    }
  })
  reader.addEventListener('show-annotation', ({ detail: { value, range, index, rect: hitRect, hits } }) => {
    const rawHits = Array.isArray(hits) && hits.length ? hits : [{ value, range, rect: hitRect, distance: 0 }]
    const markByValue = new Map(paintedMarks.map(mark => [mark.value, mark]))
    const resolved = []
    const seen = new Set()
    for (const hit of rawHits) {
      const mark = markByValue.get(hit?.value)
      if (!mark || !hit?.range || seen.has(mark.value)) continue
      seen.add(mark.value)
      const separator = mark.value.lastIndexOf('|')
      if (separator <= 0) continue
      const cfi = mark.value.slice(0, separator)
      const annotationId = mark.value.slice(separator + 1)
      const doc = hit.range.startContainer.ownerDocument
      const hitBox = hit.rect && (hit.rect.width > 0 || hit.rect.height > 0) ? hit.rect : null
      const rangeBox = hit.range.getBoundingClientRect()
      const box = (rangeBox && (rangeBox.width > 0 || rangeBox.height > 0)) ? rangeBox : hitBox
      const frame = doc?.defaultView?.frameElement?.getBoundingClientRect?.()
      const rect = box ? {
        x: (frame ? frame.left : 0) + box.left,
        y: (frame ? frame.top : 0) + box.top,
        width: box.right - box.left,
        height: box.bottom - box.top,
      } : null
      const text = hit.range.toString().trim()
      const spineHref = typeof index === 'number' && typeof book.sections?.[index]?.id === 'string'
        ? book.sections[index].id
        : null
      const textOffset = selectionTextOffset(doc, hit.range)
      const geometry = selectionGeometry(doc, hit.range, null)
      resolved.push({
        annotationId,
        cfi,
        type: mark.type,
        own: mark.own !== '0',
        text: text || ' ',
        textLength: text.length,
        rect: rect ?? geometry.rect,
        geometry: {
          ...geometry,
          rect: rect ?? geometry.rect,
          focusRect: geometry.focusRect ?? rect,
        },
        spineHref,
        textOffset,
        distance: typeof hit.distance === 'number' ? hit.distance : 0,
        doc,
      })
    }
    if (!resolved.length) return
    nativeSelectionDocument = null
    resolved[0].doc?.getSelection()?.removeAllRanges()

    const ideaHits = resolved
      .filter(item => item.type === 'note')
      .sort((a, b) => {
        if (a.textLength !== b.textLength) return a.textLength - b.textLength
        if (a.own !== b.own) return a.own ? -1 : 1
        return a.distance - b.distance
      })
    const highlightHits = resolved
      .filter(item => item.type !== 'note')
      .sort((a, b) => {
        if (a.textLength !== b.textLength) return a.textLength - b.textLength
        return a.distance - b.distance
      })

    if (ideaHits.length > 0) {
      const serializeHit = item => ({
        id: item.annotationId,
        cfi: item.cfi,
        text: item.text,
        rect: item.rect,
        spineHref: item.spineHref,
        textOffset: item.textOffset,
        isFriend: !item.own,
      })
      void send('idea-hit', {
        ideas: ideaHits.map(serializeHit),
        highlights: highlightHits.map(serializeHit),
        chapter: position?.chapter,
      }).catch(() => {})
      return
    }

    const primary = highlightHits[0]
    if (!primary) return
    void send('selection', {
      cfi: primary.cfi,
      text: primary.text,
      chapter: position?.chapter,
      rect: primary.rect,
      geometry: primary.geometry,
      spineHref: primary.spineHref,
      textOffset: primary.textOffset,
      annotationId: primary.annotationId,
    }).catch(() => {})
  })
  reader.addEventListener('create-overlay', ({ detail: { index } }) => {
    paintSearchHits(new Set([index]))
    if (searchHighlightsVisible && activeSearchMark) void reader.addAnnotation(activeSearchMark).catch(() => {})
    for (const mark of paintedMarks) void reader.addAnnotation(mark).catch(() => {})
    if (focusedIdeaMark) void reader.addAnnotation(focusedIdeaMark).catch(() => {})
    void appearance.refresh()
  })
  reader.addEventListener('external-link', event => event.preventDefault())
  let footnoteOverlay
  const sendHistory = () => void send('navigation-history', {
    canGoBack: jumpHistory.canBack(),
    canGoForward: jumpHistory.canForward(),
  }).catch(() => {})
  historyAutoHide = createHistoryAutoHide(() => {
    jumpHistory.clear()
    sendHistory()
  })
  async function jumpToBookLink(href, searchMatch = false, recordHistory = true) {
    const departure = reader.lastLocation?.cfi
    const hit = searchHits.get(href)
    const generation = searchGeneration
    let matchCFI = null
    if (searchMatch && !hit) return false
    const result = await navigate('jump', async () => {
      if (!hit) return reader.goTo(href)
      await reader.renderer.goTo({
        index: hit.sectionIndex,
        anchor: doc => {
          const range = resolveSearchRange(prepareSearchDocument(doc), hit)
          if (range) matchCFI = reader.getCFI(hit.sectionIndex, range)
          return range ?? 0
        },
      })
      return true
    })
    if (searchMatch && result && generation === searchGeneration) {
      const previous = activeSearchMark
      activeSearchMark = matchCFI ? { value: `foliate-search-active:${matchCFI}` } : null
      if (previous) await reader.deleteAnnotation(previous)
      if (searchHighlightsVisible && activeSearchMark) await reader.addAnnotation(activeSearchMark)
    }
    const arrived = reader.lastLocation?.cfi
    if (result && departure && arrived && arrived !== departure) {
      if (recordHistory) {
        jumpHistory.push(departure)
        sendHistory()
      }
      historyAutoHide.reset()
    }
    return !!result
  }
  async function jumpToReplacement(href, textOffset, replacement) {
    if (typeof textOffset !== 'number' || !Number.isFinite(textOffset) || textOffset < 0) {
      return jumpToBookLink(href)
    }
    const resolved = book?.resolveHref?.(href)
    const sectionIndex = resolved?.index ?? (book?.sections ?? []).findIndex(section => section?.id === href)
    if (sectionIndex < 0) return jumpToBookLink(href)
    const departure = reader.lastLocation?.cfi
    const result = await navigate('jump', async () => {
      await reader.renderer.goTo({
        index: sectionIndex,
        anchor: doc => textContentRangeNearOffset(doc, replacement ?? '', textOffset) ?? 0,
      })
      return true
    })
    const arrived = reader.lastLocation?.cfi
    if (result && departure && arrived && arrived !== departure) {
      jumpHistory.push(departure)
      sendHistory()
      historyAutoHide.reset()
    }
    return !!result
  }
  async function countReplacements(rules) {
    if (!book || !publicationSource?.loadText) return { counts: {}, complete: false }
    const patternRules = (rules ?? []).filter(rule => rule && rule.id && rule.pattern)
    if (!patternRules.length) return { counts: {}, complete: true }
    const counts = Object.fromEntries(patternRules.map(rule => [rule.id, 0]))
    const sections = (book.sections ?? []).filter(section => section?.id && section.linear !== 'no')
    let incomplete = false
    for (const section of sections) {
      let markup
      try {
        markup = await publicationSource.loadText(section.id)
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
    return { counts, complete: !incomplete }
  }
  footnoteOverlay = createFootnoteOverlay(jumpToBookLink)
  reader.addEventListener('link', footnoteOverlay.onLink)
  await reader.open(book)
  reader.renderer.setAttribute('native-inline-media', '')
  for (const name of ['touchstart', 'touchmove', 'touchend', 'touchcancel', 'wheel']) {
    reader.renderer.addEventListener(name, observeGesture, { passive: true, capture: true })
  }
  reader.renderer.setAttribute('max-column-count', '1')
  if (!reader.isFixedLayout) {
    reader.renderer.setAttribute('native-gutter-limit', window.publicationInput.isPad ? '120' : '44')
    reader.renderer.addEventListener('native-gutter-limit', ({ detail: limit }) => {
      void send('native-gutter-limit', { limit }).catch(() => {})
    })
  }
  applyTtsHighlightVars(reader.renderer)
  const layout = await appearance.apply(window.publicationInput.appearance, false)
  if (layout) await send('appearance-layout', { layout })
  reader.renderer.setPageBufferActive?.(prefetchActive && !document.hidden)
  let sectionLoadGeneration
  let sectionLoadTimer
  let sectionLoadingVisible = false
  let failedNavigation
  let publicationReady = false
  window.addEventListener('pagehide', () => clearTimeout(sectionLoadTimer), { once: true })
  reader.renderer.addEventListener('cover-load', ({ detail: { index, generation, state, cover } }) => {
    if (state === 'loading') {
      sectionLoadGeneration = generation
      clearTimeout(sectionLoadTimer)
      const showLoading = () => {
        sectionLoadingVisible = true
        void send('section-loading', { loading: true, cover }).catch(() => {})
      }
      if (!publicationReady || sectionLoadingVisible) showLoading()
      else sectionLoadTimer = setTimeout(showLoading, 350)
      return
    }
    if (generation !== sectionLoadGeneration) return
    if (state === 'failed' && publicationReady && !navigationKind) {
      failedNavigation = { kind: 'continuous', operation: () => reader.goTo(index) }
      void send('navigation-failed').catch(() => {})
    }
    if (state === 'finished') {
      sectionLoadGeneration = undefined
      clearTimeout(sectionLoadTimer)
      if (sectionLoadingVisible) {
        sectionLoadingVisible = false
        void send('section-loading', { loading: false }).catch(() => {})
      }
    }
  })
  const progress = getProgressRestoreTarget(window.publicationInput.progress)
  const lastLocation = progress.contentCfi || (progress.fraction === undefined ? window.publicationInput.position : '')
  await reader.init({ lastLocation, showTextStart: true })
  if (!lastLocation && progress.fraction !== undefined) await reader.goToFraction(progress.fraction)
  if (!reader.lastLocation?.cfi) throw new Error('No readable page')
  nextSection = remote?.prefetchSections(book.sections)
  let fixedScale = 1

  async function navigate(kind, operation) {
    if (navigationKind) return
    failedNavigation = undefined
    if (speechActive && kind !== 'passive') stopSpeech()
    navigationKind = kind
    publishBookmarkState()
    if (kind !== 'passive') publishAutoEvent('userJump')
    publishAutoEvent('navigatePending', { pending: true })
    try {
      return await operation()
    } catch (error) {
      if (error?.name !== 'AbortError' && kind !== 'passive') {
        failedNavigation = { kind, operation }
        await send('navigation-failed').catch(() => {})
      }
      if (kind === 'passive') throw error
    } finally {
      navigationKind = undefined
      publishBookmarkState()
      publishAutoEvent('navigatePending', { pending: false })
    }
  }

  const autoPreferences = { mode: 'timed', speed: 30, readingMode: reader.renderer.scrolled && !reader.isFixedLayout ? 'scroll' : 'page' }
  autoReading = new AutoReadingController({
    on: (name, listener) => {
      const callback = event => listener(event.detail)
      autoEvents.addEventListener(name, callback)
      return () => autoEvents.removeEventListener(name, callback)
    },
    isAtEnd: () => reader.renderer?.atEnd === true,
    setAutoReadingActive: () => {},
    scrollByPixels: async distance => {
      if (navigationKind) return true
      return await navigate('passive', () => reader.renderer.scrollByPixels(distance))
    },
    scrollByPages: () => navigate('passive', () => reader.next(autoPreferences.readingMode === 'scroll'
      ? Math.round(reader.renderer.size * 0.92) : undefined)),
  }, autoPreferences)
  autoReading.subscribe(() => void send('auto-reading-state', autoReading.getSnapshot()).catch(() => {}))

  window.bookdockReader = {
    bookmarkAction: ({ cfi, id, label }) => {
      const state = bookmarkState()
      if (!state?.canToggle || state.cfi !== cfi || state.id !== id) return null
      if (id) return { id }
      const { range, tocItem } = reader.lastLocation
      let contextText = ''
      if (range) {
        try { contextText = bookmarkContext(range, BOOKMARK_CONTEXT_MAX_LENGTH) } catch {}
      }
      return {
        cfi,
        text: defaultBookmarkTitle(contextText, tocItem?.label, label),
        contextText: contextText || null,
        chapter: tocItem?.label ?? null,
        chapterHref: tocItem?.href?.length <= 2000 ? tocItem.href : null,
      }
    },
    bookmarks: values => {
      bookmarks = values
      publishBookmarkState()
    },
    setWordsPerMinute: value => appearance.setWordsPerMinute(value),
    previous: () => navigate('continuous', () => reader.prev()),
    next: () => navigate('continuous', () => reader.next()),
    fixedLayoutZoom: (action, scale) => {
      if (!reader.isFixedLayout || !Number.isFinite(scale)) return
      const renderer = reader.renderer
      const next = Math.max(1, Math.min(4, fixedScale * scale))
      if (action === 'preview') renderer.pinchZoom(next / fixedScale)
      else {
        renderer.pinchEnd()
        if (action === 'commit') fixedScale = next
        renderer.setAttribute('scale-factor', String(fixedScale * 100))
      }
    },
    chapter: href => jumpToBookLink(href),
    jumpToReplacement: (href, textOffset, replacement) => jumpToReplacement(href, textOffset, replacement),
    countReplacements: rules => countReplacements(rules),
    retryNavigation: () => {
      const pending = failedNavigation
      if (pending) return navigate(pending.kind, pending.operation)
    },
    searchMatch: (href, recordHistory = true) => jumpToBookLink(href, true, recordHistory),
    fraction: value => navigate('jump', () => reader.goToFraction(value)),
    goBack: async () => {
      const target = jumpHistory.back(reader.lastLocation?.cfi ?? '')
      if (!target) { historyAutoHide?.reset(); sendHistory(); return }
      await navigate('jump', () => reader.goTo(target))
      historyAutoHide?.reset()
      sendHistory()
    },
    goForward: async () => {
      const target = jumpHistory.forward(reader.lastLocation?.cfi ?? '')
      if (!target) { historyAutoHide?.reset(); sendHistory(); return }
      await navigate('jump', () => reader.goTo(target))
      historyAutoHide?.reset()
      sendHistory()
    },
    closeFootnote: () => footnoteOverlay?.closeAll(),
    mediaOverlay: async action => {
      if (action === 'toggle') {
        if (mediaOverlayStatus === 'playing' && bgAudio) {
          bgAudio.pause()
          mediaOverlayStatus = 'paused'
        } else if (mediaOverlayStatus === 'paused' && bgAudio) {
          await bgAudio.play().catch(() => {
            stopBgAudio()
            void send('inline-media-failed').catch(() => {})
          })
          if (bgAudio) mediaOverlayStatus = 'playing'
        } else {
          const idx = reader.lastLocation?.section?.current ?? 0
          const section = book.sections?.[idx]
          if (!section?.mediaOverlay) return
          await autoReading.stop()
          if (speechActive) stopSpeech()
          pauseInlineMedia()
          if (mediaOverlayPreparing) return
          const request = ++mediaOverlayRequest
          mediaOverlayPreparing = true
          publishMediaOverlayState()
          let blob
          try {
            const audioHref = await resolveSmilAudioHref(section)
            blob = audioHref ? await source.loadBlob(audioHref) : null
          } catch {
            blob = null
          } finally {
            if (request === mediaOverlayRequest) {
              mediaOverlayPreparing = false
              publishMediaOverlayState()
            }
          }
          if (request !== mediaOverlayRequest) return
          if (!blob) {
            void send('inline-media-failed').catch(() => {})
            return
          }
          stopBgAudio()
          activeMediaOverlayTitle = currentSectionMediaTitle(idx)
          bgAudioUrl = URL.createObjectURL(blob)
          const audio = new Audio(bgAudioUrl)
          bgAudio = audio
          audio.addEventListener('ended', () => {
            if (bgAudio !== audio) return
            stopBgAudio()
            publishMediaOverlayState()
          })
          audio.addEventListener('error', () => {
            if (bgAudio !== audio) return
            stopBgAudio()
            publishMediaOverlayState()
            void send('inline-media-failed').catch(() => {})
          })
          mediaOverlayStatus = 'playing'
          publishMediaOverlayState()
          await audio.play().catch(() => {
            if (bgAudio !== audio) return
            stopBgAudio()
            void send('inline-media-failed').catch(() => {})
          })
        }
      } else if (action === 'pause' || action === 'stop') {
        mediaOverlayRequest++
        mediaOverlayPreparing = false
        if (action === 'stop') stopBgAudio()
        else if (bgAudio && mediaOverlayStatus === 'playing') {
          bgAudio.pause()
          mediaOverlayStatus = 'paused'
        }
      }
      publishMediaOverlayState()
    },
    speech: async ({ action, segment, start, length }) => {
      if (action === 'stop') return stopSpeech(false)
      if (action === 'start') {
        stopSpeech(false)
        speechActive = true
        const generation = speechGeneration
        await autoReading.stop()
        if (generation !== speechGeneration) return null
        pauseInlineMedia()
        const tts = await reader.initTTS(false) ?? reader.tts
        const retryPosition = segment?.cfi ? reader.resolveCFI(segment.cfi) : null
        const retryRange = tts && retryPosition?.index === reader.renderer.primaryIndex
          ? retryPosition.anchor?.(tts.doc)
          : null
        const range = retryRange ?? reader.lastLocation?.range
        if (tts && range?.startContainer.ownerDocument === tts.doc) tts.from(range, { highlight: false })
        if (tts && !tts.currentDetail()) tts.start({ highlight: false })
        if (!retryRange && tts?.collectDetails) {
          const candidates = tts.collectDetails(24, { includeCurrent: true, offset: 1 })
          if (candidates.length > 1) {
            const chosenIndex = pickVisibleTtsStartIndex(
              candidates.map(item => cfiViewportRects(item.cfi)),
              speechViewport(),
            )
            for (let step = 0; step < chosenIndex; step++) {
              if (!tts.next()) break
            }
          }
        }
        if (generation !== speechGeneration) {
          if (!speechActive) await reader.initTTS(true)
          return null
        }
        const detail = speechDetail(tts)
        if (detail?.cfi) return detail
        action = 'next'
      }
      if (!speechActive) return null
      const generation = speechGeneration
      if (action === 'peek') {
        const tts = await reader.initTTS(false) ?? reader.tts
        if (generation !== speechGeneration || !tts?.collectDetails) return []
        const root = tts.doc.documentElement
        const language = root.getAttribute('lang') || root.getAttribute('xml:lang') || ''
        const candidates = tts.collectDetails(TTS_PREFETCH_MAX_SEGMENTS, { offset: 1 })
          .filter(item => item?.cfi && item?.text)
        return selectTtsPrefetchWindow(candidates).map(item => ({
          text: item.text,
          cfi: item.cfi,
          language,
        }))
      }
      if (action === 'prevChapter' || action === 'nextChapter') {
        const move = action === 'prevChapter'
          ? () => reader.renderer.prevSection?.()
          : () => reader.renderer.nextSection?.()
        while (generation === speechGeneration) {
          const before = reader.renderer.primaryIndex
          await navigate('passive', move)
          if (generation !== speechGeneration || before === reader.renderer.primaryIndex) break
          const tts = await reader.initTTS(false) ?? reader.tts
          if (generation !== speechGeneration) return null
          tts?.start({ highlight: false })
          const detail = speechDetail(tts)
          if (detail?.cfi) return detail
        }
        return null
      }
      if (action === 'next') {
        let tts = await reader.initTTS(false) ?? reader.tts
        if (generation !== speechGeneration) return null
        if (tts?.next()) {
          const detail = speechDetail(tts)
          if (detail) return detail
        }
        while (generation === speechGeneration) {
          const before = reader.renderer.primaryIndex
          await navigate('passive', () => reader.renderer.nextSection?.())
          if (generation !== speechGeneration || before === reader.renderer.primaryIndex) break
          tts = await reader.initTTS(false) ?? reader.tts
          if (generation !== speechGeneration) return null
          tts?.start({ highlight: false })
          const detail = speechDetail(tts)
          if (detail?.cfi) return detail
        }
        return null
      }
      if (action === 'reveal') {
        activeSpeechCfi = segment.cfi
        speechBoundaryGeneration++
        if (shouldRevealTtsSegment(cfiViewportRects(segment.cfi), speechViewport())) {
          await navigate('passive', () => reader.goTo(segment.cfi))
        }
        if (generation !== speechGeneration || activeSpeechCfi !== segment.cfi) return null
        const tts = await reader.initTTS(false) ?? reader.tts
        if (generation !== speechGeneration || activeSpeechCfi !== segment.cfi) return null
        tts?.clearWordHighlight?.()
        tts?.highlightCfi(segment.cfi)
      } else if (action === 'boundary' && reader.tts) {
        if (activeSpeechCfi && segment.cfi !== activeSpeechCfi) return null
        const boundaryGen = ++speechBoundaryGeneration
        const { index, anchor } = reader.resolveCFI(segment.cfi)
        const { doc } = reader.renderer.getContents().find(item => item.index === index) ?? {}
        if (doc && doc === reader.tts.doc) {
          const base = anchor(doc)
          const range = base && ttsBoundaryRange(base, segment.text, start, length)
          if (range) {
            if (!navigationKind && shouldRevealTtsSegment(rangeViewportRects(doc, range), speechViewport())) {
              const wordCfi = reader.getCFI(index, range)
              if (wordCfi) await navigate('passive', () => reader.goTo(wordCfi))
              if (generation !== speechGeneration || activeSpeechCfi !== segment.cfi || boundaryGen !== speechBoundaryGeneration) return null
            }
            reader.tts?.highlightRange(range)
          }
        }
      }
      return null
    },
    setPrefetchActive: active => {
      prefetchActive = active
      if (!active) {
        void autoReading.pause()
        pauseInlineMedia()
      }
      schedulePrefetch()
    },
    autoReading: async ({ action, mode, speed }) => {
      if (mode === 'timed' || mode === 'smooth') autoPreferences.mode = mode
      if (typeof speed === 'number') autoPreferences.speed = speed
      autoReading.setPreferences(autoPreferences)
      if (action === 'pause') await autoReading.pause()
      else if (action === 'stop') await autoReading.stop()
      else if (action === 'start' && prefetchActive && !document.hidden && !reader.renderer.atEnd) {
        if (speechActive) stopSpeech()
        gestureAt = -Infinity
        pauseInlineMedia()
        await autoReading.start()
      }
    },
    aiContext: (cfi, includeChapter) => {
      const position = cfi ? reader.resolveCFI(cfi) : { index: reader.renderer.primaryIndex }
      const index = position?.index ?? -1
      const doc = reader.renderer.getContents().find(item => item.index === index)?.doc
      const range = doc && position?.anchor?.(doc)
      const node = range?.startContainer
      const element = node?.nodeType === 1 ? node : node?.parentElement
      const paragraph = element?.closest('p, li, blockquote, pre, h1, h2, h3, h4, h5, h6')?.textContent
      const text = includeChapter ? doc?.body?.innerText?.trim().slice(0, 72_000) : null
      const sectionId = book.sections?.[index]?.id
      return {
        index, title: reader.getProgressOf(index)?.tocItem?.label?.slice(0, 240) ?? null,
        href: typeof sectionId === 'string' ? sectionId : null,
        paragraph: paragraph?.trim().slice(0, 8_000) ?? null, text: text ?? null,
      }
    },
    aiBookTool: async ({ name, arguments: args = {}, readingScope = 'full_book' } = {}) => {
      const sections = book.sections
        .map((section, index) => ({ section, index }))
        .filter(({ section, index }) => section.id && section.linear !== 'no' && section.createDocument &&
          (readingScope !== 'to_here' || index <= reader.renderer.primaryIndex))
      if (name === 'get_book_toc') {
        return sections.map(({ section, index }) => ({ chapterIndex: index, title: reader.getProgressOf(index)?.tocItem?.label ?? section.id }))
      }
      const requestedIndex = Number.isInteger(args.chapterIndex) ? args.chapterIndex : null
      if (name === 'get_chapter_content') {
        const selected = sections.filter(({ index }) => requestedIndex == null || index === requestedIndex)
        const result = []
        for (const { section, index } of selected) {
          const doc = await section.createDocument().catch(() => null)
          const text = doc?.body?.innerText?.trim() ?? ''
          if (text) result.push({ chapterIndex: index, title: reader.getProgressOf(index)?.tocItem?.label ?? section.id, text: text.slice(0, 72_000) })
        }
        return result
      }
      if (name === 'search_book') {
        const query = String(args.query ?? '').trim().toLocaleLowerCase()
        if (!query) return []
        const result = []
        for (const { section, index } of sections) {
          const doc = await section.createDocument().catch(() => null)
          const text = doc?.body?.innerText?.trim() ?? ''
          const lower = text.toLocaleLowerCase()
          const offset = lower.indexOf(query)
          if (offset >= 0) result.push({ chapterIndex: index, title: reader.getProgressOf(index)?.tocItem?.label ?? section.id, text: text.slice(Math.max(0, offset - 500), offset + query.length + 1_500) })
          if (result.length >= 50) break
        }
        return result
      }
      return []
    },
    jumpToCitation: async ({ cfi, href, chapterIndex, quote } = {}) => {
      try {
        if (cfi && cfi !== 'none') {
          await reader.goTo(cfi)
          if (quote && quote.trim()) {
            const view = (reader.renderer?.getContents?.() ?? []).find(v => v?.doc)
            if (view?.doc) highlightCitationQuote(view.doc, quote)
          }
          return true
        }
        if (href) {
          const matched = book.sections.find(section => section.id === href || href.startsWith(section.id + '#'))
          if (matched) {
            await reader.goTo(href)
            if (quote && quote.trim()) {
              const view = (reader.renderer?.getContents?.() ?? []).find(v => v?.doc)
              if (view?.doc) highlightCitationQuote(view.doc, quote)
            }
            return true
          }
        }
        if (Number.isInteger(chapterIndex) && book.sections[chapterIndex]?.id) {
          await reader.goTo(book.sections[chapterIndex].id)
          if (quote && quote.trim()) {
            const view = (reader.renderer?.getContents?.() ?? []).find(v => v?.doc)
            if (view?.doc) highlightCitationQuote(view.doc, quote)
          }
          return true
        }
        return false
      } catch {
        return false
      }
      function highlightCitationQuote(doc, text) {
        const needle = text.trim().slice(0, 120)
        if (!needle || !doc.body) return
        const walker = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT)
        let node
        while ((node = walker.nextNode())) {
          const idx = (node.nodeValue ?? '').indexOf(needle)
          if (idx >= 0) {
            const range = doc.createRange()
            range.setStart(node, idx)
            range.setEnd(node, Math.min(node.nodeValue.length, idx + needle.length))
            const sel = doc.getSelection?.()
            if (sel) {
              sel.removeAllRanges()
              sel.addRange(range)
              setTimeout(() => { try { sel.removeAllRanges() } catch {} }, 2200)
            }
            try { node.parentElement?.scrollIntoView?.({ block: 'center', behavior: 'smooth' }) } catch {}
            return
          }
        }
      }
    },
    clearSelection: () => {
      nativeSelectionDocument = null
      for (const view of reader.renderer?.getContents?.() ?? []) {
        view.doc?.getSelection?.()?.removeAllRanges?.()
      }
    },
    appearance: async options => {
      gestureAt = -Infinity
      const layout = await appearance.apply(options.appearance ? { ...options.appearance, source: options.source ?? null } : options)
      if (layout) {
        autoPreferences.readingMode = layout.scrolling && !reader.isFixedLayout ? 'scroll' : 'page'
        autoReading.setPreferences(autoPreferences)
        await send('appearance-layout', { layout })
      }
    },
    themePatch: ({ source, systemDark, id, forBook }) => resolveNativeReadingTheme(source, systemDark, id, forBook).themePatch,
    appearancePatch: ({ source, systemDark, action, forBook }) => resolveNativeAppearancePatch(source, systemDark, action, forBook),
    search,
    receiveSearchEvent,
    setSearchHighlightsVisible,
    clearSearch: generation => {
      void send('cancel-publication-search', { generation }).catch(() => {})
      return clearSearch(generation)
    },
    clearSearchHistory: () => { searchHistory = [] },
    setSearchHistory: items => { searchHistory = Array.isArray(items) ? items : [] },
    marks: async marks => {
      const previousMarks = paintedMarks
      paintedMarks = marks
      await Promise.all(previousMarks.map(mark => reader.deleteAnnotation(mark)))
      if (paintedMarks !== marks) return
      await Promise.all(marks.map(mark => reader.addAnnotation(mark)))
      if (paintedMarks === marks) await appearance.setManualMarks(marks)
    },
    setFocusedAnnotation: async payload => {
      const previous = focusedIdeaMark
      const cfi = typeof payload === 'string' ? payload : payload?.cfi
      const isFriend = typeof payload === 'object' && payload?.isFriend === true
      focusedIdeaMark = (typeof cfi === 'string' && cfi.startsWith('epubcfi('))
        ? { value: `${cfi}|__idea-focus__`, type: 'idea-focus', color: isFriend ? '#4b5563' : '#b45309', style: 'dashed', isFriend }
        : null
      if (previous) {
        for (const content of reader.renderer?.getContents?.() ?? []) {
          content.overlayer?.remove?.(previous.value)
        }
        void reader.deleteAnnotation(previous).catch(() => {})
      }
      if (focusedIdeaMark) await reader.addAnnotation(focusedIdeaMark).catch(() => {})
    },
  }
  await send('ready', { chapters: chapters(book.toc), layout, atBookEnd: reader.renderer?.atEnd === true })
  publicationReady = true
  void send('auto-reading-state', autoReading.getSnapshot()).catch(() => {})
  void appearance.refresh()
  loaded = true
  if (position?.position) await send('position', { ...position, activity: 'initial' })
  schedulePrefetch()
}

function schedulePrefetch() {
  const active = prefetchActive && !document.hidden
  reader.renderer?.setPageBufferActive?.(active)
  if (active) nextSection?.schedule(reader.lastLocation?.section?.current)
  else nextSection?.cancel()
}

document.addEventListener('visibilitychange', () => {
  if (document.hidden) pauseInlineMedia()
  schedulePrefetch()
})
try {
  await loadPublication()
} catch (error) {
  await send('failed', { reason: error?.message || String(error) }).catch(() => {})
}
window.addEventListener('pagehide', () => {
  historyAutoHide?.dispose()
  footnoteHandler?.disposeAll()
  autoReading?.dispose()
  pauseInlineMedia()
  mediaVisibility?.disconnect()
  nextSection?.dispose()
  appearance.dispose()
  reader.close()
  book?.destroy()
  void zip?.close()
})
