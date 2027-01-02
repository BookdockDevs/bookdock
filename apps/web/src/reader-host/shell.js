import './foliate-js/reader-entry.js'
import * as CFI from './foliate-js/epubcfi.js'
import { READER_CHUNK_BYTES, uint8ToBase64 } from './chunks'
import { createEndOfBook } from './end-of-book'
import { createMediaOverlay } from './media-overlay'
import {
  AutoReadingController,
  applyReplacementsWithWorker,
  applyTitleReplacementsWithWorker,
  countPatternMatches,
  textContentRangeNearOffset,
  BOOKMARK_CONTEXT_MAX_LENGTH,
  bookmarkContext,
  buildTxtFileMetadataSource,
  cacheLocalArchiveRanges,
  convertPublicationText,
  countEpubWords,
  createEpubChapterMetrics,
  createExcerptBuilder,
  createHistoryAutoHide,
  createJumpHistory,
  createPublicationKnowledge,
  createReaderAppearance,
  createTextCache,
  defaultBookmarkTitle,
  executeLocalAiTool,
  findCurrentBookmark,
  findMatches,
  findUniqueQuoteRange,
  getChineseConverter,
  getProgressRestoreTarget,
  indexEpubEntries,
  manualHighlightOptions,
  markEpubChapterTitle,
  openNativeReaderContent,
  prepareLocalTxt,
  prepareSearchDocument,
  publicationMetadata,
  pushSearchTerm,
  READER_SEARCH_RESULT_LIMIT,
  readerSearchEventSchema,
  readerSearchRequestSchema,
  resolveNativeAppearancePatch,
  resolveNativeReadingTheme,
  sanitizeCleanReadingMarkup,
  securePublicationMarkup,
  shouldSkipCleanReadingResource,
  TTS_PREFETCH_MAX_SEGMENTS,
  pickVisibleTtsStartIndex,
  resolveTtsHighlightStyle,
  selectTtsPrefetchWindow,
  shouldRevealTtsSegment,
  ttsBoundaryRange,
  transformEpubMarkup,
  transformEpubStylesheet,
} from './reader-core.js'

const { BlobReader, BlobWriter, configure, EPUB, FootnoteHandler, TextWriter, ZipReader } = globalThis.FoliateReader
const view = document.querySelector('foliate-view')

let host = null
const request = (type, fields) => host.request ? host.request(type, fields) : send(type, fields)
const send = (type, fields = {}) => host.send(type, fields)

// The shared reader shell talks to its platform through a ReaderHost adapter (see host.ts).
// bootReaderHost runs from the platform entry once the bridge is ready (`start` handshake).
export function bootReaderHost(adapter) {
  host = adapter
  host.onMessage(message => {
    if (message.type === 'publication-entry-prepared') {
      preparingEntries.get(message.requestId)?.resolve()
      return
    }
    if (message.type === 'replacement-rules') {
      receiveOpeningRules?.(message.rules)
      receiveOpeningRules = null
      return
    }
    if (message.mode === 'validate-import') {
      void runImportValidation(message)
    } else {
      void startReading(message)
    }
  })
  host.start()
}

const LOCAL_FULL_READ_LIMIT = 1024 * 1024 // 1 MiB, matching iOS native boundary
const MAX_COVER_BYTES = 20 * 1024 * 1024

let publicationSource
let mediaOverlay
let endOfBook
let archive = null
let activeBook = null
let appearanceController = null
let autoReading = null
const aiReads = new Map()
let autoPreferences = null
let prefetchActive = true
let nextSection

function updateReaderPrefetch() {
  if (document.hidden) pauseInlineMedia()
  const active = prefetchActive && !document.hidden
  view.renderer?.setPageBufferActive?.(active)
  if (active && ready) nextSection?.schedule(view.lastLocation?.section?.current)
  else nextSection?.cancel()
}

document.addEventListener('visibilitychange', updateReaderPrefetch)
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
const pauseInlineMedia = () => {
  for (const content of view.renderer?.getContents?.() ?? []) {
    try {
      for (const media of content?.doc?.querySelectorAll?.('video, audio') ?? []) {
        media.pause?.()
      }
    } catch {}
  }
}

let preparingEmbeddedMedia = false
let activeInlineMedia = null
let mediaVisibility = null
let remoteMediaTarget = null

function prepareInlineMedia(doc, section, index, mediaTarget) {
  if (!doc || window.publicationInput?.cleanReading) return
  if (doc.__bdInlineMediaBound) return
  doc.__bdInlineMediaBound = true
  const isMounted = () => Boolean(doc.defaultView?.frameElement?.isConnected)
  const isCurrent = () => isMounted() && view.lastLocation?.section?.current === index
  const reportFailure = () => { if (isMounted()) send('inline-media-failed') }
  for (const media of doc.querySelectorAll('audio, video')) {
    media.autoplay = false
    const sources = [media, ...media.querySelectorAll('source')].flatMap(element => {
      const href = element.getAttribute('data-bd-deferred-src') ?? element.getAttribute('src')
      if (!href || (element.type && !media.canPlayType(element.type))) return []
      return [{ href, fallback: mediaTarget?.(section?.resolveHref?.(href) ?? href) }]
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
    const label = fallback === null ? labels.playMedia : labels.fullscreenMedia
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
      button.setAttribute('aria-label', fallback === null ? labels.retryMedia : label)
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
          await request('open-publication-media', { index: fallback })
          return
        }
        const url = media.getAttribute('src') ?? await loadSource()
        if (!isCurrent()) return
        const { width, height } = media.getBoundingClientRect()
        if (width > 0 && height > 0 && media.getAttribute('poster')) {
          media.style.aspectRatio = `${width} / ${height}`
        }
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
    if (document.hidden || !isCurrent()) { media.pause(); return }
    if (activeInlineMedia !== media) activeInlineMedia?.pause()
    activeInlineMedia = media
    if (media.localName === 'video' && globalThis.IntersectionObserver) {
      mediaVisibility ??= new IntersectionObserver(([entry]) => {
        const video = entry.target
        if (!entry.isIntersecting && !video.webkitDisplayingFullscreen && video.ownerDocument.fullscreenElement !== video) video.pause()
      })
      mediaVisibility.observe(media)
    }
    void autoReading?.pause()
    if (speechActive) stopSpeech()
    void mediaOverlay?.control('pause')
    send('inline-media-playing')
  }, true)
  doc.addEventListener('pause', event => {
    if (activeInlineMedia !== event.target) return
    mediaVisibility?.unobserve(activeInlineMedia)
    activeInlineMedia = null
  }, true)
  doc.addEventListener('error', event => {
    if (event.target?.localName === 'audio' && event.target.currentSrc) reportFailure()
  }, true)
}
let receiveOpeningRules = null
let activeSearchStream = null
let searchGeneration = 0
const searchHits = new Map()
const searchHitsBySection = new Map()
const paintedSearchHits = new Map()
let activeSearchCfi = null
let searchHighlightsVisible = false
let onlineSearchTerminal = false
let searchTerm = ''
let searchHistory = []
let paintedMarks = []
let bookmarks = []
let focusedIdeaMark = null
let marksUpdate = Promise.resolve()
let marksPending = 0
let paintedMarksSignature = null
let darkAnnotationTheme = false
let selectionTintHex = null
let nativeSelectionDocument = null
let lastBookmarkStateKey = ''
let ready = false
let publishedLayout = null
let navigating = false
let isFixedLayout = false
let bookFormat = 'epub'
let currentActivity = 'initial'
let lastNavigationTarget = null
let sectionLoadFailed = false
let sectionLoad = null
let deferredSync = null
let fixedScale = 1
let pendingFootnote = null
const footnoteStack = []
const footnoteHandler = new FootnoteHandler()
let labels = {
  note: 'Note',
  footnote: 'Footnote',
  endnote: 'Endnote',
  biblioentry: 'Reference',
  definition: 'Definition',
  copy: 'Copy',
  copied: 'Copied',
  jump: 'Jump',
  back: 'Back',
  close: 'Close',
  playMedia: 'Play media',
  fullscreenMedia: 'Play in fullscreen',
  retryMedia: 'Retry playback',
}

const jumpHistory = createJumpHistory()
const historyAutoHide = createHistoryAutoHide(() => {
  jumpHistory.clear()
  emitNavigationHistory()
})

function emitNavigationHistory() {
  send('navigation-history', {
    canGoBack: jumpHistory.canBack(),
    canGoForward: jumpHistory.canForward(),
  })
}

function rememberSearchHit(hit) {
  const { sectionIndex, start, end, excerpt } = hit
  const cfi = `search-hit:${sectionIndex}:${start}:${end}`
  searchHits.set(cfi, hit)
  const sectionHits = searchHitsBySection.get(sectionIndex) ?? []
  sectionHits.push(cfi)
  searchHitsBySection.set(sectionIndex, sectionHits)
  const chapterTitle = hit.chapter || view.getProgressOf?.(sectionIndex)?.tocItem?.label || ''
  return { cfi, title: chapterTitle || null, ...excerpt }
}

function resolveSearchRange(prepared, hit) {
  const { start, end, excerpt } = hit
  const quote = end - start > excerpt.match.length ? excerpt.match.slice(0, -1) : excerpt.match
  const offsets = prepared.text.slice(start, start + quote.length) === quote
    ? hit
    : findUniqueQuoteRange(prepared.text, quote)
  return offsets ? prepared.toRange(offsets.start, offsets.end) : null
}

function paintSearchHits(changedSections) {
  if (!searchHighlightsVisible) return
  const contents = view.renderer?.getContents?.() ?? []
  const mounted = new Set(contents.map(content => content.overlayer).filter(Boolean))
  for (const [overlayer, painted] of paintedSearchHits) {
    if (mounted.has(overlayer)) continue
    for (const key of painted) overlayer.remove(key)
    paintedSearchHits.delete(overlayer)
  }
  const Overlayer = globalThis.FoliateReader?.Overlayer
  if (!Overlayer?.highlight) return
  for (const { doc, index, overlayer } of contents) {
    if (!doc?.body || !overlayer || !changedSections.has(index)) continue
    const hits = searchHitsBySection.get(index)
    if (!hits?.length) continue
    const painted = paintedSearchHits.get(overlayer) ?? new Set()
    const prepared = prepareSearchDocument(doc)
    for (const cfi of hits) {
      const isActive = cfi === activeSearchCfi
      const key = isActive ? `foliate-search-active:${cfi}` : `foliate-search:${cfi}`
      const otherKey = isActive ? `foliate-search:${cfi}` : `foliate-search-active:${cfi}`
      if (painted.has(otherKey)) {
        overlayer.remove(otherKey)
        painted.delete(otherKey)
      }
      if (painted.has(key)) continue
      const range = resolveSearchRange(prepared, searchHits.get(cfi))
      if (!range) continue
      overlayer.add(key, range, Overlayer.highlight, {
        color: isActive ? '#f59e0b' : 'var(--bd-search-highlight, #facc15)',
        fillOpacity: isActive ? 0.50 : 0.30,
      })
      painted.add(key)
    }
    paintedSearchHits.set(overlayer, painted)
  }
}

function removePaintedSearchHits() {
  for (const [overlayer, painted] of paintedSearchHits) {
    for (const key of painted) overlayer.remove(key)
  }
  paintedSearchHits.clear()
}

function setSearchHighlightsVisible(visible) {
  const next = Boolean(visible)
  if (next === searchHighlightsVisible) return
  searchHighlightsVisible = next
  if (next) {
    paintSearchHits(searchHitsBySection)
  } else {
    removePaintedSearchHits()
  }
}

function finishSearch(generation, progress, matches, status, count) {
  if (generation !== searchGeneration) return
  if (count > 0 && searchTerm) searchHistory = pushSearchTerm(searchHistory, searchTerm)
  send('search', { generation, progress: progress ?? null, matches, status, searchHistory })
}

function clearSearchState(generation, cancelHost = true) {
  searchGeneration = generation
  activeSearchStream?.reject(new Error('canceled'))
  activeSearchStream = null
  if (cancelHost) {
    send('cancel-publication-search', { generation })
  }
  searchHits.clear()
  searchHitsBySection.clear()
  removePaintedSearchHits()
  onlineSearchTerminal = false
  activeSearchCfi = null
}

function receiveSearchEvent(line, generation) {
  if (generation !== searchGeneration) return false
  const event = readerSearchEventSchema.parse(JSON.parse(line))
  if (event.revisionId !== window.publicationInput?.revisionId) {
    throw new Error('Search revision changed')
  }
  const progress = event.total ? event.scanned / event.total : 1
  if (event.type === 'terminal') {
    onlineSearchTerminal = true
    finishSearch(generation, progress, [], event.status, searchHits.size)
    return true
  }
  const matches = event.hits.map(rememberSearchHit)
  if (matches.length) paintSearchHits(new Set(event.hits.map(hit => hit.sectionIndex)))
  send('search', { generation, progress, matches })
  return true
}

