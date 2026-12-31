import { SelectionDrag } from './selection-drag.js'

const wait = ms => new Promise(resolve => setTimeout(resolve, ms))

export const snapWheelStep = (accumulated, delta, threshold) => {
    if (!Number.isFinite(delta) || delta === 0) return { accumulated, direction: 0 }
    const next = Math.sign(delta) === Math.sign(accumulated)
        ? accumulated + delta : delta
    if (Math.abs(next) < threshold) return { accumulated: next, direction: 0 }
    return { accumulated: 0, direction: next > 0 ? 1 : -1 }
}

// A positive max-column-count is an explicit page-columns choice. Keep the
// width-based calculation only for the legacy automatic (zero) value; using
// it for an explicit choice silently turns a requested three-column spread
// into two columns on a narrow viewport.
export const resolvePaginatedColumnCount = (flow, maxColumnCount, hostSize, maxInlineSize) => {
    if (flow === 'scrolled') return 1
    if (Number.isFinite(maxColumnCount) && maxColumnCount > 0) return maxColumnCount
    if (!Number.isFinite(hostSize) || !Number.isFinite(maxInlineSize) || maxInlineSize <= 0) return 1
    return Math.max(1, Math.min(2, Math.ceil(hostSize / maxInlineSize)))
}

export const resolveNativeHorizontalLayout = (width, pageWidth, safeLeft, safeRight, requested, deviceLimit) => {
    const left = Math.max(6, safeLeft)
    const right = Math.max(6, safeRight)
    const availableWidth = Math.max(0, width - left - right)
    const contentWidth = Math.min(availableWidth, pageWidth)
    const limit = Math.max(0, Math.min(deviceLimit, Math.floor((contentWidth - 290) / 8) * 4))
    const inset = (availableWidth - contentWidth) / 2 + Math.min(requested, limit)
    return { left: left + inset, right: right + inset, limit }
}

export const continuousScrollNeedsBuffer = (remaining, distance) =>
    Number.isFinite(remaining) && Number.isFinite(distance) && remaining <= distance + 2

// When a wheel gesture reaches the retained history edge, apply only the
// backward distance that was actually requested after the new section is
// prepended. This keeps the follow-up movement equivalent to native scrolling
// instead of turning it into an animated viewport jump.
export const continuousScrollBackwardTarget = (scrollStart, wheelDelta, fallbackDistance = 0) => {
    if (!Number.isFinite(scrollStart) || !Number.isFinite(wheelDelta)) return scrollStart
    if (wheelDelta < 0) return Math.max(0, scrollStart + wheelDelta)
    if (wheelDelta === 0 && Number.isFinite(fallbackDistance) && fallbackDistance > 0)
        return Math.max(0, scrollStart - fallbackDistance)
    return scrollStart
}

// Return loaded sections that are entirely farther than maxDistance behind
// the logical viewport. The paginator uses the original offsets while choosing
// candidates so removing several leading views can be compensated atomically.
export const continuousScrollTrimBefore = (views, primaryIndex, scrollStart, maxDistance) => {
    if (!Array.isArray(views) || !Number.isFinite(primaryIndex)
        || !Number.isFinite(scrollStart) || !Number.isFinite(maxDistance)) return []
    const indices = []
    let offset = 0
    for (const [index, size] of views) {
        if (!Number.isFinite(index) || !Number.isFinite(size)) continue
        if (index >= primaryIndex) break
        if (scrollStart - (offset + size) > maxDistance) indices.push(index)
        offset += size
    }
    return indices
}

// In scrolled mode, when all mounted sections combined are shorter than the
// viewport (e.g. a short title-only chapter in single-chapter scroll, or a
// short book / trailing section in continuous scroll), return the minimum
// block size for each section so the last section extends to the viewport
// edge instead of cutting off the page column mid-viewport.
export const scrolledViewportFloor = (naturalSizes, viewportSize) => {
    if (!Array.isArray(naturalSizes)) return []
    const floors = naturalSizes.map(() => 0)
    if (!Number.isFinite(viewportSize) || viewportSize <= 0 || naturalSizes.length === 0) {
        return floors
    }
    let total = 0
    for (const size of naturalSizes) {
        if (Number.isFinite(size) && size > 0) total += size
    }
    if (total < viewportSize) {
        const lastIdx = naturalSizes.length - 1
        const lastSize = Number.isFinite(naturalSizes[lastIdx]) && naturalSizes[lastIdx] > 0
            ? naturalSizes[lastIdx] : 0
        floors[lastIdx] = Math.max(0, viewportSize - (total - lastSize))
    }
    return floors
}

const debounce = (f, wait, immediate) => {
    let timeout
    return (...args) => {
        const later = () => {
            timeout = null
            if (!immediate) f(...args)
        }
        const callNow = immediate && !timeout
        if (timeout) clearTimeout(timeout)
        timeout = setTimeout(later, wait)
        if (callNow) f(...args)
    }
}

// Transforms ALL children of the container so multi-view layouts
// animate as a unified whole. Extra elements (e.g. background) are
// also transformed so they slide in sync with the content.
const cssAnimateScroll = (element, scrollProp, startValue, endValue, duration, extraElements = []) => new Promise(resolve => {
    if (document.hidden) {
        element[scrollProp] = endValue
        return resolve()
    }

    const children = [...element.children]
    if (!children.length) {
        element[scrollProp] = endValue
        return resolve()
    }

    const allElements = [...children, ...extraElements]
    const isHorizontal = scrollProp === 'scrollLeft'
    const delta = endValue - startValue
    const transformProp = isHorizontal ? 'translateX' : 'translateY'

    // Prepare all elements for animation
    for (const el of allElements) {
        el.style.willChange = 'transform'
        el.style.transform = `${transformProp}(0px)`
        el.style.transition = 'none'
    }

    // Force reflow to apply initial state
    element.getBoundingClientRect()

    // Start animation on all elements
    for (const el of allElements) {
        el.style.transition = `transform ${duration}ms cubic-bezier(0.25, 0.46, 0.45, 0.94)`
        el.style.transform = `${transformProp}(${-delta}px)`
    }

    let resolved = false
    const cleanup = () => {
        if (resolved) return
        resolved = true

        for (const el of allElements) {
            el.style.willChange = ''
            el.style.transform = ''
            el.style.transition = ''
        }

        // Apply final scroll position
        element[scrollProp] = endValue
        resolve()
    }

    // Listen for transition end on the first child
    const first = children[0]
    const onTransitionEnd = (e) => {
        if (e.target === first && e.propertyName === 'transform') {
            first.removeEventListener('transitionend', onTransitionEnd)
            cleanup()
        }
    }
    first.addEventListener('transitionend', onTransitionEnd)

    // Fallback timeout in case transitionend doesn't fire
    setTimeout(cleanup, duration + 50)
})

// Two-phase page-turn slide for vertical (vertical-rl/lr) paginated books.
// Their pages read horizontally but CSS fragmentation stacks them along the
// vertical scroll axis, so the outgoing and incoming page can never be on
// screen side by side . Instead the outgoing page exits
// horizontally along the page progression, the scroll offset jumps while the
// viewport shows only the page background, and the incoming page follows in
// from the opposite edge. `startX` continues from a finger drag already in
// progress; `isStale` lets a newer turn supersede this one: when it reports
// true, this animation stops touching the DOM.
const slideTurnAnimation = (element, scrollProp, endValue, exitSign, width, duration, isStale, onSwap, startX = 0) => new Promise(resolve => {
    const children = [...element.children]
    if (document.hidden || !children.length) {
        element[scrollProp] = endValue
        return resolve()
    }
    const half = duration / 2
    const exitTarget = exitSign * width
    // Scale the exit by the distance the drag already covered so a released
    // drag continues at the same pace instead of restarting from rest.
    const exitDuration = Math.max(16, half * Math.min(1, Math.abs(exitTarget - startX) / width))
    const setAll = (transition, transform) => {
        for (const el of children) {
            el.style.transition = transition
            el.style.transform = transform
        }
    }
    for (const el of children) el.style.willChange = 'transform'
    // Phase 1: the outgoing page accelerates off-screen.
    setAll('none', `translateX(${startX}px)`)
    element.getBoundingClientRect()
    setAll(`transform ${exitDuration}ms cubic-bezier(0.55, 0, 1, 0.45)`, `translateX(${exitTarget}px)`)
    setTimeout(() => {
        if (isStale()) return resolve()
        // Midpoint: swap pages while everything is off-screen.
        element[scrollProp] = endValue
        onSwap?.()
        setAll('none', `translateX(${-exitSign * width}px)`)
        element.getBoundingClientRect()
        // Phase 2: the incoming page decelerates into place.
        setAll(`transform ${half}ms cubic-bezier(0, 0.55, 0.45, 1)`, 'translateX(0px)')
        setTimeout(() => {
            if (isStale()) return resolve()
            for (const el of children) {
                el.style.willChange = ''
                el.style.transition = ''
                el.style.transform = ''
            }
            resolve()
        }, half + 20)
    }, exitDuration + 10)
})

// Layered page-turn styles. The `slide` and `curl` turn styles
// need the outgoing and incoming page on screen at once as separate layers,
// which the rigid column strip inside one iframe cannot provide. The View
// Transitions API can: the browser rasterizes the outgoing page (overlays and
// annotations included) as a snapshot that animates over the live, stationary
// incoming page — a layered slide or curl. The choreography lives
// in a document-level stylesheet because the ::view-transition pseudo tree
// attaches to the document root, not to the paginator's shadow root.
const VIEW_TRANSITION_CLASSES = [
    'foliate-vt', 'foliate-vt-slide', 'foliate-vt-curl',
    'foliate-vt-forward', 'foliate-vt-backward',
    'foliate-vt-left', 'foliate-vt-right',
    'foliate-vt-eat-left', 'foliate-vt-eat-right',
]

const injectViewTransitionStyles = () => {
    const id = 'foliate-view-transition-styles'
    if (document.getElementById(id)) return
    const style = document.createElement('style')
    style.id = id
    style.textContent = `
    .foliate-vt::view-transition {
        pointer-events: none;
    }
    /* Only the page turn animates; keep the root snapshot inert. */
    .foliate-vt::view-transition-old(root),
    .foliate-vt::view-transition-new(root) {
        animation: none;
    }
    /* The turn layers must OCCLUDE, not blend: the UA pairs old/new with
       mix-blend-mode: plus-lighter for its default cross-fade, which turns
       the still page ghostly under a moving page. Also back both layers
       with the page colour, since snapshots of textured themes or books
       without a background are transparent. */
    .foliate-vt::view-transition-old(foliate-turn),
    .foliate-vt::view-transition-new(foliate-turn) {
        animation: none;
        background: var(--foliate-vt-bg, Canvas);
        mix-blend-mode: normal;
    }
    /* Slide: the moving page travels over the still page with a soft edge
       shadow for slide animation. Forward moves the outgoing
       snapshot out on top; backward brings the incoming snapshot in on
       top of the still outgoing page. */
    .foliate-vt-slide.foliate-vt-forward::view-transition-old(foliate-turn) {
        z-index: 1;
        animation: foliate-turn-slide-out-left 300ms cubic-bezier(0.25, 0.46, 0.45, 0.94) both;
        box-shadow: 0 0 24px rgba(0, 0, 0, 0.35);
    }
    .foliate-vt-slide.foliate-vt-forward.foliate-vt-right::view-transition-old(foliate-turn) {
        animation-name: foliate-turn-slide-out-right;
    }
    .foliate-vt-slide.foliate-vt-backward::view-transition-new(foliate-turn) {
        animation: foliate-turn-slide-in-left 300ms cubic-bezier(0.25, 0.46, 0.45, 0.94) both;
        box-shadow: 0 0 24px rgba(0, 0, 0, 0.35);
    }
    .foliate-vt-slide.foliate-vt-backward.foliate-vt-right::view-transition-new(foliate-turn) {
        animation-name: foliate-turn-slide-in-right;
    }
    @keyframes foliate-turn-slide-out-left { to { transform: translateX(-100%); } }
    @keyframes foliate-turn-slide-out-right { to { transform: translateX(100%); } }
    @keyframes foliate-turn-slide-in-left { from { transform: translateX(-100%); } }
    @keyframes foliate-turn-slide-in-right { from { transform: translateX(100%); } }
    /* Curl: a fold line travels across the page, peeling it off the still
       page underneath with curl turn animation. The fold is an
       oversized gradient mask slid across the OLD snapshot (mask-position is
       animatable; gradients themselves are not), so the page dissolves over
       a soft band at the traveling edge — the lifted-page falloff. Chrome
       paints masks on the static old snapshot but not on the live new layer,
       so backward turns also choreograph the old page: it recedes from the
       spine side, which reads the same as the incoming page unfolding.
       Filters and shadows are applied before masking and would be cut off
       with the page, hence the soft edge. A flat snapshot cannot mesh-bend
       like a native curl; this is the closest two-layer approximation. */
    /* The curl consumes the old page along a CURVED fold: a transparent
       disc grows out of the page's outer-bottom corner (the corner a reader
       lifts), so the fold edge is an arc sweeping across the page toward
       the spine — the bent-page line of a corner curl. Backward turns grow
       the arc from the spine-side corner instead, receding the old page so
       the previous page appears to unfold (eat side precomputed on the
       root). The fold edge is an animated gradient STOP (registered custom
       property) re-rasterized each frame against the element box:
       mask-position/mask-size animations paint unreliably on
       view-transition pseudos. The 6% band is the lifted-page falloff. */
    @property --foliate-fold {
        syntax: '<percentage>';
        inherits: false;
        initial-value: 0%;
    }
    .foliate-vt-curl.foliate-vt-eat-right::view-transition-old(foliate-turn) {
        z-index: 1;
        -webkit-mask-image: radial-gradient(circle at 108% 108%, transparent calc(var(--foliate-fold) - 6%), black var(--foliate-fold));
        mask-image: radial-gradient(circle at 108% 108%, transparent calc(var(--foliate-fold) - 6%), black var(--foliate-fold));
        animation: foliate-turn-curl-fold 450ms cubic-bezier(0.3, 0.1, 0.4, 1) both;
    }
    .foliate-vt-curl.foliate-vt-eat-left::view-transition-old(foliate-turn) {
        z-index: 1;
        -webkit-mask-image: radial-gradient(circle at -8% 108%, transparent calc(var(--foliate-fold) - 6%), black var(--foliate-fold));
        mask-image: radial-gradient(circle at -8% 108%, transparent calc(var(--foliate-fold) - 6%), black var(--foliate-fold));
        animation: foliate-turn-curl-fold 450ms cubic-bezier(0.3, 0.1, 0.4, 1) both;
    }
    .foliate-vt-curl::view-transition-new(foliate-turn) {
        animation: none;
    }
    @keyframes foliate-turn-curl-fold {
        from { --foliate-fold: 0%; }
        to { --foliate-fold: 118%; }
    }
    `
    document.head.append(style)
}

const lerp = (min, max, x) => x * (max - min) + min
const easeOutQuad = x => 1 - (1 - x) * (1 - x)
// rAF animation of a scalar (used for the native scroll offset). Unlike the
// CSS-transform animate, this never composites the whole section as a
// single layer, so it doesn't block when the section exceeds the GPU texture
// limit — it just changes scroll offset each frame (incremental/tiled).
const rafAnimateScroll = (a, b, duration, ease, render) => new Promise(resolve => {
    let start
    const step = now => {
        if (document.hidden) {
            render(lerp(a, b, 1))
            return resolve()
        }
        start ??= now
        const fraction = Math.min(1, (now - start) / duration)
        render(lerp(a, b, ease(fraction)))
        if (fraction < 1) requestAnimationFrame(step)
        else resolve()
    }
    if (document.hidden) {
        render(lerp(a, b, 1))
        return resolve()
    }
    requestAnimationFrame(step)
})

// A CSS-transform page-turn must composite the whole section as one layer. Once
// that layer is past the GPU texture limit (large sections; worse at high DPR on
// Android) Blink blocks the UI for ~1s preparing it before the turn snaps. Above
// this accumulated rendered-view size, animate the native scroll offset instead.
const RAF_ANIMATE_SCROLL_THRESHOLD = 20000

// collapsed range doesn't return client rects sometimes (or always?)
// try make get a non-collapsed range or element
const uncollapse = range => {
    if (!range?.collapsed) return range
    const { endOffset, endContainer } = range
    if (endContainer.nodeType === 1) {
        const node = endContainer.childNodes[endOffset]
        if (node?.nodeType === 1) return node
        return endContainer
    }
    if (endOffset + 1 < endContainer.length) range.setEnd(endContainer, endOffset + 1)
    else if (endOffset > 1) range.setStart(endContainer, endOffset - 1)
    else return endContainer.parentNode
    return range
}

const makeRange = (doc, node, start, end = start) => {
    const range = doc.createRange()
    range.setStart(node, start)
    range.setEnd(node, end)
    return range
}

// use binary search to find an offset value in a text node
const bisectNode = (doc, node, cb, start = 0, end = node.nodeValue.length) => {
    if (end - start === 1) {
        const result = cb(makeRange(doc, node, start), makeRange(doc, node, end))
        return result < 0 ? start : end
    }
    const mid = Math.floor(start + (end - start) / 2)
    const result = cb(makeRange(doc, node, start, mid), makeRange(doc, node, mid, end))
    return result < 0 ? bisectNode(doc, node, cb, start, mid)
        : result > 0 ? bisectNode(doc, node, cb, mid, end) : mid
}

const { SHOW_ELEMENT, SHOW_TEXT, SHOW_CDATA_SECTION,
    FILTER_ACCEPT, FILTER_REJECT, FILTER_SKIP } = NodeFilter

const filter = SHOW_ELEMENT | SHOW_TEXT | SHOW_CDATA_SECTION

// needed cause there seems to be a bug in `getBoundingClientRect()` in Firefox
// where it fails to include rects that have zero width and non-zero height
// (CSSOM spec says "rectangles [...] of which the height or width is not zero")
// which makes the visible range include an extra space at column boundaries
const getBoundingClientRect = target => {
    let top = Infinity, right = -Infinity, left = Infinity, bottom = -Infinity
    for (const rect of target.getClientRects()) {
        left = Math.min(left, rect.left)
        top = Math.min(top, rect.top)
        right = Math.max(right, rect.right)
        bottom = Math.max(bottom, rect.bottom)
    }
    return new DOMRect(left, top, right - left, bottom - top)
}

export const getVisibleRange = (doc, start, end, mapRect) => {
    // A resize/scroll callback can fire after the view's document has been
    // torn down (e.g. during teardown, or while an async section load is still
    // settling); there is nothing to measure without a body.
    if (!doc?.body) return
    // first get all visible nodes
    const acceptNode = node => {
        const name = node.localName?.toLowerCase()
        // ignore all scripts, styles, and their children
        if (name === 'script' || name === 'style') return FILTER_REJECT
        // ignore cfi-inert nodes (e.g. injected a11y skip-links) and their
        // subtree: they are invisible to CFI, so anchoring the visible range on
        // one yields a degenerate CFI and can crash `fromRange` when such a node
        // is the only child of its parent (content-less background sections).
        if (node.nodeType === 1 && node.hasAttribute?.('cfi-inert')) return FILTER_REJECT
        if (node.nodeType === 1) {
            const { left, right } = mapRect(node.getBoundingClientRect())
            if (left === 0 && right === 0) return FILTER_REJECT
            // no need to check child nodes if it's completely out of view
            if (right < start || left > end) return FILTER_REJECT
            // elements must be completely in view to be considered visible
            // because you can't specify offsets for elements
            if (left >= start && right <= end) return FILTER_ACCEPT
            // Allow leaf or replaced elements that do not contain text
            // (e.g. images, svg, video, canvas) to be accepted when partially in view,
            // especially in scrolled mode where long images exceed the viewport.
            const isLeafOrReplaced = /^(?:img|image|svg|video|canvas|audio|object|embed|iframe|hr)$/i.test(name)
                || !node.hasChildNodes()
            if (isLeafOrReplaced && right >= start && left <= end) return FILTER_ACCEPT
        } else {
            // ignore empty text nodes
            if (!node.nodeValue?.trim()) return FILTER_SKIP
            // create range to get rect
            const range = doc.createRange()
            range.selectNodeContents(node)
            const { left, right } = mapRect(range.getBoundingClientRect())
            // it's visible if any part of it is in view
            if (left === 0 && right === 0) return FILTER_REJECT
            if (right >= start && left <= end) return FILTER_ACCEPT
        }
        return FILTER_SKIP
    }
    const walker = doc.createTreeWalker(doc.body, filter, { acceptNode })
    const nodes = []
    for (let node = walker.nextNode(); node; node = walker.nextNode())
        nodes.push(node)

    // we're only interested in the first and last visible nodes
    const from = nodes[0] ?? doc.body
    const to = nodes[nodes.length - 1] ?? from

    // find the offset at which visibility changes
    const startOffset = from.nodeType === 1 ? 0
        : bisectNode(doc, from, (a, b) => {
            const p = mapRect(getBoundingClientRect(a))
            const q = mapRect(getBoundingClientRect(b))
            if (p.right < start && q.left > start) return 0
            return q.left > start ? -1 : 1
        })
    const endOffset = to.nodeType === 1 ? 0
        : bisectNode(doc, to, (a, b) => {
            const p = mapRect(getBoundingClientRect(a))
            const q = mapRect(getBoundingClientRect(b))
            if (p.right < end && q.left > end) return 0
            return q.left > end ? -1 : 1
        })

    const range = doc.createRange()
    if (from.nodeType === 1) {
        if (from === doc.body || !from.parentNode) range.setStart(from, 0)
        else range.setStartBefore(from)
    } else {
        range.setStart(from, startOffset)
    }

    if (to.nodeType === 1) {
        if (to === doc.body || !to.parentNode) range.setEnd(to, from === doc.body ? to.childNodes.length : 0)
        else range.setEndAfter(to)
    } else {
        range.setEnd(to, endOffset)
    }
    return range
}

const selectionIsBackward = sel => {
    const range = document.createRange()
    range.setStart(sel.anchorNode, sel.anchorOffset)
    range.setEnd(sel.focusNode, sel.focusOffset)
    return range.collapsed
}

const setSelectionTo = (target, collapse) => {
    let range
    if (target.startContainer) range = target.cloneRange()
    else if (target.nodeType) {
        range = document.createRange()
        range.selectNode(target)
    }
    if (range) {
        const sel = range.startContainer.ownerDocument?.defaultView.getSelection()
        if (sel) {
            sel.removeAllRanges()
            if (collapse === -1) range.collapse(true)
            else if (collapse === 1) range.collapse()
            sel.addRange(range)
        }
    }
}

// Whether a view's bounding rect overlaps the visible region of its container.
// Used by #syncA11y to mark only the pre-loaded views that lie outside the
// viewport as `aria-hidden`. Views still visible to sighted users (e.g. the
// right column in a dual-page spread that belongs to a different section
// than the left column) stay exposed to assistive tech.
export const isViewVisibleInContainer = (viewRect, containerRect) =>
    viewRect.right > containerRect.left
    && viewRect.left < containerRect.right
    && viewRect.bottom > containerRect.top
    && viewRect.top < containerRect.bottom

export const getDirection = doc => {
    const { defaultView } = doc
    // A view's iframe document can be blank/detached while a section loads or
    // the view is torn down, leaving body null; getComputedStyle(null) then
    // throws "parameter 1 is not of type 'Element'" . Fall back to
    // horizontal-ltr until real content is present.
    if (!defaultView || !doc.body) return { vertical: false, rtl: false }
    let { writingMode, direction } = defaultView.getComputedStyle(doc.body)
    // Some EPUBs set writing-mode on the first child of body instead of body itself
    if (!writingMode || writingMode === 'horizontal-tb') {
        const firstChild = doc.body.querySelector(':scope > :not([cfi-inert])')
        if (firstChild) {
            const childStyle = defaultView.getComputedStyle(firstChild)
            if (childStyle.writingMode === 'vertical-rl'
                || childStyle.writingMode === 'vertical-lr') {
                writingMode = childStyle.writingMode
            }
        }
    }
    const vertical = writingMode === 'vertical-rl'
        || writingMode === 'vertical-lr'
    // `vertical-rl` (Japanese/Chinese vertical) advances columns right-to-left
    // even though its computed `direction` stays `ltr`, so the writing mode
    // itself marks it RTL and page turns follow the horizontal-rtl convention
    // Mirrors getDirection for document writing-mode.
    const rtl = writingMode === 'vertical-rl'
        || doc.body.dir === 'rtl'
        || direction === 'rtl'
        || doc.documentElement.dir === 'rtl'
    return { vertical, rtl }
}

const getBackground = doc => {
    // Blank/detached-document guard.
    if (!doc.defaultView || !doc.body) return ''
    const bodyStyle = doc.defaultView.getComputedStyle(doc.body)
    const style = bodyStyle.backgroundColor === 'rgba(0, 0, 0, 0)'
        && bodyStyle.backgroundImage === 'none'
        ? doc.defaultView.getComputedStyle(doc.documentElement) : bodyStyle
    // WebKit can leave the computed shorthand empty even for a single image.
    if (!style.background && style.backgroundImage && style.backgroundImage !== 'none'
        && !style.backgroundImage.includes(','))
        return `${style.backgroundImage} ${style.backgroundPosition} / ${style.backgroundSize} ${style.backgroundRepeat} ${style.backgroundAttachment} ${style.backgroundColor}`
    return style.background
}

export const getDocumentBackground = getBackground

// Compute the background segments for paginated mode. Each rendered view yields
// one segment positioned so it tracks its content on screen
// (segStart = inset + viewOffset - scrollPos). Because the paginator rebuilds
// these on every scroll, the backgrounds stay glued to the content while the
// user drags a swipe; when two sections with different backgrounds are both on
// screen the seam falls on the real content boundary instead of one flat colour
// spanning the viewport.
//
// Each segment is clamped to the actual content viewport [containerStart,
// containerEnd] so a coloured page stays inside its own rendered area and does
// not bleed into the fixed header/footer rails. `views` is the sorted list of
// { size, bg } with bg already resolved ('' = transparent → no segment).
export const computeBackgroundSegments = (views, scrollPos, bgSize, inset, containerSize) => {
    const containerStart = inset
    const containerEnd = inset + containerSize
    const segments = []
    let offset = 0
    for (const view of views) {
        const segStart = inset + offset - scrollPos
        const segEnd = segStart + view.size
        offset += view.size
        if (segEnd <= 0 || segStart >= bgSize) continue // off screen
        if (!view.bg) continue // transparent → let the host/theme show through
        const start = Math.max(segStart, containerStart)
        const end = Math.min(segEnd, containerEnd)
        if (end <= start) continue // entirely in an outer gutter
        segments.push({ start, size: end - start, bg: view.bg, wash: view.wash })
    }
    return segments
}

