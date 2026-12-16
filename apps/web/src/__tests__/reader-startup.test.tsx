import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { useReaderRenderer } from '@/features/reader/hooks/useReaderRenderer'
import { preloadReaderFont, waitForReaderFonts } from '@/features/reader/lib/reader-font-ready'
import { FoliateReader, openZipFromWholeFile } from '@/features/reader/renderers/FoliateReader'
import { useUiStore } from '@/stores/ui.store'
import { getAuthSessionRevision } from '@/stores/auth.store'

afterEach(() => { vi.unstubAllGlobals(); vi.useRealTimers() })

describe('whole EPUB download', () => {
  it('keeps its timeout active until the response body finishes', async () => {
    vi.useFakeTimers()
    let aborted = false
    vi.stubGlobal('fetch', vi.fn(async (_url, options) => ({
      ok: true,
      headers: new Headers(),
      blob: () => new Promise((_resolve, reject) => options.signal.addEventListener('abort', () => {
        aborted = true
        reject(new Error('body timeout'))
      })),
    })))
    const download = openZipFromWholeFile('/book', {})
    const assertion = expect(download).rejects.toThrow('body timeout')
    await vi.advanceTimersByTimeAsync(60000)
    await assertion
    expect(aborted).toBe(true)
  })

  it('rejects an incomplete body before trying to parse its ZIP', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response('short', { headers: { 'Content-Length': '10' } })))
    await expect(openZipFromWholeFile('/book', {})).rejects.toThrow('Incomplete EPUB response')
  })
})

