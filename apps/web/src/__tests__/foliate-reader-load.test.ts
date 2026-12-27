import { afterEach, describe, expect, it, vi } from 'vitest'

import {
  createZipEntryMap,
  FULL_DOWNLOAD_MAX_BYTES,
  RANGE_CHUNK_SIZE,
  FoliateReader,
  memoizeLoadBlob,
  memoizeLoadText,
  selectZipLoadStrategy,
  transformEpubStylesheet,
  transformEpubMarkup,
  setEpubParagraphWhitespace,
  normalizeEpubParagraphWhitespace,
  normalizeEpubDocumentImages,
  buildAnnotationBuckets,
  cfiSpinePrefix,
  parseReplacementHitTarget,
  resolveNavigationSectionIndex,
  sectionSpinePrefix,
  convertTocLabels,
  sanitizeCleanReadingMarkup,
  shouldSkipCleanReadingResource,
  canUseCleanReading,
  markEpubChapterTitle,
  reportInvalidReplacementIds,
  setReplacementInvalidListener,
} from '../features/reader/renderers/FoliateReader'
import type { ReaderAnnotation } from '../features/reader/types'
import type { TextReplacementRule } from '../features/reader/lib/text-replacements'
import { getSessionEpoch, resetSessionScope, setSessionAccount } from '@/lib/session-scope'

function ann(cfiRange: string, type: ReaderAnnotation['type'] = 'highlight'): ReaderAnnotation {
  return { cfiRange, type, color: 'yellow', style: 'underline', note: null }
}

describe('personal marker theme changes', () => {
  it('reapplies existing marker ink when switching reading themes', () => {
    const reader = new FoliateReader('')
    const marker = { ...ann('marker'), style: 'highlight' as const }
    ;(reader as any).view = { renderer: document.createElement('div') }
    ;(reader as any).annotationMap = new Map([['marker|highlight', marker], ['line|highlight', ann('line')]])
    ;(reader as any).renderedAnnotations = new Map([['marker|highlight', 'marker'], ['line|highlight', 'line']])
    vi.spyOn(reader as any, 'applyStyles').mockImplementation(() => {})
    const repaint = vi.spyOn(reader as any, 'addAnnotationValue').mockImplementation(() => {})

    reader.applyReadingTheme({ bg: '#101010', text: '#ffffff' })

    expect(repaint).toHaveBeenCalledExactlyOnceWith('marker|highlight', false)
  })

  it('updates iframe CSS variables and dark class without rebuilding the stylesheet once mounted', () => {
    const reader = new FoliateReader('')
    const renderer = document.createElement('div')
    const doc = document.implementation.createHTMLDocument('chapter')
    const marker = { ...ann('marker'), style: 'highlight' as const }
    ;(reader as any).view = { renderer }
    ;(reader as any).activeDocs = new Set([doc])
    ;(reader as any).appStyleSheet = '/* mounted */'
    ;(reader as any).annotationMap = new Map([['marker|highlight', marker]])
    ;(reader as any).renderedAnnotations = new Map([['marker|highlight', 'marker']])
    const applyStyles = vi.spyOn(reader as any, 'applyStyles')
    const repaint = vi.spyOn(reader as any, 'addAnnotationValue').mockImplementation(() => {})

    reader.applyReadingTheme({ bg: '#101010', text: '#eeeeee', primary: '#60a5fa' })

    expect(applyStyles).not.toHaveBeenCalled()
    expect(doc.documentElement.classList.contains('dark')).toBe(true)
    expect(doc.documentElement.getAttribute('data-theme')).toBe('dark')
    expect(doc.documentElement.style.getPropertyValue('--bd-theme-bg')).toBe('#101010')
    expect(doc.documentElement.style.getPropertyValue('--bd-theme-text')).toBe('#eeeeee')
    expect(doc.documentElement.style.getPropertyValue('--bd-theme-primary')).toBe('#60a5fa')
    expect(repaint).toHaveBeenCalledTimes(1)

    // Another dark palette keeps the dark tone and avoids repainting markers.
    reader.applyReadingTheme({ bg: '#18181b', text: '#f4f4f5', primary: '#93c5fd' })
    expect(applyStyles).not.toHaveBeenCalled()
    expect(doc.documentElement.style.getPropertyValue('--bd-theme-bg')).toBe('#18181b')
    expect(repaint).toHaveBeenCalledTimes(1)
  })

  it('clears stylesheet wallpaper CSS variables when switching from a wallpaper theme to a plain theme', () => {
    const iframe = document.createElement('iframe')
    document.body.appendChild(iframe)
    try {
      const doc = iframe.contentDocument!
      const win = iframe.contentWindow!
      const styleEl = doc.createElement('style')
      doc.head.appendChild(styleEl)
      const reader = new FoliateReader('')
      const refreshContent = vi.fn()
      const renderer = Object.assign(document.createElement('div'), {
        setStyles: (css: string) => { styleEl.textContent = css },
        refreshContent,
      })
      ;(reader as any).view = { renderer }
      ;(reader as any).activeDocs = new Set([doc])

      // Mount with a wallpaper theme so the core stylesheet is generated while wallpaper is active.
      reader.applyReadingTheme({
        bg: '#f4f4f4',
        text: '#1c1917',
        scrolled: { page: '#f4f4f4', outside: '#e7e5e4' },
        wallpaper: { url: 'blob:wallpaper-1', opacity: 1, blur: 0 },
      })
      expect(doc.documentElement.getAttribute('data-bd-has-wallpaper')).toBe('true')
      expect(win.getComputedStyle(doc.documentElement).getPropertyValue('--bg-texture-id').trim()).toBe('custom-wallpaper')
      expect(win.getComputedStyle(doc.documentElement).getPropertyValue('--bd-selection-mix-base').trim()).toBe('transparent')

      // Switch back to a plain-color theme with the same bg: stylesheet must not leave stale wallpaper vars behind.
      const applyStyles = vi.spyOn(reader as any, 'applyStyles')
      reader.applyReadingTheme({
        bg: '#f4f4f4',
        text: '#1c1917',
        scrolled: { page: '#f4f4f4', outside: '#e7e5e4' },
      })
      expect(applyStyles).not.toHaveBeenCalled()
      expect(refreshContent).toHaveBeenCalledTimes(1)
      expect(doc.documentElement.hasAttribute('data-bd-has-wallpaper')).toBe(false)
      expect(win.getComputedStyle(doc.documentElement).getPropertyValue('--bg-texture-id').trim()).toBe('')
      expect(win.getComputedStyle(doc.documentElement).getPropertyValue('--bd-selection-mix-base').trim()).toBe('')
    } finally {
      iframe.remove()
    }
  })
})

describe('replacement invalid listener ownership', () => {
  it('does not let destroying a parked renderer clear the active renderer callback', () => {
    const parked = new FoliateReader('old')
    const active = new FoliateReader('new')
    const parkedReport = vi.fn()
    const activeReport = vi.fn()
    ;(parked as any).releaseReplacementInvalidListener = setReplacementInvalidListener(parkedReport)
    ;(active as any).releaseReplacementInvalidListener = setReplacementInvalidListener(activeReport)

    parked.destroy()
    reportInvalidReplacementIds(['rule-1'])

    expect(parkedReport).not.toHaveBeenCalled()
    expect(activeReport).toHaveBeenCalledWith(['rule-1'])
    active.destroy()
    reportInvalidReplacementIds(['rule-2'])
    expect(activeReport).toHaveBeenCalledTimes(1)
  })
})

describe('Foliate request memo cancellation', () => {
  it('uses the current spine section and endpoint fraction for chapter boundary jumps', async () => {
    const reader = new FoliateReader('')
    const goTo = vi.fn(() => {
      ;(reader as any).handleRelocate({ cfi: 'chapter:3:1', section: { current: 3, total: 5 }, fraction: 0.5 })
      return Promise.resolve()
    })
    const onUserJump = vi.fn()
    const onJumpConfirmed = vi.fn()
    reader.on('userJump', onUserJump)
    reader.on('jumpConfirmed', onJumpConfirmed)
    ;(reader as any).view = { renderer: { goTo } }
    ;(reader as any).book = { sections: [{}, {}, {}, {}, {}] }
    ;(reader as any).currentSectionIndex = 3
    ;(reader as any).lastCfi = 'chapter:3:0.42'

    await reader.display('chapter:3:1')

    expect(goTo).toHaveBeenCalledExactlyOnceWith({ index: 3, anchor: 1 })
    expect(onUserJump).toHaveBeenCalledOnce()
    expect(onJumpConfirmed).toHaveBeenCalledExactlyOnceWith({ cfi: 'chapter:3:0.42' })
  })

  it('uses chapter navigation for synced progress without recording a user jump', async () => {
    const reader = new FoliateReader('')
    const state = reader as any
    const cfi = 'epubcfi(/6/4!/4/2)'
    state.view = {
      goTo: vi.fn(async () => {
        state.handleRelocate({ cfi, section: { current: 1, total: 2 }, fraction: 0.6 })
        return { index: 1 }
      }),
    }
    state.lastCfi = 'epubcfi(/6/2!/4/2)'
    const relocated = vi.fn()
    const pending = vi.fn()
    const userJump = vi.fn()
    const jumpConfirmed = vi.fn()
    reader.on('relocated', relocated)
    reader.on('navigatePending', pending)
    reader.on('userJump', userJump)
    reader.on('jumpConfirmed', jumpConfirmed)

    await expect(reader.restoreSyncedPosition(cfi)).resolves.toBe(true)
    expect(state.view.goTo).toHaveBeenCalledExactlyOnceWith(cfi)
    expect(relocated).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ cfi, source: 'sync' }))
    expect(pending).toHaveBeenNthCalledWith(1, { pending: true, started: true })
    expect(pending).toHaveBeenLastCalledWith({ pending: false })
    expect(userJump).not.toHaveBeenCalled()
    expect(jumpConfirmed).not.toHaveBeenCalled()

    state.view.keepsSyncedPosition = vi.fn(() => true)
    pending.mockClear()
    await expect(reader.restoreSyncedPosition(cfi, 0.6, 100)).resolves.toBe('kept')
    expect(state.view.keepsSyncedPosition).toHaveBeenCalledWith(cfi, 100)
    expect(state.view.goTo).toHaveBeenCalledTimes(1)
    expect(pending).not.toHaveBeenCalled()
  })

  it('records a book link jump only when its fragment exists and the reader moves', async () => {
    const reader = new FoliateReader('')
    const doc = document.implementation.createHTMLDocument()
    doc.body.innerHTML = '<p id="target">Destination</p>'
    const goTo = vi.fn(async () => {
      ;(reader as any).handleRelocate({ cfi: 'chapter:1:0.5', section: { current: 1, total: 2 }, fraction: 0.5 })
    })
    const onJumpConfirmed = vi.fn()
    const onNavigateError = vi.fn()
    reader.on('jumpConfirmed', onJumpConfirmed)
    reader.on('navigateError', onNavigateError)
    const state = reader as any
    state.view = { renderer: { goTo } }
    state.book = {
      sections: [{}, { createDocument: async () => doc }],
      resolveHref: (href: string) => ({
        index: 1, anchor: (doc: Document) => doc.getElementById(href.split('#')[1]!),
      }),
    }
    state.lastCfi = 'chapter:0:0.42'

    await reader.display('chapter.xhtml#target', { bookLink: true })
    expect(onJumpConfirmed).toHaveBeenCalledExactlyOnceWith({ cfi: 'chapter:0:0.42' })

    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    try {
      await reader.display('chapter.xhtml#missing', { bookLink: true })
      expect(goTo).toHaveBeenCalledOnce()
      expect(onJumpConfirmed).toHaveBeenCalledOnce()
      expect(onNavigateError).toHaveBeenCalledOnce()
    } finally {
      warn.mockRestore()
    }
  })

  it('releases one resource waiter while another consumer keeps the shared transfer alive', async () => {
    let transferSignal: AbortSignal | undefined
    let resolveBlob!: (blob: Blob) => void
    const load = vi.fn((_name: string, _type?: string, signal?: AbortSignal) => {
      transferSignal = signal
      return new Promise<Blob>((resolve) => { resolveBlob = resolve })
    })
    const memoized = memoizeLoadBlob(`cancel-test-${Math.random()}`, load)
    const firstController = new AbortController()
    const secondController = new AbortController()
    const first = memoized('image.png', 'image/png', firstController.signal)
    const second = memoized('image.png', 'image/png', secondController.signal)
    await vi.waitFor(() => expect(transferSignal).toBeDefined())
    firstController.abort()
    await expect(first).rejects.toMatchObject({ name: 'AbortError' })
    expect(transferSignal?.aborted).toBe(false)
    resolveBlob(new Blob(['shared'], { type: 'image/png' }))
    await expect(second).resolves.toMatchObject({ size: 6, type: 'image/png' })
    expect(load).toHaveBeenCalledTimes(1)
  })

  it('aborts the resource transfer when its final consumer leaves', async () => {
    let transferSignal: AbortSignal | undefined
    const memoized = memoizeLoadBlob(`cancel-last-${Math.random()}`, (_name, _type, signal) => {
      transferSignal = signal
      return new Promise<Blob>((_resolve, reject) => signal?.addEventListener('abort', () => reject(signal.reason), { once: true }))
    })
    const controller = new AbortController()
    const pending = memoized('font.woff2', 'font/woff2', controller.signal)
    await vi.waitFor(() => expect(transferSignal).toBeDefined())
    controller.abort()
    await expect(pending).rejects.toMatchObject({ name: 'AbortError' })
    expect(transferSignal?.aborted).toBe(true)
  })
})

