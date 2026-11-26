import './foliate-js/reader-entry.js'
import { buildTxtFileMetadataSource, getProgressRestoreTarget, indexEpubEntries, isLightCssColor, manualHighlightOptions, markEpubChapterTitle, openNativeReaderContent, prepareLocalTxt, publicationMetadata, resolveNativeAppearancePatch, resolveNativeReadingTheme, securePublicationMarkup } from './reader-core.js'
import { createReaderAppearance } from './reader-appearance.js'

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

let paintedMarks = []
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

async function openArchive() {
  const response = await fetch('publication')
  if (!response.ok) throw new Error('Publication request failed')
  let publication = await response.blob()
  const conversion = window.publicationInput.conversion
  const { normalizeTitle } = window.publicationInput
  let sourceMetadata
  if (conversion) {
    sourceMetadata = buildTxtFileMetadataSource(conversion.fileName, normalizeTitle, true)
    const result = await prepareLocalTxt(publication, conversion.fileName, sourceMetadata.values.title ?? conversion.title, conversion.id)
    publication = result.publication
    await persist('epub', result.publication)
    await persist('text', result.normalizedText)
    await persist('facts', new Blob([JSON.stringify(result.source)]))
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
  const { normalizeTitle, fileName, online } = window.publicationInput
  const remote = online ? await openNativeReaderContent() : null
  const { source, sourceMetadata } = remote ? { source: remote } : await openArchive()
  book = await new EPUB(source).init()

  book.transformTarget.addEventListener('data', ({ detail }) => {
    if (!['application/xhtml+xml', 'text/html', 'image/svg+xml'].includes(detail.type)) return
    detail.data = Promise.resolve(detail.data).then(source => {
      return typeof source === 'string' ? securePublicationMarkup(source, detail.type) : source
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
  reader.addEventListener('relocate', ({ detail }) => {
    appearance.updateMarginals()
    position = { position: detail.cfi, fraction: detail.fraction, chapter: detail.tocItem?.label }
    if (loaded && position.position) {
      void send('position', position).catch(() => {})
      schedulePrefetch()
    }
  })
  const selection = (doc, index) => {
    const value = doc.getSelection()
    const text = value?.toString().trim()
    if (!value?.rangeCount || value.isCollapsed || !text) {
      void send('selection').catch(() => {})
      return
    }
    const range = value.getRangeAt(0)
    const cfi = reader.getCFI(index, range)
    const box = range.getBoundingClientRect()
    const frame = doc.defaultView?.frameElement?.getBoundingClientRect?.()
    const rect = box ? {
      x: (frame ? frame.left : 0) + box.left,
      y: (frame ? frame.top : 0) + box.top,
      width: box.width,
      height: box.height,
    } : null
    void send('selection', { cfi, text, chapter: position?.chapter, rect }).catch(() => {})
  }
  reader.addEventListener('load', ({ detail: { doc, index } }) => {
    if (doc && !reader.isFixedLayout) {
      if (window.publicationInput.format === 'txt') {
        doc.body?.querySelector(':scope > h1:first-child')?.setAttribute('data-bd-chapter-title', '')
      } else {
        const label = reader.getProgressOf(index)?.tocItem?.label
        if (typeof label === 'string') markEpubChapterTitle(doc, label)
      }
    }
    doc?.addEventListener('selectionchange', () => selection(doc, index))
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
  reader.renderer.setAttribute('max-column-count', '1')
  const layout = await appearance.apply(window.publicationInput.appearance, false)
  const progress = getProgressRestoreTarget(window.publicationInput.progress)
  const lastLocation = progress.contentCfi || (progress.fraction === undefined ? window.publicationInput.position : '')
  await reader.init({ lastLocation, showTextStart: true })
  if (!lastLocation && progress.fraction !== undefined) await reader.goToFraction(progress.fraction)
  if (!reader.lastLocation?.cfi) throw new Error('No readable page')
  nextSection = remote?.prefetchSections(book.sections)

  async function navigate(operation) {
    try {
      await operation()
    } catch (error) {
      if (error?.name !== 'AbortError') await send('navigation-failed').catch(() => {})
    }
  }

  window.bookdockReader = {
    previous: () => navigate(() => reader.prev()),
    next: () => navigate(() => reader.next()),
    chapter: href => navigate(() => reader.goTo(href)),
    fraction: value => navigate(() => reader.goToFraction(value)),
    setPrefetchActive: active => {
      prefetchActive = active
      schedulePrefetch()
    },
    clearSelection: () => {
      for (const view of reader.renderer?.getContents?.() ?? []) {
        view.doc?.getSelection?.()?.removeAllRanges?.()
      }
    },
    appearance: async options => {
      const layout = await appearance.apply(options.appearance ? { ...options.appearance, source: options.source ?? null } : options)
      if (layout) await send('appearance-layout', { layout })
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
  await send('ready', { chapters: chapters(book.toc), layout })
  void appearance.refresh()
  loaded = true
  if (position?.position) await send('position', position)
  schedulePrefetch()
}

function schedulePrefetch() {
  if (prefetchActive && !document.hidden) nextSection?.schedule(reader.lastLocation?.section?.current)
  else nextSection?.cancel()
}

document.addEventListener('visibilitychange', schedulePrefetch)
try {
  await loadPublication()
} catch (error) {
  await send('failed', { reason: error.message }).catch(() => {})
}
window.addEventListener('pagehide', () => {
  nextSection?.dispose()
  appearance.dispose()
  reader.close()
  book?.destroy()
  void zip?.close()
})