describe('chapter font readiness', () => {
  it('loads visible glyphs without waiting for a style import event', async () => {
    Object.defineProperty(document, 'fonts', { configurable: true, value: { load: vi.fn().mockResolvedValue([]) } })
    vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => { callback(0); return 1 })
    const style = document.createElement('style')
    style.textContent = '@import url("https://example.com/fonts.css");'
    style.dataset.bdReaderFonts = ''
    style.dataset.loadState = 'loading'
    document.head.appendChild(style)
    try {
      await expect(waitForReaderFonts(document, new AbortController().signal)).resolves.toBe(true)
      expect(document.fonts.load).toHaveBeenCalled()
    } finally {
      style.remove()
      Reflect.deleteProperty(document, 'fonts')
    }
  })

  it('falls back when visible glyph loading times out', async () => {
    vi.useFakeTimers()
    Object.defineProperty(document, 'fonts', { configurable: true, value: { load: vi.fn(() => new Promise(() => {})) } })
    vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => { callback(0); return 1 })
    const wait = waitForReaderFonts(document, new AbortController().signal)
    await vi.advanceTimersByTimeAsync(8000)
    expect(await wait).toBe(false)
    Reflect.deleteProperty(document, 'fonts')
  })

  it('waits for visible glyphs even while unrelated chapter fonts remain pending', async () => {
    Object.defineProperty(document, 'fonts', { configurable: true, value: { ready: new Promise(() => {}), load: vi.fn().mockResolvedValue([]) } })
    vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => { callback(0); return 1 })
    expect(await waitForReaderFonts(document, new AbortController().signal)).toBe(true)
    Reflect.deleteProperty(document, 'fonts')
  })

  it('does not wait again for imports belonging to the book stylesheet', async () => {
    Object.defineProperty(document, 'fonts', { configurable: true, value: { load: vi.fn().mockResolvedValue([]) } })
    vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => { callback(0); return 1 })
    const style = document.createElement('style')
    style.textContent = '@import url("https://example.com/book.css");'
    document.head.appendChild(style)
    try {
      expect(await waitForReaderFonts(document, new AbortController().signal)).toBe(true)
    } finally {
      style.remove()
      Reflect.deleteProperty(document, 'fonts')
    }
  })

  it('bounds an unavailable font instead of keeping the reader hidden forever', async () => {
    vi.useFakeTimers()
    Object.defineProperty(document, 'fonts', { configurable: true, value: { load: vi.fn(() => new Promise(() => {})) } })
    vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => { callback(0); return 1 })
    const wait = waitForReaderFonts(document, new AbortController().signal)
    await vi.advanceTimersByTimeAsync(8000)
    expect(await wait).toBe(false)
    Reflect.deleteProperty(document, 'fonts')
  })

  it('honors a longer caller-supplied timeout for local font decoding', async () => {
    vi.useFakeTimers()
    let resolveFont!: () => void
    const load = vi.fn(() => new Promise<void>((resolve) => { resolveFont = resolve }))
    Object.defineProperty(document, 'fonts', { configurable: true, value: { load } })
    vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => { callback(0); return 1 })
    const done = vi.fn()
    const wait = waitForReaderFonts(document, new AbortController().signal, undefined, 1500).then(done)
    await vi.advanceTimersByTimeAsync(500)
    expect(done).not.toHaveBeenCalled()
    resolveFont()
    await wait
    expect(done).toHaveBeenCalledWith(true)
    Reflect.deleteProperty(document, 'fonts')
  })

  it('waits for the selected glyphs rather than only stylesheet readiness', async () => {
    let resolveFont!: () => void
    const load = vi.fn(() => new Promise<void>((resolve) => { resolveFont = resolve }))
    Object.defineProperty(document, 'fonts', { configurable: true, value: { ready: Promise.resolve(), load } })
    vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => { callback(0); return 1 })
    const done = vi.fn()
    const wait = waitForReaderFonts(document, new AbortController().signal).then(done)
    await waitFor(() => expect(load).toHaveBeenCalled())
    expect(done).not.toHaveBeenCalled()
    resolveFont()
    await wait
    expect(done).toHaveBeenCalledWith(true)
    Reflect.deleteProperty(document, 'fonts')
  })

  it('releases a destroyed reader even if its fonts never finish', async () => {
    Object.defineProperty(document, 'fonts', { configurable: true, value: { ready: new Promise(() => {}), load: vi.fn() } })
    vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => { callback(0); return 1 })
    const controller = new AbortController()
    const wait = waitForReaderFonts(document, controller.signal)
    controller.abort()
    expect(await wait).toBe(false)
    Reflect.deleteProperty(document, 'fonts')
  })

  it('preloads an incoming font stack before committing a runtime font switch', async () => {
    const doc = document.implementation.createHTMLDocument('chapter')
    const p = doc.createElement('p')
    p.textContent = '春眠不觉晓'
    doc.body.appendChild(p)
    const appStyle = doc.createElement('style')
    appStyle.textContent = 'html { --bd-app-style: 1; }'
    doc.head.appendChild(appStyle)

    const resolvers: Array<() => void> = []
    const load = vi.fn(() => new Promise<void>((resolve) => { resolvers.push(resolve) }))
    Object.defineProperty(doc, 'fonts', { configurable: true, value: { load } })
    vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => { callback(0); return 1 })

    const setStyles = vi.fn()
    const reader = new FoliateReader({ url: '/book', format: 'txt', bookId: 'b1' })
    const internal = reader as unknown as {
      view: { isFixedLayout: boolean; removeEventListener: () => void; renderer: { setStyles: typeof setStyles; getContents: () => Array<{ index: number; doc: Document }> } }
      currentSectionIndex: number
      fontStyles: Map<Document, HTMLStyleElement>
    }
    internal.currentSectionIndex = 0
    internal.view = {
      isFixedLayout: false,
      removeEventListener: vi.fn(),
      renderer: {
        setStyles,
        getContents: () => [{ index: 0, doc }],
      },
    }

    // Initial system font applies synchronously
    reader.applyFont({
      fontFamily: 'sans-serif',
      fontStack: '"PingFang SC", sans-serif',
      fontCss: '',
      size: 18,
      lineHeight: 1.6,
      fontWeight: 400,
      overrideBookFont: true,
    })
    expect(setStyles).toHaveBeenCalledTimes(1)

    // Switching to a local font injects a preload <style> without swapping font-family yet
    const notoCss = '@font-face { font-family: "bd-font-offline-noto"; src: url("blob:noto") format("opentype"); font-display: swap; }'
    reader.applyFont({
      fontFamily: 'noto-serif-sc',
      fontStack: '"bd-font-offline-noto", serif',
      fontCss: notoCss,
      size: 18,
      lineHeight: 1.6,
      fontWeight: 400,
      overrideBookFont: true,
    })
    expect(setStyles).toHaveBeenCalledTimes(1)
    await waitFor(() => expect(load).toHaveBeenCalledWith('400 18px "bd-font-offline-noto", serif', '春眠不觉晓'))
    const preloadedStyle = doc.head.querySelector('style[data-bd-reader-fonts]')
    expect(preloadedStyle?.textContent).toBe(notoCss)

    // Resolving doc.fonts.load commits the swap and promotes the exact same <style> node
    resolvers[0]!()
    await waitFor(() => expect(setStyles).toHaveBeenCalledTimes(2))
    expect(setStyles.mock.calls[1]![0]).toContain('"bd-font-offline-noto"')
    expect(internal.fontStyles.get(doc)).toBe(preloadedStyle)
    expect(doc.head.querySelectorAll('style[data-bd-reader-fonts]')).toHaveLength(1)

    // Rapidly switching A -> B cancels A and only commits B
    const kaiCss = '@font-face { font-family: "bd-font-offline-kai"; src: url("blob:kai") format("truetype"); font-display: swap; }'
    const zhuqueCss = '@font-face { font-family: "bd-font-offline-zhuque"; src: url("blob:zhuque") format("truetype"); font-display: swap; }'
    reader.applyFont({
      fontFamily: 'lxgw-wenkai',
      fontStack: '"bd-font-offline-kai", serif',
      fontCss: kaiCss,
      size: 18,
      lineHeight: 1.6,
      fontWeight: 400,
      overrideBookFont: true,
    })
    await waitFor(() => expect(resolvers).toHaveLength(2))
    reader.applyFont({
      fontFamily: 'zhuque-fangsong',
      fontStack: '"bd-font-offline-zhuque", serif',
      fontCss: zhuqueCss,
      size: 18,
      lineHeight: 1.6,
      fontWeight: 400,
      overrideBookFont: true,
    })
    await waitFor(() => expect(resolvers).toHaveLength(3))
    resolvers[1]!()
    await Promise.resolve()
    expect(setStyles).toHaveBeenCalledTimes(2)
    resolvers[2]!()
    await waitFor(() => expect(setStyles).toHaveBeenCalledTimes(3))
    expect(setStyles.mock.calls[2]![0]).toContain('"bd-font-offline-zhuque"')
    expect(doc.head.querySelectorAll('style[data-bd-reader-fonts]')).toHaveLength(1)
    reader.destroy()
  })

  it('aborts preloadReaderFont promptly when cancelled', async () => {
    Object.defineProperty(document, 'fonts', { configurable: true, value: { load: vi.fn(() => new Promise(() => {})) } })
    vi.stubGlobal('requestAnimationFrame', (callback: FrameRequestCallback) => { callback(0); return 1 })
    const controller = new AbortController()
    const pending = preloadReaderFont(document, { stack: '"bd-font-test", serif', size: 18, weight: 400 }, controller.signal)
    controller.abort()
    await expect(pending).resolves.toBe(false)
    Reflect.deleteProperty(document, 'fonts')
  })
})