describe('renderer replacement position', () => {
  it('exposes the latest CFI and fraction for a same-book rebuild', () => {
    const reader = new FoliateReader('')
    ;(reader as any).lastCfi = 'chapter:4:0.375'
    ;(reader as any).lastFraction = 0.42
    expect(reader.getCurrentPosition?.()).toEqual({ cfi: 'chapter:4:0.375', fraction: 0.42 })
  })
})

describe('cfiSpinePrefix / sectionSpinePrefix', () => {
  it('extracts the spine part of a standard EPUB CFI', () => {
    expect(cfiSpinePrefix('epubcfi(/6/24!/4/2:58)')).toBe('/6/24')
  })

  it('returns null for non-EPUB cfis', () => {
    expect(cfiSpinePrefix('txt:/42/100')).toBeNull()
    expect(cfiSpinePrefix('chapter:3:0.5')).toBeNull()
  })

  it('maps a section index to its expected spine prefix', () => {
    expect(sectionSpinePrefix(0)).toBe('/6/2')
    expect(sectionSpinePrefix(11)).toBe('/6/24')
  })
})

describe('resolveNavigationSectionIndex', () => {
  it('treats an empty target as the book start', () => {
    expect(resolveNavigationSectionIndex(undefined)).toBe(0)
  })

  it('reads the index from chapter: and search-hit: targets', () => {
    expect(resolveNavigationSectionIndex('chapter:7')).toBe(7)
    expect(resolveNavigationSectionIndex('chapter:7:0.42')).toBe(7)
    expect(resolveNavigationSectionIndex('search-hit:3:10:42')).toBe(3)
    // AI-corpus chapter indexes are not section indexes — no pre-update
    expect(resolveNavigationSectionIndex('search-hit-chapter:3:10:42')).toBeNull()
    expect(resolveNavigationSectionIndex('chapter:abc')).toBeNull()
  })

  it('converts an even epubcfi spine step to a section index', () => {
    expect(resolveNavigationSectionIndex('epubcfi(/6/24!/4/2:58)')).toBe(11)
    expect(resolveNavigationSectionIndex('epubcfi(/6/2!/4/2:0)')).toBe(0)
    // odd steps are character locations, not spine positions
    expect(resolveNavigationSectionIndex('epubcfi(/6/23!/4/2:58)')).toBeNull()
  })

  it('returns null for hrefs (instance-level resolution handles those)', () => {
    expect(resolveNavigationSectionIndex('OEBPS/chapter1.xhtml')).toBeNull()
  })
})

describe('parseReplacementHitTarget', () => {
  it('decodes the section href, offset, and replacement text', () => {
    expect(parseReplacementHitTarget('replacement-hit:OEBPS%2Fchapter%3A1.xhtml:12:%E6%96%B0%E6%96%87')).toEqual({
      spineHref: 'OEBPS/chapter:1.xhtml',
      textOffset: 12,
      replacement: '新文',
    })
  })

  it('rejects malformed targets', () => {
    expect(parseReplacementHitTarget('replacement-hit:c1:not-an-offset:x')).toBeNull()
  })
})

describe('buildAnnotationBuckets', () => {
  it('groups annotations by spine prefix, keeping the cfi|type value', () => {
    const { buckets, uncategorized } = buildAnnotationBuckets([
      ann('epubcfi(/6/2!/4/2:0)'),
      ann('epubcfi(/6/2!/4/5:1)', 'note'),
      ann('epubcfi(/6/4!/4/1:3)'),
    ])
    expect(buckets.get('/6/2')).toEqual(new Set(['epubcfi(/6/2!/4/2:0)|highlight', 'epubcfi(/6/2!/4/5:1)|note']))
    expect(buckets.get('/6/4')).toEqual(new Set(['epubcfi(/6/4!/4/1:3)|highlight']))
    expect(uncategorized.size).toBe(0)
  })

  it('sends non-EPUB cfis to the uncategorized fallback set', () => {
    const { buckets, uncategorized } = buildAnnotationBuckets([ann('txt:/12/30')])
    expect(buckets.size).toBe(0)
    expect(uncategorized).toEqual(new Set(['txt:/12/30|highlight']))
  })
})

describe('selectZipLoadStrategy', () => {
  it('uses a 1 MiB Range chunk for chapter entry reads', () => {
    expect(RANGE_CHUNK_SIZE).toBe(1024 * 1024)
  })

  it('downloads whole books at or below the threshold', () => {
    expect(selectZipLoadStrategy(1)).toBe('full')
    expect(selectZipLoadStrategy(FULL_DOWNLOAD_MAX_BYTES)).toBe('full')
  })

  it('keeps Range loading above the threshold', () => {
    expect(selectZipLoadStrategy(FULL_DOWNLOAD_MAX_BYTES + 1)).toBe('range')
  })

  it('defaults to Range when the size is unknown', () => {
    expect(selectZipLoadStrategy(null)).toBe('range')
  })
})

describe('clean reading resource and markup boundaries', () => {
  it('recognizes a chapter title split by a line break without changing its source nodes', () => {
    const doc = document.implementation.createHTMLDocument()
    doc.body.innerHTML = '<div><img src="logo.png" /></div><h2><span><b>第253章</b><br />为了让他开心</span></h2><p>正文</p><h2>小节</h2>'
    const heading = doc.querySelector('h2')!
    const titleNodes = Array.from(heading.querySelector('span')!.childNodes)
    markEpubChapterTitle(doc, '第253章 为了让他开心')
    expect(heading.hasAttribute('data-bd-chapter-title')).toBe(true)
    expect(Array.from(heading.querySelector('span')!.childNodes)).toEqual(titleNodes)
    expect(doc.querySelector('p')!.hasAttribute('data-bd-chapter-title')).toBe(false)
    expect(doc.querySelectorAll('h2')[1].hasAttribute('data-bd-chapter-title')).toBe(false)
  })

  it('keeps unmatched headings and blank labels unmarked', () => {
    const doc = document.implementation.createHTMLDocument()
    doc.body.innerHTML = '<h1></h1><h2>正文小节</h2><p>正文</p>'
    markEpubChapterTitle(doc, '')
    markEpubChapterTitle(doc, '第253章 为了让他开心')
    expect(doc.querySelector('[data-bd-chapter-title]')).toBeNull()
  })

  it('keeps body element positions when removing source presentation', () => {
    const source = '<html xmlns="http://www.w3.org/1999/xhtml"><head/><body><style>p { color: red; }</style><link rel="stylesheet" href="book.css"/><h2>Chapter</h2><p id="quote">Quoted text</p></body></html>'
    const doc = new DOMParser().parseFromString(sanitizeCleanReadingMarkup(source), 'application/xhtml+xml')
    expect(Array.from(doc.querySelector('body')!.children).map(el => el.localName)).toEqual(['style', 'link', 'h2', 'p'])
    expect(doc.querySelector('style')!.textContent).toBe('')
    expect(doc.querySelector('link')!.hasAttribute('href')).toBe(false)
    expect(doc.querySelector('body')!.children[3].textContent).toBe('Quoted text')
  })

  it('supports only reflowable EPUBs', () => {
    expect(canUseCleanReading('epub', 'reflowable')).toBe(true)
    expect(canUseCleanReading('epub', 'pre-paginated')).toBe(false)
    expect(canUseCleanReading('txt')).toBe(false)
  })

  it('skips styles, fonts and media but not chapter links', () => {
    expect(shouldSkipCleanReadingResource('text/css', 'styles/book.css')).toBe(true)
    expect(shouldSkipCleanReadingResource('font/woff2', 'fonts/book.woff2')).toBe(true)
    expect(shouldSkipCleanReadingResource('image/jpeg', 'images/cover.jpg')).toBe(true)
    expect(shouldSkipCleanReadingResource('application/xhtml+xml', 'chapter.xhtml')).toBe(false)
    expect(shouldSkipCleanReadingResource('', 'notes/footnote.xhtml#n1')).toBe(false)
  })

  it('removes presentation and media resources while preserving text structure and links', () => {
    const clean = sanitizeCleanReadingMarkup(`
      <html xmlns="http://www.w3.org/1999/xhtml"><head>
        <link rel="stylesheet" href="book.css"/><style>p { color: red }</style>
      </head><body style="background: red"><h1>Chapter</h1>
        <p style="font-weight: bold">Before <a href="note.xhtml#n1">footnote</a> after</p>
        <img src="cover.jpg" alt="cover"/><table><tr><td>cell</td></tr></table>
      </body></html>`, 'application/xhtml+xml')
    expect(clean).toContain('Chapter')
    expect(clean).toContain('href="note.xhtml#n1"')
    expect(clean).toContain('<table>')
    expect(clean).not.toContain('book.css')
    expect(clean).not.toContain('color: red')
    expect(clean).toContain('data-bd-clean-hidden')
  })

  it('does not create a black video placeholder for hidden clean-reading media', () => {
    const source = '<html xmlns="http://www.w3.org/1999/xhtml"><body><div class="videoplay"><video poster="poster.jpg"><source src="movie.mp4" type="video/mp4" /></video></div></body></html>'
    const doc = new DOMParser().parseFromString(sanitizeCleanReadingMarkup(source), 'application/xhtml+xml')

    normalizeEpubDocumentImages(doc)

    expect(doc.querySelector('video')?.hasAttribute('data-bd-clean-hidden')).toBe(true)
    expect(doc.querySelector('.bd-video-wrapper')).toBeNull()
  })
})