async function runSearch(query, generation) {
  const normalized = String(query ?? '').replace(/\s+/g, ' ').trim()
  clearSearchState(generation, false)
  if (!normalized || generation !== searchGeneration) return
  searchTerm = normalized
  try {
    if (window.publicationInput?.serverSearch) {
      const { chineseConversion, replacements = [], revisionId } = window.publicationInput
      const parsed = readerSearchRequestSchema.safeParse({
        query: normalized,
        revisionId,
        chineseConversion: chineseConversion ?? 'off',
        replacements: replacements
          .filter(rule => rule && (rule.effectiveEnabled ?? rule.enabled))
          .map(rule => ({
            ...rule,
            pattern: rule.pattern ?? null,
            replacement: rule.replacement ?? null,
            spineHref: rule.spineHref ?? null,
            textOffset: rule.textOffset ?? null,
            originalText: rule.originalText ?? null,
          })),
      })
      if (parsed.success) {
        const streamed = await new Promise((resolve, reject) => {
          activeSearchStream = { generation, resolve, reject }
          send('search-publication', { generation, parameters: parsed.data })
        }).catch(() => null)
        if (generation !== searchGeneration) return
        if (streamed === true) {
          if (!onlineSearchTerminal) finishSearch(generation, null, [], 'partial', searchHits.size)
          return
        }
      }
    }
    const book = activeBook
    if (!book?.sections?.length) {
      finishSearch(generation, 1, [], 'complete', 0)
      return
    }
    const sections = book.sections
      .map((section, index) => ({ section, index }))
      .filter(({ section }) => section.id && section.linear !== 'no' && section.createDocument)
    if (!sections.length) {
      finishSearch(generation, 1, [], 'complete', 0)
      return
    }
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
      for (const { start, end } of findMatches(text, normalized, { limit: READER_SEARCH_RESULT_LIMIT - count + 1 })) {
        if (count === READER_SEARCH_RESULT_LIMIT) {
          if (count > previousCount) paintSearchHits(new Set([index]))
          finishSearch(generation, progress, matches, 'truncated', count)
          return
        }
        matches.push(rememberSearchHit({ sectionIndex: index, start, end, excerpt: excerptFor(start, end) }))
        count++
      }
      if (count > previousCount) paintSearchHits(new Set([index]))
      if (performance.now() - lastUpdate >= 80 || matches.length >= 50) {
        send('search', { generation, progress, matches })
        matches = []
        lastUpdate = performance.now()
        await new Promise(resolve => setTimeout(resolve, 0))
      }
    }
    finishSearch(generation, 1, matches, incomplete ? 'partial' : 'complete', count)
  } catch {
    if (generation === searchGeneration) {
      finishSearch(generation, null, [], 'partial', searchHits.size)
    }
  } finally {
    if (activeSearchStream?.generation === generation) activeSearchStream = null
  }
}

async function jumpToSearchMatch(cfi, recordHistory = true) {
  const hit = searchHits.get(cfi)
  const generation = searchGeneration
  if (!hit) return false
  const departure = view.lastLocation?.cfi
  if (!isFixedLayout) {
    // Pre-verify the match range before calling renderer.goTo so a missing match never moves the viewport.
    const section = activeBook?.sections?.[hit.sectionIndex]
    if (section?.createDocument) {
      const doc = await section.createDocument().catch(() => null)
      if (generation !== searchGeneration) return false
      if (!doc?.body || !resolveSearchRange(prepareSearchDocument(doc), hit)) return false
    }
  }
  let matched = isFixedLayout
  const ok = await navigate({ kind: 'search', value: cfi, recordHistory }, async () => {
    if (isFixedLayout) {
      await view.renderer.goTo({ index: hit.sectionIndex })
    } else {
      await view.renderer.goTo({
        index: hit.sectionIndex,
        anchor: doc => {
          const range = resolveSearchRange(prepareSearchDocument(doc), hit)
          if (!range) return 0
          matched = true
          return range
        },
      })
    }
    if (sectionLoadFailed || !matched) throw new Error('Search target unavailable')
  })
  if (!ok || !matched) return false
  if (generation === searchGeneration) {
    const previousCfi = activeSearchCfi
    activeSearchCfi = cfi
    if (searchHighlightsVisible) {
      const changed = new Set([hit.sectionIndex])
      const prevHit = previousCfi ? searchHits.get(previousCfi) : null
      if (prevHit) changed.add(prevHit.sectionIndex)
      paintSearchHits(changed)
    }
  }
  const arrived = view.lastLocation?.cfi
  if (ok && departure && arrived && arrived !== departure) {
    if (recordHistory) {
      jumpHistory.push(departure)
      emitNavigationHistory()
    }
    historyAutoHide.reset?.()
  }
  return Boolean(ok)
}

// --- Binary helpers for import chunk streaming ---

async function streamBlobChunks(kind, blob) {
  for (let offset = 0; offset < blob.size; offset += READER_CHUNK_BYTES) {
    const bytes = new Uint8Array(await blob.slice(offset, offset + READER_CHUNK_BYTES).arrayBuffer())
    await request('chunk', { kind, offset, base64: uint8ToBase64(bytes) })
  }
}

async function loadEmbeddedCover(book) {
  const cover = await book.getCover()
  if (!cover?.size || cover.size > MAX_COVER_BYTES) return null
  if (cover.type !== 'image/svg+xml') return cover

  const svg = securePublicationMarkup(await cover.text(), cover.type)
  const url = URL.createObjectURL(new Blob([svg], { type: cover.type }))
  try {
    const image = new Image()
    image.src = url
    await image.decode()
    if (!image.naturalWidth || !image.naturalHeight) return null
    const scale = Math.min(1, 1600 / Math.max(image.naturalWidth, image.naturalHeight))
    const canvas = document.createElement('canvas')
    canvas.width = Math.max(1, Math.round(image.naturalWidth * scale))
    canvas.height = Math.max(1, Math.round(image.naturalHeight * scale))
    const context = canvas.getContext('2d')
    context.fillStyle = '#fff'
    context.fillRect(0, 0, canvas.width, canvas.height)
    context.drawImage(image, 0, 0, canvas.width, canvas.height)
    return await new Promise(resolve => canvas.toBlob(resolve, 'image/png'))
  } finally {
    URL.revokeObjectURL(url)
  }
}

// --- Archive readers ---

class RangeUnavailable extends Error {}

function createRangeZipReader(size) {
  const readRange = cacheLocalArchiveRanges(size, async (offset, length) => {
    const result = new Uint8Array(length)
    for (let start = 0; start < length; start += LOCAL_FULL_READ_LIMIT) {
      const count = Math.min(LOCAL_FULL_READ_LIMIT, length - start)
      const res = await fetch(host.assetUrl(`publication-range?offset=${offset + start}&length=${count}`))
      if (res.status === 501) throw new RangeUnavailable()
      if (!res.ok) throw new Error(`Range read failed (${res.status})`)
      const bytes = new Uint8Array(await res.arrayBuffer())
      if (bytes.length !== count) throw new Error('Incomplete publication range')
      result.set(bytes, start)
    }
    return result
  })
  const reader = {
    size,
    async init() {},
    async readUint8Array(index, length) {
      return readRange(index, length)
    },
  }
  return new ZipReader(reader)
}

async function archiveSource(zipReader) {
  archive = zipReader
  const entries = indexEpubEntries(await archive.getEntries())
  const textCache = createTextCache()
  async function read(name, writer, signal) {
    const controller = new AbortController()
    const abort = () => controller.abort()
    signal?.throwIfAborted()
    signal?.addEventListener('abort', abort, { once: true })
    const timer = setTimeout(abort, 30_000)
    try {
      return (await entries.get(name)?.getData(writer, { signal: controller.signal, checkSignature: true })) ?? null
    } finally {
      clearTimeout(timer)
      signal?.removeEventListener('abort', abort)
    }
  }
  return {
    entries: [...entries.values()],
    async loadText(name, signal) {
      const cached = textCache.get(name)
      if (cached !== undefined) return cached
      const text = await read(name, new TextWriter(), signal)
      if (text !== null) textCache.set(name, text)
      return text
    },
    loadBlob: (name, type, signal) => read(name, new BlobWriter(type), signal),
    getSize: name => entries.get(name)?.uncompressedSize ?? 0,
  }
}

async function openZipEpub(zipReader) {
  publicationSource = await archiveSource(zipReader)
  return new EPUB(publicationSource).init()
}

let nextEntryRequestId = 0
const preparingEntries = new Map()

async function requestManifestSource(path, options) {
  const signal = options?.signal
  if (!host.requiresEntryPreparation || !signal || !path.startsWith('publication-entry?')) return fetch(host.assetUrl(path), options)
  if (signal.aborted) throw signal.reason
  const requestId = ++nextEntryRequestId
  const abortPreparation = () => preparingEntries.get(requestId)?.reject(signal.reason)
  signal.addEventListener('abort', abortPreparation, { once: true })
  try {
    // Registration is acknowledged before fetch can reach shouldInterceptRequest.
    await new Promise((resolve, reject) => {
      preparingEntries.set(requestId, { resolve, reject })
      send('prepare-publication-entry', { requestId })
    })
    return await fetch(`/${path}&requestId=${requestId}`, options)
  } finally {
    preparingEntries.delete(requestId)
    signal.removeEventListener('abort', abortPreparation)
    send('release-publication-entry', { requestId })
  }
}

async function openPublicationSource(init) {
  configure({ useWebWorkers: false })
  if (init.source === 'sample') {
    const response = await fetch('./epub-sample.epub')
    if (!response.ok) throw new Error('Sample publication is unavailable')
    return openZipEpub(new ZipReader(new BlobReader(await response.blob())))
  }
  if (init.source === 'manifest') {
    const openOversized = async size => {
      try {
        return await archiveSource(createRangeZipReader(size))
      } catch (error) {
        await archive?.close()
        if (!(error instanceof RangeUnavailable) || !host.downloadFallback) throw error
        const response = await fetch(host.assetUrl('publication-download'))
        if (!response.ok) throw new Error(`Publication download failed (${response.status})`)
        return archiveSource(new ZipReader(new BlobReader(await response.blob())))
      }
    }
    const content = await openNativeReaderContent(requestManifestSource, openOversized)
    publicationSource = content
    remoteMediaTarget = content.nativeMediaTarget ?? null
    const book = await new EPUB(content).init()
    nextSection = content.prefetchSections(book.sections)
    return book
  }
  const size = Number(init.localArchiveSize || 0)
  if (size > LOCAL_FULL_READ_LIMIT) {
    try {
      return await openZipEpub(createRangeZipReader(size))
    } catch (error) {
      if (!host.downloadFallback) throw error
      await archive?.close()
    }
  }
  const response = await fetch(host.assetUrl('publication'))
  if (!response.ok) throw new Error(`Local publication unavailable (${response.status})`)
  return openZipEpub(new ZipReader(new BlobReader(await response.blob())))
}

