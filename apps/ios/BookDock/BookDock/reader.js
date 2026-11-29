import './foliate-js/reader-entry.js'
import { AutoReadingController, buildTxtFileMetadataSource, convertPublicationText, getChineseConverter, getProgressRestoreTarget, indexEpubEntries, isLightCssColor, manualHighlightOptions, markEpubChapterTitle, openNativeReaderContent, prepareLocalTxt, publicationMetadata, resolveNativeAppearancePatch, resolveNativeReadingTheme, securePublicationMarkup } from './reader-core.js'
import { createReaderAppearance } from './reader-appearance.js'
import { ttsBoundaryRange } from './reader-core.js'
import { applyReplacementsWithWorker, applyTitleReplacementsWithWorker } from './reader-core.js'

const reader = document.querySelector('foliate-view')
const send = (type, fields = {}) => window.webkit.messageHandlers.reader.postMessage({ type, ...fields })
const { EPUB, configure, ZipReader, BlobReader, BlobWriter, TextWriter } = globalThis.FoliateReader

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
    ...(item.href ? [{ title: (item.label ?? '').trim(), href: item.href, depth }] : []),
    ...chapters(item.subitems, depth + 1),
  ])
}

function pauseInlineMedia() {
  for (const { doc } of reader.renderer?.getContents?.() ?? []) {
    for (const media of doc?.querySelectorAll('audio, video') ?? []) media.pause()
  }
}

function prepareInlineMedia(doc, section) {
  if (!doc) return
  const isMounted = () => doc.defaultView?.frameElement?.isConnected
  const reportFailure = () => { if (isMounted()) void send('inline-media-failed').catch(() => {}) }
  for (const media of doc.querySelectorAll('audio, video')) {
    media.autoplay = false
    media.controls = true
    media.preload = 'metadata'
    if (media.localName === 'video') media.setAttribute('playsinline', '')
    if (!section?.loadHref || !doc.defaultView) continue
    const hydrate = async element => {
      const href = element.getAttribute('data-bd-deferred-src')
      if (!href || !isMounted()) return false
      const url = await section.loadHref(href)
      if (!isMounted() || !url?.startsWith('blob:')) return false
      element.setAttribute('src', url)
      element.removeAttribute('data-bd-deferred-src')
      return true
    }
    // Foliate defers heavy media until the chapter is visible to avoid blocking text.
    doc.defaultView.setTimeout(() => {
      const sources = [media, ...media.querySelectorAll('source')].filter(
        element => element.hasAttribute('data-bd-deferred-src'),
      )
      if (sources.length) {
        void Promise.allSettled(sources.map(hydrate)).then(results => {
          if (!isMounted()) return
          const loaded = results.some(result => result.status === 'fulfilled' && result.value)
          if (loaded && !media.hasAttribute('src')) media.load()
          if (!loaded && !media.querySelector('source[src]') && !media.hasAttribute('src')) reportFailure()
        })
      }
      for (const track of media.querySelectorAll('track[data-bd-deferred-src]')) void hydrate(track).catch(() => {})
    }, 0)
  }
  doc.addEventListener('play', event => {
    if (!event.target?.matches?.('audio, video')) return
    if (!prefetchActive || document.hidden) event.target.pause()
    else {
      void autoReading?.pause()
      if (speechActive) stopSpeech()
    }
  }, true)
  doc.addEventListener('error', event => {
    if (event.target?.matches?.('audio, video')) reportFailure()
  }, true)
}

let paintedMarks = []
let speechActive = false
let speechGeneration = 0
function stopSpeech(notify = true) {
  speechActive = false
  speechGeneration++
  void reader.initTTS(true)
  if (notify) void send('speech-interrupted').catch(() => {})
}
function speechDetail(tts) {
  const detail = tts?.currentDetail()
  if (!detail?.cfi) return null
  const root = tts.doc.documentElement
  return { ...detail, language: root.getAttribute('lang') || root.getAttribute('xml:lang') || '' }
}
let darkAnnotationTheme = false
let searchGeneration = 0

const appearance = createReaderAppearance(reader, send, window.publicationInput.theme, bg => {
  const dark = !isLightCssColor(bg)
  if (dark === darkAnnotationTheme) return
  darkAnnotationTheme = dark
  for (const mark of paintedMarks) {
    if (mark.style === 'highlight') void reader.addAnnotation(mark).catch(() => {})
  }
})