describe('createZipEntryMap', () => {
  it('resolves normalized, encoded, and case-mismatched EPUB paths', () => {
    const chapter = { filename: 'OPS/Text/Chapter 1.xhtml' }
    const entries = createZipEntryMap([chapter])

    expect(entries.get('OPS/Text/Chapter%201.xhtml')).toBe(chapter)
    expect(entries.get('ops/text/chapter 1.xhtml')).toBe(chapter)
    expect(entries.get('OPS/Text/./Chapter%201.xhtml')).toBe(chapter)
  })

  it('does not guess when case-insensitive paths are ambiguous', () => {
    const upper = { filename: 'OPS/Text/Chapter.xhtml' }
    const lower = { filename: 'OPS/Text/chapter.xhtml' }
    const entries = createZipEntryMap([upper, lower])

    expect(entries.get('OPS/Text/Chapter.xhtml')).toBe(upper)
    expect(entries.get('ops/text/CHAPTER.xhtml')).toBeUndefined()
  })
})

describe('transformEpubStylesheet', () => {
  it('lets native layouts constrain fixed pixel widths against the live viewport', () => {
    const transformed = transformEpubStylesheet('.plate { width: 720px; }', 0, 0, 1, { responsiveWidth: true })
    expect(transformed).toContain('width: 720px;')
    expect(transformed).toContain('max-width: var(--bd-available-width, 100%);')
    expect(transformed).not.toContain('width: 100%;')
  })
  it('clips oversized and nowrap book rules without touching safe rules', () => {
    const css = `
      body { width: 1400px; white-space: nowrap; }
      .page { page-break-after: always; }
      .bleed { duokan-bleed: left right; }
      .title { font-size: 24px; }
      .note { font-size: 12pt; }
      .small { font-size: small; }
      .generic { font-family: serif; color: black; user-select: none; }
      .sans { font-family: sans-serif; }
      .safe { width: 800px; }
      @font-face { font-family: Reader; src: url(font.woff2); }
    `

    const transformed = transformEpubStylesheet(css, 900)

    expect(transformed).toContain('width: 100%; max-width: var(--bd-available-width, 100%); box-sizing: border-box;')
    expect(transformed).toContain('overflow: clip !important;')
    expect(transformed).toContain('margin-bottom: var(--bd-page-break-margin, 100vh);')
    expect(transformed).toContain('margin-left: calc(-1 * calc(var(--bd-page-margin-left, 0px) + var(--bd-body-padding-left, 0px))) !important;')
    expect(transformed).toContain('margin-right: calc(-1 * calc(var(--bd-page-margin-right, 0px) + var(--bd-body-padding-right, 0px))) !important;')
    expect(transformed).toContain('.title { font-size: max(1.5rem, var(--bd-min-font-size, 8px)); }')
    expect(transformed).toContain('.note { font-size: max(1rem, var(--bd-min-font-size, 8px)); }')
    expect(transformed).toContain('.small { font-size: max(0.875rem, var(--bd-min-font-size, 8px)); }')
    expect(transformed).toContain('font-family: var(--bd-serif, serif); color: var(--bd-theme-text, black); user-select: unset;')
    expect(transformed).toContain('font-family: var(--bd-sans-serif, sans-serif);')
    expect(transformed).toContain('.safe { width: 800px; }')
    expect(transformed).toContain('@font-face { font-family: Reader; src: url(font.woff2); }')
  })

  it('overrides the authored margin of a duokan-bleed element instead of adding to it', () => {
    const transformed = transformEpubStylesheet(
      'img.head-pic { width: 100%; margin-top: 0.5em; duokan-bleed: lefttopright }',
      900,
    )

    expect(transformed).toContain('margin-top: calc(-1 * calc(var(--bd-page-margin-top, 0px) + var(--bd-body-padding-top, 0px))) !important;')
    expect(transformed).toContain('margin-left: calc(-1 * calc(var(--bd-page-margin-left, 0px) + var(--bd-body-padding-left, 0px))) !important;')
    expect(transformed).toContain('margin-right: calc(-1 * calc(var(--bd-page-margin-right, 0px) + var(--bd-body-padding-right, 0px))) !important;')
    // Duokan ignores the authored margin when bleeding, so the appended
    // declaration has to land after it and win the cascade
    expect(transformed.indexOf('margin-top: calc(-1 * calc(var(--bd-page-margin-top, 0px) + var(--bd-body-padding-top, 0px)))'))
      .toBeGreaterThan(transformed.indexOf('margin-top: 0.5em'))
    expect(transformed).toContain('width: calc(100% + calc(var(--bd-page-margin-left, 0px) + var(--bd-body-padding-left, 0px)) + calc(var(--bd-page-margin-right, 0px) + var(--bd-body-padding-right, 0px))) !important;')
    // a positioned element would become the containing block of a full-page cover
    expect(transformed).not.toContain('position: relative')
    expect(transformed).toContain('--bd-bleed: 1;')
  })

  it('widens only the sides a duokan-bleed rule names', () => {
    const left = transformEpubStylesheet('.plate { duokan-bleed: left }', 900)

    expect(left).toContain('width: calc(100% + calc(var(--bd-page-margin-left, 0px) + var(--bd-body-padding-left, 0px)) + 0px) !important;')
    expect(left).not.toContain('margin-right: calc(-1')
  })

  it('maps Duokan DK-* font names to cross-platform serif/kaiti/fangsong/sans fallbacks', () => {
    const css = `
      body { font-family: "DK-SONGTI", sans-serif; }
      p.kt { font-family: "DK-KAITI", serif; }
      p.fs { font-family: "DK-FANGSONG", serif; }
      p.ht { font-family: "DK-XIHEITI", sans-serif; }
    `
    const out = transformEpubStylesheet(css, 390, 844, 1)
    expect(out).toContain('"DK-SONGTI", "Songti SC", "STSong", "SimSun", var(--bd-serif, serif)')
    expect(out).toContain('"DK-KAITI", "Kaiti SC", "STKaiti", "KaiTi", var(--bd-serif, serif)')
    expect(out).toContain('"DK-FANGSONG", "FangSong", "STFangsong", var(--bd-serif, serif)')
    expect(out).toContain('"DK-XIHEITI", "PingFang SC", "Microsoft YaHei", var(--bd-sans-serif, sans-serif)')
  })

  it('ignores bleed sides the spec does not define', () => {
    const transformed = transformEpubStylesheet('.plate { duokan-bleed: bottom }', 900)

    expect(transformed).not.toContain('margin-bottom: calc(-1')
    expect(transformed).not.toContain('--bd-bleed')
  })

  it('transforms nested media rules without corrupting the at-rule', () => {
    const transformed = transformEpubStylesheet('@media (max-width: 900px) { .wide { width: 1200px; } }', 900)

    expect(transformed).toContain('@media (max-width: 900px) { .wide { width: 1200px; width: 100%;')
    expect(transformed).not.toContain('@media (max-width: 900px) .wide')
  })

  it('converts viewport units using the iframe viewport', () => {
    const transformed = transformEpubStylesheet('.hero { width: 100vw; min-height: 50vh; }', 800, 600)

    expect(transformed).toContain('width: 800px;')
    expect(transformed).toContain('min-height: 300px;')
  })

  it('removes EPUB vendor prefixes after stylesheet resolution', () => {
    const transformed = transformEpubStylesheet('p { -epub-hyphens: auto; -epub-text-emphasis: dot; }', 900)

    expect(transformed).not.toContain('-epub-')
    expect(transformed).toContain('hyphens: auto;')
    expect(transformed).toContain('text-emphasis: dot;')
    expect(transformEpubStylesheet('-epub-hyphens: auto;', 900)).toBe('hyphens: auto;')
 })

  it('keeps authored light backgrounds in non-dark mode and keeps the minimum font size after unit conversion', () => {
    const transformed = transformEpubStylesheet('.callout { background-color: #f5f5f5; font-size: 6px; }', 900)

    expect(transformed).toContain('background-color: #f5f5f5;')
    expect(transformed).toContain('font-size: max(0.375rem, var(--bd-min-font-size, 8px));')
  })

  it('rewrites light backgrounds only when dark-theme normalization is enabled', () => {
    const transformed = transformEpubStylesheet(
      '.callout { background-color: #f5f5f5; }',
      900,
      0,
      1,
      { darkTheme: true },
    )

    expect(transformed).toContain('background-color: var(--bd-theme-bg, #f5f5f5);')
  })

  it('rewrites fixed backgrounds and preserves fixed words inside URLs and functions', () => {
    const transformed = transformEpubStylesheet(`
      .cover { background: url(images/fixed.png) no-repeat fixed top left; }
      .safe { background-attachment: var(--fixed, fixed); }
    `, 900)

    expect(transformed).toContain('url(images/fixed.png) no-repeat scroll top left')
    expect(transformed).toContain('background-attachment: var(--fixed, fixed);')
    expect(transformed).not.toContain('position: scroll')
  })

  it('removes negative horizontal margins from painted background bands', () => {
    const transformed = transformEpubStylesheet(
      '.band { background-color: #0069b7; margin: -2em -2em 1em -2em; }',
      900,
    )

    expect(transformed).toContain('margin-left: 0 !important; margin-right: 0 !important;')
  })

  it('leaves negative background margins intact for vertical writing', () => {
    const css = '.band { background-color: #0069b7; margin: -2em -2em 1em -2em; }'

    expect(transformEpubStylesheet(css, 900, 0, 1, { verticalWriting: true })).not.toContain('margin-left: 0 !important;')
  })

  it('resolves orientation and pixel media queries against the reader viewport', () => {
    const css = `
      @media screen and (orientation: landscape) { div { column-count: 2; } }
      @media screen and (max-width: 480px) { p { margin: 0; } }
      @media screen and (min-height: 500px) { h1 { margin: 0; } }
    `
    const transformed = transformEpubStylesheet(css, 1000, 800)

    expect(transformed).toContain('@media screen and (min-width: 0px)')
    expect(transformed).toContain('@media screen and (min-width: 999999px)')
    expect(transformed).not.toContain('orientation')
    expect(transformed).not.toContain('(max-width: 480px)')
    expect(transformed).toContain('div { column-count: 2; }')
  })

  it('rewrites only bare generic font families and remains idempotent', () => {
    const css = `
      @font-face { font-family: "Source Han Serif CN"; src: url(font.woff2); }
      .body { font-family: Source Han Serif CN, serif !important; }
      .code { font-family: monospace; }
    `

    const transformed = transformEpubStylesheet(css, 900)

    expect(transformed).toContain('font-family: "Source Han Serif CN";')
    expect(transformed).toContain('font-family: Source Han Serif CN, var(--bd-serif, serif) !important;')
    expect(transformed).toContain('font-family: var(--bd-monospace, monospace);')
    expect(transformEpubStylesheet(transformed, 900)).toBe(transformed)
  })

  it('still clips nowrap when the viewport width is unknown', () => {
    const css = 'body { width: 1400px; white-space: nowrap; }'

    expect(transformEpubStylesheet(css, 0)).toContain('overflow: clip !important;')
    expect(transformEpubStylesheet(css, 0)).not.toContain('max-width: 100%;')
  })

  it('transforms inline declaration styles', () => {
    const transformed = transformEpubStylesheet('white-space: nowrap; page-break-after: always;', 900)

    expect(transformed).toContain('overflow: clip !important;')
    expect(transformed).toContain('margin-bottom: var(--bd-page-break-margin, 100vh);')
  })

  it('transforms inline style attributes in chapter markup', () => {
    const transformed = transformEpubMarkup('<p style="white-space: nowrap; font-size: 24px">正文</p>', 900)

    expect(transformed).toContain('overflow: clip !important;')
    expect(transformed).toContain('font-size: max(1.5rem, var(--bd-min-font-size, 8px));')
  })

  it('preserves background-image urls and lifts dark colored text in darkTheme', () => {
    const css = `
      body.ver1 { background: #fff url(../Images/ver-back1.png) no-repeat; }
      body.ver2 { background: url(../Images/ver-back2.png) no-repeat; }
      h2.head { color: #413245; text-shadow: 0 1px 1px #fff; }
      span.num { color: #262727; }
    `
    const transformed = transformEpubStylesheet(css, 900, 0, 1, { darkTheme: true })

    expect(transformed).toContain('url(../Images/ver-back1.png)')
    expect(transformed).toContain('var(--bd-theme-bg, #fff)')
    expect(transformed).toContain('url(../Images/ver-back2.png)')
    expect(transformed).not.toContain('color: #413245')
    expect(transformed).toContain('color: var(--bd-theme-text, #262727)')
    expect(transformed).toContain('text-shadow: none')
  })
})