describe('reader mount preparation', () => {
  it('keeps the current chapter when toggling clean reading after leaving the saved position', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    client.setQueryData(['fonts'], { data: [] })
    const baseline = useUiStore.getState()
    useUiStore.setState({ cleanReading: false })
    const positions = new WeakMap<FoliateReader, { cfi: string | null; fraction: number | null }>()
    const instances: FoliateReader[] = []
    const mount = vi.spyOn(FoliateReader.prototype, 'mount').mockImplementation(async function (this: FoliateReader, _container, target, fraction, onReady) {
      instances.push(this)
      positions.set(this, { cfi: target ?? null, fraction: fraction ?? null })
      onReady?.()
    })
    const display = vi.spyOn(FoliateReader.prototype, 'display').mockImplementation(async function (this: FoliateReader, target) {
      positions.set(this, { cfi: target ?? null, fraction: null })
      return true
    })
    const position = vi.spyOn(FoliateReader.prototype, 'getCurrentPosition').mockImplementation(function (this: FoliateReader) {
      return positions.get(this) ?? { cfi: null, fraction: null }
    })
    const destroy = vi.spyOn(FoliateReader.prototype, 'destroy').mockImplementation(() => {})
    function Harness({ bookId = 'book-a' }: { bookId?: string }) {
      const { containerRef } = useReaderRenderer({
        url: `/books/${bookId}/file`, bookId, format: 'epub', initialCfi: 'chapter:251:0.4', initialFraction: 0.5,
      })
      return <div ref={containerRef} />
    }
    const view = render(<QueryClientProvider client={client}><Harness /></QueryClientProvider>)
    try {
      await waitFor(() => expect(mount).toHaveBeenCalledOnce())
      const currentPosition = { cfi: 'chapter:252:0.2', fraction: 0.51 }
      positions.set(instances[0], currentPosition)

      act(() => { useUiStore.setState({ cleanReading: true }) })
      await waitFor(() => expect(mount).toHaveBeenCalledTimes(2))
      expect(mount.mock.calls[1].slice(1, 3)).toEqual([currentPosition.cfi, currentPosition.fraction])
      expect(positions.get(instances[1])).toEqual(currentPosition)
      expect(display).not.toHaveBeenCalled()

      act(() => { useUiStore.setState({ cleanReading: false }) })
      await waitFor(() => expect(mount).toHaveBeenCalledTimes(3))
      expect(positions.get(instances[2])).toEqual(currentPosition)
      expect(display).not.toHaveBeenCalled()

      view.rerender(<QueryClientProvider client={client}><Harness bookId="book-b" /></QueryClientProvider>)
      await waitFor(() => expect(mount).toHaveBeenCalledTimes(4))
      expect(mount.mock.calls[3].slice(1, 3)).toEqual(['chapter:251:0.4', 0.5])
    } finally {
      view.unmount()
      client.clear()
      mount.mockRestore(); display.mockRestore(); position.mockRestore(); destroy.mockRestore()
      useUiStore.setState(baseline)
    }
  })

  it('does not mount a chapter before account settings and the font catalog are ready', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    vi.stubGlobal('fetch', vi.fn(() => new Promise(() => {})))
    const baseline = useUiStore.getState()
    useUiStore.setState({ fontSize: 29 })
    const { FoliateReader } = await import('@/features/reader/renderers/FoliateReader')
    const events: unknown[] = []
    const apply = vi.spyOn(FoliateReader.prototype, 'applyFont').mockImplementation((font) => { events.push(font.size) })
    const mount = vi.spyOn(FoliateReader.prototype, 'mount').mockImplementation(async () => { events.push('mount') })
    const destroy = vi.spyOn(FoliateReader.prototype, 'destroy').mockImplementation(() => {})
    function Harness({ url, ready }: { url: string; ready: boolean }) {
      const { containerRef } = useReaderRenderer({ url, ready, initialCfi: '' })
      return <div ref={containerRef} />
    }
    const view = render(<QueryClientProvider client={client}><Harness url="" ready={false} /></QueryClientProvider>)
    view.rerender(<QueryClientProvider client={client}><Harness url="/book" ready={false} /></QueryClientProvider>)
    expect(mount).not.toHaveBeenCalled()
    // The font catalog is account-scoped now: the key carries the account and
    // the session revision, so a switch cannot leak one account's fonts.
    act(() => { client.setQueryData(['fonts', null, getAuthSessionRevision()], { data: [] }) })
    expect(mount).not.toHaveBeenCalled()
    view.rerender(<QueryClientProvider client={client}><Harness url="/book" ready /></QueryClientProvider>)
    await waitFor(() => expect(mount).toHaveBeenCalledOnce())
    expect(events.indexOf(29)).toBeLessThan(events.indexOf('mount'))
    view.rerender(<QueryClientProvider client={client}><Harness url="/book" ready={false} /></QueryClientProvider>)
    expect(mount).toHaveBeenCalledOnce()
    view.unmount()
    client.clear()
    apply.mockRestore(); mount.mockRestore(); destroy.mockRestore()
    useUiStore.setState(baseline)
  })

  it('keeps the live renderer mounted when bookProvider returns a new wrapper for the same cacheIdentity', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const { FoliateReader } = await import('@/features/reader/renderers/FoliateReader')
    const mount = vi.spyOn(FoliateReader.prototype, 'mount').mockImplementation(async () => {})
    const destroy = vi.spyOn(FoliateReader.prototype, 'destroy').mockImplementation(() => {})
    const makeProvider = () => ({ cacheIdentity: 'local:book-1:rev-1', open: vi.fn() })
    function Harness({ provider }: { provider: ReturnType<typeof makeProvider> }) {
      const { containerRef } = useReaderRenderer({
        url: 'local:book-1:rev-1',
        bookId: 'book-1',
        bookProvider: provider,
        resolvedFonts: [],
        initialCfi: '',
      })
      return <div ref={containerRef} />
    }
    const view = render(<QueryClientProvider client={client}><Harness provider={makeProvider()} /></QueryClientProvider>)
    try {
      await waitFor(() => expect(mount).toHaveBeenCalledOnce())
      view.rerender(<QueryClientProvider client={client}><Harness provider={makeProvider()} /></QueryClientProvider>)
      expect(mount).toHaveBeenCalledOnce()
      expect(destroy).not.toHaveBeenCalled()
    } finally {
      view.unmount()
      client.clear()
      mount.mockRestore(); destroy.mockRestore()
    }
  })
})