async function search({ query, generation }) {
  searchGeneration = generation
  const matches = []
  try {
    for await (const result of reader.search({ query })) {
      if (generation !== searchGeneration) return
      for (const hit of result.subitems ?? []) {
        const { pre, match, post } = hit.excerpt
        matches.push({ cfi: hit.cfi, title: result.label, text: pre + match + post })
        if (matches.length === 150) break
      }
      if (matches.length === 150) break
    }
    await send('search', { generation, matches })
  } catch {
    await send('search', { generation, matches: [], failed: true })
  }
}

let zip
let book
let nextSection
let prefetchActive = true
let autoReading

async function openArchive() {
  const response = await fetch('publication')
  if (!response.ok) throw new Error('Publication request failed')
  let publication = await response.blob()
  const conversion = window.publicationInput.conversion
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
  const entries = indexEpubEntries(await zip.getEntries())
  const read = async (name, writer) => {
    const controller = new AbortController()
    const timer = setTimeout(() => controller.abort(), 30_000)
    try {
      return await entries.get(name)?.getData(writer, { signal: controller.signal, checkSignature: true }) ?? null
    } finally {
      clearTimeout(timer)
    }
  }
  const source = {
    entries: [...entries.values()],
    loadText: name => read(name, new TextWriter()),
    loadBlob: (name, type) => read(name, new BlobWriter(type)),
    getSize: name => entries.get(name)?.uncompressedSize ?? 0,
  }
  return { source, sourceMetadata }
}

