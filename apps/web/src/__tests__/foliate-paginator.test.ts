import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'

import { beforeAll, describe, expect, it, vi } from 'vitest'

const paginatorSource = readFileSync(resolve(process.cwd(), 'public/foliate-js/paginator.js'), 'utf8')

class ResizeObserverStub {
  observe() {}
  unobserve() {}
  disconnect() {}
}

describe('foliate paginator renderer contract', () => {
  let Paginator: typeof import('../../public/foliate-js/paginator.js').Paginator
  let getDocumentBackground: typeof import('../../public/foliate-js/paginator.js').getDocumentBackground
  let continuousScrollTrimBefore: typeof import('../../public/foliate-js/paginator.js').continuousScrollTrimBefore
  let scrolledViewportFloor: typeof import('../../public/foliate-js/paginator.js').scrolledViewportFloor
  let snapWheelStep: typeof import('../../public/foliate-js/paginator.js').snapWheelStep
  let resolvePaginatedColumnCount: typeof import('../../public/foliate-js/paginator.js').resolvePaginatedColumnCount
  let resolveNativeHorizontalLayout: typeof import('../../public/foliate-js/paginator.js').resolveNativeHorizontalLayout
  let getVisibleRange: typeof import('../../public/foliate-js/paginator.js').getVisibleRange
  let paintBookBackground: typeof import('../../public/foliate-js/paginator.js').paintBookBackground
  let syncDocumentBackgroundForFlow: typeof import('../../public/foliate-js/paginator.js').syncDocumentBackgroundForFlow

  beforeAll(async () => {
    vi.stubGlobal('ResizeObserver', ResizeObserverStub)
    ;({ Paginator, getDocumentBackground, continuousScrollTrimBefore, scrolledViewportFloor, snapWheelStep, resolvePaginatedColumnCount, resolveNativeHorizontalLayout, getVisibleRange, paintBookBackground, syncDocumentBackgroundForFlow } = await import('../../public/foliate-js/paginator.js'))
  })

  it('keeps the active viewport for matching, visible, or overtaken sync positions', async () => {
    const { View } = await import('../../public/foliate-js/view.js')
    const view = new View()
    const currentCfi = 'epubcfi(/6/2!/4/2)'
    const visibleCfi = 'epubcfi(/6/4!/4/2)'
    const offscreenCfi = 'epubcfi(/6/6!/4/2)'
    view.lastLocation = { cfi: currentCfi }
    const isAnchorVisible = vi.fn(({ index }: { index: number }) => index === 1)
    Object.assign(view, {
      renderer: { scrollTop: 0, isAnchorVisible },
      resolveNavigation: (cfi: string) => ({ index: cfi === visibleCfi ? 1 : 2 }),
    })
    const requestedAt = Date.now() - 10
    view.markViewportActivity()
    view.startViewportActivityTracking()

    expect(view.keepsSyncedPosition(currentCfi, requestedAt)).toBe(true)
    expect(isAnchorVisible).not.toHaveBeenCalled()
    expect(view.keepsSyncedPosition(visibleCfi, requestedAt)).toBe(true)
    expect(view.keepsSyncedPosition(offscreenCfi, requestedAt)).toBe(false)
    view.markViewportActivity()
    expect(view.keepsSyncedPosition(offscreenCfi, requestedAt)).toBe(true)
    expect(view.keepsSyncedPosition('', requestedAt)).toBe(true)
  })

  it('supports preload and continuous-scroll controls', () => {
    expect(Paginator.observedAttributes).toEqual(expect.arrayContaining([
      'no-preload',
      'no-background',
      'no-continuous-scroll',
    ]))

    const renderer = document.createElement('foliate-paginator') as InstanceType<typeof Paginator>
    renderer.setAttribute('flow', 'scrolled')
    renderer.setAttribute('no-preload', '')
    renderer.setAttribute('no-background', '')
    renderer.setAttribute('no-continuous-scroll', '')

    expect(renderer.noPreload).toBe(true)
    expect(renderer.noBackground).toBe(true)
    expect(renderer.noContinuousScroll).toBe(true)
    expect(renderer.primaryIndex).toBe(-1)
  })

  it('applies every iPhone margin step and caps older settings at the available width', () => {
    for (let margin = 0; margin <= 44; margin += 4) {
      expect(resolveNativeHorizontalLayout(390, Infinity, 0, 0, margin, 44))
        .toEqual({ left: 6 + margin, right: 6 + margin, limit: 44 })
    }

    expect(resolveNativeHorizontalLayout(375, Infinity, 0, 0, 64, 44))
      .toEqual({ left: 42, right: 42, limit: 36 })
  })

  it('respects landscape insets and makes iPad margins additive to the centered page width', () => {
    expect(resolveNativeHorizontalLayout(844, Infinity, 47, 21, 0, 44))
      .toEqual({ left: 47, right: 21, limit: 44 })
    expect(resolveNativeHorizontalLayout(900, 650, 0, 0, 120, 120))
      .toEqual({ left: 245, right: 245, limit: 120 })
    expect(resolveNativeHorizontalLayout(400, Infinity, 0, 0, 120, 120))
      .toEqual({ left: 54, right: 54, limit: 48 })
  })

  it('refreshes the viewport-position anchor before switching reading modes', () => {
    const source = Paginator.prototype.setAttribute.toString()
    const captureAt = source.indexOf('#flushVisibleState')
    const attributeChangeAt = source.indexOf('super.setAttribute(name, value)')
    const renderSource = Paginator.prototype.render.toString()

    expect(source).toContain('name === "flow"')
    expect(source).toContain('this.#views.size > 0')
    expect(captureAt).toBeGreaterThan(-1)
    expect(captureAt).toBeLessThan(attributeChangeAt)
    expect(renderSource).toMatch(/this\.scrolled && previousLayout\?\.flow === ["']scrolled["']/)
    expect(renderSource).toContain('preserveScrollPosition ? this.#anchorScrollOffset() : null')
    expect(renderSource).toContain('flow-switch')
  })

  it('captures the reading position before updating section styles', () => {
    const source = Paginator.prototype.updateSectionStyles.toString()
    expect(source).toMatch(/#flushVisibleState\(\)[\s\S]*#anchorScrollOffset\(\)[\s\S]*update\(\)[\s\S]*this\.render\(position\)/)
    expect(Paginator.prototype.render.toString()).toContain('styleChangePosition.offset')
  })

  it('keeps the captured text anchor when a flow switch settles', () => {
    expect(paginatorSource).toContain("reason !== 'flow-switch'")
  })

  it('does not let the paginated scroll event replace a just-restored anchor', () => {
    expect(paginatorSource).toMatch(/if \(this\.#justAnchored\) \{[\s\S]*Math\.abs\(this\.containerPosition - this\.#justAnchoredPosition\) < 1[\s\S]*this\.#afterScroll\(this\.scrolled \? 'scroll' : 'container-scroll'\)/)
    expect(paginatorSource).toContain('this.#justAnchoredPosition = this.containerPosition')
  })

  it('updates the precise anchor after explicit page turns and snaps', () => {
    expect(paginatorSource).toMatch(/if \(!this\.scrolled && \(reason === ['"]snap['"] \|\| reason === ['"]page['"]\)\) \{[\s\S]*#flushVisibleState\(\)[\s\S]*#justAnchoredPosition = this\.containerPosition/)
  })

  it('keeps the original position through intermediate flow-switch renders and relocations', () => {
    const source = Paginator.prototype.render.toString()

    expect(source).toMatch(/if \(flowSwitch && [^\n]*#flowSwitchFrame == null\)/)
    expect(source).toMatch(/requestAnimationFrame\(\(\) => \{\s*this\.#flowSwitchFrame = null;?\s*this\.#scrollToAnchor\(this\.#anchor, ["']flow-switch["']\)/)
    expect(paginatorSource).toMatch(/#flushVisibleState\(\) \{\s*if \(this\.#positioningSection \|\| this\.#flowSwitchFrame != null\) return/)
    expect(paginatorSource).toMatch(/#afterScroll\(reason\) \{\s*if \(this\.#flowSwitchFrame != null\) return/)
  })


  it('keeps both reading flows on the full-width scroll surface', () => {
    const renderer = document.createElement('foliate-paginator') as InstanceType<typeof Paginator>
    const shadowText = renderer.shadowRoot?.textContent ?? ''

    expect(shadowText).toMatch(/#container\s*\{[\s\S]*grid-column:\s*1 \/ -1[\s\S]*grid-row:\s*2/)
    expect(shadowText).toMatch(/:host\(\[flow="scrolled"\]\) #container\s*\{[\s\S]*grid-column:\s*1 \/ -1[\s\S]*grid-row:\s*2/)
    expect(shadowText).toMatch(/#background\s*\{[\s\S]*grid-column:\s*1 \/ -1[\s\S]*grid-row:\s*2/)
    expect(shadowText).toMatch(/:is\(#header, #footer\)\s*\{[\s\S]*grid-column:\s*1 \/ -1/)
    expect(shadowText).toMatch(/#header\s*\{[\s\S]*grid-row:\s*1/)
    expect(shadowText).toMatch(/#footer\s*\{[\s\S]*grid-row:\s*3/)
    expect(shadowText).toContain('grid-template-columns: minmax(0, 1fr) minmax(0, 1.8fr) minmax(0, 1fr);')
    expect(shadowText).toMatch(/:host\(\[show-header\]:not\(\[flow="scrolled"\]\)\) #top\s*\{[\s\S]*grid-template-rows:\s*calc\(var\(--_safe-top\)[\s\S]*minmax\(0, 1fr\)[\s\S]*calc\(var\(--_safe-bottom\)/)
    expect(shadowText).toContain(':host([show-footer]:not([show-header]):not([flow="scrolled"])) #top')
    expect(shadowText).not.toContain('calc(var(--_max-inline-size) * var(--_max-column-count-spread))')
  })

  it('floats scroll marginals without covering empty slots and sizes page rails from configured fields', () => {
    const renderer = document.createElement('foliate-paginator') as InstanceType<typeof Paginator>
    const top = renderer.shadowRoot?.querySelector('#top') as HTMLElement

    renderer.setMarginals({
      header: ['', 'A title', ''],
      footer: ['', '', ''],
      fontSize: 24,
      configuredHeader: [false, true, false],
      configuredFooter: [false, false, false],
    })

    expect(top.hasAttribute('data-header-active')).toBe(true)
    expect(top.hasAttribute('data-footer-active')).toBe(false)
    expect(top.style.getPropertyValue('--_marginal-band')).toBe('40px')
    renderer.setMarginals({ header: ['', '', ''], configuredHeader: [false, false, false] })
    expect(top.hasAttribute('data-header-active')).toBe(false)
    expect(top.style.getPropertyValue('--_marginal-band')).toBe('40px')
    expect(renderer.shadowRoot?.textContent).toContain('grid-template-rows: 0 minmax(0, 1fr) 0;')
    expect(renderer.shadowRoot?.textContent).toContain('> * > *:empty')
    expect(renderer.shadowRoot?.textContent).toContain('padding-top: max(var(--_margin-top), calc(var(--_header-band, 0px) + var(--_safe-top)))')
    expect(renderer.shadowRoot?.textContent).toContain('data-page-fullscreen')
    expect(renderer.shadowRoot?.textContent).not.toContain('padding-inline-start: max(var(--_margin-top)')
  })

  it('assigns each marginal rail its configured slots even when their text is unavailable', () => {
    const renderer = document.createElement('foliate-paginator') as InstanceType<typeof Paginator>
    const header = renderer.shadowRoot?.querySelector('#header') as HTMLElement
    const footer = renderer.shadowRoot?.querySelector('#footer') as HTMLElement

    renderer.setMarginals({
      header: ['Title', '', '42%'],
      footer: ['', 'A long chapter title', ''],
      configuredHeader: [true, false, true],
      configuredFooter: [false, true, false],
    })
    expect(header.dataset.slots).toBe('left right')
    expect(footer.dataset.slots).toBe('center')
    expect(footer.children[1].textContent).toBe('A long chapter title')

    renderer.setMarginals({ footer: ['', '', ''], configuredFooter: [false, true, true] })
    expect(footer.dataset.slots).toBe('center right')

    renderer.setMarginals({ footer: ['', 'Next chapter', ''] })
    expect(footer.dataset.slots).toBe('center right')
    expect(footer.children[1].textContent).toBe('Next chapter')
    expect(header.dataset.slots).toBe('left right')
  })

  it('matches scrolled marginal pill backgrounds to the page column or outside surface by geometry', () => {
    const renderer = document.createElement('foliate-paginator') as InstanceType<typeof Paginator>
    const top = renderer.shadowRoot?.querySelector('#top') as HTMLElement
    const container = renderer.shadowRoot?.querySelector('#container') as HTMLElement
    const shadowText = renderer.shadowRoot?.textContent ?? ''

    expect(Paginator.observedAttributes).toEqual(expect.arrayContaining([
      'scrolled-page-color',
      'scrolled-outside-color',
    ]))
    expect(shadowText).toContain('--_scrolled-page-bg')
    expect(shadowText).toContain('--_scrolled-outside-bg')

    renderer.setAttribute('background-color', '#ded6cc')
    renderer.setAttribute('scrolled-page-color', '#f4ece4')
    renderer.setAttribute('scrolled-outside-color', '#ded6cc')
    renderer.setAttribute('max-inline-size', '720px')
    expect(top.style.getPropertyValue('--_scrolled-page-bg')).toBe('#f4ece4')
    expect(top.style.getPropertyValue('--_scrolled-outside-bg')).toBe('#ded6cc')

    let containerWidth = 1200
    vi.spyOn(container, 'getBoundingClientRect').mockImplementation(() => ({
      left: 0, right: containerWidth, width: containerWidth, top: 0, bottom: 800, height: 800, x: 0, y: 0, toJSON: () => ({}),
    }))

    renderer.setAttribute('flow', 'scrolled')
    renderer.setMarginals({
      header: ['Left', 'Center', 'Right'],
      footer: ['4160字', '12%', '23:30'],
    })

    const feet = renderer.feet as HTMLElement[]
    vi.spyOn(feet[0], 'getBoundingClientRect').mockReturnValue({
      left: 28, right: 88, width: 60, top: 770, bottom: 790, height: 20, x: 28, y: 770, toJSON: () => ({}),
    })
    vi.spyOn(feet[2], 'getBoundingClientRect').mockImplementation(() => ({
      left: containerWidth - 88, right: containerWidth - 28, width: 60, top: 770, bottom: 790, height: 20, x: containerWidth - 88, y: 770, toJSON: () => ({}),
    }))

    renderer.setMarginals({ footer: ['4160字', '12%', '23:30'] })
    expect(feet[0].getAttribute('data-surface')).toBe('outside')
    expect(feet[1].getAttribute('data-surface')).toBe('page')
    expect(feet[2].getAttribute('data-surface')).toBe('outside')

    containerWidth = 800
    renderer.setMarginals({ footer: ['4160字', '12%', '23:30'] })
    expect(feet[0].getAttribute('data-surface')).toBe('page')
    expect(feet[1].getAttribute('data-surface')).toBe('page')
    expect(feet[2].getAttribute('data-surface')).toBe('page')

    renderer.setAttribute('flow', 'paginated')
    expect(feet[0].hasAttribute('data-surface')).toBe(false)
    expect(feet[1].hasAttribute('data-surface')).toBe(false)
    expect(feet[2].hasAttribute('data-surface')).toBe(false)
  })

  it('honors explicit page column counts on narrow viewports', () => {
    expect(resolvePaginatedColumnCount('paginated', 1, 874, 1250)).toBe(1)
    expect(resolvePaginatedColumnCount('paginated', 2, 874, 1250)).toBe(2)
    expect(resolvePaginatedColumnCount('paginated', 3, 874, 1250)).toBe(3)
    expect(resolvePaginatedColumnCount('scrolled', 3, 874, 1250)).toBe(1)
    expect(resolvePaginatedColumnCount('paginated', 0, 874, 1250)).toBe(1)
  })

  it('exposes a renderer-relative pan position', async () => {
    const renderer = document.createElement('foliate-paginator') as InstanceType<typeof Paginator>
    const container = renderer.shadowRoot?.querySelector('#container') as HTMLElement
    container.scrollLeft = 20

    await renderer.pan(15, 0)

    expect(renderer.containerPosition).toBe(35)
  })

  it('keeps the logical scroll position at the start during leading-edge bounce', () => {
    const renderer = document.createElement('foliate-paginator') as InstanceType<typeof Paginator>
    renderer.setAttribute('flow', 'scrolled')
    renderer.setAttribute('continuous', '')

    renderer.containerPosition = -18
    expect(renderer.start).toBe(0)

    renderer.containerPosition = 18
    expect(renderer.start).toBe(18)
  })

  it('uses the document root background when the body is transparent', () => {
    const rootStyle = { background: 'rgb(12, 34, 56)' }
    const bodyStyle = {
      background: 'rgba(0, 0, 0, 0) none',
      backgroundColor: 'rgba(0, 0, 0, 0)',
      backgroundImage: 'none',
    }
    const doc = {
      body: {},
      documentElement: {},
      defaultView: {
        getComputedStyle: vi.fn(),
      },
    } as unknown as Document
    doc.defaultView.getComputedStyle = vi.fn(element => element === doc.body ? bodyStyle : rootStyle)

    expect(getDocumentBackground(doc)).toContain('rgb(12, 34, 56)')
  })

  it('paints book backgrounds as a page fill instead of a tiling spread', () => {
    const el = document.createElement('div')
    paintBookBackground(el, 'rgb(20, 20, 20) url(bg.jpg) repeat scroll 0% 0%')

    expect(el.style.background).toContain('bg.jpg')
    expect(el.style.backgroundRepeat).toBe('no-repeat')
    expect(el.style.backgroundPosition).toBe('center center')
    expect(el.style.backgroundSize).toBe('cover')
  })

  it('keeps the original scale of fixed, non-repeating page artwork', () => {
    const el = document.createElement('div')
    paintBookBackground(el, 'url(bg.jpg) center top / auto 100% no-repeat fixed')

    expect(el.style.backgroundImage).toBe('url("bg.jpg")')
    expect(el.style.backgroundSize).toBe('auto 100%')
    expect(el.style.backgroundAttachment).toBe('initial')
  })

  it('syncs document backgrounds with the active flow', () => {
    const paginated = { body: document.createElement('body'), documentElement: document.createElement('html') }
    syncDocumentBackgroundForFlow(paginated as unknown as Document, 'rgb(1, 2, 3) url(bg.jpg)', false, '#fff')
    expect(paginated.body.style.background).toBe('none')
    expect(paginated.documentElement.style.backgroundColor).toBe('')

    const scrolled = { body: document.createElement('body'), documentElement: document.createElement('html') }
    syncDocumentBackgroundForFlow(scrolled as unknown as Document, 'rgb(1, 2, 3) url(bg.jpg)', true, 'rgb(9, 9, 9)')
    expect(scrolled.body.style.background).toContain('bg.jpg')
    // The pinned canvas keeps the body background inside the page column
    // instead of propagating it to the full viewport.
    expect(scrolled.documentElement.style.backgroundColor).toBe('rgb(9, 9, 9)')

    const transparent = { body: document.createElement('body'), documentElement: document.createElement('html') }
    syncDocumentBackgroundForFlow(transparent as unknown as Document, '', true, 'rgb(9, 9, 9)')
    expect(transparent.body.style.background).toBe('none')
    expect(transparent.documentElement.style.backgroundColor).toBe('rgb(9, 9, 9)')
  })

  it('keeps the legacy TXT white background hidden when the outer surface owns the paper', () => {
    const doc = document.implementation.createHTMLDocument()
    const style = doc.createElement('style')
    style.textContent = 'body { background: white; }'
    doc.head.append(style)
    doc.body.style.background = 'none'

    syncDocumentBackgroundForFlow(doc, '', false)
    expect(doc.body.style.background).toBe('none')
    expect(doc.body.style.getPropertyPriority('background')).toBe('important')

    syncDocumentBackgroundForFlow(doc, '', true, '#111', undefined, true)
    expect(doc.body.style.background).toBe('none')
    expect(doc.body.style.getPropertyPriority('background')).toBe('important')
  })

  it('paints and scrubs the dual scrolled page color without leaking across flows', () => {
    const dual = { body: document.createElement('body'), documentElement: document.createElement('html') }
    // Scrolled mode: outside color pins the canvas, paper color paints the body column
    syncDocumentBackgroundForFlow(dual as unknown as Document, '', true, 'rgb(3, 3, 3)', 'rgb(250, 250, 240)')
    expect(dual.body.style.backgroundColor).toBe('rgb(250, 250, 240)')
    expect(dual.body.style.getPropertyPriority('background-color')
      || dual.body.style.getPropertyPriority('background')).toBe('important')
    expect(dual.documentElement.style.backgroundColor).toBe('rgb(3, 3, 3)')
    // A book's own background still wins over the paper color
    syncDocumentBackgroundForFlow(dual as unknown as Document, 'rgb(1, 2, 3) url(bg.jpg)', true, 'rgb(3, 3, 3)', 'rgb(250, 250, 240)')
    expect(dual.body.style.background).toContain('bg.jpg')
    // Switching to paginated scrubs the page color so the body stays blanked
    syncDocumentBackgroundForFlow(dual as unknown as Document, '', false)
    expect(dual.body.style.background).toBe('none')
    // A legacy theme (no page color) clears any previous theme's color
    syncDocumentBackgroundForFlow(dual as unknown as Document, '', true, 'rgb(9, 9, 9)')
    expect(dual.body.style.background).toBe('none')
    // A captured computed shorthand serializes a transparent page as the
    // truthy 'rgba(0, 0, 0, 0)' — it must still count as transparent
    syncDocumentBackgroundForFlow(dual as unknown as Document, 'rgba(0, 0, 0, 0)', true, 'rgb(3, 3, 3)', 'rgb(250, 250, 240)')
    expect(dual.body.style.backgroundColor).toBe('rgb(250, 250, 240)')
  })

  it('paints a transparent scrolled canvas in wallpaper mode and scrubs it on flow switches', () => {
    const doc = { body: document.createElement('body'), documentElement: document.createElement('html') }
    // Wallpaper mode: the canvas turns transparent so the host-side
    // background/decoration shows through; the page column keeps its color
    // because the pinned background-image stays non-none (no propagation).
    syncDocumentBackgroundForFlow(doc as unknown as Document, '', true, 'rgb(3, 3, 3)', 'rgb(250, 250, 240)', true)
    expect(doc.documentElement.style.backgroundColor).toBe('transparent')
    expect(doc.documentElement.style.backgroundImage).toContain('linear-gradient')
    expect(doc.body.style.backgroundColor).toBe('rgb(250, 250, 240)')
    // A book's own background still paints the column in wallpaper mode
    syncDocumentBackgroundForFlow(doc as unknown as Document, 'rgb(1, 2, 3) url(bg.jpg)', true, 'rgb(3, 3, 3)', 'rgb(250, 250, 240)', true)
    expect(doc.body.style.background).toContain('bg.jpg')
    // Switching to paginated scrubs the transparent pinning
    syncDocumentBackgroundForFlow(doc as unknown as Document, '', false)
    expect(doc.documentElement.style.backgroundColor).toBe('')
    expect(doc.documentElement.style.backgroundImage).toBe('')
    expect(doc.body.style.background).toBe('none')
    // Back to scrolled without wallpaper: the opaque outside color returns
    syncDocumentBackgroundForFlow(doc as unknown as Document, '', true, 'rgb(3, 3, 3)', 'rgb(250, 250, 240)')
    expect(doc.documentElement.style.backgroundColor).toBe('rgb(3, 3, 3)')
    expect(doc.documentElement.style.backgroundImage).toBe('')
    expect(doc.body.style.backgroundColor).toBe('rgb(250, 250, 240)')
  })

  it.each([undefined, '#fff8e7'])('preserves an authored gradient on a transparent base with page color %s', (pageColor) => {
    const doc = document.implementation.createHTMLDocument()
    const background = 'rgba(0, 0, 0, 0) linear-gradient(red, blue)'
    syncDocumentBackgroundForFlow(doc, background, true, '#333', pageColor)

    expect(doc.body.style.backgroundImage).toBe('linear-gradient(red, blue)')
    expect(doc.body.style.backgroundColor).toBe('rgba(0, 0, 0, 0)')
  })

  it('reads the dual scrolled colors from the theme attributes', () => {
    expect(paginatorSource).toContain("getAttribute('scrolled-outside-color')")
    expect(paginatorSource).toContain("getAttribute('scrolled-page-color')")
  })

  it('bounds the continuous-scroll window without trimming the active section', () => {
    expect(continuousScrollTrimBefore(
      [[4, 900], [5, 900], [6, 900], [7, 900]],
      7,
      2900,
      1800,
    )).toEqual([4])
    expect(continuousScrollTrimBefore(
      [[4, 900], [5, 900], [6, 900], [7, 900]],
      7,
      1900,
      1800,
    )).toEqual([])
  })

  it('prunes continuous-scroll views to the contiguous linear chain around the target section', () => {
    const pruneBody = paginatorSource.split('    #pruneToContiguousViews(centerIndex) {')[1].split('    // Check if a section')[0]
    const adjacentBody = paginatorSource.split('    #adjacentIndex(dir, fromIndex) {')[1].split('    get nativePageKey()')[0]
    const prune = new Function(
      'return function (centerIndex) {' + pruneBody.slice(0, pruneBody.lastIndexOf('}')).replaceAll('this.#', 'this.') + '}',
    )() as (centerIndex: number) => void
    const adjacentIndex = new Function(
      'return function (dir, fromIndex) {' + adjacentBody.slice(0, adjacentBody.lastIndexOf('}')).replaceAll('this.#', 'this.') + '}',
    )() as (dir: number, fromIndex?: number) => number | undefined

    const createState = (sections: Array<{ linear?: string }>, loaded: number[], center: number) => {
      const views = new Map(loaded.map(i => [i, {}]))
      const state = {
        sections,
        views,
        primaryIndex: center,
        canGoToIndex(index: number) { return index >= 0 && index <= sections.length - 1 },
        adjacentIndex,
        destroyView(index: number) { views.delete(index) },
        clearViewsExcept(keep: Set<number>) {
          for (const [index] of views) {
            if (!keep.has(index)) views.delete(index)
          }
        },
      }
      prune.call(state, center)
      return [...views.keys()].sort((a, b) => a - b)
    }

    const linearSections = Array.from({ length: 7 }, () => ({}))
    // Backward jump from ch. 4 to ch. 1 drops stale fallback ch. 4
    expect(createState(linearSections, [1, 4], 1)).toEqual([1])
    // Forward jump from ch. 1 (with 2, 3 loaded) to ch. 5 drops disconnected 1 and 3
    expect(createState(linearSections, [1, 3, 5], 5)).toEqual([5])
    // Cached jump to ch. 3 with stale surrounding gaps drops both disconnected views
    expect(createState(linearSections, [1, 3, 5], 3)).toEqual([3])
    // Adjacent jump from ch. 1 (with 2, 3 loaded) to ch. 4 keeps the contiguous chain
    expect(createState(linearSections, [1, 2, 3, 4], 4)).toEqual([1, 2, 3, 4])

    // Non-linear spine items are skipped by #adjacentIndex without creating a false break
    const withNonLinear = [{}, {}, { linear: 'no' }, {}, {}]
    expect(createState(withNonLinear, [1, 3, 4], 1)).toEqual([1, 3, 4])
    expect(createState(withNonLinear, [1, 4], 1)).toEqual([1])

    // Both commit paths (#display and cached #goTo) prune in scrolled mode
    expect(paginatorSource).toMatch(/if \(!this\.#usesPageBuffer\) \{\s*if \(this\.scrolled\) this\.#pruneToContiguousViews\(index\)/)
    expect(paginatorSource.match(/this\.#pruneToContiguousViews\(index\)/g)).toHaveLength(2)
  })

  it('releases #filling ownership by generation when a superseded fill settles', async () => {
    const fillBody = paginatorSource.split('    async #fillVisibleArea({ reanchor = true } = {}) {')[1].split('    // Trim views whose content')[0]
    const fillVisibleArea = new Function(
      'return async function ({ reanchor = true } = {}) {' + fillBody.slice(0, fillBody.lastIndexOf('}')).replaceAll('this.#', 'this.') + '}',
    )() as (opts?: { reanchor?: boolean }) => Promise<void>

    let resolveFirst!: () => void
    let resolveSecond!: () => void
    const firstLoad = new Promise<void>(resolve => { resolveFirst = resolve })
    const secondLoad = new Promise<void>(resolve => { resolveSecond = resolve })
    const loaded: number[] = []
    const stabilized = vi.fn()
    const state = {
      usesPageBuffer: false,
      noPreload: false,
      noContinuousScroll: false,
      filling: false,
      fillGeneration: 0,
      fillDeferred: false,
      size: 500,
      columnCount: 1,
      primaryIndex: 0,
      primaryView: { contentPages: 1 },
      views: new Map([[0, {}]]),
      renderedViewSize: 500,
      renderedEnd: 500,
      get sortedViews() { return [...this.views.entries()].sort(([a], [b]) => a - b) },
      hasAttribute: () => false,
      adjacentIndex: (dir: number, from: number) => (dir === 1 && from < 5 ? from + 1 : undefined),
      isSameDirection: () => true,
      dispatchEvent: stabilized,
      async loadAdjacentSection(index: number) {
        loaded.push(index)
        if (loaded.length === 1) {
          await firstLoad
          return
        }
        await secondLoad
        this.views.set(index, {})
        this.renderedViewSize += 500
      },
      scrollToAnchor: vi.fn(),
    }

    const first = fillVisibleArea.call(state, { reanchor: false })
    expect(state.filling).toBe(true)

    // Simulate #goTo aborting the previous fill and starting a fresh one for the new chapter
    state.fillGeneration++
    state.filling = false
    state.views = new Map([[4, {}]])
    state.primaryIndex = 4
    const second = fillVisibleArea.call(state, { reanchor: false })
    expect(loaded).toEqual([1, 5])

    // Old aborted fill settles while the new fill is still running: it must not
    // clear #filling, emit stabilized, or re-anchor the superseded navigation.
    resolveFirst()
    await first
    expect(state.filling).toBe(true)
    expect(stabilized).not.toHaveBeenCalled()
    expect(state.scrollToAnchor).not.toHaveBeenCalled()

    resolveSecond()
    await second
    expect(state.filling).toBe(false)
    expect(stabilized).toHaveBeenCalledTimes(1)
    expect(paginatorSource).toMatch(/#navigationController\?\.abort\([\s\S]*?#fillGeneration\+\+[\s\S]*?#filling = false[\s\S]*?#fillPromise = null/)
  })

  it('extends only the trailing scrolled section to fill the viewport when mounted content is short', () => {
    // Single short chapter (e.g. volume title page in single-chapter scroll)
    expect(scrolledViewportFloor([320], 900)).toEqual([900])
    // Single chapter already taller than the viewport
    expect(scrolledViewportFloor([1200], 900)).toEqual([0])
    // Continuous scroll where stacked sections are still shorter than one viewport
    expect(scrolledViewportFloor([250, 300], 900)).toEqual([0, 650])
    // Continuous scroll where stacked sections already cover the viewport:
    // intermediate short chapters keep their natural height
    expect(scrolledViewportFloor([250, 1200], 900)).toEqual([0, 0])
    // Edge cases: empty list or missing viewport height
    expect(scrolledViewportFloor([], 900)).toEqual([])
    expect(scrolledViewportFloor([320], 0)).toEqual([0])
    expect(scrolledViewportFloor([320], Number.NaN)).toEqual([0])
    // Paginated columnize clears any scrolled floor so it cannot leak across flow switches
    expect(paginatorSource).toContain('#syncScrolledViewportFloor()')
    expect(paginatorSource).toMatch(/columnize\([\s\S]*?this\.#scrolledFloor = 0[\s\S]*?doc\.body\.style\.removeProperty\('min-height'\)/)
  })

  it('requires a second same-direction wheel segment at a snap boundary', () => {
    expect(snapWheelStep(0, 100, 150)).toEqual({ accumulated: 100, direction: 0 })
    expect(snapWheelStep(100, 100, 150)).toEqual({ accumulated: 0, direction: 1 })
    expect(snapWheelStep(100, -20, 150)).toEqual({ accumulated: -20, direction: 0 })
  })

  it('releases the navigation lock after a failed section turn', async () => {
    const renderer = document.createElement('foliate-paginator') as InstanceType<typeof Paginator>
    renderer.open({ sections: [] })

    await expect(renderer.next()).rejects.toThrow()
    await expect(renderer.next()).rejects.toThrow()
  })

  it('detects visible range on tall images that exceed the viewport height', () => {
    const doc = new DOMParser().parseFromString(
      `<html><body><div id="wrapper"><img id="tall-image" src="illustration.jpg" /></div><p id="after-text">Some text after the image</p></body></html>`,
      'text/html',
    )

    const wrapper = doc.getElementById('wrapper')!
    const img = doc.getElementById('tall-image')!
    const p = doc.getElementById('after-text')!

    // Mock bounding rects:
    // Viewport is [start: 0, end: 800]
    // Wrapper and tall image span [top: 0, bottom: 1600]
    // Text paragraph is below at [top: 1620, bottom: 1700]
    wrapper.getBoundingClientRect = () => ({
      left: 0, right: 600, top: 0, bottom: 1600, width: 600, height: 1600, x: 0, y: 0, toJSON: () => {},
    } as DOMRect)
    img.getBoundingClientRect = () => ({
      left: 0, right: 600, top: 0, bottom: 1600, width: 600, height: 1600, x: 0, y: 0, toJSON: () => {},
    } as DOMRect)
    p.getBoundingClientRect = () => ({
      left: 0, right: 600, top: 1620, bottom: 1700, width: 600, height: 80, x: 0, y: 1620, toJSON: () => {},
    } as DOMRect)

    // mapRect for vertical scrolling maps rect.top/bottom to left/right
    const mapRect = (rect: DOMRect) => ({ left: rect.top, right: rect.bottom })

    const range = getVisibleRange(doc, 0, 800, mapRect)
    expect(range).not.toBeNull()
    expect(range?.collapsed).toBe(false)
    expect(range?.startContainer).toBe(doc.getElementById('wrapper'))
    expect(range?.startOffset).toBe(0)
    expect(range?.endOffset).toBe(1)
  })

  // Regression: render() re-anchors to #anchor. Two failure modes, both seen
  // when toggling a reader setting after scrolling:
  //   1. #afterScroll only refreshes #anchor on a ~250ms debounce, so a render()
  //      landing in that window restored a stale position.
  //   2. Re-anchoring snapped the anchor's top edge to the viewport top, which
  //      discarded how far into a line the reader had scrolled — the page
  //      visibly shifted by up to a line even when the layout did not change.
  // render() now flushes the visible state, then preserves the anchor's
  // distance from the scroll origin instead of re-snapping it.
  it('re-anchors on the preserved scroll offset, not a top-edge snap', () => {
    const source = Paginator.prototype.render.toString()

    const flushAt = source.indexOf('#flushVisibleState')
    const measureAt = source.indexOf('#anchorScrollOffset()')
    const restoreAt = source.indexOf('#restoreAnchorScrollOffset')
    expect(flushAt).toBeGreaterThan(-1)
    expect(measureAt).toBeGreaterThan(flushAt)
    expect(restoreAt).toBeGreaterThan(measureAt)
    // #scrollToAnchor stays only as the fallback when the anchor is gone.
    expect(source).toMatch(/\(anchorOffset == null \|\| !this\.#restoreAnchorScrollOffset\(anchorOffset\)\)\) \{\s*this\.#scrollToAnchor\(this\.#anchor\)/)
  })

  it('defines snap drain cooldown duration to absorb residual wheel ticks', () => {
    expect(Paginator.SNAP_DRAIN_DURATION).toBe(350)
  })

  it('updates top background variable and triggers background replacement when background-color changes', () => {
    const renderer = document.createElement('foliate-paginator') as InstanceType<typeof Paginator>
    const top = renderer.shadowRoot?.querySelector('#top') as HTMLElement
    renderer.setAttribute('background-color', '#E6D6B4')
    expect(top.style.getPropertyValue('--_background-color')).toBe('#E6D6B4')
  })
})

describe('foliate paginator Duokan layout contract', () => {
  let layoutVars: typeof import('../../public/foliate-js/paginator.js').layoutVars

  beforeAll(async () => {
    vi.stubGlobal('ResizeObserver', ResizeObserverStub)
    ;({ layoutVars } = await import('../../public/foliate-js/paginator.js'))
  })

  it('publishes the reader geometry under both the plain and the --bd- names', () => {
    const vars = layoutVars({
      vertical: false,
      marginTop: 40, marginRight: 30, marginBottom: 50, marginLeft: 20,
      sidePaddingLeft: 24, sidePaddingRight: 34,
      fullWidth: 800, fullHeight: 1200,
      availableWidth: 750, availableHeight: 1110,
    })

    expect(vars['--page-margin-top']).toBe('40px')
    expect(vars['--bd-page-margin-top']).toBe(vars['--page-margin-top'])
    expect(vars['--page-margin-left']).toBe('24px')
    expect(vars['--bd-page-margin-left']).toBe(vars['--page-margin-left'])
    expect(vars['--bd-page-margin-right']).toBe(vars['--page-margin-right'])
    expect(vars['--bd-page-margin-bottom']).toBe(vars['--page-margin-bottom'])
    expect(vars['--bd-full-width']).toBe('800')
    expect(vars['--bd-full-height']).toBe('1200')
    expect(vars['--bd-available-width']).toBe('750')
    expect(vars['--bd-available-height']).toBe('1110')
  })

  it('uses proportional cropping for native fullscreen covers and proportional fitting elsewhere', () => {
    expect(paginatorSource).toContain("this.container.nativePageSurfaces ? 'cover' : 'contain'")
    expect(paginatorSource).not.toContain("'object-fit': 'fill'")
    expect(paginatorSource).toContain("'background-color': '#000'")
    // ancestors must not stay positioned: their height:0 would collapse the
    // pinned cover and the page renders empty
    expect(paginatorSource).toContain("position: 'static'")
    expect(paginatorSource).toContain("this.container.nativePageSurfaces ? 'xMidYMid slice' : 'xMidYMid meet'")
    expect(paginatorSource).toContain('this.#contentPages = 1')
  })

  it('swaps in the tall ~slim cover variant only for tall pages', () => {
    expect(paginatorSource).toContain("image.getAttribute('data-duokan-slim-src')")
    expect(paginatorSource).toContain('pageHeight / pageWidth > 1.7')
    expect(paginatorSource).toContain("image.setAttribute('data-duokan-src'")
  })

  it('lets a bleeding image escape the page-width clamp and only bleeds the top at a section start', () => {
    expect(paginatorSource).toContain('#isBleeding(el, computed)')
    expect(paginatorSource).toContain('#clampBleedTop(el)')
    expect(paginatorSource).toContain('#opensSection(el)')
    expect(paginatorSource).toContain("'max-width': bleeding")
  })

  it('centers duokan-page-fitwindow illustrations in paginated mode and cleans up in scrolled mode', () => {
    expect(paginatorSource).toContain("doc.documentElement.hasAttribute('data-duokan-page-fitwindow')")
    expect(paginatorSource).toContain("'justify-content': 'center'")
    expect(paginatorSource).toContain("['display', 'flex-direction', 'justify-content', 'align-items', 'min-height']")
  })

  it('adds native vertical padding on top of safe areas and active-only marginal reserves', () => {
    expect(paginatorSource).toContain("const headerActive = showHeader && (!this.#headerConfigured || this.#top.hasAttribute('data-header-active'))")
    expect(paginatorSource).toContain("const footerActive = showFooter && (!this.#footerConfigured || this.#top.hasAttribute('data-footer-active'))")
    expect(paginatorSource).toContain('const headerReserve = headerActive ? 26 : 0')
    expect(paginatorSource).toContain('const footerReserve = footerActive ? 25 : 0')
    expect(paginatorSource).toContain('? safeTop + headerReserve + marginTop')
    expect(paginatorSource).toContain('? safeBottom + footerReserve + marginBottom')
  })
})