// When a host background texture is active (mounted on the reader container as
// `.foliate-viewer::before`), a page whose own background is transparent must
// NOT paint a fill — an opaque fill would occlude the texture. Returns '' (no
// fill, so the texture shows through) for a transparent page under a texture,
// and the resolved colour otherwise. Shared by scrolled-mode view elements and
// paginated-mode segments so both modes treat textures identically.
export const textureAwareBackground = (resolved, hasTexture) => {
    // A page that paints an image (e.g. a cover set via body `background-image`)
    // is NOT transparent — it should occlude the texture, not be dropped. The
    // computed `background` shorthand always serializes the transparent
    // background-*color* first (`rgba(0, 0, 0, 0) url(...) ...`), so the
    // colour-prefix check below would otherwise misclassify a cover as
    // transparent and hide it behind the texture (verified on Android WebView).
    const hasImage = /\burl\(/i.test(resolved ?? '')
    const isTransparent = !hasImage && (!resolved
        || /^\s*(transparent|rgba\(0,\s*0,\s*0,\s*0\))/.test(resolved))
    return hasTexture && isTransparent ? '' : resolved
}

const hasSizedPageBackground = style => style.backgroundRepeat === 'no-repeat'
    && /\burl\(/i.test(style.backgroundImage)
    && (style.backgroundAttachment === 'fixed' || Boolean(style.backgroundSize && style.backgroundSize !== 'auto'))

const paintArtworkWash = (el, wash) => {
    if (wash) el.style.boxShadow = `inset 0 0 0 9999px ${wash}`
    else el.style.removeProperty('box-shadow')
}

// Painted book backgrounds fill their page box instead of tiling the reading
// area: a book-declared `repeat` would otherwise tile across the whole spread,
// wider than the reader's page-width setting. `cover` keeps the aspect ratio
// while filling the box; plain colors are unaffected. Paginated mode only:
// scrolled mode keeps the book background inside the document (see
// syncDocumentBackgroundForFlow) because the iframe canvas is opaque and an
// outer paint would be invisible.
export const paintBookBackground = (el, bg) => {
    el.style.background = bg
    const preserveGeometry = hasSizedPageBackground(el.style)
    el.style.backgroundRepeat = 'no-repeat'
    if (!preserveGeometry) {
        el.style.backgroundPosition = 'center center'
        el.style.backgroundSize = 'cover'
    }
    el.style.backgroundAttachment = 'initial'
}

// Keep each loaded document's own background in sync with the active flow.
// Paginated mode captures the book background onto outer segments, so the
// document body stays blanked; scrolled mode restores the captured background
// into the document itself, where it scrolls naturally at content width.
// `docBackground` is the captured computed shorthand ('' = transparent).
// In scrolled mode `canvasBackground` (the theme's outside-page color) is
// pinned onto <html> with important priority: without an html background the
// body background propagates to the full viewport canvas and fills the whole
// reading area instead of the page column. `pageColor` (dual-color themes)
// paints the centered body column as the book page; ''/undefined keeps the
// legacy transparent body. `transparentCanvas` (phase-4 wallpaper/decoration
// mode) pins a transparent canvas instead so the host-side background and
// decoration surfaces show through: the pinned background-image stays
// non-none purely to keep the body column from propagating to the canvas.
// Runs on every background replace, so flow toggles without a section reload
// still end in the right state — including scrubbing a previous theme's page
// color and canvas pinning when switching flows or themes.
export const syncDocumentBackgroundForFlow = (doc, docBackground, scrolled, canvasBackground, pageColor, transparentCanvas, artworkWash = '') => {
    if (!doc?.body) return
    const html = doc.documentElement
    if (scrolled) {
        if (transparentCanvas) {
            if (html) {
                html.style.setProperty('background-color', 'transparent', 'important')
                html.style.setProperty('background-image', 'linear-gradient(transparent, transparent)', 'important')
            }
        } else {
            if (canvasBackground && html) html.style.setProperty('background-color', canvasBackground, 'important')
            if (html) html.style.removeProperty('background-image')
        }
        const style = doc.body.style
        style.setProperty('background', docBackground || 'none', 'important')
        if (style.backgroundAttachment === 'fixed' && style.backgroundRepeat === 'no-repeat')
            style.setProperty('background-attachment', 'scroll', 'important')
        if (artworkWash && /\burl\(/i.test(docBackground ?? '')) {
            style.setProperty('box-shadow', `inset 0 0 0 9999px ${artworkWash}`, 'important')
        } else {
            style.removeProperty('box-shadow')
        }
        // Use the parsed longhands so gradients and other CSS images count as
        // authored backgrounds even when their base color is transparent.
        const { backgroundColor, backgroundImage } = style
        if (pageColor && (!backgroundImage || backgroundImage === 'none')
            && (!backgroundColor || backgroundColor === 'transparent' || backgroundColor === 'rgba(0, 0, 0, 0)')) {
            style.setProperty('background-color', pageColor, 'important')
        }
        return
    }
    if (html) {
        html.style.removeProperty('background-color')
        html.style.removeProperty('background-image')
    }
    // The paginated surface owns the paper. Keep the iframe body transparent
    // even when we omitted a book background, as for older TXT conversions.
    doc.body.style.setProperty('background', 'none', 'important')
    doc.body.style.removeProperty('box-shadow')
}

const makeMarginals = (length, part) => Array.from({ length }, () => {
    const div = document.createElement('div')
    const child = document.createElement('div')
    div.append(child)
    child.setAttribute('part', part)
    return div
})

const configuredMarginalSlots = configured => ['left', 'center', 'right']
    .filter((_, index) => configured[index]).join(' ')

// Page geometry as custom properties on the section root. The unprefixed names
// are the ones the paginator has always published; the `--bd-` aliases are what
// the reader's injected stylesheet consumes (see
// apps/web/src/reader-core/epub-styles.ts), so `duokan-bleed` and the image
// clamps resolve against the same numbers. Both sets must stay in sync.
export const layoutVars = ({
    vertical, marginTop, marginRight, marginBottom, marginLeft,
    sidePaddingLeft, sidePaddingRight, fullWidth, fullHeight,
    availableWidth, availableHeight,
}) => {
    const top = `${vertical ? marginTop * 1.5 : marginTop}px`
    const right = `${vertical ? marginRight : sidePaddingRight}px`
    const bottom = `${vertical ? marginBottom * 1.5 : marginBottom}px`
    const left = `${vertical ? marginLeft : sidePaddingLeft}px`
    const width = `${Math.trunc(fullWidth)}`
    const height = `${Math.trunc(fullHeight)}`
    return {
        '--page-margin-top': top,
        '--page-margin-right': right,
        '--page-margin-bottom': bottom,
        '--page-margin-left': left,
        '--full-width': width,
        '--full-height': height,
        '--available-width': `${availableWidth}`,
        '--available-height': `${availableHeight}`,
        '--bd-page-margin-top': top,
        '--bd-page-margin-right': right,
        '--bd-page-margin-bottom': bottom,
        '--bd-page-margin-left': left,
        '--bd-full-width': width,
        '--bd-full-height': height,
        '--bd-available-width': `${availableWidth}`,
        '--bd-available-height': `${availableHeight}`,
    }
}

const setStyles = (el, styles) => {
    // el is doc.documentElement, which is null while a view's document is blank
    // or detached mid-render/teardown. Nothing to style then.
    if (!el) return
    const { style } = el
    for (const [k, v] of Object.entries(styles)) style.setProperty(k, v)
}

const setStylesImportant = (el, styles) => {
    if (!el) return
    const { style } = el
    for (const [k, v] of Object.entries(styles)) style.setProperty(k, v, 'important')
}

class View {
    #observer = new ResizeObserver(() => this.expand())
    #element = document.createElement('div')
    #iframe = document.createElement('iframe')
    #pageSurfaces = document.createElement('div')
    #pageSurfaceKey
    #contentRange = document.createRange()
    #overlayer
    #vertical = false
    #rtl = false
    #column = true
    #size
    #columnCount = 1
    #layout = {}
    #contentPages = 0
    #cover
    #bgImageSize = null
    #scrolledContentSize = 0
    #scrolledNaturalSize = 0
    #scrolledFloor = 0
    // elements carrying a `duokan-bleed` (detected once, then trusted) and the
    // subset whose top bleed was cancelled because they do not open a section
    #bleeding = new WeakSet()
    #bleedTopClamped = new WeakSet()
    #disposeDynamicResources
    #cancelLoad = null
    fontReady = Promise.resolve()
    constructor({ container, onExpand }) {
        this.container = container
        this.onExpand = onExpand
        this.#iframe.setAttribute('part', 'filter')
        this.#pageSurfaces.className = 'page-surfaces'
        this.#pageSurfaces.setAttribute('aria-hidden', 'true')
        if (container.pageSurfaceBackgrounds) this.#element.append(this.#pageSurfaces)
        this.#element.append(this.#iframe)
        Object.assign(this.#element.style, {
            boxSizing: 'content-box',
            position: 'relative',
            overflow: 'hidden',
            flex: '0 0 auto',
            width: '100%', height: '100%',
            display: 'flex',
            justifyContent: 'flex-start',
            alignItems: 'center',
        })
        Object.assign(this.#iframe.style, {
            position: 'relative',
            overflow: 'hidden',
            border: '0',
            visibility: 'hidden',
            width: '100%', height: '100%',
        })
        // `allow-scripts` is needed for events because of WebKit bug
        // https://bugs.webkit.org/show_bug.cgi?id=218086
        this.#iframe.setAttribute('sandbox', 'allow-same-origin allow-scripts')
        if (container.hasAttribute('native-inline-media')) this.#iframe.allowFullscreen = true
        this.#iframe.setAttribute('scrolling', 'no')
    }
    get element() {
        return this.#element
    }
    get document() {
        return this.#iframe.contentDocument
    }
    get contentPages() {
        return this.#contentPages
    }
    get fullscreenCover() {
        return Boolean(this.#cover)
    }
    paintPageSurfaces(background, wash = '') {
        const { width, height, columnCount } = this.#layout
        if (!this.#column || !width || !height || !this.#contentPages) {
            if (this.#pageSurfaceKey !== undefined) {
                this.#pageSurfaces.style.background = ''
                this.#pageSurfaces.replaceChildren()
            }
            this.#pageSurfaceKey = undefined
            return
        }
        const pageWidth = this.#vertical ? width : width / columnCount
        const pageHeight = this.#vertical ? height / columnCount : height
        const key = [background, wash, pageWidth, pageHeight, this.#contentPages, this.#vertical].join('|')
        if (key !== this.#pageSurfaceKey) {
            this.#pageSurfaceKey = key
            const surface = this.#pageSurfaces
            surface.style.background = background
            if (!surface.style.backgroundImage || surface.style.backgroundImage === 'none') {
                this.#pageSurfaces.replaceChildren()
                return
            }
            surface.style.background = ''
            const pages = Array.from({ length: this.#contentPages }, (_, index) => {
                const page = document.createElement('div')
                page.className = 'page-surface'
                page.style.width = `${pageWidth}px`
                page.style.height = `${pageHeight}px`
                page.style[this.#vertical ? 'top' : 'inset-inline-start'] =
                    `${index * (this.#vertical ? pageHeight : pageWidth)}px`
                paintBookBackground(page, background)
                paintArtworkWash(page, wash)
                if (this.container.nativePageSurfaces && /^(?:100%(?: auto)?|auto 100%)$/.test(page.style.backgroundSize))
                    page.style.backgroundSize = 'cover'
                return page
            })
            this.#pageSurfaces.replaceChildren(...pages)
        }
    }
    refreshContent() {
        const doc = this.document
        if (!doc?.body) return
        this.#contentRange.selectNodeContents(doc.body)
        this.expand()
    }
    async load(src, data, afterLoad, beforeRender, observeDynamicResources) {
        if (typeof src !== 'string') throw new Error(`${src} is not string`)
        return new Promise((resolve, reject) => {
            // Iframe `load` can be lost (e.g. the view was inserted into a
            // detached subtree); without a bound the whole navigation hangs.
            // Reject so the caller's error/finally paths settle the pending
            // indicator instead of spinning forever.
            let settled = false
            const finish = error => {
                if (settled) return
                settled = true
                clearTimeout(timer)
                this.#cancelLoad = null
                this.#iframe.removeEventListener('load', onLoad)
                if (error) reject(error)
                else resolve()
            }
            const timer = setTimeout(() => finish(new Error('Section display timed out')), 10000)
            const onLoad = () => { void loadDocument().then(() => finish(), finish) }
            const loadDocument = async () => {
                const doc = this.document
                // afterLoad reports whether the section is still current. A
                // superseded load skips the style injection, and showing that
                // frame would paint the section with the book's own CSS only
                // (no theme, no reader typography). Keep it hidden instead:
                // the caller destroys the stale view right after.
                if (afterLoad?.(doc) === false || settled || this.document !== doc) return
                const fontLayoutReady = this.container.prepareSectionFont?.(doc)
                this.#disposeDynamicResources?.()
                this.#disposeDynamicResources = observeDynamicResources?.(doc, { prepareImages: true }) ?? null
                const imagesReady = this.#disposeDynamicResources?.imagesReady
                // An earlier illustration can move the saved anchor even
                // when the destination page contains only text.
                let imageTimer
                const imageLayoutReady = imagesReady && Promise.race([
                    imagesReady,
                    new Promise(resolve => { imageTimer = setTimeout(resolve, 200) }),
                ]).finally(() => clearTimeout(imageTimer))

                this.#iframe.setAttribute('aria-label', doc.title)
                const { vertical, rtl } = getDirection(doc)
                const isTxt = this.container?.getAttribute('book-format') === 'txt'
                this.docBackground = isTxt ? '' : getBackground(doc)
                doc.body.toggleAttribute('data-bd-page-background',
                    !isTxt && hasSizedPageBackground(doc.defaultView.getComputedStyle(doc.body)))
                doc.body.style.background = 'none'
                if (doc.documentElement.hasAttribute('data-duokan-page-fullscreen')) {
                    const images = doc.body.querySelectorAll('img, svg')
                    if (images.length === 1 && doc.defaultView.getComputedStyle(images[0]).display !== 'none'
                        && (images[0].localName === 'svg'
                            || images[0].hasAttribute('src') || images[0].hasAttribute('srcset')))
                        this.#cover = images[0]
                }
                // Resolve the body background image's natural size BEFORE the
                // first render so the scrolled-mode view is sized to fit it
                // from the start. Sizing it lazily — expanding only once the
                // image loads — grows the view *after* navigation has already
                // scrolled to it. On reopen that growth lands above the saved
                // position (e.g. a preloaded previous section's full-page
                // illustration) and, with no reliable cross-iframe scroll
                // anchoring on WebKit, drifts the viewport to the chapter
                // start. Awaiting a local EPUB resource here is near-instant.
                let bgRendered = false
                const bgUrl = this.docBackground
                    ?.match(/url\(["']?([^"')]+)["']?\)/)?.[1]
                if (bgUrl && !this.container.noBackground) {
                    const img = new Image()
                    let resolveWait
                    const waited = new Promise(res => { resolveWait = res })
                    img.onload = () => {
                        this.#bgImageSize = {
                            width: img.naturalWidth,
                            height: img.naturalHeight,
                        }
                        // If the image only resolves after this view has
                        // already rendered (slower than the bounded wait
                        // below), grow to fit it now — the original lazy path,
                        // kept as a fallback rather than the norm.
                        if (bgRendered && !this.#column && this.document === doc) this.expand()
                        resolveWait()
                    }
                    // A missing or broken image just renders without the
                    // background, exactly as before.
                    img.onerror = () => resolveWait()
                    img.src = bgUrl
                    // Bound the wait so a missing, broken, or hung image (one
                    // that fires neither load nor error) can never block the
                    // section from rendering. Text-first: let the glyphs paint,
                    // then grow the view if the image arrives late.
                    let timer
                    await Promise.race([
                        waited,
                        new Promise(res => { timer = setTimeout(res, 200) }),
                    ])
                    clearTimeout(timer)
                }
                if (imageLayoutReady) await imageLayoutReady
                if (fontLayoutReady) await fontLayoutReady
                // Awaiting images yields control, so the view may
                // have been torn down or reloaded meanwhile — don't render into
                // a stale document.
                if (settled || this.document !== doc) return

                this.#vertical = vertical
                this.#rtl = rtl

                this.#contentRange.selectNodeContents(doc.body)
                const layout = beforeRender?.({ vertical, rtl })
                this.render(layout)
                if (this.#cover) await this.#decodeCover()
                if (settled || this.document !== doc) return
                this.#iframe.style.visibility = 'visible'
                bgRendered = true
                this.#observer.observe(doc.body)

                // Firefox does not always notify the resize observer after a font load.
                this.fontReady = doc.fonts.ready.then(() => this.expand())
            }
            this.#cancelLoad = () => finish(new DOMException('Reader view was destroyed', 'AbortError'))
            this.#iframe.addEventListener('load', onLoad, { once: true })
            if (data) {
                this.#iframe.srcdoc = data
            } else {
                this.#iframe.src = src
            }
        })
    }
    render(layout) {
        if (!layout || !this.document?.documentElement) return
        this.#column = layout.flow !== 'scrolled'
        this.#layout = layout
        if (this.#cover) this.#layoutCover()
        else if (this.#column) this.columnize(layout)
        else this.scrolled(layout)
    }
    #layoutCover() {
        const { width, height, columnCount } = this.#layout
        const doc = this.document
        const cover = this.#cover
        const pageWidth = this.#column && !this.#vertical ? width / columnCount : width
        const pageHeight = this.#column && this.#vertical ? height / columnCount : height
        this.#contentPages = 1
        this.#element.style.padding = '0'
        const horizontalPaging = this.#column !== this.#vertical
        this.#element.style.width = horizontalPaging ? `${pageWidth}px` : '100%'
        this.#element.style.height = horizontalPaging ? '100%' : `${pageHeight}px`
        this.#iframe.style.width = '100%'
        this.#iframe.style.height = '100%'
        setStylesImportant(doc.documentElement, {
            position: 'relative', width: '100%', height: '100%',
            padding: '0', margin: '0', overflow: 'hidden', 'column-width': 'auto',
            'background-color': '#000',
        })
        setStylesImportant(doc.body, { margin: '0', padding: '0', position: 'static' })
        // A positioned legacy wrapper would otherwise become the cover's containing block.
        for (let ancestor = cover.parentElement; ancestor && ancestor !== doc.body; ancestor = ancestor.parentElement)
            setStylesImportant(ancestor, { position: 'static' })
        setStylesImportant(cover, {
            position: 'absolute', inset: '0', width: '100%', height: '100%',
            'max-width': 'none', 'max-height': 'none', margin: '0', padding: '0',
            'object-fit': this.container.nativePageSurfaces ? 'cover' : 'contain',
            'background-color': '#000',
        })
        const image = cover.localName === 'svg' ? cover.querySelector('image:only-child') : cover
        if (!image) {
            if (this.container.nativePageSurfaces) cover.setAttribute('preserveAspectRatio', 'xMidYMid slice')
            return
        }
        if (image !== cover) {
            // The authored SVG viewBox describes the standard raster, not its tall variant.
            cover.removeAttribute('viewBox')
            setStylesImportant(image, { x: '0', y: '0', width: '100%', height: '100%' })
            image.setAttribute('preserveAspectRatio', this.container.nativePageSurfaces ? 'xMidYMid slice' : 'xMidYMid meet')
        }
        const original = image.getAttribute('data-duokan-src') ?? this.#coverSource(image)
        const slim = image.getAttribute('data-duokan-slim-src')
        if (original && slim) {
            image.setAttribute('data-duokan-src', original)
            this.#setCoverSource(image, pageHeight / pageWidth > 1.7 ? slim : original)
        }
    }
    #coverSource(image) {
        return image.localName === 'img' ? image.getAttribute('src')
            : image.getAttribute('href') ?? image.getAttributeNS('http://www.w3.org/1999/xlink', 'href')
    }
    #setCoverSource(image, source) {
        if (this.#coverSource(image) === source) return
        image.setAttribute(image.localName === 'img' ? 'src' : 'href', source)
    }
    async #decodeCover() {
        const cover = this.#cover
        const image = cover.localName === 'svg' ? cover.querySelector('image:only-child') : cover
        if (!image) return
        const decode = () => {
            if (image === cover) return cover.decode()
            const probe = new Image()
            probe.src = this.#coverSource(image) ?? ''
            return probe.decode()
        }
        try {
            await decode()
        } catch (error) {
            const original = image.getAttribute('data-duokan-src')
            if (!original || original === this.#coverSource(image)) throw error
            image.removeAttribute('data-duokan-slim-src')
            this.#setCoverSource(image, original)
            await decode()
        }
    }
    scrolled({ width, height, marginTop, marginRight, marginBottom, marginLeft, safeAreaTop = 0, safeAreaBottom = 0, gap, columnWidth }) {
        const vertical = this.#vertical
        const doc = this.document
        setStylesImportant(doc.documentElement, {
            'box-sizing': 'border-box',
            'column-width': 'auto',
            'height': 'auto',
            'width': 'auto',
        })
        const sidePaddingLeft = marginLeft / 2 + gap / 2
        const sidePaddingRight = marginRight / 2 + gap / 2
        const nativeLayout = this.container.nativePageSurfaces
        const availableWidth = Math.trunc(nativeLayout
            ? width - sidePaddingLeft - sidePaddingRight : width - marginLeft - marginRight)
        const availableHeight = Math.trunc(height - marginTop - marginBottom)
        setStylesImportant(doc.body, {
            [vertical ? 'max-height' : 'max-width']: `${columnWidth}px`,
            'margin': 'auto',
            // Prevent position:absolute/fixed on body from coupling its
            // size to the iframe, which causes diverging expand() loops
            'position': 'static',
        })
        const centeredCard = !vertical
            && doc.body.offsetWidth > 0
            && doc.body.offsetWidth < width - sidePaddingLeft - sidePaddingRight - 1
        setStyles(doc.documentElement, {
            '--bd-safe-area-top': `${safeAreaTop}px`,
            '--bd-safe-area-bottom': `${safeAreaBottom}px`,
            'padding': vertical
                ? `${marginTop * 1.5}px ${nativeLayout ? sidePaddingRight : 0}px ${marginBottom * 1.5}px ${nativeLayout ? sidePaddingLeft : 0}px`
                : `0px ${sidePaddingRight}px 0px ${sidePaddingLeft}px`,
            ...layoutVars({
                vertical, marginTop, marginRight, marginBottom, marginLeft,
                sidePaddingLeft, sidePaddingRight,
                fullWidth: width, fullHeight: height,
                availableWidth, availableHeight,
            }),
            ...(centeredCard
                ? { '--bd-page-margin-left': '0px', '--bd-page-margin-right': '0px' }
                : null),
        })
        this.setImageSize(availableWidth, availableHeight)
        this.expand()
    }
    columnize({ width, height, marginTop, marginRight, marginBottom, marginLeft, gap, columnWidth, columnCount }) {
        const vertical = this.#vertical
        this.#size = vertical ? height : width
        this.#columnCount = columnCount || 1

        const doc = this.document
        this.#scrolledFloor = 0
        doc.body.style.removeProperty('min-height')
        doc.body.style.removeProperty('min-width')
        const horizontalColumnGap = columnCount > 1 ? (marginLeft + marginRight) / 4 + gap / 2 : (marginLeft + marginRight) / 2 + gap
        const sidePaddingLeft = columnCount > 1 ? marginLeft / 4 + gap / 4 : marginLeft / 2 + gap / 2
        const sidePaddingRight = columnCount > 1 ? marginRight / 4 + gap / 4 : marginRight / 2 + gap / 2
        setStylesImportant(doc.documentElement, {
            'box-sizing': 'border-box',
            'column-width': `${Math.trunc(columnWidth)}px`,
            'column-gap': vertical ? `${(marginTop + marginBottom) * 1.5}px` : `${horizontalColumnGap}px`,
            'column-fill': 'auto',
            ...(vertical
                ? { 'width': `${width}px` }
                : { 'height': `${height}px` }),
            'overflow': 'hidden',
            // force wrap long words
            'overflow-wrap': 'break-word',
            // reset some potentially problematic props
            'position': 'static', 'border': '0', 'margin': '0',
            'max-height': 'none', 'max-width': 'none',
            'min-height': 'none', 'min-width': 'none',
            // fix glyph clipping in WebKit
            '-webkit-line-box-contain': 'block glyphs replaced',
        })
        const availableWidth = vertical
            ? Math.trunc(width - marginLeft / 2 - marginRight / 2 - gap)
            : Math.trunc(width / this.#columnCount)
        const availableHeight = vertical
            ? Math.trunc(height / this.#columnCount)
            : Math.trunc(height - marginTop - marginBottom)
        setStyles(doc.documentElement, {
            'padding': vertical
                ? `${marginTop * 1.5}px ${marginRight}px ${marginBottom * 1.5}px ${marginLeft}px`
                : `${marginTop}px ${sidePaddingRight}px ${marginBottom}px ${sidePaddingLeft}px`,
            ...layoutVars({
                vertical, marginTop, marginRight, marginBottom, marginLeft,
                sidePaddingLeft, sidePaddingRight,
                fullWidth: availableWidth, fullHeight: availableHeight,
                availableWidth, availableHeight,
            }),
        })
        setStylesImportant(doc.body, {
            'max-height': 'none',
            'max-width': 'none',
            'margin': '0',
            // Prevent position:absolute/fixed on body from coupling its
            // size to the iframe, which causes diverging expand() loops
            'position': 'static',
        })
        this.setImageSize(availableWidth, availableHeight)
        this.#demoteUnfragmentableBoxes(availableHeight)
        this.expand()
    }
    // Atomic inline-level boxes (inline-block / inline-flex / inline-grid /
    // inline-table) cannot be fragmented across columns. When an EPUB declares
    // such a display on a tall block container, the box overflows the page and
    // every column past the first is clipped, so whole sections silently vanish
    // (e.g. a chapter that jumps straight to its references). Detect the
    // vertical overflow this causes in paginated mode and demote the offending
    // boxes to their fragmentable block-level equivalents so the content
    // paginates normally. The querySelectorAll scan only runs when the document
    // actually overflows its column, which is the (rare) bug case.
    #demoteUnfragmentableBoxes(availableHeight) {
        const doc = this.document
        const root = doc?.documentElement
        if (!root || root.scrollHeight <= root.clientHeight + 1) return
        const view = doc.defaultView
        const fragmentable = {
            'inline-block': 'block',
            'inline-flex': 'flex',
            'inline-grid': 'grid',
            'inline-table': 'table',
        }
        for (const el of doc.body.querySelectorAll('*')) {
            const replacement = fragmentable[view.getComputedStyle(el).display]
            if (replacement && el.getBoundingClientRect().height > availableHeight)
                setStylesImportant(el, { display: replacement })
        }
    }
    setImageSize(availableWidth, availableHeight) {
        const { width, height, marginTop, marginRight, marginBottom, marginLeft } = this.#layout
        const vertical = this.#vertical
        const doc = this.document
        const pageFitwindow = doc.documentElement.hasAttribute('data-duokan-page-fitwindow')
        const applyFitwindow = pageFitwindow && this.#column
        if (applyFitwindow && doc.body) {
            setStylesImportant(doc.body, {
                display: 'flex',
                'flex-direction': 'column',
                'justify-content': 'center',
                'align-items': 'center',
                'min-height': `${availableHeight}px`,
            })
        } else if (pageFitwindow && doc.body) {
            for (const prop of ['display', 'flex-direction', 'justify-content', 'align-items', 'min-height']) {
                doc.body.style.removeProperty(prop)
            }
        }
        for (const el of doc.body.querySelectorAll('img, svg, video')) {
            // clear previous inline constraints so we read CSS-authored values,
            // not stale pixel values from a previous resize (#3634)
            el.style.removeProperty('max-width')
            el.style.removeProperty('max-height')
            // preserve max size if they are already set in CSS
            const computed = doc.defaultView.getComputedStyle(el)
            let { maxHeight, maxWidth } = computed
            if (parseInt(maxWidth) > availableWidth) {
                maxWidth = `${availableWidth}px`
            }
            if (parseInt(maxHeight) > availableHeight) {
                maxHeight = `${availableHeight}px`
            }
            // A `duokan-bleed` element is meant to be wider than the page box, so
            // the width clamp below has to stand down for it. A top bleed only
            // pins to the screen edge for an element that opens its section.
            const bleeding = this.#isBleeding(el, computed)
            if (bleeding && (this.#bleedTopClamped.has(el) || parseFloat(computed.marginTop) < -0.5))
                this.#clampBleedTop(el)
            // Some books put the bleed on a heading or logo wrapper rather than its image.
            for (let wrapper = el.parentElement; wrapper && wrapper !== doc.body; wrapper = wrapper.parentElement) {
                const style = doc.defaultView.getComputedStyle(wrapper)
                if (!style.getPropertyValue('--bd-bleed').trim()) continue
                if (this.#bleedTopClamped.has(wrapper)
                    || (parseFloat(style.marginTop) < -0.5 && this.#isBleeding(wrapper, style)))
                    this.#clampBleedTop(wrapper)
            }
            setStylesImportant(el, {
                'max-height': vertical
                    ? (maxHeight !== 'none' && maxHeight !== '0px' ? maxHeight : '100%')
                    : `${height - marginTop - marginBottom}px`,
                'max-width': bleeding
                    ? 'none'
                    : vertical
                        ? `${width - marginLeft - marginRight}px`
                        : (maxWidth !== 'none' && maxWidth !== '0px' ? maxWidth : '100%'),
                'object-fit': 'contain',
                'page-break-inside': 'avoid',
                'break-inside': 'avoid',
                'box-sizing': 'border-box',
            })
            if (applyFitwindow) {
                setStylesImportant(el, {
                    width: 'auto',
                    height: 'auto',
                    margin: 'auto',
                })
            }
        }
    }
    // `duokan-bleed` enlarges an element past the page box; the stylesheet marks
    // it with `--bd-bleed` and the negative margin confirms the marker belongs
    // to this element rather than to an ancestor (custom properties inherit).
    #isBleeding(el, computed) {
        if (this.#bleeding.has(el)) return true
        if (!computed.getPropertyValue('--bd-bleed').trim()) return false
        const negative = ['marginTop', 'marginLeft', 'marginRight']
            .some(side => Number.parseFloat(computed[side]) < -0.5)
        if (!negative) return false
        this.#bleeding.add(el)
        return true
    }
    // Duokan pins a bleeding element to the screen edge, which leaves no space
    // above it at all. Only an element that opens its section can do that; a
    // mid-page negative top margin would drag the image over the content (or the
    // previous page) above it, so it degrades to plain zero spacing.
    #clampBleedTop(el) {
        if (this.#opensSection(el)) {
            if (this.#bleedTopClamped.has(el)) {
                el.style.removeProperty('margin-top')
                this.#bleedTopClamped.delete(el)
            }
            return
        }
        this.#bleedTopClamped.add(el)
        setStylesImportant(el, { 'margin-top': '0px' })
    }
    #opensSection(el) {
        const { body } = this.document
        let node = el
        while (node && node !== body) {
            if (node.previousElementSibling) return false
            node = node.parentElement
        }
        return node === body
    }
    get #zoom() {
        // Safari does not zoom the client rects, while Chrome, Edge and Firefox does
        if (/^((?!chrome|android).)*AppleWebKit/i.test(navigator.userAgent) && !window.chrome) {
            return window.getComputedStyle(this.document.body).zoom || 1.0
        }
        return 1.0
    }
    expand() {
        if (!this.document?.documentElement) return
        if (this.#cover) {
            this.onExpand()
            return
        }
        const { documentElement } = this.document
        const previousPages = this.#contentPages
        if (this.#column) {
            const side = this.#vertical ? 'height' : 'width'
            const otherSide = this.#vertical ? 'width' : 'height'
            const contentRect = this.#contentRange.getBoundingClientRect()
            const rootRect = documentElement.getBoundingClientRect()
            // offset caused by column break at the start of the page
            // which seem to be supported only by WebKit and only for horizontal writing
            const contentStart = this.#vertical ? 0
                : this.#rtl ? rootRect.right - contentRect.right : contentRect.left - rootRect.left
            const contentSize = (contentStart + contentRect[side]) * this.#zoom
            // Size content by individual columns, not full spreads.
            // This allows adjacent sections to share a spread when a
            // section doesn't fill all available columns.
            const columnSize = this.#size / this.#columnCount
            const pageCount = Math.ceil(contentSize / columnSize)
            this.#contentPages = pageCount
            const expandedSize = pageCount * columnSize
            this.#element.style.padding = '0'
            this.#iframe.style[side] = `${expandedSize}px`
            this.#element.style[side] = `${expandedSize}px`
            this.#iframe.style[otherSide] = '100%'
            this.#element.style[otherSide] = '100%'
            // One column per "page" — overflow columns extend into adjacent pages
            documentElement.style[side] = `${columnSize}px`
            if (this.#overlayer) {
                this.#overlayer.element.style.margin = '0'
                this.#overlayer.element.style.left = '0'
                this.#overlayer.element.style.top = '0'
                this.#overlayer.element.style[side] = `${expandedSize}px`
                this.#overlayer.element.style[otherSide] = '100%'
                this.#overlayer.redraw()
            }
        } else {
            const side = this.#vertical ? 'width' : 'height'
            const otherSide = this.#vertical ? 'height' : 'width'
            // Apply the cross-axis width BEFORE measuring: the fresh iframe
            // still has its ~300px default width, and sizing the
            // image-background view against that undersizes the box for good
            // (the background image is then clipped to the short view).
            // The reads below force the reflow, so they see the final width.
            this.#element.style.padding = '0'
            this.#iframe.style[otherSide] = '100%'
            this.#element.style[otherSide] = '100%'
            // Our own floor from a previous pass must not pin the measurement:
            // width changes (sidebar toggle, window resize) have to shrink the
            // box again too, not just grow it.
            const bodyEl = this.document?.body
            if (bodyEl) {
                bodyEl.style.removeProperty('min-height')
                bodyEl.style.removeProperty('min-width')
            }
            const contentSize = documentElement.getBoundingClientRect()[side]
            let naturalSize = contentSize
            // If the section has a background image, ensure the view is
            // at least as large as the image scaled to fit the cross axis.
            // The image paints at body width (background-size: 100% auto), so
            // scale against the body — the view element is wider and would
            // leave a blank gap below the image.
            // Only expand a scrolled section to the full scaled background image
            // height when the section has no DOM text at all (an image-only
            // plate or poster whose content is baked into the background);
            // pages with even a short title/caption over a decorative paper
            // texture stay bounded to text/viewport height.
            const textLength = bodyEl?.textContent?.replace(/\s+/g, '').length ?? 0
            if (this.#bgImageSize && textLength === 0) {
                const crossSize = (bodyEl?.getBoundingClientRect()?.[otherSide] ?? 0)
                    || this.#element.getBoundingClientRect()[otherSide]
                if (crossSize > 0) {
                    const { width: imgW, height: imgH } = this.#bgImageSize
                    const scaledSize = this.#vertical
                        ? imgW * crossSize / imgH
                        : imgH * crossSize / imgW
                    naturalSize = Math.max(naturalSize, scaledSize)
                }
            } else if (this.#bgImageSize) {
                const viewportSize = (this.#vertical ? this.#layout.width : this.#layout.height) || 0
                if (viewportSize > 0) naturalSize = Math.max(naturalSize, viewportSize)
            }
            this.#scrolledContentSize = contentSize
            this.#scrolledNaturalSize = naturalSize
            this.#applyScrolledSize()
        }
        this.onExpand(this.#contentPages !== previousPages)
    }
    get scrolledNaturalSize() {
        if (this.#cover) return (this.#vertical ? this.#layout?.width : this.#layout?.height) || 0
        return this.#scrolledNaturalSize
    }
    setScrolledFloor(floor) {
        const next = Number.isFinite(floor) && floor > 0 ? floor : 0
        if (Math.abs(next - this.#scrolledFloor) < 0.5) return
        this.#scrolledFloor = next
        if (!this.#column && !this.#cover && this.document?.documentElement) {
            this.#applyScrolledSize()
        }
    }
    #applyScrolledSize() {
        const side = this.#vertical ? 'width' : 'height'
        const otherSide = this.#vertical ? 'height' : 'width'
        const bodyEl = this.document?.body
        const expandedSize = Math.max(this.#scrolledNaturalSize, this.#scrolledFloor)
        this.#iframe.style[side] = `${expandedSize}px`
        this.#element.style[side] = `${expandedSize}px`
        // A background image or scrolled viewport floor can exceed the text
        // height. The in-document background paints the body box, so without
        // this the page color or illustration is cut off at the content height
        // even though the view is tall enough. Only grows: min-height never
        // shrinks real content, and re-expands converge because the floor
        // above is cleared first.
        if (bodyEl) {
            if (expandedSize > this.#scrolledContentSize) {
                let minSize = expandedSize
                const computed = this.document.defaultView?.getComputedStyle(bodyEl)
                if (computed?.boxSizing === 'content-box') {
                    const extra = this.#vertical
                        ? parseFloat(computed.paddingLeft) + parseFloat(computed.paddingRight)
                            + parseFloat(computed.borderLeftWidth) + parseFloat(computed.borderRightWidth)
                        : parseFloat(computed.paddingTop) + parseFloat(computed.paddingBottom)
                            + parseFloat(computed.borderTopWidth) + parseFloat(computed.borderBottomWidth)
                    if (Number.isFinite(extra) && extra > 0) minSize = Math.max(0, expandedSize - extra)
                }
                setStyles(bodyEl, this.#vertical
                    ? { 'min-width': `${minSize}px` }
                    : { 'min-height': `${minSize}px` })
            } else {
                bodyEl.style.removeProperty('min-height')
                bodyEl.style.removeProperty('min-width')
            }
        }
        if (this.#overlayer) {
            this.#overlayer.element.style.margin = '0'
            this.#overlayer.element.style.left = '0'
            this.#overlayer.element.style.top = '0'
            this.#overlayer.element.style[side] = `${expandedSize}px`
            this.#overlayer.element.style[otherSide] = '100%'
            this.#overlayer.redraw()
        }
    }
    set overlayer(overlayer) {
        this.#overlayer = overlayer
        this.#element.append(overlayer.element)
    }
    get overlayer() {
        return this.#overlayer
    }
    #loupeEl = null
    #loupeScaler = null
    #loupeCursor = null
    // Show a magnifier loupe inside the iframe document.
    // winX/winY are in main-window (screen) coordinates.
    showLoupe(winX, winY, { isVertical, color, gap, margin, radius, magnification }) {
        const doc = this.document
        if (!doc) return

        const frameRect = this.#iframe.getBoundingClientRect()
        // Cursor in iframe-viewport coordinates.
        const vpX = winX - frameRect.left
        const vpY = winY - frameRect.top

        // Cursor in document coordinates (accounts for scroll).
        const scrollX = doc.scrollingElement?.scrollLeft ?? 0
        const scrollY = doc.scrollingElement?.scrollTop ?? 0
        const docX = vpX + scrollX
        const docY = vpY + scrollY

        const MAGNIFICATION = magnification
        const MARGIN = margin

        // Capsule dimensions: elongated along the reading direction.
        // For horizontal text the capsule is wider; for vertical it is taller.
        const shortSide = radius * 2
        const longSide  = Math.round(radius * 3.6)
        const loupeW = isVertical ? shortSide : longSide
        const loupeH = isVertical ? longSide  : shortSide
        const halfW = loupeW / 2
        const halfH = loupeH / 2
        const borderRadius = shortSide / 2  // fully rounded ends

        // Position loupe above the cursor (or to the left for vertical text).
        const GAP = gap
        let loupeLeft = isVertical ? vpX - loupeW - GAP : vpX - halfW
        let loupeTop  = isVertical ? vpY - halfH        : vpY - loupeH - GAP
        loupeLeft = Math.max(MARGIN, Math.min(loupeLeft, frameRect.width  - loupeW - MARGIN))
        loupeTop  = Math.max(MARGIN, Math.min(loupeTop,  frameRect.height - loupeH - MARGIN))

        // CSS-transform math: map document point (docX, docY) to loupe centre.
        //   visual_pos = offset + coord × MAGNIFICATION = halfW (or halfH)
        //   ⟹ offset = half − coord × MAGNIFICATION
        const offsetX = halfW - docX * MAGNIFICATION
        const offsetY = halfH - docY * MAGNIFICATION

        // Build loupe DOM structure once; cache it across hide/show cycles so
        // the expensive body clone is not repeated on every drag start.
        if (!this.#loupeEl || !this.#loupeEl.isConnected) {
            this.#loupeEl = doc.createElement('div')

            // Clone the live body once — inside the iframe the epub's CSS
            // variables, @font-face fonts, and styles apply automatically.
            const bodyClone = doc.body.cloneNode(true)

            // Wrap the clone in a div that replicates documentElement's inline
            // styles (column-width, column-gap, padding, height, etc.) so text
            // flows with the same column layout as the original document.
            const htmlWrapper = doc.createElement('div')
            htmlWrapper.style.cssText = doc.documentElement.style.cssText
            // expand() constrains documentElement's page-axis dimension to one
            // page size (width for horizontal, height for vertical).  Override
            // with the full scroll dimension so all columns are rendered.
            if (this.#vertical)
                htmlWrapper.style.height = `${doc.documentElement.scrollHeight}px`
            else
                htmlWrapper.style.width = `${doc.documentElement.scrollWidth}px`
            htmlWrapper.appendChild(bodyClone)

            this.#loupeScaler = doc.createElement('div')
            this.#loupeScaler.appendChild(htmlWrapper)

            const cursorLen = Math.round(shortSide * 0.44)
            this.#loupeCursor = doc.createElement('div')
            this.#loupeCursor.style.cssText = isVertical
                ? `position:absolute;left:calc(50% - ${cursorLen / 2}px);top:50%;`
                + `margin-top:-1px;width:${cursorLen}px;height:2px;background:${color};pointer-events:none;z-index:1;box-sizing:border-box;`
                : `position:absolute;left:50%;top:calc(50% - ${cursorLen / 2}px);`
                + `margin-left:-1px;width:2px;height:${cursorLen}px;background:${color};pointer-events:none;z-index:1;box-sizing:border-box;`

            this.#loupeEl.appendChild(this.#loupeScaler)
            this.#loupeEl.appendChild(this.#loupeCursor)
            doc.documentElement.appendChild(this.#loupeEl)

            // Static loupe shell styles (set once).
            this.#loupeEl.style.cssText = `
                position: absolute;
                width: ${loupeW}px;
                height: ${loupeH}px;
                border-radius: ${borderRadius}px;
                overflow: hidden;
                border: 2.5px solid ${color};
                box-shadow: 0 6px 24px rgba(0,0,0,0.28);
                background-color: var(--theme-bg-color);
                z-index: 9999;
                pointer-events: none;
                user-select: none;
                box-sizing: border-box;
                contain: strict;
            `

            // Static scaler styles (set once; only left/top change per move).
            this.#loupeScaler.style.cssText = `
                position: absolute;
                transform: scale(${MAGNIFICATION});
                transform-origin: 0 0;
                pointer-events: none;
            `
        }

        // Ensure visible (hideLoupe hides via CSS instead of removing).
        this.#loupeEl.style.display = ''

        // Update only the dynamic position values (fast path on every move).
        this.#loupeScaler.style.left = `${offsetX}px`
        this.#loupeScaler.style.top = `${offsetY}px`
        this.#loupeScaler.style.width = `${doc.documentElement.scrollWidth}px`
        this.#loupeScaler.style.height = `${doc.documentElement.scrollHeight}px`
        this.#loupeEl.style.left = `${loupeLeft + scrollX}px`
        this.#loupeEl.style.top = `${loupeTop + scrollY}px`

        // Cut a capsule-shaped hole in the overlayer so highlights don't paint
        // over the loupe.
        if (this.#overlayer) {
            const overlayerRect = this.#overlayer.element.getBoundingClientRect()
            const dx = frameRect.left - overlayerRect.left
            const dy = frameRect.top - overlayerRect.top

            const pad = 3
            const cx = loupeLeft + halfW + dx
            const cy = loupeTop + halfH + dy

            this.#overlayer.setHole(cx, cy, loupeW + pad * 2, loupeH + pad * 2, borderRadius + pad)
        }
    }
    hideLoupe() {
        // Hide via CSS instead of removing — keeps the cached body clone so
        // the next showLoupe call skips the expensive cloneNode(true).
        if (this.#loupeEl) {
            this.#loupeEl.style.display = 'none'
        }
        if (this.#overlayer)
            this.#overlayer.clearHole()
    }
    destroyLoupe() {
        if (this.#loupeEl) {
            this.#loupeEl.remove()
            this.#loupeEl = null
            this.#loupeScaler = null
            this.#loupeCursor = null
        }
        if (this.#overlayer)
            this.#overlayer.clearHole()
    }
    destroy() {
        this.#cancelLoad?.()
        this.#cancelLoad = null
        this.#disposeDynamicResources?.()
        this.#disposeDynamicResources = null
        if (this.document?.body) this.#observer.unobserve(this.document.body)
        this.destroyLoupe()
    }
}

// NOTE: everything here assumes the so-called "negative scroll type" for RTL
export class Paginator extends HTMLElement {
    static observedAttributes = [
        'flow', 'gap', 'gutter', 'top-margin', 'bottom-margin',
        'margin-top', 'margin-bottom', 'margin-left', 'margin-right',
        'background-color', 'scrolled-page-color', 'scrolled-outside-color', 'show-header', 'show-footer', 'animated',
        'snap-turn', 'continuous',
        'max-inline-size', 'max-block-size', 'max-column-count',
        'no-preload', 'no-background', 'no-continuous-scroll',
    ]
    #root = this.attachShadow({ mode: 'open' })
    #observer = new ResizeObserver(() => this.render())
    #top
    #background
    #decoration
    #outsideStyle
    #container
    #header
    #footer
    #nativeGutterLimit
    #headerText = ['', '', '']
    #footerText = ['', '', '']
    #headerConfigured = false
    #footerConfigured = false
    #views = new Map() // Map<sectionIndex, View>
    #primaryIndex = -1
    #vertical = false
    #rtl = false
    #marginTop = 0
    #marginBottom = 0
    #anchor = 0 // anchor view to a fraction (0-1), Range, or Element
    #justAnchored = false
    #justAnchoredPosition = 0
    #locked = false // while true, prevent any further navigation
    #nativePagePreviewing = false
    #styles
    #styleMap = new WeakMap()
    #mediaQuery = matchMedia('(prefers-color-scheme: dark)')
    #mediaQueryListener
    #scrollBounds
    #touchState
    #touchScrolled
    #lastVisibleRange
    #selectionPosition = 0
    #selectionDrag = new SelectionDrag({
        enabled: () => !this.scrolled,
        start: () => { this.#selectionPosition = this.containerPosition },
        rtl: () => this.#rtl,
        bounds: () => this.#container.getBoundingClientRect(),
        visible: doc => {
            const entry = this.#sortedViews.find(([, view]) => view.document === doc)
            if (!entry) return
            const [index, view] = entry
            const offset = this.#getViewOffset(index)
            return getVisibleRange(doc, this.#renderedStart - offset,
                this.#renderedEnd - offset, this.#getRectMapper(view))
        },
        turn: async (doc, direction) => {
            const entry = this.#sortedViews.find(([, view]) => view.document === doc)
            if (!entry || this.scrolled || this.#locked) return false
            const [index, view] = entry
            // Native autoscroll may have written an offset before its queued
            // scroll event restores it. Step from the gesture's owned position.
            const page = Math.floor(Math.abs(this.#selectionPosition) / this.size + 0.5) + direction
            const offset = this.#getViewOffset(index)
            const end = offset + view.contentPages * this.size / this.columnCount
            if (page < 0 || page >= this.#renderedPages
                || page * this.size >= end - 1
                || (page + 1) * this.size <= offset + 1) return false
            this.#locked = true
            try {
                this.#selectionPosition = this.size * (this.#rtl && !this.#vertical ? -page : page)
                await this.#scrollToPage(page, 'selection-drag', false)
                return true
            } finally {
                this.#locked = false
            }
        },
    })
    #scrollLocked = false
    #lastScrollPosition = null
    #lastScrollDirection = null
    #backwardEdgePending = false
    #backwardWheelIntent = 0
    #continuousBufferTimer = null
    #snapTurn = false
    #snapNavigating = false
    #snapDirection = 0
    #snapDrainUntil = 0
    #snapLockPosition = null
    #wheelAccum = 0
    #autoSnapAccum = 0
    #snapCooldownUntil = 0
    #pageWheelAccum = 0
    #pageWheelCooldownUntil = 0
    #isAnimating = false
    // Generation counter for slideTurnAnimation: a newer vertical page turn
    // bumps it so an in-flight two-phase slide stops touching the DOM.
    #slideTurnId = 0
    // Horizontal drag offset (px) applied to the views while a finger tracks
    // a page turn on a vertical book; consumed as the slide's start position
    // when the turn commits, or settled back to 0 when it doesn't.
    #dragTranslateX = 0
    // Active finger-tracked layered turn: a paused view
    // transition whose animations are scrubbed by the drag.
    #vtDrag = null
    // A released layered turn still owns the global View Transition until its
    // commit/cancel cleanup and terminal lifecycle event complete.
    #vtFinishing = null
    #vtProgrammatic = null
    #vtNamedHost = null
    // Snapshot of the invariant inputs #replaceBackground needs (theme/texture
    // style, background+container geometry, per-view size+colour). Set once when
    // a scroll animation starts so the per-frame repaint reuses it instead of
    // forcing a fresh style+layout read every frame; null when not animating.
    #bgAnimContext = null
    #filling = false // true while #fillVisibleArea is running
    #fillGeneration = 0
    #fillPromise = null // tracks in-progress #fillVisibleArea for awaiting
    #einkPreloadTimer = null
    #einkPreload = null
    #pageBufferTimer
    #pageBufferLoad
    #pageBufferSource
    #pageBufferAttempts = new Set()
    #pageBufferActive = true
    // A post-navigation fill that found no layout yet (size 0) leaves this set
    // instead of silently doing nothing; the next expand/resize consumes it
    // once with a position-preserving fill so a short first section does not
    // leave a half-empty spread until the user paginates.
    #fillDeferred = false
    #stabilizing = false // true while #display is stabilizing layout
    #rendered = false // true after first #display completes
    // A navigation may be superseded while a section or adjacent preload is
    // still loading. Only the newest navigation may reveal or re-anchor DOM.
    #displayGeneration = 0
    #positioningSection = false
    #navigationController = null
    #lastLayout = null // cached layout from the last #beforeRender call
    #flowSwitchFrame = null
    // Cache of section index → vertical (boolean). Populated as views
    // are loaded so we can check direction *before* loading a section.
    #directionCache = new Map()
    static SNAP_DELTA_THRESHOLD = 150
    static SNAP_COOLDOWN = 600
    static SNAP_DRAIN_DURATION = 350
    static PAGE_WHEEL_THRESHOLD = 40
    static PAGE_WHEEL_COOLDOWN = 200
    constructor() {
        super()
        this.#root.innerHTML = `<style>
        :host {
            display: block;
            container-type: size;
        }
        :host, #top {
            box-sizing: border-box;
            position: relative;
            overflow: hidden;
            width: 100%;
            height: 100%;
        }
        #top {
            --_gap: 7%;
            --_margin-top: 48px;
            --_margin-right: 48px;
            --_margin-bottom: 48px;
            --_margin-left: 48px;
            --_safe-top: var(--bd-safe-area-top, env(safe-area-inset-top, 0px));
            --_safe-right: var(--bd-safe-area-right, env(safe-area-inset-right, 0px));
            --_safe-bottom: var(--bd-safe-area-bottom, env(safe-area-inset-bottom, 0px));
            --_safe-left: var(--bd-safe-area-left, env(safe-area-inset-left, 0px));
            --_max-inline-size: 720px;
            --_max-block-size: 1440px;
            --_max-column-count: 2;
            --_max-column-count-portrait: var(--_max-column-count);
            --_max-column-count-spread: var(--_max-column-count);
            --_half-gap: calc(var(--_gap) / 2);
            display: grid;
            position: relative;
            background-color: var(--_background-color, Canvas);
            grid-template-columns: minmax(0, 1fr);
            grid-template-rows:
                0px
                minmax(0, 1fr)
                calc(var(--_safe-bottom) + var(--_margin-bottom));
            &.vertical {
                --_max-column-count-spread: var(--_max-column-count-portrait);
            }
            @container (orientation: portrait) {
                & {
                    --_max-column-count-spread: var(--_max-column-count-portrait);
                }
                &.vertical {
                    --_max-column-count-spread: var(--_max-column-count);
                }
            }
        }
        #background {
            grid-column: 1 / -1;
            grid-row: 2;
            position: relative;
            overflow: hidden;
        }
        #container {
            grid-column: 1 / -1;
            grid-row: 2;
            overflow: hidden;
            display: flex;
            flex-direction: row;
            transition: opacity 50ms ease-in;
        }
        /* The native overlay captures this layer and owns the turn animation. */
        :host([native-page-curl]) #container {
            transition: none;
        }
        :host([page-surfaces]) #top {
            grid-template-rows: 0 minmax(0, 1fr) 0 !important;
        }
        :host([page-surfaces][flow="scrolled"]) #container {
            padding-block: 0;
        }
        .page-surfaces, .page-surface {
            position: absolute;
            inset: 0;
            pointer-events: none;
        }
        .page-surface {
            inset-inline-end: auto;
            inset-block-end: auto;
        }
        #container.vertical {
            flex-direction: column;
        }
        /* Apple WebKit (iOS/macOS) composites large, persistent layers without
           the ~1s Blink freeze Android Chromium hits at high DPR (the reason
           these promotion hints were dropped and rafAnimateScroll was added).
           When the host opts in, restore persistent compositor layers for the
           container and each view so the GPU cssAnimateScroll page-turn stays
           smooth on 120Hz ProMotion instead of promoting a layer on-demand
           every turn. Paginated mode only; scrolled mode does
           its own compositing below. */
        :host([gpu-composite]:not([flow="scrolled"])) #container,
        :host([gpu-composite]:not([flow="scrolled"])) #container > * {
            transform: translateZ(0);
        }
        :host([flow="scrolled"]) #container {
            grid-column: 1 / -1;
            grid-row: 2;
            overflow: auto;
            overflow-anchor: auto;
            flex-direction: column;
            /* Composite the scroll container so its scrollbar repaints on the
               compositor thread; the main-thread scrollbar fails to
               re-invalidate after content-size changes (adjacent-section
               preloading right after open), so on Windows' always-on
               scrollbars it vanishes shortly after the book opens
               Scoped to scrolled mode to leave the paginated
               page-turn path un-composited. */
            transform: translateZ(0);
            padding-top: max(var(--_margin-top), calc(var(--_header-band, 0px) + var(--_safe-top)));
            padding-bottom: max(var(--_margin-bottom), calc(var(--_footer-band, 0px) + var(--_safe-bottom)));
            box-sizing: border-box;
        }
        :host([flow="scrolled"]:not([show-header])) #container {
            padding-top: var(--_margin-top);
        }
        :host([flow="scrolled"]:not([show-footer])) #container {
            padding-bottom: var(--_margin-bottom);
        }
        :host([flow="scrolled"]) #container.vertical {
            flex-direction: row;
        }
        :is(#header, #footer) {
            grid-column: 1 / -1;
            z-index: 1;
            display: grid;
            grid-template-areas: "left center right";
            grid-template-columns: minmax(0, 1fr) minmax(0, 1.8fr) minmax(0, 1fr);
            gap: 12px;
            direction: ltr;
            box-sizing: border-box;
            padding: 0 max(16px, min(28px, var(--_gutter, 16px)));
        }
        :is(#header, #footer)[data-slots="left"] { grid-template: "left" auto / minmax(0, 1fr); }
        :is(#header, #footer)[data-slots="center"] { grid-template: "center" auto / minmax(0, 1fr); }
        :is(#header, #footer)[data-slots="right"] { grid-template: "right" auto / minmax(0, 1fr); }
        :is(#header, #footer)[data-slots="left right"] {
            grid-template: "left right" auto / repeat(2, minmax(0, 1fr));
        }
        /* Reserve equal side tracks so a one-sided field cannot shift the center. */
        :is(#header, #footer):is([data-slots="left center"], [data-slots="center right"]) {
            grid-template-columns: minmax(0, 1fr) minmax(0, 3fr) minmax(0, 1fr);
        }
        :is(#header, #footer) > :first-child { grid-area: left; }
        :is(#header, #footer) > :nth-child(2) { grid-area: center; }
        :is(#header, #footer) > :last-child { grid-area: right; }
        :is(#header, #footer)[data-slots]:not([data-slots~="left"]) > :first-child,
        :is(#header, #footer)[data-slots]:not([data-slots~="center"]) > :nth-child(2),
        :is(#header, #footer)[data-slots]:not([data-slots~="right"]) > :last-child {
            display: none;
        }
        :host([flow="scrolled"]) #top {
            grid-template-rows: 0 minmax(0, 1fr) 0;
        }
        :host([flow="scrolled"]) :is(#header, #footer) {
            position: absolute;
            left: 0;
            right: 0;
            z-index: 2;
            height: auto;
            min-height: 0;
            padding: 0 max(16px, min(28px, var(--_gutter, 16px)));
            pointer-events: none;
        }
        :host([flow="scrolled"]) #header { top: var(--_safe-top); }
        :host([flow="scrolled"]) #footer { bottom: 0; }
        :host([page-surfaces][flow="scrolled"]) #top[data-header-active] #header {
            top: 0;
            left: 0;
            right: 0;
            padding: calc(var(--_safe-top) + 2px) max(12px, var(--_safe-right)) 16px max(12px, var(--_safe-left));
            background: linear-gradient(
                to bottom,
                var(--_scrolled-page-bg, var(--_background-color, Canvas)) calc(100% - 16px),
                color-mix(in srgb, var(--_scrolled-page-bg, var(--_background-color, Canvas)) 70%, transparent) calc(100% - 7px),
                transparent
            );
        }
        :host([page-surfaces][flow="scrolled"]) #top[data-footer-active] #footer {
            bottom: 0;
            left: 0;
            right: 0;
            padding: 16px max(12px, var(--_safe-right)) max(2px, calc(var(--_safe-bottom) - 4px)) max(12px, var(--_safe-left));
            background: linear-gradient(
                to top,
                var(--_scrolled-page-bg, var(--_background-color, Canvas)) calc(100% - 16px),
                color-mix(in srgb, var(--_scrolled-page-bg, var(--_background-color, Canvas)) 70%, transparent) calc(100% - 7px),
                transparent
            );
        }
        :host([flow="scrolled"]) :is(#header, #footer) > * {
            pointer-events: none;
            padding: 0;
        }
        :host([flow="scrolled"]) #footer > * { padding-bottom: var(--_safe-bottom); }
        :host([flow="scrolled"]) :is(#header, #footer) > * > *:empty {
            display: none;
        }
        :host([flow="scrolled"]) :is(#header, #footer) > * > * {
            display: inline-block;
            width: auto;
            max-width: 100%;
            padding: 2px 5px;
            border-radius: 3px;
            background: var(--_marginal-bg, var(--_background-color, Canvas));
            color: color-mix(in srgb, currentColor 65%, var(--_marginal-bg, var(--_background-color, Canvas)));
            opacity: 1;
        }
        :host([flow="scrolled"]) :is(#header, #footer) > :nth-child(2) > *,
        :host([flow="scrolled"]) :is(#header, #footer) > * > [data-surface="page"] {
            --_marginal-bg: var(--_scrolled-page-bg, var(--_background-color, Canvas));
        }
        :host([flow="scrolled"]) :is(#header, #footer) > * > [data-surface="outside"] {
            --_marginal-bg: var(--_scrolled-outside-bg, var(--_background-color, Canvas));
        }
        :host([flow="scrolled"]) #header > :first-child,
        :host([flow="scrolled"]) #header > :last-child,
        :host([flow="scrolled"]) #footer > :first-child,
        :host([flow="scrolled"]) #footer > :last-child {
            justify-content: flex-end;
        }
        :host([flow="scrolled"]) :is(#header, #footer) > :first-child { justify-content: flex-start; }
        :host([flow="scrolled"]) :is(#header, #footer) > :nth-child(2) { justify-content: center; }
        :host([show-header]:not([flow="scrolled"])) #top {
            grid-template-rows:
                calc(var(--_safe-top) + max(var(--_margin-top), var(--_header-band, 0px)))
                minmax(0, 1fr)
                calc(var(--_safe-bottom) + max(var(--_margin-bottom), var(--_footer-band, 0px)));
        }
        :host([show-footer]:not([show-header]):not([flow="scrolled"])) #top {
            grid-template-rows:
                0px
                minmax(0, 1fr)
                calc(var(--_safe-bottom) + max(var(--_margin-bottom), var(--_footer-band, 0px)));
        }
        :host(:not([flow="scrolled"])) #top[data-page-fullscreen] {
            background-color: #000;
        }
        :host(:not([flow="scrolled"])) #top[data-page-fullscreen] :is(#header, #footer) {
            visibility: hidden;
            pointer-events: none;
        }
        #header {
            grid-row: 1;
            height: calc(var(--_safe-top) + max(var(--_margin-top), var(--_header-band, 0px)));
        }
        #footer {
            grid-row: 3;
            height: calc(var(--_safe-bottom) + max(var(--_margin-bottom), var(--_footer-band, 0px)));
        }
        :host(:not([show-header])) #header {
            display: none;
        }
        :host(:not([show-footer])) #footer {
            display: none;
        }
        :host([show-header]) #top[data-header-active] { --_header-band: var(--_marginal-band, 32px); }
        :host([show-footer]) #top[data-footer-active] { --_footer-band: var(--_marginal-band, 32px); }
        :host([flow="scrolled"][show-footer]) #top[data-footer-active] { --_footer-band: var(--_marginal-band, 32px); }
        :is(#header, #footer) > * {
            display: flex;
            align-items: center;
            min-width: 0;
            padding: 0;
        }
        #header > * {
            align-items: center;
            padding-top: calc(2px + var(--_safe-top));
            padding-bottom: 4px;
        }
        #footer > * {
            align-items: center;
            padding-top: 4px;
            padding-bottom: calc(2px + var(--_safe-bottom));
        }
        :is(#header, #footer) > * > * {
            width: 100%;
            overflow: hidden;
            white-space: nowrap;
            text-overflow: ellipsis;
            text-align: center;
            font-size: var(--_marginal-font-size, clamp(11px, 0.72em, 13px));
            font-variant-numeric: tabular-nums;
            letter-spacing: 0.01em;
            opacity: .65;
        }
        :is(#header, #footer) > :first-child > * {
            text-align: left;
        }
        :is(#header, #footer) > :last-child > * {
            text-align: right;
        }
        /* Phase-4 theme decoration surface: hosts the reader theme's
           image-bearing outside CSS behind the (transparent) section canvases.
           Pointer-transparent, hidden outside scrolled flow. */
        #decoration {
            grid-column: 1 / -1;
            grid-row: 2;
            position: relative;
            overflow: hidden;
            pointer-events: none;
            display: none;
        }
        :host([flow="scrolled"]) #top[data-outside-gutters] #decoration {
            display: block;
        }
        :host([page-surfaces]) :is(#header, #footer) {
            position: absolute;
            left: max(12px, var(--_safe-left));
            right: max(12px, var(--_safe-right));
            z-index: 2;
            height: auto;
            padding: 0;
            pointer-events: none;
            background: transparent;
            transition: opacity 140ms ease, visibility 140ms ease;
        }
        :host([page-surfaces]) #header { top: calc(var(--_safe-top) + 2px); }
        :host([page-surfaces]) #footer { bottom: max(2px, calc(var(--_safe-bottom) - 4px)); }
        :host([page-surfaces]) :is(#header, #footer) > * { padding: 0; justify-content: center; }
        :host([page-surfaces]) :is(#header, #footer) > :first-child { justify-content: flex-start; }
        :host([page-surfaces]) :is(#header, #footer) > :last-child { justify-content: flex-end; }
        :host([page-surfaces]) :is(#header, #footer) > * > * {
            width: auto;
            max-width: 100%;
            padding: 0;
            background: transparent;
            color: inherit;
            font-size: var(--_marginal-font-size, 12px);
            line-height: 1.4;
            text-shadow: 0 0 4px var(--_background-color, Canvas);
        }
        :host([page-surfaces]) #top[data-cover-marginals-hidden] :is(#header, #footer) {
            opacity: 0;
            visibility: hidden;
        }
        @media (prefers-reduced-motion: reduce) {
            :host([page-surfaces]) :is(#header, #footer) { transition: none; }
        }
        </style>
        <div id="top">
            <div id="background" part="filter"></div>
            <div id="decoration"></div>
            <div id="header"></div>
            <div id="container" part="container"></div>
            <div id="footer"></div>
        </div>
        `

        this.#top = this.#root.getElementById('top')
        this.#background = this.#root.getElementById('background')
        this.#decoration = this.#root.getElementById('decoration')
        this.#outsideStyle = document.createElement('style')
        this.#decoration.append(this.#outsideStyle)
        this.#container = this.#root.getElementById('container')
        this.#header = this.#root.getElementById('header')
        this.#footer = this.#root.getElementById('footer')

        this.#observer.observe(this.#container)
        const debouncedScroll = debounce(() => {
            if (this.#nativePagePreviewing || this.#stabilizing || (this.scrolled && this.#isAnimating)) return
            if (this.#justAnchored) {
                if (Math.abs(this.containerPosition - this.#justAnchoredPosition) < 1) return
                this.#justAnchored = false
            }
            this.#afterScroll(this.scrolled ? 'scroll' : 'container-scroll')
        }, 250)
        this.#container.addEventListener('scroll', () => {
            if (this.#nativePagePreviewing) return
            if (this.#selectionDrag.active
                && Math.abs(this.containerPosition - this.#selectionPosition) > 0.5) {
                this.containerPosition = this.#selectionPosition
                return
            }
            if (this.#snapLockPosition != null && this.#snapTurn && !this.#continuous
                && Math.abs(this.containerPosition - this.#snapLockPosition) > 0.5) {
                if (Date.now() < this.#snapDrainUntil) {
                    this.containerPosition = this.#snapLockPosition
                    return
                }
                this.#snapLockPosition = null
            }
            if (this.scrolled || !this.#isAnimating) this.dispatchEvent(new Event('scroll'))
            if (this.scrolled) {
                const position = this.#renderedStart
                const previous = this.#lastScrollPosition
                this.#lastScrollPosition = position
                if (previous != null && position !== previous) {
                    const direction = position > previous ? 1 : -1
                    this.#lastScrollDirection = direction
                    if (direction > 0) {
                        this.#backwardEdgePending = false
                        this.#backwardWheelIntent = 0
                        this.#clearContinuousBufferTimer()
                    } else if (this.#continuous && position <= 0) {
                        this.#scheduleBackwardBuffer()
                    }
                }
            }
            // Only the legacy background segments need to follow scroll offsets.
            if (!this.scrolled && !this.#isAnimating && !this.pageSurfaceBackgrounds) this.#replaceBackground()
            // Preload forward when fewer than minPages ahead. Skip while a finger
            // drag is in progress: loading a section runs columnize/expand on the
            // main thread, which drops frames mid-swipe. The buffer
            // is still 4+ pages deep during a one-page drag, and the scroll that
            // settles the gesture re-fires this with the finger already up, so the
            // top-up just moves off the active drag instead of being skipped.
            if (!this.#usesPageBuffer && !this.noPreload && !this.noContinuousScroll && !this.#filling
                && !this.#stabilizing && !this.#touchScrolled) {
                const eink = this.hasAttribute('eink') && !this.scrolled
                if (eink) this.#scheduleEinkPreload()
                const pagesAhead = this.size > 0
                    ? Math.floor((this.#renderedViewSize - this.#renderedEnd) / this.size)
                    : 0
                if (!eink && pagesAhead < 5) {
                    const sorted = this.#sortedViews
                    const lastIndex = sorted[sorted.length - 1]?.[0]
                    if (lastIndex != null) {
                        const nextIdx = this.#adjacentIndex(1, lastIndex)
                        if (nextIdx != null && !this.#views.has(nextIdx) && this.#isSameDirection(nextIdx)) {
                            const fillId = ++this.#fillGeneration
                            this.#filling = true
                            this.#fillPromise = this.#loadAdjacentSection(nextIdx)
                                .finally(() => {
                                    if (this.#fillGeneration !== fillId) return
                                    this.#filling = false
                                    this.dispatchEvent(new Event('stabilized'))
                                })
                        }
                    }
                }
            }
            debouncedScroll()
        })

        const opts = { passive: false }
        this.addEventListener('touchstart', this.#onTouchStart.bind(this), opts)
        this.addEventListener('touchmove', this.#onTouchMove.bind(this), opts)
        this.addEventListener('touchend', this.#onTouchEnd.bind(this))
        this.addEventListener('touchcancel', this.#onTouchCancel.bind(this))
        this.addEventListener('wheel', e => this.#onWheel(e), { passive: false })
        this.addEventListener('load', ({ detail: { doc } }) => {
            doc.addEventListener('touchstart', this.#onTouchStart.bind(this), opts)
            doc.addEventListener('touchmove', this.#onTouchMove.bind(this), opts)
            doc.addEventListener('touchend', this.#onTouchEnd.bind(this))
            doc.addEventListener('touchcancel', this.#onTouchCancel.bind(this))
            doc.addEventListener('wheel', e => {
                this.dispatchEvent(new CustomEvent('docwheel', { bubbles: true, composed: true }))
                this.#onWheel(e)
            }, { passive: false })
            doc.addEventListener('keydown', e => {
                const target = e.target
                const isEditable = target && (target.isContentEditable
                    || /^(INPUT|TEXTAREA|SELECT)$/.test(target.tagName))
                const isNavigationKey = e.key === 'ArrowLeft' || e.key === 'ArrowRight'
                    || e.key === 'ArrowUp' || e.key === 'ArrowDown'
                    || e.key === 'PageUp' || e.key === 'PageDown'
                // Space is intentionally excluded: it never moves the text (the
                // host owns it for playback pause/resume and chrome), so it must
                // not count as a navigation interaction. Reporting it would race
                // a timed auto-reading pause and clear the step countdown.
                if (!isEditable && isNavigationKey)
                    this.dispatchEvent(new CustomEvent('dockeydown', { bubbles: true, composed: true, detail: { key: e.key } }))
                this.#onDocKey(e)
            })
        })

        this.addEventListener('relocate', ({ detail }) => {
            if (detail.reason === 'selection') setSelectionTo(this.#anchor, 0)
            else if (detail.reason === 'navigation') {
                if (this.#anchor === 1) setSelectionTo(detail.range, 1)
                else if (typeof this.#anchor === 'number')
                    setSelectionTo(detail.range, -1)
                else setSelectionTo(this.#anchor, -1)
            }
        })
        this.addEventListener('load', ({ detail: { doc } }) => {
            const entry = this.#sortedViews.find(([, view]) => view.document === doc)
            if (entry) entry[1].selectionDragCleanup = this.#selectionDrag.attach(doc)
            let isKeyboardSelecting = false
            doc.addEventListener('keydown', () => isKeyboardSelecting = true)
            doc.addEventListener('keyup', () => isKeyboardSelecting = false)
            doc.addEventListener('selectionchange', () => {
                if (this.scrolled) return
                const range = this.#lastVisibleRange
                if (!range) return
                const sel = doc.getSelection()
                if (!sel.rangeCount) return
                if (isKeyboardSelecting) {
                    const selRange = sel.getRangeAt(0).cloneRange()
                    const backward = selectionIsBackward(sel)
                    if (!backward) selRange.collapse()
                    this.#scrollToAnchor(selRange)
                }
            })
            doc.addEventListener('focusin', e => {
                if (this.scrolled) return null
                if (this.#container && this.#container.contains(e.target)) {
                    // NOTE: `requestAnimationFrame` is needed in WebKit
                    requestAnimationFrame(() => this.#scrollToAnchor(e.target))
                }
            })
        })

        this.#mediaQueryListener = () => {
            const view = this.#primaryView
            if (!view) return
            this.#replaceBackground()
        }
        this.#mediaQuery.addEventListener('change', this.#mediaQueryListener)
    }
    get #primaryView() {
        return this.#views.get(this.#primaryIndex)
    }
    get #sortedViews() {
        return [...this.#views.entries()].filter(([index]) => index !== this.#pageBufferLoad?.index)
            .sort(([a], [b]) => a - b)
    }
    get primaryIndex() {
        return this.#primaryIndex
    }
    setAttribute(name, value) {
        if (name === 'flow'
            && String(value) !== this.getAttribute('flow')
            && this.#views.size > 0) {
            this.#flushVisibleState()
        }
        super.setAttribute(name, value)
    }
    #flushVisibleState() {
        if (this.#positioningSection || this.#flowSwitchFrame != null) return
        if (this.scrolled && this.#views.size > 1) this.#detectPrimaryView()
        const visible = this.#getVisibleRange()
        if (visible?.range) {
            this.#primaryIndex = visible.index
            this.#anchor = visible.range
        }
    }
    attributeChangedCallback(name, oldValue, value) {
        if (oldValue === value) return
        if (name === 'flow') this.#selectionDrag.stop(true)
        switch (name) {
            case 'flow':
                this.#cancelPageBufferLoad()
                this.#clearContinuousBufferTimer()
                this.#lastScrollPosition = null
                this.#lastScrollDirection = null
                this.#backwardEdgePending = false
                this.#backwardWheelIntent = 0
                if (this.noContinuousScroll) {
                    for (const [i] of this.#views) {
                        if (i !== this.#primaryIndex) this.#destroyView(i)
                    }
                }
                this.#syncScrolledMarginalSurfaces()
                this.render()
                break
            case 'gap':
            case 'gutter':
            case 'top-margin':
            case 'bottom-margin':
            case 'margin-top':
            case 'margin-bottom':
            case 'margin-left':
            case 'margin-right':
            case 'max-block-size':
            case 'max-column-count':
                this.#top.style.setProperty('--_' + (name === 'top-margin'
                    ? 'margin-top' : name === 'bottom-margin' ? 'margin-bottom' : name), value)
                this.render()
                break
            case 'max-inline-size':
                // needs explicit `render()` as it doesn't necessarily resize
                this.#top.style.setProperty('--_' + name, value)
                this.render()
                break
            case 'background-color':
                this.#top.style.setProperty('--_background-color', value || 'Canvas')
                this.#syncScrolledMarginalColors()
                this.#replaceBackground()
                break
            case 'scrolled-page-color':
            case 'scrolled-outside-color':
                this.#syncScrolledMarginalColors()
                this.#replaceBackground()
                break
            case 'show-header':
            case 'show-footer':
                this.render()
                break
            case 'snap-turn':
                this.#snapTurn = value !== null
                this.#wheelAccum = 0
                this.#autoSnapAccum = 0
                this.#snapDrainUntil = 0
                this.#snapLockPosition = null
                break
            case 'continuous':
                this.#clearContinuousBufferTimer()
                this.#lastScrollPosition = this.scrolled ? this.#renderedStart : null
                this.#lastScrollDirection = null
                this.#backwardEdgePending = false
                this.#backwardWheelIntent = 0
                // Switching into continuous mode after the primary section
                // is already rendered must start the same forward fill that
                // #display starts. Without this, the mode flag changes but
                // the renderer remains a single-section view until a later
                // primary-index change happens to trigger #preloadNext.
                if (value !== null && this.#continuous && this.#primaryView
                    && !this.noPreload && !this.noContinuousScroll
                    && !this.#filling) {
                    this.#fillPromise = this.#fillVisibleArea({ reanchor: false })
                }
                break
            case 'no-continuous-scroll':
                if (this.noContinuousScroll) {
                    for (const [i] of this.#views) {
                        if (i !== this.#primaryIndex) this.#destroyView(i)
                    }
                }
                this.#clearContinuousBufferTimer()
                this.#backwardEdgePending = false
                this.#backwardWheelIntent = 0
                // `applyContinuousScroll` removes this attribute after
                // setting `continuous`. Start the fill here because the
                // continuous callback intentionally waits for this guard to
                // clear before loading adjacent sections.
                if (value === null && this.#continuous && this.#primaryView
                    && !this.noPreload && !this.#filling) {
                    this.#fillPromise = this.#fillVisibleArea({ reanchor: false })
                }
                break
        }
    }
    open(book) {
        this.bookDir = book.dir
        this.sections = book.sections
        book.transformTarget?.addEventListener('data', ({ detail }) => {
            if (detail.type !== 'text/css') return
            detail.data = Promise.resolve(detail.data).then(data => data
                // unprefix as most of the props are (only) supported unprefixed
                .replace(/([{\s;])-epub-/gi, '$1')
                // `page-break-*` unsupported in columns; replace with `column-break-*`
                .replace(/page-break-(after|before|inside)\s*:/gi, (_, x) =>
                    `-webkit-column-break-${x}:`)
                .replace(/break-(after|before|inside)\s*:\s*(avoid-)?page/gi, (_, x, y) =>
                    `break-${x}: ${y ?? ''}column`))
        })
    }
    #createView(index, expandHandler) {
        // Destroy existing view for this index if any
        const existing = this.#views.get(index)
        if (existing) {
            existing.destroy()
            this.#container.removeChild(existing.element)
            this.#views.delete(index)
        }
        let view
        view = new View({
            container: this,
            onExpand: pagesChanged => {
                if (this.scrolled) this.#syncScrolledViewportFloor()
                if (pagesChanged && this.pageSurfaceBackgrounds && !this.scrolled) this.#replaceBackground()
                if (expandHandler) {
                    expandHandler(view)
                    return
                }
                // Only the primary view's resize should adjust scroll;
                // non-primary views (preloaded/adjacent) must not scroll
                if (this.#filling || this.#stabilizing || this.scrolled) return
                if (this.pageSurfaceBackgrounds && this.#touchScrolled) return
                if (this.#primaryIndex === index)
                    this.#scrollToAnchor(this.#anchor)
                // Consume a fill deferred for lack of layout: one shot,
                // position-preserving, and self-rearming while size is
                // still 0 so a later expand retries instead of dropping it.
                if (this.#fillDeferred && !this.#filling) {
                    this.#fillDeferred = false
                    this.#fillPromise = this.#fillVisibleArea({ reanchor: false })
                }
            },
        })
        this.#views.set(index, view)
        if (index === this.#pageBufferLoad?.index) {
            Object.assign(view.element.style, { position: 'absolute', opacity: '0' })
            view.element.inert = true
        }
        const nextEntry = this.#sortedViews.find(([i]) => i > index)
        if (nextEntry) this.#container.insertBefore(view.element, nextEntry[1].element)
        else this.#container.append(view.element)
        this.#syncA11y()
        return view
    }
    // Hide off-screen pre-loaded views from the accessibility tree so
    // screen-reader swipe-next does not wander into them (which would land
    // several pages into the next section instead of its first paragraph).
    //
    // Only `aria-hidden` is used — `inert` would also block pointer events
    // and text selection, which breaks visible non-primary views such as
    // the right column of a dual-page spread when each column belongs to
    // a different section .
    //
    // Visible non-primary views stay exposed to assistive tech because a
    // sighted user can read them on the same spread.
    #syncA11y() {
        const containerRect = this.#container.getBoundingClientRect()
        for (const [index, view] of this.#views) {
            const isPrimary = index === this.#primaryIndex
            const isVisible = index !== this.#pageBufferLoad?.index && (isPrimary
                || isViewVisibleInContainer(view.element.getBoundingClientRect(), containerRect))
            if (isVisible) view.element.removeAttribute('aria-hidden')
            else view.element.setAttribute('aria-hidden', 'true')
        }
    }
    #destroyView(index) {
        const view = this.#views.get(index)
        if (!view) return
        view.selectionDragCleanup?.()
        view.destroy()
        this.#container.removeChild(view.element)
        this.#views.delete(index)
        this.sections[index]?.unload?.()
        if (this.scrolled) this.#syncScrolledViewportFloor()
    }
    #syncScrolledViewportFloor() {
        if (!this.scrolled) {
            for (const [, view] of this.#views) view.setScrolledFloor(0)
            return
        }
        const layout = this.#lastLayout
        const viewportSize = (this.#vertical ? layout?.width : layout?.height) || 0
        const entries = this.#sortedViews.filter(([i]) => i !== this.#pageBufferLoad?.index)
        const floors = scrolledViewportFloor(entries.map(([, view]) => view.scrolledNaturalSize), viewportSize)
        for (let i = 0; i < entries.length; i++) {
            entries[i][1].setScrolledFloor(floors[i])
        }
    }
    #destroyAllViews() {
        for (const [index] of this.#views) this.#destroyView(index)
    }
    #clearViewsExcept(keepIndices) {
        for (const [index] of this.#views) {
            if (!keepIndices.has(index)) this.#destroyView(index)
        }
    }
    // Keep only the linear chain of loaded views contiguous with centerIndex
    // so continuous scrolling and edge-based preloading can never skip gaps.
    #pruneToContiguousViews(centerIndex) {
        const keep = new Set([centerIndex])
        for (const dir of [-1, 1]) {
            let current = centerIndex
            while (true) {
                const adjacent = this.#adjacentIndex(dir, current)
                if (adjacent == null || !this.#views.has(adjacent)) break
                keep.add(adjacent)
                current = adjacent
            }
        }
        this.#clearViewsExcept(keep)
    }
    // Check if a section has the same writing direction as current primary.
    // Returns true if same or unknown (not yet cached).
    #isSameDirection(index) {
        if (!this.#directionCache.has(index)) return true
        return this.#directionCache.get(index) === this.#vertical
    }
    // Read the theme/texture style off the primary section's <html> and return a
    // resolver that maps a view's raw background onto the active theme. This is a
    // forced style read (getComputedStyle), so callers in the animation hot path
    // do it once via #computePaginatedBgContext rather than every frame.
    #readBackgroundStyle(doc) {
        const htmlStyle = doc.defaultView.getComputedStyle(doc.documentElement)
        const themeBgColor = htmlStyle.getPropertyValue('--theme-bg-color')
            || htmlStyle.getPropertyValue('--bd-theme-bg')
            || this.getAttribute('background-color')
            || ''
        const overrideColor = htmlStyle.getPropertyValue('--override-color') === 'true'
        const bgTextureId = htmlStyle.getPropertyValue('--bg-texture-id')
            || this.getAttribute('wallpaper-url')
            || (this.style ? this.style.getPropertyValue('--bg-texture-id') : '')
        const isDarkMode = htmlStyle.getPropertyValue('color-scheme') === 'dark'
        const fallbackBg = themeBgColor || ''
        const hasTexture = !!bgTextureId && bgTextureId !== 'none'
        const artworkWash = isDarkMode && themeBgColor
            ? `color-mix(in srgb, ${themeBgColor} 72%, transparent)`
            : ''
        const washFor = (background) => artworkWash && /\burl\(/i.test(background ?? '') ? artworkWash : ''

        const resolveBackground = (background) => {
            const isTransparent = !background || /^(?:transparent|rgba\(0,\s*0,\s*0,\s*0\))$/i.test(background.trim())
            if (isTransparent) return hasTexture ? '' : fallbackBg
            if (/\burl\(/i.test(background)) return background
            if (themeBgColor) {
                const parsed = background.split(/\s(?=(?:url|rgb|hsl|#[0-9a-fA-F]{3,6}))/)
                if ((isDarkMode || overrideColor) && (bgTextureId === 'none' || !bgTextureId)) {
                    parsed[0] = themeBgColor
                }
                return parsed.join(' ')
            }
            return background
        }
        return { fallbackBg, hasTexture, washFor, resolveBackground }
    }
    // Snapshot every input #paintPaginatedBackground needs that stays constant for
    // the duration of a scroll animation: the theme/texture style, the
    // background+container geometry, and each rendered view's size and resolved
    // background. Returns null when there is nothing to paint (no primary doc,
    // backgrounds disabled, or scrolled mode). Built once per animation so the
    // per-frame repaint never re-runs getComputedStyle or one
    // getBoundingClientRect per view — those forced reads, multiplied by the views
    // preloaded at a chapter boundary, are what dropped frames mid-swipe
    #computePaginatedBgContext() {
        const doc = this.#primaryView?.document
        if (!doc?.documentElement) return null
        if (this.noBackground) return null
        if (this.scrolled || this.pageSurfaceBackgrounds) return null
        const { fallbackBg, hasTexture, washFor, resolveBackground } = this.#readBackgroundStyle(doc)
        const bgRect = this.#background.getBoundingClientRect()
        const containerRect = this.#container.getBoundingClientRect()
        const startEdge = this.#vertical ? 'top' : 'left'
        const bgSize = bgRect[this.sideProp]
        const inset = containerRect[startEdge] - bgRect[startEdge]
        const containerSize = containerRect[this.sideProp]
        const views = this.#sortedViews.map(([, view]) => ({
            size: view.element.getBoundingClientRect()[this.sideProp],
            bg: textureAwareBackground(resolveBackground(view.docBackground), hasTexture),
            wash: washFor(view.docBackground),
        }))
        return { fallbackBg, hasTexture, bgSize, inset, containerSize, views }
    }
    // Paint one full-bleed background segment per rendered view from a previously
    // computed context, positioned so each tracks its content on screen at the
    // given scroll position. Rebuilding on every scroll keeps the backgrounds
    // glued to the content during a swipe drag — so when two sections with
    // different backgrounds are both visible, each half shows its own colour
    // instead of one flat colour flashing across the viewport. Only writes layout
    // (no reads), so it is safe to run every animation frame.
    #paintPaginatedBackground(ctx, atPosition) {
        // Reset any inline backgrounds left over from a previous mode so the
        // host's texture isn't occluded after toggling.
        this.#background.style.background = ''
        for (const [, view] of this.#sortedViews) {
            view.element.style.background = ''
            syncDocumentBackgroundForFlow(view.document, view.docBackground, false)
        }
        const scrollPos = Math.abs(atPosition ?? this.#renderedStart)
        const segments = computeBackgroundSegments(
            ctx.views, scrollPos, ctx.bgSize, ctx.inset, ctx.containerSize)

        this.#syncPageFullscreen(atPosition)
        this.#background.innerHTML = ''
        this.#background.style.display = ''
        this.#top.style.backgroundColor = ctx.hasTexture ? 'transparent' : ''
        // Under a texture, leave the container transparent so the host texture
        // shows through the gaps a transparent page no longer fills.
        this.#background.style.background = ctx.hasTexture ? '' : ctx.fallbackBg

        const posProp = this.#vertical ? 'top' : 'left'
        const sizeProp = this.#vertical ? 'height' : 'width'
        const crossPosProp = this.#vertical ? 'left' : 'top'
        const crossSizeProp = this.#vertical ? 'width' : 'height'
        for (const { start, size, bg, wash } of segments) {
            if (!bg && ctx.hasTexture) continue
            const seg = document.createElement('div')
            seg.style.position = 'absolute'
            seg.style[posProp] = `${start}px`
            seg.style[sizeProp] = `${size}px`
            seg.style[crossPosProp] = '0'
            seg.style[crossSizeProp] = '100%'
            paintBookBackground(seg, bg)
            paintArtworkWash(seg, wash)
            this.#background.appendChild(seg)
        }
    }
    // Update the #background grid so each column shows the correct section's
    // background. Pass atPosition to pre-compute for a destination scroll
    // position (e.g. before an animation starts). During a scroll animation the
    // invariant context is snapshotted in #bgAnimContext and reused here so the
    // per-frame repaint stays read-free.
    #replaceBackground(atPosition) {
        const doc = this.#primaryView?.document
        if (!doc?.documentElement) return
        if (this.noBackground) return

        if (this.pageSurfaceBackgrounds && !this.scrolled) {
            if (atPosition !== undefined || this.#isAnimating || this.#touchScrolled) return
            const { fallbackBg, hasTexture, washFor, resolveBackground } = this.#readBackgroundStyle(doc)
            this.#background.style.background = hasTexture ? '' : fallbackBg
            this.#background.replaceChildren()
            this.#top.style.backgroundColor = hasTexture ? 'transparent' : ''
            for (const [, view] of this.#sortedViews) {
                syncDocumentBackgroundForFlow(view.document, view.docBackground, false)
                const artwork = textureAwareBackground(resolveBackground(view.docBackground), hasTexture)
                view.paintPageSurfaces(artwork, washFor(view.docBackground))
            }
            return
        }

        if (this.scrolled) {
            // In scrolled mode the book background lives inside the document
            // itself: the iframe canvas is opaque, so an outer paint on the
            // view element would be invisible (image-background chapters
            // rendered blank). The canvas color comes from the paginator's own
            // `background-color` attribute (the reader theme), never the
            // unset `--theme-bg-color` variable, so it is always available.
            // Dual-color themes (phase-1 rolling book page) split that canvas:
            // `scrolled-outside-color` paints the area outside the centered
            // page column, and `scrolled-page-color` paints the column itself;
            // absent attributes keep the single-color canvas.
            // Phase-4 wallpaper: `scrolled-outside-image` (a temporary blob
            // URL) layers over the outside color on the host-side background,
            // and the section canvases turn transparent so it shows on both
            // sides of the page column. A failed image load falls back to the
            // outside color painted underneath.
            const { hasTexture, washFor, resolveBackground } = this.#readBackgroundStyle(doc)
            const canvasBg = this.getAttribute('background-color') ?? ''
            const outsideBg = this.getAttribute('scrolled-outside-color') || canvasBg
            const outsideImage = this.getAttribute('scrolled-outside-image') || ''
            const transparentCanvas = Boolean(outsideImage) || Boolean(this.#outsideStyle.textContent) || hasTexture
            const pageColor = hasTexture ? '' : (this.getAttribute('scrolled-page-color') || (transparentCanvas ? canvasBg : ''))
            this.#syncScrolledMarginalColors(pageColor || outsideBg || canvasBg || 'Canvas', outsideBg || canvasBg || 'Canvas')
            this.#background.style.background = ''
            this.#syncPageFullscreen(atPosition)
            this.#background.innerHTML = ''
            this.#background.style.display = ''
            this.#top.style.backgroundColor = hasTexture ? 'transparent' : ''
            this.#background.style.background = hasTexture
                ? ''
                : (outsideImage
                    ? `url("${outsideImage}") center center / cover no-repeat ${outsideBg}`
                    : outsideBg)
            for (const [, view] of this.#sortedViews) {
                const resolved = resolveBackground(view.docBackground)
                syncDocumentBackgroundForFlow(
                    view.document,
                    textureAwareBackground(resolved, hasTexture),
                    true,
                    outsideBg,
                    pageColor,
                    transparentCanvas,
                    washFor(view.docBackground),
                )
                view.element.style.background = ''
                if (this.pageSurfaceBackgrounds) view.paintPageSurfaces('')
            }
            return
        }

        const ctx = this.#bgAnimContext ?? this.#computePaginatedBgContext()
        if (!ctx) return
        this.#paintPaginatedBackground(ctx, atPosition)
    }
    #beforeRender({ vertical, rtl }) {
        // If writing-mode is about to change, destroy all non-primary
        // views BEFORE updating global state. This prevents stale views
        // with the wrong direction from remaining in the container while
        // flex-direction / scrollProp / sideProp flip.
        if (this.#rendered && (vertical !== this.#vertical || (this.#usesPageBuffer && rtl !== this.#rtl))) {
            for (const [i] of this.#views) {
                if (i !== this.#primaryIndex) this.#destroyView(i)
            }
        }
        this.#vertical = vertical
        this.#rtl = rtl
        this.#top.classList.toggle('vertical', vertical)
        this.#container.classList.toggle('vertical', vertical)

        const style = getComputedStyle(this.#top)
        const maxInlineSize = parseFloat(style.getPropertyValue('--_max-inline-size'))
        const maxColumnCount = parseInt(style.getPropertyValue('--_max-column-count-spread'))
        const marginTop = parseFloat(style.getPropertyValue('--_margin-top'))
        let marginRight = parseFloat(style.getPropertyValue('--_margin-right'))
        const marginBottom = parseFloat(style.getPropertyValue('--_margin-bottom'))
        let marginLeft = parseFloat(style.getPropertyValue('--_margin-left'))
        const safeTop = parseFloat(style.getPropertyValue('--_safe-top')) || 0
        const safeRight = parseFloat(style.getPropertyValue('--_safe-right')) || 0
        const safeLeft = parseFloat(style.getPropertyValue('--_safe-left')) || 0
        const flow = this.getAttribute('flow')
        const showHeader = this.hasAttribute('show-header')
        const showFooter = this.hasAttribute('show-footer')
        const headerActive = showHeader && (!this.#headerConfigured || this.#top.hasAttribute('data-header-active'))
        const footerActive = showFooter && (!this.#footerConfigured || this.#top.hasAttribute('data-footer-active'))
        this.#syncPageFullscreen()
        // When the top header rail is visible, it owns the top safe area and
        // user margin. When hidden in paginated mode, move safeTop + marginTop
        // into the inner document so normal text clears the Dynamic Island
        // while section-opening `duokan-bleed` banners can pull up to y = 0.
        // In native page-surfaces mode, reserve space only for active marginals
        // and add user vertical padding on top so 0 clears the rails cleanly
        // without creating a slider dead zone.
        const pageMode = flow !== 'scrolled'
        const headerReserve = headerActive ? 26 : 0
        const footerReserve = footerActive ? 25 : 0
        const contentMarginTop = pageMode ? (this.nativePageSurfaces
            ? safeTop + headerReserve + marginTop
            : (!showHeader ? safeTop + marginTop : 0)) : 0
        const safeBottom = parseFloat(style.getPropertyValue('--_safe-bottom')) || 0
        const contentMarginBottom = pageMode && this.nativePageSurfaces
            ? safeBottom + footerReserve + marginBottom
            : 0
        this.#marginTop = contentMarginTop
        this.#marginBottom = contentMarginBottom
        marginLeft += safeLeft * 2
        marginRight += safeRight * 2

        const { width, height } = this.#container.getBoundingClientRect()
        this.#top.toggleAttribute('data-outside-gutters', flow === 'scrolled' && !vertical && width > maxInlineSize + 32)
        const hostSize = vertical ? height : width
        const divisor = resolvePaginatedColumnCount(flow, maxColumnCount, hostSize, maxInlineSize)
        const size = vertical ? height : width

        const gutter = parseFloat(style.getPropertyValue('--_gutter')) || 0
        if (this.nativePageSurfaces) {
            const deviceLimit = Number(this.getAttribute('native-gutter-limit')) || 44
            const sides = resolveNativeHorizontalLayout(width, maxInlineSize, safeLeft, safeRight, gutter, deviceLimit)
            // Horizontal columns divide the stored margins in half.
            const marginScale = vertical && pageMode ? 1 : 2
            marginLeft = sides.left * marginScale
            marginRight = sides.right * marginScale
            if (width > 0 && sides.limit !== this.#nativeGutterLimit) {
                this.#nativeGutterLimit = sides.limit
                this.dispatchEvent(new CustomEvent('native-gutter-limit', { detail: sides.limit }))
            }
        } else if (pageMode) {
            const inset = Math.max(0, Math.min(Math.max(0, size - 320),
                Math.max(size - maxInlineSize, gutter * 2)))
            marginLeft += inset / 2
            marginRight += inset / 2
        }

        const g = parseFloat(style.getPropertyValue('--_gap')) / 100
        // The gap will be a percentage of the #container, not the whole view.
        // This means the outer padding will be bigger than the column gap. Let
        // `a` be the gap percentage. The actual percentage for the column gap
        // will be (1 - a) * a. Let us call this `b`.
        //
        // To make them the same, we start by shrinking the outer padding
        // setting to `b`, but keep the column gap setting the same at `a`. Then
        // the actual size for the column gap will be (1 - b) * a. Repeating the
        // process again and again, we get the sequence
        //     x₁ = (1 - b) * a
        //     x₂ = (1 - x₁) * a
        //     ...
        // which converges to x = (1 - x) * a. Solving for x, x = a / (1 + a).
        // So to make the spacing even, we must shrink the outer padding with
        //     f(x) = x / (1 + x).
        // But we want to keep the outer padding, and make the inner gap bigger.
        // So we apply the inverse, f⁻¹ = -x / (x - 1) to the column gap.
        const gap = -g / (g - 1) * size

        if (flow === 'scrolled') {
            // FIXME: vertical-rl only, not -lr
            this.setAttribute('dir', vertical ? 'rtl' : 'ltr')
            this.#top.style.padding = '0'
            const columnWidth = maxInlineSize

            this.#ensureMarginals()
            this.#syncScrolledMarginalSurfaces()

            this.columnCount = 1
            this.#replaceBackground()

            const layout = {
                width, height, flow,
                marginTop: contentMarginTop,
                marginRight,
                marginBottom: contentMarginBottom,
                marginLeft,
                safeAreaTop: this.nativePageSurfaces || !showHeader ? safeTop : 0,
                safeAreaBottom: this.nativePageSurfaces ? safeBottom : 0,
                gap,
                columnWidth,
                columnCount: 1,
            }
            this.#lastLayout = layout
            return layout
        }

        const columnWidth = vertical
            ? (size / divisor - contentMarginTop * 1.5 - contentMarginBottom * 1.5)
            : (size / divisor - gap - marginRight / 2 - marginLeft / 2)
        // `dir` mirrors the horizontal scroll coordinates (negative scrollLeft
        // for RTL). Vertical books page along scrollTop, which never flips, so
        // an RTL writing mode must not reverse the host grid there.
        this.setAttribute('dir', rtl && !vertical ? 'rtl' : 'ltr')

        // set background to `doc` background
        // this is needed because the iframe does not fill the whole element
        this.columnCount = divisor
        this.#replaceBackground()

        this.#ensureMarginals()
        this.#syncScrolledMarginalSurfaces()

        const layout = {
            width, height,
            marginTop: contentMarginTop,
            marginRight,
            marginBottom: contentMarginBottom,
            marginLeft,
            gap,
            columnWidth,
            columnCount: divisor,
        }
        this.#lastLayout = layout
        return layout
    }
    #ensureMarginals() {
        if (this.nativePageSurfaces && this.heads?.length === 3 && this.feet?.length === 3) return
        const heads = makeMarginals(3, 'head')
        const feet = makeMarginals(3, 'foot')
        this.heads = heads.map(el => el.children[0])
        this.feet = feet.map(el => el.children[0])
        this.#header.replaceChildren(...heads)
        this.#footer.replaceChildren(...feet)
        this.#setMarginalTexts()
    }
    #setMarginalTexts() {
        if (this.heads) {
            for (const [i, el] of this.heads.entries()) {
                const text = this.#headerText[i] ?? ''
                if (el.textContent !== text) el.textContent = text
            }
        }
        if (this.feet) {
            for (const [i, el] of this.feet.entries()) {
                const text = this.#footerText[i] ?? ''
                if (el.textContent !== text) el.textContent = text
            }
        }
        this.#syncScrolledMarginalSurfaces()
    }
    #syncScrolledMarginalColors(pageColor, outsideBg) {
        const canvasBg = this.getAttribute('background-color') || 'Canvas'
        const outside = outsideBg || this.getAttribute('scrolled-outside-color') || canvasBg
        const page = pageColor || this.getAttribute('scrolled-page-color') || outside
        this.#top.style.setProperty('--_scrolled-outside-bg', outside)
        this.#top.style.setProperty('--_scrolled-page-bg', page)
    }
    #syncScrolledMarginalSurfaces() {
        const heads = this.heads ?? []
        const feet = this.feet ?? []
        if (!this.scrolled) {
            for (const el of heads) el.removeAttribute('data-surface')
            for (const el of feet) el.removeAttribute('data-surface')
            return
        }
        const style = getComputedStyle(this.#top)
        const maxInlineSize = parseFloat(style.getPropertyValue('--_max-inline-size'))
        const containerRect = this.#container?.getBoundingClientRect()
        const width = containerRect?.width || this.#lastLayout?.width || 0
        const hasOutsideGutters = !this.#vertical && Number.isFinite(maxInlineSize) && width > maxInlineSize
        const pageLeft = hasOutsideGutters ? (width - maxInlineSize) / 2 : 0
        const pageRight = hasOutsideGutters ? (width + maxInlineSize) / 2 : width
        const applySlot = (el, index) => {
            if (index === 1 || !hasOutsideGutters) {
                el.setAttribute('data-surface', 'page')
                return
            }
            const rect = containerRect && containerRect.width > 0 ? el.getBoundingClientRect() : null
            if (rect && rect.width > 0) {
                const center = (rect.left + rect.right) / 2 - containerRect.left
                el.setAttribute('data-surface', center >= pageLeft && center <= pageRight ? 'page' : 'outside')
                return
            }
            el.setAttribute('data-surface', width > maxInlineSize + 32 ? 'outside' : 'page')
        }
        for (const [i, el] of heads.entries()) applySlot(el, i)
        for (const [i, el] of feet.entries()) applySlot(el, i)
    }
    setMarginals({ header, footer, fontSize, configuredHeader, configuredFooter } = {}) {
        if (header !== undefined)
            this.#headerText = Array.isArray(header) ? header : [header]
        if (footer !== undefined)
            this.#footerText = Array.isArray(footer) ? footer : [footer]
        if (fontSize !== undefined)
            fontSize === 0
                ? this.#top.style.removeProperty('--_marginal-font-size')
                : this.#top.style.setProperty('--_marginal-font-size', `${fontSize}px`)
        const prevHeaderActive = this.#top.hasAttribute('data-header-active')
        const prevFooterActive = this.#top.hasAttribute('data-footer-active')
        if (configuredHeader !== undefined) {
            this.#headerConfigured = true
            this.#header.dataset.slots = configuredMarginalSlots(configuredHeader)
            this.#top.toggleAttribute('data-header-active', configuredHeader.some(Boolean))
        }
        if (configuredFooter !== undefined) {
            this.#footerConfigured = true
            this.#footer.dataset.slots = configuredMarginalSlots(configuredFooter)
            this.#top.toggleAttribute('data-footer-active', configuredFooter.some(Boolean))
        }
        if (fontSize !== undefined) {
            const renderedFontSize = fontSize || 12
            this.#top.style.setProperty('--_marginal-band', `${Math.max(28, Math.ceil(renderedFontSize * 1.4 + 6))}px`)
        }
        if (!this.heads || !this.feet) this.#ensureMarginals()
        else this.#setMarginalTexts()
        if (this.nativePageSurfaces && !this.scrolled && this.#views.size > 0
            && (prevHeaderActive !== this.#top.hasAttribute('data-header-active')
                || prevFooterActive !== this.#top.hasAttribute('data-footer-active'))) {
            this.render()
        }
    }
    updateSectionStyles(update) {
        if (!this.#primaryView || !this.#lastLayout) {
            update()
            return
        }
        this.#flushVisibleState()
        const position = { offset: this.scrolled ? this.#anchorScrollOffset() : null }
        update()
        this.render(position)
    }
    // Phase-4 theme decoration: compiled image-bearing outside CSS from the
    // reader theme, pre-resolved to temporary URLs by the host. Rendered on
    // the #decoration surface (viewport-fixed, behind the reading content);
    // a non-empty sheet also switches the scrolled canvases to transparent
    // mode on the next background replace. '' clears it.
    setOutsideDecoration(css) {
        if (this.#outsideStyle.textContent === css) return
        this.#outsideStyle.textContent = css
    }
    render(styleChangePosition) {
        const previousLayout = this.#lastLayout
        if (this.#views.size === 0) return
        const primaryView = this.#primaryView
        if (!primaryView) return
        const flowSwitch = previousLayout && this.scrolled !== (previousLayout.flow === 'scrolled')
        if (flowSwitch && !this.#positioningSection && this.#flowSwitchFrame == null) {
            // Host geometry and mode-specific styles can render again before
            // paint. Keep the pre-switch range through all of those renders.
            this.#flowSwitchFrame = requestAnimationFrame(() => {
                this.#flowSwitchFrame = null
                this.#scrollToAnchor(this.#anchor, 'flow-switch')
            })
        }
        // The debounced scroll handler can leave the anchor and primary
        // section behind the viewport. Read the live position before a
        // same-flow re-layout to preserve the reader's current offset.
        const preserveScrollPosition = this.#flowSwitchFrame == null
            && this.scrolled && previousLayout?.flow === 'scrolled'
        if (preserveScrollPosition && !styleChangePosition) this.#flushVisibleState()
        // Re-anchoring snaps the anchor's top edge to the viewport top, which
        // discards however far into a line the reader had scrolled — a settings
        // toggle that does not even change the layout still shifted the page by
        // up to a line. Record the anchor's distance from the scroll origin and
        // restore that same distance, so the paragraph under the reader's eyes
        // stays exactly where it was.
        const anchorOffset = styleChangePosition
            ? styleChangePosition.offset
            : preserveScrollPosition ? this.#anchorScrollOffset() : null
        this.#stabilizing = true
        const layout = this.#beforeRender({
            vertical: this.#vertical,
            rtl: this.#rtl,
        })
        if (!previousLayout || Object.keys(layout).some(key => layout[key] !== previousLayout[key]))
            this.#selectionDrag.stop(true)
        for (const [, view] of this.#views) {
            if (view.document) view.render(layout)
        }
        this.#syncScrolledViewportFloor()
        if (this.pageSurfaceBackgrounds) this.#replaceBackground()
        if (!this.#positioningSection && this.#flowSwitchFrame == null
            && (anchorOffset == null || !this.#restoreAnchorScrollOffset(anchorOffset))) {
            this.#scrollToAnchor(this.#anchor)
        }
        this.#stabilizing = this.#positioningSection
        // Pure container resizes re-render without growing any view, so the
        // expand hook above would never fire for them: consume a deferred
        // fill here as well, once and position-preserving.
        if (this.#fillDeferred && !this.#filling) {
            this.#fillDeferred = false
            this.#fillPromise = this.#fillVisibleArea({ reanchor: false })
        }
        this.dispatchEvent(new Event('stabilized'))
        this.#schedulePageBuffer()
    }
    // Distance in scroll-axis pixels from the scroll origin to the anchor's
    // leading edge. Negative when the anchor starts above the viewport.
    #anchorScrollOffset() {
        const rects = uncollapse(this.#anchor)?.getClientRects?.()
        if (!rects) return null
        const rect = Array.from(rects)
            .find(r => r.width > 0 && r.height > 0 && r.x >= 0 && r.y >= 0) || rects[0]
        if (!rect) return null
        const viewOffset = this.#getViewOffset(this.#primaryIndex)
        return viewOffset + this.#getRectMapper()(rect).left - this.#renderedStart
    }
    // Scroll so the anchor sits at the same distance from the scroll origin it
    // had before the re-layout. Returns false when the anchor went away (a
    // re-render can drop nodes), leaving the caller to fall back to #anchor.
    #restoreAnchorScrollOffset(offset) {
        const current = this.#anchorScrollOffset()
        if (current == null) return false
        const target = this.#renderedStart + (current - offset)
        if (Math.abs(this.containerPosition - target) < 0.5) return true
        this.#scrollTo(target, 'anchor', false)
        return true
    }
    get scrolled() {
        return this.getAttribute('flow') === 'scrolled'
    }
    get noPreload() {
        return this.hasAttribute('no-preload')
    }
    get nativePageSurfaces() {
        return this.hasAttribute('page-surfaces')
    }
    get #usesPageBuffer() {
        return this.nativePageSurfaces && !this.scrolled && this.columnCount === 1
    }
    get pageSurfaceBackgrounds() {
        return this.nativePageSurfaces || this.hasAttribute('page-artwork')
    }
    get noBackground() {
        return this.hasAttribute('no-background')
    }
    get noContinuousScroll() {
        return this.scrolled && this.hasAttribute('no-continuous-scroll')
    }
    // The layered turn styles (slide/curl) rasterize the outgoing
    // page with the View Transitions API; when the engine lacks it the caller
    // falls through to the push/two-phase animations, so old WebViews keep
    // working page turns.
    get #layeredTurn() {
        const style = this.getAttribute('turn-style')
        return (style === 'slide' || style === 'curl')
            && typeof document.startViewTransition === 'function'
            ? style : null
    }
    get scrollProp() {
        const { scrolled } = this
        return this.#vertical ? (scrolled ? 'scrollLeft' : 'scrollTop')
            : scrolled ? 'scrollTop' : 'scrollLeft'
    }
    get sideProp() {
        const { scrolled } = this
        return this.#vertical ? (scrolled ? 'width' : 'height')
            : scrolled ? 'height' : 'width'
    }
    get size() {
        return this.#container.getBoundingClientRect()[this.sideProp]
    }
    get viewSize() {
        const primaryView = this.#primaryView
        if (!primaryView) return 0
        return primaryView.element.getBoundingClientRect()[this.sideProp]
    }
    get start() {
        return this.#renderedStart - this.#getViewOffset(this.#primaryIndex)
    }
    get end() {
        return this.#renderedEnd - this.#getViewOffset(this.#primaryIndex)
    }
    get page() {
        return Math.floor(((this.start + this.end) / 2) / this.size)
    }
    get pages() {
        const primaryView = this.#primaryView
        if (!primaryView) return 0
        const viewSize = primaryView.element.getBoundingClientRect()[this.sideProp]
        return Math.round(viewSize / this.size)
    }
    get containerPosition() {
        return this.#container[this.scrollProp]
    }
    get isOverflowX() {
        return false
    }
    get isOverflowY() {
        return false
    }
    get #renderedViewSize() {
        if (this.#views.size === 0) return 0
        let total = 0
        for (const [index, view] of this.#views) {
            if (index !== this.#pageBufferLoad?.index)
                total += view.element.getBoundingClientRect()[this.sideProp]
        }
        return total
    }
    get #renderedStart() {
        const position = this.containerPosition
        if (this.scrolled) return Math.max(0, this.#vertical ? -position : position)
        return Math.abs(position)
    }
    get #renderedEnd() {
        return this.#renderedStart + this.size
    }
    get #renderedPage() {
        return Math.floor(((this.#renderedStart + this.#renderedEnd) / 2) / this.size)
    }
    get #renderedPages() {
        return Math.round(this.#renderedViewSize / this.size)
    }
    set containerPosition(newVal) {
        this.#container[this.scrollProp] = newVal
    }
    get scrollLocked() {
        return this.#scrollLocked
    }
    set scrollLocked(value) {
        this.#scrollLocked = value
    }

    scrollBy(dx, dy) {
        // #scrollBounds is populated by #scrollToPage and stays unset until
        // the first page settles. A swipe that lands before that happens
        // (for example a fast swipe right after the reader mounts, or
        // before a section has finished loading) would otherwise blow up
        // on the destructuring below — bail out and let the next settled
        // scroll re-enable swipe-driven motion.
        if (!this.#scrollBounds) return
        const delta = this.#vertical ? dy : dx
        const [offset, a, b] = this.#scrollBounds
        // RTL flips the forward/backward allowances only on the horizontal
        // scroll axis (negative scrollLeft); vertical books page along
        // scrollTop where forward is always positive.
        const rtl = this.#rtl && !this.#vertical
        const min = rtl ? offset - b : offset - a
        const max = rtl ? offset + a : offset + b
        this.containerPosition = Math.max(min, Math.min(max,
            this.containerPosition + delta))
    }

    // vx, vy: velocity at the end of the swipe (pixels per ms)
    // dx, dy: total distance swiped
    // dt: total time of the swipe (ms)
    snap(vx, vy, dx, dy, dt) {
        // Same guard as scrollBy: an early swipe whose touchend fires
        // before the first #scrollToPage seeds #scrollBounds would crash
        // on the destructuring. Skip the snap; the next settled scroll
        // populates the bounds and subsequent swipes work normally.
        if (!this.#scrollBounds) return
        // Page-turn swipes are horizontal in every writing mode: vertical-rl
        // books turn pages right-to-left like printed Japanese books
        // vertical-lr left-to-right. A predominantly vertical
        // swipe on a vertical book still pages along the block axis so the
        // legacy gesture keeps working.
        const horizontal = Math.abs(vx) * 2 > Math.abs(vy)
        const useHorizontal = horizontal || !this.#vertical
        const pages = this.#renderedPages
        let page
        if (this.#vertical && useHorizontal && !this.#layeredTurn
            && this.hasAttribute('animated') && !this.hasAttribute('eink')) {
            // Drag-follow gestures on vertical books: the views
            // tracked the finger, so judge the turn like a paged carousel by
            // where the drag ended plus the release flick, instead of the
            // displacement heuristic below (which over-commits once content
            // visibly follows the finger).
            const width = this.#container.getBoundingClientRect().width
            const forwardSign = this.#rtl ? 1 : -1
            const dragged = this.#dragTranslateX
            // Flick direction in translate space: a rightward finger (vx < 0)
            // drags the views right.
            const flick = Math.abs(vx) > 0.3 ? -Math.sign(vx) : 0
            let turn
            if (Math.abs(dragged) > width / 2) {
                // Past halfway: commit unless flicked back the other way.
                turn = flick === -Math.sign(dragged) ? 0 : Math.sign(dragged)
            } else if (flick && (!dragged || flick === Math.sign(dragged))) {
                turn = flick
            } else {
                turn = 0
            }
            page = this.#renderedPage + turn * forwardSign
        } else {
            const velocity = useHorizontal ? vx : vy
            const avgVelocity = useHorizontal ? dx / dt : dy / dt
            // Without drag-follow (eink, animation off, block-axis swipes,
            // layered turn styles) the scroll position never moves with the
            // finger; judge the whole gesture by displacement (avgVelocity)
            // like the eink path.
            const snapping = this.hasAttribute('animated') && !this.hasAttribute('eink')
                && !this.#vertical && !this.#layeredTurn
            // Drag-follow releases are judged by the release flick, so their
            // alignment uses the flick (last-sample) velocities. Displacement-
            // judged releases weigh the WHOLE gesture and their alignment must
            // too: the last-sample ratio is lift-off jitter — a vertical swipe
            // whose finger hooks sideways in its final milliseconds read as
            // horizontal, and the displacement heuristic amplified the tiny
            // net x-drift into a random page turn (layered slide on Android).
            const aligned = useHorizontal
                ? (snapping ? horizontal : Math.abs(dx) > Math.abs(dy))
                : true
            // Horizontal swipes advance against the page progression (RTL:
            // next page is to the left); block-axis swipes always advance
            // with the scroll axis.
            const sign = useHorizontal && this.#rtl ? -1 : 1
            const [offset, a, b] = this.#scrollBounds
            const size = this.size
            const start = this.#renderedStart
            const end = this.#renderedEnd
            const min = Math.abs(offset) - a
            const max = Math.abs(offset) + b
            const v =  snapping ? velocity : avgVelocity
            const d = v * sign * size * (aligned ? 1 : 0)
            const snapOffset = (isNaN(d) ? 0 : snapping ? d * 2 : d * 10)
            page = Math.floor(Math.max(min, Math.min(max, (start + end) / 2 + snapOffset)) / size)
        }
        const dir = page < 0 ? -1 : page >= pages ? 1 : null
        const doGoTo = () => {
            if (!dir) return
            const sorted = this.#sortedViews
            const edgeIndex = dir < 0
                ? sorted[0]?.[0] ?? this.#primaryIndex
                : sorted[sorted.length - 1]?.[0] ?? this.#primaryIndex
            return this.#goTo({
                index: this.#adjacentIndex(dir, edgeIndex),
                anchor: dir < 0 ? () => 1 : () => 0,
            })
        }
        // Out of range — skip animation, go straight to adjacent section
        if (dir) {
            if (this.#vertical) {
                const sorted = this.#sortedViews
                const edgeIndex = dir < 0
                    ? sorted[0]?.[0] ?? this.#primaryIndex
                    : sorted[sorted.length - 1]?.[0] ?? this.#primaryIndex
                // Book boundary: nowhere to go, settle the drag back.
                if (this.#adjacentIndex(dir, edgeIndex) == null) return this.#settleDrag()
                this.#settleDrag(true)
            }
            return doGoTo()
        }
        this.#scrollToPage(page, 'snap')
    }
    #onTouchStart(e) {
        this.#snapDrainUntil = 0
        this.#snapLockPosition = null
        const touch = e.changedTouches[0]
        const mediaControl = this.hasAttribute('native-inline-media') && e.target?.closest?.('audio[controls], video[controls]')
        this.#touchState = {
            x: touch?.screenX, y: touch?.screenY,
            t: e.timeStamp,
            vx: 0, xy: 0,
            dx: 0, dy: 0,
            dt: 0,
            blocked: Boolean(mediaControl || this.#vtFinishing || this.#vtProgrammatic),
        }
        if (mediaControl) return
        // Hint to browser that scrolling will occur for better GPU layer management
        const pv = this.#primaryView
        if (pv?.element) {
            pv.element.style.willChange = 'transform'
        }
        // A touch on a vertical book takes over any in-flight page-turn slide
        // or settle: freeze the views where they are and let the drag continue
        // from that offset. Also re-syncs the drag offset to the rendered
        // transform so a stale value can never leak into the next gesture.
        if (this.#vertical && !this.scrolled && !this.#layeredTurn) {
            this.#slideTurnId++
            this.#isAnimating = false
            const children = [...this.#container.children]
            const transform = children[0] && getComputedStyle(children[0]).transform
            const m41 = transform && transform !== 'none' ? new DOMMatrix(transform).m41 : 0
            this.#dragTranslateX = m41
            for (const el of children) {
                if (!m41 && !el.style.transform && !el.style.transition) continue
                el.style.transition = 'none'
                el.style.transform = m41 ? `translateX(${m41}px)` : ''
            }
        }
        // Snapshot the invariant background paint inputs for the whole drag. The
        // layout is settled at the start of a gesture and only the scroll offset
        // changes while the finger moves, so every per-move #replaceBackground()
        // reuses this instead of forcing a fresh style+layout read each frame
        // Cleared in #onTouchEnd; the snap that follows rebuilds
        // its own.
        this.#bgAnimContext = this.scrolled ? null : this.#computePaginatedBgContext()
    }
    #onTouchMove(e) {
        const state = this.#touchState
        if (state.blocked) return
        if (state.pinched) return
        state.pinched = globalThis.visualViewport.scale > 1
        if (this.scrolled && !state.pinched && this.#continuous && !this.noPreload
            && !this.noContinuousScroll && e.touches.length === 1) {
            const touch = e.changedTouches[0]
            if (touch && state.x != null && state.y != null) {
                const backward = this.#vertical ? state.x - touch.screenX : touch.screenY - state.y
                state.x = touch.screenX
                state.y = touch.screenY
                const previous = state.backwardDrag ?? 0
                state.backwardDrag = this.#renderedStart <= 0 && !this.#primaryView?.document?.getSelection()?.toString()
                    ? Math.max(0, previous + backward)
                    : 0
                if (previous <= 8 && state.backwardDrag > 8) {
                    this.#lastScrollDirection = -1
                    this.#scheduleBackwardBuffer()
                }
            }
            return
        }
        if (this.scrolled || state.pinched) return
        // When the host opts out of swipe-to-paginate, let touch events reach
        // native behavior (text selection, etc.) without us tracking or
        // pre-empting them.
        if (this.hasAttribute('no-swipe')) return
        if (e.touches.length > 1) {
            if (this.#touchScrolled) e.preventDefault()
            return
        }
        const doc = this.#primaryView?.document
        const selection = doc?.getSelection()
        if (selection && selection.rangeCount > 0 && !selection.isCollapsed) {
            return
        }
        const touch = e.changedTouches[0]
        const isStylus = touch.touchType === 'stylus'
        if (!isStylus) e.preventDefault()
        if (this.#scrollLocked) return
        const x = touch.screenX, y = touch.screenY
        const dx = state.x - x, dy = state.y - y
        const dt = e.timeStamp - state.t
        state.x = x
        state.y = y
        state.t = e.timeStamp
        state.vx = dx / dt
        state.vy = dy / dt
        state.dx += dx
        state.dy += dy
        state.dt += dt
        this.#touchScrolled = true
        if (!this.hasAttribute('animated') || this.hasAttribute('eink')) return
        // Layered turn styles track the finger by scrubbing a paused view
        // transition: the outgoing snapshot follows the drag over the still
        // incoming page, then commits or reverses on release.
        if (this.#layeredTurn) {
            if (!this.#vtDrag) this.#layeredDragStart(state)
            const drag = this.#vtDrag
            if (drag) {
                // Net finger travel along the forward direction (rtl books
                // advance with a rightward finger).
                const along = this.#rtl ? -state.dx : state.dx
                drag.progress = Math.max(0, Math.min(1,
                    (drag.forward ? along : -along) / drag.width))
                this.#vtDragScrub()
            }
            return
        }
        if (!this.#vertical && Math.abs(state.dx) >= Math.abs(state.dy) && !this.hasAttribute('eink') && (!isStylus || Math.abs(dx) > 1)) {
            this.scrollBy(dx, 0)
        } else if (this.#vertical && Math.abs(state.dx) >= Math.abs(state.dy) && (!isStylus || Math.abs(dx) > 1)) {
            // Vertical books track a horizontal finger by translating the
            // views sideways: their pages stack along the vertical scroll
            // axis, so the scroll offset itself cannot follow the finger
            // The turn commits or settles on release in snap().
            this.#dragBy(dx)
        }
    }
    // Prepare the document for a layered page turn: choreography classes on
    // the root and the view-transition-name on the turn boundary. The host
    // app can mark a wider boundary with [data-view-transition-root] (e.g.
    // a wrapper that also contains its page header and footer, so the
    // furniture turns with the page in both layers); otherwise the outermost
    // shadow host in the document tree is named, since shadow-internal names
    // are tree-scoped away from the document-level pseudo selectors.
    #vtSetup(style, forward) {
        injectViewTransitionStyles()
        const html = document.documentElement
        const side = this.#rtl ? 'right' : 'left'
        // Which side the curl fold consumes the old page from: the outer
        // edge going forward, the spine going backward.
        const eatSide = (forward !== this.#rtl) ? 'right' : 'left'
        const classes = ['foliate-vt', `foliate-vt-${style}`,
            forward ? 'foliate-vt-forward' : 'foliate-vt-backward',
            `foliate-vt-${side}`, `foliate-vt-eat-${eatSide}`]
        let namedHost = this
        while (namedHost.getRootNode() instanceof ShadowRoot) {
            namedHost = namedHost.getRootNode().host
        }
        namedHost = namedHost.closest('[data-view-transition-root]') ?? namedHost
        namedHost.style.viewTransitionName = 'foliate-turn'
        this.#vtNamedHost = namedHost
        // Back the turn layers with the page colour: snapshots of books or
        // themes without an opaque background (e.g. textured themes) would
        // otherwise blend the two pages instead of occluding.
        const doc = this.#primaryView?.document
        const themeBg = doc?.documentElement
            ? (doc.defaultView.getComputedStyle(doc.documentElement).getPropertyValue('--theme-bg-color').trim()
                || doc.defaultView.getComputedStyle(doc.documentElement).getPropertyValue('--bd-theme-bg').trim()
                || this.getAttribute('background-color')
                || '')
            : ''
        html.style.setProperty('--foliate-vt-bg', themeBg || 'Canvas')
        html.classList.remove(...VIEW_TRANSITION_CLASSES)
        html.classList.add(...classes)
    }
    #vtCleanup() {
        const html = document.documentElement
        html.classList.remove(...VIEW_TRANSITION_CLASSES)
        html.style.removeProperty('--foliate-vt-bg')
        this.#vtNamedHost?.style.removeProperty('view-transition-name')
        this.#vtNamedHost = null
    }
    // Begin a finger-tracked layered turn: once the gesture is
    // horizontal and past a small threshold, snapshot the outgoing page with
    // a view transition toward the adjacent page, pause its animations, and
    // let the finger drive their progress. Section boundaries fall through to
    // snap() on release like before.
    #layeredDragStart(state) {
        if (this.#vtDrag || this.#vtFinishing || this.#vtProgrammatic || !this.#scrollBounds) return
        const style = this.#layeredTurn
        if (!style) return
        // Clearly horizontal intent only: a finger landing with a sideways
        // wobble puts |dx| ahead of |dy| for a moment on a vertical swipe,
        // and engaging then flashes a snapshot that the release cancel can
        // only take back after it was seen. A wobble stays under ~20px, so
        // demand more horizontal travel than that plus a dominance margin —
        // once the vertical run accumulates, the ratio blocks for good. The
        // release additionally cancels any drag whose whole gesture ends up
        // predominantly vertical.
        if (Math.abs(state.dx) < Math.abs(state.dy) * 1.5 || Math.abs(state.dx) < 24) return
        // Finger travel along the forward direction decides which neighbor
        // page gets snapshotted.
        const along = this.#rtl ? -state.dx : state.dx
        const forward = along > 0
        const pages = this.#renderedPages
        const target = this.#renderedPage + (forward ? 1 : -1)
        if (target < 0 || target >= pages) return
        const offset = this.size * (this.#rtl && !this.#vertical ? -target : target)
        ++this.#slideTurnId
        this.#isAnimating = true
        this.dispatchEvent(new CustomEvent('layered-turn-state', {
            detail: { phase: 'before-capture', style, forward },
        }))
        this.#vtSetup(style, forward)
        const startPosition = this.containerPosition
        const transition = document.startViewTransition(() => {
            this.containerPosition = offset
            if (!this.scrolled) {
                this.#bgAnimContext = null
                this.#replaceBackground()
            }
            // The old snapshot now owns the visible toolbar. Let the host hide
            // the live copy synchronously before the new snapshot is captured,
            // so its regular opacity transition cannot run beside the page.
            this.dispatchEvent(new CustomEvent('layered-turn-state', {
                detail: { phase: 'covered', style, forward },
            }))
        })
        const drag = {
            transition, offset, startPosition, forward,
            style, progress: 0, anims: null,
            width: this.#container.getBoundingClientRect().width,
        }
        this.#vtDrag = drag
        transition.ready.then(() => {
            if (this.#vtDrag !== drag && this.#vtFinishing !== drag) return
            const anims = document.getAnimations().filter(a =>
                a.effect?.pseudoElement?.includes('(foliate-turn)'))
            for (const a of anims) {
                // Scrubbing maps finger distance to animation time, so the
                // page must move linearly with the finger.
                try { a.effect.updateTiming({ easing: 'linear' }) } catch { /* UA animation */ }
                a.pause()
            }
            drag.anims = anims
            this.#vtDragScrub(drag)
            this.dispatchEvent(new CustomEvent('layered-turn-state', {
                detail: { phase: 'ready', style, forward },
            }))
        }, () => {
            // Capture failed or was skipped; release falls back to snap().
            if (this.#vtDrag === drag || this.#vtFinishing === drag) drag.failed = true
        })
    }
    #vtDragScrub(drag = this.#vtDrag) {
        if (!drag?.anims) return
        for (const a of drag.anims) {
            const duration = a.effect.getTiming().duration
            a.currentTime = drag.progress * 0.999
                * (typeof duration === 'number' ? duration : 300)
        }
    }
    // Resolve a finger-tracked layered turn: play the paused animations to
    // the end to commit, or reverse them and put the live content back to
    // cancel. The scroll offset already sits on the target page during the
    // drag (the snapshot hides it), so cancel restores it under the overlay
    // before the transition is skipped.
    async #finishLayeredDrag(drag, commit) {
        if (this.#vtFinishing === drag) return
        this.#vtFinishing = drag
        const { transition, offset, startPosition, style, forward } = drag
        const { size } = this
        const id = ++this.#slideTurnId
        this.#isAnimating = true
        try {
            // The update callback owns the old/new snapshot boundary. Await it
            // before any terminal event so `covered` can never arrive after a
            // very fast release has already announced cancellation.
            try { await transition.updateCallbackDone } catch { /* skipped */ }
            try { await transition.ready } catch { /* capture failed */ }
            if (id !== this.#slideTurnId) return

            const anims = drag.anims
            if (commit) {
                if (anims) for (const a of anims) a.play()
                try {
                    await transition.finished
                } catch { /* skipped */ }
            } else {
                if (anims) {
                    for (const a of anims) a.reverse()
                    try {
                        await Promise.all(anims.map(a => a.finished))
                    } catch { /* superseded */ }
                }
                if (id !== this.#slideTurnId) return
                // Restore the pre-turn page under the overlay, then drop it.
                this.containerPosition = startPosition
                this.dispatchEvent(new CustomEvent('layered-turn-state', {
                    detail: { phase: 'cancelled', style, forward, committed: false },
                }))
                // Give the host two rendering opportunities to paint restored
                // chrome underneath the now-flat snapshot before it is removed.
                await new Promise(resolve => requestAnimationFrame(() =>
                    requestAnimationFrame(resolve)))
                if (id !== this.#slideTurnId) return
                try { transition.skipTransition() } catch { /* already done */ }
                try {
                    await transition.finished
                } catch { /* skipped */ }
            }
            if (id !== this.#slideTurnId) return
            this.#vtCleanup()
            this.#isAnimating = false
            const finalPosition = commit ? offset : startPosition
            this.containerPosition = finalPosition
            this.#scrollBounds = [
                finalPosition,
                this.atStart ? 0 : size,
                this.atEnd ? 0 : size,
            ]
            this.#afterScroll('snap')
            this.dispatchEvent(new CustomEvent('layered-turn-state', {
                detail: { phase: 'finished', style, forward, committed: commit },
            }))
        } finally {
            if (this.#vtFinishing === drag) this.#vtFinishing = null
        }
    }
    #dragBy(dx) {
        if (!this.#scrollBounds) return
        const [, a, b] = this.#scrollBounds
        const width = this.#container.getBoundingClientRect().width
        // Exit direction of a forward turn: vertical-rl pages exit right.
        const forwardSign = this.#rtl ? 1 : -1
        const max = (forwardSign > 0 ? b : a) > 0 ? width : 0
        const min = (forwardSign > 0 ? a : b) > 0 ? -width : 0
        this.#dragTranslateX = Math.max(min, Math.min(max, this.#dragTranslateX - dx))
        for (const el of this.#container.children) {
            el.style.transition = 'none'
            el.style.transform = `translateX(${this.#dragTranslateX}px)`
        }
    }
    // Animate a released drag back to rest when the page did not turn, and
    // drop the inline drag styles once the views are back in place. Pass
    // instant=true to drop them without the settle animation.
    #settleDrag(instant) {
        const startX = this.#dragTranslateX
        this.#dragTranslateX = 0
        const children = [...this.#container.children]
        if (!children.some(el => el.style.transform)) return
        const cleanup = () => {
            for (const el of children) {
                el.style.willChange = ''
                el.style.transition = ''
                el.style.transform = ''
            }
        }
        if (!startX || instant) return cleanup()
        const id = ++this.#slideTurnId
        for (const el of children) {
            el.style.transition = 'transform 150ms ease-out'
            el.style.transform = 'translateX(0px)'
        }
        setTimeout(() => {
            if (id !== this.#slideTurnId) return
            cleanup()
        }, 170)
    }
    #onTouchEnd(e) {
        // Remove will-change hint to free GPU resources
        // if (this.#view?.element) {
        //     this.#view.element.style.willChange = 'auto'
        // }

        // The drag is over: drop the drag-time paint snapshot so the snap
        // animation (or any other repaint) rebuilds a fresh context.
        this.#bgAnimContext = null
        const state = this.#touchState
        if (state?.blocked) {
            this.#touchScrolled = false
            return
        }

        if (!this.#touchScrolled) {
            // A tap that never dragged may still have taken over a mid-flight
            // transform in #onTouchStart; put the views back to rest.
            if (this.#vertical && !this.scrolled && this.#dragTranslateX) this.#settleDrag()
            return
        }
        this.#touchScrolled = false
        if (this.scrolled) return
        if (this.hasAttribute('no-swipe')) return

        // A finger that rested before lifting has no flick momentum; the
        // last touchmove velocity is stale by the rest duration.
        if (state && e && e.timeStamp - state.t > 80) {
            state.vx = 0
            state.vy = 0
        }

        // A finger-tracked layered turn resolves here: commit past halfway or
        // on a flick along the drag, reverse otherwise (same carousel rule as
        // the vertical drag decision in snap()). A page-turn commit also
        // requires the WHOLE gesture to be predominantly horizontal: a finger
        // landing with a sideways wobble can start the drag before any
        // vertical distance accumulates, and the lift-off flick velocity is
        // jitter — judged alone they turned the page randomly on vertical
        // toolbar-toggle swipes (Android WebView report).
        const drag = this.#vtDrag
        if (drag) {
            this.#vtDrag = null
            const gestureAligned = state
                ? Math.abs(state.dx) > Math.abs(state.dy) : true
            const alongV = this.#rtl ? -(state?.vx ?? 0) : (state?.vx ?? 0)
            const flick = Math.abs(alongV) > 0.3
                ? Math.sign(alongV) * (drag.forward ? 1 : -1) : 0
            const commit = gestureAligned
                && (flick > 0 ? true : flick < 0 ? false : drag.progress > 0.5)
            this.#finishLayeredDrag(drag, commit)
            return
        }

        // XXX: Firefox seems to report scale as 1... sometimes...?
        // at this point I'm basically throwing `requestAnimationFrame` at
        // anything that doesn't work
        requestAnimationFrame(() => {
            if (globalThis.visualViewport.scale === 1) {
                const { vx, vy, dx, dy, dt } = this.#touchState
                this.snap(vx, vy, dx, dy, dt)
            }
        })
    }
    #onTouchCancel() {
        this.#bgAnimContext = null
        const state = this.#touchState
        if (state?.blocked) {
            this.#touchScrolled = false
            return
        }

        const drag = this.#vtDrag
        if (drag) {
            this.#vtDrag = null
            this.#touchScrolled = false
            this.#finishLayeredDrag(drag, false)
            return
        }

        const wasScrolled = this.#touchScrolled
        this.#touchScrolled = false
        if (this.scrolled || this.hasAttribute('no-swipe')) return
        if (this.#vertical) {
            this.#settleDrag()
        } else if (wasScrolled && this.#scrollBounds) {
            this.#scrollTo(this.#scrollBounds[0], 'snap')
        }
    }
    // allows one to process rects as if they were LTR and horizontal
    #getRectMapper(view) {
        if (this.scrolled) {
            const size = view ? view.element.getBoundingClientRect()[this.sideProp] : this.#renderedViewSize
            const marginTop = this.#marginTop
            const marginBottom = this.#marginBottom
            return this.#vertical
                ? ({ left, right }) =>
                    ({ left: size - right - marginTop, right: size - left - marginBottom })
                : ({ top, bottom }) => ({ left: top - marginTop, right: bottom - marginBottom })
        }
        // For RTL the mapper mirrors a rect within the iframe-local
        // coordinate space of the *target view* (each view is a separate
        // document with its own column layout), not across the whole
        // container. Using `#renderedPages * size` (= total width of all
        // loaded views) was correct only when a single view was loaded;
        // once #fillVisibleArea pre-loads adjacent sections the total
        // width grows but the per-view rect coordinates do not change,
        // so the mapper would scroll the same anchor to a different
        // (further-right) container offset on every re-anchor — driving
        // the page off the user's saved position. Use the supplied
        // view's width when available, falling back to the primary view.
        const targetView = view ?? this.#primaryView
        const viewSize = targetView
            ? targetView.element.getBoundingClientRect()[this.sideProp]
            : this.#renderedViewSize
        // Vertical books map the block axis (top/bottom) onto the scroll
        // axis regardless of page progression: vertical-rl is RTL but its
        // scrollTop still grows forward, so the RTL mirror below only
        // applies to horizontal writing.
        return this.#vertical
            ? ({ top, bottom }) => ({ left: top, right: bottom })
            : this.#rtl
                ? ({ left, right }) =>
                    ({ left: viewSize - right, right: viewSize - left })
                : f => f
    }
    async #scrollToRect(rect, reason, smooth = false) {
        if (this.scrolled) {
            const mapper = this.#getRectMapper()
            const mapped = mapper(rect)
            const viewOffset = this.#getViewOffset(this.#primaryIndex)
            const targetStart = viewOffset + mapped.left
            const viewportSize = this.size

            if (reason === 'navigation' || reason === 'selection') {
                // Align target to optical upper third (~28% of viewport height)
                const opticalOffset = viewportSize * 0.28
                const offset = Math.max(0, targetStart - opticalOffset)
                return this.#scrollTo(offset, reason, smooth)
            }

            // reason === 'anchor' (e.g. resize, onExpand re-anchor): preserve top position
            const localOffset = mapped.left - 3
            return this.#scrollTo(viewOffset + localOffset, reason, smooth)
        }
        // rect is in iframe-local coordinates. Convert to container
        // coordinates by adding the primary view's offset.
        const localOffset = this.#getRectMapper()(rect).left
        const viewOffset = this.#getViewOffset(this.#primaryIndex)
        const containerOffset = viewOffset + localOffset
        return this.#scrollToPage(Math.floor(containerOffset / this.size + 0.01), reason)
    }
    async #scrollTo(offset, reason, smooth) {
        const { size } = this
        // Near-equality, not exact: on fractional device-pixel-ratio screens
        // (e.g. 2.75) the container scroll rests a sub-pixel off the page
        // offset, and an exact check made every same-page settle miss this
        // short-circuit and run a full animation — with the layered turn
        // styles, a visible full-page view-transition flash on every
        // vertical toolbar-toggle swipe.
        if (Math.abs(this.containerPosition - offset) < 1) {
            this.#scrollBounds = [offset, this.atStart ? 0 : size, this.atEnd ? 0 : size]
            // A released drag that stays on the same page settles back to rest.
            if (this.#vertical && !this.scrolled) this.#settleDrag()
            this.#afterScroll(reason)
            return
        }
        // FIXME: vertical-rl only, not -lr
        if (this.scrolled && this.#vertical) offset = -offset
        if ((reason === 'snap' || smooth) && this.hasAttribute('animated') && !this.hasAttribute('eink')) {
            // Layered turn styles: snapshot the outgoing page and animate it
            // over the live, stationary incoming page. Works
            // for every writing mode since the snapshot is axis-agnostic —
            // but only for actual page changes: a sub-page settle must not
            // snapshot and re-slide the page it is already resting on.
            const turning = Math.abs(offset - this.containerPosition) > size / 2
            const layered = !this.scrolled && turning ? this.#layeredTurn : null
            if (layered) return this.#viewTransitionTurn(offset, reason, layered)
            const startPosition = this.containerPosition
            this.#isAnimating = true
            // Vertical paginated books page along scrollTop but read
            // horizontally, so a scroll-axis slide would move perpendicular to
            // the page turn. Run the two-phase horizontal slide instead:
            // vertical-rl turns forward exit to the right (page progression),
            // vertical-lr to the left.
            if (!this.scrolled && this.#vertical) {
                this.#bgAnimContext = null
                // Oversized sections would composite as one giant layer to
                // animate the transform (the freeze rafAnimateScroll exists to
                // avoid), and a native scroll animation cannot move
                // horizontally here, so swap instantly.
                if (!this.hasAttribute('gpu-composite')
                    && this.#renderedViewSize > RAF_ANIMATE_SCROLL_THRESHOLD) {
                    this.#isAnimating = false
                    this.#settleDrag(true)
                    this.containerPosition = offset
                    this.#scrollBounds = [offset, this.atStart ? 0 : size, this.atEnd ? 0 : size]
                    this.#afterScroll(reason)
                    return
                }
                const id = ++this.#slideTurnId
                const forward = offset > startPosition
                const exitSign = (this.#rtl ? 1 : -1) * (forward ? 1 : -1)
                const width = this.#container.getBoundingClientRect().width
                // Continue from a finger drag already in progress.
                const dragStartX = this.#dragTranslateX
                this.#dragTranslateX = 0
                return slideTurnAnimation(
                    this.#container, this.scrollProp, offset, exitSign, width, 300,
                    () => id !== this.#slideTurnId,
                    // Reposition the background segments for the new scroll
                    // offset while both pages are off-screen.
                    () => this.#replaceBackground(),
                    dragStartX,
                ).then(() => {
                    if (id !== this.#slideTurnId) return
                    this.#isAnimating = false
                    this.#scrollBounds = [offset, this.atStart ? 0 : size, this.atEnd ? 0 : size]
                    this.#afterScroll(reason)
                })
            }
            // Snapshot the invariant paint inputs once; every per-frame
            // #replaceBackground below reuses this instead of forcing a fresh
            // style+layout read each frame.
            this.#bgAnimContext = this.scrolled ? null : this.#computePaginatedBgContext()
            // For a large section the CSS-transform animation blocks the UI while
            // Blink composites the oversized layer; animate the native scroll
            // offset instead (incremental/tiled, like a swipe), keeping the
            // per-page backgrounds synced each frame. Hosts that composite large
            // layers without that freeze (Apple WebKit, via the gpu-composite
            // opt-in) skip this main-thread fallback and keep the smooth GPU
            // cssAnimateScroll path even for large sections.
            if (!this.hasAttribute('gpu-composite')
                && this.#renderedViewSize > RAF_ANIMATE_SCROLL_THRESHOLD) {
                return rafAnimateScroll(startPosition, offset, 300, easeOutQuad, x => {
                    this.#container[this.scrollProp] = x
                    if (!this.scrolled && !this.pageSurfaceBackgrounds) this.#replaceBackground()
                }).then(() => {
                    this.#isAnimating = false
                    this.#bgAnimContext = null
                    this.#scrollBounds = [offset, this.atStart ? 0 : size, this.atEnd ? 0 : size]
                    this.#afterScroll(reason)
                })
            }
            // Slide the per-view backgrounds in lockstep with the content. The
            // content animates via a transform on each view; we re-sync the
            // backgrounds to that animated offset every frame so each page's
            // colour stays glued to its content as it slides. Pre-setting the
            // destination instead made the outgoing page lose its background the
            // instant the animation started, flashing the wrong colour across
            // the part of the screen it still covered until it slid off.
            if (!this.scrolled && !this.pageSurfaceBackgrounds) {
                this.#replaceBackground(startPosition)
                const child = this.#container.children[0]
                const syncBackground = () => {
                    if (!this.#isAnimating) return
                    const transform = child && getComputedStyle(child).transform
                    const tx = transform && transform !== 'none'
                        ? new DOMMatrix(transform)[this.#vertical ? 'm42' : 'm41'] : 0
                    this.#replaceBackground(startPosition - tx)
                    requestAnimationFrame(syncBackground)
                }
                requestAnimationFrame(syncBackground)
            }
            // Use GPU-accelerated scroll animation for smoother experience on high refresh rate screens
            return cssAnimateScroll(
                this.#container,
                this.scrollProp,
                startPosition,
                offset,
                300,
            ).then(() => {
                this.#isAnimating = false
                this.#bgAnimContext = null
                this.#scrollBounds = [offset, this.atStart ? 0 : size, this.atEnd ? 0 : size]
                this.#afterScroll(reason)
            })
        } else {
            if (this.#vertical && !this.scrolled) this.#settleDrag(true)
            this.containerPosition = offset
            this.#scrollBounds = [offset, this.atStart ? 0 : size, this.atEnd ? 0 : size]
            this.#afterScroll(reason)
        }
    }
    // Turn the page with a View Transitions snapshot: the live
    // content jumps to the destination inside the transition callback, then
    // the rasterized outgoing page slides away or curls open ON TOP of it, so
    // the incoming page stays perfectly still underneath.
    // Forward turns move the old snapshot out; backward turns bring the new
    // snapshot in over the still page. The choreography is selected with
    // classes on the document root, where the ::view-transition pseudo tree
    // lives.
    async #viewTransitionTurn(offset, reason, style) {
        // A layered transition has exclusive ownership of the document-level
        // pseudo tree. Ignore overlapping navigation until its lifecycle has
        // reached cleanup; otherwise the newer generation strands the older
        // turn before it can dispatch `finished`.
        if (this.#vtDrag || this.#vtFinishing || this.#vtProgrammatic) return
        const { size } = this
        const startPosition = this.containerPosition
        // RTL horizontal scroll coordinates are negative; compare magnitudes.
        const forward = Math.abs(offset) > Math.abs(startPosition)
        const id = ++this.#slideTurnId
        this.#isAnimating = true
        this.#settleDrag(true)
        this.#vtSetup(style, forward)
        const transition = document.startViewTransition(() => {
            this.containerPosition = offset
            if (!this.scrolled) {
                this.#bgAnimContext = null
                this.#replaceBackground()
            }
        })
        const active = { transition, id }
        this.#vtProgrammatic = active
        try {
            try {
                await transition.finished
            } catch {
                // Interrupted or skipped; the newer turn owns the cleanup.
            }
            if (id !== this.#slideTurnId) return
            this.#vtCleanup()
            this.#isAnimating = false
            // A neighbor view finishing its load mid-transition re-anchors the
            // container to the stale pre-turn anchor; re-assert the destination
            // like the push animation does at its end.
            this.containerPosition = offset
            this.#scrollBounds = [offset, this.atStart ? 0 : size, this.atEnd ? 0 : size]
            this.#afterScroll(reason)
        } finally {
            if (this.#vtProgrammatic === active) this.#vtProgrammatic = null
        }
    }
    async #scrollToPage(page, reason, smooth) {
        // Negative offsets are an artifact of RTL horizontal scroll
        // coordinates; vertical books page along scrollTop, always positive.
        const offset = this.size * (this.#rtl && !this.#vertical ? -page : page)
        return this.#scrollTo(offset, reason, smooth)
    }
    async scrollToAnchor(anchor, select, smooth) {
        this.#cancelFlowSwitch()
        return this.#scrollToAnchor(anchor, select ? 'selection' : 'navigation', smooth)
    }
    async #scrollToAnchor(anchor, reason = 'anchor', smooth = false) {
        if (this.#flowSwitchFrame != null) return
        // A backward chapter turn normally targets the end of the previous
        // section. In scroll mode the end of a one-screen cover is past the image.
        if (this.#primaryView?.fullscreenCover) anchor = 0
        this.#anchor = anchor
        const rects = uncollapse(anchor)?.getClientRects?.()
        // if anchor is an element or a range
        if (rects?.length) {
            // when the start of the range is immediately after a hyphen in the
            // previous column, there is an extra zero width rect in that column
            const rect = Array.from(rects)
                .find(r => r.width > 0 && r.height > 0 && r.x >= 0 && r.y >= 0) || rects[0]
            await this.#scrollToRect(rect, reason, smooth)
            // focus the element when navigating with keyboard or screen reader
            if (reason === 'navigation') {
                let node = anchor.focus ? anchor : undefined
                if (!node && anchor.startContainer) {
                    node = anchor.startContainer
                    if (node.nodeType === Node.TEXT_NODE) {
                        node = node.parentElement
                    }
                }
                if (node && node.focus) {
                    node.tabIndex = -1
                    node.style.outline = 'none'
                    node.focus({ preventScroll: true })
                }
            }
            return
        }
        // A valid CFI can point to collapsed whitespace with no layout box.
        // Position the selected section at its start so relocation still runs.
        const fraction = typeof anchor === 'number' ? anchor : 0
        if (this.scrolled) {
            // In scrolled mode with multi-view, offset to the primary view's position
            const primaryOffset = this.#getViewOffset(this.#primaryIndex)
            const primaryView = this.#primaryView
            const primarySize = primaryView
                ? primaryView.element.getBoundingClientRect()[this.sideProp] : this.#renderedViewSize
            await this.#scrollTo(primaryOffset + fraction * primarySize, reason, smooth)
            return
        }
        // In paginated mode, account for pages before the primary section
        const primaryView = this.#primaryView
        if (!primaryView) return
        const pagesBeforePrimary = this.#getPagesBeforeView(this.#primaryIndex)
        const textPages = primaryView.contentPages
        if (!textPages) return
        // textPages is in column units; convert to spread page for scrolling
        const newColumn = Math.round(fraction * (textPages - 1))
        const newSpreadPage = Math.floor(newColumn / this.columnCount)
        await this.#scrollToPage(pagesBeforePrimary + newSpreadPage, reason, smooth)
    }
    // Get the pixel offset of a view within the container
    #getViewOffset(index) {
        let offset = 0
        for (const [i, view] of this.#sortedViews) {
            if (i === index) return offset
            offset += view.element.getBoundingClientRect()[this.sideProp]
        }
        return offset
    }
    // Get number of full pages (spreads) before a given view.
    // Uses floor so the view's first column is always on or after
    // the returned page — never rounded past it. The 0.01 tolerance
    // absorbs sub-pixel drift on fractional-DPR devices where
    // getBoundingClientRect() accumulates ~0.0001px errors.
    #getPagesBeforeView(index) {
        return Math.floor(this.#getViewOffset(index) / this.size + 0.01)
    }
    #getVisibleRange() {
        const targetView = this.#primaryView
        if (!targetView?.document) return
        const viewOffset = this.#getViewOffset(this.#primaryIndex)
        if (this.scrolled) {
            // In scrolled mode several sections can share the viewport at a
            // section boundary, and the primary view may even be scrolled out
            // of view. Prefer the view that covers the viewport centre — that
            // is the section the reader is actually reading, so its title is
            // the one to show. Falling back to the first overlapping view (the
            // old behaviour) would report a thin sliver at the top edge, whose
            // chapter title no longer matches the dominant content
            // Keep that first valid range as a fallback for
            // when no loaded view covers the centre (e.g. at the very top or
            // bottom of the book).
            const center = this.#renderedStart + this.size / 2
            let fallback
            for (const [index, v] of this.#sortedViews) {
                if (!v.document) continue
                const off = this.#getViewOffset(index)
                const vSize = v.element.getBoundingClientRect()[this.sideProp]
                // Skip views entirely outside the viewport
                if (off + vSize <= this.#renderedStart || off >= this.#renderedEnd) continue
                const range = getVisibleRange(v.document,
                    this.#renderedStart - off, this.#renderedEnd - off,
                    this.#getRectMapper(v))
                if (!range || range.collapsed) continue
                if (center >= off && center < off + vSize) return { range, index }
                fallback ??= { range, index }
            }
            return fallback
        }
        const range = getVisibleRange(targetView.document,
            this.#renderedStart - viewOffset,
            this.#renderedEnd - viewOffset,
            this.#getRectMapper(targetView))
        return range ? { range, index: this.#primaryIndex } : undefined
    }
    // Determine which view is primary based on scroll position
    #detectPrimaryView() {
        if (this.#positioningSection || this.#views.size <= 1) return
        // A paginated spread may contain the end of one section and the start
        // of the next. Treat the later visible section as current so a TOC
        // jump to it does not revert to the preceding section on relocation.
        const visibleStart = this.scrolled ? this.#renderedStart
            : this.hasAttribute('eink') ? this.#renderedStart + this.size / 2 : this.#renderedEnd - 1
        let offset = 0
        for (const [index, view] of this.#sortedViews) {
            const viewSize = view.element.getBoundingClientRect()[this.sideProp]
            if (visibleStart < offset + viewSize - (this.scrolled ? 1 : 0)) {
                if (index !== this.#primaryIndex) {
                    this.#primaryIndex = index
            if (this.scrolled) this.#replaceBackground()
                    if (!this.#nativePagePreviewing && this.hasAttribute('eink') && !this.scrolled) {
                        const position = this.containerPosition
                        let removed = 0
                        for (const [oldIndex, oldView] of this.#sortedViews) {
                            if (oldIndex >= index) break
                            removed += oldView.element.getBoundingClientRect()[this.sideProp]
                            this.#destroyView(oldIndex)
                        }
                        if (removed) this.containerPosition = (position < 0 ? -1 : 1) * Math.max(0, Math.abs(position) - removed)
                    }
                    this.#syncA11y()
                    if (!this.#nativePagePreviewing) {
                        if (this.#usesPageBuffer) this.#trimPageBuffer()
                        else this.#trimDistantViews()
                    }
                    this.#replaceBackground()
                    if (!this.#nativePagePreviewing) {
                        if (this.hasAttribute('eink') && !this.scrolled) this.#scheduleEinkPreload()
                        else if (!this.#usesPageBuffer && !this.#filling) this.#fillPromise = this.#preloadNext()
                    }
                }
                return
            }
            offset += viewSize
        }
    }
    // Pre-load adjacent sections from the current primary so the
    // next/prev sections are ready when the user paginates.
    // Does NOT re-scroll to avoid fighting with the user's current
    // scroll position.
    #scheduleEinkPreload() {
        clearTimeout(this.#einkPreloadTimer)
        this.#einkPreloadTimer = null
        if (!this.hasAttribute('eink') || this.scrolled || this.noPreload || document.hidden
            || this.#filling || !this.#primaryView || this.#views.size >= 2 || !this.size) return
        const pagesAhead = Math.floor((this.#renderedViewSize - this.#renderedEnd) / this.size)
        const sourceIndex = this.#primaryIndex
        const next = this.#adjacentIndex(1, this.#primaryIndex)
        if (pagesAhead >= 1 || next == null || !this.#canPreloadSmallSection(next)
            || this.#views.has(next) || !this.#isSameDirection(next)) return
        this.#einkPreloadTimer = setTimeout(() => {
            this.#einkPreloadTimer = null
            if (this.#locked || this.#stabilizing || this.#touchScrolled) {
                this.#scheduleEinkPreload()
                return
            }
            if (document.hidden || this.noPreload || this.#filling || this.#views.size >= 2
                || this.#adjacentIndex(1, this.#primaryIndex) !== next || !this.size
                || Math.floor((this.#renderedViewSize - this.#renderedEnd) / this.size) >= 1) return
            const fillId = ++this.#fillGeneration
            this.#filling = true
            const preload = { index: next }
            this.#einkPreload = preload
            this.#fillPromise = this.#loadAdjacentSection(next).finally(() => {
                if (this.#fillGeneration !== fillId || this.#einkPreload !== preload) return
                this.#einkPreload = null
                this.#filling = false
                this.dispatchEvent(new Event('stabilized'))
                if (this.#primaryIndex !== sourceIndex) this.#scheduleEinkPreload()
            })
        }, 0)
    }
    async #preloadNext() {
        if (this.noPreload || this.noContinuousScroll || this.#filling) return
        const fillId = ++this.#fillGeneration
        this.#filling = true
        try {
            const { size } = this
            const eink = this.hasAttribute('eink') && !this.scrolled
            const minPages = eink ? 2 : 5
            const maxSections = eink ? 2 : 8
            // Load forward sections until we have enough pages ahead
            let iterations = 0
            while (this.#views.size < maxSections && iterations < maxSections) {
                if (this.#fillGeneration !== fillId) return
                iterations++
                const pagesAhead = size > 0
                    ? Math.floor((this.#renderedViewSize - this.#renderedEnd) / size)
                    : 0
                if (pagesAhead >= minPages) break
                const sorted = this.#sortedViews
                const lastIndex = sorted[sorted.length - 1]?.[0]
                if (lastIndex == null) break
                const nextIdx = this.#adjacentIndex(1, lastIndex)
                if (nextIdx == null) break
                if (eink && !this.#canPreloadSmallSection(nextIdx)) break
                // Stop preloading at writing-mode boundaries
                if (!this.#isSameDirection(nextIdx)) break
                await this.#loadAdjacentSection(nextIdx)
                if (this.#fillGeneration !== fillId) return
                if (!this.#views.has(nextIdx)) break
            }
            // Wait a frame so ResizeObserver callbacks fire while
            // #filling is still true, preventing onExpand from
            // re-scrolling to a stale anchor position.
            await new Promise(r => requestAnimationFrame(r))
        } finally {
            if (this.#fillGeneration === fillId) {
                this.#filling = false
                this.dispatchEvent(new Event('stabilized'))
            }
        }
    }
    #afterScroll(reason) {
        if (this.#flowSwitchFrame != null) return
        if (this.nativePageSurfaces && reason === 'container-scroll') {
            const offset = this.#renderedStart
            if (this.#touchScrolled || this.#isAnimating || !this.size
                || Math.abs(offset - Math.round(offset / this.size) * this.size) >= 1) return
        }
        // In multi-view, detect which section is primary
        if (this.#views.size > 1 && reason !== 'anchor' && reason !== 'navigation') {
            this.#detectPrimaryView()
            // Scrolling can bring a previously off-screen view into the
            // viewport (e.g. the next section's first column joining the
            // current section's last column in a dual-page spread) without
            // changing which view is primary. Re-sync a11y attributes so
            // a newly visible view stops being aria-hidden.
            this.#syncA11y()
        }
        if (!this.#nativePagePreviewing) this.#schedulePageBuffer()
        const { range, index: visibleIndex } = this.#getVisibleRange() || {}
        if (!range) return
        this.#lastVisibleRange = range
        // don't set new anchor if relocation was to scroll to anchor
        if (reason !== 'selection' && reason !== 'navigation' && reason !== 'anchor' && reason !== 'flow-switch')
            this.#anchor = range
        else {
            this.#justAnchored = true
            this.#justAnchoredPosition = this.containerPosition
        }

        if (!this.scrolled && (reason === 'snap' || reason === 'page')) {
            if (this.hasAttribute('eink')) {
                this.#primaryIndex = visibleIndex ?? this.#primaryIndex
                this.#anchor = range
            } else this.#flushVisibleState()
            this.#justAnchored = true
            this.#justAnchoredPosition = this.containerPosition
        }

        const index = visibleIndex ?? this.#primaryIndex
        const primaryView = this.#primaryView
        const detail = { reason, range, index }
        if (this.scrolled) {
            // The relocated index may differ from #primaryIndex (the centre of
            // the viewport can sit in a different view than its top edge), so
            // size the fraction against the relocated view to keep it in sync.
            const indexView = this.#views.get(index) ?? primaryView
            const primaryOffset = this.#getViewOffset(index)
            const primarySize = indexView
                ? indexView.element.getBoundingClientRect()[this.sideProp] : this.#renderedViewSize
            detail.fraction = primarySize > 0
                ? Math.max(0, Math.min(1, (this.#renderedStart - primaryOffset) / primarySize)) : 0
        } else if (this.#renderedPages > 0 && primaryView) {
            const page = this.#renderedPage
            const pagesBeforePrimary = this.#getPagesBeforeView(index)
            const textPages = primaryView.contentPages
            // page is in spread units, textPages is in column units
            const localPage = page - pagesBeforePrimary
            const localColumn = localPage * this.columnCount
            detail.fraction = textPages > 0 ? Math.max(0, Math.min(1, localColumn / textPages)) : 0
            detail.size = textPages > 0 ? this.columnCount / textPages : 1
            if (!this.nativePageSurfaces && reason === 'container-scroll' && localPage === 0) return
        }
        if (this.nativePageSurfaces)
            this.#top.toggleAttribute('data-cover-marginals-hidden', Boolean(this.#views.get(index)?.fullscreenCover))
        // Update per-column backgrounds for the current scroll position
        if (!this.scrolled) {
            this.#syncPageFullscreen()
            this.#replaceBackground()
        }
        this.dispatchEvent(new CustomEvent('relocate', { detail }))
    }
    #syncPageFullscreen(atPosition) {
        if (this.scrolled || this.nativePageSurfaces) {
            this.#top.removeAttribute('data-page-fullscreen')
            return
        }
        const scrollPos = Math.abs(atPosition ?? this.#renderedStart)
        const containerSize = this.#container.getBoundingClientRect()[this.sideProp]
        let cursor = 0
        let fullscreen = false
        for (const [, view] of this.#sortedViews) {
            const size = view.element.getBoundingClientRect()[this.sideProp]
            if (size > 0 && cursor + size > scrollPos + 1 && cursor < scrollPos + containerSize - 1) {
                if (view.document?.documentElement?.hasAttribute('data-duokan-page-fullscreen')) {
                    fullscreen = true
                    break
                }
            }
            cursor += size
        }
        if (!fullscreen && !containerSize) {
            fullscreen = Boolean(this.#primaryView?.document?.documentElement?.hasAttribute('data-duokan-page-fullscreen'))
        }
        this.#top.toggleAttribute('data-page-fullscreen', fullscreen)
    }
    get #continuous() {
        return this.scrolled && this.hasAttribute('continuous')
    }
    #clearContinuousBufferTimer() {
        if (this.#continuousBufferTimer) {
            clearTimeout(this.#continuousBufferTimer)
            this.#continuousBufferTimer = null
        }
    }
    #scheduleBackwardBuffer() {
        if (!this.#continuous || this.noPreload || this.noContinuousScroll
            || this.#filling || this.#stabilizing || this.#renderedStart > 0) return
        this.#clearContinuousBufferTimer()
        this.#continuousBufferTimer = setTimeout(async () => {
            this.#continuousBufferTimer = null
            if (!this.#continuous || this.noPreload || this.#filling
                || this.#stabilizing || this.#lastScrollDirection !== -1
                || this.#renderedStart > 0) return
            if (!this.#backwardEdgePending) {
                this.#backwardEdgePending = true
                return
            }
            this.#backwardEdgePending = false
            const firstIndex = this.#sortedViews[0]?.[0]
            if (firstIndex == null) return
            const prevIndex = this.#adjacentIndex(-1, firstIndex)
            if (prevIndex == null || this.#views.has(prevIndex)
                || !this.#isSameDirection(prevIndex)) return
            const fillId = ++this.#fillGeneration
            this.#filling = true
            try {
                await this.#loadAdjacentSection(prevIndex)
                if (this.#fillGeneration !== fillId) return
                const wheelIntent = this.#backwardWheelIntent
                this.#backwardWheelIntent = 0
                if (this.#continuous && this.#views.has(prevIndex)
                    && this.#lastScrollDirection === -1) {
                    // Wheel input has an exact continuation distance. Touch
                    // scrolling has no wheel delta, so retain the old
                    // one-viewport continuation as a single fallback.
                    const target = continuousScrollBackwardTarget(
                        this.#renderedStart,
                        wheelIntent,
                        wheelIntent === 0 ? Math.round(this.size * 0.92) : 0,
                    )
                    if (target < this.#renderedStart)
                        await this.#scrollTo(target, null, { animate: true })
                }
                this.#lastScrollPosition = this.#renderedStart
            } finally {
                if (this.#fillGeneration === fillId) {
                    this.#filling = false
                    this.dispatchEvent(new Event('stabilized'))
                }
            }
        }, 180)
    }
    #onWheel(e) {
        if (!this.#primaryView) return
        const unit = e.deltaMode === 1 ? 16 : e.deltaMode === 2 ? this.size : 1
        const delta = e.deltaY * unit
        if (!Number.isFinite(delta) || delta === 0) return
        if (this.scrolled) {
            if (this.#snapTurn && !this.#continuous) {
                const now = Date.now()
                if (this.#snapNavigating || now < this.#snapDrainUntil) {
                    const direction = delta > 0 ? 1 : -1
                    if (direction === this.#snapDirection) {
                        e.preventDefault()
                        return
                    }
                    this.#snapDrainUntil = 0
                    this.#snapLockPosition = null
                }
            }
            if (this.#continuous) {
                const direction = delta > 0 ? 1 : -1
                this.#lastScrollDirection = direction
                if (direction > 0) {
                    this.#backwardEdgePending = false
                    this.#backwardWheelIntent = 0
                    this.#clearContinuousBufferTimer()
                } else if (this.#renderedStart <= 0) {
                    this.#backwardWheelIntent += delta
                    this.#scheduleBackwardBuffer()
                }
            }
            this.#onWheelSnap(delta)
            return
        }
        this.#onWheelPage(delta)
    }
    #onWheelSnap(delta) {
        if (!this.#snapTurn || this.#continuous || this.#snapNavigating) return
        const now = Date.now()
        if (now < this.#snapCooldownUntil) return
        const atEnd = this.viewSize - this.end <= 2
        const atStart = this.start <= 2
        if ((delta > 0 && !atEnd) || (delta < 0 && !atStart)) {
            this.#wheelAccum = 0
            return
        }
        const step = snapWheelStep(
            this.#wheelAccum, delta, Paginator.SNAP_DELTA_THRESHOLD)
        this.#wheelAccum = step.accumulated
        if (!step.direction) return
        const index = this.#adjacentIndex(step.direction)
        if (index == null) return
        this.#snapNavigating = true
        this.#snapDirection = step.direction
        this.#snapDrainUntil = now + Paginator.SNAP_COOLDOWN
        this.#snapLockPosition = null
        this.#snapCooldownUntil = now + Paginator.SNAP_COOLDOWN
        this.#goTo({
            index,
            anchor: step.direction > 0 ? () => 0 : () => 1,
        }).then(() => {
            this.#snapLockPosition = this.containerPosition
            this.#snapDrainUntil = Date.now() + Paginator.SNAP_DRAIN_DURATION
        }).catch(() => {
            this.#snapLockPosition = null
            this.#snapDrainUntil = 0
        }).finally(() => {
            this.#snapNavigating = false
        })
    }
    #onWheelPage(delta) {
        if (this.#locked) return
        const now = Date.now()
        if (now < this.#pageWheelCooldownUntil) return
        const step = snapWheelStep(
            this.#pageWheelAccum, delta, Paginator.PAGE_WHEEL_THRESHOLD)
        this.#pageWheelAccum = step.accumulated
        if (!step.direction) return
        this.#pageWheelCooldownUntil = now + Paginator.PAGE_WHEEL_COOLDOWN
        void this.#turnPage(step.direction)
    }
    #onDocKey(e) {
        this.#snapDrainUntil = 0
        this.#snapLockPosition = null
        const target = e.target
        if (target && (target.isContentEditable
            || /^(INPUT|TEXTAREA|SELECT)$/.test(target.tagName))) return
        if (e.key === ' ') {
            // Space belongs to playback and reading chrome, never to paging: the
            // host decides what it means. Swallowed here in both flows so the
            // browser's native space-scroll cannot move the text behind the
            // host's back. It stays in the navigation-key list above, so the
            // press still counts as user interaction.
            e.preventDefault()
            return
        }
        if (this.scrolled) {
            if (e.key === 'ArrowRight') {
                e.preventDefault()
                void this.nextSection()
            } else if (e.key === 'ArrowLeft') {
                e.preventDefault()
                void this.prevSection()
            } else if (e.key === 'ArrowDown' || e.key === 'PageDown') {
                e.preventDefault()
                void this.scrollByViewport(1)
            } else if (e.key === 'ArrowUp' || e.key === 'PageUp') {
                e.preventDefault()
                void this.scrollByViewport(-1)
            }
            return
        }
        if (e.key === 'ArrowRight' || e.key === 'ArrowDown' || e.key === 'PageDown') {
            e.preventDefault()
            void this.next()
        } else if (e.key === 'ArrowLeft' || e.key === 'ArrowUp' || e.key === 'PageUp') {
            e.preventDefault()
            void this.prev()
        }
    }
    async #display(promise, generation) {
        const isCurrent = () => generation === this.#displayGeneration
        const stage = (this.nativePageSurfaces || this.scrolled) && this.#views.size > 0
        const blank = !stage && (!this.scrolled || this.noContinuousScroll)
        // Layout and scroll callbacks may still see the outgoing chapter
        // while the destination iframe is loading.
        this.#positioningSection = true
        this.#stabilizing = true
        this.#container.style.opacity = blank ? '0' : '1'
        let fillStarted = false
        try {
            const { index, src, data, anchor, onLoad, select } = await promise
            if (!isCurrent() || !Number.isInteger(index)) return
            this.#primaryIndex = index
            if (this.scrolled) this.#replaceBackground()
            this.#syncA11y()
            const hasFocus = this.#primaryView?.document?.hasFocus()
            if (src) {
                const view = this.#createView(index)
                if (stage) {
                    Object.assign(view.element.style, this.scrolled
                        ? { position: 'absolute', insetInline: '0', top: '0', opacity: '0', pointerEvents: 'none' }
                        : { position: 'absolute', visibility: 'hidden' })
                }
                const afterLoad = doc => {
                    if (!isCurrent()) return false
                    if (doc.head) {
                        const $styleBefore = doc.createElement('style')
                        doc.head.prepend($styleBefore)
                        const $style = doc.createElement('style')
                        doc.head.append($style)
                        this.sections[index].spineProperties?.forEach(
                            prop => doc.documentElement.setAttribute('data-' + prop, ''))
                        this.#styleMap.set(doc, [$styleBefore, $style])
                    }
                    onLoad?.({ doc, index })
                    return true
                }
                const beforeRender = this.#beforeRender.bind(this)
                try {
                    await view.load(src, data, afterLoad, beforeRender,
                        this.sections[index].observeDynamicResources)
                } catch (e) {
                    // A timed-out iframe must not remain in #views: a later
                    // retry would otherwise treat the dead view as loaded and
                    // skip the section fetch entirely.
                    if (this.#views.get(index) === view) this.#destroyView(index)
                    throw e
                }
                if (!isCurrent()) {
                    if (this.#views.get(index) === view) this.#destroyView(index)
                    return
                }
                if (stage) {
                    Object.assign(view.element.style, this.scrolled
                        ? { position: 'relative', insetInline: '', top: '', opacity: '', pointerEvents: '' }
                        : { position: 'relative', visibility: '' })
                }
                // Cache direction for future preload boundary checks
                if (view.document) {
                    const dir = getDirection(view.document)
                    this.#directionCache.set(index, dir.vertical)
                }
                // A jump must open on the target's own spread in paginated mode,
                // dropping kept neighbors so a section-start anchor lands on the
                // target. Scrolled mode keeps only the contiguous linear chain
                // around index so old fallback or stale preloaded views can never
                // create a gap when scrolling or preloading continues.
                if (!this.#usesPageBuffer) {
                    if (this.scrolled) this.#pruneToContiguousViews(index)
                    else {
                        for (const [i] of this.#views) {
                            if (i !== index) this.#destroyView(i)
                        }
                    }
                }
                if (this.#usesPageBuffer) this.#trimPageBuffer()
                this.dispatchEvent(new CustomEvent('create-overlayer', {
                    detail: {
                        doc: view.document, index,
                        attach: overlayer => view.overlayer = overlayer,
                    },
                }))
            }
            // Pre-load previous section only for short paginated alignment.
            const primaryView = this.#views.get(index)
            if (!this.noPreload && !this.noContinuousScroll && primaryView) {
                const needsPrev = (primaryView.contentPages > 0 && primaryView.contentPages < this.columnCount)
                if (needsPrev) {
                    const sorted = this.#sortedViews
                    const firstIndex = sorted[0]?.[0]
                    if (firstIndex != null) {
                        const prevIdx = this.#adjacentIndex(-1, firstIndex)
                        if (prevIdx != null && this.#isSameDirection(prevIdx)) {
                            await this.#loadAdjacentSection(prevIdx)
                        }
                    }
                }
            }
            if (!isCurrent()) return
            if (!primaryView?.document || this.#views.get(index) !== primaryView)
                throw new Error(`Section ${index} lost its view while loading`)
            this.#primaryIndex = index
            if (this.scrolled) this.#replaceBackground()
            const resolvedAnchor = (typeof anchor === 'function'
                ? anchor(primaryView.document) : anchor) ?? 0
            await this.scrollToAnchor(resolvedAnchor, select)
            if (!isCurrent()) return
            if (hasFocus) this.focusView()
            // Reveal content now that primary section is positioned. In
            // continuous mode the old content stays visible during loading;
            // this branch still repairs a prior failed navigation that hid it.
            this.#container.style.opacity = '1'
            this.#rendered = true
            // Emit stabilized so listeners can react, but keep #stabilizing
            // true until fill completes to prevent the debounced scroll
            // handler from loading backward sections during rapid DOM changes.
            this.dispatchEvent(new Event('stabilized'))
            // Load remaining adjacent sections progressively (non-blocking).
            // In scrolled mode, skip reanchor — browser scroll anchoring
            // preserves position when content is added above/below.
            this.#fillPromise = this.#fillVisibleArea(
                { reanchor: !this.scrolled && !this.hasAttribute('eink') })
            fillStarted = true
            this.#fillPromise.then(
                () => { if (isCurrent()) this.#stabilizing = false },
                () => { if (isCurrent()) this.#stabilizing = false },
            )
        } finally {
            if (isCurrent()) {
                this.#positioningSection = false
                this.#schedulePageBuffer()
                if (!fillStarted) {
                    this.#container.style.opacity = '1'
                    this.#stabilizing = false
                }
            }
        }
    }
    // Load an adjacent section without changing primary index
    async #loadAdjacentSection(index, pageBufferLoad) {
        if (this.#views.has(index) || !this.#canGoToIndex(index)) return
        const section = this.sections[index]
        if (!section || section.linear === 'no') return
        // Detect a prepend: a section being inserted *above* every currently
        // loaded view in scrolled mode. The browser suppresses scroll
        // anchoring while scrollTop is 0, so the inserted section would push
        // the visible content down and the viewport would drift into the
        // previous section. Capture the scroll position
        // before the insertion so it can be restored once the view renders.
        const firstIndex = this.#sortedViews[0]?.[0]
        const isPrepend = this.scrolled && firstIndex != null && index < firstIndex
        const startBefore = isPrepend ? this.#renderedStart : 0
        const currentSize = this.#primaryView?.element.getBoundingClientRect()[this.sideProp]
        const reservedSize = Math.max(
            Number.isFinite(currentSize) ? currentSize : 0, this.size)
        const previousOverflowAnchor = isPrepend ? this.#container.style.overflowAnchor : ''
        let previousSize = reservedSize
        let inserted = false
        let loaded = false
        let loadingView = null
        let sectionLoaded = false
        try {
            if (isPrepend) this.#container.style.overflowAnchor = 'none'
            const signal = pageBufferLoad?.controller.signal ?? this.#navigationController?.signal
            const src = await section.load(signal)
            sectionLoaded = !!src
            const data = await section.loadContent?.(signal)
            if (signal?.aborted) {
                if (sectionLoaded) section.unload?.()
                return
            }
            const expandHandler = pageBufferLoad
                ? expandedView => {
                    if (!loaded || !this.#usesPageBuffer || !this.#views.has(index)) return
                    const nextSize = expandedView.element.getBoundingClientRect()[this.sideProp]
                    const sizeDelta = nextSize - previousSize
                    previousSize = nextSize
                    if (index < this.#primaryIndex && Math.abs(sizeDelta) > 0.5
                        && !this.#stabilizing && !this.#positioningSection)
                        this.#positionPageBuffer(this.#renderedStart + sizeDelta)
                }
                : isPrepend
                ? expandedView => {
                    if (!loaded || this.#views.get(index) !== expandedView
                        || expandedView.element.parentNode !== this.#container) return
                    const nextSize = expandedView.element.getBoundingClientRect()[this.sideProp]
                    if (!Number.isFinite(nextSize) || nextSize <= 0) return
                    const sizeDelta = nextSize - previousSize
                    previousSize = nextSize
                    if (Math.abs(sizeDelta) <= 0.5
                        || this.#getViewOffset(index) >= this.#renderedStart) return
                    this.containerPosition += (this.#vertical ? -1 : 1) * sizeDelta
                    this.#lastScrollPosition = this.#renderedStart
                }
                : undefined
            const view = this.#createView(index, expandHandler)
            loadingView = view
            inserted = true
            view.element.style[this.sideProp] = `${reservedSize}px`
            view.element.style.contain = 'layout paint size'
            view.element.style.contentVisibility = 'visible'
            // Keep the old first visible section in place while the new iframe
            // is loading. Without this shift, the viewport briefly lands on
            // the blank reserved section at scroll position zero.
            if (isPrepend) {
                this.containerPosition += (this.#vertical ? -1 : 1) * reservedSize
                this.#lastScrollPosition = this.#renderedStart
            }
            const afterLoad = doc => {
                if (doc.head) {
                    const $styleBefore = doc.createElement('style')
                    doc.head.prepend($styleBefore)
                    const $style = doc.createElement('style')
                    doc.head.append($style)
                    section.spineProperties?.forEach(
                        prop => doc.documentElement.setAttribute('data-' + prop, ''))
                    this.#styleMap.set(doc, [$styleBefore, $style])
                }
                this.setStyles(this.#styles, doc)
                this.dispatchEvent(new CustomEvent('load', { detail: { doc, index } }))
                return true
            }
            // Adjacent sections reuse the primary view's cached layout
            // — they must NOT call #beforeRender, which would modify
            // global state (direction, CSS classes, dir attribute, etc.).
            const cachedLayout = this.#lastLayout
            const beforeRender = () => pageBufferLoad ? this.#lastLayout : cachedLayout
            await view.load(src, data, afterLoad, beforeRender,
                section.observeDynamicResources)
            if (signal?.aborted) {
                if (this.#views.get(index) === view) this.#destroyView(index)
                return
            }
            // Cache direction for future preload boundary checks
            if (view.document) {
                const dir = getDirection(view.document)
                this.#directionCache.set(index, dir.vertical)
                // Destroy views with a different writing-mode immediately.
                // Mixed-direction views corrupt scroll/page calculations.
                if (dir.vertical !== this.#vertical || (pageBufferLoad && dir.rtl !== this.#rtl)) {
                    this.#destroyView(index)
                    inserted = false
                    if (isPrepend) this.containerPosition = (this.#vertical ? -1 : 1) * startBefore
                    return
                }
            }
            const measuredSize = view.element.getBoundingClientRect()[this.sideProp]
            const loadedSize = Number.isFinite(measuredSize) && measuredSize > 0
                ? measuredSize : reservedSize
            if (pageBufferLoad) {
                if (!this.#usesPageBuffer || !this.#pageBufferActive || this.noPreload
                    || document.hidden || this.#primaryIndex !== pageBufferLoad.source
                    || this.#touchScrolled || this.#isAnimating || this.#selectionDrag.active) {
                    this.#destroyView(index)
                    if (this.#primaryIndex === pageBufferLoad.source) this.#pageBufferAttempts.delete(index)
                    return
                }
                const position = this.#renderedStart
                this.#pageBufferLoad = undefined
                this.#pageBufferAttempts.delete(index)
                Object.assign(view.element.style, { position: 'relative', opacity: '' })
                view.element.inert = false
                this.#positionPageBuffer(position + (index < this.#primaryIndex ? loadedSize : 0))
                this.#syncA11y()
            }
            if (loadedSize !== measuredSize)
                view.element.style[this.sideProp] = `${loadedSize}px`
            if (measuredSize > 0) view.element.style.contentVisibility = 'auto'
            if (isPrepend) {
                const correction = startBefore + loadedSize - this.#renderedStart
                if (Math.abs(correction) > 0.5)
                    this.containerPosition += (this.#vertical ? -1 : 1) * correction
                this.#lastScrollPosition = this.#renderedStart
            }
            previousSize = loadedSize
            loaded = true
            if (this.scrolled) this.#replaceBackground()
            this.dispatchEvent(new CustomEvent('create-overlayer', {
                detail: {
                    doc: view.document, index,
                    attach: overlayer => view.overlayer = overlayer,
                },
            }))
        } catch (e) {
            if (e?.name !== 'AbortError') {
                console.warn(e)
                console.warn(new Error(`Failed to load adjacent section ${index}`))
            }
            if (inserted && isPrepend)
                this.containerPosition = (this.#vertical ? -1 : 1) * startBefore
            if (this.#views.get(index) === loadingView) this.#destroyView(index)
            else if (!inserted && sectionLoaded) section.unload?.()
        } finally {
            if (isPrepend) this.#container.style.overflowAnchor = previousOverflowAnchor
        }
    }
    // Fill adjacent sections until at least `minPages` pages exist
    // beyond the current viewport in each direction (forward always,
    // backward only when the primary section is short).
    // When reanchor is false (background pre-loading), skip re-scrolling
    // to avoid fighting with the user's current scroll position.
    async #fillVisibleArea({ reanchor = true } = {}) {
        if (this.#usesPageBuffer) return
        if (this.noPreload || this.noContinuousScroll || this.#filling) return
        if (this.hasAttribute('eink') && !this.scrolled) {
            this.#scheduleEinkPreload()
            return
        }
        const fillId = ++this.#fillGeneration
        this.#filling = true
        try {
            const { size } = this
            if (!size) {
                this.#fillDeferred = true
                return
            }
            const eink = this.hasAttribute('eink') && !this.scrolled
            const minPages = eink ? 2 : 5
            const maxSections = eink ? 2 : 8

            // If the primary section is shorter than one spread and
            // there's no section already loaded before it, load the
            // previous section to fill the leading columns
            const primaryView = this.#primaryView
            if (primaryView && primaryView.contentPages > 0
                && primaryView.contentPages < this.columnCount) {
                const sorted = this.#sortedViews
                const firstIndex = sorted[0]?.[0]
                if (firstIndex != null && firstIndex >= this.#primaryIndex) {
                    const prevIdx = this.#adjacentIndex(-1, firstIndex)
                    if (prevIdx != null && this.#isSameDirection(prevIdx)) {
                        await this.#loadAdjacentSection(prevIdx)
                        if (this.#fillGeneration !== fillId) return
                    }
                }
            }

            // Load forward sections until we have enough pages ahead
            let iterations = 0
            while (this.#views.size < maxSections && iterations < maxSections) {
                if (this.#fillGeneration !== fillId) return
                iterations++
                const pagesAhead = Math.floor(
                    (this.#renderedViewSize - this.#renderedEnd) / size)
                if (pagesAhead >= minPages) break
                const sorted = this.#sortedViews
                const lastIndex = sorted[sorted.length - 1]?.[0]
                if (lastIndex == null) break
                const nextIdx = this.#adjacentIndex(1, lastIndex)
                if (nextIdx == null) break
                if (eink && !this.#canPreloadSmallSection(nextIdx)) break
                // Stop at writing-mode boundaries
                if (!this.#isSameDirection(nextIdx)) break
                await this.#loadAdjacentSection(nextIdx)
                if (this.#fillGeneration !== fillId) return
                if (!this.#views.has(nextIdx)) break
            }
            if (reanchor && !(this.pageSurfaceBackgrounds && this.#touchScrolled))
                this.#scrollToAnchor(this.#anchor)
        } finally {
            if (this.#fillGeneration === fillId) {
                this.#filling = false
                // Emit stabilized so post-layout processing (e.g. warichu)
                // runs for newly loaded adjacent sections.
                this.dispatchEvent(new Event('stabilized'))
            }
        }
    }
    // Trim views whose content is entirely more than 10 pages away
    // from the current viewport. Only removes views AFTER the primary
    // — removing views before would shift scroll position.
    #trimDistantViews() {
        const { size } = this
        if (!size) return
        const maxDistance = size * 10
        const viewportEnd = this.#renderedEnd
        for (const [index, view] of this.#sortedViews) {
            if (index <= this.#primaryIndex) continue
            const offset = this.#getViewOffset(index)
            if (offset - viewportEnd > maxDistance) {
                this.#destroyView(index)
            }
        }
        if (!this.scrolled || this.noContinuousScroll || this.#views.size <= 1) return

        // Continuous mode used to retain every section visited while moving
        // backward. That made a long upward read keep inflating the DOM and
        // repeatedly trigger layout/preload work. Remove only fully distant
        // leading views and compensate the native scroll position so the same
        // text stays under the viewport.
        const trim = continuousScrollTrimBefore(
            this.#sortedViews.map(([index, view]) => [
                index,
                view.element.getBoundingClientRect()[this.sideProp],
            ]),
            this.#primaryIndex,
            this.#renderedStart,
            maxDistance,
        )
        const startBefore = this.#renderedStart
        let removedSize = 0
        for (const index of trim) {
            const view = this.#views.get(index)
            if (!view) continue
            removedSize += view.element.getBoundingClientRect()[this.sideProp]
            this.#destroyView(index)
        }
        if (removedSize > 0) {
            // Use the pre-removal position: native scroll anchoring may have
            // already compensated for DOM removal by the time we write it.
            const target = Math.max(0, startBefore - removedSize)
            this.containerPosition = this.#vertical ? -target : target
            this.#lastScrollPosition = target
        }
    }
    #canGoToIndex(index) {
        return index >= 0 && index <= this.sections.length - 1
    }
    #canPreloadSmallSection(index) {
        const size = this.sections[index]?.size
        return Number.isFinite(size) && size > 0 && size <= 256 * 1024
    }
    #positionPageBuffer(position) {
        this.containerPosition = (this.#rtl && !this.#vertical ? -1 : 1) * Math.max(0, position)
        const offset = this.containerPosition
        this.#scrollBounds = [offset, this.atStart ? 0 : this.size, this.atEnd ? 0 : this.size]
        this.#justAnchored = true
        this.#justAnchoredPosition = offset
    }
    #trimPageBuffer() {
        const index = this.#primaryIndex
        const previous = this.#adjacentIndex(-1, index)
        const next = this.#adjacentIndex(1, index)
        const position = this.#renderedStart
        let removed = 0
        for (const [i, view] of this.#sortedViews) {
            if (i === index || i === previous || i === next) continue
            if (i < index) removed += view.element.getBoundingClientRect()[this.sideProp]
            this.#destroyView(i)
        }
        if (removed) this.#positionPageBuffer(position - removed)
    }
    #cancelPageBufferLoad() {
        clearTimeout(this.#pageBufferTimer)
        this.#pageBufferTimer = undefined
        const pending = this.#pageBufferLoad
        if (!pending) return
        pending.controller.abort()
        this.#destroyView(pending.index)
        this.#pageBufferLoad = undefined
        this.#pageBufferAttempts.delete(pending.index)
    }
    #schedulePageBuffer() {
        if (!this.#usesPageBuffer || !this.#pageBufferActive || this.noPreload || document.hidden || !this.#rendered) return
        if (this.#pageBufferSource !== this.#primaryIndex) {
            this.#pageBufferSource = this.#primaryIndex
            this.#pageBufferAttempts.clear()
        }
        if (this.#pageBufferTimer != null || this.#pageBufferLoad || !this.size) return
        this.#pageBufferTimer = setTimeout(async () => {
            this.#pageBufferTimer = undefined
            if (!this.#usesPageBuffer || !this.#pageBufferActive || this.noPreload
                || document.hidden || !this.#primaryView) return
            if (this.#positioningSection || this.#stabilizing || this.#locked
                || this.#touchScrolled || this.#isAnimating || this.#selectionDrag.active) {
                this.#schedulePageBuffer()
                return
            }
            const source = this.#primaryIndex
            const direction = this.page < this.pages / 2 ? -1 : 1
            const index = [direction, -direction].map(dir => this.#adjacentIndex(dir, source))
                .find(i => i != null && this.#canPreloadSmallSection(i) && this.#isSameDirection(i)
                    && !this.#views.has(i) && !this.#pageBufferAttempts.has(i))
            if (index == null) return
            this.#pageBufferAttempts.add(index)
            const pending = { index, source, controller: new AbortController() }
            this.#pageBufferLoad = pending
            await this.#loadAdjacentSection(index, pending)
            if (this.#pageBufferLoad === pending) this.#pageBufferLoad = undefined
            if (!pending.controller.signal.aborted) this.#schedulePageBuffer()
        }, 32)
    }
    setPageBufferActive(active) {
        this.#pageBufferActive = active
        if (active) this.#schedulePageBuffer()
        else this.#cancelPageBufferLoad()
    }
    async #goTo({ index, anchor, select }) {
        if (this.#usesPageBuffer && !this.#canGoToIndex(index)) return
        this.#cancelFlowSwitch()
        this.#cancelPageBufferLoad()
        this.#selectionDrag.stop(true)
        clearTimeout(this.#einkPreloadTimer)
        this.#einkPreloadTimer = null
        if (this.hasAttribute('eink') && typeof anchor === 'number') this.#anchor = anchor
        const generation = ++this.#displayGeneration
        const isCurrent = () => generation === this.#displayGeneration
        this.#positioningSection = false
        this.#navigationController?.abort(new DOMException('Reader navigation was replaced', 'AbortError'))
        const navigationController = new AbortController()
        this.#navigationController = navigationController
        this.#fillGeneration++
        this.#filling = false
        this.#fillPromise = null
        this.#clearContinuousBufferTimer()
        this.#backwardEdgePending = false
        this.#backwardWheelIntent = 0
        // Check if the target section has a different writing-mode.
        // If direction changes, we must destroy all views and do a full
        // rebuild via #display — mixed-direction views cannot coexist.
        let directionChanged = false
        if (this.#views.has(index)) {
            const view = this.#views.get(index)
            if (view?.document) {
                const { vertical, rtl } = getDirection(view.document)
                directionChanged = vertical !== this.#vertical || (this.#usesPageBuffer && rtl !== this.#rtl)
            }
        } else if (this.#directionCache.has(index)) {
            directionChanged = this.#directionCache.get(index) !== this.#vertical
        }
        // When direction is unknown (not cached), #beforeRender will
        // detect and clean up stale views if a change actually occurs.

        if (this.#views.has(index) && !directionChanged) {
            // View already loaded — reuse it without
            // clearing/reloading. Just change primary and scroll.
            this.#stabilizing = true
            // Native single-page and continuous scrolled layouts can move
            // straight to the rendered target without blanking the viewport.
            const nativeSinglePage = this.nativePageSurfaces && this.columnCount === 1
            const blank = this.noContinuousScroll || (!this.scrolled && !nativeSinglePage)
            this.#container.style.opacity = blank ? '0' : '1'
            let fillStarted = false
            try {
                const hasFocus = this.#primaryView?.document?.hasFocus()
                this.#primaryIndex = index
            if (this.scrolled) this.#replaceBackground()
                this.#syncA11y()
                if (this.#usesPageBuffer) this.#trimPageBuffer()
                else if (!this.scrolled) this.#trimDistantViews()
                // Same stale-view fix as #display: paginated mode keeps only
                // the target spread, while scrolled mode keeps only the
                // contiguous linear chain around index.
                if (!this.#usesPageBuffer) {
                    if (this.scrolled) this.#pruneToContiguousViews(index)
                    else {
                        for (const [i] of this.#views) {
                            if (i !== index) this.#destroyView(i)
                        }
                    }
                }
                // In noContinuousScroll mode, destroy all non-primary views
                if (this.noContinuousScroll) {
                    for (const [i] of this.#views) {
                        if (i !== index) this.#destroyView(i)
                    }
                }
                const primaryView = this.#primaryView
                const resolvedAnchor = (typeof anchor === 'function'
                    ? anchor(primaryView.document) : anchor) ?? 0
                // Pre-load a previous section only when a short paginated view
                // needs leading columns. Continuous scrolling loads history when
                // the user actually reaches its retained edge.
                const needsPrev = primaryView && primaryView.contentPages > 0
                    && primaryView.contentPages < this.columnCount
                const loadPrev = async () => {
                    if (this.noPreload || this.noContinuousScroll) return
                    if (!needsPrev) return
                    const firstIndex = this.#sortedViews[0]?.[0]
                    if (firstIndex == null) return
                    const prevIdx = this.#adjacentIndex(-1, firstIndex)
                    if (prevIdx != null && this.#isSameDirection(prevIdx))
                        await this.#loadAdjacentSection(prevIdx)
                }
                if (!this.scrolled) await loadPrev()
                if (!isCurrent()) return
                await this.scrollToAnchor(resolvedAnchor, select)
                if (!isCurrent()) return
                if (this.scrolled && !this.#usesPageBuffer) this.#trimDistantViews()
                this.#container.style.opacity = '1'
                if (hasFocus) this.focusView()
                // Load remaining adjacent sections progressively;
                // keep #stabilizing true until fill completes
                this.#fillPromise = this.#fillVisibleArea({ reanchor: !this.hasAttribute('eink') })
                fillStarted = true
                this.#fillPromise.then(
                    () => { if (isCurrent()) this.#stabilizing = false },
                    () => { if (isCurrent()) this.#stabilizing = false },
                )
            } finally {
                if (isCurrent() && !fillStarted) {
                    this.#container.style.opacity = '1'
                    this.#stabilizing = false
                }
            }
        } else {
            // When direction changes, clear ALL views — no reuse possible
            // across writing-mode boundaries. When direction is unknown
            // (not yet cached), keep nearby views; #beforeRender will
            // clean up if the loaded section turns out to differ.
            const oldIndex = this.#primaryIndex
            const onLoad = detail => {
                if (oldIndex >= 0 && oldIndex !== detail.index
                    && this.noContinuousScroll && this.#views.has(oldIndex)) {
                    this.#destroyView(oldIndex)
                } else if (oldIndex >= 0 && !this.#views.has(oldIndex)) {
                    this.sections[oldIndex]?.unload?.()
                }
                this.setStyles(this.#styles, detail.doc)
                this.dispatchEvent(new CustomEvent('load', { detail }))
            }
            // In single-page mode, removing a buffered predecessor shifts
            // the outgoing page. #display trims the buffer after loading.
            if (directionChanged && !this.#usesPageBuffer) {
                this.#destroyAllViews()
            } else if (!this.#usesPageBuffer) {
                const keep = new Set([index])
                // Keep the outgoing view usable if the destination fails.
                if (oldIndex >= 0) keep.add(oldIndex)
                if (!this.noContinuousScroll) {
                    for (const [i] of this.#views) {
                        if (Math.abs(i - index) <= 2) keep.add(i)
                    }
                }
                this.#clearViewsExcept(keep)
            }
            const cover = this.sections[index].spineProperties?.includes('duokan-page-fullscreen')
            const publishCoverLoad = (state) => {
                if (cover || this.nativePageSurfaces)
                    this.dispatchEvent(new CustomEvent('cover-load', { detail: { index, generation, state, cover } }))
            }
            publishCoverLoad('loading')
            try {
                await this.#display(Promise.resolve(this.sections[index].load(navigationController.signal))
                    .then(async src => {
                        if (typeof src !== 'string' || !src) {
                            throw new Error(`Section ${index} has no readable source`)
                        }
                        const data = await this.sections[index].loadContent?.(navigationController.signal)
                        return { index, src, data, anchor, onLoad, select }
                    }).catch(e => {
                        console.warn(e)
                        console.warn(new Error(`Failed to load section ${index}`))
                        throw e
                    }), generation)
            } catch (error) {
                if (isCurrent()) {
                    // #display may have assigned the failed target as primary
                    // before its iframe load rejected. Restore the previous
                    // view while the caller presents a retry affordance.
                    if (oldIndex >= 0 && this.#views.has(oldIndex)) {
                        this.#primaryIndex = oldIndex
                        this.#syncA11y()
                    }
                    this.#container.style.opacity = '1'
                    this.#stabilizing = false
                }
                if (isCurrent() && error?.name !== 'AbortError') publishCoverLoad('failed')
                throw error
            } finally {
                publishCoverLoad('finished')
            }
        }
    }
    async goTo(target) {
        if (this.#locked) return
        const resolved = await target
        if (this.#canGoToIndex(resolved.index)) return this.#goTo(resolved)
    }
    #scrollPrev(distance) {
        if (this.#views.size === 0) return true
        if (this.scrolled) {
            if (this.#renderedStart > 0) return this.#scrollTo(
                Math.max(0, this.#renderedStart - (distance ?? this.size)), null, true)
            return !this.atStart
        }
        if (this.atStart) return
        const page = this.#renderedPage - 1
        // Out of range — skip animation, go straight to previous section
        if (page < 0) return true
        return this.#scrollToPage(page, 'page', true)
    }
    #scrollNext(distance) {
        if (this.#views.size === 0) return true
        if (this.scrolled) {
            if (this.#renderedViewSize - this.#renderedEnd > 2) return this.#scrollTo(
                Math.min(this.#renderedViewSize, distance ? this.#renderedStart + distance : this.#renderedEnd), null, true)
            return !this.atEnd
        }
        if (this.atEnd) return
        const page = this.#renderedPage + 1
        const pages = this.#renderedPages
        // Out of range — skip animation, go straight to next section
        if (page >= pages) return true
        return this.#scrollToPage(page, 'page', true)
    }
    async scrollByViewport(direction, distance = Math.round(this.size * 0.92)) {
        if (!this.scrolled || !this.#primaryView || !Number.isFinite(direction)
            || direction === 0 || !Number.isFinite(distance) || distance <= 0) return
        const max = Math.max(0, this.#renderedViewSize - this.size)
        const target = direction > 0
            ? Math.min(max, this.#renderedStart + distance)
            : Math.max(0, this.#renderedStart - distance)
        if (Math.abs(target - this.#renderedStart) <= 0.5) {
            // Clamped at the buffer edge. Discrete next/prev intents (click
            // zones, arrow keys, page buttons) must still cross the chapter in
            // snap mode — the wheel accumulates because it is continuous, a
            // deliberate one-shot press at the boundary means "next chapter".
            if (!this.#snapTurn || this.#continuous || this.#snapNavigating) return
            const index = this.#adjacentIndex(direction)
            if (index == null) return
            this.#snapNavigating = true
            this.#snapDirection = direction
            this.#snapDrainUntil = Date.now() + Paginator.SNAP_COOLDOWN
            this.#snapLockPosition = null
            try {
                await this.#goTo({
                    index,
                    anchor: direction > 0 ? () => 0 : () => 1,
                })
                this.#snapLockPosition = this.containerPosition
                this.#snapDrainUntil = Date.now() + Paginator.SNAP_DRAIN_DURATION
            } catch {
                this.#snapLockPosition = null
                this.#snapDrainUntil = 0
            } finally {
                this.#snapNavigating = false
            }
            return
        }
        await this.#scrollTo(target, null, true)
    }
    async scrollByPixels(delta) {
        if (!this.scrolled || !this.#primaryView || !Number.isFinite(delta) || delta === 0)
            return false
        const before = this.#renderedStart
        const positionDelta = this.scrollProp === 'scrollLeft' ? -delta : delta
        this.containerPosition += positionDelta
        const moved = Math.abs(this.#renderedStart - before) > 0.5
        if (moved) {
            this.#autoSnapAccum = 0
            return true
        }
        if (this.#continuous) {
            if (delta > 0 && !this.atEnd) {
                await this.next(0)
                return true
            }
            if (delta < 0 && !this.atStart) {
                await this.prev(0)
                return true
            }
            return false
        }
        // A smooth auto-reading frame at a snap boundary is the equivalent of
        // the user's continued same-direction wheel gesture. Keep accumulating
        // it in the core instead of letting the adapter bypass the boundary.
        if (!this.#snapTurn) return false
        const atEnd = this.viewSize - this.end <= 2
        const atStart = this.start <= 2
        if ((delta > 0 && !atEnd) || (delta < 0 && !atStart)) {
            this.#autoSnapAccum = 0
            return true
        }
        const step = snapWheelStep(
            this.#autoSnapAccum, delta, Paginator.SNAP_DELTA_THRESHOLD)
        this.#autoSnapAccum = step.accumulated
        if (!step.direction) return true
        const index = this.#adjacentIndex(step.direction)
        if (index == null) return false
        this.#autoSnapAccum = 0
        await this.#goTo({
            index,
            anchor: step.direction > 0 ? () => 0 : () => 1,
        })
        return true
    }
    get atStart() {
        const sorted = this.#sortedViews
        const firstIndex = sorted[0]?.[0] ?? this.#primaryIndex
        if (this.scrolled) return this.#adjacentIndex(-1, firstIndex) == null && this.#renderedStart <= 0
        return this.#adjacentIndex(-1, firstIndex) == null && this.#renderedPage <= 0
    }
    get atEnd() {
        const sorted = this.#sortedViews
        const lastIndex = sorted[sorted.length - 1]?.[0] ?? this.#primaryIndex
        if (this.scrolled) return this.#adjacentIndex(1, lastIndex) == null && this.#renderedViewSize - this.#renderedEnd <= 2
        return this.#adjacentIndex(1, lastIndex) == null && this.#renderedPage >= this.#renderedPages - 1
    }
    #adjacentIndex(dir, fromIndex) {
        if (fromIndex === undefined) fromIndex = this.#primaryIndex
        for (let index = fromIndex + dir; this.#canGoToIndex(index); index += dir)
            if (this.sections[index]?.linear !== 'no') return index
    }
    get nativePageKey() {
        return this.#primaryView && this.size ? `${this.#primaryIndex}:${this.page}` : null
    }
    async beginNativePagePreview(offset) {
        if (this.scrolled || !Number.isInteger(offset) || offset === 0 || Math.abs(offset) > 2) return
        if (this.#locked || this.#isAnimating || this.#stabilizing || this.#pageBufferLoad || !this.size) return null
        if ((offset < 0 && this.atStart) || (offset > 0 && this.atEnd)) return
        const from = this.#renderedPage
        const to = from + offset
        if (to < 0 || to >= this.#renderedPages) return this.#pageBufferTimer != null ? null : undefined

        const size = this.size
        const index = this.#primaryIndex
        const localPage = this.page
        const source = this.nativePageKey
        const anchor = this.#getVisibleRange()?.range ?? this.#anchor
        this.#locked = true
        this.#nativePagePreviewing = true
        const restore = async () => {
            try {
                if (this.size === size && this.#views.has(index)) {
                    await this.#scrollToPage(this.#getPagesBeforeView(index) + localPage, 'native-preview', false)
                }
                if (this.nativePageKey !== source && this.#views.has(index)) {
                    this.#primaryIndex = index
                    await this.#scrollToAnchor(anchor, 'native-preview')
                }
                this.#justAnchored = true
                this.#justAnchoredPosition = this.containerPosition
            } finally {
                this.#nativePagePreviewing = false
                this.#locked = false
            }
        }
        try {
            await this.#scrollToPage(to, 'native-preview', false)
            return restore
        } catch (error) {
            await restore()
            throw error
        }
    }
    async turnNativePage(dir, sourcePage) {
        if (sourcePage !== this.nativePageKey) return
        return this.#turnPage(dir, undefined, true)
    }
    async #turnPage(dir, distance, native = false) {
        this.#selectionDrag.stop(true)
        if (this.#locked) return
        clearTimeout(this.#einkPreloadTimer)
        this.#einkPreloadTimer = null
        this.#locked = true
        try {
            const prev = dir === -1
            if (!prev && this.hasAttribute('eink') && !this.scrolled && this.page >= this.pages - 1) {
                if (this.#filling && this.#fillPromise) await this.#fillPromise
                const nextIndex = this.#adjacentIndex(1, this.#primaryIndex)
                if (nextIndex != null) await this.#goTo({ index: nextIndex, anchor: 0 })
                return
            }
            const shouldGo = await (prev ? this.#scrollPrev(distance) : this.#scrollNext(distance))
            if (shouldGo) {
                if (prev && this.hasAttribute('eink') && this.#einkPreload) {
                    const { index } = this.#einkPreload
                    this.#einkPreload = null
                    this.#navigationController?.abort(new DOMException('Background preload was replaced', 'AbortError'))
                    this.#destroyView(index)
                    this.#fillGeneration++
                    this.#filling = false
                    this.#fillPromise = null
                }
                // Wait for any in-progress background pre-loading to complete —
                // it may already be loading the section we need, so awaiting
                // it lets #goTo reuse the view instead of loading from scratch
                if (!this.#usesPageBuffer && this.#fillPromise) await this.#fillPromise
                const sorted = this.#sortedViews
                const edgeIndex = prev
                    ? sorted[0]?.[0] ?? this.#primaryIndex
                    : sorted[sorted.length - 1]?.[0] ?? this.#primaryIndex
                await this.#goTo({
                    index: this.#adjacentIndex(dir, edgeIndex),
                    anchor: prev ? () => 1 : () => 0,
                })
            }
            if (!native && !this.#usesPageBuffer
                && (shouldGo || (!this.hasAttribute('animated') && !this.hasAttribute('eink')))) await wait(100)
        } finally {
            this.#locked = false
            if (this.hasAttribute('eink') && !this.scrolled) this.#scheduleEinkPreload()
        }
    }
    async prev(distance) {
        return await this.#turnPage(-1, distance)
    }
    async next(distance) {
        return await this.#turnPage(1, distance)
    }
    async pan(dx, dy) {
        if (this.#locked) return
        this.#locked = true
        try {
            if (this.#scrollBounds) this.scrollBy(dx, dy)
            else this.containerPosition += this.#vertical ? dy : dx
        } finally {
            this.#locked = false
        }
    }
    prevSection() {
        return this.goTo({ index: this.#adjacentIndex(-1) })
    }
    nextSection() {
        return this.goTo({ index: this.#adjacentIndex(1) })
    }
    firstSection() {
        const index = this.sections.findIndex(section => section.linear !== 'no')
        return this.goTo({ index })
    }
    lastSection() {
        const index = this.sections.findLastIndex(section => section.linear !== 'no')
        return this.goTo({ index })
    }
    isAnchorVisible({ index, anchor }) {
        const view = this.#views.get(index)
        if (!view?.document || !this.size) return false
        const offset = this.#getViewOffset(index)
        const start = this.#renderedStart - offset
        const end = this.#renderedEnd - offset
        const target = typeof anchor === 'function' ? anchor(view.document) : null
        if (!target) return anchor == null && start <= 0 && end > 0
        const point = target.cloneRange?.()
        point?.collapse(true)
        const node = point?.startContainer
        if (node?.nodeType === 3 && node.length) {
            const offset = Math.min(point.startOffset, node.length - 1)
            point.setStart(node, offset)
            point.setEnd(node, offset + 1)
        }
        const rects = uncollapse(point ?? target).getClientRects?.()
        const map = this.#getRectMapper(view)
        return Array.from(rects ?? []).some(rect => {
            if (rect.height <= 0 || rect.width <= 0) return false
            const { left, right } = map(rect)
            return right > start && left < end
        })
    }
    getContents() {
        const contents = []
        for (const [index, view] of this.#sortedViews) {
            if (view.document) contents.push({
                index,
                overlayer: view.overlayer,
                doc: view.document,
            })
        }
        return contents
    }
    refreshContent(index) {
        const views = index == null
            ? this.#views.values()
            : [this.#views.get(index)].filter(Boolean)
        for (const view of views) view.refreshContent()
        requestAnimationFrame(() => this.#replaceBackground())
    }
    setStyles(styles, newDocument) {
        this.#styles = styles
        for (const [, view] of this.#views) {
            // Loading a neighbor must not rebuild the visible chapter's font faces.
            if (newDocument && view.document !== newDocument) continue
            const $$styles = this.#styleMap.get(view.document)
            if (!$$styles) continue
            const [$beforeStyle, $style] = $$styles
            if (Array.isArray(styles)) {
                const [beforeStyle, style] = styles
                if (this.hasAttribute('eink') && $beforeStyle.textContent === beforeStyle
                    && $style.textContent === style) continue
                $beforeStyle.textContent = beforeStyle
                $style.textContent = style
            } else {
                if (this.hasAttribute('eink') && $style.textContent === styles) continue
                $style.textContent = styles
            }

            // needed because the resize observer doesn't work in Firefox
            view.document?.fonts?.ready?.then(() => view.expand())
        }

        // NOTE: needs `requestAnimationFrame` in Chromium
        const primaryView = this.#primaryView
        if (primaryView) {
            requestAnimationFrame(() => this.#replaceBackground())
        }
    }
    focusView() {
        this.#primaryView?.document?.defaultView?.focus()
    }
    showLoupe(winX, winY, { isVertical, color, gap, margin, radius, magnification }) {
        this.#primaryView?.showLoupe(winX, winY, { isVertical, color, gap, margin, radius, magnification })
    }
    hideLoupe() {
        this.#primaryView?.hideLoupe()
    }
    destroyLoupe() {
        this.#primaryView?.destroyLoupe()
    }
    #cancelFlowSwitch() {
        if (this.#flowSwitchFrame == null) return
        cancelAnimationFrame(this.#flowSwitchFrame)
        this.#flowSwitchFrame = null
    }
    destroy() {
        this.#cancelFlowSwitch()
        this.#cancelPageBufferLoad()
        clearTimeout(this.#einkPreloadTimer)
        this.#einkPreloadTimer = null
        this.#navigationController?.abort(new DOMException('Reader view was destroyed', 'AbortError'))
        this.#navigationController = null
        this.#fillGeneration++
        this.#filling = false
        this.#fillPromise = null
        this.#displayGeneration++
        this.#positioningSection = false
        this.#selectionDrag.destroy()
        this.#clearContinuousBufferTimer()
        const transition = (this.#vtDrag ?? this.#vtFinishing)?.transition
            ?? this.#vtProgrammatic?.transition
        this.#vtDrag = null
        this.#vtFinishing = null
        this.#vtProgrammatic = null
        this.#slideTurnId++
        if (transition || this.#vtNamedHost) {
            transition?.ready?.catch(() => {})
            transition?.updateCallbackDone?.catch(() => {})
            try { transition?.skipTransition() } catch { /* already done */ }
            this.#vtCleanup()
            this.#isAnimating = false
        }
        this.#observer.unobserve(this)
        this.#destroyAllViews()
        this.#mediaQuery.removeEventListener('change', this.#mediaQueryListener)
    }
}

customElements.define('foliate-paginator', Paginator)