async function loadPublication() {
  const { normalizeTitle, fileName, online, chineseConversion, active, replacements = [] } = window.publicationInput
  prefetchActive = active
  const remote = online ? await openNativeReaderContent() : null
  const { source, sourceMetadata, conversionOnly } = remote ? { source: remote } : await openArchive()
  if (conversionOnly) {
    await send('validated', { metadata: {} })
    return
  }
  book = await new EPUB(source).init()
  const convert = chineseConversion === 'simplified' || chineseConversion === 'traditional'
    ? await getChineseConverter(chineseConversion) : null
  let workerURL
  if (replacements.some(rule => rule.isRegex)) {
    workerURL = await fetch('reader-replacement-worker.js').then(response => response.blob())
      .then(blob => URL.createObjectURL(new Blob([blob], { type: 'text/javascript' })))
    window.addEventListener('pagehide', () => URL.revokeObjectURL(workerURL), { once: true })
  }
  const worker = () => new Worker(workerURL)
  const rewrite = async (markup, type, href) => {
    const safe = securePublicationMarkup(markup, type)
    const replaced = replacements.length ? await applyReplacementsWithWorker(worker, safe, type, href) : safe
    if (!convert) return replaced
    const doc = new DOMParser().parseFromString(replaced, type)
    return doc.querySelector('parsererror') ? replaced : new XMLSerializer().serializeToString(convertPublicationText(doc, convert))
  }
  if (convert || replacements.length) {
    const titleRules = replacements.filter(rule => (rule.effectiveEnabled ?? rule.enabled) && rule.matchType === 'pattern' && rule.applyTo !== 'content')
    const replaceContents = items => items && Promise.all(items.map(async item => {
      let label = item.label
      if (typeof label === 'string') {
        if (titleRules.length) [label] = await applyTitleReplacementsWithWorker([label], titleRules, worker)
        if (convert) label = convert(label)
      }
      return { ...item, label, subitems: await replaceContents(item.subitems) }
    }))
    book.toc = await replaceContents(book.toc)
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
    if (!['application/xhtml+xml', 'text/html', 'image/svg+xml'].includes(detail.type)) return
    detail.data = Promise.resolve(detail.data).then(source => {
      if (typeof source !== 'string') return source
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
  let gestureAt = -Infinity
  const autoEvents = new EventTarget()
  const publishAutoEvent = (event, detail) => autoEvents.dispatchEvent(new CustomEvent(event, { detail }))
  const observeGesture = event => {
    if (!event.isTrusted) return
    gestureAt = performance.now()
    publishAutoEvent('userInteraction')
  }
  const jumpThreshold = Math.min(0.02, 2 / Math.max(1, book.sections.length))
  reader.addEventListener('relocate', ({ detail }) => {
    appearance.updateMarginals()
    const interactive = performance.now() - gestureAt < 1800
      && ['scroll', 'container-scroll', 'snap', 'page'].includes(detail.reason)
    const jump = detail.reason === 'navigation' || (interactive && Math.abs(detail.fraction - position?.fraction) > jumpThreshold)
    const activity = navigationKind ?? (autoReading?.getSnapshot().status === 'running' && !interactive
      ? 'passive' : jump ? 'jump' : interactive ? 'continuous' : 'passive')
    position = { position: detail.cfi, fraction: detail.fraction, chapter: detail.tocItem?.label,
      activity, atBookEnd: reader.renderer?.atEnd === true }
    if (loaded && position.position) {
      void send('position', position).catch(() => {})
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
  const selection = (doc, index) => {
    const value = doc.getSelection()
    const text = value?.toString().trim()
    if (!value?.rangeCount || value.isCollapsed || !text) {
      void send('selection').catch(() => {})
      return
    }
    const range = value.getRangeAt(0)
    publishAutoEvent('textSelectionStart')
    const cfi = reader.getCFI(index, range)
    const box = range.getBoundingClientRect()
    const frame = doc.defaultView?.frameElement?.getBoundingClientRect?.()
    const rect = box ? {
      x: (frame ? frame.left : 0) + box.left,
      y: (frame ? frame.top : 0) + box.top,
      width: box.width,
      height: box.height,
    } : null
    const spineHref = typeof book.sections?.[index]?.id === 'string' ? book.sections[index].id : null
    const textOffset = selectionTextOffset(doc, range)
    void send('selection', { cfi, text, chapter: position?.chapter, rect, spineHref, textOffset }).catch(() => {})
  }
  reader.addEventListener('load', ({ detail: { doc, index } }) => {
    doc?.documentElement.style.setProperty('--bd-tts-highlight', '#86b7ee')
    doc?.documentElement.style.setProperty('--bd-tts-word-highlight', '#4282cf')
    if (doc && !reader.isFixedLayout) {
      if (window.publicationInput.format === 'txt') {
        doc.body?.querySelector(':scope > h1:first-child')?.setAttribute('data-bd-chapter-title', '')
      } else {
        const label = reader.getProgressOf(index)?.tocItem?.label
        if (typeof label === 'string') markEpubChapterTitle(doc, label)
      }
    }
    doc?.addEventListener('selectionchange', () => selection(doc, index))
    prepareInlineMedia(doc, book.sections[index])
    for (const name of ['touchmove', 'touchend', 'wheel']) {
      doc?.addEventListener(name, observeGesture, { passive: true, capture: true })
    }
    doc?.addEventListener('click', event => {
      if (event.defaultPrevented) return
      if (event.target?.closest?.('a, button, input, textarea, select, audio, video')) return
      const current = doc.getSelection()
      if (current && !current.isCollapsed && current.toString().trim()) return
      const width = window.innerWidth || doc.documentElement.clientWidth || 1
      const rect = doc.defaultView?.frameElement?.getBoundingClientRect?.()
      const clientX = rect ? (rect.left + event.clientX) : event.clientX
      const ratio = clientX / width
      const zone = ratio < 0.28 ? 'left' : ratio > 0.72 ? 'right' : 'center'
      void send('tap', { zone }).catch(() => {})
    })
  })
  reader.addEventListener('draw-annotation', ({ detail: { draw, annotation, doc, range } }) => {
    const colors = { yellow: '#eab308', red: '#ef4444', purple: '#a855f7', blue: '#3b82f6', green: '#22c55e' }
    const color = /^#[\da-f]{6}$/i.test(annotation.color) ? annotation.color : colors[annotation.color] ?? '#eab308'
    const { Overlayer } = globalThis.FoliateReader
    const element = range?.startContainer?.nodeType === 1 ? range.startContainer : range?.startContainer?.parentElement
    const writingMode = element && doc?.defaultView?.getComputedStyle(element).writingMode
    if (annotation.style === 'highlight') draw(Overlayer.highlight, manualHighlightOptions(color, darkAnnotationTheme, writingMode))
    else draw(Overlayer.ink, { color, style: annotation.style, writingMode })
  })
  reader.addEventListener('create-overlay', () => {
    for (const mark of paintedMarks) void reader.addAnnotation(mark).catch(() => {})
    void appearance.refresh()
  })
  reader.addEventListener('external-link', event => event.preventDefault())
  await reader.open(book)
  for (const name of ['touchmove', 'touchend', 'wheel']) {
    reader.renderer.addEventListener(name, observeGesture, { passive: true, capture: true })
  }
  reader.renderer.setAttribute('max-column-count', '1')
  reader.renderer.style.setProperty('--bd-tts-highlight', '#86b7ee')
  reader.renderer.style.setProperty('--bd-tts-word-highlight', '#4282cf')
  const layout = await appearance.apply(window.publicationInput.appearance, false)
  const progress = getProgressRestoreTarget(window.publicationInput.progress)
  const lastLocation = progress.contentCfi || (progress.fraction === undefined ? window.publicationInput.position : '')
  await reader.init({ lastLocation, showTextStart: true })
  if (!lastLocation && progress.fraction !== undefined) await reader.goToFraction(progress.fraction)
  if (!reader.lastLocation?.cfi) throw new Error('No readable page')
  nextSection = remote?.prefetchSections(book.sections)

  async function navigate(kind, operation) {
    if (navigationKind) return
    if (speechActive && kind !== 'passive') stopSpeech()
    navigationKind = kind
    if (kind !== 'passive') publishAutoEvent('userJump')
    publishAutoEvent('navigatePending', { pending: true })
    try {
      return await operation()
    } catch (error) {
      if (error?.name !== 'AbortError') await send('navigation-failed').catch(() => {})
      if (kind === 'passive') throw error
    } finally {
      navigationKind = undefined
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
    previous: () => navigate('continuous', () => reader.prev()),
    next: () => navigate('continuous', () => reader.next()),
    chapter: href => navigate('jump', () => reader.goTo(href)),
    fraction: value => navigate('jump', () => reader.goToFraction(value)),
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
        const { index, anchor } = reader.resolveCFI(segment.cfi)
        const { doc } = reader.renderer.getContents().find(item => item.index === index) ?? {}
        const line = doc && anchor(doc)?.getClientRects()[0]
        const frame = doc?.defaultView?.frameElement?.getBoundingClientRect()
        const visible = line && frame && line.top + frame.top >= 0 && line.bottom + frame.top <= window.innerHeight
          && line.left + frame.left >= 0 && line.right + frame.left <= window.innerWidth
        if (!visible) await navigate('passive', () => reader.goTo(segment.cfi))
        if (generation !== speechGeneration) return null
        const tts = await reader.initTTS(false) ?? reader.tts
        if (generation !== speechGeneration) return null
        tts?.highlightCfi(segment.cfi)
      } else if (action === 'boundary' && reader.tts) {
        const { index, anchor } = reader.resolveCFI(segment.cfi)
        const { doc } = reader.renderer.getContents().find(item => item.index === index) ?? {}
        if (doc && doc === reader.tts.doc) {
          const base = anchor(doc)
          const range = base && ttsBoundaryRange(base, segment.text, start, length)
          if (range) reader.tts.highlightRange(range)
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
    clearSelection: () => {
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
    clearSearch: () => reader.clearSearch(),
    marks: async marks => {
      const previousMarks = paintedMarks
      paintedMarks = marks
      await Promise.all(previousMarks.map(mark => reader.deleteAnnotation(mark)))
      if (paintedMarks !== marks) return
      await Promise.all(marks.map(mark => reader.addAnnotation(mark)))
      if (paintedMarks === marks) await appearance.setManualMarks(marks)
    },
  }
  await send('ready', { chapters: chapters(book.toc), layout, atBookEnd: reader.renderer?.atEnd === true })
  void send('auto-reading-state', autoReading.getSnapshot()).catch(() => {})
  void appearance.refresh()
  loaded = true
  if (position?.position) await send('position', { ...position, activity: 'initial' })
  schedulePrefetch()
}

function schedulePrefetch() {
  if (prefetchActive && !document.hidden) nextSection?.schedule(reader.lastLocation?.section?.current)
  else nextSection?.cancel()
}

document.addEventListener('visibilitychange', () => {
  if (document.hidden) pauseInlineMedia()
  schedulePrefetch()
})
try {
  await loadPublication()
} catch (error) {
  await send('failed', { reason: error.message }).catch(() => {})
}
window.addEventListener('pagehide', () => {
  autoReading?.dispose()
  pauseInlineMedia()
  nextSection?.dispose()
  appearance.dispose()
  reader.close()
  book?.destroy()
  void zip?.close()
})