describe('FoliateReader book-style overrides', () => {
  it('reports an unresolved legacy TXT target without jumping to a substitute chapter', async () => {
    const reader = new FoliateReader('')
    const onError = vi.fn()
    const goTo = vi.fn().mockResolvedValue(undefined)
    reader.on('navigateError', onError)
    ;(reader as any).view = { goTo }
    ;(reader as any).book = { sections: [{}] }
    await reader.display('txt:4')
    expect(goTo).toHaveBeenCalledExactlyOnceWith('txt:4')
    expect(onError).toHaveBeenCalledWith(expect.objectContaining({ target: 'txt:4', error: expect.objectContaining({ message: 'Reading position is unavailable' }) }))
  })

  it('reports an unresolved historical CFI without claiming a successful jump', async () => {
    const reader = new FoliateReader('')
    const onError = vi.fn()
    reader.on('navigateError', onError)
    ;(reader as any).view = { goTo: vi.fn().mockResolvedValue(undefined) }
    ;(reader as any).book = { sections: [{}] }
    await expect(reader.display('epubcfi(/6/999!/4/2)')).resolves.toBeUndefined()
    expect(onError).toHaveBeenCalledWith(expect.objectContaining({ error: expect.objectContaining({ message: 'Reading position is unavailable' }) }))
  })

  it('reports a failed user navigation without rejecting the caller', async () => {
    const reader = new FoliateReader('')
    const onError = vi.fn()
    reader.on('navigateError', onError)
    ;(reader as any).view = {
      renderer: {
        goTo: vi.fn().mockRejectedValue(new Error('section unavailable')),
      },
    }
    ;(reader as any).book = { sections: [{}, {}, {}, {}, {}] }

    await expect(reader.display('chapter:4')).resolves.toBeUndefined()
    expect(onError).toHaveBeenCalledWith(expect.objectContaining({
      target: 'chapter:4',
      sectionIndex: 4,
      error: expect.objectContaining({ message: 'section unavailable' }),
    }))
  })

  it('emits the viewport-start coordinate used by progress seeking', () => {
    const reader = new FoliateReader('')
    const onRelocated = vi.fn()
    reader.on('relocated', onRelocated)

    ;(reader as any).handleRelocate({
      cfi: 'epubcfi(/6/2!/4/2)',
      fraction: 0.6,
      startFraction: 0.4,
      section: { current: 0, total: 1 },
      tocItem: { label: '第一章' },
      chapterLocation: { current: 1, total: 10 },
    })

    expect(onRelocated).toHaveBeenCalledWith(expect.objectContaining({
      contentCfi: 'epubcfi(/6/2!/4/2)',
      fraction: 0.4,
      percent: 40,
    }))
  })

  it('keeps the engine content CFI as the canonical visible location', () => {
    const reader = new FoliateReader('')
    const onRelocated = vi.fn()
    const collapse = vi.fn()
    const getCFI = vi.fn(() => 'epubcfi(/6/2!/4/2:17)')
    reader.on('relocated', onRelocated)
    ;(reader as any).view = { getCFI, renderer: undefined }

    ;(reader as any).handleRelocate({
      cfi: 'epubcfi(/6/2!/4/2:17,/4/4:42)',
      range: { cloneRange: () => ({ collapse }) },
      section: { current: 0, total: 1 },
      fraction: 0.4,
    })

    expect(collapse).not.toHaveBeenCalled()
    expect(getCFI).not.toHaveBeenCalled()
    expect(onRelocated).toHaveBeenCalledWith(expect.objectContaining({
      contentCfi: 'epubcfi(/6/2!/4/2:17,/4/4:42)',
    }))
  })

  it('includes nearby paragraph context around the visible range start', () => {
    const reader = new FoliateReader('')
    const doc = document.implementation.createHTMLDocument()
    const paragraph = doc.createElement('p')
    paragraph.textContent = '视口上方的文字视口开始的文字以及后续内容'
    doc.body.append(paragraph)
    const text = paragraph.firstChild
    if (!text) throw new Error('test paragraph has no text node')
    const range = doc.createRange()
    range.setStart(text, 7)
    range.setEnd(text, text.textContent?.length ?? 0)
    ;(reader as any).lastRange = range

    expect(reader.getSnippet('chapter:0:0.5', 80)).toBe('视口上方的文字视口开始的文字以及后续内容')
  })

  it('sets line-height directly on paragraphs when layout override is enabled', () => {
    const reader = new FoliateReader('')
    const setStyles = vi.fn()
    ;(reader as any).view = { renderer: { setStyles } }
    ;(reader as any).readingMode = 'page'
    ;(reader as any).font = { ...(reader as any).font, lineHeight: 1.9, overrideBookFont: true }
    ;(reader as any).paragraph = { ...(reader as any).paragraph, overrideBookLayout: true }
    ;(reader as any).theme = { bg: '#202020', text: '#f8f8f8' }

    ;(reader as any).applyStyles()

    const css = String(setStyles.mock.calls[0]?.[0] ?? '')
    expect(css).toContain('p {')
    expect(css).toContain('line-height: 1.9 !important;')
    expect(css).toContain('body *:not(pre, code, kbd, .code):not(pre *, code *, kbd *, .code *)')
    expect(css).not.toContain('font-size: max(1rem, var(--bd-min-font-size, 8px)) !important;')
    expect(css).toContain('max-width: 100% !important;')
    expect(css).toContain('.duokan-image-gallery-cell')
    expect(css).toContain('p[width][height] > img:only-child')
    expect(css).toContain('.h5_mainbody')
    expect(css).toContain('h1:has(> img + div):not(#bd-volume-title-page)')
    expect(css).toContain('overflow: visible !important;')
    expect(css).toContain('break-before: column !important;')
    expect(css).toContain('hanging-punctuation: allow-end last;')
    expect(css).toContain('widows: 2;')
    expect(css).toContain(':lang(zh), :lang(ja), :lang(ko)')
    expect(css).toContain('div.left *, p.left *')
    expect(css).toContain(':is(hgroup, header) p')
    expect(css).toContain('p > font:only-child')
    expect(css).toContain('.nonindent, .noindent')
    expect(css).toContain('a::before')
    expect(css).toContain('.duokan-footnote img:not([class])')
    expect(css).toContain('figure.code')
    expect(css).toContain('mix-blend-mode: multiply;')
    expect(css).toContain('-webkit-hyphenate-limit-before: 3;')
    expect(css).toContain('a:any-link')
    expect(css).toContain('.vertical-writing img.pi')
    expect(css).toContain('body.paginated-mode td:has(img)')
    expect(css).toContain('color-mix(in srgb, var(--bd-theme-bg) 80%, #000)')
    expect(css).toContain('#pg-header *')
    expect(css).toContain('-webkit-touch-callout: none;')
  })

  it('keeps default media sizing rules lower specificity than EPUB styles', () => {
    const reader = new FoliateReader('')
    const setStyles = vi.fn()
    ;(reader as any).view = { renderer: { setStyles } }

    ;(reader as any).applyStyles()

    const css = String(setStyles.mock.calls[0]?.[0] ?? '')
    expect(css).toContain('img:where(:not([width])), svg:where(:not([width]))')
    expect(css).toContain('img:where(:not([height])), svg:where(:not([height]))')
    expect(css).not.toContain('img:not([width]), svg:not([width])')
    expect(css).not.toContain('img:not([height]), svg:not([height])')
  })

  it('leaves book text layout rules untouched when book-style overrides are disabled', () => {
    const reader = new FoliateReader('')
    const setStyles = vi.fn()
    ;(reader as any).view = { renderer: { setStyles } }
    ;(reader as any).font = { ...(reader as any).font, overrideBookFont: false }
    ;(reader as any).paragraph = { ...(reader as any).paragraph, overrideBookLayout: false }

    ;(reader as any).applyStyles()

    const css = String(setStyles.mock.calls[0]?.[0] ?? '')
    expect(css).not.toContain('font-family: serif !important;')
    expect(css).not.toContain('line-height: 1.8 !important;')
    expect(css).not.toContain('text-indent: 2em !important;')
    expect(css).not.toContain('margin-bottom: 0.5em !important;')
    expect(css).not.toContain('line-height: unset !important;')
    expect(css).not.toContain('hanging-punctuation: allow-end last;')
  })

  it('uses the reader font as a fallback when the book does not declare a font', () => {
    const reader = new FoliateReader('')
    const setStyles = vi.fn()
    ;(reader as any).view = { renderer: { setStyles } }
    ;(reader as any).font = { ...(reader as any).font, overrideBookFont: false, fontStack: 'Test Font' }

    ;(reader as any).applyStyles()

    const css = String(setStyles.mock.calls[0]?.[0] ?? '')
    expect(css).toContain(':where(html) {\n        font-family: Test Font;\n      }')
    expect(css).not.toContain('font-family: Test Font !important;')
    expect(css).not.toContain('body *:not(pre, code, kbd, .code)')
  })

  it('maps each spine section to the label selected by Foliate TOC progress', () => {
    const reader = new FoliateReader('')
    ;(reader as any).book = { sections: [{}, {}] }
    ;(reader as any).view = {
      getProgressOf: (index: number) => ({ tocItem: { label: index === 0 ? '序章' : '第一章' } }),
    }

    expect(reader.getSectionTocLabels()).toEqual(['序章', '第一章'])
  })

  it('keeps imported reader fonts out of the core stylesheet', () => {
    const reader = new FoliateReader('')
    const setStyles = vi.fn()
    ;(reader as any).view = { renderer: { setStyles } }
    ;(reader as any).font = { ...(reader as any).font, fontCss: '@import url("reader.css");' }

    ;(reader as any).applyStyles()

    const css = String(setStyles.mock.calls[0]?.[0] ?? '')
    expect(css).not.toContain('@import')
    expect(css).toContain('--bd-font-size')
    expect((reader as any).fontStyleSheet).toBe('@import url("reader.css");')
  })

  it('injects legacy cover reset and video compatibility CSS rules', () => {
    const reader = new FoliateReader('')
    const setStyles = vi.fn()
    ;(reader as any).view = { renderer: { setStyles } }

    ;(reader as any).applyStyles()

    const css = String(setStyles.mock.calls[0]?.[0] ?? '')
    expect(css).toContain('.wedge')
    expect(css).toContain('.videoplay')
    expect(css).toContain('.bd-video-wrapper')
    expect(css).toContain('.bd-video-play-btn')
    expect(css).toContain('.bd-video-wrapper.is-media-loading .bd-video-play-btn')
    expect(css).toContain('.bd-video-wrapper:has(.bd-video-spinner) .bd-video-play-btn')
    expect(css).toContain('video::-webkit-media-controls-overlay-play-button')
    expect(css).toContain('accent-color: var(--bd-theme-primary)')
    expect(css).toContain('max-height: calc(var(--bd-available-height, 100%) * 1px);')
  })

  it('applies the reading theme to fixed-layout HTML documents', () => {
    const reader = new FoliateReader('')
    const doc = document.implementation.createHTMLDocument('fixed')
    doc.body.innerHTML = '<img src="page.png">'
    ;(reader as any).view = { isFixedLayout: true }
    ;(reader as any).theme = { bg: '#202020', text: '#f8f8f8' }

    ;(reader as any).applyFixedLayoutDocumentStyles(doc)

    expect(doc.documentElement.style.getPropertyValue('background-color')).toBe('rgb(32, 32, 32)')
    expect(doc.body.style.getPropertyValue('background-color')).toBe('rgb(32, 32, 32)')
    expect(doc.body.style.position).toBe('relative')
  })
})