async function attachBookTransforms(book, options = {}) {
  const reflowable = book.rendition?.layout !== 'pre-paginated'
  const cleanReading = Boolean(options.cleanReading) && bookFormat === 'epub' && reflowable
  const mode = options.chineseConversion
  const convert = mode === 'simplified' || mode === 'traditional' ? await getChineseConverter(mode) : null
  const replacements = options.replacements ?? []
  const createWorker = host.createWorker ?? (() => new Worker(new URL('./reader-replacement-worker.js', import.meta.url)))
  const parse = (source, type) => new DOMParser().parseFromString(source, type)
  const serialize = doc => new XMLSerializer().serializeToString(doc)
  const styleOptions = source => ({
    responsiveWidth: true,
    darkTheme: darkAnnotationTheme,
    verticalWriting: /(?:-epub-)?writing-mode\s*:\s*vertical-(?:rl|lr)\b/i.test(source),
  })

  const rewrite = async (source, type, href) => {
    let markup = securePublicationMarkup(source, type)
    if (reflowable) {
      markup = cleanReading
        ? sanitizeCleanReadingMarkup(markup, type)
        : transformEpubMarkup(markup, 0, 0, 1, styleOptions(source))
    }
    if (replacements.length) {
      markup = await applyReplacementsWithWorker(createWorker, markup, replacements, type, href)
    }
    if (!convert) return markup
    const doc = parse(markup, type)
    return doc.querySelector('parsererror') ? markup : serialize(convertPublicationText(doc, convert))
  }

  if (remoteMediaTarget) {
    book.transformTarget.addEventListener('load', ({ detail }) => {
      const url = remoteMediaTarget(detail.href)
      if (url) detail.url = url
    })
  }
  if (cleanReading) {
    book.transformTarget.addEventListener('load', ({ detail }) => {
      if (!shouldSkipCleanReadingResource(detail.type, detail.href)) return
      detail.allow = true
      detail.url = 'data:text/plain,'
    })
  }
  const titleRules = replacements.filter(
    rule => rule.matchType === 'pattern' && rule.applyTo !== 'content' && (rule.effectiveEnabled ?? rule.enabled),
  )
  if ((convert || titleRules.length) && book.toc?.length) {
    const labels = []
    const collect = items => {
      for (const item of items ?? []) {
        if (typeof item.label === 'string') labels.push(item.label)
        collect(item.subitems)
      }
    }
    if (titleRules.length) collect(book.toc)
    const replaced = labels.length ? await applyTitleReplacementsWithWorker(labels, titleRules, createWorker) : null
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
  if (convert || replacements.length) {
    for (const section of book.sections) {
      const createDocument = section.createDocument
      if (createDocument) section.createDocument = async () => {
        const doc = await createDocument.call(section)
        if (!doc) return doc
        if (!replacements.length) return convertPublicationText(doc, convert)
        const type = doc.contentType === 'text/html' ? 'text/html' : 'application/xhtml+xml'
        return parse(await rewrite(serialize(doc), type, section.id), type)
      }
    }
  }

  book.transformTarget.addEventListener('data', ({ detail }) => {
    const { type, name } = detail
    const markup = type === 'application/xhtml+xml' || type === 'text/html'
    if (!markup && type !== 'image/svg+xml' && !(reflowable && type === 'text/css')) return
    detail.data = Promise.resolve(detail.data).then(source => {
      if (typeof source !== 'string') return source
      if (type === 'text/css') return cleanReading ? '' : transformEpubStylesheet(source, 0, 0, 1, styleOptions(source))
      return markup ? rewrite(source, type, name) : securePublicationMarkup(source, type)
    })
  })
}

function flattenToc(items, depth = 0, out = []) {
  if (!Array.isArray(items)) return out
  for (const item of items) {
    if (!item) continue
    const subitems = Array.isArray(item.subitems) ? item.subitems : []
    const href = typeof item.href === 'string' ? item.href : ''
    if (!href && subitems.length === 0) continue
    const title = typeof item.label === 'string' ? item.label.trim() : ''
    out.push({ title: title || href || 'Untitled', href, depth })
    if (subitems.length > 0) flattenToc(subitems, depth + 1, out)
  }
  return out
}

// --- Footnote overlay ---

// Android ships the overlay markup and styles in its static reader assets; iOS starts from a bare
// `<foliate-view>` host, so create the same DOM and rules once when they are absent.
const FOOTNOTE_OVERLAY_CSS = `
.bd-footnote-backdrop {
  position: fixed;
  inset: 0;
  z-index: 9999;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: rgba(0, 0, 0, 0.36);
  box-sizing: border-box;
}
.bd-footnote-backdrop[hidden] { display: none; }
.bd-footnote-card {
  width: 100%;
  max-width: 460px;
  max-height: 68vh;
  display: flex;
  flex-direction: column;
  border-radius: 16px;
  background: var(--bd-bg, #F4F4F4);
  color: var(--bd-fg, #1C1917);
  box-shadow: 0 12px 36px rgba(0, 0, 0, 0.28);
  border: 1px solid rgba(128, 128, 128, 0.22);
  overflow: hidden;
}
.bd-footnote-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 14px;
  border-bottom: 1px solid rgba(128, 128, 128, 0.18);
  font-family: system-ui, -apple-system, sans-serif;
  font-size: 14px;
}
.bd-footnote-header-left,
.bd-footnote-header-actions { display: flex; align-items: center; gap: 6px; }
.bd-footnote-title { font-weight: 600; }
.bd-footnote-btn {
  border: none;
  background: transparent;
  color: inherit;
  font: inherit;
  padding: 4px 8px;
  border-radius: 8px;
  cursor: pointer;
}
.bd-footnote-btn:active { background: rgba(128, 128, 128, 0.18); }
.bd-footnote-body {
  padding: 14px 16px 18px;
  overflow-y: auto;
  font-size: 15px;
  line-height: 1.6;
  word-break: break-word;
}
.bd-footnote-view { display: block; width: 100%; height: 45vh; }
`

function ensureFootnoteOverlayDom() {
  if (document.getElementById('bd-footnote-backdrop')) return
  if (!document.getElementById('bd-footnote-style')) {
    const style = document.createElement('style')
    style.id = 'bd-footnote-style'
    style.textContent = FOOTNOTE_OVERLAY_CSS
    document.head.append(style)
  }
  const backdrop = document.createElement('div')
  backdrop.id = 'bd-footnote-backdrop'
  backdrop.className = 'bd-footnote-backdrop'
  backdrop.hidden = true
  backdrop.innerHTML = `
    <div id="bd-footnote-card" class="bd-footnote-card" role="dialog" aria-modal="true">
      <div class="bd-footnote-header">
        <div class="bd-footnote-header-left">
          <button id="bd-footnote-back" type="button" class="bd-footnote-btn" hidden>‹</button>
          <span id="bd-footnote-title" class="bd-footnote-title"></span>
        </div>
        <div class="bd-footnote-header-actions">
          <button id="bd-footnote-copy" type="button" class="bd-footnote-btn"></button>
          <button id="bd-footnote-jump" type="button" class="bd-footnote-btn" hidden></button>
          <button id="bd-footnote-close" type="button" class="bd-footnote-btn">✕</button>
        </div>
      </div>
      <div id="bd-footnote-body" class="bd-footnote-body"></div>
    </div>`
  document.body.append(backdrop)
}

ensureFootnoteOverlayDom()

const footnoteBackdrop = document.getElementById('bd-footnote-backdrop')
const footnoteTitleEl = document.getElementById('bd-footnote-title')
const footnoteBodyEl = document.getElementById('bd-footnote-body')
const footnoteBackBtn = document.getElementById('bd-footnote-back')
const footnoteCopyBtn = document.getElementById('bd-footnote-copy')
const footnoteJumpBtn = document.getElementById('bd-footnote-jump')
const footnoteCloseBtn = document.getElementById('bd-footnote-close')

function renderFootnoteOverlay() {
  if (footnoteStack.length === 0) {
    footnoteBackdrop.hidden = true
    send('footnote-state', { open: false })
    return
  }
  const top = footnoteStack[footnoteStack.length - 1]
  footnoteTitleEl.textContent = labels[top.type] || labels.note
  for (const entry of footnoteStack) entry.content.hidden = entry !== top
  footnoteBackBtn.hidden = footnoteStack.length <= 1
  footnoteCopyBtn.textContent = labels.copy
  footnoteJumpBtn.textContent = labels.jump
  footnoteJumpBtn.hidden = !top.href
  footnoteBackdrop.hidden = false
  send('footnote-state', { open: true })
}

function cancelPendingFootnote() {
  if (pendingFootnote?.id) footnoteHandler.cancel(pendingFootnote.id)
  pendingFootnote?.content.remove()
  pendingFootnote = null
}

function popFootnote() {
  cancelPendingFootnote()
  const entry = footnoteStack.pop()
  if (entry?.view) footnoteHandler.dispose(entry.view)
  entry?.content.remove()
  renderFootnoteOverlay()
}

function closeFootnoteOverlay() {
  cancelPendingFootnote()
  while (footnoteStack.length) {
    const entry = footnoteStack.pop()
    if (entry.view) footnoteHandler.dispose(entry.view)
    entry.content.remove()
  }
  renderFootnoteOverlay()
}

footnoteBackdrop.addEventListener('click', e => {
  if (e.target === footnoteBackdrop) closeFootnoteOverlay()
})
footnoteCloseBtn.addEventListener('click', closeFootnoteOverlay)
footnoteBackBtn.addEventListener('click', () => {
  if (footnoteStack.length > 1) {
    popFootnote()
  }
})
footnoteCopyBtn.addEventListener('click', () => {
  const top = footnoteStack[footnoteStack.length - 1]
  if (!top) return
  const doc = top.view?.renderer?.getContents?.()?.[0]?.doc
  const text = doc?.body
    ? (doc.body.innerText ?? doc.body.textContent ?? '')
    : (top.content.innerText ?? top.content.textContent ?? '')
  if (text?.trim()) send('copy-text', { text: text.trim() })
  footnoteCopyBtn.textContent = labels.copied
  setTimeout(() => { footnoteCopyBtn.textContent = labels.copy }, 1200)
})
footnoteJumpBtn.addEventListener('click', () => {
  const top = footnoteStack[footnoteStack.length - 1]
  if (!top?.href) return
  const href = top.href
  closeFootnoteOverlay()
  void jumpToHref(href)
})

// --- Section document styling ---

function selectionTextOffset(doc, range) {
  const skipped = new Set(['SCRIPT', 'STYLE', 'HEAD'])
  const isSkipped = node => {
    let ancestor = node?.parentElement
    while (ancestor) {
      if (skipped.has(ancestor.tagName?.toUpperCase?.())) return true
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

function selectionGeometry(doc, range, rawSelection = null) {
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
    Math.abs(last.y - first.y) > Math.min(first.height, last.height) * 0.5,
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
  return { rect, focusRect, lineHeight, fontSize, preferBelow, isNative: Boolean(rawSelection) }
}

function handleDocumentSelection(doc, index) {
  const value = doc.getSelection?.()
  const text = value?.toString?.().trim()
  if (!value?.rangeCount || value.isCollapsed || !text) {
    if (doc !== nativeSelectionDocument) return
    nativeSelectionDocument = null
    send('selection')
    return
  }
  nativeSelectionDocument = doc
  publishAutoEvent('textSelectionStart')
  const range = value.getRangeAt(0)
  const cfi = view.getCFI?.(index, range)
  if (!cfi) return
  const geometry = selectionGeometry(doc, range, value)
  const spineHref = typeof activeBook?.sections?.[index]?.id === 'string' ? activeBook.sections[index].id : null
  const textOffset = selectionTextOffset(doc, range)
  const tocItem = view.getProgressOf?.(index, range)?.tocItem ?? view.lastLocation?.tocItem
  send('selection', {
    cfi,
    text,
    chapter: tocItem?.label || '',
    chapterHref: tocItem?.href?.length <= 2000 ? tocItem.href : null,
    rect: geometry.rect,
    geometry,
    spineHref,
    textOffset,
  })
}

function computeBookmarkState() {
  const loc = view.lastLocation
  if (!loc?.cfi) return { id: null, cfi: null, canToggle: false }
  const current = findCurrentBookmark(bookmarks, loc.cfi, CFI)
  return { id: current?.id ?? null, cfi: loc.cfi, canToggle: !navigating }
}

function publishBookmarkState() {
  const state = computeBookmarkState()
  const key = `${state.id ?? ''}|${state.cfi ?? ''}|${state.canToggle}`
  if (key === lastBookmarkStateKey) return
  lastBookmarkStateKey = key
  send('bookmark-state', state)
}

function hexToRgba(hex, alpha) {
  if (typeof hex !== 'string' || !/^#[\da-f]{6}$/i.test(hex)) return null
  const r = parseInt(hex.slice(1, 3), 16)
  const g = parseInt(hex.slice(3, 5), 16)
  const b = parseInt(hex.slice(5, 7), 16)
  return `rgba(${r}, ${g}, ${b}, ${alpha})`
}

function applySelectionTint(doc) {
  const head = doc?.head
  if (!head) return
  const existing = head.querySelector('style[data-bd-selection-style]')
  const bg = hexToRgba(selectionTintHex, darkAnnotationTheme ? 0.34 : 0.24)
  if (!bg) {
    existing?.remove()
    return
  }
  const style = existing ?? doc.createElement('style')
  if (!existing) {
    style.setAttribute('data-bd-selection-style', '')
    head.appendChild(style)
  }
  style.textContent = `::selection { background-color: ${bg} !important; }`
}

function bindSectionDocument(doc, index) {
  if (!doc) return
  appearanceController?.applyDocumentColors(doc)
  applySelectionTint(doc)
  try {
    if (!isFixedLayout) {
      if (bookFormat === 'txt') {
        doc.body?.querySelector(':scope > h1:first-child')?.setAttribute('data-bd-chapter-title', '')
      } else {
        const label = view.getProgressOf?.(index)?.tocItem?.label
        if (typeof label === 'string') markEpubChapterTitle(doc, label)
      }
    }
  } catch {
    // Non-fatal if section lacks recognizable heading.
  }
  if (!doc.__bdSelectionBound) {
    doc.__bdSelectionBound = true
    doc.addEventListener('selectionchange', () => handleDocumentSelection(doc, index))
  }
  if (!doc.__bdAutoReadingBound) {
    doc.__bdAutoReadingBound = true
    for (const name of ['wheel', 'touchstart', 'touchmove', 'touchend', 'touchcancel']) {
      doc.addEventListener(name, observeGesture, { passive: true, capture: true })
    }
  }
  if (!doc.__bdInlineFootnotesBound) {
    doc.__bdInlineFootnotesBound = true
    for (const anchor of doc.querySelectorAll('a.duokan-footnote:not([href])')) {
      const alt = anchor.querySelector('img[alt]')?.getAttribute('alt')?.trim()
      if (!alt) continue
      anchor.setAttribute('data-bd-inline-footnote', '')
      anchor.setAttribute('data-bd-footnote-marker', '')
      anchor.addEventListener('click', event => {
        event.preventDefault()
        event.stopPropagation()
        if (!activeBook) return
        handleBookLink(activeBook, {
          detail: { a: anchor, href: '', index },
          preventDefault: () => event.preventDefault(),
        })
      })
    }
  }
  prepareInlineMedia(doc, activeBook?.sections?.[index], index, remoteMediaTarget)
  applyTtsHighlightStyle(doc)
}

let speechActive = false
let speechFollowDetached = false
let speechGeneration = 0
let speechBoundaryGeneration = 0
let activeSpeechCfi = null
let ttsHighlightStyle = resolveTtsHighlightStyle({ bg: '#F4F4F4', fg: '#1c1917', primary: '#57534e' })

function applyTtsHighlightStyle(doc) {
  const el = doc?.documentElement ?? doc
  if (!el?.style) return
  el.style.setProperty('--bd-tts-highlight', ttsHighlightStyle.sentenceColor)
  el.style.setProperty('--bd-tts-word-highlight', ttsHighlightStyle.wordColor)
  el.style.setProperty('--bd-tts-highlight-opacity', String(ttsHighlightStyle.sentenceOpacity))
  el.style.setProperty('--bd-tts-word-highlight-opacity', String(ttsHighlightStyle.wordOpacity))
  el.style.setProperty('--bd-tts-highlight-blend-mode', ttsHighlightStyle.blendMode)
}

function stopSpeech(notify = true) {
  speechActive = false
  speechFollowDetached = false
  speechGeneration++
  speechBoundaryGeneration++
  activeSpeechCfi = null
  try { void view.initTTS?.(true) } catch {}
  if (notify) send('speech-interrupted')
}

function speechDetail(tts) {
  const detail = tts?.currentDetail?.()
  if (!detail?.cfi) return null
  const root = tts.doc?.documentElement
  return {
    ...detail,
    language: root?.getAttribute('lang') || root?.getAttribute('xml:lang') || '',
    sectionIndex: typeof view.renderer?.primaryIndex === 'number' ? view.renderer.primaryIndex : -1,
    chapter: (view.lastLocation?.tocItem?.label || '').trim(),
  }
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
  try {
    const resolved = view.resolveCFI(cfi)
    const index = resolved?.index
    const anchor = resolved?.anchor
    const content = view.renderer?.getContents?.().find(item => item.index === index)
    if (!content?.doc || !anchor) return []
    const range = anchor(content.doc)
    return range ? rangeViewportRects(content.doc, range) : []
  } catch {
    return []
  }
}

let curlPreview = null
let nativeCurlEnabled = false
let committedCurlPage = null
let curlVisit = 0
let curlAutoTurnSeq = 0
const curlAutoTurns = new Map()
const curlPageKey = () => view.renderer?.nativePageKey ?? view.lastLocation?.cfi ?? null
const recordCurlPage = page => {
  if (page && page !== committedCurlPage) {
    committedCurlPage = page
    curlVisit++
  }
}

function sendTapZone(x) {
  // Foliate has already mapped the chapter's click to the outer reader viewport.
  const width = window.innerWidth || 1
  const ratio = (Number.isFinite(x) ? x : width * 0.5) / width
  const zone = ratio < 0.28 ? 'left' : ratio > 0.72 ? 'right' : 'center'
  send('tap', { zone, scrolling: Boolean(view.renderer?.scrolled), curlVisit })
}

const MAX_READER_IMAGE_BYTES = 16 * 1024 * 1024
const NATIVE_RASTER_IMAGE_MIMES = new Set(['image/jpeg', 'image/png', 'image/webp', 'image/gif'])
let imageEventSeq = 0
let lastExtractedImage = null

function arrayBufferToBase64(buffer) {
  const bytes = new Uint8Array(buffer)
  const chunkSize = 0x8000
  let binary = ''
  for (let offset = 0; offset < bytes.length; offset += chunkSize) {
    binary += String.fromCharCode(...bytes.subarray(offset, offset + chunkSize))
  }
  return btoa(binary)
}

async function rasterizeImageSourceToPng(src, isSvg = false) {
  const img = new Image()
  img.src = src
  await img.decode()
  let width = img.naturalWidth || 1200
  let height = img.naturalHeight || 900
  const maxDim = Math.max(width, height)
  if (isSvg && maxDim < 1200) {
    const factor = 1200 / Math.max(1, maxDim)
    width = Math.round(width * factor)
    height = Math.round(height * factor)
  } else if (maxDim > 2400) {
    const factor = 2400 / maxDim
    width = Math.max(1, Math.round(width * factor))
    height = Math.max(1, Math.round(height * factor))
  }
  const canvas = document.createElement('canvas')
  canvas.width = width
  canvas.height = height
  const ctx = canvas.getContext('2d')
  if (!ctx) throw new Error('Canvas context unavailable')
  ctx.drawImage(img, 0, 0, width, height)
  const png = await new Promise(resolve => canvas.toBlob(resolve, 'image/png'))
  if (!png) throw new Error('Failed to encode PNG image')
  return png
}

async function rasterizeImageBlobToPng(blob) {
  const objectUrl = URL.createObjectURL(blob)
  try {
    return await rasterizeImageSourceToPng(objectUrl, blob.type === 'image/svg+xml')
  } finally {
    URL.revokeObjectURL(objectUrl)
  }
}

function normalizeImageRect(detail) {
  const rect = detail?.rect
  if (!rect || typeof rect !== 'object') return null
  const x = Number(rect.x)
  const y = Number(rect.y)
  const width = Number(rect.width)
  const height = Number(rect.height)
  if (!Number.isFinite(x) || !Number.isFinite(y) || !Number.isFinite(width) || !Number.isFinite(height)) return null
  if (width <= 0 || height <= 0) return null
  return { x, y, width, height }
}

async function extractReaderImagePayload(detail) {
  const src = typeof detail?.src === 'string' ? detail.src : ''
  if (!src) return null
  const rect = normalizeImageRect(detail)
  if (lastExtractedImage && lastExtractedImage.src === src) {
    return {
      ...lastExtractedImage.payload,
      alt: typeof detail.alt === 'string' ? detail.alt : '',
      title: typeof detail.title === 'string' ? detail.title : '',
      sectionIndex: typeof detail.sectionIndex === 'number' ? detail.sectionIndex : 0,
      kind: detail.kind === 'svg-image' ? 'svg-image' : 'image',
      rect,
    }
  }
  let blob = null
  try {
    const response = await fetch(src)
    if (response.ok) blob = await response.blob()
  } catch {
    blob = null
  }
  if (!blob || !blob.size) {
    blob = await rasterizeImageSourceToPng(src, detail.kind === 'svg-image')
  }
  if (!blob.size || blob.size > MAX_READER_IMAGE_BYTES) return null
  let mimeType = (blob.type || '').split(';', 1)[0].trim().toLowerCase()
  if (!NATIVE_RASTER_IMAGE_MIMES.has(mimeType)) {
    blob = await rasterizeImageBlobToPng(blob)
    mimeType = 'image/png'
    if (!blob.size || blob.size > MAX_READER_IMAGE_BYTES) return null
  }
  const dataBase64 = arrayBufferToBase64(await blob.arrayBuffer())
  const basePayload = { dataBase64, mimeType }
  lastExtractedImage = { src, payload: basePayload }
  return {
    ...basePayload,
    alt: typeof detail.alt === 'string' ? detail.alt : '',
    title: typeof detail.title === 'string' ? detail.title : '',
    sectionIndex: typeof detail.sectionIndex === 'number' ? detail.sectionIndex : 0,
    kind: detail.kind === 'svg-image' ? 'svg-image' : 'image',
    rect,
  }
}

function isTinyDecorativeImage(detail) {
  const w = Number(detail?.width) || 0
  const h = Number(detail?.height) || 0
  return w > 0 && h > 0 && w < 40 && h < 40
}

function shouldOpenImageOnTap(detail) {
  if (isFixedLayout) return false
  if (isTinyDecorativeImage(detail)) return false
  if (!view.renderer?.scrolled) {
    const viewportWidth = window.innerWidth || 1
    const ratio = (Number.isFinite(detail?.x) ? detail.x : viewportWidth * 0.5) / viewportWidth
    const inEdgeTurnZone = ratio < 0.28 || ratio > 0.72
    const renderedWidth = Number(detail?.width) || 0
    const spansEdge = detail?.sectionIndex === 0 || renderedWidth >= viewportWidth * 0.72
    if (inEdgeTurnZone && spansEdge) return false
  }
  return true
}

async function emitNativeImageEvent(eventType, detail, extra = {}) {
  const seq = ++imageEventSeq
  try {
    const payload = await extractReaderImagePayload(detail)
    if (seq !== imageEventSeq) return
    if (!payload) {
      if (eventType === 'open-image') sendTapZone(detail?.x)
      return
    }
    send(eventType, { ...payload, ...extra })
  } catch (error) {
    console.warn('[reader-host] image extraction failed', error)
    if (eventType === 'open-image' && seq === imageEventSeq) sendTapZone(detail?.x)
  }
}

view.addEventListener('click-view', ({ detail }) => sendTapZone(detail?.x))
view.addEventListener('open-media', ({ detail }) => {
  if (!shouldOpenImageOnTap(detail)) {
    sendTapZone(detail?.x)
    return
  }
  void emitNativeImageEvent('open-image', detail)
})
view.addEventListener('open-media-menu', ({ detail }) => {
  // iOS keeps WKWebView's native image long-press preview menu (with Live Text subject lift).
  if (host.platform === 'ios' || isTinyDecorativeImage(detail)) return
  void emitNativeImageEvent('image-context-menu', detail, {
    x: Number.isFinite(detail?.x) ? detail.x : 0,
    y: Number.isFinite(detail?.y) ? detail.y : 0,
  })
})

async function navigate(target, operation, activity = 'jump') {
  if (curlPreview) await curlPreview.finished
  if (!ready || navigating) return false
  const passive = activity === 'passive'
  navigating = true
  sectionLoadFailed = false
  currentActivity = activity
  lastNavigationTarget = passive ? null : target
  if (!passive) {
    if (speechActive) speechFollowDetached = true
    publishAutoEvent('userJump')
    publishBookmarkState()
    reportSectionLoading()
  }
  publishAutoEvent('navigatePending', { pending: true })
  try {
    const result = await operation()
    if (sectionLoadFailed) throw new Error('Section load failed')
    lastNavigationTarget = null
    if (!passive) send('navigated')
    return passive ? result : true
  } catch (error) {
    if (passive) throw error
    if (error?.name === 'AbortError' || (activity === 'sync' && host.acknowledgesSync)) return false
    console.error(error)
    send('navigation-error')
    return false
  } finally {
    currentActivity = 'continuous'
    navigating = false
    publishBookmarkState()
    if (!passive) {
      reportSectionLoading()
    }
    publishAutoEvent('navigatePending', { pending: false })
    if (deferredSync) {
      const queued = deferredSync
      deferredSync = null
      queueMicrotask(() => void restoreSyncedPosition(queued.progress, queued.updatedAt, queued.requestedAt))
    }
  }
}

function reportSectionLoading() {
  send('section-loading', {
    loading: sectionLoad !== null,
    jumping: navigating && (currentActivity === 'jump' || currentActivity === 'sync'),
    cover: sectionLoad?.cover === true,
    active: navigating,
    kind: currentActivity,
  })
}

function lastReadableSectionIndex() {
  const sections = activeBook?.sections ?? []
  for (let index = sections.length - 1; index >= 0; index--) {
    if (sections[index]?.linear !== 'no' && sections[index]?.id) return index
  }
  return -1
}

function inLastReadableSection() {
  const last = lastReadableSectionIndex()
  return last >= 0 && view.lastLocation?.section?.current === last
}

function setSafeArea(insets) {
  for (const edge of ['top', 'right', 'bottom', 'left']) {
    document.documentElement.style.setProperty(`--bd-safe-area-${edge}`, `${insets?.[edge] ?? 0}px`)
  }
  view.renderer?.render?.()
}

async function goTo(target) {
  if (!await view.goTo(target) || sectionLoadFailed) throw new Error('Navigation target unavailable')
}

async function jumpToHref(href) {
  if (!href) return false
  const departure = view.lastLocation?.cfi
  if (await navigate({ kind: 'href', value: href }, () => goTo(href))) {
    if (departure && view.lastLocation?.cfi && view.lastLocation.cfi !== departure) {
      jumpHistory.push(departure)
      emitNavigationHistory()
    }
    historyAutoHide.reset?.()
    return true
  }
  return false
}

async function navigateHistory(direction) {
  if (!ready || navigating) return
  const departure = view.lastLocation?.cfi
  if (!departure) return
  const target = jumpHistory[direction](departure)
  if (!target) return
  if (!await navigate({ kind: 'history', value: direction }, () => goTo(target))) {
    jumpHistory[direction === 'back' ? 'forward' : 'back'](target)
  }
  historyAutoHide.reset?.()
  emitNavigationHistory()
}

function turn(direction) {
  if (direction !== 'next' && direction !== 'prev') return
  return navigate({ kind: 'turn', value: direction }, () => view[direction](), 'continuous')
}

/**
 * Restores a synced position. The Android bridge passes the serialized progress record and
 * `updatedAt` (echoed back in `sync-restored`); the iOS bridge passes `(cfi, fraction, requestedAt)`.
 * Returns true when the position is already current or restored, false when the target is unavailable
 * and null when the restore was deferred until the current navigation settles.
 */
async function restoreSyncedPosition(progressOrCfi, updatedAtOrFraction, requestedAt) {
  const iosShape = typeof progressOrCfi === 'string' || progressOrCfi == null
  const progress = iosShape
    ? {
        cfi: typeof progressOrCfi === 'string' && progressOrCfi ? progressOrCfi : null,
        fraction: typeof updatedAtOrFraction === 'number' && Number.isFinite(updatedAtOrFraction) ? updatedAtOrFraction : null,
        locationAvailable: Boolean(progressOrCfi) || (typeof updatedAtOrFraction === 'number' && Number.isFinite(updatedAtOrFraction)),
      }
    : progressOrCfi
  const updatedAt = iosShape ? (requestedAt ?? 0) : updatedAtOrFraction
  if (!ready || navigating) {
    if (iosShape) return false
    if (!deferredSync || updatedAt > deferredSync.updatedAt) deferredSync = { progress, updatedAt, requestedAt }
    return null
  }
  const target = getProgressRestoreTarget(progress, window.publicationInput.revisionId)
  const fragment = iosShape ? (progress.fraction ?? undefined) : progress.fraction
  const fraction = progress.locationAvailable === false ? undefined
    : target.fraction ?? fragment ?? (typeof progress.percent === 'number' ? progress.percent / 100 : undefined)
  if ((!target.contentCfi && progress.locationAvailable === false)
      || view.keepsSyncedPosition(target.contentCfi, requestedAt)) {
    send('sync-restored', { updatedAt })
    return true
  }
  let restored = false
  try {
    restored = Boolean(await navigate({ kind: 'sync', progress, updatedAt: updatedAt ?? 0, requestedAt }, async () => {
      if (target.contentCfi && await view.goTo(target.contentCfi) && !sectionLoadFailed) return
      if (sectionLoadFailed || !Number.isFinite(fraction)) throw new Error('Remote position is unavailable for this revision')
      await view.goToFraction(Math.max(0, Math.min(1, fraction)))
    }, 'sync'))
  } catch {
    restored = false
  }
  if (restored) send('sync-restored', { updatedAt })
  return restored
}

// --- Headless Import Validation Mode ---

async function runImportValidation(init) {
  try {
    configure({ useWebWorkers: false })
    const fileName = init.fileName || 'book.epub'
    const normalizeTitle = init.normalizeTitle !== false
    let book
    let txtMetadata

    if (init.convertText ?? (init.format === 'txt')) {
      const response = await fetch(host.assetUrl('publication'))
      if (!response.ok) throw new Error('TXT source unavailable')
      const txtBlob = await response.blob()
      const conversion = init.conversion && typeof init.conversion === 'object' ? init.conversion : {}
      const txtFileName = typeof conversion.fileName === 'string' && conversion.fileName ? conversion.fileName : fileName
      const fileMeta = buildTxtFileMetadataSource(txtFileName, normalizeTitle, true).values
      const title = fileMeta.title || conversion.title || txtFileName.replace(/\.[^.]+$/, '') || txtFileName
      const contentId = conversion.contentRevision || init.contentRevision || `urn:bookdock:txt:${Date.now()}`
      const prepared = await prepareLocalTxt(txtBlob, txtFileName, title, contentId, init.tocRule || undefined)
      await streamBlobChunks('epub', prepared.publication)
      await streamBlobChunks('text', prepared.normalizedText)
      const factsBlob = new Blob([JSON.stringify(prepared.source)], { type: 'application/json' })
      await streamBlobChunks('facts', factsBlob)
      if (init.conversionOnly) {
        send('validated', { metadata: {} })
        return
      }
      txtMetadata = init.conversion ? fileMeta : { title, authors: fileMeta.authors || [] }
      book = await openZipEpub(new ZipReader(new BlobReader(prepared.publication)))
    } else {
      book = await openPublicationSource({ source: 'local', localArchiveSize: init.localArchiveSize })
    }

    if (init.wordCountOnly) {
      const wordCount = await countEpubWords(book)
      send('validated', { metadata: { wordCount } })
      return
    }

    await attachBookTransforms(book)
    await view.open(book)
    view.renderer?.setAttribute('max-column-count', '1')
    await view.init({ showTextStart: true })
    if (!view.lastLocation?.cfi) {
      throw new Error('No readable page')
    }
    if (txtMetadata) {
      send('validated', { metadata: txtMetadata })
      return
    }
    const metadata = publicationMetadata(book.metadata ?? {}, fileName, normalizeTitle).values
    const cover = await loadEmbeddedCover(book).catch(() => null)
    if (cover?.size) await streamBlobChunks('cover', cover)
    send('validated', { metadata })
  } catch (error) {
    console.error(error)
    send('error', { reason: error?.message || 'validation_failed' })
  }
}

// --- Normal Reading Mode ---

function isDarkHex(hex) {
  if (typeof hex !== 'string' || !/^#[\da-f]{6}$/i.test(hex)) return false
  const r = parseInt(hex.slice(1, 3), 16)
  const g = parseInt(hex.slice(3, 5), 16)
  const b = parseInt(hex.slice(5, 7), 16)
  return (0.299 * r + 0.587 * g + 0.114 * b) < 128
}

function publishAppearance(layout, resolved, renderedPageChanged = false) {
  const dark = isDarkHex(layout.background ?? resolved?.pageBackground)
  if (dark !== darkAnnotationTheme) {
    darkAnnotationTheme = dark
    marksUpdate = marksUpdate.then(async () => {
      await Promise.allSettled(paintedMarks.map(mark => view.addAnnotation(mark)))
      if (focusedIdeaMark) await view.addAnnotation(focusedIdeaMark)
    }).catch(() => {})
  }
  selectionTintHex = layout?.primary || layout?.foreground || null
  publishedLayout = layout
  ttsHighlightStyle = resolveTtsHighlightStyle({
    bg: layout.background || resolved?.pageBackground || '#F4F4F4',
    fg: layout?.foreground || (dark ? '#e5e5e7' : '#1c1917'),
    primary: layout?.primary || (dark ? '#a1a1aa' : '#57534e'),
  })
  applyTtsHighlightStyle(document)
  applyTtsHighlightStyle(view.renderer)
  for (const content of view.renderer?.getContents?.() ?? []) {
    if (content?.doc) {
      applySelectionTint(content.doc)
      applyTtsHighlightStyle(content.doc)
    }
  }
  if (!resolved) return
  send('appearance-resolved', {
    // Mirrors the iOS "appearance-layout" notice: native drops stale curl snapshots once an apply re-rendered the page.
    renderedPageChanged,
    layout: {
      ...layout,
      readingThemeMode: resolved.mode,
      lightReadingThemeId: resolved.lightThemeId,
      darkReadingThemeId: resolved.darkThemeId,
    },
    presetSnapshot: resolved.presetSnapshot,
    themeState: {
      themes: resolved.themes,
      palettes: resolved.palettes,
      cssCards: resolved.cssCards,
      highlightCards: resolved.highlightCards,
      selectedThemeId: resolved.selectedThemeId,
      lightThemeId: resolved.lightThemeId,
      darkThemeId: resolved.darkThemeId,
      effectivePaletteId: resolved.effectivePaletteId,
      effectiveCssId: resolved.effectiveCssId,
      cssMode: resolved.cssMode,
      effectiveHighlightIds: resolved.effectiveHighlightIds,
      slot: resolved.slot,
      pageBackground: resolved.pageBackground,
    },
  })
}

async function startReading(init) {
  const bootStart = performance.now()
  const bootStages = []
  const markBootStage = name => bootStages.push([name, Math.round(performance.now() - bootStart)])
  try {
    bookFormat = init.format || 'epub'
    if (init.labels) labels = { ...labels, ...init.labels }
    if (init.safeArea) setSafeArea(init.safeArea)
    prefetchActive = init.active !== false
    footnoteBackBtn.setAttribute('aria-label', labels.back)
    footnoteCloseBtn.setAttribute('aria-label', labels.close)
    if (init.touchAnnotationHitArea) view.setAttribute('touch-annotation-hit-area', '')

    const themeSource = init.themeSource || {}
    const resolvedAppearance = resolveNativeReadingTheme(themeSource, Boolean(init.systemDark))
    const openingLayout = init.appearance ? init : resolvedAppearance.layout
    const chineseConversion = openingLayout.chineseConversion ?? init.chineseConversion ?? 'off'
    const cleanReading = Boolean(openingLayout.cleanReading ?? init.cleanReading)
    searchHistory = Array.isArray(init.searchHistory) ? init.searchHistory : []
    window.publicationInput = {
      title: init.title || '',
      format: bookFormat,
      revisionId: init.revisionId || '',
      chapterRemainingTimeTemplate: init.chapterRemainingTimeTemplate || '{minutes} min left',
      wordsPerMinute: init.wordsPerMinute ?? null,
      chineseConversion,
      cleanReading,
      serverSearch: Boolean(init.serverSearch),
      replacements: [],
    }

    appearanceController = createReaderAppearance(view, null, themeSource, ({ bg, fg }) => {
      document.documentElement.style.setProperty('--bd-bg', bg)
      document.documentElement.style.setProperty('--bd-fg', fg)
    }, init.appearance ? undefined : { hideMarginalsAtEnd: false, allowSingleLineAtPageBreak: true })

    appearanceController.warmOpeningFont(resolvedAppearance.layout.fontFamily)
    // The host resolves rules from disk while the publication opens; start the round trip
    // first so both proceed in parallel. The await below still freezes the rules before
    // Foliate loads any chapter or transforms the TOC.
    const openingRules = init.resolveReplacementRules ? new Promise(resolve => {
      receiveOpeningRules = resolve
      send('resolve-replacement-rules')
    }) : null
    const book = await openPublicationSource(init)
    markBootStage('publication-open')
    activeBook = book
    isFixedLayout = book.rendition?.layout === 'pre-paginated'
    if (!isFixedLayout && typeof createEpubChapterMetrics === 'function') {
      try {
        appearanceController.setEpubChapterMetrics(createEpubChapterMetrics(book))
      } catch {
        // Fallback to per-section word counting inside reader-appearance.js.
      }
    }
    const rules = openingRules ? await openingRules : init.replacements
    const replacements = Array.isArray(rules) ? rules : []
    markBootStage('replacement-rules')
    window.publicationInput.replacements = replacements
    await attachBookTransforms(book, { cleanReading, chineseConversion, replacements })
    markBootStage('markup-transforms')

    await view.open(book)
    markBootStage('view-open')
    if (init.nativeInlineMedia) {
      view.renderer.setAttribute('book-format', bookFormat)
      view.renderer.setAttribute('native-inline-media', '')
      view.renderer.setAttribute('max-column-count', '1')
    }
    if (init.nativeGutterLimit && !isFixedLayout) {
      view.renderer.setAttribute('native-gutter-limit', String(init.nativeGutterLimit))
      view.renderer.addEventListener('native-gutter-limit', ({ detail: limit }) => send('native-gutter-limit', { limit }))
    }
    if (init.endOfBook) endOfBook = createEndOfBook(view, send, lastReadableSectionIndex)
    if (init.mediaOverlay) {
      mediaOverlay = createMediaOverlay(view, book, publicationSource, send, async () => {
        await autoReading.stop()
        if (speechActive) stopSpeech()
        pauseInlineMedia()
      }, () => speechActive)
    }

    const applied = await appearanceController.apply(
      init.appearance ?? { source: themeSource, systemDark: Boolean(init.systemDark), reduceMotion: matchMedia('(prefers-reduced-motion: reduce)').matches },
      false,
    )
    if (applied?.layout) publishAppearance(applied.layout, init.appearance ? null : resolvedAppearance)
    markBootStage('appearance')
    updateReaderPrefetch()

    for (const name of ['wheel', 'touchstart', 'touchmove', 'touchend', 'touchcancel']) {
      view.renderer.addEventListener(name, observeGesture, { passive: true, capture: true })
    }
    autoPreferences = {
      mode: 'timed',
      speed: 30,
      readingMode: view.renderer.scrolled && !isFixedLayout ? 'scroll' : 'page',
    }
    autoReading = new AutoReadingController({
      on: (name, listener) => {
        const callback = event => listener(event.detail)
        autoEvents.addEventListener(name, callback)
        return () => autoEvents.removeEventListener(name, callback)
      },
      isAtEnd: () => view.renderer?.atEnd === true,
      setAutoReadingActive: () => {},
      scrollByPixels: async distance => {
        if (navigating) return true
        return await navigate({ kind: 'auto', value: 'scroll' }, () => view.renderer.scrollByPixels(distance), 'passive')
      },
      scrollByPages: async () => {
        if (nativeCurlEnabled && autoPreferences.readingMode === 'page' && !view.renderer?.atEnd) {
          const handled = await new Promise(resolve => {
            const requestId = ++curlAutoTurnSeq
            curlAutoTurns.set(requestId, resolve)
            send('curl-auto-turn', { requestId, direction: 'next' })
          })
          if (handled) return true
        }
        return navigate(
          { kind: 'auto', value: 'page' },
          () => view.next(autoPreferences.readingMode === 'scroll'
            ? Math.round(view.renderer.size * 0.92)
            : undefined),
          'passive',
        )
      },
    }, autoPreferences)
    autoReading.subscribe(() => {
      send('auto-reading-state', autoReading.getSnapshot())
    })

    view.addEventListener('load', ({ detail }) => {
      if (detail?.doc) bindSectionDocument(detail.doc, detail.index)
    })

    view.addEventListener('draw-annotation', ({ detail: { draw, annotation, doc, range } }) => {
      const colors = { yellow: '#eab308', red: '#ef4444', purple: '#a855f7', blue: '#3b82f6', green: '#22c55e' }
      const color = /^#[\da-f]{6}$/i.test(annotation.color) ? annotation.color : colors[annotation.color] ?? '#eab308'
      const { Overlayer } = globalThis.FoliateReader
      const element = range?.startContainer?.nodeType === 1 ? range.startContainer : range?.startContainer?.parentElement
      const computedStyle = element && doc?.defaultView?.getComputedStyle?.(element)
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

    view.addEventListener('show-annotation', ({ detail: { value, range, index, rect: hitRect, hits } }) => {
      const rawHits = Array.isArray(hits) && hits.length ? hits : [{ value, range, rect: hitRect, distance: 0 }]
      const markByValue = new Map(paintedMarks.map(mark => [mark.value, mark]))
      const resolvedHits = []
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
        const spineHref = typeof index === 'number' && typeof activeBook?.sections?.[index]?.id === 'string'
          ? activeBook.sections[index].id
          : null
        const textOffset = selectionTextOffset(doc, hit.range)
        const geometry = selectionGeometry(doc, hit.range, null)
        resolvedHits.push({
          annotationId,
          cfi,
          type: mark.type,
          own: mark.own !== '0',
          text: text || ' ',
          textLength: text.length,
          rect: rect ?? geometry.rect,
          geometry: { ...geometry, rect: rect ?? geometry.rect, focusRect: geometry.focusRect ?? rect },
          spineHref,
          textOffset,
          distance: typeof hit.distance === 'number' ? hit.distance : 0,
          tocItem: view.getProgressOf?.(index, hit.range)?.tocItem ?? view.lastLocation?.tocItem,
          doc,
        })
      }
      if (!resolvedHits.length) return
      nativeSelectionDocument = null
      resolvedHits[0].doc?.getSelection?.()?.removeAllRanges?.()
      const ideaHits = resolvedHits
        .filter(item => item.type === 'note')
        .sort((a, b) => {
          if (a.textLength !== b.textLength) return a.textLength - b.textLength
          if (a.own !== b.own) return a.own ? -1 : 1
          return a.distance - b.distance
        })
      const highlightHits = resolvedHits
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
        })
        send('idea-hit', {
          ideas: ideaHits.map(serializeHit),
          highlights: highlightHits.map(serializeHit),
          chapter: ideaHits[0].tocItem?.label || '',
        })
        return
      }

      const primary = highlightHits[0]
      if (!primary) return
      send('selection', {
        cfi: primary.cfi,
        text: primary.text,
        chapter: primary.tocItem?.label || '',
        rect: primary.rect,
        chapterHref: primary.tocItem?.href?.length <= 2000 ? primary.tocItem.href : null,
        geometry: primary.geometry,
        spineHref: primary.spineHref,
        textOffset: primary.textOffset,
        annotationId: primary.annotationId,
      })
    })

    view.addEventListener('create-overlay', ({ detail }) => {
      if (typeof detail?.index === 'number') {
        paintSearchHits(new Set([detail.index]))
        void appearanceController?.refresh?.(detail.index)?.catch?.(() => {})
      }
      for (const mark of paintedMarks) void view.addAnnotation?.(mark)?.catch?.(() => {})
      if (focusedIdeaMark) void view.addAnnotation?.(focusedIdeaMark)?.catch?.(() => {})
    })

    view.addEventListener('external-link', openExternalLink)
    view.addEventListener('link', event => handleBookLink(book, event))
    view.renderer.addEventListener('cover-load', ({ detail: { state, index, generation, cover } }) => {
      if (state === 'loading') {
        sectionLoad = { generation, cover }
      } else if (sectionLoad?.generation === generation) {
        if (state === 'failed') {
          sectionLoadFailed = true
          if (ready && !navigating) {
            lastNavigationTarget = { kind: 'section', value: index }
            send('navigation-error')
          }
        }
        if (state === 'finished') sectionLoad = null
      }
      reportSectionLoading()
    })

    let lastRelocatePos = null
    view.addEventListener('relocate', ({ detail }) => {
      endOfBook?.render()
      // Preview and restore both need the visible page's marginals, without publishing progress.
      appearanceController?.updateMarginals()
      if (curlPreview) return
      if (!detail?.cfi) return
      const r = view.renderer
      const chapterIndex = detail.section?.current
      if (ready && prefetchActive && !document.hidden && chapterIndex !== lastRelocatePos?.chapterIndex) {
        nextSection?.schedule(chapterIndex)
      }
      const scrolled = r?.getAttribute('flow') === 'scrolled'
      const start = scrolled ? r?.start : undefined
      const page = scrolled ? undefined : detail.chapterLocation?.current
      let movedScreens = 0
      if (lastRelocatePos) {
        if (chapterIndex !== undefined && lastRelocatePos.chapterIndex !== undefined && chapterIndex !== lastRelocatePos.chapterIndex) {
          movedScreens = 1
        } else if (start !== undefined && lastRelocatePos.start !== undefined && r.size > 0) {
          movedScreens = Math.abs(start - lastRelocatePos.start) / r.size
        } else if (page !== undefined && lastRelocatePos.page !== undefined) {
          movedScreens = Math.abs(page - lastRelocatePos.page)
        }
      }
      if (lastRelocatePos && chapterIndex !== lastRelocatePos.chapterIndex && activeInlineMedia
          && !activeInlineMedia.webkitDisplayingFullscreen
          && activeInlineMedia.ownerDocument.fullscreenElement !== activeInlineMedia) activeInlineMedia.pause()
      const previousFraction = lastRelocatePos?.fraction
      lastRelocatePos = { chapterIndex, start, page, fraction: detail.fraction }
      const interactive = (performance.now() - gestureAt) < 1800
        && ['scroll', 'container-scroll', 'snap', 'page'].includes(detail.reason)
      const jump = detail.reason === 'navigation' || (interactive &&
        Math.abs(detail.fraction - previousFraction) > Math.min(0.02, 2 / Math.max(1, book.sections.length)))
      let activity = currentActivity
      if (!navigating && activity === 'continuous') {
        if (autoReading?.getSnapshot().status === 'running' && !interactive) activity = 'passive'
        else if (init.trackReadingActivity && jump) activity = 'jump'
        else if (!interactive && (init.trackReadingActivity || detail.reason === 'anchor')) activity = 'passive'
      }
      if (ready && currentActivity !== 'jump' && currentActivity !== 'sync') {
        historyAutoHide.trackRelocate?.(movedScreens, chapterIndex)
      }
      const curlPage = curlPageKey()
      recordCurlPage(curlPage)
      if (!ready && init.deferInitialPosition) return
      mediaOverlay?.publish()
      send('relocate', {
        cfi: endOfBook?.position() ?? detail.cfi,
        fraction: typeof detail.fraction === 'number' ? detail.fraction : null,
        chapter: detail.tocItem?.label || '',
        chapterHref: detail.tocItem?.href || '',
        activity,
        atBookStart: view.renderer?.atStart === true,
        atBookEnd: view.renderer?.atEnd === true,
        inLastSection: inLastReadableSection(),
        curlPage,
        curlVisit,
      })
      publishBookmarkState()
    })

    const restore = getProgressRestoreTarget(init.progress, init.revisionId || undefined)
    currentActivity = 'initial'
    const resolved = restore.contentCfi && view.resolveNavigation(restore.contentCfi)
    if (resolved) {
      await view.init({ lastLocation: restore.contentCfi, showTextStart: true })
    } else if (typeof restore.fraction === 'number' && restore.fraction > 0) {
      await view.goToFraction(restore.fraction)
    } else {
      await view.init({ showTextStart: true })
    }
    endOfBook?.render()
    markBootStage('first-page-render')

    if (!view.lastLocation?.cfi || view.getBoundingClientRect().height === 0) {
      throw new Error('No readable page')
    }

    appearanceController.updateMarginals()

    const chapters = flattenToc(book.toc || [])
    view.startViewportActivityTracking()
    ready = true
    updateReaderPrefetch()
    void appearanceController?.refresh?.()?.catch?.(() => {})
    const initialCurlPage = curlPageKey()
    recordCurlPage(initialCurlPage)
    send('boot-timing', { stages: bootStages, total: Math.round(performance.now() - bootStart) })
    send('ready', {
      chapters,
      fixedLayout: isFixedLayout,
      rtl: book.dir === 'rtl',
      layout: publishedLayout,
      curlPage: curlPageKey(),
      curlVisit,
      atBookStart: view.renderer?.atStart === true,
      atBookEnd: view.renderer?.atEnd === true,
      inLastSection: inLastReadableSection(),
    })
    send('auto-reading-state', autoReading.getSnapshot())
    publishBookmarkState()
    mediaOverlay?.publish()
    send('relocate', {
      cfi: endOfBook?.position() ?? view.lastLocation.cfi,
      fraction: typeof view.lastLocation.fraction === 'number' ? view.lastLocation.fraction : null,
      atBookStart: view.renderer?.atStart === true,
      atBookEnd: view.renderer?.atEnd === true,
      inLastSection: inLastReadableSection(),
      chapter: view.lastLocation.tocItem?.label || '',
      chapterHref: view.lastLocation.tocItem?.href || '',
      activity: 'initial',
      curlPage: initialCurlPage,
      curlVisit,
    })
    currentActivity = 'continuous'
  } catch (error) {
    console.error(error)
    send('error', { reason: error?.message || 'open_failed' })
  }
}

function openExternalLink(event) {
  event.preventDefault()
  const href = event.detail?.href
  if (/^(?:https?:\/\/|mailto:)/i.test(href ?? '')) send('external-link', { href })
}

function handleBookLink(book, event, parent) {
  const { href, index, a } = event.detail
  if (parent?.reference && href &&
      footnoteHandler.isReturnLink(book, href, parent.reference.index, parent.reference.a)) {
    event.preventDefault()
    popFootnote()
    return
  }
  if (!parent && footnoteStack.length > 0) closeFootnoteOverlay()
  cancelPendingFootnote()
  const content = document.createElement('div')
  const reference = { a, index }
  const request = footnoteHandler.handle(book, event, noteView => {
    appearanceController?.applyFootnoteStyles(noteView)
    noteView.classList.add('bd-footnote-view')
    noteView.addEventListener('external-link', openExternalLink)
    noteView.addEventListener('link', nested => handleBookLink(book, nested, { reference }))
    content.append(noteView)
    footnoteBodyEl.append(content)
    footnoteBackdrop.hidden = false
  })
  if (!request) {
    event.preventDefault()
    if (href) {
      closeFootnoteOverlay()
      void jumpToHref(href)
    }
    return
  }
  const pending = { id: request.requestId, content }
  pendingFootnote = pending
  send('footnote-state', { open: true })
  void request.then(result => {
    if (pendingFootnote !== pending) {
      if (result.view) footnoteHandler.dispose(result.view)
      return
    }
    pendingFootnote = null
    if (result.kind === 'inline') {
      const theme = appearanceController?.getFootnoteTheme?.()
      const noteFontSize = Math.max(13, Math.min(20, Math.round((theme?.fontSize ?? 18) * 0.92)))
      const noteLineHeight = Math.max(1.5, Math.min(1.85, theme?.lineHeight ?? 1.6))
      content.textContent = result.text
      content.style.cssText = `box-sizing:border-box;padding:12px 16px;overflow-wrap:anywhere;white-space:pre-wrap;font-size:${noteFontSize}px;line-height:${noteLineHeight};`
      if (theme?.fontFamily) content.style.fontFamily = theme.fontFamily
      footnoteBodyEl.append(content)
    } else if (result.kind !== 'open') {
      content.remove()
      if (result.kind === 'fallback' && result.href) {
        closeFootnoteOverlay()
        void jumpToHref(result.href)
      } else {
        renderFootnoteOverlay()
      }
      return
    } else {
      const doc = result.view?.renderer?.getContents?.()?.[0]?.doc
      if (doc?.body) {
        const measured = Math.ceil(Math.max(
          doc.documentElement?.getBoundingClientRect?.().height ?? 0,
          doc.body.getBoundingClientRect?.().height ?? 0,
          doc.body.scrollHeight ?? 0,
        ))
        if (measured > 0) {
          result.view.style.height = `${Math.min(measured + 4, Math.round(window.innerHeight * 0.68) - 44)}px`
        }
      }
    }
    footnoteStack.push({ type: result.type, href: result.href, view: result.view, reference, content })
    renderFootnoteOverlay()
  }).catch(() => {
    if (pendingFootnote !== pending) return
    closeFootnoteOverlay()
    if (href) void jumpToHref(href)
  })
}

let notesFormatter

async function applyAppearance(options, resolved) {
  if (curlPreview) await curlPreview.finished
  gestureAt = -Infinity
  const previousActivity = currentActivity
  currentActivity = 'passive'
  try {
    const applied = await appearanceController.apply(options)
    if (!applied?.layout) return
    if (autoPreferences && autoReading) {
      autoPreferences.readingMode = applied.layout.scrolling && !isFixedLayout ? 'scroll' : 'page'
      autoReading.setPreferences(autoPreferences)
    }
    publishAppearance(applied.layout, resolved, applied.renderedPageChanged)
    endOfBook?.render()
    for (const entry of footnoteStack) {
      if (entry.view) appearanceController.applyFootnoteStyles(entry.view)
    }
    if (!resolved) await request('appearance-layout', applied)
  } finally {
    if (!navigating && currentActivity === 'passive') currentActivity = previousActivity
  }
}

globalThis.bookdockReader = {
  mediaOverlay: (action, payload) => mediaOverlay?.control(action, payload),
  syncState() {
    lastBookmarkStateKey = ''
    publishBookmarkState()
    mediaOverlay?.publish()
  },
  setEndOfBookState: state => endOfBook?.setState(state),
  async exportNotes(requestId, data, format, language) {
    try {
      notesFormatter ??= new Promise((resolve, reject) => {
        const script = document.createElement('script')
        script.src = './native-catalog.js'
        script.onload = () => resolve(globalThis.BookDockCatalog)
        script.onerror = reject
        document.head.append(script)
      })
      const catalog = await notesFormatter
      const { text } = catalog.formatArchive(data, format, language)
      send('notes-export', { requestId, text })
    } catch {
      notesFormatter = undefined
      send('notes-export', { requestId })
    }
  },
  turn,
  fraction(value) {
    if (!Number.isFinite(value)) return Promise.resolve(false)
    const target = Math.max(0, Math.min(1, value))
    return navigate({ kind: 'jump', value: target }, () => view.goToFraction(target))
  },
  setWordsPerMinute(value) {
    appearanceController?.setWordsPerMinute?.(value)
  },
  setNativeCurl(enabled) {
    nativeCurlEnabled = Boolean(enabled)
    appearanceController?.setNativeCurl?.(nativeCurlEnabled)
  },
  curlPageKey,
  async curlPreviewBegin(requestId, offset, sourcePage) {
    const r = view.renderer
    if (!r?.beginNativePagePreview) {
      send('curl-result', { requestId, result: false })
      return
    }
    if (!nativeCurlEnabled || navigating || curlPreview || !sourcePage || sourcePage !== curlPageKey()) {
      send('curl-result', { requestId, result: null })
      return
    }
    let finish
    const finished = new Promise(resolve => { finish = resolve })
    const preview = { finished, finish }
    curlPreview = preview
    let restore
    try {
      preview.started = r.beginNativePagePreview(offset)
      restore = await preview.started
      if (restore) {
        send('curl-result', { requestId, result: curlPageKey() })
        return
      }
      send('curl-result', { requestId, result: restore === null ? null : false })
    } catch {
      send('curl-result', { requestId, result: null })
    } finally {
      if (!restore) {
        curlPreview = null
        finish()
      }
    }
  },
  async curlPreviewEnd(requestId) {
    const preview = curlPreview
    let result = null
    if (preview) {
      // Parking and native cancellation can both request the same restore.
      preview.restoring ??= (async () => {
        try {
          const restore = await preview.started
          if (!restore) return null
          const capturedPage = curlPageKey()
          await restore()
          return { capturedPage, restoredPage: curlPageKey() }
        } catch {
          return null
        } finally {
          if (curlPreview === preview) curlPreview = null
          preview.finish()
        }
      })()
      result = await preview.restoring
    }
    if (requestId != null) send('curl-result', { requestId, result })
  },
  async curlTurn(requestId, direction, automatic, sourcePage, sourceVisit) {
    const r = view.renderer
    let destination = null
    await navigate(
      { kind: 'turn', value: direction },
      async () => {
        if (!sourcePage || sourcePage !== curlPageKey() || sourceVisit !== curlVisit) return
        if (r?.turnNativePage && !r.scrolled) await r.turnNativePage(direction === 'next' ? 1 : -1, sourcePage)
        else if (direction === 'next') await view.next()
        else await view.prev()
        const after = curlPageKey()
        if (after && after !== sourcePage) {
          recordCurlPage(after)
          destination = { page: after, visit: curlVisit }
        }
      },
      automatic ? 'passive' : 'continuous',
    )
    send('curl-result', { requestId, result: destination })
  },
  completeCurlAutoTurn(requestId, handled) {
    const resolve = curlAutoTurns.get(requestId)
    if (!resolve) return
    curlAutoTurns.delete(requestId)
    resolve(Boolean(handled))
  },
  chapter: jumpToHref,
  goBack: () => navigateHistory('back'),
  goForward: () => navigateHistory('forward'),
  search: (query, generation) => runSearch(query, generation),
  clearSearch: generation => clearSearchState(generation, true),
  setSearchHighlightsVisible,
  // Called when the host parks this page for same-book residency: stop everything that
  // consumes timers or state, but keep the book, position and annotations alive.
  park() {
    if (curlPreview) void this.curlPreviewEnd()
    this.setPrefetchActive(false)
    void autoReading?.stop()
    if (speechActive) stopSpeech(false)
    clearSearchState(searchGeneration + 1, true)
    this.clearSelection()
    closeFootnoteOverlay()
  },
  setServerSearchEnabled(enabled) {
    if (window.publicationInput) window.publicationInput.serverSearch = Boolean(enabled)
  },
  receiveSearchEvent,
  async searchMatch(requestId, cfi, recordHistory = true) {
    let ok = false
    try {
      ok = await jumpToSearchMatch(cfi, Boolean(recordHistory))
    } catch {
      ok = false
    }
    send('search-match-result', { requestId, cfi, ok, generation: searchGeneration })
    return ok
  },
  completePublicationSearch(generation, streamed, statusOverride) {
    if (activeSearchStream?.generation !== generation) return
    const pending = activeSearchStream
    activeSearchStream = null
    if (typeof statusOverride === 'string' && statusOverride) {
      onlineSearchTerminal = true
      finishSearch(generation, null, [], statusOverride, searchHits.size)
      pending.resolve(true)
      return
    }
    pending.resolve(Boolean(streamed))
  },
  clearSearchHistory() {
    searchHistory = []
  },
  setSearchHistory(items) {
    searchHistory = Array.isArray(items) ? items : []
  },
  async retryNavigation() {
    const target = lastNavigationTarget
    if (!target) return
    switch (target.kind) {
      case 'href': return jumpToHref(target.value)
      case 'jump': return navigate(target, () => view.goToFraction(target.value))
      case 'replacement': return this.jumpToReplacement(target.value, target.textOffset, target.replacement)
      case 'citation': return this.jumpToCitation(null, target.payload)
      case 'history': return navigateHistory(target.value)
      case 'search': return jumpToSearchMatch(target.value, Boolean(target.recordHistory))
      case 'turn': return turn(target.value)
      case 'section': return navigate(target, () => goTo(target.value), 'continuous')
      case 'sync': return restoreSyncedPosition(target.progress, target.updatedAt, target.requestedAt)
    }
  },
  restoreSyncedPosition,
  async jumpToReplacement(href, textOffset, replacement) {
    if (typeof textOffset !== 'number' || !Number.isFinite(textOffset) || textOffset < 0) {
      return jumpToHref(href)
    }
    const resolved = activeBook?.resolveHref?.(href)
    const sectionIndex = resolved?.index ?? (activeBook?.sections ?? []).findIndex(section => section?.id === href)
    if (sectionIndex < 0) {
      return jumpToHref(href)
    }
    const departure = view.lastLocation?.cfi
    const ok = await navigate({ kind: 'replacement', value: href, textOffset, replacement }, async () => {
      await view.renderer.goTo({
        index: sectionIndex,
        anchor: doc => textContentRangeNearOffset(doc, replacement ?? '', textOffset) ?? 0,
      })
    })
    const arrived = view.lastLocation?.cfi
    if (ok && departure && arrived && arrived !== departure) {
      jumpHistory.push(departure)
      emitNavigationHistory()
      historyAutoHide.reset?.()
    }
    return ok
  },
  async countReplacements(requestId, rules) {
    const patternRules = (Array.isArray(rules) ? rules : []).filter(rule => rule && rule.id && rule.pattern)
    if (!patternRules.length) {
      send('replacement-counts-result', { requestId, counts: {}, complete: true })
      return
    }
    if (!activeBook?.sections?.length) {
      send('replacement-counts-result', { requestId, counts: {}, complete: false })
      return
    }
    const counts = Object.fromEntries(patternRules.map(rule => [rule.id, 0]))
    const sections = activeBook.sections.filter(section => section?.id && section.linear !== 'no')
    let incomplete = false
    for (const section of sections) {
      let markup = null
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
    send('replacement-counts-result', { requestId, counts, complete: !incomplete })
  },
  setPrefetchActive(active) {
    prefetchActive = Boolean(active)
    updateReaderPrefetch()
    if (!prefetchActive) {
      void autoReading?.pause()
      pauseInlineMedia()
    }
  },
  async autoReading({ action, mode, speed } = {}) {
    if (!autoReading || !autoPreferences) return
    if (mode === 'timed' || mode === 'smooth') autoPreferences.mode = mode
    if (typeof speed === 'number' && Number.isFinite(speed)) autoPreferences.speed = speed
    autoReading.setPreferences(autoPreferences)
    if (action === 'pause') await autoReading.pause()
    else if (action === 'stop') await autoReading.stop()
    else if (action === 'start' && prefetchActive && !document.hidden && view.renderer?.atEnd !== true) {
      if (speechActive) stopSpeech()
      gestureAt = -Infinity
      pauseInlineMedia()
      await autoReading.start()
    }
  },
  async speech(requestId, request = {}) {
    const { action, segment, start, length } = request || {}
    const reply = (value) => send('speech-result', { requestId, result: value ?? null })
    const fail = (error) => send('speech-result', { requestId, error: error?.message || String(error) })
    try {
      if (action === 'stop') {
        stopSpeech(false)
        reply(null)
        return
      }
      if (action === 'start') {
        stopSpeech(false)
        speechActive = true
        speechFollowDetached = false
        const generation = speechGeneration
        await autoReading?.stop()
        if (generation !== speechGeneration) { reply(null); return }
        pauseInlineMedia()
        const tts = await view.initTTS(false) ?? view.tts
        const retryPosition = segment?.cfi ? view.resolveCFI(segment.cfi) : null
        const retryRange = tts && retryPosition?.index === view.renderer.primaryIndex
          ? retryPosition.anchor?.(tts.doc)
          : null
        const range = retryRange ?? view.lastLocation?.range
        if (tts && range?.startContainer?.ownerDocument === tts.doc) tts.from(range, { highlight: false })
        if (tts && !tts.currentDetail()) tts.start({ highlight: false })
        if (!retryRange && tts?.collectDetails) {
          const candidates = tts.collectDetails(24, { includeCurrent: true, offset: 1 })
          if (candidates.length > 1) {
            const chosenIndex = pickVisibleTtsStartIndex(
              candidates.map(item => cfiViewportRects(item.cfi)),
              speechViewport(),
            )
            for (let step = 0; step < chosenIndex; step++) {
              if (!tts.next({ highlight: false })) break
            }
          }
        }
        if (generation !== speechGeneration) {
          if (!speechActive) await view.initTTS(true)
          reply(null)
          return
        }
        const detail = speechDetail(tts)
        if (detail?.cfi) { reply(detail); return }
        request = { action: 'next' }
      }
      if (!speechActive) { reply(null); return }
      const generation = speechGeneration
      const activeAction = request.action
      if (activeAction === 'peek') {
        const tts = await view.initTTS(false) ?? view.tts
        if (generation !== speechGeneration || !tts?.collectDetails) { reply([]); return }
        const root = tts.doc?.documentElement
        const language = root?.getAttribute('lang') || root?.getAttribute('xml:lang') || ''
        const sectionIndex = typeof view.renderer?.primaryIndex === 'number' ? view.renderer.primaryIndex : -1
        const chapter = (view.lastLocation?.tocItem?.label || '').trim()
        const candidates = tts.collectDetails(TTS_PREFETCH_MAX_SEGMENTS, { offset: 1 })
          .filter(item => item?.cfi && item?.text)
        reply(selectTtsPrefetchWindow(candidates).map(item => ({
          text: item.text,
          cfi: item.cfi,
          language,
          sectionIndex,
          chapter,
        })))
        return
      }
      if (activeAction === 'batch') {
        const tts = await view.initTTS(false) ?? view.tts
        if (generation !== speechGeneration || !tts?.collectDetails) { reply([]); return }
        const limit = Math.max(1, Math.min(128, Number(request.limit) || 48))
        const root = tts.doc?.documentElement
        const language = root?.getAttribute('lang') || root?.getAttribute('xml:lang') || ''
        const sectionIndex = typeof view.renderer?.primaryIndex === 'number' ? view.renderer.primaryIndex : -1
        const chapter = (view.lastLocation?.tocItem?.label || '').trim()
        const items = tts.collectDetails(limit, { offset: 1 })
          .filter(item => item?.cfi && item?.text)
        reply(items.map(item => ({
          text: item.text,
          cfi: item.cfi,
          language,
          sectionIndex,
          chapter,
        })))
        return
      }
      if (activeAction === 'prevChapter' || activeAction === 'nextChapter') {
        speechFollowDetached = false
        const move = activeAction === 'prevChapter'
          ? () => view.renderer.prevSection?.()
          : () => view.renderer.nextSection?.()
        while (generation === speechGeneration) {
          const before = view.renderer.primaryIndex
          await navigate(null, move, 'passive')
          if (generation !== speechGeneration || before === view.renderer.primaryIndex) break
          const tts = await view.initTTS(false) ?? view.tts
          if (generation !== speechGeneration) { reply(null); return }
          tts?.start({ highlight: false })
          const detail = speechDetail(tts)
          if (detail?.cfi) { reply(detail); return }
        }
        reply(null)
        return
      }
      if (activeAction === 'next') {
        let tts = await view.initTTS(false) ?? view.tts
        if (generation !== speechGeneration) { reply(null); return }
        if (tts?.next()) {
          const detail = speechDetail(tts)
          if (detail) { reply(detail); return }
        }
        while (generation === speechGeneration) {
          const before = view.renderer.primaryIndex
          await navigate(null, () => view.renderer.nextSection?.(), 'passive')
          if (generation !== speechGeneration || before === view.renderer.primaryIndex) break
          tts = await view.initTTS(false) ?? view.tts
          if (generation !== speechGeneration) { reply(null); return }
          tts?.start({ highlight: false })
          const detail = speechDetail(tts)
          if (detail?.cfi) { reply(detail); return }
        }
        reply(null)
        return
      }
      if (activeAction === 'recenter') {
        speechFollowDetached = false
        const targetCfi = segment?.cfi || activeSpeechCfi
        if (targetCfi) {
          await navigate(null, () => view.goTo(targetCfi), 'passive')
          const tts = await view.initTTS(false) ?? view.tts
          tts?.highlightCfi?.(targetCfi)
        }
        reply(null)
        return
      }
      if (activeAction === 'reveal') {
        activeSpeechCfi = segment.cfi
        speechBoundaryGeneration++
        if (!speechFollowDetached && shouldRevealTtsSegment(cfiViewportRects(segment.cfi), speechViewport())) {
          await navigate(null, () => view.goTo(segment.cfi), 'passive')
        }
        if (generation !== speechGeneration || activeSpeechCfi !== segment.cfi) { reply(null); return }
        const tts = await view.initTTS(false) ?? view.tts
        if (generation !== speechGeneration || activeSpeechCfi !== segment.cfi) { reply(null); return }
        tts?.clearWordHighlight?.()
        tts?.highlightCfi?.(segment.cfi)
        reply(null)
        return
      }
      if (activeAction === 'boundary' && view.tts) {
        if (activeSpeechCfi && segment.cfi !== activeSpeechCfi) { reply(null); return }
        const boundaryGen = ++speechBoundaryGeneration
        const { index, anchor } = view.resolveCFI(segment.cfi)
        const { doc } = view.renderer.getContents().find(item => item.index === index) ?? {}
        if (doc && doc === view.tts.doc) {
          const base = anchor(doc)
          const range = base && ttsBoundaryRange(base, segment.text, start, length)
          if (range) {
            if (!speechFollowDetached && !navigating && shouldRevealTtsSegment(rangeViewportRects(doc, range), speechViewport())) {
              const wordCfi = view.getCFI(index, range)
              if (wordCfi) await navigate(null, () => view.goTo(wordCfi), 'passive')
              if (generation !== speechGeneration || activeSpeechCfi !== segment.cfi || boundaryGen !== speechBoundaryGeneration) {
                reply(null)
                return
              }
            }
            view.tts?.highlightRange?.(range)
          }
        }
        reply(null)
        return
      }
      reply(null)
    } catch (error) {
      fail(error)
    }
  },
  setSafeArea,
  fixedLayoutZoom(action, scale) {
    if (!isFixedLayout || pendingFootnote || footnoteStack.length || !Number.isFinite(scale)) return
    const next = Math.max(1, Math.min(4, fixedScale * scale))
    if (action === 'preview') view.renderer.pinchZoom(next / fixedScale)
    else {
      view.renderer.pinchEnd()
      if (action === 'commit') fixedScale = next
      view.renderer.setAttribute('scale-factor', String(fixedScale * 100))
    }
  },
  appearance: options => applyAppearance(options),
  async applyAppearance(themeSource, systemDark) {
    if (!appearanceController) return
    const resolved = resolveNativeReadingTheme(themeSource, Boolean(systemDark))
    if ((resolved.layout.chineseConversion ?? 'off') !== window.publicationInput.chineseConversion ||
        Boolean(resolved.layout.cleanReading) !== window.publicationInput.cleanReading) {
      send('reopen-for-appearance')
      return
    }
    return applyAppearance({
      source: themeSource, systemDark: Boolean(systemDark),
      reduceMotion: matchMedia('(prefers-reduced-motion: reduce)').matches,
    }, resolved)
  },
  resolveAppearancePatch(themeSource, systemDark, action, forBook) {
    const fields = resolveNativeAppearancePatch(themeSource, Boolean(systemDark), action, Boolean(forBook))
    if (fields) {
      send('appearance-patch', { forBook: Boolean(forBook), fields })
    }
    return fields ?? null
  },
  closeFootnote() {
    if (footnoteStack.length > 1) popFootnote()
    else closeFootnoteOverlay()
  },
  clearSelection() {
    nativeSelectionDocument = null
    try {
      window.getSelection?.()?.removeAllRanges?.()
      const contents = view.renderer?.getContents?.() || []
      for (const item of contents) {
        item?.doc?.getSelection?.()?.removeAllRanges?.()
      }
    } catch {
      // Ignore cross-frame selection errors.
    }
  },
  marks(values) {
    const next = Array.isArray(values) ? values : []
    const signature = JSON.stringify(next)
    // Native drops its curl snapshots while marks repaint; repeated identical lists must not churn them.
    if (marksPending === 0 && signature === paintedMarksSignature) return marksUpdate
    if (marksPending === 0) send('annotations-updating', { updating: true })
    marksPending += 1
    const update = marksUpdate.then(async () => {
      const previous = paintedMarks
      paintedMarks = next
      await Promise.allSettled(previous.map(mark => view.deleteAnnotation?.(mark)))
      await Promise.allSettled(next.map(mark => view.addAnnotation?.(mark)))
      await appearanceController?.setManualMarks?.(next)
      paintedMarksSignature = signature
    })
    marksUpdate = update.catch(() => {})
    const settle = () => {
      marksPending -= 1
      if (marksPending === 0) send('annotations-updating', { updating: false })
    }
    void update.then(settle, settle)
    return update
  },
  bookmarks(values) {
    bookmarks = Array.isArray(values) ? values : []
    publishBookmarkState()
  },
  bookmarkAction(requestId, label, expected) {
    const state = computeBookmarkState()
    if (!state.canToggle || (expected && (state.cfi !== expected.cfi || state.id !== expected.id))) {
      send('bookmark-action-result', { requestId, action: null })
      return
    }
    if (state.id) {
      send('bookmark-action-result', { requestId, action: { id: state.id } })
      return
    }
    const { range, tocItem } = view.lastLocation ?? {}
    let contextText = ''
    if (range) {
      try { contextText = bookmarkContext(range, BOOKMARK_CONTEXT_MAX_LENGTH) } catch {}
    }
    send('bookmark-action-result', {
      requestId,
      action: {
        cfi: state.cfi,
        text: defaultBookmarkTitle(contextText, tocItem?.label, label),
        contextText: contextText || null,
        chapter: tocItem?.label ?? null,
        chapterHref: tocItem?.href && tocItem.href.length <= 2000 ? tocItem.href : null,
      },
    })
  },
  async setFocusedAnnotation(cfi, isFriend = false) {
    const previous = focusedIdeaMark
    focusedIdeaMark = (typeof cfi === 'string' && cfi.startsWith('epubcfi('))
      ? { value: `${cfi}|__idea-focus__`, type: 'idea-focus', isFriend: Boolean(isFriend), color: isFriend ? '#4b5563' : '#b45309', style: 'dashed' }
      : null
    if (previous) {
      for (const content of view.renderer?.getContents?.() ?? []) {
        content.overlayer?.remove?.(previous.value)
      }
      void view.deleteAnnotation?.(previous)?.catch?.(() => {})
    }
    if (focusedIdeaMark) await view.addAnnotation?.(focusedIdeaMark)?.catch?.(() => {})
  },
  aiContext(requestId, cfi, includeChapter) {
    try {
      const position = cfi ? view.resolveCFI(cfi) : { index: view.renderer?.primaryIndex }
      const index = Number.isInteger(position?.index) ? position.index : -1
      const doc = (view.renderer?.getContents?.() ?? []).find(item => item.index === index)?.doc
      const range = doc && position?.anchor?.(doc)
      const node = range?.startContainer
      const element = node?.nodeType === 1 ? node : node?.parentElement
      const paragraph = element?.closest?.('p, li, blockquote, pre, h1, h2, h3, h4, h5, h6')?.textContent
      const text = includeChapter ? doc?.body?.innerText?.trim().slice(0, 72_000) : null
      const sectionId = activeBook?.sections?.[index]?.id
      send('ai-context-result', {
        requestId,
        result: {
          index,
          title: index >= 0 ? (view.getProgressOf?.(index)?.tocItem?.label?.slice(0, 240) ?? null) : null,
          href: typeof sectionId === 'string' ? sectionId : null,
          paragraph: paragraph?.trim().slice(0, 8_000) ?? null,
          text: text ?? null,
        },
      })
    } catch (error) {
      send('ai-context-result', { requestId, error: error?.message || String(error) })
    }
  },
  async aiAttachment(requestId, href, nextHref) {
    try {
      const book = activeBook
      if (!book?.sections) throw new Error('Unavailable book')
      const location = book.resolveHref?.(href)
      const index = location?.index ?? book.sections.findIndex(section => section.id === href)
      const section = book.sections[index]
      if (!section?.createDocument || section.linear === 'no') throw new Error('Unavailable attachment')
      const doc = await section.createDocument()
      const range = doc.createRange()
      range.selectNodeContents(doc.body)
      if (typeof href === 'string' && href.includes('#')) {
        const start = location?.anchor?.(doc)
        if (!start || !doc.body.contains(start)) throw new Error('Missing chapter anchor')
        if (start !== doc.body) range.setStartBefore(start)
      }
      const next = nextHref && book.resolveHref?.(nextHref)
      if (next?.index === index && typeof nextHref === 'string' && nextHref.includes('#')) {
        const end = next.anchor?.(doc)
        if (end && range.intersectsNode(end) && end !== doc.body) range.setEndBefore(end)
      }
      const text = range.toString().trim()
      if (!text || text.length > 100_000) throw new Error('Invalid chapter attachment')
      send('ai-attachment-result', { requestId, text })
    } catch (error) {
      send('ai-attachment-result', { requestId, error: error?.message || String(error) })
    }
  },
  cancelAiRead(id) {
    aiReads.get(id)?.abort()
  },
  async aiBookTool(requestId, payload = {}) {
    const { id, name, arguments: args, readingScope } = payload
    const controller = new AbortController()
    const { signal } = controller
    aiReads.set(id, controller)
    try {
      const book = activeBook
      if (!book?.sections) throw new Error('Unavailable book')
      const index = view.renderer?.primaryIndex
      const max = readingScope === 'full_book' ? book.sections.length - 1 : (Number.isInteger(index) ? index : -1)
      const chapters = book.sections.flatMap((section, idx) =>
        idx <= max && section.id && section.linear !== 'no' && section.createDocument
          ? [{ index: idx, id: String(section.id), href: String(section.id), title: String(view.getProgressOf?.(idx)?.tocItem?.label ?? section.id).slice(0, 240) }]
          : [])
      const source = createPublicationKnowledge(
        'native',
        async () => chapters,
        async idx => {
          signal.throwIfAborted()
          const chapter = chapters.find(item => item.index === idx)
          if (!chapter) throw new Error('Unavailable chapter')
          const doc = await book.sections[idx].createDocument()
          signal.throwIfAborted()
          const text = doc?.body?.innerText?.trim()
          if (!text) throw new Error('Unavailable chapter text')
          return { chapter, text }
        },
        async () => ({ readingScope, minChapterIndex: 0, maxChapterIndex: max, currentChapterIndex: index }),
      )
      await source.getContext(readingScope, signal)
      const result = await executeLocalAiTool(source, { id, name, arguments: JSON.stringify(args ?? {}) }, signal)
      send('ai-tool-result', { requestId, result: JSON.stringify(result) })
    } catch (error) {
      send('ai-tool-result', { requestId, error: error?.message || String(error) })
    } finally {
      aiReads.delete(id)
    }
  },
  async jumpToCitation(requestId, payload = {}) {
    const { cfi, href, chapterIndex, quote } = payload
    try {
      const book = activeBook
      let target = cfi && cfi !== 'none' ? cfi : undefined
      if (!target && href && book?.sections?.some(section => section.id === href || String(href).startsWith(section.id + '#'))) {
        target = href
      }
      if (!target && Number.isInteger(chapterIndex) && book?.sections?.[chapterIndex]?.id) {
        target = book.sections[chapterIndex].id
      }
      if (!target) {
        send('ai-citation-jump-result', { requestId, ok: false })
        return
      }
      const ok = await navigate({ kind: 'citation', payload }, async () => {
        await goTo(target)
        if (quote && quote.trim()) {
          const content = (view.renderer?.getContents?.() ?? []).find(v => v?.doc)
          if (content?.doc) {
            const needle = quote.trim().slice(0, 120)
            const walker = content.doc.createTreeWalker(content.doc.body, NodeFilter.SHOW_TEXT)
            let node
            while ((node = walker.nextNode())) {
              const idx = (node.nodeValue ?? '').indexOf(needle)
              if (idx >= 0) {
                const range = content.doc.createRange()
                range.setStart(node, idx)
                range.setEnd(node, Math.min(node.nodeValue.length, idx + needle.length))
                const sel = content.doc.getSelection?.()
                if (sel) {
                  sel.removeAllRanges()
                  sel.addRange(range)
                  setTimeout(() => { try { sel.removeAllRanges() } catch {} }, 2200)
                }
                try { node.parentElement?.scrollIntoView?.({ block: 'center', behavior: 'smooth' }) } catch {}
                break
              }
            }
          }
        }
        return true
      })
      send('ai-citation-jump-result', { requestId, ok: Boolean(ok) })
    } catch {
      send('ai-citation-jump-result', { requestId, ok: false })
    }
  },
}

window.addEventListener('pagehide', () => {
  document.removeEventListener('visibilitychange', updateReaderPrefetch)
  pauseInlineMedia()
  mediaVisibility?.disconnect()
  nextSection?.dispose()
  for (const controller of aiReads.values()) controller.abort()
  aiReads.clear()
  if (speechActive) stopSpeech(false)
  autoReading?.dispose()
  historyAutoHide.dispose?.()
  clearSearchState(searchGeneration + 1, true)
  closeFootnoteOverlay()
  footnoteHandler.disposeAll()
  appearanceController?.dispose()
  lastExtractedImage = null
  view.close?.()
  activeBook?.destroy?.()
  void archive?.close?.()
}, { once: true })