describe('FoliateReader auto-scroll boundary', () => {
  it('turns to the next section when a snap-mode scroll is clamped at chapter end', async () => {
    const reader = new FoliateReader('')
    let position = 900
    const next = vi.fn(async () => undefined)
    const renderer = {
      scrollProp: 'scrollTop',
      get containerPosition() { return position },
      set containerPosition(value: number) { position = Math.min(900, value) },
      hasAttribute: (name: string) => name === 'snap-turn',
      start: 900,
      size: 100,
      viewSize: 1000,
      atEnd: false,
      atStart: false,
      next,
      prev: vi.fn(),
    }
    ;(reader as any).view = { renderer }
    ;(reader as any).readingMode = 'scroll'

    await reader.scrollByPixels(40)

    expect(next).toHaveBeenCalledWith(0)
  })

  it('does not cross a chapter boundary in closed scroll mode', async () => {
    const reader = new FoliateReader('')
    let position = 900
    const next = vi.fn(async () => undefined)
    const renderer = {
      scrollProp: 'scrollTop',
      get containerPosition() { return position },
      set containerPosition(value: number) { position = Math.min(900, value) },
      hasAttribute: () => false,
      start: 900,
      size: 100,
      viewSize: 1000,
      atEnd: false,
      atStart: false,
      next,
      prev: vi.fn(),
    }
    ;(reader as any).view = { renderer }
    ;(reader as any).readingMode = 'scroll'

    await expect(reader.scrollByPixels(40)).resolves.toBe(false)

    expect(next).not.toHaveBeenCalled()
  })

  it('keeps snap-turn enabled while smooth auto reading owns the scroll loop', () => {
    const reader = new FoliateReader('')
    const renderer = {
      hasAttribute: (name: string) => name === 'snap-turn',
      removeAttribute: vi.fn(),
      setAttribute: vi.fn(),
    }
    ;(reader as any).view = { renderer }
    ;(reader as any).readingMode = 'scroll'
    ;(reader as any).continuousScroll = 'snap'

    reader.setAutoReadingActive(true)

    expect(renderer.removeAttribute).not.toHaveBeenCalledWith('snap-turn')
    reader.setAutoReadingActive(false)
    expect(renderer.setAttribute).toHaveBeenCalledWith('snap-turn', '')
  })
})

describe('FoliateReader selection dismissal', () => {
  it('deselect() clears the native selection without emitting selected:null', () => {
    const reader = new FoliateReader('')
    const viewDeselect = vi.fn()
    ;(reader as any).view = { deselect: viewDeselect }
    ;(reader as any).selectionActive = true
    const events: unknown[] = []
    reader.on('selected', (e) => events.push(e))

    reader.deselect()

    expect(viewDeselect).toHaveBeenCalled()
    expect((reader as any).selectionActive).toBe(false)
    // The toolbar must survive (restyle state) — no dismissal event
    expect(events).toHaveLength(0)
  })

  it('clearSelection() still emits selected:null exactly once while a selection is active', () => {
    const reader = new FoliateReader('')
    ;(reader as any).view = { deselect: vi.fn() }
    ;(reader as any).selectionActive = true
    const events: unknown[] = []
    reader.on('selected', (e) => events.push(e))

    reader.clearSelection()
    reader.clearSelection()

    expect(events).toEqual([null])
  })
})

describe('normalizeEpubParagraphWhitespace', () => {
  it('removes literal paragraph prefixes before the reader applies its indent', () => {
    document.body.innerHTML = '<p>　　<span>第一句</span> 后续内容</p><p><img src="cover.png">　　图片说明</p>'

    normalizeEpubParagraphWhitespace(document)

    expect(document.querySelector('p')?.textContent).toBe('第一句 后续内容')
    expect(document.querySelectorAll('p')[1]?.textContent).toBe('　　图片说明')
  })

  it('restores source paragraph prefixes when reader layout override is disabled', () => {
    document.body.innerHTML = '<p>　　第一句</p>'

    setEpubParagraphWhitespace(document, true)
    expect(document.querySelector('p')?.textContent).toBe('第一句')

    setEpubParagraphWhitespace(document, false)
    expect(document.querySelector('p')?.textContent).toBe('　　第一句')
  })
})

describe('normalizeEpubDocumentImages', () => {
  it('normalizes percentage dimensions and marks inline images', () => {
    document.body.innerHTML = '<p>前<img src="icon.png" width="25%" height="10vh">后</p>'
    Object.defineProperty(window, 'innerWidth', { configurable: true, value: 800 })
    Object.defineProperty(window, 'innerHeight', { configurable: true, value: 600 })

    normalizeEpubDocumentImages(document)

    const image = document.querySelector('img') as HTMLImageElement
    expect(image.style.width).toBe('200px')
    expect(image.style.height).toBe('60px')
    expect(image.getAttribute('width')).toBeNull()
    expect(image.getAttribute('height')).toBeNull()
    expect(image.classList.contains('has-text-siblings')).toBe(true)
    expect(image.classList.contains('has-text-siblings-baseline')).toBe(true)
  })

  it('marks horizontal rules with a background image without touching plain rules', () => {
    document.body.innerHTML = '<hr id="image" style="background-image: url(rule.png)"><hr id="plain">'

    normalizeEpubDocumentImages(document)

    expect(document.querySelector('#image')?.classList.contains('background-img')).toBe(true)
    expect(document.querySelector('#plain')?.classList.contains('background-img')).toBe(false)
  })

  it('marks inline images in vertical writing mode for width-based sizing', () => {
    document.body.innerHTML = '<p>前<img src="icon.png">后</p>'
    document.body.style.writingMode = 'vertical-rl'

    normalizeEpubDocumentImages(document)

    expect(document.querySelector('img')?.classList.contains('has-text-siblings-vertical')).toBe(true)
    expect(document.documentElement.classList.contains('vertical-writing')).toBe(true)
  })

  it('accepts fixed-layout SVG documents without a body element', () => {
    const svg = new DOMParser().parseFromString('<svg xmlns="http://www.w3.org/2000/svg"><image href="cover.png"/></svg>', 'image/svg+xml')

    expect(() => normalizeEpubDocumentImages(svg)).not.toThrow()
  })

  it('normalizes legacy cover wedge and container height to prevent multi-column collapse', () => {
    document.body.innerHTML = `
      <div class="wedge" style="float: left; height: 50%; margin-bottom: -360px;"></div>
      <div class="container" style="clear: both; height: 0em; position: relative;">
        <table style="height: 720px; width: 100%;">
          <tbody>
            <tr>
              <td>
                <img src="cover.jpg" class="image" alt="Cover" />
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    `

    normalizeEpubDocumentImages(document)

    const wedge = document.querySelector('.wedge') as HTMLElement
    const container = document.querySelector('.container') as HTMLElement
    const table = document.querySelector('table') as HTMLElement
    const td = document.querySelector('td') as HTMLElement

    expect(wedge.style.display).toBe('none')
    expect(container.style.height).toBe('auto')
    expect(container.style.position).toBe('static')
    expect(table.style.height).toBe('auto')
    expect(td.style.height).toBe('auto')
  })

  it('adds controls and playsinline attributes to video and audio elements lacking controls', () => {
    document.body.innerHTML = `
      <div class="videoplay">
        <video class="embedded-video" poster="poster.jpg" preload="auto">
          <source src="blob:http://localhost/video.mp4" type="video/mp4" />
        </video>
      </div>
      <audio src="audio.mp3" preload="auto"></audio>
    `

    normalizeEpubDocumentImages(document)

    const video = document.querySelector('video') as HTMLVideoElement
    const audio = document.querySelector('audio') as HTMLAudioElement

    expect(video.hasAttribute('controls')).toBe(true)
    expect(video.hasAttribute('playsinline')).toBe(true)
    expect(video.hasAttribute('preload')).toBe(true)
    expect(video.preload).toBe('metadata')
    expect(video.controls).toBe(true)
    expect(video.src).toBe('blob:http://localhost/video.mp4')
    expect(audio.hasAttribute('controls')).toBe(true)
    expect(audio.hasAttribute('preload')).toBe(true)
    expect(audio.preload).toBe('metadata')
    expect(audio.controls).toBe(true)

    // Verify wrapper and play button overlay
    const wrapper = document.querySelector('.bd-video-wrapper') as HTMLElement
    expect(wrapper).not.toBeNull()
    const playBtn = wrapper.querySelector('.bd-video-play-btn') as HTMLButtonElement
    expect(playBtn).not.toBeNull()
    expect(video.hasAttribute('controlslist')).toBe(true)

    // Verify click-to-play on video body
    const playMock = vi.fn().mockResolvedValue(undefined)
    video.play = playMock
    video.getBoundingClientRect = () => ({ top: 0, bottom: 400, left: 0, right: 300, width: 300, height: 400, x: 0, y: 0, toJSON: () => {} })

    // Click in upper body (y = 100) -> plays
    video.dispatchEvent(new MouseEvent('click', { clientY: 100, bubbles: true }))
    expect(playMock).toHaveBeenCalled()

    // Click in bottom control bar (y = 380) -> does not trigger custom play toggle
    playMock.mockClear()
    video.dispatchEvent(new MouseEvent('click', { clientY: 380, bubbles: true }))
    expect(playMock).not.toHaveBeenCalled()

    // Verify clicking playBtn triggers play
    playMock.mockClear()
    playBtn.click()
    expect(playMock).toHaveBeenCalled()

    // Verify play/pause events toggle wrapper is-playing state
    video.dispatchEvent(new Event('play'))
    expect(wrapper.classList.contains('is-playing')).toBe(true)

    video.dispatchEvent(new Event('pause'))
    expect(wrapper.classList.contains('is-playing')).toBe(false)
  })

  it('handles deferred video and audio sources with loading state and async resolution', async () => {
    const document = new DOMParser().parseFromString(
      `<html><body>
        <div class="videoplay">
          <video poster="poster.jpg">
            <source data-bd-deferred-src="movie.mp4" type="video/mp4" />
          </video>
        </div>
        <audio data-bd-deferred-src="track.mp3"></audio>
      </body></html>`,
      'text/html',
    )

    let resolveVideo: (url: string) => void = () => {}
    const videoPromise = new Promise<string>((res) => { resolveVideo = res })
    let resolveAudio: (url: string) => void = () => {}
    const audioPromise = new Promise<string>((res) => { resolveAudio = res })

    const mockSection = {
      id: 'section-0',
      loadHref: vi.fn((href: string) => {
        if (href === 'movie.mp4') return videoPromise
        if (href === 'track.mp3') return audioPromise
        return Promise.resolve(href)
      }),
    }

    normalizeEpubDocumentImages(document, { section: mockSection })

    const video = document.querySelector('video') as HTMLVideoElement
    const audio = document.querySelector('audio') as HTMLAudioElement
    const wrapper = document.querySelector('.bd-video-wrapper') as HTMLElement
    const spinner = wrapper.querySelector('.bd-video-spinner') as HTMLElement

    // The media task is scheduled after the current document update so text
    // can paint first.
    expect(wrapper.classList.contains('is-media-loading')).toBe(false)
    expect(spinner).toBeNull()
    const playBtn = wrapper.querySelector('.bd-video-play-btn') as HTMLElement
    expect(playBtn.style.display).not.toBe('none')
    expect(video.hasAttribute('controls')).toBe(false)
    expect(audio.classList.contains('bd-audio-loading')).toBe(false)
    expect(video.src).toBe('')

    await new Promise((r) => setTimeout(r, 0))

    expect(wrapper.classList.contains('is-media-loading')).toBe(true)
    expect(wrapper.querySelector('.bd-video-spinner')).not.toBeNull()
    expect(audio.classList.contains('bd-audio-loading')).toBe(true)
    expect(video.hasAttribute('controls')).toBe(false)

    // Resolve video and audio
    resolveVideo('blob:http://localhost/resolved-movie.mp4')
    resolveAudio('blob:http://localhost/resolved-track.mp3')

    await new Promise((r) => setTimeout(r, 0))

    // Resolved state: sources updated, loading states removed, spinner removed, playBtn restored, controls attached
    expect(video.src).toBe('blob:http://localhost/resolved-movie.mp4')
    expect(video.hasAttribute('controls')).toBe(true)
    expect(wrapper.classList.contains('is-media-loading')).toBe(false)
    expect(wrapper.querySelector('.bd-video-spinner')).toBeNull()
    expect(playBtn.style.display).not.toBe('none')

    expect(audio.src).toBe('blob:http://localhost/resolved-track.mp3')
    expect(audio.classList.contains('bd-audio-loading')).toBe(false)
  })

  function createMediaFrame() {
    const frame = document.createElement('iframe')
    document.body.appendChild(frame)
    const doc = frame.contentDocument as Document
    doc.body.innerHTML = `
      <video><source data-bd-deferred-src="movie.mp4" type="video/mp4" /></video>
      <audio data-bd-deferred-src="track.mp3"></audio>`
    return { doc, frame }
  }

  it('starts heavy-media byte fetches after the chapter render turn', async () => {
    const { doc, frame } = createMediaFrame()
    try {
      const loadHref = vi.fn(() => Promise.resolve('blob:resolved'))
      normalizeEpubDocumentImages(doc, { section: { id: 's', loadHref } })

      const video = doc.querySelector('video') as HTMLVideoElement
      const audio = doc.querySelector('audio') as HTMLAudioElement
      const wrapper = doc.querySelector('.bd-video-wrapper') as HTMLElement

      // Render only draws the placeholder card until the current task yields.
      expect(loadHref).not.toHaveBeenCalled()
      expect(wrapper.classList.contains('is-media-loading')).toBe(false)
      expect(audio.classList.contains('bd-audio-loading')).toBe(false)

      await new Promise((r) => setTimeout(r, 0))
      expect(loadHref).toHaveBeenCalledTimes(2)
      expect(loadHref).toHaveBeenCalledWith('movie.mp4')
      expect(loadHref).toHaveBeenCalledWith('track.mp3')
      expect(video.src).toBe('blob:resolved')
      expect(audio.src).toBe('blob:resolved')
      expect(wrapper.classList.contains('is-media-loading')).toBe(false)
      expect(audio.classList.contains('bd-audio-loading')).toBe(false)
    } finally {
      frame.remove()
    }
  })

  it('starts media fetches without waiting for a viewport intersection', async () => {
    const { doc, frame } = createMediaFrame()
    try {
      const loadHref = vi.fn(() => Promise.resolve('blob:resolved'))
      normalizeEpubDocumentImages(doc, { section: { id: 's', loadHref } })
      expect(loadHref).not.toHaveBeenCalled()

      await new Promise((r) => setTimeout(r, 0))
      expect(loadHref).toHaveBeenCalledTimes(2)
      expect((doc.querySelector('video') as HTMLVideoElement).src).toBe('blob:resolved')
      expect((doc.querySelector('audio') as HTMLAudioElement).src).toBe('blob:resolved')
    } finally {
      frame.remove()
    }
  })

  it('marks empty placeholder only when video has no poster or src', () => {
    const parser = new DOMParser()
    const docWithPoster = parser.parseFromString(
      `<div class="videoplay"><video poster="cover.jpg"><source data-bd-deferred-src="v.mp4" /></video></div>`,
      'text/html',
    )
    normalizeEpubDocumentImages(docWithPoster)
    const wrapperWithPoster = docWithPoster.querySelector('.bd-video-wrapper') as HTMLElement
    expect(wrapperWithPoster.classList.contains('is-empty-placeholder')).toBe(false)

    const docEmpty = parser.parseFromString(
      `<div class="videoplay"><video><source data-bd-deferred-src="v.mp4" /></video></div>`,
      'text/html',
    )
    normalizeEpubDocumentImages(docEmpty)
    const wrapperEmpty = docEmpty.querySelector('.bd-video-wrapper') as HTMLElement
    expect(wrapperEmpty.classList.contains('is-empty-placeholder')).toBe(true)
  })

  it('prunes redundant play buttons to guarantee single button idempotency', () => {
    const parser = new DOMParser()
    const doc = parser.parseFromString(
      `<div class="bd-video-wrapper">
        <video src="test.mp4"></video>
        <button class="bd-video-play-btn" type="button"></button>
        <button class="bd-video-play-btn" type="button"></button>
      </div>`,
      'text/html',
    )
    normalizeEpubDocumentImages(doc)
    expect(doc.querySelectorAll('.bd-video-play-btn').length).toBe(1)
  })

  it('renders retry error badge on failure and allows retry fetch', async () => {
    const parser = new DOMParser()
    const doc = parser.parseFromString(
      `<video><source data-bd-deferred-src="faulty.mp4" type="video/mp4" /></video>`,
      'text/html',
    )
    let shouldFail = true
    const loadHref = vi.fn(() => {
      if (shouldFail) return Promise.reject(new Error('Network error'))
      return Promise.resolve('blob:recovered')
    })
    const onMediaError = vi.fn()

    normalizeEpubDocumentImages(doc, {
      section: { id: 's', loadHref },
      onMediaError,
    })

    const wrapper = doc.querySelector('.bd-video-wrapper') as HTMLElement
    await new Promise((r) => setTimeout(r, 0))

    expect(wrapper.classList.contains('is-media-error')).toBe(true)
    const errorBadge = wrapper.querySelector('.bd-video-error-badge') as HTMLElement
    expect(errorBadge).not.toBeNull()
    expect(errorBadge.textContent).toContain('媒体加载失败，点击重试')
    expect(onMediaError).toHaveBeenCalledWith(expect.objectContaining({ kind: 'video', src: 'faulty.mp4' }))
    const playBtn = wrapper.querySelector('.bd-video-play-btn') as HTMLElement
    expect(playBtn.style.display).toBe('none')

    // Click to retry
    shouldFail = false
    errorBadge.click()
    expect(wrapper.classList.contains('is-media-loading')).toBe(true)
    expect(playBtn.style.display).toBe('none')

    await new Promise((r) => setTimeout(r, 0))
    expect(wrapper.classList.contains('is-media-error')).toBe(false)
    expect(wrapper.querySelector('.bd-video-error-badge')).toBeNull()
    expect(playBtn.style.display).not.toBe('none')
    const video = doc.querySelector('video') as HTMLVideoElement
    expect(video.src).toBe('blob:recovered')
  })

  it('restores the retry UI after a direct media URL fails in the native player', async () => {
    const parser = new DOMParser()
    const doc = parser.parseFromString('<video><source data-bd-deferred-src="remote.mp4" type="video/mp4" /></video>', 'text/html')
    const loadHref = vi.fn()
      .mockResolvedValueOnce('/api/v1/books/b1/reader/media?path=remote.mp4')
      .mockResolvedValueOnce('/api/v1/books/b1/reader/media?path=remote.mp4')
    const onMediaError = vi.fn()
    normalizeEpubDocumentImages(doc, { section: { id: 's', loadHref }, onMediaError })
    const video = doc.querySelector('video') as HTMLVideoElement
    const wrapper = doc.querySelector('.bd-video-wrapper') as HTMLElement
    await new Promise((resolve) => setTimeout(resolve, 0))
    expect(video.src).toContain('/reader/media?path=remote.mp4')

    video.dispatchEvent(new Event('error'))
    const retry = wrapper.querySelector('.bd-video-error-badge') as HTMLButtonElement
    expect(retry).not.toBeNull()
    expect(wrapper.classList.contains('is-media-error')).toBe(true)
    expect(onMediaError).toHaveBeenCalledWith(expect.objectContaining({ kind: 'video', src: 'remote.mp4' }))

    retry.click()
    await new Promise((resolve) => setTimeout(resolve, 0))
    expect(loadHref).toHaveBeenCalledTimes(2)
    expect(wrapper.classList.contains('is-media-error')).toBe(false)
    expect(video.src).toContain('/reader/media?path=remote.mp4')
  })

  it('cancels stale video fade callbacks after a native error and quick retry', async () => {
    vi.useFakeTimers()
    const userAgent = Object.getOwnPropertyDescriptor(navigator, 'userAgent')
    Object.defineProperty(navigator, 'userAgent', { configurable: true, value: 'Mozilla/5.0 Chrome' })
    try {
      const parser = new DOMParser()
      const doc = parser.parseFromString('<video><source data-bd-deferred-src="remote.mp4" type="video/mp4" /></video>', 'text/html')
      const loadHref = vi.fn().mockResolvedValue('/api/v1/books/b1/reader/media?path=remote.mp4')
      normalizeEpubDocumentImages(doc, { section: { id: 's', loadHref } })
      await vi.advanceTimersByTimeAsync(0)
      const video = doc.querySelector('video') as HTMLVideoElement
      const wrapper = doc.querySelector('.bd-video-wrapper') as HTMLElement
      const playButton = wrapper.querySelector('.bd-video-play-btn') as HTMLElement

      expect(wrapper.querySelector('.bd-video-spinner')).not.toBeNull()
      video.dispatchEvent(new Event('loadeddata'))
      expect(wrapper.querySelector('.bd-video-spinner')?.classList.contains('is-fade-out')).toBe(true)

      video.dispatchEvent(new Event('error'))
      const retry = wrapper.querySelector('.bd-video-error-badge') as HTMLButtonElement
      retry.click()
      await vi.advanceTimersByTimeAsync(0)
      expect(loadHref).toHaveBeenCalledTimes(2)
      expect(wrapper.classList.contains('is-media-loading')).toBe(true)

      await vi.advanceTimersByTimeAsync(250)
      expect(wrapper.classList.contains('is-media-loading')).toBe(true)
      expect(playButton.style.display).toBe('none')
      expect(wrapper.classList.contains('is-media-error')).toBe(false)
    } finally {
      if (userAgent) Object.defineProperty(navigator, 'userAgent', userAgent)
      else Reflect.deleteProperty(navigator, 'userAgent')
      vi.useRealTimers()
    }
  })
})

describe('memoizeLoadText', () => {
  it('dedupes concurrent loads of the same href', async () => {
    let calls = 0
    const loadText = memoizeLoadText(async (name: string) => {
      calls++
      return `text:${name}`
    })
    const [a, b] = await Promise.all([loadText('a.xhtml'), loadText('a.xhtml')])
    expect(a).toBe('text:a.xhtml')
    expect(b).toBe('text:a.xhtml')
    expect(calls).toBe(1)
  })

  it('serves repeated loads from the memo without re-invoking the source', async () => {
    let calls = 0
    const loadText = memoizeLoadText(async (name: string) => {
      calls++
      return `text:${name}`
    })
    await loadText('a.xhtml')
    await loadText('a.xhtml')
    expect(calls).toBe(1)
    expect(await loadText('b.xhtml')).toBe('text:b.xhtml')
    expect(calls).toBe(2)
  })

  it('evicts the least recently used href beyond 20 entries', async () => {
    const calls = new Map<string, number>()
    const loadText = memoizeLoadText(async (name: string) => {
      calls.set(name, (calls.get(name) ?? 0) + 1)
      return name
    })
    for (let i = 0; i < 20; i++) await loadText(`s${i}`)
    // touch s0 so it becomes most recently used
    await loadText('s0')
    // insert a 21st entry — evicts s1 (now the oldest), not s0
    await loadText('s20')
    await loadText('s0')
    await loadText('s1')
    expect(calls.get('s0')).toBe(1)
    expect(calls.get('s1')).toBe(2)
  })

  it('evicts rejected loads so the next request retries', async () => {
    let calls = 0
    const loadText = memoizeLoadText(async (_name: string) => {
      calls++
      if (calls === 1) throw new Error('boom')
      return 'ok'
    })
    await expect(loadText('a.xhtml')).rejects.toThrow('boom')
    expect(await loadText('a.xhtml')).toBe('ok')
    expect(calls).toBe(2)
  })

  it('passes through null for missing entries', async () => {
    const loadText = memoizeLoadText((_name: string) => null)
    expect(await loadText('missing.xhtml')).toBeNull()
  })

  it('has() reports warmth only after successful resolution', async () => {
    const loadText = memoizeLoadText(async (name: string) => {
      if (name === 'fail.xhtml') throw new Error('boom')
      return name
    })
    expect(loadText.has('a.xhtml')).toBe(false)
    await loadText('a.xhtml')
    expect(loadText.has('a.xhtml')).toBe(true)
    await expect(loadText('fail.xhtml')).rejects.toThrow('boom')
    expect(loadText.has('fail.xhtml')).toBe(false)
  })

  it('does not report an in-flight or missing load as warm', async () => {
    let resolveText!: (value: string) => void
    const pending = new Promise<string>((resolve) => { resolveText = resolve })
    const loadText = memoizeLoadText(() => pending)
    const request = loadText('pending.xhtml')

    expect(loadText.has('pending.xhtml')).toBe(false)
    resolveText('ready')
    await request
    expect(loadText.has('pending.xhtml')).toBe(true)

    const missing = memoizeLoadText(() => null)
    await expect(missing('missing.xhtml')).resolves.toBeNull()
    expect(missing.has('missing.xhtml')).toBe(false)
  })
})

describe('memoizeLoadBlob', () => {
  it('dedupes concurrent resource loads and serves later reads from the cache', async () => {
    let calls = 0
    const loadBlob = memoizeLoadBlob('book-v1', async (name: string) => {
      calls++
      return new Blob([`blob:${name}`])
    })

    const [a, b] = await Promise.all([loadBlob('image.jpg'), loadBlob('image.jpg')])
    expect(await a?.text()).toBe('blob:image.jpg')
    expect(await b?.text()).toBe('blob:image.jpg')
    expect(calls).toBe(1)
    await loadBlob('image.jpg')
    expect(calls).toBe(1)
  })
})

describe('convertTocLabels', () => {
  it('converts nested TOC labels from the original text', async () => {
    const source = [{
      label: '第一章 內容',
      href: 'chapter-1.xhtml',
      subitems: [{ label: '閱讀設定', href: 'chapter-1.xhtml#settings' }],
    }]

    const simplified = await convertTocLabels(source, 'simplified')
    expect(simplified).toEqual([{
      label: '第一章 内容',
      href: 'chapter-1.xhtml',
      subitems: [{ label: '阅读设定', href: 'chapter-1.xhtml#settings' }],
    }])
    expect(source[0]?.label).toBe('第一章 內容')
    expect(source[0]?.subitems?.[0]?.label).toBe('閱讀設定')

    const traditional = await convertTocLabels(source, 'traditional')
    expect(traditional[0]?.label).toBe('第一章 內容')
    expect(traditional[0]?.subitems?.[0]?.label).toBe('閱讀設定')
  })

  it('applies only active title rules, mirroring the content engine gate', async () => {
    const source = [{ label: '第一章 你是南慕容?', href: 'chapter-1.xhtml' }]
    const rule = (overrides: Partial<TextReplacementRule> = {}): TextReplacementRule => ({
      id: 'r1',
      matchType: 'pattern',
      pattern: '南慕容',
      replacement: '慕容',
      isRegex: false,
      applyTo: 'title',
      enabled: true,
      spineHref: null,
      textOffset: null,
      originalText: null,
      ...overrides,
    })

    const on = await convertTocLabels(source, 'off', [rule()])
    expect(on[0]?.label).toBe('第一章 你是慕容?')

    const disabled = await convertTocLabels(source, 'off', [rule({ enabled: false })])
    expect(disabled[0]?.label).toBe('第一章 你是南慕容?')

    const overridden = await convertTocLabels(source, 'off', [rule({ effectiveEnabled: false })])
    expect(overridden[0]?.label).toBe('第一章 你是南慕容?')

    const contentScoped = await convertTocLabels(source, 'off', [rule({ applyTo: 'content' })])
    expect(contentScoped[0]?.label).toBe('第一章 你是南慕容?')
  })
})

describe('FoliateReader activation-click guard', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  interface GuardReader {
    container: unknown
    readingMode: string
    next: () => Promise<void>
    prev: () => Promise<void>
    on: (type: string, fn: (...args: unknown[]) => void) => void
    handleClickView: (event: Event) => void
    handleRelocate: (detail: unknown) => void
    handleActivationBlur: (blurredDoc: Document, fromFrame: boolean) => void
    handleActivationRefocus: (fromFrame?: boolean) => void
    handleActivationPointerDown: () => void
    handleActivationVisibilityChange: () => void
    watchFrameFocus: (win: Window) => void
    unwatchFrameFocus: (win: Window | null) => void
    awaitingActivationClick: boolean
    startupClickPending: boolean
    lastBlurAt: number
    lastBlurFromFrame: boolean
    activationReturnPending: boolean
    frameFocusWatch: Map<Window, unknown>
  }

  function setup() {
    const reader = new FoliateReader('') as unknown as GuardReader
    reader.container = { getBoundingClientRect: () => ({ left: 0, width: 800 }) }
    reader.readingMode = 'page'
    reader.activationGuardReady = true
    reader.startupClickPending = false
    reader.next = vi.fn(async () => undefined)
    reader.prev = vi.fn(async () => undefined)
    vi.spyOn(console, 'debug').mockImplementation(() => undefined)
    return reader
  }

  const clickView = (x: number) => new CustomEvent('click-view', { detail: { x } })

  // A real OS reactivation leaves a gap well above the 300ms window between
  // blur and the activating click; age the recorded blur instead of faking timers.
  function ageBlur(reader: GuardReader) {
    reader.lastBlurAt = performance.now() - 1000
  }

  it('turns pages on normal clicks', () => {
    const reader = setup()
    reader.handleClickView(clickView(700))
    expect(reader.next).toHaveBeenCalled()
  })

  it('does not swallow startup focus fallout before the reader is ready', () => {
    const reader = setup()
    reader.activationGuardReady = false
    vi.spyOn(document, 'hasFocus').mockReturnValue(false)
    reader.handleActivationBlur(document, false)
    ageBlur(reader)

    reader.handleClickView(clickView(700))

    expect(reader.next).toHaveBeenCalled()
    expect(reader.awaitingActivationClick).toBe(false)
  })

  it('lets the first reader click through after startup focus churn', () => {
    const reader = setup()
    reader.startupClickPending = true
    reader.awaitingActivationClick = true
    ageBlur(reader)

    reader.handleClickView(clickView(700))

    expect(reader.next).toHaveBeenCalled()
    expect(reader.startupClickPending).toBe(false)
    expect(reader.awaitingActivationClick).toBe(false)
  })

  it('lets the first chrome click through after startup focus churn', () => {
    const reader = setup()
    const onToggle = vi.fn()
    reader.on('chromeToggle', onToggle)
    reader.startupClickPending = true
    reader.awaitingActivationClick = true
    ageBlur(reader)

    reader.handleClickView(clickView(400))

    expect(onToggle).toHaveBeenCalledTimes(1)
    expect(reader.startupClickPending).toBe(false)
    expect(reader.awaitingActivationClick).toBe(false)
  })

  it('lets the first click through after an internal section relocation', () => {
    const reader = setup()
    reader.awaitingActivationClick = true
    ageBlur(reader)

    reader.handleRelocate({})
    reader.handleClickView(clickView(700))

    expect(reader.next).toHaveBeenCalledTimes(1)
    expect(reader.awaitingActivationClick).toBe(false)
    expect(reader.lastBlurAt).toBe(0)
  })

  it('releases a top-level blur when Firefox immediately focuses a book frame', () => {
    const reader = setup()
    vi.spyOn(document, 'hasFocus').mockReturnValue(false)

    reader.handleActivationBlur(document, false)
    reader.handleActivationRefocus(true)
    reader.handleClickView(clickView(700))

    expect(reader.awaitingActivationClick).toBe(false)
    expect(reader.lastBlurFromFrame).toBe(false)
    expect(reader.next).toHaveBeenCalledTimes(1)
  })

  it('arms the first real window blur after startup', () => {
    const reader = setup()
    reader.startupClickPending = true
    vi.spyOn(document, 'hasFocus').mockReturnValue(false)

    reader.handleActivationBlur(document, false)

    expect(reader.awaitingActivationClick).toBe(true)
  })

  it('does not let startup relocation suppress the first reactivation', () => {
    const reader = setup()
    reader.startupClickPending = true
    reader.handleRelocate({})
    vi.spyOn(document, 'hasFocus').mockReturnValue(false)

    reader.handleActivationBlur(document, false)

    expect(reader.awaitingActivationClick).toBe(true)
  })

  it('keeps the guard when top-level refocus precedes the frame handoff', () => {
    const reader = setup()
    reader.awaitingActivationClick = true
    reader.lastBlurAt = performance.now() - 1000
    vi.spyOn(document, 'hasFocus').mockReturnValue(false)

    reader.handleActivationRefocus(false)
    reader.handleActivationBlur(document, false)
    reader.handleActivationRefocus(true)

    expect(reader.activationReturnPending).toBe(true)
    expect(reader.awaitingActivationClick).toBe(true)
    reader.handleClickView(clickView(700))
    expect(reader.next).not.toHaveBeenCalled()
  })

  it('swallows the reactivation click after a Firefox-style app leave', () => {
    const reader = setup()
    const onToggle = vi.fn()
    reader.on('chromeToggle', onToggle)
    vi.spyOn(document, 'hasFocus').mockReturnValue(false)
    reader.handleActivationBlur(document, false)
    ageBlur(reader)

    // activating click: no page turn, no chrome toggle
    reader.handleClickView(clickView(700))
    expect(reader.next).not.toHaveBeenCalled()
    expect(onToggle).not.toHaveBeenCalled()

    // only that one click is swallowed; later clicks behave normally
    reader.handleClickView(clickView(400))
    expect(onToggle).toHaveBeenCalledTimes(1)
    reader.handleClickView(clickView(700))
    expect(reader.next).toHaveBeenCalledTimes(1)
  })

  it('arms on refocus when blur never reported focus loss (Chromium)', () => {
    const reader = setup()
    vi.spyOn(document, 'hasFocus').mockReturnValue(true)
    reader.handleActivationBlur(document, false)
    expect(reader.awaitingActivationClick).toBe(false)

    ageBlur(reader)
    reader.handleActivationRefocus()
    expect(reader.awaitingActivationClick).toBe(true)

    reader.handleClickView(clickView(700))
    expect(reader.next).not.toHaveBeenCalled()
  })

  it('lets the click through when the blur is a same-gesture iframe focus steal', () => {
    const reader = setup()
    vi.spyOn(document, 'hasFocus').mockReturnValue(false)
    reader.handleActivationBlur(document, false)
    expect(reader.awaitingActivationClick).toBe(true)

    // blur is younger than the gap window: an in-page click, not a reactivation
    reader.handleClickView(clickView(700))
    expect(reader.next).toHaveBeenCalled()
    expect(reader.awaitingActivationClick).toBe(false)
  })

  it('releases the armed flag when the user clicks parent chrome', () => {
    const reader = setup()
    vi.spyOn(document, 'hasFocus').mockReturnValue(false)
    reader.handleActivationBlur(document, false)
    reader.handleActivationPointerDown()
    expect(reader.awaitingActivationClick).toBe(false)
    expect(reader.lastBlurAt).toBe(0)

    reader.handleClickView(clickView(700))
    expect(reader.next).toHaveBeenCalled()
  })

  it('ignores blur fallout right after a handled click (page-turn focus shuffle)', () => {
    const reader = setup()
    reader.handleClickView(clickView(700))
    expect(reader.next).toHaveBeenCalledTimes(1)

    vi.spyOn(document, 'hasFocus').mockReturnValue(false)
    reader.handleActivationBlur(document, false)
    expect(reader.awaitingActivationClick).toBe(false)
    expect(reader.lastBlurAt).toBe(0)

    reader.handleClickView(clickView(700))
    expect(reader.next).toHaveBeenCalledTimes(2)
  })

  it('keeps the arm through a back-to-back focus but voids the blur stamp (Firefox deactivate)', () => {
    const reader = setup()
    vi.spyOn(document, 'hasFocus').mockReturnValue(false)
    reader.handleActivationBlur(document, false)
    expect(reader.awaitingActivationClick).toBe(true)

    // Firefox fires a spurious frame focus 0ms after the real leave blur —
    // it may not disarm the guard that the blur legitimately armed
    reader.handleActivationRefocus()
    expect(reader.awaitingActivationClick).toBe(true)
    expect(reader.lastBlurAt).toBe(0)

    // with no live stamp the arm always outlives the gap window: swallowed
    reader.handleClickView(clickView(700))
    expect(reader.next).not.toHaveBeenCalled()

    // and the very next click turns again
    reader.handleClickView(clickView(700))
    expect(reader.next).toHaveBeenCalled()
  })

  it('never arms from a frame blur while the top document keeps focus', () => {
    const reader = setup()
    vi.spyOn(document, 'hasFocus').mockReturnValue(true)
    reader.handleActivationBlur(document, true)
    expect(reader.awaitingActivationClick).toBe(false)
    // the blur timestamp still survives for the Chromium return-focus path
    expect(reader.lastBlurAt).toBeGreaterThan(0)
  })

  it('watches section windows without arming from normal iframe refocus', () => {
    const reader = setup()
    const iframe = document.createElement('iframe')
    document.body.append(iframe)
    const frameWin = iframe.contentWindow
    if (!frameWin) throw new Error('jsdom frame window missing')

    // the top window is already covered by the mount listeners
    reader.watchFrameFocus(window)
    expect(reader.frameFocusWatch.size).toBe(0)

    reader.watchFrameFocus(frameWin)
    reader.watchFrameFocus(frameWin)
    expect(reader.frameFocusWatch.size).toBe(1)

    vi.spyOn(document, 'hasFocus').mockReturnValue(false)
    frameWin.dispatchEvent(new Event('blur'))
    expect(reader.awaitingActivationClick).toBe(true)

    reader.awaitingActivationClick = false
    ageBlur(reader)
    frameWin.dispatchEvent(new Event('focus'))
    expect(reader.awaitingActivationClick).toBe(false)

    reader.handleActivationRefocus()
    expect(reader.awaitingActivationClick).toBe(true)

    reader.unwatchFrameFocus(frameWin)
    expect(reader.frameFocusWatch.size).toBe(0)
    reader.awaitingActivationClick = false
    frameWin.dispatchEvent(new Event('blur'))
    expect(reader.awaitingActivationClick).toBe(false)
  })

  it('disarms the guard when the tab becomes visible again (tab switch-back)', () => {
    const reader = setup()
    vi.spyOn(document, 'hasFocus').mockReturnValue(false)
    // Chromium's tab-hide blur arms the guard and the tab-return focus pair
    // keeps it armed — but that switch never cost the window OS focus, so the
    // click that lands on the page after re-visibility is real intent
    reader.handleActivationBlur(document, false)
    ageBlur(reader)
    reader.handleActivationRefocus()
    expect(reader.awaitingActivationClick).toBe(true)

    reader.handleActivationVisibilityChange()
    expect(reader.awaitingActivationClick).toBe(false)
    expect(reader.lastBlurAt).toBe(0)

    reader.handleClickView(clickView(700))
    expect(reader.next).toHaveBeenCalledTimes(1)
  })

  it('keeps the arm when the tab goes hidden', () => {
    const reader = setup()
    Object.defineProperty(document, 'hidden', { configurable: true, get: () => true })
    try {
      reader.awaitingActivationClick = true
      reader.lastBlurAt = performance.now() - 1000

      reader.handleActivationVisibilityChange()

      expect(reader.awaitingActivationClick).toBe(true)
      expect(reader.lastBlurAt).toBeGreaterThan(0)
    } finally {
      delete (document as { hidden?: unknown }).hidden
    }
  })
})

describe('parseCache reuse across destroy and re-entry', () => {
  afterEach(() => {
    resetSessionScope()
    delete (window as any).FoliateReader
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('reuses parsed EPUB and in-memory chapter cache after destroy, and evicts on revision change', async () => {
    vi.stubGlobal('ResizeObserver', class {
      observe() {}
      unobserve() {}
      disconnect() {}
    })
    setSessionAccount('user-a')
    const url = '/api/v1/books/b1/file?reader=1&revisionId=rev-1&v=1'
    const manifest = {
      formatVersion: 1,
      bookId: 'b1',
      revisionId: 'rev-1',
      contentHash: 'hash',
      size: 100,
      entryCount: 2,
      entries: [
        { path: 'OEBPS/text/ch1.xhtml', size: 28, compressedSize: 14, compression: 'deflate', mediaType: 'application/xhtml+xml' },
        { path: 'META-INF/container.xml', size: 12, compressedSize: 10, compression: 'store', mediaType: 'application/xml' },
      ],
      spine: [{ path: 'OEBPS/text/ch1.xhtml', mediaType: 'application/xhtml+xml', linear: true }],
      startupFiles: [{ path: 'META-INF/container.xml', text: '<container/>' }],
      opfPath: 'OEBPS/content.opf',
      navPath: null,
      ncxPath: null,
      generated: false,
    }
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const target = String(input)
      if (target.includes('/reader/manifest')) {
        return new Response(JSON.stringify({ data: manifest }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (target.includes('/reader/entry')) {
        return new Response('<html><body>Cached chapter</body></html>', { status: 200, headers: { 'Content-Type': 'application/xhtml+xml; charset=utf-8' } })
      }
      return new Response(null, { status: 404 })
    })
    vi.stubGlobal('fetch', fetchMock)

    let epubInitCount = 0
    const createdBooks: any[] = []
    ;(window as any).FoliateReader = {
      EPUB: class {
        private opts: any
        constructor(opts: any) { this.opts = opts }
        async init() {
          epubInitCount += 1
          const book = {
            toc: [{ label: 'Chapter 1', href: 'OEBPS/text/ch1.xhtml' }],
            sections: [{ id: 'OEBPS/text/ch1.xhtml', linear: 'yes' }],
            loadText: this.opts.loadText,
            transformTarget: new EventTarget(),
            rendition: { layout: 'reflowable' },
          }
          createdBooks.push(book)
          return book
        }
      },
    }

    const sectionDoc = document.implementation.createHTMLDocument('ch1')
    const appStyle = sectionDoc.createElement('style')
    appStyle.textContent = ':root { --bd-app-style: 1; }'
    sectionDoc.head.appendChild(appStyle)

    const origCreateElement = document.createElement.bind(document)
    vi.spyOn(document, 'createElement').mockImplementation(((tag: string, options?: ElementCreationOptions) => {
      const el = origCreateElement(tag, options) as any
      if (tag === 'foliate-view') {
        const rendererEl = origCreateElement('div') as any
        rendererEl.goTo = vi.fn(async () => {
          el.dispatchEvent(new CustomEvent('relocate', { detail: { section: { current: 0, total: 1 }, fraction: 0, cfi: 'epubcfi(/6/2!/4/2:0)' } }))
        })
        rendererEl.setStyles = vi.fn()
        rendererEl.getContents = vi.fn(() => [{ index: 0, doc: sectionDoc }])
        el.renderer = rendererEl
        el.open = vi.fn().mockResolvedValue(undefined)
        el.close = vi.fn()
        el.goTo = vi.fn().mockResolvedValue(undefined)
        el.goToFraction = vi.fn().mockResolvedValue(undefined)
      }
      return el
    }) as typeof document.createElement)

    const host1 = document.createElement('div')
    const first = new FoliateReader(url, 'b1', 100, 'epub')
    await first.mount(host1)
    expect((host1.querySelector('foliate-view') as any).renderer.hasAttribute('page-artwork')).toBe(true)
    await expect(createdBooks[0].loadText('OEBPS/text/ch1.xhtml')).resolves.toContain('Cached chapter')
    expect(epubInitCount).toBe(1)
    expect(fetchMock.mock.calls.filter(([req]) => String(req).includes('/reader/manifest'))).toHaveLength(1)
    expect(fetchMock.mock.calls.filter(([req]) => String(req).includes('/reader/entry'))).toHaveLength(1)

    first.destroy()

    // Re-entering the same book immediately must hit parseCache and in-memory textMemory.
    const host2 = document.createElement('div')
    const second = new FoliateReader(url, 'b1', 100, 'epub')
    await second.mount(host2)
    await expect(createdBooks[0].loadText('OEBPS/text/ch1.xhtml')).resolves.toContain('Cached chapter')
    expect(epubInitCount).toBe(1)
    expect(fetchMock.mock.calls.filter(([req]) => String(req).includes('/reader/manifest'))).toHaveLength(1)
    expect(fetchMock.mock.calls.filter(([req]) => String(req).includes('/reader/entry'))).toHaveLength(1)

    // When a session signals a revision change, destroying the view must evict the stale parse.
    ;(second as any).contentSession.revisionChanged = true
    second.destroy()

    const host3 = document.createElement('div')
    const third = new FoliateReader(url, 'b1', 100, 'epub')
    await third.mount(host3)
    expect(epubInitCount).toBe(2)
    expect(fetchMock.mock.calls.filter(([req]) => String(req).includes('/reader/manifest'))).toHaveLength(2)
    third.destroy()
    expect(getSessionEpoch()).toBeGreaterThan(0)
  })
})
